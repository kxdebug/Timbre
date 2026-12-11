package voice.core.data.repo

/** The committed URL rewrite and the owning module's encrypted target configuration. */
public data class RemoteUrlMigrationIntent(
  val opId: String,
  val ownerId: String,
  val oldPrefix: String,
  val newPrefix: String,
  val opaqueTargetConfig: String,
)
