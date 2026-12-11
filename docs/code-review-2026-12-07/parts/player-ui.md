# 播放器界面、书签、睡眠设置与桌面组件审查

审查日期：2026-12-07。主责范围为当前工作区的 `features/playbackScreen`、`features/bookmark`、`features/sleepTimer`、`features/widget`，排除所有 `build`。已用 glob 枚举并用 read 连续分段读完四模块全部 56 个文件：源码、现有测试、四份构建脚本与全部 UI/XML 资源。四模块当前均无独立 manifest；书签、睡眠设置和 widget 模块当前没有测试源码。相关应用 receiver/组件 metadata 也已追踪。完整逐文件清单见 [player-ui.json](../coverage/player-ui.json)。

先前已完整阅读根 [AGENTS.md](../../../AGENTS.md) 与 [architecture.md](../../../docs/architecture.md)。本代理不修改生产/测试代码、不自行运行 Gradle、不创建子代理；统一测试结果见主代理的 [validation.md](../validation.md)。下列 7 项均为**静态证据**，包括 P2 五项、P3 两项；复现步骤均为待运行的验证方案。播放内核的问题单列在 [playback.md](playback.md)，这里不重复计数。

## PUI-01 · P2 · 拖动进度跨越自然换章后，松手会 seek 新章节

**最小位置：**[BookPlayViewModel.kt:546–552](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt#L546-L552)。拖动回调位置为 [SliderRow.kt:103–104](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/view/SliderRow.kt#L103-L104)。

**触发条件与影响：**用户在章节末尾按住进度条拖动，播放器在松手前自然切到下一章；或耳机/车载在拖动期间切章。松手提交的时间会应用到新章，可能跳过新章开头几分钟，而用户操作时看到和选择的是上一章时间轴。

**复现方案：**播放一个多章书，A 剩余 1 秒时拖住滑块至 20% 并保持；等待自然进入 B 后再松手。A/B 都用 10 分钟以排除 duration 变化的干扰。当前实现将 B seek 到约 2 分钟；正确结果应绑定原 A 或取消该过期手势，不应改 B。

**根因与证据：**[SliderRow.kt:37–50](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/view/SliderRow.kt#L37-L50) 只接收 duration/playedTime，没有 chapter/mark identity，localValue 又是无 key 的 remember。回调仅提交一个 Duration，没有拖动开始时的身份。[BookPlayContent.kt:104–111](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/view/BookPlayContent.kt#L104-L111) 复用同一 SliderRow。ViewModel 在最小位置**松手后**重新查询 currentBook，再以其当前章和 mark.start 计算 seek 目标。

**已排除保护：**[PlayerController.kt:109–110](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L109-L110) 校验的是调用者传入的 book 和目标 index；同一本书的新章节完全能通过，不能修复 UI 已经传错身份。现有 viewmodel tests 验证普通选章，没有模拟拖动期间的自然换章；没有 SliderRow 手势测试。

**修复方向：**把稳定 chapter/mark ID 与起始时长传给进度条，在拖动开始时捕获，提交含身份的 seek 请求；时间轴身份变化时重置/取消手势，或明确 seek 原项。不要在提交阶段重新推断手势属于哪个当前章节。

## PUI-02 · P2 · 在线缓冲使用 isPlaying 作为播放意图，出现“显示播放，点击却暂停”

**最小位置：**[BookPlayViewModel.kt:209–215](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt#L209-L215)。

**触发条件与影响：**在线书已有 live snapshot，用户已要求播放（playWhenReady=true），但正在首次缓冲、seek 缓冲或网络中途停顿；URL 解析已经结束，`resolvingBooks` 为空。Media3 在 STATE_BUFFERING 时 `isPlaying=false`。UI 此时显示播放图标而不是暂停，700ms 缓冲指示也不会出现；用户点击看似“播放”的按钮，控制器实际按 playWhenReady=true 执行 pause，等待中的播放被取消。

**复现方案：**先正常播放在线章节，限制媒体 CDN 读速使其进入 BUFFERING，保持源 URL 已解析完毕。等待超过 700ms：观察 UI 为播放图标且无等待环。点按钮，检查 playWhenReady 从 true 变 false。也可在 Molecule 测试输入 `live.isPlaying=false + manager.Playing + buffering=true + resolvingBooks=empty` 精确验证。

**根因与证据：**最小位置优先使用 `livePlaybackState?.isPlaying`，只有 snapshot 为 null 才使用 manager 的播放意图；随后又以它计算 `stalled = isPlaying && buffering`。真实 snapshot 在 [LivePlaybackState.kt:35–41](../../../core/playback/src/main/kotlin/voice/core/playback/LivePlaybackState.kt#L35-L41) 取 MediaController.isPlaying。播放/暂停图标直接由 [PlaybackRow.kt:45–49](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/view/PlaybackRow.kt#L45-L49) 的 playing 驱动，但按钮动作在 [PlayerController.kt:239–245](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L239-L245) 以 playWhenReady 判断暂停。两个语义在缓冲时相反。

**已排除保护：**[PlayStateDelegatingListener.kt:28–33](../../../core/playback/src/main/kotlin/voice/core/playback/playstate/PlayStateDelegatingListener.kt#L28-L33) 已特意让缓冲且 playWhenReady=true 保持 Playing，但非空 snapshot 覆盖了它。`rememberWaitingForAudio` 的延迟机制只有 stalled=true 才启动。现有 [BookPlayViewModelTest.kt:428–445](../../../features/playbackScreen/src/test/kotlin/voice/features/playbackScreen/BookPlayViewModelTest.kt#L428-L445) 使用 null live flow 测“已暂停且缓冲”，没有测试上述 live 非空、仍有播放意图的场景。

**修复方向：**分别表达“请求播放/可暂停”的意图与“音频实际在推进”的状态；主按钮和缓冲指示使用前者加 buffering，进度 tick/实际播放统计使用后者。live state 若要承担按钮语义，应携带 playWhenReady 或等价意图。

## PUI-03 · P2 · Widget 从无书变为有书后，播放键和进度仍可能保持隐藏

**最小位置：**[WidgetUpdater.kt:185–187](../../../features/widget/src/main/kotlin/voice/features/widget/WidgetUpdater.kt#L185-L187)。先前隐藏的位置为 [WidgetUpdater.kt:169–175](../../../features/widget/src/main/kotlin/voice/features/widget/WidgetUpdater.kt#L169-L175)。

**触发条件与影响：**桌面 widget 已显示过“没有正在播放的书”，之后用户导入/选择一本书，widget 更新复用相同 layout。正常 AppWidgetHostView 的 RemoteViews reapply 保留旧 View 实例；present 分支没有恢复 VISIBLE，标题和封面虽然更新，播放/快进/快退、进度和时间仍消失，widget 无法控制播放。compact 布局同样会丢 playPause/progress。

**复现方案：**清空当前书后添加 widget，让 absent 更新完成；随后选择并播放一本书，不删除 widget、不改变尺寸。观察标题变化但按钮/进度未出现。测试可把 absent RemoteViews.apply 到 FrameLayout，再把 present RemoteViews.reapply 到同一实例，验证 visibility 仍为 GONE。

**根因与证据：**absent 分支显式设多项 GONE；present 分支 [WidgetUpdater.kt:146–155](../../../features/widget/src/main/kotlin/voice/features/widget/WidgetUpdater.kt#L146-L155) 构造相同 layout ID，并在最小位置开始设图片、点击等属性，却没有设置 playPause/progress/elapsed/total/rewind/fastForward 为 VISIBLE。后面的 visibility 操作只管理 summary 和 compact 隐藏项。[普通布局](../../../features/widget/src/main/res/layout/widget.xml) 与 [compact 布局](../../../features/widget/src/main/res/layout/widget_compact.xml) 的默认可见性只在首次 inflate 时生效，不会自动重置 reapply 的旧 View 状态。

**已排除保护：**每次 new RemoteViews 不等于 launcher 每次重新 inflate；相同 layout 的常规更新会 reapply。present 不会因为内容从 null 变非 null 而换 layout。当前 widget 模块无 RemoteViews 状态转换测试。

**修复方向：**每份完整 RemoteViews 都显式写出依赖状态的可见性：present 先恢复必要控件，compact 再隐藏不适用项；同时覆盖 absent→present、present→absent 与大小布局切换测试。

## PUI-04 · P2 · 暂停时在同章 seek，Widget 过滤掉位置更新后长期显示旧进度

**最小位置：**[TriggerWidgetOnChange.kt:79–83](../../../features/widget/src/main/kotlin/voice/features/widget/TriggerWidgetOnChange.kt#L79-L83)。

**触发条件与影响：**widget 和播放器均已在暂停状态；用户在播放器内把同一章从 1 分钟拖到 5 分钟。持久化正确更新，但 widget 不再刷新，持续显示 1 分钟的进度/已播放时间，直到播放状态或章节身份再次改变。此情况不依赖实验 flag 或持久化竞态。

**复现方案：**暂停并等待 widget 稳定显示当前进度；同章 seek 到明显不同时间，保持暂停。等待超过 ticker 间隔及持久化间隔，widget 仍旧；点击播放或换章后才刷新。

**根因与证据：**currentBookChanged 的 distinct 比较只看 book ID、chapters 和 currentChapter，不看 positionInChapter；位置虽改变仍被判相同。其余触发器 [TriggerWidgetOnChange.kt:43–55](../../../features/widget/src/main/kotlin/voice/features/widget/TriggerWidgetOnChange.kt#L43-L55) 是 currentBook ID、播放状态和仅 Playing 时存在的 ticker。暂停同章 seek 不会触发任何一项。[PositionUpdater.kt:84–85](../../../core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L84-L85) 已对暂停 seek 强制 flush；[BookContentRepoImpl.kt:90–98](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt#L90-L98) 已在写入后发出更新，不是数据库未保存。

**已排除保护：**WidgetUpdater 确实会读 position，但它只有被触发后才读取；2 秒 ticker 在 Paused 时是 emptyFlow。[widget metadata](../../../app/src/main/res/xml/widget_info.xml) 未设置周期更新，且周期更新也不能替代交互后的及时刷新。在线同章暂停 seek还缺少 shelf/position 触发，但本项以本地流程即可完整证明。

**修复方向：**订阅独立 positionFlow/播放器位置不连续事件，至少在暂停时对位置变化触发一次更新；保留 Playing 时的节流，避免每 400ms 构造 RemoteViews。不要把“避免频繁刷新”实现为完全忽略暂停位置变化。

## PUI-05 · P2 · 冷启动 Widget 广播结束时异步更新仍未完成，进程可被回收

**最小位置：**[BaseWidgetProvider.kt:31](../../../features/widget/src/main/kotlin/voice/app/features/widget/BaseWidgetProvider.kt#L31)。另一路是 [BaseWidgetProvider.kt:40](../../../features/widget/src/main/kotlin/voice/app/features/widget/BaseWidgetProvider.kt#L40)。

**触发条件与影响：**应用进程仅因 APPWIDGET_UPDATE 或尺寸变更广播冷启动，主界面/前台服务均未运行；数据读取或封面解码仍在进行。onReceive 返回后没有 PendingResult 保持广播执行，系统可以回收这个后台进程；widget 更新可能从未送达，停留初始布局、旧书或旧图标，直到下一次打开应用。

**复现方案：**结束应用后台进程，在桌面新增 widget 或触发尺寸变更；让初次仓库读取/封面加载延迟，通过后台进程回收或系统内存压力在 receiver 返回后、updateAppWidget 前终止进程。日志可看到 onReceive 已返回而更新尚未提交。此为生命周期竞态，不能宣称每次冷启动必现。

**根因与证据：**onUpdate/onAppWidgetOptionsChanged 只调用无挂起返回值的 update；[WidgetUpdater.kt:83–94](../../../features/widget/src/main/kotlin/voice/features/widget/WidgetUpdater.kt#L83-L94) 立即 launch 到私有 Dispatchers.IO scope，读取 DataStore、装配书和执行 Coil，广播已先返回。receiver 本身 [BaseWidgetProvider.kt:18–24](../../../features/widget/src/main/kotlin/voice/app/features/widget/BaseWidgetProvider.kt#L18-L24) 没有 goAsync/完成等待，也没有交给持久任务。

**已排除保护：**AppInitializer 中 TriggerWidgetOnChange 也使用进程内协程，不能在广播返回后保活进程。播放控制的 [WidgetButtonReceiver.kt:36–55](../../../core/playback/src/main/kotlin/voice/core/playback/receiver/WidgetButtonReceiver.kt#L36-L55) 虽然使用 goAsync，但它是另一个 receiver，不覆盖 widget 渲染广播。应用 manifest 已正确注册 provider，问题是异步工作未归属广播生命周期。

**修复方向：**提供可等待的 suspend update，在 receiver 中 goAsync 并在有界任务完成后 finally.finish；耗时工作可交给适当的持久任务。不要仅把已有 fire-and-forget 的 update 再包一层 goAsync，因为那样仍无法等待实际更新完成。

## PUI-06 · P3 · 添加书签的键盘完成操作不关闭对话框，容易重复保存

**最小位置：**[AddBookmarkDialog.kt:55–58](../../../features/bookmark/src/main/kotlin/voice/features/bookmark/dialogs/AddBookmarkDialog.kt#L55-L58)。

**触发条件与影响：**用户输入书签名称后用软键盘 Done 提交。书签已写入，但对话框仍留在屏幕，用户可再按 Done 或点“确定”，重复生成多个同名/近似同位置书签，缺少已完成的反馈。

**复现方案：**打开添加书签，输入名称，按键盘 Done，再点击对话框“确定”。当前会新增两条，且第一次 Done 后对话框没有消失。重复 Done 可继续追加。

**根因与证据：**IME 分支只调用 onBookmarkNameChoose；同文件 [AddBookmarkDialog.kt:65–67](../../../features/bookmark/src/main/kotlin/voice/features/bookmark/dialogs/AddBookmarkDialog.kt#L65-L67) 的确定按钮则提交并 dismiss。回调 [BookmarkViewModel.kt:175–185](../../../features/bookmark/src/main/kotlin/voice/features/bookmark/BookmarkViewModel.kt#L175-L185) 只添加/排序/滚动，不会 closeDialog。[BookmarkRepoImpl.kt:38–47](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookmarkRepoImpl.kt#L38-L47) 每次生成新随机 ID，所以不是覆盖原记录。

**已排除保护：**编辑书签的 IME 分支已经同时 dismiss，不能保护添加路径；数据库 REPLACE 只按随机 ID 冲突，不会按名称/时间去重。当前 bookmark 模块无此交互测试。

**修复方向：**把 Done 与确认按钮接到统一提交函数，明确关闭对话框；若保存异步，增加提交中状态或一次性消费，防止多次点击生成重复记录。

## PUI-07 · P3 · 默认持久化模式下新增书签使用旧 BookContent，时间落后界面进度

**最小位置：**[BookmarkViewModel.kt:177–181](../../../features/bookmark/src/main/kotlin/voice/features/bookmark/BookmarkViewModel.kt#L177-L181)。播放器长按快速书签也调用同样的 resolver，见 [BookPlayViewModel.kt:532–538](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt#L532-L538)。

**触发条件与影响：**本地/WebDAV/网盘书在播放，experimental_playback_persistence 关闭（默认），位置已通过高频 positionFlow 前进，但尚未到下一次 3 秒落盘；此时添加书签。保存时间取的是上次持久化的 BookContent，通常落后实际点击位置最多约 3 秒，IO 排队时还可能更久。界面可见的时间与书签跳回位置不一致。

**复现方案：**保持正常默认配置，在持久化刚完成后继续播放约 2 秒，长按播放器书签按钮；对比点击时的进度与新书签 time。精确测试可设 repo BookContent.position=10s、positionFlow/live controller=12s，再新增，当前写入 10s。

**根因与证据：**新增调用 currentBookResolver.book；[CurrentBookResolver.kt:34–43](../../../core/playback/src/main/kotlin/voice/core/playback/CurrentBookResolver.kt#L34-L43) 在本地记录存在且实验 flag 关闭时直接返回仓库书，完全不覆盖 live snapshot。[BookRepositoryImpl.kt:150–158](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt#L150-L158) 的非 persist 更新只 publishPosition，不更新 BookContent；[PositionUpdater.kt:139–161](../../../core/playback/src/main/kotlin/voice/core/playback/playstate/PositionUpdater.kt#L139-L161) 将落盘节流为 3 秒。UI 已通过 [BookPlayViewModel.kt:134–136](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt#L134-L136) 订阅新位置，书签写入却由 [BookmarkRepoImpl.kt:38–45](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookmarkRepoImpl.kt#L38-L45) 直接取旧 BookContent.time。

**已排除保护：**实验 live overlay 只在开启时生效；在线书走另一条 live/catalog 路径，因此本项不把在线情况混入。默认值来自 [FeatureFlagFactory.kt:43–46](../../../core/featureflag/src/main/kotlin/voice/core/featureflag/FeatureFlagFactory.kt#L43-L46)，实验 flag 绑定未覆盖默认 false。现有测试使用位置固定且立即返回的 mock Book，未验证书签点击时的 live 与持久化位置差异。

**修复方向：**书签这种按当前瞬间创建的操作独立取得播放器 live snapshot，或合并 repo.positionFlow 最新值；无需为了准确书签重新开启高频数据库写入，也无需依赖持久化实验开关。记录点击时的不可变快照，避免异步延迟后再取变化中的位置。

## 已完成的核对与边界

- 进度显示已处理未知时长为正数，直播 UI 隐藏 slider/快进快退；没有把这些已实现的保护当缺失。引擎有限占位 clip 的独立问题见 [PB-09](playback.md#pb-09--p2--在线未知时长使用有限占位-clip超过-30-分钟的音频被截断)。
- 睡眠自定义分钟范围为 1–1440，输入解析有界，选择值写回共享偏好；睡眠结束后额外回退与自动回退叠加在实现中有明确约定，未重复报告。睡眠 dialog 当前没有独立测试，但测试缺失本身不作为缺陷。
- 在线取流错误按 bookUri 过滤，有独立对话框，长错误文案可滚动、可选中；现有文本测试检查了前缀/调用栈剥离及本地化兜底，没有把“源错误完全不展示”上报。
- widget 已有 IO scope、更新 Mutex、封面 Bitmap 缓存、online catalog fallback、空书状态和 compact 布局；这些能减少重复工作，但不能代替状态恢复、事件触发与广播生命周期。
- Bookmark 的普通新增/编辑/删除均追踪到实际 Room DAO；没有把一次加载而非实时订阅、未证明的数据库操作重排或单纯缺测试作为独立问题。

所有 56 个主责文件均完整读取。附带追踪依赖的完整/部分读取情况在覆盖 JSON 单列；没有读取的其他 feature 文件不声称全量覆盖。模块已发现的问题均未修改；统一单元测试通过只能证明现有用例，尚不能证明上述手势、RemoteViews reapply、广播回收和缓冲交互场景已经通过。
