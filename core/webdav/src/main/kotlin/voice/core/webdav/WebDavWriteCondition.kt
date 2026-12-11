package voice.core.webdav

/** Destination precondition, evaluated by the server when the staged backup is moved. */
public sealed interface WebDavWriteCondition {
  public data object Unconditional : WebDavWriteCondition
  public data object Missing : WebDavWriteCondition
  public data class MatchingEntityTag(public val value: String) : WebDavWriteCondition {
    init {
      require(isStrongEntityTag(value)) { "A strong entity tag is required to replace a backup safely" }
    }
  }
}

/** The validator belongs to the same GET response as [bytes]. */
public class WebDavVersionedBytes(
  public val bytes: ByteArray,
  entityTag: String?,
) {
  public val strongEntityTag: String? = entityTag?.trim()?.takeIf(::isStrongEntityTag)
}

private fun isStrongEntityTag(value: String): Boolean {
  return value.length >= 2 && value.first() == '"' && value.last() == '"' &&
    value.substring(1, value.lastIndex).all { it == '!' || it in '#'..'~' }
}
