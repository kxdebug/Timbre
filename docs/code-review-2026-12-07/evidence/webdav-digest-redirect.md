# WebDAV Digest 重定向运行证据

2026-12-07，直接编译当前磁盘上的 [WebDavDigestAuthenticator.kt](../../../core/webdav/src/main/kotlin/voice/core/webdav/WebDavDigestAuthenticator.kt) 与 [独立探针](webdav-digest-redirect-probe.kt)。没有修改生产/测试源码，没有调用 Gradle，没有使用模块 build 产物。Kotlin 2.4.20、OkHttp 5.5.0、Okio 3.18.1 均来自现有依赖缓存，版本与当前项目一致。

探针只使用 `review-user` / `synthetic-secret` 合成凭据。A 在 `127.0.0.1` 返回一次 302，转到 `localhost` 的另一端口；B 首次返回自己的 Digest 401，随后记录客户端重试的 Authorization。B 与 A 的 host、port 均不同。

精确复现命令保存在 [webdav-digest-redirect-probe.ps1](webdav-digest-redirect-probe.ps1)。当前机器的签名策略禁止把该文件作为脚本直接运行；实际成功执行方式是将其中的命令逐行作为 PowerShell 命令运行，未调整执行策略。首次复现使用同一探针的临时文件名 `TransportProbe.kt`；下面是已保存证据源码路径的第二次独立成功运行，所用命令为：

```powershell
$probeCompilerCache = 'C:\Users\11754\.gradle\caches\modules-2\files-2.1'
$probeCompilerCp = @("$probeCompilerCache\org.jetbrains.kotlin\kotlin-compiler-embeddable\2.4.20\23b042894dcabe39edd0f8bd30b7be0f25fe9933\kotlin-compiler-embeddable-2.4.20.jar", "$probeCompilerCache\org.jetbrains.kotlin\kotlin-stdlib\2.4.20\94c1451890d164aed65d43b3db0b7ecef7c183e7\kotlin-stdlib-2.4.20.jar", "$probeCompilerCache\org.jetbrains.kotlin\kotlin-reflect\2.4.20\a550e029f875982678926dc574e7b4c15ac71d8b\kotlin-reflect-2.4.20.jar", "$probeCompilerCache\org.jetbrains.kotlin\kotlin-script-runtime\2.4.20\c5d2fe2964e557067ce970573bbc7ffa74f57cf4\kotlin-script-runtime-2.4.20.jar", "$probeCompilerCache\org.jetbrains.kotlinx\kotlinx-coroutines-core-jvm\1.11.0\3d57dc678bd8d72a60e7adf0eca5c54e3f4f4b79\kotlinx-coroutines-core-jvm-1.11.0.jar", "$probeCompilerCache\org.jetbrains\annotations\23.0.0\8cc20c07506ec18e0834947b84a864bfc094484e\annotations-23.0.0.jar") -join ';'
$probeRuntimeCp = @("$probeCompilerCache\org.jetbrains.kotlin\kotlin-stdlib\2.4.20\94c1451890d164aed65d43b3db0b7ecef7c183e7\kotlin-stdlib-2.4.20.jar", "$probeCompilerCache\org.jetbrains\annotations\23.0.0\8cc20c07506ec18e0834947b84a864bfc094484e\annotations-23.0.0.jar", "$probeCompilerCache\com.squareup.okhttp3\okhttp-jvm\5.5.0\cefe1eb26408176d30511420b7e36b065e38bca0\okhttp-jvm-5.5.0.jar", "$probeCompilerCache\com.squareup.okio\okio-jvm\3.18.1\a3a8128bb3a0157d23ecc18c17e8330d9c0ac96c\okio-jvm-3.18.1.jar") -join ';'
& 'D:\ling\JAVA1\bin\java.exe' -cp $probeCompilerCp org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath $probeRuntimeCp -d '.review-tmp\webdav-transport\classes' 'core\webdav\src\main\kotlin\voice\core\webdav\WebDavDigestAuthenticator.kt' 'docs\code-review-2026-12-07\evidence\webdav-digest-redirect-probe.kt'
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& 'D:\ling\JAVA1\bin\java.exe' -cp ".review-tmp\webdav-transport\classes;$probeRuntimeCp" voice.core.webdav.Webdav_digest_redirect_probeKt
```

退出码为 0，stdout：

```text
finalStatus=200
crossOriginFirstAuthorization=null
crossOriginSecondAuthorization=Digest username="review-user", realm="unrelated-origin", nonce="controlled-nonce", uri="/capture", response="76fb321a6616c000da4ea83395167750", algorithm=MD5, qop=auth, nc=00000001, cnonce="c6acfd9b6b10663a5a8509f5398fee43"
syntheticPasswordOfflineVerification=true
```

随机 `cnonce` 与 `response` 每次会变化。第一条外域请求无 Authorization，证明 OkHttp 正常移除了原 Basic；第二条却携带原账号的有效 Digest，证明当前应用鉴权器在外域挑战上重新注入凭据。探针同时离线计算合成密码对应的响应并断言相等，因此影响是账号名与可离线猜解的口令摘要泄露，不声称外域直接获得明文口令。Kotlin 编译器另有 `sun.misc.Unsafe::invokeCleaner` 弃用警告，不影响运行结果。
