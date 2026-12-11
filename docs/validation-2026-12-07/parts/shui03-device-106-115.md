# SHUI03 真实Play对话框设备验证：#106–117

真实生产评分对话框已在MuMu Android12/API32的隔离承载中实际运行。#115五项、#117六项组件用例均通过，正常#98验证app/test已恢复并核验；#117新增显式SemanticsActions.OnClick选择及提交且不注入触摸。#113原视觉控制的expected2/actual5失败保留，根因未确定。这里不宣称完整应用导航、TalkBack播报、Google Play接口或物理手机验证通过。

## 批次及原始证据

| 批次 | 结果 | 范围 |
| --- | --- | --- |
| #106 | [构建失败](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-build-106.json>)，业务0 | PowerShell拆开未整体引用的Gradle属性参数。 |
| #107 | [构建失败](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-build-107.json>)，业务0 | AGP配置API不适用。 |
| #108 | [构建失败](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-build-108.json>)，业务0 | strings模块sourceSets类型转换失败。 |
| #109 | [构建失败](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-build-109.json>)，业务0 | 离线解析缺旧okio版本；随后使用项目已有okhttp alias对齐依赖，未升级版本。 |
| #110 | [构建失败](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-build-110.json>)，业务0 | Java附加目录未把真实生产Kotlin副本纳入编译。 |
| #111 | [构建失败](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-build-111.json>)，业务0 | AGP内置Kotlin不存在所用main sourceSet；改为Android Kotlin源集合。 |
| #112 | [构建通过](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-build-112.json>) | APK实际定义真实生产对话框及测试类，签名和包身份核验通过。 |
| #113 | [设备4项，3通过/1失败](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-113-instrumentation.txt>) | 两项目标及拒绝控制通过；按索引点击后直接提交得到5而非2。4UUID、3个oracles-reached；finally恢复正常#98通过。 |
| #114 | [构建通过](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-build-114.json>) | 保留原索引点击及expected2，新增几何、点击后idle/selected断言和独立真实触摸方法；生产对话框不变。 |
| #115 | [设备5/5](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-115-instrumentation.txt>) | 5个新UUID及5个oracles-reached，节点按1→5排列；点击/触摸第二星后唯一选中2，提交2；拒绝1次且不提交。 |
| #116 | [构建通过](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-build-116.json>) | 原五例不变，新增显式OnClick语义动作；25项输入及集合三阶段无漂移。 |
| #117 | [设备6/6](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-117-instrumentation.txt>) | 6个新UUID/oracles；额外无触摸OnClick选择与提交均成功，唯一selected2、提交2；正常#98恢复与独立归档审查通过。 |

[#115运行记录](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-115.json>)与[独立归档审查](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-115-evidence-review.json>)同时核对原始runner、每方法UUID事件、tar成员hash及旧新成员差集。#115 tar SHA256为`70ca91e6b5d576ad8ef5c3a04268f090544119d043be280685dcdf5ba934dd8f`；#113 tar为`b34a48f1b8eeb4fe5a678aa3b5b52b7c8dbf5e0dcfd27ebd769a071f52d1337a`。tar含历史验证文件，只有与本label匹配的新UUID算本批执行。

#115中按名称定位后调用performClick的用例与按屏幕位置performTouchInput的用例分别记录。不能仅凭方法名把performClick称为已验证的TalkBack action。#117另以显式SemanticsActions.OnClick调用第二星和提交按钮的动作函数，检查两次返回true、唯一selected2及submitted2，源码未调用触摸API。六项运行、6UUID/oracles及点击后语义树均见[#117独立审查](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-117-evidence-review.json>)；tar SHA256为`2ce38516706df46787774a1f85d46179a260ee9f78ca569af57552a431ea7d3b`。这项动作证据仍不代表TalkBack实际播报或焦点遍历。

[当前承载清单](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/manifest.json>)保存#112/#114/#116三个列举输入源码ZIP的路径和hash，分别为18/25/25文件。测试源码各自冻结，旧112/114不受后续六例版本影响；这些ZIP只含所列输入，不是完整仓库或依赖归档。#116 app仍与#112相同，test为`2ac04df71d876f8fbe78e479fde373d134cc0cc0acecec0f6d1839b99678a4da`；构建后、设备前后25输入与集合均无漂移。

#113语义树已有1→5顺序，不能把其失败归为节点乱序。#115在同生产对话框上增加同步和中间状态观测后通过，证明这些具体路径可工作；它未证明原直接提交失败必为测试夹具错误，也没有修改expected2来取得通过。

## 输入与安装身份

#112/#113核对的是[18个列举输入](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/round8-shui03-build-112-inputs.json>)；没有额外文件集合检查。旧[source-inputs](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/source-inputs.json>)中的not_compiled_not_installed_not_run是原冻结时间的状态，不代表当前运行结论。

#114使用[25项清单](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/round8-shui03-build-114-inputs.json>)，范围为排除build/.gradle/.kotlin/.idea的承载文件、原资源树、生产对话框、版本目录、wrapper及指定验证工具。[构建后](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/round8-shui03-build-114-after-build-verification.json>)、[设备前](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/round8-shui03-build-114-before-device-verification.json>)、[设备后](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/round8-shui03-build-114-after-device-verification.json>)均为25项且changed/added/removed为空。该范围不是完整主工作区冻结。

生产[AskForReviewDialog](<../../../features/review/play/src/main/kotlin/voice/features/review/AskForReviewDialog.kt>)与编入承载的副本逐字节相等，SHA256为`412fd355a1075f6f49e36874942eb4c70eb563330093ca7c64f060e08279de9f`。#114 app与#112相同：`c532cc7c52866bc710c0cb00174bb182ac50cc6d96bc6845beb2bd1d40131725`；#114 test为`7afd2dbabbb485c57c399b738990161de9732349cf23755e06126b14bef7fde7`。实际DEX class_defs、包名、versionCode及相同签名均由运行器检查。

仅以install -r -t覆盖已授权的app.timbre.audiobook.validation及其.test，没有uninstall或clear。#113和#115均恢复正常#98 app SHA256 `0d1cd3cf01f398ed416df09cdf7e466a829af009a09fabfbd8bced5c623b87ba`、test SHA256 `d63c915f811f04a394104b8eddb6ae92b8f7bca37175b4fbc03d172f5cf6ddc4`，并检查VoiceJUnitRunner。

独立审查器最初误要求filesDir与canonicalFilesDir字面相等，随后readlink字面输出也不等同Java canonical；两次失败均为宿主证据审查假设错误，不算设备业务失败。最终设备stat核对/data/user/0和/data/data下两个验证files目录的device/inode均为2083:4720115，原命令和结果保存在[独立审查JSON](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-115-evidence-review.json>)。真实应用目录没有因审查而移动或改写。
