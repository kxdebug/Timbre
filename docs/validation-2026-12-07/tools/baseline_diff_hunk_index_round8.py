"""Index a frozen audit diff and append explicit per-file review notes.

No source changes. New immutable output labels only. Each ledger entry refers
to the hash and exact hunk ranges of the fixed evidence, not the live workspace.
"""
from pathlib import Path
import hashlib
import json
import re
import sys

ROOT = Path(__file__).resolve().parents[3]
PARTS = ROOT / 'docs/validation-2026-12-07/parts'
label = sys.argv[1]
if not re.fullmatch(r'[A-Za-z0-9_-]+', label):
    raise SystemExit('simple label required')
audit_path = PARTS / (label + '.json')
audit = json.loads(audit_path.read_text(encoding='utf-8'))
diff_path = ROOT / audit['productionDiff']
lines = diff_path.read_text(encoding='utf-8').splitlines()
starts = [i for i, line in enumerate(lines) if line.startswith('### ')]
changes = {item['path']: item for item in audit['changes']}
records = []
for index, start in enumerate(starts):
    end = starts[index + 1] if index + 1 < len(starts) else len(lines)
    path = lines[start][4:]
    record = {
        'index': index + 1, 'path': path, 'category': changes[path]['category'],
        'diffStartLine': start + 1, 'diffEndLine': end,
        'hunks': [{'diffLine': start + offset + 1, 'header': line} for offset, line in enumerate(lines[start:end]) if line.startswith('@@ ')],
        'baseline': changes[path]['baseline'], 'current': changes[path]['current'],
        'initialGitStatusMetadata': changes[path]['initialGitStatusMetadata'],
        'reviewStatus': 'pending', 'reviewNotes': None,
    }
    records.append(record)
output = PARTS / (label + '-hunk-index.json')
with output.open('x', encoding='utf-8') as stream:
    json.dump({'audit': audit_path.relative_to(ROOT).as_posix(), 'diff': audit['productionDiff'], 'diffSha256': hashlib.sha256(diff_path.read_bytes()).hexdigest(), 'nonTestFiles': len(records), 'hunkCount': sum(len(item['hunks']) for item in records), 'records': records}, stream, ensure_ascii=False, indent=2)
print(json.dumps({'index': output.relative_to(ROOT).as_posix(), 'files': len(records), 'hunks': sum(len(item['hunks']) for item in records), 'diffLines': len(lines), 'diffSha256': hashlib.sha256(diff_path.read_bytes()).hexdigest()}, ensure_ascii=False))
