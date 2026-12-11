"""Run exactly one Android instrumentation selection and preserve evidence."""
from __future__ import annotations
import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[3]
parser = argparse.ArgumentParser()
parser.add_argument('label')
parser.add_argument('selection')
parser.add_argument('--timeout', type=int, default=180)
parser.add_argument('--no-hidden-api-checks', action='store_true', help='Instrumentation-process flag only; does not change device-global policy.')
args = parser.parse_args()
if any(c not in 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_' for c in args.label):
    parser.error('use a simple evidence label')
base = ROOT / '.device-validation/review-fixes-20261207'
logs = base / 'logs'
logs.mkdir(parents=True, exist_ok=True)
log = logs / (args.label + '.txt')
metadata = logs / (args.label + '.json')
if log.exists() or metadata.exists():
    raise SystemExit('Evidence label already exists; refusing to overwrite.')
adb = Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk/platform-tools/adb.exe'
serial = '127.0.0.1:7555'
package = 'app.timbre.audiobook.validation'
command = [str(adb), '-s', serial, 'shell', 'am', 'instrument', '-w', '-r']
if args.no_hidden_api_checks:
    command.append('--no-hidden-api-checks')
command += ['-e', 'setRunLabel', args.label, '-e', 'bookshelfRunLabel', args.label, '-e', 'cloudRunLabel', args.label]
command += ['-e', 'class', args.selection, package + '.test/voice.app.VoiceJUnitRunner']
started = datetime.now(timezone.utc).isoformat()
installed = {}
for application_id in (package, package + '.test'):
    observation = {'package': application_id}
    try:
        located = subprocess.run([str(adb), '-s', serial, 'shell', 'pm', 'path', application_id], cwd=ROOT, capture_output=True, text=True, encoding='utf-8', timeout=10)
        paths = [line.removeprefix('package:').strip() for line in located.stdout.splitlines() if line.startswith('package:')]
        if len(paths) != 1 or not re.fullmatch(r'/data/app/[A-Za-z0-9_~=/+.-]+/base\.apk', paths[0]):
            raise ValueError('Expected one installed base APK: ' + repr(paths))
        hashed = subprocess.run([str(adb), '-s', serial, 'shell', 'sha256sum', paths[0]], cwd=ROOT, capture_output=True, text=True, encoding='utf-8', timeout=10)
        sha256 = hashed.stdout.split()[0].lower() if hashed.returncode == 0 else ''
        if not re.fullmatch(r'[0-9a-f]{64}', sha256):
            raise ValueError('Could not obtain installed APK SHA-256')
        observation.update({'path': paths[0], 'sha256': sha256, 'matchingArchivedApks': [candidate.relative_to(ROOT).as_posix() for candidate in base.glob('*.apk') if hashlib.sha256(candidate.read_bytes()).hexdigest() == sha256]})
    except (OSError, subprocess.SubprocessError, ValueError, IndexError) as failure:
        observation['metadataError'] = repr(failure)
    installed[application_id] = observation
timed_out = False
with log.open('w', encoding='utf-8') as output:
    try:
        result = subprocess.run(command, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT, timeout=args.timeout)
        exit_code = result.returncode
    except subprocess.TimeoutExpired:
        timed_out = True
        exit_code = None
        subprocess.run([str(adb), '-s', serial, 'shell', 'am', 'force-stop', package], cwd=ROOT, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
text = log.read_text(encoding='utf-8', errors='replace')
match = re.search(r'OK \((\d+) tests?\)', text)
passed = bool(match) and int(match[1]) > 0 and not timed_out and 'FAILURES!!!' not in text and 'INSTRUMENTATION_FAILED' not in text and 'shortMsg=Process crashed' not in text
record = {'command': command, 'startedAt': started, 'finishedAt': datetime.now(timezone.utc).isoformat(), 'installedApks': installed, 'noHiddenApiChecks': args.no_hidden_api_checks, 'adbExitCode': exit_code, 'timedOut': timed_out, 'passed': passed, 'testsPassed': int(match[1]) if passed else None, 'log': log.relative_to(ROOT).as_posix(), 'logSha256': hashlib.sha256(log.read_bytes()).hexdigest(), 'note': 'Checks runner test result rather than relying on adb process exit code; a failure is expected for baseline regression reproduction.'}
metadata.write_text(json.dumps(record, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps(record, ensure_ascii=False, indent=2))
raise SystemExit(0 if passed else 1)
