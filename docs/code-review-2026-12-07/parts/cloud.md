# 云盘模块代码审查（2026-12-07）

审查对象为当前工作区的 `core/cloudDrive`、`core/quark`、`core/baidu`、`core/tianyi`、`features/cloudDrive`。先完整读取了 [AGENTS.md](../../../AGENTS.md) 与 [architecture.md](../../architecture.md)，再通过 glob 发现文件并以 read 完整分段读取五个模块的全部 35 个非 build 文件（5,065 行，含生产源码、测试和构建配置）。这些模块没有独立的非 build manifest；未把生成 manifest 当成源码。覆盖逐文件记录见 [cloud.json](../coverage/cloud.json)。没有读取旧审查作为结论依据。

以下 5 项均为**静态证据**，没有执行 Gradle、修改生产/测试或调用真实云盘服务。复现段落是依据当前调用链编制的确定性复现步骤，**未在本次执行**。未发现有充分证据的 P0/P1。

## CLOUD-01 · P2 · 百度的缓存路径被复用后，稳定目录 ID 会指向另一个目录

**最小问题位置：** [BaiduDriveProvider.kt:118–121](../../../core/baidu/src/main/kotlin/voice/core/baidu/BaiduDriveProvider.kt#L118-L121)。同一缺陷还影响 [BaiduDriveProvider.kt:176–184](../../../core/baidu/src/main/kotlin/voice/core/baidu/BaiduDriveProvider.kt#L176-L184) 的文件路径回退。

**触发条件与影响：** 应用已缓存目录 `fs_id=A → /书库/甲`，随后用户在百度端把 A 移走/改名，并在旧路径新建另一个目录 B。下一次浏览 A 会成功列出 B；文件 API 的错误回退也可能按旧路径下载替代文件。书架快捷方式及播放书仍使用 A 的 `cloud://` 身份，导致目录名、章节内容和保存的播放进度对应关系错误。

**真实调用链及已有保护：** 书架进入 `CloudDriveBrowse`，经 [CloudDriveBrowseViewModel.kt:104–111](../../../features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveBrowseViewModel.kt#L104-L111) 调用 `CloudDriveLibrary.browse`，再到 `listFolder`。目前只有旧路径返回 `errno=-9` 时才丢缓存并按 ID 查询元数据，见 [BaiduDriveProvider.kt:122–135](../../../core/baidu/src/main/kotlin/voice/core/baidu/BaiduDriveProvider.kt#L122-L135)。旧路径被 B 占用时返回成功，因而完全跳过这项保护。库层仅对返回项按 ID 去重，不验证请求目录的 ID 与路径；随后 [CloudDrivePlayback.kt:40–44](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDrivePlayback.kt#L40-L44) 仍以 A 建书，把 B 的文件写入该书的章节列表。

**建议复现：** 登录百度，在应用中打开 `/书库/甲` 使 A 的路径进入缓存；保持进程存活，在网页端把它改为 `/书库/乙`，并新建 `/书库/甲`，放入不同音频；再次从 A 的映射进入。确定性的协议复现可先让 `api/list` 缓存 A 的旧路径，再令旧路径的下一次 `api/list` 返回 B 的条目和 `errno=0`；当前代码不会请求 A 的 `api/filemetas`。现有 [BaiduDriveProviderTest.kt:123–140](../../../core/baidu/src/test/kotlin/voice/core/baidu/BaiduDriveProviderTest.kt#L123-L140) 仅验证旧路径不存在的 `-9` 分支，不能排除此场景。

**根因与建议：** 把易变的路径缓存当成稳定 `fs_id` 的权威映射。使用路径发起列表/下载前应以 ID 重新确认当前路径，或通过可验证的服务端 ID 证明缓存仍指向同一对象；查询元数据失败时，不应仅凭旧路径回退到可能已被替换的文件。

## CLOUD-02 · P2 · 天翼把损坏或截断的目录响应当成成功的空/部分列表

**最小问题位置：** [TianyiDriveProvider.kt:185–188](../../../core/tianyi/src/main/kotlin/voice/core/tianyi/TianyiDriveProvider.kt#L185-L188)，以及分页终止点 [TianyiDriveProvider.kt:206–207](../../../core/tianyi/src/main/kotlin/voice/core/tianyi/TianyiDriveProvider.kt#L206-L207)。

**触发条件与影响：** `fileListAO` 存在，但 `folderList`/`fileList` 类型错误、缺失，或 `count` 表明还有条目而首批不足 100 个。当前实现将非数组值归为空集合，再仅凭本页长度结束分页。用户会看到成功的空目录或少章节目录；已经建立的子目录索引可能被清除。

**证据与真实调用链：** 响应 `{"res_code":0,"fileListAO":{"count":2,"folderList":{},"fileList":[]}}` 可经过 `executeJson`/`validateJson`，在上述两行变成空列表；`{"res_code":0,"fileListAO":{"count":101,"folderList":[],"fileList":[{"id":"1","name":"01.mp3","size":1}]}}` 则直接返回一个文件。上层 [CloudDriveLibrary.kt:140–148](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt#L140-L148) 认为列表成功并覆盖目录孩子关系，空孩子在 [CloudDriveLibrary.kt:245–246](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt#L245-L246) 中删除旧索引。浏览页随后结束 loading，不设置错误，并允许导入该目录。个人及家庭目录共用此分页实现。

**建议复现：** 先成功浏览一个有子目录的映射，令上述任一不完整 JSON 成为下一次天翼列表响应，再浏览或强制刷新。检查浏览页是否错误地显示空/部分内容，以及旧子目录是否从 `indexedFolders()` 消失。现有 [TianyiDriveProviderTest.kt:224–245](../../../core/tianyi/src/test/kotlin/voice/core/tianyi/TianyiDriveProviderTest.kt#L224-L245) 验证缺少整个 `fileListAO`、负 size 和重复 ID，但未验证数组字段类型与 count/分页结果的一致性；其中 count 与条目数量不一致的夹具也被当成成功。

**根因与建议：** 在分页协议边界用 `as? JsonArray.orEmpty()` 掩盖解析失败，也没有利用响应总数验证完整性。对允许省略/null 的字段应按真实协议显式处理；已出现但类型错误的字段必须失败。检查总数、已收集数量和分页结束条件，拒绝可证明不完整的响应，以便上层保留旧索引并显示可重试错误。

## CLOUD-03 · P2 · 天翼家庭空间接口失败会删除已缓存的家庭目录搜索树

**最小问题位置：** [TianyiDriveProvider.kt:135–139](../../../core/tianyi/src/main/kotlin/voice/core/tianyi/TianyiDriveProvider.kt#L135-L139)。

**触发条件与影响：** 用户映射天翼的虚拟总根目录 `root`，并已索引家庭共享目录；随后家庭空间枚举出现网络错误、HTTP 5xx、429 或无效响应。`listRootSpaces` 吞掉 `CloudDriveRequestException`，成功返回仅含“个人文件”的列表。家庭空间及整个已缓存的后代树从本地搜索消失，浏览页也没有失败/部分结果提示；恢复要等后续成功刷新。

**真实调用链及已有保护：** 本地搜索激活后，[BookOverviewViewModel.kt:316–320](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewViewModel.kt#L316-L320) 调用 `refreshMappedFolders`。库层 [CloudDriveLibrary.kt:70–76](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt#L70-L76) 已有“失败保留缓存”的保护，但供应商先把错误转换为成功，保护不会执行。`browse` 随即替换 root 的孩子关系；[CloudDriveLibrary.kt:280–299](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt#L280-L299) 只沿当前孩子关系遍历，旧家庭子树立即不可达。鉴权异常会被重新抛出，这项保护不覆盖上述网络/服务端故障。

**建议复现：** 先令家庭枚举成功返回 `family:7788`，映射 root 并浏览家庭下的一个书目录；再让家庭枚举返回 503 或 429，然后调用 `refreshMappedFolders(force=true)`。观察此前的家庭书目录从 `indexedFolders()` 消失，且刷新未报告错误。现有 [TianyiDriveProviderTest.kt:103–192](../../../core/tianyi/src/test/kotlin/voice/core/tianyi/TianyiDriveProviderTest.kt#L103-L192) 覆盖家庭正常枚举和 token 失效重试，没有覆盖此失败转换。

**根因与建议：** 不完整根目录与完整成功目录使用同一个 `CloudDriveListing` 结果。将家庭枚举错误向上传递，或明确标记部分列表并禁止用它替换已缓存的完整 root 索引；若仍展示个人空间，应同时展示家庭空间错误和重试入口。

## CLOUD-04 · P2 · 退出登录会被返回操作取消，在途解析时凭据仍保持有效

**最小问题位置：** [CloudDriveSettingsViewModel.kt:93–96](../../../features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveSettingsViewModel.kt#L93-L96)。

**触发条件与影响：** 供应商正在解析播放链接，此时用户在设置点击“退出登录”，随后按返回或离开页面。退出任务会先等待供应商锁，而 `stop()` 会取消该任务；因此凭据未清空，账户仍处于登录状态，解析缓存也未被清除。

**真实调用链及已有保护：** 按钮在 [CloudDriveSettingsScreen.kt:81–84](../../../features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveSettingsScreen.kt#L81-L84) 先清理 WebView Cookie，再调用 `viewModel.logout`；[CloudDriveSettingsViewModel.kt:72–80](../../../features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveSettingsViewModel.kt#L72-L80) 把持久注销绑定到页面的可取消 job。`back()` 调用 `stop()`，页面 `onDispose` 也调用 `stop()`。库层 [CloudDriveLibrary.kt:120–124](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt#L120-L124) 在获得锁之后才清除密文，而 [CloudDriveLibrary.kt:160–170](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt#L160-L170) 将网络解析放在同一供应商锁内；各供应商调用超时可达 45 秒，百度/天翼解析还可能包含多个调用。已有 CAS 更新和缓存失效能防止已完成的注销被旧凭据恢复，但不能让这个被取消的注销发生。

**建议复现：** 用一个尚未完成的 `resolve` 持有账户锁，点击退出，然后返回设置上级，最后放行 resolve；再次进入设置，`accounts()` 仍返回原账户。现有 [CloudDriveLibraryTest.kt:96–128](../../../core/cloudDrive/src/test/kotlin/voice/core/cloudDrive/CloudDriveLibraryTest.kt#L96-L128) 已构造同类在途解析锁等待，能据此增加“退出后离开页面”的回归用例；本次未修改/运行该测试。

**根因与建议：** 撤销本地凭据与页面生命周期共用取消范围。用户确认退出后应保证本地撤销持久完成：可将撤销提交交给应用级任务，或以短小、不可取消的提交先使旧会话失效，并让在途工作用会话版本检查拒绝提交。页面退出只取消界面回调，不应取消已经接受的退出操作。

## CLOUD-05 · P3 · 没有子目录的映射始终绕过一分钟索引刷新节流

**最小问题位置：** [CloudDriveLibrary.kt:62–65](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt#L62-L65)。

**触发条件与影响：** 映射目录为空，或其中只有音频/普通文件而没有子目录。每次重新打开书架搜索都会完整重列该目录，即使上次刷新仅过去几秒；大音频目录会重复访问全部分页，增加等待、流量并更容易触发服务端限流。

**真实调用链及已有保护：** 刷新成功后确实写入 `lastMappingRefreshNanos`，但 [CloudDriveLibrary.kt:245–246](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt#L245-L246) 会删掉空子目录集合对应的 `folderChildren[parentKey]`。下一次在检查时间戳之前就因 parentKey 不存在而返回 true，TTL 永远不起作用。书架每次重新激活搜索都会再次调用刷新，入口见 [BookOverviewViewModel.kt:314–320](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewViewModel.kt#L314-L320)。这不是每次输入字符触发；实际触发是反复关闭/打开搜索。

**建议复现：** 登录并映射一个只有音频文件的目录，连续两次调用 `refreshMappedFolders()`；应只访问供应商一次，当前代码访问两次。也可连续开关搜索，在一分钟内观察重复列表请求。现有 [CloudDriveLibraryTest.kt:231–237](../../../core/cloudDrive/src/test/kotlin/voice/core/cloudDrive/CloudDriveLibraryTest.kt#L231-L237) 的 TTL 用例保留了子目录，因而未覆盖这个分支。

**根因与建议：** 用“不存在孩子索引”同时表达“尚未刷新”和“已成功刷新且没有子目录”。保存成功的空列表，或优先依据成功刷新时间戳决定 TTL；保留失败后可重试的语义。

## 核查后排除的候选问题

- 凭据采用 Android Keystore AES-256-GCM、随机 IV；KeyStore 初始化有锁；账户 `toString()` 隐去密文；凭据状态写入 noBackup 目录。未据此报告明文落盘或备份泄漏。
- `cloud://` 通过编码路径与重新构造比较保证规范身份，拒绝 query/fragment/异常 authority；凭据和签名 URL 不进入 ID。百度路径问题属于供应商把错误对象交给稳定 ID，不能归咎 URI 编码。
- WebAuth 对 HTTPS、域边界、userinfo、端口做校验，SSL 错误取消；WebView 禁止文件/内容访问、混合内容；控制台日志仅固定分类。没有把依赖官方登录页面的子资源策略直接报告为漏洞，也没有把未经真实 Cookie 清单确认的清理范围问题作为结论。
- API 请求不自动跟随重定向；百度和天翼下载探测逐跳校验可信 HTTPS 目标；播放数据源也禁止重定向。429 不触发重新签名和无界重试。夸克验证总数、重复与变动分页；百度拒绝重复 ID。
- 播放只取当前目录受支持的音频并自然排序；新请求经 PlayerController 清空并替换播放列表。未知时长的开放结尾、播放器时长回填及扫描不删除云播放书的保护均已追踪，故不报告“duration=0 无法播放”或“扫描会误删云书”。
- 浏览/登录模型使用 generation、取消和 `ensureActive()` 阻止离开页面后导航；准备章节时保留已有播放进度，已有测试覆盖。CLOUD-04 是注销持久化被取消的独立问题。

## 验证与覆盖边界

只完成静态源码/测试审查，未将仓库现有 build 产物或测试报告作为本次运行证据。按主代理分工，本代理未自行执行 Gradle；统一运行结果见 [validation.md](../validation.md)。以下具体缺陷尚无本代理的运行复现结论。后续修复应优先运行对应供应商、库层和设置模型的窄单测，再验证真实登录、目录改名/路径复用、服务端失败与退出并返回的设备行为。

跨模块仅为调用链核查：完整读取了数据仓库的相关实现、媒体条目/剪辑/时长回填、播放 DI 与错误策略、构建约定；播放器控制器、书架 ViewModel 与 app 构建只读了相关区间，在覆盖 JSON 中如实标为 partial。没有对这些外部模块宣称完整覆盖。
