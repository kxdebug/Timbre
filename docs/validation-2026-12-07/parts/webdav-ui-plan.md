# WEBDAV-UI-01～08 红回归交付

状态：仅新增测试并完成静态读回；本代理没有执行 Gradle/ADB，也没有修改 `features/webdav` 生产实现。全部 24 方法均待主代理实际运行：预期 18 个目标红断言、6 个绿色对照。编译或 fixture 初始化失败不能记为问题复现；只允许主代理确认对应行为红后再修该项。

报告来源：[webdav-ui.md](../../code-review-2026-12-07/parts/webdav-ui.md)。读取架构后沿用现有 Molecule/Turbine + MockK VM 测试模式，真实设备密码/凭据用例使用公开生产页面及贡献到 TestGraph 的实际依赖，不替换全局 graph，不改任何共享 app 文件。

## VM 测试

| 类 | 预期红 / 对照绿 | 范围 |
|---|---:|---|
| [WebDavServersRegressionTest.kt](../../../features/webdav/src/test/kotlin/voice/features/webdav/WebDavServersRegressionTest.kt) | 5 / 2 | 02 保存重入；03 测试旧结果/编辑后旧结果、保存旧成功/旧失败回调。 |
| [WebDavBrowseNavigationRegressionTest.kt](../../../features/webdav/src/test/kotlin/voice/features/webdav/WebDavBrowseNavigationRegressionTest.kt) | 3 / 1 | 05 普通浏览旧成功/旧失败；06 配置 root 的上级不能越界。 |
| [WebDavBackupFolderRegressionTest.kt](../../../features/webdav/src/test/kotlin/voice/features/webdav/WebDavBackupFolderRegressionTest.kt) | 6 / 1 | 05 目录选择旧成功/旧失败；07 初始 loading、子目录 loading、失败目录不能提交，以及保存防重。 |
| [WebDavCacheUsageRegressionTest.kt](../../../features/webdav/src/test/kotlin/voice/features/webdav/WebDavCacheUsageRegressionTest.kt) | 1 / 1 | 08 同一组合页面清理后更新用量；改容量刷新作正对照。 |

VM 并发以 `CompletableDeferred` 和同一 test scheduler 控制完成顺序，不用 sleep。旧响应夹具对取消不配合，检验回调是否仍能污染当前会话/目标；正对照确保当前请求和正常保存仍有效。缓存用例保持同一组合且不改变 maxBytes，在底层清理已完成后直接比较显示值，避免用等候正确值的 timeout 代替具体功能断言。

这些是 JVM 上的真实 VM 行为执行、边界依赖受控；不能写成 MuMu UI 端到端或真实磁盘清理验证。

```text
./gradlew :features:webdav:testDebugUnitTest --tests voice.features.webdav.WebDavServersRegressionTest --tests voice.features.webdav.WebDavBrowseNavigationRegressionTest --tests voice.features.webdav.WebDavBackupFolderRegressionTest --tests voice.features.webdav.WebDavCacheUsageRegressionTest
```

准确方法：

```text
voice.features.webdav.WebDavServersRegressionTest.ui02_repeatedSaveAcceptsOnlyOneSubmission
voice.features.webdav.WebDavServersRegressionTest.ui03_oldConnectionResultCannotUpdateReopenedDialog
voice.features.webdav.WebDavServersRegressionTest.ui03_editingCredentialsInvalidatesPendingConnectionResult
voice.features.webdav.WebDavServersRegressionTest.ui03_oldSaveSuccessCannotCloseReopenedDialog
voice.features.webdav.WebDavServersRegressionTest.ui03_oldSaveFailureCannotWriteErrorIntoReopenedDialog
voice.features.webdav.WebDavServersRegressionTest.control_currentConnectionResultIsPublished
voice.features.webdav.WebDavServersRegressionTest.control_singleSavePersistsAndClosesItsOwnDialog
voice.features.webdav.WebDavBrowseNavigationRegressionTest.ui05_oldBrowseSuccessCannotReplaceLaterParentNavigation
voice.features.webdav.WebDavBrowseNavigationRegressionTest.ui05_oldBrowseFailureCannotReplaceLaterParentSuccess
voice.features.webdav.WebDavBrowseNavigationRegressionTest.ui06_parentAtConfiguredRootCannotBrowseOutsideCredentialScope
voice.features.webdav.WebDavBrowseNavigationRegressionTest.control_browseChildThenParentReturnsToConfiguredRoot
voice.features.webdav.WebDavBackupFolderRegressionTest.ui05_oldFolderSuccessCannotReplaceLaterParentNavigation
voice.features.webdav.WebDavBackupFolderRegressionTest.ui05_oldFolderFailureCannotReplaceLaterParentSuccess
voice.features.webdav.WebDavBackupFolderRegressionTest.ui07_initialLoadingCannotCommitAnUnverifiedDirectory
voice.features.webdav.WebDavBackupFolderRegressionTest.ui07_loadingChildCannotCommitThePreviousDirectory
voice.features.webdav.WebDavBackupFolderRegressionTest.ui07_failedDirectoryCannotBeCommitted
voice.features.webdav.WebDavBackupFolderRegressionTest.ui07_repeatedFolderCommitSavesAndReturnsOnlyOnce
voice.features.webdav.WebDavBackupFolderRegressionTest.control_successfullyLoadedChildCanBeCommitted
voice.features.webdav.WebDavCacheUsageRegressionTest.ui08_clearCacheRefreshesUsageWithoutLeavingThePage
voice.features.webdav.WebDavCacheUsageRegressionTest.control_capacityChangeRefreshesUsageOnTheSamePage
```

## MuMu 上的真实 Compose

独占新增 [WebDavUiRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/WebDavUiRegressionDeviceTest.kt) 和 [WebDavUiDeviceFixtures.kt](../../../app/src/androidTest/kotlin/voice/app/WebDavUiDeviceFixtures.kt)。沿用现有 Runner/TestApp，不改 TestGraph；`createComposeRule` 渲染真实 `WebDavServersScreen`、ViewModel、库、加密和 DataStore。每个用例在操作前断言目标包必须为 `app.timbre.audiobook.validation`。

设备内 loopback MockWebServer 随机端口只提供 UUID 专属 DAV 根，使用合成用户名/密码。正确鉴权返回 207 空目录，错误鉴权返回 401；先通过真实 Client 探测正对照，再检查页面行为。04 通过真实页面创建唯一服务器，保存后重新编辑，不回填旧密码；测试结束仅删除本例唯一服务器记录。没有真实 NAS、宿主代理或 ADB reverse。

| 方法 | 覆盖与预期 |
|---|---|
| `ui01_passwordHasSensitiveSemantics` | 红：真实字段缺少 Password semantics。 |
| `ui01_passwordIsMaskedByDefault` | 红：实际 EditableText 与输入的完整合成密码相同。 |
| `ui04_editWithBlankPasswordTestsTheSavedCredentials` | 红：同一受控 DAV 已接受正确密码，页面真实保存后重新编辑留空却得到鉴权失败。 |
| `control_explicitPasswordConnectionSucceeds` | 绿：页面显式输入相同密码能够测试成功。 |

instrumentation 过滤：

```text
voice.app.WebDavUiRegressionDeviceTest
voice.app.WebDavUiRegressionDeviceTest#ui01_passwordHasSensitiveSemantics
voice.app.WebDavUiRegressionDeviceTest#ui01_passwordIsMaskedByDefault
voice.app.WebDavUiRegressionDeviceTest#ui04_editWithBlankPasswordTestsTheSavedCredentials
voice.app.WebDavUiRegressionDeviceTest#control_explicitPasswordConnectionSucceeds
```

主代理按已构建 APK manifest 中的实际 test package 组装 runner，不使用正式应用包替代。保留 stdout、logcat `WebDavUiRegression` 和 `filesDir/validation-evidence/webdav-ui/<uuid>/*`；每方法在断言前写 JSON、实际页面截图。JSON 记录密码语义、是否完整回显、字段长度、页面结果及请求方法/路径/鉴权匹配布尔/状态，不记录完整 Authorization。

修后必须使用同一方法和行为断言复测；VM 控制依赖与设备真实库的验证层级分别报告。测试里不根据代码行数、字符串搜索或报告结论判定红绿。
