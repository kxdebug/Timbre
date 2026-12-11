# 全项目代码审查报告（2026-12-07）

本次由主代理与 **8 个并发子代理**完成 15 个功能分区的审查。基准提交为 `e1734d4d8a812eaa28c5c3ae63a3e73e4aebd4dd`，审查对象包含工作区已有修改和新增模块。

固定清单中的 **814 个 Kotlin／Kotlin 脚本／Java 文件、97,941 行**均有全文阅读记录，涵盖 51 个注册模块。没有修改业务源码或测试。另审阅了脚本、示例扩展、构建配置、默认/中文字符串和界面资源；二进制样本及未逐字读取的资源明确保留 partial，不混入全文源码覆盖。

经主审汇总，保留 **94 项可行动发现：P1 10 项、P2 77 项、P3 7 项**；未确认 P0。多数为静态调用链确认，附带的 JVM／SQLite／文件系统模型补证均在详细记录中标明验证范围，不能等同 Android 真机端到端复现。

## 优先处理的风险

| 问题 | 触发与后果 | 证据 |
| --- | --- | --- |
| OL-02 点段目录越界 | 同源缓存目录存在时删除 `..` 书记录，或缓存根存在时删除特制恢复记录，可能误删旁书缓存或缓存树外持久数据 | 静态无条件删除入口 + 隔离 JDK 路径/删除模型；损失范围受遍历顺序影响，未做 Android 删除实测 |
| OL-01 在线令牌作用域 | 普通音频/下载以字符串前缀授权，伪装主机或 userinfo URL 可以取得 bearer token | 静态请求构造；已有 HLS 同源保护没有被复用 |
| WD-T01 Digest 越域授权 | 跨域重定向目标主动发起 Digest 挑战，取得原账号名及可离线猜解的 Digest 响应 | 当前鉴权器源码 + 同版 OkHttp 独立 JVM 复现；未泄露明文密码 |
| PB-01 播放服务退出死锁 | 有可保存当前项且持久化实际挂起、恢复依赖 Main 时，主线程同步等待与恢复构成循环依赖 | 静态 Android/协程/Room 调用闭环；不是每次销毁都必现 |
| SCN-01 扫描许可泄漏 | 部分获取多许可后取消，反复重启扫描使共享池不足，后续扫描卡住 | 当前函数独立运行，许可 7→6→1，后续任务不能完成 |
| DATA-01 旧库升级丢状态 | 旧表仍保存数据的 51–56 库升级到 61，转存缺失而旧表被删除 | 静态迁移路径 + SQLite schema 模型；不涉及普通 60→61 升级 |
| DATA-02 扫描覆盖进度 | 扫描持旧整行快照与播放保存交错，后来保存的位置被旧值覆盖 | 静态跨仓库交错路径 |
| SCN-02 损坏 MP4 内存分配 | 元数据 box 的不可信长度在边界检查前用于巨型数组分配，极小文件可令进程 OOM | 静态分配/异常路径；未执行恶意媒体样本 |
| SCN-03 旧 SAF 注册迁移丢失 | 查询失败变成功空目录，迁移提交后清空旧注册且不再重试 | 静态文件适配与迁移链 |
| BAK-01 清理对象替换 | 列表后同名文件被替换为目录，或失败属性被误认普通文件，无版本条件 DELETE 可递归删除 | 静态 DAV 解析、清理与传输链 |

建议先处理目录删除边界和凭据作用域，再处理退出/扫描阻塞、旧库转存及进度并发；播放、备份恢复与界面问题按下表继续处理。每项详细记录均附最小代码位置、触发条件、影响、复现方案、已有保护与修复方向。

## 验证结果

- `:app:testFreeDebugUnitTest`：成功。
- `voiceUnitTest`：成功；XML 结果为 **1,214 个测试、171 个套件、0 failures / 0 errors / 0 skipped**。其中包含 Gradle 仍有效的 up-to-date 结果，未把全部用例描述为本次强制重跑。
- `:app:assembleFreeDebug`：成功。
- 51 个源码 XML 结构检查无解析错误，翻译格式占位符筛查无不兼容候选。
- 独立探针覆盖 Digest 重定向、当前扫描许可函数、在线点段路径模型、具体迁移/书签 SQL、传感器注销、时区与公告回退；具体输入、命令、输出及桩的范围已保存。

命令、SDK 进程环境和限制见 [验证记录](<validation.md>)，测试 XML 汇总见 [测试明细](<test-summary.json>)。没有安装 APK、操作真实账户或执行真实服务端删除；没有运行设备仪器测试、TalkBack 或真实网盘端到端流程。

## 覆盖与功能分区

`full` 表示指定审阅者读过完整文件，不是正确性保证。[逐文件覆盖表](<coverage.csv>)包含路径、状态、行数、审阅任务及 SHA-256；[统计](<coverage-summary.json>)按模块聚合，[固定源码清单](<source-inventory.json>)可用于复查范围。

| 分区 | 审查范围 | 发现 | 独立报告 |
| --- | --- | ---: | --- |
| 应用启动、导航、构建与工具 | app、navigation、plugins、根配置、scripts、artwork、samples | 2 | [报告](<parts/app-build.md>) |
| 数据模型、持久化与迁移 | core/data/api、core/data/impl | 7 | [报告](<parts/data.md>) |
| 媒体扫描与文件访问 | core/scanner、core/documentfile | 12 | [报告](<parts/scanner.md>) |
| 播放内核与媒体会话 | core/playback | 9 | [报告](<parts/playback.md>) |
| 在线书源与缓存下载 | core/online | 12 | [报告](<parts/online.md>) |
| 扩展引擎与安装管理 | core/extension-engine、core/extension、features/extensions | 4 | [报告](<parts/extension.md>) |
| 网盘接入与播放 | core/cloudDrive、quark、baidu、tianyi、features/cloudDrive | 5 | [报告](<parts/cloud.md>) |
| WebDAV 传输与缓存 | core/webdav 非备份功能 | 7 | [报告](<parts/webdav-transport.md>) |
| 备份恢复与后台任务 | core/webdav 备份功能、core/autobackup、贡献者调用链 | 3 | [报告](<parts/backup.md>) |
| WebDAV 全部界面流程 | features/webdav | 8 | [报告](<parts/webdav-ui.md>) |
| 书架、文件夹、搜索与发现 | features/bookOverview、core/search | 7 | [报告](<parts/bookshelf.md>) |
| 播放页、书签、睡眠设置与组件 | features/playbackScreen、bookmark、sleepTimer、widget | 7 | [报告](<parts/player-ui.md>) |
| 设置、引导、导入与封面 | features/settings、onboarding、folderPicker、cover | 3 | [报告](<parts/settings.md>) |
| 公共组件、开关、支持与评价 | core/common、ui、strings、featureflag、features/support、review | 4 | [报告](<parts/shared-ui.md>) |
| 睡眠服务、更新与基础服务 | core/sleeptimer、update、analytics、logging、remoteconfig、initializer | 4 | [报告](<parts/services.md>) |

统计按独立问题去重；跨模块追读可以出现在多份覆盖记录中，814 个源码文件的总覆盖只计算一次。无确认缺陷的子模块也在文件清单中，未以缺少测试或风格差异凑问题。

## 全部发现索引

| ID | 等级 | 问题 | 最小位置 / 详细报告 | 证据 |
| --- | --- | --- | --- | --- |
| BAK-01 | P1 | 清理没有绑定已确认的普通文件，可能递归删除同名目录 | [WebDavBackupService.kt:763](<../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L763>) · [详情](<parts/backup.md>) | 静态源码与调用链确认 |
| DATA-01 | P1 | 旧表仍保存状态的数据库直接升级会永久删除进度与书签 | [Migration56.kt:6](<../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration56.kt#L6>) · [详情](<parts/data.md>) | SQLite schema 模型 + 静态迁移链 |
| DATA-02 | P1 | 扫描直接写入旧 BookContent 快照，可覆盖刚保存的播放进度 | [BookContentRepoImpl.kt:90](<../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt#L90>) · [详情](<parts/data.md>) | 静态源码与调用链确认 |
| OL-01 | P1 | 普通音频与缓存下载仍用 URL 前缀决定是否发送服务器令牌 | [OnlineStreamingDataSource.kt:249](<../../core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L249>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| OL-02 | P1 | 点段 ID 使删除对象越出单书目录，可能误删旁书缓存和应用持久数据 | [OnlineChapterFileCache.kt:185](<../../core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt#L185>) · [详情](<parts/online.md>) | JDK 路径/删除模型 + 静态入口 |
| PB-01 | P1 | 服务销毁时同步等待进度写入，形成主线程恢复死锁 | [PlaybackService.kt:59](<../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt#L59>) · [详情](<parts/playback.md>) | 静态源码与调用链确认 |
| SCN-01 | P1 | 取消获取多个许可时泄漏共享信号量，后续扫描可能永久等待 | [PlaybackAwareIo.kt:31](<../../core/scanner/src/main/kotlin/voice/core/scanner/PlaybackAwareIo.kt#L31>) · [详情](<parts/scanner.md>) | 当前许可函数 JVM 运行（空闲门禁桩） |
| SCN-02 | P1 | MP4 声明长度在验证文件边界前直接分配，可由极小损坏文件触发 OOM | [Mp4BoxParser.kt:107](<../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxParser.kt#L107>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| SCN-03 | P1 | SAF 查询失败被转换为成功空目录，旧目录迁移会永久清空注册 | [ParseContents.kt:50](<../../core/documentfile/src/main/kotlin/voice/core/documentfile/ParseContents.kt#L50>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| WD-T01 | P1 | 跨域重定向后的 Digest 挑战会取得原服务器的认证响应 | [WebDavDigestAuthenticator.kt:29](<../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDigestAuthenticator.kt#L29>) · [详情](<parts/webdav-transport.md>) | 当前鉴权器源码 + OkHttp JVM 运行 |
| APP-01 | P2 | 快捷方式启动后，配置重建会重新执行播放动作 | [MainActivity.kt:103](<../../app/src/main/kotlin/voice/app/MainActivity.kt#L103>) · [详情](<parts/app-build.md>) | 静态源码与调用链确认 |
| APP-02 | P2 | 新模块生成器没有拒绝已存在的模块，会覆盖其构建配置 | [new_module.main.kts:28](<../../scripts/new_module.main.kts#L28>) · [详情](<parts/app-build.md>) | 静态源码与调用链确认 |
| BAK-02 | P2 | 多个备份身份可以映射到同一本地书，后写入的条目覆盖前一个 | [WebDavBackupService.kt:711](<../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L711>) · [详情](<parts/backup.md>) | 静态源码与调用链确认 |
| BAK-03 | P2 | 单书恢复分两次提交，后半失败仍改变进度却被计作未恢复 | [WebDavBackupService.kt:951](<../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L951>) · [详情](<parts/backup.md>) | 静态源码与调用链确认 |
| BSH-01 | P2 | 未知时长章节使仍在收听的书被分入已完成或未开始 | [BookOverviewCategory.kt:29](<../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewCategory.kt#L29>) · [详情](<parts/bookshelf.md>) | 静态源码与调用链确认 |
| BSH-02 | P2 | 修改同一 NAS 地址只迁移书 ID，文件夹成员键遗留旧地址 | [WebDavLibrary.kt:89](<../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L89>) · [详情](<parts/bookshelf.md>) | 静态源码与调用链确认 |
| BSH-03 | P2 | 实际 UI 的文件夹重排没有进入备份，恢复后回到创建顺序 | [ShelfCollectionsBackupContributor.kt:55](<../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsBackupContributor.kt#L55>) · [详情](<parts/bookshelf.md>) | 静态源码与调用链确认 |
| BSH-04 | P2 | 在搜索详情移出在线书后未清文件夹成员，重新收藏自动回旧文件夹 | [OnlineSearchSection.kt:342](<../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L342>) · [详情](<parts/bookshelf.md>) | 静态源码与调用链确认 |
| BSH-05 | P2 | 在线搜索结果不去重，重复结果触发 Compose 重复 key 崩溃 | [OnlineSearchSection.kt:198](<../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L198>) · [详情](<parts/bookshelf.md>) | 静态源码与调用链确认 |
| BSH-06 | P2 | 勾选删除本地音频时在主线程同步调用 SAF 删除，慢 provider 可卡死界面 | [DeleteBookViewModel.kt:147](<../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt#L147>) · [详情](<parts/bookshelf.md>) | 静态源码与调用链确认 |
| BSH-07 | P2 | 搜索/发现中再选当前在线书的其它集只写待播标记，已加载队列不跳章 | [OnlineSearchSection.kt:316](<../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L316>) · [详情](<parts/bookshelf.md>) | 静态源码与调用链确认 |
| CLOUD-01 | P2 | 百度的缓存路径被复用后，稳定目录 ID 会指向另一个目录 | [BaiduDriveProvider.kt:118](<../../core/baidu/src/main/kotlin/voice/core/baidu/BaiduDriveProvider.kt#L118>) · [详情](<parts/cloud.md>) | 静态源码与调用链确认 |
| CLOUD-02 | P2 | 天翼把损坏或截断的目录响应当成成功的空/部分列表 | [TianyiDriveProvider.kt:185](<../../core/tianyi/src/main/kotlin/voice/core/tianyi/TianyiDriveProvider.kt#L185>) · [详情](<parts/cloud.md>) | 静态源码与调用链确认 |
| CLOUD-03 | P2 | 天翼家庭空间接口失败会删除已缓存的家庭目录搜索树 | [TianyiDriveProvider.kt:135](<../../core/tianyi/src/main/kotlin/voice/core/tianyi/TianyiDriveProvider.kt#L135>) · [详情](<parts/cloud.md>) | 静态源码与调用链确认 |
| CLOUD-04 | P2 | 退出登录会被返回操作取消，在途解析时凭据仍保持有效 | [CloudDriveSettingsViewModel.kt:93](<../../features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveSettingsViewModel.kt#L93>) · [详情](<parts/cloud.md>) | 静态源码与调用链确认 |
| DATA-03 | P2 | 损坏的通用 DataStore 文件会造成持久启动失败，默认值无法恢复 | [KotlinxDataStoreSerializer.kt:18](<../../core/data/impl/src/main/kotlin/voice/core/data/store/KotlinxDataStoreSerializer.kt#L18>) · [详情](<parts/data.md>) | 静态源码与调用链确认 |
| DATA-04 | P2 | 旧版本迁移链存在注册缺口及必然失败的 SQL | [Migration32to34.kt:36](<../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration32to34.kt#L36>) · [详情](<parts/data.md>) | SQLite SQL 运行 + 静态注册图 |
| DATA-05 | P2 | 书签恢复丢弃已经成功解析的书籍映射，导致本可恢复的书签被跳过 | [BookmarkBackupContributor.kt:63](<../../core/data/impl/src/main/kotlin/voice/core/data/backup/BookmarkBackupContributor.kt#L63>) · [详情](<parts/data.md>) | 静态源码与调用链确认 |
| DATA-06 | P2 | 持续订阅书架列表不会看到单独的章节更新 | [BookRepositoryImpl.kt:62](<../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt#L62>) · [详情](<parts/data.md>) | 静态源码与调用链确认 |
| DATA-07 | P2 | 书签查询只按章节过滤，重叠书籍会串用书签并错误去重 | [BookmarkDao.kt:19](<../../core/data/api/src/main/kotlin/voice/core/data/repo/internals/dao/BookmarkDao.kt#L19>) · [详情](<parts/data.md>) | SQLite SQL 运行 + 静态入口 |
| EXT-01 | P2 | 带数据的 ZIP 目录项绕过单项和总解压预算 | [JdrArchive.kt:165](<../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/JdrArchive.kt#L165>) · [详情](<parts/extension.md>) | 静态源码与调用链确认 |
| EXT-02 | P2 | 更新文件切换与注册表提交之间没有恢复协议，中断可留下不可用的已安装包 | [ExtensionManager.kt:118](<../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt#L118>) · [详情](<parts/extension.md>) | 静态源码与调用链确认 |
| EXT-03 | P2 | 原始 POST 请求体固定 application/octet-stream，覆盖脚本指定的 Content-Type | [SandboxHttp.kt:83](<../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt#L83>) · [详情](<parts/extension.md>) | 静态源码与调用链确认 |
| EXT-04 | P2 | 把多个 Set-Cookie 用逗号合并，破坏扩展读取认证 Cookie 的边界 | [SandboxHttp.kt:125](<../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt#L125>) · [详情](<parts/extension.md>) | 静态源码与调用链确认 |
| OL-03 | P2 | 源忽略 Range 返回 200 时，拖动进度从文件头读取而非目标偏移 | [OnlineStreamingDataSource.kt:67](<../../core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L67>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| OL-04 | P2 | 目录刷新完成时会把请求开始前的旧播放进度写回 | [OnlinePlaybackCatalog.kt:352](<../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L352>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| OL-05 | P2 | 同进程恢复备份后，会话旧位置仍覆盖已恢复的位置 | [OnlineSourceService.kt:331](<../../core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L331>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| OL-06 | P2 | 仅使用扩展源时，进程重启不会恢复未完成缓存任务 | [ResumeOnlineCachingOnAppStart.kt:37](<../../core/online/src/main/kotlin/voice/core/online/ResumeOnlineCachingOnAppStart.kt#L37>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| OL-07 | P2 | 从搜索详情移除书架记录不会停止或清理该书缓存 | [OnlineSourceService.kt:366](<../../core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L366>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| OL-08 | P2 | 手动缓存包含已预读章节时，没有把它提升为不会自动淘汰的手动文件 | [OnlineBookCacheManager.kt:634](<../../core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L634>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| OL-09 | P2 | 自动预读链只在开始时检查 Wi-Fi，间隔期间切到计费网络仍下载下一章 | [OnlineAutoPrefetcher.kt:195](<../../core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt#L195>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| OL-10 | P2 | HLS 历史会话累积后，当前章节的跨域分片/密钥丢失必需请求头 | [OnlineHlsStreams.kt:87](<../../core/online/src/main/kotlin/voice/core/online/OnlineHlsStreams.kt#L87>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| OL-11 | P2 | 下载器在 Job 完成后才取消 socket，不能在取消开始时打断阻塞请求 | [OnlineChapterDownloader.kt:196](<../../core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt#L196>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| PB-02 | P2 | HLS 重建/刷新改成 HTTP URI 后绕过专用鉴权数据源 | [OnlineHlsMediaSourceFactory.kt:55](<../../core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsMediaSourceFactory.kt#L55>) · [详情](<parts/playback.md>) | 静态源码与调用链确认 |
| PB-03 | P2 | 章节刷新数量不变时跳过同步，继续播放旧章节队列 | [BookPlaylistSynchronizer.kt:136](<../../core/playback/src/main/kotlin/voice/core/playback/session/BookPlaylistSynchronizer.kt#L136>) · [详情](<parts/playback.md>) | 静态源码与调用链确认 |
| PB-04 | P2 | 媒体库公布可播放的章节项，但播放器只接受书项 | [VoicePlayer.kt:613](<../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L613>) · [详情](<parts/playback.md>) | 静态源码与调用链确认 |
| PB-05 | P2 | 暂停自动回退在挂起后读取新播放项，可能回退另一书的进度 | [VoicePlayer.kt:479](<../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L479>) · [详情](<parts/playback.md>) | 静态源码与调用链确认 |
| PB-06 | P2 | 首次媒体控制器连接失败后永久复用失败的 Deferred | [PlayerController.kt:79](<../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L79>) · [详情](<parts/playback.md>) | 静态源码与调用链确认 |
| PB-07 | P2 | 未播放时选章先解析保存章，消耗错误章节的源配额并延迟真正选章 | [VoicePlayer.kt:649](<../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L649>) · [详情](<parts/playback.md>) | 静态源码与调用链确认 |
| PB-08 | P2 | WebDAV 预取同步下载不响应协程取消，关闭预取/切书仍下载旧大文件 | [PrefetchScheduler.kt:211](<../../core/playback/src/main/kotlin/voice/core/playback/prefetch/PrefetchScheduler.kt#L211>) · [详情](<parts/playback.md>) | 静态源码与调用链确认 |
| PB-09 | P2 | 在线未知时长使用有限占位 clip，超过 30 分钟的音频被截断 | [MediaItemProvider.kt:294](<../../core/playback/src/main/kotlin/voice/core/playback/session/MediaItemProvider.kt#L294>) · [详情](<parts/playback.md>) | 静态源码与调用链确认 |
| PUI-01 | P2 | 拖动进度跨越自然换章后，松手会 seek 新章节 | [BookPlayViewModel.kt:546](<../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt#L546>) · [详情](<parts/player-ui.md>) | 静态源码与调用链确认 |
| PUI-02 | P2 | 在线缓冲使用 isPlaying 作为播放意图，出现“显示播放，点击却暂停” | [BookPlayViewModel.kt:209](<../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt#L209>) · [详情](<parts/player-ui.md>) | 静态源码与调用链确认 |
| PUI-03 | P2 | Widget 从无书变为有书后，播放键和进度仍可能保持隐藏 | [WidgetUpdater.kt:185](<../../features/widget/src/main/kotlin/voice/features/widget/WidgetUpdater.kt#L185>) · [详情](<parts/player-ui.md>) | 静态源码与调用链确认 |
| PUI-04 | P2 | 暂停时在同章 seek，Widget 过滤掉位置更新后长期显示旧进度 | [TriggerWidgetOnChange.kt:79](<../../features/widget/src/main/kotlin/voice/features/widget/TriggerWidgetOnChange.kt#L79>) · [详情](<parts/player-ui.md>) | 静态源码与调用链确认 |
| PUI-05 | P2 | 冷启动 Widget 广播结束时异步更新仍未完成，进程可被回收 | [BaseWidgetProvider.kt:31](<../../features/widget/src/main/kotlin/voice/app/features/widget/BaseWidgetProvider.kt#L31>) · [详情](<parts/player-ui.md>) | 静态源码与调用链确认 |
| SCN-04 | P2 | 仅部分 SAF 授权丢失时仍停用已注册书 | [MediaScanner.kt:51](<../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L51>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| SCN-05 | P2 | 子目录枚举失败未上报，成功的剩余章节会覆盖完整旧列表 | [MediaScanner.kt:112](<../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L112>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| SCN-06 | P2 | 部分分析失败时仅比较章节数，新增较多章节仍会删除失败旧章 | [MediaScanner.kt:206](<../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L206>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| SCN-07 | P2 | 批次末项失败时未刷写章节行，整本书因悬空引用从书架消失 | [ChapterParser.kt:130](<../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L130>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| SCN-08 | P2 | SAF 的不透明 document ID 被当作章节文件名排序 | [ChapterParser.kt:100](<../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L100>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| SCN-09 | P2 | MP4 章节 track ID 被当作轨道顺序索引，合法非连续 ID 的章节丢失 | [ChapterTrackProcessor.kt:20](<../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/ChapterTrackProcessor.kt#L20>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| SCN-10 | P2 | MP4 章节文本读取未处理短读，正常网络分片也会破坏章节名 | [ChapterTrackProcessor.kt:53](<../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/ChapterTrackProcessor.kt#L53>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| SCN-11 | P2 | WebDAV Matroska 元数据与封面仍走 ContentResolver，远端文件永远无法解析 | [SafSeekableDataSource.kt:27](<../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/SafSeekableDataSource.kt#L27>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| SCN-12 | P2 | 暂时的内嵌封面读取失败被永久缓存为无封面 | [CoverScanner.kt:142](<../../core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt#L142>) · [详情](<parts/scanner.md>) | 静态源码与调用链确认 |
| SV-01 | P2 | 摇晃续时成功后没有注销加速度传感器 | [ShakeDetectorImpl.kt:19](<../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/ShakeDetectorImpl.kt#L19>) · [详情](<parts/services.md>) | 当前源码 + Seismic + Android 契约桩运行 |
| SV-02 | P2 | 应用未重启时切换系统时区，自动睡眠定时仍按旧时区判断 | [AutoEnableSleepTimer.kt:57](<../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/AutoEnableSleepTimer.kt#L57>) · [详情](<parts/services.md>) | Java Clock + 当前时间区间函数模型 |
| SV-03 | P2 | 主站成功清空公告后，镜像回退重新显示已撤回公告 | [AnnouncementChecker.kt:26](<../../core/update/src/main/kotlin/voice/core/update/AnnouncementChecker.kt#L26>) · [详情](<parts/services.md>) | 当前源码 + 合成 HTTP 连接运行 |
| SV-04 | P2 | 更新信息仅在内存，持久化每日节流令同日重启后设置页失去更新入口 | [UpdateNotifier.kt:81](<../../core/update/src/main/kotlin/voice/core/update/UpdateNotifier.kt#L81>) · [详情](<parts/services.md>) | 静态源码与调用链确认 |
| SET-01 | P2 | 裁剪缓存键忽略选区，重选同一图片会保存上一次的裁剪 | [CropTransformation.kt:14](<../../features/cover/src/main/kotlin/voice/features/cover/crop/CropTransformation.kt#L14>) · [详情](<parts/settings.md>) | 静态源码与调用链确认 |
| SET-02 | P2 | 离开书源导入页后，旧导入完成仍会强制导航 | [AddContentViewModel.kt:34](<../../features/folderPicker/src/main/kotlin/voice/features/folderPicker/addcontent/AddContentViewModel.kt#L34>) · [详情](<parts/settings.md>) | 静态源码与调用链确认 |
| SET-03 | P2 | 封面保存失败后仍切换引用并删除旧封面，失败操作会丢掉原图 | [CoverSaver.kt:86](<../../core/scanner/src/main/kotlin/voice/core/scanner/CoverSaver.kt#L86>) · [详情](<parts/settings.md>) | 静态源码与调用链确认 |
| SHUI-01 | P2 | 持久化功能开关在首值加载前回退，播放器的一次性读取会固定使用错误值 | [FeatureFlagFactory.kt:25](<../../core/featureflag/src/main/kotlin/voice/core/featureflag/FeatureFlagFactory.kt#L25>) · [详情](<parts/shared-ui.md>) | 静态源码与调用链确认 |
| SHUI-02 | P2 | 卸载确认错误承诺书架扩展书籍仍可播放 | [strings.xml:512](<../../core/strings/src/main/res/values-zh-rCN/strings.xml#L512>) · [详情](<parts/shared-ui.md>) | 静态源码与调用链确认 |
| SHUI-03 | P2 | 评价星级控件没有读屏可辨认的数值和选中状态 | [AskForReviewDialog.kt:59](<../../features/review/play/src/main/kotlin/voice/features/review/AskForReviewDialog.kt#L59>) · [详情](<parts/shared-ui.md>) | 静态源码与调用链确认 |
| WD-T02 | P2 | 关闭已启用的播放缓存后仍继续写盘，且逐出停止 | [WebDavPlaybackCache.kt:78](<../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt#L78>) · [详情](<parts/webdav-transport.md>) | 静态源码与调用链确认 |
| WD-T03 | P2 | 无法解密服务器口令会被当成注册已删除，返回成功空书源 | [WebDavFolders.kt:112](<../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavFolders.kt#L112>) · [详情](<parts/webdav-transport.md>) | 静态源码与调用链确认 |
| WD-T04 | P2 | DAV 的逐资源错误被当作成功目录快照，可能覆盖书源展开记录 | [MultiStatusParser.kt:50](<../../core/webdav/src/main/kotlin/voice/core/webdav/MultiStatusParser.kt#L50>) · [详情](<parts/webdav-transport.md>) | 静态源码与调用链确认 |
| WD-T05 | P2 | 206 的 Content-Range 不校验，错误区间会进入持久播放缓存 | [WebDavDataSource.kt:129](<../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt#L129>) · [详情](<parts/webdav-transport.md>) | 静态源码与调用链确认 |
| WD-T06 | P2 | 进程重启后直接清缓存不触及已有磁盘内容 | [WebDavPlaybackCache.kt:102](<../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt#L102>) · [详情](<parts/webdav-transport.md>) | 静态源码与调用链确认 |
| WD-T07 | P2 | 修改服务器地址时未迁移排除列表，手动移除的书重新出现 | [WebDavLibrary.kt:192](<../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L192>) · [详情](<parts/webdav-transport.md>) | 静态源码与调用链确认 |
| WEBDAV-UI-01 | P2 | WebDAV 密码以普通文本显示，且使用普通文本输入语义 | [WebDavServersScreen.kt:211](<../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersScreen.kt#L211>) · [详情](<parts/webdav-ui.md>) | 静态源码与调用链确认 |
| WEBDAV-UI-02 | P2 | 保存没有在途保护，重复点击会创建多个服务器或并发迁移同一服务器 | [WebDavServersViewModel.kt:160](<../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt#L160>) · [详情](<parts/webdav-ui.md>) | 静态源码与调用链确认 |
| WEBDAV-UI-03 | P2 | 旧连接测试结果会写入另一个配置或新打开的对话框 | [WebDavServersViewModel.kt:154](<../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt#L154>) · [详情](<parts/webdav-ui.md>) | 静态源码与调用链确认 |
| WEBDAV-UI-04 | P2 | 编辑服务器时“留空保留密码”与测试连接的行为不一致 | [WebDavServersViewModel.kt:144](<../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt#L144>) · [详情](<parts/webdav-ui.md>) | 静态源码与调用链确认 |
| WEBDAV-UI-05 | P2 | 普通浏览和备份目录选择的旧列表可以覆盖后发导航 | [WebDavBrowseViewModel.kt:111](<../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBrowseViewModel.kt#L111>) · [详情](<parts/webdav-ui.md>) | 静态源码与调用链确认 |
| WEBDAV-UI-06 | P2 | 普通浏览的上级导航可以越过配置根目录，导入后缺少可用凭据 | [WebDavBrowseViewModel.kt:143](<../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBrowseViewModel.kt#L143>) · [详情](<parts/webdav-ui.md>) | 静态源码与调用链确认 |
| CLOUD-05 | P3 | 没有子目录的映射始终绕过一分钟索引刷新节流 | [CloudDriveLibrary.kt:62](<../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt#L62>) · [详情](<parts/cloud.md>) | 静态源码与调用链确认 |
| OL-12 | P3 | 暂停与退出的强制保存没有传入在线 catalog，最终几秒位置不会补落盘 | [OnlinePlaybackCatalog.kt:417](<../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L417>) · [详情](<parts/online.md>) | 静态源码与调用链确认 |
| PUI-06 | P3 | 添加书签的键盘完成操作不关闭对话框，容易重复保存 | [AddBookmarkDialog.kt:55](<../../features/bookmark/src/main/kotlin/voice/features/bookmark/dialogs/AddBookmarkDialog.kt#L55>) · [详情](<parts/player-ui.md>) | 静态源码与调用链确认 |
| PUI-07 | P3 | 默认持久化模式下新增书签使用旧 BookContent，时间落后界面进度 | [BookmarkViewModel.kt:177](<../../features/bookmark/src/main/kotlin/voice/features/bookmark/BookmarkViewModel.kt#L177>) · [详情](<parts/player-ui.md>) | 静态源码与调用链确认 |
| SHUI-04 | P3 | 中文数字转换失败时跳过下一字，合法标题排序会丢失区分信息 | [ChineseNumeralNormalizer.kt:50](<../../core/common/src/main/kotlin/voice/core/common/comparator/ChineseNumeralNormalizer.kt#L50>) · [详情](<parts/shared-ui.md>) | 静态源码与调用链确认 |
| WEBDAV-UI-07 | P3 | 备份目录仍在加载时，提交按钮会保存上一层目录 | [WebDavBackupFolderScreen.kt:104](<../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupFolderScreen.kt#L104>) · [详情](<parts/webdav-ui.md>) | 静态源码与调用链确认 |
| WEBDAV-UI-08 | P3 | 清除缓存后用量不会刷新，界面继续显示已删除的占用 | [WebDavCacheViewModel.kt:66](<../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavCacheViewModel.kt#L66>) · [详情](<parts/webdav-ui.md>) | 静态源码与调用链确认 |

## 重要边界与待统一的约定

- 保留当前工作区的用户改动；本轮没有提交修复。发现是待修清单，不是修复完成声明。
- 空书架文件夹的完整备份/恢复：架构文档与当前实现及测试有冲突。现有测试明确排除空文件夹，因此作为契约分歧记录，不冒充已经确认的实现缺陷；详情见书架报告。
- 仅保留当前可达入口的问题。没有找到当前导航入口的旧目录管理/互联网封面候选列入排除说明；缺少测试本身没有被列为缺陷。
- 大多数交互、并发和远端故障场景尚需修复时增加针对性回归。统一测试通过说明现有测试通过，无法排除这些尚未覆盖的分支。
- 构建产物、依赖缓存和二进制媒体不计入逐行源码覆盖；依赖字节码只作行为佐证。资源动画/媒体样本的 partial 记录保留，不以程序解析替代人工逐行阅读。

高优先级问题的独立反证核查见 [复核记录](<triage-verification.md>)。
