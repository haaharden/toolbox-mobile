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
    val requested = active?.restrict == true && !elapsed && hasTargets
    val enabled = requested && now >= prefs.pausedUntil
    // A local pause must not turn a previously accepted round into a stale remote command.
    val runningGuard = executionId(active, executing, now, requested && perm.ready)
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
        if (state.value.hadSuppressedBanner()) settings.update { it.copy(unlockBannerEnabled = false) }
        mutate { book, _ -> book.retireDailyGuard() }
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

    @Synchronized fun redeemCatalogReward(
        item: RewardItem,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
        redemptionId: String = UUID.randomUUID().toString(),
    ): Result<RewardLedgerEntry> {
        if (item.globalUnlock) return Result.failure(IllegalArgumentException("已取消娱乐时长兑换"))
        return rewards.redeemReward(item.id, dayKey, nowMs, redemptionId = redemptionId)
    }

    fun redeemCustomReward(
        title: String,
        cost: Int,
        globalUnlock: Boolean,
        durationMinutes: Int,
        idempotencyKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Result<RewardLedgerEntry> {
        if (globalUnlock) return Result.failure(IllegalArgumentException("已取消娱乐时长兑换"))
        val dayKey = nowMs.local(ZoneId.systemDefault()).toLocalDate().toString()
        return rewards.redeemCustomReward(title, cost, false, durationMinutes, dayKey, idempotencyKey, nowMs)
    }

    override fun dismiss() = mutate { b, _ -> b.copy(finish = null) }
    override fun goals(edit: (Goals) -> Goals) = mutate { b, now ->
        b.copy(data = b.data.copy(settings = edit(b.data.settings).copy(updatedAt = maxOf(now, b.data.settings.updatedAt + 1))))
    }
    override fun preferences(edit: (Preferences) -> Preferences) {
        mutate { b, now ->
            val p = edit(b.prefs)
            val reset = p.collect != b.prefs.collect || p.periods != b.prefs.periods ||
                p.rules != b.prefs.rules || p.pausedUntil != b.prefs.pausedUntil ||
                p.guardAllApps != b.prefs.guardAllApps
            b.copy(prefs = p, observedSince = if (reset) 0 else b.observedSince,
                passes = if (p.rules != b.prefs.rules || p.periods != b.prefs.periods) emptyMap() else b.passes,
                data = if (p.share && !b.prefs.share || p.shareApps != b.prefs.shareApps)
                    b.data.copy(days = b.measured.values.sortedBy { it.day }.map { report(it, p).copy(updatedAt = now) })
                else b.data)
        }
        refresh(true)
    }

    fun pass(pkg: String, gate: Gate) = mutate { b, now ->
        b.copy(passes = b.passes + (pkg to gate.grant(now)))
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
        val settledSettings = expiredData.settings.retireEntertainment(now)
        val data = if (settledSettings == expiredData.settings) expiredData else expiredData.copy(settings = settledSettings)
        val r = data.latest()
        val active = r?.takeIf { it.active(now) }
        val p = changed.prefs
        val perm = readPermissions()
        permissions.value = perm
        // Bedtime coverage requires uninterrupted ability to enforce the selected period,
        // including the time just before it starts. Collection is independently optional.
        val guardOn = now >= p.pausedUntil && p.periods.any { it.enabled }
        if (!perm.ready || !guardOn || p.rules != old.prefs.rules || p.periods != old.prefs.periods ||
            (!p.guardAllApps && p.rules.none { it.value.entertainment }) || active?.resting == true) guardSince = 0
        else if (guardSince !in 1L..now) guardSince = now
        var next = changed.copy(data = data).resolveGuard(now, perm, hasTargets =
            active?.restrict == true &&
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
        val autoSince = rewards.data.value.pointsRules.autoSince
        val grants = if (autoSince in 1L..now) next.localData().awards(now, paid, autoSince) else emptyMap()
        val awarded = if (grants.isEmpty()) emptyMap() else rewards.applyEvents(grants.map { (key, value) ->
            PointEvent("", key.split(':')[1], awardTitle(key), value, true, source = key,
                onceIncludingRevoked = true, stableId = key)
        }, now).entries.associate { it.id to it.pointsDelta }
        val finish = if (closed && !r.resting && now - r.endedAt < 300_000) {
            val earned = rewards.data.value.ledger.filter { it.revokedAt == null }.associate { it.id to it.pointsDelta }
            Finish(r.id, data.earnedIn(r, earned), now)
        } else next.finish
        next = next.copy(paid = paid + awarded, finish = finish)
        save(next)
        cloud?.watchFocus(active != null)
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
        if (old.prefs != p || old.executing != next.executing || newOperation || old.passes != next.passes)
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

    fun unlock() {
        cloud?.checkFocus()
        refresh()
    }

    fun screenOff() = mutate { b, _ -> b.clearedForScreenOff() }

    @Synchronized fun receive(before: JsonObject, result: FocusData, check: () -> Unit): JsonObject {
        val b = state.value
        if (b.projection().wire() != before) throw CloudIssue("专注已变更，正在重新同步")
        check()
        val now = System.currentTimeMillis()
        val merged = mergeFocus(listOf(b.data.expire(now), result)).expire(now).let { doc ->
            val settled = doc.settings.retireEntertainment(now)
            if (settled == doc.settings) doc else doc.copy(settings = settled)
        }
        // guardEnabled belongs to the desktop. Sync cannot opt the phone into tracking.
        save(b.copy(data = merged), publish = false)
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
            val settled = doc.settings.retireEntertainment(now)
            if (settled == doc.settings) doc else doc.copy(settings = settled)
        }.wire()
    }
    override fun apply(before: JsonObject, result: JsonObject, checkActive: () -> Unit) =
        repo().receive(before, decode(result), checkActive)
    override fun afterSync() = repo().onSynced()
}
