"""Register only archived Round8 #96–97; never build, run devices or apply ledgers."""
from __future__ import annotations

import base64
from collections import Counter
import hashlib
import io
import json
from pathlib import PurePosixPath
import re
import tarfile
import uuid
import zipfile

from PIL import Image


PACKAGE = 'app.timbre.audiobook.validation'
DEFAULT_MAX_BYTES = 1073741824
LABELS = {96: 'round8-device-scanner-matroska-96', 97: 'round8-device-webdav-cache-97'}


def _binary(api, path, expected):
    data = path.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    assert digest == expected, api.rel(path)
    api.INPUTS[api.rel(path)] = {'path': api.rel(path), 'bytes': len(data), 'sha256': digest}
    return data


def _products(api, base, logs):
    path = base / 'round8-validation-95-artifacts.json'
    products = api.load(path)
    verify_path = base / 'round8-scanner-cache-build-95-source-verification.json'
    verification = api.load(verify_path)
    inputs = api.load(api.R / verification['sourceInputs'])
    assert verification['sourceInputs'] == api.rel(base / 'round8-scanner-cache-build-95-source-inputs.json')
    assert verification['passed'] and verification['checkedFiles'] == 1132
    assert all(verification[key] == [] for key in ('changed', 'added', 'removed'))
    input_rows = {row['path']: row for row in inputs['files']}
    assert len(input_rows) == len(inputs['files']) == 1132
    meta = api.load(api.R / products['buildMetadata'])
    raw_path = logs / 'round8-scanner-cache-build-95.log'
    raw = api.text(raw_path)
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw
    assert '> Task :app:assembleFreeDebug UP-TO-DATE\n' in raw and '> Task :app:compileFreeDebugAndroidTestKotlin\n' in raw
    install_path = logs / 'round8-validation-95-install.json'
    install = api.load(install_path)
    assert install['passed'] and install['sourceArchiveSha256'] == products['sourceArchiveSha256']
    assert all(row['exitCode'] == 0 for row in install['commands'])
    source_path = api.R / products['sourceArchive']
    _binary(api, source_path, products['sourceArchiveSha256'])
    source_rows = {row['path']: row for row in products['files']}
    assert len(source_rows) == len(products['files']) == 1134
    assert set(source_rows) - set(input_rows) == {'AGENTS.md', 'docs/architecture.md'} and not set(input_rows) - set(source_rows)
    sources, assets = {}, {}
    with zipfile.ZipFile(source_path) as archive:
        for name, row in source_rows.items():
            data = archive.read(name)
            assert len(data) == row['bytes'] and hashlib.sha256(data).hexdigest() == row['sha256']
            if name in input_rows:
                assert row['sha256'] == input_rows[name]['sha256']
            if name.endswith(('ScannerMatroskaRegressionDeviceTest.kt', 'WebDavCacheUsageRegressionDeviceTest.kt', 'WebDavCacheUsageDeviceFixtures.kt', 'WebDavCacheSettings.kt')):
                sources[name.rsplit('/', 1)[-1]] = data.decode('utf-8-sig')
            if name.startswith('app/src/androidTest/assets/scanner-matroska/'):
                assets[name.rsplit('/', 1)[-1]] = data
    assert 'DEFAULT_MAX_BYTES: Long = 1024L * 1024L * 1024L' in sources['WebDavCacheSettings.kt']
    assert sources['ScannerMatroskaRegressionDeviceTest.kt'].count('@Test') == 2
    assert sources['WebDavCacheUsageRegressionDeviceTest.kt'].count('@Test') == 2
    fixture = sources['WebDavCacheUsageDeviceFixtures.kt']
    assert all(value in fixture for value in ('CacheDataSink(cache,', 'storage?.release()', 'databaseOwner?.close()', 'check(cacheApplication.allDatabasesClosed())', 'check(graphMatches && uiUnmounted)'))
    evidence = [api.rel(path), api.rel(verify_path), verification['sourceInputs'], products['buildMetadata'], api.rel(raw_path), api.rel(install_path), api.rel(source_path)]
    installed = {row['package']: row for row in install['artifacts']}
    artifacts = {row['package']: row for row in products['artifacts']}
    expected = {PACKAGE: '0d1cd3cf01f398ed416df09cdf7e466a829af009a09fabfbd8bced5c623b87ba', PACKAGE + '.test': '27d42ea8ea74748598938da603afa602663ce8ca20ee823dd4c2f8137d67937d'}
    assert set(artifacts) == set(expected)
    for package, row in artifacts.items():
        assert row['sha256'] == expected[package]
        _binary(api, api.R / row['path'], row['sha256'])
        assert installed[package]['path'] == row['path'] and installed[package]['sha256'] == installed[package]['installedSha256'] == row['sha256']
        assert "package: name='" + package + "'" in api.text(api.R / row['badging'])
        evidence += [row['path'], row['badging']]
    with zipfile.ZipFile(api.R / artifacts[PACKAGE + '.test']['path']) as apk:
        for name, data in assets.items():
            assert apk.read('assets/scanner-matroska/' + name) == data
    return artifacts, verification, assets, evidence


def _archive(api, base, label):
    path = base / (label + '-device-evidence.json')
    exported = api.load(path)
    archive_path = api.R / exported['archive']
    _binary(api, archive_path, exported['sha256'])
    assert exported['exitCode'] == 0 and exported['stderr'] == '' and archive_path.stat().st_size == exported['bytes']
    listed = {row['name']: row for row in exported['entries']}
    with tarfile.open(archive_path) as archive:
        members = {member.name: member for member in archive.getmembers()}
        assert set(members) == set(listed)
        assert all(member.size == listed[name]['bytes'] and member.isfile() == listed[name]['regularFile'] for name, member in members.items())
    return exported, set(listed), [api.rel(path), api.rel(archive_path)]


def _member(archive, row, old):
    member = archive.getmember(row['member'])
    assert member.isfile() and member.name not in old
    data = archive.extractfile(member).read()
    assert len(data) == row['bytes'] and hashlib.sha256(data).hexdigest() == row['sha256']
    if 'value' in row:
        assert json.loads(data) == row['value']
    return data


def _new_uuid(root, old):
    run_id = PurePosixPath(root).name
    assert str(uuid.UUID(run_id, version=4)) == run_id
    assert not any(name == root or name.startswith(root + '/') for name in old)
    return run_id


def _matroska(api, archive, checked, old, assets):
    records = checked['records']
    fresh = {member.name for member in archive.getmembers() if member.isfile() and member.name not in old and re.fullmatch(r'files/validation-evidence/scanner-matroska/[0-9a-f-]{36}/events\.jsonl', member.name)}
    assert fresh == {row['events']['member'] for row in records} and len(fresh) == 2
    assert {row['case'] for row in records} == {'chapters-tags', 'embedded-cover'}
    authorization = 'Basic ' + base64.b64encode(b'synthetic-scn11-user:synthetic-scn11-password').decode('ascii')
    for record in records:
        root = str(PurePosixPath(record['events']['member']).parent)
        run_id = _new_uuid(root, old)
        assert run_id == record['runId']
        events = [json.loads(line) for line in _member(archive, record['events'], old).decode('utf-8').splitlines()]
        assert events == record['events']['events']
        assert all(row['setRunLabel'] == checked['label'] and row['uuid'] == run_id and row['package'] == PACKAGE and row['case'] == record['case'] for row in events)
        assert [row['elapsedMillis'] for row in events] == sorted(row['elapsedMillis'] for row in events)
        counts = Counter(row['event'] for row in events)
        assert all(counts[name] == 1 for name in ('begin', 'asset', 'local-healthy', 'remote-start', 'seek-control', 'requests-verified', 'remote-result', 'closing'))
        details = {row['event']: row['detail'] for row in events}
        assert events[-1]['event'] == 'closing'
        assert all(value in details['closing'] for value in ('result=ASSERTIONS_SATISFIED', 'lifecycle=RELEASED', 'credential-resolver=cancelled=true,completed=true', 'unknownOwners=[]', 'openReaders=0', 'error=null'))
        assert all(value in details['seek-control'] for value in ('position=64', 'length=16', 'exactBytes=true', 'ranges=[bytes=64-79]', 'code=206', 'contentLength=16'))
        media = _member(archive, record['media'], old)
        media_name = PurePosixPath(record['media']['member']).name
        assert media == assets[media_name]
        for row in events:
            if row['event'] != 'request':
                continue
            wire = row['detail']
            assert 'method=GET, path=/book.mka' in wire and 'authorizations=[' + authorization + ']' in wire and 'encodings=[identity]' in wire
            request_range = re.search(r'ranges=\[([^]]*)\]', wire)[1]
            if request_range:
                match = re.fullmatch(r'bytes=(\d+)-(\d*)', request_range)
                start = int(match[1])
                end = min(int(match[2]), len(media) - 1) if match[2] else len(media) - 1
                assert 0 <= start <= end < len(media)
                assert f'code=206, contentRange=bytes {start}-{end}/{len(media)}, contentLength={end - start + 1}' in wire
            else:
                assert f'code=200, contentRange=null, contentLength={len(media)}' in wire
        assert counts['request'] > 1 and 'allAuthorizationAndRangeResponsesChecked=true' in details['requests-verified']
        if record['case'] == 'chapters-tags':
            assert record['images'] == [] and 'fullMediaInfoEqual=true' in details['remote-result']
            assert all(value in details['local-healthy'] and value in details['remote-result'] for value in ('Your Album Name', 'Your Artist Name', 'Your Album Title', 'Intro', '150000', '162300'))
        else:
            assert len(record['images']) == 2 and 'byteEqual=true' in details['remote-result']
            local, remote = [_member(archive, image, old) for image in record['images']]
            assert local == remote and local
            with Image.open(io.BytesIO(local)) as image:
                image.load()
                assert image.width > 0 and image.height > 0


def _cache(api, archive, checked, old):
    records = checked['records']
    fresh = {member.name for member in archive.getmembers() if member.isfile() and member.name not in old and re.fullmatch(r'files/validation-evidence/webdav-ui-timing/[0-9a-f-]{36}/cache-usage/(?:WEBDAV-UI-08-real-clear|control-capacity-refresh-real-usage)\.json', member.name)}
    assert fresh == {row['business']['member'] for row in records} and len(fresh) == 2
    assert {row['case'] for row in records} == {'WEBDAV-UI-08-real-clear', 'control-capacity-refresh-real-usage'}
    for record in records:
        value = json.loads(_member(archive, record['business'], old))
        folder = str(PurePosixPath(record['business']['member']).parent)
        root = str(PurePosixPath(folder).parent)
        run_id = _new_uuid(root, old)
        assert run_id == record['runId'] == value['runId'] and value['runLabel'] == checked['label'] and value['package'] == PACKAGE
        assert all(value[key] for key in ('sameVmLibrary', 'sameLibraryPlayback', 'sameVmSettings', 'sameSettingsInstance'))
        assert value['graphReads'] == value['values']['pageEntries'] == 1 and value['values']['pageDisposals'] == 0 and value['values']['titleNodeId'] >= 0
        assert value['databaseProviderOwner'] == 'androidx.media3.database.StandaloneDatabaseProvider'
        assert value['databaseHandles'] and all(handle['open'] for handle in value['databaseHandles'])
        for key in ('cacheLifecycle', 'ownerLifecycle', 'settings'):
            _member(archive, record[key], old)
        closed, owner = record['cacheLifecycle']['value'], record['ownerLifecycle']['value']
        assert closed['runId'] == owner['runId'] == run_id and closed['runLabel'] == owner['runLabel'] == checked['label']
        assert 'failure' not in closed and 'failure' not in owner
        assert all(closed[key] for key in ('passed', 'uiUnmounted', 'graphRestored', 'simpleCacheReleased', 'databaseProviderClosed', 'databaseHandlesClosed', 'borrowedOwnerClosed', 'borrowedJobsKnown'))
        assert closed['unknownOwner'] is None and len(closed['jobs']) == 9
        assert {job['name'] for job in closed['jobs']} == {f'timing-owner-{index}' for index in range(6)} | {'settings-store', 'playback-cache', 'cache-vm'}
        assert all(job['completed'] and job['cancelled'] and not job['active'] for job in closed['jobs'])
        assert closed['databaseHandles'] and all(not handle['open'] for handle in closed['databaseHandles'])
        assert [(handle['path'], handle['identity']) for handle in closed['databaseHandles']] == [(handle['path'], handle['identity']) for handle in value['databaseHandles']]
        assert closed['databasePaths'] == value['databasePaths'] and closed['borrowedOwnerLifecycle'] == '../lifecycle.json'
        assert all(owner[key] for key in ('passed', 'graphRestored', 'httpDispatcherStopped', 'serverClosed', 'databaseClosed'))
        assert owner['unknownOwner'] is None and len(owner['jobs']) == 6 and all(job['completed'] and job['cancelled'] and not job['active'] for job in owner['jobs'])
        database_names = {'files/' + path.split('/files/', 1)[1] for path in value['databasePaths']}
        assert database_names == {row['member'] for row in record['databaseFiles']}
        assert database_names and all(name.startswith(folder + '/isolated/databases/') for name in database_names)
        for database in record['databaseFiles']:
            assert _member(archive, database, old).startswith(b'SQLite format 3\x00')
        settings = record['settings']['value']
        assert record['settings']['member'] == 'files/' + value['settingsFile'].split('/files/', 1)[1]
        assert settings == value['settings'] and settings['prefetchMode'] == 'Disabled'
        clear = value['case'] == 'WEBDAV-UI-08-real-clear'
        expected_bytes, capacity = (0, DEFAULT_MAX_BYTES) if clear else (98304, 536870912)
        assert settings.get('maxBytes', DEFAULT_MAX_BYTES) == capacity
        assert value['cacheBytes'] == value['libraryBytes'] == expected_bytes
        assert [row['bytes'] for row in value['prefills']] == ([65536] if clear else [65536, 32768])
        assert all(row['exactContentVerified'] for row in value['prefills'])
        if clear:
            assert value['values']['beforeBytes'] == 65536 and value['values']['afterBytes'] == 0 and value['values']['oldSpanFilesRemoved']
        else:
            assert value['values']['oldUsageObservedBeforeClick'] and value['values']['capacity'] == capacity and value['values']['finalBytes'] == expected_bytes
        span_names = {'files/' + span['path'].split('/files/', 1)[1]: span['length'] for span in value['spanFiles']}
        assert set(span_names) == {row['member'] for row in record['spans']}
        for span in record['spans']:
            data = _member(archive, span, old)
            assert len(data) == span_names[span['member']] and data == bytes(index % 251 for index in range(len(data)))
        actual = {member.name for member in archive.getmembers() if member.isfile() and member.name.startswith(folder + '/isolated/cache/webdav_cache/') and member.name.endswith('.exo')}
        assert actual == set(span_names) and len(actual) == (0 if clear else 2)
        assert sum(span_names.values()) == expected_bytes and all(row['exists'] != clear for row in value['initialSpanFiles'])


def register(api, model, items) -> list[str]:
    base = api.R / '.device-validation/review-fixes-20261207'
    logs = base / 'logs'
    review_path = logs / 'round8-device-96-97-evidence-review.json'
    script_path = logs / 'round8-scanner-cache-candidates-94/review_device_96_97.py'
    checked = api.load(review_path)
    api.text(script_path)
    assert checked['passed'] and checked['artifactLabel'] == 'round8-validation-95' and checked['runnerTests'] == checked['independentRunIds'] == 4
    products, verification, assets, build_evidence = _products(api, base, logs)
    notes = [
        'Round8 #96绑定#95 APK，MuMu真实Matroska组件2/2、两个新UUID：本地与认证loopback远端完整章节/tags相等，封面非空字节相等且可解码；逐GET核对Authorization/identity及200/206 Range，64–79 seek控制读回16字节。真实MKA和图片成员hash已核；resolver Job停止、openReaders=0后释放HTTP/server。仅组件/合成账户及loopback，非完整扫描、外部服务器、物理机或完整导航；已知owner串行关闭，10秒仅join，不宣称全部关闭硬时限或原发现闭环。',
        'Round8 #97绑定#95 APK，真实Compose缓存页2/2、两个新UUID：同页清除65536→0真实span，正容量512MiB动作刷新65536+32768=98304使用量；pageEntries=1/disposals=0、VM/Library/Playback/settings同一性及落盘核验。settings省略maxBytes按默认1073741824，容量控制落盘536870912。真实SimpleCache/CacheDataSink合成字节、SQLite/settings/span哈希与内容核验；九个已知Jobs（包含借用owner六个）停止、UI卸载/图恢复后release cache并close实际DatabaseProvider及句柄。非网络缓存播放/淘汰/off/prefetch/进程死亡/全导航，串行已知owner、join非整体硬时限，原94项不闭环。',
    ]
    previous, old_names, previous_evidence = _archive(api, base, 'round8-device-webdav-folder-93')
    runs = {}
    assert [row['number'] for row in checked['runs']] == [96, 97]
    for reviewed in checked['runs']:
        number = reviewed['number']
        label = LABELS[number]
        assert reviewed['label'] == label and reviewed['runnerTests'] == reviewed['independentRunIds'] == 2
        run = api.device(logs / (label + '.txt'))
        meta = api.load(logs / (label + '.json'))
        summary_path = logs / (label + '.summary.json')
        summary = api.load(summary_path)
        assert meta['passed'] and not meta['timedOut'] and meta['testsPassed'] == 2
        assert run['completeRun'] and run['reportedCount'] == run['passedCount'] == len(run['cases']) == 2
        assert summary['completeRunnerResult'] and not summary['processCrashed'] and summary['reportedCases'] == summary['expectedCases'] == 2
        assert [(case['class'], case['test'], case['passed']) for case in run['cases']] == [(case['class'], case['test'], case['passed']) for case in summary['cases']]
        expected_class = 'voice.app.ScannerMatroskaRegressionDeviceTest' if number == 96 else 'voice.app.WebDavCacheUsageRegressionDeviceTest'
        assert {case['class'] for case in run['cases']} == {expected_class}
        assert set(run['installedApks']) == set(products)
        for package, observed in run['installedApks'].items():
            assert observed['sha256'] == products[package]['sha256'] and products[package]['path'] in observed['matchingArchivedApks']
            for path in observed['matchingArchivedApks']:
                _binary(api, api.R / path, observed['sha256'])
        exported, names, evidence = _archive(api, base, label)
        assert reviewed['archive'] == exported['archive'] and reviewed['archiveSha256'] == exported['sha256']
        with tarfile.open(api.R / exported['archive']) as archive:
            if number == 96:
                _matroska(api, archive, reviewed, old_names, assets)
            else:
                _cache(api, archive, reviewed, old_names)
        assert len({row['runId'] for row in reviewed['records']}) == 2
        finding = 'SCN-11' if number == 96 else 'WEBDAV-UI-08'
        run.update(round=8, device='MuMu Android12/API32', artifactBatch='round8-scanner-cache-build-95', sourceVerification=verification, independentRunIds=2, mappedFindingIds=[finding], detail=notes[number - 96], limits=checked['limits'], fullFindingClosed=False, reviewedArtifactMembers=reviewed['records'], attribution={'primary': 'raw runner/APK hashes + reviewed member hashes + unique label/UUID new path difference', 'hostDeviceClocksAssumedSynchronized': False, 'cumulativeArchiveCountedAsNew': False})
        if number == 97:
            run.update(knownJobsPerCacheLifecycle=9, borrowedOwnerJobsIncluded=6, defaultMaxBytes=DEFAULT_MAX_BYTES, syntheticCacheDataSinkPrefill=True, networkCachePlaybackCovered=False)
        for path in build_evidence + evidence + previous_evidence + [api.rel(summary_path), api.rel(review_path), api.rel(script_path)]:
            api.add(run['evidence'], path)
        api.attach(items[finding], {key: value for key, value in run.items() if key != 'evidence'}, run['evidence'], True)
        item = items[finding]
        status = 'fixed_device_component_regression_passed_additional_checks_pending'
        if item['status'] != status:
            api.add(item.setdefault('reviewHistory', []), {'review': api.REVIEW, 'changes': {'status': {'before': item['status'], 'after': status}}})
            item['status'] = status
        assessment = item.setdefault('currentAssessment', {'detail': ''})
        if notes[number - 96] not in assessment['detail']:
            assessment['detail'] = (assessment['detail'] + ' ' + notes[number - 96]).strip()
        assessment.update(review=api.REVIEW, completedWithinReportedScope=True, fullFindingClosed=False)
        runs[number] = run
        previous, old_names, previous_evidence = exported, names, evidence
    assert len({row['runId'] for run in checked['runs'] for row in run['records']}) == 4
    review = model.setdefault('round8Review', {})
    review['deviceScannerMatroska96'] = runs[96]
    review['deviceWebDavCache97'] = runs[97]
    for run in runs.values():
        api.add(review.setdefault('regressionBatches', []), run['label'])
    return notes
