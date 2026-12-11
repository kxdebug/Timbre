"""Register the full voiceUnitTest run #130 with its retained CLOUD-02 failure."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_LABEL = 'round8-full-unittest-130'
_FAILING_SUITE = 'voice.core.tianyi.TianyiDriveListingRegressionTest'
_FAILING_CASE = 'shortPageCannotSilentlyCompleteAnAdvertisedLargerListing'


def register(api, model, items) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    before = deepcopy(items)
    meta_path, log_path = L / (_LABEL + '.json'), L / (_LABEL + '.log')
    meta, raw = api.load(meta_path), api.text(log_path)
    assert meta['exitCode'] == 1
    assert 'voiceUnitTest' in meta['command'] and '--continue' in meta['command']
    assert '> Task :core:tianyi:testDebugUnitTest FAILED' in raw
    assert 'BUILD FAILED' in raw
    started, finished = (datetime.fromisoformat(meta[key]) for key in ('startedAt', 'finishedAt'))
    summary_path = L / (_LABEL + '-junit/summary.json')
    summary = api.load(summary_path)
    assert summary['label'] == _LABEL and summary['tests'] == 373 and summary['failures'] == 1 and summary['errors'] == 0
    per_module, failed_cases, evidence, xml_facts = {}, [], [api.rel(meta_path), api.rel(log_path), api.rel(summary_path)], []
    for suite in summary['suites']:
        per_module[suite['module']] = per_module.get(suite['module'], 0) + suite['tests']
        path = R / suite['xml']
        root = ET.fromstring(api.text(path))
        stamp = root.attrib['timestamp']
        assert stamp == suite['timestamp']
        observed = datetime.fromisoformat(stamp.replace('Z', '+00:00'))
        assert started <= observed <= finished, (suite['suite'], stamp)
        for case in root.findall('testcase'):
            if case.find('failure') is not None or case.find('error') is not None:
                failed_cases.append((suite['suite'], case.attrib['name']))
        xml_facts.append({'path': suite['xml'], 'sha256': api.INPUTS[api.rel(path)]['sha256'],
                          'timestamp': stamp, 'suite': suite['suite'], 'tests': suite['tests']})
        api.add(evidence, suite['xml'])
    assert failed_cases == [(_FAILING_SUITE, _FAILING_CASE)], failed_cases
    assert per_module == {'app': 48, 'core/search': 10, 'core/tianyi': 15, 'features/bookOverview': 196,
                          'features/cover': 1, 'features/folderPicker': 5, 'features/webdav': 98}, per_module
    assert len(summary['suites']) == 57
    detail = ('Round8 #130完整voiceUnitTest --continue在当前工作区（含CoverExtractor清理及既有全部生产改动）整体exit1；'
              '本次真实执行7个模块57 suite共fresh373=372PASS/1FAIL，唯一失败仍为CLOUD-02受控短页探针'
              'TianyiDriveListingRegressionTest.shortPageCannotSilentlyCompleteAnAdvertisedLargerListing；'
              '其余任务UP-TO-DATE/NO-SOURCE，不计新执行。厂商count/短页合同未确认，未改oracle或猜协议换绿。'
              '不能宣称voiceUnitTest全绿或94项闭环。')
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'host_full_unit_suite',
           'totals': {'tests': 373, 'failures': 1, 'errors': 0, 'skipped': 0}, 'exitCode': 1,
           'freshTestsExecuted': 373, 'passedCount': 372, 'freshSuites': 57, 'junitRead': True,
           'modulesExecuted': per_module, 'failedCases': [{'suite': s, 'name': n} for s, n in failed_cases],
           'onlyKnownCloud02Failure': True, 'cloud02ContractUnconfirmed': True, 'oracleChanged': False,
           'upToDateTasksNotCounted': True, 'freshXmlVerified': xml_facts,
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'fullUnitPassed': False, 'original94StatusesChanged': False,
           'scope': 'host_full_unit_suite'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('fullUnitSuite130History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    cloud = items['CLOUD-02']
    api.add(cloud.setdefault('limits', []),
            '#130完整voiceUnitTest fresh373=372PASS/1FAIL，唯一失败仍为该短页探针expected101/actual1；'
            '厂商分页合同未确认，未修改oracle，状态不变。')
    for finding in ('SV-01', 'SV-02', 'SV-03', 'SV-04'):
        api.add(items[finding].setdefault('limits', []),
                '#130完整单测中features:sleepTimer为NO-SOURCE，未新增SV设备或完整流程证据。')
    assert all(items[key] == before[key] for key in items if key not in ('CLOUD-02', 'SV-01', 'SV-02', 'SV-03', 'SV-04'))
    return [detail]
