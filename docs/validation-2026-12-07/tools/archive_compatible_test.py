"""Archive a test APK built from an independently frozen compatibility workspace."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207'
parser = argparse.ArgumentParser()
parser.add_argument('label')
parser.add_argument('--workspace-label', required=True)
parser.add_argument('--build-label', required=True)
parser.add_argument('--overlay-label', required=True)
parser.add_argument('--aapt2', required=True)
parser.add_argument('--production-source-label', default='round4-complete')
args = parser.parse_args()
for value in (args.label, args.workspace_label, args.build_label, args.overlay_label, args.production_source_label):
    if not re.fullmatch(r'[A-Za-z0-9_-]+', value):
        parser.error('Expected simple labels')
workspace = BASE / (args.workspace_label + '-workspace')
build_path = BASE / 'logs' / (args.build_label + '.json')
build = json.loads(build_path.read_text(encoding='utf-8'))
assert build['exitCode'] == 0 and Path(build['cwd']).resolve() == workspace.resolve()
assert ':app:assembleFreeDebugAndroidTest' in build['command']
assert '-Pvoice.applicationId=app.timbre.audiobook.validation' in build['command']
overlay_path = BASE / (args.overlay_label + '-android-test-overlay.json')
overlay = json.loads(overlay_path.read_text(encoding='utf-8'))
assert Path(overlay['workspace']).resolve() == workspace.resolve()
base_metadata = json.loads((BASE / (args.production_source_label + '-artifacts.json')).read_text(encoding='utf-8'))
production_checked = []
for entry in base_metadata['files']:
    if '/src/androidTest/' in entry['path'] or '/src/test/' in entry['path']:
        continue
    path = workspace / entry['path']
    assert path.is_file() and hashlib.sha256(path.read_bytes()).hexdigest() == entry['sha256'], 'Frozen production input changed: ' + entry['path']
    production_checked.append(entry['path'])
for entry in overlay['changes']:
    assert hashlib.sha256((workspace / entry['path']).read_bytes()).hexdigest() == entry['afterSha256']
source = workspace / 'app/build/outputs/apk/androidTest/free/debug/app-free-debug-androidTest.apk'
test_sources = []
for candidate in sorted((workspace / 'app/src/androidTest').rglob('*')):
    if candidate.is_file():
        test_sources.append({'path': candidate.relative_to(workspace).as_posix(), 'bytes': candidate.stat().st_size, 'sha256': hashlib.sha256(candidate.read_bytes()).hexdigest()})
package = 'app.timbre.audiobook.validation.test'
result = subprocess.run([args.aapt2, 'dump', 'badging', str(source)], cwd=workspace, capture_output=True, text=True, encoding='utf-8', errors='replace', check=True)
assert re.search(r"^package: name='([^']+)'", result.stdout, re.MULTILINE)[1] == package
output = BASE / (args.label + '-androidTest.apk')
metadata = BASE / (args.label + '-artifacts.json')
test_archive = BASE / (args.label + '-androidTest-source.zip')
if output.exists() or metadata.exists() or test_archive.exists():
    raise SystemExit('Artifact label exists; refusing overwrite')
with source.open('rb') as source_stream, output.open('xb') as target:
    shutil.copyfileobj(source_stream, target)
with zipfile.ZipFile(test_archive, 'x', compression=zipfile.ZIP_DEFLATED) as archive:
    for entry in test_sources:
        path = workspace / entry['path']
        assert hashlib.sha256(path.read_bytes()).hexdigest() == entry['sha256'], 'Test input changed during archive: ' + entry['path']
        archive.write(path, entry['path'])
record = {'capturedAt': datetime.now(timezone.utc).isoformat(), 'buildMetadata': build_path.relative_to(ROOT).as_posix(), 'testOverlay': overlay_path.relative_to(ROOT).as_posix(), 'productionSourceArchive': base_metadata['sourceArchive'], 'productionSourceArchiveSha256': base_metadata['sourceArchiveSha256'], 'productionFilesCheckedUnchanged': len(production_checked), 'artifacts': [{'kind': 'androidTest', 'package': package, 'path': output.relative_to(ROOT).as_posix(), 'bytes': output.stat().st_size, 'sha256': hashlib.sha256(output.read_bytes()).hexdigest()}], 'note': 'A compatible test DI graph; no application APK installed or production source changed by this command. Baseline and fixed execution still record the actually installed target app hash.'}
record.update({'testSourceArchive': test_archive.relative_to(ROOT).as_posix(), 'testSourceArchiveSha256': hashlib.sha256(test_archive.read_bytes()).hexdigest(), 'testSources': test_sources})
with metadata.open('x', encoding='utf-8') as stream:
    json.dump(record, stream, ensure_ascii=False, indent=2)
print(json.dumps({key: value for key, value in record.items() if key != 'testSources'} | {'testSourceFiles': len(test_sources)}, ensure_ascii=False, indent=2))
