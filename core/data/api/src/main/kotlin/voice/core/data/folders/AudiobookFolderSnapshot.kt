package voice.core.data.folders

import android.net.Uri

/** Keeps unreadable registrations visible so a partial scan cannot remove their books. */
public data class AudiobookFolderSnapshot(
  val folders: Map<FolderType, List<DocumentFileWithUri>>,
  val registeredUris: Map<FolderType, Set<Uri>>,
  val unresolvedUris: Set<Uri>,
) {
  public val isComplete: Boolean get() = unresolvedUris.isEmpty()
}
