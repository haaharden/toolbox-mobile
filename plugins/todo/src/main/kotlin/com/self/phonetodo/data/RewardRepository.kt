package com.self.phonetodo.data

import android.content.Context
import com.self.phonetodo.domain.editedField
import com.self.phonetodo.domain.effectiveTs
import com.self.phonetodo.domain.monotonicTs
import com.self.phonetodo.domain.RewardEngine
import com.self.phonetodo.model.Habit
import com.self.phonetodo.model.Plan
import com.self.phonetodo.model.REWARD_DATA_VERSION
import com.self.phonetodo.model.RewardData
import com.self.phonetodo.model.RewardItem
import com.self.phonetodo.model.RewardLedgerEntry
import com.self.phonetodo.model.RewardLedgerKind
import com.self.phonetodo.model.RewardRule
import com.self.phonetodo.model.RewardTriggerKind
import com.self.phonetodo.model.Todo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

internal data class PointEvent(
    val prefix: String,
    val day: String,
    val title: String,
    val points: Int,
    val complete: Boolean,
    val latestDayOnly: Boolean = false,
    val source: String = prefix + "custom",
    val onceIncludingRevoked: Boolean = false,
) {
    companion object {
        fun todo(item: Todo, day: String, complete: Boolean) =
            PointEvent(
                if (complete) "todo:${item.id}:$day:" else "todo:${item.id}:",
                day,
                item.text,
                item.rewardPoints,
                complete,
                latestDayOnly = !complete,
            )

        fun plan(item: Plan, day: String, complete: Boolean) =
            PointEvent("plan:${item.id}:", day, item.title, item.rewardPoints, complete)

        fun habit(item: Habit, day: String, complete: Boolean) =
            PointEvent("habit:${item.id}:$day:", day, item.name, item.rewardPoints, complete)
    }
}

data class RewardGrantResult(
    val totalPoints: Int,
    val entries: List<RewardLedgerEntry>,
) {
    val awarded: Boolean get() = entries.isNotEmpty()
}

data class UsageSettlementResult(
    val dayKey: String,
    val alreadySettled: Boolean,
    val totalPoints: Int,
    val matchedRuleNames: List<String>,
)

class RewardRepository internal constructor(private val dataDir: File) {

    constructor(context: Context) : this(File(context.filesDir, "phone-todo-data"))

    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val lock = Any()
    private val dataFile = File(dataDir.apply { mkdirs() }, "rewards.json")
    private val store = DurableJsonFile(dataFile, json, RewardData.serializer())

    private val _data = MutableStateFlow(loadInitial())
    val data: StateFlow<RewardData> = _data.asStateFlow()

    @Volatile
    var onDataMutated: ((RewardData, Boolean) -> Unit)? = null

    private fun loadInitial(): RewardData = store.load() ?: RewardEngine.defaultRewardData().also(store::write)

    private fun writeAtomically(next: RewardData) = store.write(next)

    private inline fun mutate(
        triggerSync: Boolean = true,
        transform: (RewardData) -> RewardData,
    ): RewardData {
        val next = synchronized(lock) {
            val current = _data.value
            val updated = transform(current).copy(version = REWARD_DATA_VERSION)
            if (updated == current) return current
            writeAtomically(updated)
            _data.value = updated
            updated
        }
        onDataMutated?.invoke(next, triggerSync)
        return next
    }

    // ─── Linked Auto-Awards (Todo / Habit / Plan) ────────────────────────────

    internal fun <T> commitWith(
        file: DurableJsonFile<T>,
        value: T,
        events: List<PointEvent>,
        now: Long,
        revokeIds: Set<String> = emptySet(),
    ): RewardGrantResult =
        applyEvents(events, now, revokeIds) { current, next ->
            if (next == current) file.write(value) else file.writePair(value, store, next)
        }

    internal fun applyEvents(
        events: List<PointEvent>,
        now: Long,
        revokeIds: Set<String> = emptySet(),
        commit: ((RewardData, RewardData) -> Unit)? = null,
    ): RewardGrantResult {
        val created = mutableListOf<RewardLedgerEntry>()
        var changed = false
        val next =
            synchronized(lock) {
                val current = _data.value
                var ledger =
                    if (revokeIds.isEmpty()) current.ledger
                    else
                        RewardEngine.normalizeLedger(
                            current.ledger.map { row ->
                                if (
                                    row.id in revokeIds &&
                                        (row.revokedAt == null || row.revokedAt == row.createdAt)
                                )
                                    row.revoke(now)
                                else row
                            }
                        )
                for (event in events) {
                    if (event.complete) {
                        if (
                            event.points == 0 ||
                                ledger.any {
                                    it.sourceKey == event.source &&
                                        (event.onceIncludingRevoked || it.revokedAt == null)
                                }
                        )
                            continue
                        val entry =
                            RewardLedgerEntry(
                                id = newId("led"),
                                kind =
                                    if (event.points > 0) RewardLedgerKind.EARN
                                    else RewardLedgerKind.ADJUST,
                                pointsDelta = event.points,
                                title = event.title,
                                sourceKey = event.source,
                                dayKey = event.day,
                                createdAt = ledger.nextAwardTimestamp(event.source, now),
                            )
                        created += entry
                        ledger = RewardEngine.normalizeLedger(ledger + entry)
                    } else {
                        val day =
                            if (event.latestDayOnly)
                                ledger
                                    .filter {
                                        it.revokedAt == null &&
                                            it.sourceKey?.startsWith(event.prefix) == true
                                    }
                                    .maxOfOrNull { it.dayKey } ?: continue
                            else null
                        ledger =
                            RewardEngine.normalizeLedger(
                                ledger.map { row ->
                                    if (
                                        (row.revokedAt == null || row.revokedAt == row.createdAt) &&
                                            row.sourceKey?.startsWith(event.prefix) == true &&
                                            (day == null || row.dayKey == day)
                                    )
                                        row.revoke(now)
                                    else row
                                }
                            )
                    }
                }
                val updated = current.copy(ledger = ledger)
                changed = updated != current
                if (commit != null) commit(current, updated) else if (changed) store.write(updated)
                _data.value = updated
                updated
            }
        if (changed && commit == null) onDataMutated?.invoke(next, true)
        return RewardGrantResult(created.sumOf { it.pointsDelta }, created)
    }

    fun applyTodoToggle(
        result: TodoToggleResult,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = applyEvents(result.pointEvents(dayKey), nowMs)

    fun awardForTodoCompleted(
        todo: Todo,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = applyEvents(listOf(PointEvent.todo(todo, dayKey, true)), nowMs)

    fun revokeForTodoUncompleted(
        todoId: String,
        dayKey: String? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): Int =
        revokePrefix(
            if (dayKey == null) "todo:$todoId:" else "todo:$todoId:$dayKey:",
            nowMs,
            dayKey == null,
        )

    fun awardForHabitChecked(
        habit: Habit,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = applyEvents(listOf(PointEvent.habit(habit, dayKey, true)), nowMs)

    fun revokeForHabitUnchecked(
        habitId: String,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = revokePrefix("habit:$habitId:$dayKey:", nowMs)

    fun awardForPlanCompleted(
        plan: Plan,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ) = applyEvents(listOf(PointEvent.plan(plan, dayKey, true)), nowMs)

    fun revokeForPlanUncompleted(planId: String, nowMs: Long = System.currentTimeMillis()) =
        revokePrefix("plan:$planId:", nowMs)

    private fun revokePrefix(prefix: String, now: Long, latestDayOnly: Boolean = false): Int {
        val before = data.value.activeLedger()
        applyEvents(listOf(PointEvent(prefix, "", "", 0, false, latestDayOnly)), now)
        val activeIds = data.value.activeLedger().map { it.id }.toSet()
        return before.filter { it.id !in activeIds }.sumOf { it.pointsDelta }
    }

    // ─── Phone Discipline Auto-Settlement ────────────────────────────────────

    fun settlePhoneUsageForDay(
        targetDayKey: String,
        unlocks: Int,
        screenMillis: Long,
        force: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
        hasData: Boolean = unlocks > 0 || screenMillis > 0L,
    ): UsageSettlementResult {
        // Distinguish "no collected usage data" (e.g. fresh install) from a real measured 0-unlock day
        if (!hasData) {
            return UsageSettlementResult(targetDayKey, alreadySettled = true, totalPoints = 0, matchedRuleNames = emptyList())
        }
        var alreadySettled = false
        var awardedTotal = 0
        var ruleNames = emptyList<String>()

        mutate { cur ->
            if (!force && targetDayKey in cur.settledUsageDays) {
                alreadySettled = true
                return@mutate cur
            }
            val screenMinutes = (screenMillis / 60_000L).toInt().coerceAtLeast(0)
            val usagePrefix = "usage:$targetDayKey:"
            val cleanedLedger = if (force) {
                cur.ledger.map { e ->
                    if (e.revokedAt == null && e.sourceKey?.startsWith(usagePrefix) == true) {
                        e.revoke(nowMs)
                    } else {
                        e
                    }
                }
            } else {
                cur.ledger
            }
            val activeKeys = cleanedLedger.filter { it.revokedAt == null }.mapNotNull { it.sourceKey }.toSet()
            val matched = RewardEngine.evaluatePhoneUsageRules(unlocks, screenMinutes, cur.rules)
            val newEntries = matched.mapNotNull { rule ->
                val sk = RewardEngine.usageSourceKey(targetDayKey, rule.id)
                if (sk in activeKeys) return@mapNotNull null
                RewardLedgerEntry(
                    id = newId("led"),
                    kind = RewardLedgerKind.EARN,
                    pointsDelta = rule.points,
                    title = "手机克制 · ${rule.name}",
                    detail = "$targetDayKey：解锁 $unlocks 次 · 屏幕 ${screenMinutes} 分钟",
                    ruleId = rule.id,
                    dayKey = targetDayKey,
                    sourceKey = sk,
                    createdAt = cleanedLedger.nextAwardTimestamp(sk, nowMs),
                )
            }
            awardedTotal = newEntries.sumOf { it.pointsDelta }
            ruleNames = matched.map { it.name }
            val nextSettled = (cur.settledUsageDays + targetDayKey).distinct().sorted().takeLast(180)
            cur.copy(
                ledger = RewardEngine.normalizeLedger(newEntries + cleanedLedger),
                settledUsageDays = nextSettled,
            )
        }
        return UsageSettlementResult(
            dayKey = targetDayKey,
            alreadySettled = alreadySettled,
            totalPoints = awardedTotal,
            matchedRuleNames = ruleNames,
        )
    }

    // ─── Manual Actions, Custom Bonus & Redemptions ──────────────────────────

    fun triggerManualRule(
        ruleId: String,
        dayKey: String,
        detail: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): Result<RewardLedgerEntry> {
        var entry: RewardLedgerEntry? = null
        mutate { cur ->
            val rule =
                cur.enabledRules().firstOrNull {
                    it.id == ruleId &&
                        it.triggerKind == RewardTriggerKind.MANUAL_ACTION &&
                        it.points != 0
                } ?: return Result.failure(IllegalArgumentException("未找到可用的快捷记分规则"))
            val limit = rule.dailyLimit
            if (limit != null && limit > 0 && cur.todayTriggerCount(rule.id, dayKey) >= limit) {
                return Result.failure(IllegalStateException("已达到今日记分上限"))
            }
            val created =
                RewardLedgerEntry(
                    id = newId("led"),
                    kind = if (rule.points > 0) RewardLedgerKind.EARN else RewardLedgerKind.ADJUST,
                    pointsDelta = rule.points,
                    title = rule.name,
                    detail = detail.trim(),
                    ruleId = rule.id,
                    dayKey = dayKey,
                    createdAt = nowMs,
                )
            entry = created
            cur.copy(ledger = RewardEngine.normalizeLedger(cur.ledger + created))
        }
        return Result.success(requireNotNull(entry))
    }

    fun addCustomBonus(
        title: String,
        points: Int,
        detail: String = "",
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Result<RewardLedgerEntry> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return Result.failure(IllegalArgumentException("名称不能为空"))
        if (points == 0) return Result.failure(IllegalArgumentException("积分不能为零"))
        val entry = RewardLedgerEntry(
            id = newId("led"),
            kind = if (points > 0) RewardLedgerKind.EARN else RewardLedgerKind.ADJUST,
            pointsDelta = points,
            title = cleanTitle,
            detail = detail.trim(),
            dayKey = dayKey,
            createdAt = nowMs,
        )
        mutate { c -> c.copy(ledger = RewardEngine.normalizeLedger(listOf(entry) + c.ledger)) }
        return Result.success(entry)
    }

    fun redeemReward(
        rewardItemId: String,
        dayKey: String,
        nowMs: Long = System.currentTimeMillis(),
    ): Result<RewardLedgerEntry> {
        var entry: RewardLedgerEntry? = null
        mutate { cur ->
            val item =
                cur.activeRewards().firstOrNull { it.id == rewardItemId && it.cost > 0 }
                    ?: return Result.failure(IllegalArgumentException("未找到可用奖励"))
            if (cur.availableBalance() < item.cost)
                return Result.failure(IllegalStateException("积分不足"))
            val created =
                RewardLedgerEntry(
                    id = newId("led"),
                    kind = RewardLedgerKind.REDEEM,
                    pointsDelta = -item.cost,
                    title = item.name,
                    detail = item.note,
                    rewardItemId = item.id,
                    dayKey = dayKey,
                    createdAt = nowMs,
                )
            entry = created
            cur.copy(ledger = RewardEngine.normalizeLedger(cur.ledger + created))
        }
        return Result.success(requireNotNull(entry))
    }

    fun revokeEntry(entryId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        var found = false
        mutate { cur ->
            val next = cur.ledger.map { e ->
                if (e.id == entryId && (e.revokedAt == null || (e.sourceKey != null && e.revokedAt == e.createdAt))) {
                    found = true
                    e.revoke(nowMs)
                } else {
                    e
                }
            }
            if (!found) cur else cur.copy(ledger = RewardEngine.normalizeLedger(next))
        }
        return found
    }

    fun revokeEntries(entryIds: Collection<String>, nowMs: Long = System.currentTimeMillis()): Int {
        if (entryIds.isEmpty()) return 0
        val idSet = entryIds.toSet()
        var count = 0
        mutate { cur ->
            val next = cur.ledger.map { e ->
                if (e.id in idSet && (e.revokedAt == null || (e.sourceKey != null && e.revokedAt == e.createdAt))) {
                    count++
                    e.revoke(nowMs)
                } else {
                    e
                }
            }
            if (count == 0) cur else cur.copy(ledger = RewardEngine.normalizeLedger(next))
        }
        return count
    }

    // ─── Dynamic Rule & Reward Pool CRUD ─────────────────────────────────────

    fun saveRule(rule: RewardRule, nowMs: Long = System.currentTimeMillis()): RewardRule =
        persistRule(rule, null, nowMs) ?: rule

    internal fun saveRule(initial: RewardRule?, draft: RewardRule): RewardRule? =
        persistRule(draft, initial, System.currentTimeMillis())

    private fun persistRule(rule: RewardRule, initial: RewardRule?, nowMs: Long): RewardRule? {
        if (rule.name.isBlank()) return null
        if (rule.points == 0) return null
        if (rule.triggerKind == RewardTriggerKind.PHONE_USAGE && rule.points <= 0) return null
        val clean = rule.copy(
            id = rule.id.ifBlank { newId("rule") },
            name = rule.name.trim(),
            points = rule.points,
            dailyLimit = rule.dailyLimit?.takeIf { it > 0 },
            maxUnlocks = rule.maxUnlocks.coerceIn(1, 500),
            maxScreenMinutes = rule.maxScreenMinutes.coerceIn(5, 1440),
        )
        var saved: RewardRule? = null
        mutate { cur ->
            val current = cur.rules.firstOrNull { it.id == clean.id }
            if (current?.deletedAt != null) return@mutate cur
            if (current == null) {
                if (initial != null) return@mutate cur
                val created = clean.copy(createdAt = nowMs, updatedAt = nowMs, deletedAt = null)
                saved = created
                return@mutate cur.copy(rules = cur.rules + created)
            }
            val draft = if (initial == null) clean else {
                current.copy(
                    name = editedField(initial.name.trim(), clean.name, current.name),
                    points = editedField(initial.points, clean.points, current.points),
                    triggerKind = editedField(initial.triggerKind, clean.triggerKind, current.triggerKind),
                    dailyLimit = editedField(initial.dailyLimit?.takeIf { it > 0 }, clean.dailyLimit, current.dailyLimit),
                    iconKey = editedField(initial.iconKey, clean.iconKey, current.iconKey),
                    todoScope = editedField(initial.todoScope, clean.todoScope, current.todoScope),
                    categoryId = editedField(initial.categoryId, clean.categoryId, current.categoryId),
                    planId = editedField(initial.planId, clean.planId, current.planId),
                    keyword = editedField(initial.keyword.trim(), clean.keyword, current.keyword),
                    habitId = editedField(initial.habitId, clean.habitId, current.habitId),
                    planScope = editedField(initial.planScope, clean.planScope, current.planScope),
                    usageMetric = editedField(initial.usageMetric, clean.usageMetric, current.usageMetric),
                    maxUnlocks = editedField(initial.maxUnlocks.coerceIn(1, 500), clean.maxUnlocks, current.maxUnlocks),
                    maxScreenMinutes = editedField(initial.maxScreenMinutes.coerceIn(5, 1440), clean.maxScreenMinutes, current.maxScreenMinutes),
                    tierGroup = editedField(initial.tierGroup, clean.tierGroup, current.tierGroup),
                )
            }
            val normalized = draft.copy(createdAt = current.createdAt, updatedAt = current.updatedAt, deletedAt = null)
            if (normalized == current) {
                saved = current
                return@mutate cur
            }
            val updated = normalized.copy(updatedAt = monotonicTs(nowMs, current.effectiveTs()))
            saved = updated
            cur.copy(rules = cur.rules.map { if (it.id == current.id) updated else it })
        }
        return saved
    }

    fun toggleRuleEnabled(ruleId: String, enabled: Boolean, nowMs: Long = System.currentTimeMillis()) {
        mutate { cur ->
            cur.copy(
                rules = cur.rules.map { r ->
                    if (r.id == ruleId && r.deletedAt == null && r.enabled != enabled) {
                        r.copy(enabled = enabled, updatedAt = monotonicTs(nowMs, r.effectiveTs()))
                    } else r
                },
            )
        }
    }

    fun deleteRule(ruleId: String, nowMs: Long = System.currentTimeMillis()) {
        mutate { cur ->
            cur.copy(
                rules = cur.rules.map { r ->
                    if (r.id == ruleId && r.deletedAt == null) {
                        val at = monotonicTs(nowMs, r.effectiveTs())
                        r.copy(deletedAt = at, updatedAt = at)
                    } else r
                },
            )
        }
    }

    fun saveRewardItem(item: RewardItem, nowMs: Long = System.currentTimeMillis()): RewardItem =
        persistRewardItem(item, null, nowMs) ?: item

    internal fun saveRewardItem(initial: RewardItem?, draft: RewardItem): RewardItem? =
        persistRewardItem(draft, initial, System.currentTimeMillis())

    private fun persistRewardItem(item: RewardItem, initial: RewardItem?, nowMs: Long): RewardItem? {
        val clean = item.copy(
            id = item.id.ifBlank { newId("rew") },
            name = item.name.trim(),
            cost = item.cost.coerceIn(1, 99999),
            note = item.note.trim(),
        )
        var saved: RewardItem? = null
        mutate { cur ->
            val current = cur.rewards.firstOrNull { it.id == clean.id }
            if (current?.deletedAt != null) return@mutate cur
            if (current == null) {
                if (initial != null) return@mutate cur
                val created = clean.copy(createdAt = nowMs, updatedAt = nowMs, deletedAt = null)
                saved = created
                return@mutate cur.copy(rewards = cur.rewards + created)
            }
            val draft = if (initial == null) clean else {
                current.copy(
                    name = editedField(initial.name.trim(), clean.name, current.name),
                    cost = editedField(initial.cost.coerceIn(1, 99999), clean.cost, current.cost),
                    note = editedField(initial.note.trim(), clean.note, current.note),
                    iconKey = editedField(initial.iconKey, clean.iconKey, current.iconKey),
                    enabled = editedField(initial.enabled, clean.enabled, current.enabled),
                )
            }
            val normalized = draft.copy(createdAt = current.createdAt, updatedAt = current.updatedAt, deletedAt = null)
            if (normalized == current) {
                saved = current
                return@mutate cur
            }
            val updated = normalized.copy(updatedAt = monotonicTs(nowMs, current.effectiveTs()))
            saved = updated
            cur.copy(rewards = cur.rewards.map { if (it.id == current.id) updated else it })
        }
        return saved
    }

    fun deleteRewardItem(itemId: String, nowMs: Long = System.currentTimeMillis()) {
        mutate { cur ->
            cur.copy(
                rewards = cur.rewards.map { item ->
                    if (item.id == itemId && item.deletedAt == null) {
                        val at = monotonicTs(nowMs, item.effectiveTs())
                        item.copy(deletedAt = at, updatedAt = at)
                    } else item
                },
            )
        }
    }

    internal fun driveReplace(expected: RewardData, next: RewardData) {
        if (expected == next) return
        synchronized(lock) {
            check(_data.value == expected)
            writeAtomically(next)
            _data.value = next
        }
        onDataMutated?.invoke(next, false)
    }

    fun mergeFromSync(incoming: RewardData, nowMs: Long = System.currentTimeMillis()): RewardData {
        val result = synchronized(lock) {
            val current = _data.value
            val merged = RewardEngine.mergeForSync(current, incoming, nowMs)
            if (RewardEngine.isSemanticallyEqual(current, merged)) return current
            writeAtomically(merged)
            _data.value = merged
            merged
        }
        onDataMutated?.invoke(result, false)
        return result
    }

    // Reserve revokedAt == createdAt for deduplication markers on source-linked entries.
    private fun RewardLedgerEntry.revoke(nowMs: Long): RewardLedgerEntry =
        copy(revokedAt = if (sourceKey == null || nowMs > createdAt) nowMs else createdAt + 1)

    private fun List<RewardLedgerEntry>.nextAwardTimestamp(source: String, nowMs: Long): Long =
        maxOf(nowMs, asSequence().filter { it.sourceKey == source && (it.revokedAt ?: 0L) > it.createdAt }.mapNotNull { it.revokedAt }.maxOrNull() ?: nowMs)

    private fun newId(prefix: String): String =
        "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(10)}"
}
