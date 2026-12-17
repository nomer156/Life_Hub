package dev.lifehub.areas

import androidx.room.*
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Entity(tableName = "area_assets")
data class Asset(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val title: String,
    val kind: String,
    val archived: Boolean = false,
)

@Entity(
    tableName = "area_facts",
    foreignKeys = [ForeignKey(entity = Asset::class, parentColumns = ["id"], childColumns = ["assetId"])],
    indices = [Index("assetId", "preset", "onDay")],
)
data class AreaFact(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val assetId: String?,
    val preset: String,
    val title: String,
    val onDay: Long,
    val amount: Long? = null,
    val reading: Long? = null,
    val months: Int? = null,
    val distance: Long? = null,
    val created: Long = System.currentTimeMillis(),
    val revision: Long = 1,
    val deleted: Boolean = false,
)

/** Expenses and deadlines are projections of the same revision, never parallel writes. */
@Dao
abstract class AreaDao {
    @Query("SELECT * FROM area_assets ORDER BY title, id")
    abstract fun observeAssets(): Flow<List<Asset>>

    @Query("SELECT * FROM area_facts WHERE deleted = 0 ORDER BY onDay DESC, created DESC, id DESC")
    abstract fun observeFacts(): Flow<List<AreaFact>>

    @Insert
    abstract suspend fun add(asset: Asset)

    @Update
    abstract suspend fun change(asset: Asset): Int

    @Insert
    protected abstract suspend fun insertFact(fact: AreaFact)

    @Update
    protected abstract suspend fun replaceFact(fact: AreaFact): Int

    @Query("SELECT * FROM area_facts WHERE id=:id")
    protected abstract suspend fun previous(id: String): AreaFact?

    @Query("SELECT * FROM area_assets WHERE id=:id")
    protected abstract suspend fun owner(id: String): Asset?

    @Query("SELECT * FROM area_facts WHERE assetId=:id AND deleted=0 AND reading IS NOT NULL")
    protected abstract suspend fun readings(id: String): List<AreaFact>

    @Transaction
    open suspend fun save(fact: AreaFact) {
        val old = previous(fact.id)
        if (old == fact) return
        require(fact.revision == (old?.revision ?: 0L) + 1L)
        if (old != null) {
            require(!old.deleted && old.assetId == fact.assetId && old.preset == fact.preset && old.created == fact.created)
        } else require(!fact.deleted)
        val asset = fact.assetId?.let { requireNotNull(owner(it)) }
        require(asset?.archived != true)
        val preset = Tool.valueOf(fact.preset)
        require(preset in tools(asset?.let { Kind.valueOf(it.kind) }))
        if (!fact.deleted) {
            validate(fact, preset)
            if (asset != null && preset.cumulative) {
                require(validReading(fact, readings(asset.id))) { "reading" }
            }
        }
        if (old == null) insertFact(fact) else check(replaceFact(fact) == 1)
    }
}

fun createAreaTables(db: SupportSQLiteDatabase) {
    db.execSQL("""CREATE TABLE IF NOT EXISTS area_assets (
        id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, kind TEXT NOT NULL, archived INTEGER NOT NULL)""")
    db.execSQL("""CREATE TABLE IF NOT EXISTS area_facts (
        id TEXT NOT NULL PRIMARY KEY, assetId TEXT, preset TEXT NOT NULL, title TEXT NOT NULL,
        onDay INTEGER NOT NULL, amount INTEGER, reading INTEGER, months INTEGER, distance INTEGER,
        created INTEGER NOT NULL, revision INTEGER NOT NULL, deleted INTEGER NOT NULL,
        FOREIGN KEY(assetId) REFERENCES area_assets(id) ON UPDATE NO ACTION ON DELETE NO ACTION)""")
    db.execSQL("CREATE INDEX IF NOT EXISTS index_area_facts_assetId_preset_onDay ON area_facts(assetId,preset,onDay)")
}
