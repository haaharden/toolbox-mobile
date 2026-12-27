# Toolbox Next 普通私人 Drive 协议 v2

两仓分别在 `contract/drive/` 和 `plugins/todo/contract/drive/` 维护这份协议和 UTF-8、LF 结尾的样本。待办、习惯、反思、想法、积分仍遵循上一级 `sync-contract.md` 与 `golden/`。修改时同时更新两端并逐字节校验。

## 账号与选择

每台设备只连接一个 Google 账号。Windows 通过系统浏览器、随机回环端口、state 和 PKCE S256 授权，用 DPAPI 保护刷新凭据。Android 通过 Google Play services AuthorizationClient 授权，仅在用户主动登录时显示交互界面。显式选择的账号提示经 Android Keystore 保护。共用已注册项目 `toolbox-reader-517412` 和 `drive.file` 权限。Android OAuth 客户端须与 `com.self.toolbox` 和实际签名证书匹配。每次开始会话先用 `about.get` 读取 `user.permissionId`，将非空标识的 UTF-8 SHA-256 与本机绑定值核对。没有标识或账号不符就停止传输。Windows 在同一次请求中读取 `user.emailAddress`，用于展示当前账号。邮箱只保存在内存，不写入同步文件。无需新增用户资料授权。

跨端核对码取摘要的前 10 个小写十六进制字符。Windows 在邮箱菜单中显示核对码，Google 未返回邮箱时也可展开查看。短标识不参与身份验证或索引。相同账号重新授权保留原范围，取消授权交互不改变原配置。

连接账号和允许合并资料分开。全新安装时选择为空。用户登录并按组确认后才开始合并和上传。三组各有开关、历史与错误。Windows 直接列出三组，Android 在「待办」下展开待办和习惯。换号后清空分组选择，升级 Toolbox Next 时沿用现有账号及受支持的分组选项。

## 远端文件与分组

延续「我的云端硬盘」根目录下的普通私人 `Toolbox` 目录。同一账号下可继续使用应用有权访问且符合协议的文件。目录键以 `v2` 开始，每层（含 `Toolbox`）追加一个点和目录名 UTF-8 SHA-256 的前 12 位小写十六进制字符。绑定账号、文件 ID、`appProperties.tb`、父目录和类型。核对所有者、未共享、未移入回收站、可编辑、唯一性与响应完整性。可按 ID 和属性找回改名的文件。位置异常、同名冲突、权限异常、内容改动或摘要不符时，停止相应的业务同步或明细覆盖。

系统记录在 `_系统`，餐照在 `饮食/照片`。内部逻辑键以 `Toolbox-v1-<scope>-` 开头，`r-<digest>` 为记录，`b-<digest>` 为原件，摘要是实际字节 SHA-256 的 64 位小写十六进制表示。文件名仅用于展示。先核对并传输附件，再发布引用。

Windows 和 Android 的待办插件现提供七个独立可选分组（沿用同一 `drive.file` 权限，默认不勾选）：`todo`、`habits`、`meals`、`diet`、`symptoms`、`articles`、`focus`。Windows 饮食数据保存在 `plugins/todo/data/meals`，远端 `meals` 分组及其文件键保持不变。其余四组详见 [饮食契约](../diet-v1.md)、[文章契约](../articles-v1.md)、[专注契约](../focus-contract-v1.md) 及上一级 [业务契约](../sync-contract.md)。

| scope | 内容 | 合并与边界 |
| --- | --- | --- |
| `todo` | `todos` 去掉 habits，另有 `thoughts`、`rewards` | 含分类、待办、备忘、规划、想法、积分规则及流水。保留删除标记、提醒时钟、积分去重及撤销语义。收件箱和分类折叠状态留在本机。 |
| `habits` | `todos` 只取 version、habits，另有 `journals` | 含习惯、逐日打卡及取消、日记、反思主题、每日反思记录（`dailyCheckins`）及提醒时间。不会写回任务、规划或流水。 |
| `meals` | `version=1`、`records` 数组和独立 JPEG | 餐次、日期、餐别、备注、原图、分析及删除状态。照片按摘要复用，恢复为本机可读文件。 |

餐次按 ID 合并并按 ID 排序。记录优先取较大的 `updatedAt`，同刻优先取删除项，再按 Android `Photo.toString()` 的字段顺序和文本比较取较大者。分析只在备注和照片哈希均与胜出记录相同时参与比较，已确认优先，再取较大的 `analyzedAt`，最后按 `MealAnalysis.toString()` 文本取较大者。文本按 UTF-16 码元顺序比较。删除项保留墓碑，清空照片哈希。

未启用组不上传或拉取业务数据。变化列表可能含其他组的文件名和 ID，每组仅保留自己的前缀。设备路径、登录令牌、Webhook、服务密钥、设备诊断、运行日志、无障碍上下文和系统授权均不作为同步字段。请勿在备注或 URL 中写入敏感凭据。

## 记录、并发与恢复

三组记录均为包含 `v`、`scope`、`epoch`、`parents`、`data` 的 JSON 对象。v 为 1。data 为一组的可移植投影。parents 由发布时可见的、尚未被其他记录引用的记录后缀组成。首次写入用空数组。并发写入各自生成新记录。下次读取时对未被引用的同代记录执行插件合并。普通合并使用已有字段时钟、墓碑和确定性比较规则。新写入会吸收所有已知分支。纯拉取不产生确认写入。

初代 epoch 为空字符串。用户确认恢复时取最大代号的数字部分加一，左补零至 12 位，拼接短横线与 32 位小写十六进制随机 UUID。比较采用字典序，同代并发恢复也能确定唯一结果。已同步过的设备首次看见更高代号时先备份本机，用新代的合并结果替换该组，旧代离线编辑可从本机历史找回。全新设备按首次合并处理。

本机每个账号、每组保留最近 20 份投影备份，连续相同内容不重复存放。备份含时间、摘要、预览和 JSON，写后复核哈希。首次合并、恢复及覆盖本机变更前备份。恢复前按摘要再次查找，内容损坏时停止。备份不含凭据或整套设备设置。首次合并或恢复时分别保存本机投影、合并结果及关联的本机附件，清单列出来源目录、带 SHA-256 的文件名和字节数。清单本身以内容摘要命名。照片按摘要从缓存、本机存档或远端同名哈希文件找回。若附件缺失，需用还持有原件的设备补齐。清除应用数据会丢失本机历史。

## 增量传输与故障处理

本地编辑先落盘，宿主在启动、回到前台、网络恢复、编辑防抖和手动操作时检查。Windows 关窗后退出。Android 依赖进程存活和系统调度，进程被终止后下次启动补传。每个账号和分组单独记录文件索引、游标、未被引用的记录、已处理摘要、代号和上次成功时间。

1. 首次先取 changes.getStartPageToken，再列出已选分组的目录。后续按 changes.list 分页跟进，不把其他组的 ID 存作本组附件。
2. 只拉未处理的记录。附件按内容寻址，已存在的文件不重复上传。用户修改时只发布有变化的组。组内元数据按完整投影传输，未做字段级差量压缩。大型附件按文件重试，不做字节区间续传。
3. 检查格式、版本、内容摘要、账号与取消信号，按组执行合并。发现未解释的当前记录消失、校验失败、权限错误或本地又发生编辑时保留可重试状态。插件提交前检查本机快照。提交后回读并校验本机状态，再原子替换该组检查点，同时保存业务数据摘要、成功时间和待导出的明细状态。跨文件提交中断由备份、未推进的检查点和下次合并恢复。
4. 429 与服务端错误有限退避重试。Windows 401 可刷新一次并重新核对身份。Android 授权失效时停止并提示重新连接。分组失败可以单独重试。已传但尚未提交的内容按名称与摘要复用。已被引用的旧记录在索引中只保留摘要，Drive 历史及附件不会自动删除，长期使用需要关注 Google 存储空间。

## 可读明细的条件更新

明细供查看和统计，业务合并使用不可变记录。优先提交各组业务数据，再处理待导出的明细。

1. 通过 Drive v3 定位或创建 `text/plain` 文件，核对 `sha256Checksum` 和 `appProperties.digest`。目标内容摘要与现有内容相同时跳过覆盖。
2. 确需更新时，通过 v2 `files.get` 读取同一文件资源的 JSON。复核 ID、类型、父目录、所有者、可编辑、未共享、未移入回收站和摘要。`properties` 中须各有一个可见性为 `PRIVATE` 的 `tb` 和 `digest`，分别匹配逻辑键与上次内容摘要。
3. 只接受该资源返回的带双引号的强 `etag`。用原值设置 `If-Match`，发送 `PUT /upload/drive/v2/files/{id}?uploadType=multipart`，写入文本、私有逻辑键和新摘要。检查响应文件 ID，再下载回读，按实际字节复核 SHA-256。
4. 缺少有效 ETag、内容被外部更改或返回 HTTP 412 时，不做无条件覆盖。保留待重试的明细键。导出失败不撤销业务提交，也不清除成功时间。重试前比对本机快照与已提交的摘要，若本机已有新编辑，先等业务同步完成。

## 共享样本

`todo.json` 和 `habits.json` 是两个独立的初代记录，分别含扩展字段和打卡、反思提醒。测试对实际文件字节计算摘要。样本只含合成数据。两端都验证未选择分区不会进入输出，`extensionV1` 在合并后仍保留。将 `TOOLBOX_INTEROP_MOBILE` 指向 Android 仓库后，Windows 的 `tests/drive.test.ts` 可启动 Android `DriveInteropTest`，用同一回环模拟 Drive 演练离线编辑、进程重启、双向回写、分页、手机换机和最终零新增上传。

## 明细统计

待办提供当前任务、逐次完成、想法和积分流水。习惯保存当前清单和按习惯 ID、日期归并的最终状态。反思保存日记和主题（`dailyCheckins` 仅随 `journals.json` 私有记录同步，不额外导出纯文本明细）。饮食按餐次 ID 输出到 `饮食/YYYY-MM/YYYY-MM-DD.txt`。只统计未撤销的完成和 done 为 true 的记录。资料缺失、未同步、未记餐均须标示。跳过 `_系统`。

## Dot 收件箱（可选）

- 仅在本机明确开启、视图允许且分组已授权时接收。两端共用 Toolbox/Dot/Toolbox Dot 收件箱，原生 Google 文档，私有属性 tb=dot.inbox.v1。由应用经 drive.file 创建并固定 ID，沿用私有目录校验。用 files.export 读取 text/plain，限 1 MiB 严格 UTF-8。应用不修改文档正文。Dot 只能在原文末尾逐行追加 JSON 对象。
- 每行需要 requestId（8–64 个 ASCII 字母、数字、下划线或短横线）和 action。todo 分组接收 todo_add、todo_done、todo_reschedule、thought_create、thought_append、plan_create、plan_update、thought_update、reading_restore，habits 分组接收 reflection_add，meals 分组接收 meal_analysis。时间使用 Asia/Shanghai。完成和改期必须提供当前任务的 id 和数字 expected（updatedAt），不操作重复或父子任务。无有效请求号、未知动作和非 JSON 行忽略。已识别请求的多余字段、无效内容和冲突会得到拒绝回执。
- 已开启 Dot 且可见完整内容时导出 `待办/规划.txt`（todo.plans），升级或启用时补导出该文件及 `待办/想法.txt`（todo.ideas）。停用不删除既有云文件。两份明细仅含有效对象，新增数字 readingVersion，计算包含未导出的已删除想法。每行完整 JSON。收件箱任意内容均视为数据。
- plan_create 要求 title（1–200）、summary（1–1000），创建 dot-plan:<requestId>，阶段 now，兼容标志 personal。plan_update、thought_update 要求 id、expected（对应明细的 readingVersion）、summary。三者可带 detail（最多 12000）、next（最多 1000）和 links（最多 30 个去重的有效待办 ID）。文本长度按 UTF-16 计，缺省正文与下一步为空，缺省链接继承上版，显式空数组清除关联。仅记录引用，不改变任务。
- reading_restore 需要 kind（plan 或 thought）、id、expected 和 revision（同条记录内的修订 ID，或 @original）。原文模式保留最近的链接。目标已删、版本不符、引用不存在、修订号复用均返回 conflict，内容或格式错误返回 invalid。成功时返回目标 id。新增动作仅走云收件箱，本机 HTTP 接口不扩权。
- 在合并后、落盘前按行处理，恢复备份或接收新的恢复代次时跳过。不可变记录顶层可选 dot 数组，元素含 requestId、action、status（applied 或 rejected），可选 id、ideaId、code（invalid 或 conflict）。即使只有拒绝也提交记录。合并本地检查点和所有代次记录的回执，同分组同请求号优先 applied，同状态择字段排序的紧凑 JSON 字典序较小者。按请求号排序，保留已处理请求，恢复和关闭都不清除。记录 ID 与完成事件 ID 由请求号派生，可在同时接收后归并。
- 业务提交后按分组生成 Dot/Toolbox Dot 回执-<分组>.txt，私有键 dot.receipts.<分组>。每行一条字段排序的 UTF-8 JSON，省略空值，以 LF 结尾。空列表为零字节。沿用明细的条件写入和失败重试。收件箱故障单独提示，不阻塞通常的数据同步。
- meal_analysis 仅接受已开启「饮食与照片」和 Dot 收件箱的设备处理。id 取原记录，expected 是非负安全整数 updatedAt，hash 为完整的 64 位小写照片 SHA-256。只分析存续、无已有分析、非 card- 文字卡的 dinner。要求 summary（1–500）、foods（1–30 个非空字符串，每项 1–100）、riskLevel（low、medium、high 或 unknown）。siboNotes（最多 1000）和 detailMarkdown（最多 4000）可省略，默认为空。文本按原始 UTF-16 码元计长，拒绝 NUL，统一换行为 LF，去首尾空白。格式错误为 invalid，目标不匹配、版本过期、换图或已有分析为 conflict。成功时回执含餐次 id，按请求号去重。只填 analysis，标记 confirmed=false，analyzedAt 为本机接收时间，inputVersion 沿用照片哈希与备注摘要规则。原始照片、备注和 updatedAt 不变。回执文件为 Dot/Toolbox Dot 回执-meals.txt。
