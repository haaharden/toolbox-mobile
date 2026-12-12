# Todo 双端同步契约

## 云文档与模型

| 文件 | `version` | 同步字段 |
| --- | --- | --- |
| `sync-data.json` | 6 | `categories`、`todos`、`habits`、`memos`、`plans`、`stageFocus`、`inboxCollapsed`、`memoLastTidiedAt`、`completions` |
| `thoughts.json` | 1 | `thoughts` |
| `journals.json` | 1 | `entries`、`reflectionTopics`、`reflectionReminderTime`、`reflectionReminderUpdatedAt` |
| `rewards.json` | 1 | `rules`、`rewards`、`ledger`、`settledUsageDays` |

使用 UTF-8 JSON 对象及表中的 camelCase 键。顶层数组缺省为 `[]`，`stageFocus` 缺省为 `{"text":"","updatedAt":0,"guardrails":[]}`，`inboxCollapsed` 缺省为 `false`，`memoLastTidiedAt` 缺省为 `null`，`reflectionReminderTime` 缺省为 `null`（`HH:mm` 或 `null`），`reflectionReminderUpdatedAt` 缺省为 `0`。省略版本时按当前文件版本读取。`sync-data.json` 接受 v1–v6，合并输出 v6。其余文件接受并输出 v1。时间戳均为 Unix 毫秒整数，日期键为 `YYYY-MM-DD`，钟点为 `HH:mm`，时区使用 IANA ID。ID 为区分大小写的字符串，每个数组内唯一。`deletedAt`、可选 ID 和可选时间戳缺省为 `null`。旧云记录缺少 `createdAt` 时取 `0`，其 `updatedAt` 缺省为 `createdAt`。Category 的 `updatedAt` 缺省为 `0`。

| 记录 | 已知字段与缺省值 |
| --- | --- |
| Category | `id`、`name`、`updatedAt`、`deletedAt`、`collapsed=false` |
| Todo | `id`、`text`、`createdAt`、`updatedAt`、`deletedAt`、`done=false`、`doneAt`、`categoryId`、`reminder=null`、`strongAlert=false`、`pinned=false`、`parentId`、`planScope=null`、`planTarget=null`、`planId`、`priority="p2"`（`p0/p1/p2/p3`）、`energy=null`（`deep/steady/quick`）、`timeSlot=null`（`morning/afternoon/evening/any`）、`nextStep=""`、`focusOrder=null`（`1/2/3`）、`bucket=null`（`active/radar`）、`rewardPoints=0`（有符号整数，同样适用于子任务） |
| Reminder | `date`、`time`、`timeZone="Asia/Shanghai"`、`repeat`、`nextAt`、`lastFiredAt`。`repeat` 包含 `kind="none"`、`interval=1`、`weekdays=[]`。`kind` 取 `none/daily/weekly/monthly/yearly`，星期编码为周日 `0` 至周六 `6` |
| Habit | `id`、`name`、`frequencyKind="daily"`（`daily/weekdays/weeklyCount`）、`weekdays=[]`、`weeklyTarget=3`、`reminderTime=null`、`color="pine"`、`completedDates=[]`、`checkUpdatedAt={}`、`archived=false`、`planId`、`rewardPoints=0`（有符号整数）、`createdAt`、`updatedAt`、`deletedAt` |
| Memo | `id`、`content`、`archived=false`、`archivedAt`、`createdAt`、`updatedAt`、`deletedAt` |
| Plan | `id`、`title`、`note=""`、`done=false`、`doneAt`、`parentId`、`status="active"`（`idea/active/completed/archived`）、`horizonType="open"`（`open/month/quarter/year/custom`）、`periodKey=null`、`color="pine"`、`pinned=false`、`manualProgress=null`、`milestones=[]`、`stage=null`（`now/next/later`）、`weight=null`（`primary/secondary/maintenance`）、`rewardPoints=0`（有符号整数，同样适用于子规划）、`createdAt`、`updatedAt`、`deletedAt`。里程碑含 `id`、`title`、`done=false` |
| StageFocus | `text=""`、`updatedAt=0`、`guardrails=[]`（字符串数组，保留输入顺序） |
| Thought | `id`、`title`、`content=""`、`pinned=false`、`createdAt`、`updatedAt`、`deletedAt` |
| Journal | `id`、`dateKey`、`title=""`、`content=""`、`mood=null`（`fulfilled/calm/happy/tired/lost`）、`energyLevel=null`（非空整数限制在 `1..5`）、`tomorrowOneThing=""`、`topicId=null`、`createdAt`、`updatedAt`、`deletedAt` |
| ReflectionTopic | `id`、`name`、`prompt=""`、`points=0`（有符号整数）、`order=0`、`archived=false`、`createdAt`、`updatedAt`、`deletedAt` |
| RewardRule | `id`、`name`、`points`、`triggerKind`（`manual_action/todo_complete/habit_checkin/plan_complete/phone_usage`）、`enabled=true`、`dailyLimit=null`、`iconKey="bolt"`、`todoScope="any"`（`any/top_level/subtask/pinned`）、`categoryId`、`planId`、`keyword=""`、`habitId`、`planScope="any"`（`any/top_level/subplan`）、`usageMetric="unlocks_under"`（`unlocks_under/screen_minutes_under/both_under`）、`maxUnlocks=25`、`maxScreenMinutes=120`、`tierGroup=true`、`createdAt`、`updatedAt`、`deletedAt` |
| RewardItem | `id`、`name`、`cost`、`note=""`、`iconKey="gift"`、`enabled=true`、`createdAt`、`updatedAt`、`deletedAt` |
| LedgerEntry | `id`、`kind`（`earn/redeem/adjust`）、`pointsDelta`、`title`、`detail=""`、`ruleId`、`rewardItemId`、`dayKey`、`sourceKey=null`、`createdAt`、`revokedAt=null` |

Todo 的 `planScope` 取 `day/backlog/week/month` 或 `null`。DAY 的 `planTarget` 为日期键，BACKLOG 为 `null`，旧 WEEK/MONTH 读入 `YYYY-Www`/`YYYY-MM`。Plan 的 `periodKey` 按 `horizonType` 为 `null`、`YYYY-MM`、`YYYY-Q1` 至 `YYYY-Q4`、`YYYY` 或 `YYYY-MM-DD`。

`stageFocus`、`focusOrder`、`bucket`、优先级、精力、时段及第一步等旧字段继续按原类型往返同步。新版桌面视图不以这些字段分类或展示，不删除旧客户端写入的值。`vaultEnabled`、`vaultPath`、`focusTracker`、`habitRemindedOn`、`reflectionRemindedOn` 为设备本地设置，不属于云文档。`focusTracker` 包含 `dayKey`、`todaySeconds`、`monthKey`、`monthSeconds`、`runningStartedAt`（可空）、`pointsPerMinute`（默认 1，非负整数）与最多 90 个 `settledDays`。

## 合并

所有比较以同一个 `nowMs` 运行。按集合内 `id` 合并，下表中的空时间戳以 `0` 参与 `max`。

| 记录 | `effectiveTs` |
| --- | --- |
| Category | `max(updatedAt, deletedAt)` |
| Todo | `max(createdAt, updatedAt, doneAt, deletedAt)` |
| Memo | `max(createdAt, updatedAt, archivedAt, deletedAt)` |
| Habit 元数据、Plan、Thought、Journal、ReflectionTopic、RewardRule、RewardItem | `max(createdAt, updatedAt, deletedAt)` |
| StageFocus | `updatedAt` |
| `journals.reflectionReminderTime` | `reflectionReminderUpdatedAt` |
| LedgerEntry | `createdAt` 用于选内容，`revokedAt` 独立取最大值 |

1. 选 `effectiveTs` 较大的记录。同时间戳时，`deletedAt != null` 的记录优先。两者同为活记录或同为墓碑时，对活 `Todo` 若除 `reminder.lastFiredAt` 与 `reminder.nextAt` 外其余已知字段完全一致（均含非空 `reminder` 且 `date`/`time`/`timeZone`/`repeat` 相同），优先选 `reminder.lastFiredAt` 较大者（`null` 视为 `-1`），若 `lastFiredAt` 相同再比较 `reminder.nextAt`（一次性提醒 `repeat.kind == "none"` 时 `null` 优先；重复提醒较大值优先）。其余平局选规范 JSON 字典序较大的记录。StageFocus 同样按时间戳及规范 JSON 破平。`journals.reflectionReminderTime` 按 `reflectionReminderUpdatedAt` 执行 LWW 合并：时间戳较大者胜（允许新时间戳的 `null` 清除旧提醒时间）；时间戳相等时非空字符串优先于 `null`，两者均非空时按 UTF-16 码元字典序较大者胜。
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
| Journal `entries` | `dateKey`、`createdAt`、`updatedAt` 降序，`id` 升序 |
| `reflectionTopics` | `order`、`createdAt`、`id` 升序 |
| `rules`、`rewards` | `createdAt` 升序，`id` 升序 |
| `ledger` | `createdAt` 降序，`id` 升序，保留前 600 条 |
| `settledUsageDays` | 取并集并按日期升序，保留最后 180 天键 |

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

- Plan 使用 `parentId` 表达最多两层。`done=true` 或 `status="completed"` 表示完成。手动完成父规划时完成未完成的活直属子规划。完成最后一个子规划时完成父规划。取消一个已完成的子规划时重开已完成的父规划，取消父规划保留各子规划的完成状态。联动更新 `done`、`doneAt`、`status` 和 `updatedAt`。
- `sendPlanToTodayTodo` 接受活的规划或子规划。在日期为今日或更早的活未完成 Todo 中，按去首尾空白后大小写无关的标题匹配并复用。明确的执行日优先于提醒日期，不按旧雷达标签过滤。新建 Todo 使用提醒时区当日 19:00（至少提前 30 分钟），否则选择 `nowMs + 30 分钟` 向上取整到分钟，允许跨午夜。新任务的 DAY 目标为设备本地今日，即使提醒落在次日。去重和写入在同一事务内完成。新建项的 `parentId` 为空，`planId` 为来源规划 ID。复用未归属的待办时填入来源 `planId`，保留既有归属。
- `Todo.planId` 与 `Habit.planId` 表示显式归属，与执行日期、任务父子关系分开。由父任务创建子任务时可继承归属。删除规划后保留引用 ID，便于恢复规划后重新解析。完成归属任务不会直接写入 Plan 完成状态。
- 积分流水先按 `id` 选 `createdAt` 较大者，时间相同按规范内容破平，真实 `revokedAt` 独立取最大非空值。相同 `sourceKey` 的不同 ID 各保留审计记录。有 `sourceKey` 且非空的 `revokedAt != createdAt` 表示真实撤销，新写入的撤销始终 `> createdAt` 并向同源且 `createdAt < revokedAt` 的记录传播（取最大撤销时间），旧数据的 `revokedAt < createdAt` 只保留本条撤销态。撤销生效时刻或之后的新记录允许重新计分。在按统一顺序保留的前 600 条中，仍活跃的同来源记录选最早 `createdAt`、最小 `id` 的一条计分，其余写 `revokedAt = createdAt` 作为去重标记。该标记为派生状态，合并时重算，旧标记不传播。实际撤销在与创建同一毫秒发生时，使用 `createdAt + 1`。同来源重新计分的时间不早于已有撤销时间。空 `sourceKey` 的记录只按 ID 合并。使用裁剪前的证据计算当轮撤销，证据在后续同步中仅随 600 条流水保留窗口传播，已撤销记录计入上限。余额来自未撤销记录的 `pointsDelta` 之和，最低为 0。
- 桌面版的待办、子任务、规划、子规划及习惯只有 `rewardPoints` 非零才记分。正数写入 `earn`，负数写入 `adjust`，`ruleId=null`。来源键为 `todo:<id>:<dayKey>:custom`、`habit:<id>:<dayKey>:custom` 或 `plan:<id>:custom`。取消完成时按对应来源前缀撤销，适用于无规则 ID 的流水。日期使用业务动作发生的设备本地日期，习惯使用实际被打卡的日期。
- 本地无可用积分文档或可恢复备份时，两端使用相同的初始目录，包含 6 条手动规则、4 条手机使用规则和 4 个奖励。初始记录的 ID、创建时间与更新时间在两端相同。启动时保留已有文档中的自定义、停用和删除记录，也保留用户清空的目录。
- 同步合并时将 `todo_complete`、`habit_checkin` 和 `plan_complete` 旧自动规则设为停用。旧来源键仍可读取。手动记分规则为非零有符号整数，默认扣分项为咬手指、二郎腿，各 -5 分。手机使用统计继续使用 `usage:<dayKey>:<ruleId>`。
- 独立专注计时不与待办关联。在设备本地午夜拆分跨日计时，次日把上日的整分钟乘每分钟积分记入 `focus-daily:<dayKey>`，每日最多一次。进入新月份时重置月累计时长。计时状态仅保存在本机，已结算流水继续跨端同步。

## 每日反思

- `reflectionTopics` 与 `entries` 各自按 ID 合并。旧日记的 `topicId=null`，不参与每日反思。反思按 `dateKey + topicId` 写入同一活记录，新记录使用稳定 ID `reflection:<topicId>:<dateKey>`，标题采用主题名称。
- `journals.json` 顶层的 `reflectionReminderTime`（`HH:mm` 或 `null`）与 `reflectionReminderUpdatedAt`（默认 `0`）随云文档跨端同步，文档 `version` 保持 `1` 以兼容旧客户端；当日已提醒去重标记 `reflectionRemindedOn` 仅保存在各设备本地设置。
- 非空（去首尾空白后）内容按主题的 `points` 当日记分一次。来源键为 `reflection:<topicId>:<dateKey>:custom`，使用与待办相同的正负类型及去重规则。清空内容按 `reflection:<topicId>:<dateKey>:` 前缀撤销。归档或删除主题不删除历史记录。

## 文件级容错和扩展

- 每个云文件独立拉取、解码、合并并按 SHA 写回。确认文件缺失后才可按空文档创建。按 RFC 8259 解析 UTF-8 JSON，已知字段须匹配 JSON 类型。空字节、空白内容、非法字面量（含未知字段）、不匹配的类型及不支持的版本均为解码失败。保留其远端字节和 SHA，记录带文件名的同步警告，跳过该文件的本地合并与远端写入，继续其他文件。
- 写回时透传原远端文件中未知的顶层字段以及存续对象中的未知字段，包括子对象及按 ID 找回的数组项。已删除或裁剪的数组项随本体移除。`checkUpdatedAt` 是已知的动态日期表，按合并结果整表替换。已知字段（含显式 `null`）按合并结果写入。
- SHA 冲突后重新拉取并重新合并，最多三轮。向本机提交时，用同一 `nowMs` 及原远端快照与最新本地版本重新合并，避免覆盖上传期间产生的修改或丢失裁剪前的取消证据。合并后仍有新变更时继续下一轮。

## Golden Fixtures

合并用例提供 `nowMs` 及 `left`、`right`、`expected` 云文档。`thought-journal-merge.json` 在 `thoughts`、`journals` 下各含一组。比较两个输入方向与 `expected`，再检查 `expected` 与自身合并结果相等。省略字段按上文缺省值补齐。`reward-ledger-cap.json` 的 `ledgerSeries` 为紧凑数据表，按各输入的闭区间升序生成 ID，将数字补零至 `idDigits` 位后接在 `idPrefix` 后，把 `id` 写入 `entry` 并附到该文档的 `ledger`。`ergonomic-fields-merge.json` 在 `todos`、`journals` 下各含一组，验证新增字段的默认值、合并和日记能量值限制。`custom-points-reflections.json` 在 `todos`、`journals` 下验证有符号自定义积分、旧内容缺省、主题与反思合并、主题排序及墓碑清理，并在 `reflectionReminderCases` 下验证 `journals.reflectionReminderTime` 的 LWW 合并（修改、清除、同时间戳非空优先与字典序破平及旧文档缺省兼容）。积分夹具的 `deliveryOrder` 用 `earlier`、`later`、`undo` 验证不同抵达顺序均得到 `expected` 和 `expectedBalance`。状态机用例提供设备时区、初始文档及两种触发入口，各自从同一初始状态得到同一预期文档。
