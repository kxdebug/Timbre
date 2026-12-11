"""Run a serialized Gradle verification and preserve its exact command and output."""
from __future__ import annotations
import argparse
from datetime import datetime, timezone
import json
import os
from pathlib import Path
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[3]
parser = argparse.ArgumentParser()
parser.add_argument('--workspace', default=str(ROOT), help='Explicit independent source workspace; logs remain in the primary evidence folder.')
parser.add_argument('label')
parser.add_argument('gradle_args', nargs=argparse.REMAINDER)
args = parser.parse_args()
if not args.gradle_args:
    parser.error('provide Gradle tasks and arguments')
if any(char not in 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_' for char in args.label):
    parser.error('label must be a simple artifact name')
output = ROOT / '.device-validation/review-fixes-20261207/logs'
output.mkdir(parents=True, exist_ok=True)
log = output / (args.label + '.log')
metadata = output / (args.label + '.json')
if log.exists() or metadata.exists():
    raise SystemExit('This evidence label already exists; choose a new label instead of replacing evidence.')
environment = os.environ.copy()
environment['ANDROID_HOME'] = str(Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk')
workspace = Path(args.workspace).resolve(strict=True)
if not (workspace / 'settings.gradle.kts').is_file() or not (workspace / 'gradlew.bat').is_file():
    raise SystemExit('Expected an existing Gradle source workspace')
command = [str(workspace / 'gradlew.bat'), *args.gradle_args]
started = datetime.now(timezone.utc).isoformat()
with log.open('w', encoding='utf-8') as stream:
    result = subprocess.run(command, cwd=workspace, env=environment, stdout=stream, stderr=subprocess.STDOUT)
record = {'command': command, 'cwd': str(workspace), 'ANDROID_HOME': environment['ANDROID_HOME'], 'startedAt': started, 'finishedAt': datetime.now(timezone.utc).isoformat(), 'exitCode': result.returncode, 'log': log.relative_to(ROOT).as_posix()}
metadata.write_text(json.dumps(record, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps(record, ensure_ascii=False, indent=2))
raise SystemExit(result.returncode)
