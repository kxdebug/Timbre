"""Register the reviewed #121 CoverExtractor unreachable-null cleanup; reads archives only."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET


_PRODUCTION = 'core/scanner/src/main/kotlin/voice/core/scanner/CoverExtractor.kt'
_BEFORE = '7a0b62e1a6cd6c1a25476cbde85a7bd3b256b094296455e6383267b5d9929d64'
_AFTER = '1bdfcbd0dfc943822e5bd8176472d72e699349a43a989efc28ef9c58e5c9e43b'
_BATCH = 'round8-cover-nullable-cleanup-121'


def register(api, model, items) -> list[str]:
    R = api.R
    B = R / '.device-validation/review-fixes-20261207'
    L = B / 'logs'
    before = deepcopy(items)
    report = R / 'docs/validation-2026-12-07/parts/cleanup-reference-audit-round12.md'
    report_text = api.text(report)
    assert _BEFORE in report_text and _AFTER in report_text
    increment = R / 'docs/validation-2026-12-07/parts/baseline-diff-audit-round8-post117-increment.md'
    assert 'C-post117-01' in api.text(increment)
    evidence_media = B / 'logs/post117-increment-audit/media3-library-evidence.json'
    media = api.load(evidence_media)
    assert media
    source_path = B / (_BATCH + '-source-inputs.json')
    source = api.load(source_path)
    assert len(source['files']) == 1136
    verification_path = B / (_BATCH + '-source-verification.json')
    verification = api.load(verification_path)
    assert verification['passed'] is True and verification['checkedFiles'] == 1136
    assert all(verification[key] == [] for key in ('changed', 'added', 'removed'))
    meta_path, log_path = L / (_BATCH + '.json'), L / (_BATCH + '.log')
    meta, raw = api.load(meta_path), api.text(log_path)
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw
    assert ':core:scanner:testDebugUnitTest' in meta['command']
    assert '> Task :core:scanner:testDebugUnitTest\n' in raw
    started, finished = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
    assert datetime.fromisoformat(source['capturedAt']) <= started <= finished <= datetime.fromisoformat(verification['verifiedAt'])
    summary_path = L / (_BATCH + '-junit/summary.json')
    summary = api.load(summary_path)
    assert summary['label'] == _BATCH and summary['tests'] == 139 and summary['failures'] == 0 and summary['errors'] == 0
    assert len(summary['suites']) == 27
    evidence = [api.rel(meta_path), api.rel(log_path), api.rel(source_path), api.rel(verification_path),
                api.rel(report), api.rel(increment), api.rel(evidence_media)]
    xml_facts, names = [], set()
    for suite in summary['suites']:
        assert suite['module'] == 'core/scanner'
        path = R / suite['xml']
        root = ET.fromstring(api.text(path))
        stamp = root.attrib['timestamp']
        assert stamp == suite['timestamp']
        suite_start = datetime.fromisoformat(stamp.replace('Z', '+00:00'))
        assert started <= suite_start <= finished
        assert root.attrib['name'] == suite['suite']
        for key in ('tests', 'failures', 'errors'):
            assert int(root.attrib[key]) == suite[key]
        for case in root.findall('testcase'):
            names.add((suite['suite'], case.attrib['name']))
        xml_facts.append({'path': suite['xml'], 'sha256': api.INPUTS[api.rel(path)]['sha256'],
                          'timestamp': stamp, 'durationSeconds': root.attrib['time']})
        api.add(evidence, suite['xml'])
    assert ('voice.core.scanner.CoverExtractorCancellationRegressionTest',
            'cancellingPendingMetadataReleasesSourceAndPeriodBeforePreparationCompletes') in names
    assert len(names) == 139
    detail = ('Round8 #121仅删除CoverExtractor私有retrieveMetadata的不可空回退（TrackGroupArray?与唯一elvis）：'
              '依据#post117 C-post117-01及实际Media3 1.10.1 NonNullApi/STRICT javap证据；'
              '修复后:core:scanner:testDebugUnitTest fresh139/139、27 suite、含取消三例，1136输入事后无漂移。'
              '这是依赖合同内的不可达分支清理，不是新缺陷修复，也不证明违规实现绝不返回null；'
              '设备、完整扫描流程及阻塞I/O时限未新增。#118已安装APK不含本次清理。')
    run = {'label': _BATCH, 'review': api.REVIEW, 'round': 8, 'kind': 'host_cleanup_regression',
           'totals': {'tests': 139, 'failures': 0, 'errors': 0, 'skipped': 0}, 'exitCode': 0,
           'cases': [], 'sourceVerification': verification, 'sourceInputs': api.rel(source_path),
           'freshSuites': 27, 'freshTestsExecuted': 139, 'passedCount': 139, 'junitRead': True,
           'freshSuitesOnly': True, 'freshXmlVerified': xml_facts,
           'cleanup': {'path': _PRODUCTION, 'beforeSha256': _BEFORE, 'afterSha256': _AFTER,
                       'removed': ['private return type TrackGroupArray?', 'only call-site elvis ?: return false'],
                       'evidence': api.rel(increment), 'candidateId': 'C-post117-01',
                       'dependencyContract': 'Media3 1.10.1 NonNullApi + TYPE_USE/STRICT on inspector and exoplayer.source',
                       'nullGuaranteeForArbitraryImplementationsClaimed': False},
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'fullUnitPassed': False, 'original94StatusesChanged': False,
           'scope': 'host_component_only', 'detail': detail, 'evidence': list(dict.fromkeys(evidence))}
    history = model.setdefault('round8Review', {})
    api.BATCHES.append(run)
    history.setdefault('coverNullableCleanup121History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _BATCH)
    assert items == before
    return [detail]


def register_data_127(api, model) -> str:
    """Register the forced fresh data-module run on the same working tree as #121."""
    base = api.R / '.device-validation/review-fixes-20261207'
    logs = base / 'logs'
    label = 'round8-data-module-127'
    meta_path, log_path = logs / (label + '.json'), logs / (label + '.log')
    meta, raw = api.load(meta_path), api.text(log_path)
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw and '--rerun-tasks' in meta['command']
    assert '> Task :core:data:impl:testDebugUnitTest\n' in raw
    assert '97 actionable tasks: 97 executed' in raw
    started, finished = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
    summary_path = logs / (label + '-junit/summary.json')
    summary = api.load(summary_path)
    assert summary['label'] == label and summary['tests'] == 131 and summary['failures'] == 0 and summary['errors'] == 0
    assert len(summary['suites']) == 27
    evidence = [api.rel(meta_path), api.rel(log_path), api.rel(summary_path)]
    for suite in summary['suites']:
        path = api.R / suite['xml']
        stamp = ET.fromstring(api.text(path)).attrib['timestamp']
        assert stamp == suite['timestamp']
        observed = datetime.fromisoformat(stamp.replace('Z', '+00:00'))
        assert started <= observed <= finished, (suite['suite'], stamp)
        api.add(evidence, suite['xml'])
    detail = ('Round8 #127以--rerun-tasks强制重跑:core:data:impl:testDebugUnitTest，97任务全部实际执行、exit0；'
              'fresh131/131、27 suite，全部XML时间戳落在本批窗口内。'
              '这是当前工作区（含CoverExtractor清理及既有全部生产改动）的数据模块宿主新执行，不是UP-TO-DATE旧结果，也不代表设备或完整链。')
    run = {'label': label, 'review': api.REVIEW, 'round': 8, 'kind': 'host_module_regression',
           'totals': {'tests': 131, 'failures': 0, 'errors': 0, 'skipped': 0}, 'exitCode': 0,
           'freshTestsExecuted': 131, 'freshSuites': 27, 'junitRead': True, 'forcedRerun': True,
           'upToDateTasksRejected': True, 'detail': detail, 'evidence': evidence,
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('dataModuleFresh127History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), label)
    return detail


def register_scanner_128(api, model) -> str:
    """Register the forced fresh scanner-module run on the same working tree as #121/#127."""
    base = api.R / '.device-validation/review-fixes-20261207'
    logs = base / 'logs'
    label = 'round8-scanner-fresh-128'
    meta_path, log_path = logs / (label + '.json'), logs / (label + '.log')
    meta, raw = api.load(meta_path), api.text(log_path)
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw and '--rerun-tasks' in meta['command']
    assert '> Task :core:scanner:testDebugUnitTest\n' in raw
    assert '114 actionable tasks: 114 executed' in raw
    started, finished = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
    summary_path = logs / (label + '-junit/summary.json')
    summary = api.load(summary_path)
    assert summary['label'] == label and summary['tests'] == 139 and summary['failures'] == 0 and summary['errors'] == 0
    assert len(summary['suites']) == 27
    evidence = [api.rel(meta_path), api.rel(log_path), api.rel(summary_path)]
    names = set()
    for suite in summary['suites']:
        path = api.R / suite['xml']
        root = ET.fromstring(api.text(path))
        stamp = root.attrib['timestamp']
        assert stamp == suite['timestamp']
        observed = datetime.fromisoformat(stamp.replace('Z', '+00:00'))
        assert started <= observed <= finished, (suite['suite'], stamp)
        for case in root.findall('testcase'):
            names.add((suite['suite'], case.attrib['name']))
        api.add(evidence, suite['xml'])
    assert len(names) == 139
    assert ('voice.core.scanner.CoverExtractorCancellationRegressionTest',
            'cancellingPendingMetadataReleasesSourceAndPeriodBeforePreparationCompletes') in names
    detail = ('Round8 #128以--rerun-tasks强制重跑:core:scanner:testDebugUnitTest，114任务全部实际执行、exit0；'
              'fresh139/139、27 suite，全部XML时间戳落在本批窗口内，含封面取消三例。'
              '这是当前工作区（含CoverExtractor清理及既有全部生产改动）的扫描模块宿主新执行，不是UP-TO-DATE旧结果，也不代表设备或完整链。')
    run = {'label': label, 'review': api.REVIEW, 'round': 8, 'kind': 'host_module_regression',
           'totals': {'tests': 139, 'failures': 0, 'errors': 0, 'skipped': 0}, 'exitCode': 0,
           'freshTestsExecuted': 139, 'freshSuites': 27, 'junitRead': True, 'forcedRerun': True,
           'upToDateTasksRejected': True, 'detail': detail, 'evidence': evidence,
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('scannerFresh128History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), label)
    return detail
