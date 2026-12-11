# Round 6：18项仅宿主回归的设备验证缺口

本报告为只读核查后的建议，不记录新的设备通过。未运行 Gradle 或 ADB；未修改生产源码、测试、矩阵或 README。

## 结论与证据边界

当前矩阵中以下18项均为 `fixed_host_component_regression_passed_device_regression_pending`，各项 `deviceEvidence` 为空。核对当前 app AndroidTest 源码、集成源码归档及 APK 后，**可直接补跑以覆盖这18项目标的现成设备方法为0**。SCN-04、SCN-08有相近设备夹具控制，但控制已通过，不包含目标业务调用及断言，不能升级为发现项通过。

- [矩阵](../matrix.json)与[验证说明](../README.md)：本次读取时 README 已记录到 #33。#33 的 fresh211=210通过/1失败为文档已有结果，本核查未重新检验其原始 XML。唯一该批失败仍为 CLOUD-02，不能表述为完整单测全绿。
- [集成源码归档](../../../.device-validation/review-fixes-20261207/round6-recovery-integrated-source.zip)：1088项，SHA256 `774e1770f1a391fbfb3500c342ffd759e90f4932508783fea042b792d347063e`。
- [app APK](../../../.device-validation/review-fixes-20261207/round6-recovery-integrated-app.apk)：63,032,655 bytes，SHA256 `6f2d78f65e36fa1f9fcc2d6adc72e74af73eb7a3753b3b4e64928406d7c5bf5d`。
- [test APK](../../../.device-validation/review-fixes-20261207/round6-recovery-integrated-androidTest.apk)：19,205,144 bytes，SHA256 `01ea6933136488da0a3d91af718633a9740618fab479e0b3081098e8cf568e3e`。
- [工件绑定](baseline-diff-audit-round6-final-increment-01-artifact-binding.json)。67个 AndroidTest Kotlin/Java 文件与归档逐字节一致。直接解析实际 test APK 的 DEX `class_defs` 确认下列 Scanner、WebDavUi、CoverCrop 类存在；未用“源码在ZIP”推断APK包含。两个APK均未发现类名含 `AskForReviewDialog` 的定义。

这里的 APK 检查是类定义检查；不将其包装为逐方法 DEX 反编译。下表精确方法来自已核对的源码。设备夹具控制的实际执行另有 raw 日志支撑。

## 当前设备类实际覆盖

| 现有类（均为 `voice.app`） | 已有精确方法 / 范围 | 与18项的差距 |
|---|---|---|
| `ScannerRegressionDeviceTest` | `fixtureExposesOpaqueIdsAndRealReadableAudio`；`fixtureCanGrantAndRevokeOnlyTheValidationTree`；另外覆盖 SCN-03、SCN-05 的方法 | 前者只读 provider 的 Chapter1/2、opaque ID 99/10及 RIFF；未调用 ChapterParser。后者仅同一 root 的 grant/revoke；未扫描、未查 Room active。 |
| `WebDavUiRegressionDeviceTest` | `ui01_passwordHasSensitiveSemantics`、`ui01_passwordIsMaskedByDefault`、`ui04_editWithBlankPasswordTestsTheSavedCredentials`、`control_explicitPasswordConnectionSucceeds` | 覆盖 UI-01/UI-04及健康控制，不覆盖 UI-02/03/05/06/07/08。 |
| `CoverCropRegressionDeviceTest` | `SET01_sameImageDifferentCropReturnsSelectedPixels` | 覆盖 SET-01 裁剪缓存，没有 CoverSaver 调用，不能覆盖 SET-03。 |

源码：[Scanner测试](../../../app/src/androidTest/kotlin/voice/app/ScannerRegressionDeviceTest.kt)、[Scanner夹具](../../../app/src/androidTest/kotlin/voice/app/ScannerDeviceFixtures.kt)、[WebDAV UI测试](../../../app/src/androidTest/kotlin/voice/app/WebDavUiRegressionDeviceTest.kt)、[裁剪测试](../../../app/src/androidTest/kotlin/voice/app/CoverCropRegressionDeviceTest.kt)。对应三份测试源码 SHA256 分别为 `bc96ae5894c81f6fe6b5895d6c64fb5c06e9a4ced20ddd181d0499f83e2ed0ee`、`860b7253641dd5774f0f6583eae1142a26087992e795c0dc7778a0b8a1fb2bdf`、`ad8f633a498550b467cb0971ec29355a8d92bfbf72cac2df98c2e02e76ff403a`。

[设备批次15原始日志](../../../.device-validation/review-fixes-20261207/logs/device-round6-integrated-provider-migration-15.txt)中，第7/14行是 opaque IDs 控制、第21/28行是 grant/revoke 控制；该批 `OK (16 tests)`。因此不建议为这18项在当前APK重复跑这两个已过控制。

现有 `ScannerDeviceFixtures.configure(failMetadata, failChildren, flat)` 支持一棵树的元数据/枚举故障及 flat 配置；尚缺双注册根和 open 故障能力。下述迁移计划需增加有目标的设备夹具，不能仅重命名控制。

## 18项逐项缺口与最小目标

下表“宿主参考”中的方法均**不是当前可运行的设备方法**，只用于保留既有 oracle。每一项的当前APK结论均为“无目标设备方法”；有相近控制者单独标明。

| ID | 宿主参考精确类/方法 | 当前APK与最小设备补足 |
|---|---|---|
| SCN-01 | `voice.core.scanner.ScannerIoCancellationRegressionTest.cancellationDuringPartialAcquisitionReturnsEveryPermit`；`repeatedCancelledWaitersDoNotBlockTheNextAnalysis` | 无目标方法。设备执行生产 I/O permit/取消路径，用可控挂起读流制造部分获取后取消；断言所有 permit 归还及下一次分析可完成，避免只以超时结束代替资源断言。 |
| SCN-02 | `voice.core.scanner.mp4.Mp4RegressionTest.truncatedKnownBoxDoesNotAllocateItsDeclaredPayload` | 无目标方法。设备复用32字节截断输入声明8MiB的生产解析路径，记录最大请求缓冲，要求≤64KiB并正常拒绝截断。它验证分配边界，不证明真实设备发生或避免过OOM。 |
| SCN-04 | `voice.core.scanner.ScannerRegistrationRegressionTest.SCN04_partialLostPermissionCannotDeactivateAStillRegisteredBook` | 只有已过 grant/revoke 控制。增加双注册根、其中一个失授权的 provider/注册快照，运行生产扫描，查真实 Room：仍由有效注册根覆盖的书不可变 inactive；保留 folders/registeredUris/unresolvedUris 区分。 |
| SCN-06 | `voice.core.scanner.MediaScannerTest.failedChapterIsKeptWhenSuccessfulFilesOutnumberTheOldBook` | 无目标方法。provider/真实 Room 初始化A/B/C，加入D/E并让B元数据或打开失败，执行 MediaScanner 后必须保留A/B/C/D/E。现有故障能力应按生产读取点适配，不能假设 failMetadata 自动等于章节解析失败。 |
| SCN-07 | `voice.core.scanner.ChapterParserRegressionTest.batchEndingInFailureNeverPublishesAnUnstoredChapter` | 无目标方法。以足够条目触发批边界，在末尾注入失败，运行生产 ChapterParser并收集发布结果；逐项查询真实持久层确认已保存，明确覆盖旧悬空019。 |
| SCN-08 | `voice.core.scanner.ChapterParserRegressionTest.opaqueSafIdsDoNotOverrideDisplayNameOrder`；`nestedSafFoldersKeepTheirDisplayPathOrder` | 只有已过 opaque provider 控制。通过真实 ContentResolver/provider调用生产 ChapterParser，验证展示名顺序及嵌套展示路径顺序；原控制只证明夹具输入成立。 |
| SCN-09 | `voice.core.scanner.mp4.Mp4RegressionTest.chapterTrackFixtureIsReadableWithoutChplFallback`；`nonContiguousTrackIdResolvesItsOwnChapterTables` | 无目标方法。将合法 rechunked MP4健康夹具和 track ID 2→7变体送入设备生产解析；健康必须得到108章、变体章节一致，不能靠 chpl fallback 通过。保留历史坏夹具失败。 |
| SCN-10 | `voice.core.scanner.mp4.Mp4RegressionTest.chapterLengthAndTitleAreReadFullyAcrossOneByteReads`；`chapterTitleLengthIsUnsigned` | 无目标方法。设备生产解析使用每次1byte受控流及40,000长度标题；断言完整标题/长度。属于设备解析组件回归，不能扩展为所有媒体格式E2E。 |
| SCN-11 | `voice.core.scanner.MatroskaRemoteRegressionTest.SCN11_authenticatedRemoteMatroskaRetainsLocalChaptersAndTags`；`SCN11_authenticatedRemoteMatroskaRetainsLocalEmbeddedCover` | 无目标方法。设备内受控HTTP要求认证，真实本地/远端 Matroska 走生产分析路径，比较章节、标签及嵌入封面；记录请求认证及响应，不接触外部服务。 |
| SCN-12 | `voice.core.scanner.CoverFailureRegressionTest.SCN12_transientEmbeddedCoverIoFailureIsRetriedWithoutChangingFileMetadata`；`SCN12_legacyNoArtMarkerDoesNotSuppressRecoveredEmbeddedCover` | 无目标方法。真实设备文件/生产封面读取链制造一次I/O失败，文件元数据保持不变后重试；再放入legacy no-art marker验证恢复，记录图片结果和marker，不以夹具故障触发本身为通过。 |
| WEBDAV-UI-02 | `voice.features.webdav.WebDavServersRegressionTest.ui02_repeatedSaveAcceptsOnlyOneSubmission` | 当前类仅UI01/04。真实Compose保存表单+延迟可控保存依赖，连续提交，断言持久保存只发生一次；保留单次保存健康对照。 |
| WEBDAV-UI-03 | `voice.features.webdav.WebDavServersRegressionTest.ui03_oldConnectionResultCannotUpdateReopenedDialog`；`ui03_editingCredentialsInvalidatesPendingConnectionResult`；`ui03_oldSaveSuccessCannotCloseReopenedDialog`；`ui03_oldSaveFailureCannotWriteErrorIntoReopenedDialog` | 无目标方法。Compose实际关闭/重开或编辑凭据，按控制顺序释放旧请求的成功/失败；验证新弹窗状态、错误文字及可见性，再验证当前请求能正常更新。 |
| WEBDAV-UI-05 | `voice.features.webdav.WebDavBrowseNavigationRegressionTest.ui05_oldBrowseSuccessCannotReplaceLaterParentNavigation`；`ui05_oldBrowseFailureCannotReplaceLaterParentSuccess`；`voice.features.webdav.WebDavBackupFolderRegressionTest.ui05_oldFolderSuccessCannotReplaceLaterParentNavigation`；`ui05_oldFolderFailureCannotReplaceLaterParentSuccess` | 无目标方法。浏览页面和备份目录选择器各测旧请求晚到，真实Compose导航到父目录后释放旧成功/失败；两条业务入口不能互相替代。 |
| WEBDAV-UI-06 | `voice.features.webdav.WebDavBrowseNavigationRegressionTest.ui06_parentAtConfiguredRootCannotBrowseOutsideCredentialScope`；`control_browseChildThenParentReturnsToConfiguredRoot` | 无目标方法。配置非服务器根路径，真实页面返回父级，检查请求未越配置根及UI仍在根；子目录→父目录健康路径正常。 |
| WEBDAV-UI-07 | `voice.features.webdav.WebDavBackupFolderRegressionTest.ui07_initialLoadingCannotCommitAnUnverifiedDirectory`；`ui07_loadingChildCannotCommitThePreviousDirectory`；`ui07_failedDirectoryCannotBeCommitted`；`ui07_repeatedFolderCommitSavesAndReturnsOnlyOnce`；`control_successfullyLoadedChildCanBeCommitted` | 无目标方法。Compose目录选择器分别处于初载、子目录加载、失败及成功；前三者不能提交，成功连点只保存/返回一次。不能仅断言按钮颜色，应检查写入及返回次数。 |
| WEBDAV-UI-08 | `voice.features.webdav.WebDavCacheUsageRegressionTest.ui08_clearCacheRefreshesUsageWithoutLeavingThePage`；`control_capacityChangeRefreshesUsageOnTheSamePage` | 无目标方法。设备真实缓存文件及页面，清理后留在当前页核验用量刷新；容量更改同页更新作控制。避免仅用fake计数冒充真实缓存删除。 |
| SET-03 | `voice.core.scanner.CoverFailureRegressionTest.SET03_outputIoFailureKeepsTheOldCoverAndItsMarkers`；`SET03_failedDatabaseCommitKeepsOldCoverAndCleansStaging`；`SET03_encoderReturningFalseCannotPublishAnEmptyCover`；`SET03_successfulSaveCommitsTheImageBeforeRemovingTheOldCover` | 当前CoverCrop方法只覆盖SET01。设备真实文件+CoverSaver及可控失败边界，分别输出失败、数据库提交失败、encoder false；旧图片及marker保留、staging清理、无空图发布；健康保存验证先提交新图再删旧图。数据库失败需经真实仓库接口注入，明确组件级故障范围。 |
| SHUI-03 | `voice.features.review.AskForReviewDialogSemanticsTest.SHUI03_eachRatingHasAnAccessibleNameRoleAndSelection`；`SHUI03_accessibleSelectionUpdatesStateAndSubmitsThatRating`；控制 `controlSHUI03_existingVisualInputsAlreadySubmitTheChosenRating`、`controlSHUI03_denyDoesNotSubmitDefaultRating` | 两个当前APK都没有AskForReviewDialog类定义，不能在Free APK直接补跑真实评分界面。需为review.play建立独立仪器承载，或由lead安排测试专用承载，执行生产Compose对话框并注入回调；检查每个评分的可访问名称/角色/选中状态、语义选择提交正确评分、拒绝不提交。无需真实Play服务。 |

SHUI-03构建约束：[app构建配置](../../../app/build.gradle.kts)使用 `playImplementation` 对应 review.play、`freeImplementation` 对应 review.noop；[review.play构建配置](../../../features/review/play/build.gradle.kts)目前仅有宿主 Compose test 依赖及 debug test manifest，没有现成 androidTest 方法或完整仪器承载。宿主 Robolectric 结果不能当成设备结果；不应为此改正式 flavor、签名、发布或引入 feature→feature 依赖。

## 建议的最小下一批

所有新增方法名称待实现后确定；下列是任务范围，不是声称存在的可执行类或命令。每批均先完成目标测试及正控制、构建新的验证APK、记录新hash/source绑定，然后由lead按实际类/方法过滤运行并用新label/UUID保存raw。当前APK没有这18项可直接补跑的目标。

1. **先补 SCN-08：**复用现有opaque/nested provider并接入生产 ChapterParser，新增顺序断言。它对现有夹具的增量最小，也能直接消除“控制已过但业务未跑”的缺口。接着补SCN-04的双根及真实Room断言；两项可共享provider设施，但需分别记录结果。
2. **解析组件批 SCN-02/09/10：**复用已通过的宿主媒体输入，建立设备解析测试；健康108章、短读、unsigned及缓冲上限分别断言。此批不依赖全应用导航，可独立实现和执行。
3. **WebDAV组件批：**先UI-02/03共用表单延迟依赖；再UI-05/06/07共用目录请求控制；UI-08单独接真实缓存。设备跑生产Compose状态与交互，必要时用受控HTTP验证路径和认证；明确依赖fake只控制时序，不声称外部服务器E2E。
4. **Scanner持久化/故障批：**SCN-06/07共用真实Room及provider失败能力；SCN-12/SET-03共用真实文件和封面失败注入。SCN-01另补取消资源断言，SCN-11另补认证HTTP/Matroska对照，避免把不同故障窗口混成单一通过。
5. **SHUI-03独立承载批：**先明确review.play的仪器测试构建入口，再验证生产评分UI；它不应阻塞Free验证APK中其余项目，也不能由noop分支绿色结果替代。

最小可交付的下一次设备运行是第1批中的SCN-08两种顺序目标（及健康对照），不是18项无差别全量重跑。任何通过首先只能升级为对应设备组件范围；完整用户路径、外部服务或真实厂商兼容性仍须另证。保留既有历史失败与CLOUD-02合同未确认状态，不为获得绿色结果修改oracle。
