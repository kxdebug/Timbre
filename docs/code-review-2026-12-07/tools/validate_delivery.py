"""Check final audit artifacts against the current reviewed workspace; no source edits."""
from __future__ import annotations

import csv
import hashlib
import json
import re
from collections import Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
OUT = ROOT / "docs/code-review-2026-12-07"
LINK = re.compile(r"!?\[[^\]\n]*\]\((<[^>\n]+>|[^\s)]+)\)")
errors: list[dict] = []


def problem(kind: str, **details) -> None:
    errors.append({"kind": kind, **details})


def main() -> None:
    inventory = json.loads((OUT / "source-inventory.json").read_text(encoding="utf-8-sig"))
    with (OUT / "coverage.csv").open(encoding="utf-8-sig", newline="") as stream:
        rows = list(csv.DictReader(stream))
    if set(inventory) != {row["path"] for row in rows} or len(rows) != len(inventory):
        problem("coverage_inventory_mismatch")
    changed = []
    for row in rows:
        source = ROOT / row["path"]
        data = source.read_bytes()
        if hashlib.sha256(data).hexdigest() != row["sha256"]:
            changed.append(row["path"])
        if len(data.decode("utf-8-sig").splitlines()) != int(row["lines"]):
            problem("line_count_mismatch", source=row["path"])
        if row["status"] != "full" or not row["reviewers"]:
            problem("incomplete_coverage", source=row["path"])
    if changed:
        problem("source_changed_after_coverage_snapshot", paths=changed)

    findings = json.loads((OUT / "findings.json").read_text(encoding="utf-8-sig"))
    items = findings["findings"]
    actual = dict(Counter(item["severity"] for item in items))
    if findings["total"] != len(items) or findings["counts"] != actual:
        problem("finding_count_mismatch")
    if len({item["id"] for item in items}) != len(items):
        problem("duplicate_finding_ids")
    for item in items:
        if not item["source"] or not item["line"]:
            problem("finding_missing_minimum_location", id=item["id"])

    part_paths = list((OUT / "parts").glob("*.md"))
    coverage_paths = list((OUT / "coverage").glob("*.json"))
    if {p.stem for p in part_paths} != {p.stem for p in coverage_paths}:
        problem("part_coverage_mismatch")
    for path in OUT.rglob("*.json"):
        json.loads(path.read_text(encoding="utf-8-sig"))

    checked_links = 0
    checked_line_anchors = 0
    for path in OUT.rglob("*.md"):
        text = path.read_text(encoding="utf-8-sig")
        for match in LINK.finditer(text):
            raw = match[1].strip("<>")
            if raw.startswith(("http://", "https://", "mailto:", "#", "app://")):
                continue
            name, _, anchor = raw.partition("#")
            candidates = [Path(name)] if re.match(r"^[A-Za-z]:[/\\]", name) else [path.parent / name, ROOT / name, OUT / name]
            target = next((p.resolve() for p in candidates if p.is_file()), None)
            checked_links += 1
            if target is None:
                problem("missing_link_target", report=path.relative_to(OUT).as_posix(), target=raw)
                continue
            line_anchor = re.fullmatch(r"L(\d+)(?:-L?(\d+))?", anchor)
            if line_anchor:
                checked_line_anchors += 1
                low = int(line_anchor[1])
                high = int(line_anchor[2] or low)
                line_count = len(target.read_text(encoding="utf-8-sig").splitlines())
                if not 1 <= low <= high <= line_count:
                    problem("invalid_line_anchor", report=path.relative_to(OUT).as_posix(), target=raw, targetLines=line_count)

    summary = json.loads((OUT / "coverage-summary.json").read_text(encoding="utf-8-sig"))
    if summary["sourceFiles"] != len(rows) or summary["sourceLines"] != sum(int(row["lines"]) for row in rows):
        problem("coverage_summary_mismatch")
    result = {
        "sourceFilesChecked": len(rows),
        "sourceLines": sum(int(row["lines"]) for row in rows),
        "allSourceHashesMatchCoverageSnapshot": not changed,
        "parts": len(part_paths),
        "findings": len(items),
        "severity": actual,
        "localLinksChecked": checked_links,
        "lineAnchorsChecked": checked_line_anchors,
        "errors": errors,
        "note": "Artifact and current-source consistency checks only; not another test execution or Android verification. Part reports may use repository-root paths, resolved against the repository after document-relative lookup."
    }
    (OUT / "delivery-validation.json").write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False, indent=2))
    if errors:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
