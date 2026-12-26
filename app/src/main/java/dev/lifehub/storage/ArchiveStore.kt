package dev.lifehub.storage

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.system.Os
import dev.lifehub.archive.validatePdf
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ArchiveVersion(
    val id: String,
    val seriesId: String,
    val version: Int,
    val title: String,
    val mime: String,
    val size: Long,
    val createdAt: Long,
)

/** Transient search result. Never serialize the excerpt or keep it in saved state. */
class ArchiveHit(val file: ArchiveVersion, val page: Int? = null, val excerpt: String? = null)

class ArchiveSnapshot(val files: List<ArchiveVersion>, val unavailableCount: Int)

enum class ArchiveFailure { TOO_LARGE, UNSUPPORTED, INVALID, DUPLICATE }
class ArchiveException(val reason: ArchiveFailure) : Exception()

/**
 * Small local archive. One atomic file per immutable version. Metadata is independently
 * authenticated so listing never needs to decrypt document bytes. No URI is persisted.
 */
class ArchiveStore internal constructor(context: Context, private val folder: String) {
    constructor(context: Context) : this(context, "archive-v1")

    private val app = context.applicationContext
    private val index = SearchIndex(app, folder)
    val indexRevision: kotlinx.coroutines.flow.StateFlow<Long> get() = index.revision
    val indexStatus: kotlinx.coroutines.flow.StateFlow<String?> get() = index.status
    suspend fun resumeIndexing() = index.resume(this)
    suspend fun search(query: String, catalog: List<ArchiveVersion>? = null): List<ArchiveVersion> =
        searchWithContext(query, catalog).map { it.file }

    suspend fun searchWithContext(
        query: String,
        catalog: List<ArchiveVersion>? = null,
        excerptLimit: Int = 50
    ): List<ArchiveHit> = withContext(Dispatchers.IO) {
        val hits = index.search(catalog ?: list(), query, excerptLimit)
        // A caller can still hold an older snapshot, including a now-trashed title.
        hits.filter { isLive(it.file.id) }
    }

    suspend fun matchingPage(id: String, query: String) = index.page(id, query)
    internal fun isLive(id: String) = File(directory, "$id.lhv").isFile
    private val vault = DatabaseKey(app, folder)
    private val directory = vault.database
    private data class Metadata(val item: ArchiveVersion, val hash: ByteArray)

    suspend fun list(): List<ArchiveVersion> = access { key ->
        catalog(key).map { it.item }.sortedByDescending { it.createdAt }
    }

    /**
     * Read-only UI listing. A damaged header must not hide intact originals.
     * Backup, import and restore still require the complete, verified catalog.
     */
    suspend fun snapshot(trash: Boolean = false): ArchiveSnapshot = access { key ->
        val extension = if (trash) "trash" else "lhv"
        val originals = checkNotNull(directory.listFiles()).filter { it.extension == extension }
        val available = originals.mapNotNull { file ->
            currentCoroutineContext().ensureActive()
            try {
                readMetadata(file, key).item
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
        ArchiveSnapshot(available.sortedByDescending { it.createdAt }, originals.size - available.size)
    }

    suspend fun read(id: String): ByteArray = access { key ->
        require(UUID.fromString(id).toString() == id)
        val file = File(directory, "$id.lhv")
        DataInputStream(file.inputStream()).use { stream ->
            val metadata = metadata(stream, id, file.length(), key)
            val sealed = ByteArray(metadata.item.size.toInt() + OVERHEAD)
            stream.readFully(sealed)
            val bytes = decrypt(key, "$id/body", sealed)
            check(MessageDigest.isEqual(digest(bytes), metadata.hash))
            bytes
        }
    }

    suspend fun importFile(uri: Uri, seriesId: String? = null): ArchiveVersion = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val resolver = app.contentResolver
        val title = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            ?: "Документ"
        val input = resolver.openInputStream(uri) ?: throw ArchiveException(ArchiveFailure.INVALID)
        input.use { importStream(it, title, seriesId) }
    }

    internal suspend fun importStream(input: InputStream, title: String, seriesId: String?) = access { key ->
        val bytes = boundedRead(input)
        try {
            val mime = validate(bytes)
            val hash = digest(bytes)
            val all = catalog(key) + catalog(key, "trash")
            if (all.any { MessageDigest.isEqual(hash, it.hash) }) {
                throw ArchiveException(ArchiveFailure.DUPLICATE)
            }
            val next = if (seriesId == null) 1 else {
                val latest = all.filter { it.item.seriesId == seriesId }.maxOfOrNull { it.item.version }
                requireNotNull(latest) + 1
            }
            val id = UUID.randomUUID().toString()
            val label = title.take(200).filterNot { it.isISOControl() }.trim().ifBlank { "Документ" }
            val item = ArchiveVersion(
                id, seriesId ?: UUID.randomUUID().toString(), next, label, mime,
                bytes.size.toLong(), System.currentTimeMillis()
            )
            val header = ByteArrayOutputStream()
            DataOutputStream(header).use {
                it.writeUTF(item.seriesId)
                it.writeInt(next)
                it.writeUTF(label)
                it.writeUTF(mime)
                it.writeLong(item.size)
                it.writeLong(item.createdAt)
                it.write(hash)
            }
            val encryptedHeader = encrypt(key, "$id/header", header.toByteArray())
            val encryptedBody = encrypt(key, "$id/body", bytes)
            currentCoroutineContext().ensureActive()
            val target = File(directory, "$id.lhv")
            check(!target.exists())
            // A single staging path is safe under the process-wide archive mutex.
            // Pre-Android 11 AtomicFile can expose an incomplete first write.
            val staging = File(directory, "pending.tmp")
            try {
                staging.outputStream().use { stream ->
                    val output = DataOutputStream(stream)
                    output.writeInt(encryptedHeader.size)
                    output.write(encryptedHeader)
                    output.write(encryptedBody)
                    output.flush()
                    stream.fd.sync()
                }
                check(staging.length() == 4L + encryptedHeader.size + encryptedBody.size)
                currentCoroutineContext().ensureActive()
                Os.rename(staging.path, target.path)
            } finally {
                staging.delete()
            }
            item
        } finally {
            bytes.fill(0)
        }
    }

    /** Re-encrypt validated originals under this installation's key. Publish only after
     * the authenticated stream has been completely consumed and Room can commit. */
    internal suspend fun restoreEmpty(
        count: Int,
        next: () -> Pair<ArchiveVersion, ByteArray>,
        verifyEnd: () -> Unit,
        commitDatabase: (String) -> Unit
    ) = access { key ->
        check(catalog(key).isEmpty() && catalog(key, "trash").isEmpty())
        val staging = File(directory, "restore")
        check(staging.mkdir())
        var committed = false
        val token = UUID.randomUUID().toString()
        val counters = mutableMapOf<String, Int>()
        try {
            repeat(count) {
                currentCoroutineContext().ensureActive()
                val (item, bytes) = next()
                try {
                    val id = item.id
                    require(UUID.fromString(id).toString() == id)
                    require(UUID.fromString(item.seriesId).toString() == item.seriesId)
                    require(item.title.length <= 200 && item.title.isNotBlank())
                    require(item.version > (counters[item.seriesId] ?: 0) && item.version < Int.MAX_VALUE)
                    counters[item.seriesId] = item.version
                    require(bytes.size in 1..MAX_SIZE && item.size == bytes.size.toLong())
                    require(validate(bytes) == item.mime)
                    val header = ByteArrayOutputStream()
                    DataOutputStream(header).use {
                        it.writeUTF(item.seriesId)
                        it.writeInt(item.version)
                        it.writeUTF(item.title)
                        it.writeUTF(item.mime)
                        it.writeLong(item.size)
                        it.writeLong(item.createdAt)
                        it.write(digest(bytes))
                    }
                    val sealed = encrypt(key, "$id/header", header.toByteArray())
                    val stage = File(staging, "$id.lhv")
                    check(stage.createNewFile())
                    stage.outputStream().use {
                        val out = DataOutputStream(it)
                        out.writeInt(sealed.size)
                        out.write(sealed)
                        out.write(encrypt(key, "$id/body", bytes))
                        out.flush()
                        it.fd.sync()
                    }
                } finally { bytes.fill(0) }
            }
            verifyEnd()
            currentCoroutineContext().ensureActive()
            File(staging, "receipt").outputStream().use {
                it.write(token.toByteArray())
                it.fd.sync()
            }
            // Room commits the receipt with the rows. A process death after this line must
            // finish publication on reopen, never silently delete verified originals.
            commitDatabase(token)
            committed = true
            publish(staging, count)
        } finally {
            if (!committed) discardUncommitted(staging)
        }
    }

    private fun publish(staging: File, expected: Int) {
        val remaining = checkNotNull(staging.listFiles()).filter { it.extension == "lhv" }
        check(remaining.size + checkNotNull(directory.listFiles()).count { it.extension == "lhv" } == expected)
        for (file in remaining) {
            val dest = File(directory, file.name)
            check(!dest.exists())
            Os.rename(file.path, dest.path)
        }
        check(File(staging, "receipt").delete())
        check(staging.delete())
    }

    private fun discardUncommitted(staging: File) {
        checkNotNull(staging.listFiles()).forEach { check(it.delete()) }
        check(staging.delete())
    }

    suspend fun recoverRestore(db: LifeDatabase) = withContext(Dispatchers.IO) {
        lock.withLock {
            val staging = File(directory, "restore")
            if (!staging.exists()) return@withLock
            val file = File(staging, "receipt")
            val receipt = if (file.isFile) db.documents().receipt(file.readText()) else null
            if (receipt == null) discardUncommitted(staging) else publish(staging, receipt.fileCount)
        }
    }

    suspend fun trash(): List<ArchiveVersion> = access { key ->
        catalog(key, "trash").map { it.item }.sortedByDescending { it.createdAt }
    }

    suspend fun moveToTrash(id: String, restore: Boolean = false) = index.mutate(id) {
        access {
            require(UUID.fromString(id).toString() == id)
            val live = File(directory, "$id.lhv")
            val hidden = File(directory, "$id.trash")
            val destination = if (restore) live else hidden
            check(!destination.exists())
            Os.rename((if (restore) hidden else live).path, destination.path)
        }
    }

    suspend fun eraseTrashed(id: String, db: LifeDatabase) = index.mutate(id) {
        access {
            require(UUID.fromString(id).toString() == id)
            val hidden = File(directory, "$id.trash")
            check(hidden.isFile && !File(directory, "$id.lhv").exists())
            db.documents().forget(id)
            check(hidden.delete())
        }
    }

    private suspend fun boundedRead(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(65536)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) throw ArchiveException(ArchiveFailure.INVALID)
            if (count > MAX_SIZE - output.size()) throw ArchiveException(ArchiveFailure.TOO_LARGE)
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun validate(bytes: ByteArray): String {
        if (bytes.size >= 5 && String(bytes, 0, 5, Charsets.US_ASCII) == "%PDF-") {
            try {
                validatePdf(app, bytes)
            } catch (_: Exception) {
                throw ArchiveException(ArchiveFailure.INVALID)
            }
            return "application/pdf"
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val mime = bounds.outMimeType
        if (mime !in setOf("image/jpeg", "image/png", "image/webp")) {
            throw ArchiveException(ArchiveFailure.UNSUPPORTED)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw ArchiveException(ArchiveFailure.INVALID)
        if (bounds.outWidth.toLong() * bounds.outHeight > 50_000_000L) {
            throw ArchiveException(ArchiveFailure.TOO_LARGE)
        }
        return checkNotNull(mime)
    }

    private fun catalog(key: SecretKeySpec, extension: String = "lhv"): List<Metadata> =
        checkNotNull(directory.listFiles()).filter { it.extension == extension }.map { readMetadata(it, key) }

    private fun readMetadata(file: File, key: SecretKeySpec): Metadata =
        DataInputStream(file.inputStream()).use {
            metadata(it, file.nameWithoutExtension, file.length(), key)
        }

    private fun metadata(input: DataInputStream, id: String, size: Long, key: SecretKeySpec): Metadata {
        val headerSize = input.readInt()
        check(headerSize in OVERHEAD..2048)
        val encrypted = ByteArray(headerSize)
        input.readFully(encrypted)
        val data = DataInputStream(ByteArrayInputStream(decrypt(key, "$id/header", encrypted)))
        val item = ArchiveVersion(
            id, data.readUTF(), data.readInt(), data.readUTF(), data.readUTF(),
            data.readLong(), data.readLong()
        )
        check(item.size in 1L..MAX_SIZE.toLong() && size == 4L + headerSize + item.size + OVERHEAD)
        val hash = ByteArray(32)
        data.readFully(hash)
        return Metadata(item, hash)
    }

    private suspend fun <T> access(action: suspend (SecretKeySpec) -> T): T = withContext(Dispatchers.IO) {
        lock.withLock {
            val raw = vault.load()
            try {
                check(directory.isDirectory || directory.mkdir())
                check(!File(directory, "restore").exists()) { "Restore pending" }
                File(directory, "pending.tmp").delete()
                action(SecretKeySpec(raw, "AES"))
            } finally {
                raw.fill(0)
            }
        }
    }

    private fun encrypt(key: SecretKeySpec, label: String, bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        check(cipher.iv.size == IV_BYTES)
        cipher.updateAAD(label.toByteArray())
        return cipher.iv + cipher.doFinal(bytes)
    }

    private fun decrypt(key: SecretKeySpec, label: String, sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(ALGORITHM)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, IV_BYTES))
        cipher.updateAAD(label.toByteArray())
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    private companion object {
        val lock = Mutex()
        const val MAX_SIZE = 12 * 1024 * 1024
        const val IV_BYTES = 12
        const val OVERHEAD = IV_BYTES + 16
        const val ALGORITHM = "AES/GCM/NoPadding"
    }
}
