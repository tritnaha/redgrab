package app.redgrab.ui

import app.redgrab.recipeOf
import app.redgrab.noteEdit
import app.redgrab.*
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.Gradient
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.redgrab.Adjust
import app.redgrab.AppLog
import app.redgrab.Look
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.FilterChip
import app.redgrab.Clip
import app.redgrab.ClipExporter
import app.redgrab.EditCopy
import app.redgrab.EditParams
import app.redgrab.Format
import app.redgrab.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material.icons.filled.Crop
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.media3.common.VideoSize
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.redgrab.Trim
import kotlinx.coroutines.isActive

private const val PREVIEW_STOPPED = "The preview stopped. Tap the picture to start it."

/** Whether a player that stopped with an error is started again: up to [max] times within [windowMs], so a clip that can't be played isn't tried for ever. */
internal class Restarts(private val max: Int = 4, private val windowMs: Long = 20_000) {
    private val at = ArrayDeque<Long>()
    fun again(now: Long): Boolean {
        while (at.isNotEmpty() && now - at.first() > windowMs) at.removeFirst()
        if (at.size >= max) return false
        at.addLast(now)
        return true
    }
    fun reset() = at.clear()
}

/**
 * Simple clip editor: trim (a strip of the clip's pictures with a handle at each end; the preview loops the selection
 * and follows whatever is dragged), crop, looks, fade in/out, mute.
 * Saves either a new linked copy (`<id>-edit-N.mp4`) or, after confirmation, overwrites the file.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@OptIn(UnstableApi::class)
@Composable
fun EditorScreen(vm: MainViewModel, clip: Clip) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var source by remember { mutableStateOf<Uri?>(null) }
    var sourceName by remember { mutableStateOf("") }
    var loadError by remember { mutableStateOf<String?>(null) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var trim by remember { mutableStateOf(Trim(0L, 0L, 0L)) } // the part that is kept
    // The trim strip: its pictures, how long one picture of the video lasts, and what a finger has hold of.
    val frames = remember { mutableStateListOf<ImageBitmap?>().apply { repeat(STRIP_FRAMES) { add(null) } } }
    var frameMs by remember { mutableDoubleStateOf(Trim.FRAME_MS) }
    var held by remember { mutableStateOf<TrimPart?>(null) }
    var fine by remember { mutableStateOf<TrimPart?>(null) }
    var fadeIn by remember { mutableFloatStateOf(0f) }      // seconds
    var fadeOut by remember { mutableFloatStateOf(0f) }
    // Opened from a send to WhatsApp: what is made goes in the clip's place this once, and nothing is saved.
    val forShare = vm.shareEditing == clip.id
    var mute by remember { mutableStateOf(!clip.hasAudio || (forShare && vm.shareChoice?.items?.firstOrNull { it.clip.id == clip.id }?.mute == true)) }
    var playing by remember { mutableStateOf(true) }
    var position by remember { mutableLongStateOf(0L) }
    var exporting by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var confirmOverwrite by remember { mutableStateOf(false) }
    var adjust by remember { mutableStateOf(Adjust()) }
    // Crop: the frame on the picture, the shape it is held to, and the picture's size as the file has it.
    var crop by remember { mutableStateOf(CropRect()) }
    var shape by remember { mutableStateOf(CropShape.Free) }
    var fileSize by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // The shape the player gives the picture on screen (the frame is drawn over exactly that).
    var playerAspect by remember { mutableStateOf<Float?>(null) }
    /** The picture in pixels as it is shown with [a]: a quarter turn swaps its sides. */
    fun shownSize(a: Adjust = adjust): Pair<Int, Int>? = fileSize?.let { (w, h) -> if (a.rotation % 180 == 0) w to h else h to w }
    fun shownAspect(a: Adjust = adjust): Float? = shownSize(a)?.let { (w, h) -> w.toFloat() / h }
    /** Turning or mirroring changes what the frame lies on: it starts again, in the chosen shape. */
    fun change(a: Adjust) {
        if (a.rotation != adjust.rotation || a.mirror != adjust.mirror) crop = shownAspect(a)?.let { CropRect.of(shape, it) } ?: CropRect()
        adjust = a
    }

    val exo = remember { ExoPlayer.Builder(ctx).build().apply { repeatMode = Player.REPEAT_MODE_OFF; volume = 0f } }
    val restarts = remember { Restarts() }
    // Whether the player has been given a look: only then does it draw the picture through its effects.
    var looked by remember { mutableStateOf(false) }

    // Find the saved file to edit (edits always work on the phone's copy, never a stream).
    LaunchedEffect(clip.id) {
        val found = withContext(Dispatchers.IO) { vm.library.localFile(clip) }
        if (found == null) { loadError = "The saved file wasn't found in the save folder."; return@LaunchedEffect }
        source = found.first
        sourceName = clip.copyFile ?: found.second?.fileName(clip.id) ?: ""
        fileSize = withContext(Dispatchers.IO) { ClipExporter.pictureSize(ctx, found.first) }
        exo.setMediaItem(MediaItem.fromUri(found.first))
        exo.prepare()
        exo.play()
    }
    DisposableEffect(exo) {
        val l = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY && durationMs == 0L) { durationMs = exo.duration.coerceAtLeast(1); trim = Trim.whole(durationMs) }
            }
            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) playerAspect = size.width * size.pixelWidthHeightRatio / size.height
            }
            // The player stops for good on an error, and the picture then stays as it is whatever is dragged. (Media3's effects
            // can fail on a seek: a picture arrives after its queue was emptied, ExternalTextureManager, 1.11.1.) Started
            // again it goes on where it was put.
            override fun onPlayerError(e: androidx.media3.common.PlaybackException) {
                val why = generateSequence<Throwable>(e) { it.cause }.last().javaClass.simpleName
                if (restarts.again(android.os.SystemClock.elapsedRealtime())) {
                    AppLog.w("Editor: the player stopped (${e.errorCodeName}, $why) and was started again")
                    exo.prepare()
                } else {
                    AppLog.w("Editor: the player keeps stopping (${e.errorCodeName}, $why)")
                    exo.pause(); playing = false
                    loadError = if (durationMs == 0L) "The clip can't be played." else PREVIEW_STOPPED
                }
            }
        }
        exo.addListener(l)
        onDispose { exo.removeListener(l); exo.release() }
    }
    LaunchedEffect(mute) { exo.volume = if (mute || vm.playMuted) 0f else 1f }
    val lifecycleNow = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(app.redgrab.AppLock.locked) { if (app.redgrab.AppLock.locked) exo.pause() else if (playing && lifecycleNow.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) exo.play() }
    // Never keep playing (and sounding) once the app is in the background.
    val wantPlaying by rememberUpdatedState(playing)
    val lifecycle = lifecycleNow
    DisposableEffect(exo, lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_STOP) exo.pause()
            // Not behind the lock screen: there it starts again once unlocked.
            else if (ev == androidx.lifecycle.Lifecycle.Event.ON_START && wantPlaying && !app.redgrab.AppLock.locked) exo.play()
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    val startMs = trim.startMs
    val endMs = trim.endMs

    // The pictures of the trim strip, each shown as soon as it is there.
    LaunchedEffect(source) {
        val src = source ?: return@LaunchedEffect
        val perFrame = withContext(Dispatchers.IO) {
            runCatching { Trim.strip(ctx, src, STRIP_FRAMES, STRIP_FRAME_PX) { i, b -> frames[i] = b.asImageBitmap(); isActive } }
                .onFailure { AppLog.w("No pictures for the trim strip: ${it.message}") }.getOrNull()
        }
        if (perFrame != null) frameMs = perFrame
    }

    // Loop playback inside the selected range. Not while a finger moves an end or the play position, and not while paused:
    // then the picture stays where it was put.
    val loopStart by rememberUpdatedState(startMs)
    val loopEnd by rememberUpdatedState(endMs)
    LaunchedEffect(durationMs) {
        while (true) {
            if (held == null) {
                position = exo.currentPosition
                val over = position >= loopEnd - 30 || position < loopStart - 300 || exo.playbackState == Player.STATE_ENDED
                if (durationMs > 0 && exo.playWhenReady && over) exo.seekTo(loopStart)
            }
            delay(30)
        }
    }

    /** Puts the picture of [ms] on screen. The very end of a file has no picture, so the last one stands in for it. */
    fun show(ms: Long) {
        val to = ms.coerceIn(0L, (durationMs - frameMs.toLong()).coerceAtLeast(0L))
        position = to
        exo.seekTo(to)
    }
    /** The last picture that is kept. */
    fun lastKept() = (trim.endMs - frameMs.toLong()).coerceAtLeast(trim.startMs)
    /** One end moved by whole pictures: playback stops there, on the picture that is now the first or the last. */
    fun nudge(end: Boolean, by: Int) {
        if (durationMs == 0L) return
        exo.pause(); playing = false
        trim = trim.stepped(end, by, frameMs)
        show(if (end) lastKept() else trim.startMs)
    }

    // The frame is written on whole, even pixels (encoders want even sizes). With the picture's size unknown there is no frame.
    fun params() = EditParams(startMs, endMs, (fadeIn * 1000).toLong(), (fadeOut * 1000).toLong(), mute, adjust,
        shownSize()?.let { (w, h) -> crop.snapped(w, h) } ?: CropRect())

    // Live preview of the look/adjustments (fades are only applied when saving).
    LaunchedEffect(adjust, durationMs) {
        if (durationMs == 0L) return@LaunchedEffect
        val effects = ClipExporter.pictureEffects(adjust)
        // Even an empty list turns the player's effects on, so none is given before there is a look to show.
        if (effects.isEmpty() && !looked) return@LaunchedEffect
        delay(250) // wait until the slider settles; each change restarts this effect
        runCatching {
            val pos = exo.currentPosition
            exo.setVideoEffects(effects)
            looked = true
            // Paused stays paused: the picture is shown with the new look and doesn't start to play.
            exo.stop(); exo.prepare(); exo.seekTo(pos)
        }.onFailure { AppLog.w("Live filter preview not supported on this device: ${it.message}") }
    }

    fun runExport(overwrite: Boolean) {
        val src = source ?: return
        exo.pause()
        progress = 0
        exporting = scope.launch {
            val p = params()
            val result = runCatching {
                val out: File = ClipExporter.export(ctx, src, p) { progress = it }
                withContext(Dispatchers.IO) { saveResult(vm, clip, out, p, overwrite, durationMs) }
            }
            exporting = null
            result.onSuccess { msg ->
                AppLog.i(msg)
                vm.say(if (overwrite) "Saved" else "Copy saved")
                vm.closeEditor()
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) return@onFailure
                AppLog.e("Editing ${clip.id} failed: ${e.message}", e)
                loadError = "Saving failed: ${e.message}. See Log."
            }
        }
    }

    fun runForShare() {
        val src = source ?: return
        exo.pause()
        progress = 0
        exporting = scope.launch {
            val p = params()
            val result = runCatching {
                val out: File = ClipExporter.export(ctx, src, p) { progress = it }
                withContext(Dispatchers.IO) { app.redgrab.WhatsAppShare.keepEdit(ctx, clip.id, out) }
            }
            exporting = null
            result.onSuccess { vm.useForShare(it, p, durationMs) }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) return@onFailure
                AppLog.e("Editing ${clip.id} for WhatsApp failed: ${e.message}", e)
                loadError = "Editing failed: ${e.message}. See Log."
            }
        }
    }

    BackHandler { if (exporting == null) vm.closeEditor() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (exporting == null) vm.closeEditor() }) { Icon(Icons.Default.Close, "Close editor") }
                Column(Modifier.weight(1f)) {
                    Text(if (forShare) "Edit for WhatsApp" else "Edit clip", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(sourceName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Preview; tap to play/pause. As tall as the picture needs (an upright clip gets more room, for the crop frame),
            // within limits; the picture has a box of exactly its shape, which the crop frame is drawn over.
            val screen = LocalConfiguration.current
            val pictureAspect = playerAspect ?: shownAspect()
            val previewHeight = (screen.screenWidthDp / (pictureAspect ?: 1.6f)).coerceIn(200f, maxOf(200f, screen.screenHeightDp * 0.42f)).dp
            Box(
                Modifier.fillMaxWidth().height(previewHeight).background(Color.Black)
                    .clickable(remember { MutableInteractionSource() }, null) {
                        // By what was asked for, not by whether a picture is moving right now: while the clip is still being
                        // made ready a tap pauses it too.
                        if (exo.playerError != null) { restarts.reset(); if (loadError == PREVIEW_STOPPED) loadError = null; exo.prepare() }
                        if (exo.playWhenReady) exo.pause() else exo.play(); playing = exo.playWhenReady
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(if (pictureAspect != null) Modifier.aspectRatio(pictureAspect) else Modifier.fillMaxSize()) {
                    AndroidView(modifier = Modifier.fillMaxSize(), factory = { c ->
                        PlayerView(c).apply { useController = false; resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT; player = exo }
                    })
                    val lock = shownAspect()?.let { CropRect.lock(shape, it) }
                    // What a screen reader says of the frame: its size and place in pixels.
                    val says = shownSize()?.let { (w, h) ->
                        if (crop.isFull) "whole picture" else crop.pixels(w, h).let { "${it[2]}×${it[3]}, ${it[0]} from the left, ${it[1]} from the top" }
                    }.orEmpty()
                    if (pictureAspect != null && fileSize != null && durationMs > 0) CropFrame(crop, lock, "Crop frame: $says", enabled = exporting == null) { crop = it }
                }
                if (!playing) Icon(Icons.Default.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(56.dp))
                if (durationMs == 0L && loadError == null) CircularProgressIndicator(color = Color.White)
            }

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                loadError?.let { Text(it, color = MaterialTheme.colorScheme.error) }

                Section(Icons.Default.ContentCut, "Trim",
                    "${Trim.clock(startMs)} – ${Trim.clock(endMs)}  ·  ${Trim.clock(endMs - startMs)}")
                // The picture above follows whatever is dragged: an end, or the play position between the ends.
                TrimStrip(
                    frames, trim, position, frameMs, enabled = durationMs > 0 && exporting == null, fineOn = fine,
                    onGrab = { part -> held = part; exo.isScrubbingModeEnabled = true },
                    onMove = { part, ms, isFine ->
                        fine = if (isFine) part else null
                        when (part) {
                            TrimPart.Start -> { trim = trim.withStart(if (isFine) Trim.onFrame(ms, frameMs) else ms); show(trim.startMs) }
                            TrimPart.End -> { trim = trim.withEnd(if (isFine) Trim.onFrame(ms, frameMs) else ms); show(lastKept()) }
                            TrimPart.Head -> show(ms)
                        }
                    },
                    onRelease = { part ->
                        exo.isScrubbingModeEnabled = false
                        // While playing, a new end is followed by the last moments before it; paused, its picture stays.
                        if (exo.playWhenReady) when (part) {
                            TrimPart.Start -> exo.seekTo(trim.startMs)
                            TrimPart.End -> exo.seekTo(maxOf(trim.startMs, trim.endMs - 1500))
                            TrimPart.Head -> {}
                        }
                        fine = null; held = null
                    },
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FrameStep("Start", durationMs > 0 && exporting == null) { nudge(false, it) }
                    Spacer(Modifier.weight(1f))
                    FrameStep("End", durationMs > 0 && exporting == null) { nudge(true, it) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { trim = trim.withStart(position) }, enabled = durationMs > 0 && exporting == null) { Text("Start here") }
                    FilledTonalButton(onClick = { trim = trim.withEnd(position) }, enabled = durationMs > 0 && exporting == null) { Text("End here") }
                    TextButton(onClick = { trim = Trim.whole(durationMs) }, enabled = !trim.isWhole && exporting == null) { Text("Reset") }
                }

                if (fileSize != null) {
                    Spacer(Modifier.height(8.dp))
                    val size = shownSize()
                    Section(Icons.Default.Crop, "Crop", if (crop.isFull || size == null) "Off" else crop.pixels(size.first, size.second).let { "${it[2]}×${it[3]}" })
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        CropShape.entries.forEach { sh ->
                            // A shape puts its largest frame in the middle; "Free" leaves the frame as it is.
                            FilterChip(shape == sh, { shape = sh; if (sh != CropShape.Free) crop = shownAspect()?.let { CropRect.of(sh, it) } ?: CropRect() }, { Text(sh.label) }, enabled = exporting == null)
                        }
                        if (!crop.isFull) TextButton(onClick = { shape = CropShape.Free; crop = CropRect() }) { Text("Reset") }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Section(Icons.Default.AutoAwesome, "Look", adjust.look.label)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Look.entries.forEach { l ->
                        FilterChip(adjust.look == l, { adjust = adjust.copy(look = l) }, { Text(l.label) }, enabled = exporting == null)
                    }
                }
                Section(Icons.Default.Tune, "Adjust", if (adjust.brightness == 0f && adjust.contrast == 0f && adjust.saturation == 0f) "Off" else "On")
                AdjustSlider("Brightness", adjust.brightness, -0.5f..0.5f) { adjust = adjust.copy(brightness = it) }
                AdjustSlider("Contrast", adjust.contrast, -0.5f..0.5f) { adjust = adjust.copy(contrast = it) }
                AdjustSlider("Saturation", adjust.saturation / 100f, -1f..1f) { adjust = adjust.copy(saturation = it * 100f) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalButton(onClick = { change(adjust.copy(rotation = (adjust.rotation + 90) % 360)) }) {
                        Icon(Icons.AutoMirrored.Filled.RotateRight, null); Spacer(Modifier.width(6.dp)); Text(if (adjust.rotation == 0) "Rotate" else "${adjust.rotation}°")
                    }
                    FilterChip(adjust.mirror, { change(adjust.copy(mirror = !adjust.mirror)) }, { Text("Mirror") },
                        leadingIcon = { Icon(Icons.Default.Flip, null, Modifier.size(18.dp)) })
                    if (!adjust.isIdentity) TextButton(onClick = { change(Adjust()) }) { Text("Reset") }
                }

                Spacer(Modifier.height(8.dp))
                Section(Icons.Default.Gradient, "Fade in", if (fadeIn == 0f) "Off" else "%.1f s".format(fadeIn))
                Slider(fadeIn, { fadeIn = it }, valueRange = 0f..3f, steps = 5, enabled = exporting == null)
                Section(Icons.Default.Gradient, "Fade out", if (fadeOut == 0f) "Off" else "%.1f s".format(fadeOut))
                Slider(fadeOut, { fadeOut = it }, valueRange = 0f..3f, steps = 5, enabled = exporting == null)
                Text("Fades go to/from black (and silence) and are applied when you save.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.AutoMirrored.Filled.VolumeOff, null)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Remove sound")
                        Text(if (!clip.hasAudio) "This clip has no sound." else if (forShare) "Sent without sound." else "The saved clip will have no audio track.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(mute, { mute = it }, enabled = clip.hasAudio && exporting == null)
                }
            }

            // Save actions.
            Column(Modifier.padding(16.dp)) {
                exporting?.let {
                    Text(if (forShare) "Preparing… $progress%" else "Saving… $progress%", style = MaterialTheme.typography.labelLarge)
                    LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                    OutlinedButton(onClick = { it.cancel(); exporting = null }, modifier = Modifier.fillMaxWidth()) { Text("Cancel") }
                } ?: if (forShare) {
                    Button(onClick = { runForShare() }, enabled = source != null && durationMs > 0, modifier = Modifier.fillMaxWidth()) { Text("Use") }
                } else {
                    Button(onClick = { runExport(overwrite = false) }, enabled = source != null && durationMs > 0, modifier = Modifier.fillMaxWidth()) {
                        Text("Save as copy")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { confirmOverwrite = true }, enabled = source != null && durationMs > 0, modifier = Modifier.fillMaxWidth()) {
                        Text(if (clip.isCopy) "Overwrite this copy" else "Overwrite original")
                    }
                }
            }
        }
    }

    if (confirmOverwrite) {
        AlertDialog(
            onDismissRequest = { confirmOverwrite = false },
            title = { Text("Overwrite $sourceName?") },
            text = { Text("The saved file is replaced with the edited version. This can't be undone. \"Save as copy\" keeps the original.") },
            confirmButton = { TextButton(onClick = { confirmOverwrite = false; runExport(overwrite = true) }) { Text("Overwrite") } },
            dismissButton = { TextButton(onClick = { confirmOverwrite = false }) { Text("Cancel") } },
        )
    }
}

/**
 * The crop frame over the picture: drag a corner to size it (held to [lock], a shape in fractions of the picture, when
 * there is one), drag inside to move it. What is outside the frame is dimmed. A tap goes through to the picture.
 */
@Composable
private fun CropFrame(crop: CropRect, lock: Float?, says: String, enabled: Boolean, onChange: (CropRect) -> Unit) {
    val now by rememberUpdatedState(crop)
    val keep by rememberUpdatedState(lock)
    val change by rememberUpdatedState(onChange)
    val reach = with(LocalDensity.current) { 36.dp.toPx() }
    // The frame, its guides and its corners in the theme's own line (a grease pencil, a chart's hairlines).
    val lines = editorLines
    Canvas(
        Modifier.fillMaxSize().semantics { contentDescription = says }
            .then(if (!enabled) Modifier else Modifier.pointerInput(Unit) {
                var corner: CropRect.Corner? = null
                var moving = false
                // Where the dragged corner is, in fractions of the picture: it follows the finger from where it was, without a jump.
                var at = Offset.Zero
                detectDragGestures(
                    onDragStart = { p ->
                        val c = now
                        fun x(k: CropRect.Corner) = if (k.isLeft) c.left else c.right
                        fun y(k: CropRect.Corner) = if (k.isTop) c.top else c.bottom
                        corner = CropRect.Corner.entries.minByOrNull { (p - Offset(x(it) * size.width, y(it) * size.height)).getDistance() }
                            ?.takeIf { (p - Offset(x(it) * size.width, y(it) * size.height)).getDistance() <= reach }
                        moving = corner == null && p.x / size.width in c.left..c.right && p.y / size.height in c.top..c.bottom
                        corner?.let { at = Offset(x(it), y(it)) }
                    },
                    onDrag = { pointer, d ->
                        val dx = d.x / size.width
                        val dy = d.y / size.height
                        val k = corner
                        if (k != null) { at += Offset(dx, dy); change(now.dragged(k, at.x, at.y, keep)) }
                        else if (moving) change(now.moved(dx, dy))
                        pointer.consume()
                    },
                )
            }),
    ) {
        val l = crop.left * size.width; val t = crop.top * size.height
        val r = crop.right * size.width; val b = crop.bottom * size.height
        val shade = Color.Black.copy(alpha = 0.6f)
        if (!crop.isFull) {
            drawRect(shade, Offset.Zero, Size(size.width, t))
            drawRect(shade, Offset(0f, b), Size(size.width, size.height - b))
            drawRect(shade, Offset(0f, t), Size(l, b - t))
            drawRect(shade, Offset(r, t), Size(size.width - r, b - t))
            drawRect(lines.frame, Offset(l, t), Size(r - l, b - t), style = Stroke(lines.width.dp.toPx()))
            // Thirds, as a guide.
            for (i in 1..2) {
                drawLine(lines.guide, Offset(l + (r - l) * i / 3f, t), Offset(l + (r - l) * i / 3f, b), lines.guideWidth.dp.toPx())
                drawLine(lines.guide, Offset(l, t + (b - t) * i / 3f), Offset(r, t + (b - t) * i / 3f), lines.guideWidth.dp.toPx())
            }
        }
        // The corners to drag: always there, so the frame is found before anything is cut.
        val arm = 18.dp.toPx(); val thick = lines.cornerWidth.dp.toPx(); val inset = thick / 2f
        val cap = if (lines.round) androidx.compose.ui.graphics.StrokeCap.Round else androidx.compose.ui.graphics.StrokeCap.Butt
        for (k in CropRect.Corner.entries) {
            val cx = if (k.isLeft) l + inset else r - inset
            val cy = if (k.isTop) t + inset else b - inset
            drawLine(lines.corner, Offset(cx, cy), Offset(cx + if (k.isLeft) arm else -arm, cy), thick, cap)
            drawLine(lines.corner, Offset(cx, cy), Offset(cx, cy + if (k.isTop) arm else -arm), thick, cap)
        }
    }
}

/** One end of the trim, a picture of the video back or on at a time. [step] gets -1 or 1. */
@Composable
private fun FrameStep(label: String, enabled: Boolean, step: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { step(-1) }, enabled = enabled) { Icon(Icons.Default.ChevronLeft, "$label one frame back") }
        Text(label, style = MaterialTheme.typography.labelLarge)
        IconButton(onClick = { step(1) }, enabled = enabled) { Icon(Icons.Default.ChevronRight, "$label one frame on") }
    }
}

@Composable
private fun AdjustSlider(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(84.dp))
        Slider(value, onChange, valueRange = range, modifier = Modifier.weight(1f))
        Text("%+d".format((value / range.endInclusive * 100).toInt()), style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.width(40.dp))
    }
}

@Composable
private fun Section(icon: ImageVector, title: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Moves the exported temp file into the save folder, as a linked copy or over the source file. */
private fun saveResult(vm: MainViewModel, clip: Clip, out: File, p: EditParams, overwrite: Boolean, sourceMs: Long): String {
    val lib = vm.library
    val ctx = vm.getApplication<android.app.Application>()
    val folder = lib.folder() ?: error("Save folder not available")
    if (lib.prefs.storageJob != null) error("Clips are being moved. Try again when that is done.")
    // The size of the picture that was written: a cropped or turned copy isn't the shape of its original.
    val made = ClipExporter.pictureSize(ctx, Uri.fromFile(out))
    // What it is made from is noted before that may be replaced; an edit isn't lost for want of the note.
    val size = out.length()
    val recipe = runCatching {
        val (uri, q) = lib.localFile(clip) ?: error("no file")
        val name = clip.copyFile ?: q!!.fileName(clip.id)
        var bytes = 0L
        val md5 = app.redgrab.ElgigantenCloud.md5(ctx.contentResolver.openInputStream(uri)!!) { bytes = it }
        app.redgrab.EditRecipe.after(lib.recipeOf(name, bytes), clip.id, name, bytes, md5, p)
    }.onFailure { AppLog.w("What the edit was made from isn't noted: ${it.message}") }.getOrNull()
    try {
        if (overwrite) {
            val targetName = lib.replaceFile(clip, out)
            recipe?.let { lib.noteEdit(targetName, size, it) }
            // The file changed: new preview picture, and (for copies) new length/sound info.
            lib.fileUri(targetName)?.let { lib.makeThumb(clip.id, it) }
            // The small preview copy still shows the old content: it is dropped, and made again from the new file when next on screen.
            lib.dropPreview(clip.id)
            if (clip.isCopy) lib.updateCopy(clip.id) {
                it.copy(duration = p.lengthMs / 1000.0, hasAudio = it.hasAudio && !p.mute, note = p.describe(sourceMs),
                    width = made?.first ?: it.width, height = made?.second ?: it.height)
            }
            return "Overwrote $targetName (${p.describe(sourceMs)})"
        }
        val originalId = clip.copyOf ?: clip.id
        val (copyId, name) = lib.nextCopyName(originalId)
        val doc = folder.createFile("video/mp4", name) ?: error("Could not create $name")
        // A copy that could not be written whole is not left behind.
        try { ctx.contentResolver.openOutputStream(doc.uri, "wt")!!.use { o -> out.inputStream().use { it.copyTo(o) } } }
        catch (e: Exception) { runCatching { doc.delete() }; throw e }
        // The provider may append its own extension; record the real name.
        val realName = doc.name ?: name
        lib.makeThumb(copyId, doc.uri)
        lib.addCopy(EditCopy(copyId, originalId, realName, p.describe(sourceMs), System.currentTimeMillis(),
            p.lengthMs / 1000.0, hasAudio = clip.hasAudio && !p.mute, width = made?.first ?: 0, height = made?.second ?: 0))
        recipe?.let { lib.noteEdit(realName, size, it) }
        return "Saved edited copy $realName of $originalId (${p.describe(sourceMs)})"
    } finally {
        out.delete()
    }
}
