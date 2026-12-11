package voice.core.common

// Isolate the real permit acquisition function while playback is idle.
// The production gate also runs block() immediately in that state.
class PlaybackIoGate {
  suspend fun <T> whilePlaybackLoads(block: suspend () -> T): T = block()
}
