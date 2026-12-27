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

internal class NonEmptyDestination : IllegalStateException()

/** Logical snapshot. Never transfer Android Keystore keys, notifications or derived indexes. */
internal object Portable {
    private const val OLD_MAGIC = 0x4c484204
    private const val V7 = 0x4c484207
    private const val V8 = 0x4c484208
    private const val V9 = 0x4c484209
    private const val V10 = 0x4c48420a
    private const val V11 = 0x4c48420b
    private const val MAGIC = 0x4c48420c
    private const val LIMIT = 12 * 1024 * 1024
    private fun tables(format: Int) = linkedMapOf(
        "entries" to ("id,title,kind,createdAt,dueAt,completed,day,snoozeAt" + if (format >= V7) ",assetId" else ""),
        "document_details" to if (format == OLD_MAGIC) "versionId,seriesId,startDay,endDay,links" else "versionId,seriesId,startDay,endDay,links,preferred,archived",
        "area_assets" to "id,title,kind,archived",
        "area_facts" to ("id,assetId,preset,title,onDay,amount,reading,months,distance,created,revision,deleted" +
            if (format >= V7) ",category,track,expiry,odometer,fullTank,planId,occurrence" else "")
    ).apply {
        if (format >= V7) {
            put("money_plans", "id,title,amount,anchor,interval,category,active")
            put("home_options", "section,position")
        }
        if (format >= V8) {
            put("work_schedule", "id,anchor,pattern,holidays")
            put("day_overrides", if (format>=V11) "day,status,times" else "day,status")
            put("family_members", "id,name,archived")
            put("chores", "id,memberId,title,points,dueDay,created,finished")
            put("redemptions", "id,memberId,title,price,created")
        }
        if (format >= V10) put("planner_state", "name,body")
        if (format >= V9) {
            put("entries", getValue("entries") + ",shoppingList,quantity,estimate,buyerId,expenseId")
            put("work_schedule", getValue("work_schedule") + ",times")
            put("family_members", getValue("family_members") + ",goal,goalPrice")
        }
        if (format >= MAGIC) put("entries",getValue("entries")+",foodIndex,foodUnits,stocked")
    }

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
                        val filter = if (table == "area_facts") " WHERE deleted = 0" else ""
                        db.openHelper.readableDatabase.query("SELECT $columns FROM $table$filter").use { rows ->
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
            require(format == MAGIC || format == V11 || format == V10 || format == V9 || format == V8 || format == V7 || format == OLD_MAGIC || format == 0x4c484206)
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
                        // A v4/v6 file does not describe the user's new plans or pinned sections.
                        // Always check the destination schema before inserting even one row.
                        for (table in tables(MAGIC).keys) {
                            sql.query("SELECT 1 FROM $table LIMIT 1").use {
                                if (it.moveToFirst()) throw NonEmptyDestination()
                            }
                        }
                        for ((table, columns) in tables(format)) {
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
                                if (table == "area_facts" && args[11] == 1L) return@repeat
                                sql.execSQL("INSERT INTO $table ($columns) VALUES ($placeholders)", args)
                            }
                        }
                        require(header.read() == -1)
                        sql.query("SELECT 1 FROM entries WHERE buyerId IS NOT NULL AND buyerId NOT IN (SELECT id FROM family_members) LIMIT 1")
                            .use { require(!it.moveToFirst()) }
                        // A deleted receipt has no live expense in a portable snapshot.
                        sql.execSQL("UPDATE entries SET expenseId=NULL WHERE expenseId IS NOT NULL AND expenseId NOT IN (SELECT id FROM area_facts WHERE preset='EXPENSE' AND deleted=0)")
                        for (query in listOf(
                            "SELECT 1 FROM area_facts WHERE preset='INCOME' AND track LIKE 'wage:%' GROUP BY track HAVING count(*)>1",
                            "SELECT 1 FROM entries WHERE assetId IS NOT NULL AND assetId NOT IN (SELECT id FROM area_assets)",
                            "SELECT 1 FROM area_facts WHERE planId IS NOT NULL AND planId NOT IN (SELECT id FROM money_plans)"
                        )) sql.query(query).use { check(!it.moveToFirst()) }
                        sql.query("""SELECT memberId FROM (
                            SELECT memberId, points AS delta FROM chores WHERE finished IS NOT NULL
                            UNION ALL SELECT memberId, -price FROM redemptions
                        ) GROUP BY memberId HAVING SUM(delta) < 0 LIMIT 1""").use { require(!it.moveToFirst()) }
                        sql.query("""SELECT 1 FROM chores c JOIN family_members f ON c.memberId=f.id
                            WHERE c.finished IS NULL AND f.archived=1 LIMIT 1""").use { require(!it.moveToFirst()) }
                        if(format>=V11) {
                            val rule=sql.query("SELECT anchor,pattern,holidays,times FROM work_schedule WHERE id=1").use {
                                if(it.moveToFirst()) dev.lifehub.storage.WorkSchedule(1,it.getLong(0),it.getString(1),it.getInt(2)==1,it.getString(3))
                                else dev.lifehub.planner.weekdaySchedule(java.time.LocalDate.now())
                            }
                            val exceptions=buildList {
                                sql.query("SELECT day,status,times FROM day_overrides").use {
                                    while(it.moveToNext()) add(dev.lifehub.storage.DayOverride(it.getLong(0),it.getString(1),it.getString(2)))
                                }
                            }
                            require(dev.lifehub.planner.compatibleOverrides(rule,exceptions))
                        }
                        sql.execSQL("INSERT INTO restore_receipt VALUES (?, ?)", arrayOf<Any>(token, count))
                    })
                })
            } finally { raw.fill(0) }
        }
}
