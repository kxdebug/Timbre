"""Register the #118-package bookshelf state device rerun (#138); reads archives only."""
from copy import deepcopy
import hashlib

_LABEL = 'round8-bookshelf-state-138'
_APP = '6b0893cda1dee1f1b55a456986d682c8159468d1582e467cecea8e1b355591b9'
_TEST = 'efb69e71ab270cec4bc5c1ee635d7926002653d17032de7fc56168322aa80a4d'
_EXPECTED = {
    'BSH01_knownDurationsKeepThreeCategoriesAfterRoomRoundTrip': 'BSH-01',
    'BSH01_laterUnknownDurationChapterCountsAsStarted': 'BSH-01',
    'BSH01_unknownLaterChaptersDoNotMarkTheBookFinished': 'BSH-01',
    'BSH03_defaultFolderOrderAndMembershipSurviveDiskBackup': 'BSH-03',
    'BSH03_manualTileOrderSurvivesDiskBackup': 'BSH-03',
}


def register(api, model, items) -> list[str]:
    R = api.R
    B = R / '.device-validation/review-fixes-20261207'
    L = B / 'logs'
    before = deepcopy(items)
    meta_path, raw_path = L / (_LABEL + '.json'), L / (_LABEL + '.txt')
    meta, raw = api.load(meta_path), api.text(raw_path)
    assert meta['passed'] is True and meta['timedOut'] is False and meta['testsPassed'] == 5
    assert hashlib.sha256(raw_path.read_bytes()).hexdigest() == meta['logSha256']
    for package, expected in (('app.timbre.audiobook.validation', _APP),
                              ('app.timbre.audiobook.validation.test', _TEST)):
        assert meta['installedApks'][package]['sha256'] == expected, package
        assert meta['installedApks'][package]['matchingArchivedApks'], package
    cases, facts = api.old.parse_device(raw)
    assert facts['completeRun'] and not facts['processCrashed']
    assert facts['reportedCount'] == facts['selectedCount'] == len(cases) == 5
    by_name = {case['test']: case for case in cases}
    assert set(by_name) == set(_EXPECTED), set(by_name) ^ set(_EXPECTED)
    assert all(case['passed'] and case['class'] == 'voice.app.BookshelfStateRegressionDeviceTest' for case in cases)
    archive_path = B / (_LABEL + '-device-evidence.tar')
    archive = api.load(B / (_LABEL + '-device-evidence.json'))
    assert archive['sha256'] == hashlib.sha256(archive_path.read_bytes()).hexdigest()
    assert archive['bytes'] == archive_path.stat().st_size
    assert isinstance(archive['entries'], list) and archive['entries'] and archive['exitCode'] == 0
    assert archive['archive'] == api.rel(archive_path)
    detail = ('Round8 #138在#118验证包上重跑BookshelfStateRegressionDeviceTest完整5/5：'
              'BSH-01三分组已知时长经Room往返保持、后续未知时长章节计入已开始而不误判读完；'
              'BSH-03默认文件夹顺序/成员与手动磁贴顺序经真实磁盘备份恢复保持。'
              '这是当前生产代码上的设备组件重跑，归档tar成员与runner身份已核；'
              '不代表完整书架入口、真实用户数据或物理机，各项原limits与历史失败保留。')
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'device_component',
           **facts, 'cases': cases, 'installedApks': meta['installedApks'],
           'artifactLabel': 'round8-validation-118', 'passed': True, 'passedCount': 5,
           'findingCoverage': _EXPECTED, 'deviceEvidenceArchive': archive,
           'deviceBusinessTestsExecuted': 5, 'deviceValidated': True, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False,
           'scope': 'device_bookshelf_state_component', 'detail': detail,
           'evidence': [api.rel(meta_path), api.rel(raw_path), api.rel(B / (_LABEL + '-device-evidence.json')),
                        api.rel(archive_path)]}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('bookshelfStateDevice138History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    touched = sorted(set(_EXPECTED.values()))
    for finding in touched:
        item = items[finding]
        api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, run['evidence'], True)
        assessment = item.setdefault('currentAssessment', {'detail': ''})
        if detail not in assessment['detail']:
            assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
        assessment.update(review=api.REVIEW, bookshelfStateDeviceRerunOn118=True,
                          fullUiValidated=False, fullFindingClosed=False)
        api.add(item.setdefault('limits', []),
                '#138仅为#118包上BookshelfStateRegressionDeviceTest整类5/5重跑；不覆盖完整书架入口或真实用户数据。')
    assert all(items[key] == before[key] for key in items if key not in touched)
    return [detail]
