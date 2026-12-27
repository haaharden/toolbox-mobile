package com.self.phonetodo.domain

import com.self.phonetodo.model.ReadingRevision
import com.self.phonetodo.model.latestReading
import com.self.phonetodo.model.newestReading

/** Two devices can accept the same request at different times. Keep its first application. */
internal fun mergeReadings(records: List<ReadingRevision>): List<ReadingRevision> {
    if (records.size <= 1) return records
    val earliest = compareBy(ReadingRevision::at).thenComparator { a, b ->
        if (a == b) 0 else compareSyncPayload(a, b, ReadingRevision.serializer())
    }
    return records.groupBy { it.id }.values.map { it.minWith(earliest) }.sortedWith(newestReading)
}

/** Resolve restorations from the stored revision, never from a stale editor's copy of its text. */
internal fun List<ReadingRevision>.appendReading(
    version: Long,
    draft: ReadingRevision,
): List<ReadingRevision>? {
    if (version !in 0L until 9_007_199_254_740_991L || draft.id.isBlank() || any { it.id == draft.id }) return null
    val stamp = monotonicTs(draft.at, version)
    val fresh = when (val previous = draft.restoreOf) {
        null -> {
            if (draft.summary.isBlank() || draft.summary.length > 1000 || draft.detail.length > 12_000 ||
                draft.next.length > 1000 || draft.links.size > 30 || draft.links.distinct().size != draft.links.size
            ) return null
            draft.copy(at = stamp)
        }
        "@original" -> ReadingRevision(draft.id, stamp, "", links = latestReading()?.links.orEmpty(), restoreOf = previous)
        else -> {
            val source = firstOrNull { it.id == previous } ?: return null
            source.copy(id = draft.id, at = stamp, restoreOf = previous)
        }
    }
    return listOf(fresh) + this
}
