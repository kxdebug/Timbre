# EXT-01–04 基线复现与修复交接

状态：**四项均已由主代理在 Android 12/MuMu 的隔离 validation 包中复现；修复后同一设备测试类 11/11 通过。** 本接替代理已核读 round4 汇总及原始 runner 输出，没有自行运行 Gradle 或 ADB。EXT02 的进程终止/断电恢复、新增 JVM Cookie 边界及 Robolectric 回归结果仍不能由这 11 项设备测试推定。

## 已有运行证据

主代理保存的 [round3 汇总](../../../.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.summary.json) 与 [原始输出](../../../.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.txt) 显示，`voice.app.ExtensionRegressionDeviceTest` 实际执行 **11 项，7 项失败、4 项正控制通过**：

| 发现 | 真实 Android 组件观测 | 证据边界 |
| --- | --- | --- |
| EXT-01 | 33 MiB 单目录负载及 9×4 MiB 总目录负载均被真实 JdrArchive 接受，拒绝断言失败；空目录正常安装并执行 QuickJS | 有限合成 ZIP、真实 parse/install 路径；未制造 OOM 或 UI ANR |
| EXT-02 | 同 UID 确认 datastore 目录写入拒绝后，更新抛出实际 I/O 失败；注册仍为 v1，但执行缺失的 old.js 出现 ENOENT | 真实 DataStore 文件系统失败及新 Provider 加载；没有进程 kill/重启恢复证据 |
| EXT-03 | 原始正文的显式 text/plain、自定义混合大小写类型经真实 Android QuickJS 发出后，接收端均返回 415 | 设备回环真实 OkHttp 网络；JSON/form/未声明 raw 类型正控制通过 |
| EXT-04 | 两条 Cookie 及含 Expires 的独立 Cookie 响应经桥接后，真实 QuickJS 的既有分号消费者访问 protected 得到 401 | 单 Cookie 认证正控制通过；合成令牌，无真实账户 |

主代理另报告 JVM 定向基线为 **9 项，6 项失败**：ZIP 两项、Content-Type 两项、Cookie 两项。EXT02 的 Robolectric 测试明确使用提交失败的内存 DataStore 模型，不能替代上述真实 Android 文件系统证据。

## 修复后设备结果

接替代理核读 [round4 汇总](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.summary.json#L279-L354) 与 [原始输出](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.txt#L527-L681)：同一 `voice.app.ExtensionRegressionDeviceTest` **11 项全部通过**。原 7 项红测试及 4 项正控制均保留，未替换成宽松断言。

| 发现 | 修复后组件断言 | 项数 |
| --- | --- | --- |
| EXT-01 | 单目录/累计目录负载由真实 parser 与 installer 拒绝；空目录包仍可执行 QuickJS | 3/3 PASS |
| EXT-02 | 真实 DataStore 写入拒绝后，registry 逐字节不变、v1 仍可由 Provider 执行；正常升级执行 v2 | 2/2 PASS |
| EXT-03 | text/plain、混合大小写自定义 Content-Type 在 Android QuickJS/设备回环接收端得到 200；JSON/form/raw 默认正控制通过 | 3/3 PASS |
| EXT-04 | 单 Cookie、第二条 session Cookie、含 Expires 逗号的 Cookie 均经原分号消费者认证成功；新增原始 `setCookies` 数组逐条相等检查通过 | 3/3 PASS |

该次统一 runner 共 50 项、5 项失败；失败属于其他分区，不能将整轮称为全绿。本文结论仅限 EXT 类的 11 项组件回归，不包括应用导航 UI E2E。**新增 4 项 JVM Cookie 边界及 EXT02 两项 Robolectric 模型测试尚待主代理返回对应结果；进程终止/断电恢复仍 pending。**

## 已就绪补丁

- [JdrArchive.kt](../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/JdrArchive.kt)：目录条目先读一个字节；非空即拒绝，避免 `nextEntry` 排空超额负载。合法空目录保留。
- [ExtensionManager.kt](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt)：备份文件保留到注册表提交成功；异常时回滚目录。文件切换到提交/回滚采用 NonCancellable 边界，避免普通取消在注册表已经提交后反向回滚磁盘。
- [SandboxHttp.kt](../../../core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt)：原始 body 按大小写无关的最后一个显式 Content-Type 构建 RequestBody，未声明时保留默认值。JSON/form 默认分支不变。

EXT02 的**进程终止、断电以及重启恢复协议仍为 pending**；本次最小回滚补丁不能据异常故障回归就宣称覆盖这些窗口。

## Cookie 兼容契约

`OkHttpSandboxHttp.request()` 的响应 JSON 新增 `setCookies: string[]`，逐条保留服务端原始 Cookie 行，包括 Expires、Path、未知属性及空/畸形行。`headers` 保持字符串映射，但其 `set-cookie` 标量变为通过 **OkHttp Cookie.parse** 从各行提取的真实 `name=value`，以 `; ` 连接；不可解析行不会产生可认证的 cookie pair，也不会抹掉其他有效行。需要属性或精确边界的脚本使用 `setCookies`，不应继续把标量视为通用原始响应头。

生产 [prelude.js](../../../core/extension-engine/src/main/resources/voice/core/extension/engine/prelude.js) 的 http.get/post 已直接 JSON.parse 桥接响应，无须改其调用接口。项目 JS 源码中只查到 [tingyoufm.js 的 session 提取](../../../core/extension-engine/src/test/resources/voicesamples/tingyoufm.js#L188-L198) 读取响应 headers；它只取 cookie pair，没有读取 Cookie 属性。本轮没有修改该样例或设备红用例中的分号消费者。

补充了 Path=`/session`、同名 `session` 扩展属性、Expires、空/畸形行与有效行共存、仅畸形属性不能伪造 session 的 JVM 回归检查。独立原始值数组逐项相等断言加在既有认证断言之后，没有放宽基线失败条件。

## 主代理执行过滤

```powershell
.\gradlew.bat :core:extension-engine:test --tests voice.core.extension.engine.JdrDirectoryBudgetRegressionTest --tests voice.core.extension.engine.SandboxHttpWireRegressionTest --offline --console=plain
.\gradlew.bat :core:extension:testDebugUnitTest --tests voice.core.extension.ExtensionInstallCommitRegressionTest --offline --console=plain
```

设备过滤类为 `voice.app.ExtensionRegressionDeviceTest`。JVM engine 当前合计 13 项（原 9 项加 4 项 Cookie 边界），EXT02 模型 2 项，设备仍为 11 项。设备证据写入 validation 包自身 `files/audit-evidence/extension/<case>/`；所有临时应用数据都在已断言包名后的独立 case 目录，用户原包数据不在测试路径内。
