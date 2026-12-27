# Toolbox Next · Android

Android 版从「今天」进入待办，在「思考」整理结论或转为行动。规划、习惯、专注、反思、积分与饮食等入口收在「更多」。支持 Google Drive 跨端同步。

在云同步中开启「待办与积分」，需要反思时再选「习惯与反思」。在「更多 → Dot」开启收件箱，等首次同步完成后把[使用指令](plugins/todo/src/main/assets/dot-preferences.txt)交给 Dot。Dot 需能在同一账号编辑已有的 Google 文档。手机在同步时独立接收并返回结果，无需电脑在线。请保持收件箱私有，提交后以回执为准。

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
