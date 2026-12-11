"""Freeze a successful isolated app/test build with package checks and source hashes."""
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
parser.add_argument('--build-label', required=True)
parser.add_argument('--aapt2', required=True)
parser.add_argument('--only-app', action='store_true', help='Archive only the app when replaying an already archived test APK.')
args = parser.parse_args()
for value in (args.label, args.build_label):
    if not re.fullmatch(r'[A-Za-z0-9_-]+', value):
        parser.error('use a simple unique label')
metadata_path = BASE / (args.label + '-artifacts.json')
source_archive = BASE / (args.label + '-source.zip')
if metadata_path.exists() or source_archive.exists():
    raise SystemExit('Artifact label already exists; refusing to overwrite')
build_metadata = BASE / 'logs' / (args.build_label + '.json')
build = json.loads(build_metadata.read_text(encoding='utf-8'))
required_tasks = {':app:assembleFreeDebug'}
if not args.only_app:
    required_tasks.add(':app:assembleFreeDebugAndroidTest')
if build['exitCode'] != 0 or '-Pvoice.applicationId=app.timbre.audiobook.validation' not in build['command'] or not required_tasks.issubset(build['command']):
    raise SystemExit('A successful explicitly isolated build of every requested artifact is required')
products = [
    ('app', ROOT / 'app/build/outputs/apk/free/debug/app-free-debug.apk', 'app.timbre.audiobook.validation'),
]
if not args.only_app:
    products.append(('androidTest', ROOT / 'app/build/outputs/apk/androidTest/free/debug/app-free-debug-androidTest.apk', 'app.timbre.audiobook.validation.test'))
checked = []
for kind, source, expected_package in products:
    destination = BASE / (args.label + '-' + kind + '.apk')
    if destination.exists():
        raise SystemExit('Archived APK already exists: ' + str(destination))
    result = subprocess.run([args.aapt2, 'dump', 'badging', str(source)], cwd=ROOT, capture_output=True, text=True, encoding='utf-8', errors='replace', check=True)
    match = re.search(r"^package: name='([^']+)'", result.stdout, re.MULTILINE)
    if not match or match[1] != expected_package:
        raise SystemExit('Unexpected APK application id; no APK was installed or archived')
    checked.append((kind, source, destination, expected_package, result.stdout))

listed = subprocess.run(['git', 'ls-files', '-co', '--exclude-standard', '-z'], cwd=ROOT, capture_output=True, check=True).stdout.decode('utf-8').split('\0')
prefixes = ('app/', 'core/', 'features/', 'navigation/', 'plugins/', 'scripts/', 'gradle/')
roots = {'AGENTS.md', 'settings.gradle.kts', 'build.gradle.kts', 'gradle.properties', 'compose_stability.conf', 'docs/architecture.md'}
paths = sorted({p for p in listed if p and (p.startswith(prefixes) or p in roots) and (ROOT / p).is_file() and '/build/' not in p and '/.gradle/' not in p and '/.kotlin/' not in p and 'google-services.json' not in p})
records = []
with zipfile.ZipFile(source_archive, 'x', compression=zipfile.ZIP_DEFLATED) as archive:
    for name in paths:
        data = (ROOT / name).read_bytes()
        records.append({'path': name, 'sha256': hashlib.sha256(data).hexdigest(), 'bytes': len(data)})
        archive.writestr(name, data)
artifacts = []
for kind, source, destination, package, badging in checked:
    with source.open('rb') as source_stream, destination.open('xb') as target_stream:
        shutil.copyfileobj(source_stream, target_stream)
    badging_path = BASE / (args.label + '-' + kind + '-badging.txt')
    with badging_path.open('x', encoding='utf-8') as stream:
        stream.write(badging)
    artifacts.append({'kind': kind, 'package': package, 'path': destination.relative_to(ROOT).as_posix(), 'bytes': destination.stat().st_size, 'sha256': hashlib.sha256(destination.read_bytes()).hexdigest(), 'badging': badging_path.relative_to(ROOT).as_posix()})
metadata = {'capturedAt': datetime.now(timezone.utc).isoformat(), 'buildMetadata': build_metadata.relative_to(ROOT).as_posix(), 'sourceArchive': source_archive.relative_to(ROOT).as_posix(), 'sourceArchiveSha256': hashlib.sha256(source_archive.read_bytes()).hexdigest(), 'files': records, 'artifacts': artifacts, 'note': 'Source owners kept build inputs frozen through archive capture. Only explicitly checked validation-package APKs; no installation in this command.'}
with metadata_path.open('x', encoding='utf-8') as stream:
    json.dump(metadata, stream, ensure_ascii=False, indent=2)
    stream.write('\n')
print(json.dumps({'metadata': metadata_path.relative_to(ROOT).as_posix(), 'sourceFiles': len(records), 'artifacts': artifacts}, ensure_ascii=False, indent=2))
