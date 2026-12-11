package voice.core.cloudDrive

import android.net.Uri

public data class CloudDriveFileRef(
  val providerId: String,
  val accountId: String,
  val fileId: String,
)

public object CloudDriveUri {
  public fun create(
    providerId: String,
    accountId: String,
    fileId: String,
  ): Uri {
    require(providerId.matches(Regex("[a-z][a-z0-9-]*")))
    require(accountId.isNotBlank() && fileId.isNotBlank())
    return Uri.Builder().scheme("cloud").authority(providerId)
      .appendPath(accountId).appendPath(fileId).build()
  }

  public fun parse(uri: Uri): CloudDriveFileRef? {
    if (uri.scheme != "cloud" || uri.query != null || uri.fragment != null) return null
    val provider = uri.host?.takeIf { it.matches(Regex("[a-z][a-z0-9-]*")) } ?: return null
    if (uri.authority != provider) return null
    val parts = uri.pathSegments
    if (parts.size != 2 || parts.any(String::isBlank)) return null
    val result = CloudDriveFileRef(provider, parts[0], parts[1])
    return result.takeIf { create(it.providerId, it.accountId, it.fileId) == uri }
  }
}
