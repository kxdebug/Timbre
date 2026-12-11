# Round8 post73：初始ZIP完整非测试差异审计

本次实际逐段读完了初始工作区至post73冻结源码的**全部137个非测试变化文件、376个hunk**，固定diff共9503行，无未读hunk。没有用此前21个定向文件的审查外推本轮全量。范围审核未发现与获授权修复无关的覆盖、依赖版本/签名发布变更或新增禁止方向项目依赖；另保留一项具体订阅时序静态疑点，交lead定向复现，**本报告不声称应用无新bug或94项已经完成**。

基准只用 [初始ZIP](<../../../.device-validation/review-fixes-20261207/workspace-baseline.zip>) 与 [943项初始清单](<../baseline-source.json>)，没有读取HEAD内容作比较。ZIP SHA-256 `1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5`；943项路径、字节数和SHA全部匹配，无重复路径。ZIP大小10,159,801 bytes，解压文件字节数之和20,904,895 bytes。

固定采集时间是 **2026-12-07 08:44:16.923207–08:44:18.380057 UTC（16:44:16–18 UTC+08:00）**。采集1117个当前输入；末尾复读无变化，策略工具再次核对无变化。label的post73仅标识本次快照，不替代构建元数据或持续冻结认证。

核心证据：

| 产物 | SHA-256 / 覆盖 |
|---|---|
| [主审计JSON](<baseline-diff-audit-round8-post73-01.json>) | `cae751d01a457bfa1b97659dd79ba6df4beb1232955980c13ef87682737c460b` |
| [初始至当前完整非测试diff](<baseline-diff-audit-round8-post73-01-production.diff>) | `3ecc8ed543ad26d09e574ebd4ae0f101dcd1613bfbde746f462b053e16401016` |
| [逐文件审核JSON](<baseline-diff-audit-round8-post73-01-review-ledger.json>) | `147d1f0f7e27825b8f46c8ce9eda265c1fc93dca676795b8b5986750f0941591`；137文件、376hunk全部实读 |
| [可读逐文件审核清单](<baseline-diff-audit-round8-post73-01-review-ledger.md>) | 每文件路径、固定diff行范围、hunk数及具体审核意见 |
| [不可变hunk索引](<baseline-diff-audit-round8-post73-01-hunk-index.json>) | 每个hunk的header和固定diff位置；初始pending索引不当作完成记录，完成状态以上方ledger为准 |
| [策略及原改动保留核验](<baseline-diff-audit-round8-post73-01-checks.json>) | 初始dirty清单、41策略文件、app4段、依赖与二进制元信息 |
| [最终输入/Room结构核验](<baseline-diff-audit-round8-post73-01-final-verification.json>) | 08:52:47.648301 UTC；760个固定非测试输入无漂移；后续测试变化单列 |
| [Flow疑点及最小gate方案](<baseline-diff-audit-round8-post73-flow-window.md>) | 静态推导、未执行，交lead独立确认 |

当前冻结范围相对943项初始基准：

| 分类 | 既有文件修改 | 新增文件 | 合计 |
|---|---:|---:|---:|
| 生产Kotlin/Java | 112 | 16 | 128 |
| 构建 | 3 | 0 | 3 |
| 生产资源 | 2 | 2 | 4 |
| 开发脚本 | 1 | 0 | 1 |
| schema62 | 0 | 1 | 1 |
| 测试/仪器输入 | 19 | 155 | 174 |
| 合计 | **137** | **174** | **311** |

初始943项中806字节一致、137修改，**删除0**。新增174项，其中一份仪器媒体asset是6,514,367 bytes二进制，SHA `fade9fb238b7b911601ac5a465afdf1beaca845f424aaecae686f32f71f49f08`；仅哈希/元信息登记，未解析或视觉检查媒体。非测试变化全部为文本。137个非测试变化不是137个独立缺陷，174项测试输入也不是174个测试方法。

本轮真实读取：完整diff1–9503行分23段由read工具返回，每段均完整、连续无缺口；具体区间在review ledger。新增文件的整段新内容均在diff里；既有文件只保证所有变化hunk及所示上下文实读，**不声称把每份源文件未变的其它行全文重读**。额外源码上下文实读为：

- [BookRepositoryImpl](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt>)1–110、168–219；[ChapterRepoImpl](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/ChapterRepoImpl.kt>)全文110行。
- [ShelfCollectionsStore](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsStore.kt>)1–115；[AudiobookFoldersImpl](<../../../core/data/impl/src/main/kotlin/voice/core/data/folders/AudiobookFoldersImpl.kt>)150–192。
- [WebDavFolders](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavFolders.kt>)1–75、140–208；[WebDavLibrary](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt>)15–78。
- [DeleteBookViewModel](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt>)109–218；[PlaybackModule](<../../../core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt>)47–76；[RemoteUrlMigrationIntentEntity](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/RemoteUrlMigrationIntentEntity.kt>)全文26行。

未读非测试hunk清单为空。未做全量测试oracle审查，174项变化测试只清点路径/字节/hash；后续测试草案与本次静态范围结论分开。没有运行Gradle、ADB、formatter或任何应用逻辑，也没有改生产、测试、配置、矩阵或README。

原用户内容保留方面，初始状态元数据有82项modified、120项untracked。202个原有dirty文件中163项字节一致、39项本轮有修改，完整列表保存在策略JSON。39项逐hunk已在本次审查，变化均能归入原发现及后续获授权的修复/调用方接线；没有以当前git diff为空忽略原未跟踪模块。这里的“未见无关覆盖”是范围审阅判断，不能写成39项原始字节未动，ZIP也不提供逐行作者信息。

主要生产变化的交叉核对：

| 范围 | 本轮逐hunk结论与边界 |
|---|---|
| data/Room | update-only和duration CAS保护旧身份不复活，NC覆盖提交到cache发布；原子restore后置position。legacy认领依据完整枚举及唯一路径，不猜未知provider。迁移56先保状态再drop旧表，坏旧库失败保留但存在无法打开的策略代价。新增intent commit/resume/ack与旧migrate分工明确，未把所有public API按当前调用少当死代码。 |
| Room62 | 对比初始61的五个完整entity对象（含FTS triggers）均相同，仅新增remote_url_migration_intents，ownerId主键、opId唯一索引。Migration61只建表/索引并贡献Set；原51..61 schema字节未改。结构相同不替代设备升级或迁移实跑。 |
| WebDAV身份协调 | Library单例binding到core coordinator，gate→shelf顺序；scan包住cover和结构化子任务，grouped import在网络完成后进入gate再提交。DeleteHTTP等恢复后fresh ID核验，成员/登记/停用后在gate外请求扫描。下层AudiobookFolders→WebDavRemoteBookSources直接更新源Store，没有再次进入Library gate，未发现此链明确的非重入自锁。 |
| 扩展 | pending代次+manifest区分未提交/已提交，journal最后清除；坏packages registry严格失败阻止误把可信live删掉；sourceEnabled、sourceOrder、包位置与通用store旧默认策略保留。恢复并不验证脚本签名，也不承诺突然断电、多进程或所有并发runtime加载窗口。 |
| scanner/封面/容器 | 注册快照完整性、递归显示名排序、错误保留旧章、批尾flush与atomic内容更新接线齐；tkhd真实注册、四表统一trackIndex、短读及边界预算；Matroska远程64KiB缓冲和seek重开，未知长度明确失败。封面先完整写新图/提交后删旧图，失败不写永久无图marker。 |
| 播放/在线 | canonical章上下文贯穿HLS工厂与HTTP late rebuild，token同源按scheme/host/port；position mutex/epoch隔离旧tick与restore，pendingStart token只有匹配请求完成/撤销；request身份防同书旧取消清新标记；paused底层stop保外层prepare；PB01独立scope先flush后逐项释放，主队列可恢复。保留后续真实服务/网络/生命周期验证边界。 |
| feature/UI | seek UI→Controller→VM捕获book/chapter/mark完整接线、cold及unfiltered live guard；buffering意图、IME单次提交、书签最新snapshot、Widget PendingResult等待渲染与visibility正反分支；源导入离页generation、云盘注销独立完成、WebDAV保存/列表代次保护均在原feature。 |
| 服务/文案/脚本 | 当前zone、shake finally清监听、成功空公告权威、可用更新缓存、评价语义及中英文卸载文案、裁剪key、中文数字失败保留run；模块生成器先验/新建成功再写入。没有无关重命名或大段格式重写来隐藏行为差异。 |

两个已经落地的生产冗余清理也已在当前完整diff重新读取：[WebDavBackupService](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt>)只删除唯一恒true私参及其条件，legacy label截断/斜杠替换与旧命名策略保留；[WebDavClient](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt>)第二次失败仍抛同一异常，只去掉与紧接无条件throw重复的类型判断。lead报告#72的72例通过不是本审计独立执行结果，本报告不借它替未测场景赋绿。

一项需定向复现的具体静态疑点：新整库flow在onStart先组装再订阅`replay=0`的chapter changes；读取c1旧数据后在c2处挂起，此时c1更新事件可能在无订阅时丢失，初始列表继续发旧数据且再无事件。准确路径、行号、旧per-book同模式归属及有界gate/健康控制见 [独立风险方案](<baseline-diff-audit-round8-post73-flow-window.md>)。此处是可验证的调度条件推导，**没有本轮运行红，不能写成已确认新bug**。lead已安排另行复现，未提前修改生产。

两个仍需合同/场景界定的范围限制：全量恢复pending失败时scan会在block之前退出，故坏owner或持续存储失败可能阻断不相关本地扫描；这是失败关闭的一致性选择，未凭静态将其定为新增可用性bug。共享gate可覆盖较长枚举/解析/cover过程，保存/导入等待时长与取消释放需要受控慢端点实测，不能仅凭Mutex范围判死锁。此前旧ID删除窗口已在本快照接coordinator，本报告不沿用旧版本“尚未接gate”的结论。

引用/框架隐式使用核对后，只新增一个低收益冗余候选：

- **候选C-post73-01：仅 [RemoteUrlMigrationIntentEntity.toIntent](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/RemoteUrlMigrationIntentEntity.kt#L19>)方法。** 在core、app、features、navigation、plugins、scripts当前源码/文本中搜索该名称，只有定义；现有持久/升级测试使用DAO/entity再手工映射。这个普通方法无@TypeConverter/注入/序列化方法注解，Room schema生成需要实体字段和构造器，不依赖该普通helper。生产迁移当前通过raw SQL映射Intent，未发现它的真实消费者。它是可考虑删除方法和相关unused import的候选，**不是实体、DAO或整个转换合同可删的结论**；未证明任意外部动态反射不存在，未实际删除或运行验证。
- 明确保留：[Migration61](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration61.kt>)的Set贡献、[PersistenceModule](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/PersistenceModule.kt>) provider、Room DAO/实体、[AvailableUpdateStore](<../../../core/update/src/main/kotlin/voice/core/update/AvailableUpdateStore.kt>) qualifier/provider、[TkhdVisitor](<../../../core/scanner/src/main/kotlin/voice/core/scanner/mp4/visitor/TkhdVisitor.kt>)注入和真实parser注册都是框架或构造用途，不能按无直接构造调用删除。
- [OnlineHlsMediaSourceFactory](<../../../core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsMediaSourceFactory.kt>)旧构造有宿主与app反射fixture入口；[OnlineHlsStreams](<../../../core/online/src/main/kotlin/voice/core/online/OnlineHlsStreams.kt>)单参方法仍被宿主/设备合同调用；hasPendingStart和单参completeDownload仍被测试真实调用。它们可以在另案评估兼容合同，不能在本审计直接删除。
- [PlaybackService](<../../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt>) teardownScope虽以写入/清空为主，是本次明确生命周期持有设计；没有据纯文本读引用少就当死字段。没有为凑清理数量扩展候选。

策略边界重新核验：已纳入初始基准的41份重点文件字节全部相同；app身份/版本/flavor、签名/buildTypes、打包、Play/release任务4段一致。仅3个构建文件增加测试依赖/测试资源，全部沿用已有版本alias；版本目录和settings插件版本未变。Room数据库版本62是授权的本地schema迁移，不能混同依赖升级或app发布版本。

静态项目声明解析未解析accessor为0；相对初始仅新增app androidTest→extension-engine边；新增feature→feature和core→feature边均为0，core main新增feature import为0。原有playbackScreen→sleepTimer以及support free/play→support api三条边仍与初始构建一致，不能误报本轮新增。DI中的core接口由feature实现/Metro聚合不等于core源依赖feature。

初始ZIP没有CI目录、Fastlane、签名/Google凭据与wrapper启动脚本的初始内容。39份可列出的范围外文件只有当前hash/大小与状态元信息，不据状态相同推断初始字节未变；被ignore的凭据未读取/披露。因此41策略检查不能外推未纳入路径。

收尾 **08:52:47.648301 UTC（16:52:47 UTC+08）** 当前发现1120项；与固定1117快照相比，只有3份新增测试和1份测试修改，760个固定非测试输入**全部无漂移**。后续测试差异明细已放final-verification，既不混入本次hunk数，也不当生产漂移：新增ScannerIoCancellation、WebDavUiTiming fixture/test，ScannerParsing测试hash变化。本审计未审核这些后续草案oracle。lead报告#75构建冻结1118与此后1120路径发现时点不同，本报告不将其误作构建输入漂移。

本报告仍未绑定新最终APK；不能把1117/1120源码或新测试归属build26旧1088 APK，也不通过任何构建通过计数推定设备全链。最终APK应另按归档清单逐项绑定。未审非测试hunk为0；未完成范围是全量测试oracle、未变源全文、动态复现/真实性能、真实账户/设备/完整UI和本次Flow疑点的定向验证，而不是笼统隐藏的未读生产清单。
