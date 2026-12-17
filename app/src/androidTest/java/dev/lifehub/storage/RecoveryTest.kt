package dev.lifehub.storage

import android.content.Context
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecoveryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefix = "recovery-" + UUID.randomUUID()
    private val store = ArchiveStore(context, prefix)
    private val dir = File(context.noBackupFilesDir, prefix)
    private val database = "$prefix.db"
    private val image = ByteArrayOutputStream().also {
        Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    @After fun cleanup() {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keys.aliases().toList().filter { it.startsWith("lifehub.$prefix") }.forEach(keys::deleteEntry)
        context.noBackupFilesDir.listFiles().orEmpty().filter { it.name.startsWith(prefix) }.forEach { it.deleteRecursively() }
    }

    @Test fun restoreFinishesOnlyCommittedPublication() = runBlocking {
        LifeDatabase.openNamed(context, database).use { db ->
            val file = store.importStream(image.inputStream(), "test.png", null)
            val staging = File(dir, "restore")
            check(staging.mkdir())
            val token = UUID.randomUUID().toString()
            File(staging, "receipt").writeText(token)
            val real = File(dir, "${file.id}.lhv")
            check(real.renameTo(File(staging, real.name)))
            db.openHelper.writableDatabase.execSQL("INSERT INTO restore_receipt VALUES (?, ?)", arrayOf<Any>(token, 1))
            store.recoverRestore(db)
            store.recoverRestore(db)
            assertArrayEquals(image, store.read(file.id))
            check(staging.mkdir())
            File(staging, "receipt").writeText(UUID.randomUUID().toString())
            File(staging, "unfinished.lhv").writeBytes(byteArrayOf(1))
            store.recoverRestore(db)
            assertFalse(staging.exists())
            assertEquals(file, store.list().single())
        }
    }

    @Test fun trashRestoreAndPermanentRemoval() = runBlocking {
        LifeDatabase.openNamed(context, database).use { db ->
            val file = store.importStream(image.inputStream(), "sample.png", null)
            db.documents().save(DocumentDetails(file.id, file.seriesId))
            store.moveToTrash(file.id)
            assertTrue(store.search("sample").isEmpty())
            assertEquals(file, store.trash().single())
            assertTrue(runCatching { store.read(file.id) }.isFailure)
            store.moveToTrash(file.id, true)
            assertArrayEquals(image, store.read(file.id))
            store.moveToTrash(file.id)
            store.eraseTrashed(file.id, db)
            assertTrue(store.trash().isEmpty())
            assertTrue(store.list().isEmpty())
        }
    }
}
