package voice.core.data.repo.internals

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
  tableName = "remote_url_migration_intents",
  indices = [Index(value = ["opId"], unique = true)],
)
public data class RemoteUrlMigrationIntentEntity(
  @PrimaryKey val ownerId: String,
  val opId: String,
  val oldPrefix: String,
  val newPrefix: String,
  val opaqueTargetConfig: String,
)
