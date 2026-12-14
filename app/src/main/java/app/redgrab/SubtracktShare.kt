package app.redgrab

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Sends clips to Subtrackt and nothing else: like [WhatsAppShare], the intent is addressed to its package,
 * so the general share sheet never opens. A RedGifs video goes as its link on redgifs.com; anything else
 * (another site's clip, a picture, an imported file, an edit, a clip RedGifs no longer has) goes as the file,
 * as it is. It is offered only when the Subtrackt on this phone says it takes what would be sent.
 */
object SubtracktShare {
    const val LABEL = "Subtrackt"
    /** Subtrackt's package. The device tests point this at a stand-in that receives what is sent. */
    @Volatile var pkg = "fo.x1337.app"

    /** What goes for a send: the links, and the clips that go as files. */
    class Plan(val links: List<String>, val files: List<ShareItem>)
    /** How the send is addressed: the action and the type Subtrackt has to take. */
    data class Shape(val action: String, val type: String)

    fun link(clip: Clip) = "https://www.redgifs.com/watch/${clip.id.lowercase()}"

    /** Whether [item] goes as a link; [removed]: RedGifs is known not to have it any more. */
    fun asLink(item: ShareItem, removed: Boolean): Boolean {
        val c = item.clip
        return item.edited == null && !removed && !c.isCopy && !c.imported && !c.isImage && OnlineSource.of(c.id) == OnlineSource.RedGifs
    }

    fun plan(items: List<ShareItem>, removed: (String) -> Boolean): Plan {
        val (links, files) = items.partition { asLink(it, removed(it.clip.id)) }
        return Plan(links.map { link(it.clip) }, files)
    }

    /** The file type a clip is sent as (see [WhatsAppShare.prepare]): an edit is always MP4, an odd address becomes MP4. */
    fun kind(item: ShareItem): String =
        if (item.edited != null) "mp4" else item.clip.fileExt.takeIf { it in Clip.IMAGE_EXT || it in Clip.VIDEO_EXT } ?: "mp4"

    /** Links only: one text. Files: one or several streams of their type, the links (if any) beside them as text. */
    fun shape(links: Int, kinds: List<String>): Shape = when {
        kinds.isEmpty() -> Shape(Intent.ACTION_SEND, "text/plain")
        kinds.size == 1 -> Shape(Intent.ACTION_SEND, WhatsAppShare.mediaType(kinds))
        else -> Shape(Intent.ACTION_SEND_MULTIPLE, WhatsAppShare.mediaType(kinds))
    }

    fun shape(plan: Plan) = shape(plan.links.size, plan.files.map(::kind))

    /** Whether the Subtrackt on this phone takes a send of this [shape]. Not installed, or no such receiver: no. */
    fun canTake(ctx: Context, shape: Shape): Boolean = runCatching {
        ctx.packageManager.queryIntentActivities(Intent(shape.action).setType(shape.type).setPackage(pkg), 0).isNotEmpty()
    }.getOrDefault(false)

    /** Whether the Subtrackt on this phone takes anything at all: a link, or a video. The share buttons then name no app. */
    fun there(ctx: Context) = canTake(ctx, Shape(Intent.ACTION_SEND, "text/plain")) || canTake(ctx, Shape(Intent.ACTION_SEND, "video/mp4"))

    /** [links] one per line as the text; [uris] (made by [WhatsAppShare.prepare]) as the streams, readable by Subtrackt only. */
    fun intent(ctx: Context, links: List<String>, uris: List<Uri>): Intent {
        require(links.isNotEmpty() || uris.isNotEmpty())
        val kinds = uris.map { it.lastPathSegment?.substringAfterLast('.', "")?.lowercase() ?: "" }
        val s = shape(links.size, kinds)
        val intent = Intent(s.action).setType(s.type).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (links.isNotEmpty()) intent.putExtra(Intent.EXTRA_TEXT, links.joinToString("\n"))
        if (uris.size == 1) intent.putExtra(Intent.EXTRA_STREAM, uris[0])
        else if (uris.size > 1) intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        if (uris.isNotEmpty()) {
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // ClipData makes the read permission apply to every attached file.
            intent.clipData = ClipData.newUri(ctx.contentResolver, "clip", uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        }
        return intent
    }

    fun send(ctx: Context, links: List<String>, uris: List<Uri>) {
        ctx.startActivity(intent(ctx, links, uris))
        AppLog.i("Shared ${links.size} link(s) and ${uris.size} file(s) to $LABEL")
    }
}
