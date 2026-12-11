"""Register archived Round8 chapter subscription windows #80–83; no execution."""
from copy import deepcopy
from datetime import datetime
import difflib
import hashlib
from zipfile import ZipFile


def _upsert(records, record):
    matches = [i for i, old in enumerate(records) if (old.get('review'), old.get('label')) == (record['review'], record['label'])]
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
    E = L / 'round8-chapter-flow-evidence'
    before_items = deepcopy(items)
    review_path = E / 'review.json'
    review = api.load(review_path)
    assert review['passed'] is True
    supporting = [review_path, E / 'independent-review.md', E / 'review_flow_batches_80_82.py',
                  R / 'docs/validation-2026-12-07/parts/chapter-subscription-window-round8-80-83.md']
    for path in supporting[1:]:
        api.text(path)
    reviewed = {record['label']: record for record in review['runs']}
    labels = {80: 'round8-chapter-flow-before-80', 81: 'round8-chapter-flow-fixed-81',
              82: 'round8-chapter-flow-module-82', 83: 'round8-flow-full-unit-83'}
    expected = {80: (4, 2, 1, 1), 81: (4, 0, 1, 0), 82: (131, 0, 27, 0), 83: (210, 1, 40, 1)}
    runs, manifests, flow_cases = {}, {}, {}
    for number, label in labels.items():
        meta = api.load(L / (label + '.json'))
        raw = api.text(L / (label + '.log'))
        inputs_path = B / (label + '-source-inputs.json')
        inputs = api.load(inputs_path)
        verification = api.load(B / (label + '-source-verification.json'))
        manifests[number] = {entry['path']: entry for entry in inputs['files']}
        assert len(manifests[number]) == len(inputs['files']) == verification['checkedFiles'] == 1119
        assert verification['sourceInputs'] == api.rel(inputs_path) and verification['passed'] is True
        assert all(verification[key] == [] for key in ('changed', 'added', 'removed'))
        start, finish = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
        assert datetime.fromisoformat(inputs['capturedAt']) <= start <= finish <= datetime.fromisoformat(verification['verifiedAt'])
        assert meta['log'] == api.rel(L / (label + '.log'))
        summary_path = L / (label + '-junit/summary.json')
        summary = api.load(summary_path)
        run = api.jvm(summary_path)
        tests, failures, suites, exit_code = expected[number]
        assert run['totals'] == {'tests': tests, 'failures': failures, 'errors': 0, 'skipped': 0}
        assert len(run['cases']) == tests and run['exitCode'] == meta['exitCode'] == exit_code
        assert ('BUILD FAILED' if exit_code else 'BUILD SUCCESSFUL') in raw
        fresh = [suite for suite in summary['suites'] if suite.get('executedWithinRunWindow') is not False]
        assert len(fresh) == suites
        xml_facts = []
        for suite in fresh:
            path = R / suite['xml']
            root = api.ET.fromstring(api.text(path))
            stamp = root.attrib['timestamp']
            assert stamp == suite['timestamp']
            assert start <= datetime.fromisoformat(stamp.replace('Z', '+00:00')) <= finish
            xml_facts.append({'path': suite['xml'], 'sha256': api.INPUTS[api.rel(path)]['sha256'], 'timestamp': stamp})
        run.update(round=8, sourceInputCount=1119, freshSuites=suites, freshXmlVerified=xml_facts,
                   passedCount=sum(case['passed'] for case in run['cases']), deviceBusinessTestsExecuted=0,
                   fullFindingClosed=False, fullUnitPassed=False, junitRead=True)
        api.add(run['evidence'], api.rel(inputs_path))
        for fact in xml_facts:
            api.add(run['evidence'], fact['path'])
        if number < 83:
            assert ':core:data:impl:testDebugUnitTest' in meta['command']
            assert ('--tests' in meta['command']) == (number in (80, 81))
            original = reviewed[label]
            assert original['run'] == meta and original['sourceVerification'] == verification
            assert original['tests'] == tests and original['failures'] == failures
            assert original['freshSuitesVerified'] == suites and original['xml'] == xml_facts
            flow = [case for case in run['cases'] if case['class'].endswith('BookRepositorySubscriptionWindowRegressionTest')]
            flow_cases[number] = flow
            assert len(flow) == original['flowTests'] == (8 if number == 82 else 4)
            flow_root = api.ET.fromstring(api.text(R / flow[0]['xml']))
            stdout = flow_root.findtext('system-out', '')
            assert stdout == original['flowStdout']
            for per_book in ('false', 'true'):
                prefix = 'subscription-window perBook=' + per_book + '; capturedFirst=1000; '
                tail = ('subscriptionsAtWrite=0; subscriptionsAfter=1; observed=[1000]' if number == 80 else
                        'subscriptionsAtWrite=1; subscriptionsAfter=1; observed=[1000, 2000]')
                assert prefix + tail + '; latestGetter=2000; contentUnchanged=true' in stdout
                if number == 82:
                    assert prefix + 'subscriptionsAtWrite=2; subscriptionsAfter=2; observed=[1000, 1000, 2000]; latestGetter=2000; contentUnchanged=true' in stdout
            if number == 80:
                reds = [case for case in flow if not case['passed']]
                assert {case['name'] for case in reds} == {'libraryFlowCannotLoseTheLastChapterUpdateDuringItsInitialAssembly', 'singleBookFlowCannotLoseTheLastChapterUpdateDuringItsInitialAssembly'}
                assert all('expected:<2000> but was:<1000>' in case['failure'] for case in reds)
            run.update(classification='host_chapter_subscription_window_business_failure' if number == 80 else 'host_chapter_subscription_window_regression_passed',
                       chapterFlowTests=len(flow), chapterFlowStdout=stdout, scope='real_room_real_chapter_repo_controlled_host_schedule')
            for path in supporting:
                api.add(run['evidence'], api.rel(path))
        else:
            assert 'voiceUnitTest' in meta['command'] and '--continue' in meta['command']
            assert summary['run'] == meta and summary['freshSuites'] == 40 and summary['otherSuites'] == 213
            assert len(summary['suites']) == 253
            assert '> Task :core:data:impl:testDebugUnitTest UP-TO-DATE\n' in raw
            assert not any('/core/data/impl/' in '/' + fact['path'] for fact in xml_facts)
            failed = [case for case in run['cases'] if not case['passed']]
            assert len(failed) == 1 and failed[0]['class'].endswith('TianyiDriveListingRegressionTest')
            assert failed[0]['name'] == 'shortPageCannotSilentlyCompleteAnAdvertisedLargerListing'
            assert 'expected:<101> but was:<1>' in failed[0]['failure']
            failed[0]['classification'] = 'controlled_protocol_probe_unconfirmed'
            run.update(classification='full_unit_command_failed_cloud_protocol_probe', otherSuitesNotNewPasses=213,
                       dataModuleTask='UP-TO-DATE', dataModuleFreshTests=0, unresolvedProtocolIds=['CLOUD-02'])
        runs[number] = run
    assert {(case['class'], case['name']) for case in flow_cases[80]} == {(case['class'], case['name']) for case in flow_cases[81]}
    production = 'core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt'
    test = 'core/data/impl/src/test/kotlin/voice/core/data/regression/BookRepositorySubscriptionWindowRegressionTest.kt'
    assert manifests[80][test] == manifests[81][test]
    archive_path, diff_path = R / review['sourceArchive'], R / review['productionFixDiff']
    archive_bytes = archive_path.read_bytes()
    archive_hash = hashlib.sha256(archive_bytes).hexdigest()
    api.INPUTS[api.rel(archive_path)] = {'path': api.rel(archive_path), 'bytes': len(archive_bytes), 'sha256': archive_hash}
    assert archive_hash == review['sourceArchiveSha256']
    api.text(diff_path)
    assert api.INPUTS[api.rel(diff_path)]['sha256'] == review['productionFixDiffSha256']
    shared = ['core/data/impl/src/main/kotlin/voice/core/data/repo/ChapterRepoImpl.kt',
              'core/data/impl/src/main/kotlin/voice/core/data/repo/BookContentRepoImpl.kt',
              'core/data/impl/src/test/kotlin/voice/core/data/regression/DataRegressionEnvironment.kt']
    with ZipFile(archive_path) as archive:
        expected_members = {prefix + '/' + path for prefix in ('before80', 'fixed81', 'expanded82') for path in (production, test)} | {'shared/' + path for path in shared}
        assert len(archive.namelist()) == 9 and set(archive.namelist()) == expected_members
        for number, prefix in ((80, 'before80'), (81, 'fixed81'), (82, 'expanded82')):
            for path in (production, test, *shared):
                content = archive.read((prefix if path in (production, test) else 'shared') + '/' + path)
                entry = manifests[number][path]
                assert len(content) == entry['bytes'] and hashlib.sha256(content).hexdigest() == entry['sha256']
        before, after = archive.read('before80/' + production), archive.read('fixed81/' + production)
        assert hashlib.sha256(before).hexdigest() == review['productionBeforeSha256']
        assert hashlib.sha256(after).hexdigest() == review['productionAfterSha256']
        assert manifests[81][production] == manifests[82][production] == manifests[83][production]
        assert manifests[82][test] == manifests[83][test]
        generated_diff = ''.join(difflib.unified_diff(before.decode().splitlines(keepends=True), after.decode().splitlines(keepends=True), fromfile='before80/' + production, tofile='fixed81/' + production))
        assert hashlib.sha256(generated_diff.encode()).hexdigest() == review['productionFixDiffSha256']
        assert manifests[80][test]['sha256'] == review['originalFourCaseTestSha256']
        assert manifests[82][test]['sha256'] == review['expandedEightCaseTestSha256']
    notes = {
        80: 'Round8 #80 真实Room/ChapterRepoImpl宿主确定性窗口4项=2PASS/2FAIL；整库与单书均在初次组装时未订阅章节事件，stdout订阅0→1、observed=[1000]而真实持久值/getter=2000，两健康控制通过。保留原业务红，不外推设备或发生频率。',
        81: 'Round8 #81 同一四项及相同测试源码4/4宿主PASS；两路径stdout订阅1→1、observed=[1000,2000]，生产修复先UNDISPATCHED订阅再初始刷新；只确认受控首次订阅窗口修复，保留#80失败。',
        82: 'Round8 #82 完整数据模块实际fresh131/131PASS、27新suite，窗口回归扩为8项，覆盖内容重建、first()及稳定collector取消/替换后的释放；非跨章节原子快照、组装阻塞时取消或任意异常调度证明，非设备/完整扫描链或完整进程重启。',
        83: 'Round8 #83 voiceUnitTest --continue整体exit1；实际fresh210=209PASS/1FAIL、40新suite，213旧suite不赋新PASS；唯一失败仍CLOUD-02短页协议探针expected101/actual1。数据模块UP-TO-DATE，#82的131项不计本批新执行，不能宣称全量单测全绿。',
    }
    history = model.setdefault('round8Review', {})
    for number, run in runs.items():
        run['detail'] = notes[number] + ' 1119输入事前捕获，fresh XML逐份时间窗核对，verify的changed/added/removed全空；94项状态不升级。'
        if number < 83:
            run.update(sourceArchive=api.rel(archive_path), sourceArchiveSha256=archive_hash, productionFixDiff=api.rel(diff_path),
                       sourceRecoveryMethod=review['sourceRecoveryMethod'], limits=review['limits'])
            for path in (archive_path, diff_path):
                api.add(run['evidence'], api.rel(path))
        _upsert(api.BATCHES, run)
        _upsert(history.setdefault('chapterSubscriptionWindow80Through82History' if number < 83 else 'fullUnit83History', []), run)
    assert items == before_items
    return [runs[number]['detail'] for number in labels]
