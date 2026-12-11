"""Read and register archived SHUI03 #106–115 evidence; never build/run/apply."""
from copy import deepcopy
from datetime import datetime
import hashlib
import json
from pathlib import PurePosixPath
import re
import struct
import tarfile
import uuid
import zipfile


_PACKAGE = 'app.timbre.audiobook.validation'
_CLASS = 'voice.features.review.Shui03DialogDeviceTest'
_PRODUCTION = 'features/review/play/src/main/kotlin/voice/features/review/AskForReviewDialog.kt'
_DIALOG_SHA = '412fd355a1075f6f49e36874942eb4c70eb563330093ca7c64f060e08279de9f'
_SIGNER = '92a98aae247a7a91230a19186458907ca39360b09664920c6e9abf074dc37113'
_NORMAL = {'app': '0d1cd3cf01f398ed416df09cdf7e466a829af009a09fabfbd8bced5c623b87ba',
           'androidTest': 'd63c915f811f04a394104b8eddb6ae92b8f7bca37175b4fbc03d172f5cf6ddc4'}
_VISUAL = 'controlSHUI03_existingVisualInputsAlreadySubmitTheChosenRating'
_TOUCH = 'controlSHUI03_touchingSecondVisualInputSelectsAndSubmitsTwo'
_ORACLES = {
    'SHUI03_eachRatingHasAnAccessibleNameRoleAndSelection': 'ratings=1..5; names=1 star|2 stars|3 stars|4 stars|5 stars; role=RadioButton; initialSelected=5; selectedCount=1',
    'SHUI03_accessibleSelectionUpdatesStateAndSubmitsThatRating': 'accessibleChoice=2; selectedOnly=2; submitted=2',
    'controlSHUI03_denyDoesNotSubmitDefaultRating': 'denied=1; submitted=null',
    _VISUAL: 'inputCount=5; chosenInputIndex=1; selectedOnly=2; submitted=2',
    _TOUCH: 'inputCount=5; chosenInputByPosition=1; selectedOnly=2; submitted=2',
}
_DETAIL_BASE = 'SHUI-03评分对话框：#113为3/4，#115为5/5，#117显式OnClick后6/6；仅隔离真实Play Composable组件，完整App/TalkBack/Play API待补。'
_LIMITS = ['仅MuMu设备上隔离host承载真实Play评分Composable的组件回归；不是完整App入口/导航流程。',
           'TalkBack实际播报、焦点遍历、Google Play API及真实商店流程未验收。',
           '#113索引点击后提交2/5失败根因仍未决；#115测试增加同步和断言，生产对话框不变，不能据通过倒推原失败只是夹具错误。',
           '#112/#113仅18个列举输入；无新增/移除集合核验，不能借#114/#115的25输入证明扩大旧范围。',
           'tar为累积归档；仅按批次标签、独立UUID、runner及APK身份认定本次方法，不将历史成员计新PASS。']


def _upsert(records, record):
    matches = [i for i, old in enumerate(records)
               if (old.get('review'), old.get('label')) == (record['review'], record['label'])]
    if matches:
        records[matches[0]] = deepcopy(record)
        for index in reversed(matches[1:]):
            del records[index]
    else:
        records.append(deepcopy(record))


def _binary(api, path, expected=None):
    data = path.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    assert expected is None or digest == expected, api.rel(path)
    api.INPUTS[api.rel(path)] = {'path': api.rel(path), 'bytes': len(data), 'sha256': digest}
    return data


def _definitions(path):
    result = set()
    with zipfile.ZipFile(path) as archive:
        for name in archive.namelist():
            if not re.fullmatch(r'classes\d*\.dex', name):
                continue
            data = archive.read(name)
            assert data.startswith(b'dex\n')
            def uint(offset):
                return struct.unpack_from('<I', data, offset)[0]
            for index in range(uint(96)):
                typ = uint(uint(100) + index * 32)
                string = uint(uint(68) + typ * 4)
                offset = uint(uint(60) + string * 4)
                while data[offset] & 128:
                    offset += 1
                offset += 1
                result.add(data[offset:data.index(b'\x00', offset)].decode())
    return result


def _semantics(detail, selected):
    for rating in range(1, 6):
        label = '1 star' if rating == 1 else f'{rating} stars'
        rows = [line for line in detail.splitlines() if f'ContentDescription : [{label}]' in line]
        assert len(rows) == 1 and 'Role : RadioButton' in rows[0]
        assert ('Selected : true' if rating == selected else 'Selected : false') in rows[0]


def _verification(record, phase):
    assert record['label'] == 'round8-shui03-build-114' and record['phase'] == phase
    assert record['passed'] is True and record['checkedFiles'] == 25
    assert all(record[key] == [] for key in ('changed', 'added', 'removed'))
    return datetime.fromisoformat(record['verifiedAt'])


def _installed(api, base, meta, raw, evidence):
    commands = meta['commands']
    assert all(row['exitCode'] == 0 for row in commands)
    instrumentation = [i for i, row in enumerate(commands) if 'instrument' in row['command']]
    assert len(instrumentation) == 1
    instrument_index = instrumentation[0]
    instrument = commands[instrument_index]
    assert instrument['stdout'].replace('\r', '') == raw
    assert _CLASS in instrument['command'] and meta['label'] in instrument['command']
    assert instrument['command'][-1] == _PACKAGE + '.test/androidx.test.runner.AndroidJUnitRunner'
    assert not any('uninstall' in row['command'] or ('pm' in row['command'] and 'clear' in row['command']) for row in commands)
    observed, current_package, paths = {}, None, {}
    for row in commands:
        command = row['command']
        if command[-4:-1] == ['shell', 'pm', 'path']:
            current_package = command[-1]
            assert row['stdout'].strip().startswith('package:/data/app/')
            paths[current_package] = row['stdout'].strip()[8:]
        elif 'sha256sum' in command:
            assert current_package in paths and command[-1] == paths[current_package]
            digest, installed_path = row['stdout'].split()
            assert installed_path == paths[current_package]
            observed.setdefault(current_package, []).append({'sha256': digest, 'installedPath': installed_path})
    products = {}
    for artifact in meta['artifacts']:
        package = artifact['package']
        suffix = 'androidTest' if package.endswith('.test') else 'app'
        path = api.R / artifact['path']
        assert package == _PACKAGE + ('.test' if suffix == 'androidTest' else '')
        _binary(api, path, artifact['sha256'])
        evidence.append(api.rel(path))
        definitions = _definitions(path)
        assert len(definitions) == artifact['classCount'] and artifact['requiredClass'] in definitions
        assert artifact['signer'] == _SIGNER
        normal_path = base / ('round8-validation-98-' + suffix + '.apk')
        _binary(api, normal_path, _NORMAL[suffix])
        api.add(evidence, api.rel(normal_path))
        for apk in (normal_path, path):
            matches = [row for row in commands if row['command'][-1].replace('\\', '/').endswith('/' + apk.name)]
            signatures = [row for row in matches if '--print-certs' in row['command']]
            assert len(signatures) == 1 and 'Signer #1 certificate SHA-256 digest: ' + _SIGNER in signatures[0]['stdout']
            badges = [row for row in matches if 'badging' in row['command']]
            assert len(badges) == 1 and f"package: name='{package}'" in badges[0]['stdout']
            if suffix == 'app':
                assert "versionCode='2147483647'" in badges[0]['stdout']
        assert [row['sha256'] for row in observed[package]] == [_NORMAL[suffix], artifact['sha256'], _NORMAL[suffix]]
        installs = [(i, row) for i, row in enumerate(commands) if 'install' in row['command'] and row['command'][-1].replace('\\', '/').endswith('/' + path.name)]
        restores = [(i, row) for i, row in enumerate(commands) if 'install' in row['command'] and row['command'][-1].replace('\\', '/').endswith('/' + normal_path.name)]
        assert len(installs) == len(restores) == 1 and installs[0][0] < instrument_index < restores[0][0]
        assert all('-r' in row['command'] and '-t' in row['command'] and 'Success' in row['stdout'] for _, row in installs + restores)
        products[package] = {**artifact, 'path': api.rel(path), 'installedHashSequence': observed[package]}
    assert set(products) == {_PACKAGE, _PACKAGE + '.test'}
    runners = [row['stdout'] for row in commands if row['command'][-4:] == ['pm', 'list', 'instrumentation', _PACKAGE]]
    assert len(runners) == 3 and runners[0] == meta['beforeRunner'] and runners[-1] == meta['restoredRunner']
    assert all('voice.app.VoiceJUnitRunner' in runners[i] for i in (0, 2))
    assert 'androidx.test.runner.AndroidJUnitRunner' in runners[1]
    assert meta['restorePassed'] is True and meta['restoreFailures'] == []
    return products


def _archive(api, base, meta, cases, previous_members, expected_oracles=None):
    expected_oracles = _ORACLES if expected_oracles is None else expected_oracles
    label = meta['label']
    path = base / (label + '-device-evidence.json')
    exported = api.load(path)
    archive_path = api.R / exported['archive']
    data = _binary(api, archive_path, exported['sha256'])
    assert len(data) == exported['bytes'] and exported['exitCode'] == 0 and exported['stderr'] == ''
    assert exported['package'] == _PACKAGE
    capture = [row for row in meta['commands'] if any(value.endswith('capture_device_evidence.py') for value in row['command'])]
    assert len(capture) == 1
    captured = json.loads(capture[0]['stdout'])
    for key in ('archive', 'sha256', 'bytes', 'package', 'exitCode', 'stderr'):
        assert captured[key] == exported[key]
    selected, archived_shui = {}, {}
    with tarfile.open(archive_path) as archive:
        members = {member.name: member for member in archive.getmembers()}
        assert len(members) == len(archive.getmembers()) == len(exported['entries']) == captured['entryCount']
        for entry in exported['entries']:
            member = members[entry['name']]
            assert member.size == entry['bytes'] and member.isfile() == entry['regularFile']
        for member in members.values():
            if member.isfile() and re.fullmatch(r'files/validation-evidence/shui03/[0-9a-f-]{36}/events\.jsonl', member.name):
                content = archive.extractfile(member).read()
                archived_shui[member.name] = content
                rows = [json.loads(line) for line in content.decode('utf-8').splitlines()]
                if rows and rows[0]['setRunLabel'] == label:
                    run_id = PurePosixPath(member.name).parent.name
                    assert str(uuid.UUID(run_id, version=4)) == run_id and member.name not in previous_members
                    saved = meta['cases'][run_id]
                    assert saved['events'] == rows and saved['path'] == member.name
                    test = saved['testName']
                    assert test in cases and test not in selected
                    assert all(row['uuid'] == run_id and row['setRunLabel'] == label and row['testName'] == test
                               and row['package'] == _PACKAGE and row['testPackage'] == _PACKAGE + '.test' for row in rows)
                    canonical_root = '/data/data/' + _PACKAGE + '/files'
                    assert all(row['filesDir'] == '/data/user/0/' + _PACKAGE + '/files'
                               and row['canonicalFilesDir'] == canonical_root
                               and row['evidenceDirectory'] == canonical_root + '/validation-evidence/shui03/' + run_id for row in rows)
                    elapsed = [row['elapsedRealtimeMillis'] for row in rows]
                    assert elapsed == sorted(elapsed) and len({row['pid'] for row in rows}) == 1 and rows[0]['pid'] > 0
                    assert rows[0]['event'] == 'begin' and rows[1]['event'] == 'start'
                    assert rows[0]['detail'] == 'backend=real-Play-composable-device-component'
                    assert 'productionClass=voice.features.review.AskForReviewDialogKt' in rows[1]['detail']
                    stages = {row['event']: row['detail'] for row in rows}
                    oracles = [row['detail'] for row in rows if row['event'] == 'oracles-reached']
                    if cases[test]['passed']:
                        assert oracles == [expected_oracles[test]] and rows[-1]['event'] == 'oracles-reached'
                    else:
                        assert label.endswith('113') and test == _VISUAL and not oracles
                    if test.endswith('eachRatingHasAnAccessibleNameRoleAndSelection'):
                        _semantics(stages['initial'], 5)
                    elif test.endswith('accessibleSelectionUpdatesStateAndSubmitsThatRating'):
                        _semantics(stages['before-accessible-choice'], 5)
                        _semantics(stages['after-accessible-choice'], 2)
                    elif test == _VISUAL:
                        _semantics(stages['visual-control'], 5)
                        if cases[test]['passed']:
                            _semantics(stages['after-visual-choice'], 2)
                            assert all(f'index={i};' in stages['visual-inputs'] for i in range(5))
                    elif test == _TOUCH:
                        _semantics(stages['after-touch-choice'], 2)
                        positions = re.findall(r'bounds=Rect.fromLTRB\(([\d.]+), ([\d.]+), ([\d.]+), ([\d.]+)\)', stages['touch-inputs'])
                        assert len(positions) == 5
                        bounds = [tuple(map(float, value)) for value in positions]
                        assert all(right > left and bottom > top for left, top, right, bottom in bounds)
                        assert [value[0] for value in bounds] == sorted(value[0] for value in bounds)
                    selected[test] = {'test': test, 'uuid': run_id, 'member': member.name,
                                      'sha256': hashlib.sha256(content).hexdigest(), 'bytes': len(content),
                                      'pid': rows[0]['pid'], 'passed': cases[test]['passed'], 'oracles': oracles}
    assert set(selected) == set(cases) and len(selected) == len(meta['cases'])
    assert all(archived_shui[name] == content for name, content in previous_members.items())
    return list(selected.values()), archived_shui, [api.rel(path), api.rel(archive_path)]


def register(api, model, items) -> list[str]:
    base = api.R / '.device-validation/review-fixes-20261207'
    logs = base / 'logs'
    home = logs / 'round8-shui03-device-draft'
    before = deepcopy(items)
    review = model.setdefault('round8Review', {})
    runs, inputs = {}, {}
    notes = []
    legacy = [home / 'source-inputs.json', home / 'README.md']
    assert api.load(legacy[0])['status'] == 'not_compiled_not_installed_not_run'
    api.text(legacy[1])
    failures = {106: "Cannot query the value of Gradle property 'voice.reviewRepoRoot'",
                107: "Unresolved reference 'enable'", 108: 'cannot be cast to class com.android.build.gradle.api.AndroidLibrarySourceSet',
                109: 'No cached version available for offline mode', 110: "Unresolved reference 'AskForReviewDialog'",
                111: "KotlinSourceSet with name 'main' not found."}
    for number in (*range(106, 113), 114):
        label = f'round8-shui03-build-{number}'
        meta_path, log_path = logs / (label + '.json'), logs / (label + '.log')
        meta, raw = api.load(meta_path), api.text(log_path)
        failed = number in failures
        assert meta['exitCode'] == int(failed) and ('BUILD FAILED' if failed else 'BUILD SUCCESSFUL') in raw
        assert meta['log'] == api.rel(log_path)
        assert ':host:assembleDebug' in meta['command'] and ':host:assembleDebugAndroidTest' in meta['command']
        assert datetime.fromisoformat(meta['startedAt']) <= datetime.fromisoformat(meta['finishedAt'])
        evidence = [api.rel(meta_path), api.rel(log_path)] + [api.rel(path) for path in legacy]
        source_count = None
        if number >= 108:
            source_path = home / (label + '-inputs.json')
            manifest = api.load(source_path)
            inputs[number] = {row['path']: row for row in manifest['files']}
            source_count = len(inputs[number])
            assert source_count == len(manifest['files']) == (25 if number == 114 else 18)
            evidence.append(api.rel(source_path))
        if failed:
            assert failures[number] in raw
            detail = f'Round8 #{number}隔离SHUI承载构建前置失败：{failures[number]}；设备业务执行0，不读取旧JUnit或推定组件通过。'
        else:
            assert '> Task :host:verifyProductionDialogSnapshot\n' in raw
            assert '> Task :host:compileDebugAndroidTestKotlin\n' in raw
            assert '> Task :host:assembleDebugAndroidTest\n' in raw
            detail = (f'Round8 #{number}隔离真实Play对话框承载app/test构建通过，构建不计设备业务PASS；' +
                      ('18个列举输入，没有新增/移除集合核验。' if number == 112 else
                       '25输入after-build/before-device/after-device均changed/added/removed空；app UP-TO-DATE，仅测试构建更新。'))
        run = {'label': label, 'review': api.REVIEW, 'round': 8, 'kind': 'build_or_task_prerequisite',
               'exitCode': meta['exitCode'], 'startedAt': meta['startedAt'], 'finishedAt': meta['finishedAt'],
               'businessTestsExecuted': 0, 'junitRead': False, 'listedInputCount': source_count,
               'sourceSetAdditionRemovalVerified': number == 114, 'detail': detail,
               'classification': 'build_precondition_failed' if failed else 'isolated_component_build_passed',
               'fullFindingClosed': False, 'evidence': evidence}
        runs[number] = run
        notes.append(detail)
    production_copy = home / 'harness/host/src/generated/kotlin/voice/features/review/AskForReviewDialog.kt'
    original = _binary(api, api.R / _PRODUCTION, _DIALOG_SHA)
    assert _binary(api, production_copy, _DIALOG_SHA) == original
    old_test_path = home / 'Shui03DialogDeviceTest-112.kt'
    test_path = home / 'Shui03DialogDeviceTest-114.kt'
    test_key = api.rel(home / 'harness/host/src/androidTest/kotlin/voice/features/review/Shui03DialogDeviceTest.kt')
    old_source = _binary(api, old_test_path, inputs[112][test_key]['sha256']).decode('utf-8')
    current_source = _binary(api, test_path, inputs[114][test_key]['sha256']).decode('utf-8')
    click = 'compose.onAllNodes(inputs, useUnmergedTree = true)[1].performClick()'
    assert click in old_source and click in current_source
    old_method = old_source.split('fun ' + _VISUAL, 1)[1].split('\n  @Test', 1)[0]
    current_method = current_source.split('fun ' + _VISUAL, 1)[1].split('\n  @Test', 1)[0]
    assert 'compose.waitForIdle()' not in old_method
    assert 'compose.waitForIdle()' in current_method and 'option.assertIsSelected()' in current_method
    assert 'performTouchInput { click(center) }' in current_source and 'fun ' + _TOUCH not in old_source
    assert inputs[112][_PRODUCTION] == inputs[114][_PRODUCTION]
    for fact in inputs[114].values():
        source_path = test_path if fact['path'] == test_key else api.R / fact['path']
        assert len(_binary(api, source_path, fact['sha256'])) == fact['bytes']
    runs[114]['testSourceSnapshot'] = {'originalInputPath': test_key, 'archivePath': api.rel(test_path),
                                     'sha256': inputs[114][test_key]['sha256'], 'liveTestCompared': False}
    checks = {}
    for phase in ('after-build', 'before-device', 'after-device'):
        path = home / ('round8-shui03-build-114-' + phase + '-verification.json')
        checks[phase] = api.load(path)
        _verification(checks[phase], phase)
        api.add(runs[114]['evidence'], api.rel(path))
    source114 = api.load(home / 'round8-shui03-build-114-inputs.json')
    assert datetime.fromisoformat(source114['capturedAt']) <= datetime.fromisoformat(runs[114]['startedAt'])
    assert datetime.fromisoformat(runs[114]['finishedAt']) <= _verification(checks['after-build'], 'after-build')
    runs[114]['sourceVerification'] = checks
    previous_members, all_ids = {}, set()
    common_evidence = [api.rel(production_copy), _PRODUCTION, api.rel(old_test_path), api.rel(test_path)]
    for number, build_number, count in ((113, 112, 4), (115, 114, 5)):
        label = f'round8-shui03-device-{number}'
        meta_path, raw_path = logs / (label + '.json'), logs / (label + '-instrumentation.txt')
        meta, raw = api.load(meta_path), api.text(raw_path).replace('\r', '')
        assert meta['label'] == label and meta['productionDialogSha256'] == _DIALOG_SHA
        assert meta['passed'] is (number == 115) and meta['instrumentationPassed'] is (number == 115)
        assert meta['verifiedInputCount'] == (18 if number == 113 else 25)
        assert datetime.fromisoformat(runs[build_number]['finishedAt']) <= datetime.fromisoformat(meta['startedAt']) <= datetime.fromisoformat(meta['finishedAt'])
        cases, facts = api.old.parse_device(raw)
        assert facts['completeRun'] and not facts['processCrashed'] and facts['reportedCount'] == facts['selectedCount'] == len(cases) == count
        assert all(case['class'] == _CLASS for case in cases)
        assert sum(case['passed'] for case in cases) == (3 if number == 113 else 5)
        if number == 113:
            red = [case for case in cases if not case['passed']]
            assert len(red) == 1 and red[0]['test'] == _VISUAL and 'expected:<2> but was:<5>' in red[0]['failure']
            assert facts['runnerFooter'] == {'tests': 4, 'failureEvents': 1}
        else:
            assert 'OK (5 tests)' in raw and 'FAILURES!!!' not in raw
            assert meta['sourceBeforeDevice'] == checks['before-device'] and meta['sourceAfterDevice'] == checks['after-device']
            assert meta['buildLabel'] == runs[114]['label'] and meta['expectedTests'] == 5
            assert _verification(checks['after-build'], 'after-build') <= datetime.fromisoformat(meta['startedAt']) <= _verification(checks['before-device'], 'before-device')
            assert _verification(checks['before-device'], 'before-device') <= _verification(checks['after-device'], 'after-device') <= datetime.fromisoformat(meta['finishedAt'])
        for case in cases:
            case['classification'] = 'passed' if case['passed'] else 'assertion_failed_root_cause_unresolved'
        evidence = [api.rel(meta_path), api.rel(raw_path)] + runs[build_number]['evidence'] + common_evidence
        artifacts = _installed(api, base, meta, raw, evidence)
        summaries, current_members, archived_evidence = _archive(api, base, meta, {case['test']: case for case in cases}, previous_members)
        ids = {row['uuid'] for row in summaries}
        assert not ids & all_ids
        all_ids.update(ids)
        previous_members = current_members
        for path in archived_evidence:
            api.add(evidence, path)
        detail = ('Round8 #113真实Play评分Composable设备4项=3PASS/1FAIL：名称/RadioButton/初始唯一选中、按名称选择2星提交及拒绝控制通过；原索引[1].performClick提交expected2/actual5失败，根因未决且保留业务红。18列举输入仅逐项核对，不宣称集合新增/移除已核验。' if number == 113 else
                  'Round8 #115同一生产对话框设备5/5：保留原索引[1].performClick路径，测试新增waitForIdle及点击后selected断言，并加按屏幕位置真实touch控制；五个新UUID均到oracles-reached。生产对话框和app APK与#112/#113相同，只测试APK更新；不能据此认定#113只是夹具错误。25输入前后核验无changed/added/removed。')
        detail += ' 临时-r装包的签名、APK/DEX及安装hash已核；结束恢复正常#98 app/test哈希与VoiceJUnitRunner。仅设备真实Play Composable组件，完整App/TalkBack/Play API仍缺。'
        run = {'label': label, 'review': api.REVIEW, 'round': 8, 'kind': 'device_component', **facts,
               'passed': number == 115, 'passedCount': sum(case['passed'] for case in cases), 'cases': cases,
               'startedAt': meta['startedAt'], 'finishedAt': meta['finishedAt'], 'artifactBatch': runs[build_number]['label'],
               'installedApks': artifacts, 'restorePassed': meta['restorePassed'], 'restoredRunner': meta['restoredRunner'],
               'independentRunIds': count, 'reviewedCaseSummaries': summaries, 'listedInputCount': meta['verifiedInputCount'],
               'sourceSetAdditionRemovalVerified': number == 115, 'sourceVerification': checks if number == 115 else None,
               'original113FailureRootCause': 'unresolved', 'productionDialogUnchanged': True,
               'productionDialogSha256': _DIALOG_SHA, 'fullFindingClosed': False, 'fullUiValidated': False,
               'talkBackValidated': False, 'googlePlayApiValidated': False,
               'scope': 'real_play_composable_isolated_device_component', 'limits': list(_LIMITS),
               'detail': detail, 'evidence': list(dict.fromkeys(evidence))}
        runs[number] = run
        notes.append(detail)
    assert len(all_ids) == 9
    independent_path = logs / 'round8-shui03-device-115-evidence-review.json'
    executor_path = logs / 'round8-shui03-device-115-executor-result.json'
    independent, executor = api.load(independent_path), api.load(executor_path)
    assert independent['passed'] is True and independent['tests'] == independent['oraclesReached'] == 5
    assert independent['previous113Tests'] == 4 and independent['previous113OraclesReached'] == 3
    assert independent['previous113FailureRootCauseConfirmed'] is False
    assert independent['freshUuids'] and independent['freshEvidenceMembers'] and independent['restoredNormal98']
    assert independent['productionDialogUnchangedFrom112'] and independent['sourceInputs'] == 25
    assert independent['rawSha256'] == api.INPUTS[api.rel(logs / 'round8-shui03-device-115-instrumentation.txt')]['sha256']
    for number, field in ((113, 'previous113TarSha256'), (115, 'tarSha256')):
        assert independent[field] == api.INPUTS[api.rel(base / f'round8-shui03-device-{number}-device-evidence.tar')]['sha256']
    expected_facts = {row['uuid']: row for row in runs[115]['reviewedCaseSummaries']}
    assert len(independent['facts']) == len(expected_facts) == 5
    for fact in independent['facts']:
        actual = expected_facts[fact['uuid']]
        assert (fact['testName'], fact['member'], fact['memberSha256'], fact['pid'], fact['oracles']) == (
            actual['test'], actual['member'], actual['sha256'], actual['pid'], actual['oracles'][0])
    alias = independent['canonicalFilesCheck']
    assert alias['exitCode'] == alias['identityExitCode'] == 0 and alias['sameDeviceAndInode'] is True
    assert alias['stderr'] == alias['identityStderr'] == ''
    identities = alias['identityStdout'].splitlines()
    assert len(identities) == 2 and identities[0] == identities[1] and re.fullmatch(r'\d+:\d+', identities[0])
    files_alias = '/data/user/0/' + _PACKAGE + '/files'
    canonical = '/data/data/' + _PACKAGE + '/files'
    assert alias['stdout'].strip() in (files_alias, canonical)
    assert alias['identityCommand'][-2:] == [files_alias, canonical]
    assert executor['recordKind'] == 'lead_observation_of_executor_completion'
    for field, number in (('build', 114), ('device', 115)):
        observed = executor[field]
        assert observed['label'] == runs[number]['label'] and observed['status'] == 'completed' and observed['exitCode'] == 0
        runs[number]['executorCompletionObservation'] = deepcopy(observed)
        api.add(runs[number]['evidence'], api.rel(executor_path))
    observed_review = executor['independentEvidenceReview']
    assert observed_review['status'] == 'completed' and observed_review['exitCode'] == 0
    assert observed_review['record'] == api.rel(independent_path)
    api.text(api.R / observed_review['script'])
    runs[115].update(independentEvidenceReview=api.rel(independent_path), canonicalFilesCheck=alias,
                     executorReceiptKind='lead_observation_not_new_execution_or_automatic_child_receipt',
                     reviewerPathAssumptionFailuresAreNotBusinessFailures=True)
    for path in (api.rel(independent_path), observed_review['script']):
        api.add(runs[115]['evidence'], path)
    for number in sorted(runs):
        run = runs[number]
        _upsert(api.BATCHES, run)
        _upsert(review.setdefault('shui03BuildAndDevice106Through115History', []), run)
        api.add(review.setdefault('regressionBatches', []), run['label'])
        api.attach(items['SHUI-03'], {key: value for key, value in run.items() if key != 'evidence'}, run['evidence'], number in (113, 115))
    item = items['SHUI-03']
    status = 'fixed_device_component_regression_passed_additional_checks_pending'
    if item['status'] != status:
        api.add(item.setdefault('reviewHistory', []), {'review': api.REVIEW, 'changes': {'status': {'before': item['status'], 'after': status}}})
        item['status'] = status
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    # Root stage rebuilds SHUI-03's detail from a status-dependent template, so pin a stable base here.
    assessment['detail'] = _DETAIL_BASE
    for detail in (runs[113]['detail'], runs[115]['detail']):
        if detail not in assessment['detail']:
            assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, completedWithinReportedScope=True, fullFindingClosed=False,
                      scope='real_play_composable_isolated_device_component', fullUiValidated=False,
                      talkBackValidated=False, googlePlayApiValidated=False, original113FailureRootCause='unresolved')
    for limit in _LIMITS:
        api.add(item.setdefault('limits', []), limit)
    assert all(item == before[key] for key, item in items.items() if key != 'SHUI-03')
    assert all(value in items['SHUI-03'].get(field, []) for field in ('automatedRuns', 'deviceRuns', 'automatedEvidence', 'deviceEvidence', 'limits') for value in before['SHUI-03'].get(field, []))
    return notes
