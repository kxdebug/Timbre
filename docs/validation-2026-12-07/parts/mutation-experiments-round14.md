# Round14：四个突变实验对 oracle 判定的验证与修正

本轮把静态审查给出的"假绿/自证"假设，用**突变测试**逐一验证：故意破坏生产代码中被声称受保护的那条逻辑，看测试是否变红；再恢复代码确认回到绿。每次突变前备份单文件，恢复后按字节校验，未留下任何生产改动。

## 方法

每个实验四步：正常态跑一次（应绿）→ 施加单点突变 → 跑同一测试类（观察红绿）→ 按备份恢复并校验字节一致 → 复跑确认绿。

证据包含每次运行的 Gradle 原始日志与 JUnit XML。**两处构建目录 XML 被后续运行覆盖**（#152、#156），这些批次只归档原始日志，并把该事实写进登记记录，不用错配的 XML 冒充证据。

## 结果

| 实验 | 突变点 | 突变后 | 结论 |
|---|---|---|---|
| SCN-12 | 删除 `CoverScanner` 的 `embedded-cover-v2\|` 摘要前缀 | 2 项红（含新增正控制） | oracle 有效；原断言依赖生产前缀 |
| WD-T01 | 禁用 `WebDavDigestAuthenticator` 的 scheme/host/port 同源校验 | `wdT01RedirectedOriginCannotAcquireDigestCredentials` 红 | oracle 有效 |
| EXT-04 | Set-Cookie 桥接分隔符 `"; "` → `", "` | 4 项红 | oracle 有效 |
| BSH-02 | `startsWith("$old/")` → `startsWith(old)` | **仅** `RemoteUrlMigrationShelfRegressionTest` 2 项红 | 两个迁移测试确为自证 |

## 对审查结论的修正

审查代理最初把 **WD-T01、EXT-04、SCN-12** 判为"假绿/自证、无真实兜底"，随后在复查源码时自行撤回了这三个判断。突变实验支持撤回：

- WD-T01 的 `catch (IOException)` 分支并非空 catch，它断言 `foreignAuthorizations` 全部为空；禁用同源守卫后立即变红。
- EXT-04 的消费者模型不是自我满足：桥接分隔符一变，4 个用例同时失败。
- SCN-12 的原断言确实依赖生产前缀（删除前缀后 `openAttempts` 由 1 变 0），并非恒真。

但审查代理关于 **BSH-02** 的判断被实验证实：两个在测试内重写前缀改写逻辑的用例对斜杠边界完全不敏感，只有使用字面量期望的 `RemoteUrlMigrationShelfRegressionTest` 变红。因此 BSH-02 的有效 oracle 必须指名该文件，不能引用那两个自证测试。

**同时必须记录一个我自己的错误**：#149 首次新增的 SCN-12 正控制漏写 `saver.markGeneratedCover`，使扫描在 `CoverScanner` 的 `!hasGeneratedCover` 分支提前返回，`openAttempts` 恒为 0——它在 #150 突变下仍然通过，属空转断言。#152 补齐后，#153 突变使两个用例同时变红，正控制才真正具备区分能力。引用 SCN-12 证据时不得使用 #149 的单向结论。

## 真实服务器取证（WD-T01 相关）

对用户已配置的真实 WebDAV 服务器 `http://192.168.100.105:5005` 做**无凭据**探测：返回 `401`，`WWW-Authenticate: Basic realm="Restricted"`。即该真实服务器使用 **Basic** 而非 Digest，因此不能替代本用例所需的 Digest 跨域证据。

另做了一个受控回环重定向实验：外域收到 0 个 Authorization，源站收到 1 个。但这记录的是 Python 标准库的重定向行为，**不是 `WebDavClient` 的行为**，不作为客户端证据，仅作对照记录。

## 限制

- 四个实验都只破坏单点逻辑，不覆盖同一文件的其他路径。
- 突变在本机临时施加并已恢复；未用"漏洞版 APK"做设备端红证。
- 全部证据属宿主组件层，不含设备端、真实 Digest 服务器、真实扩展运行或物理机。
- 未重新验证 `features/` 与 `app/` 侧 oracle；core 审查的 5 处替身边界仍未修复。
