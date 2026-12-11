"""Register only archived Round8 #67–72 evidence; the lead owns recorder apply."""
from __future__ import annotations

from collections import Counter
from datetime import datetime, timedelta
import hashlib
import json
import re
import tarfile
import zipfile


def _binary(api, path, expected):
    data = path.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    assert digest == expected, api.rel(path)
    api.INPUTS[api.rel(path)] = {'path': api.rel(path), 'bytes': len(data), 'sha256': digest}
    return data


def _source_verification(api, base, label, count):
    path = base / (label + '-source-verification.json')
    verification = api.load(path)
    inputs_path = api.R / verification['sourceInputs']
    inputs = api.load(inputs_path)
    assert inputs_path == base / (label + '-source-inputs.json')
    assert verification['passed'] and verification['checkedFiles'] == count
    assert all(verification[key] == [] for key in ('changed', 'added', 'removed'))
    assert len(inputs['files']) == len({row['path'] for row in inputs['files']}) == count
    return verification, inputs, [api.rel(path), api.rel(inputs_path)]


def _device_artifacts(api, base, logs):
    path = base / 'round8-validation-66-artifacts.json'
    manifest = api.load(path)
    verification, _, evidence = _source_verification(api, base, 'round8-validation-build-66', 1114)
    meta = api.load(api.R / manifest['buildMetadata'])
    raw_path = logs / 'round8-validation-build-66.log'
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in api.text(raw_path)
    install_path = logs / 'round8-validation-66-install.json'
    install = api.load(install_path)
    assert install['passed'] and all(row['exitCode'] == 0 for row in install['commands'])
    evidence += [api.rel(path), manifest['buildMetadata'], api.rel(raw_path), api.rel(install_path)]
    archive_path = api.R / manifest['sourceArchive']
    _binary(api, archive_path, manifest['sourceArchiveSha256'])
    evidence.append(api.rel(archive_path))
    sources = {}
    with zipfile.ZipFile(archive_path) as archive:
        for row in manifest['files']:
            data = archive.read(row['path'])
            assert len(data) == row['bytes'] and hashlib.sha256(data).hexdigest() == row['sha256']
            if row['path'].endswith(('BookshelfDeletionLifecycleDeviceTest.kt', 'BookshelfDeletionRegressionDeviceTest.kt', 'ScannerOrderingRegressionDeviceTest.kt')):
                sources[row['path'].rsplit('/', 1)[-1]] = data.decode('utf-8-sig')
    assert sources['BookshelfDeletionLifecycleDeviceTest.kt'].count('@Test') == 15
    saf = sources['BookshelfDeletionRegressionDeviceTest.kt']
    assert 'assertSafDeletion(slow = false)\n    assertSafDeletion(slow = true)' in saf
    scanner = sources['ScannerOrderingRegressionDeviceTest.kt']
    assert all(value in scanner for value in ('"ChapterParser", ChapterRepoImpl(db.chapterDao())', 'published chapter must already be in Room', 'persisted chapter after reopen'))
    artifacts = {row['package']: row for row in manifest['artifacts']}
    expected = {
        'app.timbre.audiobook.validation': '9c7c3968d099dd19ecdfd3fdc71fa08fbf92d5c9521b4b3ee05aff4351281c61',
        'app.timbre.audiobook.validation.test': '90d049cd87c3d6dec1e50e56fbf3a2f4611281c28da46853c2781c6ad2f35b30',
    }
    assert set(artifacts) == set(expected)
    installed = {row['package']: row for row in install['artifacts']}
    for package, row in artifacts.items():
        assert row['sha256'] == expected[package]
        _binary(api, api.R / row['path'], row['sha256'])
        assert installed[package]['sha256'] == installed[package]['installedSha256'] == row['sha256']
        assert installed[package]['path'] == row['path']
        assert "package: name='" + package + "'" in api.text(api.R / row['badging'])
        evidence += [row['path'], row['badging']]
    return artifacts, verification, evidence


def _reviewed_archive(api, base, manifest_name, rows, meta):
    path = base / manifest_name
    manifest = api.load(path)
    archive_path = api.R / manifest['archive']
    _binary(api, archive_path, manifest['sha256'])
    assert manifest['exitCode'] == 0 and not manifest['stderr']
    assert archive_path.stat().st_size == manifest['bytes']
    listed = {row['name']: row for row in manifest['entries']}
    names = set()
    with tarfile.open(archive_path) as archive:
        members = {member.name: member for member in archive.getmembers()}
        assert set(listed) == set(members)
        for row in rows:
            member = members[row['member']]
            assert listed[member.name]['regularFile'] and member.isfile()
            assert member.size == listed[member.name]['bytes']
            # Device tar mtimes and host runner timestamps are separate clocks.
            data = archive.extractfile(member).read()
            assert hashlib.sha256(data).hexdigest() == row['sha256']
            if 'value' in row:
                assert json.loads(data) == row['value']
            else:
                assert data.decode('utf-8') == row['text']
            names.add(member.name)
    assert len(names) == len(rows)
    return [api.rel(path), api.rel(archive_path)], set(listed)


def _host(api, base, logs, label, count, inputs, task):
    run = api.jvm(logs / (label + '-junit/summary.json'))
    assert run['totals'] == {'tests': count, 'failures': 0, 'errors': 0, 'skipped': 0}
    assert len(run['cases']) == count and all(case['passed'] for case in run['cases'])
    assert run['exitCode'] == 0
    verification, sources, evidence = _source_verification(api, base, label, inputs)
    assert run['sourceVerification'] == verification
    meta = api.load(logs / (label + '.json'))
    raw = api.text(logs / (label + '.log'))
    assert '> Task :' + task + '\n' in raw and 'BUILD SUCCESSFUL' in raw
    for xml in dict.fromkeys(case['xml'] for case in run['cases']):
        root = api.ET.fromstring(api.text(api.R / xml))
        stamp = datetime.fromisoformat(root.attrib['timestamp'].replace('Z', '+00:00'))
        start, finish = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
        assert start <= stamp <= stamp + timedelta(seconds=float(root.attrib['time'])) <= finish
        api.add(run['evidence'], xml)
    for path in evidence:
        api.add(run['evidence'], path)
    run.update(round=8, xmlWithinOwnRunWindow=True, fullFindingClosed=False)
    return run, sources, raw


def register(api, model, items) -> list[str]:
    base = api.R / '.device-validation/review-fixes-20261207'
    logs = base / 'logs'
    review = model.setdefault('round8Review', {})
    descriptions = {
        67: 'Round8 #67 MuMu生命周期helper 15/15通过，仅验证helper释放/超时/错误合同，不是15个BSH业务；独立登记，不升级原94项。',
        68: 'Round8 #68绑定#66归档APK，真实DeleteBookViewModel/SAF provider/Room/Android Main设备组件2/2通过；healthy两次、slow一次，保留三个UUID生命周期报告，各11 Jobs停止后4 release完成。healthy gate/completed同名覆盖仅存末次观察；Shelf/online根保留、control reply边界未验证，不宣称完整UI、实际ANR或任意并发close安全。',
        69: 'Round8 #69生产DI前置编译失败：java.io.tmpdir的String?传给String触发-Werror；业务执行0、junitRead=false，不读取旧XML，后续#71通过不抹除此失败。',
        70: 'Round8 #70绑定#66归档APK，SCN-08真实ChapterParser/provider/Room组件3/3通过（opaque、nested及控制，4份观察）；每次发布先落盘并重开数据库读回。仅MuMu设备组件回归，不是完整应用导航、物理设备或全部扫描链验收，其余检查仍待。',
        71: 'Round8 #71真实Metro AppScope贡献契约测试图同一性宿主1/1通过：生产绑定的library/coordinator/gate、扫描器及删除VM引用同一性；不是直接实例化ProductionAppGraph，不执行设备/真实扫描/恢复，原94项未覆盖范围不升级。',
        72: 'Round8 #72清理回归宿主BackupService55+Client17共72/72通过，并且AndroidTest Kotlin编译成功；1100源码输入changed/added/removed均空，无设备执行，不据编译成功升级原94项。',
    }
    artifacts, verification, build_evidence = _device_artifacts(api, base, logs)
    review_path = logs / 'round8-device-68-70-evidence-review.json'
    checked = api.load(review_path)
    assert checked['passed'] and len(checked['safRecords']) == 9 and len(checked['scannerRecords']) == 4
    runs = {}
    metas = {}
    for number, label, count, cls in (
        (67, 'round8-device-lifecycle-67', 15, 'voice.app.BookshelfDeletionLifecycleDeviceTest'),
        (68, 'round8-device-saf-deletion-68', 2, 'voice.app.BookshelfDeletionRegressionDeviceTest'),
        (70, 'round8-device-scanner-ordering-70', 3, 'voice.app.ScannerOrderingRegressionDeviceTest'),
    ):
        run = api.device(logs / (label + '.txt'))
        meta = api.load(logs / (label + '.json'))
        assert meta['passed'] and not meta['timedOut'] and meta['testsPassed'] == count
        assert run['completeRun'] and run['reportedCount'] == run['passedCount'] == count
        assert len(run['cases']) == count and all(case['passed'] and case['class'] == cls for case in run['cases'])
        assert set(run['installedApks']) == set(artifacts)
        for package, apk in run['installedApks'].items():
            assert apk['sha256'] == artifacts[package]['sha256']
            assert apk['matchingArchivedApks'] == [artifacts[package]['path']]
        assert meta['command'][meta['command'].index('-s') + 1] == '127.0.0.1:7555'
        run.update(round=8, device='MuMu', artifactBatch='round8-validation-build-66', sourceVerification=verification, detail=descriptions[number], fullFindingClosed=False)
        for path in build_evidence:
            api.add(run['evidence'], path)
        runs[number], metas[number] = run, meta
    runs[67].update(kind='device_lifecycle_helper', businessTestsExecuted=0, mappedFindingIds=[])
    assert all(case['test'].startswith('BSH06_') for case in runs[68]['cases'])
    saf_evidence, first_names = _reviewed_archive(api, base, 'round8-device-saf-lifecycle-68-device-evidence.json', checked['safRecords'], metas[68])
    lifecycle = []
    for row in checked['safRecords']:
        value = row['value']
        assert value['id'] == 'BSH-06' and value['runLabel'] == runs[68]['label']
        assert value['packageName'] == 'app.timbre.audiobook.validation'
        if 'lifecycleState' in value:
            lifecycle.append(value)
            assert value['lifecycleState'] == 'Released' and value['unknownOwners'] == value['errors'] == ''
            jobs, releases = value['jobs'].splitlines(), value['releases'].splitlines()
            assert len(jobs) == 11 and all('active=false,' in job and job.endswith('completed=true') for job in jobs)
            assert all('cancelled=true' in job for job in jobs if not job.startswith('measurement: '))
            assert 'measurement: active=false,cancelled=false,completed=true' in jobs
            assert releases == ['room: RELEASED', 'online-http: RELEASED', 'documents: RELEASED', 'remote-root: RELEASED']
            assert value['checks'] == 'remote-isolation: PASSED' and value['shelfCleanup'].startswith('Retained:')
        elif value['scenario'].endswith('-gate'):
            assert value['layer'] == 'real-DeleteBookViewModel-SAF-provider-Room-Android-Main'
            assert value['heartbeatWithinGate'] == value['persistedReadWrite'] == 'true' and value['gateExpired'] == 'false'
        elif value['scenario'].endswith('-completed'):
            assert value['actualDeletes'] == '1' and value['providerDeleted'] == value['registrationRemoved'] == 'true'
            assert value['roomActive'] == value['membershipRemains'] == value['gateExpired'] == 'false'
    assert len(lifecycle) == len({row['scenario'] for row in lifecycle}) == 3
    assert Counter(row['scenario'].split('-lifecycle-')[0] for row in lifecycle) == {'healthy-delete': 2, 'slow-delete': 1}
    runs[68].update(mappedFindingIds=['BSH-06'], lifecycleReports=3, healthyScenarios=2, slowScenarios=1, jobsPerLifecycle=11, releasesPerLifecycle=4, reviewedArtifactMembers=checked['safRecords'])
    scanner_evidence, second_names = _reviewed_archive(api, base, 'round8-device-scanner-ordering-70-device-evidence.json', checked['scannerRecords'], metas[70])
    assert second_names - first_names == {row['member'] for row in checked['scannerRecords']}
    scanner_cases = set()
    for row in checked['scannerRecords']:
        text = row['text']
        case = re.search(r'; case=([^;]+);', text)[1]
        scanner_cases.add(case)
        assert 'expectedIds=[99, 10]' in text and 'publications=[[99], [99, 10], [99, 10]]' in text
        assert 'names=' + ('[Chapter 9, Chapter 1]' if case == 'nested' else '[Chapter 1, Chapter 2]') in text
        assert '; reopenedRows=2;' in text and '; injectedFailures=0' in text
        assert int(re.search(r'openQueries=(\d+)', text)[1]) >= 2
        durations = [int(value.strip()) for value in re.search(r'durations=\[([^]]+)\]', text)[1].split(',')]
        assert len(durations) == 2 and all(value > 0 for value in durations)
    assert scanner_cases == {'opaque', 'nested', 'control-flat', 'control-nested'}
    runs[70].update(mappedFindingIds=['SCN-08'], observations=4, publicationPersistedAndReopened=True, reviewedArtifactMembers=checked['scannerRecords'])
    for number, evidence in ((68, saf_evidence), (70, scanner_evidence)):
        for path in [api.rel(review_path)] + evidence:
            api.add(runs[number]['evidence'], path)
        runs[number]['archiveScope'] = '仅已审查成员；累计tar内其余历史文件不计本批覆盖'
        runs[number]['limits'] = checked['limits']

    label = 'round8-production-di-69'
    meta = api.load(logs / (label + '.json'))
    raw = api.text(logs / (label + '.log'))
    verification, sources69, evidence = _source_verification(api, base, label, 1098)
    assert meta['exitCode'] == 1 and ':app:compileFreeDebugUnitTestKotlin FAILED' in raw
    assert "inferred type is 'String?', but 'String' was expected" in raw and '-Werror' in raw
    assert 'RemoteLibraryMutationProductionGraphIdentityTest.kt:75:30' in raw
    assert '> Task :app:testFreeDebugUnitTest\n' not in raw
    runs[69] = {'label': label, 'review': api.REVIEW, 'round': 8, 'kind': 'build_or_task_prerequisite', 'exitCode': 1, 'classification': 'compile_failed_no_fresh_tests', 'freshTestsExecuted': 0, 'businessTestsExecuted': 0, 'junitRead': False, 'sourceVerification': verification, 'detail': descriptions[69], 'evidence': [api.rel(logs / (label + '.json')), api.rel(logs / (label + '.log'))] + evidence}
    api.BATCHES.append(runs[69])
    runs[71], sources71, _ = _host(api, base, logs, 'round8-production-di-71', 1, 1098, 'app:testFreeDebugUnitTest')
    runs[72], _, raw72 = _host(api, base, logs, 'round8-cleanup-scanner-72', 72, 1100, 'core:webdav:testDebugUnitTest')
    identity = 'app/src/test/kotlin/voice/app/RemoteLibraryMutationProductionGraphIdentityTest.kt'
    source_rows = {row['path']: row for row in sources71['files']}
    source_text = api.text(api.R / identity)
    assert api.INPUTS[identity]['sha256'] == source_rows[identity]['sha256']
    assert next(row['sha256'] for row in sources69['files'] if row['path'] == identity) != source_rows[identity]['sha256']
    assert all(value in source_text for value in ('@DependencyGraph(scope = AppScope::class)', 'createGraphFactory<RemoteLibraryMutationIdentityGraph.Factory>()', 'assertSame(library, coordinator', 'assertSame(graph.mutationGate', 'assertSame(coordinator, field<RemoteLibraryMutationCoordinator>(deletion', 'assertSame(library, field<WebDavLibrary>(scanner'))
    assert 'createGraphFactory<ProductionAppGraph' not in source_text
    assert {case['class'] for case in runs[71]['cases']} == {'voice.app.RemoteLibraryMutationProductionGraphIdentityTest'}
    api.add(runs[71]['evidence'], identity)
    runs[71].update(kind='host_metro_contribution_identity', graph='RemoteLibraryMutationIdentityGraph', directProductionAppGraphInstantiation=False, deviceExecuted=False, mappedFindingIds=[])
    assert Counter(case['class'] for case in runs[72]['cases']) == {'voice.core.webdav.WebDavBackupServiceTest': 55, 'voice.core.webdav.WebDavClientTest': 17}
    assert '> Task :app:compileFreeDebugAndroidTestKotlin\n' in raw72
    runs[72].update(kind='host_cleanup_regression_and_androidtest_compile', androidTestCompilationPassed=True, deviceExecuted=False, mappedFindingIds=[])
    for number in (71, 72):
        runs[number]['detail'] = descriptions[number]
    review['deviceLifecycleHelper67'] = runs[67]
    review['deviceSafDeletion68'] = runs[68]
    review['productionDiCompile69'] = runs[69]
    review['deviceScannerOrdering70'] = runs[70]
    review['productionDiIdentity71'] = runs[71]
    review['cleanupScanner72'] = runs[72]
    for number in (67, 68, 69, 70, 71, 72):
        api.add(review.setdefault('regressionBatches', []), runs[number]['label'])
    for number, finding in ((68, 'BSH-06'), (70, 'SCN-08')):
        run = runs[number]
        api.attach(items[finding], {key: value for key, value in run.items() if key != 'evidence'}, run['evidence'], True)
    assessment = items['BSH-06'].setdefault('currentAssessment', {'review': api.REVIEW, 'detail': ''})
    if descriptions[68] not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + descriptions[68]).strip()
    scanner = items['SCN-08']
    status = 'fixed_device_component_regression_passed_additional_checks_pending'
    if scanner['status'] != status:
        api.add(scanner.setdefault('reviewHistory', []), {'review': api.REVIEW, 'changes': {'status': {'before': scanner['status'], 'after': status}}})
        scanner['status'] = status
    scanner['currentAssessment'] = {'review': api.REVIEW, 'detail': descriptions[70], 'completedWithinReportedScope': True, 'fullFindingClosed': False}
    return list(descriptions.values())
