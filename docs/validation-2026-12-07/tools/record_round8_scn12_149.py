"""Register the SCN-12 bidirectional no-art-marker oracle (#149) closing the self-referential gap."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_LABEL = 'round8-scn12-control-149'
_PATH = 'core/scanner/src/test/kotlin/voice/core/scanner/CoverFailureRegressionTest.kt'
_NEW_TEST = 'SCN12_currentFormatNoArtMarkerDoesSuppressTheNextExtraction'
_OLD_TEST = 'SCN12_legacyNoArtMarkerDoesNotSuppressRecoveredEmbeddedCover'


def register(api, model, items) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    before = deepcopy(items)
    source = api.text(R / _PATH)
    assert _NEW_TEST in source and _OLD_TEST in source
    assert 'append("embedded-cover-v2|")' in source
    assert 'assertEquals(0, provider.openAttempts, "a current-format no-art marker must suppress the extraction")' in source
    assert 'assertEquals(1, provider.openAttempts, "an old no-art marker must permit one fresh extraction")' in source
    producer = api.text(R / 'core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt')
    assert 'append("embedded-cover-v2|")' in producer
    meta_path, log_path = L / (_LABEL + '.json'), L / (_LABEL + '.log')
    meta, raw = api.load(meta_path), api.text(log_path)
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw and '--rerun-tasks' in meta['command']
    assert '> Task :core:scanner:testDebugUnitTest\n' in raw
    started, finished = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
    summary_path = L / (_LABEL + '-junit/summary.json')
    summary = api.load(summary_path)
    assert summary['label'] == _LABEL and summary['failures'] == 0 and summary['errors'] == 0
    suite = next(row for row in summary['suites'] if row['suite'] == 'voice.core.scanner.CoverFailureRegressionTest')
    assert suite['tests'] == 7
    root = ET.fromstring(api.text(R / suite['xml']))
    stamp = root.attrib['timestamp']
    assert stamp == suite['timestamp']
    observed = datetime.fromisoformat(stamp.replace('Z', '+00:00'))
    assert started <= observed <= finished, stamp
    names = {case.attrib['name'] for case in root.findall('testcase')}
    assert names == {'SET03_failedDatabaseCommitKeepsOldCoverAndCleansStaging',
                     'SET03_successfulSaveCommitsTheImageBeforeRemovingTheOldCover',
                     'SCN12_transientEmbeddedCoverIoFailureIsRetriedWithoutChangingFileMetadata',
                     'SET03_outputIoFailureKeepsTheOldCoverAndItsMarkers',
                     'SET03_encoderReturningFalseCannotPublishAnEmptyCover',
                     _NEW_TEST, _OLD_TEST}, names
    assert not root.findall('.//failure') and not root.findall('.//error')
    detail = ('Round8 #149修复SCN-12 oracle自证：原唯一断言"旧marker允许重新提取后openAttempts==1"在新版'
              'embedded-cover-v2|前缀下本来就成立——即使扫描器完全不读marker目录也会通过，无法区分'
              '"正确忽略旧格式"与"根本不读marker"。新增同文件SCN12_currentFormatNoArtMarkerDoesSuppressTheNextExtraction'
              '作为正控制：用生产同一摘要格式写入当前marker，断言openAttempts==0且旧封面保持不变。'
              '两者构成双向oracle（旧格式不抑制、当前格式抑制），fresh7/7通过。'
              '这只证明宿主扫描组件对两种marker格式的区分行为，不代表设备、完整扫描流程或真实用户封面库。')
    evidence = [api.rel(meta_path), api.rel(log_path), api.rel(summary_path), api.rel(R / suite['xml']),
                api.rel(R / _PATH), 'core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt']
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'host_oracle_hardening',
           'totals': {'tests': 7, 'failures': 0, 'errors': 0, 'skipped': 0}, 'exitCode': 0,
           'freshTestsExecuted': 7, 'junitRead': True, 'forcedRerun': True,
           'oracleHardened': True, 'oraclePath': _PATH, 'addedTest': _NEW_TEST,
           'bidirectionalOracle': {'legacyFormatExpectedOpenAttempts': 1,
                                   'currentFormatExpectedOpenAttempts': 0},
           'selfReferentialGapClosed': True,
           'detail': detail, 'evidence': evidence,
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('scn12Control149History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    item = items['SCN-12']
    api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, evidence, True)
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    if detail not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, oracleHardened=True, selfReferentialGapClosed=True,
                      fullUiValidated=False, fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '#149已用双向marker对照消除SCN-12的自证通道；仍属宿主扫描组件证据，'
            '不覆盖设备、完整扫描流程或真实用户封面库。')
    for key in items:
        if key != 'SCN-12':
            assert items[key] == before[key], key
    for value in before['SCN-12'].get('limits', []):
        assert value in item.get('limits', [])
    return [detail]
