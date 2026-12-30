package com.self.toolbox

import java.time.Instant
import java.time.ZoneOffset
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class AlarmPlanTest {
    private val now = Instant.parse("2027-01-01T12:00:00Z").toEpochMilli()
    private val alarm = DueTodo("alarm", "Alarm title", now, true)
    private val normal = DueTodo("ordinary", "Normal", now, false)

    @Test fun ordinaryWakeupsNeverDisplaceSystemAlarmsAndChangingModeReschedulesTheSameMinute() {
        val early = normal.copy(at = now + 1_000)
        val late = alarm.copy(at = now + 60_000)
        val initial = alarmPlan(listOf(early, late), now, 0L, emptyList())
        assertEquals(early.at, initial.next)
        assertEquals(early.at, initial.regular)
        assertEquals(late.at, initial.strong)
        val next = alarmPlan(listOf(early, late), early.at, initial.next, emptyList())
        assertEquals(listOf(early), next.notifications)
        assertEquals(late.at, next.next)
        val downgrade = alarmPlan(listOf(late.copy(strong = false)), early.at, next.next, emptyList())
        assertEquals(late.at, downgrade.regular)
        assertEquals(0L, downgrade.strong)
    }

    @Test fun simultaneousDeliveriesRingInOneBatchAndTheSecondBroadcastCannotReplayThem() {
        val tasks = listOf(normal, alarm, alarm.copy(id = "two"), alarm.copy(at = now + DAY_MS))
        val first = alarmPlan(tasks, now, now, emptyList())
        assertEquals(listOf(normal), first.notifications)
        assertEquals(tasks.slice(1..2), first.ring)
        assertEquals(now + DAY_MS, first.strong)
        for (cursor in listOf(0L, first.next)) {
            val again = alarmPlan(tasks, now + 1, cursor, emptyList())
            assertTrue(again.notifications.isEmpty() && again.ring.isEmpty())
        }
    }

    @Test fun halfHourLimitNeverTurnsOldMissesIntoFreshAlarms() {
        val atLimit = alarm.copy(at = now - MAX_ALARM_DELAY_MS)
        val missed = alarm.copy(at = atLimit.at - 1)
        val stale = alarm.copy(at = now - DAY_MS - 1)
        val due = alarmPlan(listOf(atLimit, missed, stale), now, stale.at, emptyList())
        assertEquals(listOf(atLimit), due.ring)
        assertEquals(listOf(missed), due.notifications)
    }

    @Test fun snoozeSurvivesRestartWithoutTitlesAndLeavesFutureRecurrencesIntact() {
        val tasks = listOf(alarm, alarm.copy(at = now + DAY_MS))
        val until = now + SNOOZE_MS
        val pending = listOf(Snooze(alarm.id, alarm.at, until))
        val plan = alarmPlan(tasks, now, now + DAY_MS, pending)
        assertEquals(until, plan.strong)
        val saved = writeSnoozes(plan.snoozes)
        assertFalse(saved.contains(alarm.text))
        assertTrue(readSnoozes("broken").isEmpty())
        val fired = alarmPlan(tasks, until, until, readSnoozes(saved))
        assertEquals(listOf(alarm), fired.ring)
        assertEquals(now + DAY_MS, fired.strong)
        assertTrue(fired.snoozes.isEmpty())
        for (changed in listOf(emptyList(), listOf(alarm.copy(strong = false)), listOf(alarm.copy(at = now + DAY_MS)))) {
            val updated = alarmPlan(changed, now, until, pending)
            assertTrue(updated.snoozes.isEmpty())
            assertNotEquals(until, updated.strong)
        }
    }

    @Test fun activeAlarmTracksRenamesAndStopsOnCompletionDeletionDowngradeOrReschedule() {
        val other = alarm.copy(id = "two")
        val batch = RingBatch("session", listOf(alarm, other))
        val edited = other.copy(text = "changed")
        assertEquals(batch.copy(tasks = listOf(edited)), batch.retainScheduled(listOf(edited, normal)))
        assertNull(batch.retainScheduled(emptyList()))
        assertNull(batch.retainScheduled(listOf(other.copy(strong = false), alarm.copy(at = now + DAY_MS))))
    }

    @Test fun onlyTimedActiveStrongTodosRingAndAdvancingToTomorrowEndsTheCurrentSession() {
        val active = """{"id":"alarm","text":"Alarm title","day":"2027-01-01","time":"12:00","strongAlert":true,"done":false,"deleted":false,"cycle":{"kind":"daily","interval":1,"anchor":"2027-01-01","weekdays":[]}}"""
        fun tasks(row: String) = dueTodos(wire.parseToJsonElement("""{"todos":[${row}]}""").jsonObject,
            ZoneOffset.UTC, now)
        assertEquals(alarm, tasks(active).first())
        assertTrue(tasks(active).all { it.strong })
        for (inactive in listOf(active.replace("done\":false","done\":true"),
            active.replace("deleted\":false","deleted\":true"), active.replace("12:00",""))) {
            assertTrue(tasks(inactive).isEmpty())
        }
        assertFalse(tasks(active.replace("true", "false")).any { it.strong })
        assertFalse(tasks(active.replace("01-01", "01-02")).contains(alarm))
    }
}
