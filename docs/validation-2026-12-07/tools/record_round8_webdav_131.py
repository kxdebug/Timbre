"""Register the reviewed #131 WebDavClient duplicate-throw cleanup; reads archives only."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET


_PATH = 'core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt'
_LABEL = 'round8-webdav-retry-cleanup-131'


def register(api, model, items) -> list[str]:
    R = api.R
    B = R / '.device-validation/review-fixes-20261207'
    L = B / 'logs'
    before = deepcopy(items)
    report = R / 'docs/validation-2026-12-07/parts/cleanup-reference-audit-round13.md'
    report_text = api.text(report)
    assert 'if (retryError is CancellationException) throw retryError' in report_text
    round10 = R / 'docs/validation-2026-12-07/parts/cleanup-reference-audit-round10.md'
    assert 'C10-1' in api.text(round10)
    current = (R / _PATH).read_text(encoding='utf-8-sig')
    assert 'if (retryError is CancellationException) throw retryError' not in current
    assert 'throw retryError' in current
    meta_path, log_path = L / (_LABEL + '.json'), L / (_LABEL + '.log')
    meta, raw = api.load(meta_path), api.text(log_path)
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw and '--rerun-tasks' in meta['command']
    assert '> Task :core:webdav:testDebugUnitTest\n' in raw
    assert '59 actionable tasks: 59 executed' in raw
    started, finished = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
    summary_path = L / (_LABEL + '-junit/summary.json')
    summary = api.load(summary_path)
    assert summary['label'] == _LABEL and summary['tests'] == 210
    assert summary['failures'] == 0 and summary['errors'] == 0
    evidence = [api.rel(meta_path), api.rel(log_path), api.rel(summary_path), api.rel(report), api.rel(round10)]
    xml_facts = []
    for suite in summary['suites']:
        path = R / suite['xml']
        root = ET.fromstring(api.text(path))
        stamp = root.attrib['timestamp']
        assert stamp == suite['timestamp']
        observed = datetime.fromisoformat(stamp.replace('Z', '+00:00'))
        assert started <= observed <= finished, (suite['suite'], stamp)
        xml_facts.append({'path': suite['xml'], 'sha256': api.INPUTS[api.rel(path)]['sha256'],
                          'timestamp': stamp, 'suite': suite['suite'], 'tests': suite['tests']})
        api.add(evidence, suite['xml'])
    detail = ('Round8 #131仅删除WebDavClient.propfind重试分支内与紧接无条件throw重复的取消判断一行：'
              '依据Round10 C10-1，propfindOnce已先重抛取消，两分支终结行为相同；未改签名或删除仍使用的import。'
              '强制重跑:core:webdav:testDebugUnitTest，59任务全部实际执行、exit0，fresh210/210。'
              '宿主模块证据，不新增设备、真实厂商服务器或完整链；C9-1仍未实施。')
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'host_cleanup_regression',
           'totals': {'tests': 210, 'failures': 0, 'errors': 0, 'skipped': 0}, 'exitCode': 0,
           'freshTestsExecuted': 210, 'freshSuites': len(summary['suites']), 'junitRead': True,
           'forcedRerun': True, 'freshXmlVerified': xml_facts,
           'cleanup': {'path': _PATH, 'candidateId': 'C10-1',
                       'removed': ['if (retryError is CancellationException) throw retryError'],
                       'signatureChanged': False, 'symbolRemoved': False,
                       'unrelatedChangesInFileNotAttributed': True,
                       'c9AlreadyAppliedElsewhere': {
                           'path': 'core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt',
                           'baselineCall': 'backupFileName(label, existing = true)',
                           'currentCall': 'backupFileName(label)',
                           'reviewedIn': 'baseline-diff-audit-round8-post73-01-review-ledger.md#97',
                           'implementedThisRound': False}},
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('webdavRetryCleanup131History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    assert items == before
    return [detail]
