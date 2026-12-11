package voice.core.cloudDrive

import androidx.datastore.core.DataStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class CloudDriveBackupMountFilterTest {

  private val accountId = "quark:user"

  private fun filter(
    mappings: List<CloudDriveMapping> = emptyList(),
    folderChildren: Map<String, List<String>> = emptyMap(),
  ): CloudDriveBackupMountFilter {
    val library = CloudDriveLibrary(
      emptySet(),
      MemoryStore(CloudDriveState(mappings = mappings, folderChildren = folderChildren)),
      PlainSecrets,
    )
    return CloudDriveBackupMountFilter(library)
  }

  private fun bookId(entryId: String): String {
    return CloudDriveUri.create("quark", accountId, entryId).toString()
  }

  private fun folderKey(entryId: String): String {
    return CloudDriveUri.create("quark", accountId, entryId).toString()
  }

  private fun mapping(entryId: String) = CloudDriveMapping(
    accountId = accountId,
    providerId = "quark",
    entry = CloudDriveEntry(entryId, "folder", true),
  )

  @Test
  fun `a book in the mapped folder itself is mounted`() = runTest {
    val state = filter(mappings = listOf(mapping("root"))).mountState(listOf(bookId("root")))

    assertEquals(mapOf(bookId("root") to true), state)
  }

  @Test
  fun `a book in a cached subfolder of the mapping is mounted`() = runTest {
    val state = filter(
      mappings = listOf(mapping("root")),
      folderChildren = mapOf(folderKey("root") to listOf("child")),
    ).mountState(listOf(bookId("child")))

    assertEquals(mapOf(bookId("child") to true), state)
  }

  @Test
  fun `a book of a removed mapping is not mounted`() = runTest {
    val state = filter(
      mappings = emptyList(),
      folderChildren = mapOf(folderKey("root") to listOf("child")),
    ).mountState(listOf(bookId("root"), bookId("child")))

    assertEquals(mapOf(bookId("root") to false, bookId("child") to false), state)
  }

  @Test
  fun `a book of another account is not mounted`() = runTest {
    val other = CloudDriveUri.create("quark", "quark:someone-else", "root").toString()
    val state = filter(mappings = listOf(mapping("root"))).mountState(listOf(other))

    assertEquals(mapOf(other to false), state)
  }

  @Test
  fun `ids of other modules stay absent`() = runTest {
    val state = filter(mappings = listOf(mapping("root"))).mountState(
      listOf("content://library/a", "http://nas.test/yousheng", "online://book/source/1"),
    )

    assertEquals(emptyMap(), state)
  }

  @Test
  fun `a folder path walks up to the top of the drive`() = runTest {
    val library = CloudDriveLibrary(
      emptySet(),
      MemoryStore(
        CloudDriveState(
          entries = mapOf(
            folderKey("root") to CloudDriveEntry("root", "yousheng", true),
            folderKey("child") to CloudDriveEntry("child", "完美世界", true),
            folderKey("leaf") to CloudDriveEntry("leaf", "001-500", true),
          ),
          folderChildren = mapOf(
            folderKey("root") to listOf("child"),
            folderKey("child") to listOf("leaf"),
          ),
        ),
      ),
      PlainSecrets,
    )

    assertEquals("yousheng/完美世界/001-500", library.folderPath(accountId, "leaf"))
  }

  @Test
  fun `a folder path survives a removed mapping`() = runTest {
    val library = CloudDriveLibrary(
      emptySet(),
      MemoryStore(
        CloudDriveState(
          entries = mapOf(
            folderKey("root") to CloudDriveEntry("root", "yousheng", true),
            folderKey("leaf") to CloudDriveEntry("leaf", "001-500", true),
          ),
          folderChildren = mapOf(folderKey("root") to listOf("leaf")),
        ),
      ),
      PlainSecrets,
    )

    assertEquals("yousheng/001-500", library.folderPath(accountId, "leaf"))
  }

  @Test
  fun `a folder path stops at the drive root that has no cached name`() = runTest {
    val library = CloudDriveLibrary(
      emptySet(),
      MemoryStore(
        CloudDriveState(
          entries = mapOf(
            folderKey("root") to CloudDriveEntry("root", "yousheng", true),
            folderKey("leaf") to CloudDriveEntry("leaf", "001-500", true),
          ),
          folderChildren = mapOf(
            folderKey("0") to listOf("root"),
            folderKey("root") to listOf("leaf"),
          ),
        ),
      ),
      PlainSecrets,
    )

    assertEquals("yousheng/001-500", library.folderPath(accountId, "leaf"))
  }

  @Test
  fun `an unknown folder has no path`() = runTest {
    val library = CloudDriveLibrary(emptySet(), MemoryStore(CloudDriveState()), PlainSecrets)

    assertEquals(null, library.folderPath(accountId, "missing"))
  }

  @Test
  fun `folder paths are built in one pass and skip unknown ids`() = runTest {
    val library = CloudDriveLibrary(
      emptySet(),
      MemoryStore(
        CloudDriveState(
          entries = mapOf(
            folderKey("root") to CloudDriveEntry("root", "yousheng", true),
            folderKey("a") to CloudDriveEntry("a", "完美世界", true),
            folderKey("b") to CloudDriveEntry("b", "001-500", true),
          ),
          folderChildren = mapOf(
            folderKey("root") to listOf("a"),
            folderKey("a") to listOf("b"),
          ),
        ),
      ),
      PlainSecrets,
    )

    val paths = library.folderPaths(accountId, listOf("a", "b", "missing"))

    assertEquals(
      mapOf("a" to "yousheng/完美世界", "b" to "yousheng/完美世界/001-500"),
      paths,
    )
  }

  private class MemoryStore(initial: CloudDriveState) : DataStore<CloudDriveState> {
    private val mutex = Mutex()
    private val value = MutableStateFlow(initial)
    override val data = value
    override suspend fun updateData(transform: suspend (CloudDriveState) -> CloudDriveState): CloudDriveState = mutex.withLock {
      transform(value.value).also { value.value = it }
    }
  }

  private object PlainSecrets : CloudDriveSecrets {
    override fun encrypt(value: String) = "encrypted:$value"
    override fun decrypt(value: String) = value.removePrefix("encrypted:")
  }
}
