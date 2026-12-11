# Round10 C9-1 补丁建议及引用复核

仅新增本文和 [C9-1 最小补丁](cleanup-reference-audit-round10-c9-1.patch)，未应用补丁、未修改任何生产/测试文件、未执行 Gradle/ADB。执行 `git apply --check -- docs/validation-2026-12-07/parts/cleanup-reference-audit-round10-c9-1.patch` 成功，无输出；这只是补丁上下文有效，不是编译或行为测试通过。

沿用 [Round9](cleanup-reference-audit-round9.md) 的初始 ZIP 比较结果与指纹。基线仍为 workspace-baseline.zip（SHA256 1a812ed2d7667e30e2063e05c210ffc2073a1df768528910b1aabbdbb2d58fa5），没有以 HEAD 替代。补丁针对当前文件上下文；此前基线比对不是本轮新测试。

## C9-1：唯一调用恒 true 的私有参数

生产位置：core/webdav/src/main/kotlin/voice/core/webdav/WebDavBackupService.kt:459、1078。再次读回这两处，候选仍存在。最小补丁只改一处调用、删一个 Boolean 参数、删条件中的 `existing &&`。不重命名、不合并重载、不删 legacy 分支。

调用图：public read(label):453 → resolveTarget → :459 backupFileName(label, true) → readFromTarget。public restore(label):535–536 通过 read(label) 间接进入。当前源码 `backupFileName` 名称搜索仅见 :459 调用、:1078 定义，以及另一 `(String, HttpUrl)` 重载的 :827 调用/:834 定义。后者是 listing URL 验证，不受补丁影响。其他上传/自动备份显式调 WebDavBackup.fileName(label)，不是此私有 helper。public read 与 restore 的无参/标签契约保留；snapshot restore 和 readFile 不进入此 helper。

引用与隐式用途：Round9 全仓名称搜索、app/src 反射检索、XML 检索均未发现该 Boolean helper 的其他当前入口。Service 的 DI 构造器不变；helper 无注入、序列化、资源/manifest 注解。模块脚本未声明其他源码集，core/webdav/src 未发现 manifest。历史隔离目录副本和旧 R8 usage/mapping 存在同名方法/合成 accessor，不能据此认定当前运行时有调用，也不能由旧裁剪结果宣称源码无用。没有重建所有 variant，也无法证明任意外部动态反射不存在；因此仍为低收益候选，允许保留，不是整个 read API 可删的结论。

边界矩阵（应经 public read(label) 验证 GET 的 encodedPath，而非反射私有函数）：

| label | 应保留的 filename 行为 |
|---|---|
| null、空串、仅空白 | `.timbre-backup.json`，走当前 fileName 回退 |
| ` nightly ` | `.timbre-backup-nightly.json`，先 trim |
| `旧设备 100%:v1` | 标点/Unicode/内部空格原样保留，然后 URL 编码；不能改用新名称规范化 |
| `a/b\\c` | 两类斜杠均变下划线；不形成子路径 |
| 64/65 个 ASCII 字符 | 64 保留、65 截为前64；边界值不得改成字节数 |
| `a.`、`.` | 旧名称保留末尾点；不能引入 normalizedLabel 的 trimEnd |
| 含控制字符、百分号转义文本 | 本补丁不增加或放宽验证；保持原有请求编码/下游处理，安全策略变更须另案 |
| UTF-16 边界上的补充平面字符 | Kotlin take(64) 现有语义保留，不借清理改变 Unicode 截断规则 |

还应保持 NoServer/NoFolder 在名称处理前返回、404/鉴权/目标变化行为不变，GET 以同一标签请求一次且不上传/删除。当前 WebDavBackupServiceTest:291 的 legacy 百分号/冒号测试调用 readFile，不能充作此 helper 测试。:453/:491/:529/:752 等 service.read() 已覆盖部分无参路径；不证明非空标签矩阵已覆盖。本轮未新增测试。由 lead 决定实施时，最窄建议运行 `:core:webdav:testDebugUnitTest --tests voice.core.webdav.WebDavBackupServiceTest` 并补实际 read(label) 边界用例。

## C10-1：重试失败的重复 throw（额外一个低风险冗余点）

位置：core/webdav/src/main/kotlin/voice/core/webdav/WebDavClient.kt:453–456。当前：

```kotlin
propfindOnce(server, password, "$url/", depth).getOrElse { retryError ->
  if (retryError is CancellationException) throw retryError
  throw retryError
}
```

最小建议仅删除 `if (retryError is CancellationException) throw retryError` 一行，保留无条件 throw 与整个 getOrElse。不需要改 public/private 签名，不需要拆方法或删 CancellationException import（其他位置仍使用）。

实证调用链：list:166、resource:220、probe:390 → private propfind:436 → first propfindOnce:442；可重试且尚无尾斜杠时调用 second propfindOnce:453。propfindOnce:467–473 自己先重新抛取消、其他异常才装 Result.failure。即使未来 Result.failure 可含取消，紧接的无条件 throw 仍抛同一对象，不会转为成功、不新增网络重试。这个候选的依据是两分支相同终结行为，而非无调用。

DI/反射/序列化/manifest/resources/variants：修改仅为函数体内一条类型判断；不删除或改名任何符号，不改变签名、构造器、注解或返回模型；因此隐式调用即便存在也仍进入同一方法并得到相同异常。无须用无搜索命中证明可达性。不同 variant 对同一源码语句的取消/普通异常路径同样等价；本轮没有实际 variant 编译。

已有 WebDavClientTest.listRetriesWithATrailingSlash:156–177 覆盖 first 200/second 207 的成功重试；它不覆盖第二次失败/取消。若实施，应运行该类并验证 first 200 + second 404 仍抛同类异常、两请求封顶，取消继续传播。最窄命令 `:core:webdav:testDebugUnitTest --tests voice.core.webdav.WebDavClientTest`。不宣称这些验证已执行。

## 限制

仅报告两个具体候选（既有 C9-1 + 额外 C10-1）；不为凑数量扩展清理。Settings 的空 let 仅初步阅读，未纳入已核实建议。当前持久化/删除协调修复由 lead 进行，本轮不碰相关冻结文件。未全仓审计、未完成全部 variant/反射图，也不关闭任何尚缺完整应用流程证据的问题。
