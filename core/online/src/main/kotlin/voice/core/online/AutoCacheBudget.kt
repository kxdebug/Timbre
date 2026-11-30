package voice.core.online

/**
 * Pure eviction math of the prefetch budget: which auto cached chapters have
 * to go so the rest fits [budgetBytes]. Kept free of files so the order and
 * the protection rule are testable without downloading hundreds of megabytes.
 */
internal object AutoCacheBudget {

  /**
   * The entries to drop, oldest first. The chapter in [keep] is never dropped:
   * it was just stored, and dropping it would throw the transfer away. When
   * [keep] alone is larger than the budget the caller has to drop it itself -
   * this function cannot, so it returns the others only.
   */
  fun evictions(
    entries: List<OnlineAutoCacheIndex.Entry>,
    budgetBytes: Long,
    keep: OnlineChapterRef?,
  ): List<OnlineAutoCacheIndex.Entry> {
    var total = entries.sumOf { it.bytes }
    if (total <= budgetBytes) return emptyList()
    val victims = ArrayList<OnlineAutoCacheIndex.Entry>()
    for (entry in entries.sortedBy { it.cachedAtMs }) {
      if (total <= budgetBytes) break
      if (keep != null && entry.matches(keep)) continue
      victims.add(entry)
      total -= entry.bytes
    }
    return victims
  }

  private fun OnlineAutoCacheIndex.Entry.matches(ref: OnlineChapterRef): Boolean {
    return source == ref.source && bookId == ref.bookId && chapterId == ref.chapterId
  }
}
