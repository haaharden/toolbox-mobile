# Toolbox Next · Android

Android 版可从底栏直达待办、规划、思考、专注、回顾和 SIBO。顶部书本打开文章。全局搜索能定位待办、规划、思考、回顾和文章。点顶部「Dot」查看最近整理和收件箱设置。习惯管理仍在待办和设置中，历史积分可从回顾查阅。

云同步按需开启「待办与规划」「习惯与回顾」或「饮食与照片」。自动分析晚餐需另行委托 Dot，开启「饮食与照片」后，原图核实的结果可随同步回填。点顶部「Dot」，开启「在这台手机接收」。首次同步完成后点「复制给 Dot 的指令」，把[使用指令](plugins/todo/src/main/assets/dot-preferences.txt)交给 Dot。Dot 需能在同一账号编辑已有的 Google 文档。手机在同步时独立接收并返回结果，无需电脑在线。请保持收件箱私有，提交后以回执为准。

「防窥简显」开启时会隐藏搜索结果和 Dot 最近整理。回到待办，点眼睛图标即可恢复完整显示。

在「规划」按在做、以后、已结束浏览项目。Dot 整理的目标、进展、下一步排在原文前面。需要行动时点「放到今天」，不会改动已有待办。在「思考」先看结论、理由和还没想定的事，旧问题作为短记保留。两页都可以手动整理、查看历史、恢复旧稿或切回原文。

待办旁的 5 分钟直接计入专注，不自动完成待办。日常娱乐无需计时或兑换。新操作不再加扣分，保存思考也不会自动打卡。建议两端一起升级，旧客户端仍可能执行原规则。

[专注与数字健康](docs/focus.md) · [架构与同步](docs/architecture.md) · [数据合并契约](plugins/todo/contract/sync-contract.md) · [Drive 协议](plugins/todo/contract/drive/sync-contract.md)

## 仓库结构

- `app/`：宿主导航、全局设置、Google Drive 同步调度与 APK 更新中心。
- `platform/sdk/`：`ToolboxPlugin`、服务注册表、`PluginActionBus` 与 `CloudScope`。
- `platform/ui/`：共享 Compose 组件与主题。
- `platform/shell-components/`：Android 系统组件、无障碍与 Shizuku 桥接。
- `plugins/todo/`：静态链接的待办插件。归档模块不参与构建。
- `build-logic/`：共用 Gradle 构建约定插件。

## 构建与验证

```bash
./gradlew testDebugUnitTest
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

Release 启用 R8 与资源压缩，使用本地忽略的 `keystore/keystore.properties` 签名（禁止提交 `local.properties` 和 `keystore/`）。

## 无线安装与发布

- 本机无线安装：在 Windows 构建机双击 `tools/install-wireless.cmd`（校验 `build/` 下的 APK 与 `.sha256` 后通过 `adb` 安装；仅校验可执行 `powershell -NoProfile -File tools/install-wireless.ps1 -VerifyOnly`）。
- Google Cloud：在项目 `toolbox-reader-517412` 中维护 `com.self.toolbox` 与对应签名证书 SHA-1 的 Android OAuth 客户端。
- GitHub Release：发布至 `haaharden/toolbox-mobile`（标签 `mobile-vX.Y.Z`，附单个签名 APK）；应用内更新安装前校验包名、签名和版本号，支持 Shizuku 或系统安装器。
