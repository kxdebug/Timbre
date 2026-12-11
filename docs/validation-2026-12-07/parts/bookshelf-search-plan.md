# BSH-04 / BSH-05 / BSH-06 / BSH-07 验证与修复交付

当前阶段：三项均已有旧版设备组件业务红并获主代理修复授权。round5修复副本 r5f 首批 JVM 11例为7 PASS / 4 FAIL，四条BSH-07 VM路径均是5秒等待超时，未到原controller/navigation最终oracle。只修JVM夹具dispatcher、scope清理与诊断后，同一冻结修复生产的新11例已 **11/11 PASS**；5秒条件与原oracle不变，没有为此追加生产修改。旧版原8例7业务红/1控制PASS的证据保留；兼容旧8例仅改同一行dispatcher后再次实跑，仍为 **7 FAIL / 1 PASS**，均命中原业务oracle，无新API混入；修复版新11例含正式coordinator绑定，分别记录测试合同。BSH-04同store正式协调器按钮设备2例已2/2 PASS；BSH-07新增真实播放链设备4例已交静态READY，尚未编译/执行。本代理不运行 Gradle、ADB；由主代理独占统一构建与 MuMu。完整应用导航/生产 PlaybackService 的端到端回放仍待验证。

## 已观察证据

- [round4 设备摘要](<.device-validation/review-fixes-20261207/logs/device-round4-baseline-bookshelf-search-controls-01.summary.json>) 与 [原始日志](<.device-validation/review-fixes-20261207/logs/device-round4-baseline-bookshelf-search-controls-01.txt>)：5例中4个目标断言红，不同ID同标题控制PASS。BSH-04 移架后成员仍在、重加回原folder；BSH-07 独立READY session仍c1，受控旧c1 tick擦掉c2选择。
- BSH-05 [单例原始日志](<.device-validation/review-fixes-20261207/logs/device-round4-baseline-bookshelf-duplicate-key-01.txt>)：真实布局抛 `IllegalArgumentException`，重复key为 `jdr:bsh:searchsameBSH duplicate result`，栈含 LayoutNodeSubcompositionsState / LazyListMeasure。collision/updateMetadata的旧版设备例尚待独立补跑，不能把未执行设备例登记为红；宿主两例已在原8例及07轮旧Unconfined基线中业务失败，并在06轮新11例中通过。
- 原 [JVM Compose 测试](<features/bookOverview/src/test/kotlin/voice/features/bookOverview/search/OnlineSearchRegressionTest.kt>) 的5处Werror修正已由主代理复制到冻结旧生产副本，SHA-256 `3d77faa48b625c593c8b7ac2f72af6101a1a1f5702834e40bcc1b774d112ebde`。已核旧8例为 **7 FAIL / 1 PASS**：BSH-04成员残留/重加旧folder两例、BSH-05 exact duplicate/拼接碰撞/同身份新元数据两节点三例、BSH-07 controller停c1/旧tick擦选择两例，均命中原业务断言；不同ID同标题控制通过。主工作区现已接正式协调器并增加3例，不能当原8例基线输入。
- r5f [修复副本XML](<.device-validation/review-fixes-20261207/logs/round5-frozen-fixed-core-data-review-search-01-junit/features/bookOverview/testDebugUnitTest/TEST-voice.features.bookOverview.search.OnlineSearchRegressionTest.xml>) 为11例7 PASS / 4 FAIL。四个timeout位置：c2等navigation、同章等navigation、失败等prepareAttempts/token撤回、重复点击等firstStarted；均是 `ComposeTimeoutException(5000ms)`。JVM夹具VM的Main.immediate改Unconfined，以免单独创建VM依赖Robolectric暂停主队列；仍调用真实VM/catalog、保留controller double、原导航/位置oracle与5秒条件，timeout额外报告attempts/token/loaded/navigation/Job。scope在close取消。该固定 [测试](<features/bookOverview/src/test/kotlin/voice/features/bookOverview/search/OnlineSearchRegressionTest.kt>) SHA-256 `9189dfa7666bc81aa165a0a1285152afcf2b87147175aed4d135df6478da9006` 随后在冻结修复生产执行，[06轮新XML](<.device-validation/review-fixes-20261207/logs/round5-fixed-ol09-manual-search-unconfined-06-junit/features/bookOverview/testDebugUnitTest/TEST-voice.features.bookOverview.search.OnlineSearchRegressionTest.xml>) 明确 tests=11/failures=0/errors=0。先前4个超时确认为夹具主队列调度问题。新11例含coordinator Local绑定，不能在缺少该生产类的旧版直接编译；旧版仅对原8例兼容夹具作Main.immediate→Unconfined一行替换，不增加假coordinator或新版token API；[07轮旧XML](<.device-validation/review-fixes-20261207/logs/round5-old-search-unconfined-07-junit/features/bookOverview/testDebugUnitTest/TEST-voice.features.bookOverview.search.OnlineSearchRegressionTest.xml>) 已核tests=8/failures=7/errors=0：成员残留/重加旧folder两例、重复key/拼接key碰撞/元数据两节点三例、controller停c1/旧tick擦c2两例，均为原业务失败；同标题不同ID控制PASS，无timeout。[命令metadata](<.device-validation/review-fixes-20261207/logs/round5-old-search-unconfined-07.json>) 记录exit1。旧8例原hash `3d77faa48b625c593c8b7ac2f72af6101a1a1f5702834e40bcc1b774d112ebde`，一行调度替换后现场SHA-256 `63d27fbf5df0434ea54d9c81e9120d1381f76a9e39ca68dec35bb7a0fd5f46bb`。

- round5设备 [原始日志](<.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.txt>)、[摘要](<.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.summary.json>)、[安装metadata](<.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.json>) 已核：`BookshelfSearchRemovalRegressionDeviceTest` 两个真实按钮例 **2/2 PASS**，正式coordinator仍绑定原fixture同一collections/原folder JSON/BookId，移架/重加断言及旁书原成员控制均执行通过。实装app/test SHA-256为 `629ca2a0dc89482e3a9d6cabbd81672256befc7c3551321044232fdcb56902ef` / `fd9072023c8e35418fac0171ce6ffc82d52a952b6cd7ba1ce427c67d95b7d342`。该51例批次48 PASS/3 FAIL，不能称整批全绿；新BSH-07真实VM/VoicePlayer4例未包含在此testAPK及class filter，仍待下批。BSH-05新JVM通过不能代替完整应用UI验证。

## 当前修改与验证范围

| ID | 最小生产修改 | 本批回归 |
|---|---|---|
| BSH-04 | 新 [OnlineShelfRemoval](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineShelfRemoval.kt>) 复用 ShelfFolderImporter.forgetBooks 后调用真实service移架；AppScope DI provider接正式dialog，构造不形成core/feature反向依赖 | JVM原成员/重加断言绑定同fixture.collections；独立设备2例使用归档fixture的同一collections实例、原JSON和稳定BookId，保留原按钮步骤并加旁书/原folderID控制 |
| BSH-05 | [结果面板](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt>) 按 `(source,bookId)` distinct，canonical book URI作无歧义稳定key | 原JVM及归档设备重复/碰撞/元数据/同标题对照均保留；不预设重复元数据首条或末条的业务优先级 |
| BSH-06 | [删除入口](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt>) 的 DocumentFile创建与delete使用现有IO dispatcher，保留调用结果判断与后续流程 | 真实SAF/Room/Android Main设备基线健康PASS、慢删除最终心跳oracle红；原2例及350ms条件冻结，修复版待同8例批次回归 |
| BSH-07 | [真实ViewModel回调](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewViewModel.kt>) 仅对pending在线显式选择await playBook(autoPlay=false)，成功后完成token再导航；后次点击取消前次交接 | JVM原c2交接和旧tick断言不变，另同章重头、准备失败、重复点击3例；catalog另4例覆盖token/旧tick/撤销；归档独立导航-only设备队列例不能代表修复后的生产VM路径 |

[Catalog](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt>) 的 pendingStartToken 返回本次选择epoch；pending期间所有位置tick都被隔离。同章旧60秒tick不能被误认为新选择已完成。completePendingStart只接受当前token，选择章0ms进入live并排队持久化；cancelPendingStart只撤回匹配token，使失败后旧session可继续上报。VM在未成功完成时finally撤回该token；旧Job的finally不会清新选择。

playback owner已核对现有playBook的pause→clear→install→await真实组装→seek顺序。返回表示controller已见真实组装并发出seek，不等于服务端seek ACK；最终仍须观察真实session章节和位置。本代理未修改播放core。

## 文件冻结与隔离

- 原 [设备Compose测试](<app/src/androidTest/kotlin/voice/app/BookshelfSearchRegressionDeviceTest.kt>) 和 [设备夹具](<app/src/androidTest/kotlin/voice/app/BookshelfSearchDeviceFixtures.kt>) 8例保持归档固定；同批归档OL两个文件也未改。Original Composer桥签名保持 OnlineSearchResults 8参数、OnlineChaptersDialog 7参数、OnlineSearchState主构造8参数。
- 新 [协调器设备回归](<app/src/androidTest/kotlin/voice/app/BookshelfSearchRemovalRegressionDeviceTest.kt>) 独立2例，CompositionLocal显式绑定 `OnlineShelfRemoval(fixture.service, fixture.collections)`。仍是原fixture/root/folders/datastore/shelfCollections.json；没有更换新store、空store、BookId、按钮步骤或目标成员断言。旁书同folder成员和原folderID必须保留。
- 新 [真实播放链设备测试](<app/src/androidTest/kotlin/voice/app/BookshelfSearchPlaybackRegressionDeviceTest.kt>) 与 [专有夹具](<app/src/androidTest/kotlin/voice/app/BookshelfSearchPlaybackDeviceFixture.kt>) 独立4例，复用归档 Details 按钮与同一隔离 service/catalog/books；真实 BookOverviewViewModel→PlayerController→VoicePlayer→MediaSession，另独立 MediaController 与 raw ExoPlayer 观察实际 chapter/position。保留 c2 选择、同章重头、失败撤回及重试、重复点击旧 finally 不清新 token，各例校验旁书 c2/24000 与原folder成员。canonical 音频 I/O 映射60秒本地 WAV、关闭预读；in-process session 的 onAddMediaItems 仅透传无 URI 的 Book 占位项，组装仍由正式 VoicePlayer 执行。未启动生产 PlaybackService，不称完整应用 UI E2E。初始旧队列必须 c1/12000/READY；选择后可保持 IDLE，点击播放后必须观察 raw READY 与选章0附近位置。同章延迟旧tick使用实际初始队列快照受控注入，不冒充正式 PositionUpdater。
- 新 [HLS上下文设备回归](<app/src/androidTest/kotlin/voice/app/OnlineHlsContextRegressionDeviceTest.kt>) 另属OL-10；不混作BSH验证。
- 设备先断言 `app.timbre.audiobook.validation`，每例使用cache中新UUID根；在线书、章节、封面、文件夹JSON、当前书均隔离。没有更改全局rootGraph、TestGraph或app/src/main。
- 正式dialog优先取Local协调器；否则从正式DI provider读取，只有service实例相同才使用。归档直接fixture没有绑定且service与生产实例不同，仍走原component入口，因此原设备BSH-04两个红不能作为新协调器验证；需要新增绑定例。不会把隔离fixture误接真实全局文件夹JSON。
- JVM现11例：原8例断言保持；详情showDetails仅增加正式Local绑定，使用同一原collections。service/controller仍采用MockK，文件夹store真实隔离；BSH-07包含真实ViewModel。新增控制器准备屏障不冒充真实播放器。

## BSH-06 真实 SAF 删除与主线程响应

- 已亲核 round6 基线 [原始日志](<.device-validation/review-fixes-20261207/logs/device-round6-baseline-real-provider-scanner-delete-01.txt>)、[摘要](<.device-validation/review-fixes-20261207/logs/device-round6-baseline-real-provider-scanner-delete-01.summary.json>)、[安装 metadata](<.device-validation/review-fixes-20261207/logs/device-round6-baseline-real-provider-scanner-delete-01.json>)：同8例批次3 PASS / 5 FAIL，无进程崩溃；其中删除2例为健康 PASS / 慢删除业务 FAIL，扫描另4红由其 owner 负责。实际旧app SHA-256 `ce4cbe389984d426ceef0824cac9f1507a25841f60609625308de2bec95c69e2`，test `e80eb0bc74f086ee37f54b96f577bf69d8c39a1b06aab8a3cb946b4e987fdeff`。
- [原设备测试](<app/src/androidTest/kotlin/voice/app/BookshelfDeletionRegressionDeviceTest.kt>) 慢删除例先执行健康控制，再在真实隔离 DocumentsProvider 的有限删除 gate 内投递真实 Android Main 心跳，等待保持350ms。实际删除1次、普通validation app UID、provider已删除、Room inactive、注册移除、原folder成员移除、gate未过期均在最终断言前执行通过。失败落在原第124行主线程响应oracle；raw第244行采样栈为 `DeleteBookViewModel.kt:149 → SingleDocumentFile.delete → DocumentsContract.deleteDocument → Binder`。这确立真实删除期间主线程阻塞，有限350ms观察不构成实际ANR证据。先前宿主SlowSaf卡在exists前置的两例仍不能计业务红。
- 获授权后仅将 [删除入口](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt>) 的 `DocumentFile.fromSingleUri` 与 `delete` 放入现有 `withContext(dispatcherProvider.io)`，把结果交回原 `!= true` 日志判断；现有构造、ABI、成员清理、注册移除、Room停用和scan顺序均不改。测试、350ms门槛及最终oracle保持原样。静态diff检查PASS，生产重新FREEZE；尚未编译或跑修复版设备结果，不能登记为已绿。
- 主代理独占Gradle/ADB，待以原 `voice.app.ScannerRegressionDeviceTest,voice.app.BookshelfDeletionRegressionDeviceTest` 同8例filter回归。BSH-06至少同时保留健康删除与先健康后慢删；须继续报告删除/Room/注册/成员控制及真实Main响应。

## 主代理执行入口

```text
./gradlew :features:bookOverview:testDebugUnitTest --tests 'voice.features.bookOverview.search.OnlineSearchRegressionTest'
./gradlew :core:online:testDebugUnitTest --tests 'voice.core.online.OnlinePendingStartRegressionTest'
```

设备 class filters：`voice.app.BookshelfSearchPlaybackRegressionDeviceTest`（新增真实VM/播放器4例，fixture SHA-256 `317ff6893382e5230968bb902185c73102328506dbd9c99c70e47af4e7ba9640`，test SHA-256 `1c1102029782e0f977fb59a174e5c880ea43c5a183349e5aa5b62b6da152f956`；静态READY，未编译/执行）、`voice.app.BookshelfSearchRemovalRegressionDeviceTest`（新增2例）、`voice.app.BookshelfSearchRegressionDeviceTest`（归档8例，用于旧合同/BSH05与pending guard对照）。归档类的原导航-only READY队列例与未绑定coordinator例不覆盖正式修复，不为sameAPK全绿而修改归档代码。

后续完整应用回放：真实B c1 READY→搜索同书→点c2→确认生产队列c2/0并播放；同章重头与快速连续选择各做一次。BSH-04从搜索详情移架后校验原folder成员、缓存/持久任务（OL-07）和重加主书架；BSH-05真实输入的重复/碰撞/元数据与同标题控制分别执行。保存app/test/source hash、完整命令、期望/实际及原始栈；编译或前置失败单独分类。
