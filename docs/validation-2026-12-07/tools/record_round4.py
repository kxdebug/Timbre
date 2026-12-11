"""Record reviewed round-four results; fixture failures never confirm a finding."""
from collections import Counter
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207/logs'
PATH = ROOT / 'docs/validation-2026-12-07/matrix.json'
model = json.loads(PATH.read_text(encoding='utf-8'))
items = {item['id']: item for item in model['findings']}

def load(label):
    value = json.loads((BASE / (label + '.summary.json')).read_text(encoding='utf-8'))
    assert value['completeRunnerResult']
    return value

def select(summary, finding_id):
    token = finding_id.replace('-', '').upper()
    if finding_id.startswith('WEBDAV-UI-'):
        token = 'UI' + finding_id.rsplit('-', 1)[1]
    return [case for case in summary['cases'] if case['test'].upper().startswith(token)]

def evidence(item, label, cases, role):
    for suffix in ('.txt', '.summary.json', '.json'):
        name = (BASE / (label + suffix)).relative_to(ROOT).as_posix()
        if name not in item['deviceEvidence']:
            item['deviceEvidence'].append(name)
    runs = item.setdefault('deviceRuns', [])
    record = {'label': label, 'role': role, 'cases': [{'class': case['class'], 'method': case['test'], 'passed': case['passed']} for case in cases]}
    runs[:] = [old for old in runs if not (old['label'] == label and old['role'] == role)] + [record]

def limit(item, text):
    if text not in item['limits']:
        item['limits'].append(text)

fixed_label = 'device-round4-fixed-existing-components-01'
fixed = load(fixed_label)
assert len(fixed['cases']) == 50 and Counter(case['passed'] for case in fixed['cases']) == {True: 45, False: 5}
fixes = {
 'APP-01': '仅首次Activity创建执行快捷方式自动播放，savedInstanceState非null的重建不重放副作用。',
 'OL-01': 'Streaming与下载器共享OkHttp scheme/host/effective-port同源校验。',
 'OL-02': '路径点段安全编码，clearBook按canonical根/源/书两级包含关系校验。',
 'OL-03': '200完整正文精确丢弃请求position字节，206不重复跳过，按请求length限制读取。',
 'CLOUD-01': '以稳定ID查当前元数据/路径并核返回ID，拒绝使用已被复用的旧路径替代目标。',
 'CLOUD-02': '拒绝folder/file数组错误类型，失败向上传递以保留旧索引。',
 'CLOUD-03': '家庭请求失败不转成功空结果，避免覆盖原映射树。',
 'CLOUD-04': '接受的账号退出在VM浏览取消外完成，generation仍抑制旧界面状态。',
 'CLOUD-05': '成功刷新时间戳同样覆盖空目录和纯音频目录，失败仍可立即重试。',
 'WD-T01': 'Digest authenticator限定配置服务器origin。',
 'WD-T02': '每次打开网络流按当前缓存开关选择直通或写缓存。',
 'WD-T03': '坏凭据不发布成功空书源。',
 'WD-T04': '解析并验证DAV资源及propstat状态，不把失败资源当成功空目录。',
 'WD-T05': '校验206 Content-Range起点及长度，错误区间在缓存写入前拒绝。',
 'WD-T06': '冷实例读取/清理持久SimpleCache，clear在IO执行。',
 'WD-T07': '服务器改址时一起迁移excluded URL。',
 'BAK-01': '删除前新鲜完整资源必须明确为普通文件且具有强ETag，DELETE必需If-Match。',
 'BAK-02': '先预留精确身份，拒绝fallback多重占用同一本本地书。',
 'BAK-03': 'restoreBook同锁一次提交全部内容，提交成功后才发布position。',
 'EXT-01': '拒绝ZIP目录条目内非空payload。',
 'EXT-02': '注册提交前保留原版本备份，失败或取消进行文件回滚。',
 'EXT-03': '保留raw请求的显式Content-Type，大小写不敏感。',
 'EXT-04': '新增逐条原文setCookies数组，legacy标量用解析后的cookie pairs保留session消费者兼容。',
}
for finding_id, description in fixes.items():
    cases = [case for case in select(fixed, finding_id) if 'shortPage' not in case['test']]
    assert cases and all(case['passed'] for case in cases), finding_id
    item = items[finding_id]
    item['status'] = 'fixed_device_component_regression_passed_additional_checks_pending'
    item['fix'] = description
    item['regression'] = 'MuMu真实生产组件：修复app SHA256=37eafe69ecc2bed129488be49eb0407ca27624e65088d56e9d7d38076ee84cf7，完全相同的round3测试APK SHA256=6c258aeaedf06bb34968bbccd1f3a0ae2559b1833be7dc3532b812ce3ec6e815，列出的原目标与对照均通过。模块/全量回归和额外入口另记。'
    evidence(item, fixed_label, cases, 'fixed_component_replay')
items['OL-01']['status'] = 'fixed_streaming_device_regression_download_regression_pending'
items['CLOUD-02']['status'] = 'fixed_array_device_regression_protocol_probe_unconfirmed'
limit(items['CLOUD-02'], 'round4保留相同shortPage101失败；该合同探针不据此关闭，也不据此推断真实厂商分页语义。')
for finding_id in ('DATA-01', 'DATA-04'):
    evidence(items[finding_id], fixed_label, select(fixed, finding_id), 'unfinished_migration_recheck')
limit(items['DATA-04'], 'round4同旧仪器的32迁移Set由旧test编译期Metro聚合，不能检查新增绑定；需新仪器+修复app重查。34用例已实测进入Migration35to36裸tableBooks查询的新SQL失败。')

new_label = 'device-round4-baseline-new-components-01'
new = load(new_label)
assert len(new['cases']) == 37 and Counter(case['passed'] for case in new['cases']) == {False: 36, True: 1}
observed = {
 'SET-01': '真实MotionEvent选中互不重叠红/蓝区域，直接变换红/蓝对照通过；同图片Coil第二次仍取红色内存缓存，预期蓝色。',
 'SHUI-04': '真实归一化把第一部万古神帝删除古，公开Comparator将万古/万界两个标题比较为0。',
 'DATA-02': '真实Room+DAO写屏障：批量活动状态旧快照覆盖随后已提交位置，90000实际回到10000。',
 'DATA-03': '真实Android磁盘DataStore截断tru与未知theme均抛Serialization异常；有效Dark对照通过。',
 'DATA-05': '真实Room书签恢复：成功映射被丢弃导致目标0条，显式空成功映射反而恢复1条。',
 'DATA-07': '真实Room重叠章节：B查询到A书签，A已有同章书签又阻止B恢复，违反归属隔离。',
 'OL-04': '真实服务加载屏障期间保存c3，目录提交后回退c2；旧当前章移除时又把已保存c3重置c1。',
 'OL-05': '真实会话已在c3，恢复c1持久值后catalog仍返回旧会话c3。',
 'OL-06': '真实Android初始化器在服务器关闭而扩展任务存在时跳过自动恢复缓存。',
 'OL-07': '真实搜索移架服务留下音频缓存；活动metered场景前置超时不计本项业务证据。',
 'OL-08': '真实手动缓存已有预取章后，自动清理仍删掉该章。',
 'OL-09': '真实正在运行预取链在设置关闭或网络转metered后仍发第二次解析。',
 'OL-10': '真实HLS registry第二会话跨域请求缺少其Cookie/Referer；无上下文旧API无法安全选会话，修复需显式chapter上下文。',
 'OL-11': '真实loopback头/体阻塞时取消下载，后续ready请求未获得唯一下载槽。',
 'OL-12': '真实节流窗口内最新位置12000尚在内存，备份取10000。',
}
for finding_id, description in observed.items():
    cases = select(new, finding_id)
    if finding_id == 'OL-07':
        cases = [case for case in cases if 'Metered' not in case['test']]
    assert cases and any(not case['passed'] for case in cases), finding_id
    item = items[finding_id]
    item['status'] = 'reproduced_device_fix_or_regression_pending'
    item['baselineReproduction'] = description
    evidence(item, new_label, cases, 'original_app_component_baseline')
    limit(item, '原app为冻结baseline-app.apk；不是完整应用界面导航端到端。')
items['SET-01']['fix'] = '缓存键包含source尺寸与固定选区四坐标；尚待相同像素设备回归。'
items['SHUI-04']['fix'] = '数字run解析失败时复制完整原run并从run末尾继续；尚待设备回归。'
download = [case for case in select(new, 'OL-01') if 'DoesNotSendBearer' in case['test']]
assert len(download) == 1 and not download[0]['passed']
evidence(items['OL-01'], new_label, download, 'original_app_download_baseline')
limit(items['OL-01'], 'round4补证真实manual manager/downloader向userinfo伪装外域发送Bearer；同源下载对照在旧prefix路径规则下也失败，原网络streaming同源对照已另通过。')
for finding_id, detail in {
 'SCN-03': '本批6个Scanner方法均停@Before provider授权失败，零条设备业务证据；改同UID receiver控制面后重跑。',
 'SCN-05': '本批SAF嵌套walk也停@Before provider授权，不能当目录丢失复现。',
 'SV-03': '原fixture误导入4.x mockserver类，缺okhttp3.internal.Util，目标与健康控制均未进入业务；改socket端点后需重跑。',
 'SV-04': '原fixture误导入4.x mockserver类，构造失败，未进入同日重建业务；改socket端点后需重跑。',
 'DATA-06': '虚拟时间5s超时缺阶段证据，不能证明初始collector和DAO更新已完成；另建实时时钟与健康控制用例后重跑。',
}.items():
    item = items[finding_id]
    item['deviceFixtureStatus'] = detail
    limit(item, detail)
    evidence(item, new_label, select(new, finding_id), 'inconclusive_fixture_or_timing')

ui_label = 'device-round4-baseline-webdav-ui-01'
ui = load(ui_label)
assert len(ui['cases']) == 4 and sum(case['passed'] for case in ui['cases']) == 1
for finding_id, description in {
 'WEBDAV-UI-01': '真实Compose密码输入缺Password语义，且默认渲染完整合成密码。',
 'WEBDAV-UI-04': '真实UI保存账号后编辑留空密码，测试连接401认证失败；显式密码健康控制成功。',
}.items():
    item = items[finding_id]
    item['status'] = 'reproduced_device_ui_fix_in_progress'
    item['baselineReproduction'] = description
    evidence(item, ui_label, select(ui, finding_id), 'original_app_ui_baseline')

play_label = 'device-round4-baseline-playback-four-01'
play = load(play_label)
for finding_id, description in {
 'PB-07': '真实暂停选择c37，HTTP日志显示先解析错误c1，再解析c37；仅错误c1计缺陷，不禁止选择目标的prepare。',
 'PB-09': '真实45分钟音频源seek到1798秒，实际MediaSession约30分钟转到next，未跨过30分钟继续原章。',
}.items():
    item = items[finding_id]
    item['status'] = 'reproduced_device_fix_in_progress'
    item['baselineReproduction'] = description
    evidence(item, play_label, select(play, finding_id), 'original_app_playback_baseline')
for finding_id, detail in {
 'PB-03': '目录前置错误读取shelf元数据的transient chapters=[]，未到实际队列oracle；须改读真正章节store后重跑。',
 'PB-04': 'MediaBrowser.getChildren在非Main线程抛wrong-thread，未到实际选章oracle。',
 'PB-06': '先前故障wrapper直接return false跳过ContextImpl绑定记账，导致unbind崩溃；改真实bind不存在验证组件后重跑。',
}.items():
    items[finding_id]['deviceFixtureStatus'] = detail
    limit(items[finding_id], detail)

PATH.write_text(json.dumps(model, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print(json.dumps({'fixedComponentFindingGroups': len(fixes), 'newOriginalFindingGroups': len(observed), 'uiFindingGroups': 2, 'playbackFindingGroups': 2, 'statuses': dict(Counter(item['status'] for item in model['findings']))}, ensure_ascii=False, indent=2))
