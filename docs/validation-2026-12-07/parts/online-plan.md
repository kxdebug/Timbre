# OL-01—OL-12 验证与回归方案

当前阶段：round4 旧版设备组件证据已保存，OL-01 普通流、OL-02、OL-03 已用原仪器回归通过。round5 归档修复副本 r5f 首批 core 40 例为39 PASS / 1 FAIL，唯一未决为 OL-09 disabling。随后只修测试调度，独立手动时钟版在旧生产两例均命中 `stored=2` 的业务断言，在同一冻结修复生产 **2/2 PASS**；原 stored/resolve/HTTP oracle保留，期间未追加生产修改。首批失败属于夹具调度问题；本次只定向重跑两例，不能称一次性重跑core40或全量通过。round5固定app/test设备批次已核：原Online15例14 PASS，唯一legacy无上下文OL-10仍红；新显式HLS上下文3/3 PASS，原OL-01/02/03设备对照亦PASS。OL-07旧active超时只保留为历史前置失败；本次活动metered prompt/jobs清理已达业务断言并PASS，不代表阻塞socket入口或完整UI。全部完整应用 UI、真实 Android metered 切换及 Media3/CDN HLS 全链仍待独立验证。本代理不运行 Gradle、ADB；MuMu `127.0.0.1:7555`（Android 12）由主代理独占。旧 Windows/JDK 点段模型及旧统一测试结果不计入本轮复现。

已重新读取 [在线审查报告](<docs/code-review-2026-12-07/parts/online.md>)、[仓库约定](<AGENTS.md>)、[架构](<docs/architecture.md>)，以及下述生产入口和现有测试。每条先要求旧实现产生可解释的失败断言；主代理保存失败日志后再通知修复。当前“预期失败”均为测试设计，不是已观察到的结果。若实际未失败，保留原始证据，检查时序/入口并允许反证，不把测试改成强制失败。

## 状态与所有权

| ID | 旧版业务证据 | 已有修复回归 / 当前修改 |
|---|---|---|
| OL-01 | 普通流 userinfo 与下载均实际泄露测试 bearer | round5普通流异源/同源2例、下载异源/同源2例设备组件PASS；r5f JVM PASS，完整UI待验证 |
| OL-02 | 源目录存在时点段清理返回 true 且旁书消失 | round5原仪器3/3 PASS，早先同一旧testAPK亦3/3 PASS；r5f path 4/4 PASS |
| OL-03 | 忽略 Range 时 position=4 实读 `0` 而非 `4` | round5原忽略Range＋正确206设备2/2 PASS；r5f JVM边界PASS |
| OL-04 | 刷新回写 c2 而非最新 c3；删旧章场景回 c1 | round5保留最新位置/删旧章保留新位置设备2/2 PASS；r5f两场景JVM PASS，完整UI待验证 |
| OL-05 | restore store 已为 c1/10000，同 catalog 仍给 c3 | round5同catalog恢复后重新组装设备PASS；r5f JVM PASS，完整UI待验证 |
| OL-06 | 服务器开关 false 时启用扩展持久任务未启动 | round5真实initializer设备组件PASS；r5f JVM PASS，完整重启UI路径待验证 |
| OL-07 | 静止移架后音频仍在；旧active例为前置超时，未取得该分支业务红 | round5静止已有音频清理与metered prompt/jobs活动请求清理设备2/2 PASS；后者不是阻塞socket；r5f静止JVM PASS，完整UI待验证 |
| OL-08 | 手动 COMPLETED 后清 auto 仍删掉该章 | round5原手动提升/清auto设备PASS；r5f原生命周期及发布边界3例PASS，完整UI待验证 |
| OL-09 | 手动时钟同源码旧生产两例均stored=2、预期1 | 手动时钟修复生产2/2 PASS；round5设备关闭开关/注入metered checker两例2/2 PASS，未额外改生产；真实Android计费切换仍待验证 |
| OL-10 | 第二个 HLS session 跨域头实际为空 | round5双参上下文设备3/3 PASS、r5f显式上下文6例PASS；归档legacy单参仍空map红，按API合同迁移保留；真实CDN/Media3全链待验证 |
| OL-11 | 取消 A 后 B 的 `/ready` 未在 2 秒内到达 | round5响应头/体阻塞后取消并释放下载槽设备2/2 PASS；r5f headers/body JVM PASS，完整UI待验证 |
| OL-12 | backup=10000、live=12000 | round5节流窗口末次位置进入备份设备PASS；r5f catalog备份JVM PASS，playback force配套由owner另核，完整UI待验证 |

拥有 core/online 的生产、测试与本方案；OL-01—12/PB-09 在线目录侧均已获主代理授权，OL-07 active 证据限制如上。原 [设备测试](<app/src/androidTest/kotlin/voice/app/OnlineRegressionDeviceTest.kt>) 与 [隔离夹具](<app/src/androidTest/kotlin/voice/app/OnlineDeviceFixtures.kt>) 共15例已编译并归档，保持固定；新 [HLS 上下文设备回归](<app/src/androidTest/kotlin/voice/app/OnlineHlsContextRegressionDeviceTest.kt>) 独立3例，须搭配含新API的app。原 core 回归28例，另新增显式 HLS 5例、缓存发布/归属3例和pending token4例，当前共40例。已核旧scope JVM为28 tests / 12 fail / 16 pass：catalog4、lifecycle5、legacy HLS1、OL-11 headers/body2命中业务断言，其余通过；该scope已含早先OL-01/02/03修复，不能称纯旧版。r5f首批固定生产40例为39 PASS / 1 FAIL；之后两例OL-09手动时钟版完成同源码旧生产2业务红/冻结修复生产2 PASS，未追加生产修改。本次未另作一次性core40重跑。全部协程表达式测试显式返回 Unit；设备先断言 `app.timbre.audiobook.validation`，每例使用独立真实 Android DataStore 和缓存子树，HTTP只监听loopback随机端口。OL-09 为注入 checker、OL-10 新旧设备例均只覆盖 registry，不代表真实网络切换或 Media3/CDN/UI 全链。BSH-04/05/07 搜索生产与专有测试另获授权；core/playback、core/data、共享 build、TestGraph 与 app/src/main 均不由本代理修改。

### 已接收证据

- OL-01/03：已读取主代理 [round3 设备摘要](<.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.summary.json>) 的 AuditNetworkDeviceTest 条目：userinfo 鉴权泄露实际为 `Bearer synthetic-bearer`；忽略 Range 实际字节 48（`0`）、期望 52（`4`）；同源 Authorization、正确 206 两项 PASS。[原始仪器日志](<.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.txt>) 由主代理保存。
- OL-02：主代理通报 [基线日志](<.device-validation/review-fixes-20261207/OL-02-baseline-instrumentation.txt>) 为 3 例/2 失败：源目录存在时 `clearBook(source, "..")=true`、`siblingSurvived=false`；源目录缺失对照 PASS；`source="..", bookId="."` 的 canonical 恢复文件地址在缓存根外。基线 APK SHA-256 为 `CE4CBE389984D426CEEF0824CAC9F1507A25841F60609625308DE2BEC95C69E2`。本代理未直接解析该原始二进制编码日志，执行结论来自主代理。
- OL-02 修复：完整段 `""/"."/".."` 分别映射 `%EMPTY/%2E/%2E%2E`，保留正常/超长 ID 旧路径，并在删除前验证 canonical 目录两级父目录为缓存根。主代理用完全相同的旧 testAPK 验证 3/3 PASS；[设备回归日志](<.device-validation/review-fixes-20261207/logs/OL-02-fixed-device-01.txt>)，修复 APK `OL-02-fixed-app.apk` SHA-256 为 `72A1FA655EAAF74C2A86FBF070844F5BB3DA0E1CEB4350C743408665F7A98E24`。这些证据仅覆盖设备组件，不覆盖完整 UI 删除入口或保证删除整个 filesDir 的说法。

- round4 新组件旧版：[原始日志](<.device-validation/review-fixes-20261207/logs/device-round4-baseline-new-components-01.txt>)、[摘要](<.device-validation/review-fixes-20261207/logs/device-round4-baseline-new-components-01.summary.json>)。本代理已核读所有 OL 相关堆栈；整批37例、OL15例失败，不代表15个业务红。OL-07 active 是 `TimeoutCancellationException(5000ms)`；OL-01 下载同源 base=`/api/` 对照旧版头为 null，属于旧路径前缀依赖；其余业务目标失败如上表。
- round4 已修组件：[原始日志](<.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.txt>)、[摘要](<.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.summary.json>)；整批50例并非全部通过，只有上述 OL-01/02/03 范围已核。
- 归档 [工件清单](<.device-validation/review-fixes-20261207/round4-complete-artifacts.json>) 的 source/app/test SHA-256 分别为 `e372fc20589d4476958c81c8a28058c20223267e71f888b916497feac2a2ff1d`、`37eafe69ecc2bed129488be49eb0407ca27624e65088d56e9d7d38076ee84cf7`、`437b176c9adfd13e3ddd8ffb21a974159594343030f7bee658bba0706f264afc`。它们早于本批新增修复。

- round5 [命令与退出码](<.device-validation/review-fixes-20261207/logs/round5-frozen-fixed-core-data-review-search-01.json>) 对归档修复副本 r5f 执行core40例；[生命周期XML](<.device-validation/review-fixes-20261207/logs/round5-frozen-fixed-core-data-review-search-01-junit/core/online/testDebugUnitTest/TEST-voice.core.online.OnlineCacheLifecycleRegressionTest.xml>) 的 OL-06/07/08及OL-09 metered通过，disabling实际stored=2。其他core regression按主代理核算共39 PASS；OL-09 的 `runTest` 在真实IO等待期间可能自动推进120秒，因此先固定为 `runBlocking + TestCoroutineScheduler`，修改前额外断言virtualTime=0/resolve1/HTTP1，修改后仍stored1/resolve1/HTTP1/无c3。两例同源码先旧红再修复绿，5秒上限不变；未改生产来迎合此结果。新 [生命周期测试](<core/online/src/test/kotlin/voice/core/online/OnlineCacheLifecycleRegressionTest.kt>) SHA-256 `9cf7d74c6a80757425f20c2f5e18f39a37c5d2ba7f2a72c96f00a0c5d3f1cd05` 已固定并执行：[05轮旧生产XML](<.device-validation/review-fixes-20261207/logs/round5-ol09-manual-clock-old-05-junit/core/online/testDebugUnitTest/TEST-voice.core.online.OnlineCacheLifecycleRegressionTest.xml>) 两例均通过间隔/首请求前置，随后在原stored oracle得到actual=2/expected=1，属于两条业务红；[06轮冻结修复XML](<.device-validation/review-fixes-20261207/logs/round5-fixed-ol09-manual-search-unconfined-06-junit/core/online/testDebugUnitTest/TEST-voice.core.online.OnlineCacheLifecycleRegressionTest.xml>) 同两例tests=2/failures=0/errors=0，含HTTP1/resolve1/无c3与METERED/DISABLED断言。主代理通报该定向命令exit0。两轮之间未追加生产修改，首批修复副本disabling失败确认为测试自动推进虚拟时钟造成。
- round5 [工件清单](<.device-validation/review-fixes-20261207/round5-complete-artifacts.json>) 已读取：source SHA-256 `52420536fd04faeb4da6987e77e73b6baf44f0271b1fa2bd5978f54206e65168`；app `629ca2a0dc89482e3a9d6cabbd81672256befc7c3551321044232fdcb56902ef`；androidTest `fd9072023c8e35418fac0171ce6ffc82d52a952b6cd7ba1ce427c67d95b7d342`。它们已含本批冻结生产，但早于这次OL-09/BSH夹具调度修正、OL-10额外legacy控制及新增BSH真实播放链设备4例；不把新测试归到旧testAPK。

- round5设备 [原始日志](<.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.txt>)、[逐例摘要](<.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.summary.json>)、[命令及安装metadata](<.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.json>) 已亲核。MuMu `127.0.0.1:7555` 实装app SHA-256 `629ca2a0dc89482e3a9d6cabbd81672256befc7c3551321044232fdcb56902ef`、test `fd9072023c8e35418fac0171ce6ffc82d52a952b6cd7ba1ce427c67d95b7d342`，均匹配round5归档；原始日志SHA-256 `681d657299aca8de375814f2591640f3f69b6b063e0b3eb82ba311e45c36c76a`。完整runner共51例48 PASS/3 FAIL，无进程崩溃；adb退出0不能替代测试结论。Online15例14 PASS：下载origin负例/同源、OL-04两场景、OL-05/06、OL-07静止缓存/活动metered prompt与jobs清理、OL-08、OL-09关闭开关/注入metered checker、OL-11 headers/body取消、OL-12末次位置备份。唯一失败仍是归档legacy OL-10单参跨域取头，actual空map；原仪器不改，新上下文registry3例全部PASS。AuditCache3/3、AuditNetwork5/5（含1条WDT控制）亦PASS。另两失败为configured-DAV取消，由playback owner处理；不是在线全部通过的依据。OL-07活动例本次前置和清理均通过，但旧版只有前置timeout，仍不追溯登记为旧业务红；本例无阻塞socket。上述均为隔离设备组件，OL-09未切换真实Android计费属性，OL-10未跑Media3/CDN全链。

### 当前固定接口及静态边界

- 构造保持兼容：StreamingDataSource 8参数、initializer 3参数、backup contributor 2参数；service/catalog/manager 原构造不变。service 的 session owner 由构造后登记，未引入构造 DI 环或跨 feature 依赖。
- `OnlineHlsStreams.headersFor(chapterUri: String, requestUrl: String): Map<String, String>` 已与 playback 接线；每章 factory 绑定 canonical URI，bearer 仍由请求 origin 决定。legacy 单参数安全行为保留，原无上下文 OL-10 红不能作为新 API 回归失败。
- **OL-10 API 合同迁移：**[原宿主回归](<core/online/src/test/kotlin/voice/core/online/OnlineHlsSessionRegressionTest.kt>) 现用双参数查询保留 A/B 各自跨域 Cookie/Referer oracle，并在同一方法增加 legacy 无上下文歧义 URL 必须返回空 map 的控制。这是调用方提供章节身份后的 API 合同迁移，不是使无上下文调用返回“最后一组头”。归档旧 testAPK、原 legacy 红日志与其输入保持不变；[新增设备上下文回归](<app/src/androidTest/kotlin/voice/app/OnlineHlsContextRegressionDeviceTest.kt>) 单独验证新合同，不能据其通过覆盖旧仪器证据。
- `OnlinePlaybackCatalog.flushPositions(bookId: BookId? = null)` 为 suspend，等待 DataStore commit，错误/取消传播；普通 update 的3000ms节流保留。restore/remove 与写锁串行并增加epoch，排队旧写失效。
- `hasPendingStart(bookId)` 与 `pendingStartToken(bookId)` 供已授权 BSH-07 控制器交接使用；pending期间全部旧tick隔离，控制器成功准备后由 `completePendingStart(bookId,token)` 完成，失败/取消由 `cancelPendingStart(bookId,token)` 仅撤回对应选择。旧token不能清新选择，同章重头不被旧同章tick消费。独立 [pending回归](<core/online/src/test/kotlin/voice/core/online/OnlinePendingStartRegressionTest.kt>) 4例，目前新增回归总40例。
- cache 的完整下载发布与clear同锁，发布锁内再次检查stillWanted；手动提升与autoIndex写入/驱逐同锁。新增 [发布边界回归](<core/online/src/test/kotlin/voice/core/online/OnlineCachePublicationRegressionTest.kt>) 3例。
- PB-09 未知duration改0，已知/测量正值保留；catalog测试断言三章均存在，未知mark end为Long.MAX_VALUE。data/playback下游接线由各owner验证。

## 公共夹具与证据规则

1. JVM 用现有 MockWebServer、kotlinx-coroutines-test、MockK、AndroidJUnit4/Robolectric 依赖。新增测试调用当前生产类，不复制有缺陷的实现作为测试对象。DataStore fake 需用 Mutex 串行 updateData，避免旧测试 fake 的并发丢写污染时序证据。
2. 使用每例独立的临时目录。点段测试只在临时子树构造源、旁书和哨兵；不对真实应用 filesDir 进行破坏性清理。除点段本身外，音频、书架、章节、封面目录彼此隔离。
3. 文件存在不能单独代表任务完成：等待最终 states 和 jobsStore 提交；刷新/恢复用 CompletableDeferred 明确源请求开始、源释放、持久位置写入的边界。真实 IO 与虚拟时间分开处理，不用 advanceUntilIdle 推进长期 consumer，不用任意睡眠猜测网络已进入。
4. 真实网络取消测试在断言前证明服务器已收到请求或响应体读取已开始；设置长于断言窗口的服务端延迟及有限测试超时；finally 主动 cancelAll、关闭服务器，避免失败用例挂住整套测试。
5. 每例失败保存：源码基线标识、完整命令、测试 XML/stacktrace、关键期望/实际值。设备另保存 APK hash、设备序列、系统版本、夹具版本、请求日志、UI 操作序列、前后状态或文件 hash；需要时保存录屏。UI 显示、设备组件、JVM 组件分别标注，不互相冒充。
6. 主代理运行建议：`./gradlew :core:online:testDebugUnitTest --tests 'voice.core.online.*RegressionTest'`。单例失败后优先用类/方法过滤重跑；修复后运行新增全部回归、在线模块全部测试，再由主代理安排共享影响的全套回归和设备重放。本代理不执行这些命令。

设备公共夹具建议由主代理准备一个仅含测试书的 .jdr 包、受控 HTTP 服务器和短音频。源提供唯一前缀 `jdr:validation-online`、三章 c1/c2/c3、正常书 normal/a/b、点段书 `..`；audio 可选无 Range、按 Range、响应头阻塞、响应体阻塞、HLS。fixture 必须按实际扩展包合同生成并经导入界面启用，不假定未验证的包格式。主代理可用 adb reverse 暴露本机端口，设备可达性先通过正常音频阳性对照证明，不能假定 MuMu 一定支持某个 Android Emulator 宿主地址。

服务器日志至少记录 case ID、request URI、Host、Range、Authorization/Cookie 的测试值、开始/取消/结束时间、写出的字节数。使用专用虚拟 token；不采集真实凭据。HLS 跨域需真实不同 host 或 IP，只有端口变化不足以绕开现有 host/domain 匹配。

## 逐项测试与设备步骤

### OL-01：直链跨 origin 发送服务器令牌

生产点：[播放请求](<core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L247-L250>)、[下载请求](<core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt#L212-L215>)。

- **红测试：**同包构造真实 OnlineStreamingDataSource/OnlineChapterDownloader；server 使用随机非 80 端口，配置 base=`http://127.0.0.1`、token=`online-regression-token`，目标为 server 的随机端口 URL。这是同 host 不同 effective port 的不同 origin，当前 startsWith 为真。播放和下载各断言 server 收到的 Authorization 为 null，当前预期实际为 bearer。再测 `http://fm.invalid@127.0.0.1:<port>/audio` 与 base=`http://fm.invalid`；无须公共 DNS。阳性对照将 base 设为 server 的完整 origin，应保留 bearer；源显式头覆盖也不能被修复误删。
- **设备入口/夹具：**主代理在保存的数据基线外预置测试服务器 base/token（当前服务器设置行隐藏，不能声称用户可以从可见设置直接配置），正常扩展 audio 返回受控另一个 origin；书架进入播放器与手动缓存各做一次。可选设备端口 1808/18080，两者构成字符串前缀且 origin 不同；需要主代理确认 reverse/监听可用。
- **判定：**目标首跳实际收到测试 bearer 即设备复现；正常同源能取音频是环境对照。仅 JVM 请求头断言失败不能登记为设备复现。修复后源 Cookie/Referer、正常同源和第三方无令牌均回归。

### OL-02：点段扩大真实缓存类的删除范围

生产点：[路径编码与 clearBook](<core/online/src/main/kotlin/voice/core/online/OnlineChapterFileCache.kt#L126-L135>)。

- **红测试：**在独立 temp root 中用真实 cache.fileFor(normalRef) 建立同源正常旁书文件，调用真实 cache.clearBook(source, "..")；正常旁书哨兵应保留，当前预期被删除。另断言 `fileFor(source="..", bookId=".")` 不可形成 root 之外的可写地址（允许明确拒绝非法输入）。合法书清理必须仍可删自己的文件并保留旁书。不得在断言中要求“所有 filesDir 都消失”。
- **设备组件：**主代理将在 app androidTest 用反射构造真实 FileCache，根指向全新隔离子树，实际调用 Kotlin clearBook；分别记录源目录存在/缺失、缓存根存在/缺失。源目录/根删除后 raw 路径可能失效，具体受影响路径按实测记录。此项必须等待该设备红结果后再改生产。
- **设备 UI（另行）：**只在可恢复的测试数据/模拟器副本中，先缓存同源旁书，导入点段书，再用书架删除确认入口；不是 cachedCount=0 时被禁用的清缓存按钮。特制恢复记录只在受控数据副本中测试；若没有合适隔离环境，保留 UI 路径待验证，组件复现照实标注。
- **回归：**非法点段拒绝或无歧义路径、斜杠/空白/Unicode/超长 ID、已有正常缓存可读、同源/跨源旁书保留、清理与下载取消并发。

### OL-03：200 忽略 Range 的偏移错误

生产点：[open 读取响应](<core/online/src/main/kotlin/voice/core/online/OnlineStreamingDataSource.kt#L67-L87>)。

- **红测试：**server 始终返回 `0123456789abcdef` 的完整 200；DataSpec position=5、length=4，真实 open/read 应得 `5678` 后 EOF，当前预期为 `0123`；同时确认请求确带 `Range: bytes=5-`。禁用时长 probe，排除其额外读取。对照正确 206 起点=5、起点 0、offset 到 EOF/超过 EOF、有限 length；坏 Content-Range 不能静默错位。
- **设备：**fixture 提供带可辨识时间段的短合法 WAV/MP3，分别按/忽略 Range。播放器拖动到中段，保存请求 Range、实际可听/采样时间段和 UI 进度，不能仅凭 UI 滑块变化判定正确。若设备拿到本地缓存，先以测试数据清除该书缓存并证明服务器收到新请求。

### OL-04：刷新返回时回写旧位置

生产点：[refreshChapters](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L304-L370>)。

- **红测试：**真实 service/catalog 和同一个串行 booksStore；初始 c2/42000，扩展 chapters 用 Deferred 卡在请求。启动刷新并确认其已开始；调用 catalog.updatePosition 到 c3/9000，等待 booksStore 明确提交；放行源返回 c1/c2/c3/c4。断言 store 与下一次组装仍是 c3/9000，当前预期 store 回退 c2/42000。第二例源删 c2、保留 c3，断言有效 c3 不被清空。没有并发位置改变的旧测试作为对照。
- **设备：**源服务器保留刷新响应直到主代理通过 UI 切到 c3 并暂停/切书；前后导出测试记录，放行响应后冷启动或重新组装比较。切书要在源已经收到刷新后发生，以免取消刷新或根本未发出请求。
- **回归：**源失败/空目录保持旧章、测量时长合并、最新位置确实不在新目录时才重置、取消刷新不提交过期结果。

### OL-05：恢复成功但同会话旧位置覆盖

生产点：[restoreShelfEntry](<core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L319-L345>) 与 [assembleOnline](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L591-L604>)。

- **红测试：**同一真实 service/catalog/contributor；已存三章，catalog.updatePosition(B,c3,90000) 并等持久化；用 contributor.restore 的实际 JSON payload 恢复 c1/10000。先断言 store 已是 c1/10000（证明恢复写入成功），再用原 catalog.content(B) 断言 c1/10000，当前预期取到 c3/90000。不 mock restoreShelfEntry，不在 restore 后新建 catalog。控制例无会话位置时当前应恢复正确。
- **设备：**B 播到 c3 后切到另一书，使 B 无活跃位置回调；通过 WebDAV 预览选择 B 的受控旧位置快照并恢复；不退出进程再打开 B。保存恢复前后 store、恢复成功界面与重新播放位置；设备重启后正确不能替代同进程步骤。
- **协作：**可能需要 catalog 恢复事件/每书位置 epoch，协调失效 pendingStarts/旧持久任务；活跃播放器 seek/rebuild 由 playback 所有者处理，接口签名先通知主代理。

### OL-06：扩展源关闭服务器开关时不续传

生产点：[ResumeOnlineCachingOnAppStart](<core/online/src/main/kotlin/voice/core/online/ResumeOnlineCachingOnAppStart.kt#L27-L40>)。

- **红测试：**真实 service 的 enabledStore=false、有启用扩展，isConfigured 必须先断言 true；持久请求含该扩展书、章节在 store、audio 为可控本地 server。真实 manager + initializer.onAppStart；断言任务进入 states/发出该章下载，当前预期完全未开始。另将 checker 设为 metered，正确行为是出现确认且无网络。全关闭对照不能访问服务端。
- **设备：**仅启用测试扩展、服务器开关默认 false；UI 发起缓存，先证明 jobsStore 已提交，再由主代理终止/重启进程；不点击播放器等待是否续传或询问流量。覆盖进程重启后重新建立 adb reverse 的夹具可达性，不把 reverse 消失造成的网络失败当复现。
- **协作：**initializer 需知道扩展可用性或按 job 后端判断；不能简单去掉开关后让所有已禁用服务端任务恢复。首次构造签名更新须连带 DI 和 focused tests。

### OL-07：搜索移架遗留缓存和下载

生产点：[removeFromShelf](<core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L366-L371>)。

- **红测试：**真实 service、manager、catalog 共享 stores；先完成一章缓存，给第二章设置源 Deferred/传输阻塞，调用当前搜索路径所调用的 service.removeFromShelf。断言书架记录消失后，已有文件、jobsStore 和后续章传输不会遗留。至少分别覆盖静止已有缓存与活动任务；当前预期文件仍在/活动 generation 不失效。解锁源前先做静止文件断言，避免与 OL-11 socket 取消混淆。
- **设备：**UI 给书缓存，重新搜索同书进入章节详情点“移出书架”；证据应包含详情按钮操作、记录消失、服务端后续请求以及测试目录变化；书架删除对照已调用 clearBook，不能用该入口验证本项。
- **协作：**主代理将于 BSH-04 协调 features 调用统一删除/移架用例。core 可提供 reusable coordinator，但不能向 service 注入依赖它的 manager 形成 DI 环。红测试修复后可改为调用正式统一用例，保留文件/任务/流量等行为断言并追加调用者测试；不以更换测试对象隐藏入口遗漏。

### OL-08：手动窗口复用预读文件但未提升归属

生产点：[手动已有缓存 continue](<core/online/src/main/kotlin/voice/core/online/OnlineBookCacheManager.kt#L564-L568>)。

- **红测试：**真实 cache.recordAuto 登记一个确实存在的 c2 文件；真实 manager 缓存从 c2 起的 1 章，等状态 COMPLETED 且 jobsStore 清空；调用 manager.clearAutoCached。断言 c2 仍存在且已不属于 autoIndex，当前预期 c2 被删。再用小配额驱逐自动其他章证明 c2 保留，不要求网络重复下载 c2。保持手动从未自动登记、自动未手动提升两类对照。
- **设备：**正常播放预读 c2，UI 在 c2 位置手动缓存 1 章；明确记录“自动缓存数/字节”和手动完成状态；清除预读后离线播放 c2，服务器禁止响应证明读的是本地。不要把全部缓存清除当作只清预读。
- **回归：**自动 transfer 完成后、recordAuto 前与手动提升交错的竞争，所有权及字节统计同事务保护；清自动不得影响手动文件。

### OL-09：链间隔后许可未复核

生产点：[预读启动检查与循环](<core/online/src/main/kotlin/voice/core/online/OnlineAutoPrefetcher.kt#L189-L289>)。

- **红测试：**真实 prefetcher，3 章、count=2、interval=120、wifiOnly=true；c2 用本地 server，等待文件及 autoIndex 提交后让虚拟调度器停在间隔；切 checker 为 metered 再推进间隔。断言 c3 的 resolve 和 HTTP 请求均为 0，当前预期继续。独立例间隔中把 settings.enabled=false；再测 wifiOnly=false 时允许继续。真实 IO 的 c2 完成通过 flow/barrier 等待，虚拟时间只推进 delay，不把时钟前进误当下载完成。
- **设备：**使用可达受控服务器、章数2、短合法章节及明确间隔。主代理切换实际 NetworkCapabilities 计费属性，须记录切换前后系统判定，不能把 MuMu 无蜂窝或离线等同 metered；若只能改测试 checker，标注设备组件而非真实网络切换。关闭预读开关的 UI 例可独立做，不能替代 metered 例。

### OL-10：HLS 多会话后跨域头丢失

生产点：[headersFor](<core/online/src/main/kotlin/voice/core/online/OnlineHlsStreams.kt#L74-L98>)。

- **红测试：**真实 registry 记 A（playlist-a.example.com，headersA）并证明单 session 时跨域 segment-a.example.net 能得到 A；再记 B（playlist-b.example.org，headersB），在明确 B 为当前章节的顺次播放场景查询 segment-b.example.edu，断言得到 B 的 Cookie/Referer，当前预期空 map。这里暴露的是缺少会话关联，不能用“全局始终返回最后一组头”修复，那会串源泄露。后续 API 应由 chapter/session 显式提供上下文；更新测试调用时保留两组并行/顺序头隔离断言。
- **设备：**两组合法短 HLS，playlist、segment、key 用不同 host/IP，server 校验各自 Cookie；需要主代理 DNS/host fixture 方案，单 host 不同端口仍会命中旧 host 匹配，不能复现本项。先确保走正式 HLS factory（预解析当前章节、避免 PB 的晚重建路由问题），记录 playlist、segment、key 全链响应。B 401 且无 B 的头，A 对照成功才可登记设备复现。
- **协作：**playback 的 hlsDataSourceFactory/MediaSourceFactory 必须绑定章节会话上下文；只改 core 的 URL 猜测接口无法可靠解决。由两方先确认 `headersFor(chapterUri, requestUrl)` 或会话 factory 的最小签名，再修改各自模块。

### OL-11：阻塞网络未及时取消

生产点：[executeCancellable](<core/online/src/main/kotlin/voice/core/online/OnlineChapterDownloader.kt#L188-L202>)。

- **红测试：**真实 downloader + MockWebServer 长延迟响应头；takeRequest 确认后 cancel 下载 Job，要求在小于网络 timeout 的 2 秒窗口内 job 完成取消（客户端 read timeout 至少15秒）。当前预期仍阻塞。第二例延迟响应体，EventListener 证明 body read 已开始后取消，防止只修 headers await 的一半问题。finally client.dispatcher.cancelAll 让失败用例可退出。另 manager 层验证取消 A 后 B 能取得下载槽，以及旧 A 不发布文件。
- **设备：**UI 启动阻塞缓存 A，服务器证实请求已到后取消，立即给 B 启动正常缓存。记录 A socket 关闭和 B 请求时间；UI 状态条消失不是 socket 已取消的证明。分别测响应头/体阻塞；所有挂起响应可由服务器控制台释放以清理。

### OL-12：末次位置未进备份/强制保存无完成语义

生产点：[updatePosition 节流](<core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L401-L424>) 与 [contributor.save](<core/online/src/main/kotlin/voice/core/online/OnlineShelfBackupContributor.kt#L74-L90>)。

- **红测试：**Robolectric 保持时钟在3秒节流窗口内；同一真实 service/catalog，先 update c1/10000 并等待持久任务完全收尾，再 update c1/12000，立即实际 contributor.save。先确认 livePosition=12000，再断言 payload.positionInChapter=12000，当前预期10000。这条测备份行为；另与 playback 所有者协作测试 `flushPositionNow(force=true)` 的生命周期强制落盘，不能只写“普通高频update每次都写盘”的测试推翻原节流设计。慢 store 用 barrier 验证等待真实提交。
- **设备：**有效在线章连续播放，用受控时间标记在上次位置落盘后不足3秒暂停，创建备份读取 payload；分开记录暂停时播放器位置、store、备份和冷启位置，允许播放器采样精度但不能放宽到覆盖整个节流窗口。退出保存与 PB 销毁问题分开，避免用死锁掩盖本项。
- **协作：**catalog 需要有强制 flush 的 suspend 完成语义；PositionUpdater 的 force 参数及 PlaybackService 的等待由 playback owner 负责。在线 contributor 在产出快照前如何等待最新位置，需明确统一入口及依赖关系，不能用增加固定延迟作为正确性保证。

## 分批交付顺序

1. P1 的请求头与点段红测试，OL-03 Range；主代理优先执行，其中 OL-02 的生产修复还必须等其设备组件红结果。
2. catalog 的刷新/恢复/备份状态红测试；获得 JVM 失败证据后，先协调 force/restore 事件 API，再实现在线模块修复。
3. 缓存启动、移架、所有权、链中许可和取消；修复后保留既有取消 generation、tmp 发布和 metered 确认用例。
4. HLS 会话 API 与 playback 协作完成后，回放两源跨域 playlist/segment/key，并回归正常同源、源显式 Authorization、过期 URL 刷新及普通音频路径。

本方案区分“设备 UI 复现 / 设备组件复现 / JVM 组件复现 / 待验证 / 反证”。r5f首批core40例39 PASS / 1 FAIL后，OL-09手动时钟同源码对照完成旧生产2业务红/冻结修复生产2 PASS，未追加生产修改。round5设备Online14/15 PASS＋新HLS上下文3/3 PASS，保留legacy OL-10失效合同红；本次OL-07活动prompt/jobs入口已PASS，旧版仍只有前置timeout，不能补记旧业务红。上述结果不等于一次性重跑core40、完整UI或全部设备通过。逐项设备UI步骤仍是后续验证计划，不是已执行结果。
