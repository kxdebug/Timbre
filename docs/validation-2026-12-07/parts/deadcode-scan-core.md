# core/ 死代码 · 无效代码 · 臃肿代码 专项静态扫描

> **声明：本报告为纯静态源码扫描。全程未运行任何构建（Gradle）、未运行 ADB、未修改任何既有文件、未运行任何测试。**
> 所有结论来自源码文本检索与人工逐条复核；证据中的命中数均可按本文给出的检索式复现。

- 扫描日期：2026-12-07（任务名 `deadcode-scan-core`）
- 扫描范围：`core/` 下全部 **生产** Kotlin 源码（`src/main`），共 **359 个 .kt 文件 / 35,736 行**，覆盖 23 个 core 子模块
  （analytics、autobackup、baidu、cloudDrive、common、data、documentfile、extension、extension-engine、featureflag、
  initializer、logging、online、playback、quark、remoteconfig、scanner、search、sleeptimer、strings、tianyi、ui、update、webdav）
- 参照范围：全仓 **949 个 .kt**（已排除 `build/`、`.git/`、`.gradle/`、`.kotlin/`、`node_modules/`、
  `.device-validation/**` 下的整仓副本工作区、`.review-tmp/`、`docs-site/`、`artwork/`、`fastlane/`、`signing/`）
- 资源范围：`core/` 下 22 个 `src/main/res` 文件（16 xml / 5 webp / 1 editorconfig），以及 `core/strings` 的 519 条字符串

## 0. 方法与证据口径

1. **命中数口径**：用标识符级词法扫描统计"生产命中 / 测试命中"。
   - 生产命中 = 除本文件声明行之外、全仓 `src/main` 中的引用次数
   - 测试命中 = 全仓 `src/test`、`src/androidTest` 中的引用次数
   - 统计前先做 Kotlin 词法剥离：注释、字符串字面量文本被置空，但**保留** `"$name"` 与 `"${expr}"` 模板中的标识符
     （早期版本漏掉模板导致 2 处误报，已修正）
   - 仅出现于 KDoc/注释中的词形**不计入**命中
2. **三类标注**：`死代码` / `无效代码` / `臃肿代码`
3. **可否删除**分两档：`建议删除` / `仅记录不建议动`
4. **隐式引用防护**：Metro DI（`@Provides`/`@Inject`/`@ContributesTo`/`@ContributesIntoSet`/`@ContributesBinding`/`@SingleIn`）、
   Room（`@TypeConverter`/`@Dao`/`@Query`）、kotlinx.serialization（`@Serializable`）、Compose（`@Composable`/属性委托）、
   以及 **按资源名反射查找** 的 Media3 通知资源，一律不按"零调用方"判死。

## 1. 总体结论

| 指标 | 数量 |
|---|---|
| 扫描生产文件 | 359 个 .kt（35,736 行） |
| 死代码 | 19 |
| 无效代码 | 3 |
| 臃肿代码 | 14 |
| 候选合计 | 36 |
| **建议删除** | **17** |
| **仅记录不建议动** | **19** |

核心判断：**core/ 的私有/内部符号基本没有真死代码。** 对 6,661 个声明做零引用筛查后，
`private/internal` 中零生产引用仅 22 个，其中 19 个带 Metro DI 注解（不可删），剩下 3 个里 1 个可删、2 个是测试专用。
真正干净、可安全落地的清理点是**未使用 import（9 个）、重复 import（1 个）、只写不读字段（1 个）、未引用字符串（5 条×双语）、
零引用 internal 别名（1 个）**，合计 17 项建议删除，全部为零/低风险。
臃肿方面最突出的是 16 个超过 80 行的函数（最长 269 行）、88 个嵌套 >4 层的函数，以及 2 组近乎逐字复制的实现。

## 2. 死代码（Dead Code）

### 2.1 未使用的 import

检索方式：逐个文件比对 `import X.Y.Z` 的最后一段 `Z`（或别名）在**非 import 行**中的出现次数（区分大小写）。
下表"生产命中/测试命中"指该符号在 import 行之外的引用数。
| # | 符号 | 文件:行号 | 类型 | 生产命中 | 测试命中 | 可否删除 | 风险与依据 |
|---|---|---|---|---|---|---|---|
| D1 | `kotlinx.coroutines.Job` | [AutoBackupLifecycleInitializer.kt:12](core/autobackup/src/main/kotlin/voice/core/autobackup/AutoBackupLifecycleInitializer.kt#L12) | 死代码·未使用 import | 0 | 0 | **建议删除** | 全文件仅 import 行出现 1 次；`Job` 未在任何表达式、类型标注、`minusKey(Job)` 中使用（该文件用的是 `CoroutineScope` + `launchIn`） |
| D2 | `voice.core.data.isAudioFileName` | [CloudDriveLibrary.kt:21](core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt#L21) | 死代码·未使用 import | 0 | 0 | **建议删除** | 全仓该标识符仅此 1 处（即 import 行）；本文件内 `isAudioFile`/`isAudioFileName` 均无调用 |
| D3 | `android.net.Uri` | [RemoteBookSources.kt:3](core/data/api/src/main/kotlin/voice/core/data/folders/RemoteBookSources.kt#L3) | 死代码·未使用 import | 0 | 0 | **建议删除** | 该接口只有 `books()`/`removeBookRegistration()`/`hasAnyBooks()` 三个成员，均不使用 `Uri`；全文件 `Uri` 命中数 1 = import 行 |
| D4 | `kotlinx.coroutines.Dispatchers` | [OnlineBookCacheManager.kt:11](core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L11) | 死代码·未使用 import | 0 | 0 | **建议删除** | 非 import 命中 0；该文件用注入的 `DispatcherProvider` 而非 `Dispatchers` 直接引用 |
| D5 | `okhttp3.MediaType` | [OnlineBookCacheManager.kt:30](core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L30) | 死代码·未使用 import | 0 | 0 | **建议删除** | 非 import 命中 0 |
| D6 | `okhttp3.Request` | [OnlineBookCacheManager.kt:32](core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L32) | 死代码·未使用 import | 0 | 0 | **建议删除** | 词法剥离注释后命中 0。注意：裸 grep 会得到 9 次"命中"，全部落在 `request` 这个词的注释散文里（`the request is persisted` 等），属误报，已排除 |
| D7 | `okhttp3.Response` | [OnlineBookCacheManager.kt:33](core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L33) | 死代码·未使用 import | 0 | 0 | **建议删除** | 非 import 命中 0 |
| D8 | `java.io.FileOutputStream` | [OnlineBookCacheManager.kt:38](core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L38) | 死代码·未使用 import | 0 | 0 | **建议删除** | 非 import 命中 0 |
| D9 | `java.io.IOException` | [OnlineBookCacheManager.kt:39](core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L39) | 死代码·未使用 import | 0 | 0 | **建议删除** | 非 import 命中 0；本文件 catch 块用的是 `CancellationException`/`Exception` |

### 2.2 重复的 import（逐字相同）

| # | 符号 | 文件:行号 | 类型 | 生产命中 | 测试命中 | 可否删除 | 风险与依据 |
|---|---|---|---|---|---|---|---|
| D10 | `import kotlinx.serialization.builtins.serializer` | [StoreModule.kt:16](core/data/impl/src/main/kotlin/voice/core/data/store/StoreModule.kt#L16) | 死代码·重复 import | 第 14、16 行完全相同（2 次） | 0 | **建议删除（删第 16 行）** | 区分大小写比对确认是同一 FQN 重复。全仓仅此 1 处重复 import。注：PowerShell `Group-Object` 因大小写不敏感，会把 `Dp`/`dp`、`Flow`/`flow` 误判为重复，已用 Python 区分大小写复核，其余 7 个"疑似重复"均为假阳性 |

### 2.3 只写不读的字段

| # | 符号 | 文件:行号 | 类型 | 生产命中 | 测试命中 | 可否删除 | 风险与依据 |
|---|---|---|---|---|---|---|---|
| D11 | `private var teardownScope: CoroutineScope?` | [PlaybackService.kt:56](core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt#L56) | 死代码·只写不读 | 写 2 次（L64 `= releaseScope`、L78 `= null`），**读 0 次** | 0 | **建议删除** | 全仓仅本文件 4 处出现：声明、两次赋值；无任何读取。真正的取消逻辑用的是局部变量 `releaseScope`（L63 声明、L65 launch、L77 cancel）。删掉该字段不影响行为。⚠️ 删除时需同时删 L64、L78 两行赋值，否则编译失败 |

### 2.4 未被引用的字符串资源

检索方式：`core/strings` 的 519 条声明，按 aapt2 规则把声明名中的 `.` 归一化为 `_` 后，在全仓 `.kt/.xml/.java` 中匹配
`R.string.<name>` 与 `@string/<name>`。

| # | 符号 | 文件:行号 | 类型 | 生产命中 | 测试命中 | 可否删除 | 风险与依据 |
|---|---|---|---|---|---|---|---|
| D12 | `cloud_drive_importing` | [strings.xml:704](core/strings/src/main/res/values/strings.xml#L704) / [zh:546](core/strings/src/main/res/values-zh-rCN/strings.xml#L546) | 死代码·孤儿资源 | 0 | 0 | **建议删除（中英各 1 行）** | 全仓无 `R.string.cloud_drive_importing` / `@string/cloud_drive_importing`。仓库文档 [新增网盘接入与下载扩展.md:285](docs/新增网盘接入与下载扩展.md#L285) 与 [:691](docs/新增网盘接入与下载扩展.md#L691) 已独立记录其"已无引用（死字符串）"，与本扫描互相印证 |
| D13 | `cloud_drive_mapping_remove_failed` | [strings.xml:705](core/strings/src/main/res/values/strings.xml#L705) / [zh:547](core/strings/src/main/res/values-zh-rCN/strings.xml#L547) | 死代码·孤儿资源 | 0 | 0 | **建议删除** | 同上，文档已记录为死资源 |
| D14 | `cloud_drive_mapping_remove_title` | [strings.xml:706](core/strings/src/main/res/values/strings.xml#L706) / [zh:548](core/strings/src/main/res/values-zh-rCN/strings.xml#L548) | 死代码·孤儿资源 | 0 | 0 | **建议删除** | 同上 |
| D15 | `cloud_drive_mapping_remove_message` | [strings.xml:707](core/strings/src/main/res/values/strings.xml#L707) / [zh:549](core/strings/src/main/res/values-zh-rCN/strings.xml#L549) | 死代码·孤儿资源 | 0 | 0 | **建议删除** | 同上 |
| D16 | `cloud_drive_mapping_remove` | [strings.xml:708](core/strings/src/main/res/values/strings.xml#L708) / [zh:550](core/strings/src/main/res/values-zh-rCN/strings.xml#L550) | 死代码·孤儿资源 | 0 | 0 | **建议删除** | 同上 |

> 说明：519 条中有 5 条零引用，占比 0.96%。其余 514 条均有真实引用。
> 早期用"只匹配第一段"的正则得到 279 条误报，原因是未做 `.`→`_` 归一化（如 `common.dialog.cancel` 实际以
> `R.string.common_dialog_cancel` 引用），已修正。

### 2.5 零引用的 private/internal 声明（全量筛查结果）

对 6,661 个声明做零引用筛查，`private/internal` 中**零生产引用**的仅 22 个，其中 **19 个带 Metro DI 注解**
（`@Provides`/`@SingleIn`/自定义 qualifier），属于隐式引用，**不可删**。剩下 3 个非 DI 项：

| # | 符号 | 文件:行号 | 类型 | 生产命中 | 测试命中 | 可否删除 | 风险与依据 |
|---|---|---|---|---|---|---|---|
| D17 | `internal val StringSerializer` | [FlexibleStringSerializer.kt:62](core/online/src/main/kotlin/voice/core/online/FlexibleStringSerializer.kt#L62) | 死代码·零引用声明 | 0 | 0 | **建议删除** | 全仓唯一出现即声明行。文件内 `FlexibleStringSerializer`/`FlexibleIntSerializer` 有引用（被 `@Serializable(with=...)` 使用），但该 `val` 别名无人使用；同文件注释自称"for store creation convenience"，实际 `OnlineSourceStoreFactory` 直接用 `String.serializer()` |
| D18 | `internal fun forgetRuntimeHosts()` | [OnlineStreamUrlPolicy.kt:64](core/online/src/main/kotlin/voice/core/online/OnlineStreamUrlPolicy.kt#L64) | 死代码·测试专用钩子 | **0** | 1（[OnlineStreamUrlPolicyTest.kt:57](core/online/src/test/kotlin/voice/core/online/OnlineStreamUrlPolicyTest.kt#L57)） | **仅记录不建议动** | 生产零调用，但它是**测试专用钩子**（注释明确写 `Test hook`），被单测使用。删掉会破坏测试；若要清理应先移除该测试用例 |
| D19 | `internal fun booleanPrefsDataMigration(...)` | [PrefsDataMigration.kt:27](core/data/impl/src/main/kotlin/voice/core/data/store/PrefsDataMigration.kt#L27) | 死代码·测试专用 | **0** | 3（[DataMigrationTests.kt:15,49,57](core/data/impl/src/test/kotlin/vocie/core/data/store/DataMigrationTests.kt#L57)） | **仅记录不建议动** | 生产零调用，仅被测试引用。注意同文件还有 `intPrefsDataMigration` 有生产调用，二者是成对 API，删除会破坏对称性与测试 |

### 2.6 零引用的 public 声明（不可删，重点防误判）

筛查出 **188 个 public 声明在生产代码中零引用**，但经逐个核对注解，**全部属于不可删类别**，本节只记录结论不做清理建议：

| 类别 | 数量 | 代表 | 为何不能删 |
|---|---|---|---|
| Metro DI 提供者/绑定 | 103 | `StoreModule.kt` 全部 `@Provides` 方法、`AudiobookFoldersGraph` 4 个 `@Provides`、`ScannerGraph.mediaAnalysisSemaphore`、`PersistenceModule` | DI 容器在编译期生成代码中引用，grep 看不到 |
| Room `@TypeConverter`/`@Dao`/`@Query` | 24 | [Converters.kt](core/data/impl/src/main/kotlin/voice/core/data/repo/internals/Converters.kt) 的 `fromFile`/`toUuid`/`fromChapterList` 等、[RemoteUrlMigrationIntentDao.kt:13](core/data/impl/src/main/kotlin/voice/core/data/repo/internals/dao/RemoteUrlMigrationIntentDao.kt#L13) | Room 注解处理器生成调用 |
| Room 迁移类 | 34 | `Migration23to24` … `Migration61` | 经 `@ContributesIntoSet(binding = binding<Migration>())` 注入迁移集合；**删任何一个都会让老用户升级崩库** |
| 框架回调 override | 12 | `LibrarySessionCallback.onGetLibraryRoot/onGetItem/onGetChildren`、`PlaybackService.onGetSession`、`WebDavCacheEvictor.onSpanAdded` 等 | Media3 / MediaSession / CacheEvictor 回调，由框架调用 |
| `@Composable` / Compose 运行时 | 6 | `UpdateDialog`、`ImmutableFile`、`DynamicColorAvailability.isSupported` | Compose 编译器插件生成调用；`@Immutable`/`@ChecksSdkIntAtLeast` 是编译期契约 |
| 图标资源常量 | 7 | `VoiceIcons.BugReport`/`FastRewind`/`Lightbulb`/`Person`/`Remove`/`SentimentSatisfied`/`Edit` | 公开的图标目录，属对外 API 面；删除会让调用方（含未来功能）编译失败 |
| `@Deprecated` 兼容层 | 1 | [SourceContract.kt:92](core/extension-engine/src/main/kotlin/voice/core/extension/engine/SourceContract.kt#L92) `parseAudioUrl` | 明确标注 `@Deprecated(message = "use parseAudio", ...)`，是对外脚本契约的过渡 API |
| 其余 public API | 1 | `KioskModeDemoData.COVER_URL` | 公开常量，对外契约 |

## 3. 无效代码（Ineffective Code）

| # | 符号 | 文件:行号 | 类型 | 生产命中 | 测试命中 | 可否删除 | 风险与依据 |
|---|---|---|---|---|---|---|---|
| I1 | 空 catch 块 `catch (_: Exception) {}` | [JsSourceEngine.kt:156-157](core/extension-engine/src/main/kotlin/voice/core/extension/engine/JsSourceEngine.kt#L156) | 无效代码·空 catch | 1（`runQuietly` 内，被 2 处调用：L142、L146） | 0 | **仅记录不建议动** | 这是 `runQuietly { quickJs.close() }` 的**有意静默**：清理路径上的二次异常不应掩盖原始异常。空块是刻意的，非疏漏。建议改为注释说明或 `// deliberately ignored` 而非删除 |
| I2 | 空 catch 块 `catch (_: IOException) {}` | [OnlineStreamingDataSource.kt:360-361](core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L360) | 无效代码·空 catch | 1（`close()` 内） | 0 | **仅记录不建议动** | `DataSource.close()` 契约要求幂等且不抛异常；关闭已断开的流必须吞掉 `IOException`。删除会让播放器 release 路径崩溃 |
| I3 | 恒真循环 `while (true)` | 9 处：CloudDriveDataSource.kt:59、ExtensionManager.kt:186、JdrArchive.kt:223、OnlineChapterDownloader.kt:91、OnlinePlaybackCatalog.kt:964、OnlineSourceService.kt:498、PositionUpdater.kt:57、RemoteCoverFinder.kt:145、WebDavClient.kt:353 | 无效代码·常量条件（**判定为非缺陷**） | — | — | **仅记录不建议动** | 全部为"分页/重试直到 `break`/`return`"的惯用写法，循环体内有明确的退出路径。**不计入无效代码缺陷**，仅作为扫描完整性的记录 |

> **补充：本次未发现的类别（附检索证据，供复核）**
> - **注释掉的代码块：0 处。** 对 359 个文件按"`//` 后紧跟 Kotlin 代码关键字"扫描，得到 10 个候选，
>   逐条人工复核**全部是说明性英文散文**（如 `// for super natural comparison (IDEA-80435)`、
>   `// enabledSources() sorts and allocates several collections; this lookup`），无一行是被注释的代码。
> - **`@Suppress("unused")` 标注：0 处。** core/ 生产代码共 26 处 `@Suppress`/`@SuppressLint`，
>   全部是 `Recycle`(9)、`DEPRECATION`(3)、`CustomX509TrustManager`/`TrustAllX509TrustManager`(2)、
>   `FunctionName`、`UsableSpace`、`RETURN_VALUE_NOT_USED` 等具名抑制，**没有任何 `unused`/`UNUSED` 抑制**。
>   即代码库本身没有"靠抑制注解掩盖死代码"的迹象。
> - **被后续无条件覆盖的赋值：0 处**（未检出"赋值后立即被同作用域无条件重赋值"的模式）。
> - **重复分支体逐字相同：0 处**（除下节臃肿项中的 Migration44/45 跨文件重复）。
> - **未使用参数：** 检出 165 个候选，但逐条复核后**几乎全部是接口/框架 override 的必填形参**
>   （`onAppStart(application)`、`onFailure(call, e)`、`onResponse(call)`、`DataMigration.shouldMigrate(currentData)` 等），
>   删除会破坏 override 契约，**均不建议动**。少数非 override 候选（如 `BaiduDriveProvider.number(key)`）经查看
>   其形参 `key` 确实被使用，属扫描器对表达式体函数的解析局限，**非真实缺陷**。

## 4. 臃肿代码（Bloated Code）

### 4.1 超长函数（> 80 行）

按花括号配平计算函数体实际行数（含签名行，已剥离注释但保留行号）。

| # | 函数 | 文件:行号 | 实际行数 | 嵌套深度 | 可否处理 | 风险与依据 |
|---|---|---|---|---|---|---|
| B1 | `runCaching` | [OnlineBookCacheManager.kt:516](core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L516) | **269** | 7 | **仅记录不建议动** | 全 core 最长函数。承担"取任务→下载→校验→落盘→推进状态机"全流程，拆分会牵动并发/取消语义（该文件大量注释解释 CAS 与 generation 竞争窗口），高风险 |
| B2 | `scriptFor` | [JdrArchive.kt:114](core/extension-engine/src/main/kotlin/voice/core/extension/engine/JdrArchive.kt#L114) | **218** | 5 | **仅记录不建议动** | 脚本归档打包/解包的大段顺序逻辑，可抽小函数但收益有限 |
| B3 | `migrate` | [Migration24to25.kt:28](core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration24to25.kt#L28) | **203** | 5 | **仅记录不建议动** | **数据库迁移必须保持一次性、逐字可审计**。重构历史迁移是典型的高风险低收益改动，明确不建议动 |
| B4 | `scan` | [MediaScanTrigger.kt:117](core/scanner/src/main/kotlin/voice/core/scanner/MediaScanTrigger.kt#L117) | 115 | 8 | 仅记录不建议动 | 扫描编排 + 8 层嵌套，属最值得拆的候选，但涉及扫描并发与取消 |
| B5 | `runPrefetch` | [OnlineAutoPrefetcher.kt:189](core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt#L189) | 114 | 5 | 仅记录不建议动 | 预取预算/淘汰逻辑 |
| B6 | `request` | [SandboxHttp.kt:52](core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt#L52) | 109 | 8 | 仅记录不建议动 | 沙箱 HTTP 白名单/重定向/限流集中校验，拆散易漏校验 |
| B7 | `setBook` | [VoicePlayer.kt:634](core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L634) | 108 | 6 | 仅记录不建议动 | 播放器装载主路径，涉及 prepare/play 竞态（文件内有专门注释说明） |
| B8 | `download` | [OnlineChapterDownloader.kt:58](core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt#L58) | 105 | 7 | 仅记录不建议动 | 下载 + 进度 + 取消 |
| B9 | `parseBoxes` | [Mp4BoxParser.kt:61](core/scanner/src/main/kotlin/voice/core/scanner/mp4/Mp4BoxParser.kt#L61) | 99 | 5 | 仅记录不建议动 | MP4 盒子解析器，结构对应格式规范，拆分反而难对照规范 |
| B10 | `buildDraft` | [WebDavBackupService.kt:236](core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L236) | 98 | 5 | 仅记录不建议动 | 备份草稿组装 |
| B11 | `uploadLocked` | [WebDavBackupService.kt:355](core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L355) | 96 | 6 | 仅记录不建议动 | 持锁上传，拆分易引入锁粒度问题 |

其余 >80 行函数（仅记录）：`BookmarkBackupContributor.restore`（89 / 84，两个重载）、
`ChapterTrackProcessor.invoke`（86）、`Migration29to30.migrate`（82）、`OnlinePlaybackCatalog.refreshChapters`（82）。

### 4.2 深层嵌套（> 4 层）

共 **88 个**函数嵌套深度 > 4。深度 Top：

| 深度 | 函数 | 文件:行号 | 行数 |
|---|---|---|---|
| 9 | `getBytes` | [WebDavClient.kt:321](core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt#L321) | 62 |
| 9 | `getVersionedBytes` | [WebDavClient.kt:329](core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt#L329) | 54 |
| 8 | `scan` | [MediaScanTrigger.kt:117](core/scanner/src/main/kotlin/voice/core/scanner/MediaScanTrigger.kt#L117) | 115 |
| 8 | `request` | [SandboxHttp.kt:52](core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt#L52) | 109 |
| 8 | `extractCover` | [CoverExtractor.kt:32](core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt#L32) | 44 |
| 8 | `extract` | [MatroskaCoverExtractor.kt:31](core/scanner/src/main/kotlin/voice/core/scanner/matroska/MatroskaCoverExtractor.kt#L31) | 47 |
| 7 | `runCaching` | [OnlineBookCacheManager.kt:516](core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L516) | 269 |

> 说明：深度统计含 lambda（`use {}`、`withLock {}`、`updateData {}`）的嵌套，因此数值偏保守地偏高；
> 上表已按"深度 + 行数"排序，优先展示真正需要关注的组合。

### 4.3 重复实现（复制粘贴）

| # | 对比位置 | 类型 | 生产命中 | 测试命中 | 可否处理 | 风险与依据 |
|---|---|---|---|---|---|---|
| B12 | [BaiduDriveProvider.kt:206-248](core/baidu/src/main/kotlin/voice/core/baidu/BaiduDriveProvider.kt#L206) `resolveFinalDownloadUrl` **vs** [TianyiDriveProvider.kt:241-283](core/tianyi/src/main/kotlin/voice/core/tianyi/TianyiDriveProvider.kt#L241) `resolveFinalDownloadUrl` | 臃肿代码·重复实现 | 各 1 处定义（private，各 1 个调用方） | 0 | **仅记录不建议动** | 42 行结构逐字相同：同样的 `repeat(MAX_REDIRECTS + 1)`、同样的 `Request.Builder` 五连 header、同样的 `response.code in REDIRECT_CODES` 分支、同样的 401/403/429/200·206·416 状态分派、同样的 `hop == MAX_REDIRECTS` 兜底。差异仅在字符串文案（"Baidu" vs "Tianyi"）、`Referer` 来源、以及 Location 解析函数（`current.resolve` vs `normalizeDownloadUrl`）。可抽公共 `CloudDriveRedirectResolver`，但涉及两个 provider 的安全校验（`trustedUrlCheck`）语义，建议独立评审后再动 |
| B13 | [Migration44.kt:18-44](core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration44.kt#L18) **vs** [Migration45.kt:18-49](core/data/impl/src/main/kotlin/voice/core/data/repo/internals/migrations/Migration45.kt#L18) | 臃肿代码·逐字复制 | 各 1 处 | 0 | **仅记录不建议动** | 两个迁移的 `migrate` 函数**逻辑完全相同**（仅 L34-43 的 `db.update` 调用写法不同：一个用局部 `contentValues` 变量，一个内联 `ContentValues().apply{}`）。语义完全一致。**但数据库迁移必须保持历史原样**：合并成一个会被 Room 的迁移链审计视为篡改历史，且一旦线上版本已发布 44/45，改写会带来不可预期风险。**明确不建议动** |
| B14 | [StoreModule.kt](core/data/impl/src/main/kotlin/voice/core/data/store/StoreModule.kt) 26 个 `@Provides` 方法 | 臃肿代码·模板化重复 | 各 1 处定义 | 0 | **仅记录不建议动** | 26 个方法形态高度一致（`@Provides @SingleIn @XxxStore private fun xxx(factory) = factory.boolean/create(...)`），单个 3-5 行。属 DI 声明样板，Metro 要求显式声明，无法用循环消除 |

## 5. 明确判定"不能删"但容易被误判为死代码的项

以下各项在纯 grep 视角下"零调用方"，但**删除会导致编译失败、运行时崩溃或破坏对外契约**。单独列出以便复核者避坑。

1. **Metro DI 的 103 个 `@Provides` 方法** — 最典型的陷阱。`StoreModule.kt` 里 26 个 `private fun themeMode(...)`、`private fun autoRewindAmount(...)` 等，
   grep 生产命中 = 0，但它们全部带 `@Provides @SingleIn(AppScope::class) @XxxStore`，由 Metro 编译期生成代码引用。
   `AudiobookFoldersGraph.kt` 的 4 个、`ScannerGraph.mediaAnalysisSemaphore`、`PersistenceModule.bookContentRepo`/`bindRoomDatabase` 同理。
2. **34 个 Room `Migration*` 类** — `Migration23to24` … `Migration61` 全都没有显式调用方，
   但它们通过 `@ContributesIntoSet(scope = AppScope::class, binding = binding<Migration>())` 进入迁移集合。
   **删任何一个都会让已安装老版本的用户升级时数据库迁移链断裂。** 这是本仓最危险的一类"看似死代码"。
3. **`PlayButton.kt` 的 `getValue`/`setValue` import** — 扫描器判定为"未使用"，但 L56 `var pending by remember { ... }` 与
   L65 `val cornerSize by animateDpAsState(...)` 是**属性委托**，Kotlin 编译器要求 `getValue`/`setValue` 在作用域内。
   **删掉会直接编译失败。** 这是本次扫描发现的最容易误删的一处，已从"建议删除"移入"不可删"。
4. **`Converters.kt` 的 11 个 `@TypeConverter`** — `fromFile`、`toUuid`、`fromChapterList`、`toBookId`、`fromChapterId`、
   `toBookmarkId` 等 grep 零引用，由 Room 注解处理器生成调用。
5. **Media3 通知图标 5 个 drawable** — `ic_fast_forward`、`ic_fast_rewind`、`ic_pause`、`ic_play_arrow`（以及 `ic_notification`）
   在全仓 `.kt/.xml` 中零 `R.drawable.*` 引用，**看似孤儿资源**。实际上 [drawables.xml](core/playback/src/main/res/values/drawables.xml)
   把它们定义成 `media3_notification_seek_to_previous`、`media3_notification_pause` 等**别名**，
   Media3 在运行时按**资源名字符串**查找（`media3_notification_*` 是 Media3 的固定契约名）。
   **删除会导致通知栏按钮图标变空白**，且不会在编译期报错——极难排查。
   注：该文件已标注 `tools:ignore="UnusedResources"`，本身就是在提示 lint 不要误报。
6. **`VoiceIcons.kt` 的 50 个 `ImageVector`** — 3,350 行的自动生成文件（文件内注明
   `Source: fonts.gstatic.com/.../Material+Symbols+Outlined` + `Generated: 2026-06-20T11:13:08Z`）。
   其中 7 个（`BugReport`/`FastRewind`/`Lightbulb`/`Person`/`Remove`/`SentimentSatisfied`/`Edit`）当前零引用，
   但这是**生成产物的公开图标目录**，不应按死代码处理，更不应手工编辑。
7. **框架回调 override 12 处** — `LibrarySessionCallback.onGetLibraryRoot/onGetItem/onGetChildren/onPlaybackResumption`、
   `PlaybackService.onGetSession`、`WebDavCacheEvictor.onSpanAdded/onSpanRemoved/onSpanTouched/onCacheInitialized`、
   `OnlyAudioRenderersFactory.buildVideoRenderers` 等。由 Media3/MediaSession 框架在运行时调用，grep 必然为 0。
8. **`@Deprecated` 的 `parseAudioUrl`** — [SourceContract.kt:92](core/extension-engine/src/main/kotlin/voice/core/extension/engine/SourceContract.kt#L92)，
   是对外脚本契约的过渡 API，零引用但必须保留以兼容已发布的扩展脚本。
9. **测试专用钩子 `forgetRuntimeHosts`** — 生产零引用、测试有引用。属于"有意保留的测试接缝"，删前需同步删测试。

## 6. 建议的落地顺序（按风险从低到高）

1. **零风险，纯编译产物清理**：删 D1–D9（9 个未使用 import）+ D10（1 个重复 import），共 10 项。不影响任何行为。
2. **低风险**：删 D11（`teardownScope` 只写不读字段，连同 L64/L78 两处赋值）；删 D17（`StringSerializer` 别名）。共 2 项。
3. **低风险但需同步双语**：删 D12–D16（5 条字符串 × 中英两份，共 10 行）。共 5 项。
   → 以上 17 项即"建议删除"全集。
4. **不建议本批处理（19 项仅记录）**：D18/D19（测试专用，删前需同步改测试）、I1/I2（有意静默的清理路径，建议补注释）、
   I3（`while(true)` 惯用法，非缺陷）、B1–B11（超长函数，留待专门重构任务）、B12（百度/天翼重复解析器，需独立安全评审）、
   B13（Migration44/45，**永久不建议动**）、B14（DI 声明样板，Metro 要求显式）。

## 7. 复现方式（复核用）

```text
# 未使用 import（对每个文件比对非 import 行的标识符出现数）
grep -n "import kotlinx.coroutines.Job" core/autobackup/.../AutoBackupLifecycleInitializer.kt
# 再用支持负向断言的工具确认非 import 行出现次数为 0：
grep -nP "(?<![\w])Job(?![\w])" core/autobackup/.../AutoBackupLifecycleInitializer.kt   # 仅命中 import 行

# 只写不读字段
grep -n "teardownScope" core/playback/.../PlaybackService.kt
# 预期输出仅 3 行：L56 声明、L64 赋值、L78 赋值 —— 无读取

# 孤儿字符串（注意 aapt2 把 . 归一化为 _）
grep -rn "cloud_drive_mapping_remove\|R.string.cloud_drive_mapping_remove" --include=*.kt --include=*.xml .
# 预期：仅 values/strings.xml 与 values-zh-rCN/strings.xml 的声明行 + 文档记录

# Media3 别名资源（证明它们不是孤儿）
cat core/playback/src/main/res/values/drawables.xml

# 重复 import
grep -n "kotlinx.serialization.builtins.serializer" core/data/impl/.../StoreModule.kt
# 预期：L14 与 L16 完全相同
```
