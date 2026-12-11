# Round14 补充：真实账号探针与 CLOUD-02 多页取证

本轮在 MuMu 的隔离验证包 `app.timbre.audiobook.validation` 上，使用**用户本人已登录的真实天翼账号**（证据中打码为 `189****6830`）做了真实厂商接口取证。所有探针只做列表读取；多页实验的建目录授权来自用户明确答复。

## 真实账号列表链路已打通

新增 [Cloud02RealListingProbeDeviceTest](<../../../app/src/androidTest/kotlin/voice/app/Cloud02RealListingProbeDeviceTest.kt>)，经生产 `CloudDriveLibrary` 解密 cookie 后调用真实 provider，[设备运行](<../../../.device-validation/review-fixes-20261207/logs/round8-cloud02-walk-172.txt>)通过：

- 根目录 2 项：个人文件（`-11`）、家庭共享
- 个人文件 10 项、家庭共享 9 项
- 注册 provider：baidu / quark / tianyi
- 广度遍历 12 个目录，最大目录 67 项

这证明此前只有 MockWebServer 合成短页的 CLOUD-02，现在有了真实账号链路证据。但**最大目录 67 < 生产 PAGE_SIZE 100**，所以仍未观察到跨页，`fileListAO.count` 的多页语义依旧未确认。生产 `listPaged` 也确实不读 `count`，只用 `pageItems < PAGE_SIZE` 收尾。

## 多页取证：四次尝试均失败，账号未被改动

用户授权创建 105 个空文件夹。新增 [Cloud02MultiPageProbeDeviceTest](<../../../app/src/androidTest/kotlin/voice/app/Cloud02MultiPageProbeDeviceTest.kt>)，含创建、原始分页读取、删除与清理断言。四次运行全部**没有创建任何文件夹**：

| 批次 | 结果 |
|---|---|
| #175 | `createFolder` 缺签名 → `InvalidArgument: date/signature is null` |
| #178 | 补 `Sign-Type/Timestamp/Signature` 后 → `no access token` |
| #181 | `getUserBriefInfo` 也返回 `date/signature is null` |
| #184 | 用解密 cookie 直接调 `listFiles` → `400 date/signature is null` |

每次运行的落盘证据都记录 `created=0`、`leftover=0`、`baselineAfter=10`。全部尝试结束后又用 #185 独立复跑 browse 复核：个人文件仍 10 项、根仍 2 项、最大目录仍 67 项，**账号状态与尝试前一致**。

由此得到一条真实的协议事实：该账号当前对 `api.cloud.189.cn` 的这些端点要求 `date/signature`，而探针手写的签名未被接受；生产 `requestJson` 不带这些头却能通过 `browse()` 成功，说明生产路径另有生效机制（可能依赖 `Session` 的 cookie 合并/刷新与已缓存 accessToken），本轮未定位。

## 结论与限制

- CLOUD-02 的厂商 `count` 多页语义**仍未确认**，状态保持 `fixed_array_device_regression_protocol_probe_unconfirmed`。
- 本轮**未对用户云端数据做任何写入**，未上传、移动或删除任何用户文件。
- 证据中账号已打码，cookie 未落盘、未写入任何证据文件。
- 四次失败尝试按原样登记，不作为通过；未修改测试 oracle 去迁就失败。
- 仍需：定位生产签名机制与手写签名的差异，或由一个 >100 项的真实目录/厂商文档确认 `count` 语义。
