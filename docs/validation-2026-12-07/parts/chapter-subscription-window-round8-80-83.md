# 章节首次订阅窗口：真实 Room 红绿证据（#80–83）

首次组装先于章节 SharedFlow 订阅的疑点已由宿主确定性回归确认并修复。结论限定为真实 Room、真实 ChapterRepoImpl 和受控读取调度；不表示设备、MediaScanner 完整链或物理手机已经复现。之前的[静态分析](<baseline-diff-audit-round8-post73-flow-window.md>)保留为当时未确认的历史记录。

[生产实现](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt>)原先在 `onStart` 中逐章组装，再开始订阅章节事件。测试先让第一章读到 1000，在第二章读取前挂起；随后经真实 ChapterRepoImpl.put 将第一章写为 2000，再释放原 collector。#80 两条路径的实际结果均为 `subscriptionsAtWrite=0 → subscriptionsAfter=1`、`observed=[1000]`，而真实 DAO 与直接 getter 均为 2000。写入后没有内容事件，没有 sleep，没有重新订阅。健康初读和订阅后更新都通过，排除了夹具没有保存或章节事件完全不工作的解释。

修复只增加私有 `chapterRefreshes`：在 channelFlow 的结构化子任务中以 `UNDISPATCHED` 先订阅真实章节事件，再发初始刷新信号；conflate 信号后进行组装。因此组装期间的更新可以触发下一次重读。整库和单书路径复用此逻辑，公开 API、Room schema、依赖与 DI 边界不变。整库的 onStart 观察路径是在本轮工作中引入；单书已有同模式，不能将两者都报告为本轮新引入。

| 批次 | 真实执行结果 | 范围及证据 |
| --- | --- | --- |
| #80 `round8-chapter-flow-before-80` | 4 项，2 PASS / 2 FAIL | 整库和单书初次组装丢最后更新；两项健康控制通过。[归档 XML](<../../../.device-validation/review-fixes-20261207/logs/round8-chapter-flow-before-80-junit/core/data/impl/testDebugUnitTest/TEST-voice.core.data.regression.BookRepositorySubscriptionWindowRegressionTest.xml>) |
| #81 `round8-chapter-flow-fixed-81` | 同一 4 项，4/4 PASS | 实际 stdout 两条路径均订阅 `1 → 1`、`observed=[1000,2000]`。[归档 XML](<../../../.device-validation/review-fixes-20261207/logs/round8-chapter-flow-fixed-81-junit/core/data/impl/testDebugUnitTest/TEST-voice.core.data.regression.BookRepositorySubscriptionWindowRegressionTest.xml>) |
| #82 `round8-chapter-flow-module-82` | 完整数据模块 131/131 PASS，27 suites | [新增回归](<../../../core/data/impl/src/test/kotlin/voice/core/data/regression/BookRepositorySubscriptionWindowRegressionTest.kt>)扩至 8 项；另测同 collector 的内容重建窗口、first() 后释放、持续 collector 替换/取消后的订阅数。[模块归档](<../../../.device-validation/review-fixes-20261207/logs/round8-chapter-flow-module-82-junit/summary.json>) |
| #83 `round8-flow-full-unit-83` | 完整 voiceUnitTest --continue exit 1；fresh 210＝209 PASS / 1 FAIL | 40 个 suite 时间戳属于本轮，213 个旧 suite 单独保存而不计新通过；唯一失败是原 CLOUD-02 短页协议探针。不能将这次命令写成完整单测全绿，也不能将 #82 的 131 项计为 #83 新执行。[归档摘要](<../../../.device-validation/review-fixes-20261207/logs/round8-flow-full-unit-83-junit/summary.json>) |

四个批次都先采集 1119 个输入，结束后验证 `changed=[]、added=[]、removed=[]`。#80–82 各个 XML 的时间戳已逐份与对应宿主运行窗口比较；[结构化复核](<../../../.device-validation/review-fixes-20261207/logs/round8-chapter-flow-evidence/review.json>)记录每份 XML 的 SHA-256、时间、实际 stdout 和源码验证。#83 通过[全量采集工具](<../tools/capture_full_suite_round6.py>)按时间戳区分新旧，不能使用旧 XML补齐本轮计数。

[精确修复差异](<../../../.device-validation/review-fixes-20261207/logs/round8-chapter-flow-evidence/production-fix.diff>) SHA-256 为 `abac600333924f71ec46d45c761e651f765d1423e12daa755f198d4d3e9b7cc5`。修前生产 SHA-256 为 `9f992c8a8f8ab7d66f142706c1df01e9ff2a400be77339fd570d259ecfa1454e`，修后为 `86fc7cc165630971a260499e940ee0f74fa5416b94d2e874ed7fbf04d41c0a9b`。

[源码归档](<../../../.device-validation/review-fixes-20261207/logs/round8-chapter-flow-evidence/sources.zip>) SHA-256 为 `a88b6214fff5406a9f11720859c26752e4c9171846feb00f2830c7e0798a1e91`，保存修前/修后生产、原四项/扩展八项测试及实际夹具。原四项测试通过严格反向撤销后续扩展恢复，并要求恢复字节同时等于 #80 和 #81 的事前 SHA；修前生产取自 #76 归档并要求等于 #80 SHA。这个可验证恢复过程已写在[核验脚本](<../../../.device-validation/review-fixes-20261207/logs/round8-chapter-flow-evidence/review_flow_batches_80_82.py>)中，未伪称当时另有完整源码 ZIP。归档只包含明确列出的文件，1119 个输入的完整记录仍各在批次清单中。

订阅数在竞态中有 stdout 证据，当前 oracle 检查最终更新而未直接将写入前后累计订阅数相等写为断言。取消回归覆盖稳定收集状态、first() 和内容替换，未覆盖组装正阻塞时取消或所有异常调度。本修复确保这里的订阅顺序及最终刷新，不提供跨章节原子快照。全局章节 SharedFlow 的容量 64 / DROP_OLDEST 既有边界仍存在；本轮没有用无关章节突发挤出相关事件的运行证据，不能把它另记为已确认缺陷。

#80–83 均为宿主结果，已安装 #76 APK仍绑定原源码；新增设备 APK构建及后续证据另行登记。CLOUD-02 厂商协议、DATA-02 完整扫描/导航链及其余94项缺口保持各自状态。
