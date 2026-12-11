"""Read-only evidence inventory for ledger recovery; no build/device operations."""
from pathlib import Path
import json,re,sys
sys.path.insert(0,str(Path(__file__).parent))
import record_reviewed_device_round5 as old
R=old.ROOT; B=old.BASE; L=old.LOG
out=[]
m=json.loads((old.DOC/'matrix.json').read_text(encoding='utf8'))
out += ['STATES']+[f"{x['id']} {x['status']}" for x in m['findings']]
for p in sorted(L.glob('device-round6*.txt')):
 cases,facts=old.parse_device(p.read_text(encoding='utf8'))
 if not cases: continue
 out += ['\nDEVICE '+p.stem+' '+str(facts)]
 out += [f"{c['passed']} {c['class'].split('.')[-1]} {c['test']}" for c in cases]
for p in sorted(L.glob('round6*-junit/summary.json')):
 d=json.loads(p.read_text(encoding='utf8')); out+=['\nJVM '+p.parent.name+' '+str(d.get('freshTotals', {k:d.get(k) for k in ('tests','failures','errors')}))]
 for s in d['suites']:
  if s.get('executedWithinRunWindow') is False: continue
  import xml.etree.ElementTree as E
  r=E.parse(R/s['xml']).getroot()
  out += [r.attrib.get('name','')+' '+str({k:r.attrib.get(k) for k in ('tests','failures','errors')})]
  out += [f"  {c.attrib['name']} FAILURE={(c.find('failure').attrib.get('message','') if c.find('failure') is not None else '')[:250]}" for c in r.findall('testcase') if re.search(r'(PB|SCN|BSH|PUI|SV|SHUI|WD|SET|DATA|EXT|OL)[ _-]?\d',c.attrib['name'],re.I) or c.find('failure') is not None]
(old.DOC/'evidence/ledger-recovery-inventory.txt').write_text('\n'.join(out),encoding='utf8')
print(len(out))
