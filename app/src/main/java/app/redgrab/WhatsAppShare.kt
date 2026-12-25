package app.redgrab

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Sends clips to WhatsApp: the intent is addressed to the WhatsApp package explicitly, so Android
 * never shows the general share sheet and no other app can receive it. ([SubtracktShare] is the one other place clips go.)
 * Works inside Secure Folder as long as WhatsApp is installed there too (same profile).
 *
 * Clips are handed over as copies in the app's private cache through the app's own
 * FileProvider. That works no matter where the save folder is, and WhatsApp only ever gets
 * access to exactly those files. Copies are removed after a few hours.
 */
/** The blurred copy couldn't be made; nothing is sent then. */
/** The message says what the phone's decoder or encoder answered, when it was one of them. */
class BlurFailed(cause: Throwable) : Exception("Couldn't blur the clip: ${PreviewMaker.why(cause)}", cause)
/** The copy without sound couldn't be made; nothing is sent then. */
class MuteFailed(cause: Throwable) : Exception("Couldn't mute the clip: ${cause.message}", cause)

/**
 * One clip of a send: without its sound, opening on a blur of its first picture, and, after "Edit", the
 * edited version that goes in its place this once ([edited], with [note] saying what was done).
 * Pictures go as they are, whatever the switches say.
 */
data class ShareItem(val clip: Clip, val mute: Boolean = true, val blur: Boolean = true, val edited: File? = null, val note: String? = null)

object WhatsAppShare {
    val PACKAGES = mapOf("com.whatsapp" to "WhatsApp", "com.whatsapp.w4b" to "WhatsApp Business")
    const val MAX_CLIPS = 30
    private const val KEEP_MS = 6 * 60 * 60 * 1000L

    /** Installed WhatsApp variants in this profile, package → label. */
    fun installed(ctx: Context): Map<String, String> = PACKAGES.filterKeys { pkg ->
        runCatching { ctx.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)
    }

    /** Removes share copies older than a few hours (never one WhatsApp might still be reading). */
    fun cleanUp(ctx: Context) {
        val cutoff = System.currentTimeMillis() - KEEP_MS
        File(ctx.cacheDir, "share").listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
    }

    /**
     * Makes a shareable copy of each clip: its edited version when there is one, else from the saved file,
     * else a temporary download. Returns content URIs WhatsApp is allowed to read.
     * A video's copy is made without sound and opening on a blur of its own first picture as its [ShareItem] says;
     * pictures are copied as they are. [onStep] is told how many are done before each one.
     */
    suspend fun prepare(ctx: Context, items: List<ShareItem>, onStep: (Int) -> Unit = {}): List<Uri> = withContext(Dispatchers.IO) {
        cleanUp(ctx)
        val lib = ctx.library
        // A fresh folder per share: a clip WhatsApp is still reading is never overwritten by the next share.
        val dir = File(ctx.cacheDir, "share/${System.currentTimeMillis()}").apply { mkdirs() }
        items.mapIndexed { i, item ->
            onStep(i)
            val clip = item.clip
            // The type of the file on the phone, else of the online address (streams and odd addresses become MP4). An edit is always MP4.
            val ext = if (item.edited != null) "mp4" else clip.fileExt.takeIf { it in Clip.IMAGE_EXT || it in Clip.VIDEO_EXT } ?: "mp4"
            val out = File(dir, safe(clip.id) + ".$ext")
            val local = if (item.edited != null) null else lib.localFile(clip)
            when {
                item.edited != null -> item.edited.copyTo(out, overwrite = true)
                local != null -> ctx.contentResolver.openInputStream(local.first)!!.use { i -> out.outputStream().use { i.copyTo(it) } }
                lib.state.value.cloudFile(clip.id) != null -> CloudPlay.write(ctx, lib.state.value.cloudFile(clip.id)!!, out)
                clip.isCopy || clip.imported -> error("The file is missing from the save folder")
                else -> {
                    // Not on the phone: a temporary download from the clip's own site.
                    val prefs = lib.prefs
                    val redgifs = OnlineSource.of(clip.id) == OnlineSource.RedGifs
                    val api = if (redgifs) RedGifsApi(prefs.token ?: error("Sign in first"), prefs.userAgent ?: error("Sign in first")) else null
                    val http = api?.http ?: RedGifsApi.clientFor(ctx.userAgent)
                    val url = clip.url(Quality.HD) ?: clip.url(Quality.SD) ?: error("No video URL")
                    if (HlsSaver.isHls(url)) {
                        val mp4 = HlsSaver.save(http, url, dir, "stream", onBytes = {})
                        if (!mp4.renameTo(out)) error("Could not prepare the clip")
                    } else {
                        val response = try {
                            RedGifsApi.download(http, url)
                        } catch (e: HttpException) {
                            val fresh = api?.clip(clip.id) ?: throw e
                            RedGifsApi.download(http, fresh.stream ?: throw e)
                        }
                        response.use { r -> out.outputStream().use { r.body!!.byteStream().copyTo(it) } }
                    }
                }
            }
            // Blurred: the chat's picture of a clip is made from its opening, so the copy sent opens on a blur of it (and is checked to).
            // Muted: the copy is written without its sound (and is checked to have none). Pictures go as they are.
            val video = ext !in Clip.IMAGE_EXT
            val began = android.os.SystemClock.elapsedRealtime()
            val sent = when {
                video && item.blur -> File(dir, out.nameWithoutExtension + "-b.mp4").also { b ->
                    val quick = try { ClipExporter.hideOpening(ctx, out, b, mute = item.mute, quick = lib.prefs.quickBlur) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { out.delete(); b.delete(); throw BlurFailed(e) }
                    AppLog.i(took("Blurred copy" + (if (item.mute) " without sound" else "") + (if (quick) ", the quick way" else ", whole clip encoded"), ctx, out, b, began))
                    out.delete()
                }
                video && item.mute && ClipExporter.hasSound(out) -> File(dir, out.nameWithoutExtension + "-m.mp4").also { m ->
                    try { ClipExporter.removeSound(ctx, out, m) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) { out.delete(); m.delete(); throw MuteFailed(e) }
                    AppLog.i(took("Copy without sound", ctx, out, m, began))
                    out.delete()
                }
                else -> out
            }
            FileProvider.getUriForFile(ctx, "${ctx.packageName}.share", sent)
        }
    }

    /** For the log: how long a copy for sharing took to make (waiting for the previews to stop included), from what and to what. No names. */
    private fun took(what: String, ctx: Context, from: File, to: File, beganAt: Long): String {
        val ms = android.os.SystemClock.elapsedRealtime() - beganAt
        val f = runCatching { Smaller.probe(ctx, Uri.fromFile(from)) }.getOrNull()
        val shape = f?.let { "${it.width}x${it.height}, %.1f s, ".format(java.util.Locale.US, it.seconds) }.orEmpty()
        return "$what, made in %.1f s: $shape%.1f MB in, %.1f MB out".format(java.util.Locale.US, ms / 1000.0, from.length() / 1e6, to.length() / 1e6)
    }

    /** The type a send of files with these endings is given. */
    fun mediaType(kinds: List<String>): String = when {
        kinds.all { it == "gif" } -> "image/gif"
        kinds.all { it in Clip.IMAGE_EXT } -> "image/*"
        kinds.none { it in Clip.IMAGE_EXT } -> "video/mp4"
        else -> "*/*"
    }

    private fun safe(id: String) = id.replace(Regex("[^A-Za-z0-9_-]"), "_")

    /** Keeps the editor's result [out] for a send: beside the share copies, so it is cleared away with them. */
    fun keepEdit(ctx: Context, id: String, out: File): File {
        val kept = File(File(ctx.cacheDir, "share/edits").apply { mkdirs() }, "${safe(id)}-${System.currentTimeMillis()}.mp4")
        if (!out.renameTo(kept)) { out.copyTo(kept, overwrite = true); out.delete() }
        return kept
    }

    fun send(ctx: Context, pkg: String, uris: List<Uri>) {
        require(pkg in PACKAGES) { "Only WhatsApp is allowed" }
        require(uris.isNotEmpty())
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        }
        val kinds = uris.map { it.lastPathSegment?.substringAfterLast('.', "")?.lowercase() ?: "" }
        intent.setType(mediaType(kinds))
            .setPackage(pkg) // explicit target: no chooser, no other apps
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        // ClipData makes the read permission apply to every attached file.
        intent.clipData = ClipData.newUri(ctx.contentResolver, "clip", uris[0]).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        ctx.startActivity(intent)
        AppLog.i("Shared ${uris.size} clip(s) to ${PACKAGES[pkg]}")
    }
}
