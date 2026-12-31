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
        val first = tasks(active).first()
        assertEquals(alarm.id, first.id)
        assertEquals(alarm.text, first.text)
        assertEquals(alarm.at, first.at)
        assertTrue(first.strong && first.recurring)
        assertEquals("12:00", first.clockText)
        assertEquals("每天", first.repeatLabel)
        assertEquals("明天 12:00", first.nextLabel)
        assertEquals("✓ 完成并排到 明天 12:00", RingBatch("tok", listOf(first)).primaryCompleteLabel)
        assertTrue(tasks(active).all { it.strong })
        for (inactive in listOf(active.replace("done\":false","done\":true"),
            active.replace("deleted\":false","deleted\":true"), active.replace("12:00",""))) {
            assertTrue(tasks(inactive).isEmpty())
        }
        assertFalse(tasks(active.replace("true", "false")).any { it.strong })
        assertFalse(tasks(active.replace("01-01", "01-02")).any { it.id == alarm.id && it.at == alarm.at })
    }

    @Test fun completingRecurringAndOneShotTodosAdvancesNextOccurrenceAndPreservesAnchor() {
        val actor = "0123456789abcdef0123456789abcdef"
        val jan31 = Instant.parse("2027-01-31T08:00:00Z").toEpochMilli()
        val state = wire.parseToJsonElement("""
            {
              "schema": 2,
              "todos": [
                {
                  "id": "monthly_bill",
                  "text": "月底对账",
                  "created": 100,
                  "updated": 200,
                  "order": 1,
                  "deleted": false,
                  "done": false,
                  "doneAt": null,
                  "day": "2027-01-31",
                  "time": "08:00",
                  "strongAlert": true,
                  "cycle": {"kind": "monthly", "interval": 1, "anchor": "2027-01-31", "weekdays": []},
                  "clock": {}
                },
                {
                  "id": "one_shot",
                  "text": "取快递",
                  "created": 101,
                  "updated": 201,
                  "order": 2,
                  "deleted": false,
                  "done": false,
                  "doneAt": null,
                  "day": "2027-01-31",
                  "time": "08:00",
                  "strongAlert": true,
                  "clock": {}
                }
              ],
              "notes": [],
              "folders": [],
              "cloud": {"account": "a@b.c", "todos": true, "todosVerifiedAt": 999}
            }
        """.trimIndent()).jsonObject

        // 1. Complete both in one batch on Jan 31
        val outcome = completeTodosInState(state, setOf("monthly_bill", "one_shot"), actor, jan31, ZoneOffset.UTC)
        assertEquals(2, outcome.completed.size)
        val todos = outcome.state["todos"] as kotlinx.serialization.json.JsonArray
        assertEquals(3, todos.size) // original monthly + completed snapshot + done one-shot
        val monthly = todos.map { it as kotlinx.serialization.json.JsonObject }.first { it["id"] == kotlinx.serialization.json.JsonPrimitive("monthly_bill") }
        val oneShot = todos.map { it as kotlinx.serialization.json.JsonObject }.first { it["id"] == kotlinx.serialization.json.JsonPrimitive("one_shot") }
        val snapshot = todos.map { it as kotlinx.serialization.json.JsonObject }.first {
            val id = it["id"]?.let { p -> (p as kotlinx.serialization.json.JsonPrimitive).content }
            id != "monthly_bill" && id != "one_shot"
        }

        // Monthly advances Jan 31 -> Feb 28 while preserving Jan 31 anchor
        assertEquals(kotlinx.serialization.json.JsonPrimitive("2027-02-28"), monthly["day"])
        assertEquals(kotlinx.serialization.json.JsonPrimitive(false), monthly["done"])
        assertEquals(kotlinx.serialization.json.JsonPrimitive(1L), (monthly["clock"] as kotlinx.serialization.json.JsonObject)[actor])
        // Snapshot records Jan 31 completion without cycle
        assertEquals(kotlinx.serialization.json.JsonPrimitive(true), snapshot["done"])
        assertEquals(kotlinx.serialization.json.JsonPrimitive("2027-01-31"), snapshot["day"])
        assertEquals(kotlinx.serialization.json.JsonNull, snapshot["cycle"])
        // One-shot marked done
        assertEquals(kotlinx.serialization.json.JsonPrimitive(true), oneShot["done"])
        assertEquals(kotlinx.serialization.json.JsonPrimitive(jan31), oneShot["doneAt"])
        // Cloud verification flag cleared so next sync uploads completion
        assertFalse((outcome.state["cloud"] as kotlinx.serialization.json.JsonObject).containsKey("todosVerifiedAt"))

        // 2. Completing monthly again on Feb 28 must snap back to Mar 31 via preserved anchor!
        val feb28 = Instant.parse("2027-02-28T08:00:00Z").toEpochMilli()
        val second = completeTodosInState(outcome.state, setOf("monthly_bill"), actor, feb28, ZoneOffset.UTC)
        val monthlyMar = (second.state["todos"] as kotlinx.serialization.json.JsonArray)
            .map { it as kotlinx.serialization.json.JsonObject }
            .first { it["id"] == kotlinx.serialization.json.JsonPrimitive("monthly_bill") }
        assertEquals(kotlinx.serialization.json.JsonPrimitive("2027-03-31"), monthlyMar["day"])
        assertEquals(kotlinx.serialization.json.JsonPrimitive(2L), (monthlyMar["clock"] as kotlinx.serialization.json.JsonObject)[actor])

        // 3. Re-completing an already-done one-shot task is an idempotent no-op
        val noop = completeTodosInState(outcome.state, setOf("one_shot"), actor, jan31 + 1000, ZoneOffset.UTC)
        assertTrue(noop.completed.isEmpty())
    }

    @Test fun testAlarmSurvivesScheduleReconciliation() {
        val demo = DueTodo(TEST_ALARM_ID, "自测", now, strong = true, isTest = true)
        val batch = RingBatch("test-tok", listOf(demo))
        assertEquals(batch, batch.retainScheduled(emptyList()))
    }
}
