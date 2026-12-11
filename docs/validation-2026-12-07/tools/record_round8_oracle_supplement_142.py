"""Register the supplementary narrow-evidence findings from the completed core oracle audit (#142)."""
from copy import deepcopy

_CORE = '.device-validation/review-fixes-20261207/logs/test-oracle-audit-core/inventory.json'
_CORE_MD = 'docs/validation-2026-12-07/parts/test-oracle-audit-round8-core.md'

# Assertion is real (a wrong implementation would fail), but the tested collaborator is a stand-in, so the
# evidence only supports orchestration-level claims. Not false-green; it is over-citation risk.
_NARROW = {
    'PB-08': ['PlaybackPrefetchRegressionTest 把 WebDavPlaybackCache 的 cacheOrNull()/settings() 桩为常量（L94-97），'
              '只证明调度层；"关闭预取会真的释放 SimpleCache 并停止写盘"需 WebDavPlaybackCacheRegressionTest L46-95。'],
    'SCN-01': ['ScannerSharedGateRegressionTest 的 MediaScanner/CoverScanner/AudiobookFolders/BookRepository 全为 mockk'
               '（L158-159、L176-179、L183-185），只证明 MediaScanTrigger 状态机，不证明扫描或封面正确性。'],
    'SCN-04': ['ScannerRegistrationRegressionTest 的 WebDavLibrary.withStableLibrary 桩为直接 invoke（L104-108），'
               '因此"扫描期间稳定库互斥"的并发面不在覆盖内；SCN-04 主体仍由真实 Room 断言支撑。'],
    'OL-02': ['OnlinePlaybackCatalogTest 的 THIRD_PARTY_SOURCE 与 SOURCE 常量同为 "A"（L585-587），'
              '所有以第三方源命名的用例实际运行同一 source，不能支持任何跨源隔离结论；'
              '该语义仅由 L169-181 的 B 源用例单独覆盖。'],
}
_PB_GENERIC = ['PlaybackSessionRegressionTest 的 MediaItemProvider 由 6 个 relaxed mock 构造（L102、L159），'
               'L133/L139 的期望值来自被测同一 provider，两侧可能同时为空却相等；L140 的 setMediaItems 计数才是独立证据。']


def register(api, model, items) -> list[str]:
    R = api.R
    before = deepcopy(items)
    core = api.load(R / _CORE)
    scope = core['scope']
    assert scope['mid_sections_reverified'] is True
    assert scope['core_test_input_counts'] == {'added': 66, 'modified': 13, 'total': 79}
    assert scope['core_test_input_scope_stable'] is True
    assert scope['baseline_zip_sha256'] == '1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5'
    assert scope['baseline_member_count'] == 943
    stats = core['statistics']
    assert stats['files_reviewed'] == 79 and stats['real_assertion'] == 67
    assert stats['self_referential_risk'] == 4 and stats['false_green_risk'] == 4 and stats['undetermined'] == 4
    md = api.text(R / _CORE_MD)
    assert '5.1 夹具替身边界导致的"证据范围窄"' in md
    for needle in ('PlaybackPrefetchRegressionTest', 'ScannerSharedGateRegressionTest',
                   'ScannerRegistrationRegressionTest', 'OnlinePlaybackCatalogTest', 'THIRD_PARTY_SOURCE'):
        assert needle in md, needle
    detail = ('Round8 #142完成core oracle审查的补读：此前28个文件中段因工具截断未实读，本轮已全部补读，'
              '四类结论计数不变（真实67/自证4/假绿4/无法判定4），但新增第5.1节列出5处'
              '"断言真实、被测协作者被替身替换"的证据范围窄问题：'
              'PlaybackPrefetch 的缓存被桩、ScannerSharedGate 的扫描器全为mock、ScannerRegistration 的稳定库互斥被桩、'
              'OnlinePlaybackCatalog 的第三方源常量与主源同值、PlaybackSession 的期望值来自被测同一provider。'
              '这些不是假绿（错误实现会红），而是容易被过度引用；未运行任何测试，不改变任何发现状态。')
    evidence = [api.rel(R / _CORE), api.rel(R / _CORE_MD)]
    run = {'label': 'test-oracle-audit-core-supplement-142', 'review': api.REVIEW, 'round': 8,
           'kind': 'static_test_oracle_audit_supplement', 'scope': 'core/',
           'midSectionsReverified': True, 'statistics': stats,
           'narrowEvidenceCount': 5, 'narrowEvidenceIsFalseGreen': False,
           'overCitationRisk': True, 'testsExecuted': 0, 'gradleInvoked': False, 'adbInvoked': False,
           'detail': detail, 'evidence': evidence, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('testOracleAudit142History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), run['label'])
    touched = set()
    for finding, limits in _NARROW.items():
        assert finding in items, finding
        item = items[finding]
        for limit in limits:
            api.add(item.setdefault('limits', []), '证据范围窄（非假绿）：' + limit)
        touched.add(finding)
    for finding in ('PB-02', 'PB-03', 'PB-04', 'PB-05', 'PB-06', 'PB-07', 'PB-09'):
        item = items[finding]
        for limit in _PB_GENERIC:
            api.add(item.setdefault('limits', []), '证据范围窄（非假绿）：' + limit)
        touched.add(finding)
    for finding in touched:
        assessment = items[finding].setdefault('currentAssessment', {'detail': ''})
        marker = '静态oracle补读标记该证据范围窄：断言真实但被测协作者为替身，只能支持编排层结论。'
        if marker not in assessment['detail']:
            assessment['detail'] = (assessment['detail'] + ' ' + marker).strip()
        assessment.update(review=api.REVIEW, oracleAuditNarrowScopeFlagged=True,
                          oracleAuditDoesNotCloseFinding=True, fullFindingClosed=False)
    for key in items:
        if key not in touched:
            assert items[key] == before[key], key
    for key in touched:
        for value in before[key].get('limits', []):
            assert value in items[key].get('limits', []), (key, value)
    return [detail]
