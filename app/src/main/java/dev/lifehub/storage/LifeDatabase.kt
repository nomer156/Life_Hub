package dev.lifehub.storage

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(entities = [Entry::class, dev.lifehub.areas.Asset::class, dev.lifehub.areas.AreaFact::class, DocumentDetails::class, CaptureDraft::class, RestoreReceipt::class,
    dev.lifehub.areas.MoneyPlan::class, dev.lifehub.areas.HomeOption::class, WorkSchedule::class, DayOverride::class,
    FamilyMember::class, Chore::class, Redemption::class, PlannerState::class], version = 12, exportSchema = true)
abstract class LifeDatabase : RoomDatabase(), java.io.Closeable {
    override fun close() = super.close()
    abstract fun entries(): EntryDao
    abstract fun household(): HouseholdDao
    abstract fun planning(): PlannerStateDao

    abstract fun areas(): dev.lifehub.areas.AreaDao

    abstract fun documents(): DocumentDao

    companion object {
        private val migration11To12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN foodIndex INTEGER")
                db.execSQL("ALTER TABLE entries ADD COLUMN foodUnits INTEGER")
                db.execSQL("ALTER TABLE entries ADD COLUMN stocked INTEGER NOT NULL DEFAULT 0")
            }
        }
        private val migration10To11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE day_overrides ADD COLUMN times TEXT NOT NULL DEFAULT ''")
            }
        }
        private val migration9To10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE planner_state (name TEXT NOT NULL PRIMARY KEY, body TEXT NOT NULL)")
            }
        }
        private val migration8To9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE work_schedule ADD COLUMN times TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE family_members ADD COLUMN goal TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE family_members ADD COLUMN goalPrice INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE entries ADD COLUMN shoppingList TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE entries ADD COLUMN quantity TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE entries ADD COLUMN estimate INTEGER")
                db.execSQL("ALTER TABLE entries ADD COLUMN buyerId TEXT")
                db.execSQL("ALTER TABLE entries ADD COLUMN expenseId TEXT")
            }
        }
        private val migration7To8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) = createHousehold(db)
        }
        private val migration6To7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) = dev.lifehub.areas.addPlansAndTracking(db)
        }
        private val migration5To6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE restore_receipt (token TEXT NOT NULL PRIMARY KEY, fileCount INTEGER NOT NULL)")
                db.execSQL("ALTER TABLE document_details ADD COLUMN preferred INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE document_details ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
            }
        }
        private val migration4To5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS capture_drafts (
                    id INTEGER NOT NULL PRIMARY KEY, body TEXT NOT NULL, mode TEXT NOT NULL)""")
            }
        }
        private val migration3To4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS document_details (
                    versionId TEXT NOT NULL PRIMARY KEY, seriesId TEXT NOT NULL,
                    startDay TEXT, endDay TEXT, links TEXT NOT NULL)""")
            }
        }
        private val migration2To3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN day TEXT")
                db.execSQL("ALTER TABLE entries ADD COLUMN snoozeAt INTEGER")
                dev.lifehub.areas.createAreaTables(db)
            }
        }

        private val migration1To2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE entries ADD COLUMN dueAt INTEGER")
            }
        }

        /** Open once on an IO dispatcher. Surface failures to the user without resetting data. */
        fun open(context: Context): LifeDatabase = openNamed(context, "lifehub.db")

        @Synchronized
        internal fun openNamed(context: Context, name: String): LifeDatabase {
            val app = context.applicationContext
            System.loadLibrary("sqlcipher")
            check(SQLiteDatabase.hasCodec())
            val vault = DatabaseKey(app, name)
            val password = vault.load()
            try {
                val database = Room.databaseBuilder(app, LifeDatabase::class.java, vault.database.path)
                    .openHelperFactory(CipherFactory(password))
                    .addMigrations(migration1To2, migration2To3, migration3To4, migration4To5, migration5To6, migration6To7, migration7To8, migration8To9, migration9To10, migration10To11, migration11To12)
                    .enableMultiInstanceInvalidation()
                    .build()
                try {
                    // Force validation and migrations here, rather than at first UI interaction.
                    database.openHelper.writableDatabase
                    return database
                } catch (failure: Throwable) {
                    database.close()
                    throw failure
                }
            } catch (failure: Throwable) {
                password.fill(0)
                throw failure
            }
        }
    }
}

/** SQLCipher can reuse this password for additional connections while the pool is live. */
private class CipherFactory(private val password: ByteArray) : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper {
        val helper = SupportOpenHelperFactory(password).create(configuration)
        return object : SupportSQLiteOpenHelper by helper {
            override fun close() {
                try {
                    helper.close()
                } finally {
                    password.fill(0)
                }
            }
        }
    }
}
