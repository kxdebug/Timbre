"""Attach individually reviewed JVM results; preserve device and fixture boundaries."""
from collections import Counter
import json
from pathlib import Path
import zipfile
import hashlib

ROOT = Path(__file__).resolve().parents[3]
BASE = ROOT / '.device-validation/review-fixes-20261207'
PATH = ROOT / 'docs/validation-2026-12-07/matrix.json'
model = json.loads(PATH.read_text(encoding='utf-8'))
items = {item['id']: item for item in model['findings']}
label = 'round5-isolated-old-production-ui-scanner-01'
summary_path = BASE / 'logs' / (label + '-junit/summary.json')
summary = json.loads(summary_path.read_text(encoding='utf-8'))
assert (summary['tests'], summary['failures'], summary['errors']) == (88, 54, 0)

def attach(finding, suite_suffix, names=None, prefix=None, detail='', source=summary, source_path=summary_path):
    suite = next(suite for suite in source['suites'] if suite['suite'].endswith(suite_suffix))
    cases = [case for case in suite['cases'] if (names is None or case['name'] in names) and (prefix is None or case['name'].lower().startswith(prefix.lower()))]
    assert cases and any(case['failed'] for case in cases), (finding, suite_suffix)
    item = items[finding]
    if item['status'] == 'pending':
        item['status'] = 'reproduced_host_component_device_or_fixed_regression_pending'
        item['baselineReproduction'] = detail
    for path in (source_path.relative_to(ROOT).as_posix(), suite['xml']):
        assert (ROOT / path).is_file()
        if path not in item['automatedEvidence']:
            item['automatedEvidence'].append(path)
    runs = item.setdefault('automatedRuns', [])
    record = {'label': source['label'], 'suite': suite['suite'], 'role': 'individually_reviewed_frozen_production_baseline', 'cases': cases, 'review': detail, 'sourceWorkspace': source['sourceWorkspace']}
    runs[:] = [old for old in runs if not (old['label'] == record['label'] and old['suite'] == record['suite'])] + [record]
    boundary = 'JVM/Robolectric执行真实生产组件，受控仓库/输入/调度边界；不能替代Android实机或完整UI流程。生产来自round4-complete归档及显式test-only overlay，不是同时修改中的主工作区。'
    if boundary not in item['limits']:
        item['limits'].append(boundary)

attach('SCN-01', 'ScannerIoCancellationRegressionTest', detail='真实PlaybackIoGate两目标失败：取消后可用许可6而非7，重复部分取消后后续6许可分析未完成。')
attach('SCN-02', 'Mp4RegressionTest', names=['truncatedKnownBoxDoesNotAllocateItsDeclaredPayload'], detail='32字节截断输入声明box8MiB，真实read缓冲分配8388600 bytes，超过64KiB oracle；不声称发生设备OOM。')
attach('SCN-04', 'ScannerRegistrationRegressionTest', detail='真实注册/trigger/scanner/Room链：仍登记但失grant的A被停用，B可读前置已过。')
attach('SCN-05', 'MediaScannerTest', names=['failedNestedDirectoryDoesNotReplaceTheBookWithItsReadableSibling'], detail='旧CD1/CD2在CD2枚举失败后被替换成仅CD1，SCN05业务断言失败。')
attach('SCN-06', 'MediaScannerTest', names=['failedChapterIsKeptWhenSuccessfulFilesOutnumberTheOldBook'], detail='失败旧B在新增D/E后被丢弃，实际A/C/D/E，期望A/B/C/D/E。')
attach('SCN-07', 'ChapterParserRegressionTest', names=['batchEndingInFailureNeverPublishesAnUnstoredChapter'], detail='批末失败回调公开引用未持久化的019章，前置及DAO查询已执行。')
attach('SCN-08', 'ChapterParserRegressionTest', names=['opaqueSafIdsDoNotOverrideDisplayNameOrder', 'nestedSafFoldersKeepTheirDisplayPathOrder'], detail='真实ChapterParser按opaque ID颠倒Chapter1/2及CD1/CD2显示路径顺序，两业务oracle失败。')
attach('SCN-10', 'Mp4RegressionTest', names=['chapterLengthAndTitleAreReadFullyAcrossOneByteReads', 'chapterTitleLengthIsUnsigned'], detail='每次1byte真实DataSource输入产生空标题；uint16=40000标题按有符号变-25536导致arraycopy异常。')
attach('SCN-11', 'MatroskaRemoteRegressionTest', detail='真实Basic/Range smoke及本地样本前置已过，远端seekable source不能打开、封面extract=false；两业务目标失败。')
attach('SCN-12', 'CoverFailureRegressionTest', prefix='SCN12', detail='真实ContentResolver首次I/O失败后，同size/mtime再次扫描只open一次，未重试封面。')
attach('SET-03', 'CoverFailureRegressionTest', prefix='SET03', detail='三种真实I/O、数据库提交失败及编码false路径均已提前删除旧图，旧引用保留oracle失败。')
attach('DATA-02', 'MediaScannerConcurrencyRegressionTest', detail='真实MediaScanner屏障前90000已持久化，放行旧快照后回退10000；是scanner调用链独立证据。')
for number in ('02', '03'):
    attach('WEBDAV-UI-' + number, 'WebDavServersRegressionTest', prefix='ui' + number, detail='真实Servers VM目标断言失败；UI02重复提交2次，UI03旧连接/保存结果污染新对话框或凭据状态。健康当前结果及单次保存通过。')
attach('WEBDAV-UI-05', 'WebDavBrowseNavigationRegressionTest', prefix='ui05', detail='旧导航成功或失败覆盖后续父目录成功状态。另BackupFolder同类两场景亦失败。')
attach('WEBDAV-UI-05', 'WebDavBackupFolderRegressionTest', prefix='ui05', detail='旧folder成功/失败覆盖新root成功状态；两业务oracle失败。')
attach('WEBDAV-UI-06', 'WebDavBrowseNavigationRegressionTest', prefix='ui06', detail='配置root调用up触发配置根之外的list(parent)；VM边界已证，不据此声称真实HTTP凭据外泄。')
attach('WEBDAV-UI-07', 'WebDavBackupFolderRegressionTest', prefix='ui07', detail='initial/loading/failed目录均可提交未验证root；重复提交接受2次。四目标失败，成功子目录提交对照通过。')
attach('WEBDAV-UI-08', 'WebDavCacheUsageRegressionTest', prefix='ui08', detail='clear后当前页仍显示65536而非0；容量变化自动刷新对照通过。')
attach('BSH-01', 'BookOverviewUnknownDurationRegressionTest', detail='已知时长健康分类通过；未知后章导致FINISHED、后续未知章0位置导致NOT_STARTED，均应CURRENT。')
attach('BSH-03', 'ShelfTileOrderBackupRegressionTest', detail='源真实展示B/A前置已过；备份恢复后变A/B，tileOrder=[]，普通往返和成员检查通过。')
attach('BSH-04', 'OnlineSearchRegressionTest', prefix='bsh04', detail='真实详情移架及重新加入保留原稳定BookId的旧folder，两个业务oracle失败。')
attach('BSH-05', 'OnlineSearchRegressionTest', prefix='bsh05', detail='相同身份duplicate key、拼接碰撞duplicate key、同身份元数据更新仍两个节点，三个目标失败；不同ID同标题对照通过。')
attach('BSH-07', 'OnlineSearchRegressionTest', prefix='bsh07', detail='真VM controller仍c1及旧tick擦掉c2，两业务目标失败。')
attach('SET-02', 'AddContentImportRegressionTest', detail='back已调用GoBack后，迟到导入仍对Default setRoot及Onboarding goTo；两目标失败，两origin健康导入前置通过。')
attach('PUI-02', 'PlayerUiViewModelRegressionTest', prefix='PUI02', detail='请求Playing但实际buffering时states.playing=false；800ms后states.loading=false；两个目标失败，paused控制通过。')
attach('PUI-07', 'PlayerUiViewModelRegressionTest', prefix='PUI07', detail='真实viewState显示12000，默认模式快书签保存10000；实验live overlay对照通过。')
attach('SV-02', 'AutoEnableSleepTimerZoneRegressionTest', detail='同一initializer系统时区变化后：本地23点未启用、本地15点再次启用。两个目标失败，开关/生命周期两个控制通过。')
attach('PB-01', 'PlaybackServiceReleaseMechanismTest', detail='修复测试cleanup后仍1机制目标失败/1inline控制通过；真实release/runBlocking栈及后台body完成已捕获，现无suppressed清理异常。不是Android Room完成死锁实测。')
items['PB-01']['status'] = 'reproduced_controlled_host_mechanism_device_confirmation_pending'
for finding, suffix, description in (
    ('SCN-09', 'Mp4RegressionTest', 'trackId测试在改ID前就失败：原样本章节期望108实际1(Opening Credits)；未进入trackId oracle，必须修fixture。'),
    ('BSH-06', 'SlowSafDeletionRegressionTest', '两方法均死在document.exists=false，VM尚未构造，慢例仅执行健康前置；无Main线程gate业务证据。'),
):
    item = items[finding]
    item['hostFixtureStatus'] = description
    suite = next(suite for suite in summary['suites'] if suite['suite'].endswith(suffix))
    if suite['xml'] not in item['automatedEvidence']:
        item['automatedEvidence'].append(suite['xml'])
    if description not in item['limits']:
        item['limits'].append(description)

older_path = BASE / 'logs/round4-isolated-core-ui-01-junit/summary.json'
older = json.loads(older_path.read_text(encoding='utf-8'))
attach('SCN-03', 'SafFailureRegressionTest', detail='真实ContentResolver故障查询计数前置通过；子目录错误被转Success空列表、元数据错误被转Success false、同adapter恢复不重试，三目标失败。', source=older, source_path=older_path)
for number, suite_suffix, detail in (
    ('02', 'PlaybackSessionRegressionTest', 'HLS重建丢专有DataSource，真实生产工厂选择oracle失败；受控HLS源替身，不是设备解码。'),
    ('03', 'PlaybackSessionRegressionTest', '等长替换及重排队列仍旧；追加和不变目录两个控制通过。'),
    ('04', 'PlaybackVoicePlayerRegressionTest', '可播放chapter mark传给真实VoicePlayer后队列为空；实际API入口业务oracle失败。'),
    ('05', 'PlaybackVoicePlayerRegressionTest', '旧book延迟回退把新book120000改118000；真实VoicePlayer受控调度机制。'),
    ('06', 'PlaybackControllerRegressionTest', '异常/取消连接完成后同一PlayerController不再重建，两目标失败；成功后断线恢复控制通过。'),
    ('07', 'PlaybackVoicePlayerRegressionTest', '暂停选择c37仍先解析旧c1；与设备HTTP解析顺序独立交叉证据。'),
    ('08', 'PlaybackPrefetchRegressionTest', '关预取未关闭当前阻塞upstream、切书等待旧阻塞writer，两受控机制目标失败。'),
    ('09', 'PlaybackSessionRegressionTest', '未知duration被clipping到1799999而非TIME_END_OF_SOURCE，与实际45分钟设备输入独立交叉证据。'),
):
    attach('PB-' + number, suite_suffix, prefix='PB' + number, detail=detail, source=older, source_path=older_path)
widget_path = BASE / 'logs/round5-isolated-widget-baseline-02-junit/summary.json'
widget = json.loads(widget_path.read_text(encoding='utf-8'))
assert (widget['tests'], widget['failures'], widget['errors']) == (10, 5, 0)
for number, detail in (
    ('03', '真实RemoteViews同layout apply→reapply后，regular/compact playPause仍GONE=8而非VISIBLE=0；两个首次present渲染控制通过。'),
    ('04', '相同book/章、持久position300000及Paused前置已过；真实RemoteViews progress100而非500，换章/播放态变化控制通过。'),
    ('05', '真实receiver update/options有序广播、gate与最终提交前置已过，wentAsync=false；受控广播生命周期机制，不是冷进程系统回收。'),
):
    attach('PUI-' + number, 'WidgetRegressionTest', prefix='pui' + number, detail=detail, source=widget, source_path=widget_path)

# Keep the exact test-only build-configuration change reviewable.
config_name = 'features/widget/build.gradle.kts'
with zipfile.ZipFile(BASE / 'round4-complete-source.zip') as archive:
    previous = archive.read(config_name)
current = (BASE / 'round4-jvm-workspace' / config_name).read_bytes()
expected = previous.replace(b'  testImplementation(libs.robolectric)', b'  testImplementation(libs.robolectric)\n  testImplementation(libs.mockk)\n  testImplementation(libs.coroutines.test)')
assert current.replace(b'\r\n', b'\n') == expected.replace(b'\r\n', b'\n')
metadata = BASE / 'round5-widget-test-build-overlay.json'
if not metadata.exists():
    with metadata.open('x', encoding='utf-8') as stream:
        json.dump({'path': config_name, 'beforeSha256': hashlib.sha256(previous).hexdigest(), 'afterSha256': hashlib.sha256(current).hexdigest(), 'addedTestDependencies': ['libs.mockk', 'libs.coroutines.test'], 'productionChanges': []}, stream, ensure_ascii=False, indent=2)
assert len(items) == 94
PATH.write_text(json.dumps(model, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
print(json.dumps({'findings': len(items), 'statuses': dict(Counter(item['status'] for item in model['findings']))}, ensure_ascii=False, indent=2))
