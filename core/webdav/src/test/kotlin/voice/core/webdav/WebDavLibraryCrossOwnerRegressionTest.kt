package voice.core.webdav

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.runner.RunWith
import voice.core.common.RemoteLibraryMutationGate
import voice.core.data.BookId
import voice.core.data.repo.RemoteUrlMigration
import voice.core.data.repo.RemoteUrlMigrationIntent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class WebDavLibraryCrossOwnerRegressionTest {
  @Test
  fun changingAnEqualSharedRootIsRejectedBeforeAnyGlobalMigration() = runTest {
    Fixture(ORIGINAL, ORIGINAL).use { fixture -> verifyRejected(fixture, THIRD) }
  }

  @Test
  fun changingAnAncestorRootIsRejectedBeforeItCanMoveAnotherServersDescendants() = runTest {
    Fixture(ORIGINAL, "$ORIGINAL/nested").use { fixture -> verifyRejected(fixture, THIRD) }
  }

  @Test
  fun changingADescendantRootIsRejectedWhileAnotherServerOwnsItsAncestor() = runTest {
    Fixture("$ORIGINAL/nested", ORIGINAL).use { fixture -> verifyRejected(fixture, THIRD) }
  }

  @Test
  fun changingToAnotherServersRootIsRejectedBeforeAnyGlobalMigration() = runTest {
    Fixture(ORIGINAL, SECOND).use { fixture -> verifyRejected(fixture, SECOND) }
  }

  @Test
  fun changingToAnAncestorOfAnotherServersRootIsRejectedBeforeAnyGlobalMigration() = runTest {
    Fixture(ORIGINAL, "$SECOND/nested").use { fixture -> verifyRejected(fixture, SECOND) }
  }

  @Test
  fun changingToADescendantOfAnotherServersRootIsRejectedBeforeAnyGlobalMigration() = runTest {
    Fixture(ORIGINAL, SECOND).use { fixture -> verifyRejected(fixture, "$SECOND/nested") }
  }

  @Test
  fun anotherOwnersCommittedDestinationCannotBecomeTheNextMigrationSource() = runTest {
    Fixture(SECOND, ORIGINAL, pendingOther = ORIGINAL to SECOND).use { fixture ->
      val before = fixture.snapshot()
      assertEquals(ORIGINAL, before.servers.getValue(OTHER_ID).baseUrl)
      assertEquals(SECOND, before.pending.single().newPrefix)
      verifyRejected(fixture, THIRD)
    }
  }

  @Test
  fun anotherOwnersUnacknowledgedOriginalRootCannotBecomeTheNextMigrationTarget() = runTest {
    Fixture(THIRD, SECOND, pendingOther = ORIGINAL to SECOND).use { fixture ->
      val before = fixture.snapshot()
      assertEquals(SECOND, before.servers.getValue(OTHER_ID).baseUrl, "Prerequisite: publication happened before interruption")
      assertEquals(ORIGINAL, before.pending.single().oldPrefix)
      verifyRejected(fixture, ORIGINAL)
    }
  }

  @Test
  fun neighboringDavAndDav2RootsAllowAnUnrelatedRootChange() = runTest {
    Fixture(ORIGINAL, "${ORIGINAL}2").use { fixture ->
      val before = fixture.snapshot()

      fixture.save(THIRD)

      assertSuccessfulRootChange(fixture, before, THIRD)
    }
  }

  @Test
  fun aTargetNextToAnotherServersDavRootIsAllowedAtTheSlashBoundary() = runTest {
    Fixture(ORIGINAL, SECOND).use { fixture ->
      val before = fixture.snapshot()

      fixture.save("${SECOND}2")

      assertSuccessfulRootChange(fixture, before, "${SECOND}2")
    }
  }

  @Test
  fun anotherOwnersDisjointPendingIntentDoesNotBlockAnUnrelatedRootChange() = runTest {
    Fixture(CONTROL, ORIGINAL, pendingOther = ORIGINAL to SECOND).use { fixture ->
      val before = fixture.snapshot()

      fixture.save(THIRD)

      assertSuccessfulRootChange(fixture, before, THIRD)
      assertEquals(before.pending, fixture.migration.pending(), "Unrelated pending recovery must remain independently retryable")
    }
  }

  @Test
  fun existingSharedRootsStillAllowNonUrlServerFieldsToBeChanged() = runTest {
    Fixture(ORIGINAL, ORIGINAL).use { fixture -> verifyNonUrlEdit(fixture) }
  }

  @Test
  fun existingNestedRootsStillAllowNonUrlServerFieldsToBeChanged() = runTest {
    Fixture(ORIGINAL, "$ORIGINAL/nested").use { fixture -> verifyNonUrlEdit(fixture) }
  }

  @Test
  fun anotherOwnersPendingDestinationDoesNotBlockANonUrlEdit() = runTest {
    Fixture(SECOND, ORIGINAL, pendingOther = ORIGINAL to SECOND).use { fixture -> verifyNonUrlEdit(fixture) }
  }

  @Test
  fun creatingAnotherServerAtAnExistingRootIsRejectedBeforePublishingIt() = runTest {
    Fixture(ORIGINAL, SECOND).use { fixture ->
      val before = fixture.snapshot()
      val failure = runCatching {
        fixture.library.saveServer("New server", SECOND, "new-user", "new-password", false)
      }.exceptionOrNull()

      assertRejection(failure)
      fixture.assertNoMigrationStages()
      assertEquals(before, fixture.snapshot(), "Rejected server creation must not publish an overlapping owner")
    }
  }

  private suspend fun verifyRejected(
    fixture: Fixture,
    target: String,
  ) {
    val before = fixture.snapshot()

    val failure = runCatching { fixture.save(target) }.exceptionOrNull()

    assertRejection(failure)
    fixture.assertNoMigrationStages()
    assertEquals(before, fixture.snapshot(), "A rejected URL change must preserve server fields, sources, current book and intents")
  }

  private fun assertRejection(failure: Throwable?) {
    assertNotNull(failure, "Overlapping owners must be rejected before a global Room migration can begin")
    assertTrue(
      failure is IllegalArgumentException || failure is IllegalStateException,
      "The failure must be a deliberate state/argument rejection, not a fixture or transport failure: $failure",
    )
  }

  private suspend fun verifyNonUrlEdit(fixture: Fixture) {
    val before = fixture.snapshot()
    val original = before.servers.getValue(MAIN_ID)

    fixture.library.saveServer(
      name = "Renamed server",
      baseUrl = original.baseUrl,
      username = "updated-user",
      password = "updated-password",
      trustAllCertificates = true,
      existingId = MAIN_ID,
    )

    val updated = original.copy(
      name = "Renamed server",
      username = "updated-user",
      encryptedPassword = fixture.secrets.encrypt("updated-password"),
      trustAllCertificates = true,
    )
    assertEquals(before.copy(servers = before.servers + (MAIN_ID to updated)), fixture.snapshot())
    fixture.assertNoMigrationStages()
  }

  private suspend fun assertSuccessfulRootChange(
    fixture: Fixture,
    before: State,
    target: String,
  ) {
    val source = before.sources.single { it.serverId == MAIN_ID }
    val expectedSource = source.copy(
      url = target,
      lastExpandedUrls = listOf("$target/$MAIN_ID-book"),
      excludedUrls = listOf("$target/excluded"),
    )
    val expectedServer = before.servers.getValue(MAIN_ID).copy(baseUrl = target)
    assertEquals(
      before.copy(
        servers = before.servers + (MAIN_ID to expectedServer),
        sources = before.sources - source + expectedSource,
        currentBook = BookId("$target/$MAIN_ID-book"),
      ),
      fixture.snapshot(),
      "Only the selected owner's configuration and registrations may change",
    )
    val committed = fixture.migration.commits.single()
    assertEquals(MAIN_ID, committed.ownerId)
    assertEquals(before.servers.getValue(MAIN_ID).baseUrl, committed.oldPrefix)
    assertEquals(target, committed.newPrefix)
    assertEquals(listOf(committed), fixture.migration.resumes)
    assertEquals(listOf(committed), fixture.migration.acknowledgements)
  }

  private class Fixture(
    ownRoot: String,
    otherRoot: String,
    pendingOther: Pair<String, String>? = null,
  ) : AutoCloseable {
    private val own = config(MAIN_ID, ownRoot)
    private val other = config(OTHER_ID, otherRoot)
    private val servers = MemoryDataStore(listOf(own, other))
    private val sources = MemoryDataStore(listOf(source(own), source(other)))
    private val current = MemoryDataStore<BookId?>(BookId("$ownRoot/$MAIN_ID-book"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    val secrets = testWebDavSecrets()
    val migration = RecordingMigration(
      pendingOther?.let { (old, new) ->
        RemoteUrlMigrationIntent(
          opId = "pending-other-owner",
          ownerId = OTHER_ID,
          oldPrefix = old,
          newPrefix = new,
          opaqueTargetConfig = Json.encodeToString(WebDavServer.serializer(), other.copy(baseUrl = new)),
        )
      },
    )
    val library = WebDavLibrary(
      serversStore = servers,
      sourcesStore = sources,
      secrets = secrets,
      client = WebDavClient(),
      resolver = WebDavCredentialResolver(servers, secrets, scope),
      remoteUrlMigration = migration,
      currentBookStore = current,
      mutationGate = RemoteLibraryMutationGate(),
    )

    suspend fun save(target: String) {
      library.saveServer(own.name, target, own.username, null, own.trustAllCertificates, MAIN_ID)
    }

    suspend fun snapshot(): State = State(
      servers = servers.data.first().associateBy { it.id },
      sources = sources.data.first().toSet(),
      currentBook = current.data.first(),
      pending = migration.pending(),
    )

    fun assertNoMigrationStages() {
      assertTrue(migration.commits.isEmpty(), "Library must reject before calling RemoteUrlMigration.commit")
      assertTrue(migration.resumes.isEmpty(), "No other owner's pending intent may be replayed as part of this edit")
      assertTrue(migration.acknowledgements.isEmpty())
    }

    override fun close() {
      scope.cancel()
    }
  }

  /** Deliberately accepts cross-owner overlap: conflict detection must belong to the real Library. */
  private class RecordingMigration(initial: RemoteUrlMigrationIntent?) : RemoteUrlMigration {
    private val intents = listOfNotNull(initial).toMutableList()
    val commits = mutableListOf<RemoteUrlMigrationIntent>()
    val resumes = mutableListOf<RemoteUrlMigrationIntent>()
    val acknowledgements = mutableListOf<RemoteUrlMigrationIntent>()

    override suspend fun pending(ownerId: String?): List<RemoteUrlMigrationIntent> =
      intents.filter { ownerId == null || it.ownerId == ownerId }

    override suspend fun commit(intent: RemoteUrlMigrationIntent) {
      commits += intent
      check(intents.none { it.ownerId == intent.ownerId })
      intents += intent
    }

    override suspend fun resume(intent: RemoteUrlMigrationIntent) {
      check(intent in intents)
      resumes += intent
    }

    override suspend fun acknowledge(intent: RemoteUrlMigrationIntent) {
      check(intents.remove(intent))
      acknowledgements += intent
    }

    override suspend fun migrate(
      oldPrefix: String,
      newPrefix: String,
    ): Unit = error("Legacy migration is not part of this protocol")
  }

  private data class State(
    val servers: Map<String, WebDavServer>,
    val sources: Set<WebDavBookSource>,
    val currentBook: BookId?,
    val pending: List<RemoteUrlMigrationIntent>,
  )

  private companion object {
    const val MAIN_ID = "main-owner"
    const val OTHER_ID = "other-owner"
    const val ORIGINAL = "https://first.example.test/dav"
    const val SECOND = "https://second.example.test/dav"
    const val THIRD = "https://third.example.test/library"
    const val CONTROL = "https://unrelated.example.test/control"

    fun config(
      id: String,
      root: String,
    ): WebDavServer = WebDavServer(
      id = id,
      name = "Synthetic $id",
      baseUrl = root,
      username = "synthetic-user",
      encryptedPassword = "synthetic-ciphertext",
    )

    fun source(server: WebDavServer): WebDavBookSource = WebDavBookSource(
      serverId = server.id,
      url = server.baseUrl,
      displayName = server.name,
      mode = WebDavBookSource.Mode.LibraryRoot,
      lastExpandedUrls = listOf("${server.baseUrl}/${server.id}-book"),
      excludedUrls = listOf("${server.baseUrl}/excluded"),
    )
  }
}
