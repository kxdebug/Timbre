"""Freeze review-fix baseline and initialize one record per audited finding."""
from pathlib import Path
import csv
import hashlib
import json
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[3]
DOCS = ROOT / 'docs/validation-2026-12-07'
ARTIFACTS = ROOT / '.device-validation/review-fixes-20261207'
DOCS.mkdir(parents=True, exist_ok=True)
ARTIFACTS.mkdir(parents=True, exist_ok=True)
manifest = DOCS / 'baseline-source.json'
archive = ARTIFACTS / 'workspace-baseline.zip'
if manifest.exists() or archive.exists():
    raise SystemExit('Baseline already exists; refusing to replace it.')
listed = subprocess.run(['git', 'ls-files', '-co', '--exclude-standard', '-z'], cwd=ROOT, capture_output=True, check=True).stdout.decode('utf-8').split('\0')
prefixes = ('app/', 'core/', 'features/', 'navigation/', 'plugins/', 'scripts/', 'gradle/')
roots = {'AGENTS.md', 'settings.gradle.kts', 'build.gradle.kts', 'gradle.properties', 'compose_stability.conf', 'docs/architecture.md'}
paths = sorted({p for p in listed if p and (p.startswith(prefixes) or p in roots) and (ROOT / p).is_file() and '/build/' not in p and '/.gradle/' not in p and '/.kotlin/' not in p and 'google-services.json' not in p})
records = []
with zipfile.ZipFile(archive, 'x', compression=zipfile.ZIP_DEFLATED) as package:
    for name in paths:
        data = (ROOT / name).read_bytes()
        records.append({'path': name, 'sha256': hashlib.sha256(data).hexdigest(), 'bytes': len(data)})
        package.writestr(name, data)
manifest.write_text(json.dumps({'gitHead': subprocess.run(['git', 'rev-parse', 'HEAD'], cwd=ROOT, capture_output=True, text=True, check=True).stdout.strip(), 'files': records, 'archive': archive.relative_to(ROOT).as_posix(), 'note': 'Working-tree source snapshot, including existing user changes; archive is local and excludes signing and google services credentials.'}, ensure_ascii=False, indent=2), encoding='utf-8')
status = subprocess.run(['git', 'status', '--porcelain=v1', '-z', '--untracked-files=all'], cwd=ROOT, capture_output=True, check=True).stdout
(ARTIFACTS / 'git-status-before.bin').write_bytes(status)
issues = json.loads((ROOT / 'docs/code-review-2026-12-07/findings.json').read_text(encoding='utf-8'))['findings']
matrix = []
for issue in issues:
    matrix.append({**issue, 'status': 'pending', 'baselineReproduction': None, 'fix': None, 'regression': None, 'deviceEvidence': [], 'automatedEvidence': [], 'limits': []})
(DOCS / 'matrix.json').write_text(json.dumps({'device': {'serial': '127.0.0.1:7555', 'android': '12', 'validationApplicationId': 'app.timbre.audiobook.validation'}, 'findings': matrix}, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps({'snapshotFiles': len(records), 'snapshotBytes': archive.stat().st_size, 'findingsInitialized': len(matrix)}, ensure_ascii=False))
