"""Register reviewed Round8 #77–79 archives without running builds or devices."""
from __future__ import annotations

from collections import Counter
from datetime import datetime, timedelta
import hashlib
import json
import re
import tarfile
import uuid
import zipfile


PACKAGE = 'app.timbre.audiobook.validation'
ENTITY = 'core/data/impl/src/main/kotlin/voice/core/data/repo/internals/RemoteUrlMigrationIntentEntity.kt'


def _binary(api, path, expected):
    data = path.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    assert digest == expected, api.rel(path)
    api.INPUTS[api.rel(path)] = {'path': api.rel(path), 'bytes': len(data), 'sha256': digest}
    return data


def _verification(api, base, label):
    path = base / (label + '-source-verification.json')
    value = api.load(path)
    inputs_path = api.R / value['sourceInputs']
    inputs = api.load(inputs_path)
    assert inputs_path == base / (label + '-source-inputs.json')
    assert value['passed'] and value['checkedFiles'] == 1118
    assert all(value[key] == [] for key in ('changed', 'added', 'removed'))
    assert len(inputs['files']) == len({row['path'] for row in inputs['files']}) == 1118
    return value, {row['path']: row for row in inputs['files']}, [api.rel(path), api.rel(inputs_path)]


def _build76(api, base, logs):
    path = base / 'round8-validation-76-artifacts.json'
    manifest = api.load(path)
    verification, _, evidence = _verification(api, base, 'round8-validation-build-76')
    meta = api.load(api.R / manifest['buildMetadata'])
    raw_path = logs / 'round8-validation-build-76.log'
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in api.text(raw_path)
    install_path = logs / 'round8-validation-76-install.json'
    install = api.load(install_path)
    assert install['passed'] and all(row['exitCode'] == 0 for row in install['commands'])
    assert install['sourceArchiveSha256'] == manifest['sourceArchiveSha256']
    archive_path = api.R / manifest['sourceArchive']
    _binary(api, archive_path, manifest['sourceArchiveSha256'])
    evidence += [api.rel(path), manifest['buildMetadata'], api.rel(raw_path), api.rel(install_path), api.rel(archive_path)]
    sources = {}
    with zipfile.ZipFile(archive_path) as archive:
        assert len(manifest['files']) == 1120
        for row in manifest['files']:
            data = archive.read(row['path'])
            assert len(data) == row['bytes'] and hashlib.sha256(data).hexdigest() == row['sha256']
            if row['path'].endswith(('ScannerParsingRegressionDeviceTest.kt', 'ScannerIoCancellationRegressionDeviceTest.kt', 'WebDavUiTimingRegressionDeviceTest.kt', 'WebDavUiTimingDeviceFixtures.kt')) or row['path'] == ENTITY:
                sources[row['path'].rsplit('/', 1)[-1]] = data.decode('utf-8-sig')
        asset_path = 'app/src/androidTest/assets/scanner-parsing/chapter_track_id.m4b'
        asset = archive.read(asset_path)
        asset_hash = 'fade9fb238b7b911601ac5a465afdf1beaca845f424aaecae686f32f71f49f08'
        assert len(asset) == 6514367 and hashlib.sha256(asset).hexdigest() == asset_hash
    artifacts = {row['package']: row for row in manifest['artifacts']}
    expected = {PACKAGE: 'a237c52c346db9bae135a3ed43db11ead6ce7e23b7519c334bbbf4fdf126c407', PACKAGE + '.test': '45abf7b8796bf80de1501aae8d331b2160e382bf8c373b9f4b85cc65e94e0f46'}
    installed = {row['package']: row for row in install['artifacts']}
    assert set(artifacts) == set(expected)
    for package, row in artifacts.items():
        assert row['sha256'] == expected[package]
        _binary(api, api.R / row['path'], row['sha256'])
        assert installed[package]['installedSha256'] == installed[package]['sha256'] == row['sha256']
        assert installed[package]['path'] == row['path']
        assert "package: name='" + package + "'" in api.text(api.R / row['badging'])
        evidence += [row['path'], row['badging']]
    with zipfile.ZipFile(api.R / artifacts[PACKAGE + '.test']['path']) as apk:
        assert apk.read('assets/scanner-parsing/chapter_track_id.m4b') == asset
    assert installed[PACKAGE + '.test']['mp4Asset'] == {'bytes': len(asset), 'sha256': asset_hash}
    return artifacts, verification, evidence, sources, manifest


def _source_contracts(sources):
    parsing = sources['ScannerParsingRegressionDeviceTest.kt']
    assert parsing.count('@Test') == 5
    assert all(value in parsing for value in ('Mp4BoxParser', 'ChapterTrackProcessor', 'assertEquals(108, marks.size)', 'assertEquals(7, requireNotNull(output.chapterTrackId))', '"ID oracle cannot use chpl fallback"', 'val title = "a".repeat(40_000)', 'maxRead = 1'))
    io = sources['ScannerIoCancellationRegressionDeviceTest.kt']
    assert io.count('@Test') == 3 and 'withScannerIoSlot' in io and 'runTest(timeout = 10.seconds)' in io
    assert all(value in io for value in ('listOf(1, 0, 1, 7)', 'listOf(6, 0, 6, 7)', 'pending.cancelAndJoin()', 'holder.cancelAndJoin()'))
    ui = sources['WebDavUiTimingRegressionDeviceTest.kt']
    assert ui.count('@Test') == 10 and 'createComposeRule()' in ui and 'repeat(4) { click() }' in ui
    connection = ui.split('private fun assertOldConnectionIgnored(', 1)[1].split('private fun assertOldSaveIgnored(', 1)[0]
    ordered = ['assertDialog(current)', 'assertNoOutcome()', 'assertTrue(oldOperation.isActive', 'oldGate.release(oldSuccess)', 'awaitOperation(oldOperation)', 'assertFalse(oldOperation.isCancelled', 'assertDialog(current)', 'assertFalse(assertNotNull(fixture.dialog()).testing', 'assertNoOutcome()', 'assertCurrentProbeSucceeds(current)']
    position = 0
    for value in ordered:
        position = connection.index(value, position) + len(value)
    wait = ui.split('private fun awaitOperation(operation: Job)', 1)[1].split('private fun awaitOperations()', 1)[0]
    assert 'operation.isCompleted' in wait
    fixture = sources['WebDavUiTimingDeviceFixtures.kt']
    assert all(value in fixture for value in ('DataStoreFactory.create(', 'WebDavServersViewModel(library, trigger', 'rootGraph = installed', 'withTimeout(10_000)', 'jobs.all { it.isCompleted && !it.isActive }'))


def _archive(api, base, label, checked, prior_names):
    manifest_path = base / (label + '-device-evidence.json')
    manifest = api.load(manifest_path)
    assert manifest['archive'] == checked['archive'] and manifest['sha256'] == checked['archiveSha256']
    archive_path = api.R / manifest['archive']
    _binary(api, archive_path, manifest['sha256'])
    assert manifest['exitCode'] == 0 and manifest['stderr'] == '' and archive_path.stat().st_size == manifest['bytes']
    listing = {row['name']: row for row in manifest['entries']}
    evidence = [api.rel(manifest_path), api.rel(archive_path)]
    with tarfile.open(archive_path) as archive:
        members = {member.name: member for member in archive.getmembers()}
        assert set(members) == set(listing)
        for row in checked['records']:
            member = members[row['member']]
            assert member.isfile() and member.name not in prior_names
            root = member.name.rsplit('/', 1)[0]
            assert not any(name == root or name.startswith(root + '/') for name in prior_names)
            assert listing[member.name]['regularFile'] and member.size == listing[member.name]['bytes']
            data = archive.extractfile(member).read()
            assert hashlib.sha256(data).hexdigest() == row['sha256']
            if 'observation' in row:
                text = data.decode('utf-8').strip()
                assert text == row['observation']
                assert 'label=' + label + ';' in text and 'run=' + row['runId'] + ';' in text
                assert 'package=' + PACKAGE + ';' in text and '/'+row['runId']+'/' in member.name
                assert str(uuid.UUID(row['runId'])) == row['runId']
                assert row['absentFromPrior70Archive'] and row['consistentWithPostSampleOffset']
            else:
                value = json.loads(data)
                assert value == row['value'] and value['runLabel'] == label and value['package'] == PACKAGE
                assert str(uuid.UUID(value['runId'])) == value['runId'] and '/' + value['runId'] + '/' in member.name
                assert row['absentFromPrior77Archive'] and row['consistentWithPostSampleOffset']
                root = member.name.rsplit('/', 1)[0]
                assert not any(name == root or name.startswith(root + '/') for name in prior_names)
                if 'persistedServerFile' in row:
                    persisted = row['persistedServerFile']
                    target = members[persisted['member']]
                    assert target.isfile() and target.name not in prior_names
                    raw = archive.extractfile(target).read()
                    assert hashlib.sha256(raw).hexdigest() == persisted['sha256']
                    servers = json.loads(raw)
                    assert len(servers) == persisted['rows'] == value['saveCommits']
        if label.endswith('-77'):
            fresh_files = {name for name, member in members.items() if member.isfile() and name not in prior_names}
            assert fresh_files == {row['member'] for row in checked['records']}
    return evidence, set(listing)


def _device(api, logs, label, count, artifacts, verification, evidence):
    run = api.device(logs / (label + '.txt'))
    meta = api.load(logs / (label + '.json'))
    summary_path = logs / (label + '.summary.json')
    summary = api.load(summary_path)
    assert meta['passed'] and not meta['timedOut'] and meta['testsPassed'] == count
    assert run['completeRun'] and run['reportedCount'] == run['passedCount'] == len(run['cases']) == count
    assert summary['completeRunnerResult'] and not summary['processCrashed']
    assert summary['reportedCases'] == summary['expectedCases'] == count
    assert [(case['class'], case['test'], case['passed']) for case in run['cases']] == [(case['class'], case['test'], case['passed']) for case in summary['cases']]
    assert set(run['installedApks']) == set(artifacts)
    for package, value in run['installedApks'].items():
        assert value['sha256'] == artifacts[package]['sha256']
        assert value['matchingArchivedApks'] == [artifacts[package]['path']]
    run.update(round=8, device='MuMu', artifactBatch='round8-validation-build-76', sourceVerification=verification, fullFindingClosed=False)
    for path in evidence + [api.rel(summary_path)]:
        api.add(run['evidence'], path)
    return run, meta


def register(api, model, items) -> list[str]:
    base = api.R / '.device-validation/review-fixes-20261207'
    logs = base / 'logs'
    parts = api.R / 'docs/validation-2026-12-07/parts'
    notes = [
        'Round8 #77绑定#76 app a237c52c/test45abf7b，MuMu解析5+IO取消3共8/8组件通过：108章/chpl0、track2→7、短读13次、40000字符及许可1→0→1→7和6→0→6→7。SCN01仅same-scheduler生产slot合同，不含真实媒体IO、多线程或播放loading分支；SCN02/09/10仅所列解析组件，不宣称全格式、完整扫描/导航及原发现闭环。',
        'Round8 #78同#76 APK，真实Compose Screen/VM/Library、loopback HTTP及受控真实DataStore 10/10通过。四连接目标让B idle，先release A至completed且未取消，再断言B无旧outcome，最后B健康；10 UUID生命周期各6个已知Jobs停止。方法数不是原ID数；只更新UI02/03设备组件状态，保留串行rootGraph、单次close、多线程、播放loading分支、全部UI入口及真实外部服务器全链限制。77/78归属以label+UUID新路径差集、hash及APK绑定为主，post采clock只佐证，不作同时钟精确窗口断言。',
        'Round8 #79删除未使用实体toIntent普通helper后的宿主durable9+upgrade3共12/12通过，1118输入changed/added/removed均空；独立清理证据，不是16/14例，不挂原94项。该方法删除发生在#76制品之后，77/78设备APK不包含此删除，字段/构造/Room注解/schema62保持原合同。',
    ]
    artifacts, verification, build_evidence, sources, manifest = _build76(api, base, logs)
    _source_contracts(sources)
    reviewed = {}
    runs = {}
    metas = {}
    for number, label, count in ((77, 'round8-device-scanner-parsing-io-77', 8), (78, 'round8-device-webdav-timing-78', 10)):
        path = logs / (label + '-evidence-review.json')
        checked = api.load(path)
        assert checked['label'] == label and checked['passed'] and checked['runnerTests'] == count
        run, meta = _device(api, logs, label, count, artifacts, verification, build_evidence)
        run['detail'] = notes[number - 77]
        run['limits'] = checked['limits']
        run['reviewedArtifactMembers'] = checked['records']
        api.add(run['evidence'], api.rel(path))
        reviewed[number], runs[number], metas[number] = checked, run, meta
    assert Counter(case['class'] for case in runs[77]['cases']) == {'voice.app.ScannerParsingRegressionDeviceTest': 5, 'voice.app.ScannerIoCancellationRegressionDeviceTest': 3}
    assert {case['class'] for case in runs[78]['cases']} == {'voice.app.WebDavUiTimingRegressionDeviceTest'}
    prior_path = base / 'round8-device-scanner-ordering-70-device-evidence.json'
    prior = api.load(prior_path)
    _binary(api, api.R / prior['archive'], prior['sha256'])
    with tarfile.open(api.R / prior['archive']) as archive:
        prior_names = {member.name for member in archive.getmembers()}
    assert prior_names == {row['name'] for row in prior['entries']}
    for number in (77, 78):
        checked = reviewed[number]
        evidence, prior_names = _archive(api, base, runs[number]['label'], checked, prior_names)
        for path in evidence:
            api.add(runs[number]['evidence'], path)
        runs[number]['attribution'] = {'primary': 'runner/APK binding + reviewed hashes + unique embedded label/UUID paths absent from preceding archive', 'clock': 'post-run sample corroboration only', 'sameClockExactRunWindowAsserted': False, 'cumulativeArchiveCountedAsNew': False}
    api.add(runs[77]['evidence'], api.rel(prior_path))
    api.add(runs[77]['evidence'], prior['archive'])
    api.add(runs[78]['evidence'], api.rel(base / (runs[77]['label'] + '-device-evidence.json')))
    api.add(runs[78]['evidence'], reviewed[77]['archive'])
    clock_path = api.R / reviewed[77]['clockCheck']
    clock = api.load(clock_path)
    assert reviewed[78]['clockCheck'] == reviewed[77]['clockCheck']
    assert datetime.fromisoformat(clock['at']) > datetime.fromisoformat(metas[78]['finishedAt'])
    lower = max(row['deviceMinusHostOffsetLowerMs'] for row in clock['samples'])
    upper = min(row['deviceMinusHostOffsetUpperMs'] for row in clock['samples'])
    assert lower <= upper and reviewed[77]['clockOffsetPostSampleMs'] == reviewed[78]['clockOffsetPostSampleMs'] == [lower, upper]
    for number in (77, 78):
        api.add(runs[number]['evidence'], api.rel(clock_path))
    observations = {row['case']: row['observation'] for row in reviewed[77]['records']}
    assert len(observations) == reviewed[77]['newLabelledEvidenceFiles'] == reviewed[77]['independentRunIds'] == 8
    required = {
        'SCN09-id7': ['originalId=2', 'changedId=7', 'rewrittenTracks=1', 'rewrittenReferences=1', 'chapters=108', 'equalToHealthy=true', 'chpl=0'],
        'SCN09-healthy': ['trackId=2', 'chapters=108', 'Opening Credits', 'Closing Credits', 'chpl=0'],
        'SCN02': ['inputBytes=32', 'declaredBytes=8388608', 'largestReadBuffer=16', 'readCalls=5', 'rejectedMetadata=true'],
        'SCN10-short-read': ['maxRead=1', 'readCalls=13', 'name=Intro', 'name=Next'],
        'SCN10-unsigned': ['encodedTitleBytes=40000', 'expectedCharacters=40000', 'completeMarkEquality=true', 'chapters=1'],
        'SCN01-repeated': ['scheduler=runTest-owned', 'first=[1, 0, 1, 7]', 'second=[6, 0, 6, 7]', 'nextAnalysisEntries=1', 'nextHeld=6', 'finalPermits=7'],
        'SCN01-partial': ['scheduler=runTest-owned', 'balances=[1, 0, 1, 7]', 'waiterBodyEntries=0', 'holderCancelled=true', 'waiterCancelled=true'],
        'SCN01-healthy': ['initialPermits=7', 'inBodyPermits=1', 'bodyEntries=1', 'finalPermits=7'],
    }
    assert set(observations) == set(required)
    for case, values in required.items():
        assert all(value in observations[case] for value in values), case
    assert len({row['runId'] for row in reviewed[77]['records']}) == 8
    cases78, lifecycles = {}, {}
    for row in reviewed[78]['records']:
        value = row['value']
        if 'case' in value:
            cases78[value['case']] = value
        else:
            lifecycles[value['runId']] = value
            assert all(value[key] is True for key in ('passed', 'serverClosed', 'databaseClosed', 'graphRestored', 'httpDispatcherStopped'))
            assert value['unknownOwner'] is None and len(value['jobs']) == 6
            assert all(not job['active'] and job['completed'] and job['cancelled'] for job in value['jobs'])
    assert len(cases78) == len(lifecycles) == reviewed[78]['independentRunIds'] == reviewed[78]['lifecycleReports'] == 10
    assert {value['runId'] for value in cases78.values()} == set(lifecycles)
    for dimension in ('reopen', 'credentials'):
        for outcome in ('success', 'failure'):
            value = cases78['WEBDAV-UI-03-connection-' + dimension + '-' + outcome]
            assert value['values'] == {'oldOperationCompleted': True, 'oldOperationCancelled': False, 'oldResponseSuccess': outcome == 'success', 'currentOutcome': 'Success'}
            assert [row['path'] for row in value['probeRequests']] == ['/dav/A', '/dav/B']
            assert all(row['method'] == 'PROPFIND' and row['authorizationMatchesSyntheticCredentials'] for row in value['probeRequests'])
    repeated = cases78['WEBDAV-UI-02']
    assert repeated['values'] == {'touches': 4, 'rows': 1}
    assert repeated['saveCalls'] == repeated['saveCommits'] == repeated['scanRequests'] == 1
    for outcome in ('success', 'failure'):
        value = cases78['WEBDAV-UI-03-save-' + outcome]
        assert value['values'] == {'oldOperationCompleted': True, 'oldOperationCancelled': False, 'oldSaveFailed': outcome == 'failure', 'currentSavePersisted': True}
        assert value['saveCalls'] == 2 and value['saveCommits'] == value['scanRequests'] == (2 if outcome == 'success' else 1)
    runs[77].update(mappedFindingIds=['SCN-01', 'SCN-02', 'SCN-09', 'SCN-10'], freshEvidenceFiles=8, independentRunIds=8)
    runs[78].update(mappedFindingIds=['WEBDAV-UI-02', 'WEBDAV-UI-03'], caseRecords=10, independentRunIds=10, lifecycleReports=10, knownOwnerJobsPerReport=6, oldConnectionCompletionBeforeIdleBOutcomeCheck=True)

    label = 'round8-intent-helper-cleanup-79'
    run79 = api.jvm(logs / (label + '-junit/summary.json'))
    assert run79['exitCode'] == 0 and run79['totals'] == {'tests': 12, 'failures': 0, 'errors': 0, 'skipped': 0}
    assert Counter(case['class'] for case in run79['cases']) == {'voice.core.data.repo.RemoteUrlMigrationDurableRegressionTest': 9, 'voice.core.data.regression.RemoteMigrationUpgradeRegressionTest': 3}
    assert all(case['passed'] for case in run79['cases'])
    verification79, inputs79, evidence79 = _verification(api, base, label)
    assert run79['sourceVerification'] == verification79
    raw = api.text(logs / (label + '.log'))
    meta = api.load(logs / (label + '.json'))
    assert '> Task :core:data:impl:testDebugUnitTest\n' in raw and 'BUILD SUCCESSFUL' in raw
    for path in dict.fromkeys(case['xml'] for case in run79['cases']):
        root = api.ET.fromstring(api.text(api.R / path))
        stamp = datetime.fromisoformat(root.attrib['timestamp'].replace('Z', '+00:00'))
        assert datetime.fromisoformat(meta['startedAt']) <= stamp <= stamp + timedelta(seconds=float(root.attrib['time'])) <= datetime.fromisoformat(meta['finishedAt'])
        api.add(run79['evidence'], path)
    delta_path = parts / 'cleanup-round11-post76-entity-delta.json'
    delta = api.load(delta_path)
    assert delta['passed'] and delta['batch'] == label and delta['freshTests'] == 12 and delta['originalArchiveFilesCompared'] == 1120
    assert delta['sourceArchive'] == manifest['sourceArchive'] and delta['sourceArchiveSha256'] == manifest['sourceArchiveSha256']
    assert delta['sourceVerification'] == verification79 and len(delta['changes']) == 1
    diff_path = api.R / delta['diff']
    diff = api.text(diff_path)
    assert api.INPUTS[api.rel(diff_path)]['sha256'] == delta['diffSha256']
    change = delta['changes'][0]
    assert change['path'] == ENTITY and inputs79[ENTITY]['sha256'] == change['afterSha256']
    original = sources['RemoteUrlMigrationIntentEntity.kt'].encode('utf-8')
    assert hashlib.sha256(original).hexdigest() == change['beforeSha256'] and len(original) == change['beforeBytes'] == 708
    after = api.text(api.R / ENTITY)
    assert api.INPUTS[ENTITY]['sha256'] == change['afterSha256'] and api.INPUTS[ENTITY]['bytes'] == change['afterBytes'] == 430
    assert 'fun toIntent()' in original.decode('utf-8') and 'fun toIntent()' not in after and '-  public fun toIntent()' in diff
    compared = {row['path']: row for row in manifest['files'] if row['path'] in inputs79}
    assert [path for path, row in compared.items() if row['sha256'] != inputs79[path]['sha256']] == [ENTITY]
    audit_path = parts / 'cleanup-reference-audit-round11.md'
    audit = api.text(audit_path)
    assert '12/12 PASS' in audit and 'durable9、upgrade3' in audit and 'toIntent()' in audit and 'schema62' in audit
    for path in evidence79 + [api.rel(delta_path), api.rel(diff_path), api.rel(audit_path), ENTITY, manifest['sourceArchive']]:
        api.add(run79['evidence'], path)
    run79.update(round=8, kind='host_unused_intent_helper_cleanup', detail=notes[2], mappedFindingIds=[], deviceExecuted=False, includedInBuild76=False, entityDelta=delta, xmlWithinOwnRunWindow=True, fullFindingClosed=False)
    runs[79] = run79
    review = model.setdefault('round8Review', {})
    for number, field in ((77, 'deviceScannerParsingIo77'), (78, 'deviceWebDavTiming78'), (79, 'intentHelperCleanup79')):
        review[field] = runs[number]
        api.add(review.setdefault('regressionBatches', []), runs[number]['label'])
    for finding in runs[77]['mappedFindingIds'] + runs[78]['mappedFindingIds']:
        number = 77 if finding.startswith('SCN-') else 78
        run = runs[number]
        if number == 77:
            selected = [case for case in run['cases'] if finding.replace('-', '') in case['test']]
        elif finding == 'WEBDAV-UI-02':
            selected = [case for case in run['cases'] if case['test'].startswith('ui02_') or case['test'] == 'control_singleSavePersistsAndClosesItsOwnDialog']
        else:
            selected = [case for case in run['cases'] if case['test'].startswith('ui03_') or case['test'].startswith('control_current')]
        assert selected and all(case['passed'] for case in selected)
        attached = {key: value for key, value in run.items() if key not in ('evidence', 'cases', 'reviewedArtifactMembers')}
        attached.update(cases=selected, mappedFindingIds=[finding])
        api.attach(items[finding], attached, run['evidence'], True)
        item = items[finding]
        status = 'fixed_device_component_regression_passed_additional_checks_pending'
        if item['status'] != status:
            api.add(item.setdefault('reviewHistory', []), {'review': api.REVIEW, 'changes': {'status': {'before': item['status'], 'after': status}}})
            item['status'] = status
        item['currentAssessment'] = {'review': api.REVIEW, 'detail': notes[number - 77], 'completedWithinReportedScope': True, 'fullFindingClosed': False}
    return notes
