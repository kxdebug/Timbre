"""Apply only reviewed test-only fixes to an independent frozen production workspace."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207'
parser = argparse.ArgumentParser()
parser.add_argument('label')
parser.add_argument('--workspace-label', required=True)
parser.add_argument('tests', nargs='+')
args = parser.parse_args()
for value in (args.label, args.workspace_label):
    if not re.fullmatch(r'[A-Za-z0-9_-]+', value):
        parser.error('simple unique label required')
metadata = BASE / (args.label + '-test-overlay.json')
if metadata.exists():
    raise SystemExit('Test overlay evidence label exists')
workspace = BASE / (args.workspace_label + '-workspace')
if not workspace.is_dir():
    raise SystemExit('Expected prepared source workspace')
changes = []
for name in args.tests:
    if '/src/test/' not in name or not name.endswith('.kt') or not (ROOT / name).resolve().is_relative_to(ROOT):
        raise ValueError('Only explicit Kotlin tests can be copied')
    source = ROOT / name
    target = workspace / name
    before = target.read_bytes() if target.exists() else None
    current = source.read_bytes()
    changes.append({'path': name, 'beforeSha256': hashlib.sha256(before).hexdigest() if before is not None else None, 'afterSha256': hashlib.sha256(current).hexdigest()})
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(current)
record = {'appliedAt': datetime.now(timezone.utc).isoformat(), 'sourceWorkspace': str(workspace), 'changes': changes, 'note': 'Reviewed test-only compile fixes; all archived production files remain untouched.'}
with metadata.open('x', encoding='utf-8') as output:
    json.dump(record, output, ensure_ascii=False, indent=2)
print(json.dumps(record, ensure_ascii=False, indent=2))
