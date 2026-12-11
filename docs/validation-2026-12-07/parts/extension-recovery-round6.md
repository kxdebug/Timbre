# EXT-02 启动恢复修复（Round6）

状态：已亲读 lead 归档结果：#24 清理故障单例 1/1 PASS；#25 完整扩展模块 31/31、引擎 57/57，合计 88/88 PASS，其中启动恢复 17/17 PASS。新冻结 APK 的 healthy 新进程控制与指定提交前窗口的真实 force-stop→新 PID 恢复均通过，覆盖范围见下文；旧业务红和首轮夹具前置失败继续保留。**本代理只核验归档并更新本文，未执行 Gradle、ADB 或设备用例。** 已读 [根约定](../../../AGENTS.md) 与 [架构](../../architecture.md)。本轮未改源码、测试、设备 fixture/oracle 或总台账。

## 已核实的故障与修复边界

亲读 [baseline 主控结果](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-587c9a8a-5268-4c73-8de9-24ddd767b726/controller.json) 1998–2250：相同冻结 APK 的 healthy 前置通过；真实 v2 `DataStore.updateData` transform 还未返回持久化时外部 force-stop，原 PID 15285 消失、`postStopExportVerified=true`，新 PID 15440 读取已提交 v1 注册表，但 live 为 v2，fresh Android QuickJS 打开注册的 `old.js` 报 ENOENT。它是指定窗口的真实业务红。原安装异常 `catch` 只处理当前进程异常，进程被杀不会执行该分支。

本修复让已提交注册表继续作为唯一提交判据。候选 `InstalledExtensionPackage` 在切换任何文件前写入 `extensions/.<id>.pending.tmp`，文件 `fd.sync()` 后同目录 rename 发布为 `.pending`。候选 `installedAtMillis` 使用 `max(now, previous + 1)`；同 manifest/version/script 路径但脚本字节不同的重新导入也能区分是否已提交，未新增注册表字段。上次代次为 `Long.MAX_VALUE` 时拒绝继续安装而不溢出。

- pending 代次与已提交条目匹配：验证 live，再清 backup/staging/pending；清理失败不回滚已提交新版。
- 未提交、backup 存在：先验证 backup 的 manifest 与注册项一致且引用脚本存在，再删除候选 live 并 rename backup 回来。
- 未提交、backup 不存在：验证原 live，涵盖尚未第一次 rename 及恢复已 rename 回来但尚未删除 pending 的窗口。
- 恢复 pending 最后删除；中途再次中断可重复执行。读取或验证失败时保留现场并传播 IOException。
- 旧实现没有 pending 的异版本遗留 backup 可依据完整 manifest 恢复；若 live 和 backup 都匹配同一 manifest，则无法知道哪份字节对应提交，保留两份并报错，不猜测清理。
- 首次安装未提交时移除其未注册候选；若此前有未注册目录，事务保存 `hadDirectory` 并保留或恢复该目录。

## 文件

| 文件 | 变更 |
| --- | --- |
| [ExtensionManager.kt](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionManager.kt) | 原 Mutex 内恢复读取及所有 mutations；持久事务包住 rename 与 registry commit；异常后重读实际 registry 决定恢复，提交后清理位于提交 catch 外；单调安装代次；保留原 NonCancellable 提交保护。 |
| [ExtensionStore.kt](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionStore.kt) | 为真实 package DataStore 添加文件恢复 DataMigration；首次直接 `packagesStore().data` 订阅也先恢复；migration 原样返回 registry，`cleanUp()` 无动作。 |
| [ExtensionInstallRecovery.kt](../../../core/extension/src/main/kotlin/voice/core/extension/ExtensionInstallRecovery.kt) | 内部事务记录、受限文件路径、恢复与清理，全部文件恢复在 IO dispatcher 执行。 |
| [ExtensionStartupRecoveryTest.kt](../../../core/extension/src/test/kotlin/voice/core/extension/ExtensionStartupRecoveryTest.kt) | 新增 17 个宿主磁盘布局/存储故障场景；首轮 16 PASS / 1 夹具前置失败保留；修正后 #24 故障单例 1/1 PASS，#25 整类 17/17 PASS。 |

保留 `ExtensionManager(Application, ExtensionStoreFactory)`、`packagesStore$delegate` lazy 字段、`packagesStore()`、`installed()`、`packageDir()` 及设备反射/原断言合同；没有修改现有两条 [提交异常回归测试](../../../core/extension/src/test/kotlin/voice/core/extension/ExtensionInstallCommitRegressionTest.kt)。

## 首轮实际宿主结果与夹具修正

亲读 [原提交回归 XML](../../../.device-validation/review-fixes-20261207/logs/round6-pb07-ext02-fixed-focused-21-junit/core/extension/testDebugUnitTest/TEST-voice.core.extension.ExtensionInstallCommitRegressionTest.xml)：2/2 PASS。[启动恢复 XML](../../../.device-validation/review-fixes-20261207/logs/round6-pb07-ext02-fixed-focused-21-junit/core/extension/testDebugUnitTest/TEST-voice.core.extension.ExtensionStartupRecoveryTest.xml)：17 方法、16 PASS、1 FAIL，唯一失败在 `mockkStatic(File::deleteRecursively)` 注册时抛 `KotlinReflectionInternalError`，还未执行 install 或清理故障 oracle。这是夹具前置失败，不能计业务红。

用只读 `javap` 核对本机 Kotlin stdlib 2.4.20：`kotlin.io.FilesKt` 继承 `kotlin.io.FilesKt__UtilsKt`；`deleteRecursively(File)` 实际声明在后者。已构建的生产 `ExtensionInstallRecovery.remove` 调用指令为 `invokestatic kotlin/io/FilesKt.deleteRecursively`，JVM 继承解析落到该实现类。本轮将 MockK 注册和解除都改为实际承载类字符串 `"kotlin.io.FilesKt__UtilsKt"`，绕开失败的 Kotlin 函数引用解析。故障返回 `false`、安装/注册表/新版/backup/pending 断言全部原样保留，生产源码不变。新拦截方式已在 #24 单例及 #25 整类真实执行通过；首轮注册前置失败的原 XML 不改写。

## 后续实际宿主回归

亲读下列命令 metadata、JUnit 索引及对应 XML；均由 lead 执行，Gradle exit 0，XML failures/errors/skipped 均为 0。#24 是同一故障方法的定向重跑，#25 是完整模块重跑，计数分别保留，不把重复运行相加当作不同场景。

| 批次 | 实际方法与结果 | 归档 |
| --- | --- | --- |
| #24 `round6-ext02-cleanup-fixture-24` | 只选 `EXT02_cleanupFailureAfterRegistryCommitNeverRollsBackTheCommittedFiles`，1/1 PASS；已越过原 MockK 注册前置，执行提交后清理失败保留新版及随后恢复清理断言。 | [命令 metadata](../../../.device-validation/review-fixes-20261207/logs/round6-ext02-cleanup-fixture-24.json)、[原始 XML](../../../.device-validation/review-fixes-20261207/logs/round6-ext02-cleanup-fixture-24-junit/core/extension/testDebugUnitTest/TEST-voice.core.extension.ExtensionStartupRecoveryTest.xml) |
| #25 `round6-extension-full-25` | `core:extension` 31/31 PASS＝原提交 2＋Manager 5＋Backend 7＋StartupRecovery 17；`core:extension-engine` 57/57 PASS；合计 88/88。 | [命令 metadata](../../../.device-validation/review-fixes-20261207/logs/round6-extension-full-25.json)、[逐例 XML 索引](../../../.device-validation/review-fixes-20261207/logs/round6-extension-full-25-junit/summary.json)、[StartupRecovery 17 原始 XML](../../../.device-validation/review-fixes-20261207/logs/round6-extension-full-25-junit/core/extension/testDebugUnitTest/TEST-voice.core.extension.ExtensionStartupRecoveryTest.xml) |

#25 引擎 57 方法为 CryptoOps 7、Sm4 4、XChaCha20 4、JdrArchive 13、JdrDirectoryBudget 3、JsSourceEngine 8、QuickJsSpike 6、SampleSources 2、SandboxHttpWire 10，已与 9 份 suite XML 头逐一核对。完整执行命令为：

```powershell
.\gradlew.bat ':core:extension:testDebugUnitTest' ':core:extension-engine:test' --offline --console=plain --max-workers=2 -q
```

新 17 方法覆盖：直接订阅并保留注册表原始字节、两次 rename 窗口与发布前半写 tmp、提交后遗留清理、同 manifest 同路径的未提交/已提交内容、恢复删候选后中断与恢复 rename 后中断/幂等、坏 backup/坏 pending 无写入、legacy 异版本恢复与 legacy 同 manifest 歧义拒绝、初装未提交、修改 sourceEnabled 前恢复、未来时间戳单调代次、提交后 backup 删除 false 故障不回滚。它们手工构造生产所需磁盘布局，属于已通过的宿主组件/故障模型；删除 false 为局部 MockK 静态故障注入，不能外推为 Android 实际存储故障或各窗口均已真实 kill。

## 新冻结 APK 的真实设备回归

两组主控均绑定 implementation `round6-recovery-integrated`，从安装路径核验 prepare、停止前、reopen 前及 reopen 后的相同工件：

- app SHA-256：`6f2d78f65e36fa1f9fcc2d6adc72e74af73eb7a3753b3b4e64928406d7c5bf5d`。
- test SHA-256：`01ea6933136488da0a3d91af718633a9740618fab479e0b3081098e8cf568e3e`。

亲读两份 controller 的 APK 绑定、检查点、停止与导出顺序、reopenReport，以及 prepare/reopen 原始 runner 输出和 reopen-passed 标记：

| case | 实际结果与边界 | 证据 |
| --- | --- | --- |
| healthy `bed753aa-181f-4282-acbe-f24dec5802f9` | prepare 在 PID 18617 正常提交 v1→v2，runner `OK (1 test)`；新 PID 18752、startTicks 不同，reopen 也 `OK (1 test)`，registry/live 均为 `2.0.0`，fresh Android QuickJS 返回本 case 的 `..._V2`，无 provider 异常。该组为完成提交后的新进程健康控制；主控停止前 pidof 已空，不声称该 PID 是在活动事务中被杀。 | [controller](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-bed753aa-181f-4282-acbe-f24dec5802f9/controller.json)、[prepare](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-bed753aa-181f-4282-acbe-f24dec5802f9/prepare.txt)、[reopen](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-bed753aa-181f-4282-acbe-f24dec5802f9/reopen.txt)、[reopen-passed](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-bed753aa-181f-4282-acbe-f24dec5802f9/reopen-passed.json) |
| interrupted `a0a9db2c-c169-4a20-b44f-04d9b8a14e77` | 同 APK healthy 前置绑定成功；PID 18877 的 gate 在真实 v2 DataStore transform 返回持久化前，`registeredVersion=1.0.0`、`candidateVersion=2.0.0`、`candidateReturnedToRealPersistence=false`。主控真实 force-stop 验证包并确认旧 PID 消失，`postStopExportVerified=true`，先导出终止现场后才新 PID 19036 reopen。reopen `OK (1 test)`，registry/live 回到 `1.0.0`，fresh Android QuickJS 返回本 case 的 `..._V1`，无 provider 异常。 | [controller](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-a0a9db2c-c169-4a20-b44f-04d9b8a14e77/controller.json)、[prepare](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-a0a9db2c-c169-4a20-b44f-04d9b8a14e77/prepare.txt)、[reopen](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-a0a9db2c-c169-4a20-b44f-04d9b8a14e77/reopen.txt)、[reopen-passed](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-a0a9db2c-c169-4a20-b44f-04d9b8a14e77/reopen-passed.json) |

中断组被杀等待方法的 runner 是 `Process crashed`、没有终态；主控明确 `waitingMethodCountsAsPass=false`，它是受控终止步骤，**不计一条 PASS**。只有新 PID 的 reopen 方法是一条通过的业务回归。健康组两个正常方法与中断组一个 reopen 方法分别判读，不能写成四方法全 PASS。

中断组 [checkpoint 快照](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-a0a9db2c-c169-4a20-b44f-04d9b8a14e77/checkpoint-snapshot.json) 与 [恢复后快照](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-a0a9db2c-c169-4a20-b44f-04d9b8a14e77/reopen-after-snapshot.json) 中 registry 都是 380 bytes、SHA-256 `eec17942c63449dcab3eb7bbd5d0bf172faab4cd23a25f0787e751e233c42908`；reopen 原 oracle 同时核对注册表字节、已注册脚本内容和 QuickJS 执行结果。成功对应的真实 kill 窗口严格限于：**旧 live→backup 与 staging→新 live 两次 rename 均完成之后，v2 registry transform 返回真实持久化之前**。早期 rename、pending 半写、恢复自身再次 kill、同版本重导入、提交后清理故障目前只有上述宿主覆盖；不将它们标成设备 kill 全窗口通过。

旧 [baseline 业务红](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-587c9a8a-5268-4c73-8de9-24ddd767b726/controller.json) 与修复前整合 e5f4 的 [业务红 controller](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-dff36419-b05f-4e49-a4fb-ec66606b6cff/controller.json)、[reopen ENOENT](../../../.device-validation/review-fixes-20261207/logs/EXT02-crash-dff36419-b05f-4e49-a4fb-ec66606b6cff/reopen.txt) 保持原分类。e5f4 与新 6f2d 使用同一个上述 test SHA，均有各自同 APK healthy 前置；新绿仅新增其冻结实现的结果，不覆盖旧红或首轮 MockK 前置失败。

## 已知边界

- 实际设备通过限于上文指定的应用私有目录进程中断窗口及健康新进程控制，不声明覆盖设备断电、文件系统崩溃或目录 rename 的持久化屏障；仅 pending 文件做了 fd.sync。
- 现有 serializer 对坏 registry 返回空列表的行为未改。本修复不保证坏注册表恢复，也不把它当可推导最后一次提交的记录。
- 没有引入跨进程文件锁；沿用单进程 AppScope manager 与唯一 DataStore 的模型。恢复失败会阻止读取，保留副本供诊断。
- 旧版本没有 pending 且两份 manifest 都相同的未提交同版本更新无法可靠判定，明确报错保留。
- 本代理此前运行过 `git diff --check -- core/extension`（exit 0，无输出）和只读 javap；本次只核对归档并更新本文，没有运行 Gradle、ADB，也未改源码或测试。#24、#25 和两组设备回归均为 lead 实际执行的结果；本文不把宿主覆盖和该单个设备中断窗口合并为全部故障窗口已验证。
