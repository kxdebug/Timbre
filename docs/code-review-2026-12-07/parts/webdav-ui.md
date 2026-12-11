# WebDAV 界面代码审查（2026-12-07）

本部分审查当前工作区 `features/webdav` 的全部非 build 文件：19 个生产源码、7 个测试、1 个构建文件，共 27 个文件、7,749 行。通过 glob 建立清单，再逐文件以 read 完整分段读取；没有独立的非 build manifest。已先读取 [AGENTS.md](../../../AGENTS.md) 和 [architecture.md](../../architecture.md)，并追踪相关核心实现以排除已有保护。逐文件范围见 [webdav-ui.json](../coverage/webdav-ui.json)。没有复制旧审查。

以下 8 项均为**静态证据**，复现步骤未由本代理执行。按主代理分工，本代理未自行执行 Gradle；统一运行结果见 [validation.md](../validation.md)。本代理没有修改业务源码或测试，也没有开启其他代理。没有发现有充分证据的 P0/P1。

## WEBDAV-UI-01 · P2 · WebDAV 密码以普通文本显示，且使用普通文本输入语义

**最小位置：** [WebDavServersScreen.kt:211–223](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersScreen.kt#L211-L223)。

**触发条件与影响：** 新建或编辑服务器时输入密码。该字段直接显示完整密码，没有掩码，也没有密码键盘类型或敏感输入配置；旁观者可以直接读到密码，普通输入法也会把它当作常规文本输入处理。

**证据与排除：** 该字段是常规 `OutlinedTextField(value = dialog.password)`，只配置了 label 和 singleLine，没有 `PasswordVisualTransformation`、安全文本字段或密码 KeyboardOptions。编辑已有服务器的初值为空，能避免自动回显旧密码，但不能保护新输入的密码。核心 [WebDavLibrary.kt:69–80](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L69-L80) 最终加密保存，不会改变 UI 输入阶段的显示行为。

**复现：** 打开“新增服务器”，在密码栏输入一段示例字符串；当前字段会原样显示。此次为源码确认，未生成运行截图。

**建议：** 使用项目已有的安全密码输入模式，默认掩码并设置密码输入语义；如提供显示切换，应由用户主动打开。不要把解密后的已有密码填回普通文本字段。

## WEBDAV-UI-02 · P2 · 保存没有在途保护，重复点击会创建多个服务器或并发迁移同一服务器

**最小位置：** [WebDavServersViewModel.kt:160–164](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt#L160-L164)。可触达入口为 [WebDavServersScreen.kt:273–275](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersScreen.kt#L273-L275)。

**触发条件与影响：** DataStore 写入、密钥操作或地址迁移尚未结束时，用户再次点击保存。保存按钮始终可用，模型也没有同步设置 saving/busy。新建场景会保存多个相同配置的独立服务器；修改地址场景会并发执行迁移、缓存清理和配置发布，结果不再是一次明确提交。

**真实调用链及已有保护：** 每次 `save()` 都捕获同一个仍打开的 dialog 并新建协程。核心 [WebDavLibrary.kt:66–68](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L66-L68) 在 `existingId == null` 时为每次调用生成新 UUID，随后 [WebDavLibrary.kt:97–99](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L97-L99) 只按 UUID 去重，因此 DataStore 串行写入并不能合并重复新建。UI 的 `testing` 只禁用测试按钮，不约束保存。

**复现：** 将首次 `saveServer` 的持久化暂挂，连续调用两次模型的 `save()`；放行后，新建场景会留下两个不同 ID 的服务器。设备上可在慢存储环境连续点击保存观察重复条目。

**建议：** 在启动协程前同步标记 saving，并在模型入口拒绝重复保存；保存期间禁用保存和可冲突操作。对已接受的新建操作固定其 ID，确保重试具有幂等性。编辑地址的整个保存流程也应串行化。

## WEBDAV-UI-03 · P2 · 旧连接测试结果会写入另一个配置或新打开的对话框

**最小位置：** [WebDavServersViewModel.kt:154–156](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt#L154-L156)。保存完成后的同类问题位于 [WebDavServersViewModel.kt:183–186](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt#L183-L186)。

**触发条件与影响：** 对配置 A 发起测试后修改地址/用户名/密码，或者关闭 A 并打开 B；A 的请求稍后完成，会在 B 上显示 A 的成功/失败结果。若 A 的保存尚未完成，用户关闭 A 并打开 B，A 保存成功还会直接把 B 关闭，丢失 B 未保存的输入。

**证据与调用链：** `testConnection()` 在 [WebDavServersViewModel.kt:137–144](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt#L137-L144) 捕获旧 current，但完成时通过 `updateDialog` 修改当前任意 dialog；`dismissDialog` 只置 null，不取消请求或更新代次。测试过程中字段、取消、保存仍可操作；重新打开会建立新 dialog。`save()` 完成时同样无条件将全局 dialog 置 null。这里没有云盘界面已有的 generation/请求身份保护。

**复现：** 暂挂 A 的 `testConnection`，关闭对话框并新建 B，再让 A 返回 Success；B 会显示“连接正常”。另一个复现是在 A 的 `saveServer` 暂挂期间关闭 A、打开并填写 B，然后完成 A，B 会被关闭。

**建议：** 为编辑会话和每次测试/保存分配身份；回调只允许更新发起请求的会话，并校验参与测试的字段仍未变化。编辑字段后清除旧结果；关闭时取消只读测试。已经接受的保存可以持久完成，但它的回调不能关闭后续对话框。

## WEBDAV-UI-04 · P2 · 编辑服务器时“留空保留密码”与测试连接的行为不一致

**最小位置：** [WebDavServersViewModel.kt:144](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt#L144)。

**触发条件与影响：** 编辑一个可正常使用的已保存服务器，不输入新密码，点击测试连接。界面提示留空保留密码，保存也确实保留；测试却向服务器发送空密码，导致错误的鉴权失败，用户无法用已保存凭据检查当前配置。

**真实调用链及排除：** `editServer` 在 [WebDavServersViewModel.kt:101–108](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavServersViewModel.kt#L101-L108) 有意将密码设为空。保存通过 `takeIf(isNotBlank)` 传 null，核心会保留旧密文；测试直接传 `current.password`。核心 [WebDavLibrary.kt:119–134](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L119-L134) 构建临时 probe 并直接使用传入密码，没有根据 existingId 查旧凭据的分支。

**复现：** 保存一个需要密码且能正常浏览的服务器，重新进入编辑，保持密码栏为空并点击测试；与直接浏览相比，测试会因空密码失败。

**建议：** 在核心提供能够绑定 existingId 的测试入口，在未输入替换密码时复用已保存凭据；不要为测试把已有明文密码带回普通 UI 状态。若账号/地址修改后不允许复用，则清楚提示必须重新输入，避免将空密码测试结果描述为现有连接结果。

## WEBDAV-UI-05 · P2 · 普通浏览和备份目录选择的旧列表可以覆盖后发导航

**最小位置：** [WebDavBrowseViewModel.kt:111–120](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBrowseViewModel.kt#L111-L120)；备份目录选择的同类位置为 [WebDavBackupFolderViewModel.kt:137–141](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupFolderViewModel.kt#L137-L141)。

**触发条件与影响：** 进入较慢子目录时点击上一级，产生并行列表请求。后发的上级请求先完成，旧子目录请求后完成，会把路径和条目重新切回已经离开的子目录；旧失败也可覆盖新成功状态。用户随后导入或选择备份目录时，实际目标可能不是最后一次导航选择。

**证据与已有保护：** 两个 `load` 都直接 `scope.launch`，没有取消前一次列表，也不保存请求代次或当前目标。`ensureActive()` 仅检查该协程仍活跃，但从未取消旧列表协程，不能判别响应是否过时。普通浏览的 importing 检查和 `importGeneration` 保护的是导入操作，未覆盖列表之间的竞态；备份目录选择也没有代次保护。两个页面的上一级按钮在 loading 时仍可点击。

**复现：** 先位于 `/dav/base/sub`，进入 `slow-child` 并暂挂其列表；点击上一级，让 `/dav/base` 先成功返回；最后放行 `slow-child`。路径会从 base 被旧响应改回 slow-child。对备份目录选择重复同一顺序可得到相同行为。现有 [WebDavBrowseViewModelTest.kt:93–129](../../../features/webdav/src/test/kotlin/voice/features/webdav/WebDavBrowseViewModelTest.kt#L93-L129) 验证“导入中冻结导航”，并未验证两个普通列表完成顺序。

**建议：** 对目录加载保存单一 job 并取消旧请求，另外用 generation/目标路径校验保护成功、失败及 finally 状态更新；离开页面取消只读列表。不要用 importing 的校验代替列表请求身份校验。

## WEBDAV-UI-06 · P2 · 普通浏览的上级导航可以越过配置根目录，导入后缺少可用凭据

**最小位置：** [WebDavBrowseViewModel.kt:143–146](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBrowseViewModel.kt#L143-L146)。

**触发条件与影响：** 服务器配置的 baseUrl 带目录，例如 `https://nas.example/dav/books`；用户在该根目录点击上一级。代码只检查 parent 是否以 http(s) 开头，会进入 `/dav`，继续展示和允许导入配置根之外的目录。注册可以成功，但这些目录/音频的 URI 不属于配置服务器，后续扫描/播放无法取得该服务器凭据。

**真实调用链及排除：** [WebDavLibrary.kt:140–145](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L140-L145) 的浏览按 serverId 取凭据，普通 PROPFIND 也没有按配置 baseUrl 拦截该上级路径，因此外层不会自动限制。`addBook` 仅保存 url，不验证归属。实际文档与播放路径则按 URI 解析： [WebDavCredentialResolver.kt:146–154](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavCredentialResolver.kt#L146-L154) 要求路径属于 base；[WebDavDocumentFile.kt:48–50](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDocumentFile.kt#L48-L50) 无凭据返回空，播放数据源在 [WebDavDataSource.kt:82–87](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt#L82-L87) 回落到不带该凭据的 HTTP 源。备份目录选择已保存 rootUrl 并限制上级，普通浏览没有使用同样保护。

**复现：** 以带广泛读取权限的账号配置 base `/dav/books`；进入浏览后点上级，在 `/dav/other` 导入需要鉴权的音频/目录。浏览能成功而扫描或播放不能以该配置鉴权。

**建议：** 在模型中保存规范服务器根 URL，根处禁用上级，所有导航和注册都校验 scheme/host/port 与路径边界。库层对按 serverId 发起的浏览也应验证所选目录属于该服务器，以保持浏览和播放的凭据归属一致。

## WEBDAV-UI-07 · P3 · 备份目录仍在加载时，提交按钮会保存上一层目录

**最小位置：** [WebDavBackupFolderScreen.kt:104–112](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupFolderScreen.kt#L104-L112)；模型入口为 [WebDavBackupFolderViewModel.kt:166–172](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupFolderViewModel.kt#L166-L172)。

**触发条件与影响：** 用户打开子目录并在其列表返回前点击“使用当前文件夹”。按钮只依据 browsing/error 显示，没有 loading 禁用；`load` 成功前 `path` 仍是上一层，所以保存的是上一层。初始加载尚未确认目录可访问时也可提前提交。保存期间也没有防重复提交，连续点击可能多次 `goBack()`。

**证据与排除：** `load(url)` 先只设置 loading，再在返回后才更新 path；`useCurrentFolder()` 只检查 serverId/path 非空，直接把旧快照写入 `setLocation`，后者直接持久化字符串。核心后续的目标绑定只能保证备份使用已经保存的目录，不能恢复用户当时想选的子目录。

**复现：** 位于 A，打开慢目录 B，在 B 列表返回前点击底部按钮；回到备份页，目标仍是 A。暂挂 setLocation 并重复点击还可观察到重复返回。

**建议：** loading、error 或保存期间禁用选择按钮，并在模型入口重复校验；只提交最近一次成功完成的目标。保存应有同步 busy 防重入，完成后最多返回一次。

## WEBDAV-UI-08 · P3 · 清除缓存后用量不会刷新，界面继续显示已删除的占用

**最小位置：** [WebDavCacheViewModel.kt:66–69](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavCacheViewModel.kt#L66-L69)。

**触发条件与影响：** 缓存页面已经显示非零用量，用户确认清除缓存。底层清理完成后界面仍保留旧用量，容易使用户误判清理失败并反复操作。

**证据与已有保护：** 用量只在 [WebDavCacheViewModel.kt:38–41](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavCacheViewModel.kt#L38-L41) 的 `LaunchedEffect(settings.maxBytes)` 中读取。清理不修改 maxBytes，也不更新 cachedBytes 或任何刷新状态，因此没有触发重新读取。核心 [WebDavPlaybackCache.kt:102–106](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt#L102-L106) 逐项删除资源，未向该模型发布用量 Flow；这里并非认定磁盘删除失败。

**复现：** 先产生缓存，使页面显示非零用量，再确认清理；保持当前页面，用量不会变为清理后的值。改变容量设置或重新创建页面后才重新读取。

**建议：** 清理完成后重新读取并发布缓存用量，或观察底层缓存空间的 Flow；同时区分清理失败与完成，避免完成操作后仍展示旧数值。

## 已核查并排除的候选问题

- 手动备份会等待远端列表；标签/范围改变会清除旧覆盖确认；确认时绑定 location，核心再次检查 location、server、password 与期望文件名，并在 MOVE 前复查。未确认覆盖时使用 Missing 条件，不能覆盖列表之后新出现的文件。
- 自动接管保留精确选中的 fileName/location；核心要求可安全重建的文件名，上传前和提交前校验目标/设置，上传成功后才启用并保存新文件名。旧文件名仍可读取和清理；没有据旧标签规范推断任意文件覆盖漏洞。
- 清理请求保存的是已显示的明确文件名集合，确认后才传核心；核心互斥、重新列举备份并逐个核实配置，不跟随重定向，列表时明确标为目录的条目会被拒绝。未绑定对象版本及未知类型的核心静态反例见 [backup.md 的 BAK-01](backup.md#bak-01--p1--清理没有绑定已确认的普通文件可能递归删除同名目录)。UI 的 pending、busy、generation 已保护取消、重复确认和重新进入时的旧列表响应，但不能消除 BAK-01。
- 恢复先读取快照并显示书/设置，再明确确认；范围按快照实际书目计数，未知 ID 无法启用空恢复；文件读取和最终恢复均校验来源 location。文件夹冲突先询问，未选合并时允许独立恢复，符合现有 UI 文案和测试。
- 导入书架文件夹只选直接目录及支持音频；源注册在 NonCancellable 本地提交中先于书架成员关系发布，网络阶段仍可取消。取消/离开会增加 importGeneration 并阻止旧扫描/导航，现有测试覆盖真实生命周期和不配合取消的提交。WEBDAV-UI-05 针对普通列表之间的竞态，未重复报告已有导入取消保护。
- 自动选书有本地列表异步加载、失败/重试和草稿保护，设置写入受 mutex 串行化；已有 1,528 行模型测试及专门的选书测试覆盖。统一测试运行成功不等于以上尚无对应回归用例的场景已经覆盖。

## 覆盖与验证边界

本模块 27 个文件均为 full。核心层为确认调用合同而补读：服务器库、凭据解析、加密、普通/备份客户端、自动备份、文档/播放与缓存、备份合同等完整读取；备份服务和书架文件夹存储仅读相关区间，覆盖 JSON 如实标为 partial。没有把核心模块宣称为完整审查范围，也没有把本代理的静态复现步骤描述成设备结果。统一 Gradle 验证记录见 [validation.md](../validation.md)。
