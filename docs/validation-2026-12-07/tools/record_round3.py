"""Register the reviewed round-three device evidence without closing untested paths."""
from collections import Counter
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[3]
MATRIX = ROOT / 'docs/validation-2026-12-07/matrix.json'
SUMMARY = ROOT / '.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.summary.json'
summary = json.loads(SUMMARY.read_text(encoding='utf-8'))
assert summary['completeRunnerResult'] and len(summary['cases']) == 47
assert Counter(case['passed'] for case in summary['cases']) == {False: 38, True: 9}
model = json.loads(MATRIX.read_text(encoding='utf-8'))
items = {item['id']: item for item in model['findings']}
log = summary['log']
summary_path = SUMMARY.relative_to(ROOT).as_posix()

observations = {
    'APP-01': '真实快捷方式Activity启动并暂停后执行Activity recreate，原生产实现重新播放。',
    'DATA-01': '真实Android Room从含旧表数据的51和56升级61，原生产迁移丢弃旧进度、设置及书签；不是仅检查schema。',
    'DATA-04': '真实Android Room：32→61因迁移注册缺口拒绝打开；34→61在DELETE FROM tableBooks WHERE bookId<=报SQLite语法错误。',
    'OL-01': '真实OnlineStreamingDataSource请求：userinfo前缀伪装的跨主机端点收到合成Bearer；同源正常授权对照通过。下载路径旧版设备验证仍待补。',
    'OL-03': '真实媒体DataSource在请求position=4而端点返回200完整正文时读到字符0，预期4；正确206对照通过。',
    'CLOUD-01': '真实Baidu provider+设备HTTP夹具：目录旧路径复用读取错误ID222，文件下载使用旧路径，找不到原ID时仍请求路径替代文件。',
    'CLOUD-02': '真实Tianyi provider+设备HTTP夹具：folder/file数组类型错误被当作成功空结果，缓存索引保护断言失败。',
    'CLOUD-03': '真实Tianyi provider+持久状态：家庭端点429和503后原root/family映射树被替换为仅root/-11。',
    'CLOUD-04': '真实provider解析被受控HTTP屏障暂停时，退出操作随VM离开/返回被取消，账号仍保留；这是VM/网络/存储设备组件验证。',
    'CLOUD-05': '真实CloudDriveLibrary成功刷新空目录或纯音频目录后立即再次请求，调用次数2而预期1；失败立即可重试对照通过。',
    'WD-T01': '真实WebDAV客户端对外域Digest challenge发出配置的合成用户名与可离线猜解Digest响应；未观察明文密码。',
    'WD-T02': '真实Android媒体缓存禁用后仍写入新网络span，增加10240字节。',
    'WD-T03': '真实Android Keystore密文被破坏后，生产远程书源发布成功空列表，原书源消失。',
    'WD-T04': '真实WebDAV HTTP207内包含单资源503，生产当作成功列表并丢弃原展开结果。',
    'WD-T05': '真实Android媒体缓存接受起点错误的206 Content-Range，未在写缓存span前拒绝。',
    'WD-T06': '真实Android缓存有11264字节后重建组件，cold clear未删持久span，cold usage误报0。',
    'WD-T07': '真实持久WebDAV目录服务器迁移后excluded旧书消失，已排除removed目录重新出现在书源中。',
    'BAK-01': '真实WebDavBackupService+设备HTTP夹具：已选文件在列举后被替换为目录，或resourcetype属性403，两个入口仍DELETE，目录子哨兵被删除；稳定文件删除对照通过。',
    'BAK-02': '真实备份恢复：同名/作者fallback记录再次匹配已精确匹配的目标，把15000位置覆盖为90000；正常选定恢复对照通过。',
    'BAK-03': '真实Room SQLite trigger使设置写失败，生产恢复已经先提交position=5000和新lastPlayedAt，留下部分恢复；原position为100000。',
    'EXT-01': '真实Android JdrArchive解析器接受带非空目录payload的单项/累计超预算ZIP；合法空目录包可在真QuickJS执行。',
    'EXT-02': '真实Android DataStore写注册表EACCES后，登记v1的old.js已消失，真QuickJS旧版执行因ENOENT失败；正常更新对照通过。',
    'EXT-03': '真实Android QuickJS通过HTTP bridge发raw请求，显式text及混合大小写Content-Type被覆盖导致受控接收端415；json/form/raw默认类型对照通过。',
    'EXT-04': '真实Android QuickJS接收多个Set-Cookie（含Expires逗号），原分号consumer未取得第二条session，认证401；单cookie认证对照通过。',
}

for finding_id, observation in observations.items():
    prefix, suffix = finding_id.rsplit('-', 1)
    token = ('WDT' + suffix[1:]) if prefix == 'WD' else prefix + suffix
    cases = [case for case in summary['cases'] if case['test'].upper().startswith(token)]
    assert cases, finding_id
    # The advertised-count scenario is a protocol probe, not confirmed vendor behavior.
    confirmed = [case for case in cases if 'shortPage' not in case['test']]
    assert any(not case['passed'] for case in confirmed), finding_id
    item = items[finding_id]
    if item['status'] in ('pending', 'reproduced_jvm_pending_device'):
        item['status'] = 'reproduced_device_fix_or_regression_pending'
    item['baselineReproduction'] = observation
    for evidence in (log, summary_path):
        if evidence not in item['deviceEvidence']:
            item['deviceEvidence'].append(evidence)
    item['baselineDeviceCases'] = [
        {'class': case['class'], 'method': case['test'], 'passed': case['passed'],
         'role': 'unconfirmed_protocol_probe' if 'shortPage' in case['test'] else 'regression_or_control'}
        for case in cases
    ]
    for limit in ['设备组件验证不自动等同完整界面流程；未验证入口需另记。']:
        if limit not in item['limits']:
            item['limits'].append(limit)

for finding_id, limit in {
    'CLOUD-02': 'total=101短页场景仅为受控合同探针，尚未证实厂商total/count语义；不据此改分页协议或宣称该子项已确认。',
    'WD-T01': '仅确认用户名及Digest响应外发，不称为明文密码泄漏。',
    'EXT-02': '当前覆盖写失败/普通协程取消；进程kill、掉电与重启恢复窗口尚未验证。',
    'DATA-01': '修复必须验证file/SAF身份衔接与可用状态；仅保留旧表或生成孤立记录不足以关闭。',
    'OL-01': '本批streaming旧版实测；下载器旧版组件实测仍需独立补齐。',
}.items():
    if limit not in items[finding_id]['limits']:
        items[finding_id]['limits'].append(limit)

app02 = items['APP-02']
if not app02.get('regression'):
    app02['status'] = 'reproduced_host_script_fix_in_progress'
app02['baselineReproduction'] = '实际Windows/Java25执行未改动.main.kts：:features:settings覆盖已有构建，:覆盖驱动器根构建并追加非法include；隔离SUBST副本保证主工作区原4文件hash不变，新模块正控成功。'
app02_evidence = 'docs/validation-2026-12-07/evidence/APP-02-host/summary.json'
if app02_evidence not in app02['automatedEvidence']:
    app02['automatedEvidence'].append(app02_evidence)
limit = '本项是开发脚本，仅有真实host执行证据，Android设备不执行该脚本。'
if limit not in app02['limits']:
    app02['limits'].append(limit)

MATRIX.write_text(json.dumps(model, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print(json.dumps({'deviceFindingsRecorded': len(observations), 'hostFindingsRecorded': 1,
                  'statuses': dict(Counter(item['status'] for item in model['findings']))}, ensure_ascii=False, indent=2))
