# Todo 双端同步契约

## 云文档与模型

| 文件 | `version` | 同步字段 |
| --- | --- | --- |
| `sync-data.json` | 6 | `categories`、`todos`、`habits`、`memos`、`plans`、`stageFocus`、`inboxCollapsed`、`memoLastTidiedAt`、`completions` |
| `thoughts.json` | 1 | `thoughts` |
| `journals.json` | 1 | `entries`、`reflectionTopics`、`dailyCheckins`、`reflectionReminderTime`、`reflectionReminderUpdatedAt` |
| `rewards.json` | 1 | `rules`、`rewards`、`ledger`、`settledUsageDays`、可选 `mealReward`、`fitnessGoal`、`pointsRules`、`settledFitnessWeeks` |

使用 UTF-8 JSON 对象及表中的 camelCase 键。顶层数组缺省为 `[]`，`stageFocus` 缺省为 `{"text":"","updatedAt":0,"guardrails":[]}`，`inboxCollapsed` 缺省为 `false`，`memoLastTidiedAt` 缺省为 `null`，`reflectionReminderTime` 缺省为 `null`（`HH:mm` 或 `null`），`reflectionReminderUpdatedAt` 缺省为 `0`。省略版本时按当前文件版本读取。`sync-data.json` 接受 v1–v6，合并输出 v6。其余文件接受并输出 v1。时间戳均为 Unix 毫秒整数，日期键为 `YYYY-MM-DD`，钟点为 `HH:mm`，时区使用 IANA ID。ID 为区分大小写的字符串，每个数组内唯一。`deletedAt`、可选 ID 和可选时间戳缺省为 `null`。旧云记录缺少 `createdAt` 时取 `0`，其 `updatedAt` 缺省为 `createdAt`。Category 的 `updatedAt` 缺省为 `0`。

| 记录 | 已知字段与缺省值 |
| --- | --- |
| Category | `id`、`name`、`updatedAt`、`deletedAt`、`collapsed=false` |
| Todo | `id`、`text`、可选 `hideable`（布尔，缺省可见）、`createdAt`、`updatedAt`、`deletedAt`、`done=false`、`doneAt`、`categoryId`、`reminder=null`、`strongAlert=false`、`pinned=false`、`parentId`、`planScope=null`、`planTarget=null`、`planId`、`priority="p2"`（`p0/p1/p2/p3`）、`energy=null`（`deep/steady/quick`）、`timeSlot=null`（`morning/afternoon/evening/any`）、`nextStep=""`、`focusOrder=null`（`1/2/3`）、`bucket=null`（`active/radar`）、`rewardPoints=0`（有符号整数，同样适用于子任务） |
| Reminder | `date`、`time`、`timeZone="Asia/Shanghai"`、`repeat`、`nextAt`、`lastFiredAt`。`repeat` 包含 `kind="none"`、`interval=1`、`weekdays=[]`。`kind` 取 `none/daily/weekly/monthly/yearly`，星期编码为周日 `0` 至周六 `6` |
| Habit | `id`、`name`、`frequencyKind="daily"`（`daily/weekdays/weeklyCount`）、`weekdays=[]`、`weeklyTarget=3`、`reminderTime=null`、`color="pine"`、`completedDates=[]`、`checkUpdatedAt={}`、`archived=false`、`planId`、`rewardPoints=0`（有符号整数）、`createdAt`、`updatedAt`、`deletedAt` |
| Memo | `id`、`content`、`archived=false`、`archivedAt`、`createdAt`、`updatedAt`、`deletedAt` |
| Plan | `id`、`title`、可选 `planGroup`（`company/personal`，缺省跟随上级，根默认 company）、`note=""`、`done=false`、`doneAt`、`parentId`、`status="active"`（`idea/active/completed/archived`）、`horizonType="open"`（`open/month/quarter/year/custom`）、`periodKey=null`、`color="pine"`、`pinned=false`、`manualProgress=null`、`milestones=[]`、`stage=null`（`now/next/later`）、`weight=null`（`primary/secondary/maintenance`）、`rewardPoints=0`（有符号整数，同样适用于子规划）、`createdAt`、`updatedAt`、`deletedAt`。里程碑含 `id`、`title`、`done=false` |
| StageFocus | `text=""`、`updatedAt=0`、`guardrails=[]`（字符串数组，保留输入顺序） |
| Thought | `id`、`title`、`content=""`、`pinned=false`、`createdAt`、`updatedAt`、`deletedAt` |
| Journal | `id`、`dateKey`、`title=""`、`content=""`、`mood=null`（`fulfilled/calm/happy/tired/lost`）、`energyLevel=null`（非空整数限制在 `1..5`）、`tomorrowOneThing=""`、`topicId=null`、`createdAt`、`updatedAt`、`deletedAt` |
| ReflectionTopic | `id`、`name`、`prompt=""`、`points=0`（有符号整数）、`order=0`、`archived=false`、`createdAt`、`updatedAt`、`deletedAt` |
| DailyReflectionCheckin | `id`（写入固定为 `daily-checkin:<dateKey>`）、`dateKey`、`breathSeverity=null`（非空整数限制在 `0..4`：`0`=无、`1`=轻微、`2`=中等、`3`=严重、`4`=非常严重）、`aerobicMinutes=null`（非空整数限制在 `0..2147483647`，允许 `0`）、`anaerobicMinutes=null`（非空整数限制在 `0..2147483647`，允许 `0`）、`exerciseItems=""`（去首尾空白的运动项目文本）、`strengthDone=null`（可空布尔：`null`=未填、`false`=未进行、`true`=已进行）、`completedAt=null`（明确提交完成时的 Unix 毫秒时间戳，`null`=未完成）、`createdAt`、`updatedAt`、`deletedAt` |
| RewardRule | `id`、`name`、`points`、`triggerKind`（`manual_action/todo_complete/habit_checkin/plan_complete/phone_usage`）、`enabled=true`、`dailyLimit=null`、`iconKey="bolt"`、`todoScope="any"`（`any/top_level/subtask/pinned`）、`categoryId`、`planId`、`keyword=""`、`habitId`、`planScope="any"`（`any/top_level/subplan`）、`usageMetric="unlocks_under"`（`unlocks_under/screen_minutes_under/both_under`）、`maxUnlocks=25`、`maxScreenMinutes=120`、`tierGroup=true`、`createdAt`、`updatedAt`、`deletedAt` |
| RewardItem | `id`、`name`、`cost`、`note=""`、`iconKey="gift"`、`globalUnlock=false`、`durationMinutes=0`、`enabled=true`、`oneOff=false`、`content=""`、`createdAt`、`updatedAt`、`deletedAt` |
| LedgerEntry | `id`、`kind`（`earn/redeem/adjust`）、`pointsDelta`、`title`、`detail=""`、`ruleId`、`rewardItemId`、`dayKey`、`sourceKey=null`、`createdAt`、`revokedAt=null` |

本机 `tasksFolded` 不同步。收纳只影响展示，隐藏标记待办、个人规划及其关联待办和下级。阶段 `next` 与 `later` 合并展示为未来，原值保留。合并时为缺字段的旧记录补齐另一端同 ID 的 `hideable`、`planGroup`，主动取消标记用 `false`，改回公司用 `company`。

Todo 的 `planScope` 取 `day/backlog/week/month` 或 `null`。DAY 的 `planTarget` 为日期键，BACKLOG 为 `null`，旧 WEEK/MONTH 读入 `YYYY-Www`/`YYYY-MM`。Plan 的 `periodKey` 按 `horizonType` 为 `null`、`YYYY-MM`、`YYYY-Q1` 至 `YYYY-Q4`、`YYYY` 或 `YYYY-MM-DD`。

`stageFocus`、`focusOrder`、`bucket`、优先级、精力、时段及第一步等旧字段继续按原类型往返同步。新版桌面视图不以这些字段分类或展示，不删除旧客户端写入的值。`focusTracker`、`habitRemindedOn`、`reflectionRemindedOn` 为设备本地设置，不属于云文档。`focusTracker` 包含 `dayKey`、`todaySeconds`、`monthKey`、`monthSeconds`、`runningStartedAt`（可空）、`pointsPerMinute`（默认 1，非负整数）与最多 90 个 `settledDays`。

## 合并

所有比较以同一个 `nowMs` 运行。按集合内 `id` 合并，下表中的空时间戳以 `0` 参与 `max`。

| 记录 | `effectiveTs` |
| --- | --- |
| Category | `max(updatedAt, deletedAt)` |
| Todo | `max(createdAt, updatedAt, doneAt, deletedAt)` |
| Memo | `max(createdAt, updatedAt, archivedAt, deletedAt)` |
| Habit 元数据、Plan、Thought、ThoughtIdea、Journal、ReflectionTopic、RewardRule、RewardItem | `max(createdAt, updatedAt, deletedAt)` |
| DailyReflectionCheckin | `max(createdAt, updatedAt, completedAt, deletedAt)` |
| StageFocus | `updatedAt` |
| `journals.reflectionReminderTime` | `reflectionReminderUpdatedAt` |
| LedgerEntry | `createdAt` 用于选内容，`revokedAt` 独立取最大值 |

1. 选 `effectiveTs` 较大的记录（`dailyCheckins` 按 `dateKey` 合并去重，其余集合按 `id` 合并；合并 `dailyCheckins` 前先将非空 `breathSeverity` 限制在 `0..4`、非空 `aerobicMinutes` 与 `anaerobicMinutes` 限制在 `0..2147483647`，`exerciseItems` 规范化为去首尾空白且换行统一为 `\n`）。同时间戳时，`deletedAt != null` 的记录优先。两者同为活记录或同为墓碑时，对活 `Todo` 若除 `reminder.lastFiredAt` 与 `reminder.nextAt` 外其余已知字段完全一致（均含非空 `reminder` 且 `date`/`time`/`timeZone`/`repeat` 相同），优先选 `reminder.lastFiredAt` 较大者（`null` 视为 `-1`），若 `lastFiredAt` 相同再比较 `reminder.nextAt`（一次性提醒 `repeat.kind == "none"` 时 `null` 优先；重复提醒较大值优先）。其余平局选规范 JSON 字典序较大的记录。StageFocus 同样按时间戳及规范 JSON 破平。`journals.reflectionReminderTime` 按 `reflectionReminderUpdatedAt` 执行 LWW 合并：时间戳较大者胜（允许新时间戳的 `null` 清除旧提醒时间）；时间戳相等时非空字符串优先于 `null`，两者均非空时按 UTF-16 码元字典序较大者胜。
2. 构造破平键时先填已知字段的缺省值，包含 `null`，递归按 UTF-16 码元升序排列对象键，保留数组顺序。序列化为紧凑 JSON，未转义的 Unicode 原样输出，标准短转义用于引号、反斜杠、退格、换页、换行、回车和制表符，其余 U+0000–U+001F 用小写 `\u00xx`。整数用十进制。比较序列化结果的 UTF-16 码元序列。未知字段仅透传。比较 Category 时将 `collapsed` 置为 `false`，比较 Habit 元数据时将 `completedDates` 和 `checkUpdatedAt` 置空，比较 LedgerEntry 内容时将 `revokedAt` 置为 `null`。
3. 先裁决，再清理 `deletedAt < nowMs - 30 × 86400000` 的墓碑。保留截点上的墓碑。`memoLastTidiedAt` 取最大非空值。只有一端懂 v6 时，先用 v6 同 ID 记录的 `planId` 补齐旧端 Todo/Habit 的空链接，再参与裁决。两个 v6 客户端按正常裁决传递主动清空 `planId`。
4. `collapsed` 和 `inboxCollapsed` 是本地 UI 状态。为使纯合并结果可交换，兼容字段按 OR 合成，其中分类按 ID。套用到设备时保留本机已有的值，新分类默认展开。折叠操作只写本地状态，上传等价判断忽略这两个字段；写云时沿用原远端的兼容值，缺省为 `false`。
5. 单调写入时钟：所有用户编辑/完成/删除/改期/顺延操作更新记录的 `updatedAt`（及习惯打卡日志 `checkUpdatedAt[day]`、`journals.reflectionReminderUpdatedAt`）时，须取 `max(nowMs, prevEffectiveTs + 1)`，避免跨设备时钟偏差导致本地较新编辑在同步时被旧云端回滚。
6. 提醒触发与用户编辑解耦：设备自动触发到期提醒仅推进 `reminder.lastFiredAt`（记录本次被触发的计划时刻 `nextAt`）与 `reminder.nextAt`，不得递增 `todo.updatedAt`；写回前须确认目标待办未被删除、未完成且 `reminder.nextAt` 仍匹配被触发时刻。启动或恢复前台时须先拉取云端后再检查补发漏响提醒。

| 输出数组 | 排序键（从左至右） |
| --- | --- |
| `categories` | `id` 升序 |
| `todos`、`habits`、`memos`、`plans` | `createdAt` 降序，`id` 升序 |
| `thoughts` | `pinned`、`updatedAt`、`createdAt` 降序，`id` 升序 |
| `thoughts[].ideas` | `createdAt` 降序，`id` 升序 |
| Journal `entries` | `dateKey`、`createdAt`、`updatedAt` 降序，`id` 升序 |
| `reflectionTopics` | `order`、`createdAt`、`id` 升序 |
| `dailyCheckins` | `dateKey` 降序，`id` 升序 |
| `rules`、`rewards` | `createdAt` 升序，`id` 升序 |
| `ledger` | `createdAt` 降序，`id` 升序，保留前 600 条 |
| `settledUsageDays` | 取并集并按日期升序，保留最后 180 天键 |

思考主题的 `content` 保留为整理稿。每个主题的 `ideas`（旧文档缺省为 `[]`）含独立记录 `{id,content,createdAt,updatedAt,deletedAt}`，其中 `updatedAt` 缺省为 `createdAt`。合并主题时先将 `ideas` 置空裁决主题字段；再对该主题两端的全部想法按 ID 独立合并、清理墓碑和排序。增删改想法不推进主题的时间戳。主题删除后，其下所有想法均不可见。问题转入时，以 `<memo.id>:<memo.updatedAt>` 为来源，想法 ID 为 `idea:<来源>`，转为新主题时主题 ID 为 `topic:<来源>`，成功写入后归档原问题。

Dot 新增的想法使用 `dot:<uuid>`，可在末尾追加 `:<编码后的待办 ID>` 关联已有待办。来源只依赖想法 ID，编辑后仍可区分 Dot、问题转入及手记。没有显式关联时，手动转出的今日待办使用 `idea-task:<编码后的主题 ID>:<编码后的想法 ID>`，默认 `hideable=true`。编码与 JavaScript `encodeURIComponent` 一致。双端按同一 ID 去重，已有的待办和删除标记都保留。显式关联的待办尚未同步时，不自动新建替代项。

Thought 整理稿和 Memo 问题文字的 `contentAt` 缺省为 `null`，表示文字时间取 `updatedAt`。置顶、改标题、归档、取消归档等不改正文的操作保留原文字时间；改正文时重置为 `null`。同 ID 两侧均未提供非空 `contentAt` 时仍按原记录规则合并。否则，记录裁决后独立取文字时间更大的 `content`，同时间以正文的规范 JSON 字典序较大者胜；将文字时间写入 `contentAt`，若等于结果的 `updatedAt` 则写 `null`。

字符串排序均按 UTF-16 码元。以上是存储及传输顺序，手机待办、规划、思考及日记各有自己的视图排序，分类和习惯列表中直接消费数组的视图按同步后的顺序展示。数组顺序参与上传等价判断，JSON 对象属性顺序不参与。固定 `nowMs`，对于任意输入 `merge(A,B) == merge(B,A)`。`merge(A,A) == A` 对已规范化输入成立。乱序、旧版本和超出保留窗口的输入在第一次合并时规范化，结果再与自身合并完全相等。两端使用同一契约后，收敛的云文档保持零写入。

## 实际完成记录

v6 的可选扩展 completions 默认为空数组。每项含 id、todoId、text、time、zone、revision、revokedAt。id 由任务 ID、冒号、该次实际完成后的 updatedAt 组成。time 是事件毫秒，zone 为设备时区，revision 是此次写入版本。撤销时保留该行并设置 revokedAt。按 id 去重，优先保留较晚的撤销，再比较 time、zone、text。统计只取 revokedAt 为空的行。重复任务每次实际完成单记，旧版缺少的过程不回填。此数组只属于 todo 分组。旧 golden 文件保持原字节。

## 习惯打卡

`completedDates` 列出当前为完成的日期，`checkUpdatedAt[day]` 是显式打卡或取消时间。有日志且日期不在完成列表中表示显式取消。逐日选较晚的日志，平局选打卡。缺少日志的旧完成日期视为基线，显式日志优先。只有基线的日期取并集，基线不生成新日志。处理完每个日期后仅保留 `checkUpdatedAt >= nowMs - 90 × 86400000`，完成日期继续保留并排序去重。先应用过期取消，再裁剪日志。过期取消的证据仅在保留窗口内传播。编辑元数据保留现有打卡状态，打卡或取消只修改对应日期及其日志。

## 重复待办与改期

- 手动完成一个待办的本次，或勾选其最后一个未完成的活子任务，触发同一推进规则。以 `max(nowMs, lastFiredAt ?? nextAt ?? 0)` 为支点，计算严格晚于支点的下一次重复提醒。下一次存在时，父任务保持 `done=false`、`doneAt=null`，更新 `nextAt`、清空 `lastFiredAt`，保留重复锚点及规则。父任务原为 DAY 或旧版空范围时写为 DAY，并用下一触发时刻所在的设备本地日期作为 `planTarget`。其它范围与目标保持原值。
- 对所有活的直属子任务，重开无独立提醒者，清空其 `doneAt`。它的旧 `(planScope, planTarget)` 与父任务旧值相同时继承父任务的新排期。其余排期保持原值。有独立提醒的子任务保留自己的状态与排期，若它正是触发父任务推进的最后一个子任务，保留刚刚完成的状态。推进与重开同一次事务提交，并用同一时刻更新受影响记录。
- 下一次无法计算时按普通完成规则。普通父任务完成时同时完成未完成的活子项。最后一个子项完成时完成普通父任务，取消一个子项时重开已完成的父任务。由最后一个子项联动完成或推进的父任务与子项分别结算积分，撤销该操作时一并撤销本次产生的流水。显式“永久结束”结束该待办的重复周期，撤销时仅恢复此次实际改动的记录。
- 顺延到今天时设置 DAY 和设备本地今日日期。未完成任务的已触发或到期一次性提醒直接清空。未到期的提醒移到目标本地日时保留钟点与提醒时区，必要时调整提醒时区的日期。若移动后的一次性触发时刻已到，`nextAt=null`。重复提醒保留周期锚点与规则，只移动 `nextAt` 并清空 `lastFiredAt`。提醒已在目标本地日且未到期时保留原提醒。批量与单条改期使用同样的规则。

## 规划与积分

- Plan 使用稳定的 `id` 和可多级嵌套的 `parentId`。`done=true` 或 `status="completed"` 表示完成。手动完成父规划时完成未完成的活直属子规划。完成最后一个子规划时完成父规划。取消一个已完成的子规划时重开已完成的父规划，取消父规划保留各子规划的完成状态。联动更新 `done`、`doneAt`、`status` 和 `updatedAt`。
- 自 0.1.25 起，v6 Plan 可选 `nowPlacement`、`laterPlacement`、`movedAt`、`contentAt`，缺省不输出。主题两栏各自的位置含 `parentId`（空为根）、`sortOrder`（可空的有符号 32 位整数）、`active`（默认真）及 `updatedAt`（毫秒）。缺位置时沿用旧父级和顺序，当前默认激活，未来默认不激活。激活的空主题可见，未激活的仅为同一组同一栏的可见后代补足路径。保留旧父级供属性继承。单项仍用 `stage`、`parentId`、`sortOrder`，`movedAt` 为这三项的共同位置时钟。栏内按手动序升序、空值最后，再按创建时间降序、ID 升序混排主题和单项。遇到并发成环，展示时将环内最小 ID 提为根。
- 移动只更新相应位置时钟与记录的 `updatedAt`，并在 `contentAt` 保留移动前内容时间。若 `updatedAt` 大于全部位置时钟，内容时间取 `updatedAt`，否则取 `contentAt`，缺省回退到 `updatedAt`。合并时用内容时间代替记录更新时间参与原裁决，记录更新时间仍取两端最大值。每个主题位置和单项位置分别取时钟较大的一侧，有值优先于缺失，同钟取规范 JSON 字典序较大者，单项仅比较上述三个位置字段，缺少顺序按 null。旧客户端只改文字时不会覆盖新版的独立位置。移动、撤销及同步均按 ID 区分同名规划。
- `sendPlanToTodayTodo` 接受活的规划或子规划。在日期为今日或更早的活未完成 Todo 中，按去首尾空白后大小写无关的标题匹配并复用。明确的执行日优先于提醒日期，不按旧雷达标签过滤。新建 Todo 使用提醒时区当日 19:00（至少提前 30 分钟），否则选择 `nowMs + 30 分钟` 向上取整到分钟，允许跨午夜。新任务的 DAY 目标为设备本地今日，即使提醒落在次日。去重和写入在同一事务内完成。新建项的 `parentId` 为空，`planId` 为来源规划 ID。复用未归属的待办时填入来源 `planId`，保留既有归属。
- `Todo.planId` 与 `Habit.planId` 表示显式归属，与执行日期、任务父子关系分开。由父任务创建子任务时可继承归属。删除规划后保留引用 ID，便于恢复规划后重新解析。完成归属任务不会直接写入 Plan 完成状态。
- 积分流水先按 `id` 选 `createdAt` 较大者，时间相同按规范内容破平，真实 `revokedAt` 独立取最大非空值。相同 `sourceKey` 的不同 ID 各保留审计记录。有 `sourceKey` 且非空的 `revokedAt != createdAt` 表示真实撤销，新写入的撤销始终 `> createdAt` 并向同源且 `createdAt < revokedAt` 的记录传播（取最大撤销时间），旧数据的 `revokedAt < createdAt` 只保留本条撤销态。撤销生效时刻或之后的新记录允许重新计分。在按统一顺序保留的前 600 条中，仍活跃的同来源记录选最早 `createdAt`、最小 `id` 的一条计分，其余写 `revokedAt = createdAt` 作为去重标记。该标记为派生状态，合并时重算，旧标记不传播。实际撤销在与创建同一毫秒发生时，使用 `createdAt + 1`。同来源重新计分的时间不早于已有撤销时间。空 `sourceKey` 的记录只按 ID 合并。使用裁剪前的证据计算当轮撤销，证据在后续同步中仅随 600 条流水保留窗口传播，已撤销记录计入上限。余额来自未撤销记录的 `pointsDelta` 之和，最低为 0。
- 桌面版的待办、子任务、规划、子规划及习惯只有 `rewardPoints` 非零才记分。正数写入 `earn`，负数写入 `adjust`，`ruleId=null`。来源键为 `todo:<id>:<dayKey>:custom`、`habit:<id>:<dayKey>:custom` 或 `plan:<id>:custom`。取消完成时按对应来源前缀撤销，适用于无规则 ID 的流水。日期使用业务动作发生的设备本地日期，习惯使用实际被打卡的日期。
- 本地无可用积分文档或可恢复备份时，两端使用相同的初始目录，包含 6 条手动规则、4 条手机使用规则和 4 个奖励。初始记录的 ID、创建时间与更新时间在两端相同。启动时保留已有文档中的自定义、停用和删除记录，也保留用户清空的目录。
- 同步合并时将 `todo_complete`、`habit_checkin` 和 `plan_complete` 旧自动规则设为停用。旧来源键仍可读取。手动记分规则为非零有符号整数，默认扣分项为咬手指、二郎腿，各 -5 分。手机使用统计继续使用 `usage:<dayKey>:<ruleId>`。
- 独立专注计时不与待办关联。在设备本地午夜拆分跨日计时，次日把上日的整分钟乘每分钟积分记入 `focus-daily:<dayKey>`，每日最多一次。进入新月份时重置月累计时长。计时状态仅保存在本机，已结算流水继续跨端同步。

## 每日反思

- `reflectionTopics` 与 `entries` 各自按 ID 合并。随记与旧日记的 `topicId=null`，不绑定主题。Dot 整理的记录使用 `id="dot:<uuid>"` 和 `topicId=null`，单独展示，不参与个人反思完成判定，也不作为按日更新日记或明天计划的目标。反思按 `dateKey + topicId` 写入同一活记录，新记录使用稳定 ID `reflection:<topicId>:<dateKey>`，标题采用主题名称。
- `journals.json` 顶层的 `reflectionReminderTime`（`HH:mm` 或 `null`）与 `reflectionReminderUpdatedAt`（默认 `0`）随云文档跨端同步，文档 `version` 保持 `1` 以兼容旧客户端；未设置时不提醒，旧版设备已选时间在云端尚无设置时保留并迁移。21:00 只作手动开启时的建议。当天去重标记 `reflectionRemindedOn` 仅保存在各设备本地设置。
- `journals.json` 顶层的 `dailyCheckins`（默认 `[]`）按 `dateKey` 存储每日统一反思记录（症状、运动与明确完成状态），不全量改写原有 `entries`，文档 `version` 保持 `1`，旧客户端读入忽略并在写回时按未知顶层字段透传。写入时使用稳定 ID `daily-checkin:<dateKey>`。
- `breathSeverity`（`0..4` 或 `null`）、`aerobicMinutes` 与 `anaerobicMinutes`（非负整数或 `null`）、`exerciseItems`（文本）、`strengthDone`（布尔或 `null`）严格区分未填（`null`/缺失）与显式零值（`0`/`false`）。`completedAt` 非空表示用户明确提交完成该日反思，同步后两端均视为已完成并取消当日残余提醒；存在 `completedAt == null` 的活记录时视为未完成草稿；仅当该日无任何活 `dailyCheckins` 记录时，为兼容旧客户端回退至“全部活跃主题均有非空正文（无活跃主题时至少一篇非空个人日记，不含 Dot 和每日思考状态）”判定。
- 本周运动统计按设备本地自然周（周一至周日）聚合该周内活的 `dailyCheckins` 记录（按 `dateKey` 去重）：有氧分钟累加非空 `aerobicMinutes`（150 分钟达标、180 分钟理想）；力量训练按 `strengthDone == true`，或未明确选择力量且 `anaerobicMinutes > 0` 的不同日期计数，每天最多计 1 次（2 次达标、3 次理想）。`dailyCheckins` 随现有 `habits` 分组同步，不扩大授权、不导出额外纯文本明细、不向其他模块或外部通知泄露具体健康内容。
- 非空（去首尾空白后）内容按主题的 `points` 当日记分一次。来源键为 `reflection:<topicId>:<dateKey>:custom`，使用与待办相同的正负类型及去重规则。清空内容按 `reflection:<topicId>:<dateKey>:` 前缀撤销。归档或删除主题不删除历史记录。

## 文件级容错和扩展

- 每个云文件独立拉取、解码、合并并按 SHA 写回。确认文件缺失后才可按空文档创建。按 RFC 8259 解析 UTF-8 JSON，已知字段须匹配 JSON 类型。空字节、空白内容、非法字面量（含未知字段）、不匹配的类型及不支持的版本均为解码失败。保留其远端字节和 SHA，记录带文件名的同步警告，跳过该文件的本地合并与远端写入，继续其他文件。
- 写回时透传原远端文件中未知的顶层字段以及存续对象中的未知字段，包括子对象及按 ID 找回的数组项。已删除或裁剪的数组项随本体移除。`checkUpdatedAt` 是已知的动态日期表，按合并结果整表替换。已知字段（含显式 `null`）按合并结果写入。
- SHA 冲突后重新拉取并重新合并，最多三轮。向本机提交时，用同一 `nowMs` 及原远端快照与最新本地版本重新合并，避免覆盖上传期间产生的修改或丢失裁剪前的取消证据。合并后仍有新变更时继续下一轮。

## Golden Fixtures

合并用例提供 `nowMs` 及 `left`、`right`、`expected` 云文档。`thought-journal-merge.json` 在 `thoughts`、`journals` 下各含一组。比较两个输入方向与 `expected`，再检查 `expected` 与自身合并结果相等。省略字段按上文缺省值补齐。`reward-ledger-cap.json` 的 `ledgerSeries` 为紧凑数据表，按各输入的闭区间升序生成 ID，将数字补零至 `idDigits` 位后接在 `idPrefix` 后，把 `id` 写入 `entry` 并附到该文档的 `ledger`。`ergonomic-fields-merge.json` 在 `todos`、`journals` 下各含一组，验证新增字段的默认值、合并和日记能量值限制。`custom-points-reflections.json` 在 `todos`、`journals` 下验证有符号自定义积分、旧内容缺省、主题与反思合并、主题排序及墓碑清理，并在 `reflectionReminderCases` 下验证 `journals.reflectionReminderTime` 的 LWW 合并（修改、清除、同时间戳非空优先与字典序破平及旧文档缺省兼容）。`daily-reflection-checkins.json` 在 `journals` 与 `cases` 下验证 `journals.dailyCheckins` 的旧文档缺省兼容、`null` 与 `0`/`false` 区分、范围限制（`breathSeverity` `0..4`、`aerobicMinutes` 非负）、按 `dateKey` 去重、`completedAt` 参与 `effectiveTs`、同时间戳墓碑优先、30 天墓碑清理及 `dateKey` 降序输出。积分夹具的 `deliveryOrder` 用 `earlier`、`later`、`undo` 验证不同抵达顺序均得到 `expected` 和 `expectedBalance`。状态机用例提供设备时区、初始文档及两种触发入口，各自从同一初始状态得到同一预期文档。

## 饮食手册和注意事项

独立可选分组 diet 的 v1 增量、合并与兼容规则见 [饮食契约](diet-v1.md) 和 [虚构样本](drive/diet.json)。

## SIBO 症状和设备视图

- Drive 独立可选分组 `symptoms`，私有文档 `{version: 1, records: [...]}`。旧端不识别该组，不需要改写 meals、diet、todo 或 habits。不导出症状明细，不传给分析和消息接口。
- 每次打开新记录分配一个随机 UUID，独立于餐次和分钟。字段顺序为 id、occurredAt、labels、severity、note、createdAt、updatedAt、deletedAt。occurredAt 是发生地本地时间 YYYY-MM-DDTHH:mm，跨时区查看不转换。labels 为非空字符串数组，severity 为空串或轻、中、重，note 可为空串。创建、修改和删除时间使用 Unix 毫秒。存续记录 deletedAt 为 null。
- 按 ID 合并，较大 updatedAt 胜出，相同时删除优先，仍相同时以上述字段顺序紧凑 JSON 的 UTF-16 字典序较大者为准。按 ID 排序。保留删除标记，显式恢复沿用 Drive 版本代次。编辑提交须匹配原 updatedAt，新增提交用 0。
- tasksFolded 为真时只显示工作，否则 lifeOnly 为真时只显示生活，其余显示全部。两个偏好仅属于本机设置，不进入同步投影。个人规划的后代和关联项、可隐藏待办及其后代归生活，未关联习惯归生活。未分组规划和未标记普通待办归工作。

## 饮食自动加分与每周运动结算

- `rewards.json`（保持 `version=1`）新增可选顶层字段 `mealReward`、`fitnessGoal`、`settledFitnessWeeks`；缺省时按关闭自动加分、旧默认双项运动目标（有氧 150 / 理想 180，力量 2 / 理想 3，自动奖励关）与空数组读取。旧端读入忽略未知顶层字段并在写回时透传。
- `mealReward` 含 `enabled`（默认 `false`）、`points`（默认 `5`，解码钳制 `0..1000`）、`updatedAt`。按 `updatedAt` LWW 合并，平局取紧凑规范 JSON UTF-16 字典序较大者。仅本机新建餐次且 `enabled && points > 0` 时写入 `id="meal-log:<mealId>"`、`sourceKey="meal:<mealId>:log"`、`title="记录饮食 · <餐别>"`、`detail=""`；重复保存、补照、编辑、重启和同步不得重复记分，删除餐次按前缀 `"meal:<mealId>:"` 撤销流水，手动撤销后亦不再重发。
- `fitnessGoal` 含 `version`（`>=1`）、`exerciseType`（`both`/`aerobic`/`strength`）、`weeklyAerobicMinutes`、`weeklyStrengthSessions`、`weeklyAerobicIdealMinutes`、`weeklyStrengthIdealSessions`、`weeklyRewardEnabled`、`weeklyRewardPoints`、`rewardStartWeek`（`YYYY-Www` 或 `null`）、`updatedAt`。按 `updatedAt` LWW 合并。仅在 `weeklyRewardEnabled && weeklyRewardPoints > 0 && rewardStartWeek != null` 时对已结束历史周（`rewardStartWeek <= weekKey < currentWeekKey`）自动结算；写入 `id="fitness-week:<weekKey>:v<version>"`、`sourceKey="fitness-week:<weekKey>"`、`dayKey=<weekEnd>` 并记录 `"<weekKey>@v<version>"` 至 `settledFitnessWeeks`。`settledFitnessWeeks` 按周键去重保留最小数值版本，最多 104 周。修改目标不重算已完成或目标已变更后的历史周。
- 跨端共享样本位于 `contract/golden/meal-fitness-points.json`。

Windows item 191 uses the existing `weeklyAerobicMinutes` field as the unified weekly total-minutes target while retaining the legacy fitness fields for older clients. The visible target editor shows only the weekly total and progress, and completed daily check-ins credit newly crossed minute tiers with ledger keys `exercise-day:<dayKey>:tier:<minutes>`; existing weekly settlement records are never recalculated.

### pointsRules v1

`pointsRules` 是 rewards 文档唯一新增顶层对象，属性顺序固定。行为事件继续沿用 ledger 的稳定 `sourceKey`，不增加行为事件顶层数组。固定键为 `reflection:<dayKey>`、`daily-thought:<dayKey>`、`sedentary-rest:<restStartedAt>`、`focus-start-5m:<todoId>:<startedAt>`、`behavior:active-stop-scrolling:<dayKey>`、`behavior:focus-return:<dayKey>`、`tomorrow-plan:<dayKey>`。

在 `pointsRules.updatedAt` 之后追加可选字段 `autoSince`（Unix 毫秒）。缺省或 0 表示关闭自动计分，序列化时省略。开启时记录当前时间，修改规则时保留原值。切换开关与修改规则都递增 `updatedAt`，按原有整组规则合并，关闭状态也可覆盖旧设备传来的开启时间。关闭时保留历史流水、各项分值、手动计分和手动撤销，暂停自动加扣分与自动撤销。每日结算只处理最近一次开启日及之后的数据，每周结算只处理开启所在 ISO 周及之后的数据。

### RewardItem 与共享兑换权益

旧娱乐兑换和全局解除权益仅保留在历史记录中。新版停止提供计时娱乐兑换，加载和同步旧流水时不再启动计时。普通自定义奖励和已有余额继续保留。

`RewardItem` 的 canonical JSON 字段顺序固定为 `id`、`name`、`cost`、`note`、`iconKey`、`globalUnlock`、`durationMinutes`、`enabled`、`oneOff`、`content`、`createdAt`、`updatedAt`、`deletedAt`。字段类型依次为 string、string、integer、string、string、boolean、integer、boolean、boolean、string、Unix 毫秒整数、Unix 毫秒整数和 nullable Unix 毫秒整数。旧奖励缺失的 `globalUnlock`、`durationMinutes`、`oneOff`、`content` 读取为 `false`、`0`、`false`、`""`，不会重算历史流水。

兑换流水的 `sourceKey` 使用 `reward-redeem:<rewardItemId>:<redemptionId>`，其中同一请求重试必须复用 `redemptionId`。一次性自定义奖励使用 `custom-reward:<dayKey>:<base64url(content UTF-8).slice(0,160)>`，同日同内容重放只消费一次。兑换 detail 使用紧凑 UTF-8 JSON 且字段顺序固定为 `content`、`cost`、`globalUnlock`、`durationMinutes`、`startedAt`、`expiresAt`、`redemptionId`、`oneOff`。`startedAt` 和 `expiresAt` 为 Unix 毫秒，全球解除且时长大于 0 时 `expiresAt=startedAt+durationMinutes*60000`，否则为 `0`。`redemptionId` 写完整 sourceKey。旧 detail 保留原文，缺少 entitlement metadata 时按旧记录兼容读取。

每日思考保存为 `journals.entries` 中的 `id="daily-thought:<dayKey>"` 普通日记，`content` 仅取 `yes/no/skip/draft`，只有 `yes` 记 `daily-thought:<dayKey>` 一笔积分。待办 5 分钟启动状态只保存在本机 settings，完成后积分沿用 `focus-start-5m:<todoId>:<startedAt>`，用户确认进入正式专注时再写入共享 focus 记录；周报从 focus、journals、dailyCheckins、focus days 与 ledger 聚合，不持久化 `weeklyReport` 顶层对象。

```json
{"reflection":{"enabled":true,"points":15,"showInReflection":false},"dailyThought":{"enabled":true,"points":20,"showInReflection":true},"sedentaryRecovery":{"enabled":true,"points":5,"dailyLimit":2,"showInReflection":false},"activeStopScrolling":{"enabled":true,"points":5,"dailyLimit":1,"showInReflection":true},"focusReturn":{"enabled":true,"points":5,"dailyLimit":1,"showInReflection":true},"procrastinationStart5m":{"enabled":true,"points":5,"dailyLimit":3,"showInReflection":false},"tomorrowPlan":{"enabled":true,"points":3,"dailyLimit":1,"showInReflection":true}}
```

## 阅读版与原始记录

Windows 0.1.67、Android 0.2.40 起，Plan 与 Thought 可有 readings 数组，无内容时省略。旧数据无需重写。每项含 id（云端用 requestId，本机用 local- 加随机 UUID）、at、summary、detail、next、links、restoreOf（默认 null）。按 id 并集去重，同 id 取较早 at，再取补齐默认值后规范 JSON 字典序较小者；按 at 降序、id 降序展示。原文字段、位置、子项及归档仍按原规则独立合并，readings 不参与原文平局判定。

readingVersion 取 createdAt、updatedAt、contentAt（空为 0）、各版 at 和思考下所有想法的 createdAt、updatedAt、deletedAt 的最大值。新建规划首版与创建同刻，后续修订 at 取当前时间与 readingVersion + 1 中较大者。修改或还原均追加新版，restoreOf 记目标版本或 @original。还原原文时三个文本字段为空。原文和历史保留，不改待办、提醒、完成记录、旧分组标志或旧内容时钟。隐藏视图不处理 Dot 命令。

本版起旧积分规则、自动结算、兑换、计时消费与日常打分只供兼容历史和测试回放。历史账本原样保留同步，无新结算。日常回顾读取既有记录，提醒仅保留用户设置。
