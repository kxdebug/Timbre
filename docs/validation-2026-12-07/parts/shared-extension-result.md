# SHUI-02 扩展卸载提示：设备测试交接

状态：**最新 round6 baseline 已补齐：中英文均完成实际 UI 卸载、书架/12,000 ms 进度保留与 fresh c2 缺源失败检查，随后在确认文案业务断言失败；QuickJS 安装解析正控制通过。** round5 英文显示前置 timeout 保留为历史 fixture 失败，不与本次有效英文业务红混计。两条确认文案及 test-only 语言资源接线均已就绪并冻结，修复后设备结果待主代理执行。本代理没有运行 Gradle/ADB。

## 测试范围

新增 [SharedExtensionRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/SharedExtensionRegressionDeviceTest.kt)，只使用 [SharedExtensionDeviceFixtures.kt](../../../app/src/androidTest/kotlin/voice/app/SharedExtensionDeviceFixtures.kt) 及只读复用的 EXT fixture。运行前断言 `app.timbre.audiobook.validation`，合成包 `validation.shui02`、源 `jdr:shared_uninstall`，持久存储和脚本均位于独立随机目录。

该类含 3 项：1 项安装状态正控制；2 项中英文实际对话框交互及文案回归。对话框经反射调用生产私有 `ExtensionsUninstallConfirmView`，使用真实 `ExtensionsViewModel`，点击实际确认按钮走 `ExtensionManager.uninstall`。初次编写只增加专有测试，未修改共享 TestGraph、manifest 或依赖；本次修复仅更新两条生产确认字符串，并为测试显式绑定 `LocalResources`。

每项文案用例在最后警示断言之前，必须完成并记录：

1. 合成包真实安装，`OnlineSourceService` → `ExtensionSourceBackend` → Android QuickJS audio 阶段将 c1 解析为合成 URL。c2 尚未解析。
2. 对实际生产对话框原文进行可见性断言并截图；点击实际确认按钮，等待 registry 为空且包目录删除。
3. 创建新 service/backend/Provider，排除旧 URL 或旧引擎缓存；c2 必须到达实际 missing-extension guard 并抛出 `ExtensionInstallException`。
4. shelf 文件与卸载前逐字节相等；从磁盘重新读取的书架记录、c1 的 12,000 ms 进度和独立重读的 c1/c2 章节表仍然保留。
5. 最后才断言确认文案说明在线章节解析/播放不可用风险，且区分保留的书架记录与进度。原中英文文案预期在此失败，不应在装配、UI 查找或卸载阶段失败。

这是 **Android 组件 + 真实生产对话框/按钮交互** 测试；没有经过应用导航入口，不是完整 UI E2E。audio 阶段解析到 `audio.fixture.invalid` 合成 URL，没有实际发起音频网络请求或执行解码播放；不能扩大为全部本地下载/缓存均无法播放的结论。

## 执行和证据

设备过滤类：`voice.app.SharedExtensionRegressionDeviceTest`。主代理保存了 [round5 原始 runner 输出](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-extension-warning-02.txt)、[汇总](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-extension-warning-02.summary.json) 和 [APK/命令元数据](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-extension-warning-02.json)；后续补齐 [round6 原始 runner 输出](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-migration-extension-02.txt) 和 [APK/命令元数据](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-migration-extension-02.json)。本代理均已核读。

每个唯一 case 的证据保存于 validation 包 `files/audit-evidence/shared-extension/<case>/`：事件原文及 `production-uninstall-dialog.png`；合成 JDR/JS 和共同事件另存 `files/audit-evidence/extension/<case>/`。用例结束只删除该 case 的临时缓存目录，证据保留。

## 已核读 baseline

最新 **round6** 在同一 runner 完整运行 7 项，4 项失败、3 项通过；其中 SHUI-02 为 **2 项有效文案业务红 + 1 项 QuickJS 正控制通过**，另 4 项属于 BSH-02（2 红、2 正控制通过），不纳入本分区计数。

| SHUI-02 方法 | round6 真实观测 | 原始证据 |
| --- | --- | --- |
| `SHUI02_englishConfirmationWarnsThatRetainedShelfDoesNotGuaranteeOnlineResolution` | test-only `LocalResources` 接线后，原 5,000 ms 文本显示前置已过；真实 UI 卸载、书架/12,000 ms 进度保留和 fresh c2 缺源失败检查均先通过，随后在测试第 158 行业务断言失败。实际提示仍为 `Uninstall this package? Its sources disappear from search; books already on the shelf keep working until removed.` | [runner:132–171](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-migration-extension-02.txt#L132-L171)，文案与业务堆栈见 [144–154](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-migration-extension-02.txt#L144-L154) |
| `SHUI02_chineseConfirmationWarnsThatRetainedShelfDoesNotGuaranteeOnlineResolution` | 同样完成卸载、存储保留及 fresh c2 缺源检查，在第 158 行因原中文“在删除前仍可播放”文案业务红 | [runner:172–210](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-migration-extension-02.txt#L172-L210) |
| `SHUI02_installedSourceResolvesAudioOnAndroidQuickJs` | 安装及 c1 audio 解析正控制 PASS | [runner:211–224](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-migration-extension-02.txt#L211-L224) |

[round6 APK 元数据](../../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-migration-extension-02.json#L27-L43) 确认仍为旧 app SHA256 `ce4cbe389984d426ceef0824cac9f1507a25841f60609625308de2bec95c69e2`，更新后的兼容 test APK SHA256 `e80eb0bc74f086ee37f54b96f577bf69d8c39a1b06aab8a3cb946b4e987fdeff`。因此这组是**原生产文案的有效中英文 baseline**，并非工作区修复字符串的 after。

更早的 **round5** 真实 runner 运行 3 项、2 项失败、1 项通过，但两项失败类别不同；该历史记录保持原分类：

| 方法 | 真实观测 | 原始证据 |
| --- | --- | --- |
| `SHUI02_installedSourceResolvesAudioOnAndroidQuickJs` | 安装及 c1 audio 解析正控制 PASS | [runner:68–81](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-extension-warning-02.txt#L68-L81) |
| `SHUI02_chineseConfirmationWarnsThatRetainedShelfDoesNotGuaranteeOnlineResolution` | 实际点击卸载，书架/进度 12,000 ms 保留；fresh c2 解析到“扩展源 shared_uninstall 不存在或已停用”；最后原测试第 156 行文案断言失败，确认文本仍声称书架书籍“在删除前仍可播放” | [runner:34–67](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-extension-warning-02.txt#L34-L67)，业务失败与堆栈为 [40–50](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-extension-warning-02.txt#L40-L50) |
| `SHUI02_englishConfirmationWarnsThatRetainedShelfDoesNotGuaranteeOnlineResolution` | 原测试第 112 行精确文本可见性等待 5,000 ms 超时；未到达真实卸载和最后文案断言，分类为 fixture 显示前置失败，**不能计入英文业务红** | [runner:7–28](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-extension-warning-02.txt#L7-L28) |

该次安装包由元数据确认：app SHA256 `ce4cbe389984d426ceef0824cac9f1507a25841f60609625308de2bec95c69e2`，兼容 test APK SHA256 `27fd5ca03f276227effd2a472dc7f45f12c2b1293d8aeac22505df0dc41d34e7`；均为主代理归档的 baseline app/兼容测试包。不能把工作区后续字符串变更当作该次已安装 APK 的内容。

## 修复和 READY 边界

主代理在中文业务红确认后，授权两条确认资源的最小修复：

- [中文资源](../../../core/strings/src/main/res/values-zh-rCN/strings.xml#L512)：明确书架记录与播放进度保留，无法再通过该扩展解析在线章节，未缓存音频的章节可能无法播放。
- [英文资源](../../../core/strings/src/main/res/values/strings.xml#L670)：对应说明 kept shelf records/progress、online chapters no longer resolved through the extension、without cached audio may be unavailable。

文案不再承诺书架书籍始终可播放，也没有保证已缓存音频一定可用或一定不可用。生产卸载、解析、存储逻辑未修改。

round5 英文显示前置的原始观测止于精确文本等待 timeout。[AndroidX 字符串资源参考实现](https://github.com/androidx/androidx/blob/androidx-main/compose/ui/ui/src/androidMain/kotlin/androidx/compose/ui/res/StringResources.android.kt) 读取 `LocalResources`。原测试只显式提供 locale context 与 configuration；获准后在 [测试语言环境](../../../app/src/androidTest/kotlin/voice/app/SharedExtensionRegressionDeviceTest.kt#L105-L114) 同层补 `LocalResources provides fixture.localeContext.resources`，使生产 `stringResource` 使用与断言读取相同的语言资源。**round6 使用该接线后，同样的 5,000 ms 显示前置已过，并实际渲染旧英文原文、完成卸载及后果检查，最终第 158 行文案业务红。** 这补齐了有效英文业务基线；round5 timeout 仍保留为历史 fixture 失败，不将其追认为业务红，也不从旧日志推定当时实际显示的语言值。

[静态核对结果](../evidence/SHUI-02-host/summary.json) 已验证两份 XML 可解析、确认键各唯一；与主代理 baseline 归档逐字节/文本比较，support fixture 未变，测试差异严格只有 `LocalResources` import 和 provider 两行，原 oracle、生产 UI 调用和所有等待时限均未变。[核对脚本](../evidence/SHUI-02-host/check_warning_resources.py) 没有运行 Gradle/ADB；不能据此称设备 after 通过。定向 `git diff --check` 通过。

**READY / 编译输入持续冻结。** 修正后的兼容 test 在旧 app 上的英文显示前置及中英文业务基线已由 round6 补齐。下一步仅待主代理以新 app 执行同一类 3 项 after；当前修复后设备结果：**NOT_RUN**。本轮仅更新本文证据索引和状态，没有改动已冻结的 strings、测试或 fixture。

