"""Register archived Round8 #91–95 builds and the #93 folder device window."""
from copy import deepcopy
from datetime import datetime
import hashlib
from io import BytesIO
import json
from pathlib import PurePosixPath
import re
import struct
import tarfile
from uuid import UUID
from zipfile import ZipFile


def _upsert(records, record):
    matches = [i for i, old in enumerate(records) if (old.get('review'), old.get('label')) == (record['review'], record['label'])]
    if matches:
        records[matches[0]] = deepcopy(record)
        for index in reversed(matches[1:]):
            del records[index]
    else:
        records.append(deepcopy(record))


def _defined_classes(content):
    result = set()
    with ZipFile(BytesIO(content)) as archive:
        for name in archive.namelist():
            if not re.fullmatch(r'classes\d*\.dex', name):
                continue
            data = archive.read(name)
            assert data.startswith(b'dex\n')
            def uint(offset):
                return struct.unpack_from('<I', data, offset)[0]
            for index in range(uint(96)):
                type_index = uint(uint(100) + index * 32)
                string_index = uint(uint(68) + type_index * 4)
                position = uint(uint(60) + string_index * 4)
                while data[position] & 128:
                    position += 1
                position += 1
                result.add(data[position:data.index(b'\x00', position)].decode('utf-8', errors='replace'))
    return result


def register(api, model, items) -> list[str]:
    R = api.R
    B = R / '.device-validation/review-fixes-20261207'
    L = B / 'logs'
    before_items = deepcopy(items)
    builds, inputs, source_bytes, artifacts = {}, {}, {}, {}
    package = 'app.timbre.audiobook.validation'
    folder_test = 'app/src/androidTest/kotlin/voice/app/WebDavFolderTimingRegressionDeviceTest.kt'
    scanner_test = 'app/src/androidTest/kotlin/voice/app/ScannerMatroskaRegressionDeviceTest.kt'
    def binary(path):
        content = path.read_bytes()
        api.INPUTS[api.rel(path)] = {'path': api.rel(path), 'bytes': len(content), 'sha256': hashlib.sha256(content).hexdigest()}
        return content
    def digest(content):
        return hashlib.sha256(content).hexdigest()
    def check_bytes(content, fact):
        assert len(content) == fact['bytes'] and digest(content) == fact['sha256']
    for number in (91, 92, 94, 95):
        label = f'round8-folder-build-{number}' if number < 94 else f'round8-scanner-cache-build-{number}'
        meta_path, log_path = L / (label + '.json'), L / (label + '.log')
        manifest_path, verification_path = B / (label + '-source-inputs.json'), B / (label + '-source-verification.json')
        meta, raw = api.load(meta_path), api.text(log_path)
        manifest, verification = api.load(manifest_path), api.load(verification_path)
        inputs[number] = {entry['path']: entry for entry in manifest['files']}
        count = 1127 if number < 94 else 1132
        assert len(inputs[number]) == len(manifest['files']) == verification['checkedFiles'] == count
        assert verification['sourceInputs'] == api.rel(manifest_path) and verification['passed'] is True
        assert all(verification[key] == [] for key in ('changed', 'added', 'removed'))
        assert datetime.fromisoformat(manifest['capturedAt']) <= datetime.fromisoformat(meta['startedAt']) <= datetime.fromisoformat(meta['finishedAt']) <= datetime.fromisoformat(verification['verifiedAt'])
        assert meta['log'] == api.rel(log_path) and meta['exitCode'] == (1 if number in (91, 94) else 0)
        assert '-Pvoice.applicationId=' + package in meta['command']
        assert '> Task :app:assembleFreeDebug UP-TO-DATE\n' in raw
        rec = {'review': api.REVIEW, 'round': 8, 'label': label, 'kind': 'build_or_task_prerequisite',
               'exitCode': meta['exitCode'], 'command': meta['command'], 'startedAt': meta['startedAt'], 'finishedAt': meta['finishedAt'],
               'sourceInputCount': count, 'sourceVerification': verification, 'businessTestsExecuted': 0,
               'deviceBusinessTestsExecuted': 0, 'junitRead': False, 'countsAsBusinessPass': False,
               'evidence': [api.rel(path) for path in (meta_path, log_path, manifest_path, verification_path)]}
        if number in (91, 94):
            assert ':app:compileFreeDebugAndroidTestKotlin FAILED' in raw and 'BUILD FAILED' in raw
            if number == 91:
                assert "WebDavFolderTimingRegressionDeviceTest.kt:6:33 Unresolved reference 'assertDoesNotExist'." in raw
                rec.update(classification='android_test_compile_failed_obsolete_assert_import', newVerifiedApkPair=False)
            else:
                assert 'warnings found and -Werror specified' in raw and 'ScannerMatroskaRegressionDeviceTest.kt:405:7 Expression is unused.' in raw
                rec.update(classification='android_test_compile_failed_redundant_unit_werror', warningCount=1, newVerifiedApkPair=False)
        else:
            assert '> Task :app:compileFreeDebugAndroidTestKotlin\n' in raw and '> Task :app:assembleFreeDebugAndroidTest\n' in raw and 'BUILD SUCCESSFUL' in raw
            artifact_path = B / f'round8-validation-{number}-artifacts.json'
            artifact = api.load(artifact_path)
            artifacts[number] = artifact
            assert artifact['buildMetadata'] == api.rel(meta_path)
            assert datetime.fromisoformat(meta['finishedAt']) <= datetime.fromisoformat(artifact['capturedAt'])
            files = {entry['path']: entry for entry in artifact['files']}
            assert len(files) == len(artifact['files']) == count + 2
            assert all(files[path] == entry for path, entry in inputs[number].items())
            assert set(files) - set(inputs[number]) == {'AGENTS.md', 'docs/architecture.md'}
            archive_path = R / artifact['sourceArchive']
            archive_content = binary(archive_path)
            assert digest(archive_content) == artifact['sourceArchiveSha256']
            source_bytes[number] = {}
            with ZipFile(BytesIO(archive_content)) as archive:
                assert len(archive.namelist()) == len(files) and set(archive.namelist()) == set(files)
                for path, fact in files.items():
                    content = archive.read(path)
                    check_bytes(content, fact)
                    if path.startswith('app/src/androidTest/'):
                        source_bytes[number][path] = content
            checked_artifacts = []
            assert len(artifact['artifacts']) == 2 and {entry['kind'] for entry in artifact['artifacts']} == {'app', 'androidTest'}
            for entry in artifact['artifacts']:
                content = binary(R / entry['path'])
                check_bytes(content, entry)
                assert entry['package'] == package + ('.test' if entry['kind'] == 'androidTest' else '')
                badging = R / entry['badging']
                assert api.text(badging).startswith("package: name='" + entry['package'] + "'")
                classes = _defined_classes(content)
                required = {'Lvoice/core/data/repo/BookRepositoryImpl;', 'Lvoice/core/data/repo/ChapterRepoImpl;', 'Lvoice/core/scanner/CoverSaver;'} if entry['kind'] == 'app' else {'Lvoice/app/WebDavFolderTimingDeviceFixtures;', 'Lvoice/app/WebDavFolderTimingRegressionDeviceTest;'}
                if number == 95 and entry['kind'] == 'androidTest':
                    required |= {'Lvoice/app/WebDavCacheUsageDeviceFixtures;', 'Lvoice/app/WebDavCacheUsageRegressionDeviceTest;', 'Lvoice/app/ScannerMatroskaRegressionDeviceTest;'}
                    with ZipFile(BytesIO(content)) as apk:
                        for name in ('mka_simple_chapters.mka', 'mka_with_cover.mka'):
                            path = 'app/src/androidTest/assets/scanner-matroska/' + name
                            check_bytes(apk.read('assets/scanner-matroska/' + name), inputs[number][path])
                assert required <= classes
                checked_artifacts.append({**entry, 'definedClassCount': len(classes), 'requiredClassDefinitionsPresent': sorted(required)})
                rec['evidence'].extend([entry['path'], entry['badging']])
            rec.update(classification='validation_build_archive_verified_no_business_execution', archivedArtifacts=checked_artifacts,
                       sourceArchive=api.rel(archive_path), sourceArchiveSha256=artifact['sourceArchiveSha256'], sourceArchiveFileCount=len(files),
                       appAssemble='UP-TO-DATE', androidTestCompile='executed', installationIncluded=number == 92)
            rec['evidence'].extend([api.rel(artifact_path), api.rel(archive_path)])
        builds[number] = rec
    folder_landing_path = L / 'round8-folder-candidates-91/landing.json'
    folder_landing = api.load(folder_landing_path)
    assert len(folder_landing['files']) == 2 and folder_landing['businessMethods'] == 8
    for entry in folder_landing['files']:
        content = api.text(R / entry['source'])
        assert api.INPUTS[entry['source']]['sha256'] == entry['sha256']
        assert inputs[91][entry['target']]['sha256'] == entry['sha256'] and inputs[91][entry['target']]['bytes'] == entry['bytes']
        api.add(builds[91]['evidence'], entry['source'])
        if entry['target'] == folder_test:
            original = (R / entry['source']).read_bytes()
            obsolete = b'import androidx.compose.ui.test.assertDoesNotExist\n'
            redundant = b'    val _ = compose.onNodeWithText(useText()).assertDoesNotExist()\n'
            direct = b'    compose.onNodeWithText(useText()).assertDoesNotExist()\n'
            assert original.count(obsolete) == original.count(redundant) == 1
            assert original.replace(obsolete, b'').replace(redundant, direct) == source_bytes[92][folder_test]
        else:
            assert inputs[91][entry['target']] == inputs[92][entry['target']]
    assert set(inputs[91]) == set(inputs[92])
    assert [path for path in inputs[91] if inputs[91][path] != inputs[92][path]] == [folder_test]
    for number in (91, 92):
        api.add(builds[number]['evidence'], api.rel(folder_landing_path))
    landing_path = L / 'round8-scanner-cache-candidates-94/landing.json'
    landing = api.load(landing_path)
    assert len(landing['files']) == 5 and landing['businessMethods'] == {'SCN11': 2, 'WEBDAV-UI-08': 2}
    landing_archive = R / landing['archive']['path']
    landing_content = binary(landing_archive)
    check_bytes(landing_content, landing['archive'])
    cache_manifest = R / landing['cacheDraftManifest']['path']
    api.load(cache_manifest)
    assert api.INPUTS[api.rel(cache_manifest)]['sha256'] == landing['cacheDraftManifest']['sha256']
    with ZipFile(BytesIO(landing_content)) as archive:
        assert len(archive.namelist()) == 5 and set(archive.namelist()) == {entry['target']['path'] for entry in landing['files']}
        for entry in landing['files']:
            target = entry['target']
            path = target['path']
            original = archive.read(path)
            check_bytes(original, target)
            assert inputs[94][path] == target
            if path == scanner_test:
                lines = original.splitlines(keepends=True)
                assert lines[404].strip() == b'Unit'
                assert b''.join(lines[:404] + [b'\n'] + lines[405:]) == source_bytes[95][path]
            else:
                assert original == source_bytes[95][path]
    assert set(inputs[94]) == set(inputs[95]) and set(inputs[94]) - set(inputs[92]) == {entry['target']['path'] for entry in landing['files']}
    assert [path for path in inputs[94] if inputs[94][path] != inputs[95][path]] == [scanner_test]
    for number in (94, 95):
        builds[number]['landedInputs'] = landing['files']
        builds[number]['evidence'].extend([api.rel(landing_path), api.rel(landing_archive), api.rel(cache_manifest)])
    installations = {}
    for number in (92, 95):
        current_path = L / f'round8-validation-{number}-install.json'
        current = api.load(current_path)
        assert current['passed'] is True and current['sourceArchiveSha256'] == artifacts[number]['sourceArchiveSha256']
        assert all(command['exitCode'] == 0 for command in current['commands'])
        assert datetime.fromisoformat(artifacts[number]['capturedAt']) <= datetime.fromisoformat(current['startedAt']) <= datetime.fromisoformat(current['finishedAt'])
        identities = {entry['kind']: entry for entry in current['artifacts']}
        assert len(current['artifacts']) == 2 and set(identities) == {'app', 'androidTest'}
        for entry in builds[number]['archivedArtifacts']:
            actual = identities[entry['kind']]
            assert all(actual[key] == entry[key] for key in ('path', 'sha256', 'package', 'definedClassCount'))
            assert actual['sha256'] == actual['installedSha256']
            assert set(entry['requiredClassDefinitionsPresent']) <= set(actual['requiredClassDefinitionsPresent'])
            assert any('sha256sum' in command['command'] and command['command'][-1] == actual['installedPath'] and command['stdout'].split() == [actual['sha256'], actual['installedPath']] for command in current['commands'])
            assert any('install' in command['command'] and command['command'][-1].replace('\\', '/').endswith('/' + actual['path']) and 'Success' in command['stdout'] for command in current['commands'])
        builds[number].update(installedArtifacts=current['artifacts'], installationHashVerified=True, installationIncluded=True)
        builds[number]['evidence'].append(api.rel(current_path))
        installations[number] = current
    install_path = L / 'round8-validation-92-install.json'
    install = installations[92]
    installed = {entry['kind']: entry for entry in install['artifacts']}
    label = 'round8-device-webdav-folder-93'
    device = api.device(L / (label + '.txt'))
    meta = api.load(L / (label + '.json'))
    summary_path, review_path = L / (label + '.summary.json'), L / 'round8-device-folder-93-evidence-review.json'
    summary, review = api.load(summary_path), api.load(review_path)
    assert meta['passed'] and not meta['timedOut'] and meta['adbExitCode'] == 0 and meta['testsPassed'] == 8
    assert summary['completeRunnerResult'] and not summary['processCrashed'] and summary['reportedCases'] == summary['expectedCases'] == 8
    assert device['passedCount'] == len(device['cases']) == len(summary['cases']) == 8
    assert all(case['passed'] and case['class'] == 'voice.app.WebDavFolderTimingRegressionDeviceTest' for case in device['cases'])
    assert {case['test'] for case in device['cases']} == {case['test'] for case in summary['cases']}
    for actual in installed.values():
        identity = meta['installedApks'][actual['package']]
        assert identity['sha256'] == actual['sha256'] and actual['path'] in identity['matchingArchivedApks']
    assert datetime.fromisoformat(install['finishedAt']) <= datetime.fromisoformat(meta['startedAt']) <= datetime.fromisoformat(meta['finishedAt'])
    assert review['passed'] and review['label'] == label and review['artifactLabel'] == 'round8-validation-92'
    assert review['runnerTests'] == review['independentRunIds'] == review['caseJson'] == 8 and review['lifecycleJson'] == 16
    export_path = B / (label + '-device-evidence.json')
    export = api.load(export_path)
    assert export['exitCode'] == 0 and export['stderr'] == ''
    tar_path = R / export['archive']
    tar_content = binary(tar_path)
    check_bytes(tar_content, export)
    assert export['archive'] == review['archive'] and export['sha256'] == review['archiveSha256']
    previous_path = B / 'round8-device-cover-failures-90-device-evidence.json'
    previous = api.load(previous_path)
    previous_content = binary(R / previous['archive'])
    check_bytes(previous_content, previous)
    with tarfile.open(fileobj=BytesIO(previous_content)) as archive:
        old_names = {member.name for member in archive.getmembers()}
    expected_cases = {'WEBDAV-UI-07-initial-loading', 'WEBDAV-UI-07-child-loading', 'WEBDAV-UI-07-failed-child-500', 'WEBDAV-UI-07-failed-child-403',
                      'WEBDAV-UI-07-repeated-commit', 'control-loaded-child-commit', 'WEBDAV-UI-05-folder-active-cancel-old-failure', 'WEBDAV-UI-05-folder-active-cancel-old-success'}
    assert len(review['records']) == 8 and {row['case'] for row in review['records']} == expected_cases
    assert len({row['runId'] for row in review['records']}) == 8
    with tarfile.open(fileobj=BytesIO(tar_content)) as archive:
        members = {member.name: member for member in archive.getmembers()}
        assert set(members) == {entry['name'] for entry in export['entries']}
        fresh = {name for name, member in members.items() if member.isfile() and name not in old_names and re.fullmatch(r'files/validation-evidence/webdav-ui-timing/[0-9a-f-]{36}/backup-folder/(?:WEBDAV-UI-|control-).*\.json', name)}
        assert fresh == {row['business']['member'] for row in review['records']}
        for row in review['records']:
            run_id = row['runId']
            assert str(UUID(run_id, version=4)) == run_id
            for field in ('business', 'folderLifecycle', 'ownerLifecycle', 'persistedTarget'):
                fact = row[field]
                assert fact['member'] not in old_names and '/' + run_id + '/' in fact['member']
                content = archive.extractfile(members[fact['member']]).read()
                check_bytes(content, fact)
                assert json.loads(content) == fact['value']
            value, closed, owner, target = (row[field]['value'] for field in ('business', 'folderLifecycle', 'ownerLifecycle', 'persistedTarget'))
            assert value['runLabel'] == closed['runLabel'] == owner['runLabel'] == label
            assert value['runId'] == owner['runId'] == run_id and value['package'] == owner['package'] == package
            assert value['case'] == row['case'] and not value['loading'] and value['serializerSeedWriteTo'] == 1
            assert value['atEpochMillis'] <= owner['startedAtEpochMillis'] <= owner['finishedAtEpochMillis']
            assert closed['state'] == 'Released' and closed['uiUnmounted'] and closed['graphRestored'] and closed['unknownOwners'] == closed['errors'] == []
            assert len(closed['jobs']) == 9 and set(closed['jobs'].values()) == {'active=false,cancelled=true,completed=true'}
            assert len(closed['checks']) == 4 and set(closed['checks'].values()) == {'PASSED'} and set(closed['releases'].values()) == {'RELEASED'}
            assert closed['borrowedOwnerReport'] == '../lifecycle.json'
            assert all(owner[key] for key in ('passed', 'graphRestored', 'serverClosed', 'databaseClosed', 'httpDispatcherStopped'))
            assert owner['unknownOwner'] is None and 'failure' not in owner and len(owner['jobs']) == 6
            assert all(not job['active'] and job['cancelled'] and job['completed'] for job in owner['jobs'])
            assert target == value['targetReadBack'] and PurePosixPath(row['persistedTarget']['member']).name == PurePosixPath(value['targetFile']).name
            committed = row['case'] in {'WEBDAV-UI-07-repeated-commit', 'control-loaded-child-commit'}
            assert value['targetUpdateCalls'] == value['targetCompletedUpdates'] == value['serializerWriteToAfterSeed'] == int(committed)
            assert value['navigationEvents'] == (['GoBack'] if committed else [])
            if committed:
                assert target['serverId'] == value['serverId'] and target['folderUrl'] == value['path'] and value['path'].endswith('/sub')
            else:
                assert target.get('serverId') is None and target.get('folderUrl') is None
            assert all(request['withinConfiguredRoot'] and request['syntheticAuthorizationMatches'] and request['method'] == 'PROPFIND' for request in value['requests'])
            assert all(not gate['timedOut'] and gate['arrived'] and gate['dispatcherReturned'] and gate['requests'] == 1 for gate in value['gates'] + closed['gates'])
            if row['case'].startswith('WEBDAV-UI-05'):
                assert all(value['values'][key] for key in ('oldJobCancelled', 'oldJobCompleted', 'oldDispatcherReturned'))
                assert value['values']['deliveredStaleResultVerified'] is False and value['values']['parentStatus'] == 207 and value['error'] is None
            elif row['case'].endswith('-403'):
                assert value['error'] == 'Auth'
            elif row['case'].endswith('-500'):
                assert value['error'] == 'Generic'
            else:
                assert value['error'] is None
    device.update(round=8, exitCode=meta['adbExitCode'], classification='folder_compose_device_components_passed_limited_windows',
                  artifactLabel='round8-validation-92', independentRunIds=8, caseJson=8, lifecycleJson=16,
                  findingIds=['WEBDAV-UI-05', 'WEBDAV-UI-07'], methodCountIsFindingCount=False, caseEvidence=review['records'], limits=review['limits'],
                  hostDeviceClockEqualityAssumed=False, fullFindingClosed=False, ui05DeliveredStaleResultVerified=False)
    device['evidence'].extend([api.rel(path) for path in (summary_path, review_path, export_path, tar_path, previous_path, R / previous['archive'], install_path, B / 'round8-validation-92-artifacts.json')])
    notes = {
        91: 'Round8 #91 AndroidTest编译因assertDoesNotExist旧import未解析而exit1；1127输入verify三数组空，app assemble为UP-TO-DATE，业务0、不读旧XML赋PASS。',
        92: 'Round8 #92 移除该旧import及同断言调用的冗余val _绑定后构建exit0；1127输入verify三数组空，源码ZIP1129项逐项哈希及APK真实DEX class_defs核对，app/test归档与安装哈希一致；只属构建安装前置，不计设备业务PASS。',
        93: 'Round8 #93 绑定#92 APK的真实Compose文件夹选择器8/8方法通过；8独立UUID、8业务JSON、16生命周期报告与target DataStore落盘读回逐一核对，完成提交仅两例各一次updateData/serializer writeTo与GoBack命令；其余禁止提交。8方法不等于8发现，UI05只主动取消，迟到结果交付未验证；不外推物理写次数、NavDisplay真实pop或完整导航，未假定host/device同钟。',
        94: 'Round8 #94 新落地UI08/SCN11五个AndroidTest输入，1132输入verify三数组空；Matroska测试405:7尾Unit产生Expression is unused，被-Werror阻断exit1，业务0、无新完整验证APK对。',
        95: 'Round8 #95 仅删除该尾Unit后构建exit0，1132输入verify三数组空，源码ZIP1134项、APK哈希/真实DEX class_defs及两MKA资产核对，app/test实际安装哈希一致；只登记构建归档安装前置，不读取或预记#96/#97设备业务，业务0。',
    }
    records = {**builds, 93: device}
    history = model.setdefault('round8Review', {})
    for number in (91, 92, 93, 94, 95):
        record = records[number]
        record['detail'] = notes[number]
        _upsert(api.BATCHES, record)
        _upsert(history.setdefault('folder93DeviceHistory' if number == 93 else 'validationBuild91Through95History', []), record)
    item_notes = {
        'WEBDAV-UI-07': 'Round8 #93 文件夹选择器5个ui07方法及1个健康提交control共6/6设备组件通过，真实Compose点击、UUID target DataStore完成更新/serializer writeTo/归档读回及GoBack命令已核对；绑定#92 APK。仅所列加载、失败禁止提交及重复提交窗口，不外推物理写次数、NavDisplay实际pop或完整导航，fullFindingClosed=false。',
        'WEBDAV-UI-05': 'Round8 #93 文件夹选择器两ui05方法2/2设备组件通过，旧child成功/失败请求的主动取消、parent成功和零target提交已核对；仅主动取消，deliveredStaleResultVerified=false，不能升级迟到结果交付或全部入口结论。保留#86既有范围，fullFindingClosed=false。',
    }
    for key, note in item_notes.items():
        item = items[key]
        selected = [case for case in device['cases'] if case['test'].startswith('ui07_') or case['test'] == 'control_successfullyLoadedChildCommitsRealTarget'] if key == 'WEBDAV-UI-07' else [case for case in device['cases'] if case['test'].startswith('ui05_')]
        assert len(selected) == (6 if key == 'WEBDAV-UI-07' else 2) and all(case['passed'] for case in selected)
        run = {name: deepcopy(value) for name, value in device.items() if name not in ('evidence', 'cases', 'caseEvidence')}
        run.update(cases=selected, detail=note, findingIds=[key], attachedMethods=len(selected), passedCount=len(selected), runnerReportedCount=device['reportedCount'])
        run['caseEvidence'] = [row for row in review['records'] if (row['case'].startswith('WEBDAV-UI-07') or row['case'] == 'control-loaded-child-commit') == (key == 'WEBDAV-UI-07')]
        api.attach(item, run, device['evidence'], True)
        assessment = item['currentAssessment']
        if note not in assessment['detail']:
            assessment['detail'] += ' ' + note
        assessment['fullFindingClosed'] = False
        if key == 'WEBDAV-UI-07':
            item['status'] = 'fixed_device_component_regression_passed_additional_checks_pending'
    for key, previous_item in before_items.items():
        current = items[key]
        if key not in item_notes:
            assert current == previous_item, key
            continue
        allowed = {'deviceEvidence', 'deviceRuns', 'currentAssessment', 'registrationHistory'} | ({'status'} if key == 'WEBDAV-UI-07' else set())
        assert all(current.get(field) == value for field, value in previous_item.items() if field not in allowed), key
        assert set(current) - set(previous_item) <= allowed, key
        assert current['currentAssessment']['detail'].startswith(previous_item['currentAssessment']['detail'])
        assert all(value in current['deviceEvidence'] for value in previous_item.get('deviceEvidence', []))
        assert all(value in current['deviceRuns'] or any(entry['field'] == 'deviceRuns' and entry['record'] == value for entry in current.get('registrationHistory', [])) for value in previous_item.get('deviceRuns', []))
    return [notes[number] for number in (91, 92, 93, 94, 95)]
