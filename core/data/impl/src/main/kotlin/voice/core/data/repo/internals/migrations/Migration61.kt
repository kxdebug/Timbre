package voice.core.data.repo.internals.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.binding

@ContributesIntoSet(
  scope = AppScope::class,
  binding = binding<Migration>(),
)
public class Migration61 : IncrementalMigration(61) {
  override fun migrate(db: SupportSQLiteDatabase) {
    db.execSQL(
      "CREATE TABLE IF NOT EXISTS `remote_url_migration_intents` (" +
        "`ownerId` TEXT NOT NULL, `opId` TEXT NOT NULL, " +
        "`oldPrefix` TEXT NOT NULL, `newPrefix` TEXT NOT NULL, " +
        "`opaqueTargetConfig` TEXT NOT NULL, PRIMARY KEY(`ownerId`))",
    )
    db.execSQL(
      "CREATE UNIQUE INDEX IF NOT EXISTS `index_remote_url_migration_intents_opId` " +
        "ON `remote_url_migration_intents` (`opId`)",
    )
  }
}
