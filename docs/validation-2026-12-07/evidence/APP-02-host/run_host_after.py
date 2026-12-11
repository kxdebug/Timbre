"""Run the repaired script in fresh SUBST-isolated fixtures; keep baseline evidence intact."""
from __future__ import annotations

import importlib.util
import json
import shutil
import subprocess
from pathlib import Path

BASE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("app02_probe", BASE / "run_host_probe.py")
probe = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(probe)
OUTPUT = BASE / "after"
assert not OUTPUT.exists(), "Do not replace an existing after run"
OUTPUT.mkdir()
probe.EVIDENCE = OUTPUT


def main() -> None:
    source_before = {name: probe.digest((probe.REPO / name).read_bytes()) for name in probe.TRACKED}
    probe.write_json("main-workspace-before.json", source_before)
    runtime_command = json.loads((BASE / "runtime-probe-command.json").read_text(encoding="utf-8"))["argv"]
    runtime_command = runtime_command[:runtime_command.index("-script")]
    cases = [
        ("existing-module", ":features:settings", False, None),
        ("root-colon", ":", False, None),
        ("new-module-control", ":features:appregression", True, None),
        ("empty-middle-segment", ":features::validation", False, None),
        ("empty-final-segment", ":features:", False, None),
        ("empty-first-segment", "::features", False, None),
        ("illegal-segment", ":features:bad-name", False, None),
        ("missing-leading-colon", "features:missing", False, None),
        ("existing-empty-directory", ":features:emptyfixture", False, "directory"),
        ("registered-without-directory", ":features:registeredonly", False, "registered"),
    ]
    results = []
    for case_id, argument, should_create, setup in cases:
        case = probe.HOST / ".host" / ("after-" + case_id)
        assert not case.exists()
        case.mkdir()
        for name in probe.TRACKED:
            dest = case / name
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(probe.REPO / name, dest)
        shutil.copyfile(BASE / "App02PathProbe.java", case / "App02PathProbe.java")
        if setup == "directory":
            (case / "features/emptyfixture").mkdir()
        elif setup == "registered":
            with (case / "settings.gradle.kts").open("a", encoding="utf-8") as stream:
                stream.write('\ninclude(":features:registeredonly")\n')
        before = probe.snapshot(case)
        directories_before = {p.relative_to(case).as_posix() for p in case.rglob("*") if p.is_dir()}
        probe.write_json(case_id + "-before-hashes.json", before)
        assert not Path(probe.DRIVE + "\\").exists()
        subprocess.run([str(probe.SUBST), probe.DRIVE, str(case)], check=True)
        try:
            mapped = Path(probe.DRIVE + "\\")
            guard = probe.command(case_id + "-path-guard", [str(probe.JAVA), str(mapped / "App02PathProbe.java")], mapped)
            guard_text = (OUTPUT / (case_id + "-path-guard-stdout.txt")).read_text(encoding="utf-8-sig")
            assert guard["exitCode"] == 0
            assert ("rootBuildTarget=" + probe.DRIVE + "\\build.gradle.kts").lower() in guard_text.lower()
            execution = probe.command(case_id, runtime_command + ["-script", str(mapped / "scripts/new_module.main.kts"), "--", argument], mapped)
            repeated = None
            if should_create:
                first_snapshot = probe.snapshot(case)
                repeated = probe.command(case_id + "-repeat", runtime_command + ["-script", str(mapped / "scripts/new_module.main.kts"), "--", argument], mapped)
                assert repeated["exitCode"] != 0
                assert probe.snapshot(case) == first_snapshot
        finally:
            current = subprocess.run([str(probe.SUBST)], stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, check=True).stdout
            assert str(case).lower() in current.lower()
            subprocess.run([str(probe.SUBST), probe.DRIVE, "/D"], check=True)
        after = probe.snapshot(case)
        directories_after = {p.relative_to(case).as_posix() for p in case.rglob("*") if p.is_dir()}
        probe.write_json(case_id + "-after-hashes.json", after)
        changed = [name for name in sorted(set(before) | set(after)) if before.get(name) != after.get(name)]
        if should_create:
            assert execution["exitCode"] == 0, execution
            assert changed == ["features/appregression/build.gradle.kts", "settings.gradle.kts"], changed
            assert (case / "features/appregression/build.gradle.kts").is_file()
            assert (case / "settings.gradle.kts").read_text(encoding="utf-8-sig").count('include(":features:appregression")') == 1
        else:
            assert execution["exitCode"] != 0, execution
            assert before == after, changed
            assert directories_before == directories_after
        assert before["build.gradle.kts"] == after["build.gradle.kts"]
        assert before["features/settings/build.gradle.kts"] == after["features/settings/build.gradle.kts"]
        results.append({"case": case_id, "argument": argument, "physicalFixture": str(case), "exitCode": execution["exitCode"],
                        "changedFiles": changed, "originalBuildFilesByteIdentical": True,
                        "settingsByteIdentical": before["settings.gradle.kts"] == after["settings.gradle.kts"],
                        "newDirectoryPaths": sorted(directories_after - directories_before),
                        "repeatExitCode": repeated["exitCode"] if repeated else None})
    source_after = {name: probe.digest((probe.REPO / name).read_bytes()) for name in probe.TRACKED}
    probe.write_json("main-workspace-after.json", source_after)
    assert source_before == source_after
    summary = {"scriptSha256": source_before["scripts/new_module.main.kts"], "cases": results,
               "mainWorkspaceTrackedHashesUnchangedDuringAfterRun": True,
               "evidenceKind": "Actual repaired .main.kts in fresh SUBST temp repository copies, same Kotlin2.4.20/clikt5.1.0 runtime; no Gradle/ADB"}
    probe.write_json("summary.json", summary)
    print(json.dumps(summary, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
