# scanner / documentfile 审查（2026-12-07）

范围为当前磁盘上的 `core/scanner`、`core/documentfile`，排除所有 `build` 产物。已先完整阅读根 [AGENTS.md](../../../AGENTS.md) 和 [architecture.md](../../architecture.md)，再用 glob 发现文件、用 read 完整分段阅读全部源码、测试、构建脚本与文本测试资源。两模块磁盘源树均无自有 AndroidManifest；已追读 [LibraryPlugin.kt](../../../plugins/src/main/kotlin/LibraryPlugin.kt)、[baseSetup.kt](../../../plugins/src/main/kotlin/baseSetup.kt) 确认构建约定，没有把生成/合并 manifest 当作源码覆盖。

模块覆盖共 90 个非 build 文件：81 个 full，9 个二进制媒体样本 partial（仅发现路径并阅读使用这些样本的测试及生成脚本，没有逐字节解析样本）。详见 [scanner.json](../coverage/scanner.json)。未读取旧审查报告，未修改生产源码或测试，未启动代理。本代理未自行执行 Gradle；统一运行结果见 [validation.md](../validation.md)。未进行 Android 实机复现。除 SCN-01 另有主代理执行的受控 JVM 补证外，其他结论为**静态调用链验证**；下列复现步骤未自行在 Android 执行。

确认 12 项：P1 3 项、P2 9 项；无已确认的 P0/P3。

## SCN-01 · P1 · 取消获取多个许可时泄漏共享信号量，后续扫描可能永久等待

- **最小位置：**[PlaybackAwareIo.kt:31–38](../../../core/scanner/src/main/kotlin/voice/core/scanner/PlaybackAwareIo.kt#L31-L38)。
- **触发 / 影响：**默认每个章节取得 6 个许可，池共 7 个；等待者可以先取得部分许可，再在剩余 acquire 上挂起。添加目录、删除书或重试调用 `scan(restartIfScanning=true)` 取消旧扫描时，已取得的部分许可没有归还。多次重启可令池小于单次所需的 6 个许可，使后续扫描永久卡住，封面也共用该池。
- **复现：**池为 7，让一个任务持有 6 个许可，另一个任务请求 6 个（已获得剩余的 1 个后挂起）；取消等待者并释放持有者，池仅剩 6 而非 7。再次安排一个单许可目录/封面任务和一个 6 许可任务，在后者取得 5 个后取消；释放前者后池只剩 1，此后 6 许可分析不能完成。
- **根因：**获取循环发生在 `try/finally` 之前；Mutex 只保证获取过程不被另一个获取者穿插，并不会回滚已成功的 acquire。
- **建议：**从获取第一个许可之前就记录已取得数量，在覆盖整个获取和执行阶段的 finally 中释放该数量，或改用真正支持原子多许可、可取消获取的预算实现。
- **证据 / 已有保护排除：**[ScannerGraph.kt:55–56](../../../core/scanner/src/main/kotlin/voice/core/scanner/ScannerGraph.kt#L55-L56)、[ScannerGraph.kt:65–76](../../../core/scanner/src/main/kotlin/voice/core/scanner/ScannerGraph.kt#L65-L76) 确认应用级单例池及默认 6 许可；[ChapterParser.kt:119–126](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L119-L126) 是实际调用者；[MediaScanTrigger.kt:124–135](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanTrigger.kt#L124-L135) 确认取消旧任务。已有 [AnalysisPermitsTest.kt](../../../core/scanner/src/test/kotlin/voice/core/scanner/AnalysisPermitsTest.kt) 只验证整数预算，[ChapterParserTest.kt:219–311](../../../core/scanner/src/test/kotlin/voice/core/scanner/ChapterParserTest.kt#L219-L311) 只验证完成任务的并发数，没有覆盖部分获取后的取消。**运行补证（主代理执行，非 Android 实机）：**将当前生产 [PlaybackAwareIo.kt](../../../core/scanner/src/main/kotlin/voice/core/scanner/PlaybackAwareIo.kt) 原文件与 [scanner-permit-probe.kt](../evidence/scanner-permit-probe.kt)、[idle gate stub](../evidence/scanner-idle-gate-stub.kt) 一起在 JVM 编译，使用仓库缓存的 coroutines 1.11.0；stub 仅隔离 Android/DI 并模拟无播放等待时直接执行 block 的真实 gate 行为。[运行脚本](../evidence/run_scanner_permit_probe.py) 和 [输出](../evidence/scanner-permit-output.txt) 显示 `7 → 6 → 1`，下一次 6 许可任务在 100 ms 内未完成（`nextAnalysisCompleted=false`）。本代理已核读实验源文件和输出，没有另行运行。

## SCN-02 · P1 · MP4 声明长度在验证文件边界前直接分配，可由极小损坏文件触发 OOM

- **最小位置：**[Mp4BoxParser.kt:107–113](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxParser.kt#L107-L113)。
- **触发 / 影响：**本地或远端待导入 `.m4a/.m4b/.mp4` 的已识别 box 声明数百 MB 至接近 2 GB 的 payload，且本次扫描实际进入该 MP4 媒体分析器。解析器先扩展 `ParsableByteArray`，之后才尝试读数据；即使实际文件只有几十字节，仍会请求巨型数组，可能造成进程 OOM，具体阈值依设备。filename-only 或有效旧缓存分支可绕过解析；后续自动扫描只有再次进入媒体分析且符合网络策略时才可能重复触发，不能表述为每次启动必崩。
- **复现：**构造只含嵌套 `moov/trak/mdia/mdhd` 头的短 `.m4b`，让 mdhd 声明 `0x40000000` 大小而不提供 payload；导入该文件。静态路径会在 readFully 检出 EOF 前要求约 1 GB 数组。
- **根因：**仅把 `Int.MAX_VALUE` 当作安全上限，没有校验 payload 是否落在父 box / 文件剩余范围，也没有合理元数据预算；`scratch.reset(payload)` 发生在读取验证之前。
- **建议：**对各元数据 box、累计元数据量设置实际字节预算，检查父边界及加法溢出；大 box 流式读取或跳过。不要通过捕获 OOM 补救不可信长度分配。
- **证据 / 已有保护排除：**[MediaAnalyzer.kt:61–67](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaAnalyzer.kt#L61-L67) 在 Media3 fallback 前调用自有解析；[Mp4ChapterExtractor.kt:47–51](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4ChapterExtractor.kt#L47-L51)、[ChapterParser.kt:218–223](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L218-L223) 只捕获 Exception，OOM 不属于此类；已有 ilst 内层尺寸检查发生在整盒分配之后，不能防住。静态确认，未制作或执行恶意样本。

## SCN-03 · P1 · SAF 查询失败被转换为成功空目录，旧目录迁移会永久清空注册

- **最小位置：**[ParseContents.kt:50–53](../../../core/documentfile/src/main/kotlin/voice/core/documentfile/ParseContents.kt#L50-L53)。
- **触发 / 影响：**仍需迁移的旧 Root/Author SAF 目录在首次扫描时暂时不可读，例如存储未挂载或 provider 查询抛出 SecurityException/IOException。查询异常被吞成 null，再变为空 children；迁移认为展开成功，清空旧注册并设置迁移完成。目录恢复可读后也不再自动重试，书从书架消失，需重新添加来源。
- **复现：**保留一个未迁移旧 Root 注册，令根属性查询正常而 child query 一次失败；运行迁移，再恢复 provider。检查 Root 注册已被清空且迁移完成标志为 true，来源不会恢复。
- **根因：**[ParseContents.kt:14–16](../../../core/documentfile/src/main/kotlin/voice/core/documentfile/ParseContents.kt#L14-L16) 把失败与成功空列表合并；[RealCachedDocumentFile.kt](../../../core/documentfile/src/main/kotlin/voice/core/documentfile/RealCachedDocumentFile.kt) 没有覆盖 `error`。属性查询本身也在 [FileContents.kt:63–65](../../../core/documentfile/src/main/kotlin/voice/core/documentfile/FileContents.kt#L63-L65) 同样吞失败。
- **建议：**让 SAF 适配层保留/传播读取失败，迁移仅在所有展开查询明确成功后提交；失败时保留原注册且不要设置完成标志。
- **证据 / 已有保护排除：**[LegacyFolderExpander.kt:17–24](../../../core/data/api/src/main/kotlin/voice/core/data/folders/LegacyFolderExpander.kt#L17-L24) 直接消费空 children；[AudiobookFoldersImpl.kt:207–224](../../../core/data/impl/src/main/kotlin/voice/core/data/folders/AudiobookFoldersImpl.kt#L207-L224) 无异常即返回 true；[AudiobookFoldersImpl.kt:185–194](../../../core/data/impl/src/main/kotlin/voice/core/data/folders/AudiobookFoldersImpl.kt#L185-L194) 的 failed 保护因异常被吞不触发。静态确认；未执行迁移，未改变 DataStore。

## SCN-04 · P2 · 仅部分 SAF 授权丢失时仍停用已注册书

- **最小位置：**[MediaScanner.kt:51–61](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L51-L61)。
- **触发 / 影响：**注册了 A、B 两本书，A 的持久授权丢失而 B 仍可读，或者还有可用远端来源。A 被上游过滤，但 files 非空，扫描把 A 当作已取消注册而设为 inactive，书架无错误提示地隐藏该书。全失效保护在这种常见混合状态下无效。
- **复现：**注册 A/B 并成功扫描，只撤销 A 的持久授权，保持 B 授权，触发扫描；检查 A 的注册仍在但其内容行 isActive 变为 false。
- **根因：**`hasRegisteredFolders` 只表示至少存在注册，不能证明 `files` 是完整注册快照；代码只在全部解析为空时保留书。
- **建议：**停用依据应使用全部仍注册的稳定书 ID，或者把本地来源完整性传入扫描，存在任何不可访问注册时跳过对应的缺失停用，并报告该来源不可达。
- **证据 / 已有保护排除：**[AudiobookFoldersImpl.kt:45–53](../../../core/data/impl/src/main/kotlin/voice/core/data/folders/AudiobookFoldersImpl.kt#L45-L53) 先过滤无权限 URI；[MediaScanTrigger.kt:170–190](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanTrigger.kt#L170-L190) 只传过滤后列表及总布尔值；[BookContentRepoImpl.kt:67–81](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt#L67-L81) 确实把不在列表的非 cloud 书持久停用。[MediaScannerTest.kt:124–144](../../../core/scanner/src/test/kotlin/voice/core/scanner/MediaScannerTest.kt#L124-L144) 只覆盖全部不可访问。静态确认。

## SCN-05 · P2 · 子目录枚举失败未上报，成功的剩余章节会覆盖完整旧列表

- **最小位置：**[MediaScanner.kt:112–119](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L112-L119)。
- **触发 / 影响：**一本书分为 CD1/CD2；CD1 可读，CD2 的 SAF 或 WebDAV children 查询暂时失败。CD1 音频被成功分析，CD2 音频从列表消失，扫描把结果当作完整成功，永久裁剪已存 CD2 章节；当前章节在 CD2 时会切换到其它章并沿用原位置。
- **复现：**先导入包含 CD1/CD2 的书并把当前章设到 CD2；下次扫描只令 CD2 枚举失败。检查最终章节仅剩 CD1，错误状态未反映 CD2 不可达。
- **根因：**[Walk.kt:11–15](../../../core/documentfile/src/main/kotlin/voice/core/documentfile/Walk.kt#L11-L15) 不聚合后代错误；扫描只读 `bookFile.error`，且仅在音频列表为空时处理。未枚举到的文件不进入 ChapterParser，因此 `failedChapters` 仍是 0。
- **建议：**遍历返回完整性/错误列表，任一目录读取失败即禁止删减旧章节并上报不可达；SAF 层还须落实错误通道。
- **证据 / 已有保护排除：**[WebDavDocumentFile.kt:48–62](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDocumentFile.kt#L48-L62) 把失败记录在子实例并返回空列表；本地对应 [ParseContents.kt:14–16](../../../core/documentfile/src/main/kotlin/voice/core/documentfile/ParseContents.kt#L14-L16)。[MediaScanner.kt:183–188](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L183-L188) 无条件完整提交，[MediaScanner.kt:205–225](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L205-L225) 的分析失败保护不触发。根目录全部失败保留和远端来源解析失败保护均不覆盖这个路径。静态确认；WebDAV 交叉主审已协调由本报告记录。

## SCN-06 · P2 · 部分分析失败时仅比较章节数，新增较多章节仍会删除失败旧章

- **最小位置：**[MediaScanner.kt:206–214](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L206-L214)。
- **触发 / 影响：**旧列表 A/B/C，当前章 A；扫描时 B 因文件变动后网络/媒体分析失败，同时新增 D/E。成功结果 A/C/D/E 数量 4 大于旧列表 3，且包含当前章，于是覆盖旧列表，B 被移除。页面可能报告分析失败，但已存失败章仍然丢出播放列表。
- **复现：**在已有三章的 [MediaScannerTest.kt:147–177](../../../core/scanner/src/test/kotlin/voice/core/scanner/MediaScannerTest.kt#L147-L177) 场景中额外添加两章，再让第二章分析失败；断言旧第二章仍在会失败。
- **根因：**“结果更长”不能证明新列表是旧列表的超集。相同判断也用于导入进度提交，甚至会在最终失败计数出现前删章。
- **建议：**不完整/失败结果合并稳定 ChapterId 的并集，保留旧失败章及当前进度；只有确认完整成功的结果可以删除旧 ID。
- **证据 / 已有保护排除：**[ChapterParser.kt:131–135](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L131-L135) 从成功结果排除失败章；[MediaScanner.kt:224–232](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L224-L232) 随后持久替换而非合并。现有失败回归只有成功结果数量减少，没有“失败同时新增更多”的组合。静态确认。

## SCN-07 · P2 · 批次末项失败时未刷写章节行，整本书因悬空引用从书架消失

- **最小位置：**[ChapterParser.kt:130–141](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L130-L141)。
- **触发 / 影响：**至少 500 个音频时 publishStride>=2。若一批末项分析失败，之前成功但尚未达到 stride 的章节仍留在 `unpublishedChapters`；遇到失败直接 continue，跳过批末 flush。批次结束却发布包括这些章节的 BookContent，章节行未落库，导致已导入书无法组装、整本书隐藏。
- **复现：**新导入 500 个按序文件，只有第 20 个返回 null，其余成功。stride=2，第一次批次第 19 个成功后尚未刷写，第 20 个跳过批末分支；最终 book.chapters 引用第 19 章，但 ChapterRepo 无对应行，`bookRepo.get/all()` 不能返回该书。后续批次的 unpublished 列表重新创建，不会补写第 19 章。
- **根因：**flush 仅在成功分支中的 `isLastOfBatch || chapters.size % publishStride == 0`；[ChapterParser.kt:153–154](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L153-L154) 的批末报告前没有无条件 flush。
- **建议：**把所有残余成功章在离开批次前持久化，再发布包含它们的进度；无论最后几个 deferred 成功或失败均执行。
- **证据 / 已有保护排除：**[ChapterParser.kt:116–117](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L116-L117) 的待写列表只活在当前批次，[ChapterParser.kt:145–148](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L145-L148) 是唯一批量写入；[BookRepositoryImpl.kt:172–180](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt#L172-L180) 任一章节缺行就返回 null，[BookRepositoryImpl.kt:73–78](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt#L73-L78) 将整书过滤。现有批量测试 45 章、stride=1，未覆盖。静态确认。

## SCN-08 · P2 · SAF 的不透明 document ID 被当作章节文件名排序

- **最小位置：**[ChapterParser.kt:100–108](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L100-L108)。
- **触发 / 影响：**选择使用数字/UUID document ID 的合法 DocumentsProvider，同目录章节显示名为 `Chapter 1.mp3`、`Chapter 2.mp3`，对应 ID 却为 99、10。仅 cloud 分支读名称，本地 SAF 按 ID 排序，得到 Chapter 2 在 Chapter 1 前，自动连播顺序错误。
- **复现：**测试 provider 返回上述两个文件，URI 分别为同树的 `/document/99` 和 `/document/10`；调用解析，得到以 10 开头的章节列表，和显示名自然顺序相反。
- **根因：**稳定身份和展示/播放顺序混用。SAF document ID 不保证含文件名或父子路径；给 cloud 加的名称排序没有推广到其它不透明 ID 来源。
- **建议：**保留稳定 URI 作为身份，排序使用遍历期间取得的相对目录名和文件名，自然比较并以稳定 ID 兜底；保留现有嵌套目录顺序语义。
- **证据 / 已有保护排除：**[ChapterId.kt:12–13](../../../core/data/api/src/main/kotlin/voice/core/data/ChapterId.kt#L12-L13) 委托 [NaturalOrderComparator.kt:14–24](../../../core/common/src/main/kotlin/voice/core/common/comparator/NaturalOrderComparator.kt#L14-L24)，只拆 URI path，不查询 display name。[ChapterParserTest.kt:51–114](../../../core/scanner/src/test/kotlin/voice/core/scanner/ChapterParserTest.kt#L51-L114) 全用 file URI；[CloudFilenameImportTest.kt:23–32](../../../core/scanner/src/test/kotlin/voice/core/scanner/CloudFilenameImportTest.kt#L23-L32) 只验证已特判的 cloud。静态确认。

## SCN-09 · P2 · MP4 章节 track ID 被当作轨道顺序索引，合法非连续 ID 的章节丢失

- **最小位置：**[ChapterTrackProcessor.kt:20–23](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/ChapterTrackProcessor.kt#L20-L23)。
- **触发 / 影响：**合法 m4b 的两个 trak 的 track_ID 为 1、7，chap 引用 7，章节表实际是第二个 trak。实现查询下标 6，找不到 offsets，返回空章节；音频与标签成功时不会再借 Media3 补章节，用户失去全部内嵌章节标记。
- **复现：**将一个 chapter-track m4b 的章节轨道 tkhd.track_ID 和 chap 引用同时改成 7，保持轨道表和音频内容不变；解析仍应得到原章节，当前实现却返回空列表。
- **根因：**track ID 是标识符，不要求从 1 连续排列；输出把各表按遇见顺序追加，未记录 tkhd ID 到轨道对象的映射，20/25/30/35 行均使用 `trackId - 1`。
- **建议：**解析 tkhd，并以实际 track_ID 汇总 mdhd/stco/stsc/stts；通过 chap 标识符查对应轨道，不靠列表位置。
- **证据 / 已有保护排除：**[ChapVisitor.kt:16–17](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/visitor/ChapVisitor.kt#L16-L17) 读实际引用值；[Mp4BoxParser.kt:30–40](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxParser.kt#L30-L40) 没有 tkhd 访问器。[Mp4ChapterExtractor.kt:31–35](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4ChapterExtractor.kt#L31-L35) 接收空章节，[MediaAnalyzer.kt:75–77](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaAnalyzer.kt#L75-L77) 可直接返回。静态确认，未改二进制样本。

## SCN-10 · P2 · MP4 章节文本读取未处理短读，正常网络分片也会破坏章节名

- **最小位置：**[ChapterTrackProcessor.kt:53–57](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/ChapterTrackProcessor.kt#L53-L57)。
- **触发 / 影响：**DataSource 一次 read 只返回所需长度的一部分时，代码仍解析整个缓冲区。长度前缀可能错误，标题截断/含零字节，或者抛异常使所有章节解析失败。WebDAV 普通 InputStream.read 本来就允许短读，完整有效媒体也能触发。
- **复现：**用每次最多返回 1 字节的 DataSource 读取一个标题长度大于 1 的有效 chapter-track 数据；当前 2 字节前缀只填第一字节，随后解析错误，而 readFully 实现应恢复原标题。
- **根因：**忽略两次 `read` 的返回值及 EOF；同时文本长度使用有符号 short，会拒绝格式允许的高位为 1 的无符号长度。
- **建议：**前缀及正文使用精确读取循环并检测 EOF，按无符号长度解码且施加合理标题预算。
- **证据 / 已有保护排除：**[WebDavDataSource.kt:144–164](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt#L144-L164) 直接返回 stream.read 的实际字节数；同模块 [Mp4BoxInput.kt:35–49](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxInput.kt#L35-L49) 已有正确读取循环，但 ChapterTrackProcessor 没有使用。静态确认。

## SCN-11 · P2 · WebDAV Matroska 元数据与封面仍走 ContentResolver，远端文件永远无法解析

- **最小位置：**[SafSeekableDataSource.kt:27–28](../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/SafSeekableDataSource.kt#L27-L28)。
- **触发 / 影响：**导入 WebDAV `.mka/.mkv`，Media3 能通过有凭据的 WebDavDataSource 读取音频，但自有 Matroska 提取器向 ContentResolver 传入 `https://...`。ContentResolver 不提供 HTTP 文件描述符，也没有注入 WebDAV 鉴权：内嵌章节/标签补充与附件封面始终缺失。
- **复现：**把本模块有章节/附件封面的 mka 样本放到已配置 WebDAV；扫描后比较本地导入结果。远端有音频时长，但 Matroska 专有章节和封面提取日志出现 Cannot open URI as seekable source。
- **根因：**Matroska 读取入口只接受本地可 seek 的文件描述符，实际调用未按 URI scheme 分流到远端 DataSource 或受控临时缓存。
- **建议：**为远端实现带凭据、支持 seek/Range 的读取适配；若需缓存，限定文件大小和生命周期。勿把合法远端输入当成媒体本身损坏。
- **证据 / 已有保护排除：**[MediaAnalyzer.kt:81–82](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaAnalyzer.kt#L81-L82)、[MediaAnalyzer.kt:111–131](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaAnalyzer.kt#L111-L131) 先远端成功再直接 create(file.uri)；[MatroskaMetaDataExtractor.kt:19–22](../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/MatroskaMetaDataExtractor.kt#L19-L22)、[MatroskaCoverExtractor.kt:32–34](../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/MatroskaCoverExtractor.kt#L32-L34) 都构造该 SAF source。[CoverExtractor.kt:36–39](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt#L36-L39) 的 Matroska 分支提前返回，没有网络 fallback。静态确认，未连接服务器。

## SCN-12 · P2 · 暂时的内嵌封面读取失败被永久缓存为无封面

- **最小位置：**[CoverScanner.kt:142–149](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt#L142-L149)。
- **触发 / 影响：**新书的内嵌封面首次提取遇到短暂网络/SAF 读取失败。CoverExtractor 返回 false，扫描写 no-art marker。恢复连接后媒体 size/mtime 和章节列表不变，marker 仍相同；后续扫描跳过内嵌封面提取，书长期停留在占位封面，即使读取已恢复。
- **复现：**一本没有旁置图片、首章有 APIC 的书，首次 extractCover 的 metadata retrieval 抛 IOException，第二次恢复正常；保持文件属性不变再扫描。第二次不会再调用内嵌提取，真实封面无法恢复。
- **根因：**布尔提取结果把“确认无图”和“本次未读到”合并，no-art marker 没有失败状态或重试期限。
- **建议：**像远端目录图片查找一样返回 Found / NoArt / Inconclusive，仅对成功读完且确认无封面写负缓存；对 I/O/格式读取失败保留可重试状态或有限 TTL。
- **证据 / 已有保护排除：**[CoverExtractor.kt:78–88](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt#L78-L88) 将非取消异常转换为 null，32–43 行再转 false；[CoverScanner.kt:133–139](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt#L133-L139) 看到 marker 就直接返回。marker 的摘要 [CoverScanner.kt:243–252](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt#L243-L252) 只跟踪章节身份/mtime/size，网络恢复不会使其失效。现有 inconclusive 回归只针对 RemoteCoverFinder 的旁置图片，不覆盖内嵌提取。静态确认。

## 已核实的保护及未升级为缺陷的事项

- [resolveScanFolders](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanTrigger.kt#L236-L258) 会在远端来源流失败时继续本地扫描、禁止缺失书停用；取消会重抛。此处未照搬“远端失败清空书架”的旧式结论。
- [BookContentRepoImpl.kt:72–74](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt#L72-L74) 排除 cloud 播放书的扫描停用；[ChapterParser.kt:94–105](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L94-L105) 对 cloud 使用纯文件名导入与自然排序，保留稳定 ID；[FilenameOnlyMetadata.kt:21–22](../../../core/scanner/src/main/kotlin/voice/core/scanner/FilenameOnlyMetadata.kt#L21-L22) 保留已知时长。
- 目录完整为空时保留旧内容的行为在现有 [MediaScannerTest.kt:227–252](../../../core/scanner/src/test/kotlin/voice/core/scanner/MediaScannerTest.kt#L227-L252) 中有明确断言，本次没有把它作为未确认产品语义的缺陷。
- [RemoteCoverFinder.kt:72–83](../../../core/scanner/src/main/kotlin/voice/core/scanner/RemoteCoverFinder.kt#L72-L83) 区分目录不可达和无图；下载后检查图像 bounds，DataSource 在 finally 关闭；[CoverScanner.kt:82](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt#L82) 保护用户封面。[MatroskaMetaDataExtractor.kt:204](../../../core/scanner/src/main/kotlin/voice/core/scanner/matroska/MatroskaMetaDataExtractor.kt#L204) 及调用处 use 确认正常资源关闭。检视了恶意附件、超大图像、同步 I/O 取消和构造失败关闭路径，但未把缺少运行证据的潜在耗时/资源疑点单独升级为问题。
- [SttsVisitor.kt:26–31](../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/visitor/SttsVisitor.kt#L26-L31) 已保持 sampleCount 紧凑存储；[SttsVisitorTest.kt](../../../core/scanner/src/test/kotlin/voice/core/scanner/mp4/visitor/SttsVisitorTest.kt) 有 30 亿 sample 的回归，本次没有误报为按 sample 展开内存。

验证限制：本代理未自行执行 Gradle；统一运行结果见 [validation.md](../validation.md)。本报告没有把静态推导的复现写成实际运行结果。修复后应为上述每条复现添加针对性回归，尤其是取消时的 availablePermits、目录遍历完整性、失败批次章节行存在性与短读 DataSource；这些属于后续修复验证，本次没有改动或执行它们。
