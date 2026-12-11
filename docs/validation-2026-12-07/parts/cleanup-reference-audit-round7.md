# Round 7 清理引用审查（只读生产源码）

审查时间：2026-12-07。审查者：cleanup-reference-audit。

结论：找到 **1 项可直接进入小范围实现/回归的类型契约收紧**、**1 项有整仓重编译条件的微小重载简化**；没有证明可无条件删除的整类/生产子系统。其余三组候选明确保留。没有修改生产源码、测试或四台账，没有执行 Gradle/ADB，也没有将静态分析记作回归通过。

## 证据范围与限制

已读 [AGENTS.md](<../../../AGENTS.md>) 和 [architecture.md](<../../../docs/architecture.md>)；候选来自初始工作区相对 [生产差异](<baseline-diff-audit-round6-final-increment-01-production.diff>)，不是相对 HEAD 推断。重点阅读 documentfile、OnlineChapterFileCache、OnlineHlsStreams、ExtensionInstallRecovery/Store，以及 MultiStatusParser。该报告是优先低风险候选的定向审查，**不是所有修复源码的死代码全量证明**。

用 grep 检索工作树 Kotlin/Java、Gradle Kotlin、XML、Proguard、JS 等文本中的类名、方法名、Class.forName/loadClass/getDeclaredMethod/getMethods 等；忽略归档差异/台账的字符串命中作为调用证据。检索结果不能排除仓库外二进制调用者或动态拼接反射，因此涉及 JVM 签名删除的项给出明确前提，不声称已验证发布兼容性。已读 [documentfile 构建文件](<../../../core/documentfile/build.gradle.kts>)、[online 构建文件](<../../../core/online/build.gradle.kts>) 和 [LibraryPlugin](<../../../plugins/src/main/kotlin/LibraryPlugin.kt>)；documentfile 的 src 路径枚举仅 main/test Kotlin，无资源/manifest/变体替代源码。没有改依赖、DI、版本或发布配置。

## C1：FileContents.query 返回类型中的多余可空声明——建议收紧

符号：[FileContents.query](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/FileContents.kt:38>)，当前返回 `FileContents?`。

完整逻辑：`context.query(uri)` 的空 Cursor 在私有 helper 抛 IOException；`use` 中 `moveToFirst()` 为真调用返回非空 FileContents 的 `readFrom`，为假抛 FileNotFoundException。Cursor 关闭异常也只会抛出，不会返回 null。因而所有正常返回均非空，当前 `?` 是原先失败默认值语义遗留的宽契约。可以只将返回类型改成 `FileContents`，方法体及异常处理不动。

全部直接调用：生产只有 [RealCachedDocumentFile.content](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/RealCachedDocumentFile.kt:28>)。同模块 [ParseContents](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/ParseContents.kt:27>) 调用的是 `readFrom`，不是 `query`；它还读取 columns。`content()` 的下游是 name/isDirectory/isFile/length/lastModified，children 经 isDirectory 间接进入。实例创建来源是 [RealCachedDocumentFileFactory](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/RealCachedDocumentFileFactory.kt>)、[DelegatingCachedDocumentFileFactory](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/DelegatingCachedDocumentFileFactory.kt:25>)、ParseContents 的子节点创建。未发现测试直接 mock/stub FileContents.query。

隐式使用核查：FileContents 是 internal 普通 data class，没有 Inject/Serializable/Room 注解；query 是 companion 普通方法，不是 override。DI 注解位于外部工厂，仍走上述显式调用。未发现 FileContents/query 的反射按名调用、清单类名、资源绑定、JS 桥接或其他源码变体。修改可空标注不改变 JVM 返回描述符，也不删除 data class 生成方法；不修改其字段结构。

行为等价条件：仅收紧 query 返回类型；保留 Cursor.use、两种异常与重试行为。**不要顺带删除 RealCachedDocumentFile 的 contentResolved、content 可空缓存或 safe-call 默认值**，那些涉及缓存并发不变量，另见 R3。

所需回归：由 lead 执行 `:core:documentfile:testDebugUnitTest`，至少保留 [SafFailureRegressionTest](<../../../core/documentfile/src/test/kotlin/voice/core/documentfile/SafFailureRegressionTest.kt>) 三种失败/恢复断言；补核空 Cursor、零行 Cursor 仍抛异常（可复用既有夹具）。涉及设备验收时重跑 ScannerRegressionDeviceTest 对应 SAF 方法，不可用类型检查代替设备结果。

## C2：completeDownload 单参数转发重载——有条件可简化，收益很小

符号：[completeDownload 两重载](<../../../core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt:196>)。单参体唯一动作是 `completeDownload(ref) { true }`；双参体在 ownershipLock 内检查 stillWanted、临时文件有效性并 rename。

可选简化：删除单参转发，将双参参数写成 `stillWanted: () -> Boolean = { true }`，不动方法体。这不是发现未引用代码：单参明确有测试使用。

全部直接调用：生产双参唯一命中 [OnlineChapterDownloader](<../../../core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt:145>)；测试双参为 [OnlineCachePublicationRegressionTest](<../../../core/online/src/test/kotlin/voice/core/online/OnlineCachePublicationRegressionTest.kt:18>)。单参测试调用共六处：同文件 29、43；[OnlineChapterFileCacheTest](<../../../core/online/src/test/kotlin/voice/core/online/OnlineChapterFileCacheTest.kt>) 30、38、46；[OnlineBookCacheManagerTest](<../../../core/online/src/test/kotlin/voice/core/online/OnlineBookCacheManagerTest.kt:116>)。

隐式核查：方法 internal、非 override、无 DI/序列化注解；OnlineSourceGraph 注入的是缓存实例而非方法。设备夹具有通过 File 构造器反射创建缓存的路径（AuditCacheIsolationDeviceTest、OnlineDeviceFixtures），没有发现按名反射 completeDownload；XML/Proguard/JS 未发现方法引用。模块采用公共 library convention，无本地定制方法生成。**默认参数会改变单参 JVM 方法的存在情况，Kotlin 源码兼容不等于旧二进制兼容**。

行为等价条件：app/test/依赖该模块的源码统一重编译；不存在未重编译的 Java/反射/外部二进制单参调用者。保持 lambda 在锁内的调用时机和全部文件操作顺序。若需保留旧 ABI，就保留现状；不为删两行引入桥接代码。

所需回归：`:core:online:testDebugUnitTest` 中上述三组测试及 downloader/network cancellation 回归；构建依赖模块确认所有调用重新编译。本项优先级低于 C1，不应为了“清理数量”强行采用。

## R1：HLS 单参数 headersFor 及 host/domain 链——保留

符号：[OnlineHlsStreams](<../../../core/online/src/main/kotlin/voice/core/online/OnlineHlsStreams.kt>) 的 `headersFor(url)`、Session.host/domain、hostOf/domainOf。看似生产主路径已换成双参，但不能直接删除。

全部关系：remember 构造 Session 时计算 hostOf/domainOf；单参 headersFor 遍历 session，使用 host/domain 与 lastUsedAt，并有 single-session fallback；domainOf 自身调用 hostOf。双参 headersFor 通过 chapterUri 取 session，不依赖 host/domain，却同样更新 lastUsedAt；trim 使用 lastUsedAt。生产请求由 [OnlineHlsDataSourceFactory](<../../../core/playback/src/main/kotlin/voice/core/playback/session/OnlineHlsDataSourceFactory.kt:34>) 调双参。VoicePlayer、OnlineHlsMediaSourceFactory 注册/标记 HLS；AutoPrefetcher/BookCacheManager 使用 isHlsUrl。

单参仍被以下测试文件调用：OnlineHlsStreamsTest（34、35、36、38、54、55、56、66、77、78）、OnlineHlsSessionRegressionTest（31）、OnlineHlsContextRegressionTest（56）、OnlineHlsMediaSourceFactoryTest（94、95）、OnlineRegressionDeviceTest（274、276）、OnlineHlsContextRegressionDeviceTest（54）。这些包含历史 OL10 探针/上下文对照；不能删除测试或改 oracle 来制造无引用。

隐式核查：对象/方法是 public，非 DI/序列化模型；没有发现清单、资源、JS 或反射调用，仍不能排除仓库外 API 用户。即使以后决定退出旧 API，也要单独处理测试证据与 ABI，不属于本轮无行为变更清理。

行为等价条件不满足：直接删方法会破坏测试/API；改为全局 Cookie 或把双参退回域名推测会改变凭据边界。保持现状。若另立迁移任务，需 online/playback HLS 全套及设备跨 CDN/双 session 隔离回归。

## R2：ExtensionInstallRecovery 的空回调、日志模型和恢复 helper——保留

符号：[ExtensionInstallRecovery](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionInstallRecovery.kt>) 的 `cleanUp()`、`shouldMigrate()`、PendingInstall、prepare/recover 及文件 helper。

调用关系：DataStoreFactory 接收 [ExtensionStoreFactory.packages](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionStore.kt:65>) 注册的 migration；DataStore 通过 DataMigration 接口隐式调用 shouldMigrate/migrate/cleanUp。migrate 调 recover(packages)；ExtensionManager 还构造同类型用于安装路径恢复。prepare 构造 PendingInstall 并 serializer 编码；recover 解码该模型，读取 candidate/代次和 hadDirectory。recover(packages) 调私有 recover(id, registered)，后者使用 matches/requireMatches/remove/move；artifact→child→checkPath；remove/move 再检查路径。每个 helper 都有显式使用。

隐式核查：cleanUp 虽然函数体 Unit，但它是框架接口回调，不是“无显式调用所以无用”。PendingInstall 为 @Serializable，serializer 由编译插件生成；字段构成已经写入磁盘的 pending 格式，不可因 private 而删除。ExtensionStoreFactory 有 Inject 构造路径。未见这些类型的清单/资源入口，入口是 DataStore 注册及 manager；普通源码变体搜索未发现替代实现。

行为等价条件不满足：删除 migration 注册/always-true 回调会失去首次订阅恢复；删除 hadDirectory 会改变无 registry 的回滚；去掉路径复核、pending 最后删除或 fd.sync 会改变异常/崩溃窗口。全部保留。需要变更时回归 ExtensionStartupRecoveryTest、安装失败测试以及已定义进程中断窗口，不能用“空函数”判死。

## R3：RealCachedDocumentFile 的 nullable 缓存与两个 Context.query——保留

[RealCachedDocumentFile](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/RealCachedDocumentFile.kt:25>) 的 contentResolved 控制成功缓存，异常不置 true，从而允许重试；content 是 nullable 初始缓存，两个字段 Volatile 与并发读取有关。C1 不授权将此处重构为 lateinit 或删除 fallback；需要明确证明所有线程路径和异常重试语义后才能做。

两个私有 Context.query 不是等价重复：[FileContents](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/FileContents.kt:53>) 查询文档本身，[ParseContents](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/ParseContents.kt:37>) 构建 childDocuments URI 后查询子项，两者异常文案也不同。每个 helper 都只有所在文件中的一个直接调用；都是 private 非 DI/序列化/反射/清单入口。为了消除相似的 contentResolver.query 参数引入共享抽象，收益很小且容易混淆 URI 语义。保留。若以后统一 helper，必须保留这两个 URI 和异常合同，并回归 SAF 读取、子目录枚举、失败后重试与并发缓存。

## 审查字节指纹

以下为只读 Get-FileHash SHA256 结果，供 lead 在采用建议前核对并发漂移；不代表测试执行证据。

| 文件 | SHA256 |
|---|---|
| [FileContents](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/FileContents.kt>) | `1D56BD6C879A7AB3FBBF3A2FFDB0B428D104371279D68BFB69F8FD92A2CA4E72` |
| [RealCachedDocumentFile](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/RealCachedDocumentFile.kt>) | `20C137C30ED6FEF7F3A7984862F1CB7B1A63E0B88AA1D92215CE6779D4E21D46` |
| [ParseContents](<../../../core/documentfile/src/main/kotlin/voice/core/documentfile/ParseContents.kt>) | `46432BEF6E6809153E0C0C8EC2138CC3542DE4729F225351A6C7F20ACB1E746F` |
| [OnlineChapterFileCache](<../../../core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt>) | `B78146587A326ABF988619180572D016F5D3EB8A1616A277E3C9886C03D9DA89` |
| [OnlineHlsStreams](<../../../core/online/src/main/kotlin/voice/core/online/OnlineHlsStreams.kt>) | `F7DA75B336106195B9C7EFB08D2C0FB52FE7B72918E17F8EEF768C729C6B086F` |
| [ExtensionInstallRecovery](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionInstallRecovery.kt>) | `E2B845B29CB063BEFB3417CDCC4DC77805A5FB1D237B2B89233280E6E976437C` |

交付边界：唯一新增工件为本报告；没有生产删除，也没有以测试引用少或 private 可见性作为删除依据。
