# PB08 配置 DAV 取消独立固定点

状态：**transport 源码 READY/FREEZE；尚无本固定点编译、主机测试或修后设备结果。** Gradle、APK 和 ADB 由 lead 独占。本固定点独立于 BSH-02；BSH-02 Store/API/Room/设备断言继续冻结。

## 已确认设备红测

已亲读 [round5 仪器原始输出](../../../.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.txt#L748) 与 [逐项摘要](../../../.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.summary.json)：配置 DAV 两项均实际执行、均失败，runner 完整结束且没有进程崩溃。lead 标识该批为 fixed629 app + fd907 仪器；精确 APK 哈希以其总归档为准。

- [响应头失败](../../../.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.txt#L799)：`configuredDavAuth=true`、`releaseCount=1`、`workerStopped=false`、`cancelReturned=true`、`elapsedMs=1500`、`receivedBytes=0`。取消已返回，但在服务器 gate 保持关闭时 worker 未退出。
- [正文失败](../../../.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.txt#L760)：原测试第 93 行 `assertNull(cancelFailure)` 收到 `IllegalStateException: Unbalanced enter/exit`。该首批归档只有异常类型和消息，当时不足以断言内部原因；后续已导出完整真实栈，见下文“内部栈诊断”。

[原两项设备测试](../../../app/src/androidTest/kotlin/voice/app/PrefetchDavCancellationDeviceTest.kt) 未修改。其同 origin server 注册、resolver 非空、真实 GET 精确 Basic 认证及 server gate 前置保留；响应头完全不发送，正文只发 8192 长度头和 1024 字节前缀。worker 最多等 1500ms，再等取消返回最多 100ms，oracle 前 gate count 必须为 1，finally 才释放 gate。正文 readStarted 在下一次 read 调用前置位，仅证明消费前缀后的操作未完成，不证明线程栈已进入阻塞 read。该测试证明 transport + wrapper 组件，不扩展为整个 Scheduler 设置链。

## 生产修改

[WebDavDataSource](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt) 保持原五参构造和 Factory API；未改 playback 拥有的 wrapper/Scheduler。

1. 每次 open 独立持有 Transfer。Call 在 execute 之前登记，登记与 closed 检查使用同一短状态锁；execute、skip、取消和响应释放不持该状态锁。
2. close 在短锁内将该 Transfer 标记关闭并唯一领取资源；锁外先 `Call.cancel()`，因此等待响应头时也有活动请求可取消。
3. 已发布正文的 read 与 response.close 使用每 Transfer 的 readLock 串行化。cancel 不取得该锁，先唤醒阻塞网络读取，再等待 read 退出并只关闭 response 一次；不再依次关闭 input 与 response。
4. response 在校验和必要的 200 prefix skip 完成前归 opening worker 独占，未发布时在其 finally 释放。closed 检查与发布在同一状态锁中，关闭后到达的响应不能重新发布。失败清理与取消只操作所属 Transfer。
5. 保留 WD-T05 的 Content-Range 校验、合法 206 长度规则及忽略 Range 的 200 prefix skip。已直接读取修前 r5f 副本与当前实现，验证该校验函数及常量内容未改。鉴权、重定向、缓存和 Factory 构造合同均沿用既有实现。

该修改不为未配置 DAV 的 DefaultHttpDataSource 分支新增取消能力承诺，也不宣称与 open 开始之前发生的外部取消形成跨层原子操作。

## 新增主机回归

[WebDavCancellationRegressionTest](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavCancellationRegressionTest.kt) 三项使用真实配置 resolver/OkHttp 和独立 loopback ServerSocket gate：

- 响应头未发时 close 中止 open，gate 不释放；随后同一 DataSource 可重新 open 并完整读取正常响应。
- 消费正文前缀后，两条 close 线程各重复四次，与 worker finally 的 close 并发，要求无 close 异常、worker 以 IOException 结束且 gate 仍关闭。
- 服务器忽略非零 Range、prefix 不足以完成 seek 时关闭，要求未发布响应的 open 中止，uri/headers 不被晚发布。

主机 oracle 仍要求 worker/close 在 1500ms + 100ms 窗口结束；不是通过释放服务器或降低 read timeout 让测试结束。三项尚未运行。

## 内部栈诊断

经 lead 授权，仅在 [专有设备夹具](../../../app/src/androidTest/kotlin/voice/app/PrefetchDavCancellationFixtures.kt) 的反射 cancel catch 中，在原 cause 重抛前写出 `cancel-failure-stack.txt` 并 `Log.e(..., cause)`。不改请求、gate、两个测试方法或业务 oracle。

首次诊断仪器编译失败于新增 `runCatching` 的未消费返回值，属于 Werror 编译错误，未产生设备结果。lead 随后在 main 与 frozen r5f 两处补 `val _ =` 并重编。

修前 fixed629 app + 1aec843 仪器的 [第二次诊断输出](../../../.device-validation/review-fixes-20261207/logs/device-round5-fixed-dav-cancel-stack-02.txt) 已亲读：正文再次在原第 93 行出现业务红；响应头这次在夹具 resolver 非空前置失败，尚未进入取消 oracle，不能重复计为业务红。首批 51 项中的响应头有效红仍成立。

lead 导出的 [真实内部栈](../../../.device-validation/review-fixes-20261207/logs/round5-dav-cancel-cause-stack-01.txt#L3) 已完整核对。取消线程调用链为 `PrefetchDataSource.cancel → close → WebDavDataSource.close(旧177) → RealBufferedSource.inputStream.close → FixedLengthSource.close → discard/skipAll → FixedLengthSource.read → SocketSource.read → AsyncTimeout.enter`，后者抛 `Unbalanced enter/exit`。这直接说明 close 为丢弃剩余正文主动再次读取 socket，并触发 timeout 重入；不是仅凭错误消息推测的双 close。该栈没有 worker 的完整栈，不把 close 线程栈当作 worker 栈。

前置失败的来源也已复核：[共享夹具](../../../app/src/androidTest/kotlin/voice/app/WebDavDeviceFixtures.kt#L153) 先持久化自己的 origin 并启动 resolver；专有夹具随后立即改成 gate server 的新 origin。resolver 的后台 collect/解密发布与冷 snapshot 可以交错，一次 invalidate + byUri 不能保证旧 origin 缓存已更新。这是测试设置的就绪问题，不计为 transport 回归。

经 lead 追加授权，仅在专有夹具的原非空断言前增加最多 5 秒等待：当前 baseUrl 与真实解密 PASSWORD 连续两次匹配，间隔 25ms，随后保留原 `checkNotNull` 和文件持久化前置；真实 GET 精确认证、gate、两个测试方法和所有业务 oracle 均不变。新增主机夹具同步使用相同的真实配置等待。全部源码与夹具重新 READY/FREEZE，尚待本固定点编译/设备回归。

## 源码固定点与验证入口

| 文件 | SHA-256 |
|---|---|
| [WebDavDataSource](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt) | `5A0D2DED3E72477B3FAEF0CA02A3E7EAED87F925E48C615C085DC6D307D28684` |
| [新增三项主机回归](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavCancellationRegressionTest.kt) | `3618E540C0D40DC867761EEC642C2A583B60E42B22944196B913615CFED8862F` |
| [设备专有夹具](../../../app/src/androidTest/kotlin/voice/app/PrefetchDavCancellationFixtures.kt) | `32BDFD9EA64CD912C195B3D52742BA15D92D93F8D05AD8668D77D2901F93FE81` |
| [原两项设备 oracle](../../../app/src/androidTest/kotlin/voice/app/PrefetchDavCancellationDeviceTest.kt) | `4B32C4C9467A99A5144890687F6A5804613F4E05582C1412DC97BEFCE7C7E754` |

已完整读取当前生产源码与新测试，并复核生产差异。生产 `git diff --check` 无诊断。新测试是 untracked，另以 `git diff --no-index --check /dev/null <file>` 检查完整内容，无空白诊断；exit 1 仅表示存在差异，普通 diff 没有覆盖新文件。

建议 lead 先运行新增取消与既有范围回归，再执行完整 core suite：

```powershell
.\gradlew.bat :core:webdav:testDebugUnitTest --tests 'voice.core.webdav.WebDavCancellationRegressionTest' --tests 'voice.core.webdav.WebDavTransportRegressionTest' --offline --console=plain --max-workers=2
.\gradlew.bat :core:webdav:testDebugUnitTest --offline --console=plain --max-workers=2
```

设备复用未变的 `voice.app.PrefetchDavCancellationDeviceTest` 两项，目标始终断言为 `app.timbre.audiobook.validation`；修后 app 必须包含本 transport 固定点与冻结的 PrefetchDataSource。原 WD round4 已通过组件结论保留，但不能代替本取消固定点的构建、主机或设备回归。
