"""Register the #118-package playback device class rerun (#137); reads archives only."""
from copy import deepcopy
import hashlib

_LABEL = 'round8-playback-regression-137'
_APP = '6b0893cda1dee1f1b55a456986d682c8159468d1582e467cecea8e1b355591b9'
_TEST = 'efb69e71ab270cec4bc5c1ee635d7926002653d17032de7fc56168322aa80a4d'
_EXPECTED = {
    'pb01ServiceDestructionKeepsRealAndroidMainResponsive': 'PB-01',
    'pb03EqualLengthOnlineDirectoryReplacementUpdatesActualSessionQueue': 'PB-03',
    'pb04PlayableBrowserChapterActuallySelectsTargetChapter': 'PB-04',
    'pb06SameControllerRecoversAfterOneRealBindFailure': 'PB-06',
    'pb07PausedChoiceOfChapter37DoesNotResolveSavedChapter1': 'PB-07',
    'pb08SwitchingBooksStartsNextPrefetchWithoutWaitingForOldDownload': 'PB-08',
    'pb08DisablingPrefetchStopsActualBackgroundCacheWrites': 'PB-08',
    'pb09UnknownOnlineChapterCanPlayBeyondThirtyMinutes': 'PB-09',
}


def register(api, model, items) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    before = deepcopy(items)
    meta_path, raw_path = L / (_LABEL + '.json'), L / (_LABEL + '.txt')
    meta, raw = api.load(meta_path), api.text(raw_path)
    assert meta['passed'] is True and meta['timedOut'] is False and meta['testsPassed'] == 8
    assert hashlib.sha256(raw_path.read_bytes()).hexdigest() == meta['logSha256']
    for package, expected in (('app.timbre.audiobook.validation', _APP),
                              ('app.timbre.audiobook.validation.test', _TEST)):
        assert meta['installedApks'][package]['sha256'] == expected, package
        assert meta['installedApks'][package]['matchingArchivedApks'], package
    cases, facts = api.old.parse_device(raw)
    assert facts['completeRun'] and not facts['processCrashed']
    assert facts['reportedCount'] == facts['selectedCount'] == len(cases) == 8
    by_name = {case['test']: case for case in cases}
    assert set(by_name) == set(_EXPECTED), set(by_name) ^ set(_EXPECTED)
    assert all(case['passed'] for case in cases)
    assert all(case['class'] == 'voice.app.PlaybackRegressionDeviceTest' for case in cases)
    detail = ('Round8 #137在#118验证包上重跑PlaybackRegressionDeviceTest完整8/8：'
              'PB-01真实Android Main响应、PB-03等长在线目录替换后真实会话队列、PB-04可播放浏览章节选择、'
              'PB-06单次真实bind失败后同controller恢复、PB-07暂停态第37章不解析为已保存第1章、'
              'PB-08切换书不等旧下载与禁用预取停止后台写、PB-09未知在线章节超过30分钟可播放。'
              '这是当前生产代码（含既有播放修复）上的设备组件重跑，不是完整应用导航、真实厂商CDN或物理机证据；'
              '各项原有limits与历史失败继续保留，不因本批升级为完整发现闭环。')
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'device_component',
           **facts, 'cases': cases, 'installedApks': meta['installedApks'],
           'artifactLabel': 'round8-validation-118', 'passed': True, 'passedCount': 8,
           'findingCoverage': _EXPECTED, 'deviceBusinessTestsExecuted': 8,
           'deviceValidated': True, 'fullUiValidated': False, 'fullFindingClosed': False,
           'original94StatusesChanged': False, 'scope': 'device_playback_component',
           'detail': detail, 'evidence': [api.rel(meta_path), api.rel(raw_path),
                                          '.device-validation/review-fixes-20261207/round8-playback-regression-137-device-evidence.tar']}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('playbackDevice137History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    touched = sorted(set(_EXPECTED.values()))
    for finding in touched:
        item = items[finding]
        api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, run['evidence'], True)
        assessment = item.setdefault('currentAssessment', {'detail': ''})
        if detail not in assessment['detail']:
            assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
        assessment.update(review=api.REVIEW, playbackDeviceClassRerunOn118=True, fullUiValidated=False,
                          fullFindingClosed=False)
        api.add(item.setdefault('limits', []),
                '#137仅为#118包上PlaybackRegressionDeviceTest整类8/8重跑；不覆盖完整应用导航、真实厂商CDN/账户或物理机。')
    assert all(items[key] == before[key] for key in items if key not in touched)
    return [detail]
