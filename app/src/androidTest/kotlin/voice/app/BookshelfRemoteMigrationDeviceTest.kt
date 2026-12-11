@file:Suppress("ktlint:standard:max-line-length")

package voice.app

import android.app.Application
import android.database.sqlite.SQLiteConstraintException
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.data.ChapterId
import voice.core.webdav.WebDavBookSource
import java.io.File
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class BookshelfRemoteMigrationDeviceTest {
  private lateinit var owner: Application
  private lateinit var fixture: BookshelfRemoteMigrationFixtures

  @Before
  fun setUp() {
    owner = ApplicationProvider.getApplicationContext()
    assertEquals(BookshelfRemoteMigrationFixtures.VALIDATION_PACKAGE, owner.packageName)
    val root = File(owner.cacheDir, "bookshelf-remote-migration-${UUID.randomUUID()}")
    assertTrue(root.mkdirs())
    fixture = BookshelfRemoteMigrationFixtures(owner, root)
  }

  @After
  fun tearDown() {
    if (::fixture.isInitialized) fixture.close()
  }

  @Test
  fun bsh02AddressChangeKeepsFolderMembership(): Unit = runBlocking(Dispatchers.IO) {
    val folderId = fixture.seed()
    assertSeeded(folderId)
    val before = fixture.collections.state.first()

    fixture.saveAddress(BookshelfRemoteMigrationFixtures.NEW_BASE)

    assertRealAddressChange()
    val after = fixture.collections.state.first()
    record(
      "BSH-02-membership",
      "roomBook=${fixture.books.all().single().id.value}; before=${before.bookFolders}; after=${after.bookFolders}; expectedFolder=$folderId",
    )
    assertEquals(before.collections, after.collections, "Changing a server address must retain folder definitions")
    assertEquals(
      mapOf(fixture.newBook.value to folderId),
      after.bookFolders,
      "The migrated Room book must keep its original bookshelf folder under the new URL",
    )
  }

  @Test
  fun bsh02AddressChangeBackupKeepsFolderDefinitionAndMembership(): Unit = runBlocking(Dispatchers.IO) {
    val folderId = fixture.seed()
    assertSeeded(folderId)
    val before = fixture.backup()
    assertFolderBackup(before.payload, fixture.oldBook, folderId)

    fixture.saveAddress(BookshelfRemoteMigrationFixtures.NEW_BASE)

    assertRealAddressChange()
    val after = fixture.backup()
    record("BSH-02-backup", "beforePayload=${before.payload}; afterPayload=${after.payload}; expectedFolder=$folderId")
    assertFolderBackup(after.payload, fixture.newBook, folderId)
    assertEquals(before.count, after.count, "A server address change must retain the backed up folder and membership")
  }

  @Test
  fun bsh02SavingUnchangedAddressPreservesRoomFolderAndBackup(): Unit = runBlocking(Dispatchers.IO) {
    val folderId = fixture.seed()
    assertSeeded(folderId)
    val beforeRoom = fixture.roomState()
    val beforeShelf = fixture.collections.state.first()
    val beforeSources = fixture.sources.data.first()
    val beforeServers = fixture.servers.data.first()
    val beforeBackup = fixture.backup()

    fixture.saveAddress("${BookshelfRemoteMigrationFixtures.OLD_BASE}/")

    val afterRoom = fixture.roomState()
    val afterShelf = fixture.collections.state.first()
    val afterBackup = fixture.backup()
    record(
      "BSH-02-same-address",
      "roomIds=${afterRoom.contents.map {
        it.id.value
      }}; memberships=${afterShelf.bookFolders}; backup=${afterBackup.payload}",
    )
    assertEquals(beforeRoom, afterRoom)
    assertEquals(beforeShelf, afterShelf)
    assertEquals(beforeSources, fixture.sources.data.first())
    assertEquals(beforeServers, fixture.servers.data.first())
    assertEquals(fixture.oldBook, fixture.currentBook.data.first())
    assertEquals(beforeBackup, afterBackup)
    assertFolderBackup(afterBackup.payload, fixture.oldBook, folderId)
  }

  @Test
  fun bsh02DestinationConflictKeepsRoomServerAndBothFolderMemberships(): Unit = runBlocking(Dispatchers.IO) {
    val originalFolder = fixture.seed()
    fixture.putConflictingDestination()
    assertSeeded(originalFolder)
    val beforeRoom = fixture.roomState()
    val beforeShelf = fixture.collections.state.first()
    val beforeSources = fixture.sources.data.first()
    val beforeServers = fixture.servers.data.first()
    val beforeBackup = fixture.backup()
    assertEquals(2, beforeRoom.contents.size)
    assertEquals(2, beforeShelf.bookFolders.size)
    assertTrue(beforeShelf.bookFolders[fixture.newBook.value] != originalFolder)

    val outcome = runCatching { fixture.saveAddress(BookshelfRemoteMigrationFixtures.NEW_BASE) }

    val afterRoom = fixture.roomState()
    val afterShelf = fixture.collections.state.first()
    record(
      "BSH-02-room-conflict",
      "failure=${outcome.exceptionOrNull()?.javaClass?.name}; roomIds=${afterRoom.contents.map {
        it.id.value
      }}; memberships=${afterShelf.bookFolders}; server=${fixture.servers.data.first().single().baseUrl}",
    )
    assertTrue(outcome.exceptionOrNull() is SQLiteConstraintException, "An occupied destination Room ID must reject the address change")
    assertEquals(beforeRoom, afterRoom, "Room must roll back all contents, chapters and bookmarks")
    assertEquals(beforeShelf, afterShelf, "A failed Room migration must retain both existing folder memberships")
    assertEquals(beforeSources, fixture.sources.data.first())
    assertEquals(beforeServers, fixture.servers.data.first())
    assertEquals(fixture.oldBook, fixture.currentBook.data.first())
    assertEquals(beforeBackup, fixture.backup())
    assertEquals(BookshelfRemoteMigrationFixtures.POSITION, assertNotNull(fixture.books.get(fixture.oldBook)).content.positionInChapter)
    assertEquals(7_000L, assertNotNull(fixture.books.get(fixture.newBook)).content.positionInChapter)
  }

  private suspend fun assertSeeded(folderId: String) {
    val original = assertNotNull(fixture.books.get(fixture.oldBook))
    assertEquals(BookshelfRemoteMigrationFixtures.POSITION, original.content.positionInChapter)
    val state = fixture.collections.state.first()
    assertEquals(folderId, state.bookFolders[fixture.oldBook.value])
    assertTrue(state.collections.any { it.id == folderId && it.name == "History" })
    assertEquals(fixture.oldBook, fixture.currentBook.data.first())
    assertTrue(fixture.databaseFile.isFile, "The regression must use an isolated on-disk Android Room database")
    assertTrue(File(fixture.root, "files/datastore/shelfCollections.json").isFile)
  }

  private suspend fun assertRealAddressChange() {
    val moved = assertNotNull(fixture.books.get(fixture.newBook), "The real Room migration must finish before checking folder state")
    assertNull(fixture.books.get(fixture.oldBook))
    assertEquals(BookshelfRemoteMigrationFixtures.POSITION, moved.content.positionInChapter)
    assertEquals(1.25F, moved.content.playbackSpeed)
    assertTrue(moved.content.skipSilence)
    val expectedChapters = listOf("01.mp3", "02.mp3").map { ChapterId("${fixture.newBook.value}/$it") }
    assertEquals(expectedChapters, moved.content.chapters)
    assertEquals(expectedChapters, moved.chapters.map { it.id })
    assertEquals(expectedChapters.last(), moved.content.currentChapter)
    val bookmark = fixture.db.bookmarkDao().all().single()
    assertEquals(fixture.newBook, bookmark.bookId)
    assertEquals(expectedChapters.last(), bookmark.chapterId)
    assertEquals(12_345L, bookmark.time)
    val source = fixture.sources.data.first().single()
    assertEquals(WebDavBookSource.Mode.LibraryRoot, source.mode)
    assertEquals("${BookshelfRemoteMigrationFixtures.NEW_BASE}/library", source.url)
    assertEquals(listOf(fixture.newBook.value), source.lastExpandedUrls)
    assertEquals(fixture.newBook, fixture.currentBook.data.first())
    val server = fixture.servers.data.first().single()
    assertEquals(BookshelfRemoteMigrationFixtures.NEW_BASE, server.baseUrl)
    assertEquals(fixture.originalServer.encryptedPassword, server.encryptedPassword)
  }

  private fun assertFolderBackup(
    payload: JsonElement,
    bookId: BookId,
    folderId: String,
  ) {
    val data = payload.jsonObject
    val membership = data.getValue("bookFolders").jsonArray.single().jsonObject
    assertEquals(JsonPrimitive(bookId.value), membership["bookId"])
    assertEquals(JsonPrimitive(folderId), membership["folderId"], "The backup must preserve the migrated book's folder")
    val folder = data.getValue("collections").jsonArray.single().jsonObject
    assertEquals(JsonPrimitive(folderId), folder["id"])
    assertEquals(JsonPrimitive("History"), folder["name"])
  }

  private fun record(
    id: String,
    observation: String,
  ) {
    val directory = File(owner.filesDir, "audit-evidence").apply { check(isDirectory || mkdirs()) }
    val message = "caseDirectory=${fixture.root.absolutePath}; database=${fixture.databaseFile.name}; realRoomAndShelfStore=true; $observation"
    File(directory, "$id.txt").writeText(message)
    Log.i("BookshelfRemoteMigration", "$id: $message")
  }
}
