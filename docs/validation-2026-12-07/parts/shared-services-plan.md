# SHUI-01 / SHUI-03 / SV-01–04 严格验证与修复计划

原范围为 SHUI-01、SHUI-03、SV-01、SV-02；lead 在有效设备 02 批后明确移交 SV-03、SV-04 的 owning 生产。本轮以 workspace-baseline ZIP 与 [源码基线指纹](<../baseline-source.json>) 为准，保留已有用户修改。已读 [根约定](<../../../AGENTS.md>)、[架构](<../../architecture.md>)、[公共界面原发现](<../../code-review-2026-12-07/parts/shared-ui.md>) 和 [服务原发现](<../../code-review-2026-12-07/parts/services.md>)。SHUI-02、SHUI-04 的生产仍由其他 owner 处理；本代理不修改 matrix。

Gradle、ADB 与 MuMu 操作仅由 lead 执行。本代理先新增真实组件红测试，核读 lead 保存的旧实现真实日志并取得明确修复许可后才修改生产。共享 build、TestGraph、manifest 由 lead 处理；播放代理已释放 [PlaybackModule.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt>) 的 offload 范围给本代理，cloud 路由与 hlsForChapter 闭包保持移交时内容。专有设备类的原 13 方法 oracle 未改；必要参数接线变化详见后文。当前生产与测试源码已交 READY/FREEZE，等 lead 统一回归。

## SHUI-01：延迟真实 DataStore 首发与真实播放器消费者

专有设备测试文件为 `app/src/androidTest/kotlin/voice/app/SharedServicesStateDeviceTest.kt` 与 `SharedServicesStateDeviceFixtures.kt`。使用隔离包 `app.timbre.audiobook.validation`，每个测试创建独立临时文件和真实 DataStoreFactory；仅 serializer 首读由可取消 gate 延迟，持久内容为实际 FeatureFlagOverride map。真实 FeatureFlagFactory 在 gate 未开时启动 collector，随后直接调用真实 PlaybackModule.player，传入真实 OnlyAudioRenderersFactory、ExoPlayer、PositionUpdater、BookPlaylistSynchronizer、SkipIntroOutro、VolumeGain、DurationInconsistenciesUpdater 与 PlaybackIoPriorityUpdater；仓库/catalog/media-item-provider 从测试图拿当前生产实例。空队列不发起网络、不启动 PlaybackService，不触发 PB-01 销毁路径。

红测试要求首读 gate 开启、factory 已读到 true 之后，**同一真实 ExoPlayer 实例**的 TrackSelectionParameters.audioOffloadPreferences 已启用；旧版预期 factory=true、实际 player=disabled。反向覆盖用 persisted=false / remote=true，要求同一实例最终撤销 offload。健康对照为首值已加载后构造播放器、以及无本地覆盖的默认关闭值。不能只断言 factory 缓存最终变 true。结论限真实 provider 与 ExoPlayer 配置，不声称设备硬件实际进入 offload 或测量功耗。

lead 已为 SharedServicesStateDeviceTest 加 TestGraph.inject。实际注入 BookRepository、BookContentRepo、ChapterRepo、OnlinePlaybackCatalog、MediaItemProvider、CurrentBookResolver、BookmarkRepo、Analytics，共 8 个字段。scope、PlayStateManager、门禁、增益实例均在 fixture 内隔离；SV02 自建真实 PlayerController 并使用本地 currentBook=null DataStore，不注入共享 controller。finally release player/controller、cancel/join scopes。SHUI01 有效双红后，lead 授权且 playback 明确释放文件：provider 保留初始 get，再在既有 PlaybackScope 上订阅 flag.flow 的 value，distinctUntilChanged 后更新同一 ExoPlayer；false 同样撤销 offload。仅 provider 增加 scope 参数，fixture 唯一调用补 scope=scope，原四 oracle 不变。

## SHUI-03：Play 真实 Composable 的语义与回调

Free APK 不包含 Play 评价实现。本轮优先在 `features/review/play/src/test/kotlin/voice/features/review/AskForReviewDialogSemanticsTest.kt` 直接渲染内部真实 AskForReviewDialog，使用 Robolectric、MaterialTheme 与 Compose test rule，不复制控件、不改 product flavor。

预期语义为五个可辨识评分输入（英文 locale 的 1 star、2 stars 等）、明确可选择角色及选中状态，默认 5，选择 2 后状态改为 2，确认回调必须收到 2。健康对照直接定位现有非按钮点击输入，选 2 并确认，验证原始视觉点击/分数回调正常；拒绝按钮不得提交评分。记录实际语义树；Robolectric 语义验证不能标成 TalkBack 物理播报、MuMu Play 用户流程或 Play API 端到端。

`voice.library` 惯例已经提供 Android resources 和 testing-jvm。请 lead 在 review/play 构建文件增加两项已有目录依赖：`testImplementation(libs.compose.ui.testJunit)`、`debugImplementation(libs.compose.ui.testManifest)`。不需要向 free app 引入 review/play、不引入重复 DI，不修改生产 flavor。若必须另做设备语义测试，再另提方案，不暗中增加 app 依赖。

精确 Gradle 过滤（lead 执行）：

```text
:features:review:play:testDebugUnitTest --tests voice.features.review.AskForReviewDialogSemanticsTest
```

## SV-01：实际 SensorManager 注册与受控 Seismic 成功回调

在设备通过真实 ShakeDetectorImpl.detect() 启动真实 SensorManager/Seismic，断言实际加速度传感器可用，并从具体 SystemSensorManager.mSensorListeners 的增量取得本测试注册的真实 Seismic detector。反射访问 detector.listener 后受控调用 hearShake，不伪称物理摇晃。

红测试要求正常返回后增量注册数为零；连续三次成功后也必须为零。取消和超时是健康对照：cancelAndJoin 或 withTimeout 完成后都要求恢复到基线注册集合。finally 对本测试创建的所有 detector 显式 stop，并 unregisterListener，取消/等待所有任务与scope，验证不遗留注册；不触碰其他基线监听。日志保存硬件名称、开始/成功/取消/清理的注册增量和 elapsedRealtime，不报告真实功耗。

若 Android 12 隐藏字段访问被拦，lead 可仅为 instrumentation 命令加 `--no-hidden-api-checks`；不修改全局 hidden_api_policy。设施错误必须记为 inconclusive，不能记业务红。

## SV-02：真实 initializer 生命周期与同进程时区变化

设备 fixture 构造真实 AutoEnableSleepTimer，并真正调用 onAppStart(application)，再经真实 PlayStateManager.playStateFlow 发 Paused→Playing。使用真实文件 DataStore 保存 auto enabled 和 22:00–06:00；以 Clock.fixed 只固定瞬间并保留构造时旧 zone。通过进程范围 TimeZone.setDefault 在同一实例内模拟 UTC→Asia/Shanghai 与反向换区，finally 恢复原 TimeZone，不修改 MuMu 全局时区或广播设置。

使用真实 SleepTimerImpl、真实 PlayerController 与真实 CreateBookmarkAtCurrentPosition（注入的真实仓库/解析器）；独立 PlayStateManager 和长倒计时避免触发真实暂停/摇晃。以状态流及真实 prefs read 计数确认生命周期回调已被消费，不复制 shouldEnableSleepTimer/isTimeInRange 私有算法。验证 UTC15:00→上海23:00 应启用，旧版预计仍 disabled；上海23:00→UTC15:00 应不启用，旧版预计 enabled。健康对照同区23:00开启、15:00不启用，以及关闭自动开关。可配套生命周期组件 JVM 测试，但不能将其混写成设备系统时区广播端到端。

## 已提交的模块测试批次

- [AskForReviewDialogSemanticsTest.kt](<../../../features/review/play/src/test/kotlin/voice/features/review/AskForReviewDialogSemanticsTest.kt>)：4 个方法；lead 在隔离 round4-jvm-workspace 使用冻结生产运行，原始 [JUnit XML](<../../../.device-validation/review-fixes-20261207/round4-jvm-workspace/features/review/play/build/test-results/testDebugUnitTest/TEST-voice.features.review.AskForReviewDialogSemanticsTest.xml>) 为 tests=4、failures=2、errors=0。两条目标分别找不到 1 star 与 2 stars 的语义节点；视觉选择 2 星提交和拒绝不提交两个健康对照通过。主代理核可后授权 SHUI03 最小修复，本代理已修改真实控件，保留原四测试；修后同四项现已全部 PASS，详见下方归档绿色 XML。此结果限真实 Compose Robolectric 语义，不是 MuMu/TalkBack 或 Play API 端到端。
- [AutoEnableSleepTimerZoneRegressionTest.kt](<../../../core/sleeptimer/impl/src/test/kotlin/voice/core/sleeptimer/AutoEnableSleepTimerZoneRegressionTest.kt>)：4 个方法，经真实 onAppStart 与真实 PlayStateManager 流驱动同一 initializer；UTC→上海与反向换区为目标断言，同区夜间和关闭自动开关为健康对照。此批使用记录型 SleepTimer、既有 MemoryDataStore 以及 bookmark mock，属于 JVM 组件补证，不等同设备版的真实 SleepTimerImpl/DataStore。

```text
:core:sleeptimer:impl:testDebugUnitTest --tests voice.core.sleeptimer.AutoEnableSleepTimerZoneRegressionTest
```

本代理没有执行上述 Gradle 命令。SV02 首次批次未执行到测试：两处 listOf(TimedWithDefault) 与 MutableList<SleepTimerMode> 在 assertEquals 中推断失败，已仅补显式 listOf<SleepTimerMode>，未改 oracle。lead 随后在 round5 隔离旧生产上重跑，已亲读 [JUnit XML](<../../../.device-validation/review-fixes-20261207/logs/round5-isolated-old-production-ui-scanner-01-junit/core/sleeptimer/impl/testDebugUnitTest/TEST-voice.core.sleeptimer.AutoEnableSleepTimerZoneRegressionTest.xml>)：tests=4、failures=2、errors=0、skipped=0。`SV02_sameInitializerUsesNewNightTimeZoneOnTheNextPlay` 在 UTC15:00→上海23:00 后期望 `[TimedWithDefault]`、实际 `[]`；反向目标 `SV02_sameInitializerDoesNotEnableAtNewDayTimeZone` 期望累计 enable=1、实际=2。同区夜间与关闭自动开关两对照通过；没有 suppressed、缺桩或协程未收尾异常，stderr 仅 ByteBuddy 动态 agent 警告。此结果属于真实 initializer 生命周期 JVM 组件补证，尚非设备复现。

lead 在 round5-complete 归档后明确授权 SV02 owning 生产最小修复；[AutoEnableSleepTimer.kt](<../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/AutoEnableSleepTimer.kt>) 仅新增 `ZoneId` import，并将每次判断的 zone 从 `clock.zone` 改为 `ZoneId.systemDefault()`。保留 `clock.instant()`、条件、生命周期订阅与原四测试。后续有效设备 02 批也证实双向目标失败、三个对照通过；设备 fixture 使用真实 SleepTimerImpl 与文件 DataStore，边界仍为进程换区。已交 lead READY/FREEZE，等待相同过滤及相关既有测试绿色；不能提前标完成。SHUI01、SV01 已分别经 02、03 批有效红测后获准修复，见后文。

SHUI03 修复仅涉及 [AskForReviewDialog.kt](<../../../features/review/play/src/main/kotlin/voice/features/review/AskForReviewDialog.kt>)、[默认评分名称](<../../../features/review/play/src/main/res/values/review_rating.xml>)、[中文评分名称](<../../../features/review/play/src/main/res/values-zh-rCN/review_rating.xml>)：评分行 selectableGroup，每项 Role.RadioButton 与 star==selectedStars 的单一 selected，本地化 plural 名称；视觉填星仍为 star<=selectedStars。两新增 XML 结构与 %1$d 格式参数检查通过；已亲读 lead 回传的 [修后原四项 JUnit XML](<../../../.device-validation/review-fixes-20261207/logs/round5-frozen-fixed-core-data-review-search-01-junit/features/review/play/testDebugUnitTest/TEST-voice.features.review.AskForReviewDialogSemanticsTest.xml>)：tests=4、failures=0、errors=0、skipped=0，stderr 为空。语义树确认初始仅 5 stars 选中，选择 2 后仅 2 stars 选中、原 5 stars 取消；双目标与视觉提交/拒绝双对照全 PASS。SHUI03 已完成该组件范围红→绿闭环；不扩张为 TalkBack 或 Play API 端到端。

## 已提交的设备测试批次

[SharedServicesStateDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/SharedServicesStateDeviceTest.kt>) 与 [SharedServicesStateDeviceFixtures.kt](<../../../app/src/androidTest/kotlin/voice/app/SharedServicesStateDeviceFixtures.kt>) 共 13 个方法。统一日志 tag 为 `AuditSharedState`，每条含 pid 与 elapsedRealtime；不使用 HTTP server。

```text
voice.app.SharedServicesStateDeviceTest
```

该全类可在本轮 runner 加 instrumentation 进程专用 `--no-hidden-api-checks` 运行。若分批，按完整类名加以下单个 `#method` 精确过滤：

| 范围 | 目标业务断言（各 2） | 健康对照 |
| --- | --- | --- |
| SHUI01 | SHUI01_delayedPersistedTrueReconfiguresTheSameActualExoPlayer；SHUI01_delayedPersistedFalseRevokesRemoteTrueOnTheSameActualExoPlayer | controlSHUI01_loadedPersistedTrueConfiguresActualExoPlayer；controlSHUI01_noOverrideKeepsActualExoPlayerOffloadDisabled |
| SV01 | SV01_successfulControlledShakeUnregistersTheRealSensorListener；SV01_threeSuccessfulDetectionsDoNotAccumulateRealSensorRegistrations | controlSV01_repeatedCancellationUnregistersTheRealSensorListener；controlSV01_timeoutUnregistersTheRealSensorListener |
| SV02 | SV02_sameInitializerEnablesAfterProcessZoneChangesFromDayToNight；SV02_sameInitializerDoesNotEnableAfterProcessZoneChangesFromNightToDay | controlSV02_sameNightZoneEnablesActualTimerAfterLifecycleAndPlay；controlSV02_sameDayZoneDoesNotEnableActualTimer；controlSV02_disabledAutoPreferenceDoesNotEnableActualTimerAtNight |

SV02 实际 SleepTimerTracker 保持生产实现，Analytics 只加一层计数后委托给真实注入实例，以识别真实 enable 调用；不是伪造计时器状态。反射仅构造 internal tracker/timer、访问自有scope/controller以收尾，以及 SV01 观察真实传感器注册并受控调用 Listener。SHUI01 的真实 PlaybackModule.player 正常调用；本测试使用真实 DefaultMediaSourceFactory 空队列，不运行网络/解码分支。

## 分批 ready、证据与修复门槛

每批交 lead 精确类/方法过滤，不运行 Gradle/ADB。lead 回传原始 XML/日志后，先排除编译、缺依赖、隐藏 API 拒绝、无传感器、前置状态未达等设施失败，再判业务红。每条记录包括冻结生产文件 hash、APK hash、设备/进程、过滤、实际配置/注册/状态、健康对照与清理结果。生产修改必须有同输入旧版红证据和 lead 许可；修后重跑相同过滤及相关模块已有测试，由 lead 汇总。当前六项均已核读有效旧实现业务红并获授权落最小代码修改，全部源码 READY/FREEZE；SHUI03 原四项组件测试已完成红→绿，其余五项尚待修复后绿色回归。新 AvailableUpdateStore 等源码未编译前不计绿色。

## 有效设备 02 批与 SV01 专用 03 批

02 批的 [原始 instrumentation 日志](<../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-service-scanner-data-02.txt>)、[逐例结果](<../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-service-scanner-data-02.summary.json>) 与 [命令/APK 元数据](<../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-service-scanner-data-02.json>) 已核读。设备 serial 为 `127.0.0.1:7555`，仅操作隔离包；旧 app SHA256=`ce4cbe389984d426ceef0824cac9f1507a25841f60609625308de2bec95c69e2`，兼容旧图的测试 APK SHA256=`27fd5ca03f276227effd2a472dc7f45f12c2b1293d8aeac22505df0dc41d34e7`。该批真正进入测试，`noHiddenApiChecks=false`；01 批新版 DI 启动崩溃不计业务红。

| 范围 | 有效业务失败 | 健康对照 |
| --- | --- | --- |
| SHUI01 | 延迟 true 最终 offload mode 期望 1、实际 0；延迟 false 期望 0、实际 1；分别止于归档测试第 68、81 行业务断言 | eager persisted=true、无覆盖默认关闭两项 PASS |
| SV02 | 同一 initializer 与真实 timer，UTC→上海期望 enabled=true、实际 false；反向期望 false、实际 true；均止于归档测试第 211 行 | 同区夜间、同区白天、关闭自动开关三项 PASS |
| SV03 | 主站 200 空白后期望 null、实际 withdrawn-mirror-announcement，止于归档测试第 146 行 | 主站 503 后使用可用镜像 PASS |
| SV04 | 同目录文件 Store 重建 notifier 后，期望 `(9.9.9, synthetic release)`、实际 `(null, null)`，止于归档测试第 101 行 | 已忽略版本仍保留设置入口且无 prompt PASS |

02 批 SV01 四项均止于 `mSensorListeners field unavailable` 前置设施检查，因此该批 SV01 不构成业务证据。lead 随后使用完全相同两个 APK，仅在 instrumentation 命令添加 `--no-hidden-api-checks`，精确重跑该四项。已核读 03 批 [原始日志](<../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-sv01-hidden-api-03.txt>)、[逐例结果](<../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-sv01-hidden-api-03.summary.json>) 和 [命令/APK 元数据](<../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-sv01-hidden-api-03.json>)：tests=4、failures=2；成功完成后注册增量期望 0、实际 1，三次成功期望 `[0,0,0]`、实际 `[1,2,3]`；超时与三次取消对照 PASS。前置反射、真实注册、受控回调均已通过；fixture finally 的剩余监听检查未引入额外失败。本轮不修改设备全局 hidden API 设置，不声称物理摇晃或功耗测量。

lead 据此正式授权 SV01 最小修复；[ShakeDetectorImpl.kt](<../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/ShakeDetectorImpl.kt>) 将同一个 detector 的生命周期包在 `try/finally` 内，成功、取消和超时退出统一 `stop()`，原监听判断、注册调用与采样率保留。取消/超时四个原 oracle 必须在新生产上同组回归。

## SV03 / SV04 的移交与实现

lead 已明确独占移交实际 owning 文件给本代理；准确路径是 [AnnouncementChecker.kt](<../../../core/update/src/main/kotlin/voice/core/update/AnnouncementChecker.kt>) 与 [UpdateNotifier.kt](<../../../core/update/src/main/kotlin/voice/core/update/UpdateNotifier.kt>)。本代理未修改 UpdateChecker 的解析、端点、发布版本、依赖或构建文件。

SV03 让私有 fetch 返回成功的原始 String，非 200 抛请求失败交回退处理；current 取得首个成功 body 后立即 normalize 并返回。因此成功空白正常返回 null，失败主站仍继续镜像；原 normalize 单元测试契约保留。同步更新了原先声称镜像缓存无害的过时说明。

SV04 在 owning update 模块新增 [AvailableUpdateStore.kt](<../../../core/update/src/main/kotlin/voice/core/update/AvailableUpdateStore.kt>)：AppScope 的独立 `DataStore<UpdateAvailable?>`、qualifier 与真实 JSON serializer，默认路径为 `datastore/availableUpdate`。UpdateAvailable 增加 Serializable；每次检查在每日节流前恢复版本与说明并比较当前安装版，安装版已追上则清除缓存。新请求成功时持久化可用版本；同日组件重建直接恢复设置入口，不再请求或重复自动弹窗。原日期与 dismissed Store 保留；刷新失败保留已有可用入口。本模块已有 datastore、serialization、Metro 插件与依赖足够，无 build 或共享数据模块改动。

[SharedServicesHttpDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/SharedServicesHttpDeviceTest.kt>) 的原六个方法与全部断言保留，包括同日重建后仅允许一次 HTTP 请求。必要接线只是在两个 UpdateNotifier 构造调用增加同目录独立缓存 DataStore，使用反射取得真实生产 serializer；新增缓存 helper 使用与其他测试 Store 相同的自有 scope，finally 一并取消/join。此设备证据通过真实 HTTP 和文件 Store 直接调用真实检查方法，模拟组件重建，不等同于 Android 强杀再启动或线上发布端到端。

补充 [UpdateNotifierCacheTest.kt](<../../../core/update/src/test/kotlin/voice/core/update/UpdateNotifierCacheTest.kt>) 三项修复后保护测试：真实 `onAppStarted` 与测试调度器驱动，同日缓存恢复无请求/无 prompt、安装版追上后清除缓存、次日请求失败仍保留设置入口。此补充使用模块本地 MemoryDataStore 与 mocked UpdateChecker，不计作旧实现红证据或真实 HTTP 证据。

## baseline27 到新测试 APK 的接口接线差异

- [SharedServicesStateDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/SharedServicesStateDeviceTest.kt>) 原 13 方法未改；[设备 fixture](<../../../app/src/androidTest/kotlin/voice/app/SharedServicesStateDeviceFixtures.kt>) 唯一新改动是在 PlaybackModule.player 调用增加 `scope=scope`，接收新 provider 的 PlaybackScope 参数，保持释放自有 scope。
- [HTTP 设备测试](<../../../app/src/androidTest/kotlin/voice/app/SharedServicesHttpDeviceTest.kt>) 为新缓存依赖增加类型 import、两个构造参数与真实缓存文件 helper。旧测试 APK 27fd 与旧 app ce4 的红证据保持原归档；新版必须重编 test/app，不能再把新版构造接口混装到旧 app。
- SHUI03 原四个模块测试、SV02 原四个模块测试、state13 与 HTTP6 的 oracle 均保持原内容。SHUI04 两项生产继续归 lead，本代理仅保留该共享类的两个方法。

## 已交 lead 的固定源码指纹

以下为 SHA256；cloud/HLS 等他人改动保持移交时内容，指纹代表整份当前文件，不能将相对 Git HEAD 的所有差异归本代理。

| 文件 | SHA256 |
| --- | --- |
| [PlaybackModule.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt>) | `E634016B709F50B3F2D5053F355AB8835FED711DE7BEC1206593A8E8CDAE4AE4` |
| [ShakeDetectorImpl.kt](<../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/ShakeDetectorImpl.kt>) | `9D2D7F98B439CCBD413E456FF229520DDFF4FA0A3E5CD203414177387734E85A` |
| [AutoEnableSleepTimer.kt](<../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/AutoEnableSleepTimer.kt>) | `AC8E573F28EA7863AED702F014E294F15D1F6770F8DB788C817822A7872F638D` |
| [AnnouncementChecker.kt](<../../../core/update/src/main/kotlin/voice/core/update/AnnouncementChecker.kt>) | `28AD1AD3C7D86974EE9DEF2E7923E227DD31DF8673067E895A1338EE3E9E33CE` |
| [UpdateNotifier.kt](<../../../core/update/src/main/kotlin/voice/core/update/UpdateNotifier.kt>) | `94BEB9357640DA88C73FEDA8ADA9EF2B698A261E729F11B89163C00690F1C771` |
| [AvailableUpdateStore.kt](<../../../core/update/src/main/kotlin/voice/core/update/AvailableUpdateStore.kt>) | `1BDBDBA72C0FDC350ADB9491C681BBE467A347C910E02BD25FA5D79201A9C056` |
| [设备 fixture](<../../../app/src/androidTest/kotlin/voice/app/SharedServicesStateDeviceFixtures.kt>) | `71BE20BEABA1C68CD8FB1C1EB9D38AB84315D933B90BBDE3BCEDB4A619E59B4B` |
| [HTTP 设备测试](<../../../app/src/androidTest/kotlin/voice/app/SharedServicesHttpDeviceTest.kt>) | `4631B6758D6FDC36BB3B8C7225F2A6E32AE12D6AD148E8438A4A811A79F2FD39` |
| [缓存补充单测](<../../../core/update/src/test/kotlin/voice/core/update/UpdateNotifierCacheTest.kt>) | `9BB960DEF5F47CC6F1C5236259C949B65C94E1B008F6ED5038BA429C2EBD21F0` |

除前述 Play4 与 sleep4 的精确过滤外，请 lead 运行 update 模块全组，包含既有 parse/normalize 与新增三项缓存测试；设备原 state13 加 HTTP6 同组回归，SV01 使用进程专用参数。更广相关既有测试由 lead 统一安排，未绿前本代理仅报告代码已固定。

```text
:core:update:testDebugUnitTest
voice.app.SharedServicesStateDeviceTest
voice.app.SharedServicesHttpDeviceTest
```
