"""Register only archived Round8 #98–100 evidence; no build, device run or apply."""
from __future__ import annotations

import base64
from collections import Counter
from datetime import datetime
import hashlib
import io
import json
from pathlib import PurePosixPath
import re
import sqlite3
import struct
import tarfile
import uuid
import zipfile

from PIL import Image


PACKAGE = 'app.timbre.audiobook.validation'
LABELS = {98: 'round8-scanner-partial-build-98', 99: 'round8-device-cover-retry-99', 100: 'round8-device-scanner-partial-100'}
SOURCE_NAMES = ('ScannerCoverRetryRegressionDeviceTest.kt', 'ScannerPartialRegressionDeviceTest.kt', 'PartialDeviceEnvironment.kt')


def _binary(api, path, expected):
    data = path.read_bytes()
    digest = hashlib.sha256(data).hexdigest()
    assert digest == expected, api.rel(path)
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


def _database(data):
    assert data.startswith(b'SQLite format 3\x00')
    connection = sqlite3.connect(':memory:')
    try:
        connection.row_factory = sqlite3.Row
        connection.deserialize(data[:18] + b'\x01\x01' + data[20:])
        assert connection.execute('PRAGMA integrity_check').fetchone()[0] == 'ok'
        return {'chapters': [dict(row) for row in connection.execute('SELECT * FROM chapters2 ORDER BY id')],
                'contents': [dict(row) for row in connection.execute('SELECT * FROM content2 ORDER BY id')],
                'integrityCheck': 'ok', 'memoryHeaderVersions': [1, 1], 'originalHeaderVersions': list(data[18:20])}
    finally:
        connection.close()


def _build(api, base, logs, checked, note):
    manifest_path = base / 'round8-validation-98-artifacts.json'
    manifest = api.load(manifest_path)
    install_path = logs / 'round8-validation-98-install.json'
    install = api.load(install_path)
    meta_path = logs / (LABELS[98] + '.json')
    meta = api.load(meta_path)
    raw = api.text(logs / (LABELS[98] + '.log'))
    verify_path = base / (LABELS[98] + '-source-verification.json')
    verification = api.load(verify_path)
    inputs = api.load(api.R / verification['sourceInputs'])
    indexed = {row['path']: row for row in inputs['files']}
    frozen = {row['path']: row for row in manifest['files']}
    assert manifest['buildMetadata'] == api.rel(meta_path)
    assert verification['sourceInputs'] == api.rel(base / (LABELS[98] + '-source-inputs.json'))
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw
    assert '> Task :app:assembleFreeDebug UP-TO-DATE\n' in raw and '> Task :app:compileFreeDebugAndroidTestKotlin\n' in raw
    assert verification['passed'] and verification['checkedFiles'] == len(indexed) == len(inputs['files']) == 1135
    assert all(verification[key] == [] for key in ('changed', 'added', 'removed'))
    assert len(frozen) == len(manifest['files']) == 1137 and set(frozen) - set(indexed) == {'AGENTS.md', 'docs/architecture.md'}
    assert all(frozen[path] == fact for path, fact in indexed.items())
    assert datetime.fromisoformat(inputs['capturedAt']) <= datetime.fromisoformat(meta['startedAt']) <= datetime.fromisoformat(meta['finishedAt']) <= datetime.fromisoformat(verification['verifiedAt'])
    assert install['passed'] and all(row['exitCode'] == 0 for row in install['commands'])
    assert checked['verifiedInstalledArtifacts'] == install['artifacts']
    source_path = api.R / manifest['sourceArchive']
    _binary(api, source_path, manifest['sourceArchiveSha256'])
    assert install['sourceArchiveSha256'] == manifest['sourceArchiveSha256']
    sources = {}
    with zipfile.ZipFile(source_path) as archive:
        assert len(archive.namelist()) == 1137 and set(archive.namelist()) == set(frozen)
        for name, fact in frozen.items():
            data = archive.read(name)
            assert len(data) == fact['bytes'] and hashlib.sha256(data).hexdigest() == fact['sha256']
            if name.rsplit('/', 1)[-1] in SOURCE_NAMES and '/androidTest/' in name:
                assert _binary(api, api.R / name, fact['sha256']) == data
                sources[name.rsplit('/', 1)[-1]] = data.decode('utf-8')
        assets = {name: archive.read('app/src/androidTest/assets/scanner-matroska/' + name) for name in ('mka_simple_chapters.mka', 'mka_with_cover.mka')}
    for fact in checked['sourceFiles']:
        assert frozen[fact['path']] == fact
    env = sources['PartialDeviceEnvironment.kt']
    assert all(token in env for token in ('if (stored == null) missingAtPublication += chapter.id', 'assertEquals("published chapter equals physical Room row", chapter, stored)', 'for (id in stored.chapters) if (db.chapterDao().chapter(id) == null)', 'dao.insert(content); observe(content)', 'dao.insertAll(contents); contents.forEach { observe(it) }', 'if (rows > 0) observe(content)'))
    test = sources['ScannerPartialRegressionDeviceTest.kt']
    assert all(token in test for token in ('env.writes.drop(writeStart).forEach', 'write.chapters.containsAll(original.chapters)', 'assertEquals(321L, write.positionInChapter)', 'env.assertNoDanglingWrites()', 'env.missingAtPublication.isEmpty()', 'env.db.bookContentDao().all().isEmpty()'))
    artifacts = {row['package']: row for row in manifest['artifacts']}
    expected = {PACKAGE: '0d1cd3cf01f398ed416df09cdf7e466a829af009a09fabfbd8bced5c623b87ba', PACKAGE + '.test': 'd63c915f811f04a394104b8eddb6ae92b8f7bca37175b4fbc03d172f5cf6ddc4'}
    assert set(artifacts) == set(expected)
    installed = {row['package']: row for row in install['artifacts']}
    evidence = [api.rel(manifest_path), api.rel(install_path), api.rel(meta_path), api.rel(logs / (LABELS[98] + '.log')), api.rel(verify_path), verification['sourceInputs'], api.rel(source_path)] + [fact['path'] for fact in checked['sourceFiles']]
    for package, row in artifacts.items():
        assert row['sha256'] == expected[package]
        _binary(api, api.R / row['path'], row['sha256'])
        observed = installed[package]
        assert all(row[key] == observed[key] for key in ('path', 'package', 'sha256')) and row['sha256'] == observed['installedSha256']
        definitions = _definitions(api.R / row['path'])
        assert len(definitions) == observed['definedClassCount'] and set(observed['requiredClassDefinitionsPresent']) <= definitions
        assert any('sha256sum' in command['command'] and command['command'][-1] == observed['installedPath'] and command['stdout'].split() == [observed['sha256'], observed['installedPath']] for command in install['commands'])
        assert "package: name='" + package + "'" in api.text(api.R / row['badging'])
        evidence += [row['path'], row['badging']]
    build = {'label': LABELS[98], 'review': api.REVIEW, 'round': 8, 'kind': 'build_or_task_prerequisite', 'exitCode': 0, 'businessTestsExecuted': 0, 'sourceVerification': verification, 'sourceArchiveFiles': 1137, 'dexDefinitionsVerified': True, 'detail': note, 'evidence': evidence}
    return build, artifacts, assets, install


def _archive(api, base, label):
    path = base / (label + '-device-evidence.json')
    meta = api.load(path)
    archive_path = api.R / meta['archive']
    _binary(api, archive_path, meta['sha256'])
    assert meta['exitCode'] == 0 and meta['stderr'] == '' and meta['package'] == PACKAGE
    assert archive_path.stat().st_size == meta['bytes']
    with tarfile.open(archive_path) as archive:
        members = {member.name: member for member in archive.getmembers()}
        assert len(members) == len(archive.getmembers()) and set(members) == {row['name'] for row in meta['entries']}
        assert all(members[row['name']].size == row['bytes'] and members[row['name']].isfile() == row['regularFile'] for row in meta['entries'])
    return meta, set(members), [api.rel(path), api.rel(archive_path)]


def _record(archive, record, old):
    root = record['root']
    run_id = PurePosixPath(root).name
    assert str(uuid.UUID(run_id, version=4)) == record['runId']
    assert not any(name == root or name.startswith(root + '/') for name in old)
    files = {}
    for fact in record['files']:
        name = fact['member']
        member = archive.getmember(name)
        assert member.isfile() and name.startswith(root + '/') and name not in old and name not in files
        data = archive.extractfile(member).read()
        assert len(data) == fact['bytes'] and hashlib.sha256(data).hexdigest() == fact['sha256']
        files[name] = data
    database_name = record['database']['member']
    actual = _database(files[database_name])
    assert record['database'] == {'member': database_name, **actual}
    assert all(not member.size for member in archive.getmembers() if member.name in (database_name + '-wal', database_name + '-journal'))
    return files, actual


def _cover(record, files, database, label, assets):
    root, run_id, case = record['root'], record['runId'], record['case']
    events = [json.loads(line) for line in files[root + '/events.jsonl'].decode('utf-8').splitlines()]
    assert events == record['events'] and all(row['setRunLabel'] == label and row['uuid'] == run_id and row['package'] == PACKAGE and row['case'] == case for row in events)
    assert [row['elapsedMillis'] for row in events] == sorted(row['elapsedMillis'] for row in events)
    assert events[0]['event'] == 'begin' and events[-1]['event'] == 'closing'
    groups = {}
    for row in events:
        groups.setdefault(row['event'], []).append(row['detail'])
    closing = groups['closing'][0]
    assert all(token in closing for token in ('result=ASSERTIONS_SATISFIED', 'lifecycle=RELEASED', 'unknown=[]', 'localReaders=0', 'error=null'))
    assert closing.count('completed=true') == 6 and closing.count('cancelled=true') == 4
    chapters, contents = database['chapters'], database['contents']
    assert len(chapters) == len(contents) == 1
    media = files[root + '/sample.mka']
    assert media == assets['mka_with_cover.mka' if case == 'retry' else 'mka_simple_chapters.mka']
    chapter, content = chapters[0], contents[0]
    assert chapter['duration'] == 1000 and chapter['name'] == 'Chapter' and chapter['fileLastModified'] == '2000-01-01T00:00:00Z' and chapter['fileSize'] == len(media) and json.loads(chapter['markData']) == []
    assert content['isActive'] == 1 and content['name'] == 'SCN12 fixture' and json.loads(content['chapters']) == [chapter['id']] and content['currentChapter'] == chapter['id']
    assert content['id'].endswith('/' + run_id + '/local-book') and content['positionInChapter'] == 0
    image = files['files/' + content['cover'].split('/files/', 1)[1]]
    with Image.open(io.BytesIO(image)) as decoded:
        decoded.load()
        assert [decoded.width, decoded.height] == record['imageDimensions'] and decoded.width > 0 and decoded.height > 0
    authorization = 'Basic ' + base64.b64encode(b'synthetic-scn12-user:synthetic-scn12-password').decode('ascii')
    wires = groups['request']
    assert len(wires) == record['wireRequests']
    for wire in wires:
        assert 'method=GET, path=/chapter.mka' in wire and 'authorization=[' + authorization + ']' in wire
        response = re.search(r'ranges=\[(.*?)\], code=(\d+), contentRange=(.*?)\)$', wire)
        requested, code, returned = response[1], int(response[2]), response[3]
        if not requested:
            assert code in (200, 503) and returned == 'null'
        else:
            seek = re.fullmatch(r'bytes=(\d+)-(\d*)', requested)
            first = int(seek[1])
            last = min(int(seek[2]), len(media) - 1) if seek[2] else len(media) - 1
            assert code == 206 and 0 <= first <= last < len(media) and returned == f'bytes {first}-{last}/{len(media)}'
    scans = groups['scan-returned']
    assert len(scans) == 2 and scans[0].startswith('number=1;') and scans[1].startswith('number=2;')
    markers = [name for name in files if '/component-files/bookCoversNoArt/' in name]
    generated = [name for name in files if '/component-files/bookCoversGenerated/' in name]
    assert not any('/component-files/bookCoversUserChosen/' in name for name in files)
    if case == 'retry':
        assert 'code=503' in wires[0] and all('code=200' in wire or 'code=206' in wire for wire in wires[1:])
        assert groups['first-failure'] == [record['firstFailure']] and 'received503=true; cover=null; noArtMarkers=0;' in record['firstFailure']
        assert [row['event'] for row in events].index('first-failure') < [row['event'] for row in events].index('recovered')
        assert not markers and not generated and files[root + '/expected-cover.img'] == image
        assert groups['recovered'] == [record['recovered']] and 'sha256=' + hashlib.sha256(image).hexdigest() in record['recovered'] and 'chapterMetadataUnchanged=true' in record['recovered']
        assert record['failureStageDatabaseSnapshotArchived'] is False
    else:
        assert case == 'healthy-no-art' and 'extractReturnedFalse=true' in groups['local-healthy-no-art'][0]
        assert len(markers) == len(generated) == 1 and files[markers[0]] == files[generated[0]] == b''
        assert groups['healthy-no-art'] == [record['healthyNoArt']] and groups['cached-no-art'] == [record['cachedNoArt']]
        assert f'requestsUnchanged={len(wires)};' in record['cachedNoArt'] and all(f'requests={len(wires)};' in scan for scan in scans)
        assert 'generatedSha=' + hashlib.sha256(image).hexdigest() in record['healthyNoArt']


def _partial(record, files, database, label, archive):
    root, run_id, case = record['root'], record['runId'], record['case']
    texts = {PurePosixPath(name).stem: data.decode('utf-8') for name, data in files.items() if name.endswith('.txt')}
    assert texts == record['stages']
    assert all(f'setRunLabel={label}; run={run_id};' in text and f'; case={case}; stage={stage};' in text and 'package=' + PACKAGE in text for stage, text in texts.items())
    lifecycle = texts['lifecycle']
    assert all(token in lifecycle for token in ('state=Released', 'unknownOwners=[]', 'errors=[]', 'room-context-ownership=PASSED', 'no-http-client=PASSED', 'room-close=RELEASED'))
    assert lifecycle.count('active=false,cancelled=true,completed=true') == 4
    expected_names = list('ABCDE') if case == 'SCN06' else [f'{index:03}' for index in range(1, 501)]
    media_names = sorted(name for name in files if name.startswith(root + '/media/'))
    assert {PurePosixPath(name).stem for name in media_names} == set(expected_names)
    wav = b'RIFF' + struct.pack('<I', 16036) + b'WAVEfmt ' + struct.pack('<IHHIIHH', 16, 1, 1, 8000, 16000, 2, 16) + b'data' + struct.pack('<I', 16000) + bytes(16000)
    for name in media_names:
        assert files[name] == (b'\x01\x02\x03' if case == 'SCN07-failure' and name.endswith('/020.wav') else wav)
    chapters, contents = database['chapters'], database['contents']
    names = {PurePosixPath(row['id']).stem for row in chapters}
    assert names == set(expected_names) - ({'020'} if case == 'SCN07-failure' else set())
    for chapter in chapters:
        name = 'files/' + chapter['id'].split('/files/', 1)[1]
        assert name in media_names and chapter['duration'] == 1000 and chapter['fileSize'] == 16044 and chapter['markData'] == '[]'
        assert int(datetime.fromisoformat(chapter['fileLastModified'].replace('Z', '+00:00')).timestamp()) == int(archive.getmember(name).mtime)
    assert record['finalChapterCount'] == len(chapters) and record['finalChapters'] == chapters and record['finalContents'] == contents
    assert record['archivedPerPublicationOrCommitSnapshots'] is False and record['finalDatabaseDoesNotReplaceFailureStage'] is True
    if case == 'SCN06':
        assert set(texts) == {'partial', 'recovered', 'lifecycle'} and len(contents) == 1 and len(chapters) == 5
        assert all(token in texts['partial'] for token in ('successes=4; oldCount=3;', 'failures=1; retainedOldB=true;', 'positionInChapter=321'))
        assert 'errors=0;' in texts['recovered'] and 'refreshedB=Chapter(' in texts['recovered'] and 'positionInChapter=321' in texts['recovered']
        assert int(re.search(r'observedWrites=(\d+)', texts['partial'])[1]) == record['partialCommitCount'] > 0
        assert record['commitAssertionsAppliedToEveryObservedCommit'] and record['partialFailureStagePreserved']
        content = contents[0]
        expected_ids = [next(chapter['id'] for chapter in chapters if PurePosixPath(chapter['id']).stem == name) for name in expected_names]
        assert content['positionInChapter'] == 321 and content['isActive'] == 1 and content['currentChapter'].endswith('/B.wav') and json.loads(content['chapters']) == expected_ids
        for stage in ('partial', 'recovered'):
            captured = re.search(r'expected=\[(.*?)\]; persisted=', texts[stage])[1]
            assert re.findall(r'ChapterId\(value=([^)]*)\)', captured) == expected_ids
    else:
        failure = case == 'SCN07-failure'
        assert failure or case == 'SCN07-healthy'
        stage = 'failure' if failure else 'healthy'
        assert set(texts) == {stage, 'lifecycle'} and contents == [] and len(chapters) == (499 if failure else 500)
        text = texts[stage]
        assert 'missingAtPublication=[]' in text and record['publicationAssertionsAppliedToEveryCallback']
        assert int(re.search(r'publications=(\d+)', text)[1]) == record['publicationCount'] > 1
        assert ('failed=020; failureCount=1; successful=499; historical019Observed=true' in text) if failure else ('total=500; failures=0;' in text)
        assert re.findall(r'ChapterId\(value=([^)]*)\)', text.split('finalIds=', 1)[1]) == [chapter['id'] for chapter in chapters]


def register(api, model, items) -> list[str]:
    base = api.R / '.device-validation/review-fixes-20261207'
    logs = base / 'logs'
    review_path = logs / 'round8-device-99-100-evidence-review.json'
    script_path = logs / 'round8-scanner-partial-98/review_device_99_100.py'
    checked = api.load(review_path)
    api.text(script_path)
    assert checked['passed'] and checked['artifactLabel'] == 'round8-validation-98' and checked['runnerTests'] == checked['independentRunIds'] == 5
    assert checked['buildInputs'] == 1135 and checked['sourceZipFiles'] == 1137
    assert checked['perPublicationAndCommitEvidence'] == {'runtimeRoomAssertionsSourceAndPassingRunBound': True, 'individuallyArchivedSnapshotsAvailable': False, 'independentHistoricalRowReconstruction': False}
    for fact in checked['inputs']:
        data = _binary(api, api.R / fact['path'], fact['sha256'])
        assert len(data) == fact['bytes']
    notes = [
        'Round8 #98构建与安装前置通过：1135源码输入changed/added/removed均空，1137 ZIP成员逐hash核验、实际APK/DEX class_defs及安装后hash绑定；app UP-TO-DATE，AndroidTest Kotlin/打包执行，构建不计业务方法通过。',
        'Round8 #99绑定#98，SCN12两个新UUID设备组件2/2：同书首次认证HTTP503后cover=null且无no-art marker，恢复后真实嵌入封面字节相等且章节metadata不变；健康无封面控制第二次扫描不再请求，保留generated/no-art marker。mixed local-book/loopback-chapter CoverScanner身份组件，非外部WebDAV、完整扫描/导航或物理机。首败与恢复事件分别保留，最终SQLite仅最终状态，未归档首败时数据库。六Jobs完成（四取消，两scan正常完成）、localReaders0后释放；已知owner串行，join非整体关闭硬时限，原发现不闭环。',
        'Round8 #100绑定#98，三个新UUID设备3/3：SCN06本地FileBasedDocumentFile→MediaScanner四成功超过旧三章时保留失败旧B、全部旧章节/当前B及位置321，恢复后五章且无错误，部分阶段聚合6次写入；SCN07仅ChapterParser，500输入故障020得499章、健康500章，发布298/275次且missingAtPublication空，均无BookContent。逐publication物理Room相等/逐commit引用完整性是通过测试内断言，没有逐次归档快照或独立历史重建；最终SQLite不证明所有中间状态。真实WAV/损坏字节、阶段记录、最终库与四Jobs停止/Room关闭核验；非完整扫描UI/导航、进程死亡或断电，原94项不闭环。',
    ]
    build, products, assets, install = _build(api, base, logs, checked, notes[0])
    for path in (api.rel(review_path), api.rel(script_path)):
        api.add(build['evidence'], path)
    api.BATCHES.append(build)
    previous, old, previous_evidence = _archive(api, base, 'round8-device-webdav-cache-97')
    runs, all_ids = {}, set()
    assert [row['number'] for row in checked['runs']] == [99, 100]
    for reviewed in checked['runs']:
        number, count = reviewed['number'], reviewed['runnerTests']
        label = LABELS[number]
        assert reviewed['label'] == label and count == (2 if number == 99 else 3) and reviewed['independentRunIds'] == count
        run = api.device(logs / (label + '.txt'))
        meta = api.load(logs / (label + '.json'))
        summary_path = logs / (label + '.summary.json')
        summary = api.load(summary_path)
        assert meta['passed'] and meta['adbExitCode'] == 0 and not meta['timedOut'] and meta['testsPassed'] == count
        assert run['completeRun'] and run['reportedCount'] == run['passedCount'] == len(run['cases']) == count
        assert summary['completeRunnerResult'] and not summary['processCrashed'] and summary['reportedCases'] == summary['expectedCases'] == count
        assert [(case['class'], case['test'], case['passed']) for case in run['cases']] == [(case['class'], case['test'], case['passed']) for case in summary['cases']]
        assert datetime.fromisoformat(install['finishedAt']) <= datetime.fromisoformat(meta['startedAt']) <= datetime.fromisoformat(meta['finishedAt'])
        assert set(run['installedApks']) == set(products)
        for package, actual in run['installedApks'].items():
            assert actual['sha256'] == products[package]['sha256'] and products[package]['path'] in actual['matchingArchivedApks']
            for path in actual['matchingArchivedApks']:
                _binary(api, api.R / path, actual['sha256'])
        exported, names, evidence = _archive(api, base, label)
        assert reviewed['archive'] == exported['archive'] and reviewed['archiveSha256'] == exported['sha256']
        suffix = 'events.jsonl' if number == 99 else 'lifecycle.txt'
        kind = 'scanner-cover-retry' if number == 99 else 'scanner-partial'
        case_summaries = []
        with tarfile.open(api.R / exported['archive']) as archive:
            roots = {str(PurePosixPath(member.name).parent) for member in archive.getmembers() if member.isfile() and member.name not in old and re.fullmatch('files/validation-evidence/' + kind + r'/[0-9a-f-]{36}/' + re.escape(suffix), member.name)}
            assert roots == {record['root'] for record in reviewed['records']} and len(roots) == count
            for record in reviewed['records']:
                assert record['runId'] not in all_ids
                all_ids.add(record['runId'])
                files, database = _record(archive, record, old)
                if number == 99:
                    _cover(record, files, database, label, assets)
                else:
                    _partial(record, files, database, label, archive)
                case_summaries.append({'case': record['case'], 'runId': record['runId'], 'root': record['root'], 'verifiedMembers': len(files), 'finalChapters': len(database['chapters']), 'finalBookContents': len(database['contents']), 'publicationCount': record.get('publicationCount'), 'partialCommitCount': record.get('partialCommitCount'), 'databaseIntegrity': 'ok', 'individuallyArchivedSnapshotsAvailable': False})
        assert {record['case'] for record in reviewed['records']} == ({'retry', 'healthy-no-art'} if number == 99 else {'SCN06', 'SCN07-failure', 'SCN07-healthy'})
        run.update(round=8, device='MuMu Android12/API32', artifactBatch=LABELS[98], sourceVerification=build['sourceVerification'], mappedFindingIds=['SCN-12'] if number == 99 else ['SCN-06', 'SCN-07'], independentRunIds=count, reviewedCaseSummaries=case_summaries, detail=notes[number - 98], limits=checked['limits'], fullFindingClosed=False, perPublicationAndCommitEvidence=checked['perPublicationAndCommitEvidence'], finalDatabaseProvesIntermediateStates=False, attribution={'primary': 'raw runner/APK hashes + reviewed member hashes + new label/UUID path differences', 'hostDeviceClockEqualityAssumed': False, 'cumulativeArchiveCountedAsNew': False})
        for path in build['evidence'] + evidence + previous_evidence + [api.rel(summary_path)]:
            api.add(run['evidence'], path)
        runs[number] = run
        previous, old, previous_evidence = exported, names, evidence
    assert len(all_ids) == 5
    review = model.setdefault('round8Review', {})
    for number, field, run in ((98, 'scannerPartialBuild98', build), (99, 'deviceScannerCoverRetry99', runs[99]), (100, 'deviceScannerPartial100', runs[100])):
        review[field] = run
        api.add(review.setdefault('regressionBatches', []), run['label'])
    for finding, number in (('SCN-12', 99), ('SCN-06', 100), ('SCN-07', 100)):
        run = runs[number]
        selected = [case for case in run['cases'] if finding.replace('-', '') in case['test']]
        assert selected and all(case['passed'] for case in selected)
        attached = {key: value for key, value in run.items() if key not in ('evidence', 'cases', 'reviewedCaseSummaries')}
        attached.update(cases=selected, mappedFindingIds=[finding], reviewedCaseSummaries=[row for row in run['reviewedCaseSummaries'] if finding == 'SCN-12' or row['case'].startswith(finding.replace('-', ''))])
        api.attach(items[finding], attached, run['evidence'], True)
        item = items[finding]
        status = 'fixed_device_component_regression_passed_additional_checks_pending'
        if item['status'] != status:
            api.add(item.setdefault('reviewHistory', []), {'review': api.REVIEW, 'changes': {'status': {'before': item['status'], 'after': status}}})
            item['status'] = status
        assessment = item.setdefault('currentAssessment', {'detail': ''})
        if notes[number - 98] not in assessment['detail']:
            assessment['detail'] = (assessment['detail'] + ' ' + notes[number - 98]).strip()
        assessment.update(review=api.REVIEW, completedWithinReportedScope=True, fullFindingClosed=False, individuallyArchivedSnapshotsAvailable=False, finalDatabaseProvesIntermediateStates=False)
    return notes
