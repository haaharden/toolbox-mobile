package com.self.phonetodo.model

import kotlinx.serialization.Serializable

/** A reading is append-only. Neither Dot nor a local correction replaces source text. */
@Serializable
data class ReadingRevision(
    val id: String,
    val at: Long,
    val summary: String,
    val detail: String = "",
    val next: String = "",
    val links: List<String> = emptyList(),
    val restoreOf: String? = null,
)

val Plan.sourceVersion: Long get() = maxOf(updatedAt, createdAt, contentAt ?: 0L)
val Thought.sourceVersion: Long get() = ideas.fold(maxOf(updatedAt, createdAt, contentAt ?: 0L)) { latest, idea ->
    maxOf(latest, idea.createdAt, idea.updatedAt, idea.deletedAt ?: 0L)
}
val Plan.readingVersion: Long get() = maxOf(sourceVersion, readings.maxOfOrNull { it.at } ?: 0L)
val Thought.readingVersion: Long get() = maxOf(sourceVersion, readings.maxOfOrNull { it.at } ?: 0L)

internal val newestReading = compareByDescending<ReadingRevision> { it.at }.thenByDescending { it.id }
internal fun List<ReadingRevision>.latestReading() = minWithOrNull(newestReading)
val Plan.currentReading: ReadingRevision? get() = readings.latestReading()?.takeIf { it.summary.isNotBlank() }
val Thought.currentReading: ReadingRevision? get() = readings.latestReading()?.takeIf { it.summary.isNotBlank() }
