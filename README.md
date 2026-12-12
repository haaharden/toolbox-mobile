# Toolbox Next · Android

单 APK 的 Android 效率工具箱，包含 Zai 助手、待办和阅读。饮食记录和餐照在「待办」中管理。

## 安装与同步

Toolbox Next 使用独立包名 `com.self.toolbox`，首版为 0.1.0（`versionCode=1`）。安装后按需重新授予系统权限。原应用的本机文件和授权不会自动转入。需要本机备份时，先按下节操作。

打开「全局设置 → 云同步 → 连接 Google Drive」。在手机和电脑上核对账号标识，分别选择需要同步的分组，再确认合并。两端均支持待办与积分、习惯与反思、饮食与照片、阅读。未开启的组不传输业务数据。电脑上需先启用独立的「饮食」插件。

同一账号下，应用仍可读取已授权的普通私人 `Toolbox` 目录。若看到「数据已同步，云盘明细待更新」，该组业务记录已经提交，可在该组点「重试明细」。Dot 餐照分析和阅读收件需各自开启。

[使用与恢复](docs/drive.md) · [架构与发布准备](docs/architecture.md) · [跨端协议和样本](plugins/todo/contract/drive/sync-contract.md) · [Dot 交接](docs/dot.md)

## 在本机无线安装 0.1.0

Windows 构建机上双击 `tools/install-wireless.cmd`。工具读取 `build/ToolboxNext-0.1.0.apk` 和同名的 `.apk.sha256`，检查签名、包名和版本。需要本机已安装 Android SDK 和 Java。仅做检查可执行 `powershell -NoProfile -File tools/install-wireless.ps1 -VerifyOnly`。

1. 电脑和手机连接同一局域网。在手机「无线调试 → 使用配对码配对设备」查看配对地址，按提示在电脑输入地址和配对码。已经配对可在第一个提示直接回车。
2. 回到无线调试主页面，输入主页面的 IP 和端口。配对端口与连接端口通常不同。核对手机型号后输入 `YES`。如手机显示系统安装提示，请在手机上确认。
3. 安装完成后可关闭无线调试。如果要导入离线备份，请先按下节导入，再打开待办、阅读和云同步。

重新构建时，先核对正式签名，再用 PowerShell 生成本地安装脚本需要的两个文件。

```powershell
Copy-Item -LiteralPath app/build/outputs/apk/release/app-release.apk -Destination build/ToolboxNext-0.1.0.apk
$apk = (Resolve-Path build/ToolboxNext-0.1.0.apk).Path
[IO.File]::WriteAllText("$apk.sha256", (Get-FileHash -LiteralPath $apk -Algorithm SHA256).Hash)
```

首次登录前请在[原 Google Cloud 项目](https://console.cloud.google.com/auth/clients?project=toolbox-reader-517412)核对 Android 客户端。包名为 `com.self.toolbox`，正式签名的 SHA-1 为 `FF:E1:FF:4D:CC:48:15:09:F4:AD:AB:D9:1F:C5:FE:A4:A3:84:A0:C4`。如缺少匹配项，在同一项目新增该组合，保留原客户端。桌面端也须使用此项目。

## 可选的本机迁移

如来源设备仍在使用 2.8.2 且需要离线导出，可先安装由原发布者签名的独立导出补丁 2.8.3（68）。发布者可在本仓库根目录运行 `powershell -File tools/build-offline-export.ps1` 构建 `build/Toolbox-Export-2.8.3.apk`。该补丁仅用于原应用，Toolbox Next 单独安装。

1. 先在来源设备上备齐原图和书籍正文，再打开「全局设置 → 本机迁移 → 导出备份」。保留原应用和原件，直至迁移结果核对完毕。
2. 将 ZIP 文件保存在私人位置。备份含 SHA-256 清单，内容未加密，涵盖待办、习惯、规划、积分、反思、想法、已保存的餐次与分析、餐照、书架、进度及本地正文。账号凭据、设备设置、任务队列、Zai 和备份历史不随文件迁移。
3. 在新安装的 Toolbox Next 上，首次进入待办、阅读或连接云同步之前，打开「全局设置 → 本机迁移 → 导入备份」，选择来自本人设备的文件。校验通过后确认导入。只允许导入到空白安装。
4. 核对待办、餐照和书架，再按需连接 Drive。导入不会自动开启同步。

## 仓库结构

- `app/` 提供导航、全局设置和 APK 更新界面。
- `platform/sdk/` 提供 `ToolboxPlugin`、服务注册表和 `PluginActionBus`。`platform/ui/` 提供共用 Compose 界面。`platform/shell-components/` 承载 Android 系统组件，以及无障碍和 Shizuku 桥接。
- `plugins/{todo,zai,reader}/` 是普通 Gradle Android libraries，由 Debug 和 Release APK 静态链接。`build-logic/` 为它们提供共用构建配置。

宿主通过 `ServiceLoader` 发现模块，启动时只注册启用模块的轻量服务工厂。打开模块、收到匹配的 Intent 或调用模块服务和动作时才按需激活。Zai 的 `assets/pi/host.js` 随 APK 发布。

## 构建与发布

```bash
./gradlew testDebugUnitTest
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

Release 启用 R8 和资源压缩，签名使用本地忽略的 `keystore/keystore.properties` 和现有签名密钥。不得提交 `local.properties` 或任何 `keystore/` 文件。用于验证的临时副本应在验证后移除。

发布者需要在同一个 Google Cloud 项目为 `com.self.toolbox` 和实际签名证书 SHA-1 配置 Android OAuth 客户端，调试签名和发布签名分别核对。用户直接在应用中连接账号。

所有模块一起发布到 `haaharden/toolbox-mobile` 的 GitHub Release。正式版使用 `mobile-vX.Y.Z` 标签，首版为 `mobile-v0.1.0`，每版附一个对应版本的签名 APK。应用检查同系列正式版本，安装前校验包名、签名和版本。用户确认安装后，已授权的 Shizuku 可尝试 `pm install -r`，否则交给 Android 系统安装器。
