package dev.lifehub.storage

import android.content.Context
import dev.lifehub.archive.PageText
import java.text.Normalizer
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.zetetic.database.sqlcipher.SQLiteDatabase

private val whitespace = Regex("[\\p{Cc}\\p{Cf}\\p{Z}]+")
private val words = Regex("[\\p{L}\\p{N}]+")
private fun normalize(text: String) =
    Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase().replace('ё', 'е')

internal fun queryTerms(query: String): List<String> =
    words.findAll(normalize(query.take(150))).take(12).map { it.value }.toList()

internal fun matchRanges(excerpt: String, query: String): List<IntRange> {
    val terms = queryTerms(query)
    return words.findAll(excerpt).mapNotNull { word ->
        val prefix = terms.filter { word.value.startsWith(it) }.maxByOrNull { it.length }
        prefix?.let { word.range.first until word.range.first + it.length }
    }.toList()
}

// Bound both the cursor payload (SQL substr) and visible text. OCR is untrusted:
// never let bidi overrides, invisible separators or newlines control nearby labels.
internal fun cleanExcerpt(raw: String): String? =
    raw.take(200).replace(whitespace, " ").trim().takeIf { it.isNotBlank() }

/** Separate encrypted, rebuildable cache. Each commit advances a single immutable version by one page. */
internal class SearchIndex(private val context: Context, name: String) {
    private val vault = DatabaseKey(context, "$name.search-v1")
    private companion object {
        val serial = Mutex()
        val publication = Mutex()
        val databaseMutex = Mutex()
    }
    val revision = MutableStateFlow(0L)
    val status = MutableStateFlow<String?>(null)

    private suspend fun <T> database(body: suspend (SQLiteDatabase) -> T): T = withContext(Dispatchers.IO) {
        // Serialize open and close only. No database transaction spans OCR.
        val (db, password) = databaseMutex.withLock {
            System.loadLibrary("sqlcipher")
            val password = vault.load()
            try {
                val db = SQLiteDatabase.openDatabase(
                    vault.database.path, password, null, SQLiteDatabase.CREATE_IF_NECESSARY, null
                )
                db to password
            } catch (failure: Throwable) {
                password.fill(0)
                throw failure
            }
        }
        try {
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS pages USING fts5(id UNINDEXED, page UNINDEXED, body)")
            db.execSQL("CREATE TABLE IF NOT EXISTS progress(id TEXT PRIMARY KEY, next INTEGER, total INTEGER)")
            body(db)
        } finally {
            try { db.close() } finally { password.fill(0) }
        }
    }

    private fun expression(query: String) = queryTerms(query).joinToString(" AND ") { "\"$it\"*" }

    suspend fun page(id: String, query: String): Int {
        val phrase = expression(query)
        if (!vault.database.exists() || phrase.isBlank()) return 0
        return try {
            database { db ->
                db.query("SELECT page FROM pages WHERE pages MATCH ? AND id=? ORDER BY page LIMIT 1",
                    arrayOf<Any>(phrase, id)).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { 0 }
    }

    suspend fun search(files: List<ArchiveVersion>, query: String, excerptLimit: Int): List<ArchiveHit> {
        val needle = normalize(query.trim().take(150))
        if (needle.isEmpty() || files.isEmpty()) return files.map { ArchiveHit(it) }
        val titles = files.filter { normalize(it.title).contains(needle) }.map { ArchiveHit(it) }
        val expression = expression(query)
        if (expression.isBlank() || !vault.database.exists()) return titles
        return try {
            database { db ->
                // The smallest page identifies one immutable row per version (SQLite
                // MIN with a single aggregate). Avoid reading every matching page.
                val matches = db.query(
                    "SELECT id, MIN(page), rowid FROM pages WHERE pages MATCH ? GROUP BY id",
                    arrayOf<Any>(expression)
                ).use { cursor ->
                    buildMap {
                        while (cursor.moveToNext()) {
                            put(cursor.getString(0), cursor.getInt(1) to cursor.getLong(2))
                        }
                    }
                }
                val ordered = (titles.map { it.file } + files.filter { it.id in matches }).distinctBy { it.id }
                val rows = ordered.take(excerptLimit.coerceAtLeast(0)).mapNotNull { matches[it.id]?.second }
                val snippets = mutableMapOf<String, String?>()
                for (chunk in rows.chunked(50)) {
                    currentCoroutineContext().ensureActive()
                    val placeholders = chunk.joinToString(",") { "?" }
                    db.query(
                        "SELECT id, substr(snippet(pages, 2, '', '', '…', 12), 1, 200) FROM pages " +
                            "WHERE pages MATCH ? AND rowid IN ($placeholders)",
                        arrayOf<Any>(expression, *chunk.toTypedArray())
                    ).use { cursor ->
                        while (cursor.moveToNext()) snippets[cursor.getString(0)] = cleanExcerpt(cursor.getString(1))
                    }
                }
                ordered.map { file ->
                    ArchiveHit(file, matches[file.id]?.first, snippets[file.id])
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            status.value = "Доступен поиск только по названиям"
            titles
        }
    }

    /** Serialize publication with deletion. A slow OCR pass must not delay a delete. */
    suspend fun mutate(id: String, change: suspend () -> Unit) = withContext(Dispatchers.IO) {
        publication.withLock {
            if (vault.database.exists()) database { db ->
                db.beginTransaction()
                try {
                    db.execSQL("DELETE FROM pages WHERE id=?", arrayOf<Any>(id))
                    db.execSQL("DELETE FROM progress WHERE id=?", arrayOf<Any>(id))
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
            change()
            revision.value++
        }
    }

    suspend fun resume(store: ArchiveStore) = withContext(Dispatchers.IO) {
        serial.withLock {
            var failures = 0
            try {
                val files = store.snapshot().files
                if (files.isEmpty()) return@withLock
                database { db ->
                    PageText(context).use { reader ->
                        for (file in files) {
                            ensureActive()
                            try {
                                index(db, reader, file, store)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failures++
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                failures++
            } catch (_: LinkageError) {
                failures++
            } finally {
                status.value = if (failures > 0) "Не все документы распознаны" else null
            }
        }
    }

    private suspend fun index(db: SQLiteDatabase, reader: PageText, file: ArchiveVersion, store: ArchiveStore) {
        val start = db.query("SELECT next, total FROM progress WHERE id=?", arrayOf<Any>(file.id)).use {
            if (!it.moveToFirst()) 0 else {
                if (it.getInt(0) >= it.getInt(1)) return
                it.getInt(0)
            }
        }
        val bytes = store.read(file.id)
        try {
            val total = reader.count(bytes, file.mime)
            for (page in start until total) {
                currentCoroutineContext().ensureActive()
                status.value = "Распознавание на устройстве · ${page + 1} / $total"
                val text = normalize(reader.extract(bytes, file.mime, page))
                currentCoroutineContext().ensureActive()
                require(text.length <= 1_000_000)
                publication.withLock {
                    if (!store.isLive(file.id)) return
                    db.beginTransaction()
                    try {
                    db.execSQL("INSERT INTO pages(id,page,body) VALUES(?,?,?)", arrayOf<Any>(file.id, page, text))
                    db.execSQL("INSERT OR REPLACE INTO progress VALUES(?,?,?)", arrayOf<Any>(file.id, page + 1, total))
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
                    revision.value++
                }
            }
        } finally { bytes.fill(0) }
    }
}
