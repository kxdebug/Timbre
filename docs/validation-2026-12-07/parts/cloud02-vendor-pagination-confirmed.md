# CLOUD-02 厂商分页合同：真实 366 项目录的决定性证据

用户在自己的真实天翼账号上传了一个 366 个文件的目录（路径：全部文件 > yousheng > 岩中花述 > 我们都是坏孩子，`folderId=423193290757323286`）。这解决了此前一直无法确认的厂商分页合同问题。

## 取证方法

新增 [Cloud02RawPageProbeDeviceTest](<../../../app/src/androidTest/kotlin/voice/app/Cloud02RawPageProbeDeviceTest.kt>)，在**生产 `TianyiDriveProvider`** 的 OkHttp 客户端上挂拦截器，对每个 `listFiles.action` 响应用 `peekBody` 抓取原始 JSON，再与生产 `list()` 返回的条目数对照。

这比手写请求更可靠：此前四次手写签名探针全部失败（`date/signature is null`），而拦截器直接复用生产路径，不涉及自行实现签名。

## 决定性数据

同一目录四页的原始响应（[完整证据](<../../../.device-validation/review-fixes-20261207/logs/round8-cloud02-raw-195-evidence.txt>)）：

| 页 | `fileListAO.count` | folderList | fileList | 本页条目 |
|---|---|---|---|---|
| 1 | **366** | 0 | 100 | 100 |
| 2 | **366** | 0 | 100 | 100 |
| 3 | **366** | 0 | 100 | 100 |
| 4 | **366** | 0 | 66 | 66 |

- 每页 `count` 恒为 **366**，等于该目录的**总条目数**，不是本页条数。
- 生产 `listPaged` 按 `pageItems < PAGE_SIZE` 收尾，共翻 4 页，`provider.list()` 返回 **366 项**。
- 遍历记录：`folder=423193290757323286 entries=366`、`largestFolder=423193290757323286 size=366 pageSize=100 multiPage=true`。

## 结论

1. **厂商 `count` = 目录总数**，在各页重复出现。
2. **生产分页实现与厂商合同一致**：既不把短页误当结束，也不因 `count` 存在而提前终止，4 页全部取回。
3. 此前 `fixed_array_device_regression_protocol_probe_unconfirmed` 状态中"分页合同探针未确认"的部分**不再成立**，状态更新为 `fixed_array_device_regression_vendor_pagination_confirmed_full_chain_pending`。

## 限制

- 仅个人空间该目录；**家庭空间分页未验证**。
- 未做完整 UI 导航（未从书架点击进入该目录并播放）。
- 厂商改版后合同可能变化，本证据绑定当前账号与当前接口版本。
- 只读列表，未上传/移动/删除任何云端数据。
- 因此仍不宣称 CLOUD-02 完整闭环。
