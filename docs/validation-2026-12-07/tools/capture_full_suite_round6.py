"""Archive full-suite XML with timestamps; never treat old XML as newly executed."""
import hashlib
import json
from pathlib import Path
import shutil
import xml.etree.ElementTree as ET
from datetime import datetime

import argparse

ROOT = Path(__file__).resolve().parents[3]
parser = argparse.ArgumentParser()
parser.add_argument('label', nargs='?', default='round6-voice-unit-full-28')
LABEL = parser.parse_args().label
if not LABEL or any(c not in 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_' for c in LABEL):
    parser.error('Expected a simple evidence label')
BASE = ROOT / '.device-validation/review-fixes-20261207'
run = json.loads((BASE / 'logs' / (LABEL + '.json')).read_text(encoding='utf-8'))
start = datetime.fromisoformat(run['startedAt'])
end = datetime.fromisoformat(run['finishedAt'])
output = BASE / 'logs' / (LABEL + '-junit')
output.mkdir(exist_ok=False)
records = []
for source in sorted(ROOT.glob('**/build/test-results/*/TEST-*.xml')):
    relative = source.relative_to(ROOT)
    if '.device-validation' in relative.parts:
        continue
    suite = ET.parse(source).getroot()
    timestamp = suite.get('timestamp', '')
    try:
        parsed = datetime.fromisoformat(timestamp.replace('Z', '+00:00'))
        fresh = start <= parsed <= end
    except (ValueError, TypeError):
        fresh = False
    target = output / relative
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copy2(source, target)
    records.append({'source': relative.as_posix(), 'xml': target.relative_to(ROOT).as_posix(), 'sha256': hashlib.sha256(target.read_bytes()).hexdigest(), 'timestamp': timestamp, 'executedWithinRunWindow': fresh, 'tests': int(suite.get('tests', 0)), 'failures': int(suite.get('failures', 0)), 'errors': int(suite.get('errors', 0)), 'skipped': int(suite.get('skipped', 0))})
fresh = [r for r in records if r['executedWithinRunWindow']]
summary = {'label': LABEL, 'run': run, 'note': 'Only timestamp-qualified suites count as executed in this invocation; old XML may be up-to-date outputs or tasks not reached, and is retained separately without assigning a new pass.', 'freshTotals': {key: sum(r[key] for r in fresh) for key in ('tests', 'failures', 'errors', 'skipped')}, 'freshSuites': len(fresh), 'otherSuites': len(records)-len(fresh), 'suites': records}
(output / 'summary.json').write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps({k: v for k, v in summary.items() if k not in ('suites', 'run')}, ensure_ascii=False))
