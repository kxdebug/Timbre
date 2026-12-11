# DATA 基线证据分类与修复状态

## 已执行的证据

主代理执行并保存：

- [round3 原始基线](../../../.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.txt)
- [round4 旧仪器搭配 fixed app](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.txt)
- [round4 新9项仓库用例搭配 baseline app](../../../.device-validation/review-fixes-20261207/logs/device-round4-baseline-new-components-01.txt)
- [core 基线 XML](../../../.device-validation/review-fixes-20261207/logs/data-playback-document-baseline-junit/core/data/impl/testDebugUnitTest)
- [round5 隔离旧迁移源码 XML](../../../.device-validation/review-fixes-20261207/logs/round5-isolated-data-migration-baseline-03-junit/core/data/impl/testDebugUnitTest)
- [round5 固定修复副本迁移 XML](../../../.device-validation/review-fixes-20261207/logs/round5-frozen-fixed-core-data-review-search-01-junit/core/data/impl/testDebugUnitTest)
- [round5 DATA-06 实时时钟设备基线](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-service-scanner-data-02.txt)

原 core 共16项，13失败、3通过；其中9项为业务失败，4项为 Windows Robolectric 的 SQLiteCantOpenDatabaseException，未进入升级分支，原批次仍分类为环境失败。后续夹具使用短 UUID 文件名并显式创建父目录，同四个磁盘方法已实际建库并进入业务分支：round5隔离旧迁移源码共5项、4失败/1通过，无errors/skipped；固定修复副本的同5项全部通过（DATA-01两项，DATA-04三项）。已亲读两份修后XML：failures/errors/skipped均为0，stdout/stderr为空，未见suppressed、Caused by、CANTOPEN或超时。此结果仅覆盖固定副本的原五项主机回归，不等同当前SCN-04新快照或新增SAF/媒体设备用例通过。

| 编号 | JVM 业务证据 | MuMu 基线及回归状态 | 当前修改 |
| --- | --- | --- | --- |
| DATA-01 | round5旧源码51/56真实升级后找不到旧书；固定修复副本原2项PASS | round3及round4原4例中的51/56填充升级均实际丢旧书；新SAF/媒体6例待设备回归 | 56→57显式转存file身份；完整SAF身份认领已落盘、scanner已接线 |
| DATA-02 | 批写屏障后90000被10000覆盖 | round4 baseline设备同样复现；固定版本待同用例回归 | update/getOrPut member；整行、批量停用、持久位置共锁 |
| DATA-03 | 截断Boolean、未知Theme解析异常；合法值及I/O保护通过 | round4 baseline真实磁盘2项解析失败；合法dark通过；固定版本待回归 | 解析错误转CorruptionException；保留坏文件副本；不吞I/O及取消 |
| DATA-04 | round5旧源码32/34进入生产链卡35→36裸SQL；32 Set control PASS；固定修复副本原3项PASS | round3缺32路径及34的DELETE SQL错误；round4的34越过DELETE后实际卡35→36裸tableBooks查询；最新设备全链待回归 | 32注册Set、34补占位符、35改SELECT |
| DATA-05 | 成功映射丢弃；空映射错误写入 | round4 baseline两项有效业务红；固定版本待回归 | 消费三参成功映射；空映射不写；restoreAfterBooks=true |
| DATA-06 | 已收到42000后，2秒内等不到50000；实时位置保护通过 | round4虚拟超时仍不算设备红；round5独立实时时钟用例已确认初始42k、DAO50k及同collector内容更新健康控制成立后，在chapter-only oracle真实失败；固定版本待同例回归 | 整库流观察活动书籍章节变化 |
| DATA-07 | B暴露A书签；A抑制B恢复 | round4 baseline两项有效业务红；固定版本待回归 | DAO同时限定bookId及chapterId |

round4旧仪器的32missing是 **Metro生成Set的编译快照限制**：新fixed app里的32贡献不会自动进入旧test APK的DataMigrationFixtureGraph。不能据此说新版生产注册仍坏；需重建仪器后验证。显式Migration56也进入同一Set，修后迁移验证必须使用重新编译的仪器。

BAK-03由主代理报告round4 **6/6通过**。data提供单次BookRepository.restoreBook原子变换，backup使用一次完整copy，DAO成功后才发布缓存和positionFlow；此结果不替代DATA其余用例回归。

## DATA-01 实现及保留策略

- AppDb版本仍61，原51/56/57 schema和assets未改。取消56→57直接删表auto条目，Migration56变为生产Set中的显式Migration。
- 先复制旧章节、完整内容/设置/时间和书签到chapters2/content2/bookmark2，再删除四旧表；根与媒体路径转为可读file URI，不依赖扫描猜测。
- 已有完全相同记录可复用；不同状态的主键冲突、孤儿行、无章节、重复章节、无唯一书签归属或非法位置会使整笔升级失败并保留原库。该策略可能使不一致旧库暂时无法打开，但不会静默删掉未恢复数据。
- claimLegacyState(id, chapters)与正常内容写入共用cacheMutex。已有target原样返回；唯一file根及完整章节集合匹配才迁入；不匹配/歧义返回null并保留旧记录。内容、章节与所属书签在同一Room事务内变更，提交后失效章节缓存再发布内容缓存。
- 仅接受com.android.externalstorage.documents，使用Android StorageManager实际volume.directory/isPrimary/uuid解析document ID，拒绝遍历路径、重复/缺失/错误章节和非一一对应。Android低于30或未知provider保留file状态，不猜卷路径。
- scanner在完整枚举后、batch前调用一次；返回值不被当作旧put快照，BookParser后续读取当前仓库。旧SCN-03 adapter若仍吞隐藏错误，scanner不能识别该隐藏失败，不能把本次接线称为完整SCN修复。
- 保留BookContentRepoImpl公开一参构造的旧ABI用于既有DAO测试。生产PersistenceModule显式注入真实认领依赖；专用认领fixture也构造该真实实现，不使用空参与者或算法fake。

## 设备用例交付

- [DataMigrationRegressionTest](../../../app/src/androidTest/kotlin/voice/app/DataMigrationRegressionTest.kt)：原4方法，51/56旧fixture和断言保持。
- [DataRepositoryRegressionDeviceTest](../../../app/src/androidTest/kotlin/voice/app/DataRepositoryRegressionDeviceTest.kt)：原9方法及断言保持，只调用原公共API。round4 baseline 8fail/1pass，其中DATA06仍需实时钟确认。
- [DataRepositoryObservationDeviceTest](../../../app/src/androidTest/kotlin/voice/app/DataRepositoryObservationDeviceTest.kt)：独立DATA06实时时钟用例，runBlocking(Dispatchers.IO)，先记录42k初始事件和DAO50k提交，5秒无章节事件时以真实content更新验证同collector健康，最后断言更新前应收到50k。round5 baseline实际执行：日志686/690行分别确认初始及提交，694行确认5秒real无chapter-only事件，698行同collector内容更新后收到50k，705行最终业务断言失败。安装app hash `ce4cbe389984d426ceef0824cac9f1507a25841f60609625308de2bec95c69e2`、test hash `27fd5ca03f276227effd2a472dc7f45f12c2b1293d8aeac22505df0dc41d34e7`；metadata无超时。修后同方法待回归。
- [DataLegacyStateRegressionDeviceTest](../../../app/src/androidTest/kotlin/voice/app/DataLegacyStateRegressionDeviceTest.kt) 与 [独立fixture](../../../app/src/androidTest/kotlin/voice/app/DataLegacyStateDeviceFixtures.kt)：新增6方法，真实60/120秒WAV与UUID磁盘库；覆盖重开后Android原生MediaPlayer从42秒继续、SAF精确认领、部分/错误/未知provider拒绝、已有目标保护、真实SQLite失败全回滚及cache不发布、歧义拒绝。认领使用新API，属于修后新增合同验证，不能把旧APK的方法缺失当红证据。

新增媒体用例中的原生MediaPlayer证据只证明迁移后的真实媒体URI可读、可定位及时间推进，不能替代生产MediaSession或界面验收。原五条迁移主机用例已在固定修复副本通过；新增六条SAF/媒体设备用例尚未收到执行结果。diff --check通过仅说明无空白错误。

## SCN-04 注册快照交付

- [AudiobookFolderSnapshot](../../../core/data/api/src/main/kotlin/voice/core/data/folders/AudiobookFolderSnapshot.kt) 与 [AudiobookFolders](../../../core/data/api/src/main/kotlin/voice/core/data/folders/AudiobookFolders.kt) 新增普通 `fun snapshot(): Flow<AudiobookFolderSnapshot>`：`folders`为解析成功项、`registeredUris`保留四类原登记、`unresolvedUris`记录授权或URI/factory解析失败；`isComplete = unresolvedUris.isEmpty()`。`all()`旧ABI保留。
- [真实实现](../../../core/data/impl/src/main/kotlin/voice/core/data/folders/AudiobookFoldersImpl.kt) 在一次combine中合并四类DataStore登记，只读取一次persisted grants，然后统一解析。普通grant查询失败使已登记URI全部未解析；取消继续传播。祖先授权同时限定scheme/authority及实际document ID边界，无法借同名provider或tree前缀越界。该完整性只涵盖登记解析，枚举期间故障仍由scanner独立判断；授权恢复后下一次订阅重新读取grants。
- scanner负责消费 `snapshot().first()` 以及 `snapshot.isComplete && remoteSnapshotComplete` 的缺失停用门槛，已回报接线落盘。lead允许的两个app手写fake只添加snapshot实现，与各自原有空本地输入一致；其余oracle未改。
- [AudiobookFolderSnapshotTest](../../../core/data/impl/src/test/kotlin/voice/core/data/folders/AudiobookFolderSnapshotTest.kt) 新增9项：部分授权丢失/恢复、单次grant读、祖先授权与provider/路径边界、URI及factory失败、grant查询失败重试、健康空登记和取消传播。
- [LegacyFolderMigrationReadFailureTest](../../../core/data/impl/src/test/kotlin/voice/core/data/folders/LegacyFolderMigrationReadFailureTest.kt) 新增2项真实ContentProvider→DelegatingCachedDocumentFileFactory→生产迁移链测试：Root空child cursor、Author嵌套IOException均保留旧注册/已有目标、done=false；恢复读取后同登记成功迁移。配套scanner已交付的SCN-03适配器修复，本轮data未修改适配器或旧迁移生产catch。
- 本批源码READY，尚未执行新增11项；Gradle/ADB由lead独占。建议最窄命令：

```powershell
.\gradlew.bat :core:data:impl:testDebugUnitTest --tests 'voice.core.data.folders.AudiobookFolderSnapshotTest' --tests 'voice.core.data.folders.LegacyFolderMigrationReadFailureTest' --offline --console=plain --max-workers=2
```

修后仍需scanner原SCN-04两阶段用例及真实授权丢失/恢复设备回归；不能用本批新增合同测试代替旧API基线业务红。DATA-01/04、claimer及原4迁移/9仓库设备断言保持冻结。
