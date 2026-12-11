package voice.app

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.DependencyGraph
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import voice.app.di.AppGraph

@SingleIn(AppScope::class)
@DependencyGraph(
  scope = AppScope::class,
)
interface TestGraph : AppGraph {

  fun inject(target: SleepTimerIntegrationTest)
  fun inject(target: PlaybackRegressionDeviceTest)
  fun inject(target: AppLaunchRegressionDeviceTest)
  fun inject(target: SharedServicesStateDeviceTest)
  fun inject(target: PlayerUiRegressionDeviceTest)
  fun inject(target: PlaybackTeardownRegressionDeviceTest)
  fun inject(target: PlaybackPauseRewindRegressionDeviceTest)
  fun inject(target: SlowStreamingPlayerUiDeviceTest)
  fun inject(target: PlaybackHlsRebuildRegressionDeviceTest)
  fun inject(target: Cloud02RealListingProbeDeviceTest)
  fun inject(target: Cloud02MultiPageProbeDeviceTest)
  fun inject(target: Cloud02RawPageProbeDeviceTest)
  fun inject(target: CloudDriveDurationProbeDeviceTest)
  fun inject(target: CloudDriveResolveProbeDeviceTest)
  fun inject(target: CloudDriveRedirectChainProbeDeviceTest)
  fun inject(target: CloudDriveHostSurveyProbeDeviceTest)
  fun inject(target: CloudDriveCookieNecessityProbeDeviceTest)

  @DependencyGraph.Factory
  interface Factory {
    fun create(@Provides application: Application): TestGraph
  }
}
