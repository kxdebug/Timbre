"""Register forced-fresh cloud/backup module runs (#136)."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_LABEL = 'round8-cloud-modules-136'
_TASKS = [':core:cloudDrive:testDebugUnitTest', ':core:quark:testDebugUnitTest', ':core:baidu:testDebugUnitTest',
          ':core:autobackup:testDebugUnitTest', ':features:cloudDrive:testDebugUnitTest']


def register(api, model) -> str:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    meta_path, log_path = L / (_LABEL + '.json'), L / (_LABEL + '.log')
    meta, raw = api.load(meta_path), api.text(log_path)
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw and '--rerun-tasks' in meta['command']
    for task in _TASKS:
        assert '> Task ' + task + '\n' in raw, task
    assert '282 actionable tasks: 282 executed' in raw
    started, finished = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
    summary_path = L / (_LABEL + '-junit/summary.json')
    summary = api.load(summary_path)
    assert summary['label'] == _LABEL and summary['failures'] == 0 and summary['errors'] == 0
    modules = sorted({suite['module'] for suite in summary['suites']})
    assert modules == ['core/autobackup', 'core/baidu', 'core/cloudDrive', 'core/quark', 'features/cloudDrive'], modules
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
    detail = (f'Round8 #136以--rerun-tasks强制重跑cloudDrive/quark/baidu/autobackup及features:cloudDrive单测，'
              f'282任务全部实际执行、exit0；fresh{summary["tests"]}/{summary["tests"]}、'
              f'{len(summary["suites"])} suite，全部XML时间戳落在本批窗口内。'
              f'含网盘真实协议组件与自动备份宿主回归；不代表真实厂商账户、CDN或设备证据。')
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'host_module_regression',
           'totals': {'tests': summary['tests'], 'failures': 0, 'errors': 0, 'skipped': 0}, 'exitCode': 0,
           'freshTestsExecuted': summary['tests'], 'freshSuites': len(summary['suites']), 'junitRead': True,
           'forcedRerun': True, 'modulesExecuted': modules, 'freshXmlVerified': xml_facts,
           'realVendorAccountValidated': False, 'realCdnValidated': False,
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('cloudModulesFresh136History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    return detail
