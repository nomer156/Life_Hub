package dev.lifehub.archive

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import dev.lifehub.storage.ArchiveHit
import dev.lifehub.storage.ArchiveVersion
import dev.lifehub.storage.matchRanges

internal enum class ArchiveFormat(val label: String) {
    ALL("Все"), PDF("PDF"), PHOTO("Фото");

    fun accepts(file: ArchiveVersion): Boolean = when (this) {
        ALL -> true
        PDF -> file.mime == "application/pdf"
        PHOTO -> file.mime.startsWith("image/")
    }
}

@Composable
internal fun MatchExcerpt(hit: ArchiveHit, query: String) {
    val page = hit.page ?: return
    val excerpt = hit.excerpt
    val colors = MaterialTheme.colorScheme
    val content = remember(page, hit.file.mime, excerpt, query, colors) {
        buildAnnotatedString {
            append(if (hit.file.mime == "application/pdf") "Стр. ${page + 1}" else "Текст на фото")
            if (excerpt != null) {
                append(" · ")
                val offset = length
                append(excerpt)
                val highlight = SpanStyle(
                    color = colors.onPrimaryContainer, background = colors.primaryContainer,
                    fontWeight = FontWeight.Bold
                )
                for (range in matchRanges(excerpt, query)) {
                    addStyle(highlight, offset + range.first, offset + range.last + 1)
                }
            }
        }
    }
    Text(content, style = MaterialTheme.typography.bodyMedium, color = colors.onSurface,
        maxLines = 3, overflow = TextOverflow.Ellipsis)
}
