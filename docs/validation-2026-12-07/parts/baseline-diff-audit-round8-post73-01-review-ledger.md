# post73 非测试逐文件hunk审核清单

绑定固定diff SHA-256 `3ecc8ed543ad26d09e574ebd4ae0f101dcd1613bfbde746f462b053e16401016`。逐hunk阅读范围为固定diff1–9503行，所有137个非测试文件与376 hunks实读。此清单不是全部源文件上下文或运行验证通过证明。

|序号|文件|diff范围 / hunk数|审阅记录|
|---:|---|---|---|
|1|[build.gradle.kts](<../../../app/build.gradle.kts>)|2–34 / 2|仅androidTest schema assets及已有catalog测试依赖，app身份/版本/签名/打包/release段与基准一致。|
|2|[MainActivity.kt](<../../../app/src/main/kotlin/voice/app/MainActivity.kt>)|35–50 / 1|APP-01仅为初始播放effect增加savedInstanceState空检查，保留导航与用户首屏设置。|
|3|[BaiduDriveProvider.kt](<../../../core/baidu/src/main/kotlin/voice/core/baidu/BaiduDriveProvider.kt>)|51–183 / 8|CLOUD-01移除作为身份凭据的路径缓存，回退重新取meta并要求唯一匹配fs_id；原鉴权/域策略未改。多一次meta请求是必要成本，非冗余回退。|
|4|[CloudDriveLibrary.kt](<../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt>)|184–199 / 1|CLOUD-05只移除没有folderChildren即跳过TTL的条件，成功时间戳及force判断保留。|
|5|[RemoteLibraryMutationGate.kt](<../../../core/common/src/main/kotlin/voice/core/common/RemoteLibraryMutationGate.kt>)|200–222 / 1|新增core单例非重入Mutex，DI构造和withLock是协调入口，需调用方遵守gate→shelf顺序；不能当无直接构造调用的死代码。|
|6|[ChineseNumeralNormalizer.kt](<../../../core/common/src/main/kotlin/voice/core/common/comparator/ChineseNumeralNormalizer.kt>)|223–242 / 1|解析失败保留整run后continue，避免二次处理旧char/跳字；解析成功路径仍append数值。|
|7|[AudiobookFolderSnapshot.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/folders/AudiobookFolderSnapshot.kt>)|243–260 / 1|三份集合区分登记、已解析、未解析，isComplete依未解析集合；普通data合同不是冗余包装。|
|8|[AudiobookFolders.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/folders/AudiobookFolders.kt>)|261–277 / 1|新增snapshot普通Flow成员，旧all保留，避免用过滤all伪造完整性。|
|9|[ShelfFolderImporter.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/folders/ShelfFolderImporter.kt>)|278–301 / 1|新增成员URL迁移合同，明确顺序/碰撞/同根/祖先边界；core合同支撑feature实现，无core→feature声明。|
|10|[BookContentRepo.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/repo/BookContentRepo.kt>)|302–344 / 2|getOrPut扩展改成员共锁，新增update/claim，不允许改变id；删除旧非原子扩展有对应调用方迁移。|
|11|[BookRepository.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/repo/BookRepository.kt>)|345–364 / 1|新增restoreBook一次提交及后置position发布，原公共方法保留。|
|12|[ChapterRepo.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/repo/ChapterRepo.kt>)|365–381 / 1|新增expectedDuration CAS更新合同，用于仍存在行，返回Boolean用于拒绝过期回调。|
|13|[RemoteLibraryMutationCoordinator.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/repo/RemoteLibraryMutationCoordinator.kt>)|382–393 / 1|新增core接口避免Delete feature依赖WebDAV实现，泛型block由生产binding提供。|
|14|[RemoteUrlMigration.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/repo/RemoteUrlMigration.kt>)|394–427 / 1|新增pending/commit/resume/ack及旧API保留，阶段语义不同，不把旧兼容API仅凭生产调用减少删除。|
|15|[RemoteUrlMigrationIntent.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationIntent.kt>)|428–443 / 1|持久owner/op/双prefix与不透明加密配置字段，为精确重放/确认所需。|
|16|[BookContentDao.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/repo/internals/dao/BookContentDao.kt>)|444–460 / 1|新增Room @UpdateExisting返回行数，拒绝旧身份INSERT；Room注解是隐式生成用途。|
|17|[BookmarkDao.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/repo/internals/dao/BookmarkDao.kt>)|461–491 / 2|allForChapters新增bookId限定并更新repo调用，章节重叠不串所有者。|
|18|[ChapterDao.kt](<../../../core/data/api/src/main/kotlin/voice/core/data/repo/internals/dao/ChapterDao.kt>)|492–508 / 1|UPDATE duration按id+expectedDuration，不写其他元数据，行数供CAS判断。|
|19|[62.json](<../../../core/data/impl/schemas/voice.core.data.repo.internals.AppDb/62.json>)|509–895 / 1|全文新增schema已读；新intent表owner主键/op唯一，旧五entity对象和FTS触发器与初始61结构比较完全相同。|
|20|[BookmarkBackupContributor.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/backup/BookmarkBackupContributor.kt>)|896–1000 / 6|三参成功映射限定恢复、空映射跳过、online映射重建chapter query；旧二参兼容保留而不是错误合并。|
|21|[AudiobookFoldersImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/folders/AudiobookFoldersImpl.kt>)|1001–1094 / 3|一次permission快照+未解析登记，取消传播，grant同时校验scheme/authority；all委托snapshot保留ABI。|
|22|[BookContentRepoImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt>)|1095–1235 / 4|内容创建/更新/claim/停用共mutex；更新UPDATE-only不复活迁移旧行，NC覆盖DAO成功到cache发布；显式DI provider替代注解绑定。|
|23|[BookRepositoryImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt>)|1236–1354 / 4|整库观察章节changes、原子update/restore/位置发布均已读；onStart先组装再订阅非重放changes的静态窗口单列，未动态确认。|
|24|[BookmarkRepoImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookmarkRepoImpl.kt>)|1355–1370 / 1|同事务查询改传book.id，配合DAO所有者合同，无旁支变化。|
|25|[ChapterRepoImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/ChapterRepoImpl.kt>)|1371–1422 / 1|写入/cache/changes统一dbMutex+NC，时长CAS后读当前行；非重放changes与首次onStart窗口需受控复现。|
|26|[LegacyStateClaimer.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/LegacyStateClaimer.kt>)|1423–1542 / 1|唯一文件根及完整章节映射、provider/volume真实路径、目标保护、书签与章节迁移同Room事务；未知/歧义返回null保留旧内容，失败不冒称迁完。|
|27|[RemoteUrlMigrationImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationImpl.kt>)|1543–1708 / 4|新intent与Room改ID同事务、owner冲突及前缀占用保护、resume不二次重写、ack精确字段；旧migrate禁止pending时另写，缓存→shelf顺序保留。|
|28|[AppDb.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/AppDb.kt>)|1709–1754 / 2|删56自动丢表spec，改显式迁移；新增intent entity/DAO和VERSION62，旧实体不删。|
|29|[PersistenceModule.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/PersistenceModule.kt>)|1755–1788 / 2|新增Singleton BookContentRepo provider注入真实claimer，旧RoomDatabase绑定保留；框架入口非无调用冗余。|
|30|[RemoteUrlMigrationIntentEntity.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/RemoteUrlMigrationIntentEntity.kt>)|1789–1820 / 1|Room entity与schema一致；普通toIntent方法当前源码搜索无调用，低收益候选仅限该方法，不能删Room实体。|
|31|[RemoteUrlMigrationIntentDao.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/dao/RemoteUrlMigrationIntentDao.kt>)|1821–1840 / 1|Room生成查询由AppDb暴露，实际升级/持久用例使用；生产raw SQL路径存在不代表DAO/实体可删。|
|32|[Migration32to34.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration32to34.kt>)|1841–1871 / 2|绑定从单值改贡献Migration Set，修注册缺口，迁移SQL主体未改。|
|33|[Migration34to35.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration34to35.kt>)|1872–1885 / 1|DELETE补正确占位符，传入-1语义保留。|
|34|[Migration35to36.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration35to36.kt>)|1886–1901 / 1|裸table名改SELECT * FROM，列读取与其他转换保留。|
|35|[Migration56.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration56.kt>)|1902–2080 / 1|旧四表先迁新表再drop；孤儿/冲突/重复/非法位置拒绝并事务保留旧库，可能阻止坏旧库打开为保留策略，不是静默清除。|
|36|[Migration61.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration61.kt>)|2081–2112 / 1|仅创建intent表与唯一索引、贡献Set；Room62路径有框架隐式入口。|
|37|[KotlinxDataStoreSerializer.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/store/KotlinxDataStoreSerializer.kt>)|2113–2146 / 2|仅SerializationException转CorruptionException，不吞普通IO或取消。|
|38|[VoiceDataStoreFactory.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/store/VoiceDataStoreFactory.kt>)|2147–2193 / 2|坏文件先复制唯一副本再返回默认，真实IO失败保留传播；路径/迁移列表原语义保留。|
|39|[FileContents.kt](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/FileContents.kt>)|2194–2253 / 2|查询返回非空、空cursor与无row明确失败，移除吞异常；返回类型非空是逻辑匹配清理。|
|40|[ParseContents.kt](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/ParseContents.kt>)|2254–2303 / 2|无cursor/查询异常不再成功空目录，真实空cursor仍解析为空列表。|
|41|[RealCachedDocumentFile.kt](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/RealCachedDocumentFile.kt>)|2304–2349 / 1|错误保存并传播，成功才标contentResolved且清error，保留下一次重试机会。|
|42|[JdrArchive.kt](<../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/JdrArchive.kt>)|2350–2364 / 1|目录entry读1字节拒绝有数据条目，预算绕过入口关闭，普通文件预算未改。|
|43|[SandboxHttp.kt](<../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt>)|2365–2440 / 4|raw body取脚本Content-Type，SetCookie数组保留原字段边界，旧scalar改cookie pair拼接；普通headers合并保留。|
|44|[ExtensionInstallRecovery.kt](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionInstallRecovery.kt>)|2441–2617 / 1|pending记录代次/manifest与hadDir，文件工作成功后删journal，旧无journal歧义失败保留；路径限扩展根，非断电完整性声明。|
|45|[ExtensionManager.kt](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt>)|2618–2838 / 12|installed/mutation前恢复、代次单调、切换前journal、提交/回滚统一恢复；sourceEnabled/sourceOrder和包插入位置保留，无网络/SAF旁支覆盖。|
|46|[ExtensionStore.kt](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionStore.kt>)|2839–2899 / 4|packages单独failOnReadError且恢复migration；通用create默认false保留，坏registry不作为空表送删除恢复。|
|47|[OnlineAutoPrefetcher.kt](<../../../core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt>)|2900–2951 / 2|每章及等待后重查enabled/wifi/clearEpoch；epoch由整链入口捕获防clear后再发布，当前请求取消策略未冒充全网络保证。|
|48|[OnlineBookCacheManager.kt](<../../../core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt>)|2952–3059 / 6|注册session owner、按源恢复、清除等待store提交、手动提升已自动预取文件并更新done；队列失败传播保留，不用旧快照覆盖进度。|
|49|[OnlineChapterDownloader.kt](<../../../core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt>)|3060–3131 / 4|取消开始即cancel socket，发布时仍核stillWanted，同源校验scheme/host/port；源自定义headers保留。|
|50|[OnlineChapterFileCache.kt](<../../../core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt>)|3132–3290 / 4|路径点段编码+canonical目录约束，手动/自动所有权与发布共锁，clear epoch抑制重发；兼容一参completeDownload仍被测试调用。|
|51|[OnlineHlsStreams.kt](<../../../core/online/src/main/kotlin/voice/core/online/OnlineHlsStreams.kt>)|3291–3326 / 2|headers防可变map外部修改，新增chapter上下文绑定跨域头，旧单参合同不混当当前会话；旧API实际测试入口保留。|
|52|[OnlineHttpOrigin.kt](<../../../core/online/src/main/kotlin/voice/core/online/OnlineHttpOrigin.kt>)|3327–3341 / 1|HttpUrl正规解析并比较scheme/host/port，凭据不会仅因字符串前缀命中发送。|
|53|[OnlinePlaybackCatalog.kt](<../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt>)|3342–3701 / 12|进度mutex+epoch隔离restore/remove/显式选章，pending期间屏蔽旧tick，force flush等提交，未知时长保持0；失败/代次匹配路径已读。|
|54|[OnlineShelfBackupContributor.kt](<../../../core/online/src/main/kotlin/voice/core/online/OnlineShelfBackupContributor.kt>)|3702–3716 / 1|保存前force flush当前catalog后读shelf，原筛选/序列化不变。|
|55|[OnlineSourceService.kt](<../../../core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt>)|3717–3843 / 4|会话owner后注册避免DI环、按扩展源恢复、restore/reset与remove清cache共位置锁；原封面/字段/addedAt合并保留。|
|56|[OnlineStreamingDataSource.kt](<../../../core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt>)|3844–3945 / 3|200忽略Range时丢前缀，206不二次skip，返回剩余长度并关闭失败response；同源token正规比较。|
|57|[ResumeOnlineCachingOnAppStart.kt](<../../../core/online/src/main/kotlin/voice/core/online/ResumeOnlineCachingOnAppStart.kt>)|3946–3976 / 2|不再用内置server开关挡扩展任务，resumePending自检源可用；日志enabled读取本身不是业务门槛。|
|58|[CurrentBookResolver.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/CurrentBookResolver.kt>)|3977–4003 / 1|书签路径新增最新snapshot覆盖合法book/chapter/非负位置，失败回退已加载书，原book解析保留。|
|59|[PlayerController.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt>)|4004–4029 / 1|异常/取消已完成Deferred不再getCompleted抛死缓存，成功连接复用，已断开释放后重建。|
|60|[PlaybackModule.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt>)|4030–4122 / 5|HLS per-chapter factory与动态offload flow接线，原音频属性/范围路由保留；DI scope限定播放，非新增feature依赖。|
|61|[DurationInconsistenciesUpdater.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/player/DurationInconsistenciesUpdater.kt>)|4123–4138 / 1|从put旧snapshot改CAS duration更新，false返回仍在finally清heal标记，不吞新字段。|
|62|[VoicePlayer.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt>)|4139–4362 / 11|章/mark选播、paused不prime保存章、底层stop抑继承prepare、回退job身份位置保护、新bookRequest精确清标记；相同book旧取消不清新请求。|
|63|[PositionUpdater.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt>)|4363–4379 / 1|force时等待当前书catalog flush再Room位置，普通tick无新增force。|
|64|[PrefetchDataSource.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/prefetch/PrefetchDataSource.kt>)|4380–4449 / 1|取消标记与active source原子所有权；open安装前后检查cancel，读前后检查；并发close依上游支持，未据wrapper推导所有delegate全可取消。|
|65|[PrefetchScheduler.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/prefetch/PrefetchScheduler.kt>)|4450–4513 / 3|CacheWriter由结构化async/runInterruptible持有，finally cancel writer并关闭专用source；异常close日志不覆盖正常结果。|
|66|[BookPlaylistSynchronizer.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/session/BookPlaylistSynchronizer.kt>)|4514–4535 / 1|去掉等数量即成功，缓存itemIds仅同chapter身份可复用，保留prefix比较。|
|67|[OnlineHlsDataSourceFactory.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsDataSourceFactory.kt>)|4536–4564 / 1|每请求用canonical章取源头，服务器bearer仍独立同源，非全局最后cookie。|
|68|[OnlineHlsMediaSourceFactory.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsMediaSourceFactory.kt>)|4565–4627 / 2|HTTP late rebuild从mediaId恢复在线身份，per-chapter HLS source保留DRM/error配置；旧构造实际测试/反射用途保留。|
|69|[PlaybackService.kt](<../../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt>)|4628–4704 / 3|独立scope保留原dispatcher，UNDISPATCHED捕获flush、挂起让Main返回，finally逐项释放后cancel；teardownScope为生命周期持有意图，不当死字段。|
|70|[BookParser.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/BookParser.kt>)|4705–4745 / 2|先读已有，IO分析在getOrPut锁外完成，最后同锁创建候选，避免suspend default闭包或旧snapshot put。|
|71|[ChapterFiles.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterFiles.kt>)|4746–4776 / 1|显示name自然排序并URI破平局，递归先排序孩子；顺序复用于解析，未用opaque documentId排章。|
|72|[ChapterParser.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt>)|4777–4855 / 5|displayOrder接线、显式preserveFileOrder、批末失败仍flush未发布章；原分析批大小/元数据算法保留。|
|73|[CoverExtractor.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt>)|4856–4870 / 1|异常继续传播区别无图，取消处理后抛；影响由扫描捕获路径承接。|
|74|[CoverSaver.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverSaver.kt>)|4871–5006 / 4|先完整编码并验compress，update提交后删除旧图，异常清新图；NC确保发布/清理顺序，未把跨存储称原子事务。|
|75|[CoverScanner.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt>)|5007–5104 / 4|generated marker不挡新图，旧无图marker版本升级，失败不写无图结论，成功提交后置applied防finally删新图。|
|76|[MediaScanTrigger.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanTrigger.kt>)|5105–5303 / 5|自动/手动scan先恢复pending，withStableLibrary包含cover+结构化子任务，成功才记lastCompleted；坏owner恢复阻断扫描的可用性仍需合同与故障场景。|
|77|[MediaScanner.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt>)|5304–5490 / 7|全枚举错误/claim完整性、合并旧章保失败章、原子update保最新进度、probe错误隔离；未把partial当完整停用。|
|78|[PlaybackAwareIo.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/PlaybackAwareIo.kt>)|5491–5529 / 2|统计实际获得permit数量并在finally释放，取消在acquire内部也归还已有份额，acquireLock只串获取步骤。|
|79|[MatroskaCoverExtractor.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/MatroskaCoverExtractor.kt>)|5530–5576 / 3|远端factory按scheme路由，错误不再成功false；接口统一SeekableMatroskaDataSource与注入依赖均有用途。|
|80|[MatroskaMetaDataExtractor.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/MatroskaMetaDataExtractor.kt>)|5577–5604 / 1|Factory创建匹配SAF/HTTP数据源，核心EBML读逻辑未重写。|
|81|[Media3SeekableDataSource.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/Media3SeekableDataSource.kt>)|5605–5720 / 1|64KiB缓冲、位置/越界/short-read控制、seek重开，未知length明确受控失败而不冒称支持。|
|82|[SafSeekableDataSource.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/SafSeekableDataSource.kt>)|5721–5760 / 3|统一seek接口，IO异常转parse失败，不再当EOF无图，生命周期字段保留。|
|83|[ChapterTrackProcessor.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/ChapterTrackProcessor.kt>)|5761–5833 / 3|trackId查实际trackIndex统一访问四张表，缺失拒绝；chapter文本readFully短读循环和unsigned长度。|
|84|[Mp4BoxInput.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxInput.kt>)|5834–5866 / 2|记录open真实length、read<=0结束避免空读死循环，原position累计语义保留。|
|85|[Mp4BoxParser.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxParser.kt>)|5867–5932 / 6|tkhd visitor实际注册、父/源边界前验payload，metadata上限16MiB；超大合法metadata会跳过是明确上限，非OOM兜底。|
|86|[Mp4ChpaterExtractorOutput.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4ChpaterExtractorOutput.kt>)|5933–5947 / 1|新增trackIds列表配合tkhd，旧chapter/handler字段保留。|
|87|[TkhdVisitor.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/visitor/TkhdVisitor.kt>)|5948–5970 / 1|v0/v1按规范偏移取真实trackId，@Inject与parser构造接线为实际使用。|
|88|[AutoEnableSleepTimer.kt](<../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/AutoEnableSleepTimer.kt>)|5971–5996 / 2|使用Clock.instant与当前system zone，取消固定旧zone；时间窗口算法未改。|
|89|[ShakeDetectorImpl.kt](<../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/ShakeDetectorImpl.kt>)|5997–6036 / 1|finally对成功与取消都stop，原sensor缺失行为未改，不将既有等待问题归为新变更。|
|90|[strings.xml](<../../../core/strings/src/main/res/values-zh-rCN/strings.xml>)|6037–6052 / 1|仅卸载扩展确认文案改为保留记录/进度但未缓存章节可能失效，两个locale一致，无其它翻译覆盖。|
|91|[strings.xml](<../../../core/strings/src/main/res/values/strings.xml>)|6053–6068 / 1|仅卸载扩展确认文案改为保留记录/进度但未缓存章节可能失效，两个locale一致，无其它翻译覆盖。|
|92|[TianyiDriveProvider.kt](<../../../core/tianyi/src/main/kotlin/voice/core/tianyi/TianyiDriveProvider.kt>)|6069–6121 / 3|家庭接口失败上抛，显式错误类型数组拒绝，missing/null兼容保留；厂商count语义未外推。|
|93|[AnnouncementChecker.kt](<../../../core/update/src/main/kotlin/voice/core/update/AnnouncementChecker.kt>)|6122–6189 / 4|成功空文本权威停止镜像回退，HTTP非200失败继续后续endpoint，连接finally关闭保留。|
|94|[AvailableUpdateStore.kt](<../../../core/update/src/main/kotlin/voice/core/update/AvailableUpdateStore.kt>)|6190–6245 / 1|新DataStore qualifier/provider/serializer缓存可用更新；DI和序列化隐式入口不按文本无调用删，未作文件大小安全外推。|
|95|[UpdateNotifier.kt](<../../../core/update/src/main/kotlin/voice/core/update/UpdateNotifier.kt>)|6246–6323 / 5|启动读缓存且过滤当前版本，再每日节流，成功写新状态；dispatcher仅构造用不存属性为真实冗余清理。|
|96|[MultiStatusParser.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/MultiStatusParser.kt>)|6324–6581 / 4|DAV namespace/status先验后skipSelf，propstat成功与legacy状态分开，普通文件和ETag保守授权删除；错误不当完整空列表。|
|97|[WebDavBackupService.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt>)|6582–6742 / 6|精确映射优先/推测冲突拒绝、选择项限定regular+strongETag条件删除、restore原子仓库接线；legacy标签helper只删恒true参数保行为。|
|98|[WebDavCacheEvictor.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavCacheEvictor.kt>)|6743–6757 / 1|0上限也逐出，仍只按实际cacheSpace计算超量，负值coerce0。|
|99|[WebDavClient.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt>)|6758–6804 / 3|Digest绑定origin、DELETE加If-Match；第二失败分支删同throw类型判断，异常对象及次数行为未改。|
|100|[WebDavDataSource.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt>)|6805–7109 / 4|每open独立transfer、先登记Call、取消后按readLock关闭response，未发布response由opening独占；206校验区间、长度/total，5参工厂ABI保留。|
|101|[WebDavDigestAuthenticator.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDigestAuthenticator.kt>)|7110–7146 / 3|scheme/host/port任一异源拒绝challenge响应，同源digest尝试上限保留。|
|102|[WebDavFolders.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavFolders.kt>)|7147–7167 / 1|解密失败服务器与已删除区分；注册移除仍直sourcesStore不再入Library gate，避免Delete在stable gate内自锁。|
|103|[WebDavLibrary.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt>)|7168–7480 / 7|commit→resume/cache/shelf→来源/current→server→ack前向恢复，owner冲突/占用保护、全局gate和分组import gate→shelf；源URL须仍属当前服务器，失败保intent。|
|104|[WebDavPlaybackCache.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt>)|7481–7548 / 3|enabled检查先于复用cache，查询/clear可打开旧进程磁盘，removePrefix边界保留；开cache失败日志/空返回仍为原策略。|
|105|[WebDavResource.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavResource.kt>)|7549–7563 / 1|新增entityTag和isRegularFile保守默认false，供有状态成功propstat删除绑定。|
|106|[ShelfCollectionsBackupContributor.kt](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsBackupContributor.kt>)|7564–7581 / 1|仅从实际tileOrder派生folder顺序后过滤备份成员，原metadata内容保留。|
|107|[ShelfCollectionsStore.kt](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsStore.kt>)|7582–7626 / 1|新迁移按slash边界并目标有效folder优先，保旁书/定义/order；与grouped import固定gate→editMutex顺序，不加反向gate。|
|108|[DeleteBookViewModel.kt](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt>)|7627–7730 / 5|HTTP删除走core coordinator等恢复后fresh id校验，NC完成成员/登记/停用，扫描在gate外；本地SAF delete转IO，在线删除原分支不改。|
|109|[BookOverviewCategory.kt](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewCategory.kt>)|7731–7756 / 1|首章0才未开始、最后已知时长章接近末尾才finished，unknown不猜总时长。|
|110|[BookOverviewViewModel.kt](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewViewModel.kt>)|7757–7818 / 3|pending token时真实playBook再complete与导航，失败仅cancel匹配token；无pending保持原导航，旧job不能清新token。|
|111|[OnlineSearchSection.kt](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt>)|7819–7874 / 4|结果按source/id去重且canonical key，移架协调器绑定同一service再用，不匹配fallback保兼容；未宣称fallback具成员清理。|
|112|[OnlineShelfRemoval.kt](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineShelfRemoval.kt>)|7875–7921 / 1|feature内协调成员+service移除，进入前可取消，NC护本地连续步骤，compositionLocal与DI provider各有实际入口。|
|113|[BookmarkViewModel.kt](<../../../features/bookmark/src/main/kotlin/voice/features/bookmark/BookmarkViewModel.kt>)|7922–7937 / 1|新增书签用最新播放位置resolver，保存参数/回调保留。|
|114|[AddBookmarkDialog.kt](<../../../features/bookmark/src/main/kotlin/voice/features/bookmark/dialogs/AddBookmarkDialog.kt>)|7938–7983 / 2|IME/按钮共一次submit，提交后dismiss，正常文字输入不变。|
|115|[CloudDriveSettingsViewModel.kt](<../../../features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveSettingsViewModel.kt>)|7984–8017 / 2|注销不归stop取消但仍代次抑制UI回写；browse继续取消，busy保护保留。|
|116|[CropTransformation.kt](<../../../features/cover/src/main/kotlin/voice/features/cover/crop/CropTransformation.kt>)|8018–8033 / 1|cacheKey加入源尺寸与rect坐标，核心transform像素算法不变。|
|117|[AddContent.kt](<../../../features/folderPicker/src/main/kotlin/voice/features/folderPicker/addcontent/AddContent.kt>)|8034–8061 / 2|DisposableEffect attach/stop接已retain VM，离页generation失效，原Toast收集保留。|
|118|[AddContentViewModel.kt](<../../../features/folderPicker/src/main/kotlin/voice/features/folderPicker/addcontent/AddContentViewModel.kt>)|8062–8152 / 4|attached+generation筛迟到完成/错误、back/openWebDav主动stop；安装本地提交不伪装跨文件事务。|
|119|[BookPlayController.kt](<../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayController.kt>)|8153–8168 / 1|实际UI onSeek捕获viewState.seekTarget，不能只在VM测试有guard。|
|120|[BookPlayViewModel.kt](<../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt>)|8169–8304 / 9|buffering用播放意图，书签用新snapshot；seek读selected后unfiltered live并核book/chapter/mark，cold路径核loaded章mark，明确目标setPosition。|
|121|[BookPlayViewState.kt](<../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewState.kt>)|8305–8345 / 3|新增immutable seekTarget书/章/mark，无额外公共层级或feature依赖增量。|
|122|[BookPlayContent.kt](<../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/view/BookPlayContent.kt>)|8346–8417 / 4|按seekTarget key重建slider，用rememberUpdatedState抑旧回调，横竖屏两布局接线齐全。|
|123|[build.gradle.kts](<../../../features/review/play/build.gradle.kts>)|8418–8431 / 1|仅增加Compose UI test与debug测试manifest依赖，无生产/版本/发布配置变化。|
|124|[AskForReviewDialog.kt](<../../../features/review/play/src/main/kotlin/voice/features/review/AskForReviewDialog.kt>)|8432–8500 / 3|单选语义/读屏星数与filled动画分开，原评分click数值保留。|
|125|[review_rating.xml](<../../../features/review/play/src/main/res/values-zh-rCN/review_rating.xml>)|8501–8512 / 1|新增中英plurals星数标签，quantity与format占位正确，对应radio语义。|
|126|[review_rating.xml](<../../../features/review/play/src/main/res/values/review_rating.xml>)|8513–8525 / 1|新增中英plurals星数标签，quantity与format占位正确，对应radio语义。|
|127|[WebDavBackupFolderScreen.kt](<../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupFolderScreen.kt>)|8526–8591 / 5|saving时按钮/导航禁用与BackHandler，canUseCurrentFolder绑定真实loading/error状态。|
|128|[WebDavBackupFolderViewModel.kt](<../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupFolderViewModel.kt>)|8592–8777 / 9|generation淘汰旧load/choose，保存原path快照及saving，异常解除saving，返回保护不误提交上一层。|
|129|[WebDavBrowseViewModel.kt](<../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBrowseViewModel.kt>)|8778–8943 / 9|list代次/取消与配置root边界，新addAsShelfFolder承接gate→shelf；网络list后仍ensureCurrent，NC本地已开始提交合同保留。|
|130|[WebDavCacheViewModel.kt](<../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavCacheViewModel.kt>)|8944–8999 / 3|IO读取/clear后revision触发usage重读，不再只盯maxBytes变化。|
|131|[WebDavServersScreen.kt](<../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersScreen.kt>)|9000–9097 / 6|密码visual/keyboard语义，saving期间编辑/测试/保存禁用，原输入展示保留。|
|132|[WebDavServersViewModel.kt](<../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt>)|9098–9281 / 10|保存in-flight保护、dialogSession和连接generation淘汰旧结果、保存密码空白探测一致，取消传播且还原saving。|
|133|[build.gradle.kts](<../../../features/widget/build.gradle.kts>)|9282–9294 / 1|仅testImplementation增加mockk/coroutines test既有alias，无生产依赖边。|
|134|[BaseWidgetProvider.kt](<../../../features/widget/src/main/kotlin/voice/app/features/widget/BaseWidgetProvider.kt>)|9295–9357 / 2|真实goAsync持PendingResult，8秒updateAndWait后finally finish；广播入口framework隐式使用保留。|
|135|[TriggerWidgetOnChange.kt](<../../../features/widget/src/main/kotlin/voice/features/widget/TriggerWidgetOnChange.kt>)|9358–9403 / 3|暂停时增加positionFlow观察，同章seek触发刷新，播放时原有节流保留。|
|136|[WidgetUpdater.kt](<../../../features/widget/src/main/kotlin/voice/features/widget/WidgetUpdater.kt>)|9404–9458 / 4|update仍异步wrapper，新增suspend updateAndWait可等待渲染；RemoteViews恢复visibility正反分支齐全。|
|137|[new_module.main.kts](<../../../scripts/new_module.main.kts>)|9459–9503 / 2|创建前验证segments/目录/settings注册，mkdirs成功才写build；仅授权开发脚本改变，不生成新实际模块。|
