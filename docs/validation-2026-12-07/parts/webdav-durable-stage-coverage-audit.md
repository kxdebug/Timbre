# WebDAV durable恢复链：覆盖缺口与最小oracle审查

本报告仅静态读取当前源码与测试，不执行Gradle/ADB、不修改生产或测试。结论是“已有测试覆盖哪些合同，以及尚缺哪些断言”，不是新增缺陷已复现或设备闭环。当前读取内容可能晚于先前归档；不把测试源码存在视为运行通过，不把本报告当作全树hash认证。

## 实读范围与当前协议

- [WebDavLibrary.kt](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt)：全文354行，重点39–47、84–121、140–184、305–323。
- [RemoteUrlMigrationImpl.kt](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationImpl.kt)：1–300行，重点commit/resume/acknowledge。
- [RemoteLibraryMutationGate.kt](../../../core/common/src/main/kotlin/voice/core/common/RemoteLibraryMutationGate.kt)：全文17行。
- [WebDavRetargetAfterShelfFailureRegressionTest.kt](../../../app/src/test/kotlin/voice/app/WebDavRetargetAfterShelfFailureRegressionTest.kt)：全文355行。
- [RemoteUrlMigrationDurableRegressionTest.kt](../../../core/data/impl/src/test/kotlin/voice/core/data/repo/RemoteUrlMigrationDurableRegressionTest.kt)：全文584行。
- [WebDavLibraryCrossOwnerRegressionTest.kt](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavLibraryCrossOwnerRegressionTest.kt)：全文333行；[WebDavSourceRegressionTest.kt](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavSourceRegressionTest.kt)：全文152行。
- [WebDavPlaybackCache.kt](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt)：100–144；[WebDavCredentialResolver.kt](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavCredentialResolver.kt)：55–84；[WebDavClient.kt](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt)：80–103；[MediaScanTrigger.kt](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanTrigger.kt)：60–139。

saveServer先在共享mutationGate内drain该owner旧intent，之后重新读取server，再决定是否提交新的地址变更。commit在一个Room事务内改content/chapter/bookmark并写intent；completeMigrationLocked先验证opaque配置、owner和现存server，再依次：resume（验证持久intent→仓库缓存刷新→书架迁移）→播放缓存旧前缀删除→sources重写→currentBook重写→发布完整target配置及失效resolver/listing缓存→ack删除intent。

所有后置步骤成功后才ack；失败可留下“Room已B，外部store尚A或部分B”的可恢复中间态，不能用“失败后所有store仍A”作为oracle。也不能要求每个步骤只调用一次：resume及后置步骤会重放，要求的是结果幂等且不重新改写已提交Room业务行。该mutex只约束同一进程使用同一gate的调用，不提供多进程事务或全体读取者隔离。

## 现有覆盖：不重复要求已具备的断言

| 现有测试 | 已有oracle | 尚不能证明 |
|---|---|---|
| durable data 9项源码 | 真实chapter冲突及最终opId唯一冲突回滚全部Room表；重开后intent保持；同owner不同intent拒绝；精确commit重放不再次改写；resume/ack身份各字段校验；旧ack不能删替换intent；仓库缓存或书架IOException后重建并恢复 | 这些测试止于data层，opaqueTargetConfig只是字符串；没有进入Library解码、播放缓存、sources、currentBook、发布阶段；没有协程取消注入 |
| #43对应app测试3项源码 | 真实Room/仓库缓存、磁盘书架、实际播放cache；直接A→C、A→B书架失败同目标重试、失败后改C；对比书签、进度、成员、sources子列表、currentBook与无关control | Room为in-memory，servers/sources/current为内存store；没有重启、intent快照、ack顺序断言；只注入书架迁移前一次IOException |
| cross-owner Library 15项 | 正常路径commit/resume/ack顺序对象、旧cache删除调用，重叠根拒绝，不相关/非URL编辑可行 | RecordingMigration内存列表与mock cache，不覆盖真实durability、恢复失败或取消 |
| source wdT07 | 正常地址修改后excludedUrls仍生效 | fake migration，无阶段失败/取消 |

本次搜索归档summary时，第三目标测试仅发现[#43历史summary](../../../.device-validation/review-fixes-20261207/logs/round7-webdav-retarget-before-43-junit/summary.json)；其历史1业务失败、2控制通过已在[round7报告](fix-regression-audit-round7.md)保留。本次没有找到durable data测试归档summary，不能宣称9项已运行通过。#51的26项是cross-owner及升级，不能替代第三目标测试或本报告故障矩阵。

## 分阶段尚缺的oracle

统一断言集合：原始Room三表/进度/书签；暖缓存正负条目；书架内存与磁盘；sources完整对象（含lastExpandedUrls/excludedUrls）；currentBook；server完整target（用户名、密文、TLS等，不能只比baseUrl）；intent全部字段；无关owner、相邻前缀和control书字节/值保持。失败时检查已完成前缀步骤，成功恢复后检查全体对齐与pending为空，再恢复一次应无迁移动作。

| 注入位置 | 失败/取消后必须观察 | 新Library/真实store重开后的恢复oracle |
|---|---|---|
| commit完成、resume尚未进入 | Room=B且intent=A→B完整落盘；sources/current/server仍A，后置调用未发生 | 只resume已有intent，不再A→B改写Room；先完成B再允许新请求 |
| resume仓库刷新前/刷新中，或书架迁移写入前/写入后 | intent保留；播放cache及其后步骤未运行；不得把部分缓存刷新视为整链完成 | 缓存正负条目最终匹配Room，书架结果幂等；真实重开后仍能恢复。现有IO测试只覆盖刷新前抛错和书架回调抛错，没有取消及书架写成后抛错 |
| 播放cache删除过程中 | 已删除部分可接受，旧前缀残余不得导致ack；sources/current/server不前进 | 清掉剩余旧前缀，control与/dav2保留；classifier状态最终清理，重复删除不失败。removeByPrefix是同步函数，不能伪称其内部有协程取消点 |
| sources updateData写前/持久写后返回前 | 前面Room/书架已B；intent仍在；current/server仍A；sources可能A或B取决于真实提交边界 | source.url及expanded/excluded各改一次，无B/B重复前缀、无其他owner变化；恢复须从实际store读取，不用旧内存快照 |
| currentBook updateData写前/写后 | sources已B；server仍A；current可能A/B；intent保留 | A前缀current改B，null及无关current保持；恢复期间用户已选无关书时不可被旧意图覆盖 |
| servers updateData写前/写后，发布后ack前 | 写前server=A；写后完整server=target B且intent仍在；不得因已发布就丢intent | existing==target分支可恢复，resolver/listing重新失效；不会覆盖其他owner配置。恢复返回后凭新凭据/根查询，不能只验证invalidate调用 |
| acknowledge删除前/事务提交后返回前 | 删除前所有外部store=B、pending存在；删除已提交则pending为空，即使调用方收到取消/失败 | 前者重放后删除；后者全量drain为no-op成功，不直接对不存在intent再次ack。data层重复ack按现合同会拒绝，不能误设为幂等成功 |

每个挂起边界至少有IOException与真实job.cancel两种故障。用CompletableDeferred确认到达边界后取消并join，再用新job恢复；禁止sleep。取消后检查gate可再次获得、后续阶段未越过注入点，并检查CancellationException未被转成成功。同步cache步骤可注入IOException/部分删除失败，并在它前后可挂起边界取消；不添加仅供测试的生产钩子。

## 建议最小用例组（按优先级）

1. **P0：保留#43原3个oracle并绑定当前修复输入重跑。** 追加pending快照与事件顺序：第一次失败Room=B且intent A→B；再次保存C必须先resume A→B、完成全部B后ack，再commit B→C，绝不commit A→C。原快照比较不放宽。再加一项磁盘Room＋真实DataStore全部重开后改C，证明不是同一对象中的偶然恢复。
2. **P0：Library阶段恢复表驱动组。** 六个阶段resume/playback-cache/sources/current/publish/ack，针对写前失败各一分支；sources/current/publish/ack再加“已提交但调用返回前异常”分支。每分支采用真实Room持久intent＋记录阶段的委托，断言上述矩阵和下游零调用；重建后recoverPendingMigrations两次，第一次全对齐、第二次无额外commit/ack。DataStore可用包装器在委托updateData前/后抛错；后抛错明确是调用边界故障模拟，不声称等同任一Android断电机制。
3. **P0：真实取消组。** commit后进入resume前、sources已写而current前、publish已写而ack前、ack真实提交后四个边界，用受控委托暂停并cancel。检查intent存在性按真实事务结果决定，而非只看异常类型；从新job/新实例恢复后不丢登记、不留旧身份、不重复迁移。此组与IO组独立，不能用主动throw IOException覆盖取消。
4. **P0：孤儿owner与无关owner控制。** 持久化owner a意图但server列表无a，另有合法owner z意图，a排序在先。调用全量recover及withStableLibrary，断言显式错误、a intent不被ack、不复活server、不重写业务数据，block不执行；记录z是否被阻断。当前for循环异常即退出，静态预期z会保留未恢复。对无关z的saveServer控制应可按owner恢复。要把“孤儿不阻断无关恢复”设为目标oracle需先定产品合同，当前实现不满足该目标，不能把静态预测说成已复现。
5. **P1：坏/错配配置恢复拒绝组。** 参数化非法JSON、target.id错、target.baseUrl错、server已为不同C、server在B但凭据/名称不等于target。每项要求失败发生在resume前，全部状态和intent保留，不调用cache或ack。另控制server完整等于target B可继续ack；server仍old A但非URL字段被外部改动的覆盖政策需明确，现代码允许恢复原target，不应擅自把它当正确用户意图。
6. **P1：恢复后的旧输入与新编辑组。** pending A→B时输入C及新凭据，成功结果必须是用户新target C；若恢复B本身再失败，则C尚未commit且用户可重试。addBook/removeBookSource以A旧URL进入恢复后应拒绝（不会重新注册A），deleteServer需先drain成功才删除；失败时不得半途消失owner。若pending目标B恰与另一个现存server重叠，当前complete入口没有调用requireUnsharedPrefixesLocked，需独立控制该异常持久状态，不能用saveServer跨owner测试替代。

这些是6组可参数化测试，不等于6个@Test或6个新增已确认bug。优先实现1–4即可建立主恢复链最小证据，5–6覆盖拒绝与入口合同。最小新fixture可复用app第三目标真实Room/书架/cache组合，但将Room与三个内存store替换成可重开的磁盘实现；另用轻量Library fixture做调用边界表驱动，避免每个分支都混入网络。

## 孤儿owner与扫描边界

Library第164行对不存在owner显式拒绝；全量drain按data层ownerId排序逐个执行且没有逐项catch。MediaScanTrigger.automaticScan在recover异常后直接return，不进入warm-up/scan；withStableLibrary也在drain后才执行block。因此孤儿在前可能持续阻止后续合法owner全量恢复及自动扫描，这是有源码依据的静态可用性疑点，尚未受控复现；没有证据表明正常deleteServer会制造孤儿，因为它先drain。孤儿来源应作为人工损坏/历史状态/外部写入假设明示，不能声称正常路径必然发生。

当前servers()/bookSources()/server()/list不自动drain；“所有读者只看到一致快照”并非该gate已实现的合同。若要求恢复中UI不展示中间态，应另外测试消费者或增加产品状态合同，不能把恢复最终一致性测试外推为UI原子发布。

本报告不建议直接吞掉孤儿错误或无条件ack：那会丢失已提交Room迁移的唯一恢复依据。先用上述最小用例固定“保留数据与intent、明确失败、无关owner可用性”的要求，再决定隔离/修复入口。未运行任何新测试，未验证设备、真实账户、多进程或断电。
