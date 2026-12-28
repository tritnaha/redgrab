package app.redgrab

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.webkit.WebSettings
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class RedGrabApp : Application(), SingletonImageLoader.Factory {

    /** What was played from a site, so a replay doesn't download again; its size is set in Settings ([StreamCache]). */
    val streamCache by lazy { StreamCache(this, library.prefs.streamCacheMb * 1024L * 1024L) }

    lateinit var library: Library
        private set

    /** The browser's own user agent, for when no RedGifs sign-in has stored one. */
    private val defaultUserAgent by lazy { runCatching { WebSettings.getDefaultUserAgent(this) }.getOrDefault("Mozilla/5.0") }

    /** User agent for requests: the one RedGifs sign-in used when there is one. */
    val userAgent: String get() = library.prefs.userAgent ?: defaultUserAgent

    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        Traffic.load(this)
        BatteryUse.install(this)
        library = Library(this)
        AppLock.install(this, library.prefs)
        runCatching { SyncWorker.schedule(this) }
        runCatching { RenewWorker.schedule(this) }
        runCatching { UpdateWorker.schedule(this) }
        // A move or export that was cut short carries on.
        runCatching { StorageJob.resume(this) }
        // So does a backup or restore; with backing up as you save on, changes are watched for.
        runCatching { BackupJob.resume(this) }
        runCatching { AutoUpload.schedule(this); AutoUpload.install(this) }
        // Remove leftover WhatsApp share copies from earlier sessions.
        Thread { runCatching { WhatsAppShare.cleanUp(this) } }.start()
        getSystemService(NotificationManager::class.java).apply {
            // Neither kind is shown on the lock screen (see Notices).
            createNotificationChannel(NotificationChannel(CH_PROGRESS, "Progress", NotificationManager.IMPORTANCE_LOW)
                .apply { lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET })
            createNotificationChannel(NotificationChannel(CH_DONE, "Finished", NotificationManager.IMPORTANCE_DEFAULT)
                .apply { lockscreenVisibility = android.app.Notification.VISIBILITY_SECRET })
        }
    }

    /** Thumbnails load through the same client and user agent as the API. */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val ua = userAgent
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { RedGifsApi.clientFor(ua) }))
                // GIFs and WebPs (imported, or from sex.com) play animated.
                add(coil3.gif.AnimatedImageDecoder.Factory())
            }
            .diskCache { DiskCache.Builder().directory(cacheDir.resolve("thumbs")).maxSizeBytes(200L * 1024 * 1024).build() }
            .crossfade(true)
            .build()
    }

    companion object {
        /** Whether the app's main screen is on display, for whoever waits for it. */
        val front = kotlinx.coroutines.flow.MutableStateFlow(false)
        /** True while the app's main screen is on display; an update isn't installed under your hands. */
        var inFront: Boolean get() = front.value; set(v) { front.value = v }
        const val CH_PROGRESS = "progress"
        const val CH_DONE = "done"
    }
}

val Context.library: Library get() = (applicationContext as RedGrabApp).library
val Context.userAgent: String get() = (applicationContext as RedGrabApp).userAgent
val Context.streamCache: StreamCache get() = (applicationContext as RedGrabApp).streamCache
