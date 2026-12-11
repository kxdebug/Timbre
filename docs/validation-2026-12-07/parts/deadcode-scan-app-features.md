# 死代码 / 无效代码 / 臃肿代码扫描 — `app/` + `features/` + `navigation/`（Round 8 补扫）

- 扫描日期：2026-12-08
- 范围：`app/`、`features/`、`navigation/` 下全部 `src/main` 生产 Kotlin 源码（`*/src/main/**/*.kt`）
- 性质：**纯静态只读扫描**。**未运行 Gradle、未运行 ADB、未运行任何测试、未编译、未修改任何既有文件。**
- 前置：`docs/validation-2026-12-07/parts/unmodified-source-audit-round8-b.md`（下称"前报告"）§5 的 13 个死代码候选。
- 本报告两节：**§A 复核已知 13 项**（不重复报告，只给复核结论）/ **§B 新发现**（前报告未覆盖文件中的新候选）。

---

## 0. 方法与统计口径

### 0.1 静态扫描，未构建

**本报告的全部结论来自文本级静态分析，未经过任何编译、构建、单测或设备运行。** 因此：

- 所有"命中数"是**全仓 `.kt` 文本词边界命中数**（含 `app/`、`features/`、`navigation/`、`core/`、`samples/` 下 `src/main`、`src/test`、`src/androidTest`），不含反射、Metro 生成代码、资源 XML 间接引用、`@Preview` 的 IDE 侧调用。
- "命中数 = 1（仅定义行）"是**强候选**，不是证明。见 §C 的"不能仅凭 grep 判死"清单。
- 每个候选都单独标注了**可否删除**与**风险依据**，未通过风险校验的一律降级为"仅记录"。

### 0.2 文件全集与变更比对

用 Python `zipfile` 逐字节比对 `.device-validation/review-fixes-20261207/workspace-baseline.zip` 与当前工作区：

| 项 | 数量 |
| --- | --- |
| `app/` + `features/` 的 `src/main` Kotlin 候选 | 215 |
| `navigation/` 的 `src/main` Kotlin 候选 | 6 |
| 合计候选 | 221 |
| **逐字节未变**（`app/`+`features/`） | **186** |
| **逐字节未变**（`navigation/`） | **6** |
| 已变化（排除） | 29 |
| 工作区新增（基线无） | 1（`features/bookOverview/.../search/OnlineShelfRemoval.kt`） |
| 基线有但工作区缺失 | 0 |
| 当前工作区生产 Kotlin 总数 | 222 |

### 0.3 未覆盖集合的修正

前报告口径是"188 未变 / 66 已读 / 122 未覆盖"。本次逐字节复核发现两处差异，**必须修正**：

1. 未变总数实为 **186**（`app/`+`features/`）+ 6（`navigation/`）= 192，前报告的 188 只算 `app/`+`features/` 且基线快照略有漂移。
2. **前报告已读的 66 个文件里，有 2 个当前已经变化**：
   - `features/cover/.../SelectCoverFromInternet.kt`
   - `features/cover/.../SelectCoverFromInternetViewModel.kt`

   前报告 §5 的 B-01、B-02 两项死代码候选正落在这两个文件上。**这两项现在不是"未变源码里的问题"，而是"已被修复/已变化"**，见 §A。

| 本次统计口径 | 数量 |
| --- | --- |
| `app/`+`features/` 未变 | 186 |
| 前报告已读且**仍未变** | 64 |
| **`app/`+`features/` 未覆盖（本次新扫）** | **122** |
| `navigation/` 未变（前报告完全未覆盖，本次新扫） | **6** |
| **本次新扫未变文件合计** | **128** |
| 新扫未变文件总行数 | 13,785 |

本次对 128 个文件做了**全文机器扫描 + 重点文件人工通读**（全文通读 41 个，其余靠脚本规则覆盖），不是抽样。

### 0.4 三类标注定义

| 类别 | 判据 |
| --- | --- |
| **死代码** | 无调用方成员、未使用 import、恒真恒假分支、未使用参数、孤儿字符串资源、无调用方的 Composable |
| **无效代码** | 永不生效判断、被覆盖赋值、空 catch、丢弃返回值且无副作用、逐字相同的重复分支、不可达 `catch` |
| **臃肿代码** | 重复实现、>80 行函数（给实际行数）、>4 层嵌套、复制粘贴段落、重复 Screen 骨架 |

---

## §A 复核已知 13 项（前报告 §5）

复核方式：对每一项重新执行全仓词边界检索 + 重读当前源码 + 逐字节确认其所在文件是否仍与基线一致。

### A.1 复核结论总表（前报告 §5 台账的 13 条）

> 口径说明：前报告 §5 的台账是"10 行 / 13 条"（见前报告 §7 与 ledger.json 的 `dead_code_candidates` 数组，长度恰为 13）。下表**严格按这 13 条**逐条复核，不混入前报告 §3 的缺陷清单。

| # | 台账条目 | 文件:行 | 复核结论 | 依据（当前实测） |
| --- | --- | --- | --- | --- |
| 1 | `StringsRParameter` 未使用 import 别名 | `features/bookOverview/.../views/BookOverview.kt:104` | **仍成立** | 词边界计数 = **1**（仅 import 行自身），非 import 行引用 **0** |
| 2 | `StringsRParameterProvider` 未使用 import 别名 | `features/bookOverview/.../views/BookOverview.kt:105` | **仍成立** | 词边界计数 = **1**（仅 import 行自身），非 import 行引用 **0** |
| 3 | `author == null` 恒假分支 + 死字符串 | `features/cover/.../SelectCoverFromInternetViewModel.kt:55` | **已失效（代码已变，已修复）** | 当前 `:48` 为 `content?.author ?: ""`（非空），`:54` 改为 `loaded.author.isEmpty()`；`author` 类型收窄为非空 `String`（`:137`）；`cover_search_query_without_author` 现为**活字符串**。文件 CHANGED。详见 §A.2 |
| 4 | `catch (OnlineSourceException)` 重复分支 | `features/settings/.../SettingsViewModel.kt:250` | **仍成立** | `:250` 与 `:252` `catch (e: Exception)` 体逐字相同（均 `verifyErrorText(needBaseUrl=false, invalidUrl=false)`）；`:244` `verify(...).let { }` 丢弃返回值 |
| 5 | `registeredClasses()` 仅测试使用 | `app/.../navigation/NavEntryResolver.kt:15` | **仍成立** | 生产命中 **1**（`:15` 定义本身）；唯一调用方 `app/src/test/.../NavEntryResolverTest.kt:46` |
| 6 | `installTime` 生产零消费 | `app/.../misc/AppInfoProviderImpl.kt:16` | **仍成立** | 全仓 `installTime` 5 处：`:16`（定义）、`core/common/AppInfoProvider.kt:12`（接口）、3 处测试 fake。**生产消费方 0** |
| 7 | `SnackbarHostState` / `SnackbarHost` 死脚手架 | `features/bookmark/.../BookmarkScreen.kt:108`、`:113` | **仍成立** | `:108` `remember { SnackbarHostState() }`、`:113` `SnackbarHost(hostState=...)`；本文件 `showSnackbar` 命中 **0** |
| 8 | 在线源设置 5 方法 + 2 对话框（有意休眠） | `features/settings/.../SettingsViewModel.kt:192-234`、`views/Settings.kt:419-442` | **仍成立** | `showOnlineSource` 全仓 4 处命中且恒 `false`：`SettingsViewState.kt:25`（默认 false）、`SettingsViewModel.kt:126`（硬编码 false）、`Settings.kt:153`、`:177`（两处 gate）。注释仍为"flip this to true to bring the row back" |
| 9 | `catch (CancellationException)` 不可达 | `features/webdav/.../WebDavBackupViewModel.kt:565` | **仍成立** | `:565-567` 存在；全文件 `scope.cancel` 命中 **0**（scope 在 `:181` 创建后永不取消），无任何取消点 → 该分支不可达。同文件共 **14** 处 `catch (e: CancellationException)`（`:292/:345/:414/:505/:565/:603/:647/:747/...`）同因不可达 |
| 10 | `autoAllBooksChanged` 无 UI 调用方 | `features/webdav/.../WebDavBackupViewModel.kt:1008` | **仍成立** | 生产命中 **1**（定义本身）；`WebDavAutoBackupSettings.kt` 只用 `autoBooksChanged`（`:69`）与 `autoLabelChanged`（`:146`） |
| 11 | `autoBookChanged` 无 UI 调用方 | `features/webdav/.../WebDavBackupViewModel.kt:1014` | **仍成立** | 生产命中 **1**（定义本身） |
| 12 | `autoSelectAllBooks` 无 UI 调用方 | `features/webdav/.../WebDavBackupViewModel.kt:1021` | **仍成立** | 生产命中 **1**（定义本身） |
| 13 | `autoClearBooks` 无 UI 调用方 | `features/webdav/.../WebDavBackupViewModel.kt:1022` | **仍成立** | 生产命中 **1**（定义本身） |

**汇总：前报告 §5 台账的 13 条中，12 条仍然成立，1 条（第 3 条，即 B-02）因源码已变化而失效。**

> **口径边界**：前报告 §3 的缺陷项（B-01、B-03、B-04、B-05、B-12、B-14、B-16 等）**不属于**这 13 条台账，本表不计入。其中 **B-01 也已失效**（见 §A.3），其余 §3 缺陷项的复核另见 §A.4。

### A.2 失效项 B-02 的详细复核

B-02 是 §5 中唯一失效项，且是 §5 里**唯一一条 P1 级死代码**，其失效必须给出可复核证据，否则会误导后续修复。

基线 `SelectCoverFromInternetViewModel.kt`：

```kotlin
:51  bookNameWithAuthor ?: return ViewState.Loading("")
:53  var query: String by remember(bookNameWithAuthor) {
:54    val query = bookNameWithAuthor?.let { bookNameWithAuthor ->
:55      if (bookNameWithAuthor.author == null) {          // 恒假
:56        context.getString(StringsR.string.cover_search_query_without_author, ...)
...
:139   val author: String?,                                // 可空
```

当前工作区：

```kotlin
:51  val loaded = bookNameWithAuthor ?: return ViewState.Loading("")
:53  var query: String by remember(loaded) {
:54    val query = if (loaded.author.isEmpty()) {           // 语义正确：空作者
:55      context.getString(StringsR.string.cover_search_query_without_author, loaded.bookName)
...
:137   val author: String,                                  // 非空
```

结论：恒假分支被改写为 `isEmpty()` 判断，`author` 类型收窄为非空 `String`，`cover_search_query_without_author` 从"孤儿字符串"变为**有效使用**。前报告 §5b 登记的"死代码连带后果"因此**一并失效**。

### A.3 B-01 的复核（属前报告 §3，不属 §5 的 13 个符号）

B-01 是前报告 §3 的 P1 缺陷（"Compose 事件 sink 未 `remember`"），不是死代码台账项，但它所在文件与 B-02 相同，**同样已变化并已修复**，因此一并记录以免后续误读。

基线（`workspace-baseline.zip` 内 `features/cover/.../SelectCoverFromInternet.kt:46`）：

```kotlin
val sink = MutableSharedFlow<SelectCoverFromInternetViewModel.Events>(extraBufferCapacity = 1)
```

当前工作区 `:47`：

```kotlin
val sink = remember { MutableSharedFlow<SelectCoverFromInternetViewModel.Events>(extraBufferCapacity = 1) }
```

文件已加入 `import androidx.compose.runtime.remember`（当前 `:6`）。逐字节比对结果：**CHANGED**。

> **对前报告 §6 限制第 8 条的印证**：前报告已自述"任何以'未变文件'为前提的结论，必须逐条回验其根因文件确实未变"。本次复核发现 B-01、B-02 所在的两个文件在报告写成后都已变化——这是该教训的再次实例，也说明**前报告 §5 的"逐字节未变"前提在报告发布后即已部分失效**。

### A.4 前报告 §3 缺陷项的复核（非死代码，供完整性）

任务要求"复核其中每一条当前是否仍然成立"。前报告 §5 的 13 条已在上表逐条复核；此处补上前报告 §3 的 P1/P2 缺陷项（它们不是死代码台账，但同属"已知项"）。

| 前报告 ID | 符号 | 文件:行 | 复核结论 | 依据（当前实测） |
| --- | --- | --- | --- | --- |
| B-01 | 事件 sink 未 `remember` | `features/cover/.../SelectCoverFromInternet.kt:46`（现 `:47`） | **已失效（已修复）** | 现为 `val sink = remember { MutableSharedFlow<...>(...) }`；已加 `import androidx.compose.runtime.remember`（`:6`）。文件 CHANGED。详见 §A.3 |
| B-03 | `MainScope` 永不取消 + 无 `stop()` | `features/webdav/.../WebDavBackupViewModel.kt:181` | **仍成立** | `:181` `private val scope = MainScope(dispatcherProvider)`；全文 `scope.cancel` / `fun stop` / `fun close` / `work?.cancel` 命中 **0**；`WebDavBackupScreen.kt` 646 行 `DisposableEffect` / `onDispose` 命中 **0** |
| B-04 | `performBackup` 主路径缺 generation 守卫 | `features/webdav/.../WebDavBackupViewModel.kt:553` | **仍成立** | `:553` `backupState.value = when (...)` 无守卫；`:566`、`:569` 均 `if (generation == backupGeneration)`；同文件该守卫命中 6 处（`:417/:493/:501/:508/:566/:569`），独缺主路径 |
| B-05 | `next()` 未 await 持久化就 `setRoot` | `features/onboarding/.../OnboardingCompletionViewModel.kt:20` | **仍成立** | `:21-23` `scope.launch { updateData { true } }` fire-and-forget，`:24` 同步 `navigator.setRoot(...)` |
| B-08 | `!!` 无诊断崩溃 | `app/.../navigation/NavEntryResolver.kt:19` | **仍成立** | `:19` `typedProviders[key::class]!! as NavEntryProvider<Destination.Compose>` |
| B-12 | `FileCoverViewModel.bookId` 只写不重置 + 时序竞态 | `features/bookOverview/.../fileCover/FileCoverViewModel.kt:18`、`:36` | **仍成立** | `:18` `private var bookId: BookId? = null`，`:32` 写入，全文无重置；`:36-38` `onImagePicked` 依赖外部调用顺序 |
| B-14 | `coroutineScope()` 缺 `@SingleIn` | `app/.../di/AndroidModule.kt:26` | **仍成立** | `:26-27` 无 `@SingleIn`；同文件 `:30`、`:42`、`:48` 均有 `@SingleIn(AppScope::class)` |
| B-16 | 在线源设置整簇休眠（INFO） | `features/settings/.../SettingsViewModel.kt:126` | **仍成立** | `showOnlineSource` 全仓 4 处且恒 `false`（同 §A.1 第 8 条） |

**汇总：前报告 §3 的 8 个缺陷项中，7 项仍成立，1 项（B-01）已修复失效。**

> **前报告 §3b 的 3 项超出范围观察（OOS-1/2/3）** 根因在 `app/.../MainActivity.kt`，该文件 CHANGED。本次未重审其运行时行为（只读静态扫描无法验证 `runBlocking`、`onNewIntent`、转场不对称），**保持前报告结论不变**。

---

## §B 新发现（128 个未覆盖未变文件）

以下全部落在**逐字节未变**的 128 个文件内（`app/`+`features/` 122 + `navigation/` 6），不与 §A 重复。

### B.1 死代码

#### N-01【死代码·建议删除】`cloudDriveNames()` 全仓零调用

- **文件**：`features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfCollectionCards.kt:91`
- **代码**：

  ```kotlin
  /** Localized drive names of [providerIds], for matching a search query. */
  @Composable
  internal fun cloudDriveNames(providerIds: Collection<String>): Map<String, String> {
    val names = LinkedHashMap<String, String>()
    for (id in providerIds.distinct()) names[id] = cloudDriveShortName(id)
    return names
  }
  ```
- **全仓检索命中数**：

  | 口径 | 命中 |
  | --- | --- |
  | 生产 `.kt` | **1**（仅 `:91` 定义行） |
  | 测试 `.kt` | **0** |
  | 同文件内调用 | **0** |

- **类型**：死代码 — 无调用方成员（`internal` + `@Composable`，非 public API 契约）
- **可否删除**：**可以**
- **风险依据**：
  - 不是 `public`，不构成对外 API 契约；
  - 无 `@Preview` 引用（同文件另有 6 个 Composable 被 `:326`、`:94`、`:115`、`:209` 等实际调用，唯独本函数无）；
  - 无 Metro 注解（非 `@Provides`/`@ContributesTo`），不会被 DI 生成代码调用；
  - 注释声称用途是"for matching a search query"，但 `BookSearchScreen.kt:301` 直接调 `cloudDriveShortName(folder.providerId)`，从未走这个 Map 版本 —— 属重构残留。

#### N-02【死代码·建议删除】`normalizedShelfCollectionName()` 仅被同文件另一函数使用

- **文件**：`features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionNames.kt:13`
- **全仓检索命中数**：

  | 口径 | 命中 |
  | --- | --- |
  | 生产 `.kt` | **3**（`:13` 定义 + `:14` 自身 + `:19` `isSameShelfCollectionName` 内调用） |
  | 测试 `.kt` | **0** |
  | 本文件外调用 | **0** |

- **类型**：死代码 — 过度暴露的 `internal` 实现细节
- **可否删除**：**仅可降级为 `private`，不建议直接删**
- **风险依据**：`:19` `isSameShelfCollectionName` 确实在用它（`ShelfCollectionsStore.kt` 有 4 处调用），所以函数**逻辑是活的**；问题只在于它被标成 `internal` 而非 `private`，属可见性过宽而非死代码。**结论：仅记录，不建议动**（改成 `private` 需要同文件外无引用这一前提长期成立，收益极低）。

#### N-03【死代码·建议删除】`cloudTileKey()` 仅被同文件扩展属性使用

- **文件**：`features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfTiles.kt:26`
- **全仓检索命中数**：

  | 口径 | 命中 |
  | --- | --- |
  | 生产 `.kt` | **3**（`:26` 定义 + `:31` `tileKey` 扩展内 + `:21` `ShelfTile.Cloud.key` 内） |
  | 测试 `.kt` | **0** |
  | 本文件外调用 | **0** |

- **类型**：死代码 — 同上，可见性过宽
- **可否删除**：**仅可降级为 `private`，不建议直接删**
- **风险依据**：`:21` 与 `:31` 都在用，逻辑活着。`internal` 而非 `private` 属暴露面问题。**仅记录，不建议动。**

#### N-04【死代码·建议删除】`features/cover/.../api/UserAgentFeatureFlagQualifier.kt` 整个文件是重复定义且未被使用

- **文件**：`features/cover/src/main/kotlin/voice/features/cover/api/UserAgentFeatureFlagQualifier.kt:6`
- **代码**：

  ```kotlin
  @Qualifier
  annotation class UserAgentFeatureFlagQualifier
  ```
- **全仓检索命中数**：

  | 口径 | 命中 |
  | --- | --- |
  | 生产 `.kt` | **5** 处，分布在 3 文件 |
  | 其中 `features/cover/.../api/UserAgentFeatureFlagQualifier.kt` | **1**（定义本身） |
  | 其中 `core/featureflag/.../FeatureFlagBindingContainer.kt` | **2**（`:102` 定义 + `:31` 使用） |
  | 其中 `features/cover/.../api/CoverModule.kt` | **2**（`:15` **显式 import `voice.core.featureflag.UserAgentFeatureFlagQualifier`** + `:23` 使用） |
  | 测试 `.kt` | **0** |

- **类型**：死代码 — 重复定义 + 零引用
- **可否删除**：**可以**
- **风险依据（这是本次最需要谨慎的一条，已逐条排查）**：
  - `CoverModule.kt:15` **显式 import 了 core 的版本**，因此 `:23` 的 `@UserAgentFeatureFlagQualifier` 解析到 `core.featureflag`，**不是**本文件；
  - Kotlin 中同包内定义与显式 import 同名时，**显式 import 优先**，所以本文件这个注解在当前代码里**确实一个引用点都没有**；
  - 不是 Metro 的 `@ContributesTo`/`@Provides` 目标（注解类本身不是 DI 参与点）；
  - **风险点**：这是 `@Qualifier` 注解，若将来有人删掉 `CoverModule.kt:15` 的显式 import，本文件会"复活"并静默改变 `:23` 的解析目标（同包优先）——这是一个**隐藏的语义陷阱**，删除反而消除隐患。
  - 建议：删除本文件，**不要**删除 `CoverModule.kt:15` 的 import。

#### N-05【死代码·仅记录不建议动】`MailToContract.createIntent/parseResult` 的未使用参数

- **文件**：`features/review/play/src/main/kotlin/voice/features/review/MailToContract.kt:10`、`:19`
- **证据**：`createIntent` 的 `context` 未使用；`parseResult` 的 `resultCode`、`intent` 未使用（空实现 `{}`）。
- **全仓检索**：`MailToContract` 生产命中 2（`:8` 定义 + `ReviewFeature.kt:85` `rememberLauncherForActivityResult(contract = MailToContract, ...)`），测试 0。
- **类型**：死代码 — 未使用参数
- **可否删除**：**不可以**（参数）
- **风险依据**：这是 `ActivityResultContract<String, Unit>` 的**框架签名强制参数**。`createIntent(context, input)` 与 `parseResult(resultCode, intent)` 的形参由 AndroidX 父类签名决定，**删任何一个都会编译失败**。`parseResult` 空实现也是契约要求（`Unit` 输出无需解析）。**典型的"grep 判死会误杀"项。**

#### N-06【死代码·仅记录不建议动】`SupportListener.close()` 无任何调用方

- **文件**：`features/support/api/src/main/kotlin/voice/features/support/SupportListener.kt:4`；实现 `SupportViewModel.kt:21`；noop 实现 `:10`
- **全仓检索**：

  | 口径 | 命中 |
  | --- | --- |
  | `SupportListener` 生产 | **6**，分布在 3 文件（`SupportListener.kt` ×2、`SupportScreen.kt` ×3、`SupportViewModel.kt` ×1） |
  | `SupportListener.close()` 调用点 | **0**（全仓 `support*.close()` / `listener.close()` 命中均在 `Settings`/WebDAV 测试 fixture，与 support 模块无关） |
  | 测试 | **0** |

- **类型**：死代码 — 接口方法无调用方
- **可否删除**：**不可以**
- **风险依据**：
  - `SupportListener` 是 `features/support/api` 模块的**对外接口**（`api` 后缀模块，语义上就是公开契约），`SupportViewModel` 是它的实现；
  - `SupportScreen.kt` 是 `SupportBackendState.PlayUnavailable` 分支的 UI，且 `Support()` 由 `SupportProvider`（`:238`）经 `NavEntryProvider` 注册 —— **被导航系统发现**；
  - 删接口方法会破坏 `api` 模块的二进制/源码契约，且 `noop()` 与 `SupportViewModel` 两处实现都要改；
  - 更关键：`SupportScreen.kt:63` 的私有 `Support(viewState, listener)` **从未调用 `listener.close()`**（`:79` `PlayUnavailable` 分支是空块 `{}`），说明"关闭"能力是**预留但未接线**，属产品未完成而非死代码。**仅记录。**

#### N-07【死代码·仅记录不建议动】`PlayUnavailable` 分支 UI 为空块

- **文件**：`features/support/api/src/main/kotlin/voice/features/support/SupportScreen.kt:79-80`
- **代码**：

  ```kotlin
  when (viewState.backendState) {
    SupportBackendState.Free -> { DonationContent(listener) }
    SupportBackendState.PlayUnavailable -> {
    }                                    // 空分支：Play 版支持页什么都不渲染
  }
  ```
- **全仓检索**：`PlayUnavailable` 生产 4 处（`SupportBackendState.kt:6` 定义、`SupportScreen.kt:79` 分支、`PlayUnavailableSupportBackend.kt` ×2），测试 4 处（`PlayUnavailableSupportBackendTest.kt`）。
- **类型**：死代码 — 空分支（有效渲染为"空白页"）
- **可否删除**：**不可以**
- **风险依据**：`features/support/play` 变体的 `PlayUnavailableSupportBackend` 是**真实绑定**（`@ContributesBinding(AppScope::class)`），Play 版构建下该分支**一定被走到**。删掉分支会让 `when` 不穷尽而编译失败；改成省略也会因 `sealed` 穷尽性报错。真正的问题是"Play 版支持页是空白"，属产品缺口，非死代码。**仅记录。**

### B.2 无效代码

#### N-08【无效代码·建议删除】`ExtensionsViewModel` 两个未使用 import

- **文件**：`features/extensions/src/main/kotlin/voice/features/extensions/ExtensionsViewModel.kt:7`、`:19`
- **证据**：

  | import | 全仓命中 | 说明 |
  | --- | --- | --- |
  | `:7` `import dev.zacsweers.metro.AppScope` | 全文件 **1**（仅 import 行） | 文件内无 `@ContributesTo(AppScope::class)`、无 `AppScope` 引用 |
  | `:19` `import voice.navigation.Destination` | 全文件 **1**（仅 import 行） | 文件内无 `Destination.` 引用；导航只走 `navigator.goBack()`（`:181`） |

- **类型**：死代码 — 未使用 import
- **可否删除**：**可以**
- **风险依据**：import 不参与 DI 解析（`AppScope` 只作为注解实参出现在 `@ContributesTo(AppScope::class)` 里，而本文件没有该注解）；`Destination` 同理。文件仍有 `import voice.navigation.Navigator`（`:20`）与 `Origin`（`:21`）在用。

#### N-09【无效代码·建议删除】`WebDavBackupScreen.kt` 未使用 import `getValue`

- **文件**：`features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupScreen.kt:30`
- **证据**：全文件 `getValue` 命中 **1**（仅 import 行）；全文 `by` 关键字命中 **0**（该文件 646 行内无任何属性委托）；`mutableStateOf` 命中 0，`collectAsState` 命中 0。
- **类型**：死代码 — 未使用 import
- **可否删除**：**可以**
- **风险依据**：`androidx.compose.runtime.getValue` 只在 `val x by ...` 委托语法中隐式使用。本文件无任何 `by`，因此该 import 纯属残留。同文件 `:29` `Composable`、`:31` `retain` 均有使用。

#### N-10【无效代码·建议删除】`ShelfLibraryContent.kt` 6 个未使用 import

- **文件**：`features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfLibraryContent.kt:10`、`:19`、`:20`、`:21`、`:22`、`:59`
- **证据**（逐行验证：`all_hits=1` 且 `non-import_lines=[]`）：

  | 行 | import | 全文件命中 |
  | --- | --- | --- |
  | `:10` | `androidx.compose.foundation.layout.PaddingValues` | 1（import 行） |
  | `:19` | `androidx.compose.foundation.layout.widthIn` | 1（import 行） |
  | `:20` | `androidx.compose.foundation.lazy.LazyRow` | 1（import 行） |
  | `:21` | `androidx.compose.foundation.lazy.items` | 1（import 行） |
  | `:22` | `androidx.compose.foundation.lazy.rememberLazyListState` | 1（import 行） |
  | `:59` | `androidx.compose.ui.text.style.TextOverflow` | 1（import 行） |

- **类型**：死代码 — 未使用 import
- **可否删除**：**可以**
- **风险依据**：
  - `:21` `items` 与 `:22` `rememberLazyListState`、`:20` `LazyRow` 是**从 `ShelfCollectionCards.kt` 的 `ShelfFolderBar` 拆出本文件时残留的**（`ShelfFolderBar` 现在住在 `ShelfCollectionCards.kt:110`，那里才有 `LazyRow`/`items`/`rememberLazyListState`）；
  - `:59` `TextOverflow` 在本文件确实无引用（本文件的 `Text` 都没有 `overflow =` 参数）；
  - `:10` `PaddingValues`、`:19` `widthIn` 同理；
  - 本文件内 `LazyColumn`（`:186` 附近经 `items(` 的**调用形态**）——已逐行确认 `items(` / `item(` 的调用行数为 0，`LazyColumn` 由别的文件负责。
  - 注意：本文件确实有 `by` 委托（`var swipeOffset by remember`、`var contentOrigin by remember`、`var size by remember`），所以 `:34` `getValue` / `:39` `setValue` **不能删**——本次只删上面 6 个。

#### N-11【无效代码·建议删除】`ShelfOrganizeDialogs.kt` 2 个未使用 import

- **文件**：`features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfOrganizeDialogs.kt:13`、`:14`
- **证据**：`:13` `androidx.compose.foundation.rememberScrollState`、`:14` `androidx.compose.foundation.verticalScroll` 各命中 **1**（仅 import 行）；本文件滚动全部用 `LazyColumn`（`:84`、`:163`、`:269`），无 `verticalScroll`。
- **类型**：死代码 — 未使用 import
- **可否删除**：**可以**
- **风险依据**：本文件保留 `LazyColumn`（`:10`）、`getValue`/`setValue`（`:24`/`:28`，因 `var order by rememberSaveable`、`var selectedIds by rememberSaveable` 需要）——这些**不删**。

#### N-12【无效代码·仅记录不建议动】`ShelfCollectionsUi.announceUnsupportedDrop(bookId)` 未使用参数

- **文件**：`features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfCollectionsUi.kt:456`
- **代码**：

  ```kotlin
  /** A drop that cannot work is answered, never swallowed. */
  private fun announceUnsupportedDrop(bookId: BookId) {
    announce(ShelfCollectionMessage.CloudUnsupported)   // bookId 未使用
  }
  ```
- **全仓检索**：`announceUnsupportedDrop` 命中 **2**（`:81` 方法引用 `::announceUnsupportedDrop` + `:456` 定义），测试 0。
- **类型**：死代码 — 未使用参数
- **可否删除**：**参数可以删，但函数不能删**
- **风险依据**：
  - 函数是**活的**：`:81` `ShelfFolderDragState(onMove = ::move, onUnsupportedDrop = ::announceUnsupportedDrop)` 把它作为回调传入，删函数会断拖拽反馈；
  - 参数 `bookId` 之所以存在，是因为 `ShelfFolderDragState` 的 `onUnsupportedDrop` 回调签名是 `(BookId) -> Unit`（`ShelfFolderDragState.kt`，前报告已审）——**参数是回调契约的一部分**，Kotlin 方法引用 `::announceUnsupportedDrop` 要求签名精确匹配，删参数会导致 `:81` 无法解析；
  - **结论：不能删。** 这是"未使用参数但被回调契约钉死"的典型。

#### N-13【无效代码·仅记录不建议动】`SettingsListener.noop()` 25 个空实现 + 6 个未使用参数

- **文件**：`features/settings/src/main/kotlin/voice/features/settings/SettingsListener.kt:35-61`
- **证据**：
  - 26 个接口方法中，`noop()` 提供了 **25 个空实现**（`:36-60`）；
  - 其中 6 个实现的形参未使用：`setThemeMode(themeMode)`、`setOnlineSourceEnabled(checked)`、`onlineSourceBaseUrlChanged(value)`、`onlineSourceCredentialChanged(value)`、`setAutoSleepTimer(checked)`、`setAutoSleepTimerStart/End(time)`；
  - `noop()` 的调用方：`Settings.kt:65`（`SettingsPreview`）与 `AutoSleepTimerCard.kt:52`（`AutoSleepTimerCardPreview`）—— **两处都是 `@Preview`**；
  - `SettingsListener` 的 26 个方法**每个都有生产调用方**（`Settings.kt` 内），无一是死方法。
- **类型**：无效代码 — 未使用参数（`noop` 的空实现）
- **可否删除**：**不可以**
- **风险依据**：
  - `noop()` 是 Preview 的**唯一合法 listener**，删掉两个 Preview 会失去 Compose 预览能力；
  - 空实现里的形参**必须**保留以匹配接口签名（Kotlin 要求 override 签名一致）；
  - 唯一可做的清理是把 `noop()` 从 `companion object` 改成更小的 fake，但**收益极低且会波及 2 个 Preview**。**仅记录。**

#### N-14【无效代码·建议删除】`PlayerSettings.kt` 两处 `when` 空分支

- **文件**：`features/settings/src/main/kotlin/voice/features/settings/player/PlayerSettings.kt:251`
- **代码**：`:251` `null -> {}`
- **类型**：无效代码 — 空分支（无操作）
- **可否删除**：**仅可改写，不可删分支**
- **风险依据**：`when (dialogState)` 覆盖 `Dialog` 枚举，`null -> {}` 是"无对话框"的正常分支，删掉会导致 `when` 不穷尽（可空类型）。**结论：属风格问题，仅记录，不建议动。**

### B.3 臃肿代码

#### N-15【臃肿·重点】`ShelfSelectionRow` 与 `ShelfFolderRow` 高度重复（同一文件内 74.6% 相似）

- **文件**：`features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfSelectionRow.kt:41`（`ShelfSelectionRow`，69 行）与 `:116`（`ShelfFolderRow`，57 行）
- **量化证据**（`difflib.SequenceMatcher` 逐行比对，剥除缩进）：

  | 项 | 值 |
  | --- | --- |
  | `ShelfSelectionRow` 行数 | 69 |
  | `ShelfFolderRow` 行数 | 57 |
  | 非平凡公共行块 | **45 行** |
  | 相似度 | **0.746** |

  完全相同的段落包括：
  - 参数块（`title`、`modifier`、`subtitle`、`checked`、`showCheck`、`showChevron`、`enabled` 逐字相同，`:41-50` vs `:116-125`）
  - `.then(if (showCheck) Modifier.toggleable(...) else Modifier.clickable(...))`（`:72-78` vs `:137-143`，**逐字相同**）
  - 双层 `Text`（标题 + 可选副标题，含 `maxLines`/`overflow`，`:86-103` vs `:149-166`）
  - 尾部 `when { showCheck -> ShelfRoundCheck(checked); showChevron -> Icon(...) }`（`:104-107` vs `:167-170`，**逐字相同**）
- **类型**：臃肿代码 — 复制粘贴段落 / 重复实现
- **可否删除/合并**：**可以合并，但需谨慎**
- **风险依据**：
  - 两者差异只在"有无 leading 图标"（`ShelfFolderRow` 固定渲染 `Icon(icon,...)` 且多一个 `icon: ImageVector` 参数）与容器形状/内边距（`RoundedCornerShape(18.dp)` + `border` vs `RoundedCornerShape(12.dp)` + 无 border）；
  - 调用点：`ShelfSelectionRow` 2 处（`ShelfAddBooksDialog.kt:197`、`ShelfOrganizeDialogs.kt:276`），`ShelfFolderRow` 4 处（`ShelfDeleteFoldersDialog.kt:91`、`ShelfOrganizeDialogs.kt:87/103/114`）—— **合并后 6 个调用点都要改**；
  - 合并方案：`ShelfFolderRow` 改为 `ShelfSelectionRow` 的薄包装（把 `icon` 传进 `leading`），可消掉约 45 行重复；
  - **风险**：视觉参数不同（圆角 18dp vs 12dp、border vs 无 border、padding 12/8 vs 8/10），合并时必须显式参数化这些差异，否则会**改变现有 UI**。**建议合并，但必须逐个 diff 视觉参数。**

#### N-16【臃肿·重点】4 份逐字相同的 `shouldShowImage()`（仅阈值数字不同）

- **文件与行号**：

  | # | 文件:行 | 阈值 |
  | --- | --- | --- |
  | 1 | `features/folderPicker/src/main/kotlin/voice/features/folderPicker/addcontent/SelectFolder.kt:81` | `600.dp` |
  | 2 | `features/onboarding/src/main/kotlin/voice/features/onboarding/completion/OnboardingCompletion.kt:128` | `500.dp` |
  | 3 | `features/onboarding/src/main/kotlin/voice/features/onboarding/welcome/OnboardingWelcome.kt:93` | `440.dp` |
  | 4 | `features/onboarding/src/main/kotlin/voice/features/onboarding/explanation/OnboardingExplanation.kt:170` | `500.dp` |

- **逐字相同的代码**（把数字归一化后 4 份完全一致）：

  ```kotlin
  private fun shouldShowImage(): Boolean {
    val localWindowInfo = LocalWindowInfo.current
    val thresholdPx = with(LocalDensity.current) { 500.dp.toPx() }
    return localWindowInfo.containerSize.height > thresholdPx
  }
  ```

- **全仓检索**：每份的调用点各 1（`SelectFolder.kt:41`、`OnboardingCompletion.kt:96`、`OnboardingWelcome.kt:59`、`OnboardingExplanation.kt:122`），测试 0，跨文件复用 0。
- **类型**：臃肿代码 — 4 份复制粘贴实现
- **可否删除/合并**：**可以合并为 1 个公共函数**
- **风险依据**：
  - 4 个函数都是 `private`，**无外部契约**，无 Preview 引用（`@Preview` 函数是另外的 `SelectFolderPreview` 等）；
  - 合并方案：抽到 `core/ui`（或各模块内共享）为 `@Composable fun shouldShowImageAbove(minHeight: Dp): Boolean`，4 处各传自己的阈值；
  - **风险**：4 个文件分属 2 个模块（`features:folderPicker`、`features:onboarding`），跨模块共享需放 `core:ui`，**会新增一条模块依赖边**——需确认 `features:folderPicker` 与 `features:onboarding` 都已依赖 `core:ui`（实际都已依赖，`LocalWindowInfo` 的使用不改变依赖）。若不想新增依赖，可在各模块内各留 1 份（2 份而非 4 份），收益减半。
  - **建议**：优先做 `features:onboarding` 内部 3 份的合并（同模块，零依赖变更，可消掉 2 份重复）。

#### N-17【臃肿】`PlayerSettings.kt` 三个 Switch 行 Composable 逐字重复

- **文件**：`features/settings/src/main/kotlin/voice/features/settings/player/PlayerSettings.kt:256`（`BtSkipChapterRow`，21 行）、`:279`（`NotificationChapterRow`，21 行）、`features/settings/src/main/kotlin/voice/features/settings/views/AutoRefreshWifiRow.kt:18`（`AutoRefreshWifiRow`，21 行）
- **逐字相同段落**（三份完全一致，仅字符串资源与标题不同）：

  ```kotlin
  ListItem(
    modifier = Modifier
      .clickable { onCheckedChange(!checked) }
      .fillMaxWidth(),
    supportingContent = {
      Text(stringResource(StringsR.string.<各自>_summary))
    },
    trailingContent = {
      Switch(checked = checked, onCheckedChange = onCheckedChange)
    },
  ) {
    Text(stringResource(StringsR.string.<各自>_title))
  }
  ```

- **量化**：三个函数**各 21 行、结构 100% 相同**，差异只有 2 个字符串资源 ID 与所在的包（`PlayerSettings.kt` 是 `...settings.player`，`AutoRefreshWifiRow.kt` 是 `...settings.views`）。
- **类型**：臃肿代码 — 3 份复制粘贴实现
- **可否删除/合并**：**可以合并**
- **风险依据**：
  - 三者都是 `private`（`PlayerSettings.kt` 内两个）或 `internal`（`AutoRefreshWifiRow`），无 Preview 直接引用它们（`PlayerSettings` 的 Preview 走整个屏幕）；
  - 合并方案：在 `features/settings/views` 下建 1 个 `SwitchSettingRow(checked, onCheckedChange, titleRes, summaryRes)`，3 处各传 2 个资源 ID，可消掉约 40 行；
  - **风险**：`PlayerSettings.kt` 与 `AutoRefreshWifiRow.kt` 同属 `:features:settings` 模块，**零模块依赖变更**，是本次最安全的合并项。

#### N-18【臃肿】`AutoRefreshWifiRow` 全文件仅 38 行却独立成文件

- **文件**：`features/settings/src/main/kotlin/voice/features/settings/views/AutoRefreshWifiRow.kt`（38 行，含 11 行 import 与 4 行 KDoc）
- **类型**：臃肿代码 — 与 N-17 同源，属"一个 21 行函数占一个文件"
- **可否删除/合并**：**随 N-17 一并处理**
- **风险依据**：与 N-17 相同，合并后本文件可删除。

#### N-19【臃肿】`AddBookmarkDialog` 与 `EditBookmarkDialog` 高度重复

- **文件**：`features/bookmark/src/main/kotlin/voice/features/bookmark/dialogs/AddBookmarkDialog.kt`（86 行）与 `features/bookmark/src/main/kotlin/voice/features/bookmark/dialogs/EditBookmarkDialog.kt`（102 行）
- **量化证据**（跨文件 10 行窗口比对，剥除 import/注释后命中 2 个连续重复块）：重复段落从 `label = { Text(stringResource(StringsR.string.bookmark_edit_name_label)) }` 起连续 10+ 行，包括：
  - `OutlinedTextField` 的 `modifier` 链（`.fillMaxWidth().padding(vertical = 8.dp).focusRequester(focusRequester)`，**逐字相同**）
  - `keyboardOptions`（`KeyboardCapitalization.Sentences`、`autoCorrectEnabled = true`、`KeyboardType.Text`、`ImeAction.Done`，**逐字相同**）
  - `dismissButton`（`TextButton { Text(stringResource(StringsR.string.common_dialog_cancel)) }`，**逐字相同**）
  - 尾部 `LaunchedEffect(Unit) { focusRequester.requestFocus() }`（**逐字相同**）
- **类型**：臃肿代码 — 复制粘贴段落
- **可否删除/合并**：**可以合并**
- **风险依据**：
  - 两个对话框都是 `internal`，无外部契约；调用方在 `BookmarkScreen.kt:167` 起的 `when (viewState.dialogViewState)` 分支；
  - 差异：`AddBookmarkDialog` 用 `String` + `submitted` 去重，`EditBookmarkDialog` 用 `TextFieldValue` + 初始选区；确认按钮的 `enabled` 条件不同（前者无 `enabled`，后者 `enabled = bookmarkTitle.text.isNotEmpty()`）；
  - 合并方案：抽 `BookmarkTitleField` + 共用 `AlertDialog` 骨架，可消掉约 35 行；
  - **风险**：`AddBookmarkDialog` 缺 `enabled` 绑定是**潜在缺陷**（空标题也能点确认），合并时应顺手修正，但这属于**行为变更**，需单独确认。

#### N-20【臃肿】`ShelfAddBooksDialog` 与 `ShelfOrganizeDialogs` 的书籍选择列表逐字重复

- **文件**：`features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfAddBooksDialog.kt:197-215`（19 行）与 `features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfOrganizeDialogs.kt:276-294`（19 行）
- **逐字相同的代码**：

  ```kotlin
  ShelfSelectionRow(
    title = book.name,
    subtitle = ...,
    checked = checked,
    enabled = !ui.busy,
    onClick = {
      selectedIds = (if (checked) validSelection - id else validSelection + id).map(BookId::value)
    },
    leading = {
      AsyncImage(
        model = book.cover,
        contentDescription = null,
        modifier = Modifier.size(48.dp).clip(MaterialTheme.shapes.medium),
        placeholder = painterResource(coverPlaceholder(id)),
        error = painterResource(coverPlaceholder(id)),
        contentScale = ContentScale.Crop,
      )
    },
  )
  ```

  差异**仅** `subtitle` 一行（前者 `details`（含来源文件夹），后者 `book.author?.takeIf(String::isNotBlank)`）。
- **类型**：臃肿代码 — 复制粘贴段落（19 行 × 2）
- **可否删除/合并**：**可以合并**
- **风险依据**：两个 Dialog 同属 `:features:bookOverview`，无模块依赖变更；`subtitle` 作为参数传入即可合并为一个 `ShelfBookPickRow`。**风险低。**

#### N-21【臃肿】>80 行函数清单（128 个新扫文件内，共 23 个）

按行数降序（行数为 `fun` 关键字行到闭合 `}` 行的实际跨度）：

| # | 行数 | 文件:行 | 函数 |
| --- | --- | --- | --- |
| 1 | **274** | `features/bookOverview/.../discover/DiscoverContent.kt:104` | `DiscoverContent` |
| 2 | **214** | `features/bookOverview/.../collections/ui/ShelfLibraryContent.kt:84` | `ShelfLibraryContent` |
| 3 | **211** | `features/settings/.../player/PlayerSettings.kt:43` | `PlayerSettings` |
| 4 | **194** | `features/webdav/.../WebDavBackupCleanupScreen.kt:42` | `WebDavBackupCleanupScreen` |
| 5 | **191** | `features/extensions/.../ExtensionsScreen.kt:98` | `ExtensionsView` |
| 6 | **185** | `features/bookOverview/.../collections/ui/ShelfAddBooksDialog.kt:60` | `ShelfAddBooksDialog` |
| 7 | **129** | `features/webdav/.../WebDavAutoBackupSettings.kt:158` | `AutoBackupBooks` |
| 8 | **111** | `features/onboarding/.../explanation/OnboardingExplanation.kt:57` | `OnboardingExplanation` |
| 9 | **109** | `features/bookOverview/.../collections/ui/ShelfCollectionCards.kt:110` | `ShelfFolderBar` |
| 10 | **105** | `features/webdav/.../WebDavAutoBackupSettings.kt:51` | `WebDavAutoBackupSettings` |
| 11 | **104** | `features/bookOverview/.../collections/ui/ShelfDeleteFoldersDialog.kt:33` | `ShelfDeleteFoldersDialog` |
| 12 | **101** | `features/webdav/.../WebDavRestoreScreen.kt:44` | `WebDavRestoreScreen` |
| 13 | **100** | `features/bookOverview/.../collections/ui/ShelfCollectionCards.kt:346` | `ShelfTabTile` |
| 14 | **100** | `features/bookOverview/.../collections/ui/ShelfOrganizeDialogs.kt:214` | `ShelfExportBooksDialog` |
| 15 | **95** | `features/bookOverview/.../onlineActions/OnlineBookActionsDialogs.kt:140` | `OnlineCacheDialog` |
| 16 | **94** | `features/bookOverview/.../deleteBook/DeleteBookDialog.kt:26` | `DeleteBookDialog` |
| 17 | **93** | `features/settings/.../developer/DeveloperSettings.kt:35` | `DeveloperSettings` |
| 18 | **92** | `features/bookOverview/.../onlineActions/OnlineBookActionsDialogs.kt:946` | `CacheFooter` |
| 19 | **89** | `features/bookOverview/.../views/ListBooks.kt:99` | `ListBookRow` |
| 20 | **86** | `features/folderPicker/.../addcontent/SelectFolderButtonRow.kt:47` | `SelectFolderButtonRow` |
| 21 | **85** | `features/cover/.../crop/EditCoverDialog.kt:61` | `EditCoverDialog` |
| 22 | **81** | `features/bookOverview/.../collections/ui/ShelfCollectionDialogs.kt:143` | `FolderEditor` |
| 23 | **81** | `features/bookOverview/.../views/GridBooks.kt:104` | `GridBook` |

**最值得注意的 3 个**：

- **`DiscoverContent`（274 行）** —— 单个 Composable 内混了 **14 个 `remember` 状态**（`groups`、`groupsLoading`、`selectedSource`、`selectedGroup`、`paging`、`loading`、`loadingMore`、`error`、`moreError`、`retryToken`、`moreRetryToken`、`handledMoreRetry`、`cachedBooks`、`chaptersFor`）+ **3 个 `LaunchedEffect`** + 分页逻辑 + 错误处理 + UI。这是本批最典型的"Composable 承担 ViewModel 职责"。
- **`ShelfLibraryContent`（214 行）** —— 嵌套深度 8 层（见 N-22），且把"书架分页 + 拖拽 + 滑动返回手势 + Snackbar + 空状态"5 个关注点塞进一个函数。
- **`ExtensionsView`（191 行）** —— 内含自定义拖拽排序实现（`startDrag`/`finishDrag`/`moveBy` 等局部函数），嵌套深度 6 层。

#### N-22【臃肿】>4 层嵌套（花括号深度，128 个新扫文件内，深度 ≥ 6 的 20 个）

| 深度 | 文件:行 |
| --- | --- |
| **9** | `features/bookOverview/.../discover/DiscoverContent.kt:329` |
| **8** | `features/bookOverview/.../collections/ui/ShelfLibraryContent.kt:202` |
| **8** | `features/settings/.../developer/DeveloperSettings.kt:86` |
| **8** | `features/webdav/.../WebDavAutoBackupSettings.kt:108` |
| **8** | `features/webdav/.../WebDavBackupCleanupScreen.kt:174` |
| **8** | `features/webdav/.../WebDavRestoreScreen.kt:110` |
| 7 | `features/bookOverview/.../collections/ui/ShelfAddBooksDialog.kt:193` |
| 7 | `features/bookOverview/.../collections/ui/ShelfOrganizeDialogs.kt:181` |
| 7 | `features/cover/.../crop/CropOverlay.kt:143` |
| 7 | `features/folderPicker/.../addcontent/SelectFolderButtonRow.kt:102` |
| 7 | `features/folderPicker/.../folderPicker/FolderPickerView.kt:128` |
| 6 | `features/bookOverview/.../collections/model/ShelfCollectionCovers.kt:100` |
| 6 | `features/bookOverview/.../collections/ui/ShelfCollectionCards.kt:172` |
| 6 | `features/bookOverview/.../collections/ui/ShelfCollectionsUi.kt:120` |
| 6 | `features/bookOverview/.../collections/ui/ShelfDeleteFoldersDialog.kt:77` |
| 6 | `features/bookOverview/.../onlineActions/OnlineBookActionsDialogs.kt:275` |
| 6 | `features/bookOverview/.../views/ListBooks.kt:127` |
| 6 | `features/cover/.../crop/EditCoverDialog.kt:95` |
| 6 | `features/extensions/.../ExtensionsScreen.kt:231` |
| 6 | `features/review/play/.../ReviewFeature.kt:64` |

> 口径说明：Compose 的 `Column { LazyColumn { items { if { ... } } } }` 天然产生 4-5 层，因此本表只列 **≥6 层**（等价于"在 Compose 天然结构之上还多套了 2 层以上业务逻辑"）。`DiscoverContent.kt:329` 的 9 层是 `LazyColumn → when → item → Row → if/else` 叠加所致，属**真实可读性问题**。

#### N-23【臃肿】重复的 Screen 骨架：15 个文件复制同一段 TopAppBar 返回按钮

- **证据**：全仓 `imageVector = VoiceIcons.ArrowBack` 命中 **15 个生产文件**，每处结构完全相同：

  ```kotlin
  navigationIcon = {
    IconButton(onClick = ...) {
      Icon(
        imageVector = VoiceIcons.ArrowBack,
        contentDescription = stringResource(StringsR.string.common_action_close),
      )
    }
  },
  ```

- **15 个文件**：

  | # | 文件 |
  | --- | --- |
  | 1 | `features/bookOverview/.../views/topbar/TopBarLeadingIcon.kt` |
  | 2 | `features/cover/.../CoverSearchBar.kt` |
  | 3 | `features/extensions/.../ExtensionsScreen.kt` |
  | 4 | `features/folderPicker/.../addcontent/SelectFolderAppBar.kt` |
  | 5 | `features/folderPicker/.../folderPicker/FolderPickerView.kt` |
  | 6 | `features/onboarding/.../completion/OnboardingCompletion.kt` |
  | 7 | `features/onboarding/.../explanation/OnboardingExplanation.kt` |
  | 8 | `features/settings/.../player/PlayerSettings.kt` |
  | 9 | `features/webdav/.../WebDavBackupFolderScreen.kt` |
  | 10 | `features/webdav/.../WebDavBackupScreen.kt` |
  | 11 | `features/webdav/.../WebDavBrowseScreen.kt` |
  | 12 | `features/webdav/.../WebDavCacheScreen.kt` |
  | 13 | `features/webdav/.../WebDavImportScreen.kt` |
  | 14 | `features/webdav/.../WebDavServersScreen.kt` |
  | 15 | `features/webdav/.../WebDavSettingsScreen.kt` |

- **量化**：跨文件 8 行窗口比对，`Icon(imageVector = VoiceIcons.ArrowBack, ...)` 起的骨架在 **4 个文件**中逐字相同（`FolderPickerView.kt:90`、`PlayerSettings.kt:58`、`WebDavImportScreen.kt:57`、`WebDavSettingsScreen.kt:70`），另有 3 文件共享紧随其后的 `) { contentPadding -> LazyColumn(contentPadding = contentPadding) {` 段落。
- **类型**：臃肿代码 — 重复 Screen 骨架
- **可否合并**：**可以，但优先级低于 N-15/N-17**
- **风险依据**：
  - 15 处分布 **5 个模块**（`bookOverview`、`cover`、`extensions`、`folderPicker`、`onboarding`、`settings`、`webdav`），统一抽到 `core/ui` 会新增/加深跨模块依赖；
  - 语义差异：`contentDescription` 有的用 `common_action_close`（"关闭"），有的用 `webdav_auto_back`（"返回"）—— 这不是纯重复，而是**无障碍语义有意区分**；
  - **建议**：只合并"同模块内"的重复（`features:webdav` 独占 7 处，收益最大且零模块依赖变更），跨模块不动。

### B.4 孤儿字符串资源（`core/strings` 内，128 文件新扫期间的连带发现）

#### N-24【死代码·仅记录不建议动】7 个 `core/strings` 资源在 `.kt` 中零引用

用词边界索引对 `core/strings/src/main/res/values/strings.xml` 的 528 个条目逐个比对全仓 974 个 `.kt` 文件：

| # | 资源名 | `.kt` 命中 | XML 命中 | 判定 |
| --- | --- | --- | --- | --- |
| 1 | `playback.action.play_pause` | **0** | **2**（`features/widget/src/main/res/layout/widget.xml:127`、`widget_compact.xml:76`） | **活**（widget 布局引用） |
| 2 | `shortcut.play_current.short_label` | **0** | **1**（`app/src/main/res/xml/shortcuts.xml:5`） | **活**（快捷方式引用） |
| 3 | `cloud_drive_importing` | **0** | **0** | **孤儿** |
| 4 | `cloud_drive_mapping_remove_failed` | **0** | **0** | **孤儿** |
| 5 | `cloud_drive_mapping_remove_title` | **0** | **0** | **孤儿** |
| 6 | `cloud_drive_mapping_remove_message` | **0** | **0** | **孤儿** |
| 7 | `cloud_drive_mapping_remove` | **0** | **0** | **孤儿** |

- **类型**：死代码 — 孤儿字符串资源（5 条）
- **可否删除**：**不建议动**
- **风险依据**：
  - 资源文件在 `core/strings/` —— **本次任务范围是 `app/`+`features/`+`navigation/`，`core/` 不在范围内**，仅作连带发现登记；
  - 该文件**已与基线不一致**（前报告 §5b 已记录 `cover.search.query.without_author` 所在文件变化），当前 `strings.xml` 是 CHANGED 状态；
  - 仓库内 `docs/新增网盘接入与下载扩展.md:285` 已明确记载"`cloud_drive_mapping_remove*` 已无引用（死字符串）"，说明这是**已知项**；
  - **重要反例**：同批候选中 `playback.action.play_pause` 与 `shortcut.play_current.short_label` 的 `.kt` 命中也是 0，但它们是**活的**（widget 布局 / shortcuts.xml 引用）—— 这是"只看 Kotlin 会误判资源死亡"的直接证据。因此 5 条孤儿资源也**不能仅凭 `.kt` 命中 0 判死**，需同时排除 `values-zh-rCN`、`plurals`、`string-array`、`tools:` 命名空间等间接引用后才可确认。
  - **结论：仅记录，不建议动**（超出本任务范围 + 需资源引用专项核查）。

---

## §C 不能删但易误判的项（必读）

以下每一项都**满足"grep 命中数为 1 或 0"** 这一死代码强特征，但**实际不可删**。列在这里是为了防止后续有人按 grep 结果批量清理。

| # | 符号 | 命中数 | 为什么不能删 |
| --- | --- | --- | --- |
| C-1 | 所有 `NavEntryProvider` 工厂函数（`cloudDrivesEntry`、`cloudDriveSettingsEntry`、`cloudDriveLoginEntry`、`cloudDriveBrowseEntry`、`editCoverDialogNavEntryProvider`、`extensionsNavEntryProvider`、`folderPickerNavEntryProvider`、`onboardingCompletionNavEntryProvider`、`onboardingExplanationNavEntryProvider`、`onboardingWelcomeNavEntryProvider`、`navEntryProvider`（DeveloperSettings）、`playerSettingsNavEntryProvider`、`supportNavEntryProvider`、`webDavSettingsNavEntryProvider`、`webDavImportNavEntryProvider`） | 各 **1**（仅定义行） | **Metro DI 发现**：这些函数带 `@Provides @IntoSet`，由 Metro 编译器生成 `Set<NavEntryProvider<*>>` 注入到 `NavEntryResolver`。源码文本里永远看不到调用方，删掉会**静默丢失整个页面**。这是本仓最大的"grep 判死陷阱"。 |
| C-2 | 所有 `@ContributesTo` / `@ContributesBinding` 接口与类（`CloudDriveNavEntryProvider`、`CloudDriveGraph`、`EditCoverComponent`、`EditCoverDialogProvider`、`ExtensionsGraph`、`ExtensionsProvider`、`FolderPickerGraph`、`FolderPickerProvider`、`OnboardingCompletionGraph`、`OnboardingCompletionProvider`、`DeveloperSettingsGraph`、`DeveloperSettingsProvider`、`PlayerSettingsGraph`、`PlayerSettingsProvider`、`SupportGraph`、`SupportProvider`、`WebDavSettingsGraph`、`WebDavSettingsProvider`、`ReviewModule`、`KoFiSupportBackend`、`PlayUnavailableSupportBackend`） | 各 **0-1** | **Metro 聚合发现**：`@ContributesTo(AppScope::class)` 的接口由 Metro 合并进 AppScope 图，源码无引用是**正常状态**。 |
| C-3 | `@Preview` 私有 Composable（本次新扫文件内 13 个：`GridBookPreviewWithProgress`、`GridBookPreviewWithoutProgress`、`ListBookRowPreviewWithProgress`、`ListBookRowPreviewWithoutProgress`、`PermissionBugCardPreview`、`BookOverviewTopBarPreview`、`SelectFolderPreview`、`FolderOverviewPreview`、`OnboardingCompletionPreview`、`OnboardingExplanationPreview`、`OnboardingWelcomePreview`、`AskForFeedbackDialogPreview`、`AutoSleepTimerRowPreview`、`SupportPreview`） | 各 **1**（仅定义行） | **IDE/工具链调用**：`@Preview` 函数由 Android Studio 与 Compose 预览工具反射调用，源码内零引用是设计如此。 |
| C-4 | `CropOverlay.onScale(detector)` | 全仓 **1** | **框架回调 override**：`ScaleGestureDetector.SimpleOnScaleGestureListener` 的抽象方法，由 Android framework 在触摸事件里调用。 |
| C-5 | `InternalCoverApi.auth/search` 的 `@GET`/`@Query`/`@Url` 参数 | 各 **1** | **Retrofit 注解驱动的运行时代理**：参数名与注解值由 Retrofit 在运行时通过动态代理读取，源码内无调用方。 |
| C-6 | `MailToContract.createIntent/parseResult` 的 `context`/`resultCode`/`intent` 参数 | 各 **1** | **ActivityResultContract 父类签名强制**：删任一参数都会编译失败（见 N-05）。 |
| C-7 | `ShelfCollectionsUi.announceUnsupportedDrop(bookId)` 的 `bookId` | 定义 + 方法引用 = **2** | **回调签名契约**：`ShelfFolderDragState.onUnsupportedDrop` 的类型是 `(BookId) -> Unit`，方法引用 `::announceUnsupportedDrop` 要求签名精确匹配（见 N-12）。 |
| C-8 | `SettingsListener.noop()` 的 25 个空实现与 6 个未使用参数 | `noop` 生产 **7**、每个方法 **2** | **接口 override + Preview 唯一实现**：空实现必须匹配接口签名；`noop()` 被 2 个 `@Preview` 使用（见 N-13）。 |
| C-9 | `SupportListener.close()` | 接口 **1** + 2 个实现 | **`features/support/api` 模块对外契约**：`api` 后缀模块语义即公开 API，且 `SupportViewModel` 实现它；删方法破坏契约（见 N-06）。 |
| C-10 | `Destination.FolderPicker` / `Destination.CoverFromInternet` | 各 **1**（仅 `NavEntryProvider` 注册行） | **无导航入口 ≠ 死代码**：两者都有 `NavEntryProvider` 注册（C-1），且 `Destination` 是 `@Serializable sealed interface`，删除会破坏 `allDestinationsAreSerializable` 测试（`docs/validation-2026-12-07/matrix.json:138171` 有该测试用例）与导航状态恢复契约。**真实情况是"页面已注册但当前无入口"**，属产品未接线，不是死代码。 |
| C-11 | `frameworkErrorRes`、`rawSourceErrorText`、`cacheFailureNeedsChapterPrefix`、`restoreFolderDialog`、`FolderDialog?.savedState`、`shouldShowShelfAction`、`internalApi`、`webDavBackupMessage` | 生产各 **1-2**，测试 **1-13** | **测试专用 internal API**：这些是 `internal` 但被同模块单测直接调用（`SourceErrorDialogTextTest`、`CacheFailureTitleTest`、`ShelfFolderDialogStateTest`、`ShelfActionVisibilityTest`、`CoverApiTest`、`WebDavBackupMessageTest`）。删掉会**让测试编译失败**。属"为可测性暴露"，不是死代码。 |
| C-12 | `VolumeGainFormatter`、`ShelfCollectionCovers`、`cloudDriveShortName`、`cloudTileTitle`、`FolderTypeIcon`、`AppBarTitle`、`CloseIcon`、`SkipButton`、`CoverRow`、`ChapterRow`、`OverflowMenu`、`DeveloperMenuItem`、`PermissionBugCard`、`EmptyShelf` | 生产 **1-2** | **同模块内真实调用**：均在生产代码中被调用（本次逐个验证了调用文件），只是调用方不在同一文件。 |
| C-13 | `SettingsListener` 的 26 个方法 | 生产 **2-269** | 全部有 `Settings.kt` 内调用方（本次逐方法验证），**无一死方法**。`showOnlineSource` 休眠只影响其中 5 个方法的**可达性**，不影响其"有调用点"的事实。 |
| C-14 | `playback.action.play_pause`、`shortcut.play_current.short_label` | `.kt` **0** | **XML 引用是活的**：分别被 `features/widget/src/main/res/layout/widget.xml:127` + `widget_compact.xml:76` 与 `app/src/main/res/xml/shortcuts.xml:5` 引用（见 N-24）。 |

---

## §D 建议与仅记录的分界

### D.1 建议删除（低风险，可直接执行）

| # | 项 | 位置 | 命中数 | 预计收益 |
| --- | --- | --- | --- | --- |
| N-01 | `cloudDriveNames()` | `ShelfCollectionCards.kt:91` | 生产 1 / 测试 0 | 删 6 行死函数 |
| N-04 | `UserAgentFeatureFlagQualifier.kt`（整个文件） | `features/cover/.../api/UserAgentFeatureFlagQualifier.kt:6` | 生产 1（定义）/ 测试 0 | 删 6 行 + 消除重复定义隐患 |
| N-08 | 2 个未使用 import | `ExtensionsViewModel.kt:7`、`:19` | 各 1（import 行） | 删 2 行 |
| N-09 | 未使用 import `getValue` | `WebDavBackupScreen.kt:30` | 1（import 行） | 删 1 行 |
| N-10 | 6 个未使用 import | `ShelfLibraryContent.kt:10,19,20,21,22,59` | 各 1（import 行） | 删 6 行 |
| N-11 | 2 个未使用 import | `ShelfOrganizeDialogs.kt:13,14` | 各 1（import 行） | 删 2 行 |

**小计：2 个死函数（N-01 的 6 行 + N-04 的整个 6 行文件）+ 11 行未使用 import（N-08 2 + N-09 1 + N-10 6 + N-11 2），共约 23 行，零行为变更风险。**

### D.2 建议合并（需 diff 验证，收益大）

| # | 项 | 位置 | 预计消减 |
| --- | --- | --- | --- |
| N-17/N-18 | 3 个逐字相同的 Switch 行 Composable → 1 个 | `PlayerSettings.kt:256`、`:279`、`AutoRefreshWifiRow.kt:18` | ~40 行 + 删 1 文件 |
| N-16 | 4 份 `shouldShowImage()` → 1-2 份 | `SelectFolder.kt:81`、`OnboardingCompletion.kt:128`、`OnboardingWelcome.kt:93`、`OnboardingExplanation.kt:170` | ~30 行（同模块内先做 onboarding 3 份） |
| N-15 | `ShelfFolderRow` → `ShelfSelectionRow` 薄包装 | `ShelfSelectionRow.kt:41`、`:116` | ~45 行 |
| N-19 | `AddBookmarkDialog` / `EditBookmarkDialog` 抽公共骨架 | `AddBookmarkDialog.kt`、`EditBookmarkDialog.kt` | ~35 行 |
| N-20 | 书籍选择列表抽 `ShelfBookPickRow` | `ShelfAddBooksDialog.kt:197`、`ShelfOrganizeDialogs.kt:276` | ~19 行 |
| N-23 | 仅合并 `features:webdav` 内 7 处返回按钮 | `WebDav*.kt` × 7 | ~20 行（零模块依赖变更） |

**小计：189 行可消减（N-15 45 + N-16 30 + N-17/N-18 40 + N-19 35 + N-20 19 + N-23 20）。全部需逐项 diff 视觉参数/行为，不是零风险删除。**

### D.3 仅记录，不建议动

| # | 项 | 原因 |
| --- | --- | --- |
| N-02 | `normalizedShelfCollectionName` 可见性过宽 | 逻辑活着，仅应降 `private`，收益极低 |
| N-03 | `cloudTileKey` 可见性过宽 | 同上 |
| N-05 | `MailToContract` 未使用参数 | 框架签名强制（C-6） |
| N-06 | `SupportListener.close()` | api 模块契约（C-9） |
| N-07 | `PlayUnavailable` 空分支 | sealed 穷尽性强制 |
| N-12 | `announceUnsupportedDrop(bookId)` | 回调签名契约（C-7） |
| N-13 | `SettingsListener.noop()` 空实现 | 接口 override + Preview 依赖（C-8） |
| N-14 | `PlayerSettings.kt:251` `null -> {}` | 风格问题，不可删分支 |
| N-21/N-22 | >80 行函数 / >4 层嵌套 | 需重构而非删除，风险高、应单独立项 |
| N-24 | 5 个孤儿字符串资源 | 超出本任务范围（`core/`），且需资源引用专项核查 |

---

## §E 限制（必读）

1. **纯静态扫描，未运行构建**：未执行 Gradle、ADB、单测、编译。所有"可否删除"是**静态推理结论**，未经编译器验证。
2. **命中数口径**：全仓 `.kt` 词边界文本命中，**不含**反射、Metro/Retrofit 生成代码、XML 资源引用、`@Preview` 的 IDE 调用。因此"命中 1"是强候选而非证明（见 §C 的 14 类反例）。
3. **前报告项已失效**：前报告 §5 的 13 个符号中 **1 个失效**（B-02），另前报告 §3 的 **B-01 也失效**——两者所在的两个文件（`SelectCoverFromInternet.kt`、`SelectCoverFromInternetViewModel.kt`）均已变化。**任何引用前报告 §3/§5 的后续工作都必须先读 §A。**
4. **`core/` 不在范围内**：N-24 的孤儿字符串资源位于 `core/strings/`，仅作连带发现登记，不构成本报告结论。
5. **未评估运行时影响**：N-15~N-23 的合并建议**都会改变代码结构**，必须逐项 diff 视觉参数与行为后再实施；本报告未验证合并后的 UI 等价性。
6. **`navigation/` 首次覆盖**：前报告完全未涉及 `navigation/` 6 个文件，本次已全文扫描（`Destination.kt` 170 行、`Navigator.kt` 37 行、`NavEntryProvider.kt` 15 行、`BottomSheetNav.kt` 13 行、`NavigationCommand.kt` 8 行、`Origin.kt` 6 行）。结论：**无死代码**。`Destination` 的 29 个子类中，`FolderPicker` 与 `CoverFromInternet` 当前无导航入口，但均有 `NavEntryProvider` 注册且受 `allDestinationsAreSerializable` 测试约束，**不判死**（C-10）。
7. **未修改任何代码**：全部结论为只读静态分析。

---

## §F 机器可读清单

见 `.device-validation/review-fixes-20261207/logs/deadcode-scan-features/inventory.json`。

包含：
- `population`：候选/未变/已变/未覆盖的精确计数
- `known_items_review`：§A 的 13 项复核记录（12 项仍成立 / 1 项 B-02 失效），外加 `section_a_supplement_B01`（前报告 §3 的 B-01，同样失效，单独存放以免混淆 13 项统计口径）
- `new_candidates`：§B 的 24 条新候选（符号、文件、行号、类型、三类命中数、可否删除、风险依据）
- `false_positive_guard`：§C 的 14 类不可删项
- `bloat_functions_over_80_lines`：§B.3 N-21 的 23 条函数行数
- `bloat_nesting_depth`：§B.3 N-22 的 20 条嵌套深度
- `statistics`：分类汇总
