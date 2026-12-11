"""Incremental Round6 ledger recovery. Reads archived evidence only; --apply writes four ledger documents and derived audit. No Gradle/ADB."""
from __future__ import annotations
import argparse,json,re,hashlib
from collections import Counter
from copy import deepcopy
from pathlib import Path
import xml.etree.ElementTree as ET
import record_reviewed_device_round5 as old
R,D,B,L=old.ROOT,old.DOC,old.BASE,old.LOG
REVIEW='reviewed-round6-through29-recovery-v1'
INPUTS={}; BATCHES=[]
def rel(p): return p.relative_to(R).as_posix()
def text(p):
 b=p.read_bytes(); INPUTS[rel(p)]={'path':rel(p),'bytes':len(b),'sha256':hashlib.sha256(b).hexdigest()}; return b.decode('utf-8-sig').replace('\r\n','\n')
def load(p): return json.loads(text(p))
def add(xs,x):
 if x not in xs: xs.append(x)
def attach(item,run,evidence,device=False):
 for p in evidence: add(item['deviceEvidence' if device else 'automatedEvidence'],p)
 field='deviceRuns' if device else 'automatedRuns'
 runs=item.setdefault(field,[])
 matches=[r for r in runs if r.get('review')==REVIEW and r.get('label')==run.get('label')]
 for previous in matches:
  if previous!=run: add(item.setdefault('registrationHistory',[]),{'field':field,'record':previous})
  runs.remove(previous)
 runs.append(run)
def token(s): return re.sub('[^a-z0-9]','',s.lower())
def mapped(name,cls,ids):
 n=token(name); found=[i for i in ids if n.startswith(token(i)) or n.startswith('control'+token(i))]
 if cls.endswith('WebDavUiRegressionDeviceTest') or '.webdav.' in cls:
  found += [i for i in ids if i.startswith('WEBDAV-UI-') and n.startswith('ui'+i[-2:])]
 special={'OnlineHlsContextRegressionDeviceTest':['OL-10'],'BookshelfSearchRemovalRegressionDeviceTest':['BSH-04'],'BookshelfSearchPlaybackRegressionDeviceTest':['BSH-07']}
 found+=special.get(cls.split('.')[-1],[])
 if cls.endswith('TianyiDriveListingRegressionTest') and 'shortPage' in name: found.append('CLOUD-02')
 if cls.endswith('SlowSafDeletionRegressionTest'): found.append('BSH-06')
 if cls.endswith('AutoEnableSleepTimerMinimalTest'): found.append('SV-02')
 if cls.endswith('BookOverviewViewModelTest') and 'online books render immediately' in name: found.append('PB-09')
 return set(found)
def classify(name,cls,failure,label):
 if not failure: return 'passed'
 if 'Session ID must be unique' in failure or 'KotlinReflectionInternalError' in failure or ('-16' in label and ('SV01' in name or 'systemOptions' in name or 'optionsBroadcast' in name)): return 'fixture_precondition_failed'
 if 'CoverSaverTest' in cls and 'round6-main-fixed-scanner-data-full-06'==label: return 'fixture_precondition_failed'
 if 'SlowSafDeletionRegressionTest' in cls: return 'fixture_precondition_failed'
 if '-19' in label and ('bsh04' in name.lower() or 'bsh07' in name.lower()): return 'legacy_fixture_contract_mismatch'
 if 'online books render immediately' in name: return 'legacy_duration_expectation_mismatch'
 if 'shortPage' in name: return 'controlled_protocol_probe_unconfirmed'
 if 'AutoEnableSleepTimerMinimalTest' in cls: return 'failure_under_fixture_diagnosis'
 return 'business_assertion_failed'
def device(path):
 label=path.stem; meta=load(path.with_suffix('.json')); raw=text(path)
 assert hashlib.sha256(path.read_bytes()).hexdigest()==meta['logSha256']
 cases,facts=old.parse_device(raw); assert facts['completeRun'],(label,facts)
 for c in cases: c['classification']=classify(c['test'],c['class'],c['failure'],label)
 rec={'label':label,'review':REVIEW,'kind':'device_component','installedApks':meta['installedApks'],**facts,'passedCount':sum(c['passed'] for c in cases),'evidence':[rel(path),rel(path.with_suffix('.json'))],'cases':cases}
 BATCHES.append(rec); return rec

def jvm(path):
 data=load(path); label=data['label']; meta=load(L/(label+'.json')); text(L/(label+'.log'))
 cases=[]; totals=Counter()
 for suite in data['suites']:
  if suite.get('executedWithinRunWindow') is False: continue
  p=R/suite['xml']; root=ET.fromstring(text(p))
  if suite.get('sha256'): assert INPUTS[rel(p)]['sha256']==suite['sha256']
  for key in ('tests','failures','errors','skipped'): totals[key]+=int(root.attrib.get(key,0))
  for c in root.findall('testcase'):
   failure=c.find('failure'); failure=c.find('error') if failure is None else failure
   detail='' if failure is None else failure.attrib.get('message','')+'\n'+(failure.text or '')
   cases.append({'class':root.attrib['name'],'name':c.attrib['name'],'passed':failure is None and c.find('skipped') is None,'classification':classify(c.attrib['name'],root.attrib['name'],detail,label),'failure':detail or None,'xml':rel(p)})
 expected=data.get('freshTotals',data)
 for k in ('tests','failures','errors'): assert totals[k]==expected[k],(label,k,totals,expected[k])
 rec={'label':label,'review':REVIEW,'kind':'host_component','totals':dict(totals),'exitCode':meta['exitCode'],'freshSuitesOnly':'freshTotals' in data,'otherSuitesNotNewPasses':data.get('otherSuites',0),'evidence':[rel(path),rel(L/(label+'.json')),rel(L/(label+'.log'))],'cases':cases}
 verify=B/(label+'-source-verification.json')
 if verify.exists():
  v=load(verify); assert v['passed'] and not v['changed']; rec['sourceVerification']=v; rec['evidence'].append(rel(verify))
 BATCHES.append(rec); return rec

def main():
 parser=argparse.ArgumentParser(); parser.add_argument('--apply',action='store_true'); parser.add_argument('--check-idempotency',action='store_true'); args=parser.parse_args()
 model=json.loads((D/'matrix.json').read_text(encoding='utf8')); before=deepcopy(model)
 findings=load(R/'docs/code-review-2026-12-07/findings.json')['findings']; items={x['id']:x for x in model['findings']}
 assert len(items)==len(model['findings'])==94 and list(items)==[x['id'] for x in findings]
 for f in findings:
  assert all(items[f['id']][k]==v for k,v in f.items())
 for p in ('integrated-device-round6-lead.md','extension-recovery-round6.md'): text(D/'parts'/p)
 baseline_names={i:{(run.get('suite',''),c.get('name',c.get('method',''))) for run in x.get('automatedRuns',[]) if run.get('review')!=REVIEW for c in run.get('cases',[])} for i,x in items.items()}
 for path in sorted(L.glob('device-round6*.txt')):
  if not any(key in path.stem for key in ('baseline-hls-rewind-buffering-03','baseline-migration-extension-02','baseline-real-provider-scanner-delete-01','baseline-system-options-hls-rewind-05','integrated-configured-dav-13','integrated-playback-ui-hls-rewind-14','integrated-provider-migration-15','integrated-widget-services-search-16','integrated-widget-sensor-preflight-17','integrated-data-online-context-18','integrated-shelf-webdav-cloud-19','recovery-playback-full-27')): continue
  if not path.with_suffix('.json').exists(): continue
  if not old.parse_device(path.read_text(encoding='utf8'))[0]: continue
  run=device(path)
  for i,item in items.items():
   selected=[c for c in run['cases'] if i in mapped(c['test'],c['class'],items)]
   if selected: attach(item,{**{k:v for k,v in run.items() if k not in ('evidence','cases')},'cases':selected},run['evidence'],True)
 for path in sorted(L.glob('round6*-junit/summary.json')):
  number=re.search(r'-(\d+)-junit$',path.parent.name)
  if not number or int(number[1])>33: continue
  run=jvm(path)
  for i,item in items.items():
   selected=[c for c in run['cases'] if i in mapped(c['name'],c['class'],items) or (c['class'],c['name']) in baseline_names[i]]
   if selected: attach(item,{**{k:v for k,v in run.items() if k not in ('evidence','cases')},'cases':selected},run['evidence']+list(dict.fromkeys(c['xml'] for c in selected)))
 for label in ('device-round6-baseline-stable-teardown-04','device-round6-integrated-stable-teardown-12'):
  folder=B/label; meta=load(folder/'run.json'); raw=text(folder/'instrumentation.txt'); cases,facts=old.parse_device(raw)
  evidence=[rel(folder/'run.json'),rel(folder/'instrumentation.txt')]
  for name in ('app-installed-sha256.txt','test-installed-sha256.txt'):
   text(folder/name); evidence.append(rel(folder/name))
  trace=L/'round6-stable-teardown-four-links-01.txt' if 'baseline' in label else folder/'teardown-tag-logcat.txt'
  text(trace); evidence.append(rel(trace))
  rec={'label':label,'review':REVIEW,'kind':'actual_service_teardown','passed':meta['runnerReportedPass'],'watchdogTriggered':meta['watchdogTriggered'],**facts,'cases':cases,'evidence':evidence}
  attach(items['PB-01'],{k:v for k,v in rec.items() if k!='evidence'},evidence,True); BATCHES.append(rec)
 for folder in sorted(L.glob('EXT02-crash-*')):
  p=folder/'controller.json'
  if not p.exists(): continue
  c=load(p); evidence=[rel(p)]
  for name in ('prepare.txt','reopen.txt','reopen-passed.json','checkpoint-snapshot.json','reopen-after-snapshot.json'):
   q=folder/name
   if q.exists(): text(q); evidence.append(rel(q))
  rec={'label':folder.name,'review':REVIEW,'kind':'extension_process_recovery','mode':c.get('mode'),'outcome':c.get('classification'), 'passed':c.get('passed'), 'waitingMethodCountsAsPass':c.get('waitingMethodCountsAsPass'), 'postStopExportVerified':c.get('postStopExportVerified'), 'reopenRunner':c.get('reopenRunner'), 'reopenReport':c.get('reopenReport'), 'evidence':evidence}
  attach(items['EXT-02'],{k:v for k,v in rec.items() if k!='evidence'},evidence,True); BATCHES.append(rec)
 for label in ('round6-main-fixed-scanner-data-full-05','device-round6-integrated-build-11','round6-recovery-integrated-build-26'):
  p=L/(label+'.json'); meta=load(p); text(L/(label+'.log'))
  BATCHES.append({'label':label,'kind':'build_or_task_prerequisite','exitCode':meta['exitCode'],'evidence':[rel(p),rel(L/(label+'.log'))]})
 fixed=old.FIXED; host=old.HOST_FIXED
 device_ids='SCN-03 SCN-05 PB-01 PB-02 PB-03 PB-04 PB-05 PB-06 PB-07 PB-08 PB-09 BSH-01 BSH-02 BSH-03 BSH-05 BSH-06 BSH-07 PUI-01 PUI-02 PUI-03 PUI-04 PUI-05 PUI-06 PUI-07 SET-02 SHUI-01 SHUI-02 SHUI-04 SV-01 SV-02 SV-03 SV-04 WEBDAV-UI-01 WEBDAV-UI-04'.split()
 host_ids=['SCN-'+f'{n:02}' for n in (1,2,4,6,7,8,9,10,11,12)]+['WEBDAV-UI-'+f'{n:02}' for n in (2,3,5,6,7,8)]+['SET-03']
 special={
 'PB-01':'真实Service销毁旧实现：活动媒体稳定、STOP后独立SQLite提交、Main阻塞栈与待恢复队列齐备；#12同场景提交后Main响应并DESTROY_COMPLETED，watchdog=false。旧不稳定前置失败保留。',
 'PB-07':'#14设备仍错误请求c1；#20真实ExoPlayer加载管线2控制PASS/1目标FAIL。暂停在线setMediaItems前stop后，原3例#21/#22全绿；新app 6f2d、同test 01ea的#27完整原播放八例8/8 PASS。不是只重跑单例。',
 'EXT-02':'baseline与e5f4均在两次rename完成/v2 registry提交前真实进程中断后fresh QuickJS old.js ENOENT。新6f2d同test01ea先healthy bed753通过，再a0a9中断→旧PID消失→导出→新PID恢复registry/live v1及fresh QuickJS通过。#25扩展31+引擎57全部通过；#21 MockK前置失败保留。仅该设备窗口闭环，非断电/全部kill窗口。',
 'CLOUD-02':'错误folder/file数组修后设备通过；受控total=101短页探针在#19/#28/#29/#33仍失败（实际1）。真实厂商count/短页合同未确认，不改oracle或猜协议换绿；保留未完成。',
 'BSH-04':'#19旧未绑定协调器隔离service夹具两失败保留；同store正式协调器按钮两例通过。未将旧例改写PASS，完整应用入口另待。',
 'BSH-07':'#19旧callback仅记ID再playPause，与正式VM pending token/controller handoff合同不符，旧失败保留；#16 VM→Controller→VoicePlayer→独立Session四例通过，非正式Service与完整导航E2E。',
 'BSH-06':'真实SAF健康与慢删除#15两例通过；#29两Robolectric方法在exists前置失败，未进入ViewModel；#32修正夹具后SAF2及OverviewVM16合计18/18通过，旧失败保留。',
 'PB-09':'#27真实播放器未知时长可超过30分钟；#29 BookOverview旧duration期望与当前未知时长合同不符，旧断言保留，#32修正后OverviewVM16/16通过。',
 'SV-02':'#17真实进程时区变更两方向及健康控制通过；#29旧UTC夜间fixture失败，#31按当前系统时区构造夜间fixture后睡眠完整15/15通过；旧失败保留。',
 'DATA-02':'仓库并发设备#18通过；scanner真实生产调用链宿主#08 MediaScannerConcurrencyRegressionTest通过，补足此前scanner修后缺口；未据此宣称设备完整扫描E2E。',
 'OL-10':'#18 chapter上下文HLS三例通过，#22真实HLS factory上下文测试通过；旧单参无上下文合同红保留，不借最后Cookie。真实厂商CDN全链未验证。',
 'SHUI-02':'旧中文业务红与英文显示前置失败保留；round6迁移/扩展基线取得中英文有效红，#15中英文与Android QuickJS健康控制3/3通过。',
 'APP-02':'真实Windows脚本10场景及重复调用闭环；仅host脚本，不属于Android设备流程。',
 }
 for i,item in items.items():
  status=fixed if i in device_ids else host if i in host_ids else item['status']
  if i=='DATA-02': status='fixed_repository_device_and_scanner_host_regression_passed_full_chain_pending'
  current=special.get(i,'所列设备组件场景已通过；完整应用入口、真实账户/网络条件及全量检查的限度仍保留。' if status==fixed else '所列宿主组件修后回归已通过；设备与完整应用流程仍待补。' if status==host else '沿用已有逐项证据与限制；本轮未将未覆盖范围升级为通过。')
  if i in device_ids or i in host_ids:
   runs=item.get('deviceRuns' if i in device_ids else 'automatedRuns',[])
   assert any(r.get('review')==REVIEW and (r.get('passed') or any(c.get('passed') for c in r.get('cases',[]))) for r in runs),(i,'missing fresh pass attachment')
  if item['status']!=status:
   if not item['status'].startswith('round7_'): add(item.setdefault('reviewHistory',[]),{'review':REVIEW,'changes':{'status':{'before':item['status'],'after':status}}})
   item['status']=status
  if item.get('fixReadiness') and (i in device_ids or i in host_ids or i=='DATA-02'):
   add(item.setdefault('fixReadinessHistory',[]),item['fixReadiness'])
   item.pop('fixReadiness')
  item['currentAssessment']={'review':REVIEW,'detail':current,'completedWithinReportedScope':i!='CLOUD-02','fullFindingClosed':i=='APP-02','historyNote':'旧regression/limits/fixReadinessHistory按原截止点保留；当前评估不删除历史红或前置失败。'}
 assert any(r.get('label')=='round6-final-unit-continue-33' and any(c.get('classification')=='controlled_protocol_probe_unconfirmed' for c in r.get('cases',[])) for r in items['CLOUD-02']['automatedRuns'])
 import sys
 import record_round7_supplement
 round7_summary=record_round7_supplement.register(sys.modules[__name__],model,items,args.apply)
 # Record persisted states only; registration stages rebuild older cutoffs.
 for previous in before['findings']:
  now=items[previous['id']]
  history=deepcopy(previous.get('reviewHistory',[]))
  for entry in now.get('reviewHistory',[]):
   if entry in history: continue
   changes={k:v for k,v in entry.get('changes',{}).items() if k!='status'}
   if changes: add(history,{**entry,'changes':changes})
  if previous['status']!=now['status']:
   add(history,{'review':REVIEW,'changes':{'status':{'before':previous['status'],'after':now['status']}}})
  if history or 'reviewHistory' in now: now['reviewHistory']=history
 for batch in BATCHES:
  old.upsert(model.setdefault('reviewedEvidenceBatches',[]),{k:v for k,v in batch.items() if k not in ('cases','reopenReport')},('label','review'))
 counts=dict(sorted(Counter(x['status'] for x in items.values()).items()))
 host_pending=[i for i,x in items.items() if x['status']==host]
 model['ledgerReview']={'review':REVIEW,'evidenceCutoffUtc':'2026-12-07T04:07:26.854222+00:00','supplements':['round6-cloud-session-focused-30','round6-sleep-cloud-modules-31','round6-overview-fixtures-focused-32','round6-final-unit-continue-33'],'findings':94,'statusCounts':counts,'completionClaim':False,'evidenceIndex':rel(D/'evidence-index-round6.md'),'unfinishedProtocolIds':['CLOUD-02'],'hostOnlyOrDevicePendingIds':host_pending,'fullyClosedIds':['APP-02'],'notFullyClosedIds':[i for i in items if i!='APP-02'],'notes':['核心截止#29，另纳父代理明确补交#30/#31/#32/#33；方法数不等于发现数。','旧limits和regression按原截止点保留，当前结论见currentAssessment。','PB07完整设备八例与EXT02指定进程中断窗口已过；组件通过不等于完整应用E2E。','全量voiceUnitTest未全绿，CLOUD02及剩余夹具/合同回归须另记。']}
 for previous in before['findings']:
  now=items[previous['id']]
  for field in ('deviceEvidence','automatedEvidence','limits','deviceRuns','automatedRuns'):
   history=[h['record'] for h in now.get('registrationHistory',[]) if h['field']==field]
   assert all(v in now.get(field,[]) or v in history for v in previous.get(field,[])),(previous['id'],field)
  for field in ('deviceRuns','automatedRuns'):
   keys=[r.get('label') for r in now.get(field,[]) if r.get('review')==REVIEW]
   assert len(keys)==len(set(keys)),(previous['id'],field,'duplicate review label')
 for item in items.values():
  for p in item['deviceEvidence']+item['automatedEvidence']: assert (R/p).is_file(),(item['id'],p)
 labels=dict(old.STATUS_LABELS); labels['fixed_repository_device_and_scanner_host_regression_passed_full_chain_pending']='仓库设备及scanner宿主回归通过，完整链待补'
 table=['| 精确状态 | 项数 |','|---|---:|']+[f'| `{s}` | {n} |' for s,n in counts.items()]
 summary=['本次台账以#29（2026-12-07 12:07:26，Asia/Shanghai）为主要截止，另纳#30/#31/#32/#33已归档补充。94项均与原findings一一对应；不是94项全闭环。','',*table,'',f'明确仍未确认的协议项：**CLOUD-02**。只有宿主组件证据、设备/完整链待补的{len(host_pending)}项：'+', '.join(host_pending)+'。','', 'APP-02开发脚本在其host范围闭环；其余93项不宣称完整发现结案。设备组件通过仍保留逐项limits；DATA-02为仓库设备＋scanner宿主组合证据，OL-10保留旧无上下文合同与真实CDN限制。','', '**PB07**：#14设备业务红、#20真实Exo管线红保留；最小修复后#21三例及#22完整模块通过，#27同test APK完整原播放八例8/8通过。**EXT02**：baseline与旧整合APK新进程old.js ENOENT红保留；新APK先healthy再真实force-stop、先导出后新PID恢复，registry/live v1及fresh Android QuickJS通过。只覆盖两次rename后/v2 registry提交前窗口，等待中被杀方法不算PASS。','', '#28 fresh346=345PASS/1FAIL；#29 fresh480=475PASS/5FAIL，另有cloudDrive测试编译前置失败。旧XML/UP-TO-DATE/NO-SOURCE不赋予新PASS。#29五失败分别为CLOUD02受控count101、两SAF exists前置、旧PB09时长期望、睡眠时区fixture。#30 cloudSession5/5；#31睡眠15/15＋cloudDrive25/25修正夹具后全模块通过；旧失败与编译错误保留。#32修正后SAF2＋OverviewVM16共18/18通过。#33新执行211例=210PASS/1FAIL（overview196/196，天翼14/15），32fresh suites；204旧suites不计新执行，extension-engine:test为UP-TO-DATE。1086输入无漂移；唯一失败仍为CLOUD02短页探针，不能宣称voiceUnitTest全绿。','', 'BSH04/07旧隔离装配合同失败保留；新同store协调器/VM→Controller→VoicePlayer→独立Session组件链通过，非完整正式导航/Service E2E。真实厂商账户/CDN/计费网络不从合成组件用例推断。']
 summary=round7_summary+['']+summary
 matrix=['# 94项验证矩阵','',*summary,'','详见 [JSON台账](<matrix.json>)、[本轮证据索引](<evidence-index-round6.md>)。历史regression与limits保留原截止语义，currentAssessment为当前评估。','','| ID | 级别 | 精确状态 | 当前评估 |','|---|---|---|---|']
 for i,x in items.items(): matrix.append(f'| [{i}](<matrix.json>) | {x["severity"]} | `{x["status"]}` | {x["currentAssessment"]["detail"].replace("|","/")} |')
 matrix='\n'.join(matrix)+'\n'
 index=['# Round6实核证据索引','',*summary,'','登记器只读取归档、更新四份台账及派生核验；没有运行Gradle/ADB或修改源码/测试/parts。原始raw与XML优先于shell退出码。仅解析timestamp-qualified fresh XML；历史文件保留而不计新执行。','','| 批次 | 类型 | 实测统计/结果 | 证据 |','|---|---|---|---|']
 for b in BATCHES:
  result=b.get('totals',{'reported':b.get('reportedCount'),'passed':b.get('passedCount',b.get('passed')),'exitCode':b.get('exitCode'),'outcome':b.get('outcome')})
  index.append(f'| {b["label"]} | {b["kind"]} | `{json.dumps(result,ensure_ascii=False)}` | '+', '.join(old.md_link(p) for p in b['evidence'])+' |')
 index+=['','输入哈希只证明归档完整性，不扩大业务覆盖。以下为本登记器实际读取/解析的输入：','','| 输入 | bytes | SHA-256 |','|---|---:|---|']
 index += [f'| {old.md_link(p)} | {v["bytes"]} | `{v["sha256"]}` |' for p,v in sorted(INPUTS.items())]
 index='\n'.join(index)+'\n'
 readme=(D/'README.md').read_text(encoding='utf8'); start='<!-- LEDGER-RECOVERY-START -->'; end='<!-- LEDGER-RECOVERY-END -->'
 block=start+'\n## 当前实核结果\n\n'+'\n'.join(summary)+'\n\n详见 [矩阵](<matrix.md>)、[JSON](<matrix.json>)、[Round6索引](<evidence-index-round6.md>)。\n\n以下为旧截止点的历史记录；其中“待执行/未确认”不代替上方当前评估。\n'+end
 if start in readme: readme=re.sub(re.escape(start)+r'.*?'+re.escape(end),lambda _:block,readme,flags=re.S)
 else: readme=readme.replace('# 验证与修复工作记录','# 验证与修复工作记录\n\n'+block,1)
 outputs={'matrix.json':json.dumps(model,ensure_ascii=False,indent=2)+'\n','matrix.md':matrix,'README.md':readme,'evidence-index-round6.md':index}
 for name,content in outputs.items():
  if name.endswith('.md'):
   for target in re.findall(r'\]\(<?([^)>]+)>?\)',content):
    if '://' not in target:
     assert target.split('#')[0] in outputs or (D/target.split('#')[0]).exists(),(name,target)
 rows=re.findall(r'^\| \[([^]]+)\]\(<matrix.json>\) \| [^|]+ \| `([^`]+)`',matrix,re.M)
 assert rows==[(i,x['status']) for i,x in items.items()]
 audit={'review':REVIEW,'findings':94,'uniqueIds':len(items),'originalFieldsPreserved':True,'historicalRunsAndEvidencePreserved':True,'allEvidencePathsExist':True,'markdownLinksExist':True,'jsonMarkdownStatesMatch':True,'statusCounts':counts,'hostOnlyOrDevicePendingIds':host_pending,'notFullyClosedIds':[i for i in items if i!='APP-02'],'reviewedBatches':len(BATCHES),'reviewedInputs':len(INPUTS),'outputSha256':{n:hashlib.sha256(c.encode()).hexdigest() for n,c in outputs.items()}}
 if args.check_idempotency:
  assert not args.apply
  assert all((D/n).read_text(encoding='utf8')==c for n,c in outputs.items()),'outputs would change'
  audit['idempotent']=True
 if args.apply:
  for n,c in outputs.items(): (D/n).write_text(c,encoding='utf8')
  (D/'evidence/ledger-recovery-validation.json').write_text(json.dumps(audit,ensure_ascii=False,indent=2)+'\n',encoding='utf8')
 print(json.dumps(audit,ensure_ascii=False,indent=2))
if __name__=='__main__': main()
