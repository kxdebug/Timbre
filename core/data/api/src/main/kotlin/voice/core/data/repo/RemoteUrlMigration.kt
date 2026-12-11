package voice.core.data.repo

/**
 * Rewrites ids belonging to a remote server while preserving the rows that
 * contain playback state and bookmarks.
 */
public interface RemoteUrlMigration {

  /** Returns committed work that has not yet published and acknowledged its target. */
  public suspend fun pending(ownerId: String? = null): List<RemoteUrlMigrationIntent>

  /** Atomically rewrites Room ids and records the exact intent; an identical retry is a no-op. */
  public suspend fun commit(intent: RemoteUrlMigrationIntent)

  /** Refreshes caches and shelf memberships for an exact pending intent, without rewriting Room ids. */
  public suspend fun resume(intent: RemoteUrlMigrationIntent)

  /** Removes only the exact pending intent, after its owner has published the target configuration. */
  public suspend fun acknowledge(intent: RemoteUrlMigrationIntent)

  /**
   * Replaces [oldPrefix] with [newPrefix] in remote book/chapter ids and
   * related progress and bookmark columns, atomically in Room, then migrates
   * bookshelf memberships. A bookshelf write failure propagates after Room has
   * committed; retrying completes that stage even when no old Room rows remain.
   * Equal normalized roots are a no-op. Distinct roots that contain each other
   * at a slash boundary are rejected before either store changes.
   */
  public suspend fun migrate(
    oldPrefix: String,
    newPrefix: String,
  )
}
