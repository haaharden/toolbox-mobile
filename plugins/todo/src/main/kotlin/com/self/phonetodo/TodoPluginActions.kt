package com.self.phonetodo


import com.self.phonetodo.domain.actionReminder
import com.self.phonetodo.domain.ReminderMode

import com.self.phonetodo.domain.JournalEngine
import com.self.phonetodo.domain.PlannerEngine
import com.self.phonetodo.domain.RewardEngine
import com.self.phonetodo.domain.ThoughtEngine
import com.self.phonetodo.model.PhoneUsageMetric
import com.self.phonetodo.model.PlanHorizonType
import com.self.phonetodo.model.PlanMatchScope
import com.self.phonetodo.model.PlanScope
import com.self.phonetodo.model.PlanStatus
import com.self.phonetodo.model.RewardRule
import com.self.phonetodo.model.RewardTriggerKind
import com.self.phonetodo.model.TodoMatchScope
import com.self.toolbox.pluginapi.PluginAction
import com.self.toolbox.pluginapi.PluginActionResult
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Zero-coupling [PluginAction] capabilities published by [TodoPlugin] onto `PluginActionBus`.
 * Any other plugin (such as Zai AI) can discover and invoke these actions without importing `:plugins:todo`.
 */
internal fun createTodoPluginActions(plugin: TodoPlugin): List<PluginAction> = listOf(
    object : PluginAction {
        override val id: String = "todo_list_today"
        override val title: String = "查看今日待办、规划与积分概览"
        override val description: String = "获取今天的未完成待办、进行中的规划、每日习惯打卡进度、手机使用统计与当前积分状态。"
        override val paramsSchemaJson: String = """{"type":"object","properties":{"include_done":{"type":"boolean","description":"是否包含今日已完成待办，默认 false"}}}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val repo = plugin.requireTodoRepository()
            val rewardRepo = plugin.requireRewardRepository()
            val usageOverview = plugin.refreshUsageOverview(System.currentTimeMillis())
            val args = runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
            val includeDone = args.optBoolean("include_done", false)
            val nowMs = System.currentTimeMillis()
            val todayKey = PlannerEngine.todayDayKey(nowMs)
            val data = repo.data.value
            val rewardData = rewardRepo.data.value
            val activePlans = data.activePlans().filter { it.status == PlanStatus.ACTIVE }
            val planTitleById = data.activePlans().associate { it.id to it.title }
            val activeTodos = data.activeTodos()
            val todayTodos = activeTodos
                .filter { it.parentId == null && PlannerEngine.matchesDayView(it, todayKey, nowMs) }
                .filter { includeDone || !it.done }
            val habitsSummary = PlannerEngine.habitDaySummary(data.activeHabits(), todayKey)
            val balance = rewardData.availableBalance()
            val todayEarned = rewardData.todayEarned(todayKey)
            val screenMinutes = (usageOverview.todayScreenMillis / 60_000L).toInt()

            val todosArr = JSONArray()
            todayTodos.forEach { t ->
                val obj = JSONObject()
                    .put("id", t.id)
                    .put("text", t.text)
                    .put("done", t.done)
                    .put("pinned", t.pinned)
                    .put("strong_alert", t.reminder != null && t.strongAlert)
                t.reminder?.let { r ->
                    obj.put("reminder_time", r.time).put("reminder_date", r.date).put("reminder_zone", r.timeZone)
                    r.nextAt?.let { obj.put("reminder_next_at", it) }
                }
                if (t.planId != null) {
                    obj.put("plan_id", t.planId)
                    planTitleById[t.planId]?.let { obj.put("plan_title", it) }
                }
                todosArr.put(obj)
            }
            val plansArr = JSONArray()
            val linkedByPlan = PlannerEngine.linkedTodosByPlan(activeTodos)
            activePlans.forEach { p ->
                val prog = PlannerEngine.computePlanProgress(p, linkedByPlan[p.id].orEmpty())
                plansArr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("title", p.title)
                        .put("percent", prog.percent)
                        .put("progress_label", prog.sourceLabel),
                )
            }
            val payload = JSONObject()
                .put("today", todayKey)
                .put("pending_count", todayTodos.count { !it.done })
                .put("todos", todosArr)
                .put("active_plans_count", activePlans.size)
                .put("active_plans", plansArr)
                .put("habits_done", habitsSummary.completedCount)
                .put("habits_total", habitsSummary.totalCount)
            payload.put("reward_balance", balance).put("reward_today_earned", todayEarned)
            payload.put("today_unlocks", usageOverview.todayUnlocks).put("today_screen_minutes", screenMinutes)

            val summary = buildString {
                append("今日（$todayKey）有 ${todayTodos.count { !it.done }} 项未完成待办")
                if (activePlans.isNotEmpty()) {
                    append("，进行中规划 ${activePlans.size} 项")
                }
                if (habitsSummary.totalCount > 0) {
                    append("，习惯已完成 ${habitsSummary.completedCount}/${habitsSummary.totalCount}")
                }
                append("，可用积分 $balance（今日 +$todayEarned）")
                append("，今日解锁 ${usageOverview.todayUnlocks} 次 / 屏幕 ${screenMinutes} 分钟")
            }
            return PluginActionResult(ok = true, summary = summary, payloadJson = payload.toString())
        }
    },

    object : PluginAction {
        override val id: String = "todo_add_task"
        override val title: String = "添加待办"
        override val description: String = "新建一条待办事项，可安排到今天/明天/指定日期或放入所有待办（不限日期），可选普通提醒或闹钟强提醒，并可关联到规划。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"text":{"type":"string","description":"待办内容"},"reward_points":{"type":"integer","description":"可选：完成积分，默认 0"},"scope":{"type":"string","enum":["day","backlog"],"description":"是否安排执行日期：day=安排日期（默认），backlog=不限日期仅放所有待办"},"reminder_time":{"type":"string","description":"可选，设备本地时间 HH:mm，未指定时不提醒"},"strong_alert":{"type":"boolean","description":"仅在用户要求闹钟或强提醒时为 true，必须同时指定提醒时间。默认 false"},"day_offset":{"type":"integer","description":"当 scope 为 day 时的日期偏移：0=今天，1=明天，2=后天，默认 0"},"pinned":{"type":"boolean","description":"是否置顶，默认 false"},"plan_id":{"type":"string","description":"可选：关联的规划 ID"},"plan_title":{"type":"string","description":"可选：按名称模糊匹配关联的规划"}},"required":["text"]}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val repo = plugin.requireTodoRepository()
            val args = runCatching { JSONObject(argsJson) }.getOrNull()
                ?: return PluginActionResult(ok = false, summary = "参数 JSON 无效")
            val text = args.optString("text", "").trim()
            if (text.isBlank()) {
                return PluginActionResult(ok = false, summary = "待办内容不能为空")
            }
            val nowMs = System.currentTimeMillis()
            val todayKey = PlannerEngine.todayDayKey(nowMs)
            val scopeStr = args.optString("scope", "day").lowercase()
            val dayOffset = args.optInt("day_offset", 0).toLong()
            val pinned = args.optBoolean("pinned", false)
            val rawPlanId = args.optString("plan_id", "").trim()
            val rawPlanTitle = args.optString("plan_title", "").trim()

            val activePlans = repo.data.value.activePlans()
            val matches = when {
                rawPlanId.isNotBlank() -> activePlans.filter { it.id == rawPlanId }
                rawPlanTitle.isNotBlank() -> activePlans.filter { it.title.contains(rawPlanTitle, ignoreCase = true) }
                else -> emptyList()
            }
            if (matches.size > 1) return PluginActionResult(ok = false, summary = "匹配到多个规划，请指定规划 ID")
            val matchedPlan = matches.singleOrNull()
            if (matchedPlan == null && (rawPlanId.isNotBlank() || rawPlanTitle.isNotBlank())) {
                return PluginActionResult(ok = false, summary = "未找到要关联的规划，请重新选择")
            }

            val (planScope, planTarget, label) = when (scopeStr) {
                "backlog", "none", "all" -> Triple(PlanScope.BACKLOG, null, "所有待办")
                else -> {
                    val targetDay = PlannerEngine.shiftDayKey(todayKey, dayOffset)
                    val dayLabel = when (dayOffset) {
                        0L -> "今天"
                        1L -> "明天"
                        else -> targetDay
                    }
                    Triple(PlanScope.DAY, targetDay, dayLabel)
                }
            }

            val strong = args.optBoolean("strong_alert", false)
            val reminder = try {
                actionReminder(planTarget, args.optString("reminder_time", "").trim(), strong, nowMs)
            } catch (e: IllegalArgumentException) {
                return PluginActionResult(ok = false, summary = e.message.orEmpty())
            }
            val created = repo.addTodo(
                text = text,
                categoryId = null,
                reminder = reminder,
                strongAlert = strong,
                pinned = pinned,
                planScope = planScope,
                planTarget = planTarget,
                planId = matchedPlan?.id,
                rewardPoints = args.optInt("reward_points", 0),
            ) ?: return PluginActionResult(ok = false, summary = "创建待办失败")
            val payload = JSONObject()
                .put("id", created.id)
                .put("text", created.text)
                .put("scope", planScope.name)
                .put("target", planTarget)
                .put("strong_alert", strong)
            if (reminder != null) payload.put("reminder_time", reminder.time).put("reminder_next_at", reminder.nextAt)
            if (matchedPlan != null) {
                payload.put("plan_id", matchedPlan.id).put("plan_title", matchedPlan.title)
            }
            val reminderSuffix = reminder?.let { "（${ReminderMode.of(true, strong).label} · ${it.time}）" }.orEmpty()
            val planSuffix = matchedPlan?.let { "（已关联规划「${it.title}」）" }.orEmpty()
            return PluginActionResult(
                ok = true,
                summary = "已添加待办「${created.text}」到$label$reminderSuffix$planSuffix",
                payloadJson = payload.toString(),
            )
        }
    },

    object : PluginAction {
        override val id: String = "todo_complete_task"
        override val title: String = "完成待办"
        override val description: String = "根据 ID 或标题完成待办，并结算该待办的自定义积分。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"todo_id":{"type":"string","description":"待办 ID（可选）"},"keyword":{"type":"string","description":"待办标题关键词（当未提供 todo_id 时用于匹配）"}}}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val repo = plugin.requireTodoRepository()
            val args = runCatching { JSONObject(argsJson) }.getOrNull()
                ?: return PluginActionResult(ok = false, summary = "参数 JSON 无效")
            val todoId = args.optString("todo_id", "").trim()
            val keyword = args.optString("keyword", "").trim()
            val pending = plugin.requireTodoRepository().data.value.activeTodos().filter { !it.done }
            val target = when {
                todoId.isNotBlank() -> pending.firstOrNull { it.id == todoId }
                keyword.isNotBlank() -> pending.firstOrNull { it.text.contains(keyword, ignoreCase = true) }
                else -> null
            } ?: return PluginActionResult(ok = false, summary = "未找到匹配的未完成待办")

            val result = repo.toggleTodoDone(target.id)
                ?: return PluginActionResult(ok = false, summary = "未找到匹配的未完成待办")
            val award = result.award
            val ptsSuffix = if (award.awarded) "，记入 ${award.totalPoints} 积分" else ""
            return PluginActionResult(
                ok = true,
                summary = "已完成待办「${target.text}」$ptsSuffix",
                payloadJson = JSONObject()
                    .put("id", target.id)
                    .put("text", target.text)
                    .put("points_awarded", award.totalPoints)
                    .toString(),
            )
        }
    },

    object : PluginAction {
        override val id: String = "plan_list"
        override val title: String = "查看规划"
        override val description: String = "列出当前规划及其子规划。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"include_done":{"type":"boolean","description":"是否包含已完成规划，默认 false"}}}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val repo = plugin.requireTodoRepository()
            val args = runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
            val includeDone = args.optBoolean("include_done", false)
            val todayKey = PlannerEngine.todayDayKey()
            val rows = PlannerEngine.buildPlanViewRows(plugin.requireTodoRepository().data.value.activePlans())
            val list = if (includeDone) rows.pendingTop + rows.doneTop else rows.pendingTop
            val arr = JSONArray()
            list.forEach { p ->
                val subsArr = JSONArray()
                rows.childrenByParent[p.id].orEmpty().forEach { s ->
                    subsArr.put(JSONObject().put("id", s.id).put("title", s.title).put("done", s.isCompleted()))
                }
                arr.put(
                    JSONObject()
                        .put("id", p.id)
                        .put("title", p.title)
                        .put("done", p.isCompleted())
                        .put("period", PlannerEngine.planPeriodTag(p, todayKey) ?: "")
                        .put("note", p.note)
                        .put("sub_plans", subsArr),
                )
            }
            val payload = JSONObject()
                .put("total", list.size)
                .put("plans", arr)
            return PluginActionResult(
                ok = true,
                summary = "当前共有 ${list.size} 项规划",
                payloadJson = payload.toString(),
            )
        }
    },

    object : PluginAction {
        override val id: String = "plan_create"
        override val title: String = "新建规划"
        override val description: String = "创建一条独立的规划（目标/项目/方向），与日常待办解耦，可附带思路说明和目标周期。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"title":{"type":"string","description":"规划标题"},"reward_points":{"type":"integer","description":"可选：完成积分，默认 0"},"note":{"type":"string","description":"规划思路、达成标准或备注（可选）"},"status":{"type":"string","enum":["active","idea"],"description":"状态，默认 active"},"horizon":{"type":"string","enum":["open","month","quarter","year"],"description":"目标周期类型，默认 open（长期不限）"}},"required":["title"]}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val repo = plugin.requireTodoRepository()
            val args = runCatching { JSONObject(argsJson) }.getOrNull()
                ?: return PluginActionResult(ok = false, summary = "参数 JSON 无效")
            val title = args.optString("title", "").trim()
            if (title.isBlank()) {
                return PluginActionResult(ok = false, summary = "规划标题不能为空")
            }
            val note = args.optString("note", "").trim()
            val status = if (args.optString("status", "active").equals("idea", ignoreCase = true)) {
                PlanStatus.IDEA
            } else {
                PlanStatus.ACTIVE
            }
            val horizon = when (args.optString("horizon", "open").lowercase()) {
                "month" -> PlanHorizonType.MONTH
                "quarter" -> PlanHorizonType.QUARTER
                "year" -> PlanHorizonType.YEAR
                else -> PlanHorizonType.OPEN
            }
            val todayKey = PlannerEngine.todayDayKey()
            val periodKey = PlannerEngine.defaultPeriodKeyForHorizon(horizon, todayKey)
            val created = repo.addPlan(
                title = title,
                note = note,
                status = status,
                rewardPoints = args.optInt("reward_points", 0),
                horizonType = horizon,
                periodKey = periodKey,
            ) ?: return PluginActionResult(ok = false, summary = "创建规划失败")
            return PluginActionResult(
                ok = true,
                summary = "已创建规划「${created.title}」",
                payloadJson = JSONObject()
                    .put("id", created.id)
                    .put("title", created.title)
                    .put("status", created.status.name)
                    .toString(),
            )
        }
    },

    // ─── ADHD Reward / Points Actions ────────────────────────────────────────

    object : PluginAction {
        override val id: String = "reward_status"
        override val title: String = "查看积分与奖励"
        override val description: String = "获取当前余额、今日积分变动、自动计分状态、手动记分动作与可兑换奖励。"
        override val paramsSchemaJson: String = """{"type":"object","properties":{}}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val rewardRepo = plugin.requireRewardRepository()
            val todayKey = PlannerEngine.todayDayKey()
            val data = rewardRepo.data.value
            val usageOverview = if (data.autoPointsEnabled) plugin.requireUsageRepository().refresh() else null
            val balance = data.availableBalance()
            val todayEarned = data.todayEarned(todayKey)
            val todaySpent = data.todaySpent(todayKey)
            val preview = usageOverview?.takeIf {
                it.hasUsageStatsPermission && it.todayUnlocks > 0 && it.todayScreenMillis > 0
            }?.let { usage ->
                RewardEngine.buildTodayUsagePreview(
                    unlocks = usage.todayUnlocks,
                    screenMillis = usage.todayScreenMillis,
                    rules = RewardEngine.phoneRules(data.rules, plugin.focus.state.value.data.settings.let {
                        it.enabled && it.unlockGoal != null
                    }),
                )
            }

            val manualArr = JSONArray()
            data.enabledRules()
                .filter { it.triggerKind == RewardTriggerKind.MANUAL_ACTION }
                .forEach { r ->
                    manualArr.put(
                        JSONObject()
                            .put("id", r.id)
                            .put("name", r.name)
                            .put("points", r.points)
                            .put("used_today", data.todayTriggerCount(r.id, todayKey))
                            .put("daily_limit", r.dailyLimit ?: JSONObject.NULL),
                    )
                }
            val rewardsArr = JSONArray()
            data.redeemableRewards().forEach { item ->
                rewardsArr.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("name", item.name)
                        .put("cost", item.cost)
                        .put("affordable", balance >= item.cost),
                )
            }
            val payload = JSONObject()
                .put("balance", balance)
                .put("today_earned", todayEarned)
                .put("today_spent", todaySpent)
                .put("auto_points_enabled", data.autoPointsEnabled)
                .put("today_unlocks", preview?.unlocks ?: JSONObject.NULL)
                .put("today_screen_minutes", preview?.screenMinutes ?: JSONObject.NULL)
                .put("projected_usage_points", preview?.projectedPoints ?: JSONObject.NULL)
                .put("manual_actions", manualArr)
                .put("rewards", rewardsArr)

            val summary = "当前可用积分 $balance（今日 +$todayEarned，-$todaySpent）。" + when {
                !data.autoPointsEnabled -> "目前仅手动计分。"
                preview != null -> "今日用机预计可得 +${preview.projectedPoints} 分。"
                else -> "用机数据不足，暂不估算奖励。"
            }
            return PluginActionResult(ok = true, summary = summary, payloadJson = payload.toString())
        }
    },

    object : PluginAction {
        override val id: String = "reward_trigger"
        override val title: String = "记录积分（快捷动作或临时加分）"
        override val description: String = "按名称匹配触发某条快捷加分动作（如“学习”“运动”“启动”），或直接记录一笔自定义临时加分。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"rule_id":{"type":"string","description":"可选：快捷动作规则 ID"},"keyword":{"type":"string","description":"可选：快捷动作名称关键词"},"title":{"type":"string","description":"自定义临时加分标题（当不走已有规则时使用）"},"points":{"type":"integer","description":"本次记分（非零，可为负数）"},"detail":{"type":"string","description":"可选备注"}}}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val rewardRepo = plugin.requireRewardRepository()
            val args = runCatching { JSONObject(argsJson) }.getOrNull()
                ?: return PluginActionResult(ok = false, summary = "参数 JSON 无效")
            val todayKey = PlannerEngine.todayDayKey()
            val ruleId = args.optString("rule_id", "").trim()
            val keyword = args.optString("keyword", "").trim()
            val title = args.optString("title", "").trim()
            val points = args.optInt("points", 0)
            val detail = args.optString("detail", "").trim()

            val manualRules = rewardRepo.data.value.enabledRules()
                .filter { it.triggerKind == RewardTriggerKind.MANUAL_ACTION }
            val matchedRule = when {
                ruleId.isNotBlank() -> manualRules.firstOrNull { it.id == ruleId }
                keyword.isNotBlank() -> manualRules.firstOrNull { it.name.contains(keyword, ignoreCase = true) }
                title.isNotBlank() && points == 0 -> manualRules.firstOrNull { it.name.contains(title, ignoreCase = true) }
                else -> null
            }

            val res = if (matchedRule != null) {
                rewardRepo.triggerManualRule(matchedRule.id, todayKey, detail = detail)
            } else {
                val cleanTitle = title.ifBlank { keyword }
                rewardRepo.addCustomBonus(title = cleanTitle, points = points, detail = detail, dayKey = todayKey)
            }

            return res.fold(
                onSuccess = { entry ->
                    val newBal = rewardRepo.data.value.availableBalance()
                    PluginActionResult(
                        ok = true,
                        summary = "已记录「${entry.title}」${entry.pointsDelta} 积分（当前余额 $newBal）",
                        payloadJson = JSONObject()
                            .put("entry_id", entry.id)
                            .put("points", entry.pointsDelta)
                            .put("balance", newBal)
                            .toString(),
                    )
                },
                onFailure = { err ->
                    PluginActionResult(ok = false, summary = err.message ?: "记录积分失败")
                },
            )
        }
    },

    object : PluginAction {
        override val id: String = "reward_redeem"
        override val title: String = "兑换积分奖励"
        override val description: String = "使用可用积分兑换无愧疚奖励池中的某项奖励。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"reward_id":{"type":"string","description":"可选：奖励项 ID"},"keyword":{"type":"string","description":"可选：奖励名称关键词"},"redemption_id":{"type":"string","description":"可选：重试时复用的稳定兑换 ID"}}}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val rewardRepo = plugin.requireRewardRepository()
            val args = runCatching { JSONObject(argsJson) }.getOrNull()
                ?: return PluginActionResult(ok = false, summary = "参数 JSON 无效")
            val rewardId = args.optString("reward_id", "").trim()
            val keyword = args.optString("keyword", "").trim()
            val redemptionId = args.optString("redemption_id", "").trim().ifBlank { UUID.randomUUID().toString() }
            val items = rewardRepo.data.value.redeemableRewards()
            val target = when {
                rewardId.isNotBlank() -> items.firstOrNull { it.id == rewardId }
                keyword.isNotBlank() -> items.firstOrNull { it.name.contains(keyword, ignoreCase = true) }
                else -> null
            } ?: return PluginActionResult(ok = false, summary = "未找到匹配的奖励项")

            val todayKey = PlannerEngine.todayDayKey()
            return plugin.requireFocusRepository().redeemCatalogReward(target, todayKey, redemptionId = redemptionId).fold(
                onSuccess = { entry ->
                    val newBal = rewardRepo.data.value.availableBalance()
                    PluginActionResult(
                        ok = true,
                        summary = "已兑换「${target.name}」（-${target.cost} 分，剩余 $newBal 积分）",
                        payloadJson = JSONObject()
                            .put("entry_id", entry.id)
                            .put("cost", target.cost)
                            .put("balance", newBal)
                            .put("redemption_id", redemptionId)
                            .toString(),
                    )
                },
                onFailure = { err ->
                    PluginActionResult(ok = false, summary = err.message ?: "兑换失败")
                },
            )
        }
    },

    object : PluginAction {
        override val id: String = "reward_save_rule"
        override val title: String = "新增或更新动态积分规则"
        override val description: String = "创建手动记分或手机使用规则。待办、规划和习惯在各自的记录上设置完成积分。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"name":{"type":"string","description":"规则名称"},"points":{"type":"integer","description":"记分数值（非零）"},"trigger":{"type":"string","enum":["manual_action","phone_usage"],"description":"规则类型"},"daily_limit":{"type":"integer","description":"可选：每日上限次数"},"keyword":{"type":"string","description":"可选：待办/规划标题关键词（逗号分隔）"},"todo_scope":{"type":"string","enum":["any","top_level","subtask","pinned"],"description":"待办范围"},"usage_metric":{"type":"string","enum":["unlocks_under","screen_minutes_under","both_under"],"description":"手机克制指标"},"max_unlocks":{"type":"integer","description":"解锁次数上限"},"max_screen_minutes":{"type":"integer","description":"屏幕时长上限（分钟）"}},"required":["name","points","trigger"]}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val rewardRepo = plugin.requireRewardRepository()
            val args = runCatching { JSONObject(argsJson) }.getOrNull()
                ?: return PluginActionResult(ok = false, summary = "参数 JSON 无效")
            val name = args.optString("name", "").trim()
            val points = args.optInt("points", 0)
            if (name.isBlank() || points == 0) {
                return PluginActionResult(ok = false, summary = "规则名称不能为空且分值须非零")
            }
            val trigger = when (args.optString("trigger", "manual_action").lowercase()) {
                "todo_complete", "habit_checkin", "plan_complete" -> return PluginActionResult(ok = false, summary = "请在待办、规划或习惯上设置完成积分")
                "phone_usage" -> RewardTriggerKind.PHONE_USAGE
                else -> RewardTriggerKind.MANUAL_ACTION
            }
            val todoScope = when (args.optString("todo_scope", "any").lowercase()) {
                "top_level" -> TodoMatchScope.TOP_LEVEL_ONLY
                "subtask" -> TodoMatchScope.SUBTASK_ONLY
                "pinned" -> TodoMatchScope.PINNED_ONLY
                else -> TodoMatchScope.ANY
            }
            val usageMetric = when (args.optString("usage_metric", "unlocks_under").lowercase()) {
                "screen_minutes_under" -> PhoneUsageMetric.SCREEN_MINUTES_UNDER
                "both_under" -> PhoneUsageMetric.BOTH_UNDER
                else -> PhoneUsageMetric.UNLOCKS_UNDER
            }
            val saved = rewardRepo.saveRule(
                RewardRule(
                    id = "",
                    name = name,
                    points = points,
                    triggerKind = trigger,
                    dailyLimit = args.optInt("daily_limit", 0).takeIf { it > 0 },
                    keyword = args.optString("keyword", "").trim(),
                    todoScope = todoScope,
                    planScope = PlanMatchScope.ANY,
                    usageMetric = usageMetric,
                    maxUnlocks = args.optInt("max_unlocks", 25).coerceAtLeast(1),
                    maxScreenMinutes = args.optInt("max_screen_minutes", 120).coerceAtLeast(5),
                ),
            )
            return PluginActionResult(
                ok = true,
                summary = "已保存积分规则「${saved.name}」（+${saved.points} 分）",
                payloadJson = JSONObject()
                    .put("id", saved.id)
                    .put("name", saved.name)
                    .put("points", saved.points)
                    .toString(),
            )
        }
    },

    // ─── Topic Thoughts Actions ──────────────────────────────────────────────

    object : PluginAction {
        override val id: String = "thought_list"
        override val title: String = "查看思考主题列表"
        override val description: String = "列出思考栏中的所有主题、是否置顶以及摘要或完整正文。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"include_content":{"type":"boolean","description":"是否返回完整思考正文，默认 true"}}}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val repo = plugin.requireThoughtRepository()
            val args = runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
            val includeContent = args.optBoolean("include_content", true)
            val list = ThoughtEngine.byActivity(repo.data.value.activeThoughts())
            val arr = JSONArray()
            list.forEach { t ->
                val ideas = t.activeIdeas()
                val obj = JSONObject()
                    .put("id", t.id)
                    .put("title", t.title)
                    .put("pinned", t.pinned)
                    .put("idea_count", ideas.size)
                    .put("preview", ThoughtEngine.previewLine(ideas.firstOrNull()?.content ?: t.content))
                    .put("updated_at", t.updatedAt)
                if (includeContent) {
                    obj.put("content", t.content)
                    obj.put("ideas", JSONArray(ideas.map { idea ->
                        JSONObject().put("id", idea.id).put("content", idea.content)
                            .put("createdAt", idea.createdAt).put("updatedAt", idea.updatedAt)
                    }))
                }
                arr.put(obj)
            }
            return PluginActionResult(
                ok = true,
                summary = "当前共有 ${list.size} 个思考主题",
                payloadJson = JSONObject()
                    .put("total", list.size)
                    .put("thoughts", arr)
                    .toString(),
            )
        }
    },

    object : PluginAction {
        override val id: String = "thought_save"
        override val title: String = "记录或补充主题思考"
        override val description: String = "新建一个思考主题，或按 ID/主题名称向已有思考追加一段内容。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"thought_id":{"type":"string","description":"可选：已有思考 ID"},"title":{"type":"string","description":"思考主题标题"},"content":{"type":"string","description":"思考正文内容"},"append":{"type":"boolean","description":"若命中已有主题，是否以日期分隔线追加到末尾，默认 false"},"pinned":{"type":"boolean","description":"是否置顶，默认保持原值或 false"}},"required":["title"]}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val repo = plugin.requireThoughtRepository()
            val args = runCatching { JSONObject(argsJson) }.getOrNull()
                ?: return PluginActionResult(ok = false, summary = "参数 JSON 无效")
            val thoughtId = args.optString("thought_id", "").trim()
            val title = args.optString("title", "").trim()
            val content = args.optString("content", "")
            val append = args.optBoolean("append", false)
            if (title.isBlank()) {
                return PluginActionResult(ok = false, summary = "思考主题不能为空")
            }

            val active = repo.data.value.activeThoughts()
            val existing = when {
                thoughtId.isNotBlank() -> active.firstOrNull { it.id == thoughtId }
                append -> active.firstOrNull { it.title.equals(title, ignoreCase = true) }
                else -> null
            }

            val saved = if (existing == null) {
                repo.addThought(
                    title = title,
                    content = content,
                    pinned = args.optBoolean("pinned", false),
                )
            } else {
                val nextContent = if (append && content.isNotBlank()) {
                    val (withDivider, _) = ThoughtEngine.insertDateDivider(existing.content)
                    withDivider + content.trimEnd()
                } else {
                    content
                }
                val nextPinned = if (args.has("pinned")) args.optBoolean("pinned") else existing.pinned
                repo.updateThought(
                    thoughtId = existing.id,
                    title = title,
                    content = nextContent,
                    pinned = nextPinned,
                )
            } ?: return PluginActionResult(ok = false, summary = "保存思考失败")

            return PluginActionResult(
                ok = true,
                summary = if (existing == null) "已新建思考「${saved.title}」" else "已更新思考「${saved.title}」",
                payloadJson = JSONObject()
                    .put("id", saved.id)
                    .put("title", saved.title)
                    .put("pinned", saved.pinned)
                    .toString(),
            )
        }
    },

    // ─── Journal / Self-Reflection Actions ───────────────────────────────────

    object : PluginAction {
        override val id: String = "journal_list"
        override val title: String = "查看日记与自我总结"
        override val description: String = "按时间倒序列出最近的日记记录（含日期、状态标签、标题与正文），便于回顾或分析近期状态。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"limit":{"type":"integer","description":"最多返回条数，默认 20"},"include_content":{"type":"boolean","description":"是否返回完整正文，默认 true"}}}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val repo = plugin.requireJournalRepository()
            val args = runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
            val limit = args.optInt("limit", 20).coerceIn(1, 100)
            val includeContent = args.optBoolean("include_content", true)
            val list = JournalEngine.sortEntries(repo.data.value.activeEntries()).take(limit)
            val arr = JSONArray()
            list.forEach { entry ->
                val obj = JSONObject()
                    .put("id", entry.id)
                    .put("date", entry.dateKey)
                    .put("title", entry.title)
                    .put("mood", entry.mood?.label ?: "")
                    .put("preview", JournalEngine.previewText(entry.content))
                if (includeContent) {
                    obj.put("content", entry.content)
                }
                arr.put(obj)
            }
            return PluginActionResult(
                ok = true,
                summary = "共找到 ${list.size} 篇日记记录",
                payloadJson = JSONObject()
                    .put("total", list.size)
                    .put("entries", arr)
                    .toString(),
            )
        }
    },

    object : PluginAction {
        override val id: String = "journal_save"
        override val title: String = "记录日记或自我总结"
        override val description: String = "新建一篇指定日期（默认今天）的日记或自我总结，支持可选状态标签（充实/平静/开心/疲惫/迷茫）与标题。"
        override val paramsSchemaJson: String =
            """{"type":"object","properties":{"entry_id":{"type":"string","description":"可选：要更新的日记 ID"},"date":{"type":"string","description":"可选：日期 YYYY-MM-DD，默认今天"},"title":{"type":"string","description":"可选：一句话标题"},"content":{"type":"string","description":"日记正文内容"},"mood":{"type":"string","description":"可选状态标签：充实 / 平静 / 开心 / 疲惫 / 迷茫"}},"required":["content"]}"""

        override suspend fun execute(argsJson: String): PluginActionResult {
            val repo = plugin.requireJournalRepository()
            val args = runCatching { JSONObject(argsJson) }.getOrNull()
                ?: return PluginActionResult(ok = false, summary = "参数 JSON 无效")
            val entryId = args.optString("entry_id", "").trim()
            val todayKey = PlannerEngine.todayDayKey()
            val dateKey = JournalEngine.normalizeDateKey(args.optString("date", todayKey), todayKey)
            val title = args.optString("title", "").trim()
            val content = args.optString("content", "")
            val mood = JournalEngine.parseMood(args.optString("mood", ""))

            val existing = entryId.takeIf { it.isNotBlank() }?.let { id ->
                repo.data.value.activeEntries().firstOrNull { it.id == id }
            }
            val saved = (if (existing?.topicId != null) {
                repo.saveReflection(existing.topicId, existing.dateKey, content, plugin.requireRewardRepository())
                repo.data.value.activeEntries().firstOrNull { it.id == existing.id }
            } else if (existing == null) {
                repo.addEntry(
                    dateKey = dateKey,
                    title = title,
                    content = content,
                    mood = mood,
                )
            } else {
                repo.updateEntry(
                    entryId = existing.id,
                    dateKey = if (args.has("date")) dateKey else existing.dateKey,
                    title = if (args.has("title")) title else existing.title,
                    content = content,
                    mood = if (args.has("mood")) mood else existing.mood,
                )
            }) ?: return PluginActionResult(ok = false, summary = "保存日记失败")

            return PluginActionResult(
                ok = true,
                summary = if (existing == null) "已记录 ${saved.dateKey} 日记" else "已更新 ${saved.dateKey} 日记",
                payloadJson = JSONObject()
                    .put("id", saved.id)
                    .put("date", saved.dateKey)
                    .put("mood", saved.mood?.label ?: "")
                    .toString(),
            )
        }
    },
)
