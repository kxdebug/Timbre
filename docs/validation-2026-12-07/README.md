# 验证与修复工作记录

<!-- LEDGER-RECOVERY-START -->
## 当前实核结果

Round8 #60 Durable Room fresh9/9宿主通过，覆盖冲突回滚、重开intent、精确重放与ack身份校验；保留#59数据库打开失败及#57编译失败。不等于断电、设备或完整UI恢复验收。
Round8 #61整体exit1：app测试编译因PostCommit242与StageRecovery229冗余Unit Expression is unused及-Werror失败，app业务执行0、junitRead=false，不读旧app XML；bookOverview SAF实际fresh2/2宿主通过，仅健康删除及注入Main线程慢查询窗口。
Round8 #62 app实际fresh28/28宿主通过：删除竞态15、post-commit6、stage recovery7。#58 forget后迁移失败窗口修后通过，保留原业务失败；取消、部分提交、重开恢复仅聚焦宿主受控窗口，不外推设备、网络或完整UI，原94项状态不变。
Round8 #63 PowerShell将-Pvoice.applicationId拆为-Pvoice与.applicationId=app.timbre.audiobook.validation，Gradle任务选择失败exit1，未进入业务编译，业务执行0、junitRead=false；1097输入verify通过且changed/added/removed全空，不读取旧XML赋PASS。
Round8 #64 AndroidTest测试编译因ownJob返回值14处、ownScope返回值6处未使用，共20处告警被-Werror阻断exit1；业务执行0、junitRead=false，保留编译失败，不读取旧XML赋PASS；1097输入verify通过且changed/added/removed全空。
Round8 #65 修正ownJob/ownScope返回值告警后，:app:compileFreeDebugAndroidTestKotlin实际编译PASS、exit0；1097输入verify通过且changed/added/removed全空；仅AndroidTest编译通过，业务执行0、junitRead=false，不计设备业务PASS，#63/#64历史失败保留。
Round8 #66 隔离包app.timbre.audiobook.validation的app与AndroidTest assemble均成功、exit0；1114输入verify通过且changed/added/removed全空，源码归档清单与构建输入一致，源码ZIP及两APK实读哈希核对，app/test安装成功且设备安装哈希分别为9c7c3968d099dd19ecdfd3fdc71fa08fbf92d5c9521b4b3ee05aff4351281c61/90d049cd87c3d6dec1e50e56fbf3a2f4611281c28da46853c2781c6ad2f35b30；仅构建、归档及安装身份验证，业务执行0、junitRead=false，不计设备业务PASS。
Round8 #67 MuMu生命周期helper 15/15通过，仅验证helper释放/超时/错误合同，不是15个BSH业务；独立登记，不升级原94项。
Round8 #68绑定#66归档APK，真实DeleteBookViewModel/SAF provider/Room/Android Main设备组件2/2通过；healthy两次、slow一次，保留三个UUID生命周期报告，各11 Jobs停止后4 release完成。healthy gate/completed同名覆盖仅存末次观察；Shelf/online根保留、control reply边界未验证，不宣称完整UI、实际ANR或任意并发close安全。
Round8 #69生产DI前置编译失败：java.io.tmpdir的String?传给String触发-Werror；业务执行0、junitRead=false，不读取旧XML，后续#71通过不抹除此失败。
Round8 #70绑定#66归档APK，SCN-08真实ChapterParser/provider/Room组件3/3通过（opaque、nested及控制，4份观察）；每次发布先落盘并重开数据库读回。仅MuMu设备组件回归，不是完整应用导航、物理设备或全部扫描链验收，其余检查仍待。
Round8 #71真实Metro AppScope贡献契约测试图同一性宿主1/1通过：生产绑定的library/coordinator/gate、扫描器及删除VM引用同一性；不是直接实例化ProductionAppGraph，不执行设备/真实扫描/恢复，原94项未覆盖范围不升级。
Round8 #72清理回归宿主BackupService55+Client17共72/72通过，并且AndroidTest Kotlin编译成功；1100源码输入changed/added/removed均空，无设备执行，不据编译成功升级原94项。
Round8 #73 voiceUnitTest --continue整体exit1，实际fresh1555=1553PASS/2FAIL、241新suite，另11旧suite不赋新PASS；CLOUD-02短页协议探针仍expected101/actual1，真实厂商合同未确认；另一deletion race例在runTest业务体进入前由App.onCreate→AutoBackupLifecycleInitializer→WorkManager未初始化的抑制异常触发UncaughtExceptionsBeforeTest，不记业务断言失败或PASS；1100输入verify通过且changed/added/removed全空，不能宣称整套全绿或94项闭环。
Round8 #74 仅重跑宿主:app:testFreeDebugUnitTest，实际fresh48/48PASS、10suite、exit0；7个宿主测试类改用@Config(application=Application::class)隔离生产App初始化，未修改生产WorkManager；1115输入verify通过且changed/added/removed全空；只证明宿主隔离测试通过，未重跑整套voiceUnitTest，不清除#73两失败，不升级94项状态或设备/完整UI结论。
Round8 #75 整体exit1：AndroidTest编译因ScannerIoCancellation三处及WebDavUiTiming一处冗余Unit下划线属性告警被-Werror阻断，共4处；日志中的app package/assemble已执行，但无本批可登记的新完整已验证APK对，不能赋予新AndroidTest APK；业务执行0、junitRead=false，不读旧XML；1118输入verify通过且changed/added/removed全空。
Round8 #76 构建exit0：app assemble为UP-TO-DATE，AndroidTest Kotlin实际编译及assemble成功；1118构建输入verify通过且changed/added/removed全空；源码ZIP实际1120项（另含AGENTS.md与architecture文档），逐项bytes/SHA及归档ZIP哈希验证；app/test归档、安装与设备哈希分别一致为a237c52c346db9bae135a3ed43db11ead6ce7e23b7519c334bbbf4fdf126c407/45abf7b8796bf80de1501aae8d331b2160e382bf8c373b9f4b85cc65e94e0f46；仅构建和安装身份验证，业务执行0、junitRead=false，不计设备业务PASS。
Round8 #77绑定#76 app a237c52c/test45abf7b，MuMu解析5+IO取消3共8/8组件通过：108章/chpl0、track2→7、短读13次、40000字符及许可1→0→1→7和6→0→6→7。SCN01仅same-scheduler生产slot合同，不含真实媒体IO、多线程或播放loading分支；SCN02/09/10仅所列解析组件，不宣称全格式、完整扫描/导航及原发现闭环。
Round8 #78同#76 APK，真实Compose Screen/VM/Library、loopback HTTP及受控真实DataStore 10/10通过。四连接目标让B idle，先release A至completed且未取消，再断言B无旧outcome，最后B健康；10 UUID生命周期各6个已知Jobs停止。方法数不是原ID数；只更新UI02/03设备组件状态，保留串行rootGraph、单次close、多线程、播放loading分支、全部UI入口及真实外部服务器全链限制。77/78归属以label+UUID新路径差集、hash及APK绑定为主，post采clock只佐证，不作同时钟精确窗口断言。
Round8 #79删除未使用实体toIntent普通helper后的宿主durable9+upgrade3共12/12通过，1118输入changed/added/removed均空；独立清理证据，不是16/14例，不挂原94项。该方法删除发生在#76制品之后，77/78设备APK不包含此删除，字段/构造/Room注解/schema62保持原合同。
Round8 #80 真实Room/ChapterRepoImpl宿主确定性窗口4项=2PASS/2FAIL；整库与单书均在初次组装时未订阅章节事件，stdout订阅0→1、observed=[1000]而真实持久值/getter=2000，两健康控制通过。保留原业务红，不外推设备或发生频率。 1119输入事前捕获，fresh XML逐份时间窗核对，verify的changed/added/removed全空；94项状态不升级。
Round8 #81 同一四项及相同测试源码4/4宿主PASS；两路径stdout订阅1→1、observed=[1000,2000]，生产修复先UNDISPATCHED订阅再初始刷新；只确认受控首次订阅窗口修复，保留#80失败。 1119输入事前捕获，fresh XML逐份时间窗核对，verify的changed/added/removed全空；94项状态不升级。
Round8 #82 完整数据模块实际fresh131/131PASS、27新suite，窗口回归扩为8项，覆盖内容重建、first()及稳定collector取消/替换后的释放；非跨章节原子快照、组装阻塞时取消或任意异常调度证明，非设备/完整扫描链或完整进程重启。 1119输入事前捕获，fresh XML逐份时间窗核对，verify的changed/added/removed全空；94项状态不升级。
Round8 #83 voiceUnitTest --continue整体exit1；实际fresh210=209PASS/1FAIL、40新suite，213旧suite不赋新PASS；唯一失败仍CLOUD-02短页协议探针expected101/actual1。数据模块UP-TO-DATE，#82的131项不计本批新执行，不能宣称全量单测全绿。 1119输入事前捕获，fresh XML逐份时间窗核对，verify的changed/added/removed全空；94项状态不升级。
Round8 #84候选构建app/test assemble通过，1125输入集合及内容无漂移、1127源码归档逐成员哈希和实际DEX class_defs核验，安装后两包hash绑定；构建/类存在不计业务通过。
Round8 #85绑定#84，封面唯一方法在CoverSaveDeviceFixture第228行路径前置断言FAIL，业务0；未建业务UUID/Room或调用CoverSaver，累计tar与#78完全相同，无新增业务文件。该失败保留。
Round8 #86绑定#84，真实Compose浏览Screen→VM→Library→Client、独立DataStore/Keystore及loopback HTTP 6/6；四个UI05主动取消组合、UI06配置根up三次仍单一初始请求、child→parent控制。A已完成且取消后B成功/Auth，最后才释放A dispatcher；deliveredStaleResultVerified=false，非送达VM的旧结果或备份目录选择器。6UUID、6业务JSON、12生命周期；浏览Job及借用owner六Jobs停止，UI卸载/图恢复后关闭。仅已知owner串行，10秒仅join，不保证整体硬时限、多线程close或全部入口。
Round8 #87绑定#84，SAF双注册根1/1方法含四顺序阶段：双授权→A失授权仍active→移除A注册才inactive→恢复注册active；B一直active，位置42000/17000和完整DAO行/currentChapter保持。普通UID10056与provider10057分开、真实persisted grants/snapshot/scan/Room；生命周期四Jobs停止、Room关闭、仅900/100授权释放。章节metadata预置、CoverScanner空输入，不是新媒体解析/封面/完整导入导航。
Round8 #88仅修封面测试路径夹具：canonical filesDir基准及实际路径记录；1125输入无漂移、1127归档仅该测试不同，app UP-TO-DATE且与84同hash，test Kotlin/打包执行并安装核hash。保留85失败，不改生产CoverSaver。
Round8 #89绑定#88，封面健康1/1：真实完整蓝PNG及独立SQLite可见的Room提交先于旧图清理，最终仅蓝图及user marker；新UUID事件和文件hash/PNG像素核验，db.close返回且!isOpen。仅组件，encoder=false设备分支、编辑UI、进程死亡/断电仍未覆盖。
Round8 #90绑定#88，真实输出I/O失败和私有SQLite触发器拒绝真实DAO提交2/2；旧完整红图、完整行/cache/marker保留，新蓝PNG清理，阻塞文件保留；两个新UUID、真实PNG/DB/marker及关闭事件核验。不是encoder=false设备证据，原94项不闭环。
Round8 #91 AndroidTest编译因assertDoesNotExist旧import未解析而exit1；1127输入verify三数组空，app assemble为UP-TO-DATE，业务0、不读旧XML赋PASS。
Round8 #92 移除该旧import及同断言调用的冗余val _绑定后构建exit0；1127输入verify三数组空，源码ZIP1129项逐项哈希及APK真实DEX class_defs核对，app/test归档与安装哈希一致；只属构建安装前置，不计设备业务PASS。
Round8 #93 绑定#92 APK的真实Compose文件夹选择器8/8方法通过；8独立UUID、8业务JSON、16生命周期报告与target DataStore落盘读回逐一核对，完成提交仅两例各一次updateData/serializer writeTo与GoBack命令；其余禁止提交。8方法不等于8发现，UI05只主动取消，迟到结果交付未验证；不外推物理写次数、NavDisplay真实pop或完整导航，未假定host/device同钟。
Round8 #94 新落地UI08/SCN11五个AndroidTest输入，1132输入verify三数组空；Matroska测试405:7尾Unit产生Expression is unused，被-Werror阻断exit1，业务0、无新完整验证APK对。
Round8 #95 仅删除该尾Unit后构建exit0，1132输入verify三数组空，源码ZIP1134项、APK哈希/真实DEX class_defs及两MKA资产核对，app/test实际安装哈希一致；只登记构建归档安装前置，不读取或预记#96/#97设备业务，业务0。
Round8 #96绑定#95 APK，MuMu真实Matroska组件2/2、两个新UUID：本地与认证loopback远端完整章节/tags相等，封面非空字节相等且可解码；逐GET核对Authorization/identity及200/206 Range，64–79 seek控制读回16字节。真实MKA和图片成员hash已核；resolver Job停止、openReaders=0后释放HTTP/server。仅组件/合成账户及loopback，非完整扫描、外部服务器、物理机或完整导航；已知owner串行关闭，10秒仅join，不宣称全部关闭硬时限或原发现闭环。
Round8 #97绑定#95 APK，真实Compose缓存页2/2、两个新UUID：同页清除65536→0真实span，正容量512MiB动作刷新65536+32768=98304使用量；pageEntries=1/disposals=0、VM/Library/Playback/settings同一性及落盘核验。settings省略maxBytes按默认1073741824，容量控制落盘536870912。真实SimpleCache/CacheDataSink合成字节、SQLite/settings/span哈希与内容核验；九个已知Jobs（包含借用owner六个）停止、UI卸载/图恢复后release cache并close实际DatabaseProvider及句柄。非网络缓存播放/淘汰/off/prefetch/进程死亡/全导航，串行已知owner、join非整体硬时限，原94项不闭环。
Round8 #98构建与安装前置通过：1135源码输入changed/added/removed均空，1137 ZIP成员逐hash核验、实际APK/DEX class_defs及安装后hash绑定；app UP-TO-DATE，AndroidTest Kotlin/打包执行，构建不计业务方法通过。
Round8 #99绑定#98，SCN12两个新UUID设备组件2/2：同书首次认证HTTP503后cover=null且无no-art marker，恢复后真实嵌入封面字节相等且章节metadata不变；健康无封面控制第二次扫描不再请求，保留generated/no-art marker。mixed local-book/loopback-chapter CoverScanner身份组件，非外部WebDAV、完整扫描/导航或物理机。首败与恢复事件分别保留，最终SQLite仅最终状态，未归档首败时数据库。六Jobs完成（四取消，两scan正常完成）、localReaders0后释放；已知owner串行，join非整体关闭硬时限，原发现不闭环。
Round8 #100绑定#98，三个新UUID设备3/3：SCN06本地FileBasedDocumentFile→MediaScanner四成功超过旧三章时保留失败旧B、全部旧章节/当前B及位置321，恢复后五章且无错误，部分阶段聚合6次写入；SCN07仅ChapterParser，500输入故障020得499章、健康500章，发布298/275次且missingAtPublication空，均无BookContent。逐publication物理Room相等/逐commit引用完整性是通过测试内断言，没有逐次归档快照或独立历史重建；最终SQLite不证明所有中间状态。真实WAV/损坏字节、阶段记录、最终库与四Jobs停止/Room关闭核验；非完整扫描UI/导航、进程死亡或断电，原94项不闭环。
Round8 #101测试编译因CoverExtractorCancellationRegressionTest第77行Context/Application类型不匹配失败，业务执行0、junitRead=false；不读取旧XML，不产生取消业务结论。 每批1136输入事前捕获、事后verify无changed/added/removed；fresh XML起止均核验在运行窗口内，非设备或完整扫描/UI验收。
Round8 #102 fresh3项=1PASS/2FAIL：取消在prepare放行前未释放source/period为业务红；明确失败控制的另一红是异常包装后直接对象身份断言夹具问题，成功控制通过。保留两种失败，不将其合并为两个业务缺陷。 每批1136输入事前捕获、事后verify无changed/added/removed；fresh XML起止均核验在运行窗口内，非设备或完整扫描/UI验收。
Round8 #103修正异常cause链身份夹具后fresh3项=2PASS/1取消业务FAIL，成功及明确失败控制均通过；取消后的finally兜底放行prepare才完成释放，清理stdout不代表取消oracle通过。 每批1136输入事前捕获、事后verify无changed/added/removed；fresh XML起止均核验在运行窗口内，非设备或完整扫描/UI验收。
Round8 #104 use包裹真实Media3 retriever的retrieveTrackGroups().await后，同一测试源码fresh3/3宿主PASS；取消例preparedCallbacks=0即释放period/source各1次且workerStopped=true，成功及明确失败控制也通过。保留#101编译失败及#102/#103历史红。 每批1136输入事前捕获、事后verify无changed/added/removed；fresh XML起止均核验在运行窗口内，非设备或完整扫描/UI验收。
Round8 #105 scanner完整模块fresh139/139宿主PASS、27个fresh suite，包含取消目标与两个控制；不是voiceUnitTest全绿，CLOUD-02现有失败及原94项状态保持。 每批1136输入事前捕获、事后verify无changed/added/removed；fresh XML起止均核验在运行窗口内，非设备或完整扫描/UI验收。
Round8 #106隔离SHUI承载构建前置失败：Cannot query the value of Gradle property 'voice.reviewRepoRoot'；设备业务执行0，不读取旧JUnit或推定组件通过。
Round8 #107隔离SHUI承载构建前置失败：Unresolved reference 'enable'；设备业务执行0，不读取旧JUnit或推定组件通过。
Round8 #108隔离SHUI承载构建前置失败：cannot be cast to class com.android.build.gradle.api.AndroidLibrarySourceSet；设备业务执行0，不读取旧JUnit或推定组件通过。
Round8 #109隔离SHUI承载构建前置失败：No cached version available for offline mode；设备业务执行0，不读取旧JUnit或推定组件通过。
Round8 #110隔离SHUI承载构建前置失败：Unresolved reference 'AskForReviewDialog'；设备业务执行0，不读取旧JUnit或推定组件通过。
Round8 #111隔离SHUI承载构建前置失败：KotlinSourceSet with name 'main' not found.；设备业务执行0，不读取旧JUnit或推定组件通过。
Round8 #112隔离真实Play对话框承载app/test构建通过，构建不计设备业务PASS；18个列举输入，没有新增/移除集合核验。
Round8 #114隔离真实Play对话框承载app/test构建通过，构建不计设备业务PASS；25输入after-build/before-device/after-device均changed/added/removed空；app UP-TO-DATE，仅测试构建更新。
Round8 #113真实Play评分Composable设备4项=3PASS/1FAIL：名称/RadioButton/初始唯一选中、按名称选择2星提交及拒绝控制通过；原索引[1].performClick提交expected2/actual5失败，根因未决且保留业务红。18列举输入仅逐项核对，不宣称集合新增/移除已核验。 临时-r装包的签名、APK/DEX及安装hash已核；结束恢复正常#98 app/test哈希与VoiceJUnitRunner。仅设备真实Play Composable组件，完整App/TalkBack/Play API仍缺。
Round8 #115同一生产对话框设备5/5：保留原索引[1].performClick路径，测试新增waitForIdle及点击后selected断言，并加按屏幕位置真实touch控制；五个新UUID均到oracles-reached。生产对话框和app APK与#112/#113相同，只测试APK更新；不能据此认定#113只是夹具错误。25输入前后核验无changed/added/removed。 临时-r装包的签名、APK/DEX及安装hash已核；结束恢复正常#98 app/test哈希与VoiceJUnitRunner。仅设备真实Play Composable组件，完整App/TalkBack/Play API仍缺。
Round8 #116隔离真实Play对话框承载构建exit0；app UP-TO-DATE且仍为c532cc7c，测试APK更新为2ac04df7。25列举输入ZIP逐成员字节/hash匹配，after-build/before-device/after-device均无changed/added/removed；构建不计设备业务PASS。
Round8 #117真实Play评分Composable设备fresh6/6、6新UUID及6个oracles通过；保留#115原五例，新增显式performSemanticsAction(SemanticsActions.OnClick)选择2星及提交，方法不注入触摸，点击后selectedOnly=2且callback submitted=2。#116生产对话框/app APK未变，仅测试APK更新。25输入三阶段changed/added/removed均空，签名/安装hash/DEX与正常#98 app/test恢复hash及VoiceJUnitRunner核验通过。#113原索引点击提交expected2/actual5失败及根因未决保留，不能据此追认为夹具错误；只覆盖隔离设备真实Play Composable组件，完整App/TalkBack/Google Play API仍待。
Round8 #118构建/安装前置通过：1136输入verify三数组空、1138源码ZIP逐成员hash、实际APK/DEX定义/签名及安装后hash绑定，runner为VoiceJUnitRunner；与#98精确差异仅4个UI测试文件、CoverExtractor.use及新增宿主取消单测。构建业务0；Cover.use仅确认已安装包含，取消业务仍host范围，不从WebDAV设备运行升级。
Round8 #119绑定#118 APK，真实浏览Compose组件完整8/8，新8UUID/8业务JSON/16生命周期及持久server读回核验。四个旧请求主动取消组合保留原限制；另两active-old探针明确测试反射清loadJob引用，真实up父成功后旧Job仍active且门未释放，再释放207 obsolete或500，旧Job正常完成、独立completion回调已观察且cause=null，parent-current/noerror/noobsolete保持。由真实未取消调用链与passing oracle推断generation保护，不是直接VM catch观测或已取消结果交付。UI06根边界和child-parent控制重复通过，完整UI/导航不闭环。
Round8 #120绑定#118 APK，真实目录选择器Compose组件完整10/10，新10UUID/10业务JSON/20生命周期及target文件读回核验。两旧请求主动取消用例保留限制；另两active-old反射探针分别207/500，parent成功后旧Job仍active、completion callback观察且cause=null、最终root-current/noerror/noobsolete与target零更新。UI07加载/失败禁止提交和重复提交/健康控制重复通过，两提交各一次updateData/serializer writeTo与GoBack命令；不外推物理写次数、NavDisplay实际pop、全部入口或完整发现闭环。
Round8 #121仅删除CoverExtractor私有retrieveMetadata的不可空回退（TrackGroupArray?与唯一elvis）：依据#post117 C-post117-01及实际Media3 1.10.1 NonNullApi/STRICT javap证据；修复后:core:scanner:testDebugUnitTest fresh139/139、27 suite、含取消三例，1136输入事后无漂移。这是依赖合同内的不可达分支清理，不是新缺陷修复，也不证明违规实现绝不返回null；设备、完整扫描流程及阻塞I/O时限未新增。#118已安装APK不含本次清理。
Round8 #127以--rerun-tasks强制重跑:core:data:impl:testDebugUnitTest，97任务全部实际执行、exit0；fresh131/131、27 suite，全部XML时间戳落在本批窗口内。这是当前工作区（含CoverExtractor清理及既有全部生产改动）的数据模块宿主新执行，不是UP-TO-DATE旧结果，也不代表设备或完整链。
Round8 #128以--rerun-tasks强制重跑:core:scanner:testDebugUnitTest，114任务全部实际执行、exit0；fresh139/139、27 suite，全部XML时间戳落在本批窗口内，含封面取消三例。这是当前工作区（含CoverExtractor清理及既有全部生产改动）的扫描模块宿主新执行，不是UP-TO-DATE旧结果，也不代表设备或完整链。
Round8 #129首次在#118验证包设备执行SleepTimerIntegrationTest：2项中testWithTimedMode通过，testWithEndOfChapterMode在runTest默认1分钟墙钟超时内测试体未完成而失败（UncompletedCoroutinesError）。失败信息只证明测试体未在超时内结束；它等待真实播放/位置状态，但本轮没有取得该等待具体停在哪一行的证据，因此根因未确定，不能据此认定产品章尾休眠缺陷，也不据此关闭SV项。保留失败，未修改oracle、未缩短章节或改用虚拟时间换绿。
Round8 #130完整voiceUnitTest --continue在当前工作区（含CoverExtractor清理及既有全部生产改动）整体exit1；本次真实执行7个模块57 suite共fresh373=372PASS/1FAIL，唯一失败仍为CLOUD-02受控短页探针TianyiDriveListingRegressionTest.shortPageCannotSilentlyCompleteAnAdvertisedLargerListing；其余任务UP-TO-DATE/NO-SOURCE，不计新执行。厂商count/短页合同未确认，未改oracle或猜协议换绿。不能宣称voiceUnitTest全绿或94项闭环。
Round8 #131仅删除WebDavClient.propfind重试分支内与紧接无条件throw重复的取消判断一行：依据Round10 C10-1，propfindOnce已先重抛取消，两分支终结行为相同；未改签名或删除仍使用的import。强制重跑:core:webdav:testDebugUnitTest，59任务全部实际执行、exit0，fresh210/210。宿主模块证据，不新增设备、真实厂商服务器或完整链；C9-1仍未实施。
Round8 #133以--rerun-tasks强制重跑:features:settings与:features:playbackScreen单测，231任务全部实际执行、exit0；fresh56/56、8 suite，全部XML时间戳落在本批窗口内。此前一次非强制调用两任务均为UP-TO-DATE，不计新执行；:features:bookmark为NO-SOURCE。这是当前工作区宿主模块证据，不代表设备、完整界面流程或94项闭环。
Round8 #135以--rerun-tasks强制重跑core/common、documentfile、online、extension及extension-engine(JVM test)，129任务全部实际执行、exit0；fresh318/318、49 suite，全部XML时间戳落在本批窗口内。前置#134因把纯JVM模块写成testDebugUnitTest导致Selection failed、测试0项执行，已保留且不计通过。这是当前工作区宿主模块证据，不代表设备或完整链。
Round8 #136以--rerun-tasks强制重跑cloudDrive/quark/baidu/autobackup及features:cloudDrive单测，282任务全部实际执行、exit0；fresh95/95、14 suite，全部XML时间戳落在本批窗口内。含网盘真实协议组件与自动备份宿主回归；不代表真实厂商账户、CDN或设备证据。
Round8 #137在#118验证包上重跑PlaybackRegressionDeviceTest完整8/8：PB-01真实Android Main响应、PB-03等长在线目录替换后真实会话队列、PB-04可播放浏览章节选择、PB-06单次真实bind失败后同controller恢复、PB-07暂停态第37章不解析为已保存第1章、PB-08切换书不等旧下载与禁用预取停止后台写、PB-09未知在线章节超过30分钟可播放。这是当前生产代码（含既有播放修复）上的设备组件重跑，不是完整应用导航、真实厂商CDN或物理机证据；各项原有limits与历史失败继续保留，不因本批升级为完整发现闭环。
Round8 #138在#118验证包上重跑BookshelfStateRegressionDeviceTest完整5/5：BSH-01三分组已知时长经Room往返保持、后续未知时长章节计入已开始而不误判读完；BSH-03默认文件夹顺序/成员与手动磁贴顺序经真实磁盘备份恢复保持。这是当前生产代码上的设备组件重跑，归档tar成员与runner身份已核；不代表完整书架入口、真实用户数据或物理机，各项原limits与历史失败保留。
Round8 #139a对core/下相对初始ZIP全部79个测试输入（新增66+修改13）做静态oracle审查：真实断言67、自证风险4、假绿风险4、无法判定4（均为夹具）。最严重为TianyiDriveListingRegressionTest在catch后直接return（任意非retryable异常即通过）、迁移测试自写前缀改写丢掉斜杠边界、ExtensionCorruptRegistryRecovery对成功失败都放行。本次未运行任何测试，不改变任何发现状态。
Round8 #139b对features/、app/、navigation/下相对初始ZIP全部116个测试输入做静态oracle审查：真实断言66、自证风险5、假绿风险3、无法判定1、夹具/资产41。最严重为AuditCacheIsolationDeviceTest在源目录未创建时断言穿越守卫（假绿）、BookshelfDeletionLifecycleDeviceTest断言的是测试夹具而非生产、active-old探针由反射清除loadJob使被断言的完成路径归测试所有。本次未运行任何测试，不改变任何发现状态。
Round8 #142完成core oracle审查的补读：此前28个文件中段因工具截断未实读，本轮已全部补读，四类结论计数不变（真实67/自证4/假绿4/无法判定4），但新增第5.1节列出5处"断言真实、被测协作者被替身替换"的证据范围窄问题：PlaybackPrefetch 的缓存被桩、ScannerSharedGate 的扫描器全为mock、ScannerRegistration 的稳定库互斥被桩、OnlinePlaybackCatalog 的第三方源常量与主源同值、PlaybackSession 的期望值来自被测同一provider。这些不是假绿（错误实现会红），而是容易被过度引用；未运行任何测试，不改变任何发现状态。
Round8 #147/#148把被静态审查判为假绿的OL02_cacheRootIsNotAnAddressableBookDirectory加固后设备实跑：新增合法bookId正控制（deletionResult=true、legitimateFileSurvived=false）证明删除机制真的执行，并断言穿越目标canonical解析确实等于cache root；随后穿越尝试得到deletionResult=false、exception=null、rootSentinelSurvived=true且内容仍为synthetic-root-content、sourceDirectorySurvived=true。加固版3/3通过，正控制与穿越结果可区分，不再存在"删除从未执行也通过"的假绿通道。仅覆盖该设备组件与隔离验证包，不覆盖完整UI删除入口或真实用户数据；旧版oracle在漏洞实现上也会通过这一判断来自静态推理与JVM建模，本轮未用漏洞版APK重放做红证。
Round8 #149修复SCN-12 oracle自证：原唯一断言"旧marker允许重新提取后openAttempts==1"在新版embedded-cover-v2|前缀下本来就成立——即使扫描器完全不读marker目录也会通过，无法区分"正确忽略旧格式"与"根本不读marker"。新增同文件SCN12_currentFormatNoArtMarkerDoesSuppressTheNextExtraction作为正控制：用生产同一摘要格式写入当前marker，断言openAttempts==0且旧封面保持不变。两者构成双向oracle（旧格式不抑制、当前格式抑制），fresh7/7通过。这只证明宿主扫描组件对两种marker格式的区分行为，不代表设备、完整扫描流程或真实用户封面库。
Round8 #150/#151对SCN-12做突变实验，验证新双向oracle真实有效：正常代码下7/7通过；故意删除生产CoverScanner.markerFile的embedded-cover-v2|前缀后，旧的SCN12_legacyNoArtMarkerDoesNotSuppressRecoveredEmbeddedCover由openAttempts=1变为0而红（expected:<1> but was:<0>），同时新增正控制仍绿；恢复前缀后重新7/7绿。这证实原SCN-12唯一断言确实依赖生产前缀而非恒真，且新增正控制提供"当前格式marker必须抑制"的反向约束，使该文件不再存在"扫描器完全不读marker也能通过"的自证通道。突变仅在本机临时施加并已恢复，生产代码当前含v2前缀；仍属宿主扫描组件证据。
Round8 #152修正#149引入的空转正控制：原SCN12_currentFormatNoArtMarkerDoesSuppressTheNextExtraction漏写saver.markGeneratedCover(env.id)，使扫描在CoverScanner L107的!hasGeneratedCover分支提前返回，无论marker是否存在openAttempts恒为0，因此#150突变下该用例仍绿——它当时并未验证marker。补齐后#153重做同一突变（删除生产embedded-cover-v2|前缀）：legacy与current两例同时变红（current报"a current-format no-art marker must suppress the extraction"），#154恢复生产代码后重新7/7绿。双向oracle由此具备真实区分能力，SCN-12自证通道确认闭合。注：#152批次只归档了原始日志——其构建目录XML随后被#154覆盖，未归属给#152。突变仅本机临时施加并已按备份恢复为字节一致；仍属宿主扫描组件证据。
Round8 #155–#157对WD-T01做突变实验并核对真实服务器认证形态：禁用WebDavDigestAuthenticator的同源校验（scheme/host/port比较改为if(false)）后，wdT01RedirectedOriginCannotAcquireDigestCredentials立即变红（9项中1失败），恢复该守卫后重新9/9绿。这证明该oracle对"跨域重定向后不得使用原服务器凭据应答Digest挑战"具备真实区分能力，静态审查最初把它判为"空catch假绿"是过严判断（该代理随后已自行撤回）。另对用户已配置的真实WebDAV服务器(http://192.168.100.105:5005)做无凭据探测：返回401且WWW-Authenticate为Basic realm="Restricted"，即该真实服务器不使用Digest，因此真实服务器不能替代本用例的Digest跨域证据；受控回环重定向实验只记录标准库行为，不作为客户端证据。突变已按备份恢复为字节一致。仍属宿主组件证据，不含真实Digest服务器或设备端验证。
Round8 #158/#159对EXT-04做突变实验：把SandboxHttp的Set-Cookie桥接分隔符由"; "改为", "后，SandboxHttpWireRegressionTest共10项中4项变红，含EXT04_secondSetCookieCanAuthenticateTheLegacyConsumer、EXT04_expiresCommaDoesNotHideTheSecondSessionCookie、cookiePathContainingSessionDoesNotHideTheRealSession、sessionNamedAttributeCannotOverrideTheSessionCookie；恢复后重新10/10绿。这说明该文件的断言并非"自带解析器自我满足"：一旦生产桥接改变Cookie边界，测试立即失败。静态审查最初把EXT-04判为自证属过严（该代理随后已自行撤回）。突变已按备份恢复为字节一致；仍属宿主组件证据，不含设备或真实扩展运行。
Round8 #160/#161对BSH-02做突变实验：把RemoteUrlMigrationImpl.rewrite的value.startsWith("$old/")去掉斜杠边界改成startsWith(old)后，RemoteUrlMigrationShelfRegressionTest的normalizedRootsMoveOnlyTheExactHttpRootAndItsSlashDescendants与aNeighboringPrefixIsAllowedAndDoesNotMatchTheOldSlashBoundary两项变红（25项中2失败），而RemoteUrlMigrationCrossOwnerRegressionTest与RemoteUrlMigrationDurableRegressionTest均未反应；恢复后重新全绿。这与静态审查的判断一致：前两个自证测试在测试内重写了前缀改写逻辑，因此生产实现丢失斜杠边界时它们不会失败；该语义的唯一有效oracle是同文件的字面量期望用例。因此BSH-02不能只凭那两个自证测试宣称覆盖，必须以ShelfRegressionTest为准。突变已按备份恢复为字节一致；仍属宿主组件证据。
Round8 #163–#172在MuMu验证包上以设备内真实登录的天翼账号(189****6830)执行新增探针Cloud02RealListingProbeDeviceTest，经生产CloudDriveLibrary解密cookie并调用真实provider：根目录2项（个人文件、家庭共享）、个人文件10项、家庭共享9项，三个provider(baidu/quark/tianyi)均注册；广度遍历12个目录后最大目录67项。因最大目录仍小于生产PAGE_SIZE=100，该真实账号**未出现跨页目录**，因此本轮仍无法从真实响应确认fileListAO.count在多页场景下的语义。这既证明真实账号链路可用（此前CLOUD-02只有MockWebServer合成短页），也如实保留"厂商分页合同未确认"状态：生产listPaged并不读取count，仅以pageItems<PAGE_SIZE收尾。未上传/移动/删除任何云端数据，仅列表读取；证据中账号已打码，未记录cookie。
Round8 #173–#184在用户授权下尝试用真实天翼账号做多页取证（计划创建105个空文件夹、记录厂商count、随后删除）：四次尝试均未创建任何文件夹，账号保持原状（每次均created=0、leftover=0、baselineAfter=10）。失败原因逐次不同且已归档：createFolder缺签名返回InvalidArgument；补Sign-Type/Timestamp/Signature后getUserBriefInfo仍返回"date/signature is null"；用解密cookie直接调listFiles同样返回400同样错误。由此得到一条**真实的协议事实**：该账号当前对api.cloud.189.cn的这些端点要求date/signature，而本探针手写的签名未被接受；生产的requestJson不带这些头却能通过browse()成功（见#172），说明生产路径另有生效机制（可能依赖Session的cookie合并/刷新与已缓存accessToken），本轮未定位。因此CLOUD-02的厂商count多页语义**仍未确认**，且本轮未对用户云端数据做任何写入。全部尝试后又用#185独立复跑browse确认：个人文件仍10项、根仍2项、最大目录仍67项，账号状态与尝试前一致。这是失败尝试的如实记录，不是通过。
Round8 #187–#191修复并行加固引入的编译破坏并复核全量单测：ExtensionCorruptRegistryRecoveryRegressionTest在被加固后连续三次编译失败（checkNotNull参数误传为位置字符串、两处换行被合并成同一行、以及修复后after.pending!=null在checkNotNull之后被-Werror判为恒真），逐项修正后#190该类编译并运行通过；#191全量voiceUnitTest --continue只剩CLOUD-02的TianyiDriveListingRegressionTest短页探针一个已知失败（15项中1失败），不再出现编译错误，也没有新增失败。这说明加固改动最终可编译，且未把新的红引入其它模块。注意：#187–#189的编译失败是加固过程自身的缺陷，已如实保留，不计为通过。
Round8 #193–#195用用户在真实天翼账号上传的366文件目录(全部文件>yousheng>岩中花述>我们都是坏孩子，folderId=423193290757323286)取得决定性证据：在生产TianyiDriveProvider发出的真实listFiles请求上挂OkHttp拦截器抓取原始响应，四页的fileListAO.count**均为366**，而各页实际条目为100/100/100/66；生产listPaged按pageItems<PAGE_SIZE收尾，共翻4页并返回全部366项(entries=366)。由此确认：厂商count是**该目录的总条目数**，不是本页条数；生产分页实现与该合同一致，既不会把短页误当结束，也不会因count存在而提前终止。这是CLOUD-02此前"厂商分页合同未确认"的直接证据，此前只有MockWebServer合成短页。仍属真实账号+真实接口的组件级证据：未做完整UI导航、未验证家庭空间分页、未覆盖厂商改版后的合同。
Round8 #197–#201按用户"需要"要求执行死代码清理，分五批并以每批模块单测验证：A删PlaybackService.teardownScope只写不读死字段(及两处赋值)、ShelfCollectionCards.cloudDriveNames零调用函数、WebDavBackupViewModel四个auto*无UI调用函数；B删6处确认未使用的import(AutoBackupLifecycleInitializer的Job、CloudDriveLibrary的isAudioFileName、StoreModule重复serializer、BookOverview两个未用别名、WebDavBackupScreen的getValue)；C删重复定义且零引用的features/cover/.../api/UserAgentFeatureFlagQualifier.kt整文件(真正定义在core/featureflag，CoverModule显式import core版)；D删SettingsViewModel与catch(Exception)逐字相同的冗余catch(OnlineSourceException)及其死import、BookmarkScreen从不showSnackbar的死Snackbar脚手架及两个死import；E收缩AppInfoProvider.installTime接口字段(生产零消费)并同步实现与3处测试fake。每批均跑对应模块单测通过；#201全量voiceUnitTest只剩CLOUD-02短页探针一个已知失败，无编译错误、无新增失败，证明清理未改变行为。**清理中驳回3处代理建议**：ShelfLibraryContent的getValue/setValue(该文件有3处by委托，删则编译失败)、ShelfOrganizeDialogs的11处import(dp/padding/bookIdsIn等实际在用)、AutoBackupLifecycleInitializer除Job外的其余6个flow操作符(均在用)。
Round8 #122在#118验证包上首次设备执行PB01真实PlaybackService销毁方法并PASS：真实播放→暂停→只释放唯一测试controller→框架接受stopService→独立只读SQLite观察到活动条目提交→50ms Main心跳responsive=true→serviceRunning=false→DESTROY_COMPLETED。该批仅保存runner与原始输出；分阶段logcat由后续#123补采。仅组件/服务生命周期窗口，不代表完整应用导航或物理机。
Round8 #123在#118验证包上首次设备执行PB01真实PlaybackService销毁方法并PASS：真实播放→暂停→只释放唯一测试controller→框架接受stopService→独立只读SQLite观察到活动条目提交→50ms Main心跳responsive=true→serviceRunning=false→DESTROY_COMPLETED。阶段logcat按BEGIN/ACTIVE_MEDIA/STOP_ACCEPTED/SQLITE_COMMIT_AFTER_STOP/MAIN_AFTER_SQLITE_COMMIT/DESTROY_COMPLETED顺序归档，未出现MAIN_STALLED分支。仅组件/服务生命周期窗口，不代表完整应用导航或物理机。
Round8 EXT02健康进程控制（#118包）通过：同一冻结APK先提交健康v2并写入checkpoint，再在新仪器进程中重开并核对注册表/脚本/QuickJS；businessReproduced=false，不把等待方法或健康控制当作中断恢复业务通过。
Round8 EXT02真实中断恢复（#118包）通过：checkpoint验证后由外部am force-stop终止仪器进程，确认旧进程消失、先导出证据再启动新进程；重开后registry/磁盘/新Android QuickJS均为已提交的v1（1.0.0），checkpoint hash与恢复报告绑定。被强停的等待方法不计PASS；仅该两次rename后/v2 registry提交前窗口，不含断电、多进程或全部kill窗口。
Round7补充：三个确认缺陷R7-PB-01/PB-04、R7-EXT-01/EXT-02与R7-WEBDAV-01/BSH-02均仅宿主组件复现。#34播放2例1FAIL，#35坏registry3例1FAIL；#37播放修后5/5。C1仅收紧FileContents.query非空返回合同，#36 documentfile7/7；完成1项清理不等于全仓清理完成。WebDAV在#43确认新增缺陷，修后回归尚待完成。MuMu完整界面未做，旧APK不能代表Round7生产修改。 #38播放完整批次实核{'tests': 172, 'failures': 0, 'errors': 0, 'skipped': 0}，exitCode=0；仍只属于宿主组件。 #39扩展9例8PASS/1FAIL：原损坏registry三例全过，Safety直接cause类型断言失败且后续文件断言未执行，EXT02当时仍待回归；48限定输入无漂移。#40 WebDAV候选在新测试258行缺参数而编译失败，fresh测试0，未读取旧XML；1075限定输入无漂移。截至#40候选未确认。 #41扩展9/9（原3例+Safety6例），48限定输入无漂移；Safety改查终端SerializationException，所有文件断言本次执行通过。#42两test任务强制重跑，15 suites共97/97（extension40+engine57），198限定输入无漂移。EXT02新增缺陷当前宿主修复通过、设备待验证；人工损坏registry不等于设备kill。#43 WebDAV三例2PASS/1业务FAIL，1075限定输入无漂移：shelf失败后改C导致配置/sources/current/shelf=C而Room/仓库cache/书签=B；直接A→C与同B重试通过。新增R7-WEBDAV-01关联原BSH-02，当前确认待修后回归；真实Room/磁盘shelf/SimpleCache加一次合成IOException，无网络/UI/设备。 #44四例2正常控制PASS/2窗口业务FAIL：真实BookRepository旧进度写入在Room提交后复活旧book（位置42000），真实DurationUpdater旧章节回调复活旧chapter（duration137200）。1077限定输入无漂移；仅宿主受控窗口，不是设备/UI；不据静态归因认定旧写入逻辑由本轮新增。生产修复已放行但本批截止尚未测试，不能记修后通过。 独立复核报告：[Round7修复回归审计](<parts/fix-regression-audit-round7.md>)。 #45修后尝试在core:webdav:compileDebugKotlin失败：WebDavLibrary第122/274行withLock返回值未使用，-Werror阻止编译；freshTestsExecuted=0，未读取或归档旧XML，不覆盖#44业务失败，不计修后通过。1083个预登记输入无漂移不证明全树无新增；schema62可能由编译阶段生成，新增输出不在该预登记输入集合内。 #46 WebDAV编译已过，但core:playback:compileDebugKotlin因DurationInconsistenciesUpdater第82行updateDurationIfPresent返回值未使用及-Werror失败。freshTestsExecuted=0、junitRead=false，不归档旧XML。1084限定输入无漂移；#44业务失败保留。lead报告已将返回false处理为return@launch，待后续执行证据，不记修后通过。 #47旧写入两窗口及两个正常控制4/4新执行PASS，1084限定输入无漂移；仅这两个宿主窗口修后通过，durable恢复、跨owner、设备及完整UI未验证。#43改第三目标缺陷仍待独立修后回归。 #48 data与playback测试源码因unused-return/-Werror编译失败，两测试任务均未执行；freshTestsExecuted=0、junitRead=false，不归档旧XML。1084限定输入无漂移；不撤销#47四例宿主通过，也不赋予本批测试通过。
Build26后的四测试静态观察未建立当时1088项完整快照，不能证明全工作区恰4测试变化/生产0；build26工件绑定只适用于其归档版本。未知时长30:00→UNKNOWN_TIME_LABEL是合同对应的期望调整，不能称oracle完全未改。每批source verification只证明列明输入范围。
Round8 #50a跨owner修前宿主15例：9预期AssertionError业务FAIL、6控制PASS，147限定输入无漂移。相同/祖先/后代root与其他owner未确认原root或已提交目标的冲突拒绝断言失败；非URL编辑、不相交pending intent及斜线边界控制通过。仅受控宿主窗口，待修后回归，不提升原94项整体状态，不宣称durable/设备/UI通过。
Round8 #50b在core:data:impl:compileDebugUnitTestKotlin失败：ExistingRowUpdateRegressionTest第77/104行unused return及-Werror；Room跨owner计划八例实际未执行，freshTestsExecuted=0、junitRead=false，禁止归档旧XML。201限定输入无漂移，不产生Room跨owner业务结论。
Round8 #49既有行更新5例与duration updater7例共12/12新执行宿主PASS；两test任务实际执行，XML时间06:11:34.817Z/06:11:36.757Z处于06:11:28.845101–06:11:52.210996 UTC运行窗口，293限定输入无漂移。仅既有更新与时长回归范围，不证明跨owner、第三目标恢复、durable、设备或完整UI通过；#48及#50b编译失败历史保留。
Round8 #50c Room跨owner修前8例：6预期AssertionError业务FAIL（应抛IllegalStateException但成功完成）与2控制PASS，errors0；XML06:12:50.089Z处于06:12:47.938831–06:13:07.889362 UTC运行窗口，201限定输入无漂移。pending原root/目标端点的相同、祖先、后代交叠拒绝失败；相邻前缀与同一intent幂等重放控制通过。lead随后报告增加同事务pending任意端点交叠拒绝，尚待独立修后执行证据；仅宿主业务复现，不记设备/UI通过。
Round8 #51修后Room跨owner8例、WebDavLibrary跨owner15例及真实61→62升级3例共26/26 fresh宿主PASS；两个test任务实际执行，三份XML均在06:14:31.808264–06:15:08.118027 UTC运行窗口内，247限定输入无漂移。两个跨owner窗口仅聚焦宿主修后通过；#50a/#50c业务失败与#50b编译失败历史保留。升级窗口覆盖全列保存、重开intent、owner主键及opId唯一性，不代表设备或完整durable恢复验收；#43第三目标恢复仍待独立修后证据。
Round8 #52注册快照1例与MediaScanTrigger resolveScanFolders既有5例共6/6 fresh宿主PASS；scanner:testDebugUnitTest实际执行，两份XML06:24:55.565Z/06:24:55.570Z处于06:24:44.288933–06:25:22.104169 UTC运行窗口，335限定输入无漂移。仅既有注册快照及resolveScanFolders回归，不是实际gate取消证明；新增gate用例待后续独立批次，不提升完整SCN或设备状态。
Round8 #53 shared gate在scanner:compileDebugUnitTestKotlin因ScannerSharedGateRegressionTest第137行多余Unit Expression is unused及-Werror失败；运行06:29:39.618266–06:29:55.623245 UTC，freshTestsExecuted=0、junitRead=false，不读取或归档旧XML。336限定输入无漂移，不产生gate取消业务结论；lead报告已删多余Unit，待后续独立执行证据。
Round8 #54 fresh XML06:58:33.478Z位于06:58:30.205133–06:58:44.053779 UTC运行窗；唯一JUnit记录initializationError，两方法should be void导致runner初始化失败。JUnit统计1失败，业务执行0，不是三个业务失败；336限定输入无漂移。fresh XML已独立归档并校验SHA。lead报告三test签名显式Unit，待后续执行，实际gate取消仍未证明。
Round8 #55 shared gate三例3/3 fresh宿主PASS，XML07:00:50.805Z处于07:00:47.612027–07:01:19.648178 UTC运行窗，scanner:testDebugUnitTest实际执行，336限定输入无漂移。真实Library/gate/Trigger验证cancel等待NonCancellable子任务收尾、recovery失败后普通重试及child失败后普通重试；scanner/shelf依赖含mock，仅这些宿主受控窗口通过，非全扫描或设备证明。#53编译失败与#54初始化失败历史保留。
Round8 #56 Browse运行07:02:41.442296–07:03:18.309949 UTC exit0且test实际执行；会话曾实读Navigation4与ViewModel12均无失败，XML分别07:02:55.631Z/07:02:55.635Z，但未及时归档，归档时已被#57的07:05:39.941Z覆盖，运行窗断言拒绝。因此原始XML归档缺失，不计为可重读归档XML验证通过，不拿#57冒充#56。375原捕获输入无漂移；lead报告Durable测试在07:02:19捕获后、07:02:38运行前落位且清单漏捕，不能宣称完整冻结。后续重新捕获重跑必须独立登记，不覆盖本批限制。
Round8 #57整体exit1，运行07:05:34.185045–07:06:03.107831 UTC；data impl因PowerAssert内部异常在测试编译阶段失败，Durable fresh0、junitRead=false，未读data旧XML。Browse --rerun实际执行，Navigation4+ViewModel12=16/16 fresh宿主PASS，XML07:05:39.941Z/07:05:40.293Z均在运行窗并独立归档。376限定输入含Durable且无漂移，仅列明范围，不扩大成全工作区冻结。保留#56漏捕/原XML缺档历史；本批不证明Durable、设备或完整UI通过。
Round8 #58 app三类fresh7例6PASS/1业务FAIL，1091限定输入无漂移。分组导入gate2/2（listing后旧路径拒绝、注册+shelf提交期间迁移等待）；旧#43 retarget3/3（第三目标、同目标重试、直接A→C）本次聚焦宿主通过，原43失败保留。删除2例1控制PASS/1竞态AssertionError：forget后迁移使B仍active且未排除，registration(A)=false；新增删除竞态修前证据，待修后回归，不提升94项或设备/完整UI。
Round8 #59 Durable Room测试编译及test实际执行，消除#57 PowerAssert编译阻断；fresh9例2PASS/7FAIL，七例均SQLiteCantOpenDatabaseException at388，数据库打开失败待定位，不认定七个业务缺陷。运行07:13:32.313798–07:14:00.842079 UTC，XML07:13:39.394Z已归档，664限定输入无漂移。保留#57编译失败；不证明完整durable恢复、设备或UI通过。
Round8 C8-1独立清理：UpdateNotifier仅去掉dispatcherProvider构造参数的private val，保留参数和scope初始化；update模块13/13 fresh宿主通过。95个限定输入无漂移，但不是全依赖闭包（documentfile未捕获），不证明全仓冻结或设备通过；app DI消费者编译尚待。原94项状态不因该清理改变，非全仓清理完成。静态报告保留其未实施时点语义，执行结论以本批归档为准。 审查依据：[Round8清理引用报告](<parts/cleanup-reference-audit-round8.md>)。

本次台账以#29（2026-12-07 12:07:26，Asia/Shanghai）为主要截止，另纳#30/#31/#32/#33已归档补充。94项均与原findings一一对应；不是94项全闭环。

| 精确状态 | 项数 |
|---|---:|
| `fixed_array_device_regression_vendor_pagination_confirmed_full_chain_pending` | 1 |
| `fixed_context_device_regression_legacy_contract_and_full_chain_pending` | 1 |
| `fixed_device_component_regression_passed_additional_checks_pending` | 87 |
| `fixed_host_script_regression_passed` | 1 |
| `fixed_repository_device_and_scanner_host_regression_passed_full_chain_pending` | 1 |
| `round7_new_defect_confirmed_fix_regression_pending` | 1 |
| `round7_new_defect_host_fix_passed_device_pending` | 2 |

明确仍未确认的协议项：**CLOUD-02**。只有宿主组件证据、设备/完整链待补的0项：。

APP-02开发脚本在其host范围闭环；其余93项不宣称完整发现结案。设备组件通过仍保留逐项limits；DATA-02为仓库设备＋scanner宿主组合证据，OL-10保留旧无上下文合同与真实CDN限制。

**PB07**：#14设备业务红、#20真实Exo管线红保留；最小修复后#21三例及#22完整模块通过，#27同test APK完整原播放八例8/8通过。**EXT02**：baseline与旧整合APK新进程old.js ENOENT红保留；新APK先healthy再真实force-stop、先导出后新PID恢复，registry/live v1及fresh Android QuickJS通过。只覆盖两次rename后/v2 registry提交前窗口，等待中被杀方法不算PASS。

#28 fresh346=345PASS/1FAIL；#29 fresh480=475PASS/5FAIL，另有cloudDrive测试编译前置失败。旧XML/UP-TO-DATE/NO-SOURCE不赋予新PASS。#29五失败分别为CLOUD02受控count101、两SAF exists前置、旧PB09时长期望、睡眠时区fixture。#30 cloudSession5/5；#31睡眠15/15＋cloudDrive25/25修正夹具后全模块通过；旧失败与编译错误保留。#32修正后SAF2＋OverviewVM16共18/18通过。#33新执行211例=210PASS/1FAIL（overview196/196，天翼14/15），32fresh suites；204旧suites不计新执行，extension-engine:test为UP-TO-DATE。1086输入无漂移；唯一失败仍为CLOUD02短页探针，不能宣称voiceUnitTest全绿。

BSH04/07旧隔离装配合同失败保留；新同store协调器/VM→Controller→VoicePlayer→独立Session组件链通过，非完整正式导航/Service E2E。真实厂商账户/CDN/计费网络不从合成组件用例推断。

详见 [矩阵](<matrix.md>)、[JSON](<matrix.json>)、[Round6索引](<evidence-index-round6.md>)。

以下为旧截止点的历史记录；其中“待执行/未确认”不代替上方当前评估。
<!-- LEDGER-RECOVERY-END -->

用户要求逐项真实验证后修复。本轮沿用94项审查清单，但旧审查结论不自动视作本轮复现。

- MuMu：`127.0.0.1:7555`，Android 12，型号 HBP-AL00，900×1600，density 320。
- 正式包 `app.timbre.audiobook` 保留；实验只使用 `app.timbre.audiobook.validation`，不清除或修改正式包数据。
- 943个工作区源码/配置文件已归档，包含用户未提交改动。路径和SHA-256见 [基准清单](<baseline-source.json>)；本地归档在 `.device-validation/review-fixes-20261207/workspace-baseline.zip`。
- 基线APK SHA-256：`CE4CBE389984D426CEEF0824CAC9F1507A25841F60609625308DE2BEC95C69E2`。
- 首批仪器APK SHA-256：`15244789600C9572D7250106500CCFA60BD934EBE5A34F5E3C24325E82AC9B1E`。
- 状态与证据索引见 [逐项矩阵](<matrix.json>)，默认 pending，不因静态审查自动改为确认或已修复。

## 已取得的设备证据

OL-02：在MuMu Android 12执行真实生产 `OnlineChapterFileCache`，构造器通过反射传入验证包cacheDir内新建临时目录。测试使用Kotlin真实`deleteRecursively`，不是JDK自写删除模型。

- 同源目录存在：`clearBook("controlled-source", "..")` 返回true，旁书合成音频消失，隔离边界断言失败。
- 同源目录不存在：缓存根哨兵仍存在，对照用例通过。
- 恢复型 `source="..", bookId="."`：真实生产fileFor路径canonical后位于缓存根外，包含断言失败。
- 结果：3个设备测试，2个失败。此证据确认Android组件的越界路径和同源误删，不冒充完整界面入口或整个filesDir删除实测。原数据未参与。
- 证据：`.device-validation/review-fixes-20261207/OL-02-baseline-instrumentation.txt`。
- 同一初始仪器APK重放修复后3例全部通过；修复APK SHA-256 `72A1FA655EAAF74C2A86FBF070844F5BB3DA0E1CEB4350C743408665F7A98E24`，结果见 `.device-validation/review-fixes-20261207/logs/OL-02-fixed-device-01.txt`。书架UI入口仍另待验证。

第二批已在MuMu顺序执行47个仪器用例：网络5(3失败2对照通过)、网盘13(12失败1对照通过)、备份6(4失败2对照通过)、WebDAV7(7失败)、扩展11(7失败4对照通过)、Room迁移4(4失败)、Activity重建1(1失败)。均有逐例原始堆栈；不能把所有失败计为新的独立问题。网盘total=101探针是受控合同输入，厂商总数语义未证实，不作为协议事实。已授权对应确认问题修复，修复后仍需相同场景回归。

- 原始设备输出：`.device-validation/review-fixes-20261207/logs/device-round3-baseline-network-cloud-backup-webdav-extension-data-app.txt`。
- 逐例结果：同名 `.summary.json`，47例中38失败、9通过；其中包含正常对照和同一问题的不同触发场景，不能等同于38个独立发现。
- 原始合成文件证据归档：`.device-validation/review-fixes-20261207/round3-device-evidence.tar`（128项、约6.8MB），仅来自验证包的audit-evidence/validation-evidence。

ADB `am instrument`进程即使有JUnit失败也可能退出0；判断以仪器状态、失败堆栈和最终测试统计为准，不以shell退出码代替测试成功。

## 构建环境记录

首次带属性的PowerShell命令被解析拆分，任务选择阶段失败，未执行测试；引用完整`-Pvoice.applicationId=...`参数后修复。首次offline仪器构建缺少既有版本依赖；正常联网补齐后成功。禁用configuration cache的尝试被Isolated Projects配置拒绝，随后保留项目配置成功。未修改依赖版本、签名或发布配置。

## 后续实际执行批次

Round4 复用完全相同的 round3 仪器 APK 重放修复 app，共 50 方法、45 PASS、5 FAIL。cache 3/3、network 5/5、backup 6/6、WebDAV 7/7、extension 11/11、launch 1/1 通过；cloud 12 PASS 与一条未证实厂商 count 合同探针失败；四条迁移仍需新仪器和后续修正重测。详见 [逐例输出摘要](../../.device-validation/review-fixes-20261207/logs/device-round4-fixed-existing-components-01.summary.json)。设备组件通过尚不代表相关模块或完整应用流程通过。

补充设备证据包括实际关闭预取后缓存继续增长、详情移架残留原文件夹成员、点击第2章后已READY队列仍第1章，以及真实LazyColumn重复key异常。PB01旧销毁例0.583秒通过且watchdog未触发，但没有等待非空活动媒体，不能确认或排除Room提交后的Main恢复问题；增强活动媒体与独立SQLite观察用例仍待执行。

归档 [设备文件清单](../../.device-validation/review-fixes-20261207/round4-all-before-round5-device-evidence.json) 记录247条、13,989,376 bytes，SHA-256 `fbd900f822602278762f20a38a2edaceb72d2dcba3e208347fdef08fc552ab12`。归档只含隔离包两个合成证据目录，多次运行累计文件须结合用例标签和实际安装APK哈希判读。

Round5 在 [冻结副本](../../.device-validation/review-fixes-20261207/round4-jvm-workspace/AGENTS.md) 执行88条宿主方法，34 PASS、54 FAIL、0 errors；[原始XML索引](../../.device-validation/review-fixes-20261207/logs/round5-isolated-old-production-ui-scanner-01-junit/summary.json) 保留每条用例。Widget测试编译修正后另实跑10条，5 PASS、5 FAIL，见 [Widget XML索引](../../.device-validation/review-fixes-20261207/logs/round5-isolated-widget-baseline-02-junit/summary.json)。本批生产来自round4-complete归档，另有明确记录的test-only overlay，不是同时在修改中的主工作区。

逐例核查已排除两类设施失败：SCN-09在改track ID前的样本健康章节数断言失败；BSH-06两宿主例均在文档exists前置失败、尚未构造删除ViewModel。它们不能计业务复现。SCN-01/02/04..08/10..12、SET-03、WebDAV VM竞态、SET-02、BSH-01/03、PUI-02/07、SV-02已有对应真实生产组件的目标断言，证据层级仍为JVM/Robolectric。PB01修正cleanup后为无附带清理错误的受控JVM机制红，仍不是Android Room已复现。

以上是较早执行时的历史记录。Round5 隔离app/test现已成功构建并归档；前述“正在编译”和“待执行”不代表当前状态。后续新证据和未完成范围如下，94项工作仍未完成。

## 本次实核截止与精确状态

证据截止：**2026-12-07 10:41:40，Asia/Shanghai**。本次亲读round5原始仪器输出、逐例summary、命令/APK metadata、对应JVM XML，并核入lead在整理期间补交的round6真实provider基线。截止后的新7方法迁移/扩展批次、主core回归与播放批次留待下一轮单独核入；这里不追溯赋予它们测试结果。

[JSON总台账](<matrix.json>) 保持原94个ID、级别和原发现字段；[可读矩阵](<matrix.md>)列出每项当前状态；[实核证据与SHA-256索引](<evidence-index-round5.md>)记录17个批次、107份实际读取/解析或核算的输入。新增[登记脚本](<tools/record_reviewed_device_round5.py>)按原有deviceRuns/automatedRuns增量登记，并在run级补充实际安装APK、raw完整性与逐例分类，保留旧run、旧前置失败及旧限制。旧摘要误标完整时不改写原文件。

| matrix.json中的精确status | 项数 | 含义 |
|---|---:|---|
| `fixed_device_component_regression_passed_additional_checks_pending` | 38 | 所列设备组件修后场景已过；相关模块、额外入口及完整应用流程待补 |
| `fixed_host_component_regression_passed_device_regression_pending` | 7 | 所列宿主组件修后场景已过，设备/完整链待补 |
| `fixed_host_script_regression_passed` | 1 | APP-02真实Windows开发脚本闭环 |
| `fixed_array_device_regression_protocol_probe_unconfirmed` | 1 | CLOUD-02错误数组子场景已绿，厂商分页合同探针未确认 |
| `fixed_context_device_regression_legacy_contract_and_full_chain_pending` | 1 | OL-10新chapter上下文3绿；旧无上下文合同失败保留，完整HLS链待补 |
| `fixed_repository_device_regression_scanner_regression_pending` | 1 | DATA-02仓库设备绿；后续scanner调用链修后回归待补 |
| `reproduced_device_fix_or_regression_pending` | 24 | 已有有效设备业务红，修复或同场景绿色待补 |
| `reproduced_device_ui_fix_in_progress` | 2 | WEBDAV-UI-01/04已有设备UI红，修复后设备绿色待补 |
| `reproduced_host_component_device_or_fixed_regression_pending` | 18 | 已有宿主组件红，设备或修后绿色待补 |
| `reproduced_controlled_host_mechanism_device_confirmation_pending` | 1 | PB-01只有受控宿主机制红，Android销毁/Room确认待补 |
| **合计** | **94** | **此计数不是“94项修好”或“94项设备复现”** |

没有仅因静态审查而保留为`pending`的项目，但各项仍有上表所示层级和缺口；PB-01尤其没有取得设备业务红。组件用例数、失败事件数和发现项数不能互换。

## Round5设备证据与归属

[Round5完整工件清单](<../../.device-validation/review-fixes-20261207/round5-complete-artifacts.json>)绑定源码ZIP SHA-256 `52420536fd04faeb4da6987e77e73b6baf44f0271b1fa2bd5978f54206e65168`、app `629ca2a0dc89482e3a9d6cabbd81672256befc7c3551321044232fdcb56902ef`、test `fd9072023c8e35418fac0171ce6ffc82d52a952b6cd7ba1ce427c67d95b7d342`。后续主工作区的scanner、BSH-02、共享服务、播放器UI和transport READY修改不是该APK的已测内容。

[fixed-online-data-cover原始结果](<../../.device-validation/review-fixes-20261207/logs/device-round5-fixed-online-data-cover-01.txt>)完整51方法，**48 PASS / 3 FAIL**：

- data20全部PASS，构成为新仪器迁移4＋repo9＋实时时钟1＋新增CLAIM6。CLAIM6只验证新API合同，包括真实WAV保存位置播放、SAF完整身份、冲突不覆盖和事务回滚，不能冒称旧app6条红→绿。DATA-02这里只证明仓库屏障场景，后续scanner修复另待回归。
- Online15中14PASS；唯一失败是旧OL-10单参无上下文取头仍返回空map。新chapter上下文独立3方法全部PASS；不据此声称真实CDN/Media3解码全链通过。
- BSH-04同一原collections store、稳定BookId和原JSON绑定正式协调器的真实按钮2/2PASS；原未绑定合同的旧失败保留。
- cache3/3、network5/5、裁剪像素1/1PASS。网络含WD-T01对照，普通流/下载的异源与同源结果均可追溯。
- configured DAV取消2条有效业务红：body抛`Unbalanced enter/exit`；headers已确认鉴权与gate、cancel返回，但1500ms内worker未停。

旧app补证使用[兼容旧DI图仪器](<../../.device-validation/review-fixes-20261207/round5-compatible-old-graph-artifacts.json>) `27fd5ca03f276227effd2a472dc7f45f12c2b1293d8aeac22505df0dc41d34e7`。初次把新图test搭旧app的[启动崩溃](<../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-service-scanner-data-01.txt>)缺`OnlineShelfRemovalProvider`，零方法执行，未计业务红。

| 旧app设备批次 | 实核结果与边界 |
|---|---|
| [service-scanner-data-02](<../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-service-scanner-data-02.txt>) | 26方法7PASS/19FAIL＝9业务红＋10前置阻断；footer的25是失败事件，Scanner每方法Before/After各报错，不能计25个失败方法。SHUI01双向配置2红、SV02换区2红、SV03/04各1红、SHUI04双红、DATA06有同collector健康阶段的真实1红。SV01四项反射前置、Scanner六项bootstrap前置都不算业务红。 |
| [sv01-hidden-api-03](<../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-sv01-hidden-api-03.txt>) | 完全相同app/test，仅instrumentation加`--no-hidden-api-checks`；2业务红/2控制PASS。成功后真实监听残留1，连续成功累计[1,2,3]；未改全局设置，不声称物理摇晃或功耗。 |
| [bookshelf-add-extension-01](<../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-bookshelf-add-extension-01.txt>) | **选择14、仅报告9、Process crashed，partial**；6业务红/2PASS/1夹具崩溃。SET02双红、BSH01双红、BSH03顺序红、BSH02成员迁移红；BSH02冲突例getFilesDir失败不是业务证据。剩余2个BSH02控制和3个SHUI02未报告。旧summary的complete=true误标保留，run级已纠正。 |
| [extension-warning-02](<../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-extension-warning-02.txt>) | 中文1业务红、安装/QuickJs解析1控制PASS、英文5秒显示前置失败。中文实际卸载仍保留12000ms，但fresh c2解析失效，文案仍保证可播放；截止点尚无英文业务红。 |
| [playback-ui-01](<../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-playback-ui-01.txt>) | 完整8方法7业务红/1确认按钮控制PASS。PB03持久目录ADC而实际队列ABC；PB04新独立observer仍旧book；PB06重试bind仅1次。PUI01跨章松手误seek、PUI06 IME不关闭及重复保存、PUI07显示12秒保存10秒均到目标oracle。 |
| [widget-01](<../../.device-validation/review-fixes-20261207/logs/device-round5-baseline-widget-01.txt>) | 10方法4业务红/1protected广播权限阻断/5控制PASS。PUI03两布局reapply仍GONE；PUI04暂停同章seek未刷新；PUI05 UPDATE在render gate未完成时先结束。OPTIONS发出前被系统权限拒绝，不算其业务红；不声称真实系统杀冷进程。 |
| [active-teardown-01](<../../.device-validation/review-fixes-20261207/device-round5-baseline-active-teardown-01/instrumentation.txt>) | PB01在销毁前完整行稳定前置失败：chapter/position相同，但lastPlayedAt在800ms内37.122→37.132；watchdog未触发。尚未取得销毁＋Main阻塞＋DAO提交＋Main恢复待调度四联证据。 |

[诊断批次](<../../.device-validation/review-fixes-20261207/logs/device-round5-fixed-dav-cancel-stack-02.txt>)保留629 app，仅换[诊断test工件](<../../.device-validation/review-fixes-20261207/round5-dav-diagnostic-artifacts.json>) `1aec84337ead95fa4ef0c02c8351af384d79eb7bd78dabe4396822c2df4c7916`：body再次有效业务红，headers这次停resolver配置前置，不能再写成2条业务红。首轮headers有效红保留。[真实取消内部栈](<../../.device-validation/review-fixes-20261207/logs/round5-dav-cancel-cause-stack-01.txt>)证明close丢弃正文时再次socket read并触发AsyncTimeout重入；这是取消线程栈，不冒称完整worker栈。后续transport源码READY仍待新构建回归。

## JVM补证与真实provider后续

[冻结629来源首批JVM](<../../.device-validation/review-fixes-20261207/logs/round5-frozen-fixed-core-data-review-search-01-junit/summary.json>)实际71方法66PASS/5FAIL：online39/40、playback11/11、迁移5/5、SHUI03语义4/4、BSH7/11。保留首批OL09失败与BSH四个调度timeout；仅修测试手动时钟/dispatcher后，后续[06定向批次](<../../.device-validation/review-fixes-20261207/logs/round5-fixed-ol09-manual-search-unconfined-06-junit/summary.json>)13/13PASS，不能称71方法整批重新全绿。旧生产[05 OL09](<../../.device-validation/review-fixes-20261207/logs/round5-ol09-manual-clock-old-05-junit/summary.json>)同手动时钟2/2业务红；[07旧BSH](<../../.device-validation/review-fixes-20261207/logs/round5-old-search-unconfined-07-junit/summary.json>)8方法7业务红/1控制PASS，无timeout或新coordinator混入。

[SCN09合法track夹具](<../../.device-validation/review-fixes-20261207/logs/round5-isolated-scn09-valid-track-baseline-04-junit/summary.json>)2方法1控制PASS/1业务红：先通过无chpl回退、108章健康验证；仅把tkhd/chap ID2→7后表不变，真实处理器返回空marks。原坏夹具108期望却仅1章的失败仍保留为前置失败。旧Windows迁移CANTOPEN亦保留原分类；[修正磁盘夹具后5方法](<../../.device-validation/review-fixes-20261207/logs/round5-isolated-data-migration-baseline-03-junit/summary.json>)实际进入旧迁移，4业务红/1Set控制PASS，再与修复副本迁移5/5绿色分别登记。

lead在本次整理期间补交[round6真实provider原始日志](<../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-real-provider-scanner-delete-01.txt>)，已逐行核完453行及[实际安装元数据](<../../.device-validation/review-fixes-20261207/logs/device-round6-baseline-real-provider-scanner-delete-01.json>)。旧app＋[pure-Java provider兼容仪器](<../../.device-validation/review-fixes-20261207/round6-compatible-provider-playback-artifacts.json>) `e80eb0bc74f086ee37f54b96f577bf69d8c39a1b06aab8a3cb946b4e987fdeff`完整8方法3PASS/5业务FAIL：opaque WAV与grant/revoke两控制PASS；SCN03 metadata/children/重试3红，SCN05 nested walk1红；BSH06健康真实删除控制PASS、慢例先健康后慢，350ms Main未响应，栈在真实DeleteBookViewModel149→SingleDocumentFile.delete→Binder，实际删除/Room停用/成员清理断言通过后才在124失败。这是有限受控SAF阻塞，不冒称实际ANR；旧bootstrap失败均保留。

## 仍需完成的项目

Round8 #101–#129 的增量证据已登记（最新[台账apply](<../../.device-validation/review-fixes-20261207/logs/round8-ledger-through129b-apply.json>)与[幂等检查](<../../.device-validation/review-fixes-20261207/logs/round8-ledger-through129b-check-idempotency.json>)通过），下列清单已按新证据调整；**没有任何一项因组件证据自动结案**。

- 已有设备红但本截止点修后绿色仍缺：SCN-03/05；PB-03/04/06/08；BSH-01/02/03/06；PUI-01/03/04/05/06/07；SET-02；SHUI-01/02/04；SV-01/02/03/04；WEBDAV-UI-01/04。
- 仅宿主业务红、设备或修后绿色仍缺：SCN-01/02/04/06/07/08/09/10/11/12；WEBDAV-UI-02/03；PUI-02；SET-03。当前READY源码不等于已编译或测试通过。
- 宿主修后已绿但设备或完整链待补：PB-02/05/07/09、BSH-05/07。SHUI-03已由[#113/#115/#117](<parts/shui03-device-106-115.md>)取得真实Play组件设备证据（6/6含显式无触摸OnClick），但#113 `expected2/actual5`根因未决，完整App入口、TalkBack与Google Play接口仍缺。
- 特殊缺口：DATA-02后续scanner调用链；CLOUD-02厂商count协议语义（#73短页探针仍expected101/actual1）。CLOUD-02已用[真实天翼账号打通列表链路](<parts/cloud02-real-account-probe.md>)，但该账号最大目录67项<PAGE_SIZE=100，四次多页取证尝试均因签名未被接受而失败且未改动任何云端数据，厂商count语义仍未确认。OL-10旧合同迁移与真实Media3/CDN全链。PB-01已由[#122/#123](<parts/device-components-round8-118-125.md>)在#118包上取得真实服务销毁设备证据，但仅单次窗口、非完整导航。
- [四个突变实验](<parts/mutation-experiments-round14.md>)用"故意破坏生产逻辑看测试是否变红"验证了oracle：SCN-12、WD-T01、EXT-04的oracle有效（静态审查最初判其假绿/自证属过严，已撤回），BSH-02的两个迁移测试确为自证、有效oracle只有`RemoteUrlMigrationShelfRegressionTest`。另需注意SCN-12首次新增的正控制曾空转，已修正。
- WEBDAV-UI-05/06/07已由[#119/#120](<parts/device-components-round8-118-125.md>)补齐真实组件设备证据；其中四个active-old探针是**测试反射干预下未取消旧请求的generation保护推断**，不是已取消结果交付，也不是直接VM catch观测。
- EXT-02已由#118包上的健康控制与真实外部force-stop窗口取得设备证据，被强停的等待方法不计PASS；断电、多进程及提交后清理故障仍未覆盖。
- 其余项已过所列设备组件场景，仍按每项limits补完整应用入口、相关模块/全量回归与未覆盖分支。APP-02是独立host脚本闭环，不能算Android流程。
- SleepTimerIntegrationTest已在设备首次执行（[#129](<../../.device-validation/review-fixes-20261207/logs/round8-sleeptimer-integration-129.txt>)）：定时模式通过，章尾模式因`runTest` 1分钟超时内测试体未完成而失败，等待停点与根因未确定，SV各项不因此关闭。

主工作区后续READY修复、全量`voiceUnitTest`、最新隔离组装、MuMu完整流程以及相对最初工作区快照的最终diff审核仍需lead整合。该截止点之后的运行单独增量登记，**本记录不结项**。

