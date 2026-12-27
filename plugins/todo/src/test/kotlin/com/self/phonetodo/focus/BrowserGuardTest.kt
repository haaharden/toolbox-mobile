package com.self.phonetodo.focus

import com.self.phonetodo.domain.focus.*
import java.time.LocalDate
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class BrowserGuardTest {
    private val chrome = "com.android.chrome"
    private val prefs = Preferences(collect = true, guard = true)
    private val day = LocalDate.parse("2026-12-22")
    private val start = day.start(rewardZone)

    @Test fun installedAndPreinstalledChromeFollowTheSameRules() {
        for (system in listOf(true, false)) {
            val eligible = eligibleGuardApp(chrome, "Chrome", system, protectedHandler = false, launchable = true)
            assertTrue(eligible)
            assertEquals("专注时限制", appRuleStatusLabel(null, prefs.guardAllApps, eligible))
        }
        assertTrue(prefs.shouldGuardApp(chrome))
        val selectedOnly = prefs.copy(guardAllApps = false)
        assertFalse(selectedOnly.shouldGuardApp(chrome))
        val selected = selectedOnly.copy(rules = mapOf(chrome to AppRule(Group.DISTRACTING)))
        assertTrue(selected.shouldGuardApp(chrome))
        val round = Round.start(start, 25, true)
        assertNull(selected.gate(chrome, start.local(rewardZone), null, null, null))
        assertNotNull(selected.gate(chrome, start.local(rewardZone), round, round.id, null))
        val necessary = prefs.copy(rules = mapOf(chrome to AppRule(Group.NECESSARY)))
        assertFalse(necessary.shouldGuardApp(chrome))
        assertNull(necessary.gate(chrome, start.local(rewardZone), round, round.id, null))
    }

    @Test fun browserExceptionDoesNotGrantAccessToOtherSystemOrSafetySurfaces() {
        fun systemApp(pkg: String) = eligibleGuardApp(pkg, "Browser", true, false, true)
        assertTrue(systemApp("com.miui.browser"))
        assertTrue(systemApp("com.sec.android.app.sbrowser"))
        for (pkg in listOf("com.android.chrome.helper", "com.android.webview", "com.android.systemui",
            "com.miui.securitycenter", "com.android.dialer", "com.android.settings", "example.preinstalled")) {
            assertFalse(pkg, systemApp(pkg))
        }
        assertFalse(eligibleGuardApp(chrome, "Chrome", true, protectedHandler = true, launchable = true))
        assertFalse(eligibleGuardApp(chrome, "Chrome", true, protectedHandler = false, launchable = false))
        assertFalse(eligibleGuardApp(chrome, "系统支付", true, protectedHandler = false, launchable = true))
        assertTrue(unsafeWindow(chrome, "org.chromium.PaymentActivity"))
        assertFalse(unsafeWindow(chrome, "org.chromium.chrome.browser.ChromeTabbedActivity"))
    }

    @Test fun temporaryPassIsScopedToTheChosenAppAndRound() {
        val round = Round.start(start, 25, true)
        val gate = prefs.gate(chrome, start.local(rewardZone), round, round.id, null)!!
        val pass = gate.grant(start)
        assertEquals(start + 120_000L, pass.until)
        assertNull(prefs.gate(chrome, (pass.until - 1).local(rewardZone), round, round.id, pass))
        assertEquals(1, prefs.gate(chrome, pass.until.local(rewardZone), round, round.id, pass)?.renewals)
        assertNotNull(prefs.gate("example.video", start.local(rewardZone), round, round.id, null))
        val next = Round.start(start + MINUTE, 25, true)
        assertNotNull(prefs.gate(chrome, next.startedAt.local(rewardZone), next, next.id, pass))
        assertNull(prefs.gate(chrome, round.endsAt.local(rewardZone), round, round.id, pass))
    }

    @Test fun switchingToAnExemptWindowDropsStaleForegroundEvidence() {
        val launcher = "example.launcher"
        assertTrue(waitForWindowChange(chrome, launcher, 400))
        assertFalse(waitForWindowChange(chrome, chrome, 400))
        assertFalse(waitForWindowChange(chrome, "", 400))
        assertFalse(waitForWindowChange(chrome, launcher, GUARD_PASS_MS))
    }

    @Test fun recentPassOnReconnectDoesNotPollForAnOldOrClearedPass() {
        val until = start + GUARD_PASS_MS
        val shared = FocusBook(unlockPassUntil = until)
        val daily = FocusBook(passes = mapOf(chrome to Pass(until, "daily", 0)))
        val scheduled = FocusBook(passes = mapOf(chrome to Pass(until, "schedule", 0)))
        assertFalse(shared.hasRecentPass(start))
        assertFalse(daily.hasRecentPass(start))
        assertTrue(scheduled.hasRecentPass(start))
        assertTrue(scheduled.hasRecentPass(until + 5_000))
        assertFalse(scheduled.hasRecentPass(until + MINUTE + 1))
    }

    @Test fun missingForegroundAtExpiryRetriesBeyondTheInitialProbes() = runTest {
        var probes = 0
        val app = readGuardForeground(passPending = { true }) {
            if (++probes < 6) null else chrome
        }
        assertEquals(chrome, app)
        assertEquals(6, probes)
        var waiting = true
        val none = readGuardForeground<String>(passPending = { waiting }) {
            if (++probes == 10) waiting = false
            null
        }
        assertNull(none)
        assertEquals(10, probes)
    }

    @Test fun lockingDuringAnUnknownForegroundCancelsTheRetry() = runTest {
        var probes = 0
        val check = launch { readGuardForeground<String>({ true }) { probes++; null } }
        delay(500)
        check.cancelAndJoin()
        delay(2_000)
        assertEquals(3, probes)
    }

    @Test fun midnightWithoutANewActivityKeepsOnlyTheLiveVerifiedForeground() {
        val opened = Mark(start - MINUTE, Signal.RESUME, chrome)
        fun measureAtMidnight(vararg events: Mark, live: Boolean = true) =
            measure(events.toList(), day, rewardZone, start + MINUTE, prefs, emptyList(), start, liveForeground = live)
        assertNull(measureAtMidnight(opened, live = false))
        assertEquals(chrome, measureAtMidnight(opened)?.top)
        assertNull(measureAtMidnight(opened, Mark(start - 1, Signal.LOCK))?.top)
        assertTrue(measureAtMidnight(opened, Mark(start - 1, Signal.RESUME, "second.app"))!!.split)
    }
}
