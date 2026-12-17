package dev.lifehub.storage

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

@Entity(tableName = "document_details")
data class DocumentDetails(
    @PrimaryKey val versionId: String,
    val seriesId: String,
    val startDay: String? = null,
    val endDay: String? = null,
    val links: String = "",
    @ColumnInfo(defaultValue = "0") val preferred: Boolean = false,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false,
) {
    fun status(today: LocalDate = LocalDate.now()): String = when {
        startDay == null && endDay == null -> "Срок не задан"
        startDay != null && LocalDate.parse(startDay) > today -> "С $startDay"
        endDay != null && LocalDate.parse(endDay) < today -> "Истёк $endDay"
        endDay != null -> "До $endDay"
        else -> "С $startDay"
    }
}

@Entity(tableName = "restore_receipt")
data class RestoreReceipt(@PrimaryKey val token: String, val fileCount: Int)

@Dao
interface DocumentDao {
    @Query("SELECT * FROM document_details")
    fun observe(): Flow<List<DocumentDetails>>

    @Query("SELECT * FROM restore_receipt WHERE token=:token")
    suspend fun receipt(token: String): RestoreReceipt?

    @Query("DELETE FROM document_details WHERE versionId = :id")
    suspend fun forget(id: String)

    @Query("UPDATE document_details SET preferred = 0 WHERE seriesId = :seriesId")
    suspend fun resetChoice(seriesId: String)

    @Upsert
    suspend fun write(details: DocumentDetails)

    @Transaction
    suspend fun save(details: DocumentDetails) {
        if (details.preferred) resetChoice(details.seriesId)
        write(details)
    }
}
