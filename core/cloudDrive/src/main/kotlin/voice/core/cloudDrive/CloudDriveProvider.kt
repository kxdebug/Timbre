package voice.core.cloudDrive

import kotlinx.serialization.Serializable

@Serializable
public data class CloudDriveAccount(
  val id: String,
  val providerId: String,
  val name: String,
  val encryptedCookie: String,
) {
  override fun toString(): String = "CloudDriveAccount(providerId=$providerId)"
}

@Serializable
public data class CloudDriveEntry(
  val id: String,
  val name: String,
  val isDirectory: Boolean,
  val size: Long = 0L,
  val modifiedAt: Long = 0L,
)

public class CloudDriveLoginResult(
  val accountId: String,
  val name: String,
  val cookie: String,
)
public class CloudDriveListing(
  val entries: List<CloudDriveEntry>,
  val refreshedCookie: String? = null,
)
public class CloudDriveStream(
  val url: String,
  val headers: Map<String, String> = emptyMap(),
  val refreshedCookie: String? = null,
)

public data class CloudDriveWebAuth(
  val allowedDomains: List<String>,
  val cookieOrigins: List<String>,
  val clearOrigins: List<String> = cookieOrigins,
)

/** A provider owns its protocol; credentials are never part of book or navigation identifiers. */
public interface CloudDriveProvider {
  public val id: String
  public val loginUrl: String
  public val userAgent: String
  public val rootFolderId: String get() = "0"
  public val displayNameRes: Int? get() = null
  public val webAuth: CloudDriveWebAuth? get() = null
  public suspend fun login(cookie: String): CloudDriveLoginResult
  public suspend fun list(
    cookie: String,
    folderId: String,
  ): CloudDriveListing
  public suspend fun resolve(
    cookie: String,
    fileId: String,
  ): CloudDriveStream
}

public class CloudDriveAuthenticationException : java.io.IOException("Cloud drive login has expired")

public class CloudDriveRequestException(
  message: String,
  public val retryable: Boolean,
) : java.io.IOException(message)
