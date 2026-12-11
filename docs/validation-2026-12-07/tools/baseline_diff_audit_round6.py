"""Read-only comparison against the initial working-tree snapshot, never against HEAD.

Only creates uniquely named audit artifacts under the validation parts directory.
Does not extract the baseline over the workspace or modify existing inputs.
"""
from __future__ import annotations

import argparse
from collections import Counter
from datetime import datetime, timezone
import difflib
import hashlib
import json
from pathlib import Path, PurePosixPath
import re
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[3]
DOCS = ROOT / "docs/validation-2026-12-07"
PREFIXES = ("app/", "core/", "features/", "navigation/", "plugins/", "scripts/", "gradle/")
ROOTS = {"AGENTS.md", "settings.gradle.kts", "build.gradle.kts", "gradle.properties", "compose_stability.conf", "docs/architecture.md"}
EXCLUDED_COMPONENTS = {"build", ".gradle", ".kotlin"}


def sha(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def utc() -> str:
    return datetime.now(timezone.utc).isoformat()


def selected(path: str) -> bool:
    return (
        (path.startswith(PREFIXES) or path in ROOTS)
        and not EXCLUDED_COMPONENTS.intersection(PurePosixPath(path).parts)
        and "google-services.json" not in path
    )


def git_output(*args: str) -> bytes:
    return subprocess.run(["git", *args], cwd=ROOT, check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE).stdout


def text(data: bytes | None) -> str | None:
    if data is None:
        return ""
    if b"\x00" in data:
        return None
    try:
        return data.decode("utf-8-sig")
    except UnicodeDecodeError:
        return None


def category(path: str) -> str:
    parts = PurePosixPath(path).parts
    if "src" in parts:
        source_set = parts[parts.index("src") + 1]
        if source_set.lower().endswith("test") or source_set.lower().startswith("test"):
            return "test"
    if path.startswith("plugins/") or path.startswith("gradle/") or path.endswith((".gradle.kts", ".gradle")) or path == "gradle.properties":
        return "build"
    if path.startswith("scripts/"):
        return "script"
    if path.startswith("docs/") or path == "AGENTS.md":
        return "documentation"
    if "/res/" in path or "/assets/" in path or path.endswith("AndroidManifest.xml"):
        return "resource"
    if path.endswith((".kt", ".java")):
        return "production"
    return "other"


def record(path: str, data: bytes | None) -> dict | None:
    if data is None:
        return None
    decoded = text(data)
    result = {"sha256": sha(data), "bytes": len(data), "kind": "text" if decoded is not None else "binary"}
    if decoded is not None:
        result["crlfCount"] = data.count(b"\r\n")
        result["lfOnlyCount"] = data.count(b"\n") - data.count(b"\r\n")
        result["utf8Bom"] = data.startswith(b"\xef\xbb\xbf")
    return result


def camel(part: str) -> str:
    words = re.split(r"[-_]", part)
    return words[0] + "".join(word[:1].upper() + word[1:] for word in words[1:])


def module_aliases(sources: dict[str, bytes]) -> dict[str, str]:
    settings = text(sources.get("settings.gradle.kts")) or ""
    modules = re.findall(r'include\("(:[^"\n]+)"\)', settings)
    return {".".join(camel(p) for p in module.split(":")[1:]): module for module in modules}


def dependencies(sources: dict[str, bytes]) -> dict:
    aliases = module_aliases(sources)
    edges = []
    unresolved = []
    for name, data in sorted(sources.items()):
        if not name.endswith(("build.gradle.kts", "build.gradle")):
            continue
        source_module = ":" + str(PurePosixPath(name).parent).replace("/", ":")
        if source_module == ":.":
            source_module = ":"
        contents = text(data) or ""
        for line_number, line in enumerate(contents.splitlines(), 1):
            code = line.split("//", 1)[0]
            for accessor in re.findall(r"\bprojects\.([A-Za-z0-9_.]+)", code):
                if accessor in aliases:
                    edges.append({"source": source_module, "target": aliases[accessor], "file": name, "line": line_number, "statement": line.strip()})
                else:
                    unresolved.append({"file": name, "line": line_number, "accessor": accessor})
            for target in re.findall(r'\bproject\(\s*(?:path\s*=\s*)?"(:[^"\n]+)"', code):
                edges.append({"source": source_module, "target": target, "file": name, "line": line_number, "statement": line.strip()})
    forbidden = [item for item in edges if (item["source"].startswith(":core:") and item["target"].startswith(":features:")) or (item["source"].startswith(":features:") and item["target"].startswith(":features:") and item["source"] != item["target"])]
    return {"edges": edges, "forbidden": forbidden, "unresolvedAccessors": unresolved, "moduleAliases": aliases}


def statuses(raw: bytes) -> dict[str, str]:
    pieces = raw.decode("utf-8", errors="replace").split("\0")
    out = {}
    cursor = 0
    while cursor < len(pieces):
        entry = pieces[cursor]
        cursor += 1
        if not entry:
            continue
        status, path = entry[:2], entry[3:]
        out[path] = status
        if ("R" in status or "C" in status) and cursor < len(pieces):
            cursor += 1
    return out


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("label", help="Unique audit snapshot label")
    args = parser.parse_args()
    if not re.fullmatch(r"[A-Za-z0-9_-]+", args.label):
        parser.error("Use a simple audit label")
    output_json = DOCS / "parts" / (args.label + ".json")
    output_diff = DOCS / "parts" / (args.label + "-production.diff")
    if output_json.exists() or output_diff.exists():
        raise SystemExit("Audit output already exists; choose another label.")
    started = utc()
    manifest_path = DOCS / "baseline-source.json"
    manifest_bytes = manifest_path.read_bytes()
    manifest = json.loads(manifest_bytes)
    archive_path = ROOT / manifest["archive"]
    archive_bytes = archive_path.read_bytes()
    expected = {item["path"]: item for item in manifest["files"]}
    if len(expected) != len(manifest["files"]):
        raise SystemExit("Duplicate manifest paths")
    baseline = {}
    zip_records = []
    with zipfile.ZipFile(archive_path) as archive:
        entries = [item for item in archive.infolist() if not item.is_dir()]
        paths = [item.filename for item in entries]
        if len(set(paths)) != len(paths):
            raise SystemExit("Duplicate ZIP paths")
        if set(paths) != set(expected):
            raise SystemExit("ZIP path set differs from the initial manifest")
        for entry in entries:
            path = entry.filename
            if path.startswith("/") or ".." in PurePosixPath(path).parts or "\\" in path:
                raise SystemExit("Noncanonical ZIP input path")
            data = archive.read(entry)
            okay = sha(data) == expected[path]["sha256"] and len(data) == expected[path]["bytes"]
            zip_records.append({"path": path, "sha256": sha(data), "bytes": len(data), "matchesManifest": okay})
            baseline[path] = data
    if not all(item["matchesManifest"] for item in zip_records):
        raise SystemExit("ZIP content does not match the initial manifest")
    listed = {p for p in git_output("ls-files", "-co", "--exclude-standard", "-z").decode("utf-8").split("\0") if p}
    current_paths = {p for p in listed if selected(p) and (ROOT / p).is_file()}
    current_paths.update(p for p in expected if (ROOT / p).is_file())
    current = {p: (ROOT / p).read_bytes() for p in sorted(current_paths)}
    baseline_status_path = ROOT / ".device-validation/review-fixes-20261207/git-status-before.bin"
    initial_status = statuses(baseline_status_path.read_bytes()) if baseline_status_path.is_file() else {}
    current_status = statuses(git_output("status", "--porcelain=v1", "-z", "--untracked-files=all"))
    changes = []
    diffs = []
    all_counts = Counter()
    changed_counts = Counter()
    for name in sorted(set(baseline) | set(current)):
        before, after = baseline.get(name), current.get(name)
        kind = category(name)
        all_counts[kind] += 1
        if before == after:
            continue
        status = "added" if before is None else "deleted" if after is None else "modified"
        old_text, new_text = text(before), text(after)
        is_text = old_text is not None and new_text is not None
        normalized_old = (old_text or "").splitlines()
        normalized_new = (new_text or "").splitlines()
        hunks = list(difflib.unified_diff([line + "\n" for line in normalized_old], [line + "\n" for line in normalized_new], fromfile="baseline/" + name, tofile="current/" + name, n=4)) if is_text else []
        line_ops = list(difflib.SequenceMatcher(None, normalized_old, normalized_new, autojunk=False).get_opcodes()) if is_text else []
        deleted_lines = sum(i2 - i1 for op, i1, i2, j1, j2 in line_ops if op in ("replace", "delete"))
        added_lines = sum(j2 - j1 for op, i1, i2, j1, j2 in line_ops if op in ("replace", "insert"))
        item = {"path": name, "category": kind, "status": status, "baseline": record(name, before), "current": record(name, after), "textDiff": is_text, "addedLines": added_lines if is_text else None, "deletedLines": deleted_lines if is_text else None, "initialGitStatusMetadata": initial_status.get(name, "clean-or-not-listed"), "currentGitStatusMetadata": current_status.get(name, "clean-or-not-listed")}
        changes.append(item)
        changed_counts[kind] += 1
        if kind != "test":
            diffs.append("\n### " + name + "\n")
            diffs.append(json.dumps({key: item[key] for key in ("status", "baseline", "current")}, ensure_ascii=False) + "\n")
            if is_text:
                diffs.extend(hunks)
            else:
                diffs.append("[binary: hashes and byte counts only]\n")
    old_deps, new_deps = dependencies(baseline), dependencies(current)
    old_pairs = {(edge["source"], edge["target"]) for edge in old_deps["edges"]}
    new_pairs = {(edge["source"], edge["target"]) for edge in new_deps["edges"]}
    new_forbidden = [edge for edge in new_deps["forbidden"] if (edge["source"], edge["target"]) not in old_pairs]
    outside = []
    for path in sorted(listed):
        if path in expected or selected(path):
            continue
        low = path.lower()
        sensitive = low.startswith(("signing/", "keystore/", "fastlane/", ".github/", ".gitlab/")) or low.endswith((".jks", ".keystore")) or path in ("gradlew", "gradlew.bat", ".gitlab-ci.yml") or "google-services.json" in path
        if not sensitive or not (ROOT / path).is_file():
            continue
        # Never include credential bytes in the report; lack of a baseline is explicit.
        data = (ROOT / path).read_bytes()
        outside.append({"path": path, "currentSha256": sha(data), "currentBytes": len(data), "baselineContentAvailable": False, "initialStatusMetadata": initial_status.get(path, "clean-or-not-listed"), "currentStatusMetadata": current_status.get(path, "clean-or-not-listed"), "statusMetadataChanged": initial_status.get(path) != current_status.get(path)})
    unstable = []
    for path, data in current.items():
        full = ROOT / path
        if not full.is_file() or sha(full.read_bytes()) != sha(data):
            unstable.append(path)
    finished = utc()
    result = {
        "auditLabel": args.label,
        "startedAt": started,
        "finishedAt": finished,
        "root": str(ROOT),
        "comparison": "initial working-tree ZIP and manifest, not HEAD",
        "manifest": {"path": manifest_path.relative_to(ROOT).as_posix(), "sha256": sha(manifest_bytes), "files": len(expected), "totalBytes": sum(item["bytes"] for item in expected.values())},
        "archive": {"path": archive_path.relative_to(ROOT).as_posix(), "sha256": sha(archive_bytes), "archiveBytes": len(archive_bytes), "zipEntries": len(zip_records), "allEntryHashesAndSizesMatchManifest": True, "entries": zip_records},
        "selection": {"prefixes": PREFIXES, "rootFiles": sorted(ROOTS), "excludedDirectoryComponents": sorted(EXCLUDED_COMPONENTS), "excludedFilenameContains": "google-services.json", "discovery": "read-only git ls-files -co --exclude-standard; only path inventory, not a content comparison against HEAD"},
        "summary": {"baselineFiles": len(baseline), "currentSelectedFiles": len(current), "unionFiles": len(set(baseline) | set(current)), "unchangedBaselineFiles": sum(baseline.get(p) == current.get(p) for p in baseline), "changedOrAddedFiles": len(changes), "changesByStatus": dict(Counter(item["status"] for item in changes)), "changesByCategory": dict(changed_counts), "unionByCategory": dict(all_counts), "deletedBaselineFiles": [p for p in baseline if p not in current], "inputsChangedDuringCapture": unstable},
        "changes": changes,
        "dependencies": {"baseline": old_deps, "current": new_deps, "addedPairs": sorted([list(edge) for edge in new_pairs - old_pairs]), "removedPairs": sorted([list(edge) for edge in old_pairs - new_pairs]), "newForbiddenEdges": new_forbidden, "scope": "literal Gradle project accessors and project(path) declarations; no Gradle evaluation"},
        "outsideInitialSnapshotRiskPathMetadata": outside,
        "limits": ["Initial snapshot does not include .github/, fastlane/, signing/, wrapper launch scripts or excluded google-services credentials. Current hashes and unchanged status metadata cannot prove their initial bytes were preserved.", "User pre-existing staged/unstaged/untracked content is compared as archived bytes. Initial Git status is auxiliary metadata only; it cannot identify ownership of individual changed lines.", "Active playback repair may change files after this point-in-time snapshot. No build, unit test, Gradle dependency resolution or ADB action is part of this audit.", "Only non-test textual differences are included in the production diff artifact; tests are inventoried by path and hashes."],
        "productionDiff": output_diff.relative_to(ROOT).as_posix(),
    }
    output_json.parent.mkdir(parents=True, exist_ok=True)
    with output_diff.open("x", encoding="utf-8", newline="") as target:
        target.write("".join(diffs))
    with output_json.open("x", encoding="utf-8") as target:
        json.dump(result, target, ensure_ascii=False, indent=2)
        target.write("\n")
    print(json.dumps({"audit": output_json.relative_to(ROOT).as_posix(), "productionDiff": output_diff.relative_to(ROOT).as_posix(), "summary": result["summary"], "zipVerified": True, "newForbiddenEdges": new_forbidden, "addedDependencyPairs": result["dependencies"]["addedPairs"], "outsideSnapshotStatusMetadataChanges": [p for p in outside if p["statusMetadataChanged"]]}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
