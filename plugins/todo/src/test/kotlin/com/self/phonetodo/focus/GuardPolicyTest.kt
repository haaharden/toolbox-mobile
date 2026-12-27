package com.self.phonetodo.focus

import com.self.phonetodo.ui.focus.Span
import com.self.phonetodo.ui.focus.compareUsage
import com.self.phonetodo.ui.focus.status

import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.data.PointEvent
import com.self.phonetodo.data.LegacyRewardReplay
import com.self.phonetodo.domain.RewardEngine
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GuardPolicyTest {
    @get:Rule val temp = TemporaryFolder()
    private val date = LocalDate.parse("2026-12-14")
    private val zone = rewardZone
    private val base = date.start(zone)
    private val video = "example.video"
    private val news = "example.news"
    private val prefs = Preferences(collect = true, guard = true,
        rules = mapOf(video to AppRule(Group.HOOKED), news to AppRule(Group.DISTRACTING)))
    private fun mark(ms: Long, signal: Signal, pkg: String = "") = Mark(base + ms, signal, pkg)
    private fun report(vararg m: Mark, now: Long = 60_000) = measure(m.toList(), date, zone, base + now, prefs,
        listOf(Segment("sample", base, base + MINUTE, true)), base)!!

    @Test fun desktopFixtureRoundTrip() {
        val file = File("src/test/kotlin/com/self/phonetodo/focus/desktop-fixture.json")
        val value = focusJson.parseToJsonElement(file.readText()).jsonObject
        val data = focusJson.decodeFromJsonElement<FocusData>(value).checked()
        assertEquals(value, data.wire())
        assertEquals(data, mergeFocus(listOf(data, data)))
        val round = data.sessions.single()
        val stop = data.update(round.finish(round.updatedAt + 500))
        assertEquals(stop, mergeFocus(listOf(data, stop)))
    }

    @Test fun screenOnIsNotUnlockAndLockCutsTime() {
        val row = report(mark(0, Signal.LOCK), mark(500, Signal.ON), mark(1200, Signal.UNLOCK),
            mark(1300, Signal.UNLOCK), mark(2000, Signal.RESUME, video), mark(5000, Signal.OFF),
            mark(6000, Signal.ON), mark(7000, Signal.LOCK))
        assertEquals(1, row.unlocks)
        assertEquals(3800L, row.screen)
        assertEquals(3000L, row.hours.sum())
        assertNull(row.top)
        assertEquals(0, report(mark(1000, Signal.ON), mark(2000, Signal.OFF)).unlocks)
    }

    @Test fun splitAndActivityNavigationNeverDoubleCount() {
        val row = report(mark(0, Signal.RESUME, video), mark(1500, Signal.PAUSE, video),
            mark(1650, Signal.RESUME, video), mark(1800, Signal.RESUME, video),
            mark(3000, Signal.RESUME, news), mark(6000, Signal.PAUSE, news), mark(7000, Signal.LOCK))
        assertEquals(1, row.apps.getValue(video).opens)
        assertEquals(1, row.apps.getValue(news).opens)
        assertEquals(2, row.focusOpens)
        assertEquals(6850L, row.apps.values.sumOf { it.millis })
        assertEquals(6850L, row.longestFun)
        assertTrue(report(mark(0, Signal.RESUME, video), mark(2000, Signal.RESUME, news)).split)
        assertEquals(0, report(mark(0, Signal.RESUME, news), mark(100, Signal.PAUSE, news)).focusOpens)
    }

    @Test fun bootOnDeviceWithoutKeyguardNeedsNoInventedUnlock() {
        val row = report(mark(0, Signal.REBOOT), mark(1000, Signal.RESUME, video))
        assertEquals(video, row.top)
        assertEquals(0, row.unlocks)
        assertNull(row.phone().unlocks)
        assertEquals(59000L, row.screen)
        assertFalse(row.complete)
    }

    @Test fun midnightCarryAndDstUseElapsedTime() {
        val m = report(mark(-10_000, Signal.RESUME, video), mark(1200, Signal.OFF))
        assertEquals(1200L, m.hours.sum())
        assertEquals(0, m.apps.getValue(video).opens)
        val west = ZoneId.of("America/New_York")
        val day = LocalDate.parse("2026-11-01")
        var duration = 0L
        sliceHours(day.start(west), day.plusDays(1).start(west), west) { _, a, b -> duration += b - a }
        assertEquals(25 * 3600_000L, duration)
        assertNull(measure(emptyList(), date, zone, base + LIMIT, prefs, emptyList(), base))
    }

    @Test fun optInPauseAndProtectedPackages() {
        val at = base.local(zone)
        val round = Round.start(base, 25, true)
        assertNull(prefs.gate("other.app", at, null, null, null))
        assertEquals(round.id, prefs.gate("other.app", at, round, round.id, null)?.mode)
        val excepted = prefs.copy(rules = prefs.rules + ("other.app" to AppRule(Group.NECESSARY)))
        assertNull(excepted.gate("other.app", at, round, round.id, null))
        assertNull(prefs.copy(guardAllApps = false).gate("other.app", at, round, round.id, null))
        for (system in listOf(
            "com.android.settings", "com.self.toolbox", "com.google.android.apps.maps",
            "com.eg.android.AlipayGphone", "com.unionpay", "com.icbc.bank",
            "com.android.dialer", "com.android.incallui", "com.android.camera",
            "com.google.android.inputmethod.latin",
            "com.example.phone", "com.example.wallet", "com.example.launcher",
        ))
            assertTrue(system, sensitive(system))
        assertFalse(sensitive("com.tencent.mm"))
        assertFalse(sensitive("com.tencent.mobileqq"))
        assertNull(prefs.copy(pausedUntil = base + 600).gate(video, at, round, round.id, null))
        assertNull(prefs.gate(video, at, Round.start(base, 5, false, true), null, null))
        assertNull(prefs.gate(video, at, round, null, null))
        assertNull(prefs.gate(video, at, Round.start(base, 5, false), null, null))
        assertNotNull(prefs.copy(guard = false, collect = false).gate(video, at, round, round.id, null))
    }

    @Test fun noDailyGateEvenWithLegacySettingsAndExpiredPass() {
        val cap = prefs.copy(remind = true, rules = mapOf(video to AppRule(Group.HOOKED, limitMin = 10)))
        val legacyPass = Pass(base + 2 * MINUTE, "daily", 3)
        val book = FocusBook(data = FocusData(settings = Goals(guardEnabled = true, peaceUntil = base + MINUTE)),
            prefs = cap, passes = mapOf(video to legacyPass), unlockPassUntil = legacyPass.until)
        for (now in listOf(base, base + MINUTE, base + 2 * MINUTE, base + 50 * MINUTE)) {
            assertNull(book.prefs.gate(video, now.local(zone), null, null, legacyPass))
        }
        assertFalse(book.hasRecentPass(base))
    }

    @Test fun schedulesAndRoundPassesAreIndependentOfCollectionAndLegacySettings() {
        val schedule = Protection("夜间", 23 * 60, 6 * 60, enabled = true)
        val scheduled = prefs.copy(guard = false, collect = false, periods = listOf(schedule))
        val at = base.local(zone)
        val first = scheduled.gate(video, at, null, null, null)!!
        assertEquals("schedule", first.mode)
        assertNull(scheduled.gate("another.app", at, null, null, null))
        val pass = first.grant(base)
        assertNull(scheduled.gate(video, at.plusMinutes(1), null, null, pass))
        assertEquals(1, scheduled.gate(video, at.plusMinutes(2), null, null, pass)?.renewals)
        assertNull(scheduled.gate(video, at.plusHours(6), null, null, pass))
        val round = Round.start(base, 25, true)
        assertEquals(round.id, scheduled.gate(video, at, round, round.id, pass)?.mode)
        assertNull(scheduled.gate(video, at, Round.start(base, 5, false, rest = true), null, null))
    }

    @Test fun localPauseResumesAnAcceptedRoundWithoutEnablingUsageCollection() {
        val round = Round.start(base, 45, true)
        val ready = Permissions(usage = true, overlay = true, connected = true)
        val initial = FocusBook(data = FocusData(sessions = listOf(round)))
        val running = initial.resolveGuard(base, ready, hasTargets = true)
        assertEquals("applied", running.data.ack?.status)
        assertFalse(running.prefs.collect)
        val paused = running.copy(prefs = running.prefs.copy(pausedUntil = base + 30 * MINUTE))
            .resolveGuard(base + 3 * MINUTE, ready, hasTargets = true)
        assertEquals("disabled", paused.data.ack?.status)
        assertNull(paused.prefs.gate(video, base.local(zone), round, paused.executing, null))
        assertEquals("applied", paused.resolveGuard(base + 30 * MINUTE, ready, true).data.ack?.status)
    }

    @Test fun lateStartRevocationAndEmergencyExpiry() {
        val r = Round.start(base, 45, true)
        assertNull(executionId(r, null, base + 121_000, true))
        assertNull(executionId(r, r.id, base + MINUTE, false))
        assertEquals(r.id, executionId(r, null, base, true))
        assertEquals(r.id, executionId(r, r.id, base + 3 * MINUTE, true))
        assertNull(executionId(r, r.id, r.endsAt, true))
        val gate = prefs.gate(video, base.local(zone), r, r.id, Pass(base + LIMIT, "daily", 0))!!
        assertEquals(r.id, gate.mode)
        val pass = gate.grant(base)
        assertEquals(base + 2 * MINUTE, pass.until)
        assertNotNull(prefs.gate(video, pass.until.local(zone), r, r.id, pass))
        val stale = FocusBook(data = FocusData(sessions = listOf(r), ack = Receipt(r.id, r.opId, "applied", base)), executing = r.id)
        assertTrue(stale.status(base).contains("已生效"))
        assertFalse(stale.status(base + 91_000).contains("已生效"))
        assertFalse(stale.copy(data = stale.data.update(r.extend(5, base))).status(base).contains("已生效"))
    }

    @Test fun overnightProtectionUsesTheStartingWeekday() {
        val schedule = Protection("睡前", 23 * 60, 6 * 60, setOf(1), true)
        val monday = base.local(zone)
        assertTrue(schedule.matches(monday.plusHours(23)))
        assertEquals(base + 23 * 3600_000L, schedule.nextChange(monday))
        assertEquals(base + 30 * 3600_000L, schedule.nextChange(monday.plusHours(23)))
        assertTrue(schedule.matches(monday.plusDays(1).plusHours(3)))
        assertFalse(schedule.matches(monday.plusDays(1).plusHours(6)))
        assertFalse(schedule.matches(monday.plusHours(3)))
    }

    @Test fun bedtimeNeedsContinuousGuardAndCatchesInteriorMinutes() {
        val schedule = Protection("睡前", 22 * 60 + 10, 22 * 60 + 30, setOf(1), true)
        val bedtime = prefs.copy(guard = false, periods = listOf(schedule))
        fun day(pkg: String, since: Long) = measure(listOf(mark(0, Signal.UNLOCK),
            mark(22 * 60 * MINUTE, Signal.RESUME, pkg), mark(23 * 60 * MINUTE, Signal.OFF)),
            date, zone, base + 24 * 60 * MINUTE, bedtime, emptyList(), base, guardSince = since)!!
        assertEquals(true, day("example.reader", base).bedtimeMet)
        assertEquals(false, day(video, base).bedtimeMet)
        assertNull(day("example.reader", 0).bedtimeMet)
        val resumed = day("example.reader", base + (22 * 60 + 20) * MINUTE)
        assertTrue(resumed.complete)
        assertNull(resumed.bedtimeMet)
    }

    @Test fun privacyAndCompleteness() {
        val m = report(mark(0, Signal.RESUME, video), mark(5000, Signal.OFF))
        val data = FocusData(days = listOf(m.phone(mapOf(video to "视频"))))
        val b = FocusBook(prefs = prefs, data = data, measured = mapOf(m.day to m))
        assertFalse(b.projection().wire().toString().contains("视频"))
        val share = b.copy(prefs = prefs.copy(share = true))
        assertTrue(share.projection().days.single().apps.isEmpty())
        val json = share.copy(prefs = prefs.copy(share = true, shareApps = true)).projection().wire().toString()
        assertTrue(json.contains("视频"))
        assertFalse(json.contains(video))
        assertFalse(data.days.single().complete)
        assertTrue(compareUsage(data.days, Span(date, date), Span(date, date).before()).contains("暂不比较"))
    }

    @Test fun partialLegacySessionsCannotPayZeroUnlockAndDefaultTiersDoNotStack() {
        val partial = report(mark(0, Signal.RESUME, video))
        val complete = report(mark(-10_000, Signal.LOCK), mark(1000, Signal.UNLOCK),
            mark(5000, Signal.OFF), now = 24 * 60 * MINUTE)
        assertTrue(complete.canSettleUsage)
        assertFalse(complete.copy(unlockEvidence = false).canSettleUsage)
        assertFalse(complete.copy(complete = false).canSettleUsage)
        val rewards = LegacyRewardReplay(temp.newFolder()).apply { setAutoPointsEnabled(true, 1L) }
        assertEquals(0, rewards.settlePhoneUsageForDay(date.toString(), 0, partial.screen,
            hasData = partial.canSettleUsage).totalPoints)
        assertTrue(rewards.data.value.ledger.isEmpty())
        assertEquals(30, rewards.settlePhoneUsageForDay(date.toString(), 1, complete.screen,
            hasData = complete.canSettleUsage, focusUnlockGoal = true).totalPoints)
        assertEquals("rule_usage_screen_120", rewards.data.value.ledger.single().ruleId)
    }

    @Test fun stableLedgerIdsAndReplaySurviveRestart() {
        val path = temp.newFolder()
        val key = "focus-v1:2026-12-14:m1"
        val events = listOf(PointEvent("", date.toString(), "专注", 3, true, source = key, onceIncludingRevoked = true, stableId = key))
        val repo = LegacyRewardReplay(path).apply { setAutoPointsEnabled(true, 1L) }
        assertEquals(3, repo.applyEvents(events, base).totalPoints)
        assertEquals(0, LegacyRewardReplay(path).applyEvents(events, base + 1).totalPoints)
        val rows = repo.data.value.ledger
        assertEquals(1, RewardEngine.normalizeLedger(rows + rows).count { it.id == key })
    }

    @Test fun legacyLedgerRecordsRemainReadable() {
        val path = temp.newFolder()
        val rewards = LegacyRewardReplay(path).apply { setAutoPointsEnabled(true, 1L) }
        // Insufficient balance must be rejected without writing ledger.
        assertTrue(rewards.redeemPoints(40, "安心玩 30 分钟", "免打扰", date.toString(), base).isFailure)
        assertTrue(rewards.data.value.ledger.isEmpty())

        // Earn 50 points, then redeem 40 points for Peace Play.
        rewards.addCustomBonus("测试攒分", 50, dayKey = date.toString(), nowMs = base)
        val redeemed = rewards.redeemPoints(40, "安心玩 30 分钟", "免打扰", date.toString(), base + 1000)
        assertTrue(redeemed.isSuccess)
        val entry = redeemed.getOrThrow()
        assertEquals(com.self.phonetodo.model.RewardLedgerKind.REDEEM, entry.kind)
        assertEquals(-40, entry.pointsDelta)
        assertNull(entry.sourceKey)
        assertNull(entry.ruleId)
        assertNull(entry.rewardItemId)
        assertEquals(10, rewards.data.value.availableBalance())

        // Insufficient for a second 40-point redemption.
        assertTrue(rewards.redeemPoints(40, "安心玩 30 分钟", "免打扰", date.toString(), base + 2000).isFailure)
        assertEquals(10, rewards.data.value.availableBalance())

    }

    @Test fun removingGlobalGuardDoesNotExposeASuppressedBannerOrOverrideANewChoice() {
        val initial = FocusBook(data = FocusData(settings = Goals(guardEnabled = true)), prefs = prefs,
            passes = mapOf(video to Pass(base + MINUTE, "daily", 0), news to Pass(base + MINUTE, "schedule", 0)))
        assertTrue(initial.hadSuppressedBanner())
        assertFalse(FocusBook().hadSuppressedBanner())
        val retired = initial.retireDailyGuard()
        assertFalse(retired.hadSuppressedBanner())
        assertEquals(setOf(news), retired.passes.keys)
        assertEquals(initial.prefs, retired.prefs)
        assertSame(retired, retired.retireDailyGuard())
    }

    @Test fun oldUnlockStateIsClearedWithoutPromptingAgain() {
        val book = FocusBook(prefs = prefs, unlockPassUntil = base + GUARD_PASS_MS, lastUnlockPromptAt = base)
        val after = book.clearedForScreenOff()
        assertEquals(0L, after.unlockPassUntil)
        assertEquals(0L, after.lastUnlockPromptAt)
        assertNull(after.prefs.gate(video, base.local(zone), null, null, null))
        assertFalse(after.hasRecentPass(base))
    }

    @Test fun wechatAndQqGuardedNormallyButPaymentScanAndCallBypassed() {
        val at = base.local(zone)
        val round = Round.start(base, 25, true)
        assertFalse(sensitive("com.tencent.mm"))
        assertFalse(sensitive("com.tencent.mobileqq"))
        assertTrue(prefs.shouldGuardApp("com.tencent.mm"))
        assertTrue(prefs.shouldGuardApp("com.tencent.mobileqq"))
        assertEquals(round.id, prefs.gate("com.tencent.mm", at, round, round.id, null)?.mode)
        assertEquals(round.id, prefs.gate("com.tencent.mobileqq", at, round, round.id, null)?.mode)

        // Normal WeChat/QQ screens must NOT bypass.
        for (normalCls in listOf(
            "com.tencent.mm.ui.LauncherUI",
            "com.tencent.mm.plugin.sns.ui.SnsTimeLineUI",
            "com.tencent.mm.plugin.finder.ui.FinderHomeAffinityUI",
            "com.tencent.mm.plugin.webview.ui.tools.WebViewUI",
            "com.tencent.mm.ui.chatting.ChattingUI",
            "com.tencent.mm.plugin.sns.ui.SmallVideoActivity",
            null,
            "",
        )) {
            assertFalse("normal wechat class $normalCls", isPaymentOrSafetyClass("com.tencent.mm", normalCls))
        }
        for (normalQq in listOf(
            "com.tencent.mobileqq.activity.SplashActivity",
            "com.tencent.mobileqq.activity.ChatActivity",
        )) {
            assertFalse("normal qq class $normalQq", isPaymentOrSafetyClass("com.tencent.mobileqq", normalQq))
        }

        // WeChat/QQ payment, QR code, scan, red packet, transfer, and voice/video call classes MUST bypass.
        for (safeWechat in listOf(
            "com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI",
            "com.tencent.mm.plugin.wallet.pay.ui.WalletPayUI",
            "com.tencent.mm.plugin.scanner.ui.BaseScanUI",
            "com.tencent.mm.plugin.remittance.ui.RemittanceUI",
            "com.tencent.mm.plugin.luckymoney.ui.LuckyMoneyPrepareUI",
            "com.tencent.mm.plugin.voip.ui.VideoActivity",
            "com.tencent.mm.plugin.mall.ui.MallIndexUIv2",
            "com.tencent.mm.plugin.collect.ui.CollectMainUI",
        )) {
            assertTrue("safe wechat class $safeWechat", isPaymentOrSafetyClass("com.tencent.mm", safeWechat))
            assertTrue("hard safety wechat class $safeWechat", isHardSafetyForeground("com.tencent.mm", safeWechat))
        }
        for (safeQq in listOf(
            "com.tencent.mobileqq.activity.qwallet.QWalletPayActivity",
            "com.tencent.mobileqq.olympic.activity.ScanTorchActivity",
            "com.tencent.av.ui.AVActivity",
        )) {
            assertTrue("safe qq class $safeQq", isPaymentOrSafetyClass("com.tencent.mobileqq", safeQq))
            assertTrue("hard safety qq class $safeQq", isHardSafetyForeground("com.tencent.mobileqq", safeQq))
        }

        assertTrue(unsafeWindow("com.tencent.mm", "com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI"))
        assertFalse(unsafeWindow("com.tencent.mm", "com.tencent.mm.ui.LauncherUI"))
    }

    @Test fun transientSystemWindowsAndUnlockGraceNeverDismissPrompt() {
        val self = "com.self.toolbox"
        val imes = setOf("com.tencent.wetype", "com.sohu.inputmethod.sogou")

        // App prompt visible over Bilibili: transient system windows must NOT dismiss immediately.
        for (transientPkg in listOf(
            "com.android.systemui",
            "android",
            "com.miui.touchassistant",
            "com.miui.freeform",
            "com.google.android.inputmethod.latin",
            "com.tencent.wetype",
        )) {
            assertTrue(transientPkg, isTransientSystemWindow(transientPkg, inputMethodPackages = imes))
            assertEquals(
                transientPkg,
                PromptWindowAction.VERIFY_TRANSIENT,
                resolveWindowWhilePromptVisible(
                    promptIsUnlock = false,
                    currentForeground = "tv.danmaku.bili",
                    eventPkg = transientPkg,
                    eventClass = null,
                    promptAgeMs = 5_000L,
                    selfPkg = self,
                    shouldGuardEventPkg = false,
                    inputMethodPackages = imes,
                ),
            )
        }
        // Non-launchable system overlay (e.g., OEM edge sidebar) is also treated as transient.
        assertEquals(
            PromptWindowAction.VERIFY_TRANSIENT,
            resolveWindowWhilePromptVisible(
                promptIsUnlock = false,
                currentForeground = "tv.danmaku.bili",
                eventPkg = "com.oem.sidebar.overlay",
                eventClass = "android.widget.FrameLayout",
                promptAgeMs = 5_000L,
                selfPkg = self,
                shouldGuardEventPkg = false,
                eventHasLaunchIntent = false,
            ),
        )
        // Genuine switch to Launcher or incoming call or Alipay dismisses app prompt.
        assertEquals(
            PromptWindowAction.DISMISS,
            resolveWindowWhilePromptVisible(false, "tv.danmaku.bili", "com.miui.home", null, 5_000L, self, false, imes, true),
        )
        assertEquals(
            PromptWindowAction.DISMISS,
            resolveWindowWhilePromptVisible(false, "tv.danmaku.bili", "com.android.incallui", null, 5_000L, self, false, imes, false),
        )
        assertEquals(
            PromptWindowAction.DISMISS,
            resolveWindowWhilePromptVisible(false, "tv.danmaku.bili", "com.eg.android.AlipayGphone", null, 5_000L, self, false, imes, true),
        )
        // WeChat payment screen immediately dismisses WeChat app prompt.
        assertEquals(
            PromptWindowAction.DISMISS,
            resolveWindowWhilePromptVisible(
                promptIsUnlock = false,
                currentForeground = "com.tencent.mm",
                eventPkg = "com.tencent.mm",
                eventClass = "com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI",
                promptAgeMs = 2_000L,
                selfPkg = self,
                shouldGuardEventPkg = false,
            ),
        )
        // Switching to another guarded app replaces prompt and evaluates new app.
        assertEquals(
            PromptWindowAction.SWITCH_AND_EVALUATE,
            resolveWindowWhilePromptVisible(false, "tv.danmaku.bili", "com.xingin.xhs", null, 5_000L, self, true, imes, true),
        )

        // Unlock prompt: staying on Toolbox during the first 1.5s grace period must NOT flash-dismiss.
        assertEquals(
            PromptWindowAction.KEEP_PROMPT,
            resolveWindowWhilePromptVisible(true, "", self, null, 120L, self, false),
        )
        assertEquals(
            PromptWindowAction.VERIFY_SELF_SWITCH,
            resolveWindowWhilePromptVisible(true, "", self, null, 2_000L, self, false),
        )
        // Residual systemui/keyguard within first 1s keeps unlock prompt.
        assertEquals(
            PromptWindowAction.KEEP_PROMPT,
            resolveWindowWhilePromptVisible(true, "", "com.android.systemui", "KeyguardView", 400L, self, false),
        )
        assertEquals(
            PromptWindowAction.KEEP_PROMPT,
            resolveWindowWhilePromptVisible(true, "", "com.android.keyguard", null, 400L, self, false),
        )
        // Incoming call immediately dismisses unlock prompt.
        assertEquals(
            PromptWindowAction.DISMISS,
            resolveWindowWhilePromptVisible(true, "", "com.android.incallui", null, 200L, self, false),
        )
    }

    @Test fun appRuleStatusLabelsReflectGuardAllAppsMode() {
        assertEquals("系统豁免", appRuleStatusLabel(null, guardAllApps = true, eligible = false))
        assertEquals("系统豁免", appRuleStatusLabel(AppRule(Group.HOOKED), guardAllApps = true, eligible = false))
        assertEquals("高沉迷", appRuleStatusLabel(AppRule(Group.HOOKED), guardAllApps = true, eligible = true))
        assertEquals("易分心", appRuleStatusLabel(AppRule(Group.DISTRACTING), guardAllApps = true, eligible = true))
        assertEquals("免打扰（必要）", appRuleStatusLabel(AppRule(Group.NECESSARY), guardAllApps = true, eligible = true))
        assertEquals("专注时限制", appRuleStatusLabel(null, guardAllApps = true, eligible = true))
        assertEquals("专注时限制", appRuleStatusLabel(AppRule(Group.OTHER), guardAllApps = true, eligible = true))
        assertEquals("仅统计", appRuleStatusLabel(null, guardAllApps = false, eligible = true))
        assertEquals("仅统计", appRuleStatusLabel(AppRule(Group.OTHER), guardAllApps = false, eligible = true))
    }
}
