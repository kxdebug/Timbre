package voice.core.common

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Serializes remote identity changes with operations that retain those identities while writing. */
@SingleIn(AppScope::class)
@Inject
public class RemoteLibraryMutationGate {
  private val mutex = Mutex()

  /** Non-reentrant: nested operations must use their caller's already-locked implementation. */
  public suspend fun <T> withLock(block: suspend () -> T): T = mutex.withLock { block() }
}
