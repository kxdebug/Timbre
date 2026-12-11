package voice.app

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.backup.ShelfBackupContributor
import voice.features.bookOverview.collections.model.ShelfCollection
import voice.features.bookOverview.collections.model.ShelfCollectionsBackupGraph
import voice.features.bookOverview.collections.model.ShelfCollectionsState
import voice.features.bookOverview.collections.model.ShelfCollectionsStore
import java.io.Closeable
import java.io.File
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class BookshelfStateDeviceFixtures : Closeable {
  val context: Context = InstrumentationRegistry.getInstrumentation().targetContext.also {
    assertEquals(VALIDATION_PACKAGE, it.packageName)
  }
  private val parent = context.noBackupFilesDir.canonicalFile
  private val root = File(parent, "bookshelf-state-${UUID.randomUUID()}").also {
    assertEquals(parent, it.canonicalFile.parentFile)
    assertTrue(it.mkdirs())
  }
  private val backupGraph = object : ShelfCollectionsBackupGraph {}
  private val label = InstrumentationRegistry.getArguments().getString("bookshelfRunLabel").orEmpty()
    .replace(Regex("[^A-Za-z0-9_-]"), "_").take(60).ifEmpty { "unspecified" }

  fun store(name: String): ShelfCollectionsStore {
    require(name.matches(Regex("[A-Za-z0-9_-]+")))
    val files = File(root, name).also { assertTrue(it.mkdirs()) }
    val application = object : Application() {
      override fun getFilesDir(): File = files
      override fun getApplicationContext(): Context = this
      override fun getContentResolver(): ContentResolver = context.contentResolver
    }
    return ShelfCollectionsStore(application)
  }

  fun contributor(store: ShelfCollectionsStore): ShelfBackupContributor = backupGraph.shelfCollectionsBackupContributor(store)

  suspend fun populatedStore(name: String): ShelfCollectionsStore {
    val source = store(name)
    source.save(null, "A", null, false)
    source.save(null, "B", null, false)
    val (a, b) = source.state.first().collections
    source.moveAll(listOf(BookId("validation-bsh03-A")), a.id)
    source.moveAll(listOf(BookId("validation-bsh03-B")), b.id)
    assertEquals(listOf("A", "B"), displayedNames(source.state.first()))
    return source
  }

  fun displayedNames(state: ShelfCollectionsState): List<String> {
    val projection = Class.forName("voice.features.bookOverview.collections.model.ShelfTilesKt").declaredMethods.single {
      it.name.substringBefore('$') == "shelfTiles" && it.parameterCount == 3
    }.apply { isAccessible = true }
    val tiles = projection.invoke(null, state.collections, emptyList<Any>(), state.tileOrder) as List<*>
    return tiles.map { value ->
      val tile = requireNotNull(value)
      val folder = tile.javaClass.getDeclaredMethod("getFolder").apply { isAccessible = true }.invoke(tile) as ShelfCollection
      folder.name
    }
  }

  suspend fun roomBook(
    data: DataRepositoryDeviceFixtures,
    name: String,
    durations: List<Long>,
    currentIndex: Int,
    position: Long,
  ): Book {
    val id = "content://validation.bookshelf/$name-${UUID.randomUUID()}"
    val content = data.putBook(id, chapterUris = durations.indices.map { "$id/$it.mp3" }, durationMs = 0L, name = name)
    val chapters = content.chapters.mapIndexed { index, chapterId ->
      checkNotNull(data.chapters.get(chapterId)).copy(duration = durations[index])
    }
    data.chapters.putAll(chapters)
    data.contents.put(content.copy(currentChapter = content.chapters[currentIndex], positionInChapter = position))
    data.books.invalidateCaches()
    return checkNotNull(data.books.get(content.id)).also { book ->
      assertEquals(durations, book.chapters.map { it.duration }, "Fixture must reload the exact chapter durations from Room")
      assertEquals(content.chapters[currentIndex], book.content.currentChapter)
      assertEquals(position, book.content.positionInChapter)
    }
  }

  fun record(
    id: String,
    scenario: String,
    details: Map<String, String>,
  ) {
    require(id.matches(Regex("[A-Z]+-[0-9]+")))
    require(scenario.matches(Regex("[A-Za-z0-9_-]+")))
    assertEquals(VALIDATION_PACKAGE, context.packageName)
    val json = buildJsonObject {
      put("id", id)
      put("scenario", scenario)
      put("packageName", context.packageName)
      put("runLabel", label)
      put("temporaryRoot", root.canonicalPath)
      details.forEach { (key, value) -> put(key, value) }
    }.toString()
    val directory = File(context.filesDir, "audit-evidence").apply { check(isDirectory || mkdirs()) }
    File(directory, "$id-$scenario-$label.json").writeText(json)
    Log.i("BookshelfValidation", json)
  }

  override fun close() {
    assertEquals(VALIDATION_PACKAGE, context.packageName)
    assertEquals(parent, root.canonicalFile.parentFile)
    assertTrue(root.name.startsWith("bookshelf-state-"))
    assertTrue(root.deleteRecursively())
  }

  companion object {
    const val VALIDATION_PACKAGE = "app.timbre.audiobook.validation"
  }
}
