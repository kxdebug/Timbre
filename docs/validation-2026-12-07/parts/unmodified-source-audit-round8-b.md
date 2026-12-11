# 未变化生产源码审查（B 组：`app/` + `features/`）— Round 8

- 审查日期：2026-12-07
- 范围：`app/`、`features/` 下与初始快照**逐字节一致**的 `src/main` 生产 Kotlin 源码（**不含** `core/`，由另一代理负责）
- 性质：**只读审查**。未修改任何既有文件，未运行 Gradle / ADB，未运行任何测试
- 结论定位：对"已知限制（未变化源码无全文审查）"的**抽样收窄**，**不宣称全量完成**

---

## 1. 未变文件的确定方法

用 Python `zipfile` 读 `.device-validation/review-fixes-20261207/workspace-baseline.zip`，对 `app/`、`features/` 下全部 `*/src/main/**/*.kt` 逐字节比对当前工作区：

| 项 | 数量 |
| --- | --- |
| `app/` + `features/` 的 `src/main` Kotlin 候选 | 215 |
| **逐字节未变** | **188** |
| 已变化（排除，属既有 diff 审查范围） | 27 |
| ZIP 中存在但工作区缺失 | 0 |

本报告只从这 188 个未变文件中抽样。

---

## 2. 覆盖清单

| 项 | 值 |
| --- | --- |
| 本次实读全文文件数 | **66** |
| 占未变 `app/`+`features/` 生产源码比例 | **35.1%**（66 / 188） |
| 实读总行数 | **8,511** |
| 未覆盖的未变文件数 | **122** |
| 问题数（本次结论内） | **13**（P1×3、P2×3、P3×6、INFO×1） |
| 超出范围观察（不计入） | 3（根因在已变化的 `MainActivity.kt`，见 §3b） |
| 抽样偏好 | Compose 状态/副作用、ViewModel、协程作用域与取消、导航、权限/生命周期、Service 边界、播放控制、持久化入口 |
| 主动跳过 | 纯 UI 样式、常量表、Preview-only、纯数据类（除作为缺陷证据者） |

文件按行数升序（全部实读全文）：

| 行数 | 文件 |
| --- | --- |
| 3 | `features/sleepTimer/src/main/kotlin/voice/features/sleepTimer/SleepTimerViewState.kt` |
| 6 | `features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewEffect.kt` |
| 7 | `features/widget/src/main/kotlin/voice/features/widget/WidgetGraph.kt` |
| 11 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/editTitle/EditBookTitleState.kt` |
| 12 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/bottomSheet/BottomSheetItemViewModel.kt` |
| 16 | `app/src/main/kotlin/voice/app/di/AppGraph.kt` |
| 19 | `app/src/main/kotlin/voice/app/di/ProductionAppGraph.kt` |
| 20 | `features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/batteryOptimization/IsIgnoringBatteryOptimizations.kt` |
| 21 | `app/src/main/kotlin/voice/app/misc/MainActivityIntentProviderImpl.kt` |
| 22 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/bottomSheet/EditBookBottomSheetState.kt` |
| 24 | `features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveLoginChromeClient.kt` |
| 25 | `app/src/main/kotlin/voice/app/misc/AppInfoProviderImpl.kt` |
| 25 | `features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/batteryOptimization/BatteryOptimization.kt` |
| 28 | `features/support/api/src/main/kotlin/voice/features/support/SupportViewModel.kt` |
| 30 | `features/onboarding/src/main/kotlin/voice/features/onboarding/completion/OnboardingCompletionViewModel.kt` |
| 32 | `app/src/main/kotlin/voice/app/di/App.kt` |
| 32 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/BookSearchViewState.kt` |
| 33 | `app/src/main/kotlin/voice/app/navigation/NavEntryResolver.kt` |
| 40 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/fileCover/FileCoverViewModel.kt` |
| 41 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/bottomSheet/BottomSheetContent.kt` |
| 42 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/bottomSheet/BottomSheetViewModel.kt` |
| 44 | `features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/ChapterRanges.kt` |
| 47 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/editTitle/EditBookTitleDialog.kt` |
| 50 | `features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveWebSession.kt` |
| 53 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewViewState.kt` |
| 53 | `features/cover/src/main/kotlin/voice/features/cover/CoverDownloader.kt` |
| 54 | `features/settings/src/main/kotlin/voice/features/settings/views/sleeptimer/AutoSleepTimerCard.kt` |
| 55 | `app/src/main/kotlin/voice/app/di/AndroidModule.kt` |
| 56 | `features/cover/src/main/kotlin/voice/features/cover/api/ImageSearchPagingSource.kt` |
| 58 | `features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveLoginWebViewClient.kt` |
| 59 | `app/src/main/kotlin/voice/app/cache/OnlineCacheMeteredPrompt.kt` |
| 59 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/paging/PagedList.kt` |
| 60 | `features/review/play/src/main/kotlin/voice/features/review/ShouldShowReviewDialog.kt` |
| 62 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/editBookCategory/EditBookCategoryViewModel.kt` |
| 64 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/editTitle/EditBookTitleViewModel.kt` |
| 64 | `features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/view/PlaybackRow.kt` |
| 65 | `app/src/main/kotlin/voice/app/navigation/StartDestinationProvider.kt` |
| 66 | `app/src/main/kotlin/voice/app/navigation/BottomSheetSceneStrategy.kt` |
| 74 | `features/settings/src/main/kotlin/voice/features/settings/SettingsViewState.kt` |
| 87 | `features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveBrowseScreen.kt` |
| 98 | `features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/view/BookPlayAppBar.kt` |
| 103 | `features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveLoginScreen.kt` |
| 112 | `features/settings/src/main/kotlin/voice/features/settings/developer/DeveloperSettingsViewModel.kt` |
| 125 | `features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveSettingsScreen.kt` |
| 127 | `app/src/main/kotlin/voice/app/Transitions.kt` |
| 128 | `features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/view/BookPlayView.kt` |
| 132 | `features/cover/src/main/kotlin/voice/features/cover/SelectCoverFromInternet.kt` |
| 134 | `features/folderPicker/src/main/kotlin/voice/features/folderPicker/folderPicker/FolderPickerViewModel.kt` |
| 139 | `features/webdav/src/main/kotlin/voice/features/webdav/WebDavSettingsViewModel.kt` |
| 141 | `features/cover/src/main/kotlin/voice/features/cover/SelectCoverFromInternetViewModel.kt` |
| 142 | `features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/view/SliderRow.kt` |
| 163 | `features/sleepTimer/src/main/kotlin/voice/features/sleepTimer/SleepTimerDialog.kt` |
| 166 | `features/webdav/src/main/kotlin/voice/features/webdav/WebDavBrowseScreen.kt` |
| 181 | `features/settings/src/main/kotlin/voice/features/settings/player/PlayerSettingsViewModel.kt` |
| 182 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfFolderDragState.kt` |
| 192 | `features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveBrowseViewModel.kt` |
| 196 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/onlineActions/OnlineBookActionsViewModel.kt` |
| 226 | `features/extensions/src/main/kotlin/voice/features/extensions/ExtensionsViewModel.kt` |
| 236 | `features/webdav/src/main/kotlin/voice/features/webdav/WebDavCacheScreen.kt` |
| 296 | `features/bookmark/src/main/kotlin/voice/features/bookmark/BookmarkScreen.kt` |
| 338 | `features/settings/src/main/kotlin/voice/features/settings/SettingsViewModel.kt` |
| 406 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/BookSearchScreen.kt` |
| 520 | `features/settings/src/main/kotlin/voice/features/settings/views/Settings.kt` |
| 645 | `features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupScreen.kt` |
| 672 | `features/bookOverview/src/main/kotlin/voice/features/bookOverview/views/BookOverview.kt` |
| 1092 | `features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupViewModel.kt` |

---

## 3. 问题清单（按严重度排序）

> 以下 13 项均落在**逐字节未变**的 `app/`+`features/` 生产源码内。根因位于已变化文件的 3 项观察另见 §3b，不计入本节。

### P1 — `SelectCoverFromInternet`：事件 sink 未 `remember`，每次重组重建并重启收集器

- **文件**：`features/cover/src/main/kotlin/voice/features/cover/SelectCoverFromInternet.kt:46`
- **关联**：`SelectCoverFromInternetViewModel.kt:77`（`LaunchedEffect(events)`）
- **代码证据**：

  ```kotlin
  // SelectCoverFromInternet.kt:46 —— 没有 remember
  val sink = MutableSharedFlow<SelectCoverFromInternetViewModel.Events>(extraBufferCapacity = 1)
  SelectCoverFromInternet(
    viewState = viewModel.viewState(sink),          // 把 sink 传进 ViewModel 的 Composable
    onCoverClick = { sink.tryEmit(...CoverClick(it)) },
  ```
  ```kotlin
  // SelectCoverFromInternetViewModel.kt:77-78
  LaunchedEffect(events) {
    events.collect { event -> ... }
  }
  ```

- **问题**：`sink` 在每次重组时都是**新实例**。`LaunchedEffect(events)` 以它为 key，因此每次重组都会取消旧收集器、在新 flow 上重启。旧 flow 上已 `tryEmit` 但尚未被收集的事件随旧 flow 一起被丢弃。
- **影响**：搜索页每次重组（分页项到达、`bookNameWithAuthor` 变化、loading 状态切换都会触发）都会重建 sink；`CoverClick`（选中封面并跳转编辑页）、`Retry`、`QueryChange` 有丢失窗口。表现为"点封面没反应""重试没生效""搜索框输入偶尔丢字符"。这是 Compose 中典型的"事件流必须 `remember`"违规。
- **最小验证**：在该 Composable 内加计数器打点，观察 `MutableSharedFlow` 构造次数随重组增长；或对照同仓 `BookmarkScreen.kt:108`、`Settings.kt:397` 均用 `remember { ... }` 创建状态对象。修复方向（**不实施**）：`remember { MutableSharedFlow(...) }`。

### P1 — `SelectCoverFromInternetViewModel`：`author == null` 分支恒假（死分支 + 死字符串）

- **文件**：`features/cover/src/main/kotlin/voice/features/cover/SelectCoverFromInternetViewModel.kt:48`、`:55`
- **代码证据**：

  ```kotlin
  // :46-49  author 被强制为非 null
  bookNameWithAuthor = BookNameWithAuthor(
    bookName = content?.name ?: "",
    author = content?.author ?: "",        // String? 类型，但值永远非 null
  )
  ```
  ```kotlin
  // :55  永远走不到
  if (bookNameWithAuthor.author == null) {
    context.getString(StringsR.string.cover_search_query_without_author, ...)
  } else { ... }
  ```

- **全仓检索依据**：`BookNameWithAuthor` 仅在本文件出现 3 次（声明 + 唯一构造 + 唯一读取），`author` 只在 `:48` 赋值一次；`cover_search_query_without_author` 在 `.kt` 中**仅 1 处命中**（即这条死分支），在 `core/strings/src/main/res/values/strings.xml` 中对应资源 `cover.search.query.without_author` 存在但无其它引用。
- **影响**：无作者书名（本地文件导入、文件名解析）也会走 `with_author` 分支，拼出 `"%1$s by %2$s"` 且第二参数为空串 → 搜索 query 尾部残留 `" by "`，降低封面搜索命中率。既是死代码，也是可观察的功能缺陷。
- **最小验证**：构造 `BookContent(author = null, name = "X")` 走该路径，断言 `query == "X audiobook cover"`（当前实际为 `"X by  audiobook cover"`）。

### P1 — `WebDavBackupViewModel`：`MainScope` 永不取消，屏幕无 `DisposableEffect`

- **文件**：`features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupViewModel.kt:181`
- **关联**：`WebDavBackupScreen.kt`（全文 645 行，`DisposableEffect` 命中数 **0**）
- **代码证据**：

  ```kotlin
  // WebDavBackupViewModel.kt:181
  private val scope = MainScope(dispatcherProvider)
  ```
  全文件检索：无 `fun stop()`、无 `fun close()`、无 `scope.cancel()`、无 `work?.cancel()`。
  该文件所有 `catch (CancellationException)`（如 `:565-567`）因此**实际上不可达**——没有任何路径会取消这些 job。
- **对照证据（同仓既有正确模式）**：
  - `CloudDriveBrowseViewModel.kt:169-173` 定义 `fun stop()`，`CloudDriveBrowseScreen.kt:36-39` 用 `DisposableEffect(viewModel, ...) { onDispose(viewModel::stop) }` 接线；
  - `CloudDriveSettingsViewModel.kt:94-98`、`:152-156` 同理，`CloudDriveSettingsScreen.kt:33`、`:59` 接线。
- **影响**：`backup()/restore()/confirmRestore()/confirmBackupCleanup()/confirmAutoTakeover()` 启动的协程在用户离开 WebDAV 备份页后继续运行，并向一个已脱离 UI 的 ViewModel 写 `MutableStateFlow`；同时该 VM（连同其注入的 `WebDavBackupService`、`WebDavAutoBackupRunner`、`Navigator` 等依赖）被 `retain` + 未取消的 scope 双重持有，无法回收。这是本批抽样中**唯一一处与仓内既有生命周期约定不一致**的 ViewModel。
- **最小验证**：在 `WebDavBackupScreen` 加 `DisposableEffect` 打印 `onDispose`，进入备份页触发一次 `restore()` 后立刻返回，观察协程在 dispose 之后仍继续写状态（需新增日志，属验证手段而非修复）。**注意**：备份/恢复"离开页面仍继续"可能是**有意设计**，本项报告的是"与 `CloudDrive*` 约定不一致且无显式声明"这一事实，而非断言必须取消。

### P2 — `performBackup`：成功/失败状态写入缺 generation 守卫（与同文件不变式不一致）

- **文件**：`features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupViewModel.kt:553-564`
- **代码证据**：同文件其它所有异步写回都带守卫——`:378`、`:388`、`:417`、`:486`、`:493`、`:566`、`:569` 均为 `if (generation == backupGeneration)`；唯独 `:553` 的主路径直接赋值：

  ```kotlin
  backupState.value = when (val result = backupService.backup(label, backupScope, location, dialog.overwritePending)) { ... }
  ```

  紧邻的 `catch` 分支（`:566`、`:569`）**却**做了守卫，说明作者本意是要守卫。
- **影响**：`backupGeneration` 已被 `dismissBackupDialog()`（`:468`）、`backup()`（`:372`）、`confirmBackup()`（`:533`）递增；一旦将来新增"取消备份"或允许并发备份，迟到的结果会覆盖较新的状态。当前可达性受限（`performBackup` 在 `:544` 用 `Busy` 早退），属**潜伏缺陷**，严重度按可达性降为 P2。
- **最小验证**：为 `performBackup` 注入一个可控延迟的 `WebDavBackupService`，在 `backupService.backup` 挂起期间调用 `dismissBackupDialog()`，断言 `backupState` 未被旧结果覆盖（当前会被覆盖）。

### P2 — `OnboardingCompletionViewModel.next()`：持久化未 await 就 `setRoot`，崩溃/被杀会重放引导

- **文件**：`features/onboarding/src/main/kotlin/voice/features/onboarding/completion/OnboardingCompletionViewModel.kt:20-25`
- **代码证据**：

  ```kotlin
  fun next() {
    scope.launch {
      onboardingCompletedStore.updateData { true }   // fire-and-forget
    }
    navigator.setRoot(Destination.BookOverview)      // 同步执行，不等待上面完成
  }
  ```

- **影响**：`setRoot` 在写入落盘前就切走根路由。若进程在此窗口内被杀（冷启动后立刻完成引导、或低内存回收），`OnboardingCompletedStore` 仍为 `false`，下次启动 `StartDestinationProvider.showOnboarding()`（`StartDestinationProvider.kt:58-64`）会重新展示引导页。这是"状态未保存"类竞态。
- **最小验证**：把 `MemoryDataStore` 的写入延迟 1s，调用 `next()`，断言 `setRoot` 在写入完成前已被调用（当前成立）。

### P2 — `NavEntryResolver`：`!!` 无诊断崩溃 + `registeredClasses()` 仅测试使用

- **文件**：`app/src/main/kotlin/voice/app/navigation/NavEntryResolver.kt:15`、`:19`
- **代码证据**：

  ```kotlin
  internal fun registeredClasses() = providers.map { it.key }        // :15
  ...
  val provider = typedProviders[key::class]!! as NavEntryProvider<Destination.Compose>   // :19
  ```
- **全仓检索依据**：`registeredClasses` 生产代码命中 **1 处**（即 `:15` 定义本身），唯一调用方是 `app/src/test/kotlin/voice/app/features/NavEntryResolverTest.kt:46` → **测试专用 API 暴露在生产源码**。
- **影响**：(a) 新增 `Destination.Compose` 子类却忘记提供 `NavEntryProvider` 时，导航到该目的地会在 `NavDisplay` 的 `entryProvider` 回调里抛 NPE，栈信息不指向缺失的 provider，排查成本高；(b) `internal` 测试钩子留在生产源。
- **最小验证**：新增一个临时 `Destination.Compose` 且不注册 provider，导航过去，观察 `NullPointerException` 而非可读错误。

### P3 — `SettingsViewModel.saveVerified`：两个 `catch` 分支体完全相同（重复分支），且 `verify` 返回值被丢弃

- **文件**：`features/settings/src/main/kotlin/voice/features/settings/SettingsViewModel.kt:244`、`:250-253`
- **代码证据**：

  ```kotlin
  onlineSourceService.verify(base, credential).let { /* token persisted inside the service */ }   // :244 结果被丢弃
  ...
  } catch (e: OnlineSourceException) {                                    // :250
    onlineSourceVerifyError.value = verifyErrorText(needBaseUrl = false, invalidUrl = false)
  } catch (e: Exception) {                                                // :252  与上一分支逐字相同
    onlineSourceVerifyError.value = verifyErrorText(needBaseUrl = false, invalidUrl = false)
  }
  ```
- **影响**：`OnlineSourceException` 分支是**完全冗余的重复分支**（被下一个 `catch (Exception)` 覆盖）；`verifyErrorText(needBaseUrl = false, invalidUrl = false)` 恒返回同一个 `settings_online_source_error_invalid`，因此 `OnlineSourceException` 携带的错误原因（HTTP 状态、是否需重新登录）被彻底丢弃，用户只看到笼统错误。
- **最小验证**：让 `verify` 抛 `OnlineSourceException("HTTP 401", httpStatusCode = 401)`，断言 UI 文案与抛 `IOException` 时完全相同（当前成立）。

### P3 — `BookOverview.kt`：两个未使用的 import 别名（死代码）

- **文件**：`features/bookOverview/src/main/kotlin/voice/features/bookOverview/views/BookOverview.kt:104-105`
- **代码证据**：

  ```kotlin
  import voice.core.strings.R as StringsR                   // :103  实际使用（L411/L500/L667）
  import voice.core.strings.R as StringsRParameter          // :104  仅此一行
  import voice.core.strings.R as StringsRParameterProvider  // :105  仅此一行
  ```
- **检索依据**：全文词边界计数 `StringsRParameter = 1`、`StringsRParameterProvider = 1`（均只等于 import 行自身），`StringsR.` 实际使用 3 处。
- **影响**：无功能影响；属重构残留，会误导读者以为存在三套字符串命名空间。

### P3 — `BookmarkScreen`：`SnackbarHostState` + `SnackbarHost` 已接线但从不 `showSnackbar`（死脚手架）

- **文件**：`features/bookmark/src/main/kotlin/voice/features/bookmark/BookmarkScreen.kt:108`、`:113`
- **代码证据**：

  ```kotlin
  val snackbarHostState = remember { SnackbarHostState() }   // :108
  Scaffold(snackbarHost = { SnackbarHost(hostState = snackbarHostState) }, ...)   // :113
  ```
- **检索依据**：本文件 `showSnackbar` 命中 **0**；全仓生产代码 `showSnackbar` 仅出现在 `ShelfLibraryContent.kt:158`、`OnlineSearchSection.kt:334`、`ExtensionsScreen.kt:109`、`BookPlayController.kt:58/61`、`Settings.kt:404` —— 均非本文件。
- **影响**：书签删除/编辑失败时无任何用户反馈通道（宿已就绪但未使用），且多一个恒空 Snackbar 宿主参与布局。

### P3 — `FileCoverViewModel` / `BookOverview`：封面选取的 `bookId` 依赖 `sheetState.hide()` 完成顺序

- **文件**：`features/bookOverview/src/main/kotlin/voice/features/bookOverview/fileCover/FileCoverViewModel.kt:18`、`:36-39`；`views/BookOverview.kt:299-307`
- **代码证据**：

  ```kotlin
  // BookOverview.kt:299-307
  onItemClick = { item ->
    if (item == BottomSheetItem.FileCover) {
      getContentLauncher.launch("image/*")     // 同步发起系统选择器
    }
    scope.launch {
      sheetState.hide()                        // 挂起动画（约数百 ms）
      bottomSheetViewModel.onItemClick(item)   // 这里才设置 FileCoverViewModel.bookId
      showBottomSheet = false
    }
  }
  ```
  ```kotlin
  // FileCoverViewModel.kt:18, 36-39
  private var bookId: BookId? = null           // 只在 onItemClick 里写入，从不清理
  fun onImagePicked(uri: Uri) { val bookId = bookId ?: return; navigator.goTo(Destination.EditCover(bookId, uri)) }
  ```
- **影响**：`bookId` 的写入被排在 `sheetState.hide()` 的挂起动画**之后**，而选择器已在动画之前启动。当前依赖"用户从系统选择器返回所需时间 ≫ 收起动画时长"这一未声明假设；若 `hide()` 因无障碍/动画时长设置被拉长或挂起，`onImagePicked` 会读到**上一本书**的 `bookId`（`bookId` 从不重置）或 `null` 而静默 `return`，把封面写到错误的书上。属生命周期竞态。
- **最小验证**：把 `sheetState.hide()` 替换为 `delay(5000)`（验证用），选图返回，观察 `onImagePicked` 读到旧 `bookId` 或直接 return。

### P3 — `AppInfoProviderImpl.installTime`：生产代码零读取（死字段 + 逻辑重复）

- **文件**：`app/src/main/kotlin/voice/app/misc/AppInfoProviderImpl.kt:16-24`
- **代码证据**：

  ```kotlin
  override val installTime: Instant by lazy {
    val packageManager = application.packageManager
    val packageInfo = if (Build.VERSION.SDK_INT >= 33) { ... } else { ... }
    Instant.fromEpochMilliseconds(packageInfo.firstInstallTime)
  }
  ```
- **检索依据**：`installTime` 在 `app/`、`features/`、`core/` 生产代码中命中：`AppInfoProviderImpl.kt:16`（定义）、`core/common/AppInfoProvider.kt:12`（接口声明）、`AppInfoProviderImpl.kt:23`（`packageInfo.firstInstallTime`，非同名符号）。**无任何生产消费方**；仅测试 fake 实现（`MigrationTests.kt:69`、`SettingsViewModelTest.kt:49`、`SharedServicesHttpDeviceTest.kt:172`）。
- **影响**：真实需要安装时间的 `ShouldShowReviewDialog`（`features/review/play/.../ShouldShowReviewDialog.kt:20,43-48`）走的是**另一份** `InstallationTimeProvider`（`InstallationTimeProvider.kt:12-21`），二者 PackageManager 调用逻辑逐字重复。`AppInfoProviderImpl.installTime` 的 `lazy` 块是死代码，且两份实现将来可能漂移。

### P3 — `AndroidModule.coroutineScope()`：未标 `@SingleIn`，与相邻 provider 约定不一致

- **文件**：`app/src/main/kotlin/voice/app/di/AndroidModule.kt:26-27`
- **代码证据**：

  ```kotlin
  @Provides
  fun coroutineScope(dispatcherProvider: DispatcherProvider): CoroutineScope = MainScope(dispatcherProvider)   // 无 @SingleIn

  @Provides @SingleIn(AppScope::class) fun providePowerManager(...)     // :29-30
  @Provides @SingleIn(AppScope::class) fun json()                       // :41-42
  @Provides @SingleIn(AppScope::class) fun dispatcherProvider()         // :47-48
  ```
- **影响**：同文件另 3 个 provider 显式 `@SingleIn(AppScope::class)`，唯独 `CoroutineScope` 没有 → 每个注入点各拿到一个独立的 `SupervisorJob` scope，且**全部永不取消**。若某个消费方（如 app 启动初始化器）期望拿到"应用级 scope"，实际会拿到私有副本，取消语义与共享状态语义都会偏离预期。
- **最小验证**：两个组件分别注入 `CoroutineScope`，断言 `!==`（当前成立）。

### INFO — 在线源设置 UI 整簇处于休眠态（有意为之，非缺陷）

- **文件**：`features/settings/src/main/kotlin/voice/features/settings/SettingsViewModel.kt:126`；`features/settings/views/Settings.kt:153`、`:177`
- **代码证据**：

  ```kotlin
  // SettingsViewModel.kt:125-126
  // kept out of the list for now; flip this to true to bring the row back
  showOnlineSource = false,
  ```
  ```kotlin
  // Settings.kt:153 / :177
  if (viewState.showOnlineSource) { ... }
  if (viewState.showOnlineSource && viewState.onlineSourceEnabled) { ... }
  ```
- **检索依据**：`showOnlineSource` 全仓 4 处命中——`SettingsViewState.kt:25`（声明，默认 `false`）、`SettingsViewModel.kt:126`（硬编码 `false`）、`Settings.kt:153`、`:177`（两处 gate）。因此下列 5 个 `SettingsListener` 方法在生产路径**不可达**：`setOnlineSourceEnabled`、`onOnlineSourceBaseUrlRowClick`、`onOnlineSourceCredentialRowClick`、`onlineSourceBaseUrlChanged`、`onlineSourceCredentialChanged`（定义于 `SettingsViewModel.kt:192-234`，含 `saveVerified` 与两个对话框 `Settings.kt:419-442`，约 120 行）。
- **判定**：这是**有意休眠**（注释已说明"flip this to true to bring the row back"），**不计为缺陷**，但应记入死代码台账：一旦启用，其中 P3 的重复 `catch` 分支问题即会进入生产路径。

---

## 3b. 超出范围的观察（不计入本次结论）

审查过程中有 3 项观察的**根因位于 `app/src/main/kotlin/voice/app/MainActivity.kt`**，而该文件与初始快照**不是逐字节一致（已变化）**，因此属于既有"137 文件 / 376 hunk 差异审查"的范围，**不计入本次未变源码审查的结论**，仅登记备查：

| 编号 | 位置（均为已变化文件） | 观察 | 处置 |
| --- | --- | --- | --- |
| OOS-1 | `MainActivity.kt:92-94` | `onCreate` 内 `runBlocking { startDestinationProvider(intent) }`，最多串行 3 次 `DataStore.data.first()` | 转交既有 diff 审查；注释已说明为已知权衡 |
| OOS-2 | `MainActivity.kt`（无 `onNewIntent`） | `startDestination` 只在 `onCreate` 解析；`onNewIntent` 全仓命中 0；`.MainActivity` 未声明 `launchMode` → 通知/快捷方式在实例复用时可能丢失 intent | 转交既有 diff 审查 |
| OOS-3 | `MainActivity.kt:128-140` | `popTransitionSpec` / `predictivePopTransitionSpec` 恒用 Z 轴，与 `transitionSpec` 的 X 轴分支不对称；`Transitions.kt:121-127` 的判定只在前进方向生效 | 转交既有 diff 审查（`Transitions.kt` 本身未变，但不对称的**成因**在 `MainActivity.kt`） |

说明：`app/src/main/kotlin/voice/app/Transitions.kt` 本身**未变**且已全文审查——其 `SharedXAxis*`、`SharedZAxis*`、`destination()`、`isBookOverviewPlaybackTransition` 均有生产使用，**该文件本身无缺陷**。上表 OOS-3 只是说明"为什么本报告不把它记为 `Transitions.kt` 的缺陷"。

## 4. 逐文件结论

| 文件 | 结论 | 判定理由 |
| --- | --- | --- |
| `app/.../di/ProductionAppGraph.kt` | 无问题 | 纯 Metro `@DependencyGraph` 声明，无逻辑 |
| `app/.../di/AndroidModule.kt` | P3 | `coroutineScope()` 缺 `@SingleIn`（与相邻 3 个 provider 不一致） |
| `app/.../di/AppGraph.kt` | 无问题 | 纯接口聚合 |
| `app/.../di/App.kt` | 无问题 | `onCreate` 内 `createGraph().also { inject }` 后同步执行 initializer，顺序正确 |
| `app/.../navigation/BottomSheetSceneStrategy.kt` | 无问题 | `rememberBottomSheetState(Hidden)` 与 `SleepTimerDialog.kt:51`、`BookOverview.kt:289` 同一既有模式；`previousEntries`/`overlaidEntries` 均为 `dropLast(1)`，符合 `OverlayScene` 语义 |
| `app/.../navigation/NavEntryResolver.kt` | P2 | `!!` 无诊断崩溃；`registeredClasses()` 仅测试使用 |
| `app/.../navigation/StartDestinationProvider.kt` | 无问题 | 解析逻辑与 `StartDestinationProviderTest` 一致；`"playCurrent"` 字面量与 `shortcuts.xml` 重复但无逻辑缺陷；仅被已变化的 `MainActivity.kt` 调用，无 `onNewIntent` 的问题归属 OOS-2 |
| `app/.../cache/OnlineCacheMeteredPrompt.kt` | 无问题 | `collectAsState().value ?: return` 正确；`onDismissRequest` 复用 `declineMeteredCache`，与注释意图一致 |
| `app/.../Transitions.kt` | 无问题 | 4 个转场值（`SharedXAxis*`、`SharedZAxis*`）、`destination()`、`isBookOverviewPlaybackTransition` 均有生产使用，无死符号。转场不对称的成因在已变化的 `MainActivity.kt`（见 §3b OOS-3），不记为本文缺陷 |
| `app/.../misc/AppInfoProviderImpl.kt` | P3 | `installTime` 生产零读取，与 `InstallationTimeProvider` 逻辑重复 |
| `app/.../misc/MainActivityIntentProviderImpl.kt` | 无问题 | `FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE` 正确、`requestCode` 固定 0 与 `UPDATE_CURRENT` 语义自洽；消费端 intent 丢失问题归属 OOS-2（已变化的 `MainActivity.kt`） |
| `features/playbackScreen/.../view/BookPlayView.kt` | 无问题 | 纯转发 `Scaffold`；`snackbarHostState` 有默认 `remember` 且仅 Preview 缺省 |
| `features/playbackScreen/.../BookPlayViewEffect.kt` | 无问题 | 两个 `data object`，均在 `BookPlayViewModel.kt:424`、`:541` 被 emit，`BookPlayController.kt:55` 消费 |
| `features/playbackScreen/.../view/BookPlayAppBar.kt` | 无问题 | 无障碍 `contentDescription` 完整；`combinedClickable` 的 `MutableInteractionSource` 在组合期 `remember`，正确 |
| `features/playbackScreen/.../view/PlaybackRow.kt` | 无问题 | `live` 时隐藏快进/快退且保留 `Box(88.dp)` 占位，注释与实现一致，无布局跳动 |
| `features/playbackScreen/.../view/SliderRow.kt` | 无问题（低风险） | `(playedTime / duration)` 理论上可除零，但上游 `playbackBarDuration`（`BookPlayViewModel.kt:634-641`）保证 `>= 1.seconds`；`LiveRow` 有生产调用方（`BookPlayContent.kt:69`、`:114`），非死代码 |
| `features/playbackScreen/.../ChapterRanges.kt` | 无问题 | 边界（29/30/2000/2001）与 `ChapterRangesTest` 一致；`activeItemIndex = -1` 时 `containsCurrent` 恒 false，符合预期 |
| `features/playbackScreen/.../BatteryOptimization.kt` | 无问题 | `<= 3` 允许最多 4 次请求，与 `BatteryOptimizationTest` 断言一致；Google 设备跳过有明确理由 |
| `features/playbackScreen/.../IsIgnoringBatteryOptimizations.kt` | 无问题 | `PowerManager` 为 null 时返回 `true`（视为已忽略，不打扰用户），保守且安全 |
| `features/settings/.../SettingsViewModel.kt` | P3 | `saveVerified` 两个 `catch` 体逐字重复、`verify` 返回值丢弃；`showOnlineSource = false` 休眠簇；其余 `DataStore.updateData` 均为 fire-and-forget 但无顺序依赖，可接受 |
| `features/settings/.../SettingsViewState.kt` | 无问题 | 纯不可变状态 + Preview 工厂 |
| `features/settings/.../player/PlayerSettingsViewModel.kt` | 无问题 | 全部写入为独立 `DataStore.updateData`，无竞态；`OnlinePreloadSettings.coerce` 在读写两侧都施加，一致 |
| `features/settings/.../developer/DeveloperSettingsViewModel.kt` | 无问题（一处可忽略） | `produceState` 只跑一次 `fmcTokenProvider.token()`；`refreshJob?.isActive` 做了重入保护；`combine(flags.map { it.flow })` 用 `remember` 固定，正确。注：`featureFlags` 为空时 `combine(emptyList())` 永不发射，`flags` 停在 `emptyList()`，属边界但 UI 合理 |
| `features/settings/.../views/Settings.kt` | P3（关联） | 两处 `showOnlineSource` gate 使在线源 UI 休眠；`LaunchedEffect(viewModel)` 收集 `viewEffects` 用 `rememberUpdatedState` 包裹文案，正确 |
| `features/settings/.../views/sleeptimer/AutoSleepTimerCard.kt` | 无问题 | 纯展示 + listener 转发 |
| `features/webdav/.../WebDavBackupViewModel.kt` | **P1 + P2** | scope 永不取消、无 `stop()`；`performBackup` 主路径缺 generation 守卫；`catch (CancellationException)` 因无取消点而不可达 |
| `features/webdav/.../WebDavSettingsViewModel.kt` | 无问题 | `openBookFolders` 的 0/1/多服务器分支完备；`serverPicker` 在 `browseServer`/`dismiss` 都置空，无泄漏 |
| `features/webdav/.../WebDavBrowseScreen.kt` | 无问题 | `DisposableEffect(viewModel) { onDispose(viewModel::cancelImport) }` 接线正确（对照 P1，此处做对了）；`BackHandler(enabled = viewState.importing)` 合理 |
| `features/webdav/.../WebDavCacheScreen.kt` | 无问题 | 纯设置页；`formatBytes` 为文件私有且 `bytes <= 0` 返回 `"0 MB"`，与 `WebDavCacheSettings.maxBytes == 0L`（关闭）语义一致 |
| `features/webdav/.../WebDavBackupScreen.kt` | **P1（关联）** | 全文 645 行、`DisposableEffect` 命中 0，未给 ViewModel 任何停止钩子；其余渲染分支（cleanup/autoDialog/restoreConflict/restoreDialog）早退顺序正确 |
| `features/cloudDrive/.../CloudDriveBrowseViewModel.kt` | 无问题 | `generation` + `ensureCurrent()` + `work?.cancel()` 三重防护；`stop()` 由 `DisposableEffect` 接线；`finally` 均带 generation 守卫 |
| `features/cloudDrive/.../CloudDriveSettingsViewModel.kt` | 无问题 | `perform(cancelOnStop)` 区分 logout（不可取消）与普通操作；`stop()` 在 `back()` 与屏幕 `DisposableEffect` 中调用；`accounts()` flow 用 `remember` 固定（注释已说明） |
| `features/cloudDrive/.../CloudDriveLoginScreen.kt` | 无问题 | `onRelease` 中 `stopLoading()` + `destroy()` 释放 WebView；`DisposableEffect(viewModel) { onDispose(viewModel::stop) }` 正确；`allowFileAccess`/`mixedContentMode` 收紧得当 |
| `features/cloudDrive/.../CloudDriveLoginWebViewClient.kt` | 无问题 | 主框架被拒时 `stopLoading()`；SSL 错误 `handler.cancel()` 不降级；`onPageFinished` flush cookie |
| `features/cloudDrive/.../CloudDriveLoginChromeClient.kt` | 无问题 | 只记录错误**类别**而非原文（注释说明含签名 URL/账号数据），隐私处理正确；`loginConsoleErrorKind` 有生产调用 |
| `features/cloudDrive/.../CloudDriveWebSession.kt` | 无问题 | `allowed()` 校验 https/无 userInfo/端口 443/域后缀，`runCatching` 兜底；`clear()` 同时清 host、domain 与父域 cookie |
| `features/cloudDrive/.../CloudDriveBrowseScreen.kt` | 无问题 | `DisposableEffect(viewModel, rootName, folderId)` 用 `start()` + `onDispose(stop)`，key 覆盖全部入参，正确 |
| `features/cloudDrive/.../CloudDriveSettingsScreen.kt` | 无问题 | 两个屏幕各自 `DisposableEffect(viewModel) { onDispose(viewModel::stop) }`；logout 前先清 cookie |
| `features/cover/.../SelectCoverFromInternetViewModel.kt` | **P1** | `author == null` 恒假（死分支 + 死字符串）；`LaunchedEffect(events)` 以未 `remember` 的 flow 为 key；`:51` 早退后仍在下方调用 `remember`/`collectAsLazyPagingItems`（slot 布局随 `bookNameWithAuthor` 变化，低风险） |
| `features/cover/.../SelectCoverFromInternet.kt` | **P1** | `val sink = MutableSharedFlow(...)` 未 `remember`（根因） |
| `features/cover/.../CoverDownloader.kt` | 无问题（低风险） | 每次 `download` 先 `deleteRecursively()` 清 `coverDownload` 目录 → 并发两次下载会互删临时文件；当前调用点（`SelectCoverFromInternetViewModel.kt:82-83`）是串行 `?:` 回退，未触发。记为潜在并发风险 |
| `features/cover/.../api/ImageSearchPagingSource.kt` | 无问题 | `query.isBlank()` 返回空页；仅把 `HttpException`/`IOException`/`SerializationException` 转为 `LoadResult.Error`，其余重新抛出，符合 Paging 契约 |
| `features/extensions/.../ExtensionsViewModel.kt` | 无问题（低风险） | `runBusy` 用 `busy` 重入保护 + `finally` 复位，正确；VM 无 `stop()` 且无 `DisposableEffect`（`ExtensionsScreen.kt` 命中 0），但所有协程都是一次性 store 写入，无长任务，风险低于 WebDAV 的 P1 |
| `features/folderPicker/.../FolderPickerViewModel.kt` | 无问题 | kiosk 分支早退；`items()` 用 `remember` 固定 flow；`removeFolder` 先取 books 再移除注册再 `forgetBooks`，顺序正确 |
| `features/bookOverview/.../views/BookOverview.kt` | **P3 + P3** | 两个未使用 import 别名（`:104-105`）；`onItemClick` 与 `getContentLauncher` 的顺序竞态（`:299-307`）；`LaunchedEffect(pageCount)` 处理 discover 页关闭后回退，正确；`DiscoverSwipeHint`/`PlayButtonLongPressHint` 均为一次性提示且写回 store |
| `features/bookOverview/.../onlineActions/OnlineBookActionsViewModel.kt` | 无问题 | `refreshState` 用 `current is Refreshing && bookId` 守卫，避免对话框关闭后误报；`clearArmed` 两段式清除；`count.coerceAtMost(remaining)` 防越界 |
| `features/bookOverview/.../fileCover/FileCoverViewModel.kt` | **P3** | `bookId` 只写不重置，`onImagePicked` 依赖外部调用顺序 |
| `features/bookOverview/.../collections/ui/ShelfFolderDragState.kt` | 无问题 | `drop()` 对不支持目标回 `onUnsupportedDrop` 并返回 true（有反馈）；`pointerInput(bookId, drag)` + `finally { if (moved) drag.clear() }` 保证不残留拖拽态；`unregister` 在 `DisposableEffect.onDispose` |
| `features/bookOverview/.../paging/PagedList.kt` | 无问题 | 去重在写状态前完成（注释说明 LazyColumn 重复 key 会崩）；`MAX_PAGES = 200` 兜底无限分页；`pageSize <= 0` 探测模式语义与 `DiscoverContent.kt:57` 注释一致 |
| `features/bookOverview/.../search/BookSearchScreen.kt` | 无问题 | `LaunchedEffect` 的 7 个 key 覆盖所有读取的输入，`target != viewState.filter` 才回调，无自激循环；本地/在线结果分支完备 |
| `features/bookOverview/.../search/BookSearchViewState.kt` | 无问题 | 纯 sealed 状态 |
| `features/bookOverview/.../overview/BookOverviewViewState.kt` | 无问题 | `@Immutable` + `Loading` 常量；`State<BookOverviewItemViewState>` 嵌套在 Map 中由上游保证可观察性 |
| `features/bookOverview/.../bottomSheet/BottomSheetViewModel.kt` | 无问题（低风险） | `kotlinx.coroutines.MainScope()` 未取消，但 `@SingleIn(BookOverviewScope)` 且只做一次性 `items()` 汇总，无长任务；`bookSelected` 每次覆盖 `state`，无累积 |
| `features/bookOverview/.../bottomSheet/BottomSheetItemViewModel.kt` | 无问题 | 纯接口契约 |
| `features/bookOverview/.../bottomSheet/BottomSheetContent.kt` | 无问题 | 纯展示 |
| `features/bookOverview/.../bottomSheet/EditBookBottomSheetState.kt` | 无问题 | 枚举 + 状态容器，8 个条目均有对应 `BottomSheetItemViewModel` 产出方 |
| `features/bookOverview/.../editTitle/EditBookTitleViewModel.kt` | 无问题（低风险） | `check(state.confirmButtonEnabled)` 在 `onConfirmEditTitle` 内，与 `EditBookTitleDialog.kt:27` 的 `enabled` 同源，不会误抛；`MainScope()` 未取消但无长任务 |
| `features/bookOverview/.../editTitle/EditBookTitleState.kt` | 无问题 | `confirmButtonEnabled` 由 `title.trim()` 派生，与对话框和 VM 三处一致 |
| `features/bookOverview/.../editTitle/EditBookTitleDialog.kt` | 无问题 | 纯展示，`enabled` 绑定正确 |
| `features/bookOverview/.../editBookCategory/EditBookCategoryViewModel.kt` | 无问题 | 三个分类各自的可用动作互斥且完备；`book.chapters.first()/last()` 在 `Book.init` 已保证章节数与内容一致 |
| `features/bookmark/.../BookmarkScreen.kt` | **P3** | `SnackbarHostState` + `SnackbarHost` 已接线但 `showSnackbar` 命中 0（死脚手架）；`LaunchedEffect(viewState.shouldScrollTo, onScrollConfirm)` 滚动后回调清空，正确；`SwipeToDismissBox` 只允许 StartToEnd |
| `features/sleepTimer/.../SleepTimerDialog.kt` | 无问题 | `CustomMinutesDialog` 的 `FocusRequester` 在 `LaunchedEffect(Unit)` 请求焦点；`valid` 区间 `1..1440` 与 `coerceIn` 一致；`remember(initialMinutes)` 使重开时重置 |
| `features/sleepTimer/.../SleepTimerViewState.kt` | 无问题 | 单字段状态 |
| `features/support/api/.../SupportViewModel.kt` | 无问题 | `backend.state` 直接 `collectAsState`（非 `remember`，但 `SupportBackend.state` 是稳定 `StateFlow` 属性），无重建问题 |
| `features/onboarding/.../OnboardingCompletionViewModel.kt` | **P2** | `next()` 未 await 持久化就 `setRoot` |
| `features/review/play/.../ShouldShowReviewDialog.kt` | 无问题 | 5 个条件与短路顺序合理；`ChronoUnit.MINUTES.between(...).minutes >= 2.days` 单位换算正确；自身经 `InstallationTimeProvider` 取安装时间，与 `AppInfoProviderImpl.installTime` 逻辑重复（后者即 B-13 的死字段） |
| `features/widget/.../WidgetGraph.kt` | 无问题 | 纯注入接口 |

---

## 5. 死代码候选台账（均附全仓检索命中数）

> 下表共 10 行、对应 **13 个符号**（在线源 5 方法合为一行、WebDAV 4 个 `auto*` 函数合为一行；JSON 台账按符号逐条列出）。全部**位于逐字节未变的 `app/`+`features/` 生产源码内**。属 `core/` 范围或落在已变化文件上的连带项，另见 §5b，不计入。

| 符号 / 位置 | 类型 | 命中数 | 依据 |
| --- | --- | --- | --- |
| `BookOverview.kt:104` `StringsRParameter` | 未使用 import 别名 | 1（= import 行） | 词边界全文计数 |
| `BookOverview.kt:105` `StringsRParameterProvider` | 未使用 import 别名 | 1（= import 行） | 词边界全文计数 |
| `SelectCoverFromInternetViewModel.kt:55` `author == null` 分支 | 恒假条件 | 分支不可达 | `:48` 赋 `content?.author ?: ""`，永不 null |
| `SettingsViewModel.kt:250-253` `catch (OnlineSourceException)` | 重复分支 | 体与 `catch (Exception)` 逐字相同 | 冗余 catch |
| `NavEntryResolver.kt:15` `registeredClasses()` | 仅测试使用 | 生产 1（定义）/ 测试 1 | `NavEntryResolverTest.kt:46` |
| `AppInfoProviderImpl.kt:16-24` `installTime` | 生产零消费 | 生产定义 1 + 接口 1，消费 0 | 与 `InstallationTimeProvider` 重复 |
| `BookmarkScreen.kt:108,113` `SnackbarHostState`/`SnackbarHost` | 死脚手架 | 本文件 `showSnackbar` 0 | 宿无产出方 |
| 在线源设置 5 方法 + 2 对话框（`SettingsViewModel.kt:192-234`、`Settings.kt:419-442`） | 有意休眠（非缺陷） | `showOnlineSource` 恒 `false` | 注释明示"flip to true to bring back" |
| `WebDavBackupViewModel.kt:565-567` `catch (CancellationException)` | 不可达分支 | 无任何 `scope.cancel()` | 连带 P1 |
| `WebDavBackupViewModel.kt:1008,1014,1021,1022` `autoAllBooksChanged`/`autoBookChanged`/`autoSelectAllBooks`/`autoClearBooks` | 无 UI 调用方 | 各 1（定义本身） | `WebDavAutoBackupSettings.kt` 只用 `autoBooksChanged`（`:69`）与 `autoLabelChanged`（`:146`）；这 4 个 `fun` 仅被测试间接覆盖，生产不可达 |

---

### 5b. 死代码连带后果（不计入）

| 符号 / 位置 | 类型 | 命中数 | 为何不计入 |
| --- | --- | --- | --- |
| `cover.search.query.without_author`（`core/strings/src/main/res/values/strings.xml`） | 孤儿字符串资源 | `.kt` 1 处（即 B-02 死分支自身） | 文件在 `core/`（另一代理范围）**且**与初始快照非逐字节一致；作为 B-02 的连带后果登记 |

## 6. 限制（必读）

1. **抽样，非全量**：188 个未变文件中仅审查 **66 个（35.1%）**，**122 个未覆盖**。本报告**不能**用于宣称"未变化生产源码已审查完毕"，只能作为已知限制的**收窄**。
2. **不含 `core/`**：`core/` 下未变生产源码由另一代理负责，本报告未涉及；`app/`+`features/` 与 `core/` 合并后才构成完整结论。
3. **未运行任何测试**：按任务约束未执行 Gradle / ADB / 单测。文中所有"最小验证"均为**建议的验证手段**，未经执行；因此每个问题的**可达性判断是静态推理**，P2/P3 的可达性尤其需要实测确认。
4. **未修改任何代码**：全部结论为只读静态审查；"修复方向"仅作说明，未实施。
5. **死代码判定口径**：以"全仓 `.kt` 文本命中数"为依据，**不含**反射、Metro 生成代码、`@AssistedFactory` 生成代码、XML/资源引用等间接可达路径。因此"命中数 = 1"是**强候选**而非绝对定论（例如 DI 生成的调用方不会出现在源码文本中）。
6. **跳过范围**：纯 UI 样式、常量表、`@Preview` 专用函数、纯数据类（除被引为缺陷证据者）。因此"无问题"不等于"已审"，仅表示在本次抽样判据下未发现缺陷。
7. **`WebDavBackupViewModel` P1 的性质说明**：备份/恢复离开页面后继续执行**可能是有意设计**。本报告陈述的是"与仓内 `CloudDrive*` 既有 `stop()` + `DisposableEffect` 约定不一致，且无注释声明该差异"这一客观事实，不主张必须取消。
8. **范围边界（已修正）**：审查初期曾把 3 项根因位于 `app/src/main/kotlin/voice/app/MainActivity.kt` 的观察记为本次缺陷，随后用逐字节比对确认该文件**已变化**，遂全部移入 §3b 并**不计入**本次结论。这 3 项属既有"137 文件 / 376 hunk 差异审查"范围。教训：任何以"未变文件"为前提的结论，必须逐条回验其根因文件确实未变，不能只在抽样阶段验一次。
9. **时间与工具**：本次审查基于 2026-12-07 工作区快照；若后续有提交改动这些文件，结论需重跑比对（`workspace-baseline.zip` 逐字节比对脚本可复用）。

---

## 7. 机器可读清单

见 `.device-validation/review-fixes-20261207/logs/unmodified-source-audit-b/ledger.json`（含 66 条覆盖记录、**13 条问题**、**13 条死代码候选**，以及分离存放的 `out_of_scope_observations`（3 条）与 `dead_code_consequences`（1 条）、统计与限制字段）。

严重度分布（本次结论内）：P1 × 3、P2 × 3、P3 × 6、INFO × 1（有意休眠）。另有 3 项超出范围观察见 §3b，**不计入**上述统计。
