"""Record one explicitly observed status transition without inventing verification."""
import argparse
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
path = ROOT / 'docs/validation-2026-12-07/matrix.json'
parser = argparse.ArgumentParser()
parser.add_argument('id')
parser.add_argument('status')
parser.add_argument('field', choices=['baselineReproduction', 'fix', 'regression'])
parser.add_argument('detail')
parser.add_argument('--device-evidence', action='append', default=[])
parser.add_argument('--automated-evidence', action='append', default=[])
args = parser.parse_args()
model = json.loads(path.read_text(encoding='utf-8'))
item = next(item for item in model['findings'] if item['id'] == args.id)
item['status'] = args.status
item[args.field] = args.detail
for field, values in [('deviceEvidence', args.device_evidence), ('automatedEvidence', args.automated_evidence)]:
    for value in values:
        if value not in item[field]:
            item[field].append(value)
path.write_text(json.dumps(model, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps(item, ensure_ascii=False, indent=2))
