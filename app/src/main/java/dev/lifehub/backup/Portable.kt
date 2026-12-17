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
    private const val MAGIC = 0x4c484204 // LHB, Room schema 4
    private const val LIMIT = 12 * 1024 * 1024
    private val tables = linkedMapOf(
        "entries" to "id,title,kind,createdAt,dueAt,completed,day,snoozeAt",
        "document_details" to "versionId,seriesId,startDay,endDay,links",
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
    private class Records(private val secret: SecretKeySpec) {
        private var counter = 0L
        private fun cipher(mode: Int): Cipher {
            val nonce = java.nio.ByteBuffer.allocate(12).putInt(MAGIC).putLong(counter++).array()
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
            val header = encode {
                writeInt(files.size)
                db.runInTransaction(Runnable {
                    for ((table, columns) in tables) {
                        db.openHelper.readableDatabase.query("SELECT $columns FROM $table").use { rows ->
                            require(rows.count <= 100000)
                            writeInt(rows.count)
                            while (rows.moveToNext()) {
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
            require(input.readInt() == MAGIC)
            val records = Records(key(password, ByteArray(32).also { input.readFully(it) }))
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
                    file to records.read(input)
                }, verifyEnd = {
                    require(records.read(input).isEmpty() && input.read() == -1)
                }, commitDatabase = {
                    db.runInTransaction(Runnable {
                        val sql = db.openHelper.writableDatabase
                        for ((table, columns) in tables) {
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
                                sql.execSQL("INSERT INTO $table ($columns) VALUES ($placeholders)", args)
                            }
                        }
                        require(header.read() == -1)
                    })
                })
            } finally { raw.fill(0) }
        }
}
