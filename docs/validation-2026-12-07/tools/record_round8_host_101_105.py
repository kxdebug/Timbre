"""Register archived Round8 CoverExtractor host windows #101–105; no execution."""
from copy import deepcopy
from datetime import datetime, timedelta
import hashlib
from zipfile import ZipFile


_PRODUCTION = 'core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt'
_TEST = 'core/scanner/src/test/kotlin/voice/core/scanner/CoverExtractorCancellationRegressionTest.kt'
_SUITE = 'voice.core.scanner.CoverExtractorCancellationRegressionTest'
_CANCEL = 'cancellingPendingMetadataReleasesSourceAndPeriodBeforePreparationCompletes'
_SUCCESS = 'control_successfulMetadataWithoutArtworkReleasesSourceAndPeriod'
_FAILURE = 'control_explicitPreparationFailureReleasesSourceAndPeriod'
_BASELINE_SHA256 = 'ababfb24540dda3923e29811fc6fd0fc691f38fb1991c714d9abfd569d9d376b'
_BEFORE_SHA256 = '53100fd61a4a203eecb33eea568e3339868a57c13edf229fef1ecd538a863541'


def _upsert(records, record, keys=('review', 'label')):
    matches = [index for index, old in enumerate(records)
               if all(old.get(key) == record[key] for key in keys)]
    if matches:
        records[matches[0]] = deepcopy(record)
        for index in reversed(matches[1:]):
            del records[index]
    else:
        records.append(deepcopy(record))


def register(api, model, items) -> list[str]:
    R = api.R
    B = R / '.device-validation/review-fixes-20261207'
    L = B / 'logs'
    before_items = deepcopy(items)
    labels = {
        101: 'round8-cover-cancel-before-101',
        102: 'round8-cover-cancel-before-102',
        103: 'round8-cover-cancel-before-103',
        104: 'round8-cover-cancel-fixed-104',
        105: 'round8-scanner-host-105',
    }
    expected = {101: (0, 0, 0, 1), 102: (3, 2, 1, 1), 103: (3, 1, 1, 1),
                104: (3, 0, 1, 0), 105: (139, 0, 27, 0)}
    notes = {
        101: 'Round8 #101测试编译因CoverExtractorCancellationRegressionTest第77行Context/Application类型不匹配失败，业务执行0、junitRead=false；不读取旧XML，不产生取消业务结论。',
        102: 'Round8 #102 fresh3项=1PASS/2FAIL：取消在prepare放行前未释放source/period为业务红；明确失败控制的另一红是异常包装后直接对象身份断言夹具问题，成功控制通过。保留两种失败，不将其合并为两个业务缺陷。',
        103: 'Round8 #103修正异常cause链身份夹具后fresh3项=2PASS/1取消业务FAIL，成功及明确失败控制均通过；取消后的finally兜底放行prepare才完成释放，清理stdout不代表取消oracle通过。',
        104: 'Round8 #104 use包裹真实Media3 retriever的retrieveTrackGroups().await后，同一测试源码fresh3/3宿主PASS；取消例preparedCallbacks=0即释放period/source各1次且workerStopped=true，成功及明确失败控制也通过。保留#101编译失败及#102/#103历史红。',
        105: 'Round8 #105 scanner完整模块fresh139/139宿主PASS、27个fresh suite，包含取消目标与两个控制；不是voiceUnitTest全绿，CLOUD-02现有失败及原94项状态保持。',
    }
    report_path = R / 'docs/validation-2026-12-07/parts/cover-extractor-owner-review.md'
    report = api.text(report_path)
    assert _BASELINE_SHA256 in report and _BEFORE_SHA256 in report
    baseline_path = R / 'docs/validation-2026-12-07/baseline-source.json'
    baseline = {entry['path']: entry for entry in api.load(baseline_path)['files']}
    archive_path = B / 'workspace-baseline.zip'
    archive_bytes = archive_path.read_bytes()
    archive_sha256 = hashlib.sha256(archive_bytes).hexdigest()
    api.INPUTS[api.rel(archive_path)] = {
        'path': api.rel(archive_path), 'bytes': len(archive_bytes), 'sha256': archive_sha256,
    }
    with ZipFile(archive_path) as archive:
        initial_bytes = archive.read(_PRODUCTION)
    assert hashlib.sha256(initial_bytes).hexdigest() == baseline[_PRODUCTION]['sha256'] == _BASELINE_SHA256
    assert len(initial_bytes) == baseline[_PRODUCTION]['bytes']
    initial_method = initial_bytes.decode('utf-8-sig').split('private suspend fun retrieveMetadata', 1)[1]
    assert '.retrieveTrackGroups()' in initial_method and '.await()' in initial_method
    assert '.use' not in initial_method and '.close(' not in initial_method
    supporting = [api.rel(report_path), api.rel(baseline_path), api.rel(archive_path)]
    runs, manifests, cover_cases = {}, {}, {}
    for number, label in labels.items():
        meta_path, log_path = L / (label + '.json'), L / (label + '.log')
        inputs_path = B / (label + '-source-inputs.json')
        verify_path = B / (label + '-source-verification.json')
        meta, raw = api.load(meta_path), api.text(log_path)
        inputs, verification = api.load(inputs_path), api.load(verify_path)
        manifest = {entry['path']: entry for entry in inputs['files']}
        manifests[number] = manifest
        assert len(manifest) == len(inputs['files']) == verification['checkedFiles'] == 1136
        assert verification['passed'] is True and verification['sourceInputs'] == api.rel(inputs_path)
        assert all(verification[key] == [] for key in ('changed', 'added', 'removed'))
        start, finish = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
        captured, verified = datetime.fromisoformat(inputs['capturedAt']), datetime.fromisoformat(verification['verifiedAt'])
        assert captured <= start <= finish <= verified
        assert meta['log'] == api.rel(log_path) and ':core:scanner:testDebugUnitTest' in meta['command']
        assert ('--tests' in meta['command']) == (number != 105)
        if number != 105:
            assert _SUITE in meta['command']
        tests, failures, suites, exit_code = expected[number]
        assert meta['exitCode'] == exit_code
        assert ('BUILD FAILED' if exit_code else 'BUILD SUCCESSFUL') in raw
        evidence = [api.rel(meta_path), api.rel(log_path), api.rel(inputs_path), api.rel(verify_path)]
        if number == 101:
            assert '> Task :core:scanner:compileDebugUnitTestKotlin FAILED\n' in raw
            assert "CoverExtractorCancellationRegressionTest.kt:77:57 Argument type mismatch: actual type is 'Context!', but 'Application' was expected." in raw
            assert '> Task :core:scanner:testDebugUnitTest\n' not in raw
            assert not (L / (label + '-junit/summary.json')).exists()
            run = {'label': label, 'review': api.REVIEW, 'kind': 'build_or_task_prerequisite',
                   'totals': {'tests': 0, 'failures': 0, 'errors': 0, 'skipped': 0},
                   'exitCode': exit_code, 'cases': [], 'evidence': evidence,
                   'sourceVerification': verification, 'classification': 'compile_failed_no_fresh_tests',
                   'junitRead': False, 'freshSuitesOnly': True, 'freshXmlVerified': []}
        else:
            assert '> Task :core:scanner:testDebugUnitTest\n' in raw
            summary_path = L / (label + '-junit/summary.json')
            summary = api.load(summary_path)
            assert summary['label'] == label
            run = api.jvm(summary_path)
            assert run['totals'] == {'tests': tests, 'failures': failures, 'errors': 0, 'skipped': 0}
            assert len(run['cases']) == tests and run['exitCode'] == exit_code
            assert run['sourceVerification'] == verification
            assert len(summary['suites']) == suites
            xml_facts = []
            for suite in summary['suites']:
                assert suite.get('executedWithinRunWindow') is not False
                assert suite['module'] == 'core/scanner'
                path = R / suite['xml']
                root = api.ET.fromstring(api.text(path))
                stamp = root.attrib['timestamp']
                suite_start = datetime.fromisoformat(stamp.replace('Z', '+00:00'))
                assert stamp == suite['timestamp'] and start <= suite_start <= finish
                assert suite_start + timedelta(seconds=float(root.attrib['time'])) <= finish
                assert root.attrib['name'] == suite['suite']
                for key in ('tests', 'failures', 'errors'):
                    assert int(root.attrib[key]) == suite[key]
                xml_facts.append({'path': suite['xml'], 'sha256': api.INPUTS[api.rel(path)]['sha256'],
                                  'timestamp': stamp, 'durationSeconds': root.attrib['time']})
                api.add(evidence, suite['xml'])
            selected = [case for case in run['cases'] if case['class'] == _SUITE]
            assert len(selected) == 3 and {case['name'] for case in selected} == {_CANCEL, _SUCCESS, _FAILURE}
            cover_cases[number] = selected
            failed = {case['name']: case for case in selected if not case['passed']}
            assert set(failed) == ({_CANCEL, _FAILURE} if number == 102 else {_CANCEL} if number == 103 else set())
            if number in (102, 103):
                assert 'Cancellation must release resources before preparation is allowed to finish' in failed[_CANCEL]['failure']
                failed[_CANCEL]['classification'] = 'business_assertion_failed'
            if number == 102:
                assert 'The injected failure must reach the caller expected same:' in failed[_FAILURE]['failure']
                failed[_FAILURE]['classification'] = 'fixture_exception_cause_chain_identity_mismatch'
                assert '3 tests completed, 2 failed' in raw
            if number == 103:
                assert '3 tests completed, 1 failed' in raw
            cover_root = api.ET.fromstring(api.text(R / selected[0]['xml']))
            stdout = cover_root.findtext('system-out', '')
            for outcome, callbacks in (('CANCEL', int(number in (102, 103))), ('SUCCESS', 1), ('FAILURE', 0)):
                assert ('cover-retriever cleanup; outcome=' + outcome + '; periodReleases=1; sourceReleases=1; preparedCallbacks='
                        + str(callbacks) + '; workerStopped=true') in stdout
            run.update(junitRead=True, freshSuitesOnly=True, freshXmlVerified=xml_facts,
                       coverCancellationTests=3, coverCleanupStdout=stdout,
                       cleanupAfterFailedOracleIsNotPass=number in (102, 103),
                       classification=('host_cancel_business_and_fixture_failure' if number == 102 else
                                       'host_cancel_business_failure' if number == 103 else
                                       'focused_host_cancel_regression_passed' if number == 104 else
                                       'scanner_module_host_regression_passed'))
        for path in evidence + supporting:
            api.add(run['evidence'], path)
        run.update(round=8, sourceInputCount=1136, sourceInputs=api.rel(inputs_path),
                   sourceCapturedAt=inputs['capturedAt'], startedAt=meta['startedAt'], finishedAt=meta['finishedAt'],
                   sourceVerifiedAt=verification['verifiedAt'], sourceTimeOrderVerified=True,
                   freshSuites=suites, freshTestsExecuted=tests, passedCount=tests - failures,
                   deviceBusinessTestsExecuted=0, deviceValidated=False, fullUiValidated=False,
                   fullFindingClosed=False, fullUnitPassed=False, original94StatusesChanged=False,
                   scope='host_component_only', detail=notes[number] +
                   ' 每批1136输入事前捕获、事后verify无changed/added/removed；fresh XML起止均核验在运行窗口内，非设备或完整扫描/UI验收。')
        runs[number] = run
        _upsert(api.BATCHES, run)
    assert all(manifests[number][_PRODUCTION]['sha256'] == _BEFORE_SHA256 for number in (101, 102, 103))
    assert manifests[103][_TEST] == manifests[104][_TEST] == manifests[105][_TEST]
    assert manifests[104][_PRODUCTION] == manifests[105][_PRODUCTION]
    assert manifests[104][_PRODUCTION]['sha256'] != _BEFORE_SHA256
    origin = {'classification': 'pre_existing_initial_workspace_baseline_not_separate_original94_finding',
              'introducedInThisRound': False, 'separatelyListedInOriginal94': False,
              'productionPath': _PRODUCTION, 'testPath': _TEST,
              'initialSourceSha256': _BASELINE_SHA256, 'beforeFixSha256': _BEFORE_SHA256,
              'afterFixSha256': manifests[104][_PRODUCTION]['sha256'],
              'baselineArchive': api.rel(archive_path), 'baselineArchiveSha256': archive_sha256,
              'baselineManifest': api.rel(baseline_path), 'report': api.rel(report_path),
              'initialArchiveMemberHashVerified': True, 'sameTestSource103Through105': True}
    history = model.setdefault('round8Review', {})
    for number, run in runs.items():
        run['sourceOrigin'] = deepcopy(origin)
        _upsert(api.BATCHES, run)
        _upsert(history.setdefault('coverExtractorCancellation101Through105History', []), run)
        api.add(history.setdefault('regressionBatches', []), run['label'])
    window_evidence = list(supporting)
    for run in runs.values():
        for path in run['evidence']:
            api.add(window_evidence, path)
    window = {
        'id': 'cover-extractor-pending-metadata-cancellation', 'round': 8,
        'batch': labels[103], 'beforeBatches': [labels[102], labels[103]],
        'compileFailedBatch': labels[101], 'afterBatch': labels[104], 'moduleRegressionBatch': labels[105],
        'relatedBatches': list(labels.values()), 'status': 'fixed_focused_host_passed_device_pending',
        'scope': 'host_component_only', 'sourceOrigin': origin, 'evidence': window_evidence,
        'deviceValidated': False, 'fullUiValidated': False, 'fullScannerValidated': False,
        'fullFindingClosed': False, 'original94StatusesChanged': False,
        'detail': 'CoverExtractor等待非Matroska Media3 metadata时的取消释放缺口属于初始工作区基线已有，原94项未单列，不是本轮引入。use修复已有#103→#104同测试源码宿主红绿，#105扫描模块139/139、27fresh suite通过；成功/明确失败路径原已有自动释放，不能泛称所有提取泄漏。',
        'currentAssessment': notes[104] + ' ' + notes[105],
        'limits': ['仅真实Media3 retriever/worker配合受控MediaSource/MediaPeriod的宿主窗口。',
                   '不是设备、完整扫描/UI或阻塞I/O硬释放时限证明。',
                   'SCN12的.mka设备用例走Matroska分支，不能证明本路径；#98已安装APK不包含本次use修复。',
                   '保留CLOUD-02现有失败及原94项全部状态、历史失败和限制。'],
    }
    _upsert(history.setdefault('additionalWindows', []), window, ('id',))
    assert items == before_items
    return [runs[number]['detail'] for number in labels]
