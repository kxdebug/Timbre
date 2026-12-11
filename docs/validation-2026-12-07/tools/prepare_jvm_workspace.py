"""Make a new immutable-source JVM verification workspace from an archived snapshot."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import shutil
import zipfile

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207'
parser = argparse.ArgumentParser()
parser.add_argument('label')
parser.add_argument('--source-label', required=True)
parser.add_argument('--copy-test', action='append', default=[])
args = parser.parse_args()
for value in (args.label, args.source_label):
    if not re.fullmatch(r'[A-Za-z0-9_-]+', value):
        parser.error('simple label required')
destination = BASE / (args.label + '-workspace')
metadata = BASE / (args.label + '-workspace.json')
if destination.exists() or metadata.exists():
    raise SystemExit('Workspace label exists; no overwrite')
source_metadata_path = BASE / (args.source_label + '-artifacts.json')
source_metadata = json.loads(source_metadata_path.read_text(encoding='utf-8'))
archive = ROOT / source_metadata['sourceArchive']
assert hashlib.sha256(archive.read_bytes()).hexdigest() == source_metadata['sourceArchiveSha256']
destination.mkdir()
with zipfile.ZipFile(archive) as package:
    for entry in package.infolist():
        path = destination / entry.filename
        if not path.resolve().is_relative_to(destination.resolve()) or entry.is_dir():
            raise ValueError('Unexpected source archive entry: ' + entry.filename)
        path.parent.mkdir(parents=True, exist_ok=True)
        with path.open('xb') as output:
            output.write(package.read(entry))
for wrapper in ('gradlew.bat', 'gradlew'):
    shutil.copyfile(ROOT / wrapper, destination / wrapper)
changes = []
for name in args.copy_test:
    if '/src/test/' not in name or not name.endswith('.kt') or not (ROOT / name).resolve().is_relative_to(ROOT):
        raise ValueError('Only explicitly approved Kotlin test inputs can be copied')
    path = destination / name
    before = hashlib.sha256(path.read_bytes()).hexdigest() if path.exists() else None
    data = (ROOT / name).read_bytes()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)
    changes.append({'path': name, 'snapshotSha256': before, 'verifiedTestSha256': hashlib.sha256(data).hexdigest()})
records = []
for path in sorted(destination.rglob('*')):
    if path.is_file():
        records.append({'path': path.relative_to(destination).as_posix(), 'bytes': path.stat().st_size, 'sha256': hashlib.sha256(path.read_bytes()).hexdigest()})
record = {'createdAt': datetime.now(timezone.utc).isoformat(), 'workspace': str(destination), 'sourceMetadata': source_metadata_path.relative_to(ROOT).as_posix(), 'sourceArchiveSha256': source_metadata['sourceArchiveSha256'], 'explicitTestUpdates': changes, 'files': records, 'note': 'Production source is the archived fixed round4 snapshot, not current work in progress. Explicit test updates listed above; no original workspace production files changed.'}
with metadata.open('x', encoding='utf-8') as stream:
    json.dump(record, stream, ensure_ascii=False, indent=2)
print(json.dumps({'workspace': str(destination), 'metadata': metadata.relative_to(ROOT).as_posix(), 'productionSource': source_metadata['sourceArchiveSha256'], 'explicitTestUpdates': changes, 'files': len(records)}, ensure_ascii=False, indent=2))
