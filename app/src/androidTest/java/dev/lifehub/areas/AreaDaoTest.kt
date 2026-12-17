package dev.lifehub.areas

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lifehub.storage.LifeDatabase
import dev.lifehub.storage.DatabaseKey
import java.io.File
import java.security.KeyStore
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AreaDaoTest {
    @Test fun oneServiceExpenseAndOneDeadlineAcrossRetriesAndEdits() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val name = "area-" + UUID.randomUUID() + ".db"
        try {
            LifeDatabase.openNamed(app, name).use { db ->
                val dao = db.areas()
                val car = Asset(title = "Test", kind = "CAR")
                dao.add(car)
                val oil = AreaFact(assetId = car.id, preset = "OIL", title = "test",
                    onDay = LocalDate.now().toEpochDay(), reading = 500L, amount = 15000L, distance = 2000L)
                dao.save(oil)
                dao.save(oil)
                val rows = dao.observeFacts().first()
                assertEquals(15000L, rows.single().amount)
                assertEquals(2500L, deadlines(rows).single().km)
                dao.save(oil.copy(revision = 2, amount = 34500L, distance = 3000L))
                val changed = dao.observeFacts().first()
                assertEquals(34500L, changed.single().amount)
                assertEquals(3500L, deadlines(changed).single().km)
                dao.save(changed.single().copy(revision = 3, deleted = true))
                assertTrue(runCatching { dao.save(oil) }.isFailure)
                assertTrue(dao.observeFacts().first().isEmpty())
            }
        } finally {
            val vault = DatabaseKey(app, name)
            KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(vault.alias)
            for (suffix in listOf("", "-wal", "-shm", "-journal", ".key", ".key.new", ".key.bak")) {
                File(app.noBackupFilesDir, name + suffix).delete()
            }
        }
    }
}
