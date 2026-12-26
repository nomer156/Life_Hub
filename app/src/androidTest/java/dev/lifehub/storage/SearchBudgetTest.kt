package dev.lifehub.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfDocument
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.filters.LargeTest
import dev.lifehub.archive.loadPreview
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.*
import org.junit.Assert.*

/** Synthetic dataset. Measures ready-index latency, not OCR throughput or frame time. */
@LargeTest
class SearchBudgetTest {
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val name = "budget-" + UUID.randomUUID()
    private val store = ArchiveStore(app, name)

    @After fun cleanup() {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keys.aliases().toList().filter { it.startsWith("lifehub.$name") }.forEach(keys::deleteEntry)
        app.noBackupFilesDir.listFiles().orEmpty().filter { it.name.startsWith(name) }.forEach { it.deleteRecursively() }
    }

    private fun pdf(): ByteArray {
        val buffer = ByteArrayOutputStream()
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(595,842,1).create())
            page.canvas.drawText("Test PDF", 32f, 64f, android.graphics.Paint())
            document.finishPage(page)
            document.writeTo(buffer)
        } finally { document.close() }
        return buffer.toByteArray()
    }

    private fun seedIndex(files: List<ArchiveVersion>) {
        val vault = DatabaseKey(app, "$name.search-v1")
        val key = vault.load()
        val database = SQLiteDatabase.openDatabase(vault.database.path, key, null, SQLiteDatabase.CREATE_IF_NECESSARY, null)
        try {
            database.execSQL("CREATE VIRTUAL TABLE pages USING fts5(id UNINDEXED, page UNINDEXED, body)")
            database.beginTransaction()
            try {
                for ((i, file) in files.withIndex()) repeat(10) { page ->
                    database.execSQL("INSERT INTO pages VALUES(?,?,?)",
                        arrayOf<Any>(file.id, page, "выписка номер ${10000+i} счет июнь страница $page"))
                }
                database.setTransactionSuccessful()
            } finally { database.endTransaction() }
        } finally { database.close(); key.fill(0) }
    }

    @Test fun readyIndexAndPreview() = runBlocking<Unit> {
        LifeDatabase.openNamed(app, "$name.db").use { db ->
            db.runInTransaction(Runnable {
                val sql = db.openHelper.writableDatabase
                repeat(10000) { i -> sql.execSQL(
                    "INSERT INTO entries(id,title,kind,createdAt,completed) VALUES(?,?,'TASK',?,0)",
                    arrayOf<Any>("fixture-$i", "Запись $i", i.toLong())) }
            })
            val bitmap = Bitmap.createBitmap(32,32, Bitmap.Config.ARGB_8888)
            val one = pdf()
            var number = 0
            store.restoreEmpty(1000, {
                val i = number++
                val bytes = if (i == 0) one.copyOf() else {
                    bitmap.eraseColor(0xff000000.toInt() + i)
                    ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
                }
                ArchiveVersion(UUID.randomUUID().toString(), UUID.randomUUID().toString(), 1, "Тест $i",
                    if (i == 0) "application/pdf" else "image/png", bytes.size.toLong(), i.toLong()) to bytes
            }, {}, {})
            bitmap.recycle()
            val started = SystemClock.elapsedRealtime()
            val files = store.list()
            val listing = SystemClock.elapsedRealtime() - started
            assertEquals(1000, files.size)
            seedIndex(files)
            val search = mutableListOf<Long>()
            val open = mutableListOf<Long>()
            val times = mutableListOf<Long>()
            repeat(21) { n ->
                val t0 = SystemClock.elapsedRealtime()
                val term = (10000+n).toString()
                val hits = store.search(term, files)
                assertEquals(files[n].id, hits.single().id)
                val t1 = SystemClock.elapsedRealtime()
                search.add(t1-t0)
                val item = files.last()
                loadPreview(app, store.read(item.id), item.mime, 0).bitmap.recycle()
                val t2 = SystemClock.elapsedRealtime()
                open.add(t2-t1)
                db.entries().insert(Entry(title="Ввод $n"))
                times.add(SystemClock.elapsedRealtime()-t2)
            }
            fun p95(values: List<Long>) = values.drop(1).sorted()[18]
            Log.i("HubBudget", "coldListMs=$listing coldQueryMs=${search.first()} queryP95ms=${p95(search)} " +
                "coldPdfMs=${open.first()} pdfP95ms=${p95(open)} insertP95ms=${p95(times)}")
        }
    }
}
