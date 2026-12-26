package dev.lifehub.backup

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.lifehub.areas.*
import dev.lifehub.storage.*
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PortableTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefix = "portable-" + UUID.randomUUID()
    private val testPassword = "synthetic case 12345"

    @After fun cleanup() {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keys.aliases().toList().filter { it.startsWith("lifehub.$prefix") }.forEach(keys::deleteEntry)
        context.noBackupFilesDir.listFiles().orEmpty().filter { it.name.startsWith(prefix) }.forEach { it.deleteRecursively() }
    }

    @Test fun encryptedRoundTripAndRollback() = runBlocking {
        val item = Entry(title = "secret marker 43210", day = "2026-12-21",
            kind = "REMINDER", dueAt = 1797870000000L)
        val asset = Asset(title = "Garage 1", kind = "GARAGE")
        val image = ByteArrayOutputStream().also {
            Bitmap.createBitmap(30, 30, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }.toByteArray()
        val source = ArchiveStore(context, "$prefix-src")
        val file = source.importStream(image.inputStream(), "fixture.png", null)
        val details = DocumentDetails(file.id, file.seriesId, endDay = "2028-01-01", links = asset.id)
        val data = ByteArrayOutputStream()
        LifeDatabase.openNamed(context, "$prefix-original.db").use { db ->
            db.entries().insert(item)
            db.areas().add(asset)
            db.documents().save(details)
            val removed = AreaFact(assetId = null, preset = Tool.EXPENSE.name, title = "Deleted QA",
                onDay = 18000, amount = 100)
            db.areas().save(removed)
            db.areas().save(removed.copy(revision = 2L, deleted = true))
            Portable.export(db, source, testPassword, data)
        }
        val bytes = data.toByteArray()
        assertFalse(bytes.toString(Charsets.ISO_8859_1).contains(item.title))
        val target = ArchiveStore(context, "$prefix-dst")
        LifeDatabase.openNamed(context, "$prefix-new.db").use { db ->
            suspend fun restore(password: String, data: ByteArray) =
                Portable.restore(db, target, password, data.inputStream())
            assertTrue(runCatching { restore("wrong password abc", bytes) }.isFailure)
            val broken = bytes.copyOf().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }
            assertTrue(runCatching { restore(testPassword, broken) }.isFailure)
            assertTrue(target.list().isEmpty())
            assertTrue(db.entries().observeAll().first().isEmpty())
            db.areas().setHome(listOf(Section.HOME))
            assertTrue(runCatching { restore(testPassword, bytes) }.exceptionOrNull() is NonEmptyDestination)
            assertTrue(target.list().isEmpty())
            assertTrue(db.entries().observeAll().first().isEmpty())
            db.areas().setHome(emptyList())
            restore(testPassword, bytes)
            db.openHelper.readableDatabase.query("SELECT count(*) FROM area_facts").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
            assertEquals(listOf(item), db.entries().observeAll().first())
            assertEquals(listOf(asset), db.areas().observeAssets().first())
            assertEquals(listOf(details), db.documents().observe().first())
            assertEquals(listOf(file), target.list())
            assertArrayEquals(image, target.read(file.id))
            assertTrue(runCatching { restore(testPassword, bytes) }.isFailure)
            assertEquals(listOf(item), db.entries().observeAll().first())
        }
    }
}
