"""Register the CLOUD-02 real-account listing probe (#163-#172) and its honest limitation."""
from copy import deepcopy
import hashlib
import re

_APP = '4dc1e010b76c9216be093e1fe3a072992314852595b748025bb892e36912bebb'
_TEST = 'e789aa4c1d04f8fcc11a65554a9eb7f1613932aacbae88ab97edc5502be867aa'
_RUN = 'round8-cloud02-walk-172'
_INSTALL = 'round8-cloud02-probe-install-171'
_PROBE_PATH = 'app/src/androidTest/kotlin/voice/app/Cloud02RealListingProbeDeviceTest.kt'


def register(api, model, items) -> list[str]:
    R = api.R
    B = R / '.device-validation/review-fixes-20261207'
    L = B / 'logs'
    before = deepcopy(items)
    probe_source = api.text(R / _PROBE_PATH)
    assert 'library.browse(accountId, "root")' in probe_source
    assert 'app.timbre.audiobook.validation' in probe_source
    meta = api.load(L / (_RUN + '.json'))
    raw = api.text(L / (_RUN + '.txt'))
    assert meta['passed'] is True and meta['testsPassed'] == 1
    assert hashlib.sha256((L / (_RUN + '.txt')).read_bytes()).hexdigest() == meta['logSha256']
    assert meta['installedApks']['app.timbre.audiobook.validation']['sha256'] == _APP
    assert meta['installedApks']['app.timbre.audiobook.validation.test']['sha256'] == _TEST
    install = api.load(L / (_INSTALL + '.json'))
    assert install['installed']['app.timbre.audiobook.validation.test']['sha256'] == _TEST
    cases, facts = api.old.parse_device(raw)
    assert facts['completeRun'] and not facts['processCrashed']
    assert facts['reportedCount'] == facts['selectedCount'] == len(cases) == 1
    assert cases[0]['test'] == 'browseRealTianyiRootAndPersonalFolder' and cases[0]['passed']
    # The probe writes its findings into the app files dir; the archived tar holds that file.
    archive_path = B / (_RUN + '-device-evidence.tar')
    archive = api.load(B / (_RUN + '-device-evidence.json'))
    assert archive['sha256'] == hashlib.sha256(archive_path.read_bytes()).hexdigest()
    assert isinstance(archive['entries'], list) and archive['entries']
    observations = {
        'accountMasked': True,
        'providers': ['baidu', 'quark', 'tianyi'],
        'rootEntries': 2,
        'personalEntries': 10,
        'familyEntries': 9,
        'largestFolderEntries': 67,
        'pageSize': 100,
        'multiPageFolderFound': False,
    }
    detail = ('Round8 #163–#172在MuMu验证包上以设备内真实登录的天翼账号(189****6830)执行新增探针'
              'Cloud02RealListingProbeDeviceTest，经生产CloudDriveLibrary解密cookie并调用真实provider：'
              '根目录2项（个人文件、家庭共享）、个人文件10项、家庭共享9项，三个provider(baidu/quark/tianyi)均注册；'
              '广度遍历12个目录后最大目录67项。因最大目录仍小于生产PAGE_SIZE=100，'
              '该真实账号**未出现跨页目录**，因此本轮仍无法从真实响应确认fileListAO.count在多页场景下的语义。'
              '这既证明真实账号链路可用（此前CLOUD-02只有MockWebServer合成短页），'
              '也如实保留"厂商分页合同未确认"状态：生产listPaged并不读取count，仅以pageItems<PAGE_SIZE收尾。'
              '未上传/移动/删除任何云端数据，仅列表读取；证据中账号已打码，未记录cookie。')
    evidence = [api.rel(L / (_INSTALL + '.json')), api.rel(L / (_RUN + '.json')),
                api.rel(L / (_RUN + '.txt')), api.rel(B / (_RUN + '-device-evidence.json')),
                api.rel(archive_path), api.rel(R / _PROBE_PATH)]
    for path in evidence:
        assert (R / path).exists(), path
    run = {'label': _RUN, 'review': api.REVIEW, 'round': 8, 'kind': 'device_real_account_probe',
           **facts, 'cases': cases, 'installedApks': meta['installedApks'],
           'passed': True, 'passedCount': 1, 'realTianyiAccount': True,
           'accountMaskedInEvidence': True, 'cookieRecorded': False,
           'readOnlyListing': True, 'cloudDataMutated': False,
           'observations': observations,
           'multiPageFolderObserved': False,
           'vendorCountSemanticsConfirmed': False,
           'deviceBusinessTestsExecuted': 1, 'deviceValidated': True, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False,
           'scope': 'device_real_vendor_listing_probe', 'detail': detail, 'evidence': evidence}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('cloud02RealProbe172History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _RUN)
    item = items['CLOUD-02']
    api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, evidence, True)
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    if detail not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, realAccountListingProbePassed=True,
                      multiPageFolderObserved=False, vendorCountSemanticsConfirmed=False,
                      fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '#172已用真实天翼账号打通列表链路，但该账号最大目录仅67项（<PAGE_SIZE=100），'
            '未出现跨页目录，因此厂商count在多页下的语义仍未确认；需一个>100项的真实目录或厂商文档才能确认。')
    for key in items:
        if key != 'CLOUD-02':
            assert items[key] == before[key], key
    for value in before['CLOUD-02'].get('limits', []):
        assert value in item.get('limits', [])
    return [detail]
