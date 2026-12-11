# post73 静态疑点：整库Flow首次订阅前可能漏章节事件

状态：**静态条件推导，未执行新测试，未确认为运行缺陷**。绑定 [post73固定差异](<baseline-diff-audit-round8-post73-01-production.diff>) SHA-256 `3ecc8ed543ad26d09e574ebd4ae0f101dcd1613bfbde746f462b053e16401016`，其中 [BookRepository实现](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/BookRepositoryImpl.kt>)为 `9f992c8a8f8ab7d66f142706c1df01e9ff2a400be77339fd570d259ecfa1454e`，本轮实读其1–110及168–219行；[ChapterRepo实现](<../../../core/data/impl/src/main/kotlin/voice/core/data/repo/ChapterRepoImpl.kt>)为 `477d5cc2e03de308f30749ba848465cfd3ccd6a0a79c0812604f88f591058e6d`，实读全文110行。

具体路径：BookRepositoryImpl59–70行整库flow中，`chapterRepo.changes`经过filter/conflate/map后，以68行`onStart { emit(active.mapNotNull { it.book() }) }`计算初始列表。onStart逻辑先于上游SharedFlow真正开始collect。ChapterRepoImpl34–37行是replay默认0、extraBufferCapacity64的MutableSharedFlow；没有订阅者时该buffer不能为未来订阅者保存历史事件。BookRepositoryImpl182–198行逐本、逐章读取并组装快照，因此初始组装不是跨章节的原子读取。

触发条件推导：

1. 单一整库collector初次订阅，或content发新值使flatMapLatest重建子flow；这时内层changes尚未订阅。
2. 一份active内容含c1和c2，初始组装已读到c1旧元数据，随后在c2读取处挂起。
3. 此时实际c1更新/cache发布并发送changes(c1)。确认本collector尚未订阅changes；若测试使用独立SharedFlow，可同时断言subscriptionCount=0及tryEmit成功。
4. 放行c2，onStart发出的列表仍含已捕获的c1旧对象，再进入changes订阅。若之后没有content或chapter事件，就可能保持旧列表。

该模式在初始per-book flow92–108行已有，本轮将相同onStart模式带入整库flow59–70行。因此不能笼统报告“全部订阅缺陷本轮新增”；本次疑点只针对新增的整库观察路径。仍需真实生产方法与受控gate运行，不能把这个调度推导写成现有设备红或无条件必现。

建议最小宿主机制测试，不需要改生产或通过sleep撞窗口：

- 真实BookRepositoryImpl，单书两章content；contentRepo.flow返回稳定StateFlow。ChapterRepo使用轻量受控实现：map保存最新章节，`changes`为上述replay=0的SharedFlow，prefetch可直接返回。
- 第一次get(c1)返回duration=1000对象；第一次get(c2)先complete `secondReadEntered`，再await `allowSecondRead`。书对象/content要合法，当前章在列表中。
- collector启动真实repo.flow，等待secondReadEntered；断言尚无结果。把c1换为duration=2000的新对象，发送changes(c1)，记录subscriptionCount=0，再放行c2。
- 读取初始emission、使scheduler运行到changes订阅稳定。目标oracle：collector最终必须观察duration=2000；若只有旧1000并且后续无事件，应记录机制失败；另同步调用repo.get(id)确认当前getter确能得到2000，排除更新没有写入夹具。
- 健康控制：无gate的初始2000应立即正确；订阅完成后更新c1为3000并发同一changes，应能看到3000。保留collector同一性，不能重订阅使目标用例冲绿。
- 先用StandardTestDispatcher/runCurrent和显式deferred协调，不用advanceUntilIdle跨越永久collector，不用长超时作为唯一根因证据。测试需要记录实际订阅时点、两次读取/发射值和最终observed列表。

该方案用受控ChapterRepo是限定调度的宿主机制，不能外推真实Room必然撞到该窗口。若要补真实实现：已有DAO+cache场景下，可用真实ChapterRepo委托在get(c2)前设置gate并把put(c1)交真实实现，仍通过独立subscriptionCount观察包装后的订阅时点；不能用get(c1)返回同一个已变对象掩盖快照问题。修复方式应在复现后由lead决定，避免仅在初始组装末尾重复读取而仍留下另一订阅缝隙。
