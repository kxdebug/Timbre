#!/usr/bin/env python3
"""Run the unchanged APP-02 script only in drive-isolated temporary repository fixtures."""
from __future__ import annotations

import difflib
import hashlib
import json
import os
import shutil
import subprocess
import tempfile
import time
from pathlib import Path

REPO = Path(__file__).resolve().parents[4]
EVIDENCE = Path(__file__).resolve().parent
HOST = Path(tempfile.gettempdir()) / "fm-app02-host-20261207-extension-repro"
JAVA = Path(r"D:\ling\JAVA1\bin\java.exe")
SUBST = Path(r"C:\Windows\System32\subst.exe")
CACHE = Path(r"C:\Users\11754\.gradle\caches\modules-2\files-2.1")
DRIVE = "R:"
TRACKED = ["scripts/new_module.main.kts", "build.gradle.kts", "settings.gradle.kts", "features/settings/build.gradle.kts"]


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def write_json(name: str, value) -> None:
    (EVIDENCE / name).write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")


def jar(group: str, artifact: str, version: str) -> Path:
    matches = list((CACHE / group / artifact / version).glob("*/*.jar"))
    assert len(matches) == 1, (artifact, version, matches)
    return matches[0]


def command(name: str, args: list[str], cwd: Path, timeout: int = 180) -> dict:
    start = time.monotonic_ns()
    command_record = {"argv": [str(a) for a in args], "cwd": str(cwd), "startedMonotonicNs": start}
    write_json(name + "-command.json", command_record)
    with (EVIDENCE / (name + "-stdout.txt")).open("wb") as out, (EVIDENCE / (name + "-stderr.txt")).open("wb") as err:
        completed = subprocess.run(args, cwd=str(cwd), stdin=subprocess.DEVNULL, stdout=out, stderr=err, timeout=timeout, check=False)
    result = {**command_record, "exitCode": completed.returncode, "elapsedMs": (time.monotonic_ns() - start) // 1_000_000}
    write_json(name + "-exit.json", result)
    return result


def snapshot(directory: Path) -> dict:
    return {p.relative_to(directory).as_posix(): {"sha256": digest(p.read_bytes()), "bytes": p.stat().st_size}
            for p in sorted(directory.rglob("*")) if p.is_file()}


def main() -> None:
    assert JAVA.is_file() and SUBST.is_file()
    assert HOST.is_dir() and HOST.resolve() != REPO.resolve()
    assert REPO.resolve() not in HOST.resolve().parents
    assert (HOST / "runtime/kotlin-main-kts-2.4.20.jar").is_file()
    initial = {p: digest((REPO / p).read_bytes()) for p in TRACKED}
    write_json("main-workspace-before.json", initial)
    home = HOST / "runtime-home"
    (home / ".m2").mkdir(parents=True, exist_ok=True)
    settings = home / ".m2/settings.xml"
    assert not settings.exists(), "Do not silently replace existing runtime configuration"
    settings.write_text('<settings><mirrors><mirror><id>apache-central</id><url>https://repo.maven.apache.org/maven2</url><mirrorOf>*</mirrorOf></mirror></mirrors></settings>', encoding="utf-8")
    cp = [jar("org.jetbrains.kotlin", a, "2.4.20") for a in (
        "kotlin-compiler-embeddable", "kotlin-stdlib", "kotlin-reflect", "kotlin-script-runtime",
        "kotlin-scripting-common", "kotlin-scripting-jvm", "kotlin-scripting-compiler-embeddable", "kotlin-scripting-compiler-impl-embeddable",
    )]
    cp += [jar("org.jetbrains.kotlinx", "kotlinx-coroutines-core-jvm", "1.11.0"), jar("org.jetbrains", "annotations", "23.0.0"), HOST / "runtime/kotlin-main-kts-2.4.20.jar"]
    write_json("runtime-jars.json", [{"path": str(p), "sha256": digest(p.read_bytes()), "bytes": p.stat().st_size} for p in cp])
    classpath = os.pathsep.join(str(p) for p in cp)
    base = [str(JAVA), "-Duser.home=" + str(home), "-Djava.io.tmpdir=" + str(HOST / "tmp"),
            "-Dkotlin.main.kts.compiled.scripts.cache.dir=" + str(HOST / "runtime/script-cache"),
            "-cp", classpath, "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler", "-no-stdlib", "-no-reflect", "-classpath", classpath]
    runtime_script = HOST / ".host/RuntimeProbe.main.kts"
    runtime_script.write_text('@file:DependsOn("com.github.ajalt.clikt:clikt-jvm:5.1.0")\nimport com.github.ajalt.clikt.core.CliktCommand\nprintln("resolvedClikt=" + CliktCommand::class.java.protectionDomain.codeSource.location)\nprintln("kotlin=" + KotlinVersion.CURRENT)\nprintln("args=" + args.joinToString())\n', encoding="utf-8")
    runtime = command("runtime-probe", base + ["-script", str(runtime_script), "--", "probe"], HOST / ".host")
    if runtime["exitCode"]:
        raise SystemExit("Runtime probe failed; repository script was not executed. Inspect runtime-probe logs.")
    assert "5.1.0" in (EVIDENCE / "runtime-probe-stdout.txt").read_text(encoding="utf-8-sig"), "Declared clikt version was not demonstrated"
    results = []
    for case_id, module in (("existing-module", ":features:settings"), ("root-colon", ":"), ("new-module-control", ":features:appregression")):
        case = HOST / ".host" / case_id
        assert not case.exists(), "Each case must start from a fresh isolated fixture"
        case.mkdir()
        for relative in TRACKED:
            destination = case / relative
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(REPO / relative, destination)
        assert digest((case / "scripts/new_module.main.kts").read_bytes()) == initial["scripts/new_module.main.kts"]
        shutil.copyfile(EVIDENCE / "App02PathProbe.java", case / "App02PathProbe.java")
        before = snapshot(case)
        write_json(case_id + "-before-hashes.json", before)
        before_build = (case / "build.gradle.kts").read_bytes()
        before_module = (case / "features/settings/build.gradle.kts").read_bytes()
        before_settings = (case / "settings.gradle.kts").read_bytes()
        # The empty-parent File constructor resolves to the drive root on Windows.
        # Map that drive root to THIS case so ':' cannot reach a real drive root.
        listed = subprocess.run([str(SUBST)], stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True, text=True).stdout
        assert not any(line.upper().startswith(DRIVE.upper() + "\\:") for line in listed.splitlines()), listed
        assert not Path(DRIVE + "\\").exists(), "Chosen fixture drive is occupied"
        subprocess.run([str(SUBST), DRIVE, str(case)], check=True)
        try:
            mapped = Path(DRIVE + "\\")
            assert (mapped / "scripts/new_module.main.kts").read_bytes() == (REPO / "scripts/new_module.main.kts").read_bytes()
            guard = command(case_id + "-path-guard", [str(JAVA), str(mapped / "App02PathProbe.java")], mapped)
            assert guard["exitCode"] == 0
            guard_text = (EVIDENCE / (case_id + "-path-guard-stdout.txt")).read_text(encoding="utf-8-sig")
            assert ("rootBuildTarget=" + DRIVE + "\\build.gradle.kts").lower() in guard_text.lower(), guard_text
            execution = command(case_id, base + ["-script", str(mapped / "scripts/new_module.main.kts"), "--", module], mapped)
        finally:
            listed = subprocess.run([str(SUBST)], stdout=subprocess.PIPE, stderr=subprocess.PIPE, check=True, text=True).stdout
            assert str(case).lower() in listed.lower(), "Do not remove a mapping that no longer points to this fixture"
            subprocess.run([str(SUBST), DRIVE, "/D"], check=True)
        after = snapshot(case)
        write_json(case_id + "-after-hashes.json", after)
        changed = [name for name in sorted(set(before) | set(after)) if before.get(name) != after.get(name)]
        result = {"case": case_id, "argument": module, "physicalFixture": str(case), "mappedDrive": DRIVE,
                  "scriptSha256": initial["scripts/new_module.main.kts"], "execution": execution,
                  "changedFiles": changed,
                  "rootBuildChanged": before_build != (case / "build.gradle.kts").read_bytes(),
                  "existingModuleBuildChanged": before_module != (case / "features/settings/build.gradle.kts").read_bytes(),
                  "settingsChanged": before_settings != (case / "settings.gradle.kts").read_bytes(),
                  "settingsTail": (case / "settings.gradle.kts").read_text(encoding="utf-8-sig").splitlines()[-3:]}
        for name in changed:
            path = case / name
            output = EVIDENCE / case_id / "after" / name
            output.parent.mkdir(parents=True, exist_ok=True)
            if path.is_file():
                shutil.copyfile(path, output)
        for name in ("build.gradle.kts", "features/settings/build.gradle.kts", "settings.gradle.kts"):
            output = EVIDENCE / case_id / "before" / name
            output.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(REPO / name, output)
            if name in changed:
                old = (REPO / name).read_text(encoding="utf-8-sig").splitlines(keepends=True)
                new = (case / name).read_text(encoding="utf-8-sig").splitlines(keepends=True)
                diff = "".join(difflib.unified_diff(old, new, fromfile="before/" + name, tofile="after/" + name))
                (EVIDENCE / (case_id + "-" + name.replace("/", "_") + ".diff")).write_text(diff, encoding="utf-8")
        write_json(case_id + "-result.json", result)
        results.append(result)
    final = {p: digest((REPO / p).read_bytes()) for p in TRACKED}
    write_json("main-workspace-after.json", final)
    summary = {"cases": results, "mainWorkspaceTrackedHashesUnchanged": initial == final,
               "mainWorkspacePathsChecked": TRACKED,
               "evidenceKind": "Real unchanged .main.kts execution on Windows/Java25 with declared clikt5.1.0; no Gradle or Android execution",
               "fixtureNote": "Minimal isolated repository copies of actual build/settings/script files, never original-script execution; SUBST also confines drive-root paths"}
    write_json("summary.json", summary)
    assert initial == final, "One of the tracked original files changed during reproduction"
    print(json.dumps(summary, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
