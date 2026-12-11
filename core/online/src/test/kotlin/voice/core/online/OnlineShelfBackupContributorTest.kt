package voice.core.online

import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import voice.core.data.backup.BackupBookSelection
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnlineShelfBackupContributorTest {

  private val service = mockk<OnlineSourceService> {
    // the chapter list travels with the backup now; tests without a list
    // stored locally simply save and restore none
    coEvery { storedChapters(any()) } returns emptyList()
    coEvery { restoreStoredChapters(any(), any()) } returns Unit
  }
  private val coverDir = createTempDirectory("online-covers").toFile()
  private val coverStore = OnlineCoverStore(coverDir)
  private val contributor = OnlineShelfBackupContributor(service, coverStore)

  private fun book() = OnlineBook(
    source = "A",
    bookId = "42",
    title = "凡人修仙传",
    author = "忘语",
    addedAt = 1_700_000_000_000L,
    currentChapterId = "c2",
    positionMs = 4_200L,
    playbackSpeed = 1.25f,
    skipIntroMs = 15_000L,
    skipSilence = true,
  )

  @Test
  fun `saveWithoutBulkData keeps every book but drops the embedded cover`() = runTest {
    val chosen = book()
    every { service.shelf() } returns flowOf(listOf(chosen))
    // A real cover on disk, otherwise both payloads would be identical and the
    // test would pass without proving anything.
    checkNotNull(coverStore.write("A::42", ByteArray(2048) { it.toByte() }))

    val full = contributor.save(BackupBookSelection.All)
    val slim = contributor.saveWithoutBulkData(BackupBookSelection.All, emptySet())

    // Same books either way: only the decoration is dropped so an oversized
    // automatic backup can still be written.
    assertEquals(full.count, slim.count)
    assertEquals(
      contributor.booksIn(full.payload).map { it.id },
      contributor.booksIn(slim.payload).map { it.id },
    )
    // The full payload embeds the image; the slim one must not.
    assertTrue(full.payload.toString().contains("\"coverImage\":\""))
    assertFalse(slim.payload.toString().contains("\"coverImage\":\""))
    assertTrue(slim.payload.toString().length < full.payload.toString().length)
  }

  @Test
  fun `save selects online books by canonical uri rather than source key`() = runTest {
    val chosen = book().copy(source = "source with spaces", bookId = "42/part")
    val other = book().copy(bookId = "99", title = "Unselected")
    every { service.shelf() } returns flowOf(listOf(chosen, other))
    val id = OnlineUri.buildBookUri(chosen.source, chosen.bookId)

    val contribution = contributor.save(BackupBookSelection.Only(setOf(id)))

    assertEquals(1, contribution.count)
    assertTrue(contribution.countsAsBook)
    assertEquals(listOf(id), contributor.booksIn(contribution.payload).map { it.id })
    assertFalse(contribution.payload.toString().contains("Unselected"))
    assertEquals(0, contributor.save(BackupBookSelection.Only(setOf(chosen.key))).count)
  }

  @Test
  fun `the chapter list travels with the backup and lands back on restore`() = runTest {
    val chosen = book()
    val chapters = listOf(
      OnlineChapter("c1", "第1集"),
      OnlineChapter("c2", "第2集", durationSeconds = 3_600),
    )
    coEvery { service.shelf() } returns flowOf(listOf(chosen))
    coEvery { service.storedChapters(chosen.key) } returns chapters
    coEvery { service.restoreShelfEntry(any()) } returns Unit

    val payload = contributor.save().payload
    // the saved record carries the list as it was at backup time
    val saved = payload.jsonArray.single().jsonObject
    val savedChapters = saved.getValue("chapters").jsonArray
    assertEquals(2, savedChapters.size)
    assertEquals("c1", savedChapters[0].jsonObject.getValue("id").jsonPrimitive.content)
    assertEquals("第1集", savedChapters[0].jsonObject.getValue("title").jsonPrimitive.content)

    // a device that had cached a longer, newer list gets the backed-up one back
    coEvery { service.restoreStoredChapters(any(), any()) } just Runs
    val selectedId = OnlineUri.buildBookUri(chosen.source, chosen.bookId)
    val result = contributor.restore(payload, BackupBookSelection.Only(setOf(selectedId)))
    assertEquals(1, result.restored)
    coVerify(exactly = 1) {
      service.restoreStoredChapters("${chosen.source}::${chosen.bookId}", chapters)
    }
  }

  @Test
  fun `selected restore does not recreate unselected online books`() = runTest {
    val chosen = book()
    val other = book().copy(bookId = "99", title = "Unselected")
    every { service.shelf() } returns flowOf(listOf(chosen, other))
    coEvery { service.restoreShelfEntry(any()) } returns Unit
    val payload = contributor.save().payload
    val selectedId = OnlineUri.buildBookUri(chosen.source, chosen.bookId)

    val result = contributor.restore(payload, BackupBookSelection.Only(setOf(selectedId)))

    assertEquals(1, result.restored)
    assertEquals(1, result.total)
    assertTrue(result.countsAsBook)
    coVerify(exactly = 1) { service.restoreShelfEntry(match { it.key == chosen.key && it.positionMs == 4_200L }) }
    coVerify(exactly = 0) { service.restoreShelfEntry(match { it.key == other.key }) }
  }

  @Test
  fun `empty online selection saves and restores no books`() = runTest {
    every { service.shelf() } returns flowOf(listOf(book()))
    val payload = contributor.save().payload
    val selection = BackupBookSelection.Only(emptySet())

    assertEquals(0, contributor.save(selection).count)
    val result = contributor.restore(payload, selection)

    assertEquals(0, result.restored)
    assertEquals(0, result.total)
    coVerify(exactly = 0) { service.restoreShelfEntry(any()) }
  }

  @Test
  fun `local and backed up online book choices use the same canonical ids`() = runTest {
    every { service.shelf() } returns flowOf(listOf(book()))

    val local = contributor.books().single()
    val backedUp = contributor.booksIn(contributor.save().payload).single()

    assertEquals(OnlineUri.buildBookUri("A", "42"), local.id)
    assertEquals(local, backedUp)
    assertEquals("凡人修仙传", local.name)
    assertEquals("忘语", local.author)
  }

  @Test
  fun `a backed up online book reports the episode it was left on`() = runTest {
    val chosen = book()
    val chapters = listOf(
      OnlineChapter("c1", "第1集"),
      OnlineChapter("c2", "第2集", durationSeconds = 3_600),
    )
    every { service.shelf() } returns flowOf(listOf(chosen))
    coEvery { service.storedChapters(chosen.key) } returns chapters

    // the progress has to survive into the selection list: a restore that
    // cannot run leaves the user with nothing else to go by
    val backedUp = contributor.booksIn(contributor.save().payload).single()

    assertEquals("第2集", backedUp.chapterLabel)
    assertEquals(2, backedUp.chapterCount)
  }

  @Test
  fun `an online book without a stored chapter list reports no progress`() = runTest {
    every { service.shelf() } returns flowOf(listOf(book()))

    val backedUp = contributor.booksIn(contributor.save().payload).single()

    assertNull(backedUp.chapterLabel)
    assertNull(backedUp.chapterCount)
  }

  @Test
  fun `save writes every book on the shelf`() = runTest {
    every { service.shelf() } returns flowOf(listOf(book()))

    val contribution = contributor.save()

    assertEquals(expected = 1, actual = contribution.count)
    val payload = contribution.payload.toString()
    assertTrue(payload.contains("凡人修仙传"))
    assertTrue(payload.contains("\"c2\""))
  }

  @Test
  fun `save keeps an empty shelf at zero books`() = runTest {
    every { service.shelf() } returns flowOf(emptyList())

    assertEquals(expected = 0, actual = contributor.save().count)
  }

  @Test
  fun `restore writes the backed up position back`() = runTest {
    every { service.shelf() } returns flowOf(listOf(book()))
    coEvery { service.restoreShelfEntry(any()) } returns Unit
    val payload = contributor.save().payload

    val result = contributor.restore(payload)

    assertEquals(expected = 1, actual = result.restored)
    assertEquals(expected = 1, actual = result.total)
    val restored = slot<OnlineBook>()
    coVerify { service.restoreShelfEntry(capture(restored)) }
    assertEquals(expected = "A::42", actual = restored.captured.key)
    assertEquals(expected = "c2", actual = restored.captured.currentChapterId)
    assertEquals(expected = 4_200L, actual = restored.captured.positionMs)
    assertEquals(expected = 1.25f, actual = restored.captured.playbackSpeed)
    assertEquals(expected = 15_000L, actual = restored.captured.skipIntroMs)
    assertTrue(restored.captured.skipSilence)
  }

  @Test
  fun `a restored book is described for the restore result list`() = runTest {
    val chosen = book()
    val chapters = listOf(
      OnlineChapter("c1", "第1集"),
      OnlineChapter("c2", "第2集", durationSeconds = 3_600),
    )
    every { service.shelf() } returns flowOf(listOf(chosen))
    coEvery { service.storedChapters(chosen.key) } returns chapters
    coEvery { service.restoreShelfEntry(any()) } returns Unit
    val payload = contributor.save().payload

    val result = contributor.restore(payload)

    // an online book never reaches the book table, so this is the only place
    // the restore result can learn its name and its episode
    val restored = result.restoredBooks.single()
    assertEquals(OnlineUri.buildBookUri(chosen.source, chosen.bookId), restored.backupId)
    assertEquals(OnlineUri.buildBookUri(chosen.source, chosen.bookId), restored.bookId)
    assertEquals("凡人修仙传", restored.name)
    assertEquals("第2集", restored.chapterLabel)
  }

  @Test
  fun `a missing legacy chapter list does not turn a restored book into a warning`() = runTest {
    coEvery { service.restoreShelfEntry(any()) } returns Unit
    coEvery { service.storedChapters(any()) } throws java.io.IOException("unreadable cache")
    val payload = Json.parseToJsonElement(
      """[{"source":"A","bookId":"42","title":"T","currentChapterId":"c2"}]""",
    )

    val result = contributor.restore(payload)

    assertEquals(1, result.restored)
    assertTrue(result.warnings.isEmpty())
    val restored = result.restoredBooks.single()
    assertEquals("T", restored.name)
    assertNull(restored.chapterLabel)
  }

  @Test
  fun `duplicate online entries are restored only once`() = runTest {
    coEvery { service.restoreShelfEntry(any()) } returns Unit
    val entry = Json.parseToJsonElement(
      """[{"source":"A","bookId":"42","title":"T","currentChapterId":"c2"}]""",
    ).jsonArray.single()
    val payload = JsonArray(listOf(entry, entry))

    val result = contributor.restore(payload)

    assertEquals(1, result.restored)
    assertEquals(1, result.total)
    assertEquals(1, result.restoredBooks.size)
    coVerify(exactly = 1) { service.restoreShelfEntry(any()) }
  }

  @Test
  fun `a payload of another section is left alone`() = runTest {
    val result = contributor.restore(JsonPrimitive("not a list"))

    assertEquals(expected = 0, actual = result.restored)
    assertEquals(expected = 0, actual = result.total)
  }

  @Test
  fun `the cover image travels with the backup`() = runTest {
    every { service.shelf() } returns flowOf(listOf(book()))
    coEvery { service.restoreShelfEntry(any()) } returns Unit
    checkNotNull(coverStore.write("A::42", byteArrayOf(1, 2, 3)))
    val payload = contributor.save().payload

    // another device: an empty cover directory of its own
    val otherDevice = OnlineShelfBackupContributor(
      service,
      OnlineCoverStore(createTempDirectory("restored-covers").toFile()),
    )
    val result = otherDevice.restore(payload)
    assertEquals(expected = 1, actual = result.restored)

    val restored = slot<OnlineBook>()
    coVerify { service.restoreShelfEntry(capture(restored)) }
    assertTrue(restored.captured.cover.startsWith("file:"))
    val file = File(java.net.URI(restored.captured.cover))
    assertTrue(file.isFile)
    assertEquals(listOf(1.toByte(), 2.toByte(), 3.toByte()), file.readBytes().toList())
  }

  @Test
  fun `a cover whose file is gone travels as its url`() = runTest {
    every { service.shelf() } returns flowOf(
      listOf(
        book().copy(
          cover = "file:/data/user/0/app.timbre.audiobook/files/online_covers/gone.img",
          coverUrl = "https://example.com/gone.jpg",
        ),
      ),
    )
    coEvery { service.restoreShelfEntry(any()) } returns Unit

    val payload = contributor.save().payload
    assertFalse(payload.toString().contains("file:/data"))

    val result = OnlineShelfBackupContributor(
      service,
      OnlineCoverStore(createTempDirectory("restored-url-covers").toFile()),
    ).restore(payload)
    assertEquals(expected = 1, actual = result.restored)

    val restored = slot<OnlineBook>()
    coVerify { service.restoreShelfEntry(capture(restored)) }
    assertEquals(expected = "https://example.com/gone.jpg", actual = restored.captured.cover)
    assertEquals(expected = "https://example.com/gone.jpg", actual = restored.captured.coverUrl)
  }

  @Test
  fun `a stale path without a url never reaches the backup`() = runTest {
    every { service.shelf() } returns flowOf(
      listOf(book().copy(cover = "file:/data/user/0/other-device/files/online_covers/gone.img")),
    )
    coEvery { service.restoreShelfEntry(any()) } returns Unit

    val payload = contributor.save().payload
    assertFalse(payload.toString().contains("file:/data"))

    val result = OnlineShelfBackupContributor(
      service,
      OnlineCoverStore(createTempDirectory("restored-blank-covers").toFile()),
    ).restore(payload)
    assertEquals(expected = 1, actual = result.restored)

    val restored = slot<OnlineBook>()
    coVerify { service.restoreShelfEntry(capture(restored)) }
    assertEquals(expected = "", actual = restored.captured.cover)
    assertNull(restored.captured.coverUrl)
  }

  @Test
  fun `restoring a backup from an older build drops its file path`() = runTest {
    coEvery { service.restoreShelfEntry(any()) } returns Unit
    // written before covers were embedded: the path of another device only
    val payload = Json.parseToJsonElement(
      """[{"source":"A","bookId":"42","title":"T","cover":"file:/data/user/0/other/files/x.img"}]""",
    )

    val result = contributor.restore(payload)
    assertEquals(expected = 1, actual = result.restored)

    val restored = slot<OnlineBook>()
    coVerify { service.restoreShelfEntry(capture(restored)) }
    assertEquals(expected = "", actual = restored.captured.cover)
  }
}
