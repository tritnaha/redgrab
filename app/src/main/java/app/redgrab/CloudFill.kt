package app.redgrab

/**
 * In the mode "In my cloud only", the clips that are kept on RedGifs only go to the cloud by themselves: a few at a time they are
 * saved as if you had asked for them ([DownloadWorker]), and from there on they are like any other clip in that mode. Here is
 * which ones come next; [AutoBackupWorker] asks at every look.
 */
object CloudFill {
    /** So many clips at most are on the phone that have yet to leave it. */
    const val MOST = 60
    /** Fewer than this aren't worth a run of their own, unless they are the last. */
    const val LEAST = 15
    /** This much stays free on the phone, whatever a clip takes (reckoned as [CLIP]); the emulator test has less to spare. */
    const val FREE = 3_000_000_000L
    const val CLIP = 50_000_000L
    @Volatile internal var free = FREE
    /** How long nothing is fetched after the last ones went wrong, or were taken out of the queue. */
    const val REST = AutoState.MAX_PAUSE
    /** When to look again for what tells nobody that it changed: the free room. (A session, a queue that ends and a clip that leaves do.) */
    const val AGAIN = REST

    /** [ids]: to be saved now. [wait]: in how many millis to look again, where nothing else may call for it. [why]: what they wait for, in the words of Settings. */
    data class Next(val ids: List<String> = emptyList(), val wait: Long? = null, val why: String? = null)
    /** For a while nothing is tried. */
    const val LATER = "tried again later"
    const val NO_ROOM = "not enough free space on the phone"

    /** The clips on RedGifs only that can go: not one known to be gone or to have failed, and not one that is to stay on this phone. */
    fun left(s: LibraryState): List<String> = if (s.keptOnline.isEmpty()) emptyList() else
        s.originals.filter { it.id in s.keptOnline && canKeepOnline(it) && it.id !in s.failures && s.online[it.id] != false && s.stays[it.id] != Stay.NEVER }.map { it.id }

    /** How many clips are on the phone that have yet to leave it, each with its edited copies. */
    fun leaving(s: LibraryState): Int = s.clips.filter { it.id in s.saved && it.id !in s.stays && it.copyOf !in s.stays }.mapTo(HashSet()) { it.copyOf ?: it.id }.size

    /** They wait for Wi-Fi when either setting for many clips at once asks for it: the one for downloads, or the one for backups. */
    fun wifiOnly(p: Prefs) = p.syncWifiOnly || p.autoBackupWifi

    /** RedGifs is signed in and can be asked. Whatever changes that calls for the next look ([AutoUpload.more]). */
    fun session(p: Prefs, state: AutoState) = p.signedIn && p.pendingVerification == null && Session.state(p) != Session.State.Expired && p.token.hashCode() != state.refused

    /**
     * What is to be saved now, with nothing else being downloaded. [state] has the last ones and when they were asked for, [room] is what is free
     * on the phone, [session] whether RedGifs can be asked.
     */
    fun next(s: LibraryState, state: AutoState, now: Long, room: Long, session: Boolean): Next {
        val left = if (session) left(s) else emptyList()
        if (left.isEmpty()) return Next()
        val since = now - state.askedAt
        if (since in 0 until REST && wentWrong(s, state.asked, left)) return Next(wait = REST - since, why = LATER)
        val few = minOf(left.size, LEAST); val fits = (room - free) / CLIP
        val n = minOf(left.size.toLong(), MOST - leaving(s).toLong(), fits).toInt()
        if (n < few) return Next(wait = AGAIN, why = NO_ROOM.takeIf { fits < few })
        // Those that came back without a word have their turn after the others.
        return Next(left.sortedBy { it in state.asked }.take(n))
    }

    /**
     * Some of the last ones are neither saved nor known to have failed, so they were taken out of the queue (by you, most likely); or half of
     * them failed or were said to be gone, which is more than the clips' own fault. Without a rest, one bad hour at RedGifs would mark them all.
     */
    private fun wentWrong(s: LibraryState, asked: Set<String>, left: List<String>): Boolean {
        val failed = asked.count { it in s.failures }
        return left.any { it in asked } || (failed >= 3 && failed * 2 >= asked.size)
    }

    /** What keeps them where they are for now, in the words of Settings; null: nothing. */
    fun holds(lib: Library, onWifi: Boolean = DownloadWorker.networkOk(lib.ctx, wifiOnly = true)): String? {
        val p = lib.prefs; val state = AutoUpload.state(p); val now = System.currentTimeMillis()
        // Your own queue goes first, also where it stands and nothing in the library says so any more.
        val stands = p.downloadOwnPaused || (lib.queued.value.isNotEmpty() && !DownloadWorker.active && !lib.download.value.waiting)
        return when {
            // (Also what you asked for by hand and paused: nothing else goes up beside it.)
            p.uploadsPaused || p.cloudHeld || BackupJob.current(p)?.paused == true -> "uploads are paused"
            p.cloudPlain > 0 -> "waiting for encryption"
            p.signedIn && p.pendingVerification != null -> "RedGifs wants a human check"
            !session(p, state) -> "sign in to RedGifs first"
            stands -> "the download is paused"
            wifiOnly(p) && !onWifi -> "waiting for Wi-Fi"
            // They are on their way.
            p.downloadOwn.isNotEmpty() -> null
            // (The cloud couldn't be reached.)
            state.holdUntil - now in 1..AutoState.MAX_PAUSE -> LATER
            else -> next(lib.state.value, state, now, lib.ctx.filesDir.usableSpace, session = true).why
        }
    }

    /** What Settings says of the clips on RedGifs only in that mode ([LibraryState.onlineLabel]). [why]: what [holds] them. */
    fun said(s: LibraryState, why: String? = null): String {
        val all = s.keptOnline.size; val go = left(s).size
        val failed = s.keptOnline.count { it in s.failed }; val gone = s.keptOnline.count { it in s.dead || (s.online[it] == false && it !in s.failed) }
        return listOfNotNull(counted(all, "clip"), when {
            go == 0 -> null
            why != null -> why
            else -> (if (go < all) "%,d ".format(go) else "") + if (go == 1) "goes to the cloud by itself" else "go to the cloud by themselves"
        }, "%,d failed".format(failed).takeIf { failed > 0 }, "%,d removed".format(gone).takeIf { gone > 0 }).joinToString(" · ")
    }
}
