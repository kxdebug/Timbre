from pathlib import Path
import json, shutil, hashlib
root=Path(__file__).resolve().parents[3]
src=Path('C:/Users/11754/AppData/Local/Temp/source-verify-regression-5axkqxco')
dst=root/'.device-validation/review-fixes-20261207/logs/source-verify-tool-regression-7'
assert not dst.exists(), 'Archive exists; inspect instead of overwrite'
report=json.loads((src/'results.json').read_text())
assert report['passed'] and len(report['cases'])==7
dst.mkdir()
shutil.copyfile(src/'results.json',dst/'results.json')
for case in report['cases']:
    name=case['case']
    target=dst/name
    target.mkdir()
    for file in (src/name/'.device-validation/review-fixes-20261207').glob('*.json'):
        shutil.copyfile(file,target/file.name)
    shutil.copyfile(src/name/'docs/validation-2026-12-07/tools/capture_source_inputs.py',target/'capture_source_inputs.py')
tool=root/'docs/validation-2026-12-07/tools/capture_source_inputs.py'
sha=lambda p:hashlib.sha256(p.read_bytes()).hexdigest()
assert all(sha(dst/c['case']/'capture_source_inputs.py')==sha(tool) for c in report['cases'])
manifest={'tool':tool.relative_to(root).as_posix(),'toolSha256':sha(tool),'cases':7,'passed':True,'files':{p.relative_to(dst).as_posix():sha(p) for p in dst.rglob('*') if p.is_file()}}
(dst/'manifest.json').write_text(json.dumps(manifest,indent=2))
print(json.dumps(manifest,indent=2))
