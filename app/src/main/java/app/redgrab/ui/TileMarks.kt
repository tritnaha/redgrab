package app.redgrab.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.layout
import kotlin.math.roundToInt
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * What a theme's mark has to say about a clip. [band]: the colour of its collection, for themes that have one.
 * [number]: its place in the list, from 1. [length]: how long it is, or its kind for a picture. [silent]: a video without sound.
 */
class MarkState(val saved: Boolean, val liked: Boolean, val band: Color?, val copies: Int, val number: Int, val length: String, val silent: Boolean) {
    /** The same in words, for a screen reader. */
    val spoken: String get() = listOfNotNull("Liked".takeIf { liked }, if (saved) "saved on this phone" else "not saved",
        when (copies) { 0 -> null; 1 -> "1 edited copy"; else -> "$copies edited copies" }, "no sound".takeIf { silent }).joinToString(", ")
}

/** A video without sound: a crossed-out speaker beside its length. [described]: where no line of words covers it already (see [MarkState.spoken]). */
@Composable
fun NoSound(tint: Color, modifier: Modifier = Modifier, described: Boolean = false) =
    Icon(Icons.AutoMirrored.Filled.VolumeOff, if (described) "No sound" else null, tint = tint, modifier = modifier.size(11.dp))

/**
 * The width in pixels of the narrowest of [columns] columns in a grid [viewport] pixels wide, as the grid itself
 * divides it. Columns can differ by a pixel; a height worked out from each tile's own width would then differ too,
 * and a grid that fills its shortest column first would put the next row out of order. So the even grid gives
 * every tile the height that goes with this one width.
 */
fun evenTile(viewport: Int, columns: Int, side: Int, gap: Int): Int =
    if (viewport <= 0 || columns <= 0) 0 else ((viewport - 2 * side - (columns - 1) * gap) / columns).coerceAtLeast(0)

private fun Modifier.tileShape(aspect: Float, even: Int) = if (even <= 0) aspectRatio(aspect) else layout { measurable, constraints ->
    val h = (even / aspect).roundToInt()
    val p = measurable.measure(constraints.copy(minHeight = h, maxHeight = h))
    layout(p.width, h) { p.place(0, 0) }
}

/**
 * A clip in a grid, as the theme draws it: the picture alone with the theme's mark on it, or (themes that keep the
 * picture clean) the picture with a strip under it. [strip] false keeps everything on the picture whatever the
 * theme, which is how the wall shows clips. [modifier] carries the tile's shape, selection and taps.
 * [even]: see [evenTile]; 0 = the tile's height follows its own width.
 */
@Composable
fun TileFrame(modifier: Modifier, aspect: Float, mark: MarkState, strip: Boolean, even: Int = 0, picture: @Composable BoxScope.() -> Unit) {
    val l = look
    val ground = MaterialTheme.colorScheme.surfaceContainerHigh
    val shape = Modifier.tileShape(aspect, even)
    if (strip && l.mark.strip) Column(modifier) {
        Box(Modifier.fillMaxWidth().then(shape).background(ground), content = picture)
        TileStrip(l, mark)
    } else Box(modifier.then(shape).background(ground).then(if (l.hairline) Modifier.border(0.5.dp, MaterialTheme.colorScheme.outline) else Modifier)) {
        picture()
        PictureMarks(l, mark, roomy = strip)
    }
}

/** The mark of a theme that draws on the picture. [roomy]: there is room for the length too (not on the wall, not on very small tiles). */
@Composable
private fun BoxScope.PictureMarks(l: Look, m: MarkState, roomy: Boolean) {
    when (l.mark) {
        ClipMark.Classic -> return
        // Themes with a strip, where there is none (the wall): one small mark for what is on the phone.
        ClipMark.Ring, ClipMark.Stub -> {
            if (m.saved) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(8.dp).background(RgGreen, CircleShape).border(1.dp, Color.Black.copy(alpha = 0.5f), CircleShape)
                .semantics { contentDescription = m.spoken })
            return
        }
        ClipMark.Band -> if (m.saved) Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().width(4.dp).background(m.band ?: MaterialTheme.colorScheme.primary)
            .semantics { contentDescription = m.spoken })
        ClipMark.Dot -> if (m.saved || m.liked) Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(13.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape)
            .semantics { contentDescription = m.spoken }, contentAlignment = Alignment.Center) { StarDot(m.saved, m.liked) }
    }
    if (!roomy) return
    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(30.dp).background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f)))))
    Row(Modifier.align(Alignment.BottomStart).padding(start = if (l.mark == ClipMark.Band) 9.dp else 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(m.length, style = MaterialTheme.typography.labelSmall, color = Color.White, fontSize = 10.sp)
        if (m.silent) NoSound(Color.White, Modifier.padding(start = 4.dp))
    }
    // Edited copies: their number, on label stock.
    if (m.copies > 0) Text("${m.copies}", style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
}

/** A star as a chart draws it by brightness: filled for what is on the phone, a ring for what is only liked, both for both. [scale]: against its size on a clip. */
@Composable
fun StarDot(saved: Boolean, liked: Boolean, scale: Float = 1f) {
    Box(contentAlignment = Alignment.Center) {
        if (saved) Box(Modifier.size((if (liked) 5.dp else 8.dp) * scale).background(RgGreen, CircleShape))
        if (liked) Box(Modifier.size(10.dp * scale).border(1.5.dp * scale, RgGreen, CircleShape))
    }
}

/** A frame number as on a contact sheet. Kept: a ring around it, as a grease pencil leaves it (not quite closed, not quite level). Liked: a tick beside it. */
@Composable
fun FrameNumber(number: Int, saved: Boolean, liked: Boolean, style: TextStyle, ink: Color) {
    val pencil = RgGreen
    Text("$number", style = style, color = ink,
        modifier = Modifier.then(if (!saved) Modifier else Modifier.drawBehind {
            rotate(-6f) { drawArc(pencil, startAngle = -70f, sweepAngle = 338f, useCenter = false, topLeft = Offset(0f, 1.dp.toPx()),
                size = Size(size.width, size.height - 2.dp.toPx()), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)) }
        }).padding(horizontal = 6.dp, vertical = 2.dp))
    if (liked) Icon(Icons.Default.Check, null, tint = pencil, modifier = Modifier.padding(start = 1.dp).size(13.dp))
}

/** The strip under a picture: everything a theme says about the clip, so the picture itself stays untouched. */
@Composable
private fun TileStrip(l: Look, m: MarkState) {
    val style = MaterialTheme.typography.labelSmall
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    if (l.mark == ClipMark.Ring) {
        Row(Modifier.fillMaxWidth().height(22.dp).padding(horizontal = 2.dp).semantics(mergeDescendants = true) { contentDescription = "${m.number}, ${m.spoken}" },
            verticalAlignment = Alignment.CenterVertically) {
            FrameNumber(m.number, m.saved, m.liked, style, if (m.saved) MaterialTheme.colorScheme.onSurface else dim)
            if (m.copies > 0) {
                Icon(Icons.Default.ContentCut, null, tint = dim, modifier = Modifier.padding(start = 5.dp).size(10.dp))
                Text("${m.copies}", style = style, color = dim, modifier = Modifier.padding(start = 2.dp))
            }
            Spacer(Modifier.weight(1f))
            if (m.silent) NoSound(dim, Modifier.padding(end = 4.dp))
            Text(m.length, style = style, color = dim, modifier = Modifier.padding(end = 4.dp))
        }
        return
    }
    // A ticket stub, torn along a perforation; brass when the clip is kept.
    val page = MaterialTheme.colorScheme.background
    val ink = if (m.saved) MaterialTheme.colorScheme.onPrimary else dim
    Row(
        Modifier.fillMaxWidth().height(24.dp).background(if (m.saved) RgGreen else MaterialTheme.colorScheme.surfaceContainerHigh)
            .drawBehind {
                val notch = 4.dp.toPx()
                drawLine(page, Offset(notch, 0f), Offset(size.width - notch, 0f), strokeWidth = 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
                drawCircle(page, notch, Offset(0f, 0f)); drawCircle(page, notch, Offset(size.width, 0f))
            }
            .padding(horizontal = 8.dp).semantics(mergeDescendants = true) { contentDescription = m.spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (m.liked) Icon(Icons.Default.Favorite, null, tint = ink, modifier = Modifier.padding(end = 4.dp).size(10.dp))
        if (m.saved) Text(l.text("Kept"), style = style, color = ink)
        if (m.copies > 0) {
            Icon(Icons.Default.ContentCut, null, tint = ink, modifier = Modifier.padding(start = 6.dp).size(10.dp))
            Text("${m.copies}", style = style, color = ink, modifier = Modifier.padding(start = 2.dp))
        }
        Spacer(Modifier.weight(1f))
        if (m.silent) NoSound(ink, Modifier.padding(end = 4.dp))
        Text(m.length, style = style, color = ink)
    }
}
