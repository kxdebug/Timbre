# 验证环境与命令

- 系统：Windows，Java Temurin 25.0.1。
- SDK：`C:\Users\11754\AppData\Local\Android\Sdk`（仅为测试进程设置 `ANDROID_HOME`，未创建或修改项目 SDK 配置）。
- 首次尝试受原沙箱限制，无法写入工作区外 Gradle 缓存锁；随后的测试运行已可访问缓存。
- 第二次尝试因未配置 SDK 路径，在测试执行前失败。

## 已完成

```powershell
$env:ANDROID_HOME = 'C:\Users\11754\AppData\Local\Android\Sdk'
.\gradlew.bat :app:testFreeDebugUnitTest --offline --console=plain --max-workers=2
```

结果：退出码 0，BUILD SUCCESSFUL，26 秒；489 个任务（3 executed、486 up-to-date）。应用模块测试实际执行。该命令包含应用依赖的编译校验，不等同于各库模块测试全部执行。

## 全项目单元测试已完成

```powershell
$env:ANDROID_HOME = 'C:\Users\11754\AppData\Local\Android\Sdk'
.\gradlew.bat voiceUnitTest --offline --console=plain --max-workers=2 --continue -q
```

结果：退出码 0，聚合任务成功。输出只有 Robolectric 本地加载、ByteBuddy/Unsafe 和 JVM class sharing 的兼容性警告，没有测试失败；命令使用 quiet 模式，因此不输出 BUILD SUCCESSFUL 横幅。各模块 XML 统计在汇总生成后记录于 test-summary.json；Gradle 可复用输入未变的 up-to-date 任务，不能把复用结果描述为每一用例均在本次重新执行。

全项目结果 XML 汇总为 171 个测试套件、1,214 个测试，failures=0、errors=0、skipped=0（详见 [test-summary.json](test-summary.json)）。该统计包含 Gradle 判断仍有效而复用的任务结果。

## 应用组装已完成

```powershell
$env:ANDROID_HOME = 'C:\Users\11754\AppData\Local\Android\Sdk'
.\gradlew.bat :app:assembleFreeDebug --offline --console=plain --max-workers=2 -q
```

结果：退出码 0，当前 freeDebug APK 完整组装成功。未安装到设备，未运行 Android 仪器测试或真实账号端到端测试。

未发布 build scan；没有连接真实网盘或 WebDAV 服务器。并发审查员按主代理分工未自行运行 Gradle，避免构建互相干扰；它们的静态报告应结合这里的统一验证结果阅读。

## 最终交付一致性校验

全部 814 个源码文件的 SHA-256 与 [覆盖快照](<coverage.csv>) 一致；15 个分区报告和覆盖清单一一对应，94 个问题均有源码最小位置。已核对报告中的本地文件目标、行号范围与 JSON 结构，未发现缺失目标或越界行号。详细结果见 [交付校验记录](<delivery-validation.json>)。

```powershell
python docs/code-review-2026-12-07/tools/build_report.py
python docs/code-review-2026-12-07/tools/validate_delivery.py
```

这两条命令用于生成和校验文档，不重新执行应用测试。分区报告可使用仓库根路径；合并报告已统一为相对报告目录的链接，源码链接应在本仓库内打开。
