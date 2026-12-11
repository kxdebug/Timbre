# Services 独立复现证据

2026-12-07。没有修改生产/测试文件，没有运行 Gradle。依赖来自当前机器的已有 Gradle 缓存：Kotlin 2.4.20、kotlinx.coroutines 1.11.0、Metro runtime 1.4.2、Seismic 1.0.3。探针未访问真实网络，也未使用真实用户数据。

## 公告与时区

[探针源码](services-probe.kt) 直接编译当前 [AnnouncementChecker.kt](../../../core/update/src/main/kotlin/voice/core/update/AnnouncementChecker.kt) 与 [IsTimeInRange.kt](../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/IsTimeInRange.kt)。自定义 HTTPS URLStreamHandler 只在该独立 JVM 内提供合成 HttpURLConnection：主站 HTTP 200 空内容，镜像 HTTP 200 旧内容。时区部分验证 `Clock.systemDefaultZone()` 的实际 Java 行为，并将两个本地时间交给当前区间函数；未声称运行了 Android 初始化器。

## 摇晃注册

传感器探针直接编译当前 [ShakeDetector.kt](../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/ShakeDetector.kt) 与 [ShakeDetectorImpl.kt](../../../core/sleeptimer/impl/src/main/kotlin/voice/core/sleeptimer/ShakeDetectorImpl.kt)，使用真实 Seismic 1.0.3 jar。

证据源包括 [SensorProbe.kt](services-sensor-probe/SensorProbe.kt)、[Hardware.kt](services-sensor-probe/Hardware.kt)、[Context.kt](services-sensor-probe/Context.kt)、[ContextService.kt](services-sensor-probe/ContextService.kt)。后三个文件仅是最小 Android API 契约桩：SensorManager 记录 register/unregister，Context 提供它。探针调用已注册的真实 Seismic 对象的 Listener 模拟“已检测到摇晃”，不替换 Seismic 的 start/stop，也不改生产代码。它验证成功返回路径是否注销，未测量真机功耗。

另用 `javap -c -p` 检查同一 Seismic jar：`start(SensorManager,int)` 调用 `SensorManager.registerListener`；`stop()` 调用 `unregisterListener`；`onSensorChanged` 在判断成功后仅清 SampleQueue 并调用 `Listener.hearShake()`，不自动 stop。

## 可直接逐行执行的 PowerShell 命令

从仓库根目录执行。若用户缓存目录不同，调整第一行；不需要调用 Gradle。当前机器签名策略限制直接执行未签名脚本，以下是允许的逐行命令方式，不调整执行策略。

```powershell
$servicesCache = 'C:\Users\11754\.gradle\caches\modules-2\files-2.1'
$servicesStdlib = "$servicesCache\org.jetbrains.kotlin\kotlin-stdlib\2.4.20\94c1451890d164aed65d43b3db0b7ecef7c183e7\kotlin-stdlib-2.4.20.jar"
$servicesCoroutines = "$servicesCache\org.jetbrains.kotlinx\kotlinx-coroutines-core-jvm\1.11.0\3d57dc678bd8d72a60e7adf0eca5c54e3f4f4b79\kotlinx-coroutines-core-jvm-1.11.0.jar"
$servicesAnnotations = "$servicesCache\org.jetbrains\annotations\23.0.0\8cc20c07506ec18e0834947b84a864bfc094484e\annotations-23.0.0.jar"
$servicesCompilerCp = @("$servicesCache\org.jetbrains.kotlin\kotlin-compiler-embeddable\2.4.20\23b042894dcabe39edd0f8bd30b7be0f25fe9933\kotlin-compiler-embeddable-2.4.20.jar", $servicesStdlib, "$servicesCache\org.jetbrains.kotlin\kotlin-reflect\2.4.20\a550e029f875982678926dc574e7b4c15ac71d8b\kotlin-reflect-2.4.20.jar", "$servicesCache\org.jetbrains.kotlin\kotlin-script-runtime\2.4.20\c5d2fe2964e557067ce970573bbc7ffa74f57cf4\kotlin-script-runtime-2.4.20.jar", $servicesCoroutines, $servicesAnnotations) -join ';'
$servicesRuntimeCp = @($servicesStdlib, $servicesCoroutines, $servicesAnnotations, "$servicesCache\dev.zacsweers.metro\runtime-jvm\1.4.2\8f3a81f335aa618dae140f9c7232877b3f05edbc\runtime-jvm-1.4.2.jar") -join ';'
& 'D:\ling\JAVA1\bin\java.exe' -cp $servicesCompilerCp org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath $servicesRuntimeCp -d '.review-tmp\webdav-transport\services-classes' 'core\update\src\main\kotlin\voice\core\update\AnnouncementChecker.kt' 'core\sleeptimer\impl\src\main\kotlin\voice\core\sleeptimer\IsTimeInRange.kt' 'docs\code-review-2026-12-07\evidence\services-probe.kt'
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& 'D:\ling\JAVA1\bin\java.exe' -cp ".review-tmp\webdav-transport\services-classes;$servicesRuntimeCp" voice.core.review.ServicesProbe

$sensorRuntimeCp = $servicesRuntimeCp + ";$servicesCache\com.squareup\seismic\1.0.3\f124db428fe8c9680c000300c99570efade49b66\seismic-1.0.3.jar"
& 'D:\ling\JAVA1\bin\java.exe' -cp $servicesCompilerCp org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath $sensorRuntimeCp -d '.review-tmp\webdav-transport\sensor-classes' 'core\sleeptimer\impl\src\main\kotlin\voice\core\sleeptimer\ShakeDetector.kt' 'core\sleeptimer\impl\src\main\kotlin\voice\core\sleeptimer\ShakeDetectorImpl.kt' 'docs\code-review-2026-12-07\evidence\services-sensor-probe\Hardware.kt' 'docs\code-review-2026-12-07\evidence\services-sensor-probe\Context.kt' 'docs\code-review-2026-12-07\evidence\services-sensor-probe\ContextService.kt' 'docs\code-review-2026-12-07\evidence\services-sensor-probe\SensorProbe.kt'
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& 'D:\ling\JAVA1\bin\java.exe' -cp ".review-tmp\webdav-transport\sensor-classes;$sensorRuntimeCp" voice.core.review.SensorProbe
```

两次命令均退出 0，实际 stdout 分别为：

```text
announcementRequestedHosts=[raw.githubusercontent.com, cdn.jsdelivr.net]
announcementAfterPrimaryBlank=stale-withdrawn-announcement
injectedClockZone=UTC
currentSystemZone=Asia/Shanghai
autoSleepWithRetainedClock=false time=15:00
autoSleepWithCurrentZone=true time=23:00
```

```text
sensorRegistrationsBeforeShake=1
sensorRegistrationsAfterSuccessfulDetect=1
sensorRegistrationsAfterCompletedJobCancel=1
sensorRegistrationsAfterExplicitLibraryStop=0
```

编译阶段仅出现 Kotlin 编译器的 `sun.misc.Unsafe::invokeCleaner` 弃用警告及公告源码使用 `URL(String)` 的 JDK 弃用警告，没有编译错误。
