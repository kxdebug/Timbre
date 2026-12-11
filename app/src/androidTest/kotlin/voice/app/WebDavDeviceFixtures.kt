package voice.app

import android.app.Application
import android.content.Context
import androidx.datastore.core.DataStore
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.BookId
import voice.core.data.repo.RemoteUrlMigration
import voice.core.data.repo.RemoteUrlMigrationIntent
import voice.core.webdav.KeystoreWebDavSecrets
import voice.core.webdav.MemoryDataStore
import voice.core.webdav.WebDavBookSource
import voice.core.webdav.WebDavClient
import voice.core.webdav.WebDavCredentialResolver
import voice.core.webdav.WebDavDataSourceFactory
import voice.core.webdav.WebDavGraph
import voice.core.webdav.WebDavLibrary
import voice.core.webdav.WebDavSecrets
import voice.core.webdav.WebDavServer
import voice.core.webdav.WebDavStoreFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal data class WebDavDeviceRequest(
  val method: String,
  val path: String,
  val headers: Map<String, String>,
)
internal data class WebDavDeviceReply(
  val status: Int = 200,
  val body: String = "",
  val headers: Map<String, String> = emptyMap(),
)

internal class WebDavDeviceServer : AutoCloseable {
  private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
  private val workers = Executors.newCachedThreadPool { action ->
    Thread(action, "webdav-device-response").apply { isDaemon = true }
  }
  val requests = CopyOnWriteArrayList<WebDavDeviceRequest>()
  val errors = CopyOnWriteArrayList<String>()
  val origin: String = "http://127.0.0.1:${listener.localPort}"

  @Volatile
  var reply: (WebDavDeviceRequest) -> WebDavDeviceReply = { WebDavDeviceReply(404) }

  @Volatile
  private var closed = false

  private val acceptor = Thread({
    while (!closed) {
      try {
        val socket = listener.accept()
        workers.execute { respond(socket) }
      } catch (error: SocketException) {
        if (!closed) errors += error.toString()
      }
    }
  }, "webdav-device-accept").apply {
    isDaemon = true
    start()
  }

  private fun respond(socket: Socket) {
    try {
      socket.use {
        socket.soTimeout = 5_000
        val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
        val start = input.readLine()?.split(' ', limit = 3) ?: return
        if (start.size != 3) return
        val headers = linkedMapOf<String, String>()
        while (true) {
          val line = input.readLine() ?: return
          if (line.isEmpty()) break
          val separator = line.indexOf(':')
          if (separator > 0) headers[line.substring(0, separator).lowercase()] = line.substring(separator + 1).trim()
        }
        val request = WebDavDeviceRequest(start[0], start[1], headers)
        requests += request
        val response = reply(request)
        val bytes = response.body.toByteArray(Charsets.UTF_8)
        val head = buildString {
          append("HTTP/1.1 ${response.status} Fixture\r\n")
          append("Content-Length: ${bytes.size}\r\nConnection: close\r\n")
          response.headers.forEach { (name, value) -> append("$name: $value\r\n") }
          append("\r\n")
        }
        socket.getOutputStream().apply {
          write(head.toByteArray(Charsets.US_ASCII))
          write(bytes)
          flush()
        }
      }
    } catch (error: Exception) {
      if (!closed) errors += error.toString()
    }
  }

  override fun close() {
    closed = true
    listener.close()
    workers.shutdownNow()
    acceptor.join(1_000L)
    workers.awaitTermination(1, TimeUnit.SECONDS)
  }
}

internal class WebDavDeviceApplication(
  owner: Application,
  private val root: File,
) : Application() {
  init {
    attachBaseContext(owner)
  }

  override fun getApplicationContext(): Context = this
  override fun getCacheDir(): File = File(root, "cache").apply { mkdirs() }
  override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
}

internal class WebDavDeviceFixture(
  owner: Application,
  val directory: File,
) : AutoCloseable {
  val application = WebDavDeviceApplication(owner, directory)
  val server = WebDavDeviceServer()
  val secrets = KeystoreWebDavSecrets()
  val client = WebDavClient()
  private val stores = object : WebDavGraph {}
  private val storeFactory = WebDavStoreFactory(application)
  val servers: DataStore<List<WebDavServer>> = stores.webDavServersStore(storeFactory)
  val sources: DataStore<List<WebDavBookSource>> = stores.webDavBookSourcesStore(storeFactory)
  val config = WebDavServer(
    id = "device-dav-regression",
    name = "Device regression DAV",
    baseUrl = "${server.origin}/dav",
    username = "synthetic-device-user",
    encryptedPassword = secrets.encrypt(PASSWORD),
  )
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  val migrations = CopyOnWriteArrayList<Pair<String, String>>()

  init {
    check(owner.packageName == VALIDATION_PACKAGE)
    runBlocking(Dispatchers.IO) {
      servers.updateData { listOf(config) }
    }
  }

  val resolver = WebDavCredentialResolver(servers, secrets, scope)

  fun dataSourceFactory(): WebDavDataSourceFactory {
    val constructor = WebDavDataSourceFactory::class.java.getDeclaredConstructor(
      WebDavCredentialResolver::class.java,
      WebDavClient::class.java,
      Application::class.java,
    ).apply { isAccessible = true }
    return constructor.newInstance(resolver, client, application)
  }

  fun library(): WebDavLibrary {
    val migration = object : RemoteUrlMigration {
      private val intents = mutableListOf<RemoteUrlMigrationIntent>()
      override suspend fun pending(ownerId: String?): List<RemoteUrlMigrationIntent> =
        intents.filter { ownerId == null || it.ownerId == ownerId }
      override suspend fun commit(intent: RemoteUrlMigrationIntent) {
        check(intents.none { it.ownerId == intent.ownerId })
        migrate(intent.oldPrefix, intent.newPrefix)
        intents += intent
      }
      override suspend fun resume(intent: RemoteUrlMigrationIntent) {
        check(intent in intents)
      }
      override suspend fun acknowledge(intent: RemoteUrlMigrationIntent) {
        check(intents.remove(intent))
      }
      override suspend fun migrate(
        oldPrefix: String,
        newPrefix: String,
      ) {
        migrations += oldPrefix to newPrefix
      }
    }
    val constructor = WebDavLibrary::class.java.getDeclaredConstructor(
      DataStore::class.java,
      DataStore::class.java,
      WebDavSecrets::class.java,
      WebDavClient::class.java,
      WebDavCredentialResolver::class.java,
      RemoteUrlMigration::class.java,
      DataStore::class.java,
      RemoteLibraryMutationGate::class.java,
    ).apply { isAccessible = true }
    return constructor.newInstance(
      servers,
      sources,
      secrets,
      client,
      resolver,
      migration,
      MemoryDataStore<BookId?>(null),
      RemoteLibraryMutationGate(),
    )
  }

  override fun close() {
    scope.cancel()
    server.close()
  }

  companion object {
    const val PASSWORD = "synthetic-device-password"
    const val VALIDATION_PACKAGE = "app.timbre.audiobook.validation"
  }
}

internal fun readWebDavDeviceBytes(
  factory: DataSource.Factory,
  spec: DataSpec,
): ByteArray {
  val source = factory.createDataSource()
  try {
    source.open(spec)
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(4096)
    while (true) {
      val count = source.read(buffer, 0, buffer.size)
      if (count == -1) break
      check(count > 0)
      output.write(buffer, 0, count)
    }
    return output.toByteArray()
  } finally {
    source.close()
  }
}

internal fun deviceDavListing(vararg paths: String): WebDavDeviceReply {
  val responses = paths.joinToString("\n") { path ->
    val type = if (path.endsWith('/')) "<d:collection/>" else ""
    """
      <d:response><d:href>$path</d:href><d:propstat><d:prop>
      <d:resourcetype>$type</d:resourcetype><d:getcontentlength>4096</d:getcontentlength>
      </d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>
    """.trimIndent()
  }
  return WebDavDeviceReply(207, "<d:multistatus xmlns:d=\"DAV:\">$responses</d:multistatus>")
}
