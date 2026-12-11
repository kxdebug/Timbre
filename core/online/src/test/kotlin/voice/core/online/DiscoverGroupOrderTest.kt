package voice.core.online

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class DiscoverGroupOrderTest {
  @Test
  fun `invalidateChapters forces the next read to fetch fresh data`() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.backend.chapterHandler = { regressionChapters() }
      assertEquals("Chapter 1", fixture.service.chapters(REGRESSION_SOURCE, "book").first().title)
      fixture.backend.chapterHandler = { listOf(OnlineChapter("new", "New chapter", 60, 1)) }

      fixture.service.invalidateChapters(REGRESSION_SOURCE, "book")

      assertEquals("New chapter", fixture.service.chapters(REGRESSION_SOURCE, "book").single().title)
    }
  }

  @Test
  fun `slot order applies only inside its own source`() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      val other = OnlineRecommendGroup(source = "jdr:other", groupId = "a", name = "Other")
      fixture.backend.groups = listOf(
        OnlineRecommendGroup(source = REGRESSION_SOURCE, groupId = "uncategorised", name = "未分类"),
        OnlineRecommendGroup(source = REGRESSION_SOURCE, groupId = "folder:1", name = "001"),
        OnlineRecommendGroup(source = REGRESSION_SOURCE, groupId = "folder:2", name = "003"),
        other,
      )

      fixture.service.setDiscoverGroupOrder(REGRESSION_SOURCE, listOf("folder:2", "folder:1", "uncategorised"))
      val groups = fixture.service.recommendGroups()

      assertEquals(
        listOf("folder:2", "folder:1", "uncategorised", "a"),
        groups.map { it.groupId },
      )
      assertEquals(listOf("folder:2", "folder:1", "uncategorised"), fixture.service.discoverGroupOrder(REGRESSION_SOURCE).first())
    }
  }

  @Test
  fun `new and deleted slots keep a stable fallback position`() = runBlocking {
    OnlineRegressionFixture().use { fixture ->
      fixture.backend.groups = listOf(
        OnlineRecommendGroup(source = REGRESSION_SOURCE, groupId = "uncategorised", name = "未分类"),
        OnlineRecommendGroup(source = REGRESSION_SOURCE, groupId = "folder:1", name = "001"),
        OnlineRecommendGroup(source = REGRESSION_SOURCE, groupId = "folder:new", name = "新建"),
      )
      fixture.service.setDiscoverGroupOrder(REGRESSION_SOURCE, listOf("folder:deleted", "folder:1"))

      assertEquals(
        listOf("folder:1", "uncategorised", "folder:new"),
        fixture.service.recommendGroups().map { it.groupId },
      )
    }
  }
}
