# core/online 全量代码审查（2026-12-07）

本报告只依据当前工作区。先完整阅读了 [AGENTS.md](<AGENTS.md>) 与 [架构说明](<docs/architecture.md>)，再用 glob 枚举文件，排除整个构建产物目录，以 read 分段完整阅读模块内 **59 个文件：38 个生产源码、20 个测试源码、1 个构建脚本**。模块内没有源码 manifest；同时检查了应用 [manifest](<app/src/main/AndroidManifest.xml>)、[library 插件](<plugins/src/main/kotlin/LibraryPlugin.kt>)、[共享构建配置](<plugins/src/main/kotlin/baseSetup.kt>)、[模块注册](<settings.gradle.kts>) 和 [版本目录](<gradle/libs.versions.toml>)。没有修改生产或测试文件，没有启动代理，也没有采用旧审查报告。

逐文件范围见 [覆盖清单](<docs/code-review-2026-12-07/coverage/online.json>)；模块内文件全部为 full。跨模块只对实际读取的范围声明覆盖，未读全的文件标为 partial。full 表示全文静态审阅，不表示所有行为已经运行验证。

本次保留 **12 项可行动发现：P1 2 项、P2 9 项、P3 1 项；没有确认的 P0**。下列复现步骤除明确列出的合成路径实验外，均为从入口到结果的静态推演，不能视为 Android 实测结果。

## 静态发现

### OL-01 · P1 · 普通音频与缓存下载仍用 URL 前缀决定是否发送服务器令牌

- **最小定位：**[OnlineStreamingDataSource.kt:249–250](<core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L249-L250>)；同根因见 [OnlineChapterDownloader.kt:214–215](<core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt#L214-L215>)。
- **触发与影响：**设备保留已配置下载站的 bearer token，任一在线源返回与服务器地址具有字符串前缀关系的其他 origin。普通播放和手动/自动缓存会把下载站 token 发送给该目标，造成令牌泄露。服务器地址取根 URL 时，`https://fm.example.com.evil.test/audio.mp3`、`https://fm.example.com@evil.test/audio.mp3` 以及不同端口均可触发。
- **复现：**配置 base=`https://fm.example.com`、token=`secret`；令源的 audio 阶段返回上述第一条地址；播放一个未缓存的普通音频章节，或对它启动缓存；目标请求将带 `Authorization: Bearer secret`。
- **调用与证据：**[扩展源返回直链](<core/extension/src/main/kotlin/voice/core/extension/ExtensionSourceBackend.kt#L268-L272>) → [音频合同仅要求 http(s)](<core/extension-engine/src/main/kotlin/voice/core/extension/engine/SourceContract.kt#L112-L117>) → [catalog 返回原始流](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L968-L977>) → [生产数据源装配](<core/online/src/main/kotlin/voice/core/online/OnlineSourceGraph.kt#L204-L227>) 或 [共享下载器](<core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt#L205-L223>)。URL Builder 不会使 `.evil.test` 变成配置域名。
- **已排除的防护：**[OnlineStreamAuthProvider.kt:65–77](<core/online/src/main/kotlin/voice/core/online/OnlineStreamAuthProvider.kt#L65-L77>) 已比较 scheme、host、有效端口；[相关测试](<core/online/src/test/kotlin/voice/core/online/OnlineStreamAuthProviderTest.kt#L54-L75>) 也覆盖伪装主机与不同端口。但普通音频与下载器没有调用它。OkHttp 的跨 origin 重定向剥离也不保护发出的第一跳。
- **根因与修复方向：**两套请求构造重复实现了不安全的 origin 判断。统一复用同源授权逻辑，拒绝空 base，并对实际请求 origin 决定授权；继续保留源显式声明的独立认证头语义。
- **建议验证：**对播放、手动缓存、自动缓存分别增加伪装主机、userinfo、不同端口、正常同源和跨域重定向用例，检查目标收到的头。此项为静态确认，未发真实网络请求。

### OL-02 · P1 · 点段 ID 使删除对象越出单书目录，可能误删旁书缓存和应用持久数据

- **最小定位：**[OnlineChapterFileCache.kt:185–187](<core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt#L185-L187>)；删除落点见 [133–135 行](<core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt#L133-L135>)。
- **触发与影响：**`URLEncoder` 保留 `.`、`..`。设 R 为缓存根、S 为正常源的已编码目录：`bookId=".."` 生成原始删除路径 `R/S/..`；在 Android/Linux 上，R/S 必须已存在且为目录，后续点段才可访问父目录。该路径可使删除一条书记录误删同源旁书缓存。备份恢复还接受 `source="..", bookId="."`，生成 `R/../.`；在 R 已存在时，它可能删除缓存根外先被遍历的 datastore、封面等应用持久数据。生产删除始终使用带点段的原始路径：遍历中一旦 S 或 R 被删，后续子路径可能失去可达性，实际损失取决于遍历顺序、权限和并发状态，**未证明所有缓存或整个 filesDir 都会被删除**。
- **真实入口：**[搜索合同:55–68](<core/extension-engine/src/main/kotlin/voice/core/extension/engine/SourceContract.kt#L55-L68>) 用 [stringField:164–177](<core/extension-engine/src/main/kotlin/voice/core/extension/engine/SourceContract.kt#L164-L177>) 校验 ID，只拒绝空白，`..` 可以通过；[扩展后端:209–217](<core/extension/src/main/kotlin/voice/core/extension/ExtensionSourceBackend.kt#L209-L217>) 原样传递 bookId；[搜索对话框:334–346](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L334-L346>) 加入书架。恢复的 [139–143 行](<core/online/src/main/kotlin/voice/core/online/OnlineShelfBackupContributor.kt#L139-L143>) 也没有拒绝点段。[删除书籍确认:126–129](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt#L126-L129>) 对在线记录无条件调用 [clearBook](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L396-L414>)，不要求该特殊记录已有音频。
- **复现：**静态复现采用删除书籍确认入口：先缓存**同一源**的正常旁书，确保 R/S 目录存在；令该扩展搜索返回非空标题、ID 为 `..` 且章节非空的书并加入书架，然后确认删除这条特殊记录，清理将以 `R/S/..` 遍历。另一条路径要求先已有缓存根 R，再从受控备份恢复 source=`..`、bookId=`.` 的在线记录，并确认删除该记录；缓存根外哪些目录会受影响取决于其访问顺序。若使用“清理缓存”按钮，还须先满足下载中或 cachedCount>0 的启用条件，单纯加入点段记录和缓存嵌套旁书不足以保证按钮可点。
- **已排除的防护：**[缓存按钮:1005–1007](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/onlineActions/OnlineBookActionsDialogs.kt#L1005-L1007>) 的计数门控限制了原清理步骤，但不保护上述无条件删除入口。书 URI 使用独立段编码，但 [OnlineUri.enc](<core/online/src/main/kotlin/voice/core/online/OnlineUri.kt#L77-L88>) 也保留点；[解析](<core/online/src/main/kotlin/voice/core/online/OnlineUri.kt#L29-L34>) 不拒点段；[BookId](<core/data/api/src/main/kotlin/voice/core/data/BookId.kt#L13-L19>) 的字符串构造不清理点段，[HTTP URL 规范化](<core/data/api/src/main/kotlin/voice/core/data/RemoteUrl.kt#L18-L24>) 对 online URI 直接返回原值。`safe` 对斜杠和长 ID 的处理不保护完整点段。[现有路径测试](<core/online/src/test/kotlin/voice/core/online/OnlineChapterFileCacheTest.kt#L15-L21>) 只测斜杠，并检查未规范化的字符串前缀。
- **根因与修复方向：**URL 编码被当作安全的文件系统分段编码，清理前没有验证解析后的目录边界。使用无点段歧义的稳定编码/哈希表示所有目录段，并在删除前校验目标处于精确缓存子树；输入边界同时拒绝空段、`.`、`..`，妥善迁移已有缓存路径。
- **验证证据：**下文 R-01 是既有的 Windows/JDK 合成实验；其中 canonical target 用于边界断言，实际传给自写 `deleteBottomUp` 的仍是 raw target。其旁书及 datastore 哨兵消失只证明该合成环境的结果，不能证明 Android/Kotlin FileTreeWalk 会删除规范化目标下的全部文件。输入可达性、删除入口和上述存在条件由静态调用链及 [独立反证核查](<docs/code-review-2026-12-07/triage-verification.md#L29-L68>) 支持；本次修订没有新增运行验证。建议后续在受控 Android/Kotlin 临时目录中分别验证中间目录缺失、存在以及不同遍历顺序下的隔离边界。

### OL-03 · P2 · 源忽略 Range 返回 200 时，拖动进度从文件头读取而非目标偏移

- **最小定位：**[OnlineStreamingDataSource.kt:67–74](<core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L67-L74>)。
- **触发与影响：**可播放的 CDN 不支持 byte range，或代理忽略 Range。ExoPlayer 对非零 position 重新打开时，数据源把完整响应的开头当成所请求位置，造成拖动后重播、音频与进度不对应，部分格式会提取失败。
- **复现：**音频端点对所有请求返回 `200` 和完整文件；播放后拖动到中段。也可用 `DataSpec(position=100)` 打开已知字节序列，观察首个 read 得到第 0 字节而非第 100 字节。
- **调用与证据：**[PlaybackModule.kt:65–81](<core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt#L65-L81>) 开启常码率 seeking，online URI 路由到本数据源；[请求:252–256](<core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L252-L256>) 发送 Range，但 [openResponse:163–164](<core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L163-L164>) 把全部 2xx 直接作为成功，随后 open 从响应体第 0 字节读取，没有跳过 `dataSpec.position`，也没有校验 Content-Range。
- **已排除的防护：**[本地缓存分支:107–119](<core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L107-L119>) 使用 FileChannel 精确定位，已保护本地文件。路由层 [RoutingDataSource.kt:27–33](<core/playback/src/main/kotlin/voice/core/playback/session/RoutingDataSource.kt#L27-L33>) 仅转发，不补偏移；普通流分支也没有包裹会自动处理 Range 的上游数据源。[现有数据源测试](<core/online/src/test/kotlin/voice/core/online/OnlineStreamingDataSourceTest.kt>) 只覆盖错误与重解析。
- **根因与修复方向：**发送 Range 被等同为服务器已经按 Range 裁剪。对 206 校验返回范围；对 200 与非零 position 精确跳过所需字节并相应调整可读长度，或采用具备完整 Range 语义的 HTTP 数据源。
- **建议验证：**分别覆盖 200 忽略 Range、正确 206、错误起点 206、偏移到/超过 EOF、有限 length。此项仅静态确认。

### OL-04 · P2 · 目录刷新完成时会把请求开始前的旧播放进度写回

- **最小定位：**[OnlinePlaybackCatalog.kt:352–355](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L352-L355>)。
- **触发与影响：**刷新源目录期间仍在播放、拖动或切章。完成后持久位置被旧快照覆盖；如果旧章被源删除，代码还可能清掉一个本来仍有效的新会话位置，导致重新进入或冷启动跳回旧章/第一章。
- **复现：**书处于 c2；发起慢目录刷新；等待期间切到仍存在的 c3 并让位置保存，再暂停或切到其他书；最后让刷新返回。记录将回到刷新前 c2 的位置。若新目录删除 c2、保留 c3，则刷新按旧 c2 判定“位置失效”，清空持久和内存位置。
- **调用与证据：**[界面刷新入口](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/onlineActions/OnlineBookActionsViewModel.kt#L78-L87>) 不阻止播放。方法在 [307 行](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L307>) 抓取 shelf，经过源请求后，在 [324 行](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L324>) 仍用旧 shelf 计算存活；DataStore transform 虽拿到最新 book，却写入旧 shelf 的 chapter/position；[367–370 行](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L367-L370>) 再按旧判断移除会话位置。[PositionUpdater](<core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L148-L156>) 可在请求期间继续更新它。
- **已排除的防护：**章节时长在 store 锁下合并，失败/空目录也保留旧列表；这些保护没有覆盖位置快照。现有 [刷新保留位置测试](<core/online/src/test/kotlin/voice/core/online/OnlinePlaybackCatalogTest.kt#L478-L508>) 在网络期间不改变位置。
- **根因与修复方向：**跨网络等待持有位置快照。应在最终 updateData 内用最新 book 判断章节存活，保留其最新位置，并使会话位置清理与更新遵守同一版本/锁语义。
- **建议验证：**用可控挂起的 refresh，在挂起期间推进/切章并完成位置写入，分别返回保留旧章、删除旧章但保留新章的目录；检查 DataStore、livePosition 和冷启动组装结果。此项仅静态确认。

### OL-05 · P2 · 同进程恢复备份后，会话旧位置仍覆盖已恢复的位置

- **最小定位：**[OnlineSourceService.kt:331–332](<core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L331-L332>)；读侧覆盖点见 [OnlinePlaybackCatalog.kt:594–604](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L594-L604>)。
- **触发与影响：**本进程曾播放过该在线书，随后恢复其较早/其他位置的备份。界面报告恢复成功，但再次打开仍从恢复前的会话位置开始；下一次播放保存又把恢复结果覆盖，用户选择的恢复位置实际不生效。
- **复现：**播放 B 到 c3/90 秒，然后切去另一本书，使 B 不再收到播放器更新；恢复 B 的 c1/10 秒备份；保持进程不退出，再打开 B。catalog 仍取 positions[B] 的 c3/90 秒。
- **调用与证据：**[恢复确认](<features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupViewModel.kt#L781-L803>) → [WebDAV contributor 调用](<core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L576-L588>) → [接口默认重载](<core/data/api/src/main/kotlin/voice/core/data/backup/ShelfBackupContributor.kt#L38-L55>) → [在线恢复:161–164](<core/online/src/main/kotlin/voice/core/online/OnlineShelfBackupContributor.kt#L161-L164>) → restoreShelfEntry。该方法只更新书架 store，不通知 catalog。会话位置通过 [updatePosition:409–412](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L409-L412>) 保留；组装时明确优先于恢复后的持久值。
- **已排除的防护：**restoreShelfEntry 确实使用备份覆盖持久位置而非 addToShelf 的“保留设备位置”逻辑。问题是上层没有 reset/seek，也没有让 positions、pendingStarts 及进行中的位置持久任务失效；重新读取 shelf 并不能排除内存覆盖。现有 [恢复测试](<core/online/src/test/kotlin/voice/core/online/OnlineShelfBackupContributorTest.kt#L122-L138>) mock 了 service，未连接 catalog。
- **根因与修复方向：**恢复绕过了拥有会话位置的组件。通过统一恢复接口同步更新/失效该书的内存位置与待开始章节，防止旧异步保存回写；对当前播放书协调播放器重建或 seek。
- **建议验证：**用真实 service/store/catalog 组合执行“播放 B → 切书 → 恢复 B → 再组装 B”，断言恢复位置立即生效；另覆盖活跃播放和恢复前已排队保存。此项仅静态确认。

### OL-06 · P2 · 仅使用扩展源时，进程重启不会恢复未完成缓存任务

- **最小定位：**[ResumeOnlineCachingOnAppStart.kt:37–38](<core/online/src/main/kotlin/voice/core/online/ResumeOnlineCachingOnAppStart.kt#L37-L38>)。
- **触发与影响：**默认服务器开关为 false，仅安装并使用 .jdr 扩展源；缓存任务被持久化后进程退出。再次启动时任务始终不恢复，离线准备停在上次下载进度，持久请求也不会被消费。
- **复现：**保持下载站开关默认关闭，启用一个扩展源；给在线书启动尚未完成的多章缓存，结束进程后重开应用。缓存管理器的 resumePending 不被调用。
- **调用与证据：**[默认开关:48–53](<core/online/src/main/kotlin/voice/core/online/OnlineSourceGraph.kt#L48-L53>) 为 false；[isConfigured:72–79](<core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L72-L79>) 和 [扩展分派](<core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L107-L114>) 允许服务器未配置时工作；[搜索界面](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L95-L106>) 使用这套配置判断；但启动恢复仅看服务器开关。应用 [App.kt:24–26](<app/src/main/kotlin/voice/app/di/App.kt#L24-L26>) 调用 initializer 后，该 initializer 没有后续订阅或补恢复。
- **已排除的防护：**[管理器:353–365](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L353-L365>) 具备恢复实现，[现有测试](<core/online/src/test/kotlin/voice/core/online/OnlineBookCacheManagerTest.kt#L170-L208>) 直接调用它，因此绕过了错误门控；[service 的扩展源测试](<core/online/src/test/kotlin/voice/core/online/OnlineSourceServiceTest.kt#L280-L314>) 恰好确认 false 开关下扩展可用。
- **根因与修复方向：**服务器开关被误当成所有后端的总开关。按任务所属后端的可用性恢复扩展任务，并保留服务端关闭的语义及已有的 metered 二次确认。
- **建议验证：**在 enabled=false、有启用扩展、有持久请求的完整启动链上验证 resumePending 可达；同时验证服务端被关闭时不会恢复其任务。此项仅静态确认。

### OL-07 · P2 · 从搜索详情移除书架记录不会停止或清理该书缓存

- **最小定位：**[OnlineSourceService.kt:366–371](<core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L366-L371>)。
- **触发与影响：**用户从搜索结果的章节详情点“移出书架”，而该书有离线文件或进行中的手动缓存。记录消失后任务仍下载，已有音频和持久任务被遗留；用户失去书架入口，继续消耗流量和空间。启用启动恢复时还可再次下载已移除的书。
- **复现：**给书启动长缓存；再次搜索并进入同一本书详情，点击移出书架。观察记录已消失，但管理器中的下载继续，缓存目录没有被删除。
- **调用与证据：**[详情按钮:513–528](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L513-L528>) → [toggleShelf:342–344](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L342-L344>) → removeFromShelf。该方法只移除 booksStore、章节列表和封面。缓存循环 [631–677 行](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L631-L677>) 只检查 generation，移架没有改变它；[恢复执行:527–552](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L527-L552>) 允许书架记录缺失时向源加载列表。
- **已排除的防护：**[书架删除入口:126–140](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt#L126-L140>) 已先调用 cacheManager.clearBook；这套防护没有被搜索详情的移架路径复用。generation、写锁与 clearEpoch 也只有实际执行清理时才起作用。
- **根因与修复方向：**同一种移除行为存在两条不一致的生命周期路径。建立统一的移除用例，或让详情按钮复用取消任务、清除文件/持久请求及删除元数据的步骤，避免向 service 注入依赖它的 cache manager 形成循环。
- **建议验证：**分别从书架删除和搜索详情移架，断言下载中断、jobsStore 无请求、离线文件清理；再验证重启不会恢复已移除记录。此项仅静态确认。

### OL-08 · P2 · 手动缓存包含已预读章节时，没有把它提升为不会自动淘汰的手动文件

- **最小定位：**[OnlineBookCacheManager.kt:634–635](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L634-L635>)；预统计见 [564–568 行](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L564-L568>)。
- **触发与影响：**自动预读先存入某章，用户随后手动缓存包含它的窗口。管理器把该章计为已缓存并跳过，但 autoIndex 仍标为自动；后续配额淘汰或“清除预读缓存”会删除用户刚确认已手动缓存的章节，造成离线内容缺失。
- **复现：**预读 c2；把当前章设为 c2，手动缓存 1 章并等待完成；执行清除预读缓存。c2 被删除，手动缓存没有提供持久保留。
- **调用与证据：**[预读发布与登记:268–270](<core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt#L268-L270>) 将该章加入 autoIndex；手动路径对已有文件直接 continue，全类没有移除其自动所有权。之后 [clearAuto:147–152](<core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt#L147-L152>) 或 [预算淘汰](<core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt#L319-L335>) 按旧所有权删除它。两个操作都可由 [缓存界面](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/onlineActions/OnlineBookActionsViewModel.kt#L134-L150>) / [清除预读入口](<features/bookOverview/src/main/kotlin/voice/features/bookOverview/onlineActions/OnlineBookActionsViewModel.kt#L175-L180>) 触发。
- **已排除的防护：**手动新下载文件没有加入 autoIndex，确实能避开自动清理；问题只发生在手动窗口复用此前的自动文件时。[现有自动/手动隔离测试](<core/online/src/test/kotlin/voice/core/online/OnlineAutoPrefetcherTest.kt#L223-L242>) 创建的是两份不同章节，未覆盖所有权提升。
- **根因与修复方向：**“文件存在”与“手动保留”被合并成同一判断。为手动窗口内的已存在预读文件登记手动所有权；提升应与该章写锁及迟到的 recordAuto 协调，防止刚提升又被自动发布回写覆盖。
- **建议验证：**预读 → 手动缓存同一章 → 清除自动缓存/超预算淘汰，两种情况下该章都应保留，且自动字节统计正确。此项仅静态确认。

### OL-09 · P2 · 自动预读链只在开始时检查 Wi-Fi，间隔期间切到计费网络仍下载下一章

- **最小定位：**[OnlineAutoPrefetcher.kt:195–199](<core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt#L195-L199>)；继续传输的位置见 [248–256 行](<core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt#L248-L256>)。
- **触发与影响：**用户开启“仅 Wi-Fi”、章数设为 2；链在 Wi-Fi 启动，第一章完成后等待配置间隔，期间切换蜂窝网络。第二章不会复核网络，仍自动消耗计费流量；期间关闭预读开关也不会阻止已有链继续下一章。
- **复现：**设置 count=2、interval=120 秒、wifiOnly=true；启动预读，首章完成后断开 Wi-Fi、保留蜂窝网络；保持同一本书播放，等待间隔结束。第二章的 resolve 与音频下载继续执行。
- **调用与证据：**[设置界面支持章数 2](<features/settings/src/main/kotlin/voice/features/settings/player/PlayerSettings.kt#L200-L220>)，[ViewModel 持久化这些设置](<features/settings/src/main/kotlin/voice/features/settings/player/PlayerSettingsViewModel.kt#L103-L138>)。预读在 [289 行](<core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt#L289>) 等待间隔，循环内没有 readSettings/isMetered；调用方 [stillWanted:290–292](<core/playback/src/main/kotlin/voice/core/playback/player/OnlinePlaybackPreloader.kt#L290-L292>) 只比较书身份。[tickLoop](<core/playback/src/main/kotlin/voice/core/playback/player/OnlinePlaybackPreloader.kt#L184-L187>) 读到新设置也没有取消已运行的链。
- **已排除的防护：**链开始时 metered 防护有效，[相关测试](<core/online/src/test/kotlin/voice/core/online/OnlineAutoPrefetcherTest.kt#L85-L111>) 已覆盖。手动缓存另有按章询问逻辑，不能保护自动预读；下载前等待播放器缓冲也不复核计费状态。
- **根因与修复方向：**会随网络和设置变化的下载许可被缓存到整条链开始时。每次 resolve 和开始音频请求前重新读取有效设置与计费状态；必要时监听变化中止传输。保持默认不在计费网络静默预读。
- **建议验证：**首章结束后在虚拟间隔中切换 metered/关闭 enabled，再推进时间，断言第二章无 resolve 和 HTTP 请求。此项仅静态确认。

### OL-10 · P2 · HLS 历史会话累积后，当前章节的跨域分片/密钥丢失必需请求头

- **最小定位：**[OnlineHlsStreams.kt:87–98](<core/online/src/main/kotlin/voice/core/online/OnlineHlsStreams.kt#L87-L98>)。
- **触发与影响：**合法 HLS 源在与 playlist 不同注册域的 CDN 提供分片或密钥，并要求 Cookie/Referer。第一会话靠 singleOrNull fallback 能工作；播放过另一章节/源后，历史 session 仍保留，当前跨域请求匹配不到任一 playlist 域名且不再满足 singleOrNull，头变为空，章节返回 401/403 或无法解密。相同域不同章节使用不同认证头也会被全局“最近使用会话”混淆。
- **复现：**源 A playlist 在 `playlist-a.example.com`、分片在 `audio-a.example.net`，带所需 Cookie；随后打开源 B，playlist 在 `playlist-b.example.org`、分片在 `audio-b.example.edu`，也依赖自己的 Cookie。确保两本书 URL 已由 catalog 解析（例如缓存操作曾解析过），使它们通过正式 HLS media source 分支；B 的跨域请求得到空头，A 会话仍在注册表内。
- **调用与证据：**[扩展音频合同](<core/extension-engine/src/main/kotlin/voice/core/extension/engine/SourceContract.kt#L118-L138>) 允许这些头；[正式 HLS factory:58–65](<core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsMediaSourceFactory.kt#L58-L65>) 为每个 playlist remember；[HLS data source:29–44](<core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsDataSourceFactory.kt#L29-L44>) 每次按 URL 查询全局注册表。remember 只增加/替换当前章，trim 保留最多 8 个会话；生产代码没有调用 clear，切书不会移除旧会话。
- **已排除的防护：**[65–85 行的 host/domain 匹配](<core/online/src/main/kotlin/voice/core/online/OnlineHlsStreams.kt#L65-L85>) 能保护同域 CDN，却无法识别本例不同域的合法分片。服务器 bearer 的同源保护也不会补回脚本 Cookie/Referer。[测试](<core/online/src/test/kotlin/voice/core/online/OnlineHlsStreamsTest.kt#L26-L56>) 分别证明“单会话允许跨域”“多会话无匹配返回空”，没有验证连续播放下的组合。本项不重复播放器晚重建时选择错误 factory 的另一问题。
- **根因与修复方向：**请求头归属依赖全局 URL 猜测而不是具体 HLS 章节。让每个 HLS media source/data source 携带自己的会话头和授权范围，再按请求目标做必要的限制；不要用历史会话个数决定当前分片是否需要认证。
- **建议验证：**两个会话顺次播放，playlist 与 segment/key 分别跨无关域，确认各自头正确且不串源；同时覆盖同域不同路径的不同 Cookie。此项仅静态确认。

### OL-11 · P2 · 下载器在 Job 完成后才取消 socket，不能在取消开始时打断阻塞请求

- **最小定位：**[OnlineChapterDownloader.kt:196–198](<core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt#L196-L198>)。
- **触发与影响：**请求等待响应头或一次响应体 read 阻塞时，用户取消、清缓存或离开正在预读的书。普通 invokeOnCompletion 要等当前协程执行体真正结束；阻塞调用不结束，call.cancel 就不能及时触发。已取消任务继续占住下载槽/章节写锁，新的手动缓存或自动预读被阻挡，计费流量也无法及时停止。
- **复现：**受控服务器接收音频请求后不返回完整响应头；启动手动缓存，确认请求进入后取消；立即给其他书启动缓存。旧调用仍等网络超时，第二本卡在全局 downloadSlots；同章的新任务还会因 writeGuard busy 被跳过。
- **调用与证据：**[管理器取消:379–389](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L379-L389>) 只 cancel Job；[下载槽与写锁:700–725](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L700-L725>) 在 download 返回前保持占用；[streaming client:175–180](<core/online/src/main/kotlin/voice/core/online/OnlineSourceGraph.kt#L175-L180>) read timeout 为 60 秒且无总体 call timeout。普通 Job 完成回调并非注释声称的 `onCancelling=true`。循环的 ensureActive 位于阻塞 read 之前，不能打断已经发生的阻塞。
- **已排除的防护：**[clearBook:402–408](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L402-L408>) 用 2 秒 join 上限避免清理按钮久等，generation 和临时文件机制也阻止多数过期发布；它们没有取消网络或释放仍占用的槽。现有 [取消确认框测试](<core/online/src/test/kotlin/voice/core/online/OnlineBookCacheManagerTest.kt#L274-L292>) 没有进行中的阻塞 socket。
- **根因与修复方向：**把“进入取消状态”和“协程执行体完成”混为同一个回调边界。采用可取消的 OkHttp 桥接，在取消开始时调用 call.cancel，注册必须覆盖完整响应读取，并在 finally 解除；源 URL 解析中的阻塞请求也应采用一致的取消策略。
- **建议验证：**用可控响应头/响应体阻塞场景取消，确认不等 60 秒网络超时即可关闭调用、释放槽与写锁，随后任务能正常启动。此项仅静态确认，未把 API 语义推断标成运行实测。

### OL-12 · P3 · 暂停与退出的强制保存没有传入在线 catalog，最终几秒位置不会补落盘

- **最小定位：**[OnlinePlaybackCatalog.kt:417–420](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L417-L420>)。
- **触发与影响：**同章位置刚持久化不到 3 秒就暂停；后续没有播放器位置回调。最终位置只留在 positions，持久书架保留旧几秒。手动或自动备份读取旧记录，冷启动也只能恢复旧位置。正常播放期间损失通常小于一个 3 秒节流窗口，故定为 P3。
- **复现：**确认某章 10 秒位置已写盘，在 11–12 秒暂停；保持暂停并立即发起备份，或在此窗口内走退出保存。备份中的 positionInChapter 仍为约 10 秒；等待数秒不会自动补写，因为 catalog 没有延迟尾部 flush。
- **调用与证据：**[PositionUpdater.kt:88–97](<core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L88-L97>) 暂停/结束使用 force flush；但 [148–156 行](<core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L148-L156>) 调 updatePosition 时没有 force 参数，force 只传给之后的 Room 更新。[退出保存](<core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt#L55-L68>) 同样经过此入口。[在线备份:74–90](<core/online/src/main/kotlin/voice/core/online/OnlineShelfBackupContributor.kt#L74-L90>) 读取 DataStore，不读 positions；[后台暂停触发](<core/autobackup/src/main/kotlin/voice/core/autobackup/AutoBackupLifecycleInitializer.kt#L82-L97>) 的 [1 秒延迟](<core/autobackup/src/main/kotlin/voice/core/autobackup/AutoBackupPolicy.kt#L23-L24>) 不会使不存在的尾部写入发生。
- **已排除的防护：**切章会立即保存，正常播放也会继续推进节流写入；本例限定同章暂停后的最终状态。PlaybackService 的 NonCancellable/阻塞等待只等待 PositionUpdater 返回，[catalog 真正写入:449–463](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L449-L463>) 仍是独立 scope 的异步任务，不能把这条链等同为已完成在线落盘。此项与 OL-05 的恢复缓存失效是不同方向的问题。
- **根因与修复方向：**在线进度接口丢失强制/完成语义。提供 suspend 的 force flush 或尾部合并保存；暂停、退出及生成备份前能够等待最新在线位置落盘，继续对播放中的高频更新节流。
- **建议验证：**在 3 秒窗口内暂停后读取 store/创建备份，断言末次位置已保存；模拟慢 store 验证退出/备份等待的是实际写入完成。此项仅静态确认。

## 已检查并排除的边界

- 搜索/章节请求的失败处理、扩展源与服务端分派、音频解析失败类型均全文检查；源搜索失败展示和扩展脚本自身执行问题不在没有真实入口证据时追加发现。
- [HTTP 429 与 Retry-After](<core/online/src/main/kotlin/voice/core/online/OnlineSourceClient.kt#L247-L285>)、[音频冷却期](<core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L215-L229>)、[失效直链一次重解析](<core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L157-L191>)、[并发单次解析与 epoch](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L867-L935>) 已有实现和测试，不把“所有请求都无限重试”或“429 必然重新请求源”列作发现。
- [下载内容校验](<core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt#L72-L147>) 已拒绝明确错误内容、空文件和已知长度不完整传输；[写锁](<core/online/src/main/kotlin/voice/core/online/OnlineChapterWriteGuard.kt>) 防止两个下载者写同一临时文件。不能仅凭并发存在就认定文件一定损坏。
- [预算算法](<core/online/src/main/kotlin/voice/core/online/AutoCacheBudget.kt>) 与 [预算执行](<core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt#L306-L331>) 区分手动和自动文件，并在完整下载后删除超出总配额的单章。未实证的断电/原子文件替换窗口不列为独立缺陷。
- 手动缓存开始与中途切入 metered 时已有 [许可等待](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L823-L853>)，进程恢复不继承旧许可；相关测试已全文阅读。本报告 OL-09 针对独立的自动预读链。
- [验证码提取](<core/online/src/main/kotlin/voice/core/online/CaptchaExtractor.kt>)、[登录转换](<core/online/src/main/kotlin/voice/core/online/OnlineSourceClient.kt#L74-L98>) 与对应测试已完整读完；仅凭正则不支持未来 SVG 变体，不足以确认当前合同下存在可行动错误。
- [在线备份字段](<core/online/src/main/kotlin/voice/core/online/OnlineShelfBackupContributor.kt#L42-L60>) 不包含服务器 token/credential 或解析后的音频直链；[设置贡献](<core/online/src/main/kotlin/voice/core/online/OnlineShelfBackupContributor.kt#L253-L266>) 仅有预读配置。封面本地路径转图片/远程 URL、恢复选择、非有限播放参数、章节分拆迁移失败时保留内联章节均有明确防护；不把这些已防护项重报。
- 本模块构建依赖符合 core 方向，源码 manifest 缺席由 library 模块配置解释。应用 INTERNET、ACCESS_NETWORK_STATE 及 cleartext 配置已核对；未以 manifest 缺失、未运行本模块 Gradle 或格式问题代替功能缺陷。

## 运行验证与限制

**本代理未自行执行 Gradle；统一运行结果见 [../validation.md](<docs/code-review-2026-12-07/validation.md>)。** 主代理统一负责 `:app:testFreeDebugUnitTest` 与 `voiceUnitTest`，避免并发构建；本报告不把阅读到的测试或主代理的统一执行冒充为本代理逐项复现。

### R-01 · 点段路径的隔离合成实验

- 执行环境：工作区可用 JDK 的单文件 Java 启动方式；未调用 Gradle，未运行 Android 应用。已把当时执行的探针归档为 [OnlinePathProbe.java](<docs/code-review-2026-12-07/evidence/online/OnlinePathProbe.java>)，并保存 [精确运行命令](<docs/code-review-2026-12-07/evidence/online/path-probe-command.txt>) 与 [原始 stdout](<docs/code-review-2026-12-07/evidence/online/path-probe-stdout.txt>)；归档后没有重复运行。
- 该脚本复用生产编码 `URLEncoder.encode(...).replace("+", "%20")`、长度 100 的哈希分支与 `File(File(root, safe(source)), safe(bookId))` 拼接，在 Windows/JDK 上使用自写 Java 自下而上递归模型删除合成目录；未验证其与 Android/Kotlin FileTreeWalk 的行为等价，也非 Android 端到端复现。它只允许一个全新、固定的实验数据路径，每次删除前校验 canonical target 等于预期的合成根；从未读取或删除实际应用缓存。
- 精确执行命令（工作目录为仓库根）：`& 'D:\ling\JAVA1\bin\java.exe' '.review-tmp/online-dot-segment-probe-20261207/OnlinePathProbe.java' '.review-tmp/online-dot-segment-probe-20261207/data'`。
- 关键输出如下，省略的前缀均为独立实验目录：

```text
safe(dotdot)=..
safe(dot)=.
extension_book_dotdot canonical_target=.../files/online_chapters
extension_book_dotdot sentinel_before=true
extension_book_dotdot deletion_return=true
extension_book_dotdot sentinel_after=false
restored_source_dotdot canonical_target=.../files
restored_source_dotdot sentinel_before=true
restored_source_dotdot deletion_return=true
restored_source_dotdot sentinel_after=false
```

这证明编码/路径拼接本身不能维持目录隔离；合同和界面可达性仍由 OL-02 的工作区静态调用链证明。Android 上 Kotlin 删除行为、真实网络、旋转/重启、HLS CDN、流量切换及备份场景未在本代理内运行，仍需按各项建议建立针对性的回归用例。统一测试通过不等于这些未覆盖的输入和时序已被验证。
