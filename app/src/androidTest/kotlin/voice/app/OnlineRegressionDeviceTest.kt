package voice.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.runner.RunWith
import voice.core.data.ChapterId
import voice.core.data.backup.BackupBookSelection
import voice.core.online.OnlineCacheStopReason
import voice.core.online.OnlineChapter
import voice.core.online.OnlineHlsStreams
import voice.core.online.OnlineUri
import voice.core.online.ResolvedStream
import voice.core.online.ResumeOnlineCachingOnAppStart
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Runs real online components with Android files and loopback sockets; no claim of UI end-to-end coverage. */
@RunWith(AndroidJUnit4::class)
class OnlineRegressionDeviceTest {
  @Before
  fun isolatedPackageOnly() {
    val _ = requireOnlineValidationPackage()
  }

  @Test
  fun ol01ManualDownloadDoesNotSendBearerToAUserInfoLookalike(): Unit = runBlocking {
    OnlineDeviceHttpServer { OnlineDeviceResponse() }.use { server ->
      OnlineDeviceFixture("OL-01-downloader-userinfo").use { fixture ->
        fixture.seed()
        fixture.base.updateData { "http://fm.invalid" }
        fixture.token.updateData { "synthetic-online-download-bearer" }
        val target = server.url().replace("http://", "http://fm.invalid@")
        fixture.backend.audioHandler = { ResolvedStream(target) }
        fixture.manager.cacheUpcoming(fixture.bookId(), 1)
        val request = assertNotNull(server.requests.poll(5, TimeUnit.SECONDS), "The actual downloader must reach the loopback server")
        val completed = withTimeout(5_000) {
          fixture.manager.states.first { it[fixture.bookId().value]?.downloading == false }.getValue(fixture.bookId().value)
        }
        assertEquals(OnlineCacheStopReason.COMPLETED, completed.stopReason)
        assertEquals(1, completed.done)
        assertTrue(fixture.cache.fileFor(fixture.ref("c1")).isFile)
        fixture.note(
          "target=$target requestAuthorization=${request.headers["authorization"]} stored=true; manual manager/downloader device component",
        )
        assertNull(request.headers["authorization"], "OL-01: userinfo must not authorize a download to another host")
      }
    }
  }

  @Test
  fun ol01SameOriginManualDownloadRetainsBearer(): Unit = runBlocking {
    OnlineDeviceHttpServer { OnlineDeviceResponse() }.use { server ->
      OnlineDeviceFixture("OL-01-downloader-same-origin").use { fixture ->
        fixture.seed()
        fixture.base.updateData { server.url("/api/") }
        fixture.token.updateData { "synthetic-online-download-bearer" }
        fixture.backend.audioHandler = { ResolvedStream(server.url()) }
        fixture.manager.cacheUpcoming(fixture.bookId(), 1)
        val request = assertNotNull(server.requests.poll(5, TimeUnit.SECONDS))
        val completed = withTimeout(5_000) {
          fixture.manager.states.first { it[fixture.bookId().value]?.downloading == false }.getValue(fixture.bookId().value)
        }
        assertEquals(OnlineCacheStopReason.COMPLETED, completed.stopReason)
        assertEquals(1, completed.done)
        fixture.note(
          "sameOrigin=true requestAuthorization=${request.headers["authorization"]} stored=${fixture.cache.fileFor(
            fixture.ref("c1"),
          ).isFile}",
        )
        assertEquals("Bearer synthetic-online-download-bearer", request.headers["authorization"])
      }
    }
  }

  @Test
  fun ol04RefreshKeepsThePositionCommittedDuringSourceLoading(): Unit = runBlocking {
    OnlineDeviceFixture("OL-04-retain").use { fixture ->
      fixture.seed(current = "c2", position = 42_000)
      val started = CompletableDeferred<Unit>()
      val release = CompletableDeferred<Unit>()
      fixture.backend.chapterHandler = {
        started.complete(Unit)
        release.await()
        onlineDeviceChapters() + OnlineChapter("c4", "New chapter", 60, 4)
      }
      val refreshing = async { fixture.catalog.refreshChapters(fixture.bookId()) }
      withTimeout(5_000) { started.await() }
      fixture.catalog.updatePosition(fixture.bookId(), ChapterId(OnlineUri.build(ONLINE_DEVICE_SOURCE, "book", "c3")), 9_000)
      awaitOnlineDevicePosition(fixture.catalog, "$ONLINE_DEVICE_SOURCE::book", "c3", 9_000)
      release.complete(Unit)
      val _ = refreshing.await()
      val actual = fixture.books.data.first().single()
      fixture.note("expected=c3/9000 actual=${actual.currentChapterId}/${actual.positionMs}")
      assertEquals("c3", actual.currentChapterId)
      assertEquals(9_000L, actual.positionMs)
    }
  }

  @Test
  fun ol04RemovingTheOldChapterDoesNotClearTheNewSurvivingPosition(): Unit = runBlocking {
    OnlineDeviceFixture("OL-04-remove-old").use { fixture ->
      fixture.seed(current = "c2", position = 42_000)
      val started = CompletableDeferred<Unit>()
      val release = CompletableDeferred<Unit>()
      fixture.backend.chapterHandler = {
        started.complete(Unit)
        release.await()
        onlineDeviceChapters().filterNot { it.id == "c2" }
      }
      val refreshing = async { fixture.catalog.refreshChapters(fixture.bookId()) }
      withTimeout(5_000) { started.await() }
      fixture.catalog.updatePosition(fixture.bookId(), ChapterId(OnlineUri.build(ONLINE_DEVICE_SOURCE, "book", "c3")), 9_000)
      awaitOnlineDevicePosition(fixture.catalog, "$ONLINE_DEVICE_SOURCE::book", "c3", 9_000)
      release.complete(Unit)
      val _ = refreshing.await()
      val content = assertNotNull(fixture.catalog.content(fixture.bookId()))
      fixture.note("expected=c3/9000 content=${content.currentChapter.value}/${content.positionInChapter}")
      assertEquals("c3", OnlineUri.parse(content.currentChapter.value)?.chapterId)
      assertEquals(9_000L, content.positionInChapter)
    }
  }

  @Test
  fun ol05RestoredPositionOverridesTheExistingSession(): Unit = runBlocking {
    OnlineDeviceFixture("OL-05").use { fixture ->
      fixture.seed()
      fixture.catalog.updatePosition(fixture.bookId(), ChapterId(OnlineUri.build(ONLINE_DEVICE_SOURCE, "book", "c3")), 90_000)
      awaitOnlineDevicePosition(fixture.catalog, "$ONLINE_DEVICE_SOURCE::book", "c3", 90_000)
      val payload = Json.parseToJsonElement(
        """[{"source":"$ONLINE_DEVICE_SOURCE","bookId":"book","title":"Restored","currentChapterId":"c1","positionInChapter":10000}]""",
      )
      val restored = fixture.contributor.restore(payload, BackupBookSelection.All)
      assertEquals(1, restored.restored)
      val persisted = fixture.books.data.first().single()
      assertEquals("c1", persisted.currentChapterId)
      assertEquals(10_000L, persisted.positionMs)
      val content = assertNotNull(fixture.catalog.content(fixture.bookId()))
      fixture.note(
        "persisted=${persisted.currentChapterId}/${persisted.positionMs} sameCatalog=${content.currentChapter.value}/${content.positionInChapter}",
      )
      assertEquals("c1", OnlineUri.parse(content.currentChapter.value)?.chapterId)
      assertEquals(10_000L, content.positionInChapter)
    }
  }

  @Test
  fun ol06InitializerStartsAnExtensionCacheWithTheServerDisabled(): Unit = runBlocking {
    OnlineDeviceHttpServer { OnlineDeviceResponse() }.use { server ->
      OnlineDeviceFixture("OL-06").use { fixture ->
        fixture.seed()
        fixture.backend.audioHandler = { ResolvedStream(server.url()) }
        fixture.jobs.updateData { listOf(voice.core.online.OnlineCacheJob(fixture.bookId().value, 1)) }
        assertFalse(fixture.enabled.data.first())
        assertTrue(fixture.service.isConfigured())
        val initializer = ResumeOnlineCachingOnAppStart(fixture.manager, fixture.enabled, fixture.dispatchers)

        initializer.onAppStart(fixture.application)
        val started = withTimeoutOrNull(2_000) {
          fixture.manager.states.first { it.containsKey(fixture.bookId().value) }
          true
        } ?: false
        fixture.note("enabled=false extensionConfigured=true cacheStarted=$started requests=${server.requests.size}")
        assertTrue(started, "OL-06: app-start skipped the persisted extension task")
      }
    }
  }

  @Test
  fun ol07SearchRemovalDoesNotLeaveTheCachedAudio(): Unit = runBlocking {
    OnlineDeviceFixture("OL-07").use { fixture ->
      fixture.seed()
      val audio = fixture.putAudio(fixture.ref("c1"))
      fixture.service.removeFromShelf("$ONLINE_DEVICE_SOURCE::book")
      assertNull(fixture.service.shelfBook("$ONLINE_DEVICE_SOURCE::book"))
      fixture.note("shelfRemoved=true cachedFileSurvived=${audio.isFile}")
      assertFalse(audio.exists(), "OL-07: the search removal service left its cached chapter")
    }
  }

  @Test
  fun ol07SearchRemovalCancelsAnExistingMeteredCacheRequest(): Unit = runBlocking {
    OnlineDeviceFixture("OL-07-active").use { fixture ->
      fixture.seed()
      fixture.metered = true
      fixture.manager.cacheUpcoming(fixture.bookId(), 1)
      val confirmation = withTimeout(5_000) { fixture.manager.meteredConfirmation.first { it != null } }
      assertEquals(fixture.bookId().value, confirmation?.bookUri)
      withTimeout(5_000) { fixture.jobs.data.first { jobs -> jobs.any { it.bookUri == fixture.bookId().value } } }
      fixture.service.removeFromShelf("$ONLINE_DEVICE_SOURCE::book")
      assertNull(fixture.service.shelfBook("$ONLINE_DEVICE_SOURCE::book"))
      val active = fixture.manager.states.value[fixture.bookId().value]
      val pending = fixture.jobs.data.first()
      fixture.note("shelfRemoved=true activeAfterRemoval=$active pendingJobs=$pending; metered confirmation, no blocked socket")
      assertNull(active, "OL-07: the search removal left its active caching request and metered prompt")
      assertTrue(pending.none { it.bookUri == fixture.bookId().value })
    }
  }

  @Test
  fun ol08ManualCachingProtectsAPreviouslyPrefetchedChapter(): Unit = runBlocking {
    OnlineDeviceHttpServer { OnlineDeviceResponse() }.use { server ->
      OnlineDeviceFixture("OL-08").use { fixture ->
        fixture.seed(current = "c2")
        fixture.backend.audioHandler = { ResolvedStream(server.url()) }
        val prefetched = fixture.prefetcher.prefetchNext(fixture.ref("c1"), 1)
        assertEquals(1, prefetched.stored)
        val audio = fixture.cache.fileFor(fixture.ref("c2"))
        assertTrue(audio.isFile)
        fixture.manager.cacheUpcoming(fixture.bookId(), 1)
        val completed = withTimeout(5_000) {
          fixture.manager.states.first { it[fixture.bookId().value]?.downloading == false }.getValue(fixture.bookId().value)
        }
        assertEquals(OnlineCacheStopReason.COMPLETED, completed.stopReason)
        val _ = fixture.manager.clearAutoCached(fixture.bookId())
        fixture.note("manualCompleted=true afterClearAutoFileSurvived=${audio.isFile}")
        assertTrue(audio.isFile, "OL-08: auto cleanup deleted the manually retained chapter")
      }
    }
  }

  @Test
  fun ol09AnExistingChainStopsWhenItsNetworkBecomesMetered(): Unit = runBlocking {
    OnlineDeviceHttpServer { OnlineDeviceResponse() }.use { server ->
      OnlineDeviceFixture("OL-09-metered").use { fixture ->
        fixture.seed()
        fixture.settings.updateData { it.copy(chapterCount = 2, intervalSeconds = 1, wifiOnly = true) }
        fixture.backend.audioHandler = { ResolvedStream(server.url("/${it.chapterId}")) }
        val chain = async(Dispatchers.IO) { fixture.prefetcher.prefetchNext(fixture.ref("c1"), 2) }
        withTimeout(5_000) { fixture.prefetcher.autoCachedBytes().first { it > 0L } }
        fixture.metered = true
        val result = withTimeout(5_000) { chain.await() }
        fixture.note(
          "meteredCheckerChanged=true stored=${result.stored} sourceCalls=${fixture.backend.audioCalls.get()} requests=${server.requests.size}; injected checker, not Android network switching",
        )
        assertEquals(1, result.stored)
        assertEquals(1, fixture.backend.audioCalls.get())
      }
    }
  }

  @Test
  fun ol09AnExistingChainStopsWhenPrefetchIsDisabled(): Unit = runBlocking {
    OnlineDeviceHttpServer { OnlineDeviceResponse() }.use { server ->
      OnlineDeviceFixture("OL-09-disable").use { fixture ->
        fixture.seed()
        fixture.settings.updateData { it.copy(chapterCount = 2, intervalSeconds = 1) }
        fixture.backend.audioHandler = { ResolvedStream(server.url("/${it.chapterId}")) }
        val chain = async(Dispatchers.IO) { fixture.prefetcher.prefetchNext(fixture.ref("c1"), 2) }
        withTimeout(5_000) { fixture.prefetcher.autoCachedBytes().first { it > 0L } }
        fixture.settings.updateData { it.copy(enabled = false) }
        val result = withTimeout(5_000) { chain.await() }
        fixture.note(
          "enabledChanged=false stored=${result.stored} sourceCalls=${fixture.backend.audioCalls.get()} requests=${server.requests.size}",
        )
        assertEquals(1, result.stored)
        assertEquals(1, fixture.backend.audioCalls.get())
      }
    }
  }

  @Test
  fun ol10SecondHlsSessionKeepsItsCrossDomainHeaders() {
    val _ = requireOnlineValidationPackage()
    OnlineHlsStreams.clear()
    try {
      val a = mapOf("Cookie" to "test=A", "Referer" to "https://source-a.example/")
      val b = mapOf("Cookie" to "test=B", "Referer" to "https://source-b.example/")
      OnlineHlsStreams.remember(OnlineUri.build("A", "a", "c"), ResolvedStream("https://playlist-a.example.com/index.m3u8", a))
      assertEquals(a, OnlineHlsStreams.headersFor("https://segment-a.example.net/seg.ts"))
      OnlineHlsStreams.remember(OnlineUri.build("B", "b", "c"), ResolvedStream("https://playlist-b.example.org/index.m3u8", b))
      val actual = OnlineHlsStreams.headersFor("https://segment-b.example.edu/seg.ts")
      android.util.Log.i(ONLINE_DEVICE_TAG, "OL-10: second session headers=$actual; registry component only, no Media3/CDN UI claim")
      assertEquals(b, actual)
    } finally {
      OnlineHlsStreams.clear()
    }
  }

  @Test
  fun ol11CancellingHeaderWaitReleasesTheManualDownloadSlot(): Unit = runBlocking {
    val releaseHeaders = CountDownLatch(1)
    OnlineDeviceHttpServer { request ->
      if (request.path == "/blocked") OnlineDeviceResponse(beforeHeaders = releaseHeaders) else OnlineDeviceResponse()
    }.use { server ->
      OnlineDeviceFixture("OL-11-headers").use { fixture ->
        try {
          fixture.seed(id = "a")
          fixture.seed(id = "b")
          fixture.backend.audioHandler = { ResolvedStream(server.url(if (it.bookId == "a") "/blocked" else "/ready")) }
          fixture.manager.cacheUpcoming(fixture.bookId("a"), 1)
          val first = assertNotNull(server.requests.poll(3, TimeUnit.SECONDS))
          assertEquals("/blocked", first.path)
          fixture.manager.cancel(fixture.bookId("a"))
          fixture.manager.cacheUpcoming(fixture.bookId("b"), 1)
          val next = server.requests.poll(2, TimeUnit.SECONDS)
          fixture.note("afterCancelNextRequest=${next?.path}; old server response remains blocked")
          assertEquals("/ready", next?.path, "OL-11: the cancelled header wait still owns the global manual download slot")
        } finally {
          fixture.http.dispatcher.cancelAll()
          releaseHeaders.countDown()
        }
      }
    }
  }

  @Test
  fun ol11CancellingBodyWaitReleasesTheManualDownloadSlot(): Unit = runBlocking {
    val releaseBody = CountDownLatch(1)
    val firstByteSent = CountDownLatch(1)
    OnlineDeviceHttpServer { request ->
      if (request.path == "/blocked") {
        OnlineDeviceResponse(
          body = ByteArray(128) { 0x55 },
          afterFirstByte = releaseBody,
          firstByteSent = firstByteSent,
        )
      } else {
        OnlineDeviceResponse()
      }
    }.use { server ->
      OnlineDeviceFixture("OL-11-body").use { fixture ->
        try {
          fixture.seed(id = "a")
          fixture.seed(id = "b")
          fixture.backend.audioHandler = { ResolvedStream(server.url(if (it.bookId == "a") "/blocked" else "/ready")) }
          fixture.manager.cacheUpcoming(fixture.bookId("a"), 1)
          assertEquals("/blocked", assertNotNull(server.requests.poll(3, TimeUnit.SECONDS)).path)
          assertTrue(firstByteSent.await(3, TimeUnit.SECONDS))
          withTimeout(3_000) { fixture.manager.states.first { (it[fixture.bookId("a").value]?.currentBytes ?: 0L) > 0L } }
          fixture.manager.cancel(fixture.bookId("a"))
          fixture.manager.cacheUpcoming(fixture.bookId("b"), 1)
          val next = server.requests.poll(2, TimeUnit.SECONDS)
          fixture.note("bodyProgressObserved=true afterCancelNextRequest=${next?.path}")
          assertEquals("/ready", next?.path, "OL-11: the cancelled body reader still owns the download slot")
        } finally {
          fixture.http.dispatcher.cancelAll()
          releaseBody.countDown()
        }
      }
    }
  }

  @Test
  fun ol12BackupIncludesTheLastPositionInTheThrottleWindow(): Unit = runBlocking {
    OnlineDeviceFixture("OL-12").use { fixture ->
      fixture.seed()
      val chapterId = ChapterId(OnlineUri.build(ONLINE_DEVICE_SOURCE, "book", "c1"))
      fixture.catalog.updatePosition(fixture.bookId(), chapterId, 10_000)
      awaitOnlineDevicePosition(fixture.catalog, "$ONLINE_DEVICE_SOURCE::book", "c1", 10_000)
      fixture.catalog.updatePosition(fixture.bookId(), chapterId, 12_000)
      val live = fixture.catalog.livePosition("$ONLINE_DEVICE_SOURCE::book")
      assertEquals(12_000L, live?.positionMs)
      val payload = fixture.contributor.save(BackupBookSelection.All).payload
      val actual = payload.jsonArray.single().jsonObject.getValue("positionInChapter").jsonPrimitive.content.toLong()
      fixture.note("live=12000 actualBackup=$actual; actual Android DataStore + contributor, no UI pause assertion")
      assertEquals(12_000L, actual)
    }
  }
}
