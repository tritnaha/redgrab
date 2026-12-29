package app.redgrab

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase

/*
 * The app's database (files/../databases/redgrab.db). It replaces the JSON and text files the
 * app used up to version 10: every change is now one small, atomic write instead of rewriting a
 * whole file, and changes that belong together (a sync, a delete) happen in one transaction.
 *
 * The rows are plain storage records. The app keeps working with Clip, EditCopy, Failure etc.;
 * Library converts at the edge.
 */

/** Lists are stored as one text column, items separated by the ASCII "unit separator". */
private const val SEP = "\u001F"
fun kotlin.collections.Collection<String>.pack(): String = joinToString(SEP)
fun String.unpack(): List<String> = if (isEmpty()) emptyList() else split(SEP)

/** A clip. kind 0 = from your likes/collections, 1 = saved from Online, 2 = a file you imported. */
@Entity(tableName = "clip", indices = [Index("kind", "pos")])
data class ClipRow(
    @PrimaryKey val id: String,
    val kind: Int,
    /** Order within its kind (likes keep RedGifs' order). */
    val pos: Int,
    val hd: String?, val sd: String?, val thumb: String?,
    val duration: Double, val width: Int, val height: Int, val hasAudio: Boolean,
    val user: String, val created: Long,
    val sources: String, val tags: String,
    val views: Long, val likes: Long,
    val nicheIds: String, val sexuality: String,
    val verified: Boolean, val description: String, val colIds: String,
    /** Imported files only: where the file is, relative to the save folder. */
    val file: String? = null,
) {
    fun toClip() = Clip(
        id = id, hd = hd, sd = sd, thumb = thumb, duration = duration, width = width, height = height, hasAudio = hasAudio,
        user = user, created = created, sources = sources.unpack().toSet(), tags = tags.unpack(), views = views, likes = likes,
        nicheIds = nicheIds.unpack(), sexuality = sexuality.unpack(), verified = verified, description = description,
        colIds = colIds.unpack().toSet(), copyFile = file,
    )

    companion object {
        const val LIBRARY = 0
        const val EXTRA = 1
        const val IMPORTED = 2
        fun of(c: Clip, kind: Int, pos: Int) = ClipRow(
            id = c.id, kind = kind, pos = pos, hd = c.hd, sd = c.sd, thumb = c.thumb, duration = c.duration,
            width = c.width, height = c.height, hasAudio = c.hasAudio, user = c.user, created = c.created,
            sources = c.sources.pack(), tags = c.tags.pack(), views = c.views, likes = c.likes,
            nicheIds = c.nicheIds.pack(), sexuality = c.sexuality.pack(), verified = c.verified,
            description = c.description, colIds = c.colIds.pack(), file = if (kind == IMPORTED) c.copyFile else null,
        )
    }
}

/** Your edits to a clip's info. A null column means "keep RedGifs' value". */
@Entity(tableName = "meta_override")
data class OverrideRow(@PrimaryKey val id: String, val user: String?, val category: String?, val tags: String?, val niches: String?) {
    fun toOverride() = MetaOverride(user, category, tags?.unpack(), niches?.unpack())
    companion object {
        fun of(id: String, o: MetaOverride) = OverrideRow(id, o.user, o.category, o.tags?.pack(), o.niches?.pack())
    }
}

/** An edited copy made in the app. */
@Entity(tableName = "edit_copy", indices = [Index("originalId")])
data class CopyRow(@PrimaryKey val id: String, val originalId: String, val file: String, val note: String,
                   val created: Long, val duration: Double, val hasAudio: Boolean, val width: Int = 0, val height: Int = 0) {
    fun toCopy() = EditCopy(id, originalId, file, note, created, duration, hasAudio, width, height)
    companion object { fun of(c: EditCopy) = CopyRow(c.id, c.originalId, c.file, c.note, c.created, c.duration, c.hasAudio, c.width, c.height) }
}

/** Clips you deleted and don't want downloaded again. */
@Entity(tableName = "hidden")
data class HiddenRow(@PrimaryKey val id: String)

/** Download history: one row per clip and quality that was ever saved. */
@Entity(tableName = "saved", primaryKeys = ["id", "quality"])
data class SavedRow(val id: String, val quality: String, val at: Long)

/** A download that failed, with the reason shown in the app. */
@Entity(tableName = "failure")
data class FailureRow(@PrimaryKey val id: String, val reason: String, val firstAt: Long, val lastAt: Long, val attempts: Int,
                      /** The site no longer has the clip. */
                      @androidx.room.ColumnInfo(defaultValue = "0") val dead: Boolean = false)

/** Size and SHA-256 of each finished file (finds byte-identical duplicates). */
@Entity(tableName = "file_index", indices = [Index("sha")])
data class FileRow(@PrimaryKey val name: String, val size: Long, val sha: String)

@Entity(tableName = "niche")
data class NicheRow(@PrimaryKey val id: String, val name: String)

/** Creator profile; [key] is the lower-case username. */
@Entity(tableName = "performer")
data class PerformerRow(@PrimaryKey val key: String, val username: String, val name: String, val verified: Boolean,
                        val followers: Long, val avatar: String?) {
    fun toPerformer() = Performer(username, name, verified, followers, avatar)
    companion object { fun of(p: Performer) = PerformerRow(p.username.lowercase(), p.username, p.name, p.verified, p.followers, p.avatar) }
}

/** Your RedGifs collections, cached so they're listed offline. */
@Entity(tableName = "collection")
data class CollectionRow(@PrimaryKey val id: String, val pos: Int, val name: String, val count: Int, val thumb: String?)

/** A collection made in the app. It lives on the phone and takes clips from any site; [rgId] links it to one of your RedGifs collections. */
@Entity(tableName = "local_collection")
data class LocalColRow(@PrimaryKey val id: String, val name: String, val pos: Int, val created: Long, val rgId: String?) {
    fun toLocal() = LocalCollection(id, name, pos, created, rgId)
    companion object { fun of(c: LocalCollection) = LocalColRow(c.id, c.name, c.pos, c.created, c.rgId) }
}

/** A clip in one of those collections. Kept apart from the clip rows, which every sync rewrites. */
@Entity(tableName = "local_member", primaryKeys = ["colId", "clipId"], indices = [Index("clipId")])
data class LocalMemberRow(val colId: String, val clipId: String, val addedAt: Long)

/** Collections (or "liked") that are kept in sync automatically. */
@Entity(tableName = "watched")
data class WatchedRow(@PrimaryKey val key: String)

/** One finished sync, for the history list. */
@Entity(tableName = "sync_record")
data class SyncRow(@PrimaryKey val time: Long, val total: Int, val added: Int, val removed: Int, val saved: Int)

/** Clips that arrived in a sync and that you haven't opened yet ("New"). */
@Entity(tableName = "unseen")
data class UnseenRow(@PrimaryKey val id: String)

/**
 * A clip that has been on screen ([SeenLog]): when first and last, how often its tile was shown, how often it was opened
 * and how often it played through again while open. Its creator, tags and niches are kept with it ([SeenLog.SEP] between
 * them), since most of these clips are never in the library.
 */
@Entity(tableName = "shown", indices = [Index("lastAt")])
data class ShownRow(@PrimaryKey val id: String, val firstAt: Long, val lastAt: Long, val times: Int, val opened: Int, val loops: Int,
                    val user: String, val tags: String, val niches: String)

/** One row of [Store.firstShown]. */
data class ShownFirst(val id: String, val firstAt: Long)

/** Something done with a clip, and when: opened in the clip view ([SeenLog.OPENED]) or handed to WhatsApp or Subtrackt ([SeenLog.SHARED]). */
@Entity(tableName = "clip_event", indices = [Index("at")])
data class EventRow(@PrimaryKey(autoGenerate = true) val n: Long = 0, val clip: String, val kind: Int, val at: Long)

/** How often something was done with a clip ([SeenLog.most]), and when last. */
data class Tally(val id: String, val n: Int, val at: Long)

/** What a clip's site said when it was last asked for the clip ([StillOnline]): [state] 1 = still there, 2 = gone. */
@Entity(tableName = "online_check")
data class OnlineCheckRow(@PrimaryKey val id: String, val state: Int, val at: Long)

/** A clip that is kept online only: listed and played from its site, and not downloaded unless that is asked for by hand. */
@Entity(tableName = "online_only")
data class OnlineOnlyRow(@PrimaryKey val id: String, val at: Long)

/**
 * A saved file that was made smaller: [name] in the save folder, at which [level] ([Smaller.Level]), from [before] to
 * [after] bytes. It stands for the file only while the file still has [after] bytes: one that was saved again is another file.
 */
@Entity(tableName = "smaller")
data class SmallerRow(@PrimaryKey val name: String, val level: Int, val before: Long, val after: Long, val at: Long)

/** How the edited file [name] in the save folder came to be ([EditRecipe], as JSON). It stands for the file only while that has [bytes] bytes. */
@Entity(tableName = "edit")
data class EditRow(@PrimaryKey val name: String, val bytes: Long, val recipe: String)

/**
 * A saved file that is in the cloud and no longer on the phone: [name] in the save folder, of the clip [clip], [bytes]
 * long with the checksum [md5]. It is at [place] below the files of the cloud's [folder]; [seal]: the checksum the cloud
 * gave for it there. [modified]: the time the file had on the phone.
 */
@Entity(tableName = "cloud_only")
data class CloudOnlyRow(@PrimaryKey val name: String, val clip: String, val bytes: Long, val modified: Long, val md5: String,
                        val folder: String, val place: String, val seal: String, val at: Long)

/** Where a clip is to stay, against what the mode says ([Stay]). */
@Entity(tableName = "stay")
data class StayRow(@PrimaryKey val id: String, val how: Int)

/** Something asked for that is still to be done with the cloud ([CloudTask]), or with a RedGifs collection ([AutoCollect]): [key] is a clip's ID, or a file's place in the save folder. */
@Entity(tableName = "cloud_queue", primaryKeys = ["key", "what"])
data class CloudTaskRow(val key: String, val what: Int, val at: Long)

/** The download queue the worker picks up ("<id>" or "<id> HD"/"<id> SD"). */
@Entity(tableName = "queue")
data class QueueRow(@PrimaryKey val pos: Int, val entry: String)

@Dao
interface Store {
    // clips
    @Query("SELECT * FROM clip WHERE kind = :kind ORDER BY pos") fun clips(kind: Int): List<ClipRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putClips(rows: List<ClipRow>)
    @Query("DELETE FROM clip WHERE kind = :kind") fun clearClips(kind: Int)
    @Query("DELETE FROM clip WHERE id IN (:ids)") fun deleteClips(ids: List<String>)

    // new (unseen) clips
    @Query("SELECT id FROM unseen") fun unseen(): List<String>
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun putUnseen(rows: List<UnseenRow>)
    @Query("DELETE FROM unseen WHERE id IN (:ids)") fun deleteUnseen(ids: List<String>)
    @Query("DELETE FROM unseen") fun clearUnseen()

    // info edits
    @Query("SELECT * FROM meta_override") fun overrides(): List<OverrideRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putOverrides(rows: List<OverrideRow>)
    @Query("DELETE FROM meta_override WHERE id IN (:ids)") fun deleteOverrides(ids: List<String>)

    // edited copies
    @Query("SELECT * FROM edit_copy ORDER BY created") fun copies(): List<CopyRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putCopies(rows: List<CopyRow>)
    @Query("DELETE FROM edit_copy WHERE id IN (:ids)") fun deleteCopies(ids: List<String>)

    // hidden
    @Query("SELECT id FROM hidden") fun hidden(): List<String>
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun putHidden(rows: List<HiddenRow>)
    @Query("DELETE FROM hidden WHERE id IN (:ids)") fun deleteHidden(ids: List<String>)

    // download history
    @Query("SELECT * FROM saved") fun saved(): List<SavedRow>
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun putSaved(rows: List<SavedRow>)
    @Query("DELETE FROM saved WHERE id IN (:ids)") fun deleteSaved(ids: List<String>)
    @Query("DELETE FROM saved WHERE id = :id AND quality = :quality") fun deleteSavedFile(id: String, quality: String)

    // failures
    @Query("SELECT * FROM failure") fun failures(): List<FailureRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putFailures(rows: List<FailureRow>)
    @Query("DELETE FROM failure WHERE id IN (:ids)") fun deleteFailures(ids: List<String>)

    // file index
    @Query("SELECT * FROM file_index") fun files(): List<FileRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putFiles(rows: List<FileRow>)
    @Query("DELETE FROM file_index WHERE name IN (:names)") fun deleteFiles(names: List<String>)

    // niches, performers, collections, watch list
    @Query("SELECT * FROM niche") fun niches(): List<NicheRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putNiches(rows: List<NicheRow>)
    @Query("SELECT * FROM performer") fun performers(): List<PerformerRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putPerformers(rows: List<PerformerRow>)
    @Query("SELECT * FROM collection ORDER BY pos") fun collections(): List<CollectionRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putCollections(rows: List<CollectionRow>)
    @Query("DELETE FROM collection") fun clearCollections()
    @Query("SELECT `key` FROM watched") fun watched(): List<String>
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun putWatched(rows: List<WatchedRow>)
    @Query("DELETE FROM watched WHERE `key` = :key") fun deleteWatched(key: String)

    // collections made in the app
    @Query("SELECT * FROM local_collection ORDER BY pos") fun localCollections(): List<LocalColRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putLocalCollections(rows: List<LocalColRow>)
    @Query("DELETE FROM local_collection WHERE id = :id") fun deleteLocalCollection(id: String)
    @Query("SELECT * FROM local_member") fun localMembers(): List<LocalMemberRow>
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun putLocalMembers(rows: List<LocalMemberRow>)
    @Query("DELETE FROM local_member WHERE colId = :colId AND clipId IN (:clipIds)") fun deleteLocalMembers(colId: String, clipIds: List<String>)
    @Query("DELETE FROM local_member WHERE colId = :colId") fun clearLocalMembers(colId: String)
    @Query("DELETE FROM local_member WHERE clipId IN (:clipIds)") fun deleteMembersOf(clipIds: List<String>)

    // sync history (newest first, the last 100 are kept)
    @Query("SELECT * FROM sync_record ORDER BY time DESC") fun syncs(): List<SyncRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putSyncs(rows: List<SyncRow>)
    @Query("DELETE FROM sync_record WHERE time NOT IN (SELECT time FROM sync_record ORDER BY time DESC LIMIT 100)") fun trimSyncs()

    // what has been on screen
    @Query("SELECT id, firstAt FROM shown") fun firstShown(): List<ShownFirst>
    @Query("SELECT * FROM shown") fun shownRows(): List<ShownRow>
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun addShown(rows: List<ShownRow>)
    @Query("UPDATE shown SET lastAt = :now, times = times + 1 WHERE id IN (:ids)") fun shownAgain(ids: List<String>, now: Long)
    @Query("UPDATE shown SET lastAt = :now, opened = opened + 1 WHERE id = :id") fun shownOpened(id: String, now: Long)
    @Query("UPDATE shown SET loops = loops + 1 WHERE id = :id") fun shownLooped(id: String)
    @Query("DELETE FROM shown") fun clearShown()
    /** Those of them that only went by blurred ([SeenLog.passed]). */
    @Query("DELETE FROM shown WHERE times = 0 AND opened = 0 AND id IN (:ids)") fun dropPassed(ids: List<String>)
    @Query("DELETE FROM shown WHERE lastAt < :limit") fun dropShownBefore(limit: Long)
    @Query("SELECT id, opened AS n, lastAt AS at FROM shown WHERE opened > 0") fun openedCounts(): List<Tally>

    // what was opened and shared, with its time
    @Insert fun addEvents(rows: List<EventRow>)
    @Query("SELECT * FROM clip_event WHERE at >= :since ORDER BY at DESC, n DESC LIMIT :limit") fun events(since: Long, limit: Int): List<EventRow>
    @Query("DELETE FROM clip_event") fun clearEvents()
    @Query("DELETE FROM clip_event WHERE at < :limit") fun dropEventsBefore(limit: Long)

    // what the sites said about saved clips
    @Query("SELECT * FROM online_check") fun onlineChecks(): List<OnlineCheckRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putOnlineChecks(rows: List<OnlineCheckRow>)
    @Query("DELETE FROM online_check WHERE id IN (:ids)") fun deleteOnlineChecks(ids: List<String>)

    @Query("SELECT id FROM online_only") fun onlineOnly(): List<String>
    @Query("SELECT at FROM online_only WHERE id = :id") fun onlineOnlyAt(id: String): Long?
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun putOnlineOnly(rows: List<OnlineOnlyRow>)
    @Query("DELETE FROM online_only WHERE id IN (:ids)") fun deleteOnlineOnly(ids: List<String>)

    // what is in the cloud only, where clips stay, and what is still to be moved
    @Query("SELECT * FROM cloud_only") fun cloudOnly(): List<CloudOnlyRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putCloudOnly(rows: List<CloudOnlyRow>)
    @Query("DELETE FROM cloud_only WHERE name IN (:names)") fun deleteCloudOnly(names: List<String>)
    @Query("SELECT * FROM stay") fun stays(): List<StayRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putStays(rows: List<StayRow>)
    @Query("DELETE FROM stay WHERE id IN (:ids)") fun deleteStays(ids: List<String>)
    @Query("SELECT * FROM cloud_queue WHERE what < 4 ORDER BY at, rowid") fun cloudTasks(): List<CloudTaskRow>
    /** Clips to be added to a RedGifs collection ([AutoCollect]), those saved just now first. */
    @Query("SELECT * FROM cloud_queue WHERE what >= 4 ORDER BY what, at, rowid") fun collectTasks(): List<CloudTaskRow>
    @Query("SELECT COUNT(*) FROM cloud_queue WHERE what >= :from") fun collectCount(from: Int = 4): Int
    @Query("SELECT COUNT(*) FROM cloud_queue WHERE what = :what AND `key` = :key") fun hasTask(what: Int, key: String): Int
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun putCloudTasks(rows: List<CloudTaskRow>)
    @Query("DELETE FROM cloud_queue WHERE what = :what AND `key` IN (:keys)") fun deleteCloudTasks(what: Int, keys: List<String>)
    @Query("DELETE FROM cloud_queue WHERE what = :what") fun clearCloudTasks(what: Int)

    // how edited files came to be
    @Query("SELECT * FROM edit") fun edits(): List<EditRow>
    @Query("SELECT * FROM edit WHERE name = :name") fun edit(name: String): EditRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putEdits(rows: List<EditRow>)
    @Query("DELETE FROM edit WHERE name = :name") fun deleteEdit(name: String)

    // files that were made smaller
    @Query("SELECT * FROM smaller") fun smaller(): List<SmallerRow>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putSmaller(rows: List<SmallerRow>)
    @Query("DELETE FROM smaller WHERE name IN (:names)") fun deleteSmaller(names: List<String>)

    // download queue
    @Query("SELECT entry FROM queue ORDER BY pos") fun queue(): List<String>
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putQueue(rows: List<QueueRow>)
    @Query("DELETE FROM queue") fun clearQueue()
}

@Database(
    version = 12, exportSchema = false,
    entities = [ClipRow::class, OverrideRow::class, CopyRow::class, HiddenRow::class, SavedRow::class, FailureRow::class,
        FileRow::class, NicheRow::class, PerformerRow::class, CollectionRow::class, WatchedRow::class, SyncRow::class, QueueRow::class,
        UnseenRow::class, LocalColRow::class, LocalMemberRow::class, ShownRow::class, EventRow::class, OnlineCheckRow::class,
        OnlineOnlyRow::class, SmallerRow::class, EditRow::class, CloudOnlyRow::class, StayRow::class, CloudTaskRow::class],
)
abstract class AppDb : RoomDatabase() {
    abstract fun store(): Store

    companion object {
        /** SQLite accepts a limited number of values per statement; long ID lists go in slices. */
        fun <T> sliced(items: kotlin.collections.Collection<T>, f: (List<T>) -> Unit) = items.chunked(500).forEach(f)

        /** 11.0 to 12.0: imported files (clip.file) and the "New" list. */
        private val V1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE clip ADD COLUMN file TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS `unseen` (`id` TEXT NOT NULL, PRIMARY KEY(`id`))")
            }
        }

        /** 13.4 to 13.5: clips the site has deleted. Earlier "not found" failures are such clips. */
        private val V2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE failure ADD COLUMN dead INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE failure SET dead = 1 WHERE reason LIKE 'Not found on %' OR reason LIKE 'Removed from %'")
            }
        }

        /**
         * Categories become collections: one collection per category name (capitals aside, the first
         * spelling met is kept), holding the clips that had it. [rows]: clip ID → its category.
         */
        fun foldCategories(rows: List<Pair<String, String>>, now: Long): Pair<List<LocalColRow>, List<LocalMemberRow>> {
            val cols = LinkedHashMap<String, LocalColRow>()
            val members = ArrayList<LocalMemberRow>()
            for ((clipId, category) in rows) {
                val name = category.trim()
                if (name.isEmpty()) continue
                val col = cols.getOrPut(name.lowercase()) { LocalColRow("lc-${cols.size + 1}", name, cols.size, now, null) }
                members += LocalMemberRow(col.id, clipId, now)
            }
            return cols.values.toList() to members
        }

        /** 13.20 to 13.21: collections made in the app. Your categories are carried over as such collections. */
        private val V3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `local_collection` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `pos` INTEGER NOT NULL, `created` INTEGER NOT NULL, `rgId` TEXT, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `local_member` (`colId` TEXT NOT NULL, `clipId` TEXT NOT NULL, `addedAt` INTEGER NOT NULL, PRIMARY KEY(`colId`, `clipId`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_local_member_clipId` ON `local_member` (`clipId`)")
                val rows = ArrayList<Pair<String, String>>()
                db.query("SELECT id, category FROM meta_override WHERE category IS NOT NULL AND TRIM(category) != '' ORDER BY rowid").use { c ->
                    while (c.moveToNext()) rows += c.getString(0) to c.getString(1)
                }
                val (cols, members) = foldCategories(rows, System.currentTimeMillis())
                cols.forEach { db.execSQL("INSERT OR REPLACE INTO local_collection (id, name, pos, created, rgId) VALUES (?, ?, ?, ?, NULL)", arrayOf<Any>(it.id, it.name, it.pos, it.created)) }
                members.forEach { db.execSQL("INSERT OR IGNORE INTO local_member (colId, clipId, addedAt) VALUES (?, ?, ?)", arrayOf<Any>(it.colId, it.clipId, it.addedAt)) }
            }
        }

        /** 13.49 to 13.51: an edited copy's own picture size (a cropped copy isn't the shape of its original). 0 = not known. */
        private val V4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE edit_copy ADD COLUMN width INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE edit_copy ADD COLUMN height INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 13.61 to 13.63: what has been on screen. */
        private val V5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `shown` (`id` TEXT NOT NULL, `firstAt` INTEGER NOT NULL, `lastAt` INTEGER NOT NULL, `times` INTEGER NOT NULL, " +
                    "`opened` INTEGER NOT NULL, `loops` INTEGER NOT NULL, `user` TEXT NOT NULL, `tags` TEXT NOT NULL, `niches` TEXT NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_shown_lastAt` ON `shown` (`lastAt`)")
            }
        }

        /** 13.77 to 13.79: what was opened and shared, with its time. */
        private val V6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `clip_event` (`n` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `clip` TEXT NOT NULL, `kind` INTEGER NOT NULL, `at` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_clip_event_at` ON `clip_event` (`at`)")
            }
        }

        /** 13.81 to 13.83: what a clip's site said when it was last asked for the clip. */
        private val V7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `online_check` (`id` TEXT NOT NULL, `state` INTEGER NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            }
        }

        /** 13.91 to 13.93: the clips that are kept online only. */
        private val V8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `online_only` (`id` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            }
        }

        /** 13.95 to 13.97: the files that were made smaller. */
        private val V9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `smaller` (`name` TEXT NOT NULL, `level` INTEGER NOT NULL, `before` INTEGER NOT NULL, `after` INTEGER NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`name`))")
            }
        }

        /** 13.98 to 13.118: how edited files came to be. */
        private val V10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `edit` (`name` TEXT NOT NULL, `bytes` INTEGER NOT NULL, `recipe` TEXT NOT NULL, PRIMARY KEY(`name`))")
            }
        }

        /** 13.120 to 13.121: files that are in the cloud only, where clips stay, and what is still to be moved. */
        private val V11_12 = object : androidx.room.migration.Migration(11, 12) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `cloud_only` (`name` TEXT NOT NULL, `clip` TEXT NOT NULL, `bytes` INTEGER NOT NULL, `modified` INTEGER NOT NULL, " +
                    "`md5` TEXT NOT NULL, `folder` TEXT NOT NULL, `place` TEXT NOT NULL, `seal` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`name`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `stay` (`id` TEXT NOT NULL, `how` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `cloud_queue` (`key` TEXT NOT NULL, `what` INTEGER NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`key`, `what`))")
            }
        }

        fun open(ctx: Context, name: String = "redgrab.db"): AppDb =
            Room.databaseBuilder(ctx.applicationContext, AppDb::class.java, name)
                // The library is small and is read once at start, like the files were; writes are single rows.
                .allowMainThreadQueries()
                .addMigrations(V1_2, V2_3, V3_4, V4_5, V5_6, V6_7, V7_8, V8_9, V9_10, V10_11, V11_12)
                .build()
    }
}

/** [SeenLog]'s storage, in the app's database. */
class RoomSeenStore(private val store: Store) : SeenStore {
    override fun firstShown(): Map<String, Long> = store.firstShown().associate { it.id to it.firstAt }
    override fun shownRows(): List<ShownRow> = store.shownRows()
    override fun addShown(rows: List<ShownRow>) = AppDb.sliced(rows) { store.addShown(it) }
    override fun shownAgain(ids: List<String>, now: Long) = AppDb.sliced(ids) { store.shownAgain(it, now) }
    override fun opened(id: String, now: Long) = store.shownOpened(id, now)
    override fun looped(id: String) = store.shownLooped(id)
    override fun clearShown() = store.clearShown()
    override fun dropShownBefore(limit: Long) = store.dropShownBefore(limit)
    override fun openedCounts(): List<Tally> = store.openedCounts()
    override fun addEvents(rows: List<EventRow>) = AppDb.sliced(rows) { store.addEvents(it) }
    override fun events(since: Long, limit: Int): List<EventRow> = store.events(since, limit)
    override fun clearEvents() = store.clearEvents()
    override fun dropEventsBefore(limit: Long) = store.dropEventsBefore(limit)
}
