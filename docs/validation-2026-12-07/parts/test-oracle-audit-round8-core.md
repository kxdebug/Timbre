# core/ 测试 oracle 静态审查（Round8 · 逐文件）

> **这是静态审查。本次审查未运行任何测试、未运行 Gradle / ADB / formatter，未修改任何已有文件。**
> 本报告**不外推**任何测试通过结论，**不外推** 94 项发现闭环，**不外推**设备行为。
> 所有结论仅来自源码实读（含相对 `workspace-baseline.zip` 的逐文件比对），属于"这个 oracle 若被运行，
> 能否在实现回退时变红"的可判性分析；它**不等于**"该测试当前是绿的"，也**不等于**"该项已验证"。

---

## 1. 审查范围与基线方法

- 基线：`.device-validation/review-fixes-20261207/workspace-baseline.zip`
  （SHA256 `1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5`，943 个成员）。
  用 Python `zipfile` 逐成员读取并计算 SHA-256 作为比对基准，**未使用 git HEAD**。
- 当前工作区遍历排除 `.device-validation`、`.git`、`.gradle`、`.kotlin`、`build`、`.idea`、`__pycache__`。
- 范围定义：路径以 `core/` 开头，且包含 `/src/test/` 或 `/src/androidTest/`，且相对基线 ZIP 为**新增或修改**。
- 实测结果（**审查开始时刻的快照**；本工作区为多 agent 共享，`docs/` 与
  `.device-validation/` 下其它 agent 的产物会持续增加，故"全仓新增"计数会随他人写入上升，
  但 `core/` 测试输入集合在整个审查过程中保持稳定，见下）：
  - 全仓相对基线（快照）：新增 809、修改 137、删除 0。
  - `core/` 下测试输入：**新增 66 + 修改 13 = 79 个文件**。
  - `core/` 下 `src/androidTest/` 变化：**0**（本仓 androidTest 全部在 `app/`，不在本报告范围）。
  - `core/` 下 `src/test/` 的非 `.kt` 测试资源变化：**0**（无新增/修改的测试 fixture 二进制）。
  - 因此本报告覆盖 79 个文件，即 core/ 测试 oracle 变化的**全集**。
  - 复核（审查结束时刻）：`core/` 测试输入仍为 66 新增 + 13 修改 = 79，无增减；
    全仓新增升至 816，增量 7 个全部落在 `docs/` 与 `docs/validation-2026-12-07/tools/`
    （其它 agent 的报告与记录脚本），**不含任何 `core/` 或测试源码**。

### 1.1 判定口径

| 结论 | 含义 |
|---|---|
| **真实断言** | 断言最终落在生产实现的可观察效果上（真实 Room / 真实文件系统 / 真实 HTTP 线上字节 / 真实 Media3 组件），实现回退会让它变红。 |
| **自证风险** | oracle 的期望值由测试内**重写一遍生产逻辑**或**重写一遍历史格式算法**算出，生产与测试同源同错时不会变红。 |
| **假绿风险** | 断言被放宽/条件化/吞掉，使"错误实现"仍可能通过：`A \|\| B` 析取、`if (成功) 断言 else return`、空 `catch`、只断言调用次数而不断言效果。 |
| **无法判定** | 该文件不是测试类（夹具/常量/辅助），本身不构成 oracle；其真实性由使用它的测试承担。 |

统计见第 2 节；逐文件清单见第 3 节。

---

## 2. 统计

| 指标 | 数量 |
|---|---|
| 审查文件数 | **79** |
| 真实断言 | **67** |
| 自证风险 | **4** |
| 假绿风险 | **4** |
| 无法判定 | **4** |

自证风险 4 个：
`RemoteUrlMigrationCrossOwnerRegressionTest.kt`、`RemoteUrlMigrationDurableRegressionTest.kt`、
`CoverFailureRegressionTest.kt`、`SandboxHttpWireRegressionTest.kt`。

假绿风险 4 个：
`ExtensionCorruptRegistryRecoveryRegressionTest.kt`、`TianyiDriveListingRegressionTest.kt`、
`SafFailureRegressionTest.kt`、`WebDavTransportRegressionTest.kt`。

无法判定 4 个（均为夹具，非测试类）：
`DataRegressionEnvironment.kt`、`RoomMigrationFixtures.kt`、
`OnlineRegressionFixture.kt`、`WebDavRegressionFixtures.kt`。

> 注意：`真实断言` 只说明"oracle 有真实落点"，**不说明**它覆盖了发现项的全部语义。
> 每个文件条目里的"限制"列写明它**证明不了什么**，这是本报告最重要的部分。

---

## 3. 逐文件清单

### 3.1 core/data/impl（17 个：16 新增 + 1 修改）

#### 1. `core/data/impl/src/test/kotlin/voice/core/data/regression/DataRegressionEnvironment.kt`
- **初始状态**：新增
- **对应发现项**：无（被 DATA-01…07 各测试复用的夹具）
- **审查结论**：**无法判定**（非测试类，无 oracle 断言）
- **具体依据**：L26-30 用 `Room.inMemoryDatabaseBuilder` + `directExecutor`（`Executor { it.run() }`）构建**真实 Room**；
  L31-35 装配**真实** `BookContentRepoImpl` / `ChapterRepoImpl` / `BookRepositoryImpl` / `BookmarkRepoImpl` / `BookmarkBackupContributor`；
  L22 允许注入 `decorateContentDao` 以便在 DAO 层插入闸门。L37-77 `putBook` 直接写真实 DAO。
- **限制**：本文件不含任何 `@Test`/`assert*`，不构成 oracle。其"真实性"是使用方测试的前提：
  由于 DAO 被真实调用，任何断言若读取 `env.db.*Dao().all()` 即为真实落盘读取；但若断言只读 `env.contentRepo.get()`
  则可能是内存缓存（`BookContentRepoImpl` 有 cache），需逐测试区分——本报告在相应条目中已标注。

#### 2. `core/data/impl/src/test/kotlin/voice/core/data/regression/BookContentConcurrencyRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**DATA-02**（扫描/活动状态收敛覆盖刚保存的进度）
- **审查结论**：**真实断言**
- **具体依据**：
  - L60-69 `BatchWriteGate` 只拦 `insertAll`，并 `entered.complete` / `release.await`，让 `setAllInactiveExcept` 停在写库前；
  - L35-39 在闸门内并发启动 `updatePlaybackPosition(..., 90_000L, persist = true)`；
  - L47 读**真实 DAO** `env.db.bookContentDao().all().single()`；
  - L49 `assertEquals(90_000L, persisted.positionInChapter)`，L50 再断言缓存，L51-52 断言 `isActive == false`（两个修复目标同时成立）；
  - L54-56 用**新** `BookContentRepoImpl` + `BookRepositoryImpl` 重开（丢弃旧缓存）后再次断言 90_000。
- **限制**：`runTest(timeout = 10.seconds)`（L25）。并发窗口靠单个 DAO 闸门制造，属于"一种交错"，
  不覆盖真实扫描器 + 真实多线程下的其它交错；`persisted` 断言强，但"扫描器全链路"仍未被本文件覆盖
  （矩阵里 DATA-02 的 status 也明确保留"旧冻结 scanner 调用链仍有独立 JVM 红"）。

#### 3. `core/data/impl/src/test/kotlin/voice/core/data/regression/BookRepositoryObservationRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**DATA-06**（持续订阅书架看不到单独章节更新）
- **审查结论**：**真实断言**
- **具体依据**：L20-29 Turbine 收集 `env.bookRepo.flow()`；L21 断言首值 42_000；L23 只改章节（`chapterRepo.put`）；
  L25 `awaitItem()` 必须收到 50_000（即章节-only 变更能穿透）；L26 断言**真实 DAO** `chapterDao().chapter(...)`；
  L27 断言 `contentRepo.get` 未变（证明不是靠 content 事件蒙对）。L39-41 反向对照：`persist=false` 的位置更新
  `expectNoEvents()`。
- **限制**：`runTest(timeout = 10.seconds)`（L17、L34），Turbine `test(timeout = 2.seconds)`（L20）。
  L27 的 `assertEquals(content, env.contentRepo.get(content.id))` 读的是缓存而非 DAO，是弱证据（但 L26 已用 DAO 补齐）。

#### 4. `core/data/impl/src/test/kotlin/voice/core/data/regression/DataStoreCorruptionRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**DATA-03**（损坏 DataStore 造成持久启动失败）
- **审查结论**：**真实断言**
- **具体依据**：L74-80 写入**真实** `application.filesDir/datastore/<name>`；
  L29 写入截断内容 `"tru"`；L33 断言回落到默认 `false`；L34-35 写入 true 后再次读 true；
  L36 用 `Json.decodeFromString(Boolean.serializer(), file.readText())` **直接读磁盘字节**，证明真的落盘而非只改内存；
  L42/L48 同理（未知枚举值回落 + 后续写入成功）；L52-58 有效值不被重置；
  L62-72 `InputStream.read()` 抛 `IOException`，L69-71 `assertFailsWith<IOException>` 且 `assertEquals(failure, actual)`
  证明**不是**被静默替换成默认值。
- **限制**：`runTest(timeout = 10.seconds)` ×4。L62-72 只测 `KotlinxDataStoreSerializer.readFrom`，
  不测 `VoiceDataStoreFactory` 在真实 DataStore 协程链中的 I/O 失败路径。

#### 5. `core/data/impl/src/test/kotlin/voice/core/data/regression/LegacyStateUpgradeRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**DATA-01**（旧表升级永久删除进度与书签）
- **审查结论**：**真实断言**
- **具体依据**：L19-21 使用 Room 官方 `MigrationTestHelper`；L26 `helper.createDatabase(path, 51)` 造真实 v51 库，
  再用 `fixture.seedLegacyState(it)` 写入旧表行；L28-29 `openCurrent()`（L104-107 加**全部生产迁移** `allMigrations()`）
  打开两次，每次 `assertLegacyState`；L33-49 v56 同时保留 legacy 与已迁移数据，并断言 `MODERN_ID` 的
  777L / 1.25F / 章节、以及 `content2` 共 2 行。
- **限制**：`runTest(timeout = 20.seconds)`（L24、L33）——20s 是本组最紧的一档，真实 SQLite 迁移在慢机上会撞线。
  `assertLegacyState`（`RoomMigrationFixtures.kt` L109-131）的期望值来自夹具自己 seed 的常量，
  所以它证明的是"迁移不丢数据"，**不证明**迁移语义与新 schema 的其它约束（如外键/索引）正确。

#### 6. `core/data/impl/src/test/kotlin/voice/core/data/regression/HistoricalMigrationPathRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**DATA-04**（旧迁移链注册缺口及必然失败的 SQL）
- **审查结论**：**真实断言**
- **具体依据**：L18 `assertTrue(allMigrations().any { it.startVersion == 32 && it.endVersion == 34 })`
  ——直接对**生产迁移集合**断言注册缺口已补；L31-45 用 `createPreRoomDatabase(32/34)`
  （`RoomMigrationFixtures.kt` L133-170，自建 v32/v34 真实 schema）后 `openCurrent()` 走**真实生产迁移链**，
  L36 `assertEquals(AppDb.VERSION, writableDatabase.version)`，L37-40 查询 `content2` 行数 0，L42-44 重开再断言版本。
- **限制**：L37-40 只断言"表存在且为空"，**没有**证明 v32/v34 路径下旧进度/书签被正确搬迁
  （DATA-04 的"必然失败的 SQL"语义需要非空数据才能验证，本文件是空表）。因此它**能证明注册缺口已补、链路可打开**，
  **不能证明**该历史路径的数据保全。

#### 7. `core/data/impl/src/test/kotlin/voice/core/data/regression/RoomMigrationFixtures.kt`
- **初始状态**：新增
- **对应发现项**：无（DATA-01 / DATA-04 的夹具）
- **审查结论**：**无法判定**（非测试类，无 oracle 断言）
- **具体依据**：L40-77 `seedLegacyState` 直接向 `bookMetaData`/`bookSettings`/`chapters`/`bookmark` 插旧表行；
  L79-102 `seedModernStateAt56` 写 v56 schema；L133-170 `createPreRoomDatabase` 用
  `SupportSQLiteOpenHelper` 自建 v32/v34 schema，且 L162-164 `onUpgrade` 直接 `error(...)`（保证夹具不会偷偷执行生产升级）；
  L109-131 `assertLegacyState` 是真正的断言体。
- **限制**：L133-170 的旧 schema DDL 是**测试里手写的**，与真实历史版本的 DDL 是否逐列一致**无法从本仓库静态确认**。
  若手写 DDL 与真实 v32/v34 有差异，`HistoricalMigrationPathRegressionTest` 打开的就是"一个像 v32 的库"，
  这会削弱 DATA-04 的证据力（但不会削弱 DATA-01，因为后者用 `MigrationTestHelper.createDatabase(51/56)`，
  schema 来自 Room 的导出 schema 而非手写）。

#### 8. `core/data/impl/src/test/kotlin/voice/core/data/regression/ExistingRowUpdateRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**BSH-02** 相邻（章节时长 CAS 与提交后缓存刷新；矩阵把它归到 BSH-02 的回归集合）
- **审查结论**：**真实断言**
- **具体依据**：L23-38 真实 Room：`update` 发布 Flow 且 `persist=false` **不写 Room**（L36 读 DAO 断言 0L）；
  L41-52 CAS 语义：第一次 60_000→80_000 返回 true，第二次 60_000→137_200 返回 false，
  L49 `assertEquals(before.copy(duration = 80_000L), stored)` 逐字段比对；
  L73-85 用 `CommittedUpdateGate` 拦 `updateExisting`（L114-123），**在 SQL 已提交后**取消协程，
  L82-83 断言 Room 与缓存都是 45_000；L88-112 对 `ChapterDao.updateDurationIfPresent` 同样做提交后取消，L109-110 断言 95_000。
- **限制**：L93-101 用匿名 `ChapterDao` 委托注入闸门（`voice.core.data.repo.internals.dao.ChapterDao by actual`），
  这是白盒但闸门只包一层，仍走真实 SQL。无显式 `runTest` timeout（L23/L41/L55/L73/L88），走默认 60s。

#### 9. `core/data/impl/src/test/kotlin/voice/core/data/regression/BookmarkIdentityRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**DATA-05**、**DATA-07**
- **审查结论**：**真实断言**
- **具体依据**：L28-32 真实写入两个同 `name`、不同 host 的书；L36 `bookmarkContributor.restore(payload, selection, mapOf(old to selected), emptyMap())`
  传**成功映射**；L38 `assertEquals(1, result.restored)`；L40-43 断言真实 `bookmarkRepo.all()` 的 bookId/chapterId/time；
  L44-45 再 restore 一次断言幂等且不重复。L68-81（DATA-07）两本书共享同一 chapter，
  L77-79 断言 A 可见、B 为空、且 `all().single().bookId == parent`——直接命中"只按章节过滤会串用"的根因。
- **限制**：`runTest(timeout = 10.seconds)` ×4。L102 用 `JsonPrimitive(child)` 断言 save 载荷，
  只覆盖一条记录，未覆盖多书混合选择。

#### 10. `core/data/impl/src/test/kotlin/voice/core/data/regression/RemoteMigrationUpgradeRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**BSH-02**（远端地址迁移的持久化协议）
- **审查结论**：**真实断言**
- **具体依据**：L119 `helper.createDatabase(fixture.databasePath, 61)` 造真实 v61 库，
  L121-123 断言 `remote_url_migration_intents` 表**尚不存在**（前置条件真实）；
  L136 `assertEquals(62, sql.version, "opening Room must execute the production 61-to-62 migration")`；
  L137 `assertEquals(before, readBookRows(sql))` 用 `SELECT *` 逐列比对三张表（L154-167）；
  L138-140 再经 DAO 比对；L97-100 `assertFailsWith<SQLiteConstraintException>` 并断言消息含 `remote_url_migration_intents.<column>`
  ——证明主键/唯一索引是**真实 SQLite 约束**而非应用层校验。
- **限制**：`runTest(timeout = 20.seconds)`（L41/L61/L68）。L100 断言依赖 SQLite 错误文本（`"...$INTENT_TABLE.$column"`），
  换 SQLite 版本或 ROM 可能变红（这是"过紧"而非"过松"）。L109-114 的重开断言只覆盖 `ownerId`/`opId` 两个 owner。

#### 11. `core/data/impl/src/test/kotlin/voice/core/data/regression/BookRepositorySubscriptionWindowRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**DATA-06** 相邻（订阅窗口丢最后一条章节更新；矩阵归入 DATA-06 家族）
- **审查结论**：**真实断言**
- **具体依据**：L164-199 `InitialAssemblyGate` 委托真实 `ChapterRepo`，在**读第二个章节时挂起**（L192-196），
  精确制造"初始组装窗口内发生章节写入"的交错；L143-144 断言"已停在第二章读取"；
  L147 写入 2_000 并 L148 用**真实 DAO** 确认；L150 放行；L153-154 用 `repository.get` 断言最新值；
  L156 `assertEquals(2_000L, observed.lastOrNull())` 是核心 oracle（收集器不能丢最后一条）。
  L96-118 反向对照：取消收集器必须释放订阅（L104/L108/L111/L112/L116）。
- **限制**：`runTest(timeout = 10.seconds)` ×8。L152 `assertTrue(gate.subscriptions > 0)` 本身是弱断言，
  但被 L156 的真实值断言兜住。L155 的 `println` 只是诊断，不参与判定。L143 依赖 `secondReadEntered` 精确命中，
  若生产实现改变读取顺序（例如并行读章节），本测试会变红而非变绿——属"过紧"风险。

#### 12. `core/data/impl/src/test/kotlin/voice/core/data/folders/AudiobookFolderSnapshotTest.kt`
- **初始状态**：新增
- **对应发现项**：**SCN-04**（部分 SAF 授权丢失仍停用已注册书）、**SCN-03** 相邻
- **审查结论**：**真实断言**
- **具体依据**：L175-192 构造**真实** `AudiobookFoldersImpl`（真实 `DelegatingCachedDocumentFileFactory`，
  `MemoryDataStore` 只替换持久层，`PersistedUriPermissions` 是 OS 边界的替身）；
  L36-42 断言注册集合完整、可解析集合只剩 B、`unresolvedUris == {A}`、`isComplete == false`，且
  L40 `assertEquals(1, fixture.permissionReads)` 证明所有 folder 类型共用**同一次**授权读取；
  L60-87 断言祖先授权只在同一 provider 内生效（跨 provider 不越权）；L108-129 工厂抛异常不抹除注册；
  L158-164 `assertFailsWith<CancellationException>` 证明取消不被吞成"不完整快照"。
- **限制**：无 `runTest` timeout（走默认 60s）。L34-42 的 `snapshot().first()` 依赖 Flow 立即发首值；
  L41 `assertEquals(snapshot.folders, fixture.folders.all().first())` 读的是同一对象的第二次快照，属于一致性对照而非独立验证。

#### 13. `core/data/impl/src/test/kotlin/voice/core/data/folders/LegacyFolderMigrationReadFailureTest.kt`
- **初始状态**：新增
- **对应发现项**：**SCN-03** 相邻（SAF 失败不得被当成成功空目录）
- **审查结论**：**真实断言**
- **具体依据**：L86-136 `MigrationProvider : ContentProvider()` 是**真实** ContentProvider，
  经 `ShadowContentResolver.registerProviderInternal`（L43）注册，走真实 `ContentResolver` 查询路径；
  L68 `assertTrue(provider.failedQueries > 0, "the real adapter must reach the failing provider query")`
  ——先证明"真的打到了失败查询"；L69 `assertFalse(done.data.first())`（迁移必须保持 pending）；
  L70-72 注册集合原样保留；L74-83 provider 恢复后重试成功并把 `library/Book` 加入 singleFolders。
- **限制**：`runTest` 默认 timeout。L66/L75 `migrateLegacyFolders()` 是 `suspend` 但在 `runTest` 内直接调用，
  其内部真实 I/O 与虚拟时钟混用，慢机上可能出现"虚拟时间已耗尽、真实 I/O 未完"的竞态（本文件未用墙钟等待，风险较低）。

#### 14. `core/data/impl/src/test/kotlin/voice/core/data/repo/RemoteUrlMigrationCrossOwnerRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**BSH-02**
- **审查结论**：**自证风险**
- **具体依据（风险点）**：L144-164 `move(before, original, oldRoot, newRoot)` 在**测试里重写了一遍生产的前缀改写逻辑**：
  L145 `fun rewritten(value: String): String = newRoot + value.removePrefix(oldRoot)`，
  然后对 content/chapters/bookmarks 三张表分别 map 出"期望的 Room 状态"。
  生产侧对应实现是 `core/data/impl/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationImpl.kt` L298-309
  （`value == old -> new`；`value.startsWith("$old/") -> new + value.removePrefix(old)`）。
  测试的 `rewritten()` **丢掉了 `value == old` 分支和 `startsWith("$old/")` 的斜杠边界判断**，
  但它只在已确认属于 `original.chapters` 的 id 上调用（L150、L155、L159-160），
  所以对当前 fixture 恰好等价。**一旦生产把 `startsWith("$old/")` 写成 `startsWith(old)`（即 BSH-02 的邻居前缀 bug），
  测试的 `rewritten()` 仍会算出同样的错误结果，断言照样通过。**
  L64、L67-68 是使用该自证期望的断言点。
- **限制**：本文件并非全无真实落点——L47/L132-141 从**真实 Room** 读回三张表，L102-103、L109-110 断言真实
  `pending()` 与"被拒绝时不写库"。所以它能证明"跨 owner 冲突被拒绝且库未被改写"，
  **不能独立证明**前缀改写本身的正确性（`nested`/`neighbor` 边界）。后者需要独立 oracle：
  `RemoteUrlMigrationShelfRegressionTest` L89-106 用**字面量期望集合**（`(listOf(NEW, "$NEW/book") + untouched)`）
  覆盖了邻居前缀，是本仓库里该语义唯一非自证的证据。

#### 15. `core/data/impl/src/test/kotlin/voice/core/data/repo/RemoteUrlMigrationDurableRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**BSH-02**
- **审查结论**：**自证风险**
- **具体依据（风险点）**：L410-417 `moved(content, intent)` 与上一条同源：
  L411 `fun rewrite(value: String) = intent.newPrefix + value.removePrefix(intent.oldPrefix)`，
  被 L114、L144、L248、L298、L304、L330 用作期望值。生产实现同在 `RemoteUrlMigrationImpl.kt` L298-309。
  同一个盲区：邻居前缀/精确相等边界由测试自己算，生产写错时测试会一起错。
- **限制**：本文件其它部分是**强真实证据**，不可因自证风险否定：
  L504-519 用 `TemporaryFolder` 下真实 DB 文件并在**关闭后重开**（L513-520 `Environment` 每次新建 DAO/repo）；
  L465-485 `forbidBookWrites` 建 9 个 SQLite `BEFORE INSERT/UPDATE/DELETE` 触发器（L466-473），
  L476-485 在重开后断言 9 个触发器仍在且 `UPDATE content2` 会抛 `SQLiteConstraintException`
  ——这证明"resume 不重写已提交业务行"是**真实 SQL 层**证据，不是调用计数。
  L433-451 `assertPending` 同时比对 `pending()`、typed DAO 与**原始行**（含 `opaqueTargetConfig` 中文换行）。
  **唯一缺的是独立的前缀改写 oracle。**

#### 16. `core/data/impl/src/test/kotlin/voice/core/data/repo/RemoteUrlMigrationShelfRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**BSH-02** 相邻（迁移三段式与回滚）
- **审查结论**：**真实断言**
- **具体依据**：L38-47 真实 Room 冲突（L32 预插同名目标章节）→ `assertFailsWith<SQLiteConstraintException>`，
  L42 断言消息含 `chapters2.id`（真实主键冲突），L43 `assertEquals(before, snapshot(env))` 三表回滚，
  L44 `assertTrue(shelf.calls.isEmpty())` 证明 Room 失败后**不进入** bookshelf 阶段；
  L51-86 shelf 失败后 L62-66 断言"bookshelf 阶段看到的是已刷新的缓存、旧行已不存在"，L80-84 断言重试不依赖旧行且幂等；
  L89-106 是本仓唯一用**字面量期望**覆盖邻居前缀与 http/file scheme 不动的测试（L91 `untouched` 列表），
  L99 断言 owner 收到与 Room **相同**的归一化根；L123-161 重叠前缀必须在两库都未变前拒绝。
- **限制**：无显式 timeout。L158 `assertTrue(failure.message.orEmpty().contains("overlapping prefixes"))`
  依赖异常文本。L97 `migrate(" $OLD/// ", " $NEW/ ")` 依赖 `normalizePrefix` 的 trim/trimEnd 行为。

#### 17. `core/data/impl/src/test/kotlin/voice/core/data/repo/RemoteUrlMigrationTest.kt`
- **初始状态**：**修改**（3528 → 4255 字节）
- **对应发现项**：**BSH-02** 相邻
- **审查结论**：**真实断言**
- **具体依据**：本次修改只加 `ShelfFolderImporter` 替身与一条断言（diff L7、L16-31）：
  L83-96 构造匿名 `ShelfFolderImporter`，L93-95 记录 `migratedPrefixes`，L98 `assertEquals(listOf(oldRoot to newRoot), migratedPrefixes)`
  ——补上了"bookshelf owner 必须收到与 Room 相同的归一化前缀"这一环。
  真实落点：L107-115 用**原始 SQL** `SELECT bookId, chapterId, time FROM bookmark2` 直接读表，
  L112-114 断言三列值，L100-105 经 `repo.get` 断言 content 的 position/currentChapter/chapters/duration。
- **限制**：只有 1 个 `@Test`、1 个场景，不覆盖归一化、重叠拒绝、回滚（那些在 ShelfRegressionTest）。
  L98 是唯一新增断言，属"调用参数"级而非"效果"级（效果已由 L100-115 独立覆盖）。

---

### 3.2 core/documentfile（1 个新增）

#### 18. `core/documentfile/src/test/kotlin/voice/core/documentfile/SafFailureRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**SCN-03**（SAF 查询失败被转成成功空目录）
- **审查结论**：**假绿风险**
- **具体依据（风险点）**：
  - L36-39：`assertTrue(result.isFailure || file.error != null, ...)` —— **析取断言**。
  - L50：`assertTrue(result.isFailure || file.error != null, "SCN-03: permission failure must remain observable")` —— 同上。
  - L58：`assertTrue(initial.isFailure || !initial.getOrThrow())` —— 再次析取。
  这三处的意图是"失败可从异常**或** `error` 字段观察到"，但析取式 oracle 无法区分
  "契约按预期工作"与"契约只满足了较弱的一侧"。尤其 L58 的 `!initial.getOrThrow()` 分支：
  若实现把失败静默成 `isDirectory() == false`（正是 SCN-03 的原始症状），该断言**通过**。
- **限制**：本文件后半段是**强真实证据**，不能整体否定：
  L70-74 `assertIs<IOException>` + `assertEquals("No cursor returned for $documentUri", failure.message)` + `assertSame(failure, file.error)`；
  L88-92 对空游标 `assertIs<FileNotFoundException>` + 精确消息 + `assertSame`；
  L76-80 / L94-98 断言同一 adapter 可重试且 `error` 清空、查询次数 2。
  另外 L31 用 `RealCachedDocumentFileFactory`（真实 adapter），L101-107 注册**真实** `ContentProvider`
  （`ShadowContentResolver.registerProviderInternal`），L35/L49/L62/L75/L93/L98 用 `provider.*Queries` 计数
  **真实** provider 调用。所以：**`nullMetadataCursor`/`emptyMetadataCursor` 两个用例是真实断言；
  `failChildren`/`failMetadata`/`recoveredMetadata` 三个用例是放宽断言。**

---

### 3.3 core/extension-engine（2 个新增）

#### 19. `core/extension-engine/src/test/kotlin/voice/core/extension/engine/JdrDirectoryBudgetRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**EXT-01**（ZIP 目录项绕过解压预算）
- **审查结论**：**真实断言**
- **具体依据**：L24-25 先证明普通文件超预算被拒（`assertFailsWith<JdrFormatException>`）；
  L27-31 再构造**目录项** `"padding/"` 携带 33 MiB，L28 用 `payloadSizes()` 独立证明该目录项真的带了 33 MiB 数据
  （`assertEquals(payloadBytes.toLong(), payloadSizes(directory).getValue("padding/"))`），
  L29-31 断言 `JdrArchive.parse` 抛 `JdrFormatException`——**先证明攻击载荷成立，再断言被拒**，是标准的非自证结构。
  L36-45 累计预算同理（L41-42 先断言 9 个目录项共 36 MiB）。L74-78 在构造后 `assertTrue(bytes.size < JdrArchive.MAX_TOTAL_BYTES)`
  证明"压缩后体积在预算内、只有解压后才超"，即绕过条件真实存在。
- **限制**：`payloadSizes()`（L81-100）用 `java.util.zip.ZipInputStream` 独立解析，**不是**生产 `JdrArchive` 的重写，
  所以不构成自证。L94 断言 `entry.isDirectory`。内存峰值约 36 MiB + 压缩缓冲，慢机/低内存容器可能 OOM（非逻辑缺陷）。
  L76-77 的 sha256 `println` 只作证据留痕。

#### 20. `core/extension-engine/src/test/kotlin/voice/core/extension/engine/SandboxHttpWireRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**EXT-03**、**EXT-04**
- **审查结论**：**自证风险**（EXT-04 部分）
- **具体依据（风险点）**：L148-165 `cookieRoundTrip` 里，测试**自己实现了"扩展如何消费 Set-Cookie"的模型**：
  L149 读 `auth["headers"].jsonObject["set-cookie"]`，L150-151
  `rawCookie.split(Regex("; *")).firstOrNull { it.startsWith("session=") }` 取出 session，
  L154 再把它塞回 `Cookie` 头去打 `/protected`，L163 断言 `Cookie == "session=ext04-token"`。
  也就是说 **EXT-04 的"可消费"判定标准由测试自己定义**（"按分号切、取第一个 session="），
  生产侧只需要把多个 `Set-Cookie` 用逗号合并成**一个标量**即可让该测试通过。
  生产实现是 `core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt`；
  真实扩展脚本（`tingyoufm` 样例）的消费方式**没有**被执行（无 JS 运行时参与）。
  因此：若生产把 Cookie 合并方式改成"逗号合并但顺序变化"或"分号拼接"，只要仍能被这个测试自带的解析器切出
  `session=ext04-token`，测试依旧绿——这是"oracle 与被测契约同源"的典型自证。
- **限制**：EXT-03 部分是**真实断言**，不属自证：
  L112-133 `rawBodyRoundTrip` 用 `MockWebServer` + `Dispatcher` 在**接收端**判断
  `Content-Type` 与 body（L116-118 不匹配就返回 415），L131 断言 status 200，L132 `assertEquals(contentType, received.headers["Content-Type"])`，
  L130 断言线上 body 字节；L51-64 断言 json/form/未声明三种默认媒体类型。L128 `takeRequest(2, SECONDS)` 有 2s 硬超时。
  EXT-04 若要变真：需要把真实样例扩展 JS 跑起来，或在断言里固定"桥接后的 `set-cookie` 标量必须是哪一个规范形式"
  （例如断言它等于 `"prefs=1; Path=/, session=ext04-token; HttpOnly; Path=/"` 这类**字面量**，而非靠测试自解析）。

---

### 3.4 core/extension（4 个新增）

#### 21. `core/extension/src/test/kotlin/voice/core/extension/ExtensionCorruptRegistryRecoveryRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**EXT-02**（更新切换与注册表提交之间缺恢复协议）
- **审查结论**：**假绿风险**
- **具体依据（风险点）**：
  - L59-72 的"控制组"`corruptRegistryWithoutRecoveryKeepsRawRegistryLiveAndPendingControl`：
    L63 用**不带恢复迁移**的 store，L65 `observeRead(store)`，L69-70
    `// Legacy fallback may return empty; rejecting corrupt input is also safe` + `if (read.isSuccess) assertTrue(read.getOrThrow().isEmpty())`。
    ——**读取成功与读取失败都算通过**。这个用例无法区分"旧实现回落到空"与"新实现拒绝"，也就不能作为
    "恢复协议修复了某个具体回归"的对照；它只能在"文件被改写"时变红。
  - L87-92 `observeRead` 把 `IOException` / `SerializationException` 收进 `Result`，异常不再上抛，
    因此**任何**这类失败都退化为"read 失败"，由 L70 的条件分支放过。
  - L94-105 `assertPreserved` 的 `pendingUnchanged = before.pending != null && before.pending == after.pending`
    ——**要求 pending 文件必须存在且不变**。这是"实现什么都不做"才最容易满足的形状；
    若生产恢复协议**正确地**清理了已完成的 pending journal，本断言会变红（过紧），
    而若生产**错误地**什么都不做，本断言变绿（过松）。它测的是"没破坏证据"，不是"恢复正确"。
- **限制**：本文件不是全无价值——L118-155 `Fixture` 构造的是**真实磁盘布局**（`extensions/<id>`、
  `.<id>.staging`、`.<id>.backup`、`.<id>.pending`、`datastore/extensionPackages`），
  L129 调**真实** `ExtensionInstallRecovery(extensionRoot, json).prepare(...)`，L135-138 断言
  `json.decodeFromString` 对 corrupt bytes 抛 `SerializationException` 且字节不变，L143-149 校验 pending 事务内容。
  L43-56 的 `validRegistrySameFirstInstallLayout...` 是真实断言（L51 断言读回 candidate、L52 字节不变、
  L55 `assertFalse(fixture.pending.exists())` 证明真实清理）。**结论：L43-56 真实，L59-105 假绿。**
  需公平记录：`Fixture` 的 init（L118-155）前置其实很扎实——L121 断言这是首装而非更新布局、
  L130 断言 staging 已完成 live 改名、L135-138 断言 corrupt 字节确实无法被**生产 serializer** 解析且字节未变、
  L143-149 校验 pending 事务内容与真实脚本字节。所以"夹具造的是真的损坏布局"这点可信；
  问题**只**在于测试方法体的断言允许两种结果（见上）。

#### 22. `core/extension/src/test/kotlin/voice/core/extension/ExtensionInstallCommitRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**EXT-02**
- **审查结论**：**真实断言**
- **具体依据**：L80-96 `FailingRegistry : DataStore<List<InstalledExtensionPackage>>` 只在**存储边界**注入失败
  （L89-92 `if (failNextCommit) throw IOException(...)`），其余全走**真实** `ExtensionManager`（L42）；
  L43-45 先成功装 1.0.0 并读回磁盘脚本 `old.js` 内容；L47-51 让注册表提交失败；
  L55 `assertEquals("1.0.0", registered.manifest.version)`；L56-57
  `assertTrue(script.isFile)` + `assertEquals(before, script.readText())`
  ——断言"注册表回滚后，被注册的那份脚本仍在且字节不变"，这是**真实文件系统效果**，不是调用计数。
  L61-78 反向对照：成功升级后 manifest 与脚本路径一致且 `new.js` 内容含 `EXT02_V2`。
- **限制**：`runTest` 默认 timeout。`FailingRegistry` 是内存 `DataStore`（L81 `MutableStateFlow`），
  所以"注册表真实落盘失败"没有被覆盖（真实 `DataStore` 的 I/O 失败路径需要另行验证）。

#### 23. `core/extension/src/test/kotlin/voice/core/extension/ExtensionRegistryReadSafetyTest.kt`
- **初始状态**：新增
- **对应发现项**：**EXT-02**
- **审查结论**：**真实断言**
- **具体依据**：L105-127 是核心用例：L108 写入截断 JSON `[{"manifest":`，L113-118 `assertFailsWith<CorruptionException>`
  且 L120-121 断言根因是 `SerializationException`，L122 `assertFalse(transformEntered.get())`
  ——**证明 update transform 根本没被执行**（不是"执行了但抛错"），这是强证据；
  L123 字节不变；L124 `assertEquals(before, fixture.snapshot())` 对**整个目录树**逐文件字节快照比对；
  L125-126 断言 live 脚本与 pending journal 都还在。
  真实落点：L144 `ExtensionStoreFactory(application)`、L145 真实 `ExtensionManager`，L150/L177/L186 读写真实文件。
  L39-90 四个 install/rollback 用例（含 `assertRolledBack` L167-172 与 `assertInstalled` L174-183）都是真实文件系统断言。
- **限制**：L100 `assertEquals("legacy-default", store.data.first())` + L101 字节不变，
  属"通用 store 回落默认值"的既有契约，不是 EXT-02 的修复点。

#### 24. `core/extension/src/test/kotlin/voice/core/extension/ExtensionStartupRecoveryTest.kt`
- **初始状态**：新增
- **对应发现项**：**EXT-02**
- **审查结论**：**真实断言**
- **具体依据**：L297-304 `interrupt(...)` 精确构造"staging→live 改名中途"的真实磁盘状态
  （`Switch.PREPARED/BACKED_UP/SWITCHED` 三档 + 可选 journal）；
  L322-325 `assertPackage(version)` 逐文件比对 `manifest.json` 与脚本内容；L327-332 `assertNoTransaction` 断言四个事务文件全消失。
  17 个用例覆盖：首订阅恢复、改名中断、partial publication、已提交代的新文件保留、同 manifest 不同字节、
  两类 resume、不匹配 backup 失败但保留全部文件（L159-171）、corrupt journal 不丢唯一备份（L173-183）、
  legacy 无 journal 中断（L185-195）、歧义 legacy 保留两份（L197-206）、首装无注册提交（L208-221）、
  改 source 设置前先恢复（L223-233）、未来时间戳的代号递增（L235-248）、
  **清理失败不得回滚已提交文件**（L250-272）。
- **限制**：L256-267 用 `mockkStatic("kotlin.io.FilesKt__UtilsKt")` 全局静态 mock 让
  `fixture.backup.deleteRecursively()` 返回 false，L260 断言异常消息含中文字面量 `"无法清理扩展安装文件"`
  ——**依赖生产的中文异常文案**，改文案会变红；静态 mock 有跨用例泄漏风险（L266 已 `unmockkStatic`，但若断言提前抛错仍靠 finally 兜住）。
  L236-248 用 `Long.MAX_VALUE - 2` 模拟未来时间戳，L245 断言 `Long.MAX_VALUE - 1`，属边界值强断言。
  L238/L241 的 `MemoryRegistry`（L338-345）替换了真实 DataStore，故"真实落盘注册表 + 中断"未被覆盖。

---

### 3.5 core/baidu（2 个：1 新增 + 1 修改）

#### 25. `core/baidu/src/test/kotlin/voice/core/baidu/BaiduDriveIdentityRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**CLOUD-01**（缓存路径复用后稳定目录 ID 指向另一目录）
- **审查结论**：**真实断言**
- **具体依据**：L30-56 `Dispatcher` 按 `dir`/`fsids` 返回不同目录，L42/L46 用 `relocated` 开关让 filemetas
  返回**改名后**的路径；L72-79 先 list 一次（填充缓存）再 `relocated.set(true)` 后 list，
  L78 `assertEquals(listOf("111"), listing.entries.map { it.id })`——断言拿到的是 `renamed` 目录的子项而非旧路径下的替换项；
  L82-90 下载回退路径：L88 `assertEquals(listOf("/Books/renamed.mp3"), downloadedPaths.toList())`（**真实** pcs 下载请求记录，
  见 L50-52 的 `/rest/2.0/pcs/file` 处理器）+ L89 `assertFalse(stream.url.contains("old.mp3"))`；
  L93-99 缺失身份时 `assertFailsWith<CloudDriveRequestException>` 且 L98 `assertEquals(emptyList(), downloadedPaths.toList())`
  ——证明失败时**没有**用缓存路径授权下载。
- **限制**：`runBlocking` 而非 `runTest`，无虚拟时钟；依赖 `MockWebServer` 真实 HTTP，稳定。
  L59-61 注入 `trustedUrlCheck` 允许本地 host，属必要放宽（否则被测 provider 会拒绝 127.0.0.1）。

#### 26. `core/baidu/src/test/kotlin/voice/core/baidu/BaiduDriveProviderTest.kt`
- **初始状态**：**修改**（14666 → 15077 字节）
- **对应发现项**：**CLOUD-01**
- **审查结论**：**真实断言**
- **具体依据**：修改要点（diff L8、L17-27、L33-50、L53-59、L70、L77）：
  L93 测试名从 `...AndCachesFolderPath` 改为 `...AndRevalidatesFolderPath`（语义反转）；
  L113-120 新增断言：列子目录前**必须**先打 `/api/filemetas` 且 `fsids=[101]`、`dlink=0`，然后才是 `/api/list?dir=/书库/子目录`
  ——直接锁定"每次列目录都重新校验当前路径"；
  L126-141 `listResolvesCurrentFolderPathForEveryListing` 连续两次 list 都要求先 filemetas（旧实现第二次走缓存）；
  L143-150 新增 `metadataForAnotherIdentityCannotAuthorizeListingOrDownload`：L147-148 断言 list 与 resolve 都抛
  非 retryable 的 `CloudDriveRequestException`，L149 `assertEquals(3, server.requestCount)`；
  L227-235 断言 pcs 回退下载的 `path` 参数是**改名后**的 `/书库/renamed.mp3`（旧实现用缓存旧路径）。
- **限制**：L149 `assertEquals(3, server.requestCount)` 是**请求计数**级断言（本文件多处如此），
  但同用例的 L147-148 断言的是异常类型与 `retryable` 标志（效果级），可接受。
  L302 `assertEquals(untrusted.size + 2, server.requestCount)` 同理。全部基于 `MockWebServer` 真实 HTTP + `runBlocking`。

---

### 3.6 core/cloudDrive（1 个新增）

#### 27. `core/cloudDrive/src/test/kotlin/voice/core/cloudDrive/CloudDriveRefreshRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**CLOUD-05**（无子目录的映射绕过一分钟索引刷新节流）
- **审查结论**：**真实断言**（但 oracle 是调用计数级）
- **具体依据**：L57-71 `CountingProvider : CloudDriveProvider` 只在 provider 边界打桩（L65-69 计 `listCalls`），
  L19 用**真实** `CloudDriveLibrary(setOf(provider), store, PlainSecrets)`；
  L44-55 `assertSuccessfulRefreshIsThrottled`：连续两次 `refreshMappedFolders()` 后
  L52 `assertEquals(1, provider.listCalls.get(), "A successful listing without subdirectories must still arm the refresh TTL")`，
  L53-54 `force = true` 后断言 2——精确命中"空目录/纯音频目录也必须 arm TTL"这个修复点；
  L33-42 反向对照：失败刷新不节流下一次（`assertEquals(2, provider.listCalls.get())`）。
- **限制**：**只断言 provider 被调用的次数，不断言"节流时间窗口"本身**（无时钟注入，也没有断言 TTL 的具体值）。
  若生产把 TTL 改成 0 秒但保留"成功即记账"的标志位，本测试仍绿。`MemoryStore`（L73-80）替换了真实 DataStore。
  两个 `successful...` 用例分别覆盖"空目录"和"仅音频文件"，覆盖了 CLOUD-05 的两种触发形态。

---

### 3.7 core/online（12 个：10 新增 + 2 修改）

#### 28. `core/online/src/test/kotlin/voice/core/online/OnlineRegressionFixture.kt`
- **初始状态**：新增
- **对应发现项**：无（OL-04…OL-12 各测试的夹具）
- **审查结论**：**无法判定**（非测试类，无 oracle 断言）
- **具体依据**：L59-121 装配**真实** `OnlineSourceService` / `OnlinePlaybackCatalog` / `OnlineBookCacheManager` /
  `OnlineAutoPrefetcher` / `OnlineShelfBackupContributor`（`OnlineRegressionStore` L25-34 只替换 DataStore）；
  L111-114 `putAudio` 写真实音频文件；L116-121 `close()` 真实取消 Job 并释放 OkHttp。
- **限制**：**两处白盒反射**需重点标注：
  - L124-131 `awaitOnlineRegression` 是**墙钟**等待（`withTimeout(5_000L)` + `delay(5)`，且在 `Dispatchers.IO` 上），
    是测试的真实时间依赖来源之一；
  - L134-144 `awaitOnlinePositionCommit` 通过反射读 `stateLock` 与 `persistedPositions`（L135-136）
    来等"位置已持久化"。注释 L133 声明"仅作编排屏障，业务断言走公开 shelf/content/backup"，
    但一旦生产把 `persistedPositions` 改名/改类型，**所有使用它的测试会编译失败或运行期抛异常**（过紧），
    而它等待的"已提交"若被实现错误地提前标记，屏障会过早放行、让后续业务断言在错误时机读取（可能变绿）。

#### 29. `core/online/src/test/kotlin/voice/core/online/OnlineCacheLifecycleRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**OL-06**、**OL-07**、**OL-08**、**OL-09**
- **审查结论**：**真实断言**
- **具体依据**：
  - OL-06（L25-42）：L30 `assertFalse(fixture.enabled.value)`（服务器开关关闭），L31 `assertTrue(fixture.service.isConfigured())`（扩展源可用），
    L34 调**真实** `ResumeOnlineCachingOnAppStart.onAppStart`，L37-40 断言 `manager.states` 里出现了该书的状态
    ——直接命中"仅扩展源时重启不恢复缓存任务"。
  - OL-07（L45-55）：L48 用真实 `fileCache.fileFor` 写音频文件，L50 真实 `service.removeFromShelf`，
    L53 `assertFalse(audio.exists())`——**真实文件系统效果**。
  - OL-08（L58-76）：L62-64 造"自动预读索引 + 真实文件"，L66 真实 `manager.cacheUpcoming`，L70 断言 `COMPLETED`，
    L73 `assertTrue(file.isFile)`（手动缓存后清自动缓存不得删文件）+ L74 `assertNull(autoIndex.entryFor(ref))`（索引要清）。
  - OL-09（L79-145）：真实 `MockWebServer` + 真实 `prefetcher.prefetchNext`；L94 `assertEquals(0L, scheduler.currentTime)`
    证明虚拟时钟尚未推进，L96 `assertEquals(1, backend.audioCalls.get())`、L97 `assertEquals(1, server.requestCount)`；
    L99 `fixture.metered = true` 后 L100 `scheduler.advanceTimeBy(120_000)`；
    L104-108 断言 `stored == 1`、`skip == METERED`、`audioCalls` 仍为 1、`requestCount` 仍为 1、c3 未缓存
    ——四项独立证据同时排除"偷偷下载了第二章"。
- **限制**：**本文件是 core/ 里时间耦合最紧的测试之一**：
  L89-93 与 L124-126 用 `awaitOnlineRegression`（墙钟 5s）等真实 IO 完成，再断言 `scheduler.currentTime == 0L`
  （L94、L127）。这个"真实 IO 先完成、虚拟时钟还没走"的断言依赖测试调度器的实现细节；
  在慢机/高负载下，若 runTest 的 worker 在真实 IO 等待期间推进了虚拟延迟，L94/L127 会**变红**（过紧，非假绿）。
  L102/L136 `withTimeout(5_000)` 又叠加一层真实时间。

#### 30. `core/online/src/test/kotlin/voice/core/online/OnlineCachePathRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**OL-02**（点段 ID 使删除越出单书目录）
- **审查结论**：**真实断言**
- **具体依据**：全部用**真实文件系统**（`createTempDirectory` + `OnlineChapterFileCache`）：
  L15-17 写同源兄弟书的哨兵文件；L19 `cache.clearBook("source", "..")`；L21-22
  `assertTrue(sibling.isFile)` + `assertEquals("sibling sentinel", sibling.readText())`
  ——**字节级证明**没有误删旁书；
  L26-36 `("..", ".", "chapter")` 映射后 L31-35 断言 `canonicalFile` 仍在 cache root 内，
  L35 `assertEquals(root.canonicalFile, file.parentFile?.parentFile?.parentFile?.canonicalFile)` 断言层级深度；
  L39-54 反向对照：合法 id 路径不变（L48 `assertEquals(File(root, "source/book/chapter.audio"), own)`）且 `clearBook` 只删自己；
  L57-67 空段不得把 book id 当成已存在的 source 目录。
- **限制**：L64 `cache.clearBook("", "source")` 的返回被丢弃（`val _ =`），断言只看兄弟文件存活。

#### 31. `core/online/src/test/kotlin/voice/core/online/OnlineCachePublicationRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**OL-08** 相邻（手动/自动缓存提升与淘汰竞态）
- **审查结论**：**真实断言**
- **具体依据**：真实 `OnlineChapterFileCache` + 真实临时目录：
  L13-20 用 `clearEpoch` 快照 + 晚到的临时文件，L18 `assertFalse(cache.completeDownload(ref) { epoch == ... })`，
  L19-20 断言未缓存且临时文件已清；
  L24-35 先 `retainManually` 再 `recordAuto`，`clearAuto` 后 L34 `assertTrue(cache.isCached(ref))` + L35 `assertNull(autoIndex.entryFor(ref))`；
  L39-51 先记录自动索引并选中淘汰项，再 `retainManually`，`dropAuto` 后 L50-51 断言文件仍在、索引已清。
- **限制**：三条用例都直接调用 `internal` API（`clearEpoch`/`completeDownload`/`retainManually`/`recordAuto`/`dropAuto`），
  属白盒；它们证明"这些原语的组合正确"，**不证明**上层 `OnlineBookCacheManager` 在真实调度下按此顺序调用。

#### 32. `core/online/src/test/kotlin/voice/core/online/OnlineCatalogRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**OL-04**、**OL-05**、**OL-12**
- **审查结论**：**真实断言**
- **具体依据**：
  - OL-04（L21-42 / L45-67）：`chapterHandler` 挂起（L26-30）制造"目录刷新在途"，期间 `catalog.updatePosition(..., "c3", 9_000)`，
    L34 `awaitOnlinePositionCommit(...)` 等真实持久化，再放行刷新；L39 `assertEquals("c3", stored.currentChapterId)`、
    L40 `assertEquals(9_000L, stored.positionMs)`——断言刷新没有把旧进度写回（读的是**真实 shelf store** `fixture.books.value`）；
    L45-67 变体：刷新结果**移除**了 c2，断言 c3 的 9_000 不被清（L64）+ content 的 currentChapter 也是 c3（L63）。
  - OL-05（L70-88）：先 `updatePosition` 到 c3/90_000 并等持久化，再 `contributor.restore(payload)`（真实恢复），
    L82-83 断言 shelf 已被恢复为 c1/10_000，L85-86 断言 `catalog.content` 也读到 c1/10_000
    ——直接命中"会话旧位置覆盖已恢复位置"。
  - OL-12（L91-104）：先提交 10_000，再 `updatePosition` 到 12_000（节流窗口内），
    L98 `assertEquals(12_000L, catalog.livePosition(...))`，L100 `contributor.save(...).payload`，
    L102-103 从**JSON 载荷**里解析 `positionInChapter` 并断言 12_000
    ——断言的是备份产物内容，不是内存值。
- **限制**：`runBlocking`（无虚拟时钟），依赖 `awaitOnlinePositionCommit` 的反射屏障（见 #28）。
  OL-12 只断言"备份载荷里是 12_000"，未断言磁盘 shelf 也已 12_000（节流设计如此，属预期）。

#### 33. `core/online/src/test/kotlin/voice/core/online/OnlineHlsContextRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**OL-10**
- **审查结论**：**真实断言**
- **具体依据**：L59-62 向**真实** `OnlineHlsStreams` 注册两个 chapter 的 session；
  L22-23 断言按 chapter 上下文取到各自的 headers（跨域 segment/key）；L27-33 同一 CDN 上两章反复取 3 轮互不串用；
  L37-43 刷新一章只影响自己（`updated` vs `headersB`）；L46-51 未知 chapter / `file://` / 非 URL 一律空；
  L54-57 旧单参 API 对歧义请求返回空（安全回落）。
- **限制**：`@AfterTest` L14-17 `OnlineHlsStreams.clear()` 清全局注册表——若与其它测试并行执行会互相干扰。
  本文件只验证注册表查找逻辑，**不验证** Media3 是否真的把这些 headers 发到线上（后者由
  `OnlineHlsFactoryContextRegressionTest` 覆盖到 factory 层，仍不到真实 HTTP）。

#### 34. `core/online/src/test/kotlin/voice/core/online/OnlineHlsSessionRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**OL-10**
- **审查结论**：**真实断言**
- **具体依据**：L19-21 注册第一章并断言可取到；L21 注册第二章后 L23-27 断言第二章**仍**拿到自己的 headers
  （这正是"历史会话累积后当前章节丢失必需头"的回归点）；L28 断言第一章不受影响；
  L29-33 断言无 chapter 上下文的歧义请求返回 `emptyMap()`（不得借用任一 session 的凭据）。
- **限制**：单测试类、单用例，只覆盖 2 个 session；`@AfterTest` L9-11 清全局注册表（同上并行干扰风险）。
  与 #33 高度重叠（同一 API 的两种断言角度）。

#### 35. `core/online/src/test/kotlin/voice/core/online/OnlineNetworkBoundaryRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**OL-01**、**OL-03**
- **审查结论**：**真实断言**
- **具体依据**：全部走**真实** `OnlineStreamingDataSource` / `OnlineChapterDownloader` + `MockWebServer`：
  - OL-01（L25-93）：L32 `assertNull(...headers["Authorization"])`（空 base 不授权）；L47 改 scheme 后不授权；
    L70-72 同源下载必须带 `Bearer` + `Cookie` + `Referer`（三项**线上头**断言）；L91 显式 `Authorization` 覆盖 `Bearer`。
  - OL-03（L96-145）：L102 `assertEquals(11L, source.open(spec(position = 5)))` 断言 open 返回值（剩余字节数），
    L103 `assertEquals("56789abcdef", readAll(source))` 断言**实际读到的字节**（不是头偏移）；
    L117-118 窗口在 EOF 处被夹紧（2 字节 "ef"）；L132-133 EOF 处为空；L139 `assertFailsWith<EOFException>` + L140 `assertNull(pastEof.uri)`。
- **限制**：L32/L47/L69/L91 `takeRequest(3, TimeUnit.SECONDS)` 是 3s 真实超时。
  `source(server, base, token)`（L147-149）用 lambda 注入 base/token，属正常边界替身，非自证。

#### 36. `core/online/src/test/kotlin/voice/core/online/OnlineNetworkRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**OL-01**、**OL-03**、**OL-11**
- **审查结论**：**真实断言**
- **具体依据**：真实 data source + `MockWebServer`：
  L39 不同端口不授权；L61 userinfo 伪装不授权；L76 同源仍带 `Bearer`；
  L95-98 OL-03：`assertEquals(4, source.read(...))` + `assertEquals("5678", buffer.toString(...))` + `assertEquals("bytes=5-", ...headers["Range"])`
  ——**同时**断言读到的字节、读长度、以及线上 Range 头；
  L110-120 正确 206 不重复跳过偏移（`"5678"`）；
  OL-11（L128-180）：L131 `headersDelay(15, SECONDS)` / L157 `throttleBody(1, 15, SECONDS)` 制造真实阻塞，
  L143-144 `withTimeoutOrNull(1_500) { download.join(); true } ?: false` + `assertTrue(finished)`
  ——断言"取消在 1.5s 内生效"，而超时本身被判为失败（**不是**允许超时当通过）。
- **限制**：**时间强耦合**。L143、L148、L170、L172、L177 全部是真实墙钟（1500/3000ms），
  底层 server 延迟 15s。在慢 CI 上 `finished` 可能因调度延迟为 false → 变红（过紧，非假绿）；
  反之若生产"取消"从未真正生效但 OkHttp 在 1.5s 内因其它原因返回，也可能变绿（弱侧）。
  L131/L157 的真实 15s 延迟不会真的等满（因为取消），但若取消回归则每个用例会耗 15s×2。

#### 37. `core/online/src/test/kotlin/voice/core/online/OnlinePendingStartRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：无直接对应（`requestStartAt`/`pendingStartToken` 契约）
- **审查结论**：**真实断言**
- **具体依据**：真实 `OnlinePlaybackCatalog`：
  L20-28 显式选章后两个旧 tick 不得消耗 token（L26-27 断言 currentChapter=c2、position=0，L28 断言 token 不变）；
  L30-33 完成后位置恢复可写；L38-50 当前章零位选择忽略旧 60s tick（L46、L49 两处断言 0）；
  L54-68 旧 token 的完成/取消不能清掉新选择（L63 `assertFalse(completePendingStart(oldToken))`、L65 断言仍是 newToken）；
  L72-83 取消后普通 tick 恢复生效（L82 断言 12_500）。
- **限制**：`runBlocking`，无显式 timeout；依赖 `fixture.seed()` 写真实 shelf store。

#### 38. `core/online/src/test/kotlin/voice/core/online/OnlineBookCacheManagerTest.kt`
- **初始状态**：**修改**（16666 → 16729 字节）
- **对应发现项**：**OL-08** 相邻（缓存管理器行为，矩阵归入 OL-06…OL-09 家族）
- **审查结论**：**真实断言**
- **具体依据**：本次修改只加一行（diff L7）：L353 `coEvery { service.isSourceAvailable(any()) } returns true`
  ——因为生产在 L365 新增了 `service.isSourceAvailable(bookRef.source)` 门禁，不桩这个会让所有用例静默早退。
  **这行本身是"为适配新生产分支而补的桩"，需要注意：它把新增的 source-availability 门禁永久置为 true，
  因此本文件不覆盖该门禁的任何行为。**
  真实落点：L66 真实临时目录 `OnlineChapterFileCache`，L83/L106/L143/L178/L203/L226/L240/L261/L288/L310/L335
  全部用 `await { fileCache.* }` / `await { state() }` 等**可观察产物**等待，然后断言
  `fileCache.isCached(...)`、`cachedFileCount`、`state().done/failed/stopReason/failures`；
  L300-320 用 `Content-Type: text/html` 的真实错误页断言 `NOT_AUDIO` 且未落盘；L339-341 断言线上 `Referer`/`User-Agent`。
- **限制**：**墙钟**：L397-406 `await` 用 `TimeSource.Monotonic` + 15s 上限 + `Thread.sleep(25)`；
  L409-418 `awaitConfirmation` 同样。注释 L392-396 明确说明"manager 在真实 dispatcher 上跑、runTest 持虚拟时钟"，
  这是本文件必须用真实时间的根因，也意味着**在慢机上 15s 可能不够**（过紧）。
  另外 `catalog`/`service` 是 `mockk`（L51-52），所以"真实下载链路"由 `MockWebServer` 提供，不在 catalog/service 层。

#### 39. `core/online/src/test/kotlin/voice/core/online/OnlinePlaybackCatalogTest.kt`
- **初始状态**：**修改**（29586 → 29620 字节）
- **对应发现项**：**PB-09**（在线未知时长用 30 分钟占位 clip 截断）
- **审查结论**：**真实断言**
- **具体依据**：修改点（diff L9-11、L21）把期望从 `30 * 60_000L` 改成 `0L`，并新增两条更强断言：
  L83 `assertEquals(0L, book.chapters[2].duration)`；L84 `assertEquals(listOf("c1","c2","c3"), ...parse(chapterId))`
  （章节顺序未被打乱）；L85 `assertEquals(Long.MAX_VALUE, book.chapters[2].chapterMarks.single().endMs)`
  ——**直接断言"未知时长 = 无上限"**，这正是 PB-09 的修复语义（不是把 30 分钟换成别的常数）。
  L176 同样把"源 B 的测量不得泄漏到源 A"的期望改为 0L。
  真实落点：L35 `OnlinePlaybackCatalog(service, FakeBooksStore(), chapterStore)` 是**真实** catalog；
  L593-603 `FakeBooksStore` 只替换 DataStore。
- **限制**：`service` 是 `mockk`（L33），所以 catalog 的内部逻辑真实、外部源被替身。
  L571-582 `awaitStoreChapter` 用 5s 墙钟 + `Thread.sleep(10)`（真实 IO 持久化等待）。
  L605-724 `OnlineStreamDurationProbeTest` 是同一文件内的独立类，用真实字节数组测码率估算，
  L639-642 断言 `estimated == audioBytes*8/24` 且 `!= audioBytes*8/16`（同时断言"选对"与"没选错"），属真实断言。
  **另需注意常量复用**：L585-587 `SOURCE = "A"` 与 `THIRD_PARTY_SOURCE = "A"` **取值相同**，
  因此所有以 `THIRD_PARTY_SOURCE` 命名的用例（L184-202、L242-266、L268-292、L294-311）
  实际跑的就是同一个 source，"第三方源"这一区分在**数据上没有成立**。
  它们验证的是"缓存复用 / 失效 / 并发共享飞行 / resolving 状态"这些逻辑（真实有效），
  但**不能**用来支持任何"跨源隔离"结论。跨源隔离由 L169-181 单独覆盖
  （`recordMeasuredDuration("B", ...)` 不影响源 A），该用例有效。

---

### 3.8 core/playback（12 个：11 新增 + 1 修改）

#### 40. `core/playback/src/test/kotlin/voice/core/playback/BookmarkPositionSnapshotRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**PUI-07**
- **审查结论**：**真实断言**
- **具体依据**：L89-95 构造**真实** `CurrentBookResolver`（只有 repository/player/catalog 是替身）；
  L34-37 断言快照的 chapter/position 来自 live 状态（12_000）且 `subject.book(id)` 仍是持久化的 `saved`
  ——**同时断言"新行为生效"与"旧契约没被破坏"**；
  L42/L47/L52/L57 四个反向对照：别的书、已移除章节、无会话、负位置都必须回落到 `saved`（`assertSame` 严格同一实例）；
  L61-82 用 `CompletableDeferred` 卡住 metadata 加载，L79 在挂起期间把 live 位置改成 20_000，L81 断言快照仍是 12_000
  ——证明位置在进入时已快照。
- **限制**：`mockk` 的 `PlayerController`/`BookRepository`（L65-74、L84-87）是替身，但 `CurrentBookResolver` 是被测真实类。
  无显式 timeout。

#### 41. `core/playback/src/test/kotlin/voice/core/playback/PlaybackControllerRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**PB-06**（首次连接失败后永久复用失败的 Deferred）
- **审查结论**：**真实断言**
- **具体依据**：L42-43 `mockkConstructor(MediaController.Builder::class)` + `every { anyConstructed<...>().buildAsync() } returns Futures.immediateFuture(connected)`
  ——在**构造器**层拦截，L88 `verify(exactly = 1) { anyConstructed<MediaController.Builder>().buildAsync() }` 断言真的重建了一次；
  L84 用反射把 `_controller` 字段直接设为"已失败/已取消"的 `Deferred`（L54-56、L61-63），
  然后 L86 `assertSame(connected, subject.awaitConnect(), "the same PlayerController must recover without rebuilding the application")`
  ——断言拿到的是**新的**连接实例（不是缓存的失败对象），L87 再断言第二次复用同一实例；
  L67-73 反向对照：`isConnected == false` 的成功连接仍要恢复，且 `verify(exactly = 1) { disconnected.release() }`。
- **限制**：白盒反射写私有字段 `_controller`（L84）——字段改名会让测试编译失败（过紧）。
  L41 `Dispatchers.setMain(UnconfinedTestDispatcher())` + L49 `resetMain()`。
  `mockkConstructor` 是全局构造器 mock，若与并行测试冲突会有泄漏风险。

#### 42. `core/playback/src/test/kotlin/voice/core/playback/player/PlaybackPausedOnlineRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**PB-07**（未播放时选章先解析保存章，消耗配额并延迟）
- **审查结论**：**真实断言**
- **具体依据**：L140-161 `TestExoPlayerBuilder` 构建**真实 ExoPlayer**，只把 `MediaSourceFactory` 换成
  `FakeMediaSource` + `FakeTimeline`（L141-160），并在 `createPeriod` 里记录 `loadedChapters`（L153-158）
  ——这是"真实加载管线、假媒体"的正确结构；
  L71-99 核心用例：先放本地书并 `awaitReady`，暂停、清空、设在线书、`prepare`、`awaitSettled`，
  L85 `seekTo(36, 0L)`，L87 断言 `currentMediaItem` 的 `realChapterId == chapters[36].id`，
  L88 `assertFalse(playWhenReady)`，L89 `assertFalse(chapters.first().id in loadedChapters)`
  ——**断言保存章 c1 从未进入真实加载管线**（这是 PB-07 的核心）；
  L91-95 再 `play()` 后断言 c37 进入 `loadedChapters` 且 c1 仍不在。
  L52-68 是健康对照（普通 ExoPlayer 复用会继承准备）；L102-123 断言播放请求仍能准备选中章。
- **限制**：**时间脆弱点**：L192-200 `awaitState` 是 5 秒**墙钟**循环 + `Thread.sleep(5)` +
  `shadowOf(Looper.getMainLooper()).idle()`，超时用 `check(...)` 抛异常（过紧，慢机上会红）。
  `runTest` 未显式给 timeout → 走默认 60s，而内部真实 `Thread.sleep` 与虚拟时钟混用。
  另：`MediaItemProvider(mockk(), mockk(), ...)`（L162）用 6 个 relaxed mock 构造真实 provider，
  provider 内部若依赖这些依赖的返回值，可能返回空/默认而让断言"因祸得福"——本文件 L87/L118 断言的是
  `mediaId.toMediaIdOrNull()?.realChapterId`，依赖 provider 产出 mediaId，若 provider 返回空则断言会红，故风险可接受。

#### 43. `core/playback/src/test/kotlin/voice/core/playback/player/PlaybackVoicePlayerRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**PB-04**、**PB-05**、**PB-07**
- **审查结论**：**真实断言**
- **具体依据**：`VoicePlayer` 是**真实**被测类（L151-167），`Player` 是记录型替身（L121-142 维护 `queue`/`index`/`position`）；
  - PB-04（L42-54）：L44 取 `playbackItems(book)[1]`（库公布的"可播放章节项"），L45-46 `setMediaItem`+`prepare`，
    L49-53 断言 `queue.getOrNull(index)?.mediaId == selected.mediaId`——直接命中"库公布可播放但播放器只接受书项"；
  - PB-05（L57-84）：自定义 `DataStore<Int>` 让 `data` 流在 L62-64 **挂起**（`readStarted.complete` 后 `gate.await()`），
    L68-72 触发暂停（旧书的回退读取被挂起），L76-78 切到新书，L79 断言新书位置 120_000，
    L80 放行后 L83 再次断言 120_000（**旧书的延迟回退不得 seek 新书**）；
  - PB-07（L87-97）：L92 `seekTo(36, 0)` 后 L94 断言第 37 章到位，L96 `coVerify(exactly = 0) { resolveStreamUrl(match { it.chapterId == "c1" }, ...) }`
    ——断言"没有为保存章 c1 花掉一次 resolve"（这是**调用次数**级断言，但语义正是 PB-07 的"消耗错误章节的源配额"，可接受）。
- **限制**：`Player` 是手写替身（L121-142），`VoicePlayer` 真实；所以本文件证明的是 VoicePlayer 的编排，
  不证明真实 ExoPlayer 行为（后者由 #42 覆盖）。
  PB-07 用例只断言 `resolveStreamUrl` 未被以 c1 调用，**未**断言"总 resolve 次数"或"延迟"。

#### 44. `core/playback/src/test/kotlin/voice/core/playback/player/SameBookChapterCancellationRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**PB-04** 相邻（同书章节选择与取消竞态）
- **审查结论**：**真实断言**
- **具体依据**：`VoicePlayer` 真实（L231-247），`BookRepository` 替身用 `readCount` 精确编排每次 `get` 的行为
  （L203-225：第 1 次可挂起/抛取消/返回 null，第 2 次是目标读取）；
  L57-87 核心：旧读取被取消后其 cleanup 被扣住（L208-218 `awaitCancellation` + `NonCancellable` 里等 `oldCancellationRelease`），
  新章请求已进入组装（L70 断言 `targetReadStarted.isCompleted`），再放行旧 cleanup，再发一次"书项"请求，
  L81-85 断言最终队列里仍是显式选择的第 3 章、L86 `assertEquals(2, fixture.readCount, "only the old and the explicit replacement chapter may assemble")`
  ——断言"陈旧取消不得清掉新章的组装标记"；
  L39-54 反向对照（不取消时重复书项请求不得重启组装，`readCount == 1`）；
  L90-110 用 `UnconfinedTestDispatcher` 覆盖立即调度；L113-135 `stop()`/`clearMediaItems()` 两种变体；
  L138-159 首次读取失败/返回 null 后必须允许重试（`readCount == 2`）。
- **限制**：`readCount` 是**调用计数**级 oracle（L53/L86/L109/L133/L151/L156），
  但配合 L52/L81/L108/L132/L157 的 `queue` 内容断言，效果被真实覆盖。
  `Player` 是手写替身（L189-202），`VoicePlayer` 真实。无显式 timeout。

#### 45. `core/playback/src/test/kotlin/voice/core/playback/playstate/OnlinePositionFlushRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**OL-12**（暂停/退出强制保存没传在线 catalog）
- **审查结论**：**真实断言**
- **具体依据**：`PositionUpdater` 真实（L86-94），`Player`/`BookRepository`/`OnlinePlaybackCatalog` 是 mockk：
  L36-53 核心：`coEvery { catalog.flushPositions(id) }` 挂起（L40-43），L44 启动 `flushPositionNow(force = true)`，
  L46 断言真的进了 catalog flush，L47 断言 flush 仍 pending，L48 `coVerify(exactly = 0) { repository.updatePlaybackPosition(...) }`
  （强制刷盘必须先等 catalog），放行后 L51-52 断言 catalog flush 1 次 + repository 写 1 次且参数为 `(id, chapter, 12_000, true)`
  ——**同时断言顺序与参数**；
  L56-61 反向对照：普通 tick 不得强制 catalog 持久化（`coVerify(exactly = 0)`）；
  L64-68 强制持久化失败必须向调用方可见（`assertFailsWith<IOException>`）。
- **限制**：`catalog` 与 `repository` 都是 mockk（L83-84），断言是 `coVerify` 调用级；
  但 L52 的参数匹配包含 `persist = true` 与精确位置，语义充分。
  L47 `assertFalse(flush.isCompleted)` 依赖 `StandardTestDispatcher` 的调度点。

#### 46. `core/playback/src/test/kotlin/voice/core/playback/prefetch/PlaybackPrefetchRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**PB-08**（WebDAV 预取同步下载不响应取消）
- **审查结论**：**真实断言**
- **具体依据**：L79-157 装配**真实** `PrefetchScheduler`（L108-117）+ **真实** `SimpleCache`（L86）+ `StandaloneDatabaseProvider`；
  `WebDavPlaybackCache`/`WebDavDataSourceFactory`/`BookRepository` 是 mockk（L94-106）；
  L159-206 `BlockingSource : DataSource` 是真实的阻塞上游：L178-195 `read()` 首块返回后进入
  `readGate.await(10, SECONDS)` 真阻塞，L197-201 `close()` 释放 gate 并 `closed.countDown()`；
  L54-63 核心：L57 关闭预取，L59 `assertTrue(fixture.first.closed.await(2, SECONDS))`（**真实上游被关闭**）、
  L60 断言阻塞读退出、L61 `assertEquals(1, fixture.openedSources.get())`（不再开新源）；
  L66-75 切书场景：L71 断言下一本书的读已阻塞、L72 断言旧书上流已关闭、L73 断言打开的是**下一本**的第 2 章；
  L119-123 前置：L121 `assertTrue(first.readBlocked.await(5, SECONDS), "prerequisite: production CacheWriter must have entered the real upstream read")`
  ——先证明真的进入了生产 `CacheWriter` 的阻塞读。
- **限制**：**时间强耦合**：L59/L60/L71/L72（2s）、L121（5s）、L134（`executor.awaitTermination(5s)`）、L188（10s watchdog）。
  `runBlocking` + 真实线程池（L81-84 `Executors.newFixedThreadPool(3)`），无虚拟时钟。
  L188 的 10s watchdog 若触发会抛 `InterruptedIOException`，被上层当作"读失败"，可能掩盖真实问题（弱侧）。
  **另需注意替身边界**：L94-97 `playbackCache` 是 mockk，`cacheOrNull()`/`settings()` 被直接桩成常量。
  因此 L57 `settings.updateData { prefetchMode = Disabled }` 之后**真实被读的是 settings store**（生产 scheduler 读它），
  但 `WebDavPlaybackCache` 自身"关闭时是否真的 release `SimpleCache`、是否停止写盘"这一层**没有被覆盖**；
  该层由 `WebDavPlaybackCacheRegressionTest.kt` L46-95 用真实 `SimpleCache` 覆盖（见 #73）。
  L102-106 `sourceFactory.createUnmarkedDataSource()` 被桩成"第一次返回 first、之后返回 second"，
  真实 `WebDavDataSourceFactory` 的构造未参与本用例。

#### 47. `core/playback/src/test/kotlin/voice/core/playback/session/OnlineHlsFactoryContextRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**PB-02**、**OL-10**
- **审查结论**：**真实断言**
- **具体依据**：L42-46 构造**真实** `OnlineHlsMediaSourceFactory`，`hlsForChapter` 回调记录被捕获的 chapter URI；
  L47-48 对两个**共享 CDN host** 的章节分别建 source，L49 `assertEquals(listOf(first, second), selected, "the production media-source consumer must capture chapter identity independently of the URL host")`
  ——断言 chapter 身份不依赖 host；L50-51 断言两个 chapter 在注册表里各自拿到自己的 headers；
  L55-68 PB-02：L65 `OnlineHlsMediaSourceFactory.hlsMediaItem(item(chapter), stream.url)` 模拟"重建为 HTTP URI"，
  L66 `assertSame(source, factory.createMediaSource(rebuilt))` + L67 `assertEquals(listOf(chapter), selected)`
  ——断言重建后仍走专用 HLS factory 且 chapter 上下文保留。
- **限制**：`dedicated`/`source`/`catalog` 是 mockk（L36-41），断言的是 factory 的选择与上下文捕获，
  **不验证**真实 Media3 解码或线上 CDN 请求（`HlsMediaSource` 是 mock）。
  L24-27 `@After` 清全局注册表。

#### 48. `core/playback/src/test/kotlin/voice/core/playback/session/PlaybackServiceReleaseMechanismTest.kt`
- **初始状态**：新增
- **对应发现项**：**PB-01**（服务销毁时同步等待进度写入形成主线程死锁）
- **审查结论**：**真实断言**
- **具体依据**：L118-123 直接实例化**真实** `PlaybackService()` 并注入真实 `PositionUpdater`（L110-117）；
  L125-127 用反射调 `PlaybackService.release()` 在自建主线程上执行；
  L49-66 核心：L51 在主线程提交 release，L52 等"真实 PositionUpdater 进入 repository 写"，
  L54 向主线程提交 heartbeat，L55 放行持久化，L56 等后台体完成，L58 `heartbeat.await(2, SECONDS)`
  ——**断言主线程队列在持久化完成后仍能继续**（死锁的反面）；
  L63 `assertTrue(responsive, "...the production release blocked its continuation and the main heartbeat:\n$stack")`；
  L64-65 断言 release 完成且 `assertReleased()`（L129-134：`assertEquals(10_000L, savedPosition.get())` +
  `verify(exactly = 1) { player.release() }` + `verify(exactly = 1) { session.release() }`）。
  L41-46 健康对照（内联持久化）。
- **限制**：**时间强耦合 + 条件断言**：L52/L56/L58/L64 全是 2 秒 latch 超时；L60-62
  `if (!responsive) { assertTrue(stack.contains("PlaybackService") && stack.contains("runBlocking"), "...inconclusive") }`
  ——这一支是**条件断言**（只在未响应时检查诊断栈），随后 L63 无条件 `assertTrue(responsive)`，
  所以该分支不会造成假绿，但会让失败信息依赖线程栈文本（脆弱）。
  L150-191 `ImmediateSingleThreadDispatcher` 是测试自建的主线程模型，不是真实 Android main looper
  ——这是本文件最重要的限制：**它证明"在该调度模型下不阻塞"，不证明真实 Android 主线程不死锁。**

#### 49. `core/playback/src/test/kotlin/voice/core/playback/session/PlaybackServiceTeardownRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**PB-01**
- **审查结论**：**真实断言**
- **具体依据**：同样直接实例化**真实** `PlaybackService`（L201-206）+ 真实 `PositionUpdater`（L193-200），
  L213-215 反射调 `release()`；
  L232-238 `assertFinished` 断言**事件顺序字面量** `listOf("persistence-finished", "updater", "player", "session")`
  （L178-183 用 mockk `answers` 把 `removeListener`/`release` 记入 `events`）+
  `assertEquals(10_000L, savedPosition)` + `verify(exactly = 1)` 两个 release + `assertTrue(playbackJob.isCancelled)`
  ——这是 core/ 里少见的**顺序 + 值 + 调用次数三重断言**；
  L42-64 release 必须**先返回**再持久化完成（L47-48 `assertResourcesRetained` 在持久化挂起时资源未释放，
  L51-53 断言同一 dispatcher 仍能处理 heartbeat）；L67-84 取消播放 scope 不得放弃最终保存；
  L87-107 重复 release 不得重复 teardown（L99-101 `coVerify(exactly = 1)`）；
  L110-123 持久化失败仍释放全部资源；L126-139 取消异常同样；L142-154 单个资源释放失败不得跳过后续资源。
- **限制**：`StandardTestDispatcher(testScheduler)` 虚拟时钟，无墙钟依赖——**本文件是 core/ 里时间最稳的 PB-01 证据**。
  但 `player`/`session` 是 mockk，`PlaybackService` 的真实 `release()` 被反射调用（L214），
  所以"真实 Android Service 生命周期"仍未被覆盖。

#### 50. `core/playback/src/test/kotlin/voice/core/playback/session/PlaybackSessionRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**PB-02**、**PB-03**、**PB-09**
- **审查结论**：**真实断言**
- **具体依据**：
  - PB-02（L49-75）：真实 `OnlineHlsMediaSourceFactory`，L66 初始在线 URI 走专用 factory，L68 重建后
    L69-73 `assertSame(dedicatedSource, ...)`，L74 `verify(exactly = 0) { default.createMediaSource(any()) }`
    ——断言重建后**没有**回落到默认 factory；
  - PB-03（L78-141）：真实 `BookPlaylistSynchronizer` + 记录型 `Player` 替身；
    L133 断言初始队列与 `provider.playbackItems(old)` 的 mediaId 序列一致；
    L139 断言目录刷新后队列身份更新（**即使章节数不变**）；
    L140 `verify(exactly = if (expectRebuild) 1 else 0) { player.setMediaItems(any(), 0, 5_000L) }`
    ——同数量替换/重排必须重建，追加/不变不得重建（4 个用例覆盖 4 种情形）；
    L132/L137 `coVerify(exactly = 1/2) { repo.get(id) }` 作为重建次数的旁证。
  - PB-09（L144-167）：L156 真实 `OnlinePlaybackCatalog`，L162-166
    `assertEquals(C.TIME_END_OF_SOURCE, item.clippingConfiguration.endPositionMs, "unknown source duration must remain open ended; a UI placeholder must not truncate longer media")`
    ——**直接断言无上限**，不是"换成另一个常数"。
- **限制**：`Player` 是手写替身（L104-119），`MediaItemProvider` 用 6 个 relaxed mock 构造（L102、L159）
  ——PB-03/PB-09 的断言依赖 provider 产出的 mediaId/clipping，若 provider 因 mock 依赖返回默认值，
  L133/L139 会因两侧同源（都用 `provider.playbackItems`）而**同时为空却相等**。
  这是本文件最需要注意的弱侧：L133 `assertEquals(provider.playbackItems(old).map { it.mediaId }, queue.map { it.mediaId })`
  的期望来自被测同一 provider。不过 L140 的 `setMediaItems` 计数断言是独立证据，可兜住"重建没发生"。

---

#### 51. `core/playback/src/test/kotlin/voice/core/playback/player/DurationInconsistenciesUpdaterTest.kt`
- **初始状态**：**修改**（5032 → 5147 字节）
- **对应发现项**：**SCN-06 / DATA-02** 相邻（章节时长自愈写入）
- **审查结论**：**真实断言**
- **具体依据**：diff 把 6 处 `coVerify { chapterRepo.put(match { it.id == chapterId && it.duration == ... }) }`
  改为 `coVerify { chapterRepo.updateDurationIfPresent(chapterId, <expected>, <new>) }`（L92-94、L105-107、L141-143），
  并把 3 处 `coVerify(exactly = 0) { chapterRepo.put(any()) }` 改为
  `coVerify(exactly = 0) { chapterRepo.updateDurationIfPresent(any(), any(), any()) }`（L117、L128、L154）。
  这次改动是**必要的契约对齐**：生产 `DurationInconsistenciesUpdater.kt` L82
  已经改成 `chapterRepo.updateDurationIfPresent(chapter.id, chapter.duration, healedDuration)`，
  旧断言 `put(...)` 会因生产不再调用 `put` 而**恒为失败**（不是假绿，是假红）。
  改后断言同时钉住三个参数：`id`、**期望旧时长（CAS 前置条件）**、**新时长**：
  L93 `updateDurationIfPresent(chapterId, 0L, 137_200L)`（未知时长 → 0L 作为 expected）、
  L142 `updateDurationIfPresent(chapterId, 60_000L, 137_200L)`（已知偏差时长 → 60_000L 作为 expected）
  ——后者尤其重要：它证明修复没有退化成"无条件覆盖"。
  反向对照 L117/L128/L154：无时长、时长接近、在线书三种情形都必须**零调用**。
- **限制**：`chapterRepo` 是 `mockk<ChapterRepo>(relaxed = true)`（L45），所以这是**调用参数级** oracle，
  不断言真实 Room 落盘（真实 CAS 语义由 `ExistingRowUpdateRegressionTest.kt` L41-52 用真实 Room 覆盖）。
  L81-83 `idle()` 依赖 Robolectric main looper；`@RunWith(AndroidJUnit4)` + `Logger.install`（L54-63）。

### 3.9 core/scanner（13 个：9 新增 + 4 修改）

#### 52. `core/scanner/src/test/kotlin/voice/core/scanner/ChapterParserRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**SCN-07**、**SCN-08**
- **审查结论**：**真实断言**
- **具体依据**：
  - SCN-07（L27-69）：真实 `ChapterParser` + `ChapterRepoImpl`（DAO 是 mockk，但内部用 `ConcurrentHashMap` 真实存取）；
    L44-47 造 500 个章节，L48-51 让第 20 个分析失败（批次末项）；
    L55-58 在**每次 progress 回调**里收集"已发布但尚未持久化"的章节 id；
    L63-67 `assertEquals(emptySet(), publishedMissingIds, "SCN-07: every published chapter must exist before book assembly can reference it")`
    ——这是**不变量式断言**，直接命中"批次末项失败未刷写导致悬空引用"；
    L61 `assertEquals(1, result.failedChapters)`、L62 `assertEquals(499, result.chapters.size)`、
    L68 `assertTrue(result.chapters.all { persisted[it.id] == it })`。
  - SCN-08（L72-83、L86-102）：L74-75 用不透明 SAF id（`99` vs `10`）但显示名是 `Chapter 1`/`Chapter 2`，
    L82 `assertEquals(listOf("Chapter 1.mp3", "Chapter 2.mp3"), result.chapters.map { it.name }, "SCN-08")`
    ——断言按显示名而非 document id 排序；L86-102 嵌套目录 `CD 1`/`CD 2`（id 900/100）同样按显示名，
    L101 `assertEquals(listOf(first.uri, second.uri), ..., "SCN-08: CD 1 precedes CD 2")`。
- **限制**：DAO 是 mockk（L30-42），`persisted` map 是测试自己的替身存储——这是**存储边界替身**，可接受；
  但它意味着 SCN-07 证明的是"ChapterParser 的发布顺序契约"，不证明真实 Room 事务边界。
  无显式 timeout。

#### 53. `core/scanner/src/test/kotlin/voice/core/scanner/CoverExtractorCancellationRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：无直接对应（SET-03 / SCN-12 相邻的封面提取取消释放）
- **审查结论**：**真实断言**
- **具体依据**：L133-219 `PendingSource : BaseMediaSource()` 是**真实 Media3 基类**子类，
  L147-156 的 `MediaPeriod` mockk 让 `prepare` 进入后挂起，L160-164 在真实 worker 线程上建 `Handler`；
  L81-83 用反射把 `mediaSourceFactory` 换成本地 factory；
  L90-92 断言"真实 retriever 仍在等 prepare"且 period/source 释放计数都是 0；
  L95-99 取消路径：`cancelAndJoin` 后断言 `preparedCallbackCount == 0`（**完成回调不得救活取消**）+
  `awaitRelease(...)`（L208-211：`sourceReleased.await(5s)` 且 `periodReleased.count == 0`）+ 再次断言 `preparedCallbackCount == 0`；
  L117-118 无条件断言 period/source 各释放 1 次；
  L101-107 成功路径断言 `result.getOrThrow() == false`（空 track group 不含 artwork）且 `preparedCallbackCount == 1`；
  L109-115 失败路径 L112 用 `generateSequence(...).any { it === source.failure }` 断言**注入的失败实例**在异常链里。
- **限制**：**时间**：L95/L103/L111/L123/L205/L209 全是 5 秒真实超时，L216 `thread.join(5_000)`。
  反射写 `mediaSourceFactory` 私有字段（L81-83）——字段改名会让测试失败（过紧）。
  L105 的 `assertFalse(result.getOrThrow())` 依赖 `TrackGroupArray.EMPTY`（L154）。

#### 54. `core/scanner/src/test/kotlin/voice/core/scanner/CoverFailureRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**SCN-12**、**SET-03**
- **审查结论**：**自证风险**（SCN-12 legacy 用例）
- **具体依据（风险点）**：L175-215 `SCN12_legacyNoArtMarkerDoesNotSuppressRecoveredEmbeddedCover`：
  L183-195 在测试里**重新实现了一遍"旧版 no-art marker 的摘要算法"**：
  `book.id.value + 每章 id + '|' + fileLastModified + '|' + fileSize + ';'`，SHA-1 后作为文件名，
  L196 把它写进 `bookCoversNoArt/<legacyDigest>`。
  生产侧对应实现在 `core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt` L243-257，
  且**已经加了版本前缀** `append("embedded-cover-v2|")`（L244）。
  **决定性证据**：该用例唯一的"marker 未生效"断言是 L207
  `assertEquals(1, provider.openAttempts, "an old no-art marker must permit one fresh extraction")`。
  而无论那个 legacy marker 文件是否被生产读到、是否真的会抑制提取，"新前缀使旧 marker 不匹配"**本来就等于提取一次**；
  换言之，即使把 L196 建 marker 的那一行删掉，L207 仍然成立。该断言无法区分
  "实现正确地忽略旧 marker"与"这个 marker 从来就没被任何代码读过"。
  也就是说：测试必须**精确复刻 v1 的摘要输入格式**才能造出"旧 marker"。若生产把 v1 格式记错
  （例如少了末尾分号或字段顺序不同），测试造出的 marker 是生产**永远不会读**的文件，
  于是"旧 marker 不抑制恢复"这个断言会**无条件通过**（因为压根没有生效的 marker）——典型的同源自证盲区。
- **限制**：本文件其余部分是**强真实证据**：
  L52-69 SET-03 输出失败保留旧封面（L58 用一个**真实普通文件**占住 `bookCovers` 目录名，
  L62-64 断言旧封面字节不变、`content.cover` 仍指向旧文件、`hasUserChosenCover` 仍 false、`hasGeneratedCover` 仍 true）；
  L72-92 数据库提交失败保留旧封面并清理 staging（L90 `assertFalse(staged.exists())`）；
  L95-113 编码器返回 false 不得发布空封面；
  L116-153 SCN-12 首次 I/O 失败后**同尺寸/同 mtime 也必须重试**（L138 `assertEquals(1, provider.openAttempts)`，
  L144 `assertEquals(2, provider.openAttempts)`，L151 用 `MatroskaCoverExtractor` 独立解出的字节做 `assertContentEquals`）；
  L156-172 成功保存先提交图片再删旧封面（L167 `BitmapFactory.decodeFile(published.path) != null`）。
  真实落点：L218-229 用 `ContextWrapper` 覆盖 `filesDir` 到临时目录 + **真实 Room**；L249-263 是**真实** ContentProvider。
  **结论：SET-03 部分真实；SCN-12 legacy-marker 用例的 oracle 依赖测试自算的历史摘要，属自证风险。**

#### 55. `core/scanner/src/test/kotlin/voice/core/scanner/MatroskaRemoteRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**SCN-11**
- **审查结论**：**真实断言**
- **具体依据**：L80-162 `RangeFixture` 用 JDK `HttpServer` 起**真实 HTTP 服务**，实现 Range + Basic 认证
  （L88-113：无 Authorization 返回 401 + `WWW-Authenticate`，有 Range 返回 206 + `Content-Range`，越界返回 416）；
  L42-58 章节/tags：L47-51 先断言 Range 传输可用（`verifyAuthenticatedRange` L135-151 断言
  `assertEquals(16L, source.open(position=64, length=16))` + L149 `assertContentEquals(bytes.copyOfRange(64, 80), actual)` +
  L150 `assertEquals(expectedAuthorization to "bytes=64-79", requests.single())`），
  然后用**同一 extractor** 分别读本地文件（L49）与远端（L53），L55 `assertEquals(expected, remote, "SCN-11: remote seekable transport must preserve Matroska chapters and tags")`
  ——**以本地解析结果为 oracle 比对远端**，这是本仓最干净的非自证结构之一（本地路径不经过被测的 SAF 传输层）；
  L61-77 封面：L69-70 本地提取，L73 远端提取，L75 `assertContentEquals(expected.readBytes(), actual.readBytes())`（**字节级**）；
  L56/L76 `assertOnlyAuthenticatedRequests()`（L153-156）断言所有请求都带了正确凭据。
- **限制**：`HttpServer` 是 JDK 内置（Robolectric 环境下可用），非 MockWebServer；
  依赖 `mka_simple_chapters.mka` / `mka_with_cover.mka` 两个**已在基线中**的资源（本次无资源变化）。
  L129-133 用反射构造 `WebDavDataSourceFactory`（4 参构造器）——构造器签名变化会让测试失败（过紧）。

#### 56. `core/scanner/src/test/kotlin/voice/core/scanner/MediaScannerConcurrencyRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**DATA-02**
- **审查结论**：**真实断言**
- **具体依据**：真实 `MediaScanner` + 真实 `BookParser`（`spyk`，L70-71）+ **真实 Room**（L49-50）；
  L74-81 在 `parseAndStore` 返回**之后**（`callOriginal()` 已完成快照）用 `snapshotReady` 扣住，
  L101 `assertEquals(10_000, snapshotReady.await().positionInChapter)`（前置：扫描拿到的快照是旧位置），
  L102 真实 `updatePlaybackPosition(..., 90_000, persist = true)`，L103 断言已提交，
  L104 放行，L107-109 断言最终 `contents.get(id)`、**真实 DAO** 与章节数
  ——直接命中"扫描直接写入旧快照覆盖新进度"。
- **限制**：`withTimeout(15_000)`（L45）包裹整个用例，内部用 `Dispatchers.Default`（L98）真实并发；
  `releaseSnapshot.await()`（L78）是虚拟/真实混合等待，慢机上可能撞 15s（过紧）。

#### 57. `core/scanner/src/test/kotlin/voice/core/scanner/ScannerIoCancellationRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**SCN-01**（取消获取多个许可泄漏共享信号量）
- **审查结论**：**真实断言**
- **具体依据**：真实 `PlaybackIoGate` + 真实 `Semaphore`：
  L21-23 `withScannerIoSlot(semaphore, permits = 6)` 在 holder 里 `awaitCancellation()`（持有 6 个）；
  L24-26 waiter 再请求 6 个（只能拿到剩余 1 个）；L27 `assertEquals(0, semaphore.availablePermits, "waiter must have acquired the one free permit")`
  ——**先证明"部分获取"这个前提真实成立**；
  L28-29 依次取消 waiter 与 holder；L31 `assertEquals(7, semaphore.availablePermits, "SCN-01: cancellation leaked a partially acquired permit")`
  ——**断言许可数回到 7**（泄漏就会小于 7）；
  L35-57 第二个用例重复 2 轮（分别泄漏 6/1 个）后，L52-55 `withTimeoutOrNull(1_000) { withScannerIoSlot(permits=6) { true } }`
  必须成功，L56 再次断言 7。
- **限制**：L52 的 `withTimeoutOrNull(1_000)` + `?: false` 是"超时即失败"（不是允许超时当通过），
  但 1 秒对无阻塞的协程操作应足够；若 CI 极端卡顿会误红（过紧）。

#### 58. `core/scanner/src/test/kotlin/voice/core/scanner/ScannerRegistrationRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**SCN-04**
- **审查结论**：**真实断言**
- **具体依据**：L146-169 `RegistrationProvider : ContentProvider()` 是**真实** provider（L56 注册）；
  L57-59 注册 A、B 两个 tree，但 L66-68 只授予 B 的权限；
  L69-75 用反射取 10 参构造器实例化**真实** `AudiobookFoldersImpl`（L71 用 `Proxy` 造 analytics 替身）；
  L76-77 断言 `hasAnyFolders()` 且可解析集合只有 B；
  L96-103 真实 `MediaScanner`，L104-108 真实 `WebDavLibrary.withStableLibrary` 直通；
  L122-126 用反射取 `scanningJob` 并 join（真实等待扫描完成）；
  L130 `assertTrue(provider.bChildQueries > 0, "B must remain readable through the real adapter")`（前置证据）；
  L131-133 `assertTrue(contents.get(aId)!!.isActive, "SCN-04: missing grant is not removal of A's registration")`
  + 位置 42_000 未被清 + B 仍 active；
  L135-139 反向对照：**真正移除注册**后 A 才可以被停用（`assertFalse(...isActive)`），B 不受影响。
- **限制**：`withTimeout(20_000)`（L52）；反射构造器 + 反射私有字段 `scanningJob`（L124）
  ——`AudiobookFoldersImpl` 构造器参数数量（L69 `parameterCount == 10`）变化会让测试失败（过紧）。
  **L104-108 `WebDavLibrary` 是 mockk**（`withStableLibrary` 被桩成直接 `invoke()`），
  故真实"稳定库互斥"未参与本用例，SCN-04 的"扫描期间库被占用"并发面不在覆盖内；
  但核心断言 L131-133/L138-139 读的是**真实 Room** 的 `contents.get(...)`，SCN-04 主体仍真实。
  L95/L113 `analyzer`/`coverScanner` 为 mockk（封面不参与本项，可接受）。

#### 59. `core/scanner/src/test/kotlin/voice/core/scanner/ScannerSharedGateRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：无直接对应（共享 Library 互斥闸门）
- **审查结论**：**真实断言**
- **具体依据**：L161-175 用反射取 10 参构造器实例化**真实** `WebDavLibrary`；
  L63-74 用 mockk 让 `scanner.scan` 挂起并在 `NonCancellable` 里等 release；
  L75 `fixture.servers.beforeWrite = { assertTrue(cleaned.get(), "save published before import cleanup finished") }`
  ——在**真实 store 写入前**断言"导入清理已完成"（顺序不变量）；
  L81-92 断言：UNDISPATCHED save 已停在真实 Library 互斥（`assertFalse(written.isCompleted)`）、
  扫描未完成、放行后两者都完成、`assertEquals("Renamed", ...)`、`assertNull(completedAt())`、`assertFalse(scannerActive)`；
  L105-128 恢复失败不得标记完成也不得污染后续扫描（L117-118 `coVerify(exactly = 0)`，L122 `exactly = 1`，L123 断言完成时间戳已写）；
  L131-150 子导入失败同理（L144 `exactly = 2`）。
- **限制**：**文件头 L51 仍留 `/** Draft: place in core/scanner/src/test/kotlin/voice/core/scanner after review. */`
  ——这是一条"草稿待评审"的遗留注释，说明该文件**可能未经过最终评审流程**，建议单列跟进。
  **覆盖范围比文件名暗示的窄**：L158 `scanner = mockk<MediaScanner>(relaxed = true)`、
  L159 `covers = mockk<CoverScanner>(relaxed = true)`、L176-179 `folders` 为 mockk 且 `snapshot()` 直接返回空快照、
  L183-185 `books` 为 mockk 且 `all()` 返回空。因此本文件验证的只是 **`MediaScanTrigger` 的编排 / 闸门 / 完成标记**，
  L117-118/L122/L144 的 `coVerify(exactly = ...)` 全是对 mock 的调用计数；**真实扫描、真实封面、真实书架一行都没跑**。
  它是"触发器状态机"证据，不是"扫描正确性"证据——引用时不要用它支持扫描行为结论。
  反射构造器（L161-163）+ 反射私有字段 `scanningJob`（L202）、`lastScanCompletedAt`（L206）、`scope`（L214）
  ——三处私有实现细节耦合，重构即红（过紧）。`withTimeout(20_000)`（L56/L106/L132）。

#### 60. `core/scanner/src/test/kotlin/voice/core/scanner/mp4/Mp4RegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**SCN-02**、**SCN-09**、**SCN-10**
- **审查结论**：**真实断言**
- **具体依据**：
  - SCN-02（L32-47）：L35 构造 32 字节输入但声明 8 MiB 的 `mdhd`；
    L42 `assertEquals(32, bytes.size)`（前置）；L43-46
    `assertTrue(source.largestReadBuffer <= 64 * 1024, "SCN-02: a 32-byte truncated input allocated ${source.largestReadBuffer} bytes before EOF")`
    ——`RecordingSource`（L273-281）在**每次真实 `read()`** 里记录 `buffer.size`，这是"实际分配量"的直接证据，
    而不是"没有 OOM"这种弱证据。
  - SCN-09（L60-119）：先解析未修改的 fixture 作为 baseline（L63-67 `assertHealthyChapterTrack`），
    然后**在字节层面**把 tkhd/chap 里的 track id 从 2 改写成 7（L69-102，L101-102 断言确实改了 1 处 tkhd + ≥1 处 chap），
    重新解析后 L108 `assertEquals(7, output.chapterTrackId)`、L109 `assertTrue(output.chplChapters.isEmpty(), "the ID oracle must not fall back to chpl")`、
    L110-113 断言 chunkOffsets/durations/stscEntries/timeScales **与 baseline 完全一致**、
    L114 `assertTrue(output.chunkOffsets.size < 7, "ID 7 is deliberately not a table ordinal")`（前置：7 不是合法表下标）、
    L118 `assertEquals(expected, marks, "SCN-09: only tkhd/chap IDs changed in the valid MP4 sample")`
    ——用**同一 fixture 的未修改解析结果**作为 oracle，结构干净。
  - SCN-10（L122-138）：L124 `maxRead = 1`（**每次只读 1 字节**）下仍要读出完整标题；
    L127 `assertEquals(listOf(MarkData(0, "Intro"), MarkData(1_000, "Next")))`；
    L131-138 用 40_000 字符标题断言长度字段是**无符号 uint16**（L137 `"SCN-10: valid uint16 length exceeds Short.MAX_VALUE"`）。
- **限制**：`chapterTrackFixture()`（L154-223）在测试里重写 stco/stsc 盒并禁用 chpl——这是**构造 fixture**，
  不是重写生产逻辑，可接受；但 L200-201 的期望字符串（"Opening Credits"/"Closing Credits"）来自手算偏移，
  若 fixture 字节与手算不一致会在 L194/L196 的 `require` 处直接失败（前置断言，好）。
  依赖基线已有资源 `chapter_track_id.m4b`。无显式 timeout。

#### 61. `core/scanner/src/test/kotlin/voice/core/scanner/CoverSaverTest.kt`
- **初始状态**：**修改**（1664 → 2590 字节）
- **对应发现项**：无直接对应（SET-03 家族）
- **审查结论**：**真实断言**（但覆盖极薄）
- **具体依据**：修改要点（diff L13-24、L29-58、L60-72）：把 `repo.get(any())` 从**永远返回 null** 改成返回真实 `book`
  （L62），把 `updateBook` 从 `just Runs` 改成**真正更新本地 `book` 变量**（L63-65）
  ——这是本文件唯一的实质改进：旧版本里 `setBookCover` 会因为 `repo.get()` 返回 null 而
  `throw IOException("Book does not exist")`（生产 `CoverSaver.kt` L150-158），`save()` 必然失败，
  于是 L79/L86 的 `hasUserChosenCover` 断言在旧版本里根本走不到真实成功路径（**旧版本是假绿**）。
  修改后：L77 `save(..., fromUser = true)` 真正走完 `setBookCover`，L79 断言用户标记存在；
  L84 `save(..., fromUser = false)`，L86 断言用户标记不存在。
- **限制**：**只断言 marker 文件，不断言封面真的被写入并关联到 book**。
  L79/L86 都是 `hasUserChosenCover`，而 `hasUserChosenCover` 的实现就是"marker 文件存在"
  （`CoverSaver.kt` L102-104）——所以 oracle 与实现几乎是同一件事。
  未断言：`book.content.cover` 是否指向新文件、新文件是否 `isFile && length > 0`、旧封面是否被删。
  这些由 `CoverFailureRegressionTest` L156-172 覆盖，但**不在本文件**。属"真实但极薄"的 oracle。

#### 62. `core/scanner/src/test/kotlin/voice/core/scanner/MatroskaCoverExtractorTest.kt`
- **初始状态**：**修改**（1684 → 1798 字节）
- **对应发现项**：无直接对应
- **审查结论**：**真实断言**（但覆盖极薄）
- **具体依据**：diff 只有 L8-11：`MatroskaCoverExtractor` 构造从 1 参改为 2 参，补上
  `voice.core.webdav.testWebDavDataSourceFactory(...)`（生产构造器新增了 `dataSourceFactory` 依赖）。
  断言仍是 L35 `assertTrue(extracted)` + L36 `assertTrue(coverFile.isFile)`。
- **限制**：**只断言"提取返回 true 且输出文件存在"，不断言内容**。一个写出 0 字节或错误图片的实现也能通过。
  相比 `MatroskaRemoteRegressionTest` L61-77（字节级 `assertContentEquals`）与
  `CoverFailureRegressionTest` L151（`assertContentEquals`），本文件是同语义的**弱版**。
  修改本身是"为适配新构造器而补参数"，未增强 oracle。

#### 63. `core/scanner/src/test/kotlin/voice/core/scanner/MediaAnalyzerTest.kt`
- **初始状态**：**修改**（8747 → 8917 字节）
- **对应发现项**：**SCN-09** 相邻（MP4 章节解析）、**SCN-11** 相邻
- **审查结论**：**真实断言**
- **具体依据**：diff L7、L14：`Mp4BoxParser` 补 `tkhdVisitor = TkhdVisitor()`，
  `MatroskaMetaDataExtractor.Factory` 补 `dataSourceFactory`（生产签名新增依赖）。
  断言本体是**真实 fixture 文件的精确元数据**：
  L88 `assertWithinPercentage(119040L, metadata.duration, 0.2)`；L89-97 逐字段（fileName/title/artist/album/genre/narrator/series/part）
  + **完整章节列表** `assertEquals(auphonicChapters, metadata.chapters)`；
  L147-151 `chapterTrackId` 用例断言 `MarkData(0, "Opening Credits")` 与 `MarkData(103121056, "Closing Credits")`
  ——精确到毫秒的章节时间，是 SCN-09/SCN-10 的真实回归证据；
  L113-144 mka 简单/嵌套章节；L183-195 chpl 章节。
- **限制**：L88/L104/L157/L169 的 `assertWithinPercentage(..., 0.2)`（L225-232）是**放宽断言**：
  时长允许 ±20% 偏差。对 119040ms 而言是 ±23808ms（约 ±24 秒），这个容差很宽——若实现把时长算错 10% 仍通过。
  **另有一处期望值裁减**：m4a 用例（L174-180）
  `assertEquals(expected = auphonicChapters.filter { it.name != "Creating a new production" }, actual = metadata.chapters)`，
  注释（L176-177）自认 "for some reason only this one is missing in the test files"。
  这是**把期望集合减掉一章**：若生产漏掉或错并该章，本用例仍绿（其余 8 章匹配即可）。
  该裁减在基线中已存在（非本轮引入），但它意味着"m4a 章节完整"这一结论**不能**由本文件支持。
  这不是本轮引入的（基线即如此），但需记录：**时长 oracle 是宽的，章节 oracle 是精确的**。

#### 64. `core/scanner/src/test/kotlin/voice/core/scanner/MediaScannerTest.kt`
- **初始状态**：**修改**（23660 → 30210 字节，本组最大改动）
- **对应发现项**：**SCN-05**、**SCN-06**
- **审查结论**：**真实断言**
- **具体依据**：本次修改新增 4 个用例 + 增强 1 个 + 新增观测设施：
  - 增强 `storesChaptersWhileScanning`（L358-407）：L364 `observeCommittedContentUpdates()` 开启观测；
    L368-386 是新增的强断言：**每次提交**都必须与缓存一致（L371）、与 **Room 落盘**一致（L372）、
    章节数单调不减（L374-376）、必须存在 20 与 40 两个检查点的提交（L379-386）
    且 L385 `assertTrue(commit.analyzedChapters <= checkpoint, "the next batch must not precede the $checkpoint-chapter commit")`
    ——断言"批次提交不得早于其分析完成"，这是真实时序不变量。
  - 新增 `legacyStateIsClaimedOnceWithTheCompleteListingBeforeAnalysis`（L521-534）：
    L528-533 断言 legacy claim 只发生一次、章节集合完整、且每次 analyze 时 claim 计数都是 1。
  - 新增 `failedSubtreeListingDoesNotClaimLegacyState`（L536-548）：L546-547 断言列目录失败时**不得** claim。
  - 新增 `failedChapterIsKeptWhenSuccessfulFilesOutnumberTheOldBook`（L550-574，**SCN-06**）：
    L569 `assertEquals(listOf(a, b, c, d, e).map { ChapterId(it.toUri()) }, updated.chapters, "SCN-06")`
    ——旧书 3 章、新增 2 章、其中 1 章失败，**失败章节仍须保留**（不是"章节变多就丢失败旧章"）；
    L570-571 断言 currentChapter 与 position 未被清；L573 断言错误类型 `AnalysisFailed`。
  - 新增 `failedNestedDirectoryDoesNotReplaceTheBookWithItsReadableSibling`（L576-595，**SCN-05**）：
    L591 断言 `[a, b]` 两章都在（子目录 CD2 列目录失败，不得用可读的 CD1 覆盖成单章书）；
    L592-593 位置不变；L594 `assertEquals(BookScanError.Kind.Unreachable, ...)`。
  - 观测设施：L615-620 `CommittedContentUpdate`，L637-644 `observeCommittedContentUpdates`（在真实 `update` 回调里
    读 `bookContentRepo.get` 与 `db.bookContentDao().all()`），L801-837 `ScannedBooksRecordingRepo`
    新增 `claimLegacyState` 记录（L808-811）与 `update` 包装（L818-828）。
  - 真实落点：L624-626 **真实 Room**；L653-673 真实 `MediaScanner`/`ChapterParser`/`BookParser`。
- **限制**：**`FailingSubtreeDocumentFile`（L597-607）是自造替身**：它用 `override val error` 返回 `IOException` 来模拟
  "子目录列目录失败"，而生产 `MediaScanner` L112 正是通过 `enumeratedFiles.firstNotNullOfOrNull { it.error }` 判断失败。
  也就是说 **SCN-05/SCN-06 的"失败"信号由测试按生产读取的同一字段注入**——若生产改成别的失败信号通道
  （例如 try/catch 或 `children()` 返回 null），这些用例会变成"注入了没人读的信号"从而**假绿**。
  这是本文件最需要注意的耦合点（不是完全自证，但是"注入点与读取点同源"）。
  另外 `test {}`（L609-613）用 `runTest` 无显式 timeout → 默认 60s，而内部含真实 Room + `Dispatchers.Default`/`IO`。
  L572 `assertTrue(storedContents.drop(previousWrites).all { it.chapters.containsAll(original.chapters) })`
  是"历史章节不得丢失"的不变量，属强断言。

---

### 3.10 core/sleeptimer（2 个：1 新增 + 1 修改）

#### 65. `core/sleeptimer/src/test/kotlin/voice/core/sleeptimer/AutoEnableSleepTimerZoneRegressionTest.kt`
  （实际路径 `core/sleeptimer/impl/src/test/...`）
- **初始状态**：新增
- **对应发现项**：**SV-02**（未重启时切换系统时区仍按旧时区判断）
- **审查结论**：**真实断言**
- **具体依据**：真实 `AutoEnableSleepTimer`（L33-40）+ 真实 `PlayStateManager`：
  L28-55 核心：`withProcessZone("UTC")` 下用 `Clock.fixed(INSTANT, ZoneId.systemDefault())` 构造（L32），
  L43-45 断言 UTC 15:00 不在夜间窗口（`enabledModes.isEmpty()`）；
  然后 L48 `TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))`（**真实进程时区切换**，模拟 SV-02 场景），
  L49-50 再触发播放，L52 `assertEquals(listOf(SleepTimerMode.TimedWithDefault), timer.enabledModes, "the same initializer must use current local 23:00 after a process-zone change")`
  ——断言**同一个 initializer 实例**在时区变化后按新时区判断；
  L58-86 反向：上海 23:00 先启用，切到 UTC 15:00 后**不得**第二次启用（L83 `assertEquals(1, ...)`，L84 `assertFalse(state.enabled)`）；
  L89-110 健康对照（同一时区下需先 onAppStart 再 Playing）；L113-131 对照（关闭偏好不启用）。
- **限制**：**进程全局副作用**：L147-155 `withProcessZone` 用 `TimeZone.setDefault`，L152-153 在 finally 恢复；
  若测试并行/中断，可能污染其它测试的时区。这是本仓唯一直接改全局时区的测试。
  `Clock.fixed` 在构造时捕获 `ZoneId.systemDefault()`（L32/L62/L97/L121），
  因此"时钟的 zone"与"进程 zone"在 L48 之后**不一致**——这正是被测的语义，但也意味着
  若生产实现改为读 `clock.zone` 而非 `ZoneId.systemDefault()`，本测试会红（过紧，属预期行为变更）。
  `runTest` 无显式 timeout；L42/L44/L50 用 `runCurrent()` 推进。
  `RecordingSleepTimer`（L133-145）的 `enable` 把状态恒设为 `WithEndOfChapter`（L139），
  与传入的 mode 无关——所以"启用了哪种 mode"只能靠 `enabledModes` 列表判断，不能靠 state。

#### 66. `core/sleeptimer/src/test/kotlin/voice/core/sleeptimer/AutoEnableSleepTimerTest.kt`
- **初始状态**：**修改**（3147 → 3227 字节）
- **对应发现项**：**SV-02** 相邻
- **审查结论**：**真实断言**
- **具体依据**：diff L7-8、L16、L22：把固定时钟从
  `Clock.fixed(Instant.parse("2020-01-01T23:00:00Z"), ZoneId.of("UTC"))`
  改成 `Clock.fixed(LocalDateTime.of(2020, 1, 1, 23, 0).atZone(systemZone).toInstant(), systemZone)`（L58、L63）。
  断言本体未变：L77 `coVerify { sleepTimer.enable(SleepTimerMode.TimedWithDefault) }`；
  L89 `coVerify(exactly = 0) { sleepTimer.enable(any()) }`。
- **限制**：**这是一次"为适配宿主时区而放宽"的修改**。旧版本把时钟钉在 UTC 23:00，只有在
  `AutoEnableSleepTimer` 按 `clock.zone` 判断窗口时才稳定；新版本把时钟钉在"**宿主本地** 23:00"，
  于是**无论宿主在哪个时区、窗口逻辑读 clock.zone 还是读系统 zone，该用例都会通过**。
  换句话说：这个 oracle 现在**对时区来源不敏感**——它证明"23:00 本地在窗口内"，不再证明"使用哪个时区源"。
  SV-02 的时区来源语义由 #64 承担，本文件不再提供独立证据。属"断言被放宽"（但方向安全，不会假绿）。

---

### 3.11 core/tianyi（2 个：1 新增 + 1 修改）

#### 67. `core/tianyi/src/test/kotlin/voice/core/tianyi/TianyiDriveListingRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**CLOUD-02**（损坏/截断目录响应被当成成功空/部分列表）
- **审查结论**：**假绿风险**
- **具体依据（风险点）**：L78-89 `shortPageCannotSilentlyCompleteAnAdvertisedLargerListing`：
  ```
  val listing = try {
    provider.list(...)
  } catch (failure: CloudDriveRequestException) {
    assertFalse(failure.retryable)
    return@runBlocking          // ← L86：直接返回 = 通过
  }
  assertEquals(101, listing.entries.size, ...)   // ← 只有不抛异常时才检查
  ```
  **L86 的 `return@runBlocking` 使该用例在"抛出任意非 retryable 的 CloudDriveRequestException"时无条件通过。**
  这意味着：若生产因为**任何**原因（包括与 CLOUD-02 无关的新 bug，例如把合法响应误判为非法、
  或分页参数写错导致第一页就报错）抛出非 retryable 异常，本用例**仍然绿**。
  注释 L88 声称"requires completion or explicit rejection"，但"explicit rejection"没有被区分于"任意错误"。
  这是"断言被放宽 + 异常路径直接放行"的典型假绿结构。
- **限制**：本文件其余 4 个用例是**真实断言**：
  L58-65 目录数组类型变化必须抛**非 retryable** 异常（L64 `assertFalse(failure.retryable)`）——
  注意这条也只用 `assertFailsWith` + `retryable` 标志，未断言错误内容；
  L68-75 文件数组类型变化同理；
  L92-99 家庭接口 503 必须 `retryable == true`（L98 `assertEquals(true, failure.retryable)`）；
  L102-109 家庭接口 429 必须 `retryable == false`。
  真实落点：L28-44 用 `MockWebServer` + `Dispatcher` 返回**真实 HTTP 响应体**，
  L47 真实 `TianyiDriveProvider(client, server.url("/"))`。
  **结论：`shortPage` 用例（L78-89）是假绿；另外 4 个用例真实。**
  另注：矩阵里 CLOUD-02 的 status 是 `fixed_array_device_regression_protocol_probe_unconfirmed`，
  与"协议探针未确认"一致——本文件的假绿恰好对应这个未确认状态。

#### 68. `core/tianyi/src/test/kotlin/voice/core/tianyi/TianyiDriveProviderTest.kt`
- **初始状态**：**修改**（17085 → 17874 字节）
- **对应发现项**：**CLOUD-02**
- **审查结论**：**真实断言**
- **具体依据**：diff L6-23 新增两个用例：
  - `rootAcceptsASuccessfulEmptyFamilyList`（L195-203）：L196-198 依次返回 sessionKey / accessToken / **空** `familyInfoResp`，
    L202 `assertEquals(listOf(TianyiDriveProvider.PERSONAL_ROOT_ID), listing.entries.map { it.id })`
    ——断言"成功但空"的家庭列表**不得**被当成失败（与 CLOUD-02 的"失败不得被当成成功空"互为反向对照，两个方向都要有）；
  - `listAcceptsMissingOrNullOptionalArrays`（L206-211）：对 `{}` 与 `{"folderList":null,"fileList":null}` 两种形态，
    L209 断言 `entries.isEmpty()`——断言"缺省/显式 null 的可选数组"是合法的空，不得报错。
  真实落点：L28-30 真实 `MockWebServer`，L37-44 真实 `TianyiDriveProvider`；断言读取的是 provider 返回的 `listing.entries`。
- **限制**：新增的两个用例都是"成功路径的边界放宽"，**没有**新增"损坏/截断响应必须报错"的用例
  （那部分由 #66 的 4 个用例承担，其中 1 个假绿）。所以本文件**不能**单独证明 CLOUD-02。
  L251 的既有用例仍用"重复 id/负 size"等非法载荷，L257-259 断言非 retryable 且不泄漏 secret（真实）。

---

### 3.12 core/update（1 个新增）

#### 69. `core/update/src/test/kotlin/voice/core/update/UpdateNotifierCacheTest.kt`
- **初始状态**：新增
- **对应发现项**：**SV-04**（更新信息仅在内存，同日重启后失去更新入口）
- **审查结论**：**真实断言**
- **具体依据**：真实 `UpdateNotifier`（L84-91），`UpdateChecker`/`AppInfoProvider` 是 mockk（L76-81）：
  L32-43 同日缓存：L37 `assertEquals(known, notifier.update.value)`（**从持久化 store 恢复出更新信息**），
  L38 `assertNull(notifier.prompt.value)`（不得再次弹窗），L39 `coVerify(exactly = 0) { latestRelease() }`（不得再请求）；
  L46-58 已安装该版本时清除缓存（L51-53 三处 null）；
  L61-73 次日刷新失败仍保留入口（L66 `assertEquals(known, notifier.update.value)`，L67 `assertEquals(known, available.data.first())`
  ——断言**落盘**里也有），L69 `coVerify(exactly = 1)`。
  真实落点：L82 `MemoryDataStore<UpdateAvailable?>(known)` 作为持久层替身，L88-90 注入三个 store；
  L100-104 用反射取私有 `scope` 并 `cancelAndJoin` 清理。
- **限制**：**时间脆弱点**：L116 `private fun today(): Int = (System.currentTimeMillis() / (24*60*60*1000L)).toInt()`
  用**真实墙钟**算"今天"。L62 `lastChecked = today() - 1`，若测试执行期间跨过本地/UTC 日界，
  `today()` 可能变化，导致 `lastChecked` 变成"今天"或"前天"，使 L69 的 `exactly = 1` 变成 0 或 2 → **偶发变红**。
  这是 core/ 里唯一直接用真实日期做 oracle 的测试。`UpdateNotifier` 的日界实现是 `System.currentTimeMillis() / MILLIS_PER_DAY`（UTC 日界），
  与测试的 `today()` 一致，故日界定义本身没错，但仍有跨日竞态。
  反射取 `scope`（L101-103）——字段改名即红。

---

### 3.13 core/webdav（10 个：8 新增 + 2 修改）

#### 70. `core/webdav/src/test/kotlin/voice/core/webdav/WebDavRegressionFixtures.kt`
- **初始状态**：新增
- **对应发现项**：无（WD-T0x 各测试的夹具）
- **审查结论**：**无法判定**（非测试类，无 oracle 断言）
- **具体依据**：L18-50 `WebDavRegressionFixture` 起**真实** `MockWebServer`（L21），
  构造 `WebDavServer` 时把密码写成 `PASSWORD.reversed()`（L27）以验证"存储的是密文"；
  L33 真实 `WebDavCredentialResolver`；L35-40 真实 `WebDavDataSourceFactory`；
  L57-73 `readRegressionBytes` 逐字节读完并 `check(count > 0)`（防死循环）；
  L75-109 构造真实 DAV 207 multistatus 响应体。
- **限制**：本文件不含断言，是共享夹具。它的"真实性"决定了所有使用它的 webdav 测试的强度：
  `MockWebServer` + 真实 `WebDavClient` + 真实 `WebDavDataSourceFactory`，强度高。
  唯一需注意：`testWebDavSecrets()`（L30）来自 `core/webdav` 的测试辅助，其加密是测试用的可逆变换
  （`PASSWORD.reversed()`），**不是**生产 Keystore 路径。

#### 71. `core/webdav/src/test/kotlin/voice/core/webdav/WebDavCancellationRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：无直接对应（WD-T02 家族；配置化 DAV 请求取消）
- **审查结论**：**真实断言**
- **具体依据**：L172-216 `CancellationServer` 用**裸 `ServerSocket`** 手工实现 HTTP：
  L182-200 读取请求行/头并记录，`gate == Body` 时写出 200 + 8 KiB 内容长度 + 首块 1 KiB，然后
  L202 `check(release.await(20, SECONDS))` **真阻塞**；L210-215 `close()` 释放 gate 并关 socket；
  L65-143 `verifyCancellation`：L97-100 断言真实到达 + 请求行 + **Basic 认证头**（"The test must enter the configured DAV branch"）+
  L106 断言 Range 头；L110 `assertFalse(completed.await(100, MILLISECONDS), "The closed gate must keep open/read pending")`（前置）；
  L111-125 两个线程并发各 close 4 次；L126-133 断言：worker 在 1.5s 内停止、close 调用全部完成、
  L128 `assertEquals(1L, server.release.count, "Cancellation must finish before releasing the server gate")`（**取消必须在服务器放行前完成**）、
  L131 读线程以 `IOException` 结束、L132 `assertNull(source.uri, "A canceled opening worker must not publish a late response")`、
  L133 `assertTrue(source.responseHeaders.isEmpty())`；
  L47-53 关闭后**同一 source 可重开**并读到 "reopened"（真实字节）。
- **限制**：**时间强耦合**：L110（100ms）、L126（1500ms）、L127（100ms）、L139（3s）、L148（5s）、L157（`delay(25)`）、L202（20s）。
  L145-160 `configureServer` 用 `withTimeout(5_000)` + `delay(25)` 轮询 resolver 缓存两次命中——这是**墙钟轮询**，
  慢机上可能超时（过紧）。
  `verifyCancellation` 返回的 `source` 在 L52 被复用，依赖"close 后 source 可重开"这一被测语义。

#### 72. `core/webdav/src/test/kotlin/voice/core/webdav/WebDavDocumentFileTransportTest.kt`
- **初始状态**：新增
- **对应发现项**：无直接对应（SAF 风格 DAV 文档树的错误暴露与恢复）
- **审查结论**：**真实断言**
- **具体依据**：L24 真实 `WebDavDocumentFile`；L20-23 用 `MockWebServer` 依次返回真实 207 列表与 500；
  L25-28 断言两个子目录；L29 断言 CD1 子项；L30 `assertTrue(second.children().isEmpty())`（失败时为空）；
  L31-33 `assertTrue(failure is WebDavException.Http)` + `assertEquals(500, failure.code)`——**断言失败被暴露成真实 HTTP 错误**；
  L34-35 `assertNull(root.error)` / `assertNull(first.error)`（不污染兄弟节点）；
  L37-38 **恢复后同一实例**再 `children()` 必须返回数据且 `error` 清空；
  L39 `assertEquals(4, fixture.server.requestCount)`，L40-44 逐个断言 4 个请求都是 `PROPFIND` 且带 `Basic` 认证。
- **限制**：L41 `fixture.server.takeRequest(1, TimeUnit.SECONDS)!!` 有 1 秒真实超时 + 非空断言。
  无 `runTest` timeout 声明。

#### 73. `core/webdav/src/test/kotlin/voice/core/webdav/WebDavMultiStatusRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**WD-T04**
- **审查结论**：**真实断言**
- **具体依据**：真实 `MultiStatusParser.parse`（L110-114）喂**字面量 XML**：
  L17-22 自身 propstat 503 必须抛 `WebDavException.Http(503)`（L21 `assertEquals(503, failure.code)`）；
  L25-36 子资源 503 不得变成"成功的部分列表"（L32-35）；
  L39-44 可选属性 200 不得覆盖失败的 `d:status`；
  L47-57 可选属性 404 不得隐藏成功资源（L53-56 断言 `isDirectory`、`name`、`contentLength == -1`、`lastModified == 0`）；
  L60-67 空 `resourcetype` + etag 才授权普通文件；
  L70-76 失败 `resourcetype` 不得借用 etag 的成功；
  L79-85 失败 etag 不得授权条件删除（L84 `assertNull(resource.entityTag)`）；
  L88-101 六种"未验证/外来/未知"类型都不得授权删除（**逐一断言**）；
  L104-108 畸形 status 必须抛 `IOException`。
- **限制**：全部是纯解析器单元测试，**不经过** HTTP/真实服务器。因此它证明"给定 XML 的解析判定"，
  不证明"真实服务器会发这种 XML"（后者由 `WebDavTransportRegressionTest` L117-123 用 MockWebServer 覆盖 207+503 组合）。

#### 74. `core/webdav/src/test/kotlin/voice/core/webdav/WebDavPlaybackCacheRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**WD-T02**、**WD-T06**
- **审查结论**：**真实断言**
- **具体依据**：真实 `WebDavPlaybackCache` + 真实 `SimpleCache` + 真实 `LeastRecentlyUsedCacheEvictor`（L128）+
  `MockWebServer` 真实字节：
  - WD-T02（L46-65 / L68-95）：L51-53 先真实读一次让 `cacheSpace > 0`（L54 断言前置）；
    L56 把 `maxBytes` 设为 0；L57-59 **墙钟**等 `storage.cacheSpace == 0`；
    L60-64 再读一次，L64 `assertEquals(0L, storage.cacheSpace, "Closing the cache must also prevent later playback from writing new spans")`
    ——断言关闭后**新读不再写盘**（真实磁盘用量）；第二个用例断言"关闭前已打开的 reader 也不能在 span 提交时回填"（L94 同上）；
  - WD-T06（L98-124）：L99 `seedPersistedCache()` 用**独立** `SimpleCache` 实例真实写入磁盘并 `release()`（L138），
    L105 `playback.clear()` 后 L106 重新 `cacheOrNull()`，L108 `assertEquals(0L, reopened.cacheSpace, "A cold clear must delete cached bytes written by a previous cache instance")`
    ——断言**跨实例**清除真实磁盘内容；
    L112-124 断言冷启动 `cachedBytes()` 已包含既有磁盘 span（L120）。
- **限制**：L57-59 / L79-81 是 **5 秒墙钟轮询**（`withTimeout(5_000L)` + `delay(10L)`）等真实 `SimpleCache` 异步关闭；
  慢机上可能超时（过紧）。L135 `assertTrue(storage.keys.flatMap { storage.getCachedSpans(it) }.all { it.file?.isFile == true })`
  是前置证据。`regressionCacheApplication`（夹具 L52-55）用 mockk 提供 `cacheDir`。

#### 75. `core/webdav/src/test/kotlin/voice/core/webdav/WebDavSourceRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**WD-T03**、**WD-T04**、**WD-T07**
- **审查结论**：**真实断言**
- **具体依据**：
  - WD-T03（L46-71）：L51-54 注入 `decrypt` 恒返回 null 的 `WebDavSecrets`；L57 断言 `undecryptableServerIds()` 含该 server；
    L59-65 `runCatching { provider.books().first() }` → 成功则断言返回的是**记住的 urls**（不是空），
    失败则断言 `WebDavException.Auth`（**不得**静默变成空书源）；L66 断言 `lastExpandedUrls` 未被清空；
    L67 `assertEquals(0, fixture.server.requestCount)`（无凭据不得发请求）。
  - WD-T04（L74-82）：L77 返回 207 内含 503，L80 `assertEquals(remembered, books.map { it.uri.toString() })`，
    L81 断言记忆的展开记录未被覆盖。
  - WD-T07（L85-143）：L130-137 真实 `library.saveServer(baseUrl = newBase, ...)`；L138 `assertEquals(listOf(oldBase to newBase), migratedPrefixes)`；
    L139-141 服务器返回包含 `removed/` 的列表，L141 `assertEquals(listOf("$newBase/kept/"), books.map { it.uri.toString() })`
    ——断言**排除列表已随地址迁移**（`removed` 重新出现的问题）；L142 `assertEquals(listOf("$newBase/removed"), ...excludedUrls)`。
- **限制**：L59-65 的 `runCatching` + 双分支（成功/`Auth` 失败都算通过）是**双结果 oracle**。
  这里两个分支都被明确断言（成功必须返回 remembered，失败必须是 `Auth`），语义上可接受，
  但它允许"实现选择抛 Auth"或"实现选择返回 remembered"两种不同契约——**契约本身没有被钉死**。
  严格说这是"允许两种实现都通过"，属于轻度放宽。另外 L92-110 的 `RemoteUrlMigration` 是**测试内实现**的替身
  （L94-110），其 `commit` 直接调 `migrate`（L98）——这个替身把"提交即迁移"简化了，与真实
  `RemoteUrlMigrationImpl` 的三段式协议（commit → resume → acknowledge）不同，故 WD-T07 只验证 Library 侧编排。

#### 76. `core/webdav/src/test/kotlin/voice/core/webdav/WebDavTransportRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**WD-T01**、**WD-T04**、**WD-T05**
- **审查结论**：**假绿风险**
- **具体依据（风险点）**：L76-80：
  ```
  try {
    client.newCall(request).execute().use { it.body.string() }
  } catch (_: IOException) {
    // Rejecting an out-of-scope redirect is also a safe result.
  }
  ```
  **空 `catch` 把请求结果整个吞掉**：无论重定向被拒绝、被接受、还是请求压根失败，都不参与判定。
  该用例的真正断言只有 L81-85（`assertEquals(1, fixture.server.requestCount)` +
  `assertTrue(foreignAuthorizations.none { it.isNotEmpty() })`）。
  这确实是 WD-T01 的**安全属性**（凭据没泄漏给外部 origin），所以不是完全无效；
  但它**无法区分**"实现正确地拒绝了跨域重定向"与"实现把请求发到别处/直接失败而恰好没带凭据"。
  更具体地说：若实现改成"跨域重定向时丢弃 Authorization 但仍跟随"，本用例**照样绿**（凭据没泄漏，
  请求数仍是 1）——而 WD-T01 的修复语义是"跨域重定向后的 Digest 挑战不得取得原服务器的认证响应"，
  该语义**未被断言**（`foreignAuthorizations` 只看是否为空，不看是否发生过 Digest 挑战/响应）。
- **限制**：本文件其余是**强真实证据**：
  L92-114 `sameOriginDigestStillAuthenticates`：L98-105 真实 401 + Digest 挑战，
  L108-113 断言 200 且响应体 `"same-origin"` 且 `authorizations.any { it.startsWith("Digest ") }`
  ——这是 WD-T01 的**正向对照**（同源必须能 Digest 认证），强；
  L117-123 WD-T04：`assertFails("A 207 containing a 503 ... must fail")`（真实 MockWebServer）；
  L126-132 反向：成功空目录仍是合法空列表；
  L135-153 WD-T05：**错误 Content-Range**（`bytes 0-9/56` 但请求 position=40）必须抛 `IOException` **且**
  `storage.getCachedBytes(url, 40, 10) == 0L`（**断言错误区间没有进入持久缓存**，这是效果级断言）；
  L156-166 正确区间返回请求字节 + L165 断言线上 `Range` 头；L169-191 七种非法 Content-Range 逐一必须抛 `IOException`；
  L194-199 未知总长（`bytes 40-49/*`）合法；L202-208 服务器忽略 Range 时正确跳过偏移。
  **结论：WD-T04/WD-T05 真实；WD-T01 的跨域用例（L51-89）因空 catch 而是假绿。**

#### 77. `core/webdav/src/test/kotlin/voice/core/webdav/WebDavLibraryCrossOwnerRegressionTest.kt`
- **初始状态**：新增
- **对应发现项**：**BSH-02**
- **审查结论**：**真实断言**
- **具体依据**：L236-247 构造**真实** `WebDavLibrary`（servers/sources/currentBook 是 `MemoryDataStore`，
  `client`/`resolver`/`playbackCache` 是替身）；L273-299 `RecordingMigration` 是**测试内**协议替身
  （L282-296 记录 commit/resume/acknowledge 并维护 intents）；
  L139-147 `verifyRejected`：L142 执行真实 `library.saveServer(...)`，L144 `assertRejection(failure)`，
  L145 `assertNoMigrationStages()`（L260-265：commits/resumes/acknowledgements 全空 + `verify(exactly = 0) { playbackCache.removeByPrefix(any()) }`），
  L146 `assertEquals(before, fixture.snapshot())` 对**服务器/书源/当前书/pending** 四类状态整体比对；
  L180-204 `assertSuccessfulRootChange` 断言只有被选 owner 的配置与注册改变（L188-196 整体状态比对），
  L197-202 断言 commit/resume/acknowledge 各一次且参数正确，L203 `verify(exactly = 1) { playbackCache.removeByPrefix(committed.oldPrefix) }`；
  13 个用例覆盖相等根、祖先/后代、跨 server、邻居前缀（L77-85、L87-96）、不相关 pending 不阻塞（L98-108）、
  非 URL 字段仍可改（L110-123）、新建重叠 server 被拒（L125-137）。
- **限制**：**`assertRejection`（L149-155）是析取断言**：`failure is IllegalArgumentException || failure is IllegalStateException`
  ——接受两类异常。这是有意放宽（L152-154 注释："必须是刻意的状态/参数拒绝，而不是夹具或传输失败"），
  配合 L145-146 的"零迁移阶段 + 状态不变"，安全性足够；但严格说它不钉死具体异常类型。
  `RecordingMigration`（L273-299）是测试内实现，且 L298 `migrate` 直接 `error(...)`
  ——所以"legacy 迁移"路径不在本文件覆盖内。

#### 78. `core/webdav/src/test/kotlin/voice/core/webdav/WebDavBackupDeleteTest.kt`
- **初始状态**：**修改**（23335 → 25775 字节）
- **对应发现项**：**BAK-01** 相邻（清理必须绑定已确认的普通文件）
- **审查结论**：**真实断言**
- **具体依据**：本次修改引入"删除必须带 If-Match 实体标签"的完整证据链（diff L7、L15-16、L24-29、L33-68、L244）：
  - L47 `deletionCondition = WebDavWriteCondition.MatchingEntityTag("\"listed-revision\"")`；
  - L81-83 断言两次 delete 都带该 condition；
  - **新增** L88-96 `unknown resource type cannot authorize a deletion even with a strong entity tag`
    （L89 `isRegularFile = false`，L93-95 断言 failed + 零删除）；
  - **新增** L99-109 `missing weak or malformed entity tags retain the selected ordinary file`
    （L100 五种 tag：null / "" / `W/"revision"` / `*` / 畸形引号，逐一断言 failed 且零删除）；
  - **新增** L112-122 `entity tag mismatch reports the selected file as failed without a retry`
    （L114 让 delete 抛 412，L118-121 断言 failed、零 deleted、**只调用 1 次**）；
  - L410-430 `real transport ...` 用**真实 `WebDavClient` + MockWebServer**：L419-423 断言 PROPFIND 的方法/路径/Depth/Cache-Control，
    L424-428 断言 DELETE 的方法/路径/Cache-Control/**`If-Match` 头等于 deletionCondition.value`**；
  - L560-562 `listing()` 现在返回带 `<d:getetag>&quot;listed-revision&quot;</d:getetag>` 的真实 207。
- **限制**：`client` 是 `mockk`（L59-61），所以大部分用例是**调用级**断言（`coVerify`）；
  但 L410-533 的 5 个用例用真实 `WebDavClient()` + MockWebServer，是**线上头/字节**级证据，
  覆盖了 If-Match、重定向拒绝、207 失败、缓存失效。L566 `takeRequest(5, TimeUnit.SECONDS)` 5 秒真实超时。

#### 79. `core/webdav/src/test/kotlin/voice/core/webdav/WebDavBackupServiceTest.kt`
- **初始状态**：**修改**（42558 → 47698 字节）
- **对应发现项**：**BAK-02**、**BAK-03**（多身份映射冲突、单书恢复分两次提交）
- **审查结论**：**真实断言**
- **具体依据**：本次修改是本组最有价值的增强——把 oracle 从"调用次数"升级为"实际提交的内容"：
  - L130-134 `restoreBook` 的桩现在**真正执行 transform 并把结果记入 `restoredContents`**
    （`restoredContents += update(repository.all().single { it.id == id }.content)`）；
  - L1010-1013 新增 `assertRestoredPosition(id, chapter, position, count)`：
    `coVerify(exactly = count) { repository.restoreBook(id, any()) }` **并且**
    `assertEquals(List(count) { chapter to position }, restoredContents.filter { it.id == id }.map { it.currentChapter to it.positionInChapter })`
    ——**同时断言调用次数与恢复后的实际 chapter/position**，这是从假绿风险（旧版只 `coVerify { updatePlaybackPosition(...) }`）到真实效果的实质改进；
  - L572-590 `exact identity is reserved before fallback regardless of backup order`：
    L581 两种备份顺序都跑，L584-586 断言 restored/total/warnings，L588 `assertRestoredPosition(..., count = 2)`，
    L589 `assertTrue(restoredContents.all { it.playbackSpeed == 1.25f })`（**断言未被 fallback 条目的 1.75f 污染**）
    ——直接命中 BAK-02"后写入条目覆盖前一个"；
  - L593-606 `competing inferred identities cannot choose one local book by backup order`：两种顺序都断言 `restored == 0` 且 `restoreBook` 零调用；
  - L609-624 `same metadata does not prevent two distinct exact identities from restoring`：断言两条都恢复且各自位置正确；
  - L627-642 `selected exact restore ignores an unselected competing fallback`；
  - L645-676 `restore commits position settings and original played time in one repository operation`（**BAK-03**）：
    L660-672 用**整体 `BookContent` 比对**断言一次操作内 position/lastPlayedAt/playbackSpeed/skipSilence/skipIntro/skipOutro/gain 全部到位，
    L673-675 断言 `restoreBook` 恰好 1 次、`updateBook` 0 次、`updatePlaybackPosition` 0 次
    ——**直接证明"单书恢复不再分两次提交"**。
- **限制**：`repository` 是 `mockk`（L56），`restoredContents` 记录的是**传给 transform 的输入经 transform 后的结果**，
  不是真实 Room 落盘（真实落盘由 #15 `RemoteUrlMigrationDurableRegressionTest` 等覆盖）。
  L77-119 的 `Dispatcher` 手写 MockWebServer 行为（含 ETag/If/Overwrite 语义），是**测试内服务器模型**——
  这属于构造真实 HTTP 语义的必要替身，但它对"服务器严格按 RFC 处理 If 头"的假设无法自证。
  L102-106 的 MOVE `If` 条件比对是字符串拼接，与生产 `WebDavBackupService` 生成的格式耦合。

---

## 4. 时间相关脆弱点汇总（真实时间 / 墙钟 / 进程全局状态）

任务要求特别标出"依赖 1 分钟 runTest 超时、真实时间、墙钟等待"的用例。**core/ 下没有任何显式 `runTest(timeout = 60.seconds)`**，
但**绝大多数测试未声明 timeout，因此继承 `runTest` 的默认 60 秒上限**。显式声明的 timeout 分布如下：

| 显式 timeout | 文件 | 用例数 |
|---|---|---|
| `30.seconds` | `RemoteUrlMigrationDurableRegressionTest.kt` | 9 |
| `20.seconds` | `LegacyStateUpgradeRegressionTest.kt`、`RemoteMigrationUpgradeRegressionTest.kt` | 2 + 3 |
| `10.seconds` | `BookContentConcurrencyRegressionTest`、`BookRepositoryObservationRegressionTest`、`BookRepositorySubscriptionWindowRegressionTest`、`BookmarkIdentityRegressionTest`、`DataStoreCorruptionRegressionTest` | 1 + 2 + 8 + 4 + 4 |

**墙钟等待（`Thread.sleep` / `TimeSource.Monotonic` / `CountDownLatch` / `withTimeout(真实)` / `delay` 轮询）清单：**

| 文件 | 行号 | 形态 | 风险方向 |
|---|---|---|---|
| `OnlineBookCacheManagerTest.kt` | L397-406、L409-418 | 15s 墙钟 + `Thread.sleep(25)` | 慢机超时 → 过紧变红 |
| `OnlinePlaybackCatalogTest.kt` | L571-582 | 5s 墙钟 + `Thread.sleep(10)` | 同上 |
| `OnlineRegressionFixture.kt` | L124-131 | 5s 墙钟 + `delay(5)`（IO 上） | 同上；且是 4 个测试的共用屏障 |
| `PlaybackPausedOnlineRegressionTest.kt` | L192-200 | 5s 墙钟 + `Thread.sleep(5)` + `mainLooper.idle()` | 同上 |
| `PlaybackPrefetchRegressionTest.kt` | L59-61、L71-73、L121、L134、L188 | 2s / 5s latch，10s watchdog | 慢机误红；watchdog 触发会掩盖真实问题 |
| `WebDavCancellationRegressionTest.kt` | L110、L126-127、L148、L157、L202 | 100ms / 1500ms / 5s / 20s | 慢机误红；100ms 尤其紧 |
| `WebDavPlaybackCacheRegressionTest.kt` | L57-59、L79-81 | 5s 墙钟轮询 `cacheSpace` | 慢机误红 |
| `CoverExtractorCancellationRegressionTest.kt` | L95、L103、L111、L123、L205、L209、L216 | 5s latch / `join(5000)` | 慢机误红 |
| `PlaybackServiceReleaseMechanismTest.kt` | L52、L56、L58、L64 | 2s latch | 慢机误红 |
| `OnlineNetworkRegressionTest.kt` | L131、L143-144、L148、L157、L170、L172、L177 | 真实 15s 服务器延迟 + 1.5s/3s 超时 | 慢机误红；回归时每例耗 15s |
| `OnlineCacheLifecycleRegressionTest.kt` | L94、L127 | 断言 `scheduler.currentTime == 0L`（虚拟时钟） | **慢机/负载下真实 IO 期间虚拟时钟可能推进 → 误红** |
| `ScannerIoCancellationRegressionTest.kt` | L52 | 1s `withTimeoutOrNull` | 极端卡顿误红 |
| `UpdateNotifierCacheTest.kt` | L116、L62 | **真实 `System.currentTimeMillis()` 算日界** | **跨 UTC 日界时 `exactly = 1` 变 0/2 → 偶发变红** |
| `AutoEnableSleepTimerZoneRegressionTest.kt` | L48、L79、L147-155 | **`TimeZone.setDefault` 进程全局改写** | 并行/中断时污染其它测试 |
| `MediaScannerTest.kt`、`MediaScannerConcurrencyRegressionTest.kt` | 无显式 timeout | 默认 60s，内部真实 Room + `Dispatchers.Default/IO` | 慢机撞 60s |
| `JdrDirectoryBudgetRegressionTest.kt` | L23、L36-39 | 内存构造 33 MiB / 36 MiB 载荷 | 低内存环境 OOM（非逻辑） |

**结论**：core/ 的时间脆弱点主要方向是**"过紧"（慢机误红）**，而不是"允许超时当通过"。
唯一明确"超时即通过"的结构在本报告里被计为假绿的是 `TianyiDriveListingRegressionTest.kt` L86 的
`catch { return@runBlocking }`（异常路径放行，非超时放行）。

---

## 5. 自证风险专项（4 个）

| 文件 | 自证机制 | 生产对应实现 | 若生产写错会不会红 |
|---|---|---|---|
| `RemoteUrlMigrationCrossOwnerRegressionTest.kt` | L144-164 `move()` 用 `newRoot + value.removePrefix(oldRoot)` 重算期望 Room 状态 | `RemoteUrlMigrationImpl.kt` L298-309 | **不会**（同源同错；斜杠边界丢失会一起丢） |
| `RemoteUrlMigrationDurableRegressionTest.kt` | L410-417 `moved()` 同上 | 同上 | **不会**（同上） |
| `CoverFailureRegressionTest.kt` | L183-196 自算 v1 no-art marker 摘要（无 `embedded-cover-v2|` 前缀）；唯一"未生效"断言是 L207 `openAttempts == 1` | `CoverScanner.kt` L243-257（已加 v2 前缀） | **不会**（v1 格式记错则 marker 从未被读过，L207 仍成立；删掉 L196 建 marker 那行断言也不变） |
| `SandboxHttpWireRegressionTest.kt` | L148-165 测试自带"按分号切、取第一个 `session=`"的消费者模型 | `SandboxHttp.kt`（桥接序列化） | **不会**（只要桥接输出仍能被该解析器切出 token） |

**唯一的非自证补偿**：`RemoteUrlMigrationShelfRegressionTest.kt` L89-106 用**字面量期望集合**
（`(listOf(NEW, "$NEW/book") + untouched).toSet()`，其中 `untouched` 含 `"${OLD}2/book"`、
`http://` 变体与 `file:///books/book`）覆盖了邻居前缀与 scheme 边界，
是本仓该语义唯一独立于生产实现的 oracle。若要闭环 BSH-02，应以它为准，而不是以两个 `move()/moved()` 为准。

---

## 5.1 夹具替身边界导致的"证据范围窄"（不计入四类结论，但引用时必须知道）

以下几处**断言本身真实**，但被测组件被 mockk 替换，因此它们只能支持"编排层"结论，不能支持"行为层"结论。
这些不是假绿（断言确实会红），而是**容易被过度引用**：

| 文件 | 被替换的组件 | 行号 | 因此不能证明 |
|---|---|---|---|
| `PlaybackPrefetchRegressionTest.kt` | `WebDavPlaybackCache`（`cacheOrNull()`/`settings()` 桩为常量） | L94-97 | "关闭预取会真的 release `SimpleCache` 并停止写盘"——该层需 `WebDavPlaybackCacheRegressionTest.kt` L46-95 |
| `ScannerSharedGateRegressionTest.kt` | `MediaScanner`、`CoverScanner`、`AudiobooksFolders`、`BookRepository` 全为 mockk | L158-159、L176-179、L183-185 | 任何"扫描正确性/封面正确性"结论；本文件只证明 `MediaScanTrigger` 状态机 |
| `ScannerRegistrationRegressionTest.kt` | `WebDavLibrary`（`withStableLibrary` 桩为直接 invoke） | L104-108 | "扫描期间稳定库互斥"的并发面（SCN-04 主体仍由真实 Room 断言支撑） |
| `PlaybackSessionRegressionTest.kt` | `MediaItemProvider` 用 6 个 relaxed mock 构造 | L102、L159 | L133/L139 的期望值来自被测同一 provider（两侧可能同时为空却相等）；L140 的 `setMediaItems` 计数是独立证据 |
| `OnlinePlaybackCatalogTest.kt` | `THIRD_PARTY_SOURCE` 与 `SOURCE` 常量同值 `"A"` | L585-587 | 任何"跨源隔离"结论（该语义由 L169-181 单独覆盖） |

---

## 6. 假绿风险专项（4 个）

| 文件 | 放宽形式 | 行号 | 后果 |
|---|---|---|---|
| `ExtensionCorruptRegistryRecoveryRegressionTest.kt` | `if (read.isSuccess) assertTrue(...isEmpty())`；`observeRead` 把异常收进 `Result`；`assertPreserved` 要求 pending 必须存在且不变 | L69-71、L87-92、L94-105 | "控制组"在读取成功与失败两种结果下都通过；`assertPreserved` 偏向"实现什么都不做" |
| `TianyiDriveListingRegressionTest.kt` | `catch (CloudDriveRequestException) { assertFalse(retryable); return@runBlocking }` | L82-88（关键 L86） | 抛出**任意**非 retryable 异常即通过；无法区分"正确的显式拒绝"与"无关 bug 导致报错" |
| `SafFailureRegressionTest.kt` | `assertTrue(result.isFailure \|\| file.error != null)`；`assertTrue(initial.isFailure \|\| !initial.getOrThrow())` | L36-39、L50、L58 | `failChildren`/`failMetadata`/`recoveredMetadata` 三个用例接受较弱的实现（把失败静默成 `false` 也能过）；同文件 L66-99 两个用例不受影响 |
| `WebDavTransportRegressionTest.kt` | `catch (_: IOException) { }` 空 catch 吞掉请求结果 | L76-80 | 跨域重定向用例只断言"外部 origin 没收到非空 Authorization"，不区分"正确拒绝"与"请求失败/被丢弃"；同文件 WD-T04/WD-T05 用例不受影响 |

---

## 7. 无法判定 / 未覆盖清单

**无法判定（4 个夹具）**：`DataRegressionEnvironment.kt`、`RoomMigrationFixtures.kt`、
`OnlineRegressionFixture.kt`、`WebDavRegressionFixtures.kt`
—— 均不含 `@Test`/`assert*`，其真实性由使用它们的测试承担；本报告已在相关测试条目里说明其边界。

**本报告无法判定的具体问题（需运行或需额外证据）**：

1. `RoomMigrationFixtures.kt` L133-170 手写的 v32/v34 schema DDL 与**真实历史版本**是否逐列一致——静态无法确认。
   若不一致，`HistoricalMigrationPathRegressionTest` 打开的是"像 v32 的库"，DATA-04 证据力被削弱。
2. `OnlineRegressionFixture.kt` L134-144 反射读 `persistedPositions` 的语义是否与生产"已提交"完全等价——
   只能确认它是编排屏障，不能确认屏障时机正确。
3. `ExtensionStartupRecoveryTest.kt` 的 `mockkStatic("kotlin.io.FilesKt__UtilsKt")`（L256-266）
   在真实 JVM 上对 `deleteRecursively` 的拦截是否与生产调用点完全一致——需运行验证。
4. `PlaybackServiceReleaseMechanismTest.kt` 用自建 `ImmediateSingleThreadDispatcher`（L150-191）模拟主线程，
   **不能**代表真实 Android main looper 的死锁特性；PB-01 的真实结论仍需设备/真机。
5. `MediaScannerTest.kt` L597-607 `FailingSubtreeDocumentFile` 通过 `error` 字段注入失败，
   而生产 L112 也读 `error` 字段——这是"注入点与读取点同源"，若生产改用别的失败通道会假绿；静态无法排除。
6. 所有 `mockk` 替身的返回值是否与真实组件一致（尤其 `MediaItemProvider(mockk(), ...)` 6 个 relaxed mock，
   见 `PlaybackSessionRegressionTest.kt` L102/L159、`PlaybackPausedOnlineRegressionTest.kt` L162）
   ——只能确认"若返回空则断言会红"，不能确认"返回的默认值不会恰好凑出正确结果"。
7. 本报告**没有**评估测试是否被 Gradle 实际发现/执行（无 `@Ignore`、无 sourceSet 排除、无 runner 配置核对），
   也没有核对 XML/JUnit 产物；这些属于执行面，超出静态审查。

---

## 8. 与 94 项发现的关系（明确不外推）

- 本报告只回答"core/ 下每个变化的测试文件，其 oracle 在**代码层面**是否真实、是否自证、是否可能假绿"。
- **不代表**任何发现项已闭环，**不代表**任何测试当前通过，**不代表** 94 项已验证。
- 发现项 → 测试文件的映射取自 `docs/validation-2026-12-07/matrix.json` 中的字符串引用（`baselineDeviceCases` /
  `regression` / `limits` 等字段），属于**声明式对应**；本报告已逐条核对"该测试是否真的能证明该项"，并在
  "限制"里写明缺什么。若某项只能被"部分证明"或"需要另一文件配合"，已在该条目显式指出。
- 已知与矩阵 status 一致的两处未决：
  - **CLOUD-02**（status `fixed_array_device_regression_protocol_probe_unconfirmed`）↔
    `TianyiDriveListingRegressionTest.kt` 的假绿用例，二者指向同一个"协议探针未确认"。
  - **BSH-02**（status `round7_new_defect_confirmed_fix_regression_pending`）↔
    两个 `RemoteUrlMigration*RegressionTest` 的自证风险，二者指向同一处"前缀改写缺独立 oracle"。
- `ScannerSharedGateRegressionTest.kt` L51 仍留 `/** Draft: ... after review. */` 注释，
  建议在后续轮次单列跟进（本轮只记录，不修改）。

---

## 9. 审查方法可复现性说明

- 基线比对：Python `zipfile` 逐成员读取 + `hashlib.sha256`，与当前工作区逐文件 SHA-256 比较（不依赖 mtime/size）。
- 全文实读：79 个文件均用 `read` 工具逐行读取（非 `cat`/`sed`/`head`/`tail`）。
- 13 个修改文件另生成 `difflib.unified_diff`（基线 vs 当前）逐条比对，确保"新增断言"与"既有断言"区分开。
- 生产实现核对：仅**读取**相关生产文件（`RemoteUrlMigrationImpl.kt`、`CoverScanner.kt`、`CoverSaver.kt`、
  `BookContentRepoImpl.kt`、`BookRepositoryImpl.kt`、`MediaScanner.kt`、`TianyiDriveProvider.kt`、
  `WebDavBackupService.kt`、`WebDavClient.kt`、`WebDavWriteCondition.kt`、`OnlineChapterFileCache.kt`、
  `OnlineBookCacheManager.kt`、`DurationInconsistenciesUpdater.kt` 等）以判断 oracle 是否与实现同源。
- **未运行**：Gradle、ADB、formatter、任何测试、任何设备操作。**未修改**任何已有文件。
  本次仅新增本报告与配套 `inventory.json` 两个文件。
