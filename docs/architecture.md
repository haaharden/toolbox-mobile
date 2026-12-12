# Toolbox Next 架构

## 应用身份

| 项目 | Windows | Android |
| --- | --- | --- |
| 当前版本 | 0.1.1 | 0.1.1，`versionCode=2` |
| 应用标识 | `appId=com.self.toolbox.next`，`productName=ToolboxNext` | `applicationId=com.self.toolbox` |
| 宿主 | Electron 工作区 `@toolbox/next` | Gradle 模块 `:app` |
| 数据位置 | `%APPDATA%\ToolboxNext` | 应用私有目录，同步状态在 `noBackupFilesDir/drive` |
| 发布标签 | `desktop-v0.1.1` | `mobile-v0.1.1` |

在原有 Toolbox Next 上升级，沿用应用标识、数据目录、账号和已启用的同步分组。新设备或全新安装需要重新连接 Google Drive 并选择分组。Android 系统权限、账号选择、设备凭据和插件开关属于本机。软件通过 GitHub Release 更新，业务数据通过 Google Drive 同步。

## 模块边界

- Windows 宿主负责窗口、快捷键、凭据、插件生命周期、IPC、同步调度和更新。待办插件通过 `CloudAdapter` 提供待办与积分、习惯与反思、饮食与照片三组的快照、合并、校验、提交与明细生成。饮食模块位于 `plugins/todo/src/meals`，数据保存在 `%APPDATA%\ToolboxNext\plugins\todo\data\meals`。云端分组标识仍为 `meals`。
- Android 宿主通过 `ServiceLoader` 发现静态链接的插件，按需激活。待办插件通过 `CloudScope` 将相同的三组数据接入宿主调度器，通过 `PluginActionBus` 和平台桥接调用其他模块。
- 宿主按账号和分组管理同步检查点。Windows 的 `Cloud` 与 Android 的 `GoogleCloud` 负责授权及调度，`Replica` 负责合并和本机历史，`Drive` 负责文件定位、访问检查和数据传输。
- 手机端单独开启 Dot 餐照分析后，通过两个私人 Google 表格交接。Dot 的云端任务需另行设置为每小时运行一次。表格中的任务及结果必须通过关联信息、版本和内容检查。同步一顿饭不会自动授权外部服务看图。

## 一次同步的顺序

1. 本机编辑先保存。调度器只处理已启用插件中用户选定的分组。联网后先核对账号，再读取该组云端变化。
2. 首次同步或恢复时，保存本机快照并暂存需要保护的附件。按文件摘要校验原件，合并记录，先传缺少的附件，再追加引用它们的记录。
3. 插件提交前复核本机快照，避免覆盖同步期间的编辑。回读已保存数据后，原子替换该组检查点，写入成功时间及待导出的明细状态。
4. 再从已提交的数据生成可读明细。新增文件和不可变记录使用 Drive v3。已有文本需要更新时，使用 v2 文件资源的强 ETag 和带 `If-Match` 的 v2 `PUT`。缺少有效标识、内容被手动修改或条件不符时，保留原文件并记录待重试项。
5. 导出重试先比对本机快照和已提交的摘要。如果期间出现新修改，先等新同步完成。单个明细失败不撤销业务数据，也不需要重新恢复该组历史。

## 发布前核对

两端使用 Google Cloud 项目 `toolbox-reader-517412` 和 `drive.file` 范围。Windows 项目元数据位于 `apps/host/src/main/google-project.json`。发布构建通过 `tools/provision-google.mjs` 从 `TOOLBOX_INSTALLED_CLIENT_FILE` 或本机 `%LOCALAPPDATA%\ToolboxNext-Dev\GoogleDrive\windows-oauth.dpapi` 读取客户端配置。发布者配置桌面应用客户端，在该项目中为 Android 包名 `com.self.toolbox` 和实际签名证书 SHA-1 配置 Android OAuth 客户端。不同签名的调试包需匹配各自的注册信息。核对 Drive API、同意页面和测试用户范围。Android 的 Dot 交接还需 Sheets API。

使用隔离账号验证三组新增、离线编辑、重启、双向合并及附件读取。另测取消授权、换号、并发修改、缺失 ETag、损坏附件和明细重试。回环测试可验证本地协议与状态处理，正式发布前仍需验证实际登录和云端读写。

[使用与恢复](drive.md) · [Dot 交接](dot.md)
