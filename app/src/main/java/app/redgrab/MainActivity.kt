package app.redgrab

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import app.redgrab.ui.ChromeState
import app.redgrab.ui.CompactNavBar
import app.redgrab.ui.LocalChrome
import app.redgrab.ui.LocalNavPad
import app.redgrab.ui.NavBarHeight
import app.redgrab.ui.NavItem
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.foundation.layout.statusBars
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.redgrab.ui.AppThemes
import app.redgrab.ui.BrowseScreen
import app.redgrab.ui.DeleteScreen
import app.redgrab.ui.DiscoverScreen
import app.redgrab.ui.EditorScreen
import app.redgrab.ui.InfoEditor
import app.redgrab.ui.LibraryScreen
import app.redgrab.ui.PlayerScreen
import app.redgrab.ui.LogScreen
import app.redgrab.ui.RedGrabTheme
import app.redgrab.ui.SettingsScreen
import app.redgrab.ui.copyText

class MainActivity : ComponentActivity() {

    private val vm: MainViewModel by viewModels()
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val signIn = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.onResume()
        if (it.resultCode == RESULT_OK) { vm.refresh(); vm.afterSignIn() }
    }

    /** Android's unlock prompt (fingerprint, face, PIN, pattern or password, whatever the phone has). */
    private companion object {
        /** How long a message stays: plain, and with something to tap. */
        const val MESSAGE_MS = 2_500L
        const val MESSAGE_WITH_ACTION_MS = 4_500L
    }

    private fun askIdentity(title: String, onResult: (Boolean) -> Unit = {}) =
        AppLock.ask(this, title, onResult = onResult)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)

        setContent {
            RedGrabTheme(vm.themeId) {
                // Status/navigation bar icons follow the theme (dark icons on light themes).
                val dark = AppThemes.byId(vm.themeId).isDark
                LaunchedEffect(dark) {
                    val c = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
                    c.isAppearanceLightStatusBars = !dark
                    c.isAppearanceLightNavigationBars = !dark
                }
                // RedGifs asked for a human check: open the verification screen once.
                LaunchedEffect(vm.verifyNeeded) {
                    if (vm.verifyNeeded) {
                        vm.verificationHandled()
                        startActivity(Intent(this@MainActivity, VerifyActivity::class.java))
                    }
                }
                val snack = remember { SnackbarHostState() }
                // Opens on what "Open on" in Settings says: the Saved tab, or Online.
                // One tab for clips, saved and online together; which of the two it opens on is the Online switch.
                var tab by rememberSaveable { mutableIntStateOf(0) }
                // The tabs visited on the way here, for Back.
                var tabTrail by rememberSaveable { mutableStateOf(listOf<Int>()) }
                // (Statistics, 5, is part of the Saved tab: Back from another tab returns to that tab, not into it.)
                val goTo: (Int) -> Unit = { next -> if (next != tab) { val from = if (tab == 5) 0 else tab; if (from != next) tabTrail = (tabTrail + from).takeLast(8); tab = next } }
                val logVersion by AppLog.version.collectAsStateWithLifecycle()
                val errorCount by AppLog.errors.collectAsStateWithLifecycle()
                var seenErrors by rememberSaveable { mutableIntStateOf(0) }
                val hasNewErrors = errorCount > seenErrors
                // The dot on Settings goes once Settings is opened; the log row there stays marked until the log is read.
                var dotSeen by rememberSaveable { mutableIntStateOf(0) }

                // One message at a time: a newer one takes the place of the one on screen.
                LaunchedEffect(Unit) {
                    vm.messages.collectLatest { m ->
                        // Timed here, not by the bar: a message with something to tap stays a little longer than a plain one, and no longer than that.
                        val r = kotlinx.coroutines.withTimeoutOrNull(m.millis ?: if (m.action != null) MESSAGE_WITH_ACTION_MS else MESSAGE_MS) {
                            snack.showSnackbar(m.text, actionLabel = m.action, duration = androidx.compose.material3.SnackbarDuration.Indefinite)
                        }
                        if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) m.onAction?.invoke()
                    }
                }
                LaunchedEffect(tab, errorCount) { if (tab == 2) seenErrors = errorCount; if (tab == 2 || tab == 3) dotSeen = errorCount }

                val openSignIn = {
                    // When a session existed before, open in renew mode: it closes by itself if RedGifs still knows you.
                    signIn.launch(Intent(this, LoginActivity::class.java).putExtra(LoginActivity.EXTRA_RENEW, vm.library.prefs.token != null))
                }

                // The navigation bar sits on top of the content (so it can slide away while a grid
                // scrolls) instead of taking a fixed slice of the screen.
                val chrome = remember { ChromeState() }
                LaunchedEffect(tab) { chrome.hidden = 0f }
                val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val navPad = NavBarHeight + navInset
                val navPx = with(LocalDensity.current) { navPad.toPx() }
                val gridTab = tab == 0 // pads its own scrolling content
                // The log is opened from Settings; Back returns there.
                // Back returns to the tab you came from (then to Saved) instead of leaving the app. Screens put their
                // own Back on top of this (closing a search, leaving a niche). From the Saved tab Back leaves as usual.
                BackHandler(vm.backToTabs && (tabTrail.isNotEmpty() || tab != 0)) {
                    val prev = tabTrail.lastOrNull() ?: 0
                    tabTrail = tabTrail.dropLast(1)
                    tab = prev
                }
                BackHandler(tab == 2) { tab = 3 }
                // Statistics is opened from the Saved tab; Back returns there.
                BackHandler(tab == 5) { tab = 0 }
                val nav = listOf(
                    NavItem(0, "Clips", Icons.Default.Smartphone),
                    NavItem(1, "Browse", Icons.Default.Explore),
                    NavItem(3, "Settings", Icons.Default.Settings, badge = errorCount > dotSeen),
                )
                LaunchedEffect(vm.appLock) { AppLock.settingChanged(this@MainActivity, vm.appLock) }
                CompositionLocalProvider(LocalChrome provides chrome, LocalNavPad provides navPad,
                    app.redgrab.ui.LocalConfirmIdentity provides { title, done -> askIdentity(title, done) }) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        Box(Modifier.fillMaxSize().padding(bottom = if (gridTab) 0.dp else navPad).consumeWindowInsets(WindowInsets.navigationBars)) {
                            when (tab) {
                                // Online on (and usable): the feed, with what is saved of it first. Otherwise, or when asked for, the library.
                                0 -> if (vm.onlineNow && !vm.libraryOpen) DiscoverScreen(vm, onSignIn = openSignIn, onOpenSettings = { vm.settingsQuery = ""; vm.settingsPage = app.redgrab.ui.SettingsGroup.Accounts; goTo(3) }, onStats = { tab = 5 })
                                    else LibraryScreen(vm, snack, onSignIn = openSignIn, onOpenSettings = { vm.settingsQuery = ""; vm.settingsPage = app.redgrab.ui.SettingsGroup.Library; goTo(3) }, onStats = { tab = 5 })
                                1 -> BrowseScreen(vm, onOpen = { goTo(0) })
                                2 -> LogScreen(snack, onBack = { tab = 3 })
                                5 -> app.redgrab.ui.StatsScreen(vm, onBack = { tab = 0 }, onSaved = { goTo(0) })
                                else -> SettingsScreen(vm, onSignIn = openSignIn, onOpenLog = { vm.whenItsYou("Activity log") { tab = 2 } }, logHasErrors = hasNewErrors)
                            }
                        }
                        // With the search in this bar (a theme has it there), the bar rises above the keyboard while something is typed.
                        val lead = chrome.lead
                        val keys = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
                        CompactNavBar(nav, selected = when (tab) { 2 -> 3; 5 -> 0; else -> tab }, systemInset = if (lead != null) maxOf(navInset, keys) else navInset, onSelect = { goTo(it) },
                            modifier = Modifier.align(Alignment.BottomCenter).offset { IntOffset(0, (chrome.hidden * navPx).roundToInt()) }, lead = lead)
                    }
                }

                // A tag, creator or niche was opened from the clip view: Back returns to that clip, on the list it was opened from.
                // (The screens' own Back handlers stand down while there is a clip to return to; the clip view's Back comes before this one.)
                LaunchedEffect(tab) { vm.tabShown = tab }
                BackHandler(vm.returnStack.isNotEmpty() && !vm.sfw && vm.player == null && vm.onlinePicked.isEmpty() && vm.selection.isEmpty()) {
                    vm.backToClip()?.let { tab = it }
                }

                // Full-screen player on top of everything. Tapping a tag/performer in it jumps to Library.
                vm.deleteRequest?.let { DeleteScreen(vm, it) }
                vm.player?.let { PlayerScreen(vm, it) }
                // One place for messages, whatever is open, so a message moves with you instead of staying where it first appeared:
                // above the navigation bar, and in the clip view under its top bar, clear of the clip's buttons.
                val statusInset = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                Box(Modifier.fillMaxSize()) {
                    SnackbarHost(snack, if (vm.player != null) Modifier.align(Alignment.TopCenter).padding(top = statusInset + 56.dp)
                        else Modifier.align(Alignment.BottomCenter).padding(bottom = navPad + chrome.dock))
                }
                vm.editing?.let { EditorScreen(vm, it) }
                vm.editingInfo?.let { InfoEditor(vm, it) }
                vm.collecting?.let { app.redgrab.ui.CollectionSheet(vm, it) }
                if (vm.managingCollections) app.redgrab.ui.ManageCollections(vm)
                // Locked: an opaque cover in this same window, there from the first frame. (The lock screen below is a
                // window of its own, which also covers open dialogs but takes a moment to appear.)
                if (AppLock.locked) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } })
                LaunchedEffect(vm.facet) { if (vm.facet != null) goTo(0) }
                LaunchedEffect(vm.discoverRequests) { if (vm.discoverRequests > 0) goTo(0) }
                // A connection that goes away leaves you in the library; one that comes back doesn't pull you out of it.
                LaunchedEffect(vm.offline) { if (vm.offline && vm.onlineMode) vm.libraryOpen = true }

                // Nothing below is shown while the app is locked: a dialog opened later would lie over the lock screen.
                val unlocked = !AppLock.locked
                // With SFW mode on, what leaves the app or shows what was done waits for the phone's unlock.
                vm.identityAsk?.takeIf { unlocked }?.let { ask ->
                    LaunchedEffect(ask) { vm.identityAsk = null; askIdentity(ask.title) { ok -> if (ok) ask.then() } }
                }
                // The log names what was opened: SFW mode coming on closes it.
                LaunchedEffect(vm.sfw) { if (vm.sfw && tab == 2) tab = 3 }
                vm.shareReady?.takeIf { unlocked }?.let { r ->
                    AlertDialog(
                        onDismissRequest = vm::dropReady,
                        title = { Text(if (r.uris.size == 1) "Ready for WhatsApp" else "%,d ready for WhatsApp".format(r.uris.size)) },
                        confirmButton = { TextButton(onClick = vm::sendReady) { Text("Send") } },
                        dismissButton = { TextButton(onClick = vm::dropReady) { Text("Cancel") } },
                    )
                }
                // Asked before every send: the blur switch, kept as it is left, and which WhatsApp when there are two.
                vm.shareChoice?.takeIf { unlocked }?.let { (clips, apps) ->
                    val videos = clips.count { !it.isImage }
                    AlertDialog(
                        onDismissRequest = vm::cancelShareChoice,
                        title = { Text(if (clips.size == 1) "Send to WhatsApp" else "Send %,d to WhatsApp".format(clips.size)) },
                        text = {
                            Column {
                                Row(Modifier.fillMaxWidth().toggleable(vm.blurShare, enabled = videos > 0, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = vm::changeBlurShare),
                                    verticalAlignment = Alignment.CenterVertically) {
                                    Text("Blur preview", Modifier.weight(1f))
                                    androidx.compose.material3.Switch(vm.blurShare && videos > 0, onCheckedChange = null, enabled = videos > 0)
                                }
                                if (videos < clips.size) Text(if (videos == 0) "Pictures can't be blurred." else "Pictures are sent as they are.",
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        confirmButton = {
                            Row {
                                apps.forEach { (pkg, label) -> TextButton(onClick = { vm.shareTo(clips, pkg) }) { Text(if (apps.size == 1) "Send" else label) } }
                            }
                        },
                        dismissButton = { TextButton(onClick = vm::cancelShareChoice) { Text("Cancel") } },
                    )
                }

                vm.whatsNew?.takeIf { unlocked }?.let { app.redgrab.ui.WhatsNewDialog(it, vm::closeWhatsNew) }
                // Asked once (first use, or first start after the update that brought it); the answer is kept.
                if (vm.askContentPrefs && vm.whatsNew == null && !AppLock.locked) app.redgrab.ui.ContentPrefsDialog(vm, firstTime = true, onClose = vm::contentPrefsAnswered)
                // An update that is downloaded is offered once per start; "Later" leaves it in Settings → About.
                val updateState by Updater.state.collectAsStateWithLifecycle()
                var updateDeclined by rememberSaveable { mutableIntStateOf(0) }
                (updateState as? Updater.State.Ready)?.release?.takeIf { it.build != updateDeclined && vm.whatsNew == null && unlocked }?.let { r ->
                    app.redgrab.ui.UpdateReadyDialog(r, onInstall = { updateDeclined = r.build; vm.installUpdate() }, onLater = { updateDeclined = r.build })
                }
                // Last, so it lies over everything else, dialogs included.
                if (AppLock.locked) app.redgrab.ui.LockScreen(AppLock.asking, onUnlock = { askIdentity("Unlock RedGrab") }, onLeave = { moveTaskToBack(true) })

                vm.lastCrash?.takeIf { unlocked }?.let { crash ->
                    AlertDialog(
                        onDismissRequest = vm::dismissCrash,
                        title = { Text("RedGrab closed unexpectedly") },
                        text = {
                            Text(crash.take(1500), fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                                modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
                        },
                        confirmButton = {
                            TextButton(onClick = { copyText(this, "RedGrab crash", crash); vm.dismissCrash() }) { Text("Copy details") }
                        },
                        dismissButton = { TextButton(onClick = vm::dismissCrash) { Text("Dismiss") } },
                    )
                }
            }
        }
    }

    /** Pressing the phone's volume keys is a manual override for the speaker volume guard. */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (VolumeGuard.onPhoneSpeaker(this)) {
                if (!MainViewModel.volumeOverride) AppLog.i("Volume keys pressed on speaker: volume guard off until the output changes")
                MainViewModel.volumeOverride = true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        // Locked: the unlock prompt comes up by itself once; after a cancel, the Unlock button brings it back.
        if (AppLock.takeAutoAsk()) askIdentity("Unlock RedGrab")
        vm.onResume()
    }

    override fun onStart() {
        super.onStart(); RedGrabApp.inFront = true; ReopenReceiver.clearNotice(this)
        // "Start in SFW mode" also applies when the app was only left, not closed.
        val p = vm.library.prefs
        if (p.sfwOnStart && !vm.sfw && awayLongEnough(p.lastLeftAt)) vm.changeSfw(true)
    }
    override fun onStop() {
        RedGrabApp.inFront = false
        // When the app was left: "start in SFW mode" applies only after a real absence.
        vm.library.prefs.lastLeftAt = System.currentTimeMillis()
        super.onStop()
    }
}
