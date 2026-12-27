package com.self.phonetodo.focus

import com.self.phonetodo.ui.focus.status

import com.self.phonetodo.domain.focus.*
import java.io.File
import java.time.LocalDate
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test

class UnlimitedRoundTest {
    private val desktop = focusJson.decodeFromString<FocusData>(
        File("src/test/kotlin/com/self/phonetodo/focus/desktop-unlimited.json").readText()).checked()
    private val r = desktop.sessions.single()
    private val ready = Permissions(true, true, true)
    private val app = "org.example.video"
    private val prefs = Preferences(collect = true, guard = true, rules = mapOf(app to AppRule(Group.HOOKED)))
    private val initial = FocusBook(data = desktop, prefs = prefs)
    private val end = r.endsAt + 60 * MINUTE

    @Test fun sessionAndReceiptAreSeparateAfterTwelveHours() {
        val running = initial.resolveGuard(r.startedAt, ready, true)
        val before = running.resolveGuard(r.endsAt - 1, ready, true)
        assertEquals("applied", before.data.ack!!.status)
        assertEquals(r.id, before.executing)
        assertEquals("permission", before.resolveGuard(r.endsAt - 1, ready.copy(usage = false), true).data.ack!!.status)
        assertEquals("disabled", before.resolveGuard(r.endsAt - 1, ready, false).data.ack!!.status)
        val released = before.resolveGuard(r.endsAt, ready, true)
        assertNull(released.executing)
        assertEquals(Receipt(r.id, r.opId, "released", r.endsAt), released.data.ack)
        assertEquals(r, released.current(end))
        assertEquals(r, released.data.expire(end).latest())
        assertNull(released.finish)
        assertTrue(r.nextTick(r.endsAt) > MINUTE)
        assertEquals(r, r.extend(5, r.endsAt - 1))
        assertEquals("本轮手机限制已解除", before.status(end))
        val offline = focusJson.decodeFromString<FocusBook>(focusJson.encodeToString(released))
        assertEquals(released, offline.resolveGuard(end, ready, true))
        val replay = offline.copy(data = mergeFocus(listOf(before.data, offline.data, desktop)))
        assertNull(replay.resolveGuard(end, ready, true).executing)
        assertNull(replay.resolveGuard(r.startedAt + 1, ready, true).executing)
        assertNull(initial.resolveGuard(end, ready, true).executing)
        assertEquals("released", initial.resolveGuard(end, ready, true).data.ack!!.status)
        assertNull(prefs.gate(app, end.local(rewardZone), r, r.id, null))
        val scheduled = prefs.copy(periods = listOf(Protection("独立", 720, 810, enabled = true)))
        assertEquals("schedule", scheduled.gate(app, end.local(rewardZone), r, r.id, null)!!.mode)
    }

    @Test fun mobileEndAfterGuardAcrossMidnight() {
        val atDeadline = desktop.expire(r.endsAt)
        assertEquals(desktop, atDeadline)
        val paid = desktop.awards(r.endsAt, emptyMap())
        assertEquals(mapOf("focus-v1:2026-12-17:m1" to 3), paid)
        assertTrue(desktop.awards(end, paid).isEmpty())
        val finished = r.finish(end).copy(opId = "b6a186fb-c80d-4622-aa88-9dcc28d8103b")
        assertEquals(end, finished.endedAt)
        val mobile = initial.copy(data = desktop.update(finished)).resolveGuard(end, ready, true).projection().checked()
        File("build/mobile-unlimited.json").writeText(mobile.wire().toString() + "\n")
        val merged = mergeFocus(listOf(desktop, mobile, desktop))
        assertEquals(mobile, merged)
        assertEquals(mobile, mergeFocus(listOf(mobile, desktop)))
        assertFalse(merged.latest()!!.active(end + 1))
        val days = merged.intervals(end + 1, rewardZone)
        assertEquals(25 * MINUTE, days.getValue(LocalDate.parse("2026-12-17")).millis())
        assertEquals(755 * MINUTE, days.getValue(LocalDate.parse("2026-12-18")).millis())
        assertEquals(780 * MINUTE, days.values.flatten().millis())
        val delta = merged.awards(end + 1, paid)
        assertEquals(60, delta.values.sum())
        assertEquals(63, merged.earnedIn(finished, paid + delta))
        assertTrue(merged.awards(end + 1, paid + delta).isEmpty())
        assertEquals(9, merged.copy(settings = Goals(cap = 7)).awards(end, emptyMap()).values.sum())
        assertThrows(IllegalArgumentException::class.java) {
            desktop.update(finished.copy(minutes = 720)).checked()
        }
    }

    @Test fun successiveMidnightsDoNotIncreaseTheDailyCapOrDuplicateSlots() {
        val earlier = desktop.awards(end, emptyMap())
        val later = desktop.awards(end + 2 * 24 * 60 * MINUTE, earlier)
        assertEquals(120, later.values.sum())
        assertTrue(desktop.awards(end + 2 * 24 * 60 * MINUTE, earlier + later).isEmpty())
        val following = Round.start(end, 15, false)
        val replaced = desktop.update(following).expire(end + LIMIT)
        assertFalse(replaced.latest()!!.active(end + LIMIT))
        assertEquals(795 * MINUTE, replaced.intervals(end + LIMIT, rewardZone).values.flatten().millis())
    }
}
