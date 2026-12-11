# Round13：删除 WebDAV 重试失败的重复 throw

本次清理仅删除 [WebDavClient.kt](<../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt>) 中 `propfind` 重试分支 `getOrElse` 内的一行：

```kotlin
if (retryError is CancellationException) throw retryError
```

保留无条件 `throw retryError` 与整个 `getOrElse`，未改 public/private 签名、未拆方法、未删除仍被他处使用的 `CancellationException` import。

依据是 [Round10 候选 C10-1](cleanup-reference-audit-round10.md)：`propfindOnce` 自身先重新抛出取消、其他异常才装入 `Result.failure`；即便未来 `Result.failure` 携带取消，紧接的无条件 throw 仍抛同一对象，不会转为成功、不新增网络重试。两个分支终结行为相同，因此前者是冗余判断。修改只涉及函数体内一条类型判断，不删除或改名任何符号，隐式调用方仍进入同一方法并得到相同异常。

相对初始 ZIP，该文件的差异还包含备份列举、摘要认证与取消登记等其他已审查修复，不能整体归为本次清理；本次只移除这一行重复判断。

#131 以 `--rerun-tasks` 强制重跑 `:core:webdav:testDebugUnitTest`：[原始日志](<../../../.device-validation/review-fixes-20261207/logs/round8-webdav-retry-cleanup-131.log>)exit0，59个任务全部实际执行，[XML汇总](<../../../.device-validation/review-fixes-20261207/logs/round8-webdav-retry-cleanup-131-junit/summary.json>)为 **210/210**、failure/error 均0。

这属于宿主模块回归，不新增设备、真实厂商服务器或完整链证据；也不证明任意外部反射入口不存在。

Round10 的另一候选 C9-1（`backupFileName` 恒 true 的 `existing` 参数）**在本次之前已实施**：初始 ZIP 中该调用为 `backupFileName(label, existing = true)`、条件为 `existing && legacyLabel != null`，当前已删除该参数与条件；这一改动已包含在 [post73 全量非测试差异审查](baseline-diff-audit-round8-post73.md)的逐文件清单第97项（WebDavBackupService，6 hunk，结论为"legacy标签helper只删恒true参数保行为"）。因此 C9-1 不是待实施候选；本轮 #131 的 210/210 是当前工作区（含该改动）上 WebDAV 模块的强制重跑，可视为其宿主回归补充，但仍未新增非空标签矩阵的专门用例。
