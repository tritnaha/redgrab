package app.redgrab.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.redgrab.Trim
import kotlin.math.abs
import kotlin.math.roundToLong

/** What a finger has hold of on the trim strip: one of the two ends, or the play position between them. */
enum class TrimPart { Start, End, Head }

/**
 * The clip as a strip of its pictures with a handle at each end of the part that is kept. Dragging a handle moves that end;
 * dragging anywhere else moves the play position. A handle that is held still, or moved very slowly, goes over to fine moves:
 * a picture of the video for every few millimetres, landing on whole pictures. [onMove] is told so with `fine`.
 */
@Composable
fun TrimStrip(
    frames: List<ImageBitmap?>, trim: Trim, positionMs: Long, frameMs: Double, enabled: Boolean, fineOn: TrimPart?,
    onGrab: (TrimPart) -> Unit, onMove: (part: TrimPart, ms: Long, fine: Boolean) -> Unit, onRelease: (TrimPart) -> Unit,
    modifier: Modifier = Modifier,
) {
    val now by rememberUpdatedState(trim)
    val perFrame by rememberUpdatedState(frameMs)
    val grab by rememberUpdatedState(onGrab)
    val move by rememberUpdatedState(onMove)
    val release by rememberUpdatedState(onRelease)
    val haptic = LocalHapticFeedback.current
    val accent = MaterialTheme.colorScheme.primary
    val onAccent = MaterialTheme.colorScheme.onPrimary
    val says = "Trim: ${Trim.clock(trim.startMs)} to ${Trim.clock(trim.endMs)}"
    Box(
        modifier.fillMaxWidth().height(STRIP_HEIGHT).testTag("trim-strip").semantics { contentDescription = says }
            // The handles start out at the edges of the screen, where a sideways drag is the system's "Back": not on this strip.
            .systemGestureExclusion()
            .then(if (!enabled || trim.durationMs <= 0) Modifier else Modifier.pointerInput(Unit) {
                val pad = HANDLE.toPx()
                val reach = 28.dp.toPx()
                val slop = viewConfiguration.touchSlop / 2
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val t = now
                    val track = (size.width - 2 * pad).coerceAtLeast(1f)
                    fun x(ms: Long) = pad + ms.toFloat() / t.durationMs * track
                    // The handles sit outside the part they hold: the start's to the left of it, the end's to the right.
                    val toStart = abs(down.position.x - (x(t.startMs) - pad / 2))
                    val toEnd = abs(down.position.x - (x(t.endMs) + pad / 2))
                    val part = when {
                        minOf(toStart, toEnd) > reach -> TrimPart.Head
                        toStart <= toEnd -> TrimPart.Start
                        else -> TrimPart.End
                    }
                    // Where the held part is, in milliseconds; kept as a fraction so slow moves add up.
                    var at = when (part) {
                        TrimPart.Start -> t.startMs.toDouble()
                        TrimPart.End -> t.endMs.toDouble()
                        TrimPart.Head -> ((down.position.x - pad) / track * t.durationMs).toDouble()
                    }
                    var fine = false
                    var restX = down.position.x
                    var restAt = down.uptimeMillis
                    fun goFine() {
                        if (fine || part == TrimPart.Head) return
                        fine = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        move(part, at.roundToLong(), true)
                    }
                    down.consume()
                    grab(part)
                    if (part == TrimPart.Head) move(part, now.within(at.roundToLong()), false)
                    while (true) {
                        // A finger that lies still sends nothing: the wait itself is what finds the hold.
                        val ev = if (fine || part == TrimPart.Head) awaitPointerEvent() else withTimeoutOrNull(HOLD_MS) { awaitPointerEvent() }
                        if (ev == null) { goFine(); continue }
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        if (abs(ch.position.x - restX) > slop) { restX = ch.position.x; restAt = ch.uptimeMillis }
                        else if (ch.uptimeMillis - restAt >= HOLD_MS) goFine()
                        val c = now
                        val coarse = c.durationMs / track
                        val perPx = if (fine) minOf(coarse.toDouble(), perFrame / FINE_STEP.toPx()) else coarse.toDouble()
                        at += (ch.position.x - ch.previousPosition.x) * perPx
                        at = when (part) {
                            TrimPart.Start -> at.coerceIn(0.0, (c.endMs - c.least).coerceAtLeast(0L).toDouble())
                            TrimPart.End -> at.coerceIn(minOf(c.startMs + c.least, c.durationMs).toDouble(), c.durationMs.toDouble())
                            TrimPart.Head -> at.coerceIn(c.startMs.toDouble(), c.endMs.toDouble())
                        }
                        move(part, at.roundToLong(), fine)
                        ch.consume()
                    }
                    release(part)
                }
            }),
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = HANDLE).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            frames.forEach { f ->
                if (f != null) Image(f, null, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop)
                else Box(Modifier.weight(1f).fillMaxHeight())
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            if (trim.durationMs <= 0) return@Canvas
            val pad = HANDLE.toPx()
            val track = size.width - 2 * pad
            fun x(ms: Long) = pad + ms.toFloat() / trim.durationMs * track
            val l = x(trim.startMs); val r = x(trim.endMs)
            val shade = Color.Black.copy(alpha = 0.62f)
            drawRect(shade, Offset(pad, 0f), Size(l - pad, size.height))
            drawRect(shade, Offset(r, 0f), Size(pad + track - r, size.height))
            // The kept part: a rail above and below, and a handle at each end.
            val rail = 3.dp.toPx()
            drawRect(accent, Offset(l, 0f), Size(r - l, rail))
            drawRect(accent, Offset(l, size.height - rail), Size(r - l, rail))
            val round = CornerRadius(5.dp.toPx())
            for (end in listOf(false, true)) {
                val held = fineOn == (if (end) TrimPart.End else TrimPart.Start)
                val left = if (end) r else l - pad
                drawRoundRect(if (held) onAccent else accent, Offset(left, 0f), Size(pad, size.height), round)
                if (held) drawRoundRect(accent, Offset(left, 0f), Size(pad, size.height), round, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                val grip = left + pad / 2
                drawLine(if (held) accent else onAccent, Offset(grip, size.height * 0.32f), Offset(grip, size.height * 0.68f), 2.dp.toPx(),
                    cap = androidx.compose.ui.graphics.StrokeCap.Round)
            }
            // The play position.
            if (positionMs in trim.startMs..trim.endMs) {
                val p = x(positionMs)
                drawLine(Color.Black.copy(alpha = 0.5f), Offset(p, rail), Offset(p, size.height - rail), 4.dp.toPx())
                drawLine(Color.White, Offset(p, rail), Offset(p, size.height - rail), 2.dp.toPx())
            }
        }
    }
}

/** Tall enough to tell one moment of the clip from the next. */
private val STRIP_HEIGHT = 84.dp
private val HANDLE = 16.dp
/** In fine moves the finger travels this far for one picture of the video. */
private val FINE_STEP = 9.dp
private const val HOLD_MS = 380L
/** How many pictures the strip shows, and how tall they are made (pixels). */
const val STRIP_FRAMES = 10
const val STRIP_FRAME_PX = 252
