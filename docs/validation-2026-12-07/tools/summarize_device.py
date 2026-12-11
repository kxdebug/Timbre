"""Summarize instrumentation result bundles without relying on adb exit status."""
import argparse
from collections import Counter, defaultdict
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[3]
parser = argparse.ArgumentParser()
parser.add_argument('log')
args = parser.parse_args()
path = ROOT / args.log
text = path.read_text(encoding='utf-8', errors='replace')
bundle = {}
active = None
cases = []
for line in text.splitlines():
    match = re.match(r'INSTRUMENTATION_STATUS: ([^=]+)=(.*)', line)
    if match:
        active = match[1]
        bundle[active] = match[2]
        continue
    code = re.match(r'INSTRUMENTATION_STATUS_CODE: (-?\d+)', line)
    if code:
        value = int(code[1])
        if value != 1 and bundle.get('class') and bundle.get('test'):
            cases.append({'class': bundle['class'], 'test': bundle['test'], 'code': value, 'passed': value == 0, 'failure': bundle.get('stack', '').strip() or None})
        bundle = {}
        active = None
    elif active:
        bundle[active] += '\n' + line
counts = defaultdict(Counter)
for case in cases:
    counts[case['class']]['tests'] += 1
    counts[case['class']]['passed' if case['passed'] else 'failed'] += 1
expected_counts = {int(value) for value in re.findall(r'^INSTRUMENTATION_STATUS: numtests=(\d+)$', text, re.MULTILINE)}
expected = next(iter(expected_counts)) if len(expected_counts) == 1 else None
crashed = 'shortMsg=Process crashed' in text or 'Process crashed while executing' in text or 'Process crashed before executing' in text
complete = 'INSTRUMENTATION_CODE:' in text and not crashed and expected is not None and expected == len(cases)
result = {'log': args.log, 'completeRunnerResult': complete, 'expectedCases': expected, 'processCrashed': crashed, 'reportedCases': len(cases), 'byClass': {key: dict(value) for key, value in counts.items()}, 'cases': cases}
output = path.with_suffix('.summary.json')
if output.exists():
    raise SystemExit('Summary already exists; do not replace saved evidence.')
output.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps({'reportedCases': len(cases), 'byClass': result['byClass'], 'failures': [{'class':case['class'], 'test':case['test'], 'failure':(case['failure'] or '').splitlines()[0] if case['failure'] else None} for case in cases if not case['passed']], 'output': output.relative_to(ROOT).as_posix()}, ensure_ascii=False, indent=2))
