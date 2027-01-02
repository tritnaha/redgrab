package app.redgrab.ui

import app.redgrab.goesToCloud
import app.redgrab.cloudFile
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CloudDone
import app.redgrab.getOriginal
import app.redgrab.originalOf
import app.redgrab.*
import android.app.Activity
import android.net.Uri
import android.webkit.WebSettings
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.ui.graphics.SolidColor
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material.icons.filled.FitScreen
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.unit.IntSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.outlined.Hd
import androidx.compose.material.icons.outlined.Sd
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.DynamicFeed
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Add
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.redgrab.AppLog
import app.redgrab.Clip
import app.redgrab.Facet
import app.redgrab.Feed
import app.redgrab.Format
import app.redgrab.MainViewModel
import app.redgrab.OnlineSource
import app.redgrab.PlayerSession
import app.redgrab.Quality
import app.redgrab.RedGifsApi
import app.redgrab.RedGrabApp
import androidx.media3.datasource.cache.CacheDataSource
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a clip is played from. Saved files play offline; those in the cloud only stream from there, others from their site. */
private enum class Source { Saved, Cloud, Stream }

@OptIn(UnstableApi::class)
@kotlin.OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PlayerScreen(vm: MainViewModel, session: PlayerSession) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val s by vm.state.collectAsStateWithLifecycle()
    val dl by vm.download.collectAsStateWithLifecycle()
    val byId = remember(s.clips) { s.clips.associateBy { it.id } }
    // The clip of the list, or another version of it picked here: its original and its edited copies are one entry of the list.
    val listedId = session.ids[session.index]
    val rootId = byId[listedId]?.copyOf ?: listedId
    val versions = remember(rootId, s.clips) { listOfNotNull(byId[rootId]) + (s.copiesOf[rootId] ?: emptyList()) }
    val clipId = session.version?.takeIf { v -> versions.any { it.id == v } } ?: listedId
    val clip: Clip = byId[clipId] ?: session.online[clipId] ?: run { vm.closePlayer(); return }
    val saved = clip.id in s.saved
    /** A clip from online browsing that isn't in the library (yet). */
    val online = clipId !in byId
    // A tag, niche or creator tapped here opens on the clip's site, whichever list the clip was opened from and whether or
    // not it is saved. Only when the site can't be used (no connection, SFW mode, not signed in) is it your own clips.
    val clipSite = if (clip.imported) vm.discover.feed.source else OnlineSource.of(clip.copyOf ?: clip.id)
    val goOnline = vm.canBrowseOnline(clipSite)
    /** Opened from the list that is open on the online side. */
    val cameFromFeed = remember(listedId, vm.discover.feed) { vm.discover.items.any { it.id == listedId } }
    val currentClip by rememberUpdatedState(clip)
    // From an online list: not looked at yet, or maybe of a kind you don't want to see. Then its picture isn't shown and it doesn't
    // play, until it has been looked at or you ask for it.
    val check = vm.checkOpen(clip)
    val shut = check != ClipCheck.Fine
    val shutNow by rememberUpdatedState(shut)
    // Save button: a ring while the clip is being saved, then the "saved" mark for a moment.
    val queued by vm.queued.collectAsStateWithLifecycle()
    val saveProgress = vm.saveProgress(clip.id, dl, s, queued)
    // Asked for and waiting (for Wi-Fi, a connection, or "Resume"): said on the button, also after the app was left.
    val saveWaits = vm.saveWaits(clip.id, dl, s, queued)
    var wasSaving by remember(clip.id) { mutableStateOf(false) }
    var justSaved by remember(clip.id) { mutableStateOf(false) }
    LaunchedEffect(clip.id, saveProgress != null) { if (saveProgress != null) wasSaving = true }
    LaunchedEffect(clip.id, saved) { if (saved && wasSaving) { justSaved = true; delay(1_800); justSaved = false } }
    // A clip that stays open for a moment counts as opened (paging past it doesn't).
    LaunchedEffect(clip.id, shut) { if (!shut) { delay(2_000); vm.noteOpened(currentClip) } }

    /** The full-screen button. It counts, and is there, only while clips don't fill the screen anyway. */
    var full by remember { mutableStateOf(false) }
    val fullscreen = full && !vm.playerFill
    /** A wide clip shown sideways, so that it takes the whole screen of a phone held upright. */
    var turned by remember { mutableStateOf(false) }
    /** The buttons over a clip that has the screen to itself, and when the screen was last touched. */
    var barsUp by remember { mutableStateOf(true) }
    val used = remember { longArrayOf(0L) }
    var playing by remember { mutableStateOf(true) }
    var firstFrame by remember { mutableStateOf(false) }
    var buffering by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    // The description is closed until it is asked for, for each clip anew. While it is open the buttons stay.
    var told by remember(clip.id) { mutableStateOf(false) }
    var flash by remember { mutableStateOf<ImageVector?>(null) }
    var flashKey by remember { mutableLongStateOf(0L) }
    var currentSource by remember { mutableStateOf(Source.Stream) }
    var retried by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    /** Width and height of what's showing (from the site, else from the video or picture itself); 0 = not known yet. */
    var mediaSize by remember { mutableStateOf(0 to 0) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    /** Where on the screen the clip may be drawn (the screen less a margin, unless it fills the screen). */
    var frame by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    /** Heights of the bar above and the panel below, so the clip sits between them and leaves background to tap. */
    var topBar by remember { mutableStateOf(0) }
    var bottomPanel by remember { mutableStateOf(0) }
    var panelRoom by remember { mutableStateOf(0) }

    val ua = remember { vm.library.prefs.userAgent ?: runCatching { WebSettings.getDefaultUserAgent(ctx) }.getOrDefault("Mozilla/5.0") }
    // Saved files: read straight from the phone. Unsaved clips: stream through a local cache.
    val localFactory = remember { DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx)) }
    val streamFactory = remember {
        val upstream = DefaultDataSource.Factory(ctx, OkHttpDataSource.Factory(RedGifsApi.clientFor(ua)))
        DefaultMediaSourceFactory(
            CacheDataSource.Factory().setCache((ctx.applicationContext as RedGrabApp).streamCache.cache).setUpstreamDataSourceFactory(upstream)
        )
    }
    val exo = remember {
        ExoPlayer.Builder(ctx).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = true
        }
    }
    CountPlaying(exo, app.redgrab.BatteryUse.Kind.Clip)
    var playingQuality by remember { mutableStateOf<Quality?>(null) }
    /** Set when the current item is a picture file (GIF, WebP): shown with the image viewer, not the video player. */
    var imageUri by remember { mutableStateOf<Uri?>(null) }

    fun show(icon: ImageVector) { flash = icon; flashKey = System.nanoTime() }

    val life = LocalLifecycleOwner.current.lifecycle
    // Never started out of sight: a clip that is covered, or loaded while the app is locked or not in front, waits.
    fun mayPlay() = !shutNow && !app.redgrab.AppLock.locked && life.currentState.isAtLeast(Lifecycle.State.RESUMED)
    // What the player holds is the last clip's until the next one is loaded. Was that covered, it isn't to be seen then either: the
    // cover stays, with the next clip's picture on it, until that one has something to show.
    val inPlayer = remember { arrayOfNulls<String>(1) }
    var covered by remember { mutableStateOf<String?>(null) }
    val left = covered != null && covered != clip.id
    fun load(c: Clip, source: Source, url: Uri) {
        currentSource = source
        firstFrame = false
        error = null
        // A RedGifs video played from the site is kept under the clip's own key, whatever its address is today.
        val item = if (source == Source.Stream) app.redgrab.StreamCache.item(c, url) else MediaItem.fromUri(url)
        exo.setMediaSource((if (source == Source.Saved) localFactory else streamFactory).createMediaSource(item))
        exo.prepare()
        exo.playWhenReady = mayPlay()
        inPlayer[0] = currentClip.id
    }
    fun loadCloud(row: app.redgrab.CloudOnlyRow) {
        currentSource = Source.Cloud
        firstFrame = false
        error = null
        exo.setMediaSource(DefaultMediaSourceFactory(app.redgrab.CloudPlay.source(ctx, row)).createMediaSource(app.redgrab.CloudPlay.item(row)))
        exo.prepare()
        exo.playWhenReady = mayPlay()
        inPlayer[0] = currentClip.id
    }
    // What is open doesn't leave the phone meanwhile.
    DisposableEffect(clip.id) { val id = clip.id; vm.library.inUse += id; onDispose { vm.library.inUse -= id } }
    LaunchedEffect(app.redgrab.AppLock.locked) { if (app.redgrab.AppLock.locked) exo.pause() }
    LaunchedEffect(clip.id, shut) {
        if (shut) { covered = clip.id; exo.pause(); return@LaunchedEffect }
        if (covered == clip.id) { covered = null; if (mayPlay()) exo.play() else playing = false }
        // (One that stays covered hasn't been seen.)
        withContext(Dispatchers.IO) { vm.library.markSeen(listOf(clip.id)) }
    }

    // Saved file first (HD, then SD); stream only clips that aren't on the phone.
    LaunchedEffect(clip.id, s.qualities[clip.id], clip.copyFile, s.cloudOnly[clip.id]) {
        retried = false
        position = 0; duration = 0
        mediaSize = if (clip.width > 0 && clip.height > 0) clip.width to clip.height else 0 to 0
        val local = withContext(Dispatchers.IO) { vm.library.localFile(clip) }
        playingQuality = local?.second
        imageUri = null
        val away = if (local == null) s.cloudFile(clip.id) else null
        val shut = if (away != null) app.redgrab.CloudPlay.missing(vm.library.prefs) else null
        if (clip.isImage) {
            exo.stop(); exo.clearMediaItems()
            when {
                local != null -> { currentSource = Source.Saved; error = null; imageUri = local.first }
                away != null && shut == null -> {
                    currentSource = Source.Cloud; error = null; buffering = true
                    withContext(Dispatchers.IO) { runCatching { app.redgrab.CloudPlay.picture(ctx, away) } }
                        .onSuccess { imageUri = Uri.fromFile(it) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; error = "Not loaded: ${it.message}" }
                    buffering = false
                }
                shut != null && (clip.copyFile != null || clip.hd == null) -> { currentSource = Source.Cloud; error = shut }
                // An online GIF that isn't saved yet: shown straight from its site.
                clip.copyFile == null && clip.hd != null -> { currentSource = Source.Stream; error = null; imageUri = Uri.parse(clip.hd) }
                else -> { currentSource = Source.Saved; error = "The file is missing from the save folder." }
            }
            if (covered != clip.id) covered = null
            return@LaunchedEffect
        }
        var c = clip
        if (local == null && away == null && c.hd == null && c.sd == null && !c.isCopy && !c.imported) {
            // A RedGifs clip found on Reddit: only its ID is known until RedGifs is asked.
            exo.stop(); exo.clearMediaItems()
            firstFrame = false; error = null; currentSource = Source.Stream
            c = vm.resolveOnline(c) ?: run {
                error = if (vm.signedIn) "Couldn't get this clip from RedGifs." else "Sign in to RedGifs to play this clip."
                return@LaunchedEffect
            }
        }
        val stream = c.stream?.let(Uri::parse)
        // Nothing to play: the clip before it doesn't go on playing underneath.
        fun none(why: String) { exo.stop(); exo.clearMediaItems(); firstFrame = false; error = why }
        when {
            local != null -> load(c, Source.Saved, local.first)
            away != null && shut == null -> loadCloud(away)
            shut != null && (c.isCopy || c.imported || stream == null) -> { currentSource = Source.Cloud; none(shut) }
            c.isCopy -> none("The edited file is missing from the save folder.")
            c.imported -> none("The file is missing from the save folder.")
            stream != null -> load(c, Source.Stream, stream)
            else -> none("No video available for this clip.")
        }
    }

    // Player callbacks: play state, buffering, first frame, errors (with one automatic retry).
    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            // (Held back by its cover isn't paused: it goes on by itself.)
            override fun onIsPlayingChanged(isPlaying: Boolean) { playing = exo.playWhenReady || shutNow }
            override fun onPlaybackStateChanged(state: Int) { buffering = state == Player.STATE_BUFFERING }
            override fun onRenderedFirstFrame() { firstFrame = true; if (inPlayer[0] == currentClip.id && covered != currentClip.id) covered = null }
            // A clip that plays through and starts again: noted, as a sign of what is watched.
            override fun onPositionDiscontinuity(old: Player.PositionInfo, new: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) vm.noteLooped(currentClip.id)
            }
            override fun onVideoSizeChanged(v: androidx.media3.common.VideoSize) {
                if (v.width > 0 && v.height > 0) mediaSize = (v.width * v.pixelWidthHeightRatio).toInt() to v.height
            }
            override fun onPlayerError(e: PlaybackException) {
                val clip = currentClip
                AppLog.w("Playback error for ${clip.id} (${currentSource}): ${e.errorCodeName}")
                // From the cloud: the reason in words. Only a clip that has a site can be played from somewhere else.
                if (currentSource == Source.Cloud && (retried || clip.isCopy || clip.imported)) {
                    val auth = generateSequence<Throwable>(e) { it.cause }.take(6).firstNotNullOfOrNull { it as? app.redgrab.CloudAuthException }
                    error = auth?.message ?: "Can't play this clip from the cloud (${e.errorCodeName})."
                    return
                }
                if (retried || clip.imported) { error = "Can't play this clip (${e.errorCodeName}). See Log."; return }
                retried = true
                scope.launch {
                    // Saved file unreadable → stream instead. Stream URL expired → fetch a fresh one from the clip's site.
                    val fresh = vm.refreshClip(clip)
                    if (currentClip.id != clip.id) return@launch // you've moved on to another clip
                    val url = if (clip.isCopy) null else (fresh ?: clip).stream
                    if (url != null) load(fresh ?: clip, Source.Stream, Uri.parse(url))
                    else error = "Can't play this clip. See Log."
                }
            }
        }
        exo.addListener(listener)
        onDispose { exo.removeListener(listener) }
    }

    // SFW mode always mutes. When sound is on, keep the phone speaker from blasting (volume guard).
    LaunchedEffect(vm.playMuted, vm.sfw) {
        val muted = vm.playMuted || vm.sfw
        exo.volume = if (muted) 0f else 1f
        if (!muted && vm.volumeGuard) {
            app.redgrab.VolumeGuard.apply(ctx, vm.volumeLimit)?.let {
                android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    DisposableEffect(Unit) {
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        val cb = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removed: Array<out android.media.AudioDeviceInfo>?) {
                // Headphones or Bluetooth just went away: sound would now come out of the speaker.
                if (!(vm.playMuted || vm.sfw) && vm.volumeGuard) {
                    app.redgrab.VolumeGuard.apply(ctx, vm.volumeLimit, afterRouteChange = true)?.let {
                        android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        am?.registerAudioDeviceCallback(cb, android.os.Handler(android.os.Looper.getMainLooper()))
        onDispose { am?.unregisterAudioDeviceCallback(cb) }
    }

    // Progress ticker.
    LaunchedEffect(exo) {
        while (true) {
            position = exo.currentPosition
            duration = exo.duration.takeIf { it > 0 } ?: 0
            delay(200)
        }
    }

    // Pause when the app goes to the background; release when the player closes.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, ev -> if (ev == Lifecycle.Event.ON_PAUSE) exo.pause() }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs); exo.release() }
    }

    // How the clip sits on the screen. Normally it is a larger view laid over the grid: shown
    // whole, with a margin, and the grid you came from stays visible (dimmed) around it; a tap
    // beside the clip takes you back to exactly where you were. With "Fill the screen" on, in full
    // screen and turned sideways every clip has the screen to itself, whatever its shape: no tap closes
    // it, and the sides change clips. With "Fill the screen" on, one that is the same way up as the
    // screen covers all of it (edges cropped); any other is shown whole, on black.
    val aspect = if (mediaSize.second > 0) mediaSize.first.toFloat() / mediaSize.second else 0f
    val screenAspect = if (boxSize.height > 0) boxSize.width.toFloat() / boxSize.height else 0f
    val cover = vm.playerFill && !turned && (aspect == 0f || screenAspect == 0f || (aspect < 1f) == (screenAspect < 1f))
    val frameNow by rememberUpdatedState(frame)
    val scale = if (cover) ContentScale.Crop else ContentScale.Fit

    // Over a clip that has the screen to itself the buttons leave after a moment of playing. A tap anywhere brings them
    // back and does nothing else. They stay while it is paused, failed or covered, while they are used, and while a question or a menu is open.
    val alone = vm.playerFill || fullscreen || turned
    val aloneNow by rememberUpdatedState(alone)
    val still = !playing && !clip.isImage
    val shown = !alone || barsUp || still || error != null
    val shownNow by rememberUpdatedState(shown)
    val reading by rememberUpdatedState(told && vm.playerInfo && clip.description.isNotBlank())
    val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    // (With a screen reader never: once they are gone it finds nothing here, and Android names no time of its own for one.)
    val reader = ctx.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled == true
    val wanted = if (reader) 0L else PlayerBars.ms ?: vm.hideButtonsMs.toLong()
    val stay = androidx.compose.ui.platform.LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(wanted, containsIcons = true, containsText = true, containsControls = true) ?: wanted
    // There for another reason (paused, failed, the smaller view): when that ends they have their time, and don't go at once.
    LaunchedEffect(alone, still, error) { if (!alone || still || error != null) barsUp = true }
    LaunchedEffect(alone, barsUp, still, shut, error, focused, stay, wanted) {
        // (0: they never leave by themselves.)
        if (!alone || !barsUp || still || shut || error != null || !focused || wanted <= 0 || stay > 600_000) return@LaunchedEffect
        used[0] = android.os.SystemClock.uptimeMillis()
        while (true) {
            val left = used[0] + stay - android.os.SystemClock.uptimeMillis()
            if (left > 0) delay(left) else if (seeking != null || reading) delay(500) else break
        }
        barsUp = false
    }

    // Over a clip that has the screen to itself the status and navigation bars go and come with the buttons, or stay away (a setting).
    val immersive = alone && (!shown || !vm.androidBar)
    DisposableEffect(immersive) {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            val ctl = WindowCompat.getInsetsController(window, view)
            if (immersive) {
                ctl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                ctl.hide(WindowInsetsCompat.Type.systemBars())
            } else ctl.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (window != null) WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars()) }
    }

    // Turned until a clip that is the other way up comes, or the clip view closes. Not under the editor.
    val upright = boxSize.height > boxSize.width
    LaunchedEffect(clip.id, aspect) { if (aspect > 0f && aspect <= 1f) turned = false }
    val sidewaysNow = turned && vm.editing == null && vm.editingInfo == null
    DisposableEffect(sidewaysNow) {
        val activity = view.context as? Activity
        // Also with the phone's own rotation switched off; the sensor only picks which side is up.
        if (sidewaysNow) activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { if (sidewaysNow) activity?.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }

    fun back() { if (turned) turned = false else if (fullscreen) full = false else vm.closePlayer() }
    BackHandler { back() }

    // (Past the doubtful ones. Asked again at the step itself: another may have been looked at since this was drawn.)
    val hasPrev = vm.nextInPlayer(-1) != null
    val hasNext = vm.nextInPlayer(1) != null
    fun prev() { if (vm.nextInPlayer(-1) != null) { vm.movePlayer(-1); show(Icons.Default.SkipPrevious) } }
    fun next() { if (vm.nextInPlayer(1) != null) { vm.movePlayer(1); show(Icons.Default.SkipNext) } }
    fun togglePlay() {
        if (shutNow) { vm.showAnyway(currentClip); return } // (nothing happens while it is still being looked at)
        if (clip.isImage) { if (!aloneNow) full = true; barsUp = false; return } // pictures loop by themselves
        // (Also while it is still loading.)
        if (exo.playWhenReady) { exo.pause(); playing = false; show(Icons.Default.Pause) }
        else { exo.play(); playing = true; show(Icons.Default.PlayArrow) }
    }

    // Faint arrows where a tap goes back or on: for a moment when a clip opens and after a tap, then gone.
    var touched by remember { mutableLongStateOf(0L) }
    var arrows by remember { mutableStateOf(true) }
    LaunchedEffect(session.index, touched) { arrows = true; delay(ARROWS_MS); arrows = false }

    val l = look
    // Behind a clip that has the screen to itself: black. House lights: the list behind goes darker while a clip plays, and comes back up when it is paused.
    val lights by androidx.compose.animation.core.animateFloatAsState(
        if (alone) 1f else if (l.mark == ClipMark.Stub && playing && !clip.isImage) 0.9f else 0.6f, androidx.compose.animation.core.tween(600), label = "lights")
    val shelfOrder = remember(s.shelves) { s.shelves.map { it.id } }
    val mark = MarkState(saved, clip.liked, l.band(s.sorted(clip), shelfOrder, clip.liked), copies = 0, number = session.index + 1, length = "", silent = false)
    // Clear of the camera cut-out and of Android's bars. Where those come together with the buttons their place is kept from the start,
    // so that nothing slides away under the finger.
    val edges = if (alone && !vm.androidBar) WindowInsets.safeDrawing else WindowInsets.safeDrawing.union(WindowInsets.systemBarsIgnoringVisibility)
    Box(Modifier.fillMaxSize().onSizeChanged { boxSize = it }.background(Color.Black.copy(alpha = lights))
        .pointerInput(Unit) { awaitPointerEventScope { while (true) { awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial); used[0] = android.os.SystemClock.uptimeMillis() } } }) {
      // The clip's frame: the whole screen when it fills it, otherwise inset so the grid shows around it.
      Box(
        (if (alone) Modifier.fillMaxSize()
        else {
            // Between the bar above and the panel below (neither passes taps on), and clear of both sides,
            // so there is always background left to tap: a good seventh of the width on each side, wide enough for a thumb.
            val d = LocalDensity.current
            val side = with(d) { maxOf(56.dp, (boxSize.width * (if (boxSize.width > boxSize.height) 0.16f else 0.15f)).toDp()) }
            val gap = 16.dp
            val room = with(d) { (boxSize.height * 0.42f).toDp() } // the panel never takes more than this from the clip
            // Sideways there isn't the height to stack bar, clip and panel: the clip takes the height and the
            // panel lies over its lower part, as a see-through band. The sides stay free to tap.
            val sideways = boxSize.width > boxSize.height
            val top = if (sideways) 8.dp else if (topBar == 0) 56.dp else with(d) { topBar.toDp() } + gap
            // The panel's height differs a little from clip to clip (tags, notes); the card keeps the room for the
            // tallest one seen, so it stays the same size as you go through clips.
            if (bottomPanel > panelRoom) panelRoom = bottomPanel
            val bottom = if (sideways) 8.dp else if (panelRoom == 0) 56.dp else minOf(with(d) { panelRoom.toDp() }, room) + gap
            (if (sideways) Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing) else Modifier.fillMaxSize())
                .padding(start = side, end = side, top = top, bottom = bottom)
        })
            .onGloballyPositioned { frame = it.boundsInParent() }
            // The same card for every clip, whatever its shape: the clip is fitted into it and the rest of the
            // card is filled with a dimmed, blurred copy of its picture. So the place to tap never moves.
            .then(if (alone) Modifier else Modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF0B0B0E)))
      ) {
        if (!alone && check != ClipCheck.Waiting) {
            AsyncImage(thumbModel(s, vm.library, clip), null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().blur(24.dp), alpha = 0.35f)
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                PlayerView(c).apply {
                    useController = false
                    setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                    player = exo
                }
            },
            update = {
                it.resizeMode = if (cover) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                // A picture needs no video surface; left in place it would paint the whole screen black behind the picture.
                it.visibility = if (imageUri != null) android.view.View.GONE else android.view.View.VISIBLE
            },
        )

        imageUri?.takeIf { !shut && !left }?.let {
            AsyncImage(it, null, contentScale = scale, modifier = Modifier.fillMaxSize(),
                onSuccess = { ok -> if (ok.result.image.width > 0 && ok.result.image.height > 0) mediaSize = ok.result.image.width to ok.result.image.height })
        }

        // Thumbnail over the (still empty) video surface until the first frame arrives.
        if (!firstFrame && imageUri == null && !shut && !left) {
            AsyncImage(thumbModel(s, vm.library, clip), null, contentScale = scale, modifier = Modifier.fillMaxSize())
        }
        // Over whatever the video would show: nothing while it is looked at, a blurred picture when it is doubtful (dark enough for the words on it, however bright it is).
        if (shut || left) Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0E))) {
            if (!shut) AsyncImage(thumbModel(s, vm.library, clip), null, contentScale = scale, modifier = Modifier.fillMaxSize())
            else if (check != ClipCheck.Waiting) AsyncImage(thumbModel(s, vm.library, clip), null, contentScale = scale, modifier = Modifier.fillMaxSize().blur(36.dp), alpha = 0.33f)
        }
      }

        // Gesture layer. While the buttons are hidden a tap anywhere only brings them back. Else, on the clip: left quarter =
        // previous, right quarter = next, middle = play/pause.
        // Beside the clip (only in the smaller view over the grid): close. Swipe sideways to navigate, down to close.
        Box(
            Modifier.fillMaxSize()
                .pointerInput(session.index, session.ids.size) {
                    detectTapGestures { o ->
                        val w = size.width.toFloat()
                        val f = frameNow
                        // The card is the clip's place whatever the clip's own shape: a tap on it is for the clip,
                        // a tap beside it closes.
                        val onClip = aloneNow || f.isEmpty || f.contains(o)
                        touched = System.nanoTime()
                        when {
                            !onClip -> vm.closePlayer()
                            !shownNow -> barsUp = true
                            o.x < w * 0.25f -> prev()
                            o.x > w * 0.75f -> next()
                            else -> { barsUp = true; togglePlay() }
                        }
                    }
                }
                .pointerInput(session.index, session.ids.size) {
                    var dx = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { dx = 0f },
                        onDragEnd = { if (dx > 120) prev() else if (dx < -120) next() },
                    ) { _, d -> dx += d }
                }
                .pointerInput(Unit) {
                    var dy = 0f
                    detectVerticalDragGestures(
                        onDragStart = { dy = 0f },
                        onDragEnd = { if (dy > size.height * 0.12f) vm.closePlayer() },
                    ) { _, d -> dy += d }
                },
        )

        if (boxSize.width > 0) {
            // Each in the middle of the part of the clip that takes its tap (see above). They take none themselves.
            val quarter = boxSize.width * 0.25f
            val card = if (alone || frame.isEmpty) androidx.compose.ui.geometry.Rect(0f, 0f, boxSize.width.toFloat(), boxSize.height.toFloat()) else frame
            SideArrow(arrows && shown && hasPrev, Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Tap here for the previous clip", (card.left + quarter) / 2, card.center.y)
            SideArrow(arrows && shown && hasNext, Icons.AutoMirrored.Filled.KeyboardArrowRight, "Tap here for the next clip", (card.right + boxSize.width - quarter) / 2, card.center.y)
        }

        if (shut && check != ClipCheck.Waiting) Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(check.why?.text.orEmpty(), color = Color.White, fontWeight = FontWeight.SemiBold)
            PillButton(Icons.Default.Visibility, "Show it", Color.White.copy(alpha = 0.15f)) { vm.showAnyway(clip) }
        } else if (shut || buffering && error == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center).size(48.dp).then(if (shut) Modifier.semantics { contentDescription = "Not looked at yet" } else Modifier), color = Color.White, strokeWidth = 3.dp)
        }
        error?.takeIf { !shut }?.let {
            Column(Modifier.align(Alignment.Center).background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(12.dp)).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(it, color = Color.White)
                if (!clip.isImage) androidx.compose.material3.TextButton(onClick = { error = null; exo.prepare(); exo.playWhenReady = true }, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text("Try again") }
            }
        }
        // Brief feedback icon for taps.
        LaunchedEffect(flashKey) { if (flash != null) { delay(550); flash = null } }
        AnimatedVisibility(flash != null, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.size(84.dp).background(Color.Black.copy(alpha = 0.45f), CircleShape), contentAlignment = Alignment.Center) {
                flash?.let { Icon(it, null, tint = Color.White, modifier = Modifier.size(48.dp)) }
            }
        }
        if (!playing && flash == null && error == null && !buffering && imageUri == null && !shut) {
            Icon(Icons.Default.PlayArrow, "Paused", tint = Color.White.copy(alpha = 0.8f),
                modifier = Modifier.align(Alignment.Center).size(72.dp))
        }

        // A thin accent line marks anything that's streaming rather than playing from the phone.
        if (currentSource != Source.Saved && error == null && shown) {
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(3.dp).background(RgRed))
        }

        AnimatedVisibility(shown, Modifier.align(Alignment.TopCenter), enter = fadeIn(QUICK), exit = fadeOut(QUICK)) {
            // Top bar.
            Row(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                    // Clear of the camera cut-out now that the status bar is hidden. Taps on the bar itself, and on the place of Android's, do nothing.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .windowInsetsPadding(edges.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .onSizeChanged { topBar = it.height }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = vm::closePlayer) { Icon(Icons.Default.Close, "Close", tint = Color.White) }
                // Previous and next sit beside the count, so the sides of the screen are free: a tap there only goes back.
                IconButton(onClick = { prev() }, enabled = hasPrev, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous clip", tint = Color.White.copy(alpha = if (hasPrev) 1f else 0.3f))
                }
                Text("${session.index + 1} / ${session.ids.size}", color = Color.White, style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = { next() }, enabled = hasNext, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next clip", tint = Color.White.copy(alpha = if (hasNext) 1f else 0.3f))
                }
                Spacer(Modifier.weight(1f))
                if (!clip.isImage) IconButton(onClick = { vm.muteForNow(!vm.playMuted) }) {
                    Icon(if (vm.playMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        if (vm.playMuted) "Unmute" else "Mute", tint = Color.White)
                }
                if (!turned) IconButton(onClick = { vm.changePlayerFill(!vm.playerFill) }) {
                    Icon(if (vm.playerFill) Icons.Default.FitScreen else Icons.Default.ZoomOutMap,
                        if (vm.playerFill) "Show the whole clip" else "Fill the screen", tint = Color.White)
                }
                // Details (size, site, description, which qualities are saved) are a tap away, not always in the way.
                IconButton(onClick = { vm.changePlayerInfo(!vm.playerInfo) }) {
                    Icon(if (vm.playerInfo) Icons.Default.Info else Icons.Outlined.Info, if (vm.playerInfo) "Hide details" else "Show details", tint = if (vm.playerInfo) RgRed else Color.White)
                }
                if (!turned && !vm.playerFill) IconButton(onClick = { full = !full; barsUp = !full }) {
                    Icon(if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen, if (fullscreen) "Leave full screen" else "Full screen", tint = Color.White)
                }
            }
        }
        // Never over the bar above, however much there is to say.
        AnimatedVisibility(shown, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(edges.only(WindowInsetsSides.Top)).padding(top = with(LocalDensity.current) { topBar.toDp() }),
            enter = fadeIn(QUICK), exit = fadeOut(QUICK)) {
          Column {
            // Within reach of the thumb. A wide clip on an upright screen: sideways it takes all of it. And the way back, where Android's bar stays away.
            val turns = turned || (aspect > 1f && upright)
            val ownBack = alone && !vm.androidBar
            // (Right beside them a tap does nothing: they lie over the side that goes on.)
            if (turns || ownBack) Row(Modifier.align(Alignment.End).pointerInput(Unit) { detectTapGestures { } }
                .windowInsetsPadding(edges.only(WindowInsetsSides.Horizontal)).padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (turns) RoundButton(Icons.Default.ScreenRotation, if (turned) "Turn upright" else "Turn sideways") { turned = !turned; barsUp = !turned }
                if (ownBack) RoundButton(Icons.AutoMirrored.Filled.ArrowBack, "Back") { back() }
            }
            // Bottom panel: info, tags, progress, actions.
            Column(
                Modifier.fillMaxWidth()
                    // Over the grid the panel is solid, so what lies behind doesn't show through the text; over a clip that fills the screen it fades in.
                    .background(if (alone) Brush.verticalGradient(0f to Color.Transparent, 0.2f to Color.Black.copy(alpha = 0.5f), 1f to Color.Black.copy(alpha = 0.85f)) else SolidColor(Color(0xF20B0B0E)))
                    .onSizeChanged { bottomPanel = it.height }
                    // Clear of the camera cut-out when the phone is held sideways. Where Android's bar is about to come a tap does nothing either.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .windowInsetsPadding(edges.only(WindowInsetsSides.Horizontal))
                    .windowInsetsPadding(if (alone && !vm.androidBar) WindowInsets.navigationBars else WindowInsets.navigationBarsIgnoringVisibility)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                val info = vm.playerInfo
                // Over a clip that has the screen to itself the name and the tags are part of the details, so that less of it is covered (a setting).
                val named = info || !alone || vm.namesOnClip
                // (Sideways, with the details and large letters, there isn't the height for all of it: then this part scrolls and the buttons stay.)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (info || (named && clip.user.isNotEmpty())) Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (clip.user.isNotEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clickable {
                                    vm.fromPlayer { if (goOnline) vm.openPerformerOnline(clip.user, clipSite) else vm.browse(Facet(Facet.Kind.Performer, clip.user)) }
                                }) {
                                ClipBand(mark)
                                Text(clip.user, color = Color.White, fontWeight = FontWeight.SemiBold)
                                // Night atlas: the clip's star beside its name.
                                if (l.mark == ClipMark.Dot && !clip.isCopy) ClipSign(mark) {}
                            }
                        }
                        if (info) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                          Text(
                            buildString {
                                // Some sites don't say how long a clip is; the length is left out then.
                                listOfNotNull(
                                    if (clip.isImage) clip.fileExt.uppercase() else if (clip.duration > 0 || !online) Format.duration(clip.duration) else null,
                                    if (clip.width <= 0) null else if (clip.isImage) "${clip.width}×${clip.height}" else "${clip.height}p",
                                    "no sound".takeIf { !clip.hasAudio && !clip.isImage },
                                    "%,d views".format(clip.views).takeIf { clip.views > 0 },
                                    // From "Discover": what it was picked for.
                                    vm.discoverWhy[clip.id]?.let { "for $it" },
                                ).joinTo(this, " · ")
                            },
                            color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp,
                          )
                          if (clip.description.isNotBlank()) Row(Modifier.clip(l.chip).clickable(onClickLabel = if (told) "Hide" else "Show") { told = !told }.background(Color.White.copy(alpha = 0.15f)).padding(start = 8.dp, end = 4.dp),
                              verticalAlignment = Alignment.CenterVertically) {
                              Text("Description", color = Color.White, fontSize = 12.sp, maxLines = 1)
                              Icon(if (told) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null, tint = Color.White, modifier = Modifier.size(16.dp))
                          }
                        }
                        if (info && told) Text(clip.description, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    // The theme's own mark, or the same status icon as the grids: heart / bookmark / globe, green and filled once saved.
                    if (!clip.isCopy && l.mark != ClipMark.Dot) ClipSign(mark) {
                        SourceIcon(liked = clip.liked, inCollection = clip.colIds.isNotEmpty(), saved = saved, size = 24.dp, imported = "Imported" in clip.sources, unliked = Clip.UNLIKED in clip.sources)
                    }
                }
                // RedGifs can be asked: the niches can be followed and open as lists there.
                val rgOnline = vm.canBrowseOnline(OnlineSource.RedGifs)
                val fromNiche = (vm.discover.feed as? Feed.Niche)?.takeIf { rgOnline && cameFromFeed }?.name
                LaunchedEffect(rgOnline, clip.niches.isNotEmpty() || fromNiche != null) { if (rgOnline && (clip.niches.isNotEmpty() || fromNiche != null)) vm.loadFollowedNiches() }
                if (named && (clip.tags.isNotEmpty() || clip.niches.isNotEmpty() || clip.cols.isNotEmpty() || fromNiche != null)) {
                    // The niche whose list this clip was opened from stands first, also when the clip doesn't name it. What you follow comes after what you don't:
                    // as it was when the clip was opened, so that nothing moves away under the finger that follows it.
                    val niches = listOfNotNull(fromNiche) + clip.niches.filter { !it.equals(fromNiche, true) }
                    val labels = remember(clip.id, niches, clip.tags, vm.discover.nichesLoaded) {
                        clipLabels(niches.map { ClipLabel(it, true, vm.library.nicheId(it)) } + clip.tags.map { ClipLabel(it, false) }) { if (it.niche) it.nicheId != null && vm.follows(it.nicheId) else vm.followsTag(it.name) }
                    }
                    // (Each clip's from its beginning.)
                    key(clip.id) { Row(Modifier.padding(top = 4.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        // The collections it is in first, then its niches (RedGifs communities) and tags. (Last the one that every saved clip goes into.)
                        val own = s.sorted(clip)
                        @Composable fun Shelves(of: List<app.redgrab.Shelf>) = of.forEach { shelf ->
                            // Spines: in the colour of the collection's band.
                            Text(shelf.name, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                                modifier = Modifier.clip(l.chip).background((l.band(setOf(shelf.id), shelfOrder, false) ?: RgRed).copy(alpha = 0.55f))
                                    // A collection that is also on RedGifs opens there; one made in the app only is your clips in it.
                                    .clickable { vm.fromPlayer { shelf.rgId?.takeIf { vm.canBrowseOnline(OnlineSource.RedGifs) }?.let { vm.openCollectionOnline(it, shelf.name) } ?: vm.browse(Facet(Facet.Kind.Collection, shelf.id)) } }
                                    .padding(horizontal = 8.dp, vertical = 4.dp))
                        }
                        Shelves(s.shelves.filter { it.id in own })
                        labels.forEach { (n, niche, nicheId) ->
                            if (niche) {
                                // Follow it from here: on RedGifs, so "Following" changes with it. (Not before the list of followed niches is read.)
                                val canFollow = nicheId != null && rgOnline && vm.discover.nichesLoaded
                                val following = nicheId != null && vm.follows(nicheId)
                                Row(Modifier.clip(l.chip).background(RgPurple.copy(alpha = if (following) 0.35f else 0.7f)), verticalAlignment = Alignment.CenterVertically) {
                                    Text(if (canFollow) n else "◆ $n", color = Color.White, fontSize = 12.sp, maxLines = 1,
                                        // (A niche of your own has no list on RedGifs: your clips of it.)
                                        modifier = Modifier.clickable { vm.fromPlayer { if (rgOnline && nicheId != null) vm.openNicheOnline(n) else vm.browse(Facet(Facet.Kind.Niche, n)) } }
                                            .padding(start = 8.dp, end = if (canFollow) 4.dp else 8.dp, top = 4.dp, bottom = 4.dp))
                                    if (canFollow) Icon(if (following) Icons.Default.Check else Icons.Default.Add, if (following) "Unfollow $n" else "Follow $n", tint = Color.White,
                                        modifier = Modifier.clickable(enabled = nicheId !in vm.followBusy) { vm.toggleFollowNamed(n) }.padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp).size(16.dp))
                                }
                            } else Row(Modifier.clip(l.chip).background(Color.White.copy(alpha = 0.15f)).clickable { vm.fromPlayer { if (goOnline) vm.searchOnline(n, clipSite) else vm.browse(Facet(Facet.Kind.Tag, n)) } }
                                .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(n, color = Color.White, fontSize = 12.sp, maxLines = 1)
                                if (vm.followsTag(n)) Icon(Icons.Default.Check, "Following", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(start = 4.dp).size(14.dp))
                            }
                        }
                        Shelves(s.shelves.filter { it.id in clip.cols && it.id !in own })
                    } }
                }
                }
                val frac = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
                if (!clip.isImage) Slider(
                    value = seeking ?: frac,
                    onValueChange = { seeking = it },
                    onValueChangeFinished = { seeking?.let { exo.seekTo((it * duration).toLong()) }; seeking = null },
                    colors = SliderDefaults.colors(thumbColor = RgRed, activeTrackColor = RgRed, inactiveTrackColor = Color.White.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth().height(28.dp),
                )
                s.failures[clip.id]?.let { f ->
                    Row(Modifier.padding(bottom = 6.dp).clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.5f)).padding(start = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.ErrorOutline, null, tint = if (f.dead) Color.White.copy(alpha = 0.7f) else RgAmber, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(if (f.dead) "${f.reason}. Not downloaded again."
                            else "Download failed: ${f.reason}" + (if (f.attempts > 1) " (${f.attempts} tries)" else "") +
                                (if (f.gaveUp) ". No more automatic retries." else ""),
                            color = Color.White, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        androidx.compose.material3.TextButton(onClick = { vm.retryFailed(listOf(clip.id)) }, colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = Color.White)) { Text(if (f.dead) "Check again" else "Retry") }
                    }
                }
                // Where it's playing from and which qualities are saved (tap a missing one to save it). Part of the details.
                val have = s.qualities[clip.id] ?: emptySet()
                // What its files take on the phone, once the save folder has been measured.
                val onPhone = listOfNotNull(s.size(clip.id).takeIf { it > 0 }?.let(Format::size), s.place(clip)).joinToString(" · ").ifEmpty { null }
                // Deleted on its site since it was saved. (Where else it is, the line says itself.)
                val removed = "Removed online".takeIf { s.has(clip.id) && !clip.isCopy && !app.redgrab.StillOnline.ownFile(clip) && s.reach(clip) == false }
                if (info) Row(Modifier.padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (clip.isCopy) {
                        Text(listOfNotNull("Edited copy", clip.copyNote, onPhone).joinToString(" · "), color = RgPurple.copy(alpha = 0.95f), fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    } else if (clip.imported || OnlineSource.keepsOwnFile(clip)) {
                        // Where it's from ("Imported", or the site a picture was saved from), then the file once it's on the phone.
                        Text(listOfNotNull(clip.sources.firstOrNull() ?: "Imported", clip.copyFile?.substringAfterLast('/'), onPhone, removed).joinToString(" · "),
                            color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    } else {
                        for (q in listOf(Quality.HD, Quality.SD)) {
                            val isSaved = q in have
                            val available = clip.url(q) != null
                            QualityChip(q, isSaved, available, downloading = dl.running && dl.currentId == clip.id) {
                                if (!isSaved && available) { if (online) vm.saveOnline(clip, q) else vm.downloadQuality(clip.id, q) }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            listOfNotNull(when {
                                currentSource == Source.Cloud -> "Playing from the cloud"
                                currentSource == Source.Stream -> "Streaming from ${OnlineSource.of(clip.id).label}"
                                playingQuality == Quality.LEGACY -> "Playing saved file"
                                playingQuality != null -> "Playing saved ${playingQuality!!.label}"
                                else -> null
                            }, onPhone, removed).joinToString(" · "),
                            color = Color.White.copy(alpha = 0.6f), fontSize = 11.sp,
                        )
                    }
                }
                // An edit whose original isn't on the phone (any more): from the cloud, or its site.
                if (info && clip.id in s.saved) {
                    val original by androidx.compose.runtime.produceState<app.redgrab.Original?>(null, clip.id, s.sizes[clip.id], s.saved, vm.gettingOriginal) {
                        value = withContext(Dispatchers.IO) { vm.library.originalOf(clip) }
                    }
                    if (original != null) {
                        val busy = vm.gettingOriginal != null
                        Text(if (vm.gettingOriginal == clip.id) "Getting the original…" else "Get the original", color = Color.White, fontSize = 12.sp, maxLines = 1,
                            modifier = Modifier.padding(bottom = 6.dp).clip(l.chip).background(Color.White.copy(alpha = 0.15f))
                                .clickable(enabled = !busy) { vm.getOriginal(clip) }.padding(horizontal = 12.dp, vertical = 5.dp))
                    }
                }
                // The clip's versions, when it has edited copies: the original first, then the copies as they were made.
                // The one that is picked plays, and is what WhatsApp gets.
                if (versions.size > 1) Row(Modifier.padding(bottom = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    var n = 0
                    versions.forEach { v ->
                        val label = if (v.isCopy) "Edit ${++n}" else "Original"
                        val on = v.id == clip.id
                        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1,
                            modifier = Modifier.clip(l.chip).background(if (on) RgPurple else Color.White.copy(alpha = 0.15f))
                                .semantics { selected = on }
                                .clickable(enabled = !on) { vm.showVersion(v.id) }.padding(horizontal = 12.dp, vertical = 5.dp))
                    }
                }
                // From an online list: what about it you don't want to see. A clip you saved is yours, and one from what was hidden is hidden
                // already: they are asked about only when that was the picture check's doing, which may have been wrong.
                val asks = !clip.isCopy && if (session.browsed && !s.has(clip.id)) vm.canDislike(clip) else (session.leftOut || session.browsed && vm.canDislike(clip)) && vm.calledFor(clip) != null
                val large = LocalDensity.current.fontScale > 1.2f
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Save → ring with the progress → "Saved". A saved video then offers Edit; pictures can't be trimmed.
                    // "Saved" stays and opens where the clip belongs; holding Save asks first, whatever the setting.
                    SaveButton(saveProgress, saved, waits = saveWaits, kept = OnlineSource.of(clip.id).label.takeIf { clip.id in s.keptOnline }, cloud = clip.id in s.cloudOnly, toCloud = vm.goesToCloud(clip.id), onWaits = { vm.queuedTapped(clip.id) }, onDone = { vm.organise(clip) }, onLong = if (online) ({ vm.saveOnline(clip, ask = true) }) else null) {
                        if (online) vm.saveOnline(clip) else vm.downloadShown(clip.id)
                    }
                    PillButton(Icons.AutoMirrored.Filled.Send, if (vm.sharing) "Preparing…" else if (vm.subtracktThere) "Send" else "WhatsApp", Color.White.copy(alpha = 0.15f), bare = (large || saved && asks) && !vm.sharing) {
                        vm.shareToWhatsApp(clip)
                    }
                    // The others share the room that is left, so that none of them falls off a narrow screen.
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(if (upright) 0.dp else 8.dp, Alignment.End)) {
                    if (saved && !clip.isImage && !clip.isCopy) IconButton(onClick = { vm.openEditor(clip) }, modifier = Modifier.weight(1f, fill = false).size(42.dp)) {
                        Icon(Icons.Default.ContentCut, "Edit", tint = Color.White)
                    }
                    if (clip.isCopy) {
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.DeleteOutline, "Delete edited copy", tint = Color.White) }
                    } else {
                        if (asks) IconButton(onClick = { vm.askDislike(clip) }, modifier = Modifier.weight(1f, fill = false).size(42.dp)) {
                            Icon(Icons.Default.ThumbDown, "Dislike", tint = Color.White)
                        }
                        // Opened from what was hidden ([openHidden]): it was wrong about this one.
                        if (session.leftOut && clip.id in vm.discover.out) IconButton(onClick = { vm.showAnyway(clip); vm.say("Back in the list") }, modifier = Modifier.weight(1f, fill = false).size(42.dp)) {
                            Icon(Icons.Default.Visibility, "Show in the list", tint = Color.White)
                        }
                        // Related: RedGifs' own "more like this" list for the clip, shown in Discover.
                        if (!clip.imported && !clip.isImage && OnlineSource.of(clip.id) == OnlineSource.RedGifs) IconButton(onClick = { vm.fromPlayer { vm.openRelated(clip) } }, modifier = Modifier.weight(1f, fill = false).size(42.dp)) {
                            Icon(Icons.Default.DynamicFeed, "Related clips", tint = Color.White)
                        }
                        // (Where there is no room for it: it is there in the Saved tab.)
                        if (!online && !(large && session.leftOut)) IconButton(onClick = { vm.editInfo(listOf(clip.id)) }, modifier = Modifier.weight(1f, fill = false).size(42.dp)) {
                            Icon(Icons.Default.EditNote, "Edit info", tint = Color.White)
                        }
                        if (saved) IconButton(onClick = { vm.requestDelete(listOf(clip.id)) }, modifier = Modifier.weight(1f, fill = false).size(42.dp)) {
                            Icon(Icons.Default.DeleteOutline, "Delete", tint = Color.White)
                        }
                    }
                    }
                }
            }
          }
        }
    }

    if (confirmDelete) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this edited copy?") },
            text = { Text("${clip.copyFile} is deleted from the save folder. The original clip isn't affected.") },
            confirmButton = { androidx.compose.material3.TextButton(onClick = { confirmDelete = false; vm.deleteCopy(clip) }) { Text("Delete") } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/**
 * HD/SD indicator: the icon alone. Filled green = saved; white with a small download arrow =
 * available, tap to save it; faded = RedGifs has no file in that quality.
 */
@Composable
private fun QualityChip(q: Quality, saved: Boolean, available: Boolean, downloading: Boolean, onClick: () -> Unit) {
    val icon = if (q == Quality.SD) Icons.Outlined.Sd else Icons.Outlined.Hd
    val desc = when { saved -> "${q.label} saved"; available -> "Save in ${q.label}"; else -> "No ${q.label} version" }
    // Plain icon, no background: green = saved, white with a small arrow = tap to save, faded = not offered.
    Box(Modifier.clip(RoundedCornerShape(8.dp)).clickable(enabled = !saved && available && !downloading, onClick = onClick).padding(2.dp)) {
        Icon(icon, desc, tint = if (saved) RgGreen else Color.White.copy(alpha = if (available) 1f else 0.35f), modifier = Modifier.size(28.dp))
        if (!saved && available) Icon(Icons.Default.ArrowDownward, null, tint = Color.White,
            modifier = Modifier.size(11.dp).align(Alignment.BottomEnd))
    }
}

/**
 * The Save button. [progress]: null = not saving, -1 = saving with no known size (a spinning
 * ring), 0..1 = how far (the ring fills). [done] = the clip is on the phone. [waits] = asked for and
 * in the queue while nothing is being saved: "Queued", and a tap ([onWaits]) says what it waits for. [kept]: the site
 * that alone has the clip's file.
 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun SaveButton(progress: Float?, done: Boolean, waits: Boolean = false, kept: String? = null, cloud: Boolean = false, toCloud: Boolean = false, onWaits: () -> Unit = {}, onDone: () -> Unit, onLong: (() -> Unit)?, onClick: () -> Unit) {
    val busy = progress != null && !done
    val queued = waits && !done && !busy
    // Kept online or in the cloud only: said quietly; a tap saves it to the phone after all.
    val online = (kept != null || cloud) && !done && !busy && !queued
    val shown by androidx.compose.animation.core.animateFloatAsState((progress ?: 0f).coerceIn(0f, 1f), label = "save")
    // A theme with a pale accent of its own sets the button in its dark ink; on the app's red it stays white.
    val ink = if (done || busy || queued || online || look.mark == ClipMark.Classic) Color.White else MaterialTheme.colorScheme.onPrimary
    Row(
        // The main button of the clip view: in the app's red until the clip is saved.
        Modifier.clip(look.chip).background(if (done || busy || queued || online) Color.White.copy(alpha = 0.15f) else RgRed)
            .combinedClickable(enabled = !busy, onLongClick = onLong.takeIf { !done && !queued }, onClick = if (done) onDone else if (queued) onWaits else onClick).padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.animation.Crossfade(if (done) 2 else if (busy) 1 else if (queued) 3 else if (online) 4 else 0, label = "save icon") { state ->
            Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                when (state) {
                    2 -> Icon(Icons.Default.CheckCircle, null, tint = RgGreen, modifier = Modifier.size(18.dp))
                    1 -> if (progress != null && progress >= 0f)
                        CircularProgressIndicator(progress = { shown }, modifier = Modifier.size(18.dp), color = Color.White,
                            strokeWidth = 2.dp, trackColor = Color.White.copy(alpha = 0.25f))
                    else CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                    3 -> Icon(Icons.Default.Schedule, null, tint = ink, modifier = Modifier.size(18.dp))
                    4 -> Icon(if (cloud) Icons.Default.CloudDone else Icons.Default.Cloud, null, tint = ink, modifier = Modifier.size(18.dp))
                    else -> Icon(if (toCloud) Icons.Default.CloudUpload else Icons.Default.Download, null, tint = ink, modifier = Modifier.size(18.dp))
                }
            }
        }
        Spacer(Modifier.width(5.dp))
        Text(when { done -> "Saved"; busy && progress != null && progress >= 0f -> "%d%%".format((shown * 100).toInt()); busy -> "Saving"; queued -> "Queued"; online -> if (cloud) "In my cloud" else "On $kept"; else -> "Save" },
            color = ink, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1)
    }
}

/** [bare]: the icon alone, for large letters: the buttons beside it need the room. */
@Composable
private fun PillButton(icon: ImageVector, label: String, bg: Color, bare: Boolean = false, onClick: () -> Unit) {
    // House lights: a stub to tear off, the icon on the short end of the perforation.
    val stub = !bare && look.mark == ClipMark.Stub
    Row(
        Modifier.clip(look.chip).background(bg).clickable(onClick = onClick)
            .then(if (stub) Modifier.perforated(33.dp, Color.White.copy(alpha = 0.55f)) else Modifier).padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, label.takeIf { bare }, tint = Color.White, modifier = Modifier.size(if (bare) 24.dp else 16.dp))
        if (!bare) {
            Spacer(Modifier.width(if (stub) 13.dp else 5.dp))
            Text(label, color = Color.White, fontWeight = FontWeight.Medium, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A round button over the clip itself, above the panel. */
@Composable
private fun RoundButton(icon: ImageVector, what: String, onClick: () -> Unit) =
    // (With a size of its own: else only the middle 40 dp of the circle take a tap, and its rim is the clip's right side, "next".)
    IconButton(onClick, Modifier.size(48.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)) { Icon(icon, what, tint = Color.White) }

/** For the emulator test, which needs longer than anybody would set: how long the buttons stay, instead of the setting. */
internal object PlayerBars { var ms by mutableStateOf<Long?>(null) }

/** The buttons over a clip come and go almost at once. */
private val QUICK = androidx.compose.animation.core.tween<Float>(90)

/** How long the arrows at the sides of a clip stay. */
private const val ARROWS_MS = 2_000L
private val ARROW = 36.dp

/** A see-through arrow with its middle at [x], [y] (pixels). */
@Composable
private fun SideArrow(shown: Boolean, icon: ImageVector, what: String, x: Float, y: Float) {
    val half = with(LocalDensity.current) { ARROW.toPx() / 2 }
    AnimatedVisibility(shown, Modifier.offset { androidx.compose.ui.unit.IntOffset((x - half).toInt(), (y - half).toInt()) }, enter = fadeIn(QUICK), exit = fadeOut(QUICK)) {
        Box(Modifier.size(ARROW).background(Color.Black.copy(alpha = 0.22f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, what, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(28.dp))
        }
    }
}

/** A niche or a tag that stands under a clip. [nicheId]: of a niche that RedGifs has. */
internal data class ClipLabel(val name: String, val niche: Boolean, val nicheId: String? = null)

/** In the order they stand there: what you don't follow first, then what you follow, each as it came. */
internal fun clipLabels(all: List<ClipLabel>, follows: (ClipLabel) -> Boolean): List<ClipLabel> = all.partition { !follows(it) }.let { (new, known) -> new + known }
