package voice.app.di

import voice.app.features.widget.BaseWidgetProvider
import voice.features.widget.WidgetGraph

interface AppGraph :
  WidgetGraph,
  voice.core.online.OnlineSourceServiceProvider,
  voice.core.autobackup.AutoBackupProvider {

  override val onlineSourceService: voice.core.online.OnlineSourceService
  override val onlinePlaybackCatalog: voice.core.online.OnlinePlaybackCatalog

  fun inject(target: App)
  override fun inject(target: BaseWidgetProvider)
}
