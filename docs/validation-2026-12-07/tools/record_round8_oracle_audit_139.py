"""Register the two static test-oracle audits (#139) and attach their limits to affected findings."""
from copy import deepcopy

_CORE = '.device-validation/review-fixes-20261207/logs/test-oracle-audit-core/inventory.json'
_FEATURES = '.device-validation/review-fixes-20261207/logs/test-oracle-audit-features/inventory.json'
_CORE_MD = 'docs/validation-2026-12-07/parts/test-oracle-audit-round8-core.md'
_FEATURES_MD = 'docs/validation-2026-12-07/parts/test-oracle-audit-round8-features.md'

_CORE_RISKS = {
    'BSH-02': ['core/data/impl 两个迁移测试在测试内重写前缀改写并丢掉 `value == old` 与斜杠边界，属自证；'
               '该语义唯一非自证 oracle 是 RemoteUrlMigrationShelfRegressionTest 的字面量期望。'],
    'SCN-03': ['SafFailureRegressionTest 使用 `A || B` 析取断言，可能把失败静默成 isDirectory()==false 而通过。'],
    'EXT-02': ['ExtensionCorruptRegistryRecoveryRegressionTest 多个分支对成功与失败都放行（read.isSuccess 时仅断言为空），'
               '属假绿风险；真实断言只在同文件 L43-56。'],
    'EXT-03': ['SandboxHttpWireRegressionTest 自带按分号切取 session= 的消费者模型，属自证。'],
    'EXT-04': ['SandboxHttpWireRegressionTest 自带消费者模型，属自证。'],
    'SCN-12': ['CoverFailureRegressionTest 自算 v1 no-art marker 摘要，而生产已加 embedded-cover-v2| 前缀，属自证。'],
    'SET-03': ['CoverFailureRegressionTest 自算 marker 摘要，属自证；encoder=false 仍只有宿主 MockK 证据。'],
    'CLOUD-02': ['TianyiDriveListingRegressionTest 在 catch 中 assertFalse(retryable) 后直接 return，'
                 '任意非 retryable 异常即通过，无法区分正确显式拒绝与无关错误；短页合同仍未确认。'],
    'WD-T01': ['WebDavTransportRegressionTest 存在空 catch 吞掉请求结果的假绿风险。'],
    'WD-T04': ['WebDavTransportRegressionTest 存在空 catch 吞掉请求结果的假绿风险。'],
    'WD-T05': ['WebDavTransportRegressionTest 存在空 catch 吞掉请求结果的假绿风险。'],
}
_FEATURE_RISKS = {
    'OL-02': ['AuditCacheIsolationDeviceTest 的 OL02_cacheRootIsNotAnAddressableBookDirectory 在源目录未创建时调用 '
              'clearBook("controlled-source", "..")，路径穿越守卫是否存在都会通过，属假绿；同文件 47-58 的真实 sibling 对照才有效。'],
    'BSH-06': ['BookshelfDeletionLifecycleDeviceTest 的 20 个用例断言对象是 app/src/androidTest 下的测试夹具 '
               'BookshelfDeletionDeviceLifecycle，不是生产代码；只证明夹具状态机正确，不能计入 BSH-06 证据。'],
    'BSH-07': ['BookshelfSearchPlaybackRegressionDeviceTest 被列为自证风险；需以生产装配证据补充。'],
    'EXT-02': ['ExtensionCrashRecoveryDeviceTest 静态无法判定：4 方法构成两阶段跨进程协议，'
               'EXT02_waitBeforeV2RegistryCommitForExternalForceStop 本身无断言，只能靠外部 force-stop 结束。'],
    'SHUI-01': ['SharedServicesStateDeviceTest 被列为自证风险，需以生产装配证据补充。'],
    'SV-01': ['SharedServicesStateDeviceTest 被列为自证风险，需以生产装配证据补充。'],
    'SV-02': ['SharedServicesStateDeviceTest 被列为自证风险；另有 AutoEnableSleepTimerTest 把时钟改为宿主本地23:00，'
              'SV-02 时区语义此后仅由 AutoEnableSleepTimerZoneRegressionTest 单独承担。'],
    'WEBDAV-UI-05': ['WebDavBrowseTimingRegressionDeviceTest 与 WebDavFolderTimingRegressionDeviceTest 的 active-old 探针'
                     '由夹具反射清除 loadJob 引用，被断言的"正常完成"路径是测试自己保留的，属自证；'
                     '夹具自认 deliveredStaleResultVerified=false、directVmCatchObserved=false。'],
    'WEBDAV-UI-06': ['WebDavBrowseTimingRegressionDeviceTest 的 active-old 探针属自证（反射干预）。'],
    'WEBDAV-UI-07': ['WebDavFolderTimingRegressionDeviceTest 的 active-old 探针属自证（反射干预）。'],
    'WEBDAV-UI-08': ['WebDavCacheUsageRegressionTest 被列为假绿风险，需补充真实缓存写入/淘汰证据。'],
    'BSH-04': ['OnlineSearchRegressionTest 被列为假绿风险，需以生产装配证据补充。'],
    'BSH-05': ['OnlineSearchRegressionTest 被列为假绿风险，需以生产装配证据补充。'],
}


def register(api, model, items) -> list[str]:
    R = api.R
    before = deepcopy(items)
    core = api.load(R / _CORE)
    features = api.load(R / _FEATURES)
    assert core['static_review_only'] is True and core['tests_executed'] == 0
    assert core['gradle_invoked'] is False and core['adb_invoked'] is False
    assert core['existing_files_modified'] == 0
    core_stats = core['statistics']
    assert core_stats['files_reviewed'] == 79
    assert core_stats['real_assertion'] + core_stats['self_referential_risk'] + \
        core_stats['false_green_risk'] + core_stats['undetermined'] == 79
    assert core_stats['added'] + core_stats['modified'] == 79
    assert features['staticReviewOnly'] is True and features['testsExecuted'] is False
    assert features['gradleExecuted'] is False and features['adbExecuted'] is False
    assert features['doesNotClaimFindingsClosed'] is True and features['doesNotClaimTestsPassed'] is True
    feature_stats = features['statistics']
    assert feature_stats['filesReviewed'] == 116
    assert feature_stats['realAssertion'] + feature_stats['selfReferentialRisk'] + \
        feature_stats['falseGreenRisk'] + feature_stats['undeterminable'] + feature_stats['fixtureOrAssetFiles'] == 116
    assert len(features['files']) == 116
    assert len(features['severeIssues']) == 3
    assert len(features['deviceInterventionsThatWeakenOracle']) == 11
    core_md, features_md = api.text(R / _CORE_MD), api.text(R / _FEATURES_MD)
    assert '静态审查' in core_md and '静态审查' in features_md
    assert 'TianyiDriveListingRegressionTest' in core_md
    assert 'BookshelfDeletionDeviceLifecycle' in features_md
    notes, runs = [], []
    for label, kind, stats, evidence, detail in (
        ('test-oracle-audit-core-139', 'core/',
         {'filesReviewed': 79, 'realAssertion': 67, 'selfReferentialRisk': 4,
          'falseGreenRisk': 4, 'undetermined': 4, 'added': 66, 'modified': 13},
         [R / _CORE, R / _CORE_MD],
         'Round8 #139a对core/下相对初始ZIP全部79个测试输入（新增66+修改13）做静态oracle审查：'
         '真实断言67、自证风险4、假绿风险4、无法判定4（均为夹具）。'
         '最严重为TianyiDriveListingRegressionTest在catch后直接return（任意非retryable异常即通过）、'
         '迁移测试自写前缀改写丢掉斜杠边界、ExtensionCorruptRegistryRecovery对成功失败都放行。'
         '本次未运行任何测试，不改变任何发现状态。'),
        ('test-oracle-audit-features-139', 'features/app/',
         {'filesReviewed': 116, 'testFiles': 75, 'fixtures': 41, 'realAssertion': 66,
          'selfReferentialRisk': 5, 'falseGreenRisk': 3, 'undetermined': 1},
         [R / _FEATURES, R / _FEATURES_MD],
         'Round8 #139b对features/、app/、navigation/下相对初始ZIP全部116个测试输入做静态oracle审查：'
         '真实断言66、自证风险5、假绿风险3、无法判定1、夹具/资产41。'
         '最严重为AuditCacheIsolationDeviceTest在源目录未创建时断言穿越守卫（假绿）、'
         'BookshelfDeletionLifecycleDeviceTest断言的是测试夹具而非生产、'
         'active-old探针由反射清除loadJob使被断言的完成路径归测试所有。'
         '本次未运行任何测试，不改变任何发现状态。'),
    ):
        evidence = [api.rel(path) for path in evidence]
        run = {'label': label, 'review': api.REVIEW, 'round': 8, 'kind': 'static_test_oracle_audit',
               'scope': kind, 'statistics': stats, 'testsExecuted': 0, 'gradleInvoked': False,
               'adbInvoked': False, 'staticReviewOnly': True, 'detail': detail, 'evidence': evidence,
               'deviceValidated': False, 'fullUiValidated': False, 'fullFindingClosed': False,
               'original94StatusesChanged': False}
        api.BATCHES.append(run)
        runs.append(run)
        notes.append(detail)
    history = model.setdefault('round8Review', {})
    history.setdefault('testOracleAudit139History', []).extend(deepcopy(runs))
    for run in runs:
        api.add(history.setdefault('regressionBatches', []), run['label'])
    touched = set()
    for source in (_CORE_RISKS, _FEATURE_RISKS):
        for finding, limits in source.items():
            assert finding in items, finding
            item = items[finding]
            for limit in limits:
                api.add(item.setdefault('limits', []), '静态oracle审查：' + limit)
            assessment = item.setdefault('currentAssessment', {'detail': ''})
            marker = '静态oracle审查已发现该证据存在假绿/自证风险，需补充非自证oracle。'
            if marker not in assessment['detail']:
                assessment['detail'] = (assessment['detail'] + ' ' + marker).strip()
            assessment.update(review=api.REVIEW, oracleAuditRiskFlagged=True,
                              fullFindingClosed=False, oracleAuditDoesNotCloseFinding=True)
            touched.add(finding)
    assert touched == set(_CORE_RISKS) | set(_FEATURE_RISKS)
    for key in items:
        if key not in touched:
            assert items[key] == before[key], key
    for key in touched:
        for field in ('limits',):
            for value in before[key].get(field, []):
                assert value in items[key].get(field, []), (key, value)
    return notes
