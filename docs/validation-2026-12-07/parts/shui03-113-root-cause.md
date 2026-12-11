# SHUI03 #113 视觉控制失败根因分析

范围：只读分析。本文只依据仓库内实际源码与归档事件，不执行 Gradle / ADB，不修改任何既有文件。本次分析唯一新增文件即本文件。

分析对象：`controlSHUI03_existingVisualInputsAlreadySubmitTheChosenRating` 在 #113 上 `expected:<2> but was:<5>`，而同一生产对话框、同一 app APK 的 #115（5/5）、#117（6/6）通过。

---

## 1. 结论摘要

**可以证明的（直接证据）**

1. 失败时提交出去的 `5` **就是生产对话框的初始默认值**，不是"提交读到了旧的 UI 状态"。因为 `AskForReviewDialog.kt:91` 的 `onReview(selectedStars)` 读的是 `mutableIntStateOf` 委托的**实时值**（不是组合期快照），所以 `submitted == 5` 只能意味着**在提交那一刻 `selectedStars` 仍然是 5，即"2 stars"的 `onClick` 从未把状态写成 2**。
2. 生产链路（`selectable` 的 `onClick` → 状态 → `confirmButton` → `onReview`）在同一次 #113 运行里被证明是好的：`SHUI03_accessibleSelectionUpdatesStateAndSubmitsThatRating` 用 `performClick` 点同一颗"2 stars"节点，`after-accessible-choice` 语义树出现 `Selected : true`，最终 `submitted=2`。
3. 节点顺序、名称、角色、初始选中都正确（`1 star`…`5 stars` 顺序，`Role : RadioButton`，只有 5 星 `Selected : true`）。**因此不能归因于节点乱序或无障碍语义错误。**
4. **#113 缺少最关键的一次观测**：失败用例只写了 `begin / start / visual-control` 三条事件，没有 `visual-inputs`（无 id、无 bounds），也没有 `after-visual-choice`（点击后语义树）。也就是说"点击后到底有没有变成 Selected=2"这个唯一能定性的观测**没有被记录**。
5. **前提修正**：#113/#115/#117 的 **app APK 完全相同**（`c532cc7c…`），**生产对话框 SHA256 完全相同**（`412fd355…`），但 **androidTest APK 三批各不相同**（`87cfcd47…` / `7afd2dba…` / `2ac04df7…`）。所以"同一测试 APK"不成立，成立的是"同一 app APK + 同一生产对话框源码 + 逐批变化的测试 APK"。

**最强的机制判断（有源码依据 + 被一次受控实验支持，但未直接证明）**

失败发生在**那一次注入点击"没有生效"**这一环，属于**同步/时序域**，不是节点身份域。依据是一次近乎干净的受控对比：#115 **保留了完全相同的选择表达式** `compose.onAllNodes(inputs, useUnmergedTree = true)[1].performClick()`，只在点击**前**多了一次 `fetchSemanticsNodes()`（`Shui03DialogDeviceTest-114.kt:103`，这会在注入前触发一次隐式 `waitForIdle`），并在点击**后**加了 `waitForIdle()`、`dumpTree` 和 5 条选中断言；失败随之消失。变量只有"同步与观测"，失败消失 ⇒ 索引选择本身不是原因。

**明确未确定**

点击"没有生效"的**具体通道**未确定，三种可能无法用现有证据区分：
- (A) 触摸被派发但未被该节点的 pointer input 消费（窗口/命中测试层面丢弃）；
- (B) 注入坐标与真实命中区域不一致，落点在该 Row 之外，因此没有任何星被点中；
- (C) 落点/索引实际解析到了**已经选中的 5 星**节点（写入 5，等于无变化）。

判别这三者所需的观测（点击前后节点 id/bounds、点击后语义树、logcat）在 #113 归档里**全部缺失**。

---

## 2. 证据链

### E1 生产源码：提交值来自实时状态读取，不是组合期快照

[AskForReviewDialog.kt](<../../../features/review/play/src/main/kotlin/voice/features/review/AskForReviewDialog.kt>)

- `:40` `var selectedStars by remember { mutableIntStateOf(5) }` —— 初始默认值 5。
- `:70-74` `.selectable(selected = star == selectedStars, role = Role.RadioButton, onClick = { selectedStars = star })` —— 唯一写入点。
- `:88-96` `confirmButton = { TextButton(onClick = { onReview(selectedStars) }) { … } }`，其中 `:91` 为 `onReview(selectedStars)`。

`onClick` 闭包捕获的是 `selectedStars` 的委托对象（`MutableIntState`），`selectedStars` 的读取发生在**点击回调执行时**，因此读到的是当前快照值。推论：**若 2 星的 `onClick` 执行过，提交必为 2；观测到 5，则 2 星的 `onClick` 未执行（或写入的就是 5）。**

> 这条推论的强度依赖于 Kotlin 委托 + Compose 快照的语义（本地委托属性每次读取都调用 `getValue`），属于源码级机制推理，不是运行期观测。它在 #113 内部被间接印证：`accessibleSelection` 用例"点完立即点提交"也拿到 2，说明"未等待重组就提交"不会读到旧值。

### E2 失败用例的事件流缺两次关键记录

[round8-shui03-device-113.json](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-113.json>) 中 `controlSHUI03_existingVisualInputsAlreadySubmitTheChosenRating`（uuid `9ade19c7-31dd-4644-a89f-48bfa3db6ed5`）只有 3 条事件：

| event | elapsedRealtimeMillis | 相对 begin |
| --- | --- | --- |
| `begin` | 38093534 | +0 |
| `start` | 38093539 | +5 |
| `visual-control` | 38093753 | +219 |

对照 [Shui03DialogDeviceTest-112.kt](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/Shui03DialogDeviceTest-112.kt>) 的失败用例：

- `:99` `dumpTree("visual-control")` → 对应唯一写下的那条事件；
- `:100` `assertCountEquals(5)` → 通过（否则失败行会是 100，而不是 103）；
- `:101` `onAllNodes(inputs, useUnmergedTree = true)[1].performClick()`；
- `:102` 点 `Rate Now`；
- `:103` `compose.runOnIdle { assertEquals(2, submitted) }` ← 失败点；
- `:104` `record("oracles-reached", …)` ← **从未执行**。

失败行号见 [round8-shui03-device-113-instrumentation.txt](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-113-instrumentation.txt>) 第 32/53/132/265 行的 `Shui03DialogDeviceTest.kt:103`，以及第 127/260 行的 `java.lang.AssertionError: expected:<2> but was:<5>`。

即：失败被精确定位在 `:101` 与 `:103` 之间，但 `:101` 之后**没有任何观测落盘**。

### E3 同一生产对话框在同一次运行中被证明可用（两次独立路径）

同一次 #113 运行（同 pid 29248、同 app APK）：

- `SHUI03_accessibleSelectionUpdatesStateAndSubmitsThatRating`（uuid `358d4edb…`）：`before-accessible-choice`(+202ms) → `after-accessible-choice`(+304ms) → `oracles-reached`(+501ms)，内容 `accessibleChoice=2; selectedOnly=2; submitted=2`。其 `after-accessible-choice` 语义树中 `2 stars` 为 `Selected : true`、`5 stars` 变为 `Selected : false`。
- `controlSHUI03_denyDoesNotSubmitDefaultRating`（uuid `ad0c51ab…`）：`denied=1; submitted=null`，说明对话框按钮点击与回调链路正常。
- `SHUI03_eachRatingHasAnAccessibleNameRoleAndSelection`（uuid `c1575b62…`）：`initialSelected=5; selectedCount=1`，且 `1 star`…`5 stars` 顺序、`Role : RadioButton` 全部正确。

关键点：`accessibleSelection` 用的就是 **`performClick`（真实触摸注入）** 点"2 stars"，并且**点完立刻点提交**，仍然得到 2。所以"触摸注入到对话框窗口"与"点完不等重组就提交"这两条在 #113 内部都已被证伪为充分原因。

### E4 #115 的受控差异只有"同步与观测"

[Shui03DialogDeviceTest-114.kt](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/Shui03DialogDeviceTest-114.kt>) 的同一控制用例（`:95-115`）：

- `:102` `assertCountEquals(5)`（同 #113）；
- `:103-104` **新增** `fetchSemanticsNodes()` + `record("visual-inputs", …)`；
- `:105` `onAllNodes(inputs, useUnmergedTree = true)[1].performClick()` ← **与 #113 逐字相同**；
- `:106` **新增** `compose.waitForIdle()`；
- `:107` **新增** `dumpTree("after-visual-choice")`；
- `:108-111` **新增** 5 条 `assertIsSelected/assertIsNotSelected`；
- `:112-114` 点提交并断言 `2`。

结果：#115 `oracles-reached = inputCount=5; chosenInputIndex=1; selectedOnly=2; submitted=2`（[round8-shui03-device-115.json](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-115.json>)）。#117 保留同样结构再加一条 `performSemanticsAction(OnClick)` 用例，6/6 通过（[round8-shui03-device-117.json](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-117.json>)、[round8-shui03-device-117-evidence-review.json](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-117-evidence-review.json>)）。

所以：**选择表达式没变，只加了同步/观测，失败消失** ⇒ 原因落在同步/时序域。注意这是 n=1 的受控对比，且新增的 `fetchSemanticsNodes()` 会在注入**之前**插入一次隐式 `waitForIdle`，这是最可能的操作性差异。

### E5 节点身份在通过批次里是确定的，在 #113 里没有被记录

#115/#117 的 `visual-inputs` 记录（同一段文本，仅 id/地址不同）给出确定的顺序与几何：

```
index=0; bounds=Rect.fromLTRB(100.0, 376.0, 188.0, 464.0); ContentDescription=[1 star]   Selected:false Role:RadioButton
index=1; bounds=Rect.fromLTRB(188.0, 376.0, 276.0, 464.0); ContentDescription=[2 stars]  Selected:false Role:RadioButton
index=2; bounds=Rect.fromLTRB(276.0, 376.0, 364.0, 464.0); ContentDescription=[3 stars]  Selected:false Role:RadioButton
index=3; bounds=Rect.fromLTRB(364.0, 376.0, 452.0, 464.0); ContentDescription=[4 stars]  Selected:false Role:RadioButton
index=4; bounds=Rect.fromLTRB(452.0, 376.0, 540.0, 464.0); ContentDescription=[5 stars]  Selected:true  Role:RadioButton
```

`index=1` 就是"2 stars"，`index=4` 是唯一已选中的 5 星。**#113 没有对应的 `visual-inputs` 记录**，只有全节点 `visual-control` 的 `config` 文本（无 id、无 bounds），其中顺序同样是 1→5、只有 5 星 `Selected : true`。

### E6 量化计时：失败路径明显"没有等"

#113 内相邻用例 `begin` 时间差给出每个用例的总预算：

| 边界（#113） | elapsedRealtimeMillis | 间隔 |
| --- | --- | --- |
| eachRating `begin` | 38092503 | — |
| existingVisual `begin` | 38093534 | 1031 ms（eachRating 全程） |
| deny `begin` | 38094018 | **484 ms（失败用例全程 + 拆装）** |
| accessibleSelection `begin` | 38094417 | 399 ms（deny 全程） |

失败用例 `visual-control` 在 `begin+219ms`，所以它从 `visual-control` 到下一个用例 `begin` 只剩 **265 ms**，而这段还要包含 JUnit 失败处理、Compose 规则拆装、下一个用例的 `@Before`。

#115 的同一控制用例：`visual-control`(+234) → `visual-inputs`(+266) → `after-visual-choice`(+399) → `oracles-reached`(+570)，之后到下一个用例 `begin`（39433934）还有 **195 ms**。也就是说 #115 里"拆装 + `@Before`"约 195 ms。

用 195 ms 折算，#113 失败用例在 `visual-control` 之后真正用于测试体的时间约为 **265 − 195 ≈ 70 ms**，需覆盖：`assertCountEquals(5)`、点 2 星、点提交、断言失败。

这条计时数据有独立的判别价值：**如果 2 星点击真的生效**，`selectedStars` 会变成 2，于是 1/2 星变 filled（`speed=0.5f`）、3/4/5 星变 unfilled（`speed=-100f`），Lottie 动画会重新启动，而 `:102` 那次 `performClick` 内部 `fetchSemanticsNode()` 触发的隐式 `waitForIdle` 必须把这些帧推完才能返回。按 §E7 的帧数估算（约 200 帧的重组 + 布局 + 绘制），这在模拟器上不可能塞进 70 ms。**70 ms 与"点击未生效、没有新动画"一致，与"点击生效"不一致。**

（该折算依赖"#115 的拆装耗时 195 ms 可外推到 #113"这一假设，属于推断而非直接观测。）

### E7 生产动画参数：不是无限动画

- [star.json](<../../../features/review/play/src/main/res/raw/star.json>)：`fr=30`、`ip=0`、`op=50` ⇒ 合成体 50 帧 ≈ 1.667 s，**有限**。
- `AskForReviewDialog.kt:63-66` `animateLottieCompositionAsState(composition, speed = if (filled) 0.5f else -100f)`：未传 `iterations`，取默认 1（`lottie-compose:6.7.1` 的 `animateLottieCompositionAsState` 默认 `iterations=1`）。
- 因此：filled 星以 `speed=0.5` 正放，约 3.33 s 时钟时间结束；unfilled 星以 `speed=-100` 倒放，约 0.017 s 结束。**每颗星最多一次、且会终止**。
- 初始状态 `selectedStars=5` ⇒ 5 颗全是 filled ⇒ 开局 5 个 `speed=0.5` 的动画同时跑。

这条**否证**了"无限动画"这一前提：#113 不存在无限动画。

### E8 Compose 测试的 idle 判定不会因为"有帧等待者"而提前返回

从解析到的 `androidx.compose.ui:ui-test:1.12.1`（`compose-bom:2026.09.00`）字节码实读：

- `LottieAnimatableImpl` 用 `MonotonicFrameClockKt.withFrameNanos` 驱动 ⇒ 动画在跑时，主 `TestMonotonicFrameClock` 上存在 awaiter。
- `ComposeIdlingResource.checkRecompositionBusy()` = `clock.hasAwaiters || Snapshot.hasPendingChanges || recomposer.hasPendingWork`。
- `ComposeIdlingResource.isIdleNow()`：先 `sendApplyNotifications()`，然后**最多推 100 帧**；只要推过帧（`i>0`）就**返回 false**（不是 true），否则才返回 `!checkLayoutBusy()`。
- `ComposeTest_androidKt` 的 `waitForIdle` → `waitForComposeRoots` + `IdlingStrategy.runUntilIdle()` + `waitForNextChoreographerFrame`。
- `AndroidTestOwner.getRoots(…)` 在 `!isImplicitWaitSuppressed()` 时**先 `waitForIdle`**，而 `SemanticsNodeInteraction.fetchSemanticsNodes` → `TestOwnerKt.getAllSemanticsNodes` → `getRoots(true)`。

结论：动画存在时 `waitForIdle` 是**偏保守**的——它会推帧直到动画结束，而不会"因为有动画就提前返回"。这条**否证**了"无限/负速动画使 `waitForIdle` 提前返回"的强形式。同时它给出一个重要的副作用：**`waitForIdle` 会推进虚拟主时钟**，从而把动画"跑完"，这也是 #115 里 `after-visual-choice` 能稳定观测到 `Selected=2` 的原因之一。

补充：harness 的 `testOptions { animationsDisabled = true }`（`harness/host/build.gradle.kts`）只关闭系统 window/transition/animator 时长缩放，**对基于 `withFrameNanos` 的 Lottie Compose 动画无效**，所以它不能消除本条影响。

### E9 输入注入的真实机制（用于界定"点击未生效"的语义）

`ui-test:1.12.1` 字节码：

- `ActionsKt.performClick` → `AndroidActions.performClickImpl` → `performTouchInput { click() }`，即**真实触摸注入**，不是语义动作。
- `performTouchInput` → `fetchSemanticsNode("Failed to inject touch input.")`（**先取节点、含隐式 `waitForIdle`**）→ `MultiModalInjectionScopeImpl.touch{…}` → `dispose$ui_test()` 里 `InputDispatcher.flush()`。
- `flush()` → `testOwner.runOnUiThread { … }` → `AndroidInputDispatcher` 经 `View.dispatchTouchEvent` 派发；`click()` = `down` + `move(0)` + `up`，事件时间相同，不推时钟。
- `SemanticsNodeInteractionCollection.get(i)` 只是给 selector 追加 index，节点在 `performClick` 时才重新解析。

这解释了为什么"索引点击"与"内容描述点击"在实现上是同一套注入路径——两者差别只在 selector，而不是注入方式。这也削弱了"索引选择天然更不可靠"的说法。

---

## 3. 机制假设与反证

### H1（主假设）那次注入点击"未被消费/未命中"，导致状态未写入

- 支持：E1（`submitted=5` 只能是状态未变）+ E2（失败落在 `:101`–`:103`，且点击后无观测）+ E6（70 ms 与"无新动画"一致）+ E4（只补同步/观测即通过）。
- 反证/限制：E3 证明同一次运行里 `performClick` 点同一颗星是成功的，所以这不是"触摸注入普遍不可用"，而是**该次交互个案**失败；E8 说明不能简单归因于 idle 提前返回。
- 判定：**支持，但具体通道未确定**（见 H1a/H1b/H1c）。

#### H1a 触摸被派发但未被该节点消费（窗口/命中测试层）

对话框在 `AlertDialog` 的独立窗口里；`dispatchTouchEvent` 返回 `false` 或事件被窗口/装饰层吞掉时，Compose 测试侧不会报错，只会"什么都没发生"，正好产生 `submitted=5`。与"补一次 `waitForIdle` 就好"吻合。
反证：无直接反证，但也无直接证据；#113 未归档 logcat，看不到 Compose 的输入分发告警。

#### H1b 注入坐标与真实命中区域不一致，落点在 Row 之外

`performClick` 用节点 `boundsInRoot` 的中心。若取 bounds 与派发之间发生布局位移，落点会偏出该星（甚至偏出整行）→ 无任何星被选中 → `submitted=5`。
反证：星是固定 `Modifier.size(44.dp)`（`AskForReviewDialog.kt:76`），对话框文本固定，理论上布局稳定；且 `:101` 的隐式 `waitForIdle` 与派发之间没有显式帧推进。因此该机制需要一个"布局在两次 `runOnUiThread` 之间发生变化"的具体来源，**目前未找到该来源**。

#### H1c 落点/索引实际落在已选中的 5 星（写入 5，等于无变化）

也能产生 `submitted=5`，且同样"无新动画、耗时短"。
反证（较强）：#115/#117 记录的顺序是 1→5、`index=1`=2 星；若顺序整体反转为 5→1，则 `[1]` 会是 **4 星**，提交应为 4 而不是 5。要让 `[1]` 恰好是 5 星，需要一种把 5 星排到第二位的特定排列，现有证据不支持。#113 没有 id/bounds 记录，无法直接排除。

### H2 "点击后没等重组就点提交，提交读到旧值"

- 反证（决定性）：E1 的源码语义——`onReview(selectedStars)` 在回调执行时读实时状态，**不需要重组**就能读到 2；并且 E3 的 `accessibleSelection` 就是"点完立刻提交"却得到 2。
- 判定：**否证**。

### H3 "无限/负速动画让 `waitForIdle`/自动同步提前返回"

- 反证（决定性）：E7（`star.json` 只有 50 帧、`iterations` 默认 1 ⇒ 不是无限动画）+ E8（有 awaiter 时 `isIdleNow` 返回 false 并推帧，是保守而非提前）。
- 判定：**强形式否证**。弱形式（`waitForIdle` 推帧推进了虚拟时钟，使"某次观测发生在动画中途"）成立，但它影响的是**观测内容**，不足以解释"状态完全没写入"。

### H4 "Lottie 重组/对话框文本导致布局变化，使点击落空"

- 支持：`speed=0.5f` 的 5 个动画会在开局持续重组约 3.33 s 时钟时间（E7/E8），期间 `progress` 每帧变化并触发 `LottieAnimation` 重组。
- 反证：星尺寸固定 44.dp，重组不改变尺寸；`visual-control` 之后所有动画应已被 `showDialog`/`dumpTree` 的隐式 `waitForIdle` 推完（E8），点击发生在"静止"阶段。
- 判定：**不成立（作为本失败的直接原因）**，但保留为"若 H1b 成立则可能的位移来源"。

### H5 "`useUnmergedTree` / 合并语义导致匹配到错误节点"

- 反证：`assertCountEquals(5)` 通过 ⇒ 恰好 5 个"有 click action 且 role≠Button"的节点；`visual-control` 语义树显示这 5 个正是 1..5 星，且每星是单一合并节点（同时带 `ContentDescription`、`OnClick`、`Role`）。#115/#117 用**同一个** `useUnmergedTree=true` + 同一 matcher 且通过（E4/E5）。
- 判定：**否证**。

### H6 "生产缺陷（对话框/动画/提交逻辑）"

- 反证：同一 app APK（`c532cc7c…`）、同一生产对话框（`412fd355…`）下，#113 内两条独立路径 + #115 五项 + #117 六项全部通过；`onReview` 的提交值正确（E3/E4）。
- 判定：**无直接证据支持生产缺陷**，本分析也不下此断言。

### H7 "夹具/期望值错误"

- 反证：期望值 2 在 #115/#117 用同一表达式、同一生产对话框取得通过；#115 明确"没有修改 expected2 来取得通过"（[shui03-device-106-115.md](<shui03-device-106-115.md>) 第 28 行）。
- 判定：**无直接证据支持**，本分析也不下此断言。只能说 #113 的**观测设计**不足（缺少点击后观测），这是"证据不足"，不等于"夹具错误"。

### 为什么 #113 另外三个方法通过

| 用例 | 与失败用例的关键差异 | 为什么不受影响 |
| --- | --- | --- |
| `SHUI03_eachRatingHasAnAccessibleNameRoleAndSelection` | 只做断言，**不注入任何输入** | 没有点击环节，自然不会触发"点击未生效" |
| `controlSHUI03_denyDoesNotSubmitDefaultRating` | 只点一次 `Role.Button` 的 `No, Thanks` | 目标是 `TextButton`（更大的命中区域、`Role.Button`），且只需 dismiss 回调；不依赖星节点的状态写入 |
| `SHUI03_accessibleSelectionUpdatesStateAndSubmitsThatRating` | 用**内容描述**定位 + 点击**前有** `dumpTree`、点击**后有** `dumpTree` + 5 条选中断言 | 点击前后各多了一次 `waitForIdle`（隐式），且点击后的语义树观测把"是否生效"落盘；它本身也是"点完立刻提交"却通过，反证 H2 |

三者共同点：**没有一个是"索引选择 + 点击后零观测 + 立刻提交"这个组合**。失败用例是唯一同时具备该组合的用例。

---

## 4. 明确未确定项

1. **那次点击的具体失效通道未确定**：H1a（未被消费）/ H1b（坐标落空）/ H1c（落到已选中的 5 星）无法用现有证据区分。缺少的观测：#113 的 `visual-inputs`（id + bounds）、点击后语义树、点击前后节点 `id` 是否变化。
2. **失败时是否真的"什么都没发生"未确定**：没有点击后 `Selected` 快照，无法区分"没有写入"与"写入后被覆盖"（虽然源码里没有覆盖路径，但这属于推理而非观测）。
3. **`waitForIdle` 在该时刻是否真的推完了初始 5 个 `speed=0.5` 动画未确定**：E8 是库语义推理；缺少 `mainClock` 状态、已推进帧数、动画 `progress` 的落盘。
4. **#113 的落点坐标未确定**：没有 bounds 记录，无法判断是否落在 44.dp 星区域内。
5. **是否存在 Compose 输入分发告警未确定**：归档里**没有任何 logcat**（`round8-shui03-device-113-device-evidence.tar` 2332 个成员中无 logcat/bugreport；`-r` 原始输出也不含 `AuditShui03Device` 的 `println`/`Log.i`）。
6. **单次样本**：#113 只跑了一次，无法区分"确定性缺陷"与"低频 flake"；#115/#117 各一次，也无法给出通过率。

需要但当前不具备的额外证据：点击前后的节点 id/bounds 快照、点击后的完整语义树、带时间戳的 logcat、`mainClock` 推帧计数、以及同一失败序列的多次重复。

---

## 5. 若要一次运行定位根因的最小诊断设计（不执行）

目标：用**一次** instrumentation 运行把 H1a / H1b / H1c 区分开，并给 H2/H3 留下可判定的数值。

保持生产对话框与 app APK **完全不变**，只改测试 APK。所有观测写入现有 `Shui03DeviceEvidence`（`events.jsonl`），并额外归档 logcat。

### 5.1 单次运行内的用例序列（同一测试类，顺序固定）

1. `diagA_indexClick_noObservation`：逐字复刻 #113 `-112` 的 `:99-:104`（`dumpTree` → `assertCountEquals` → `[1].performClick()` → 点提交 → 断言 2）。**保留原始复现体**，用来看是否可复现。
2. `diagB_indexClick_withPreClickNodeSnapshot`：在 `[1].performClick()` **之前**紧邻地 `fetchSemanticsNode()` 并记录 `id` / `boundsInRoot` / `config`；点击**之后立刻**（不 sleep）再次记录同一 `id` 的 `boundsInRoot` 与 `Selected`，然后 `waitUntil(5_000) { 2星 Selected }` 并记录"是否在超时内变 true + 真实耗时"。→ **直接判别 H1c（点击前后 Selected 是否变）与 H1b（点击前后 bounds 是否变）。**
3. `diagC_explicitCoordinateClick`：用 `diagB` 记录到的**同一份** `boundsInRoot.center` 做 `performTouchInput { click(Offset(x, y)) }`，再记录 `Selected`。→ 若 C 成功而 B 失败，指向 selector/解析时序；若 C 也失败，指向坐标/命中测试（H1a/H1b）。
4. `diagD_semanticsActionOnly`：用 `performSemanticsAction(SemanticsActions.OnClick)` 选中 2 星后提交（#117 已证该路径可用）。→ 作为"状态+提交链路"的阳性对照，把问题域锁定在触摸注入。
5. `diagE_mainClockManual`：`compose.mainClock.autoAdvance = false`，`setContent` 后显式 `advanceTimeBy` 把初始 5 个动画推完，再执行 `diagB` 的点击序列。→ 若 E 稳定通过而 A 偶发失败，则确认 H3 弱形式（自动推帧时序）参与；若 E 仍失败，则排除动画/时钟域。
6. `diagF_repeat`：把 `diagA` 的序列在同一测试方法内**重复 10 次**（每次新建一个对话框、新 UUID 目录），记录每次的 `elapsedRealtime` 差值与成败。→ 给出 flake 率，并把"70 ms vs 195 ms"这类计时推断变成分布数据。

### 5.2 必须同时归档的旁证（当前完全缺失）

- **logcat**：同一运行内 `adb logcat -d -v threadtime` 全量落盘，重点看 Compose 的输入未消费告警、`WindowManager` 关于对话框窗口 attach/focus 的记录、以及 `AuditShui03Device` 的 `Log.i`（测试里已有该 tag，见 `Shui03DialogDeviceTest.kt:197`，但 #113 归档里没有）。
- **主时钟与帧数**：在每次 `waitForIdle` 前后记录 `compose.mainClock.currentTime`，并在点击前后各记一次，得到"点击期间被推进的虚拟帧数"。
- **窗口身份**：记录 `compose.activity` 的 `window` 与对话框窗口的 `isFocused` / `isAttachedToWindow`，用于判别 H1a。
- **节点 id 稳定性**：点击前后同一 matcher 命中的节点 `id` 序列，用于判别"节点被重建"。

### 5.3 判定表（预先写死，避免事后解释）

| 观测结果 | 判定 |
| --- | --- |
| 点击后 2 星 `Selected=true` 但提交为 5 | 推翻 E1 的推论，回到"提交读取路径"重新分析（当前认为不可能） |
| 点击后 2 星仍 `Selected=false`，且 5 星仍 `Selected=true` | 点击完全未生效 → 进入 H1a/H1b 判别 |
| 点击后 5 星仍 `Selected=true` 且 2 星 false，但点击前 `[1]` 的 `ContentDescription` 不是 `2 stars` | H1c 成立（索引/顺序问题） |
| 点击前后同一节点 `boundsInRoot` 变化 | H1b 成立（坐标过期） |
| `diagC`（显式坐标）成功、`diagB` 失败 | 指向 selector 解析时序而非坐标 |
| `diagC` 与 `diagB` 同败、`diagD` 成功 | 触摸注入未达节点（H1a），语义动作可用 |
| `diagE` 全通过、`diagA` 偶发失败 | 自动推帧时序（H3 弱形式）参与 |
| logcat 出现输入未消费/窗口未聚焦记录 | H1a 得到直接支持 |

### 5.4 约束

- 不修改 `AskForReviewDialog.kt`；harness 的 `verifyProductionDialogSnapshot`（`harness/host/build.gradle.kts`）会在 `preBuild` 校验生产对话框与 `src/generated/kotlin` 副本逐字节相等，必须保持通过。
- 仍用 `install -r -t` 覆盖已授权的 `app.timbre.audiobook.validation` 及其 `.test`，不 `uninstall`/`clear`；运行后恢复并核验 #98 app/test 与 `VoiceJUnitRunner`（沿用 #113/#115 的 finally 流程）。
- 每次运行使用全新 `setRunLabel` 与全新 UUID 目录（`Shui03DeviceEvidence` 的 `createNewFile()` 约束）。
- 结论不得写成"夹具错误"或"生产缺陷"；本次诊断设计只用于把"未确定"降级为"已确定"。

---

## 6. 引用清单

生产源码
- [AskForReviewDialog.kt](<../../../features/review/play/src/main/kotlin/voice/features/review/AskForReviewDialog.kt>)：`:40`、`:63-66`、`:70-74`、`:76`、`:88-96`、`:91`
- [star.json](<../../../features/review/play/src/main/res/raw/star.json>)：`fr=30`、`ip=0`、`op=50`

测试源码
- [Shui03DialogDeviceTest-112.kt](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/Shui03DialogDeviceTest-112.kt>)（SHA256 `cebaf6b67d143bdd9b42ddba8563bc7b6ae917b3a495ae2caa292941488de21b`，已核对）：`:99-104`
- [Shui03DialogDeviceTest-114.kt](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/Shui03DialogDeviceTest-114.kt>)（SHA256 `5650ad66…`）：`:95-115`
- [Shui03DialogDeviceTest-116.kt](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/Shui03DialogDeviceTest-116.kt>)（SHA256 `e3cb32fc…`，与当前 harness 源码逐字节相同）：`:97-117`、`:119-136`
- [harness/host/build.gradle.kts](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-draft/harness/host/build.gradle.kts>)：`verifyProductionDialogSnapshot`、`testOptions { animationsDisabled = true }`

运行记录
- [round8-shui03-device-113.json](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-113.json>)：`productionDialogSha256=412fd355…`、`artifacts[app]=c532cc7c…`、`artifacts[test]=87cfcd47…`、`verifiedInputCount=18`、4 个 case 事件流
- [round8-shui03-device-113-instrumentation.txt](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-113-instrumentation.txt>)：第 27/127/260 行 `expected:<2> but was:<5>`；第 32/53/132/265 行 `Shui03DialogDeviceTest.kt:103`；第 358-359 行 `Tests run: 4, Failures: 1`
- [round8-shui03-device-115.json](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-115.json>)（`artifacts[test]=7afd2dba…`）、[round8-shui03-device-115-instrumentation.txt](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-115-instrumentation.txt>)（`OK (5 tests)`）
- [round8-shui03-device-117.json](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-117.json>)（`artifacts[test]=2ac04df7…`）、[round8-shui03-device-117-instrumentation.txt](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-117-instrumentation.txt>)（`OK (6 tests)`）
- [round8-shui03-device-117-evidence-review.json](<../../../.device-validation/review-fixes-20261207/logs/round8-shui03-device-117-evidence-review.json>)：`previous113FailureRootCauseConfirmed: false`、`limits[0]`
- [#113 设备证据归档](<../../../.device-validation/review-fixes-20261207/round8-shui03-device-113-device-evidence.tar>)：`files/validation-evidence/shui03/{358d4edb…,9ade19c7…,ad0c51ab…,c1575b62…}/events.jsonl`，共 2332 个成员，无 logcat
- 既有批次说明：[shui03-device-106-115.md](<shui03-device-106-115.md>) 第 16、18、28 行

依赖字节码（实读，只读缓存）
- `androidx.compose.ui:ui-test:1.12.1`：`ActionsKt`、`AndroidActions`、`InputDispatcher`、`AndroidInputDispatcher`、`ComposeIdlingResource`、`ComposeRootRegistry_androidKt`、`SemanticsNodeInteraction`、`SemanticsNodeInteractionCollection`、`TestOwnerKt`、`AndroidComposeUiTestEnvironment`、`AndroidComposeUiTestEnvironment$AndroidTestOwner`、`MainTestClockImpl`
- `com.airbnb.android:lottie-compose:6.7.1`：`AnimateLottieCompositionAsStateKt`、`LottieAnimatableImpl`
