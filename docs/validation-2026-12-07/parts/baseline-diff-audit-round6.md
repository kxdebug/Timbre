# Round6 初始工作区差异审计

本记录只审计当前改动相对本轮初始工作区的范围与内容保留情况，不给94项问题新增运行结果，也不代表最终版本已全面完成。审核结论：在本次纳入范围内，未发现与这批修复无关的生产覆盖、依赖版本升级或新 feature→feature / core→feature 声明。已有改动中仍被修改的文件没有被当作“用户内容未变”；它们的实际文本差异全部保留，便于复核。

主证据为 [snapshot03逐项JSON](<baseline-diff-audit-round6-snapshot-03.json>)、[snapshot03生产文本差异](<baseline-diff-audit-round6-snapshot-03-production.diff>)、[策略与内容保留检查](<baseline-diff-audit-round6-snapshot-03-checks.json>)。采集时间为 **2026-12-07 11:26:23.937–11:26:25.167，Asia/Shanghai（UTC+08:00）**；随后11:26:25.479逐项复查1085个当前输入，未发现与该快照不一致的字节。该时间点之后的改动不能自动获得本记录结论。

基准严格采用 [初始清单](<../baseline-source.json>) 与 [初始ZIP](<../../../.device-validation/review-fixes-20261207/workspace-baseline.zip>)，没有以HEAD的文件内容或diff代替它。只读Git命令用于列出当前tracked/untracked路径和取状态元数据；未运行恢复、重置、清理、Gradle或ADB，也没有覆盖任何生产、测试或既有文档。

| 基准检查 | 实际值 |
|---|---|
| 清单 SHA-256 | `91fc541b198f263658e83041e993ada6bc7fc09962c8a41588c82c292760d6a2` |
| ZIP SHA-256 | `1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5` |
| 清单文件数 / ZIP普通文件条目数 | 943 / 943 |
| ZIP条目路径集合、重复路径、逐项SHA-256和字节数 | 全部吻合，无重复路径 |
| ZIP压缩文件字节数 | **10,159,801** |
| 943项原始文件字节数之和 | **20,904,895** |

压缩文件大小与解压后文件总字节数含义不同，不能都记为“源码总字节数”。ZIP只逐项读取，没有解压覆盖工作区。二进制只做哈希与字节数记录；本次被修改或新增的269项全部是文本，二进制变化为0。

本轮文件范围如下。当前路径发现方式沿用初始采集规则，覆盖app、core、features、navigation、plugins、scripts、gradle及原来指定的根文件，排除build、.gradle、.kotlin产物和Google Services凭据。

| 分类 | 既有文件修改 | 新增文件 | 合计 |
|---|---:|---:|---:|
| 生产Kotlin/Java | 106 | 9 | 115 |
| 生产资源 | 2 | 2 | 4 |
| 构建文件 | 3 | 0 | 3 |
| 开发脚本 | 1 | 0 | 1 |
| 测试/仪器输入 | 15 | 131 | 146 |
| 合计 | **127** | **142** | **269** |

943个初始文件中，816个与ZIP逐字节一致，127个有修改，**删除0个**。当前纳入1085个文件。生产差异附件包含全部123个非测试变化文件；换行差异在JSON中保留CRLF/LF计数，附件的hunk统一换行以便读代码，原始字节SHA不做规范化。146个测试输入只做路径、状态、哈希与字节数清点；本审计没有逐条重新评判它们的oracle或执行它们。

初始 [Git状态快照](<../../../.device-validation/review-fixes-20261207/git-status-before.bin>)在943个文件内记录82个已修改文件、120个未跟踪文件；另741项状态未列出。这202项原有dirty/untracked输入中，165项字节完全保留，37项本轮有修改；两份完整路径列表在策略检查JSON中。状态仅用于提示“原来就有用户内容”，不用于判定本轮内容变化，更不能据当前git diff为空忽略原来未跟踪模块。

已逐段审核全部非测试hunk，并与 [94项发现](<../../code-review-2026-12-07/findings.json>)及各修复合同对照。下表说明涉及用户已有实现的主要变化与保留点；这是范围审核，不替代行为验证。

| 范围 | 差异内容与审核判断 |
|---|---|
| 数据 / SAF / 扫描，43个文件 | 原子内容变换、完整注册快照、旧状态迁移、书签所有者/恢复映射、可观测章节更新；文件读取异常继续向上传播，扫描保留完整性边界；MP4 track映射/边界/短读、WebDAV Matroska读取、封面完整发布及失败收尾。变更均与DATA、SCN、SET-03及必要调用方接线相符。没有删除初始数据模型文件或改导出的Room schema。 |
| 云盘，4个文件 | 百度按稳定ID重新取元数据并校验fs_id；天翼显式错误数组和家庭枚举错误继续传播；空目录刷新按已有成功时间戳节流；注销不被离页任务取消。删除路径缓存是CLOUD-01规定的身份修复，非无关回退。原云盘播放、凭据、Quark实现和登录浏览屏仍与初始ZIP一致。 |
| 在线源，11个文件 | 同源鉴权、范围请求偏移、缓存路径/所有权/取消、最新进度写入与恢复隔离、按源恢复任务、HLS会话上下文和显式选章token；保留原有内置/扩展源分派。新增内部会话关联没有新增跨feature依赖。 |
| 播放，11个文件 | HLS按章节工厂、等长队列身份同步、Book/Chapter/Mark选播、迟到回退/连接失败恢复、可取消预取、强制在线flush、动态offload设置及PB-01异步销毁。清理和flush顺序在代码差异中可查；本记录不声明这些路径运行通过。 |
| WebDAV core，10个文件 | 逐资源DAV状态、同源Digest、范围校验、缓存启停/旧进程磁盘、排除列表迁移、已保存密码测试、备份身份与条件删除/原子恢复及取消资源所有权。条件删除/恢复安全措施保留，没有改为直接覆盖写入或无条件目录删除。 |
| 书架，7个文件 | URL成员迁移、文件夹实际顺序备份、删除放IO、未知时长分类、搜索去重、移架协调及显式选章交接。原书架集合/拖放/选择等其它实现保留，不以整文件替换撤回用户功能。 |
| WebDAV界面，6个文件 | 保存/测试/列表generation保护、根目录边界、加载中提交与返回保护、密码语义、清缓存用量刷新。仍在原feature内实现，core新增必要密码探测方法未依赖feature。 |
| Widget，3个生产文件 | RemoteViews显式恢复可见性、暂停位置订阅及goAsync等待有界渲染；原布局与资源未被替换。 |
| 播放界面和书签，6个文件 | 捕获seek的书/章/mark，Controller实际接线、冷态/切书保护、BUFFERING的播放意图、IME单次提交、书签读取最新位置。原构造与其它屏幕逻辑保留；seek UI接线没有遗漏在仅测试中。 |
| 公共服务、评价和资源等 | 摇晃监听finally清理、当前系统时区、公告成功空响应、持久更新提示、评价星级语义及两locale文案、裁剪缓存键、中文数字保留字符、首启播放与导入离页保护，均对应已有问题。 |
| 模块生成器 | 唯一变化开发脚本是 [模块生成器](<../../../scripts/new_module.main.kts>)，增加路径/注册/运行目录检查并要求新建目录成功。根设置和已有模块构建文件未被该脚本改写。 |

尤其核对了大幅改动或用户原实现附近的保留情况：

- [扩展管理器](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt>)把文件切换和注册表提交放在受取消保护的区域，并在异常时回滚；原sourceEnabled、sourceOrder和包的插入位置处理保留。此处是否具备进程kill后恢复能力属于EXT-02待验行为，不能从范围审核得出通过结论。
- [在线源服务](<../../../core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt>)恢复合并仍保留封面、元数据和按addedAt插入的原政策；新增互斥/会话失效及本地下载清理有对应OL问题，未把整段已有源支持删掉。
- [原书架成员实现](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsStore.kt>)只新增迁移方法，原集合定义、顺序与其它成员操作保留；[备份贡献者](<../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsBackupContributor.kt>)改读UI实际tileOrder，没有重排无关列表。
- [PlayButton](<../../../core/ui/src/main/kotlin/voice/core/ui/PlayButton.kt>)仍逐字节等于本轮初始ZIP。此前相对Git索引的末尾空行提示不能归给本轮；本审计没有清理它。

构建方面只有以下3份文件有差异，全部增量均是测试所需：

| 构建文件 | 完整变更范围 |
|---|---|
| [app构建](<../../../app/build.gradle.kts>) | androidTest增加Room schema assets；增加8个既有版本目录alias与1个core项目的androidTestImplementation。默认applicationId、版本、flavor、签名、buildTypes、打包和release任务段均保留。 |
| [评价feature构建](<../../../features/review/play/build.gradle.kts>) | 增加Compose UI的testImplementation及debug测试manifest依赖；没有releaseImplementation或版本变化。 |
| [Widget构建](<../../../features/widget/build.gradle.kts>) | 增加MockK/coroutines test依赖，均引用已有alias。 |

41个重点策略文件逐字节与ZIP相同，完整哈希在策略JSON：包括 [根设置](<../../../settings.gradle.kts>)、[根构建](<../../../build.gradle.kts>)、[Gradle属性](<../../../gradle.properties>)、[版本目录](<../../../gradle/libs.versions.toml>)、构建约定插件、wrapper JAR/properties、[正式manifest](<../../../app/src/main/AndroidManifest.xml>)、[ProGuard配置](<../../../app/proguard.pro>)、19份Room schema、[CI签名脚本](<../../../scripts/ci_signing_setup.sh>)、[Play访问脚本](<../../../scripts/ci_setup_play_access.sh>)、[发布标签脚本](<../../../scripts/determine_release_tag.main.kts>)及 [Gradle bootstrap脚本](<../../../scripts/gradle_bootstrap.sh>)。app构建的身份/flavor、签名/buildTypes、打包/release ABI、Play验证任务接线4段另外按规范化换行hash逐段吻合。没有依赖版本目录或settings插件版本变更。

模块依赖检查读取初始和当前所有纳入的Gradle文件，解析literal `projects.*` 与 `project(":...")`，accessor未解析项为0。没有执行Gradle求值，故不把该检查冒称运行时/传递依赖解析。

- 新项目边只有 `:app → :core:extension-engine`，所在声明是androidTestImplementation。生产声明没有新项目边，也没有删除原项目边。
- 新 feature→feature 为0，新 core→feature 为0；core main新增feature import为0，初始/当前core main此类import也均为0。
- 初始ZIP中已有3条feature→feature声明：[播放器feature构建](<../../../features/playbackScreen/build.gradle.kts>)的 `:features:playbackScreen → :features:sleepTimer`，以及 [免费支持构建](<../../../features/support/free/build.gradle.kts>)、[Play支持构建](<../../../features/support/play/build.gradle.kts>)到 `:features:support:api`。这三份构建文件本轮未变；本审计保留它们为原有状态，不将其报告为本轮新增违规或顺手重构。
- BSH-02跨存储成员迁移经现有core数据合同到feature实现；BSH-04移架协调器仍归书架feature；没有增加core对feature实现的声明。

本记录采用的播放服务固定点是 [最终Service](<../../../core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt>) SHA-256 **`dd40e6c078d296160e853ea7e2a7dd536303570aa2e13d79f6fb381ecf863c51`**（显式独立CoroutineScope，保留原dispatcher），PUI ViewModel为 [当前VM](<../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt>) SHA-256 `4e246a1e0e24d205cb04f172f9d5d7f733cad1e159ecf8fbe221f9a29d6ae645`。最早snapshot01保留旧`launch(NonCancellable)`中间固定点；snapshot02已含最终Service。第二到第三快照的 [结构化变化记录](<baseline-diff-audit-round6-snapshot-03-transition.json>)只有一个新teardown测试哈希变化，非测试变化为0。这里的版本说明纠正了整理时曾把snapshot01的Service哈希口头归给snapshot02的误标；原证据未改写。

本次审核仍有明确边界：

1. 初始采集没有纳入`.github/`、`fastlane/`、`signing/`、wrapper启动脚本或Google Services凭据，**无法仅依本轮943项证明这些范围的初始字节未变**。对39个当前可列出的CI/发布/wrapper范围文件仅保存当前哈希和字节数，以及初始/当前Git状态元数据相同这一事实；它不是缺失的初始文件内容证据。被ignore的签名/Google凭据不在路径清点中，本审计未读取或披露它们。
2. 816项相同是字节级结论；127项变更中哪些行原来由用户还是更早代理编写，初始ZIP没有逐行作者信息。对37个初始dirty文件，本记录只能给出全部差异及按修复合同审核后的“未见无关覆盖”，不能声称用户全部原行都未动。
3. 此为一次固定时间的生产/构建/资源范围审计，不证明业务正确性或所有失败已修复。测试oracle逐项追踪、设备/宿主实跑、真实厂商合同及94项矩阵仍由lead继续收口。
4. 采集后所有生产或构建变化需要以新label再执行审计并重新审核新增hunk；测试源码也须与最终APK/冻结清单另行绑定。不要覆盖这里的证据文件或以旧快照标签给新版本背书。

复查工具是新增的 [基准差异工具](<../tools/baseline_diff_audit_round6.py>) 与 [策略检查工具](<../tools/baseline_diff_audit_checks_round6.py>)。工具只新建专属JSON/diff，已有label会拒绝覆盖。主JSON SHA-256为 `7760ed007f838db20dc87678c9c4157d6a106c7bdbfa0fe12290a5d209f5062f`；生产diff SHA-256为 `7cd61622bc5453c1268b9b122cf5474b455caecf8b9063a476b636c232ee9969`。原清单、ZIP、矩阵与其它既有文档未被本审计修改。
