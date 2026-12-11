"""Register the EXT-04 mutation experiment (#158 mutation red, #159 restored green)."""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_PRODUCER = 'core/extension-engine/src/main/kotlin/voice/core/extension/engine/SandboxHttp.kt'
_MUTATION = 'round8-ext04-mutation-158'
_RESTORED = 'round8-ext04-restored-159'
_FAILED_UNDER_MUTATION = [
    'EXT04_secondSetCookieCanAuthenticateTheLegacyConsumer',
    'EXT04_expiresCommaDoesNotHideTheSecondSessionCookie',
    'cookiePathContainingSessionDoesNotHideTheRealSession',
    'sessionNamedAttributeCannotOverrideTheSessionCookie',
]


def register(api, model, items) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    before = deepcopy(items)
    producer = api.text(R / _PRODUCER)
    assert '}.joinToString("; ")' in producer, 'bridge separator must be restored'
    mut_meta = api.load(L / (_MUTATION + '.json'))
    mut_log = api.text(L / (_MUTATION + '.log'))
    assert mut_meta['exitCode'] == 1
    for name in _FAILED_UNDER_MUTATION:
        assert '> ' + name + ' FAILED' in mut_log, name
    assert '10 tests completed, 4 failed' in mut_log
    res_meta = api.load(L / (_RESTORED + '.json'))
    res_log = api.text(L / (_RESTORED + '.log'))
    assert res_meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in res_log
    summary_path = L / (_RESTORED + '-junit/summary.json')
    summary = api.load(summary_path)
    suite = next(row for row in summary['suites']
                 if row['suite'] == 'voice.core.extension.engine.SandboxHttpWireRegressionTest')
    root = ET.fromstring(api.text(R / suite['xml']))
    stamp = datetime.fromisoformat(root.attrib['timestamp'].replace('Z', '+00:00'))
    assert datetime.fromisoformat(res_meta['startedAt']) <= stamp <= datetime.fromisoformat(res_meta['finishedAt'])
    assert suite['tests'] == 10 and suite['failures'] == 0
    assert not root.findall('.//failure')
    detail = ('Round8 #158/#159对EXT-04做突变实验：把SandboxHttp的Set-Cookie桥接分隔符由"; "改为", "后，'
              'SandboxHttpWireRegressionTest共10项中4项变红，含EXT04_secondSetCookieCanAuthenticateTheLegacyConsumer、'
              'EXT04_expiresCommaDoesNotHideTheSecondSessionCookie、cookiePathContainingSessionDoesNotHideTheRealSession、'
              'sessionNamedAttributeCannotOverrideTheSessionCookie；恢复后重新10/10绿。'
              '这说明该文件的断言并非"自带解析器自我满足"：一旦生产桥接改变Cookie边界，测试立即失败。'
              '静态审查最初把EXT-04判为自证属过严（该代理随后已自行撤回）。'
              '突变已按备份恢复为字节一致；仍属宿主组件证据，不含设备或真实扩展运行。')
    evidence = [api.rel(L / (_MUTATION + '.json')), api.rel(L / (_MUTATION + '.log')),
                api.rel(L / (_RESTORED + '.json')), api.rel(L / (_RESTORED + '.log')),
                api.rel(summary_path), api.rel(R / suite['xml']), api.rel(R / _PRODUCER)]
    for path in evidence:
        assert (R / path).exists(), path
    run = {'label': 'ext04-mutation-experiment-158-159', 'review': api.REVIEW, 'round': 8,
           'kind': 'host_mutation_experiment', 'mutationTarget': _PRODUCER,
           'mutation': 'change the Set-Cookie bridge separator from "; " to ", "',
           'mutationAppliedTemporarily': True, 'mutationRestoredByteIdentical': True,
           'mutatedState': {'tests': 10, 'failures': 4, 'failedTests': _FAILED_UNDER_MUTATION},
           'restoredState': {'tests': 10, 'failures': 0},
           'oracleDiscriminatesMutation': True, 'priorSelfReferentialVerdictRetracted': True,
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('ext04Mutation158History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), run['label'])
    item = items['EXT-04']
    api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, evidence, True)
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    if detail not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, mutationVerifiedOracle=True,
                      priorSelfReferentialVerdictRetracted=True,
                      fullUiValidated=False, fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '#159已用突变证明该oracle有效；仍缺设备端扩展运行与真实厂商多Set-Cookie响应证据。')
    for key in items:
        if key != 'EXT-04':
            assert items[key] == before[key], key
    for value in before['EXT-04'].get('limits', []):
        assert value in item.get('limits', [])
    return [detail]
