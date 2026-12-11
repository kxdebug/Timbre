# Round11：删除未使用的 intent 实体转换方法

本次只删除 [intent 实体](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/internals/RemoteUrlMigrationIntentEntity.kt>) 中没有消费者的 `toIntent()` 普通方法及其 import。保留 data class 字段、构造器、主键、唯一索引与 Room 注解；schema62 未改变。

依据是 [post73 全量非测试差异审查](<baseline-diff-audit-round8-post73.md>) 的 C-post73-01，加 lead 对 core、app、features、navigation Kotlin 调用的复核。实体本身仍由 AppDb 和 Room DAO 使用，升级测试也读取其字段；只清理普通方法，没有据直接构造调用少而删除框架入口。该方法没有 TypeConverter、注入或序列化入口注解，生产迁移读取 raw SQL 后直接构造业务 intent。

[精确增量 JSON](<cleanup-round11-post76-entity-delta.json>) 和 [差异](<cleanup-round11-post76-entity-delta.diff>) 对比 build76 的 1,120 个归档源码路径，唯一变化是此文件。原 hash `147cb49647b8c110019ec63ae7047f9d8b1a79f89d86dbfeb700631d55d87ea7`，当前 hash `7f940f8e7422e8261d24d28ce2cdd4f981a2a1a549a98f07b63b2195108bad47`；708→430 bytes。增量 diff SHA-256 为 `2e6127b3fc5cc4ab2d1bd713b8285bcec2c51d210f33edac3de1969776494d84`。该比较的路径范围是归档清单，不替代新增路径清点。

#79 [原始命令及时间](<../../../.device-validation/review-fixes-20261207/logs/round8-intent-helper-cleanup-79.json>) 为 `:core:data:impl:testDebugUnitTest --tests voice.core.data.repo.RemoteUrlMigrationDurableRegressionTest --tests voice.core.data.regression.RemoteMigrationUpgradeRegressionTest --offline --console=plain --max-workers=2`。运行窗口是 2026-12-07 09:01:54.071627–09:02:33.604875 UTC（17:01:54–17:02:33 UTC+08），exit0；KSP、生产及单测 Kotlin 编译真实执行。

[本次 XML 汇总](<../../../.device-validation/review-fixes-20261207/logs/round8-intent-helper-cleanup-79-junit/summary.json>) 为 **12/12 PASS**（durable9、upgrade3），两份 XML 时间戳分别为 09:02:13.506Z 和 09:02:13.504Z，均落在本批窗口。 [输入核验](<../../../.device-validation/review-fixes-20261207/round8-intent-helper-cleanup-79-source-verification.json>) checked1118，changed/added/removed 均为空。没有为纯未使用方法删除增加镜像实现测试。

#77/#78 的设备结果仍绑定 [build76 源码及 APK 清单](<../../../.device-validation/review-fixes-20261207/round8-validation-76-artifacts.json>)，不把这些旧 APK 声称包含本次清理。此批只证明对应宿主编译与持久/升级回归通过，不代表其他94项或章节 Flow 订阅疑点完成。
