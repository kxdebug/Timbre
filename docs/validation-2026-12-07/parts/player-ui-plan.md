# PUI-01—PUI-07 验证方案与证据边界

日期：2026-12-07。Gradle、ADB、MuMu由lead执行；playback代理负责PUI01/02/06/07测试、证据复核和获准的最小修复，PUI03–05 widget交backup。基线引用 [baseline-source.json](../baseline-source.json) 的943文件SHA-256，不能只用HEAD代替原有未提交源码。所有设备入口先断言隔离包 `app.timbre.audiobook.validation`。旧生产宿主PUI5例已取得3目标红/2健康PASS，对应PUI02/PUI07两个finding；旧APK设备PUI5例为4目标红/1健康PASS，对应PUI01/PUI06/PUI07。已到达业务oracle后才按lead许可修复；当前生产/JVM已冻结，round6 focused09的feature宿主已实际28/28 PASS（BookPlayVM23含9seek，原PUI回归5），固定app设备同输入回归仍待执行。

## 优先验证真实 ViewModel 消费者

### PUI-01：拖动跨章

设备优先用真实 MainActivity/导航、真实 Room、PlaybackService 与标准 Compose 手势。准备两章同长 WAV，A 接近末尾；在生产 slider 上 down/move 后保持指针，等待真实 controller 自然进入 B，确认 B 仍在开头，再 up。记录拖动前/换章后/松手后 mediaId、position 和 elapsedRealtime。松手可以取消过期手势，或明确绑定原 A；不能把旧手势的20%时间应用到 B。没有实际按住指针、没有确认真实换章，就不计该项复现。

宿主机制若补充，必须运行实际SliderRow与ViewModel并使仓库flow在手势期间换章；只在更新当前书后调用单次seek不能单独证明UI缺陷。现已有同pointer真实设备业务红，获准最小修复新增显示时的PlaybackSeekTarget（book/章/markStart）：横竖屏Slider subtree以其为key，父级rememberUpdatedState丢弃旧身份回调；屏幕callback把捕获身份交给VM。[BookPlayViewModel.kt](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt) 在加载元数据后先要求书ID与现有 CurrentBookStore 仍匹配目标，再读取未按书过滤的 livePlaybackState。live存在时核对书/章/非负位置及该位置对应的markStart；不存在时要求已加载书的当前章与当前markStart仍匹配，保留原有冷播放prepare+seek。最后始终使用捕获的chapterId与markStart，target=null旧路径保留。不引入公共API、构造参数或DI。

[BookPlayViewModelTest.kt](../../../features/playbackScreen/src/test/kotlin/voice/features/playbackScreen/BookPlayViewModelTest.kt) 的原4例保持跨章拒绝、跨mark拒绝、匹配paused seek及元数据挂起期间跨章的原断言，只将mock改为未过滤live读取；另加5例：cold匹配允许、metadata挂起期间selected换书拒绝、loaded章变化拒绝、loadedmark变化拒绝及另一书live拒绝。共9例针对VM保护，已在 [focused09的BookPlayVM XML](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-playback-focused-09-junit/features/playbackScreen/testDebugUnitTest/TEST-voice.features.playbackScreen.BookPlayViewModelTest.xml) 随该类23/23实际PASS；XML已逐例回读，9个seek方法均存在且无failure/error/skipped。宿主绿色不能替代原同pointer设备输入复测。

### PUI-02：在线缓冲的播放意图

宿主用真实 BookPlayViewModel、Molecule 状态流，输入非空 live snapshot：`isPlaying=false`、manager Playing、buffering=true、resolvingBooks为空。分别验证主按钮仍表示可暂停，以及超过700ms后等待环出现；另有 paused+buffering 健康对照。受控输入不等于设备网络复现。

设备用真实在线目录/API与慢速媒体，确认真实controller playWhenReady=true、缓冲未实际推进、URL解析已结束。已实现 [SlowStreamingPlayerUiDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/SlowStreamingPlayerUiDeviceTest.kt)：真实PlaybackService/生产public BookPlayScreen置于Compose host，未走MainActivity导航；服务器把真实WAV媒体的响应头gate保持关闭。首轮 [round6旧版raw](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-hls-rewind-buffering-03.txt) 到达第173行缺“暂停”无障碍节点业务断言；先前媒体HTTP已到达、非空BUFFERING、playWhenReady=true、manager Playing/buffering=true、实际isPlaying=false及resolving为空的前置均通过，并等待900ms。该缺暂停按钮为有效设备业务红；后续等待环断言和真实点击没有执行，不能记为已在设备确认。宿主等待环目标红另有独立证据。修复使用manager Playing表示请求播放意图；实际controller.isPlaying继续控制进度采样。固定版须同一入口补验按钮、等待环及点击后intent清除。

### PUI-07：书签时刻落后

宿主用真实 CurrentBookResolver、真实 BookPlayViewModel；持久书10s、positionFlow及controller live12s、实验flag=false。先断言真实 viewState 显示12s，再调用快速书签，检查送给 BookmarkRepo 的快照。flag=true覆盖为健康对照；若补 BookmarkViewModel，同样用真实resolver、consumer与记录型repo。

设备用实际 Room/控制器/书签仓库和生产 ViewModel；先建立真实本地媒体，再构造可观察的持久化10s与最新位置12s窗口，确认 controller/viewState 的前置。快速书签后读实际新行并记录点击时chapter/position、保存时间。人为设置确定性窗口属于受控设备机制；自然播放中命中节流窗口可另记原版用户流程，不能混用两个结论。

## Widget 与 IME

### PUI-03：RemoteViews reapply

通过生产 WidgetUpdater 生成 absent/present 两份真实 RemoteViews，将 absent.apply 得到的 View 保存，再对同一个 View 调 present.reapply。常规布局要求 playPause、progress、elapsed、total、rewind、fastForward恢复VISIBLE；compact至少playPause/progress恢复。present首次apply是健康对照。系统 widget transport可在宿主用受控 AppWidgetManager 捕获实际 RemoteViews，但不能伪造 RemoteViews 本身，也不能只断言构造次数。设备若能用 AppWidgetHost 实际绑定provider，则优先保留host实例并观察真实更新。

### PUI-04：暂停同章 seek 触发

真实 TriggerWidgetOnChange + 真实 WidgetUpdater；以仓库flow初始同书同章60s、manager Paused启动，等实际首份RemoteViews提交并断言进度。仅把同章位置改300s，保持paused，检查新的RemoteViews与实际进度。append/换章和play/pause是正常触发对照。断言既要证明仓库新值已发出，也要证明实际更新未发生；不能仅观察测试mock被调用次数。

设备路径以真实 Room paused seek和实际widget host为准；无host时用生产触发器驱动实际RemoteViews的受控观察，只记机制。

### PUI-05：广播归属

宿主真实 BaseWidgetProvider.onReceive + 真实 WidgetUpdater，只有Store读取gate受控。给receiver有效APPWIDGET_UPDATE输入，确认渲染已进入gate而onReceive返回，再检查ShadowBroadcastReceiver.wentAsync及释放gate后的RemoteViews提交。异步任务的实际工作必须仍被PendingResult拥有。这样可证明广播归属缺口，不能证明Android系统已经回收了进程。

设备要称生命周期影响必须真实冷进程、真实广播、receiver返回/更新提交事件与外部回收证据。仅主动force-stop不能作为系统竞态复现，也不能把无PendingResult的静态观察叫“必现进程被杀”。若做受控ordered-broadcast+store gate，必须单独记录测试图/桥的介入。

### PUI-06：真实 Compose IME

通过public BookmarkScreen和真实MainActivity导航进入生产添加对话框；使用Compose文本输入及 `performImeAction`，不直接调用保存callback。先确认输入控件存在、IME提交后实际BookmarkRepo新增一行，再检查对话框消失；重复Done/确认不能再新增第二条。确认按钮是健康对照。需要的Compose测试依赖已在app；不为测试把internal对话框改public。

## 已核验证据与交付状态

[PlayerUiViewModelRegressionTest.kt](../../../features/playbackScreen/src/test/kotlin/voice/features/playbackScreen/PlayerUiViewModelRegressionTest.kt) 原5方法输入/oracle冻结。旧生产 [round5 XML](../../../.device-validation/review-fixes-20261207/logs/round5-isolated-old-production-ui-scanner-01-junit/features/playbackScreen/testDebugUnitTest/TEST-voice.features.playbackScreen.PlayerUiViewModelRegressionTest.xml) 已逐例核验：3目标红/2健康PASS，不能计为3个独立finding。PUI02在非空live snapshot、actual isPlaying=false而manager Playing时按钮错误；buffering前置与推进800ms通过后loading仍false。PUI07屏幕12s但快速书签送入repo为10000ms。paused buffering与实验flag=true为健康对照。三处无用Unit仅为先前编译设施修正，不改变业务输入/oracle。固定版 [focused09原5方法XML](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-playback-focused-09-junit/features/playbackScreen/testDebugUnitTest/TEST-voice.features.playbackScreen.PlayerUiViewModelRegressionTest.xml) 已逐例核验5/5 PASS：PUI02暂停动作与等待环、PUI07屏幕最新位置快速书签均回归通过，两健康控制保持PASS；与BookPlayVM23合计28。

[PlayerUiDeviceFixtures.kt](../../../app/src/androidTest/kotlin/voice/app/PlayerUiDeviceFixtures.kt) 与 [PlayerUiRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/PlayerUiRegressionDeviceTest.kt) 的原5方法也保持冻结。使用真实DI、Room、MediaSession和public BookPlayScreen/BookmarkScreen的Compose host；没有走MainActivity导航全流程。旧APK [round5原始日志](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-playback-ui-01.txt) 与 [逐方法汇总](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-playback-ui-01.summary.json) 已核验4目标红/1健康PASS：

| 场景 | 实际前置与结果 | 证据边界 |
| --- | --- | --- |
| PUI01同pointer跨章 | 按住时A=57033ms，真实进入B=55ms；松手后B=12836ms | 有效设备目标红；旧A手势污染B。新key/旧回调/live身份guard待同输入固定版。 |
| PUI06 IME保存关闭 | 实际书签已插入，IME后输入框仍存在 | 有效目标红，确认按钮单独关闭为健康PASS。 |
| PUI06重复确认 | 同一对话框IME后再确认，累计2条 | 同一finding的重复提交后果；修复共用带submitted guard的submit并dismiss一次。 |
| PUI07快速书签 | Room10s、positionFlow/controller/屏幕12s前置通过，最终实际新书签10000ms | 有效目标红；人为确定性窗口属于受控设备机制。 |

本批加PB03/04/06共8方法为7红/1健康PASS，不能表述为“8红”。原app SHA-256 `ce4cbe389984d426ceef0824cac9f1507a25841f60609625308de2bec95c69e2`，仪器 `27fd5ca03f276227effd2a472dc7f45f12c2b1293d8aeac22505df0dc41d34e7`。

PUI02新增真实网络入口已由lead完成r5b兼容仪器build02，元数据 [构建记录](../../../.device-validation/review-fixes-20261207/logs/device-round6-compatible-provider-playback-build-02.json) exitCode=0。[round6设备03元数据](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-hls-rewind-buffering-03.json) 确认app仍旧ce4，仪器为 `e80eb0bc74f086ee37f54b96f577bf69d8c39a1b06aab8a3cb946b4e987fdeff`；该次5方法中只有PUI02到达缺暂停按钮的业务红，PB02/PB05四例的session ID冲突均为设施前置失败。随后仅给两个standalone fixture追加唯一pb02/pb05-UUID后，[设备05原始结果](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-system-options-hls-rewind-05.txt) 已取得PB02两业务红、PB05一业务红/一健康PASS，原oracle未动；不能再把这四项当前状态写成待越过ID前置。该后续批未重跑PUI02，PUI02仍按上文只记缺暂停按钮已复现，等待环和点击待固定版同输入验证。

PUI07获准修复新增 [CurrentBookResolver.kt](../../../core/playback/src/main/kotlin/voice/core/playback/CurrentBookResolver.kt) 的bookAtPlaybackPosition：先捕获live，加载元数据后核对book/章/非负位置；保持普通book/currentBook及实验flag契约。快速书签与 [BookmarkViewModel.kt](../../../features/bookmark/src/main/kotlin/voice/features/bookmark/BookmarkViewModel.kt) 的addBookmark共用此快照；[BookmarkPositionSnapshotRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/BookmarkPositionSnapshotRegressionTest.kt) 6例覆盖有效live、错书、失效章、缺live、负位置与元数据挂起期间保持点击时12s，在 [round6主源码XML](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-contracts-playback-02-junit/core/playback/testDebugUnitTest/TEST-voice.core.playback.BookmarkPositionSnapshotRegressionTest.xml) 已实际6/6 PASS；同批CurrentBookResolver原3例也PASS。它们属于播放25例绿的一部分，不等于PUI01新cold guard或PUI设备已通过。

PUI01/02/06/07生产已静态review并交lead冻结。本轮PUI01补入冷路径后，[BookPlayViewModel.kt](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt) 与 [BookPlayViewModelTest.kt](../../../features/playbackScreen/src/test/kotlin/voice/features/playbackScreen/BookPlayViewModelTest.kt) 重新固定；原4live guard断言保留，加5边界。seek guard还依赖先前已冻结的 [BookPlayViewState.kt](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewState.kt)、[BookPlayController.kt](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayController.kt)、[BookPlayContent.kt](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/view/BookPlayContent.kt)。IME共用提交仍位于 [AddBookmarkDialog.kt](../../../features/bookmark/src/main/kotlin/voice/features/bookmark/dialogs/AddBookmarkDialog.kt)。core快照6+resolver3已绿；当前PUI feature宿主23+5=28/28实际PASS，设备固定版仍待同输入执行。PUI03–05 widget专有测试由backup负责，不在此计为通过。

lead已通过 `:features:playbackScreen:testDebugUnitTest --tests 'voice.features.playbackScreen.PlayerUiViewModelRegressionTest' --tests 'voice.features.playbackScreen.BookPlayViewModelTest'` 取得28/28，另在corecontracts02以 `:core:playback:testDebugUnitTest --tests 'voice.core.playback.BookmarkPositionSnapshotRegressionTest' --tests 'voice.core.playback.CurrentBookResolverTest'` 取得6+3 PASS。接下来设备继续用原5方法及新增慢网络入口，构建隔离applicationId为 `app.timbre.audiobook.validation`。本代理未执行Gradle、ADB、MuMu；共享TestGraph、manifest、build及全部运行仅由lead维护。

