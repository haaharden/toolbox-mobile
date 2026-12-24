# 双端规则改动入口

`desktop/contract/` 和 `mobile/plugins/todo/contract/` 是逐字节镜像。**先找唯一的手改来源**。Windows、Android 仍分别构建，普通构建不用运行生成器。

| 要改什么 | 手改来源（相对 desktop/） | 不要顺手改变 |
| --- | --- | --- |
| 手机使用积分档位、编辑步长 | [contract/phone-usage-tiers.json](phone-usage-tiers.json) | 已有规则 ID 和创建时间、旧记录解码值 |
| 症状记录的 SQLite 表、索引和查询 | [contract/symptoms-sqlite.json](symptoms-sqlite.json) | 8 个业务字段、删除标记、按 ID 导出、按时间查询的稳定顺序 |
| 运动计分开关、默认值和范围 | [contract/exercise-scoring.json](exercise-scoring.json) | 已保存的自定义值、关闭与零分、旧版缺字段 |
| 每日运动普通补差与无氧奖励的计算 | `tools/exercise-award.mjs` | 两端各自的流水筛选、幂等、写入和旧档位兼容 |
| 默认兑换奖励的名称、说明、价格、图标和解锁时长 | [contract/reward-catalog.json](reward-catalog.json) | 已有 ID、创建时间、分组和顺序，以及用户编辑或删除的条目 |

在两仓的共同父目录中，使用 Node 24：

1. 改上表来源后运行 `node desktop/tools/workspace.mjs sync`。审查并提交变动的镜像、生成代码和来源，不手改 `*.generated.kt` / `*.generated.ts`。其他契约（含本文、[回归样本](golden/cases/)）需明确改两份，脚本不复制整个目录。
2. `node desktop/tools/workspace.mjs check` 只读核对生成内容和全部契约。测试预期应单独审查，不随实现自动改写。
3. 双端交付前运行 `node desktop/tools/workspace.mjs verify`，含 Android JVM 单测与 Debug APK、Windows 类型/测试/构建/离屏检查和本机模拟 Drive 往返，不安装或发版。只有一端时跑该仓检查，说明另一端未验。

**SQLite 对照**：仅手动核验本机恢复点时，试读恢复点内格式受支持的症状记录（最多 5,000 条，大小也受限）。在内存建库，绑定参数写入，校验版本、完整性、逐字段读回、可见列表及排序。探测未完成不会放宽或阻断原文件校验。不修改来源、日常存储、恢复路径或同步协议。Windows 使用随 Electron 提供的 SQLite；Android 正式版用系统 SQLite，JDBC 只用于 JVM 测试。共享 [边界样本](golden/cases/symptoms-sqlite.json) 不含真实数据。

**兑换目录兼容性**：Windows 新建时只用 `initial`，之后按 `additional` 声明顺序补缺，使用补入时的时间。Android 按 `createdAt` 排列两组，以固定时间创建；常规启动只补缺。已有记录（包括删除标记）不按新默认值重写。新增或删除 ID 不是简单改文案，要另审历史数据和同步行为。

业务字段与合并见 [sync-contract.md](sync-contract.md)，传输和授权见 [drive/sync-contract.md](drive/sync-contract.md)。
