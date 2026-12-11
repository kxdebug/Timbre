# 扩展子系统源码审查（当前磁盘，2026-12-07）

## 审查范围与方法

按要求先完整阅读 [AGENTS.md](../../../AGENTS.md) 和 [架构文档](../../architecture.md)。随后完整、连续分段阅读 `core/extension-engine`、`core/extension`、`features/extensions` 的生产源码、测试、测试脚本资源以及三个模块的构建文件，共 29 个文件。通过 glob 分别枚举模块的 `src`，仅使用源码清单；未读取或执行 `build` 产物。三个模块的源码清单中没有自带 AndroidManifest.xml、独立 consumer/proguard 配置或局部 AGENTS.md。Android library 的空 manifest 来自通用构建流程。

本代理只审当前磁盘，未读取旧审查报告，未修改生产源码和测试，未自行执行 Gradle，未启动其他代理。Gradle 由主代理统一运行，结果见 [统一验证](../validation.md)。以下缺陷均为本代理取得的静态证据；未声称已在 Android 真机、Robolectric 或 QuickJS 上运行所列复现。补充核对当前磁盘依赖缓存中的 QuickJS 1.0.15 与 OkHttp 5.5.0 字节码，用于确认取消/关闭的已有保护以及 Content-Type 的真实处理方式。缓存没有相应 source jar，字节码只作依赖行为佐证，不算模块源码逐行覆盖。

优先级：P0 为阻断级事故，P1 为高影响需优先修复，P2 为有明确触发条件的功能/安全边界缺陷，P3 为低影响问题。本轮确认 4 项 P2；未确认 P0、P1 或 P3。

## 确认缺陷

### EXT-01 / P2：带数据的 ZIP 目录项绕过单项和总解压预算

- **最小位置**：[JdrArchive.kt:165–168](../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/JdrArchive.kt#L165-L168)。
- **触发**：导入一个合法 manifest、合法源脚本和名字以 `/` 结尾、内容为大量可压缩字节的 ZIP 项，例如 `padding/`。Java 的 `ZipEntry.isDirectory` 按末尾 `/` 判断，并不要求目录项无数据。
- **实际影响**：目录分支调用 `zip.nextEntry` 时，ZipInputStream 会先关闭当前项并读尽其压缩数据；这部分解压完全没有经过 `readBounded`，也没有进入 `uncompressedBytes`。因此即使单个目录内容大于 5 MiB、全部目录内容远大于 32 MiB，归档仍能被接受。约 20 MiB 的可压缩输入能够让导入消耗远超设计上限的解压 CPU/时间，期间持有安装 mutationMutex，后续安装、卸载和开关修改都会排队。这里的确定影响是解压工作量绕限和操作阻塞，不能据此声称目录内容全部留在堆内存或一定 OOM。
- **静态复现步骤**：用 ZipOutputStream 写入 `manifest.json`、`demo.js`，再 `putNextEntry(ZipEntry("padding/"))` 并向其中写入 33 MiB 的重复字节；压缩文件小于 20 MiB。调用 `JdrArchive.parse(bytes)`。按当前控制流，目录被跳过后仍成功解析，不会抛出普通文件超过 5 MiB 或总计超过 32 MiB 的异常。将相同数据项改名为 `padding.bin` 则会进入有界读取并拒绝。
- **根因与现有保护**：大小累计在目录分支之后。20 MiB 输入、64 项、非法路径以及普通文件的 5 MiB/32 MiB 限制都存在，均不能覆盖此分支。普通文件总解压量测试没有目录项用例。
- **修复方向**：在任何可能排空项的 `nextEntry/closeEntry` 前，对目录项也进行有预算的读取，或读取一个字节后拒绝有负载的目录项；总预算应覆盖所有条目。补充带负载目录及多个目录累计超过预算的用例。
- **调用/证据**：[JdrArchive.kt:169–180](../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/JdrArchive.kt#L169-L180)、[ExtensionManager.kt:64–74](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt#L64-L74)、[JdrArchiveTest.kt:138–148](../../../core/extension-engine/src/test/kotlin/voice/core/extension/engine/JdrArchiveTest.kt#L138-L148)。证据级别：静态，未实际生成或导入上述归档。

### EXT-02 / P2：更新文件切换与注册表提交之间没有恢复协议，中断可留下不可用的已安装包

- **最小位置**：[ExtensionManager.kt:118–121](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt#L118-L121)。另一个同根因窗口在 [ExtensionManager.kt:108–114](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt#L108-L114)。
- **触发**：已有 v1 的包更新为 v2，v2 更改主脚本路径或源列表。文件切换成功后、DataStore 更新完成前发生写入错误、调用协程取消或进程终止；也可在 live 目录已改名为 backup、staging 尚未改名为 live 时终止进程。
- **实际影响**：第一种情况下旧 backup 已删除，注册表仍保存 v1 manifest，磁盘却只剩 v2 文件。若 v1 引用 `old.js` 而 v2 只提供 `new.js`，重启后 [ExtensionEngineProvider.kt:90–92](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionEngineProvider.kt#L90-L92) 必然按旧 manifest 读取不存在的文件，搜索、章节和播放均失败。第二种情况下注册表仍存在、live 目录缺失，只有 backup/staging 遗留。当前模块没有启动恢复或重新扫描磁盘 manifest 的路径，用户须重新导入才能恢复。新包在同一窗口中断则会成为未注册的孤儿文件。
- **静态复现步骤**：先安装 v1（`script=old.js`），准备相同包 ID 的 v2（`script=new.js`）。在第 118 行执行后、121 行 updateData 完成前注入 DataStore 写入 IOException 或终止进程。重启后读取 `installed()`，仍得到 v1；磁盘目录仅有 v2。再搜索该源，会因 `old.js` 不存在失败。第二个窗口可在 `dir.renameTo(backup)` 成功后、`staging.renameTo(dir)` 前终止，得到已登记但没有 live 目录的包。
- **根因与现有保护**：staging/backup 和两次 rename 只处理同次运行中的 rename 失败，backup 在注册表提交之前被销毁。mutationMutex 只串行写操作，不提供文件和 DataStore 的事务、断电恢复或异常回滚。缓存有时会暂时继续跑旧引擎，不能修复冷启动后的不一致。
- **修复方向**：保留旧版本直到注册表成功持久化；为这两种中断状态提供启动恢复记录。可将完整包写入不可变版本目录，注册表原子指向某一版本，提交成功后再清理旧版本，并使后续引擎读取同一个版本快照。单纯把两个写步骤换序仍存在另一方向的不一致。需要故障注入覆盖每个提交窗口。
- **调用/证据**：[ExtensionStore.kt:59–76](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionStore.kt#L59-L76)、[ExtensionEngineProvider.kt:41–44](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionEngineProvider.kt#L41-L44)、[ExtensionManagerTest.kt:79–101](../../../core/extension/src/test/kotlin/voice/core/extension/ExtensionManagerTest.kt#L79-L101)。证据级别：静态；当前测试只覆盖成功更新和启用状态保留，没有故障注入。

### EXT-03 / P2：原始 POST 请求体固定 application/octet-stream，覆盖脚本指定的 Content-Type

- **最小位置**：[SandboxHttp.kt:83–85](../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt#L83-L85)。
- **触发**：扩展调用 `http.post(url, {headers:{"Content-Type":"text/plain; charset=utf-8"}, body:"payload"})`，或提交 XML、GraphQL、其他必须声明类型的原始字符串请求体。
- **实际影响**：调用方头先在 68–70 行写入 Request.Builder，但原始 body 的 RequestBody.contentType 固定为 `application/octet-stream`。当前 OkHttp 5.5.0 BridgeInterceptor 在发出请求前使用 body.contentType 再次设置 Content-Type，覆盖脚本原值。对按媒体类型选择解析器的接口，线上请求将被拒绝（如 HTTP 415），或走错误的解码路径，进而使授权、搜索或播放失败。修改脚本 headers 无法绕开该问题。
- **静态复现步骤**：用 MockWebServer 接收上述 `http.post`，检查 takeRequest 的 Content-Type。按当前依赖和桥接逻辑，应看到 `application/octet-stream`，而不是 `text/plain; charset=utf-8`。仓库已有实际调用例：[tingyoufm.js:171–183](../../../core/extension-engine/src/test/resources/voicesamples/tingyoufm.js#L171-L183) 的 guest 请求，以及 [tingyoufm.js:208–228](../../../core/extension-engine/src/test/resources/voicesamples/tingyoufm.js#L208-L228) 的加密 POST 都明确声明 text/plain；现有烟雾测试未核对这个头。此处没有访问真实源站，不能断言样例站点目前必然拒绝该媒体类型。
- **根因与现有保护**：桥接接受 headers 却未把调用方 Content-Type 用作原始 RequestBody 的类型。OkHttp 的行为已通过当前磁盘依赖的 javap 输出核对：BridgeInterceptor.intercept 中在读取 body.contentType 后调用 builder.header("Content-Type", contentType.toString())。JSON/form 分支各有合适默认类型，但同样应明确覆盖规则。
- **修复方向**：解析调用方 Content-Type 并用于构建原始 RequestBody；未声明时再使用默认值。也可对原始 body 使用空 contentType，使显式头保留。新增实际接收端断言，覆盖默认值、显式 text/plain 和自定义媒体类型。
- **调用/证据**：[prelude.js:189–194](../../../core/extension-engine/src/main/resources/voice/core/extension/engine/prelude.js#L189-L194)、[SandboxHttp.kt:68–90](../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt#L68-L90)、[SampleSourcesTest.kt:104–109](../../../core/extension-engine/src/test/kotlin/voice/core/extension/engine/SampleSourcesTest.kt#L104-L109)。证据级别：当前源码静态分析 + 当前磁盘依赖字节码佐证；未运行网络复现。

### EXT-04 / P2：把多个 Set-Cookie 用逗号合并，破坏扩展读取认证 Cookie 的边界

- **最小位置**：[SandboxHttp.kt:125–129](../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt#L125-L129)。
- **触发**：授权接口返回两行 Set-Cookie，例如 `prefs=1; Path=/` 与 `session=abc; HttpOnly; Path=/`。这类响应是合法且常见的多 Cookie 响应。
- **实际影响**：桥接只返回一个 headers 字符串值，结果成为 `prefs=1; Path=/, session=abc; HttpOnly; Path=/`。Set-Cookie 不具有普通逗号列表头的合并语义，Expires 本身还可以包含逗号，调用方无法可靠还原原始每条 Cookie。仓库样例 [tingyoufm.js:188–198](../../../core/extension-engine/src/test/resources/voicesamples/tingyoufm.js#L188-L198) 按分号查找以 session= 开头的段，以上响应里的 session 前出现 `Path=/, `，因此提取为空。后续 [tingyoufm.js:208–218](../../../core/extension-engine/src/test/resources/voicesamples/tingyoufm.js#L208-L218) 会发送空 session，导致依赖此 Cookie 的接口认证失败/重复刷新授权。样例仅为测试资源；此证据说明桥接会丢失合法响应边界，并不声称它作为生产内置源自动执行。
- **静态复现步骤**：MockWebServer enqueue 同时带上述两个 Set-Cookie 的响应；执行 http.get/post，读取 `resp.headers['set-cookie']`，再使用上述样例提取逻辑。预期正确得到 session=abc；当前逻辑得到空 session。添加 Expires Cookie 能进一步说明不能靠简单按逗号切分弥补。
- **根因与现有保护**：所有重名头统一以逗号连接；“不覆盖重名值”的做法对一般列表头有效，对 Set-Cookie 仍然失真。OkHttp 默认 CookieJar 不代替脚本管理这些 Cookie，所以没有下层自动补救。
- **修复方向**：保持每条 Set-Cookie 的独立值，例如新增 `setCookies: string[]` 并明确兼容契约，或为所有头提供多值字段；让脚本基于独立条目提取 Cookie。保留原 scalar headers 以兼容既有源时，也必须提供不会丢边界的访问方式。补充多 Set-Cookie 和含 Expires 的端到端测试。
- **调用/证据**：[ExtensionEngineProvider.kt:114–125](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionEngineProvider.kt#L114-L125)、[SampleSourcesTest.kt:61–64](../../../core/extension-engine/src/test/kotlin/voice/core/extension/engine/SampleSourcesTest.kt#L61-L64)。证据级别：静态，当前测试响应不含多 Cookie。

## 重点领域的核实结果与排除项

### .jdr 解析、解压及信任

- 普通文件通过有界流读取，输入上限 20 MiB，单项 5 MiB，全部普通项 32 MiB，最多 64 项。没有仅信任 ZipEntry.size。路径拒绝以 `/` 开头、反斜杠、包含 `..`；package/source ID 有正则限制。解压输出由已校验的条目名构造，在 Android 文件系统上没有确认可达的 `../` Zip Slip。ZIP 的 Unix symlink 元数据未用于创建符号链接；文本写入不会直接恢复归档中的软链接。
- manifest 所引用的主脚本、推荐脚本必须存在且非空；推荐 JSON 会先展开再校验，槽位 ID、入口名、pageSize、cacheMinutes 都有检查。旧 manifest 的新增字段具有默认值，ignoreUnknownKeys 支持未知字段。manifest ID 报错文案写“3–64 位”但实际正则允许 2 位，这是低影响文案差异，未作为缺陷。
- 当前格式没有签名字段、签名校验、公钥或开发者信任库；同 package ID 即覆盖，source ID 跨包冲突会拒绝。文件导入和 URL 导入都是用户主动发起，没有自动从 homepage 拉取更新的代码。仅凭“无签名”不能断言绕过现有签名保护或远程任意代码执行。本报告将其明确记录为当前信任模型，而非凭空要求一套签名机制。
- allowInsecure 默认 false；包可显式将 HTTP 桥接切换为信任任意证书/主机名的 client。管理界面没有单独显示此权限，但未发现桥接自动携带宿主服务器凭证、系统 Cookie 或本地文件访问能力，不能据此宣称可窃取宿主已有凭证。URL 安装的下载 client 没有 trust-all 选项。明文 http 由显式支持的 URL 方案允许。

### QuickJS 生命周期、超时、内存和隔离

- 每个源有单独 QuickJS 实例、单线程 dispatcher，内存设置为 64 MiB；不同源没有共享 JS 全局对象。Provider 使用每实例 callMutex 串行阶段调用。加载失败会尽力关闭 runtime 和 dispatcher。
- 当前磁盘 QuickJS 1.0.15 JVM 依赖已有 jsMutex、rootEvaluationMutex、AtomicBoolean closed、close 时 requestInterrupt/同步释放和协程取消中断。发现这些保护后，排除了“跨线程 close 必然造成 JNI UAF/崩溃”“withTimeout 永远无法打断同步 JS”两种未经证实的定性。Android JNI 实现没有实际运行验证，因此不把 JVM 字节码等同 Android 真机证据。
- 生产调用刻意不设 invoke/invokeEntry 总超时，create 也没有配置依赖提供的 evaluationTimeoutMillis；HTTP 默认每次 callTimeout 30 秒，脚本可覆盖（含设为 0 禁用总 call timeout）。因此同步长循环、多次请求的总执行时间不受固定上界约束。取消中断和 HTTP 取消是现有可用保护；未实际验证取消失效或不可恢复，不把“无限脚本一定永久挂死整个应用”写成独立确定缺陷。
- 卸载/禁用不主动通知 Provider；卸载源的缓存只能在下一次成功查到可用源的 useEngine 时清理，禁用源仍在 live 集合内，重新启用可复用旧实例。这是延迟资源回收/状态复用现状；未证明造成确定的持续泄漏增长、越权新调用或宿主崩溃，未另立缺陷。
- Provider 在替换缓存时不持有旧实例 callMutex，但当前依赖的安全 close 会取消旧 evaluate；没有证据支持升级为 native 内存安全问题。源更换期间的请求一致性应与 EXT-02 的版本快照修复一并验证。

### JS 桥接、HTTP、加密和兼容性

- JS 参数使用 JSON 字符串转义后调用，推荐入口名还受标识符正则限制，没有确认由普通搜索关键词/入口名导致的脚本拼接注入。
- HTTP 只通过 OkHttp 的 http(s) URL 发请求；响应最多 10 MiB，gzip 透明解压后仍经过这一路径检查。enqueue 注册取消，读取 body 包装在 use 中，IO hop 失败也会关闭 response。未运行极窄的 continuation resume/取消竞态压力测试，不夸大连接泄漏结论。
- AES ECB/GCM 使用平台 Cipher；ChaCha/XChaCha 校验 key/nonce 长度，HChaCha20 输出位置和无 feedforward 符合已有向量。SM4 SBOX、CK、轮函数、反序轮密钥、块输出和 PKCS#7 全字节验证均完整阅读。没有确认错误算法。ECB/MD5 是扩展站点协议工具，本身不作为实现缺陷。
- randomBytes 宿主分配有 0..65536 限制；没有采纳“调用 randomBytes 任意大小即可越过 QuickJS 内存上限”的误报。AEAD 的 AAD 在公开 JS helper 中未提供，当前 helper 契约就是三参数，不把缺失额外 API 当已发生兼容性缺陷。
- URL 编解码使用 charset 名称重载，已规避低于 API 33 的 overload 问题；minSdk 为 28。未运行 API 28/不同 Android provider 的 Cipher 或 native ABI/page-size 验证。

### 搜索、播放、错误传播、持久化和管理页

- ExtensionGraph 注入 ExtensionOnlineSource，OnlineSourceService 在访问服务器配置前将 `jdr:` 路由给本地 backend；不需要远端服务器登录。搜索/章节错误会抛给上层，非成功空数组。推荐 invokeEntry 使用 ok/error envelope，界面有加载失败与重试路径；搜索界面会显示一般错误，取消单独传播。
- Search/Chapter 的附加字段缓存限制 200 项，章节 order 冷启动后从持久化值补传。样例源对 bookId 有回退；没有把缓存是进程内这一事实直接认定为所有源冷启动必坏。嵌套对象额外字段会被 params 筛掉，未找到当前内置调用依赖该形状的证据。
- parseAudio 限制 http(s)，过滤 CRLF 和冒号头名、超长头名/值；[OnlinePlaybackCatalog.kt:968–993](../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L968-L993) 将解析 IOException 归为网络错误、其他异常归为内容错误，单独传播取消。未继续逐行审查最终流读取器，不能宣称所有 URL/头字符都已在下游过滤。数值转换溢出、重复条目 ID、极端数量结果等边界未见可据当前样例复现的用户数据，未列理论缺陷。
- 更新保留 sourceEnabled、源顺序和包位置；expanded 在更新后回到默认 true 属于低影响界面状态重置，不提升为 P2。卸载先删注册表再删文件，删除失败只留下孤儿数据，不把它描述成已登记包文件被误删。
- 管理页有卸载确认、导入 busy 防重入和源/包内重排边界。新增/删除源但包 ID 不变时本地排序状态的同步、无自动滚动拖动以及多个手指竞争仍需 UI 实机验证；没有运行行为证据，未单列。

## 覆盖与验证限制

范围内 29 个文件全部逐行阅读，状态为 full；完整列表见 [extension.json](../coverage/extension.json)。辅助追踪只读必要段落的超范围文件按 partial 收录，以免将调用追踪冒充全文件审查；完整读完的辅助文件也明确标注用途。覆盖 full 只表示完整读取，不表示测试通过或所有平台都已验证。

本代理未自行执行 Gradle，统一运行结果见 [统一验证](../validation.md)。EXT-01 至 EXT-04 的新增故障注入、带负载 ZIP 目录、多 Set-Cookie/Content-Type 用例目前未由本代理运行；现有成功测试通过也不能替代这些边界验证。QuickJS Android 生命周期与取消另需设备验证。
