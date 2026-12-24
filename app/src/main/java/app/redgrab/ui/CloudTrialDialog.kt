package app.redgrab.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import app.redgrab.BuildConfig
import app.redgrab.CloudTrial
import app.redgrab.Format
import app.redgrab.counted

/** Settings → Backup → "Play from the cloud": runs [CloudTrial], shows what it plays and lists what it measured. [sfw]: the picture is blurred. */
@Composable
fun CloudTrialDialog(sfw: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val t by CloudTrial.state.collectAsStateWithLifecycle()
    val player by CloudTrial.player.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { CloudTrial.look(ctx) }
    DisposableEffect(Unit) { onDispose { CloudTrial.stop() } }
    // Out of sight there is nothing to draw on, and so nothing to measure.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { CloudTrial.stop() }
    AlertDialog(
        onDismissRequest = { if (!t.running) onClose() },
        title = { Text("Play from the cloud") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                if (t.looking) { Text("Looking in the backup folder"); LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp)) }
                else if (!t.running && t.lines.isEmpty() && t.files.isNotEmpty()) {
                    Text("Plays ${counted(t.files.size, "backed-up clip")} without sound and measures start and jumps. Changes nothing.")
                    Text("Up to ${Format.size(t.files.sumOf { it.bytes })} over ${if (t.wifi) "Wi-Fi" else "mobile data"}.", color = quiet, modifier = Modifier.padding(top = 8.dp))
                }
                if (t.running) {
                    LinearProgressIndicator(progress = { t.lines.size.toFloat() / t.files.size.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
                    player?.let { key(it) { Picture(it, sfw) } }
                }
                t.lines.forEachIndexed { i, l ->
                    Text("Clip ${i + 1} · ${Format.size(l.bytes)}", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
                    Text(CloudTrial.said(l), style = MaterialTheme.typography.bodySmall, color = if (l.note != null) MaterialTheme.colorScheme.error else quiet)
                }
                if (!t.running && t.lines.isNotEmpty()) Text("Used ${Format.size(t.fetched)}.", style = MaterialTheme.typography.bodySmall, color = quiet, modifier = Modifier.padding(top = 10.dp))
                t.message?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            Row {
                if (!t.running && t.lines.isNotEmpty()) TextButton(onClick = {
                    val text = CloudTrial.report(t, BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")")
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("RedGrab cloud", text))
                }) { Text("Copy") }
                if (t.running) TextButton(onClick = { CloudTrial.stop() }) { Text("Stop") }
                else if (!t.looking && t.files.isNotEmpty()) TextButton(onClick = { CloudTrial.start(ctx) }) { Text(if (t.lines.isEmpty()) "Start" else "Again") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

/** What [player] shows, whole, in a box that keeps its size from clip to clip. */
@Composable
private fun Picture(player: ExoPlayer, sfw: Boolean) {
    var shape by remember { mutableStateOf(1f) }
    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onVideoSizeChanged(v: VideoSize) { if (v.width > 0 && v.height > 0) shape = v.width * v.pixelWidthHeightRatio / v.height }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    Box(Modifier.fillMaxWidth().height(240.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { c -> TextureView(c).also { it.keepScreenOn = true; player.setVideoTextureView(it) } },
            modifier = Modifier.aspectRatio(shape, matchHeightConstraintsFirst = shape < 1.2f).then(if (sfw) Modifier.blur(28.dp) else Modifier),
        )
    }
}
