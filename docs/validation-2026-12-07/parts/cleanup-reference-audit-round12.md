# Round12：删除 CoverExtractor 不可达的 null 回退

本次清理仅删除 [CoverExtractor.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt>) 私有 `retrieveMetadata` 的 `TrackGroupArray?` 可空返回，以及唯一调用处的 `?: return false`。成功值直接交给原有 track group 遍历；Matroska 分支、异常日志与重抛、`use` 释放和返回 false 的无图语义均未改变。

依据来自 [post73→105生产增量审查](<baseline-diff-audit-round8-post117-increment.md>) 的 C-post117-01，并复核其引用的实际安装依赖证据：Media3 1.10.1 的 `androidx.media3.inspector` 与 `androidx.media3.exoplayer.source` 包为 `NonNullApi`，声明 `javax.annotation.Nonnull`、`TypeQualifierDefault(TYPE_USE)` 与 Kotlin `STRICT`；`MetadataRetriever.retrieveTrackGroups()` 与 `MediaPeriod.getTrackGroups()` 均无 nullable 覆盖；成功路径把 `MediaPeriod` 的组写入 future，失败路径走 `setException`。私有包装器 catch 后重抛，没有 null 回退。原始 javap 与 AAR 元数据在 [依赖证据](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/media3-library-evidence.json>)。

这属于依赖 API 合同内的不可达分支，**不证明违规自定义 MediaPeriod 或库缺陷绝不会返回 null**，因此不能外推为对所有实现的空安全保证。

修改前文件 SHA256 为 `7a0b62e1a6cd6c1a25476cbde85a7bd3b256b094296455e6383267b5d9929d64`（3,323 bytes）；修改后为 `1bdfcbd0dfc943822e5bd8176472d72e699349a43a989efc28ef9c58e5c9e43b`（3,299 bytes）。两者差异仅为上述两处。

相对HEAD的该文件diff共3增5删，还包含更早的`null → throw e`修复，不能整体归为本次清理；本次只移除可空返回类型与唯一elvis回退，保留重抛行为。

#121 以 [1136项输入](<../../../.device-validation/review-fixes-20261207/round8-cover-nullable-cleanup-121-source-inputs.json>) 运行 `:core:scanner:testDebugUnitTest`，[原始命令与窗口](<../../../.device-validation/review-fixes-20261207/logs/round8-cover-nullable-cleanup-121.json>) exit0，[XML汇总](<../../../.device-validation/review-fixes-20261207/logs/round8-cover-nullable-cleanup-121-junit/summary.json>) 为 **139/139、27 suites**，failure/error/skipped 均0，含封面取消三例。事后[输入核验](<../../../.device-validation/review-fixes-20261207/round8-cover-nullable-cleanup-121-source-verification.json>) 1136项 changed/added/removed 全空。

该结果只证明扫描模块宿主回归与清理后编译通过。它不新增设备、完整扫描流程或阻塞 I/O 释放时限证据；#118 已安装APK包含 `use` 修复但不包含本次 null 回退删除，不能把 #119/#120 的设备结果绑定到本次清理。

随后一次 `:core:scanner:testDebugUnitTest :core:data:impl:testDebugUnitTest` 尝试（[原始日志](<../../../.device-validation/review-fixes-20261207/logs/round8-scanner-post125-126.log>)）133个任务全部 `UP-TO-DATE`，**没有执行任何测试**；它不构成第二次通过，也不为 data 模块新增证据。

为取得 data 模块的真实新执行，#127 以 `--rerun-tasks` 强制重跑：97个任务全部实际执行，[原始日志](<../../../.device-validation/review-fixes-20261207/logs/round8-data-module-127.log>)exit0，[XML汇总](<../../../.device-validation/review-fixes-20261207/logs/round8-data-module-127-junit/summary.json>)为 **131/131、27 suites**，全部XML时间戳落在12:16:29.930–12:16:42.817Z的本批窗口内。#128 同样以 `--rerun-tasks` 强制重跑扫描模块：114个任务全部实际执行，[XML汇总](<../../../.device-validation/review-fixes-20261207/logs/round8-scanner-fresh-128-junit/summary.json>)为 **139/139**。两者都是当前工作区（含本次清理及既有全部生产改动）上的宿主新执行结果，仍属宿主组件范围，不代表设备或完整链。

#130 随后执行完整 `voiceUnitTest --continue`：[原始日志](<../../../.device-validation/review-fixes-20261207/logs/round8-full-unittest-130.log>)整体exit1，本次真实执行7个模块57 suite共 fresh373=372PASS/1FAIL，[XML汇总](<../../../.device-validation/review-fixes-20261207/logs/round8-full-unittest-130-junit/summary.json>)唯一失败仍为 CLOUD-02 受控短页探针 `TianyiDriveListingRegressionTest.shortPageCannotSilentlyCompleteAnAdvertisedLargerListing`（expected101/actual1）；其余任务为 UP-TO-DATE 或 NO-SOURCE，不计新执行。厂商分页合同仍未确认，未改oracle，**不能宣称 voiceUnitTest 全绿**。
