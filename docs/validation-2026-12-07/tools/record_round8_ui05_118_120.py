"""Idempotently register archived #118 build and #119/#120 device evidence in memory.

The caller owns ledger apply. This module never runs Gradle/ADB, edits findings outside
WEBDAV-UI-05/06/07, or upgrades CoverExtractor cancellation business evidence to device.
"""
from __future__ import annotations

from copy import deepcopy
import json
import types

REVIEW_SCRIPT = '.device-validation/review-fixes-20261207/logs/round8-ui05-active-118/review_ui05_118_120.py'
REVIEW_JSON = '.device-validation/review-fixes-20261207/logs/round8-ui05-active-118/evidence-review.json'
NOTES = {
    118: 'Round8 #118构建/安装前置通过：1136输入verify三数组空、1138源码ZIP逐成员hash、实际APK/DEX定义/签名及安装后hash绑定，runner为VoiceJUnitRunner；与#98精确差异仅4个UI测试文件、CoverExtractor.use及新增宿主取消单测。构建业务0；Cover.use仅确认已安装包含，取消业务仍host范围，不从WebDAV设备运行升级。',
    119: 'Round8 #119绑定#118 APK，真实浏览Compose组件完整8/8，新8UUID/8业务JSON/16生命周期及持久server读回核验。四个旧请求主动取消组合保留原限制；另两active-old探针明确测试反射清loadJob引用，真实up父成功后旧Job仍active且门未释放，再释放207 obsolete或500，旧Job正常完成、独立completion回调已观察且cause=null，parent-current/noerror/noobsolete保持。由真实未取消调用链与passing oracle推断generation保护，不是直接VM catch观测或已取消结果交付。UI06根边界和child-parent控制重复通过，完整UI/导航不闭环。',
    120: 'Round8 #120绑定#118 APK，真实目录选择器Compose组件完整10/10，新10UUID/10业务JSON/20生命周期及target文件读回核验。两旧请求主动取消用例保留限制；另两active-old反射探针分别207/500，parent成功后旧Job仍active、completion callback观察且cause=null、最终root-current/noerror/noobsolete与target零更新。UI07加载/失败禁止提交和重复提交/健康控制重复通过，两提交各一次updateData/serializer writeTo与GoBack命令；不外推物理写次数、NavDisplay实际pop、全部入口或完整发现闭环。',
}
ITEM_NOTES = {
    'WEBDAV-UI-05': 'Round8 #119/#120追加4个active-old generation设备探针（浏览2、目录选择器2，207/500）：测试反射只清loadJob取消引用，旧Job仍归原scope；真实up父成功后确认旧Job仍active/门未释放，再释放旧HTTP并正常完成，completion回调已执行且cause=null，父root-current/noerror/noobsolete保持。此为真实未取消调用链及通过oracle的交付推断，非直接catch观测、非已取消结果交付。并重跑浏览4/目录2个主动取消窗口，旧限制与失败保留；fullFindingClosed=false。',
    'WEBDAV-UI-06': 'Round8 #119绑定#118完整浏览8/8中重复UI06根边界及child-parent控制2/2；配置根up三次不增加请求、child-parent真实HTTP完成和新UUID生命周期已核对。仅所列组件窗口，不作完整UI/全部入口闭环。',
    'WEBDAV-UI-07': 'Round8 #120绑定#118完整目录选择器10/10中重复5个UI07方法及1个健康提交control共6/6；加载/失败零target写入，重复/健康提交各一次updateData/serializer writeTo和GoBack命令，归档target读回及生命周期核验。非物理写计数、NavDisplay真实pop或完整导航，fullFindingClosed=false。',
}


def _upsert(records, record):
    indexes = [index for index, old in enumerate(records)
               if (old.get('review'), old.get('label')) == (record['review'], record['label'])]
    if indexes:
        records[indexes[0]] = deepcopy(record)
        for index in reversed(indexes[1:]):
            del records[index]
    else:
        records.append(deepcopy(record))


def _selected_records(run, finding):
    if finding == 'WEBDAV-UI-05':
        return [row for row in run['records'] if row['case'].startswith('WEBDAV-UI-05')]
    if finding == 'WEBDAV-UI-06':
        return [row for row in run['records'] if row['case'] in ('WEBDAV-UI-06-root-boundary', 'control-child-parent')]
    return [row for row in run['records'] if row['case'].startswith('WEBDAV-UI-07') or row['case'] == 'control-loaded-child-commit']


def register(api, model, items) -> list[str]:
    before = deepcopy(items)
    script_path = api.R / REVIEW_SCRIPT
    source = api.text(script_path)
    reviewer = types.ModuleType('review_ui05_118_120')
    reviewer.__file__ = str(script_path)
    exec(compile(source, str(script_path), 'exec'), reviewer.__dict__)
    # Isolate audit INPUTS from older registration stages so its report is deterministic.
    audit_api = reviewer.LocalApi()
    audit_api.R = api.R
    checked = reviewer.review(audit_api)
    api.INPUTS.update(audit_api.INPUTS)
    saved = api.load(api.R / REVIEW_JSON)
    assert saved == checked and checked['passed'] is True
    assert checked['runnerTests'] == checked['independentRunIds'] == checked['businessJson'] == 18
    assert checked['lifecycleJson'] == 36 and checked['activeGenerationProbes'] == 4
    evidence = sorted(audit_api.INPUTS) + [REVIEW_SCRIPT, REVIEW_JSON]
    build = {'label': checked['build']['label'], 'review': api.REVIEW, 'round': 8,
             'kind': 'build_or_task_prerequisite', 'exitCode': 0, 'businessTestsExecuted': 0,
             'deviceBusinessTestsExecuted': 0, 'junitRead': False, 'countsAsBusinessPass': False,
             **{key: deepcopy(value) for key, value in checked['build'].items() if key != 'label'},
             'detail': NOTES[118], 'evidence': evidence}
    history = model.setdefault('round8Review', {})
    _upsert(api.BATCHES, build)
    _upsert(history.setdefault('ui05Active118Through120History', []), build)
    api.add(history.setdefault('regressionBatches', []), build['label'])
    for audited in checked['runs']:
        number, label = audited['number'], audited['label']
        raw = api.text(api.R / ('.device-validation/review-fixes-20261207/logs/' + label + '.txt'))
        cases, facts = api.old.parse_device(raw)
        count = 8 if number == 119 else 10
        assert facts['completeRun'] and facts['reportedCount'] == facts['selectedCount'] == len(cases) == count
        assert not facts['processCrashed'] and all(case['passed'] for case in cases)
        assert [(x['class'], x['test'], x['passed']) for x in cases] == [(x['class'], x['test'], x['passed']) for x in audited['cases']]
        for case in cases:
            case['classification'] = 'control_pass' if case['test'].startswith('control_') else 'regression_pass'
        run = {'label': label, 'review': api.REVIEW, 'round': 8, 'kind': 'device_component',
               **facts, 'passedCount': count, 'exitCode': 0, 'artifactBatch': build['label'],
               'artifactLabel': 'round8-validation-118', 'installedApks': deepcopy(audited['installedApks']),
               'cases': cases, 'caseEvidence': deepcopy(audited['records']), 'independentRunIds': count,
               'caseJson': count, 'lifecycleJson': 2 * count, 'activeGenerationProbes': 2,
               'archive': audited['archive'], 'archiveSha256': audited['archiveSha256'],
               'previousArchive': audited['previousArchive'], 'previousArchiveSha256': audited['previousArchiveSha256'],
               'newWebDavMembers': audited['newWebDavMembers'], 'startedAt': audited['startedAt'], 'finishedAt': audited['finishedAt'],
               'detail': NOTES[number], 'limits': deepcopy(checked['limits']), 'evidence': evidence,
               'fullFindingClosed': False, 'directVmCatchObserved': False, 'cancelledResultDeliveryVerified': False,
               'activeOldDeliveryInference': 'normal completion of uncancelled real HTTP production call chain + observed null-cause callback + source-bound passing oracle',
               'attribution': {'hostDeviceClockEqualityAssumed': False, 'cumulativeArchiveCountedAsNew': False,
                               'primary': 'exact raw runner + installed APK hashes + source ZIP + new label/UUID member difference'}}
        _upsert(api.BATCHES, run)
        _upsert(history['ui05Active118Through120History'], run)
        api.add(history['regressionBatches'], label)
        findings = ('WEBDAV-UI-05', 'WEBDAV-UI-06') if number == 119 else ('WEBDAV-UI-05', 'WEBDAV-UI-07')
        for finding in findings:
            prefix = {'WEBDAV-UI-05': 'ui05_', 'WEBDAV-UI-06': 'ui06_', 'WEBDAV-UI-07': 'ui07_'}[finding]
            selected = [case for case in cases if case['test'].startswith(prefix) or (finding != 'WEBDAV-UI-05' and case['test'].startswith('control_'))]
            records = _selected_records(audited, finding)
            expected = 6 if finding == 'WEBDAV-UI-07' or (finding == 'WEBDAV-UI-05' and number == 119) else 4 if finding == 'WEBDAV-UI-05' else 2
            assert len(selected) == len(records) == expected
            attached = {key: deepcopy(value) for key, value in run.items() if key not in ('cases', 'caseEvidence', 'evidence')}
            attached.update(cases=selected, caseEvidence=records, passedCount=expected, attachedMethods=expected,
                            independentRunIds=expected, caseJson=expected, lifecycleJson=2 * expected,
                            runnerReportedCount=count, findingIds=[finding], methodCountIsFindingCount=False,
                            activeGenerationProbes=2 if finding == 'WEBDAV-UI-05' else 0,
                            detail=ITEM_NOTES[finding])
            api.attach(items[finding], attached, evidence, True)
    for finding, note in ITEM_NOTES.items():
        assessment = items[finding].setdefault('currentAssessment', {'detail': ''})
        if note not in assessment['detail']:
            assessment['detail'] = (assessment['detail'] + ' ' + note).strip()
        assessment['fullFindingClosed'] = False
        if finding == 'WEBDAV-UI-05':
            assessment.update(activeOldGenerationDeviceProbes=4, directVmCatchObserved=False,
                              cancelledResultDeliveryVerified=False, activeOldLoadsDeliberatelyNotCancelled=True)
    for finding, original in before.items():
        current = items[finding]
        if finding not in ITEM_NOTES:
            assert current == original, finding
            continue
        allowed = {'deviceEvidence', 'deviceRuns', 'currentAssessment', 'registrationHistory'}
        assert all(current.get(key) == value for key, value in original.items() if key not in allowed), finding
        assert set(current) - set(original) <= allowed, finding
        assert current['currentAssessment']['detail'].startswith(original['currentAssessment']['detail'])
        assert all(value in current['deviceEvidence'] for value in original.get('deviceEvidence', []))
        for value in original.get('deviceRuns', []):
            assert value in current['deviceRuns'] or any(row['field'] == 'deviceRuns' and row['record'] == value for row in current.get('registrationHistory', []))
    return [NOTES[number] for number in (118, 119, 120)]


def main():
    # This isolated smoke check never calls the root registration main or writes ledgers.
    from pathlib import Path
    import sys
    sys.dont_write_bytecode = True
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    import record_round6_recovery as api
    model = api.load(api.D / 'matrix.json')
    items = {row['id']: row for row in model['findings']}
    assert len(items) == 94
    original = deepcopy(model)
    first_notes = register(api, model, items)
    first_model, first_batches, first_inputs = deepcopy(model), deepcopy(api.BATCHES), deepcopy(api.INPUTS)
    second_notes = register(api, model, items)
    assert model == first_model and api.BATCHES == first_batches and api.INPUTS == first_inputs and second_notes == first_notes
    changed = [key for key in items if items[key] != next(row for row in original['findings'] if row['id'] == key)]
    assert set(changed) == set(ITEM_NOTES)
    assert len(api.BATCHES) == 3
    print(json.dumps({'passed': True, 'idempotent': True, 'ledgerApply': False,
                      'registeredBatches': [row['label'] for row in api.BATCHES], 'changedFindingIds': changed,
                      'preservedFindingCount': 91, 'preservedShuiAndCloud': True,
                      'businessMethods': 18, 'activeGenerationProbes': 4}, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
