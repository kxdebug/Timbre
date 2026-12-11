"""Run EXT-02 healthy/fresh-process and interrupted/fresh-process pairs.

Only lead should execute this after freezing/building/archiving both APKs. This
controller never installs, uninstalls, clears data, or targets another package.
The interrupted mode requires a completed healthy controller from the same
implementation and APK hashes. The deliberately killed waiting method is never
a PASS. See --help for arguments; syntax/helper checks do not exercise Android.
"""
from __future__ import annotations

import argparse
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import subprocess
import sys
import tarfile
import time
import traceback
import uuid

ROOT = Path(__file__).resolve().parents[3]
LOGS = ROOT / '.device-validation/review-fixes-20261207/logs'
PACKAGE = 'app.timbre.audiobook.validation'
TEST_PACKAGE = PACKAGE + '.test'
SERIAL = '127.0.0.1:7555'
RUNNER = TEST_PACKAGE + '/voice.app.VoiceJUnitRunner'
TEST_CLASS = 'voice.app.ExtensionCrashRecoveryDeviceTest'
LABEL = re.compile(r'[A-Za-z0-9][A-Za-z0-9_.-]{0,95}')
SHA256 = re.compile(r'[0-9a-f]{64}')
METHODS = {
    'healthy': ('EXT02_commitHealthyV1ToV2ForFreshProcessControl',
                'EXT02_reopenHealthyV2InANewInstrumentationProcess'),
    'interrupted': ('EXT02_waitBeforeV2RegistryCommitForExternalForceStop',
                    'EXT02_reopenInterruptedUpdateInANewInstrumentationProcess'),
}
MAX_JSON = 128 * 1024


def now():
    return datetime.now(timezone.utc).isoformat()


def digest(data):
    return hashlib.sha256(data).hexdigest()


def file_digest(path):
    result = hashlib.sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(64 * 1024), b''):
            result.update(block)
    return result.hexdigest()


class ControllerFailure(Exception):
    def __init__(self, category, message):
        super().__init__(message)
        self.category = category


def require(condition, category, message):
    if not condition:
        raise ControllerFailure(category, message)


def json_bytes(raw, name, limit=MAX_JSON):
    def unique_pairs(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                raise ValueError('duplicate key: ' + key)
            result[key] = value
        return result

    def reject_constant(value):
        raise ValueError('non-JSON numeric constant: ' + value)

    require(isinstance(raw, bytes) and 0 < len(raw) <= limit,
            'invalid_json_evidence', name + ': empty/oversized JSON')
    try:
        return json.loads(raw.decode('utf-8'), object_pairs_hook=unique_pairs,
                          parse_constant=reject_constant)
    except (UnicodeError, ValueError, RecursionError) as error:
        raise ControllerFailure('invalid_json_evidence', name + ': ' + str(error)) from error


def object_value(value, name):
    require(type(value) is dict, 'invalid_json_evidence', name + ' must be an object')
    return value


def field(value, key, kind):
    require(type(value) is dict and key in value and type(value[key]) is kind,
            'invalid_json_evidence', 'Missing/wrong-type field: ' + key)
    return value[key]


def hash_field(value, key):
    result = field(value, key, str)
    require(SHA256.fullmatch(result) is not None, 'invalid_json_evidence', 'Invalid SHA-256: ' + key)
    return result


def start_ticks(raw, pid):
    try:
        text = raw.decode('utf-8').strip()
        require(text.split(' ', 1)[0] == str(pid), 'process_identity_mismatch', '/proc stat PID differs')
        ticks = text.rsplit(') ', 1)[1].split()[19]
        require(re.fullmatch(r'[0-9]+', ticks) is not None,
                'process_identity_mismatch', 'Invalid /proc startTicks')
        return ticks
    except (UnicodeError, IndexError) as error:
        raise ControllerFailure('process_identity_mismatch', 'Malformed /proc stat') from error


def runner_result(raw, method):
    """Require one matching terminal bundle, not just an OK substring/adb exit."""
    text = raw.decode('utf-8', 'replace')
    bundle = {}
    active = None
    terminal = []
    expected = set()
    for line in text.splitlines():
        status = re.fullmatch(r'INSTRUMENTATION_STATUS: ([^=]+)=(.*)', line)
        if status:
            active = status[1]
            bundle[active] = status[2]
            if active == 'numtests':
                expected.add(status[2])
            continue
        code = re.fullmatch(r'INSTRUMENTATION_STATUS_CODE: (-?\d+)', line)
        if code:
            if code[1] != '1' and bundle.get('class') and bundle.get('test'):
                terminal.append({'class': bundle['class'], 'test': bundle['test'],
                                 'code': int(code[1]), 'stack': bundle.get('stack', '')})
            bundle = {}
            active = None
        elif active:
            bundle[active] += '\n' + line
    matching = (len(terminal) == 1 and terminal[0]['class'] == TEST_CLASS
                and terminal[0]['test'] == method and expected == {'1'})
    failed_runner = any(value in text for value in (
        'FAILURES!!!', 'INSTRUMENTATION_FAILED', 'shortMsg=Process crashed',
        'Process crashed while executing', 'Process crashed before executing'))
    complete = (matching and re.search(r'^INSTRUMENTATION_CODE: -?\d+\s*$', text, re.MULTILINE) is not None
                and not any(value in text for value in ('INSTRUMENTATION_FAILED', 'shortMsg=Process crashed')))
    passed = (complete and terminal[0]['code'] == 0 and not failed_runner
              and len(re.findall(r'OK \(1 tests?\)', text)) == 1)
    return {'passed': bool(passed), 'complete': bool(complete), 'terminal': terminal,
            'expectedCases': sorted(expected)}


class Parser(argparse.ArgumentParser):
    def error(self, message):
        raise ControllerFailure('invalid_arguments', message)


class Controller:
    def __init__(self):
        self.case = str(uuid.uuid4())
        self.out = LOGS / ('EXT02-crash-' + self.case)
        self.out.mkdir(parents=True, exist_ok=False)
        (self.out / 'operations').mkdir()
        self.relative = 'files/audit-evidence/extension-crash/' + self.case
        self.processes = []
        self.android_started = False
        self.adb = None
        self.args = None
        self.counter = 0
        self.origin = None
        self.marker = None
        self.state = {'schema': 1, 'tool': Path(__file__).name,
                      'toolSha256': file_digest(Path(__file__)), 'caseId': self.case,
                      'serial': SERIAL, 'applicationId': PACKAGE, 'testApplicationId': TEST_PACKAGE,
                      'startedAt': now(), 'passed': False, 'completed': False,
                      'classification': 'initializing', 'businessReproduced': False,
                      'waitingMethodCountsAsPass': False, 'operations': [], 'artifacts': {},
                      'cleanupErrors': [], 'argv': sys.argv[1:]}
        self.save_json('controller-start.json', {key: value for key, value in self.state.items()
                                               if key not in ('operations', 'artifacts')})

    def save(self, name, raw):
        path = self.out / name
        require(path.parent == self.out or path.parent == self.out / 'operations',
                'controller_path_error', 'Artifact must be an immediate evidence child')
        with path.open('xb') as stream:
            stream.write(raw)
            stream.flush()
            os.fsync(stream.fileno())
        item = {'path': name, 'bytes': len(raw), 'sha256': digest(raw)}
        self.state['artifacts'][name] = item
        return path

    def save_json(self, name, value):
        return self.save(name, json.dumps(value, ensure_ascii=False, indent=2).encode('utf-8'))

    def record(self, operation):
        self.state['operations'].append(operation)
        with (self.out / 'operations.jsonl').open('ab') as stream:
            stream.write((json.dumps(operation, ensure_ascii=False) + '\n').encode('utf-8'))
            stream.flush()
            os.fsync(stream.fileno())

    def capture(self, *arguments, timeout=10):
        command = [self.adb, '-s', SERIAL, *arguments]
        self.counter += 1
        stem = 'operations/' + format(self.counter, '04d')
        operation = {'kind': 'command', 'startedAt': now(), 'command': command, 'timeoutSeconds': timeout}
        raw_out = raw_err = b''
        try:
            result = subprocess.run(command, cwd=ROOT, stdin=subprocess.DEVNULL,
                                    stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=timeout)
            raw_out, raw_err = result.stdout, result.stderr
            operation['exitCode'] = result.returncode
            return result
        except subprocess.TimeoutExpired as error:
            raw_out, raw_err = error.stdout or b'', error.stderr or b''
            operation['timedOut'] = True
            raise ControllerFailure('adb_command_timeout', 'Timed out: ' + ' '.join(arguments)) from error
        except OSError as error:
            operation['hostError'] = repr(error)
            raise ControllerFailure('adb_host_failure', str(error)) from error
        finally:
            operation['finishedAt'] = now()
            for suffix, raw in (('stdout', raw_out), ('stderr', raw_err)):
                name = stem + '.' + suffix
                self.save(name, raw)
                operation[suffix] = self.state['artifacts'][name]
            self.record(operation)

    def checked(self, *arguments, timeout=10):
        result = self.capture(*arguments, timeout=timeout)
        require(result.returncode == 0, 'adb_command_failed', 'Nonzero adb result: ' + ' '.join(arguments))
        return result.stdout

    def read_remote(self, path, *, timeout=10):
        require(re.fullmatch(r'[A-Za-z0-9_./+~-]+', path) is not None and '..' not in path.split('/'),
                'controller_path_error', 'Unsafe device evidence path')
        return self.checked('exec-out', 'run-as', PACKAGE, 'cat', path, timeout=timeout)

    def installed_apks(self, label):
        installed = {}
        for package, expected in ((PACKAGE, self.args.app_sha256), (TEST_PACKAGE, self.args.test_sha256)):
            raw = self.checked('shell', 'pm', 'path', package).decode('utf-8', 'strict')
            paths = [line.removeprefix('package:').strip() for line in raw.splitlines() if line.strip()]
            require(len(paths) == 1 and re.fullmatch(r'/data/app/[A-Za-z0-9_~=/+.-]+/base\.apk', paths[0]) is not None,
                    'installed_apk_identity_failure', 'Expected one frozen base APK for ' + package)
            hashed = self.checked('shell', 'sha256sum', paths[0]).decode('utf-8', 'strict').strip().split()
            require(len(hashed) == 2 and SHA256.fullmatch(hashed[0]) is not None and hashed[1] == paths[0],
                    'installed_apk_identity_failure', 'Invalid installed APK hash response')
            require(hashed[0] == expected, 'installed_apk_identity_failure', 'Frozen APK hash differs: ' + package)
            installed[package] = {'path': paths[0], 'sha256': hashed[0]}
        self.state.setdefault('installedApks', {})[label] = installed

    def observation(self, value, *, run_label, fresh=False):
        observation = object_value(value, 'observation')
        suffix = self.case.replace('-', '')
        expected = {'caseId': self.case, 'mode': self.args.mode, 'runLabel': run_label,
                    'implementation': self.args.implementation, 'applicationId': PACKAGE,
                    'packageId': 'validation.ext02crash.p' + suffix, 'sourceId': 'ext02crash_' + suffix,
                    'caseDirectory': self.device_data + '/' + self.relative,
                    'applicationFiles': self.device_data + '/' + self.relative + '/application-files',
                    'appApkSha256': self.args.app_sha256, 'testApkSha256': self.args.test_sha256,
                    'uid': self.uid}
        for key, expected_value in expected.items():
            actual = field(observation, key, type(expected_value))
            require(actual == expected_value, 'case_identity_mismatch', 'Observation differs: ' + key)
        pid = field(observation, 'pid', int)
        ticks = field(observation, 'processStartTicks', str)
        require(0 < pid < 1_000_000_000 and re.fullmatch(r'[0-9]+', ticks) is not None,
                'process_identity_mismatch', 'Invalid observation PID/startTicks')
        if fresh:
            require(pid != self.origin['pid'] and ticks != self.origin['processStartTicks'],
                    'process_identity_mismatch', 'Reopen must have a new PID and startTicks')
        return observation

    def check_process(self, observation):
        result = self.capture('shell', 'pidof', PACKAGE)
        require(result.returncode == 0, 'process_identity_mismatch', 'Gate process is absent')
        try:
            pids = result.stdout.decode('ascii').split()
        except UnicodeError as error:
            raise ControllerFailure('process_identity_mismatch', 'Malformed pidof output') from error
        require(str(observation['pid']) in pids and all(re.fullmatch(r'[1-9][0-9]*', pid) for pid in pids),
                'process_identity_mismatch', 'Gate PID is not the validation process')
        stat = self.read_remote('/proc/' + str(observation['pid']) + '/stat')
        require(start_ticks(stat, observation['pid']) == observation['processStartTicks'],
                'process_identity_mismatch', 'Gate PID was reused')
        command_line = self.read_remote('/proc/' + str(observation['pid']) + '/cmdline')
        require(command_line.rstrip(b'\0') == PACKAGE.encode('ascii'),
                'process_identity_mismatch', 'Gate PID cmdline is not the exact validation package')

    def start_instrument(self, method, run_label, *, reopen=False):
        command = [self.adb, '-s', SERIAL, 'shell', 'am', 'instrument', '-w', '-r',
                   '-e', 'class', TEST_CLASS + '#' + method,
                   '-e', 'extCrashCaseId', self.case, '-e', 'extCrashRunLabel', run_label,
                   '-e', 'extCrashImplementation', self.args.implementation]
        if reopen:
            command += ['-e', 'extCrashExpectedOriginPid', str(self.origin['pid']),
                        '-e', 'extCrashExpectedCheckpointSha256', self.state['markerSha256']]
        command.append(RUNNER)
        name = 'reopen.txt' if reopen else 'prepare.txt'
        operation = {'kind': 'instrument', 'phase': 'reopen' if reopen else 'prepare',
                     'method': method, 'command': command, 'startedAt': now(), 'log': name,
                     'countsAsPass': False}
        try:
            with (self.out / name).open('xb') as stream:
                process = subprocess.Popen(command, cwd=ROOT, stdin=subprocess.DEVNULL,
                                           stdout=stream, stderr=subprocess.STDOUT)
        except OSError as error:
            operation['hostError'] = repr(error)
            self.record(operation)
            raise ControllerFailure('instrument_host_failure', str(error)) from error
        self.android_started = True
        child = {'process': process, 'operation': operation, 'method': method, 'name': name}
        self.processes.append(child)
        self.record({**operation, 'event': 'started', 'hostAdbPid': process.pid})
        return child

    def wait_instrument(self, child, timeout, category):
        try:
            code = child['process'].wait(timeout=timeout)
        except subprocess.TimeoutExpired as error:
            raise ControllerFailure(category, 'Instrument exceeded ' + str(timeout) + ' seconds') from error
        child['operation'].update({'finishedAt': now(), 'adbExitCode': code})
        raw = (self.out / child['name']).read_bytes()
        result = runner_result(raw, child['method'])
        self.state['artifacts'][child['name']] = {'path': child['name'], 'bytes': len(raw), 'sha256': digest(raw)}
        self.record({**child['operation'], 'event': 'finished', 'runner': result})
        return result

    def wait_marker(self, child):
        marker_name = 'healthy-committed.json' if self.args.mode == 'healthy' else 'commit-checkpoint.json'
        deadline = time.monotonic() + 45
        while time.monotonic() < deadline:
            remaining = deadline - time.monotonic()
            result = self.capture('exec-out', 'run-as', PACKAGE, 'cat', self.relative + '/' + marker_name,
                                  timeout=max(0.1, min(10, remaining)))
            message = (result.stdout + result.stderr).decode('utf-8', 'replace')
            missing = re.fullmatch(r'cat: ' + re.escape(self.relative + '/' + marker_name) + r': No such file or directory\s*', message) is not None
            if result.returncode == 0 and not missing:
                marker = object_value(json_bytes(result.stdout, marker_name), 'marker')
                self.save(marker_name, result.stdout)
                self.state['markerSha256'] = digest(result.stdout)
                self.state['markerArtifact'] = marker_name
                return marker
            require(missing, 'checkpoint_read_failed', 'Checkpoint read failed for a reason other than missing file')
            if self.args.mode == 'interrupted':
                require(child['process'].poll() is None, 'prepare_ended_before_checkpoint',
                        'Waiting instrument ended before a valid durable checkpoint')
            time.sleep(min(0.2, max(0, deadline - time.monotonic())))
        raise ControllerFailure('checkpoint_timeout_no_marker', 'No durable checkpoint in 45 seconds; no business reproduction')

    def validate_marker(self, marker):
        require(field(marker, 'schema', int) == 1, 'invalid_json_evidence', 'Unknown marker schema')
        observed_path = field(field(marker, 'observation', dict), 'caseDirectory', str)
        if observed_path != self.device_data + '/' + self.relative:
            aliases = ('/data/data/' + PACKAGE, '/data/user/0/' + PACKAGE)
            candidate = next((root for root in aliases if observed_path == root + '/' + self.relative), None)
            require(candidate is not None, 'case_identity_mismatch', 'Unexpected case directory alias')
            identities = self.checked('exec-out', 'run-as', PACKAGE, 'stat', '-c', '%d:%i', self.device_data, candidate).decode('ascii', 'strict').splitlines()
            require(len(identities) == 2 and re.fullmatch(r'[0-9]+:[0-9]+', identities[0]) is not None and identities[0] == identities[1],
                    'case_identity_mismatch', 'Android directory aliases do not identify the same inode')
            self.state['verifiedDataDirectoryAlias'] = {'runAsPath': self.device_data, 'fixturePath': candidate, 'deviceAndInode': identities[0]}
            self.device_data = candidate
        self.origin = self.observation(field(marker, 'observation', dict), run_label=self.prepare_label)
        case_raw = self.read_remote(self.relative + '/case.json')
        self.save('case.json', case_raw)
        case = object_value(json_bytes(case_raw, 'case.json'), 'case')
        require(field(case, 'schema', int) == 1 and field(case, 'observation', dict) == self.origin,
                'case_identity_mismatch', 'Marker does not match original case.json')
        for version in ('v1', 'v2'):
            expected = hash_field(case, version + 'JdrSha256')
            require(hash_field(marker, version + 'JdrSha256') == expected,
                    'case_identity_mismatch', 'Marker JDR hash differs from case')
            raw = self.read_remote(self.relative + '/inputs/' + version + '.jdr')
            self.save(version + '.jdr', raw)
            require(digest(raw) == expected, 'case_identity_mismatch', 'Saved JDR bytes differ')
        kind = 'healthy-v2-committed' if self.args.mode == 'healthy' else 'before-real-v2-registry-commit'
        require(field(marker, 'kind', str) == kind, 'checkpoint_contract_failure', 'Wrong checkpoint kind')
        snapshot = self.origin['caseDirectory'] + '/runs/' + self.prepare_label + '/' + kind + '/snapshot.json'
        require(field(marker, 'snapshot', str) == snapshot, 'checkpoint_contract_failure', 'Wrong checkpoint snapshot path')
        raw = self.read_remote(snapshot)
        self.save('checkpoint-snapshot.json', raw)
        require(digest(raw) == hash_field(marker, 'snapshotSha256'),
                'checkpoint_contract_failure', 'Checkpoint snapshot hash differs')
        snapshot_value = object_value(json_bytes(raw, 'checkpoint snapshot'), 'snapshot')
        require(field(snapshot_value, 'observation', dict) == self.origin,
                'case_identity_mismatch', 'Snapshot observation differs')
        files = field(snapshot_value, 'files', list)
        by_label = {}
        for item in files:
            label = field(item, 'label', str)
            require(label not in by_label, 'checkpoint_contract_failure', 'Duplicate snapshot file label')
            by_label[label] = item
        required_labels = {'registry'} | {prefix + '-' + name for prefix in ('live', 'backup', 'staging')
                                           for name in ('manifest.json', 'old.js', 'new.js')}
        require(set(by_label) == required_labels, 'checkpoint_contract_failure', 'Incomplete snapshot file set')
        registry = self.snapshot_bytes(by_label['registry'], snapshot, 'registry')
        require(digest(registry) == hash_field(marker, 'registrySha256'),
                'checkpoint_contract_failure', 'Registry bytes do not match checkpoint')
        records = json_bytes(registry, 'registry')
        require(type(records) is list and len(records) == 1, 'checkpoint_contract_failure', 'Expected one registry package')
        registered = field(records[0], 'manifest', dict)
        live_raw = self.snapshot_bytes(by_label['live-manifest.json'], snapshot, 'live-manifest.json')
        live = object_value(json_bytes(live_raw, 'live manifest'), 'live manifest')
        self.check_manifest(registered, '2.0.0' if self.args.mode == 'healthy' else '1.0.0')
        self.check_manifest(live, '2.0.0')
        live_new = self.snapshot_bytes(by_label['live-new.js'], snapshot, 'live-new.js')
        expected_script = ("registerSource({id:'" + self.origin['sourceId'] + "',async search(){return [{id:'"
                           + self.case + "',bookTitle:'EXT02_" + self.case + "_V2'}]}});")
        require(live_new == expected_script.encode('utf-8') and field(by_label['live-old.js'], 'exists', bool) is False,
                'checkpoint_contract_failure', 'Checkpoint is not after the actual v2 live switch')
        if self.args.mode == 'interrupted':
            require(field(marker, 'gate', str) == 'inside-real-DataStore-transform-before-return-to-persistence'
                    and field(marker, 'registeredVersion', str) == '1.0.0'
                    and field(marker, 'candidateVersion', str) == '2.0.0'
                    and field(marker, 'candidateReturnedToRealPersistence', bool) is False
                    and field(marker, 'wrappedUpdateCalls', int) == 2,
                    'checkpoint_contract_failure', 'No valid real pre-commit gate')
        self.state['checkpoint'] = marker
        self.state['checkpointValidated'] = True

    def check_manifest(self, manifest, version):
        require(field(manifest, 'id', str) == self.origin['packageId']
                and field(manifest, 'version', str) == version,
                'checkpoint_contract_failure', 'Wrong package/version in saved manifest')
        sources = field(manifest, 'sources', list)
        require(len(sources) == 1 and field(sources[0], 'id', str) == self.origin['sourceId']
                and field(sources[0], 'script', str) == ('old.js' if version == '1.0.0' else 'new.js'),
                'checkpoint_contract_failure', 'Wrong saved source/script')

    def snapshot_bytes(self, entry, snapshot_path, label):
        application = self.origin['applicationFiles']
        if label == 'registry':
            expected_path = application + '/datastore/extensionPackages'
        else:
            prefix, name = label.split('-', 1)
            directory = self.origin['packageId'] if prefix == 'live' else '.' + self.origin['packageId'] + '.' + prefix
            expected_path = application + '/extensions/' + directory + '/' + name
        require(field(entry, 'path', str) == expected_path,
                'checkpoint_contract_failure', 'Snapshot file does not belong to the real case application path')
        require(field(entry, 'exists', bool) and field(entry, 'isFile', bool),
                'checkpoint_contract_failure', 'Required checkpoint file is missing: ' + label)
        expected_name = label + '.raw'
        require(field(entry, 'savedAs', str) == expected_name,
                'checkpoint_contract_failure', 'Unexpected saved snapshot name')
        raw = self.read_remote(str(PurePosixPath(snapshot_path).parent / expected_name))
        self.save('checkpoint-' + expected_name, raw)
        require(len(raw) == field(entry, 'bytes', int) and len(raw) <= MAX_JSON
                and digest(raw) == hash_field(entry, 'sha256'),
                'checkpoint_contract_failure', 'Saved snapshot bytes/hash differ: ' + label)
        return raw

    def explicit_stop(self, child):
        self.state['stopRequestedAt'] = now()
        try:
            self.checked('shell', 'am', 'force-stop', PACKAGE)
        except BaseException:
            self.state['explicitForceStopCommandFailed'] = True
            raise
        self.state['explicitValidationForceStop'] = True
        self.state['stopPurpose'] = ('healthy_completed_process_restart' if self.args.mode == 'healthy'
                                     else 'intentional_gate_process_interruption_not_a_PASS')
        try:
            code = child['process'].wait(timeout=10)
        except subprocess.TimeoutExpired as error:
            raise ControllerFailure('post_stop_adb_wait_timeout', 'adb waiting client did not exit after validation force-stop') from error
        self.state['prepareAdbExitAfterStop'] = code
        self.assert_stopped()
        self.state['oldProcessVerifiedGone'] = True
        raw = (self.out / child['name']).read_bytes()
        self.state['artifacts'][child['name']] = {'path': child['name'], 'bytes': len(raw), 'sha256': digest(raw)}
        if self.args.mode == 'interrupted':
            summary = runner_result(raw, child['method'])
            self.state['interruptedPrepareRunner'] = summary
            require(not summary['passed'] and not summary['terminal'], 'gate_ended_before_stop',
                    'Parked method completed; deliberate interruption is not proven')
        self.record({'kind': 'explicit-stop-complete', 'at': now(), 'originPid': self.origin['pid'],
                     'originStartTicks': self.origin['processStartTicks'], 'countsAsPass': False,
                     'adbExitCode': code})

    def assert_stopped(self):
        result = self.capture('shell', 'pidof', PACKAGE)
        require(result.returncode == 1 and not result.stdout.strip(),
                'validation_process_not_stopped', 'pidof did not prove validation process absent')

    def export_case(self, name):
        path = self.out / name
        command = [self.adb, '-s', SERIAL, 'exec-out', 'run-as', PACKAGE, 'tar', '-cf', '-', self.relative]
        operation = {'kind': 'case-export', 'command': command, 'startedAt': now(), 'path': name}
        try:
            with path.open('xb') as stream:
                result = subprocess.run(command, cwd=ROOT, stdin=subprocess.DEVNULL, stdout=stream,
                                        stderr=subprocess.PIPE, timeout=15)
                stream.flush()
                os.fsync(stream.fileno())
            operation.update({'exitCode': result.returncode, 'stderr': result.stderr.decode('utf-8', 'replace')})
            require(result.returncode == 0, 'case_export_failed', 'Evidence export returned nonzero')
            with tarfile.open(path, 'r:') as archive:
                members = archive.getmembers()
                require(bool(members), 'case_export_failed', 'Empty case archive')
                for member in members:
                    safe = PurePosixPath(member.name)
                    require(not safe.is_absolute() and '..' not in safe.parts
                            and (member.name == self.relative or member.name.startswith(self.relative + '/'))
                            and (member.isfile() or member.isdir()),
                            'case_export_failed', 'Unexpected path/type in case archive')
                if 'markerArtifact' in self.state:
                    markers = [member for member in members
                               if member.name == self.relative + '/' + self.state['markerArtifact']]
                    require(len(markers) == 1 and markers[0].isfile() and markers[0].size <= MAX_JSON,
                            'case_export_failed', 'Archive must contain exactly one bounded checkpoint')
                    marker_stream = archive.extractfile(markers[0])
                    require(marker_stream is not None, 'case_export_failed', 'Checkpoint is unreadable in archive')
                    with marker_stream:
                        exported_marker = marker_stream.read(MAX_JSON + 1)
                    require(digest(exported_marker) == self.state['markerSha256'],
                            'case_export_failed', 'Exported checkpoint differs from received marker')
            operation['validArchive'] = True
            self.state['artifacts'][name] = {'path': name, 'bytes': path.stat().st_size, 'sha256': file_digest(path)}
            return operation
        except subprocess.TimeoutExpired as error:
            operation['timedOut'] = True
            raise ControllerFailure('case_export_timeout', 'Evidence export exceeded 15 seconds') from error
        except (OSError, tarfile.TarError) as error:
            operation['error'] = repr(error)
            raise ControllerFailure('case_export_failed', str(error)) from error
        finally:
            if path.is_file():
                operation['bytes'] = path.stat().st_size
                operation['sha256'] = file_digest(path)
            operation['finishedAt'] = now()
            self.record(operation)

    def healthy_prerequisite(self):
        path = self.args.healthy_controller
        require(path is not None, 'healthy_prerequisite_missing', 'Interrupted mode requires --healthy-controller')
        path = path.resolve(strict=True)
        raw = path.read_bytes()
        healthy = object_value(json_bytes(raw, 'healthy controller', 4 * 1024 * 1024), 'healthy controller')
        for key, expected in {'schema': 1, 'tool': Path(__file__).name, 'serial': SERIAL,
                              'applicationId': PACKAGE, 'testApplicationId': TEST_PACKAGE,
                              'mode': 'healthy', 'implementation': self.args.implementation,
                              'appSha256': self.args.app_sha256, 'testSha256': self.args.test_sha256,
                              'passed': True, 'completed': True, 'checkpointValidated': True,
                              'oldProcessVerifiedGone': True, 'postStopExportVerified': True,
                              'classification': 'healthy_pair_passed'}.items():
            require(field(healthy, key, type(expected)) == expected,
                    'healthy_prerequisite_invalid', 'Healthy controller mismatch: ' + key)
        require(field(healthy, 'cleanupErrors', list) == [], 'healthy_prerequisite_invalid', 'Healthy cleanup failed')
        require(field(healthy, 'caseId', str) != self.case, 'healthy_prerequisite_invalid', 'Cases must differ')
        artifacts = field(healthy, 'artifacts', dict)
        for name in ('prepare.txt', 'reopen.txt', 'healthy-committed.json', 'reopen-result.json',
                     'reopen-passed.json', 'post-stop-case.tar', 'final-case.tar'):
            metadata = field(artifacts, name, dict)
            require(field(metadata, 'path', str) == name, 'healthy_prerequisite_invalid', 'Unsafe healthy artifact path')
            artifact = path.parent / name
            require(artifact.is_file() and file_digest(artifact) == hash_field(metadata, 'sha256')
                    and artifact.stat().st_size == field(metadata, 'bytes', int),
                    'healthy_prerequisite_invalid', 'Healthy artifact missing/changed: ' + name)
        for index, name in enumerate(('prepare.txt', 'reopen.txt')):
            result = runner_result((path.parent / name).read_bytes(), METHODS['healthy'][index])
            require(result['passed'], 'healthy_prerequisite_invalid', 'Healthy runner is not one matching PASS')
        self.state['healthyPrerequisite'] = {'path': str(path), 'sha256': digest(raw),
                                            'caseId': healthy['caseId'], 'sameFrozenApks': True}

    def validate_reopen(self, result):
        raw = self.read_remote(self.relative + '/runs/' + self.reopen_label + '/reopen-result.json')
        self.save('reopen-result.json', raw)
        report = object_value(json_bytes(raw, 'reopen result'), 'reopen result')
        observation = self.observation(field(report, 'observation', dict), run_label=self.reopen_label, fresh=True)
        require(field(report, 'checkpoint', dict) == self.marker
                and hash_field(report, 'checkpointSha256') == self.state['markerSha256'],
                'case_identity_mismatch', 'Reopen report is not bound to the collected checkpoint')
        expected_version = '2.0.0' if self.args.mode == 'healthy' else '1.0.0'
        require(field(report, 'expectedCommittedVersion', str) == expected_version,
                'reopen_contract_failure', 'Wrong committed-version oracle')
        self.state['reopenObservation'] = observation
        self.state['reopenReport'] = report
        if result['passed']:
            require(field(report, 'registeredVersion', str) == expected_version
                    and field(report, 'diskVersion', str) == expected_version
                    and all(field(report, key, str) == '' for key in ('registryError', 'diskError', 'freshProviderError')),
                    'reopen_contract_failure', 'Runner PASS conflicts with saved recovery observations')
            passed_raw = self.read_remote(self.relative + '/runs/' + self.reopen_label + '/reopen-passed.json')
            self.save('reopen-passed.json', passed_raw)
            passed = object_value(json_bytes(passed_raw, 'reopen passed'), 'reopen passed')
            require(field(passed, 'observation', dict) == observation
                    and field(passed, 'lastCommittedVersion', str) == expected_version,
                    'reopen_contract_failure', 'Saved PASS does not match fresh process')
            after_path = self.origin['caseDirectory'] + '/runs/' + self.reopen_label + '/reopen-after-fresh-provider/snapshot.json'
            require(field(report, 'afterSnapshot', str) == after_path,
                    'reopen_contract_failure', 'Wrong after-snapshot path')
            after = self.read_remote(after_path)
            self.save('reopen-after-snapshot.json', after)
            require(digest(after) == hash_field(passed, 'afterSnapshotSha256'),
                    'reopen_contract_failure', 'Saved PASS snapshot hash differs')
            self.state['classification'] = self.args.mode + '_pair_passed'
            self.state['passed'] = True
        else:
            # A saved registry/live mismatch plus the missing registered old.js is
            # a narrow target failure. Other assertion/initialization failures need review.
            error = field(report, 'freshProviderError', str)
            mismatch = (self.args.mode == 'interrupted' and result['complete']
                        and field(report, 'registeredVersion', str) == '1.0.0'
                        and field(report, 'diskVersion', str) == '2.0.0'
                        and field(report, 'registryError', str) == ''
                        and field(report, 'diskError', str) == ''
                        and 'old.js' in error and 'ENOENT' in error)
            self.state['businessReproduced'] = bool(mismatch)
            self.state['classification'] = ('interrupted_reopen_target_business_failure' if mismatch
                                            else 'reopen_failure_review_required')

    def run(self, arguments):
        self.args = arguments
        self.state.update({'mode': arguments.mode, 'implementation': arguments.implementation,
                           'appSha256': arguments.app_sha256, 'testSha256': arguments.test_sha256})
        require(LABEL.fullmatch(arguments.implementation) is not None, 'invalid_arguments', 'Invalid implementation label')
        require(SHA256.fullmatch(arguments.app_sha256) is not None and SHA256.fullmatch(arguments.test_sha256) is not None,
                'invalid_arguments', 'Expected lowercase 64-character APK SHA-256 values')
        if arguments.mode == 'interrupted':
            self.healthy_prerequisite()
        else:
            require(arguments.healthy_controller is None, 'invalid_arguments', '--healthy-controller applies only to interrupted mode')
        local_appdata = os.environ.get('LOCALAPPDATA')
        require(bool(local_appdata), 'adb_host_failure', 'LOCALAPPDATA is missing')
        adb = Path(local_appdata) / 'Android/Sdk/platform-tools/adb.exe'
        require(adb.is_file(), 'adb_host_failure', 'ADB executable is absent: ' + str(adb))
        self.adb = str(adb)
        self.state['adb'] = self.adb
        self.installed_apks('before-prepare')
        self.device_data = self.checked('exec-out', 'run-as', PACKAGE, 'pwd').decode('utf-8', 'strict').strip()
        require(re.fullmatch(r'/data/(?:user/[0-9]+|data)/' + re.escape(PACKAGE), self.device_data) is not None,
                'case_identity_mismatch', 'Unexpected run-as data directory')
        uid = self.checked('exec-out', 'run-as', PACKAGE, 'id', '-u').decode('ascii', 'strict').strip()
        require(re.fullmatch(r'[1-9][0-9]*', uid) is not None, 'case_identity_mismatch', 'Invalid validation UID')
        self.uid = int(uid)
        self.state['deviceDataDirectory'] = self.device_data
        self.state['uid'] = self.uid
        for prop in ('ro.product.model', 'ro.build.version.sdk', 'ro.build.version.release', 'ro.build.fingerprint'):
            self.state.setdefault('deviceProperties', {})[prop] = self.checked('shell', 'getprop', prop).decode('utf-8', 'replace').strip()
        self.prepare_label = 'prepare-' + self.case
        self.reopen_label = 'reopen-' + self.case
        self.state['stageLabels'] = {'prepare': self.prepare_label, 'reopen': self.reopen_label}
        first, reopen_method = METHODS[arguments.mode]
        child = self.start_instrument(first, self.prepare_label)
        if arguments.mode == 'healthy':
            result = self.wait_instrument(child, 45, 'healthy_prepare_timeout')
            self.state['healthyPrepareRunner'] = result
            require(result['passed'], 'healthy_prepare_failed', 'Healthy update prerequisite did not pass exactly one selected method')
        self.marker = self.wait_marker(child)
        self.validate_marker(self.marker)
        if arguments.mode == 'interrupted':
            require(child['process'].poll() is None, 'gate_ended_before_stop', 'Instrument is not still parked at the gate')
            self.check_process(self.origin)
        else:
            # A completed Android instrumentation may already have lost its target
            # process. Only the indefinitely parked interrupted gate must stay live.
            current = self.capture('shell', 'pidof', PACKAGE)
            require(current.returncode in (0, 1), 'process_identity_mismatch', 'Cannot inspect completed healthy process')
            self.state['healthyPidofBeforeStop'] = current.stdout.decode('ascii', 'strict').split()
        self.installed_apks('before-explicit-stop')
        if arguments.mode == 'interrupted':
            # Recheck after potentially slower APK hashing, immediately before force-stop.
            self.check_process(self.origin)
            require(child['process'].poll() is None, 'gate_ended_before_stop', 'Waiting instrument exited before force-stop')
        self.explicit_stop(child)
        self.export_case('post-stop-case.tar')
        self.state['postStopExportVerified'] = True
        self.installed_apks('before-reopen')
        self.assert_stopped()
        self.state['reopenStartedOnlyAfterPostStopExport'] = True
        reopened = self.start_instrument(reopen_method, self.reopen_label, reopen=True)
        result = self.wait_instrument(reopened, 45, 'reopen_timeout')
        self.state['reopenRunner'] = result
        self.installed_apks('after-reopen')
        self.validate_reopen(result)
        self.state['completed'] = True

    def cleanup(self):
        # Every cleanup failure is collected independently; it cannot prevent the
        # remaining host clients, final export, or controller record being handled.
        if self.android_started:
            try:
                if self.state.get('explicitForceStopCommandFailed'):
                    self.record({'kind': 'cleanup-stop-status-check', 'at': now(),
                                 'reason': 'Do not blindly repeat a failed explicit force-stop command'})
                else:
                    self.checked('shell', 'am', 'force-stop', PACKAGE)
                self.assert_stopped()
            except BaseException as error:
                self.state['cleanupErrors'].append({'step': 'validation-force-stop', 'error': repr(error)})
        for child in self.processes:
            process = child['process']
            try:
                if process.poll() is None:
                    try:
                        process.wait(timeout=10)
                    except subprocess.TimeoutExpired:
                        self.record({'kind': 'host-adb-client-terminate', 'at': now(), 'hostAdbPid': process.pid,
                                     'reason': 'Only this controller-owned host adb client', 'countsAsPass': False})
                        process.terminate()
                        try:
                            process.wait(timeout=5)
                        except subprocess.TimeoutExpired:
                            self.record({'kind': 'host-adb-client-kill', 'at': now(), 'hostAdbPid': process.pid,
                                         'countsAsPass': False})
                            process.kill()
                            process.wait(timeout=5)
                raw = (self.out / child['name']).read_bytes()
                self.state['artifacts'][child['name']] = {'path': child['name'], 'bytes': len(raw), 'sha256': digest(raw)}
                self.record({'kind': 'instrument-final-state', 'at': now(), 'method': child['method'],
                             'hostAdbExitCode': process.poll(), 'log': child['name'],
                             'countsAsPass': False if self.args.mode == 'interrupted' and child['name'] == 'prepare.txt' else None})
            except BaseException as error:
                self.state['cleanupErrors'].append({'step': 'host-client-' + child['name'], 'error': repr(error)})
        if self.android_started:
            try:
                self.export_case('final-case.tar')
            except BaseException as error:
                self.state['cleanupErrors'].append({'step': 'final-case-export', 'error': repr(error)})
        if self.state['cleanupErrors']:
            self.state['cleanupStatus'] = 'failed'
            if self.state['passed']:
                self.state['resultBeforeCleanupFailure'] = self.state['classification']
                self.state['classification'] = 'cleanup_or_final_export_failed'
            self.state['passed'] = False
        else:
            self.state['cleanupStatus'] = 'completed'
        self.state['finishedAt'] = now()


def parser():
    result = Parser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    result.add_argument('mode', choices=tuple(METHODS))
    result.add_argument('implementation', help='Frozen implementation label; same for healthy/interrupted')
    result.add_argument('--app-sha256', required=True, help='Archived validation app APK SHA-256, lowercase')
    result.add_argument('--test-sha256', required=True, help='Archived validation androidTest APK SHA-256, lowercase')
    result.add_argument('--healthy-controller', type=Path,
                        help='Required for interrupted: completed same-APK healthy controller.json')
    return result


def main():
    try:
        controller = Controller()
    except BaseException as error:
        print('Cannot allocate unique EXT02 evidence directory: ' + repr(error), file=sys.stderr)
        return 2
    try:
        arguments = parser().parse_args()
        controller.run(arguments)
    except ControllerFailure as error:
        controller.state.update({'classification': error.category, 'controllerError': str(error),
                                 'controllerTraceback': traceback.format_exc(), 'passed': False})
    except SystemExit as error:
        controller.state.update({'classification': 'help_only' if error.code == 0 else 'invalid_arguments',
                                 'controllerError': repr(error), 'passed': False})
    except BaseException as error:
        controller.state.update({'classification': 'controller_interrupted' if isinstance(error, KeyboardInterrupt)
                                 else 'controller_exception', 'controllerError': repr(error),
                                 'controllerTraceback': traceback.format_exc(), 'passed': False})
    finally:
        try:
            controller.cleanup()
        except BaseException as error:
            controller.state['passed'] = False
            controller.state['cleanupErrors'].append({'step': 'cleanup-unexpected', 'error': repr(error)})
        controller.state['finishedAt'] = now()
        try:
            controller.save_json('controller.json', controller.state)
        except BaseException as error:
            print('Cannot write controller.json; operations.jsonl and partial artifacts remain at '
                  + str(controller.out) + ': ' + repr(error), file=sys.stderr)
            return 2
        print(json.dumps({'directory': str(controller.out), 'caseId': controller.case,
                          'classification': controller.state['classification'],
                          'passed': controller.state['passed'],
                          'businessReproduced': controller.state['businessReproduced']}, ensure_ascii=False))
    if controller.state['classification'] == 'help_only':
        return 0
    return 0 if controller.state['passed'] else 1


if __name__ == '__main__':
    raise SystemExit(main())
