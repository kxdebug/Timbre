"""Register forced-fresh core module runs (#135) after the wrong-task-name attempt #134."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_LABEL = 'round8-core-modules-135'
_REJECTED = 'round8-core-modules-134'


def register(api, model) -> str:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    rejected_meta, rejected_raw = api.load(L / (_REJECTED + '.json')), api.text(L / (_REJECTED + '.log'))
    assert rejected_meta['exitCode'] == 1
    assert "Cannot locate tasks that match ':core:extension-engine:testDebugUnitTest'" in rejected_raw
    assert '4 actionable tasks: 4 executed' in rejected_raw
    meta_path, log_path = L / (_LABEL + '.json'), L / (_LABEL + '.log')
    meta, raw = api.load(meta_path), api.text(log_path)
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw and '--rerun-tasks' in meta['command']
    tasks = [':core:common:testDebugUnitTest', ':core:documentfile:testDebugUnitTest',
             ':core:online:testDebugUnitTest', ':core:extension:testDebugUnitTest', ':core:extension-engine:test']
    for task in tasks:
        assert '> Task ' + task + '\n' in raw, task
    assert '129 actionable tasks: 129 executed' in raw
    started, finished = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
    summary_path = L / (_LABEL + '-junit/summary.json')
    summary = api.load(summary_path)
    assert summary['label'] == _LABEL and summary['failures'] == 0 and summary['errors'] == 0
    modules = sorted({suite['module'] for suite in summary['suites']})
    assert modules == ['core/common', 'core/documentfile', 'core/extension', 'core/extension-engine', 'core/online'], modules
    evidence = [api.rel(meta_path), api.rel(log_path), api.rel(summary_path)]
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
    detail = (f'Round8 #135以--rerun-tasks强制重跑core/common、documentfile、online、extension及extension-engine(JVM test)，'
              f'129任务全部实际执行、exit0；fresh{summary["tests"]}/{summary["tests"]}、'
              f'{len(summary["suites"])} suite，全部XML时间戳落在本批窗口内。'
              f'前置#134因把纯JVM模块写成testDebugUnitTest导致Selection failed、测试0项执行，已保留且不计通过。'
              f'这是当前工作区宿主模块证据，不代表设备或完整链。')
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'host_module_regression',
           'totals': {'tests': summary['tests'], 'failures': 0, 'errors': 0, 'skipped': 0}, 'exitCode': 0,
           'freshTestsExecuted': summary['tests'], 'freshSuites': len(summary['suites']), 'junitRead': True,
           'forcedRerun': True, 'modulesExecuted': modules, 'freshXmlVerified': xml_facts,
           'rejectedAttempt': {'label': _REJECTED, 'reason': 'wrong task name for JVM module',
                               'testsExecuted': 0, 'countedAsPass': False},
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('coreModulesFresh135History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    return detail
