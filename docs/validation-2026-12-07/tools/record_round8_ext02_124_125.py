"""Register the #118-package EXT02 healthy/interrupted process-recovery runs; reads only."""
from copy import deepcopy
import hashlib
import json

_HEALTHY = 'EXT02-crash-9e61465a-345c-47a5-91f5-f91fb11799c8'
_INTERRUPTED = 'EXT02-crash-72234599-0918-4159-8754-a6053cfbe7b0'
_APP = '6b0893cda1dee1f1b55a456986d682c8159468d1582e467cecea8e1b355591b9'
_TEST = 'efb69e71ab270cec4bc5c1ee635d7926002653d17032de7fc56168322aa80a4d'


def _upsert(records, record):
    indexes = [i for i, old in enumerate(records)
               if (old.get('review'), old.get('label')) == (record['review'], record['label'])]
    if indexes:
        records[indexes[0]] = deepcopy(record)
        for index in reversed(indexes[1:]):
            del records[index]
    else:
        records.append(deepcopy(record))


def register(api, model, items) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    before = deepcopy(items)
    notes, runs = [], []
    healthy_dir, interrupted_dir = L / _HEALTHY, L / _INTERRUPTED
    healthy_path, interrupted_path = healthy_dir / 'controller.json', interrupted_dir / 'controller.json'
    healthy, interrupted = api.load(healthy_path), api.load(interrupted_path)
    assert healthy['classification'] == 'healthy_pair_passed' and healthy['passed'] is True
    assert healthy['appSha256'] == _APP and healthy['testSha256'] == _TEST
    assert healthy['waitingMethodCountsAsPass'] is False and healthy['cleanupErrors'] == []
    assert interrupted['classification'] == 'interrupted_pair_passed' and interrupted['passed'] is True
    assert interrupted['appSha256'] == _APP and interrupted['testSha256'] == _TEST
    assert interrupted['cleanupErrors'] == []
    assert interrupted['checkpointValidated'] is True
    assert interrupted['explicitValidationForceStop'] is True
    assert interrupted['oldProcessVerifiedGone'] is True
    assert interrupted['reopenStartedOnlyAfterPostStopExport'] is True
    assert interrupted['postStopExportVerified'] is True
    assert interrupted['waitingMethodCountsAsPass'] is False
    assert interrupted['interruptedPrepareRunner']['passed'] is False, \
        'The externally force-stopped waiting method must not be counted as a pass'
    prerequisite = interrupted['healthyPrerequisite']
    assert prerequisite['sameFrozenApks'] is True
    assert prerequisite['path'] == str(healthy_path)
    assert prerequisite['sha256'] == hashlib.sha256(healthy_path.read_bytes()).hexdigest()
    reopen = interrupted['reopenRunner']
    assert reopen['passed'] is True and reopen['complete'] is True
    assert [(row['class'], row['test'], row['code']) for row in reopen['terminal']] == [
        ('voice.app.ExtensionCrashRecoveryDeviceTest',
         'EXT02_reopenInterruptedUpdateInANewInstrumentationProcess', 0)]
    report = interrupted['reopenReport']
    assert report['checkpointSha256'] == interrupted['markerSha256']
    assert report['expectedCommittedVersion'] == report['registeredVersion'] == report['diskVersion'] == '1.0.0'
    assert report['registryError'] == report['diskError'] == report['freshProviderError'] == ''
    quickjs = report['freshAndroidQuickJsResult']
    if isinstance(quickjs, str):
        quickjs = json.loads(quickjs)
    assert [row['bookTitle'] for row in quickjs] == ['EXT02_' + interrupted['caseId'] + '_V1']
    assert report['beforeSnapshot'].endswith('/reopen-before-installed-read/snapshot.json')
    assert report['afterSnapshot'].endswith('/reopen-after-fresh-provider/snapshot.json')
    assert healthy['caseId'] != interrupted['caseId']
    for label, directory, controller, detail in (
        (_HEALTHY + '-reviewed', healthy_dir, healthy,
         'Round8 EXT02健康进程控制（#118包）通过：同一冻结APK先提交健康v2并写入checkpoint，再在新仪器进程中重开并核对注册表/脚本/QuickJS；'
         'businessReproduced=false，不把等待方法或健康控制当作中断恢复业务通过。'),
        (_INTERRUPTED + '-reviewed', interrupted_dir, interrupted,
         'Round8 EXT02真实中断恢复（#118包）通过：checkpoint验证后由外部am force-stop终止仪器进程，确认旧进程消失、先导出证据再启动新进程；'
         '重开后registry/磁盘/新Android QuickJS均为已提交的v1（1.0.0），checkpoint hash与恢复报告绑定。'
         '被强停的等待方法不计PASS；仅该两次rename后/v2 registry提交前窗口，不含断电、多进程或全部kill窗口。'),
    ):
        evidence = [api.rel(controller_path) for controller_path in (directory / 'controller.json',)]
        for name in ('prepare.txt', 'reopen.txt', 'reopen-passed.json', 'checkpoint-snapshot.json',
                     'reopen-after-snapshot.json'):
            candidate = directory / name
            if candidate.exists():
                api.text(candidate)
                evidence.append(api.rel(candidate))
        run = {'label': label, 'review': api.REVIEW, 'round': 8, 'kind': 'extension_process_recovery',
               'mode': controller['mode'], 'outcome': controller['classification'],
               'passed': controller['passed'], 'waitingMethodCountsAsPass': False,
               'caseId': controller['caseId'],
               'postStopExportVerified': controller['postStopExportVerified'],
               'checkpointValidated': controller.get('checkpointValidated'),
               'oldProcessVerifiedGone': controller.get('oldProcessVerifiedGone'),
               'reopenStartedOnlyAfterPostStopExport': controller.get('reopenStartedOnlyAfterPostStopExport'),
               'reopenRunner': controller.get('reopenRunner'),
               'reopenReport': controller.get('reopenReport'),
               'artifactLabel': 'round8-validation-118', 'installedApks': controller['installedApks'],
               'deviceBusinessTestsExecuted': 1 if controller.get('reopenRunner') else 0,
               'deviceValidated': True, 'fullUiValidated': False, 'fullFindingClosed': False,
               'original94StatusesChanged': False, 'scope': 'device_extension_process_recovery',
               'detail': detail, 'evidence': evidence}
        _upsert(api.BATCHES, run)
        history = model.setdefault('round8Review', {})
        _upsert(history.setdefault('ext02CrashRecovery118History', []), run)
        api.add(history.setdefault('regressionBatches', []), label)
        api.attach(items['EXT-02'], {key: value for key, value in run.items() if key != 'evidence'},
                   evidence, True)
        notes.append(detail)
        runs.append(run)
    item = items['EXT-02']
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    for detail in notes:
        if detail not in assessment['detail']:
            assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, healthyPairOnCurrentApk=True,
                      interruptedWindowRecoveredOnCurrentApk=True, fullUiValidated=False,
                      fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '本轮EXT02复核批次为' + _HEALTHY + '-reviewed与' + _INTERRUPTED + '-reviewed，绑定#118包；'
            '断电、多进程、恢复自身再次kill及提交后清理故障仍只有宿主或未覆盖证据。')
    assert all(value == before[key] for key, value in items.items() if key != 'EXT-02')
    # Distinct '-reviewed' labels keep the root stage's own EXT02 records intact while adding this review.
    for field in ('deviceRuns', 'deviceEvidence', 'limits'):
        for value in before['EXT-02'].get(field, []):
            assert value in item.get(field, []), (field, value)
    return notes
