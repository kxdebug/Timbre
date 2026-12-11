"""Aggregate review coverage and existing Gradle JUnit XML; never edits app sources."""
from __future__ import annotations

import csv
import hashlib
import json
import re
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
OUT = ROOT / "docs/code-review-2026-12-07"
SOURCES = json.loads((OUT / "source-inventory.json").read_text(encoding="utf-8-sig"))


def normalize(raw: str) -> str:
    value = raw.replace("\\", "/")
    root = ROOT.as_posix().rstrip("/") + "/"
    if value.lower().startswith(root.lower()):
        value = value[len(root):]
    return value.removeprefix("./")


def group(path: str) -> str:
    parts = path.split("/")
    return "/".join(parts[:2]) if parts[0] in {"core", "features"} else parts[0]


def main() -> None:
    covered: dict[str, list[tuple[str, dict]]] = defaultdict(list)
    for file in sorted((OUT / "coverage").iterdir()):
        if file.suffix != ".json":
            continue
        items = json.loads(file.read_text(encoding="utf-8-sig"))
        if not isinstance(items, list):
            raise ValueError(f"Coverage must be an array: {file}")
        for item in items:
            path = normalize(item["path"])
            if item["status"] not in {"full", "partial"}:
                raise ValueError(f"Unknown coverage status in {file}: {item}")
            if not (ROOT / path).is_file():
                raise ValueError(f"Coverage references missing file: {path}")
            covered[path].append((file.stem, item))
    rows = []
    counts = Counter()
    module_counts = defaultdict(Counter)
    for path in sorted(SOURCES):
        entries = covered.get(path, [])
        status = "full" if any(x[1]["status"] == "full" for x in entries) else "partial" if entries else "unread"
        content = (ROOT / path).read_bytes()
        lines = len(content.decode("utf-8-sig").splitlines())
        counts[status] += 1
        module_counts[group(path)][status] += 1
        module_counts[group(path)]["lines"] += lines
        rows.append({"path": path, "status": status, "lines": lines,
                     "reviewers": ",".join(sorted({x[0] for x in entries})),
                     "sha256": hashlib.sha256(content).hexdigest()})
    with (OUT / "coverage.csv").open("w", encoding="utf-8-sig", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=["path", "status", "lines", "reviewers", "sha256"])
        writer.writeheader()
        writer.writerows(rows)
    summary = {"sourceFiles": len(SOURCES), "sourceLines": sum(x["lines"] for x in rows),
               "counts": dict(counts), "modules": {k: dict(v) for k, v in sorted(module_counts.items())},
               "remaining": [x["path"] for x in rows if x["status"] != "full"],
               "additionalCoveredFiles": sorted(set(covered) - set(SOURCES)),
               "coverageNote": "full means a named reviewer reported reading the complete file; it is not a proof of defect absence."}
    (OUT / "coverage-summary.json").write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    settings = (ROOT / "settings.gradle.kts").read_text(encoding="utf-8")
    modules = re.findall(r'include\("(:[^\"]+)"\)', settings)
    results = []
    for module in modules:
        module_dir = ROOT / module.removeprefix(":").replace(":", "/")
        task = "testFreeDebugUnitTest" if module == ":app" else "test" if module == ":core:extension-engine" else "testDebugUnitTest"
        result_dir = module_dir / "build/test-results" / task
        if not result_dir.is_dir():
            continue
        for file in result_dir.iterdir():
            if not file.name.startswith("TEST-") or file.suffix != ".xml":
                continue
            suite = ET.parse(file).getroot()
            results.append({"module": module, "task": task, "suite": suite.attrib.get("name", ""),
                            "tests": int(suite.attrib.get("tests", 0)), "failures": int(suite.attrib.get("failures", 0)),
                            "errors": int(suite.attrib.get("errors", 0)), "skipped": int(suite.attrib.get("skipped", 0)),
                            "timestamp": suite.attrib.get("timestamp", ""), "path": file.relative_to(ROOT).as_posix()})
    totals = {key: sum(x[key] for x in results) for key in ("tests", "failures", "errors", "skipped")}
    test_summary = {"totals": totals, "suites": len(results), "modulesWithResults": sorted({x["module"] for x in results}),
                    "note": "These are the XML results validated by the successful aggregate build; Gradle may reuse up-to-date tasks.",
                    "results": results}
    (OUT / "test-summary.json").write_text(json.dumps(test_summary, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"coverage": dict(counts), "sourceLines": summary["sourceLines"], "remainingCount": len(summary["remaining"]), "remainingSample": summary["remaining"][:25],
                      "tests": totals, "suites": len(results)}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
