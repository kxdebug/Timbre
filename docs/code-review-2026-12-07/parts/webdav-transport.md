# core/webdav 非备份审查

审查日期：2026-12-07。依据当前磁盘内容，先完整读取根 [AGENTS.md](../../../AGENTS.md) 与 [架构文档](../../architecture.md)，再完整、分段通读本报告范围内的源码、现有测试与 [模块构建配置](../../../core/webdav/build.gradle.kts)。源码树没有模块自有 Android manifest。没有阅读旧审查报告，没有修改生产或测试文件，没有启动其他代理。本代理未自行执行 Gradle；统一运行结果见 [validation.md](../validation.md)。备份专用类与清理/MOVE 条件竞态归 backup 代理；子目录扫描错误传播归 scanner 代理；预取取消桥归 playback 代理。

确认 7 项：P1 1 项、P2 6 项；无 P0/P3。除第一项有独立运行证据，其余为当前源码与调用链静态确认；复现步骤不表示已经运行对应 Android 测试。覆盖明细见 [coverage JSON](../coverage/webdav-transport.json)。

## WD-T01 · P1 · 跨域重定向后的 Digest 挑战会取得原服务器的认证响应

**最小位置：** [WebDavDigestAuthenticator.kt:29–39](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDigestAuthenticator.kt#L29-L39)。鉴权器只限制重试次数并挑选 Digest 挑战，没有校验响应请求是否仍在配置服务器的 origin/路径内；随后在 [97–100 行](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDigestAuthenticator.kt#L97-L100) 给该请求重新加认证头。

- **触发与影响：** 配置的 WebDAV 地址或音频资源返回跨 origin 重定向，目标站点返回自己的 `401 WWW-Authenticate: Digest`。目标会取得原 WebDAV 用户名和可用于离线猜解口令的 Digest 响应；不需要它属于原认证域。这里不声称泄露了明文口令。
- **复现：** 服务 A 的 GET 返回一次 302 到 host、port 均不同的服务 B；B 第一次返回合成 Digest 挑战，再记录第二次请求。使用当前鉴权器源码和项目同版 OkHttp 5.5.0，B 的首次请求 `Authorization=null`，第二次得到 `Digest username="review-user" ...`；合成密码离线重算响应一致，最终 HTTP 200。
- **根因与证据：** [WebDavClient.kt:110–117](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt#L110-L117) 将只保存用户名和密码的鉴权器附到默认允许重定向的客户端；播放 [WebDavDataSource.kt:116–118](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt#L116-L118) 使用同一配置。OkHttp 剥离旧 Basic 后，应用鉴权器又在新 origin 主动授权。直接编译的是当前磁盘鉴权器，未依赖模块 build 产物；[源码、精确命令与合成输出](../evidence/webdav-digest-redirect.md) 已保存。
- **修复方向：** 鉴权器持有明确允许的服务器 origin 与规范化路径边界，在处理任何挑战前拒绝越界请求；重定向策略也应绑定该作用域。保留合法同域跳转测试，并增加不同 host/port、HTTPS 降级及同 origin 越界路径的拒绝测试。

## WD-T02 · P2 · 关闭已启用的播放缓存后仍继续写盘，且逐出停止

**最小位置：** [WebDavPlaybackCache.kt:78–81](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt#L78-L81)。先返回已有 `simpleCache`，之后才检查 `maxBytes <= 0`。

- **触发与影响：** 本进程已经播放过一个远端章节而创建缓存，然后在缓存页选择“关闭”，再继续播放未缓存的内容。后续打开仍使用原 SimpleCache；上限已经为 0，逐出器同时停止逐出，因此关闭状态下仍持续占用磁盘，长期播放可无上限增长。
- **静态复现：** `cacheOrNull()` 创建实例 → 设置 `maxBytes=0` 并等待设置监听清理完成 → 再次 `cacheOrNull()`，仍返回同一实例 → 新章节仍通过 CacheDataSource 写入。
- **根因与证据：** [设置页:130–135](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavCacheScreen.kt#L130-L135) 把关闭准确映射为 0；[ViewModel:48–51](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavCacheViewModel.kt#L48-L51) 原样持久化。监听器 [WebDavPlaybackCache.kt:49–57](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt#L49-L57) 仅调用 `clear()`，而 [102–106 行](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt#L102-L106) 不会移除实例。[WebDavCachingDataSource.kt:29–36](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavCachingDataSource.kt#L29-L36) 见到非空实例就启用缓存；[WebDavCacheEvictor.kt:49–50](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavCacheEvictor.kt#L49-L50) 在上限 0 时直接返回。现有 [关闭缓存测试:25–49](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavPlaybackCacheTest.kt#L25-L49) 只检查一次清空，没有检查后续打开或新增写入。
- **修复方向：** 在返回已有实例前先检查关闭状态，使新打开绕过缓存；同时协调正在读写的缓存数据源与清理，保证关闭后不会重新留下数据。补充“已创建实例后关闭，再播放新资源”的测试。

## WD-T03 · P2 · 无法解密服务器口令会被当成注册已删除，返回成功空书源

**最小位置：** [WebDavFolders.kt:112–114](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavFolders.kt#L112-L114)。`byId` 为 null 就成功返回空列表，注释把该分支仅解释为服务器已删除。

- **触发与影响：** 已导入 LibraryRoot 的服务器记录与注册仍然存在，但其密码因 Keystore 丢失、密文损坏等无法解密；此时另有可访问的本地书或远端书。扫描会将这个 root 的书视为消失并下架，无法走“远端失败应保留旧书”的分支，也不会利用已存的 `lastExpandedUrls`。
- **静态复现：** 保留服务器条目和 root 的 `lastExpandedUrls`，令 `WebDavSecrets.decrypt` 对该密文返回 null；收集 `books().first()`。该 root 贡献 `[]` 而不是失败或旧 URL。将结果与另一正常源一起扫描，丢失的 root 书会被设为 inactive。
- **根因与证据：** [WebDavCredentialResolver.kt:88–95](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavCredentialResolver.kt#L88-L95) 明确会从可用快照排除无法解密的服务器，因此 `byId=null` 不等于服务器不存在。[MediaScanTrigger.kt:240–257](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanTrigger.kt#L240-L257) 仅在源抛错时禁止失活；成功返回的列表会允许失活，[MediaScanner.kt:60–61](../../../core/scanner/src/main/kotlin/voice/core/scanner/MediaScanner.kt#L60-L61) 执行 `setAllInactiveExcept`。现有 [服务器删除测试:113–128](../../../core/webdav/src/test/kotlin/voice/core/webdav/WebDavRemoteBookSourcesTest.kt#L113-L128) 只覆盖记录确实不存在，没有覆盖仍存在但无法解密的情形。
- **修复方向：** 区分“不存在”和“存在但凭据不可用”；后者应作为认证/不可达失败向上传递，或携带失败状态保留 `lastExpandedUrls`，而非返回可证明删除的成功空结果。

## WD-T04 · P2 · DAV 的逐资源错误被当作成功目录快照，可能覆盖书源展开记录

**最小位置：** [MultiStatusParser.kt:50–60](../../../core/webdav/src/main/kotlin/voice/core/webdav/MultiStatusParser.kt#L50-L60)。解析属性后就构造资源，整个解析过程没有读取 `response/status` 或 `propstat/status`。

- **触发与影响：** HTTP 为 207，但请求目录在 multistatus 内返回 `403`、`503` 等资源级错误；或部分资源明确返回失败。请求目录自己的 response 又被 skipSelf 剔除，结果可能变成成功 `[]` 或不完整结果。LibraryRoot 会用它覆盖上次展开 URL，后续扫描可能将漏掉的书下架；浏览界面也把失败显示成空目录。
- **静态复现：** 已有记忆展开的 root `/dav/` 返回：

  ```xml
  <d:multistatus xmlns:d="DAV:">
    <d:response>
      <d:href>/dav/</d:href>
      <d:status>HTTP/1.1 503 Service Unavailable</d:status>
    </d:response>
  </d:multistatus>
  ```

  外层 HTTP 207。当前解析器忽略 503，再由 [83 行](../../../core/webdav/src/main/kotlin/voice/core/webdav/MultiStatusParser.kt#L83) 删除 self，返回 `[]`。有其他正常书源时，后续失活保护不会触发。
- **根因与证据：** [WebDavClient.kt:503–512](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt#L503-L512) 仅凭外层 207 认定可用；[WebDavFolders.kt:117–129](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavFolders.kt#L117-L129) 在无异常时记忆该结果，只有异常才触发回退。`propstat` 多组结果也会互相覆盖属性，未限定成功组。
- **修复方向：** 保留并校验 DAV 根结构、response 级状态和 propstat 级状态；请求目录读取失败或列表不完整必须向上报告，不得写入成功展开缓存。仅采纳成功 propstat 的属性，并区分“缺少可选属性”与“无法确认资源类型/读取失败”。增加上述 207 包含 503/403、混合成功失败及多 propstat 的测试。

## WD-T05 · P2 · 206 的 Content-Range 不校验，错误区间会进入持久播放缓存

**最小位置：** [WebDavDataSource.kt:129–139](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt#L129-L139)。仅对 HTTP 200 手工跳过前缀，206 则直接从响应体起点读，未校验 `Content-Range` 是否对应请求的 offset。

- **触发与影响：** NAS 或其反向代理错误返回 206，例如请求 `bytes=40-49` 却返回 `Content-Range: bytes 0-9/100` 及首 10 字节。当前代码把这些字节当作 offset 40 的内容交给 Media3，读缓存时又会写入错误位置，造成拖动后错误音频、解码失败，且错误数据能跨重试和进程重启保留。
- **静态复现：** 构造位置 40、长度 10 的 DataSpec；服务端按上例返回 206。`isSuccessful` 为真，跳过逻辑只适用 200；`open()` 返回 10，`read()` 直接得到位置 0 的字节，既不报错也不纠正。通过正常缓存工厂读取同一 DataSpec 后重复读取，会使用错误 span。
- **根因与证据：** [WebDavDataSource.kt:103–109](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt#L103-L109) 发出准确 Range，但 [121–139 行](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDataSource.kt#L121-L139) 对返回区间没有任何解析或约束；[WebDavCachingDataSource.kt:31–36](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavCachingDataSource.kt#L31-L36) 直接将它作为 CacheDataSource 上游。
- **修复方向：** 校验单范围 206 的 Content-Range 语法、起始位置、响应长度与总长度，拒绝起点不符或矛盾的响应，再允许写缓存；测试正常 206、忽略 Range 的 200、起点错误、缺失/矛盾 Content-Range 与截断响应。

## WD-T06 · P2 · 进程重启后直接清缓存不触及已有磁盘内容

**最小位置：** [WebDavPlaybackCache.kt:102–105](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt#L102-L105)。没有创建本进程 `simpleCache` 就直接返回。

- **触发与影响：** 先缓存大量音频，切回一本本地书后退出或杀进程，再重新打开应用并在任何远端缓存使用者启动前进入设置点击清空缓存。磁盘缓存不会被删除；关闭缓存也会调用同一空操作。缓存页还因 [98–99 行](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt#L98-L99) 报告 0 字节而掩盖实际占用。
- **静态复现：** 让 `webdav_cache` 目录已有 span，然后构建新的 WebDavPlaybackCache，直接调用 `clear()`；`simpleCache` 初始为 null，无任何磁盘操作执行，原文件仍在。此触发不依赖第二项的“实例已存在”条件。
- **根因与证据：** 实例仅在 [cacheOrNull():78–89](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavPlaybackCache.kt#L78-L89) 懒创建，查询用量和清空均只看该实例，忽略可持久存在的目录。设置页 [ViewModel:66–69](../../../features/webdav/src/main/kotlin/voice/features/webdav/WebDavCacheViewModel.kt#L66-L69) 没有初始化步骤。
- **修复方向：** 清空/用量查询应安全打开并索引现有缓存，或在确保没有活跃实例和文件锁冲突时使用缓存库提供的磁盘删除 API；即使设置已关闭也应能回收旧目录。补充跨两次缓存对象生命周期的清理测试。

## WD-T07 · P2 · 修改服务器地址时未迁移排除列表，手动移除的书重新出现

**最小位置：** [WebDavLibrary.kt:192–195](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L192-L195)。迁移源 URL 与上次展开 URL 时遗漏同一对象的 `excludedUrls`。

- **触发与影响：** 从 LibraryRoot 手动移除某本书后，把同一个 NAS 的旧地址改成新域名、端口或根路径。已有书和注册会迁往新地址，但排除记录仍含旧前缀；新扫描无法匹配排除记录，被用户删掉的书重新导入。
- **静态复现：** root 为 `https://old/dav`、排除列表含 `https://old/dav/book`；保存同一 serverId 的新地址 `https://new/dav`。`rewriteRegisteredSources` 只改 root 和 lastExpandedUrls，下一次列出 `https://new/dav/book/` 时不在排除集合，重新加入书源。
- **根因与证据：** [WebDavFolders.kt:61–72](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavFolders.kt#L61-L72) 以完整 URL 保存排除；[115–120 行](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavFolders.kt#L115-L120) 也以完整 URL 判等；[WebDavLibrary.kt:84–94](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L84-L94) 迁移调用没有其他排除列表修正。
- **修复方向：** 同一服务器前缀迁移时对 `excludedUrls` 使用相同规范化与边界受限的前缀改写。补充“移除 root 子书 → 修改服务器地址 → 扫描仍排除”的测试。

## 验证边界

本代理仅运行了第一项的独立 JVM 探针，未自行执行 Gradle；统一运行结果见 [validation.md](../validation.md)，主代理反馈 `app:testFreeDebugUnitTest` 与 `voiceUnitTest` 均成功。其余发现为静态确认，尚未运行对应新增回归用例。修复后应至少运行 `./gradlew :core:webdav:testDebugUnitTest`，并补充上述各项对应的回归用例。DAV 的分页/截断提示、路径规范化、响应取消与缓存异常均已通读；未把缺乏具体触发链或归属其他代理的问题列为本报告独立发现。
