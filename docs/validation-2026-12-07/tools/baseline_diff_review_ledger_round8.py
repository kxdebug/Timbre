"""Publish an explicit per-file hunk review ledger for the fixed post73 diff.

Notes describe a static scope review. They are not unit/device test outcomes.
All output paths are new audit artifacts; existing artifacts are never replaced.
"""
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
PARTS = ROOT / 'docs/validation-2026-12-07/parts'
LABEL = 'baseline-diff-audit-round8-post73-01'
index_path = PARTS / (LABEL + '-hunk-index.json')
index = json.loads(index_path.read_text(encoding='utf-8'))
notes = {
'MainActivity.kt': 'APP-01仅为初始播放effect增加savedInstanceState空检查，保留导航与用户首屏设置。',
'BaiduDriveProvider.kt': 'CLOUD-01移除作为身份凭据的路径缓存，回退重新取meta并要求唯一匹配fs_id；原鉴权/域策略未改。多一次meta请求是必要成本，非冗余回退。',
'CloudDriveLibrary.kt': 'CLOUD-05只移除没有folderChildren即跳过TTL的条件，成功时间戳及force判断保留。',
'RemoteLibraryMutationGate.kt': '新增core单例非重入Mutex，DI构造和withLock是协调入口，需调用方遵守gate→shelf顺序；不能当无直接构造调用的死代码。',
'ChineseNumeralNormalizer.kt': '解析失败保留整run后continue，避免二次处理旧char/跳字；解析成功路径仍append数值。',
'AudiobookFolderSnapshot.kt': '三份集合区分登记、已解析、未解析，isComplete依未解析集合；普通data合同不是冗余包装。',
'AudiobookFolders.kt': '新增snapshot普通Flow成员，旧all保留，避免用过滤all伪造完整性。',
'ShelfFolderImporter.kt': '新增成员URL迁移合同，明确顺序/碰撞/同根/祖先边界；core合同支撑feature实现，无core→feature声明。',
'BookContentRepo.kt': 'getOrPut扩展改成员共锁，新增update/claim，不允许改变id；删除旧非原子扩展有对应调用方迁移。',
'BookRepository.kt': '新增restoreBook一次提交及后置position发布，原公共方法保留。',
'ChapterRepo.kt': '新增expectedDuration CAS更新合同，用于仍存在行，返回Boolean用于拒绝过期回调。',
'RemoteLibraryMutationCoordinator.kt': '新增core接口避免Delete feature依赖WebDAV实现，泛型block由生产binding提供。',
'RemoteUrlMigration.kt': '新增pending/commit/resume/ack及旧API保留，阶段语义不同，不把旧兼容API仅凭生产调用减少删除。',
'RemoteUrlMigrationIntent.kt': '持久owner/op/双prefix与不透明加密配置字段，为精确重放/确认所需。',
'BookContentDao.kt': '新增Room @UpdateExisting返回行数，拒绝旧身份INSERT；Room注解是隐式生成用途。',
'BookmarkDao.kt': 'allForChapters新增bookId限定并更新repo调用，章节重叠不串所有者。',
'ChapterDao.kt': 'UPDATE duration按id+expectedDuration，不写其他元数据，行数供CAS判断。',
'62.json': '全文新增schema已读；新intent表owner主键/op唯一，旧五entity对象和FTS触发器与初始61结构比较完全相同。',
'BookmarkBackupContributor.kt': '三参成功映射限定恢复、空映射跳过、online映射重建chapter query；旧二参兼容保留而不是错误合并。',
'AudiobookFoldersImpl.kt': '一次permission快照+未解析登记，取消传播，grant同时校验scheme/authority；all委托snapshot保留ABI。',
'BookContentRepoImpl.kt': '内容创建/更新/claim/停用共mutex；更新UPDATE-only不复活迁移旧行，NC覆盖DAO成功到cache发布；显式DI provider替代注解绑定。',
'BookRepositoryImpl.kt': '整库观察章节changes、原子update/restore/位置发布均已读；onStart先组装再订阅非重放changes的静态窗口单列，未动态确认。',
'BookmarkRepoImpl.kt': '同事务查询改传book.id，配合DAO所有者合同，无旁支变化。',
'ChapterRepoImpl.kt': '写入/cache/changes统一dbMutex+NC，时长CAS后读当前行；非重放changes与首次onStart窗口需受控复现。',
'LegacyStateClaimer.kt': '唯一文件根及完整章节映射、provider/volume真实路径、目标保护、书签与章节迁移同Room事务；未知/歧义返回null保留旧内容，失败不冒称迁完。',
'RemoteUrlMigrationImpl.kt': '新intent与Room改ID同事务、owner冲突及前缀占用保护、resume不二次重写、ack精确字段；旧migrate禁止pending时另写，缓存→shelf顺序保留。',
'AppDb.kt': '删56自动丢表spec，改显式迁移；新增intent entity/DAO和VERSION62，旧实体不删。',
'PersistenceModule.kt': '新增Singleton BookContentRepo provider注入真实claimer，旧RoomDatabase绑定保留；框架入口非无调用冗余。',
'RemoteUrlMigrationIntentEntity.kt': 'Room entity与schema一致；普通toIntent方法当前源码搜索无调用，低收益候选仅限该方法，不能删Room实体。',
'RemoteUrlMigrationIntentDao.kt': 'Room生成查询由AppDb暴露，实际升级/持久用例使用；生产raw SQL路径存在不代表DAO/实体可删。',
'Migration32to34.kt': '绑定从单值改贡献Migration Set，修注册缺口，迁移SQL主体未改。',
'Migration34to35.kt': 'DELETE补正确占位符，传入-1语义保留。',
'Migration35to36.kt': '裸table名改SELECT * FROM，列读取与其他转换保留。',
'Migration56.kt': '旧四表先迁新表再drop；孤儿/冲突/重复/非法位置拒绝并事务保留旧库，可能阻止坏旧库打开为保留策略，不是静默清除。',
'Migration61.kt': '仅创建intent表与唯一索引、贡献Set；Room62路径有框架隐式入口。',
'KotlinxDataStoreSerializer.kt': '仅SerializationException转CorruptionException，不吞普通IO或取消。',
'VoiceDataStoreFactory.kt': '坏文件先复制唯一副本再返回默认，真实IO失败保留传播；路径/迁移列表原语义保留。',
'FileContents.kt': '查询返回非空、空cursor与无row明确失败，移除吞异常；返回类型非空是逻辑匹配清理。',
'ParseContents.kt': '无cursor/查询异常不再成功空目录，真实空cursor仍解析为空列表。',
'RealCachedDocumentFile.kt': '错误保存并传播，成功才标contentResolved且清error，保留下一次重试机会。',
'JdrArchive.kt': '目录entry读1字节拒绝有数据条目，预算绕过入口关闭，普通文件预算未改。',
'SandboxHttp.kt': 'raw body取脚本Content-Type，SetCookie数组保留原字段边界，旧scalar改cookie pair拼接；普通headers合并保留。',
'ExtensionInstallRecovery.kt': 'pending记录代次/manifest与hadDir，文件工作成功后删journal，旧无journal歧义失败保留；路径限扩展根，非断电完整性声明。',
'ExtensionManager.kt': 'installed/mutation前恢复、代次单调、切换前journal、提交/回滚统一恢复；sourceEnabled/sourceOrder和包插入位置保留，无网络/SAF旁支覆盖。',
'ExtensionStore.kt': 'packages单独failOnReadError且恢复migration；通用create默认false保留，坏registry不作为空表送删除恢复。',
'OnlineAutoPrefetcher.kt': '每章及等待后重查enabled/wifi/clearEpoch；epoch由整链入口捕获防clear后再发布，当前请求取消策略未冒充全网络保证。',
'OnlineBookCacheManager.kt': '注册session owner、按源恢复、清除等待store提交、手动提升已自动预取文件并更新done；队列失败传播保留，不用旧快照覆盖进度。',
'OnlineChapterDownloader.kt': '取消开始即cancel socket，发布时仍核stillWanted，同源校验scheme/host/port；源自定义headers保留。',
'OnlineChapterFileCache.kt': '路径点段编码+canonical目录约束，手动/自动所有权与发布共锁，clear epoch抑制重发；兼容一参completeDownload仍被测试调用。',
'OnlineHlsStreams.kt': 'headers防可变map外部修改，新增chapter上下文绑定跨域头，旧单参合同不混当当前会话；旧API实际测试入口保留。',
'OnlineHttpOrigin.kt': 'HttpUrl正规解析并比较scheme/host/port，凭据不会仅因字符串前缀命中发送。',
'OnlinePlaybackCatalog.kt': '进度mutex+epoch隔离restore/remove/显式选章，pending期间屏蔽旧tick，force flush等提交，未知时长保持0；失败/代次匹配路径已读。',
'OnlineShelfBackupContributor.kt': '保存前force flush当前catalog后读shelf，原筛选/序列化不变。',
'OnlineSourceService.kt': '会话owner后注册避免DI环、按扩展源恢复、restore/reset与remove清cache共位置锁；原封面/字段/addedAt合并保留。',
'OnlineStreamingDataSource.kt': '200忽略Range时丢前缀，206不二次skip，返回剩余长度并关闭失败response；同源token正规比较。',
'ResumeOnlineCachingOnAppStart.kt': '不再用内置server开关挡扩展任务，resumePending自检源可用；日志enabled读取本身不是业务门槛。',
'CurrentBookResolver.kt': '书签路径新增最新snapshot覆盖合法book/chapter/非负位置，失败回退已加载书，原book解析保留。',
'PlayerController.kt': '异常/取消已完成Deferred不再getCompleted抛死缓存，成功连接复用，已断开释放后重建。',
'PlaybackModule.kt': 'HLS per-chapter factory与动态offload flow接线，原音频属性/范围路由保留；DI scope限定播放，非新增feature依赖。',
'DurationInconsistenciesUpdater.kt': '从put旧snapshot改CAS duration更新，false返回仍在finally清heal标记，不吞新字段。',
'VoicePlayer.kt': '章/mark选播、paused不prime保存章、底层stop抑继承prepare、回退job身份位置保护、新bookRequest精确清标记；相同book旧取消不清新请求。',
'PositionUpdater.kt': 'force时等待当前书catalog flush再Room位置，普通tick无新增force。',
'PrefetchDataSource.kt': '取消标记与active source原子所有权；open安装前后检查cancel，读前后检查；并发close依上游支持，未据wrapper推导所有delegate全可取消。',
'PrefetchScheduler.kt': 'CacheWriter由结构化async/runInterruptible持有，finally cancel writer并关闭专用source；异常close日志不覆盖正常结果。',
'BookPlaylistSynchronizer.kt': '去掉等数量即成功，缓存itemIds仅同chapter身份可复用，保留prefix比较。',
'OnlineHlsDataSourceFactory.kt': '每请求用canonical章取源头，服务器bearer仍独立同源，非全局最后cookie。',
'OnlineHlsMediaSourceFactory.kt': 'HTTP late rebuild从mediaId恢复在线身份，per-chapter HLS source保留DRM/error配置；旧构造实际测试/反射用途保留。',
'PlaybackService.kt': '独立scope保留原dispatcher，UNDISPATCHED捕获flush、挂起让Main返回，finally逐项释放后cancel；teardownScope为生命周期持有意图，不当死字段。',
'BookParser.kt': '先读已有，IO分析在getOrPut锁外完成，最后同锁创建候选，避免suspend default闭包或旧snapshot put。',
'ChapterFiles.kt': '显示name自然排序并URI破平局，递归先排序孩子；顺序复用于解析，未用opaque documentId排章。',
'ChapterParser.kt': 'displayOrder接线、显式preserveFileOrder、批末失败仍flush未发布章；原分析批大小/元数据算法保留。',
'CoverExtractor.kt': '异常继续传播区别无图，取消处理后抛；影响由扫描捕获路径承接。',
'CoverSaver.kt': '先完整编码并验compress，update提交后删除旧图，异常清新图；NC确保发布/清理顺序，未把跨存储称原子事务。',
'CoverScanner.kt': 'generated marker不挡新图，旧无图marker版本升级，失败不写无图结论，成功提交后置applied防finally删新图。',
'MediaScanTrigger.kt': '自动/手动scan先恢复pending，withStableLibrary包含cover+结构化子任务，成功才记lastCompleted；坏owner恢复阻断扫描的可用性仍需合同与故障场景。',
'MediaScanner.kt': '全枚举错误/claim完整性、合并旧章保失败章、原子update保最新进度、probe错误隔离；未把partial当完整停用。',
'PlaybackAwareIo.kt': '统计实际获得permit数量并在finally释放，取消在acquire内部也归还已有份额，acquireLock只串获取步骤。',
'MatroskaCoverExtractor.kt': '远端factory按scheme路由，错误不再成功false；接口统一SeekableMatroskaDataSource与注入依赖均有用途。',
'MatroskaMetaDataExtractor.kt': 'Factory创建匹配SAF/HTTP数据源，核心EBML读逻辑未重写。',
'Media3SeekableDataSource.kt': '64KiB缓冲、位置/越界/short-read控制、seek重开，未知length明确受控失败而不冒称支持。',
'SafSeekableDataSource.kt': '统一seek接口，IO异常转parse失败，不再当EOF无图，生命周期字段保留。',
'ChapterTrackProcessor.kt': 'trackId查实际trackIndex统一访问四张表，缺失拒绝；chapter文本readFully短读循环和unsigned长度。',
'Mp4BoxInput.kt': '记录open真实length、read<=0结束避免空读死循环，原position累计语义保留。',
'Mp4BoxParser.kt': 'tkhd visitor实际注册、父/源边界前验payload，metadata上限16MiB；超大合法metadata会跳过是明确上限，非OOM兜底。',
'Mp4ChpaterExtractorOutput.kt': '新增trackIds列表配合tkhd，旧chapter/handler字段保留。',
'TkhdVisitor.kt': 'v0/v1按规范偏移取真实trackId，@Inject与parser构造接线为实际使用。',
'AutoEnableSleepTimer.kt': '使用Clock.instant与当前system zone，取消固定旧zone；时间窗口算法未改。',
'ShakeDetectorImpl.kt': 'finally对成功与取消都stop，原sensor缺失行为未改，不将既有等待问题归为新变更。',
'strings.xml': '仅卸载扩展确认文案改为保留记录/进度但未缓存章节可能失效，两个locale一致，无其它翻译覆盖。',
'TianyiDriveProvider.kt': '家庭接口失败上抛，显式错误类型数组拒绝，missing/null兼容保留；厂商count语义未外推。',
'AnnouncementChecker.kt': '成功空文本权威停止镜像回退，HTTP非200失败继续后续endpoint，连接finally关闭保留。',
'AvailableUpdateStore.kt': '新DataStore qualifier/provider/serializer缓存可用更新；DI和序列化隐式入口不按文本无调用删，未作文件大小安全外推。',
'UpdateNotifier.kt': '启动读缓存且过滤当前版本，再每日节流，成功写新状态；dispatcher仅构造用不存属性为真实冗余清理。',
'MultiStatusParser.kt': 'DAV namespace/status先验后skipSelf，propstat成功与legacy状态分开，普通文件和ETag保守授权删除；错误不当完整空列表。',
'WebDavBackupService.kt': '精确映射优先/推测冲突拒绝、选择项限定regular+strongETag条件删除、restore原子仓库接线；legacy标签helper只删恒true参数保行为。',
'WebDavCacheEvictor.kt': '0上限也逐出，仍只按实际cacheSpace计算超量，负值coerce0。',
'WebDavClient.kt': 'Digest绑定origin、DELETE加If-Match；第二失败分支删同throw类型判断，异常对象及次数行为未改。',
'WebDavDataSource.kt': '每open独立transfer、先登记Call、取消后按readLock关闭response，未发布response由opening独占；206校验区间、长度/total，5参工厂ABI保留。',
'WebDavDigestAuthenticator.kt': 'scheme/host/port任一异源拒绝challenge响应，同源digest尝试上限保留。',
'WebDavFolders.kt': '解密失败服务器与已删除区分；注册移除仍直sourcesStore不再入Library gate，避免Delete在stable gate内自锁。',
'WebDavLibrary.kt': 'commit→resume/cache/shelf→来源/current→server→ack前向恢复，owner冲突/占用保护、全局gate和分组import gate→shelf；源URL须仍属当前服务器，失败保intent。',
'WebDavPlaybackCache.kt': 'enabled检查先于复用cache，查询/clear可打开旧进程磁盘，removePrefix边界保留；开cache失败日志/空返回仍为原策略。',
'WebDavResource.kt': '新增entityTag和isRegularFile保守默认false，供有状态成功propstat删除绑定。',
'ShelfCollectionsBackupContributor.kt': '仅从实际tileOrder派生folder顺序后过滤备份成员，原metadata内容保留。',
'ShelfCollectionsStore.kt': '新迁移按slash边界并目标有效folder优先，保旁书/定义/order；与grouped import固定gate→editMutex顺序，不加反向gate。',
'DeleteBookViewModel.kt': 'HTTP删除走core coordinator等恢复后fresh id校验，NC完成成员/登记/停用，扫描在gate外；本地SAF delete转IO，在线删除原分支不改。',
'BookOverviewCategory.kt': '首章0才未开始、最后已知时长章接近末尾才finished，unknown不猜总时长。',
'BookOverviewViewModel.kt': 'pending token时真实playBook再complete与导航，失败仅cancel匹配token；无pending保持原导航，旧job不能清新token。',
'OnlineSearchSection.kt': '结果按source/id去重且canonical key，移架协调器绑定同一service再用，不匹配fallback保兼容；未宣称fallback具成员清理。',
'OnlineShelfRemoval.kt': 'feature内协调成员+service移除，进入前可取消，NC护本地连续步骤，compositionLocal与DI provider各有实际入口。',
'BookmarkViewModel.kt': '新增书签用最新播放位置resolver，保存参数/回调保留。',
'AddBookmarkDialog.kt': 'IME/按钮共一次submit，提交后dismiss，正常文字输入不变。',
'CloudDriveSettingsViewModel.kt': '注销不归stop取消但仍代次抑制UI回写；browse继续取消，busy保护保留。',
'CropTransformation.kt': 'cacheKey加入源尺寸与rect坐标，核心transform像素算法不变。',
'AddContent.kt': 'DisposableEffect attach/stop接已retain VM，离页generation失效，原Toast收集保留。',
'AddContentViewModel.kt': 'attached+generation筛迟到完成/错误、back/openWebDav主动stop；安装本地提交不伪装跨文件事务。',
'BookPlayController.kt': '实际UI onSeek捕获viewState.seekTarget，不能只在VM测试有guard。',
'BookPlayViewModel.kt': 'buffering用播放意图，书签用新snapshot；seek读selected后unfiltered live并核book/chapter/mark，cold路径核loaded章mark，明确目标setPosition。',
'BookPlayViewState.kt': '新增immutable seekTarget书/章/mark，无额外公共层级或feature依赖增量。',
'BookPlayContent.kt': '按seekTarget key重建slider，用rememberUpdatedState抑旧回调，横竖屏两布局接线齐全。',
'AskForReviewDialog.kt': '单选语义/读屏星数与filled动画分开，原评分click数值保留。',
'review_rating.xml': '新增中英plurals星数标签，quantity与format占位正确，对应radio语义。',
'WebDavBackupFolderScreen.kt': 'saving时按钮/导航禁用与BackHandler，canUseCurrentFolder绑定真实loading/error状态。',
'WebDavBackupFolderViewModel.kt': 'generation淘汰旧load/choose，保存原path快照及saving，异常解除saving，返回保护不误提交上一层。',
'WebDavBrowseViewModel.kt': 'list代次/取消与配置root边界，新addAsShelfFolder承接gate→shelf；网络list后仍ensureCurrent，NC本地已开始提交合同保留。',
'WebDavCacheViewModel.kt': 'IO读取/clear后revision触发usage重读，不再只盯maxBytes变化。',
'WebDavServersScreen.kt': '密码visual/keyboard语义，saving期间编辑/测试/保存禁用，原输入展示保留。',
'WebDavServersViewModel.kt': '保存in-flight保护、dialogSession和连接generation淘汰旧结果、保存密码空白探测一致，取消传播且还原saving。',
'BaseWidgetProvider.kt': '真实goAsync持PendingResult，8秒updateAndWait后finally finish；广播入口framework隐式使用保留。',
'TriggerWidgetOnChange.kt': '暂停时增加positionFlow观察，同章seek触发刷新，播放时原有节流保留。',
'WidgetUpdater.kt': 'update仍异步wrapper，新增suspend updateAndWait可等待渲染；RemoteViews恢复visibility正反分支齐全。',
'new_module.main.kts': '创建前验证segments/目录/settings注册，mkdirs成功才写build；仅授权开发脚本改变，不生成新实际模块。',
}

def note(record):
    path = record['path']
    base = Path(path).name
    if base == 'build.gradle.kts':
        if path == 'app/build.gradle.kts':
            return '仅androidTest schema assets及已有catalog测试依赖，app身份/版本/签名/打包/release段与基准一致。'
        if path == 'features/review/play/build.gradle.kts':
            return '仅增加Compose UI test与debug测试manifest依赖，无生产/版本/发布配置变化。'
        if path == 'features/widget/build.gradle.kts':
            return '仅testImplementation增加mockk/coroutines test既有alias，无生产依赖边。'
    if base not in notes:
        raise ValueError('Missing reviewed note: ' + path)
    return notes[base]

read_ranges = [(1,508),(509,895),(896,1422),(1423,1902),(1903,2349),(2350,2899),(2900,3341),(3342,3701),(3702,3976),(3977,4362),(4363,4704),(4705,5104),(5105,5303),(5304,5760),(5761,6121),(6122,6581),(6582,7109),(7110,7563),(7564,7983),(7984,8417),(8418,8777),(8778,9281),(9282,9503)]
assert all(read_ranges[i][1]+1 == read_ranges[i+1][0] for i in range(len(read_ranges)-1))
records = []
for item in index['records']:
    records.append({**{key: value for key, value in item.items() if key not in ('reviewStatus','reviewNotes')}, 'reviewStatus':'all_frozen_diff_hunks_read_and_scope_reviewed', 'reviewNotes':note(item), 'limits':'Static scope/retention review; not proof of business correctness, runtime pass, or all surrounding source lines read.'})
result = {'createdAt':datetime.now(timezone.utc).isoformat(), 'audit':index['audit'], 'diff':index['diff'], 'diffSha256':index['diffSha256'], 'readMethod':'functions.read sequential explicit ranges, all returned complete; not a filename-only or prior-21-file review', 'completeReadRanges':read_ranges, 'nonTestFilesReviewed':len(records), 'hunksReviewed':sum(len(item['hunks']) for item in records), 'unreadNonTestFiles':[], 'unreadNonTestHunks':[], 'testReview':'174 changed test inputs in fixed snapshot inventoried, not all test oracles reviewed by this task', 'records':records, 'staticRiskReport':'docs/validation-2026-12-07/parts/baseline-diff-audit-round8-post73-flow-window.md', 'noRuntimeTestsExecuted':True}
output = PARTS / (LABEL + '-review-ledger.json')
with output.open('x',encoding='utf-8') as stream:
    json.dump(result, stream, ensure_ascii=False, indent=2)
md = ['# post73 非测试逐文件hunk审核清单\n\n', '绑定固定diff SHA-256 `'+index['diffSha256']+'`。逐hunk阅读范围为固定diff1–9503行，所有137个非测试文件与376 hunks实读。此清单不是全部源文件上下文或运行验证通过证明。\n\n', '|序号|文件|diff范围 / hunk数|审阅记录|\n|---:|---|---|---|\n']
for item in records:
    target = '../../../'+item['path']
    md.append(f"|{item['index']}|[{Path(item['path']).name}](<{target}>)|{item['diffStartLine']}–{item['diffEndLine']} / {len(item['hunks'])}|{item['reviewNotes']}|\n")
md_path = PARTS / (LABEL + '-review-ledger.md')
with md_path.open('x',encoding='utf-8') as stream:
    stream.write(''.join(md))
print(json.dumps({'reviewLedger':output.relative_to(ROOT).as_posix(),'reviewLedgerSha256':hashlib.sha256(output.read_bytes()).hexdigest(),'readableLedger':md_path.relative_to(ROOT).as_posix(),'files':len(records),'hunks':result['hunksReviewed'],'unreadFiles':[]},ensure_ascii=False))
