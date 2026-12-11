# Round 7：生产修复回归风险独立审查

本报告是限定范围的审查，不是94项全量无新bug证明。本代理未执行Gradle、ADB、模拟器或物理手机测试。lead执行的宿主验证已确认3项回归：播放#34、扩展#35、地址迁移#43各有业务断言失败及通过控制。播放修复后#37定向5/5、#38完整模块172/172；扩展修复后#41定向9/9、#42 extension＋engine 97/97。本报告原R7-DATA-01对应追加回归台账R7-WEBDAV-01，是同一问题的编号映射，不新增或改写原94项ID。当前读到的#43迁移证据仍为2过1失败，不宣称已修复。四台账未改。

本次同步已实读以下5份JUnit归档summary及5份source-verification；每份核验均为 `changed=[]`、`passed=true`，仅证明其记录范围内运行期间输入无漂移，不是当前整个工作区hash认证：

| 轮次 | 已归档宿主结果 | 源码核验 |
|---|---|---|
| #37 | [定向5/5](../../../.device-validation/review-fixes-20261207/logs/round7-samebook-fixed-37-junit/summary.json) | [339输入](../../../.device-validation/review-fixes-20261207/round7-samebook-fixed-37-source-verification.json) |
| #38 | [playback 172/172](../../../.device-validation/review-fixes-20261207/logs/round7-playback-full-38-junit/summary.json) | [339输入](../../../.device-validation/review-fixes-20261207/round7-playback-full-38-source-verification.json) |
| #41 | [扩展定向9/9](../../../.device-validation/review-fixes-20261207/logs/round7-extension-fixed-41-junit/summary.json) | [48输入](../../../.device-validation/review-fixes-20261207/round7-extension-fixed-41-source-verification.json) |
| #42 | [extension＋engine 97/97](../../../.device-validation/review-fixes-20261207/logs/round7-extension-full-42-junit/summary.json) | [198输入](../../../.device-validation/review-fixes-20261207/round7-extension-full-42-source-verification.json) |
| #43 | [WebDAV 3例2过1业务失败](../../../.device-validation/review-fixes-20261207/logs/round7-webdav-retarget-before-43-junit/summary.json) | [1075输入](../../../.device-validation/review-fixes-20261207/round7-webdav-retarget-before-43-source-verification.json) |

各通过批次failures=0、errors=0；#43 failures=1、errors=0。宿主组件结果均不等于MuMu界面完整流程或物理手机验证。

## 基线与证据绑定

基线使用 [workspace-baseline.zip](../../../.device-validation/review-fixes-20261207/workspace-baseline.zip)，实际计算SHA-256为 `1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5`。没有使用HEAD替代初始dirty工作区。

逐项计算下述9个文件的ZIP条目及**本轮追加修复前**文件SHA，并与 [归档生产差异](baseline-diff-audit-round6-final-increment-01-production.diff) 各文件的baseline/current元数据比较，18个比较（含新增文件baseline不存在）均匹配。此检查只绑定这9个文件的当时输入，不声称当前全部生产树无漂移；随后播放、扩展追加修复已改变VoicePlayer、ExtensionStore等文件，表中SHA及阅读范围均不代表后续修复后的字节。

| 文件 | 实际阅读范围 | 追加修复前SHA-256 |
|---|---|---|
| [VoicePlayer.kt](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt) | 1–890；重点setBook/取消/prepare；末尾891–902未读 | `5414af0a564e6bcec837f64ad1037ce48971548fb081fbeb0cde557015308f4a` |
| [ExtensionManager.kt](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt) | 全文303行 | `d9e7d7a77cd8fa4cfe3e27f1822cf5b1e8b9c4da523276a57cd6bd31d7b95b74` |
| [ExtensionInstallRecovery.kt](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionInstallRecovery.kt) | 全文171行，初始ZIP无此文件 | `e2b845b29cb063befb3417cdcc4dc77805a5fb1d237b2b89233280e6e976437c` |
| [ExtensionStore.kt](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionStore.kt) | 全文108行 | `c90a27b8ab8c1f5b8de9425248875ba508703ecb0f98dc488d0b4ce4c54e579f` |
| [RemoteUrlMigrationImpl.kt](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationImpl.kt) | 全文209行 | `554ed7add4cbb818bb17f3d796d51c00375c20c90bd49f3d056ee0a2c40dafe3` |
| [BookContentRepoImpl.kt](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt) | 全文171行 | `780091e01d9ae6e4db848a6bfe9f55df14219b31f540051e316174a9879f2517` |
| [BookRepositoryImpl.kt](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt) | 全文219行 | `9f992c8a8f8ab7d66f142706c1df01e9ff2a400be77339fd570d259ecfa1454e` |
| [ShelfCollectionsStore.kt](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsStore.kt) | 1–340，重点importBooks/migrateRemoteUrls；其余未读 | `3dc43421589e12a3bfab71354abbf18ed050cf437c83305e0dde571f21cc9b00` |
| [WebDavLibrary.kt](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt) | 1–125，重点saveServer；其余未读 | `4f53854ad0ef51e1afb65c9421bf6d2baf35aa9c890581f0b528be2908e95e02` |

已阅读 [AGENTS.md](../../../AGENTS.md) 和 [architecture.md](../../architecture.md)。另外全文阅读 [WebDavServersViewModel.kt](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt)，阅读 [ExtensionStartupRecoveryTest.kt](../../../core/extension/src/test/kotlin/voice/core/extension/ExtensionStartupRecoveryTest.kt) 1–240行、[PlaybackVoicePlayerRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/player/PlaybackVoicePlayerRegressionTest.kt) 全文及 [book测试辅助函数](../../../core/playback/src/test/kotlin/voice/core/playback/session/search/BookSearchHandlerTest.kt:102)。辅助文件未做上述ZIP hash绑定。

## R7-PB-01：同书新选章任务的标记可能被旧任务取消回调清除

**状态：宿主组件已复现并完成修复后回归：#37定向5/5，#38完整playback 172/172；尚无本轮设备/UI验证。建议优先级P2。**

已实读 [第34轮JUnit XML](../../../.device-validation/review-fixes-20261207/logs/round7-samebook-before-34-junit/core/playback/testDebugUnitTest/TEST-voice.core.playback.player.SameBookChapterCancellationRegressionTest.xml)：tests=2、failures=1、errors=0；正常控制通过，竞态方法预期chapter-3.wav，实际chapter-1.wav。lead另报告326个输入核验无漂移。本代理未将此宿主结果外推为模拟器/UI复现。

修复前定位：[VoicePlayer.kt:643](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt:643) 的Book重复请求过滤；同文件652行cancel旧任务、658行设置新bookId标记、725–732行catch按bookId清除标记。

代码证据：取消不会等待旧任务结束；新旧Chapter请求属于同一bookId时，旧catch不能凭bookId区分自己和新请求。修复前setBook只接收MediaId.Book，同书重复请求在取消前即返回；修复后Chapter/ChapterMark进入相同组装路径，绕过仅针对Book的重复过滤。因此“同书连续Chapter请求”的进入路径由本次PB04修复新增。按bookId清标记本身是既有实现，不能笼统说该行是新写的。

可执行条件：存档为第1章的三章书。请求第2章，让repo.get挂起；请求同书第3章，使旧任务取消；让旧读取的取消清理在NonCancellable gate等待，确认第3章组装已进入后再释放旧清理。旧catch此时可能把新标记清空。随后发送正常的MediaId.Book重复请求（例如另一个客户端请求同书），若未被去重，便取消第3章组装并按存档第1章安装队列。

正确oracle：最终仍是明确选择的第3章，repo.get只调用2次；不能靠把第1章设为期望使测试变绿。

最小测试已创建：[SameBookChapterCancellationRegressionTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/player/SameBookChapterCancellationRegressionTest.kt)。类 `voice.core.playback.player.SameBookChapterCancellationRegressionTest`：

- `normalChapterSelectionIgnoresDuplicateBookRequestWhileAssembling`：无旧任务取消，控制重复Book在目标章组装期间被忽略；最终第3章，读取1次。
- `cancelledSameBookChapterMustNotClearNewChapterAssemblyMarker`：上述受控交错；最终第3章，读取2次。

使用StandardTestDispatcher、CompletableDeferred、旧读取finally中的NonCancellable gate；没有sleep、反射修改私有状态或生产注入钩子。复用既有真实MediaItemProvider及Mock Player模式。lead可执行 `:core:playback:testDebugUnitTest --tests voice.core.playback.player.SameBookChapterCancellationRegressionTest`（通过既有归档运行器绑定输入）。

不确定性：生产UI是否会发送第三个重复Book请求需要客户端链证据。本次宿主失败证明Player API交错缺陷，不能宣称用户界面复现。

追加修复（lead授权）：[VoicePlayer.kt:538](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt:538) 新增bookRequest身份；655行在取消旧任务及launch之前创建并发布唯一Any，683/735行仅身份相同才允许null结果/catch清bookId标记；581/592行stop/clear先撤销身份。无需依赖launch返回的Job完成赋值，立即执行dispatcher也不会访问未初始化job。当前请求自己的失败仍清标记允许重试。

原2项oracle未改；额外增加 `immediateDispatcherKeepsNewChapterOwnedWhenOldCancellationCompletes`、`stopAndClearKeepDelayedOldCancellationFromClearingRestartedRequest`（stop/clear各一分支）、`currentRequestFailureAllowsSameBookRetry`（null结果/取消异常各一分支），总5个@Test，#37归档逐项记录全部通过；随后#38完整模块172/172通过。上述初始定位行号指修复前输入，追加修复定位指本代理交付时文件，不自动代表后续任何改动。

## R7-EXT-01：新恢复流程把损坏registry当作空registry后可能删除已提交首装文件

**状态：受控损坏registry条件下宿主组件已复现，修复后#41定向9/9、#42 extension＋engine 97/97通过；尚无本轮设备/UI复现。建议优先级P1（修复前已观察到live及pending删除）。**

#41中原3例全部通过，并有ExtensionRegistryReadSafetyTest 6例通过：合法空/缺失registry的首装及回滚后重试、通用store原默认值行为、损坏packages registry在migration/transform前拒绝更新。#42扩大到两模块97例通过。它们支持受测恢复合同，不覆盖全部断电/多进程故障窗口。

已实读 [第35轮JUnit XML](../../../.device-validation/review-fixes-20261207/logs/round7-extension-corrupt-before-35-junit/core/extension/testDebugUnitTest/TEST-voice.core.extension.ExtensionCorruptRegistryRecoveryRegressionTest.xml)：tests=3、failures=1、errors=0。`corruptRegistryWithoutRecoveryKeepsRawRegistryLiveAndPendingControl`（关闭恢复的旧行为控制）与 `validRegistrySameFirstInstallLayoutKeepsLiveAndFinishesPendingCleanup`（合法registry控制）通过；`corruptRegistryWithRecoveryMustPreserveRawRegistryLiveAndPending`失败。原始失败明确记录 `registryUnchanged=true; liveUnchanged=false; pendingUnchanged=false; beforeLive=[manifest.json, source.js]; afterLive=[]; pendingExists=false`，因此不是只凭返回emptyList猜测文件删除。lead另报告47个输入核验无漂移。此证据确认受控组合故障的删除回归，不证明正常DataStore写入会自行损坏。

修复前定位：[ExtensionStore.kt:91](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionStore.kt:91) 解码普通Exception返回defaultValue（packages默认为空）；[ExtensionInstallRecovery.kt:66](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionInstallRecovery.kt:66) 以registered判断提交；83–95行在无registered且hadDirectory=false时remove(live)，然后删除pending。首次订阅通过Store 65行注册的DataMigration运行该逻辑。

新旧区别：serializer吞解析错误是**既有缺陷**；自动恢复及上述删除路径是本次新增。不能把“registry损坏会丢列表”归因本轮，但“损坏registry＋有效pending导致原本保留的已提交脚本被删除”是新增组合后果。

精确最小复现方案（临时目录，不动真实数据）：构建合法candidate和live目录；调用 `recovery.prepare(candidate, hadDirectory=false)`，模拟首装registry已提交但pending尚未删除；将registry写成非法JSON（例如 `{broken`）；创建fresh Store/Manager后首次collect packages。期望不可信registry应导致显式错误并保留live、pending；#35修复前实测为emptyList进入恢复、live和pending被删除。对照A：同样布局、合法candidate registry应保留live并清pending；对照B：合法空registry确实未提交时允许删除候选。优先扩展已有startup fixture，不使用真实设备强断电来猜这个组合。

证据边界：已读现有startup测试中的合法空registry首装回滚和损坏journal保留场景；它们不能覆盖损坏registry。未读该测试后139行，不能宣称整个套件绝对不存在相似测试。没有证据表明Android DataStore正常原子写一定会产生坏JSON；必须人工注入损坏或提供真实故障证据，不能把该条件发生率说成已知。

修复前建议（保留审查依据；修复后结果见#41/#42，本代理未重新通读扩展生产修复）：packages serializer不能把“不可读/不可解析”转为可信空列表交给有删除副作用的恢复；应抛异常保留文件，或携带可信状态。谨慎限定packages serializer，避免未经评估改变所有扩展数据文件恢复合同。

## R7-DATA-01（台账R7-WEBDAV-01）：新增书架迁移失败点之后改第三目标重试，Room与配置分叉

**状态：#43宿主组件已复现，3例2控制通过、1业务失败；尚未由本报告证据确认修复。建议优先级P1。**

#43归档中 `changingToAThirdTargetAfterShelfFailureMustNotLeaveRoomAndCachesAtTheSecondTarget` 失败：快照serverRoot、sources及currentBook已指向 `https://third.example.test/alternate`，roomContents及roomChapters仍在 `https://second.example.test/library/book`。这是业务状态一致性断言失败，errors=0；同目标重试 `retryingTheSameTargetAfterShelfFailureFinishesTheCommittedRoomMigration` 和直接A→C `directChangeFromTheOriginalRootToTheThirdRootKeepsEveryStoreAligned` 均通过。核验1075输入无漂移。原始方案中的取消边界仍未由这些结果证明。R7-DATA-01只是本报告旧别名，统一映射R7-WEBDAV-01，不另建原94项问题。

修复前定位：[RemoteUrlMigrationImpl.kt:43](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationImpl.kt:43) Room提交→53行cache刷新→56行shelf迁移；[WebDavLibrary.kt:86](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt:86) migrate成功后才发布新server；[WebDavServersViewModel.kt:226](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt:226) 失败时留对话框并恢复saving=false，128行允许再次修改URL。

可执行条件：server A=`https://a.example/dav`，书籍/章/书签/成员在A。首次保存到B=`https://b.example/dav`，让真实Room提交A→B，再令shelf importer抛IOException。配置仍为A。用户把失败对话框URL改成C=`https://c.example/dav`并再次保存成功。新迁移只寻找A行，已在B的Room行不再匹配；shelf仍在A则迁至C，配置更新C。结果Room=B，shelf/config=C。也应探测取消在Room提交后/shelf锁获取前的同类边界，但不要把取消和IOException当同一已执行用例。

最小测试：临时真实Room＋可控shelf importer；首次调用记录Room新地址并抛一次IO，断言配置仍A；第二次保存C不再失败；断言Room、chapter、bookmark、membership及server全部落同一最终地址。另加原目标B重试的正常控制，证明既有“重复相同old/new可重试”合同。不能用纯Mock migration直接返回成功来证明Room阶段正确。

新旧区别：多文件非事务、迁移阶段失败窗口本来就存在；remote migration早于配置发布的顺序在初始ZIP里已经存在，本轮并未前移。本轮新增的是Room提交后的shelf迁移失败点。因此这是新增阶段与既有失败恢复设计的组合风险，不应声称全部跨文件不一致始于本轮。归档差异证明迁移新增shelf阶段；#43已复现上述改第三目标故障。另直接读取 [#43 XML](../../../.device-validation/review-fixes-20261207/logs/round7-webdav-retarget-before-43-junit/app/testFreeDebugUnitTest/TEST-voice.app.WebDavRetargetAfterShelfFailureRegressionTest.xml) 1–35行，确认业务断言及Room旧目标快照；工具截断长行，未声称完整读取全部快照字段。相同A→B重试可恢复并不能证明A→B失败后A→C安全。

最小修复方向：持久化/保留未完成迁移的old/new，阻止切换第三目标直到恢复完成，或把未完成目标作为后续迁移起点；不要简单用NonCancellable声称能解决IO失败或进程终止。

## 已检查但未形成新缺陷结论的点

- 扩展同manifest升级使用installedAtMillis区分代次；pending最后删除，rollback重入分支保留。正常有效registry前提下，未发现本轮新增的明确错误分支。
- 播放暂停在线队列安装调用底层player.stop，不调用wrapper.stop，因此不会清空setBookJob/pendingPrepare。这一特定改动未发现直接自取消问题。
- BookContentRepo更新在cacheMutex内，并把dao提交和cache发布放在NonCancellable中；BookRepository持久进度/restore也涵盖position发布。没有仅凭NonCancellable存在就认定新bug。
- Remote migration拒绝同根祖先/后代，精确同根no-op，匹配以斜线边界区分/dav与/dav2；这些条件未发现新误匹配。

## 未覆盖与交付限制

未逐项审完94项全部生产差异。未深入Scanner/LegacyStateClaimer、SQL schema迁移、Prefetch/MediaSession完整生命周期、HLS网络管线、扩展runtime加载与更新同时发生、WebDAV HTTP协议/备份、云盘/设置/UI其余修复；未做性能、压力、多进程、断电、真实账户、界面完整流程验证。既有测试通过数量未当成本轮验证证据。

播放5项追加测试已由lead执行并通过，完整模块结果见#38；扩展结果见#41/#42。迁移#43尚无修复通过证据。本次同步仅修改本报告，未运行Gradle或ADB，生产、测试、四台账及历史证据未改。此前获授权的播放生产及测试修改仍以相应归档为准。

## 附录：#44迁移后旧写入者窗口

本次实读 [#44 summary](../../../.device-validation/review-fixes-20261207/logs/round7-stale-writers-before-44-junit/summary.json) 及 [source verification](../../../.device-validation/review-fixes-20261207/round7-stale-writers-before-44-source-verification.json)：4例，2控制通过、2业务失败、errors=0；1077输入，changed=[]、passed=true。summary记录suite时间2026-12-07T05:29:51.614Z，lead报告该时间位于本批05:29:43–05:30:11 UTC；本代理未另读运行起止日志或该批XML。

`positionFromOldCacheAfterRoomCommitMustNotRecreateTheOriginalBook` 失败快照同时含新旧book，旧book位置42000；`actualDurationUpdaterWithAnOldChapterAfterRoomCommitMustNotRecreateIt` 失败返回旧chapter、duration=137200，证明真实BookRepository进度写入及DurationUpdater回调在受控窗口重新插入旧身份。正常进度保存与正常章节时长更新两控制通过。长失败文本存在工具截断，不声称完整读取所有字段。

这是宿主组件窗口复现，不是设备或UI流程。后续#47同一4例全部通过（含原2项失败及2项控制），详见下方追加归档；#44失败原样保留。不据此直接认定所有旧写入逻辑由本轮新增。本附录不新增原94项ID。

## 追加归档：#47–#51宿主验证

本次实读7批运行metadata、各log的结果/失败段、7份source-verification，以及存在的5份JUnit summary全文。#48与#50b的summary路径不存在，日志确认测试编译失败，业务测试执行数为0；不以旧XML补数。所有7份核验均changed=[]、passed=true，只绑定各批记录输入。

| 批次 | 宿主结果与证据 | 核验输入 | UTC运行窗口／退出码 |
|---|---|---|---|
| #47 | 旧写入者4/4通过；[metadata](<../../../.device-validation/review-fixes-20261207/logs/round7-stale-writers-fixed-47.json>) · [log](<../../../.device-validation/review-fixes-20261207/logs/round7-stale-writers-fixed-47.log>) · [summary](<../../../.device-validation/review-fixes-20261207/logs/round7-stale-writers-fixed-47-junit/summary.json>) | [1084](<../../../.device-validation/review-fixes-20261207/round7-stale-writers-fixed-47-source-verification.json>) | 05:52:13–05:52:43 / 0 |
| #48 | 测试编译失败，0业务测试；无summary；[metadata](<../../../.device-validation/review-fixes-20261207/logs/round7-existing-updates-fixed-48.json>) · [log](<../../../.device-validation/review-fixes-20261207/logs/round7-existing-updates-fixed-48.log>) | [1084](<../../../.device-validation/review-fixes-20261207/round7-existing-updates-fixed-48-source-verification.json>) | 05:53:32–05:53:50 / 1 |
| #49 | 既有行更新5＋时长回调7＝12/12通过；[metadata](<../../../.device-validation/review-fixes-20261207/logs/round8-existing-updates-fixed-49.json>) · [log](<../../../.device-validation/review-fixes-20261207/logs/round8-existing-updates-fixed-49.log>) · [summary](<../../../.device-validation/review-fixes-20261207/logs/round8-existing-updates-fixed-49-junit/summary.json>) | [293](<../../../.device-validation/review-fixes-20261207/round8-existing-updates-fixed-49-source-verification.json>) | 06:11:28–06:11:52 / 0 |
| #50a | Library 15例：9业务失败、6通过；[metadata](<../../../.device-validation/review-fixes-20261207/logs/round8-webdav-cross-owner-before-50a.json>) · [log](<../../../.device-validation/review-fixes-20261207/logs/round8-webdav-cross-owner-before-50a.log>) · [summary](<../../../.device-validation/review-fixes-20261207/logs/round8-webdav-cross-owner-before-50a-junit/summary.json>) | [147](<../../../.device-validation/review-fixes-20261207/round8-webdav-cross-owner-before-50a-source-verification.json>) | 06:04:53–06:05:08 / 1 |
| #50b | 测试编译失败，0业务测试；无summary；[metadata](<../../../.device-validation/review-fixes-20261207/logs/round8-room-cross-owner-before-50b.json>) · [log](<../../../.device-validation/review-fixes-20261207/logs/round8-room-cross-owner-before-50b.log>) | [201](<../../../.device-validation/review-fixes-20261207/round8-room-cross-owner-before-50b-source-verification.json>) | 06:08:38–06:08:47 / 1 |
| #50c | Room 8例：6业务失败、2通过；[metadata](<../../../.device-validation/review-fixes-20261207/logs/round8-room-cross-owner-before-50c.json>) · [log](<../../../.device-validation/review-fixes-20261207/logs/round8-room-cross-owner-before-50c.log>) · [summary](<../../../.device-validation/review-fixes-20261207/logs/round8-room-cross-owner-before-50c-junit/summary.json>) | [201](<../../../.device-validation/review-fixes-20261207/round8-room-cross-owner-before-50c-source-verification.json>) | 06:12:47–06:13:07 / 1 |
| #51 | 修复后26/26：Library15＋Room8＋真实升级3；[metadata](<../../../.device-validation/review-fixes-20261207/logs/round8-cross-owner-fixed-upgrade-51.json>) · [log](<../../../.device-validation/review-fixes-20261207/logs/round8-cross-owner-fixed-upgrade-51.log>) · [summary](<../../../.device-validation/review-fixes-20261207/logs/round8-cross-owner-fixed-upgrade-51-junit/summary.json>) | [247](<../../../.device-validation/review-fixes-20261207/round8-cross-owner-fixed-upgrade-51-source-verification.json>) | 06:14:31–06:15:08 / 0 |

以上窗口均为2026-12-07 UTC。5份summary中的suite时间均落在各自metadata运行窗口内；已执行批次errors均为0。未重新读取这些批次完整XML，未核验当前全工作区hash，也不把分批通过数相加为独立问题数。

#48因测试中的update/updateDurationIfPresent返回值被隐式转Unit触发-Werror，playback及data测试编译失败；#50b同样被data测试编译警告阻断。保留这两次编译失败，不能改写为业务回归红。#49验证既有行更新的Flow发布、仅内存更新不写Room、SQL提交后取消仍发布缓存、时长CAS保留较新时长与其他字段，以及7个时长回调条件。

#50a失败覆盖共享根、祖先/后代根和另一owner未确认迁移根冲突；6项通过含非URL编辑、互不相关迁移及/dav与/dav2边界。#50c六项失败均为预期拒绝另一owner占用待确认源/目标却成功；精确同intent重放和相邻前缀两控制通过。#51对应Library15及Room8全部通过，支持所测跨owner拒绝合同，不覆盖所有并发、多进程或断电窗口。

#51另有真实61→62升级3项通过。本代理全文读取 [RemoteMigrationUpgradeRegressionTest.kt](../../../core/data/impl/src/test/kotlin/voice/core/data/regression/RemoteMigrationUpgradeRegressionTest.kt)：由MigrationTestHelper建立含真实旧数据、尚无intent表的61库，Room通过生产allMigrations打开为62；比较content/chapter/bookmark所有旧列并重开数据库，验证intent保留、ownerId主键及opId唯一约束。这里的“真实升级”指宿主测试中实际数据库升级，不是设备升级或真实用户数据验证。该26例未包含#43第三目标测试类，不能用#51替代其修复后重跑证据。

## 新静态疑点与仍待验证范围

本次全文读取 [DeleteBookViewModel.kt](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt)。删除流程先在117行forgetBooks，再在159行removeBookRegistration、160行updateBook，均使用对话框捕获的state.id。静态疑点是迁移可能跨这几个独立挂起调用改变书籍身份，使后续注销/停用仍针对旧ID，导致成员、登记与活动状态错位。尚未构造受控交错复现，也未证明下层锁完全不能阻断该交错；不能称已确认新增bug或已修复。应以真实迁移与删除交错、迁移后登记及isActive一致性为oracle，不能仅凭旧写入者4/4或跨owner26/26将其结案。

扫描新接线的测试验证尚未完成本报告核验；本次未读取#52 metadata/summary/verification，不能以搜索到BUILD SUCCESSFUL片段宣称扫描全链通过。扫描、删除竞态及本轮设备/UI流程仍为未闭环范围。上述追加仅更新本报告，未执行Gradle/ADB，未改生产、测试、四台账或历史归档。