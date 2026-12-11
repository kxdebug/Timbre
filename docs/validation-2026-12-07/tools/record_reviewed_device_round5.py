"""Record the explicitly reviewed round-five evidence and one round-six provider follow-up.

This script never runs ADB/Gradle or changes evidence, production, tests, or owner plans.
Use --apply to update the four ledger documents; without it, verify and print counts.
Raw instrumentation takes precedence over old summary completeness flags.
"""
from __future__ import annotations

import argparse
from collections import Counter
from copy import deepcopy
import hashlib
import json
from pathlib import Path
import re
import tarfile
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[3]
DOC = ROOT / 'docs/validation-2026-12-07'
BASE = ROOT / '.device-validation/review-fixes-20261207'
LOG = BASE / 'logs'
REVIEW = 'reviewed-round5-plus-round6-provider-v1'
CUTOFF = '2026-12-07T02:41:40.465128+00:00'
OLD_APP = 'ce4cbe389984d426ceef0824cac9f1507a25841f60609625308de2bec95c69e2'
FIXED_APP = '629ca2a0dc89482e3a9d6cabbd81672256befc7c3551321044232fdcb56902ef'
COMPAT_TEST = '27fd5ca03f276227effd2a472dc7f45f12c2b1293d8aeac22505df0dc41d34e7'
FIXED_TEST = 'fd9072023c8e35418fac0171ce6ffc82d52a952b6cd7ba1ce427c67d95b7d342'
DIAG_TEST = '1aec84337ead95fa4ef0c02c8351af384d79eb7bd78dabe4396822c2df4c7916'
PROVIDER_TEST = 'e80eb0bc74f086ee37f54b96f577bf69d8c39a1b06aab8a3cb946b4e987fdeff'
FIXED = 'fixed_device_component_regression_passed_additional_checks_pending'
HOST_FIXED = 'fixed_host_component_regression_passed_device_regression_pending'
DEVICE_RED = 'reproduced_device_fix_or_regression_pending'
INPUTS: dict[str, dict] = {}
BATCHES: dict[str, dict] = {}


def rel(path: Path) -> str:
    return path.relative_to(ROOT).as_posix()


def input_hash(path: Path, kind: str = 'reviewed_evidence') -> str:
    key = rel(path)
    if key not in INPUTS:
        digest = hashlib.sha256()
        with path.open('rb') as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b''):
                digest.update(chunk)
        INPUTS[key] = {'path': key, 'bytes': path.stat().st_size, 'sha256': digest.hexdigest(), 'kind': kind}
    return INPUTS[key]['sha256']


def text(path: Path) -> str:
    input_hash(path)
    return path.read_text(encoding='utf-8-sig')


def load(path: Path) -> dict:
    return json.loads(text(path))


def append_once(values: list, value) -> None:
    if value not in values:
        values.append(value)


def upsert(values: list, record: dict, keys: tuple[str, ...]) -> None:
    matching = [index for index, old in enumerate(values) if all(old.get(key) == record.get(key) for key in keys)]
    assert len(matching) <= 1, (keys, matching)
    if matching:
        values[matching[0]] = record
    else:
        values.append(record)


def parse_device(raw: str) -> tuple[list, dict]:
    bundle, active, cases = {}, None, []
    for line in raw.splitlines():
        match = re.match(r'INSTRUMENTATION_STATUS: ([^=]+)=(.*)', line)
        if match:
            active = match[1]
            bundle[active] = match[2]
            continue
        match = re.match(r'INSTRUMENTATION_STATUS_CODE: (-?\d+)', line)
        if match:
            code = int(match[1])
            if code in (0, -1, -2, -3, -4) and bundle.get('class') and bundle.get('test'):
                cases.append({'class': bundle['class'], 'test': bundle['test'], 'code': code, 'passed': code == 0, 'failure': bundle.get('stack', '').strip() or None})
            bundle, active = {}, None
        elif active:
            bundle[active] += '\n' + line
    selected = {int(value) for value in re.findall(r'^INSTRUMENTATION_STATUS: numtests=(\d+)$', raw, re.MULTILINE)}
    expected = next(iter(selected)) if len(selected) == 1 else None
    crashed = any(token in raw for token in ('shortMsg=Process crashed', 'Process crashed while executing', 'Process crashed before executing'))
    complete = bool('INSTRUMENTATION_CODE:' in raw and not crashed and expected is not None and expected == len(cases))
    footers = re.findall(r'Tests run: (\d+),\s+Failures: (\d+)', raw)
    return cases, {'selectedCount': expected, 'reportedCount': len(cases), 'completeRun': complete, 'processCrashed': crashed, 'runnerFooter': {'tests': int(footers[-1][0]), 'failureEvents': int(footers[-1][1])} if footers else None}


def verify_artifact(name: str) -> dict:
    path = BASE / name
    data = load(path)
    for key, hash_key in (('sourceArchive', 'sourceArchiveSha256'), ('productionSourceArchive', 'productionSourceArchiveSha256'), ('testSourceArchive', 'testSourceArchiveSha256')):
        if data.get(key):
            assert input_hash(ROOT / data[key], 'source_archive') == data[hash_key], data[key]
    for artifact in data['artifacts']:
        assert artifact['package'] in {'app.timbre.audiobook.validation', 'app.timbre.audiobook.validation.test'}
        assert input_hash(ROOT / artifact['path'], 'apk') == artifact['sha256'], artifact['path']
    return data


def device(label: str, app: str, test: str, expected: tuple[int | None, int, int], review: str,
           fixtures: tuple[str, ...] = (), contracts: tuple[str, ...] = (), complete: bool = True,
           summary_optional: bool = False) -> dict:
    raw_path = LOG / (label + '.txt')
    raw = text(raw_path)
    meta = load(LOG / (label + '.json'))
    assert input_hash(raw_path) == meta['logSha256']
    assert meta['installedApks']['app.timbre.audiobook.validation']['sha256'] == app
    assert meta['installedApks']['app.timbre.audiobook.validation.test']['sha256'] == test
    assert not meta['timedOut']
    cases, facts = parse_device(raw)
    assert (facts['selectedCount'], len(cases), sum(case['passed'] for case in cases)) == expected, label
    assert facts['completeRun'] == complete, label
    summary_path = LOG / (label + '.summary.json')
    mismatch = None
    evidence = [rel(raw_path), rel(LOG / (label + '.json'))]
    if summary_path.exists():
        summary = load(summary_path)
        assert [(case['class'], case['test'], case['passed']) for case in cases] == [(case['class'], case['test'], case['passed']) for case in summary['cases']]
        evidence.append(rel(summary_path))
        if summary.get('completeRunnerResult') != facts['completeRun']:
            mismatch = {'savedCompleteRunnerResult': summary.get('completeRunnerResult'), 'rawReviewedCompleteRun': facts['completeRun']}
            assert label == 'device-round5-baseline-bookshelf-add-extension-01'
    else:
        assert summary_optional, label
    for case in cases:
        if case['test'] in fixtures:
            assert not case['passed']
            case['classification'] = 'fixture_precondition_failed'
        elif case['test'] in contracts:
            assert not case['passed']
            case['classification'] = 'legacy_api_contract_mismatch'
        elif case['passed']:
            case['classification'] = 'control_pass' if case['test'].lower().startswith(('control', 'fixture')) or 'Healthy' in case['test'] or 'healthy' in case['test'] else 'regression_pass'
        else:
            case['classification'] = 'business_failure'
    result = {'label': label, 'kind': 'device', **facts, 'passedCount': sum(case['passed'] for case in cases),
              'caseClassifications': dict(Counter(case['classification'] for case in cases)),
              'installedArtifactSha256': {'app': app, 'androidTest': test}, 'review': review, 'evidence': evidence,
              'noHiddenApiChecks': meta['noHiddenApiChecks'], 'cases': cases}
    if mismatch:
        result['savedSummaryDiscrepancy'] = mismatch
    BATCHES[label] = result
    return result


def jvm(label: str, expected: tuple[int, int, int], review: str, archive: str) -> dict:
    summary_path = LOG / (label + '-junit/summary.json')
    data = load(summary_path)
    assert (data['tests'], data['failures'], data['errors']) == expected
    meta = load(LOG / (label + '.json'))
    assert meta['cwd'] == data['sourceWorkspace']
    raw_log = text(LOG / (label + '.log'))
    assert bool(meta['exitCode']) == bool(data['failures'] or data['errors'])
    total = Counter()
    for suite in data['suites']:
        xml_path = ROOT / suite['xml']
        root = ET.fromstring(text(xml_path))
        assert (int(root.attrib['tests']), int(root.attrib['failures']), int(root.attrib['errors'])) == (suite['tests'], suite['failures'], suite['errors'])
        assert int(root.attrib.get('skipped', '0')) == 0
        xml_cases = root.findall('testcase')
        assert len(xml_cases) == len(suite['cases']) == suite['tests']
        assert [(case.attrib['name'], case.find('failure') is not None or case.find('error') is not None) for case in xml_cases] == [(case['name'], case['failed']) for case in suite['cases']]
        for key in ('tests', 'failures', 'errors'):
            total[key] += suite[key]
    assert tuple(total[key] for key in ('tests', 'failures', 'errors')) == expected
    BATCHES[label] = {'label': label, 'kind': 'jvm', 'selectedCount': data['tests'], 'reportedCount': data['tests'], 'completeRun': True,
                      'passedCount': data['tests'] - data['failures'] - data['errors'], 'failureCount': data['failures'], 'errorCount': data['errors'],
                      'sourceWorkspace': data['sourceWorkspace'], 'productionSourceArchive': archive, 'review': review,
                      'evidence': [rel(summary_path), rel(LOG / (label + '.json')), rel(LOG / (label + '.log'))] + [suite['xml'] for suite in data['suites']]}
    return data


def token(finding: str) -> str:
    return finding.replace('-', '').lower()


def matches(case: dict, finding: str) -> bool:
    name = case.get('test', case.get('name', '')).lower().replace(' ', '')
    value = token(finding)
    return name.startswith(value) or name.startswith('control' + value)


def update_model() -> tuple[dict, dict]:
    path = DOC / 'matrix.json'
    model = json.loads(path.read_text(encoding='utf-8'))
    before = deepcopy(model)
    items = {item['id']: item for item in model['findings']}
    findings = load(ROOT / 'docs/code-review-2026-12-07/findings.json')['findings']
    assert len(items) == len(model['findings']) == 94
    assert list(items) == [item['id'] for item in findings]
    for item in findings:
        assert all(items[item['id']][key] == value for key, value in item.items()), item['id']

    def limit(finding: str, detail: str) -> None:
        append_once(items[finding]['limits'], detail)

    def set_fields(finding: str, **fields) -> None:
        item = items[finding]
        changes = {key: {'before': item.get(key), 'after': value} for key, value in fields.items() if item.get(key) != value}
        if changes:
            append_once(item.setdefault('reviewHistory', []), {'review': REVIEW, 'changes': changes})
            item.update(fields)

    def append_field(finding: str, field: str, detail: str) -> None:
        old = items[finding].get(field)
        if not old or detail not in old:
            set_fields(finding, **{field: (old + '\n' if old else '') + detail})

    def attach_device(finding: str, batch: dict, role: str, selected=None, review: str | None = None) -> None:
        selected = selected if selected is not None else [case for case in batch['cases'] if matches(case, finding)]
        assert selected, (finding, batch['label'])
        item = items[finding]
        for evidence in batch['evidence']:
            append_once(item['deviceEvidence'], evidence)
        record = {key: value for key, value in batch.items() if key not in ('kind', 'evidence', 'cases', 'caseClassifications', 'passedCount')}
        record['role'] = role
        record['cases'] = [{'class': case['class'], 'method': case['test'], 'passed': case['passed'], 'classification': case['classification'], 'failure': case['failure']} for case in selected]
        if review:
            record['review'] = review
        upsert(item.setdefault('deviceRuns', []), record, ('label', 'role'))

    def attach_jvm(finding: str, data: dict, suffix: str, role: str, prefix: str | None = None, review: str = '') -> None:
        suite = next(suite for suite in data['suites'] if suite['suite'].endswith(suffix))
        selected = [case for case in suite['cases'] if prefix is None or case['name'].lower().startswith(prefix.lower())]
        assert selected, (finding, suffix, prefix)
        item = items[finding]
        batch = BATCHES[data['label']]
        for evidence in batch['evidence'][:3] + [suite['xml']]:
            append_once(item['automatedEvidence'], evidence)
        record = {'label': data['label'], 'suite': suite['suite'], 'role': role, 'cases': selected,
                  'review': review or batch['review'], 'sourceWorkspace': data['sourceWorkspace'], 'productionSourceArchive': batch['productionSourceArchive']}
        upsert(item.setdefault('automatedRuns', []), record, ('label', 'suite', 'role'))

    for name in ('round5-complete-artifacts.json', 'round5-compatible-old-graph-artifacts.json', 'round5-dav-diagnostic-artifacts.json', 'round6-compatible-provider-playback-artifacts.json'):
        verify_artifact(name)
    for name in ('round4-jvm-workspace.json', 'r5f-workspace.json', 'round5-scn09-valid-track-fixture-04-test-overlay.json', 'round5-ol09-manual-clock-old-05-test-overlay.json', 'round5-ol09-search-dispatch-fixed-05-test-overlay.json'):
        load(BASE / name)

    fixed = device('device-round5-fixed-online-data-cover-01', FIXED_APP, FIXED_TEST, (51, 51, 48),
                   '完整51方法48PASS/3FAIL：旧OL10单参合同差异1；configured DAV取消业务红2。不是整批全绿。',
                   contracts=('ol10SecondHlsSessionKeepsItsCrossDomainHeaders',))
    for finding, description in {
        'OL-01': '普通流与手动下载均用scheme/host/effective-port同源校验；userinfo伪装外域拒绝Bearer，同源保留。',
        'OL-02': '点段安全编码及canonical根/源/书包含关系校验。',
        'OL-03': '忽略Range的200按position精确丢弃、length裁剪；正确206不重复偏移。',
        'OL-04': '目录提交按最新状态合并位置；旧章移除时保留新提交且仍存活的章。',
        'OL-05': '恢复使catalog会话同步到新的持久状态。',
        'OL-06': '扩展持久任务恢复不再依赖在线服务器开关。',
        'OL-07': '移架清理缓存并使旧缓存请求失效。',
        'OL-08': '手动缓存声明将预取章提升为受保护归属。',
        'OL-09': '预取链每章与间隔后重查开关及计费条件。',
        'OL-11': '取消头/体阻塞下载时取消实际Call并释放手动下载槽。',
        'OL-12': '备份强制持久化节流窗口内最后位置。',
        'SET-01': 'Coil缓存键包含源尺寸和裁剪四坐标。',
        'DATA-01': '56→57显式转存旧状态，并支持完整file/SAF身份事务认领。',
        'DATA-03': '通用DataStore损坏或未知枚举回退可继续写入的默认值。',
        'DATA-04': '生产迁移Set注册32路径，34补占位符，35→36改有效SELECT查询。',
        'DATA-05': '仅使用成功恢复的显式book映射恢复书签；空成功集合不扩大恢复范围。',
        'DATA-06': '书库持续观察包含章节变化，提交仅章节修改也重新发射。',
        'DATA-07': '书签去重、查询、备份和恢复包含book归属。',
    }.items():
        selected = [case for case in fixed['cases'] if matches(case, finding)]
        assert selected and all(case['passed'] for case in selected), finding
        attach_device(finding, fixed, 'reviewed_fixed_component_replay')
        set_fields(finding, status=FIXED, fix=description)
        append_field(finding, 'regression', f'Round5 MuMu实装app {FIXED_APP} / test {FIXED_TEST}；本项列出的{len(selected)}方法全部PASS。20条data方法是迁移4＋repo9＋实时时钟1＋新增CLAIM6，不等于20个finding或20个旧app红→绿。')
    attach_device('WD-T01', fixed, 'reviewed_fixed_component_replay')
    # DATA-02's repository oracle does not exercise the still-unregressed scanner caller.
    attach_device('DATA-02', fixed, 'reviewed_fixed_repository_replay_scanner_followup_pending')
    set_fields('DATA-02', status='fixed_repository_device_regression_scanner_regression_pending', fix='repo原子update/getOrPut及活动状态合并已在629 app组件回归；scanner调用链后续修复已READY，尚未构建/执行。', regression='629 app的真实Room+DAO写屏障活动状态用例PASS；旧冻结scanner调用链仍有独立JVM红，不能据repo绿关闭整个扫描覆盖竞态。')
    limit('DATA-01', '新增CLAIM6只在具备新API的629 app验证合同；没有拿不兼容旧app的NoSuchMethod当业务红。包括真实WAV保存位置播放、完整SAF身份、已有target不覆盖、歧义拒绝及失败事务回滚；尚不覆盖所有真实设备卷/提供器。')
    limit('DATA-04', 'Round5新仪器重新编译生产Metro迁移Set并通过32/34实际Room全链；旧round4仪器Set快照失败仍保留，不能混称同仪器红→绿。')
    limit('DATA-02', 'scanner-repair/SCN04后续生产快照不属于629 APK；当前只有repository设备绿，scanner真实并发回归待新固定点。')
    limit('OL-07', '本次active metered prompt/jobs清理PASS；旧app对应方法停5秒前置，仍无该子场景旧业务红。不是阻塞socket或真实Android计费属性切换。')
    limit('OL-09', '设备metered为注入的网络checker，未更改/验证Android真实计费状态。')
    attach_device('OL-10', fixed, 'reviewed_legacy_no_context_contract_mismatch')
    ctx = [case for case in fixed['cases'] if case['class'].endswith('OnlineHlsContextRegressionDeviceTest')]
    assert len(ctx) == 3 and all(case['passed'] for case in ctx)
    attach_device('OL-10', fixed, 'reviewed_new_chapter_context_contract', ctx)
    set_fields('OL-10', status='fixed_context_device_regression_legacy_contract_and_full_chain_pending', fix='取头接口增加canonical chapter上下文并绑定HLS会话；legacy单参遇跨域歧义保守返回空，禁止借用最后会话Cookie。', regression='显式chapter上下文设备3/3PASS；旧单参第二会话断言仍actual={}，按合同迁移保留失败。真实Media3解码/CDN全链待跑。')
    removal = [case for case in fixed['cases'] if case['class'].endswith('BookshelfSearchRemovalRegressionDeviceTest')]
    attach_device('BSH-04', fixed, 'reviewed_same_store_coordinator_device_regression', removal)
    set_fields('BSH-04', status=FIXED, fix='正式OnlineShelfRemoval协调器联合移架与ShelfFolderImporter成员清理；真实按钮绑定原同实例collections、稳定BookId和原JSON。', regression='629 app新独立协调器接线2/2PASS，移架及重加主书架，旁书成员对照也成立；原未绑定coordinator的归档测试合同与旧红保留。')
    attach_device('PB-08', fixed, 'reviewed_configured_dav_cancellation_business_failure')
    append_field('PB-08', 'regression', '629 app新增configured DAV两方法均业务红：body取消抛Unbalanced enter/exit；headers鉴权已成立且cancel已返回，1500ms gate未开时worker仍未停止。普通阻塞writer JVM绿不覆盖此真实transport失败。')

    startup = device('device-round5-baseline-service-scanner-data-01', OLD_APP, FIXED_TEST, (None, 0, 0),
                     '新DI图搭旧app时Application启动缺OnlineShelfRemovalProvider；零方法执行，不能计业务红。', complete=False, summary_optional=True)
    # No terminal method exists for this infrastructure-only startup run.
    for finding in ('SHUI-01', 'SHUI-04', 'SV-01', 'SV-02', 'SV-03', 'SV-04', 'DATA-06', 'SCN-03', 'SCN-05'):
        for evidence in startup['evidence']:
            append_once(items[finding]['deviceEvidence'], evidence)
    service_fixture_names = (
        'SV01_successfulControlledShakeUnregistersTheRealSensorListener', 'controlSV01_timeoutUnregistersTheRealSensorListener',
        'controlSV01_repeatedCancellationUnregistersTheRealSensorListener', 'SV01_threeSuccessfulDetectionsDoNotAccumulateRealSensorRegistrations',
        'fixtureExposesOpaqueIdsAndRealReadableAudio', 'fixtureCanGrantAndRevokeOnlyTheValidationTree',
        'SCN03_metadataRecoveryRetriesTheSameAdapter', 'SCN03_providerMetadataFailureRemainsObservable',
        'SCN03_providerChildFailureRemainsObservable', 'SCN05_nestedProviderFailureCannotLookLikeACompleteWalk',
    )
    service = device('device-round5-baseline-service-scanner-data-02', OLD_APP, COMPAT_TEST, (26, 26, 7),
                     '26方法7PASS/19FAIL：9业务红＋10前置阻断。Footer Failures25为失败事件，Scanner的Before/After重复报错不等于25个失败方法。', fixtures=service_fixture_names)
    assert Counter(case['classification'] for case in service['cases'])['business_failure'] == 9
    for finding, detail in {
        'SHUI-01': '延迟持久true/false已加载到flag后，同一真实ExoPlayer仍保留首次offload配置；双目标红，已加载true和默认false两控制PASS。不是硬件卸载或功耗测量。',
        'SV-02': '同一真实initializer及SleepTimerImpl/文件DataStore在进程换区后双向误启用；目标2红，关闭开关/同日/同夜3控制PASS。',
        'SV-03': '真实loopback主源成功空响应后仍发布镜像withdrawn公告；主源失败使用镜像健康控制PASS。',
        'SV-04': '已发现9.9.9后，同日重建组件仅保留节流导致版本/文案null；dismiss后设置入口控制PASS。',
        'DATA-06': '实时时钟初始42000已发射、DAO50000已提交，5秒无chapter-only事件；同collector经真实content更新立即收到50000健康控制成立后才失败。',
        'SHUI-04': '真实normalizer丢“古”、公开comparator将不同标题比较为0，再次设备双红。',
    }.items():
        attach_device(finding, service, 'reviewed_old_app_component_baseline')
        append_field(finding, 'baselineReproduction', detail)
        if finding not in {'DATA-06'}:
            set_fields(finding, status=DEVICE_RED)
    attach_device('SV-01', service, 'reviewed_hidden_api_precondition_blocked')
    for finding in ('SCN-03', 'SCN-05'):
        selected = [case for case in service['cases'] if matches(case, finding) or case['test'].startswith('fixture')]
        attach_device(finding, service, 'reviewed_provider_bootstrap_blocked', selected)
        limit(finding, 'Round5兼容仪器六方法停bootstrap resultCode=0（Before及After），不是业务红；后续pure-Java控制面另轮成功，旧失败不能追改为通过。')
    sv = device('device-round5-baseline-sv01-hidden-api-03', OLD_APP, COMPAT_TEST, (4, 4, 2),
                '同一app/test只加instrumentation --no-hidden-api-checks；实际SensorManager注册2业务红/2健康PASS，不更改全局hidden API设置。')
    attach_device('SV-01', sv, 'reviewed_old_app_hidden_api_enabled_baseline')
    set_fields('SV-01', status=DEVICE_RED, baselineReproduction='成功摇晃回调后真实监听注册仍1；连续3次成功累计[1,2,3]而非[0,0,0]；超时和反复取消2控制PASS。受控回调，不声称物理摇晃或耗电。')

    shelf = device('device-round5-baseline-bookshelf-add-extension-01', OLD_APP, COMPAT_TEST, (14, 9, 2),
                   '选择14仅9终态：6业务红/2PASS/1夹具崩溃；BSH02冲突例getFilesDir失败后进程崩溃，后续2BSH02控制与3SHUI02未报告。旧summary complete=true错误，原文件保留。',
                   fixtures=('bsh02DestinationConflictKeepsRoomServerAndBothFolderMemberships',), complete=False)
    for finding, detail in {
        'SET-02': '真实导入已完成，离页GoBack后迟到Default仍SetRoot、Onboarding仍GoTo；2业务红。',
        'BSH-01': '真实Room往返后未知后章误分类FINISHED、后续未知章0位误分类NOT_STARTED，均应CURRENT；已知时长三分类控制PASS。',
        'BSH-03': '磁盘备份恢复真实可见B/A排序变A/B；默认folder顺序/成员往返控制PASS。',
        'BSH-02': '真实Room已迁移新URL，但原ShelfCollectionsStore bookFolders仍旧URL键，稳定folder成员未随迁；首方法业务红。',
    }.items():
        attach_device(finding, shelf, 'reviewed_old_app_partial_run', review=detail + ' 运行完整性以14选择/9报告及Process crashed原文为准。')
        set_fields(finding, status=DEVICE_RED)
        append_field(finding, 'baselineReproduction', detail)
    limit('BSH-02', '本批第二方法为Application.getFilesDir目录创建夹具崩溃，不能当冲突回滚业务红；另外两个控制未报告。BSH02两阶段Room/Shelf新修复不属于629 APK，READY待构建/回归。')
    for evidence in shelf['evidence']:
        append_once(items['SHUI-02']['deviceEvidence'], evidence)
    limit('SHUI-02', 'bookshelf-add-extension选择14后第9方法崩溃，SHUI02三方法未报告；不能计为该批失败或通过。')
    warning = device('device-round5-baseline-extension-warning-02', OLD_APP, COMPAT_TEST, (3, 3, 1),
                     '中文真实卸载及后续新章解析后文案1业务红；英文5秒精确文本显示前置失败；安装/QuickJs解析控制PASS。',
                     fixtures=('SHUI02_englishConfirmationWarnsThatRetainedShelfDoesNotGuaranteeOnlineResolution',))
    attach_device('SHUI-02', warning, 'reviewed_old_app_uninstall_warning_baseline')
    set_fields('SHUI-02', status=DEVICE_RED, baselineReproduction='中文真实卸载保留书架与12000ms进度，fresh c2解析失败“源不存在或已停用”，确认文案仍保证“在删除前仍可播放”；英文仅精确显示等待5秒失败，未确认英文业务红。')
    limit('SHUI-02', '英文显示前置修正及中英文文案修复已READY，after NOT_RUN；不得把中文结果外推英文。')

    playback = device('device-round5-baseline-playback-ui-01', OLD_APP, COMPAT_TEST, (8, 8, 1),
                      '完整8方法7业务红/1确认按钮控制PASS；PB03/04/06已修设施后越过前置，原先设施失败保留。')
    for finding, detail in {
        'PB-03': '真实catalog和持久章节ADC前置成立后，已加载MediaSession仍ABC；等长目录替换未更新队列。',
        'PB-04': 'Main线程读取可播放browser目标并提交后，新独立observer仍看到旧book；不是controller自身optimistic timeline。',
        'PB-06': '首次真实bind不存在服务失败后，同一个生产PlayerController不再重建连接，bindAttempts=1。',
        'PUI-01': '真实slider同指针跨章：A57033ms，B初始55ms，松手后B跳12836ms；旧手势误seek下一章。',
        'PUI-06': '真实IME Done已保存却未关添加对话框；随后确认导致2行；确认按钮健康关闭控制PASS。',
        'PUI-07': '真实生产屏与controller已显示12秒、实验关闭时快书签仍保存10秒。',
    }.items():
        attach_device(finding, playback, 'reviewed_old_app_playback_or_ui_baseline')
        set_fields(finding, status=DEVICE_RED)
        append_field(finding, 'baselineReproduction', detail)
    widgets = device('device-round5-baseline-widget-01', OLD_APP, COMPAT_TEST, (10, 10, 5),
                     '10方法5控制PASS/4业务红/1系统protected广播权限阻断；PUI05不是实际系统杀进程证据。',
                     fixtures=('pui05_optionsBroadcastOwnsRenderingUntilSubmitted',))
    for finding, detail in {
        'PUI-03': '真实regular及compact RemoteViews同view apply/reapply后播放控件仍GONE8而非VISIBLE0；两个首次apply控制PASS。',
        'PUI-04': '真实暂停同章seek已Room持久化并发射300000，widget未渲染50%；换章及播放态变化控制PASS。',
        'PUI-05': '真实ordered APPWIDGET_UPDATE在render gate仍阻塞时先完成，最终更新控制PASS；OPTIONS受系统protected权限拒绝，未到业务。',
    }.items():
        selected = [case for case in widgets['cases'] if matches(case, finding)]
        if finding == 'PUI-03':
            selected += [case for case in widgets['cases'] if case['test'].startswith('control_present')]
        elif finding == 'PUI-04':
            selected += [case for case in widgets['cases'] if case['test'] in {'control_pausedChapterChangeRefreshesRenderedProgress', 'control_playStateChangeRefreshesRenderedProgress'}]
        else:
            selected += [case for case in widgets['cases'] if case['test'] == 'control_updateBroadcastEventuallyRenders']
        attach_device(finding, widgets, 'reviewed_old_app_widget_component_baseline', selected)
        set_fields(finding, status=DEVICE_RED)
        append_field(finding, 'baselineReproduction', detail)
    limit('PUI-05', '设备APPWIDGET_UPDATE_OPTIONS发出前即SecurityException，不能当OPTIONS业务红；UPDATE有效受控生命周期红不证明Android真实冷进程已被系统杀。')

    # The independent watchdog records APK hashes in separate command outputs.
    active_dir = BASE / 'device-round5-baseline-active-teardown-01'
    active_meta = load(active_dir / 'run.json')
    active_raw = text(active_dir / 'instrumentation.txt')
    active_cases, active_facts = parse_device(active_raw)
    assert len(active_cases) == 1 and not active_cases[0]['passed'] and 'PB01 prerequisite:' in active_cases[0]['failure']
    assert not active_meta['watchdogTriggered'] and not active_meta['runnerReportedPass']
    assert text(active_dir / 'app-installed-sha256.txt').split()[0] == OLD_APP
    assert text(active_dir / 'test-installed-sha256.txt').split()[0] == COMPAT_TEST
    active_cases[0]['classification'] = 'fixture_precondition_failed'
    active = {'label': active_dir.name, 'kind': 'device', **active_facts, 'passedCount': 0,
              'caseClassifications': {'fixture_precondition_failed': 1}, 'installedArtifactSha256': {'app': OLD_APP, 'androidTest': COMPAT_TEST},
              'review': '完整行稳定前置失败：chapter/position相同，但lastPlayedAt在800ms内37.122→37.132；尚未触发销毁四联，watchdog未触发。',
              'evidence': [rel(active_dir / name) for name in ('run.json', 'instrumentation.txt', 'app-installed-sha256.txt', 'test-installed-sha256.txt')], 'cases': active_cases}
    BATCHES[active['label']] = active
    attach_device('PB-01', active, 'reviewed_active_media_teardown_precondition_failed')
    limit('PB-01', active['review'] + ' 保留原0.583秒设备PASS与受控JVM机制红；不能据本次前置红称Room完成死锁已实机确认。稳定等待夹具修正READY待重放；release仍冻结。')

    diag = device('device-round5-fixed-dav-cancel-stack-02', FIXED_APP, DIAG_TEST, (2, 2, 0),
                  '629 app只换诊断instrument：body原业务红再次出现；headers在resolver configured branch非空前置失败。原51批headers有效红保留。',
                  fixtures=('pb08ConfiguredDavCancellationStopsBlockedHeaders',), summary_optional=True)
    attach_device('PB-08', diag, 'reviewed_same_app_diagnostic_not_fixed_replay')
    stack = LOG / 'round5-dav-cancel-cause-stack-01.txt'
    stack_text = text(stack)
    assert all(value in stack_text for value in ('AsyncTimeout.enter', 'FixedLengthSource.close', 'skipAll', 'WebDavDataSource.close', 'PrefetchDataSource.cancel'))
    append_once(items['PB-08']['deviceEvidence'], rel(stack))
    limit('PB-08', '诊断close线程真实栈：Prefetch.cancel→WebDavDataSource.close177→FixedLengthSource.close→discard/skipAll→socket read→AsyncTimeout.enter重入；并非完整worker栈。transport后续active Call.cancel/专属cancel修复READY，尚无本固定点编译/回归，不归给629 app。')

    # This follow-up was delegated while the round-five ledger review was in progress.
    provider = device('device-round6-baseline-real-provider-scanner-delete-01', OLD_APP, PROVIDER_TEST, (8, 8, 3),
                      'pure-Java provider/bootstrap健康：opaque WAV与grant/revoke控制2PASS；SCN03三业务红、SCN05一业务红；真实删除健康控制PASS，慢SAF Main栈一业务红。', summary_optional=True)
    for finding, detail in {
        'SCN-03': '真实provider健康2控制已过；metadata异常被吞为false、children异常变空、同adapter恢复后不再查询，3业务红。',
        'SCN-05': '完整健康授权后CD2 query真实故障，walk只读CD1仍没有可观察error；嵌套walk业务红。',
        'BSH-06': '先健康真实删除PASS，再慢SAF删除；350ms Main heartbeat未执行，真实栈DeleteBookViewModel149→SingleDocumentFile.delete→Binder；删除/Room停用/成员清理全部断言已过后在124行失败。有限受控延迟，不声称实际ANR。',
    }.items():
        selected = [case for case in provider['cases'] if matches(case, finding)]
        if finding.startswith('SCN'):
            selected += [case for case in provider['cases'] if case['test'].startswith('fixture')]
        attach_device(finding, provider, 'reviewed_old_app_real_provider_baseline', selected)
        set_fields(finding, status=DEVICE_RED)
        append_field(finding, 'baselineReproduction', detail)
    for finding in ('SCN-03', 'SCN-05', 'BSH-06'):
        set_fields(finding, deviceFixtureStatus='旧授权/控制面前置失败保留；round6 pure-Java provider已成功bootstrap并取得独立有效设备业务红，修后待同例回归。')

    old_archive = '.device-validation/review-fixes-20261207/round4-complete-source.zip'
    fixed_archive = '.device-validation/review-fixes-20261207/round5-complete-source.zip'
    old09 = jvm('round5-ol09-manual-clock-old-05', (2, 2, 0), '同一显式手动时钟先旧生产：首请求/间隔前置成立后，关闭或转metered仍stored=2而非1；2业务红。', old_archive)
    attach_jvm('OL-09', old09, 'OnlineCacheLifecycleRegressionTest', 'reviewed_old_production_manual_clock_baseline')
    new06 = jvm('round5-fixed-ol09-manual-search-unconfined-06', (13, 0, 0), '冻结629来源生产不变；仅测试手动时钟与VM dispatcher修正后定向13/13PASS（OL09两条＋BSH11），不是首批71整批重跑。', fixed_archive)
    attach_jvm('OL-09', new06, 'OnlineCacheLifecycleRegressionTest', 'reviewed_fixed_manual_clock_regression')
    old07 = jvm('round5-old-search-unconfined-07', (8, 7, 0), '旧兼容8例只改同一dispatcher：7条均命中原业务oracle，无timeout；同标题不同ID控制PASS。新coordinator/API未混入旧生产。', old_archive)
    for finding in ('BSH-04', 'BSH-05', 'BSH-07'):
        attach_jvm(finding, old07, 'OnlineSearchRegressionTest', 'reviewed_old_production_dispatcher_corrected_baseline', prefix=token(finding))
        attach_jvm(finding, new06, 'OnlineSearchRegressionTest', 'reviewed_fixed_search_regression', prefix=token(finding))
    for finding in ('BSH-05', 'BSH-07'):
        set_fields(finding, status=HOST_FIXED)
        append_field(finding, 'regression', '冻结629来源生产的06轮新BSH11方法全PASS；旧兼容8例07轮仍7业务红/1控制PASS。修复版设备场景待执行，不能用JVM绿代替MuMu。')
    scn09 = jvm('round5-isolated-scn09-valid-track-baseline-04', (2, 1, 0), '合法MP4无chpl回退、108章健康控制PASS；仅tkhd/chap ID2→7，表与数据不变后marks=[]，原业务oracle失败。旧坏样本前置失败保留。', old_archive)
    attach_jvm('SCN-09', scn09, 'Mp4RegressionTest', 'reviewed_valid_track_id_baseline')
    set_fields('SCN-09', status='reproduced_host_component_device_or_fixed_regression_pending', baselineReproduction='合法rechunked MP4原108章健康控制通过；轨道ID2→7后表保持一致但真实ChapterTrackProcessor返回[]，JVM业务红。')
    limit('SCN-09', '此前样本108章断言实际1章的失败只属夹具；本轮04新样本两方法1健康PASS/1目标红不覆盖设备媒体解析。SCN09生产修复READY待构建/回归。')

    first = jvm('round5-frozen-fixed-core-data-review-search-01', (71, 5, 0), '冻结629来源首批71方法66PASS/5FAIL；online39/40、playback11/11、data5/5、SHUI03语义4/4、BSH7/11。OL09手动时钟与BSH dispatcher修正后的定向结果另记06，不擦除首批失败。', fixed_archive)
    for finding, suffix, prefix in (
        ('PB-02', 'PlaybackSessionRegressionTest', 'PB02'), ('PB-02', 'OnlineHlsFactoryContextRegressionTest', 'PB02'),
        ('PB-05', 'PlaybackVoicePlayerRegressionTest', 'PB05'), ('PB-07', 'PlaybackVoicePlayerRegressionTest', 'PB07'),
        ('PB-08', 'PlaybackPrefetchRegressionTest', None), ('PB-09', 'PlaybackSessionRegressionTest', 'PB09'),
        ('OL-10', 'OnlineHlsFactoryContextRegressionTest', 'OL10'), ('OL-12', 'OnlinePositionFlushRegressionTest', None),
        ('DATA-01', 'LegacyStateUpgradeRegressionTest', None), ('DATA-04', 'HistoricalMigrationPathRegressionTest', None),
        ('SHUI-03', 'AskForReviewDialogSemanticsTest', None),
    ):
        attach_jvm(finding, first, suffix, 'reviewed_frozen_fixed_host_regression', prefix)
    for finding in ('PB-02', 'PB-05', 'PB-07', 'PB-09', 'SHUI-03'):
        set_fields(finding, status=HOST_FIXED)
        append_field(finding, 'regression', '首批r5f已归档XML中本项聚焦宿主方法均PASS；只代表629来源冻结生产，设备相同场景及完整流程待执行。')
    limit('PB-08', '首批r5f关闭及切书阻塞writer两宿主方法PASS，但629 app configured DAV新增头/体仍有效业务红；不能据JVM绿关闭本项。')
    for finding in ('OL-09', 'BSH-04', 'BSH-05', 'BSH-07'):
        suffix = 'OnlineCacheLifecycleRegressionTest' if finding == 'OL-09' else 'OnlineSearchRegressionTest'
        attach_jvm(finding, first, suffix, 'reviewed_first_fixed_run_before_fixture_dispatch_correction', token(finding))
    # Existing reviewed JVM round5 entries remain untouched; attach only missing follow-up evidence.
    migration03 = jvm('round5-isolated-data-migration-baseline-03', (5, 4, 0), '四Windows磁盘夹具已能建库进入旧迁移：51/56丢状态2红，32/34卡35→36裸tableBooks2红；32生产Set控制PASS。原CANTOPEN失败不改写。', old_archive)
    attach_jvm('DATA-01', migration03, 'LegacyStateUpgradeRegressionTest', 'reviewed_disk_fixture_corrected_old_migration_baseline')
    attach_jvm('DATA-04', migration03, 'HistoricalMigrationPathRegressionTest', 'reviewed_disk_fixture_corrected_old_migration_baseline')
    for finding in ('DATA-01', 'DATA-04'):
        limit(finding, '旧Windows SQLiteCantOpenDatabaseException仍保留设施分类；round5短UUID及显式父目录后实际进入旧迁移业务红，同五宿主修复回归PASS。不是把CANTOPEN本身当红→绿。')

    for name in ('round5-baseline-before-fixed-device-evidence.json', 'round5-fixed51-before-diagnostic-device-evidence.json'):
        info = load(BASE / name)
        archive = ROOT / info['archive']
        assert info['package'] == 'app.timbre.audiobook.validation' and info['exitCode'] == 0
        assert input_hash(archive, 'synthetic_device_evidence_archive') == info['sha256']
        assert archive.stat().st_size == info['bytes']
        with tarfile.open(archive) as stream:
            entries = stream.getmembers()
        assert len(entries) == len(info['entries'])
        assert all(entry.name.startswith(('files/audit-evidence', 'files/validation-evidence')) for entry in entries)

    # READY means source delivery, not a successful build or execution of that source snapshot.
    ready_groups = {
        'scanner': (['SCN-' + f'{number:02}' for number in range(1, 13)] + ['SET-03'], 'parts/scanner-plan.md', 'SCN01–12/SET03修复源码READY/FREEZE；不属于629 APK，尚未构建或修后执行。'),
        'shelf-state': (['SET-02', 'BSH-01', 'BSH-03'], 'parts/bookshelf-state-plan.md', 'round5-complete归档后的四个feature生产修复READY；新旧设备业务红成立，但本固定点尚未编译/回归。'),
        'bsh02': (['BSH-02'], 'parts/data-bsh02-fixedpoint.md', 'Room提交→Shelf迁移两阶段修复READY，包含overlap guard及幂等重试；不属于629 APK，尚未编译/回归。'),
        'shared-services': (['SHUI-01', 'SV-01', 'SV-02', 'SV-03', 'SV-04'], 'parts/shared-services-plan.md', '有效旧设备红后共享服务修复READY；本固定点未编译/未回归，不把新AvailableUpdateStore等归给629 APK。'),
        'shared-extension': (['SHUI-02'], 'parts/shared-extension-result.md', '中英文文案及英文显示夹具READY；英文旧业务红未确认，修后NOT_RUN。'),
        'playback-ui': (['PB-03', 'PB-04', 'PB-06', 'PUI-01', 'PUI-02', 'PUI-06', 'PUI-07'], 'parts/playback-plan.md', 'PB03/04/06与PUI后续修复READY；629后的当前WIP不在已归档设备app中，尚待统一构建及同oracle回归。'),
        'transport': (['PB-08'], 'parts/webdav-configured-cancellation-fixedpoint.md', 'configured DAV activeCall取消/专属cancel及配置等待夹具READY；本修复尚未构建/回归，629诊断仍红。'),
    }
    for group, (ids, plan, detail) in ready_groups.items():
        plan_path = DOC / plan
        input_hash(plan_path, 'owner_source_delivery_plan')
        for finding in ids:
            items[finding]['fixReadiness'] = {'status': 'READY_PENDING_BUILD_AND_REGRESSION', 'review': REVIEW, 'plan': rel(plan_path), 'detail': detail}
    # Widget and WebDAV UI source delivery has no new green device evidence in this review.
    for finding in ('PUI-03', 'PUI-04', 'PUI-05', 'WEBDAV-UI-01', 'WEBDAV-UI-02', 'WEBDAV-UI-03', 'WEBDAV-UI-04', 'WEBDAV-UI-05', 'WEBDAV-UI-06', 'WEBDAV-UI-07', 'WEBDAV-UI-08'):
        limit(finding, '本次总台账未核到该项修复后设备绿色证据；源码交付/编译/宿主结果与设备回归分别登记，不归给629 APK未运行的范围。')

    # Every prior run/evidence remains. Never silently replace an already-reviewed baseline.
    before_items = {item['id']: item for item in before['findings']}
    for finding, old in before_items.items():
        now = items[finding]
        for field in ('deviceEvidence', 'automatedEvidence', 'limits'):
            assert all(value in now[field] for value in old[field]), (finding, field)
        for field in ('deviceRuns', 'automatedRuns'):
            for run in old.get(field, []):
                assert run in now.get(field, []), (finding, field, run.get('label'))
    for batch in BATCHES.values():
        record = {key: value for key, value in batch.items() if key != 'cases'}
        upsert(model.setdefault('reviewedEvidenceBatches', []), record, ('label',))
    counts = dict(sorted(Counter(item['status'] for item in model['findings']).items()))
    model['ledgerReview'] = {'review': REVIEW, 'evidenceCutoffUtc': CUTOFF, 'findings': 94, 'statusCounts': counts,
                             'completionClaim': False, 'evidenceIndex': 'docs/validation-2026-12-07/evidence-index-round5.md',
                             'notes': ['状态为组件层级及待补验证范围，不能按case数量换算已修finding数量。', '原summary误标完整时以raw numtests/终态/崩溃标记为准，证据文件本身保持不变。', '629 app后生产WIP及READY固定点不自动获得已测归属。']}
    assert list(items) == [item['id'] for item in before['findings']]
    return model, before


STATUS_LABELS = {
    FIXED: '设备组件回归已过，额外检查待补',
    HOST_FIXED: '宿主组件回归已过，设备/完整链待补',
    DEVICE_RED: '设备业务已复现，修复或回归待补',
    'fixed_array_device_regression_protocol_probe_unconfirmed': '错误数组设备回归已过，分页合同探针未确认',
    'fixed_context_device_regression_legacy_contract_and_full_chain_pending': '新上下文设备回归已过，旧合同与完整链待补',
    'fixed_host_script_regression_passed': '开发脚本host回归已过',
    'fixed_repository_device_regression_scanner_regression_pending': '仓库设备回归已过，scanner调用链待补',
    'reproduced_controlled_host_mechanism_device_confirmation_pending': '受控host机制已复现，设备确认待补',
    'reproduced_host_component_device_or_fixed_regression_pending': '宿主组件已复现，设备或修后回归待补',
    'reproduced_device_ui_fix_in_progress': '设备UI已复现，修复回归待补',
    'pending': '未取得有效动态业务证据',
}


def md_link(path: str, label: str | None = None, line: int | None = None) -> str:
    target = '../../' + path if not path.startswith('docs/validation-2026-12-07/') else path.removeprefix('docs/validation-2026-12-07/')
    if line:
        target += f'#L{line}'
    return f'[{label or Path(path).name}](<{target}>)'


def matrix_md(model: dict) -> str:
    rows = ['# 94项验证矩阵', '', '证据截止：2026-12-07 10:41:40（Asia/Shanghai，含round6真实provider补证）。本表由逐项JSON生成；状态不代表完整应用流程或整项结案。', '',
            f'详见 {md_link("docs/validation-2026-12-07/matrix.json", "原始矩阵")} 与 {md_link("docs/validation-2026-12-07/evidence-index-round5.md", "本轮实核证据索引")}。历史失败和前置阻断均保留。', '', '| 状态 | 项数 |', '|---|---:|']
    for status, count in model['ledgerReview']['statusCounts'].items():
        rows.append(f'| {STATUS_LABELS.get(status, status)} | {count} |')
    rows += ['', '| ID | 级别 | 当前证据状态 | 当前待补 |', '|---|---|---|---|']
    for item in model['findings']:
        state = STATUS_LABELS.get(item['status'], item['status'])
        readiness = item.get('fixReadiness')
        pending = readiness['detail'] if readiness else '相关模块/全量检查及完整应用流程仍待补；具体范围见逐项limits。'
        if item['id'] == 'PB-01':
            pending = '销毁前完整行稳定前置需重放；未取得Android Room提交+Main待恢复四联证据。'
        elif item['id'] == 'BSH-06':
            pending = '慢SAF Main阻塞设备红已确认；修复后健康/慢例回归待跑。'
        elif item['id'] == 'DATA-02':
            pending = 'repo设备绿；后续scanner-repair生产尚未构建/回归。'
        elif item['id'] == 'SHUI-02':
            pending = '中文业务红；英文原显示前置失败；READY修复未跑。'
        rows.append(f'| {md_link("docs/validation-2026-12-07/matrix.json", item["id"])} | {item["severity"]} | {state} | {pending.replace("|", "/")} |')
    return '\n'.join(rows) + '\n'


def index_md(model: dict) -> str:
    rows = ['# Round5原始证据核查索引', '', '本次只整理已归档证据；未运行ADB或Gradle，未读取正式包数据，未更改生产、测试、owner计划或原始证据。包括审阅期间lead补交的round6真实provider基线；证据截止为2026-12-07 10:41:40（Asia/Shanghai）。', '',
            'raw仪器终态、完整性和实际安装APK优先于旧summary标记；JVM结果逐suite核XML与命令元数据，生产来源只认冻结源码归档。已有登记脚本记录的旧JVM批次未重复追加。', '', '| 归档批次 | 报告/选择 | PASS | 实核边界 |', '|---|---:|---:|---|']
    for batch in BATCHES.values():
        evidence = batch['evidence'][0]
        rows.append(f'| {md_link(evidence, batch["label"])} | {batch["reportedCount"]}/{batch["selectedCount"] if batch["selectedCount"] is not None else "未知"} | {batch["passedCount"]} | {batch["review"].replace("|", "/")} |')
    rows += ['', '方法计数不能等同独立finding数。service-scanner-data-02的26方法为7PASS/19FAIL，其中9业务红、10前置阻断；footer的25是失败事件数。bookshelf-add-extension-01仅9/14终态并崩溃，旧summary complete=true保留原样，台账另记false。', '',
             'fixed-online-data-cover的data20PASS＝迁移4＋repo9＋实时时钟1＋新CLAIM6；CLAIM6只有新API合同绿。Online15中14PASS，旧OL10单参1合同差异；新chapter上下文3PASS单列。BSH04原同store协调器2PASS；configured DAV两业务红使51批次只有48PASS。', '',
             '诊断instrument只增加可观测性，629 app未换：body有效红复现，headers新一轮停resolver前置；首轮headers业务红仍保留。内部栈属于取消/close线程，不当作完整worker栈。', '',
             '两份设备tar是验证包合成目录累计归档，不按条目个数增加测试通过数；本脚本只核归档哈希、条目数与目录边界，未对全部累计条目逐项业务复核。', '', '| 实核输入 | 字节 | SHA-256 |', '|---|---:|---|']
    for item in sorted(INPUTS.values(), key=lambda item: item['path']):
        rows.append(f'| {md_link(item["path"])} | {item["bytes"]} | `{item["sha256"]}` |')
    rows += ['', '哈希对本次实际读取/解析/核算的输入求值；源码ZIP/APK/tar只作归属和完整性验证。后续主工作区READY改动不能归入629 APK。重新执行记录器只重建获授权的总台账，不写回任何原始证据。']
    return '\n'.join(rows) + '\n'


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument('--apply', action='store_true')
    parser.add_argument('--check-idempotency', action='store_true')
    args = parser.parse_args()
    model, before = update_model()
    if args.check_idempotency:
        assert not args.apply
        assert model == before, 'Ledger would change: review the diff before applying again.'
        print(json.dumps({'idempotent': True, 'findings': 94, 'reviewedInputs': len(INPUTS), 'reviewedBatches': len(BATCHES)}, ensure_ascii=False, indent=2))
        return
    output = {'review': REVIEW, 'findings': len(model['findings']), 'statuses': model['ledgerReview']['statusCounts'],
              'changedStatuses': [{'id': item['id'], 'from': old['status'], 'to': item['status']} for item, old in zip(model['findings'], before['findings']) if item['status'] != old['status']],
              'findingGroupsByStatus': {status: [item['id'] for item in model['findings'] if item['status'] == status] for status in model['ledgerReview']['statusCounts']},
              'pendingNoValidDynamicEvidence': [item['id'] for item in model['findings'] if item['status'] == 'pending'],
              'reviewedInputs': len(INPUTS), 'reviewedBatches': len(BATCHES)}
    if args.apply:
        (DOC / 'matrix.json').write_text(json.dumps(model, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        (DOC / 'matrix.md').write_text(matrix_md(model), encoding='utf-8')
        (DOC / 'evidence-index-round5.md').write_text(index_md(model), encoding='utf-8')
    print(json.dumps(output, ensure_ascii=False, indent=2))


if __name__ == '__main__':
    main()
