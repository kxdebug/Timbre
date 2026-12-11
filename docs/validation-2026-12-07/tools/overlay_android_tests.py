"""Overlay archived compatible instrumentation onto an independently frozen production tree."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import zipfile

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207'
parser = argparse.ArgumentParser()
parser.add_argument('label')
parser.add_argument('--workspace-label', required=True)
parser.add_argument('--source-label', required=True)
args = parser.parse_args()
for value in (args.label, args.workspace_label, args.source_label):
    if not re.fullmatch(r'[A-Za-z0-9_-]+', value):
        parser.error('Expected simple labels')
workspace = BASE / (args.workspace_label + '-workspace')
metadata = BASE / (args.label + '-android-test-overlay.json')
if not workspace.is_dir() or metadata.exists():
    raise SystemExit('Expected prepared workspace and a fresh evidence label')
source = json.loads((BASE / (args.source_label + '-artifacts.json')).read_text(encoding='utf-8'))
archive_path = ROOT / source['sourceArchive']
assert hashlib.sha256(archive_path.read_bytes()).hexdigest() == source['sourceArchiveSha256']
excluded = {'DataLegacyStateRegressionDeviceTest.kt', 'OnlineHlsContextRegressionDeviceTest.kt', 'BookshelfSearchRemovalRegressionDeviceTest.kt', 'PrefetchDavCancellationDeviceTest.kt', 'PrefetchDavCancellationFixtures.kt'}
changes = []
with zipfile.ZipFile(archive_path) as archive:
    for entry in archive.infolist():
        if entry.is_dir() or not entry.filename.startswith('app/src/androidTest/'):
            continue
        if Path(entry.filename).name in excluded:
            assert not (workspace / entry.filename).exists(), 'Excluded class unexpectedly already in old source'
            continue
        target = workspace / entry.filename
        assert target.resolve().is_relative_to(workspace.resolve())
        previous = target.read_bytes() if target.is_file() else None
        current = archive.read(entry)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(current)
        changes.append({'path': entry.filename, 'beforeSha256': hashlib.sha256(previous).hexdigest() if previous is not None else None, 'afterSha256': hashlib.sha256(current).hexdigest()})
record = {'capturedAt': datetime.now(timezone.utc).isoformat(), 'workspace': str(workspace), 'sourceArchive': source['sourceArchive'], 'sourceArchiveSha256': source['sourceArchiveSha256'], 'changes': changes, 'excludedNewApiTests': sorted(excluded), 'limits': 'Production and DI interfaces remain those of the round4-complete snapshot. New instrumentation is rebuilt against that graph. No old application classes or API implementations are replaced to make a baseline pass.'}
with metadata.open('x', encoding='utf-8') as stream:
    json.dump(record, stream, ensure_ascii=False, indent=2)
print(json.dumps({key: value for key, value in record.items() if key != 'changes'} | {'files': len(changes)}, ensure_ascii=False, indent=2))
