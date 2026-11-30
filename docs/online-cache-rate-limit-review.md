# 在线缓存、播放预取与接口限流审查

> 审查日期：2026-11-28  
> 审查基线：`main`，`81f3d427d`（`Update announcement.txt`）  
> 范围：在线书源的章节/播放地址/离线音频缓存、自动预取、HLS 播放适配及直接相关的扩展源请求。不是对整个仓库的完整安全或质量审计。  
> 方法：静态审查 Kotlin/JS 实现、核对本仓库实际使用的 Media3 1.10.1 默认加载策略，并运行相关单元测试。未对真实服务端或真实限流接口发请求。

## 结论摘要

缓存本身并不等同于“限流重试”。此项目存在几种用途不同的缓存；最值得优先处理的是**在线解析失败被伪装成 HTTP 404 后交给播放器重试**、**HTTP 429 被当成链接失效而触发重新解析**，以及**预取链会反复解析失败的同一集**。这些路径叠加时，请求数可能明显高于用户实际播放的次数。

审查还发现若干可能导致自动预取不工作、取消下载后仍耗流量、空章节列表暂时无法恢复、扩展源缓存任务不能在下次启动续跑等问题。关于修复顺序：不应全局关闭 Media3 重试，也不能只删 HLS 的启动前解析；两者都可能破坏弱网恢复或 m3u8 播放。推荐先建立能保留来源和 HTTP 状态的错误模型，再按请求类型做差异化处理，并为 HLS 路径补充真正的“用户按播放后再解析”流程。

## 缓存路径说明

| 路径 | 实际保存的内容 | 主要代码 | 限流相关说明 |
|---|---|---|---|
| 章节列表 | 磁盘上的每书章节文件；另有服务级进程内 LRU | `core/online/.../OnlineChapterStore.kt`、`OnlineSourceService.kt` | 书架播放通常应读本地章节；冷缓存、备份恢复或刷新才可能请求章节接口。 |
| 播放地址 | 进程内、按章节键控的 LRU，最多 16 项；正常 TTL 5 分钟，自动预取可延长 | `core/online/.../OnlinePlaybackCatalog.kt` | 只缓存成功解析的地址。解析失败不会缓存，所以稍后再次调用可以重新打接口；同时也意味着失败后没有限流冷却。 |
| 在线章节离线缓存 | `filesDir/online_chapters/.../*.audio` 完整音频文件 | `OnlineChapterFileCache.kt`、`OnlineBookCacheManager.kt` | 仅手动/续跑缓存任务写入；播放先检查本地文件。它不是 Media3 播放地址缓存。 |
| 扩展推荐页 | 进程内、槽位配置 TTL 的推荐页结果 | `core/extension/.../ExtensionSourceBackend.kt` | 不覆盖扩展源的搜索、章节、音频解析请求。 |
| WebDAV 播放缓存 | Media3 `SimpleCache` span | `core/webdav`、`core/playback/.../PrefetchScheduler.kt` | 与在线书源的离线音频缓存不是同一层；限流修复不应无差别改变其加载策略。 |

## 发现的问题

优先级含义：**P1** 会直接放大限流或破坏主播放路径；**P2** 会造成显著功能或恢复问题；**P3** 是低频边界、资源管理或需进一步复现的问题。静态结论和待实机验证的风险会明确区分。

### P1 — 在线解析失败被转换成合成 404，播放器可能再次请求源接口

**位置**：`core/online/.../OnlinePlaybackCatalog.kt` 的 `resolveStreamUrl()`；`core/online/.../OnlineStreamingDataSource.kt` 的 `openResponse()`；`core/playback/.../PlaybackModule.kt`。

源端解析失败在目录层以 `null` 返回。流式 DataSource 将这个 `null` 转为 `HttpDataSource.InvalidResponseCodeException(404, ...)`。MediaSource 没有配置项目自己的加载策略，因此使用 Media3 默认策略。项目依赖的 Media3 1.10.1 默认 `DEFAULT_MIN_LOADABLE_RETRY_COUNT` 是 3；对这一播放加载路径，常见结果是一次初始尝试加最多三次重试，每次重开都可能重新调用播放地址解析，因为失败没有放进地址缓存。

**影响**：限流错误也会落入普通加载重试路径。它不只是重拉音频/CDN；如果地址解析返回失败，每一轮都可能再次请求源的 `audio` 接口。具体请求数还受加载器状态、错误是否发生在数据读取/解析阶段及脚本自身重试影响，因此静态代码只能确认放大链路，不能代替真机计数。

### P1 — CDN 的 429 被一概视为播放地址失效，并触发重新解析

**位置**：`core/online/.../OnlineStreamingDataSource.kt` 的 `openResponse()`；`core/online/.../OnlinePlaybackCatalog.kt` 的 `invalidateStreamUrl()`；`core/online/.../OnlineSourceGraph.kt` 的 `onUrlRejected`。

`openResponse()` 对所有非成功 HTTP 响应都调用 `onUrlRejected()`。生产绑定的回调总会使当前 URL 缓存失效并返回 `true`，DataSource 随后再解析一次地址并请求新 URL。这个机制对部分过期签名链接有用，但 **429 是限流，不表示地址过期**。

**影响**：一次 CDN 429 至少可能额外产生一次源地址解析请求；之后还有播放器的加载策略。服务端音频解析 API 自己返回 429 时，则会走上一条“解析失败 → 合成 404 → 加载重试”路径。两种 429 来源需要分别识别。

### P1 — 自动预取对普通书架在线书很可能取不到章节列表

**位置**：`core/online/.../OnlineSourceService.kt` 的 `addToShelf()`/`shelfBook()`；`core/online/.../OnlinePlaybackCatalog.kt` 的 `lookupOnlineBook()`；`core/playback/.../OnlinePlaybackPreloader.kt` 的 `preloadChain()`。

`addToShelf()` 将章节列表持久化到 `OnlineChapterStore` 后，会把书架 JSON 中的 `chapters` 清空。`lookupOnlineBook()` 优先返回不带章节的 `service.shelfBook()`，不会合并 `chapterStore`。预取器接着直接读取 `book.chapters` 并寻找当前集；对该普通书架记录列表为空，索引为 -1，预取链提前返回。

**影响**：普通已加入书架的在线书可能从未启动自动预取；搜索结果尚未加入书架且内存副本保留章节时，表现可能不同，容易让问题看起来不稳定。手动离线缓存通过另一条章节存储回退链，不能用来证明自动预取正常。

### P1 — HLS 地址“启动前预解析”与“用户开始播放才请求”设计互相冲突

**位置**：`core/playback/.../VoicePlayer.kt` 的 `setBook()`/`primeHlsChapter()`/`rebuildAsHlsIfNeeded()`。

组装播放列表时会调用 `primeHlsChapter()`，最多等待 8 秒解析当前集地址；即使用户只是打开播放器且仍暂停，也可能请求接口。这个预解析有 HLS 原因：MediaSource 需要 m3u8 的真实 URL 才能选 HLS 管线。**但只删除 `primeHlsChapter()` 并不安全**：`rebuildAsHlsIfNeeded()` 在媒体项切换时也会解析地址；如果尚未识别 m3u8 就让默认 progressive DataSource 直接播放清单，可能导致 HLS 章节开播失败。

**影响**：有额外的提前 API 调用，同时有解析超时/取消后在播放开始或媒体项切换时再次解析的机会。修复必须同时调整预解析时机、媒体项切换监听和 HLS 管线选择，不能单独删一个调用。

### P2 — 预取解析失败后循环请求同一集；关闭设置不能可靠停止在途预取

**位置**：`core/playback/.../OnlinePlaybackPreloader.kt` 的 `tickLoop()`、`preloadChain()`。

预取失败不会增加 `cachedChaptersAhead()`；循环下一轮仍选同一集，默认每 50 秒重试。`preloadChain()` 会重新读设置，但不检查 `settings.enabled`；设置关闭时，tick 不再开新链，却没有设置流监听来取消当前链。当前链仍可能解析。

**影响**：长章节播放期间会周期性重打失败章节；用户关掉预取后，在途任务仍可能继续。限流错误通常是源或 IP 级别的，继续下一个章节也未必有益；至少 429 应停止当前链并服从冷却时间。

### P2 — 限流时手动缓存继续处理多集，并可能跨启动长期续试

**位置**：`core/online/.../OnlineBookCacheManager.kt` 的 `runCaching()`、`persistUnlessGivenUp()`、`ABORT_AFTER_CONSECUTIVE_FAILURES`；`ResumeOnlineCachingOnAppStart.kt`。

手动缓存按章节顺序请求，默认间隔 5 秒；任意解析或下载失败需连续累计 5 集才停止。暂停后未完成任务会持久化。`MAX_RESUME_ATTEMPTS = 3` 只会丢弃连续三次“零进度”的任务；只要某次运行缓存成功至少一集，计数就重置。因此“前面成功、后面一直限流”的大任务，可能每次应用启动自动再试失败部分，而非最多只试三次。

**影响**：与用户手动启动、后台续跑和播放重试相叠加，会继续请求并消耗带宽；当前任务没有记录 HTTP 429 的冷却截止时间。

### P2 — 取消/清除下载时，OkHttp 呼叫可能不能立刻取消

**位置**：`core/online/.../OnlineBookCacheManager.kt` 的 `executeCancellable()`、`clearBook()`。

`executeCancellable()` 注册的是普通 `Job.invokeOnCompletion { call.cancel() }`。普通完成处理器在协程完成后运行；而阻塞中的 `Call.execute()` 或响应体读取正是阻止协程完成的工作。代码注释描述的“取消开始时立即取消 socket”不由这个普通注册形式保证。清除操作只等待最多 2 秒后删目录，不能证明网络调用也在 2 秒内终止。

**影响**：用户取消缓存或清缓存后，慢响应/正在读取的下载仍可能继续占用连接和流量，直到阻塞读取返回或超时。代际检查可避免旧任务最后发布新缓存文件，但不能替代及时取消网络 IO。

### P2 — 在线章节列表的空结果会在进程内缓存；并发冷缓存也会重复请求

**位置**：`core/online/.../OnlineSourceService.kt` 的 `chapters()`/`refreshChapters()`。

`chapters()` 将成功返回的列表直接放进 24 项内存 LRU，包括空列表；它没有 TTL。若扩展源把临时错误表示成合法空数组，后续同进程调用可能一直读到空缓存，直到显式刷新、淘汰或进程重启。另一方面，miss 后的网络 fetch 在锁外执行，没有 single-flight；同一书两个并发 miss 可各发一次章节请求。

**影响**：章节服务短暂返回空时，缓存任务重试可能仍拿不到章节而不重新请求；首次播放/缓存等并发访问也会加重接口压力。服务端明确失败并抛异常时不会走到写缓存，但扩展源空数组场景仍需处理。

### P2 — 带进度的失败缓存任务可能每次启动自动再试；扩展源续跑还被服务端开关挡住

**位置**：`OnlineBookCacheManager.kt` 的 `persistUnlessGivenUp()`；`ResumeOnlineCachingOnAppStart.kt`。

一方面，只要某次任务有任何进度，自动续跑次数就重置，失败尾段可以跨多次应用启动反复请求。另一方面，启动恢复器只在 `OnlineSourceEnabledStore` 为真时调用 `resumePending()`；扩展源（`jdr:`）可以独立于服务器配置/开关使用，但恢复器没有按书源区分它们。

**影响**：启用了扩展源、但未启用内置服务器源的用户，扩展源离线缓存任务在进程终止后可能不续跑。反过来，打开服务器源时，又可能恢复所有未完成任务，包括长期限流的任务。

### P2 — 示例扩展脚本对所有非 200（包括 429）重复请求，且不能用 0 关闭重试

**位置**：`samples/abts-bili/abts.js` 的 `apiGet()`。

此示例对任意非 200 状态继续循环；默认 `retries = 2`，表示一次调用最多三次尝试。搜索某路径显式设了 `retries: 3`，最多四次尝试。`opts.retries || 2` 使 `retries: 0` 也回退到默认 2，无法配置为不重试。

**影响**：如果音频接口每次都返回 429，示例脚本的单次 `audio()` 最多可请求三次；再叠加播放器的失败加载重试，按常见四次加载尝试估算，该路径理论上可能到 **12 次源 API 请求**。这是示例脚本与播放重试叠加的上界推算，不表示所有扩展源都会这样，也不是线上真实计数。

### P2 — 配置服务器地址的 Bearer token 使用字符串前缀判断

**位置**：`core/online/.../OnlineStreamingDataSource.kt` 的 `request()`；`core/online/.../OnlineBookCacheManager.kt` 的 `downloadRequest()`。

两处通过 `requestUrl.startsWith(base)` 判断是否把配置服务器 token 加到请求。字符串前缀不等价于同源判断：例如基础地址 `https://api.example` 会匹配 `https://api.example.attacker.test/...`。源解析返回的 URL 若满足这种前缀，Bearer token 可能被发给不同主机。

**影响**：这是认证信息泄露风险，也可能让恶意/错误直链接收不应得到的 token。项目内 HLS 的 `OnlineStreamAuthProvider` 已使用 scheme、host 和端口比较；在线 DataSource/下载可以复用相同 origin 校验思路。需要用单测覆盖同源、子域、相似前缀、协议和端口差异。

### P2 — 未知 Content-Length 的响应无法验证完整性，可能发布不完整离线文件

**位置**：`core/online/.../OnlineBookCacheManager.kt` 的 `downloadToCache()`。

下载结束只在 `expected > 0` 时比较实际字节数与 Content-Length。若响应使用 chunked/未知长度，或者服务端在没有已知长度时提前断开，只要写入过非零二进制内容，就可能被 `completeDownload()` 发布为完整 `.audio` 文件。

**影响**：离线播放可能选中截断文件而不再联网。不能在所有格式上强行做固定长度判断；可以考虑对可验证的响应检查 Content-Range/传输完成状态，并添加部分读失败/未知长度模拟测试。

### P2 — HLS 刷新“最多 2 次”的计数只统计成功换到新 URL 的情况

**位置**：`core/playback/.../VoicePlayer.kt` 的 `refreshExpiredHlsLink()`。

刷新计数仅在拿到不同的新 HLS URL 并替换媒体项后递增。如果解析失败、返回相同死链、返回非 HLS 链接，函数提前返回且只在 `finally` 中清理 in-flight 标记，不增加计数。

**影响**：若播放器后续再次报告同一 HLS 章节错误，计数仍小于 2，下一轮仍可能重新请求音频解析；因此当前常量并不严格限制“解析尝试最多两次”。应将尝试计数与成功替换计数分开，并确定用户手动重试/新播放会怎样重置预算。

### P3 — 400 ms 时长探测并非严格的 400 ms 上限

**位置**：`core/online/.../OnlineStreamingDataSource.kt` 的 `probeDuration()` 和 `PROBE_TIMEOUT_MS`。

探测在发起每次 `InputStream.read()` 前检查 400 ms 截止时间，但这个检查不会中断已经阻塞的 `read()`。若可用字节不足而底层连接暂时无数据，单次读取可等待更久，实际等待受网络读取超时等因素影响。

**影响**：注释所说的短探测仍可能在慢源上拖延章节加载；若为了修复而强行关闭正在播放的响应，则又会损坏实际播放，探测应避免与媒体流竞争或采用可安全取消的独立有界请求。

### P3 — 播放地址缓存有淘汰竞态；失效 epoch 表可能持续增长

**位置**：`core/online/.../OnlinePlaybackCatalog.kt` 的 `cachedStreamUrl()`、`invalidateStreamUrl()`。

过期缓存项先在锁内读取，确认过期后再用 key 无条件删除。两步之间若另一个协程写入了更新的 URL，过期检查可能删除新值，导致额外解析请求。另 `streamUrlEpoch` 在失效时增加，但常规 LRU 淘汰并不清理这个 map。

**影响**：前者是低频并发下的多余网络请求；后者可能在单进程持续访问大量不同章节并触发失效时让辅助元数据增长。可用 identity/时间戳条件删除、并在确认没有在途解析后回收 epoch。

## 对原修复顺序的影响评估

### 1. 先区分 429、解析失败和播放地址失效：方向正确，但不要“全局零重试”

**推荐实现**：保留结构化来源，例如解析 API 状态码、响应头中的 `Retry-After`、源端业务错误和 CDN 文件请求错误；解析失败不要伪装成通用 404。按错误类别做策略：

- 对已识别的 **429**，不立刻重做同一源 API 请求；若存在可靠 `Retry-After`，按它冷却。缺少该头时也应有限退避，并避免预取链和启动续跑立即再打。
- 对明确的过期签名链接，仍保留有界重新解析；现有项目将 401/403/404/410 用作 HLS 过期判据，progressive 链接也有刷新行为，需按源/CDN 约定确认，不能把所有非 2xx 当成过期。
- 对连接断开、超时等瞬时 IO 错误保留少量有界重试，避免弱网下首次抖动就让播放失败。
- 对业务 4xx、无音频、权限失败，不应按可恢复网络问题无限重试。

**潜在回归**：直接将全局策略设成 0，会改变共享 MediaSource factory 所覆盖的路径；`OnlineHlsMediaSourceFactory.setLoadErrorHandlingPolicy()` 将同一策略转交给 progressive 和 HLS factory，进而可能影响 WebDAV progressive、HLS 清单/分片/密钥加载及正常弱网恢复。应按失败来源和 HTTP 状态处理，或把在线解析器错误与 HLS/WebDAV 数据请求分开，而不是对所有 Media3 加载一刀切。

### 2. 限流响应不要触发刷新：修复要区分源 API 与 CDN HTTP

对**源 API 返回的 429**，应避免播放器为每次媒体重试再次解析；对**CDN 文件 URL 返回的 429**，不应仅因“非成功”就调用 `invalidateStreamUrl()`。但不能把所有 4xx 都禁用刷新：签名过期可能仍以 403/404/410 表示。要保留原状态码与 Retry-After，并验证请求到底来自地址解析 API 还是媒体 URL。

**潜在回归**：若将 403 也一概视为限流而不刷新，某些需要换签名的源会失去过期链接自愈；若只按 429 处理但上游把限流编码在 HTTP 200 JSON 中，则仍会被当作普通业务失败，需要源端结构化错误码或协议约定。

### 3. 让预取失败停止/冷却：能降低请求，但不能把每种失败都当成限流

遇到可确认的 429 时，建议停止当前预取链并记录冷却时间；在冷却期到期后再允许一个受控重试。一般性单集错误（如该集确实已删除）可以记录失败并有界跳过，避免整本书因此永远无法预取；连接超时可采用小次数退避。关闭预取时应订阅设置变化并取消在途任务。

**潜在回归**：遇到单集坏链接后直接永久停止，会阻止后续健康章节预热；对 429 立即跳过到下一集也可能触发更多同源限流。解决前需先修正普通书架章节列表来源，否则新增的冷却/重试策略不会覆盖当前不启动的预取路径。

### 4. 延后 HLS 解析：必须连同媒体源路由一起改

不要仅从 `setBook()` 移除 `primeHlsChapter()`。同时检查 `rebuildAsHlsIfNeeded()` 的媒体项切换路径：它也会在用户未开始播放时发起解析。正确方案是在实际播放需求到来时解析，并在播放器打开 m3u8 前将媒体项切换到 HLS factory；直接音频 URL 则继续走 progressive 路径。HLS 刷新尝试预算也应覆盖解析失败和重复死链。

**潜在回归**：如果播放加载器已经开始把 m3u8 当普通音频读取，之后才异步替换，可能短暂发错请求或报告播放错误；媒体项替换/seek 必须保持当前播放位置，也不能对 direct URL 多做一次解析。需对暂停进入、点击播放、自动切集、seek、过期签名 URL 分别验证。

### 5. 手动缓存单独做冷却和续跑策略

对限流章节不应继续按默认 5 秒间隔请求后续解析；任务状态可携带 `retryAfter`/冷却时间，应用启动恢复时先检查，并让用户能看到暂停原因。不要只将“本轮有没有下载任何一集”作为唯一重试预算：否则部分成功的大任务可以无限期自动续跑失败尾段。保留已有成功文件，用户手动点击“重试”仍应能继续。

**潜在回归**：对所有失败都永久冻结，会降低后台任务自愈能力；取消/清除必须仍能立即停止 socket 和临时文件写入；移动网络确认、顺序缓存和已缓存跳过行为均需保持。

### 6. 先修缓存数据源和取消语义，再依据测试判断是否改缓存格式

自动预取应优先从 `OnlineChapterStore` 取书架章节，不要依赖已被清空的 shelf `chapters` 字段。章节服务对空结果需要短 TTL/错误区分或显式刷新策略；冷缓存并发可增加按书 single-flight。修复下载取消时要在**取消开始时**取消 OkHttp Call，而非等阻塞调用结束。文件只在可确认完整时发布。

**潜在回归**：不恰当的空列表负缓存 TTL 会让新章节长期不可见；过度 single-flight 若把一个调用方取消传播给共享工作，会取消其他仍需要结果的等待者；取消时清理临时文件不能误删同章节的新一代任务文件。

## 建议的实施次序

1. **先补回归测试并建立请求计数基准**：用 MockWebServer/假扩展源区分解析 API 请求、CDN 文件请求、章节列表请求；测试 direct、HLS、WebDAV 不同路径。
2. **修错误表示和状态传播**：让解析失败保留 HTTP/源端错误类型及 Retry-After，取消“失败 → 假 404”的混淆；为 CDN 429 与过期签名区分分支。
3. **修预取数据来源和状态机**：从章节存储读 shelf 章节；限流后冷却/停止；设置关闭时取消在途链；失败章节不应每个周期立即重复。
4. **修手动缓存续跑与取消**：限流停止当前任务、阻塞请求可及时取消、应用启动续跑受冷却控制；部分进度不能无限清零失败预算。
5. **重构 HLS 延迟解析并修刷新计数**：确认未播放零源请求、点击播放可正常解析并区分 HLS/direct；失败及相同死链也计入有限预算。
6. **补低优先级缓存边界**：章节空结果/并发 miss、未知长度文件校验、token origin 校验、播放地址淘汰竞态及 epoch 清理。

## 推荐的回归测试清单

- **限流计数**：源 API `audio` 返回 429 时，断言解析 API 请求次数符合新策略；同一 429 不因 Media3 把合成 404 而重试。
- **CDN 与地址刷新**：CDN 429 不触发 `invalidateStreamUrl()`；过期签名 401/403/404/410 的刷新次数有上限，重复死链及解析失败也消耗尝试预算。
- **弱网与错误分类**：连接超时/IO 断开有界重试；业务 4xx、无音频响应不重复重试；检查 `Retry-After` 秒数和日期格式。
- **加载策略作用范围**：确认在线源限流策略不意外关闭 WebDAV、HLS manifest/segments/key 或正常 progressive 下载的必要弱网重试。
- **预取章节来源**：构造 `shelfBook.chapters` 为空、`OnlineChapterStore` 有列表的书，确认自动预取可以找到下一集。
- **预取冷却/关闭**：一次 429 后不得每个默认间隔重复请求；关闭设置时在途预取取消；普通单集内容错误不会导致整本永远失去后续预热。
- **HLS 延迟路径**：仅打开/暂停播放器不发 `audio` 解析请求；点击播放后 m3u8 由 HLS factory 播放，普通 MP3/其他 direct URL 仍正常；自动切集、seek 和过期 URL 保持进度。
- **手动缓存续跑**：429 后任务冷却而非 5 秒内持续处理；有部分成功的任务不会每次启动无限自动重试；显式手动重试仍能继续。
- **取消/清除**：用阻塞响应头和慢速响应体模拟取消，断言取消后 socket/请求及时结束、无完整文件误发布，清缓存后旧任务不能重新生成缓存。
- **章节列表缓存**：同一本书并发冷请求只发一次；短暂空章节响应不会在进程中无限期阻止恢复；刷新后缓存正确更新。
- **下载完整性及认证**：未知 Content-Length 的中途断开不能发布为完整文件；token 只发到完全匹配的 origin。

## 验证记录与限制

本次重新运行了在线模块测试，以及播放器模块中与预取/VoicePlayer 相关的测试：

```text
BUILD SUCCESSFUL
core:online：118 tests，0 failures，0 errors，0 skipped
core:playback：25 tests，0 failures，0 errors，0 skipped
```

命令在配置 `ANDROID_HOME=C:\Users\11754\AppData\Local\Android\Sdk` 后离线运行。测试证明现有测试集通过；它们并未覆盖本报告列出的所有发现。未运行真实 CDN/源站限流、未做设备播放/HLS 实测，也未运行全库 `voiceUnitTest` 或完整 APK assemble。因此以上请求计数和生产影响仍需按清单补测试及实机确认。

本文件只记录审查结果与推荐方案；**没有修改业务代码**。
