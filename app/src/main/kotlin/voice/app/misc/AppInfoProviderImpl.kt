package voice.app.misc

import android.app.Application
import dev.zacsweers.metro.Inject
import voice.app.BuildConfig
import voice.core.common.AppInfoProvider

@Inject
class AppInfoProviderImpl(private val application: Application) : AppInfoProvider {
  override val versionName: String = BuildConfig.VERSION_NAME
  override val analyticsIncluded: Boolean = BuildConfig.INCLUDE_ANALYTICS
  override val supportDevelopmentIncluded: Boolean = BuildConfig.SUPPORT_DEVELOPMENT_INCLUDED
}
