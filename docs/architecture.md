# Android 工作区架构

## 当前实现

- `ToolboxActivity` 挂载内置的工作区页面，并提供系统文档选择器、返回键、更新中心和恢复中心。运行时只加载随 APK 打包的脚本和样式。`WorkspaceView` 拦截所有资源请求，只返回指定本地域名下的应用资源，阻止跨站、文件和任意内容提供者访问。
- `WorkspaceStorage` 将工作区原子写入 `filesDir/phone-todo-data/workspace-v2/state.json`，沿用已有恢复中心的目录切换和完整性校验。旧版文档保留原位，在内存中还原已提交的成对写入。旧餐照、文章配图只能通过限定路径读取，按已知摘要复核。旧版独立专注记录与用量数据库另行保存在应用私有目录中，不作为新同步数据。
- `WorkspaceCloud` 使用 Google Play services 授权并核对账号，只在当前账号与本机明确启用的分组匹配时传输。`WorkspaceReplica` 在 `Toolbox/_系统/v2` 下使用 `Toolbox-v2-todos-` 和 `Toolbox-v2-notes-` 两组不可变记录。图片按数据 URI 的 UTF-8 字节摘要复用，先写附件，再发布引用。并发分支由两端相同的 `model.js` 合并。
- `LegacyDriveImport` 只在用户主动选择旧版分组时运行。单独的只读查询检查账号、所有权、目录位置与摘要，返回最高恢复代次中没有后继的记录。引用的图片按账号和分组存入应用私有目录，退出账号后清除当前图片索引。`legacyCloud` 不会修改本地工作区或启用同步。
- `LegacyRetirement` 取消旧闹钟、通知和动态快捷方式。旧接收器、前台服务、无障碍服务及 Shizuku 提供者均未打包。旧版插件只用于迁移样本和互通测试。

## 旧版资料

以下内容供核对 v1 资料和回归测试使用。新版应用不会注册这些插件和服务，也不接收旧版 Dot 指令。

### 应用身份

| 项目 | Windows | Android |
| --- | --- | --- |
| 应用标识 | `appId=com.self.toolbox.next` / `ToolboxNext` | `applicationId=com.self.toolbox` |
| 宿主 | Electron 工作区 `@toolbox/next` | Gradle 模块 `:app` |
| 数据位置 | `%APPDATA%\ToolboxNext` | 应用私有目录，同步状态在 `noBackupFilesDir/drive` |
| 发布标签 | `desktop-vX.Y.Z`（`haaharden/toolbox-desktop`） | `mobile-vX.Y.Z`（`haaharden/toolbox-mobile`） |

版本号以各仓库构建配置（`package.json` / `build.gradle.kts`）为准。

### 模块边界

- **Windows 宿主**提供窗口、热键、通知、DPAPI 凭据、插件生命周期、IPC、同步调度与更新。待办插件通过 `CloudAdapter` 提供各分组的快照、合并、校验、提交与可读明细生成。餐照和文章同步到 Windows 后，可由已连接本机的 Dot 按需处理。旧 Webhook 已停用。
- **Android 宿主**通过 `ServiceLoader` 发现静态链接的 `:plugins:todo` 并按需激活。待办插件通过 `CloudScope` 接入 `todo`、`habits`、`meals`、`diet`、`articles`、`symptoms`、`focus` 七个可选分组，跨模块调用通过 `PluginActionBus` 与平台桥接完成。
- **云同步分层**：Windows `Cloud` / Android `GoogleCloud` 负责授权与调度，`Replica` 负责本机快照、历史（每组最多 20 份）与合并，`Drive` 负责私人 `Toolbox` 目录定位、访问校验与传输。

### Dot 与整理历史

顶部「Dot → 在这台手机接收」独立于电脑设置。云端请求在对应分组同步时处理。`todo`（待办与规划）包含待办、规划、思考与旧积分流水，`habits`（习惯与回顾）包含习惯和日记。选择分组不会自动启用 Dot。需要 Dot 处理的设备开启收件箱后，`todo` 还会导出 `待办/规划.txt`。

规划和思考把整理稿作为 `readings` 保存在原条目内。修改或恢复前核对明细中的 `readingVersion`。恢复历史稿或切回原文会追加一条记录，不重写原文，不删除其他版本，也不修改已关联的待办。

### Android 饮食

- 餐次和照片、手册与雷区、症状分别沿用 `meals`、`diet`、`symptoms`，独立选择。手机从 [diet v1](../plugins/todo/contract/diet-v1.md) 接收桌面整理的资料。原文离线只读，参考资料可复制 HTTP(S) 地址。手册全文、事项与历史确认只进私有投影。
- 食材和调味料按有效同类 ID 关联。个人参考量与食谱逐项用量分别编辑。备料勾选只在当前界面生效。记餐草稿预填菜名和用料，排除替换项，确认后才写入。每份草稿持有唯一餐次 ID，重试不重复写入。
- `meals` v1 继续要求有效 JPEG。无照片的食谱记录附上标明「文字记餐、未附餐照」的图卡，文字保留在可编辑备注中，原 `fileStem` 加一次 `card-` 前缀。编辑备注和同步保留该标记，照片分析入口据此跳过文字餐卡。在原卡点击「补拍」或「相册」上传真实照片时沿用原餐次 ID、时间和备注，移除前缀、更新附件、清除旧分析，后续可按普通餐照分析。普通照片沿用原先的 `fileStem`。
- 食材和调味料的个人单餐量由本人填写。新输入的纯数字默认加「克」，保留旧量、范围、单位、耐受和关联。食谱使用独立的文字快照。快删在本机写入五秒撤销队列，跨进程保留。撤销期内同步仍导出原版，过期后按原条目版本生成删除标记。并发新版优先。
- 注意事项从空白开始，已有条目、旧字段与历史确认仍保留。展示顺序使用可选 `noticeOrder`，未排序条目按创建时间和 ID 追加。拍照前集中展示全部有效短句。升级时清理旧的逐条通知，仅保留三餐提醒。已提醒、已出卡、已跳过分别按本机日期和餐别记录。下一餐或跨日使旧入口失效。
- 主餐有文字卡时，补拍沿用原 ID，多个候选需先选择。实拍、本机跳过或远端同步到实拍后撤掉对应提醒。通知正文隐藏清单，解锁交互见[专注与数字健康](focus.md)。

### Android 回顾

设置「每日回顾提醒」后，每日调度只发一条可直接填写的系统提醒。通知的稍后动作绑定当天，仅在当天内延后一次。打开、划走或保存草稿均不触发完成。提交与 `habits` 合并后的完成数据共用撤回逻辑，清除稍后状态并重算共享闹钟。另一端需要开启相应同步且已收到完成状态。整理思考和新增 Dot 随记都不会代替用户打卡。

反思文字按日期、题目分别保存，停笔约 900 毫秒、切走或进入后台时写入。成功静默，失败保留草稿并允许重试。状态与运动的未提交选择留在当前会话，切日、切页和收到远端完成时保留。

### 同步流程

1. 本机编辑先落盘；调度器仅同步已启用插件中用户选中的分组，会话开始前先通过 `about.get` 核对账号身份。
2. 首次合并或历史恢复时先保存本机备份；合并记录后按内容摘要先上传缺失附件，再发布不可变记录。
3. 提交本机前复核快照避免覆盖并发编辑；回读校验后原子更新检查点并记录待导出的可读明细。
4. 可读明细供查看统计：新增文件用 Drive v3，更新已有文本用 Drive v2 强 ETag + `If-Match` 条件 `PUT`。单条明细冲突或失败不撤销已提交的业务数据，稍后单独重试。

### Google Cloud 配置

两端共用 Google Cloud 项目 `toolbox-reader-517412` 与 `drive.file` 权限（无需额外 API）：
- Windows：桌面应用 OAuth 客户端，公开项目标识在 `apps/host/src/main/google-project.json`，构建时由 `tools/provision-google.mjs` 注入本机凭据。
- Android：包名 `com.self.toolbox` 对应正式/调试签名证书 SHA-1 的 Android OAuth 客户端。

详细协议与合并规则见 `contract/sync-contract.md` 与 `contract/drive/sync-contract.md`（Android 位于 `plugins/todo/contract/`）。
