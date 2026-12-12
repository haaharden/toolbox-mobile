# 阅读插件

更多菜单可改名、下载或从本机删除。确认删除会移除本机书目、进度、离线副本与封面索引，未上传的更改会丢失。原文件、其他设备、旧备份和远端文件保留。重新导入可恢复单本，或在「书架同步」里找回当前云端书库的全部书目。旧归档可移回书架。

本模块通过 ServiceLoader 加载，使用 Android 文件选择器、插件沙箱与 Android Keystore。Google Drive 由宿主统一授权，书架同步页可跳转到全局云同步。新安装的 Toolbox Next 与原版分开保存授权和分组选项。支持三分类、Markdown、EPUB、TXT 和私人阅读收件表，正文按需下载。WebView 从本地 HTTPS 拦截器加载离线资源，网页和书籍以安全内容块呈现。

`src/main/assets/reader/reader.js` 和 `reader.css` 来自 desktop 仓的 `plugins/reader/src`。跨端改动一起更新两仓契约，按 desktop 插件 README 的 bundle-android 命令生成资源。Android 构建仅需 Gradle，无需访问在线阅读器或 npm。
