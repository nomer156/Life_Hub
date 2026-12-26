package dev.lifehub.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ArchiveStoreTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val folder = "fixture-" + UUID.randomUUID()
    private val vault = DatabaseKey(app, folder)
    private val store = ArchiveStore(app, folder)

    @Test
    fun pdfRoundTripAndRender() = runBlocking {
        val buffer = ByteArrayOutputStream()
        val pdf = android.graphics.pdf.PdfDocument()
        try {
            val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(120, 160, 1).create())
            page.canvas.drawColor(Color.BLUE)
            pdf.finishPage(page)
            pdf.writeTo(buffer) } finally { pdf.close()
        }
        val version = store.importStream(buffer.toByteArray().inputStream(), "fixture.pdf", null)
        val preview = dev.lifehub.archive.loadPreview(app, store.read(version.id), version.mime, 0)
        assertEquals(1, preview.pageCount)
        assertEquals(Color.BLUE, preview.bitmap.getPixel(20, 20))
    }
    @Test
    fun offlineRussianPictureAndEncryptedSearchSurviveReopen() = runBlocking {
        val bitmap = Bitmap.createBitmap(1600, 400, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.WHITE)
        val brush = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 96f
        }
        val canvas = android.graphics.Canvas(bitmap)
        canvas.drawText("Страхование автомобиля", 60f, 150f, brush)
        canvas.drawText("Срок действия договора", 60f, 290f, brush)
        val data = ByteArrayOutputStream()
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, data))
        bitmap.recycle()
        val item = store.importStream(data.toByteArray().inputStream(), "fixture.png", null)
        store.resumeIndexing()
        assertEquals(null, store.indexStatus.value)
        val reopened = ArchiveStore(app, folder)
        reopened.resumeIndexing()
        assertEquals(0L, reopened.indexRevision.value)
        assertEquals(listOf(item), reopened.search("страхован"))
        val hit = reopened.searchWithContext("СТРАХОВАН").single()
        assertEquals(item, hit.file)
        assertEquals(0, hit.page)
        assertTrue(hit.excerpt.orEmpty().contains("страхован"))
        assertTrue(reopened.search("Без совпадений").isEmpty())
        val db = DatabaseKey(app, "$folder.search-v1").database.readBytes()
        assertFalse(db.toString(Charsets.UTF_8).contains("страхован"))
    }

    @Test
    fun secondPdfPageAndVersionSearch() = runBlocking {
        val buffer = ByteArrayOutputStream()
        val pdf = android.graphics.pdf.PdfDocument()
        try {
            listOf("Приложение договора", "Страхование автомобиля").forEachIndexed { index, text ->
                val page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(800, 250, index + 1).create())
                page.canvas.drawColor(Color.WHITE)
                page.canvas.drawText(text, 40f, 120f, android.graphics.Paint().apply { textSize = 48f })
                pdf.finishPage(page)
            }
            pdf.writeTo(buffer)
        } finally { pdf.close() }
        val version = store.importStream(buffer.toByteArray().inputStream(), "fixture.pdf", null)
        store.resumeIndexing()
        assertEquals(2L, store.indexRevision.value)
        assertEquals(listOf(version), store.search("страхован"))
        assertEquals(listOf(version), store.search("прилож"))
        val newer = store.importStream(image(Color.CYAN).inputStream(), "recent.png", version.seriesId)
        val catalog = store.list()
        val match = store.searchWithContext("страхован", catalog).single()
        assertEquals(version, match.file)
        assertEquals(1, match.page)
        assertTrue(match.excerpt.orEmpty().contains("страхован"))
        assertEquals(1, store.matchingPage(version.id, "страхован"))
        assertEquals(0, store.matchingPage(version.id, "прилож"))
        assertEquals(newer, store.searchWithContext("recent", catalog).single().file)
        store.moveToTrash(version.id)
        assertTrue(store.searchWithContext("страхован", catalog).isEmpty())
        assertTrue(store.searchWithContext("fixture", catalog).isEmpty())
    }

    @Test
    fun damagedHeaderIsIsolatedForViewingButBlocksIncompleteBackupAndImport() = runBlocking {
        val good = store.importStream(image(Color.GREEN).inputStream(), "safe.png", null)
        val broken = store.importStream(image(Color.RED).inputStream(), "broken.png", null)
        val target = File(vault.database, broken.id + ".lhv")
        val bytes = target.readBytes()
        bytes[4] = (bytes[4].toInt() xor 1).toByte()
        target.writeBytes(bytes)
        val snapshot = store.snapshot()
        assertEquals(listOf(good), snapshot.files)
        assertEquals(1, snapshot.unavailableCount)
        assertTrue(store.read(good.id).isNotEmpty())
        assertEquals(good, store.search("safe", snapshot.files).single())
        assertTrue(runCatching { store.list() }.isFailure)
        assertTrue(runCatching { store.importStream(image(Color.BLUE).inputStream(), "other", null) }.isFailure)
        assertArrayEquals(bytes, target.readBytes())
        store.moveToTrash(good.id)
        assertEquals(listOf(good), store.snapshot(trash = true).files)
    }
    @Test
    fun portableCopyChecksPasswordAndPreservesIds() = runBlocking {
        val original = store.importStream(image(Color.MAGENTA).inputStream(), "photo", null)
        val second = store.importStream(image(Color.YELLOW).inputStream(), "photo2", original.seriesId)
        val entry = Entry(title = "PRIVATE_SYNTHETIC_BACKUP")
        val pass = UUID.randomUUID().toString()
        val encrypted = ByteArrayOutputStream()
        val targetName = "$folder-restored"
        val target = ArchiveStore(app, targetName)
        try {
            LifeDatabase.openNamed(app, "$folder-a.db").use { db ->
                db.entries().insert(entry)
                dev.lifehub.backup.Portable.export(db, store, pass, encrypted)
            }
            val bytes = encrypted.toByteArray()
            assertFalse(bytes.toString(Charsets.UTF_8).contains(entry.title))
            LifeDatabase.openNamed(app, "$folder-b.db").use { db ->
                suspend fun recover(key: String, data: ByteArray) =
                    dev.lifehub.backup.Portable.restore(db, target, key, data.inputStream())
                assertTrue(runCatching { recover(pass + "!", bytes) }.isFailure)
                assertTrue(runCatching { recover(pass, bytes.copyOf(bytes.size - 1)) }.isFailure)
                assertTrue(target.list().isEmpty())
                assertEquals(null, db.entries().find(entry.id))
                recover(pass, bytes)
                assertEquals(entry, db.entries().find(entry.id))
                assertEquals(setOf(original, second), target.list().toSet())
                assertArrayEquals(store.read(second.id), target.read(second.id))
            }
        } finally {
            for (name in listOf("$folder-a.db", "$folder-b.db", targetName)) {
                val key = DatabaseKey(app, name)
                key.database.listFiles()?.forEach { it.delete() }
                for (suffix in listOf("", "-wal", "-shm", "-journal", ".key")) {
                    File(app.noBackupFilesDir, name + suffix).delete()
                }
                KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(key.alias)
            }
        }
    }
    @After
    fun teardown() {
        val index = DatabaseKey(app, "$folder.search-v1")
        index.database.delete()
        index.envelope.delete()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(index.alias)
        vault.database.listFiles()?.forEach { it.delete() }
        vault.database.delete()
        vault.envelope.delete()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(vault.alias)
    }

    @Test
    fun retainsBothVersionsWithoutPlaintextAndRejectsDuplicates() = runBlocking {
        val first = image(Color.BLUE)
        val second = image(Color.RED)
        val title = "synthetic-marker.jpg"
        val v1 = store.importStream(first.inputStream(), title, null)
        val v2 = store.importStream(second.inputStream(), title, v1.seriesId)
        assertEquals("image/png", v1.mime)
        assertEquals(v1.seriesId, v2.seriesId)
        assertEquals(2, v2.version)
        val duplicate = runCatching { store.importStream(first.inputStream(), title, null) }
        assertEquals(ArchiveFailure.DUPLICATE, (duplicate.exceptionOrNull() as ArchiveException).reason)
        val reopened = ArchiveStore(app, folder)
        assertEquals(2, reopened.list().size)
        assertArrayEquals(first, reopened.read(v1.id))
        assertArrayEquals(second, reopened.read(v2.id))
        val raw = File(vault.database, v1.id + ".lhv").readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains(title))
        assertFalse(raw.contains(first.toString(Charsets.ISO_8859_1)))
    }

    @Test
    fun rejectsTamperingAndCleansStaging() = runBlocking {
        val item = store.importStream(image(Color.GREEN).inputStream(), "sample", null)
        val file = File(vault.database, item.id + ".lhv")
        val data = file.readBytes()
        data[data.lastIndex] = (data.last().toInt() xor 1).toByte()
        file.writeBytes(data)
        val staging = File(vault.database, "pending.tmp")
        staging.writeBytes(data)
        assertTrue(runCatching { store.read(item.id) }.isFailure)
        assertFalse(staging.exists())
        assertTrue(file.exists())
    }

    @Test
    fun unsupportedInputCreatesNoVersion() = runBlocking {
        val result = runCatching { store.importStream("invalid".byteInputStream(), "sample.png", null) }
        assertEquals(ArchiveFailure.UNSUPPORTED, (result.exceptionOrNull() as ArchiveException).reason)
        assertTrue(store.list().isEmpty())
    }

    private fun image(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        return ByteArrayOutputStream().use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            bitmap.recycle()
            out.toByteArray()
        }
    }
}
