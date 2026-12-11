package voice.core.webdav

public data class WebDavResource(
  /** Full url of the resource, still percent encoded. */
  val url: String,
  /** Human readable name, decoded. */
  val name: String,
  val isDirectory: Boolean,
  val contentLength: Long,
  val lastModified: Long,
  /** Validator from a successful DAV propstat, when supplied by the server. */
  val entityTag: String? = null,
  /** True only when a successful DAV resourcetype explicitly identifies a regular file. */
  val isRegularFile: Boolean = false,
)
