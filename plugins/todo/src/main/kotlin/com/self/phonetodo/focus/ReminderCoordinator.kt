package com.self.phonetodo.focus

import android.app.KeyguardManager
import android.content.*
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.self.phonetodo.data.SettingsRepository
import com.self.phonetodo.data.usageMarks
import com.self.phonetodo.domain.MealRequest
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.model.PhoneTodoRuntimeHost
import com.self.phonetodo.overlay.UnlockBannerController
import com.self.phonetodo.reminder.*
import java.time.ZoneId
import kotlinx.coroutines.*

/** One main-thread arbiter for the foreground service, accessibility events and all deadlines. */
internal class ReminderCoordinator(
    private val owner: FocusRepository,
    private val settings: SettingsRepository,
    private val scheduler: ReminderScheduler,
    private val banner: UnlockBannerController,
    private val host: PhoneTodoRuntimeHost,
) {
    private val app = owner.app
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val power = app.getSystemService(PowerManager::class.java)
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    private val audio = app.getSystemService(AudioManager::class.java)
    private fun unlocked() = power.isInteractive && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked
    private val cycle = UnlockCycle(!unlocked())
    private var check: Job? = null
    private var deadline: Job? = null
    private var unlockCheck: Job? = null
    private var visible: GuardOverlay? = null
    private var lastWindow = ""
    private var lastWindowAt = 0L
    private var lastClass: String? = null
    private var external = emptySet<String>()
    private var lastCall = 0L
    private var removeListener: (() -> Unit)? = null
    private var lastProbe = 0L
    private var homeSince = 0L
    private var resumed = false
    private var enteringSince = 0L
    private var lastTop: Top? = null

    @Suppress("DEPRECATION")
    private fun handlers(intent: Intent) = runCatching {
        app.packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())
    private val homes by lazy { handlers(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)) }
    private fun home(pkg: String) = pkg in homes || pkg.contains("launcher", true)
    private fun own(pkg: String) = pkg == app.packageName

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!host.isTodoActive()) return
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> off()
                Intent.ACTION_SCREEN_ON -> {
                    host.syncReminders(fireMissed = true)
                    if (!unlocked() && !cycle.awaiting) off()
                    verifyUnlock(false)
                }
                Intent.ACTION_USER_PRESENT -> verifyUnlock(true)
            }
        }
    }

    fun start() {
        ContextCompat.registerReceiver(app, screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }, ContextCompat.RECEIVER_EXPORTED)
        if (Build.VERSION.SDK_INT >= 31) {
            val listener = AudioManager.OnModeChangedListener { mode ->
                if (mode != AudioManager.MODE_NORMAL) interruptCall()
                else if (cycle.interrupted) lastCall = System.currentTimeMillis()
            }
            runCatching {
                audio.addOnModeChangedListener(app.mainExecutor, listener)
                removeListener = { audio.removeOnModeChangedListener(listener) }
            }
        }
        scope.launch {
            StrongAlertAudioController.ringing.collect { id ->
                if (id != null) {
                    cancelPending()
                    dismiss()
                    while (isActive && StrongAlertAudioController.isActiveFor(id)) {
                        if (Interruptions.inCall(app)) interruptCall()
                        delay(200)
                    }
                } else {
                    // Also restores a persisted pass when the process starts mid-session.
                    resumePass()
                }
            }
        }
    }

    fun stop() {
        runCatching { app.unregisterReceiver(screen) }
        runCatching { removeListener?.invoke() }
        scope.launch {
            dismiss()
            Interruptions.callWindow = false
            scope.cancel()
        }
    }

    private fun off() {
        unlockCheck?.cancel()
        cancelPending()
        dismiss()
        external = emptySet()
        homeSince = 0
        lastWindow = ""
        lastClass = null
        lastTop = null
        if (cycle.off()) host.onScreenOff()
    }

    private fun verifyUnlock(present: Boolean) {
        if (!cycle.awaiting || !present && unlockCheck?.isActive == true) return
        unlockCheck?.cancel()
        val began = System.currentTimeMillis()
        unlockCheck = scope.launch {
            // Some keyguards send USER_PRESENT just before releasing their lock.
            repeat(8) {
                if (!present || it > 0) delay(140)
                if (!unlocked()) return@repeat
                val now = System.currentTimeMillis()
                val evidence = present || owner.readPermissions().usage && withContext(Dispatchers.IO) {
                    recentUnlock(app.usageMarks(began - 350, now + 1).orEmpty(), now, began - 350)
                }
                if (!cycle.unlock(now, unlocked(), evidence)) return@repeat
                host.onPhoneUnlocked(now)
                if (Interruptions.inCall(app)) interruptCall()
                else if (cycle.fresh) plan(Occasion.UNLOCK, (now + 650 - System.currentTimeMillis()).coerceAtLeast(120))
                return@launch
            }
        }
    }

    /** A content receipt may arrive before USER_PRESENT, after the card, or in a new process. */
    fun entry() {
        val now = System.currentTimeMillis()
        val cold = cycle.lastUnlock == 0L && !cycle.awaiting && owner.readPermissions().usage &&
            recentUnlock(app.usageMarks(now - 4_000, now + 1).orEmpty(), now)
        cycle.tap(now, visible?.surface == Surface.APP, cold)
        cancelPending()
        dismiss()
        external = emptySet()
        homeSince = 0
        enteringSince = now
        if (resumed) cycle.arrive()
        watch()
    }

    fun activity(active: Boolean) {
        resumed = active
        if (active) {
            if (cycle.awaiting && unlocked()) verifyUnlock(false)
            arrive()
        } else if (cycle.protected) {
            // A pause can be a chooser, camera or a notification shade. Only foreground evidence ends the visit.
            watch()
        }
    }

    private fun arrive() {
        if (!cycle.protected) return
        cycle.arrive()
        homeSince = 0
    }

    fun media(camera: Boolean) {
        if (!cycle.protected) return
        val intent = if (camera) Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            else Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        external = handlers(intent) + if (camera) emptySet() else setOf("com.android.documentsui", "com.google.android.documentsui")
    }

    fun returned() { external = emptySet() }

    private fun child(pkg: String, cls: String?) = cycle.protected && (
        pkg.contains("permissioncontroller") || cls.orEmpty().contains("GrantPermissions") ||
        pkg in external || external.isNotEmpty() && (pkg.contains("providers.media") ||
            cls.orEmpty().contains("ResolverActivity") || cls.orEmpty().contains("ChooserActivity")))

    private fun cancelPending() {
        check?.cancel()
        check = null
        deadline?.cancel()
        deadline = null
    }

    private fun dismiss() {
        visible?.hide()
        visible = null
        banner.removeCurrentViewImmediate()
    }

    private fun interruptCall() {
        lastCall = System.currentTimeMillis()
        cycle.interrupt()
        cancelPending()
        dismiss()
        if (StrongAlertAudioController.activeTodoIdOrNull() != null) {
            StrongAlertAudioController.stop()
            StrongAlertOverlayController.dismiss()
        }
    }

    private fun passPending(): Boolean {
        val book = owner.state.value
        val now = System.currentTimeMillis()
        return book.hasRecentPass(now) && now >= book.prefs.pausedUntil &&
            book.current(now)?.resting != true && owner.readPermissions().ready &&
            StrongAlertAudioController.activeTodoIdOrNull() == null
    }

    fun resumePass() {
        scope.launch {
            if (passPending() && visible == null) plan(Occasion.FOREGROUND, 350)
        }
    }

    fun lostPermission() { scope.launch { Interruptions.callWindow = false; cancelPending(); dismiss() } }
    fun rulesChanged() {
        scope.launch {
            if (cycle.awaiting || cycle.fresh || cycle.protected || cycle.interrupted) return@launch
            deadline?.cancel()
            if (visible?.surface == Surface.APP) dismiss()
            if (visible == null) plan(Occasion.FOREGROUND, 350)
        }
    }

    fun window(pkg: String, cls: String?) {
        if (isCallWindow(pkg, cls)) {
            Interruptions.callWindow = true
            interruptCall()
            return
        }
        if (pkg.isBlank()) {
            cancelPending()
            dismiss()
            resumePass()
            return
        }
        // Own overlay and transient system events do not prove a task change.
        if (own(pkg) && cls != "com.self.toolbox.ToolboxActivity") return
        if (isTransientSystemWindow(pkg, cls) && !unsafeWindow(pkg, cls)) return
        val now = System.currentTimeMillis()
        val changed = pkg != lastWindow || cls != lastClass
        val widget = cls.isNullOrBlank() || cls.startsWith("android.widget.") || cls.startsWith("android.view.")
        if (widget && !unsafeWindow(pkg, cls)) return
        if (Interruptions.callWindow && !widget) {
            Interruptions.callWindow = false
            lastCall = now
        }
        if (Interruptions.inCall(app)) { interruptCall(); return }
        if (widget || unsafeWindow(pkg, cls) || !own(pkg) && isHardSafetyForeground(pkg, cls)) {
            if (!child(pkg, cls)) {
                cancelPending()
                dismiss()
                if (!cycle.protected) cycle.interrupt()
            }
            if (!widget) { lastWindow = pkg; lastClass = cls }
            return
        }
        lastWindow = pkg
        lastClass = cls
        if (changed) lastWindowAt = now
        if (!unlocked() || cycle.awaiting) return
        if (cycle.protected) {
            if (own(pkg)) arrive() else {
                if (home(pkg) && homeSince == 0L) homeSince = now
                if (!child(pkg, cls)) watch()
            }
            return // Verified exits, including exits from the camera, go through watch().
        }
        if (cycle.interrupted) {
            // The window restored by hang-up is not a new request to use the phone.
            if (!changed || now - lastCall < 1_000 || home(pkg)) return
            cycle.explicitUse()
        }
        if (cycle.fresh) {
            if (changed) plan(Occasion.UNLOCK, maxOf(320L, cycle.lastUnlock + 650 - now))
            return
        }
        if (visible != null && (visible?.pkg == pkg || own(pkg))) return
        if (changed && !own(pkg)) {
            if (visible != null || banner.visible) dismiss()
            plan(Occasion.FOREGROUND, 390)
        } else if (changed && own(pkg)) {
            cancelPending()
        }
    }

    private fun plan(reason: Occasion, wait: Long) {
        if (cycle.awaiting || cycle.protected || cycle.interrupted || !unlocked()) return
        if (cycle.fresh && reason != Occasion.UNLOCK) return
        check?.cancel()
        check = scope.launch {
            delay(wait)
            try {
                if (cycle.protected || cycle.interrupted || !unlocked() || visible != null) return@launch
                val now = System.currentTimeMillis()
                val book = owner.state.value
                val hasProtection = book.current(now)?.restrict == true || book.prefs.periods.any { it.enabled }
                // Do not query the foreground on everyday app switches without a reason.
                if (!hasProtection && (reason != Occasion.UNLOCK ||
                        !settings.settings.value.unlockBannerEnabled && scheduler.mealRequest(now) == null)) {
                    cycle.claim(reason)
                    return@launch
                }
                val top = readGuardForeground(
                    passPending = { reason == Occasion.FOREGROUND && unlocked() && passPending() },
                    probe = {
                        foreground()?.takeUnless {
                            isTransientSystemWindow(it.pkg, it.cls) ||
                                waitForWindowChange(it.pkg, lastWindow, System.currentTimeMillis() - lastWindowAt)
                        }
                    },
                )
                if (!cycle.claim(reason) || top == null) return@launch
                evaluate(top, reason)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Revoked permission, a disappearing window or an unavailable service.
                dismiss()
                owner.guardInterrupted()
            }
        }
    }

    private data class Top(val pkg: String, val cls: String?)

    private suspend fun foreground(): Top? {
        if (!owner.readPermissions().usage) return null
        val book = owner.state.value
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val date = now.local(zone).toLocalDate()
        return withContext(Dispatchers.IO) {
            val marks = app.usageMarks(date.start(zone) - LIMIT, now + 1, safety = true) ?: return@withContext null
            val measured = measure(marks, date, zone, now + 1, book.prefs, book.data.intervals(now, zone)[date].orEmpty(),
                book.observedSince, book.measured[date.toString()]?.apps.orEmpty(), liveForeground = true)
                ?: return@withContext null
            val pkg = measured.top?.takeUnless { measured.split } ?: return@withContext null
            val cls = marks.lastOrNull { it.signal == Signal.RESUME && it.pkg == pkg }?.windowClass
            Top(pkg, cls)
        }
    }

    // A visible card only needs a change check. Rebuild full-day app totals on actual transitions.
    private suspend fun observedTop(now: Long): Top? {
        val previous = lastTop
        val from = lastProbe
        lastProbe = now
        if (previous != null && now - from in 1..2_000) {
            val changed = withContext(Dispatchers.IO) { app.usageMarks(from, now + 1)?.isNotEmpty() }
            if (changed == false) return previous
            if (changed == null) return null
        }
        return foreground().also { lastTop = it }
    }

    private fun safe(top: Top): Boolean {
        if (!unlocked() || Interruptions.inCall(app) || cycle.protected || cycle.interrupted ||
            StrongAlertAudioController.activeTodoIdOrNull() != null) return false
        if (resumed && !own(top.pkg)) return false
        if (isTransientSystemWindow(top.pkg, top.cls) || unsafeWindow(top.pkg, top.cls)) return false
        if (top.pkg == lastWindow && unsafeWindow(top.pkg, lastClass)) return false
        return own(top.pkg) || !isHardSafetyForeground(top.pkg, top.cls)
    }

    private fun evaluate(top: Top, reason: Occasion) {
        if (!safe(top)) return
        val pkg = top.pkg
        lastTop = top
        val now = System.currentTimeMillis()
        val b = owner.state.value
        val perm = owner.readPermissions()
        val at = now.local(ZoneId.systemDefault())
        val round = b.current(now)
        val pass = b.passes[pkg]
        val guarded = round?.resting != true && now >= b.prefs.pausedUntil &&
            (b.executing != null && b.executing == round?.id || b.prefs.protected(at))
        val gate = if (guarded && !home(pkg) && !own(pkg) && app.eligible(pkg))
            b.prefs.gate(pkg, at, round, b.executing, pass) else null
        val meal = if (reason == Occasion.UNLOCK) scheduler.mealRequest(now) else null
        val decision = choosePresentation(reason, guarded, gate != null, meal != null, perm.ready,
            perm.overlay, perm.usage, settings.settings.value.unlockBannerEnabled &&
                now >= b.prefs.pausedUntil && round?.resting != true)
        // Keep a future period boundary even while the current foreground is unrestricted.
        val edge = listOfNotNull(
            round?.endsAt,
            pass?.until?.takeIf { guarded && pass.mode != "daily" },
            b.prefs.pausedUntil,
            b.prefs.periods.mapNotNull { it.nextChange(at) }.minOrNull(),
        ).filter { it > now }.minOrNull()
        deadline?.cancel()
        if (edge != null) deadline = scope.launch {
            delay(edge - now + 120)
            if (cycle.protected || cycle.awaiting || cycle.interrupted) return@launch
            if (visible?.surface == Surface.APP) dismiss()
            // lastWindow may be empty or stale even when the app is still in use.
            // Always verify the live foreground before deciding whether to show a card.
            if (visible == null) plan(Occasion.FOREGROUND, 100)
        }
        if (decision.surface == Surface.NONE) return
        dismiss()
        if (decision.surface == Surface.BANNER) {
            banner.onPhoneUnlocked()
            watch()
            return
        }
        val request = meal?.takeIf { decision.meal }
        val overlay = GuardOverlay(owner, pkg, decision.surface, request, gate, round, settings.settings.value.themeMode,
            valid = {
                safe(top) && owner.readPermissions().let { it.overlay && it.usage && (decision.surface == Surface.MEAL || it.connected) }
            }, finish = ::dismiss, photo = ::photo, skip = {
                scheduler.markMeal(it, skipped = true)
                dismiss()
            }, drawn = {
                if (request != null) scheduler.markMeal(request)
            })
        visible = overlay
        overlay.show()
        watch()
    }

    private fun photo(request: MealRequest) {
        if (scheduler.mealRequest(System.currentTimeMillis(), false) != request) return
        val intent = ReminderEntry.issue(app, ReminderEntry.capture(app, request, true), -1)
        // Transfer only after Android accepted the user gesture. A failed launch grants nothing.
        runCatching { app.startActivity(intent) }.onSuccess { entry() }
    }

    private var watcher: Job? = null
    private fun watch() {
        if (watcher?.isActive == true) return
        watcher = scope.launch {
            while (isActive && (visible != null || banner.visible || cycle.protected)) {
                delay(170)
                // No polling during a normal editing session. Resume checking on an actual transition.
                if (cycle.protected && resumed && cycle.entered && external.isEmpty()) break
                if (!unlocked()) {
                    if (!cycle.awaiting) off()
                    continue
                }
                if (Interruptions.inCall(app)) { interruptCall(); if (!cycle.protected) break; continue }
                val now = System.currentTimeMillis()
                val p = owner.readPermissions()
                val current = visible
                if (!p.usage || !p.overlay || current != null && current.surface != Surface.MEAL && !p.connected) {
                    dismiss()
                    if (!p.usage || !cycle.protected) break
                }
                current?.tick(now)
                current?.meal?.let {
                    if (scheduler.mealRequest(now, false) != it) {
                        if (current.surface == Surface.MEAL) dismiss() else current.expireMeal()
                    }
                }
                if (now - lastProbe in 0..300 && homeSince == 0L) continue
                val top = observedTop(now)
                if (!unlocked() || cycle.awaiting) continue
                if (current !== visible) continue
                if (cycle.protected) {
                    if (top == null || own(top.pkg) || child(top.pkg, top.cls)) {
                        if (top != null) cycle.arrive()
                        homeSince = 0
                        continue
                    }
                    if (isTransientSystemWindow(top.pkg, top.cls)) continue
                    if (!cycle.entered) {
                        // If the OS declined an overlay launch, restore the original decision without granting a pass.
                        if (now - enteringSince < 5_000) continue
                        cycle.arrive()
                    }
                    if (home(top.pkg)) {
                        if (homeSince == 0L) homeSince = now
                        if (now - homeSince < 700) continue
                    }
                    val reason = cycle.leave() ?: continue
                    external = emptySet()
                    homeSince = 0
                    if (safe(top)) plan(reason, 0)
                } else if (top == null || !safe(top) || current != null && top.pkg != current.pkg) {
                    dismiss()
                    if (top != null && safe(top) && !own(top.pkg)) plan(Occasion.FOREGROUND, 300)
                }
            }
        }
    }
}
