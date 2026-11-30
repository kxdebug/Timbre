package voice.core.online

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.ConcurrentHashMap

/**
 * One chapter, one writer.
 *
 * Two things download chapters: the cache job the user started and the
 * automatic prefetch. Both write the same `.tmp` file before publishing it, so
 * two transfers of the same chapter would interleave into one corrupt file.
 * Whoever gets the chapter first owns it; the other one skips it and lets the
 * next run see the finished file.
 */
@SingleIn(AppScope::class)
@Inject
public class OnlineChapterWriteGuard {

  private val writing = ConcurrentHashMap.newKeySet<String>()

  /** True when the caller may write [ref] now; it has to [release] it later. */
  public fun tryAcquire(ref: OnlineChapterRef): Boolean = writing.add(keyOf(ref))

  public fun release(ref: OnlineChapterRef) {
    writing.remove(keyOf(ref))
  }

  private fun keyOf(ref: OnlineChapterRef): String = "${ref.source}|${ref.bookId}|${ref.chapterId}"
}
