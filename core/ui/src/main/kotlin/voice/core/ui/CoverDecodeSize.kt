package voice.core.ui

/**
 * Decode size of the player cover.
 *
 * The shelf card decodes its cover at card size, which is a different Coil
 * cache key than the full screen player cover. Without a shared, explicit size
 * the player had to decode (or download) again, and the cover was blank for
 * that moment - visible right in the middle of the shared element transition.
 * The shelf now prefetches with this size on tap and the player requests the
 * same one, so the bitmap is already cached when the transition starts.
 */
const val PLAYER_COVER_DECODE_PX: Int = 1024
