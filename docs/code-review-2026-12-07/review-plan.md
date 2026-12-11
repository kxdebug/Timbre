# 代码审查工作记录

- 审查日期：2026-12-07（Asia/Shanghai）。
- 基准提交：e1734d4d8a812eaa28c5c3ae63a3e73e4aebd4dd。
- 对象：当前工作区，包含已修改及未跟踪的生产代码和测试；不复原用户改动。
- 初始源码清单：814 个 Kotlin / Kotlin 脚本 / Java 文件（排除构建产物、设备验证文件和本地助手目录）。
- 方法：按功能并发逐文件读取，追踪调用链，交叉核验候选问题；不把猜测、风格偏好和仅仅缺少测试列为确认缺陷。
- 审查期间不修改生产代码；验证命令由主代理统一运行，避免并发 Gradle 构建。

## 分工

| 任务 | 主审范围 |
| --- | --- |
| playback | core/playback |
| data | core/data（所有子模块） |
| scanner | core/scanner、core/documentfile |
| online | core/online |
| extension | core/extension-engine、core/extension、features/extensions |
| cloud | core/cloudDrive、core/quark、core/baidu、core/tianyi、features/cloudDrive |
| webdav-transport | core/webdav 的传输、凭据、目录、缓存、远端书源（排除备份实现） |
| backup | core/webdav 的备份实现、core/autobackup，并复核各备份贡献者 |
| webdav-ui | features/webdav |
| bookshelf | features/bookOverview、core/search |
| player-ui | features/playbackScreen、features/bookmark、features/sleepTimer、features/widget |
| settings | features/settings、features/onboarding、features/folderPicker、features/cover |
| app-build | app、navigation、构建约定、Gradle 配置和 scripts |
| shared-ui | core/common、core/ui、core/strings、core/featureflag、features/support、features/review |
| services | core/sleeptimer、core/update、core/analytics、core/logging、core/remoteconfig、core/initializer |

每个任务将提交独立报告与逐文件覆盖清单。最终报告由主代理核对文件位置、调用路径和现有测试后汇总，明确静态审查、动态验证和未覆盖部分。
