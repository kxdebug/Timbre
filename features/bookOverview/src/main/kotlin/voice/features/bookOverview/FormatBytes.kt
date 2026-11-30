package voice.features.bookOverview

import voice.core.ui.formatByteSize

/** Short human readable size for the cache dialogs, e.g. `1.4 GB`. */
internal fun formatBytes(bytes: Long): String = formatByteSize(bytes)
