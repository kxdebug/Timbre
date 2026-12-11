package voice.app

import android.Manifest
import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.json.JSONObject
import voice.app.di.AppGraph
import voice.app.features.widget.BaseWidgetProvider
import voice.core.common.rootGraph
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.BookContentRepoImpl
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookRepositoryImpl
import voice.core.data.repo.ChapterRepoImpl
import voice.core.data.repo.internals.AppDb
import voice.core.online.OnlineBook
import voice.core.online.OnlineChapterStore
import voice.core.online.OnlinePlaybackCatalog
import voice.core.playback.notification.MainActivityIntentProvider
import voice.core.playback.playstate.PlayStateManager
import voice.features.widget.TriggerWidgetOnChange
import voice.features.widget.WidgetUpdater
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.lang.reflect.Field
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import voice.features.widget.R as WidgetR

/** Real Android host and production components; a temporary graph delegate isolates only widget injection. */
internal class WidgetDeviceFixtures(
  val application: Application,
  val caseName: String,
  private val compact: Boolean,
  private val initiallyPresent: Boolean = true,
) {
  init {
    assertIsolated(application)
  }

  val runId: String = UUID.randomUUID().toString()
  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val runDirectory = File(application.filesDir, "validation-evidence/widget/$caseName-$runId").apply { check(mkdirs()) }
  private val evidence = linkedMapOf<String, Any?>()
  private val events = CopyOnWriteArrayList<Map<String, Any?>>()
  private val fixtureScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val triggerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val previousGraph = rootGraph as AppGraph
  private var installedBridge: AppGraph? = null
  private val manager = AppWidgetManager.getInstance(application)
  private val hostId = 500_000 + (runId.hashCode().and(0x3fffffff) % 1_000_000)
  private val host = onMain { RecordingHost(application, hostId) }
  private var widgetId: Int? = null
  private var hostView: AppWidgetHostView? = null
  private var receiver: BaseWidgetProvider? = null

  @Volatile private var systemOptionsObservation: SystemOptionsObservation? = null
  val db: AppDb = Room.databaseBuilder(application, AppDb::class.java, "widget-regression-$runId.db").build()
  private val contentRepository = BookContentRepoImpl(db.bookContentDao())
  private val chapterRepository = ChapterRepoImpl(db.chapterDao())
  val repository = BookRepositoryImpl(chapterRepository, contentRepository)
  private val currentDiskStore = DataStoreFactory.create(
    serializer = object : Serializer<BookId?> {
      override val defaultValue: BookId? = null
      override suspend fun readFrom(input: InputStream): BookId? =
        input.readBytes().toString(Charsets.UTF_8).takeIf { it.isNotEmpty() }?.let(::BookId)
      override suspend fun writeTo(
        t: BookId?,
        output: OutputStream,
      ) {
        output.write(t?.value.orEmpty().toByteArray(Charsets.UTF_8))
      }
    },
    scope = fixtureScope,
    produceFile = { File(runDirectory, "current-book.txt") },
  )
  val current = ReadGateStore(currentDiskStore)
  private val onlineBooks = DataStoreFactory.create(
    serializer = object : Serializer<List<OnlineBook>> {
      override val defaultValue: List<OnlineBook> = emptyList()
      override suspend fun readFrom(input: InputStream): List<OnlineBook> =
        Json.decodeFromString(ListSerializer(OnlineBook.serializer()), input.readBytes().toString(Charsets.UTF_8))
      override suspend fun writeTo(
        t: List<OnlineBook>,
        output: OutputStream,
      ) {
        output.write(Json.encodeToString(ListSerializer(OnlineBook.serializer()), t).toByteArray(Charsets.UTF_8))
      }
    },
    scope = fixtureScope,
    produceFile = { File(runDirectory, "online-books.json") },
  )
  private val onlineChapters = OnlineChapterStore(File(runDirectory, "online-chapters"))
  val playState = PlayStateManager()
  val updater = WidgetUpdater(
    context = application,
    repo = repository,
    currentBookStore = current,
    onlineBooksStore = onlineBooks,
    onlineChapterStore = onlineChapters,
    onlinePlaybackCatalog = OnlinePlaybackCatalog(previousGraph.onlineSourceService, onlineBooks, onlineChapters),
    playStateManager = playState,
    mainActivityIntentProvider = object : MainActivityIntentProvider {
      override fun toCurrentBook(): PendingIntent = PendingIntent.getActivity(
        application,
        hostId,
        MainActivity.goToBookIntent(application),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
    },
  )
  lateinit var book: Book
    private set
  val observedPosition = MutableStateFlow<Long?>(null)
  val updates = Channel<HostUpdate>(Channel.UNLIMITED)
  private val sequence = AtomicInteger()

  @Volatile var latest: HostUpdate? = null
    private set

  suspend fun initialize() {
    book = seedBook()
    current.updateData { if (initiallyPresent) book.id else null }
    val bridge = object : AppGraph by previousGraph {
      override fun inject(target: BaseWidgetProvider) {
        target.widgetUpdater = updater
        observeSystemOptions(target)
      }
    }
    installedBridge = bridge
    rootGraph = bridge
    onMain { host.startListening() }
    val allocated = host.allocateAppWidgetId()
    widgetId = allocated
    val provider = ComponentName(application, BaseWidgetProvider::class.java)
    val bindOptions = options()
    val bound = try {
      instrumentation.uiAutomation.adoptShellPermissionIdentity(Manifest.permission.BIND_APPWIDGET)
      manager.bindAppWidgetIdIfAllowed(allocated, provider, bindOptions)
    } finally {
      instrumentation.uiAutomation.dropShellPermissionIdentity()
    }
    check(bound) {
      "Widget fixture not ready: validation AppWidgetHost binding denied. Lead may grantbind only for $PACKAGE."
    }
    val info = checkNotNull(manager.getAppWidgetInfo(allocated)) { "Bound widget has no provider info" }
    check(info.provider == provider) { "Widget fixture was bound to an unexpected provider" }
    onMain { hostView = host.createView(application, allocated, info) }
    manager.updateAppWidgetOptions(allocated, bindOptions)
    record(
      "environment",
      mapOf(
        "package" to application.packageName,
        "case" to caseName,
        "runId" to runId,
        "database" to db.openHelper.databaseName,
        "hostId" to hostId,
        "widgetId" to allocated,
        "compact" to compact,
        "provider" to provider.flattenToString(),
        "level" to "controlled device component integration with a real AppWidgetHost; not cold-process reclamation",
        "graphIntervention" to
          "temporary AppGraph delegate overrides only BaseWidgetProvider injection with the real isolated WidgetUpdater",
      ),
    )
    fixtureScope.launch {
      repository.flow(book.id).onEach { observedPosition.value = it?.content?.positionInChapter }.collect {}
    }
    val _ = renderFresh()
  }

  suspend fun startTrigger() {
    val firstBookConsumed = CompletableDeferred<Unit>()
    val observedRepository = object : BookRepository by repository {
      override fun flow(id: BookId): Flow<Book?> = repository.flow(id).onEach { currentBook ->
        if (currentBook?.id == book.id) firstBookConsumed.complete(Unit)
      }
    }
    TriggerWidgetOnChange(current, observedRepository, playState, updater, triggerScope).onAppStart(application)
    withTimeout(10_000L) { firstBookConsumed.await() }
  }

  suspend fun awaitQuiescentUpdates() {
    withTimeout(10_000L) {
      while (withTimeoutOrNull(300L) { updates.receive() } != null) {
        // Wait for host events to become quiet, including queued initial renders.
      }
    }
    check(latest != null) { "The real widget host has not received an initial update" }
  }

  suspend fun renderFresh(): HostUpdate {
    val after = sequence.get()
    updater.update()
    val expected = currentDiskStore.data.first()
    return awaitUpdate(after) {
      it.snapshot.title ==
        if (expected == null) application.getString(voice.core.strings.R.string.widget_empty_title) else book.content.name
    }
  }

  suspend fun awaitUpdate(
    after: Int,
    predicate: (HostUpdate) -> Boolean,
  ): HostUpdate = withTimeout(10_000L) {
    var update = updates.receive()
    while (update.sequence <= after || !predicate(update)) update = updates.receive()
    update
  }

  suspend fun awaitProgress(
    after: Int,
    expected: Int,
  ): HostUpdate = awaitUpdate(after) {
    it.snapshot.title == book.content.name && it.snapshot.progress == expected
  }

  suspend fun pausedSeek(positionMs: Long) {
    check(playState.playState == PlayStateManager.PlayState.Paused)
    repository.updatePlaybackPosition(book.id, book.content.currentChapter, positionMs, persist = true)
    withTimeout(10_000L) { observedPosition.first { it == positionMs } }
    val disk = db.bookContentDao().all().single { it.id == book.id }
    check(disk.positionInChapter == positionMs)
    record(
      "persistedSeek",
      mapOf(
        "bookId" to disk.id.value,
        "chapter" to disk.currentChapter.value,
        "positionMs" to disk.positionInChapter,
        "repositoryFlowMs" to observedPosition.value,
        "playState" to playState.playState.name,
      ),
    )
  }

  fun reapply(
    absent: RemoteViews,
    present: RemoteViews,
  ): Snapshot = onMain {
    check(absent.layoutId == present.layoutId)
    val reused = absent.apply(application, FrameLayout(application))
    val before = snapshot(reused)
    check(controls().all { before.visibility[it] == View.GONE }) { "Absent RemoteViews must hide the tested controls before reapply" }
    present.reapply(application, reused)
    snapshot(reused).also { after ->
      record("reapply", mapOf("sameView" to true, "layoutId" to absent.layoutId, "before" to before.asMap(), "after" to after.asMap()))
    }
  }

  fun registerReceiver(optionsChanged: Boolean) {
    check(!optionsChanged) { "Widget fixture not ready: options changes must use the real AppWidgetManager system path" }
    check(receiver == null)
    val instance = BaseWidgetProvider()
    val _ = onMain {
      ContextCompat.registerReceiver(
        application,
        instance,
        IntentFilter(if (optionsChanged) AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED else AppWidgetManager.ACTION_APPWIDGET_UPDATE),
        ContextCompat.RECEIVER_NOT_EXPORTED,
      )
    }
    receiver = instance
  }

  fun sendOrderedUpdate(optionsChanged: Boolean): CompletableDeferred<BroadcastCompletion> {
    check(!optionsChanged) { "Widget fixture not ready: options changes must use the real AppWidgetManager system path" }
    check(receiver != null)
    val completion = CompletableDeferred<BroadcastCompletion>()
    val intent = Intent(if (optionsChanged) AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED else AppWidgetManager.ACTION_APPWIDGET_UPDATE)
      .setPackage(PACKAGE)
      .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY)
    if (optionsChanged) {
      intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, checkNotNull(widgetId))
      intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS, options())
    } else {
      intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(checkNotNull(widgetId)))
    }
    application.sendOrderedBroadcast(
      intent,
      null,
      object : BroadcastReceiver() {
        override fun onReceive(
          context: Context,
          intent: Intent,
        ) {
          val result = BroadcastCompletion(SystemClock.elapsedRealtime(), sequence.get(), current.blockedReaders.get())
          events +=
            mapOf(
              "event" to "ordered-broadcast-completed",
              "atMs" to result.atMs,
              "submissionsObserved" to result.submissionsObserved,
              "blockedReaders" to result.blockedReaders,
            )
          completion.complete(result)
        }
      },
      Handler(Looper.getMainLooper()),
      0,
      null,
      null,
    )
    return completion
  }

  suspend fun changeSystemOptions(): SystemOptionsBroadcast {
    val observation = try {
      check(systemOptionsObservation == null) { "A system options observation is already active" }
      SystemOptionsObservation(checkNotNull(widgetId), "$runId-options")
    } catch (failure: Exception) {
      throw IllegalStateException("Widget fixture not ready: system options reflection preflight failed", failure)
    }
    systemOptionsObservation = observation
    try {
      val changed = Bundle(manager.getAppWidgetOptions(observation.widgetId)).apply {
        putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) + 1)
        putString(SYSTEM_OPTIONS_TOKEN, observation.token)
      }
      events +=
        mapOf(
          "event" to "system-options-requested",
          "atMs" to SystemClock.elapsedRealtime(),
          "widgetId" to observation.widgetId,
          "token" to observation.token,
        )
      manager.updateAppWidgetOptions(observation.widgetId, changed)
      check(manager.getAppWidgetOptions(observation.widgetId).getString(SYSTEM_OPTIONS_TOKEN) == observation.token) {
        "The framework did not retain the requested options token"
      }
    } catch (failure: Exception) {
      throw IllegalStateException("Widget fixture not ready: real AppWidgetManager options update failed", failure)
    }
    return withTimeoutOrNull(10_000L) { observation.returned.await() }
      ?: error("Widget fixture not ready: no matching system options broadcast returned from the manifest provider")
  }

  private fun observeSystemOptions(target: BaseWidgetProvider) {
    val observation = systemOptionsObservation ?: return
    try {
      val intent = observation.currentIntent.invoke(null) as? Intent
        ?: error("The framework has no current broadcast Intent")
      if (intent.action != AppWidgetManager.ACTION_APPWIDGET_OPTIONS_CHANGED ||
        intent.component != ComponentName(application, BaseWidgetProvider::class.java) ||
        intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1) != observation.widgetId ||
        intent.getBundleExtra(AppWidgetManager.EXTRA_APPWIDGET_OPTIONS)?.getString(SYSTEM_OPTIONS_TOKEN) != observation.token
      ) {
        return
      }
      val pending = observation.pendingResult.get(target) as? BroadcastReceiver.PendingResult
        ?: error("The system-created receiver has no framework PendingResult")
      check(observation.resultType.getInt(pending) == 0) { "The options broadcast is not a manifest component delivery" }
      val _ = synchronized(pending) { observation.finished.getBoolean(pending) }
      events +=
        mapOf(
          "event" to "system-options-delivered",
          "atMs" to SystemClock.elapsedRealtime(),
          "widgetId" to observation.widgetId,
          "token" to observation.token,
          "component" to intent.component?.flattenToString(),
        )
      // This task runs after ActivityThread returns from the real onReceive.
      check(
        Handler(Looper.getMainLooper()).post {
          try {
            val returned = SystemOptionsBroadcast(
              token = observation.token,
              widgetId = observation.widgetId,
              returnedAtMs = SystemClock.elapsedRealtime(),
              wentAsync = observation.pendingResult.get(target) == null,
              pendingResult = pending,
              finishedField = observation.finished,
            )
            events +=
              mapOf(
                "event" to "system-options-returned",
                "atMs" to returned.returnedAtMs,
                "wentAsync" to returned.wentAsync,
                "finished" to returned.isFinished(),
              )
            val _ = observation.returned.complete(returned)
          } catch (failure: Exception) {
            val _ = observation.returned.completeExceptionally(
              IllegalStateException("Widget fixture not ready: system options return observation failed", failure),
            )
          }
        },
      ) { "The main thread rejected the receiver return observation" }
    } catch (failure: Exception) {
      val _ = observation.returned.completeExceptionally(
        IllegalStateException("Widget fixture not ready: system options delivery observation failed", failure),
      )
    }
  }

  suspend fun awaitSystemOptionsFinished(
    broadcast: SystemOptionsBroadcast,
    timeoutMs: Long = 10_000L,
  ): BroadcastCompletion? = withTimeoutOrNull(timeoutMs) {
    while (!broadcast.isFinished()) delay(10L)
    BroadcastCompletion(SystemClock.elapsedRealtime(), sequence.get(), current.blockedReaders.get()).also { completion ->
      events +=
        mapOf(
          "event" to "system-options-finished-observed",
          "atMs" to completion.atMs,
          "token" to broadcast.token,
          "submissionsObserved" to completion.submissionsObserved,
          "blockedReaders" to completion.blockedReaders,
        )
    }
  }

  private class SystemOptionsObservation(
    val widgetId: Int,
    val token: String,
  ) {
    val currentIntent = Class.forName("android.app.ActivityThread").getDeclaredMethod("getIntentBeingBroadcast").apply {
      isAccessible = true
    }
    val pendingResult = BroadcastReceiver::class.java.getDeclaredField("mPendingResult").apply { isAccessible = true }
    val finished = BroadcastReceiver.PendingResult::class.java.getDeclaredField("mFinished").apply { isAccessible = true }
    val resultType = BroadcastReceiver.PendingResult::class.java.getDeclaredField("mType").apply { isAccessible = true }
    val returned = CompletableDeferred<SystemOptionsBroadcast>()
  }

  class SystemOptionsBroadcast(
    val token: String,
    val widgetId: Int,
    val returnedAtMs: Long,
    val wentAsync: Boolean,
    private val pendingResult: BroadcastReceiver.PendingResult,
    private val finishedField: Field,
  ) {
    fun isFinished(): Boolean = try {
      synchronized(pendingResult) { finishedField.getBoolean(pendingResult) }
    } catch (failure: Exception) {
      throw IllegalStateException("Widget fixture not ready: framework PendingResult completion is unreadable", failure)
    }
  }

  fun controls(): List<String> =
    if (compact) listOf("playPause", "progress") else listOf("playPause", "progress", "elapsed", "total", "rewind", "fastForward")

  @Synchronized
  fun record(
    key: String,
    value: Any?,
  ) {
    evidence[key] = value
    evidence["events"] = events.toList()
    File(runDirectory, "evidence.json").writeText(JSONObject(evidence).toString(2), Charsets.UTF_8)
    Log.i("WidgetRegression", "$caseName $key=$value evidence=${File(runDirectory, "evidence.json").absolutePath}")
  }

  suspend fun close() {
    current.release()
    try {
      triggerScope.coroutineContext[Job]?.cancelAndJoin()
      if (hostView != null) awaitQuiescentUpdates()
      receiver?.let { instance -> onMain { application.unregisterReceiver(instance) } }
      receiver = null
      val _ = onMain {
        host.stopListening()
        widgetId?.let { host.deleteAppWidgetId(it) }
      }
    } finally {
      systemOptionsObservation = null
      if (rootGraph === installedBridge) rootGraph = previousGraph
      fixtureScope.coroutineContext[Job]?.cancelAndJoin()
      db.close()
      // Keep only this case's evidence and UUID database for lead to collect.
    }
  }

  private suspend fun seedBook(): Book {
    val bookDirectory = File(runDirectory, "book").apply { check(mkdirs()) }
    val chapters = (0..1).map { index ->
      val audio = File(bookDirectory, "chapter-$index.wav").apply { writeBytes(byteArrayOf()) }
      Chapter(ChapterId(android.net.Uri.fromFile(audio)), "Widget chapter $index", 600_000L, Instant.EPOCH, 0L, emptyList())
        .also { chapterRepository.put(it) }
    }
    val content = BookContent(
      id = BookId(android.net.Uri.fromFile(bookDirectory)),
      playbackSpeed = 1f,
      skipSilence = false,
      isActive = true,
      lastPlayedAt = Instant.EPOCH,
      author = "Widget validation",
      name = "Widget $runId",
      addedAt = Instant.EPOCH,
      chapters = chapters.map { it.id },
      currentChapter = chapters.first().id,
      positionInChapter = 60_000L,
      cover = null,
      gain = 0f,
      genre = null,
      narrator = null,
      series = null,
      part = null,
    )
    contentRepository.put(content, persist = true)
    return checkNotNull(repository.get(content.id))
  }

  private fun options() = Bundle().apply {
    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 350)
    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, if (compact) 48 else 110)
    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, if (compact) 48 else 140)
  }

  private inner class RecordingHost(
    context: Context,
    id: Int,
  ) : AppWidgetHost(context, id) {
    override fun onCreateView(
      context: Context,
      appWidgetId: Int,
      appWidget: AppWidgetProviderInfo,
    ): AppWidgetHostView = object : AppWidgetHostView(context) {
      override fun updateAppWidget(remoteViews: RemoteViews?) {
        super.updateAppWidget(remoteViews)
        if (remoteViews != null) {
          @Suppress("DEPRECATION")
          val copied = remoteViews.clone()
          // Also apply the exact transported RemoteViews so the recorded values
          // come from framework view actions, independently of async host inflate.
          val rendered = snapshot(copied.apply(application, FrameLayout(application)))
          val update = HostUpdate(sequence.incrementAndGet(), SystemClock.elapsedRealtime(), copied, rendered)
          latest = update
          events += mapOf("event" to "host-update", "atMs" to update.atMs, "sequence" to update.sequence, "snapshot" to rendered.asMap())
          val _ = updates.trySend(update)
        }
      }
    }
  }

  private fun snapshot(view: View): Snapshot {
    val names = linkedMapOf(
      "playPause" to WidgetR.id.playPause,
      "progress" to WidgetR.id.progress,
      "elapsed" to WidgetR.id.elapsed,
      "total" to WidgetR.id.total,
      "rewind" to WidgetR.id.rewind,
      "fastForward" to WidgetR.id.fastForward,
    )
    return Snapshot(
      title = view.findViewById<TextView>(WidgetR.id.title).text.toString(),
      progress = view.findViewById<ProgressBar>(WidgetR.id.progress).progress,
      elapsed = view.findViewById<TextView>(WidgetR.id.elapsed)?.text?.toString(),
      visibility = names.mapValues { (_, id) -> view.findViewById<View>(id)?.visibility },
    )
  }

  private fun <T> onMain(block: () -> T): T {
    if (Looper.myLooper() == Looper.getMainLooper()) return block()
    var result: Result<T>? = null
    instrumentation.runOnMainSync { result = runCatching(block) }
    return checkNotNull(result).getOrThrow()
  }

  class ReadGateStore<T>(private val delegate: DataStore<T>) : DataStore<T> {
    @Volatile private var gate: CompletableDeferred<Unit>? = null

    @Volatile var entered = CompletableDeferred<Unit>()
      private set
    val blockedReaders = AtomicInteger()

    override val data: Flow<T> = flow {
      gate?.takeIf { !it.isCompleted }?.let { waiting ->
        val _ = blockedReaders.incrementAndGet()
        try {
          entered.complete(Unit)
          waiting.await()
        } finally {
          val _ = blockedReaders.decrementAndGet()
        }
      }
      emitAll(delegate.data)
    }

    override suspend fun updateData(transform: suspend (t: T) -> T): T = delegate.updateData(transform)

    fun holdReads() {
      entered = CompletableDeferred()
      gate = CompletableDeferred()
    }

    fun release() {
      gate?.complete(Unit)
    }
  }

  data class Snapshot(
    val title: String,
    val progress: Int,
    val elapsed: String?,
    val visibility: Map<String, Int?>,
  ) {
    fun asMap(): Map<String, Any?> = mapOf("title" to title, "progress" to progress, "elapsed" to elapsed, "visibility" to visibility)
  }

  data class HostUpdate(
    val sequence: Int,
    val atMs: Long,
    val remoteViews: RemoteViews,
    val snapshot: Snapshot,
  )
  data class BroadcastCompletion(
    val atMs: Long,
    val submissionsObserved: Int,
    val blockedReaders: Int,
  )

  companion object {
    private const val SYSTEM_OPTIONS_TOKEN = "voice.widget.validation.optionsToken"
    const val PACKAGE = "app.timbre.audiobook.validation"
    fun assertIsolated(context: Context) {
      check(context.packageName == PACKAGE) { "Widget regressions require $PACKAGE; actual=${context.packageName}" }
    }
  }
}
