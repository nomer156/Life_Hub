package dev.lifehub.archive

import android.content.Context
import android.os.Build
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

/** Created only within the serial indexer. No document is written to a temporary file. */
internal class PageText(private val context: Context) : java.io.Closeable {
    private var engine: TessBaseAPI? = null

    private fun ocr(): TessBaseAPI {
        engine?.let { return it }
        val root = File(context.noBackupFilesDir, "ocr-fast-4.1.0")
        val data = File(root, "tessdata")
        check(data.isDirectory || data.mkdirs())
        for (name in listOf("rus.traineddata", "eng.traineddata")) {
            val target = File(data, name)
            if (!target.isFile) {
                val stage = File(data, "$name.tmp")
                context.assets.open("ocr/$name").use { input ->
                    stage.outputStream().use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
                check(stage.renameTo(target))
            }
        }
        val tess = TessBaseAPI()
        engine = tess
        if (!tess.init(root.absolutePath, "rus+eng")) {
            close()
            error("OCR unavailable")
        }
        return tess
    }

    fun count(bytes: ByteArray, mime: String) =
        if (mime == "application/pdf") withPdf(context, bytes) { it.pageCount } else 1

    fun extract(bytes: ByteArray, mime: String, page: Int): String {
        if (mime == "application/pdf" && Build.VERSION.SDK_INT >= 35) {
            val embedded = try {
                withPdf(context, bytes) { pdf ->
                    pdf.openPage(page).use { it.textContents.joinToString(" ") { part -> part.text } }
                }
            } catch (_: Exception) { "" }
            if (embedded.isNotBlank()) return embedded
        }
        val tess = ocr()
        val bitmap = loadPreview(context, bytes, mime, page).bitmap
        try {
            tess.setImage(bitmap)
            return tess.getUTF8Text().orEmpty()
        } finally {
            tess.clear()
            bitmap.recycle()
        }
    }

    override fun close() {
        engine?.recycle()
        engine = null
    }
}
