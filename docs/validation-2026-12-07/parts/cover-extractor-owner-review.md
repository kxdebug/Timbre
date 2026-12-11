# CoverExtractor 取消释放：基线缺陷与宿主红绿回归

基线已有的取消释放缺口已用受控宿主测试复现并修复，原94项未单独覆盖此问题。它不是本轮引入的回归；成功和明确失败路径已有Media3自动释放，不能泛称所有提取均泄漏。

[生产提取器](<../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt>) 现在以use包裹retriever的retrieveTrackGroups().await，保留异常传播。[回归测试](<../../../core/scanner/src/test/kotlin/voice/core/scanner/CoverExtractorCancellationRegressionTest.kt>) 使用真实Media3 retriever及worker，受控MediaSource/MediaPeriod异步保持prepare未完成。取消目标要求在放行prepare前释放source和period；成功及明确失败为两个独立控制。

| 批次 | 结果 | 解释 |
| --- | --- | --- |
| #101 | 编译失败，业务0 | factory要求Application，测试传入Context。 |
| #102 | 3项中1通过、2失败 | 取消业务失败，另一个失败为异常包装后的对象身份断言问题。 |
| #103 | 3项中2通过、1失败 | 修正cause链身份断言后，仅取消目标失败，两个控制通过。 |
| #104 | 3/3通过 | use修复后取消目标与两个控制均通过。 |
| #105 | 139/139通过 | 扫描模块27个suite均在本次执行窗口内。 |

[#104归档](<../../../.device-validation/review-fixes-20261207/logs/round8-cover-cancel-fixed-104-junit/summary.json>)及[#105归档](<../../../.device-validation/review-fixes-20261207/logs/round8-scanner-host-105-junit/summary.json>)均无failure/error；两批各1136项输入事后核验无变化。#104 XML记录三例periodReleases=1/sourceReleases=1/workerStopped=true，取消例preparedCallbacks=0；成功为1、明确失败为0。#103取消失败后的finally兜底放行才完成释放，不能把该清理记录当成修前业务通过。

静态基线归属：初始副本SHA256为`ababfb24540dda3923e29811fc6fd0fc691f38fb1991c714d9abfd569d9d376b`，与[初始清单](<../baseline-source.json>)匹配，已有缺少use/close的路径；本次use修复前SHA为`53100fd61a4a203eecb33eea568e3339868a57c13edf229fef1ecd538a863541`。

这些是宿主受控资源所有权证据，不是设备或完整扫描流程证据，不保证阻塞I/O的硬释放时限。SCN12的.mka设备用例提前走Matroska分支，不能用于证明本路径。#98已安装APK尚不包含本次use修复。
