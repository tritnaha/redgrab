package app.redgrab

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import java.io.File
import java.io.IOException

/** Clips whose files are in the cloud only: played from there through the play cache; pictures are fetched whole. */
@OptIn(UnstableApi::class)
object CloudPlay {
    /** Why nothing can be played from the cloud right now; null when it can. */
    fun missing(prefs: Prefs): String? = when {
        prefs.cloudRefresh == null -> "Sign in to ${ElgigantenCloud.NAME} to play this clip."
        prefs.crypt == null -> "Type the ${ElgigantenCloud.NAME} password to play this clip."
        else -> null
    }

    /** What the player is given for [row]: kept under its checksum, so another version of the clip is never played for it. */
    fun item(row: CloudOnlyRow): MediaItem = MediaItem.Builder().setUri(CloudSource.uri("${ElgigantenCloud.FILES}/${row.place}")).setCustomCacheKey(key(row)).build()

    fun key(row: CloudOnlyRow) = "cloud:${row.md5}"

    fun source(ctx: Context, row: CloudOnlyRow): DataSource.Factory = CacheDataSource.Factory()
        .setCache((ctx.applicationContext as RedGrabApp).streamCache.cache)
        .setUpstreamDataSourceFactory(CloudSource.factory(BackupJob.cloud(ctx.library.prefs, row.folder), size = row.bytes))

    /** The picture [row], whole and checked, in the app's cache. The last few stay there. */
    fun picture(ctx: Context, row: CloudOnlyRow): File {
        val dir = File(ctx.cacheDir, "cloud-pictures").apply { mkdirs() }
        val file = File(dir, row.md5 + "." + row.name.substringAfterLast('.', "img"))
        if (file.length() == row.bytes) return file.apply { setLastModified(System.currentTimeMillis()) }
        write(ctx, row, file)
        dir.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEPT).forEach { it.delete() }
        return file
    }

    /** Writes the file [row] to [to], whole and checked, or fails. */
    fun write(ctx: Context, row: CloudOnlyRow, to: File) {
        val part = File(to.path + ".part")
        try {
            part.outputStream().use { readCloudFile(BackupJob.cloud(ctx.library.prefs, row.folder), row, it) {} }
            if (!part.renameTo(to)) throw IOException("Couldn't be kept")
        } finally { part.delete() }
    }

    private const val KEPT = 30
}
