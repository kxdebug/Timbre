"""Register the BSH-02 mutation experiment (#160 mutation red, #161 restored green).

This is the fourth and last audit-predicted experiment. Its result is the most informative of the four: only the
literal-expectation shelf test reacts, which is exactly what the audit claimed about the two self-referential
migration tests.
"""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_PRODUCER = 'core/data/impl/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationImpl.kt'
_MUTATION = 'round8-bsh02-mutation-160'
_RESTORED = 'round8-bsh02-restored-161'
_REACTED = ['normalizedRootsMoveOnlyTheExactHttpRootAndItsSlashDescendants',
            'aNeighboringPrefixIsAllowedAndDoesNotMatchTheOldSlashBoundary']
_SELF_REFERENTIAL = ['RemoteUrlMigrationCrossOwnerRegressionTest', 'RemoteUrlMigrationDurableRegressionTest']


def register(api, model, items) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    before = deepcopy(items)
    producer = api.text(R / _PRODUCER)
    assert 'value.startsWith("$old/") -> new + value.removePrefix(old)' in producer
    mut_meta = api.load(L / (_MUTATION + '.json'))
    mut_log = api.text(L / (_MUTATION + '.log'))
    assert mut_meta['exitCode'] == 1
    for name in _REACTED:
        assert 'RemoteUrlMigrationShelfRegressionTest > ' + name + ' FAILED' in mut_log, name
    assert '25 tests completed, 2 failed' in mut_log
    for suite in _SELF_REFERENTIAL:
        assert not any(line.startswith(suite + ' > ') and line.endswith('FAILED')
                       for line in mut_log.splitlines()), suite + ' unexpectedly reacted to the mutation'
    res_meta = api.load(L / (_RESTORED + '.json'))
    res_log = api.text(L / (_RESTORED + '.log'))
    assert res_meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in res_log
    summary_path = L / (_RESTORED + '-junit/summary.json')
    summary = api.load(summary_path)
    shelf = next(row for row in summary['suites']
                 if row['suite'] == 'voice.core.data.repo.RemoteUrlMigrationShelfRegressionTest')
    root = ET.fromstring(api.text(R / shelf['xml']))
    stamp = datetime.fromisoformat(root.attrib['timestamp'].replace('Z', '+00:00'))
    assert datetime.fromisoformat(res_meta['startedAt']) <= stamp <= datetime.fromisoformat(res_meta['finishedAt'])
    assert shelf['failures'] == 0
    assert not root.findall('.//failure')
    detail = ('Round8 #160/#161对BSH-02做突变实验：把RemoteUrlMigrationImpl.rewrite的'
              'value.startsWith("$old/")去掉斜杠边界改成startsWith(old)后，'
              'RemoteUrlMigrationShelfRegressionTest的normalizedRootsMoveOnlyTheExactHttpRootAndItsSlashDescendants与'
              'aNeighboringPrefixIsAllowedAndDoesNotMatchTheOldSlashBoundary两项变红（25项中2失败），'
              '而RemoteUrlMigrationCrossOwnerRegressionTest与RemoteUrlMigrationDurableRegressionTest均未反应；'
              '恢复后重新全绿。这与静态审查的判断一致：前两个自证测试在测试内重写了前缀改写逻辑，'
              '因此生产实现丢失斜杠边界时它们不会失败；该语义的唯一有效oracle是同文件的字面量期望用例。'
              '因此BSH-02不能只凭那两个自证测试宣称覆盖，必须以ShelfRegressionTest为准。'
              '突变已按备份恢复为字节一致；仍属宿主组件证据。')
    evidence = [api.rel(L / (_MUTATION + '.json')), api.rel(L / (_MUTATION + '.log')),
                api.rel(L / (_RESTORED + '.json')), api.rel(L / (_RESTORED + '.log')),
                api.rel(summary_path), api.rel(R / shelf['xml']), api.rel(R / _PRODUCER)]
    for path in evidence:
        assert (R / path).exists(), path
    run = {'label': 'bsh02-mutation-experiment-160-161', 'review': api.REVIEW, 'round': 8,
           'kind': 'host_mutation_experiment', 'mutationTarget': _PRODUCER,
           'mutation': 'drop the slash boundary: value.startsWith("$old/") becomes value.startsWith(old)',
           'mutationAppliedTemporarily': True, 'mutationRestoredByteIdentical': True,
           'mutatedState': {'tests': 25, 'failures': 2, 'reactedSuites': ['RemoteUrlMigrationShelfRegressionTest'],
                            'reactedTests': _REACTED},
           'nonReactingSuites': _SELF_REFERENTIAL,
           'restoredState': {'failures': 0},
           'selfReferentialTestsConfirmedNonDiscriminating': True,
           'effectiveOracle': 'RemoteUrlMigrationShelfRegressionTest literal expectations',
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('bsh02Mutation160History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), run['label'])
    item = items['BSH-02']
    api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, evidence, True)
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    if detail not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, mutationVerifiedOracle=True,
                      selfReferentialTestsConfirmedNonDiscriminating=True,
                      effectiveOracleNamed='RemoteUrlMigrationShelfRegressionTest',
                      fullUiValidated=False, fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '#161突变证实两个自证迁移测试对斜杠边界不敏感，BSH-02只能以ShelfRegressionTest字面量期望为有效oracle；'
            '仍缺设备端与真实书架迁移证据。')
    for key in items:
        if key != 'BSH-02':
            assert items[key] == before[key], key
    for value in before['BSH-02'].get('limits', []):
        assert value in item.get('limits', [])
    return [detail]
