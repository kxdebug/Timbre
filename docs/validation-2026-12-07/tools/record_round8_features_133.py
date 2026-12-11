"""Register forced-fresh feature module runs (#133) that were previously only UP-TO-DATE."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_LABEL = 'round8-settings-host-133'


def register(api, model) -> str:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    meta_path, log_path = L / (_LABEL + '.json'), L / (_LABEL + '.log')
    meta, raw = api.load(meta_path), api.text(log_path)
    assert meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in raw and '--rerun-tasks' in meta['command']
    for task in (':features:settings:testDebugUnitTest', ':features:playbackScreen:testDebugUnitTest'):
        assert '> Task ' + task + '\n' in raw, task
    assert '231 actionable tasks: 231 executed' in raw
    started, finished = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
    summary_path = L / (_LABEL + '-junit/summary.json')
    summary = api.load(summary_path)
    assert summary['label'] == _LABEL and summary['failures'] == 0 and summary['errors'] == 0
    modules = sorted({suite['module'] for suite in summary['suites']})
    assert modules == ['features/playbackScreen', 'features/settings'], modules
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
    detail = (f'Round8 #133以--rerun-tasks强制重跑:features:settings与:features:playbackScreen单测，'
              f'231任务全部实际执行、exit0；fresh{summary["tests"]}/{summary["tests"]}、'
              f'{len(summary["suites"])} suite，全部XML时间戳落在本批窗口内。'
              f'此前一次非强制调用两任务均为UP-TO-DATE，不计新执行；:features:bookmark为NO-SOURCE。'
              f'这是当前工作区宿主模块证据，不代表设备、完整界面流程或94项闭环。')
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'host_module_regression',
           'totals': {'tests': summary['tests'], 'failures': 0, 'errors': 0, 'skipped': 0}, 'exitCode': 0,
           'freshTestsExecuted': summary['tests'], 'freshSuites': len(summary['suites']), 'junitRead': True,
           'forcedRerun': True, 'upToDateTasksRejected': True, 'modulesExecuted': modules,
           'noSourceModules': ['features/bookmark'], 'freshXmlVerified': xml_facts,
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('featureModulesFresh133History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    return detail
