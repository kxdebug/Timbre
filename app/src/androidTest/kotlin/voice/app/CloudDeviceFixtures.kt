package voice.app

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import voice.core.baidu.BaiduDriveProvider
import voice.core.cloudDrive.CloudDriveLibrary
import voice.core.cloudDrive.CloudDriveProvider
import voice.core.cloudDrive.CloudDriveState
import voice.core.cloudDrive.KeystoreCloudDriveSecrets
import voice.core.quark.QuarkDriveProvider
import voice.core.tianyi.TianyiDriveProvider
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal const val CLOUD_VALIDATION_PACKAGE = "app.timbre.audiobook.validation"

internal class CloudDeviceFixtures(private val context: Context) {
  private val caseDirectory: File
  private val storeScopes = mutableListOf<CoroutineScope>()
  private val stores = mutableListOf<DataStore<CloudDriveState>>()
  val history = ConcurrentLinkedQueue<String>()
  val downloadedPaths = ConcurrentLinkedQueue<String>()
  val baiduRelocated = AtomicBoolean(false)
  val baiduMissing = AtomicBoolean(false)
  val familyStatus = AtomicInteger(200)
  val quarkListCalls = AtomicInteger()
  val quarkAudioOnly = AtomicBoolean(false)
  val quarkFailure = AtomicInteger(200)
  val downloadStarted = CompletableDeferred<Unit>()
  private val downloadRelease = CountDownLatch(1)

  @Volatile var holdDownload = false

  @Volatile var tianyiPageMode = "normal"
  private val server = MockWebServer()
  private val client: OkHttpClient

  init {
    check(context.packageName == CLOUD_VALIDATION_PACKAGE)
    caseDirectory = File(context.noBackupFilesDir, "cloud-validation-${UUID.randomUUID()}")
    check(caseDirectory.mkdirs())
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        history.add("${request.method} ${request.url.encodedPath}?${request.url.encodedQuery.orEmpty()}")
        return response(request)
      }
    }
    server.start()
    client = OkHttpClient.Builder().addInterceptor { chain ->
      val url = chain.request().url
      check(url.host == server.hostName && url.port == server.port) { "Cloud validation only permits its loopback fixture" }
      chain.proceed(chain.request())
    }.build()
  }

  fun baidu(): BaiduDriveProvider = construct(
    BaiduDriveProvider::class.java,
    client,
    server.url("/"),
    server.url("/"),
    trustedLoopback(),
  )

  fun tianyi(): TianyiDriveProvider = construct(
    TianyiDriveProvider::class.java,
    client,
    server.url("/"),
    server.url("/"),
    trustedLoopback(),
  )

  fun quark(): QuarkDriveProvider = construct(
    QuarkDriveProvider::class.java,
    client,
    server.url("/1/clouddrive/"),
    server.url("/account/info"),
  )

  fun library(provider: CloudDriveProvider): CloudDriveLibrary {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    storeScopes += scope
    val store = DataStoreFactory.create(
      serializer = DeviceCloudSerializer,
      scope = scope,
      produceFile = { File(caseDirectory, "state-${stores.size}.json") },
    )
    stores += store
    return CloudDriveLibrary(setOf(provider), store, KeystoreCloudDriveSecrets())
  }

  fun releaseDownload() {
    downloadRelease.countDown()
  }

  fun record(
    id: String,
    scenario: String,
    observations: Map<String, String>,
  ) {
    val runLabel = InstrumentationRegistry.getArguments().getString("cloudRunLabel").orEmpty()
      .replace(Regex("[^A-Za-z0-9_-]"), "_").take(60).ifEmpty { "unspecified" }
    val fields = mapOf(
      "id" to id,
      "scenario" to scenario,
      "packageName" to context.packageName,
      "backend" to "controlled-loopback-real-production-classes",
      "runLabel" to runLabel,
      "requests" to history.joinToString("\n"),
    ) + observations
    val evidence = JsonObject(fields.mapValues { JsonPrimitive(it.value) }).toString()
    Log.i("CloudValidation", evidence)
    val directory = File(context.filesDir, "audit-evidence")
    check(directory.isDirectory || directory.mkdirs())
    File(directory, "$id-$scenario-$runLabel.json").writeText(evidence)
  }

  suspend fun close() {
    releaseDownload()
    client.dispatcher.cancelAll()
    storeScopes.forEach { it.coroutineContext[Job]?.cancelAndJoin() }
    server.close()
    client.connectionPool.evictAll()
    client.dispatcher.executorService.shutdown()
    check(caseDirectory.canonicalFile.parentFile == context.noBackupFilesDir.canonicalFile)
    check(caseDirectory.name.startsWith("cloud-validation-"))
    check(caseDirectory.deleteRecursively())
  }

  private fun trustedLoopback(): (HttpUrl) -> Boolean = { url -> url.host == server.hostName && url.port == server.port }

  private fun <T : Any> construct(
    type: Class<T>,
    vararg arguments: Any,
  ): T {
    val constructor = type.declaredConstructors.single { !it.isSynthetic && it.parameterTypes.size == arguments.size }
    constructor.isAccessible = true
    return requireNotNull(type.cast(constructor.newInstance(*arguments)))
  }

  private fun response(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
    "/api/loginStatus" -> json("""{"errno":0,"login_info":{"uk":90001,"username":"Validation"}}""")
    "/api/list" -> baiduList(request)
    "/api/filemetas" -> baiduMetadata(request)
    "/rest/2.0/pcs/file" -> {
      downloadedPaths.add(request.url.queryParameter("path").orEmpty())
      MockResponse.Builder().code(206).addHeader("Content-Range", "bytes 0-0/1").body("x").build()
    }
    "/api/open/user/getUserInfoForPortal.action" -> json("""{"res_code":0,"userId":90001,"nickName":"Validation"}""")
    "/api/open/file/listFiles.action" -> tianyiPersonalList(request)
    "/api/portal/v2/getUserBriefInfo.action" -> json("""{"sessionKey":"validation-session"}""")
    "/api/open/oauth2/getAccessTokenBySsKey.action" -> json("""{"accessToken":"validation-token","expiresIn":3600}""")
    "/open/family/manage/getFamilyList.action" -> if (familyStatus.get() == 200) {
      json("""{"res_code":0,"familyInfoResp":[{"familyId":7788,"remarkName":"Validation family"}]}""")
    } else {
      MockResponse.Builder().code(familyStatus.get()).body("controlled failure").build()
    }
    "/open/family/file/listFiles.action" -> json(
      """{"res_code":0,"fileListAO":{"count":1,"folderList":[{"id":"111","name":"CLOUD03-child"}],"fileList":[]}}""",
    )
    "/account/info" -> json("""{"success":true,"code":"OK","data":{"uid":"validation-90001","nickname":"Validation"}}""")
    "/1/clouddrive/file/sort" -> quarkList(request)
    "/1/clouddrive/file/download" -> {
      downloadStarted.complete(Unit)
      if (holdDownload && !downloadRelease.await(10, TimeUnit.SECONDS)) {
        MockResponse.Builder().code(503).body("controlled gate timed out").build()
      } else {
        json("""{"status":200,"code":0,"data":[{"download_url":"https://download.quark.cn/validation-only.mp3"}]}""")
      }
    }
    else -> MockResponse.Builder().code(404).body("unexpected controlled route").build()
  }

  private fun baiduList(request: RecordedRequest): MockResponse = when (request.url.queryParameter("dir")) {
    "/" -> if (request.url.queryParameter("num") == "1") {
      json("""{"errno":0,"list":[]}""")
    } else {
      json("""{"errno":0,"list":[${baiduEntry(100, "/Books/old", true)},${baiduEntry(888, "/Books/old.mp3")}]}""")
    }
    "/Books/old" -> json("""{"errno":0,"list":[${baiduEntry(222, "/Books/old/replacement.mp3")}]}""")
    "/Books/renamed" -> json("""{"errno":0,"list":[${baiduEntry(111, "/Books/renamed/original.mp3")}]}""")
    else -> json("""{"errno":-9}""")
  }

  private fun baiduMetadata(request: RecordedRequest): MockResponse = when (request.url.queryParameter("fsids")) {
    "[100]" -> json("""{"errno":0,"info":[${baiduEntry(100, if (baiduRelocated.get()) "/Books/renamed" else "/Books/old", true)}]}""")
    "[888]" -> when {
      baiduMissing.get() -> json("""{"errno":-9}""")
      request.url.queryParameter("dlink") == "1" -> json("""{"errno":9019}""")
      else -> json("""{"errno":0,"info":[${baiduEntry(888, if (baiduRelocated.get()) "/Books/renamed.mp3" else "/Books/old.mp3")}]}""")
    }
    else -> json("""{"errno":-9}""")
  }

  private fun tianyiPersonalList(request: RecordedRequest): MockResponse {
    if (request.url.queryParameter("pageSize") == "1") return json(tianyiPage(emptyList(), 0))
    return json(
      when (tianyiPageMode) {
        "bad-folders" -> """{"res_code":0,"fileListAO":{"count":1,"folderList":{},"fileList":[]}}"""
        "bad-files" -> """{"res_code":0,"fileListAO":{"count":1,"folderList":[],"fileList":"broken"}}"""
        "short-page" -> when (request.url.queryParameter("pageNum")) {
          "1" -> tianyiPage(listOf(tianyiFile(1)), 101)
          "2" -> tianyiPage((2..101).map(::tianyiFile), 101)
          else -> tianyiPage(emptyList(), 101)
        }
        else -> """{"res_code":0,"fileListAO":{"count":1,"folderList":[{"id":"777","name":"CLOUD02-child"}],"fileList":[]}}"""
      },
    )
  }

  private fun quarkList(request: RecordedRequest): MockResponse {
    if (request.url.queryParameter("_size") == "1") return json(quarkPage(emptyList()))
    quarkListCalls.incrementAndGet()
    if (quarkFailure.get() != 200) return MockResponse.Builder().code(quarkFailure.get()).body("controlled failure").build()
    val entries = if (quarkAudioOnly.get()) {
      listOf("""{"fid":"audio","file_name":"01.mp3","file":true,"size":42,"updated_at":1700000000000}""")
    } else {
      emptyList()
    }
    return json(quarkPage(entries))
  }

  private fun json(body: String): MockResponse = MockResponse.Builder().body(body).build()
  private fun baiduEntry(
    id: Int,
    path: String,
    directory: Boolean = false,
  ): String = """{"fs_id":$id,"path":"$path","server_filename":"${path.substringAfterLast(
    '/',
  )}","isdir":${if (directory) 1 else 0},"size":42,"server_mtime":1700000000}"""
  private fun tianyiFile(id: Int): String = """{"id":"$id","name":"$id.mp3","size":42}"""
  private fun tianyiPage(
    files: List<String>,
    count: Int,
  ): String = """{"res_code":0,"fileListAO":{"count":$count,"folderList":[],"fileList":[${files.joinToString(",")}]}}"""
  private fun quarkPage(entries: List<String>): String =
    """{"status":200,"code":0,"data":{"list":[${entries.joinToString(",")} ]},"metadata":{"_total":${entries.size}}}"""
}

private object DeviceCloudSerializer : Serializer<CloudDriveState> {
  private val json = Json { ignoreUnknownKeys = true }
  override val defaultValue = CloudDriveState()
  override suspend fun readFrom(input: InputStream): CloudDriveState = json.decodeFromString(input.readBytes().decodeToString())
  override suspend fun writeTo(
    t: CloudDriveState,
    output: OutputStream,
  ) {
    output.write(json.encodeToString(CloudDriveState.serializer(), t).encodeToByteArray())
  }
}
