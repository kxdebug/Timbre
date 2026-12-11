"""Copy and summarize executed regression JUnit XML before another run replaces it."""
import argparse
import json
from pathlib import Path
import shutil
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[3]
parser = argparse.ArgumentParser()
parser.add_argument('--workspace', default=str(ROOT))
parser.add_argument('label')
parser.add_argument('modules', nargs='+')
args = parser.parse_args()
output = ROOT / '.device-validation/review-fixes-20261207/logs' / (args.label + '-junit')
if output.exists():
    raise SystemExit('Evidence snapshot already exists; choose another label.')
output.mkdir(parents=True)
suites = []
workspace = Path(args.workspace).resolve(strict=True)
for module in args.modules:
    base = workspace / module / 'build/test-results'
    for source in base.glob('*/TEST-*.xml'):
        tree = ET.parse(source).getroot()
        target = output / module / source.relative_to(base)
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, target)
        cases = []
        for case in tree.findall('testcase'):
            failure = case.find('failure')
            cases.append({'name': case.attrib['name'], 'failed': failure is not None, 'failure': failure.attrib.get('message') if failure is not None else None})
        suites.append({'module': module, 'suite': tree.attrib.get('name'), 'tests': int(tree.attrib.get('tests', 0)), 'failures': int(tree.attrib.get('failures', 0)), 'errors': int(tree.attrib.get('errors', 0)), 'timestamp': tree.attrib.get('timestamp'), 'xml': target.relative_to(ROOT).as_posix(), 'cases': cases})
result = {'label': args.label, 'sourceWorkspace': str(workspace), 'tests': sum(item['tests'] for item in suites), 'failures': sum(item['failures'] for item in suites), 'errors': sum(item['errors'] for item in suites), 'suites': suites}
(output / 'summary.json').write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps({**{key: value for key, value in result.items() if key != 'suites'}, 'summary': (output / 'summary.json').relative_to(ROOT).as_posix(), 'suites': [{key: value for key, value in item.items() if key != 'cases'} for item in suites]}, ensure_ascii=False, indent=2))
