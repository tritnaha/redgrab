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
    /** When to look again for what tells nobody that it changed: the free room, the session. */
    const val AGAIN = 3_600_000L

    /** [ids]: to be saved now. [wait]: in how many millis to look again, where nothing else may call for it. */
    data class Next(val ids: List<String> = emptyList(), val wait: Long? = null)

    /** The clips on RedGifs only that can go: not one known to be gone or to have failed, and not one that is to stay on this phone. */
    fun left(s: LibraryState): List<String> = if (s.keptOnline.isEmpty()) emptyList() else
        s.originals.filter { it.id in s.keptOnline && canKeepOnline(it) && it.id !in s.failures && s.online[it.id] != false && s.stays[it.id] != Stay.NEVER }.map { it.id }

    /** How many clips are on the phone that have yet to leave it, each with its edited copies. */
    fun leaving(s: LibraryState): Int = s.clips.filter { it.id in s.saved && it.id !in s.stays && it.copyOf !in s.stays }.mapTo(HashSet()) { it.copyOf ?: it.id }.size

    /**
     * What is to be saved now. [state] has the last ones and when they were asked for, [room] is what is free on the phone; [idle]: nothing is
     * being downloaded, waits for it or is paused; [session]: RedGifs is signed in and can be asked.
     */
    fun next(s: LibraryState, state: AutoState, now: Long, room: Long, idle: Boolean, session: Boolean): Next {
        // (The end of a download calls for the next look.)
        val left = if (idle) left(s) else emptyList()
        if (left.isEmpty()) return Next()
        val since = now - state.askedAt
        if (since in 0 until REST && wentWrong(s, state.asked, left)) return Next(wait = REST - since)
        val n = minOf(left.size.toLong(), MOST - leaving(s).toLong(), (room - free) / CLIP).toInt()
        if (!session || n < minOf(left.size, LEAST)) return Next(wait = AGAIN)
        // Those that came back without a word have their turn after the others.
        return Next(left.sortedBy { it in state.asked }.take(n))
    }

    /**
     * Some of the last ones are neither saved nor known to have failed, so they were taken out of the queue (by you, most likely); or half of
     * them failed or were said to be gone, which is more than the clips' own fault. Without a rest, one bad hour at RedGifs would mark them all.
     */
    private fun wentWrong(s: LibraryState, asked: Set<String>, left: List<String>): Boolean {
        val failed = asked.count { it in s.failures }
        return left.any { it in asked } || (failed > 0 && failed * 2 >= asked.size)
    }

    /** What Settings says of the clips on RedGifs only in that mode. */
    fun said(s: LibraryState, paused: Boolean, signedIn: Boolean): String {
        val all = s.keptOnline.size; val go = left(s).size
        val failed = s.keptOnline.count { it in s.failed }; val gone = s.keptOnline.count { it in s.dead || (s.online[it] == false && it !in s.failed) }
        return listOfNotNull(counted(all, "clip"), when {
            go == 0 -> null
            paused -> "uploads are paused"
            !signedIn -> "sign in to RedGifs first"
            else -> (if (go < all) "%,d ".format(go) else "") + if (go == 1) "goes to the cloud by itself" else "go to the cloud by themselves"
        }, "%,d failed".format(failed).takeIf { failed > 0 }, "%,d removed".format(gone).takeIf { gone > 0 }).joinToString(" · ")
    }
}
