# Services 审查

审查日期：2026-12-07。完整读取根 [AGENTS.md](../../../AGENTS.md) 与 [架构文档](../../architecture.md) 后，逐文件通读 `core/sleeptimer`、`core/update`、`core/analytics`、`core/logging`、`core/remoteconfig` 与 `core/initializer` 的全部现存源码、测试、构建配置及 manifest。清单按源码和模块配置路径限定，未读取 build 产物或旧报告。未修改生产或测试文件，未启动其他代理。本代理未自行执行 Gradle；主代理反馈统一测试通过，见 [validation.md](../validation.md)。覆盖明细见 [coverage JSON](../coverage/services.json)。

确认 4 项 P2；无 P0/P1/P3。前三项附独立 JVM 证据，第四项为当前磁盘代码与实际设置入口的静态闭环。[探针、精确命令、合成输出和验证边界](../evidence/services-probes.md) 已保存。

## SV-01 · P2 · 摇晃续时成功后没有注销加速度传感器

**最小位置：** [ShakeDetectorImpl.kt:19–28](../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/ShakeDetectorImpl.kt#L19-L28)。成功 Listener 只执行 `cont.resume(Unit)`，`shakeDetector.stop()` 只放在取消处理器内。

- **触发与影响：** 睡眠倒计时结束后，用户在 30 秒续时窗口内摇晃成功。协程正常完成，但 Seismic 传感器监听继续以 `SENSOR_DELAY_GAME` 注册并接收事件；后续每次成功续时再留下一份注册，直到进程结束，造成后台传感器资源与电量持续消耗。
- **复现：** 启动当前 `detect()`，触发一次已注册 Seismic Listener 的 `hearShake()`，等待 detect 正常返回，再取消已完成的等待任务。独立探针输出：成功前注册数 1，成功后仍 1，取消已完成任务后仍 1，只有显式调用 Seismic `stop()` 才变 0。
- **根因与证据：** [SleepTimerImpl.kt:103–108](../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/SleepTimerImpl.kt#L103-L108) 将成功检测当作正常返回，再进入下一轮倒计时；正常恢复不会调用 `invokeOnCancellation`。检查当前 Seismic 1.0.3 jar 可见 `start` 调用 `registerListener`、`stop` 调用 `unregisterListener`，检测成功的回调路径不自动注销。运行探针编译了当前两个 ShakeDetector 源文件，使用真实 Seismic jar 和只记录注册行为的最小 Android 契约桩；没有声称测量真机功耗。
- **修复方向：** 对正常成功、取消和异常都保证注销，例如把注册生命周期放在 `try/finally` 中，或在成功恢复前先停止检测器，同时处理成功与取消竞争，保证只恢复一次。补充成功、超时、取消及连续多次续时后的注册数测试。

## SV-02 · P2 · 应用未重启时切换系统时区，自动睡眠定时仍按旧时区判断

**最小位置：** [AutoEnableSleepTimer.kt:57–60](../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/AutoEnableSleepTimer.kt#L57-L60)。每次播放时通过长期持有的 `clock.zone` 换算本地时间。

- **触发与影响：** 应用进程启动后，用户手动更改系统时区或出行导致自动切换时区，再开始播放。自动睡眠配置的本地 22:00–06:00 窗口仍按旧时区判断：晚上可能不启用，白天也可能意外启用并在默认时长后暂停播放，直到应用进程重建。
- **复现：** 系统默认区为 UTC 时创建 `Clock.systemDefaultZone()`，随后把默认区改成 Asia/Shanghai。在同一瞬间 `2026-12-07T15:00:00Z`，该 Clock 仍为 UTC、得出 15:00；当前设备区为 Asia/Shanghai、得出 23:00。将两者交给当前 `isTimeInRange(22:00,06:00)`，实际输出分别是 false 和 true。
- **根因与证据：** 实际 DI [AndroidModule.kt:53–54](../../../app/src/main/kotlin/voice/app/di/AndroidModule.kt#L53-L54) 创建 `Clock.systemDefaultZone()`；该 Clock 捕获创建时的 ZoneId。[App.kt:24–25](../../../app/src/main/kotlin/voice/app/di/App.kt#L24-L25) 只在应用启动运行初始化器，之后 [AutoEnableSleepTimer.kt:30–44](../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/AutoEnableSleepTimer.kt#L30-L44) 保留同一实例并监听播放状态。独立探针验证了该 Clock 的实际时区行为及当前区间函数；未运行 Android 初始化器。
- **修复方向：** 保持 Clock 提供瞬间的可测试性，但在每次判断时读取当前设备时区，或注入能随系统时区变化更新的 ZoneId 提供者。增加同一进程换区后再次开始播放的测试，并继续保留已有跨午夜与边界测试。

## SV-03 · P2 · 主站成功清空公告后，镜像回退重新显示已撤回公告

**最小位置：** [AnnouncementChecker.kt:26–29](../../../core/update/src/main/kotlin/voice/core/update/AnnouncementChecker.kt#L26-L29)。`firstNotNullOfOrNull` 用同一个 null 表示“成功得到空公告”和“端点请求失败”，因此两者都会继续请求下一镜像。

- **触发与影响：** 维护者将主站公告文件清空以撤回通知，而 jsDelivr 镜像还缓存旧文本。主站已经正常返回 HTTP 200 空内容，应用仍取镜像旧文本并弹出旧公告，撤回操作不能立即生效；新安装或未永久忽略该文本的用户会继续收到过期通知。
- **复现：** 给当前 AnnouncementChecker 提供合成 HttpURLConnection：raw.githubusercontent.com 返回 HTTP 200 的两个换行，cdn.jsdelivr.net 返回 `stale-withdrawn-announcement`。实际请求记录含这两个主机，`current()` 返回旧文本。探针直接编译当前检查器，无真实网络访问。
- **根因与证据：** [57–62 行](../../../core/update/src/main/kotlin/voice/core/update/AnnouncementChecker.kt#L57-L62) 将成功的空白文本规范化成 null；返回给上层后，`firstNotNullOfOrNull` 继续镜像。[现有测试:17–22](../../../core/update/src/test/kotlin/voice/core/update/AnnouncementCheckerTest.kt#L17-L22) 明确约定空文件应不显示公告，但只测试 normalize，没有测试多端点回退。[AnnouncementNotifier.kt:50–53](../../../core/update/src/main/kotlin/voice/core/update/AnnouncementNotifier.kt#L50-L53) 会展示这个非空旧结果。
- **修复方向：** 分离端点失败与成功无公告两种结果；首个成功 HTTP 响应即终止镜像回退，空白响应应返回“无公告”。补充“主站 200 空、镜像旧文本”和“主站请求失败、镜像可用”的成对测试。

## SV-04 · P2 · 更新信息仅在内存，持久化每日节流令同日重启后设置页失去更新入口

**最小位置：** [UpdateNotifier.kt:81–85](../../../core/update/src/main/kotlin/voice/core/update/UpdateNotifier.kt#L81-L85)。看到今天已检查就直接返回，但此前获得的更新内容没有恢复。

- **触发与影响：** 首次启动检查到高于安装版的新版本，设置页显示可用更新；用户尚未升级，应用进程退出后同一天重启。此前的检查日期仍在 DataStore，但更新版本和发布说明已经丢失，初始化的 update 永远保持 null 直到下一天检查，设置页不能再打开已发现版本的发布说明或下载入口。
- **静态复现：** 令当前版本为 1.0、端点返回 2.0，首次 `checkIfDue()` 后确认 `update.value` 非空且 lastCheck=today。以相同 lastCheck/dismissed Store 创建新的 UpdateNotifier，再调用 `onAppStarted()` 并越过启动延迟；在 83–85 行直接返回，`update.value` 仍为 null。该流程与用户是否已经永久忽略弹窗无关。
- **根因与证据：** [UpdateNotifier.kt:49–56](../../../core/update/src/main/kotlin/voice/core/update/UpdateNotifier.kt#L49-L56) 把版本和 notes 仅存入初始为 null 的 StateFlow，[88–96 行](../../../core/update/src/main/kotlin/voice/core/update/UpdateNotifier.kt#L88-L96) 却持久化当天日期。[SettingsViewModel.kt:302–317](../../../features/settings/src/main/kotlin/voice/features/settings/SettingsViewModel.kt#L302-L317) 只有 update 非空才打开更新弹窗，否则点击版本行进入开发者解锁计数，无法到发布说明/更新确认入口。这与 notifier 关于设置版本行持续提示的契约不符。
- **修复方向：** 持久化最近成功获取的 release，并在节流返回前恢复和当前安装版比较；或分开节流“自动弹窗”和“获取/恢复更新信息”。升级后清除过期缓存。补充共享 Store、重建两个 notifier 的同日重启测试，断言设置入口仍可用且不重复弹出已忽略版本。

## 覆盖与验证边界

责任文件合计 55 个均已完整读取。analytics 的默认禁用 manifest、同意开关监听、noop 实现，logging 的严重性过滤与初始化，remoteconfig 的默认值、刷新、token 异常与 noop 实现，initializer 接口均已通读；没有将缺乏实际调用后果的泛化异常/隐私猜测列成发现。

本代理未自行执行 Gradle；统一运行结果见 [validation.md](../validation.md)。运行证据只覆盖上述独立探针范围，其余依据源码；未执行真机时区广播、传感器功耗或修复后的回归测试。
