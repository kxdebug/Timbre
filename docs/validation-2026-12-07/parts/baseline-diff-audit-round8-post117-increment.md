# post73 → 固定105生产增量审查（post117交付）

已审完本次实际生产增量：**3文件、6 hunk、+18/−21行**。旧、新三个变化生产文件全文均已读取；760个非测试输入全量比较路径/hash，757项相同、3项修改、无新增/删除。捕获与收尾两次核验均为**760/760 live等于固定105**。本轮无新增阻断项；另报告1项合同支持的低收益清理候选，未修改生产。

基准为旧post73快照 → 固定#105源码输入，**没有用HEAD作内容基准**。本报告补在 [旧全量审查](<baseline-diff-audit-round8-post73.md>) 之后，不重复宣称重审原9503行/137文件/376hunk。机器可核验主数据见 [baseline-diff-audit-round8-post117-increment.json](<baseline-diff-audit-round8-post117-increment.json>)，完整增量见 [baseline-diff-audit-round8-post117-increment.diff](<baseline-diff-audit-round8-post117-increment.diff>)。

本轮捕获：`2026-12-07T11:38:33.498079+00:00`；收尾：`2026-12-07T11:47:18.787897+00:00`。固定105采集于 `2026-12-07T10:41:37.092109+00:00`。这些是快照时刻，不等于持续冻结保证。

| 锚点（实际重新计算） | SHA-256 | bytes |
|---|---|---:|
| [workspace-baseline.zip](<../../../.device-validation/review-fixes-20261207/workspace-baseline.zip>) | `1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5` | 10,159,801 |
| [baseline-diff-audit-round8-post73-01.json](<baseline-diff-audit-round8-post73-01.json>) | `cae751d01a457bfa1b97659dd79ba6df4beb1232955980c13ef87682737c460b` | 599,685 |
| [baseline-diff-audit-round8-post73-01-production.diff](<baseline-diff-audit-round8-post73-01-production.diff>) | `3ecc8ed543ad26d09e574ebd4ae0f101dcd1613bfbde746f462b053e16401016` | 424,888 |
| [round8-scanner-host-105-source-inputs.json](<../../../.device-validation/review-fixes-20261207/round8-scanner-host-105-source-inputs.json>) | `b14cef16a70ba0693d61d9a597f5dada3b304c7f60e73562484f7681b24f8db9` | 242,884 |

初始ZIP的943个成员已逐项重算hash与大小，全部匹配旧JSON内archive.entries。由943项叠加changes.current并处理新增/删除，精确得到旧1117路径/hash；未靠当前live猜旧文件。旧selection比105前缀多出的 [AGENTS.md](<../../../AGENTS.md>) 与 [architecture.md](<../../architecture.md>) 已全文补读，当前hash与旧post73逐一相同，故1136补至1138可比输入。

| 输入范围 | 旧post73 | 固定105（补齐后） | 变化 |
|---|---:|---:|---|
| 非测试（生产、资源、构建、脚本、schema、两份文档等） | 760 | 760 | 3修改；757相同；0新增/删除 |
| 测试/仪器输入 | 357 | 378 | 21新增、2修改；0删除 |
| 全部可比输入 | 1117 | 1138 | 26变化路径 |

全量路径/hash分别归档于 [old-post73-path-hashes.json](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/old-post73-path-hashes.json>)、[fixed105-comparable-path-hashes.json](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/fixed105-comparable-path-hashes.json>)；主JSON逐项登记全部760非测试的旧hash、新hash与capture live hash。发现范围沿用旧selection：`git ls-files -co --exclude-standard`仅列路径；排除build/.gradle/.kotlin与google-services文件，未扫入被ignore的A下UI05草案/SHUI harness。

三个旧生产文件分别应用初始ZIP → 旧post73的4、1、1个既有hunk重建；每个上下文/删除行均断言匹配，最终原始字节SHA与旧changes.current一致。两个CRLF文件保留CRLF，entity保留LF及末尾换行；重建无猜测。增量diff按LF展示统一hunk，metadata登记原始字节hash/长度/CRLF/末尾换行，旧新原始字节副本均在下表证据链接。

增量diff：**118行，6,807 bytes**，SHA-256 `5108e8c4025ed56740b25e7ff3d6968c5bb8d4cd06da06a43741a4570df1072b`。

| 变化文件 | post73 SHA-256 → 固定105 SHA-256 | hunk / 增删 | 原始字节证据 |
|---|---|---|---|
| [BookRepositoryImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt>) | `9f992c8a8f8ab7d66f142706c1df01e9ff2a400be77339fd570d259ecfa1454e` → `86fc7cc165630971a260499e940ee0f74fa5416b94d2e874ed7fbf04d41c0a9b` | 3 / +16 −9 | [旧](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/old-post73/core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt>) / [新](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/fixed105/core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt>) |
| [RemoteUrlMigrationIntentEntity.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/RemoteUrlMigrationIntentEntity.kt>) | `147cb49647b8c110019ec63ae7047f9d8b1a79f89d86dbfeb700631d55d87ea7` → `7f940f8e7422e8261d24d28ce2cdd4f981a2a1a549a98f07b63b2195108bad47` | 2 / +1 −10 | [旧](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/old-post73/core/data/impl/src/main/kotlin/voice/core/data/repo/internals/RemoteUrlMigrationIntentEntity.kt>) / [新](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/fixed105/core/data/impl/src/main/kotlin/voice/core/data/repo/internals/RemoteUrlMigrationIntentEntity.kt>) |
| [CoverExtractor.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt>) | `53100fd61a4a203eecb33eea568e3339868a57c13edf229fef1ecd538a863541` → `7a0b62e1a6cd6c1a25476cbde85a7bd3b256b094296455e6383267b5d9929d64` | 1 / +1 −2 | [旧](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/old-post73/core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt>) / [新](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/fixed105/core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt>) |

**逐hunk结论。**

1. [BookRepositoryImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt>)：旧219行/新226行全文读取。diff第6行import hunk均有用途；第29行整库flow、第44行单书flow和helper共同改为先建立chapter订阅，再发送初始Unit并在下游组装。`UNDISPATCHED`在真实SharedFlow收集前不交回父协程，修复旧onStart先读旧c1、在c2挂起而丢最后事件的窗口；Unit合流后每次重读全部相关章，不把合流当事件审计。active过滤、distinct及positionFlow分流保留。channelFlow持有子job，flatMapLatest替换与collector取消会释放订阅，没有脱离父scope的Job或新增锁。实际 [ChapterRepoImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/ChapterRepoImpl.kt>) 先更新cache后发事件，[BookContentRepoImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt>) 的content/position分流和 [书架调用上下文](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewViewModel.kt>) 已核对。

   回归oracle [BookRepositorySubscriptionWindowRegressionTest.kt](<../../../core/data/impl/src/test/kotlin/voice/core/data/regression/BookRepositorySubscriptionWindowRegressionTest.kt>) 全文200行：初始/内容替换后两种flow各设真实chapter gate，断言DB已更新、content未变、最终观察到2000；另验证first、替换、cancel后三种订阅释放。[BookRepositoryObservationRegressionTest.kt](<../../../core/data/impl/src/test/kotlin/voice/core/data/regression/BookRepositoryObservationRegressionTest.kt>) 全文46行验证chapter-only刷新与live position不重发整库。#82相关XML实读8/8，整模块131/131。此处没有新阻断发现；既有上游SharedFlow replay=0/capacity64/DROP_OLDEST未变，不外推所有极端突发调度或原子整库快照。

2. [RemoteUrlMigrationIntentEntity.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/RemoteUrlMigrationIntentEntity.kt>)：旧26行/新17行全文读取。diff第77行删unused import，第87行仅删普通toIntent方法。实体五字段、owner主键、opId唯一index/构造器保持；[RemoteUrlMigrationIntentDao.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/dao/RemoteUrlMigrationIntentDao.kt>) 仍真实使用该entity。[RemoteUrlMigrationImpl.kt](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationImpl.kt>) 第112–134行直接raw SQL映射Intent，[RemoteUrlMigrationDurableRegressionTest.kt](<../../../core/data/impl/src/test/kotlin/voice/core/data/repo/RemoteUrlMigrationDurableRegressionTest.kt>) 第433–450行独立比对raw/typed/生产pending，不依赖被删helper。对可比源码集合扫描toIntent调用为0，证据 [symbol-reference-scan.json](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/symbol-reference-scan.json>)。#79两份XML实读9+3=12/12，含磁盘重开、冲突回滚、身份匹配及61→62升级/唯一约束。清理有依据；不把实体/DAO/迁移贡献当死代码，也不声称排除任意外部动态反射。

3. [CoverExtractor.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt>)：旧91行/新90行全文读取。唯一hunk在diff第107行，把真实AutoCloseable retriever的await放入use，成功/异常/取消均调用close；原catch继续重抛，Matroska分支及封面写入未改。[CoverScanner.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt>) 全文364行核对：取消继续上抛、失败不会落永久无图marker，未应用临时封面在finally清理。close内部异步请求release，不能只凭use语法声称资源已同步释放。[CoverExtractorCancellationRegressionTest.kt](<../../../core/scanner/src/test/kotlin/voice/core/scanner/CoverExtractorCancellationRegressionTest.kt>) 全文224行使用真实MetadataRetriever+可控MediaSource，取消时禁止完成preparation，先观察source/period各释放1次，再收尾放行并join worker；成功无图用EMPTY组返回false、显式失败保留注入异常链，均有释放计数与worker退出oracle。#104对应XML实读3/3，#105全scanner归档139/139。未发现此增量新的阻断风险；宿主控制不替代全部provider/网络/设备场景。

**仅报告的清理候选 C-post117-01。**

[CoverExtractor.kt](<../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt>) 第78行私有返回`TrackGroupArray?`与第42–43行唯一调用`?: return false`可作为最小清理候选。不是仅凭问号推断：实际安装Media3 1.10.1的 [package-info.javap.txt](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/package-info.javap.txt>)、[exoplayer-source-package-info.javap.txt](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/exoplayer-source-package-info.javap.txt>) 均标NonNullApi；[NonNullApi.javap.txt](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/NonNullApi.javap.txt>) 实际声明Nonnull + TypeQualifierDefault(TYPE_USE) + Kotlin STRICT。[MetadataRetriever.javap.txt](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/MetadataRetriever.javap.txt>) 第133行泛型返回无NullableType覆盖，[MediaPeriod.javap.txt](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/MediaPeriod.javap.txt>) 第92行getter亦无nullable覆盖。成功实现从MediaPeriod.getTrackGroups经InternalResult.trackGroups填入future，失败走setException：见 [MetadataRetrieverInternal$RetrievalTask$MediaSourceHandlerCallback$MediaSourceCaller$MediaPeriodCallback.javap.txt](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/MetadataRetrieverInternal$RetrievalTask$MediaSourceHandlerCallback$MediaSourceCaller$MediaPeriodCallback.javap.txt>) 第146行、[MetadataRetrieverInternal$1.javap.txt](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/MetadataRetrieverInternal$1.javap.txt>) 第112行。私有wrapper catch重抛、没有null回退，唯一调用与三控制吻合，故在该API合同内null分支不可达。可单独删除私有?与elvis，**本轮未改**。这不是证明违规自定义MediaPeriod或库bug绝无可能返回null。AAR与class SHA见 [media3-library-evidence.json](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/media3-library-evidence.json>)、[media3-exoplayer-evidence.json](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/media3-exoplayer-evidence.json>)。

**历史运行证据（本轮只读归档，未自行运行）。**

| 历史批次 | 实读XML汇总 | 证据 |
|---|---|---|
| round8-intent-helper-cleanup-79 | 2 suites；12/12；failure/error/skipped均0 | [运行元数据](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/historical/round8-intent-helper-cleanup-79.json>) / [日志](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/historical/round8-intent-helper-cleanup-79.log>) |
| round8-chapter-flow-module-82 | 27 suites；131/131；failure/error/skipped均0 | [运行元数据](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/historical/round8-chapter-flow-module-82.json>) / [日志](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/historical/round8-chapter-flow-module-82.log>) |
| round8-cover-cancel-fixed-104 | 1 suites；3/3；failure/error/skipped均0 | [运行元数据](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/historical/round8-cover-cancel-fixed-104.json>) / [日志](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/historical/round8-cover-cancel-fixed-104.log>) |
| round8-scanner-host-105 | 27 suites；139/139；failure/error/skipped均0 | [运行元数据](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/historical/round8-scanner-host-105.json>) / [日志](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/historical/round8-scanner-host-105.log>) |

全部57份JUnit XML已重新解析、复制归档并逐份SHA登记于 [historical-junit-summary.json](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/historical-junit-summary.json>)；日志包含BUILD SUCCESSFUL，run元数据exit0。关键source/oracle与105的绑定结果见 [historical-source-bindings.json](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/historical-source-bindings.json>)，不是把#79误当后续Flow/封面修复的测试。#80旧Flow红/#81绿的历史上下文见 [review.json](<../../../.device-validation/review-fixes-20261207/logs/round8-chapter-flow-evidence/review.json>)，本次没有执行该复现。各批总数覆盖的是当时各自的源码输入，不合并成新测试通过总数。

**测试增量与捕获后漂移。**

下列仅清点旧post73→固定105的测试输入，完整旧/新hash及bytes在主JSON的testChangesThrough105；21新增、2修改不等于23个测试方法。未审核完整测试oracle。

| 状态 | 固定105路径 |
|---|---|
| added | [mka_simple_chapters.mka](<../../../app/src/androidTest/assets/scanner-matroska/mka_simple_chapters.mka>) |
| added | [mka_with_cover.mka](<../../../app/src/androidTest/assets/scanner-matroska/mka_with_cover.mka>) |
| modified | [ScannerFaultDocumentsProvider.java](<../../../app/src/androidTest/java/voice/app/ScannerFaultDocumentsProvider.java>) |
| added | [CoverSaveRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/CoverSaveRegressionDeviceTest.kt>) |
| added | [PartialDeviceEnvironment.kt](<../../../app/src/androidTest/kotlin/voice/app/PartialDeviceEnvironment.kt>) |
| added | [ScannerCoverRetryRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/ScannerCoverRetryRegressionDeviceTest.kt>) |
| added | [ScannerIoCancellationRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/ScannerIoCancellationRegressionDeviceTest.kt>) |
| added | [ScannerMatroskaRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/ScannerMatroskaRegressionDeviceTest.kt>) |
| modified | [ScannerParsingRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/ScannerParsingRegressionDeviceTest.kt>) |
| added | [ScannerPartialRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/ScannerPartialRegressionDeviceTest.kt>) |
| added | [ScannerRegistrationDeviceComponents.kt](<../../../app/src/androidTest/kotlin/voice/app/ScannerRegistrationDeviceComponents.kt>) |
| added | [ScannerRegistrationDeviceFixtures.kt](<../../../app/src/androidTest/kotlin/voice/app/ScannerRegistrationDeviceFixtures.kt>) |
| added | [ScannerRegistrationRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/ScannerRegistrationRegressionDeviceTest.kt>) |
| added | [WebDavBrowseTimingDeviceFixtures.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavBrowseTimingDeviceFixtures.kt>) |
| added | [WebDavBrowseTimingRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavBrowseTimingRegressionDeviceTest.kt>) |
| added | [WebDavCacheUsageDeviceFixtures.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavCacheUsageDeviceFixtures.kt>) |
| added | [WebDavCacheUsageRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavCacheUsageRegressionDeviceTest.kt>) |
| added | [WebDavFolderTimingDeviceFixtures.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavFolderTimingDeviceFixtures.kt>) |
| added | [WebDavFolderTimingRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavFolderTimingRegressionDeviceTest.kt>) |
| added | [WebDavUiTimingDeviceFixtures.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavUiTimingDeviceFixtures.kt>) |
| added | [WebDavUiTimingRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavUiTimingRegressionDeviceTest.kt>) |
| added | [BookRepositorySubscriptionWindowRegressionTest.kt](<../../../core/data/impl/src/test/kotlin/voice/core/data/regression/BookRepositorySubscriptionWindowRegressionTest.kt>) |
| added | [CoverExtractorCancellationRegressionTest.kt](<../../../core/scanner/src/test/kotlin/voice/core/scanner/CoverExtractorCancellationRegressionTest.kt>) |

收尾 2026-12-07T11:47:18.787897+00:00 再核验760非测试均等于105；可比路径新增/缺失均0。相对105另有4份既有androidTest漂移，未纳入固定105测试增量；相对本审计首次capture再漂移 0 份。每份105/live完整hash见主JSON与 [final-source-verification.json](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/final-source-verification.json>)：

| 捕获后变化输入（仅漂移） | 105 hash → 收尾 live hash |
|---|---|
| [WebDavBrowseTimingDeviceFixtures.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavBrowseTimingDeviceFixtures.kt>) | `4ad9909d1c30a547aa461e22c08f74a380a8f343c3d68e980f235d2e5e68b72a` → `b68905dc0231904de65f3cf5757f962ed0413f85ba4dff2a4567a8ead4024a54` |
| [WebDavBrowseTimingRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavBrowseTimingRegressionDeviceTest.kt>) | `54002a8629baca676230fffc5fc14dcb00d1777d94a89ad016da1a472147baf2` → `6a538d8b211ad74f0bb00286201d84032acc1b1055a2813ffaed2b92ad3cef35` |
| [WebDavFolderTimingDeviceFixtures.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavFolderTimingDeviceFixtures.kt>) | `c20c1bf99fe2a151bad7ef4eb1af14747f61fb0de5214df4388e1125110e0d95` → `9d7838b414d0c983140b778586acb2034c97fa6cdc26a0873ff8267ae9e5bb71` |
| [WebDavFolderTimingRegressionDeviceTest.kt](<../../../app/src/androidTest/kotlin/voice/app/WebDavFolderTimingRegressionDeviceTest.kt>) | `7b435e8f6aa5dafefbbbf53d3143ac3b1981335deca656879b469eab2503542e` → `5826eb724ba1f96753284d7dd5ac3c994f7ec617b4edd655e857cf48746f3eb7` |

旧报告中的两项范围限制继续保留：pending恢复持续失败可能在scan block之前阻断其它本地扫描；共享gate覆盖较长枚举/解析/封面过程，其等待时长与取消释放仍需受控慢端点验证。这3份增量没有改变相应路径，本轮未新跑场景，不能把它们标为已关闭；它们也不因仍存在就自动成为本轮新增缺陷。旧Flow初次订阅窗口则有本轮读取的精确修复与历史定向oracle支持。

本轮实读边界可核对 [source-read-ledger.json](<../../../.device-validation/review-fixes-20261207/logs/post117-increment-audit/source-read-ledger.json>)：变化三文件旧/新全文与6hunk全部读完，相关调用与定向oracle另列。未完成的是**全量test oracle、未变源全文、真实设备/账户/UI/网络/性能及最终APK绑定**；不外推应用无bug，不外推94项闭环。没有运行Gradle、ADB、formatter、测试或应用逻辑；没有修改生产、测试、配置、矩阵或README。新增仅限指定三份D交付与A审计工具/证据。
