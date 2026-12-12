package app.framed.camera.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "photo_projects")
data class PhotoProjectEntity(
    @PrimaryKey val id: String,
    val createdAtEpochMs: Long,
    val originalPath: String,
    val rawDngPath: String? = null,
    val thumbnailPath: String,
    val exifJson: String,
    val recipeJson: String,
    val isEdited: Boolean = false,
    val isImported: Boolean = false,
)

@Dao
interface PhotoProjectDao {
    @Query("SELECT * FROM photo_projects ORDER BY createdAtEpochMs DESC")
    fun observeAll(): Flow<List<PhotoProjectEntity>>

    @Query("SELECT * FROM photo_projects WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): PhotoProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(project: PhotoProjectEntity)

    @Update
    suspend fun update(project: PhotoProjectEntity)

    @Query("DELETE FROM photo_projects WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(
    entities = [PhotoProjectEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class FramedDatabase : RoomDatabase() {
    abstract fun photoProjectDao(): PhotoProjectDao
}
