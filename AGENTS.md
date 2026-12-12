# Toolbox Next · Android 项目约定

- `:app` 生成唯一 APK。`:plugins:todo` 和 `:plugins:zai` 是同仓库的 Android library，Debug 和 Release 都静态链接。通过 `ToolboxPlugin` 和 `ServiceLoader` 注册，不添加运行时插件包或独立更新机制。功能按需激活，跨模块调用使用 `PluginActionBus` 和平台桥接层。
- `applicationId=com.self.toolbox`。升级沿用原应用标识、签名和配置。首次安装需配置系统权限和账号。发布者在两端共用的 Google Cloud 项目 `toolbox-reader-517412` 中注册匹配包名和签名证书 SHA-1 的 Android OAuth 客户端。
- [云同步架构](docs/architecture.md)中，待办插件通过 `CloudScope` 提供待办与积分、习惯与反思、饮食与照片三组，保留 `todo`、`habits`、`meals` 分组标识。仅传输已选择分组的业务数据。保留普通私人 Drive 目录兼容性。先提交业务数据，再导出可读明细，失败的明细单独重试。Dot 餐照分析单独授权，通过两张私人 Google 表格交接，云端任务每小时运行一次。
- 跨端协议和共享样本位于 `plugins/todo/contract/sync-contract.md`、`plugins/todo/contract/golden/` 和 `plugins/todo/contract/drive/`。与 `../desktop/contract/` 的对应文件保持逐字节一致。
- 发布时统一升级根 `build.gradle.kts` 的 `toolboxVersionCode` 和 `toolboxVersionName`。修复、小优化升 patch，新功能升 minor，破坏性变更升 major。当前版本为 0.1.1（2）。发布到 `haaharden/toolbox-mobile` 的 GitHub Release，使用 `mobile-vX.Y.Z` 标签和单个签名 APK。用户确认后由已授权的 Shizuku 尝试安装，或交给 Android 系统安装器。
- 验证执行 `./gradlew testDebugUnitTest :app:assembleDebug :app:assembleRelease`。签名仅在本机使用原签名密钥和 `keystore/keystore.properties`，不得提交 `local.properties` 或 `keystore/` 下的任何文件。验证完后移除工作树中的临时副本。
