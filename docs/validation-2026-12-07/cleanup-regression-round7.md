# 修复回归审查与代码清理（Round 7）

状态：进行中。此记录不宣称94项完成，也不新增任何测试通过。

## 范围与比较基准

以初始工作区归档为基准，保留用户原始修改；不以Git HEAD代替初始内容。生产修改范围见[初始归档相对差异](parts/baseline-diff-audit-round6-final-increment-01-production.diff)，当前字节须由后续增量审计核对。审查既包括修复自身，也包括调用方、生命周期、取消、并发、持久化及错误传播的影响。

## 清理项记录要求

每项须记录：编号、文件及符号、实际逻辑、引用搜索范围与结果、模块依赖、隐式入口检查（清单/资源/DI/反射/序列化/构建变体）、判断依据、具体差异、行为保持条件、测试命令与新运行证据、未覆盖限制。证据不足的候选保留原代码，并注明缺失证据。不以文件长度、重复外观或单次无调用搜索作为删除依据。

清理不得删除历史失败证据、受支持的兼容分支、框架回调或测试故障控制来获取绿色结果。生产变更后原APK证据只适用于原构建；必须重新建立相关源码、构建和测试证据对应关系。

## 已完成清理

### C1：收紧 FileContents.query 的非空返回合同

依据：[引用与隐式入口审查](parts/cleanup-reference-audit-round7.md)。正常分支均返回FileContents，空Cursor抛IOException，零行抛FileNotFoundException；唯一生产调用来自RealCachedDocumentFile.content。未删除方法、字段或框架入口，JVM返回描述符不变。

改动：[FileContents](../../core/documentfile/src/main/kotlin/voice/core/documentfile/FileContents.kt)只将返回类型FileContents?改为FileContents，方法体不动。[SafFailureRegressionTest](../../core/documentfile/src/test/kotlin/voice/core/documentfile/SafFailureRegressionTest.kt)新增空Cursor/零行的错误传播与同实例恢复重试断言，原三例正文保留。

实测：`round7-documentfile-cleanup-36`执行`:core:documentfile:testDebugUnitTest`，新鲜XML共7例全部通过（SAF 5、文件名2）；28项限定输入校验无漂移。见[JUnit摘要](../../.device-validation/review-fixes-20261207/logs/round7-documentfile-cleanup-36-junit/summary.json)与[输入核验](../../.device-validation/review-fixes-20261207/round7-documentfile-cleanup-36-source-verification.json)。仅宿主组件回归，未据此声称设备或完整界面流程通过。

C2单参转发重载及R1/R2/R3候选保留：存在真实调用、ABI变化风险或框架/缓存语义，详见引用审查。

### 修复回归审查当前发现

- R7-PB-01：`round7-samebook-before-34`两例中正常对照通过、竞态失败，预期第3章实际第1章；326限定输入无漂移。[修复前证据](../../.device-validation/review-fixes-20261207/logs/round7-samebook-before-34-junit/summary.json)。修复以独立请求身份判断清理归属，身份在cancel/launch前发布，stop/clear撤销；原用例断言保持。`round7-samebook-fixed-37`针对性5/5通过，随后`round7-playback-full-38`播放全模块30 suites、172/172通过，两批339项限定输入均无漂移。见[针对性结果](../../.device-validation/review-fixes-20261207/logs/round7-samebook-fixed-37-junit/summary.json)、[完整播放模块结果](../../.device-validation/review-fixes-20261207/logs/round7-playback-full-38-junit/summary.json)。未新增设备执行。
- R7-EXT-01：`round7-extension-corrupt-before-35`三例中两个对照通过；坏registry启用恢复migration时live和pending被删除，原registry字节未变；47限定输入无漂移。[修复前证据](../../.device-validation/review-fixes-20261207/logs/round7-extension-corrupt-before-35-junit/summary.json)。生产修复仅让packages注册表读取失败显式抛出CorruptionException，阻止恢复migration将坏输入当空表；通用store保留原默认值行为。#39执行9例8通过1失败：原三例全过，新增一例因直接cause仍为CorruptionException而停在类型断言，其后文件断言未执行。测试改为要求最终cause是SerializationException，保留所有文件/transform断言；#41重新执行9/9全部通过，48限定输入无漂移，见[修后结果](../../.device-validation/review-fixes-20261207/logs/round7-extension-fixed-41-junit/summary.json)。随后#42强制重新执行扩展与引擎两个测试任务，15 suites共97/97通过（扩展40、引擎57），198限定输入无漂移，见[全模块结果](../../.device-validation/review-fixes-20261207/logs/round7-extension-full-42-junit/summary.json)。新APK设备验证尚待完成。此为人工损坏布局，不证明正常DataStore写入自行损坏或设备kill窗口已覆盖。
- R7-WEBDAV-01：#40在测试编译阶段失败，缓存夹具startReadWrite缺第三参数，未执行任何新测试；1075输入无漂移。仅补齐参数、三例业务断言不变后，#43实际执行3例2通过1失败：直接A→C及A→B书架失败后同B重试通过；失败后改C则配置、注册源、当前书和书架成员已到C，Room及仓库缓存仍停B。见[修复前业务证据](../../.device-validation/review-fixes-20261207/logs/round7-webdav-retarget-before-43-junit/summary.json)，1075输入无漂移。使用真实Room、磁盘书架和SimpleCache，并合成一次书架写入IOException；不涉及网络或设备界面。BSH02新增书架失败点暴露此分裂；迁移早于配置发布的一般风险原已存在，不归因为顺序前移。持久化未完成迁移的修复正在实现，尚未回归。保留[#40编译失败](../../.device-validation/review-fixes-20261207/logs/round7-webdav-retarget-before-40.log)。

上述复现均为宿主受控组件测试，不是模拟器界面操作或物理手机结果。

## 验证范围

分别记录宿主测试、MuMu Android组件测试、MuMu完整界面流程；未使用物理手机。已有组件测试不替代完整用户流程验收。完整单测尚有CLOUD-02协议探针失败，保留其原始结果。
