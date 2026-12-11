# 设置、首次引导、目录选择与封面审阅

本轮只审当前工作区，完整逐文件读取 `features/settings`、`features/onboarding`、`features/folderPicker`、`features/cover` 的全部 72 个源码/测试/资源文件和 4 个模块构建文件；源目录检索未发现独立 manifest。另追读封面保存、图片缓存、目录数据、导航及协程作用域实现，覆盖记录见 [settings.json](../coverage/settings.json)。未读取旧报告，未修改生产或测试。本代理没有运行 Gradle；主代理报告的本轮运行验证单独记在 [validation.md](../validation.md)。以下发现均为**静态确认**，所列定向复现尚未执行，现有单元测试通过不代表已经覆盖这些触发条件。

## SET-01 · P2 · 裁剪缓存键忽略选区，重选同一图片会保存上一次的裁剪

**最小位置：** [CropTransformation.kt:14–16](../../../features/cover/src/main/kotlin/voice/features/cover/crop/CropTransformation.kt#L14-L16)。调用证据：[EditCoverDialog.kt:110–121](../../../features/cover/src/main/kotlin/voice/features/cover/crop/EditCoverDialog.kt#L110-L121)；缓存启用证据：[UIAppStartInitializer.kt:39–44](../../../core/ui/src/main/kotlin/voice/core/ui/UIAppStartInitializer.kt#L39-L44)。

**触发与影响：** 用户在本地图片中选左侧区域作为封面，再次选择同一 URI、改选右侧区域。两次 Coil 请求的数据 URI 相同，转换的 `cacheKey` 也始终为 `cropTransformation`，而请求没有禁用转换后图片的内存缓存。第二次可以直接命中第一次裁剪结果，保存的封面与本次可见选框不一致；给另一本书使用同一原图也可复现。

**复现步骤（静态推演）：** 使用左右明显不同颜色的原图，第一次裁左并确认，返回后为同一本或另一本书选择相同文件，裁右并确认；在第一次结果仍在内存缓存时，第二次保存左侧图像。当前书架的选图入口见 [BookOverview.kt:149–154](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/views/BookOverview.kt#L149-L154) 和 [BookOverview.kt:300–305](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/views/BookOverview.kt#L300-L305)，[FileCoverViewModel.kt:36–38](../../../features/bookOverview/src/main/kotlin/voice/features/bookOverview/fileCover/FileCoverViewModel.kt#L36-L38) 保留原 URI，没有为选区生成新源身份。

**根因与建议：** 变换结果依赖 `rect`、`sourceWidth`、`sourceHeight`，缓存身份却没有这些输入。把选区和源坐标尺寸稳定编码进 `cacheKey`，并验证同 URI 不同裁剪区域产生不同缓存身份/结果。当前唯一的封面模块测试只覆盖搜索 API，没有裁剪缓存行为测试。

## SET-02 · P2 · 离开书源导入页后，旧导入完成仍会强制导航

**最小位置：** [AddContentViewModel.kt:34–42](../../../features/folderPicker/src/main/kotlin/voice/features/folderPicker/addcontent/AddContentViewModel.kt#L34-L42)。退出证据：[AddContentViewModel.kt:74–75](../../../features/folderPicker/src/main/kotlin/voice/features/folderPicker/addcontent/AddContentViewModel.kt#L74-L75)；导航后果：[AddContentViewModel.kt:59–66](../../../features/folderPicker/src/main/kotlin/voice/features/folderPicker/addcontent/AddContentViewModel.kt#L59-L66)。

**触发与影响：** 用户发起较慢的网络书源导入后，按返回离页并进入其他页面。导入由独立 `MainScope` 执行，`back()` 只发导航命令；页面也没有取消任务或失效代次。旧请求成功后仍执行 `setRoot(BookOverview)`，清除用户当前导航；引导来源则在用户已离开的页面之上追加 `OnboardingCompletion`。多次点击导入还可能产生多个晚到导航。

**复现步骤（静态推演）：** 用可延迟完成的 `installFromUrl` 启动导入，调用 `back()`，导航到设置或其他页面，再释放导入结果。观察仍收到 `SetRoot(BookOverview)`；将 origin 设为 Onboarding 可观察额外的完成页面命令。当前按钮会直接提交导入，见 [SelectFolderButtonRow.kt:113–119](../../../features/folderPicker/src/main/kotlin/voice/features/folderPicker/addcontent/SelectFolderButtonRow.kt#L113-L119)。

**根因与建议：** [DispatcherProvider.kt:15–16](../../../core/common/src/main/kotlin/voice/core/common/DispatcherProvider.kt#L15-L16) 创建独立 `SupervisorJob`；保留 ViewModel 实例不等于绑定任务退出，导航器也不校验发起页面。为导入保存任务/代次并在离页时失效，成功回调仅在原页面仍有效时导航。底层安装进入提交阶段可以按其事务规则完成，UI 退出仍应抑制过期导航；取消应重新抛出，避免通用 `catch(Exception)` 变成导入错误。extension 审阅确认未重复主报此页面问题。

## SET-03 · P2 · 封面保存失败后仍切换引用并删除旧封面，失败操作会丢掉原图

**最小位置：** [CoverSaver.kt:86–91](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverSaver.kt#L86-L91)。旧文件删除顺序：[CoverSaver.kt:148–156](../../../core/scanner/src/main/kotlin/voice/core/scanner/CoverSaver.kt#L148-L156)；页面调用：[EditCoverDialog.kt:125–129](../../../features/cover/src/main/kotlin/voice/features/cover/crop/EditCoverDialog.kt#L125-L129)。

**触发与影响：** 用户已有有效封面，选择并确认一张新图时，创建或写入新文件发生 `IOException`（如空间耗尽、存储 I/O 错误）。保存函数仅记录错误，随后仍调用 `setBookCover`；后者先删除旧文件，再将数据库封面引用改为缺失/不完整的新文件。页面正常关闭，而且 `fromUser` 分支还可能写下“用户自选、扫描不可覆盖”的标记。另一个失败窗口是新文件成功后数据库写入失败：旧文件已先被删除，原数据库引用失效。

**复现步骤（静态推演）：** 给书籍设置一个有效旧封面，令新文件输出流在打开或写入时抛 IOException，然后从裁剪弹窗确认。当前路径仍会删除旧图并更新引用；第二个用例让图片落盘成功、下一次 repo 更新失败，检查旧文件已不存在但数据库仍指向旧路径。

**根因与建议：** 图像写入失败没有中断提交，且旧资源删除早于新引用成功发布。先完整写入并验证新图片/压缩返回值，再成功提交书籍引用及必要标记；提交失败保留旧引用/旧文件并清理新文件，旧文件最后清理。把失败返回页面，使用户可以重试。scanner 审阅已确认此实现问题并将其交叉归本报告主报，没有重复列项。

## 已核查与排除

- 常规设置通过 DataStore 的更新变换落盘；在线预载设置还使用 `OnlinePreloadSettings.coerce`。隐藏的旧在线服务器/凭据设置行在当前页面 `showOnlineSource=false`，没有把其不可达验证竞态当作当前可触发缺陷。
- 对全部 feature、app、navigation 源码检索调用后，未找到当前页面打开 `Destination.FolderPicker` 或 `Destination.CoverFromInternet` 的入口，仅找到目的地声明和页面提供器。因此，虽然完整审阅了目录删除和互联网封面下载实现，但**没有**把这两个无当前调用入口的候选当作本轮可行动发现。当前可达的本地图片选取/裁剪链路已另行核实。
- 首次引导的同意/拒绝与完成标记路径均已读取；没有把假设性的进程恰好退出窗口或缺少单元测试单独列为发现。
- 四个模块全部现存测试都只进行了源码审阅；本代理没有补测试、跑 Gradle、启动代理或修改生产/测试/资源。
