# Round9 定向引用与冗余审查

本轮只读生产源码与引用，唯一产物为本报告；未改源码/测试/四台账，未执行 Gradle 或 ADB。结论：一个低收益、尚未实施的参数收窄候选；没有可据此删除的整类或子系统。不是全仓清理完成，也不是完整 UI/物理手机验收。

## 范围与初始基线

基线为 `.device-validation/review-fixes-20261207/workspace-baseline.zip`，沿用已记录 SHA256 `1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5`，不以 HEAD 替代。本轮 Python zipfile 对下列 entry 与当前文件逐字节比较；以下源码路径相对仓库根。

| 已全文阅读文件（Service 与 round8 累计） | 相对初始 ZIP | 当前 SHA256 |
|---|---|---|
| core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt | modified | 89f3d126cc9ed42d218989cedc342141df4d7f235f191f2795338be64a345c9c |
| core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt | modified | 9932b5d39037ba5059509b30d150dbeeea407e801f1839001b22492cf3d09743 |
| core/webdav/src/main/kotlin/voice/core/webdav/WebDavWriteCondition.kt | unchanged | ccfc344fe0df55f19369b60ba29ed9a21120fb8d4a5e9c93dfbff95e082205e4 |
| core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupTarget.kt | unchanged | 75a7ba60a69c982e40bfed3f5e77e16de5d7dd4cfdabd2f27905a6a7b173a781 |
| features/settings/src/main/kotlin/voice/features/settings/SettingsViewModel.kt | unchanged | 8c4e9fa81db1d5ee65c96dbff917a9bfa636fca98d2791496b5a29ed28fefe38 |
| features/settings/src/main/kotlin/voice/features/settings/SettingsListener.kt | unchanged | 2d6bc7c856e1bca26e67f952ce8f35a79ff5e20a4ec1cbf31b67e5fa545264c5 |
| features/settings/src/main/kotlin/voice/features/settings/views/Settings.kt | unchanged | 8114dd2eaa920f2d94e7645964179fe2ae4a9d43ca32b0787a717a7fe6940d27 |
| navigation/src/main/kotlin/voice/navigation/Destination.kt | unchanged | 797802c46779bc043f3a29572825c71191c7ec96104d969c0e8c7d51d6634102 |
| features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupFolderScreen.kt | modified | d0d5fc479e00bfa67db7d0a9a9e30f322433ff8d666d23a31393b7966d2a4cfd |

另全文阅读 core/webdav 与 features/settings 的 build.gradle.kts。定向搜索覆盖当前 Kotlin 引用、app/src 反射、XML 类名/方法名、以及全仓 `backupFileName`；全仓搜索同时命中历史隔离工作区和旧构建 mapping，均未当作当前调用证据。

## C9-1：旧名称 helper 的恒真参数，可选收窄，未实施

位置：WebDavBackupService.kt:1078–1089；当前唯一调用为 :459 的 `backupFileName(label, existing = true)`。:827/:834 为 `(String, HttpUrl)` 的另一个重载，不是 Boolean 参数调用。当前业务读取路径 :453–460 保留 public read(label)，先解析目标，再按旧名称读取。

可执行最小建议：删除该私有重载的 `existing: Boolean = false` 参数，调用改为 `backupFileName(label)`，条件改为 `legacyLabel != null`。不删 legacyLabel 的 trim、斜杠替换、64 字符限制；不删 null/空白时的 `WebDavBackup.fileName(label)` 回退；不修改另一个 URL 重载。可另命名为 existingBackupFileName 增强辨识，但不是必要修改。

证据不是仅凭 private：全文控制流及全仓命名搜索表明正常显式调用只传 true；该函数无 DI/provider/serialization 注解。Service 自身注入仍有效，不建议移除类或 public read。app/src 已有反射检索未见本 helper；XML 定向搜索无匹配；core/webdav/src 未发现 AndroidManifest.xml；模块脚本未声明其他源码集。旧 freeRelease usage/mapping 中有合成 accessor/方法名，说明历史编译曾生成此成员，但旧产物不能证明当前源码可删，也不能当当前调用。

限制：尚未重建所有 variant、未检查任意外部消费者或动态拼接反射，故为低风险候选而非已实施/已验证项。private 的签名收窄不改变 public read ABI，但会改变私有及合成方法。若 lead 接受，应以 public read 回归覆盖 null、空白、标点、斜杠、64 字符截断旧标签；至少运行 WebDavBackupServiceTest 相关测试。收益很小，保留也合理。

## 明确保留项

- **R9-1 原子 transport 两重载及条件类型**：WebDavClient.kt:255–318 无回调重载默认 true；有回调重载在 PUT 完成之后、MOVE 之前重新授权。Service:409 调有回调版本，WebDavAtomicBackupTest 多处调无回调/default condition 版本，不能按转发删 public 接口。Missing 产生 Overwrite:F；MatchingEntityTag 用 destination tagged DAV If；Unconditional 在 Service:205/:406 有分支。MatchingEntityTag 构造强 ETag 校验与 WebDavVersionedBytes 提取响应校验器分别约束写输入及读输出，不重复。
- **R9-2 目标与路径重复校验**：Service readFromTarget 下载后及贡献内容处理后复核目标，跨 suspend 的配置可能变化。resolveTarget:1061 检查配置 server，:1065 检查 resolver 返回的 server。client validateBackupHrefs 检查原始 XML href，Service 的 strictBackupUrl/backupResources 再检查解析资源、直接子路径、同 origin 和重复项；两层输入形态不同。isSafeBackupPathSegment 还被 AutoBackup:231 与测试调用，不能仅内联到一个 transport。
- **R9-3 取消与清理**：Client 原子写 finally 仅清理随机 staging，不删目标；NonCancellable 与 5 秒上限各有用途。getVersionedBytes 的读取 coroutine 检查与 finally call.cancel 分别处理循环响应和取消阻塞 socket。不得顺手合并为普通同步 body.bytes()。
- **R9-4 缓存与认证失效**：invalidateListingsForServer 还清 digest 学习状态；invalidateBackupListingsForServer 只清 listing，备份新鲜读取及 delete finally 使用后者。两个入口不是同义冗余。单参 clientFor 的外部 ABI/全调用图本轮未充分证实，明确保留。
- **R9-5 settings 隐藏在线源配置**：SettingsViewModel:126 showOnlineSource=false 只证明当前真实列表隐藏；Listener:22–26、Settings:153–219/419–440 仍接线，noop 供 SettingsPreview 与 AutoSleepTimerCard preview，不能把空实现认死代码。ViewModel 仍读取 store 并具有验证/保存行为。此区域与初始 ZIP 字节相同；是否永久下线需单独功能决策，不能混入修复后清理。
- **R9-6 navigation 与 DI**：Settings.kt:377–409 通过 ContributesTo/Provides/IntoSet → NavEntryProvider<Destination.Settings> → retain → graph.settingsViewModel 接线；不是靠直接调用 provider 方法。WebDavBackupFolderScreen:36–67 同理，Factory.create(origin)、retain(origin.name) 与 saving BackHandler 均有用途。WebDavBackupViewModel:268/:1051 导向该 Destination。Destination.kt 上 @Serializable/NavKey 服务导航保存恢复，不可删看似简单的类型。cleanup screen 由 BackupScreen:83 状态分支调用，不是必须独立 destination 才可达。
- **R9-7 备份模型与恢复兼容**：WebDavBackupTarget @Serializable 包含 label/deviceId；Service 的 deviceId 原子生成、legacy selection、成功书 ID 映射、exact identity 优先与 cloud fallback 排除都具有兼容或安全意义。本轮未提出模型删字段。

## 未覆盖与执行状态

本轮未跑测试，测试执行由 lead 独占；没有新增通过数量。Round8 C8-1 此时仅知 lead 已实施，update 单测与 app DI 编译结果仍未收到，不写已验证。Round7 C1 的 7/7 为 lead 报告历史结果，非本轮执行。

本轮补齐 Service 全文、Client 全文及列出的 settings/navigation 入口，不等于全部 transport、全部导航图、全部 service/variant、运行时反射或所有资源完成审计；未完整重读 DigestAuthenticator、所有 worker、所有 provider、所有 settings 子屏和厂商协议。CLOUD02 协议探针与其余完整流程证据缺口不由本报告关闭。
