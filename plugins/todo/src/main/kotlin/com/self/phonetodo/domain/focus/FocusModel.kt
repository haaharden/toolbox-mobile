package com.self.phonetodo.domain.focus

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal const val MINUTE = 60_000L
internal const val EMERGENCY_PAUSE_MINUTES = 1
internal const val DEFAULT_PEACE_MINUTES = 30
internal const val PEACE_DURATION_MS = 30 * MINUTE
internal val PEACE_REDEMPTION_MINUTES = listOf(10, 20, 30, 60)
internal const val LIMIT = 720 * MINUTE
internal val rewardZone: ZoneId = ZoneId.of("Asia/Shanghai")
internal val focusJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }
internal fun Long.local(zone: ZoneId) = Instant.ofEpochMilli(this).atZone(zone)
internal fun LocalDate.start(zone: ZoneId) = atStartOfDay(zone).toInstant().toEpochMilli()
internal fun newKey() = UUID.randomUUID().toString()
internal fun emergencyPauseUntil(now: Long): Long = now + EMERGENCY_PAUSE_MINUTES * MINUTE
internal fun normalizePeaceMinutes(minutes: Int): Int =
    minutes.takeIf { it in PEACE_REDEMPTION_MINUTES } ?: DEFAULT_PEACE_MINUTES

@Serializable
internal data class Round(
    val id: String, val kind: String, val startedAt: Long, val minutes: Int?,
    val endsAt: Long, val restrict: Boolean, val revision: Int, val opId: String,
    val updatedAt: Long, val endedAt: Long?,
) {
    val resting get() = kind == "break"
    val countingUp get() = minutes == null
    // Open rounds have a guard deadline only. A timer ends by explicit stop or supersession.
    fun active(now: Long) = endedAt == null && now >= startedAt && (countingUp || now < endsAt)
    fun protectionElapsed(now: Long) = countingUp && now >= endsAt
    fun until(now: Long) = minOf(now, endedAt ?: now, if (countingUp) now else endsAt)
    fun nextTick(now: Long): Long {
        val midnight = now.local(rewardZone).toLocalDate().plusDays(1).start(rewardZone)
        val due = when {
            countingUp && (!restrict || now >= endsAt) -> midnight
            else -> minOf(midnight, endsAt, now + 45_000L)
        }
        return (due - now).coerceAtLeast(250L)
    }
    fun finish(now: Long) = if (endedAt != null) this else copy(
        endedAt = until(now).coerceAtLeast(startedAt), revision = revision + 1,
        updatedAt = maxOf(updatedAt, now), opId = newKey(),
    )
    fun extend(by: Int, now: Long): Round {
        if (resting || minutes == null || !active(now) || by !in listOf(5, 15, 30)) return this
        val next = endsAt + by * MINUTE
        if (next > startedAt + LIMIT) return this
        return copy(endsAt = next, revision = revision + 1, updatedAt = maxOf(updatedAt, now), opId = newKey())
    }
    companion object {
        fun start(now: Long, minutes: Int?, restrict: Boolean, rest: Boolean = false): Round {
            require(minutes == null || minutes in 1..720)
            val length = if (rest) 5 else minutes
            return Round(newKey(), if (rest) "break" else "focus", now, length,
                now + (length ?: 720) * MINUTE, restrict && !rest, 1, newKey(), now, null)
        }
    }
}

@Serializable internal data class Receipt(val sessionId: String, val opId: String, val status: String, val at: Long)
@Serializable internal data class AppTotal(val name: String, val seconds: Int, val opens: Int, val giveUps: Int)
@Serializable internal data class PhoneDay(
    val day: String, val zone: String, val updatedAt: Long, val complete: Boolean,
    val screenSec: Int?, val funSec: Int?, val unlocks: Int?, val giveUps: Int?,
    val longestSec: Int?, val focusOpens: Int?, val bedtimeMet: Boolean?,
    val hourlyFunSec: List<Int>?, val apps: List<AppTotal> = emptyList(),
)
internal const val ENTERTAINMENT_DAILY_QUOTA_MS = 30 * MINUTE
internal const val ENTERTAINMENT_DEFAULT_UNIT_MINUTES = 10
internal const val ENTERTAINMENT_DEFAULT_PRICE_POINTS = 10
internal const val ENTERTAINMENT_MIN_MINUTES = 10
internal const val ENTERTAINMENT_MAX_MINUTES = 1440

internal fun entertainmentRedeemCost(
    minutes: Int,
    unitMinutes: Int = ENTERTAINMENT_DEFAULT_UNIT_MINUTES,
    pricePoints: Int = ENTERTAINMENT_DEFAULT_PRICE_POINTS,
): Int {
    val safeUnit = unitMinutes.coerceIn(1, 1440).toLong()
    val safePrice = pricePoints.coerceIn(1, 10000).toLong()
    val safeMinutes = minutes.coerceAtLeast(1).toLong()
    return ((safeMinutes * safePrice + safeUnit - 1L) / safeUnit).toInt()
}

internal data class EntertainmentQuota(
    val dayKey: String,
    val active: Boolean,
    val totalMs: Long,
    val usedMs: Long,
    val dailyUsedMs: Long,
    val dailyRemainingMs: Long,
    val bankMs: Long,
    val remainingMs: Long,
    val unitMinutes: Int,
    val pricePoints: Int,
)

private fun consumeEntertainment(
    rawDay: String?,
    usedBase: Long,
    bankBase: Long,
    startAt: Long,
    endAt: Long,
    targetDay: String,
): Pair<Long, Long> {
    var cursor = startAt
    var currentDate = cursor.local(rewardZone).toLocalDate()
    var used = if (rawDay == currentDate.toString()) usedBase.coerceIn(0L, ENTERTAINMENT_DAILY_QUOTA_MS) else 0L
    var bank = bankBase.coerceAtLeast(0L)
    if (endAt > cursor) {
        while (cursor < endAt) {
            val nextMidnight = currentDate.plusDays(1).start(rewardZone)
            val sliceEnd = if (nextMidnight in (cursor + 1)..<endAt) nextMidnight else endAt
            val slice = sliceEnd - cursor
            val freeLeft = (ENTERTAINMENT_DAILY_QUOTA_MS - used).coerceAtLeast(0L)
            val takeFree = minOf(freeLeft, slice)
            used += takeFree
            val overflow = slice - takeFree
            if (overflow > 0L) bank = (bank - overflow).coerceAtLeast(0L)
            cursor = sliceEnd
            if (cursor < endAt) {
                currentDate = cursor.local(rewardZone).toLocalDate()
                used = 0L
            }
        }
    }
    val dailyUsed = if (currentDate.toString() == targetDay) used.coerceIn(0L, ENTERTAINMENT_DAILY_QUOTA_MS) else 0L
    return dailyUsed to bank
}

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable internal data class Goals(
    val updatedAt: Long = 0, val enabled: Boolean = true, val cap: Int = 60,
    val unlockGoal: Int? = null, val funGoalMin: Int? = null, val bedtimeGoal: Boolean = false,
    val guardEnabled: Boolean = false, val peaceUntil: Long = 0, val peaceCost: Int = 40,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val peaceEndedAt: Long? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val peacePausedRemainingMs: Long? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val entertainmentDay: String? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val entertainmentUsedMs: Long? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val entertainmentBankMs: Long? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val entertainmentBonusMs: Long? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val entertainmentStartedAt: Long? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val entertainmentUnitMinutes: Int? = null,
    @kotlinx.serialization.EncodeDefault(kotlinx.serialization.EncodeDefault.Mode.NEVER)
    val entertainmentPricePoints: Int? = null,
) {
    fun peaceActive(now: Long): Boolean = peaceUntil > now
    fun peacePausedMs(now: Long): Long = if (!peaceActive(now)) (peacePausedRemainingMs ?: 0L).coerceAtLeast(0L) else 0L
    fun peacePaused(now: Long): Boolean = peacePausedMs(now) > 0L

    fun effectiveUnitMinutes(): Int = (entertainmentUnitMinutes ?: ENTERTAINMENT_DEFAULT_UNIT_MINUTES).coerceIn(1, 1440)
    fun effectivePricePoints(): Int = (entertainmentPricePoints ?: ENTERTAINMENT_DEFAULT_PRICE_POINTS).coerceIn(1, 10000)

    fun entertainmentQuota(now: Long, dayKey: String = now.local(rewardZone).toLocalDate().toString()): EntertainmentQuota {
        val unitMinutes = effectiveUnitMinutes()
        val pricePoints = effectivePricePoints()
        val rawDay = entertainmentDay
        val sameDay = rawDay == dayKey
        val usedBase = if (sameDay) (entertainmentUsedMs ?: 0L).coerceIn(0L, ENTERTAINMENT_DAILY_QUOTA_MS) else 0L
        val legacyBonus = if (sameDay) (entertainmentBonusMs ?: 0L).coerceAtLeast(0L) else 0L
        val bankBase = (entertainmentBankMs ?: 0L).coerceAtLeast(0L) + legacyBonus
        val startedAt = (entertainmentStartedAt ?: 0L).coerceAtLeast(0L)
        if (peaceUntil > now) {
            val remainingMs = peaceUntil - now
            if (startedAt > 0L) {
                val (dailyUsed, bankMs) = consumeEntertainment(
                    rawDay = rawDay,
                    usedBase = (entertainmentUsedMs ?: 0L).coerceAtLeast(0L),
                    bankBase = bankBase,
                    startAt = startedAt,
                    endAt = minOf(now, peaceUntil),
                    targetDay = dayKey,
                )
                val dailyRemaining = (ENTERTAINMENT_DAILY_QUOTA_MS - dailyUsed).coerceAtLeast(0L)
                val totalMs = maxOf(ENTERTAINMENT_DAILY_QUOTA_MS + bankMs, dailyUsed + remainingMs)
                return EntertainmentQuota(
                    dayKey = dayKey,
                    active = true,
                    totalMs = totalMs,
                    usedMs = dailyUsed,
                    dailyUsedMs = dailyUsed,
                    dailyRemainingMs = dailyRemaining,
                    bankMs = bankMs,
                    remainingMs = remainingMs,
                    unitMinutes = unitMinutes,
                    pricePoints = pricePoints,
                )
            }
            val freeLeftAtBase = (ENTERTAINMENT_DAILY_QUOTA_MS - usedBase).coerceAtLeast(0L)
            val dailyRemaining = minOf(freeLeftAtBase, remainingMs)
            val dailyUsed = ENTERTAINMENT_DAILY_QUOTA_MS - dailyRemaining
            val bankMs = (remainingMs - dailyRemaining).coerceAtLeast(0L)
            val totalMs = maxOf(ENTERTAINMENT_DAILY_QUOTA_MS + maxOf(bankBase, bankMs), usedBase + remainingMs)
            return EntertainmentQuota(
                dayKey = dayKey,
                active = true,
                totalMs = totalMs,
                usedMs = dailyUsed,
                dailyUsedMs = dailyUsed,
                dailyRemainingMs = dailyRemaining,
                bankMs = bankMs,
                remainingMs = remainingMs,
                unitMinutes = unitMinutes,
                pricePoints = pricePoints,
            )
        }
        if (startedAt > 0L) {
            val effectiveEnd = if (peaceUntil > 0L) minOf(now, peaceUntil) else startedAt
            val (dailyUsed, bankMs) = consumeEntertainment(
                rawDay = rawDay,
                usedBase = (entertainmentUsedMs ?: 0L).coerceAtLeast(0L),
                bankBase = bankBase,
                startAt = startedAt,
                endAt = effectiveEnd,
                targetDay = dayKey,
            )
            val dailyRemaining = (ENTERTAINMENT_DAILY_QUOTA_MS - dailyUsed).coerceAtLeast(0L)
            return EntertainmentQuota(
                dayKey = dayKey,
                active = false,
                totalMs = ENTERTAINMENT_DAILY_QUOTA_MS + bankMs,
                usedMs = dailyUsed,
                dailyUsedMs = dailyUsed,
                dailyRemainingMs = dailyRemaining,
                bankMs = bankMs,
                remainingMs = dailyRemaining + bankMs,
                unitMinutes = unitMinutes,
                pricePoints = pricePoints,
            )
        }
        val legacyPaused = (peacePausedRemainingMs ?: 0L).coerceAtLeast(0L)
        if (legacyPaused > 0L) {
            val dailyRemainingBase = (ENTERTAINMENT_DAILY_QUOTA_MS - usedBase).coerceAtLeast(0L)
            val dailyRemaining = minOf(dailyRemainingBase, legacyPaused)
            val bankMs = bankBase + (legacyPaused - dailyRemaining).coerceAtLeast(0L)
            val dailyUsed = ENTERTAINMENT_DAILY_QUOTA_MS - dailyRemaining
            return EntertainmentQuota(
                dayKey = dayKey,
                active = false,
                totalMs = ENTERTAINMENT_DAILY_QUOTA_MS + bankMs,
                usedMs = dailyUsed,
                dailyUsedMs = dailyUsed,
                dailyRemainingMs = dailyRemaining,
                bankMs = bankMs,
                remainingMs = dailyRemaining + bankMs,
                unitMinutes = unitMinutes,
                pricePoints = pricePoints,
            )
        }
        val dailyRemaining = (ENTERTAINMENT_DAILY_QUOTA_MS - usedBase).coerceAtLeast(0L)
        return EntertainmentQuota(
            dayKey = dayKey,
            active = false,
            totalMs = ENTERTAINMENT_DAILY_QUOTA_MS + bankBase,
            usedMs = usedBase,
            dailyUsedMs = usedBase,
            dailyRemainingMs = dailyRemaining,
            bankMs = bankBase,
            remainingMs = dailyRemaining + bankBase,
            unitMinutes = unitMinutes,
            pricePoints = pricePoints,
        )
    }

    fun withGuardEnabled(enabled: Boolean, now: Long): Goals =
        copy(guardEnabled = enabled, updatedAt = maxOf(now, updatedAt + 1))

    fun withEntertainmentSettled(now: Long, dayKey: String = now.local(rewardZone).toLocalDate().toString()): Goals {
        val hasExpiredSession = peaceUntil in 1L..now
        val hasDanglingStart = peaceUntil <= now && (entertainmentStartedAt ?: 0L) > 0L
        val hasLegacyBonus = (entertainmentBonusMs ?: 0L) > 0L
        val hasLegacyPaused = peaceUntil <= now && (peacePausedRemainingMs ?: 0L) > 0L
        if (!hasExpiredSession && !hasDanglingStart && !hasLegacyBonus && !hasLegacyPaused) return this
        val q = entertainmentQuota(now, dayKey)
        if (peaceUntil > now) {
            return copy(
                peacePausedRemainingMs = null,
                entertainmentDay = dayKey,
                entertainmentUsedMs = q.dailyUsedMs,
                entertainmentBankMs = q.bankMs,
                entertainmentBonusMs = null,
                updatedAt = maxOf(now, updatedAt + 1),
            )
        }
        val nextEndedAt = if (hasExpiredSession) maxOf(now, peaceEndedAt ?: 0L, peaceUntil) else peaceEndedAt
        return copy(
            peaceUntil = 0L,
            peaceEndedAt = nextEndedAt,
            peacePausedRemainingMs = null,
            entertainmentDay = dayKey,
            entertainmentUsedMs = q.dailyUsedMs,
            entertainmentBankMs = q.bankMs,
            entertainmentBonusMs = null,
            entertainmentStartedAt = null,
            updatedAt = maxOf(now, updatedAt + 1),
        )
    }

    /**
     * Retire a legacy timer exactly once on startup or after a remote merge. Keep the
     * existing pricing and history fields readable by v1 peers. Older timers without
     * a start timestamp cannot prove any spend against a stored permanent balance.
     */
    fun retireEntertainment(now: Long): Goals {
        if (peaceUntil == 0L && entertainmentStartedAt == null &&
            peacePausedRemainingMs == null && entertainmentBonusMs == null) return this
        val quota = entertainmentQuota(now)
        val bank = if ((entertainmentStartedAt ?: 0L) > 0L) quota.bankMs
            else maxOf(entertainmentBankMs ?: 0L, quota.bankMs)
        return copy(
            peaceUntil = 0L, peaceEndedAt = maxOf(now, peaceEndedAt ?: 0L),
            peacePausedRemainingMs = null, entertainmentStartedAt = null,
            entertainmentDay = quota.dayKey, entertainmentUsedMs = quota.dailyUsedMs,
            entertainmentBankMs = bank, entertainmentBonusMs = null,
            updatedAt = maxOf(now, updatedAt + 1),
        )
    }

    fun withEntertainmentEntered(now: Long, dayKey: String = now.local(rewardZone).toLocalDate().toString()): Goals {
        val q = entertainmentQuota(now, dayKey)
        if (q.active || q.remainingMs <= 0L) return withEntertainmentSettled(now, dayKey)
        return copy(
            peaceUntil = now + q.remainingMs,
            peacePausedRemainingMs = null,
            entertainmentDay = dayKey,
            entertainmentUsedMs = q.dailyUsedMs,
            entertainmentBankMs = q.bankMs,
            entertainmentBonusMs = null,
            entertainmentStartedAt = now,
            updatedAt = maxOf(now, updatedAt + 1),
        )
    }

    fun withEntertainmentExited(now: Long, dayKey: String = now.local(rewardZone).toLocalDate().toString()): Goals {
        val q = entertainmentQuota(now, dayKey)
        if (!q.active && (peacePausedRemainingMs ?: 0L) <= 0L && (entertainmentStartedAt ?: 0L) <= 0L) {
            return withEntertainmentSettled(now, dayKey)
        }
        return copy(
            peaceUntil = 0L,
            peacePausedRemainingMs = null,
            peaceEndedAt = maxOf(now, peaceEndedAt ?: 0L),
            entertainmentDay = dayKey,
            entertainmentUsedMs = q.dailyUsedMs,
            entertainmentBankMs = q.bankMs,
            entertainmentBonusMs = null,
            entertainmentStartedAt = null,
            updatedAt = maxOf(now, updatedAt + 1),
        )
    }

    fun withPeaceExtended(
        now: Long,
        minutes: Int = DEFAULT_PEACE_MINUTES,
        dayKey: String = now.local(rewardZone).toLocalDate().toString(),
        enterImmediately: Boolean = true,
    ): Goals {
        val safeMinutes = minutes.coerceIn(1, ENTERTAINMENT_MAX_MINUTES)
        val duration = safeMinutes * MINUTE
        val q = entertainmentQuota(now, dayKey)
        val nextBankMs = q.bankMs + duration
        val shouldBeActive = q.active || enterImmediately
        return copy(
            peaceUntil = if (shouldBeActive) now + q.remainingMs + duration else 0L,
            peacePausedRemainingMs = null,
            entertainmentDay = dayKey,
            entertainmentUsedMs = q.dailyUsedMs,
            entertainmentBankMs = nextBankMs,
            entertainmentBonusMs = null,
            entertainmentStartedAt = if (shouldBeActive) now else null,
            updatedAt = maxOf(now, updatedAt + 1),
        )
    }

    fun withEntertainmentRate(unitMinutes: Int, pricePoints: Int, now: Long): Goals {
        val safeUnit = unitMinutes.coerceIn(1, 1440)
        val safePrice = pricePoints.coerceIn(1, 10000)
        if (effectiveUnitMinutes() == safeUnit && effectivePricePoints() == safePrice &&
            entertainmentUnitMinutes != null && entertainmentPricePoints != null
        ) {
            return this
        }
        return copy(
            entertainmentUnitMinutes = safeUnit,
            entertainmentPricePoints = safePrice,
            updatedAt = maxOf(now, updatedAt + 1),
        )
    }

    fun withPeacePaused(now: Long): Goals = withEntertainmentExited(now)
    fun withPeaceResumed(now: Long): Goals = withEntertainmentEntered(now)
    fun withPeaceEnded(now: Long): Goals = withEntertainmentExited(now)
}
@Serializable internal data class Review(
    val id: String, val inputHash: String, val summary: String, val suggestions: List<String>, val updatedAt: Long,
)
@Serializable internal data class FocusData(
    val version: Int = 1, val sessions: List<Round> = emptyList(), val ack: Receipt? = null,
    val days: List<PhoneDay> = emptyList(), val settings: Goals = Goals(), val reviews: List<Review> = emptyList(),
) {
    fun latest() = sessions.maxWithOrNull(roundOrder)
    fun update(round: Round) = copy(sessions = (sessions.filterNot { it.id == round.id } + round).sortedBy { it.id })
    fun expire(now: Long): FocusData {
        val last = latest() ?: return this
        return if (!last.countingUp && last.endedAt == null && now >= last.endsAt) update(last.finish(last.endsAt)) else this
    }
    fun wire() = focusJson.encodeToJsonElement(this).jsonObject

    fun checked(): FocusData = apply {
        require(sessions.distinctBy { it.id }.size == sessions.size && days.distinctBy { it.day }.size == days.size)
        require(reviews.distinctBy { it.id }.size == reviews.size)
        require(version == 1 && settings.cap in 0..500 && settings.updatedAt >= 0)
        require(settings.peaceUntil >= 0 && settings.peaceCost in 1..1000)
        require((settings.peacePausedRemainingMs ?: 0L) >= 0L)
        require((settings.entertainmentUsedMs ?: 0L) >= 0L)
        require((settings.entertainmentBankMs ?: 0L) >= 0L)
        require((settings.entertainmentBonusMs ?: 0L) >= 0L)
        require((settings.entertainmentStartedAt ?: 0L) >= 0L)
        require((settings.entertainmentUnitMinutes ?: ENTERTAINMENT_DEFAULT_UNIT_MINUTES) in 1..1440)
        require((settings.entertainmentPricePoints ?: ENTERTAINMENT_DEFAULT_PRICE_POINTS) in 1..10000)
        require((settings.unlockGoal ?: 0) >= 0 && (settings.funGoalMin ?: 0) >= 0)
        sessions.forEach {
            require(it.id.isNotBlank() && it.opId.isNotBlank() && it.revision in 1..Int.MAX_VALUE)
            require(it.kind == "focus" || it.resting && !it.restrict && it.minutes == 5 && it.endsAt - it.startedAt == 5 * MINUTE)
            require(it.startedAt > 0 && it.endsAt - it.startedAt in 1..LIMIT && it.updatedAt >= it.startedAt)
            require(it.minutes == null && it.endsAt == it.startedAt + LIMIT || it.minutes in 1..720)
            require(it.endedAt == null || it.endedAt >= it.startedAt && (it.countingUp || it.endedAt <= it.endsAt))
        }
        ack?.let { require(it.at >= 0 && it.status in setOf("applied", "permission", "disabled", "released")) }
        days.forEach {
            LocalDate.parse(it.day)
            ZoneId.of(it.zone)
            require(it.updatedAt >= 0 && listOfNotNull(it.screenSec, it.funSec, it.unlocks, it.giveUps,
                it.longestSec, it.focusOpens).all { value -> value >= 0 })
            require(it.hourlyFunSec == null || it.hourlyFunSec.size == 24 && it.hourlyFunSec.all { v -> v >= 0 })
            require(it.apps.all { a -> a.name.isNotBlank() && a.seconds >= 0 && a.opens >= 0 && a.giveUps >= 0 })
        }
        reviews.forEach {
            require(it.id.substringBefore(':') in setOf("daily", "weekly"))
            LocalDate.parse(it.id.substringAfter(':'))
            require(it.inputHash.matches(Regex("[0-9a-f]{64}")) && it.summary.isNotBlank() && it.summary.length <= 1000 &&
                it.suggestions.size in 1..2 && it.suggestions.all { s -> s.isNotBlank() && s.length <= 200 })
        }
    }
}

private val roundOrder = compareBy(Round::startedAt, Round::id)
private val revisionOrder = compareBy<Round>({ it.endedAt != null }, { -(it.endedAt ?: 0L) },
    { it.revision }, { it.updatedAt }, { it.opId }).thenBy { canonical(focusJson.encodeToJsonElement(it)) }
private fun canonical(node: JsonElement): String = when (node) {
    is JsonObject -> node.toSortedMap().entries.joinToString(",", "{", "}") { JsonPrimitive(it.key).toString() + ":" + canonical(it.value) }
    is JsonArray -> node.joinToString(",", "[", "]") { canonical(it) }
    else -> node.toString()
}
private inline fun <reified T> latestByTime(noinline time: (T) -> Long) =
    compareBy<T>(time).thenBy { canonical(focusJson.encodeToJsonElement(it)) }

internal fun mergeFocus(inputs: List<FocusData>): FocusData {
    fun <T> winners(items: List<T>, key: (T) -> String, order: Comparator<T>) =
        items.groupBy(key).toSortedMap().values.map { it.maxWithOrNull(order)!! }
    return FocusData(
        sessions = winners(inputs.flatMap { it.sessions }, Round::id, revisionOrder),
        ack = inputs.mapNotNull { it.ack }.maxWithOrNull(compareBy(Receipt::at, Receipt::sessionId, Receipt::opId, Receipt::status)),
        days = winners(inputs.flatMap { it.days }, PhoneDay::day, latestByTime(PhoneDay::updatedAt)),
        settings = inputs.map { it.settings }.maxWithOrNull(latestByTime(Goals::updatedAt)) ?: Goals(),
        reviews = winners(inputs.flatMap { it.reviews }, Review::id, latestByTime(Review::updatedAt)),
    )
}

internal data class Segment(val id: String, val from: Long, val until: Long, val first: Boolean)
internal fun FocusData.intervals(now: Long, zone: ZoneId): Map<LocalDate, List<Segment>> {
    val days = mutableMapOf<LocalDate, MutableList<Segment>>()
    val ordered = sessions.sortedWith(roundOrder)
    ordered.forEachIndexed { index, r ->
        if (!r.resting) {
            var start = r.startedAt
            val end = minOf(r.until(now), ordered.getOrNull(index + 1)?.startedAt ?: now)
            while (start < end) {
                val day = start.local(zone).toLocalDate()
                val next = minOf(end, day.plusDays(1).start(zone))
                check(next > start)
                days.getOrPut(day) { mutableListOf() }.add(Segment(r.id, start, next, start == r.startedAt))
                start = next
            }
        }
    }
    return days
}

internal fun Map<LocalDate, List<Segment>>.millisBySession(): Map<String, Long> = buildMap {
    for (segments in this@millisBySession.values) {
        for (s in segments) put(s.id, (get(s.id) ?: 0L) + (s.until - s.from))
    }
}

internal fun Round.currentIdAt(now: Long): String? = if (active(now)) id else null

internal fun Round.historyMillis(now: Long, totals: Map<String, Long>): Long =
    if (resting) minOf(now, endedAt ?: endsAt) - startedAt else totals[id] ?: 0L

internal fun List<Segment>.millis() = sumOf { it.until - it.from }
internal fun PhoneDay.closed(now: Long): Boolean {
    val midnight = LocalDate.parse(day).plusDays(1).start(ZoneId.of(zone))
    return complete && now >= midnight && updatedAt >= midnight
}

private fun slots(minutes: Long): Map<String, Int> = buildMap {
    for (i in 1..minutes / 25) put("m$i", 3)
    if (minutes >= 120) put("h2", 5)
    if (minutes >= 240) put("h4", 10)
}

internal fun FocusData.earnedIn(r: Round, activeLedger: Map<String, Int>): Int {
    val before = intervals(r.startedAt, rewardZone)
    val after = intervals(r.endedAt ?: return 0, rewardZone)
    return after.entries.sumOf { (day, list) ->
        val previous = slots(before[day].orEmpty().millis() / MINUTE)
        val crossed = slots(list.millis() / MINUTE).keys - previous.keys
        crossed.sumOf { activeLedger["focus-v1:$day:$it"] ?: 0 }
    }
}

internal fun awardTitle(id: String) = when (id.substringAfterLast(':')) {
    "h2" -> "专注满 2 小时"
    "h4" -> "专注满 4 小时"
    "unlock" -> "解锁目标"
    "fun" -> "娱乐目标"
    "bedtime" -> "睡前保护目标"
    else -> "累计专注 25 分钟"
}

internal fun FocusData.awards(now: Long, paid: Map<String, Int>, autoSince: Long = 1L): Map<String, Int> {
    if (!settings.enabled || settings.cap == 0 || autoSince !in 1L..now) return emptyMap()
    val firstScoredDate = autoSince.local(rewardZone).toLocalDate()
    val today = now.local(rewardZone).toLocalDate()
    val active = latest()?.takeIf { it.active(now) }
    val completedThrough = active?.let { maxOf(it.startedAt, today.start(rewardZone)) } ?: now
    val totals = intervals(completedThrough, rewardZone)
    val closed = days.filter { it.closed(now) && LocalDate.parse(it.day) < today }
    val grants = mutableMapOf<String, Int>()
    val spent = paid.entries.groupBy { it.key.substringAfter("focus-v1:").substringBefore(':') }
        .mapValues { (_, entries) -> entries.sumOf { it.value } }
    val statsByDay = closed.sortedBy { it.day }.withIndex().associateBy { LocalDate.parse(it.value.day) }
    for (date in (totals.keys + statsByDay.keys).sorted()) {
        if (date < firstScoredDate) continue
        val prefix = "focus-v1:$date:"
        var balance = settings.cap - (spent[date.toString()] ?: 0)
        fun grant(slot: String, points: Int) {
            if (points <= balance && prefix + slot !in paid) {
                grants[prefix + slot] = points
                balance -= points
            }
        }
        val segments = totals[date].orEmpty()
        // Keep the same daily slot IDs across devices. Enabling points must not
        // backfill milestones already crossed earlier on the very same day.
        val previous = if (date == firstScoredDate) {
            val priorMillis = segments.sumOf { (minOf(autoSince, it.until) - it.from).coerceAtLeast(0L) }
            slots(priorMillis / MINUTE).keys
        } else emptySet()
        slots(segments.millis() / MINUTE).forEach { (key, amount) ->
            if (key !in previous) grant(key, amount)
        }
        val stats = statsByDay[date]?.takeIf { it.index >= 7 }?.value ?: continue
        if (settings.unlockGoal != null && stats.unlocks != null && stats.unlocks <= settings.unlockGoal) grant("unlock", 5)
        if (settings.funGoalMin != null && stats.funSec != null && stats.funSec <= settings.funGoalMin * 60L) grant("fun", 5)
        if (settings.bedtimeGoal && stats.bedtimeMet == true) grant("bedtime", 5)
    }
    return grants
}
