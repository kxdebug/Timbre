# bookshelf / search 审查（2026-12-07）

范围为当前磁盘 `features/bookOverview` 全部源码、测试、构建及资源，以及 `core/search` 全部文件，排除 build 产物。已先阅读根 [AGENTS.md](../../../AGENTS.md) 和 [architecture.md](../../architecture.md)，使用 glob 发现文件并用 read 分段完整阅读。共 93 个文件，全部 full，明细为 [bookshelf.json](../coverage/bookshelf.json)。两模块源树无自有 AndroidManifest，构建约定另追读 [LibraryPlugin.kt](../../../plugins/src/main/kotlin/LibraryPlugin.kt)、[baseSetup.kt](../../../plugins/src/main/kotlin/baseSetup.kt) 和 [ComposePlugin.kt](../../../plugins/src/main/kotlin/ComposePlugin.kt)。

未修改生产源码或测试，未自行运行 Gradle、未启动代理。统一构建/测试结果见 [validation.md](../validation.md)。以下 7 项均为**静态确认的 P2**，未执行 Android/Compose 场景复现；复现是后续回归验证步骤，不表示已运行。没有把产品意图不清或已存在保护的路径列为缺陷。

## BSH-01 · P2 · 未知时长章节使仍在收听的书被分入已完成或未开始

- **最小位置：**[BookOverviewCategory.kt:29–33](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewCategory.kt#L29-L33)。
- **触发 / 影响：**纯文件名导入的 WebDAV 书存在 duration=0 的未探测章节。分类继续用已知章节时长之和作完整总时长，当前章接近已知部分结尾时就标为 FINISHED；在前面未知章节时长为 0、当前章位置为 0 时，已收听到后续章节的书又标为 NOT_STARTED。归档分组与继续收听入口因此错误。
- **复现：**三章时长 `[10000,0,0]`，当前第一章位置 5000，`duration-position=5000`，当前代码返回 FINISHED，实际后面仍有两章；三章全未知、当前第三章位置 0，则返回 NOT_STARTED。
- **根因：**把部分时长当总时长；未开始判断也仅看累计毫秒，没有看 currentChapterIndex。
- **建议：**用首章且位置为零判断未开始；只有在最后一章、该章时长已知且到达结束阈值时才确认完成。未知总时长的其它状态归为正在收听。
- **证据 / 保护排除：**[Book.kt:28–36](../../../core/data/api/src/main/kotlin/voice/core/data/Book.kt#L28-L36) 确认 position/duration 是直接求和；[ChapterParser.kt:204–205](../../../core/scanner/src/main/kotlin/voice/core/scanner/ChapterParser.kt#L204-L205) 与 [FilenameOnlyMetadata.kt:21–22](../../../core/scanner/src/main/kotlin/voice/core/scanner/FilenameOnlyMetadata.kt#L21-L22) 允许未知时长 0。卡片百分比的 [BookProgress.kt:25–36](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookProgress.kt#L25-L36) 已专门保护未知时长，但分类未使用它。[BookOverviewCategoryTest.kt](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/BookOverviewCategoryTest.kt) 全部使用已知时长；[BookProgressTest.kt:24–37](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/overview/BookProgressTest.kt#L24-L37) 只验证比例与未知剩余时间，没有验证 category。静态确认。

## BSH-02 · P2 · 修改同一 NAS 地址只迁移书 ID，文件夹成员键遗留旧地址

- **最小位置：**[WebDavLibrary.kt:89–94](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavLibrary.kt#L89-L94)；书架消费点 [ShelfCollectionBooks.kt:18](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionBooks.kt#L18)。
- **触发 / 影响：**把已归入“历史”等书架文件夹的 WebDAV 书所在服务器从旧域名/IP 改为新地址。书本、章节、进度迁移成功，但书架成员仍以旧完整 URL 为键。所有被改址的已归档书回到主书架，原文件夹数量变为 0；旧成员记录留在磁盘，用户整理结果丢失。
- **复现：**将 `https://old/dav/Book` 加入书架文件夹 F，通过现有服务器编辑把 baseUrl 改为 `https://new/dav`。迁移后 Room 的书 ID 为新地址，但书架状态仍是 `bookFolders[old URL]=F`，新 ID 的 folderId 返回 null。
- **根因：**地址迁移只协调 Room 三表、来源注册及 CurrentBookStore，没有协调独立的 ShelfCollectionsStore 成员状态。
- **建议：**通过 core 的 ID 迁移参与者/契约把旧到新 BookId 映射交给书架成员拥有者，保留文件夹 ID、相对路径和成员关系；明确目标 ID 冲突及失败重试行为。
- **证据 / 保护排除：**[RemoteUrlMigrationImpl.kt:38–48](../../../core/data/impl/src/main/kotlin/voice/core/data/repo/RemoteUrlMigrationImpl.kt#L38-L48) 只改 content2/chapters2/bookmark2，再刷新 repo；[ShelfCollectionsState.kt:20–22](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsState.kt#L20-L22) 单独保存 String 键；[ShelfCollectionsStore.kt:95–108](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsStore.kt#L95-L108) 只有清理成员，没有 URL 迁移参与点。已检索全仓 bookFolders/ShelfFolderImporter/RemoteUrlMigration 调用，没有已有迁移补偿。数据主审转交并协调此项；与传输审查中 excludedUrls 的改址遗漏是不同状态。静态确认。

## BSH-03 · P2 · 实际 UI 的文件夹重排没有进入备份，恢复后回到创建顺序

- **最小位置：**[ShelfCollectionsBackupContributor.kt:55–58](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsBackupContributor.kt#L55-L58)。
- **触发 / 影响：**用户通过书架行“排序”改变文件夹顺序，再备份并恢复到新安装。成员恢复成功，但文件夹顺序恢复成创建时顺序，手工整理结果丢失。无需云目录也能触发。
- **复现：**先创建 A/B 并各放一本书，在 UI 排成 B/A，执行全备份，在空目标恢复对应两本书和文件夹。源显示 B/A，恢复显示 A/B。
- **根因：**新版 UI 保存的是 `tileOrder`；备份仍按 `state.collections` 原数组序列化，备份模型没有 tileOrder 字段，也没有把实际 tileOrder 投影成 folder entries 的顺序。
- **建议：**备份时按有效 tileOrder 对备份范围内文件夹排序并追加未列入项，或增加可移植的文件夹顺序字段并在恢复时合并。云账号映射不在备份范围时也应保留普通文件夹相对顺序。
- **证据 / 保护排除：**[ShelfOrganizeDialogs.kt:197–199](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/ui/ShelfOrganizeDialogs.kt#L197-L199) 实际调用 `ui.reorderTiles`；[ShelfCollectionsStore.kt:223–226](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsStore.kt#L223-L226) 只更新 tileOrder；[ShelfTiles.kt:48–53](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfTiles.kt#L48-L53) 优先按其显示；[ShelfCollectionsBackup.kt:6–9](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsBackup.kt#L6-L9) 没有顺序字段。旧 `store.reorder` 测试检查的是 collections 直接重排，不覆盖现在 UI 的路径；备份 round trip 也未先调用 reorderTiles。架构明确备份包含 folder order，且当前 UI 提供明确保存顺序动作。静态确认。

## BSH-04 · P2 · 在搜索详情移出在线书后未清文件夹成员，重新收藏自动回旧文件夹

- **最小位置：**[OnlineSearchSection.kt:342–347](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L342-L347)。
- **触发 / 影响：**已收藏的在线书被整理到文件夹 F；用户在搜索/发现详情点“移出书架”，随后再次“加入书架”。同一稳定 BookId 的旧成员关系未删除，重新加入即落到 F，而不是主书架。若用户以为重新收藏没有成功，会在主书架找不到该书。
- **复现：**收藏在线书 B，移动到 F，在搜索打开同书详情并移架，确认 B 不在书架后重新收藏；检查 B 直接重新出现在 F。
- **根因：**详情操作调用 core `service.removeFromShelf`，仅更新在线书/章节/封面，绕过书架拥有者的 `forgetBooks`；持久成员不会因在线书暂时不在列表而自动清除。
- **建议：**统一在线书移架入口，让用户从任何入口移架时均清理稳定书 ID 的成员关系；使用已有 core 的 ShelfFolderImporter 契约，避免 core 依赖 feature。
- **证据 / 保护排除：**[OnlineSourceService.kt:366–371](../../../core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L366-L371) 没有成员清理；正常书架删除 [DeleteBookViewModel.kt:113–117](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt#L113-L117) 已先执行 forgetBooks；[ShelfFolderImporter.kt:16–21](../../../core/data/api/src/main/kotlin/voice/core/data/folders/ShelfFolderImporter.kt#L16-L21) 明确要求防止重加回旧文件夹，[ShelfFolderMembershipTest.kt:27–48](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/collections/model/ShelfFolderMembershipTest.kt#L27-L48) 有此意图的回归。本项只记录成员遗漏；同入口下载任务/缓存清理遗漏由在线主审 OL-07 记录。静态确认。

## BSH-05 · P2 · 在线搜索结果不去重，重复结果触发 Compose 重复 key 崩溃

- **最小位置：**[OnlineSearchSection.kt:198–200](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L198-L200)。
- **触发 / 影响：**在线接口或扩展返回同一 source/bookId/title 的重复书。搜索页直接把这些条目交给带稳定 key 的 LazyColumn；重复项同时进入布局时 Compose 抛出重复 key 异常，应用搜索页面崩溃。
- **复现：**令一个已启用来源的搜索结果包含同一本书两次，选择该来源并输入关键词，使两行同时可见。预期合并为一行；当前生成两个完全相同 key。
- **根因：**无结果身份去重，也未采用结构化身份键；简单拼接还可能让不同字段组合产生相同字符串。
- **建议：**在进入 Compose 列表前按 `(source, bookId)` 去重，选定明确的元数据合并规则，并使用无歧义身份键。
- **证据 / 保护排除：**[OnlineSourceClient.kt:119–130](../../../core/online/src/main/kotlin/voice/core/online/OnlineSourceClient.kt#L119-L130) 原样 map 服务结果；[OnlineSourceService.kt:111–118](../../../core/online/src/main/kotlin/voice/core/online/OnlineSourceService.kt#L111-L118) 原样返回客户端/扩展结果；[OnlineSearchSection.kt:157–168](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L157-L168) 未去重。推荐页的 [PagedList.kt:34–38](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/paging/PagedList.kt#L34-L38) 已防同类问题，[PagedListTest.kt:76–83](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/paging/PagedListTest.kt#L76-L83) 也验证去重，但在线搜索未走该路径。在线主审另确认 Service/Client 无上层去重，已协调由书架报告记录。静态确认，未伪称已执行 Compose 崩溃复现。

## BSH-06 · P2 · 勾选删除本地音频时在主线程同步调用 SAF 删除，慢 provider 可卡死界面

- **最小位置：**[DeleteBookViewModel.kt:147–150](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt#L147-L150)。
- **触发 / 影响：**用户删除包含大量音频的本地书目录并勾选删除文件，DocumentsProvider 的同步删除调用需要数秒。该调用运行在主线程，期间界面不响应；慢存储/provider 可超过 Android 主线程响应时限而触发 ANR。
- **复现：**使用删除 document 时耗时超过 5 秒的测试 provider，或含大量文件的慢存储目录，确认删除并勾选音频删除；主线程调用栈停在 DocumentFile.delete，而不是 I/O dispatcher。
- **根因：**onConfirmDeletion 的 `scope.launch` 继承 MainScope，只有前面查询在线缓存容量使用 withContext(io)，本地物理删除未切换 dispatcher。
- **建议：**将 DocumentFile 创建/删除等阻塞 provider I/O 放入注入的 dispatcherProvider.io，完成后在主线程发布结果；操作过程中保留可见进度/失败状态。
- **证据 / 保护排除：**[DeleteBookViewModel.kt:49](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt#L49)、[DeleteBookViewModel.kt:109–112](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/deleteBook/DeleteBookViewModel.kt#L109-L112) 确认调用 scope；[DispatcherProvider.kt:8–16](../../../core/common/src/main/kotlin/voice/core/common/DispatcherProvider.kt#L8-L16) 的默认 mainImmediate 是 Dispatchers.Main.immediate。BookId scheme 过滤只决定是否提供删除文件选项，不能让 content URI 的同步删除自动进入后台。静态线程路径确认；未实测 ANR 时长。

## BSH-07 · P2 · 搜索/发现中再选当前在线书的其它集只写待播标记，已加载队列不跳章

- **最小位置：**[OnlineSearchSection.kt:316–317](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L316-L317)。
- **触发 / 影响：**一本已收藏在线书已经在播放器中 READY/BUFFERING，用户回到搜索或发现页，打开同一本书详情并点另一个章节。入口只记录下一次组装的待播章节并导航，已加载的同书队列不重新组装，也不 seek；再次播放仍在原集，显式选集失效。
- **复现：**播放 B 的第 1 集，暂停但保留 READY 队列；回书架搜索 B，打开详情并点击第 2 集，进入播放页后点播放。预期第 2 集从零开始，当前仍继续第 1 集。持续播放时原章位置回写还可直接抹掉此次待播选择。
- **根因：**`requestStartAt` 是下次合成 Book 的内存输入，不是当前 player 的定位命令；同书已加载时恰好绕过需要消费该选择的准备路径。
- **建议：**把明确选集作为包含 BookId/ChapterId 的播放请求传到控制器，等待目标书和目标媒体项可用后显式 setPosition/seek；保留普通打开同书的幂等准备保护，同时防止旧章位置 tick 覆盖尚未执行的选集请求。
- **证据 / 保护排除：**[OnlineSearchSection.kt:326–327](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/OnlineSearchSection.kt#L326-L327) 是真实已收藏书点击入口；[BookSearchScreen.kt:141–148](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/BookSearchScreen.kt#L141-L148)、[BookOverview.kt:193–195](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/views/BookOverview.kt#L193-L195) 将回调接到 [BookOverviewViewModel.kt:496–498](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewViewModel.kt#L496-L498)，只导航；发现页 [BookOverview.kt:448–450](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/views/BookOverview.kt#L448-L450) 也用此回调。目标页 [BookPlayViewModel.kt:102–106](../../../features/playbackScreen/src/main/kotlin/voice/features/playbackScreen/BookPlayViewModel.kt#L102-L106) 仅写 currentBook，playPause 直接调用 player；[PlayerController.kt:258–263](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L258-L263) 同书 READY/BUFFERING 直接复用，[VoicePlayer.kt:625–627](../../../core/playback/src/main/kotlin/voice/core/playback/player/VoicePlayer.kt#L625-L627) 同书重复设置也幂等返回。[OnlinePlaybackCatalog.kt:592–599](../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L592-L599) 只在合成 Book 读取 pendingStarts，旧位置更新 [OnlinePlaybackCatalog.kt:410–412](../../../core/online/src/main/kotlin/voice/core/online/OnlinePlaybackCatalog.kt#L410-L412) 还能删除它；[BookPlaylistSynchronizer.kt:136–139](../../../core/playback/src/main/kotlin/voice/core/playback/session/BookPlaylistSynchronizer.kt#L136-L139) 同列表长度时不定位。播放器内选集有明确 [setPosition](../../../core/playback/src/main/kotlin/voice/core/playback/PlayerController.kt#L97-L111) 保护，但当前搜索入口没有调用。播放主审转交并协调由本报告记录。静态确认，未执行音频播放复现。

## 已排除的误报、语义冲突与验证边界

- [ShelfCollectionBooks.kt:13–20](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionBooks.kt#L13-L20) 令主书架和有效文件夹成员形成不重叠分区，悬空文件夹成员回到主书架；候选包含其它文件夹及在线合成书并排除目标成员。对应模型、导入、选择恢复、UI workflow、拖放及加载失败测试均完整阅读，未把已修复行为重新列为缺陷。
- [BookOverviewViewModel.kt:338–364](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewViewModel.kt#L338-L364) 只在 Local 搜索合并普通书、WebDAV、cloud 播放记录、已收藏在线书和云目录；Online 分支清空本地结果。[BookSearchScreen.kt:141–157](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/search/BookSearchScreen.kt#L141-L157) 的 UI 也按 filter 分流。[BookOverviewViewModelTest.kt:593–727](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/overview/BookOverviewViewModelTest.kt#L593-L727) 覆盖过滤切换和云目录去重。未发现这条过滤链的可确认泄漏。
- [BookOverviewViewModel.kt:136–138](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/overview/BookOverviewViewModel.kt#L136-L138) 保留云映射但从普通书架剔除 cloud 播放书；空书架仍显示映射；批量移除 cloud 只移除映射，不调用网盘文件删除。已核读相应 UI、状态及测试。
- [ShelfCollectionsStore.kt:65–85](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsStore.kt#L65-L85) 在来源注册成功后一次发布成员，并在本地提交区使用 NonCancellable；失败不发布成员。其取消行为有专门测试。封面复制有 16 MiB 限额、bounds/sample 检查、源流和临时文件 finally 清理；保存/删除提交后清旧封面也有专门取消测试，未将这些已有保护当作资源漏洞。
- **空文件夹备份存在明确语义冲突，暂不列缺陷：**架构第 23 行写 full restores include empty folders；但当前 [ShelfCollectionsBackupContributor.kt:51–58](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsBackupContributor.kt#L51-L58)、[ShelfCollectionsStore.kt:420–443](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsStore.kt#L420-L443) 主动排除无选中书的文件夹，且 [ShelfCollectionsBackupTest.kt:102–128](../../../features/bookOverview/src/test/kotlin/voice/features/bookOverview/collections/model/ShelfCollectionsBackupTest.kt#L102-L128) 明确断言全备份只保留 Reading、排除 Empty。代码和当前回归表达了同一有意行为；需要产品/架构契约统一，不能仅依据旧文档把它断言为实现缺陷。BSH-03 则是实际 UI 已保存顺序完全未入备份的独立遗漏。
- 数据主审已负责扫描整行覆盖播放进度、章节独立更新不触发持续书架 flow 两项，本报告不重复计数。本代理未执行 UI、网络、文件删除或恢复复现；统一测试成功只能说明既有用例通过，不替代上述边界条件回归。
