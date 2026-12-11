# SCN-01～12 与 SET-03 验证计划

当前阶段：主代理已在冻结旧生产副本取得 JVM 红证据，并授权分批修复。SCN-01～12、SET-03 的实现已交源码固定点；round6 定向 scanner JVM 已实际执行 52 项、51 通过、1 失败，documentfile 的 3 项另外全部通过。唯一失败的增量持久化记录夹具已按授权最小适配并待单点重跑，不将整组标为通过。主代理独占 Gradle、ADB、MuMu 安装及仪器测试。本轮接管保留前两批冻结输入、DATA-01 claimer 和 data owner 的 snapshot API，仅收尾 SCN-09 轨道 ID、SCN-11/12 和 SET-03。设备 scanner 六例在 round6 已通过真实 provider 健康 bootstrap：两项夹具对照通过，SCN-03 三项与 SCN-05 一项出现有效业务失败；修复后设备回归仍待执行，详见下方 round6 证据。

## 隔离与证据边界

- 原始源码由主代理冻结于 [baseline-source.json](../baseline-source.json) 及本地 ZIP；保留所有既有未提交修改。
- JVM 使用内存 Room、唯一临时目录、受控 ContentProvider 或内存 DataSource。没有真实用户书库、NAS 或原包数据。
- MuMu 目标为主代理独占的 `127.0.0.1:7555`、Android 12。每项设备用例先断言目标包 `app.timbre.audiobook.validation`，并核对 provider 归属测试 APK；禁止操作正式包。
- [ScannerDeviceFixtures.kt](../../../app/src/androidTest/kotlin/voice/app/ScannerDeviceFixtures.kt) 驱动测试 APK 专用的 [ScannerFaultDocumentsProvider](../../../app/src/androidTest/java/voice/app/ScannerFaultDocumentsProvider.java) 与 [ScannerFixtureControlReceiver](../../../app/src/androidTest/java/voice/app/ScannerFixtureControlReceiver.java)，通过真实 ContentResolver 注入元数据/子目录故障、opaque IDs、合成 WAV、可持久化 grant/revoke。共享 manifest/依赖/DI 由主代理整合；provider/receiver 已改为无 Kotlin 运行时依赖的 Java 平台实现。
- [ScannerRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/ScannerRegressionDeviceTest.kt) 把观察写到验证包 `files/audit-evidence/SCN-*.txt` 并打 `AuditScanner` 日志。SCN-04 grant 用例只验证 fixture 的实际授权链，不冒称已覆盖完整注册/扫描行为。
- 每项保存旧实现和修复后测试 XML、测试方法、断言/堆栈、源码/APK hash、设备 serial；设备失败必须区分业务断言、fixture 错误及环境故障。
- SCN-02 不在主测试 JVM 创建 GB 数组。当前用 32 字节短输入声明 8 MiB mdhd，观察真实 ParsableByteArray 传给 DataSource 的数组长度，最大仅约 8 MiB。此测试证明按不可信声明预分配，不把小样本失败描述为特定设备必然 OOM。

## 逐项前置、红断言和通过标准

| 编号 | 测试入口与前置条件 | 旧实现应失败的断言 | 修复最低通过标准及设备分工 |
| --- | --- | --- | --- |
| SCN-01 | [ScannerIoCancellationRegressionTest.kt](../../../core/scanner/src/test/kotlin/voice/core/scanner/ScannerIoCancellationRegressionTest.kt)：7 许可池，持有者占 6，等待者部分获取后取消；另做两次部分取消 | 所有 holder 结束后许可不足 7；下一次 6 许可分析在有界等待内无法完成 | 每次取消归还已得许可，后续任务完成。使用真实 PlaybackIoGate；旧历史受控 JVM 证据仍另列，不当作 Android 实机 |
| SCN-02 | [Mp4RegressionTest.kt](../../../core/scanner/src/test/kotlin/voice/core/scanner/mp4/Mp4RegressionTest.kt)：32 字节 moov/trak/mdia/mdhd 嵌套，mdhd 声明 8 MiB | 实际 read 缓冲数组超过 64 KiB，表明在 EOF 前按声明分配 | 校验父边界/长度并限制单 box 缓冲；短坏输入安全退出或返回受控解析失败。必要时再由主代理运行受限独立进程，不制造主 JVM OOM |
| SCN-03 | [SafFailureRegressionTest.kt](../../../core/documentfile/src/test/kotlin/voice/core/documentfile/SafFailureRegressionTest.kt)：真实 ContentProvider 查询抛 IOException/SecurityException，真实 RealCachedDocumentFileFactory；另有同对象恢复重试 | children 为 Success([])、metadata 为 Success(false)、error=null；恢复仍 false。data 模块另做真实 AudiobookFoldersImpl 迁移不提交测试 | adapter 保留/传播错误且不缓存失败为缺失；迁移保留 root/author 注册、done=false。MuMu 对应三个 provider 用例确认真实 binder/provider 行为 |
| SCN-04 | [ScannerRegistrationRegressionTest.kt](../../../core/scanner/src/test/kotlin/voice/core/scanner/ScannerRegistrationRegressionTest.kt)：实际 AudiobookFoldersImpl/ContentProvider/MediaScanTrigger/MediaScanner/Room，A/B 均登记，仅 B 有 grant | B 仍可读时，过滤后的扫描把 A 停用；单纯 hasAnyFolders=true 无法表达“部分不可达” | 注册快照包含完整性/未解析项；不完整扫描保留 A 的活动与42000ms，B继续扫描；真正移除 A 登记后成功扫描才停用。设备grant/revoke先单独验证fixture |
| SCN-05 | [MediaScannerTest.kt](../../../core/scanner/src/test/kotlin/voice/core/scanner/MediaScannerTest.kt)：已有 CD1/CD2 章节，CD2 子树枚举失败但 root/CD1 可读 | 书被替换成仅 CD1，当前 CD2 被移走且没有 Unreachable | 任一子树失败均使枚举不完整；整书保留原章节/进度并报 Unreachable。MuMu public walk 用例走真实 provider；实际 DAV 适配由 webdav 负责人补证 |
| SCN-06 | 同上新增 failedChapterIsKeptWhenSuccessfulFilesOutnumberTheOldBook：旧 A/B/C，当前 A，B 变更后分析失败，新增 D/E | 新成功 A/C/D/E 长于旧列表，数量比较错误地允许丢 B | 任一发布均为旧章节真超集或正确合并，最终 A/B/C/D/E，当前章/321ms 不变；错误为 AnalysisFailed |
| SCN-07 | [ChapterParserRegressionTest.kt](../../../core/scanner/src/test/kotlin/voice/core/scanner/ChapterParserRegressionTest.kt)：500 章，只有第20章失败；真实 ChapterRepoImpl，记录 DAO 持久行 | 第19章在批末 report 被引用，但未 putAll，后续甚至永久缺失 | 每次回调前所有所引章节已存储，499 成功章最终可组装，failedChapters=1；不能仅比较最终列表 |
| SCN-08 | 同上：SAF ID 99→Chapter1、10→Chapter2；另做反序 opaque CD1/CD2，各章名与URI顺序冲突 | 按 URI ID 先播 Chapter2，或跨目录按章名/ID颠倒 CD1/CD2 | 自然显示路径顺序独立于 opaque ID，保留目录层次顺序；设备用例确认真实provider给出的ID/显示名与WAV可读性 |
| SCN-09 | [Mp4RegressionTest.kt](../../../core/scanner/src/test/kotlin/voice/core/scanner/mp4/Mp4RegressionTest.kt)：读取现有合法 chapter_track_id.m4b 副本，原样提取108章后仅重写 tkhd/chap ID→7 | 第7轨 ID 被当第7个数组条目，返回空章节 | 按实际 tkhd trackId 关联该轨 tables，修改ID前后108章节完全等价；不改大二进制样本 |
| SCN-10 | 同上：DataSource 每次仅1字节；另有合法 uint16 长度40000标题 | 两字节长度/正文未读满，标题为空；signed short 导致负长度 | exact read 循环，处理 EOF；长度按 unsigned16，正文完整还原。内存样本最多40 KiB |
| SCN-11 | [MatroskaRemoteRegressionTest.kt](../../../core/scanner/src/test/kotlin/voice/core/scanner/MatroskaRemoteRegressionTest.kt)：真实 loopback HTTP Basic/206服务，配置resolver并反射实际 WebDavDataSourceFactory；先Range64-79 smoke，再同一mka本地/远端扩展章节、标签、封面对比 | 远端被传给 ContentResolver，Matroska扩展章节/标签/封面缺失 | 共享可寻址数据源正确传递凭据和Range，本地与远端章节/标签/封面等价；空配置test工厂不能算鉴权证据。当前冻结旧生产2/2业务红，round6修复后定向2/2通过；完整模块/设备范围另列 |
| SCN-12 | [CoverFailureRegressionTest.kt](../../../core/scanner/src/test/kotlin/voice/core/scanner/CoverFailureRegressionTest.kt)：真实MatroskaCoverExtractor+ContentResolver，首次openFile抛FileNotFound，之后恢复；章节size/mtime不变 | 第一次失败被永久 no-art marker 记录，第二次不再openFile | 第2次真实读取并应用与本地样本相同嵌入封面，章节元数据不变且非generated cover；设备再补非Matroska Media3 I/O重试 |
| SET-03 | 同上：实际 bookCovers 路径被普通文件占用，真 FileOutputStream 失败；另有 DB update 抛错和 Bitmap.compress=false | 旧图删除/旧DB引用失效，空或缺失新图发布，错误被吞且写用户marker | 完整写图及编码成功后才提交；DB提交失败保留旧引用/图并清理新图；失败向调用方传播、不写user marker、不抹generated marker。页面错误反馈由主代理负责 |

## Round5 原版证据与源码固定点

本轮接管者亲读 [SCN-09 有效轨道基线 XML](../../../.device-validation/review-fixes-20261207/logs/round5-isolated-scn09-valid-track-baseline-04-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.mp4.Mp4RegressionTest.xml)：2 tests / 1 failure / 0 errors；`chapterTrackFixtureIsReadableWithoutChplFallback` 的 108 章控制通过，`nonContiguousTrackIdResolvesItsOwnChapterTables` 仅重写 tkhd/chap 的 2→7 后在测试第118行得到 `marks=[]`，其余四组表相等的前置均已通过。此前有误的 108 章夹具结果不作为 SCN-09 红证据。

亲读同一冻结旧生产批的 [Matroska XML](../../../.device-validation/review-fixes-20261207/logs/round5-isolated-old-production-ui-scanner-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.MatroskaRemoteRegressionTest.xml)：2/2 failure，均越过真实 Basic/Range64-79 smoke 与本地样本对照，远端 metadata 进入 `ContentResolver` 后 FileNotFound，远端 cover 返回 false。[CoverFailure XML](../../../.device-validation/review-fixes-20261207/logs/round5-isolated-old-production-ui-scanner-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.CoverFailureRegressionTest.xml)：4/4 failure；SCN-12 第二次 provider open 仍为 1，SET-03 的写入失败、DB失败、编码false三例均先观察到旧图已被删除。它们是 JVM/真实 Room 与受控 provider 证据，不是 MuMu UI 证据。

接管保留前两批已落盘输入，完成下列 round5 源码固定点；后续实际执行结果见下方 round6 章节：

- SCN-09：新增 [TkhdVisitor](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/visitor/TkhdVisitor.kt) 读取 version0/1 的实际 ID，[Mp4BoxParser](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxParser.kt) 注册访问器，[Mp4ChpaterExtractorOutput](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4ChpaterExtractorOutput.kt) 保存按轨顺序的 ID，[ChapterTrackProcessor](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/ChapterTrackProcessor.kt) 的 offsets/timeScale/durations/stsc 四表统一使用 ID 对应的索引；不存在 ordinal fallback。
- SCN-11：[Media3SeekableDataSource](../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/Media3SeekableDataSource.kt) 为 HTTP(S) 复用正式 `WebDavDataSourceFactory.createUnmarkedDataSource()`；64KiB 有界缓冲，逻辑 seek 后超出窗口才重开带 position 的请求。共享接口接入 [SafSeekableDataSource](../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/SafSeekableDataSource.kt)、[MatroskaMetaDataExtractor](../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/MatroskaMetaDataExtractor.kt)、[MatroskaCoverExtractor](../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/MatroskaCoverExtractor.kt)。初次 open 必须返回长度；未知长度返回受控 `MatroskaParseException`，不声称支持该情况。提前 EOF 视为读取失败，不作为无封面结论。
- SCN-12：[CoverExtractor](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt) 与 Matroska cover 的读取异常传播到 [CoverScanner](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt)；前五个候选允许错误后继续，全部无成功且出现错误则不写 no-art marker，未发布 staging 在 finally 清理。no-art digest 增加版本前缀，让旧版错误结论失效；真实已有封面继续保持，带 generated marker 的旧占位图允许重新提取。
- SET-03：[CoverSaver](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverSaver.kt) 写入/编码成功并关闭输出后才提交引用；提交与随后的旧图清理使用 NonCancellable+IO；DB失败清理 staging、保留旧图与marker，编码false/写入失败继续抛给调用者。公开 `save` ABI 保持不变。

构造器适配只改依赖接线，原业务 oracle 保持不变：[Mp4RegressionTest](../../../core/scanner/src/test/kotlin/voice/core/scanner/mp4/Mp4RegressionTest.kt)、[MediaAnalyzerTest](../../../core/scanner/src/test/kotlin/voice/core/scanner/MediaAnalyzerTest.kt)、[MatroskaCoverExtractorTest](../../../core/scanner/src/test/kotlin/voice/core/scanner/MatroskaCoverExtractorTest.kt)、[MatroskaRemoteRegressionTest](../../../core/scanner/src/test/kotlin/voice/core/scanner/MatroskaRemoteRegressionTest.kt)、[CoverFailureRegressionTest](../../../core/scanner/src/test/kotlin/voice/core/scanner/CoverFailureRegressionTest.kt)。最后一类另新增 `SCN12_legacyNoArtMarkerDoesNotSuppressRecoveredEmbeddedCover` 和 `SET03_successfulSaveCommitsTheImageBeforeRemovingTheOldCover`，原四项断言未改。内部 Mp4BoxParser 新增 TkhdVisitor 参数，Matroska factory/cover 构造器新增 WebDav factory 参数；测试必须重编译，旧二进制仪器不应机械重放这些内部构造器。未修改 app graph、manifest、依赖、CI 或设备 oracle。

## 已确认的首批证据

主代理执行 [SafFailureRegressionTest XML](../../../core/documentfile/build/test-results/testDebugUnitTest/TEST-voice.core.documentfile.SafFailureRegressionTest.xml)，3 tests / 3 failures / 0 errors；provider 查询计数断言均在业务断言之前通过：

- failedChildQueryIsObservableFromTheRealAdapter：`Success([])` 且 `error=null`。
- failedMetadataQueryIsObservableFromTheRealAdapter：`Success(false)` 且 `error=null`。
- recoveredMetadataQueryIsRetriedOnTheSameAdapter：故障恢复后同对象仍 `isDirectory=false`。

此前的 SCN-01 受控 JVM 证据位于 [scanner-permit-output.txt](../../code-review-2026-12-07/evidence/scanner-permit-output.txt)，记录 `7 → 6 → 1` 许可减少以及下一个6许可分析超时；该证据未使用 Android 实机。此次新增的真实 gate 回归须另由主代理保存 XML。

设备 round4：主代理报告原 baseline app 搭配 round4 test APK 的六例全部在 `@Before` 被 ContentProvider permission denial 阻断；`adoptShellPermissionIdentity(MANAGE_DOCUMENTS)` 在该 MuMu 上不足以建立控制面访问。这六例没有进入业务断言，新增设备业务证据为零。

替代控制面使用测试 APK 专属的 [ScannerFixtureControlReceiver](../../../app/src/androidTest/java/voice/app/ScannerFixtureControlReceiver.java)，与 provider 使用相同 UID。驱动显式 ordered broadcast，bootstrap 校验随机 UUID challenge，之后 configure/grant/status/revoke 校验 receiver 进程随机 nonce 和固定 validation 目标；结果等待最多 5 秒并核对 nonce 与包名。接收方以自身 UID 调用 provider，普通文档查询不 adopt shell。主代理已登记 receiver manifest。早期 Kotlin support 在测试独立进程因缺少 Kotlin stdlib 而崩溃，round6 改为平台 Java support 后已真正跑通；该历史夹具故障不计业务复现。

每个设备用例先 drop 继承 shell 身份、显式 grant 并 takePersistable，使用真实 adapter 健康读取目录和子目录，要求 metadataQueries=1、childQueries=1、injectedFailures=0，写入 `SCN-provider-bootstrap` 证据后清零计数；错误用例要求 injectedFailures=1，清理时撤销该 validation 树授权。此健康前置必须在设备真正通过，不能用源码存在替代运行证据。

## Round6 真实 provider 设备原版基线

已亲读 [原始仪器输出](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-real-provider-scanner-delete-01.txt) 与 [运行元数据](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-real-provider-scanner-delete-01.json)。MuMu 为 `127.0.0.1:7555`，实际安装原 app SHA-256 为 `ce4cbe389984d426ceef0824cac9f1507a25841f60609625308de2bec95c69e2`，纯 Java support 测试 APK 为 `e80eb0bc74f086ee37f54b96f577bf69d8c39a1b06aab8a3cb946b4e987fdeff`。全批8项为3通过/5失败，其中 scanner 自身6项为2通过/4业务失败；另两项 BSH-06 不由本节归类。

六项 scanner 均越过 [设备测试的健康前置](../../../app/src/androidTest/kotlin/voice/app/ScannerRegressionDeviceTest.kt)：真实 persistable grant、root 是目录、CD1/CD2 健康列举、metadataQueries=1、childQueries=1、injectedFailures=0。随后故障场景在真正断言前再次确认 injectedFailures=1，没有把控制面权限或启动失败算作业务红。

| 方法 | 原版实际观察 | 原始输出首个失败行 |
| --- | --- | --- |
| `SCN03_metadataRecoveryRetriesTheSameAdapter` | 首次真实 metadata 查询1次且注入失败1次；恢复后 `recovered=false`，新 metadataQueries=0，同对象没有重试 | 41 |
| `SCN03_providerMetadataFailureRemainsObservable` | `isDirectory=false; exception=null; error=null`，真实查询1次、注入失败1次 | 88 |
| `SCN03_providerChildFailureRemainsObservable` | `children=0; exception=null; error=null`，childQueries=1、注入失败1次 | 135 |
| `SCN05_nestedProviderFailureCannotLookLikeACompleteWalk` | walk 仅含 Book/CD1/Chapter1/CD2，缺 CD2 音频却 `exception=null; rootError=null`，childQueries=3、注入失败1次 | 182 |

`fixtureExposesOpaqueIdsAndRealReadableAudio` 和 `fixtureCanGrantAndRevokeOnlyTheValidationTree` 均通过。前者仅证明显示名/opaque ID 与真实 WAV 可读的夹具合同，后者仅证明实际 grant/revoke；不据此宣称 SCN-08 整个排序链或 SCN-04 完整登记停用链已在设备回归。SCN-05 此设备证据覆盖真实 provider 的 public walk 错误不可见，章节/进度保留仍由实际 MediaScanner JVM 链独立验证。修复后 MuMu 六例待执行。

## Round6 修复后定向 JVM

已亲核归档 XML 的时间戳和 testcase：scanner 共52项/51通过/1失败，documentfile 另外3/3通过；这些是主代理实际执行的结果，不是本代理运行命令。完整模块和设备回归尚未完成。

| 归档 XML | 通过/执行 | 覆盖 |
| --- | --- | --- |
| [Mp4RegressionTest](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-scanner-webdav-data-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.mp4.Mp4RegressionTest.xml) | 5/5 | SCN-02、09、10，含108章健康控制与ID2→7等价 |
| [CoverFailureRegressionTest](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-scanner-webdav-data-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.CoverFailureRegressionTest.xml) | 6/6 | SCN-12、SET-03、旧标记恢复与成功保存控制 |
| [MatroskaRemoteRegressionTest](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-scanner-webdav-data-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.MatroskaRemoteRegressionTest.xml) | 2/2 | SCN-11，同一真实 Basic/Range 工厂与本地/远端等价 |
| [ChapterParserRegressionTest](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-scanner-webdav-data-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.ChapterParserRegressionTest.xml) | 3/3 | SCN-07、08，批末失败先存章与显示路径自然顺序 |
| [ScannerIoCancellationRegressionTest](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-scanner-webdav-data-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.ScannerIoCancellationRegressionTest.xml) | 2/2 | SCN-01，实际 gate 许可回收 |
| [ScannerRegistrationRegressionTest](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-scanner-webdav-data-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.ScannerRegistrationRegressionTest.xml) | 1/1 | SCN-04，部分授权丢失保留真实登记书 |
| [MediaScannerConcurrencyRegressionTest](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-scanner-webdav-data-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.MediaScannerConcurrencyRegressionTest.xml) | 1/1 | DATA-02，实际 Room 新位置不被扫描旧快照覆盖 |
| [MediaAnalyzerTest](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-scanner-webdav-data-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.MediaAnalyzerTest.xml) | 8/8 | 既有 MP3/OGG/OPUS/M4A/MKA 样本健康控制 |
| [MediaScannerTest](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-scanner-webdav-data-01-junit/core/scanner/testDebugUnitTest/TEST-voice.core.scanner.MediaScannerTest.xml) | 23/24 | SCN-05/06、DATA-01两项均通过；唯一失败如下 |
| [SafFailureRegressionTest](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-scanner-webdav-data-01-junit/core/documentfile/testDebugUnitTest/TEST-voice.core.documentfile.SafFailureRegressionTest.xml) | 3/3 | SCN-03，真实 provider 故障与同对象恢复 |

`storesChaptersWhileScanning` 的原失败是相邻记录20→20，在最终45章与所有前缀检查已经通过后才命中严格增长断言。亲读冻结旧生产与当前生产后确认：解析器两版都在批内末章和批末各报告一次20章，旧 scanner 跳过相同内容，当前原子 update 允许等值提交；原 wrapper 在 transform 内、DAO提交前就记了每次调用。因此它不能用相邻调用数等价于持久增量，不能将此断言直接归为丢增量。

主代理明确授权后，仅 [MediaScannerTest](../../../core/scanner/src/test/kotlin/voice/core/scanner/MediaScannerTest.kt) 为该方法启用专有提交观察：`delegate.update` 真正成功返回后记录完整返回、repo.get 与真实 Room DAO 行，以及当时已分析章数；三份完整内容必须相等。raw 包含重复状态并断言不递减，相邻不同内容保持原 strict growth/首章/前缀/最终45要求，额外要求20章与40章两个实际 Room 检查点分别在 analysis≤20/≤40时提交。其他测试不启用额外读表；没有修改任何生产来满足此夹具。测试输入 SHA-256 为 `D5F4373841452C6BFCB7233AEDBC0818BFE057D4E2CA3493CD7C20B558647918`，定点 diff-check 已过，单点与完整模块结果仍待主代理执行。

## 交给主代理的执行过滤

```powershell
.\gradlew.bat :core:scanner:testDebugUnitTest --tests voice.core.scanner.ScannerIoCancellationRegressionTest --tests voice.core.scanner.ChapterParserRegressionTest --tests voice.core.scanner.MediaScannerTest --tests voice.core.scanner.mp4.Mp4RegressionTest --tests voice.core.scanner.CoverFailureRegressionTest --tests voice.core.scanner.MatroskaRemoteRegressionTest --tests voice.core.scanner.MediaScannerConcurrencyRegressionTest --tests voice.core.scanner.ScannerRegistrationRegressionTest --offline --console=plain --max-workers=2
.\gradlew.bat :core:documentfile:testDebugUnitTest --tests voice.core.documentfile.SafFailureRegressionTest --offline --console=plain --max-workers=2
```

设备类为 `voice.app.ScannerRegressionDeviceTest`。test APK包名/runner以实际安装产物为准，由主代理先核验 `dumpsys package` 再执行，避免把源码占位符当作已验证authority。修复后先重复同一红测试，再运行整个 scanner/documentfile 模块及必要共享测试；不以历史全绿替代本轮新断言。

## 协作与待完成项

- data 独占注册 snapshot API 和 legacy claimer；scanner 只消费已确定接口，不修改 data 实现。SCN-03 适配器修复源码随前两批固定，真实 provider 迁移不提交及设备链仍由各 owner 回归。
- DATA-02 [MediaScannerConcurrencyRegressionTest](../../../core/scanner/src/test/kotlin/voice/core/scanner/MediaScannerConcurrencyRegressionTest.kt) 的真实 Room 屏障链已由主代理核定；冻结第二批改为 `contentRepo.update` 内基于最新内容修改章节，不能用旧 BookParser 快照覆盖播放位置。round6 修复后定向1/1通过，完整模块及设备回归另计。
- SCN-04 消费 data 的 `snapshot(): Flow<AudiobookFolderSnapshot>`，同一次快照的完整登记集与完整性共同决定停用；round6 实际登记链 JVM 1/1通过，设备 grant/revoke 控制也已通过，但完整登记停用链设备回归仍待执行。
- webdav 负责实际 WebDavDocumentFile 的 root/CD1成功、CD2一次500夹具；scanner 已覆盖错误接口和真实SAF provider。未经真实DAV测试不能声称已跨适配验证。
- DATA-01 已授权并接线：`claimLegacyState(id, chapters)` 仅在整书 walk 完成后、任何 ChapterParser batch 前调用一次，传完整音频文件 ID 列表；所有公开 error 为空才允许认领。`legacyStateIsClaimedOnceWithTheCompleteListingBeforeAnalysis` 与 `failedSubtreeListingDoesNotClaimLegacyState` 两项已保留，claimer 本轮未改。
- scanner 原版设备六例 round6 已取得健康 bootstrap 后的2控制通过/4业务红；固定生产六例回归仍待主代理执行。早期测试独立进程 Kotlin 缺失已由 cloud 的平台 Java support 修正，本轮没有改 support、manifest 或设备 oracle。
- 本代理没有运行 Gradle/ADB；已亲核主代理定向 JVM 与原版设备原始结果。增量持久化单点夹具重跑、整个 scanner/documentfile 模块及修复后设备链仍待主代理完成。页面 SET-03 错误反馈和非Matroska Media3 失败重试仍需相应 UI/设备证据。
