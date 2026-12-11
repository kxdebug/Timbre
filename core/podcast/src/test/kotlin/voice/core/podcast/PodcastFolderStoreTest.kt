package voice.core.podcast

import androidx.datastore.core.DataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PodcastFolderStoreTest {

  private fun store(): PodcastFolderStore = PodcastFolderStore(InMemoryFoldersStore())

  private fun feed(
    id: String,
    title: String = id,
  ): PodcastFeed = PodcastFeed(feedId = id, feedUrl = "https://example.com/$id.xml", title = title)

  @Test
  fun `creating the same name twice reuses the folder instead of making a twin`() = runTest {
    val store = store()
    val first = store.create("财经")
    val second = store.create("  财经  ")

    assertEquals(first, second)
    assertEquals(1, store.current().folders.size)
  }

  @Test
  fun `a rename to an existing name is refused`() = runTest {
    val store = store()
    val finance = store.create("财经")
    val _ = store.create("科技")

    assertFalse(store.rename(finance, "科技"))
    assertEquals("财经", store.current().folders.single { it.id == finance }.name)
  }

  @Test
  fun `deleting a folder keeps its feeds and makes them uncategorised`() = runTest {
    val store = store()
    val finance = store.create("财经")
    val moved = store.moveFeeds(listOf("a", "b"), finance)
    assertTrue(moved)

    val removed = store.delete(listOf(finance))

    assertEquals(1, removed)
    assertTrue(store.current().folders.isEmpty())
    // The memberships must not survive the folder: a dangling id would hide the
    // subscriptions from the uncategorised list as well.
    assertTrue(store.current().feedFolders.isEmpty())
    val feeds = listOf(feed("a"), feed("b"))
    assertEquals(2, feeds.uncategorised(store.current()).size)
  }

  @Test
  fun `moving feeds out of a folder clears the membership`() = runTest {
    val store = store()
    val finance = store.create("财经")
    val _ = store.moveFeeds(listOf("a", "b"), finance)

    val moved = store.moveFeeds(listOf("a"), null)

    assertTrue(moved)
    val state = store.current()
    assertEquals(setOf("b"), state.feedFolders.keys)
    assertEquals(listOf("a"), listOf(feed("a"), feed("b")).uncategorised(state).map { it.feedId })
  }

  @Test
  fun `moving into a folder that no longer exists is a no-op`() = runTest {
    val store = store()
    val finance = store.create("财经")
    val _ = store.delete(listOf(finance))

    assertFalse(store.moveFeeds(listOf("a"), finance))
    assertTrue(store.current().feedFolders.isEmpty())
  }

  @Test
  fun `forgetting a feed drops its membership so a re-subscribe starts uncategorised`() = runTest {
    val store = store()
    val finance = store.create("财经")
    val _ = store.moveFeeds(listOf("a"), finance)

    store.forgetFeeds(listOf("a"))

    assertTrue(store.current().feedFolders.isEmpty())
    // The feed id is derived from the url, so the same show comes back with the
    // same id: it must land outside the folder it was removed from.
    assertEquals(listOf("a"), listOf(feed("a")).uncategorised(store.current()).map { it.feedId })
  }

  @Test
  fun `pruning keeps only memberships of feeds that are still subscribed`() = runTest {
    val store = store()
    val finance = store.create("财经")
    val _ = store.moveFeeds(listOf("a", "b"), finance)

    store.prune(setOf("a"))

    assertEquals(setOf("a"), store.current().feedFolders.keys)
  }

  @Test
  fun `a feed in a live folder is listed only there`() = runTest {
    val store = store()
    val finance = store.create("财经")
    val tech = store.create("科技")
    val _ = store.moveFeeds(listOf("a"), finance)
    val _ = store.moveFeeds(listOf("b"), tech)
    val feeds = listOf(feed("a"), feed("b"), feed("c"))

    val state = store.current()
    assertEquals(listOf("a"), feeds.inPodcastFolder(state, finance).map { it.feedId })
    assertEquals(listOf("b"), feeds.inPodcastFolder(state, tech).map { it.feedId })
    assertEquals(listOf("c"), feeds.uncategorised(state).map { it.feedId })
    assertEquals(3, feeds.inPodcastFolder(state, null).size)
  }

  @Test
  fun `an invalid folder name is rejected`() = runTest {
    val store = store()
    val failures = listOf("", "   ", "a".repeat(PODCAST_FOLDER_NAME_MAX_LENGTH + 1), "bad\u0000name")
    for (name in failures) {
      val failed = runCatching { store.create(name) }.isFailure
      assertTrue(failed, "expected '$name' to be rejected")
    }
    assertTrue(store.current().folders.isEmpty())
  }

  @Test
  fun `folders and memberships round-trip through the serializer`() = runTest {
    // The store is its own DataStore file, so what it writes must read back
    // unchanged; a folder rename also must not need the subscription file.
    val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    val original = PodcastFoldersState(
      folders = listOf(PodcastFolder(id = "f1", name = "财经", createdAt = 123L)),
      feedFolders = mapOf("a" to "f1"),
    )
    val encoded = json.encodeToString(PodcastFoldersState.serializer(), original)
    val decoded = json.decodeFromString(PodcastFoldersState.serializer(), encoded)

    assertEquals(original, decoded)
  }

  @Test
  fun `an older state without memberships still loads`() = runTest {
    // Folders were added after subscriptions existed: a file written by an
    // earlier build has no feedFolders key and must not be treated as corrupt.
    val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    val decoded = json.decodeFromString(
      PodcastFoldersState.serializer(),
      """{"folders":[{"id":"f1","name":"财经","createdAt":1}]}""",
    )

    assertEquals(listOf("f1"), decoded.folders.map { it.id })
    assertTrue(decoded.feedFolders.isEmpty())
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
