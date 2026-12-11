"""Register the decisive CLOUD-02 real-vendor pagination evidence (#193-#195).

The user uploaded a 366-file folder to their real Tianyi account, which finally exposes a multi-page listing. The
captured raw responses settle the vendor `count` semantics that the synthetic short-page probe could not.
"""
from copy import deepcopy
import hashlib
import re

_LABEL = 'round8-cloud02-raw-195'
_BUILD = 'round8-cloud02-raw-build-193'
_INSTALL = 'round8-cloud02-raw-install-194'
_TEST_APK = None  # read from the install record
_EVIDENCE = 'round8-cloud02-raw-195-evidence.txt'
_PROBE = 'app/src/androidTest/kotlin/voice/app/Cloud02RawPageProbeDeviceTest.kt'
_BIG_FOLDER = '423193290757323286'
_EXPECTED_PAGES = [('1', 100), ('2', 100), ('3', 100), ('4', 66)]


def register(api, model, items) -> list[str]:
    R = api.R
    B = R / '.device-validation/review-fixes-20261207'
    L = B / 'logs'
    before = deepcopy(items)
    probe = api.text(R / _PROBE)
    assert 'listFiles.action' in probe and 'peekBody' in probe
    assert 'TianyiDriveProvider(recording)' in probe, 'must use the production provider'
    install = api.load(L / (_INSTALL + '.json'))
    app_sha = install['installed']['app.timbre.audiobook.validation']['sha256']
    test_sha = install['installed']['app.timbre.audiobook.validation.test']['sha256']
    assert app_sha == install['sourceApks']['app-free-debug.apk']['sha256']
    assert test_sha == install['sourceApks']['app-free-debug-androidTest.apk']['sha256']
    meta = api.load(L / (_LABEL + '.json'))
    assert meta['passed'] is True and meta['testsPassed'] == 1
    assert meta['installedApks']['app.timbre.audiobook.validation']['sha256'] == app_sha
    assert meta['installedApks']['app.timbre.audiobook.validation.test']['sha256'] == test_sha
    assert hashlib.sha256((L / (_LABEL + '.txt')).read_bytes()).hexdigest() == meta['logSha256']
    cases, facts = api.old.parse_device((L / (_LABEL + '.txt')).read_text(encoding='utf-8'))
    assert facts['completeRun'] and not facts['processCrashed']
    assert facts['reportedCount'] == facts['selectedCount'] == len(cases) == 1
    assert cases[0]['test'] == 'captureRawListingPagesForLargeFolders' and cases[0]['passed']

    evidence_text = api.text(L / _EVIDENCE)
    pages = {}
    for line in evidence_text.splitlines():
        match = re.search(r'folder=' + _BIG_FOLDER + r' page=(\d+) count=(\d+) folders=(\d+) files=(\d+) pageItems=(\d+)', line)
        if match:
            page, count, folders, files, items_in_page = (int(value) for value in match.groups())
            pages[page] = {'count': count, 'folders': folders, 'files': files, 'pageItems': items_in_page}
    assert sorted(pages) == [1, 2, 3, 4], pages
    for page, expected_items in _EXPECTED_PAGES:
        row = pages[int(page)]
        assert row['count'] == 366, (page, row)
        assert row['pageItems'] == expected_items, (page, row)
        assert row['folders'] == 0 and row['files'] == expected_items, (page, row)
    assert sum(row['pageItems'] for row in pages.values()) == 366
    assert 'largestFolder=' + _BIG_FOLDER + ' size=366 pageSize=100 multiPage=true' in evidence_text
    assert 'folder=' + _BIG_FOLDER + ' entries=366' in evidence_text
    archive_path = B / (_LABEL + '-device-evidence.tar')
    archive = api.load(B / (_LABEL + '-device-evidence.json'))
    assert archive['sha256'] == hashlib.sha256(archive_path.read_bytes()).hexdigest()
    assert isinstance(archive['entries'], list) and archive['entries']

    detail = ('Round8 #193–#195用用户在真实天翼账号上传的366文件目录'
              '(全部文件>yousheng>岩中花述>我们都是坏孩子，folderId=' + _BIG_FOLDER + ')取得决定性证据：'
              '在生产TianyiDriveProvider发出的真实listFiles请求上挂OkHttp拦截器抓取原始响应，'
              '四页的fileListAO.count**均为366**，而各页实际条目为100/100/100/66；'
              '生产listPaged按pageItems<PAGE_SIZE收尾，共翻4页并返回全部366项(entries=366)。'
              '由此确认：厂商count是**该目录的总条目数**，不是本页条数；生产分页实现与该合同一致，'
              '既不会把短页误当结束，也不会因count存在而提前终止。'
              '这是CLOUD-02此前"厂商分页合同未确认"的直接证据，此前只有MockWebServer合成短页。'
              '仍属真实账号+真实接口的组件级证据：未做完整UI导航、未验证家庭空间分页、未覆盖厂商改版后的合同。')
    evidence = [api.rel(L / (_INSTALL + '.json')), api.rel(L / (_BUILD + '.log')),
                api.rel(L / (_LABEL + '.json')), api.rel(L / (_LABEL + '.txt')),
                api.rel(L / _EVIDENCE), api.rel(B / (_LABEL + '-device-evidence.json')),
                api.rel(archive_path), api.rel(R / _PROBE)]
    for path in evidence:
        assert (R / path).exists(), path
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'device_real_vendor_pagination',
           **facts, 'cases': cases, 'installedApks': meta['installedApks'],
           'passed': True, 'passedCount': 1, 'realTianyiAccount': True, 'realVendorEndpoint': True,
           'readOnlyListing': True, 'cloudDataMutated': False,
           'bigFolderId': _BIG_FOLDER, 'bigFolderEntries': 366, 'pageSize': 100,
           'pages': pages, 'multiPageObserved': True,
           'vendorCountSemantics': 'total entries of the directory, identical on every page',
           'countEqualsDirectoryTotal': True, 'productionListingReturnedAllEntries': True,
           'productionPaginationMatchesVendorContract': True,
           'deviceBusinessTestsExecuted': 1, 'deviceValidated': True, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False,
           'scope': 'device_real_vendor_pagination_component',
           'detail': detail, 'evidence': evidence}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('cloud02RawPages195History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    item = items['CLOUD-02']
    # api.attach() dedupes by (review, label), so re-running replaces the same record instead of appending.
    api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, evidence, True)
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    # The detail text is keyed by a stable marker so repeated runs produce byte-identical output.
    marker = 'Round8 #193–#195'
    if marker not in assessment.get('detail', ''):
        assessment['detail'] = (assessment.get('detail', '') + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, multiPageObserved=True,
                      vendorCountSemanticsConfirmed=True, countEqualsDirectoryTotal=True,
                      productionPaginationMatchesVendorContract=True,
                      fullUiValidated=False, fullFindingClosed=False)
    limit_text = ('#195已用真实366项目录确认厂商count=目录总数、生产分页与合同一致；'
                  '仍未做完整UI导航、家庭空间分页与厂商改版后的合同复核。')
    if limit_text not in item.setdefault('limits', []):
        item['limits'].append(limit_text)
    # The protocol probe this status was waiting on is now answered by a real vendor response, so the status is
    # updated; the full-flow limits above still keep the finding open.
    item['status'] = 'fixed_array_device_regression_vendor_pagination_confirmed_full_chain_pending'
    assessment['statusRationale'] = (
        '厂商分页合同已由真实366项目录确认：每页count均为366(=目录总数)，各页100/100/100/66，'
        '生产listPaged翻4页返回全部366项。此前"分页合同探针未确认"的状态不再成立；'
        '完整UI导航、家庭空间分页与厂商改版复核仍未做，故不宣称完整闭环。')
    for key in items:
        if key != 'CLOUD-02':
            assert items[key] == before[key], key
    for value in before['CLOUD-02'].get('limits', []):
        assert value in item.get('limits', [])
    return [detail]
