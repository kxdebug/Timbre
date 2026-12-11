package voice.features.webdav

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The restore dialog the user left behind when they went to fix a source.
 *
 * The screen is disposed while another destination is on top and `retain` does
 * not bring the view model back, so the dialog would otherwise close and the
 * user would have to pick the backup file again. This holder lives in the app
 * graph, which outlives one screen visit; it is cleared as soon as the dialog is
 * dismissed or the restore starts.
 */
@SingleIn(AppScope::class)
@Inject
public class PendingRestoreStore {

  private val state = MutableStateFlow<WebDavBackupViewState.RestoreDialog?>(null)

  public fun current(): WebDavBackupViewState.RestoreDialog? = state.value

  public fun put(dialog: WebDavBackupViewState.RestoreDialog) {
    state.value = dialog
  }

  public fun clear() {
    state.value = null
  }
}
