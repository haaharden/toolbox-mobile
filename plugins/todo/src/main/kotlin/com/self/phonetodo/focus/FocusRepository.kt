package com.self.phonetodo.focus

import android.app.AppOpsManager
import android.app.Application
import android.provider.Settings
import com.self.phonetodo.coordinators.FocusPort
import com.self.phonetodo.data.*
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.model.RewardItem
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.toolbox.pluginapi.*
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*

internal fun FocusBook.resolveGuard(now: Long, perm: Permissions, hasTargets: Boolean): FocusBook {
    val r = data.latest()
    val active = r?.takeIf { it.active(now) }
    val elapsed = active?.countingUp == true && (active.protectionElapsed(now) || active.id in released ||
        data.ack?.let { it.sessionId == active.id && it.status == "released" && it.at >= active.endsAt } == true)
    val enabled = active?.restrict == true && !elapsed && prefs.enabled(now) && hasTargets
    val runningGuard = executionId(active, executing, now, enabled && perm.ready)
    val ack = r?.let {
        if (it.active(now) && it.restrict && enabled && perm.ready && runningGuard == null) {
            // Too old for a first activation. A stale command is unconfirmed, never acknowledged as applied.
            return@let data.ack?.takeUnless { oldAck -> oldAck.sessionId == it.id && oldAck.opId == it.opId }
        }
        val status = when {
            active == null || !it.restrict || elapsed -> "released"
            !enabled -> "disabled"
            !perm.ready -> "permission"
            runningGuard == it.id -> "applied"
            else -> "disabled"
        }
        data.ack?.takeIf { a -> a.sessionId == it.id && a.opId == it.opId && a.status == status &&
            a.at in it.updatedAt..now && (active == null || elapsed || !active.restrict && !active.resting || now - a.at < 45_000) }
            ?: Receipt(it.id, it.opId, status, now)
    }
    val releasedIds = if (elapsed) released + active.id else released
    return copy(data = data.copy(ack = ack), executing = runningGuard, released = releasedIds,
        observedSince = if (perm.usage && prefs.collect) observedSince else 0)
}

/** All local actions, alarms and Drive commits use the same mutation lock. No network inside it. */
internal class FocusRepository(
    override val app: Application, private val rewards: RewardRepository,
    private val usage: UsageRepository, private val settings: SettingsRepository,
) : FocusPort {
    private val store = DurableJsonFile(File(app.noBackupFilesDir, "focus.json"),
        Json { encodeDefaults = true; ignoreUnknownKeys = true }, FocusBook.serializer())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val clock = FocusAlarm(app)
    @Volatile var reminders: ReminderCoordinator? = null
    override val state = MutableStateFlow(store.load() ?: FocusBook())
    override val permissions = MutableStateFlow(readPermissions())
    override val rewardData get() = rewards.data
    override val localOverview get() = usage.overview
    override val legacy get() = settings.settings.value.focusTracker
    val cloud get() = (app as? CloudOwner)?.cloud
    override fun appLabel(pkg: String): String? = app.label(pkg)
    override fun protectedHandlers() = app.protectedHandlers()
    override fun eligible(pkg: String, protected: Set<String>) = app.eligible(pkg, protected)
    override fun renewReminders() { reminders?.renew() }

    override fun syncLabel(now: Long): String {
        val drive = cloud
        if (drive == null || !drive.active("focus")) return "仅本机"
        val last = drive.lastSync("focus")
        return when {
            drive.pending("focus") -> "同步中"
            last == 0L || now - last !in 0..90_000 -> "未确认"
            else -> "已同步"
        }
    }

    private var heartbeat: Job? = null
    private var peaceTimer: Job? = null
    private val ops = app.getSystemService(AppOpsManager::class.java)
    // Memory only. A process restart or an interruption invalidates evidence of continuous protection.
    @Volatile private var guardSince = 0L
    @Synchronized fun guardInterrupted() { guardSince = 0 }
    private val listener = AppOpsManager.OnOpChangedListener { _, _ ->
        guardInterrupted()
        reminders?.lostPermission()
        refresh(true)
        reminders?.resumePass()
    }
    @Volatile private var stopped = false
    private val syncTickPending = AtomicBoolean(false)
    private var handled = state.value.data.latest()

    fun readPermissions() = Permissions(usage.hasUsageStatsPermission(), Settings.canDrawOverlays(app),
        GuardService.instance?.available == true)

    fun activate() {
        listOf(AppOpsManager.OPSTR_GET_USAGE_STATS, AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW).forEach {
            runCatching { ops.startWatchingMode(it, app.packageName, listener) }
        }
        val now = System.currentTimeMillis()
        val running = settings.settings.value.focusTracker.runningStartedAt
        if (!state.value.migrated) {
            val legacy = running?.let { Round.start(it, null, false).copy(id = "legacy-$it", opId = "legacy-$it") }
            val book = state.value
            save(book.copy(migrated = true, data = legacy?.let { book.data.update(it) } ?: book.data))
        }
        reconcileRewardEntitlements(now)
        mutate { b, at ->
            val settled = b.data.settings.withEntertainmentSettled(at)
            if (settled == b.data.settings) b else b.copy(data = b.data.copy(settings = settled))
        }
        // Preserve settled history and the previous day/month totals, without a second running clock.
        if (running != null) settings.update { it.copy(focusTracker = it.focusTracker.copy(runningStartedAt = null)) }
        settings.updateFocus(rewards, now)
        refresh(true)
    }

    @Synchronized fun disable() {
        end(state.value.current(System.currentTimeMillis())?.id ?: "")
        stopped = true
        clock.clearFocusSurfaces()
        ops.stopWatchingMode(listener)
        clock.cancel()
        peaceTimer?.cancel()
        peaceTimer = null
        scope.cancel()
        reminders?.stop()
        reminders = null
    }

    private fun save(next: FocusBook, publish: Boolean = true) {
        val old = state.value
        if (old == next) return
        store.write(next)
        state.value = next
        if (publish && old.projection() != next.projection()) cloud?.edited("focus")
    }

    override fun start(minutes: Int?, restrict: Boolean, rest: Boolean) = mutate { b, now ->
        if (b.current(now) != null || (b.data.latest()?.startedAt ?: 0L) >= now) b else {
            val round = Round.start(now, minutes, restrict, rest)
            b.copy(data = b.data.expire(now).update(round), finish = null,
                prefs = if (rest) b.prefs else b.prefs.copy(minutes = minutes, restrict = restrict))
        }
    }

    /** Called by the host activity lifecycle so terminal cards only suppress system fallback while visible. */
    fun setActivityVisible(visible: Boolean) = clock.setActivityVisible(visible)

    /** Registers an in-app card as the operation surface for focus completion events. */
    override fun registerFocusSurface(canAct: Boolean): () -> Unit = clock.registerFocusSurface(canAct)

    override fun end(id: String) = mutate { b, now ->
        val r = b.current(now)?.takeIf { it.id == id }
        if (r == null) b else b.copy(data = b.data.update(r.finish(now)))
    }

    /**
     * Persists the five-minute task-start block as a completed focus segment when
     * the user explicitly chooses to continue into formal focus. The deterministic
     * id makes retries, process recreation and sync replay harmless.
     */
    fun recordStartupFocus(todoId: String, startedAt: Long, endedAt: Long): Boolean {
        if (todoId.isBlank() || startedAt <= 0L) return false
        val safeTodoId = todoId.trim().replace(Regex("[^\\w.:-]"), "_").take(80)
        val id = "focus-start-5m:$safeTodoId:$startedAt"
        var recorded = false
        mutate { b, now ->
            if (b.data.sessions.any { it.id == id }) return@mutate b
            val finishAt = endedAt.coerceIn(startedAt, startedAt + 5 * MINUTE)
            val row = Round(
                id = id,
                kind = "focus",
                startedAt = startedAt,
                minutes = 5,
                endsAt = startedAt + 5 * MINUTE,
                restrict = false,
                revision = 1,
                opId = id,
                updatedAt = maxOf(startedAt, finishAt, now),
                endedAt = finishAt,
            )
            recorded = true
            b.copy(data = b.data.update(row))
        }
        return recorded
    }

    override fun extend(id: String, opId: String, minutes: Int) = mutate { b, now ->
        val r = b.current(now)?.takeIf { it.id == id && it.opId == opId }
        if (r == null) b else b.copy(data = b.data.update(r.extend(minutes, now)))
    }

    fun rewardBalance(): Int = rewards.data.value.availableBalance()

    /** Redeem a catalog item and apply its shared peace window exactly once. */
    @Synchronized fun redeemCatalogReward(
        item: RewardItem,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
        redemptionId: String = UUID.randomUUID().toString(),
    ): Result<RewardLedgerEntry> {
        val stableRedemptionId = redemptionId.trim().ifBlank { nowMs.toString() }
        val sourceKey = catalogRewardSourceKey(item.id, stableRedemptionId)
        val alreadyRedeemed = rewards.data.value.activeLedger().any { it.sourceKey == sourceKey }
        val duration = if (item.globalUnlock && item.durationMinutes > 0) item.durationMinutes.coerceIn(1, 24 * 60) else 0
        val startsAt = maxOf(nowMs, state.value.data.settings.peaceUntil)
        val expiresAt = if (duration > 0) startsAt + duration.toLong() * MINUTE else 0L
        val redeemed = rewards.redeemReward(
            item.id,
            dayKey,
            nowMs,
            entitlementStartAt = startsAt,
            entitlementExpiresAt = if (duration > 0) expiresAt else null,
            redemptionId = stableRedemptionId,
        )
        if (redeemed.isFailure || duration <= 0 || alreadyRedeemed) return redeemed
        mutate { b, now ->
            val at = maxOf(now, nowMs)
            b.copy(data = b.data.copy(settings = b.data.settings.withPeaceExtended(at, duration)))
        }
        reminders?.clearGuard()
        return redeemed
    }

    fun todayGuardStats(now: Long = System.currentTimeMillis()): Pair<Int, Long> {
        val key = now.local(ZoneId.systemDefault()).toLocalDate().toString()
        val measuredDay = state.value.measured[key]
        val unlocksCount = maxOf(measuredDay?.unlocks ?: 0, usage.overview.value.todayUnlocks)
        val funMs = measuredDay?.hours?.sum() ?: 0L
        return unlocksCount to funMs
    }

    override fun setGlobalGuard(enabled: Boolean) {
        mutate { b, now ->
            val nextSettings = b.data.settings.withGuardEnabled(enabled, now)
            val nextPrefs = b.prefs.copy(
                guard = enabled,
                collect = b.prefs.collect || enabled,
                remind = enabled,
                pausedUntil = if (enabled) 0L else b.prefs.pausedUntil,
            )
            val reset = nextPrefs.collect != b.prefs.collect || nextPrefs.guard != b.prefs.guard
            b.copy(
                data = b.data.copy(settings = nextSettings),
                prefs = nextPrefs,
                observedSince = if (reset) 0L else b.observedSince,
                passes = if (!enabled) emptyMap() else b.passes,
                unlockPassUntil = if (!enabled) 0L else b.unlockPassUntil,
            )
        }
        refresh(true)
    }

    @Synchronized override fun redeemPeacePlay(
        minutes: Int,
        nowMs: Long,
        enterImmediately: Boolean,
    ): Result<Long> {
        if (minutes !in ENTERTAINMENT_MIN_MINUTES..ENTERTAINMENT_MAX_MINUTES) {
            return Result.failure(IllegalArgumentException("兑换时长需为 $ENTERTAINMENT_MIN_MINUTES 至 $ENTERTAINMENT_MAX_MINUTES 的整数分钟"))
        }
        val currentSettings = state.value.data.settings.withEntertainmentSettled(nowMs)
        val cost = entertainmentRedeemCost(
            minutes = minutes,
            unitMinutes = currentSettings.effectiveUnitMinutes(),
            pricePoints = currentSettings.effectivePricePoints(),
        )
        val dayKey = nowMs.local(ZoneId.systemDefault()).toLocalDate().toString()
        val redeemed = rewards.redeemPoints(
            cost = cost,
            title = "安心玩 $minutes 分钟",
            detail = "全局防沉迷免打扰 $minutes 分钟",
            dayKey = dayKey,
            nowMs = nowMs,
        )
        if (redeemed.isFailure) return Result.failure(redeemed.exceptionOrNull()!!)
        var nextPeaceUntil = 0L
        mutate { b, now ->
            val effectiveNow = maxOf(now, nowMs)
            val nextSettings = b.data.settings.withPeaceExtended(effectiveNow, minutes, enterImmediately = enterImmediately)
            nextPeaceUntil = nextSettings.peaceUntil
            b.copy(data = b.data.copy(settings = nextSettings))
        }
        if (nextPeaceUntil > nowMs) reminders?.clearGuard()
        return Result.success(nextPeaceUntil)
    }

    fun setEntertainmentRate(unitMinutes: Int, pricePoints: Int) {
        mutate { b, now ->
            val next = b.data.settings.withEntertainmentRate(unitMinutes, pricePoints, now)
            if (next == b.data.settings) b else b.copy(data = b.data.copy(settings = next))
        }
    }

    /** Redeems a catalog-free reward and applies its optional protection pass. */
    fun redeemCustomReward(
        title: String,
        cost: Int,
        globalUnlock: Boolean,
        durationMinutes: Int,
        idempotencyKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Result<com.self.phonetodo.model.RewardLedgerEntry> {
        val dayKey = nowMs.local(ZoneId.systemDefault()).toLocalDate().toString()
        val cleanTitle = title.trim()
        val sourceKey = customRewardSourceKey(cleanTitle, dayKey)
        val alreadyRedeemed = rewards.data.value.activeLedger().any {
            it.sourceKey == sourceKey ||
                (it.kind == com.self.phonetodo.model.RewardLedgerKind.REDEEM &&
                    it.dayKey == dayKey && it.title == cleanTitle &&
                    it.sourceKey?.startsWith("custom-reward:") == true)
        }
        val duration = if (globalUnlock && durationMinutes > 0) durationMinutes.coerceIn(1, 24 * 60) else 0
        val startsAt = maxOf(nowMs, state.value.data.settings.peaceUntil)
        val expiresAt = if (duration > 0) startsAt + duration.toLong() * MINUTE else 0L
        val redeemed = rewards.redeemCustomReward(
            title = title,
            cost = cost,
            globalUnlock = globalUnlock,
            durationMinutes = durationMinutes,
            dayKey = dayKey,
            idempotencyKey = idempotencyKey,
            nowMs = nowMs,
            entitlementStartAt = startsAt,
            entitlementExpiresAt = if (duration > 0) expiresAt else null,
        )
        if (redeemed.isFailure || duration <= 0 || alreadyRedeemed) return redeemed
        mutate { b, now ->
            val at = maxOf(now, nowMs)
            b.copy(data = b.data.copy(settings = b.data.settings.withPeaceExtended(at, duration)))
        }
        reminders?.clearGuard()
        return redeemed
    }

    /** Replays active shared entitlement details after restart, disk merge, or cloud sync. */
    @Synchronized internal fun reconcileRewardEntitlements(nowMs: Long) {
        val settings = state.value.data.settings
        val current = settings.peaceUntil
        val endedAt = settings.peaceEndedAt ?: 0L
        val paused = settings.peacePausedMs(nowMs)
        val maxUntil = activeRewardEntitlementUntil(rewards.data.value, nowMs, endedAt)
        val nextUntil = if (maxUntil > nowMs) maxOf(maxUntil, if (current > nowMs) current else 0L) + paused
        else if (current > nowMs) current else 0L
        val clearPaused = maxUntil > nowMs && paused > 0L
        if (nextUntil == current && !clearPaused) return
        mutate { b, now ->
            b.copy(data = b.data.copy(settings = b.data.settings.copy(
                peaceUntil = nextUntil,
                peacePausedRemainingMs = if (clearPaused) null else b.data.settings.peacePausedRemainingMs,
                updatedAt = maxOf(now, b.data.settings.updatedAt + 1),
            )))
        }
    }

    override fun enterEntertainmentMode() {
        mutate { b, now ->
            val next = b.data.settings.withEntertainmentEntered(now)
            if (next == b.data.settings) b
            else b.copy(data = b.data.copy(settings = next))
        }
        reminders?.clearGuard()
    }

    override fun exitEntertainmentMode() {
        mutate { b, now ->
            val next = b.data.settings.withEntertainmentExited(now)
            if (next == b.data.settings) b
            else b.copy(data = b.data.copy(settings = next))
        }
        reminders?.renew()
    }

    fun pausePeacePlay() = exitEntertainmentMode()

    fun resumePeacePlay() = enterEntertainmentMode()

    fun endPeacePlayEarly() = exitEntertainmentMode()

    fun grantUnlockPass(nowMs: Long = System.currentTimeMillis()) = mutate { b, now ->
        val at = maxOf(now, nowMs)
        b.copy(unlockPassUntil = at + UNLOCK_PASS_MS)
    }

    override fun dismiss() = mutate { b, _ -> b.copy(finish = null) }
    override fun goals(edit: (Goals) -> Goals) = mutate { b, now ->
        b.copy(data = b.data.copy(settings = edit(b.data.settings).copy(updatedAt = maxOf(now, b.data.settings.updatedAt + 1))))
    }
    override fun preferences(edit: (Preferences) -> Preferences) {
        mutate { b, now ->
            val p = edit(b.prefs)
            val reset = p.collect != b.prefs.collect || p.periods != b.prefs.periods ||
                p.rules != b.prefs.rules || p.guard != b.prefs.guard || p.pausedUntil != b.prefs.pausedUntil ||
                p.guardAllApps != b.prefs.guardAllApps
            b.copy(prefs = p, observedSince = if (reset) 0 else b.observedSince,
                passes = if (!p.guard && !b.data.settings.guardEnabled) emptyMap() else b.passes,
                data = if (p.share && !b.prefs.share || p.shareApps != b.prefs.shareApps)
                    b.data.copy(days = b.measured.values.sortedBy { it.day }.map { report(it, p).copy(updatedAt = now) })
                else b.data)
        }
        refresh(true)
    }

    fun pass(pkg: String, gate: Gate) = mutate { b, now ->
        val granted = gate.grant(now)
        b.copy(
            passes = b.passes + (pkg to granted),
            unlockPassUntil = coordinateUnlockPass(b.unlockPassUntil, granted.until),
        )
    }
    fun decision(pkg: String, giveUp: Boolean) = mutate { b, now ->
        val key = now.local(ZoneId.systemDefault()).toLocalDate().toString()
        val m = b.measured[key] ?: return@mutate b
        val row = m.apps[pkg] ?: Usage()
        val changed = if (giveUp) row.copy(gives = row.gives + 1) else row.copy(distractions = row.distractions + 1)
        val updated = m.copy(at = now, apps = m.apps + (pkg to changed))
        b.copy(measured = b.measured + (key to updated),
            passes = if (giveUp) b.passes - pkg else b.passes,
            data = if (b.prefs.share) b.data.withDay(report(updated, b.prefs)) else b.data)
    }.also {
        val dayKey = java.time.Instant.ofEpochMilli(System.currentTimeMillis())
            .atZone(ZoneId.systemDefault()).toLocalDate().toString()
        if (giveUp) rewards.awardActiveStopScrolling(dayKey)
    }

    /** Explicit completion of a distraction recovery action. */
    fun recordFocusReturn(nowMs: Long = System.currentTimeMillis()) {
        val dayKey = java.time.Instant.ofEpochMilli(nowMs).atZone(ZoneId.systemDefault()).toLocalDate().toString()
        rewards.awardFocusReturn(dayKey, nowMs)
    }

    private fun FocusData.withDay(v: PhoneDay) = copy(days = (days.filterNot { it.day == v.day } + v).sortedBy { it.day })
    private fun report(m: Measured, p: Preferences) = m.phone(
        if (p.shareApps) m.apps.keys.mapNotNull { pkg -> app.label(pkg)?.let { pkg to it } }.toMap() else null)

    override fun refresh(collect: Boolean) = scope.launch {
        tick()
        if (collect) sample()
    }
    override fun tick() = mutate { book, _ -> book }

    @Synchronized private fun mutate(transform: (FocusBook, Long) -> FocusBook) {
        if (stopped) return
        val now = System.currentTimeMillis()
        val old = state.value
        val changed = transform(old, now)
        val expiredData = changed.data.expire(now)
        val settledSettings = expiredData.settings.withEntertainmentSettled(now)
        val data = if (settledSettings == expiredData.settings) expiredData else expiredData.copy(settings = settledSettings)
        val r = data.latest()
        val active = r?.takeIf { it.active(now) }
        val p = changed.prefs
        val perm = readPermissions()
        permissions.value = perm
        val guardOn = p.guardActive(data.settings, now)
        if (!perm.ready || !guardOn || p.rules != old.prefs.rules || p.periods != old.prefs.periods ||
            (!p.guardAllApps && p.rules.none { it.value.entertainment }) || active?.resting == true) guardSince = 0
        else if (guardSince !in 1L..now) guardSince = now
        var next = changed.copy(data = data).resolveGuard(now, perm, hasTargets =
            active?.restrict == true && guardOn &&
                (p.guardAllApps || p.rules.any { (pkg, rule) ->
                    rule.entertainment && rule.focus && app.eligible(pkg)
                }))
        val closed = r != null && r.endedAt != null && handled?.let {
            it.id == r.id && it.endedAt == null
        } == true
        // Record the terminal state before any side effect. Paid IDs in the ledger cover crash recovery.
        save(next)
        val known = rewards.data.value.ledger.filter { it.id.startsWith("focus-v1:") }.associate { it.id to it.pointsDelta }
        val paid = next.paid + known
        val grants = next.localData().awards(now, paid)
        if (grants.isNotEmpty()) rewards.applyEvents(grants.map { (key, value) ->
            PointEvent("", key.split(':')[1], awardTitle(key), value, true, source = key,
                onceIncludingRevoked = true, stableId = key)
        }, now)
        val finish = if (closed && !r.resting && now - r.endedAt < 300_000) {
            val earned = rewards.data.value.ledger.filter { it.revokedAt == null }.associate { it.id to it.pointsDelta }
            Finish(r.id, data.earnedIn(r, earned), now)
        } else next.finish
        next = next.copy(paid = paid + grants, finish = finish)
        // A 60-minute focus round always transitions into the shared five-minute
        // rest scheduler. The transition is written with the same mutation lock,
        // so duplicate terminal callbacks cannot create a second rest round.
        if (closed && !r.resting && r.minutes == 60 && next.data.latest()?.id == r.id) {
            next = next.copy(data = next.data.update(Round.start(now, 5, false, rest = true)))
        }
        save(next)
        cloud?.watchFocus(active != null || next.data.settings.peaceActive(now))
        val newOperation = handled != r
        if (newOperation || !clock.initialized || old.released != next.released) clock.update(active, next, closed)
        handled = r
        if (newOperation || active == null) {
            heartbeat?.cancel()
            heartbeat = null
        }
        if (active != null && heartbeat?.isActive != true) heartbeat = scope.launch {
            while (isActive) {
                val at = System.currentTimeMillis()
                val current = state.value.current(at)
                if (current == null) {
                    tick()
                    break
                }
                delay(current.nextTick(at))
                tick()
            }
        }
        if (old.data.settings.peaceUntil != next.data.settings.peaceUntil || peaceTimer?.isActive != true) {
            peaceTimer?.cancel()
            peaceTimer = null
            val peaceUntil = next.data.settings.peaceUntil
            if (peaceUntil > now) {
                peaceTimer = scope.launch {
                    delay((peaceUntil - now + 200L).coerceAtLeast(250L))
                    tick()
                    reminders?.renew()
                }
            }
        }
        if (old.prefs != p || old.executing != next.executing || newOperation ||
            old.passes != next.passes || old.unlockPassUntil != next.unlockPassUntil || old.data.settings != next.data.settings)
            reminders?.rulesChanged()
    }

    private val sampling = Any()
    fun sample() = synchronized(sampling) {
        val b = state.value
        if (stopped || !b.prefs.collect || !readPermissions().usage) return@synchronized
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val today = now.local(zone).toLocalDate()
        val first = if (b.lastCheck < today.start(zone)) today.minusDays(1) else today
        val marks = app.usageMarks(first.start(zone) - LIMIT, now) ?: return@synchronized
        val since = if (b.observedSince == 0L || now - b.lastCheck !in 0..(36 * 60 * MINUTE)) now else b.observedSince
        val coverage = guardSince
        val intervals = b.data.intervals(now, zone)
        val samples = listOf(first, today).distinct().mapNotNull { date ->
            measure(marks, date, zone, now, b.prefs, intervals[date].orEmpty(), since,
                b.measured[date.toString()]?.apps.orEmpty(), coverage)
        }
        mutate { current, _ ->
            val perm = readPermissions()
            if (current.prefs != b.prefs || current.measured != b.measured || !perm.usage ||
                coverage != guardSince || coverage != 0L && !perm.ready) return@mutate current
            var shared = current.data
            val mapped = current.measured.toMutableMap()
            for (day in samples) {
                mapped[day.day] = day
                if (b.prefs.share && (day.complete || now - (shared.days.find { it.day == day.day }?.updatedAt ?: 0) >= 5 * MINUTE))
                    shared = shared.withDay(report(day, b.prefs))
            }
            current.copy(data = shared, measured = mapped, lastCheck = now, observedSince = since)
        }
    }

    private val unlocks = ArrayDeque<Long>()
    private var briefCount = 0

    fun lightReminder(now: Long) {
        val b = state.value
        if (b.prefs.shouldRemind(now, unlocks, briefCount, b.lastReminder)) {
            clock.reminder(unlocks.size)
            mutate { book, _ -> book.copy(lastReminder = now) }
            briefCount = 0
        }
    }
    fun dismissLight() = clock.dismissLight()

    fun unlock(now: Long) {
        if (state.value.prefs.collect) {
            unlocks.add(now)
            while (unlocks.isNotEmpty() && unlocks.first() < now - 10 * MINUTE) unlocks.removeFirst()
        }
        cloud?.checkFocus()
        refresh()
    }

    fun shown(now: Long) = mutate { book, _ -> book.copy(lastUnlockPromptAt = now) }

    fun screenOff() {
        mutate { b, _ -> b.clearedForScreenOff() }
        val now = System.currentTimeMillis()
        val last = unlocks.lastOrNull() ?: return
        val marks = if (now - last in 0..15_000 && readPermissions().usage) app.usageMarks(last, now) else null
        briefCount = if (marks != null && marks.none { it.signal == Signal.RESUME && !sensitive(it.pkg) }) briefCount + 1 else 0
    }

    @Synchronized fun receive(before: JsonObject, result: FocusData, check: () -> Unit): JsonObject {
        val b = state.value
        if (b.projection().wire() != before) throw CloudIssue("专注已变更，正在重新同步")
        check()
        val now = System.currentTimeMillis()
        val merged = mergeFocus(listOf(b.data.expire(now), result)).expire(now).let { doc ->
            val settled = doc.settings.withEntertainmentSettled(now)
            if (settled == doc.settings) doc else doc.copy(settings = settled)
        }
        val syncedPrefs = if (merged.settings.updatedAt > b.data.settings.updatedAt &&
            merged.settings.guardEnabled != b.data.settings.guardEnabled
        ) {
            b.prefs.copy(
                guard = merged.settings.guardEnabled,
                collect = b.prefs.collect || merged.settings.guardEnabled,
                remind = merged.settings.guardEnabled,
            )
        } else {
            b.prefs
        }
        save(b.copy(data = merged, prefs = syncedPrefs), publish = false)
        if (merged.settings.peaceActive(now)) reminders?.clearGuard()
        syncTickPending.set(true)
        return state.value.projection().wire()
    }

    // An ack or rule update runs strictly after Replica persists its checkpoint, avoiding LocalEdit races.
    fun onSynced() {
        if (syncTickPending.compareAndSet(true, false)) scope.launch { tick() }
    }
}

internal class FocusCloud(private val repo: () -> FocusRepository) : CloudScope {
    override val id = "focus"
    override val title = "专注与数字健康"
    override fun snapshot() = repo().state.value.projection().wire()
    override fun showHistoryDetail() = false
    private fun decode(value: JsonObject): FocusData {
        require(value["version"] == JsonPrimitive(1) && value["sessions"] is JsonArray)
        return focusJson.decodeFromJsonElement<FocusData>(value).checked()
    }
    override fun describe(data: JsonObject) = "专注和休息 · ${decode(data).sessions.size} 轮"
    override fun reconcile(local: JsonObject, heads: List<JsonObject>, first: Boolean, files: CloudFiles,
        restore: JsonObject?): JsonObject {
        files.checkActive()
        val now = System.currentTimeMillis()
        val previous = restore?.let { decode(it).expire(now) }?.let { saved ->
            val active = saved.latest()?.takeIf { it.active(now) }
            if (active == null) saved else saved.update(active.finish(now))
        }
        return mergeFocus(listOf(decode(local).expire(now)) + heads.map(::decode) + listOfNotNull(previous)).expire(now).let { doc ->
            val settled = doc.settings.withEntertainmentSettled(now)
            if (settled == doc.settings) doc else doc.copy(settings = settled)
        }.wire()
    }
    override fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit) =
        repo().receive(before, decode(result), checkActive)
    override fun afterSync() = repo().onSynced()
}
