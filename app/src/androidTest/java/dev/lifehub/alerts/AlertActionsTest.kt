package dev.lifehub.alerts

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lifehub.storage.DatabaseKey
import dev.lifehub.storage.Entry
import dev.lifehub.storage.LifeDatabase
import java.io.File
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AlertActionsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val name = "alert-fixture-" + UUID.randomUUID() + ".db"
    private val vault = DatabaseKey(context, name)
    private val due = System.currentTimeMillis() - 60_000
    private val entry = Entry(title = "Synthetic", kind = "EVENT_ALERT", dueAt = due)
    private val done = "dev.lifehub.alerts.DONE"
    private val snooze = "dev.lifehub.alerts.SNOOZE"

    @After fun cleanup() {
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(vault.alias)
        for (suffix in listOf("", "-wal", "-shm", "-journal", ".key", ".key.new", ".key.bak")) {
            File(context.noBackupFilesDir, name + suffix).delete()
        }
    }

    @Test fun snoozeKeepsOriginalEventAndRejectsStaleActions() = runBlocking {
        LifeDatabase.openNamed(context, name).use { db ->
            db.entries().insert(entry)
            val start = System.currentTimeMillis()
            val updated = requireNotNull(Alerts.applyAction(db, entry.id, snooze, due, false, false))
            assertEquals(entry.dueAt, updated.dueAt)
            assertTrue(requireNotNull(updated.snoozeAt) >= start + 900_000)
            assertNull(Alerts.applyAction(db, entry.id, snooze, due, false, false))
            assertNull(Alerts.applyAction(db, entry.id, done, due, false, false))
            assertEquals(updated, db.entries().find(entry.id))
        }
    }

    @Test fun completionIsIdempotentAndRequiresUnlockedAccess() = runBlocking {
        LifeDatabase.openNamed(context, name).use { db ->
            db.entries().insert(entry)
            assertNull(Alerts.applyAction(db, entry.id, done, due, true, false))
            assertNull(Alerts.applyAction(db, entry.id, snooze, due, false, true))
            assertNull(Alerts.applyAction(db, entry.id, "unknown", due, false, false))
            assertNull(Alerts.applyAction(db, entry.id, done, due - 1, false, false))
            assertEquals(entry, db.entries().find(entry.id))
            assertEquals(entry.copy(completed = true), Alerts.applyAction(db, entry.id, done, due, false, false))
            assertNull(Alerts.applyAction(db, entry.id, done, due, false, false))
            assertTrue(requireNotNull(db.entries().find(entry.id)).completed)
        }
    }
}
