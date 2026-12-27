package dev.lifehub.storage

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import androidx.room.Upsert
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
    val assetId: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "''") val shoppingList: String = "",
    @androidx.room.ColumnInfo(defaultValue = "''") val quantity: String = "",
    val estimate: Long? = null,
    val buyerId: String? = null,
    val expenseId: String? = null,
    val foodIndex: Int? = null,
    val foodUnits: Int? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val stocked: Boolean = false,
)

/** A draft is never a task and never triggers effects or notifications. */
@Entity(tableName = "capture_drafts")
data class CaptureDraft(@PrimaryKey val id: Int = 1, val body: String = "", val mode: String = "TASK")

@Dao
interface EntryDao {
    @Query("SELECT * FROM capture_drafts WHERE id = 1")
    suspend fun draft(): CaptureDraft?

    @Query("SELECT EXISTS(SELECT 1 FROM entries WHERE kind = 'SHOPPING' AND shoppingList = :name)")
    suspend fun hasShoppingList(name: String): Boolean

    @Upsert
    suspend fun rememberDraft(value: CaptureDraft)

    @Query("DELETE FROM capture_drafts WHERE id = 1")
    suspend fun clearDraft()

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
