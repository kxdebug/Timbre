# 集成、启动与构建审查（主代理）

审查对象为当前工作区；未修改生产或测试代码。

## APP-01 [P2] 快捷方式启动后，配置重建会重新执行播放动作

- 位置：[MainActivity.kt:103](C:/Users/11754/Desktop/1/fm/app/src/main/kotlin/voice/app/MainActivity.kt#L103)，重点 103–106 行；启动解析见 [StartDestinationProvider.kt:46](C:/Users/11754/Desktop/1/fm/app/src/main/kotlin/voice/app/navigation/StartDestinationProvider.kt#L46)。
- 触发条件：从“播放当前书籍”快捷方式启动，暂停播放，随后旋转屏幕或执行其他会重建 Activity 的配置变更。
- 根因：每次 `onCreate` 都根据同一个原始 `Intent` 重新得到 `shouldPlayCurrent=true`；新 composition 中 `LaunchedEffect(true)` 再次执行 `playerController.play()`。`savedInstanceState` 没有用于限制这次一次性启动动作，Intent 动作也没有被消费。导航栈的状态恢复不能阻止独立的播放副作用。
- 用户影响：已暂停的声音会意外重新播放。
- 复现：准备当前书 → 长按启动器图标执行播放快捷方式 → 在播放页暂停 → 旋转设备 → 检查播放器是否被重新启动。
- 修复方向：把快捷方式播放作为仅消费一次的启动事件，在首次启动时执行，或者以保存状态/消费 Intent 标志保证 Activity 重建不重放；恢复导航状态与执行播放命令分别处理。
- 证据：静态调用链确认；当前启动解析单测仅验证首次解析动作，未覆盖配置重建。未声称已做设备复现。

## APP-02 [P2] 新模块生成器没有拒绝已存在的模块，会覆盖其构建配置

- 位置：[new_module.main.kts:28](C:/Users/11754/Desktop/1/fm/scripts/new_module.main.kts#L28)，重点 28–30 行。
- 触发条件：运行项目推荐的新模块命令时，传入已存在的合法模块名，例如 `:features:settings`；验证器还允许只有冒号的输入。
- 根因：名称只验证前导冒号和字符集合，没有验证非空路径分段或模块是否已存在；`buildGradle.writeText(gradleContent())` 无条件覆盖文件，随后重复追加 include。
- 用户影响：一次重复/误输入会把该模块已有依赖与插件配置替换成空模板，破坏编译。输入 `:` 可使输出指向仓库根构建脚本。
- 复现：在独立副本中为一个已存在模块执行生成命令，比较执行前后构建配置；不要在含未提交改动的主工作区运行。
- 修复方向：写入前要求每个分段非空，且输出目录、构建文件和 include 尚不存在；发现已有内容时在任何写入前失败。
- 证据：静态控制流确认；没有在本工作区执行破坏性生成命令。

## 检查记录

- Manifest 源码中的 alias 顺序已结合现有合并产物复核：合并器将 target Activity 放到 alias 之前，未将源码顺序列为缺陷。
- 当前通用导航事件无 replay；未找到在无 collector 时必须保留的实际业务调用场景，因此未列为缺陷。
- `runBlocking` 主线程读取有潜在启动耗时，但没有慢 I/O 或死锁实证，未作为确认问题。

本任务覆盖清单在 `../coverage/app-build.json`；实际测试结果由最终报告记录。
