# 扫描许可取消运行证据

主代理于 2026-12-07 直接编译当前 [PlaybackAwareIo.kt](../../../core/scanner/src/main/kotlin/voice/core/scanner/PlaybackAwareIo.kt)，未修改生产实现。探针使用项目同版 Kotlin 2.4.20、kotlinx-coroutines 1.11.0。以一个 [空闲播放门禁桩](scanner-idle-gate-stub.kt) 替代 Android/DI 环境：生产门禁在未等待播放的状态也会立即执行 block，因此该桩仅去除不相关的依赖，不改动待验证的获取/释放代码。

运行方式：

```powershell
& 'C:\Users\11754\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe' 'docs/code-review-2026-12-07/evidence/run_scanner_permit_probe.py'
```

[运行器](run_scanner_permit_probe.py) 载入现有编译器缓存，编译原函数、桩和 [探针](scanner-permit-probe.kt)，然后执行受控的两个部分获取取消场景。没有网络、真实媒体、真实缓存或数据库操作。

退出码 0，断言全部成立；[原始输出](scanner-permit-output.txt)：

```text
initialPermits=7
afterFirstCancelledPartialAcquire=6
afterSecondCancelledPartialAcquire=1
nextAnalysisCompleted=false
```

这证明取消会泄漏已经取得的许可，并能使后续正常任务无法获得所需的 6 个许可。100ms 只是探针的有界等待，用来防止验证进程永久挂起；它不代表对真实设备扫描时延的测量。该结果是当前函数的独立 JVM 运行证据，不等同 Android 完整扫描端到端复现。
