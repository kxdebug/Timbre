"""Read archived Round8 #73–76 host regressions and validation build evidence."""
from copy import deepcopy
from datetime import datetime
import hashlib
import re
from zipfile import ZipFile


def _upsert(records, record):
    matches = [i for i, previous in enumerate(records) if (previous.get('review'), previous.get('label')) == (record['review'], record['label'])]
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
    statuses = {key: item['status'] for key, item in items.items()}
    labels = {73: 'round8-full-unit-73', 74: 'round8-app-host-isolation-74', 75: 'round8-validation-build-75', 76: 'round8-validation-build-76'}
    manifests, runs, notes = {}, {}, {}
    for number, label in labels.items():
        meta_path, log_path = L / (label + '.json'), L / (label + '.log')
        inputs_path, verify_path = B / (label + '-source-inputs.json'), B / (label + '-source-verification.json')
        meta, raw = api.load(meta_path), api.text(log_path)
        manifest, verification = api.load(inputs_path), api.load(verify_path)
        count = len(manifest['files'])
        manifests[number] = {entry['path']: entry for entry in manifest['files']}
        assert len(manifests[number]) == count == {73: 1100, 74: 1115, 75: 1118, 76: 1118}[number]
        assert verification['sourceInputs'] == api.rel(inputs_path)
        assert verification['checkedFiles'] == count and verification['passed'] is True
        assert all(verification[key] == [] for key in ('changed', 'added', 'removed'))
        assert meta['exitCode'] == (1 if number in (73, 75) else 0)
        assert meta['log'] == api.rel(log_path)
        if number in (73, 74):
            summary_path = L / (label + '-junit/summary.json')
            summary = api.load(summary_path)
            run = api.jvm(summary_path)
            expected = {'tests': 1555 if number == 73 else 48, 'failures': 2 if number == 73 else 0, 'errors': 0, 'skipped': 0}
            assert run['totals'] == expected and len(run['cases']) == expected['tests']
            assert run['exitCode'] == meta['exitCode']
            fresh = [suite for suite in summary['suites'] if suite.get('executedWithinRunWindow') is not False]
            assert len(fresh) == (241 if number == 73 else 10)
            for suite in fresh:
                root = api.ET.fromstring(api.text(R / suite['xml']))
                stamp = datetime.fromisoformat(root.attrib['timestamp'].replace('Z', '+00:00'))
                assert datetime.fromisoformat(meta['startedAt']) <= stamp <= datetime.fromisoformat(meta['finishedAt'])
                assert root.attrib['timestamp'] == suite['timestamp']
            run.update(round=8, passedCount=sum(case['passed'] for case in run['cases']), freshSuites=len(fresh),
                       sourceInputCount=count, junitRead=True, fullFindingClosed=False)
            api.add(run['evidence'], api.rel(inputs_path))
            if number == 73:
                assert 'voiceUnitTest' in meta['command'] and '--continue' in meta['command']
                assert summary['freshSuites'] == 241 and summary['otherSuites'] == 11
                assert len(summary['suites']) == 252 and 'BUILD FAILED' in raw
                failures = [case for case in run['cases'] if not case['passed']]
                assert len(failures) == 2
                cloud = next(case for case in failures if case['class'].endswith('TianyiDriveListingRegressionTest'))
                deletion = next(case for case in failures if case['class'].endswith('WebDavDeletionMigrationRaceRegressionTest'))
                assert cloud['name'] == 'shortPageCannotSilentlyCompleteAnAdvertisedLargerListing'
                assert 'expected:<101> but was:<1>' in cloud['failure']
                cloud['classification'] = 'controlled_protocol_probe_unconfirmed'
                assert deletion['name'] == 'aDeactivationFailureMustNotScanAndAnExplicitRetryMustFinishThePartialDeletion'
                chain = ('UncaughtExceptionsBeforeTest', 'TestScopeImpl.enter', 'Suppressed: java.lang.IllegalStateException: WorkManager is not initialized properly.',
                         'AutoBackupWorkScheduler.cancel', 'AutoBackupLifecycleInitializer.settingsChanged', 'AutoBackupLifecycleInitializer.onAppStart', 'voice.app.di.App.onCreate')
                assert all(part in deletion['failure'] for part in chain)
                deletion.update(classification='host_application_initialization_failed_before_run_test', businessRunTestBodyEntered=False)
                run.update(classification='full_host_unit_run_failed_protocol_probe_and_application_fixture', fullUnitPassed=False,
                           otherSuitesNotNewPasses=11, failureClassifications=[{'class': case['class'], 'name': case['name'], 'classification': case['classification'],
                           **({'businessRunTestBodyEntered': False} if case is deletion else {})} for case in failures],
                           suppressedApplicationInitializationChain=list(chain))
                notes[number] = f'Round8 #73 voiceUnitTest --continue整体exit1，实际fresh{expected["tests"]}={run["passedCount"]}PASS/2FAIL、241新suite，另11旧suite不赋新PASS；CLOUD-02短页协议探针仍expected101/actual1，真实厂商合同未确认；另一deletion race例在runTest业务体进入前由App.onCreate→AutoBackupLifecycleInitializer→WorkManager未初始化的抑制异常触发UncaughtExceptionsBeforeTest，不记业务断言失败或PASS；{count}输入verify通过且changed/added/removed全空，不能宣称整套全绿或94项闭环。'
            else:
                assert ':app:testFreeDebugUnitTest' in meta['command'] and 'voiceUnitTest' not in meta['command']
                assert 'BUILD SUCCESSFUL' in raw and all(suite['module'] == 'app' for suite in fresh)
                run.update(classification='app_host_isolation_regression_passed_full_unit_not_rerun', fullUnitRerun=False,
                           productionWorkManagerChanged=False, isolatedApplication='android.app.Application')
                notes[number] = f'Round8 #74 仅重跑宿主:app:testFreeDebugUnitTest，实际fresh{expected["tests"]}/{expected["tests"]}PASS、10suite、exit0；7个宿主测试类改用@Config(application=Application::class)隔离生产App初始化，未修改生产WorkManager；{count}输入verify通过且changed/added/removed全空；只证明宿主隔离测试通过，未重跑整套voiceUnitTest，不清除#73两失败，不升级94项状态或设备/完整UI结论。'
        else:
            run = {'review': api.REVIEW, 'round': 8, 'label': label, 'kind': 'build_or_task_prerequisite', 'exitCode': meta['exitCode'],
                   'command': meta['command'], 'startedAt': meta['startedAt'], 'finishedAt': meta['finishedAt'],
                   'sourceInputCount': count, 'sourceVerification': verification, 'businessTestsExecuted': 0,
                   'deviceBusinessTestsExecuted': 0, 'freshTestsExecuted': 0, 'junitRead': False, 'countsAsBusinessPass': False,
                   'evidence': [api.rel(path) for path in (meta_path, log_path, inputs_path, verify_path)]}
            assert all(task in meta['command'] for task in (':app:assembleFreeDebug', ':app:assembleFreeDebugAndroidTest'))
            assert '-Pvoice.applicationId=app.timbre.audiobook.validation' in meta['command']
            if number == 75:
                assert ':app:compileFreeDebugAndroidTestKotlin FAILED' in raw and 'warnings found and -Werror specified' in raw
                warnings = re.findall(r"^e: file:///(.+?\.kt):(\d+):(\d+) Type of underscore property is inferred to ignorable type 'Unit'\.", raw, re.M)
                assert [(row[0].rsplit('/', 1)[-1], int(row[1]), int(row[2])) for row in warnings] == [
                    ('ScannerIoCancellationRegressionDeviceTest.kt', 54, 9), ('ScannerIoCancellationRegressionDeviceTest.kt', 66, 9),
                    ('ScannerIoCancellationRegressionDeviceTest.kt', 88, 9), ('WebDavUiTimingRegressionDeviceTest.kt', 303, 62)]
                assert '> Task :app:assembleFreeDebug\n' in raw and 'BUILD FAILED' in raw
                run.update(classification='android_test_compile_failed_werror_redundant_unit', warningCount=4,
                           warnings=[{'file': row[0], 'line': int(row[1]), 'column': int(row[2])} for row in warnings],
                           appAssembleExecuted=True, androidTestAssemblePassed=False, newVerifiedApkPair=False)
                notes[number] = f'Round8 #75 整体exit1：AndroidTest编译因ScannerIoCancellation三处及WebDavUiTiming一处冗余Unit下划线属性告警被-Werror阻断，共4处；日志中的app package/assemble已执行，但无本批可登记的新完整已验证APK对，不能赋予新AndroidTest APK；业务执行0、junitRead=false，不读旧XML；{count}输入verify通过且changed/added/removed全空。'
            else:
                assert '> Task :app:assembleFreeDebug UP-TO-DATE\n' in raw
                assert '> Task :app:compileFreeDebugAndroidTestKotlin\n' in raw
                assert '> Task :app:assembleFreeDebugAndroidTest\n' in raw and 'BUILD SUCCESSFUL' in raw
                run.update(classification='validation_build_archive_install_hash_verified_no_business_execution',
                           appAssemble='UP-TO-DATE', androidTestKotlinCompile='executed', androidTestAssemble='executed')
        runs[number] = run

    artifacts_path, install_path = B / 'round8-validation-76-artifacts.json', L / 'round8-validation-76-install.json'
    artifacts, install = api.load(artifacts_path), api.load(install_path)
    run = runs[76]
    run['evidence'].extend([api.rel(artifacts_path), api.rel(install_path)])
    assert artifacts['buildMetadata'] == api.rel(L / (labels[76] + '.json'))
    archive_files = {entry['path']: entry for entry in artifacts['files']}
    assert len(archive_files) == len(artifacts['files']) == 1120
    assert all(archive_files[path] == entry for path, entry in manifests[76].items())
    assert set(archive_files) - set(manifests[76]) == {'AGENTS.md', 'docs/architecture.md'}

    def read_binary(path):
        content = path.read_bytes()
        api.INPUTS[api.rel(path)] = {'path': api.rel(path), 'bytes': len(content), 'sha256': hashlib.sha256(content).hexdigest()}
        api.add(run['evidence'], api.rel(path))
        return content

    archive_path = R / artifacts['sourceArchive']
    read_binary(archive_path)
    assert api.INPUTS[api.rel(archive_path)]['sha256'] == artifacts['sourceArchiveSha256'] == install['sourceArchiveSha256']
    changed = sorted(path for path in manifests[73].keys() & manifests[74].keys() if manifests[73][path] != manifests[74][path])
    expected_changed = sorted('app/src/test/kotlin/voice/app/' + name + '.kt' for name in (
        'WebDavDeletionMigrationRaceRegressionTest', 'WebDavDurablePostCommitRegressionTest', 'WebDavDurableStageRecoveryRegressionTest',
        'WebDavGroupedImportGateRegressionTest', 'WebDavRetargetAfterShelfFailureRegressionTest', 'WebDavStaleWriterRegressionTest', 'navigation/StartDestinationProviderTest'))
    assert changed == expected_changed
    with ZipFile(archive_path) as archive:
        assert len(archive.namelist()) == 1120 and set(archive.namelist()) == set(archive_files)
        for path, entry in archive_files.items():
            content = archive.read(path)
            assert len(content) == entry['bytes'] and hashlib.sha256(content).hexdigest() == entry['sha256']
            if path in changed:
                assert entry == manifests[74][path]
                assert '@Config(application = Application::class)' in content.decode('utf-8-sig')
    runs[74].update(isolatedHostTestClasses=changed, isolationSourceArchive=api.rel(archive_path), isolationSourceHashesMatch74=True)
    api.add(runs[74]['evidence'], api.rel(artifacts_path))
    api.add(runs[74]['evidence'], api.rel(archive_path))
    assert install['passed'] is True and all(command['exitCode'] == 0 for command in install['commands'])
    archived = {entry['kind']: entry for entry in artifacts['artifacts']}
    installed = {entry['kind']: entry for entry in install['artifacts']}
    assert len(artifacts['artifacts']) == len(install['artifacts']) == 2
    assert set(archived) == set(installed) == {'app', 'androidTest'}
    for kind, artifact in archived.items():
        identity = installed[kind]
        assert all(artifact[key] == identity[key] for key in ('path', 'sha256', 'package'))
        assert artifact['package'] == 'app.timbre.audiobook.validation' + ('.test' if kind == 'androidTest' else '')
        content = read_binary(R / artifact['path'])
        assert len(content) == artifact['bytes'] and hashlib.sha256(content).hexdigest() == artifact['sha256'] == identity['installedSha256']
        assert identity['definedClassCount'] > 0 and identity['requiredClassDefinitionsPresent']
        badging_path = R / artifact['badging']
        assert api.text(badging_path).startswith("package: name='" + artifact['package'] + "'")
        api.add(run['evidence'], api.rel(badging_path))
        installs = [command for command in install['commands'] if 'install' in command['command'] and command['command'][-1].replace('\\', '/').endswith('/' + artifact['path'])]
        assert len(installs) == 1 and 'Success' in installs[0]['stdout']
        assert any('sha256sum' in command['command'] and command['command'][-1] == identity['installedPath'] and command['stdout'].split() == [artifact['sha256'], identity['installedPath']] for command in install['commands'])
    run.update(sourceArchive=api.rel(archive_path), sourceArchiveFileCount=1120, sourceArchiveSha256=artifacts['sourceArchiveSha256'],
               archiveContentsVerified=True, archivedArtifacts=artifacts['artifacts'], installedArtifacts=install['artifacts'], installationHashVerified=True)
    notes[76] = f'Round8 #76 构建exit0：app assemble为UP-TO-DATE，AndroidTest Kotlin实际编译及assemble成功；1118构建输入verify通过且changed/added/removed全空；源码ZIP实际1120项（另含AGENTS.md与architecture文档），逐项bytes/SHA及归档ZIP哈希验证；app/test归档、安装与设备哈希分别一致为{archived["app"]["sha256"]}/{archived["androidTest"]["sha256"]}；仅构建和安装身份验证，业务执行0、junitRead=false，不计设备业务PASS。'
    review = model.setdefault('round8Review', {})
    fields = {73: 'fullUnit73History', 74: 'hostIsolation74History', 75: 'validationBuild75Through76History', 76: 'validationBuild75Through76History'}
    for number, record in runs.items():
        record['detail'] = notes[number]
        _upsert(api.BATCHES, record)
        _upsert(review.setdefault(fields[number], []), record)
    cloud_note = 'Round8 #73 CLOUD-02受控短页协议探针仍失败（expected101/actual1）；真实厂商合同未确认，#74仅宿主app隔离回归，未重跑该探针或整套voiceUnitTest。'
    for key, note in (('CLOUD-02', cloud_note), ('BSH-02', notes[74])):
        assessment = items[key]['currentAssessment']
        if note not in assessment['detail']:
            assessment['detail'] += ' ' + note
    assert {key: item['status'] for key, item in items.items()} == statuses
    return [notes[number] for number in labels]
