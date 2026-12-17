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
    @After
    fun teardown() {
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
