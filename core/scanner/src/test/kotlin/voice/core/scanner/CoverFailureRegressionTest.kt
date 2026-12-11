package voice.core.scanner

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowContentResolver
import voice.core.common.PlaybackIoGate
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import voice.core.scanner.matroska.MatroskaCoverExtractor
import voice.core.webdav.testWebDavDataSourceFactory
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.time.Instant
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class CoverFailureRegressionTest {
  @get:Rule
  val temporaryFolder = TemporaryFolder()

  @Test
  fun SET03_outputIoFailureKeepsTheOldCoverAndItsMarkers() = runBlocking {
    environment { env ->
      val old = env.oldCover()
      env.installBook(old)
      val saver = CoverSaver(env.books, env.context)
      saver.markGeneratedCover(env.id)
      File(env.directory, "bookCovers").writeText("a real regular file blocks creation of the output directory")

      val outcome = runCatching { saver.save(env.id, bitmap(), fromUser = true) }

      assertTrue(old.exists(), "SET-03: failed output must not delete the existing cover")
      assertContentEquals(OLD_COVER, old.readBytes())
      assertEquals(old, env.books.get(env.id)!!.content.cover)
      assertFalse(saver.hasUserChosenCover(env.id))
      assertTrue(saver.hasGeneratedCover(env.id))
      assertTrue(outcome.isFailure, "the caller must receive the write failure")
    }
  }

  @Test
  fun SET03_failedDatabaseCommitKeepsOldCoverAndCleansStaging() = runBlocking {
    environment { env ->
      val old = env.oldCover()
      env.installBook(old)
      val failing = object : BookRepository by env.books {
        override suspend fun updateBook(
          id: BookId,
          update: (BookContent) -> BookContent,
        ) {
          throw IOException("injected database commit failure")
        }
      }
      val saver = CoverSaver(failing, env.context)
      val staged = saver.newBookCoverFile().apply { writeBytes(byteArrayOf(9, 8, 7)) }

      val outcome = runCatching { saver.setBookCover(staged, env.id) }

      assertTrue(outcome.isFailure)
      assertTrue(old.exists(), "SET-03: the database still points at the old cover")
      assertContentEquals(OLD_COVER, old.readBytes())
      assertEquals(old, env.books.get(env.id)!!.content.cover)
      assertFalse(staged.exists(), "failed publication must clean the newly staged file")
    }
  }

  @Test
  fun SET03_encoderReturningFalseCannotPublishAnEmptyCover() = runBlocking {
    environment { env ->
      val old = env.oldCover()
      env.installBook(old)
      val saver = CoverSaver(env.books, env.context)
      val failedBitmap = mockk<Bitmap> {
        every { width } returns 2
        every { height } returns 2
        every { compress(any(), any(), any()) } returns false
      }

      val outcome = runCatching { saver.save(env.id, failedBitmap, fromUser = true) }

      assertTrue(old.exists(), "SET-03: failed image encoding must retain the old image")
      assertEquals(old, env.books.get(env.id)!!.content.cover)
      assertFalse(saver.hasUserChosenCover(env.id))
      assertTrue(outcome.isFailure)
    }
  }

  @Test
  fun SCN12_transientEmbeddedCoverIoFailureIsRetriedWithoutChangingFileMetadata() = runBlocking {
    environment { env ->
      val sample = File(javaClass.classLoader!!.getResource("mka_with_cover.mka")!!.file)
      val provider = RecoveringCoverProvider(sample)
      provider.attachInfo(env.context, ProviderInfo().apply { authority = "scanner.cover.regression" })
      ShadowContentResolver.registerProviderInternal("scanner.cover.regression", provider)
      env.installBook(null, ChapterId("content://scanner.cover.regression/embedded.mka"), sample.length())
      val saver = CoverSaver(env.books, env.context)
      val scanner = CoverScanner(
        context = env.context,
        coverSaver = saver,
        coverExtractor = CoverExtractor(
          env.context,
          MatroskaCoverExtractor(env.context, testWebDavDataSourceFactory(ApplicationProvider.getApplicationContext())),
          testWebDavDataSourceFactory(ApplicationProvider.getApplicationContext()),
        ),
        coverGenerator = mockk { coEvery { create(any()) } returns bitmap() },
        playbackIoGate = PlaybackIoGate(),
        semaphore = Semaphore(4),
      )
      scanner.scan(listOf(env.books.get(env.id)!!))
      assertEquals(1, provider.openAttempts, "the first attempt must reach the real provider")
      provider.failOpen = false
      val before = env.books.get(env.id)!!

      scanner.scan(listOf(before))

      assertEquals(2, provider.openAttempts, "SCN-12: unchanged size/mtime must not suppress a retry after I/O failure")
      val after = env.books.get(env.id)!!
      assertEquals(before.chapters, after.chapters)
      assertTrue(after.content.cover!!.exists())
      assertFalse(saver.hasGeneratedCover(env.id), "the recovered embedded image must replace any placeholder")
      val expected = File(env.directory, "expected-cover.jpg")
      assertTrue(
        MatroskaCoverExtractor(
          env.context,
          testWebDavDataSourceFactory(ApplicationProvider.getApplicationContext()),
        ).extract(Uri.parse(sample.toURI().toString()), expected),
      )
      assertContentEquals(expected.readBytes(), after.content.cover!!.readBytes())
    }
  }

  @Test
  fun SET03_successfulSaveCommitsTheImageBeforeRemovingTheOldCover() = runBlocking {
    environment { env ->
      val old = env.oldCover()
      env.installBook(old)
      val saver = CoverSaver(env.books, env.context)
      saver.markGeneratedCover(env.id)

      saver.save(env.id, bitmap(), fromUser = true)

      val published = env.books.get(env.id)!!.content.cover!!
      assertTrue(published.isFile && published.length() > 0)
      assertTrue(android.graphics.BitmapFactory.decodeFile(published.path) != null)
      assertFalse(old.exists())
      assertTrue(saver.hasUserChosenCover(env.id))
      assertFalse(saver.hasGeneratedCover(env.id))
    }
  }

  @Test
  fun SCN12_legacyNoArtMarkerDoesNotSuppressRecoveredEmbeddedCover() = runBlocking {
    environment { env ->
      val sample = File(javaClass.classLoader!!.getResource("mka_with_cover.mka")!!.file)
      val provider = RecoveringCoverProvider(sample).apply { failOpen = false }
      provider.attachInfo(env.context, ProviderInfo().apply { authority = "scanner.cover.regression" })
      ShadowContentResolver.registerProviderInternal("scanner.cover.regression", provider)
      env.installBook(env.oldCover(), ChapterId("content://scanner.cover.regression/embedded.mka"), sample.length())
      val book = env.books.get(env.id)!!
      val legacyDigestInput = buildString {
        append(book.id.value)
        book.chapters.forEach { chapter ->
          append(chapter.id.value)
          append('|')
          append(chapter.fileLastModified)
          append('|')
          append(chapter.fileSize)
          append(';')
        }
      }
      val legacyDigest = java.security.MessageDigest.getInstance("SHA-1")
        .digest(legacyDigestInput.toByteArray()).joinToString("") { "%02x".format(it) }
      File(env.directory, "bookCoversNoArt").apply { mkdirs() }.resolve(legacyDigest).createNewFile()
      val saver = CoverSaver(env.books, env.context)
      saver.markGeneratedCover(env.id)
      val factory = testWebDavDataSourceFactory(ApplicationProvider.getApplicationContext())
      val scanner = CoverScanner(
        env.context,
        saver,
        CoverExtractor(env.context, MatroskaCoverExtractor(env.context, factory), factory),
        mockk(),
        PlaybackIoGate(),
        Semaphore(4),
      )

      scanner.scan(listOf(book))

      assertEquals(1, provider.openAttempts, "an old no-art marker must permit one fresh extraction")
      val after = env.books.get(env.id)!!
      assertEquals(book.chapters, after.chapters)
      assertFalse(saver.hasGeneratedCover(env.id))
      val expected = File(env.directory, "legacy-recovered-cover.jpg")
      assertTrue(MatroskaCoverExtractor(env.context, factory).extract(Uri.parse(sample.toURI().toString()), expected))
      assertContentEquals(expected.readBytes(), after.content.cover!!.readBytes())
    }
  }

  @Test
  fun SCN12_currentFormatNoArtMarkerDoesSuppressTheNextExtraction() = runBlocking {
    environment { env ->
      val sample = File(javaClass.classLoader!!.getResource("mka_with_cover.mka")!!.file)
      val provider = RecoveringCoverProvider(sample).apply { failOpen = false }
      provider.attachInfo(env.context, ProviderInfo().apply { authority = "scanner.cover.regression" })
      ShadowContentResolver.registerProviderInternal("scanner.cover.regression", provider)
      env.installBook(env.oldCover(), ChapterId("content://scanner.cover.regression/embedded.mka"), sample.length())
      val book = env.books.get(env.id)!!
      // The current marker format, built exactly like the production digest but from this test's own values,
      // so the control proves the scanner really reads its marker directory instead of never consulting it.
      val currentDigestInput = buildString {
        append("embedded-cover-v2|")
        append(book.id.value)
        book.chapters.forEach { chapter ->
          append(chapter.id.value)
          append('|')
          append(chapter.fileLastModified)
          append('|')
          append(chapter.fileSize)
          append(';')
        }
      }
      val currentDigest = java.security.MessageDigest.getInstance("SHA-1")
        .digest(currentDigestInput.toByteArray()).joinToString("") { "%02x".format(it) }
      File(env.directory, "bookCoversNoArt").apply { mkdirs() }.resolve(currentDigest).createNewFile()
      val saver = CoverSaver(env.books, env.context)
      // Mirrors the legacy case: a drawn cover is remembered through the generated marker, which is what lets
      // the scan reach the no-art marker check at all. Without it the scan returns before reading either marker.
      saver.markGeneratedCover(env.id)
      val factory = testWebDavDataSourceFactory(ApplicationProvider.getApplicationContext())
      val scanner = CoverScanner(
        env.context,
        saver,
        CoverExtractor(env.context, MatroskaCoverExtractor(env.context, factory), factory),
        mockk(),
        PlaybackIoGate(),
        Semaphore(4),
      )

      scanner.scan(listOf(book))

      assertEquals(0, provider.openAttempts, "a current-format no-art marker must suppress the extraction")
      val after = env.books.get(env.id)!!
      assertEquals(book.chapters, after.chapters)
      assertEquals(book.content.cover, after.content.cover, "the old cover must be kept when the marker suppresses")
    }
  }

  private suspend fun environment(block: suspend (Environment) -> Unit) {
    val appContext = ApplicationProvider.getApplicationContext<Context>()
    val directory = temporaryFolder.newFolder()
    val context = object : ContextWrapper(appContext) {
      override fun getFilesDir(): File = directory
    }
    val db = Room.inMemoryDatabaseBuilder(context, AppDb::class.java).allowMainThreadQueries().build()
    try {
      block(Environment(directory, context, db))
    } finally {
      db.close()
    }
  }

  private class Environment(
    val directory: File,
    val context: Context,
    db: AppDb,
  ) {
    val id = BookId("content://scanner.cover.regression/book")
    private val chapters = ChapterRepoImpl(db.chapterDao())
    private val contents = BookContentRepoImpl(db.bookContentDao())
    val books = BookRepositoryImpl(chapters, contents)

    fun oldCover(): File = File(directory, "old-cover.png").apply { writeBytes(OLD_COVER) }

    suspend fun installBook(
      cover: File?,
      chapterId: ChapterId = ChapterId("file:///scanner/chapter.mp3"),
      size: Long = 100L,
    ) {
      chapters.put(Chapter(chapterId, "Chapter", 1_000, Instant.EPOCH, size, emptyList()))
      contents.put(
        BookContent(
          id = id, playbackSpeed = 1F, skipSilence = false, isActive = true, lastPlayedAt = Instant.EPOCH,
          author = null, name = "Book", addedAt = Instant.EPOCH, chapters = listOf(chapterId), currentChapter = chapterId,
          positionInChapter = 0, cover = cover, gain = 0F, genre = null, narrator = null, series = null, part = null,
        ),
      )
    }
  }

  class RecoveringCoverProvider(private val sample: File) : ContentProvider() {
    var failOpen = true
    var openAttempts = 0
    override fun onCreate(): Boolean = true
    override fun openFile(
      uri: Uri,
      mode: String,
    ): ParcelFileDescriptor {
      openAttempts++
      if (failOpen) throw FileNotFoundException("injected transient embedded-cover I/O failure")
      return ParcelFileDescriptor.open(sample, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri): String = "audio/x-matroska"
    override fun query(
      uri: Uri,
      projection: Array<out String>?,
      selection: String?,
      selectionArgs: Array<out String>?,
      sortOrder: String?,
    ): Cursor? = null
    override fun insert(
      uri: Uri,
      values: ContentValues?,
    ): Uri? = throw UnsupportedOperationException()
    override fun delete(
      uri: Uri,
      selection: String?,
      selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException()
    override fun update(
      uri: Uri,
      values: ContentValues?,
      selection: String?,
      selectionArgs: Array<out String>?,
    ): Int = throw UnsupportedOperationException()
  }

  private fun bitmap(): Bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)

  companion object {
    private val OLD_COVER = byteArrayOf(1, 2, 3, 4, 5)
  }
}
