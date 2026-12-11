"""Create a verified text delta between two baseline-rooted audit snapshots.

Reads the prior non-test unified diff and initial ZIP to reconstruct previous
bytes. Verifies reconstructed SHA-256 before producing an incremental diff.
Never writes into any source tree or replaces an existing artifact.
"""
from __future__ import annotations

from datetime import datetime, timezone
import difflib
import hashlib
import json
from pathlib import Path
import re
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[3]
PARTS = ROOT / "docs/validation-2026-12-07/parts"


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def state(audit: dict, baseline: dict) -> dict:
    files = {path: {"sha256": item["sha256"], "bytes": item["bytes"]} for path, item in baseline.items()}
    for item in audit["changes"]:
        if item["current"] is None:
            files.pop(item["path"], None)
        else:
            files[item["path"]] = item["current"]
    return files


def previous_text(path: str, initial: bytes, old_item: dict | None, prior_diff: str) -> bytes:
    if old_item is None:
        return initial
    expected = old_item["current"]
    if expected is None or expected.get("kind") != "text":
        raise ValueError(f"Previous changed file must be text: {path}")
    blocks = prior_diff.split("\n### ")
    block = next((block for block in blocks if block.startswith(path + "\n")), None)
    if block is None:
        raise ValueError(f"Missing prior text diff: {path}")
    initial_lines = initial.decode("utf-8-sig").splitlines()
    result = []
    consumed = 0
    started = False
    for line in block.splitlines():
        match = re.match(r"^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@", line)
        if match:
            position = max(0, int(match.group(1)) - 1)
            if position < consumed:
                raise ValueError("Overlapping previous hunks")
            result.extend(initial_lines[consumed:position])
            consumed = position
            started = True
        elif started and line.startswith(" "):
            if consumed >= len(initial_lines) or initial_lines[consumed] != line[1:]:
                raise ValueError(f"Previous diff context mismatch in {path}")
            result.append(line[1:])
            consumed += 1
        elif started and line.startswith("-"):
            if consumed >= len(initial_lines) or initial_lines[consumed] != line[1:]:
                raise ValueError(f"Previous removed line mismatch in {path}")
            consumed += 1
        elif started and line.startswith("+"):
            result.append(line[1:])
    result.extend(initial_lines[consumed:])
    crlf, lf = expected.get("crlfCount", 0), expected.get("lfOnlyCount", 0)
    if crlf and lf:
        raise ValueError("Mixed line endings require an original source archive")
    separator = "\r\n" if crlf else "\n"
    terminators = crlf + lf
    if terminators not in (len(result), len(result) - 1):
        raise ValueError("Could not reconstruct final newline")
    output = separator.join(result) + (separator if terminators == len(result) else "")
    data = (b"\xef\xbb\xbf" if expected.get("utf8Bom") else b"") + output.encode("utf-8")
    if digest(data) != expected["sha256"] or len(data) != expected["bytes"]:
        raise ValueError(f"Previous SHA/size reconstruction failed: {path}")
    return data


def main() -> None:
    old_label, new_label = sys.argv[1:]
    if not all(re.fullmatch(r"[A-Za-z0-9_-]+", value) for value in (old_label, new_label)):
        raise SystemExit("Use simple unique labels")
    old_path, new_path = PARTS / f"{old_label}.json", PARTS / f"{new_label}.json"
    output_json = PARTS / f"{new_label}-verified-delta.json"
    output_diff = PARTS / f"{new_label}-since-snapshot03.diff"
    if output_json.exists() or output_diff.exists():
        raise SystemExit("Unique delta output already exists")
    old, new = json.loads(old_path.read_text(encoding="utf-8")), json.loads(new_path.read_text(encoding="utf-8"))
    manifest = json.loads((ROOT / new["manifest"]["path"]).read_text(encoding="utf-8"))
    baseline = {item["path"]: item for item in manifest["files"]}
    old_state, new_state = state(old, baseline), state(new, baseline)
    old_changes = {item["path"]: item for item in old["changes"]}
    new_changes = {item["path"]: item for item in new["changes"]}
    prior_diff = (ROOT / old["productionDiff"]).read_text(encoding="utf-8")
    paths = [path for path in sorted(set(old_state) | set(new_state)) if (old_state.get(path) or {}).get("sha256") != (new_state.get(path) or {}).get("sha256")]
    records, diffs = [], []
    with zipfile.ZipFile(ROOT / manifest["archive"]) as archive:
        for path in paths:
            item = new_changes[path]
            original = archive.read(path) if path in baseline else b""
            if path in baseline and digest(original) != baseline[path]["sha256"]:
                raise ValueError("Initial ZIP hash mismatch")
            current = (ROOT / path).read_bytes() if path in new_state else b""
            if path in new_state and digest(current) != new_state[path]["sha256"]:
                raise ValueError("Current input drift")
            before = b""
            verified = path not in old_state
            if path in old_state:
                before = previous_text(path, original, old_changes.get(path), prior_diff)
                verified = digest(before) == old_state[path]["sha256"]
            records.append({"path": path, "category": item["category"], "baseline": baseline.get(path), "previous": old_state.get(path), "current": new_state.get(path), "previousBytesVerified": verified, "initialStatusMetadata": item["initialGitStatusMetadata"]})
            diffs.append("\n### " + path + "\n")
            diffs.extend(difflib.unified_diff([line + "\n" for line in before.decode("utf-8-sig").splitlines()], [line + "\n" for line in current.decode("utf-8-sig").splitlines()], fromfile=old_label + "/" + path, tofile=new_label + "/" + path, n=5))
    with output_diff.open("x", encoding="utf-8", newline="") as stream:
        stream.write("".join(diffs))
    result = {"createdAt": datetime.now(timezone.utc).isoformat(), "previousAudit": old_path.relative_to(ROOT).as_posix(), "currentAudit": new_path.relative_to(ROOT).as_posix(), "previousAuditSha256": digest(old_path.read_bytes()), "currentAuditSha256": digest(new_path.read_bytes()), "method": "previous non-test bytes reconstructed from initial ZIP plus prior unified diff, then verified against prior byte SHA-256 and size; no HEAD source contents", "changedPaths": len(records), "records": records, "deltaDiff": output_diff.relative_to(ROOT).as_posix(), "deltaDiffSha256": digest(output_diff.read_bytes())}
    with output_json.open("x", encoding="utf-8") as stream:
        json.dump(result, stream, ensure_ascii=False, indent=2)
    print(json.dumps({"verifiedDelta": output_json.relative_to(ROOT).as_posix(), "deltaDiff": result["deltaDiff"], "changedPaths": len(records), "allPreviousBytesVerified": all(item["previousBytesVerified"] for item in records), "currentAuditSha256": result["currentAuditSha256"], "deltaDiffSha256": result["deltaDiffSha256"]}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
