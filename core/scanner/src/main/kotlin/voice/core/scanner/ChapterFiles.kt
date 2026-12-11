package voice.core.scanner

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import voice.core.common.comparator.NaturalOrderComparator
import voice.core.documentfile.CachedDocumentFile

internal suspend fun List<CachedDocumentFile>.inDisplayOrder(): List<CachedDocumentFile> {
  return map { it to (it.name() ?: it.uri.toString()) }
    .sortedWith { left, right ->
      NaturalOrderComparator.stringComparator.compare(left.second, right.second)
        .takeIf { it != 0 } ?: left.first.uri.toString().compareTo(right.first.uri.toString())
    }
    .map { it.first }
}

internal fun CachedDocumentFile.walkInDisplayOrder(): Flow<CachedDocumentFile> = flow {
  suspend fun kotlinx.coroutines.flow.FlowCollector<CachedDocumentFile>.walk(file: CachedDocumentFile) {
    emit(file)
    if (file.isDirectory()) {
      file.children().inDisplayOrder().forEach { walk(it) }
    }
  }
  walk(this@walkInDisplayOrder)
}
