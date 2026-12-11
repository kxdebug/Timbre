# APP-02 主机真实脚本复现

状态：**REPRODUCED → FIXED，独立主机回归通过**。2026-12-07，由 extension-repro 在独立 Windows 临时副本执行；没有执行 Gradle/ADB，没有在原仓库工作目录运行生成器。主代理确认首次证据后，已授权并完成最小脚本修复。

实际执行对象为 [生产脚本](../../../scripts/new_module.main.kts) 的字节一致副本，SHA-256 为 `703ff58eeed7e79e8d8cb01f2261baee8c6726c8fda4f6bb65381b95aa3accb5`。副本保留原始 `@file:DependsOn("com.github.ajalt.clikt:clikt-jvm:5.1.0")`；[运行时输出](../evidence/APP-02-host/runtime-probe-stdout.txt) 证明实际解析的是 `clikt-jvm/5.1.0`，Kotlin 为 2.4.20，Java 为主机现有 Java 25。

## 隔离方式与平台边界

只复制真实的生成器、根构建文件、注册文件和已有 settings 模块的构建文件，构成最小仓库副本；Gradle 不读取或执行这些构建文件。临时物理目录为 `C:\Users\11754\AppData\Local\Temp\fm-app02-host-20261207-extension-repro\.host\<case>`。

运行前用无文件写入的 [Java 路径探针](../evidence/APP-02-host/App02PathProbe.java) 发现：Windows 上 `File(File(""), "build.gradle.kts")` 指向**当前驱动器根**的文件，单靠普通临时子目录不能隔离输入 `:`。因此每个 case 执行前将未占用的 `R:` 映射到该 case 的临时目录，再确认 `rootBuildTarget=R:\build.gradle.kts`，最后才运行脚本；运行后解除映射。没有访问或写入真实 `C:\build.gradle.kts`。

这条 Windows 证据需要精确表述：`:` 可以写当前驱动器根。因为本 fixture 把临时仓库放在映射驱动器根，所以观察到该副本的根构建文件被覆盖；不能把它描述为在普通 Windows 子目录启动时必定覆盖该项目根构建文件。

## 实际结果

| case | 原始参数 | 退出码 | 观测结果 |
| --- | --- | ---: | --- |
| existing-module | `:features:settings` | 0 | 已有模块构建由 639 字节变为 62 字节空依赖模板；注册文件再次追加相同 include |
| root-colon | `:` | 0 | 映射驱动器根构建由 161 字节变为同一 62 字节模板；注册文件追加 `include(":")` |
| new-module-control | `:features:appregression` | 0 | 新模块正常生成并注册，已有模块和根构建保持不变 |

已有模块构建的 SHA-256：`e3306e98ed2dc9b435b41167843fac205b08202d574fd9a2582b079fac3299ce` → `39137165c6ce7a35e31060dd034faae2495e173be6250203e06fbece219f96b6`。

根构建的 SHA-256：`5b3a2b03248fa6aa1fb26e9c1ec6211821ce2466184abeeab876f505e343058a` → `39137165c6ce7a35e31060dd034faae2495e173be6250203e06fbece219f96b6`。

两项拒绝/保留既有文件的正确性要求均被真实运行违反；这不是静态推演，也不是复制算法后的模型运行。没有运行 Gradle，因此没有宣称已经观察到后续构建失败。

## 可追溯证据

- [汇总](../evidence/APP-02-host/summary.json) 包含三个 case、物理隔离路径、具体 argv、退出状态和改变的文件。
- [主工作区前指纹](../evidence/APP-02-host/main-workspace-before.json) 与 [后指纹](../evidence/APP-02-host/main-workspace-after.json) 完全相同，检查生成器、根构建、注册文件及 settings 模块构建四个原文件。该范围不会冒称其他代理并行编辑的整个工作区都未变化。
- [已有模块执行命令](../evidence/APP-02-host/existing-module-command.json)、[退出记录](../evidence/APP-02-host/existing-module-exit.json)、[前指纹](../evidence/APP-02-host/existing-module-before-hashes.json)、[后指纹](../evidence/APP-02-host/existing-module-after-hashes.json)。
- [根冒号执行命令](../evidence/APP-02-host/root-colon-command.json)、[退出记录](../evidence/APP-02-host/root-colon-exit.json)、[前指纹](../evidence/APP-02-host/root-colon-before-hashes.json)、[后指纹](../evidence/APP-02-host/root-colon-after-hashes.json)。
- [新模块对照](../evidence/APP-02-host/new-module-control-result.json)。
- [执行器](../evidence/APP-02-host/run_host_probe.py) 会拒绝覆盖已存在的 case 和运行时设置，以保留首次证据；各 case 的 stdout/stderr、diff 及 before/after 原始文件位于同一证据目录。

## 修复后独立回归

主代理确认 before 证据后，生产脚本增加逐段非空/字母校验，在生成前拒绝已有路径与已有 include，并检查实际目录创建结果。修复后脚本 SHA-256 为 `f13bbba03ee0c720c813dc9b321f458742f4b6db485268cc3df3d8b62ef9e501`。

[after 汇总](../evidence/APP-02-host/after/summary.json) 记录了使用同一 Kotlin/clikt 运行时在 **10 个全新 SUBST 隔离副本**上的实际回归：原已有模块与根冒号均退出 1，两个原 build 与 settings 逐字节相同，未创建目录；空首/中/尾段、非法字符段、缺少前导冒号、已有空目录、已注册但目录缺失也全部退出 1 且零写入。新模块正控制退出 0，只新建该模块构建/源目录并追加一个 include；同一正控制再执行一次退出 1，首次结果保持不变。

[after 执行器](../evidence/APP-02-host/run_host_after.py) 与独立 before/after 哈希、精确命令、stdout/stderr 均另存，未覆盖首次基线记录。after 执行期间四个主工作区文件的哈希也保持不变；脚本修复是执行前已获授权的单独变更。没有运行 Gradle，因此这里证明的是生成器拒绝/生成行为，未追加应用构建通过声明。
