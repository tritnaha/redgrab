package app.redgrab.ui

import app.redgrab.resumeUploads
import app.redgrab.pauseUploads
import app.redgrab.Keep
import app.redgrab.say
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SettingsBackupRestore
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.redgrab.BIG_BACKUP
import app.redgrab.Backup
import app.redgrab.BackupRecord
import app.redgrab.CloudLoginActivity
import app.redgrab.ElgigantenCloud
import app.redgrab.Format
import app.redgrab.MainViewModel
import app.redgrab.askDeleteBackup
import app.redgrab.askCloudPassword
import app.redgrab.askRestore
import app.redgrab.backUpAnyway
import app.redgrab.backupName
import app.redgrab.cancelDeleteBackup
import app.redgrab.cancelRestore
import app.redgrab.changeAutoLists
import app.redgrab.changeAutoBackupWifi
import app.redgrab.changeUploadEdits
import app.redgrab.clearBackupLeftovers
import app.redgrab.changeCloudAdd
import app.redgrab.cloudBackup
import app.redgrab.cloudClose
import app.redgrab.cloudNewFolder
import app.redgrab.cloudOpen
import app.redgrab.cloudRestore
import app.redgrab.cloudSignOut
import app.redgrab.cloudUseFolder
import app.redgrab.counted
import app.redgrab.deleteBackup
import app.redgrab.encryptPlain
import app.redgrab.makeBackup
import app.redgrab.measureCloudNeed
import app.redgrab.onResume
import app.redgrab.restore
import app.redgrab.shownBackup
import app.redgrab.stopBackup
import app.redgrab.whenItsYou

/** A row with one thing to do at its end. [words]: what else the search finds it by. [onOpen]: what a tap on the row does, [opens] as TalkBack says it. */
@Composable
internal fun ActionRow(icon: ImageVector, title: String, body: String, action: String?, words: String = "", enabled: Boolean = true, error: Boolean = false, onOpen: (() -> Unit)? = null, opens: String = "Details", other: String? = null, onOther: () -> Unit = {}, onClick: () -> Unit = {}) {
    if (!rowShown("$title $body $words")) return
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = if (onOpen != null) Modifier.clickable(onClickLabel = opens, onClick = onOpen) else Modifier,
        leadingContent = { Icon(icon, null, tint = if (error) MaterialTheme.colorScheme.error else androidx.compose.material3.LocalContentColor.current) },
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
        trailingContent = if (action == null && other == null) null else ({
            Row {
                if (other != null) TextButton(onClick = onOther, enabled = enabled) { Text(other) }
                if (action != null) TextButton(onClick = onClick, enabled = enabled) { Text(action) }
            }
        }),
    )
}

/** How one went, in three short lines: when and where, whether it is whole, and the counts. */
private fun said(r: BackupRecord) = "${Format.ago(r.at)} · ${r.place}\n${r.kind()}\n${r.result()}"

/** The Backup page of Settings: how the last one went, back up, restore, Elgiganten Cloud, automatic. Its questions come up wherever Settings is open. */
@Composable
fun BackupSettings(vm: MainViewModel) {
    val ctx = LocalContext.current
    // Which kind is noted before the file is picked.
    var withFiles by rememberSaveable { mutableStateOf(vm.lastBackup?.withFiles ?: false) }
    val pickBackup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri -> if (uri != null) vm.makeBackup(uri, withFiles) }
    val pickRestore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.askRestore(uri) }
    val pickDelete = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.askDeleteBackup(uri) }
    val signIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.onResume() }
    var asking by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf<BackupRecord?>(null) }
    var leaving by remember { mutableStateOf(false) }
    var trying by remember { mutableStateOf(false) }
    // An automatic one makes way for what you start.
    val idle = vm.backupStatus == null || vm.backupAuto
    val lib by vm.state.collectAsStateWithLifecycle()

    Section("Backup", SettingsGroup.Backup) {
        val last = vm.lastBackup
        if (vm.backupStatus != null) ActionRow(Icons.Default.Backup, "In progress", vm.backupStatus ?: "", if (vm.backupRuns) "Stop" else null, "backup restore pause resume",
            other = if (!vm.backupPausable) null else if (vm.backupPaused) "Resume" else "Pause", onOther = { if (vm.backupPaused) vm.resumeUploads() else vm.pauseUploads() }) { vm.stopBackup() }
        else if (vm.uploadsPaused && vm.cloudSignedIn) ActionRow(Icons.Default.PauseCircle, "Uploads", "Paused", "Resume", "backup pause resume") { vm.resumeUploads() }
        ActionRow(Icons.Default.History, "Last backup", last?.let { said(it) } ?: "None yet",
            if (last != null) "Details" else null, "when complete partial failed files", error = last?.outcome == BackupRecord.Outcome.Partial, onOpen = last?.let { { details = it } }) { details = last }
        vm.lastBackupFailed?.let { f -> ActionRow(Icons.Default.ErrorOutline, "Latest try", said(f), "Details", "backup failed", error = true, onOpen = { details = f }) { details = f } }
        ActionRow(Icons.Default.Backup, "Back up", "With files or links only.", "Start", "backup elgiganten cloud file save", enabled = idle) { vm.whenItsYou("Back up") { asking = true } }
        ActionRow(Icons.Default.SettingsBackupRestore, "Restore", "Adds what is missing.", "Choose", "backup elgiganten cloud file", enabled = idle) { if (vm.cloudSignedIn) choosing = true else pickRestore.launch(ZIPS) }
        vm.lastRestore?.let { r -> ActionRow(Icons.Default.History, "Last restore", said(r), "Details", "backup", error = r.outcome != BackupRecord.Outcome.Complete, onOpen = { details = r }) { details = r } }
        vm.backupLeftover?.let { if (idle) ActionRow(Icons.Default.Delete, "Unfinished backup", "${Format.size(it)} left on the phone.", "Clear", "leftover space") { vm.clearBackupLeftovers() } }
    }

    Section(ElgigantenCloud.NAME, SettingsGroup.Backup) {
        if (vm.cloudSignedIn) {
            ActionRow(Icons.Default.Cloud, "Account", "Signed in", "Sign out", "elgiganten jottacloud", enabled = idle) { if (lib.cloudOnly.isEmpty()) vm.cloudSignOut() else leaving = true }
            ActionRow(Icons.Default.Folder, "Save to", ElgigantenCloud.shown(vm.cloudFolder), "Change", "elgiganten cloud folder where", enabled = idle) {
                if (lib.cloudOnly.isEmpty() && lib.moving.keys.none(lib::has)) vm.cloudOpen(restore = false) else vm.say("Some clips are in your cloud only. Download them to the phone first.")
            }
            ActionRow(if (vm.cloudEncrypted) Icons.Default.Lock else Icons.Default.LockOpen, "Encryption", if (vm.cloudEncrypted) "On: files and their names." else "Off",
                if (vm.cloudEncrypted) "Check" else "Set password", "elgiganten cloud password encrypt private", enabled = idle) { vm.askCloudPassword() }
            if (vm.cloudEncrypted && vm.cloudPlain > 0) ActionRow(Icons.Default.LockOpen, "Not encrypted yet", "%,d files and lists".format(vm.cloudPlain) + if (vm.cloudEncrypting) " · being replaced, over Wi-Fi" else "",
                if (vm.cloudEncrypting) null else "Encrypt", "elgiganten cloud password", enabled = idle) { vm.encryptPlain() }
            SwitchRow(Icons.Default.ContentCut, "Upload edited files too", if (vm.uploadEdits) "As files, beside the original." else "Off: only their settings.", vm.uploadEdits, enabled = idle, onChange = vm::changeUploadEdits)
            if (vm.keep != Keep.Phone) ActionRow(Icons.Default.PlayCircle, "Play from the cloud", "Measures starts and jumps.", "Try", "elgiganten cloud stream speed", enabled = idle) { vm.whenItsYou("Play from the cloud") { trying = true } }
        } else ActionRow(Icons.Default.Cloud, "Account", "Not signed in", "Sign in", "elgiganten jottacloud") { signIn.launch(Intent(ctx, CloudLoginActivity::class.java)) }
    }

    Section("Automatic", SettingsGroup.Backup) {
        ModeRow(vm)
        // Whether clips are backed up is the mode's to say. Where they stay on the phone, the lists of them still can be.
        if (vm.keep == Keep.Cloud) SwitchRow(Icons.Default.Favorite, "Save new likes to my cloud", if (vm.cloudAdd) "And clips on RedGifs only." else "Off: only clips you save.", vm.cloudAdd, onChange = vm::changeCloudAdd)
        if (vm.keep == Keep.Phone && vm.cloudSignedIn) SwitchRow(Icons.Default.CloudUpload, "Back up collections and settings", if (vm.autoBackup) "Minutes after a change, without files." else "Off", vm.autoBackup, onChange = vm::changeAutoLists)
        if (vm.autoBackup && vm.cloudSignedIn) {
            if (lib.cloudHeld) ActionRow(Icons.Default.PauseCircle, "Paused", "Far fewer clips here than in the last backup.", "Carry on", "automatic backup held emptied", error = true) { vm.backUpAnyway() }
            if (vm.autoBackupFiles) lib.notInCloud?.first.let { n ->
                ActionRow(if (n == 0) Icons.Default.CloudDone else Icons.Default.CloudQueue, "Saved clips", when (n) {
                    null -> "Not looked at yet."
                    0 -> "All in the cloud" + (lib.notInCloud?.second?.takeIf { it > 0 }?.let { ", except %,d phone only".format(it) } ?: "") + "." + if (lib.keptOnline.isEmpty()) "" else " %,d more ${lib.onlineLabel.replaceFirstChar(Char::lowercase)}.".format(lib.keptOnline.size)
                    else -> (if (vm.cloudLate) "Not finished." else counted(n, "clip") + " not in the cloud yet.") + if (vm.backupAuto) "\n" + vm.backupStatus.orEmpty().lineSequence().first() else ""
                }, null, "automatic backup uploaded waiting elgiganten cloud")
            }
            SwitchRow(Icons.Default.Wifi, "Back up over Wi-Fi only", if (vm.autoBackupWifi) "Waits for Wi-Fi." else "Off: uses mobile data too.", vm.autoBackupWifi, onChange = vm::changeAutoBackupWifi)
        }
    }

    Section("Backup files", SettingsGroup.Backup, more = true) {
        ActionRow(Icons.Default.Delete, "Delete a backup file", "On this phone.", "Choose", enabled = idle) { pickDelete.launch(arrayOf("*/*")) }
    }

    if (asking) BackupDialog(vm, withFiles, { withFiles = it }, onCancel = { asking = false }) { cloud, wifi ->
        asking = false
        if (cloud) vm.cloudBackup(withFiles, wifi) else pickBackup.launch(backupName(withFiles))
    }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text("Sign out?") },
        text = { Text(counted(lib.inCloudOnly, "clip") + " can't be played until you sign in again.") },
        confirmButton = { TextButton(onClick = { leaving = false; vm.cloudSignOut() }) { Text("Sign out") } },
        dismissButton = { TextButton(onClick = { leaving = false }) { Text("Cancel") } },
    )
    if (choosing) AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text("Restore from") },
        text = {
            Column {
                PlaceRow(Icons.Default.Cloud, ElgigantenCloud.NAME, "Choose the folder and backup") { choosing = false; vm.cloudOpen(restore = true) }
                PlaceRow(Icons.AutoMirrored.Filled.InsertDriveFile, "File", "On this phone") { choosing = false; pickRestore.launch(ZIPS) }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
    )
    vm.cloudBrowse?.let { CloudDialog(vm, it) }
    vm.cloudLock?.let { CloudLockDialog(vm, it) }
    if (trying) CloudTrialDialog(vm.sfw) { trying = false }
    details?.let { RecordDialog(it) { details = null } }
    vm.restoreAsk?.let { ask -> RestoreDialog(ask, onRestore = vm::restore, onCancel = vm::cancelRestore) }
    if (vm.restartAsk) AlertDialog(
        onDismissRequest = { vm.restartAsk = false },
        title = { Text("Settings restored") },
        text = { Text("They take effect when the app restarts.") },
        confirmButton = { TextButton(onClick = { vm.restartAsk = false; restartApp(ctx) }) { Text("Restart") } },
        dismissButton = { TextButton(onClick = { vm.restartAsk = false }) { Text("Later") } },
    )
    vm.deleteAsk?.let { f ->
        AlertDialog(
            onDismissRequest = { vm.cancelDeleteBackup() },
            title = { Text("Delete backup file?") },
            text = { Text(listOfNotNull(f.name, Format.size(f.bytes), when (f.whole) { true -> "Complete"; false -> "Not complete"; null -> null }).joinToString("\n")) },
            confirmButton = { TextButton(onClick = { vm.deleteBackup() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { vm.cancelDeleteBackup() }) { Text("Cancel") } },
        )
    }
}

private val ZIPS = arrayOf("application/zip", "application/octet-stream")

@Composable
private fun PlaceRow(icon: ImageVector, title: String, body: String?, onClick: () -> Unit) = ListItem(
    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    modifier = Modifier.clickable(onClick = onClick),
    leadingContent = { Icon(icon, null) },
    headlineContent = { Text(title) },
    supportingContent = body?.let { { Text(it) } },
)

@Composable
private fun Choice(selected: Boolean, title: String, body: String, enabled: Boolean = true, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = null, enabled = enabled)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

/** What to back up and where to. Sending a lot is proposed for Wi-Fi only. */
@Composable
private fun BackupDialog(vm: MainViewModel, withFiles: Boolean, onFiles: (Boolean) -> Unit, onCancel: () -> Unit, onStart: (cloud: Boolean, wifi: Boolean) -> Unit) {
    var cloud by remember { mutableStateOf(vm.cloudSignedIn && vm.lastBackup?.cloud != false) }
    LaunchedEffect(Unit) { vm.measureCloudNeed() }
    val need = vm.cloudNeed
    // Wi-Fi only is proposed for a lot; your own choice stands.
    var chosen by remember { mutableStateOf<Boolean?>(null) }
    val wifi = chosen ?: (need == null || need >= BIG_BACKUP)
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Back up") },
        text = {
            Column {
                Choice(!withFiles, "Links only", "Clips, collections, history, settings, follows.") { onFiles(false) }
                Choice(withFiles, "With files", "Every saved file too.") { onFiles(true) }
                Text("To", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                Choice(cloud, ElgigantenCloud.NAME, if (vm.cloudSignedIn) ElgigantenCloud.shown(vm.cloudFolder) else "Not signed in", enabled = vm.cloudSignedIn) { cloud = true }
                Choice(!cloud, "File", "On this phone") { cloud = false }
                val away = vm.state.collectAsStateWithLifecycle().value.cloudFiles.size
                if (!cloud && withFiles && away > 0) Text(counted(away, "file") + " only in ${ElgigantenCloud.NAME}: not included.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                if (cloud && withFiles) Row(Modifier.fillMaxWidth().toggleable(value = wifi, role = Role.Switch, onValueChange = { chosen = it }).padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Wi-Fi only")
                        Text(when { need == null -> "Working out the size…"; need == 0L -> "Nothing new to send."; else -> "${Format.size(need)} to send." },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = wifi, onCheckedChange = null)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onStart(cloud, cloud && withFiles && wifi) }) { Text(if (cloud) "Back up" else "Save as") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

/** The cloud's folders: to choose where backups go, or a backup to restore. */
@Composable
private fun CloudDialog(vm: MainViewModel, at: MainViewModel.CloudBrowse) {
    var naming by remember(at.path) { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { vm.cloudClose() },
        title = { Text(if (at.restore) "Choose a backup" else "Save backups to") },
        text = {
            Column {
                Text(ElgigantenCloud.shown(at.path), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val name = naming
                val c = at.content
                if (name != null) OutlinedTextField(name, { naming = it }, singleLine = true, label = { Text("Folder name") }, modifier = Modifier.padding(top = 8.dp))
                else if (at.error != null) Text(at.error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp))
                else if (c == null) CircularProgressIndicator(Modifier.padding(16.dp))
                if (name == null) LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    if (at.path.isNotEmpty()) item { PlaceRow(Icons.AutoMirrored.Filled.ArrowBack, "Up", null) { vm.cloudOpen(at.restore, at.path.substringBeforeLast('/', "")) } }
                    if (c != null) {
                        items(c.folders) { f -> PlaceRow(Icons.Default.Folder, f, null) { vm.cloudOpen(at.restore, if (at.path.isEmpty()) f else "${at.path}/$f") } }
                        if (at.restore && c.locked) item { PlaceRow(Icons.Default.Lock, "Encrypted backups", if (vm.cloudEncrypted) "Another password: choose this folder under Save to first" else "Type the password") { if (!vm.cloudEncrypted) vm.askCloudPassword(at.path) } }
                        if (at.restore) items(c.backups) { b -> vm.shownBackup(b).let { (title, more) -> PlaceRow(Icons.Default.Backup, title, more) { vm.cloudRestore(b) } } }
                        else {
                            if (c.backups.isNotEmpty()) item { Text("%,d backups here".format(c.backups.size), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp)) }
                            item { PlaceRow(Icons.Default.CreateNewFolder, "New folder", null) { naming = "" } }
                        }
                        if (at.restore && c.backups.isEmpty() && !c.locked) item { Text("No backups here.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(16.dp)) }
                    }
                }
            }
        },
        confirmButton = {
            val name = naming
            if (name != null) TextButton(onClick = { naming = null; vm.cloudNewFolder(name.trim()) }, enabled = name.isNotBlank()) { Text("Create") }
            else if (!at.restore) TextButton(onClick = { vm.cloudUseFolder() }, enabled = at.path.isNotEmpty() && at.content != null) { Text("Use this folder") }
        },
        dismissButton = { TextButton(onClick = { if (naming != null) naming = null else vm.cloudClose() }) { Text("Cancel") } },
    )
}

/** How a backup or restore went, with the files that failed. */
@Composable
private fun RecordDialog(r: BackupRecord, onClose: () -> Unit) {
    val at = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(r.at))
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (r.restore) "Restore" else "Backup") },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item {
                    Text(listOfNotNull(
                        at + if (r.auto) " · automatic" else "",
                        r.place + if (r.cloud) " · " + ElgigantenCloud.shown(r.folder) else "",
                        r.kind(),
                        r.error,
                        if (r.outcome != BackupRecord.Outcome.Failed) counted(r.clips, "clip") + if (r.restore) " added" else "" else null,
                        if (r.files > 0) "%,d of %,d files".format(r.done, r.files) + if (r.restore) " in place" else " in the backup" else null,
                        if (r.sent > 0) "%s %s".format(counted(r.sent, "file"), if (r.restore) "put back" else if (r.cloud) "sent" else "written") + (if (r.bytes > 0) " (${Format.size(r.bytes)})" else "") else null,
                        // Nothing to compare with is said, not passed over.
                        if (r.files > 0 && !r.restore) (if (r.checked > 0) "%,d of %,d checksums match".format(r.checked, r.files) else "Compared by size only") else null,
                        if (r.restore && r.sent > 0) "%,d of %,d checksums match".format(r.checked, r.sent) else null,
                    ).joinToString("\n"))
                }
                if (r.failedCount > 0) item {
                    Text("%,d failed".format(r.failedCount), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                }
                items(r.failed) { f ->
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text(f.path, style = MaterialTheme.typography.bodyMedium)
                        Text(f.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (r.failedCount > r.failed.size) item { Text("and %,d more".format(r.failedCount - r.failed.size)) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

/** What to take from a backup: each part, all ticked. */
@Composable
private fun RestoreDialog(ask: MainViewModel.RestoreAsk, onRestore: (Set<Backup.Part>) -> Unit, onCancel: () -> Unit) {
    var parts by remember(ask) { mutableStateOf(Backup.Part.entries.toSet()) }
    val made = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date(ask.made))
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Restore backup?") },
        text = {
            Column {
                Text("%,d clips · %s · %s".format(ask.clips, made, if (ask.withFiles) "with files" else "links only"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                // In the cloud: whether the files it names are still there.
                if (ask.files > 0) Text(listOfNotNull("%,d files".format(ask.files), if (ask.missing > 0) "%,d no longer there".format(ask.missing) else "all there",
                    if (ask.newer > 0) "%,d changed since".format(ask.newer) else null).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium, color = if (ask.missing > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Backup.Part.entries.forEach { p ->
                    Row(Modifier.fillMaxWidth().toggleable(value = p in parts, onValueChange = { on -> parts = if (on) parts + p else parts - p }).padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = p in parts, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Text(p.label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onRestore(parts) }, enabled = parts.isNotEmpty()) { Text("Restore") } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}
