package com.self.phonetodo

import com.self.phonetodo.data.DietGuideRepository
import com.self.phonetodo.data.SettingsRepository
import com.self.phonetodo.domain.*
import com.self.phonetodo.domain.focus.*
import com.self.phonetodo.model.*
import com.self.phonetodo.ui.components.EditorDraftFlushRegistry
import com.self.phonetodo.ui.journal.flushReflectionDraft
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

class MealAndUnlockTests {
    @get:Rule val temp = TemporaryFolder()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 12, 19)
    private val key = day.toString()
    private fun at(h: Int, m: Int = 0) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val times = AppSettings(mealBreakfastTime = "07:00", mealLunchTime = "12:10", mealDinnerTime = "18:30")
    private val notice = DietNotice("n1", "合成提示", category = "注意事项")
    private val guide = DietGuideData(
        notices = listOf(notice, notice.copy(id = "n2", text = "准备餐具", enabled = false)),
        noticeOrder = NoticeOrder(listOf("n2", "n1"), 1),
    )
    private val card = MealRecord("m1", key, "dinner", at(18, 40), "card-dinner-1840-m1", note = "保留")
    private fun request(s: AppSettings = times, records: List<MealRecord> = emptyList(), manual: Boolean = false) =
        pendingMeal(s, MealData(records = records), guide, at(20), !manual, zone)

    @Test fun plainQuantitiesRespectFreeTextAndLegacyAmounts() {
        assertEquals("23.5克", personalAmount(" 23.5 "))
        assertEquals("12", personalAmount("12", "12"))
        for (free in listOf("1–2片", "一小撮", "20 克（生重）", "3/4袋", "少许", "15~30", "50g 熟重")) {
            assertEquals(free, personalAmount(free))
        }
    }

    @Test fun queuePersistsWithoutPublishingPrematureDeletesAndExpiresIndividually() {
        val dir = temp.newFolder()
        val repo = DietGuideRepository(dir)
        val first = repo.saveItem(DietItem("x", name = "示例", category = "旧类", safety = "avoid",
            note = "隐藏", safeAmount = "3 片"), 100L)
        val second = repo.saveNotice(notice, 100L)
        val recipe = repo.saveRecipe(DietRecipe("r", "示例做法", ingredients = listOf("示例 3 片")), 110L)
        val original = repo.replica()
        repo.deferDelete(first, 200L)
        repo.deferDelete(second, 600L)
        val restarted = DietGuideRepository(dir)
        assertEquals(original, restarted.replica())
        assertTrue(restarted.data.value.items.isEmpty())
        assertTrue(restarted.data.value.activeNotices().isEmpty())
        val (early, late) = restarted.undoable.value
        restarted.undo(early, 5200L)
        restarted.expireDeletes(5200L)
        assertEquals(5200L, restarted.replica().items.single().deletedAt)
        assertEquals(listOf(late), restarted.undoable.value)
        restarted.undo(late, 5599L)
        val persisted = DietGuideRepository(dir).replica()
        assertEquals(second, persisted.activeNotices().single())
        assertEquals(first.copy(deletedAt = 5200L, updatedAt = 5200L), persisted.items.single())
        assertEquals(recipe, persisted.activeRecipes().single())
        assertTrue(DietGuideRepository(dir).undoable.value.isEmpty())
    }

    @Test fun newerRemoteRevisionWinsOverDeferredDelete() {
        val repo = DietGuideRepository(temp.newFolder())
        val first = repo.saveNotice(notice, 50L)
        repo.deferDelete(first, 80L)
        val before = repo.replica()
        val changed = first.copy(text = "更新", updatedAt = 90L)
        repo.driveReplace(before, before.copy(notices = listOf(changed)))
        repo.expireDeletes(10_000L)
        assertEquals(changed, repo.data.value.activeNotices().single())
        assertTrue(repo.undoable.value.isEmpty())
    }

    @Test fun slotExpiresEvenWhenFollowingAlarmIsOffAndNeverCrossesMidnight() {
        assertNull(mealSlot(times, at(6, 59), zone))
        assertEquals(MealType.BREAKFAST, mealSlot(times, at(7), zone)?.type)
        assertEquals(MealType.LUNCH, mealSlot(times, at(12, 10), zone)?.type)
        assertNull(mealSlot(times.copy(mealLunchTime = null), at(16), zone))
        val dinner = mealSlot(times, at(23, 59), zone)!!
        assertEquals(MealType.DINNER, dinner.type)
        assertNull(mealSlot(times, dinner.end, zone))
    }

    @Test fun mealCardIsSeparateFromDeliveryAndAttachesWithoutGuessing() {
        val posted = times.copy(mealRemindedOn = mapOf("dinner" to "$key@18:30"))
        assertEquals(listOf("准备餐具", "合成提示"), request(posted)?.notes)
        assertEquals("拍照记录", request(posted)?.action)
        val one = request(posted, listOf(card))!!
        assertEquals(card, one.cards.single())
        assertEquals("补拍到原记录", one.action)
        assertEquals(2, request(posted, listOf(card, card.copy(id = "m2")))?.cards?.size)
        assertNull(request(posted, listOf(card, card.copy(id = "photo", fileStem = "dinner-1840-photo"))))
        val shown = times.copy(mealCardsShown = mapOf("dinner" to key))
        assertNull(request(shown))
        assertNotNull(request(shown, manual = true))
        val skipped = times.copy(mealSkippedOn = mapOf("dinner" to key))
        assertNull(request(skipped, manual = true))
        assertTrue(mealDailyReminders(MealData(), skipped, day, zone).none { it.mealType == MealType.DINNER })
        assertNotNull(request(times.copy(mealCardsShown = mapOf("dinner" to "2026-12-18"))))
        assertTrue(pendingMeal(times, MealData(), DietGuideData(), at(20), true, zone)!!.notes.isEmpty())
    }

    @Test fun simultaneousScreenSignalsClaimOnlyOneUnlock() {
        val cycle = UnlockCycle(true)
        assertFalse(cycle.unlock(1, false, true))
        assertFalse(cycle.unlock(2, true, false))
        assertTrue(cycle.unlock(3, true, true))
        assertFalse(cycle.unlock(4, true, true))
        assertFalse(cycle.claim(Occasion.RETURN))
        assertFalse(cycle.claim(Occasion.FOREGROUND))
        assertTrue(cycle.claim(Occasion.UNLOCK))
        assertFalse(cycle.claim(Occasion.UNLOCK))
        assertTrue(cycle.off())
        assertFalse(cycle.off())
        assertFalse(recentUnlock(listOf(Mark(1, Signal.UNLOCK), Mark(2, Signal.OFF)), 3))
        assertFalse(recentUnlock(listOf(Mark(1, Signal.UNLOCK)), 5001))
        assertTrue(recentUnlock(listOf(Mark(1, Signal.LOCK), Mark(2, Signal.UNLOCK)), 3))
    }

    @Test fun contentBeforePresentAfterPresentAndColdStartOnlyReturnOnce() {
        repeat(4) { order ->
            val cycle = UnlockCycle(order != 2)
            if (order == 1 || order == 3) cycle.unlock(100, true, true)
            if (order == 3) cycle.claim(Occasion.UNLOCK)
            cycle.tap(if (order == 3) 9000 else 110, order == 3, order == 2)
            if (order == 0) cycle.unlock(120, true, true)
            assertFalse(cycle.claim(Occasion.UNLOCK))
            assertNull(cycle.leave())
            cycle.arrive()
            assertFalse(cycle.claim(Occasion.RETURN))
            assertEquals(Occasion.RETURN, cycle.leave())
            assertNull(cycle.leave())
        }
        val active = UnlockCycle(false)
        active.tap(10_000, false, false)
        active.arrive()
        assertEquals(Occasion.FOREGROUND, active.leave())
        active.tap(13_000, true, false)
        active.arrive()
        active.off()
        assertNull(active.leave())
    }

    @Test fun interruptedUseCannotTriggerLateCardFromHangup() {
        val cycle = UnlockCycle(true)
        cycle.unlock(1, true, true)
        cycle.interrupt()
        assertFalse(cycle.claim(Occasion.UNLOCK))
        assertFalse(cycle.claim(Occasion.RETURN))
        cycle.explicitUse()
        assertFalse(cycle.claim(Occasion.UNLOCK))
        assertTrue(cycle.claim(Occasion.FOREGROUND))
        for (pkg in CHAT_APP_PACKAGES) {
            assertFalse(unsafeWindow(pkg, "com.tencent.mm.ui.LauncherUI"))
            assertFalse(unsafeWindow(pkg, "com.tencent.mm.plugin.sns.ui.SnsTimeLineUI"))
            for (name in listOf("VoipActivity", "AVActivity", "CallMiniWindow", "VideoChatActivity",
                    "ScanUI", "WalletPayUI", "android.widget.FrameLayout", null)) assertTrue(unsafeWindow(pkg, name))
        }
        assertTrue(unsafeWindow("", null))
        assertTrue(unsafeWindow("com.android.dialer", "DialtactsActivity"))
        assertTrue(unsafeWindow("sample", "NavigationActivity"))
    }

    @Test fun appProtectionAndMealCanCoexistWithoutAStandalonePhonePrompt() {
        fun pick(guard: Boolean, app: Boolean, meal: Boolean, ready: Boolean = true,
                 overlay: Boolean = true, safe: Boolean = true, reason: Occasion = Occasion.UNLOCK) =
            choosePresentation(reason, guard, app, meal, ready, overlay, safe, true)
        assertEquals(Presentation(Surface.APP, true), pick(true, true, true))
        assertEquals(Presentation(Surface.MEAL, true), pick(true, false, true))
        assertEquals(Surface.NONE, pick(true, false, false).surface)
        assertEquals(Surface.NONE, pick(true, false, false, ready = false).surface)
        assertEquals(Surface.BANNER, pick(false, false, false).surface)
        assertEquals(Surface.MEAL, pick(false, false, true, ready = false).surface)
        assertEquals(Surface.NONE, pick(false, false, true, overlay = false).surface)
        assertEquals(Surface.NONE, pick(true, true, true, safe = false).surface)
        assertEquals(Presentation(Surface.APP), pick(true, true, true, reason = Occasion.RETURN))
        assertEquals(Surface.NONE, pick(true, false, true, reason = Occasion.RETURN).surface)
        assertEquals(Surface.NONE, pick(true, false, true, reason = Occasion.FOREGROUND).surface)
    }

    @Test fun savesRetainFailedAndReplacedRevisionsAcrossDays() {
        val long = "长文".repeat(700)
        val drafts = mutableMapOf("day:a" to long, "other:a" to "另一日", "day:b" to "另一题")
        assertFalse(flushReflectionDraft(drafts, "day:a") { throw IOException() })
        assertEquals(long, drafts["day:a"])
        assertTrue(flushReflectionDraft(drafts, "day:a") { drafts["day:a"] = long + "续写" })
        assertTrue(flushReflectionDraft(drafts, "day:a", long) { fail("obsolete save") })
        assertTrue(flushReflectionDraft(drafts, "day:a") { assertEquals(long + "续写", it) })
        assertEquals(setOf("other:a", "day:b"), drafts.keys)
        val registry = EditorDraftFlushRegistry()
        var attempt = 0
        registry.register("editor") { if (++attempt == 1) throw IOException() }
        assertTrue(runCatching { registry.flushAll() }.isFailure)
        registry.flushAll()
        registry.flushAll()
        assertEquals(2, attempt)
    }

    @Test fun sameDateDeliverySuppressesDuplicatesUntilOneUserSnoozeExpires() {
        val repo = SettingsRepository(temp.newFolder())
        repo.update { it.copy(reflectionRemindedOn = key, reflectionReminderTime = "19:00") }
        fun due(now: Long) = isReflectionPromptDueNow(JournalData(), repo.settings.value, now, zone)
        assertFalse(due(at(20)))
        repo.snoozeReflectionReminder(30, at(20), zone)
        assertFalse(due(at(20, 29)))
        assertTrue(due(at(20, 30)))
        repo.clearReflectionSnooze()
        assertFalse(due(at(20, 31)))
        assertTrue(due(at(20) + 86_400_000))
    }
}
