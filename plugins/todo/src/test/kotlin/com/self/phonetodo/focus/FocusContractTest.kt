package com.self.phonetodo.focus

import com.self.phonetodo.domain.focus.*

import java.io.File
import java.time.LocalDate
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class FocusContractTest {
    private val example = focusJson.parseToJsonElement(File("contract/drive/focus.json").readText()).jsonObject.getValue("data")
    private val data = focusJson.decodeFromJsonElement<FocusData>(example).checked()
    private val r = data.sessions.single()
    private val now = r.updatedAt + 10_000

    @Test fun emergencyPauseUsesOneMinute() {
        assertEquals(now + MINUTE, emergencyPauseUntil(now))
    }

    @Test fun peaceRedemptionTiersUseOnePointPerMinuteAndKeepLegacyDefault() {
        assertEquals(listOf(10, 20, 30, 60), PEACE_REDEMPTION_MINUTES)
        assertEquals(10, normalizePeaceMinutes(10))
        assertEquals(60, normalizePeaceMinutes(60))
        assertEquals(DEFAULT_PEACE_MINUTES, normalizePeaceMinutes(40))
        assertEquals(now + ENTERTAINMENT_DAILY_QUOTA_MS + 10 * MINUTE, data.settings.withPeaceExtended(now, 10).peaceUntil)
        assertEquals(now + ENTERTAINMENT_DAILY_QUOTA_MS + 60 * MINUTE, data.settings.withPeaceExtended(now, 60).peaceUntil)
        assertEquals(now + ENTERTAINMENT_DAILY_QUOTA_MS + 40 * MINUTE, data.settings.withPeaceExtended(now, 40).peaceUntil)
        val bankOnly = data.settings.withPeaceExtended(now, 40, enterImmediately = false)
        assertEquals(0L, bankOnly.peaceUntil)
        assertEquals(40 * MINUTE, bankOnly.entertainmentBankMs)
    }

    @Test fun legacyTimerIsRetiredOnceAndCannotSpendAgainAfterCloudReplay() {
        val start = LocalDate.parse("2026-12-21").start(rewardZone)
        val live = Goals(guardEnabled = true, entertainmentPricePoints = 6)
            .withPeaceExtended(start, 20)
        val retiredAt = start + 35 * MINUTE
        val retired = live.retireEntertainment(retiredAt)
        assertEquals(0L, retired.peaceUntil)
        assertNull(retired.entertainmentStartedAt)
        assertEquals(15 * MINUTE, retired.entertainmentBankMs)
        assertEquals(30 * MINUTE, retired.entertainmentUsedMs)
        assertEquals(retiredAt, retired.peaceEndedAt)
        assertTrue(retired.guardEnabled)
        assertEquals(6, retired.entertainmentPricePoints)
        assertTrue(retired.updatedAt > live.updatedAt)
        val replay = mergeFocus(listOf(FocusData(settings = live), FocusData(settings = retired)))
        assertEquals(retired, replay.settings.retireEntertainment(start + 48 * 60 * MINUTE))
        val expired = live.retireEntertainment(start + 90 * MINUTE)
        assertEquals(0L, expired.peaceUntil)
        assertEquals(0L, expired.entertainmentBankMs)
        assertEquals(Goals(), Goals().retireEntertainment(start))
    }

    @Test fun pausedAndUndatedLegacyTimersDoNotDuplicateOrLoseBankedTime() {
        val start = LocalDate.parse("2026-12-21").start(rewardZone)
        val paused = Goals(peacePausedRemainingMs = 35 * MINUTE, entertainmentBankMs = 15 * MINUTE)
        val retired = paused.retireEntertainment(start)
        assertNull(retired.peacePausedRemainingMs)
        assertEquals(20 * MINUTE, retired.entertainmentBankMs)
        assertEquals(retired, retired.retireEntertainment(start + MINUTE))
        val undated = Goals(peaceUntil = start + MINUTE, entertainmentBankMs = 15 * MINUTE)
        assertEquals(15 * MINUTE, undated.retireEntertainment(start).entertainmentBankMs)
    }

    @Test fun androidProjection() {
        assertEquals(example, data.wire())
        val mobile = data.update(r.finish(now).copy(opId = "mobile-stop")).copy(
            ack = Receipt(r.id, "mobile-stop", "released", now),
            settings = Goals(now, cap = 50, funGoalMin = 60),
        ).update(Round.start(now + 1, null, false).copy(id = "mobile-1", opId = "mobile-2"))
        val serialized = mobile.wire()
        File("build/mobile-fixture.json").writeText(serialized.toString() + "\n")
        assertEquals(mobile, focusJson.decodeFromJsonElement<FocusData>(serialized).checked())
    }

    @Test fun terminalAndOrderConverge() {
        val stop = data.update(r.finish(now))
        val later = data.update(r.extend(5, now + 1))
        assertEquals(stop, mergeFocus(listOf(data, stop, later, stop)))
        assertEquals(stop, mergeFocus(listOf(later, stop)))
        assertFalse(mergeFocus(listOf(data.expire(r.endsAt), later)).latest()!!.active(r.endsAt + 1))
        assertEquals(r, r.extend(15, r.endsAt))
        assertEquals(r.endsAt + 30 * MINUTE, r.extend(30, now).endsAt)
        assertEquals(r, r.extend(1, now))
    }

    @Test fun overlapMidnightPauseAndReplay() {
        val date = LocalDate.parse("2026-12-15")
        val midnight = date.start(rewardZone)
        val first = Round.start(midnight - 25 * MINUTE, 90, true)
        val second = Round.start(midnight, 60, true)
        val rest = Round.start(midnight + 25 * MINUTE, 5, false, true)
        val rounds = FocusData(sessions = listOf(rest, first, second))
        val report = rounds.intervals(midnight + LIMIT, rewardZone)
        assertEquals(25 * MINUTE, report.getValue(date).millis())
        assertEquals(25 * MINUTE, report.getValue(date.minusDays(1)).millis())
        assertFalse(rounds.latest()!!.active(midnight + LIMIT))
        val paid = rounds.awards(midnight + LIMIT, emptyMap())
        assertEquals(6, paid.values.sum())
        assertTrue(rounds.awards(midnight + LIMIT, paid).isEmpty())
        assertTrue(rounds.copy(settings = Goals(cap = 2)).awards(midnight + LIMIT, emptyMap()).isEmpty())
    }

    @Test fun observationPeriodAndMissingDays() {
        val goals = Goals(unlockGoal = 30, funGoalMin = 40, bedtimeGoal = true)
        val days = (1..8).map { data.days.single().copy(day = "2026-12-0$it") }
        val test = FocusData(days = days, settings = goals)
        assertEquals(10, test.awards(now, emptyMap()).values.sum())
        assertTrue(test.copy(days = days.drop(1)).awards(now, emptyMap()).isEmpty())
        assertTrue(test.copy(days = days.map { it.copy(complete = false) }).awards(now, emptyMap()).isEmpty())
        assertTrue(test.copy(days = days.map { it.copy(unlocks = null, funSec = null) }).awards(now, emptyMap()).isEmpty())
    }

    @Test fun reEnablingAutoPointsDoesNotPayEarlierDaysOrEarlierSlotsToday() {
        val date = LocalDate.parse("2026-12-21")
        val start = date.start(rewardZone)
        val earlier = Round.start(start - 60 * MINUTE, 50, false)
        val today = Round.start(start, 60, false)
        val ended = FocusData(sessions = listOf(earlier.finish(earlier.endsAt), today.finish(today.endsAt)))
        val at = start + 70 * MINUTE
        assertTrue(ended.awards(at, emptyMap(), autoSince = 0L).isEmpty())
        assertTrue(ended.awards(at, emptyMap(), autoSince = at + 1).isEmpty())
        val enabledAt = start + 35 * MINUTE
        val payable = ended.awards(at, emptyMap(), enabledAt)
        assertEquals(mapOf("focus-v1:$date:m2" to 3), payable)
        assertTrue(ended.awards(at, payable, enabledAt).isEmpty())
    }

    @Test fun completedOnlyAndExactReceipt() {
        val r = Round.start(LocalDate.parse("2026-12-15").start(rewardZone), 240, true)
        val live = FocusData(sessions = listOf(r))
        assertTrue(live.awards(r.startedAt + 160 * MINUTE, emptyMap()).isEmpty())
        val finished = r.finish(r.endsAt)
        val complete = live.update(finished)
        val posted = complete.awards(r.endsAt, emptyMap())
        assertEquals(42, posted.values.sum())
        assertEquals(42, complete.earnedIn(finished, posted))
        assertEquals(0, complete.earnedIn(finished, emptyMap()))
        assertTrue(complete.copy(settings = Goals(enabled = false)).awards(r.endsAt, emptyMap()).isEmpty())
        val day = data.days.single()
        val midnight = LocalDate.parse(day.day).plusDays(1).start(rewardZone)
        assertTrue(day.closed(now))
        assertFalse(day.copy(updatedAt = midnight - 1).closed(now))
        assertFalse(day.closed(midnight - 1))
    }

    @Test fun reviewMergeIsIdempotent() {
        val review = Review("daily:2026-12-16", "a".repeat(64), "样本", listOf("示例"), now)
        val current = data.copy(reviews = listOf(review)).checked()
        val merged = mergeFocus(listOf(data, current, current))
        assertEquals(current, merged)
        assertEquals(1, merged.reviews.size)
        assertThrows(IllegalArgumentException::class.java) {
            data.copy(reviews = listOf(review.copy(suggestions = emptyList()))).checked()
        }
    }

    @Test fun validateLengthsAndLimits() {
        assertThrows(IllegalArgumentException::class.java) { Round.start(now, 0, false) }
        assertThrows(IllegalArgumentException::class.java) { Round.start(now, 721, false) }
        val open = Round.start(now, null, true)
        assertTrue(open.active(now + LIMIT))
        assertTrue(open.protectionElapsed(now + LIMIT))
        assertFalse(Round.start(now, 720, true).active(now + LIMIT))
        assertThrows(IllegalArgumentException::class.java) { data.copy(version = 2).checked() }
        assertThrows(IllegalArgumentException::class.java) {
            data.copy(settings = Goals(peaceUntil = -1)).checked()
        }
        assertThrows(IllegalArgumentException::class.java) {
            data.copy(settings = Goals(peaceCost = 0)).checked()
        }
        assertThrows(IllegalArgumentException::class.java) {
            data.copy(settings = Goals(peaceCost = 1001)).checked()
        }
    }

    @Test fun guardAndPeaceFieldsForwardCompatAndLwwMerge() {
        // Legacy payload missing new settings fields + unknown future fields must decode cleanly.
        val legacyWithUnknown = """
            {"version":1,"sessions":[],"ack":null,"days":[],
             "settings":{"updatedAt":10,"enabled":true,"cap":60,"unlockGoal":null,"funGoalMin":null,"bedtimeGoal":false,"futureFlag":true},
             "reviews":[],"futureTopLevel":"ignored"}
        """.trimIndent()
        val decoded = focusJson.decodeFromString<FocusData>(legacyWithUnknown).checked()
        assertFalse(decoded.settings.guardEnabled)
        assertEquals(0L, decoded.settings.peaceUntil)
        assertEquals(40, decoded.settings.peaceCost)

        // Round-trip & LWW merge of guardEnabled, peaceUntil, peaceCost.
        val t1 = 1_797_470_000_000L
        val enabled = decoded.copy(settings = decoded.settings.withGuardEnabled(true, t1).copy(peaceCost = 55)).checked()
        val peace = enabled.copy(settings = enabled.settings.withPeaceExtended(t1 + 1000)).checked()
        assertEquals(t1 + 1000 + ENTERTAINMENT_DAILY_QUOTA_MS + PEACE_DURATION_MS, peace.settings.peaceUntil)
        assertTrue(peace.settings.peaceActive(t1 + 2000))
        assertFalse(peace.settings.peaceActive(peace.settings.peaceUntil))

        // Stacking peace extends from existing remaining quota rather than losing remaining time.
        val stacked = peace.settings.withPeaceExtended(t1 + 5000)
        assertEquals(peace.settings.peaceUntil + PEACE_DURATION_MS, stacked.peaceUntil)

        // Early end sets peaceUntil to 0 and bumps updatedAt.
        val ended = stacked.withPeaceEnded(t1 + 6000)
        assertEquals(0L, ended.peaceUntil)
        assertTrue(ended.updatedAt > stacked.updatedAt)

        // Merge picks highest updatedAt settings symmetrically.
        val a = enabled
        val b = enabled.copy(settings = stacked)
        assertEquals(b.settings, mergeFocus(listOf(a, b)).settings)
        assertEquals(b.settings, mergeFocus(listOf(b, a)).settings)
    }

    @Test fun decodesDesktopLiveEntertainmentSettingsAndClearsOptionalFields() {
        val desktopLive = """
            {
              "version": 1,
              "sessions": [],
              "ack": null,
              "days": [],
              "settings": {
                "updatedAt": 1797894831096,
                "enabled": true,
                "cap": 60,
                "unlockGoal": null,
                "funGoalMin": null,
                "bedtimeGoal": false,
                "guardEnabled": true,
                "peaceUntil": 1797896222093,
                "peaceCost": 40,
                "peaceEndedAt": 1797894536088,
                "entertainmentDay": "2026-12-22",
                "entertainmentUsedMs": 409003,
                "entertainmentBankMs": 0,
                "entertainmentStartedAt": 1797894831096
              },
              "reviews": []
            }
        """.trimIndent()
        val decoded = focusJson.decodeFromString<FocusData>(desktopLive).checked()
        assertEquals(1797896222093L, decoded.settings.peaceUntil)
        assertEquals(409003L, decoded.settings.entertainmentUsedMs)
        assertEquals(0L, decoded.settings.entertainmentBankMs)
        assertEquals(1797894831096L, decoded.settings.entertainmentStartedAt)
        assertEquals(10, decoded.settings.effectiveUnitMinutes())
        assertEquals(10, decoded.settings.effectivePricePoints())
        assertTrue(decoded.settings.peaceActive(1797894900000L))

        val older = FocusData(settings = Goals(updatedAt = 1797894536088L, guardEnabled = true, peaceUntil = 0L, entertainmentDay = "2026-12-22", entertainmentUsedMs = 409003L, entertainmentBankMs = 0L))
        assertEquals(decoded.settings, mergeFocus(listOf(older, decoded)).settings)
        assertEquals(decoded.settings, mergeFocus(listOf(decoded, older)).settings)

        val remoteWithOptional = focusJson.parseToJsonElement(
            """{"settings":{"entertainmentBankMs":600000,"entertainmentUnitMinutes":15,"entertainmentPricePoints":20,"futureSetting":1}}""",
        )
        val encodedCleared = focusJson.parseToJsonElement("""{"settings":{}}""")
        val preserved = com.self.phonetodo.sync.preserveRemoteFields(encodedCleared, remoteWithOptional).jsonObject.getValue("settings").jsonObject
        assertFalse("entertainmentBankMs" in preserved)
        assertFalse("entertainmentUnitMinutes" in preserved)
        assertFalse("entertainmentPricePoints" in preserved)
        assertEquals(JsonPrimitive(1), preserved["futureSetting"])
    }
}
