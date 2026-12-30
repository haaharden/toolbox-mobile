# Toolbox · Android

点左上角 **Toolbox** 在「待办」和「笔记」间切换。待办显示完整清单，完成项目默认折叠。笔记可以新建多级文件夹，搜索、编辑、导入和导出文稿，并查看历史版本和回收站。

## 升级与同步

1. 首次打开会备份并自动迁入本机旧记录。发现异常时先显示预览，核对缺件和原始资料后再确认。也可以稍后在设置里选择「整理旧版记录」。原来做过遮挡的文字会直接显示。
2. 迁入的记录默认只留在本机。需要跨设备使用时，在「整理旧版记录」中管理仅本机记录，再连接同一 Google 账号并按需开启「同步待办」或「同步笔记」。两端可比较核对码。
3. 需要旧云端资料时，连接原账号并主动选择要读取的旧版分组。只读取当前版本和引用的图片，不会创建或改写旧云端文件。若有仅在其他设备上的旧资料，请先保留各设备上的原始数据和附件，分别核对旧记录，再安排同步。迁移清单会标出缺件和异常。不要卸载旧版或清空应用数据来升级。
4. 设置可导出完整工作区备份。备份含正文和附件，请妥善保管。恢复会替换本机工作区并关闭同步。应用无法启动时，可长按图标进入本机恢复中心。

## 待办提醒

编辑待办时选「提醒」接收一次通知，选「强提醒」则按手机闹钟音量循环响铃并振动，最长 1 分钟。锁屏弹窗或通知栏可以停止响铃或推迟 10 分钟；同一时间的强提醒一起操作，不会勾选待办或改动重复日期。通话中或迟到超过 30 分钟只补发通知。

在「设置 → 通用 → 待办提醒」检查通知、闹钟和全屏权限，并确认系统闹钟音量不为零。关闭全屏权限时仍能通过通知栏操作。未授权精确闹钟时可能延迟；勿扰、系统省电策略和强制停止也可能影响送达。

手机端停用了专注限制、旧版插件的业务提醒、餐照采集、积分和 Dot 指令接收。外部 Dot 的任务由对应服务管理。旧版云文件不会自动删除。

## 开发

- `app/src/main/assets/workspace-v2/` 存放与 Windows 同步维护的离线界面、编辑器、合并规则和旧版导入器。
- `app/src/main/kotlin/com/self/toolbox/` 提供 WebView 桥接、本地备份、Google 登录与云文件传输、系统文件选择及应用更新。见[架构与同步](docs/architecture.md)。
- `platform/sdk/` 与 `platform/ui/` 为宿主提供契约和 Compose 组件。旧 `plugins/todo/` 供历史样本和互通测试使用。正式应用与调试应用均未链接旧插件或 `platform/shell-components/`。

## 构建与验证

使用 JDK 17 和 Android SDK 36，配置 `ANDROID_HOME` 或本机的 `local.properties`。

```bash
./gradlew testDebugUnitTest
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease
```

Release 启用 R8 与资源压缩，使用本地忽略的 `keystore/keystore.properties` 签名。禁止提交 `local.properties` 和 `keystore/`。

## 安装与发布

- 在 Windows 上使用 `tools/install-wireless.cmd` 可校验 APK 和摘要后通过 ADB 安装。仅校验可用 `powershell -NoProfile -File tools/install-wireless.ps1 -VerifyOnly`。
- 在 Google Cloud 项目 `toolbox-reader-517412` 中维护 `com.self.toolbox` 与签名证书 SHA-1 对应的 Android OAuth 客户端。
- 发布到 `haaharden/toolbox-mobile`，标签为 `mobile-vX.Y.Z`。应用内更新会校验包名、签名和版本号，并调用系统安装器。
