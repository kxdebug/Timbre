"""Round7 archive-only supplement; called by record_round6_recovery.py."""
import re

def register(api, model, items, apply=False):
    R,D,B,L=api.R,api.D,api.B,api.L
    notes='Build26后的四测试静态观察未建立当时1088项完整快照，不能证明全工作区恰4测试变化/生产0；build26工件绑定只适用于其归档版本。未知时长30:00→UNKNOWN_TIME_LABEL是合同对应的期望调整，不能称oracle完全未改。每批source verification只证明列明输入范围。'
    for p in (D/'cleanup-regression-round7.md',D/'parts/baseline-diff-audit-round6-post-build26-test-observations.md'):
        api.text(p)
    batches=[]
    for path in sorted(L.glob('round7*-junit/summary.json')):
        number=re.search(r'-(\d+)-junit$',path.parent.name)
        if not number or int(number[1]) not in (*range(34,40),41,42,43,44,47): continue
        run=api.jvm(path)
        assert 'sourceVerification' in run,run['label']
        for case in run['cases']:
            if run['label']=='round7-extension-fixed-39' and not case['passed']:
                case['classification']='exception_cause_assertion_mismatch'
                case['remainingFileAssertionsExecuted']=False
        batches.append(run)
        for finding, suffixes in [('PB-04',('SameBookChapterCancellationRegressionTest',)),('EXT-02',('ExtensionCorruptRegistryRecoveryRegressionTest','ExtensionRegistryReadSafetyTest')),('BSH-02',('WebDavRetargetAfterShelfFailureRegressionTest','WebDavStaleWriterRegressionTest'))]:
            selected=[c for c in run['cases'] if c['class'].endswith(suffixes)]
            if selected:
                api.attach(items[finding],{**{k:v for k,v in run.items() if k not in ('evidence','cases')},'round':7,'cases':selected},run['evidence']+list(dict.fromkeys(c['xml'] for c in selected)))
    label='round7-webdav-retarget-before-40'
    metadata=api.load(L/(label+'.json'))
    raw=api.text(L/(label+'.log'))
    verification=api.load(B/(label+'-source-verification.json'))
    assert metadata['exitCode']!=0 and ':app:compileFreeDebugUnitTestKotlin FAILED' in raw
    assert verification['passed'] and not verification['changed']
    prerequisite={'label':label,'review':api.REVIEW,'round':7,'kind':'host_compile_prerequisite_failed','classification':'compile_failed_no_fresh_tests','exitCode':metadata['exitCode'],'freshTestsExecuted':0,'junitRead':False,'sourceVerification':verification,'detail':'新测试258行startReadWrite缺第三参数；未进入测试，不使用旧XML。','evidence':[api.rel(L/(label+'.json')),api.rel(L/(label+'.log')),api.rel(B/(label+'-source-verification.json'))]}
    batches.append(prerequisite)
    api.BATCHES.append(prerequisite)
    label='round7-stale-writers-fixed-45'
    metadata=api.load(L/(label+'.json'))
    raw=api.text(L/(label+'.log'))
    verification=api.load(B/(label+'-source-verification.json'))
    assert metadata['exitCode']!=0 and ':core:webdav:compileDebugKotlin FAILED' in raw
    assert "Unused return value of 'withLock'" in raw and '-Werror' in raw
    assert verification['passed'] and not verification['changed'] and verification['checkedFiles']==1083
    compile45_detail='#45修后尝试在core:webdav:compileDebugKotlin失败：WebDavLibrary第122/274行withLock返回值未使用，-Werror阻止编译；freshTestsExecuted=0，未读取或归档旧XML，不覆盖#44业务失败，不计修后通过。1083个预登记输入无漂移不证明全树无新增；schema62可能由编译阶段生成，新增输出不在该预登记输入集合内。'
    prerequisite45={'label':label,'review':api.REVIEW,'round':7,'kind':'host_compile_prerequisite_failed','classification':'compile_failed_no_fresh_tests','exitCode':metadata['exitCode'],'freshTestsExecuted':0,'junitRead':False,'sourceVerification':verification,'detail':compile45_detail,'evidence':[api.rel(L/(label+'.json')),api.rel(L/(label+'.log')),api.rel(B/(label+'-source-verification.json'))]}
    batches.append(prerequisite45)
    api.BATCHES.append(prerequisite45)
    api.attach(items['BSH-02'],{k:v for k,v in prerequisite45.items() if k!='evidence'},prerequisite45['evidence'])
    label='round7-stale-writers-fixed-46'
    metadata=api.load(L/(label+'.json'))
    raw=api.text(L/(label+'.log'))
    verification=api.load(B/(label+'-source-verification.json'))
    assert metadata['exitCode']!=0 and ':core:playback:compileDebugKotlin FAILED' in raw
    assert "Unused return value of 'updateDurationIfPresent'" in raw and '-Werror' in raw
    assert ':core:webdav:compileDebugKotlin FAILED' not in raw
    assert verification['passed'] and not verification['changed'] and verification['checkedFiles']==1084
    compile46_detail='#46 WebDAV编译已过，但core:playback:compileDebugKotlin因DurationInconsistenciesUpdater第82行updateDurationIfPresent返回值未使用及-Werror失败。freshTestsExecuted=0、junitRead=false，不归档旧XML。1084限定输入无漂移；#44业务失败保留。lead报告已将返回false处理为return@launch，待后续执行证据，不记修后通过。'
    prerequisite46={'label':label,'review':api.REVIEW,'round':7,'kind':'host_compile_prerequisite_failed','classification':'compile_failed_no_fresh_tests','exitCode':metadata['exitCode'],'freshTestsExecuted':0,'junitRead':False,'sourceVerification':verification,'detail':compile46_detail,'evidence':[api.rel(L/(label+'.json')),api.rel(L/(label+'.log')),api.rel(B/(label+'-source-verification.json'))]}
    batches.append(prerequisite46)
    api.BATCHES.append(prerequisite46)
    api.attach(items['BSH-02'],{k:v for k,v in prerequisite46.items() if k!='evidence'},prerequisite46['evidence'])
    label='round7-existing-updates-fixed-48'
    metadata=api.load(L/(label+'.json'))
    raw=api.text(L/(label+'.log'))
    verification=api.load(B/(label+'-source-verification.json'))
    assert metadata['exitCode']!=0 and all(task+' FAILED' in raw for task in (':core:playback:compileDebugUnitTestKotlin',':core:data:impl:compileDebugUnitTestKotlin'))
    assert verification['passed'] and not verification['changed'] and verification['checkedFiles']==1084
    compile48_detail='#48 data与playback测试源码因unused-return/-Werror编译失败，两测试任务均未执行；freshTestsExecuted=0、junitRead=false，不归档旧XML。1084限定输入无漂移；不撤销#47四例宿主通过，也不赋予本批测试通过。'
    prerequisite48={'label':label,'review':api.REVIEW,'round':7,'kind':'host_compile_prerequisite_failed','classification':'compile_failed_no_fresh_tests','exitCode':metadata['exitCode'],'freshTestsExecuted':0,'junitRead':False,'sourceVerification':verification,'detail':compile48_detail,'evidence':[api.rel(L/(label+'.json')),api.rel(L/(label+'.log')),api.rel(B/(label+'-source-verification.json'))]}
    batches.append(prerequisite48)
    api.BATCHES.append(prerequisite48)
    api.attach(items['BSH-02'],{k:v for k,v in prerequisite48.items() if k!='evidence'},prerequisite48['evidence'])
    by_number={int(re.search(r'-(\d+)$',r['label'])[1]):r for r in batches}
    assert all(n in by_number for n in (34,35,36,37))
    if apply: assert 38 in by_number,'Round7 final apply requires archived batch38'
    defects=[
        {'id':'R7-PB-01','relatedFindingId':'PB-04','scope':'host_component_only','status':'fixed_focused_host_passed_device_pending','beforeBatch':by_number[34]['label'],'afterBatch':by_number[37]['label'],'detail':'同书旧取消回调清除新选章标记：#34两例1业务FAIL；身份令牌修复后#37五例5/5。新增缺陷独立记录，不增加或结案原94项。'},
        {'id':'R7-EXT-01','relatedFindingId':'EXT-02','scope':'host_component_only','status':'fixed_host_passed_device_pending','beforeBatch':by_number[35]['label'],'afterBatches':[by_number[41]['label'],by_number[42]['label']],'detail':'坏registry与恢复migration组合造成live/pending删除：#35三例2控制PASS/1业务FAIL；#39原CorruptRegistryRecovery三例3/3；Safety六例5PASS/1FAIL，失败停在120行直接cause类型断言（实际仍CorruptionException），该例后续文件断言未执行。合计9例8PASS/1FAIL保留。#41将直接cause类型断言改为终端SerializationException断言后9/9，后续文件断言均执行通过；#42强制重跑extension40+engine57=97/97。仅人工损坏registry宿主组件回归，设备kill/完整界面尚未验证。旧正常registry设备恢复窗口通过不覆盖此条件。'}]
    defects.append({'id':'R7-WEBDAV-01','relatedFindingId':'BSH-02','scope':'host_component_only','status':'confirmed_host_failure_fix_regression_pending','beforeBatch':by_number[43]['label'],'detail':'#43三例2控制PASS/1业务FAIL：shelf失败后改第三目标C，配置/sources/current/shelf为C，但Room/仓库cache/书签滞留B；直接A→C、失败后同B重试通过。真实Room/磁盘shelf/SimpleCache与合成一次shelf IOException，无网络/UI/设备。BSH02新增shelf失败点暴露既有迁移先于配置的风险，不是迁移顺序前移。最小redo修复尚未通过；#40编译失败保留。'})
    stale_detail='#44四例2正常控制PASS/2窗口业务FAIL：真实BookRepository旧进度写入在Room提交后复活旧book（位置42000），真实DurationUpdater旧章节回调复活旧chapter（duration137200）。1077限定输入无漂移；仅宿主受控窗口，不是设备/UI；不据静态归因认定旧写入逻辑由本轮新增。生产修复已放行但本批截止尚未测试，不能记修后通过。'
    report=D/'parts/fix-regression-audit-round7.md'
    api.text(report)
    defects[-1]['relatedBatches']=[by_number[44]['label'],by_number[45]['label'],by_number[46]['label']]
    defects[-1]['relatedReport']=api.rel(report)
    defects[-1]['additionalWindows']=[{'id':'stale-book-progress','batch':by_number[44]['label'],'status':'confirmed_host_failure_fix_regression_pending'},{'id':'stale-chapter-duration','batch':by_number[44]['label'],'status':'confirmed_host_failure_fix_regression_pending'}]
    fixed47_detail='#47旧写入两窗口及两个正常控制4/4新执行PASS，1084限定输入无漂移；仅这两个宿主窗口修后通过，durable恢复、跨owner、设备及完整UI未验证。#43改第三目标缺陷仍待独立修后回归。'
    for window in defects[-1]['additionalWindows']:
        window['afterBatch']=by_number[47]['label']
        window['status']='fixed_focused_host_passed_device_pending'
    defects[-1]['relatedBatches'] += [by_number[47]['label'],by_number[48]['label']]
    defects[-1]['detail']+=' '+stale_detail+' '+compile45_detail+' '+compile46_detail+' '+fixed47_detail+' '+compile48_detail
    api.add(items['BSH-02']['automatedEvidence'],api.rel(report))
    cross_run=api.jvm(L/'round8-webdav-cross-owner-before-50a-junit/summary.json')
    assert cross_run['totals']['tests']==15 and cross_run['totals']['failures']==9 and cross_run['totals']['errors']==0
    assert cross_run['sourceVerification']['checkedFiles']==147
    assert sum(c['passed'] for c in cross_run['cases'])==6
    assert all('AssertionError' in c['failure'] for c in cross_run['cases'] if not c['passed'])
    api.attach(items['BSH-02'],{**{k:v for k,v in cross_run.items() if k not in ('evidence','cases')},'round':8,'cases':cross_run['cases']},cross_run['evidence']+list(dict.fromkeys(c['xml'] for c in cross_run['cases'])))
    cross_detail='Round8 #50a跨owner修前宿主15例：9预期AssertionError业务FAIL、6控制PASS，147限定输入无漂移。相同/祖先/后代root与其他owner未确认原root或已提交目标的冲突拒绝断言失败；非URL编辑、不相交pending intent及斜线边界控制通过。仅受控宿主窗口，待修后回归，不提升原94项整体状态，不宣称durable/设备/UI通过。'
    cross_window={'id':'cross-owner-root-conflicts','round':8,'batch':cross_run['label'],'status':'confirmed_host_failure_fix_regression_pending','scope':'host_component_only','detail':cross_detail}
    defects[-1]['additionalWindows'].append(cross_window)
    defects[-1]['relatedBatches'].append(cross_run['label'])
    defects[-1]['detail']+=' '+cross_detail
    label='round8-room-cross-owner-before-50b'
    metadata=api.load(L/(label+'.json'))
    raw=api.text(L/(label+'.log'))
    verification=api.load(B/(label+'-source-verification.json'))
    assert metadata['exitCode']!=0 and ':core:data:impl:compileDebugUnitTestKotlin FAILED' in raw
    assert verification['passed'] and not verification['changed'] and verification['checkedFiles']==201
    compile50b_detail='Round8 #50b在core:data:impl:compileDebugUnitTestKotlin失败：ExistingRowUpdateRegressionTest第77/104行unused return及-Werror；Room跨owner计划八例实际未执行，freshTestsExecuted=0、junitRead=false，禁止归档旧XML。201限定输入无漂移，不产生Room跨owner业务结论。'
    prerequisite50b={'label':label,'review':api.REVIEW,'round':8,'kind':'host_compile_prerequisite_failed','classification':'compile_failed_no_fresh_tests','exitCode':metadata['exitCode'],'freshTestsExecuted':0,'junitRead':False,'sourceVerification':verification,'detail':compile50b_detail,'evidence':[api.rel(L/(label+'.json')),api.rel(L/(label+'.log')),api.rel(B/(label+'-source-verification.json'))]}
    api.BATCHES.append(prerequisite50b)
    api.attach(items['BSH-02'],{k:v for k,v in prerequisite50b.items() if k!='evidence'},prerequisite50b['evidence'])
    cross_window['prerequisiteBatches']=[label]
    defects[-1]['relatedBatches'].append(label)
    defects[-1]['detail']+=' '+compile50b_detail
    label49='round8-existing-updates-fixed-49'
    run49=api.jvm(L/(label49+'-junit/summary.json'))
    assert run49['totals']['tests']==12 and run49['totals']['failures']==0 and run49['totals']['errors']==0 and run49['exitCode']==0
    assert run49['sourceVerification']['checkedFiles']==293
    from datetime import datetime
    meta49=api.load(L/(label49+'.json'))
    raw49=api.text(L/(label49+'.log'))
    for task in (':core:data:impl:testDebugUnitTest',':core:playback:testDebugUnitTest'):
        assert '> Task '+task+'\n' in raw49
    for xml in dict.fromkeys(c['xml'] for c in run49['cases']):
        stamp=api.ET.fromstring(api.text(R/xml)).attrib['timestamp']
        assert datetime.fromisoformat(meta49['startedAt']) <= datetime.fromisoformat(stamp.replace('Z','+00:00')) <= datetime.fromisoformat(meta49['finishedAt'])
    fixed49_detail='Round8 #49既有行更新5例与duration updater7例共12/12新执行宿主PASS；两test任务实际执行，XML时间06:11:34.817Z/06:11:36.757Z处于06:11:28.845101–06:11:52.210996 UTC运行窗口，293限定输入无漂移。仅既有更新与时长回归范围，不证明跨owner、第三目标恢复、durable、设备或完整UI通过；#48及#50b编译失败历史保留。'
    api.attach(items['BSH-02'],{**{k:v for k,v in run49.items() if k not in ('evidence','cases')},'round':8,'cases':run49['cases'],'detail':fixed49_detail},run49['evidence']+list(dict.fromkeys(c['xml'] for c in run49['cases'])))
    defects[-1]['relatedBatches'].append(label49)
    defects[-1]['detail']+=' '+fixed49_detail
    label50c='round8-room-cross-owner-before-50c'
    room_run=api.jvm(L/(label50c+'-junit/summary.json'))
    assert room_run['totals']['tests']==8 and room_run['totals']['failures']==6 and room_run['totals']['errors']==0 and room_run['exitCode']==1
    assert room_run['sourceVerification']['checkedFiles']==201 and sum(c['passed'] for c in room_run['cases'])==2
    assert all('AssertionError' in c['failure'] and 'IllegalStateException' in c['failure'] and 'completed successfully' in c['failure'] for c in room_run['cases'] if not c['passed'])
    meta50c=api.load(L/(label50c+'.json'))
    for xml in dict.fromkeys(c['xml'] for c in room_run['cases']):
        stamp=api.ET.fromstring(api.text(R/xml)).attrib['timestamp']
        assert datetime.fromisoformat(meta50c['startedAt']) <= datetime.fromisoformat(stamp.replace('Z','+00:00')) <= datetime.fromisoformat(meta50c['finishedAt'])
    room_detail='Round8 #50c Room跨owner修前8例：6预期AssertionError业务FAIL（应抛IllegalStateException但成功完成）与2控制PASS，errors0；XML06:12:50.089Z处于06:12:47.938831–06:13:07.889362 UTC运行窗口，201限定输入无漂移。pending原root/目标端点的相同、祖先、后代交叠拒绝失败；相邻前缀与同一intent幂等重放控制通过。lead随后报告增加同事务pending任意端点交叠拒绝，尚待独立修后执行证据；仅宿主业务复现，不记设备/UI通过。'
    room_window={'id':'room-cross-owner-pending-endpoints','round':8,'batch':label50c,'prerequisiteBatches':['round8-room-cross-owner-before-50b'],'status':'confirmed_host_failure_fix_regression_pending','scope':'host_component_only','detail':room_detail}
    api.attach(items['BSH-02'],{**{k:v for k,v in room_run.items() if k not in ('evidence','cases')},'round':8,'cases':room_run['cases'],'detail':room_detail},room_run['evidence']+list(dict.fromkeys(c['xml'] for c in room_run['cases'])))
    defects[-1]['additionalWindows'].append(room_window)
    defects[-1]['relatedBatches'].append(label50c)
    defects[-1]['detail']+=' '+room_detail
    label51='round8-cross-owner-fixed-upgrade-51'
    run51=api.jvm(L/(label51+'-junit/summary.json'))
    assert run51['totals']['tests']==26 and run51['totals']['failures']==0 and run51['totals']['errors']==0 and run51['exitCode']==0
    assert run51['sourceVerification']['checkedFiles']==247
    expected51={'RemoteUrlMigrationCrossOwnerRegressionTest':8,'RemoteMigrationUpgradeRegressionTest':3,'WebDavLibraryCrossOwnerRegressionTest':15}
    for suffix,count in expected51.items():
        assert sum(c['class'].endswith(suffix) and c['passed'] for c in run51['cases'])==count
    meta51=api.load(L/(label51+'.json'))
    raw51=api.text(L/(label51+'.log'))
    for task in (':core:data:impl:testDebugUnitTest',':core:webdav:testDebugUnitTest'):
        assert '> Task '+task+'\n' in raw51
    for xml in dict.fromkeys(c['xml'] for c in run51['cases']):
        stamp=api.ET.fromstring(api.text(R/xml)).attrib['timestamp']
        assert datetime.fromisoformat(meta51['startedAt']) <= datetime.fromisoformat(stamp.replace('Z','+00:00')) <= datetime.fromisoformat(meta51['finishedAt'])
    fixed51_detail='Round8 #51修后Room跨owner8例、WebDavLibrary跨owner15例及真实61→62升级3例共26/26 fresh宿主PASS；两个test任务实际执行，三份XML均在06:14:31.808264–06:15:08.118027 UTC运行窗口内，247限定输入无漂移。两个跨owner窗口仅聚焦宿主修后通过；#50a/#50c业务失败与#50b编译失败历史保留。升级窗口覆盖全列保存、重开intent、owner主键及opId唯一性，不代表设备或完整durable恢复验收；#43第三目标恢复仍待独立修后证据。'
    for window in (cross_window,room_window):
        window['afterBatch']=label51
        window['status']='fixed_focused_host_passed_device_pending'
        window['currentAssessment']=fixed51_detail
    upgrade_window={'id':'room-schema61-to62-upgrade','round':8,'batch':label51,'status':'focused_host_passed_device_pending','scope':'host_component_only','detail':'真实61→62升级3/3宿主通过：全列保存、重开intent、ownerPK/opId unique；非设备及完整durable恢复验收。'}
    defects[-1]['additionalWindows'].append(upgrade_window)
    defects[-1]['relatedBatches'].append(label51)
    defects[-1]['detail']+=' '+fixed51_detail
    api.attach(items['BSH-02'],{**{k:v for k,v in run51.items() if k not in ('evidence','cases')},'round':8,'cases':run51['cases'],'detail':fixed51_detail},run51['evidence']+list(dict.fromkeys(c['xml'] for c in run51['cases'])))
    label58='round8-app-mutation-before-58'
    run58=api.jvm(L/(label58+'-junit/summary.json'))
    assert run58['totals']['tests']==7 and run58['totals']['failures']==1 and run58['totals']['errors']==0 and run58['exitCode']==1
    assert run58['sourceVerification']['checkedFiles']==1091
    meta58=api.load(L/(label58+'.json'))
    raw58=api.text(L/(label58+'.log'))
    for task in ('compileFreeDebugKotlin','compileFreeDebugUnitTestKotlin','testFreeDebugUnitTest'):
        assert '> Task :app:'+task+'\n' in raw58
    for xml in dict.fromkeys(c['xml'] for c in run58['cases']):
        stamp=api.ET.fromstring(api.text(R/xml)).attrib['timestamp']
        assert datetime.fromisoformat(meta58['startedAt']) <= datetime.fromisoformat(stamp.replace('Z','+00:00')) <= datetime.fromisoformat(meta58['finishedAt'])
    failed58=[c for c in run58['cases'] if not c['passed']]
    assert len(failed58)==1 and failed58[0]['class'].endswith('WebDavDeletionMigrationRaceRegressionTest') and 'AssertionError' in failed58[0]['failure']
    assert sum(c['passed'] and c['class'].endswith('WebDavRetargetAfterShelfFailureRegressionTest') for c in run58['cases'])==3
    mutation58_detail='Round8 #58 app三类fresh7例6PASS/1业务FAIL，1091限定输入无漂移。分组导入gate2/2（listing后旧路径拒绝、注册+shelf提交期间迁移等待）；旧#43 retarget3/3（第三目标、同目标重试、直接A→C）本次聚焦宿主通过，原43失败保留。删除2例1控制PASS/1竞态AssertionError：forget后迁移使B仍active且未排除，registration(A)=false；新增删除竞态修前证据，待修后回归，不提升94项或设备/完整UI。'
    deletion_window={'id':'delete-after-forget-migration-race','round':8,'batch':label58,'status':'confirmed_host_failure_fix_regression_pending','scope':'host_component_only','detail':mutation58_detail}
    retarget_window={'id':'third-target-after-shelf-failure','round':8,'batch':by_number[43]['label'],'afterBatch':label58,'status':'fixed_focused_host_passed_device_pending','scope':'host_component_only','detail':'#43第三目标原失败保留，#58 retarget3/3聚焦宿主通过，设备及完整durable验收待补。'}
    grouped_window={'id':'grouped-import-migration-gate','round':8,'batch':label58,'status':'focused_host_passed_device_pending','scope':'host_component_only','detail':'#58分组导入gate2/2宿主通过，非设备或全扫描。'}
    defects[-1]['additionalWindows'] += [deletion_window,retarget_window,grouped_window]
    defects[-1]['relatedBatches'].append(label58)
    defects[-1]['detail']+=' '+mutation58_detail
    api.attach(items['BSH-02'],{**{k:v for k,v in run58.items() if k not in ('evidence','cases')},'round':8,'cases':run58['cases'],'detail':mutation58_detail},run58['evidence']+list(dict.fromkeys(c['xml'] for c in run58['cases'])))
    for defect in defects:
        item=items[defect['relatedFindingId']]
        for previous in item.get('additionalDefects',[]):
            if previous['id']==defect['id'] and previous!=defect:
                api.add(item.setdefault('additionalDefectHistory',[]),previous)
        api.old.upsert(item.setdefault('additionalDefects',[]),defect,('id',))
        status='round7_new_defect_confirmed_fix_regression_pending' if defect['id']=='R7-WEBDAV-01' else 'round7_new_defect_host_fix_passed_device_pending'
        if item['status']!=status:
            api.add(item.setdefault('reviewHistory',[]),{'review':'round7','changes':{'status':{'before':item['status'],'after':status}}})
        item['status']=status
        item['currentAssessment']['detail']+=' Round7：'+defect['detail']+' 旧APK结论只适用于旧归档构建，MuMu完整界面未做。'
        item['currentAssessment']['completedWithinReportedScope']=False
    full=by_number.get(38)
    summary='Round7补充：三个确认缺陷R7-PB-01/PB-04、R7-EXT-01/EXT-02与R7-WEBDAV-01/BSH-02均仅宿主组件复现。#34播放2例1FAIL，#35坏registry3例1FAIL；#37播放修后5/5。C1仅收紧FileContents.query非空返回合同，#36 documentfile7/7；完成1项清理不等于全仓清理完成。WebDAV在#43确认新增缺陷，修后回归尚待完成。MuMu完整界面未做，旧APK不能代表Round7生产修改。'
    if full: summary+=f" #38播放完整批次实核{full['totals']}，exitCode={full['exitCode']}；仍只属于宿主组件。"
    else: summary+=' #38仍待归档，不记结果。'
    summary+=' #39扩展9例8PASS/1FAIL：原损坏registry三例全过，Safety直接cause类型断言失败且后续文件断言未执行，EXT02当时仍待回归；48限定输入无漂移。#40 WebDAV候选在新测试258行缺参数而编译失败，fresh测试0，未读取旧XML；1075限定输入无漂移。截至#40候选未确认。'
    summary+=' #41扩展9/9（原3例+Safety6例），48限定输入无漂移；Safety改查终端SerializationException，所有文件断言本次执行通过。#42两test任务强制重跑，15 suites共97/97（extension40+engine57），198限定输入无漂移。EXT02新增缺陷当前宿主修复通过、设备待验证；人工损坏registry不等于设备kill。#43 WebDAV三例2PASS/1业务FAIL，1075限定输入无漂移：shelf失败后改C导致配置/sources/current/shelf=C而Room/仓库cache/书签=B；直接A→C与同B重试通过。新增R7-WEBDAV-01关联原BSH-02，当前确认待修后回归；真实Room/磁盘shelf/SimpleCache加一次合成IOException，无网络/UI/设备。'
    summary+=' '+stale_detail+' 独立复核报告：[Round7修复回归审计](<parts/fix-regression-audit-round7.md>)。'
    summary+=' '+compile45_detail+' '+compile46_detail+' '+fixed47_detail+' '+compile48_detail
    model['round7Review']={'originalFindingCount':94,'additionalDefects':defects,'cleanupItems':[{'id':'C1','scope':'host_component_only','status':'passed','batch':by_number[36]['label'],'repositoryCleanupComplete':False}],'batches':[r['label'] for r in batches],'fullUiValidated':False,'allFindingsClosed':False,'auditLimitations':notes}
    cleanup_report=D/'parts/cleanup-reference-audit-round8.md'
    api.text(cleanup_report)
    cleanup_run=api.jvm(L/'round8-update-cleanup-c8-1-junit/summary.json')
    assert cleanup_run['totals']['tests']==13 and cleanup_run['totals']['failures']==0 and cleanup_run['exitCode']==0
    assert cleanup_run['sourceVerification']['checkedFiles']==95
    cleanup_detail='Round8 C8-1独立清理：UpdateNotifier仅去掉dispatcherProvider构造参数的private val，保留参数和scope初始化；update模块13/13 fresh宿主通过。95个限定输入无漂移，但不是全依赖闭包（documentfile未捕获），不证明全仓冻结或设备通过；app DI消费者编译尚待。原94项状态不因该清理改变，非全仓清理完成。静态报告保留其未实施时点语义，执行结论以本批归档为准。'
    model['round8Review']={'originalFindingCount':94,'cleanupItems':[{'id':'C8-1','batch':cleanup_run['label'],'status':'host_component_passed_app_di_pending','scope':'host_component_only','detail':cleanup_detail,'report':api.rel(cleanup_report),'repositoryCleanupComplete':False,'appDiCompileValidated':False,'fullDependencyClosureCaptured':False,'deviceValidated':False}],'allFindingsClosed':False}
    model['round8Review']['additionalWindows']=[{**window,'relatedFindingId':'BSH-02','relatedDefectId':'R7-WEBDAV-01'} for window in (cross_window,room_window,upgrade_window,deletion_window,retarget_window,grouped_window)]
    label52='round8-scanner-wiring-52'
    run52=api.jvm(L/(label52+'-junit/summary.json'))
    assert run52['totals']['tests']==6 and run52['totals']['failures']==0 and run52['totals']['errors']==0 and run52['exitCode']==0
    assert run52['sourceVerification']['checkedFiles']==335
    meta52=api.load(L/(label52+'.json'))
    assert '> Task :core:scanner:testDebugUnitTest\n' in api.text(L/(label52+'.log'))
    for xml in dict.fromkeys(c['xml'] for c in run52['cases']):
        stamp=api.ET.fromstring(api.text(R/xml)).attrib['timestamp']
        assert datetime.fromisoformat(meta52['startedAt']) <= datetime.fromisoformat(stamp.replace('Z','+00:00')) <= datetime.fromisoformat(meta52['finishedAt'])
    scanner52_detail='Round8 #52注册快照1例与MediaScanTrigger resolveScanFolders既有5例共6/6 fresh宿主PASS；scanner:testDebugUnitTest实际执行，两份XML06:24:55.565Z/06:24:55.570Z处于06:24:44.288933–06:25:22.104169 UTC运行窗口，335限定输入无漂移。仅既有注册快照及resolveScanFolders回归，不是实际gate取消证明；新增gate用例待后续独立批次，不提升完整SCN或设备状态。'
    registration52=[c for c in run52['cases'] if c['class'].endswith('ScannerRegistrationRegressionTest')]
    assert len(registration52)==1 and sum(c['class'].endswith('MediaScanTriggerTest') for c in run52['cases'])==5
    api.attach(items['SCN-04'],{**{k:v for k,v in run52.items() if k not in ('evidence','cases')},'round':8,'cases':registration52,'detail':scanner52_detail},run52['evidence']+list(dict.fromkeys(c['xml'] for c in registration52)))
    model['round8Review']['scannerRegression']={'batch':label52,'scope':'host_component_only','detail':scanner52_detail,'actualGateCancellationValidated':False,'fullScannerValidated':False,'deviceValidated':False}
    label53='round8-scanner-shared-gate-53'
    meta53=api.load(L/(label53+'.json'))
    raw53=api.text(L/(label53+'.log'))
    verify53=api.load(B/(label53+'-source-verification.json'))
    assert meta53['exitCode']==1 and ':core:scanner:compileDebugUnitTestKotlin FAILED' in raw53
    assert 'ScannerSharedGateRegressionTest.kt:137:9 Expression is unused' in raw53 and '-Werror' in raw53
    assert verify53['passed'] and not verify53['changed'] and verify53['checkedFiles']==336
    compile53_detail='Round8 #53 shared gate在scanner:compileDebugUnitTestKotlin因ScannerSharedGateRegressionTest第137行多余Unit Expression is unused及-Werror失败；运行06:29:39.618266–06:29:55.623245 UTC，freshTestsExecuted=0、junitRead=false，不读取或归档旧XML。336限定输入无漂移，不产生gate取消业务结论；lead报告已删多余Unit，待后续独立执行证据。'
    prerequisite53={'label':label53,'review':api.REVIEW,'round':8,'kind':'host_compile_prerequisite_failed','classification':'compile_failed_no_fresh_tests','exitCode':1,'freshTestsExecuted':0,'junitRead':False,'sourceVerification':verify53,'detail':compile53_detail,'evidence':[api.rel(L/(label53+'.json')),api.rel(L/(label53+'.log')),api.rel(B/(label53+'-source-verification.json'))]}
    api.BATCHES.append(prerequisite53)
    model['round8Review']['scannerRegression']['prerequisiteBatches']=[prerequisite53]
    label54='round8-scanner-shared-gate-54'
    run54=api.jvm(L/(label54+'-junit/summary.json'))
    assert run54['totals']['tests']==1 and run54['totals']['failures']==1 and run54['exitCode']==1
    assert len(run54['cases'])==1 and run54['cases'][0]['name']=='initializationError'
    assert run54['cases'][0]['failure'].count('should be void')==2
    assert run54['sourceVerification']['checkedFiles']==336
    run54['classification']='fixture_initialization_failed'
    run54['businessTestsExecuted']=0
    run54['junitRead']=True
    run54['cases'][0]['classification']='fixture_initialization_failed'
    init54_detail='Round8 #54 fresh XML06:58:33.478Z位于06:58:30.205133–06:58:44.053779 UTC运行窗；唯一JUnit记录initializationError，两方法should be void导致runner初始化失败。JUnit统计1失败，业务执行0，不是三个业务失败；336限定输入无漂移。fresh XML已独立归档并校验SHA。lead报告三test签名显式Unit，待后续执行，实际gate取消仍未证明。'
    run54['detail']=init54_detail
    model['round8Review']['scannerRegression']['initializationFailures']=[run54]
    label55='round8-scanner-shared-gate-55'
    run55=api.jvm(L/(label55+'-junit/summary.json'))
    assert run55['totals']['tests']==3 and run55['totals']['failures']==0 and run55['totals']['errors']==0 and run55['exitCode']==0
    assert run55['sourceVerification']['checkedFiles']==336
    assert '> Task :core:scanner:testDebugUnitTest\n' in api.text(L/(label55+'.log'))
    gate55_detail='Round8 #55 shared gate三例3/3 fresh宿主PASS，XML07:00:50.805Z处于07:00:47.612027–07:01:19.648178 UTC运行窗，scanner:testDebugUnitTest实际执行，336限定输入无漂移。真实Library/gate/Trigger验证cancel等待NonCancellable子任务收尾、recovery失败后普通重试及child失败后普通重试；scanner/shelf依赖含mock，仅这些宿主受控窗口通过，非全扫描或设备证明。#53编译失败与#54初始化失败历史保留。'
    run55['detail']=gate55_detail
    model['round8Review']['scannerRegression']['sharedGateRegression']=run55
    model['round8Review']['scannerRegression']['actualGateCancellationValidated']=True
    model['round8Review']['scannerRegression']['gateValidationScope']='focused_host_with_mock_scanner_shelf_dependencies'
    model['round8Review']['scannerRegression']['currentAssessment']=gate55_detail
    label56='round8-browse-wiring-56'
    meta56=api.load(L/(label56+'.json'))
    raw56=api.text(L/(label56+'.log'))
    verify56=api.load(B/(label56+'-source-verification.json'))
    assert meta56['exitCode']==0 and '> Task :features:webdav:testDebugUnitTest\n' in raw56
    assert verify56['passed'] and not verify56['changed'] and verify56['checkedFiles']==375
    browse56_detail='Round8 #56 Browse运行07:02:41.442296–07:03:18.309949 UTC exit0且test实际执行；会话曾实读Navigation4与ViewModel12均无失败，XML分别07:02:55.631Z/07:02:55.635Z，但未及时归档，归档时已被#57的07:05:39.941Z覆盖，运行窗断言拒绝。因此原始XML归档缺失，不计为可重读归档XML验证通过，不拿#57冒充#56。375原捕获输入无漂移；lead报告Durable测试在07:02:19捕获后、07:02:38运行前落位且清单漏捕，不能宣称完整冻结。后续重新捕获重跑必须独立登记，不覆盖本批限制。'
    run56={'label':label56,'review':api.REVIEW,'round':8,'kind':'host_run_xml_archive_missing','classification':'archived_metadata_only_xml_missing','exitCode':0,'junitRead':False,'originalXmlArchived':False,'sessionObservedTests':16,'fullInputFreezeVerified':False,'sourceVerification':verify56,'detail':browse56_detail,'evidence':[api.rel(L/(label56+'.json')),api.rel(L/(label56+'.log')),api.rel(B/(label56+'-source-verification.json'))]}
    api.BATCHES.append(run56)
    model['round8Review']['browseRegressionHistory']=[run56]
    label57='round8-durable-browse-57'
    run57=api.jvm(L/(label57+'-junit/summary.json'))
    raw57=api.text(L/(label57+'.log'))
    assert run57['totals']['tests']==16 and run57['totals']['failures']==0 and run57['totals']['errors']==0 and run57['exitCode']==1
    assert run57['sourceVerification']['checkedFiles']==376
    assert ':core:data:impl:compileDebugUnitTestKotlin FAILED' in raw57 and 'PowerAssert' in raw57 and '> Task :features:webdav:testDebugUnitTest\n' in raw57
    mixed57_detail='Round8 #57整体exit1，运行07:05:34.185045–07:06:03.107831 UTC；data impl因PowerAssert内部异常在测试编译阶段失败，Durable fresh0、junitRead=false，未读data旧XML。Browse --rerun实际执行，Navigation4+ViewModel12=16/16 fresh宿主PASS，XML07:05:39.941Z/07:05:40.293Z均在运行窗并独立归档。376限定输入含Durable且无漂移，仅列明范围，不扩大成全工作区冻结。保留#56漏捕/原XML缺档历史；本批不证明Durable、设备或完整UI通过。'
    run57['detail']=mixed57_detail
    run57['moduleResults']={'core:data:impl':{'classification':'compile_failed_no_fresh_tests','freshTestsExecuted':0,'junitRead':False},'features:webdav':{'classification':'focused_host_passed','freshTestsExecuted':16,'passed':16,'junitRead':True}}
    model['round8Review']['browseRegressionHistory'].append(run57)
    label59='round8-durable-room-59'
    run59=api.jvm(L/(label59+'-junit/summary.json'))
    assert run59['totals']['tests']==9 and run59['totals']['failures']==7 and run59['totals']['errors']==0 and run59['exitCode']==1
    assert run59['sourceVerification']['checkedFiles']==664
    failed59=[c for c in run59['cases'] if not c['passed']]
    assert len(failed59)==7 and all('SQLiteCantOpenDatabaseException' in c['failure'] for c in failed59)
    raw59=api.text(L/(label59+'.log'))
    meta59=api.load(L/(label59+'.json'))
    assert '> Task :core:data:impl:compileDebugUnitTestKotlin\n' in raw59 and '> Task :core:data:impl:testDebugUnitTest\n' in raw59
    for xml in dict.fromkeys(c['xml'] for c in run59['cases']):
        stamp=api.ET.fromstring(api.text(R/xml)).attrib['timestamp']
        assert datetime.fromisoformat(meta59['startedAt']) <= datetime.fromisoformat(stamp.replace('Z','+00:00')) <= datetime.fromisoformat(meta59['finishedAt'])
    durable59_detail='Round8 #59 Durable Room测试编译及test实际执行，消除#57 PowerAssert编译阻断；fresh9例2PASS/7FAIL，七例均SQLiteCantOpenDatabaseException at388，数据库打开失败待定位，不认定七个业务缺陷。运行07:13:32.313798–07:14:00.842079 UTC，XML07:13:39.394Z已归档，664限定输入无漂移。保留#57编译失败；不证明完整durable恢复、设备或UI通过。'
    run59['detail']=durable59_detail
    run59['classification']='database_open_failed_cause_pending'
    model['round8Review']['durableRegressionHistory']=[run59]
    model['round8Review']['regressionBatches']=[label49,label51,label52,label54,label55,label56,label57,label58,label59]
    import record_round8_followup
    followup=record_round8_followup.register(api,model,items)
    return followup+[summary,notes,cross_detail,compile50b_detail,fixed49_detail,room_detail,fixed51_detail,scanner52_detail,compile53_detail,init54_detail,gate55_detail,browse56_detail,mixed57_detail,mutation58_detail,durable59_detail,cleanup_detail+' 审查依据：[Round8清理引用报告](<parts/cleanup-reference-audit-round8.md>)。']
