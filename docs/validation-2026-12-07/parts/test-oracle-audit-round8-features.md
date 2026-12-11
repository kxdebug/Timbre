# Round 8 测试 oracle 静态审查：features / app / navigation

2026-12-07。本报告是**纯静态审查**：只读取源码与初始 ZIP 比对，**未运行任何测试、未运行 Gradle、未运行 ADB、未运行 formatter**。本报告**不外推"测试通过"**，也**不宣称 94 项发现闭环**。任何"真实断言"结论只表示该文件的断言在静态阅读下确实覆盖被测行为，不表示该行为在设备上已通过。

本代理仅新增两个文件：本文件与 `inventory.json`。未修改任何已有源码、测试或台账。

## 基准与方法

- 基准是 `.device-validation/review-fixes-20261207/workspace-baseline.zip`（SHA256 `1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5`，943 项），用 Python `zipfile` 逐条读取并与当前工作区字节做 SHA256 比较。**没有使用 git HEAD 作为基准**。
- 范围内（`features/`、`app/`、`navigation/` 下 `src/test` 与 `src/androidTest`）相对该快照的变化共 **116 项**：110 项 NEW、6 项 MOD。`navigation/` 只有 `src/test/kotlin/voice/navigation/DestinationTest.kt` 一个测试文件，相对快照未变，故不计入。
- 116 项构成：75 个测试文件、33 个夹具/控制通道 Kotlin 文件、4 个测试 Java 夹具/控制接收器、1 个 `AndroidManifest.xml`、3 个二进制测试资产。
- 6 项 MOD 全部做了逐行 unified diff（先归一化 CRLF，否则整文件会被误判为变更）：`TestGraph.kt`、`StartDestinationProviderTest.kt`、`CloudDriveSessionViewModelTest.kt`、`BookOverviewViewModelTest.kt`、`BookPlayViewModelTest.kt`、`WebDavBrowseViewModelTest.kt`。
- 每个测试文件都用 read 工具读全文（含被长输出截断的中段，逐段补齐）。

## 结论口径

| 结论 | 含义 |
| --- | --- |
| 真实断言 | 断言作用在真实生产实现（真实 Room / DataStore / Composable / ExoPlayer / DocumentsProvider / 生产 ViewModel）的可观察结果上，且存在正负对照 |
| 自证风险 | 测试自身的干预（反射清引用、注入已完成 Deferred、合成回调）成为被断言事实的一部分，无法把结论归给生产路径 |
| 假绿风险 | 断言可以在生产行为错误时仍然通过（断言测试自己写的变量、分支恒真、缺失前置使守卫路径根本没被走到） |
| 无法判定 | 静态阅读无法确定该用例能否独立给出判定（依赖外部编排、跨进程、无断言） |

## 统计

| 项 | 数量 |
| --- | --- |
| 审查文件数 | 116 |
| 其中测试文件 | 75 |
| 其中夹具/控制通道/资产（无独立 oracle） | 41 |
| 真实断言 | 66 |
| 自证风险 | 5 |
| 假绿风险 | 3 |
| 无法判定 | 1 |

## features/（18 个测试文件）

| 路径 | 初始 | 对应发现项 | 结论 | 依据行号 | 限制 |
| --- | --- | --- | --- | --- | --- |
| `features/bookOverview/src/test/kotlin/voice/features/bookOverview/collections/model/ShelfRemoteUrlMigrationTest.kt` | NEW | BSH-02 | 真实断言 | 47–51、68–71、186–192 | 真实 `ShelfCollectionsStore` + 磁盘 JSON 双向校验；只覆盖 store 层 `migrateRemoteUrls`，不覆盖 `WebDavLibrary.saveServer` 编排 |
| `features/bookOverview/src/test/kotlin/voice/features/bookOverview/collections/model/ShelfTileOrderBackupRegressionTest.kt` | NEW | BSH-03 | 真实断言 | 40、59–72 | 真实 contributor + 真实磁盘 store；`displayedNames` 经真实 `shelfTiles` 投影；云盘 tile 未覆盖 |
| `features/bookOverview/src/test/kotlin/voice/features/bookOverview/overview/BookOverviewUnknownDurationRegressionTest.kt` | NEW | BSH-01 | 真实断言 | 18–20、26–28、31–36 | 纯 JVM，直接构造 `Book`；只证明 `category` 扩展属性，不覆盖 ViewModel 分组/排序与 UI 分区 |
| `features/bookOverview/src/test/kotlin/voice/features/bookOverview/deleteBook/SlowSafDeletionRegressionTest.kt` | NEW | BSH-06 | 真实断言 | 104–114、177–185、249–263 | Robolectric + 真实 `DocumentsProvider`；`deletedOnMain` 由旁路线程采样，6 秒门控；`BookRepository`/`AudiobookFolders`/`ShelfFolderImporter` 为 mockk，副作用靠 mock 内 Atomic 记录 |
| `features/bookOverview/src/test/kotlin/voice/features/bookOverview/search/OnlineSearchRegressionTest.kt` | NEW | BSH-04、BSH-05、BSH-07 | 假绿风险 | 309–316、150–151、161–163 | BSH-04/05 走真实 Composable + 真实 `ShelfCollectionsStore`，成立；BSH-07 的 `loadedChapter`/`loadedPosition` 由测试自己的 mockk `playBook` 回答写入（309–316），150/151 断言的正是该测试变量，无法归因生产 controller 行为 |
| `features/cloudDrive/src/test/kotlin/voice/features/cloudDrive/CloudDriveLogoutRegressionTest.kt` | NEW | CLOUD-04 | 真实断言 | 62–72 | 真实 `CloudDriveLibrary` + 真实 VM；`runBlocking` + 真实墙钟 `withTimeout(5_000)`，非虚拟时间 |
| `features/cloudDrive/src/test/kotlin/voice/features/cloudDrive/CloudDriveSessionViewModelTest.kt` | MOD | CLOUD-04 | 真实断言 | 47–59、62–73 | 新增 2 例只断言 `coVerify` 调用次数与 `goBack`；新增 `StandardTestDispatcher` 导入 |
| `features/folderPicker/src/test/kotlin/voice/features/folderPicker/addcontent/AddContentImportRegressionTest.kt` | NEW | SET-02 | 真实断言 | 46–59 | 只验证导航命令次数与目标，不验证"包是否真的被安装"；安装副作用由 `AddContentRegressionDeviceTest` 承担 |
| `features/playbackScreen/src/test/kotlin/voice/features/playbackScreen/BookPlayViewModelTest.kt` | MOD | PUI-01 | 真实断言 | 311–478 | 新增 12 例，正负对照齐全（匹配则 seek、不匹配则不 seek）；`player`/`currentBookResolver` 为 mockk，只证明 `setPosition` 入参 |
| `features/playbackScreen/src/test/kotlin/voice/features/playbackScreen/PlayerUiViewModelRegressionTest.kt` | NEW | PUI-02、PUI-07 | 真实断言 | 43–53、65–67、102–106 | 真实 `BookPlayViewModel` + Molecule；`live`/`manager` 由测试构造，`advanceTimeBy(800)` 是虚拟时间（非墙钟）；PUI07 断言书签时间 12s 与持久化层 10s 分离 |
| `features/review/play/src/test/kotlin/voice/features/review/AskForReviewDialogSemanticsTest.kt` | NEW | SHUI-03 | 真实断言 | 42–51、59–66、77–80 | 真实 Composable + 真实 semantics；`ratingName` 硬编码英文 `"1 star"`/`"2 stars"`，与资源文案解耦，属脆弱耦合 |
| `features/webdav/src/test/kotlin/voice/features/webdav/WebDavBackupFolderRegressionTest.kt` | NEW | WEBDAV-UI-05、WEBDAV-UI-07 | 真实断言 | 76–77、101–102、147–149 | `library`/`backup`/`navigator` 全为 mockk；只证明 VM 状态与调用，不证明真实 DAV |
| `features/webdav/src/test/kotlin/voice/features/webdav/WebDavBrowseNavigationRegressionTest.kt` | NEW | WEBDAV-UI-05、WEBDAV-UI-06 | 真实断言 | 70–73、124–127 | 同上；`ui06` 的"不越界"是 `coVerify(exactly=0)` 反向断言，成立但依赖 mock 记录 |
| `features/webdav/src/test/kotlin/voice/features/webdav/WebDavBrowseViewModelTest.kt` | MOD | WEBDAV-UI-05 | 真实断言 | 363–364、377 | 删除 `shelfFolderImporter` 构造参数，改为断言 `library.addAsShelfFolder`；构造签名变更已同步 |
| `features/webdav/src/test/kotlin/voice/features/webdav/WebDavCacheUsageRegressionTest.kt` | NEW | WEBDAV-UI-08 | 假绿风险 | 30–32、46–48 | 第 46 行 `assertEquals(0L, actualBytes)` 断言的是测试自己在 mock 里改写的变量（32 行 `actualBytes = 0L`），与生产无关；真正的 oracle 是第 48 行 `states.value.cachedBytes` |
| `features/webdav/src/test/kotlin/voice/features/webdav/WebDavServersRegressionTest.kt` | NEW | WEBDAV-UI-02、WEBDAV-UI-03 | 真实断言 | 63–70、102–106、218–221 | mockk library；只证明 VM 状态/调用与"旧结果不写入新对话框" |
| `features/widget/src/test/kotlin/voice/features/widget/WidgetRegressionTest.kt` | NEW | PUI-03、PUI-04、PUI-05 | 真实断言 | 242–254、299–317 | 真实 `WidgetUpdater`/`TriggerWidgetOnChange`/`BaseWidgetProvider` + 真实 RemoteViews 视图树；但 `mockkStatic(Dispatchers)`/`mockkStatic(AppWidgetManager)` 是全局静态打桩，`close()` 在 `previousGraph==null` 时把 `rootGraph` 设为 `Any()`（324 行），存在跨测试污染 |
| `app/src/test/kotlin/voice/app/navigation/StartDestinationProviderTest.kt` | MOD | APP-01 | 真实断言 | 36–38、56–61、73–77 | 新增 `@Config(application = Application::class)` 与 `snapshot()` 实现以适配接口变更；断言仍是 destinations/`shouldPlayCurrent`，`playCurrent` 用例只证明"标记但不播放" |

## app/src/test（8 个测试文件）

| 路径 | 初始 | 对应发现项 | 结论 | 依据行号 | 限制 |
| --- | --- | --- | --- | --- | --- |
| `app/src/test/kotlin/voice/app/RemoteLibraryMutationProductionGraphIdentityTest.kt` | NEW | BSH-02、SCN-04、DATA-02 | 真实断言 | 123–129、144–147 | 真实 Metro `AppGraph` 全量构造；`mockkStatic("kotlinx.coroutines.CoroutineScopeKt")` 拦截 stdlib，但 147 行 `assertTrue(capturedScopes.isNotEmpty())` 反向守卫可防止拦截静默失效；Robolectric 沙箱前置校验（74–80） |
| `app/src/test/kotlin/voice/app/WebDavDeletionMigrationRaceRegressionTest.kt` | NEW | BSH-02、CLOUD-04 | 真实断言 | 100、113–118、141–146 | 真实 `DeleteBookViewModel` + 真实 Room + 真实磁盘 shelf + 真实 library；反射构造私有类（792–801） |
| `app/src/test/kotlin/voice/app/WebDavDurablePostCommitRegressionTest.kt` | NEW | BSH-02 | 真实断言 | 99–106、126–129、147–155 | 真实 Room + 文件型 DataStore；故障注入是包装器，**不是进程 kill**，文件头 70 行已声明 |
| `app/src/test/kotlin/voice/app/WebDavDurableStageRecoveryRegressionTest.kt` | NEW | BSH-02 | 真实断言 | 72–76、84–92 | 同上；无网络、无进程 kill（66 行声明） |
| `app/src/test/kotlin/voice/app/WebDavGroupedImportGateRegressionTest.kt` | NEW | BSH-02、WD-T07 | 真实断言 | 65–83 | `withTimeout(20_000)` 是真实墙钟；transport 为 stub（49 行声明） |
| `app/src/test/kotlin/voice/app/WebDavRetargetAfterShelfFailureRegressionTest.kt` | NEW | BSH-02 | 真实断言 | 74–78、88–90 | 真实 Room/repo cache/磁盘 shelf/播放缓存；无网络与 UI |
| `app/src/test/kotlin/voice/app/WebDavStaleWriterRegressionTest.kt` | NEW | DATA-02 | 真实断言 | 53–54、65–70 | 真实 Room + 真实 repo 缓存；含 healthy control 防"恒真" |

## app/src/androidTest 测试文件（49 个）

| 路径 | 初始 | 对应发现项 | 结论 | 依据行号 | 限制 |
| --- | --- | --- | --- | --- | --- |
| `.../AddContentRegressionDeviceTest.kt` | NEW | SET-02 | 真实断言 | 86–90、112–126 | 真实 VM + 真实 JDR 解析 + 真实磁盘 store + loopback HTTP；导航用 `Navigator` 命令流观测；反射取 VM 私有 `scope` |
| `.../AppLaunchRegressionDeviceTest.kt` | NEW | APP-01 | 真实断言 | 66–89、96–100 | 真实 `ActivityScenario.recreate()` + 真实 MediaController；`mainBarrier` 用 `postDelayed(1000)` + `await(5s)`，`withTimeout(15s)`/`ready.await(15s)`，强依赖墙钟 |
| `.../AuditCacheIsolationDeviceTest.kt` | NEW | OL-02 | 假绿风险 | 53–57、61–67 | `OL02_cacheRootIsNotAnAddressableBookDirectory`（61–67）在 `sourceExisted=false` 时调用 `clearBook("..")`，源目录本就不存在，删除路径可能根本没进入，`rootSentinel` 必然存活 → 该例可在守卫缺失时也通过；同文件 `OL02_sameSourceSiblingSurvivesDotDotBookDeletion`（47–58）建了真实 sibling，成立 |
| `.../AuditNetworkDeviceTest.kt` | NEW | WD-T01、OL-01、OL-03 | 真实断言 | 55–60、73–74、99–104 | 真实 loopback HTTP + 真实 `WebDavClient`/`OnlineStreamingDataSource`（反射 8 参构造）；OL-03 断言读到偏移 4 的首字节 `'4'` |
| `.../BackupRegressionTest.kt` | NEW | BAK-01、BAK-02、BAK-03 | 真实断言 | 90–98、110–111、138–143、174–179 | 真实 `WebDavBackupService` + 真实 Room + 真实 SQLite 触发器（333–348）+ 真实 loopback DAV；本批最强的一类 oracle |
| `.../BookshelfDeletionLifecycleDeviceTest.kt` | NEW | —（夹具自测） | 自证风险 | 53–58、148–151、206–208、229 | 20 个用例断言的对象是 `BookshelfDeletionDeviceLifecycle` 这个**测试夹具自身**的状态机（`State.Released`/`RetainedUnsafe`/`releases` 映射）。它证明夹具正确，**不证明任何生产代码**；不能被计入 BSH-06 证据 |
| `.../BookshelfDeletionRegressionDeviceTest.kt` | NEW | BSH-06 | 真实断言 | 90–93、126–153 | 真实 `DeleteBookViewModel` + 真实 SAF provider + 真实 Main 心跳；350ms 观测窗（99）为墙钟；`if (!observed.responsive && slow)` 先做栈归因再 `assertTrue(observed.responsive)`（153），不会假绿 |
| `.../BookshelfRemoteMigrationBoundaryDeviceTest.kt` | NEW | BSH-02 | 真实断言 | 26–43 | 重叠根拒绝后逐库比对 Room/shelf/servers/sources/current/backup 未变 |
| `.../BookshelfRemoteMigrationDeviceTest.kt` | NEW | BSH-02 | 真实断言 | 56–67、102–108、133–141 | 真实 Room 磁盘库 + 真实 shelf JSON；但夹具 111–122 对 `RemoteUrlMigrationImpl` 有 `NoSuchMethodException` 回退到 2 参构造，若回退被走到，测的是另一种生产装配形态 |
| `.../BookshelfSearchPlaybackRegressionDeviceTest.kt` | NEW | BSH-07 | 自证风险 | 74、93–99、172–178 | 真实 `VoicePlayer`/`MediaSession`/ExoPlayer，但 `BookshelfSearchDeviceFixtures:207` 用反射把 `PlayerController._controller` 直接置为已完成的 `CompletableDeferred(connected)`，绕过了生产连接路径；因此本文件对"controller 握手/重连"的任何推论都不成立（同书注释也限定为"独立 session 集成"） |
| `.../BookshelfSearchRegressionDeviceTest.kt` | NEW | BSH-04、BSH-05、BSH-07 | 真实断言 | 68–71、94–106、143–144、158 | 真实搜索 Composable + 真实 `ShelfCollectionsStore`；BSH-07 的旧 tick 由测试显式注入（155），文件已声明"非真实 PositionUpdater" |
| `.../BookshelfSearchRemovalRegressionDeviceTest.kt` | NEW | BSH-04 | 真实断言 | 52–55、111–117 | 真实 `OnlineShelfRemoval` + 真实 store；含对照书 `controlId` 未被误删 |
| `.../BookshelfStateRegressionDeviceTest.kt` | NEW | BSH-01、BSH-03 | 真实断言 | 87–101、127–131 | 真实 Room + 真实磁盘 store；`roomBook` 内含"夹具必须从 Room 读回精确时长"自检（89–91） |
| `.../CloudRegressionDeviceTest.kt` | NEW | CLOUD-01…05 | 真实断言 | 64–65、81、122–123、167 | 真实三家 provider + 真实 `CloudDriveLibrary` + MockWebServer；CLOUD-02 短页用析取断言（`explicitlyRejected \|\| count == 101`），两种可接受结果都通过，1 条成功则失败 |
| `.../CoverCropRegressionDeviceTest.kt` | NEW | SET-01 | 真实断言 | 44–53、64–71 | 真实 `CropOverlay` 触摸 + 真实 `CropTransformation` + 真实 Coil 内存缓存；断言解码像素与 cacheKey 差异 |
| `.../CoverSaveRegressionDeviceTest.kt` | NEW | SET-03 | 真实断言 | 98–112、130–148 | 真实 `CoverSaver` + 真实 Room + 真实 SQLite 约束触发器；断言"提交前旧图完整、失败后新图被删、成功后旧图才删"；`CoverPublicationObserver` 是装饰器而非替换 |
| `.../DataLegacyStateRegressionDeviceTest.kt` | NEW | DATA-01 | 真实断言 | 49–57、63–79、143–151 | 真实 `MigrationTestHelper` + 真实 `MediaPlayer` 播放恢复后的 WAV；`while (currentPosition <= pos+100) delay(25)` 配 5s 超时，墙钟 |
| `.../DataMigrationRegressionTest.kt` | NEW | DATA-01、DATA-04 | 真实断言 | 35–38、44–57、70–83 | 真实 Room 迁移链；v32/v34 由夹具手写 schema（`createPreRoomDatabase`），若手写 schema 与真实历史不符，结论边界随之收窄 |
| `.../DataRepositoryObservationDeviceTest.kt` | NEW | DATA-06 | 真实断言 | 37–39、48–59、61–67 | 真实 Room + 真实时钟；`withTimeoutOrNull(5_000)` 真实 5 秒，超时后走健康对照再 `assertNotNull(chapterOnly)`（63），不会假绿但**强墙钟脆弱** |
| `.../DataRepositoryRegressionDeviceTest.kt` | NEW | DATA-02、DATA-03、DATA-05、DATA-06、DATA-07 | 真实断言 | 61–67、76–78、137–141、159–160 | 真实 Room + 真实磁盘 DataStore；9 个 `runTest(timeout = 30.seconds)` 在设备上用虚拟调度器驱动真实 Room（53 `gate.entered.await()` 跨真实线程），是范围内最脆的一类组合 |
| `.../ExtensionCrashRecoveryDeviceTest.kt` | NEW | EXT-02 | 无法判定 | 13–19、30–35、38–43 | 4 个方法构成"两阶段跨进程"协议：`EXT02_commitHealthyV1ToV2ForFreshProcessControl` 与 `EXT02_reopen…` 必须分两次进程运行且依赖外部控制器传 `extCrashCaseId` 等参数；`EXT02_waitBeforeV2RegistryCommitForExternalForceStop`（30–35）**本身无断言**，只能靠外部 force-stop 结束。单次静态运行无法判定通过/失败 |
| `.../ExtensionRegressionDeviceTest.kt` | NEW | EXT-01、EXT-02、EXT-03、EXT-04 | 真实断言 | 96–135、209–219、317–319 | 真实 QuickJS + 真实 JDR 解析 + 真实磁盘注册表；`EXT02` 用 `Os.chmod` 去掉写位并以 sentinel `EACCES/EPERM` 证明故障注入有效（115–118），是本批少见的"先证明注入有效再断言"的写法 |
| `.../OnlineHlsContextRegressionDeviceTest.kt` | NEW | OL-10 | 真实断言 | 26–27、37–39、46–48、54–56 | 真实 `OnlineHlsStreams` 注册表；含"缺失上下文不得借用最近会话"的反向断言 |
| `.../OnlineRegressionDeviceTest.kt` | NEW | OL-01、OL-04…OL-12 | 真实断言 | 52–60、98–106、219–225、352–355 | 真实 online 组件 + Android 文件 + loopback socket；文件头 34 行明确"不声称 UI 端到端"；`withTimeoutOrNull(2_000)`（167）为墙钟 |
| `.../PlaybackHlsRebuildRegressionDeviceTest.kt` | NEW | PB-02 | 真实断言 | 105–124、172–193 | 真实 ExoPlayer + 真实生产 HLS 工厂 + 真实 AAC 分片（由 `MediaExtractor` 从资产提取）；断言真实 HTTP 请求头与位置续播 |
| `.../PlaybackPauseRewindRegressionDeviceTest.kt` | NEW | PB-05 | 真实断言 | 136–150、157–164 | 真实 `VoicePlayer`/`ExoPlayer`/`MediaSession`；`GatedRewindStore` 只门控配置读取；`delay(500)` + `awaitState` 15s 墙钟 |
| `.../PlaybackRegressionDeviceTest.kt` | NEW | PB-03、PB-04、PB-06、PB-07、PB-08、PB-09、PB-01 | 真实断言 | 134–141、159–170、218–232、296–303 | 真实 `PlaybackService` + 真实 `MediaController`/`MediaBrowser`；PB06 用 `FailFirstBindContext` 制造真实 bind 失败后重连；大量 `delay(1_000)`/`delay(4_000)`/`withTimeout(15s)`，墙钟脆弱度最高 |
| `.../PlaybackTeardownRegressionDeviceTest.kt` | NEW | PB-01 | 真实断言 | 115–131、151–161、163–184 | 真实 service 销毁 + **独立只读 SQLite 连接**观察提交（213–221），避免用 Room 自身作 oracle；`heartbeat.await(2s)` + 800ms 稳定窗 |
| `.../PlayerUiRegressionDeviceTest.kt` | NEW | PUI-01、PUI-06、PUI-07 | 真实断言 | 141–156、167–171、211–223 | 真实 `BookPlayScreen`/`BookmarkScreen` + 真实 `PlaybackService`；PUI01 依赖真实自动换章，`awaitState` + `delay(700)` |
| `.../PrefetchDavCancellationDeviceTest.kt` | NEW | PB-08 | 真实断言 | 65–70、86–96 | 真实 `PrefetchDataSource`（反射包装）+ 真实 socket 门控；断言取消后 worker 退出且服务端门仍关闭；`await(100ms)`/`await(1_500ms)` 窄窗 |
| `.../ScannerCoverRetryRegressionDeviceTest.kt` | NEW | SCN-12 | 真实断言 | 74–100、106–133、320–327 | 真实 `CoverScanner` + 真实 Room + MockWebServer（Range 严格校验 352–370）；"第二次扫描必须重新请求"是行为断言而非调用计数 |
| `.../ScannerIoCancellationRegressionDeviceTest.kt` | NEW | SCN-01 | 真实断言 | 57–59、137–151、168 | 反射调用生产 `withScannerIoSlot`（静态、保留 COROUTINE_SUSPENDED）；断言许可余额序列 `[1,0,1,7]`；3 个 `runTest(timeout = 10.seconds)` |
| `.../ScannerMatroskaRegressionDeviceTest.kt` | NEW | SCN-11 | 真实断言 | 56–74、92–94、288–295 | 真实 Matroska 提取器 + 真实 WebDAV 数据源 + 真实 Keystore；本地/远端全量 `MediaInfo` 相等与字节相等 |
| `.../ScannerOrderingRegressionDeviceTest.kt` | NEW | SCN-08 | 真实断言 | 100–102、165–178、186–188 | 真实 provider（opaque id）+ 真实 `ChapterParser` + 真实 Room，并重开数据库绕过缓存；`withTimeout(30_000)` 墙钟 |
| `.../ScannerParsingRegressionDeviceTest.kt` | NEW | SCN-02、SCN-09、SCN-10 | 真实断言 | 54–59、111–118、127–129 | 真实 `Mp4BoxParser`/`ChapterTrackProcessor`；SCN-02 以 `largestReadBuffer <= 64*1024` 作为 OOM 守卫 oracle；SCN-10 用 40000 字符标题与 1 字节读 |
| `.../ScannerPartialRegressionDeviceTest.kt` | NEW | SCN-06、SCN-07 | 真实断言 | 38–53、82–88、174–183 | 真实 `ChapterParser` + 真实 Room + 500 文件；发布回调逐条校验"回调引用的章节必须已在 Room"（176–180） |
| `.../ScannerRegistrationRegressionDeviceTest.kt` | NEW | SCN-04 | 真实断言 | 63–92、143–152 | 真实持久化 URI 授权（独立控制 UID）+ 真实 scan；直接查 Room 行而非 repository 缓存（144 注释与 145 实现） |
| `.../ScannerRegressionDeviceTest.kt` | NEW | SCN-03、SCN-04、SCN-05、SCN-08 | 真实断言 | 38–43、71–72、103–104、134–137 | 真实测试 APK 内 `DocumentsProvider` + 真实 `DocumentFile`；SCN-03 用 `outcome.isFailure \|\| root.error != null` 析取，两者都是合法失败可观察量 |
| `.../SharedExtensionRegressionDeviceTest.kt` | NEW | SHUI-02 | 真实断言 | 102–124、126–150、152–167 | 真实生产卸载对话框 + 真实 QuickJS 卸载；文案断言用 `contains("在线章节") && contains("无法")`（154），与资源文案强耦合，但属真实断言 |
| `.../SharedServicesHttpDeviceTest.kt` | NEW | SHUI-04、SV-03、SV-04 | 真实断言 | 53–57、62–65、143–151 | 真实 `AnnouncementChecker`/`UpdateChecker`/`UpdateNotifier`；静态 `endpoints` 字段被反射改写并在 finally 还原（150） |
| `.../SharedServicesStateDeviceTest.kt` | NEW | SHUI-01、SV-01、SV-02 | 自证风险 | 109–118、155–158、314–319 | SHUI-01/SV-02 成立（真实 `PlaybackModule.player`、真实 `SleepTimer`、真实 ExoPlayer offload 模式）。SV-01 的"摇晃"由反射直接调用生产 `ShakeDetector.Listener.hearShake()`（314–319）合成，证明的是"注销逻辑正确"，**不证明真实传感器检测**；文件自身在 116 行声明"controlled listener callback, not physical motion" |
| `.../SlowStreamingPlayerUiDeviceTest.kt` | NEW | PUI-02 | 真实断言 | 166–181、185–188 | 真实 `BookPlayScreen` + 真实 service + MockWebServer 慢流；`delay(900)` + 5s 墙钟 |
| `.../WebDavBrowseTimingRegressionDeviceTest.kt` | NEW | WEBDAV-UI-05、WEBDAV-UI-06 | 自证风险 | 203、212–227、237–244 | 普通取消用例（74–101）成立。`ui05_lateActive*`（182–251）先由夹具反射把 VM 的 `loadJob` 置 null（`WebDavBrowseTimingDeviceFixtures:158–168`）以绕过取消，再断言"旧加载正常完成"——被断言的完成路径是测试自己保留的，夹具 189–193 已把边界写成 `deliveredStaleResultVerified=false`、`directVmCatchObserved=false` |
| `.../WebDavCacheUsageRegressionDeviceTest.kt` | NEW | WEBDAV-UI-08 | 真实断言 | 90–110、114–139 | 真实 `SimpleCache` 落盘 span + 真实页面；断言旧 span 文件被删、页面未重建（`assertSamePage` 142–149） |
| `.../WebDavFolderTimingRegressionDeviceTest.kt` | NEW | WEBDAV-UI-05、WEBDAV-UI-07 | 自证风险 | 240、250–251、283–288 | 同 Browse：`ui05_lateActive*`（218 起）依赖 `WebDavFolderTimingDeviceFixtures:243–253` 的反射清 `loadJob`；其余用例（73–144、176–216）为真实断言 |
| `.../WebDavRegressionDeviceTest.kt` | NEW | WD-T02、WD-T03、WD-T04、WD-T05、WD-T06、WD-T07 | 真实断言 | 55–67、111–113、136–138、146–147 | 真实播放缓存 + 真实 Keystore + 真实 raw socket DAV 服务；WD-T05 断言错误 Content-Range 在写 span 前失败 |
| `.../WebDavUiRegressionDeviceTest.kt` | NEW | WEBDAV-UI-01、WEBDAV-UI-04 | 真实断言 | 77–86、93–102、129–133 | 真实 `WebDavServersScreen` + 真实 `WebDavClient.probe` 到 MockWebServer；`ui04` 断言"留空密码测试已存凭据"成功 |
| `.../WebDavUiTimingRegressionDeviceTest.kt` | NEW | WEBDAV-UI-02、WEBDAV-UI-03 | 真实断言 | 77–86、193–200、223–228 | 真实屏幕 + 真实 VM + 真实 gated DataStore 文件；`ui03` 显式断言"旧操作未被取消"（197、223）以防用取消替代旧结果投递 |
| `.../WidgetRegressionDeviceTest.kt` | NEW | PUI-03、PUI-04、PUI-05 | 真实断言 | 39–66、177–200、238–244 | 真实框架 `AppWidgetHost` + 真实 manifest provider + 真实 RemoteViews；`withTimeoutOrNull(4_500)` 后 `assertNotNull(rendered)`（150、241）保证不会静默跳过；`ActivityThread.getIntentBeingBroadcast`/`PendingResult.mFinished` 为只读反射 |

## app/src/androidTest 夹具、控制通道与测试资产（41 项，无独立 oracle）

这些文件本身不承载"发现项是否被证明"的判定；它们决定上表测试的证据强度，因此单独列出关键干预方式与真实边界。

| 路径 | 初始 | 关键干预 | 真实边界 |
| --- | --- | --- | --- |
| `app/src/androidTest/AndroidManifest.xml` | NEW | 注册 2 个 exported 控制 receiver + 2 个 `MANAGE_DOCUMENTS` DocumentsProvider（测试 APK） | 只影响测试 APK；生产 manifest 未被改动 |
| `.../assets/scanner-matroska/mka_simple_chapters.mka` | NEW | 二进制资产 | 测试内以 size+SHA256 固定（74 600 字节） |
| `.../assets/scanner-matroska/mka_with_cover.mka` | NEW | 二进制资产 | 测试内以 size+SHA256 固定（12 934 字节） |
| `.../assets/scanner-parsing/chapter_track_id.m4b` | NEW | 二进制资产 | 测试内以 SHA256 固定（`fade9fb2…`） |
| `.../java/voice/app/BookshelfFixtureControlReceiver.java` | NEW | 有序广播 + session nonce 转发到 provider `call` | 只在 `isOrderedBroadcast()` 时工作，nonce 校验失败即 `RESULT_CANCELED` |
| `.../java/voice/app/BookshelfValidationDocumentsProvider.java` | NEW | 真实 `DocumentsProvider`；`deleteDocument` 在有限门（3s）后放行 | 门过期会 `gateExpired=true` 且抛 `FileNotFoundException`；测试用 `assertFalse(observed.expired …)`（141）拒绝过期门作证 |
| `.../java/voice/app/ScannerFaultDocumentsProvider.java` | NEW | 真实 provider，可注入 metadata/children 失败、opaque id 顺序 | `openDocument` 只服务 `99`/`10`，写真实 16 044 字节 WAV 到 cache |
| `.../java/voice/app/ScannerFixtureControlReceiver.java` | NEW | 有序广播 + nonce；转 `configure/grant/status/revoke` | 与 provider 同 UID 校验 |
| `.../kotlin/voice/app/BookshelfDeletionDeviceComponents.kt` | NEW | 反射克隆 `MediaScanTrigger`/`MediaScanner`，用空输入仓库隔离 | `init` 里 4 处 `assertSame` 证明克隆件确实被接线（100–102） |
| `.../kotlin/voice/app/BookshelfDeletionDeviceLifecycle.kt` | NEW | 夹具状态机（Open/Stopping/Released/RetainedUnsafe/ReleaseFailed） | 只保证"未知 owner 不释放"；被 `BookshelfDeletionLifecycleDeviceTest` 自测 |
| `.../kotlin/voice/app/BookshelfDeletionDocumentsProvider.kt` | NEW | 广播控制 + `takePersistableUriPermission` + 真实 `DocumentFile` 前置校验 | `await(6s)`/`await(4s)` 有限门；构造期即验证"普通客户端可读" |
| `.../kotlin/voice/app/BookshelfDeletionRemoteComponents.kt` | NEW | 反射构造 `WebDavLibrary`；隔离 `Application` 拒绝任何数据库 | `checkBeforeRelease` 断言 `simpleCache == null`、`databaseAttempts == 0`（119–125） |
| `.../kotlin/voice/app/BookshelfRemoteMigrationFixtures.kt` | NEW | 隔离 `Application` + 真实 Room + 真实 store factory | **111–122 有 `NoSuchMethodException` 回退到 2 参 `RemoteUrlMigrationImpl`**：若走到回退，被测装配与生产不同，需在设备日志确认走的是 3 参分支 |
| `.../kotlin/voice/app/BookshelfSearchDeviceFixtures.kt` | NEW | 反射构造搜索 Composable；**207 行反射把 `PlayerController._controller` 置为已完成 Deferred** | 该干预使任何"controller 连接/重建"结论失效；文件 128 行声明"非应用导航端到端" |
| `.../kotlin/voice/app/BookshelfSearchPlaybackDeviceFixture.kt` | NEW | 真实 `VoicePlayer` + 独立 `MediaSession`；`current.beforeUpdate` 可门控 | 复用上面被置位的 `_controller` |
| `.../kotlin/voice/app/BookshelfStateDeviceFixtures.kt` | NEW | 隔离 filesDir + 反射调用真实 `shelfTiles` | `record` 校验包名与根路径，`close` 只删自己的 UUID 目录 |
| `.../kotlin/voice/app/CloudDeviceFixtures.kt` | NEW | MockWebServer + 反射构造三家 provider；拦截器强制 loopback | `check(url.host == server.hostName …)`（75）阻止真实外网 |
| `.../kotlin/voice/app/DataLegacyStateDeviceFixtures.kt` | NEW | 手写 legacy 表 + 反射构造 `LegacyStateClaimer`/`BookContentRepoImpl` | 真实 `MigrationTestHelper` 提供 v56 库；真实外置存储 URI 身份 |
| `.../kotlin/voice/app/DataMigrationFixtures.kt` | NEW | `createPreRoomDatabase` 手写 v32/v34 schema，`onUpgrade` 直接 `error` | 手写 schema 与真实历史 schema 的一致性无法静态证明，属该组测试的共同限制 |
| `.../kotlin/voice/app/DataRepositoryDeviceFixtures.kt` | NEW | 反射构造 `BookmarkRepoImpl`/`BookmarkBackupContributor`；`decorateContentDao` 门控 | `BatchWriteGate` 只延迟 `insertAll`，不改写结果 |
| `.../kotlin/voice/app/ExtensionCrashRecoveryFixtures.kt` | NEW | 真实注册表 + `GateDataStore` 在真实 transform 内 park；PID/`/proc` start ticks 绑定 | 依赖 `extCrash*` instrumentation 参数与外部 force-stop 编排 |
| `.../kotlin/voice/app/ExtensionDeviceFixtures.kt` | NEW | 隔离 filesDir + 真实 `ExtensionManager` + QuickJS + MockWebServer | `record` 记录 uid/路径；`close` 只删自己的 case 目录 |
| `.../kotlin/voice/app/OnlineDeviceFixtures.kt` | NEW | 隔离根 + 真实 online 组件 + 真实 loopback HTTP server | socket 循环里 `catch (_: Exception)`（267）只吞服务器侧取消，客户端结果由测试断言 |
| `.../kotlin/voice/app/PartialDeviceEnvironment.kt` | NEW | 反射构造 `MediaScanner`/`ChapterParser`/`BookParser`，`BookContentDao` 装饰器观察每次写入 | `verifyRoomOwnerAfterFirstDao` 反射取 Room 内部 scope 并纳入生命周期（127–138） |
| `.../kotlin/voice/app/PlaybackDeviceFixtures.kt` | NEW | 真实 WAV + MockWebServer Range 响应 + `FailFirstBindContext` | `assertIsolated` 强制验证包名（33–35） |
| `.../kotlin/voice/app/PlaybackHlsDeviceFixtures.kt` | NEW | 用真实 `MediaExtractor` 从资产提取并重封装 AAC 分片 | `check(result.size >= 6)`（153）保证分片足够 |
| `.../kotlin/voice/app/PlayerUiDeviceFixtures.kt` | NEW | 真实 WAV + 隔离目录 | 目录名含 `elapsedRealtime` 保证唯一 |
| `.../kotlin/voice/app/PrefetchDavCancellationFixtures.kt` | NEW | 真实 `PrefetchDataSource`（反射构造与 `cancel()`）+ 单连接 socket 门 | 断言前先校验走了配置 DAV 分支（93–94） |
| `.../kotlin/voice/app/ScannerDeviceFixtures.kt` | NEW | 有序广播 + 真实 provider + `takePersistableUriPermission` | `await(5s)`；`assertDenied` 用真实 `SecurityException` 证明未授权 |
| `.../kotlin/voice/app/ScannerRegistrationDeviceComponents.kt` | NEW | 大量反射构造 scanner 组件；`Proxy` 伪造 `Analytics` | `init` 用 8 处 `assertSame` 证明接线（138–145），并断言未初始化 HTTP client（149–150） |
| `.../kotlin/voice/app/ScannerRegistrationDeviceFixtures.kt` | NEW | 真实独立控制 UID + 真实持久授权 | `assertNotEquals(Process.myUid(), controlUid)`（47）证明授权来自另一 UID |
| `.../kotlin/voice/app/SharedExtensionDeviceFixtures.kt` | NEW | 真实 QuickJS + 隔离 store + 真实 `ExtensionsViewModel` | `close` 反射取消各组件 scope（167–182） |
| `.../kotlin/voice/app/SharedServicesStateDeviceFixtures.kt` | NEW | 真实 `PlaybackModule.player`；反射读 `SystemSensorManager.mSensorListeners`；真实 `TimeZone.setDefault` | `hearShake` 是合成回调；`registered()` 依赖私有字段名，AOSP 改字段即失效（345） |
| `.../kotlin/voice/app/TestGraph.kt` | MOD | 新增 8 个 `inject` 声明（Playback/AppLaunch/SharedServicesState/PlayerUi/Teardown/PauseRewind/SlowStreaming/HlsRebuild） | 只扩测试 DI 图，不改生产 `AppGraph` |
| `.../kotlin/voice/app/WebDavBrowseTimingDeviceFixtures.kt` | NEW | MockWebServer 门控 + `rootGraph` 桥接 + **158–168 反射清 VM `loadJob`** | 夹具 189–193 自己写明该干预的边界 |
| `.../kotlin/voice/app/WebDavCacheUsageDeviceFixtures.kt` | NEW | 真实 `SimpleCache` + 隔离 `Application` 观测所有数据库句柄 | `assertDatabaseIsolation` 校验路径与句柄（328–331） |
| `.../kotlin/voice/app/WebDavDeviceFixtures.kt` | NEW | 原始 `ServerSocket` 实现 DAV 协议 | `catch (SocketException)` 只在未关闭时记错误（75–77） |
| `.../kotlin/voice/app/WebDavFolderTimingDeviceFixtures.kt` | NEW | MockWebServer 门控 + 真实磁盘 target DataStore + **243–253 反射清 `loadJob`** | `assertFixtureHealthy`（262–268）在每次 record 前校验无越界请求、无门过期 |
| `.../kotlin/voice/app/WebDavUiDeviceFixtures.kt` | NEW | MockWebServer 校验 Basic 认证 + 真实 `WebDavClient.probe` | `verifyServerWithExplicitPassword` 是前置健康控制（70–77） |
| `.../kotlin/voice/app/WebDavUiTimingDeviceFixtures.kt` | NEW | 真实磁盘 servers DataStore + `SaveTimingStore`/`ProbeGate` 门控 + `rootGraph` 桥接 | `close()` 断言所有已知 owner 停止后才释放（276–279） |
| `.../kotlin/voice/app/WidgetDeviceFixtures.kt` | NEW | 真实 `AppWidgetHost`；反射读 `ActivityThread.getIntentBeingBroadcast` 与 `PendingResult.mFinished` | 只读反射；`record` 在 `initialize` 校验绑定成功（185–189） |

## 依赖真实时间 / 墙钟等待 / 超时脆弱用例

**范围内不存在 60 秒（1 分钟）的 `runTest` 超时**。实际 `runTest(timeout = …)` 共 14 处：`30.seconds` × 11（`DataRepositoryRegressionDeviceTest` 9 处、`DataMigrationRegressionTest` 2 处）、`10.seconds` × 3（`ScannerIoCancellationRegressionDeviceTest`）。其余超时全部是 `withTimeout`/`withTimeoutOrNull` 的真实墙钟。

按脆弱度排序：

| 脆弱点 | 位置 | 说明 |
| --- | --- | --- |
| 虚拟调度器 + 真实 Room 混用 | `DataRepositoryRegressionDeviceTest.kt:48–213`（9 处 `runTest(timeout=30.seconds)`） | `runTest` 的虚拟时间与真实 Room/DAO 线程共存，53 行 `gate.entered.await()` 跨真实线程；设备慢时会直接撞 30s |
| 真实音频推进窗口 | `PlaybackRegressionDeviceTest.kt:205`（`delay(4_000)` 后断言 `positionMs > 1_800_000`）、`138`、`165`、`245–247` | 位置必须真实前进；设备卡顿会失败（属红不属假绿，但易抖动） |
| 真实 5 秒发射窗 | `DataRepositoryObservationDeviceTest.kt:48`、`52` | `withTimeoutOrNull(5_000)` 等真实 Room 章节更新；超时后走健康对照 |
| Main 心跳窄窗 | `BookshelfDeletionRegressionDeviceTest.kt:99`（350ms）、`PlaybackTeardownRegressionDeviceTest.kt:167`（2s）、`WidgetRegressionDeviceTest.kt:181`、`212`（350ms） | 心跳窗口内调度延迟即误判 |
| 主线程 barrier 固定延时 | `AppLaunchRegressionDeviceTest.kt:98`（`postDelayed(1000)`） | 用固定 1s 代替 idle 同步 |
| 取消生效窄窗 | `PrefetchDavCancellationDeviceTest.kt:74`（100ms）、`86–87`（1 500ms/100ms） | 太窄会假红，太宽会假绿 |
| 服务器门 20 秒 | `WebDavBrowseTimingDeviceFixtures.kt:100`、`WebDavFolderTimingDeviceFixtures.kt:156`、`WebDavUiTimingDeviceFixtures.kt:204` | 门过期置 `timedOut=true`，测试用 `assertFalse(...timedOut)` 拒绝过期证据 |
| Compose `waitUntil(10_000)` | `WebDavBrowseTimingRegressionDeviceTest.kt:305–315`、`WebDavFolderTimingRegressionDeviceTest.kt:363–373`、`WebDavUiTimingRegressionDeviceTest.kt:309–319`、`WebDavCacheUsageRegressionDeviceTest.kt:97`、`125` | 10s 上限 |
| `MediaPlayer` 位置轮询 | `DataLegacyStateRegressionDeviceTest.kt:189–195` | `while (currentPosition <= pos+100) delay(25)` 配 5s |
| 固定 `delay` 代替条件等待 | `PlayerUiRegressionDeviceTest.kt:153`、`185`、`208`；`PlaybackPauseRewindRegressionDeviceTest.kt:145`；`SlowStreamingPlayerUiDeviceTest.kt:170`；`PlaybackRegressionDeviceTest.kt:138`、`318` | 语义上应在条件满足后立即继续 |
| JVM 侧真实墙钟 | `CloudDriveLogoutRegressionTest.kt:62`、`68`；`WebDavGroupedImportGateRegressionTest.kt:57`；`RemoteLibraryMutationProductionGraphIdentityTest.kt:158`；`features/.../SlowSafDeletionRegressionTest.kt:174` | 单元测试里用真实 `runBlocking` + 真实超时 |

## 设备夹具干预使 oracle 失去意义的清单

| 干预 | 位置 | 失去意义的结论 | 仍然成立的结论 |
| --- | --- | --- | --- |
| 反射清 `loadJob` 引用后再断言旧加载"正常完成" | `WebDavBrowseTimingDeviceFixtures.kt:158–168`、`WebDavFolderTimingDeviceFixtures.kt:243–253`，被 `WebDavBrowseTimingRegressionDeviceTest.kt:203`、`WebDavFolderTimingRegressionDeviceTest.kt:240` 使用 | "生产代码自身会阻止旧结果覆盖"——被断言的正常完成是测试保留下来的 | 真实 `up()` 推进 generation 后 UI 未被旧结果改写；真实取消路径（`ui05_cancelled*`）仍成立 |
| 反射把 `PlayerController._controller` 置为已完成 Deferred | `BookshelfSearchDeviceFixtures.kt:207`，被 `BookshelfSearchPlaybackRegressionDeviceTest.kt` 使用 | 任何 controller 握手、重连、失败重试结论 | 队列装配、`VoicePlayer` 选章、MediaSession 观测 |
| 反射合成 `hearShake()` | `SharedServicesStateDeviceFixtures.kt:314–319`，被 `SharedServicesStateDeviceTest.kt:107–135` 使用 | 真实摇晃检测/传感器采样 | 成功后必须注销、重复检测不累积注册 |
| 反射读 `mSensorListeners` 私有字段 | `SharedServicesStateDeviceFixtures.kt:338–350` | 字段名或实现变化即失效（当前 AOSP 可用） | 注册/注销计数 |
| 反射改 `AnnouncementChecker`/`UpdateChecker` 静态 `endpoints` | `SharedServicesHttpDeviceTest.kt:138–143`、`155–157` | 真实生产 endpoint 可达性 | 主站成功清空后不回落镜像、同日重建不丢更新（有 finally 还原） |
| `mockkStatic(Dispatchers)` 把 `Dispatchers.IO` 换成测试调度器 | `features/widget/WidgetRegressionTest.kt:184–185` | 真实 IO 线程行为 | RemoteViews 内容与可见性；`close()` 324 行 `rootGraph = Any()` 属跨测试污染风险 |
| 反射 `withScannerIoSlot` 直接调用 | `ScannerIoCancellationRegressionDeviceTest.kt:160–172` | 调用方（真实扫描路径）的取消传播 | 该 slot 自身的许可归还语义 |
| `Os.chmod` 去写位注入 IO 失败 | `ExtensionRegressionDeviceTest.kt:101–118` | 真实磁盘写满/权限模型 | 注入有效性由 sentinel `EACCES/EPERM` 先证明，结论较硬 |
| 包装 `BookContentDao.insertAll` 加门 | `DataRepositoryRegressionDeviceTest.kt:204–211`、`PartialDeviceEnvironment.kt:72–80` | 真实写入时序 | 写入内容与"零行更新不得发布缓存" |
| 手写历史 schema | `DataMigrationFixtures.kt:150–193` | 真实历史库结构 | 生产迁移链能在该 schema 上打开到 v61 |
| 有限门（3–6 秒）过期即失败 | `BookshelfValidationDocumentsProvider.java:189–193`、`BookshelfDeletionDocumentsProvider.kt:100`、`ScannerDeviceFixtures.kt:111` | 无（过期会显式失败） | 门内观测到的线程/UID/次数 |

## 发现项覆盖

范围内测试共触及 94 项发现中的 **93 项**。唯一未触及的是 **APP-02**（`scripts/new_module.main.kts` 新模块生成器）：其回归证据是宿主脚本执行（`docs/validation-2026-12-07/evidence/APP-02-host/`），不在 `features/`、`app/`、`navigation/` 的任何 `src/test` 或 `src/androidTest` 目录下，因此不属本报告范围。

## 无法判定的部分

1. `app/src/androidTest/kotlin/voice/app/ExtensionCrashRecoveryDeviceTest.kt`（EXT-02）：4 个方法构成两阶段跨进程协议，依赖外部控制器传入 `extCrashCaseId`/`extCrashRunLabel`/`extCrashImplementation`/`extCrashExpectedCheckpointSha256`/`extCrashExpectedOriginPid`，并且 `EXT02_waitBeforeV2RegistryCommitForExternalForceStop`（30–35）本身无断言、只能靠外部 force-stop 结束。静态阅读无法判断该组是否通过，也无法判断 `assertFreshProcessRecovery` 是否真的运行在新 PID。
2. `BookshelfRemoteMigrationFixtures.kt:111–122` 的 `NoSuchMethodException` 回退：静态无法确认设备上走的是 3 参还是 2 参 `RemoteUrlMigrationImpl` 构造，因此 `BookshelfRemoteMigrationDeviceTest`/`BookshelfRemoteMigrationBoundaryDeviceTest` 的"被测装配 == 生产装配"无法静态确认。
3. 反射私有字段/方法的所有夹具（`SharedServicesStateDeviceFixtures` 的 `mSensorListeners`、`WidgetDeviceFixtures` 的 `ActivityThread.getIntentBeingBroadcast`/`PendingResult.mFinished`/`mType`、`WebDavCacheUsageDeviceFixtures.discoverDatabaseOwner`、`PartialDeviceEnvironment` 的 `getCoroutineScope`）：这些在**当前**依赖版本上有效，静态无法保证在升级后仍命中；命中失败时多数会抛异常（红），但不能排除个别退化为空集合后仍通过。
4. 本批 6 个 MOD 文件的**删除行**未做语义影响分析（例如 `WebDavBrowseViewModelTest` 移除 `shelfFolderImporter` 构造参数后，原"导入书源"路径是否仍有覆盖）：只做了 diff 阅读，未运行测试确认无覆盖回退。
5. 所有 94 项发现的**闭环**不在本报告范围：本报告只回答"这些测试的 oracle 是否真实"，不回答"发现项是否已修复"，也不回答"修复是否在设备上通过"。

## 最严重的 3 个问题（含路径与行号）

1. **假绿：`AuditCacheIsolationDeviceTest.OL02_cacheRootIsNotAnAddressableBookDirectory`**
   `app/src/androidTest/kotlin/voice/app/AuditCacheIsolationDeviceTest.kt:61–67`。该用例在 `sourceExisted=false`（源目录未创建）时调用 `cache.clearBook("controlled-source", "..")`，随后断言 `rootSentinel` 仍存在。由于源目录本就不存在，删除路径很可能根本没进入，**无论 OL-02 的路径穿越守卫是否存在，该断言都会通过**。同文件 47–58 行建了真实 sibling，才是有意义的对照。应改为先创建源目录再删除。

2. **自证：`BookshelfDeletionLifecycleDeviceTest` 的 20 个用例断言的是测试夹具自身**
   `app/src/androidTest/kotlin/voice/app/BookshelfDeletionLifecycleDeviceTest.kt:53–58`、`148–151`、`206–208`、`229`。被测对象 `BookshelfDeletionDeviceLifecycle` 是 `app/src/androidTest/kotlin/voice/app/BookshelfDeletionDeviceLifecycle.kt` 里的测试夹具，不属生产代码。这些用例证明的是夹具状态机正确，**不能计入 BSH-06 的任何证据**；若台账把它们的通过当作 BSH-06 证据，即为把夹具自测当生产验证。

3. **自证：反射绕过取消后再断言"旧加载正常完成"**
   `app/src/androidTest/kotlin/voice/app/WebDavBrowseTimingDeviceFixtures.kt:158–168` 与 `WebDavFolderTimingDeviceFixtures.kt:243–253` 用反射把 VM 的 `loadJob` 置为 `null`，使旧加载不再被取消；随后 `WebDavBrowseTimingRegressionDeviceTest.kt:203`、`WebDavFolderTimingRegressionDeviceTest.kt:240` 断言该旧加载"正常完成、cause 为 null"。被断言的完成路径是测试自己保留的，因此**"生产代码会阻止旧结果覆盖新导航"这一结论无法由该组用例得出**。夹具在 `WebDavBrowseTimingDeviceFixtures.kt:189–193` 已自认 `deliveredStaleResultVerified=false`、`directVmCatchObserved=false`，台账不应把这些用例升级为"已证明"。

## 复现方式（只读）

```
python - <<'PY'
import zipfile, os, hashlib
z = zipfile.ZipFile(r".device-validation/review-fixes-20261207/workspace-baseline.zip")
base = set(i.filename for i in z.infolist() if not i.is_dir())
for d in ("features","app","navigation"):
    for dp,dns,fns in os.walk(d):
        dns[:] = [x for x in dns if x not in ("build",".gradle",".kotlin")]
        for fn in fns:
            p = os.path.join(dp,fn).replace("\\","/")
            if "/src/test/" not in p and "/src/androidTest/" not in p: continue
            if p not in base: print("NEW", p)
            elif hashlib.sha256(open(p,'rb').read()).hexdigest() != hashlib.sha256(z.read(p)).hexdigest(): print("MOD", p)
PY
```
