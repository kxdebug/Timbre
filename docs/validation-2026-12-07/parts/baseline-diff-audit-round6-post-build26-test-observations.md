# Build26 后四份测试的只读观察与移交

本次小审计**没有完成当时1088项输入的完整哈希快照**。已读4份测试的有关源码与 [书架夹具诊断差异](<../../../.device-validation/review-fixes-20261207/logs/round6-bookshelf-host-fixture-diagnosis-01/tests.patch>)，完成下面的静态断言核对；尚不能证明全工作区当时“只有4测试变化、生产0”。lead随后通知round7已开始出现新文件和生产修改，故停止追踪动态输入，不能把现在的变化归给较早的4测试窗口。

已完成的build26工件绑定不受此缺口影响：[绑定JSON](<baseline-diff-audit-round6-final-increment-01-artifact-binding.json>)在 **2026-12-07 12:06:13.703，UTC+08:00**实际检查了 [工件清单](<../../../.device-validation/review-fixes-20261207/round6-recovery-integrated-artifacts.json>)、[源码ZIP](<../../../.device-validation/review-fixes-20261207/round6-recovery-integrated-source.zip>)、构建前输入清单及构建后1088项无漂移记录。ZIP全部1088个条目路径、字节数和哈希与 [最终增量审计JSON](<baseline-diff-audit-round6-final-increment-01.json>)一致，app/test实际文件哈希也吻合。这是build26归档版本的绑定，不能外推round7输入。

| 已核验工件 | SHA-256 |
|---|---|
| [1088项源码ZIP](<../../../.device-validation/review-fixes-20261207/round6-recovery-integrated-source.zip>) | `774e1770f1a391fbfb3500c342ffd759e90f4932508783fea042b792d347063e` |
| [验证app](<../../../.device-validation/review-fixes-20261207/round6-recovery-integrated-app.apk>) | `6f2d78f65e36fa1f9fcc2d6adc72e74af73eb7a3753b3b4e64928406d7c5bf5d` |
| [验证test](<../../../.device-validation/review-fixes-20261207/round6-recovery-integrated-androidTest.apk>) | `01ea6933136488da0a3d91af718633a9740618fab479e0b3081098e8cf568e3e` |
| [工件绑定JSON](<baseline-diff-audit-round6-final-increment-01-artifact-binding.json>) | `62077156efe35c28adab2b69247104814f01edc7f1a7bdf1200d1f10cca9308e` |

四份测试的已读观察如下。它们没有完整时点原始字节快照，表中不把当前路径的后续变化当作本次读取版本。

| 测试 | 已读范围与观察 | 断言核对 |
|---|---|---|
| [云盘会话测试](<../../../features/cloudDrive/src/test/kotlin/voice/features/cloudDrive/CloudDriveSessionViewModelTest.kt>) | 当次完整107行。MockK验证lambda用显式`val _`消费返回值。 | accounts验证0次、login验证0/1次仍明确；导航和logout验证仍在。丢弃返回值本身不改变参数或调用次数。没有执行测试。 |
| [自动睡眠测试](<../../../core/sleeptimer/impl/src/test/kotlin/voice/core/sleeptimer/AutoEnableSleepTimerTest.kt>) | 当次完整91行。固定时间以系统时区的本地23点构造，与本地22点至6点窗口对应。 | enabled场景仍要求TimedWithDefault，disabled仍要求0次enable。此夹具调整不代替专门的切时区回归，也不证明后者已通过。 |
| [慢SAF删除测试](<../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/deleteBook/SlowSafDeletionRegressionTest.kt>) | 当次完整274行及诊断差异。类内局部Robolectric shadow将旧query签名桥到真实Bundle query；先增加Bundle查询健康前置，再相对该计数检查适配器查询。 | 实际DocumentFile删除和provider.deleteDocument保留；末尾仍核一次删除、已删除、书停用、注册/成员清理、gate未过期、慢例非Main。shadow没有替换删除或强制线程结果。这是宿主查询设施适配。 |
| [书架模型测试](<../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/overview/BookOverviewViewModelTest.kt>) | 当次读取1–240/876行及诊断差异。初始未知时长期望及等待条件改用UNKNOWN_TIME_LABEL。 | **这是随未知时长合同调整的期望变化，不能称oracle完全未改。** 后续2小时和新cover断言仍保留，等待条件仍要求两个元数据均更新。其余636行未在小跟进中重读。 |

供用户新要求的“修复是否引入新bug、引用/依赖/实际逻辑确认的死代码冗余”独立审查使用：

- [初始943项到build26的完整生产差异](<baseline-diff-audit-round6-final-increment-01-production.diff>)，SHA-256 `5cf425261142a2d08dcfbc7e16e500827fc4380c49aa296fa677d171a75295bf`。
- [snapshot03到build26的增量差异](<baseline-diff-audit-round6-final-increment-01-since-snapshot03.diff>)，SHA-256 `75c68d97ed7df8d5230d40c8ec6b9cd1cb6cb0bd7f546d7fd97b485937fb306d`。
- [结构化部分审计JSON](<baseline-diff-audit-round6-post-build26-test-observations-01.json>)保存已读范围、归档绑定和未建立的结论。

这些生产差异只绑定build26，不含后续round7新增。原完整审计的初始dirty边界（202项中165字节保留、37项修改）、41个策略文件不变和未纳入CI/Fastlane/凭据等限制仍只对应已冻结归档；本小审计不重新把这些计数赋给round7，也不把范围审计外推成没有新bug或死代码的证明。round7应在其生产重新冻结后单独比较。

本次没有运行Gradle/ADB、测试或格式化，没有改生产、测试、矩阵、README或旧报告。构建26来源绑定说明在本文补充，旧最终增量报告保留原时点文字，不因后来收到归档而追溯覆盖。全树“恰4测试/生产0”的核验未完成，此缺口明确移交lead；不会用正在运行的全suite结果补写一份不存在的早期输入快照。
