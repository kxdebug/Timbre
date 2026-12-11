"""Register only archived Round8 #84–90 component evidence; no build/device/apply."""
from __future__ import annotations

import hashlib
import io
import json
from pathlib import PurePosixPath
import re
import struct
import tarfile
import uuid
import zipfile

from PIL import Image


PACKAGE = 'app.timbre.audiobook.validation'
COVER = 'app/src/androidTest/kotlin/voice/app/CoverSaveRegressionDeviceTest.kt'
APP_HASH = '0d1cd3cf01f398ed416df09cdf7e466a829af009a09fabfbd8bced5c623b87ba'
TEST_HASHES = {84: '0792fb5a2d88a094addf8dc8fdce95390de14037716b1c66c053554af62987d4', 88: '9941b262624cef6b535c7c9e40215399b04ed07cc70312c3df0ca995e7d0fad1'}
LABELS = {84: 'round8-device-candidates-build-84', 85: 'round8-device-cover-healthy-85', 86: 'round8-device-webdav-browse-86', 87: 'round8-device-scanner-registration-87', 88: 'round8-cover-path-build-88', 89: 'round8-device-cover-healthy-89', 90: 'round8-device-cover-failures-90'}


def _binary(api, path, expected):
    data = path.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    assert digest == expected, api.rel(path)
    api.INPUTS[api.rel(path)] = {'path': api.rel(path), 'bytes': len(data), 'sha256': digest}
    return data


def _dex_definitions(path):
    definitions = set()
    with zipfile.ZipFile(path) as archive:
        for name in archive.namelist():
            if not re.fullmatch(r'classes\d*\.dex', name):
                continue
            data = archive.read(name)
            assert data.startswith(b'dex\n')
            string_count, string_offset, type_count, type_offset = struct.unpack_from('<4I', data, 56)
            strings = []
            for index in range(string_count):
                offset = struct.unpack_from('<I', data, string_offset + index * 4)[0]
                while data[offset] & 128:
                    offset += 1
                offset += 1
                strings.append(data[offset:data.index(b'\x00', offset)])
            types = [strings[struct.unpack_from('<I', data, type_offset + index * 4)[0]] for index in range(type_count)]
            count, offset = struct.unpack_from('<2I', data, 96)
            for index in range(count):
                definitions.add(types[struct.unpack_from('<I', data, offset + index * 32)[0]].decode('ascii'))
    return definitions


def _build(api, base, logs, number, note):
    label = LABELS[number]
    meta_path, raw_path = logs / (label + '.json'), logs / (label + '.log')
    meta, raw = api.load(meta_path), api.text(raw_path)
    verify_path = base / (label + '-source-verification.json')
    verification = api.load(verify_path)
    assert verification['sourceInputs'] == api.rel(base / (label + '-source-inputs.json'))
    inputs = api.load(api.R / verification['sourceInputs'])
    assert verification['passed'] and verification['checkedFiles'] == 1125
    assert all(verification[key] == [] for key in ('changed', 'added', 'removed'))
    input_rows = {row['path']: row for row in inputs['files']}
    assert len(inputs['files']) == len(input_rows) == 1125
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw
    assert '> Task :app:compileFreeDebugAndroidTestKotlin\n' in raw
    assert '> Task :app:assembleFreeDebugAndroidTest\n' in raw
    assert '> Task :app:assembleFreeDebug' + (' UP-TO-DATE' if number == 88 else '') + '\n' in raw
    manifest_path = base / f'round8-validation-{number}-artifacts.json'
    manifest = api.load(manifest_path)
    assert manifest['buildMetadata'] == api.rel(meta_path)
    source_path = api.R / manifest['sourceArchive']
    _binary(api, source_path, manifest['sourceArchiveSha256'])
    rows = {row['path']: row for row in manifest['files']}
    assert len(rows) == len(manifest['files']) == 1127
    assert set(rows) - set(input_rows) == {'AGENTS.md', 'docs/architecture.md'}
    assert not set(input_rows) - set(rows)
    sources = {}
    with zipfile.ZipFile(source_path) as archive:
        for path, row in rows.items():
            data = archive.read(path)
            assert len(data) == row['bytes'] and hashlib.sha256(data).hexdigest() == row['sha256']
            if path in input_rows:
                assert row['sha256'] == input_rows[path]['sha256']
            if path.endswith('.kt') and any(key in path for key in ('CoverSaveRegression', 'WebDavBrowseTiming', 'ScannerRegistration')):
                sources[path.rsplit('/', 1)[-1]] = data.decode('utf-8-sig')
    install_path = logs / f'round8-validation-{number}-install.json'
    install = api.load(install_path)
    assert install['passed'] and install['sourceArchiveSha256'] == manifest['sourceArchiveSha256']
    assert all(row['exitCode'] == 0 for row in install['commands'])
    installed = {row['package']: row for row in install['artifacts']}
    artifacts = {row['package']: row for row in manifest['artifacts']}
    assert set(artifacts) == {PACKAGE, PACKAGE + '.test'}
    evidence = [api.rel(meta_path), api.rel(raw_path), api.rel(verify_path), verification['sourceInputs'], api.rel(manifest_path), api.rel(source_path), api.rel(install_path)]
    for package, row in artifacts.items():
        assert row['sha256'] == (APP_HASH if package == PACKAGE else TEST_HASHES[number])
        _binary(api, api.R / row['path'], row['sha256'])
        assert installed[package]['path'] == row['path']
        assert installed[package]['sha256'] == installed[package]['installedSha256'] == row['sha256']
        definitions = _dex_definitions(api.R / row['path'])
        assert len(definitions) == installed[package]['definedClassCount']
        assert set(installed[package]['requiredClassDefinitionsPresent']) <= definitions
        assert "package: name='" + package + "'" in api.text(api.R / row['badging'])
        evidence += [row['path'], row['badging']]
    run = {'label': label, 'review': api.REVIEW, 'round': 8, 'kind': 'build_or_task_prerequisite', 'exitCode': 0, 'businessTestsExecuted': 0, 'sourceVerification': verification, 'sourceArchiveFiles': 1127, 'dexClassDefinitionsVerified': True, 'detail': note, 'evidence': evidence}
    return run, artifacts, rows, sources


def _archive(api, base, label):
    path = base / (label + '-device-evidence.json')
    manifest = api.load(path)
    archive_path = api.R / manifest['archive']
    _binary(api, archive_path, manifest['sha256'])
    assert manifest['exitCode'] == 0 and manifest['stderr'] == '' and archive_path.stat().st_size == manifest['bytes']
    listing = {row['name']: row for row in manifest['entries']}
    with tarfile.open(archive_path) as archive:
        members = {member.name: member for member in archive.getmembers()}
        assert set(members) == set(listing)
        assert all(member.size == listing[name]['bytes'] and member.isfile() == listing[name]['regularFile'] for name, member in members.items())
    return manifest, set(listing), [api.rel(path), api.rel(archive_path)]


def _member(archive, row):
    member = archive.getmember(row['member'])
    assert member.isfile()
    data = archive.extractfile(member).read()
    assert hashlib.sha256(data).hexdigest() == row['sha256']
    if 'bytes' in row:
        assert len(data) == row['bytes']
    if 'value' in row:
        assert json.loads(data) == row['value']
    if 'observation' in row:
        assert data.decode('utf-8') == row['observation']
    if 'text' in row:
        assert data.decode('utf-8') == row['text']
    return data


def _new_uuid(root, names):
    run_id = PurePosixPath(root).name
    assert str(uuid.UUID(run_id, version=4)) == run_id
    assert not any(name == root or name.startswith(root + '/') for name in names)
    return run_id


def _device(api, logs, number, count, build, artifacts, note):
    label = LABELS[number]
    run = api.device(logs / (label + '.txt'))
    meta = api.load(logs / (label + '.json'))
    summary_path = logs / (label + '.summary.json')
    summary = api.load(summary_path)
    assert not meta['timedOut'] and run['completeRun'] and run['reportedCount'] == len(run['cases']) == count
    assert summary['completeRunnerResult'] and not summary['processCrashed'] and summary['reportedCases'] == summary['expectedCases'] == count
    assert [(case['class'], case['test'], case['passed']) for case in run['cases']] == [(case['class'], case['test'], case['passed']) for case in summary['cases']]
    assert set(run['installedApks']) == set(artifacts)
    for package, value in run['installedApks'].items():
        assert value['sha256'] == artifacts[package]['sha256']
        assert artifacts[package]['path'] in value['matchingArchivedApks']
        assert value['matchingArchivedApks']
        for archived_path in value['matchingArchivedApks']:
            _binary(api, api.R / archived_path, value['sha256'])
    if number == 85:
        assert not meta['passed'] and meta['testsPassed'] is None and run['passedCount'] == 0
        assert 'CoverSaveDeviceFixture.<init>(CoverSaveRegressionDeviceTest.kt:228)' in run['cases'][0]['failure']
        run['cases'][0]['classification'] = 'fixture_precondition_failed'
        run.update(kind='device_fixture_precondition', classification='fixture_precondition_failed', businessTestsExecuted=0, freshBusinessEvidenceFiles=0)
    else:
        assert meta['passed'] and meta['testsPassed'] == run['passedCount'] == count
        assert all(case['passed'] for case in run['cases'])
    run.update(round=8, device='MuMu Android12/API32', artifactBatch=build['label'], sourceVerification=build['sourceVerification'], detail=note, fullFindingClosed=False)
    for path in build['evidence'] + [api.rel(summary_path)]:
        api.add(run['evidence'], path)
    return run


def _browse(api, run, checked, export, old):
    assert checked['archive'] == export['archive'] and checked['archiveSha256'] == export['sha256']
    assert checked['runnerTests'] == checked['independentRunIds'] == checked['newCaseJson'] == 6 and checked['newLifecycleJson'] == 12
    ids, cases, reviewed_names = set(), set(), set()
    with tarfile.open(api.R / export['archive']) as archive:
        for row in checked['records']:
            _member(archive, row)
            value = row['value']
            root = str(PurePosixPath(row['member']).parent.parent)
            run_id = _new_uuid(root, old)
            assert value['runId'] == run_id and run_id not in ids and row['absentFromPrior85Archive']
            ids.add(run_id)
            assert value['runLabel'] == run['label'] and value['package'] == PACKAGE
            reviewed_names.add(row['member'])
            for field in ('browserLifecycle', 'ownerLifecycle', 'persistedServerFile'):
                _member(archive, row[field])
                reviewed_names.add(row[field]['member'])
            browser, owner = row['browserLifecycle']['value'], row['ownerLifecycle']['value']
            assert browser['runId'] == owner['runId'] == run_id and browser['runLabel'] == owner['runLabel'] == run['label']
            assert all(browser[key] for key in ('passed', 'borrowedOwnerClosed', 'uiUnmounted', 'browseGraphRestored', 'browserJobCompleted', 'browserJobCancelled'))
            assert browser['browserJobActive'] is False and browser['unknownBrowserOwner'] is False and 'failure' not in browser
            assert browser['borrowedOwnerLifecycle'] == '../lifecycle.json'
            assert all(not gate['timedOut'] and gate['arrived'] and gate['dispatcherReturned'] and gate['requestCount'] == 1 for gate in browser['gates'])
            assert all(owner[key] for key in ('passed', 'graphRestored', 'httpDispatcherStopped', 'serverClosed', 'databaseClosed'))
            assert owner['unknownOwner'] is None and 'failure' not in owner and len(owner['jobs']) == 6
            assert all(job['completed'] and job['cancelled'] and not job['active'] for job in owner['jobs'])
            disk = json.loads(_member(archive, row['persistedServerFile']))
            assert len(disk) == row['persistedServerFile']['rows'] == 1 and disk[0]['id'] == value['serverId']
            assert disk[0]['baseUrl'].rstrip('/') == value['root'] and disk[0]['encryptedPassword']
            requests, key = value['requests'], value['case']
            assert key not in cases
            cases.add(key)
            assert all(request['withinConfiguredRoot'] and request['authorizationMatchesSyntheticCredentials'] and request['method'] == 'PROPFIND' for request in requests)
            root_path = requests[0]['path']
            if key == 'WEBDAV-UI-06-root-boundary':
                assert len(requests) == 1 and value['preparations'] == []
                assert value['values'] == {'upClicks': 3, 'requestsBefore': 1, 'requestsAfter': 1, 'outsideRootRequests': 0}
            elif key == 'control-child-parent':
                assert [request['path'] for request in requests] == [root_path, root_path + '/sub', root_path]
                assert value['values']['parentRequests'] == 1
            else:
                facts = value['values']
                assert facts['oldJobCompleted'] and facts['oldJobCancelled'] and facts['oldDispatcherReturned']
                assert facts['deliveredStaleResultVerified'] is False
                failed_parent = 'parent-auth-failure' in key
                assert facts['parentStatus'] == (403 if failed_parent else 207) and facts['oldPlannedStatus'] == (500 if key.endswith('old-failure') else 207)
                assert value['error'] == ('Auth' if failed_parent else None) and value['path'] == value['root'] + ('/sub' if failed_parent else '')
                assert value['entries'] == (['slow-child'] if failed_parent else ['sub', 'parent-current.mp3'])
                assert [request['path'] for request in requests] == [root_path, root_path + '/sub', root_path + '/sub/slow-child', root_path]
            assert not value['loading'] and value['values']['outsideRootRequests'] == 0
            assert all(preparation['action'] == 'invalidateListingsForServer' and preparation['serverId'] == value['serverId'] for preparation in value['preparations'])
        expected = {'WEBDAV-UI-06-root-boundary', 'control-child-parent'} | {'WEBDAV-UI-05-parent-' + parent + '-old-' + outcome for parent in ('success', 'auth-failure') for outcome in ('success', 'failure')}
        assert cases == expected and len(ids) == 6
        fresh_json = {member.name for member in archive.getmembers() if member.isfile() and member.name not in old and member.name.startswith('files/validation-evidence/webdav-ui-timing/') and member.name.endswith('.json') and '/files/' not in member.name}
        assert fresh_json == {name for name in reviewed_names if '/files/' not in name}
    run.update(mappedFindingIds=['WEBDAV-UI-05', 'WEBDAV-UI-06'], independentRunIds=6, lifecycleReports=12, browserJobsPerReport=1, borrowedOwnerJobsPerReport=6, deliveredStaleResultVerified=False, backupSelectorCovered=False, reviewedArtifactMembers=checked['records'])


def _registration(api, run, checked, export, old):
    assert checked['archive'] == export['archive'] and checked['archiveSha256'] == export['sha256']
    assert checked['runnerTests'] == checked['independentRunIds'] == checked['lifecycleReports'] == 1 and checked['stages'] == 4
    with tarfile.open(api.R / export['archive']) as archive:
        fresh = {member.name for member in archive.getmembers() if member.isfile() and member.name not in old and member.name.startswith('files/validation-evidence/scanner-registration/')}
        assert fresh == {row['member'] for row in checked['records']} and len(fresh) == 5
        roots = {str(PurePosixPath(name).parent) for name in fresh}
        assert len(roots) == 1
        root = roots.pop()
        run_id = _new_uuid(root, old)
        for row in checked['records']:
            text = _member(archive, row).decode('utf-8')
            case = PurePosixPath(row['member']).stem
            assert row['absentFromPrior86Archive'] and 'setRunLabel=' + run['label'] + ';' in text and 'run=' + run_id + ';' in text and 'package=' + PACKAGE + ';' in text
            if case == 'lifecycle':
                assert all(value in text for value in ('state=Released', 'unknownOwners=[]', 'errors=[]', 'registration-ancillary-isolation=PASSED', 'case-owned-900-100-grants=RELEASED', 'room=RELEASED'))
                assert text.count('active=false,cancelled=true,completed=true') == 4
                continue
            active, complete, reads = {'healthy-both': (True, True, True), 'lost-A-grant': (True, False, False), 'removed-A-registration': (False, True, False), 're-registered-A': (True, True, True)}[case]
            assert 'aActive=' + str(active).lower() in text and 'bActive=true' in text and 'complete=' + str(complete).lower() in text
            assert 'aPosition=42000; bPosition=17000;' in text and 'scannerErrors={}' in text
            assert 'targetUid=10056; controlUid=10057;' in text
            assert int(re.search(r'aChildDelta=(\d+)', text)[1]) == (2 if reads else 0) and 'bChildDelta=2;' in text
            persisted = text.split('persisted=', 1)[1].split(';', 1)[0]
            assert '/tree/100:read=true' in persisted and ('/tree/900:read=true' in persisted) == reads
            for field, expected_a in (('registered', case != 'removed-A-registration'), ('resolved', reads), ('unresolved', case == 'lost-A-grant')):
                value = text.split(field + '=', 1)[1].split(';', 1)[0]
                assert ('/tree/900' in value) == expected_a
    run.update(mappedFindingIds=['SCN-04'], independentRunIds=1, stages=4, junitMethods=1, registeredJobs=4, lifecycleReports=1, seededChapterMetadata=True, coverInputsEmpty=True, reviewedArtifactMembers=checked['records'])


def _cover(api, run, rows, export, old, prior_label):
    assert len(rows) == run['reportedCount']
    with tarfile.open(api.R / export['archive']) as archive:
        members = {member.name: member for member in archive.getmembers()}
        fresh_events = {name for name, member in members.items() if member.isfile() and name not in old and re.fullmatch(r'files/audit-evidence/set03-cover-save/[0-9a-f-]{36}/events\.txt', name)}
        assert fresh_events == {row['events']['member'] for row in rows}
        for row in rows:
            assert row['label'] == run['label'] and row['archive'] == export['archive'] and row['archiveSha256'] == export['sha256']
            assert row['absentFromPriorArchive'] == prior_label
            root = str(PurePosixPath(row['events']['member']).parent)
            assert _new_uuid(root, old) == row['runId']
            text = _member(archive, row['events']).decode('utf-8')
            parsed = list(re.finditer(r'^t=(\d+) pid=(\d+) runLabel=([^ ]+) phase=([^\n]+)\n(.*?)(?=^t=|\Z)', text, re.M | re.S))
            assert parsed and ''.join(match[0] for match in parsed) == text and all(match[3] == run['label'] for match in parsed)
            assert [int(match[1]) for match in parsed] == sorted(int(match[1]) for match in parsed)
            phases, values = [match[4] for match in parsed], {match[4]: match[5].strip() for match in parsed}
            assert phases == row['phases'] and phases[-1] == 'fixture-resources-closed' and 'isOpen=false' in values[phases[-1]]
            assert 'test-failed' not in phases and 'fixture-resources-close-failed' not in phases
            assert phases.count('all-oracles-reached') == 1 and values['all-oracles-reached'] == row['case']
            assert 'uuid=' + row['runId'] in values['fixture-created'] and 'package=' + PACKAGE in values['fixture-created']
            assert 'filesDir=/data/user/0/' + PACKAGE + '/files' in values['fixture-created'] and 'canonicalFilesDir=/data/data/' + PACKAGE + '/files' in values['fixture-created']
            assert _member(archive, row['database']).startswith(b'SQLite format 3\x00')
            assert len(row['pngs']) == 1
            for png in row['pngs']:
                data = _member(archive, png)
                with Image.open(io.BytesIO(data)) as image:
                    assert image.size == (2, 2) and list(image.convert('RGBA').getdata()) == [tuple(png['rgba'])] * 4
            for marker in row['markers']:
                assert _member(archive, marker) == b''
            expected_files = {row['events']['member'], row['database']['member']} | {value['member'] for value in row['pngs'] + row['markers']}
            if row['blocker']:
                assert _member(archive, row['blocker']) == b'SET03 real output-directory blocker'
                expected_files.add(row['blocker']['member'])
            assert {name for name, member in members.items() if member.isfile() and name.startswith(root + '/')} == expected_files
            if row['case'] == 'healthy-commit-order':
                assert row['pngs'][0]['rgba'] == [0, 0, 255, 255] and len(row['markers']) == 1 and '/bookCoversUserChosen/' in row['markers'][0]['member']
                assert phases.index('before-real-commit') < phases.index('real-commit-returned-before-cover-cleanup') < phases.index('all-oracles-reached')
                assert 'independentCoverPath=' in values['real-commit-returned-before-cover-cleanup'] and 'isFile=true' in values['before-real-commit'] and row['blocker'] is None
            else:
                assert row['pngs'][0]['rgba'] == [255, 0, 0, 255] and 'failure-state-after' in phases
                if row['case'] == 'sqlite-commit-failure':
                    assert phases.count('fixture-only-trigger-sql') == 2 and 'before-real-commit' in phases and 'real-commit-returned-before-cover-cleanup' not in phases
                    assert 'SET03_FIXTURE_DATABASE_COMMIT_REJECTED' in values['save-outcome'] and 'android.database.sqlite.SQLiteConstraintException' in values['save-outcome']
                    assert {PurePosixPath(marker['member']).parent.name for marker in row['markers']} == {'bookCoversGenerated', 'bookCoversUserChosen'}
                    assert 'pixels=[-16776961, -16776961, -16776961, -16776961]' in values['before-real-commit']
                else:
                    assert row['case'] == 'output-io-failure' and row['blocker'] is not None and 'before-real-commit' not in phases
                    assert 'java.io.FileNotFoundException' in values['save-outcome'] or 'java.io.IOException' in values['save-outcome']
                    assert row['pngs'][0]['member'].endswith('/old-cover.png') and len(row['markers']) == 1 and '/bookCoversGenerated/' in row['markers'][0]['member']
    run.update(mappedFindingIds=['SET-03'], independentRunIds=len(rows), reviewedArtifactMembers=rows, encoderFalseDeviceCovered=False, coverEditUiCovered=False)


def register(api, model, items) -> list[str]:
    base = api.R / '.device-validation/review-fixes-20261207'
    logs = base / 'logs'
    part = api.R / 'docs/validation-2026-12-07/parts/device-components-round8-84-90.md'
    api.text(part)
    notes = {
        84: 'Round8 #84候选构建app/test assemble通过，1125输入集合及内容无漂移、1127源码归档逐成员哈希和实际DEX class_defs核验，安装后两包hash绑定；构建/类存在不计业务通过。',
        85: 'Round8 #85绑定#84，封面唯一方法在CoverSaveDeviceFixture第228行路径前置断言FAIL，业务0；未建业务UUID/Room或调用CoverSaver，累计tar与#78完全相同，无新增业务文件。该失败保留。',
        86: 'Round8 #86绑定#84，真实Compose浏览Screen→VM→Library→Client、独立DataStore/Keystore及loopback HTTP 6/6；四个UI05主动取消组合、UI06配置根up三次仍单一初始请求、child→parent控制。A已完成且取消后B成功/Auth，最后才释放A dispatcher；deliveredStaleResultVerified=false，非送达VM的旧结果或备份目录选择器。6UUID、6业务JSON、12生命周期；浏览Job及借用owner六Jobs停止，UI卸载/图恢复后关闭。仅已知owner串行，10秒仅join，不保证整体硬时限、多线程close或全部入口。',
        87: 'Round8 #87绑定#84，SAF双注册根1/1方法含四顺序阶段：双授权→A失授权仍active→移除A注册才inactive→恢复注册active；B一直active，位置42000/17000和完整DAO行/currentChapter保持。普通UID10056与provider10057分开、真实persisted grants/snapshot/scan/Room；生命周期四Jobs停止、Room关闭、仅900/100授权释放。章节metadata预置、CoverScanner空输入，不是新媒体解析/封面/完整导入导航。',
        88: 'Round8 #88仅修封面测试路径夹具：canonical filesDir基准及实际路径记录；1125输入无漂移、1127归档仅该测试不同，app UP-TO-DATE且与84同hash，test Kotlin/打包执行并安装核hash。保留85失败，不改生产CoverSaver。',
        89: 'Round8 #89绑定#88，封面健康1/1：真实完整蓝PNG及独立SQLite可见的Room提交先于旧图清理，最终仅蓝图及user marker；新UUID事件和文件hash/PNG像素核验，db.close返回且!isOpen。仅组件，encoder=false设备分支、编辑UI、进程死亡/断电仍未覆盖。',
        90: 'Round8 #90绑定#88，真实输出I/O失败和私有SQLite触发器拒绝真实DAO提交2/2；旧完整红图、完整行/cache/marker保留，新蓝PNG清理，阻塞文件保留；两个新UUID、真实PNG/DB/marker及关闭事件核验。不是encoder=false设备证据，原94项不闭环。',
    }
    builds, artifacts, source_rows, sources = {}, {}, {}, {}
    for number in (84, 88):
        builds[number], artifacts[number], source_rows[number], sources[number] = _build(api, base, logs, number, notes[number])
        api.add(builds[number]['evidence'], api.rel(part))
    assert set(source_rows[84]) == set(source_rows[88])
    assert [path for path in source_rows[84] if source_rows[84][path]['sha256'] != source_rows[88][path]['sha256']] == [COVER]
    old_cover, new_cover = sources[84]['CoverSaveRegressionDeviceTest.kt'], sources[88]['CoverSaveRegressionDeviceTest.kt']
    assert old_cover.splitlines()[227].strip() == 'check(it.canonicalFile == it.absoluteFile)'
    assert 'private val filesRoot = target.filesDir.canonicalFile' in new_cover and 'File(filesRoot, "audit-evidence/set03-cover-save")' in new_cover
    assert 'check(!it.exists() && it.mkdir())' in new_cover and 'db.close()\n      check(!db.isOpen)' in new_cover
    assert all(value in new_cover for value in ('assertEquals(before.content, afterContent', 'assertEquals(before.content, contents.get(id)', 'assertEquals(before.markers, afterMarkers', 'independentCoverPath', 'CREATE TRIGGER'))
    browse_source = sources[84]['WebDavBrowseTimingRegressionDeviceTest.kt']
    position = browse_source.index('private fun assertParentWins(')
    for value in ('up()', 'awaitJob(oldJob)', 'assertTrue(oldJob.isCancelled', 'parent.release()', 'awaitJob(parentJob)', 'assertParentOutcome(parentAuthFailure)', 'old.release()', 'assertTrue(oldJob.isCompleted && oldJob.isCancelled)'):
        position = browse_source.index(value, position) + len(value)
    fixture_source = sources[84]['WebDavBrowseTimingDeviceFixtures.kt']
    assert fixture_source.index('check(uiUnmounted)') < fixture_source.index('isolated.close()')
    assert 'retain isolated dependencies' in fixture_source and 'withTimeout(10_000)' in fixture_source
    registration_source = sources[84]['ScannerRegistrationRegressionDeviceTest.kt']
    assert all(value in registration_source for value in ('bookContentDao().all()', 'assertEquals(a.copy(isActive = aActive), rows[a.id])', 'assertEquals(a.currentChapter', 'scanAndObserve("lost-A-grant"', 'scanAndObserve("removed-A-registration"'))
    grant_source = sources[84]['ScannerRegistrationDeviceFixtures.kt']
    assert all(value in grant_source for value in ('dropShellPermissionIdentity()', 'MANAGE_DOCUMENTS', 'assertDenied(a)', 'catch (_: SecurityException)', 'assertGrants(emptySet())'))
    landing_path = logs / 'round8-device-candidates-84/landing.json'
    landing = api.load(landing_path)
    assert len(landing['newKotlinFiles']) == 6
    _binary(api, api.R / landing['archive'], landing['archiveSha256'])
    for row in landing['newKotlinFiles']:
        assert source_rows[84][row['target']]['sha256'] == row['targetSha256']
    assert source_rows[84][landing['provider']['path']]['sha256'] == landing['provider']['afterSha256']
    for path in (api.rel(landing_path), landing['archive']):
        api.add(builds[84]['evidence'], path)
    browse_review_path = logs / 'round8-device-86-87-evidence-review.json'
    cover_review_path = logs / 'round8-device-cover-89-90-evidence-review.json'
    checked, cover_checked = api.load(browse_review_path), api.load(cover_review_path)
    assert checked['passed'] and checked['artifactLabel'] == 'round8-validation-84'
    assert cover_checked['passed'] and cover_checked['artifactLabel'] == 'round8-validation-88' and cover_checked['runnerTests'] == cover_checked['independentRunIds'] == 3
    runs = {84: builds[84], 88: builds[88]}
    previous, old_names, previous_evidence = _archive(api, base, 'round8-device-webdav-timing-78')
    for number in range(84, 91):
        if number in (84, 88):
            api.BATCHES.append(runs[number])
            continue
        build_number = 84 if number < 88 else 88
        count = {85: 1, 86: 6, 87: 1, 89: 1, 90: 2}[number]
        run = _device(api, logs, number, count, builds[build_number], artifacts[build_number], notes[number])
        export, names, evidence = _archive(api, base, LABELS[number])
        for path in evidence + previous_evidence + [api.rel(part)]:
            api.add(run['evidence'], path)
        if number == 85:
            assert export['sha256'] == previous['sha256'] and export['bytes'] == previous['bytes'] and names == old_names
            run['mappedFindingIds'] = ['SET-03']
        elif number == 86:
            _browse(api, run, checked['browse'], export, old_names)
        elif number == 87:
            _registration(api, run, checked['registration'], export, old_names)
        else:
            rows = [row for row in cover_checked['records'] if row['label'] == run['label']]
            _cover(api, run, rows, export, old_names, LABELS[87 if number == 89 else 89])
        if number in (86, 87, 89, 90):
            source_review = browse_review_path if number in (86, 87) else cover_review_path
            api.add(run['evidence'], api.rel(source_review))
            run['limits'] = checked['limits'] if number in (86, 87) else cover_checked['limits']
        run['attribution'] = {'primary': 'raw runner + installed APK hashes + reviewed member hashes + fresh label/UUID path difference', 'hostDeviceClockEqualityAssumed': False, 'cumulativeArchiveCountedAsNew': False}
        runs[number] = run
        previous, old_names, previous_evidence = export, names, evidence
    assert len({row['runId'] for row in cover_checked['records']}) == 3
    review = model.setdefault('round8Review', {})
    fields = {84: 'deviceCandidatesBuild84', 85: 'coverFixturePrecondition85', 86: 'deviceWebDavBrowse86', 87: 'deviceScannerRegistration87', 88: 'coverFixtureBuild88', 89: 'deviceCoverHealthy89', 90: 'deviceCoverFailures90'}
    for number, field in fields.items():
        review[field] = runs[number]
        api.add(review.setdefault('regressionBatches', []), runs[number]['label'])
    for number in (85, 86, 87, 89, 90):
        run = runs[number]
        for finding in run['mappedFindingIds']:
            if number == 86:
                prefix = 'ui05_' if finding == 'WEBDAV-UI-05' else 'ui06_'
                selected = [case for case in run['cases'] if case['test'].startswith(prefix) or case['test'].startswith('control_')]
            else:
                selected = run['cases']
            assert selected
            attached = {key: value for key, value in run.items() if key not in ('evidence', 'cases', 'reviewedArtifactMembers')}
            attached.update(cases=selected, mappedFindingIds=[finding])
            api.attach(items[finding], attached, run['evidence'], True)
    for finding, numbers in (('WEBDAV-UI-05', (86,)), ('WEBDAV-UI-06', (86,)), ('SCN-04', (87,)), ('SET-03', (85, 88, 89, 90))):
        item = items[finding]
        status = 'fixed_device_component_regression_passed_additional_checks_pending'
        if item['status'] != status:
            api.add(item.setdefault('reviewHistory', []), {'review': api.REVIEW, 'changes': {'status': {'before': item['status'], 'after': status}}})
            item['status'] = status
        assessment = item.setdefault('currentAssessment', {'detail': ''})
        for number in numbers:
            if notes[number] not in assessment['detail']:
                assessment['detail'] = (assessment['detail'] + ' ' + notes[number]).strip()
        assessment.update(review=api.REVIEW, completedWithinReportedScope=finding != 'SET-03', fullFindingClosed=False)
        if finding == 'SET-03':
            assessment['encoderFalseDeviceCovered'] = False
    return list(notes.values())
