package com.self.phonetodo.domain.focus

import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.serialization.Serializable

internal enum class Signal { RESUME, PAUSE, UNLOCK, LOCK, ON, OFF, REBOOT }
internal data class Mark(val at: Long, val signal: Signal, val pkg: String = "", val windowClass: String? = null)
@Serializable internal data class Usage(
    val millis: Long = 0, val opens: Int = 0, val gives: Int = 0, val distractions: Int = 0,
)
@Serializable internal data class Measured(
    val day: String, val zone: String, val at: Long, val complete: Boolean,
    val screen: Long, val unlocks: Int, val longestScreen: Long, val longestFun: Long,
    val focusOpens: Int, val hours: List<Long>, val screenHours: List<Long>, val unlockHours: List<Int>,
    val apps: Map<String, Usage>, val funKnown: Boolean, val bedtimeMet: Boolean?,
    val top: String? = null, val split: Boolean = false, val unlockEvidence: Boolean = false,
) {
    // The legacy discipline rules grant both screen and unlock awards together.
    // A local SCREEN_ON session or an absent keyguard stream is insufficient.
    val canSettleUsage get() = complete && unlockEvidence && screen > 0

    fun phone(labels: Map<String, String>? = null): PhoneDay = PhoneDay(
        day, zone, at, complete, (screen / 1000).toInt(),
        if (funKnown) (hours.sum() / 1000).toInt() else null, unlocks.takeIf { unlockEvidence },
        apps.values.sumOf { it.gives }, if (funKnown) (longestFun / 1000).toInt() else null,
        focusOpens.takeIf { funKnown }, bedtimeMet, hours.map { (it / 1000).toInt() }.takeIf { funKnown },
        if (labels == null) emptyList() else apps.entries
            .filter { labels[it.key]?.isNotBlank() == true && labels[it.key] != it.key }
            .groupBy { labels.getValue(it.key) }.toSortedMap().map { (name, rows) ->
                AppTotal(name, (rows.sumOf { it.value.millis } / 1000).toInt(),
                    rows.sumOf { it.value.opens }, rows.sumOf { it.value.gives })
            },
    )
}

// Slice by actual instants to handle skipped/repeated hours without stalling.
internal inline fun sliceHours(from: Long, end: Long, zone: ZoneId, block: (Int, Long, Long) -> Unit) {
    var at = from
    while (at < end) {
        val local = at.local(zone)
        val next = minOf(end, local.truncatedTo(ChronoUnit.HOURS).plusHours(1).toInstant().toEpochMilli())
        block(local.hour, at, next)
        at = next
    }
}

/** One owner at a time. A return to an already visible split pane is never a new launch. */
internal fun measure(
    events: List<Mark>, date: LocalDate, zone: ZoneId, now: Long,
    prefs: Preferences, focus: List<Segment>, observedSince: Long, prior: Map<String, Usage> = emptyMap(),
    guardSince: Long = 0, liveForeground: Boolean = false,
): Measured? {
    val start = date.start(zone)
    val midnight = date.plusDays(1).start(zone)
    val end = minOf(midnight, now)
    // A live app can span midnight with no event yet today. Historical reports still
    // require evidence inside the day and must not infer usage from a prior day alone.
    if (end <= start || events.isEmpty() || !liveForeground && events.none { it.at in start until end }) return null
    val apps = prior.mapValues { Usage(gives = it.value.gives, distractions = it.value.distractions) }.toMutableMap()
    val hours = LongArray(24)
    val screenHours = LongArray(24)
    val unlockHours = IntArray(24)
    val resumed = linkedSetOf<String>()
    var awake = false
    var locked = false
    var awaitingUnlock = true
    var lastUnlock = Long.MIN_VALUE / 2
    var last = start
    var longestScreen = 0L
    var longestFun = 0L
    var screen = 0L
    var funRun = 0L
    var focusOpens = 0
    var lastOwner: String? = null
    var lastEnd = 0L
    var launch: Long? = null
    var bedtimeMiss = false
    var interrupted = false
    val bedtime = prefs.periods.firstOrNull { it.name == "睡前" && it.enabled && it.start != it.end }
    // Include both sides of midnight and periods wholly inside a single hour.
    val protected = if (bedtime == null) emptyList() else listOf(date.minusDays(1), date).mapNotNull { day ->
        if (day.dayOfWeek.value !in bedtime.weekdays) return@mapNotNull null
        val until = if (bedtime.end < bedtime.start) day.plusDays(1) else day
        val a = day.atTime(bedtime.start / 60, bedtime.start % 60).atZone(zone).toInstant().toEpochMilli()
        val b = until.atTime(bedtime.end / 60, bedtime.end % 60).atZone(zone).toInstant().toEpochMilli()
        if (b <= start || a >= midnight || b <= a) null else maxOf(start, a) to minOf(midnight, b)
    }
    fun span(until: Long) {
        if (until <= last) return
        val from = last
        last = until
        if (!awake || locked) return
        val pkg = resumed.lastOrNull()
        val funApp = pkg != null && prefs.entertainment(pkg)
        screen += until - from
        longestScreen = maxOf(longestScreen, screen)
        sliceHours(from, until, zone) { h, a, b ->
            screenHours[h] += b - a
            if (funApp) {
                hours[h] += b - a
                if (protected.any { (begin, end) -> a < end && begin < b }) bedtimeMiss = true
            }
        }
        if (pkg == null) return
        if (funApp) {
            if (from - lastEnd > 1500) funRun = 0
            funRun += until - from
            longestFun = maxOf(longestFun, funRun)
        } else funRun = 0
        val item = apps[pkg] ?: Usage()
        val opened = launch?.takeIf { it >= start && until - it >= 750 }
        if (opened != null) {
            if (funApp && focus.any { opened in it.from until it.until }) focusOpens++
            launch = null
        }
        apps[pkg] = item.copy(millis = item.millis + until - from, opens = item.opens + if (opened == null) 0 else 1)
        lastOwner = pkg
        lastEnd = until
    }
    for ((at, signal, pkg) in events) {
        if (at >= end) break
        span(at)
        when (signal) {
            Signal.ON -> if (!awaitingUnlock) awake = true
            Signal.UNLOCK -> {
                if (at >= start && at - lastUnlock >= 1500 && awaitingUnlock) {
                    unlockHours[at.local(zone).hour]++
                    lastUnlock = at
                }
                awake = true
                locked = false
                awaitingUnlock = false
            }
            Signal.LOCK, Signal.OFF, Signal.REBOOT -> {
                if (signal == Signal.REBOOT && at >= start) interrupted = true
                awake = false
                // A device with no keyguard may emit STARTUP without any KEYGUARD_HIDDEN.
                // Never infer an unlock from this. Actual resume events re-establish foreground.
                if (signal == Signal.REBOOT) locked = false
                if (signal == Signal.LOCK) locked = true
                awaitingUnlock = true
                screen = 0
                funRun = 0
                resumed.clear()
                launch = null
            }
            Signal.RESUME -> if (pkg.isNotBlank()) {
                if (!locked) awake = true
                if (resumed.lastOrNull() != pkg) {
                    val visible = resumed.remove(pkg)
                    resumed.add(pkg)
                    launch = at.takeUnless { visible || locked || lastOwner == pkg && at - lastEnd <= 1500 }
                }
            }
            Signal.PAUSE -> {
                if (pkg == resumed.lastOrNull()) launch = null
                resumed.remove(pkg)
            }
        }
    }
    span(end)
    val full = observedSince in 1..start && end == midnight && !interrupted && screenHours.sum() > 0
    val known = prefs.rules.values.any { it.entertainment }
    val bedtimeTracked = protected.isNotEmpty() && guardSince in 1..protected.first().first
    return Measured(date.toString(), zone.id, end, full, screenHours.sum(), unlockHours.sum(),
        longestScreen, longestFun, focusOpens, hours.toList(), screenHours.toList(), unlockHours.toList(),
        apps, known, if (full && known && bedtimeTracked && prefs.pausedUntil <= start) !bedtimeMiss else null,
        resumed.lastOrNull()?.takeIf { awake && !locked }, resumed.size > 1,
        events.any { it.at in start until end && it.signal == Signal.UNLOCK })
}
