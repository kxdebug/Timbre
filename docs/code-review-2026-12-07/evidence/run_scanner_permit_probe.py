"""Compile the current scanner permit source with an idle-gate stub and run it."""
import os
import subprocess
from pathlib import Path

root = Path(__file__).resolve().parents[3]
evidence = root / "docs/code-review-2026-12-07/evidence"
cache = Path(os.environ["USERPROFILE"]) / ".gradle/caches/modules-2/files-2.1"
artifacts = {
    "compiler": "org.jetbrains.kotlin/kotlin-compiler-embeddable/2.4.20/23b042894dcabe39edd0f8bd30b7be0f25fe9933/kotlin-compiler-embeddable-2.4.20.jar",
    "stdlib": "org.jetbrains.kotlin/kotlin-stdlib/2.4.20/94c1451890d164aed65d43b3db0b7ecef7c183e7/kotlin-stdlib-2.4.20.jar",
    "reflect": "org.jetbrains.kotlin/kotlin-reflect/2.4.20/a550e029f875982678926dc574e7b4c15ac71d8b/kotlin-reflect-2.4.20.jar",
    "script": "org.jetbrains.kotlin/kotlin-script-runtime/2.4.20/c5d2fe2964e557067ce970573bbc7ffa74f57cf4/kotlin-script-runtime-2.4.20.jar",
    "coroutines": "org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.11.0/3d57dc678bd8d72a60e7adf0eca5c54e3f4f4b79/kotlinx-coroutines-core-jvm-1.11.0.jar",
    "annotations": "org.jetbrains/annotations/23.0.0/8cc20c07506ec18e0834947b84a864bfc094484e/annotations-23.0.0.jar",
}
paths = {key: str(cache / value) for key, value in artifacts.items()}
for file in paths.values():
    if not Path(file).is_file():
        raise FileNotFoundError(file)
compiler_cp = os.pathsep.join(paths.values())
runtime_cp = os.pathsep.join(paths[key] for key in ("stdlib", "coroutines", "annotations"))
classes = root / ".review-tmp/scanner-permit-probe/classes"
classes.mkdir(parents=True, exist_ok=True)
source = root / "core/scanner/src/main/kotlin/voice/core/scanner/PlaybackAwareIo.kt"
command = ["java", "-cp", compiler_cp, "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect", "-jvm-target", "17", "-classpath", runtime_cp, "-d", str(classes), str(source), str(evidence / "scanner-idle-gate-stub.kt"), str(evidence / "scanner-permit-probe.kt")]
subprocess.run(command, check=True, cwd=root, timeout=45)
result = subprocess.run(["java", "-cp", str(classes) + os.pathsep + runtime_cp, "voice.core.scanner.Scanner_permit_probeKt"], check=True, cwd=root, timeout=10, capture_output=True, text=True)
print(result.stdout, end="")
(evidence / "scanner-permit-output.txt").write_text(result.stdout, encoding="utf-8")
