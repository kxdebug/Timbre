package voice.features.settings.discover

import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.test
import androidx.datastore.core.DataStore
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.coEvery
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import voice.core.common.DispatcherProvider
import voice.core.online.OnlineRecommendGroup
import voice.core.online.OnlineSourceInfo
import voice.core.online.OnlineSourceService
import voice.navigation.Navigator
import kotlin.test.Test
import kotlin.test.assertEquals

class DiscoverSettingsViewModelTest {

  private val scope = TestScope()
  private val discoverPageStore = TestDataStore(true)
  private val orderFlow = MutableStateFlow<List<String>>(emptyList())
  private val navigator = mockk<Navigator> {
    every { goBack() } just runs
  }
  private val onlineSourceService = mockk<OnlineSourceService>(relaxed = true) {
    every { discoverSourceOrder() } returns orderFlow
    coEvery { sources() } returns listOf(
      OnlineSourceInfo(name = "jdr:b", displayName = "B站有声", enabled = true),
      OnlineSourceInfo(name = "RSS", displayName = "播客 / RSS", enabled = true),
    )
    coEvery { recommendGroups() } returns listOf(
      OnlineRecommendGroup(source = "RSS", sourceName = "播客 / RSS", groupId = "uncategorised", name = "未分类"),
      OnlineRecommendGroup(source = "RSS", sourceName = "播客 / RSS", groupId = "folder:001", name = "001"),
      OnlineRecommendGroup(source = "RSS", sourceName = "播客 / RSS", groupId = "folder:003", name = "003"),
      OnlineRecommendGroup(source = "jdr:b", sourceName = "B站有声", groupId = "g1", name = "分组1"),
      OnlineRecommendGroup(source = "jdr:b", sourceName = "B站有声", groupId = "g2", name = "分组2"),
    )
    coEvery { supportsDiscoverGroupOrdering("RSS") } returns true
    coEvery { supportsDiscoverGroupOrdering("jdr:b") } returns false
    every { discoverGroupOrder("RSS") } returns flowOf(listOf("folder:003", "folder:001", "uncategorised"))
    coEvery { setDiscoverSourceOrder(any()) } coAnswers {
      orderFlow.value = firstArg()
    }
  }

  private val viewModel = DiscoverSettingsViewModel(
    discoverPageStore = discoverPageStore,
    onlineSourceService = onlineSourceService,
    navigator = navigator,
    dispatcherProvider = DispatcherProvider(
      scope.coroutineContext,
      scope.coroutineContext,
      scope.coroutineContext,
    ),
  )

  @Test
  fun `toggleDiscoverPage flips store state and reflects in viewState`() = scope.runTest {
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      var current = awaitItem()
      assertEquals(true, current.discoverPageEnabled)

      viewModel.toggleDiscoverPage()
      while (current.discoverPageEnabled) {
        current = awaitItem()
      }
      assertEquals(false, current.discoverPageEnabled)
    }
  }

  @Test
  fun `reorderSources persists order and reorders exposed sources`() = scope.runTest {
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      var state = awaitItem()
      while (!state.sourcesLoaded) {
        state = awaitItem()
      }
      assertEquals(listOf("jdr:b", "RSS"), state.sources.map { it.name })
      assertEquals(setOf("RSS"), state.groupOrderingSources)
      assertEquals(
        listOf("folder:003", "folder:001", "uncategorised"),
        state.groupOrder["RSS"],
      )

      viewModel.reorderSources(listOf("RSS", "jdr:b"))
      var reordered = awaitItem()
      while (reordered.sources.map { it.name } != listOf("RSS", "jdr:b")) {
        reordered = awaitItem()
      }
      assertEquals(listOf("RSS", "jdr:b"), reordered.sources.map { it.name })
      coVerify { onlineSourceService.setDiscoverSourceOrder(listOf("RSS", "jdr:b")) }
    }
  }

  @Test
  fun `back delegates to navigator`() {
    viewModel.back()
    verify(exactly = 1) { navigator.goBack() }
  }

  private class TestDataStore<T>(initial: T) : DataStore<T> {
    private val value = MutableStateFlow(initial)
    override val data: Flow<T> get() = value
    override suspend fun updateData(transform: suspend (t: T) -> T): T {
      return value.updateAndGet { transform(it) }
    }
  }
}
