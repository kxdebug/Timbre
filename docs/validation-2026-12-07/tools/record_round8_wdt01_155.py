"""Register the WD-T01 mutation experiment and the real-server auth-scheme observation (#155/#156/#157).

The audit first called WD-T01's oracle false-green; the agent later retracted that after re-reading the source.
The mutation here settles it with a red/green result rather than an argument.
"""
from copy import deepcopy
from datetime import datetime
import xml.etree.ElementTree as ET

_PRODUCER = 'core/webdav/src/main/kotlin/voice/core/webdav/WebDavDigestAuthenticator.kt'
_PROBE = 'wdt01-real-and-controlled-155'
_MUTATION = 'round8-wdt01-mutation-156'
_RESTORED = 'round8-wdt01-restored-157'
_TEST_NAME = 'wdT01RedirectedOriginCannotAcquireDigestCredentials'


def register(api, model, items) -> list[str]:
    R = api.R
    L = R / '.device-validation/review-fixes-20261207/logs'
    before = deepcopy(items)
    producer = api.text(R / _PRODUCER)
    assert 'challengedUrl.scheme != serverUrl.scheme || challengedUrl.host != serverUrl.host || challengedUrl.port != serverUrl.port' in producer
    assert 'if (false) {' not in producer

    probe = api.load(L / (_PROBE + '.json'))
    assert probe['realServer']['status'] == 401
    assert probe['realServer']['sentAuthorization'] is False
    assert probe['realServer']['authScheme'] == 'basic', probe['realServer']
    assert probe['realServer']['url'] == 'http://192.168.100.105:5005'
    assert probe['controlled']['foreignAuthorizationCount'] == 0
    assert probe['controlled']['originAuthorizationCount'] == 1
    assert 'not WebDavClient behavior' in probe['controlled']['clientNote']

    mut_meta = api.load(L / (_MUTATION + '.json'))
    mut_log = api.text(L / (_MUTATION + '.log'))
    assert mut_meta['exitCode'] == 1
    assert '> ' + _TEST_NAME + ' FAILED' in mut_log
    assert '9 tests completed, 1 failed' in mut_log
    res_meta = api.load(L / (_RESTORED + '.json'))
    res_log = api.text(L / (_RESTORED + '.log'))
    assert res_meta['exitCode'] == 0 and 'BUILD SUCCESSFUL' in res_log
    summary_path = L / (_RESTORED + '-junit/summary.json')
    summary = api.load(summary_path)
    suite = next(row for row in summary['suites'] if row['suite'] == 'voice.core.webdav.WebDavTransportRegressionTest')
    root = ET.fromstring(api.text(R / suite['xml']))
    stamp = datetime.fromisoformat(root.attrib['timestamp'].replace('Z', '+00:00'))
    assert datetime.fromisoformat(res_meta['startedAt']) <= stamp <= datetime.fromisoformat(res_meta['finishedAt'])
    assert suite['tests'] == 9 and suite['failures'] == 0
    assert not root.findall('.//failure')
    detail = ('Round8 #155–#157对WD-T01做突变实验并核对真实服务器认证形态：'
              '禁用WebDavDigestAuthenticator的同源校验（scheme/host/port比较改为if(false)）后，'
              'wdT01RedirectedOriginCannotAcquireDigestCredentials立即变红（9项中1失败），'
              '恢复该守卫后重新9/9绿。这证明该oracle对"跨域重定向后不得使用原服务器凭据应答Digest挑战"'
              '具备真实区分能力，静态审查最初把它判为"空catch假绿"是过严判断（该代理随后已自行撤回）。'
              '另对用户已配置的真实WebDAV服务器(http://192.168.100.105:5005)做无凭据探测：'
              '返回401且WWW-Authenticate为Basic realm="Restricted"，即该真实服务器不使用Digest，'
              '因此真实服务器不能替代本用例的Digest跨域证据；受控回环重定向实验只记录标准库行为，不作为客户端证据。'
              '突变已按备份恢复为字节一致。仍属宿主组件证据，不含真实Digest服务器或设备端验证。')
    evidence = [api.rel(L / (_PROBE + '.json')), api.rel(L / (_MUTATION + '.json')),
                api.rel(L / (_MUTATION + '.log')), api.rel(L / (_RESTORED + '.json')),
                api.rel(L / (_RESTORED + '.log')), api.rel(summary_path), api.rel(R / suite['xml']),
                api.rel(R / _PRODUCER)]
    for path in evidence:
        assert (R / path).exists(), path
    run = {'label': 'wdt01-mutation-and-real-server-155-157', 'review': api.REVIEW, 'round': 8,
           'kind': 'host_mutation_experiment', 'mutationTarget': _PRODUCER,
           'mutation': 'disable the same-origin scheme/host/port guard in WebDavDigestAuthenticator.authenticate',
           'mutationAppliedTemporarily': True, 'mutationRestoredByteIdentical': True,
           'mutatedState': {'tests': 9, 'failures': 1, 'failedTest': _TEST_NAME},
           'restoredState': {'tests': 9, 'failures': 0},
           'oracleDiscriminatesMutation': True,
           'priorFalseGreenVerdictRetracted': True,
           'realServer': {'url': probe['realServer']['url'], 'status': probe['realServer']['status'],
                          'authScheme': probe['realServer']['authScheme'],
                          'wwwAuthenticate': probe['realServer']['wwwAuthenticate'],
                          'sentAuthorization': probe['realServer']['sentAuthorization'],
                          'usableAsDigestEvidence': False,
                          'reason': 'the configured real server answers a Basic challenge, not Digest'},
           'controlledProbe': {'foreignAuthorizationCount': probe['controlled']['foreignAuthorizationCount'],
                               'originAuthorizationCount': probe['controlled']['originAuthorizationCount'],
                               'countsAsClientEvidence': False,
                               'reason': 'standard-library redirect behavior, not WebDavClient behavior'},
           'detail': detail, 'evidence': list(dict.fromkeys(evidence)),
           'deviceBusinessTestsExecuted': 0, 'deviceValidated': False, 'fullUiValidated': False,
           'fullFindingClosed': False, 'original94StatusesChanged': False, 'scope': 'host_component_only'}
    api.BATCHES.append(run)
    history = model.setdefault('round8Review', {})
    history.setdefault('wdt01Mutation155History', []).append(deepcopy(run))
    api.add(history.setdefault('regressionBatches', []), run['label'])
    item = items['WD-T01']
    api.attach(item, {key: value for key, value in run.items() if key != 'evidence'}, evidence, True)
    assessment = item.setdefault('currentAssessment', {'detail': ''})
    if detail not in assessment['detail']:
        assessment['detail'] = (assessment['detail'] + ' ' + detail).strip()
    assessment.update(review=api.REVIEW, mutationVerifiedOracle=True,
                      priorFalseGreenVerdictRetracted=True, realServerUsesBasicNotDigest=True,
                      fullUiValidated=False, fullFindingClosed=False)
    api.add(item.setdefault('limits', []),
            '#157已用突变证明该oracle有效，且确认用户配置的真实服务器使用Basic而非Digest；'
            '仍缺真实Digest服务器、跨域302实机与设备端证据。')
    for key in items:
        if key != 'WD-T01':
            assert items[key] == before[key], key
    for value in before['WD-T01'].get('limits', []):
        assert value in item.get('limits', [])
    return [detail]
