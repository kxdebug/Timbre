# core/data 全量代码审查

审查日期：2026-12-07。结论：确认 7 项可行动缺陷，其中 P1 两项、P2 五项；未确认 P0 或 P3。以下结论针对读取时的当前工作区，包含未提交文件，不以 Git HEAD 或旧审查报告代替当前代码。

## 范围与验证边界

已先完整读取 [AGENTS.md](../../../AGENTS.md) 与 [architecture.md](../../architecture.md)，通过 glob 枚举并完整读取两个 data 子模块的 114 份源码/测试文件、两份构建脚本、19 份 Room schema（43–61）及一份忽略规则，共 136 份范围内文件。没有读取 build 生成物，没有修改生产或测试代码，没有再启动代理。逐文件记录见 [data.json](../coverage/data.json)。外部调用链文件单独列入覆盖清单，未读全者明确标为 partial。

本代理未自行执行 Gradle。主代理提供的统一构建/单元测试结果见 [validation.md](../validation.md)，其中说明了 up-to-date 复用和未进行设备端测试的限制。这里的并发、恢复和数据迁移缺陷没有被描述为已经通过 Android 端运行复现。另执行了隔离的 Python SQLite 内存探针，验证具体 SQL 的语义；它不是 Kotlin/Room 完整迁移测试，原始输入/输出及限制见 [data-sql-probe.txt](../evidence/data-sql-probe.txt)。

## DATA-01 · P1 · 旧表仍保存状态的数据库直接升级会永久删除进度与书签

**最小位置：** [Migration56.kt:6–10](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration56.kt#L6-L10)。

**触发条件与影响：** 用户数据库仍由旧的 bookSettings/bookMetaData/chapters/bookmark 表保存有效书籍状态，例如从版本 51 直接升级当前版本 61；或者 52–56 的库仍有尚未转存的旧状态。56→57 删除四张旧表后，书籍元数据、播放进度、倍速及书签不再可恢复。此问题不适用于旧状态已经转存到新表的数据库，也不声称普通 60→61 升级会删除这些数据。

**实际调用与已有保护核对：** [PersistenceModule.kt:33–39](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/PersistenceModule.kt#L33-L39) 的生产入口仅注册 Migration 集合后 build，没有迁移前导入、Room callback 或恢复分支。[AppDb.kt:27–36](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/AppDb.kt#L27-L36) 实际连通 51→52、52→53、53→54、54→55、55→56、56→57 等步骤；51→52 是无 spec 的自动迁移。[51.json](../../../core/data/impl/schemas/voice.core.data.repo.internals.AppDb/51.json) 只有四张旧表；[52.json:235–420](../../../core/data/impl/schemas/voice.core.data.repo.internals.AppDb/52.json#L235-L420) 添加三个新表，没有旧行到新行的转换合同。之后的手工 53→54 仅重置新章节修改时间，56→57 的 spec 仅声明 DeleteTable，没有 onPostMigrate 转存。全库旧表读取位置追踪也没有发现生产侧的文件导入或统一转存器；当前只有名称相近的迁移测试。

**复现：** 准备版本 51 的旧库，写入一条合法书籍、一条章节、positionInChapter=42000 的设置和一条书签，不预先创建新表记录；通过当前生产 Room 构建入口打开到 61。检查旧表已消失，而 content2/bookmark2 没有对应记录；重新扫描即使重建书籍，也不能重建旧进度或用户书签。

**根因与建议：** 表结构升级把“创建空的新表”和“删除旧表”连通了，却没有把路径式旧身份转换为当前 URI 身份及迁移对应状态的阶段。删除之前应完成可验证、可重试的状态转存；若 URI 授权必须由用户补充，应先保留旧状态，等重新注册后映射再删除。应增加填充旧数据的 51→61 和 56→61 测试，并断言状态，而不只是验证表结构。

**证据性质：** 静态确认迁移路径和缺失转存；SQLite schema/删除语句模型实测旧书籍=1、旧书签=1，在新表为空的情况下删表后两者均无法从新表读回。模型未执行 Room 的完整自动迁移链，未在 Android 上复现。[DataBaseMigratorTest.kt:33–48](../../../core/data/impl/src/test/kotlin/voice/core/data/repo/internals/internals/DataBaseMigratorTest.kt#L33-L48) 的贯穿升级用例从空表出发，无法保护此情况。

## DATA-02 · P1 · 扫描直接写入旧 BookContent 快照，可覆盖刚保存的播放进度

**最小位置：** [BookContentRepoImpl.kt:90–98](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt#L90-L98)；同类批量路径为 [BookContentRepoImpl.kt:71–77](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt#L71-L77)。

**触发条件与影响：** 播放或拖动进度的同时，重扫正在播放的书并更新其章节列表，或者批量激活/停用与该书状态更新交错。扫描提交的整行来自较早快照，能把后来保存的 currentChapter、positionInChapter、lastPlayedAt、倍速等字段一起写回旧值。最后落盘的可能是旧位置，暂停后重新进入或重启会回退，已保存的 seek 也可能丢失。

**实际调用与已有保护核对：** [BookRepositoryImpl.kt:124–129](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt#L124-L129) 和 [BookRepositoryImpl.kt:139–159](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt#L139-L159) 确实用同一 mutex 保护 updateBook/updatePlaybackPosition；但 [MediaScanner.kt:202–232](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L202-L232) 直接从 BookContentRepo 取快照，复制章节字段后调用 put，完全绕过这把锁。put 和 setAllInactiveExcept 仅在首次填充缓存时使用 cacheMutex，实际整行 DAO 写入和缓存发布不共享更新事务。扫描的“不完整章节只允许增长”和“保留当前章节”保护都基于同一旧快照，不能保护并发写入的更新。

**复现：** 在同一书籍上，用 DAO/仓库测试屏障控制交错：① 扫描读取位置 10 秒的旧内容并准备加入新章节；② 播放路径 updatePlaybackPosition(persist=true) 成功写入当前章节 90 秒，并暂停；③ 放行扫描 put 旧快照。DAO 和仓库随后读回 10 秒。另可在 setAllInactiveExcept 生成 changed 后、insertAll 前插入一次成功的播放保存，验证整行批量替换有相同覆盖问题。

**根因与建议：** 不同调用者以不可变旧快照执行跨 suspend 的读改写，写入 API 没有字段归属和共同串行化边界。应在 BookContentRepo 提供基于最新值的原子更新函数，覆盖取值、变换、持久化与缓存发布；扫描仅更新章节/激活字段，播放仅更新位置字段，必要时使用针对字段的 DAO 更新。只给 put 加一把锁，仍不能修复调用者早已读出的旧快照。需要用明确屏障覆盖扫描与播放的交错，而不只顺序调用。

**证据性质：** 静态交错分析，未运行并发 Kotlin/Android 复现。现有 [BookRepositoryImplTest.kt](../../../core/data/impl/src/test/kotlin/voice/core/data/repo/BookRepositoryImplTest.kt) 覆盖云播放活动保护和顺序位置更新，没有上述并发写入场景。

## DATA-03 · P2 · 损坏的通用 DataStore 文件会造成持久启动失败，默认值无法恢复

**最小位置：** [KotlinxDataStoreSerializer.kt:18–19](../../../core/data/impl/src/main/kotlin/voice/core/data/store/KotlinxDataStoreSerializer.kt#L18-L19)，以及 [VoiceDataStoreFactory.kt:25–32](../../../core/data/impl/src/main/kotlin/voice/core/data/store/VoiceDataStoreFactory.kt#L25-L32)。

**触发条件与影响：** 启动必读的 DataStore 文件包含无效 JSON 或不兼容枚举值，例如 onboardingCompleted 为截断布尔文本，或者 themeMode 含无法反序列化的值。反序列化异常会从 data.first()/collectAsState 逃逸，应用在启动或首帧阶段失败；重启和 updateData 不会修复坏文件，用户无法通过正常设置页面恢复。defaultValue 只覆盖文件不存在的情况。

**实际调用与已有保护核对：** serializer 直接抛出 kotlinx.serialization 异常，工厂也未设置 corruptionHandler。[StartDestinationProvider.kt:58–62](../../../app/src/main/kotlin/voice/app/navigation/StartDestinationProvider.kt#L58-L62) 在启动路由选择时必读 onboardingCompleted；[MainActivity.kt:92–94](../../../app/src/main/kotlin/voice/app/MainActivity.kt#L92-L94) 用 runBlocking 调用它，且 [MainActivity.kt:110–113](../../../app/src/main/kotlin/voice/app/MainActivity.kt#L110-L113) 直接收集两个主题 store，没有异常恢复。其他模块的专用恢复策略不会应用到这个工厂创建的 store。

**复现：** 在隔离应用数据目录中先创建无效的 datastore/onboardingCompleted，例如只含 `tru`，再启动应用；或在 serializer 测试中将对应字节交给 readFrom，然后尝试 data.first()/updateData。预期当前实现持续抛出解析异常，而非得到默认值。复现应使用测试数据目录，不能操作用户真实库。

**根因与建议：** 没有将格式损坏与普通 I/O 故障区分，也没有为可恢复设置建立损坏处理。把确定的反序列化/格式错误包装为 CorruptionException，并在工厂配置替换默认值或保留坏文件后恢复的策略；不要吞掉任意 I/O 异常或取消异常。对启动必读 store 增加损坏文件→恢复→可再次写入的测试。

**证据性质：** 静态确认异常传播链；没有实际破坏文件或运行 Android 启动。现有 store 迁移测试只覆盖合法 SharedPreferences、合法旧主题文件及默认值，没有损坏内容恢复用例。

## DATA-04 · P2 · 旧版本迁移链存在注册缺口及必然失败的 SQL

**最小位置：** [Migration32to34.kt:36–37](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration32to34.kt#L36-L37)；[Migration34to35.kt:17–18](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration34to35.kt#L17-L18)。

**触发条件与影响：** 已安装数据库处于版本 32 或 34，升级到当前 61。版本 32 的迁移没有贡献到生产使用的 Set<Migration>，Room 找不到完整路径；版本 34 虽有完整注册路径，但执行删除语句时立即报 SQL 语法错误。打开数据库失败，书架和播放无法读取；没有破坏性 fallback，旧数据仍在但应用不能使用。全新安装和从较新版本升级不受此条影响。

**实际调用与已有保护核对：** [PersistenceModule.kt:35–39](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/PersistenceModule.kt#L35-L39) 只消费 Set<Migration>。其他手工迁移均为 ContributesIntoSet，32→34 却是普通 ContributesBinding，不能进入这个集合；也没有替代的 32 起点迁移。34→35 使用 `bookId<=` 而没有 `?` 或右操作数，传入 arrayOf(-1) 不能补齐 SQL 文本。[Migration32to34Test.kt:63](../../../core/data/impl/src/test/kotlin/voice/core/data/repo/internals/internals/migrations/Migration32to34Test.kt#L63) 直接 new 后执行，没有检查生产集合；贯穿迁移测试从版本 43 起，不覆盖这两类入口。

**复现：** 对版本 32 的有效旧库使用当前生产构建入口打开，验证无法找到 32→61 路径；对版本 34 的有效旧库打开，验证 34→35 报语法错误。独立 SQLite 内存执行相同的 `DELETE FROM tableBooks WHERE bookId<=` 和参数 (-1)，实测 `OperationalError: incomplete input`。

**根因与建议：** 迁移实现测试与真实注册图脱节，旧起点未进入端到端验证。将 32→34 注册到集合，修正 34→35 的条件为带占位符的有效表达式；按实际承诺支持的历史起点验证到 61 的完整路径。将这些同链问题合并报告，避免按每个旧迁移放大数量。

**证据性质：** 注册图为静态确认，34→35 的 SQL 为独立 SQLite 实测；未执行 Android/Room 的这两个完整升级。另已读到 24→25 的字面表名错误，但当前较早版本会先因缺少完整 32 路径被 Room 拒绝，因此不把它单独列为当前可达的 SQL 发现；相关探针只作为后续修复链时的证据保留。

## DATA-05 · P2 · 书签恢复丢弃已经成功解析的书籍映射，导致本可恢复的书签被跳过

**最小位置：** [BookmarkBackupContributor.kt:63–66](../../../core/data/impl/src/main/kotlin/voice/core/data/backup/BookmarkBackupContributor.kt#L63-L66)、[BookmarkBackupContributor.kt:80–89](../../../core/data/impl/src/main/kotlin/voice/core/data/backup/BookmarkBackupContributor.kt#L80-L89)。

**触发条件与影响：** 目标设备连接两台 NAS，它们都有同名目录路径和同名章节路径；统一书籍恢复已通过名称、章节数和总时长唯一确定目标书籍，但书签贡献者独立按路径重新匹配，认为存在歧义并跳过。书籍进度恢复成功，书签没有恢复，明明已有成功映射仍产生数据遗漏。

**实际调用与已有保护核对：** [WebDavBackupService.kt:568–580](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L568-L580) 先恢复普通书籍，收集 backup→device 的成功映射，再传给贡献者的四参 restore。BookmarkBackupContributor 仅覆写两参方法；[ShelfBackupContributor.kt:37–55](../../../core/data/api/src/main/kotlin/voice/core/data/backup/ShelfBackupContributor.kt#L37-L55) 的默认重载最终丢弃映射，降到该两参方法。其 LibraryIndex 只有 ID/path 匹配；[WebDavBackupService.kt:703–716](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L703-L716) 则还支持唯一 fallbackKey。现有 singleOrNull 和云账号完整身份保护应该保留，它们不能替代使用已经验证的映射。

**复现：** 备份书籍来自 `https://old/books/42`，名称 42、章节数 1、总时长 60000，书签章节为 `/books/42/1.mp3`。目标设备有 A=`https://nas-a/books/42`（1 章、60000）和 B=`https://nas-b/books/42`（2 章、120000），两者都含同一路径的 1.mp3。书籍恢复的路径匹配有歧义，但 fallbackKey 唯一选中 A，成功映射 old→A；书签的 folderBooks 与 chapterBooks 都仍含 A、B，交集不是 single，最终 restored=0。使用成功映射先锁定 A 后，A 内章节路径本可唯一对应。

**根因与建议：** 附属数据重新推断主记录身份，绕过统一恢复的成功映射合同。覆写带 bookIdMapping 的恢复方法，仅在映射指定的成功书籍内解析章节；对没有映射的旧格式/独立恢复按明确策略处理，并继续拒绝歧义路径。添加上述“两台 NAS、不同章节数、成功主映射”的集成测试，不能只验证两参独立恢复。

**证据性质：** 静态分支及重载派发确认，未运行此恢复场景。当前书签测试覆盖无映射下的歧义拒绝，尚未覆盖使用统一成功映射。

## DATA-06 · P2 · 持续订阅书架列表不会看到单独的章节更新

**最小位置：** [BookRepositoryImpl.kt:62–70](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt#L62-L70)。

**触发条件与影响：** 暂停播放时重扫某书，音频内容或元数据发生变化，章节 ID 和书籍字段保持不变，例如完整分析重新测得时长。ChapterRepo 写入新值，但库列表只观察 BookContent，继续持有旧 Chapter 对象；持续打开的书架总时长、剩余时间保持旧值，直到另一次书籍字段写入或重新订阅。扫描完成并不会自动修复这一订阅。

**实际调用与已有保护核对：** [ChapterParser.kt:141–148](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L141-L148) 会独立保存章节；[MediaScanner.kt:224–232](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L224-L232) 在章节 ID 不变时判定 content==updated，不再 put。ChapterRepo 已有 changes 信号，单本书 flow(id) 也在 [BookRepositoryImpl.kt:98–108](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt#L98-L108) 正确消费它，但整库 flow 没有。[BookOverviewViewModel.kt:131–137](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewViewModel.kt#L131-L137) 长期订阅的正是整库 flow，随后用稳定的旧 Book 实例派生卡片。播放位置 flow 只覆盖位置，不会让章节对象变新。

**复现：** 保持一个 repo.flow() 的 collector，先得到 duration=42000 的书，再只执行 chapterRepo.put 同 ID、duration=50000 的章节，确保没有 BookContent 写入；collector 不再收到新书籍列表。调用 repo.get 或重新 flow().first 却能读到 50000，说明并非数据库写失败，而是旧订阅没有触发。

**根因与建议：** 列表流的刷新源缺少章节失效通知。将适当合并/批处理的章节变更接入库列表刷新，或按受影响书籍进行失效，避免每章一次重建全库。[BookRepositoryImplTest.kt:103–124](../../../core/data/impl/src/test/kotlin/voice/core/data/repo/BookRepositoryImplTest.kt#L103-L124) 虽名为章节变化刷新库列表，却是更新前后各调用一次 first；应改为持续 collector 验证实际第二次 emission。

**证据性质：** 静态确认，没有运行持续 collector 复现。单书 flow 的已有保护已排除，不把它一并声称为失效。

## DATA-07 · P2 · 书签查询只按章节过滤，重叠书籍会串用书签并错误去重

**最小位置：** [BookmarkDao.kt:19–20](../../../core/data/api/src/main/kotlin/voice/core/data/repo/internals/dao/BookmarkDao.kt#L19-L20)。

**触发条件与影响：** 将 WebDAV 父目录 `/A` 和子目录 `/A/B` 都作为单本书注册，两本书都包含 `/A/B/1.mp3`。这是当前浏览器支持的普通 SingleBook 注册，不要求伪造数据库。对 A 添加的书签会出现在 B 的书签页；恢复 B 的同章同位置书签时，A 的书签会被当成 B 已有记录，报告恢复成功但不创建属于 B 的行，下一次仅备份 B 时该书签又缺失。

**实际调用与已有保护核对：** [WebDavLibrary.kt:154–175](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L154-L175) 只按同 serverId+同 URL 去重，允许父子 URL 并存；SingleBook 展开也不会排除父子重叠。[MediaScanner.kt:107–110](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L107-L110) 递归 walk，实际产生共享 ChapterId。Bookmark 实体保存 bookId，新增书签也保存当前书籍身份，但 [BookmarkRepoImpl.kt:57–63](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookmarkRepoImpl.kt#L57-L63) 只把章节列表传给 DAO。UI [BookmarkViewModel.kt:70–74](../../../features/bookmark/src/main/kotlin/voice/features/bookmark/BookmarkViewModel.kt#L70-L74) 没有再筛 owner；备份恢复 [BookmarkBackupContributor.kt:96–108](../../../core/data/impl/src/main/kotlin/voice/core/data/backup/BookmarkBackupContributor.kt#L96-L108) 同样把这个结果用于去重。保存备份却按 bookId 过滤，所以错误去重会变成实际的备份遗漏。

**复现：** 注册上述两本书，在 A 的共享章节 1000ms 添加书签；打开 B 书签页，能看到 A 的条目。再恢复一个 bookId=B、chapterId 相同、time=1000 的备份书签，当前逻辑会 restored++，但 bookmark2 仍只有 bookId=A 的行。隔离 SQLite 用相同 DAO 查询实测返回了 A 的记录，查询没有任何 bookId 条件。

**根因与建议：** 查询使用章节集合代替了书签的所属书籍身份。DAO 应同时接收 book.id，并使用 bookId 与 chapterId 集合的交集查询；分块查询也应携带 owner。增加两本书共享同一 ChapterId 的显示和恢复测试，并确保仅备份 B 时能携带恢复后的 B 书签。

**证据性质：** 实际注册/扫描/显示/恢复路径为静态确认；缺少 owner 的 SQL 返回跨书记录已在隔离 SQLite 实测。未连接真实 NAS 或运行 Android UI 复现。

## 已核对并排除的候选

- 远端书源合并使用规范化 BookId 去重，来源流抛错会传播；扫描端捕获后继续本地扫描并关闭缺书停用。没有把“远端失败直接等价空库”作为 data 缺陷报告。
- 未知章节时长已使用开放结束标记，播放器定位辅助函数也保留开放区间中的旧位置；没有重复报告旧的 1ms 裁剪或零时长越章问题。
- 60→61 尾斜杠规范化迁移已处理 BookContent、Chapter、Bookmark，并按 lastPlayedAt 解决重复书籍碰撞；对应碰撞测试已读。不以“简单 REPLACE 一律丢进度”指控这条已保护的迁移。
- portable settings 通过显式条目 allowlist 写入并校验范围，未知键不写入，取消异常传播；设备凭据、服务器、备份目标、同意状态及自动备份配置没有进入 data 的 allowlist。
- 目录分组导入先注册来源再发布成员关系，已复用忽略大小写的同名文件夹，并在普通调用者取消下完成本地提交。跨文件没有文件系统事务的限制在架构中已明确，未单独把它当作缺陷。

没有以缺少测试、重复 import、无序 SQL 的理论可能性或未验证的事务线程风险凑数。服务器改址排除列表、书架成员键迁移已交其他审查部分核对，当前部分不重复计数；SAF authority 候选尚未建立当前 UI 的完整可达触发链，因此也未列为发现。
