# 设备补测与夹具修正：#84–90

本批新增设备组件证据：WebDAV 浏览页 6/6、SAF 双注册根 1/1（含四个顺序阶段）、封面保存 3/3。第85批曾在封面夹具构造前置检查失败，业务执行为0；失败保留，没有改写成通过。全部使用 MuMu Android12/API32 的隔离验证包，没有使用物理手机或真实账户。原94项仍按各自覆盖范围保留未完成结论。

| 批次 | 结果 | 绑定和范围 |
| --- | --- | --- |
| #84 `round8-device-candidates-build-84` | app/test assemble PASS | 1125个构建输入无内容或集合漂移；归档1127源码文件（范围多根约束与架构文档）；真实DEX class_defs含六个新增候选/夹具及provider，安装后两包哈希核对通过。 |
| #85 `round8-device-cover-healthy-85` | 1个方法 FAIL，业务0 | 绑定#84。在 CoverSaveDeviceFixture 的 `canonicalFile == absoluteFile` 前置断言失败，尚未建立UUID业务目录、打开Room或调用CoverSaver。累计tar与此前#78字节相同，不新增业务文件。 |
| #86 `round8-device-webdav-browse-86` | 6/6 PASS | 绑定#84。四个主动取消组合、配置根独立边界、child→parent健康控制。 |
| #87 `round8-device-scanner-registration-87` | 1/1 PASS | 绑定#84。实际双树persisted grants、生产snapshot与真实scan/Room四阶段；不是四个独立JUnit方法。 |
| #88 `round8-cover-path-build-88` | app/test assemble PASS | 1125输入无漂移，归档1127路径。仅封面测试把filesDir归一为canonical基准并记录实际路径；app assemble UP-TO-DATE，AndroidTest Kotlin/打包真实执行。 |
| #89 `round8-device-cover-healthy-89` | 1/1 PASS | 绑定#88。真实PNG完整写入与真实Room提交先于旧图清理。 |
| #90 `round8-device-cover-failures-90` | 2/2 PASS | 绑定#88。真实输出I/O失败、私有SQLite触发器拒绝真实DAO提交；旧图、完整行、cache和marker保留，新PNG清理。 |

[候选落地清单](<../../../.device-validation/review-fixes-20261207/logs/round8-device-candidates-84/landing.json>)保存6个新增Kotlin文件及provider窄补丁的原/目标SHA。SCN-04主候选落地时仅去掉已知会触发Werror的冗余Unit返回消费；业务oracle不变。测试manifest、依赖、flavor、正式包、签名及发布配置未由本批修改。[#84安装核验](<../../../.device-validation/review-fixes-20261207/logs/round8-validation-84-install.json>)与[#88安装核验](<../../../.device-validation/review-fixes-20261207/logs/round8-validation-88-install.json>)均包含实际DEX定义和安装后哈希；类定义存在本身不替代方法执行。

| 工件 | app SHA-256 | test SHA-256 | 源码ZIP SHA-256 |
| --- | --- | --- | --- |
| [#84工件](<../../../.device-validation/review-fixes-20261207/round8-validation-84-artifacts.json>) | `0d1cd3cf01f398ed416df09cdf7e466a829af009a09fabfbd8bced5c623b87ba` | `0792fb5a2d88a094addf8dc8fdce95390de14037716b1c66c053554af62987d4` | `842c6a2aed01a106750d5aac2a811bb93201289a65368906177e066e3e11a6b5` |
| [#88工件](<../../../.device-validation/review-fixes-20261207/round8-validation-88-artifacts.json>) | `0d1cd3cf01f398ed416df09cdf7e466a829af009a09fabfbd8bced5c623b87ba` | `9941b262624cef6b535c7c9e40215399b04ed07cc70312c3df0ca995e7d0fad1` | `47381a5ea377f0abd348bfb55c9fdddfc7c43aaabff1ede557b3349e84b8c9ee` |

浏览页使用真实生产 Screen→ViewModel→Library→Client、Keystore、独立服务器DataStore与loopback HTTP。[结构化审查](<../../../.device-validation/review-fixes-20261207/logs/round8-device-86-87-evidence-review.json>)核验6个新UUID，每个一份业务JSON、浏览生命周期和借用owner生命周期，共6份case与12份生命周期报告；实际服务器文件各一行且加密密码非空。四个UI05场景均在A请求挂起后点真实up，确认A完成且取消，再放行并确认B成功或Auth错误后，才释放A dispatcher。`deliveredStaleResultVerified=false`，不能把尝试写入已取消Call的响应称作送达VM的旧结果，也不覆盖备份目录选择器。UI06在配置根独立up三次仍只有一条初始PROPFIND，不由额外新请求掩盖边界。父请求失败时保留最近成功sub路径及内部entries，真实错误视图隐藏entries，这是当前生产行为。

浏览 teardown 均确认Compose卸载、嵌套graph恢复、浏览Job取消完成，随后原owner六个已知Jobs停止、HTTP dispatcher/server/Room关闭。新测试在UI未确认卸载、图冲突、未知owner或join失败时保留依赖，不会在finally无条件关闭。10秒只限定join阶段，不保证整体关闭硬时限或任意多线程close。

SAF用例以普通验证UID `10056` 调用真实ContentResolver，与provider/control UID `10057` 分开；未授予MANAGE_DOCUMENTS或用shell身份读取业务。先拒绝已有授权，再只申请900/100两棵树。四阶段真实快照和扫描结果为：

| 阶段 | registered / resolved / unresolved | A子枚举增量 / B子枚举增量 | Room A / B |
| --- | --- | --- | --- |
| healthy-both | A+B / A+B / 空 | 2 / 2 | active / active |
| lost-A-grant | A+B / B / A | 0 / 2 | active / active |
| removed-A-registration | B / B / 空 | 0 / 2 | inactive / active |
| re-registered-A | A+B / A+B / 空 | 2 / 2 | active / active |

每阶段直接DAO核对完整BookContent，位置一直为42000/17000、currentChapter不变；失授权时实际查询A必须SecurityException。生命周期记录4个Jobs停止、Room关闭和仅本例900/100授权释放。章节metadata是预置的缓存输入；borrowed CoverScanner只接收固定空列表，不能外推新媒体解析、封面流程或完整导入导航。

第85批路径失败的归因最初只是推测；shell `readlink -f`当时不足以确认。第89/90批Java证据随后明确记录 `filesDir=/data/user/0/app.timbre.audiobook.validation/files` 而 `canonicalFilesDir=/data/data/app.timbre.audiobook.validation/files`，据此确认原夹具错误拒绝Android路径别名。修后仍校验UUID目录归属，没有删掉隔离检查。[封面结构化审查](<../../../.device-validation/review-fixes-20261207/logs/round8-device-cover-89-90-evidence-review.json>)核验三个独立UUID、逐条标签事件、真实SQLite文件和PNG字节：健康最终一张完整蓝图及user marker；SQLite失败保留完整红图与原两类marker，蓝色暂存图已清理；输出失败保留旧红图/generated marker和原普通文件阻塞器。三例均在 `db.close()` 返回且 `!db.isOpen` 后记录关闭成功。

封面 `Bitmap.compress(...) == false` 仍只有宿主MockK证据；本批不使用异常或recycled Bitmap代替这个设备分支，也不提供编辑界面错误呈现、进程死亡或断电保证。CoverSaver生产代码本批未修改。

所有tar是累计归档，只对新label、新UUID及相对上一批不存在的路径计入本批；结构化审查验证原始runner方法、tar成员和APK哈希。设备与宿主壁钟没有假定同步，不用原始设备epoch直接对宿主窗口判断归属。[浏览/SAF核验脚本](<../../../.device-validation/review-fixes-20261207/logs/round8-device-candidates-84/review_device_86_87.py>)和[封面核验脚本](<../../../.device-validation/review-fixes-20261207/logs/round8-device-candidates-84/review_cover_89_90.py>)保留了实际执行的审查逻辑。#76既有设备结果仍绑定#76，不能因后来构建含#79清理或章节修复而更换旧证据绑定。
