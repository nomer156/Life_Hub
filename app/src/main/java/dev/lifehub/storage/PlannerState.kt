package dev.lifehub.storage

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** Personal calculation inputs only. Receipts and other facts stay in their own tables. */
@Entity(tableName = "planner_state")
data class PlannerState(@PrimaryKey val name: String, val body: String) {
    fun values(): Map<String, String> {
        require(body.length in 2..20000)
        val json = JSONObject(body)
        val fields = json.keys().asSequence().associateWith { key ->
            require(key.length in 1..50)
            (json.get(key) as String).also { require(it.length <= 160) }
        }
        when (name) {
            "menu" -> dev.lifehub.validateMealPlan(fields)
            else -> error("Unknown planner")
        }
        return fields
    }
}

@Dao
abstract class PlannerStateDao {
    @Query("SELECT * FROM planner_state WHERE name=:name")
    abstract fun observe(name: String): Flow<PlannerState?>

    @Query("SELECT * FROM planner_state WHERE name=:name")
    abstract suspend fun read(name: String): PlannerState?

    @Query("DELETE FROM planner_state WHERE name=:name")
    abstract suspend fun remove(name: String)

    @Upsert
    protected abstract suspend fun put(row: PlannerState)

    @Transaction
    open suspend fun save(name: String, values: Map<String, String>) {
        val row = PlannerState(name, JSONObject(values).toString())
        row.values()
        put(row)
    }
}
