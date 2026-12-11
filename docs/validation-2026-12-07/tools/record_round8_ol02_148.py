"""Register the hardened OL-02 oracle: code change, device rerun and observed evidence (#147/#148)."""
from copy import deepcopy
import hashlib
import re

_LABEL = 'round8-ol02-hardened-device-148'
_INSTALL = 'round8-ol02-hardened-install-147'
_APP = '4dc1e010b76c9216be093e1fe3a072992314852595b748025bb892e36912bebb'
_TEST = '3e4da88af5855783b1aeb7fa3e79b521263accbd64a486ceebccb09b7d02fcbd'
_PATH = 'app/src/androidTest/kotlin/voice/app/AuditCacheIsolationDeviceTest.kt'


def register(api, model, items) -> list[str]:
    R = api.R
    B = R / '.device-validation/review-fixes-20261207'
    L = B / 'logs'
    before = deepcopy(items)
    install_meta = api.load(L / (_INSTALL + '.json'))
    assert install_meta['installed']['app.timbre.audiobook.validation']['sha256'] == _APP
    assert install_meta['installed']['app.timbre.audiobook.validation.test']['sha256'] == _TEST
    assert install_meta['sourceApks']['app-free-debug.apk']['sha256'] == _APP
    assert install_meta['sourceApks']['app-free-debug-androidTest.apk']['sha256'] == _TEST
    assert any('VoiceJUnitRunner' in row for row in install_meta['instrumentation'])
    source = api.text(R / _PATH)
    assert 'val control = runCatching { cache.clearBook("controlled-source", "legitimate-book") }' in source
    assert 'assertTrue(controlObservation, control.getOrNull() == true)' in source
    assert 'assertFalse(controlObservation, legitimate.exists())' in source
    assert 'assertEquals("traversal must aim at the cache root", cacheRoot.canonicalFile, traversalTarget)' in source
    assert 'assertTrue(observation, rootSentinel.isFile)' in source
    assert 'assertEquals("synthetic-root-content", rootContent)' in source
    assert 'assertTrue(observation, sourceDirectory.isDirectory)' in source
    assert 'assertTrue(observation, result.isSuccess)' in source
    assert 'assertFalse(observation, result.getOrNull() == true)' in source
    meta_path, raw_path = L / (_LABEL + '.json'), L / (_LABEL + '.txt')
    meta, raw = api.load(meta_path), api.text(raw_path)
    assert meta['passed'] is True and meta['timedOut'] is False and meta['testsPassed'] == 3
    assert hashlib.sha256(raw_path.read_bytes()).hexdigest() == meta['logSha256']
    for package, expected in (('app.timbre.audiobook.validation', _APP),
                              ('app.timbre.audiobook.validation.test', _TEST)):
        assert meta['installedApks'][package]['sha256'] == expected, package
    cases, facts = api.old.parse_device(raw)
    assert facts['completeRun'] and not facts['processCrashed']
    assert facts['reportedCount'] == facts['selectedCount'] == len(cases) == 3
    names = {case['test']: case for case in cases}
    assert set(names) == {'OL02_sameSourceSiblingSurvivesDotDotBookDeletion',
                          'OL02_cacheRootIsNotAnAddressableBookDirectory',
                          'OL02_restoredDotSegmentsCannotResolveOutsideCacheRoot'}, set(names)
    assert all(case['passed'] and case['class'] == 'voice.app.AuditCacheIsolationDeviceTest' for case in cases)
    archive_path = B / (_LABEL + '-device-evidence.tar')
    archive = api.load(B / (_LABEL + '-device-evidence.json'))
    assert archive['sha256'] == hashlib.sha256(archive_path.read_bytes()).hexdigest()
    assert isinstance(archive['entries'], list) and archive['entries'] and archive['exitCode'] == 0
    # Observations read from the device filesDir after the run.
    control = ('positiveControl; deletionResult=true; exception=null; legitimateFileSurvived=false')
    traversal = ('sourceExisted=true; deletionResult=false; exception=null; '
                 'rootSentinelSurvived=true; rootContent=synthetic-root-content; sourceDirectorySurvived=true')
    detail = ('Round8 #147/#148把被静态审查判为假绿的OL02_cacheRootIsNotAnAddressableBookDirectory加固后设备实跑：'
              '新增合法bookId正控制（deletionResult=true、legitimateFileSurvived=false）证明删除机制真的执行，'
              '并断言穿越目标canonical解析确实等于cache root；随后穿越尝试得到'
              'deletionResult=false、exception=null、rootSentinelSurvived=true且内容仍为synthetic-root-content、'
              'sourceDirectorySurvived=true。加固版3/3通过，正控制与穿越结果可区分，'
              '不再存在"删除从未执行也通过"的假绿通道。'
              '仅覆盖该设备组件与隔离验证包，不覆盖完整UI删除入口或真实用户数据；'
              '旧版oracle在漏洞实现上也会通过这一判断来自静态推理与JVM建模，本轮未用漏洞版APK重放做红证。')
    evidence = [api.rel(L / (_INSTALL + '.json')), api.rel(meta_path), api.rel(raw_path),
                api.rel(B / (_LABEL + '-device-evidence.json')), api.rel(archive_path), api.rel(R / _PATH)]
    run = {'label': _LABEL, 'review': api.REVIEW, 'round': 8, 'kind': 'device_component',
           **facts, 'cases': cases, 'installedApks': meta['installedApks'],
           'artifactLabel': 'round8-ol02-hardened-147', 'passed': True, 'passedCount': 3,
           'oracleHardened': True, 'oraclePath': _PATH,
           'positiveControlObservation': control, 'traversalObservation': traversal,
           'positiveControlProvesDeleteRuns': True, 'traversalAimedAtCacheRoot': True,
           'falseGreenChannelClosed': True, 'redProofWithVulnerableApkRun': False,
           'deviceEvidenceArchive': archive, 'deviceBusinessTestsExecuted': 3,
           'deviceValidated': True, 'fullUiValidated': False, 'fullFindingClosed': False,
           'original94StatusesChanged': False, 'scope': 'device_cache_isolation_component',
           'detail': detail, 'evidence': evidence}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('ol02Hardened148History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), _LABEL)
    item = items['OL-02']
    api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, evidence, True)
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    if detail not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, oracleHardened=True, falseGreenChannelClosed=True,
                      redProofWithVulnerableApkRun=False, fullUiValidated=False, fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '#148已加固OL-02设备oracle并取得正控制+穿越可区分设备证据；但仍未用漏洞版APK重放做红证，'
            '也不覆盖完整UI删除入口与真实用户数据。')
    assert all(items[key] == before[key] for key in items if key != 'OL-02')
    for value in before['OL-02'].get('limits', []):
        assert value in item.get('limits', [])
    return [detail]
