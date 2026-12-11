# Round8 mutation post58：初始ZIP与build26增量审查

本次未确认新的业务缺陷。已完成初始ZIP绑定、build26增量捕获与21个生产文件增量逐段审查；仍有恢复失败导致扫描不可用、旧身份删除等未闭环风险，不能把捕获、静态审查或既有模块通过外推为94项全审/设备闭环。本次只创建独立报告与新证据，未修改生产、测试、既有台账，未运行Gradle/ADB，未使用HEAD内容。

## 捕获时点及证据

正式报告绑定 **2026-12-07 07:13:46.695982–07:13:47.998104 UTC（北京时间15:13:46–15:13:47）** 的post58捕获；策略复核时间07:14:27.509055 UTC。lead已告知#58结束、data测试一行修正与新app阶段测试落位，#59随后运行；本报告不将这些消息当作测试通过证据，也不声称覆盖#58或#59整个执行期间的输入稳定性。

先前已生成带pre58名字的中间证据，保留不覆盖；label只是名字，不证明58冻结状态。本次post58与该中间捕获的差别仅为 [durable数据测试](../../../core/data/impl/src/test/kotlin/voice/core/data/repo/RemoteUrlMigrationDurableRegressionTest.kt) 修改和 [app阶段恢复测试](../../../app/src/test/kotlin/voice/app/WebDavDurableStageRecoveryRegressionTest.kt) 新增；21个生产增量字节相同，因此先前已读的build26增量仍绑定本次生产输入。

证据索引：

- [初始ZIP比较JSON](baseline-diff-audit-round8-mutation-post58.json)与[相对初始完整非测试差异](baseline-diff-audit-round8-mutation-post58-production.diff)。
- [策略复核](baseline-diff-audit-round8-mutation-post58-checks.json)。
- [build26逐文件增量及哈希](baseline-diff-audit-round8-mutation-post58-since-build26.json)与[build26非测试增量diff](baseline-diff-audit-round8-mutation-post58-since-build26.diff)。后者统一换行展示，逐文件原始字节SHA另保留。
- [schema与依赖补充核验](baseline-diff-audit-round8-mutation-post58-schema-review.json)。
- [build26历史工件绑定](baseline-diff-audit-round6-final-increment-01-artifact-binding.json)。本次直接读取并重算其源码ZIP，1088个条目路径、大小与哈希全部核对；未重算APK，也不把新源码归属旧APK。

本次先全文读取 [主捕获工具](../tools/baseline_diff_audit_round6.py)、[策略工具](../tools/baseline_diff_audit_checks_round6.py)及[历史增量重建工具](../tools/baseline_diff_delta_round6.py)。前两者以新label执行；第三者依赖旧非测试diff重建，不能覆盖旧测试修改的原字节，因此未用它生成本轮增量，改为直接读取build26实际源码ZIP并逐项核验，不通过HEAD补全。

初始ZIP仍为943项，SHA-256 `1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5`，全部条目大小/hash匹配初始manifest。build26源码ZIP SHA-256 `774e1770f1a391fbfb3500c342ffd759e90f4932508783fea042b792d347063e`。本次主JSON SHA-256 `95732afcc12322e4c4f9f2bf1189a0f2a031110bcda09c73cda7e10762ed2a8f`，初始非测试diff SHA-256 `46f4224d32db1b59f125e7973b2f9c11d765c1ca398b7c2310c971b97796e1d6`。

## 范围与保留检查

| 比较范围 | 结果 |
|---|---|
| 当前selected | 1109项；初始943项中806字节相同、137修改；新增166、删除0 |
| 相对初始变化 | 共303：生产127（112修改/15新增）、测试167（19修改/148新增）、构建3、资源4、脚本1、新schema 1 |
| 相对build26 | 共51：生产21、测试29、新schema 1；无构建/资源/脚本增量 |
| 捕获稳定性 | 主工具末尾重读selected输入，inputsChangedDuringCapture=[]；策略再次核对记录输入，inputsDifferFromRecordedAudit=[]。这是限定路径时点检查，非全树/持续冻结认证 |
| 初始dirty | 202项中163字节相同、39发生修改；不能将39项说成原字节保持，也不能由Git状态判断逐行作者 |
| 版本/签名/构建策略 | 已纳入初始清单的41个策略文件字节相同；app身份/版本/flavor、签名/buildTypes、打包/buildFeatures、Play/release任务4段一致 |
| 模块边界 | 相对初始新增项目边仅既有本轮app androidTest→extension-engine；新feature→feature/core→feature声明0、新core main feature import 0、未解析accessor 0。仅静态Gradle声明解析，未运行依赖解析 |
| 范围外 | 39个CI/发布/wrapper等路径仅有当前hash及状态元数据；初始ZIP无对应内容，不能证明它们初始字节不变。忽略凭据未披露 |

41项策略通过只表示旧文件保留，不包含新增schema。Room从61升62：本次结构比较确认chapters2/content2/bookmark2/bookSearchFts/recentBookSearch五个旧entity完整对象与build26的61 schema一致（包含FTS触发器）；仅新增remote_url_migration_intents，ownerId主键、opId唯一索引。此结构比较不代替实际迁移/重开测试，app版本号未改与数据库版本升级并不矛盾。

## 21个生产增量的实读结论

已完整阅读中间[build26增量diff](baseline-diff-audit-round8-mutation-pre58-since-build26.diff)1785行，包含21个生产文件与完整新增schema；post58核验生产字节未再改变。不是对127个相对初始生产变化全部重新逐行审查。重点文件另读取当前上下文：ChapterRepoImpl全文110行、BookContentRepoImpl全文177行、ExtensionStore全文113行、WebDavBrowseViewModel全文269行；Library及迁移实现读取范围见[恢复阶段审查](webdav-durable-stage-coverage-audit.md)。

| 增量组 | 文件范围与判断 |
|---|---|
| 请求归属 | VoicePlayer新增request身份、stop/clear撤销、null/catch只清自己。修复既有同书交错，不改变安装队列分支；本轮未发现新的确定性分支错误 |
| 扩展读取 | ExtensionStore仅packages启用failOnReadError，通用create默认保持false；坏registry在恢复前拒绝，合法缺失仍走DataStore默认值。未新增破坏正常空registry的代码路径 |
| 存在行写入 | ChapterRepo API、两个DAO、BookContentRepoImpl、ChapterRepoImpl、DurationInconsistenciesUpdater共6文件：进度UPDATE不再INSERT旧book；时长CAS不覆盖新版duration/其他字段；chapter写入/cache发布统一mutex与NC。未发现可证实的新增锁反转；不将NC持有时间本身称bug |
| durable迁移 | RemoteUrlMigration API/Intent、实现、AppDb、entity、intent DAO、Migration61共7文件：Room改写与intent同事务，resume不再次改写Room，ack要求全部身份吻合；迁移增量只新增表/索引和版本62 |
| 身份变更共享锁 | RemoteLibraryMutationGate、MediaScanTrigger、WebDavLibrary、WebDavBrowseViewModel共4文件：扫描含cover与子任务在gate内，grouped import统一gate→shelf顺序。失败扫描不再更新最近成功时间，coroutineScope等待/取消子任务后才释放锁 |
| 小型清理 | FileContents.query返回类型改为非空，主体逻辑未变；UpdateNotifier将仅构造时使用的dispatcher由属性改为参数。没有额外行为分支 |

## 风险复核：不将合同或静态推导冒充新bug

**Grouped import取消：本次不成立为新增bug。** 增量移除原registerSource回调内的ensureCurrentImport曾触发关注，但当前VM网络list返回后199行仍检查active+generation；Library gate、shelf editMutex等待可取消，真实ShelfCollectionsStore第66行在进入NC前ensureActive。第74行起源注册与成员提交属于已经开始的本地NC提交，继续完成符合既有合同。VM返回后215/217行再次检查，catch与finally亦有代次保护，旧任务不能扫描/覆盖后续导航。实读 [VM测试](../../../features/webdav/src/test/kotlin/voice/features/webdav/WebDavBrowseViewModelTest.kt)150–284行：迟到listing、生命周期取消、NC后back及旧失败不覆盖新import的断言均存在；这里只确认源码，不声称本次运行通过。实读 [grouped gate测试](../../../app/src/test/kotlin/voice/app/WebDavGroupedImportGateRegressionTest.kt)全文185行，覆盖真实注册/成员提交阻挡迁移及旧路径拒绝。可补真实等待gate/书架锁期间取消的集成控制，但不能以“NC后仍提交”设失败oracle。

**恢复失败阻断扫描：仍为静态可用性疑点。** 新scan入口全量drain；缺失owner、坏opaque、持续cache/书架写失败会在block之前退出，连本地扫描也受影响。该路径相对build26新增；当前设计选择先恢复身份再扫描以避免旧写入者，不能仅凭fail-closed认定回归。需要明确“坏owner隔离且本地/无关owner仍可扫描”的产品合同与受控失败用例。不能无条件ack删除意图规避阻塞。详细阶段oracle见独立恢复审查。

**删除与迁移竞态：保留独立待验证状态。** DeleteBookViewModel未进入共享gate，跨forget/registration/update使用捕获旧ID的问题不被扫描/grouped gate覆盖。当前增量没有修改该生产文件，不能声称本轮已修，也不能将旧逻辑本身误称新增代码。测试文件新增或lead运行结果需单独核验后才能更新结论；本次不读取#58/#59结果作结案。

**发布后恢复/第三目标：需相应测试归档。** 当前saveServer先完成同owner pending后重新取server再提交新目标，静态设计避免A→B失败后直接A→C；但#43历史失败不能被cross-owner26例代替。新增stage测试已计入捕获，其存在不是通过证据。源/current/server写后返回前失败、ack提交后取消等边界仍以独立矩阵为oracle，不因新增schema或upgrade测试通过就推定全链正确。

**共享gate等待时长：未作性能结论。** 扫描持gate覆盖listing、解析及cover，设置保存/导入可能等待较长扫描结束。没有新增无限等待证据，不能仅凭锁范围大称死锁；如产品要求及时取消/显示等待，应另测慢HTTP、取消扫描、随后保存与锁释放，不外推本次静态审查。

## 交付边界

本报告确认的是指定捕获的字节、范围、策略保留，以及21个生产增量的限定静态复核。初始127个生产变化未全部重审；29个build26后测试仅哈希/路径登记，除明确列出的读取范围未逐项审阅；没有性能、真实账户、UI完整流程、设备升级、断电或多进程证据。旧build26 APK仍不包含这些增量。后续输入变化应另建新捕获，保留本报告时点，不重写旧归档。
