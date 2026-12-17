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
) {
    fun status(today: LocalDate = LocalDate.now()): String = when {
        startDay == null && endDay == null -> "Срок не задан"
        startDay != null && LocalDate.parse(startDay) > today -> "С $startDay"
        endDay != null && LocalDate.parse(endDay) < today -> "Истёк $endDay"
        endDay != null -> "До $endDay"
        else -> "С $startDay"
    }
}

@Dao
interface DocumentDao {
    @Query("SELECT * FROM document_details")
    fun observe(): Flow<List<DocumentDetails>>

    @Upsert
    suspend fun save(details: DocumentDetails)
}
