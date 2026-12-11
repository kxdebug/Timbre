"""Finalize a read-only audit: verify frozen inputs, schema, and current path delta."""
from collections import Counter
from datetime import datetime, timezone
import hashlib
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[3]
PARTS = ROOT / 'docs/validation-2026-12-07/parts'
label = sys.argv[1]
source = PARTS / (label + '.json')
output = PARTS / (label + '-final-verification.json')
if output.exists():
    raise SystemExit('New audit label required')
audit = json.loads(source.read_text(encoding='utf-8'))
manifest = json.loads((ROOT / audit['manifest']['path']).read_text(encoding='utf-8'))
entries = {item['path']: item for item in manifest['files']}
changes = {item['path']: item for item in audit['changes']}
current_at_capture = {name: value for name, value in entries.items() if name not in changes}
current_at_capture.update({name: item['current'] for name, item in changes.items() if item['current'] is not None})
sha = lambda value: hashlib.sha256(value).hexdigest()
spec = importlib.util.spec_from_file_location('baseline_audit', ROOT / 'docs/validation-2026-12-07/tools/baseline_diff_audit_round6.py')
helpers = importlib.util.module_from_spec(spec)
spec.loader.exec_module(helpers)
listed = subprocess.run(['git', 'ls-files', '-co', '--exclude-standard', '-z'], cwd=ROOT, stdout=subprocess.PIPE, check=True).stdout.decode().split('\0')
selected = {name for name in listed if name and helpers.selected(name) and (ROOT / name).is_file()}
selected.update(name for name in current_at_capture if (ROOT / name).is_file())
current = {name: {'sha256': sha((ROOT / name).read_bytes()), 'bytes': (ROOT / name).stat().st_size} for name in selected}
delta = []
for name in sorted(set(current_at_capture) | set(current)):
    expected, actual = current_at_capture.get(name), current.get(name)
    if (expected or {}).get('sha256') != (actual or {}).get('sha256'):
        delta.append({'path': name, 'category': helpers.category(name), 'captured': expected, 'now': actual})
non_test = [item for item in delta if item['category'] != 'test']
schema61 = 'core/data/impl/schemas/voice.core.data.repo.internals.AppDb/61.json'
schema62 = 'core/data/impl/schemas/voice.core.data.repo.internals.AppDb/62.json'
with zipfile.ZipFile(ROOT / manifest['archive']) as archive:
    before_schema = json.loads(archive.read(schema61))
after_schema = json.loads((ROOT / schema62).read_text(encoding='utf-8'))
assert sha((ROOT / schema62).read_bytes()) == current_at_capture[schema62]['sha256']
old_tables = {item['tableName']: item for item in before_schema['database']['entities']}
new_tables = {item['tableName']: item for item in after_schema['database']['entities']}
schema = {'baselineVersion': before_schema['database']['version'], 'currentVersion': after_schema['database']['version'], 'oldEntityObjectsByteIndependentEqual': {name: item == new_tables.get(name) for name, item in old_tables.items()}, 'addedTables': sorted(set(new_tables) - set(old_tables)), 'deletedTables': sorted(set(old_tables) - set(new_tables)), 'newEntity': new_tables['remote_url_migration_intents']}
index_path = PARTS / (label + '-hunk-index.json')
index = json.loads(index_path.read_text(encoding='utf-8'))
result = {'verifiedAt': datetime.now(timezone.utc).isoformat(), 'sourceAudit': source.relative_to(ROOT).as_posix(), 'sourceAuditSha256': sha(source.read_bytes()), 'productionDiff': audit['productionDiff'], 'productionDiffSha256': sha((ROOT / audit['productionDiff']).read_bytes()), 'hunkIndex': index_path.relative_to(ROOT).as_posix(), 'hunkIndexSha256': sha(index_path.read_bytes()), 'captureFileCount': len(current_at_capture), 'currentSelectedFileCount': len(current), 'checkedCapturedNonTestFiles': sum(helpers.category(name) != 'test' for name in current_at_capture), 'changesSinceCapture': delta, 'nonTestChangesSinceCapture': non_test, 'currentDeltaCategories': dict(Counter(item['category'] for item in delta)), 'schemaComparison': schema, 'limits': ['Only source inventory and file bytes are compared; no build, Gradle dependency evaluation or ADB.', 'Test deltas after capture are preserved separately; they do not change the fixed hunk audit.', 'This verification is not a statement that the whole application is free of introduced bugs.']}
with output.open('x', encoding='utf-8') as stream:
    json.dump(result, stream, ensure_ascii=False, indent=2)
print(json.dumps({'verification': output.relative_to(ROOT).as_posix(), **{key: value for key, value in result.items() if key in ['verifiedAt','sourceAuditSha256','productionDiffSha256','captureFileCount','currentSelectedFileCount','checkedCapturedNonTestFiles','changesSinceCapture','nonTestChangesSinceCapture','schemaComparison']}}, ensure_ascii=False, indent=2))
