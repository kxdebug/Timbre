# Round8 目录、缓存与扫描组件补测：#91–100

本阶段继续原94项验证，没有宣称全部闭环。全部设备方法运行于MuMu Android12/API32的隔离验证包，未使用物理手机或真实账户。

| 批次 | 实际结果 | 范围与证据 |
| --- | --- | --- |
| #91 | AndroidTest编译失败，业务0 | 旧assertDoesNotExist import无法解析，1127输入无漂移。 |
| #92 | 构建、归档、安装身份通过 | 删除无效import及该Unit调用的冗余绑定；1127输入、1129源码归档；未改生产。 |
| #93 | 8/8设备方法通过 | UI07加载/失败禁止提交、重复提交与健康控制6例；UI05主动取消2例。8UUID、8业务JSON、16生命周期及真实target文件审查通过。 |
| #94 | AndroidTest编译失败，业务0 | Matroska夹具尾Unit被Werror阻断，1132输入无漂移。 |
| #95 | 构建、归档、安装身份通过 | 删除多余Unit；1132输入、1134源码归档，新增类及MKA资产验证。 |
| #96 | Matroska 2/2设备通过 | 本地与认证loopback远端完整标签/章节相等，嵌入封面非空字节相等；16字节seek控制。 |
| #97 | 缓存页2/2设备通过 | 真实span清理65536→0；同一页面容量操作刷新使用量65536→98304，并落盘512MiB配置。 |
| #98 | 构建、归档、安装身份通过 | 新增SCN06/07/12测试；1135输入无漂移、1137源码归档。 |
| #99 | SCN12 2/2设备通过 | 首个HTTP503后同书同章节元数据重试成功；健康无封面结果缓存，二次不再GET。原始文件及最终SQLite、媒体和生命周期已独立审查通过。 |
| #100 | SCN06/07 3/3设备通过 | 旧三章中B失败、新增D/E后保留旧B及321位置，再同URI恢复；500章中020失败与500章全健康控制。原始文件及最终SQLite、媒体和生命周期已独立审查通过。 |

[#93结构化证据](<../../../.device-validation/review-fixes-20261207/logs/round8-device-folder-93-evidence-review.json>)与[#96–97结构化证据](<../../../.device-validation/review-fixes-20261207/logs/round8-device-96-97-evidence-review.json>)均已执行通过。归属以新label/UUID、前一tar路径差集、真实安装APK和成员hash为主，不假定宿主与设备壁钟同步。

目录用例核对真实DataStore完成更新、serializer writeTo、文件读回与GoBack命令，不证明物理写次数或NavDisplay实际pop。UI05只覆盖主动取消，未证明取消后的旧结果已送达VM。缓存预置经真实SimpleCache/CacheDataSink写合成字节，不代表网络播放缓存、淘汰、关闭缓存、预取或进程死亡。

SCN06/07在设备执行中逐次publication/commit直接查询Room并断言，但归档只有阶段聚合记录，没有每次中间行的完整快照；不能用最终SQLite独立重建每次中间提交。SCN07直接测试章节发布，不保存BookContent，不冒称完整扫描事务。SCN12采用本地BookId和loopback章节的混合组件身份，不覆盖远端文件夹优先级或SAF-open故障。

| 工件 | app SHA256 | AndroidTest SHA256 |
| --- | --- | --- |
| [#92](<../../../.device-validation/review-fixes-20261207/round8-validation-92-artifacts.json>) | `0d1cd3cf01f398ed416df09cdf7e466a829af009a09fabfbd8bced5c623b87ba` | `787af6968f7966e319865ece4fad555f9f671f8a51eef6e44ab341c11c02af74` |
| [#95](<../../../.device-validation/review-fixes-20261207/round8-validation-95-artifacts.json>) | `0d1cd3cf01f398ed416df09cdf7e466a829af009a09fabfbd8bced5c623b87ba` | `27d42ea8ea74748598938da603afa602663ce8ca20ee823dd4c2f8137d67937d` |
| [#98](<../../../.device-validation/review-fixes-20261207/round8-validation-98-artifacts.json>) | `0d1cd3cf01f398ed416df09cdf7e466a829af009a09fabfbd8bced5c623b87ba` | `d63c915f811f04a394104b8eddb6ae92b8f7bca37175b4fbc03d172f5cf6ddc4` |

统一矩阵已登记至#125，[登记与幂等核验](<../../../.device-validation/review-fixes-20261207/logs/round8-ledger-through125d.json>)通过；#101–105仅补宿主取消释放证据，原94项状态未改变。SCN-06、SCN-07、SCN-12已由#100登记为设备组件回归通过，额外检查仍待完成。台账早期阶段重建产生虚假状态回退的问题已修复为只记录完整生成前后的最终状态变化，已有历史不删除。Windows CRLF原始文件hash与登记器规范化文本hash分开核对。

[SHUI03真实Play评分对话框](<shui03-device-106-115.md>)已构建并实际设备运行：#113为3/4，#115补同步/选中状态观测和独立触摸后5/5，#117显式OnClick后6/6，均恢复正常#98验证包。#113直接提交expected2/actual5的根因仍未确定；不将新绿归因为已证夹具错误。[#118–125设备补测](<device-components-round8-118-125.md>)另覆盖目录迟到结果的active-old代次探针、PB01真实服务销毁及EXT02真实进程中断恢复。SET03 encoder=false设备分支、CLOUD02厂商分页合同、OL10真实CDN以及各项完整应用流程等原有限制继续保留。[CoverExtractor取消释放](<cover-extractor-owner-review.md>)已确认属于初始基线既有、原94未单列的问题，#103→#104宿主红绿与#105模块139/139通过；尚无该非Matroska取消路径的设备证据。
