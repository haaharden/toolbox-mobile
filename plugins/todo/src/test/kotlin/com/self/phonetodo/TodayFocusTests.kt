package com.self.phonetodo

import com.self.phonetodo.domain.FiveMinuteStartupEngine
import com.self.phonetodo.domain.FiveMinuteStartupStatus
import com.self.phonetodo.domain.focus.Finish
import com.self.phonetodo.domain.focus.FocusBook
import com.self.phonetodo.domain.focus.Round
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
