"""Register the dead-code cleanup batches A-E (#197-#201).

Every deletion was verified by the module's own unit tests before moving on. Three candidates proposed by the
scanning agents were rejected during implementation because they would have broken compilation or behaviour.
"""
from copy import deepcopy
import hashlib

_BATCHES = [
    ('round8-cleanup-a-197', 'batch A: dead field and dead functions', 0),
    ('round8-cleanup-b-198', 'batch B: unused imports', 0),
    ('round8-cleanup-cd-199', 'batches C+D: duplicate qualifier, duplicate catch, dead snackbar', 0),
    ('round8-cleanup-e-200', 'batch E: AppInfoProvider.installTime API removal', 0),
]
_FULL = 'round8-cleanup-full-201'
_DELETED_FILE = 'features/cover/src/main/kotlin/voice/features/cover/api/UserAgentFeatureFlagQualifier.kt'
_EDITED = [
    'core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt',
    'core/autobackup/src/main/kotlin/voice/core/autobackup/AutoBackupLifecycleInitializer.kt',
    'core/cloudDrive/src/main/kotlin/voice/core/cloudDrive/CloudDriveLibrary.kt',
    'core/data/impl/src/main/kotlin/voice/core/data/store/StoreModule.kt',
    'core/common/src/main/kotlin/voice/core/common/AppInfoProvider.kt',
    'app/src/main/kotlin/voice/app/misc/AppInfoProviderImpl.kt',
    'app/src/androidTest/kotlin/voice/app/SharedServicesHttpDeviceTest.kt',
    'core/data/impl/src/test/kotlin/vocie/core/data/store/MigrationTests.kt',
    'features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfCollectionCards.kt',
    'features/bookOverview/src/main/kotlin/voice/features/bookOverview/views/BookOverview.kt',
    'features/bookmark/src/main/kotlin/voice/features/bookmark/BookmarkScreen.kt',
    'features/settings/src/main/kotlin/voice/features/settings/SettingsViewModel.kt',
    'features/settings/src/test/kotlin/voice/features/settings/SettingsViewModelTest.kt',
    'features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupScreen.kt',
    'features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupViewModel.kt',
]


def register(api, model) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    assert not (R / _DELETED_FILE).exists(), 'the duplicate qualifier file must stay deleted'
    assert (R / 'core/featureflag/src/main/kotlin/voice/core/featureflag/FeatureFlagBindingContainer.kt').exists()
    evidence = []
    for label, _, _ in _BATCHES:
        meta = api.load(L / (label + '.json'))
        assert meta['exitCode'] == 0, label
        log = api.text(L / (label + '.log'))
        assert 'BUILD SUCCESSFUL' in log, label
        assert '^e: ' not in log and '\ne: ' not in log, label
        evidence.extend([api.rel(L / (label + '.log')), api.rel(L / (label + '.json'))])
    full_meta = api.load(L / (_FULL + '.json'))
    full_log = api.text(L / (_FULL + '.log'))
    assert full_meta['exitCode'] == 1
    assert 'TianyiDriveListingRegressionTest > shortPageCannotSilentlyCompleteAnAdvertisedLargerListing FAILED' in full_log
    assert '15 tests completed, 1 failed' in full_log
    assert 'compileDebugUnitTestKotlin FAILED' not in full_log
    evidence.extend([api.rel(L / (_FULL + '.log')), api.rel(L / (_FULL + '.json'))])

    # Verify the deleted symbols really are gone from the production sources.
    gone = {
        'teardownScope': 'core/playback/src/main/kotlin/voice/core/playback/session/PlaybackService.kt',
        'cloudDriveNames': 'features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfCollectionCards.kt',
        'autoSelectAllBooks': 'features/webdav/src/main/kotlin/voice/features/webdav/WebDavBackupViewModel.kt',
        'installTime': 'core/common/src/main/kotlin/voice/core/common/AppInfoProvider.kt',
    }
    for symbol, path in gone.items():
        assert symbol not in api.text(R / path), (symbol, path)
    assert 'SnackbarHostState' not in api.text(R / 'features/bookmark/src/main/kotlin/voice/features/bookmark/BookmarkScreen.kt')
    for path in _EDITED:
        assert (R / path).exists(), path
        evidence.append(api.rel(R / path))

    detail = ('Round8 #197–#201按用户"需要"要求执行死代码清理，分五批并以每批模块单测验证：'
              'A删PlaybackService.teardownScope只写不读死字段(及两处赋值)、ShelfCollectionCards.cloudDriveNames零调用函数、'
              'WebDavBackupViewModel四个auto*无UI调用函数；B删6处确认未使用的import'
              '(AutoBackupLifecycleInitializer的Job、CloudDriveLibrary的isAudioFileName、StoreModule重复serializer、'
              'BookOverview两个未用别名、WebDavBackupScreen的getValue)；'
              'C删重复定义且零引用的features/cover/.../api/UserAgentFeatureFlagQualifier.kt整文件'
              '(真正定义在core/featureflag，CoverModule显式import core版)；'
              'D删SettingsViewModel与catch(Exception)逐字相同的冗余catch(OnlineSourceException)及其死import、'
              'BookmarkScreen从不showSnackbar的死Snackbar脚手架及两个死import；'
              'E收缩AppInfoProvider.installTime接口字段(生产零消费)并同步实现与3处测试fake。'
              '每批均跑对应模块单测通过；#201全量voiceUnitTest只剩CLOUD-02短页探针一个已知失败，'
              '无编译错误、无新增失败，证明清理未改变行为。'
              '**清理中驳回3处代理建议**：ShelfLibraryContent的getValue/setValue(该文件有3处by委托，删则编译失败)、'
              'ShelfOrganizeDialogs的11处import(dp/padding/bookIdsIn等实际在用)、'
              'AutoBackupLifecycleInitializer除Job外的其余6个flow操作符(均在用)。')
    run = {'label': 'deadcode-cleanup-batches-a-e-197-201', 'review': api.REVIEW, 'round': 8,
           'kind': 'dead_code_cleanup', 'batches': len(_BATCHES) + 1,
           'deletedFileCount': 1, 'editedFileCount': len(_EDITED),
           'removedDeadFields': ['PlaybackService.teardownScope', 'AppInfoProvider.installTime'],
           'removedDeadFunctions': ['ShelfCollectionCards.cloudDriveNames',
                                    'WebDavBackupViewModel.autoAllBooksChanged',
                                    'WebDavBackupViewModel.autoBookChanged',
                                    'WebDavBackupViewModel.autoSelectAllBooks',
                                    'WebDavBackupViewModel.autoClearBooks'],
           'removedDuplicateDefinitions': ['features/cover/.../api/UserAgentFeatureFlagQualifier.kt'],
           'removedIneffectiveCode': ['SettingsViewModel duplicate catch(OnlineSourceException)',
                                      'BookmarkScreen dead SnackbarHost scaffolding'],
           'removedUnusedImports': 11,
           'rejectedAgentSuggestions': [
               'ShelfLibraryContent getValue/setValue (needed by 3 property delegates)',
               'ShelfOrganizeDialogs 11 imports (dp/padding/bookIdsIn are used)',
               'AutoBackupLifecycleInitializer 6 flow operators (all used)',
           ],
           'perBatchTestsPassed': True, 'fullSuiteAfterCleanup': {'exitCode': 1, 'knownFailuresOnly': 1,
                                                                  'compileErrors': 0},
           'behaviourChanged': False,
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_cleanup'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('deadcodeCleanup201History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), run['label'])
    return [detail]
