package app.redgrab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// How far a theme reaches past the lists: its mark in the clip view, the sign of a collection wherever one is
// named, the headings and groups of Settings, the lines of the editor. Every piece falls back to the app's own.

/** The shape of small pieces (chips, buttons) in this theme: its own corner, or the app's pill. */
val Look.chip: Shape get() = corner?.let { RoundedCornerShape(it.coerceAtLeast(2.dp)) } ?: RoundedCornerShape(50)

/** This theme gives every collection a sign of its own (see [ShelfSign]). */
val Look.signsShelves: Boolean get() = mark == ClipMark.Band || mark == ClipMark.Dot

/**
 * The sign of the collection [name] wherever it is named: its band (Spines) or its figure (Night atlas).
 * Nothing in a theme without one; ask [signsShelves] first when something else should stand in its place.
 */
@Composable
fun ShelfSign(name: String, band: Color?, modifier: Modifier = Modifier, height: Dp = 22.dp) {
    when (look.mark) {
        ClipMark.Band -> Box(modifier.width(5.dp).height(height).background(band ?: MaterialTheme.colorScheme.outline, RoundedCornerShape(1.dp)))
        ClipMark.Dot -> { val tint = MaterialTheme.colorScheme.primary; Canvas(modifier.size(height)) { figure(name, tint) } }
        else -> {}
    }
}

/** Spines, in the clip view: the clip's band before its name, as it is down the edge of its picture. Faint while the clip isn't on the phone. */
@Composable
fun ClipBand(m: MarkState) {
    if (look.mark != ClipMark.Band) return
    val band = m.band ?: if (m.saved) MaterialTheme.colorScheme.primary else return
    Box(Modifier.padding(end = 8.dp).width(4.dp).height(20.dp).background(band.copy(alpha = if (m.saved) 1f else 0.4f))
        .semantics { contentDescription = m.spoken })
}

/**
 * What a clip is, beside its name in the clip view (always on black): the theme's own mark, or [classic], the
 * icon the app has always had there.
 */
@Composable
fun ClipSign(m: MarkState, classic: @Composable () -> Unit) {
    when (look.mark) {
        ClipMark.Classic -> classic()
        // Said by the band before the name.
        ClipMark.Band -> {}
        ClipMark.Ring -> Row(Modifier.semantics(mergeDescendants = true) { contentDescription = "${m.number}, ${m.spoken}" }, verticalAlignment = Alignment.CenterVertically) {
            FrameNumber(m.number, m.saved, m.liked, MaterialTheme.typography.labelLarge, Color.White.copy(alpha = if (m.saved) 1f else 0.7f))
        }
        ClipMark.Stub -> if (m.saved || m.liked) Row(
            Modifier.height(22.dp).background(if (m.saved) RgGreen else Color.White.copy(alpha = 0.15f), RoundedCornerShape(2.dp)).tornLeft(Color.Black)
                .padding(start = 10.dp, end = 8.dp).semantics(mergeDescendants = true) { contentDescription = m.spoken },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val ink = if (m.saved) MaterialTheme.colorScheme.onPrimary else Color.White
            if (m.liked) Icon(Icons.Default.Favorite, null, tint = ink, modifier = Modifier.padding(end = if (m.saved) 4.dp else 0.dp).size(11.dp))
            if (m.saved) Text(look.text("Kept"), style = MaterialTheme.typography.labelSmall, color = ink)
        }
        ClipMark.Dot -> if (m.saved || m.liked) Box(Modifier.size(24.dp).semantics { contentDescription = m.spoken }, contentAlignment = Alignment.Center) {
            StarDot(m.saved, m.liked, scale = 1.6f)
        }
    }
}

/** The left edge of a stub: torn along a perforation, with [page] showing through the holes. */
fun Modifier.tornLeft(page: Color): Modifier = drawBehind {
    val r = 1.6.dp.toPx()
    var y = r * 1.5f
    while (y < size.height) { drawCircle(page, r, Offset(0f, y)); y += r * 3.2f }
}

/** A line of perforation down a stub, [at] from its left edge. */
fun Modifier.perforated(at: Dp, ink: Color): Modifier = drawBehind {
    drawLine(ink, Offset(at.toPx(), 3.dp.toPx()), Offset(at.toPx(), size.height - 3.dp.toPx()), strokeWidth = 1.dp.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.5.dp.toPx(), 2.5.dp.toPx())), cap = StrokeCap.Butt)
}

/** The heading over a group of rows (Settings, sheets), as the theme sets it. */
@Composable
fun GroupHead(text: String, modifier: Modifier = Modifier) {
    val l = look
    val c = MaterialTheme.colorScheme
    when (l.head) {
        Head.Classic -> Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = c.primary, modifier = modifier)
        // Label stock, as on the spine of a tape.
        Head.Labels -> Box(modifier) {
            Text(l.text(text), style = MaterialTheme.typography.labelMedium, color = c.onPrimary,
                modifier = Modifier.background(c.primary, RoundedCornerShape(2.dp)).padding(horizontal = 8.dp, vertical = 3.dp).semantics { contentDescription = text })
        }
        // Set like a line on a bill.
        Head.Bill -> Text(l.text(text), style = MaterialTheme.typography.titleMedium, color = c.onSurface, modifier = modifier.semantics { contentDescription = text })
        // A caption with a rule running on from it.
        Head.Line, Head.Slim -> Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(l.text(text), style = MaterialTheme.typography.labelMedium, color = if (l.head == Head.Line) c.primary else c.onSurfaceVariant,
                modifier = Modifier.semantics { contentDescription = text })
            HorizontalDivider(Modifier.padding(start = 10.dp).weight(1f), thickness = 0.5.dp, color = c.outline)
        }
    }
}

/**
 * A group of rows. The app's own is a card; Contact sheet leaves the rows plain, Night atlas draws a hairline
 * around them, and the others keep the card with their own corner.
 */
@Composable
fun GroupCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val l = look
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(l.corner?.times(2f) ?: 12.dp)
    val ground = when (l.head) {
        Head.Line -> Modifier
        Head.Slim -> Modifier.border(0.5.dp, c.outline, shape)
        else -> Modifier.background(c.surfaceContainer, shape)
    }
    Column(modifier.fillMaxWidth().clip(shape).then(ground), content = content)
}

/** The lines of the editor's crop frame: [frame] and its [width] in dp, the [guide] lines inside, the [corner] handles and their thickness. */
class Lines(val frame: Color, val width: Float, val guide: Color, val guideWidth: Float, val corner: Color, val cornerWidth: Float, val round: Boolean)

/** The editor's lines in this theme: the grease pencil of a contact sheet, the hairlines of a chart, or the app's white. */
val editorLines: Lines
    @Composable get() = when (look.mark) {
        ClipMark.Ring -> Lines(RgGreen, 2f, RgGreen.copy(alpha = 0.45f), 1f, RgGreen, 4f, round = true)
        ClipMark.Dot -> Lines(RgGreen, 0.75f, Color.White.copy(alpha = 0.45f), 0.5f, RgGreen, 2f, round = false)
        else -> Lines(Color.White, 1.5f, Color.White.copy(alpha = 0.35f), 1f, Color.White, 4f, round = false)
    }
