package voice.core.podcast

import android.app.Application
import androidx.datastore.core.DataStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import voice.core.data.backup.BackupBookSelection
import voice.core.data.folders.ShelfFolderImporter
import voice.core.online.OnlineBook
import voice.core.online.OnlinePlaybackCatalog
import voice.core.online.OnlineSourceService
import voice.core.online.OnlineUri
import voice.core.strings.R as StringsR
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PodcastRepositoryAndBackupTest {

  private fun rssXml(
    title: String,
    episodes: List<Pair<String, String>>,
  ): String {
    val items = episodes.mapIndexed { idx, (epTitle, audioUrl) ->
      """
      <item>
        <title>$epTitle</title>
        <guid>guid-$idx-$epTitle</guid>
        <pubDate>Tue, 0${idx + 1} Dec 2026 10:00:00 +0800</pubDate>
        <itunes:duration>120</itunes:duration>
        <description>Show notes for $epTitle</description>
        <enclosure url="$audioUrl" type="audio/mpeg" length="1024" />
      </item>
      """.trimIndent()
    }.joinToString("\n")
    return """
      <?xml version="1.0" encoding="UTF-8"?>
      <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
        <channel>
          <title>$title</title>
          <itunes:author>测试主播</itunes:author>
          <description>播客简介</description>
          <itunes:image href="https://example.com/cover.jpg" />
          $items
        </channel>
      </rss>
    """.trimIndent()
  }

  private fun createEnv(
    server: MockWebServer,
    folderStore: PodcastFolderStore = PodcastFolderStore(InMemoryFoldersStore()),
    feedsStore: InMemoryStore<List<PodcastFeed>> = InMemoryStore(emptyList()),
    httpClient: PodcastHttpClient? = null,
  ): TestEnv {
    val dir = createTempDirectory("podcast-test-").toFile()
    val episodeStore = PodcastEpisodeStore(File(dir, "episodes"))
    val shelfFlow = MutableStateFlow<List<OnlineBook>>(emptyList())
    val onlineSourceService = mockk<OnlineSourceService>(relaxed = true) {
      every { shelf() } returns shelfFlow
      coEvery { shelfBook(any()) } coAnswers {
        val key = firstArg<String>()
        shelfFlow.value.firstOrNull { it.key == key }
      }
      coEvery { addToShelf(any()) } coAnswers {
        val book = firstArg<OnlineBook>()
        shelfFlow.value = listOf(book) + shelfFlow.value.filterNot { it.key == book.key }
      }
      coEvery { removeFromShelf(any()) } coAnswers {
        val key = firstArg<String>()
        shelfFlow.value = shelfFlow.value.filterNot { it.key == key }
      }
    }
    val catalog = mockk<OnlinePlaybackCatalog>(relaxed = true)
    val folderImporter = mockk<ShelfFolderImporter>(relaxed = true)
    val app = mockk<Application>(relaxed = true) {
      every { getString(any<Int>()) } answers { "res-${firstArg<Int>()}" }
      every { getString(any<Int>(), *anyVararg()) } answers { "res-${firstArg<Int>()}" }
    }
    every { app.contentResolver } returns mockk(relaxed = true)
    val httpClient = httpClient ?: PodcastHttpClient(
      okHttpClient = OkHttpClient(),
      itunesSearchBaseUrl = server.url("/search").toString(),
    )
    val repository = PodcastRepository(
      application = app,
      feedsStore = feedsStore,
      episodeStore = episodeStore,
      httpClient = httpClient,
      onlineSourceService = onlineSourceService,
      onlinePlaybackCatalog = catalog,
      shelfFolderImporter = folderImporter,
      folderStore = folderStore,
    )
    val source = PodcastOnlineSource(app, lazyOf(repository))
    val backupContributor = PodcastShelfBackupContributor(repository)
    return TestEnv(
      application = app,
      feedsStore = feedsStore,
      episodeStore = episodeStore,
      shelfFlow = shelfFlow,
      onlineSourceService = onlineSourceService,
      onlinePlaybackCatalog = catalog,
      repository = repository,
      source = source,
      backupContributor = backupContributor,
    )
  }

  @Test
  fun `subscribe, search, resolve stream, and backup-restore full cycle`() = runTest {
    val server = MockWebServer()
    server.start()
    try {
      val feedUrl = server.url("/podcast.xml").toString()
      val ep1Audio = server.url("/ep1.mp3").toString()
      val ep2Audio = server.url("/ep2.mp3").toString()
      server.enqueue(
        MockResponse.Builder()
          .code(200)
          .body(rssXml("测试播客", listOf("第一集" to ep1Audio, "第二集" to ep2Audio)))
          .build(),
      )
      server.enqueue(
        MockResponse.Builder()
          .code(200)
          .body(
            """
            {
              "resultCount": 1,
              "results": [
                {
                  "collectionName": "目录播客",
                  "artistName": "目录作者",
                  "feedUrl": "https://remote.example.com/dir.xml",
                  "artworkUrl600": "https://remote.example.com/dir.jpg",
                  "primaryGenreName": "Technology",
                  "trackCount": 10
                }
              ]
            }
            """.trimIndent(),
          )
          .build(),
      )

      val env = createEnv(server)
      val parsed = env.repository.subscribeUrl(feedUrl, addToShelf = true)
      assertEquals("测试播客", parsed.feed.title)
      assertEquals(2, parsed.episodes.size)
      assertEquals(1, env.shelfFlow.value.size)
      assertEquals(PODCAST_SOURCE, env.shelfFlow.value.single().source)

      // Search includes both local subscribed podcast and directory podcast
      val searchResults = env.source.search(PODCAST_SOURCE, "播客")
      assertEquals(2, searchResults.size)
      assertEquals("测试播客", searchResults[0].title)
      assertEquals("目录播客", searchResults[1].title)

      // Stream resolution returns exact episode audio URL
      val targetEp = parsed.episodes.first { it.title == "第二集" }
      val stream = env.source.resolveDirectUrl(PODCAST_SOURCE, parsed.feed.feedId, targetEp.id, null)
      assertNotNull(stream)
      assertEquals(ep2Audio, stream.url)

      // Backup & restore onto a fresh device (second repo)
      val contribution = env.backupContributor.save(BackupBookSelection.All)
      assertEquals(1, contribution.count)
      assertTrue(env.backupContributor.hasRestorableContent(contribution.payload))

      val server2 = MockWebServer()
      server2.start()
      try {
        val env2 = createEnv(server2)
        // Even before restoring, built-in RSS source reports available for restore analysis
        assertTrue(env2.source.isSourceAvailable(PODCAST_SOURCE))

        val restored = env2.backupContributor.restore(contribution.payload, BackupBookSelection.All)
        assertEquals(1, restored.restored)
        assertEquals(1, env2.repository.feeds().size)
        val restoredFeed = env2.repository.feeds().single()
        assertEquals("测试播客", restoredFeed.title)
        assertEquals(feedUrl, restoredFeed.feedUrl)

        val restoredStream = env2.source.resolveDirectUrl(PODCAST_SOURCE, restoredFeed.feedId, targetEp.id, null)
        assertNotNull(restoredStream)
        assertEquals(ep2Audio, restoredStream.url)
      } finally {
        server2.close()
      }

      // Unsubscribe removes both feed and shelf book
      env.repository.unsubscribe(parsed.feed.feedId)
      assertEquals(emptyList(), env.repository.feeds())
      coVerify { env.onlineSourceService.removeFromShelf("${PODCAST_SOURCE}::${parsed.feed.feedId}") }
    } finally {
      server.close()
    }
  }

  @Test
  fun `refresh response arriving after unsubscribe does not recreate episodes`() = runTest {
    val env = createEnv(MockWebServer().apply { start() })
    val feedUrl = "https://example.com/feed.xml"
    val parsed = ParsedPodcastFeed(
      feed = PodcastFeed(feedId = PodcastIds.feedIdForUrl(feedUrl), feedUrl = feedUrl, title = "Show", episodeCount = 1),
      episodes = listOf(
        PodcastEpisode(id = "old", title = "Old", audioUrl = "https://cdn.example.com/old.mp3", order = 1),
      ),
    )
    env.feedsStore.updateData { listOf(parsed.feed) }
    env.episodeStore.put(parsed.feed.feedId, parsed.episodes)
    val fetchStarted = CompletableDeferred<Unit>()
    val releaseFetch = CompletableDeferred<String>()
    val http = mockk<PodcastHttpClient> {
      coEvery { fetchXml(feedUrl) } coAnswers {
        fetchStarted.complete(Unit)
        releaseFetch.await()
      }
    }
    val racingEnv = createEnv(MockWebServer().apply { start() }, feedsStore = env.feedsStore, httpClient = http)
    // Use the same episode directory so a ghost write is observable.
    val repository = PodcastRepository(
      application = racingEnv.application,
      feedsStore = racingEnv.feedsStore,
      episodeStore = env.episodeStore,
      httpClient = http,
      onlineSourceService = racingEnv.onlineSourceService,
      onlinePlaybackCatalog = racingEnv.onlinePlaybackCatalog,
      shelfFolderImporter = mockk(relaxed = true),
      folderStore = PodcastFolderStore(InMemoryFoldersStore()),
    )

    val refresh = async { runCatching { repository.refreshFeed(parsed.feed.feedId) } }
    fetchStarted.await()
    repository.unsubscribe(parsed.feed.feedId, removeFromShelf = false)
    releaseFetch.complete(rssXml("Show", listOf("New" to "https://cdn.example.com/new.mp3")))

    val result = refresh.await()
    assertTrue(result.isFailure)
    assertTrue(env.feedsStore.data.first().isEmpty())
    assertTrue(env.episodeStore.episodes(parsed.feed.feedId).isEmpty())
  }

  @Test
  fun `backup round-trip keeps the folder a feed was filed under`() = runTest {
    val server = MockWebServer()
    server.start()
    try {
      val env = createEnv(server)
      val feedUrl = server.url("/feed.xml").toString()
      server.enqueue(
        MockResponse.Builder()
          .code(200)
          .body(rssXml("财经播客", listOf("E1" to server.url("/e1.mp3").toString())))
          .build(),
      )
      val parsed = env.repository.subscribeUrl(feedUrl)
      val finance = env.repository.createFolder("财经")
      val _ = env.repository.moveFeedsToFolder(listOf(parsed.feed.feedId), finance)

      val payload = env.backupContributor.save(BackupBookSelection.All).payload

      // A restore lands on an install whose folder ids are all different, so the
      // folder has to travel by name or the grouping is lost on every restore.
      val freshStore = PodcastFolderStore(InMemoryFoldersStore())
      val restoredEnv = createEnv(server, folderStore = freshStore)
      val restored = restoredEnv.backupContributor.restore(payload, BackupBookSelection.All)

      assertEquals(1, restored.restored)
      val restoredFolder = freshStore.current().folders.single()
      assertEquals("财经", restoredFolder.name)
      assertEquals(restoredFolder.id, freshStore.current().feedFolders[parsed.feed.feedId])
    } finally {
      server.close()
    }
  }

  @Test
  fun `a backup written before folders existed still restores its feeds`() = runTest {
    val server = MockWebServer()
    server.start()
    try {
      val env = createEnv(server)
      val feedId = PodcastIds.feedIdForUrl("https://example.com/legacy.xml")
      val legacy = kotlinx.serialization.json.Json.parseToJsonElement(
        """[{"feed":{"feedId":"$feedId","feedUrl":"https://example.com/legacy.xml","title":"旧备份"},"episodes":[]}]""",
      )

      assertTrue(env.backupContributor.hasRestorableContent(legacy))
      val restored = env.backupContributor.restore(legacy, BackupBookSelection.All)

      assertEquals(1, restored.restored)
      assertEquals(1, env.repository.feeds().size)
    } finally {
      server.close()
    }
  }

  @Test
  fun `discover groups split feeds by folder and retain empty folders`() = runTest {
    val server = MockWebServer()
    server.start()
    try {
      val env = createEnv(server)
      val finance = env.repository.createFolder("财经")
      val empty = env.repository.createFolder("空文件夹")
      val urls = listOf("uncategorised", "finance", "disabled").map { name ->
        server.url("/$name.xml").toString()
      }
      urls.forEach { url ->
        server.enqueue(
          MockResponse.Builder()
            .code(200)
            .body(rssXml(url, listOf("E1" to server.url("/e.mp3").toString())))
            .build(),
        )
      }
      val parsed = urls.map { env.repository.subscribeUrl(it) }
      val _ = env.repository.moveFeedsToFolder(listOf(parsed[1].feed.feedId), finance)
      env.repository.setFeedEnabled(parsed[2].feed.feedId, false)

      val groups = env.source.recommendGroups()
      assertEquals(
        listOf(
          env.application.getString(StringsR.string.podcast_folder_uncategorised),
          "财经",
          "空文件夹",
        ),
        groups.map { it.name },
      )
      assertEquals(setOf(parsed[0].feed.feedId), env.source.browse(PODCAST_SOURCE, groups[0].groupId, 1).map { it.bookId }.toSet())
      assertEquals(setOf(parsed[1].feed.feedId), env.source.browse(PODCAST_SOURCE, groups[1].groupId, 1).map { it.bookId }.toSet())
      assertEquals(emptySet(), env.source.browse(PODCAST_SOURCE, "folder:$empty", 1).map { it.bookId }.toSet())
    } finally {
      server.close()
    }
  }

  @Test
  fun `refreshFeed on shelf updates catalog via applyChapters with a single HTTP request`() = runTest {
    val server = MockWebServer()
    server.start()
    try {
      val env = createEnv(server)
      val feedUrl = server.url("/feed.xml").toString()
      val ep1Audio = server.url("/ep1.mp3").toString()
      val ep2Audio = server.url("/ep2.mp3").toString()
      server.enqueue(
        MockResponse.Builder()
          .code(200)
          .body(rssXml("测试播客", listOf("第一集" to ep1Audio)))
          .build(),
      )
      val parsed = env.repository.subscribeUrl(feedUrl, addToShelf = true)
      assertEquals(1, server.requestCount)

      server.enqueue(
        MockResponse.Builder()
          .code(200)
          .body(rssXml("测试播客", listOf("第二集" to ep2Audio, "第一集" to ep1Audio)))
          .build(),
      )
      val refreshed = env.repository.refreshFeed(parsed.feed.feedId)
      assertEquals(2, refreshed.episodes.size)
      assertEquals(2, server.requestCount)
      coVerify(exactly = 1) { val _ = env.onlinePlaybackCatalog.applyChapters(any(), match { it.size == 2 }) }
      coVerify(exactly = 0) { val _ = env.onlinePlaybackCatalog.refreshChapters(any()) }
    } finally {
      server.close()
    }
  }

  @Test
  fun `refreshChapters returns the fresh list without applying it to the catalog`() = runTest {
    val server = MockWebServer()
    server.start()
    try {
      val env = createEnv(server)
      val feedUrl = server.url("/feed.xml").toString()
      val ep1Audio = server.url("/ep1.mp3").toString()
      val ep2Audio = server.url("/ep2.mp3").toString()
      server.enqueue(
        MockResponse.Builder()
          .code(200)
          .body(rssXml("测试播客", listOf("第一集" to ep1Audio)))
          .build(),
      )
      val parsed = env.repository.subscribeUrl(feedUrl, addToShelf = true)

      server.enqueue(
        MockResponse.Builder()
          .code(200)
          .body(rssXml("测试播客", listOf("第二集" to ep2Audio, "第一集" to ep1Audio)))
          .build(),
      )
      val fresh = env.source.refreshChapters(PODCAST_SOURCE, parsed.feed.feedId)

      assertEquals(2, fresh.size)
      assertEquals(2, server.requestCount)
      // OnlinePlaybackCatalog.refreshChapters applies the list it gets back. Applying
      // it here as well made the second application compare the list with itself and
      // answer "already up to date" for a feed that had just gained an episode.
      coVerify(exactly = 0) { val _ = env.onlinePlaybackCatalog.applyChapters(any(), any()) }
    } finally {
      server.close()
    }
  }

  @Test
  fun `importFromUrl on an OPML url imports every outline instead of failing as a feed`() = runTest {
    val server = MockWebServer()
    server.start()
    try {
      val env = createEnv(server)
      val opmlUrl = server.url("/cn-podcasts.opml").toString()
      val feedA = server.url("/a.xml").toString()
      val feedB = server.url("/b.xml").toString()
      server.enqueue(
        MockResponse.Builder()
          .code(200)
          .body(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0">
              <head><title>中文播客</title></head>
              <body>
                <outline type="rss" text="RSS" title="RSS" xmlUrl="$feedA" />
                <outline type="rss" text="RSS" title="RSS" xmlUrl="$feedB" />
              </body>
            </opml>
            """.trimIndent(),
          )
          .build(),
      )
      server.enqueue(
        MockResponse.Builder().code(200).body(rssXml("播客 A", listOf("A1" to server.url("/a1.mp3").toString()))).build(),
      )
      server.enqueue(
        MockResponse.Builder().code(200).body(rssXml("播客 B", listOf("B1" to server.url("/b1.mp3").toString()))).build(),
      )

      // The URL came from the "import from RSS link" field. A whole-feed OPML is a
      // subscription list, not a single show: failing it with "not a valid feed"
      // is what made every aggregated list unusable.
      val result = env.repository.importFromUrl(opmlUrl)

      val summary = assertIs<PodcastRepository.ImportFromFileResult.Opml>(result).summary
      assertEquals(2, summary.total)
      assertEquals(2, summary.imported)
      assertEquals(2, env.repository.feeds().size)
      assertTrue(env.shelfFlow.value.isEmpty(), "an OPML import must not push every feed onto the shelf")
    } finally {
      server.close()
    }
  }

  @Test
  fun `subscribeUrl keeps a single feed off the shelf unless asked`() = runTest {
    val server = MockWebServer()
    server.start()
    try {
      val env = createEnv(server)
      val feedUrl = server.url("/one.xml").toString()
      server.enqueue(
        MockResponse.Builder().code(200).body(rssXml("单集播客", listOf("E1" to server.url("/e1.mp3").toString()))).build(),
      )

      val _ = env.repository.subscribeUrl(feedUrl)

      assertEquals(1, env.repository.feeds().size)
      assertTrue(env.shelfFlow.value.isEmpty(), "subscribing must not add the feed to the shelf by itself")
    } finally {
      server.close()
    }
  }

  @Test
  fun `importFromUri rejects an oversized file without reading all of it`() = runTest {
    val server = MockWebServer()
    server.start()
    try {
      val env = createEnv(server)
      val limit = 16L * 1024 * 1024
      val source = BoundedInputStream(limit * 4)
      val uri = mockk<android.net.Uri>(relaxed = true)
      every { env.application.contentResolver.openInputStream(uri) } returns source

      val failure = assertFailsWith<PodcastException> {
        env.repository.importFromUri(uri)
      }
      assertTrue(failure.message.orEmpty().contains("16MB"))
      // The check must stop the read, not run after the whole file is in memory.
      assertTrue(
        source.bytesRead <= limit + 64 * 1024,
        "read ${source.bytesRead} bytes before rejecting; the limit must bound the read itself",
      )
    } finally {
      server.close()
    }
  }

  /** Endless-ish stream that reports how much a reader actually consumed. */
  private class BoundedInputStream(private val totalBytes: Long) : java.io.InputStream() {
    var bytesRead: Long = 0L
      private set

    override fun read(): Int {
      if (bytesRead >= totalBytes) return -1
      bytesRead++
      return 'a'.code
    }

    override fun read(
      b: ByteArray,
      off: Int,
      len: Int,
    ): Int {
      if (bytesRead >= totalBytes) return -1
      val count = minOf(len.toLong(), totalBytes - bytesRead).toInt()
      java.util.Arrays.fill(b, off, off + count, 'a'.code.toByte())
      bytesRead += count
      return count
    }
  }

  @Test
  fun `chapters reads cached local episodes without network until forceRefresh`() = runTest {
    val server = MockWebServer()
    server.start()
    try {
      val env = createEnv(server)
      val feedUrl = server.url("/feed.xml").toString()
      val epAudio = server.url("/ep1.mp3").toString()
      val ep2Audio = server.url("/ep2.mp3").toString()
      server.enqueue(
        MockResponse.Builder()
          .code(200)
          .body(
            """
            <rss version="2.0"><channel><title>缓存播客</title>
            <item><guid>g1</guid><title>第1集</title><enclosure url="$epAudio" type="audio/mpeg"/></item>
            </channel></rss>
            """.trimIndent(),
          )
          .build(),
      )
      val parsed = env.repository.subscribeUrl(feedUrl, addToShelf = false)
      assertEquals(1, server.requestCount)

      // Cold environment reading the same persisted feed & episode files: first chapters() click must not hit network
      val server2 = MockWebServer()
      server2.start()
      try {
        val env2 = createColdEnvFromExisting(env)
        val cachedChapters = env2.source.chapters(PODCAST_SOURCE, parsed.feed.feedId)
        assertEquals(listOf("第1集"), cachedChapters.map { it.title })
        assertEquals(0, server2.requestCount)

        // Explicit refreshChapters hits network (point feedUrl to server2 for refresh test)
        val refreshUrl = server2.url("/feed2.xml").toString()
        server2.enqueue(
          MockResponse.Builder()
            .code(200)
            .body(
              """
              <rss version="2.0"><channel><title>缓存播客</title>
              <item><guid>g2</guid><title>第2集</title><enclosure url="$ep2Audio" type="audio/mpeg"/></item>
              <item><guid>g1</guid><title>第1集</title><enclosure url="$epAudio" type="audio/mpeg"/></item>
              </channel></rss>
              """.trimIndent(),
            )
            .build(),
        )
        env2.feedsStore.updateData { list -> list.map { it.copy(feedUrl = refreshUrl) } }
        val refreshedChapters = env2.source.refreshChapters(PODCAST_SOURCE, parsed.feed.feedId)
        assertEquals(1, server2.requestCount)
        assertEquals(2, refreshedChapters.size)
      } finally {
        server2.close()
      }
    } finally {
      server.close()
    }
  }

  private suspend fun createColdEnvFromExisting(previous: TestEnv): TestEnv {
    val application = mockk<android.app.Application>(relaxed = true)
    val shelfFlow = MutableStateFlow(previous.shelfFlow.value)
    val onlineSourceService = mockk<OnlineSourceService>(relaxed = true) {
      every { shelf() } returns shelfFlow
      coEvery { shelfBook(any()) } returns null
    }
    val httpClient = PodcastHttpClient(okhttp3.OkHttpClient())
    val freshFeeds = InMemoryStore(previous.feedsStore.data.first())
    // Re-create repository pointing at the SAME episodeStore directory on disk with empty in-memory caches
    val freshEpisodeStore = PodcastEpisodeStore(episodeDirFor(previous.episodeStore))
    val repository = PodcastRepository(
      application = application,
      feedsStore = freshFeeds,
      episodeStore = freshEpisodeStore,
      httpClient = httpClient,
      onlineSourceService = onlineSourceService,
      onlinePlaybackCatalog = mockk(relaxed = true),
      shelfFolderImporter = mockk(relaxed = true),
      folderStore = PodcastFolderStore(InMemoryFoldersStore()),
    )
    return TestEnv(
      application = application,
      feedsStore = freshFeeds,
      episodeStore = freshEpisodeStore,
      shelfFlow = shelfFlow,
      onlineSourceService = onlineSourceService,
      onlinePlaybackCatalog = mockk(relaxed = true),
      repository = repository,
      source = PodcastOnlineSource(application, lazyOf(repository)),
      backupContributor = PodcastShelfBackupContributor(repository),
    )
  }

  private fun episodeDirFor(store: PodcastEpisodeStore): java.io.File {
    val field = PodcastEpisodeStore::class.java.getDeclaredField("baseDir")
    field.isAccessible = true
    return field.get(store) as java.io.File
  }

  private data class TestEnv(
    val application: Application,
    val feedsStore: InMemoryStore<List<PodcastFeed>>,
    val episodeStore: PodcastEpisodeStore,
    val shelfFlow: MutableStateFlow<List<OnlineBook>>,
    val onlineSourceService: OnlineSourceService,
    val onlinePlaybackCatalog: OnlinePlaybackCatalog,
    val repository: PodcastRepository,
    val source: PodcastOnlineSource,
    val backupContributor: PodcastShelfBackupContributor,
  )

  private class InMemoryStore<T>(initial: T) : DataStore<T> {
    private val state = MutableStateFlow(initial)
    override val data: Flow<T> = state
    override suspend fun updateData(transform: suspend (T) -> T): T = state.updateAndGet { transform(it) }
  }

  private class InMemoryFoldersStore(
    initial: PodcastFoldersState = PodcastFoldersState(),
  ) : DataStore<PodcastFoldersState> {
    private val state = MutableStateFlow(initial)
    override val data: Flow<PodcastFoldersState> = state
    override suspend fun updateData(transform: suspend (PodcastFoldersState) -> PodcastFoldersState): PodcastFoldersState =
      state.updateAndGet { transform(it) }
  }
}
