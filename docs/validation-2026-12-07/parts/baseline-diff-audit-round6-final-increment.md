# Round6 最终冻结源码增量审计

本次以 [初始943项清单](<../baseline-source.json>) 和 [初始工作区ZIP](<../../../.device-validation/review-fixes-20261207/workspace-baseline.zip>)重新扫描当前源码，并把 [snapshot03审计](<baseline-diff-audit-round6-snapshot-03.json>)之后的变化单独核对。结论：本次新增量恰为4个生产文件与2个新测试，均属于EXT-02进程恢复或PB-07暂停选章修复；没有发现无关覆盖、新构建/资源变化、依赖版本变更或新禁止方向项目依赖。本记录只给范围与版本证据，不给测试结果或94项完成结论。

采集时间 **2026-12-07 11:56:14.482–11:56:15.863，UTC+08:00**；随后11:56:16.171再次核对全部记录输入，没有采集内漂移。文件数由实际扫描取得，当前是 **1088项**，未沿用此前1085项。

主要证据：

- [本次逐项JSON](<baseline-diff-audit-round6-final-increment-01.json>)：完整初始ZIP核验、当前路径与哈希、依赖声明和范围限制。
- [相对初始ZIP的完整生产差异](<baseline-diff-audit-round6-final-increment-01-production.diff>)：全部125个非测试变化文件，二进制只记哈希和元信息。
- [相对snapshot03的6文件增量](<baseline-diff-audit-round6-final-increment-01-since-snapshot03.diff>)及 [逐项重建核验](<baseline-diff-audit-round6-final-increment-01-verified-delta.json>)：旧生产文本从初始ZIP加旧差异重建，先确认旧SHA-256与字节数相符，再生成增量，未读取HEAD版本。
- [策略及用户原改动保留检查](<baseline-diff-audit-round6-final-increment-01-checks.json>)和 [新旧路径/哈希转换清单](<baseline-diff-audit-round6-final-increment-01-transition.json>)。

初始清单SHA-256仍为 `91fc541b198f263658e83041e993ada6bc7fc09962c8a41588c82c292760d6a2`；ZIP SHA-256仍为 `1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5`。943个ZIP条目路径、SHA-256和字节数全部吻合，无重复路径。ZIP压缩大小 **10,159,801 bytes**，文件原始字节数合计 **20,904,895 bytes**，两者含义不混用。

| 相对本轮初始ZIP | 既有文件修改 | 新增 | 合计 |
|---|---:|---:|---:|
| 生产Kotlin/Java | 107 | 10 | 117 |
| 生产资源 | 2 | 2 | 4 |
| 构建文件 | 3 | 0 | 3 |
| 开发脚本 | 1 | 0 | 1 |
| 测试/仪器输入 | 15 | 133 | 148 |
| 总计 | **128** | **145** | **273** |

815个初始文件字节完全一致，128个初始文件修改，**初始文件删除0个**。当前1088项 = 943 + 145。此次新增3个文件是恢复实现和两份测试；Manager与VoicePlayer之前已经是本轮变化文件，Store此前与初始字节相同，因此相对初始修改数由127变128。当前273个变化均为文本，二进制变化为0。

相对snapshot03的增量与归属如下；除此6项，其余已记录输入的SHA-256没有变化，构建和资源增量均为0。

| 文件 | 相对snapshot03 | 本次行为/测试范围 |
|---|---|---|
| [ExtensionManager](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt>) | 修改 | 本地读取/变更前先协调未完成事务；生成严格递增的安装代次；切换前发布pending；注册成功/失败均由同一恢复逻辑收尾。 |
| [ExtensionStore](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionStore.kt>) | 修改 | packages DataStore增加恢复migration；通用create新增默认空migration参数并传递。原安装包数据类字段、默认值和serializer处理未被改写。 |
| [ExtensionInstallRecovery](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionInstallRecovery.kt>) | 新增 | 根据最后注册的manifest与installedAtMillis判断candidate是否提交，恢复旧备份或保留已提交live；清理工作成功后才移除journal。含旧无journal文件布局的保守处理及目录边界检查。 |
| [ExtensionStartupRecoveryTest](<../../../core/extension/src/test/kotlin/voice/core/extension/ExtensionStartupRecoveryTest.kt>) | 新增 | 17个源码测试入口：首次订阅、各rename阶段、相同manifest/不同代次、恢复自身再次中断、坏journal/不匹配备份、旧布局歧义、新安装和提交后清理失败等。是磁盘布局/Robolectric夹具，不是实际杀进程结果。 |
| [VoicePlayer](<../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt>) | 修改 | 仅在准备把新media items安装进底层player之前，若为online且playWhenReady=false，先调用底层player.stop()，消除从前一本书继承的已prepare状态。 |
| [PlaybackPausedOnlineRegressionTest](<../../../core/playback/src/test/kotlin/voice/core/playback/player/PlaybackPausedOnlineRegressionTest.kt>) | 新增 | 3个源码测试入口：真实ExoPlayer直接替换会继承prepare的控制、37章暂停选章保护、随后显式play仍能准备播放的控制。使用fake媒体period，无真实HTTP/音频输出。 |

逐段核对新增量后的保留点：

- Manager抽出的mergePackage保留先过滤旧sourceOrder、再追加新源的顺序算法，sourceEnabled仍只保留新manifest现有源；替换仍在旧包索引，新包仍追加末尾。原下载/SAF解析、包校验与源ID冲突拒绝逻辑未被改写。原expanded字段的更新政策没有被这次抽函数新增改变，不能把其原有政策当成本次回退。
- 安装日志在两次rename前创建，临时日志内容先fd.sync再rename；recover对当前注册态作判定，失败会保留journal供重试。原NonCancellable提交区域仍在。新恢复仅处理应用自己的extensions目录，既有路径及API归属保持core:extension，不改feature或构建/DI依赖方向。
- packages第一次DataStore数据发布前会运行migration；Manager持有mutex的变更路径调用installedLocked，避免重新获取同一非重入锁。uninstall/enable/排序/展开等方法增加的是变更前恢复，原变更body保留。
- 新恢复验证主要是manifest相等及引用脚本存在、非空和路径边界；它不是脚本内容签名验证，也不是断电事务保证。无journal且旧/新manifest相同、两个副本均匹配时明确报错保留文件，未猜测哪个是最后提交版。
- PB-07追加块共4行，位于增量差异内，使用的是底层player.stop()；没有调用VoicePlayer.stop()来清掉setBookJob、bookIdInPlayer或pendingPrepare。已有速率、skipSilence、gain、HLS和显式play后的prepare接线保留；local/WebDAV或已请求播放的online不进入该新增分支。这里只审代码范围，不以该推导声称设备场景通过。
- 两份新测试是新文件，原设备和宿主oracle未通过本次增量被覆盖或删除；17和3是源码方法数，不是已执行/通过数。本审计没有运行它们。

新固定点SHA-256：

| 输入 | SHA-256 |
|---|---|
| [ExtensionInstallRecovery](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionInstallRecovery.kt>) | `e2b845b29cb063befb3417cdcc4dc77805a5fb1d237b2b89233280e6e976437c` |
| [ExtensionManager](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt>) | `d9e7d7a77cd8fa4cfe3e27f1822cf5b1e8b9c4da523276a57cd6bd31d7b95b74` |
| [ExtensionStore](<../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionStore.kt>) | `c90a27b8ab8c1f5b8de9425248875ba508703ecb0f98dc488d0b4ce4c54e579f` |
| [ExtensionStartupRecoveryTest](<../../../core/extension/src/test/kotlin/voice/core/extension/ExtensionStartupRecoveryTest.kt>) | `81b071f9757902ebf1a503e2b395c1a3a926662648771839a8467ad764e17659` |
| [VoicePlayer](<../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt>) | `5414af0a564e6bcec837f64ad1037ce48971548fb081fbeb0cde557015308f4a` |
| [PlaybackPausedOnlineRegressionTest](<../../../core/playback/src/test/kotlin/voice/core/playback/player/PlaybackPausedOnlineRegressionTest.kt>) | `8415ac7f1b96f3c440ff396f4791fc3bd9c9c3924031c014633f5d9fdca4228a` |

用户初始dirty边界没有扩大：初始943项中82项modified、120项untracked，202项里仍 **165项字节保留、37项本轮有修改**。新增量修改的3个既有生产文件在初始状态清单均未列为dirty；这只是初始Git状态元信息，不取代初始ZIP内容。原有37项修改的边界与前次相同，本记录不会把它们说成原始字节未变；逐行作者也不能由ZIP恢复。

本次重新检查41个策略文件，**全部与初始ZIP字节一致**；app的身份/版本/flavor、签名/buildTypes、打包、Play/release任务4段也一致。版本目录、根settings的插件版本、构建约定、wrapper JAR/properties、19份Room schema、正式manifest及已纳入CI签名/Play访问/发布标签脚本均未变。原来3份测试构建增量仍是全量构建差异，没有新增生产依赖或版本变更。

依赖声明重新解析后未解析accessor为0；相对初始唯一新项目边仍是androidTest的 `:app → :core:extension-engine`。新增feature→feature、core→feature与core main的feature import均为0；初始已有的playbackScreen→sleepTimer、support free/play→support api三条声明仍属初始内容，不被当作本次新增。

未纳入范围的限制不变：初始943项没有CI目录、Fastlane、签名凭据、Google Services凭据及wrapper启动脚本的初始文件内容。当前39个可列出的CI/发布/wrapper文件只保存当前哈希/大小及初始/当前状态元数据；没有状态变化不等于证明初始字节相同，也不能用本次策略41的结果外推这些未纳入路径。被ignore的凭据未读取或披露。

本次主JSON SHA-256为 `6ccb10bee56aaedad51107cb63cb6a0fa860729660d0b56a9d2dceba776388da`；完整生产diff为 `5cf425261142a2d08dcfbc7e16e500827fc4380c49aa296fa677d171a75295bf`；snapshot03增量diff为 `75c68d97ed7df8d5230d40c8ec6b9cd1cb6cb0bd7f546d7fd97b485937fb306d`。重建增量使用新增 [只读工具](<../tools/baseline_diff_delta_round6.py>)，保留所有旧snapshot和旧报告，没有改矩阵或README。

构建26的源码与APK绑定已由[逐项绑定记录](<baseline-diff-audit-round6-final-increment-01-artifact-binding.json>)核验：源码ZIP的1088项路径、哈希和字节数全部匹配本审计，构建输入清单一致，构建后1088项校验无漂移。源码ZIP SHA-256为 `774e1770f1a391fbfb3500c342ffd759e90f4932508783fea042b792d347063e`，app为 `6f2d78f65e36fa1f9fcc2d6adc72e74af73eb7a3753b3b4e64928406d7c5bf5d`，test为 `01ea6933136488da0a3d91af718633a9740618fab479e0b3081098e8cf568e3e`，实际APK哈希与工件清单一致。绑定只证明这些归档工件和构建输入的对应关系；设备安装与执行结果仍须引用独立运行记录。宿主/设备测试结果、EXT-02真实checkpoint→force-stop→新PID恢复、PB-07真实HTTP选章及完整94项矩阵均须分别引用相应工件与原始运行记录。此审计未执行Gradle/ADB；冻结后如再有源码变化，须记录新差异，不能将新源码直接归属于该APK。
