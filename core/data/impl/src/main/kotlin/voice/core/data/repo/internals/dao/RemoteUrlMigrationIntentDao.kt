package voice.core.data.repo.internals.dao

import androidx.room.Dao
import androidx.room.Query
import voice.core.data.repo.internals.RemoteUrlMigrationIntentEntity

@Dao
public interface RemoteUrlMigrationIntentDao {
  @Query("SELECT * FROM remote_url_migration_intents ORDER BY ownerId")
  public suspend fun all(): List<RemoteUrlMigrationIntentEntity>

  @Query("SELECT * FROM remote_url_migration_intents WHERE ownerId = :ownerId")
  public suspend fun forOwner(ownerId: String): RemoteUrlMigrationIntentEntity?
}
