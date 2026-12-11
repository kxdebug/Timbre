"""Register archived SHUI03 #116–117 explicit semantic action evidence only."""
from copy import deepcopy
from datetime import datetime
import hashlib
import re
import zipfile

import record_round8_shui_106_115 as old


_BUILD = 'round8-shui03-build-116'
_DEVICE = 'round8-shui03-device-117'
_ACTION = 'SHUI03_accessibilityActionSelectsAndSubmitsTwoWithoutTouch'
_ACTION_ORACLE = 'inputAction=SemanticsActions.OnClick; selectedOnly=2; submitAction=SemanticsActions.OnClick; submitted=2; touchEventsInjected=false'


def _verify(record, phase):
    assert record['label'] == _BUILD and record['phase'] == phase
    assert record['passed'] is True and record['checkedFiles'] == 25
    assert all(record[key] == [] for key in ('changed', 'added', 'removed'))
    return datetime.fromisoformat(record['verifiedAt'])


def _method(source, name):
    return source.split('fun ' + name + '(', 1)[1].split('\n  @Test', 1)[0]


def register(api, model, items) -> list[str]:
    base = api.R / '.device-validation/review-fixes-20261207'
    logs = base / 'logs'
    home = logs / 'round8-shui03-device-draft'
    before = deepcopy(items)
    original_oracles = deepcopy(old._ORACLES)
    expected_oracles = {**old._ORACLES, _ACTION: _ACTION_ORACLE}
    build_path, log_path = logs / (_BUILD + '.json'), logs / (_BUILD + '.log')
    build_meta, build_raw = api.load(build_path), api.text(log_path)
    assert build_meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in build_raw
    assert build_meta['log'] == api.rel(log_path)
    for task in ('verifyProductionDialogSnapshot', 'compileDebugAndroidTestKotlin', 'assembleDebugAndroidTest'):
        assert '> Task :host:' + task + '\n' in build_raw
    assert '> Task :host:assembleDebug UP-TO-DATE\n' in build_raw
    assert ':host:assembleDebug' in build_meta['command'] and ':host:assembleDebugAndroidTest' in build_meta['command']
    source_path = home / (_BUILD + '-inputs.json')
    source = api.load(source_path)
    inputs = {entry['path']: entry for entry in source['files']}
    assert source['label'] == _BUILD and len(inputs) == len(source['files']) == 25
    manifest_path = home / 'manifest.json'
    manifest = api.load(manifest_path)
    assert manifest['latestBuild'] == _BUILD and manifest['latestDevice'] == _DEVICE
    assert manifest['tests'] == manifest['oraclesReached'] == 6 and manifest['sourceInputs'] == 25
    assert manifest['original113']['tests'] == 4 and manifest['original113']['passed'] == 3
    assert manifest['original113']['rootCause'] == 'unresolved'
    bundle = next(entry for entry in manifest['listedSourceBundles'] if entry['buildLabel'] == _BUILD)
    bundle_path = api.R / bundle['path']
    content = old._binary(api, bundle_path, bundle['sha256'])
    assert len(content) == bundle['bytes'] and bundle['listedFiles'] == 25
    test_key = api.rel(home / 'harness/host/src/androidTest/kotlin/voice/features/review/Shui03DialogDeviceTest.kt')
    copy_key = api.rel(home / 'harness/host/src/generated/kotlin/voice/features/review/AskForReviewDialog.kt')
    with zipfile.ZipFile(bundle_path) as archive:
        assert len(archive.namelist()) == 26 and set(archive.namelist()) == set(inputs) | {'inputs.json'}
        assert hashlib.sha256(archive.read('inputs.json')).hexdigest() == api.INPUTS[api.rel(source_path)]['sha256']
        for name, entry in inputs.items():
            data = archive.read(name)
            assert len(data) == entry['bytes'] and hashlib.sha256(data).hexdigest() == entry['sha256']
        assert archive.read(old._PRODUCTION) == archive.read(copy_key)
        assert inputs[old._PRODUCTION]['sha256'] == inputs[copy_key]['sha256'] == old._DIALOG_SHA
        test_bytes = archive.read(test_key)
        for script in ('capture_revision_v3.py', 'run_verified_device_v3.py'):
            text = archive.read(api.rel(home / script)).decode('utf-8')
            if script.startswith('capture_'):
                assert "'added'" in text and "'removed'" in text
            else:
                assert 'EXPECTED_TESTS = 6' in text
    snapshot_path = home / 'Shui03DialogDeviceTest-116.kt'
    assert old._binary(api, snapshot_path, inputs[test_key]['sha256']) == test_bytes
    test_source = test_bytes.decode('utf-8')
    assert set(re.findall(r'@Test\s+fun (\w+)\(\): Unit', test_source)) == set(expected_oracles)
    action_method = _method(test_source, _ACTION)
    assert action_method.count('.performSemanticsAction(SemanticsActions.OnClick) { action -> check(action()) }') == 2
    assert 'performClick' not in action_method and 'performTouchInput' not in action_method
    assert 'option.assertIsSelected()' in action_method and 'assertEquals(2, submitted)' in action_method
    previous_source_path = home / 'Shui03DialogDeviceTest-114.kt'
    previous_inputs = {entry['path']: entry for entry in api.load(home / 'round8-shui03-build-114-inputs.json')['files']}
    previous_source = old._binary(api, previous_source_path, previous_inputs[test_key]['sha256']).decode('utf-8')
    assert all(_method(previous_source, name) == _method(test_source, name) for name in old._ORACLES)
    checks, check_paths = {}, []
    for phase in ('after-build', 'before-device', 'after-device'):
        path = home / (_BUILD + '-' + phase + '-verification.json')
        checks[phase] = api.load(path)
        _verify(checks[phase], phase)
        check_paths.append(api.rel(path))
    assert datetime.fromisoformat(source['capturedAt']) <= datetime.fromisoformat(build_meta['startedAt']) <= datetime.fromisoformat(build_meta['finishedAt']) <= _verify(checks['after-build'], 'after-build')
    build_note = 'Round8 #116隔离真实Play对话框承载构建exit0；app UP-TO-DATE且仍为c532cc7c，测试APK更新为2ac04df7。25列举输入ZIP逐成员字节/hash匹配，after-build/before-device/after-device均无changed/added/removed；构建不计设备业务PASS。'
    build_evidence = [api.rel(build_path), api.rel(log_path), api.rel(source_path), api.rel(bundle_path),
                      api.rel(manifest_path), api.rel(snapshot_path), api.rel(previous_source_path)] + check_paths
    build = {'label': _BUILD, 'review': api.REVIEW, 'round': 8, 'kind': 'build_or_task_prerequisite',
             'exitCode': 0, 'businessTestsExecuted': 0, 'junitRead': False, 'listedInputCount': 25,
             'sourceInputs': api.rel(source_path), 'sourceVerification': checks,
             'sourceArchive': api.rel(bundle_path), 'sourceArchiveSha256': bundle['sha256'],
             'sourceArchiveFiles': 25, 'sourceArchiveMembers': 26, 'embeddedInputManifest': 'inputs.json',
             'sourceArchiveScope': bundle['scope'],
             'testSourceSnapshot': api.rel(snapshot_path), 'testSourceSha256': inputs[test_key]['sha256'],
             'originalFiveTestBodiesPreserved': True, 'productionDialogSha256': old._DIALOG_SHA,
             'startedAt': build_meta['startedAt'], 'finishedAt': build_meta['finishedAt'],
             'fullFindingClosed': False, 'detail': build_note, 'evidence': build_evidence}
    previous_members, previous_evidence, previous_summaries = {}, [], {}
    for number, count, passed in ((113, 4, 3), (115, 5, 5)):
        label = f'round8-shui03-device-{number}'
        meta_path = logs / (label + '.json')
        raw_path = logs / (label + '-instrumentation.txt')
        meta, raw = api.load(meta_path), api.text(raw_path).replace('\r', '')
        cases, facts = api.old.parse_device(raw)
        assert facts['completeRun'] and facts['reportedCount'] == len(cases) == count
        assert sum(case['passed'] for case in cases) == passed
        summaries, previous_members, evidence = old._archive(api, base, meta, {case['test']: case for case in cases}, previous_members)
        previous_summaries[number] = summaries
        previous_evidence += [api.rel(meta_path), api.rel(raw_path)] + evidence
    meta_path, raw_path = logs / (_DEVICE + '.json'), logs / (_DEVICE + '-instrumentation.txt')
    meta, raw = api.load(meta_path), api.text(raw_path).replace('\r', '')
    assert meta['label'] == _DEVICE and meta['buildLabel'] == _BUILD and meta['expectedTests'] == 6
    assert meta['passed'] is True and meta['instrumentationPassed'] is True and meta['restorePassed'] is True
    assert meta['restoreFailures'] == [] and 'sourceVerificationFailure' not in meta
    assert meta['verifiedInputCount'] == 25 and meta['productionDialogSha256'] == old._DIALOG_SHA
    assert meta['sourceBeforeDevice'] == checks['before-device'] and meta['sourceAfterDevice'] == checks['after-device']
    assert _verify(checks['after-build'], 'after-build') <= datetime.fromisoformat(meta['startedAt']) <= _verify(checks['before-device'], 'before-device') <= _verify(checks['after-device'], 'after-device') <= datetime.fromisoformat(meta['finishedAt'])
    cases, facts = api.old.parse_device(raw)
    assert facts['completeRun'] and not facts['processCrashed']
    assert facts['selectedCount'] == facts['reportedCount'] == len(cases) == 6
    assert all(case['passed'] and case['class'] == old._CLASS for case in cases)
    assert {case['test'] for case in cases} == set(expected_oracles)
    assert 'OK (6 tests)' in raw and 'FAILURES!!!' not in raw
    for case in cases:
        case['classification'] = 'passed'
    evidence = [api.rel(meta_path), api.rel(raw_path)] + build_evidence + previous_evidence
    products = old._installed(api, base, meta, raw, evidence)
    assert products[old._PACKAGE]['sha256'] == 'c532cc7c52866bc710c0cb00174bb182ac50cc6d96bc6845beb2bd1d40131725'
    assert products[old._PACKAGE + '.test']['sha256'] == '2ac04df71d876f8fbe78e479fde373d134cc0cc0acecec0f6d1839b99678a4da'
    summaries, archived_members, archive_evidence = old._archive(api, base, meta, {case['test']: case for case in cases}, previous_members, expected_oracles=expected_oracles)
    assert len(summaries) == 6 and len(archived_members) == len(previous_members) + 6
    assert len({row['uuid'] for row in summaries}) == 6
    action_record = next(record for record in meta['cases'].values() if record['testName'] == _ACTION)
    stages = {row['event']: row['detail'] for row in action_record['events']}
    old._semantics(stages['before-accessibility-action'], 5)
    old._semantics(stages['after-accessibility-action'], 2)
    assert stages['oracles-reached'] == _ACTION_ORACLE
    evidence += archive_evidence
    review_path, receipt_path = logs / (_DEVICE + '-evidence-review.json'), logs / (_DEVICE + '-executor-result.json')
    independent, receipt = api.load(review_path), api.load(receipt_path)
    assert independent['label'] == _DEVICE and independent['passed'] is True
    assert independent['tests'] == independent['oraclesReached'] == 6
    assert independent['freshUuids'] and independent['freshEvidenceMembers'] and independent['restoredNormal98']
    assert independent['previous113Tests'] == 4 and independent['previous113OraclesReached'] == 3
    assert independent['previous113FailureRootCauseConfirmed'] is False
    assert independent['sourceInputs'] == 25 and independent['productionDialogUnchangedFrom112']
    assert independent['rawSha256'] == api.INPUTS[api.rel(raw_path)]['sha256']
    for label, field in ((_DEVICE, 'tarSha256'), ('round8-shui03-device-115', 'previous115TarSha256'), ('round8-shui03-device-113', 'previous113TarSha256')):
        assert independent[field] == api.INPUTS[api.rel(base / (label + '-device-evidence.tar'))]['sha256']
    indexed = {row['uuid']: row for row in summaries}
    assert len(independent['facts']) == len(indexed) == 6
    for fact in independent['facts']:
        actual = indexed[fact['uuid']]
        assert (fact['testName'], fact['member'], fact['memberSha256'], fact['pid'], fact['oracles']) == (actual['test'], actual['member'], actual['sha256'], actual['pid'], actual['oracles'][0])
    aliases = independent['canonicalFilesCheck']
    assert aliases['exitCode'] == aliases['identityExitCode'] == 0 and aliases['sameDeviceAndInode']
    assert aliases['stderr'] == aliases['identityStderr'] == ''
    identities = aliases['identityStdout'].splitlines()
    assert len(identities) == 2 and identities[0] == identities[1] and re.fullmatch(r'\d+:\d+', identities[0])
    assert manifest['artifacts'] == meta['artifacts'] and manifest['sourceAfterDevice'] == checks['after-device']
    assert manifest['deviceEvidenceTarSha256'] == independent['tarSha256']
    assert manifest['restoredNormal98'] and manifest['restoredRunner'] == meta['restoredRunner']
    assert manifest['explicitOnClickActionVerified'] and manifest['touchEventsInjectedInExplicitActionMethod'] is False
    assert receipt['recordKind'] == 'lead_observation_of_executor_completion'
    assert receipt['device']['runRecord'] == api.rel(meta_path) and receipt['device']['rawRunner'] == api.rel(raw_path)
    for key, label in (('build', _BUILD), ('device', _DEVICE)):
        assert receipt[key]['label'] == label and receipt[key]['status'] == 'completed' and receipt[key]['exitCode'] == 0
    reviewer = receipt['independentEvidenceReview']
    assert reviewer['status'] == 'completed' and reviewer['exitCode'] == 0 and reviewer['record'] == api.rel(review_path)
    api.text(api.R / reviewer['script'])
    evidence += [api.rel(review_path), api.rel(receipt_path), reviewer['script']]
    build['executorCompletionObservation'] = receipt['build']
    api.add(build['evidence'], api.rel(receipt_path))
    device_note = 'Round8 #117真实Play评分Composable设备fresh6/6、6新UUID及6个oracles通过；保留#115原五例，新增显式performSemanticsAction(SemanticsActions.OnClick)选择2星及提交，方法不注入触摸，点击后selectedOnly=2且callback submitted=2。#116生产对话框/app APK未变，仅测试APK更新。25输入三阶段changed/added/removed均空，签名/安装hash/DEX与正常#98 app/test恢复hash及VoiceJUnitRunner核验通过。#113原索引点击提交expected2/actual5失败及根因未决保留，不能据此追认为夹具错误；只覆盖隔离设备真实Play Composable组件，完整App/TalkBack/Google Play API仍待。'
    device = {'label': _DEVICE, 'review': api.REVIEW, 'round': 8, 'kind': 'device_component', **facts,
              'passed': True, 'passedCount': 6, 'cases': cases, 'artifactBatch': _BUILD, 'installedApks': products,
              'startedAt': meta['startedAt'], 'finishedAt': meta['finishedAt'], 'sourceVerification': checks,
              'listedInputCount': 25, 'sourceSetAdditionRemovalVerified': True,
              'independentRunIds': 6, 'reviewedCaseSummaries': summaries, 'historical113And115MembersPreserved': True,
              'originalFiveTestBodiesPreserved': True, 'explicitSemanticsOnClickValidated': True,
              'touchEventsInjectedInExplicitActionMethod': False, 'selectedOnly': 2, 'submitted': 2,
              'productionDialogUnchanged': True, 'productionDialogSha256': old._DIALOG_SHA,
              'restorePassed': True, 'restoredRunner': meta['restoredRunner'], 'canonicalFilesCheck': aliases,
              'executorCompletionObservation': receipt['device'],
              'executorReceiptKind': 'lead_observation_not_new_execution_or_automatic_child_receipt',
              'independentEvidenceReview': api.rel(review_path), 'original113FailureRootCause': 'unresolved',
              'scope': 'real_play_composable_isolated_device_component', 'fullFindingClosed': False,
              'fullUiValidated': False, 'talkBackValidated': False, 'googlePlayApiValidated': False,
              'limits': list(old._LIMITS), 'detail': device_note, 'evidence': list(dict.fromkeys(evidence))}
    review = model.setdefault('round8Review', {})
    for run, device_run in ((build, False), (device, True)):
        old._upsert(api.BATCHES, run)
        old._upsert(review.setdefault('shui03ExplicitAction116Through117History', []), run)
        api.add(review.setdefault('regressionBatches', []), run['label'])
        api.attach(items['SHUI-03'], {key: value for key, value in run.items() if key != 'evidence'}, run['evidence'], device_run)
    item = items['SHUI-03']
    status = 'fixed_device_component_regression_passed_additional_checks_pending'
    if item['status'] != status:
        api.add(item.setdefault('reviewHistory', []), {'review': api.REVIEW, 'changes': {'status': {'before': item['status'], 'after': status}}})
        item['status'] = status
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    if device_note not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + device_note).strip()
    assessment.update(review=api.REVIEW, completedWithinReportedScope=True, fullFindingClosed=False,
                      scope=device['scope'], explicitSemanticsOnClickValidated=True,
                      fullUiValidated=False, talkBackValidated=False, googlePlayApiValidated=False,
                      original113FailureRootCause='unresolved')
    for limit in old._LIMITS:
        api.add(item.setdefault('limits', []), limit)
    assert old._ORACLES == original_oracles
    assert all(value == before[key] for key, value in items.items() if key != 'SHUI-03')
    assert all(value in item.get(field, []) for field in ('automatedRuns', 'deviceRuns', 'automatedEvidence', 'deviceEvidence', 'limits') for value in before['SHUI-03'].get(field, []))
    return [build_note, device_note]
