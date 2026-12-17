package dev.lifehub.backup

import android.database.Cursor
import dev.lifehub.storage.ArchiveStore
import dev.lifehub.storage.ArchiveVersion
import dev.lifehub.storage.LifeDatabase
import java.io.*
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Logical snapshot. Never transfer Android Keystore keys, notifications or derived indexes. */
internal object Portable {
    private const val OLD_MAGIC = 0x4c484204
    private const val MAGIC = 0x4c484206 // LHB v6, also reads alpha02 copies
    private const val LIMIT = 12 * 1024 * 1024
    private fun tables(format: Int) = linkedMapOf(
        "entries" to "id,title,kind,createdAt,dueAt,completed,day,snoozeAt",
        "document_details" to if (format == OLD_MAGIC) "versionId,seriesId,startDay,endDay,links" else "versionId,seriesId,startDay,endDay,links,preferred,archived",
        "area_assets" to "id,title,kind,archived",
        "area_facts" to "id,assetId,preset,title,onDay,amount,reading,months,distance,created,revision,deleted"
    )

    private fun key(password: String, salt: ByteArray): SecretKeySpec {
        require(password.length in 12..256)
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        return try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { SecretKeySpec(raw, "AES") } finally { raw.fill(0) }
        } finally { spec.clearPassword() }
    }

    // Unique random salt per file; the counter authenticates order under its fresh per-file key.
    private class Records(private val secret: SecretKeySpec, private val format: Int = MAGIC) {
        private var counter = 0L
        private fun cipher(mode: Int): Cipher {
            val nonce = java.nio.ByteBuffer.allocate(12).putInt(format).putLong(counter++).array()
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, secret, GCMParameterSpec(128, nonce))
            }
        }
        fun write(out: DataOutputStream, data: ByteArray) {
            try {
                require(data.size <= LIMIT)
                val bytes = cipher(Cipher.ENCRYPT_MODE).doFinal(data)
                out.writeInt(bytes.size)
                out.write(bytes)
            } finally { data.fill(0) }
        }
        fun read(input: DataInputStream): ByteArray {
            val length = input.readInt()
            require(length in 16..(LIMIT + 16))
            return cipher(Cipher.DECRYPT_MODE).doFinal(ByteArray(length).also { input.readFully(it) })
        }
    }

    private fun encode(block: DataOutputStream.() -> Unit): ByteArray {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use(block)
        return buffer.toByteArray()
    }

    suspend fun export(db: LifeDatabase, store: ArchiveStore, password: String, output: OutputStream) =
        withContext(Dispatchers.IO) {
            val out = DataOutputStream(output)
            val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
            val records = Records(key(password, salt))
            val files = store.list().sortedBy { it.version }
            require(files.size <= 10000)
            val included = files.mapTo(hashSetOf()) { it.id }
            val header = encode {
                writeInt(files.size)
                db.runInTransaction(Runnable {
                    for ((table, columns) in tables(MAGIC)) {
                        db.openHelper.readableDatabase.query("SELECT $columns FROM $table").use { rows ->
                            require(rows.count <= 100000)
                            val filtered = table == "document_details"
                            if (filtered) {
                                var includedRows = 0
                                while (rows.moveToNext()) if (rows.getString(0) in included) includedRows++
                                writeInt(includedRows)
                                rows.moveToPosition(-1)
                            } else writeInt(rows.count)
                            while (rows.moveToNext()) {
                                if (filtered && rows.getString(0) !in included) continue
                                for (i in 0 until rows.columnCount) {
                                    when (rows.getType(i)) {
                                        Cursor.FIELD_TYPE_NULL -> writeByte(0)
                                        Cursor.FIELD_TYPE_INTEGER -> { writeByte(1); writeLong(rows.getLong(i)) }
                                        Cursor.FIELD_TYPE_STRING -> { writeByte(2); writeUTF(rows.getString(i)) }
                                        else -> error("Unsupported schema")
                                    }
                                }
                                require(size() <= LIMIT)
                            }
                        }
                    }
                })
            }
            out.writeInt(MAGIC)
            out.write(salt)
            records.write(out, header)
            files.forEach { file ->
                records.write(out, encode {
                    writeUTF(file.id); writeUTF(file.seriesId); writeInt(file.version)
                    writeUTF(file.title); writeUTF(file.mime); writeLong(file.size); writeLong(file.createdAt)
                })
                records.write(out, store.read(file.id))
            }
            records.write(out, byteArrayOf())
            out.flush()
        }

    suspend fun restore(db: LifeDatabase, store: ArchiveStore, password: String, source: InputStream) =
        withContext(Dispatchers.IO) {
            val input = DataInputStream(source)
            val format = input.readInt()
            require(format == MAGIC || format == OLD_MAGIC)
            val versions = mutableMapOf<String, String>()
            val records = Records(key(password, ByteArray(32).also { input.readFully(it) }), format)
            val raw = records.read(input)
            try {
                val header = DataInputStream(raw.inputStream())
                val count = header.readInt()
                require(count in 0..10000)
                store.restoreEmpty(count, next = {
                    val meta = DataInputStream(records.read(input).inputStream())
                    val file = with(meta) {
                        ArchiveVersion(readUTF(), readUTF(), readInt(), readUTF(), readUTF(), readLong(), readLong())
                    }
                    require(meta.read() == -1 && versions.put(file.id, file.seriesId) == null)
                    file to records.read(input)
                }, verifyEnd = {
                    require(records.read(input).isEmpty() && input.read() == -1)
                }, commitDatabase = { token ->
                    db.runInTransaction(Runnable {
                        val sql = db.openHelper.writableDatabase
                        for ((table, columns) in tables(format)) {
                            sql.query("SELECT 1 FROM $table LIMIT 1").use { check(!it.moveToFirst()) }
                            val width = columns.split(',').size
                            val placeholders = List(width) { "?" }.joinToString()
                            val n = header.readInt()
                            require(n in 0..100000)
                            repeat(n) {
                                val args = Array<Any?>(width) {
                                    when (header.readByte().toInt()) {
                                        0 -> null
                                        1 -> header.readLong()
                                        2 -> header.readUTF()
                                        else -> error("Unsupported value")
                                    }
                                }
                                validateRow(table, args, versions)
                                sql.execSQL("INSERT INTO $table ($columns) VALUES ($placeholders)", args)
                            }
                        }
                        require(header.read() == -1)
                        sql.execSQL("INSERT INTO restore_receipt VALUES (?, ?)", arrayOf<Any>(token, count))
                    })
                })
            } finally { raw.fill(0) }
        }
}
