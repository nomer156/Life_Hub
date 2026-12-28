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
    @ColumnInfo(defaultValue = "''") val category: String = "",
    @ColumnInfo(defaultValue = "''") val track: String = "",
    val expiry: Long? = null,
    val odometer: Long? = null,
    @ColumnInfo(defaultValue = "0") val fullTank: Boolean = false,
    val planId: String? = null,
    val occurrence: Long? = null,
)

/** Expenses and deadlines are projections of the same revision, never parallel writes. */
@Dao
abstract class AreaDao {
    @Query("SELECT * FROM home_options ORDER BY position")
    abstract fun home(): Flow<List<HomeOption>>

    @Query("DELETE FROM home_options")
    protected abstract suspend fun clearHome()

    @Insert
    protected abstract suspend fun insertPins(items: List<HomeOption>)

    @Transaction
    open suspend fun setHome(order: List<Section>) {
        clearHome()
        insertPins(order.distinct().mapIndexed { i, section -> HomeOption(section.name, i) })
    }

    @Query("SELECT * FROM money_plans WHERE active = 1 ORDER BY title")
    abstract fun plans(): Flow<List<MoneyPlan>>

    @Query("SELECT * FROM money_plans ORDER BY title, id")
    abstract fun allPlans(): Flow<List<MoneyPlan>>

    @Query("SELECT * FROM money_plans WHERE id=:id")
    protected abstract suspend fun plan(id: String): MoneyPlan?

    @Query("SELECT * FROM area_facts WHERE planId=:id AND deleted=0")
    protected abstract suspend fun payments(id: String): List<AreaFact>

    @Upsert
    protected abstract suspend fun upsertPlan(plan: MoneyPlan)

    @Transaction
    open suspend fun savePlan(value: MoneyPlan) {
        value.checkValues()
        val previous = plan(value.id)
        if (previous != null && payments(value.id).isNotEmpty()) {
            require(previous.interval == value.interval && previous.anchor == value.anchor)
        }
        upsertPlan(value)
    }

    @Transaction
    open suspend fun pay(
        expected: MoneyPlan, due: Long, actual: Long = expected.amount, updateRate: Boolean = false,
    ): Boolean {
        require(expected.active && expected == plan(expected.id) && !expected.budget)
        require(actual in 1..999_999_999_999L)
        if (expected.due(payments(expected.id)).toEpochDay() != due) return false
        val fact = AreaFact(assetId = null, preset = Tool.EXPENSE.name, title = expected.title,
            onDay = java.time.LocalDate.now().toEpochDay(), amount = actual,
            planId = expected.id, occurrence = due, category = expected.category)
        insertFact(fact)
        if (updateRate && actual != expected.amount) upsertPlan(expected.copy(amount = actual))
        return true
    }

    @Query("SELECT * FROM area_facts WHERE preset='INCOME' AND deleted=0 AND track IN (:advance,:salary)")
    abstract fun wages(advance:String, salary:String):Flow<List<AreaFact>>

    @Query("SELECT EXISTS(SELECT 1 FROM area_facts WHERE preset='INCOME' AND deleted=0 AND track=:track)")
    protected abstract suspend fun wageRecorded(track:String):Boolean

    @Transaction
    open suspend fun postWage(fact:AreaFact):Boolean {
        require(fact.preset=="INCOME" && validWageKey(fact.track))
        if(wageRecorded(fact.track)) return false
        save(fact)
        return true
    }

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

    @Query("SELECT * FROM area_facts WHERE assetId=:id AND deleted=0 AND (reading IS NOT NULL OR odometer IS NOT NULL)")
    protected abstract suspend fun readings(id: String): List<AreaFact>

    @Transaction
    open suspend fun save(fact: AreaFact) {
        val old = previous(fact.id)
        if (old == fact) return
        require(fact.revision == (old?.revision ?: 0L) + 1L)
        if (old != null) {
            require(old.planId == fact.planId && old.occurrence == fact.occurrence)
            require(!old.deleted && old.assetId == fact.assetId && old.preset == fact.preset && old.created == fact.created)
        } else require(!fact.deleted && fact.planId == null && fact.occurrence == null)
        val asset = fact.assetId?.let { requireNotNull(owner(it)) }
        require(asset?.archived != true)
        val preset = Tool.valueOf(fact.preset)
        require(preset in tools(asset?.let { Kind.valueOf(it.kind) }))
        if (!fact.deleted) {
            validate(fact, preset)
            if (asset != null && (preset.cumulative || fact.odometer != null)) {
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

fun addPlansAndTracking(sql: SupportSQLiteDatabase) {
    sql.execSQL("ALTER TABLE entries ADD COLUMN assetId TEXT")
    sql.execSQL("""CREATE TABLE home_options (section TEXT NOT NULL PRIMARY KEY, position INTEGER NOT NULL)""")
    sql.execSQL("""CREATE TABLE money_plans (
        id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, amount INTEGER NOT NULL,
        anchor INTEGER NOT NULL, interval INTEGER NOT NULL, category TEXT NOT NULL, active INTEGER NOT NULL)""")
    listOf("category", "track").forEach { column ->
        sql.execSQL("ALTER TABLE area_facts ADD COLUMN $column TEXT NOT NULL DEFAULT ''")
    }
    sql.execSQL("ALTER TABLE area_facts ADD COLUMN expiry INTEGER")
    sql.execSQL("ALTER TABLE area_facts ADD COLUMN odometer INTEGER")
    sql.execSQL("ALTER TABLE area_facts ADD COLUMN fullTank INTEGER NOT NULL DEFAULT 0")
    sql.execSQL("ALTER TABLE area_facts ADD COLUMN planId TEXT")
    sql.execSQL("ALTER TABLE area_facts ADD COLUMN occurrence INTEGER")
}

internal fun validWageKey(value:String):Boolean {
    val parts=value.split(':')
    if (parts.size!=3 || parts.first()!="wage" || parts.last() !in setOf("advance","salary")) return false
    val month=runCatching { java.time.YearMonth.parse(parts[1]) }.getOrNull() ?: return false
    return month.year in 1900..9999 && month.toString()==parts[1]
}
