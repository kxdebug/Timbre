$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '../../..')).Path
$cacheRoot = Join-Path $env:USERPROFILE '.gradle/caches/modules-2/files-2.1'
$compilerJar = "$cacheRoot/org.jetbrains.kotlin/kotlin-compiler-embeddable/2.4.20/23b042894dcabe39edd0f8bd30b7be0f25fe9933/kotlin-compiler-embeddable-2.4.20.jar"
$stdlibJar = "$cacheRoot/org.jetbrains.kotlin/kotlin-stdlib/2.4.20/94c1451890d164aed65d43b3db0b7ecef7c183e7/kotlin-stdlib-2.4.20.jar"
$reflectJar = "$cacheRoot/org.jetbrains.kotlin/kotlin-reflect/2.4.20/a550e029f875982678926dc574e7b4c15ac71d8b/kotlin-reflect-2.4.20.jar"
$scriptJar = "$cacheRoot/org.jetbrains.kotlin/kotlin-script-runtime/2.4.20/c5d2fe2964e557067ce970573bbc7ffa74f57cf4/kotlin-script-runtime-2.4.20.jar"
$coroutinesJar = "$cacheRoot/org.jetbrains.kotlinx/kotlinx-coroutines-core-jvm/1.11.0/3d57dc678bd8d72a60e7adf0eca5c54e3f4f4b79/kotlinx-coroutines-core-jvm-1.11.0.jar"
$annotationsJar = "$cacheRoot/org.jetbrains/annotations/23.0.0/8cc20c07506ec18e0834947b84a864bfc094484e/annotations-23.0.0.jar"
$okhttpJar = "$cacheRoot/com.squareup.okhttp3/okhttp-jvm/5.5.0/cefe1eb26408176d30511420b7e36b065e38bca0/okhttp-jvm-5.5.0.jar"
$okioJar = "$cacheRoot/com.squareup.okio/okio-jvm/3.18.1/a3a8128bb3a0157d23ecc18c17e8330d9c0ac96c/okio-jvm-3.18.1.jar"
$compilerClasspath = @($compilerJar,$stdlibJar,$reflectJar,$scriptJar,$coroutinesJar,$annotationsJar) -join [IO.Path]::PathSeparator
$probeClasspath = @($stdlibJar,$annotationsJar,$okhttpJar,$okioJar) -join [IO.Path]::PathSeparator
$probeClasses = Join-Path $repoRoot '.review-tmp/webdav-transport/classes'
$authenticatorSource = Join-Path $repoRoot 'core/webdav/src/main/kotlin/voice/core/webdav/WebDavDigestAuthenticator.kt'
$probeSource = Join-Path $PSScriptRoot 'webdav-digest-redirect-probe.kt'
& java -cp $compilerClasspath org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath $probeClasspath -d $probeClasses $authenticatorSource $probeSource
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
& java -cp "$probeClasses$([IO.Path]::PathSeparator)$probeClasspath" voice.core.webdav.Webdav_digest_redirect_probeKt
exit $LASTEXITCODE
