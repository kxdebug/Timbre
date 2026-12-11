"""Register archived Round8 #63–66 build prerequisites without business passes."""
from copy import deepcopy
import hashlib
import re


def register(api, model, items) -> list[str]:
    R = api.R
    B = R / '.device-validation/review-fixes-20261207'
    L = B / 'logs'
    before = deepcopy(items)
    runs = []
    notes = []
    compile_task = ':app:compileFreeDebugAndroidTestKotlin'
    package = 'app.timbre.audiobook.validation'
    for number in (63, 64, 65, 66):
        label = f'round8-device-lifecycle-{number}' if number < 66 else 'round8-validation-build-66'
        metadata_path = L / (label + '.json')
        log_path = L / (label + '.log')
        inputs_path = B / (label + '-source-inputs.json')
        verification_path = B / (label + '-source-verification.json')
        metadata = api.load(metadata_path)
        raw = api.text(log_path)
        source_inputs = api.load(inputs_path)
        verification = api.load(verification_path)
        count = len(source_inputs['files'])
        assert len({entry['path'] for entry in source_inputs['files']}) == count
        assert count == (1114 if number == 66 else 1097)
        assert verification['sourceInputs'] == api.rel(inputs_path)
        assert verification['checkedFiles'] == count and verification['passed'] is True
        assert all(verification[key] == [] for key in ('changed', 'added', 'removed'))
        assert metadata['log'] == api.rel(log_path)
        assert metadata['exitCode'] == (1 if number in (63, 64) else 0)
        command = metadata['command']
        rec = {
            'review': api.REVIEW, 'round': 8, 'label': label,
            'kind': 'build_or_task_prerequisite', 'exitCode': metadata['exitCode'],
            'startedAt': metadata['startedAt'], 'finishedAt': metadata['finishedAt'],
            'command': command, 'sourceVerification': verification,
            'sourceInputCount': count, 'freshTestsExecuted': 0,
            'businessTestsExecuted': 0, 'deviceBusinessTestsExecuted': 0,
            'junitRead': False, 'countsAsBusinessPass': False,
            'evidence': [api.rel(path) for path in (metadata_path, log_path, inputs_path, verification_path)],
        }
        if number == 63:
            assert compile_task in command
            split = command.index('-Pvoice')
            assert command[split + 1] == '.applicationId=' + package
            assert "Task '.applicationId=" + package + "' not found" in raw
            assert 'BUILD FAILED' in raw
            assert all(line.startswith('> Task :plugins:') for line in raw.splitlines() if line.startswith('> Task :'))
            rec.update(classification='powershell_argument_split_before_business_compilation', businessCompilationEntered=False)
            note = f'Round8 #63 PowerShell将-Pvoice.applicationId拆为-Pvoice与.applicationId={package}，Gradle任务选择失败exit1，未进入业务编译，业务执行0、junitRead=false；{count}输入verify通过且changed/added/removed全空，不读取旧XML赋PASS。'
        elif number == 64:
            assert compile_task in command and '-Pvoice.applicationId=' + package in command
            assert '> Task ' + compile_task + ' FAILED\n' in raw
            assert 'warnings found and -Werror specified' in raw and 'BUILD FAILED' in raw
            warnings = re.findall(r"^e: file:///(.+?\.kt):(\d+):(\d+) Unused return value of '(ownJob|ownScope)'\.", raw, re.M)
            warning_counts = {name: sum(row[3] == name for row in warnings) for name in ('ownJob', 'ownScope')}
            assert len(warnings) == 20 and warning_counts == {'ownJob': 14, 'ownScope': 6}
            rec.update(classification='android_test_compile_failed_werror_unused_return_value', warningCount=len(warnings), warningCounts=warning_counts,
                       warnings=[{'file': row[0], 'line': int(row[1]), 'column': int(row[2]), 'function': row[3]} for row in warnings])
            note = f'Round8 #64 AndroidTest测试编译因ownJob返回值{warning_counts["ownJob"]}处、ownScope返回值{warning_counts["ownScope"]}处未使用，共{len(warnings)}处告警被-Werror阻断exit1；业务执行0、junitRead=false，保留编译失败，不读取旧XML赋PASS；{count}输入verify通过且changed/added/removed全空。'
        elif number == 65:
            assert compile_task in command and '-Pvoice.applicationId=' + package in command
            assert '> Task ' + compile_task + '\n' in raw and 'BUILD SUCCESSFUL' in raw
            assert ' FAILED' not in raw and 'Unused return value' not in raw
            rec.update(classification='android_test_compile_passed_no_business_execution', compilePassed=True)
            note = f'Round8 #65 修正ownJob/ownScope返回值告警后，:app:compileFreeDebugAndroidTestKotlin实际编译PASS、exit0；{count}输入verify通过且changed/added/removed全空；仅AndroidTest编译通过，业务执行0、junitRead=false，不计设备业务PASS，#63/#64历史失败保留。'
        else:
            assert '-Pvoice.applicationId=' + package in command
            for task in (':app:assembleFreeDebug', ':app:assembleFreeDebugAndroidTest'):
                assert task in command and '> Task ' + task + '\n' in raw
            assert 'BUILD SUCCESSFUL' in raw and ' FAILED' not in raw
            artifacts_path = B / 'round8-validation-66-artifacts.json'
            install_path = L / 'round8-validation-66-install.json'
            artifacts = api.load(artifacts_path)
            install = api.load(install_path)
            assert artifacts['buildMetadata'] == api.rel(metadata_path)
            fields = ('path', 'bytes', 'sha256')
            assert [{key: entry[key] for key in fields} for entry in artifacts['files']] == source_inputs['files']
            assert install['passed'] is True and all(entry['exitCode'] == 0 for entry in install['commands'])
            archived = {entry['kind']: entry for entry in artifacts['artifacts']}
            installed = {entry['kind']: entry for entry in install['artifacts']}
            assert len(artifacts['artifacts']) == len(install['artifacts']) == 2
            assert set(archived) == set(installed) == {'app', 'androidTest'}
            rec['evidence'].extend([api.rel(artifacts_path), api.rel(install_path)])

            def binary_hash(path):
                content = path.read_bytes()
                digest = hashlib.sha256(content).hexdigest()
                api.INPUTS[api.rel(path)] = {'path': api.rel(path), 'bytes': len(content), 'sha256': digest}
                rec['evidence'].append(api.rel(path))
                return len(content), digest

            _, archive_hash = binary_hash(R / artifacts['sourceArchive'])
            assert archive_hash == artifacts['sourceArchiveSha256']
            for kind, artifact in archived.items():
                installed_artifact = installed[kind]
                expected_package = package + ('.test' if kind == 'androidTest' else '')
                assert artifact['package'] == installed_artifact['package'] == expected_package
                assert all(artifact[key] == installed_artifact[key] for key in ('path', 'sha256'))
                size, digest = binary_hash(R / artifact['path'])
                assert size == artifact['bytes'] and digest == artifact['sha256'] == installed_artifact['installedSha256']
                assert installed_artifact['definedClassCount'] > 0 and installed_artifact['requiredClassDefinitionsPresent']
                badging_path = R / artifact['badging']
                assert api.text(badging_path).startswith("package: name='" + expected_package + "'")
                rec['evidence'].append(api.rel(badging_path))
                commands = [entry for entry in install['commands'] if 'install' in entry['command'] and entry['command'][-1].replace('\\', '/').endswith('/' + artifact['path'])]
                assert len(commands) == 1 and 'Success' in commands[0]['stdout']
                assert any('sha256sum' in entry['command'] and entry['command'][-1] == installed_artifact['installedPath'] and entry['stdout'].split() == [digest, installed_artifact['installedPath']] for entry in install['commands'])
            rec.update(classification='isolated_validation_assemble_and_install_hash_verified_no_business_execution',
                       buildPassed=True, archivedArtifacts=artifacts['artifacts'], installedArtifacts=install['artifacts'],
                       sourceArchive=artifacts['sourceArchive'], sourceArchiveSha256=archive_hash, installationHashVerified=True)
            note = f'Round8 #66 隔离包{package}的app与AndroidTest assemble均成功、exit0；{count}输入verify通过且changed/added/removed全空，源码归档清单与构建输入一致，源码ZIP及两APK实读哈希核对，app/test安装成功且设备安装哈希分别为{archived["app"]["sha256"]}/{archived["androidTest"]["sha256"]}；仅构建、归档及安装身份验证，业务执行0、junitRead=false，不计设备业务PASS。'
        rec['detail'] = note
        runs.append(rec)
        notes.append(note)
    history = model.setdefault('round8Review', {}).setdefault('buildPrerequisiteHistory', [])
    for rec in runs:
        for records in (api.BATCHES, history):
            matches = [index for index, previous in enumerate(records) if previous.get('review') == api.REVIEW and previous.get('label') == rec['label']]
            assert len(matches) <= 1
            if matches:
                records[matches[0]] = deepcopy(rec)
            else:
                records.append(deepcopy(rec))
    assert items == before
    return notes
