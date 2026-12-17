package dev.lifehub.archive

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import kotlin.math.roundToInt

// PdfRenderer needs random access. Serve only authenticated bytes, with no plaintext temp file.
internal fun <T> withPdf(context: Context, bytes: ByteArray, block: (PdfRenderer) -> T): T {
    val manager = checkNotNull(context.getSystemService(StorageManager::class.java))
    val source = object : ProxyFileDescriptorCallback() {
        override fun onGetSize() = bytes.size.toLong()

        override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
            if (offset < 0 || offset >= bytes.size) return 0
            val start = offset.toInt()
            val count = minOf(size, bytes.size - start, data.size)
            bytes.copyInto(data, 0, start, start + count)
            return count
        }

        override fun onRelease() = Unit
    }
    // A separate looper is mandatory: PDF reads are synchronous on the caller's thread.
    val thread = HandlerThread("ArchivePdf").apply { start() }
    try {
        return manager.openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_READ_ONLY, source, Handler(thread.looper)
        ).use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                require(renderer.pageCount > 0)
                block(renderer)
            }
        }
    } finally {
        thread.quitSafely()
    }
}

internal fun validatePdf(context: Context, bytes: ByteArray) {
    withPdf(context, bytes) { renderer ->
        renderer.openPage(0).use { require(it.width > 0 && it.height > 0) }
    }
}

internal data class Preview(val bitmap: Bitmap, val pageCount: Int)

private const val MAX_EDGE = 2048

internal fun loadPreview(context: Context, bytes: ByteArray, mime: String, page: Int): Preview {
    if (mime == "application/pdf") {
        return withPdf(context, bytes) { renderer ->
            renderer.openPage(page).use { current ->
                require(current.width > 0 && current.height > 0)
                val scale = MAX_EDGE.toDouble() / maxOf(current.width, current.height)
                val bitmap = Bitmap.createBitmap(
                    (current.width * scale).roundToInt().coerceAtLeast(1),
                    (current.height * scale).roundToInt().coerceAtLeast(1),
                    Bitmap.Config.ARGB_8888
                )
                bitmap.eraseColor(Color.WHITE)
                current.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                Preview(bitmap, renderer.pageCount)
            }
        }
    }
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    require(options.outWidth > 0 && options.outHeight > 0)
    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > MAX_EDGE) {
        options.inSampleSize *= 2
    }
    return Preview(requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)), 1)
}
