# CLOUD-01～05 受控复现与修复计划

本轮负责 `core/cloudDrive`、`core/baidu`、`core/quark`、`core/tianyi`、`features/cloudDrive` 的 CLOUD-01～05。原结论见 [cloud.md](../../code-review-2026-12-07/parts/cloud.md)。源码基线由主代理冻结并归档，见 [baseline-source.json](../baseline-source.json)；统一状态由主代理维护 [matrix.json](../matrix.json)。本代理不编辑其他模块的生产代码、不运行 Gradle/ADB，不操作真实账户。

## 当前交付与执行状态

已新增四个模块级测试类及两个授权的 app 设备测试文件。主代理已经执行模块级定向测试；本代理读回四份 XML，确认 **13 个测试，12 个断言失败、1 个恢复保护通过，errors=0**。其中 11 个失败属于报告中的确定性代码行为，另 1 个为尚未确认厂商语义的短页/count 合同探针，应单独记录。主代理随后在 MuMu 执行相同 13 个设备用例，结果同为 **12 failures、1 pass**；本代理已逐项核对 [round3 摘要](../../../.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.summary.json) 和 [原始 runner 输出](../../../.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.txt)，均为预期业务断言，没有编译或夹具错误代替复现。

设备基线确认后，主代理已明确授权 CLOUD-01～05 的最小生产修复。修复及边界测试已交付，**MuMu round4 已实跑相同 13 个设备用例：12 PASS，仅未确认厂商语义的短页/count 探针仍失败**；模块全测及新增边界保护仍待主代理统一执行。本代理不运行 Gradle/ADB。四个模块红测试及 13 个设备用例的原断言未改，不能据此伪称厂商分页已修复。

已逐项核对 [round4 摘要](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.summary.json)、[原始 runner 输出](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.txt) 及 [运行/APK 元数据](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.json)。实际 target APK SHA-256 为 `37eafe69ecc2bed129488be49eb0407ca27624e65088d56e9d7d38076ee84cf7`；仪器 APK 仍为归档 round3 的 `6c258aeaedf06bb34968bbccd1f3a0ae2559b1833be7dc3532b812ce3ec6e815`，因此这轮绿证据没有更换设备 oracle。runner 完整结束；整个多模块批次仍有其它模块失败，不能把云盘子集结果说成整批通过。

| 设备场景 | round3 旧实现 | round4 修复版 |
|---|---|---|
| CLOUD-01：目录身份/下载新路径/文件消失 | 3 FAIL | 3 PASS |
| CLOUD-02：两个显式错误数组，保留索引 | 2 FAIL | 2 PASS |
| CLOUD-03：家庭枚举 429/503，保留子树 | 2 FAIL | 2 PASS |
| CLOUD-04：实际解析等待期间 back/disposal 仍撤销 | 2 FAIL | 2 PASS |
| CLOUD-05：空目录/audio-only 节流、失败后恢复 | 2 FAIL + 1 PASS | 3 PASS |
| 未确认 count=101 合同探针 | 1 FAIL | 1 FAIL，保留待确认 |

| 范围 | 测试类 | 已执行的旧实现结果 |
|---|---|---|
| CLOUD-01 | [BaiduDriveIdentityRegressionTest.kt](../../../core/baidu/src/test/kotlin/voice/core/baidu/BaiduDriveIdentityRegressionTest.kt) | 3 失败；实际得到替代目录文件 222、旧下载路径、已删除文件仍解析成功 |
| CLOUD-02/03 | [TianyiDriveListingRegressionTest.kt](../../../core/tianyi/src/test/kotlin/voice/core/tianyi/TianyiDriveListingRegressionTest.kt) | 5 失败；错误数组及家庭 503/429 被当成功，短页合同得到 1 项 |
| CLOUD-05 | [CloudDriveRefreshRegressionTest.kt](../../../core/cloudDrive/src/test/kotlin/voice/core/cloudDrive/CloudDriveRefreshRegressionTest.kt) | 2 失败；空目录/audio-only 两次刷新均调用两次；失败后恢复可重试用例通过 |
| CLOUD-04 | [CloudDriveLogoutRegressionTest.kt](../../../features/cloudDrive/src/test/kotlin/voice/features/cloudDrive/CloudDriveLogoutRegressionTest.kt) | 2 失败；返回及 disposal 后等待 5 秒仍未撤销账户；不是 resolve gate 等待失败 |
| MuMu 设备 | [CloudRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/CloudRegressionDeviceTest.kt)、[CloudDeviceFixtures.kt](../../../app/src/androidTest/kotlin/voice/app/CloudDeviceFixtures.kt) | 13 个设备用例实跑：12 个业务断言失败、1 个失败后重试保护通过；包括一个未确认厂商语义的短页合同探针 |

主代理 round2 设备编译发现测试反射 helper 的 `T? → T` 编译警告。本代理已将 helper 改为 `<T : Any>` 并用 `requireNotNull(type.cast(...))` 返回，读回确认。编译警告不属于业务缺陷复现。设备源文件此后保持冻结供主代理统一构建；后续如发现编译/夹具错误，应先单列修复，不能把它计作 CLOUD 红证据。

## 隔离与证据等级

- 设备目标为 MuMu `127.0.0.1:7555`、Android 12；两个设备文件都在创建状态或发起网络之前校验目标包名为 `app.timbre.audiobook.validation`。
- 所有账号、Cookie、access token、目录与文件均为固定合成值，例如 `BDUSS=validation-only`、`COOKIE_LOGIN_USER=validation-only`、`sid=validation-only`。没有登录真实厂商，没有读取旧安装的账号、文件或 Cookie。
- 设备测试使用实际 Baidu/Tianyi/Quark provider 类。通过已有 internal 构造器的测试反射传入本地 MockWebServer 地址，没有改生产端点或增加生产测试开关。传入的 OkHttp interceptor 只允许 fixture 的 host/port；百度下载信任函数也只在测试实例中允许该 loopback 地址。
- 设备库层使用实际 `CloudDriveLibrary`、Android Keystore 与 DataStore。每个用例只创建 validation 包 noBackup 下一个随机 `cloud-validation-*` 目录；结束前先结束 DataStore scope，验证目录确属该 noBackup 根后才删除本用例目录。
- CLOUD-04 设备侧还使用实际 `CloudDriveSettingsViewModel` 和独立 Navigator，在 Android Main 线程调用退出及 back/stop。它证明真实模型取消链，不等于已经用坐标自动化走完完整设置屏，也不等于验证 CookieManager 或厂商远程注销。
- 模块级 CLOUD-01/02/03 为实际 provider + 受控 HTTP；CLOUD-04/05 为实际 Library/VM + 可控 provider 替身。设备测试进一步将 04/05 接到实际 Quark provider，避免把纯替身测试写成厂商协议验证。
- 本轮不验证真实登录页、WebAuth 重定向、扫码/验证码、真实账号鉴权、厂商当前分页规范、真实 CDN 签名有效期或播放音频。这些限制必须随每项运行结果保留。

设备用例在断言前将观察结果写入 validation 包的 `files/audit-evidence/CLOUD-xx-<scenario>-<cloudRunLabel>.json`，同时输出 `CloudValidation` 日志。主代理可传 `cloudRunLabel=baseline-roundN` 或 `fixed-roundN`。JSON 包含包名、受控后端标识、请求路径、返回条目/索引、请求次数或撤销状态；不记录 Cookie/Authorization。旧 APK 与测试 APK 的 SHA、设备 runner 结果及这些 JSON 应一起归档，之后再运行修复版。当前 Gradle XML 会被重跑覆盖，不能只保留 build 目录中的最后结果。

## CLOUD-01：百度稳定身份与旧路径复用

受控服务状态先为 `fs_id=100 → /Books/old`，列举根目录把路径写入实际 provider 缓存；根目录还包含 `fs_id=888 → /Books/old.mp3`。切换服务状态后，100/888 的元数据分别指向 `/Books/renamed`、`/Books/renamed.mp3`，而旧路径仍能成功返回替代对象。Dispatcher 根据 URL 与参数分发，修复后多查询元数据不会读错固定响应队列。

三个用例：

1. `folderIdentitySurvivesReuseOfItsCachedPath` / 设备 `CLOUD01_reusedPathCannotChangeFolderIdentity`。`api/filemetas?fsids=[100]` 返回 100 的新路径；旧 `api/list?dir=/Books/old` 返回文件 222，新的路径返回文件 111。成功标准是列举 111，且 `cloud://` 的 account/folder 身份不变。旧实现已实跑得到 222。
2. `downloadFallbackRevalidatesPathAfterSigningFailure` / 设备 `CLOUD01_downloadFallbackUsesFreshIdentityPath`。`dlink=1` 返回业务错误 9019，`dlink=0` 返回 888 的新路径；两个 PCS 路径都可返回合法的 206 探测响应。成功标准是实际请求 path 为 `/Books/renamed.mp3`。旧实现已实跑请求 `/Books/old.mp3`。
3. `missingFileCannotDownloadReplacementAtItsCachedPath` / 设备对应 missing-file 用例。元数据返回 `errno=-9`，旧 PCS 路径仍成功。成功标准是明确失败且不向旧路径发下载请求。旧实现已实跑返回成功 stream。

使用的列表/元数据 envelope 均为当前生产解析器支持的 `errno=0 + list/info`，字段包含 numeric fs_id、server_filename、isdir、path、size 与 server_mtime。这里验证身份绑定，不宣称真实百度一定在所有重命名方式下保留相同 ID；受控状态描述的是服务已给出“同一 ID 的新位置”时客户端仍使用旧位置的可行动分支。

修复方向：目录按稳定 ID 获取当前路径；下载签名错误时不能把缓存路径当作身份凭据，应重新取得可验证元数据，查不到对象就失败。保留鉴权异常、可信下载域、重定向限制和 Cookie 合并。现有“缓存命中不查询元数据”的测试会需要围绕新的正确行为调整，不得通过删除身份断言使测试变绿。

## CLOUD-02：天翼错误数组与短页合同

确定性主用例使用 HTTP 200 的以下两类响应：

```json
{"res_code":0,"fileListAO":{"count":1,"folderList":{},"fileList":[]}}
```

```json
{"res_code":0,"fileListAO":{"count":1,"folderList":[],"fileList":"broken"}}
```

模块级测试要求非 retryable `CloudDriveRequestException`。设备侧先用正常 `folderList=[{"id":"777","name":"CLOUD02-child"}]` 建立映射子目录索引，再返回错误类型，记录异常与前后索引。成功标准是拒绝错误类型、缓存孩子仍在。旧实现模块级两个用例均返回成功；MuMu 两例也在“应拒绝损坏列表”的断言失败。

对缺失字段和 JSON null 不盲目等同损坏：当前没有真实厂商抓包证明它们是否表示空列表。修复应至少拒绝“字段已出现且非 null、但类型不是数组”的值，允许省略/null 的规则要有协议依据，不能把此处两个明确错误类型推导为所有缺字段都必须失败。

短页附加探针使用一个明确的合成服务合同：第一页只有 1 个文件却广告 count=101，第二页可提供 100 个不同文件。oracle 接受“继续取得 101 项”或“明确拒绝不完整响应”，不接受成功返回 1 项。旧实现已经在该夹具下返回 1 项。但 **count=总数、是否含文件夹、短页是否一定结束等厂商语义尚未确认**；现有仓库还存在 count=0、folderList 含 1 项的测试夹具，不能拿它或新夹具当厂商事实。该用例必须在矩阵中标作受控合同探针；在拿到可靠协议合同前，不据其盲目加入会拒绝真实合法列表的总数约束，也不宣称真实厂商分页已端到端验证。

## CLOUD-03：家庭空间故障保留索引

先通过真实 Tianyi provider 正常取得合成 `sessionKey` 和 accessToken，家庭枚举返回 `family:7788`；再浏览家庭目录，使 `family:7788:111` 进入真实 Library 的缓存索引。设备测试以 root 映射为起点记录完整树。

随后只让 `/open/family/manage/getFamilyList.action` 返回 503 或 429，其他路由仍正常。模块级 `familyServerFailureCannotBecomeSuccessfulPersonalOnlyRoot` 和 `familyRateLimitCannotBecomeSuccessfulPersonalOnlyRoot` 要求异常向上传递；设备调用 `refreshMappedFolders(force=true)`，利用库层已有失败保留缓存逻辑，要求前后索引相同。

旧模块级实现对两种状态均返回成功 Listing；MuMu 实跑前后索引均由 `[root, -11, family:7788, family:7788:111]` 缩为 `[root, -11]`。修复应让故障不再变成完整成功结果，保留当前 429 不主动重试、503 可重试的分类；真正成功且无家庭空间的空数组仍是有效结果。

## CLOUD-04：已接受注销跨页面取消

模块级用可控 resolve gate 持有真实 Library 的供应商锁；设备用真实 Quark provider 的 `file/download` 请求到达本地服务作为 gate 进入信号。服务只延迟该响应，响应放行后返回通过生产域验证的合成 download_url，**不访问该 URL**。

确定性顺序为：登录合成账号 → 启动解析 → 等待实际下载 API 请求到达/库层 resolve gate → Main 线程调用设置模型 logout → 紧接着 back 或 stop → 放行解析 → 等待账号 Flow 撤销，最大 5 秒 → 再次解析相同 URI，要求 AuthenticationException。

没有使用固定 sleep 猜测竞态窗口。gate 有上限并在 finally 放行；不把 gate 超时当注销失败。旧模块级两例均在 gate 完成后因账户一直未撤销而断言失败。设备将同时记录 `revoked`、`laterResolveSucceeded` 与异常类别，区分“页面回调被抑制”和“凭据确实持久撤销”。

修复方向是保证用户已接受的本地凭据撤销不会被页面 stop/back 取消，普通浏览/登录的可取消语义保留。提交不得用旧 Cookie 重新激活注销账户；继续验证已存在的切换账户、Cookie CAS 与缓存清理保护。不要把新测试变更为“取消后允许继续登录”。

## CLOUD-05：空目录与纯音频目录节流

设备使用真实 Quark provider 的 `file/sort`；登录探测 `_size=1` 不计业务列表次数，映射刷新 `_size=100` 才计数。两种服务结果为完整成功空列表，以及仅含一个 `file=true` 的 01.mp3，metadata._total 分别为 0/1。

连续执行普通刷新两次，再执行 force=true：成功标准为次数 1、1、2。旧模块级两个分支都在第二次得到次数 2。设备先记录全部三个计数，再断言，便于旧/新 APK 直接比较。

另外保留一条正向保护：首次列表 503、第二次成功时必须立即发第二个请求，不能把失败写成成功刷新时间而长期阻止恢复。该模块级用例已经通过。修复要区分“尚未成功索引”与“成功且没有子目录”，同时保留强制刷新和失败可重试语义。

## 运行入口与完成条件

下列是交给主代理的过滤入口，本代理未执行：

```text
:core:baidu:testDebugUnitTest --tests voice.core.baidu.BaiduDriveIdentityRegressionTest
:core:tianyi:testDebugUnitTest --tests voice.core.tianyi.TianyiDriveListingRegressionTest
:core:cloudDrive:testDebugUnitTest --tests voice.core.cloudDrive.CloudDriveRefreshRegressionTest
:features:cloudDrive:testDebugUnitTest --tests voice.features.cloudDrive.CloudDriveLogoutRegressionTest
```

设备类为 `voice.app.CloudRegressionDeviceTest`，可按 `#CLOUD01_...` 等具体方法过滤；自定义参数为 `cloudRunLabel`。APK 安装、runner 组件确认、ADB 串号、test APK 和 target APK SHA、日志/JSON 拉取及运行顺序均由主代理独占管理。这里不假定未检查的 runner 组件名称，也不运行旧 `.device-validation` 脚本。

主代理已授权并接收本批修复。当前补丁与冻结的 `workspace-baseline.zip` 逐行比较，见 [cloud-fixes.patch](cloud-fixes.patch)，SHA-256 为 `fd81f97c07b79c1e82b91a41bd57114de5ee79d75159d1036e1334631bd33049`。因为相关云盘模块是用户已有的未跟踪文件，普通 `git diff` 不能反映差异，不能据空输出声称没有修改。

| 生产文件 | 本批行为变更 | 相对冻结源码增/删 |
|---|---|---|
| [BaiduDriveProvider.kt](../../../core/baidu/src/main/kotlin/voice/core/baidu/BaiduDriveProvider.kt) | 删除作为身份凭据的路径缓存；目录与签名失败回退均查新元数据；要求唯一返回对象的 fs_id 与请求一致 | +9/-39 |
| [TianyiDriveProvider.kt](../../../core/tianyi/src/main/kotlin/voice/core/tianyi/TianyiDriveProvider.kt) | 显式非数组列表字段拒绝；省略/null 兼容保留；家庭枚举故障向上传递 | +10/-11 |
| [CloudDriveLibrary.kt](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt) | 删除因没有子目录而绕过 TTL 的两行，以已有成功时间戳为完成标记；不新增持久空孩子记录 | +0/-2 |
| [CloudDriveSettingsViewModel.kt](../../../features/cloudDrive/src/main/kotlin/voice/features/cloudDrive/CloudDriveSettingsViewModel.kt) | logout 不交给 stop 取消；generation 继续抑制离开后的状态写入；browse 仍可取消 | +4/-3 |

另更新三个既有测试文件：[BaiduDriveProviderTest.kt](../../../core/baidu/src/test/kotlin/voice/core/baidu/BaiduDriveProviderTest.kt) 将旧缓存优化断言改为新身份保证，并新增错误 fs_id 拒绝；[TianyiDriveProviderTest.kt](../../../core/tianyi/src/test/kotlin/voice/core/tianyi/TianyiDriveProviderTest.kt) 新增成功空家庭、null/缺省数组兼容；[CloudDriveSessionViewModelTest.kt](../../../features/cloudDrive/src/test/kotlin/voice/features/cloudDrive/CloudDriveSessionViewModelTest.kt) 新增尚未调度的注销仍完成、浏览仍可取消。合计新增五个边界保护，尚待主代理运行。回归应包含以上三个既有类、四个专项模块类及设备原 13 项；两个 count 探针必须独立标为厂商合同待确认。

主代理统一模块回归仍需覆盖已有账户切换、Cookie 更新、分页错误、范围请求、稳定身份、取消导航和章节进度等保护。完成记录必须分别填写：模块级实跑、Android 真实类受控实跑、尚未验证的厂商端到端范围；不能把其中一种证据替代另两种。当前仅将已经读回的 round4 设备子集记为通过，尚未收到修复版模块全测/五个新增边界测试结果。

DATA-02 的仓库原子更新由 data 代理拥有。已读回其新接口 `public suspend fun update(id: BookId, persist: Boolean = true, transform: (BookContent) -> BookContent): BookContent?` 及 `getOrPut(id: BookId, defaultValue: () -> BookContent): BookContent` 成员。data 说明读取/转换/DAO/缓存共锁，缺失更新返回 null，禁止改变 ID，DAO 成功后才发布缓存；接口刚落地，尚待统一编译。

本批 CLOUD-01～05 未依赖该新 API。[CloudDrivePlayback.kt](../../../core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDrivePlayback.kt) 已与冻结 ZIP 校验一致。待主代理协调调用方集成后，仅在该云盘调用方改为原子 metadata 变换：latest.currentChapter 有效时只改 name/isActive/chapters，保留当前章节、进度及其他最新字段，不提前提交此次选择的 seek；缺失记录使用同锁 getOrPut，不采用 `update(...) ?: put(...)`。不编辑 data 或 playback 模块。
