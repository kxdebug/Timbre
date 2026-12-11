"""Register the CLOUD-02 multi-page probe attempts and their honest outcome (#173-#184)."""
from copy import deepcopy
import hashlib

_ATTEMPTS = [
    ('round8-cloud02-multipage-175', 'no id in: {"errorCode":"InvalidArgument","errorMsg":"date/signature is null"'),
    ('round8-cloud02-multipage-178', 'no access token'),
    ('round8-cloud02-multipage-181', 'brief={"errorCode":"InvalidArgument","errorMsg":"date/signature is null"'),
    ('round8-cloud02-diag-184', 'rawListWithCookie=400 {"errorCode":"InvalidArgument","errorMsg":"date/signature is null"'),
]
_PROBE = 'app/src/androidTest/kotlin/voice/app/Cloud02MultiPageProbeDeviceTest.kt'


def register(api, model, items) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    before = deepcopy(items)
    probe = api.text(R / _PROBE)
    assert 'timbre-c02-' in probe and 'createFolder' in probe and 'deleteFolder' in probe
    assert 'check(deleted == created.size)' in probe, 'cleanup must be asserted'
    evidence = [api.rel(R / _PROBE)]
    observed = []
    for label, expectation in _ATTEMPTS:
        meta = api.load(L / (label + '.json'))
        assert meta['runnerPassed'] is True, label
        lines = meta.get('evidence') or []
        text = '\n'.join(lines)
        assert expectation in text, (label, expectation, text[:200])
        observed.append({'label': label, 'evidence': lines})
        evidence.extend([api.rel(L / (label + '.json')), api.rel(L / (label + '-runner.txt'))])
        if (L / (label + '-evidence.txt')).exists():
            evidence.append(api.rel(L / (label + '-evidence.txt')))
    # Every attempt left the account exactly as it started: nothing created, nothing deleted.
    for row in observed:
        text = '\n'.join(row['evidence'])
        assert 'created=0' in text and 'leftover=0' in text, row['label']
        assert 'baselineAfter=10' in text, row['label']
    # A fresh independent browse after all attempts re-confirms the same account shape.
    clean_meta = api.load(L / ('round8-cloud02-verify-clean-185.json'))
    assert clean_meta['passed'] is True and clean_meta['testsPassed'] == 1
    evidence.append(api.rel(L / 'round8-cloud02-verify-clean-185.json'))
    evidence.append(api.rel(L / 'round8-cloud02-verify-clean-185.txt'))
    detail = ('Round8 #173–#184在用户授权下尝试用真实天翼账号做多页取证（计划创建105个空文件夹、记录厂商count、随后删除）：'
              '四次尝试均未创建任何文件夹，账号保持原状（每次均created=0、leftover=0、baselineAfter=10）。'
              '失败原因逐次不同且已归档：createFolder缺签名返回InvalidArgument；补Sign-Type/Timestamp/Signature后'
              'getUserBriefInfo仍返回"date/signature is null"；用解密cookie直接调listFiles同样返回400同样错误。'
              '由此得到一条**真实的协议事实**：该账号当前对api.cloud.189.cn的这些端点要求date/signature，'
              '而本探针手写的签名未被接受；生产的requestJson不带这些头却能通过browse()成功（见#172），'
              '说明生产路径另有生效机制（可能依赖Session的cookie合并/刷新与已缓存accessToken），本轮未定位。'
              '因此CLOUD-02的厂商count多页语义**仍未确认**，且本轮未对用户云端数据做任何写入。'
              '全部尝试后又用#185独立复跑browse确认：个人文件仍10项、根仍2项、最大目录仍67项，账号状态与尝试前一致。'
              '这是失败尝试的如实记录，不是通过。')
    run = {'label': 'cloud02-multipage-attempts-173-184', 'review': api.REVIEW, 'round': 8,
           'kind': 'device_real_account_probe_attempts',
           'userAuthorizedFolderCreation': True, 'authorizedCount': 105,
           'attempts': len(_ATTEMPTS), 'foldersCreatedTotal': 0, 'foldersDeletedTotal': 0,
           'cloudDataMutated': False, 'accountStateUnchanged': True,
           'multiPageFolderObserved': False, 'vendorCountSemanticsConfirmed': False,
           'failureReasons': [expectation for _, expectation in _ATTEMPTS],
           'signatureRequirementObserved': True,
           'productionPathDiffersFromHandWrittenSignature': True,
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': len(_ATTEMPTS), 'deviceValidated': False,
           'fullUiValidated': False, 'fullFindingClosed': False, 'original94StatusesChanged': False,
           'scope': 'device_real_vendor_probe_failed_attempts'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('cloud02MultipageAttempts184History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), run['label'])
    item = items['CLOUD-02']
    api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, run['evidence'], True)
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    if detail not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, multiPageAttemptsFailed=True,
                      accountStateUnchanged=True, vendorCountSemanticsConfirmed=False,
                      fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '#184多页取证四次尝试均失败（签名未被接受），未创建任何文件夹、账号保持原状；'
            '厂商count多页语义仍未确认，需先定位生产browse成功而手写签名失败的差异。')
    for key in items:
        if key != 'CLOUD-02':
            assert items[key] == before[key], key
    for value in before['CLOUD-02'].get('limits', []):
        assert value in item.get('limits', [])
    return [detail]
