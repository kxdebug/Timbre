package voice.core.webdav

import kotlinx.serialization.Serializable

@Serializable
public data class WebDavServer(
  val id: String,
  val name: String,
  /** Base url without trailing slash, e.g. `https://nas.example.com:5006/dav`. */
  val baseUrl: String,
  val username: String,
  /** Keystore encrypted password, Base64 encoded. */
  val encryptedPassword: String,
  val trustAllCertificates: Boolean = false,
) {
  public constructor(
    id: String,
    name: String,
    baseUrl: String,
    username: String,
    encryptedPassword: String,
  ) : this(
    id = id,
    name = name,
    baseUrl = baseUrl,
    username = username,
    encryptedPassword = encryptedPassword,
    trustAllCertificates = false,
  )
}

@Serializable
public data class WebDavBookSource(
  val serverId: String,
  /** Full url of the registered folder or file on the server. */
  val url: String,
  val displayName: String,
  val mode: Mode,
  /** Legacy expansion metadata retained for persistence and server-address migration. */
  val lastExpandedUrls: List<String> = emptyList(),
  /** Legacy removals retained for compatibility; mappings never expand during scanning. */
  val excludedUrls: List<String> = emptyList(),
  /** Null retains legacy source inference; new folder mappings explicitly store true. */
  val isDirectory: Boolean? = null,
) {
  public enum class Mode {
    /** A legacy book directory or audio file, also exposed in the mapping list. */
    SingleBook,

    /** A mapped directory; children are browsed on demand and never scanned. */
    LibraryRoot,
  }
}
