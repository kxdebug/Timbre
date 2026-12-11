"""Register the first device execution of SleepTimerIntegrationTest (#129); failure retained."""
from copy import deepcopy
import hashlib

_LABEL = 'round8-sleeptimer-integration-129'
_APP = '6b0893cda1dee1f1b55a456986d682c8159468d1582e467cecea8e1b355591b9'
_TEST = 'efb69e71ab270cec4bc5c1ee635d7926002653d17032de7fc56168322aa80a4d'


def register(api, model, items) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    before = deepcopy(items)
    meta_path, raw_path = L / (_LABEL + '.json'), L / (_LABEL + '.txt')
    meta, raw = api.load(meta_path), api.text(raw_path)
    assert meta['passed'] is False and meta['timedOut'] is False and meta['adbExitCode'] == 0
    assert 'FAILURES!!!' in raw and 'Tests run: 2,  Failures: 1' in raw
    assert hashlib.sha256(raw_path.read_bytes()).hexdigest() == meta['logSha256']
    for package, expected in (('app.timbre.audiobook.validation', _APP),
                              ('app.timbre.audiobook.validation.test', _TEST)):
        assert meta['installedApks'][package]['sha256'] == expected, package
    cases, facts = api.old.parse_device(raw)
    assert facts['completeRun'] and not facts['processCrashed']
    assert facts['reportedCount'] == facts['selectedCount'] == 2
    by_name = {case['test']: case for case in cases}
    assert set(by_name) == {'testWithTimedMode', 'testWithEndOfChapterMode'}
    assert by_name['testWithTimedMode']['passed'] is True
    failing = by_name['testWithEndOfChapterMode']
    assert failing['passed'] is False
    assert 'UncompletedCoroutinesError' in failing['failure']
    assert 'After waiting for 1m, the test body did not run to completion' in failing['failure']
    detail = ('Round8 #129首次在#118验证包设备执行SleepTimerIntegrationTest：2项中testWithTimedMode通过，'
              'testWithEndOfChapterMode在runTest默认1分钟墙钟超时内测试体未完成而失败（UncompletedCoroutinesError）。'
              '失败信息只证明测试体未在超时内结束；它等待真实播放/位置状态，'
              '但本轮没有取得该等待具体停在哪一行的证据，因此根因未确定，不能据此认定产品章尾休眠缺陷，也不据此关闭SV项。'
              '保留失败，未修改oracle、未缩短章节或改用虚拟时间换绿。')
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'device_component',
           **facts, 'cases': cases, 'installedApks': meta['installedApks'],
           'artifactLabel': 'round8-validation-118', 'passed': False, 'passedCount': 1,
           'classification': 'device_wallclock_timeout_root_cause_unresolved',
           'timedModePassed': True, 'endOfChapterTimedOut': True,
           'oracleChanged': False, 'detail': detail,
           'evidence': [api.rel(meta_path), api.rel(raw_path)],
           'deviceBusinessTestsExecuted': 2, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False,
           'scope': 'device_component_with_retained_fixture_failure'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('sleepTimerIntegrationDevice129History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    for finding in ('SV-01', 'SV-02', 'SV-03', 'SV-04'):
        item = items[finding]
        api.add(item.setdefault('limits', []),
                '#129首次设备执行SleepTimerIntegrationTest：定时模式通过，章尾模式在runTest 60秒超时内测试体未完成，'
                '等待停点与根因未确定，未证明产品缺陷，不关闭本项。')
    assert all(items[key] == before[key] for key in items if not key.startswith('SV-'))
    return [detail]
