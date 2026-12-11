# Round6 书架宿主测试夹具诊断与最小修复

状态：仅两个已授权测试文件修改，生产代码零修改，源码已冻结交给 lead。未运行 Gradle 或 ADB；本记录是静态依据和待执行修复，不是三例修后通过报告。

## #29 实际失败与分类

[全量输出](../../../.device-validation/review-fixes-20261207/logs/round6-voice-unit-continue-29.log) 的第1087–1121行记录 bookOverview 共196方法、3失败。下述原始 XML 已独立复制，避免后续运行覆盖。

- [SlowSaf 原 XML](../../../.device-validation/review-fixes-20261207/logs/round6-bookshelf-host-fixture-diagnosis-01/TEST-voice.features.bookOverview.deleteBook.SlowSafDeletionRegressionTest.xml)：两方法都在原第98行 `document.exists()==false` 的健康前置失败。slow 方法位于其第一轮 `slow=false`，没有构造第119行 ViewModel，没有实际删除或到达 gate/Main 线程 oracle。不能计为 BSH-06 新业务红，也不推翻此前设备15批两删除场景通过。
- [Overview VM 原 XML](../../../.device-validation/review-fixes-20261207/logs/round6-bookshelf-host-fixture-diagnosis-01/TEST-voice.features.bookOverview.overview.BookOverviewViewModelTest.xml)：16方法中1失败；真实断言在原第136行，方法第68行是协程入口。初始卡片、原 cover 已出现，但遗留期望 `30:00` 与实际 `--` 不同，后续章节2小时合并尚未执行。

## 未知时长合同

[OnlinePlaybackCatalog](../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt) 第808–809行没有章节时构造 durationSeconds=0，占位时长不再伪造30分钟；第845–846行保持来源或测量的正时长，否则为0。这是已授权 PB-09 的未知时长/开放 clip 合同。

[BookProgress](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookProgress.kt) 第44–48行在任一章节时长未知时返回 [共享标签](../../../core/ui/src/main/kotlin/voice/core/ui/FormatTime.kt) `UNKNOWN_TIME_LABEL`；[既有进度测试](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/overview/BookProgressTest.kt) 也使用该常量。

对 [BookOverviewViewModelTest](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/overview/BookOverviewViewModelTest.kt) 仅新增常量 import，把初始期望与后续等待条件中的两个 `30:00` 替换为同一共享标签。真实即时卡片、原 cover、写入两章各3600秒、更新 cover、最后 `2:00:00` 与新 cover 的断言均保留。未修改生产回退时长，也未把最后合并断言放宽。

## SAF 查询前置的确切机制

下列是本机已安装依赖的 `javap -p -c` 输出，不是网络版本推测；依赖路径、SHA-256、精确命令、exit0与输出 SHA 均在[核验清单](../../../.device-validation/review-fixes-20261207/logs/round6-bookshelf-host-fixture-diagnosis-01/summary.json)。

1. [documentfile 1.1.0](../../../.device-validation/review-fixes-20261207/logs/round6-bookshelf-host-fixture-diagnosis-01/documentfile-javap.txt) 第184行起的 `DocumentsContractApi19.exists` 调用 ContentResolver 五参 query；捕获 Exception 后返回 false。
2. [Robolectric 4.17 resolver shadow](../../../.device-validation/review-fixes-20261207/logs/round6-bookshelf-host-fixture-diagnosis-01/resolver-shadow-javap.txt) 第380–414行的五参 query 直接调用 provider 的五参 query，没有转换 Bundle。
3. [实际 Android35 runtime provider](../../../.device-validation/review-fixes-20261207/logs/round6-bookshelf-host-fixture-diagnosis-01/android35-provider-javap.txt) 第456–471行的旧五/六参 query 都抛 `UnsupportedOperationException("Pre-Android-O query format not supported.")`；第472行起的 Bundle 四参实现才经真实 matcher/URI校验进入 queryDocument。
4. [同一 runtime 的 ContentResolver](../../../.device-validation/review-fixes-20261207/logs/round6-bookshelf-host-fixture-diagnosis-01/android35-resolver-javap.txt) 第584–610行显示真实框架会把旧参数经 `createSqlQueryBundle` 转换后调用 Bundle query。该转换被测试 shadow 的旧重载直调路径绕过。

因此当前失败是 Robolectric 的旧 query 路由与现代 DocumentsProvider 不兼容；现有 XML 未导出底层异常，不能声称当时日志直接包含该异常，更不能改称权限拒绝。字节码证明该装配路径存在必然不兼容，修后执行结果仍须 lead 确认。

## 测试级路由修复的适用范围

[SlowSafDeletionRegressionTest](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/deleteBook/SlowSafDeletionRegressionTest.kt) 的本地 `@Config` 只为该测试类注册 `LegacyDocumentsQueryShadow`，shadow 目标是 DocumentsProvider 的五参 query；不注册到全局 Robolectric 配置，不改变真实 app/设备行为。

该重载仅把 selection、selectionArgs、sortOrder 原值装入标准 Bundle keys，转交同一真实 provider 的 Bundle 四参 query。它不生成 Cursor、不预置 exists 返回值、不改 URI matcher、不改变权限、provider 内容或已删除状态；四参实现及原 queryDocument 仍执行。

增加一个真实 ContentResolver Bundle 查询健康探针，先确认受控文档确实存在。随后原 DocumentFile.fromSingleUri、exists、name 均保留；查询计数改为在健康探针后仍须额外增加至少2次，确保不能用探针本身的计数代替 adapter 查询。

未 shadow `call`、`delete`、DocumentsContract 或 DocumentFile；未改 ViewModel、IO dispatcher、gate期限、gate线程采样与真实 provider.deleteDocument。删除一次、实际deleted、Room替身isActive=false、注册清理、成员清理、gate未过期、慢删不在Main的所有业务断言保持原样。如果后续进入删除暴露另一处设施或业务失败，必须按新原始结果分类，不能预先认定通过。

## 差异、哈希与交接

[本轮精确差异](../../../.device-validation/review-fixes-20261207/logs/round6-bookshelf-host-fixture-diagnosis-01/tests.patch) 比较修改前源码与本轮 after。修改前两个文件与[#29输入清单](../../../.device-validation/review-fixes-20261207/round6-voice-unit-continue-29-source-inputs.json) 的 SHA 完全匹配，before内容来自同样 SHA 的整合源码归档，未拿 HEAD 误作本轮起点。

[静态核验](../../../.device-validation/review-fixes-20261207/logs/round6-bookshelf-host-fixture-diagnosis-01/summary.json) 另确认：provider/delete/gate/store类体未变；ViewModel删除业务场景与所有目标断言未变；时长用例严格只有一个import与两个标签引用变化。原 CRLF/LF约定各自保留。定向 `git diff --check` exit0。

| 冻结文件 | 修后 SHA-256 |
|---|---|
| [SlowSafDeletionRegressionTest](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/deleteBook/SlowSafDeletionRegressionTest.kt) | `2036a2a2174680075fe702d905f3870daa896d7ac66cdfba6732ac1b5b0c60b1` |
| [BookOverviewViewModelTest](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/overview/BookOverviewViewModelTest.kt) | `1caa7f5aaec7fd0d3f9b8e8fe3470d8321194c881166e1f4ce26fb59b0f5790b` |

lead 可先选这两个类与既有 BookProgressTest，随后完整 bookOverview 模块回归；本代理没有执行这些命令。本次不改 matrix/README、原失败结果、androidTest或任何生产源码。
