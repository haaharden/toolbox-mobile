package com.self.phonetodo.data

import android.content.Context
import com.self.phonetodo.domain.effectiveTs
import com.self.phonetodo.domain.monotonicTs
import com.self.phonetodo.domain.JournalEngine
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.model.DailyReflectionCheckin
import com.self.phonetodo.model.JOURNAL_DATA_VERSION
import com.self.phonetodo.model.JournalData
import com.self.phonetodo.model.JournalEntry
import com.self.phonetodo.model.ReflectionTopic
import com.self.phonetodo.model.JournalMood
import com.self.phonetodo.model.dailyCheckinId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

class JournalRepository internal constructor(private val dataDir: File) {

    constructor(context: Context) : this(File(context.filesDir, "phone-todo-data"))

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val lock = Any()
    private val dataFile = File(dataDir.apply { mkdirs() }, "journals.json")
    private val store = DurableJsonFile(dataFile, json, JournalData.serializer())

    private val _data = MutableStateFlow(loadInitial())
    val data: StateFlow<JournalData> = _data.asStateFlow()

    @Volatile
    var onDataMutated: ((JournalData, Boolean) -> Unit)? = null

    private fun loadInitial(): JournalData = store.load() ?: JournalData()

    private fun writeAtomically(next: JournalData) = store.write(next)

    private inline fun mutate(
        triggerSync: Boolean = true,
        transform: (JournalData) -> JournalData,
    ): JournalData {
        val next = synchronized(lock) {
            val current = _data.value
            val updated = transform(current).copy(version = JOURNAL_DATA_VERSION)
            if (updated == current) return current
            writeAtomically(updated)
            _data.value = updated
            updated
        }
        onDataMutated?.invoke(next, triggerSync)
        return next
    }

    fun setReflectionReminder(
        time: String?,
        now: Long = System.currentTimeMillis(),
        triggerSync: Boolean = true,
    ): JournalData {
        val cleaned = time?.trim()?.takeIf { it.isNotEmpty() }
        val normalized = cleaned?.let {
            runCatching { java.time.LocalTime.parse(it) }.getOrNull()?.let { it.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT)) }
        }
        return mutate(triggerSync = triggerSync) { cur ->
            if (cur.reflectionReminderTime == normalized && cur.reflectionReminderUpdatedAt > 0L) cur
            else cur.copy(
                reflectionReminderTime = normalized,
                reflectionReminderUpdatedAt = monotonicTs(now, cur.reflectionReminderUpdatedAt),
            )
        }
    }

    /**
     * One-time migration from legacy device-local `AppSettings.reflectionReminderTime` into
     * synced `JournalData.reflectionReminderTime` when `reflectionReminderUpdatedAt == 0L`.
     */
    fun migrateLegacyReflectionReminder(
        legacyTime: String?,
        now: Long = System.currentTimeMillis(),
    ): Boolean {
        val cleaned = legacyTime?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val valid = runCatching { java.time.LocalTime.parse(cleaned) }.getOrNull()
            ?.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT))
        synchronized(lock) {
            if (_data.value.reflectionReminderUpdatedAt != 0L || _data.value.reflectionReminderTime != null) return false
        }
        if (valid != null) {
            setReflectionReminder(valid, now = now, triggerSync = false)
        }
        return true
    }

    fun saveTopic(draft: ReflectionTopic, now: Long = System.currentTimeMillis()) {
        require(draft.name.isNotBlank())
        mutate { cur ->
            val existing = cur.reflectionTopics.firstOrNull { it.id == draft.id }
            val updated =
                draft.copy(
                    name = draft.name.trim(),
                    createdAt = existing?.createdAt ?: now,
                    updatedAt =
                        existing?.let {
                            monotonicTs(now, maxOf(it.updatedAt, it.createdAt, it.deletedAt ?: 0))
                        } ?: now,
                )
            cur.copy(
                reflectionTopics =
                    (cur.reflectionTopics.filterNot { it.id == draft.id } + updated).sortedWith(
                        compareBy(
                            ReflectionTopic::order,
                            ReflectionTopic::createdAt,
                            ReflectionTopic::id,
                        )
                    )
            )
        }
    }

    fun updateTopic(
        topicId: String,
        now: Long = System.currentTimeMillis(),
        edit: (ReflectionTopic) -> ReflectionTopic,
    ): Boolean {
        var updatedAny = false
        mutate { cur ->
            val nextTopics = cur.reflectionTopics.map { existing ->
                if (existing.id != topicId || existing.deletedAt != null) return@map existing
                val draft = edit(existing)
                val cleanName = draft.name.trim()
                if (cleanName.isEmpty()) return@map existing
                val normalized = draft.copy(
                    id = existing.id,
                    name = cleanName,
                    createdAt = existing.createdAt,
                    updatedAt = existing.updatedAt,
                    deletedAt = null,
                )
                updatedAny = true
                if (normalized == existing) existing
                else normalized.copy(
                    updatedAt = monotonicTs(now, maxOf(existing.updatedAt, existing.createdAt, existing.deletedAt ?: 0)),
                )
            }
            cur.copy(
                reflectionTopics = nextTopics.sortedWith(
                    compareBy(
                        ReflectionTopic::order,
                        ReflectionTopic::createdAt,
                        ReflectionTopic::id,
                    )
                ),
            )
        }
        return updatedAny
    }

    fun deleteTopic(topicId: String, now: Long = System.currentTimeMillis()): ReflectionTopic? {
        var deleted: ReflectionTopic? = null
        mutate { cur ->
            val target = cur.reflectionTopics.firstOrNull { it.id == topicId && it.deletedAt == null }
                ?: return@mutate cur
            val at = monotonicTs(now, maxOf(target.updatedAt, target.createdAt, target.deletedAt ?: 0L))
            deleted = target
            cur.copy(
                reflectionTopics = cur.reflectionTopics.map { topic ->
                    if (topic.id == topicId) topic.copy(deletedAt = at, updatedAt = at) else topic
                },
            )
        }
        return deleted
    }

    fun orderTopics(ids: List<String>, now: Long = System.currentTimeMillis()) {
        val order = ids.withIndex().associate { it.value to it.index }
        mutate { cur ->
            cur.copy(
                reflectionTopics =
                    cur.reflectionTopics
                        .map { topic ->
                            val index = order[topic.id]
                            if (index == null || index == topic.order) topic
                            else
                                topic.copy(
                                    order = index,
                                    updatedAt =
                                        monotonicTs(now, maxOf(topic.updatedAt, topic.createdAt)),
                                )
                        }
                        .sortedWith(
                            compareBy(
                                ReflectionTopic::order,
                                ReflectionTopic::createdAt,
                                ReflectionTopic::id,
                            )
                        )
            )
        }
    }

    fun saveReflection(
        topicId: String,
        day: String,
        content: String,
        rewards: RewardRepository,
        now: Long = System.currentTimeMillis(),
        markDraftCheckin: Boolean = false,
    ): Boolean {
        val parsedDay = LocalDate.parse(day)
        if (now >= REAL_EPOCH_THRESHOLD_MS) {
            val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            if (parsedDay.isAfter(today)) return false
        }
        var wasFilled = false
        val next =
            synchronized(lock) {
                val cur = _data.value
                val topic =
                    cur.reflectionTopics.firstOrNull { it.id == topicId && it.deletedAt == null }
                        ?: return false
                val id = "reflection:$topicId:$day"
                val old =
                    cur.activeEntries()
                        .filter { it.dateKey == day && it.topicId == topicId }
                        .maxByOrNull { it.updatedAt } ?: cur.entries.firstOrNull { it.id == id }
                wasFilled = old?.deletedAt == null && !old?.content.isNullOrBlank()
                val base = old ?: JournalEntry(id = id, dateKey = day, createdAt = now)
                val entry =
                    base.copy(
                        topicId = topicId,
                        title = topic.name,
                        content = content,
                        deletedAt = null,
                    )
                var updated =
                    if (old == entry) cur
                    else
                        cur.copy(
                            entries =
                                JournalEngine.sortEntries(
                                    cur.entries.filterNot { it.id == entry.id } +
                                        entry.copy(
                                            updatedAt =
                                                old?.let { monotonicTs(now, it.effectiveTs()) }
                                                    ?: now
                                        )
                                )
                        )
                if (markDraftCheckin && updated.activeDailyCheckin(day) == null) {
                    val existingForDay = updated.dailyCheckins.filter { it.dateKey == day }
                    val prevTs = existingForDay.maxOfOrNull { it.effectiveTimestamp() } ?: 0L
                    val at = monotonicTs(now, prevTs)
                    val draft = DailyReflectionCheckin(
                        id = dailyCheckinId(day),
                        dateKey = day,
                        createdAt = existingForDay.minOfOrNull { it.createdAt }?.takeIf { it > 0L } ?: at,
                        updatedAt = at,
                        deletedAt = null,
                    )
                    updated = updated.copy(
                        dailyCheckins = JournalEngine.sortDailyCheckins(
                            updated.dailyCheckins.filterNot { it.dateKey == day } + draft,
                        ),
                    )
                }
                rewards.commitWith(store, updated, emptyList(), now)
                _data.value = updated
                updated
            }
        if (content.isNotBlank()) {
            val source = com.self.phonetodo.domain.PointsRuleKeys.reflection(day)
            if (!wasFilled || rewards.data.value.ledger.none { it.sourceKey == source }) {
                rewards.awardReflection(day, now)
            }
        } else {
            val stillHasContent = next.entries.any { it.deletedAt == null && it.dateKey == day && it.topicId != null && it.content.isNotBlank() }
            val completed = next.activeDailyCheckin(day)?.completedAt != null
            if (!stillHasContent && !completed) {
                rewards.revokePointsSource(com.self.phonetodo.domain.PointsRuleKeys.reflection(day), now)
            }
        }
        onDataMutated?.invoke(next, true)
        return true
    }

    /** Persist the daily thought answer so yes/no/skip survives sync and restart. */
    fun saveDailyThought(
        day: String,
        question: String,
        answer: String,
        rewards: RewardRepository,
        now: Long = System.currentTimeMillis(),
    ): JournalEntry? {
        val parsedDay = runCatching { LocalDate.parse(day) }.getOrNull() ?: return null
        if (now >= REAL_EPOCH_THRESHOLD_MS) {
            val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            if (parsedDay.isAfter(today)) return null
        }
        val cleanAnswer = answer.trim().lowercase()
        if (cleanAnswer !in setOf("yes", "no", "skip", "draft")) return null
        val id = "daily-thought:$day"
        var saved: JournalEntry? = null
        mutate { cur ->
            val previous = cur.entries.firstOrNull { it.id == id }
            val base = previous ?: JournalEntry(id = id, dateKey = day, createdAt = now)
            val next = base.copy(
                dateKey = day,
                title = question.trim(),
                content = cleanAnswer,
                topicId = null,
                deletedAt = null,
                updatedAt = if (previous == null) now else monotonicTs(now, previous.effectiveTs()),
            )
            saved = next
            if (previous == next) cur
            else cur.copy(entries = JournalEngine.sortEntries(cur.entries.filterNot { it.id == id } + next))
        }
        if (cleanAnswer == "yes") rewards.awardDailyThought(day, affirmed = true, nowMs = now)
        else rewards.awardDailyThought(day, affirmed = false, nowMs = now)
        return saved
    }

    /** Store the one-line tomorrow plan in the synced journal and award it once. */
    fun saveTomorrowPlan(
        day: String,
        text: String,
        rewards: RewardRepository,
        now: Long = System.currentTimeMillis(),
    ): JournalEntry? {
        val parsedDay = runCatching { LocalDate.parse(day) }.getOrNull() ?: return null
        if (now >= REAL_EPOCH_THRESHOLD_MS) {
            val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            if (parsedDay.isAfter(today)) return null
        }
        val clean = text.trim()
        if (clean.isEmpty()) return null
        val id = "journal:$day"
        var saved: JournalEntry? = null
        mutate { cur ->
            val previous = cur.entries
                .filter { it.deletedAt == null && it.dateKey == day && it.topicId == null &&
                    !it.id.startsWith("daily-thought:") && !it.id.startsWith("dot:") && it.tomorrowOneThing.isNotBlank() }
                .maxByOrNull { it.updatedAt }
            // A newly appended personal note must not become the target of an edit to a plan.
            val canonical = cur.entries.firstOrNull { it.id == id }
            val base = previous ?: canonical?.takeIf { it.deletedAt == null } ?: JournalEntry(id = id, dateKey = day, createdAt = now)
            val next = base.copy(
                dateKey = day,
                tomorrowOneThing = clean,
                topicId = null,
                deletedAt = null,
                updatedAt = monotonicTs(now, (previous ?: canonical)?.effectiveTs() ?: 0L),
            )
            saved = next
            if (previous == next) cur
            else cur.copy(entries = JournalEngine.sortEntries(cur.entries.filterNot { it.id == base.id } + next))
        }
        rewards.awardTomorrowPlan(day, now)
        return saved
    }

    /**
     * Saves or explicitly completes the per-day unified reflection check-in (symptom + exercise + completion).
     * Strictly preserves `null` (unanswered) vs `0`/`false`. Deduplicates by `dateKey` using canonical ID
     * `daily-checkin:<dateKey>`. Rejects future dates.
     */
    fun saveDailyCheckin(
        dateKey: String,
        breathSeverity: Int?,
        aerobicMinutes: Int?,
        strengthDone: Boolean?,
        markCompleted: Boolean = false,
        now: Long = System.currentTimeMillis(),
    ): DailyReflectionCheckin? = saveDailyCheckinInternal(
        dateKey = dateKey,
        breathSeverity = breathSeverity,
        aerobicMinutes = aerobicMinutes,
        anaerobicMinutes = null,
        exerciseItems = null,
        strengthDone = strengthDone,
        markCompleted = markCompleted,
        now = now,
        updateExerciseDetails = false,
    )

    /** Saves the full exercise detail form, including anaerobic minutes and today's exercise items. */
    fun saveDailyCheckinWithExercise(
        dateKey: String,
        breathSeverity: Int?,
        aerobicMinutes: Int?,
        anaerobicMinutes: Int?,
        exerciseItems: String,
        strengthDone: Boolean?,
        markCompleted: Boolean = false,
        now: Long = System.currentTimeMillis(),
    ): DailyReflectionCheckin? = saveDailyCheckinInternal(
        dateKey = dateKey,
        breathSeverity = breathSeverity,
        aerobicMinutes = aerobicMinutes,
        anaerobicMinutes = anaerobicMinutes,
        exerciseItems = exerciseItems,
        strengthDone = strengthDone,
        markCompleted = markCompleted,
        now = now,
        updateExerciseDetails = true,
    )

    private fun saveDailyCheckinInternal(
        dateKey: String,
        breathSeverity: Int?,
        aerobicMinutes: Int?,
        anaerobicMinutes: Int?,
        exerciseItems: String?,
        strengthDone: Boolean?,
        markCompleted: Boolean,
        now: Long,
        updateExerciseDetails: Boolean,
    ): DailyReflectionCheckin? {
        val parsedDay = runCatching { LocalDate.parse(dateKey) }.getOrNull() ?: return null
        if (now >= REAL_EPOCH_THRESHOLD_MS) {
            val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
            if (parsedDay.isAfter(today)) return null
        }
        val normalizedBreath = breathSeverity?.coerceIn(0, 4)
        val normalizedAerobic = aerobicMinutes?.coerceAtLeast(0)
        val normalizedAnaerobic = anaerobicMinutes?.coerceAtLeast(0)
        val normalizedExerciseItems = exerciseItems.orEmpty().replace("\r\n?".toRegex(), "\n").trim()
        var saved: DailyReflectionCheckin? = null
        mutate { cur ->
            val existingForDay = cur.dailyCheckins.filter { it.dateKey == dateKey }
            val existingActive = cur.activeDailyCheckin(dateKey)
            val prevTs = existingForDay.maxOfOrNull { it.effectiveTimestamp() } ?: 0L
            val at = monotonicTs(now, prevTs)
            val nextCompletedAt = if (markCompleted) {
                existingActive?.completedAt ?: at
            } else {
                existingActive?.completedAt
            }
            val canonicalId = dailyCheckinId(dateKey)
            val createdAt = existingActive?.createdAt?.takeIf { it > 0L }
                ?: existingForDay.firstOrNull { it.id == canonicalId }?.createdAt?.takeIf { it > 0L }
                ?: at
            val candidate = DailyReflectionCheckin(
                id = canonicalId,
                dateKey = dateKey,
                breathSeverity = normalizedBreath,
                aerobicMinutes = normalizedAerobic,
                anaerobicMinutes = if (updateExerciseDetails) normalizedAnaerobic else existingActive?.anaerobicMinutes,
                exerciseItems = if (updateExerciseDetails) normalizedExerciseItems else existingActive?.exerciseItems.orEmpty(),
                strengthDone = strengthDone,
                completedAt = nextCompletedAt,
                createdAt = createdAt,
                updatedAt = existingActive?.updatedAt ?: at,
                deletedAt = null,
            )
            if (existingActive != null && existingForDay.size == 1 && existingActive == candidate) {
                saved = existingActive
                return@mutate cur
            }
            val updated = candidate.copy(updatedAt = at)
            saved = updated
            cur.copy(
                dailyCheckins = JournalEngine.sortDailyCheckins(
                    cur.dailyCheckins.filterNot { it.dateKey == dateKey } + updated,
                ),
            )
        }
        return saved
    }

    fun deleteDailyCheckin(
        dateKey: String,
        now: Long = System.currentTimeMillis(),
    ): DailyReflectionCheckin? {
        var deleted: DailyReflectionCheckin? = null
        mutate { cur ->
            val existingActive = cur.activeDailyCheckin(dateKey) ?: return@mutate cur
            val prevTs = cur.dailyCheckins.filter { it.dateKey == dateKey }.maxOf { it.effectiveTimestamp() }
            val at = monotonicTs(now, prevTs)
            val tombstone = existingActive.copy(
                id = dailyCheckinId(dateKey),
                updatedAt = at,
                deletedAt = at,
            )
            deleted = tombstone
            cur.copy(
                dailyCheckins = JournalEngine.sortDailyCheckins(
                    cur.dailyCheckins.filterNot { it.dateKey == dateKey } + tombstone,
                ),
            )
        }
        return deleted
    }

    fun addEntry(
        dateKey: String,
        title: String = "",
        content: String = "",
        mood: JournalMood? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): JournalEntry? {
        val cleanTitle = title.trim()
        val cleanContent = content.trimEnd()
        if (cleanTitle.isEmpty() && cleanContent.trim().isEmpty()) return null
        val safeDate = JournalEngine.normalizeDateKey(dateKey, PlannerEngine.todayDayKey(nowMs))
        val created = JournalEntry(
            id = newId(),
            dateKey = safeDate,
            title = cleanTitle,
            content = cleanContent,
            mood = mood,
            createdAt = nowMs,
            updatedAt = nowMs,
            deletedAt = null,
        )
        mutate { cur ->
            cur.copy(entries = listOf(created) + cur.entries)
        }
        return created
    }

    fun updateEntry(
        entryId: String,
        dateKey: String,
        title: String,
        content: String,
        mood: JournalMood?,
        nowMs: Long = System.currentTimeMillis(),
    ): JournalEntry? = updateEntry(entryId, nowMs) {
        it.copy(
            dateKey = JournalEngine.normalizeDateKey(dateKey, PlannerEngine.todayDayKey(nowMs)),
            title = title.trim(), content = content.trimEnd(), mood = mood,
        )
    }

    internal fun updateEntry(
        entryId: String,
        nowMs: Long = System.currentTimeMillis(),
        edit: (JournalEntry) -> JournalEntry,
    ): JournalEntry? {
        var updatedItem: JournalEntry? = null
        mutate { cur ->
            val nextList = cur.entries.map { existing ->
                if (existing.id != entryId || existing.deletedAt != null) return@map existing
                val draft = edit(existing)
                if (draft.title.isBlank() && draft.content.isBlank()) return@map existing
                val updated = if (draft == existing) existing
                else draft.copy(updatedAt = monotonicTs(nowMs, existing.effectiveTs()))
                updated.also { updatedItem = it }
            }
            cur.copy(entries = nextList)
        }
        return updatedItem
    }

    fun deleteEntry(entryId: String, nowMs: Long = System.currentTimeMillis()): JournalEntry? {
        var previous: JournalEntry? = null
        mutate { cur ->
            val target = cur.entries.firstOrNull { it.id == entryId && it.deletedAt == null }
                ?: return@mutate cur
            val at = monotonicTs(nowMs, target.effectiveTs())
            previous = target
            cur.copy(
                entries = cur.entries.map { item ->
                    if (item.id == entryId) item.copy(deletedAt = at, updatedAt = at) else item
                },
            )
        }
        return previous
    }

    fun restoreEntry(snapshot: JournalEntry, nowMs: Long = System.currentTimeMillis()) {
        mutate { cur ->
            val previous = cur.entries.firstOrNull { it.id == snapshot.id }
            val at = monotonicTs(nowMs, maxOf(snapshot.effectiveTs(), previous?.effectiveTs() ?: 0L))
            val restored = snapshot.copy(deletedAt = null, updatedAt = at)
            cur.copy(
                entries = if (previous != null) {
                    cur.entries.map { if (it.id == snapshot.id) restored else it }
                } else {
                    listOf(restored) + cur.entries
                },
            )
        }
    }

    internal fun driveReplace(expected: JournalData, next: JournalData) {
        if (expected == next) return
        synchronized(lock) {
            check(_data.value == expected)
            writeAtomically(next)
            _data.value = next
        }
        onDataMutated?.invoke(next, false)
    }

    fun mergeFromSync(
        remoteMerged: JournalData,
        nowMs: Long = System.currentTimeMillis(),
    ): JournalData {
        var changed = false
        val merged = synchronized(lock) {
            val current = _data.value
            val result = JournalEngine.merge(current, remoteMerged, nowMs)
            if (!JournalEngine.isSemanticallyEqual(current, result)) {
                writeAtomically(result)
                _data.value = result
                changed = true
            }
            result
        }
        if (changed) {
            onDataMutated?.invoke(merged, false)
        }
        return merged
    }

    private fun newId(): String =
        "jr_${UUID.randomUUID().toString().replace("-", "").take(10)}"

    companion object {
        private const val REAL_EPOCH_THRESHOLD_MS = 946_684_800_000L // 2000-01-01T00:00:00Z
    }
}
