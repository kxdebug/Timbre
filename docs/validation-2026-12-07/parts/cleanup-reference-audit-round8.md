# Round 8 清理引用审查（扩展范围，未实施）

2026-12-07，cleanup-reference-audit。仅新增本报告；未修改生产/测试/四台账，未执行 Gradle、ADB、删除或外部网络请求。没有读取凭据文件。Round 7 的 C1 已由 lead 报告完成 7/7；该结果不是本代理本轮执行结果。C2 和 R1–R3 继续保留。

本轮得到 **1 项可执行的小范围存储冗余简化建议**，其余候选保留。不是全仓清理结案。

## 范围与证据方法

沿用已读的 [AGENTS](<../../../AGENTS.md>)、[架构约束](<../../../docs/architecture.md>)。先从 [初始基线生产差异](<baseline-diff-audit-round6-final-increment-01-production.diff>) 筛选，再读取当前源码；另直接用 zipfile 对初始 workspace-baseline.zip 中下面八个指定源码条目与当前字节做 SHA256 比较。没有用 HEAD 替代初始工作区，也没有把“未见文本引用”独立作为删除证据。

完整阅读的新增重点文件：UpdateNotifier、AvailableUpdateStore、BookmarkBackupContributor、CloudDriveSettingsViewModel（含 LoginViewModel）、WebDavCacheViewModel、TriggerWidgetOnChange、BaseWidgetProvider、ShakeDetectorImpl。辅助核对 UpdateCheckInitializer、CloudDriveNavEntryProvider、Destination 的云盘条目、ShelfBackupContributor 的恢复转发接口、WebDavBackupService 的注入入口及恢复调度命中、App manifest 的 widget receiver、core/update 构建文件与 src 路径枚举。搜索 Kotlin/Java/Gradle/XML/Proguard 中符号和反射字段名，明确区分测试反射、框架入口与显式调用。

**未覆盖**：WebDavBackupService 全部 1163 行（仅入口与恢复调度）、所有 backup transport helper、CloudDriveLibrary 全文和各厂商协议、settings 全文件、navigation 全图、所有服务及构建变体/生成物的逐字节审计。本轮仅核查 settings/navigation 与上述候选之间的接线。不能宣称剩余全仓已无死代码；尚未做 APK/DEX 级保留分析或跨仓二进制兼容证明。

## C8-1：UpdateNotifier 构造参数不必保存成属性——建议最小改动

位置：[UpdateNotifier:44](<../../../core/update/src/main/kotlin/voice/core/update/UpdateNotifier.kt:44>)。

当前 `private val dispatcherProvider: DispatcherProvider` 的唯一类内读取是第 50 行属性初始化：`CoroutineScope(SupervisorJob() + dispatcherProvider.io)`。其余方法只使用已创建的 scope，不再读取 provider。可将它改为普通构造参数 `dispatcherProvider: DispatcherProvider`；参数名称、顺序、类型、构造器 JVM 签名、scope 初始化表达式均不改变。只消除对象字段长期持有，不删除依赖或初始化过程。

调用关系核查：类由 `@Inject`、`@SingleIn(AppScope::class)` 提供；[UpdateCheckInitializer](<../../../core/update/src/main/kotlin/voice/core/update/UpdateCheckInitializer.kt>) 经 AppInitializer set 调 `onAppStarted()`；BookOverviewViewModel 注入它以显示/关闭提示，SettingsViewModel 注入它读取 availableUpdate。直接构造位于 UpdateNotifierCacheTest，以及 SharedServicesHttpDeviceTest 两处。构造参数仍存在，因此这些构造调用和 Metro DI 输入不需改变。

隐式使用：未发现字符串 `"dispatcherProvider"` 的字段反射命中。已有反射实际访问的是测试中的 `scope` 字段、设备测试中的 `checkIfDue` 方法，不是候选字段。UpdateNotifier 本身没有 Serializable/Room 注解，不是 manifest Component，也不是 XML 绑定对象；UpdateAvailable 才是持久化模型。core/update 构建使用 voice.library、Metro、serialization，src 枚举仅 main/test，没有同名 debug/release 替代类或资源/manifest 文件。该字段无注解，无生成 getter 的公开 API。

等价条件：只去掉 `private val`，保留普通参数及初始化顺序；不顺带删除 scope、启动延迟或缓存逻辑。仓库外以反射访问 private 字段的调用无法静态绝对排除，但仓库没有此合同或已知使用。该清理收益有限，可单独提交，不应扩展到同名字段批量处理（例如 WebDavCacheViewModel 在异步函数中仍需 dispatcherProvider.io）。

所需验证（本轮未跑）：`:core:update:testDebugUnitTest`，重点 UpdateNotifierCacheTest；编译 app DI 消费者确认 Metro 工厂生成。若复用设备组件验证，SharedServicesHttpDeviceTest 原更新缓存/进程场景保持，不修改测试反射目标。不要将本静态建议记为已实施或通过。

## R8-1：更新存储模块/serializer/两份 StateFlow——保留

[AvailableUpdateStore](<../../../core/update/src/main/kotlin/voice/core/update/AvailableUpdateStore.kt>) 中 `UpdateStoreModule.availableUpdateStore` 没有普通构造调用不等于死代码：ContributesTo/Provides/SingleIn/Qualifier 构成 Metro 绑定，UpdateNotifier 的带 qualifier 构造参数消费它。DataStore 通过 Serializer 接口调用 readFrom/writeTo/defaultValue；`UpdateAvailable.serializer().nullable` 由 serialization 插件生成。SharedServicesHttpDeviceTest 第 176 行还 `Class.forName("voice.core.update.AvailableUpdateSerializer")` 取得 INSTANCE，不能擅自改名或删除。

_update 与 _prompt 不重复：缓存回读设置 _update，而 dismiss/onUpdatePageOpened 清空 _prompt；设置页面仍需显示更新入口。UpdateAvailable.releaseNotes 由 UpdateDialog/AppVersion 相关 UI 消费，且是持久化 JSON 字段。没有直接 manifest/resource 注册不是删除理由；入口经 initializer/DI 和 UI。构建变体采用 main 共享实现，未发现替代类；外部旧持久化数据契约仍需保留。

删除/合并不满足等价条件。验证需求为更新缓存重启、取消提示后设置入口仍显示、旧版本缓存失效与坏数据恢复测试；不在清理任务改变这些行为。

## R8-2：书签备份恢复重载、延迟排序与私有模型——保留

[BookmarkBackupContributor](<../../../core/data/impl/src/main/kotlin/voice/core/data/backup/BookmarkBackupContributor.kt>) 完整阅读。两参 restore 调 restoreBookmarks(..., null)，三参 restore 调同 helper 但传非空映射；helper 对 `bookIdMapping != null && mappedId == null` 明确跳过条目。null 和 emptyMap 意义不同，不能默认化成空 map 合并合同。

全部直接重载链：WebDavBackupService 第 580 行调用 contributor 四参 restore，ShelfBackupContributor 默认实现转发三参；两参仍由 BookmarkBackupContributorTest 多例和 DataRepositoryRegressionDeviceTest 第 174 行使用；映射路径由同设备测试 108/114/124 行使用。restoreAfterBooks 被 WebDavBackupService 第 576 行排序读取，防止依赖映射尚未生成。类通过 BookmarkBackupGraph 的 Provides/IntoSet 注入 contributor 集合；DataRepositoryDeviceFixtures 还以类名反射构造该 internal 类。

私有 BackupBookmark 的 serializer 由 @Serializable 生成，在 save/restore 显式编码解码，字段都是备份格式。LibraryIndex 的 byBookId/byFolderPath/byChapterId/byChapterPath 各自参与 exact ID、限定映射和唯一候选回退，不能以“有多个索引”判臃肿。BookmarkKey 的 data class equals/hashCode 是幂等判重合同。

清单/资源不直接使用这些类，调用经备份服务/DI；未看到变体替代这一代码。这里有外部备份格式和历史 API 消费者，未做整仓二进制变体证明，不建议删除。若日后重构，应跑 BookmarkBackupContributorTest、WebDavBackupServiceTest 和 DATA 设备映射/幂等/歧义拒绝用例，不能删旧重载测试来消除引用。

## R8-3：云盘 settings/login 的 generation、job、stop/back——保留

[CloudDriveSettingsViewModel](<../../../features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveSettingsViewModel.kt>)：browse→perform 默认 cancelOnStop=true；logout→perform(false)，因此 job 仅跟踪应随离开取消的操作。stop 增加 generation、取消 job、清 busy；执行中的 finally/error 更新用 current==generation 防止旧操作写新状态。删除 generation 或将所有 job 都 cancel 会破坏已修复的退出时注销继续完成合同。

LoginViewModel 的 finish→job 登录→ensureActive→代次判断导航，stop/back 与设置类结构相似但动作语义不同，抽基类不能证明收益与等价。

调用链：CloudDriveGraph 注入两种 Assisted Factory；CloudDriveNavEntryProvider 的 Provides/IntoSet 生成导航 entry；SettingsScreen 通过 retain(factory.create) 创建实例，DisposableEffect.onDispose 引用 stop，页面回调引用 back/browse/logout/login；LoginScreen 同样通过生命周期回调引用 stop/back。Destination.CloudDriveSettings/Login/Browse 为 @Serializable 导航 key，origin/providerId 参与来源路由和状态恢复，不能因 LoginScreen 当前只接 providerId 就删 origin 字段。测试消费包括 CloudDriveSessionViewModelTest、CloudDriveLogoutRegressionTest、CloudRegressionDeviceTest。

未发现候选 generation/job 的按名反射或 XML/manifest 字段绑定，生命周期与 DI 已证明实际使用；未逐一审查所有 app flavor 导航生成代码，故不声称覆盖全部变体。建议保留。需要变更时回归登录取消不导航、旧请求不覆盖新状态、logout 离开仍完成三个合同。

## R8-4：WebDavCacheViewModel 的 usageRevision——保留

[WebDavCacheViewModel](<../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavCacheViewModel.kt>) 中 usageRevision 看似只增计数，实际 `viewState` collect→LaunchedEffect(settings.maxBytes, revision)→IO cachedBytes；clearCache 完成后 update revision，确保 settings 未变化时仍重读统计。替换成常量或删除会让清缓存后的 UI 统计停留旧值。

入口是 @Inject + WebDavCacheScreen 的 graph/retain，界面调用 clearCache 等方法；WebDavCacheUsageRegressionTest 两处构造覆盖刷新行为。无序列化字段、manifest 入口或已发现按名反射；生命周期由 Compose effect 管理，不是未使用状态。当前 dispatcherProvider 在 scope 初始化之外还有两个 withContext 调用，不能套用 C8-1。保留，后续需要 WebDavCacheUsageRegressionTest 及设置界面缓存清理回归。

## R8-5：widget 转发 helper、合流与广播回调——保留

[TriggerWidgetOnChange](<../../../features/widget/src/main/kotlin/voice/features/widget/TriggerWidgetOnChange.kt>) 的 playStateChanged 只是读取 flow，但被三处消费：直接刷新播放状态、Playing 时开启 ticker、Paused 时监听 positionFlow。bookIdChanged 还允许 null 发射，使取消当前书后刷新；currentBookChanged 过滤 null 并比较章节，所以不能删掉其中一支当“重复监听”。没有观察到这两个 private helper 的反射引用，但内联三处会增加重复表达式，收益不足。保留结构。

入口为 ContributesIntoSet(AppScope) 的 AppInitializer.onAppStart，WidgetRegressionTest 和 WidgetDeviceFixtures 都构造它。相关 coroutine scope 为注入值，不持久化/不序列化。没有证明可删除的回调。

[BaseWidgetProvider](<../../../features/widget/src/main/kotlin/voice/app/features/widget/BaseWidgetProvider.kt>) 由 [AndroidManifest:81](<../../../app/src/main/AndroidManifest.xml:81>) receiver 注册，并绑定 widget_info 资源；WidgetUpdater 以 ComponentName 使用它，WidgetGraph/AppGraph 有 inject 入口。onReceive 注入后调用 framework super，从而进入 onUpdate/onAppWidgetOptionsChanged；二者调 updateForBroadcast，goAsync→withTimeout(updateAndWait)→finally finish。看似空参数回调是 Android override，不可删。该 main manifest 对 app 构建共享，但本轮没有枚举合并后所有 flavor manifest，不能宣称所有变体验证。后续需 WidgetRegressionTest 和真实广播 PendingResult/选项改变设备场景；本轮不触碰。

## R8-6：ShakeDetectorImpl 的 nullable 临时引用/finally——保留

[ShakeDetectorImpl](<../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/ShakeDetectorImpl.kt>) 的局部 shakeDetector 在 suspendCancellableCoroutine 内赋值、在 finally stop，承接协程取消和成功恢复的释放路径。没有 SensorManager 时 continuation 保持等待到取消是现有行为，不能为了去 nullable 把 detect 改成立即成功。入口是 ContributesBinding + SleepTimerImpl 第 115 行 detect；第三方 Seismic Listener 回调驱动 resume，框架隐式回调不是 dead code。局部变量不是 DI/序列化/manifest 字段，源码中没有持久化或资源绑定；不涉及重命名公共类型。保留，需要更改时测无传感器、取消、回调成功后的 stop，不能只编译验收。

## 初始 ZIP → 当前字节核验

下表全部由本轮直接读取指定 ZIP entry 和当前文件字节计算；初始不存在记 added。当前哈希与已读内容对应，不代表测试通过。

|文件|状态|初始 SHA256|当前 SHA256|
|---|---|---|---|
|[UpdateNotifier](<../../../core/update/src/main/kotlin/voice/core/update/UpdateNotifier.kt>)|modified|2fea4112b4c77f2aeebc01911dd1907ffa630d2e2b1bc8c5fa1ecfea01d904d4|94beb9357640da88c73feda8ada9ef2b698a261e729f11b89163c00690f1c771|
|[AvailableUpdateStore](<../../../core/update/src/main/kotlin/voice/core/update/AvailableUpdateStore.kt>)|added|—|1bdbdba72c0fdc350adb9491c681bbe467a347c910e02bd25fa5d79201a9c056|
|[BookmarkBackupContributor](<../../../core/data/impl/src/main/kotlin/voice/core/data/backup/BookmarkBackupContributor.kt>)|modified|f719a4694c73e3baee044f601d493bedb82551ea9ae74c8147549cdc9c83df80|9a52348e0752d15d62c743f776f894a9974388e35cc497537fabcd70cc14e852|
|[CloudDriveSettingsViewModel](<../../../features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveSettingsViewModel.kt>)|modified|5b087ea5776d582d0974607eb7bf703bb3a05027006f0807b4a2a83daca63476|b29949bf18657a90b6310ab7f669be6f37c6ded88f2326d09df1cc87e54414d2|
|[WebDavCacheViewModel](<../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavCacheViewModel.kt>)|modified|da90b161d9de5546fe9d203005a085682e9b0f6abc3b1e6f9d54e4ce9b8fe363|6cfa7fd8e6ea9b1225af6b489a4b42861d261fa60eb402c8d4295410835c950f|
|[TriggerWidgetOnChange](<../../../features/widget/src/main/kotlin/voice/features/widget/TriggerWidgetOnChange.kt>)|modified|94b2ab4a7687185170ea01094f22cf479fcb6f2bf8ba33185a298ee2f9ebe4ab|02dce49146562fad9801735a480799d42dbf1d9df628f8f2dc602775a1dc8ac4|
|[BaseWidgetProvider](<../../../features/widget/src/main/kotlin/voice/app/features/widget/BaseWidgetProvider.kt>)|modified|22a84934ac24a900217df56fb9f7d86e58c44945636d56354d00dea2d8cc83dd|9e8f822f008ca42e05b28155c7bccac40a3b94f5ac1e08a52b1889461c98a856|
|[ShakeDetectorImpl](<../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/ShakeDetectorImpl.kt>)|modified|0bdc538304b2a08e90d8f8b92867f47bbfa123163c57040fadd96a4daed73021|9d2d7f98b439ccbd413e456ff229520ddff4fa0a3e5cd203414177387734e85a|
