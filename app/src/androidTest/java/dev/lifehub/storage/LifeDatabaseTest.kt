package dev.lifehub.storage

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LifeDatabaseTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "fixture-" + UUID.randomUUID() + ".db"
    private val vault = DatabaseKey(context, name)
    private val sample = Entry(id = "test-id", title = "SYNTHETIC-MARKER-0123456789", createdAt = 123L)
    private val keyStore get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Test
    fun encryptedFullTextRussianPrefix() {
        open().use { db ->
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE VIRTUAL TABLE search_fixture USING fts5(body, tokenize='unicode61')")
            sql.execSQL("INSERT INTO search_fixture(body) VALUES(?)", arrayOf("Страхование гаража"))
            sql.query("SELECT count(*) FROM search_fixture WHERE search_fixture MATCH ?", arrayOf("страх*")).use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
        }
    }
    @Before
    fun prepare() {
        System.loadLibrary("sqlcipher")
    }

    @After
    fun cleanup() {
        keyStore.deleteEntry(vault.alias)
        for (suffix in listOf("", "-wal", "-shm", "-journal", ".key", ".key.new", ".key.bak")) {
            File(context.noBackupFilesDir, name + suffix).delete()
        }
    }

    private fun open() = LifeDatabase.openNamed(context, name)

    @Test
    fun encryptedRoundTripAndMutation() = runBlocking {
        open().use { db ->
            db.entries().insert(sample)
            assertTrue(vault.database.length() > 0)
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                val file = File(context.noBackupFilesDir, name + suffix)
                if (file.exists()) {
                    val bytes = file.readBytes().toString(Charsets.ISO_8859_1)
                    assertFalse(bytes.startsWith("SQLite format 3"))
                    assertFalse(bytes.contains(sample.title))
                }
            }
        }
        open().use { db ->
            val dao = db.entries()
            assertEquals(sample, dao.find(sample.id))
            val changed = sample.copy(dueAt = 999L, completed = true)
            assertEquals(1, dao.update(changed))
            assertEquals(changed, dao.find(sample.id))
            assertEquals(1, dao.delete(changed))
            assertEquals(null, dao.find(sample.id))
        }
    }

    @Test
    fun invalidEnvelopeAndMissingKeyNeverResetDatabase() = runBlocking {
        open().use { it.entries().insert(sample) }
        val before = vault.database.readBytes()
        val original = vault.envelope.readBytes()
        val damaged = original.clone()
        damaged[0] = (damaged[0].toInt() xor 1).toByte()
        vault.envelope.writeBytes(damaged)
        assertTrue(runCatching { open().close() }.isFailure)
        assertTrue(vault.database.readBytes().contentEquals(before))

        assertTrue(vault.envelope.delete())
        assertTrue(runCatching { open().close() }.isFailure)
        assertFalse(vault.envelope.exists())
        vault.envelope.writeBytes(original)
        open().use { assertEquals(sample, it.entries().find(sample.id)) }

        val closed = vault.database.readBytes()
        keyStore.deleteEntry(vault.alias)
        assertTrue(runCatching { open().close() }.isFailure)
        assertFalse(keyStore.containsAlias(vault.alias))
        assertTrue(vault.database.readBytes().contentEquals(closed))
    }

    @Test
    fun upgradesEncryptedV1AndPreservesRowsOnReopen() = runBlocking {
        createLegacyDatabase()
        repeat(2) {
            open().use { db ->
                assertEquals(4, db.openHelper.writableDatabase.version)
                assertEquals(sample, db.entries().find(sample.id))
            }
        }
    }

    @Test
    fun wrongPasswordCannotOverwriteExistingRows() = runBlocking {
        open().use { it.entries().insert(sample) }
        val password = vault.load()
        try {
            password[0] = (password[0].toInt() xor 1).toByte()
            val config = SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(vault.database.path)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(db: SupportSQLiteDatabase) = error("Unexpected creation")
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                        error("Unexpected upgrade")
                }).build()
            SupportOpenHelperFactory(password).create(config).use { helper ->
                assertTrue(runCatching { helper.writableDatabase }.isFailure)
            }
        } finally {
            password.fill(0)
        }
        open().use { assertEquals(sample, it.entries().find(sample.id)) }
    }

    @Test
    fun bootRestoresOnlyPendingFutureReminders() = runBlocking {
        open().use { db ->
            val reminder = sample.copy(kind = "REMINDER", dueAt = 101L)
            val dao = db.entries()
            dao.insert(reminder)
            dao.insert(reminder.copy(id = "done", completed = true))
            dao.insert(reminder.copy(id = "past", dueAt = 100L))
            dao.insert(reminder.copy(id = "task", kind = "TASK"))
            dao.insert(reminder.copy(id = "unset", dueAt = null))
            assertEquals(listOf(reminder), dao.upcomingReminders(100L))
        }
    }

    private fun createLegacyDatabase() {
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(vault.database.path)
            .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE TABLE entries (id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, " +
                            "kind TEXT NOT NULL, createdAt INTEGER NOT NULL, completed INTEGER NOT NULL)"
                    )
                    db.execSQL(
                        "INSERT INTO entries VALUES (?, ?, ?, ?, ?)",
                        arrayOf<Any>(sample.id, sample.title, sample.kind, sample.createdAt, 0)
                    )
                }

                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) =
                    error("Fixture must be new")
            }).build()
        val password = vault.load()
        try {
            SupportOpenHelperFactory(password).create(config).use { it.writableDatabase }
        } finally {
            password.fill(0)
        }
    }
}
