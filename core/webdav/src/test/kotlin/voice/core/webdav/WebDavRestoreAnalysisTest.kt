package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.runner.RunWith
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.backup.BackupBookBlocker
import voice.core.data.backup.BackupBookOrigin
import voice.core.data.backup.BackupBookOriginResolver
import voice.core.data.backup.BackupBookOriginState
import voice.core.data.backup.BackupBookSelection
import voice.core.data.backup.BookImportState
import voice.core.data.backup.ShelfBackupBook
import voice.core.data.backup.ShelfBackupContribution
import voice.core.data.backup.ShelfBackupContributor
import voice.core.data.backup.ShelfBackupRestore
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

@RunWith(AndroidJUnit4::class)
class WebDavRestoreAnalysisTest {

  private val repository = mockk<BookRepository>()
  private val imports = mockk<BookImportState>()
  private val credentialResolver = mockk<WebDavCredentialResolver>()

  private fun service(
    resolvers: Set<BackupBookOriginResolver> = emptySet(),
    contributors: Set<ShelfBackupContributor> = emptySet(),
  ): WebDavBackupService = WebDavBackupService(
    client = WebDavClient(),
    resolver = credentialResolver,
    bookRepository = repository,
    chapterRepo = mockk<ChapterRepo>(),
    importState = imports,
    serversStore = MemoryDataStore(emptyList<WebDavServer>()),
    targetStore = MemoryDataStore(WebDavBackupTarget()),
    contributors = contributors,
    originResolvers = resolvers,
    mountFilters = emptySet(),
    preparers = emptySet(),
  )

  @Test
  fun `a book on this device is ready`() = runTest {
    val local = book("content://library/a")
    coEvery { repository.all() } returns listOf(local)

    val analysis = service().analyze(snapshot(listOf(entry(local.id.value))))

    assertIs<WebDavRestoreBookState.Ready>(analysis.stateOf(local.id.value))
    assertEquals(1, analysis.readyCount)
    assertEquals(0, analysis.blockedCount)
  }

  @Test
  fun `a missing webdav book points at opening its folder`() = runTest {
    coEvery { repository.all() } returns emptyList()
    val id = "https://nas.test/books/42"

    val analysis = service(setOf(webDavResolver("nas"))).analyze(snapshot(listOf(entry(id))))

    val state = assertIs<WebDavRestoreBookState.Blocked>(analysis.stateOf(id))
    assertEquals(BackupBookBlocker.WebDavBookNotOpened, state.blocker)
    assertEquals("nas", assertIs<BackupBookOrigin.WebDav>(state.origin).serverName)
  }

  @Test
  fun `a missing cloud book reports the account that is signed out`() = runTest {
    coEvery { repository.all() } returns emptyList()
    val id = "cloud://quark/quark:u1/folder"

    val analysis = service(setOf(cloudResolver(BackupBookBlocker.CloudAccountSignedOut)))
      .analyze(snapshot(listOf(entry(id))))

    val state = assertIs<WebDavRestoreBookState.Blocked>(analysis.stateOf(id))
    assertEquals(BackupBookBlocker.CloudAccountSignedOut, state.blocker)
    assertEquals("夸克", assertIs<BackupBookOrigin.Cloud>(state.origin).providerName)
  }

  @Test
  fun `a cloud folder that is mounted but never opened needs a play`() = runTest {
    coEvery { repository.all() } returns emptyList()
    val id = "cloud://quark/quark:u1/folder"

    val analysis = service(setOf(cloudResolver(null))).analyze(snapshot(listOf(entry(id))))

    val state = assertIs<WebDavRestoreBookState.Blocked>(analysis.stateOf(id))
    assertEquals(BackupBookBlocker.CloudBookNotOpened, state.blocker)
  }

  @Test
  fun `an online book returns to the shelf even without its source`() = runTest {
    coEvery { repository.all() } returns emptyList()
    val id = "online://book/source/book-1"

    val analysis = service(
      resolvers = setOf(onlineResolver(available = false)),
      contributors = setOf(onlineContributor(id)),
    ).analyze(snapshot(books = emptyList(), extras = mapOf("online" to JsonPrimitive(id))))

    val state = assertIs<WebDavRestoreBookState.Online>(analysis.stateOf(id))
    assertEquals("source", state.source)
    assertEquals(false, state.sourceAvailable)
    assertEquals(1, analysis.onlineCount)
    assertEquals(0, analysis.blockedCount)
  }

  @Test
  fun `analysis never writes to the shelf`() = runTest {
    val local = book("content://library/a")
    coEvery { repository.all() } returns listOf(local)

    val _ = service().analyze(snapshot(listOf(entry(local.id.value))))

    coVerify(exactly = 0) { repository.restoreBook(any(), any()) }
    coVerify(exactly = 0) { repository.updateBook(any(), any()) }
    coVerify(exactly = 0) { repository.updatePlaybackPosition(any(), any(), any(), any()) }
  }

  private fun snapshot(
    books: List<WebDavBackupBook>,
    extras: Map<String, JsonElement> = emptyMap(),
  ): WebDavBackupSnapshot = WebDavBackupSnapshot(
    label = null,
    serverName = "nas",
    createdAt = "2026-12-09T00:00:00Z",
    device = null,
    automatic = false,
    books = books.map { ShelfBackupBook(id = it.id, name = it.name, author = it.author) },
    hasSettings = false,
    payload = WebDavBackup(createdAt = "2026-12-09T00:00:00Z", books = books, extras = extras),
  )

  private fun book(id: String): Book {
    val chapterId = ChapterId("$id/1")
    val chapter = Chapter(chapterId, "Chapter", 1_000L, Instant.EPOCH, 0L, emptyList())
    return Book(
      BookContent(
        id = BookId(id),
        playbackSpeed = 1f,
        skipSilence = false,
        isActive = true,
        lastPlayedAt = Instant.EPOCH,
        author = null,
        name = "Book",
        addedAt = Instant.EPOCH,
        chapters = listOf(chapterId),
        currentChapter = chapterId,
        positionInChapter = 0L,
        cover = null,
        gain = 0f,
        genre = null,
        narrator = null,
        series = null,
        part = null,
      ),
      listOf(chapter),
    )
  }

  private fun entry(id: String): WebDavBackupBook = WebDavBackupBook(
    id = id,
    name = "Book",
    author = null,
    isActive = true,
    currentChapter = "$id/1",
    positionInChapter = 0L,
    lastPlayedAt = Instant.EPOCH.toString(),
    playbackSpeed = 1f,
    skipSilence = false,
    chapterCount = 1,
    totalDurationMs = 1_000L,
  )

  private fun webDavResolver(serverName: String) = object : BackupBookOriginResolver {
    override suspend fun resolve(bookIds: List<String>): Map<String, BackupBookOriginState> {
      return bookIds.filter { it.startsWith("http") }.associateWith {
        BackupBookOriginState(
          origin = BackupBookOrigin.WebDav(serverName),
          blocker = BackupBookBlocker.WebDavBookNotOpened,
        )
      }
    }
  }

  private fun cloudResolver(blocker: BackupBookBlocker?) = object : BackupBookOriginResolver {
    override suspend fun resolve(bookIds: List<String>): Map<String, BackupBookOriginState> {
      return bookIds.filter { it.startsWith("cloud://") }.associateWith {
        BackupBookOriginState(
          origin = BackupBookOrigin.Cloud("quark", "夸克", null),
          blocker = blocker,
        )
      }
    }
  }

  private fun onlineResolver(available: Boolean) = object : BackupBookOriginResolver {
    override suspend fun resolve(bookIds: List<String>): Map<String, BackupBookOriginState> {
      return bookIds.filter { it.startsWith("online://") }.associateWith {
        BackupBookOriginState(
          origin = BackupBookOrigin.Online("source"),
          blocker = if (available) null else BackupBookBlocker.OnlineSourceUnavailable,
        )
      }
    }
  }

  private fun onlineContributor(id: String) = object : ShelfBackupContributor {
    override val id: String = "online"

    override suspend fun save(selection: BackupBookSelection): ShelfBackupContribution {
      return ShelfBackupContribution(count = 0, payload = JsonPrimitive(""), countsAsBook = true)
    }

    override suspend fun restore(
      payload: JsonElement,
      selection: BackupBookSelection,
    ): ShelfBackupRestore = ShelfBackupRestore(restored = 0, total = 0, countsAsBook = true)

    override fun booksIn(payload: JsonElement): List<ShelfBackupBook> {
      return listOf(ShelfBackupBook(id = id, name = "Online"))
    }
  }
}
