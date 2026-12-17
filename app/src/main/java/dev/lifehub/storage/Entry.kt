package dev.lifehub.storage

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import java.util.UUID
import kotlinx.coroutines.flow.Flow

/** Personal, local-only capture. Epoch milliseconds for both timestamps. */
@Entity(tableName = "entries")
data class Entry(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val kind: String = "TASK",
    val createdAt: Long = System.currentTimeMillis(),
    val dueAt: Long? = null,
    val completed: Boolean = false,
    val day: String? = null,
    val snoozeAt: Long? = null,
)

@Dao
interface EntryDao {
    @Query("SELECT * FROM entries ORDER BY createdAt DESC, id ASC")
    fun observeAll(): Flow<List<Entry>>

    @Query("SELECT * FROM entries WHERE id = :id")
    suspend fun find(id: String): Entry?

    @Query("SELECT * FROM entries WHERE kind IN ('REMINDER','EVENT_ALERT') AND completed = 0 AND COALESCE(snoozeAt,dueAt) > :after ORDER BY dueAt, id")
    suspend fun upcomingReminders(after: Long): List<Entry>

    @Insert
    suspend fun insert(entry: Entry): Long

    @Update
    suspend fun update(entry: Entry): Int

    @Delete
    suspend fun delete(entry: Entry): Int
}
