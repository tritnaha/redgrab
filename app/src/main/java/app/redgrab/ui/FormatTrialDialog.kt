package app.redgrab.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.BuildConfig
import app.redgrab.Format
import app.redgrab.FormatTrial

/** Settings → Library → "Compare formats": runs [FormatTrial] and lists what it measured. */
@Composable
fun FormatTrialDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val t by FormatTrial.state.collectAsStateWithLifecycle()
    val fresh = !t.running && t.lines.isEmpty() && t.message == null
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Compare formats") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (fresh) Text("Makes the start of your " + FormatTrial.CLIPS + " largest videos again in each format this phone can make, and measures size and picture. " +
                    "Takes a few minutes. Keep the app open. Replaces nothing.")
                if (t.running) {
                    LinearProgressIndicator(progress = { if (t.total > 0) t.done.toFloat() / t.total else 0f }, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
                    Text("" + t.done + " of " + t.total, style = MaterialTheme.typography.bodySmall)
                }
                t.samples.forEachIndexed { i, x ->
                    Text("Clip " + (i + 1) + " · " + x.width + "×" + x.height + " · " + x.format + " · " + Format.size(x.bytes),
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                    t.lines.filter { it.sample == i }.forEach { l ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 1.dp)) {
                            // What came out, not what was asked for: an encoder may not go as small as it is asked to.
                            Text(l.encoder.label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            Text(l.note ?: (Format.size(l.bytes) + " (" + (l.bytes * 100 / x.bytes.coerceAtLeast(1)) + "%) · " + "%.1f".format(l.db) + " dB · " + "%.0f".format(l.ms / 1000.0) + " s"),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (l.note == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (t.lines.isNotEmpty()) Text("dB: how close the picture stayed. Higher is closer.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))
                t.message?.let { Text(it, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            Row {
                if (!t.running && t.lines.isNotEmpty()) TextButton(onClick = {
                    val text = FormatTrial.report(t, BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")")
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("RedGrab formats", text))
                }) { Text("Copy") }
                if (t.running) TextButton(onClick = { FormatTrial.stop() }) { Text("Stop") }
                else TextButton(onClick = { FormatTrial.start(ctx) }) { Text(if (fresh) "Start" else "Again") }
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}
