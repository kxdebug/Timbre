# EXT-01–EXT-04 冻结基线与 MuMu 复现计划

状态：本文件保留初稿计划。后续已由接替代理编写测试、主代理取得四项 Android 基线失败并授权最小修复；最新证据、补丁与待回归边界见 [执行交接](extension-result.md)。下文“仅规划/未运行”指初稿阶段。

当前分工：本代理只读扩展源码并编写本计划，不修改生产、测试、构建或 manifest，不执行 Gradle、ADB，不启动服务器或其他代理。主代理冻结源码/APK，独占构建及设备操作；收到通知后才编写测试。目标设备由主代理指定为 MuMu `127.0.0.1:7555`、Android 12，使用独立 validation applicationId 和数据目录，保留用户原包和现有改动。

已重新读取 [根约定](../../../AGENTS.md)、[架构](../../architecture.md) 及当前归档/管理器/HTTP/存储实现。现有 [归档测试](../../../core/extension-engine/src/test/kotlin/voice/core/extension/engine/JdrArchiveTest.kt)、[引擎测试](../../../core/extension-engine/src/test/kotlin/voice/core/extension/engine/JsSourceEngineTest.kt)、[安装测试](../../../core/extension/src/test/kotlin/voice/core/extension/ExtensionManagerTest.kt) 可复用构造模式，但目前都是 JVM/Robolectric 测试，不可将它们的结果冒称 MuMu 运行证据。

## 共用验证边界

1. 主代理先记录冻结的源码清单/哈希、APK SHA-256、applicationId、版本、设备序列号和系统版本。以后记录 before/after 结果时引用同一基线标识；保留原始失败输出，不能在修复后覆盖。
2. 设备测试调用冻结的真实 `JdrArchive`、`ExtensionManager`、`ExtensionEngineProvider`、`JsSourceEngine`、`OkHttpSandboxHttp`。测试层可以生成输入、设置独立目录的权限或控制服务端响应，不复制生产算法、替换 ZIP 解析器、mock 掉网络或 rename 后宣称生产复现。
3. 两层证据分别记账：A 为同一冻结生产实现的 Android instrumentation 断言；B 为独立 validation 包的导入/搜索界面行为及服务端日志。A/B 哪一层没有运行就明确写未运行；JVM 补充测试独立列出。
4. 依赖、instrumentation 入口和独立 applicationId 最终由主代理确定。本轮只规划，不改共享构建配置。测试应引用当前生产类；遇到 internal 可见性优先用 owning module 的测试 friend 机制；跨 APK 场景可用只在测试内的构造器反射创建 `ExtensionStoreFactory`，不得把新增生产故障钩子当作旧基线。
5. 每个 case 用独立 caseId、packageId、sourceId 和目录。默认不依赖真实源站、账户、Cookie、签名或网络稳定性。HTTP 测试服务由主代理分配空闲端口；优先设备内 MockWebServer，或由主代理配置 host fixture + adb reverse，不能假设 MuMu 一定支持 `10.0.2.2`。当前 [应用 manifest](../../../app/src/main/AndroidManifest.xml#L15-L25) 已允许局域网明文 HTTP；仍须核对冻结 validation APK 的最终 merged manifest。
6. 测试事件使用单调时间记录。外层 watchdog 只负责报告挂起/终止测试，不能把超时视为缺陷本身已复现。每项记录明确 expected/observed、异常类/堆栈、输入 SHA-256 与检查点。

| 发现 | 旧实现预期失败的正确性断言（尚未运行） | 必须取得的实测证据 |
|---|---|---|
| EXT-01 | 带超额真实目录负载的归档应拒绝，却返回可安装归档 | 输入条目/实际展开字节、parse 结果、安装结果；普通文件对照被拒绝 |
| EXT-02 | 更新注册表写入失败后，已登记版本应仍能执行，却找不到旧脚本 | 真正 I/O 拒绝、更新异常、registry v1 与文件 v2 状态、真实引擎加载失败 |
| EXT-03 | 原始 body 的显式 Content-Type 应到达接收端，却被替换 | 服务端原始请求头、body 字节哈希、415 响应及控制组 200 |
| EXT-04 | 两条独立 Set-Cookie 的 session 可被消费，却丢失边界并导致认证失败 | 服务端原始两条响应头、JS 看到的响应、随后的 Cookie/401；单 Cookie 对照 200 |

只有取得相应旧实现运行失败证据后，才把该项改为 REPRODUCED 并进入修复。若正确性断言在旧实现已通过，记录 NOT_REPRODUCED 并调查差异，不能为了维持旧报告结论修改用例。

## EXT-01：目录条目真实字节流绕过解压预算

定位：[JdrArchive.kt:165–173](../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/JdrArchive.kt#L165-L173)。

### 输入与对照

- `packageId=validation.ext01`，`sourceId=extval_zip`。manifest 引用 `source.js`，脚本注册同一 sourceId，search 返回固定结果 `EXT01_CONTROL_OK`；不使用网络。
- Z0：合法 manifest + 脚本 + 无数据目录 `empty/`，应成功；证明 fixture 本身、源注册和导入路径有效。
- Z1：相同前两项，再向 `ZipEntry("padding/")` 实际写入 **33×1024×1024** 个重复字节，最后正常 closeEntry/close。使用 64 KiB 固定块循环写入，避免测试生成器额外持有 33 MiB 字符串。记录写入次数、字节数、ZIP 总字节数和 CRC；ZIP 必须小于当前 20 MiB 输入限制。目录项后再放一个小 `tail.txt`，证明流确实越过该项。
- Z1-control：相同 payload 改名为 `padding.bin`。同等真实数据、同一压缩参数、合法 CRC，应触发普通文件大小限制。
- Z2：9 个各 4 MiB 的有负载目录，累计 36 MiB；每个不超 5 MiB、条目总数仍低于 64，用于单独验证总解压预算。Z2 的普通文件同构控制应触发 32 MiB 总量限制。
- ZIP 条目直接用 Android/JVM ZipOutputStream 生成真实 bytes；不只修改 central-directory size，不使用损坏 CRC，不伪造返回值或依赖 ZipFile 的元数据替代实际负载。

### 执行与断言

1. 在 MuMu instrumentation 上记录每个输入的 ZipInputStream 可读条目名、isDirectory 和实际读到的数据计数；此校验独立于生产 parse，确保平台未悄悄丢弃目录负载。
2. 对同一 bytes 调用真实 `JdrArchive.parse`。正确性断言：Z0 成功；Z1/Z2 被预算/非空目录策略拒绝；普通文件控制明确因对应预算拒绝。
3. 旧代码预计会接受 Z1/Z2，导致拒绝断言失败；这是待实测预期，不是已有结果。仅证明“接受超额解压输入”，不将它夸大为已观察到 OOM、ANR 或无限耗时。
4. 主代理可将 Z1 通过 SAF 导入 validation 包，记录错误/成功提示及安装清单；若旧实现成功，再搜索固定源确认该归档真的成为可用包。
5. 初次复现只用 33/36 MiB 的有限展开量，不构造多 GiB ZIP 炸弹。资源消耗上界不是本轮必要失败信号。

修复后的同一输入应被拒绝，Z0 和普通合法脚本目录结构继续可用。将单项、总预算和目录项策略分别断言，不能只靠改变报错文案通过。

## EXT-02：真实包更新 + 注册表提交 I/O 故障

定位：[ExtensionManager.kt:108–121](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt#L108-L121)。

### 包与正常控制

- 两个真实 .jdr 使用相同 `packageId=validation.ext02`、`sourceId=extval_update`。
- v1 manifest：`version=1.0.0`、`script=old.js`；search 返回 `EXT02_V1`。
- v2 manifest：`version=2.0.0`、`script=new.js`；search 返回 `EXT02_V2`，不包含 old.js。除版本与路径外保持输入简单，避免被错误注册 ID、source 冲突或脚本语法掩盖。
- 正常控制：v1 安装成功并执行一次 search；在独立另一组 fixture 做无故障 v1→v2 更新，应返回 v2、search 返回 EXT02_V2。故障组在更新前不要预热缓存 Provider，防止旧 runtime 在磁盘损坏后仍继续返回成功。

### 优先故障：仅令注册表目录不可写

1. 测试用 `FixtureApplication`/隔离 context 将 filesDir 和 applicationContext.filesDir 指向同一个独立 case 目录；实际扩展文件及真实 DataStore 都使用这个目录。不能把整个 validation app 的全局 datastore 设只读，避免其他模块写入干扰。
2. 调用真实 `ExtensionManager.install(v1Bytes)`，读取 installed 确认 v1 已落盘；保存 registry 字节哈希、manifest、脚本清单。确保 registry 临时写文件并未预先遗留。
3. 只把该 case 的 `datastore/` 目录设为不可写，保留 traverse/read；`extensions/` 仍可写。记录 `Process.myUid`、chmod 返回/实际 mode，并在同 UID 下尝试创建独立 sentinel 文件，必须确实得到 EACCES/等价写入拒绝。若 app 实际有 root 绕过权限或 sentinel 创建成功，本次故障注入无效，不算复现。
4. 调用真实 `install(v2Bytes)`。记录异常类/堆栈和发生阶段；这一步必须是 DataStore 写入失败，不能把 earlier staging mkdir/源格式错误算成目标缺陷。
5. 在 finally 恢复原权限后检查：registry 是否仍为 v1、当前目录 manifest 是否为 v2、old.js/new.js/backup 是否存在；用新建 `ExtensionEngineProvider(manager)` 调用真实 useEngine + search。
6. 正确性断言：失败更新后，已登记的 v1 仍能返回 EXT02_V1（或者实现已经原子提交 v2 并明确报告成功）。旧实现预计出现 registry=v1、磁盘=v2、old.js 缺失、引擎加载失败；只有观察到该组合才记 REPRODUCED。
7. 不在同一进程内再创建第二个同路径 DataStore 假装冷启动，避免“多个 active DataStore”异常成为假阳性。每 case 只保持一个真实 store。

### 进程中断补充证据（独立记账）

- I/O 失败复现不能自动证明已运行 kill 窗口。若主代理安排进程恢复验证，可在测试依赖层用 `GateDataStore` 包装真实 store，在 v2 的 updateData 到达、尚未委托真实提交时挂起，发出 checkpoint；生产 install/rename 逻辑保持冻结不变。注入方式必须仅位于测试入口，先证明 ART 上可行，不能为此先改生产构造器。
- 主代理收到 checkpoint 后终止该隔离进程，再用全新进程打开相同 case 目录，比较 registry/文件并运行 search。记录 PID、kill 时点与新进程观察。
- 若没有稳定 checkpoint，只做随机延时 kill 时，必须取得实际不一致状态才能算复现；单纯“kill 过一次”或手工拼出损坏目录都不能当成真实更新中断证据。
- live→backup 与 staging→live 两次 rename 之间的早期窗口另算一个子用例。未跑即注明未覆盖，不能用后期 registry 写入故障替代早期窗口验证。

修复后复跑同一权限故障，失败结果应保留可执行的一致版本；再运行正常更新、启用状态/顺序保留以及冷进程恢复。若修复只处理异常回滚而未验证进程恢复，应明确剩余边界。

## EXT-03：由接收端判定原始 body 的 Content-Type

定位：[SandboxHttp.kt:68–90](../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt#L68-L90)。

### 真实服务与脚本

- fixture `/ext03/require-text` 接收 POST，记录原始头列表和原始 body 字节，仅在媒体类型为 `text/plain`、UTF-8 body 哈希匹配时返回 200，否则返回 415 与观测值。不要仅检查 Request.Builder，因为覆盖发生在 OkHttp 后续拦截链。
- 导入真实 .jdr（sourceId `extval_type`）。search 调用：

```javascript
const r = await http.post(BASE + '/ext03/require-text', {
  headers: {'Content-Type': 'text/plain; charset=utf-8'},
  body: 'EXT03-原始正文', timeoutMs: 5000
});
if (r.status !== 200) throw new Error('EXT03 HTTP ' + r.status + ': ' + r.body);
return [{id:'ok', bookTitle:'EXT03_OK'}];
```

- 旧实现预计发出 `application/octet-stream` 类型（字符串 RequestBody 也可能附加 charset），所以判定比较媒体类型，原始完整头值另存；不要把预期写死为没有 charset 的字符串。

### 对照与正确性断言

1. Kotlin 直接调用真实 OkHttpSandboxHttp，服务端必须收到正确显式类型和相同 body；基线若收到 octet-stream/415，应使断言失败。
2. 再走 `.jdr → registerSource → prelude http.post → Kotlin bridge → 接收端`；基线 source search 真实抛 415，UI 显示失败；不能用 mock SandboxHttp 返回 415。
3. 控制组用 `json` 发 JSON（应为 application/json）、用 `form` 发字段（应为 application/x-www-form-urlencoded）、raw body 未声明类型（保留当前合理默认值）、大小写混合的 `cOnTeNt-TyPe`（应按 HTTP 头语义识别）。
4. 记录服务端 requestId/头/body hash 与客户端同 requestId 的响应和错误。固定服务不访问真实 tingyoufm；不声称线上第三方目前必然拒绝错误类型。

修复前后必须使用相同脚本与服务端要求，明确证明 explicit header 到达 wire；json/form 默认与无显式值行为不回退。

## EXT-04：独立 Set-Cookie 边界及真实认证后果

定位：[SandboxHttp.kt:123–130](../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt#L123-L130)，已有消费者算法参考 [tingyoufm.js:188–198](../../../core/extension-engine/src/test/resources/voicesamples/tingyoufm.js#L188-L198)。

### 服务端与冻结消费者

- `/ext04/auth` 的响应必须发出两条独立原始头，不能让服务端框架提前合并：

```http
Set-Cookie: prefs=1; Path=/
Set-Cookie: session=ext04-token; HttpOnly; Path=/
```

- `/ext04/protected` 只在收到 Cookie 中 `session=ext04-token` 时返回 200 和固定书籍结果，其余返回 401。token 为合成 fixture 值，可完整记录。
- 基线复现脚本先 GET auth，再严格复用现有消费者的标量字符串 + 分号提取逻辑（不预先按逗号修复它），然后 GET protected。同时把 JS 实际得到的 `headers['set-cookie']` 和提取结果写入测试记录。
- 控制组 auth 只返回单条 session Cookie，应提取成功并得到 protected=200；故障组 session 为第二条，应在旧实现观察到合并字符串、空提取值、随后实际 Cookie 缺失/为空及 protected=401。
- 再追加 Expires 对照：第一条 Cookie 带 `Expires=Wed, 09 Jun 2027 10:18:14 GMT`，第二条为 session。证明原始单条内部逗号与条目分隔不能用不加区分的 comma split 处理。日期只作为 Cookie 语法，不依赖主机当前时间判定是否有效。

### 断言与修复完成标准

1. 服务端日志保留两条原始 Set-Cookie；Kotlin 先直接运行真实桥接并记录它输出的响应 JSON，随后在 MuMu 的真实 QuickJS 脚本中运行认证链。分别记录结构失真和认证失败，不能只断言“当前响应没有一个新设计的字段”。
2. 无 CookieJar 自动保存作为绕路。Provider 当前使用默认 client，脚本管理 Cookie；对照必须使用同一行为，不能通过替换有状态 CookieJar 让失真的响应结构被掩盖。
3. 先复现再决定兼容 API：Set-Cookie 不能按普通逗号列表头拼接。可考虑提供独立值数组（如 setCookies/rawHeaders），但仅新增一个数组、让全新脚本成功，并不等于原先标量消费者已经修好。
4. 如果最终选择保留 legacy scalar 并新增多值入口，需要记录兼容性变化及老消费者是否仍失败；更新测试脚本的差异必须单独留痕，不能静默替换旧脚本后声称同一用例修复。若旧消费者需要迁移，将其写为明确限制，并让主代理决定该项完成口径。
5. 修复后的可靠多值消费必须保留两条 Cookie 的独立边界，正确处理 Expires；真实 protected 请求返回 200，单 Cookie 对照不回退。禁止用任意逗号 split、丢弃前一 Cookie 或只取最后一个头作为“修复”。

## 证据与交接格式

建议主代理为每项创建独立证据目录 `docs/validation-2026-12-07/evidence/EXT-0N/`，该目录目前未由本代理创建。每次运行至少保留：

- 基线源码/APK/测试 APK 标识、设备/系统、运行时间、caseId。
- 输入 .jdr 的 SHA-256 与条目清单；测试脚本原文/哈希；HTTP fixture 配置与响应原始头。
- before 的实际失败断言/堆栈及正控制结果；对应服务端日志或文件/registry 快照。没有输出就仍为 NOT_RUN。
- 若后续修复：修复 diff、相同输入的 after 输出、必要回归与剩余未覆盖边界。
- 主代理执行的构建/安装/运行命令和退出状态；MuMu 可见行为配对应截图或 UI dump，不用截图代替文件、HTTP 或异常证据。

预计测试编写位置待基线冻结通知后由主代理确认。当前仅提交本计划，下一步等待允许写测试的通知；本代理不会抢占 Gradle 或 `127.0.0.1:7555` 的 ADB 会话。
