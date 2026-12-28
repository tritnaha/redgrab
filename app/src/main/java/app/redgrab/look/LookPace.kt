package app.redgrab

/**
 * How fast the picture check is, in this run of the app: how many clips it looked at and how long that took. Counts and times
 * only, nothing of the clips; not stored. For the log and the problem report ([line]).
 */
class LookPace {
    /** Times in ms: the slowest of all, the middle one of the last [KEPT]. */
    private class Times {
        private val last = IntArray(KEPT); private var n = 0
        var slowest = 0; private set
        val none get() = n == 0
        fun add(ms: Long) { val t = ms.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(); last[n++ % KEPT] = t; slowest = maxOf(slowest, t) }
        fun middle(): Int = last.copyOf(minOf(n, KEPT)).let { it.sort(); it[(it.size - 1) / 2] }
    }

    private var looks = Times(); private var clips = Times(); private var loads = Times(); private var reads = Times(); private var waits = Times()
    private var stills = 0; private var films = 0; private var vain = 0
    private var told: String? = null
    /** Since when the app has been on the screen; never, while it isn't. */
    private var since = Long.MIN_VALUE

    /** A clip's preview picture was looked at. */
    @Synchronized fun still() { stills++ }
    /** And its video, too. */
    @Synchronized fun film() { films++ }
    /** The model took [ms] for one picture. */
    @Synchronized fun look(ms: Long) = looks.add(ms)
    /** A preview was loaded and made ready in [ms]. (The network, but for a few ms; from the phone it takes next to nothing.) */
    @Synchronized fun load(ms: Long) = loads.add(ms)
    /** As many moments of a video as were needed were read in [ms]. */
    @Synchronized fun read(ms: Long) = reads.add(ms)
    /** A picture was ready and waited [ms] for the model. */
    @Synchronized fun waited(ms: Long) = waits.add(ms)
    /** Asked about a clip at [from] and knew how it stands after [ms] of looking at it, with everything that had to be loaded for that. (Not when the app was away meanwhile: then it waited for you.) */
    @Synchronized fun clip(from: Long, ms: Long) { if (from >= since) clips.add(ms) }
    /** Asked, and no answer came. */
    @Synchronized fun vain() { vain++ }

    /** All of it in one line; null when nothing was asked. */
    @Synchronized fun line(): String? = if (stills + films + vain == 0 && clips.none) null else listOfNotNull(
        counted(stills, "clip") + " looked at", counted(films, "video"), "%,d in vain".format(vain),
        if (looks.none) null else "one look ${time(looks.middle())} (slowest ${time(looks.slowest)})",
        if (waits.none) null else "waiting for it ${time(waits.middle())}", if (loads.none) null else "a preview ${time(loads.middle())} (slowest ${time(loads.slowest)})",
        if (reads.none) null else "a video ${time(reads.middle())} (slowest ${time(reads.slowest)})", if (clips.none) null else "a clip ${time(clips.middle())} (slowest ${time(clips.slowest)})").joinToString(", ")

    /** The app leaves the screen. The [line], if anything was added to it since the last time. */
    @Synchronized fun left(): String? { since = Long.MAX_VALUE; return line().takeIf { it != told }?.also { told = it } }
    /** It is there again, at [at]. */
    @Synchronized fun back(at: Long) { if (since == Long.MAX_VALUE) since = at }

    /** As when the app has just started. */
    @Synchronized internal fun forget() { looks = Times(); clips = Times(); loads = Times(); reads = Times(); waits = Times(); stills = 0; films = 0; vain = 0; told = null; since = Long.MIN_VALUE }

    private fun time(ms: Int) = if (ms < 1000) "$ms ms" else "%.1f s".format(ms / 1000.0)

    private companion object { const val KEPT = 1000 }
}
