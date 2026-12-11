# Round8 目录迟到结果、服务销毁与扩展中断恢复设备补测：#118–125

本阶段在MuMu Android12/API32的隔离验证包上实际执行三组设备回归，未使用物理手机或真实账户。全部结果绑定[#118归档包](<../../../.device-validation/review-fixes-20261207/round8-validation-118-artifacts.json>)，app SHA256 `6b0893cda1dee1f1b55a456986d682c8159468d1582e467cecea8e1b355591b9`、test SHA256 `efb69e71ab270cec4bc5c1ee635d7926002653d17032de7fc56168322aa80a4d`，同签名并由实际DEX定义、安装后哈希及`voice.app.VoiceJUnitRunner`核验。

#118以[1136项输入](<../../../.device-validation/review-fixes-20261207/round8-ui05-active-build-118-source-inputs.json>)构建，[原始命令](<../../../.device-validation/review-fixes-20261207/logs/round8-ui05-active-build-118.json>)exit0，事后[输入核验](<../../../.device-validation/review-fixes-20261207/round8-ui05-active-build-118-source-verification.json>)changed/added/removed全空。[与#98的精确差异](<../../../.device-validation/review-fixes-20261207/logs/round8-ui05-active-118/source-delta.json>)仅四个WebDAV UI测试文件、`CoverExtractor`的`use`修复及该修复的宿主取消单测；[安装记录](<../../../.device-validation/review-fixes-20261207/logs/round8-validation-118-install.json>)保存安装前#98身份、签名输出、实际安装哈希与runner。

## 目录迟到结果：#119/#120

[#119浏览8/8](<../../../.device-validation/review-fixes-20261207/logs/round8-ui05-browse-device-119.txt>)与[#120目录选择器10/10](<../../../.device-validation/review-fixes-20261207/logs/round8-ui05-folder-device-120.txt>)均由真实Compose Screen→VM→Library→Client、独立DataStore/Keystore、loopback HTTP与真实Room组成。[独立归档审查](<../../../.device-validation/review-fixes-20261207/logs/round8-ui05-active-118/evidence-review.json>)核对原始runner、18个新UUID、18份业务JSON、36份生命周期报告、tar成员差集及持久server/target读回。

四个新增active-old探针（浏览2、目录2，分别207与500）按以下顺序执行：旧HTTP请求真实挂起且Job active → 测试反射仅清除VM的`loadJob`取消引用（旧Job仍归原scope）→ 真实up完成父成功 → 确认旧Job仍active且门未释放 → 释放旧响应 → 旧Job正常完成、独立completion回调已执行且cause为真正的null → 父root-current、无error、无obsolete、target零更新。

这属于**测试干预下未取消旧请求经真实调用链正常完成所支持的代次保护推断**：不是直接VM catch观测，也不是“已取消请求仍交付结果”的证据；服务端dispatcher返回从不计为VM收到。原有主动取消用例继续保留`deliveredStaleResultVerified=false`限制。

## 真实服务销毁：PB01

`PlaybackTeardownRegressionDeviceTest`此前从未在设备执行。[#122](<../../../.device-validation/review-fixes-20261207/logs/round8-pb01-teardown-device-122.txt>)首次执行该真实方法并PASS；[#123](<../../../.device-validation/review-fixes-20261207/logs/round8-pb01-teardown-stages-123-stages.txt>)重跑同一方法并采集分阶段logcat：真实播放→暂停→释放唯一测试controller→框架接受`stopService`→独立只读SQLite观察到活动条目提交→50ms Main心跳`responsive=true`→`serviceRunning=false`→`DESTROY_COMPLETED`，未出现`MAIN_STALLED_AFTER_SQLITE_COMMIT`分支。

仅单次真实服务销毁窗口，不代表完整应用导航、重复压力或物理机验证。

## 扩展中断恢复：EXT02
[健康控制](<../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-9e61465a-345c-47a5-91f5-f91fb11799c8/controller.json>)在同一冻结APK上提交健康v2并写入checkpoint，再于新仪器进程重开核对；[真实中断](<../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-72234599-0918-4159-8754-a6053cfbe7b0/controller.json>)在checkpoint验证后由外部`am force-stop`终止仪器进程，确认旧进程消失、先导出证据再启动新进程；重开后registry、磁盘与新Android QuickJS均为已提交的v1（1.0.0），checkpoint hash与恢复报告绑定。被强停的等待方法`passed=false`，**不计为通过**。

只覆盖两次rename后、v2 registry提交前这一窗口；断电、多进程、恢复自身再次kill及提交后清理故障仍只有宿主或未覆盖证据。

## 清理与范围

#121另删除`CoverExtractor`私有`retrieveMetadata`的不可空回退，依据实际Media3 1.10.1 `NonNullApi`/`STRICT` javap证据，`core:scanner` fresh139/139、27 suite；详见[Round12清理审查](cleanup-reference-audit-round12.md)。该清理不在#118已安装包内，不能把上述设备结果绑定到它。

## 睡眠定时器集成：首次设备执行

`SleepTimerIntegrationTest`此前从未在设备执行。[#129](<../../../.device-validation/review-fixes-20261207/logs/round8-sleeptimer-integration-129.txt>)首次运行2项：`testWithTimedMode`通过，`testWithEndOfChapterMode`以`UncompletedCoroutinesError: After waiting for 1m, the test body did not run to completion`失败。

该失败只证明测试体未在`runTest`默认1分钟超时内结束；测试体等待真实播放/位置状态，但本轮**没有取得等待停在哪一行的证据**，因此根因未确定，既不能认定产品章尾休眠缺陷，也不能宣称测试本身有缺陷。失败按原样保留，未修改oracle、未缩短章节、未改用虚拟时间换绿，SV各项不因此关闭。

94项状态未因此整批升级：SHUI-03的#113 `expected2/actual5`根因仍未决，CLOUD-02厂商分页合同仍未确认，完整应用导航、TalkBack、真实CDN与物理机证据继续缺失。
