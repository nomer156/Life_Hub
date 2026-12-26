package dev.lifehub

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.lifehub.storage.Entry

private data class Paper(val light: Color, val dark: Color, val pin: Color)

private val papers = listOf(
    Paper(Color(0xFFFFEDAA), Color(0xFF554624), Color(0xFFAD412F)),
    Paper(Color(0xFFC9EFDD), Color(0xFF20493E), Color(0xFF176D5C)),
    Paper(Color(0xFFFFD8C6), Color(0xFF573A34), Color(0xFF914369)),
    Paper(Color(0xFFD8E9FC), Color(0xFF2C415E), Color(0xFF365894))
)

private val noteShape = GenericShape { size, _ ->
    val fold = size.minDimension * 0.13f
    lineTo(size.width, 0f)
    lineTo(size.width, size.height - fold)
    lineTo(size.width - fold, size.height)
    lineTo(0f, size.height)
    close()
}

internal fun LazyListScope.shoppingNotes(
    rows: List<Entry>,
    owners: Map<String, String>,
    busy: Boolean,
    edit: (Entry) -> Unit,
    toggle: (Entry) -> Unit,
) {
    // Lazy rows keep the board in the same scroll as the rest of the day.
    items(count = (rows.size + 1) / 2, key = { "notes-" + rows[it * 2].id }) { pair ->
        val first = rows[pair * 2]
        val second = rows.getOrNull(pair * 2 + 1)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.25f) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShoppingNote(first, owners, busy, edit, toggle, Modifier.fillMaxWidth())
                    if (second != null) ShoppingNote(second, owners, busy, edit, toggle, Modifier.fillMaxWidth())
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ShoppingNote(first, owners, busy, edit, toggle, Modifier.weight(1f))
                    if (second != null) ShoppingNote(second, owners, busy, edit, toggle, Modifier.weight(1f))
                    else Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ShoppingNote(
    row: Entry,
    owners: Map<String, String>,
    busy: Boolean,
    edit: (Entry) -> Unit,
    toggle: (Entry) -> Unit,
    modifier: Modifier,
) {
    val seed = row.id.hashCode()
    val paper = papers[Math.floorMod(seed, papers.size)]
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ink = if (dark) Color(0xFFFFF8E8) else Color(0xFF23302D)
    val sheet = if (dark) paper.dark else paper.light
    val angle = if (seed and 4 == 0) -1.3f else 1.1f
    Box(modifier.padding(horizontal = 4.dp, vertical = 3.dp).rotate(angle)) {
        Column(
            Modifier.fillMaxWidth().padding(top = 9.dp)
                .shadow(3.dp, noteShape).clip(noteShape)
                .background(Brush.verticalGradient(listOf(sheet, sheet.copy(alpha = 0.88f))))
                .drawBehind {
                    val fold = size.minDimension * 0.13f
                    val flap = Path().apply {
                        moveTo(size.width - fold, size.height)
                        lineTo(size.width - fold, size.height - fold)
                        lineTo(size.width, size.height - fold)
                        close()
                    }
                    drawPath(flap, Color.Black.copy(alpha = 0.16f))
                }
        ) {
            Text(
                row.title, Modifier.fillMaxWidth().heightIn(min = 78.dp)
                    .clickable(onClickLabel = "Изменить покупку", role = Role.Button) { edit(row) }
                    .padding(start = 14.dp, end = 12.dp, top = 23.dp, bottom = 8.dp),
                color = ink, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, maxLines = 6, overflow = TextOverflow.Ellipsis,
                textDecoration = if (row.completed) TextDecoration.LineThrough else null
            )
            val details = listOfNotNull(row.quantity.takeIf { it.isNotBlank() }, row.estimate?.let { dev.lifehub.areas.rub(it) })
            if (details.isNotEmpty()) Text(details.joinToString(" · "), Modifier.padding(horizontal = 12.dp),
                color = ink, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
            val context = listOfNotNull(row.shoppingList.takeIf { it.isNotEmpty() }, owners[row.buyerId])
            if (context.isNotEmpty()) Text(context.joinToString(" · "), Modifier.padding(horizontal = 12.dp),
                color = ink.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(row.completed, enabled = !busy, role = Role.Checkbox, onValueChange = { toggle(row) })
                    .semantics {
                        contentDescription = row.title
                        stateDescription = if (row.completed) "Куплено" else "Нужно купить"
                    }
                    .padding(start = 10.dp, end = 22.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Checkbox(row.completed, onCheckedChange = null, enabled = !busy,
                    colors = CheckboxDefaults.colors(checkedColor = ink, checkmarkColor = sheet, uncheckedColor = ink))
                Text(if (row.completed) "Куплено" else "Купить", color = ink,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
        Canvas(Modifier.align(Alignment.TopCenter).size(24.dp)) {
            val r = size.minDimension * 0.41f
            drawCircle(Color.Black.copy(alpha = 0.20f), r, center + Offset(r * 0.1f, r * 0.35f))
            drawCircle(Brush.radialGradient(listOf(Color.White, paper.pin, Color(0xFF182A31)),
                center = center - Offset(r * 0.36f, r * 0.4f), radius = r * 1.65f), radius = r)
        }
    }
}
