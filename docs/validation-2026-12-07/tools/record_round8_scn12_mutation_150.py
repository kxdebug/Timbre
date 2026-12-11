"""Register the SCN-12 mutation experiment (#150 mutation red, #151 restored green)."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_PRODUCER = 'core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt'
_MUTATION = 'round8-scn12-mutation-150'
_RESTORED = 'round8-scn12-restored-151'
_FAILING = 'SCN12_legacyNoArtMarkerDoesNotSuppressRecoveredEmbeddedCover'
_CONTROL = 'SCN12_currentFormatNoArtMarkerDoesSuppressTheNextExtraction'


def _suite(api, label):
    logs = api.R / '.device-validation/review-fixes-20261207/logs'
    meta = api.load(logs / (label + '.json'))
    summary = api.load(logs / (label + '-junit/summary.json'))
    suite = next(row for row in summary['suites'] if row['suite'] == 'voice.core.scanner.CoverFailureRegressionTest')
    root = ET.fromstring(api.text(api.R / suite['xml']))
    stamp = datetime.fromisoformat(root.attrib['timestamp'].replace('Z', '+00:00'))
    started = datetime.fromisoformat(meta['startedAt'])
    finished = datetime.fromisoformat(meta['finishedAt'])
    assert started <= stamp <= finished, (label, stamp)
    return meta, summary, root


def register(api, model, items) -> list[str]:
    R = api.R
    before = deepcopy(items)
    producer = api.text(R / _PRODUCER)
    assert 'append("embedded-cover-v2|")' in producer, 'production marker prefix must be restored'
    mutated_meta, mutated_summary, mutated_root = _suite(api, _MUTATION)
    assert mutated_meta['exitCode'] == 1
    assert mutated_summary['failures'] == 1 and mutated_summary['tests'] == 7
    failed = [case.attrib['name'] for case in mutated_root.findall('testcase')
              if case.find('failure') is not None or case.find('error') is not None]
    assert failed == [_FAILING], failed
    failure_text = mutated_root.find('.//failure').text or ''
    assert 'an old no-art marker must permit one fresh extraction' in failure_text
    assert 'expected:<1> but was:<0>' in failure_text
    control_case = next(case for case in mutated_root.findall('testcase') if case.attrib['name'] == _CONTROL)
    assert control_case.find('failure') is None and control_case.find('error') is None
    restored_meta, restored_summary, restored_root = _suite(api, _RESTORED)
    assert restored_meta['exitCode'] == 0 and restored_summary['failures'] == 0
    assert restored_summary['tests'] == 7
    assert not restored_root.findall('.//failure') and not restored_root.findall('.//error')
    logs = R / '.device-validation/review-fixes-20261207/logs'
    detail = ('Round8 #150/#151对SCN-12做突变实验，验证新双向oracle真实有效：'
              '正常代码下7/7通过；故意删除生产CoverScanner.markerFile的embedded-cover-v2|前缀后，'
              '旧的SCN12_legacyNoArtMarkerDoesNotSuppressRecoveredEmbeddedCover由openAttempts=1变为0而红'
              '（expected:<1> but was:<0>），同时新增正控制仍绿；恢复前缀后重新7/7绿。'
              '这证实原SCN-12唯一断言确实依赖生产前缀而非恒真，且新增正控制提供"当前格式marker必须抑制"的反向约束，'
              '使该文件不再存在"扫描器完全不读marker也能通过"的自证通道。'
              '突变仅在本机临时施加并已恢复，生产代码当前含v2前缀；仍属宿主扫描组件证据。')
    evidence = [api.rel(logs / (_MUTATION + '.log')), api.rel(logs / (_MUTATION + '-junit/summary.json')),
                api.rel(logs / (_RESTORED + '.log')), api.rel(logs / (_RESTORED + '-junit/summary.json')),
                api.rel(R / _PRODUCER)]
    for label in (_MUTATION, _RESTORED):
        for xml in sorted((logs / (label + '-junit/core/scanner/testDebugUnitTest')).glob('*CoverFailure*.xml')):
            api.text(xml)
            evidence.append(api.rel(xml))
    for path in evidence:
        assert (R / path).exists(), path
    run = {'label': 'scn12-mutation-experiment-150-151', 'review': api.REVIEW, 'round': 8,
           'kind': 'host_mutation_experiment', 'mutationTarget': _PRODUCER,
           'mutation': 'remove append("embedded-cover-v2|") from markerFile digest input',
           'mutationAppliedTemporarily': True, 'mutationRestored': True,
           'normalState': {'tests': 7, 'failures': 0},
           'mutatedState': {'tests': 7, 'failures': 1, 'failedTest': _FAILING,
                            'failure': 'expected:<1> but was:<0>', 'controlStillGreen': True},
           'restoredState': {'tests': 7, 'failures': 0},
           'confirmsOracleDependsOnProductionPrefix': True,
           'confirmsSelfReferentialGapClosed': True,
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('scn12Mutation150History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), run['label'])
    item = items['SCN-12']
    api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, evidence, True)
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    if detail not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, mutationVerifiedOracle=True, mutationRestored=True,
                      fullUiValidated=False, fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '#150突变实验只针对marker前缀这一条路径；SCN-12仍缺设备/完整扫描流程与真实用户封面库证据。')
    for key in items:
        if key != 'SCN-12':
            assert items[key] == before[key], key
    for value in before['SCN-12'].get('limits', []):
        assert value in item.get('limits', [])
    return [detail]
