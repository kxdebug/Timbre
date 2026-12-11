"""Register the corrected SCN-12 control and its second mutation experiment (#152/#153/#154)."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_PRODUCER = 'core/scanner/src/main/kotlin/voice/core/scanner/CoverScanner.kt'
_TEST_PATH = 'core/scanner/src/test/kotlin/voice/core/scanner/CoverFailureRegressionTest.kt'
_FIXED = 'round8-scn12-control-fix-152'
_MUTATION = 'round8-scn12-mutation-v2-153'
_RESTORED = 'round8-scn12-restored-v2-154'
_LEGACY = 'SCN12_legacyNoArtMarkerDoesNotSuppressRecoveredEmbeddedCover'
_CONTROL = 'SCN12_currentFormatNoArtMarkerDoesSuppressTheNextExtraction'


def _load(api, label, expect_junit=True):
    logs = api.R / '.device-validation/review-fixes-20261207/logs'
    meta = api.load(logs / (label + '.json'))
    log_text = api.text(logs / (label + '.log'))
    if not expect_junit:
        # #152 archived only its raw log: its build directory XML was overwritten by the later #154 run, so no
        # XML is attributed to it.
        assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in log_text
        assert '114 actionable tasks: 114 executed' in log_text
        return meta, None, None
    summary = api.load(logs / (label + '-junit/summary.json'))
    suite = next(row for row in summary['suites'] if row['suite'] == 'voice.core.scanner.CoverFailureRegressionTest')
    root = ET.fromstring(api.text(api.R / suite['xml']))
    stamp = datetime.fromisoformat(root.attrib['timestamp'].replace('Z', '+00:00'))
    assert datetime.fromisoformat(meta['startedAt']) <= stamp <= datetime.fromisoformat(meta['finishedAt']), label
    return meta, summary, root


def register(api, model, items) -> list[str]:
    R = api.R
    before = deepcopy(items)
    source = api.text(R / _TEST_PATH)
    assert source.count('saver.markGeneratedCover(env.id)') >= 2, 'both marker cases must remember the drawn cover'
    assert 'append("embedded-cover-v2|")' in api.text(R / _PRODUCER)

    fixed_meta, fixed_summary, fixed_root = _load(api, _FIXED, expect_junit=False)
    assert fixed_meta['exitCode'] == 0

    mut_meta, mut_summary, mut_root = _load(api, _MUTATION)
    assert mut_meta['exitCode'] == 1
    failed = sorted(case.attrib['name'] for case in mut_root.findall('testcase')
                    if case.find('failure') is not None or case.find('error') is not None)
    assert failed == sorted([_CONTROL, _LEGACY]), failed
    control_failure = next(case for case in mut_root.findall('testcase')
                           if case.attrib['name'] == _CONTROL).find('failure').text or ''
    assert 'a current-format no-art marker must suppress the extraction' in control_failure

    res_meta, res_summary, res_root = _load(api, _RESTORED)
    assert res_meta['exitCode'] == 0 and res_summary['failures'] == 0 and res_summary['tests'] == 7
    assert not res_root.findall('.//failure')

    logs = R / '.device-validation/review-fixes-20261207/logs'
    detail = ('Round8 #152修正#149引入的空转正控制：原SCN12_currentFormatNoArtMarkerDoesSuppressTheNextExtraction'
              '漏写saver.markGeneratedCover(env.id)，使扫描在CoverScanner L107的!hasGeneratedCover分支提前返回，'
              '无论marker是否存在openAttempts恒为0，因此#150突变下该用例仍绿——它当时并未验证marker。'
              '补齐后#153重做同一突变（删除生产embedded-cover-v2|前缀）：legacy与current两例同时变红'
              '（current报"a current-format no-art marker must suppress the extraction"），'
              '#154恢复生产代码后重新7/7绿。双向oracle由此具备真实区分能力，SCN-12自证通道确认闭合。'
              '注：#152批次只归档了原始日志——其构建目录XML随后被#154覆盖，未归属给#152。'
              '突变仅本机临时施加并已按备份恢复为字节一致；仍属宿主扫描组件证据。')
    evidence = [api.rel(R / _TEST_PATH), api.rel(R / _PRODUCER)]
    evidence.append(api.rel(logs / (_FIXED + '.json')))
    evidence.append(api.rel(logs / (_FIXED + '.log')))
    for label in (_MUTATION, _RESTORED):
        evidence.append(api.rel(logs / (label + '.log')))
        evidence.append(api.rel(logs / (label + '-junit/summary.json')))
        for xml in sorted((logs / (label + '-junit/core/scanner/testDebugUnitTest')).glob('*CoverFailure*.xml')):
            api.text(xml)
            evidence.append(api.rel(xml))
    for path in evidence:
        assert (R / path).exists(), path
    run = {'label': 'scn12-control-fix-and-mutation-152-154', 'review': api.REVIEW, 'round': 8,
           'kind': 'host_mutation_experiment_correction', 'mutationTarget': _PRODUCER,
           'mutation': 'remove append("embedded-cover-v2|") from markerFile digest input',
           'priorControlWasVacuous': True, 'vacuousControlReason':
               'missing saver.markGeneratedCover(env.id) made the scan return before reading either marker',
           'correction': 'added saver.markGeneratedCover(env.id) to the current-format control',
           'fixedState': {'tests': 7, 'failures': 0, 'junitArchived': False,
                          'junitArchivedReason': 'the build XML was overwritten by the later #154 run, so it is not '
                                                 'attributed to #152; only the raw BUILD SUCCESSFUL log is archived'},
           'mutatedState': {'tests': 7, 'failures': 2, 'failedTests': sorted([_CONTROL, _LEGACY])},
           'restoredState': {'tests': 7, 'failures': 0},
           'controlDiscriminatesMutation': True, 'mutationRestoredByteIdentical': True,
           'selfReferentialGapClosed': True,
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('scn12Correction152History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), run['label'])
    item = items['SCN-12']
    api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, evidence, True)
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    if detail not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, mutationVerifiedOracle=True, controlDiscriminatesMutation=True,
                      priorControlWasVacuous=True, fullUiValidated=False, fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '#153突变只针对marker前缀；SCN-12仍缺设备、完整扫描流程与真实用户封面库证据。'
            '另需注意#149初次加入的正控制曾为空转，已在#152修正，引用时不得使用#149的单向结论。')
    for key in items:
        if key != 'SCN-12':
            assert items[key] == before[key], key
    for value in before['SCN-12'].get('limits', []):
        assert value in item.get('limits', [])
    return [detail]
