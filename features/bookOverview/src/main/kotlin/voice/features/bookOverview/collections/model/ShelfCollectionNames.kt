package voice.features.bookOverview.collections.model

import java.text.Normalizer
import java.util.Locale

internal const val SHELF_COLLECTION_NAME_MAX_LENGTH = 60

internal fun isValidShelfCollectionName(name: String): Boolean =
  name.trim().let { it.isNotEmpty() && it.length <= SHELF_COLLECTION_NAME_MAX_LENGTH } &&
    name.none { it.isISOControl() || it == '\u2028' || it == '\u2029' }

/** Name as it is compared: trimmed, NFC normalized and case folded. */
internal fun normalizedShelfCollectionName(name: String): String =
  Normalizer.normalize(name.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)

/** Whether two folder names mean the same folder to a user. */
internal fun isSameShelfCollectionName(
  first: String,
  second: String,
): Boolean = normalizedShelfCollectionName(first) == normalizedShelfCollectionName(second)
