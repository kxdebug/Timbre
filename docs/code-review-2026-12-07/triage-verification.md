# 四项高风险发现的独立反证核查

核查范围为当前工作区 [online 报告](parts/online.md) 的 OL-01、OL-02，[playback 报告](parts/playback.md) 的 PB-01，以及 [scanner 报告](parts/scanner.md) 的 SCN-02。独立追读实现、DI、页面入口、异常处理与已有合成探针；没有修改任何生产/测试文件或其他代理报告，没有运行 Gradle、探针或删除命令，也没有访问应用数据。

本轮结论均为**静态核查**。既有探针的 stdout 属于其原执行环境的证据，不能升级为本轮运行结果或 Android 实测。

| 项目 | 结论 | 分级建议 | 证据所能支持的表述 |
|---|---|---|---|
| OL-01 | 接受 | 保留 P1 | 持有非空服务器 token、根型 base 等满足字符串前缀条件时，普通音频和缓存的首个跨 origin 请求会附带该 token。 |
| OL-02 | 需收窄 | 保留 P1 的越界删除风险 | 点段可扩大删除范围；须补足中间目录存在、页面按钮状态与 Android 路径遍历条件。不能写成“必定删除所有缓存/整个 filesDir”。 |
| PB-01 | 接受 | 保留 P1 | 主线程 onDestroy 的 flush 一旦挂起并需要恢复到 Main，就与 runBlocking 构成循环等待；不是每次销毁都必现。 |
| SCN-02 | 接受 | 保留 P1 | 进入 MP4 媒体分析时，极短文件的已识别 box 长度可在 EOF/父边界验证前触发约 GB 级数组扩容；OOM 的具体阈值依赖设备。 |

## OL-01：接受，已有同源保护没有覆盖这两条请求构造路径

**最小缺陷证据：** [OnlineStreamingDataSource.kt:247–250](../../core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L247-L250)，[OnlineChapterDownloader.kt:212–215](../../core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt#L212-L215)。

真实入口已核对：扩展 audio 返回值只要求 http(s)，见 [SourceContract.kt:112–117](../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SourceContract.kt#L112-L117)；后端原样构造 `ResolvedStream`，见 [ExtensionSourceBackend.kt:268–272](../../core/extension/src/main/kotlin/voice/core/extension/ExtensionSourceBackend.kt#L268-L272)。catalog 成功分支直接传递该对象，见 [OnlinePlaybackCatalog.kt:968–977](../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L968-L977)。正式播放器将 online URI 路由到注入的 OnlineDataSourceFactory，见 [PlaybackModule.kt:68–75](../../core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt#L68-L75) 和 [OnlineSourceGraph.kt:204–215](../../core/online/src/main/kotlin/voice/core/online/OnlineSourceGraph.kt#L204-L215)。手动缓存真正调用同一下载器，见 [OnlineBookCacheManager.kt:706–711](../../core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L706-L711)；自动预读同样调用它，见 [OnlineAutoPrefetcher.kt:248–256](../../core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt#L248-L256)。

反证结果：

- [OnlineStreamAuthProvider.kt:52–56](../../core/online/src/main/kotlin/voice/core/online/OnlineStreamAuthProvider.kt#L52-L56) 的 scheme/host/port 防护确实存在，但上述两个构造点都不调用它；它的测试通过不能证明普通流/下载路径安全。
- [OnlineSourceGraph.kt:175–180](../../core/online/src/main/kotlin/voice/core/online/OnlineSourceGraph.kt#L175-L180) 的真实 streaming client 没有另一个拦截器移除首跳头部。URL 策略只在证书回退时改 scheme，见 [OnlineStreamUrlPolicy.kt:36–39](../../core/online/src/main/kotlin/voice/core/online/OnlineStreamUrlPolicy.kt#L36-L39)，不验证 origin。
- 配置 base=`https://fm.example.com`，目标=`https://fm.example.com.evil.test/audio.mp3` 时，字符串条件成立，而解析后的 host 不同。这里不需要重定向，所以跨 origin 重定向剥离机制不是防护。
- 需要保留前提：已有非空 token；示例 base 为主机根地址；普通音频没有命中本地缓存；源没有显式提供另一个 Authorization 覆盖应用头。HLS 有独立路径，不应把结论扩展为所有 HLS 请求都泄漏。

原报告的核心条件与影响成立，无须降级。该结论不依赖本轮发请求或推测第三方域名会如何响应。

## OL-02：接受越界风险，收窄“全删”以及原清理复现步骤

**最小缺陷证据：** [OnlineChapterFileCache.kt:185–187](../../core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt#L185-L187) 保留完整点段；[OnlineChapterFileCache.kt:133–135](../../core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt#L133-L135) 用原始 File 检查存在并调用 Kotlin `deleteRecursively`。生产代码没有先 canonicalize，也没有范围验证。

输入与破坏性入口成立：搜索 ID 校验只拒绝空白，见 [SourceContract.kt:169–177](../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SourceContract.kt#L169-L177)；[OnlineUri.kt:29–34](../../core/online/src/main/kotlin/voice/core/online/OnlineUri.kt#L29-L34) 按字符串拆段，没有消除或拒绝 `.`/`..`。备份贡献者只检查 source/bookId 非空白及播放参数，见 [OnlineShelfBackupContributor.kt:138–147](../../core/online/src/main/kotlin/voice/core/online/OnlineShelfBackupContributor.kt#L138-L147)；[OnlineSourceService.kt:319–345](../../core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L319-L345) 直接写入记录。书架删除在线书无条件先调用清理，见 [DeleteBookViewModel.kt:126–129](../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt#L126-L129)，不要求这本书已有音频。清理管理器最终直接传递解析出的 source/bookId，见 [OnlineBookCacheManager.kt:396–411](../../core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L396-L411)。

### 反证一：canonical 目标相同，不代表原始路径在 Android 上可访问

设 R=`filesDir/online_chapters`、S 为正常 source 的已编码目录名：

| 输入 | 原始删除路径 | Android/Linux 必须补充的存在条件 |
|---|---|---|
| source=S，bookId=`..` | `R/S/..` | 中间分量 `R/S` 必须已存在且为目录；仅 R 存在不够。 |
| source=`..`，bookId=`.` | `R/../.` | R 必须已存在且为目录；仅 filesDir 存在不够。 |

Android/Linux 按路径分量解析；中间分量缺失时，后面的 `..` 不会把这个缺失自动修好。代码第 134 行的 `exists()` 会直接阻止本次删除。因此，“先缓存任意其他书”应改为“先让对应 source 目录存在，例如先缓存**同源**另一书”；特殊恢复用例则至少需要已有缓存根 R。DI 只构造 File，并未主动创建 source 目录，见 [OnlineSourceGraph.kt:99–103](../../core/online/src/main/kotlin/voice/core/online/OnlineSourceGraph.kt#L99-L103)。

### 反证二：真实 bottom-up 遍历仍使用带点段的子路径，删除前缀会改变后续可达性

Kotlin 的 `deleteRecursively` 通过 FileTreeWalk 自下而上访问原始 File 路径。不能把原始 `R/S/..` 先转换成 R，再用规范化 R 遍历的删除模型视为完全等价。

对 `R/S/..`，访问子项时路径仍形如 `R/S/../otherSource`。一旦 bottom-up 遍历删除了 S 本身，后续仍依赖中间分量 S 的路径可能无法访问；其他 source 的数据不保证继续被删除。这里并非断言迭代器一定抛错或立刻终止，而是后续 `isDirectory/listFiles/delete/exists` 可以因中间分量消失而失效。S 自己的子树会在删除 S 前被遍历，所以“可误删同源旁书缓存”仍有直接依据。

对特殊恢复路径 `R/../.`，当遍历删除 R 后，尚未遍历的 `R/.././datastore` 等路径也可能失去可达性。若 datastore/封面等兄弟目录先于 R 被访问，则可能已经遭到删除；若 R 先被删除，则这些后续目录可能保留。删除范围取决于文件系统遍历顺序、权限和并发状态，**不能保证整个 filesDir 全部被删**。删除函数的布尔成功值也不能证明所有规范化目标下的对象都消失。

### 反证三：清理按钮另有计数门控，原复现缺一步

[OnlineBookActionsDialogs.kt:1005–1007](../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/onlineActions/OnlineBookActionsDialogs.kt#L1005-L1007) 只有下载中或 `cachedCount>0` 时启用清理。`cachedFileCount` 对点段目标只数当前层的 `.audio` 普通文件，见 [OnlineChapterFileCache.kt:107–108](../../core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt#L107-L108)。仅把 ID=`..` 的书加入书架，即使同源别书已有嵌套缓存，也未必使该按钮可点。

可靠的静态复现应改用已核实的**删除书籍确认入口**：同源普通书先有缓存，加入 ID=`..` 的书，随后确认删除这条记录，删除入口仍会调用越界清理。若坚持使用“清理缓存”按钮，还须先让这条特殊记录有缓存文件/运行任务，使计数门控成立。恢复 source=`..`、bookId=`.` 的用例继续使用删除记录入口，并明确 R 已存在。

### 既有 Java 探针的证明边界

已读 [OnlinePathProbe.java](evidence/online/OnlinePathProbe.java)、[精确命令](evidence/online/path-probe-command.txt) 和 [原 stdout](evidence/online/path-probe-stdout.txt)，没有重跑。

需精确区分：当前探针**不是直接删除 canonical File**。第 [38–43 行](evidence/online/OnlinePathProbe.java#L38-L43) 的 canonical 值用于断言边界，实际传给 `deleteBottomUp` 的仍是 raw target。这一点不能误述。但它用的是 [19–23 行](evidence/online/OnlinePathProbe.java#L19-L23) 自写 Java 递归函数，在 Windows/JDK 上执行，既没有调用应用类，也没有调用 Android 上的 Kotlin FileTreeWalk。Windows 路径处理与 Android/Linux 的中间分量解析也存在差异，因此原 stdout 的旁书/datastore 哨兵消失只能证明该**合成环境中的结果**，不能证明 Android 上“必然全删”。

**建议采用的最终措辞：**“完整点段可扩大清理对象；在所需中间目录存在且路径仍可访问时，删除一条在线书记录可能误删同源旁书缓存，特制恢复记录还可能删除缓存根之外先被访问的应用持久数据。具体范围取决于实际 Android 遍历顺序，未证明全部 filesDir 都被删除。”

建议保留 P1 越界删除发现，撤掉“删除所有缓存”的无条件标题与全删暗示，修正入口步骤。没有 Android/Kotlin 实测之前，不把 Windows 哨兵结果当作删除范围的定量证明。

## PB-01：接受，Main continuation 与阻塞销毁存在循环依赖

**最小证据：** [PlaybackService.kt:59–64](../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt#L59-L64)。[71–74 行](../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt#L71-L74) 证实真实 `onDestroy → release` 调用；应用已注册该服务，见 [manifest:68–77](../../app/src/main/AndroidManifest.xml#L68-L77)。

独立核查的等待链：

1. Android 服务主线程进入 `onDestroy`，执行 `runBlocking`，主 Looper 不再正常处理 Handler continuation。
2. [PositionUpdater.kt:126](../../core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L126) 在 `Main.immediate` 中执行整个 flush。生产 DI 返回默认 [DispatcherProvider](../../app/src/main/kotlin/voice/app/di/AndroidModule.kt#L47-L50)，默认值见 [DispatcherProvider.kt:8–12](../../core/common/src/main/kotlin/voice/core/common/DispatcherProvider.kt#L8-L12)。在当前已为主线程时，开始阶段可以内联执行，**不能据此推断后续恢复也无需 Main 调度**。
3. flush 等待 [PositionUpdater.kt:157–162](../../core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L157-L162) 的仓库更新，后者最终执行 [BookContentRepoImpl.kt:89–92](../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt#L89-L92) 的 DAO 写；DAO 明确是 [suspend insert](../../core/data/api/src/main/kotlin/voice/core/data/repo/internals/dao/BookContentDao.kt#L16-L17)。[PersistenceModule.kt:37–39](../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/PersistenceModule.kt#L37-L39) 使用常规 Room 构造，没有同步主线程写入替代路径。
4. 一旦该异步写入/锁等待挂起，flush 继续执行需要恢复到 Main；Main 正阻塞等待 flush 完成。`runBlocking` 的自身 BlockingEventLoop 不等于 Android Main Looper，因此不能自行消费这个恢复消息。

`NonCancellable` 不改变 dispatcher；`runCatching` 只在结束/抛错后生效，二者均不能解开循环。任务移除时的另一次异步 flush 也不保证该写无需挂起，甚至可能先持有同一仓库锁。

边界应保留：没有当前项、直播被排除、无可保存 BookId、前置失败直接返回、或保存完全未挂起时，不推出死锁。原报告已把“可保存项 + 发生实际挂起/等待”作为条件，接受其 P1，不应改成每次 service 销毁必现。本轮没有制造主线程阻塞或运行服务测试。

## SCN-02：接受，父边界与 EOF 验证都晚于可信长度扩容

**最小证据：** [Mp4BoxParser.kt:107–113](../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxParser.kt#L107-L113)。

真实入口成立：[SupportedAudioFormats.kt:14–21](../../core/data/api/src/main/kotlin/voice/core/data/SupportedAudioFormats.kt#L14-L21) 接受相应后缀；[MediaAnalyzer.kt:61–67](../../core/scanner/src/main/kotlin/voice/core/scanner/MediaAnalyzer.kt#L61-L67) 按 URI/文件名决定 MP4，并在 Media3 fallback 前调用自有提取器。[MdhdVisitor.kt:12](../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/visitor/MdhdVisitor.kt#L12) 的精确路径就是 `moov/trak/mdia/mdhd`，因此不需要未知 visitor 或音频数据来走到大数组分支。

可以静态构造仅 32 字节的头序列来证明执行顺序，无须实际制作或运行样本：moov 声明 32 字节，trak 声明 24 字节，mdia 声明 16 字节，末尾 mdhd 声明 `0x40000000` 字节。进入 mdhd 分支时 payload 为 `0x3FFFFFF8`，不超过 Int.MAX_VALUE；代码先 `scratch.reset(payload)` 扩容，再调用 `readFully`。尽管父盒在第 32 字节已结束、实际 payload 完全不存在，[Mp4BoxParser.kt:93–105](../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxParser.kt#L93-L105) 没有先将 payloadEnd 与 parentEnd 或文件剩余大小比较。[Mp4BoxInput.kt:29–31](../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxInput.kt#L29-L31) 还忽略了 DataSource.open 返回的长度，EOF 只能在后续读时发现。

反证结果：Int.MAX_VALUE 上限挡不住约 1 GB 分配；meta 的 full-box 跳过与此 mdhd 路径无关；标签内部长度检查也在整盒读入之后。提取器 [47–51 行](../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4ChapterExtractor.kt#L47-L51) 和调用者 [ChapterParser.kt:218–223](../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L218-L223) 只捕获 Exception，不能把 OutOfMemoryError 变成可恢复的分析失败。

需要明确的入口边界：必须实际进入媒体分析；[ChapterParser.kt:94–95](../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L94-L95) 的 filename-only 分支及 [196–206 行](../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L196-L206) 的有效旧缓存/跳过分析分支可能绕开这个解析器。普通本地新导入或属性变化后重分析仍能到达；远端则须在实际进行元数据分析的条件下触发。自动启动扫描还受 [MediaScanTrigger.kt:85–89](../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanTrigger.kt#L85-L89) 的网络策略约束，不能写成每次启动都无条件崩溃。

接受 P1 的“极短文件可诱导巨型分配并造成 OOM”风险；约 GB 级分配要求可由代码顺序确认，具体设备是否 OOM、崩溃栈及自动重现仍没有运行证据。
