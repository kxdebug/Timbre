"""Register archived PB01 real-service-destruction device batches #122/#123; reads only."""
from copy import deepcopy
from datetime import datetime
import hashlib
import re

_LABEL122 = 'round8-pb01-teardown-device-122'
_LABEL123 = 'round8-pb01-teardown-stages-123'
_METHOD = 'pb01ActivePausedSessionFlushesOnActualServiceDestructionAndMainResumes'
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
    B = R / '.device-validation/review-fixes-20261207'
    L = B / 'logs'
    before = deepcopy(items)
    runs = []
    for label, marker in ((_LABEL122, 'logSha256'), (_LABEL123, 'rawSha256')):
        meta_path, raw_path = L / (label + '.json'), L / (label + '.txt')
        meta, raw = api.load(meta_path), api.text(raw_path)
        assert meta['passed'] is True and meta['installedApks']
        assert hashlib.sha256(raw_path.read_bytes()).hexdigest() == meta[marker]
        for package, expected in (('app.timbre.audiobook.validation', _APP),
                                  ('app.timbre.audiobook.validation.test', _TEST)):
            assert meta['installedApks'][package]['sha256'] == expected, (label, package)
            assert meta['installedApks'][package]['matchingArchivedApks'], (label, package)
        cases, facts = api.old.parse_device(raw)
        assert facts['completeRun'] and not facts['processCrashed']
        assert facts['reportedCount'] == facts['selectedCount'] == len(cases) == 1
        assert cases[0]['class'] == 'voice.app.PlaybackTeardownRegressionDeviceTest'
        assert cases[0]['test'] == _METHOD and cases[0]['passed']
        stages = None
        if label == _LABEL123:
            stage_path = L / (label + '-stages.txt')
            stages = api.text(stage_path)
            assert hashlib.sha256(stage_path.read_bytes()).hexdigest() == meta['stagesSha256']
            assert all(meta['stageMarkers'].values())
            assert 'MAIN_STALLED_AFTER_SQLITE_COMMIT' not in stages
            order = ['BEGIN', 'PB01 ACTIVE_MEDIA', 'PB01 STOP_ACCEPTED', 'PB01 SQLITE_COMMIT_AFTER_STOP',
                     'PB01 MAIN_AFTER_SQLITE_COMMIT', 'PB01 DESTROY_COMPLETED']
            positions = [stages.index(marker) for marker in order]
            assert positions == sorted(positions)
            assert 'responsive=true' in stages
            assert re.search(r'PB01 ACTIVE_MEDIA .*paused=', stages)
        evidence = [api.rel(meta_path), api.rel(raw_path)]
        if label == _LABEL123:
            api.add(evidence, api.rel(L / (label + '-stages.txt')))
        detail = ('Round8 #' + label.split('-')[-1] + '在#118验证包上首次设备执行PB01真实PlaybackService销毁方法并PASS：'
                  '真实播放→暂停→只释放唯一测试controller→框架接受stopService→独立只读SQLite观察到活动条目提交→'
                  '50ms Main心跳responsive=true→serviceRunning=false→DESTROY_COMPLETED。' +
                  ('阶段logcat按BEGIN/ACTIVE_MEDIA/STOP_ACCEPTED/SQLITE_COMMIT_AFTER_STOP/MAIN_AFTER_SQLITE_COMMIT/DESTROY_COMPLETED顺序归档，未出现MAIN_STALLED分支。'
                   if stages else '该批仅保存runner与原始输出；分阶段logcat由后续#123补采。') +
                  '仅组件/服务生命周期窗口，不代表完整应用导航或物理机。')
        run = {'label': label, 'review': api.REVIEW, 'round': 8, 'kind': 'device_component', **facts,
               'passed': True, 'passedCount': 1, 'cases': cases, 'installedApks': meta['installedApks'],
               'artifactLabel': 'round8-validation-118', 'startedAt': meta['startedAt'],
               'finishedAt': meta['finishedAt'], 'realServiceDestruction': True,
               'stageMarkersVerified': label == _LABEL123, 'mainStallObserved': False,
               'deviceBusinessTestsExecuted': 1, 'deviceValidated': True, 'fullUiValidated': False,
               'fullFindingClosed': False, 'original94StatusesChanged': False,
               'scope': 'device_service_lifecycle_component', 'detail': detail,
               'evidence': evidence}
        if stages is not None:
            run['stageOrder'] = ['BEGIN', 'PB01 ACTIVE_MEDIA', 'PB01 STOP_ACCEPTED',
                                 'PB01 SQLITE_COMMIT_AFTER_STOP', 'PB01 MAIN_AFTER_SQLITE_COMMIT',
                                 'PB01 DESTROY_COMPLETED']
            run['mainResponsiveWithinHeartbeat'] = True
        runs.append(run)
    history = model.setdefault('round8Review', {})
    for run in runs:
        _upsert(api.BATCHES, run)
        _upsert(history.setdefault('pb01TeardownDevice122Through123History', []), run)
        api.add(history.setdefault('regressionBatches', []), run['label'])
        api.attach(items['PB-01'], {key: value for key, value in run.items() if key != 'evidence'},
                   run['evidence'], True)
    item = items['PB-01']
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    for run in runs:
        if run['detail'] not in assessment['detail']:
            assessment['detail'] = (assessment['detail'] + ' ' + run['detail']).strip()
    assessment.update(review=api.REVIEW, realServiceDestructionDeviceValidated=True,
                      mainStallObserved=False, fullUiValidated=False, fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '#122/#123只覆盖#118包上的单次真实服务销毁窗口，不是完整应用导航、重复压力或物理机验证。')
    assert all(value == before[key] for key, value in items.items() if key != 'PB-01')
    assert all(value in item.get(field, []) for field in ('deviceRuns', 'deviceEvidence', 'limits')
               for value in before['PB-01'].get(field, []))
    return [run['detail'] for run in runs]
