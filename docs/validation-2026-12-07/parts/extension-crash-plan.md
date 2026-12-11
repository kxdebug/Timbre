# EXT-02：真实进程中断补充夹具与主控方案

状态：**READY 供 lead 统一编译；尚未运行 Gradle、ADB 或任何进程终止。** 已有真实 DataStore I/O 拒绝的旧红及修复后设备通过仍以 [已有结果](extension-result.md) 为准。本交付不增加进程恢复完成结论，也不修改原设备 oracle。

本代理只新增 [设备入口](../../../app/src/androidTest/kotlin/voice/app/ExtensionCrashRecoveryDeviceTest.kt)、[自包含夹具](../../../app/src/androidTest/kotlin/voice/app/ExtensionCrashRecoveryFixtures.kt) 及本文。没有修改生产、已有测试、manifest、graph、构建、依赖或工具，也没有创建子代理。已读 [根约定](../../../AGENTS.md)、[架构](../../architecture.md)、[原计划](extension-plan.md)、[结果](extension-result.md)、真实 manager/store/provider 以及已有 Android fixture。最后的源码哈希由 lead 冻结构建时记录。

## 真实执行边界

每个 case 必须使用主控新生成的**小写 UUID v4**，首阶段拒绝已有目录。真实数据与证据均在 validation 包自己的 `files/audit-evidence/extension-crash/<caseId>/`。生产 manager 的 `filesDir` 与 `applicationContext.filesDir` 指向其下 `application-files/`，其内部 registry 与 live/backup/staging 目录只由真实生产代码写入。夹具不拼接损坏目录、不手动 rename/删脚本、不执行清理，也不触及正式包。

输入为真实 ZIP/JDR：唯一 packageId/sourceId 随 UUID 派生；v1 为 `1.0.0 + old.js`，v2 为 `2.0.0 + new.js`，同一 source 返回带 caseId 的不同标题。保存两份原始 JDR、SHA-256，重开重新核验原始 bytes、真实 JdrArchive 解析内容与版本。

构造 ExtensionStoreFactory、ExtensionManager、ExtensionEngineProvider 都在测试内反射，不更改生产可见性。每个 case/进程只创建一个真实生产 registry DataStore；测试反射替换 manager 已有的 `packagesStore$delegate` 为 `lazyOf(GateDataStore(actualStore))`，并立即断言 getter 返回同一 wrapper。构造、字段或 ART 反射不兼容属于**夹具失败**，不能算 EXT-02 业务红；旧 ce4 与新应用的实际兼容仍待统一 APK 实跑确认。

GateDataStore 的 `data` 直接委托真实 store，正常安装也经同一 wrapper 委托。中断组先真实提交 v1，不预热 Provider；仅为下一次 v2 updateData 布防。wrapper 进入真实 DataStore 的 transform，调用生产 transform 得到候选 v2，**在将候选值返回真实持久化代码之前**验证并保存检查点，然后 `awaitCancellation()`。这时实际 registry 仍等于已提交 v1，实际 live manifest/new.js 已为 v2，old.js 不在 live。当前修复是否留下 backup、原版是否已经删掉 backup 都如实拍存，不以 backup 存在与否放宽断言。

检查点文件先 `FileOutputStream.fd.sync()`，再以同目录唯一临时文件 rename 发布；已存在文件一律拒绝覆盖。发布检查点之前必须保存 registry/live/backup/staging 的文件清单、原始 registry/manifest/script bytes 与 SHA-256。检查点之后可选 runner 状态消息失败不会解除 gate。主控以**持久检查点文件**为权威，不能只等 logcat 或 runner 输出。

新 PID 在构造 manager 之前保存一份原始磁盘快照，再调用真实 `installed()`、创建全新 Provider 并用 Android QuickJS 执行 search，最后再快照和记录结果。Healthy 应仍是已提交 v2；interrupted 应仍是最后完成提交的 v1，registry 原始字节不变、live manifest/旧脚本与 registry 一致，fresh Provider 必须返回 case 专属 v1 标题。所有观测与执行异常先写结果文件，再运行正确性断言；失败现场保留。

## 四个独立入口与参数

**只能按方法选择，不能整类批跑，也不能由会自动超时取消协程的普通 runner 代管等待方法。** 不需要新增 manifest/graph/DI 接线。

| 顺序/用途 | `voice.app.ExtensionCrashRecoveryDeviceTest#` 后的方法名 | 首阶段持久标记 |
| --- | --- | --- |
| 健康控制的真实 v1→v2 安装，两版本均执行 QuickJS | `EXT02_commitHealthyV1ToV2ForFreshProcessControl` | `healthy-committed.json` |
| 同 healthy case 的新进程重开 | `EXT02_reopenHealthyV2InANewInstrumentationProcess` | 读取上项标记 |
| 独立 interrupted case：在 v2 注册表提交前永久等待外部 force-stop | `EXT02_waitBeforeV2RegistryCommitForExternalForceStop` | `commit-checkpoint.json` |
| 同 interrupted case 的新进程重开 | `EXT02_reopenInterruptedUpdateInANewInstrumentationProcess` | 读取上项标记 |

每次仪器调用必须提供：

- `-e extCrashCaseId <新的小写UUID-v4>`；每组 prepare/reopen 共用一个 UUID，两组之间和不同 APK 之间必须更换。
- `-e extCrashRunLabel <唯一阶段标签>`，例如 `before-kill` / `after-reopen`。只能字母数字开头，其余字母数字、点、下划线、连字符，最长 96；重跑标签拒绝覆盖。
- `-e extCrashImplementation <冻结实现标签>`，如 `baseline-ce4` / `round5-<hash前缀>`；两阶段相同。实际 app APK 与 test APK SHA-256 由夹具流式读取安装路径计算，不能用标签替代。

重开还必须提供：

- `-e extCrashExpectedOriginPid <主控读取的原Android PID>`。
- `-e extCrashExpectedCheckpointSha256 <主控收到的标记文件原始bytes之SHA-256>`。

夹具核验 case/mode、UID、package/source、规范路径、原始 JDR hash、原 snapshot hash、原观察记录、implementation 标签与实际两 APK hash。要求新 PID 和 `/proc/self/stat` 的 startTicks 都不同。每 case 只允许一次 reopen attempt，避免第一次恢复改变磁盘后，重复重开把结果冲绿；设施失败也请换 UUID 重新做完整两阶段。

仪器执行仍使用 `app.timbre.audiobook.validation.test/voice.app.VoiceJUnitRunner`。不能在 prepare 与 reopen 之间清数据、重新安装 APK 或切换实现。先让健康新进程控制通过，再执行中断组；之后再为另一冻结 APK 用全新 case 重放。

## lead 的主控流程

1. 协调冻结输入并统一编译 app/androidTest；归档源码、APK SHA-256、构建日志。新类没有依赖新增。
2. 对健康组：运行首方法，**检查 runner `OK (1 test)`**；读取健康标记、核对 case/版本/实际 APK；保存原始 bytes、hash、PID。对已经完成提交的 validation 包执行真实 force-stop，再单独运行 healthy reopen。
3. 对中断组：在受管理后台作业启动等待方法。45 秒内轮询 `adb exec-out run-as app.timbre.audiobook.validation cat files/audit-evidence/extension-crash/<caseId>/commit-checkpoint.json`。未等到有效标记时，只能记录前置/夹具失败，不能计为业务复现。
4. 收到标记后验证后台仪器仍在运行、`pidof` 包含该 PID、该 PID 的 `/proc/<pid>/stat` startTicks 等于标记。然后只执行 `adb -s 127.0.0.1:7555 shell am force-stop app.timbre.audiobook.validation`，保留命令输出及时间。确认旧进程消失，收取被杀仪器的原始日志；**等待方法被杀不是一条 PASS 测试**。
5. **在 reopen 前**以 `run-as ... tar -cf - files/audit-evidence/extension-crash/<caseId>` 导出真实终止后的文件快照，再新开仪器，以原 PID/marker hash/caseId 运行相应 reopen 方法。无论红绿都归档 runner 原文、case 全目录、设备系统信息。
6. 将「健康2阶段结果」「kill checkpoint/外部终止证据」「新PID业务断言」分别记账。只有真实终止后新进程观察到 registry/live/脚本/执行不一致，才是该窗口的有效业务红。自动超时、无 checkpoint、反射错误、QuickJS JNI/资源等设施初始化失败或零测试不算业务复现；已证实 registry/live 不一致且注册脚本读取 ENOENT 才能作为目标业务失败。

下面是可由 lead 从本文提取到自己的主控位置执行的 Python 参考实现；**本代理没有创建或执行脚本文件**。它不修改仓库工具，固定串号及唯一允许 force-stop 的包，不做卸载/清数据。建议先 `healthy` 后 `interrupted`，各独立一次调用。`run_device.py` 目前不支持这批自定义参数和提交检查点，不能原样套用其自动超时杀进程结果来宣称通过。

```python
import argparse, hashlib, json, os, re, subprocess, time, uuid
from datetime import datetime, timezone
from pathlib import Path

ap = argparse.ArgumentParser()
ap.add_argument('mode', choices=['healthy', 'interrupted'])
ap.add_argument('implementation')
a = ap.parse_args()
assert re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9_.-]{0,95}', a.implementation)
PKG = 'app.timbre.audiobook.validation'
SERIAL = '127.0.0.1:7555'
ADB = str(Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk/platform-tools/adb.exe')
BASE = [ADB, '-s', SERIAL]
case = str(uuid.uuid4())
root = Path('C:/Users/11754/Desktop/1/fm/.device-validation/review-fixes-20261207/logs')
out = root / ('EXT02-crash-' + a.mode + '-' + case)
out.mkdir(exist_ok=False)
relative = 'files/audit-evidence/extension-crash/' + case
marker_name = 'healthy-committed.json' if a.mode == 'healthy' else 'commit-checkpoint.json'
methods = {
    'healthy': ('EXT02_commitHealthyV1ToV2ForFreshProcessControl', 'EXT02_reopenHealthyV2InANewInstrumentationProcess'),
    'interrupted': ('EXT02_waitBeforeV2RegistryCommitForExternalForceStop', 'EXT02_reopenInterruptedUpdateInANewInstrumentationProcess'),
}
operations = []
state = {'caseId': case, 'mode': a.mode, 'implementation': a.implementation, 'passed': False}
prepare = None

def now():
    return datetime.now(timezone.utc).isoformat()

def capture(*args):
    cmd = BASE + list(args)
    p = subprocess.run(cmd, capture_output=True, timeout=10)
    operations.append({'at': now(), 'command': cmd, 'exit': p.returncode,
                       'stdout': p.stdout.decode('utf-8', 'replace'), 'stderr': p.stderr.decode('utf-8', 'replace')})
    return p

def instrument(method, label, extra=()):
    return BASE + ['shell', 'am', 'instrument', '-w', '-r',
        '-e', 'class', 'voice.app.ExtensionCrashRecoveryDeviceTest#' + method,
        '-e', 'extCrashCaseId', case, '-e', 'extCrashRunLabel', label,
        '-e', 'extCrashImplementation', a.implementation, *extra,
        PKG + '.test/voice.app.VoiceJUnitRunner']

def one_pass(path):
    text = path.read_text(encoding='utf-8', errors='replace')
    return bool(re.search(r'OK \(1 tests?\)', text)) and not any(
        x in text for x in ['FAILURES!!!', 'INSTRUMENTATION_FAILED', 'shortMsg=Process crashed'])

def export(name):
    path = out / name
    cmd = BASE + ['exec-out', 'run-as', PKG, 'tar', '-cf', '-', relative]
    with path.open('xb') as f:
        p = subprocess.run(cmd, stdout=f, stderr=subprocess.PIPE, timeout=15)
    operations.append({'at': now(), 'command': cmd, 'exit': p.returncode,
                       'stderr': p.stderr.decode('utf-8', 'replace'),
                       'sha256': hashlib.sha256(path.read_bytes()).hexdigest()})
    assert p.returncode == 0, 'Case evidence export failed'

try:
    first, reopen = methods[a.mode]
    first_log = out / 'prepare.txt'
    cmd = instrument(first, 'prepare')
    operations.append({'at': now(), 'command': cmd, 'kind': 'instrument-start'})
    with first_log.open('xb') as f:
        prepare = subprocess.Popen(cmd, stdout=f, stderr=subprocess.STDOUT)
        if a.mode == 'healthy':
            prepare.wait(timeout=45)
            assert one_pass(first_log), 'Healthy update prerequisite failed'
        deadline = time.monotonic() + 45
        marker_bytes = None
        while time.monotonic() < deadline:
            p = capture('exec-out', 'run-as', PKG, 'cat', relative + '/' + marker_name)
            if p.returncode == 0:
                marker = json.loads(p.stdout)
                assert marker['observation']['caseId'] == case
                assert marker['observation']['mode'] == a.mode
                assert marker['observation']['implementation'] == a.implementation
                marker_bytes = p.stdout
                break
            if a.mode == 'interrupted':
                assert prepare.poll() is None, 'Instrument ended without a valid gate marker'
            time.sleep(0.2)
        assert marker_bytes is not None, 'No checkpoint: fixture/prerequisite failure, not a reproduction'
        (out / marker_name).write_bytes(marker_bytes)
        digest = hashlib.sha256(marker_bytes).hexdigest()
        original_pid = str(marker['observation']['pid'])
        state.update({'originPid': original_pid, 'markerSha256': digest, 'checkpoint': marker})
        if a.mode == 'interrupted':
            assert prepare.poll() is None, 'Instrument must still be parked before force-stop'
            running = capture('shell', 'pidof', PKG)
            assert original_pid in running.stdout.decode().split(), 'Gate PID disappeared early'
            stat = capture('exec-out', 'run-as', PKG, 'cat', '/proc/' + original_pid + '/stat')
            assert stat.returncode == 0
            ticks = stat.stdout.decode().rsplit(') ', 1)[1].split()[19]
            assert ticks == marker['observation']['processStartTicks'], 'PID reused before force-stop'
        stopped = capture('shell', 'am', 'force-stop', PKG)
        assert stopped.returncode == 0, 'Explicit validation force-stop failed'
        prepare.wait(timeout=10)
    assert not capture('shell', 'pidof', PKG).stdout.strip(), 'Validation process still exists after force-stop'
    export('post-stop-case.tar')
    second_log = out / 'reopen.txt'
    cmd = instrument(reopen, 'reopen', ['-e', 'extCrashExpectedOriginPid', original_pid,
                                       '-e', 'extCrashExpectedCheckpointSha256', digest])
    operations.append({'at': now(), 'command': cmd, 'kind': 'fresh-instrument-start'})
    with second_log.open('xb') as f:
        p = subprocess.run(cmd, stdout=f, stderr=subprocess.STDOUT, timeout=45)
    state.update({'reopenAdbExit': p.returncode, 'passed': one_pass(second_log)})
except Exception as error:
    state['controllerError'] = repr(error)
    capture('shell', 'am', 'force-stop', PKG)
    if prepare is not None and prepare.poll() is None:
        try:
            prepare.wait(timeout=10)
        except subprocess.TimeoutExpired:
            prepare.terminate()  # Only the host adb client; never a different Android package.
            prepare.wait(timeout=5)
finally:
    try:
        export('final-case.tar')
    except Exception as error:
        state['exportError'] = repr(error)
        state['passed'] = False
    state['operations'] = operations
    (out / 'controller.json').write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding='utf-8')
    print(json.dumps({'directory': str(out), 'caseId': case, 'passed': state['passed']}, ensure_ascii=False))
raise SystemExit(0 if state['passed'] else 1)
```

主控参考脚本仍需 lead 在实际设备上核验；其 `passed` 只代表本次 reopened 单项断言及已完成的前置，不代表原 EXT 类、全部 94 项或用户界面 E2E 已通过。Android `am instrument` 被 force-stop 后可以退出 0 或报告 process crashed，必须保留原文并按主动中断阶段记账。

## 当前预期、剩余窗口与后续修复许可

源码观察：当前 manager 已把旧版本保留到 registry 提交成功，捕获异常时回滚，但尚无启动恢复；原版则在提交注册表前删除 backup。**因此可预期当前实现在本窗口仍可能是 registry=v1、live=v2、backup=v1，fresh Provider 找不到 old.js。该组合必须由真实 checkpoint→force-stop→新 PID 设备证据确认，不能把源码预期当成已复现。**

本阶段不实现恢复、不更改生产。若取得有效业务红，再由 lead 另行授权并实现最小恢复协议，然后为修复 APK 使用全新 UUID、相同两 JDR 结构与同一 oracle 重跑，并同时保留已有 I/O 故障和健康对照结果。

本方案可靠覆盖的是**两次目录 rename 都已完成、v2 的 registry 尚未持久化**的确定窗口；没有可靠覆盖 live→backup 与 staging→live 两次 rename 之间更早的窗口，也没有覆盖 registry 已提交而 backup 尚未删除的窗口。两者均保持未测，不能外推。

`am force-stop` 结束进程、不执行 Kotlin finally/异常回滚，可提供真实 Android 进程中断证据；它不等于突然断电、不验证目录元数据的掉电持久顺序，也不证明设备重启/系统恢复语义。夹具对检查点文件的 fd.sync 仅用于稳定主控接收，不应被描述成生产安装事务已获断电保证。测试依赖层的主动 gate 还延长了该窗口；不能由此估计现实用户遇到中断的概率。
