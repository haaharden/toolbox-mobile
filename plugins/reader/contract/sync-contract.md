# 阅读书库 v1 记录与 Drive 传输

普通 Drive 目录中按 ToolboxReader-v1- 的应用属性标识不可变文件，使用全局阅读授权。

* `b-<sha256>` 为不可变正文。EPUB、TXT、Markdown 保存输入文件原始字节。网页保存 UTF-8 JSON，含版本、来源最终 URL 和安全内容块（含嵌入的 PNG/JPEG/WebP/GIF），书与图片一起校验。书目 ID 是内容的 SHA-256 小写十六进制。
* `r-<sha256>` 为不可变书架记录，名称校验 UTF-8 JSON 字节。先上传完整正文，确认成功后才发布对应记录。接收方按需下载书，校验哈希再进入本地缓存。相同内容可以安全重试。并发写入采用不同记录，无共享索引覆盖。
* 记录包含 v、id、kind（epub/txt/article/md）、title、source、stamp、device、position。stamp 是动作发生时的毫秒时间，且至少比此设备已观察到的同书 stamp 大一。相同书取 (stamp, device, recordHash) 按数值、ASCII、ASCII 最大者。导入已有书和单纯打开不会产生新进度。实际翻页/滚动和目录跳转才会更新，允许向前或向后移动。
* position 可空，包含 spine（原书路径）、anchor（基于原始文档的 EPUB CFI 或稳定段落名）、paragraph（全书零基块序号）、offset（段内 UTF-16 字符偏移）。恢复先找精确锚点，再按原书章节和序号夹取。字号、行宽、阅读控件和最后打开的书保存在设备。
* 旧资料没有 documentId 时取内容 id，edition 默认为 1，旧 article 分类为文章，其余为书籍。投递使用稳定 documentId、正整数 edition、category（书籍、小说、文章）和可选 tags。按 documentId 只显示最新版本。同版不同正文在投递时拒收，离线设备分别交付后相遇的冲突版本都展示供比较，单独移除一份不连带同版的另一份。更新保留位置并提示复核。Markdown 块锚点由标签、段落 UTF-16 的 FNV-1a 32 位十六进制摘要和同文序号组成。正文中的代码与原文按纯文本显示。
* 首次从远端拉取书目和位置，按需下载正文。本机删除记录 removed、缓存、字号和旧归档仅在该设备生效。再次扫描同一投递不重建本机副本。用户可显式找回云端副本或旧归档。
