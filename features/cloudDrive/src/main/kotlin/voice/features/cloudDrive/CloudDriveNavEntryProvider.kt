package voice.features.cloudDrive

import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.navigation.Destination
import voice.navigation.NavEntryProvider

@ContributesTo(AppScope::class)
interface CloudDriveGraph {
  val cloudDriveSettingsFactory: CloudDriveSettingsViewModel.Factory
  val cloudDriveLoginFactory: CloudDriveLoginViewModel.Factory
  val cloudDriveBrowseFactory: CloudDriveBrowseViewModel.Factory
}

@ContributesTo(AppScope::class)
interface CloudDriveNavEntryProvider {
  @Provides
  @IntoSet
  fun cloudDrivesEntry(): NavEntryProvider<*> = NavEntryProvider<Destination.CloudDrives> { key ->
    NavEntry(key) { CloudDrivesScreen(key.origin) }
  }

  @Provides
  @IntoSet
  fun cloudDriveSettingsEntry(): NavEntryProvider<*> = NavEntryProvider<Destination.CloudDriveSettings> { key ->
    NavEntry(key) { CloudDriveSettingsScreen(key.providerId, key.origin) }
  }

  @Provides
  @IntoSet
  fun cloudDriveLoginEntry(): NavEntryProvider<*> = NavEntryProvider<Destination.CloudDriveLogin> { key ->
    NavEntry(key) { CloudDriveLoginScreen(key.providerId) }
  }

  @Provides
  @IntoSet
  fun cloudDriveBrowseEntry(): NavEntryProvider<*> = NavEntryProvider<Destination.CloudDriveBrowse> { key ->
    NavEntry(key) {
      CloudDriveBrowseScreen(
        accountId = key.accountId,
        origin = key.origin,
        folderId = key.folderId,
        folderName = key.folderName,
      )
    }
  }
}
