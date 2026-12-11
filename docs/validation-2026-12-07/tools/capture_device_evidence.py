"""Export only validation-package evidence into a fresh, hashed archive."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tarfile

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207'
label = sys.argv[1]
if not re.fullmatch(r'[A-Za-z0-9_-]+', label):
    raise SystemExit('Expected a simple unique label')
archive = BASE / (label + '-device-evidence.tar')
metadata = BASE / (label + '-device-evidence.json')
if archive.exists() or metadata.exists():
    raise SystemExit('Evidence label exists; refusing overwrite')
adb = Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk/platform-tools/adb.exe'
command = [str(adb), '-s', '127.0.0.1:7555', 'exec-out', 'run-as', 'app.timbre.audiobook.validation', 'tar', '-cf', '-', 'files/audit-evidence', 'files/validation-evidence']
with archive.open('xb') as stream:
    result = subprocess.run(command, cwd=ROOT, stdout=stream, stderr=subprocess.PIPE, timeout=90)
entries = []
with tarfile.open(archive) as source:
    for entry in source.getmembers():
        if not any(entry.name == root or entry.name.startswith(root + '/') for root in ('files/audit-evidence', 'files/validation-evidence')) or '..' in Path(entry.name).parts:
            raise ValueError('Unexpected evidence member: ' + entry.name)
        entries.append({'name': entry.name, 'bytes': entry.size, 'regularFile': entry.isfile()})
record = {'package': 'app.timbre.audiobook.validation', 'command': command, 'exitCode': result.returncode, 'stderr': result.stderr.decode('utf-8', errors='replace'), 'archive': archive.relative_to(ROOT).as_posix(), 'bytes': archive.stat().st_size, 'sha256': hashlib.sha256(archive.read_bytes()).hexdigest(), 'entries': entries, 'limits': 'Contains synthetic validation-package evidence accumulated by multiple runs; identify individual runs by case labels and instrumentation/APK metadata. No archive member was extracted into the source workspace.'}
with metadata.open('x', encoding='utf-8') as stream:
    json.dump(record, stream, ensure_ascii=False, indent=2)
print(json.dumps({key: value for key, value in record.items() if key != 'entries'} | {'entryCount': len(entries)}, ensure_ascii=False, indent=2))
raise SystemExit(result.returncode)
