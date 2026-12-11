# SET-02 与 BSH-01/03/06 专项测试交付

主代理已归档 `round5-complete` 并授权 SET-02、BSH-01/03 的最小生产修复；四个所属 feature 生产文件现已交付 READY 固定点并冻结。BSH-06 生产仍冻结，等待实际授权、健康删除和 Main 栈证据。云盘四个生产文件及既有测试继续固定。所有 Gradle、ADB、共享构建、依赖和 manifest 修改由主代理独占；本代理未执行构建或设备命令。

主代理已运行旧生产模块专项：共 10 项，3 PASS、5 业务 FAIL、2 fixture FAIL，XML errors=0，确认 SET-02、BSH-01、BSH-03 共 3 findings／5 红场景。修复版尚未编译或回归；9 项 app 专项尚无可核对的设备结果。4 类模块测试、3 类设备测试及其支持文件均与 `round5-complete` 归档保持逐字节一致，原 oracle 未改。

BSH-04/05/07 仍由 online 负责，BSH-02 由 WebDAV transport 负责；不修改这些范围。所有设备测试只接受 `app.timbre.audiobook.validation`，使用合成书籍、扩展包和设备 loopback。

## 文件与入口

模块专项共 10 个方法：

| 类 | 方法数 | 覆盖 |
| --- | ---: | --- |
| [AddContentImportRegressionTest](../../../features/folderPicker/src/test/kotlin/voice/features/folderPicker/addcontent/AddContentImportRegressionTest.kt) | 3 | SET-02，两种 origin 的健康导入、离页后迟到导航 |
| [BookOverviewUnknownDurationRegressionTest](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/overview/BookOverviewUnknownDurationRegressionTest.kt) | 3 | BSH-01，已知时长健康分类、两种未知时长进度 |
| [ShelfTileOrderBackupRegressionTest](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/collections/model/ShelfTileOrderBackupRegressionTest.kt) | 2 | BSH-03，默认顺序健康往返、手动 tileOrder 往返 |
| [SlowSafDeletionRegressionTest](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/deleteBook/SlowSafDeletionRegressionTest.kt) | 2 | BSH-06，真实 SAF 健康删除、provider 删除调用的 Main 线程检查 |

由主代理运行的模块入口：

```text
:features:folderPicker:testDebugUnitTest --tests voice.features.folderPicker.addcontent.AddContentImportRegressionTest
:features:bookOverview:testDebugUnitTest --tests voice.features.bookOverview.overview.BookOverviewUnknownDurationRegressionTest
:features:bookOverview:testDebugUnitTest --tests voice.features.bookOverview.collections.model.ShelfTileOrderBackupRegressionTest
:features:bookOverview:testDebugUnitTest --tests voice.features.bookOverview.deleteBook.SlowSafDeletionRegressionTest
```

设备专项拆成 3 类、9 个方法，前两类共 7 项不依赖新 provider，可先独立执行：

| 类 | 方法数 | 构造需求 |
| --- | ---: | --- |
| [voice.app.AddContentRegressionDeviceTest](../../../app/src/androidTest/kotlin/voice/app/AddContentRegressionDeviceTest.kt) | 2 | 只读复用已授权 ExtensionDeviceFixtures；合法 JDR、真实磁盘 Store、真实 Navigator |
| [voice.app.BookshelfStateRegressionDeviceTest](../../../app/src/androidTest/kotlin/voice/app/BookshelfStateRegressionDeviceTest.kt) | 5 | BSH-01 三项、BSH-03 两项；独立 Room、真实磁盘 ShelfCollectionsStore/Contributor |
| [voice.app.BookshelfDeletionRegressionDeviceTest](../../../app/src/androidTest/kotlin/voice/app/BookshelfDeletionRegressionDeviceTest.kt) | 2 | 独立 BSH-06；专有 provider/receiver、真实 DeleteBookViewModel 与 Main 心跳/栈 |

专有支持文件为 [BookshelfStateDeviceFixtures](../../../app/src/androidTest/kotlin/voice/app/BookshelfStateDeviceFixtures.kt)、[BookshelfDeletionDocumentsProvider](../../../app/src/androidTest/kotlin/voice/app/BookshelfDeletionDocumentsProvider.kt)、[BookshelfDeletionDeviceComponents](../../../app/src/androidTest/kotlin/voice/app/BookshelfDeletionDeviceComponents.kt)。不修改复用的 [ExtensionDeviceFixtures](../../../app/src/androidTest/kotlin/voice/app/ExtensionDeviceFixtures.kt)、[DataRepositoryDeviceFixtures](../../../app/src/androidTest/kotlin/voice/app/DataRepositoryDeviceFixtures.kt) 或 [OnlineDeviceFixtures](../../../app/src/androidTest/kotlin/voice/app/OnlineDeviceFixtures.kt)。

## SET-02

设备方法：

```text
SET02_backSuppressesLateDefaultImportRootReplacement
SET02_backSuppressesLateOnboardingCompletionNavigation
```

模块层使用实际 AddContentViewModel 和受控 ExtensionManager 边界，不把它称为真实 JDR 安装。设备层对每种 origin 先在独立目录成功安装合法 JDR，确认脚本文件、registry 和导航命令，然后在另一个独立目录发起真实 loopback HTTP 下载。等真实请求进入 gate 后调用 back、观察真实 GoBack，再放行响应，等待实际导入 Job 及 Main 调度屏障；要求之后不再 SetRoot 或 GoTo。

Default 的健康结果是 SetRoot(BookOverview)，Onboarding 是 GoTo(OnboardingCompletion)。使用既有 internal 入口反射，没有生产测试开关。ExtensionDeviceFixtures 的隔离 Application 用于 URL；本测试未覆盖本地 SAF URI 导入。gate 事件和合成输入保留在原 extension 证据目录，导航与安装结果另写 JSON。

## BSH-01

设备方法：

```text
BSH01_knownDurationsKeepThreeCategoriesAfterRoomRoundTrip
BSH01_unknownLaterChaptersDoNotMarkTheBookFinished
BSH01_laterUnknownDurationChapterCountsAsStarted
```

每个红例先在真实 Room 中写入三章已知 60 秒书籍，清理 repository cache 后重新读取，确认 NOT_STARTED/CURRENT/FINISHED 三类。红场景分别为 durations=[10000,0,0]、首章 position=5000，以及 durations=[0,0,0]、第三章 position=0；均要求实际 category 返回 CURRENT。旧生产 JVM 专项已确认两项分别实际返回 FINISHED 和 NOT_STARTED；已知时长健康控制通过。上述 Room 设备集成仍待执行，不能把 JVM 结果代作设备证据。

设备记录实际章节 ID、duration、当前索引和位置、合计 position/duration、期望及实际 category。它是 Room/分类组件集成，不是书架截图或完整 UI 自动化。

## BSH-03

设备方法：

```text
BSH03_defaultFolderOrderAndMembershipSurviveDiskBackup
BSH03_manualTileOrderSurvivesDiskBackup
```

真实 Store 创建 A/B，各含一本选中书。健康前置走 Contributor.save/restore 到新目录，确认 A/B 顺序与两条成员关系。之后使用实际 reorderTiles([B,A], knownKeys)，先确认实际 shelfTiles 投影为 B/A，再备份恢复到另一空 Store，要求实际投影仍为 B/A，成员关系保持。

Contributor 通过公开 ShelfCollectionsBackupGraph 获取；设备只读反射内部 shelfTiles。oracle 比较实际展示顺序，允许修复采用 collections 投影顺序或显式备份 tileOrder，避免绑定某一种实现。每个被备份文件夹都有有效成员，未引入空文件夹备份争议或云账号迁移语义。

## BSH-06

设备方法：

```text
BSH06_healthySafDeletionDeactivatesRoomAndKeepsMainResponsive
BSH06_slowSafDeletionKeepsRealMainHeartbeatRunning
```

模块层用 Robolectric 的真实 Main Looper、DeleteBookViewModel、ContentResolver/DocumentFile 与 DocumentsProvider。注入 Main 的调度器明确在该 Looper 线程运行，IO 使用真实 Dispatchers.IO；健康查询/删除先通过，再用有限 gate 捕获 provider 删除所在 Looper。非 oracle 的 repository、注册和 scanner/cache 边界由受控 mock/fake 提供，未复制 VM 删除逻辑。

设备层不用 mockk-android。使用真实 DeleteBookViewModel、独立真实 Room、磁盘 ShelfCollectionsStore、真实 SAF adapter、真实 Main Handler；未进入的在线分支只读复用 OnlineDeviceFixture 的隔离 manager/store/cache，不调用 resume/prefetch。扫描触发器为独立实例，MediaScanner 克隆后改用本例 content repo 与 reporter，输入目录始终为空、hasRegisteredFolders=true；cover lookup 只接收本例删除后的空活动书籍列表。实际分析、扫描和在线下载不属于本项 oracle，组件关闭时取消其任务。

原 adoptShell MANAGE/provider.call 控制面已由主代理在 MuMu 证实失效（scanner 全部在 Before 权限拒绝，不能计业务红）；本测试不复制它。新的专有控制面采用同测试 APK UID 的显式 ordered BroadcastReceiver。随机 session nonce、固定 validation 目标、回显 requestNonce/controlPackage；仅 receiver 自己的 Context 调用同 UID provider。driver 使用独立 HandlerThread 收结果，Main 被删除阻塞时仍能 status/release。

主代理已确认在 test APK manifest 注册：

- provider：voice.app.BookshelfValidationDocumentsProvider，authority=${applicationId}.bookshelf-documents，exported=true、grantUriPermissions=true、permission=android.permission.MANAGE_DOCUMENTS。
- receiver：voice.app.BookshelfFixtureControlReceiver，exported=true，不带 MANAGE 权限；ACTION=voice.app.action.BOOKSHELF_FIXTURE_CONTROL。

provider 只管理当前随机 BSH06 树，声明 FLAG_SUPPORTS_DELETE、实现 isChildDocument。先主动 drop 继承的 shell 身份；只向 validation 包和当前树授予 READ|WRITE|PERSISTABLE|PREFIX。客户端 takePersistable READ|WRITE，确认两种持久授权，再以普通身份做真实查询和删除。新授权链仍待设备验证，不能预先称为通过。

每个慢删红例先完整执行健康删除，确认实际 provider 删除一次、Room 停用、注册和文件夹成员移除、Main 心跳响应。慢例等实际 DeleteBookViewModel 删除进入 provider gate，再向真实 App Main 投递心跳，在 350ms 窗口内记录是否执行及 Main 完整线程栈，先写证据再释放 gate，等待真实 VM 完成。

gate 最长 3 秒且 finally 释放。只有授权/健康前置均通过、gate 未过期，心跳失败时栈还包含真实 DeleteBookViewModel 和 DocumentFile.delete，才可把最终心跳断言计为 BSH-06 业务红。缺少栈归因、授权、provider 入口或 gate 超时都属于夹具问题。该测量不证明已经发生 ANR。

## 证据与后续

设备参数 setRunLabel、bookshelfRunLabel 用于独立 JSON 文件名，默认 unspecified。目标包 files/audit-evidence 下保存 SET02-<origin>-<control/back>-<label>.json、BSH-01/03/06-<scenario>-<label>.json。BSH-06 同时保留 gate 栈/心跳和 completed 状态；辅助输入与 gate 事件沿用 extension 证据目录。本代理专有临时目录和当前 grant 在 finally 清理，复用夹具按其 close() 约定关闭；审计证据保留。

## 已核对的旧生产 JVM 结果与 READY 修复

旧生产 XML 位于 `.device-validation/review-fixes-20261207/logs/round5-isolated-old-production-ui-scanner-01-junit/`，由主代理执行，本代理回读并核对前置和异常归因：

| 范围 | 旧生产结果 | 证据边界 |
| --- | --- | --- |
| SET-02 | 3 tests：1 PASS、2 业务 FAIL | 两种 origin 的健康导入导航通过；离页后 GoBack 已发生，迟到 SetRoot/GoTo 断言失败。 |
| BSH-01 | 3 tests：1 PASS、2 业务 FAIL | 已知时长三类健康控制通过；未知时长两种章节位置均被误分类。 |
| BSH-03 | 2 tests：1 PASS、1 业务 FAIL | 默认顺序健康往返通过；源展示 B/A，恢复变成 A/B，恢复数量、无 warning 和成员关系断言先通过。 |
| BSH-06 | 2 tests：2 fixture FAIL | 均在健康 `document.exists()` 前置失败；尚未构造删除 VM，未到 gate 或 Main 线程 oracle，零业务证据。XML 无底层 query 异常，不能断言是权限拒绝。 |

全部 10 项 XML errors=0。BSH-06 的宿主 fixture 与生产继续冻结；新的设备授权链也尚无通过结果。

主代理归档 `round5-complete` 后明确授权 SET-02、BSH-01/03，修复只涉及四个 feature 生产文件：

| 文件 | 修复行为 |
| --- | --- |
| [AddContentViewModel.kt](../../../features/folderPicker/src/main/kotlin/voice/features/folderPicker/addcontent/AddContentViewModel.kt) | attach/stop 和页面代次只允许当前页面处理导入导航、错误；back、enter、WebDAV 跳转及 dispose 会失效旧回调。底层安装继续按事务规则完成，取消异常重新抛出。 |
| [AddContent.kt](../../../features/folderPicker/src/main/kotlin/voice/features/folderPicker/addcontent/AddContent.kt) | DisposableEffect 进入 attach、退出 stop，兼容 retained VM 返回重入。 |
| [BookOverviewCategory.kt](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewCategory.kt) | 未开始要求首章且章内位置为零；完成要求末章、该章时长已知且进入原 5 秒阈值。 |
| [ShelfCollectionsBackupContributor.kt](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsBackupContributor.kt) | save 按实际 shelfTiles 文件夹顺序输出，保留原 schema、选择范围、成员关系和空文件夹规则。 |

与归档基线比较的完整差异为 [bookshelf-fixes.patch](bookshelf-fixes.patch)，SHA-256 `3397edfc2b769d06edca7bb46e784fa8ad4b0234fad50e4857a2db7139ce3d59`。[bookshelf-fixes-manifest.json](bookshelf-fixes-manifest.json) 记录归档 SHA、四个生产文件前后 SHA，以及 11 个冻结文件逐字节一致的核对结果。Contributor 为 untracked，已用归档差异审查；不能用普通 git diff 空结果代替。源码回读、反射入口核对和 `git diff --check` 已完成，修复版尚未编译或执行测试。

主代理后续先复跑上文三项已修复问题的原模块类，共 8 方法，再运行既有保护：

```text
:features:bookOverview:testDebugUnitTest --tests voice.features.bookOverview.BookOverviewCategoryTest --tests voice.features.bookOverview.collections.model.ShelfCollectionsBackupTest
```

设备方面由主代理归档源码/APK SHA、补采旧生产的相同 7 项无 provider 专项，再以原 oracle 验证修复红→绿。9 项 app 专项目前无可核对的设备结果；ADB exit 0 不能代替测试通过。BSH-06 须先取得健康授权、真实查询/删除、未过期 gate 和包含实际 VM/DocumentFile.delete 的 Main 栈，才可讨论生产修复。云盘修复版模块回归仍以 [cloud-plan](cloud-plan.md) 的待执行项为准。
