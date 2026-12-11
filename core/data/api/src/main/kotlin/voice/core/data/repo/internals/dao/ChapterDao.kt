package voice.core.data.repo.internals.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import voice.core.data.Chapter
import voice.core.data.ChapterId

@Dao
public interface ChapterDao {

  @Query("SELECT * FROM chapters2 WHERE id = :id")
  public suspend fun chapter(id: ChapterId): Chapter?

  @Query("SELECT * FROM chapters2 WHERE id IN (:ids)")
  public suspend fun chapters(ids: List<ChapterId>): List<Chapter>

  @Query("UPDATE chapters2 SET duration = :duration WHERE id = :id AND duration = :expectedDuration")
  public suspend fun updateDurationIfPresent(
    id: ChapterId,
    expectedDuration: Long,
    duration: Long,
  ): Int

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  public suspend fun insert(chapter: Chapter)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  public suspend fun insertAll(chapters: List<Chapter>)
}
