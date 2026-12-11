# core/playback 全量静态代码审查

审查日期：2026-12-07。范围为当前工作区的 `core/playback`，排除所有 `build` 产物。先完整阅读了根 [AGENTS.md](../../../AGENTS.md) 和 [architecture.md](../../../docs/architecture.md)，使用 glob 枚举文件，使用 read 连续分段读完模块内全部 Kotlin、测试、构建脚本、manifest 与 XML 资源，并查看了五档通知图标。逐文件覆盖见 [playback.json](../coverage/playback.json)。没有读取旧审查报告，没有修改生产或测试代码，没有运行 Gradle，没有创建子代理。

本报告确认 9 项可行动缺陷：P1 一项、P2 八项；没有确认 P0/P3。以下缺陷均采用**静态证据**；“复现”是供后续验证的具体步骤，未宣称已经在设备、Robolectric 或 JVM 上运行。本代理未自行执行 Gradle，主代理统一验证见 [validation.md](../validation.md)；聚合测试成功不等于以下竞态和网络集成场景已复现。优先级按本次可证明的影响分级，不把偶发竞态表述为每次必现。

## PB-01 · P1 · 服务销毁时同步等待进度写入，形成主线程恢复死锁

**最小位置：**[PlaybackService.kt:59–64](../../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt#L59-L64)。

**触发条件与影响：**本地、WebDAV 或网盘书仍有可保存的当前播放项，Android 在主线程执行服务销毁，而且本次位置保存进入 Room 挂起写入或等待由主线程协程持有的仓库锁。`onDestroy()` 随后永久等待，无法继续释放 player/session；应用主线程卡住，并可能触发服务超时或 ANR。无须数据库异常或特别缓慢的存储，正常异步 Room 写入就具备该恢复依赖。

**复现方案：**播放本地书并让位置变化，然后暂停并触发播放服务销毁（可在仪器环境调用 `stopService`，或在 Media3 决定停止空闲服务时观察）。保留最后一项及非零位置，让数据库插入异步完成。主线程栈应停在 `runBlocking` 等待；Room 已完成写入的 continuation 排在主 Looper，`player.release()` 未执行。测试时同时用后台 watchdog 记录主线程栈，避免测试线程也永久等待。

**根因及调用证据：**[PlaybackService.kt:71–74](../../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt#L71-L74) 的 `onDestroy → release` 在 Android 主线程进入 `runBlocking`。该阻塞只运行自己的协程 BlockingEventLoop，并不处理 Android 主 Looper 的 Handler 消息。[PositionUpdater.kt:126](../../../core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L126) 又把整个 flush 切到 `dispatcherProvider.mainImmediate`；其真实默认值是 [DispatcherProvider.kt:8–12](../../../core/common/src/main/kotlin/voice/core/common/DispatcherProvider.kt#L8-L12) 的 `Dispatchers.Main.immediate`。位置捕获之后，[PositionUpdater.kt:157–162](../../../core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L157-L162) 等待仓库；[BookRepositoryImpl.kt:139–159](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt#L139-L159) 持锁调用 [BookContentRepoImpl.kt:89–92](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt#L89-L92)，最终是 [BookContentDao.kt:16–17](../../../core/data/api/src/main/kotlin/voice/core/data/repo/internals/dao/BookContentDao.kt#L16-L17) 的 suspend Room insert。后台完成后需要回到被 `runBlocking` 阻塞的 Main 上，构成循环等待。

**已排除保护：**`NonCancellable` 保证不取消，但不改变 dispatcher，也不能泵主消息队列；`runCatching` 只处理完成/抛错，无法处理永远得不到调度的 continuation。任务移除时的另一次 flush 也不能保证本次 Room 写入无需挂起。现有模块测试没有服务销毁或 PositionUpdater 的主线程集成测试。

**修复方向：**在主线程同步捕获不可变播放快照，将持久化步骤拆到独立 IO 上并让服务退出路径异步完成后再释放；避免在主线程阻塞等待恢复到 Main 的挂起调用。若必须阻塞，只能等待不依赖 Main 的纯 IO 持久化，不可把读取 Player 和 Room 写入包进同一个 Main `withContext`。

## PB-02 · P2 · HLS 重建/刷新改成 HTTP URI 后绕过专用鉴权数据源

**最小位置：**[OnlineHlsMediaSourceFactory.kt:55–57](../../../core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsMediaSourceFactory.kt#L55-L57)。相关调用点为 [VoicePlayer.kt:224](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L224) 与 [VoicePlayer.kt:271](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L271)。

**触发条件与影响：**在线章节的实际 HLS URL 在首次 media source 创建后才解析成功，或当前 HLS 签名链接过期后获得新 URL；源/CDN 要求 Referer、Cookie、User-Agent 或应用服务器 Authorization。首次已缓存 URL 的 HLS 可以正常播放，但 late rebuild/过期刷新后的同一内容会丢失头部并返回 401/403，播放器恢复失败。

**复现方案：**用测试源让首次解析慢于 prime 的 8 秒上限，随后返回要求 Referer 的 `.m3u8`；检查首次 progressive 失败后的 HLS 重建 GET。另一条路径是正常开始 HLS，让旧播放列表返回 403，解析器返回带新签名且仍要求头部的 URL。对比正常首播与重建请求：后者不再通过 `hlsDataSourceFactory` 附加源头部。

**根因及证据：**[hlsMediaItem:79–82](../../../core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsMediaSourceFactory.kt#L79-L82) 把稳定 `online://` URI 换成真实 HTTP URL。正常工厂入口会从 online ref 查询 catalog，再显式使用专用 `hls` factory；重建后的 HTTP 项在最小位置解析 ref 失败，立即走 `progressive.createMediaSource`。这里所谓 progressive 实际是 [PlaybackModule.kt:80–85](../../../core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt#L80-L85) 的 `DefaultMediaSourceFactory`：它按 MIME 创建 HLS，但上游是通用 Routing/WebDAV 链，不是专用 HLS 链。只有 [OnlineHlsDataSourceFactory.kt:29–44](../../../core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsDataSourceFactory.kt#L29-L44) 查询 `OnlineHlsStreams.headersFor` 并添加应用授权。Routing 对 HTTP 无匹配，见 [PlaybackModule.kt:69–75](../../../core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt#L69-L75)；[WebDavCachingDataSource.kt:28–42](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavCachingDataSource.kt#L28-L42) 和 [WebDavDataSource.kt:82–87](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt#L82-L87) 均没有补在线源头部。

**已排除保护：**重建前 `remember/markHandled` 只维护注册表，通用链没有读取注册表；保留 MIME 只保证按 HLS 解码，不保证沿用正确的数据源。现有 [OnlineHlsMediaSourceFactoryTest.kt](../../../core/playback/src/test/kotlin/voice/core/playback/session/OnlineHlsMediaSourceFactoryTest.kt) 只测试初始 online URI 分支与辅助转换，没有把转换产物再次交回工厂验证。

**修复方向：**让工厂识别“已解析的在线 HLS 项”并继续使用专用 HLS factory；可用稳定 media ID/受控标记携带来源，或保留 online URI 由工厂统一转换。补 late rebuild 和过期刷新整条链的请求头验证。

## PB-03 · P2 · 章节刷新数量不变时跳过同步，继续播放旧章节队列

**最小位置：**[BookPlaylistSynchronizer.kt:136–139](../../../core/playback/src/main/kotlin/voice/core/playback/session/BookPlaylistSynchronizer.kt#L136-L139)。

**触发条件与影响：**在线书已经加载队列；用户刷新目录，源替换、删除后补入或重排了章节，总播放项数保持不变。列表刷新成功后播放器仍保留旧顺序/旧 URI；下一章可能是已删除章节或错误章节。同步器把新章节列表记为“已经同步”，后续相同内容 emission 也无法纠正，往往需要停止/清空队列或换书才恢复。

**复现方案：**源初始章节 `[A,B,C]`，播放 A；让刷新结果变为 `[A,D,C]` 或 `[A,C,B]`，在书架菜单执行“刷新章节”，继续播放下一章。目录持久化已更新，当前队列仍分别播放 B 或 B。

**根因及调用证据：**在线 collector 在 [BookPlaylistSynchronizer.kt:94–105](../../../core/playback/src/main/kotlin/voice/core/playback/session/BookPlaylistSynchronizer.kt#L94-L105) 确实检测到章节 ID 列表变化并取得新书；但 `syncBook` 在相同 item count 时提前返回，尚未核对任何 item identity，就把 `syncedChapters` 更新成新列表。实际刷新入口 [OnlineBookActionsViewModel.kt:78–86](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/onlineActions/OnlineBookActionsViewModel.kt#L78-L86) 只调用 catalog，不重载播放器；[OnlinePlaybackCatalog.kt:328–340](../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L328-L340) 按新列表替换存储，允许等长替换和重排。

**已排除保护：**后面的 prefix 检查与 stable identity 重建根本无法在这条分支执行；`VoicePlayer` 的同书幂等保护还会阻止普通 prepare 自动重装。[PlayerController.playBook](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L195-L223) 的显式清空仅用于特定显式播放流程，当前在线刷新调用者没有调用它。现有 playlist identity 单元测试只证明 identity 函数稳定，没有覆盖同步器等长变更。

**修复方向：**数量相等只能作为快速比较的前提，不能证明 identity 和顺序相同。验证稳定身份序列；不一致则走现有保留当前章/位置的重建流程，仅在实际同步成功后更新 `syncedChapters`。

## PB-04 · P2 · 媒体库公布可播放的章节项，但播放器只接受书项

**最小位置：**[VoicePlayer.kt:613–618](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L613-L618)。

**触发条件与影响：**MediaBrowser/车载控制器取到本服务的章节 children 或通过 `getItem` 得到 Chapter/ChapterMark，再以其 media ID 发起播放。服务把这些项目标记为可播放，却在底层 `setBook` 静默忽略；空播放器无声音，已有队列时可能继续旧书而不是所选章节。

**复现方案：**连接应用公布的 MediaLibraryService，查询某本本地书的 children，选择非当前章节，把返回项目传入 `setMediaItem`，随后 prepare/play。观察当前 media ID 不切到选中项。ChapterMark 可同样通过 `getItem` 复现。此路径可用 MediaBrowser 客户端验证，不依赖具体车载 UI 是否展示章节入口。

**根因及证据：**[MediaItemProvider.kt:119–127](../../../core/playback/src/main/kotlin/voice/core/playback/session/MediaItemProvider.kt#L119-L127) 返回 per-mark 播放项；[MediaItemProvider.kt:279–296](../../../core/playback/src/main/kotlin/voice/core/playback/session/MediaItemProvider.kt#L279-L296) 将其标记 `isPlayable=true`。单章 item 同样在 [MediaItemProvider.kt:265–275](../../../core/playback/src/main/kotlin/voice/core/playback/session/MediaItemProvider.kt#L265-L275) 可播放。`LibrarySessionCallback.onSetMediaItemsForSingleItem` 最终调用 [MediaItemProvider.kt:109–116](../../../core/playback/src/main/kotlin/voice/core/playback/session/MediaItemProvider.kt#L109-L116)，该方法只处理 Book；Chapter/Mark 回退默认 onSet/onAdd，后者只解析 item，不转换成书加 seek，见 [LibrarySessionCallback.kt:49–78](../../../core/playback/src/main/kotlin/voice/core/playback/session/LibrarySessionCallback.kt#L49-L78)。所有 `VoicePlayer.setMediaItem(s)` 重载最终 `setBook(first)`，于是最小位置直接拒绝。

**已排除保护：**应用内章节选择通过 `PlayerController.setPosition` 另走 seek，是有效路径，不能保护外部 MediaSession 章节播放；标准 previous/next 命令也不替代按 media ID 选播。模块没有 LibrarySessionCallback 的端到端选章测试。

**修复方向：**在 session callback 中把 Chapter/Mark 转为所属 Book 的完整播放队列和明确的目标位置，同时更新当前书；或在 VoicePlayer 中统一支持这些 ID。若不提供该能力，不应将拒绝处理的项目公布为 playable。

## PB-05 · P2 · 暂停自动回退在挂起后读取新播放项，可能回退另一书的进度

**最小位置：**[VoicePlayer.kt:479–484](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L479-L484)。

**触发条件与影响：**A 书在非零位置被暂停，自动回退配置的 DataStore 尚在首次读取/磁盘调度中；该读取返回前用户切到 B，或者同书选择新章。A 的回退协程恢复后使用当时的 B/新章索引和位置，错误回退新目标并持久化，造成跨书/跨章的进度污染。暂停后立即 seek 或恢复播放也可能被这个迟到 seek 覆盖。

**复现方案：**在播放器集成测试用可控 DataStore 暂停 `autoRewindAmountStore.data.first()`；令 A 在 60 秒暂停，切换并安装 B 的队列到 120 秒，然后让 store 返回 2。断言 B 应保持 120 秒，当前实现会回退到 118 秒。真实设备可在冷启动首次暂停/切书并遇到存储延迟时触发，竞态不是每次出现。

**根因及调用证据：**setter 在 [VoicePlayer.kt:477–487](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L477-L487) 仅用旧 currentPosition 决定是否发协程，既未捕获 item identity，也没有取消令牌。读取 store 后调用的 [VoicePlayer.kt:404–409](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L404-L409) 才重新取 player 当前位置/索引；因此动作已经不再绑定 A。真实切书入口 [PlayerController.kt:208–213](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L208-L213) 先 pause、再 clear/set，给这条悬挂路径提供了生命周期窗口。store 来自 [StoreModule.kt:70–79](../../../core/data/impl/src/main/kotlin/voice/core/data/store/StoreModule.kt#L70-L79) 的磁盘 DataStore，默认回退 2 秒。

**已排除保护：**`setBookJob`、`playlistExpandJob` 的取消不涉及这个独立 scope.launch；`crossMediaItems=false` 仅限制回退不跨“恢复时的当前项”，不能证明它还是原项。现有 [VoicePlayerTest.kt:409–429](../../../core/playback/src/test/kotlin/voice/core/playback/player/VoicePlayerTest.kt#L409-L429) 使用立即返回的 MemoryDataStore，并等待所有任务完成，没有切书/延迟读配置。

**修复方向：**缓存自动回退配置；暂停边沿捕获 item 的稳定身份与位置，恢复后验证身份及暂停意图仍有效再执行。把回退 job 纳入切书、clear、seek/resume 的取消规则，并避免重复 false 设置触发重复回退。

## PB-06 · P2 · 首次媒体控制器连接失败后永久复用失败的 Deferred

**最小位置：**[PlayerController.kt:79–83](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L79-L83)。

**触发条件与影响：**一次 `MediaController.buildAsync()` 因连接拒绝或服务连接中断而异常完成，之后服务恢复可连接。进程内保存的 Deferred 仍为失败状态，每次用户播放、暂停、seek 或重新进入播放器都在 `getCompleted()` 再抛同一异常，始终不发起新连接；需要重启应用进程才有新的 Deferred。

**复现方案：**在媒体服务/控制器集成测试中，让第一次连接返回拒绝结果或在建立过程中断开服务，第二次允许连接，再连续调用 `awaitConnect()`。观察仅第一次实际 build，第二次仍返回 null。当前服务也存在拒绝已释放 session 的真实入口：[PlaybackService.kt:94–100](../../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt#L94-L100)；在旧服务销毁与新控制器绑定交错时可进入该失败场景，之后新服务本应可接受连接。

**根因及证据：**`isCompleted` 同时覆盖正常、取消和异常完成。代码立即 `getCompleted`，只有成功取得 controller 且 `!isConnected` 才清理并重连；异常/取消 Deferred 没有恢复分支。[PlayerController.kt:419–426](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L419-L426) 捕获错误只返回 null，从未重置 `_controller`。

**已排除保护：**playPause 的快速路径用了 runCatching，但它回落后仍走相同 awaitConnect；startup warmer 也使用同一实例。现有 controller 行为测试 mock 掉 awaitConnect，未覆盖真实连接 future 先失败后成功。

**修复方向：**异常/取消完成时丢弃该 Deferred，让下一次调用能重建；采用同一主线程或受控同步维护实例，避免并发故障恢复创建多个 controller，且只释放成功构造的旧 controller。

## PB-07 · P2 · 未播放时选章先解析保存章，消耗错误章节的源配额并延迟真正选章

**最小位置：**[VoicePlayer.kt:649–652](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L649-L652)。

**触发条件与影响：**在线书尚未装入播放器，用户在暂停状态选择一个不同于保存进度的章节；源存在按 IP/用户限制取音频 URL 的频率。`setPosition → maybePrepare → setBook` 会先请求保存章节的 URL，选章需等它返回或 8 秒超时，随后用户真正所选章节的取流又可能遇到 429。额外请求发生在未按播放且明确选择另一章时，既消耗无关章节配额，也阻塞章节选择。

**复现方案：**书保存于第 1 章，冷启动进入暂停播放器，源配置为每 30 秒一次音频解析。直接在章节对话框选择第 37 章，再播放；记录源 audio 请求，当前实现先解析第 1 章（慢源可卡住选章约 8 秒），再解析第 37 章。使用不带限流的源也能验证多余请求顺序。

**根因及调用证据：**[BookPlayViewModel.kt:485–498](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt#L485-L498) 选章调用 `setPosition`；[PlayerController.kt:101–110](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L101-L110) 必须等 `executeAfterPrepare` 的 maybePrepare 再 seek。`prepareBook` 按保存章节组装，随后最小位置无条件调用 `primeHlsChapter`；[VoicePlayer.kt:301–309](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L301-L309) 在 IO 阶段解析该章，完全未检查 playWhenReady。catalog miss 走实际 source API，见 [OnlinePlaybackCatalog.kt:867–889](../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L867-L889) 和 [OnlinePlaybackCatalog.kt:968–976](../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L968-L976)。此外 transition listener [VoicePlayer.kt:175–200](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L175-L200) 也可在暂停选章后继续解析新章。

**已排除保护：**本问题针对缓存未命中的不同保存章；isCached 与 single-flight 只能省同一章节的缓存/重复请求。`runPrepareIfAllowed` 的在线暂停门禁在组装之后，只阻止 Exo prepare，不能阻止前面的 prime；代码自身在 [VoicePlayer.kt:545–552](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L545-L552) 明确说明暂停准备必须避免消耗源 API 预算。因此这里不是把有意的“为实际播放预解析 HLS”当成缺陷，而是错误提前解析用户尚未选择播放的保存章。

**修复方向：**暂停装队列时只用已有 URL 信息，真正请求播放时以最终所选章 prime；选章目标应在初始组装前就参与 startIndex/prime 决策。transition rebuild 同样按实际播放意图门控，并保持可取消与限流退避。

## PB-08 · P2 · WebDAV 预取同步下载不响应协程取消，关闭预取/切书仍下载旧大文件

**最小位置：**[PrefetchScheduler.kt:211–215](../../../core/playback/src/main/kotlin/voice/core/playback/prefetch/PrefetchScheduler.kt#L211-L215)。

**触发条件与影响：**预取正在执行单个较大 WebDAV 音频的 `CacheWriter.cache()`，此时用户关闭预取、切换当前书或触发 collectLatest 替换。取消仅标记协程，CacheWriter 的阻塞循环没有被取消；旧文件继续占用网络、磁盘与缓存，新的书/设置的 collector 必须等旧下载结束才能开始。慢 NAS/大章节下可持续数分钟，影响实际播放带宽。

**复现方案：**用支持 Range 的慢速服务端提供大音频，开启 Chapters5 预取，等待下一个文件开始 GET；立即关闭预取或切换书。监测该连接在切换后仍持续接收并写缓存，且新书预取尚未开始。用可控 DataSource 阻塞 read、取消收集任务后验证未调用 writer.cancel，可精确验证取消边界。

**根因及证据：**[PrefetchScheduler.kt:69–88](../../../core/playback/src/main/kotlin/voice/core/playback/prefetch/PrefetchScheduler.kt#L69-L88) 使用 collectLatest，语义上等待被取消的前一 block 结束；`cacheChapter` 在 IO 协程同步调用 `CacheWriter.cache()`，既没有 cancellation handler 调 `writer.cancel()`，也没有把网络 close 接到取消。[PrefetchScheduler.kt:170–180](../../../core/playback/src/main/kotlin/voice/core/playback/prefetch/PrefetchScheduler.kt#L170-L180) 仅在方法真正抛 CancellationException 时重新抛出，不能使普通阻塞 read 感知 Job 取消。`CacheWriter` 的自身取消机制需要主动调用；当前没有调用点。通用 [WebDavDataSource.kt:116–118](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt#L116-L118) 又执行同步 HTTP call，没有协程中断桥。

**已排除保护：**outer loop 的 isActive 只在单文件返回后检查；IO gate 只在开始 cacheChapter 之前等待，不处理中途取消。现有 [PrefetchSchedulerTest.kt:57–61](../../../core/playback/src/test/kotlin/voice/core/playback/prefetch/PrefetchSchedulerTest.kt#L57-L61) 明确使用 null cache，根本没有执行下载，所以开关测试不能证明正在运行的预取会停止。

**修复方向：**在可取消挂起封装中运行 writer，将 Job 取消接到 writer.cancel 及实际网络调用/数据源关闭；退出 collectLatest 前确认下载已经停止并释放资源。窗口内也应在每个新文件开始前复核播放/网络/设置，避免只在整个预取窗口外检查。

## PB-09 · P2 · 在线未知时长使用有限占位 clip，超过 30 分钟的音频被截断

**最小位置：**[MediaItemProvider.kt:294–295](../../../core/playback/src/main/kotlin/voice/core/playback/session/MediaItemProvider.kt#L294-L295)。已有的同步短路在 [BookPlaylistSynchronizer.kt:100–101](../../../core/playback/src/main/kotlin/voice/core/playback/session/BookPlaylistSynchronizer.kt#L100-L101)。

**触发条件与影响：**在线源没有报告章节时长，实际章节长于 30 分钟；播放器为其创建有限结束时间的占位播放项。即使流头探测很快发现实际长度是 45 分钟，正在播放的项仍在约 29:59.999 结束并跳下一章，丢失后面 15 分钟；没有可用探测的 HLS 同样受占位 clip 限制。

**复现方案：**在线源返回 `durationSeconds=0`，实际提供 45 分钟的普通音频（或点播 HLS），从该章开始播放。可加速播放/seek 到 29:59 附近验证：当前项 finite clip 结束而原始媒体仍有剩余。普通音频路径同时观察 catalog 已记录 45 分钟，但队列的 clipping end 仍为 1,799,999 ms。

**根因及证据：**[OnlinePlaybackCatalog.kt:541–545](../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L541-L545) 把未知长度变成正数占位值，其值在 [OnlinePlaybackCatalog.kt:1095–1097](../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L1095-L1097) 为 30 分钟。[Chapter.kt:48–59](../../../core/data/api/src/main/kotlin/voice/core/data/Chapter.kt#L48-L59) 因该值为正不走 UNKNOWN_END_MS，而生成 end=duration-1 的有限 mark；该生产 Chapter 没有额外的未知长度字段，markData 为空。[ChapterMark.kt:45–46](../../../core/data/api/src/main/kotlin/voice/core/data/ChapterMark.kt#L45-L46) 仅把 end==Long.MAX_VALUE 认作 open-ended，因此正数占位不能命中保护。最小位置把它作为真实裁剪传给 [ChapterMarkClipping.kt:28–35](../../../core/playback/src/main/kotlin/voice/core/playback/session/ChapterMarkClipping.kt#L28-L35)。普通音频的头部探测通过 [OnlineStreamingDataSource.kt:75–79](../../../core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L75-L79) 更新 catalog 测量值，但在线同步器只比较 chapter IDs，不观察 duration/clip 变化，同 ID 列表直接返回。后续 [MeasuredStreamDuration.kt:24–25](../../../core/playback/src/main/kotlin/voice/core/playback/playstate/MeasuredStreamDuration.kt#L24-L25) 也只能丢弃 clip 上限的测量，不能扩大已经下发的 clip。

**已排除保护：**open-ended 本地章节已经有正确路径，但在线 catalog 用正数占位使这条保护永远无法命中；durationVersion 只让 UI 重新取得书，不改 ExoPlayer timeline。PB-03 是目录身份/顺序等长变化，此项则是章节身份完全不变时把未知长度当作音频截止时间，触发条件与修复层次不同。现有时长政策测试只验证数字过滤，没有用真实长度超过占位的媒体验证播放到尾。

**修复方向：**明确区分未知长度与已知长度，不把仅供 UI 展示的占位值用作硬 clip；unknown 章节使用 open-ended 配置。测量值到达后按稳定身份更新 metadata/需要更新的 clip，同时保持当前项和位置，不因 chapter IDs 未变就忽略时长变化。

## 已核对的保护与未上报项

- [PlaybackModule.kt:105–115](../../../core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt#L105-L115) 已使用 speech/media AudioAttributes、Media3 自动音频焦点处理、audio becoming noisy 以及网络唤醒锁；没有把“缺少音频焦点/耳机拔出处理”上报。
- 服务注册、mediaPlayback foreground type、网络/唤醒权限与封面 FileProvider 都能在 [应用 manifest](../../../app/src/main/AndroidManifest.xml) 找到；没有因模块 manifest 未声明 service/permission 而误报。
- [PlayerController.kt:195–223](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L195-L223) 显式播放会 pause、clear、检查取消及当前书，并验证队列已装配；[CloudDriveBrowseViewModel.kt:72–85](../../../features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveBrowseViewModel.kt#L72-L85) 还有 generation/取消检查。没有把“显式网盘播放沿用旧队列”或已取消页面仍自动播放列为缺陷。
- [OnlineSourceLoadErrorHandlingPolicy.kt](../../../core/playback/src/main/kotlin/voice/core/playback/session/OnlineSourceLoadErrorHandlingPolicy.kt) 对源 429 有一次有界等待重试，对网盘认证/非法响应保留终止行为；没有把这些已实现策略报告为缺失。
- [PositionUpdater.kt:128–131](../../../core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L128-L131) 排除直播位置写回；unknown-end clipping 也有专门处理。在线 catalog 自身的异步持久化、跨域 HLS 头部注册及备份边界由对应模块审查负责，本报告没有重复列为独立缺陷。
- [SkipIntroOutro.kt](../../../core/playback/src/main/kotlin/voice/core/playback/player/SkipIntroOutro.kt) 按当前书加载 skip 值且等待未知时长恢复，现有测试覆盖内容晚到、时长晚到与用户手动回 seek；不把这些已经修补的情况重复上报。

## 覆盖与验证限制

模块文本文件全部完整读取，五个二进制图标通过 read_image 查看；没有把 build 中旧 class、旧 test result 或历史报告当作当前运行证据。跨模块完整阅读了控制器调用者、Room 仓库/DAO、在线 catalog、DataStore 工厂、WebDAV 数据源、应用 manifest、版本目录与构建约定；只按需阅读的额外依赖在覆盖清单如实标记 partial。

本代理按分工未自行执行 Gradle、应用构建或设备复现，也未新增测试文件。主代理已统一执行应用测试与 voiceUnitTest，结果和 up-to-date 复用边界见 [validation.md](../validation.md)。这些结果不能替代本报告列出的尚未覆盖的集成场景。后续修复后应优先验证：真实 Main dispatcher 的服务销毁、HLS 转换产物再入工厂、等长目录替换、MediaBrowser 按章节 ID 选播、延迟配置读期间切书、连接先失败后恢复、暂停选非保存章的请求顺序、正在下载时关闭预取，以及未知时长长音频播到占位上限。上述建议均为待执行验证，不代表相关场景测试已经通过。
