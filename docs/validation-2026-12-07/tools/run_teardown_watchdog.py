"""Run the teardown regression with a bounded external watchdog, isolated package only."""
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tarfile

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207'
label = sys.argv[1]
if not re.fullmatch(r'[A-Za-z0-9_-]+', label):
    raise SystemExit('Expected a simple unique label')
folder = BASE / label
folder.mkdir(exist_ok=False)
adb = Path(os.environ['LOCALAPPDATA']) / 'Android/Sdk/platform-tools/adb.exe'
serial = '127.0.0.1:7555'
package = 'app.timbre.audiobook.validation'
base_command = [str(adb), '-s', serial]
selection = sys.argv[2] if len(sys.argv) > 2 else 'voice.app.PlaybackRegressionDeviceTest#pb01ServiceDestructionKeepsRealAndroidMainResponsive'
if not re.fullmatch(r'voice\.app\.[A-Za-z0-9_]+(?:#[A-Za-z0-9_]+)?', selection):
    raise SystemExit('Expected an explicit validation test selection')
command = base_command + ['shell', 'am', 'instrument', '-w', '-r', '-e', 'class', selection, package + '.test/voice.app.VoiceJUnitRunner']
started = datetime.now(timezone.utc).isoformat()
observations = []

def capture(name, arguments, timeout=20):
    with (folder / name).open('wb') as output:
        result = subprocess.run(base_command + arguments, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT, timeout=timeout)
    observations.append({'file': name, 'command': base_command + arguments, 'exitCode': result.returncode})
    return (folder / name).read_text(encoding='utf-8', errors='replace')

for app in (package, package + '.test'):
    suffix = 'app' if app == package else 'test'
    located = capture(suffix + '-package-path.txt', ['shell', 'pm', 'path', app])
    paths = [line.removeprefix('package:').strip() for line in located.splitlines() if line.startswith('package:')]
    assert len(paths) == 1 and re.fullmatch(r'/data/app/[A-Za-z0-9_~=/+.-]+/base\.apk', paths[0])
    capture(suffix + '-installed-sha256.txt', ['shell', 'sha256sum', paths[0]])

watchdog_seconds = int(sys.argv[3]) if len(sys.argv) > 3 else 12
if not 12 <= watchdog_seconds <= 60:
    raise SystemExit('Expected watchdog seconds from 12 through 60')
watchdog = False
with (folder / 'instrumentation.txt').open('wb') as output:
    instrument = subprocess.Popen(command, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT)
    try:
        instrument.wait(timeout=watchdog_seconds)
    except subprocess.TimeoutExpired:
        watchdog = True
        pids = capture('target-pid.txt', ['shell', 'pidof', package]).strip().split()
        for pid in pids:
            if re.fullmatch(r'\d+', pid):
                capture('sigquit-' + pid + '.txt', ['shell', 'run-as', package, 'kill', '-3', pid])
        capture('target-services.txt', ['shell', 'dumpsys', 'activity', 'services', package])
        capture('target-activities.txt', ['shell', 'dumpsys', 'activity', 'activities', package])
        for pid in pids:
            if re.fullmatch(r'\d+', pid):
                capture('logcat-' + pid + '.txt', ['logcat', '-d', '-v', 'threadtime', '--pid=' + pid, '-T', '10000'])
        # Capture the target package database files before any forced stop. This
        # is a diagnostic SQLite snapshot, never a write to the device database.
        with (folder / 'target-databases.tar').open('wb') as archive:
            result = subprocess.run(base_command + ['exec-out', 'run-as', package, 'tar', '-cf', '-', 'databases'], cwd=ROOT, stdout=archive, stderr=subprocess.DEVNULL, timeout=20)
        observations.append({'file': 'target-databases.tar', 'exitCode': result.returncode})
        try:
            instrument.wait(timeout=6)
        except subprocess.TimeoutExpired:
            capture('force-stop-target.txt', ['shell', 'am', 'force-stop', package])
            try:
                instrument.wait(timeout=10)
            except subprocess.TimeoutExpired:
                instrument.terminate()
                instrument.wait(timeout=5)
text = (folder / 'instrumentation.txt').read_text(encoding='utf-8', errors='replace')
pid_text = capture('final-target-pid.txt', ['shell', 'pidof', package])
for pid in pid_text.split():
    if re.fullmatch(r'\d+', pid):
        capture('final-logcat-' + pid + '.txt', ['logcat', '-d', '-v', 'threadtime', '--pid=' + pid, '-T', '10000'])
files = [{'path': path.name, 'bytes': path.stat().st_size, 'sha256': hashlib.sha256(path.read_bytes()).hexdigest()} for path in folder.iterdir() if path.is_file()]
record = {'command': command, 'startedAt': started, 'finishedAt': datetime.now(timezone.utc).isoformat(), 'watchdogTriggered': watchdog, 'instrumentExitCode': instrument.returncode, 'runnerReportedPass': bool(re.search(r'OK \(1 test\)', text)) and 'FAILURES!!!' not in text, 'observations': observations, 'files': files, 'limits': 'A timeout alone is not reproduction. Require actual Android Main PlaybackService/runBlocking stack; database completion and resume-dispatch evidence must be independently checked before claiming Room completion deadlock.'}
(folder / 'run.json').write_text(json.dumps(record, ensure_ascii=False, indent=2), encoding='utf-8')
print(json.dumps({'folder': folder.relative_to(ROOT).as_posix(), 'watchdogTriggered': watchdog, 'runnerReportedPass': record['runnerReportedPass'], 'files': len(files)}, ensure_ascii=False, indent=2))
raise SystemExit(0 if record['runnerReportedPass'] else 1)
