# BSH-02 data 独立固定点

状态：源码 READY/FREEZE，尚未收到本批构建或执行结果。该固定点独立于已冻结的 SCN-04、DATA-01/04 和 claimer；本批未改它们。

## 已确认合同

- 根规范化沿用原 Room 迁移规则：`trim().trimEnd('/')`，只接受 HTTP(S)。匹配必须为根本身或 `oldRoot/` 后代；相邻 `/dav2` 不属于 `/dav`，不同 scheme 不匹配。
- 规范化相同根是 no-op。不同根若任一为另一根的 `/` 后代，在 Room 或书架写入前拒绝；不支持祖先/后代地址迁移，不声明所有合法地址都可以迁移。调用方沿既有错误路径展示 SaveError。
- Room 同一事务先迁移内容、章节、书签；事务失败则全回滚，不能调用书架成员迁移。
- Room 提交并刷新仓库缓存后，每次调用书架成员迁移，即使 Room 已经没有旧行。书架失败继续传播，使 WebDavLibrary 尚未发布新服务器地址；重试完成剩余书架步骤。
- Room 和 Shelf DataStore 是两个持久化阶段；书架失败不回滚已提交的 Room。正常互不包含的根可幂等重试，没有跨文件原子性、journal 或 schema 承诺。
- 书架目标已有有效 folder 归属时保留目标；目标无有效归属时继承旧归属；清除旧 key，不改 folder 定义、顺序或无关成员。此算法由 transport 的真实 ShelfCollectionsStore 实现。

## data 所有文件

- [ShelfFolderImporter](../../../core/data/api/src/main/kotlin/voice/core/data/folders/ShelfFolderImporter.kt)：新增必需 `suspend fun migrateRemoteUrls(oldPrefix: String, newPrefix: String)`，无默认空实现；KDoc 写明归属冲突、重试及 overlap 前置。
- [RemoteUrlMigration](../../../core/data/api/src/main/kotlin/voice/core/data/repo/RemoteUrlMigration.kt)：更新公开合同，区分 Room 原子提交与后续书架阶段。
- [RemoteUrlMigrationImpl](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationImpl.kt)：必需第三依赖 `ShelfFolderImporter`；入口双向 overlap guard；Room → invalidateCaches → migrateRemoteUrls，书架错误不捕获。
- [RemoteUrlMigrationTest](../../../core/data/impl/src/test/kotlin/voice/core/data/repo/RemoteUrlMigrationTest.kt)：原进度/章节/书签断言保持，增加显式记录型 owner 和一次新调用断言以适应必需依赖。
- [RemoteUrlMigrationShelfRegressionTest](../../../core/data/impl/src/test/kotlin/voice/core/data/repo/RemoteUrlMigrationShelfRegressionTest.kt)：新增七项聚焦测试，使用真实内存 Room 和真实仓库；记录型 owner 仅验证协作时序/传播，不代替 Shelf DataStore 算法或设备业务验证。

新增七项分别覆盖：

1. 真实章节目标主键 UNIQUE 冲突，使先发生的 content rewrite 回滚，数据库/缓存保持，Shelf 零调用。
2. Shelf IOException 原样传播；owner 调用时真实 DB 和缓存已刷新；Room 旧行消失后仍补调；完成后重复执行不再改变 Room 内容、章节和书签。
3. 规范化根传给双方；只迁移精确根及 slash 后代，保留相邻根、不同 scheme 和本地文件。
4. 相同规范化根两阶段 no-op。
5. 迁往旧根后代前置拒绝，Room 未变且 Shelf 零调用。
6. 迁往旧根祖先前置拒绝，Room 未变且 Shelf 零调用。
7. `/dav` → `/dav2` 允许，已有邻根书籍和进度保留。

## 验证与装配边界

最终定向 `git diff --check` 无空白错误，新测试源文件已完整复核。Gradle 和设备由 lead 独占，因此新增七项与更新后的原一项尚未执行，不能标绿。建议最窄命令：

```powershell
.\gradlew.bat :core:data:impl:testDebugUnitTest --tests 'voice.core.data.repo.RemoteUrlMigrationTest' --tests 'voice.core.data.repo.RemoteUrlMigrationShelfRegressionTest' --offline --console=plain --max-workers=2
```

transport owns ShelfCollectionsStore 实现、八项 feature focused tests、app 仪器中显式真实 owner 装配和额外 overlap 设备用例。其报告原四条设备 oracle 保持；实际执行证据以 lead 归档日志为准。WebDavLibrary 保留八参构造；生产没有默认空 owner、旧两参 fallback 或全局 rootGraph 查找。
