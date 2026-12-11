# 死代码 / 无效代码 / 臃肿代码 全仓扫描汇总

这是应"审查了这么久，有什么遗留下来的垃圾代码、无效代码和臃肿代码"要求做的专项排查。两个代理并行扫描了 `core/`（359 个生产文件、35,736 行、23 个模块）和 `app/`+`features/`+`navigation/`（192 个未变文件 + 24 个新候选）。**全程静态扫描，未运行 Gradle/ADB/测试，未改动任何代码。**

详细清单见 [core 报告](deadcode-scan-core.md) 与 [app/features 报告](deadcode-scan-app-features.md)。

## 总体结论

代码库整体是**干净的**：`@Suppress("unused")` 零处，注释掉的代码块 0 处，没有靠注解掩盖死代码。但确实遗留了一批可以安全清理的垃圾。

| 类别 | core | app/features | 合计 |
|---|---|---|---|
| 死代码 | 19 | 24（新）+ 12（复核成立） | 55 |
| 无效代码 | 3 | 含在 24 内 | — |
| 臃肿代码 | 14 | 43（23 超长 + 20 深嵌套） | 57 |
| **建议删除** | 17 | 若干 | **约 30** |
| 仅记录不建议动 | 19 | 14 类 | 33 |

## 一、最该清理的（零风险，建议删）

这些是**确定可删**、删了不改变任何行为：

1. **`PlaybackService.kt:56` `teardownScope`** — 只写不读的死字段（L64/L78 写入，0 次读取）。真正的取消用局部变量 `releaseScope`。
2. **`AppInfoProviderImpl.kt:16-24` `installTime`** — 生产代码零消费。且与 `InstallationTimeProvider.kt:12-21` 的 PackageManager 逻辑**逐字重复**，两份将来会漂移。
3. **`BookOverview.kt:104,105`** — 两个未使用的 import 别名（`StringsRParameter`、`StringsRParameterProvider`）。
4. **`UserAgentFeatureFlagQualifier.kt`（features/cover 整个文件）** — 重复定义且零引用。真正的定义在 `core/featureflag/FeatureFlagBindingContainer.kt:102`，`CoverModule.kt:15` 显式 import 的是 core 版。删掉反而消除一个隐患：将来若有人删掉那行 import，这个文件会"复活"并静默改变注解解析目标。
5. **`SettingsViewModel.kt:250-253`** — `catch (OnlineSourceException)` 与 `catch (Exception)` 分支体**逐字相同**，冗余。
6. **`ShelfCollectionCards.kt:91` `cloudDriveNames()`** — 全仓零调用。
7. **`BookmarkScreen.kt:108,113`** — `SnackbarHostState`/`SnackbarHost` 已接线但从不 `showSnackbar`，死脚手架。
8. **11 行未使用 import** — `ShelfLibraryContent.kt`(6)、`ShelfOrganizeDialogs.kt`(2)、`ExtensionsViewModel.kt`(2)、`WebDavBackupScreen.kt`(1)、`AutoBackupLifecycleInitializer.kt`(1)、`CloudDriveLibrary.kt`(1)、`StoreModule.kt`(1 重复)、`OnlineBookCacheManager.kt`(6)。
9. **`WebDavBackupViewModel.kt:1008,1014,1021,1022`** — 4 个 `auto*` 函数无 UI 调用方。
10. **5 条 `cloud_drive_*` 孤儿字符串** — `strings.xml:704-708`，仓库文档也已独立记为死字符串。

## 二、无效代码（永不生效）

- **`WebDavBackupViewModel` 的 13 处 `catch (CancellationException)`** — 根因是 L181 的 `MainScope` 从未被取消（全文件 `scope.cancel()` 命中 0），所以这些分支不可达。**但这不是删 catch 就完事**：这本身是个 P1 缺陷（协程永不取消），应该修的是加 `stop()`/`DisposableEffect`，而不是删掉防御代码。
- **`SettingsViewModel.saveVerified`** — `verify()` 返回值被丢弃（L244 用 `.let { }` 吞掉）。

## 三、臃肿代码（最值得重构）

1. **`OnlineBookCacheManager.runCaching` — 269 行、嵌套 7 层**（`core/online/.../OnlineBookCacheManager.kt:516`），全 core 最长。
2. **`DiscoverContent` — 274 行、嵌套 9 层**（`features/bookOverview/.../discover/DiscoverContent.kt:104`），单个 Composable 塞了 14 个 `remember` + 3 个 `LaunchedEffect` + 分页 + 错误处理 + UI，是"Composable 承担 ViewModel 职责"的典型。
3. **百度 vs 天翼 `resolveFinalDownloadUrl` 逐字重复 42 行** — `BaiduDriveProvider.kt:206` vs `TianyiDriveProvider.kt:241`。
4. **3 个逐字相同的 Switch 行 Composable**（`PlayerSettings.kt:256`、`:279`、`AutoRefreshWifiRow.kt:18`，各 21 行，仅 2 个字符串资源不同）—— 同属 `:features:settings`，**零模块依赖变更，是最安全的合并项**。
5. 另有 4 份逐字相同的 `shouldShowImage()`、15 个文件复制同一段返回按钮骨架。

## 四、看起来像死代码但**绝对不能删**（重要）

这是本报告最有价值的部分——grep 判死在这里会踩雷：

1. **15 个 `NavEntryProvider` 工厂函数** — 各命中 1（仅定义行），但带 `@Provides @IntoSet`，由 Metro 生成 `Set<NavEntryProvider<*>>`。源码里永远看不到调用方，**删掉会静默丢失整个页面**。
2. **Media3 通知图标 4 个 drawable** — 零 `R.drawable.*` 引用，但 `drawables.xml` 定义成 `media3_notification_*` 别名，Media3 **运行时按资源名查找**。删了通知栏图标变空白且**编译期不报错**。
3. **34 个 Room `Migration*` 类** — 零调用方，但经 `@ContributesIntoSet` 进迁移链，删任何一个都会让老用户升级崩库。
4. **`PlayButton.kt:16,19` 的 `getValue`/`setValue` import** — 扫描器初判"未使用"，实际是属性委托（`var pending by remember`）必需，删掉直接编译失败。这是本次最险的误判。
5. **`playback.action.play_pause` 等资源** — `.kt` 命中 0，但被 `widget.xml`、`shortcuts.xml` 引用，是活的。
6. **`Destination.FolderPicker`/`CoverFromInternet`** — 无导航入口，但有 `NavEntryProvider` 注册且受测试约束。"无入口"是产品未接线，不是死代码。

## 五、对既有审查的修正

复核此前 [unmodified-source-audit-round8-b.md](unmodified-source-audit-round8-b.md) 的 13 条死代码候选：**12 条仍成立，1 条已失效**。

失效的是 B-02（`SelectCoverFromInternetViewModel` 的 `author == null` 恒假分支）——那正是我修 P1 时改掉的，现在 `loaded.author.isEmpty()` 分支可达，`cover_search_query_without_author` 从孤儿字符串变成有效使用。

同时纠正前报告的口径：`app/`+`features/` 未变文件实为 **186**（非 188），加 `navigation/` 共 192。

## 六、限制

- 静态扫描，未运行构建或测试，可达性判断为静态推理。
- 资源死亡判断只看 Kotlin 会误判（已被 `playback.action.play_pause` 反例证实），因此孤儿字符串只登记不建议删。
- `features/` 只覆盖未变文件；29 个已变化文件未纳入。
- 未评估删除后的编译与测试影响——实际删除应逐个跑对应模块单测。
