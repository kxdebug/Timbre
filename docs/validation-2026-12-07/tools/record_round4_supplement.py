"""Record reviewed supplementary results without treating fixture failures as defects."""
from collections import Counter
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207'
PATH = ROOT / 'docs/validation-2026-12-07/matrix.json'
model = json.loads(PATH.read_text(encoding='utf-8'))
items = {item['id']: item for item in model['findings']}

def limit(item, text):
    if text not in item['limits']:
        item['limits'].append(text)

def device(finding_id, label, prefix, description):
    summary = BASE / 'logs' / (label + '.summary.json')
    data = json.loads(summary.read_text(encoding='utf-8'))
    assert data['completeRunnerResult']
    cases = [case for case in data['cases'] if case['test'].lower().startswith(prefix.lower())]
    assert cases and any(not case['passed'] for case in cases)
    item = items[finding_id]
    item['status'] = 'reproduced_device_fix_or_regression_pending'
    item['baselineReproduction'] = description
    for suffix in ('.txt', '.json', '.summary.json'):
        value = (BASE / 'logs' / (label + suffix)).relative_to(ROOT).as_posix()
        assert (ROOT / value).is_file()
        if value not in item['deviceEvidence']:
            item['deviceEvidence'].append(value)
    runs = item.setdefault('deviceRuns', [])
    record = {'label': label, 'role': 'original_app_supplementary_baseline', 'cases': [{'class': case['class'], 'method': case['test'], 'passed': case['passed']} for case in cases]}
    runs[:] = [old for old in runs if not (old['label'] == label and old['role'] == record['role'])] + [record]

device('PB-08', 'device-round4-baseline-prefetch-01', 'pb08', '真实默认HTTP delegate预取关闭后，在500ms宽限后的2.5s内缓存3218404→3341284，增长122880 bytes超过64KiB oracle；切书对照通过。')
limit(items['PB-08'], '原loopback未注册WebDAV serversStore，实际默认HTTP delegate慢正文；不证明configured-DAV OkHttp等待响应头取消。新配置DAV fixture需另取真实结果。')
device('BSH-04', 'device-round4-baseline-bookshelf-search-controls-01', 'bsh04', '真实详情移架按钮留下同一collections store中的稳定BookId成员；重新收藏返回旧文件夹；旁书和相同标题不同ID对照未被混用。')
device('BSH-07', 'device-round4-baseline-bookshelf-search-controls-01', 'bsh07', '点击详情c2后，独立且已READY的真实MediaSession仍c1；旧c1 tick还擦除c2选择。')
limit(items['BSH-07'], '原fixture的按钮只连导航lambda，不能作为新增ViewModel/controller handoff接线的通过依据；新增正式接线回归需独立标记。')
device('BSH-05', 'device-round4-baseline-bookshelf-duplicate-key-01', 'bsh05', '真实Compose LazyColumn渲染同身份重复结果时抛IllegalArgumentException：Key "jdr:bsh:searchsameBSH duplicate result" was already used；不同BookId同标题对照另次通过。')
limit(items['BSH-05'], '拼接碰撞与相同身份更新元数据两个额外场景仍需首轮设备执行。')

shui = items['SHUI-03']
shui['status'] = 'reproduced_host_compose_semantics_fix_regression_pending'
shui['baselineReproduction'] = '冻结旧生产的真实Composable/Robolectric语义树4方法：缺1 star及2 stars节点两条目标失败；视觉点击2星提交及拒绝不提交两条健康对照通过。不是Android设备TalkBack实测。'
shui['fix'] = '评分组与RadioButton角色、当前项selected语义、本地化plural标签已修改；视觉填星保持<=；待相同oracle回归。'
for value in (
    '.device-validation/review-fixes-20261207/logs/round4-isolated-core-ui-01-junit/summary.json',
    '.device-validation/review-fixes-20261207/logs/round4-isolated-core-ui-01-junit/features/review/play/testDebugUnitTest/TEST-voice.features.review.AskForReviewDialogSemanticsTest.xml',
):
    assert (ROOT / value).is_file()
    if value not in shui['automatedEvidence']:
        shui['automatedEvidence'].append(value)

pb01 = items['PB-01']
limit(pb01, '原设备pb01ServiceDestructionKeepsRealAndroidMainResponsive 1例PASS、0.583s且外部watchdog未触发；未await实际非空READY媒体，不能据此确认或排除Room提交后的Main恢复死锁。增强活动媒体/独立SQLite用例待执行。')
for value in (
    '.device-validation/review-fixes-20261207/device-round4-baseline-teardown-watchdog-01/run.json',
    '.device-validation/review-fixes-20261207/device-round4-baseline-teardown-watchdog-01/instrumentation.txt',
):
    assert (ROOT / value).is_file()
    if value not in pb01['deviceEvidence']:
        pb01['deviceEvidence'].append(value)
limit(pb01, '原宿主机制红含dispatcher cleanup suppressed失败；仅修收尾后重跑2例1失败。它仍是受控Main队列机制，不是实际Android Room证据；新XML需核查业务与清理栈。')

for item in model['findings']:
    if item['id'] in {'PB-08', 'BSH-04', 'BSH-05', 'BSH-07', 'SET-01', 'SHUI-04'}:
        value = '.device-validation/review-fixes-20261207/round4-all-before-round5-device-evidence.json'
        if value not in item['deviceEvidence']:
            item['deviceEvidence'].append(value)

assert len(items) == 94
PATH.write_text(json.dumps(model, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print(json.dumps({'findings': len(items), 'statuses': dict(Counter(item['status'] for item in model['findings']))}, ensure_ascii=False, indent=2))
