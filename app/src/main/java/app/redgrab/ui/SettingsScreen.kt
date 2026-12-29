package app.redgrab.ui

import app.redgrab.counted
import app.redgrab.keepAllHere
import app.redgrab.askAllToCloud
import app.redgrab.Keep
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.PhoneAndroid
import app.redgrab.*
import androidx.compose.material.icons.filled.Visibility
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.IconButton
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Tune
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material3.Slider
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.redgrab.BuildConfig
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.material.icons.filled.Compress
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Cached
import app.redgrab.AppLock
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.foundation.horizontalScroll
import app.redgrab.Format
import app.redgrab.PreviewMaker
import app.redgrab.MainViewModel
import app.redgrab.RedditLoginActivity
import app.redgrab.Updater

/** "Hide the buttons after": ms, 0 for never. */
internal val HIDE_AFTER = listOf(1_500 to "1.5 s", 2_500 to "2.5 s", 5_000 to "5 s", 0 to "Never")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: MainViewModel, onSignIn: () -> Unit, onOpenLog: () -> Unit, logHasErrors: Boolean, /** The Saved tab is to be shown: what it lists was picked here. */ onSaved: () -> Unit = {}) {
    val s by vm.state.collectAsStateWithLifecycle()
    var newFolder by remember { mutableStateOf<String?>(null) }
    /** The text typed into "Report a problem" while that dialog is open, else null. */
    var reporting by remember { mutableStateOf<String?>(null) }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.setFolder(uri)
    }
    val pickExport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.exportAll(uri) }
    val pickBringIn = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.moveIntoApp(uri) }
    val pickMoveOut = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> if (uri != null) vm.moveOutOfApp(uri) }
    val pickImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.importFolder(uri)
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val redditSignIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.onResume() }
    val sexSignIn = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r -> if (r.resultCode == android.app.Activity.RESULT_OK) vm.sexAccountCheck() }

    // A short list of groups, each a page of its own, with the switches used most above it and a search over
    // every row: no long page to scroll through.
    val page = vm.settingsPage
    val query = vm.settingsQuery
    val words = remember(query) { query.lowercase().split(' ').filter { it.isNotBlank() } }
    val searching = words.isNotEmpty()
    // The rarely used sections of a group stay folded behind "More" until asked for.
    var moreOpen by rememberSaveable(page) { mutableStateOf(false) }
    // Back: out of a search, then out of a group, then (see MainActivity) to the tab before.
    BackHandler(searching || page != null) { if (searching) vm.settingsQuery = "" else vm.settingsPage = null }
    val shows: (SettingsGroup, Boolean) -> Boolean = { g, more -> searching || (g == page && (!more || moreOpen)) }
    val rowFilter: ((String) -> Boolean)? = if (!searching) null else { text -> text.lowercase().let { t -> words.all { it in t } } }
    // How many rows the search has on screen, for saying when it finds nothing.
    val found = remember(query) { Shown() }
    var settled by remember(query) { mutableStateOf(false) }
    LaunchedEffect(query) { kotlinx.coroutines.delay(250); settled = true }
    val confirmIdentity = LocalConfirmIdentity.current
    // Each group, the list of groups and the search results keep their own place, also while the battery page is open.
    val scroll = androidx.compose.runtime.key(page, searching) { rememberScrollState() }
    var battery by rememberSaveable(page, searching) { mutableStateOf(false) }
    if (battery) { BatteryScreen(vm) { battery = false }; return }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
        TopAppBar(expandedHeight = TopBarHeight,
            title = { Text(if (searching) "Settings" else page?.title ?: "Settings") },
            navigationIcon = { if (page != null && !searching) IconButton(onClick = { vm.settingsPage = null }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to Settings") } })
    }) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp),
        ) {
            // Takes the focus a screen is given when it opens without a touch, so the search field (and the keyboard) doesn't.
            Box(Modifier.focusable())
            if (page == null || searching) BarSearchField(query, { vm.settingsQuery = it }, "Search settings", leadingIcon = true,
                onClose = if (searching) ({ vm.settingsQuery = "" }) else null)
            if (page == null && !searching) {
                // What gets changed most, one tap away. Three forms of it (Settings → Browsing → Appearance): the full list,
                // a shorter one that leaves the updates to "About", and tiles.
                val front = vm.settingsFront
                Spacer(Modifier.height(12.dp))
                // Where clips are kept, always in sight.
                GroupCard { ModeRow(vm) }
                val sfw: (Boolean) -> Unit = { on -> if (on) vm.changeSfw(true) else confirmIdentity("Turn off SFW mode") { ok -> if (ok) vm.changeSfw(false) } }
                Spacer(Modifier.height(12.dp))
                if (front == 2) {
                    var askData by remember { mutableStateOf(false) }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            QuickTile(Icons.Default.VisibilityOff, "SFW mode", vm.sfw, Modifier.weight(1f)) { sfw(!vm.sfw) }
                            QuickTile(Icons.AutoMirrored.Filled.VolumeOff, "Start muted", vm.startMuted, Modifier.weight(1f)) { vm.changePlayMuted(!vm.startMuted) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            QuickTile(Icons.Default.Wifi, "Mobile data", vm.mobileData, Modifier.weight(1f)) { if (vm.mobileData) vm.changeMobileData(false) else askData = true }
                            QuickTile(Icons.Default.Sync, "Auto-update", vm.autoUpdate, Modifier.weight(1f)) { vm.changeAutoUpdate(!vm.autoUpdate) }
                        }
                    }
                    if (askData) MobileDataQuestion({ askData = false }) { askData = false; vm.changeMobileData(true) }
                } else GroupCard {
                    Column {
                        if (front == 0) {
                            UpdateRow(vm, compact = true)
                            QuickSwitch(Icons.Default.Sync, "Update automatically", vm.autoUpdate, vm::changeAutoUpdate)
                        }
                        QuickSwitch(Icons.Default.VisibilityOff, "SFW mode", vm.sfw, sfw)
                        if (front == 0) MobileDataRow(vm, compact = true)
                        QuickSwitch(Icons.AutoMirrored.Filled.VolumeOff, "Start clips muted", vm.startMuted, vm::changePlayMuted)
                        if (front != 0) MobileDataRow(vm, compact = true)
                    }
                }
                Spacer(Modifier.height(12.dp))
                GroupCard {
                    Column {
                        val update by Updater.state.collectAsStateWithLifecycle()
                        SettingsGroup.entries.forEach { g ->
                            // The shorter forms say what is in a group under its name and how it stands at the end of the row.
                            val state = if (front == 0) "" else g.state(vm, update)
                            val waiting = g == SettingsGroup.About && (update is Updater.State.Available || update is Updater.State.Ready)
                            ListItem(
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                modifier = Modifier.clickable(onClickLabel = "Open") { vm.settingsPage = g },
                                leadingContent = { Icon(g.icon, null) },
                                headlineContent = { Text(g.title) },
                                supportingContent = { Text(if (front == 0) g.summary(vm) else g.contents(vm), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                                trailingContent = {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (state.isNotEmpty()) Text(state, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                            color = if (waiting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.widthIn(max = 132.dp).padding(end = 6.dp))
                                        if (g == SettingsGroup.About && logHasErrors) Box(Modifier.size(10.dp).background(MaterialTheme.colorScheme.error, androidx.compose.foundation.shape.CircleShape))
                                        else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                                    }
                                },
                            )
                        }
                    }
                }
            }
            if (searching && settled && found.n == 0) Text("Nothing found.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp))
            androidx.compose.runtime.CompositionLocalProvider(LocalSettingsShows provides shows, LocalRowFilter provides rowFilter, LocalFound provides found) {
            Section("Account", SettingsGroup.Accounts, find = "redgifs account sign in sign out renew session") {
                Row_(Icons.Default.AccountCircle, if (vm.signedIn) "Signed in to RedGifs" else "Not signed in",
                    if (vm.signedIn) vm.sessionText + ". Renewed by itself in the background."
                    else "Needed to read your likes and collections.")
                Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onSignIn) { Text(if (vm.signedIn) "Renew session" else "Sign in") }
                    if (vm.signedIn) OutlinedButton(onClick = vm::signOut) { Text("Sign out") }
                }
            }

            Section("Reddit", SettingsGroup.Accounts, find = "reddit account client id sign in sign out") {
                // The ID of the "installed app" you create at reddit.com/prefs/apps; FikFap and sex.com need nothing.
                var id by remember(vm.redditClientId) { mutableStateOf(vm.redditClientId) }
                OutlinedTextField(id, { id = it.trim() }, singleLine = true, label = { Text("Client ID") },
                    supportingText = { Text("reddit.com/prefs/apps → installed app, redirect URI redgrab://reddit") },
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp))
                Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    when {
                        id != vm.redditClientId -> Button(onClick = { vm.changeRedditClientId(id) }) { Text("Save") }
                        vm.redditUser != null -> OutlinedButton(onClick = vm::redditSignOut) { Text("Sign out") }
                        else -> Button(enabled = id.isNotBlank(),
                            onClick = { redditSignIn.launch(android.content.Intent(ctx, RedditLoginActivity::class.java)) }) { Text("Sign in") }
                    }
                    Text(when (val u = vm.redditUser) { null -> "Not signed in"; "" -> "Signed in"; else -> "u/$u" },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            Section("sex.com", SettingsGroup.Accounts, find = "sex.com account sign in favorites playlists check lists") {
                // Browsing sex.com needs no account. Signing in is for your Favorites and Playlists there, which are being built.
                Row_(Icons.Default.AccountCircle, if (vm.sexSignedIn) "Signed in to sex.com" else "Not signed in",
                    "For your Favorites and Playlists. Not through Google.")
                Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!vm.sexSignedIn) Button(onClick = { sexSignIn.launch(android.content.Intent(ctx, app.redgrab.SexLoginActivity::class.java)) }) { Text("Sign in") }
                    else {
                        Button(enabled = !vm.sexChecking, onClick = vm::sexAccountCheck) { Text(if (vm.sexChecking) "Checking…" else "Check lists") }
                        OutlinedButton(onClick = vm::sexSignOut) { Text("Sign out") }
                    }
                }
            }

            Section("Online filter", SettingsGroup.Browsing) {
                // The same filter as the button on the Online tab.
                var showPrefs by remember { mutableStateOf(false) }
                if (showPrefs) ContentPrefsDialog(vm) { showPrefs = false }
                Find("show filter what to show straight gay lesbian trans content") {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text("Show") },
                    supportingContent = { Text(app.redgrab.ContentPrefs.summary(vm.contentPrefs)) },
                    leadingContent = { Icon(Icons.Default.Tune, null) },
                    modifier = Modifier.clickable { showPrefs = true },
                )
                }
                HidingRows(vm)
                SwitchRow(Icons.Default.AutoAwesome, "Suggestions where a list ends",
                    "RedGifs. By the list's tags and what you save.",
                    vm.endSuggestions, onChange = vm::changeEndSuggestions)
            }

            Section(if (vm.privateStorage) "Storage" else "Save folder", SettingsGroup.Library, find = "storage save folder inside the app visible folder export all bring in import a folder hide from gallery new subfolder") {
                var confirmMove by remember { mutableStateOf(false) }
                if (confirmMove) AlertDialog(
                    onDismissRequest = { confirmMove = false },
                    title = { Text("Keep clips inside the app?") },
                    text = { Text("Everything in the save folder is moved into RedGrab. No gallery or file browser can see it there. Export gives you plain files again. Uninstalling removes the clips unless you choose to keep the app's data.") },
                    confirmButton = { TextButton(onClick = { confirmMove = false; vm.moveIntoApp() }) { Text("Move all") } },
                    dismissButton = { TextButton(onClick = { confirmMove = false }) { Text("Cancel") } },
                )
                var confirmExport by remember { mutableStateOf(false) }
                if (confirmExport) AlertDialog(
                    onDismissRequest = { confirmExport = false },
                    title = { Text("Export all clips?") },
                    text = { Text("Plain copies are written to the folder you pick, in folders by site and collection. File browsers and other apps can open them there. The clips in RedGrab stay.") },
                    confirmButton = { TextButton(onClick = { confirmExport = false; pickExport.launch(null) }) { Text("Pick folder") } },
                    dismissButton = { TextButton(onClick = { confirmExport = false }) { Text("Cancel") } },
                )
                if (vm.privateStorage) {
                    Row_(Icons.Default.Lock, "Inside the app", vm.storageStatus
                        ?: ("Only RedGrab sees them. Uninstalling removes them: export first." +
                            (vm.lastExport?.let { "\nPlain copies exported: $it" } ?: "")))
                    Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { vm.whenItsYou("Export all") { confirmExport = true } }, enabled = vm.storageStatus == null) { Text("Export all") }
                        // A folder of RedGrab clips from before (an earlier install, another phone) is taken in as it is.
                        OutlinedButton(onClick = { pickBringIn.launch(null) }, enabled = vm.storageStatus == null) { Text("Bring in a folder") }
                    }
                    var confirmOut by remember { mutableStateOf(false) }
                    if (confirmOut) AlertDialog(
                        onDismissRequest = { confirmOut = false },
                        title = { Text("Use a visible folder?") },
                        text = { Text("Every clip is moved out to the folder you pick. File browsers and other apps can see them there.") },
                        confirmButton = { TextButton(onClick = { confirmOut = false; pickMoveOut.launch(null) }) { Text("Pick folder") } },
                        dismissButton = { TextButton(onClick = { confirmOut = false }) { Text("Cancel") } },
                    )
                    Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                        TextButton(onClick = { vm.whenItsYou("Use a visible folder") { confirmOut = true } }, enabled = vm.storageStatus == null) { Text("Use a visible folder") }
                    }
                } else {
                Row_(Icons.Default.Folder, vm.folderLabel ?: "No folder chosen",
                    vm.storageStatus ?: "Other apps and file browsers can see this folder.")
                Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { confirmMove = true }, enabled = vm.storageStatus == null) { Text("Keep inside the app") }
                    OutlinedButton(onClick = { vm.whenItsYou("Export all") { confirmExport = true } }, enabled = vm.storageStatus == null && vm.hasFolder) { Text("Export all") }
                }
                Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickFolder.launch(null) }) { Text("Choose folder") }
                    if (vm.hasFolder) OutlinedButton(onClick = { newFolder = "" }) {
                        Icon(Icons.Default.CreateNewFolder, null); Spacer(Modifier.width(6.dp)); Text("New subfolder")
                    }
                }
                SwitchRow(Icons.Default.VisibilityOff, "Hide from Gallery",
                    "Keeps clips out of Gallery and other apps.",
                    vm.hiddenFromGallery, enabled = vm.hasFolder,
                    onChange = { on -> if (on) vm.changeHiddenFromGallery(true) else vm.whenItsYou("Show in Gallery") { vm.changeHiddenFromGallery(false) } })
                }
                if (vm.hasFolder) {
                    Row_(Icons.Default.Folder, "Import a folder",
                        vm.importStatus ?: "Moves another folder's clips into RedGrab, as a collection.")
                    Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                        OutlinedButton(onClick = { pickImport.launch(null) }, enabled = vm.importStatus == null) {
                            Text(if (vm.importStatus == null) "Choose folder to import" else "Importing")
                        }
                    }
                }
            }

            // (Both work on files that are here: with everything in the cloud only there is nothing for them.)
            val files = vm.keep != Keep.Cloud || s.saved.isNotEmpty()
            Section("Space", SettingsGroup.Library, find = "library size space saved clips removed online deleted gone imported only on this phone and in the cloud too not download check online only cache cloud only free up remove from phone keep online in on my cloud redgifs their sites" +
                (if (vm.keep != Keep.Phone) " sync compare upload" else "") + if (files) " compare formats make smaller" else "") {
                PlaceRows(vm, s, onSaved)
                // Asks each saved clip's site whether it still has the clip. One that is gone exists only here.
                val asking by app.redgrab.StillOnline.progress.collectAsStateWithLifecycle()
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(Icons.Default.CloudDone, null) },
                    modifier = if (s.imported + s.removed == 0) Modifier else Modifier.clickable(onClickLabel = "Show clips") { vm.listOnly(Filter.Saved, reach = app.redgrab.Reach.Here); onSaved() },
                    headlineContent = { Text("Removed online") },
                    supportingContent = {
                        Text(if (asking.running) "Checked %,d of %,d".format(asking.done, asking.total)
                        else listOfNotNull("%,d checked".format(s.online.size), "%,d imported".format(s.imported).takeIf { s.imported > 0 }, "%,d removed".format(s.removed), asking.message).joinToString(" · "))
                    },
                    trailingContent = {
                        if (asking.running) TextButton(onClick = { app.redgrab.StillOnline.stop() }) { Text("Stop") }
                        else TextButton(onClick = { app.redgrab.StillOnline.start(ctx) }) { Text("Check") }
                    },
                )
                // Clips kept online only, and the saved ones that could be: their files leave the phone, each after RedGifs has said it still has the clip.
                val offloading by app.redgrab.KeepOnline.progress.collectAsStateWithLifecycle()
                // (Not where they are kept in the cloud only: there what is on RedGifs only goes to the cloud by itself.)
                val toCloud = vm.keep == Keep.Cloud && vm.cloudAdd
                // (Nor where they are backed up: the rows above clear the phone, and the clips stay yours.)
                val could = remember(s.clips, s.qualities, s.online, s.failures, s.stays, vm.keep) { if (vm.keep != Keep.Phone) emptyList() else s.originals.filter(s::canOffload) }
                val standing by remember { vm.download.map { it.paused || (it.problem && it.left > 0) }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
                val going = remember(s, toCloud, standing, vm.uploadsPaused, vm.backupPaused, vm.cloudPlain, vm.signedIn, vm.sessionState, vm.verifyNeeded, vm.mobileData, vm.autoBackupWifi) { if (toCloud) app.redgrab.CloudFill.said(s, vm.clipsHeld()) else "" }
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(Icons.Default.Cloud, null) },
                    modifier = if (s.keptOnline.isEmpty()) Modifier else Modifier.clickable(onClickLabel = "Show clips") { vm.listOnly(Filter.Online); onSaved() },
                    headlineContent = { Text(s.onlineLabel) },
                    supportingContent = {
                        Text(if (toCloud) going else counted(s.keptOnline.size, "clip"))
                    },
                )
                if (offloading.running || could.isNotEmpty()) ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(Icons.Default.PhoneAndroid, null) },
                    headlineContent = { Text("On this phone and RedGifs") },
                    supportingContent = {
                        Text(if (offloading.running) "Removing from phone: %,d of %,d".format(offloading.done, offloading.total)
                        else counted(could.size, "clip") + could.sumOf { s.sizes[it.id] ?: 0L }.let { if (it > 0) " · ${Format.size(it)}" else "" })
                    },
                    trailingContent = {
                        if (offloading.running) TextButton(onClick = { app.redgrab.KeepOnline.stop() }) { Text("Stop") }
                        else TextButton(onClick = { vm.offloadAll() }) { Text("Remove") }
                    },
                )
                // What was played from the sites, kept for replays: online-only clips are watched from it.
                var used by remember { mutableStateOf(-1L) }
                LaunchedEffect(vm.streamCacheMb) { used = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ctx.streamCache.bytes } }
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(Icons.Default.Cached, null) },
                    headlineContent = { Text("Online cache") },
                    supportingContent = { Text(if (used < 0) "" else "${Format.size(used)} used") },
                    trailingContent = { TextButton(enabled = used > 0, onClick = { vm.clearStreamCache { used = 0 } }) { Text("Clear") } },
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
                    val options = app.redgrab.StreamCache.SIZES_MB
                    options.forEachIndexed { i, mb ->
                        SegmentedButton(vm.streamCacheMb == mb, { vm.changeStreamCache(mb) }, SegmentedButtonDefaults.itemShape(i, options.size)) {
                            Text(if (mb < 1024) "$mb MB" else "${mb / 1024} GB")
                        }
                    }
                }
                // Which format keeps the most picture for its size on this phone: measured, nothing replaced.
                var formats by remember { mutableStateOf(false) }
                if (formats) FormatTrialDialog { formats = false }
                if (files) ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(Icons.Default.Compress, null) },
                    headlineContent = { Text("Compare formats") },
                    supportingContent = { Text("Size and picture per format, on this phone.") },
                    modifier = Modifier.clickable { formats = true },
                )
                // Every saved video: what each level would free, then one by one, each shown against its original.
                if (files) ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(Icons.Default.Compress, null) },
                    headlineContent = { Text("Make clips smaller") },
                    supportingContent = { Text("All saved videos. Shows what it frees first.") },
                    modifier = Modifier.clickable { vm.makeSmaller() },
                )
            }

            Section("Appearance", SettingsGroup.Browsing, find = "theme appearance colours dark light layout settings page") {
                Text("Theme", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                // Two theme cards per row.
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AppThemes.all.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            row.forEach { t ->
                                ThemePreviewSwatch(t, selected = AppThemes.byId(vm.themeId).id == t.id, onClick = { vm.changeTheme(t.id) },
                                    modifier = Modifier.weight(1f))
                            }
                            if (row.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }
                // Where the lists keep their controls and search. Each part on its own: "View", in a list's menu.
                // A theme with a top of its own keeps its own places for them.
                val ownTop = look.head != Head.Classic
                Text(if (ownTop) "Layout: set by the theme" else "Layout", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    val layout = app.redgrab.ListLayout.of(vm.controls, vm.searchAt)
                    app.redgrab.ListLayout.entries.forEachIndexed { i, l ->
                        SegmentedButton(layout == l && !ownTop, { vm.changeLayout(l) }, SegmentedButtonDefaults.itemShape(i, app.redgrab.ListLayout.entries.size), enabled = !ownTop) { Text(l.label) }
                    }
                }
                // The first page of Settings itself.
                Text("Settings page", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    listOf("Full", "Short", "Tiles").forEachIndexed { i, name ->
                        SegmentedButton(vm.settingsFront == i, { vm.changeSettingsFront(i) }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(name) }
                    }
                }
            }

            Section("Navigation", SettingsGroup.Browsing) {
                SwitchRow(Icons.Default.History, "Back goes to the previous tab",
                    "Off: Back leaves the app from any tab.", vm.backToTabs, onChange = vm::changeBackToTabs)
                // Which site the online view opens on; "last site" keeps the one used last.
                Find("open on saved online site last site start") {
                    Text("Open on", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val options = listOf("saved" to "Saved", "online" to "Online (last site)") + app.redgrab.OnlineSource.entries.map { "online:${it.name}" to it.label }
                        options.forEach { (value, label) -> androidx.compose.material3.FilterChip(vm.startView == value, { vm.changeStartView(value) }, { Text(label) }) }
                    }
                }
            }

            BackupSettings(vm)

            Section("Privacy", SettingsGroup.Privacy) {
                val canLock = remember { AppLock.available(ctx) }
                val confirm = LocalConfirmIdentity.current
                SwitchRow(Icons.Default.Lock, "App lock",
                    if (canLock) "Uses the phone's own unlock." else "Needs a screen lock on the phone.",
                    vm.appLock, enabled = canLock || vm.appLock,
                    // Switching it on or off asks you to unlock first, which also shows the prompt works on this phone.
                    onChange = { on -> confirm(if (on) "Turn on app lock" else "Turn off app lock") { ok -> if (ok) vm.changeAppLock(on) } })
                if (vm.appLock) Find("lock after app lock") {
                    Text("Lock after", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        listOf(0 to "At once", 60 to "1 min", 300 to "5 min", 900 to "15 min").forEachIndexed { i, (sec, label) ->
                            SegmentedButton(vm.appLockAfterSec == sec, { vm.changeAppLockAfter(sec) }, SegmentedButtonDefaults.itemShape(i, 4)) { Text(label) }
                        }
                    }
                }
                val confirmSfwOff = LocalConfirmIdentity.current
                SwitchRow(Icons.Default.VisibilityOff, "SFW mode",
                    "Blurs previews, blocks playback, mutes.",
                    vm.sfw, onChange = { on -> if (on) vm.changeSfw(true) else confirmSfwOff("Turn off SFW mode") { ok -> if (ok) vm.changeSfw(false) } })
                SwitchRow(Icons.Default.Notifications, "Notify when done",
                    "Never names a site or a clip.",
                    vm.notifyDone, onChange = vm::changeNotifyDone)
                SwitchRow(Icons.Default.Shield, "Start in SFW mode",
                    "After five minutes away.", vm.sfwOnStart, onChange = vm::changeSfwOnStart)
                SwitchRow(Icons.AutoMirrored.Filled.VolumeDown, "Speaker volume guard",
                    "Caps the phone's own speaker.",
                    vm.volumeGuard, onChange = vm::changeVolumeGuard)
                SwitchRow(Icons.Default.BlurOn, "Quick blurred copies (trial)",
                    "Blur preview without encoding the clip again.",
                    vm.quickBlur, onChange = vm::changeQuickBlur)
                if (vm.volumeGuard) Find("speaker volume guard limit") {
                    // The value is said beside the slider, not in a sentence above it.
                    Row(Modifier.padding(start = 16.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Slider(vm.volumeLimit.toFloat(), { vm.changeVolumeLimit(it.toInt()) }, valueRange = 10f..80f, steps = 6,
                            modifier = Modifier.weight(1f).semantics { contentDescription = "Speaker volume limit" })
                        Spacer(Modifier.width(12.dp))
                        Text("${vm.volumeLimit}%", style = MaterialTheme.typography.labelLarge, modifier = Modifier.widthIn(min = 36.dp))
                    }
                }
                Find("seen clips and statistics remembered on this phone only forget") {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = { Icon(Icons.Default.Visibility, null) },
                        headlineContent = { Text("Seen clips and statistics") },
                        supportingContent = { Text("%,d remembered, on this phone only.".format(vm.seenCount)) },
                        trailingContent = { TextButton(onClick = { vm.forgetSeen() }, enabled = vm.seenCount > 0) { Text("Forget") } },
                    )
                }
                // How long what was opened and searched for online is remembered; "Off" keeps nothing from then on.
                Find("keep search history searches remember last clear purge off 1 day 7 days 30 days always") {
                    Text("Keep search history", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        app.redgrab.HistoryKeep.STEPS.forEach { (days, label) ->
                            androidx.compose.material3.FilterChip(vm.historyDays == days, { vm.changeHistoryDays(days) }, { Text(label) })
                        }
                    }
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = { Icon(Icons.Default.History, null) },
                        headlineContent = { Text("Search history") },
                        supportingContent = { Text("%,d remembered, on this phone only.".format(vm.history.size)) },
                        trailingContent = { TextButton(onClick = { vm.clearHistory() }, enabled = vm.history.isNotEmpty() || vm.recents.isNotEmpty()) { Text("Clear") } },
                    )
                }
            }

            Section("Downloads", SettingsGroup.Library) {
                Row_(Icons.Default.HighQuality, "HD first",
                    "SD only when a clip has no HD, or when you pick it.")
                Find("save from online just save to last used always ask collection") {
                Text("Save from Online", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(app.redgrab.SaveMode.JUST to "Just save", app.redgrab.SaveMode.LAST to "To last used", app.redgrab.SaveMode.ASK to "Always ask")
                        .forEach { (value, label) -> androidx.compose.material3.FilterChip(vm.saveMode == value, { vm.changeSaveMode(value) }, { Text(label) }) }
                }
                }
                // (Where clips are kept in the cloud only there is one place; what was chosen here comes back with another mode.)
                if (vm.keep != Keep.Cloud) Find("save redgifs videos to ask every time phone cloud online on redgifs only remember this choice") {
                Text("Save RedGifs videos to", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(app.redgrab.SaveWhere.ASK to "Ask every time", app.redgrab.SaveWhere.PHONE to vm.keep.save, app.redgrab.SaveWhere.ONLINE to "On RedGifs only")
                        .forEach { (value, label) -> androidx.compose.material3.FilterChip(vm.saveWhere == value, { vm.changeSaveWhere(value) }, { Text(label) }) }
                }
                }
                SwitchRow(Icons.Default.Downloading, "Triple-tap to save",
                    "On Online previews. Single taps open slower.",
                    vm.tripleTapSave, onChange = vm::changeTripleTapSave)
                SwitchRow(Icons.Default.HighQuality, "Original GIFs from sex.com",
                    "Larger and slower. Off: WebP.",
                    vm.sexGif, onChange = vm::changeSexGif)
                SwitchRow(Icons.Default.CollectionsBookmark, "Include my collections",
                    "Listed with your likes, each clip once.",
                    vm.includeCollections, onChange = vm::changeIncludeCollections)
                if (vm.signedIn && vm.includeCollections) Find("also add to redgifs collection saved clips every add the ones i have choose change") { AutoCollectRows(vm, s) }
                Row_(Icons.Default.Downloading, "Interrupted downloads resume",
                    "From where they stopped.")
            }

            Section("Previews", SettingsGroup.Browsing) {
                // 4chan's own thumbnails are 125 pixels; a full-size picture is read from each file instead.
                Find("full-size 4chan previews wifi always off thumbnails") {
                Text("Full-size 4chan previews", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(app.redgrab.ChanFrames.WIFI to "On Wi-Fi", app.redgrab.ChanFrames.ALWAYS to "Always", app.redgrab.ChanFrames.OFF to "Off")
                        .forEach { (value, label) -> androidx.compose.material3.FilterChip(vm.chanSharp == value, { vm.changeChanSharp(value) }, { Text(label) }) }
                }
                }
                SwitchRow(Icons.Default.Animation, "Moving previews",
                    "Silent loops in the lists.",
                    vm.previews, onChange = vm::changePreviews)
                if (vm.previews) {
                    SwitchRow(Icons.Default.Public, "Also for clips that aren't saved",
                        "Streams a small version. Uses data.",
                        vm.previewUnsaved, onChange = vm::changePreviewUnsaved)
                    SwitchRow(Icons.Default.Compress, "Small preview copies",
                        "Short copies for the lists. Saves battery.",
                        vm.previewCopies, onChange = vm::changePreviewCopies)
                    if (vm.previewCopies) Find("small preview copies make all clear") {
                        val waiting by PreviewMaker.waiting.collectAsStateWithLifecycle()
                        LaunchedEffect(s.localPreviews.size) { vm.measurePreviewCopies() }
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("%,d made · %s".format(s.localPreviews.size, Format.size(vm.previewCopyBytes)) + if (waiting > 0) " · %,d waiting".format(waiting) else "",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                            TextButton(onClick = vm::makeAllPreviewCopies, enabled = waiting == 0) { Text("Make all") }
                            TextButton(onClick = vm::clearPreviewCopies, enabled = s.localPreviews.isNotEmpty() || waiting > 0) { Text("Clear") }
                        }
                    }
                    Find("how many play at once previews battery") {
                    Text("How many play at once", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        // 0 = everything on screen, up to what the phone can decode at once.
                        listOf(2, 4, 6, 0).forEachIndexed { i, n ->
                            SegmentedButton(vm.previewCount == n, { vm.changePreviewCount(n) }, SegmentedButtonDefaults.itemShape(i, 4)) { Text(if (n == 0) "All" else "$n") }
                        }
                    }
                    Text("All: as many as this phone can decode. Fewer saves battery.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp))
                    }
                }
            }

            Section("Player", SettingsGroup.Browsing) {
                SwitchRow(Icons.AutoMirrored.Filled.VolumeOff, "Start clips muted",
                    "The sound button lasts until the app is locked or restarted.",
                    vm.startMuted, onChange = vm::changePlayMuted)
            }

            // A clip that has the screen to itself: with "Fill the screen", the full-screen button, and turned sideways.
            Section("Full screen", SettingsGroup.Browsing, find = "fullscreen fill the screen cropped wide clips shown whole hide the buttons after 1.5 2.5 5 seconds never timeout delay menu controls show android's androids navigation status bar back home button name and tags details turned sideways") {
                SwitchRow(Icons.Default.Fullscreen, "Fill the screen",
                    "Upright clips are cropped to fit, wide ones shown whole.",
                    vm.playerFill, onChange = vm::changePlayerFill)
                Text("Hide the buttons after", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                // (With large letters four in a row are too narrow for their words.)
                if (androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    HIDE_AFTER.forEach { (ms, label) -> androidx.compose.material3.FilterChip(vm.hideButtonsMs == ms, { vm.changeHideButtons(ms) }, { Text(label) }) }
                } else SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    HIDE_AFTER.forEachIndexed { i, (ms, label) ->
                        SegmentedButton(vm.hideButtonsMs == ms, { vm.changeHideButtons(ms) }, SegmentedButtonDefaults.itemShape(i, 4)) { Text(label) }
                    }
                }
                SwitchRow(Icons.Default.Android, "Show Android's bar",
                    "With the buttons. Off: the app's own Back.",
                    vm.androidBar, onChange = vm::changeAndroidBar)
                SwitchRow(Icons.AutoMirrored.Filled.Label, "Show name and tags",
                    "With the buttons. Off: only with the details.",
                    vm.namesOnClip, onChange = vm::changeNamesOnClip)
            }

            Section("Auto-sync", SettingsGroup.Library) {
                Row_(Icons.Default.Sync, "Synced collections",
                    if (s.watched.isEmpty()) "None. Choose them in Browse → Collections."
                    else "${s.watched.size} synced. New clips in them are saved.")
                Find("check in the background auto-sync hours") {
                Text("Check in the background", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                    val options = listOf(0 to "Off", 6 to "6 h", 12 to "12 h", 24 to "Daily")
                    options.forEachIndexed { i, (h, label) ->
                        SegmentedButton(vm.autoSyncHours == h, { vm.changeAutoSyncHours(h) }, SegmentedButtonDefaults.itemShape(i, options.size)) { Text(label) }
                    }
                }
                Text(if (vm.autoSyncHours == 0) "Off: syncs when the app opens or you pull down."
                    else "About every ${vm.autoSyncHours} hours, also while the app is closed.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp))
                }
                MobileDataRow(vm)
            }

            Section("Clean-up", SettingsGroup.Library, more = true, find = "clean-up partial downloads clear duplicates duplicate files") {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(Icons.Default.Downloading, null) },
                    headlineContent = { Text(if (vm.partialInfo.first == 0) "No partial downloads" else "${vm.partialInfo.first} partial download(s) · ${Format.size(vm.partialInfo.second)}") },
                    supportingContent = { Text("Resume next time. Removed after 7 days.") },
                    trailingContent = { if (vm.partialInfo.first > 0) TextButton(onClick = vm::clearPartials) { Text("Clear") } },
                )
                if (s.duplicates.isNotEmpty()) {
                    Row_(Icons.Default.ContentCopy, "${s.duplicates.size} exact duplicate file(s)",
                        s.duplicates.entries.take(5).joinToString("\n") { "${it.key} = ${it.value}" } +
                            "\nIdentical files. Delete one if you like.")
                }
            }

            Section("Sync", SettingsGroup.Library) {
                SwitchRow(Icons.Default.Sync, "Remove deleted clips from collections",
                    "For clips RedGifs has deleted.",
                    vm.pruneCollections, onChange = vm::changePruneCollections)
                SwitchRow(Icons.Default.Sync, "Sync when the app opens",
                    "Last synced: ${Format.ago(s.lastSynced)}.",
                    vm.refreshOnStart, onChange = vm::changeRefreshOnStart)
                if (vm.refreshOnStart) Find("only if the last sync is older than sync when the app opens") {
                    Text("Only if the last sync is older than", fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        listOf(0, 1, 6, 24).forEachIndexed { i, h ->
                            SegmentedButton(vm.startSyncHours == h, { vm.changeStartSyncHours(h) }, SegmentedButtonDefaults.itemShape(i, 4)) { Text(if (h == 0) "Always" else "$h h") }
                        }
                    }
                }
                Find("full sync read everything again") {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(Icons.Default.Sync, null) },
                    headlineContent = { Text("Full sync") },
                    supportingContent = { Text("Reads everything again. Runs by itself once a week.") },
                    trailingContent = { TextButton(enabled = !s.refreshing, onClick = { vm.refresh(full = true) }) { Text("Sync") } },
                )
                }
                Find("forget download history") {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    leadingContent = { Icon(Icons.Default.History, null) },
                    headlineContent = { Text("Check saved files") },
                    supportingContent = { Text("A clip whose file is gone counts as not saved.") },
                    trailingContent = { TextButton(onClick = { vm.checkSavedFiles() }) { Text("Check") } },
                )
                }
            }

            if (s.history.isNotEmpty()) {
                Section("Sync history · likes and collections", SettingsGroup.Library, more = true, find = "sync history likes collections") {
                    Column(Modifier.padding(vertical = 8.dp)) {
                        s.history.take(15).forEach { h ->
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                                Text(java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(h.time)),
                                    Modifier.width(110.dp), style = MaterialTheme.typography.bodySmall)
                                Text("%,d clips · +%,d new%s · %,d saved then".format(h.total, h.added,
                                    if (h.removed > 0) " · −%,d gone".format(h.removed) else "", h.saved),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            val hiddenClips = remember(s.hidden) { vm.library.hiddenClips() }
            if (hiddenClips.isNotEmpty()) {
                Section("Hidden clips", SettingsGroup.Library, more = true, find = "hidden clips unhide") {
                    Text("Unhide to list them again, as not saved.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp))
                    hiddenClips.take(50).forEach { c ->
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { Text(c.id) },
                            supportingContent = { Text(c.user) },
                            trailingContent = { TextButton(onClick = { vm.unhide(listOf(c.id)) }) { Text("Unhide") } },
                        )
                    }
                    if (hiddenClips.size > 1) TextButton(onClick = { vm.unhide(hiddenClips.map { it.id }) },
                        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)) { Text("Unhide all ${hiddenClips.size}") }
                }
            }

            Section("About", SettingsGroup.About) {
                Row_(Icons.Default.Info, "RedGrab ${BuildConfig.VERSION_NAME}",
                    "Build ${BuildConfig.VERSION_CODE} · ${BuildConfig.GIT_SHA} · ${BuildConfig.BUILD_DATE}\n" +
                        "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}\n" +
                        "Unofficial app. Not affiliated with RedGifs.")
                Find("github source repository") {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable {
                        runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(Updater.PAGE))) }
                    },
                    leadingContent = { Icon(Icons.Default.Public, null) },
                    headlineContent = { Text("GitHub") },
                    supportingContent = { Text(BuildConfig.GITHUB_REPO) },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                )
                }

                UpdateRow(vm)
                SwitchRow(Icons.Default.Sync, "Update automatically",
                    "Checks twice a day. Asks first while in use.",
                    vm.autoUpdate, onChange = vm::changeAutoUpdate)
                // After an update the app opens again by itself only if Android lets it bring itself to the front.
                var canReopen by remember { mutableStateOf(app.redgrab.ReopenReceiver.canOpenItself(ctx)) }
                androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { canReopen = app.redgrab.ReopenReceiver.canOpenItself(ctx); onPauseOrDispose { } }
                Row_(Icons.Default.Sync, "Reopen after updating",
                    if (canReopen) "On."
                    else "Needs \"Appear on top\".")
                if (!canReopen) Find("reopen after updating appear on top allow") { Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
                    OutlinedButton(onClick = {
                        runCatching { ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${ctx.packageName}"))) }
                    }) { Text("Allow") }
                } }
                Find("what's new changes versions changelog") {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { vm.showChangelog() },
                    leadingContent = { Icon(Icons.Default.History, null) },
                    headlineContent = { Text("What's new") },
                    supportingContent = { Text("Changes in every version.") },
                )
                }
            }
            Section("Troubleshooting", SettingsGroup.About, more = true) {
                Find("report a problem details log copy") {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { vm.whenItsYou("Report a problem") { reporting = "" } },
                    leadingContent = { Icon(Icons.Default.Info, null) },
                    headlineContent = { Text("Report a problem") },
                    supportingContent = { Text("App and phone details with the recent log.") },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                )
                }
                Find("activity log errors") {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable(onClick = onOpenLog),
                    leadingContent = { Icon(Icons.Default.Terminal, null) },
                    headlineContent = { Text("Activity log") },
                    supportingContent = { Text(if (logHasErrors) "New errors." else "What the app did, and any errors.") },
                    trailingContent = {
                        if (logHasErrors) Box(Modifier.size(10.dp).background(MaterialTheme.colorScheme.error, androidx.compose.foundation.shape.CircleShape))
                        else Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null)
                    },
                )
                }
                Find("data used mobile data bandwidth traffic downloaded") {
                    // Read again every few seconds while it is on screen.
                    val used by androidx.compose.runtime.produceState(app.redgrab.Traffic.bytes() to app.redgrab.Traffic.since) {
                        while (true) { kotlinx.coroutines.delay(3000); value = app.redgrab.Traffic.bytes() to app.redgrab.Traffic.since }
                    }
                    val since = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date(used.second))
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        leadingContent = { Icon(Icons.Default.DataUsage, null) },
                        headlineContent = { Text("Data used · ${app.redgrab.Format.size(used.first.values.sum())}") },
                        supportingContent = { Text(used.first.entries.joinToString("\n") { (k, v) -> "${k.label}: ${app.redgrab.Format.size(v)}" } + "\nSince $since") },
                        trailingContent = { TextButton(onClick = { app.redgrab.Traffic.reset() }) { Text("Reset") } },
                    )
                }
                Find("battery used battery use power drain usage consumption processor cpu copy clear") {
                    val (title, line) = batterySaid()
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable(onClickLabel = "Open") { battery = true },
                        leadingContent = { Icon(Icons.Default.BatteryStd, null) },
                        headlineContent = { Text(title) },
                        supportingContent = { Text(line) },
                        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                    )
                }
            }
            }
            if (!searching && page != null && page.more.isNotEmpty() && !moreOpen) {
                Spacer(Modifier.height(12.dp))
                GroupCard {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        modifier = Modifier.clickable { moreOpen = true },
                        leadingContent = { Icon(Icons.Default.ExpandMore, null) },
                        headlineContent = { Text("More") },
                        supportingContent = { Text(page.more) },
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    reporting?.let { text ->
        AlertDialog(
            onDismissRequest = { reporting = null },
            title = { Text("Report a problem") },
            text = {
                Column {
                    OutlinedTextField(text, { reporting = it }, label = { Text("What happened?") }, minLines = 3, maxLines = 6,
                        modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text("Added automatically:", style = MaterialTheme.typography.labelMedium)
                    Text(remember { app.redgrab.BugReport.details(ctx) } + "\n+ the recent Activity log (sign-ins and names removed)",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.height(140.dp).verticalScroll(rememberScrollState()))
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.copyReport(text); reporting = null }) { Text("Copy") }
            },
            dismissButton = { TextButton(onClick = { reporting = null }) { Text("Cancel") } },
        )
    }

    newFolder?.let { name ->
        AlertDialog(
            onDismissRequest = { newFolder = null },
            title = { Text("New subfolder") },
            text = {
                Column {
                    Text("Created inside the current save folder, which then becomes the save folder. Start the name with a dot (e.g. .clips) to make it a hidden folder.",
                        style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(name, { newFolder = it }, singleLine = true, label = { Text("Folder name") })
                }
            },
            confirmButton = { TextButton(onClick = { vm.createSubfolder(name); newFolder = null }) { Text("Create") } },
            dismissButton = { TextButton(onClick = { newFolder = null }) { Text("Cancel") } },
        )
    }

}

/**
 * The groups Settings is divided into: the screen opens on this list, and each is a page of its own.
 * [more]: what is folded behind "More" at the end of the page (empty = nothing is).
 */
enum class SettingsGroup(val title: String, val icon: ImageVector, val more: String = "") {
    Accounts("Accounts", Icons.Default.AccountCircle), Browsing("Browsing", Icons.Default.Public),
    Library("Library", Icons.Default.Folder, "Clean-up, sync history, hidden clips"),
    Backup("Backup", Icons.Default.Backup, "Delete a backup file"),
    Privacy("Privacy", Icons.Default.Lock), About("About and help", Icons.Default.Info, "Troubleshooting");

    /** What is in the group, with its main value where there is one: the line under its name. */
    fun summary(vm: MainViewModel): String = when (this) {
        Accounts -> (if (vm.signedIn) "RedGifs signed in" else "RedGifs not signed in") + " · Reddit, sex.com"
        Browsing -> "${AppThemes.byId(vm.themeId).name} · layout, previews, player"
        Library -> listOfNotNull(vm.folderLabel?.takeIf { it.isNotBlank() }, "saving, sync, storage").joinToString(" · ")
        Backup -> vm.lastBackup?.let { "Last ${Format.ago(it.at)} · ${it.outcome.name.lowercase()}" } ?: "None yet"
        Privacy -> (if (vm.appLock) "App lock on" else "App lock off") + " · SFW mode, notifications"
        About -> "RedGrab ${BuildConfig.VERSION_NAME} · updates, what's new"
    }

    /** What is in the group, and nothing else: the line under its name where its state has a place of its own. */
    fun contents(vm: MainViewModel): String = when (this) {
        Accounts -> "RedGifs, Reddit, sex.com"
        Browsing -> "Theme, previews, player"
        Library -> "Saving, sync, storage"
        Backup -> "Back up, restore, automatic"
        Privacy -> "Lock, SFW mode, alerts"
        About -> "Updates, what's new, log"
    }

    /** How the group stands, in a word or two. */
    fun state(vm: MainViewModel, update: Updater.State): String = when (this) {
        Accounts -> if (vm.signedIn) "Signed in" else "Signed out"
        Browsing -> AppThemes.byId(vm.themeId).name
        Library -> vm.folderLabel?.takeIf { it.isNotBlank() } ?: ""
        Backup -> if (vm.backupRuns) "Running" else vm.lastBackup?.let { Format.ago(it.at) } ?: "None yet"
        Privacy -> if (vm.appLock) "Lock on" else "Lock off"
        About -> when (update) {
            is Updater.State.Available -> "Update: ${update.release.version}"
            is Updater.State.Ready -> "Ready: ${update.release.version}"
            is Updater.State.UpToDate -> "${BuildConfig.VERSION_NAME} · up to date"
            else -> BuildConfig.VERSION_NAME
        }
    }
}

/** Whether a section is on screen: its group is open (and "More", for a folded one), or a search is on. */
internal val LocalSettingsShows = androidx.compose.runtime.compositionLocalOf<(SettingsGroup, Boolean) -> Boolean> { { _, _ -> true } }
/** While searching: whether a row with this text is one the search finds. Null = no search, every row shows. */
internal val LocalRowFilter = androidx.compose.runtime.compositionLocalOf<((String) -> Boolean)?> { null }
/** A count of rows on screen: a section's own (its heading shows only with rows under it) and the whole search's. */
internal class Shown { var n by androidx.compose.runtime.mutableIntStateOf(0) }
internal val LocalShown = androidx.compose.runtime.compositionLocalOf<Shown?> { null }
internal val LocalFound = androidx.compose.runtime.compositionLocalOf<Shown?> { null }

/** Tells the section and the search that a row is on screen. */
@Composable
private fun Counted() {
    val mine = LocalShown.current
    val all = LocalFound.current
    androidx.compose.runtime.DisposableEffect(mine, all) {
        mine?.let { it.n++ }; all?.let { it.n++ }
        onDispose { mine?.let { it.n-- }; all?.let { it.n-- } }
    }
}

/** Whether a row with [text] is shown now; counts it when it is. */
@Composable
internal fun rowShown(text: String): Boolean {
    val filter = LocalRowFilter.current
    if (filter != null && !filter(text)) return false
    Counted()
    return true
}

/**
 * Rows that aren't a plain switch or line (chips, buttons, a slider): found by [words] in the search, and shown
 * whole when found. Everything inside is shown with them.
 */
@Composable
internal fun Find(words: String, content: @Composable () -> Unit) {
    if (!rowShown(words)) return
    androidx.compose.runtime.CompositionLocalProvider(LocalRowFilter provides null, LocalShown provides null, LocalFound provides null) { content() }
}

/**
 * A section of a group. [more]: folded behind the page's "More" row. [find]: the section is found as one
 * piece by these words (its rows belong together); otherwise each row is found by itself.
 */
@Composable
internal fun Section(title: String, group: SettingsGroup, more: Boolean = false, find: String? = null, content: @Composable () -> Unit) {
    if (!LocalSettingsShows.current(group, more)) return
    val searching = LocalRowFilter.current != null
    val shown = remember { Shown() }
    Column {
        // In a search a heading shows only over rows that were found, and says which group they are in.
        // A heading that only repeats the name of the page it is on is left out.
        if (!searching && title == group.title) Spacer(Modifier.height(8.dp))
        else if (!searching || shown.n > 0) GroupHead(if (searching) "${group.title} · $title" else title, Modifier.padding(start = 4.dp, bottom = 6.dp, top = 20.dp))
        GroupCard {
            androidx.compose.runtime.CompositionLocalProvider(LocalShown provides shown) {
                Column { if (find != null) Find("$title $find", content) else content() }
            }
        }
    }
}

/** The update line: what is installed or on offer, and the button to check, update or install. [compact]: one line, for the rows at the top. */
@Composable
private fun UpdateRow(vm: MainViewModel, compact: Boolean = false) {
    if (!rowShown("updates check version install update")) return
    val update by Updater.state.collectAsStateWithLifecycle()
    val (headline, action) = when (val u = update) {
        is Updater.State.Idle -> "RedGrab ${BuildConfig.VERSION_NAME}" to "Check"
        is Updater.State.Checking -> "Checking…" to null
        is Updater.State.UpToDate -> "Up to date" to "Check"
        is Updater.State.NoRelease -> "No release published yet" to "Check"
        is Updater.State.Available -> "Version ${u.release.version} is available" to "Update"
        is Updater.State.Downloading -> "Downloading ${u.release.version} · ${u.percent}%" to null
        is Updater.State.Ready -> "Version ${u.release.version} is ready" to "Install"
        is Updater.State.Installing -> "Installing ${u.release.version}…" to null
        // On the first page there is room for a few words only; the reason is in "About and help".
        is Updater.State.Failed -> (if (compact) "Update check failed" else u.message) to "Try again"
    }
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Default.Downloading, null) },
        headlineContent = { Text(headline, maxLines = if (compact) 1 else Int.MAX_VALUE, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
        supportingContent = if (compact) null else ({
            val notes = (update as? Updater.State.Available)?.release?.notes ?: (update as? Updater.State.Ready)?.release?.notes
            Text(notes?.takeIf { it.isNotBlank() }?.lines()?.take(8)?.joinToString("\n") ?: "Last checked: ${Format.ago(vm.library.prefs.lastUpdateCheck)}")
        }),
        trailingContent = {
            if (action != null) TextButton(onClick = {
                if (update is Updater.State.Available || update is Updater.State.Ready) vm.installUpdate() else vm.checkForUpdate()
            }) { Text(action) }
        },
    )
}

/** A switch on one line, for the rows at the top of Settings. */
@Composable
private fun QuickSwitch(icon: ImageVector, title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        trailingContent = { Switch(checked, onChange) },
    )
}

/** A switch as a tile, as in the phone's own quick settings: lit while on, and saying so under its name. */
@Composable
private fun QuickTile(icon: ImageVector, title: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    androidx.compose.material3.Surface(
        checked = on, onCheckedChange = { onClick() }, modifier = modifier.height(56.dp).semantics { role = androidx.compose.ui.semantics.Role.Switch },
        shape = androidx.compose.foundation.shape.RoundedCornerShape(look.corner?.times(2f) ?: 16.dp),
        color = if (on) c.primaryContainer else c.surfaceContainer, contentColor = if (on) c.onPrimaryContainer else c.onSurfaceVariant,
    ) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Text(if (on) "On" else "Off", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Asked before mobile data is allowed. */
@Composable
private fun MobileDataQuestion(onNo: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onDismissRequest = onNo,
    title = { Text("Use mobile data?") },
    text = { Text("Clips are large. A sync can use several gigabytes.") },
    confirmButton = { TextButton(onClick = onYes) { Text("Use mobile data") } },
    dismissButton = { TextButton(onClick = onNo) { Text("Cancel") } },
)

/**
 * The clips with a file, by where it is: in the cloud, on this phone too, on one of the two only. A tap lists just those in the Saved tab ([onSaved]
 * opens it); what takes them off the phone or brings them back stands beside those it is for. In the mode "Phone" nothing is offered that sends clips away.
 */
@Composable
private fun PlaceRows(vm: MainViewModel, s: LibraryState, onSaved: () -> Unit) {
    val at = s.whereabouts; val away = at.away
    val late = vm.cloudCountsLate(s); val clouds = vm.keep != Keep.Phone
    // Split into "too" and "only" where that is known by number; else what is on the phone is one row.
    val too = at.too?.takeIf { !late }; val only = at.only?.takeIf { !late }
    val up = s.onTheWay(true).let { if (it > 0) "\n%,d to remove".format(it) else "" }; val down = s.onTheWay(false).let { if (it > 0) "\n%,d to download".format(it) else "" }
    @Composable fun Place(icon: ImageVector, title: String, body: String, clips: Int, action: String?, filter: Filter, cloud: Boolean?, onClick: () -> Unit = {}) =
        ActionRow(icon, title, body, action, onOpen = if (clips == 0) null else ({ vm.listOnly(filter, cloud); onSaved() }), opens = "Show clips", onClick = onClick)
    if (clouds) {
        val runs = vm.backupRuns && !vm.backupAuto
        Place(Icons.Default.Cloud, "In my cloud", when {
            at.too == null -> "Not looked at yet."
            !late -> counted(at.cloud, "clip")
            else -> (if (at.cloud > 0) "At least ${counted(at.cloud, "clip")}\n" else "") + if (vm.backupStatus == null) "Backup not finished." else ""
        }.trimEnd() + vm.backupStatus?.let { "\n" + it.lineSequence().first() }.orEmpty(), at.cloud, if (runs) "Stop" else "Sync", Filter.Saved, true) { if (runs) vm.stopBackup() else vm.syncCloud() }
    }
    if (too != null && too.clips > 0) Place(Icons.Default.PhoneAndroid, "On this phone too", too.text + up, too.clips, "Remove", Filter.Phone, true) { vm.askAllToCloud() }
    if (only == null) Place(Icons.Default.PhoneAndroid, "On this phone", at.here.text + up, at.here.clips, "Remove".takeIf { clouds && at.here.clips > at.never }, Filter.Phone, null) { vm.askAllToCloud() }
    else if (only.clips > 0) Place(Icons.Default.PhoneAndroid, "Only on this phone", "${only.text}\n${at.onlyWhy}", only.clips, null, Filter.Phone, false)
    else if (at.here.clips == 0) Place(Icons.Default.PhoneAndroid, "On this phone", "0 clips", 0, null, Filter.Phone, null)
    if (away.clips > 0 || too != null) Place(Icons.Default.CloudDownload, "Not on this phone", away.text + (if (too == null) "\nIn my cloud only." else "") + down, away.clips, "Download".takeIf { away.clips > 0 }, Filter.Cloud, null) { vm.keepAllHere() }
}

@Composable
private fun Row_(icon: ImageVector, title: String, body: String) {
    if (!rowShown("$title $body")) return
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
    )
}

@Composable
internal fun SwitchRow(icon: ImageVector, title: String, body: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    if (!rowShown("$title $body")) return
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(icon, null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(body) },
        trailingContent = { Switch(checked, onChange, enabled = enabled) },
    )
}

/** Where clips are kept: the mode in use, and the choice of another. */
@Composable
internal fun ModeRow(vm: MainViewModel) {
    if (!rowShown("mode phone with cloud backup in my cloud only where clips are kept")) return
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        modifier = Modifier.clickable { vm.keepShown = true },
        leadingContent = { Icon(when (vm.keep) { Keep.Phone -> Icons.Default.PhoneAndroid; Keep.Backup -> Icons.Default.CloudDone; Keep.Cloud -> Icons.Default.Cloud }, null) },
        headlineContent = { Text("Mode") },
        supportingContent = { Text(vm.keep.label) },
        trailingContent = { TextButton(onClick = { vm.keepShown = true }) { Text("Change") } },
    )
}

/** One setting, shown here and in "Save all": whether syncing and saving many clips may use mobile data. Turning it on asks first. */
@Composable
fun MobileDataRow(vm: MainViewModel, compact: Boolean = false) {
    if (!rowShown("use mobile data wifi syncing saving")) return
    var ask by remember { mutableStateOf(false) }
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = { Icon(Icons.Default.Wifi, null) },
        headlineContent = { Text("Use mobile data") },
        supportingContent = if (compact) null else ({ Text(if (vm.mobileData) "Sync and large saves use mobile data." else "Off: sync and large saves wait for Wi-Fi.") }),
        trailingContent = { Switch(vm.mobileData, { on -> if (on) ask = true else vm.changeMobileData(false) }) },
    )
    if (ask) MobileDataQuestion({ ask = false }) { ask = false; vm.changeMobileData(true) }
}


/** Opens the app afresh, so settings that were restored are read again. */
internal fun restartApp(ctx: android.content.Context) {
    val start = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName) ?: return
    start.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
    ctx.startActivity(start)
    Runtime.getRuntime().exit(0)
}
