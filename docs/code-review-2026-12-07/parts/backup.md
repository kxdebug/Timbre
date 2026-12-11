# 备份与后台任务审阅

审阅对象为当前工作区；已完整分段读取 `core/autobackup` 的全部源码、测试及模块构建文件，以及 `core/webdav` 的备份模型、服务、自动备份、写条件与相关测试，并追读 data、online 和书架文件夹贡献者及页面调用链。逐文件覆盖记录见 [backup.json](../coverage/backup.json)。没有读取旧审阅报告，没有修改生产或测试代码；本代理没有运行 Gradle，主代理本轮运行验证见 [validation.md](../validation.md)。以下全部为**静态确认**，复现步骤尚未执行，不把测试源码当作测试已通过的证据。

## BAK-01 · P1 · 清理没有绑定已确认的普通文件，可能递归删除同名目录

**最小位置：** [WebDavBackupService.kt:763–771](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L763-L771)。传输证据：[WebDavClient.kt:193–201](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt#L193-L201)；类型判定证据：[MultiStatusParser.kt:36–54](../../../core/webdav/src/main/kotlin/voice/core/webdav/MultiStatusParser.kt#L36-L54)。

**触发与影响：** 用户确认清理某个普通备份文件后，另一 WebDAV 客户端在刷新 PROPFIND 与实际 DELETE 之间，将该文件替换成同名 collection。刷新结果在服务内被压缩为文件名集合，DELETE 又没有 `If-Match` 或 DAV `If` 条件，因此仍会删除这个名称当前指向的对象。支持不带尾斜杠访问 collection 的服务器可以执行递归 DELETE，删除用户未确认的目录及其全部子项。

还有一个无需并发的入口：PROPFIND 对同名目录返回失败的 `resourcetype` 属性、href 不带尾斜杠时，解析器忽略 response/propstat 状态，并以默认 `isCollection=false` 构造资源；服务把“没有观察到 collection 标记”当成“已经证明是普通文件”，也会授权删除。不能把缺少属性的失败响应作为类型证据。

**复现步骤（静态推演）：** 先让列表返回 `.timbre-backup.json`、成功的空 `resourcetype`；在服务器处理后续 DELETE 前，删除文件并创建同名目录，放入一个子文件；继续请求，观察目录内容被删除，客户端把该名称计入 `deleted`。另一用例可返回不带尾斜杠的 collection href，同时让 `resourcetype` propstat 为 403；当前解析仍会把它列作普通备份文件。

**根因与建议：** 本地 `operationMutex` 只能序列化本进程的备份/恢复/清理，无法约束其他客户端。保留新鲜列表中**成功确认的普通文件属性和版本**，要求强 ETag，并让服务器在 DELETE 时执行匹配条件；无可靠属性/验证器时保留文件并报告不可安全清理。类型未知或失败属性必须拒绝授权。测试应覆盖“列表后同名对象替换为目录”及“失败 resourcetype 不是普通文件”。现有 [WebDavBackupDeleteTest.kt:134–141](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavBackupDeleteTest.kt#L134-L141) 只覆盖列表时已经明确标为目录；[WebDavBackupViewModel.kt:335–344](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupViewModel.kt#L335-L344) 的确认确实绑定名称和位置，但没有对象版本，不能消除此竞态。通用列表失败语义由 WebDAV 传输审阅主报，此处仅报告清理的数据删除后果。

## BAK-02 · P2 · 多个备份身份可以映射到同一本地书，后写入的条目覆盖前一个

**最小位置：** [WebDavBackupService.kt:711–716](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L711-L716)。写入及传播证据：[WebDavBackupService.kt:648–660](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L648-L660)。

**触发与影响：** 备份包含两个不同 ID 的书，二者的标题、章节数、总时长相同；恢复设备仅有其中一个，且其 ID 与备份的一个条目精确一致。当前匹配逐条独立执行：精确条目匹配本地书，另一条目又经元数据回退匹配同一本地书。两次 `apply` 都执行且都计为成功，进度和播放参数由条目顺序决定。两个备份 ID 还被一起发布到文件夹贡献者，导致同一本地书被重复应用两个不同文件夹归属。

**复现步骤（静态推演）：** 准备有效快照 A=`content://library/a`、Z=`content://library/z`，均为同名同音频的两份导入，分别保存不同进度与文件夹；目标库只保留 A。恢复两项时，A 精确命中，Z 通过唯一元数据候选再次命中 A；结果报告恢复 2/2，A 最终得到 Z 的进度和可能的文件夹，而非保持其精确条目的状态。真实来源可为同一本音频的本地与 WebDAV 副本，或两份独立本地导入，不需要重复的备份 ID 或损坏 JSON。

**根因与建议：** 当前只检查“一个备份条目是否有唯一的本地候选”，没有检查“同一个本地书是否被多个备份条目占用”。先预留精确身份匹配，再计算回退候选并检测反向冲突；冲突的回退条目应跳过/要求用户选择，不能再次覆盖已经分配的本地身份。成功映射必须保持一对一后再交给附属状态贡献者。现有 [WebDavBackupServiceTest.kt:532–564](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavBackupServiceTest.kt#L532-L564) 覆盖的是一个备份身份对应多个本地候选及精确 ID 优先，没有覆盖多个备份身份争用同一本地书；调用者只传书籍 ID 选择，没有额外消歧。

## BAK-03 · P2 · 单书恢复分两次提交，后半失败仍改变进度却被计作未恢复

**最小位置：** [WebDavBackupService.kt:951–960](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L951-L960)。异常处理证据：[WebDavBackupService.kt:657–665](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt#L657-L665)；真实落盘证据：[BookRepositoryImpl.kt:150–159](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt#L150-L159)。

**触发与影响：** 第一笔 `updatePlaybackPosition(..., persist=true)` 已写入章节、位置及当前时间，第二笔 `updateBook` 写恢复的播放参数和 `lastPlayedAt` 时发生磁盘/数据库异常，或协程在两次调用之间取消。第一笔没有回滚。普通异常路径把该书计为未恢复且不发布成功 ID 映射，但设备的播放位置已被替换，最近播放时间变成当前时间，文件夹恢复又因映射缺失而保留原归属，形成用户难以识别的半恢复状态。

**复现步骤（静态推演）：** 让一本书当前进度为 100 秒，备份为 5 秒；第一笔持久化成功后，让下一次内容写入抛出 `IOException`。恢复结果的该书为 warning、restored 不增加，但数据库进度已是 5 秒。现有 [WebDavBackupServiceTest.kt:417–422](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavBackupServiceTest.kt#L417-L422) 已注入这一后半失败，却只断言计数和映射，没有断言前半写入是否回滚；这里没有执行该测试。

**根因与建议：** 两个仓库 API 各自获取锁、独立提交，服务的操作锁不能把两笔 Room 写入变成事务。增加单书恢复的原子仓库操作，在一次内容提交中写入章节、位置、播放参数和最终时间戳，并在成功后发布位置状态；或者使用明确的事务和取消边界，保证失败时该书原状态保持。应补充真实仓库故障/取消测试，断言恢复计数、数据库内容、位置流和映射一致。此建议针对单书原子性，不要求不同贡献者的整个恢复过程成为一个跨 DataStore 事务。

## 已核查与去重

- 自动替换已有上传使用同一 GET 响应的内容和强 ETag；目标缺失用 `Overwrite: F`；上传先写唯一临时文件再 MOVE，MOVE 不支持时没有直接 PUT 覆盖回退；上传、恢复、删除不跟随重定向。目的地及自动设置在 MOVE 前有复核。这些已有保护不列为发现。
- 手动页面传 `settings=false`，自动 scope 也强制关闭设置；旧快照设置恢复使用显式 allowlist，备份目标、服务器定义、凭据和自动开关不在该 allowlist。未确认有凭据进入本负责范围的备份字段，因此不报告假设性泄漏。
- 自动任务使用 CONNECTED、指数退避、有界尝试、禁用取消及旧 UNMETERED 排队任务迁移；已逐读对应测试。未把“没有运行测试”写成缺陷。在线暂停位置落盘及恢复被在线缓存覆盖的问题已交由 online 审阅主报；书签独立身份匹配与共享映射的交叉问题已交由 data 审阅核查，避免重复。
