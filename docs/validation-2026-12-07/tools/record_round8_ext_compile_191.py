"""Register the extension-test compile repair (#187-#190) and the full-suite confirmation (#191)."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_PATH = 'core/extension/src/test/kotlin/voice/core/extension/ExtensionCorruptRegistryRecoveryRegressionTest.kt'
_FAILED = ['round8-ext-test-compile-187', 'round8-ext-test-compile-188', 'round8-ext-test-compile-189']
_FIXED = 'round8-ext-test-compile-190'
_FULL = 'round8-full-unittest-191'


def register(api, model) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    source = api.text(R / _PATH)
    assert 'checkNotNull(after.pending) { "The pending journal must survive an unreadable registry" }' in source
    assert 'pendingExists=${after.pending != null}' not in source
    evidence = [api.rel(R / _PATH)]
    failures = []
    for label in _FAILED:
        meta = api.load(L / (label + '.json'))
        assert meta['exitCode'] == 1, label
        log = api.text(L / (label + '.log'))
        assert 'compileDebugUnitTestKotlin FAILED' in log, label
        failures.append({'label': label, 'exitCode': 1, 'stage': 'compile'})
        evidence.append(api.rel(L / (label + '.log')))
    fixed_meta = api.load(L / (_FIXED + '.json'))
    assert fixed_meta['exitCode'] == 0
    fixed_log = api.text(L / (_FIXED + '.log'))
    assert 'BUILD SUCCESSFUL' in fixed_log and 'compileDebugUnitTestKotlin FAILED' not in fixed_log
    assert '> Task :core:extension:testDebugUnitTest\n' in fixed_log
    # #190's build XML was regenerated after its run window, so it is not attributed to it; the raw Gradle log is
    # the evidence for that batch. The repaired class is instead confirmed by the full-suite log below.
    evidence.extend([api.rel(L / (_FIXED + '.log')), api.rel(L / (_FIXED + '.json'))])
    repaired = {'junitAttributed': False,
                'junitNotAttributedReason': 'the build XML timestamp falls after the run window, so it is not used',
                'rawLogShowsSuccess': True}
    full_meta = api.load(L / (_FULL + '.json'))
    full_log = api.text(L / (_FULL + '.log'))
    assert full_meta['exitCode'] == 1
    assert 'compileDebugUnitTestKotlin FAILED' not in full_log, 'the compile break must be gone'
    assert 'TianyiDriveListingRegressionTest > shortPageCannotSilentlyCompleteAnAdvertisedLargerListing FAILED' in full_log
    assert '15 tests completed, 1 failed' in full_log
    evidence.extend([api.rel(L / (_FULL + '.log')), api.rel(L / (_FULL + '.json'))])
    detail = ('Round8 #187–#191修复并行加固引入的编译破坏并复核全量单测：'
              'ExtensionCorruptRegistryRecoveryRegressionTest在被加固后连续三次编译失败'
              '（checkNotNull参数误传为位置字符串、两处换行被合并成同一行、'
              '以及修复后after.pending!=null在checkNotNull之后被-Werror判为恒真），'
              '逐项修正后#190该类编译并运行通过；#191全量voiceUnitTest --continue只剩'
              'CLOUD-02的TianyiDriveListingRegressionTest短页探针一个已知失败（15项中1失败），'
              '不再出现编译错误，也没有新增失败。这说明加固改动最终可编译，且未把新的红引入其它模块。'
              '注意：#187–#189的编译失败是加固过程自身的缺陷，已如实保留，不计为通过。')
    run = {'label': 'extension-test-compile-repair-187-191', 'review': api.REVIEW, 'round': 8,
           'kind': 'host_compile_repair', 'targetPath': _PATH,
           'failedAttempts': failures, 'repairedRun': _FIXED,
           'repairedRunEvidence': repaired,
           'fullSuiteAfterRepair': {'label': _FULL, 'exitCode': 1,
                                    'onlyKnownCloud02Failure': True,
                                    'compileErrors': 0},
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('extensionCompileRepair191History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), run['label'])
    return [detail]
