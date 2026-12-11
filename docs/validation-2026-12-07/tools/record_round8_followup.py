from datetime import datetime


def register(api, model, items):
    R=api.R
    L=R/'.device-validation/review-fixes-20261207/logs'
    descriptions={
        60:'Round8 #60 Durable Room fresh9/9宿主通过，覆盖冲突回滚、重开intent、精确重放与ack身份校验；保留#59数据库打开失败及#57编译失败。不等于断电、设备或完整UI恢复验收。',
        61:'Round8 #61整体exit1：app测试编译因PostCommit242与StageRecovery229冗余Unit Expression is unused及-Werror失败，app业务执行0、junitRead=false，不读旧app XML；bookOverview SAF实际fresh2/2宿主通过，仅健康删除及注入Main线程慢查询窗口。',
        62:'Round8 #62 app实际fresh28/28宿主通过：删除竞态15、post-commit6、stage recovery7。#58 forget后迁移失败窗口修后通过，保留原业务失败；取消、部分提交、重开恢复仅聚焦宿主受控窗口，不外推设备、网络或完整UI，原94项状态不变。',
    }
    runs={}
    for n,label,count,inputs,exit_code,task in [
        (60,'round8-durable-room-60',9,665,0,'core:data:impl:testDebugUnitTest'),
        (61,'round8-deletion-stage-61',2,1095,1,'features:bookOverview:testDebugUnitTest'),
        (62,'round8-deletion-stage-62',28,1095,0,'app:testFreeDebugUnitTest'),
    ]:
        run=api.jvm(L/(label+'-junit/summary.json'))
        assert run['totals']['tests']==count and run['totals']['failures']==0 and run['totals']['errors']==0 and run['exitCode']==exit_code
        verification=run['sourceVerification']
        assert verification['checkedFiles']==inputs and verification['passed']
        assert all(verification[k]==[] for k in ('changed','added','removed'))
        raw=api.text(L/(label+'.log'))
        assert '> Task :'+task+'\n' in raw
        meta=api.load(L/(label+'.json'))
        for xml in dict.fromkeys(c['xml'] for c in run['cases']):
            stamp=api.ET.fromstring(api.text(R/xml)).attrib['timestamp']
            assert datetime.fromisoformat(meta['startedAt']) <= datetime.fromisoformat(stamp.replace('Z','+00:00')) <= datetime.fromisoformat(meta['finishedAt'])
        if n==61:
            assert ':app:compileFreeDebugUnitTestKotlin FAILED' in raw
            assert 'WebDavDurablePostCommitRegressionTest.kt:242:9 Expression is unused' in raw
            assert 'WebDavDurableStageRecoveryRegressionTest.kt:229:9 Expression is unused' in raw
            run['moduleResults']={'app':{'classification':'compile_failed_no_fresh_tests','freshTestsExecuted':0,'junitRead':False},'features:bookOverview':{'classification':'focused_host_passed','freshTestsExecuted':2,'junitRead':True}}
        run['detail']=descriptions[n]
        runs[n]=run
        model['round8Review']['regressionBatches'].append(label)
    model['round8Review']['durableRegressionHistory'].append(runs[60])
    model['round8Review']['deletionStageRegressionHistory']=[runs[61],runs[62]]
    for window in model['round8Review']['additionalWindows']:
        if window['id']=='delete-after-forget-migration-race':
            window.update(afterBatch=runs[62]['label'],status='fixed_focused_host_passed_device_pending',currentAssessment=descriptions[62])
    item=items['BSH-02']
    item['currentAssessment']['detail']+=' '+descriptions[60]+' '+descriptions[62]
    for n in (60,62):
        run=runs[n]
        api.attach(item,{**{k:v for k,v in run.items() if k not in ('evidence','cases')},'round':8,'cases':run['cases']},run['evidence']+list(dict.fromkeys(c['xml'] for c in run['cases'])))
    archive=L/'source-verify-tool-regression-7'
    manifest=api.load(archive/'manifest.json')
    assert manifest['passed'] and manifest['cases']==7
    for name,expected in manifest['files'].items():
        import hashlib
        path=archive/name
        api.text(path)
        assert hashlib.sha256(path.read_bytes()).hexdigest()==expected
    model['round8Review']['sourceVerifierRegression']={'cases':7,'passed':True,'toolSha256':manifest['toolSha256'],'manifest':api.rel(archive/'manifest.json'),'scope':'isolated_temporary_git_repositories'}
    notes = list(descriptions.values())
    import record_round8_build_63_66
    notes += record_round8_build_63_66.register(api, model, items)
    import record_round8_device_67_72
    notes += record_round8_device_67_72.register(api, model, items)
    import record_round8_host_73_76
    notes += record_round8_host_73_76.register(api, model, items)
    import record_round8_device_77_79
    notes += record_round8_device_77_79.register(api, model, items)
    import record_round8_host_80_83
    notes += record_round8_host_80_83.register(api, model, items)
    import record_round8_device_84_90
    notes += record_round8_device_84_90.register(api, model, items)
    import record_round8_device_91_95
    notes += record_round8_device_91_95.register(api, model, items)
    import record_round8_device_96_97
    notes += record_round8_device_96_97.register(api, model, items)
    import record_round8_device_98_100
    notes += record_round8_device_98_100.register(api, model, items)
    import record_round8_host_101_105
    notes += record_round8_host_101_105.register(api, model, items)
    import record_round8_shui_106_115
    notes += record_round8_shui_106_115.register(api, model, items)
    import record_round8_shui_116_117
    notes += record_round8_shui_116_117.register(api, model, items)
    import record_round8_ui05_118_120
    notes += record_round8_ui05_118_120.register(api, model, items)
    import record_round8_cover_121
    notes += record_round8_cover_121.register(api, model, items)
    notes.append(record_round8_cover_121.register_data_127(api, model))
    notes.append(record_round8_cover_121.register_scanner_128(api, model))
    import record_round8_sleeptimer_129
    notes += record_round8_sleeptimer_129.register(api, model, items)
    import record_round8_full_130
    notes += record_round8_full_130.register(api, model, items)
    import record_round8_webdav_131
    notes += record_round8_webdav_131.register(api, model, items)
    import record_round8_features_133
    notes.append(record_round8_features_133.register(api, model))
    import record_round8_core_135
    notes.append(record_round8_core_135.register(api, model))
    import record_round8_cloud_136
    notes.append(record_round8_cloud_136.register(api, model))
    import record_round8_playback_137
    notes += record_round8_playback_137.register(api, model, items)
    import record_round8_bookshelf_138
    notes += record_round8_bookshelf_138.register(api, model, items)
    import record_round8_oracle_audit_139
    notes += record_round8_oracle_audit_139.register(api, model, items)
    import record_round8_oracle_supplement_142
    notes += record_round8_oracle_supplement_142.register(api, model, items)
    import record_round8_ol02_148
    notes += record_round8_ol02_148.register(api, model, items)
    import record_round8_scn12_149
    notes += record_round8_scn12_149.register(api, model, items)
    import record_round8_scn12_mutation_150
    notes += record_round8_scn12_mutation_150.register(api, model, items)
    import record_round8_scn12_fix_152
    notes += record_round8_scn12_fix_152.register(api, model, items)
    import record_round8_wdt01_155
    notes += record_round8_wdt01_155.register(api, model, items)
    import record_round8_ext04_158
    notes += record_round8_ext04_158.register(api, model, items)
    import record_round8_bsh02_160
    notes += record_round8_bsh02_160.register(api, model, items)
    import record_round8_cloud02_172
    notes += record_round8_cloud02_172.register(api, model, items)
    import record_round8_cloud02_184
    notes += record_round8_cloud02_184.register(api, model, items)
    import record_round8_ext_compile_191
    notes += record_round8_ext_compile_191.register(api, model)
    import record_round8_cloud02_195
    notes += record_round8_cloud02_195.register(api, model, items)
    import record_round8_cleanup_201
    notes += record_round8_cleanup_201.register(api, model)
    import record_round8_pb01_122_123
    notes += record_round8_pb01_122_123.register(api, model, items)
    import record_round8_ext02_124_125
    notes += record_round8_ext02_124_125.register(api, model, items)
    return notes
