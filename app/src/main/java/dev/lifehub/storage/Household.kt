package dev.lifehub.storage

import androidx.room.*
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.util.UUID

@Entity(tableName = "work_schedule")
data class WorkSchedule(@PrimaryKey val id: Int = 1, val anchor: Long, val pattern: String, val holidays: Boolean = true,
    @ColumnInfo(defaultValue = "''") val times: String = "")

@Entity(tableName = "day_overrides")
data class DayOverride(@PrimaryKey val day: Long, val status: String,
    @ColumnInfo(defaultValue = "''") val times: String = "")

@Entity(tableName = "family_members")
data class FamilyMember(@PrimaryKey val id: String = UUID.randomUUID().toString(), val name: String, val archived: Boolean = false,
    @ColumnInfo(defaultValue = "''") val goal: String = "",
    @ColumnInfo(defaultValue = "0") val goalPrice: Int = 0)

@Entity(tableName = "chores", indices = [Index("memberId")],
    foreignKeys = [ForeignKey(entity = FamilyMember::class, parentColumns = ["id"], childColumns = ["memberId"])])
data class Chore(@PrimaryKey val id: String = UUID.randomUUID().toString(), val memberId: String,
    val title: String, val points: Int, val dueDay: Long? = null,
    val created: Long = System.currentTimeMillis(), val finished: Long? = null)

@Entity(tableName = "redemptions", indices = [Index("memberId")],
    foreignKeys = [ForeignKey(entity = FamilyMember::class, parentColumns = ["id"], childColumns = ["memberId"])])
data class Redemption(@PrimaryKey val id: String = UUID.randomUUID().toString(), val memberId: String,
    val title: String, val price: Int, val created: Long = System.currentTimeMillis())

internal fun validDay(day: Long) = LocalDate.ofEpochDay(day).year in 1..9999

@Dao
abstract class HouseholdDao {
    @Query("SELECT * FROM work_schedule WHERE id=1")
    abstract fun schedule(): Flow<WorkSchedule?>
    @Query("SELECT * FROM day_overrides ORDER BY day")
    abstract fun overrides(): Flow<List<DayOverride>>
    @Upsert protected abstract suspend fun writeSchedule(value: WorkSchedule)
    @Upsert protected abstract suspend fun writeOverride(value: DayOverride)
    @Query("DELETE FROM day_overrides WHERE day=:day")
    protected abstract suspend fun deleteOverride(day: Long)
    @Query("SELECT * FROM work_schedule WHERE id=1")
    protected abstract suspend fun currentSchedule():WorkSchedule?
    @Query("SELECT * FROM day_overrides")
    protected abstract suspend fun currentOverrides():List<DayOverride>

    private suspend fun checkNeighbours() {
        val rule=currentSchedule() ?: dev.lifehub.planner.weekdaySchedule(LocalDate.now())
        require(dev.lifehub.planner.compatibleOverrides(rule,currentOverrides())) { "overlap" }
    }
    @Transaction
    open suspend fun clearOverride(day: Long) {
        deleteOverride(day)
        checkNeighbours()
    }
    @Transaction
    open suspend fun saveSchedule(value: WorkSchedule) {
        require(value.id == 1 && validDay(value.anchor) && value.pattern.length in 1..366 &&
            value.pattern.all { it == '0' || it == '1' })
        require(dev.lifehub.planner.validShiftTimes(value.pattern, value.times))
        writeSchedule(value)
        checkNeighbours()
    }
    @Transaction
    open suspend fun setOverride(value: DayOverride) {
        require(validDay(value.day) && value.status in setOf("WORK", "OFF", "HOLIDAY"))
        require(dev.lifehub.planner.validOverride(value.status, value.times))
        writeOverride(value)
        checkNeighbours()
    }

    @Query("SELECT * FROM family_members ORDER BY archived, name")
    abstract fun members(): Flow<List<FamilyMember>>
    @Query("SELECT * FROM chores ORDER BY finished IS NOT NULL, dueDay IS NULL, dueDay, created DESC")
    abstract fun chores(): Flow<List<Chore>>
    @Query("SELECT * FROM redemptions ORDER BY created DESC")
    abstract fun redemptions(): Flow<List<Redemption>>

    @Query("SELECT * FROM family_members WHERE id=:id AND archived=0")
    protected abstract suspend fun active(id: String): FamilyMember?
    @Query("SELECT * FROM chores WHERE id=:id")
    protected abstract suspend fun find(id: String): Chore?
    @Query("SELECT EXISTS(SELECT 1 FROM chores WHERE memberId=:id AND finished IS NULL)")
    protected abstract suspend fun hasOpen(id: String): Boolean
    @Query("""SELECT COALESCE((SELECT SUM(points) FROM chores WHERE memberId=:id AND finished IS NOT NULL),0)
             - COALESCE((SELECT SUM(price) FROM redemptions WHERE memberId=:id),0)""")
    protected abstract suspend fun balance(id: String): Long

    @Query("UPDATE entries SET buyerId=NULL WHERE buyerId=:id AND completed=0 AND kind='SHOPPING'")
    protected abstract suspend fun releaseShopping(id: String)

    @Transaction
    open suspend fun claimGoal(person: FamilyMember) {
        require(active(person.id) == person && person.goal.isNotBlank())
        redeem(Redemption(memberId = person.id, title = person.goal, price = person.goalPrice))
        writeMember(person.copy(goal = "", goalPrice = 0))
    }

    @Upsert protected abstract suspend fun writeMember(value: FamilyMember)
    @Upsert protected abstract suspend fun writeChore(value: Chore)
    @Delete protected abstract suspend fun deleteChore(value: Chore)
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun spend(value: Redemption): Long

    @Transaction
    open suspend fun saveMember(value: FamilyMember) {
        require(value.name.isNotBlank() && value.name.length <= 40)
        require(!value.archived || !hasOpen(value.id))
        require((value.goal.isEmpty() && value.goalPrice == 0) ||
            (value.goal.isNotBlank() && value.goal.length <= 150 && value.goalPrice in 1..100000))
        if (value.archived) releaseShopping(value.id)
        writeMember(value)
    }

    @Transaction
    open suspend fun saveChore(value: Chore) {
        require(value.title.isNotBlank() && value.title.length <= 150 && value.points in 1..100)
        require(value.dueDay == null || validDay(value.dueDay))
        val old = find(value.id)
        require(value.finished == null && old?.finished == null && active(value.memberId) != null)
        require(old == null || old.created == value.created)
        writeChore(value)
    }

    @Transaction
    open suspend fun removeChore(value: Chore) {
        require(value.finished == null && find(value.id) == value)
        deleteChore(value)
    }

    // One finished row is the only source of both XP and earned coins.
    @Transaction
    open suspend fun complete(value: Chore) {
        require(value.finished == null && find(value.id) == value && active(value.memberId) != null)
        writeChore(value.copy(finished = System.currentTimeMillis()))
    }

    @Transaction
    open suspend fun undo(value: Chore) {
        require(value.finished != null && find(value.id) == value && active(value.memberId) != null)
        require(balance(value.memberId) >= value.points)
        writeChore(value.copy(finished = null))
    }

    @Transaction
    open suspend fun redeem(value: Redemption) {
        require(value.title.isNotBlank() && value.title.length <= 150 && value.price in 1..100000)
        require(active(value.memberId) != null && balance(value.memberId) >= value.price)
        require(spend(value) != -1L)
    }
}

internal fun createHousehold(db: SupportSQLiteDatabase) {
    db.execSQL("CREATE TABLE work_schedule (id INTEGER NOT NULL PRIMARY KEY, anchor INTEGER NOT NULL, pattern TEXT NOT NULL, holidays INTEGER NOT NULL)")
    db.execSQL("CREATE TABLE day_overrides (day INTEGER NOT NULL PRIMARY KEY, status TEXT NOT NULL)")
    db.execSQL("CREATE TABLE family_members (id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, archived INTEGER NOT NULL)")
    val parent = "FOREIGN KEY(memberId) REFERENCES family_members(id) ON UPDATE NO ACTION ON DELETE NO ACTION"
    db.execSQL("""CREATE TABLE chores (id TEXT NOT NULL PRIMARY KEY, memberId TEXT NOT NULL, title TEXT NOT NULL,
        points INTEGER NOT NULL, dueDay INTEGER, created INTEGER NOT NULL, finished INTEGER, $parent)""")
    db.execSQL("CREATE INDEX index_chores_memberId ON chores(memberId)")
    db.execSQL("""CREATE TABLE redemptions (id TEXT NOT NULL PRIMARY KEY, memberId TEXT NOT NULL, title TEXT NOT NULL,
        price INTEGER NOT NULL, created INTEGER NOT NULL, $parent)""")
    db.execSQL("CREATE INDEX index_redemptions_memberId ON redemptions(memberId)")
}
