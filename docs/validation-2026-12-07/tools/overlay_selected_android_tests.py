"""Copy explicit reviewed Android test inputs into a frozen production workspace."""
import argparse
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207'
parser = argparse.ArgumentParser()
parser.add_argument('label')
parser.add_argument('--workspace-label', required=True)
parser.add_argument('--inject-class', action='append', default=[])
parser.add_argument('tests', nargs='+')
args = parser.parse_args()
for value in (args.label, args.workspace_label):
    if not re.fullmatch(r'[A-Za-z0-9_-]+', value):
        parser.error('Expected simple unique labels')
workspace = BASE / (args.workspace_label + '-workspace')
metadata = BASE / (args.label + '-android-test-overlay.json')
if not workspace.is_dir() or metadata.exists():
    raise SystemExit('Expected prepared workspace and fresh evidence label')
changes = []
for name in args.tests:
    source = ROOT / name
    target = workspace / name
    if not name.startswith('app/src/androidTest/') or source.suffix not in {'.kt', '.java', '.xml'}:
        raise ValueError('Only explicit instrumentation inputs may be copied: ' + name)
    if not source.resolve().is_relative_to(ROOT.resolve()) or not target.resolve().is_relative_to(workspace.resolve()):
        raise ValueError('Path escapes verification workspace')
    previous = target.read_bytes() if target.is_file() else None
    current = source.read_bytes()
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(current)
    changes.append({'path': name, 'beforeSha256': hashlib.sha256(previous).hexdigest() if previous is not None else None, 'afterSha256': hashlib.sha256(current).hexdigest()})
if args.inject_class:
    name = 'app/src/androidTest/kotlin/voice/app/TestGraph.kt'
    target = workspace / name
    previous = target.read_bytes()
    text = previous.decode('utf-8')
    for class_name in args.inject_class:
        if not re.fullmatch(r'[A-Za-z][A-Za-z0-9]+', class_name):
            raise ValueError('Invalid injection class')
        method = '  fun inject(target: ' + class_name + ')'
        if method not in text:
            assert text.count('  @DependencyGraph.Factory') == 1
            text = text.replace('  @DependencyGraph.Factory', method + '\n\n  @DependencyGraph.Factory')
    current = text.encode('utf-8')
    target.write_bytes(current)
    changes.append({'path': name, 'beforeSha256': hashlib.sha256(previous).hexdigest(), 'afterSha256': hashlib.sha256(current).hexdigest(), 'injectedTestClasses': args.inject_class})
record = {'capturedAt': datetime.now(timezone.utc).isoformat(), 'workspace': str(workspace), 'sourceWorkspace': str(ROOT), 'changes': changes, 'limits': 'Explicit reviewed test-only inputs from the main workspace. Existing archived test overlays remain in place. Production source, application resources, and production DI interfaces are unchanged.'}
with metadata.open('x', encoding='utf-8') as output:
    json.dump(record, output, ensure_ascii=False, indent=2)
print(json.dumps(record, ensure_ascii=False, indent=2))
