package com.self.phonetodo.model

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

const val THOUGHT_DATA_VERSION = 1

@Serializable
data class ThoughtIdea(
    val id: String,
    val content: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null,
)

/** content is the editable draft. Ideas use their own clocks, not the draft's updatedAt. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class Thought(
    val id: String,
    val title: String,
    val content: String = "",
    val pinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val deletedAt: Long? = null,
    val ideas: List<ThoughtIdea> = emptyList(),
    val contentAt: Long? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val readings: List<ReadingRevision> = emptyList(),
) {
    fun activeIdeas(): List<ThoughtIdea> = ideas.filter { it.deletedAt == null }
        .sortedWith(compareByDescending<ThoughtIdea> { it.createdAt }.thenBy { it.id })
    fun lastActivity(): Long = ideas.fold(maxOf(updatedAt, readings.latestReading()?.at ?: 0L)) { latest, idea ->
        if (idea.deletedAt == null) maxOf(latest, idea.updatedAt, idea.createdAt) else latest
    }
}

@Serializable
data class ThoughtData(
    val version: Int = THOUGHT_DATA_VERSION,
    val thoughts: List<Thought> = emptyList(),
) {
    fun activeThoughts(): List<Thought> = thoughts.filter { it.deletedAt == null }
}
