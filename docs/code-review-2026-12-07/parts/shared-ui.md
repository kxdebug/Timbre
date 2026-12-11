# 公共组件、功能开关、字符串、支持与评价审查（2026-12-07）

## 范围、覆盖和验证方式

本轮审查当前磁盘上的 `core/common`、`core/ui`、`core/featureflag`、`core/strings`、`features/support` 全部子模块、`features/review` 全部子模块。沿用已完整读取的 [根约定](../../../AGENTS.md) 与 [架构文档](../../architecture.md)，通过 glob 枚举源码树，排除 build 目录。

范围内共 76 个文件：75 个完整读取（full），1 个动画数据资源部分读取（partial）。生产 Kotlin、测试 Kotlin、9 个构建文件、默认/中文字符串、主要 XML 资源均完整读取；3350 行 [VoiceIcons.kt](../../../core/ui/src/main/kotlin/voice/core/ui/icons/VoiceIcons.kt) 连续分五段读完。原始 [star.json](../../../features/review/play/src/main/res/raw/star.json) 只有一行，read 输出在 2000 字符处截断，未将该资源冒充完整逐行阅读；额外解析了完整 JSON 结构，确认其为 23226 字节、200×200、30 fps、0–50 帧、11 层、无外部 assets。清单中未发现范围模块自带 AndroidManifest.xml 或局部 AGENTS.md。

[默认字符串](../../../core/strings/src/main/res/values/strings.xml) 712 行和 [简体中文字符串](../../../core/strings/src/main/res/values-zh-rCN/strings.xml) 554 行均完整分段读取。当前清单只有默认和中文两份，没有其他翻译可仅做结构校验。对两份资源运行 XML 结构与格式占位符检查：各 528 个资源键，缺键 0、额外键 0、重复键 0、格式参数索引/类型差异 0。该检查不等同界面渲染或翻译正确性验证。

本代理未自行执行 Gradle，统一运行结果见 [统一验证](../validation.md)。未修改生产源码、测试和资源，未新开代理，也未读取旧报告。以下问题的复现步骤均来自静态控制流和现有调用链；未声称已运行 TalkBack、Play 评价或这些故障注入场景。

确认 3 项 P2、1 项 P3；没有确认 P0/P1。

## 确认问题

### SHUI-01 / P2：持久化功能开关在首值加载前回退，播放器的一次性读取会固定使用错误值

- **最小位置**：[FeatureFlagFactory.kt:25–32](../../../core/featureflag/src/main/kotlin/voice/core/featureflag/FeatureFlagFactory.kt#L25-L32)；消费读值处为 [FeatureFlagFactory.kt:91–93](../../../core/featureflag/src/main/kotlin/voice/core/featureflag/FeatureFlagFactory.kt#L91-L93)。
- **触发**：开发者设置已经持久化 `media3_audio_offload=true`，进程冷启动后 FeatureFlagFactory 的 DataStore 首次读取尚未返回，PlaybackScope 开始创建 Player。默认或远端值与本地覆盖值不同即可触发；不要求存储损坏。
- **实际影响**：工厂的内存 overrides 初始为空，`get()` 会返回 remote/default。当前 [PlaybackModule.kt:118–129](../../../core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt#L118-L129) 只在构造 Player 时读取一次这个 flag，且 [PlaybackModule.kt:90–104](../../../core/playback/src/main/kotlin/voice/core/playback/di/PlaybackModule.kt#L90-L104) 将其保留在 PlaybackScope。稍后 collector 虽把正确本地覆盖值装入缓存，却没有重新配置已有 Player。于是设置页可显示已开启，实际音频 offload 在该播放器生命周期里仍未按持久化覆盖启用；反向覆盖也存在同类问题。这里不推断必然引发音频崩溃，只确认配置被忽略。
- **静态复现**：提供延迟首发的 DataStore，持久值为 BooleanValue(true)，RemoteConfig 返回 false；创建工厂后在数据发出前获取该 flag 并按 Player 构造路径读取，得到 false；随后发出覆盖值，再 `get()` 得到 true，但已创建 Player 不会执行第二次配置。集成复现可在持久化启用该选项后延迟 DataStore 首次读取，再直接启动播放服务，检查 TrackSelectionParameters。
- **根因和已有保护**：`@Volatile` 保证已写入映射的可见性，DataStore.updateData 保证持久写入，但没有“首值已经加载”的状态或等待入口。工厂注释明确允许初期回退，该选择对重复读取者有效，对一次性构造消费者不成立。开发者入口确实通过 [DeveloperSettingsViewModel.kt:81–90](../../../features/settings/src/main/kotlin/voice/features/settings/developer/DeveloperSettingsViewModel.kt#L81-L90) 持久化该 flag；不是未使用的抽象接口。
- **修复方向**：为需要初始化一致性的消费者提供可挂起的首值读取/ready 状态，或让 Player 订阅 flag.flow 并在首个及后续值到达时配置/撤销 offload。避免在主线程通过 runBlocking 等待磁盘。新增延迟首值测试，应验证真实一次性消费者的最终配置，而非只断言缓存最终更新。
- **证据**：[FeatureFlagBindingContainer.kt:69–81](../../../core/featureflag/src/main/kotlin/voice/core/featureflag/FeatureFlagBindingContainer.kt#L69-L81)、[StoreModule.kt:270–279](../../../core/data/impl/src/main/kotlin/voice/core/data/store/StoreModule.kt#L270-L279)、[AndroidModule.kt:26–27](../../../app/src/main/kotlin/voice/app/di/AndroidModule.kt#L26-L27)。静态证据；范围内没有 FeatureFlagFactory 首次加载的测试。

### SHUI-02 / P2：卸载确认错误承诺书架扩展书籍仍可播放

- **最小位置**：[中文 strings.xml:512](../../../core/strings/src/main/res/values-zh-rCN/strings.xml#L512)，相同问题在 [默认 strings.xml:670](../../../core/strings/src/main/res/values/strings.xml#L670)。
- **当前提示**：中文称“已加入书架的书籍在删除前仍可播放”，英文称“books already on the shelf keep working until removed”。
- **触发**：将扩展书源的书加入书架，不缓存所有音频；在管理页按此提示确认卸载，然后播放尚未解析过、没有音频缓存的新章节。
- **实际影响**：卸载会移除注册表并删除扩展脚本，书架里保留的只是元数据、章节和播放进度。新章节仍须调用已卸载源的 audio 阶段，Provider 按 installed 检查会抛“扩展源不存在或已停用”，因此无法播放。只有已经落地的音频或仍有效的进程内直链可能暂时可用；它们不能支持提示中的普遍保证。用户按错误的卸载后果说明操作，会失去该书的在线播放能力，须重新导入源恢复。
- **静态复现**：导入可正常播放的 .jdr，添加一本书，保持目标章节没有缓存/直链；卸载后冷启动，点该章节。按当前路径，`ExtensionSourceBackend.resolveDirectUrl` → `useEngine` → 安装列表查找失败，播放器将其显示为内容错误。冷启动排除了旧直链掩盖问题。
- **根因和已有保护**：文案把“书架记录保留”混同“源仍可执行”。已有卸载确认确实展示这条文案，不是未使用资源；保留书架记录和进度的行为本身合理。
- **修复方向**：明确写“保留书架记录和进度；未缓存章节无法继续在线播放，需重新导入该源”。若要承诺完整播放，则必须在卸载前验证整本音频已经落地，不能仅验证 shelf 存在。增加确认内容与离线/在线行为的一致性检查。
- **证据链**：[ExtensionsScreen.kt:399–407](../../../features/extensions/src/main/kotlin/voice/features/extensions/ExtensionsScreen.kt#L399-L407) 实际显示提示；[ExtensionManager.kt:191–199](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt#L191-L199) 删除注册与脚本；[ExtensionSourceBackend.kt:248–272](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionSourceBackend.kt#L248-L272) 仍要求 audio 解析；[ExtensionEngineProvider.kt:41–44](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionEngineProvider.kt#L41-L44) 拒绝未安装源；[OnlinePlaybackCatalog.kt:968–993](../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L968-L993) 转换错误。均为静态证据；这项归属字符串/确认语义，未与 [扩展报告](extension.md) 的提交一致性问题重复。

### SHUI-03 / P2：评价星级控件没有读屏可辨认的数值和选中状态

- **最小位置**：[AskForReviewDialog.kt:59–67](../../../features/review/play/src/main/kotlin/voice/features/review/AskForReviewDialog.kt#L59-L67)。
- **触发**：Play 版本启用 `review_enabled` 且满足安装时长、未在播放、未展示过、听书进度阈值后打开评价对话框；用户使用 TalkBack 或依赖语义节点选择星级。
- **实际影响**：五个星形 LottieAnimation 只有 generic clickable，没有文本、contentDescription、onClickLabel、role、selected 或 stateDescription，外层也没有统一的可调评分语义。动画里的视觉形状不会自动变为“1 星”至“5 星”及“当前选中”的读屏信息。用户无法从控件语义辨认所选分数，确认时默认值是 5；而 [ReviewFeature.kt:57–65](../../../features/review/play/src/main/kotlin/voice/features/review/ReviewFeature.kt#L57-L65) 会依分数把用户分流到反馈或 Play 评价，选择失误有实际流程差异。
- **静态复现/验证方向**：打开此对话框，逐个聚焦星级区域并检查语义树/读屏文本，预期每个控件能读出对应分值与选中状态，当前源码未提供这些信息。随后选择低星并确认，应进入反馈路径；仅从 generic 点击节点无法获知当前值。未实际运行设备读屏，不虚构具体 TalkBack 播报原句。
- **根因和已有保护**：动画代替了有文本或选择语义的评分控件。确认和拒绝按钮本身有文本，可被读屏辨认；问题局限于星级输入，不是整个对话框不可访问。单纯把 44 dp 调到 48 dp 不能修复此信息缺失。
- **修复方向**：提供 selectableGroup 与每项可选择语义，标记具体星数及选中状态；或提供单个 1..5 范围可调控件，并保留视觉星形动画。对本地化评分标签和状态做语义测试，验证每个节点的可辨识名称及确认回调分数。
- **证据**：[AskForReviewDialog.kt:35–54](../../../features/review/play/src/main/kotlin/voice/features/review/AskForReviewDialog.kt#L35-L54)、[ShouldShowReviewDialog.kt:30–35](../../../features/review/play/src/main/kotlin/voice/features/review/ShouldShowReviewDialog.kt#L30-L35)。静态证据，现有 [ShouldShowReviewDialogTest.kt](../../../features/review/play/src/test/kotlin/voice/features/review/ShouldShowReviewDialogTest.kt) 只覆盖出现条件，不验证评分控件语义。

### SHUI-04 / P3：中文数字转换失败时跳过下一字，合法标题排序会丢失区分信息

- **最小位置**：[ChineseNumeralNormalizer.kt:50–58](../../../core/common/src/main/kotlin/voice/core/common/comparator/ChineseNumeralNormalizer.kt#L50-L58)。
- **触发**：文件名含计数前缀，紧跟并非可解析数字的中文数字字形，例如 `第一部万古神帝.mp3` 与 `第一部万界神帝.mp3`。这里的“万古/万界”是标题词语，`万` 自身没有前置数字，parse 会返回 null。
- **实际影响**：扫描中文数字 run 时 index 已移到下一非数字字符；parse 失败后只 append 最初的 char，又执行 index++，把下一字也跳过。两个例子分别跳过“古”和“界”，都变成 `第1部万神帝.mp3`。NaturalComparator 因此把两个不同文件名比较为相等，丢掉应参与排序的标题信息；它们在书架名称或章节排序中的相对次序会取决于原始枚举顺序。这里仅排序键被破坏，磁盘文件名和书名没有被实际改写，也没有证据支持称为数据删除。
- **静态复现**：分别调用 `ChineseNumeralNormalizer.normalize` 处理上述两个合法文件名，均输出 `第1部万神帝.mp3`；再使用公开 stringComparator 比较，结果为 0。现有普通中文章节测试只覆盖能成功解析的 run，没有 parse-null 回退路径。
- **根因和已有保护**：成功路径的 continue 正确跳到 run 后面；失败路径没有恢复 runStart，也没有复制完整原始 run。大数字的 MAX_VALUE 和 Long 溢出另需测试，但本问题不依赖超大输入，因此无需构造理论上的海量章节数。
- **修复方向**：失败时原样复制完整 run 并从紧随其后的字符继续，或恢复索引按原始字符逐个处理；为合法标题词语、单独“万/亿”及超范围数字回退加入用例，确保转换失败不删除任何比较字符。
- **证据链**：[ChineseNumeralNormalizer.kt:90–104](../../../core/common/src/main/kotlin/voice/core/common/comparator/ChineseNumeralNormalizer.kt#L90-L104)、[NaturalComparator.kt:30–41](../../../core/common/src/main/kotlin/voice/core/common/comparator/NaturalComparator.kt#L30-L41)、[BookComparator.kt:12–15](../../../core/data/api/src/main/kotlin/voice/core/data/BookComparator.kt#L12-L15)、[ChapterId.kt:12–13](../../../core/data/api/src/main/kotlin/voice/core/data/ChapterId.kt#L12-L13)。静态证据。

## 其他重点结论与排误

### 排序、格式和范围

- 阿拉伯数字自然排序按有效位数和逐字符比较，没有把一串文件名数字直接转为 Int/Long，因此没有确认常见长文件名数字溢出。Collator 使用 ThreadLocal，避免不同线程共享一个可变 Collator。URI comparator 按每段自然比较，前缀段相等后按深度排序。
- 中文计数前缀、全角数字/空格、连续中文数字及普通章节顺序的测试已完整阅读。对极长中文数字，pendingDigit/section 缺乏每步溢出检查；没有以不现实的超长章节编号单独立缺陷。失败分支的实际字符丢失已由 SHUI-04 覆盖。
- 时间格式按较大的时间决定位数，取分钟/秒余数，不用拼接易溢出的毫秒计算；字节格式在 bytes<=0 时返回 0 B，最大单位固定 GB，不会超数组。负播放时间、Long.MIN_VALUE 等不是从当前正常调用可确认的输入，未把理论格式输出列为缺陷。
- dp 转换、PaddingValues 相加、固定封面解码尺寸和远程封面占位符没有确认范围崩溃。

### UI 状态、生命周期与可访问性

- PlayButton 有播放/暂停名称、长按标签入口、Role.Button（长按分支）及 liveRegion。乐观状态在 playing 变化时清除，3 秒回退；未运行快速双击/媒体会话延迟仿真，不把视觉动画猜测升级为播放状态损坏。
- Announcement/Update 对话框正文有滚动边界，确认/取消动作有文本；主题的动态色仅在 API>=31 调用，低版本使用替代主题。图标绘制文件不存在业务副作用，未根据单个 path 坐标推断界面错误。
- UIAppStartInitializer 使用应用 Context 创建 Coil loader，主题监听使用应用注入的 scope，不持有 Activity。全局关闭 file last-modified cache key 值得结合封面保存路径核对；与 cover 审查者交叉确认，本地裁剪保存使用新 UUID 文件路径，因此不能直接据该选项声称“替换封面必然显示旧图”。相关裁剪缓存问题归 cover 主责，本报告不重复。
- MainScope 使用独立 SupervisorJob，调用者应自行管理生命周期。已与其他主责去重：导入退出后晚到导航由 settings/folderPicker 审查报告处理；scanner 多许可获取取消泄漏由 scanner 报告处理。本报告没有将它们重复归为所有 MainScope 或 PlaybackIoGate 的缺陷。

### 支持、评价及外部意图

- Free 支持 backend 只发出固定 HTTPS Ko-fi Website 导航；主 Activity 的 ACTION_VIEW 捕获 ActivityNotFoundException。Play 的 unavailable backend 是显式空实现。当前两个 app flavor 的 SUPPORT_DEVELOPMENT_INCLUDED 都为 false，设置页通过这个值隐藏入口，因此未把不可达的 Play 空支持页写成生产可见缺陷。
- 评价仅 Play 依赖实际实现，Free 使用 noop；MailToContract 使用 ACTION_SENDTO + mailto，并将固定收件人以 EXTRA_EMAIL 传入，调用端捕获无邮件客户端异常。未访问外部站点、未发送邮件、未执行评分或捐赠。
- 评价出现条件依赖 flag、播放状态、安装至少两天、未展示标志和 BookRepository 进度阈值；setShown 用 DataStore 持久化。当前逻辑属于进度启发式，并非精确听书时长累计；没有把“用户能拖进度条达到阈值”当安全漏洞。
- review/remote 请求中的错误处理与取消已阅读；没有设备证据证明 PlayManager 对象实例变化会令 ReviewInfo 无效，因此未立该项。

### flags 持久化和资源兼容

- overrides 用 DataStore 原子更新；映射是不可变替换并通过 volatile 发布。类型不匹配时安全回退 remote/default，不做不安全强转。MemoryFeatureFlag 的 overwrite/clear 保留与恢复默认值，测试 fake 无额外磁盘副作用。
- 当前 factory.flow 只由 overridesStore 的发射驱动，没有独立的 RemoteConfig 变更流。刷新后即时 UI 更新还需额外事件；本轮未针对真实 Firebase 新值运行验证，未与已确认的首次本地覆盖问题混为一项。
- 默认和中文 528 个键结构一致；Android 的中文 plurals 使用 other 分支，缺少英文 one 分支不是缺陷。除了 SHUI-02 的卸载后果误述，未确认实际会导致格式异常的翻译问题。

## 覆盖清单和限制

逐文件记录见 [shared-ui.json](../coverage/shared-ui.json)。full 表示完整读取，不表示测试已全部覆盖该行为；partial 明确记录只读了哪一段或只做了结构解析。模块范围外的 app、播放器、数据层等调用追踪也分别记录，未把局部追踪算为全文件审查。

本代理实际运行的验证只有只读资源/覆盖 JSON 结构检查；Gradle 的统一运行结果以 [统一验证](../validation.md) 为准。TalkBack、Android 原生解码、Play in-app review、外部邮件处理器以及持久化首值故障注入尚未由本代理实机验证。
