package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.PlaybackPosition
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookmarkRepo
import voice.core.data.repo.ChapterRepo
import voice.core.data.repo.RemoteUrlMigration
import java.io.IOException
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavPlaybackTest {
  private val server = MockWebServer()
  private val contents = mutableMapOf<BookId, BookContent>()
  private val chapters = mutableMapOf<ChapterId, Chapter>()
  private val positions = mutableMapOf<BookId, PlaybackPosition>()
  private val contentRepo = mockk<BookContentRepo>()
  private val chapterRepo = mockk<ChapterRepo>()
  private val bookmarkRepo = mockk<BookmarkRepo>()
  private val bookmarks = mutableMapOf<Bookmark.Id, Bookmark>()
  private lateinit var playback: WebDavPlayback
  private lateinit var folder: String
  private lateinit var first: WebDavResource
  private lateinit var second: WebDavResource
  private lateinit var tenth: WebDavResource

  @Before
  fun setUp() {
    server.start()
    val root = server.url("/dav").toString().trimEnd('/')
    folder = "$root/Book"
    first = resource("1.mp3")
    second = resource("2.mp3")
    tenth = resource("10.mp3")
    val servers = MemoryDataStore(listOf(WebDavServer("nas", "NAS", root, "user", "secret")))
    val secrets = testWebDavSecrets()
    val migration = mockk<RemoteUrlMigration> { coEvery { pending(any()) } returns emptyList() }
    val library = WebDavLibrary(
      serversStore = servers,
      sourcesStore = MemoryDataStore(emptyList()),
      secrets = secrets,
      client = WebDavClient(),
      resolver = testWebDavCredentialResolver(serversStore = servers, secrets = secrets),
      remoteUrlMigration = migration,
      currentBookStore = MemoryDataStore<BookId?>(null),
      mutationGate = RemoteLibraryMutationGate(),
    )
    coEvery { contentRepo.get(any()) } answers { contents[firstArg()] }
    coEvery { contentRepo.all() } answers { contents.values.toList() }
    coEvery { contentRepo.getOrPut(any(), any()) } answers {
      contents.getOrPut(firstArg()) { secondArg<() -> BookContent>().invoke() }
    }
    coEvery { bookmarkRepo.bookmarks(any()) } answers {
      val book = firstArg<BookContent>()
      bookmarks.values.filter { it.bookId == book.id && it.chapterId in book.chapters }
    }
    coEvery { bookmarkRepo.addBookmark(any()) } answers { firstArg<Bookmark>().let { bookmarks[it.id] = it } }
    every { contentRepo.positionFlow(any()) } answers { flowOf(positions[firstArg()]) }
    coEvery { contentRepo.put(any(), any()) } answers { firstArg<BookContent>().let { contents[it.id] = it } }
    coEvery { chapterRepo.get(any()) } answers { chapters[firstArg()] }
    coEvery { chapterRepo.prefetch(any()) } returns Unit
    coEvery { chapterRepo.putAll(any()) } answers {
      firstArg<Collection<Chapter>>().forEach { chapters[it.id] = it }
    }
    playback = WebDavPlayback(library, contentRepo, chapterRepo, bookmarkRepo)
  }

  @After
  fun tearDown() {
    assertEquals(0, server.requestCount, "Preparing a displayed directory must not list or probe remote files")
    server.close()
  }

  @Test
  fun `prepares only immediate audio in natural order without network requests`() = runTest {
    val entries = listOf(
      tenth,
      second,
      first,
      first.copy(url = "${first.url}/"),
      resource("folder.mp3").copy(isDirectory = true),
      resource("notes.txt"),
      resource("nested.mp3").copy(url = "$folder/sub/nested.mp3"),
      resource("outside.mp3").copy(url = server.url("/other/outside.mp3").toString()),
    )
    val book = playback.prepare("nas", "$folder/", "Book", entries, second.url)
    assertEquals(BookId(folder), book.id)
    assertEquals(listOf("1", "2", "10"), book.chapters.map { it.name })
    assertEquals(ChapterId(second.url), book.content.currentChapter)
    assertTrue(book.chapters.all { it.duration == 0L })
    assertEquals(1, contents.size)
  }

  @Test
  fun `reopening retains stored progress settings and known chapter duration`() = runTest {
    val original = playback.prepare("nas", folder, "Book", listOf(first, second), second.url)
    contents[original.id] = original.content.copy(positionInChapter = 123L, playbackSpeed = 1.5F, skipSilence = true)
    chapters[original.currentChapter.id] = original.currentChapter.copy(duration = 900L)
    val resumed = playback.prepare("nas", folder, "Book", listOf(tenth, second, first), second.url)
    assertEquals(original.id, resumed.id)
    assertEquals(123L, resumed.content.positionInChapter)
    assertEquals(1.5F, resumed.content.playbackSpeed)
    assertTrue(resumed.content.skipSilence)
    assertEquals(900L, resumed.currentChapter.duration)
    assertEquals(listOf("1", "2", "10"), resumed.chapters.map { it.name })
  }

  @Test
  fun `live position wins and selecting another chapter does not overwrite existing progress`() = runTest {
    val original = playback.prepare("nas", folder, "Book", listOf(first, second), second.url)
    contents[original.id] = original.content.copy(positionInChapter = 123L)
    positions[original.id] = PlaybackPosition(ChapterId(second.url), 456L)
    val resumed = playback.prepare("nas", folder, "Book", listOf(first, second), second.url)
    assertEquals(456L, resumed.content.positionInChapter)
    val switched = playback.prepare("nas", folder, "Book", listOf(first, second), first.url)
    assertEquals(ChapterId(first.url), switched.content.currentChapter)
    assertEquals(0L, switched.content.positionInChapter)
    assertEquals(ChapterId(second.url), contents[original.id]!!.currentChapter)
    assertEquals(123L, contents[original.id]!!.positionInChapter)
    assertEquals(PlaybackPosition(ChapterId(second.url), 456L), positions[original.id])
    coVerify(exactly = 0) { contentRepo.publishPosition(any(), any(), any()) }
  }

  @Test
  fun `legacy single file book keeps its identity progress and single chapter`() = runTest {
    val seed = playback.prepare("nas", folder, "Book", listOf(first, second), second.url)
    contents.clear()
    val legacyId = BookId(second.url)
    contents[legacyId] =
      seed.content.copy(id = legacyId, chapters = listOf(ChapterId(second.url)), positionInChapter = 789L, playbackSpeed = 1.75F)
    val resumed = playback.prepare("nas", folder, "Book", listOf(tenth, first, second), second.url)
    assertEquals(legacyId, resumed.id)
    assertEquals(listOf(ChapterId(second.url)), resumed.content.chapters)
    assertEquals(789L, resumed.content.positionInChapter)
    assertEquals(1.75F, resumed.content.playbackSpeed)
    assertEquals(setOf(legacyId), contents.keys)
  }

  @Test
  fun `changed audio metadata invalidates old duration without fetching audio`() = runTest {
    val original = playback.prepare("nas", folder, "Book", listOf(first), first.url)
    chapters[original.currentChapter.id] = original.currentChapter.copy(duration = 900L)
    val changed = first.copy(contentLength = first.contentLength + 1L)
    val refreshed = playback.prepare("nas", folder, "Book", listOf(changed), changed.url)
    assertEquals(0L, refreshed.currentChapter.duration)
    assertEquals(changed.contentLength, refreshed.currentChapter.fileSize)
  }

  @Test
  fun `selected file outside displayed audio is rejected before writes`() = runTest {
    assertFailsWith<IllegalArgumentException> {
      val _ = playback.prepare("nas", folder, "Book", listOf(first), second.url)
    }
    assertTrue(contents.isEmpty())
    assertTrue(chapters.isEmpty())
    coVerify(exactly = 0) { contentRepo.put(any(), any()) }
  }

  @Test
  fun `recursive book seeds child progress settings and bookmark subset without changing source`() = runTest {
    val source = recursiveBook()
    val child = resource("CD2/03.mp3")
    positions[source.id] = PlaybackPosition(ChapterId(child.url), 987L)
    val original = bookmark(source, ChapterId(child.url))
    val _ = bookmark(source, ChapterId(first.url))
    val resumed = playback.prepare("nas", "$folder/CD2", "CD2", listOf(child), child.url)
    assertEquals(987L, resumed.content.positionInChapter)
    assertEquals(1.75F, resumed.content.playbackSpeed)
    assertEquals(123L, resumed.content.skipIntro)
    assertEquals(456L, resumed.content.skipOutro)
    assertEquals(2F, resumed.content.gain)
    assertTrue(resumed.content.skipSilence)
    assertEquals(source, contents[source.id])
    val copied = bookmarks.values.single { it.bookId == resumed.id }
    assertEquals(original.copy(id = copied.id, bookId = resumed.id), copied)
    assertTrue(original.id != copied.id)
    val _ = playback.prepare("nas", "$folder/CD2", "CD2", listOf(child), child.url)
    assertEquals(3, bookmarks.size)
    assertEquals(original, bookmarks[original.id])
    coVerify(exactly = 0) { contentRepo.publishPosition(any(), any(), any()) }
  }

  @Test
  fun `opening root preserves every child seed before replacing recursive chapters`() = runTest {
    val source = recursiveBook()
    val child = ChapterId("$folder/CD2/03.mp3")
    val original = bookmark(source, child)
    val root = playback.prepare("nas", folder, "Book", listOf(first), first.url)
    assertEquals(listOf(ChapterId(first.url)), root.content.chapters)
    val saved = contents.getValue(BookId("$folder/CD2"))
    assertEquals(child, saved.currentChapter)
    assertEquals(600L, saved.positionInChapter)
    assertEquals(1.75F, saved.playbackSpeed)
    assertEquals(listOf(ChapterId("$folder/CD1/01.mp3")), contents.getValue(BookId("$folder/CD1")).chapters)
    assertEquals(original, bookmarks[original.id])
    assertEquals(1, bookmarks.values.count { it.bookId == saved.id })
  }

  @Test
  fun `existing child progress wins over recursive source and selection does not seek early`() = runTest {
    val source = recursiveBook()
    val child = resource("CD2/03.mp3")
    val other = resource("CD2/04.mp3")
    val targetId = BookId("$folder/CD2")
    contents[targetId] =
      source.copy(
        id = targetId,
        chapters = listOf(ChapterId(child.url), ChapterId(other.url)),
        currentChapter = ChapterId(other.url),
        positionInChapter = 222L,
        playbackSpeed = 1.25F,
      )
    val result = playback.prepare("nas", "$folder/CD2", "CD2", listOf(child, other), child.url)
    assertEquals(0L, result.content.positionInChapter)
    assertEquals(1.25F, result.content.playbackSpeed)
    assertEquals(222L, contents.getValue(targetId).positionInChapter)
    assertEquals(ChapterId(other.url), contents.getValue(targetId).currentChapter)
    coVerify(exactly = 0) { contentRepo.publishPosition(any(), any(), any()) }
  }

  @Test
  fun `selecting another child chapter retains migrated resume point until player commits seek`() = runTest {
    val source = recursiveBook()
    val current = resource("CD2/03.mp3")
    val selected = resource("CD2/04.mp3")
    contents[source.id] = source.copy(chapters = source.chapters + ChapterId(selected.url))
    val result = playback.prepare("nas", "$folder/CD2", "CD2", listOf(current, selected), selected.url)
    assertEquals(ChapterId(selected.url), result.content.currentChapter)
    assertEquals(0L, result.content.positionInChapter)
    val persisted = contents.getValue(result.id)
    assertEquals(ChapterId(current.url), persisted.currentChapter)
    assertEquals(600L, persisted.positionInChapter)
    coVerify(exactly = 0) { contentRepo.publishPosition(any(), any(), any()) }
  }

  @Test
  fun `failed bookmark copy keeps recursive source and retries missing copies without duplicates`() = runTest {
    val source = recursiveBook()
    val original = bookmark(source, ChapterId("$folder/CD2/03.mp3"))
    coEvery { bookmarkRepo.addBookmark(any()) } throws IOException("disk full")
    assertFailsWith<IOException> { val _ = playback.prepare("nas", folder, "Book", listOf(first), first.url) }
    assertEquals(source, contents[source.id])
    coEvery { bookmarkRepo.addBookmark(any()) } answers { firstArg<Bookmark>().let { bookmarks[it.id] = it } }
    val _ = playback.prepare("nas", folder, "Book", listOf(first), first.url)
    assertEquals(2, bookmarks.size)
    assertEquals(original, bookmarks[original.id])
    assertEquals(600L, contents.getValue(BookId("$folder/CD2")).positionInChapter)
  }

  @Test
  fun `unrelated and other server records cannot seed selected chapter`() = runTest {
    val source = recursiveBook()
    contents.clear()
    contents[BookId("$folder-sibling")] = source.copy(id = BookId("$folder-sibling"))
    contents[BookId("https://other.invalid/dav/Book")] = source.copy(id = BookId("https://other.invalid/dav/Book"))
    val child = resource("CD2/03.mp3")
    val result = playback.prepare("nas", "$folder/CD2", "CD2", listOf(child), child.url)
    assertEquals(0L, result.content.positionInChapter)
    assertEquals(1F, result.content.playbackSpeed)
  }

  @Test
  fun `cancellation during migration finishes recoverable copies without replacing source or seeking`() = runTest {
    val source = recursiveBook()
    val _ = bookmark(source, ChapterId("$folder/CD2/03.mp3"))
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    coEvery { bookmarkRepo.addBookmark(any()) } coAnswers {
      val _ = entered.complete(Unit)
      release.await()
      firstArg<Bookmark>().let { bookmarks[it.id] = it }
    }
    val request = launch { val _ = playback.prepare("nas", folder, "Book", listOf(first), first.url) }
    entered.await()
    request.cancel()
    val _ = release.complete(Unit)
    request.join()
    assertEquals(source, contents[source.id])
    assertEquals(600L, contents.getValue(BookId("$folder/CD2")).positionInChapter)
    assertEquals(2, bookmarks.size)
    coVerify(exactly = 0) { contentRepo.publishPosition(any(), any(), any()) }
  }

  @Test
  fun `closest recursive ancestor supplies child settings and position`() = runTest {
    val source = recursiveBook()
    val middleId = BookId("$folder/CD2")
    val deep = resource("CD2/Disc/03.mp3")
    contents[source.id] = source.copy(chapters = source.chapters + ChapterId(deep.url))
    contents[middleId] =
      source.copy(
        id = middleId,
        chapters = listOf(ChapterId(deep.url)),
        currentChapter = ChapterId(deep.url),
        positionInChapter = 999L,
        playbackSpeed = 2F,
      )
    val result = playback.prepare("nas", "$folder/CD2/Disc", "Disc", listOf(deep), deep.url)
    assertEquals(999L, result.content.positionInChapter)
    assertEquals(2F, result.content.playbackSpeed)
  }

  private suspend fun recursiveBook(): BookContent {
    val seed = playback.prepare("nas", folder, "Book", listOf(first), first.url).content
    return seed.copy(
      chapters = listOf(ChapterId(first.url), ChapterId("$folder/CD1/01.mp3"), ChapterId("$folder/CD2/03.mp3")),
      currentChapter = ChapterId("$folder/CD2/03.mp3"),
      positionInChapter = 600L,
      playbackSpeed = 1.75F,
      skipSilence = true,
      gain = 2F,
      skipIntro = 123L,
      skipOutro = 456L,
    ).also { contents[it.id] = it }
  }

  private fun bookmark(
    book: BookContent,
    chapter: ChapterId,
  ): Bookmark = Bookmark(
    book.id,
    chapter,
    "Saved",
    321L,
    Instant.EPOCH,
    false,
    Bookmark.Id.random(),
  ).also { bookmarks[it.id] = it }

  private fun resource(name: String) = WebDavResource("$folder/$name", name.substringAfterLast('/'), false, 42L, 123L)
}
