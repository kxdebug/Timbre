"""Capture or verify exact source inputs for a focused main-workspace check."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import subprocess

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207'
parser = argparse.ArgumentParser()
parser.add_argument('label')
parser.add_argument('--verify', action='store_true')
parser.add_argument('--prefix', action='append', default=[])
args = parser.parse_args()
if not re.fullmatch(r'[A-Za-z0-9_-]+', args.label):
    parser.error('Expected simple unique label')
metadata = BASE / (args.label + '-source-inputs.json')
if args.verify:
    record = json.loads(metadata.read_text(encoding='utf-8'))
    listed = subprocess.run(['git', 'ls-files', '-co', '--exclude-standard', '-z'], cwd=ROOT, capture_output=True, check=True).stdout.decode('utf-8').split('\0')
    current = {name for name in listed if name and any(name.startswith(prefix) for prefix in record['prefixes']) and (ROOT / name).is_file() and '/build/' not in name}
    expected = {entry['path'] for entry in record['files']}
    added = sorted(current - expected)
    removed = sorted(expected - current)
    changed = [entry['path'] for entry in record['files'] if not (ROOT / entry['path']).is_file() or hashlib.sha256((ROOT / entry['path']).read_bytes()).hexdigest() != entry['sha256']]
    result = {'checkedFiles': len(record['files']), 'changed': changed, 'added': added, 'removed': removed, 'passed': not (changed or added or removed)}
    verification = BASE / (args.label + '-source-verification.json')
    with verification.open('x', encoding='utf-8') as output:
        json.dump({'verifiedAt': datetime.now(timezone.utc).isoformat(), 'sourceInputs': metadata.relative_to(ROOT).as_posix(), **result}, output, indent=2)
    print(json.dumps(result))
    raise SystemExit(0 if result['passed'] else 1)
if metadata.exists() or not args.prefix:
    raise SystemExit('Need explicit prefixes and a fresh label')
for prefix in args.prefix:
    if '..' in Path(prefix).parts or Path(prefix).is_absolute():
        raise ValueError('Expected repository-relative prefixes')
listed = subprocess.run(['git', 'ls-files', '-co', '--exclude-standard', '-z'], cwd=ROOT, capture_output=True, check=True).stdout.decode('utf-8').split('\0')
paths = sorted({name for name in listed if name and any(name.startswith(prefix) for prefix in args.prefix) and (ROOT / name).is_file() and '/build/' not in name})
files = [{'path': name, 'bytes': (ROOT / name).stat().st_size, 'sha256': hashlib.sha256((ROOT / name).read_bytes()).hexdigest()} for name in paths]
record = {'capturedAt': datetime.now(timezone.utc).isoformat(), 'workspace': str(ROOT), 'prefixes': args.prefix, 'files': files}
with metadata.open('x', encoding='utf-8') as output:
    json.dump(record, output, ensure_ascii=False, indent=2)
print(json.dumps({'metadata': metadata.relative_to(ROOT).as_posix(), 'files': len(files), 'prefixes': args.prefix}, ensure_ascii=False))
