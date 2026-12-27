# 专注与数字健康 v1

独立可选私人 Drive v2 scope `focus`，不导出明细。沿用绑定、目录、不可变记录、heads 和 epoch。旧组格式与旧端不变。例见 drive/focus.json（完整记录），双方交叉测试 desktop-fixture.json / mobile-fixture.json 使用裸 data。UTF-8 LF，所有时间戳为 Unix 毫秒整数，时长字段 Sec 或 seconds 为整秒，minutes 为分钟。日期 YYYY-MM-DD，统计用采集地 IANA zone，积分两端统一 Asia/Shanghai 午夜切日。比较字符串按 UTF-16。各数组按主键升序，保留历史与终态，默认空。仅接受 version=1。字段均如样例，nullable 写 null。

## 会话与保护（沿用 v1 字段）

- sessions 主键 id（新轮随机 UUID）。kind=focus 或 break，startedAt，minutes 初始 1..720 或 null 不限时。休息由用户主动开启，单独新轮 5 分钟且 restrict=false。限时专注满 60 分钟也不再自动开始休息。restrict 只有用户勾选才为 true。revision 从 1 起，每操作 +1 并换随机 UUID opId，updatedAt 为操作时间。
- minutes 非空时 endsAt 是限时专注或休息的绝对到期（含延长），到期按 endsAt 自动终止并补写 endedAt=endsAt。禁止过期延长，限时专注可延长 5/15/30，最迟 startedAt+12h。此类 endedAt 不得晚于 endsAt。
- minutes=null 时必须是 focus，endsAt 仍为 startedAt + 43200000，仅为本轮手机保护和电脑提醒的硬截止。endedAt=null 时计时持续，用户主动结束才写实际 endedAt，可晚于 endsAt。不延长、不滚动续期。满 12 小时只解除本轮手机限制和电脑提醒，计时保留原 id、revision、opId、updatedAt 与 startedAt，不产生完成事件或补写 endedAt。旧记录已有 endedAt 时仍为终态。每日按北京时间午夜结算已过去的跨日部分，当前未结束轮的当日部分留到主动结束或下一次午夜，不能因手机截止结算为完成。
- 相同 id 优先非空 endedAt，两条结束取更早 endedAt，其余按 (revision,updatedAt,opId) 最大。任何时刻只有全部历史 (startedAt,id) 最大的一轮可能有效，前轮按下一轮起点截断，不回退。实测区间为 [startedAt,min(now,非空 endedAt,下一轮开始,仅限时或休息才计入 endsAt))。合并前先处理本机到期限时终态，禁止复活。离线结束优先本地落盘并解除。
- 本轮手机限制仅在当前计时有效、restrict=true 且 now < endsAt 时有资格执行。远端迟到首次启动限制要求 updatedAt 距今 ≤120 秒，超过只展示未确认，不追锁。截止后同轮旧记录、回执、重放、离线重启均不得重新加锁，用户独立设置的定时保护按其时间段处理。Android 释放后可用相同 sessionId 和 opId 写 released。Windows 过期一律不显示已生效，未收到有效释放回执只说明本轮保护已到期。截止后才收到的不限时计时仍按原 startedAt 展示，绝不重新保护。
- 互验向量 desktop-unlimited.json（裸 data）于北京时间 2026-12-17 23:35 开始，次日 11:35 保护到期，仍在正计时。mobile-unlimited.json 可用同轮在次日 12:35 手动结束产生的裸 data。合并结果总计 780 分钟，按日 25 和 755 分钟，已启用自动积分且 cap=60 时各 +3 和 +60。
- ack=null 或单个 Android 回执 {sessionId,opId,status,at}。status 为 applied（当前实际执行）、permission（缺权限）、disabled（未开启/暂停）、released（解除）。合并取 (at,sessionId,opId,status) 最大。只可信任当前有效限制轮、同 id 和最新 opId、at>=updatedAt 且不在未来、距今 ≤90 秒的 applied。执行状态改变立即刷新，执行中建议 45 秒续报。断联过期必须降级。操作后立即触发 focus 单组同步，在线运行时独立短周期增量拉取（建议 5 秒，失败退避），不承诺后台必达。
- days 主键 day，按 updatedAt 最大，平局取规范 JSON 字典序较大者。由手机在用户允许同步统计时产生。complete 只有全天完整时为真，缺失指标用 null（screenSec、funSec、unlocks、giveUps、longestSec、focusOpens、bedtimeMet、hourlyFunSec 都可 null）。bedtimeMet 仅有有效保护证据时为布尔值。hourlyFunSec 非空时为 24 个非负整秒。apps 默认为 []，仅明确选择分享应用汇总才含 {name,seconds,opens,giveUps}，按 name 排序。禁止事件、包名与屏幕内容。无数据不可视为零，部分日标明缺失。
- settings 按 updatedAt 最大，平局同 days。默认如例，enabled 积分开关，cap 每日上限 0..500。unlockGoal、funGoalMin 非负整数或 null，bedtimeGoal 布尔。自动计分须满足 [pointsRules 开关](sync-contract.md) 约定，默认关闭。先观察完整 7 天，用户设定后才发目标奖。积分接原 todo.rewards 流水，id 与 sourceKey 都固定为 focus-v1:<day>:<slot>，kind=earn，ruleId=null。按当日去重有效 focus 区间累计，每 25 分钟槽 m1,m2,… 各 +3，再 h2 +5、h4 +10，已完结且 complete 的统计日 unlock、fun、bedtime 各 +5。未满足/缺数据不发，按已发余额和上限整槽判断不拆分，已发槽不再发。跨端同槽按原流水合并，保留本机已处理键避免 600 行裁剪后重发。旧 focusTracker 保留既有累计与历史结算，禁止同时对新轮发旧奖励。
- Windows 只在当前有效轮 kind=focus、now < endsAt 且用户已打开 guardEnabled（默认 false）时检查所选目标。guardEnabled 沿用同步字段，目标由本机保存，和控制手机的 restrict 分开。没有有效轮、休息中、明示关闭或过期时停止窗口检查并撤销提示。用户可直接选择本轮不再提醒，延长同一轮不会再次弹出。
- Android 不再使用 guardEnabled。仅主动开启本轮 restrict 或单独启用的保护时段可触发应用保护。休息期间、必要应用及通话支付等场景放行。用户可临时使用当前应用 2 分钟，或按场景结束本轮、暂停时段 30 分钟。
- 日常娱乐无额度、倒计时、解锁拦截或积分续时。旧 peaceCost、entertainmentUnitMinutes、entertainmentPricePoints 仅作解码与透传。保留历史 peace-play 和 globalUnlock 兑换流水，禁止用流水重放恢复计时或再次扣分。
- 旧娱乐会话在启动、同步或恢复时只结算一次。有 entertainmentStartedAt 的记录结算至 min(now, peaceUntil)，没有有效截止时不推算额外使用。沿用旧规则按 Asia/Shanghai 午夜切日、优先消耗当日剩余的 30 分钟免费额度，再扣永久余额。无起始时间时保留已存永久余额与旧算法剩余余额中的较大值。旧暂停余量与同日 entertainmentBonusMs 按原算法折入余额。
- 迁移完成后保留 entertainmentDay、entertainmentUsedMs、entertainmentBankMs，写 peaceUntil=0、peaceEndedAt=max(now,peaceEndedAt)，清除 entertainmentStartedAt、peacePausedRemainingMs、entertainmentBonusMs，并令 settings.updatedAt=max(now,updatedAt+1)。重启、时间推移或重放已迁移记录均不得再扣余额或推进时间戳。
- 5 分钟启动转正式专注的共享会话 ID 统一为 `focus-start-5m:<safeTodoId>:<startedAt>`（`safeTodoId` 将 `[^\w.:-]` 替换为 `_` 并截断至 80 字符）；统计与周报同时兼容历史 `startup-focus:` 前缀，按本地时区计算。周报 `focusMinutes` 基于 `intervals`/`focusDays`（正确计入 `minutes=null` 正向计时并跨午夜切分）。娱乐应用 X / 哔哩匹配使用词边界/完整名称（排除 `Firefox`/`Excel` 等误伤）。
- 观察基准取已完结且数据完整的**最近** 7 个完整日（按日期升序取末尾 7 日）。
- 解码 focus 记录须忽略未知字段以保持向前兼容，编辑 `focus.settings` 时保留未知字段。
- reviews 主键 id=daily:YYYY-MM-DD 或 weekly:YYYY-MM-DD（周日止），字段 {id,inputHash,summary,suggestions,updatedAt}，inputHash 为小写 SHA-256，suggestions 为 1–2 条字符串，按 updatedAt 最大，平局同 days。在非工作档、用户已授权且 Dot 连接 Windows 本机时，可通过本机工具写入。反思仅附加只读展示，不写 journals，不同步 AI 请求开关。
