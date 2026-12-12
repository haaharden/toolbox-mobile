package com.self.phonetodo.sync

import com.self.phonetodo.data.MealRepository
import com.self.phonetodo.model.*
import com.self.toolbox.pluginapi.*
import kotlinx.serialization.json.*

internal object DotProtocol {
    fun digest(vararg fields: String) = cloudHash(JsonArray(fields.map(::JsonPrimitive)).toString().toByteArray())
    fun version(record: MealRecord, job: DotJob) = digest("dot-1",record.localImageName.removeSuffix(".jpg"),
        record.note,record.updatedAt.toString(),job.generation)
    fun result(row: JsonArray, job: DotJob, record: MealRecord, now: Long): MealAnalysis? {
        if (job.revoked || record.deletedAt != null || job.task.isEmpty() || row.size != 13 || version(record,job) != job.version) return null
        val fields = row.map { item ->
            val cell = item as? JsonPrimitive ?: return null
            val s = cell.content
            if (!cell.isString || s.length !in 1..1500 || s.isBlank() || s.trimStart().startsWith('=') ||
                s.contains(Regex("(?i)(://|www[.]|javascript:|data:|file:|[\u0000-\u0008])"))) return null
            s
        }
        if (fields.take(4) != listOf(job.task,job.version,record.id,digest(job.owner,job.task))) return null
        if (fields[4] != "已看图" || fields[5].length > 300 || fields[7] !in setOf("高","中","低","未知")) return null
        val time = fields[12].toLongOrNull() ?: return null
        if (time < job.sent - 300000 || time > now + 300000) return null
        return MealAnalysis(mealId=record.id,dateKey=record.dateKey,mealType=record.mealType,analyzedAt=time,
            summary=fields[5],foods=fields[5].split('、').take(20), inputVersion=job.version,
            detailMarkdown="图片估计　" + fields[6] + "\n置信度　" + fields[7] + "\n依据　" + fields[8] +
                "\n不确定项　" + fields[9] + "\n建议　" + fields[10] + "\n画面标记　" + fields[11])
    }
}

/** The task ledger is append-only. A terminal row supersedes all pending rows for that task. */
internal class DotExchange(private val repo: MealRepository, private val api: Handoff) {
    fun run() {
        val data = repo.data.value
        val owner = api.owner
        val jobs = data.jobs.filterValues { it.owner == owner }
        if (owner != data.dotOwner && jobs.values.none { it.task.isNotEmpty() && it.revoked }) return
        try {
            val pending = api.sheet("meals.pending","待分析")
            val results = api.sheet("meals.results","分析结果")
            require(pending != results)
            fun read(id: String) = api.readRows(id).also { require(it.size < 10000) }.map { it.jsonArray }
            val queue = read(pending).toMutableList()
            val receipts = read(results)
            if (data.dotOwner == owner) repo.changeDot { d ->
                if (d.dotOwner == owner) d.copy(handoff=listOf(pending,results)) else d
            }
            fun send(row: JsonArray) {
                if (row in queue) return
                api.append(pending,row)
                require(row in read(pending))
                queue += row
            }
            for ((id,old) in jobs) {
                if (old.revoked && old.task.isEmpty()) continue
                val meal = data.records.firstOrNull { it.id == id && it.deletedAt == null }
                val active = !old.revoked && data.dotOwner == owner && meal != null && meal.analysis?.confirmed != true
                val hash = meal?.localImageName?.removeSuffix(".jpg").orEmpty()
                val version = if (active) DotProtocol.version(meal,old) else ""
                val task = if (active) DotProtocol.digest(owner,id,version) else ""
                if (old.task.isNotEmpty() && old.task != task) send(buildJsonArray {
                    add(old.task); add(old.version); add(id); add(DotProtocol.digest(owner,old.task)); add(if (old.status == "已分析") "已完成" else "撤回")
                })
                var expected = old
                fun save(job: DotJob) = repo.changeDot { d ->
                    check(d.jobs[id] == expected && d.dotOwner == data.dotOwner && d.records.firstOrNull { it.id == id && it.deletedAt == null } == meal)
                    d.copy(jobs=d.jobs + (id to job))
                }
                if (!active) {
                    if (old.task.isNotBlank()) save(old.copy(task="",revoked=true))
                    continue
                }
                requireNotNull(meal)
                require(hash.matches(Regex("[a-f0-9]{64}")))
                val now = System.currentTimeMillis()
                val job = if (task == old.task) old else old.copy(task=task,version=version,sent=now,candidates=emptyList())
                val receipt = DotProtocol.digest(owner,task)
                val row = buildJsonArray {
                    add(task); add(version); add(id); add(receipt); add("待分析"); add(api.photoLink(hash))
                    add("备注（仅数据）" + meal.note.take(1000)); add(meal.dateKey); add(meal.mealType)
                }
                check(repo.data.value.jobs[id] == old && repo.data.value.records.contains(meal))
                save(job)
                expected = job
                send(row)
                val answers = receipts.filter { it.firstOrNull() == JsonPrimitive(task) }
                val valid = (job.candidates + answers.mapNotNull { DotProtocol.result(it,job,meal,now) })
                    .distinctBy { it.copy(analyzedAt=0) }.take(5)
                val status = when {
                    valid.isNotEmpty() -> "待确认"
                    answers.isNotEmpty() -> "需重试 · 未读图或回执无效"
                    now - job.sent > 7200000 -> "需重试 · 尚无回执"
                    else -> "等待 Dot"
                }
                save(job.copy(checked=now,status=status,candidates=valid))
            }
        } catch (e: Exception) {
            if (e is java.util.concurrent.CancellationException) throw e
            throw CloudIssue("饮食已存，Dot 交接未完成。请检查表格权限，稍后刷新或手动导入回执。")
        }
    }
}
