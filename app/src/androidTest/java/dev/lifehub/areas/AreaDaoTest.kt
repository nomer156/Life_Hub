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
                val subscription = MoneyPlan(title = "Test", amount = 1550, anchor = LocalDate.now().toEpochDay(), interval = 1)
                dao.savePlan(subscription)
                assertTrue(dao.pay(subscription, subscription.anchor))
                assertFalse(dao.pay(subscription, subscription.anchor))
                val payment = dao.observeFacts().first().single { it.planId == subscription.id }
                assertEquals(1550L, payment.amount)
                assertTrue(runCatching { dao.savePlan(subscription.copy(interval = 3)) }.isFailure)
                dao.save(payment.copy(deleted = true, revision = 2))
                // Removing a payment reopens only that occurrence. A repeated tap still has no effect.
                assertTrue(dao.pay(subscription, subscription.anchor))
                assertFalse(dao.pay(subscription, subscription.anchor))
                val paidAgain = dao.observeFacts().first().single()
                assertNotEquals(payment.id, paidAgain.id)
                assertEquals(payment.occurrence, paidAgain.occurrence)
                dao.save(paidAgain.copy(deleted = true, revision = 2))
                dao.setHome(listOf(Section.MONEY, Section.HOME, Section.MONEY))
                assertEquals(listOf("MONEY", "HOME"), dao.home().first().map { it.section })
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
                val flat = Asset(title = "Test", kind = "FLAT")
                dao.add(flat)
                val meter = AreaFact(assetId = flat.id, preset = "COLD", title = "Water",
                    onDay = LocalDate.now().minusDays(1).toEpochDay(), reading = 5000, track = "Кухня")
                dao.save(meter)
                val next = meter.copy(id = UUID.randomUUID().toString(), onDay = meter.onDay + 1,
                    reading = 4900, track = "кухня")
                assertTrue(runCatching { dao.save(next) }.isFailure)
                assertEquals(listOf(meter), dao.observeFacts().first())
                dao.save(next.copy(reading = 5500))
                assertEquals(mapOf(next.id to 500L), consumption(dao.observeFacts().first()))
                dao.change(flat.copy(archived = true))
                assertTrue(runCatching { dao.save(next.copy(reading = 5600, revision = 2)) }.isFailure)
                assertEquals(mapOf(next.id to 500L), consumption(dao.observeFacts().first()))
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
