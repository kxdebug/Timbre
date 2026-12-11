# WD-T01～07 验证计划与红测试交付

状态：**主代理已在 MuMu round3 确认 WD-T01～07 业务红测，修复后 round4 使用原 round3 测试APK重放，原7个WebDAV设备方法及WD-T01均通过；完整core测试仍待统一执行。** 已核对 [round3原始摘要](../../../.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.summary.json) 的WD失败栈与 [round4原始摘要](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.summary.json) 的对应通过结果。证据只证明下述实际Android组件行为；不扩展为完整UI或整本scanner验证。首轮测试返回值编译错误已单独修正，未作为复现。Gradle、APK构建与安装、ADB和MuMu执行均由主代理独占，本代理未执行。

范围为 WebDAV 非备份传输、目录展开、播放缓存及服务器地址迁移，共 **1 项 P1（WD-T01）+ 6 项 P2（WD-T02～07）**。设备为 MuMu `127.0.0.1:7555` / Android 12；运行前必须断言目标包为 `app.timbre.audiobook.validation`。

## 已添加测试

核心测试与夹具位于：

- [WebDavRegressionFixtures.kt](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavRegressionFixtures.kt)：真实 MockWebServer、合成凭据、独立缓存目录；凭据与 DataStore 使用轻量测试实现。
- [WebDavTransportRegressionTest.kt](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavTransportRegressionTest.kt)：首轮7个测试，预期3个功能红、4个正常对照绿；修复时另加2个方法验证缺失/非法/溢出/错长度区间与未知总长合法区间。
- [WebDavPlaybackCacheRegressionTest.kt](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavPlaybackCacheRegressionTest.kt)：首轮3个红测，另加1个方法验证禁用前已打开的读取提交span时仍不能回填缓存。
- [WebDavSourceRegressionTest.kt](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavSourceRegressionTest.kt)：3个首轮红测。
- [WebDavMultiStatusRegressionTest.kt](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavMultiStatusRegressionTest.kt)：修复时新增9个方法，覆盖self/child/propstat失败、可选属性混合失败、普通文件正类型、失败/缺失/未知/非DAV类型与ETag、非法status。
- [WebDavDocumentFileTransportTest.kt](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavDocumentFileTransportTest.kt)：应scanner请求新增1个组件方法；实际DAV root/CD1返回207、CD2一次500，要求真实DocumentFile.error可见且重试恢复后清空错误。此用例不修改DocumentFile，也不证明scanner全链。

核心首轮共 **13个测试，原计划9红/4绿**；修复后待执行的上述5类共 **26个方法**。本代理没有收到首轮核心测试完整运行统计；设备实际结果见下。

设备专属新增文件：

- [WebDavDeviceFixtures.kt](../../../app/src/androidTest/kotlin/voice/app/WebDavDeviceFixtures.kt)：实际 Android Keystore、生产文件 DataStore、磁盘 SimpleCache、loopback ServerSocket HTTP、合成账号；仅对 Kotlin internal 构造器用反射。
- [WebDavRegressionDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/WebDavRegressionDeviceTest.kt)：WD-T02～07 共 7 个方法。WD-T06 的冷启动用量与清理分开验证。

WD-T01 的设备验证由主代理在 `voice.app.AuditNetworkDeviceTest` 负责：调用公开的 `WebDavClient.clientFor(server, password)`，通过两个 ServerSocket，使用 `127.0.0.1 → localhost` 且不同端口的跨源重定向，记录真实请求认证头；不反射或重写 Digest 计算。本代理不创建第二套设备 WD-T01 测试。

## 用例和旧实现失败判据

| 编号 | JVM 方法 | 设备方法 | 受控步骤与旧实现应出现的功能失败 | 修复后要求 |
|---|---|---|---|---|
| WD-T01 | `wdT01RedirectedOriginCannotAcquireDigestCredentials` | 主代理负责 | 原 DAV 返回外源 302，外源首个无认证请求返回 Digest 401；旧实现第二次外源请求带原账号 Digest，认证隔离断言失败 | 外源无原账号认证；允许拒绝跨源跳转，同源 Digest 对照继续成功 |
| WD-T02 | `wdT02NewReadsBypassTheDisabledCache` | `wdT02DisabledCacheDoesNotAcceptNewNetworkSpans` | 先经实际 GET 暖缓存，设置 maxBytes=0，等待旧 span 清空后读取新 URL；旧实例仍接入缓存且上限0不驱逐，缓存字节重新大于0 | 新读取返回完整正文，缓存保持0字节 |
| WD-T03 | `wdT03UndecryptableExistingServerDoesNotBecomeAnEmptyRoot` | `wdT03ActualKeystoreFailureDoesNotPublishAnEmptyLibrary` | 已存在服务器与记忆书籍；JVM secrets 返回无法解密，设备翻转实际 AES-GCM 密文末字节并确认 Keystore 拒绝。旧实现 `byId=null` 后返回成功空书单 | 返回记忆书籍或抛明确 Auth；记忆展开不能清空，0 次网络请求 |
| WD-T04 | `wdT04FailedSelfStatusIsNotAnEmptyDirectory`、`wdT04Failed207PreservesTheRememberedExpansion` | `wdT04Dav503CannotEraseThePersistedExpansion` | HTTP 外层207，self DAV response为503；旧 parser 不读 status、skipSelf 后得到空成功，并擦除记忆书籍 | 传输明确失败；已有书籍与持久记忆展开保留；正常空目录对照继续成功 |
| WD-T05 | `wdT05WrongContentRangeCannotBeReadOrPersisted` | `wdT05WrongRangeCannotEnterTheAndroidDiskCache` | 实际请求 `Range: bytes=40-49`；服务故意返回206、`Content-Range: bytes 0-9/64`及前10字节。旧实现返回错误音频并写到缓存offset40 | IOException且offset40缓存字节为0；正确206和忽略Range的200对照返回所需字节 |
| WD-T06 | `wdT06ColdClearRemovesPersistedSpans`、`wdT06ColdUsageIncludesPersistedSpans` | `wdT06ColdClearDeletesPersistedAndroidSpans`、`wdT06ColdUsageReadsPersistedAndroidSpans` | 用真实SimpleCache经网络写入span，确认磁盘文件后release；创建从未打开缓存的生产实例。旧clear直接返回、旧cachedBytes返回0 | 冷clear清空旧span；冷用量与已持久化字节完全一致 |
| WD-T07 | `wdT07ChangingServerAddressKeepsRemovedBooksExcluded` | `wdT07ServerMigrationKeepsRemovedBooksExcluded` | oldBase记忆kept且excluded包含removed；调用实际saveServer改为newBase，随后真实DAV同时返回kept、removed。旧实现未迁移excluded，removed复活 | excluded重写到newBase，发布仅kept，调用旧→新迁移一次 |

四个首轮 JVM 对照分别是同源 Digest、正常空目录、正确206区间、200忽略Range时的前缀跳过。包名、反射、依赖、文件目录或 HTTP 夹具失败都属于测试准备错误。

round3 已确认的设备失败为：WD-T01 外源实际获得 `Digest username="audit-user"`；WD-T02 禁用后新增10240字节；WD-T03 Keystore拒绝坏密文后返回空书单；WD-T04 外207/self503仍被当作成功；WD-T05 错误206未满足拒绝且零缓存的断言；WD-T06 冷clear残留11264字节、冷用量报告0；WD-T07 返回kept与removed两个书籍，丢失排除。原始摘要中的WD失败位置分别是AuditNetwork:59及WebDav设备测试:67、88、111、138、147、156、182。

## round4 同条件设备回归

主代理保留round3测试APK，用修后app在同一MuMu / validation包上重放。已核对 [原始仪器输出](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.txt) 与 [逐用例摘要](../../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.summary.json) 的以下结果：

| 覆盖 | 测试类/方法 | round4 |
|---|---|---|
| WD-T01 | `AuditNetworkDeviceTest.WDT01_foreignDigestChallengeDoesNotReceiveServerCredentials` | PASS，原外源Digest断言保持 |
| WD-T02～07 | `WebDavRegressionDeviceTest` 原7个方法 | 7/7 PASS |
| BAK-01共享传输合同 | `BackupRegressionTest` | 6/6 PASS，包含替换collection保护、失败resourcetype拒绝及正常删除对照；BAK-02/03归backup主责 |
| 其余网络对照与OL回归 | `AuditNetworkDeviceTest` 完整类 | 5/5 PASS；其中另外4项归online主责，不作为WebDAV同源Digest或scanner全链证据 |

这些设备结果没有覆盖新增核心边界用例，完整 `:core:webdav:testDebugUnitTest` 仍待主代理统一执行。整轮摘要含其他模块失败，不能据WebDAV通过将整轮标成全绿。修后目标APK和保留的测试APK精确哈希由主代理总索引归档；本代理不从截短哈希推断完整值。

## 设备夹具与证据边界

每个方法新建 validation 包 cacheDir 下 `audit-webdav-<UUID>` 目录。生产 `WebDavGraph` 与 `WebDavStoreFactory` 在专属 Application filesDir 中创建真实 DataStore；缓存span也在独立目录中。没有清除正式包或删除共享 Keystore key；WD-T03 只破坏该次合成账号的密文。测试保留目录以便主代理采集磁盘证据。

ServerSocket 绑定设备自身 `127.0.0.1` 的临时端口，通过实际HTTP传输响应，记录 method/path/headers 和服务异常；无需宿主 HTTP 服务或 adb reverse。WD-T05 同时断言 Range 与 Authorization 存在，证明经过配置好的 WebDAV resolver/客户端路径，而不是空 resolver 的通用 HTTP delegate。

设备测试在目标 filesDir 的 `audit-evidence/WD-T*.txt` 记录专属目录、请求/响应现象和关键前后状态，并输出 Logcat tag `AuditWebDav`。主代理应同时保存 instrumentation 的失败堆栈、测试统计、目标/测试APK哈希和设备信息。测试证据里只记录认证头是否存在，不输出真实凭据。

这是 Android 实际组件验证，不是完整 UI 端到端。WD-T03 未模拟重装整个 app，仅对实际 Keystore 执行可重复的密文认证失败；WD-T06 为释放并重建缓存实例的冷实例验证，未宣称进行跨进程重启；WD-T07 用记录调用的 `RemoteUrlMigration` 替身，不证明真实 Room 行迁移或播放进度迁移。扫描完整性与书籍停用链路另由 scanner/data 主责验证，不用此处组件结果冒充全链路。

现有公开 `testWebDavDataSourceFactory(application)` 使用空resolver，不能证明鉴权路径；本组设备夹具显式创建配置了合成账号的真实 resolver。SCN-05 的遍历完整性和scanner/walk行为归scanner，按其后续请求本代理补充真实DAV root/CD1成功207、CD2一次500的适配器错误暴露/恢复组件测试。

## 主代理执行入口

窄核心测试：

```text
./gradlew :core:webdav:testDebugUnitTest --tests "voice.core.webdav.WebDavTransportRegressionTest" --tests "voice.core.webdav.WebDavPlaybackCacheRegressionTest" --tests "voice.core.webdav.WebDavSourceRegressionTest" --tests "voice.core.webdav.WebDavMultiStatusRegressionTest" --tests "voice.core.webdav.WebDavDocumentFileTransportTest"
```

设备类过滤：`voice.app.WebDavRegressionDeviceTest`。可用标准 instrumentation `class` 参数整类执行或逐方法执行，例如：

```text
voice.app.WebDavRegressionDeviceTest#wdT02DisabledCacheDoesNotAcceptNewNetworkSpans
voice.app.WebDavRegressionDeviceTest#wdT03ActualKeystoreFailureDoesNotPublishAnEmptyLibrary
voice.app.WebDavRegressionDeviceTest#wdT04Dav503CannotEraseThePersistedExpansion
voice.app.WebDavRegressionDeviceTest#wdT05WrongRangeCannotEnterTheAndroidDiskCache
voice.app.WebDavRegressionDeviceTest#wdT06ColdClearDeletesPersistedAndroidSpans
voice.app.WebDavRegressionDeviceTest#wdT06ColdUsageReadsPersistedAndroidSpans
voice.app.WebDavRegressionDeviceTest#wdT07ServerMigrationKeepsRemovedBooksExcluded
```

主代理统一用 `-Pvoice.applicationId=app.timbre.audiobook.validation` 构建，实际 instrumentation package 由已构建APK确认。设备测试所需 `libs.media3.datasource` 已在当前 [app 构建配置](../../../app/build.gradle.kts) 中声明；本代理没有修改 build。不要仅用 adb shell退出码判断JUnit通过。

## 生产修复与协作

主代理确认round3功能红测并明确授权后，已在 `core:webdav` 完成：

- Digest鉴权器显式绑定配置URL的scheme/host/有效port，跨源挑战返回null；保留正常同源挑战与现有重定向行为。
- 禁用缓存检查先于复用已有实例，后续open绕过缓存；上限0驱逐已打开读取随后提交的span，避免清理后再回填。
- 现存但不可解密的服务器抛 `WebDavException.Auth`，持久记忆展开不动；真实删除的服务器保持空源语义。
- DAV parser按response/propstat分组检查status，再skipSelf；失败response或全部属性组失败让listing失败。混合成功/失败属性只使用可用组，保留兼容旧无status浏览元数据，但无status不能证明普通文件或提供删除验证器。
- 206在取正文流前校验Content-Range起点、边界、总长、请求长度及Content-Length；错误时关闭响应并抛IOException，合法200忽略Range仍前缀跳过。
- 缓存用量、clear和prefix维护可打开既有磁盘缓存，即使尚未播放或设置禁用；clear切到Dispatchers.IO。冷同步用量可能触发I/O，已提醒主代理调整feature读取调用的dispatcher，本代理未改feature。
- 服务器地址迁移对excludedUrls使用与来源URL/记忆展开相同的边界重写。

BAK-01 与backup代理已实现的共同接口：

1. `WebDavResource` 追加默认 `entityTag: String? = null`、`isRegularFile: Boolean = false`。只有成功2xx propstat内显式空 DAV `resourcetype` 证明普通文件；缺失、失败属性、collection及其他未知类型均不能授权删除。`getetag` 仅采纳成功propstat。
2. 本代理拥有的 `WebDavClient.delete` 增加必需第四参 `expected: WebDavWriteCondition.MatchingEntityTag`，无默认值、不接受无条件类型，发送 `If-Match: expected.value`，继续禁止重定向。
3. 200/204成功、404幂等成功，412原样抛Http并由Service计入failed；不得回退无条件DELETE。独有随机上传暂存文件的内部清理与此API分开。
4. `listBackupResources` 保持返回完整 `List<WebDavResource>`，backup代理修改Service保留资源并要求正类型及强ETag；本代理独占Client/Parser/Resource/Library文件的生产改动。

原设备断言已在round4同条件重放通过。后续仍需主代理执行完整 `:core:webdav:testDebugUnitTest`、受影响模块检查和新增核心边界测试。当前记录为已确认组件红→绿，整体任务完成状态由主代理结合尚未执行的核心检查与其他链路证据判断。后续 BSH-02 与 PB08 组件验证单独记录如下，不纳入原 WD 绿测结论。

## BSH-02 真实地址迁移链

build03 成功归档后，经主代理许可新增 [BookshelfRemoteMigrationDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/BookshelfRemoteMigrationDeviceTest.kt) 与 [专有夹具](../../../app/src/androidTest/kotlin/voice/app/BookshelfRemoteMigrationFixtures.kt)。原4个方法分别验证改址保留成员、改址后备份保留文件夹、同地址保存对照、Room目标冲突回滚对照。夹具使用独立磁盘 `AppDb`、真实仓库与 `RemoteUrlMigrationImpl`、文件WebDAV stores、实际Keystore、`WebDavLibrary.saveServer`、`ShelfCollectionsStore` 和公开书架备份贡献者；没有用假Room迁移替代改址。两个改址用例均先核实章节、进度、书签、注册源、CurrentBook和服务器已迁移，再断言成员或备份。

已亲核 [round5原始输出:330](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-bookshelf-add-extension-01.txt#L330) 与 [逐项摘要](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-bookshelf-add-extension-01.summary.json)：旧生产app配兼容测试仪器时，`bsh02AddressChangeKeepsFolderMembership` 在原测试第63行出现明确业务失败。Room已经得到新URL，但 `bookFolders` 仍是旧URL到原folder ID，预期的新键不存在。

同批冲突对照在 [原始输出:379](../../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-bookshelf-add-extension-01.txt#L379) 失败于夹具 `getFilesDir` 的 `check(isDirectory || mkdirs())`，调用链来自文件DataStore懒初始化与resolver后台任务，随后仪器进程崩溃。此项不是生产冲突证据，后续未执行方法也不计失败。夹具已改为Application构造时同步创建专有files/cache目录，getter只返回目录；关闭时对自有resolver/current-store任务 `cancelAndJoin` 后关闭Room，保留磁盘目录供采证。原4个设备业务断言没有改动。

主代理在首例业务红后授权修复，并确认以下合同与分工：

- data负责 [ShelfFolderImporter.kt](../../../core/data/api/src/main/kotlin/voice/core/data/folders/ShelfFolderImporter.kt) 的必需 `migrateRemoteUrls(oldPrefix,newPrefix)` 及 [RemoteUrlMigrationImpl.kt](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationImpl.kt) 的必需第三依赖，Room事务和缓存刷新成功后每次调用成员拥有者，即使没有旧Room行也调用；成员持久化失败向上传播，服务器新配置不发布。
- 本代理在 [ShelfCollectionsStore.kt](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsStore.kt) 以原editMutex和一次DataStore更新迁移成员，只改规范化HTTP(S)旧root自身或root/后代键，移除旧键；目标已有有效folder优先，目标悬空或无归属时继承旧folder，文件夹定义、顺序、封面和旁书不动。
- 规范化后同root保持no-op；不同root互为祖先/后代时在任何写入前显式拒绝，错误沿既有保存错误路径传播。`/dav` 与 `/dav2` 不属于重叠。此为避免重试再次搬迁而引入的明确限制，不声称所有合法HTTP地址均可迁移。
- Room与书架DataStore不是跨文件原子事务。Room提交后成员写失败时，服务器配置仍为旧地址；再次保存必须补做成员阶段，直至成功。核心入口的失败/无旧行重试测试由data负责。
- [专有夹具](../../../app/src/androidTest/kotlin/voice/app/BookshelfRemoteMigrationFixtures.kt) 通过反射优先使用新三参构造并注入同一真实ShelfStore；仅当旧APK没有该构造时才选旧两参构造，以便同一4项oracle继续做基线。生产没有两参fallback、默认空成员实现或全局rootGraph配线。[WebDavLibrary](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt) 维持8参，本轮仅纠正原失败迁移注释：迁移先于server发布；Room回滚或Shelf失败均保留旧server；Shelf失败时Room可能已经提交，重试完成剩余阶段。保存行为没有因BSH-02改动。

本代理新增 [ShelfRemoteUrlMigrationTest.kt](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/collections/model/ShelfRemoteUrlMigrationTest.kt) 共8个方法，覆盖持久成员和全部旁状态、root边界/不同scheme隔离、有效目标优先、悬空目标继承、普通重试幂等、同地址、无旧成员、非HTTP拒绝、双向重叠拒绝及相邻根允许。另新增独立 [BookshelfRemoteMigrationBoundaryDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/BookshelfRemoteMigrationBoundaryDeviceTest.kt)，验证两种重叠方向均保留Room、书架、服务器、来源、CurrentBook与备份。该新增边界类只用于修后实现；原4项基线类不变。

当前源码已交主代理统一构建，修后设备及新增核心测试尚无执行结果。本代理未运行Gradle或ADB。旧生产剩余3项设备方法需用修正生命周期的兼容仪器独立重跑，不能以先前仪器崩溃推断结果。data已交付 [独立固定点](data-bsh02-fixedpoint.md)，其最终API、双向overlap guard、调用顺序及 [七项真实Room协作回归](../../../core/data/impl/src/test/kotlin/voice/core/data/repo/RemoteUrlMigrationShelfRegressionTest.kt) 已亲读，与Store合同一致；均尚未执行。Store和本轮新测试/夹具为untracked，普通git diff不覆盖内容，已直接读取完整Store及新增方法，并另作no-index完整内容空白检查；无诊断的exit1仅表示文件存在差异。

## PB08 配置DAV分支取消边界

原PB08慢正文设备夹具没有把动态loopback地址注册到WebDAV服务器store，实际走默认HTTP delegate；该链的预取调度修复由playback负责，不能据此声称已验证配置DAV的OkHttp请求取消。

经主代理许可，新增独立 [PrefetchDavCancellationDeviceTest.kt](../../../app/src/androidTest/kotlin/voice/app/PrefetchDavCancellationDeviceTest.kt) 与 [受控夹具](../../../app/src/androidTest/kotlin/voice/app/PrefetchDavCancellationFixtures.kt)。真实文件serversStore/Keystore配置同origin、resolver命中、实际GET的精确Basic认证头共同限定配置DAV路径；真实 `createUnmarkedDataSource` 包在现有 `PrefetchDataSource` 中，反射调用其取消入口，不改playback拥有的生产文件。

两项分别在无响应头、已发响应头和1024字节前缀但后续正文受gate控制时取消。读取worker最多等待1.5秒，取消返回随后最多再等100毫秒；oracle采集前服务器gate必须保持关闭，采集后才在finally释放gate并关闭socket。正文的readStarted在第二次read调用前置位，结合100毫秒未完成只证明已消费前缀后操作未结束；若声称已经阻塞在read内部仍需worker栈。测试不等同整个Scheduler设置切换链。

已亲核round5 fixed629+fd907 [原始输出](../../../.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.txt#L748)：两项均为有效业务红。响应头gate仍关闭、auth前置有效时worker在1.5秒内不退出，cancel已返回；正文取消收到Unbalanced enter/exit。后续629+诊断仪器重放中正文再次业务红，headers一次resolver前置失败不计取消红。lead导出的 [内部栈](../../../.device-validation/review-fixes-20261207/logs/round5-dav-cancel-cause-stack-01.txt) 证实旧close进入OkHttp discard/skipAll，主动read socket时触发AsyncTimeout重入。

经主代理正式授权，本代理已完成独立transport最小修复及三项主机回归，并稳住专有夹具真实resolver就绪前置；原两项test/auth/gate/oracle不变。生产在execute前登记Call，close先cancel再串行一次response关闭，拒绝关闭后的晚响应发布；WD05范围校验与构造ABI保留。源码READY/FREEZE，尚无本固定点修后执行结果，准确文件hash、真实栈链、诊断前置失败及命令见 [PB08配置DAV取消独立固定点](webdav-configured-cancellation-fixedpoint.md)。
