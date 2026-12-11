"""Additional read-only policy/retention checks for one immutable baseline audit."""
from __future__ import annotations

from collections import Counter
from datetime import datetime, timezone
import hashlib
import importlib.util
import json
from pathlib import Path
import re
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[3]
DOCS = ROOT / "docs/validation-2026-12-07"


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def main() -> None:
    label = sys.argv[1]
    if not re.fullmatch(r"[A-Za-z0-9_-]+", label):
        raise SystemExit("Use a simple audit label")
    source = DOCS / "parts" / f"{label}.json"
    destination = DOCS / "parts" / f"{label}-checks.json"
    if destination.exists():
        raise SystemExit("Checks output already exists")
    audit = json.loads(source.read_text(encoding="utf-8"))
    manifest = json.loads((ROOT / audit["manifest"]["path"]).read_text(encoding="utf-8"))
    entries = {item["path"]: item for item in manifest["files"]}
    changed = {item["path"]: item for item in audit["changes"]}
    spec = importlib.util.spec_from_file_location("baseline_audit", DOCS / "tools/baseline_diff_audit_round6.py")
    helpers = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(helpers)
    old_status = helpers.statuses((ROOT / ".device-validation/review-fixes-20261207/git-status-before.bin").read_bytes())
    recorded_current = {path: item["current"] for path, item in changed.items() if item["current"] is not None}
    recorded_current.update({path: entry for path, entry in entries.items() if path not in changed})
    mismatches = [path for path, expected in recorded_current.items() if not (ROOT / path).is_file() or digest((ROOT / path).read_bytes()) != expected["sha256"]]
    policy_paths = sorted(path for path in entries if (
        path in {"AGENTS.md", "docs/architecture.md", "settings.gradle.kts", "build.gradle.kts", "gradle.properties", "gradle/libs.versions.toml", "app/src/main/AndroidManifest.xml", "app/proguard.pro"}
        or path.startswith(("plugins/", "gradle/wrapper/"))
        or path.startswith("scripts/") and any(word in path for word in ("ci_", "release", "gradle_bootstrap"))
        or "/schemas/" in path
    ))
    policies = [{"path": path, "baselineSha256": entries[path]["sha256"], "currentSha256": digest((ROOT / path).read_bytes()), "unchanged": digest((ROOT / path).read_bytes()) == entries[path]["sha256"]} for path in policy_paths]
    with zipfile.ZipFile(ROOT / manifest["archive"]) as archive:
        old_app = archive.read("app/build.gradle.kts").decode("utf-8")
        app = (ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
        def section(value: str, start: str, end: str) -> str:
            return value[value.index(start):value.index(end)].replace("\r\n", "\n")
        checks = []
        for name, start, end in [
            ("identity-version-and-flavors", "  defaultConfig {", "  val signingPropertiesFile"),
            ("packaging-and-build-features", "  packaging {", "val validatePlayGoogleServices"),
            ("play-release-validation-task-wiring", "val validatePlayGoogleServices", "dependencies {"),
        ]:
            before, after = section(old_app, start, end), section(app, start, end)
            checks.append({"section": name, "baselineSha256NormalizedNewlines": digest(before.encode()), "currentSha256NormalizedNewlines": digest(after.encode()), "unchanged": before == after})
        before = section(old_app, "  val signingPropertiesFile", "  testOptions {").rstrip()
        after = section(app, "  val signingPropertiesFile", '  sourceSets.getByName("androidTest")').rstrip()
        checks.append({"section": "signing-and-build-types", "baselineSha256NormalizedNewlines": digest(before.encode()), "currentSha256NormalizedNewlines": digest(after.encode()), "unchanged": before == after})
    categories = sorted({item["category"] for item in audit["changes"]})
    category_counts = {kind: dict(Counter(item["status"] for item in audit["changes"] if item["category"] == kind)) for kind in categories}
    dirty = {p for p in entries if p in old_status}
    initial_status_counts = dict(Counter(old_status.get(path, "clean-or-not-listed") for path in entries))
    dirty_unchanged = sorted(p for p in dirty if p not in changed)
    dirty_modified = sorted(p for p in dirty if p in changed)
    imports_old, imports_new = set(), set()
    with zipfile.ZipFile(ROOT / manifest["archive"]) as archive:
        for path in entries:
            if path.startswith("core/") and "/src/main/" in path and path.endswith((".kt", ".java")):
                for imp in re.findall(r"^import\s+voice\.(?:app\.)?features\.[^\s;]+", archive.read(path).decode("utf-8-sig"), re.MULTILINE):
                    imports_old.add((path, imp))
    for path in recorded_current:
        if path.startswith("core/") and "/src/main/" in path and path.endswith((".kt", ".java")):
            for imp in re.findall(r"^import\s+voice\.(?:app\.)?features\.[^\s;]+", (ROOT / path).read_text(encoding="utf-8-sig"), re.MULTILINE):
                imports_new.add((path, imp))
    result = {
        "label": label,
        "checkedAt": datetime.now(timezone.utc).isoformat(),
        "sourceAudit": source.relative_to(ROOT).as_posix(),
        "sourceAuditSha256": digest(source.read_bytes()),
        "productionDiffSha256": digest((ROOT / audit["productionDiff"]).read_bytes()),
        "inputsDifferFromRecordedAudit": mismatches,
        "policyFiles": policies,
        "allListedPolicyFilesByteIdenticalToBaseline": all(item["unchanged"] for item in policies),
        "appBuildGuardedSections": checks,
        "allAppGuardedSectionsUnchanged": all(item["unchanged"] for item in checks),
        "changeCountsByCategoryAndStatus": category_counts,
        "baselineInitialGitStatusCounts": initial_status_counts,
        "initialDirtyFileCount": len(dirty),
        "initialDirtyFilesByteIdentical": dirty_unchanged,
        "initialDirtyFilesChanged": dirty_modified,
        "binaryChanges": [item for item in audit["changes"] if not item["textDiff"]],
        "coreMainFeatureImportsBefore": sorted([list(pair) for pair in imports_old]),
        "coreMainFeatureImportsCurrent": sorted([list(pair) for pair in imports_new]),
        "newCoreMainFeatureImports": sorted([list(pair) for pair in imports_new - imports_old]),
        "outsideSnapshotRiskPathCount": len(audit["outsideInitialSnapshotRiskPathMetadata"]),
        "note": "Status metadata identifies files that already differed from the index or were untracked at baseline; contents are compared only with the initial ZIP. No HEAD content was used. Guarded app sections normalize line endings; their complete file byte changes remain in the main audit.",
    }
    with destination.open("x", encoding="utf-8") as stream:
        json.dump(result, stream, ensure_ascii=False, indent=2)
        stream.write("\n")
    print(json.dumps({key: result[key] for key in ("sourceAudit", "inputsDifferFromRecordedAudit", "allListedPolicyFilesByteIdenticalToBaseline", "allAppGuardedSectionsUnchanged", "changeCountsByCategoryAndStatus", "baselineInitialGitStatusCounts", "initialDirtyFileCount", "newCoreMainFeatureImports", "outsideSnapshotRiskPathCount")}, ensure_ascii=False, indent=2))
    print(json.dumps({"checks": destination.relative_to(ROOT).as_posix(), "policyFiles": len(policies), "initialDirtyFilesByteIdentical": len(dirty_unchanged), "initialDirtyFilesChanged": len(dirty_modified), "binaryChanges": len(result["binaryChanges"])}, ensure_ascii=False))


if __name__ == "__main__":
    main()
