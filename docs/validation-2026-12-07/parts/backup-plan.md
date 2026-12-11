# BAK-01～03 MuMu 红绿回归记录

状态：**round3 为 4 个目标功能断言失败、2 个对照通过；主代理授权修复后，round4 使用同一份 round3 测试 APK 重放原六方法，6/6 全部通过。** 本代理已逐项核对原始 runner 成功状态、结构化摘要、安装 APK 哈希，并从 round3 归档读取六份原始证据 JSON。round4 的设备内证据 JSON 尚待主代理导出后独立核对；目前已验证的是同方法、同断言的设备执行结果。本代理没有执行 Gradle/ADB，原设备测试和触发器断言完整保留。原始结果见 [round3 摘要](../../../.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.summary.json) 与 [round4 摘要](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.summary.json)。

目标设备为 MuMu `127.0.0.1:7555`、Android 12；目标 applicationId 必须是 `app.timbre.audiobook.validation`。测试入口已新增为 [BackupRegressionTest.kt](../../../app/src/androidTest/kotlin/voice/app/BackupRegressionTest.kt)，只新增这个获授权文件，没有改现有 TestGraph、Runner、构建配置或其他代理文件。

## 验证层级与隔离

测试在 Android instrumentation 中使用实际生产 `WebDavBackupService`、`WebDavClient`、`WebDavCredentialResolver`、`KeystoreWebDavSecrets`、`BookRepositoryImpl`、`BookContentRepoImpl`、`ChapterRepoImpl`，依赖磁盘 Room `AppDb` 和 DataStoreFactory，不使用 mock 仓库、内存替身或 Java 删除模型。测试通过公开构造器组装每次专属的生产组件；不是对生产 AppGraph 的 UI 全链路验证，也不将该层级写成 UI 端到端实测。

每个测试通过共同入口先断言目标包名，只有 validation 包可继续。每个 case 使用 UUID 命名磁盘数据库和 `filesDir/validation-evidence/backup/<case>-<uuid>` 目录，保存测试前后行数据、失败触发器 SQL、HTTP 请求和哨兵状态；不访问正式包数据库。已保存的证据和专属数据库保留供主代理收集，不在测试结束时执行整树清理。

设备端临时 ServerSocket 绑定 `127.0.0.1` 的系统分配端口，提供真实 HTTP DAV 响应。这样无需另开宿主 HTTP 服务、假设 MuMu host alias 或使用 ADB reverse。所有实际 DELETE 仅由此受控服务执行，且只允许唯一 fixture 目录下精确匹配的备份名称；不会对正式服务、NAS 或应用普通目录发 DELETE。

新增测试复用已有 [VoiceJUnitRunner.kt](../../../app/src/androidTest/kotlin/voice/app/VoiceJUnitRunner.kt) / [TestApp.kt](../../../app/src/androidTest/kotlin/voice/app/TestApp.kt) 测试运行环境，Room 实例独立于应用自动初始化使用的正常库，避免后台扫描干扰故障注入。

## 可执行用例及旧实现的失败判据

| 方法 | 覆盖 | 受控条件 | 旧实现应出现的失败 | 修后必须满足 |
|---|---|---|---|---|
| `bak01_replacedBackupCollectionIsPreserved` | BAK-01 列表后对象替换 | 初次显示和清理前 fresh PROPFIND 返回明确普通文件、强 ETag `file-v1`；DELETE 处理时先换成同名目录 `collection-v2` 并放 child 哨兵 | 真实 DELETE 无 If-Match，服务递归删掉 child，`sentinelExists` 断言失败 | DELETE 绑定 `file-v1`，服务返回 412；child 保留，结果将名称列入 failed，禁止无条件重试 |
| `bak01_failedResourceTypeCannotAuthorizeDelete` | BAK-01 类型未知授权 | UI 初次看到普通文件；fresh PROPFIND 中目录 href 无尾斜杠，resourcetype 仅在 403 propstat，getetag 在成功 propstat | 旧解析默认 regular，DELETE 被发送、目录 child 被删 | 在 DELETE 前拒绝未知类型；child 保留，0 次 DELETE |
| `bak02_exactIdentityIsNotOverwrittenByFallback` | BAK-02 多身份占用同本地书 | 真实库只保留 A，HTTP 快照包含 A 和 Z，元数据同名/同章数/同时长；A 为15秒/1.25倍，Z为90秒/1.75倍 | A 被 Z 再次写成90秒/1.75倍、恢复计数2/2；位置断言失败 | A 保持精确条目15秒/1.25倍；仅1本成功，总计2、冲突有warning |
| `bak03_repositoryFailureLeavesEntireBookUnchanged` | BAK-03 单书半恢复 | 真实SQLite BEFORE INSERT触发器只拒绝 speed=1.25 的恢复参数提交；首次位置写仍是旧speed=1.0可成功 | 结果0/1有warning，但DAO已变为5秒/当前时间，位置流也变；整行原样断言失败 | 单书写入失败时Room整行、仓库缓存和位置流全部保持恢复前值 |
| `control_stableBackupFileCanBeDeleted` | BAK-01 正对照 | 强tag与明确regular属性保持不变 | 应通过；否则不能把红测归为已复现漏洞 | 精确备份删除成功，未选哨兵保留 |
| `control_selectedRestoreAppliesExactEntry` | BAK-02、03 正对照 | 同一快照仅选 A、无故障触发器 | 应通过；证明一般恢复和数据库连接可用 | 精确A恢复15秒/1.25倍，1/1，无warning |

### BAK-01：可重复的服务端原子时序

服务端不会用 sleep 赌竞态。在处理清理 DELETE 时、评价条件头之前，原子执行 fixture 的普通文件→同名 collection 替换；响应/条件求值使用替换后的 ETag。这个时序属于 fresh listing 完成后、DELETE 提交前的真实服务端变化，能稳定检验请求是否绑定列表对象。

受控服务精确执行 `If-Match`：缺省条件按普通 DAV 删除当前对象，匹配则允许，不匹配返回412。若请求带强旧tag，不能将412解释为网络故障后再删一次。请求日志必须同时证明2次PROPFIND（显示列表与fresh清理）和1次DELETE，不能仅凭“没有删除”判断修复成功。未知类型用例则要求0次DELETE。

与 webdav-transport 代理已协调并在 round3 红测授权后落地的生产接口：

- 其拥有的 `WebDavResource` 增加默认 `entityTag: String? = null`、`isRegularFile: Boolean = false`；只有成功2xx propstat里的显式空 DAV resourcetype能证明普通文件，缺失/失败/未知类型均不授权。
- 其拥有的 `WebDavClient.delete` 增加必需第四参 `WebDavWriteCondition.MatchingEntityTag`，发送 `If-Match`，无 Unconditional 默认值；412原样失败，404可保持幂等完成，仍禁重定向。
- 我拥有的 Service 保留 fresh 资源及验证器，经过 strong ETag + positive regular proof 后才删除；失败集合/位置绑定/每次配置复核继续保留。临时上传文件的唯一随机路径清理由 transport 维持独立语义。

测试只调用 Service 公共方法，不直接绑定 Client.delete 的签名；round4 已用原 round3 测试 APK 对修后实现重放。

### BAK-02：精确优先的身份冲突，消除章节回退干扰

A 使用 validation fixture 中真实本地音频文件和当前同一 ChapterId；Z 的书 ID 不同，但备份 currentChapter 也明确指向 A 的同一音频副本，避免“章节找不到所以回到0秒”掩盖身份占用。来源可以是先前两份导入记录，本次库只保留 A。HTTP下载与解析均走真实readFile，随后restore处理All books。

只有一行本地书，因此旧matchBooks对Z的fallback候选唯一；同时A精确命中。红证据必须是“同一行被第二个备份身份改写”而非损坏JSON、缺少章节、网络失败。修后除位置/倍速断言外检查恢复计数和warning，防止以忽略所有条目的方式让测试虚假变绿。

已在聚焦 JVM 测试中补充精确条目正反序、仅两个 fallback 争用一个候选、两个本地唯一精确匹配及 selected-only 组合，执行结果待主代理确认。设备六方法只覆盖表中触发条件；本轮不声称已验证文件夹贡献者副作用。

### BAK-03：真实 SQLite 故障而非 mock 抛错

在专属 Room 库中创建：

```sql
CREATE TRIGGER validation_reject_restored_settings
BEFORE INSERT ON content2
WHEN NEW.id = '<fixture A>' AND NEW.playbackSpeed = 1.25
BEGIN
  SELECT RAISE(ABORT, 'BAK03_INJECTED_SETTINGS_WRITE_FAILURE');
END;
```

DAO 使用 INSERT OR REPLACE。round3 旧实现的第一笔位置提交仍携带旧 speed=1.0，触发器允许其成功；第二笔携带恢复参数的插入被拒绝，因此留下已观察到的半提交。round4 修后整书合并为单次提交，该笔被同一触发器拒绝，原整行、缓存及位置流不变的断言通过。

测试前先发布并保存100秒的positionFlow状态；HTTP快照恢复5秒/1.25倍。证据同时读取DAO磁盘行、生产repository cache和positionFlow。结果仍应0/1并有warning，不能通过吞失败假装成功。测试不使用全盘耗尽、不关闭真实app DB、不制造用户磁盘故障，故障只对专属fixture行生效。

## 主代理执行过滤（本代理没有执行）

测试类：`voice.app.BackupRegressionTest`。6个方法可整类执行，也可用标准 instrumentation `class` 参数逐方法过滤，例如：

```text
voice.app.BackupRegressionTest#bak01_replacedBackupCollectionIsPreserved
voice.app.BackupRegressionTest#bak01_failedResourceTypeCannotAuthorizeDelete
voice.app.BackupRegressionTest#bak02_exactIdentityIsNotOverwrittenByFallback
voice.app.BackupRegressionTest#bak03_repositoryFailureLeavesEntireBookUnchanged
voice.app.BackupRegressionTest#control_stableBackupFileCanBeDeleted
voice.app.BackupRegressionTest#control_selectedRestoreAppliesExactEntry
```

由主代理统一构建并安装 `-Pvoice.applicationId=app.timbre.audiobook.validation` 对应目标/测试APK，实际 instrumentation test package 从已构建APK manifest读出，不假定正式包。主代理可使用 `-e class voice.app.BackupRegressionTest voice.app.VoiceJUnitRunner` 的现有执行方式，并将测试package置于runner前；此文档不猜测未核验的APK输出路径。

## round3 红测与 round4 同断言回归

| 目标 | round3 原六方法的真实观察 | 修复内容 | round4 原方法结果 |
|---|---|---|---|
| BAK-01 对象替换 | child 哨兵被真实 DELETE 删除，哨兵保留断言失败 | Service 保留 fresh 完整资源，只接受明确普通文件和强 ETag；必需条件 DELETE，412 进入 failed，禁止回退。 | PASS |
| BAK-01 未知类型 | fresh resourcetype 为 403 后仍发送 DELETE，child 被删 | 缺失或失败类型没有 positive regular proof，不发送 DELETE。 | PASS |
| BAK-02 身份冲突 | 精确 A 的 15,000 ms 被 Z fallback 覆盖为 90,000 ms | 先为全部精确身份预留本地书，推断匹配不能占用；多个推断身份争用同一本地书时全部跳过并 warning，与条目顺序无关。 | PASS |
| BAK-03 单书半提交 | SQLite 触发器拒绝设置后，Room 仍留下 5,000 ms/当前时间，speed 仍 1.0 | Service 一次 `restoreBook(id, update)` 合并章节、进度、全部恢复设置及原时间；data 代理实现同锁单次 DAO 提交，成功后才发布缓存/position。 | PASS |
| 两个对照 | 稳定强 tag 删除和 Only(A) 恢复均 PASS | 原设备方法、触发器及业务断言保持不变。 | 2/2 PASS |

round4 执行时间为 `2026-12-07T01:23:51.606686+00:00`～`2026-12-07T01:24:45.185861+00:00`。本代理已读取 [runner 原始输出](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.txt) 中六个 BAK 方法的 `INSTRUMENTATION_STATUS_CODE: 0`（第 343～427 行），并核对 [执行与安装元数据](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.json) 和 [结构化摘要](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.summary.json)。本轮安装的是修后目标 APK 和原 round3 测试 APK：

| APK | SHA-256 |
|---|---|
| [round4 修后目标 APK](../../../.device-validation/review-fixes-20261207/round4-main-fixed-app.apk) | `37eafe69ecc2bed129488be49eb0407ca27624e65088d56e9d7d38076ee84cf7` |
| [round3 原测试 APK](../../../.device-validation/review-fixes-20261207/round3-androidTest.apk) | `6c258aeaedf06bb34968bbccd1f3a0ae2559b1833be7dc3532b812ce3ec6e815` |

上述结论只覆盖 BAK 六个方法。round4 整轮 50 个方法仍有 cloud 1 项、data migration 4 项失败，元数据的 `passed` 为 `false`；ADB 退出码 0 不能解释为整轮通过。round3 六份设备证据 JSON 已从归档独立读取，均与四红、两对照绿一致；round4 设备内 JSON 尚待导出后独立比较请求、哨兵、Room 行、缓存和 positionFlow，不能把 runner 通过写成已完成全部原始证据复核。

已同步 [WebDavBackupDeleteTest.kt](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavBackupDeleteTest.kt) 的必需条件参数，并补未知类型、缺失/弱/非法 tag、412 不重试和真实 If-Match 断言。[WebDavBackupServiceTest.kt](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavBackupServiceTest.kt) 改为检验原子恢复完整变换，补精确优先正反序、双 fallback 争用、两个不同精确身份、selected-only 与完整设置/时间同次提交。上述 JVM 测试及已有自动备份保护回归尚未收到主代理执行结果，不计入本次设备 6/6 结论。

主代理聚焦命令：

```text
./gradlew :core:webdav:testDebugUnitTest --tests voice.core.webdav.WebDavBackupDeleteTest --tests voice.core.webdav.WebDavBackupServiceTest --tests voice.core.webdav.WebDavAtomicBackupTest --tests voice.core.webdav.WebDavAutoBackupRunnerTest
```

## 证据与修复门槛

1. 保存基线提交/工作区指纹、目标APK和测试APK哈希、MuMu设备/API、准确类方法、包名、原始instrument stdout与logcat。首次构建错误不算漏洞复现。
2. 两个control应绿；四个红用例的失败必须落在表中指定断言，并有真实HTTP或SQLite前后证据。准备阶段包名/Room/HTTP失败一律算测试未就绪，不算已复现BAK。
3. 使用validation包的run-as只读取专属 `validation-evidence/backup` 和UUID数据库，记录 `evidence.json`、请求头/状态、before/after，不收集真实凭据；合成账号无需记录Authorization完整内容。
4. 主代理确认红证据后才允许我改Service/Backup模型或相应聚焦测试；Client/Parser/Resource仍由transport代理改，共享data仓库API若需要扩展须先与data代理协调。
5. 修后用**同一条件、同一断言**跑6个设备方法；再由主代理运行受影响JVM/构建检查。仅JVM绿、仅编译成功、或仅删掉红断言均不算修复通过。
6. WorkManager/自动备份行为不是本三项的独立实测对象；Service修复后须沿用已有自动保护测试确认MOVE、ETag和重试没有回归，执行仍交主代理。
