# PB-01—PB-09 基线验证方案

日期：2026-12-07。Gradle、ADB、MuMu 只由 lead 执行；播放代理负责本方案、播放专有宿主和设备测试，以及获准的最小播放修复。当前许可为 OL10/12 播放配套、PB01/02/03/04/05/06/07/08、BSH07 显式选章必要交接及 PUI01/02/06/07；PB09 catalog 由 online 负责。PB01 在 round6 取得真实服务销毁、SQLite 新提交、Main 阻塞栈/排队 continuation 和心跳停止的四联设备证据后，已获准生产修复。round5 新旧版对照中，PB03/04/06 与 PUI01/06 在旧 APK 到达有效业务断言后才获准修复；本代理已核验其原始仪器日志和测试前置。所有设备执行仍由 lead 完成，本代理只读核验。任何未执行或前置失败都不记业务红。r5f 的11例与 round6-main-fixed-contracts-playback-02 的播放25例各有固定输入和 XML；均不包含本轮 PB01 新 release 与 PUI01 冷播放调整，不能表述为整个播放模块通过。

基线以 [baseline-source.json](../baseline-source.json) 的文件 SHA-256 清单为准，不以 Git HEAD 单独代替有未提交改动的工作区快照。清单记载 HEAD `e1734d4d8a812eaa28c5c3ae63a3e73e4aebd4dd`；主代理另保存源码归档。设备为主代理指定的 MuMu `127.0.0.1:7555`、Android 12；包名 `app.timbre.audiobook.validation`。APK 构建/安装成功与 APK hash 由主代理补入取证记录，本方案不先行宣称成功。

## 证据与用例的共同约定

每项分别记录四个状态：针对性测试是否执行、旧实现是否按预期失败、MuMu 是否满足触发前提并复现、修复后同一输入是否通过。单元测试失败不能替代设备复现；“时间到了”“没听到声音”或截图单独不足以证明源码根因。

记录至少包括 case ID、冻结源码/APK hash、测试/设备时间、前置状态、命令执行者、测试 XML/日志路径、期望/实际、对照组、后续修复版本。设备事件尽量使用 elapsedRealtime/单调时钟并给源端请求一个 caseId；声音可用章节标记音辅助，但结论以 MediaSession 时间轴、实际 HTTP 请求和持久化结果为主。

所有后台等待都有上限并独立收尾。PB-01 不在当前仪器进程用 `runOnMainSync { service.onDestroy() }` 无限等待；被测进程卡住时，由宿主/外部观察者完成证据保存并结束目标进程。不能通过 force-stop 触发后再声称 onDestroy 执行，因为 force-stop 通常直接杀进程。

当前 [VoiceJUnitRunner.kt](../../../app/src/androidTest/kotlin/voice/app/VoiceJUnitRunner.kt) 替换为 [TestApp.kt](../../../app/src/androidTest/kotlin/voice/app/TestApp.kt)，[TestGraph.kt](../../../app/src/androidTest/kotlin/voice/app/TestGraph.kt) 没有显示替换 Room/dispatcher 的 provider；仍需在仪器测试记录实际实例类型。现有 [SleepTimerIntegrationTest.kt](../../../app/src/androidTest/kotlin/voice/app/SleepTimerIntegrationTest.kt) 可借用注入与媒体 asset，但不能把它无限等待的写法沿用到死锁用例。

现有 [mock_source.py](../../../.device-validation/repro/mock_source.py) 的 API schema 可参考；它的历史结果不作为本次证据。旧 [setup_repro.py](../../../.device-validation/repro/setup_repro.py) 硬编码正式包和旧 serial，还包含删除缓存，不能直接执行。此次 fixture 只针对隔离包，配置/缓存重置由主代理在确认目标后执行。

## PB-01：服务释放与主线程恢复依赖

**核心位置：**[PlaybackService.kt:59](../../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt#L59)、[PositionUpdater.kt:126](../../../core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L126)。

**针对性运行测试：**已新增独立 [PlaybackServiceReleaseMechanismTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/session/PlaybackServiceReleaseMechanismTest.kt)，原版 round4 已执行2方法，见末尾 XML 逐例表；不匹配普通 `*Playback*RegressionTest` 过滤。保留生产私有 release、真实 PositionUpdater，以及即时单线程 dispatcher；仓库 fake 把持久化 body 放到独立后台 gate。被测 release 在 daemon 单线程执行，测试线程充当 watchdog，后台 body 完成后要求同队列 heartbeat 可在 2 秒内继续、快照位置保存、player/session release 各一次。原版实际后台 body 已完成，但 release 和 heartbeat 被主队列恢复依赖阻塞，且有 PlaybackService/runBlocking 源帧；同步持久化健康对照PASS。该红例在 round4 另有测试 worker 退出失败的 suppressed 断言。经 lead 单独许可，仅修测试 cleanup：机制断言结束后设置 draining 并运行排队 resume，释放 NonCancellable 等待；业务 oracle 与生产 release 未动。round5 旧生产新 XML 已逐例核验，结果为1清洁受控机制红/1健康 PASS，未附 suppressed、awaitTermination 或 RejectedExecutionException。此项仍属于受控 JVM 动态机制，不能替代 Android 服务生命周期/Room 复现。

**MuMu 实际服务路径：**使用真实应用图、Room、Dispatchers.Main.immediate 和真实 PlaybackService；准备有效本地 chapter media ID、非 live、有待保存位置。观察者放在目标进程外，或仪器后台线程向外持续发送心跳。先通过正常 MediaController play/seek 形成队列；销毁前释放所有绑定的 controller，确认冷启动 warmer、探针和 UI 均不再持有 service bind，再正常请求停止非前台服务。`stopService` 在仍有绑定时不等于已 onDestroy，不能据此判失败。请求销毁之后不得等待主线程同步调用来判定是否完成。

如需要确定性让 Room 挂起，使用仅测试图的仓库委托/单独进程 fixture：delegate 仍执行真实 Room，先发送 `persist-entered`，后台完成后发送 `persist-body-done`，不修改 production release。这样的结果写“受控设备机制复现”，与未修改 baseline APK 的用户路径分开。

**确认所需四联证据：**真实 onDestroy/release 入口已到达；后台写入已完成或锁释放事件已发生；主线程 stack 为 runBlocking 等待且队列 continuation 无法运行；主 heartbeat 停止，后续 player/session release 未发生。外部 watchdog 在 3–5 秒取两次栈，必要时由主代理取 SIGQUIT/ANR 日志。只看到“超时”记为 inconclusive。

旧设备方法由 lead 回传 PASS（0.583s），但 prepare 后尚未断言活动媒体，且销毁前已 stop，不能确认或推翻该链。新增独立 [PlaybackTeardownRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/PlaybackTeardownRegressionDeviceTest.kt) 1 方法：先确认真实 READY/playing/currentItem/currentBook，暂停后以独立只读 SQLite 取得连续800ms相同的完整章/位置/lastPlayedAt，保留非空媒体后释放测试 controller 并 stopService；随后等待销毁后的新提交，再 post Main 心跳并采真实 Main stack 与 Looper.dump。首次仅稳定行前置失败；经授权将稳定检查改为有界5秒每50ms读取后，[round6独立设备结果](../../../.device-validation/review-fixes-20261207/device-round6-baseline-stable-teardown-04/run.json) 已取得有效业务红，watchdogTriggered=false。所用 app 为 `ce4cbe389984d426ceef0824cac9f1507a25841f60609625308de2bec95c69e2`，test 为 `e80eb0bc74f086ee37f54b96f577bf69d8c39a1b06aab8a3cb946b4e987fdeff`。[43行四联日志](../../../.device-validation/review-fixes-20261207/logs/round6-stable-teardown-four-links-01.txt) 显示真实 playing→paused，销毁前 READY 非空队列位置5000ms，stopService被接受；独立 SQLite 的 lastPlayedAt 从 `2026-12-07T02:47:02.506Z` 变为 `2026-12-07T02:47:03.377Z` 且位置仍5000ms；2秒后 Main heartbeat未执行，栈包含旧 release:59→onDestroy:73→runBlocking，Looper排着 CancellableContinuationImpl、JobSupport$AwaitContinuation 与 DispatchedContinuation。该结果未替换生产 Room 或 dispatcher，不能再记为仅机制红或缺设备前置。

**本轮获准修复，宿主8/8与增强设备同输入已PASS：**[PlaybackService.kt](../../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt) 创建 `CoroutineScope(scope.coroutineContext.minusKey(Job))`，保留原 PlaybackScope 的 Main.immediate dispatcher，并由CoroutineScope工厂补独立父Job；service字段持有该scope。以 `launch(UNDISPATCHED)` 先进入真实PositionUpdater快照/flush，首次挂起后让release/onDestroy返回；保存完成或失败之后，finally逐项尝试updater、player、session释放，再取消playback scope与独立teardown scope并清理字段。重复release只进入一次；字段在launch前赋值，同步完成时也由finally清空。持久化异常、CancellationException及单项资源清理异常不会跳过后续清理，不改PositionUpdater API/DI。首次focused07因 `launch(NonCancellable)` 专门overload被deprecated+Werror拒绝，尚未执行PB01测试；该实现已改为上述显式独立scope，未关闭Werror或抑制诊断。随后focused09生产编译已通过，但新teardown测试99/100两处Unit的 `val _` 被Werror拒绝，core PB01尚未执行；已只删除这两处绑定并重新交lead冻结。该次feature部分实际28/28 PASS，包含PUI01的9个seek guard，不能将命令整体exit=1误记成feature未执行。

另增 [PlaybackServiceTeardownRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/session/PlaybackServiceTeardownRegressionTest.kt) 6个受控JVM用例：持久化挂起期间同dispatcher继续处理工作、flush完成后才释放、父scope取消仍完成、重复release只提交一次、持久化失败/取消后清理，以及updater/player/session释放均抛错仍完成后续尝试和scope取消（前两项在同一方法）。原机制类2例源码及业务oracle完全不动，须原样回归；新6例不能代替上述原设备方法回归。

**对照：**空队列销毁正常；非主线程触发纯持久化可完成；不阻塞 main 的异步 flush 可完成。修复后要求快照位置真正落盘后资源释放且进程仍响应，不允许用跳过保存让测试变绿。

## PB-02：HLS late rebuild/刷新后数据源身份丢失

**核心位置：**[OnlineHlsMediaSourceFactory.kt:55](../../../core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsMediaSourceFactory.kt#L55)。

**红测试：**把真实 `hlsMediaItem` 的转换产物重新交回生产工厂，区分专用 HLS factory 与默认 factory 返回的 source。原始 online 项正常走专用链；late rebuild 与 expired-refresh 的 HTTP URI 项也应保留同一在线来源的专用链，旧版预期选到默认 factory。除 factory 选择外必须保留 media ID、clip 和 start position。

**设备 fixture：**本地测试源返回带 Referer/Cookie 的 HLS；同一 host、同一 session，关闭在线与 WebDAV 预取，避免混入 OL-10 的全局会话头部猜测。服务器记录 manifest/segment/key 的请求头、caseId、响应码。第一条 route 把下一章解析延迟至首次 source 创建之后，再放出带头部的 m3u8；第二条 route 让旧签名返回 403、resolve 返回新签名并继续要求相同头部。manifest/分片用真实可解码媒体，不用伪造纯文本 ts。

**确认：**正常初始 HLS 请求头齐全且播放推进；重建/刷新后的请求缺头并 403、playback error，与时间轴替换事件对齐。若默认 factory 实际仍附上正确头部并恢复，撤销该分支结论。修复后应旧位置继续推进，不能靠清空身份或始终重启到零通过。

与 online 负责人协调：OL-10 将 HLS 头部绑定具体 session/source，playback factory/DS 适配由本代理负责，OnlineHlsStreams 等 online API 由 online 负责人负责；暂不互改生产文件。

新增独立 [PlaybackHlsDeviceFixtures.kt](../../../app/src/androidTest/kotlin/voice/app/PlaybackHlsDeviceFixtures.kt) 与 [PlaybackHlsRebuildRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/PlaybackHlsRebuildRegressionDeviceTest.kt) 已 READY/FREEZE、inject 已由 lead 加入。两方法分别把真实生产 hlsMediaItem 转换产物重交真实 factory/Exo，以及让真实 VoicePlayer 处理 v1 实际403、重新 resolve 并请求 v2。媒体来自既有 AAC asset，经设备 MediaExtractor 封装为 ADTS HLS 分片；必须先实际 playing 且推进至少2s。记录 manifest/segment 的 Referer/Cookie、mediaId、engine位置，并检查首次 v2 播放未归零；finally 先放 gate、释放真实 player/session，再关闭服务器和 DataStore。反射兼容旧的一参 hlsDataSourceFactory、HlsMediaSource.Factory 构造与新 canonical-URI/Function1 构造。首轮两方法在standalone session默认空ID冲突前置失败；经授权只追加唯一pb02-UUID session ID后，[round6旧版设备05原始结果](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-system-options-hls-rewind-05.txt) 两例均越过真实AAC初始playing与至少2s推进前置，再于重建v1或403刷新v2后的manifest缺Referer/Cookie、连续403到达业务失败。两例为有效PB02设备红，不能再记为仅session ID前置失败；尚未由固定app同输入回归，不代表完整PlaybackService/MainActivity导航流程。

## PB-03：等长目录替换/重排未同步

**核心位置：**[BookPlaylistSynchronizer.kt:136](../../../core/playback/src/main/kotlin/voice/core/playback/session/BookPlaylistSynchronizer.kt#L136)。

**红测试：**真实 synchronizer + 真实 MediaItemProvider，repository/catalog flow 为可控数据源，player 只记录真实生成的 media items。初始 `[A,B,C]`、当前 A=5s；先完成一次同步，再依次发 `[A,D,C]` 和 `[A,C,B]`，都保持3项，要求队列身份顺序更新、A位置和playWhenReady保留。旧版预期仍 `[A,B,C]`。加 `[A,B,C,D]` 追加与完全不变列表对照，不允许只在 count 不等时测。

**设备：**在线 fixture 的章节 endpoint 可以原子切换版本，UI 执行真实“刷新章节”；记录刷新 API 响应、新持久化目录、controller timeline IDs、下一章 source 请求，当前 A 保留以免引入“当前章节被删”政策。禁止通过 force reload/clearMediaItems 代替真实刷新入口。

**确认：**持久化已经变为 v2、服务已收到相应 emission，但当前 queue 仍 v1且下一章访问旧ID。修复后下一章为 D或C、A不中断。此项只测身份/顺序，不与 PB-09 的同ID时长变化合并。

## PB-04：MediaBrowser 按章节 ID 选播

**核心位置：**[VoicePlayer.kt:613](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L613)。

**红测试：**真实 provider 生成 marked chapter item，再对真实 VoicePlayer 调标准 setMediaItem/prepare；当前队列为空及正在播另一书两组。要求目标书/章/mark实际安装；旧版预期拒绝非Book ID，保留旧队列或为空。应用内 setPosition 另作正常对照，避免把它误当外部控制路径。

**设备：**主代理的外部 MediaBrowser 控制器连接已注册的 MediaLibraryService，读取 root、getChildren(bookId)、getItem(chapter/markId)，先保存 `isPlayable=true` 的返回，再调用标准 setMediaItem+prepare+play。记录 callback result、controller current media ID、currentBookStore及音频推进；不要直接调用应用私有选章函数。书项标成 browsable=false也记录，不能在车载UI看不到章节就当接口选播成功。

**确认：**服务接受并公布该 playable 项，而选播后仍为旧书/无项；修复后目标章开始于约定位置、暂停状态不被意外改变。MuMu 不代替真实 Android Auto兼容性测试，结论限 MediaBrowser协议路径。

## PB-05：延迟自动回退配置读取后的目标污染

**核心位置：**[VoicePlayer.kt:479](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L479)。

**红测试：**使用可控 DataStore 的 Flow gate；A=60s 时 pause，确认已订阅回退配置但未返回；安装B=120s，再放出2秒配置。断言B仍120s、没有迟到seek；旧版预期118s。另测同书选新章、pause后seek、pause后resume。finally释放gate和scope，不能靠真实磁盘恰好慢的随机sleep。

**设备：**先在原图冷启动切书重复验证，记录暂停事件、DataStore读取完成（若无可观察点则不能证明该窗口）、B timeline/position与不连续事件。若自然路径未命中，使用测试图可控Store但保留真实ExoPlayer/VoicePlayer的受控设备机制测试，单独标识，不称“原版用户流程必现”。当B当前位置=120s且未开始播放时放gate，排除正常自然推进。

**确认：**只有A的旧暂停动作导致B回退，autoRewind=0对照不回退；修复后单次暂停A仍正常回退，切B后的旧动作被丢弃。

独立 [PlaybackPauseRewindRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/PlaybackPauseRewindRegressionDeviceTest.kt) 已实现两个真实 Room/Exo/VoicePlayer/Session 方法，仅自动回退配置读取 gate 受控：A约60s暂停后安装B=120s，放2秒配置，500ms后要求B仍在119950..120050ms；同书回退约2秒为健康对照。首编译仅修正测试侧internal MediaId.bookId引用，首轮设备因standalone session空ID冲突停在前置；经授权追加唯一pb05-UUID后，[round6旧版设备05原始结果](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-system-options-hls-rewind-05.txt) 目标例实际B=118000ms、READY且paused，为有效业务红；同书回退健康控制PASS。只证明真实媒体/Session与受控配置gate的机制，不称自然用户窗口必现。原输入与两oracle未改，冻结SHA-256仍为 `6DB30BDB6CD0CFE5DBC101D9A8FA4931061C117277A1EB097940F58573067713`；固定app同输入回归待lead执行。

## PB-06：连接失败后的同一controller无法恢复

**核心位置：**[PlayerController.kt:79](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L79)。

**红测试：**同一 PlayerController 注入已经异常完成的真实 CompletableDeferred（仅测试反射设置私有缓存，不改源码），后续新建 MediaController.Builder 的 future 返回 connected controller。连续 awaitConnect 要最终连接且只创建一次新的builder；旧版两次都取失败缓存。另测cancelled deferred和已成功但disconnected的正常恢复对照。只测字段被清空不够，需要断言下一次实际build并返回连接。

**设备：**在同一应用进程让一次真实连接被服务拒绝/建立中断后恢复同一component，再发播放。测试bridge只控制服务是否接受，不替换controller未来值；记录首次future真实异常类型、服务恢复、新连接请求次数、最终isConnected。若无法在原service生命周期可靠触发拒绝，保留为受控设备机制验证，不把“后台service被kill后原controller仍活着”与首次future异常混为一谈。

**确认：**服务已恢复可接受独立新controller，原PlayerController实例却不发新build且仍null。修复后同一实例自行恢复，不靠重建Application、重启进程或手动改私有字段。

## PB-07：暂停选非保存章先解析错误章

**核心位置：**[VoicePlayer.kt:649](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L649)。

**红测试：**真实 VoicePlayer/provider 组装37章，保存 c1，player.playWhenReady=false、预取 disabled、c1/c37 未缓存。先 setMediaItem+prepare，再实际 seek 到 c37；确认追加尾部后 c37 成为当前项，仅要求这次选择不曾为错误的 c1 发 resolve。此用例不禁止对最终选定章的合理预备。现有执行结果已命中该收窄断言，调用栈为 `primeHlsChapter → resolveStreamUrl(c1, false)`；尚未证明真实后端限流或8秒等待。配套设备场景再验证 c37 的播放、源请求顺序及影响。

**设备：**HTTP fixture有37章，每30秒只允许1次audio resolve。冷进播放器保持pause，章节对话框选37，待队列已seek到37再play。分开记录t_enter/t_pick/t_seek/t_play和所有audio请求chapterId；记录c1请求是否发生在t_play之前。对照关闭限流可验证纯多余请求与8秒延迟；开限流再验证后续429影响。不要把后端冷却影响归错为HLS刷新重试。

**确认：**选择37且未播放时先花 c1 配额，之后37被429或选章等待 c1 返回；修复后本次选择不再解析错误 c1，并能按最终目标开始播放。只有多余 c1 请求而未观察到429/等待时，结论限“错误章提前解析”，不宣称已复现全部用户影响。现有 withheld prepare 说明与在线预取关闭语义提供契约背景；不把它扩展成所有暂停 prepare 都禁止网络，也不禁止按最终选定章 primeHLS。

## PB-08：预取取消没有中断阻塞下载

**核心位置：**[PrefetchScheduler.kt:211](../../../core/playback/src/main/kotlin/voice/core/playback/prefetch/PrefetchScheduler.kt#L211)。

**红测试：**真实CacheWriter/CacheDataSource/SimpleCache，底层可控DataSource在read gate阻塞；prefetchMode从Chapters5切Disabled，要求有界关闭源并退出旧block，不能只assert coroutine cancelled。旧版在gate放开前不会close。finally必须主动放开read gate、取消scheduler scope、等待writer关闭再release cache，避免留线程。再测切书后新prefetch不被旧文件压住；关闭cache本身的逐出策略归WebDAV负责人，不混用该设置触发本项。

**设备：**真实slow WebDAV服务每100ms给1KB、文件足够大，Range正确；只用PB08专用预取章，当前播放章小且已buffer，排除ExoPlayer自己的读取。服务器标明请求用途/URL，预取开始后关闭“预取模式”但缓存仍开，记录取消时间、connection close、后续累计字节和新书请求时间。

**确认：**设定改变后旧请求仍持续超过合理缓冲宽限且写缓存、阻挡下一collectLatest；只看到服务端send暂时成功不够，TCP缓冲可暂存，应同时记录client read/close或足够长的流量。修复验收可先定2秒取消窗口与64KB剩余宽限（依据fixture节流，不宣称协议通用上限）。webdav call取消API由WebDAV负责人改，本代理只改scheduler所有权。

## PB-09：未知时长占位被当作硬clip

**核心位置：**[MediaItemProvider.kt:294](../../../core/playback/src/main/kotlin/voice/core/playback/session/MediaItemProvider.kt#L294)。

**红测试：**真实OnlinePlaybackCatalog.book从durationSeconds=0的源章生成Book，再交真实MediaItemProvider；要求unknown chapter clipping end=TIME_END_OF_SOURCE，而非1799999ms。追加真实45分钟timeline或真实可寻址PCM媒体，seek到29:59后播放数秒，要求仍为原章且currentPosition>30min。检查duration测量到达后是否更新现有timeline/保持open-ended；单纯断言目录duration变45min不足以通过。

**设备：**主代理创建低码率45分钟标记音（或可Range的mono PCM WAV），fixture章duration=0，两章确保提前结束会明显切到B；关缓存预取和skip intro/outro。先装队列再让真实流探测到45min，记录目录测量值、当前MediaItem.clip、Exo timeline duration；seek29:58并播放5秒，要求不换章且可seek31min。可加直接MP3与点播HLS两组，HLS需有效VOD playlist，不能把直播滑窗当长音频。

**确认：**源真实长45min、catalog测量可为45min，当前clip仍约30min且实际播放越界时提前转换到B。若当前媒体实际上open-ended、Media3未执行该clip或现有timeline自动扩展，则据运行结果撤销对应分支。修复不允许只把占位调得更大；真正未知长度不能成为硬截止。与online/data负责人协调unknown表示，不跨区直接改catalog/data模型。

## 运行顺序与移交

先运行不会卡进程的 PB 宿主用例，PB01 独立 fork/外部 watchdog 最后单独执行。设备只安装隔离包；原版红证据必须使用归档源码/对应 APK，当前修复 WIP 不混入 baseline。构建/设备执行期间按 lead 指令冻结；共享图、依赖和 manifest 只由 lead 维护。

普通 core 入口为 `:core:playback:testDebugUnitTest --tests '*Playback*RegressionTest'`，现匹配原4类14方法及本轮新teardown类6方法；原PB01机制另用 `--tests 'voice.core.playback.session.PlaybackServiceReleaseMechanismTest'`，2方法。PB01最小回归须明确同时选择该原机制类与 `--tests 'voice.core.playback.session.PlaybackServiceTeardownRegressionTest'`，共8方法。OL10/12配套5方法另用 `--tests 'voice.core.playback.playstate.OnlinePositionFlushRegressionTest' --tests 'voice.core.playback.session.OnlineHlsFactoryContextRegressionTest'`，依赖当前online API。所有Gradle均由lead执行；focused09生产编译已过，PUI feature28/28（含9seek）已执行通过，PB01原2+新增6在core test编译修正后待重跑。

| 测试与覆盖 | 当前执行状态 | 证据边界 |
| --- | --- | --- |
| [PlaybackSessionRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/session/PlaybackSessionRegressionTest.kt)：PB02、PB03替换/重排及2健康对照、PB09，6方法 | round4原版：4目标红/2健康PASS；round6主源码固定版：6/6 PASS | 原版PB03已到达ABC→ADC/ACB oracle；新PB03等长同步现有宿主同输入绿，设备固定版仍待执行。 |
| [PlaybackVoicePlayerRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/player/PlaybackVoicePlayerRegressionTest.kt)：PB04/05/07，3方法 | round4原版：3目标红；round6主源码固定版：3/3 PASS | PB04目标项安装宿主已绿；PB07仅覆盖错误章提前解析的收窄断言，设备同输入仍待回归。 |
| [PlaybackControllerRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/PlaybackControllerRegressionTest.kt)：PB06，3方法 | round4原版：2目标红/1健康PASS；新修复待运行 | 异常、取消缓存原版没有重建；成功后断线恢复对照PASS。Builder future受控，不能替代真实连接生命周期。 |
| [PlaybackPrefetchRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/prefetch/PlaybackPrefetchRegressionTest.kt)：PB08，2方法 | round4原版：2目标红；r5f固定版：2PASS | 真实CacheWriter与受控阻塞DataSource；不覆盖configured-DAV的真实OkHttp/header-block取消。 |
| [PlaybackServiceReleaseMechanismTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/session/PlaybackServiceReleaseMechanismTest.kt)：PB01，原2方法 | round5旧生产：1清洁受控机制红/1健康PASS；本轮新release待原样回归 | 原两方法及oracle未改；后台body已完成而旧真实release/runBlocking阻塞Main恢复及heartbeat。 |
| [PlaybackServiceTeardownRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/session/PlaybackServiceTeardownRegressionTest.kt)：PB01，新增6方法 | 新增版本尚未编译/运行，已交lead源码冻结 | 显式withContext进入同一fixture dispatcher；捕获/挂起、Main继续、保存后释放、取消独立性、幂等与异常清理。不能替代Android/Room四联回归。 |
| [OnlinePositionFlushRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/playstate/OnlinePositionFlushRegressionTest.kt)、[OnlineHlsFactoryContextRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/session/OnlineHlsFactoryContextRegressionTest.kt)：OL10/12/PB02，5方法 | r5f固定版：5PASS | force等待单书提交、普通tick不force、失败传播；共享CDN章节身份与HTTP晚重建上下文。 |
| [PlaybackRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/PlaybackRegressionDeviceTest.kt)：PB01/03/04/06/07/08/09，8方法 | 原版PB03/04/06新有效批次：3目标红；其余见下表 | 前期fixture失败已由有效新结果取代；原输入/oracle冻结。 |
| [PlaybackTeardownRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/PlaybackTeardownRegressionDeviceTest.kt)：PB01增强，1方法 | round6旧版设备04：1有效业务红，watchdogTriggered=false | 活动READY媒体、实际stopService/销毁、SQLite新提交、Main runBlocking/排队continuation及2秒heartbeat停止四联齐全；新release待同输入回归。 |
| [PlaybackHlsRebuildRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/PlaybackHlsRebuildRegressionDeviceTest.kt)：PB02，2方法；[PlaybackPauseRewindRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/PlaybackPauseRewindRegressionDeviceTest.kt)：PB05，2方法 | 首轮session ID前置失败；round6旧版设备05：PB02两业务红，PB05一业务红/一健康PASS | 唯一ID设施修正后均越过前置；PB02重建/403刷新缺Referer/Cookie并403，PB05下一书120000→118000ms。同输入固定app设备回归待执行。 |

| 设备场景 | 已核验的原版结果 | 有效范围与后续 |
| --- | --- | --- |
| PB03 | 初始真实队列ABC，专用chapterStore/catalog已ADC，真实session仍ABC | round5新有效目标红；替代旧空章节前置失败。最小身份/重排同步修复已冻结，待同输入固定版。 |
| PB04 | Main上getChildren返回playable章项；标准set/prepare/play后fresh observer仍旧书 | round5新有效目标红；替代旧非Main设施失败。Book/Chapter/ChapterMark入口修复已冻结，待固定版。 |
| PB06 | 第一次合法真实bind失败；独立controller随后健康，同一生产实例再请求仍bindAttempts=1 | round5新有效目标红；替代旧direct-false解绑设施崩溃。失败/取消/断线缓存重建修复已冻结。 |
| PB07 | 选择c37期间实际先解析c1、再解析c37 | 有效目标红；只证明错误章提前解析，429/8秒等待未证明。PB07宿主固定版已PASS，设备固定版待回归。 |
| PB09 | 真实45分钟WAV在30分钟跳next | 有效目标红；catalog unknown保持0的修复由online负责；宿主固定版已PASS，设备固定版待回归。 |
| PB08关闭，DefaultHTTP delegate | 500ms宽限后2.5s缓存3218404→3341284，增长122880字节，超过64KiB | 有效目标红；loopback未注册DAV配置，不能推广到configured-DAV。宿主wrapper/Scheduler固定版PASS，设备固定版待回归。 |
| PB08切书 | PASS | 保留设备健康结果；不能声称设备复现了切书取消失败。 |
| PB01旧入口/增强入口 | 旧入口PASS但未证活动媒体；增强入口round6旧版设备04取得四联有效业务红 | 原版真实位置已提交5000ms但Main仍runBlocking、heartbeat不运行，watchdog未触发；新异步release尚待同输入回归。 |

PB03/04/06与PUI01/06/07的新有效批次共8方法，为7目标红/1健康PASS，见 [原始仪器日志](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-playback-ui-01.txt) 和 [逐方法汇总](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-playback-ui-01.summary.json)。不能表述成“8红”；ADB进程exitCode=0也不等于runner通过。原APK SHA-256为 `ce4cbe389984d426ceef0824cac9f1507a25841f60609625308de2bec95c69e2`，兼容仪器为 `27fd5ca03f276227effd2a472dc7f45f12c2b1293d8aeac22505df0dc41d34e7`。

原版round4普通PB14例为11目标红/3健康PASS；PB01独立2例在旧round4另有cleanup失败，已由 [round5清洁机制XML](../../../.device-validation/review-fixes-20261207/logs/round5-isolated-old-production-ui-scanner-01-junit/core/playback/testDebugUnitTest/TEST-voice.core.playback.session.PlaybackServiceReleaseMechanismTest.xml) 的1机制红/1健康PASS取代。宿主业务输入和oracle冻结；PB01的cleanup与独立SQLite稳定等待是lead明确授权的设施例外。固定版r5f的 [五份XML目录](../../../.device-validation/review-fixes-20261207/logs/round5-frozen-fixed-core-data-review-search-01-junit/core/playback/testDebugUnitTest) 合计11测试、0failure/error/skipped，只包括Session2、VoicePlayer2、Prefetch2、HlsContext2、PositionFlush3，不包括PB01/03/04/06或后加PUI修复。

后续 [round6主源码播放XML](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-contracts-playback-02-junit/core/playback/testDebugUnitTest) 已逐份核验25/25 PASS：Session6、VoicePlayer3、CurrentBookResolver3、BookmarkPositionSnapshot6、Prefetch2、HlsContext2、PositionFlush3。该批整体命令exitCode=1来自其他模块编译阻塞，不能掩盖这25例实际执行，也不能反过来将整批称为全部通过。它不包含PlaybackController3、PB01原2机制例、本轮新teardown6或本轮PUI01冷路径。

## 冻结修复与未决边界

当前获准生产已交lead冻结：独立scope持有的异步flush后销毁（PB01）、每章HLS factory携带canonical URI（OL10/PB02）、PositionUpdater force等待单书flush（OL12）、VoicePlayer暂停组装不prime保存章并在play重试当前章（PB07）、迟到回退job取消与身份/位置校验（PB05）、PrefetchScheduler可取消writer与专用上游关闭（PB08），以及等长目录身份同步（PB03）、外部Book/Chapter/ChapterMark选播（PB04）、失败/取消/断线controller重新连接（PB06）。BSH07 pending token隔离tick与完成/取消匹配由online协同，真实MediaSession全链仍待运行。新一批core/feature/app由lead统一构建，播放代理源码与JVM全面止写；文档仍与实际运行增量同步，未运行的新固定点不先计绿。

configured-DAV必须独立验收。[fixed设备首批raw](../../../.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.txt) 已出现body取消 `IllegalStateException: Unbalanced enter/exit`，以及headers gate关闭、cancelReturned=true、elapsedMs=1500却workerStopped=false的两个有效红。新增 [真实取消栈](../../../.device-validation/review-fixes-20261207/logs/round5-dav-cancel-cause-stack-01.txt) 证明旧raw.close:177沿InputStream.close→FixedLengthSource.close→discard/skipAll主动read，最终在SocketSource.read→AsyncTimeout.enter报错；归因已超出仅“双close猜测”。headers诊断第二批停在resolver/config前置，不能撤销首批有效红。transport负责人已冻结每次open独立Transfer、先Call.cancel再串行published-body读/关、未发布response由opening worker清理的最小实现，SHA-256 `5A0D2DED3E72477B3FAEF0CA02A3E7EAED87F925E48C615C085DC6D307D28684`，宿主 [configured-DAV取消XML](../../../.device-validation/review-fixes-20261207/logs/round6-main-fixed-webdav-full-module-04-junit/core/webdav/testDebugUnitTest/TEST-voice.core.webdav.WebDavCancellationRegressionTest.xml) 已实际3/3 PASS（headers wait、并发body close及未发布response取消），lead回传WebDAV全模块195/195 PASS；真实configured-DAV设备回归仍待执行，wrapper/Scheduler未跟随改动。

同一fixed raw的旧OL10单参HLS oracle缺少chapter上下文，其红不能拿宿主绿色覆盖，也不能通过全局最后Cookie修复；正式合同仍为 `headersFor(chapterUri, requestUrl)`。PB02新入口、PB05新入口、PUI02真实网络入口共5方法在r5b兼容仪器build02已编译；[round6旧版设备03](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-hls-rewind-buffering-03.txt) 是1有效业务红/4设施前置失败：PUI02真实媒体HTTP、resolved BUFFERING、playWhenReady和manager Playing前置通过，900ms后缺暂停按钮，等待环与点击后续未执行；PB02/PB05四例则是session空ID冲突。此后唯一ID设施修正后的 [round6旧版设备05](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-system-options-hls-rewind-05.txt) 实际6方法为4业务红/2健康PASS，其中PB02两红、PB05一红/一控制PASS，widget系统options一红/一控制PASS。PB02test冻结SHA-256为 `B5D0CB4D55314D8A5980433BBB2AD504547715F982568A25B6870AEFBBB07C74`，PB05test为上文6DB30BDB，均未随生产修复修改。PB01增强设备04同样已取得有效四联业务红并获准修复；上述各项当前均等待lead的新固定app同输入回归。
