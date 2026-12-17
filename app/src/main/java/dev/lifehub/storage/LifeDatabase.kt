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

@Database(entities = [Entry::class], version = 2, exportSchema = true)
abstract class LifeDatabase : RoomDatabase(), java.io.Closeable {
    override fun close() = super.close()
    abstract fun entries(): EntryDao

    companion object {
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
                    .addMigrations(migration1To2)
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
