# DATA-01～07 复现、修复与 MuMu 回归方案

当前阶段：主代理已冻结源码基线，并授权本代理编写 data 范围内的针对性红测试。生产代码仍未获准修改。本代理不执行 Gradle、ADB 或设备操作；主代理统一执行测试、保留失败证据，再通知进入修复阶段。此文件是方案，不是已执行结果。

## 执行与证据合同

1. 为每项先写能在基线生产实现上编译、进入目标分支并失败的断言。不能用“新增 API 尚不存在”的编译错误算复现。
2. 红测试不得使用修复后的实现替代真实被测代码。数据迁移使用真实 Room 打开并运行生产 DI 注册的迁移；并发测试使用真实仓库及委托真实 DAO 的显式屏障。
3. 主代理分别保存基线与修复后测试 XML、堆栈、测试类和方法、源码/APK hash。重跑应能从干净的独立 fixture 再现，避免把首次失败污染后产生的成功算修复。
4. MuMu 由主代理独占，目标 serial 为 `127.0.0.1:7555`、Android 12；测试使用隔离 validation 包和自建数据，不操作用户正式包。主代理后续授权 data 仅编辑两个专有文件：[DataMigrationFixtures.kt](../../../../app/src/androidTest/kotlin/voice/app/DataMigrationFixtures.kt) 和 [DataMigrationRegressionTest.kt](../../../../app/src/androidTest/kotlin/voice/app/DataMigrationRegressionTest.kt)；共享 app 配置、TestGraph、依赖和 schema assets 仍由主代理负责。
5. Robolectric 下的 Room 测试、MuMu 上的真实 Room/文件操作、界面操作分别记证据，不能互相冒称。原 SQLite SQL 模型仅保留为审查辅助，不作为此次迁移/设备通过证据。

## 第一批红测试落点与失败标准

| 编号 | 计划测试类 | 基线应出现的业务失败 | 修复后的最低通过标准 |
| --- | --- | --- | --- |
| DATA-01 | `LegacyStateUpgradeRegressionTest` | 填充的 51/56 旧书籍、位置、书签经实际 Room 升级后找不到 | 元数据、完整章节、当前章、42000ms、倍速/增益/时间和书签在新持久模型中完整可恢复 |
| DATA-02 | `BookContentConcurrencyRegressionTest` | 批量活动更新挂起时成功保存90000ms，放行后被旧10000ms覆盖 | DAO与缓存都保留90000ms，活动状态按批量操作生效；同时核对新仓库重开后的值 |
| DATA-03 | `DataStoreCorruptionRegressionTest` | 实际工厂读取坏JSON/未知主题值抛出解析异常 | 恢复默认值后可再次updateData且文件可反序列化；正常I/O/取消不被伪装成损坏 |
| DATA-04 | `HistoricalMigrationPathRegressionTest` | 版本32缺真实注册路径；版本34在真实迁移中报SQL异常 | 32/34旧库经生产集合和真实Room打开到当前版本，无fallback清库 |
| DATA-05 | `BookmarkIdentityRegressionTest` | 四参restore拿到old→A成功映射后仍因A/B路径歧义跳过书签 | 仅恢复到映射指定A，章节正确、无警告、重复恢复幂等；未成功映射的书籍不写附属记录 |
| DATA-06 | `BookRepositoryObservationRegressionTest` | 单个持续collector等不到章节时长更新 | 不重订阅、不改BookContent即收到新时长；数据库持久值一致 |
| DATA-07 | `BookmarkIdentityRegressionTest` | B查询返回A书签；A同章同时间导致B恢复错误去重 | 查询严格所属书籍，B恢复创建自己的行，Only(B)备份含B书签 |

新增测试统一放在 `core/data/impl/src/test/kotlin/voice/core/data/regression/`，便于主代理过滤运行。该路径下的辅助 fixture 只能提供数据、真实 Room 环境和 DAO 屏障，不实现被测修复算法。

## DATA-01：旧版填充数据库的真实 Room 迁移

准备版本51和56的磁盘数据库，由 MigrationTestHelper 根据已导出 schema 创建，填入以下合法状态后关闭：两章、当前第二章、位置42000、倍速1.5、skipSilence=true、gain=3、固定addedAt/lastPlayedAt、一条固定UUID书签。旧文件路径使用测试context独立目录，保留明确的旧书籍身份及当前章节关联。

随后通过 `Room.databaseBuilder(..., AppDb::class.java, sameName).addMigrations(*allMigrations()).build()` 实际打开；`allMigrations()`来自与生产相同的Metro集合，Room自己补充声明的自动迁移。必须强制打开、查询真实DAO，不能仅生成或顺序回放SQL。断言完整状态而非只验证最终schema。另加混有新表记录的56起点，防止修复覆盖已迁移的新记录。

身份衔接是独立验收门槛：旧绝对文件路径、旧UUID与当前BookId/ChapterId/SAF URI之间的映射需要明确。如果只能先把旧表数据保存到待认领区，必须继续验证重新导入后认领且不覆盖新进度；“把行复制成不可达UUID/file书籍”或“另存SQL/JSON但未接入恢复”只能记防丢中间状态，不能宣称完整修复。此处可能需要scanner在注册后调用data的认领接口，应先由主代理协调。

MuMu建议由主代理在隔离包的androidTest放同样的填充fixture，先运行基线迁移断言，再运行修复后断言；之后启动书架、选中该书、读取42000ms，暂停/强停/重启后再确认。若需要SAF路径映射，使用测试DocumentsProvider或受控注册流程，记录bookId/chapterId映射，不能拿不存在的路径替代成功播放。

## DATA-02：有次序证据的真实并发屏障

第一条data内红测试走当前公开接口setAllInactiveExcept：使用BookContentRepoImpl、BookRepositoryImpl和真实Room DAO，测试包装器只拦住insertAll入口；写入前发出entered，等待release。活动更新已读取旧快照但尚未提交时，启动真实updatePlaybackPosition(persist=true)。直接执行的测试DAO executor配合TestCoroutineScheduler.runCurrent推进保存；然后放开批量写入。基线应回到10000ms，修复后应为90000ms，且DAO、缓存、重建仓库读数一致。测试不能用sleep竞速。

扫描章节更新另需scanner代理对实际MediaScanner调用链加屏障用例。本代理不复制scanner算法到data测试，因为那会把手写旧get/copy/put固定在测试里，新增原子API后仍无法正确验证调用方修复。

拟协调接口：BookContentRepo新增以最新内容为输入的原子update操作，覆盖读、变换、持久化和缓存发布；BookRepository与批量活动更新共用同一更新边界，scanner的storeChapters改为原子变换，不能只给put加锁。新接口精确签名由主代理协调确认后再修改生产；CloudDrivePlayback等直接put调用也需其负责人核对。测试还应保留实时位置不触发整库流、云播放不受扫描停用的现有保护。

## DATA-03：真实文件恢复与启动回归

在Robolectric临时应用filesDir下建立唯一datastore文件，使用当前VoiceDataStoreFactory读取，不用MemoryDataStore。覆盖截断Boolean JSON和未知ThemeMode枚举，期望默认值恢复，随后updateData正常落盘。反例验证正常有效文件不重置，I/O错误继续传播。

修复预期将确定的反序列化损坏转成CorruptionException并提供受控恢复策略；不得catch Throwable或吞取消。工厂也创建URI注册等不可随意丢弃的数据，需明确恢复时是否保留坏文件供诊断，不能用删除全部应用数据或重置Room绕过。

MuMu由主代理预置隔离包的坏onboardingCompleted/themeMode文件，冷启动确认主Activity可进入、无FATAL EXCEPTION；设置一次新值，重启确认新值保存。这里只破坏测试包指定文件，不清除整包代替修复。

## DATA-04：真实迁移图与历史起点

32/34没有导出schema，使用FrameworkSQLiteOpenHelper按当前历史迁移定义构造相应旧表并设置user_version；随后由当前Room生产迁移集合真实升级。版本32需观测“完整路径缺失”，版本34需观测实际语法错误，而非单独调用迁移方法。对已确认支持的起点逐个验到当前版本；修复32/34后若暴露同链更早/更晚缺陷，保留新的失败证据逐项处理，不跳过失败的迁移。

MuMu先通过仪器用例验证32/34到当前版本可打开，再重开确认user_version和当前表。不能开启fallbackToDestructiveMigration来通过。

## DATA-05、07：书签映射、归属和幂等

全部使用真实BookContentRepo/ChapterRepo/BookmarkRepo，贡献者通过ShelfBackupContributor类型调用实际三/四参重载，确保默认重载派发路径真实发生。

DATA-05 fixture：备份来自old/books/42；目标A与B位于不同NAS的相同/books/42路径，A一章60000ms、B两章120000ms，都有1.mp3。给定已成功主恢复映射old→A，四参restore必须只在A内匹配章节。空的成功映射应阻止附属记录写入；旧的两参独立恢复兼容策略需显式保留。若统一恢复要求online映射先产生，贡献者restoreAfterBooks排序需要与backup/online负责人协调。

DATA-07 fixture：A与A/B两个BookContent共享一个ChapterId，在A写书签；B查询必须为空。恢复B同章同时间书签后，数据库应同时有A/B两条归属不同的记录；Only(B)保存必须包含B。修复尽量只调整DAO owner条件与仓库传参，不改变BookmarkRepo公共合同，也不靠删除A书签修复。

MuMu由主代理在受控WebDAV服务注册父子目录和两个同路径NAS身份，保存/恢复书签并强停重开核对；至少保留数据库bookId/chapterId/time证据，界面截图只能作辅助。

## DATA-06：保持同一个collector

先放入一书一章42000ms，启动持续repo.flow collector并消费首次值。只通过chapterRepo.put写同ID章节50000ms，不写BookContent、不重启collector。期望在有界超时内收到50000ms；基线应因为没有新emission失败。修复后还要检查positionFlow的高频更新不会再次重建整个书架。MuMu暂停播放时在相同订阅下重扫元数据，核对卡片剩余时间变化。

## 与其他负责人的协作

- scanner SCN-03：已读取 scanner 提供的真实 SAF 故障 provider 测试；拟复制独立 provider 到 data 测试，经过实际 adapter 调用后断言根注册保留、迁移 done=false。当前主代理正编译并执行首批 DATA 用例，为避免同时修改编译输入，暂缓新增该集成测试；不能只造一个空目录当故障。
- scanner SCN-04：本地书源快照需要注册身份和枚举完整性，避免部分权限丢失时反激活仍注册的书。拟新快照同时包含resolved books、registered URIs/IDs、isComplete或未解析条目；all()保持兼容，由MediaScanTrigger消费新合同。未确认签名前不跨区改生产。
- scanner DATA-02：实际扫描调用者切换原子内容更新由scanner负责人实施；data负责公共API、仓库锁及其回归。
- backup/online DATA-05：成功书籍映射的范围、online贡献者顺序由主代理统筹；data只改自己的贡献者与测试。
- 两个专有 Android 迁移测试文件由 data 编写；app 共享配置、隔离包、schema 资产打包、MuMu/ADB及基线/修复APK均由主代理处理。

## 交给主代理的运行过滤建议

红测试编写完成后提供实际类名；计划命令仅供主代理执行：

```powershell
.\gradlew.bat :core:data:impl:testDebugUnitTest --tests 'voice.core.data.regression.*' --offline --console=plain --max-workers=2
```

主代理应保存每项预期失败对应的测试方法/XML/堆栈，不把编译错误、fixture构造错误、超时死锁或环境失败当作目标缺陷复现。设备过滤类为 `voice.app.DataMigrationRegressionTest`，包含51/56填充迁移和32/34历史路径共4个方法；设备执行命令由主代理确定。

## 当前交付状态（待主代理执行证据）

- core 已有6个测试类、16个测试方法和2个辅助fixture。前两轮发现的 RoomDatabase 关闭 helper、5处未使用 putBook 结果导致的 Werror 均仅修正测试；尚无 core 业务复现结果。
- Android 已有1个测试类、4个方法及独立fixture。主代理本轮反馈编译无错误，准备装MuMu执行；目前没有设备业务结果，不能宣称 DATA-01/04 已复现。
- 生产代码仍冻结；所有修复、修复后测试、身份衔接验证和MuMu严格回归均未完成。
