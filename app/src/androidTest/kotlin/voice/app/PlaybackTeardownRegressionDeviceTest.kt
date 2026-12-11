package voice.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.common.rootGraphAs
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.ChapterRepo
import voice.core.data.store.AutoRewindAmountStore
import voice.core.data.store.CurrentBookStore
import voice.core.featureflag.ExperimentalPlaybackPersistenceQualifier
import voice.core.featureflag.FeatureFlag
import voice.core.featureflag.FeatureFlagValue
import voice.core.playback.PlayerController
import voice.core.playback.session.MediaId
import voice.core.playback.session.PlaybackService
import voice.core.playback.session.toMediaIdOrNull
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class PlaybackTeardownRegressionDeviceTest {
  @Inject lateinit var player: PlayerController

  @Inject lateinit var contents: BookContentRepo

  @Inject lateinit var chapters: ChapterRepo
  @field:[Inject CurrentBookStore] lateinit var currentBook: DataStore<BookId?>
  @field:[Inject AutoRewindAmountStore] lateinit var autoRewind: DataStore<Int>
  @field:[Inject ExperimentalPlaybackPersistenceQualifier] lateinit var persistence: FeatureFlag<Boolean>

  private val context: Context get() = ApplicationProvider.getApplicationContext()
  private var controller: MediaController? = null
  private var destructionRequested = false
  private var previousRewind: Int? = null
  private var previousPersistence: FeatureFlagValue<Boolean>? = null

  @Before
  fun prepare(): Unit = runBlocking {
    PlaybackDeviceFixtures.assertIsolated(context)
    rootGraphAs<TestGraph>().inject(this@PlaybackTeardownRegressionDeviceTest)
    assertTrue(contents.javaClass.name.contains("BookContentRepoImpl"), "PB01 requires the production Room repository")
    previousRewind = autoRewind.data.first()
    previousPersistence = persistence.flow.first()
    val _ = autoRewind.updateData { 0 }
    persistence.overwrite(false)
    Log.i(TAG, "BEGIN pid=${android.os.Process.myPid()} elapsed=${SystemClock.elapsedRealtime()} repo=${contents.javaClass.name}")
  }

  @After
  fun cleanup() {
    // A blocked destruction must stay intact for the external validation-package watchdog.
    if (destructionRequested) return
    runBlocking {
      controller?.let { connected ->
        withContext(Dispatchers.Main.immediate) {
          if (connected.isConnected) {
            connected.pause()
            connected.clearMediaItems()
          }
          connected.release()
        }
      }
      previousRewind?.let { old -> val _ = autoRewind.updateData { old } }
      previousPersistence?.let { old ->
        if (old.isOverridden) persistence.overwrite(old.value) else persistence.clearOverwrite()
      }
    }
  }

  @Test
  fun pb01ActivePausedSessionFlushesOnActualServiceDestructionAndMainResumes(): Unit = runBlocking {
    val book = PlaybackDeviceFixtures.localBook(context, "pb01-active-${SystemClock.elapsedRealtime()}", chapters = 1)
    chapters.putAll(book.chapters)
    contents.put(book.content)
    withTimeout(20_000) {
      withContext(Dispatchers.Main.immediate) {
        player.playBook(book, autoPlay = true)
        controller = player.awaitConnect()
      }
    }
    val playing = awaitSnapshot { it.matches(book) && it.ready && it.playing && it.positionMs >= 5_000 }
    val started = withContext(Dispatchers.Main.immediate) {
      // Keep this instance started until both the controller release and stop request are sent.
      context.startService(Intent(context, PlaybackService::class.java))
    }
    assertEquals(PlaybackService::class.java.name, started?.className, "PB01 started production service prerequisite")
    withContext(Dispatchers.Main.immediate) { checkNotNull(controller).pause() }
    val paused = awaitSnapshot { it.matches(book) && it.ready && !it.playing && it.positionMs >= 5_000 }
    val _ = withTimeout(5_000) { currentBook.data.first { it == book.id } }

    val before = withTimeout(5_000) {
      var row = readCommitted(book.id)
      var stableSince = SystemClock.elapsedRealtime()
      while (true) {
        delay(50)
        val next = readCommitted(book.id)
        if (next != row) {
          row = next
          stableSince = SystemClock.elapsedRealtime()
        }
        if (row.chapterId == book.currentChapter.id.value && row.positionMs >= 5_000 &&
          SystemClock.elapsedRealtime() - stableSince >= 800
        ) {
          break
        }
      }
      row
    }
    assertEquals(before, readCommitted(book.id), "PB01 prerequisite: pause-related Room writes finished before destruction")
    val last = snapshot()
    assertTrue(last.matches(book) && last.ready && !last.playing, "PB01 destruction must retain the actual non-empty paused item: $last")
    Log.i(
      TAG,
      "PB01 ACTIVE_MEDIA playing=$playing paused=$paused beforeDestroy=$last committedBefore=$before elapsed=${SystemClock.elapsedRealtime()}",
    )

    // Restore the test overrides before intentionally risking a stalled Android Main.
    previousRewind?.let { old -> val _ = autoRewind.updateData { old } }
    previousPersistence?.let { old ->
      if (old.isOverridden) persistence.overwrite(old.value) else persistence.clearOverwrite()
    }
    val stopTime = SystemClock.elapsedRealtime()
    val heartbeat = CountDownLatch(1)
    val stopped = withContext(Dispatchers.Main.immediate) {
      checkNotNull(controller).release()
      destructionRequested = true
      context.stopService(Intent(context, PlaybackService::class.java))
    }
    assertTrue(stopped, "PB01 prerequisite: framework accepted stopping the production service after releasing the only test controller")
    Log.i(TAG, "PB01 STOP_ACCEPTED elapsed=$stopTime package=${context.packageName}")

    val committedAfter = withTimeout(5_000) {
      var row = readCommitted(book.id)
      while (row.lastPlayedAt == before.lastPlayedAt) {
        delay(25)
        row = readCommitted(book.id)
      }
      row
    }
    Log.i(TAG, "PB01 SQLITE_COMMIT_AFTER_STOP before=$before after=$committedAfter elapsed=${SystemClock.elapsedRealtime()}")
    assertEquals(book.currentChapter.id.value, committedAfter.chapterId)
    assertTrue(committedAfter.positionMs >= 5_000, "PB01 destruction persisted the active item")

    val _ = Handler(Looper.getMainLooper()).postDelayed({
      Log.i(TAG, "PB01 MAIN_AFTER_SQLITE_COMMIT elapsed=${SystemClock.elapsedRealtime()}")
      heartbeat.countDown()
    }, 50)
    val responsive = withContext(Dispatchers.IO) { heartbeat.await(2, TimeUnit.SECONDS) }
    val stack = Looper.getMainLooper().thread.stackTrace.joinToString("\n")
    val messages = StringBuilder()
    Looper.getMainLooper().dump({ line -> val _ = messages.appendLine(line) }, "PB01 ")
    Log.i(TAG, "PB01 MAIN_QUEUE_AFTER_SQLITE_COMMIT responsive=$responsive elapsed=${SystemClock.elapsedRealtime()}\n$messages")
    if (!responsive) {
      Log.e(TAG, "PB01 MAIN_STALLED_AFTER_SQLITE_COMMIT elapsed=${SystemClock.elapsedRealtime()}\n$stack")
      assertTrue(
        stack.contains("PlaybackService.onDestroy") && stack.contains("runBlocking"),
        "PB01 missing heartbeat is inconclusive without the actual service destruction/runBlocking stack: $stack",
      )
      assertTrue(
        messages.contains("kotlinx.coroutines"),
        "PB01 pending Main coroutine evidence is required after the independent SQLite commit: $messages",
      )
    }
    assertTrue(
      responsive,
      "PB01 SQLite committed the active item's destruction write, but Main did not resume; inspect the logged destruction stack and pending coroutine before classifying the failure",
    )
    assertTrue(!serviceRunning(), "PB01 a heartbeat before actual service destruction cannot pass the test")
    destructionRequested = false
    Log.i(TAG, "PB01 DESTROY_COMPLETED elapsed=${SystemClock.elapsedRealtime()} committed=$committedAfter")
  }

  private data class Snapshot(
    val mediaId: String?,
    val positionMs: Long,
    val ready: Boolean,
    val playing: Boolean,
  ) {
    fun matches(book: Book): Boolean = when (val media = mediaId?.toMediaIdOrNull()) {
      is MediaId.Chapter -> media.bookId == book.id && media.chapterId == book.currentChapter.id
      is MediaId.ChapterMark -> media.bookId == book.id && media.chapterId == book.currentChapter.id
      else -> false
    }
  }

  private suspend fun snapshot(): Snapshot = withContext(Dispatchers.Main.immediate) {
    val connected = checkNotNull(controller)
    Snapshot(
      connected.currentMediaItem?.mediaId,
      connected.currentPosition,
      connected.playbackState == Player.STATE_READY,
      connected.isPlaying,
    )
  }

  private suspend fun awaitSnapshot(condition: (Snapshot) -> Boolean): Snapshot = withTimeout(15_000) {
    var value = snapshot()
    while (!condition(value)) {
      delay(50)
      value = snapshot()
    }
    value
  }

  private data class CommittedRow(
    val chapterId: String,
    val positionMs: Long,
    val lastPlayedAt: String,
  )

  private suspend fun readCommitted(id: BookId): CommittedRow = withContext(Dispatchers.IO) {
    PlaybackDeviceFixtures.assertIsolated(context)
    // A separate read-only connection observes SQLite commits even if Room cannot resume on Main.
    SQLiteDatabase.openDatabase(context.getDatabasePath("autoBookDB").absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { database ->
      database.rawQuery(
        "SELECT currentChapter, positionInChapter, lastPlayedAt FROM content2 WHERE id = ?",
        arrayOf(id.value),
      ).use { cursor ->
        check(cursor.moveToFirst()) { "PB01 missing persisted fixture row for $id" }
        CommittedRow(cursor.getString(0), cursor.getLong(1), cursor.getString(2))
      }
    }
  }

  @Suppress("DEPRECATION")
  private fun serviceRunning(): Boolean {
    val manager = context.getSystemService(ActivityManager::class.java)
    return manager.getRunningServices(Int.MAX_VALUE).any { it.service.className == PlaybackService::class.java.name }
  }

  private companion object {
    const val TAG = "PBTeardownValidation"
  }
}
