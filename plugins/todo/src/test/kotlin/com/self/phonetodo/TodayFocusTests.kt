package com.self.phonetodo

import com.self.phonetodo.domain.FiveMinuteStartupEngine
import com.self.phonetodo.domain.FiveMinuteStartupStatus
import com.self.phonetodo.domain.focus.Finish
import com.self.phonetodo.domain.focus.FocusBook
import com.self.phonetodo.domain.focus.Round
import com.self.phonetodo.domain.focus.Preferences
import com.self.phonetodo.domain.focus.today
import com.self.phonetodo.ui.todo.needsStartupCard
import com.self.phonetodo.ui.todo.showTodayFocusCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TodayFocusTests {
    @Test fun startupCardLeavesTodayWhenFinishedStoppedOrHandedOff() {
        val session = FiveMinuteStartupEngine.start("chosen-task", 1_000L)
        val visible = FiveMinuteStartupStatus.entries.filter { session.copy(status = it).needsStartupCard() }
        assertEquals(listOf(FiveMinuteStartupStatus.RUNNING, FiveMinuteStartupStatus.CHOOSE_NEXT), visible)
    }

    @Test fun taskShortcutStartsOnePrivateRoundAndCountsElapsedTimeWithoutAChoice() {
        val book = FocusBook(prefs = Preferences(minutes = 42, restrict = true))
        val start = 1_800_000_000_000L
        val active = book.startForTask("task-xyz", start)
        val round = requireNotNull(active.current(start))
        assertEquals(5, round.minutes)
        assertFalse(round.restrict)
        assertEquals(book.prefs, active.prefs)
        assertEquals("task-xyz", active.currentTaskId(start))
        assertFalse(active.projection().wire().toString().contains("task-xyz"))
        assertEquals(active, active.startForTask("another", start + 2_000))
        val ended = active.copy(data = active.data.expire(round.endsAt))
        assertEquals(300_000L, ended.today(round.endsAt))
        assertEquals(null, ended.currentTaskId(round.endsAt))
        val early = active.copy(data = active.data.update(round.finish(start + 23_000)))
        assertEquals(23_000L, early.today(start + 23_000))
        assertEquals(null, early.currentTaskId(start + 23_000))
    }

    @Test fun activeTimerStaysAvailableAndOnlyRecentCompletionActionsRemain() {
        val book = FocusBook()
        val round = Round.start(1_000L, 5, restrict = false)
        assertFalse(book.showTodayFocusCard(round.startedAt, false))
        val running = book.copy(data = book.data.update(round))
        assertTrue(running.showTodayFocusCard(round.startedAt, false))
        assertTrue(running.showTodayFocusCard(round.endsAt, false))
        val ended = running.copy(data = running.data.update(round.finish(round.endsAt)))
        assertFalse(ended.showTodayFocusCard(round.endsAt, false))
        val done = ended.copy(finish = Finish(round.id, 0, round.endsAt))
        assertTrue(done.showTodayFocusCard(round.endsAt, false))
        assertFalse(done.showTodayFocusCard(round.endsAt, true))
        assertFalse(done.showTodayFocusCard(round.endsAt + 300_000L, false))
    }
}
