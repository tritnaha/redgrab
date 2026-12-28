package app.redgrab

import app.redgrab.BatteryUse.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.random.Random

/** The battery figures' sums, on a phone that is made up: its clocks, its processor time and its battery go where the test puts them. */
class BatteryUseTest {
    private class Fake(var awake: Long = 500_000, var cpu: Long = 0, var day: Long = 20_800) : Meters {
        var slept = 0L
        val thread = ThreadLocal.withInitial { 0L }
        override fun awake() = awake
        override fun elapsed() = awake + slept
        override fun cpu() = cpu
        override fun threadCpu() = thread.get()!!
        override fun today() = day
        fun pass(ms: Long, used: Long = 0) { awake += ms; cpu += used }
        /** This thread computes: its own time and the process's go up. */
        fun compute(ms: Long) { thread.set(thread.get()!! + ms * 1_000_000); synchronized(this) { cpu += ms } }
    }

    private val m = Fake()
    private val b = BatteryBook(m)
    private var left = 4_907_000L * 80 / 100
    private fun state(plugged: Boolean? = false, charge: Long? = left, current: Long? = null, lit: Boolean = true) = PhoneState(plugged, 80, charge, current, 'w', lit)
    private fun open(k: Kind) { b.front(on = true, main = true); b.screen(k) }
    private fun BatteryTable.of(k: Kind) = lines.firstOrNull { it.kind == k }
    private fun BatteryTable.cpu() = lines.sumOf { it.cpu ?: 0 }
    /** A minute with the app doing what it does, the battery going down by [mah], looked at in the end. */
    private fun minute(mah: Double, used: Long = 1000, lit: Boolean = true) { m.pass(60_000, used); left -= (mah * 1000).toLong(); b.look(state(lit = lit)) }

    @After fun nobodyKeepsTheBook() { BatteryUse.book = null }

    // ---- time and processor time ----

    @Test fun eachScreenGetsItsOwnTimeAndProcessorTime() {
        b.look(state())
        open(Kind.Still); m.pass(60_000, 3000)
        b.screen(Kind.Clip); m.pass(120_000, 12_000)
        b.screen(Kind.Screens); m.pass(5_000, 400)
        b.front(on = false, main = false); m.pass(30_000, 20)
        val t = b.table(1)
        assertEquals(listOf(Kind.Still, Kind.Clip, Kind.Screens, Kind.Away), listOf(Kind.Still, Kind.Clip, Kind.Screens, Kind.Away).filter { t.of(it) != null })
        assertEquals(60_000L to 3000L, t.of(Kind.Still)!!.let { it.ms to it.cpu }); assertEquals(120_000L to 12_000L, t.of(Kind.Clip)!!.let { it.ms to it.cpu })
        assertEquals(30_000L to 20L, t.of(Kind.Away)!!.let { it.ms to it.cpu })
        assertEquals(185_000, t.front.ms); assertEquals(15_400L, t.front.cpu)
        assertTrue(t.lines.none { it.about })
    }

    @Test fun aListWithMovingPreviewsIsAnActivityOfItsOwnAndEachPlayingClipCounts() {
        b.look(state()); open(Kind.Still); m.pass(10_000, 100)
        repeat(6) { b.play(Kind.Moving, true) }; b.play(Kind.Moving, true, video = false); m.pass(20_000, 900)
        repeat(6) { b.play(Kind.Moving, false) }; m.pass(1_000, 10) // the moving picture is still there
        b.play(Kind.Moving, false, video = false); b.play(Kind.Moving, false); m.pass(4_000, 5) // one "stops" too many changes nothing
        val t = b.table(1)
        assertEquals(14_000L, t.of(Kind.Still)!!.ms); assertEquals(21_000L, t.of(Kind.Moving)!!.ms); assertEquals(910L, t.of(Kind.Moving)!!.cpu)
        assertEquals("six clips for 20 s", 120_000L, t.of(Kind.Moving)!!.video); assertNull(t.of(Kind.Still)!!.video)
        // A clip opened over the list: the list isn't what is on screen, whatever still plays there.
        b.play(Kind.Moving, true); b.screen(Kind.Clip); b.play(Kind.Clip, true); m.pass(7_000, 70)
        assertEquals(7_000L, b.table(1).of(Kind.Clip)!!.ms); assertEquals(7_000L, b.table(1).of(Kind.Clip)!!.video)
    }

    @Test fun workIsMeasuredOnItsOwnThreadsAndTheRestIsWhatIsInFront() = runBlocking {
        BatteryUse.book = b; b.look(state()); open(Kind.Still)
        BatteryUse.during(Kind.Sync) {
            m.compute(500)
            withContext(Dispatchers.IO) { m.compute(1200); delay(5); m.compute(300) }
            // Several at once, each on a thread of its own.
            coroutineScope { List(4) { async(Dispatchers.Default) { m.compute(100); delay(3); m.compute(50) } }.awaitAll() }
            m.pass(40_000, 1700) // drawing and the like, by other threads
        }
        m.compute(77) // no longer part of it
        // (A thread tells its last stretch when it is let go of, which can be a moment after its work was waited for: it is counted then, not lost.)
        for (i in 1..500) if ((b.table(1).of(Kind.Sync)?.cpu ?: 0) < 2600) Thread.sleep(10)
        val t = b.table(1)
        assertEquals(2600L, t.of(Kind.Sync)!!.cpu); assertEquals(1777L, t.of(Kind.Still)!!.cpu); assertFalse(t.of(Kind.Sync)!!.about)
        assertEquals(40_000L to 40_000L, t.of(Kind.Sync)!!.ms to t.of(Kind.Still)!!.ms)
    }

    @Test fun workWithinWorkIsCountedOnce() = runBlocking {
        BatteryUse.book = b; b.look(state())
        BatteryUse.during(Kind.Backup) {
            m.compute(100)
            BatteryUse.during(Kind.SignIn) { m.compute(30); withContext(Dispatchers.IO) { m.compute(10) }; delay(2); m.compute(5) }
            BatteryUse.during(Kind.Backup) { m.compute(7) }
            m.compute(200); m.pass(1000)
        }
        val t = b.table(1)
        assertEquals(307L, t.of(Kind.Backup)!!.cpu); assertEquals(45L, t.of(Kind.SignIn)!!.cpu); assertEquals(352L, t.cpu())
        assertEquals("the same work twice at once is one time", 1000L, t.of(Kind.Backup)!!.ms)
    }

    /** The real picture check around a made-up model: the time it works, not the time a picture waits for its turn or for the app to be back. */
    @Test fun theModelsWorkIsThePictureChecksAndSoIsTheDataReadForIt() = runBlocking {
        BatteryUse.book = b; b.look(state()); open(Kind.Still); m.pass(60_000, 600)
        val still = object : LookNet.Guard { override fun opening() {}; override fun survived() {}; override suspend fun sound() = true; override fun refuse() {} }
        val model = object : LookEngine<LongArray> {
            override fun run(q: LongArray): FloatArray { m.compute(300); m.pass(400, 3); return floatArrayOf(1f) }
            override fun close() {}
        }
        val net = LookNet(this, { java.io.File("model") }, { model }, { true }, still, awake = { m.pass(5_000, 50) }, idleMs = 1)
        repeat(3) { assertNotNull(net.run(LongArray(0))); m.pass(1_000, 10) }
        val l = b.table(1).of(Kind.PictureCheck)!!
        assertEquals("3 looks of 0.4 s", 1_200L, l.ms); assertTrue("${l.cpu}", l.cpu!! in 900L..909L)
        // Android reads a video on threads of its own, which know nothing of the work they do it for.
        kotlin.concurrent.thread { BatteryUse.data(5); BatteryUse.here(Kind.PictureCheck) { BatteryUse.data(70_000) }; BatteryUse.data(6) }.join()
        assertEquals(70_000L, b.table(1).of(Kind.PictureCheck)!!.bytes); assertEquals(11L, b.table(1).of(Kind.Still)!!.bytes)
    }

    @Test fun aPictureCheckIsTimedWithItsClips() = runBlocking {
        BatteryUse.book = b; b.look(state()); open(Kind.Still); m.pass(120_000, 1200) // the list alone: 10 ms a second
        val answer = BatteryUse.during(Kind.PictureCheck, clips = 240) { m.compute(2000); m.pass(30_000, 6300); "looked" }
        assertEquals("looked", answer)
        val l = b.table(1).of(Kind.PictureCheck)!!
        assertEquals(240L, l.done); assertEquals(30_000L, l.ms)
        // Its own thread 2.0 s; of the 6.3 s of others the list keeps the 0.3 s it takes by itself, the rest is the model's threads.
        assertEquals(8000L, l.cpu); assertTrue(l.about); assertEquals(1500L, b.table(1).of(Kind.Still)!!.cpu)
        // One that fails counts no clips, and is over all the same.
        assertTrue(runCatching { BatteryUse.during(Kind.PictureCheck, clips = 50) { m.pass(1000); error("no") } }.isFailure)
        m.pass(9000)
        assertEquals(240L, b.table(1).of(Kind.PictureCheck)!!.done); assertEquals(31_000L, b.table(1).of(Kind.PictureCheck)!!.ms)
    }

    @Test fun withoutAnythingToGoByTheVideoLibrarysTimeIsHalved() {
        b.look(state()); open(Kind.Still); b.begin(Kind.Previews, video = true); m.pass(10_000, 4000); b.end(Kind.Previews, video = true)
        val t = b.table(1)
        assertEquals(2000L, t.of(Kind.Previews)!!.cpu); assertEquals(2000L, t.of(Kind.Still)!!.cpu); assertTrue(t.of(Kind.Previews)!!.about && t.of(Kind.Still)!!.about)
        assertEquals(10_000L, t.of(Kind.Previews)!!.video)
    }

    @Test fun withTheAppClosedAllOfItIsTheWorks() = runBlocking {
        BatteryUse.book = b; b.look(state(lit = false))
        BatteryUse.during(Kind.Backup) { m.compute(900); m.pass(60_000, 100) }
        assertEquals(1000L, b.table(1).of(Kind.Backup)!!.cpu); assertNull(b.table(1).of(Kind.Away)); assertFalse(b.table(1).of(Kind.Backup)!!.about)
        // Two at a time: by what each was measured at.
        BatteryUse.during(Kind.Download) { m.compute(100); BatteryUse.during(Kind.Sync) { m.compute(300); m.pass(1000, 40) } }
        val t = b.table(1)
        assertEquals(1440L, t.cpu()); assertEquals(1000L + 0, t.of(Kind.Backup)!!.cpu)
        assertTrue(t.of(Kind.Sync)!!.cpu!! > t.of(Kind.Download)!!.cpu!!)
    }

    /** A long calculation tells its time only when it is done. By then the app was closed: it is taken from the time it ran in, and nothing is counted twice. */
    @Test fun aLongCalculationIsFoundWhereItRan() {
        b.look(state()); open(Kind.Still); b.begin(Kind.Backup)
        val before = b.take(Kind.Backup)
        m.compute(50_000); m.pass(60_000); b.screen(Kind.Clip); m.pass(10_000, 300)
        b.back(before); b.end(Kind.Backup)
        val t = b.table(1)
        assertEquals(50_000L, t.of(Kind.Backup)!!.cpu); assertEquals(50_300L, t.cpu())
    }

    /** Downloads and a backup keep one thread from beginning to end, while the figures are looked at from others. What they compute is theirs all the way, not at the end only. */
    @Test fun workThatKeepsItsThreadIsToldAsItGoes() {
        fun <T> elsewhere(f: () -> T): T { var got: Result<T>? = null; Thread { got = runCatching(f) }.run { start(); join() }; return got!!.getOrThrow() }
        fun cpu(book: BatteryBook) = elsewhere { book.table(1).let { t -> listOf(Kind.Clip, Kind.Still, Kind.Download).map { t.of(it)?.cpu } } }
        b.look(state()); open(Kind.Clip); b.begin(Kind.Download); val before = b.take(Kind.Download)
        repeat(40) { m.compute(1500); m.pass(15_000, 650); b.data(10_000_000); b.did(Kind.Download); elsewhere { b.look(state()) } }
        assertEquals("while it runs", listOf(26_000L, null, 60_000L), cpu(b))
        assertEquals("if the process is ended here", listOf(26_000L, null, 60_000L), cpu(BatteryBook(m).apply { read(elsewhere { b.write() }) }))
        elsewhere { b.screen(Kind.Still) }
        repeat(4) { m.compute(1500); m.pass(15_000, 100); b.soFar(); elsewhere { b.look(state()) } }
        b.back(before); b.end(Kind.Download)
        assertEquals("and in the end", listOf(26_000L, 400L, 66_000L), cpu(b))
        m.compute(5000); m.pass(2000); b.soFar(); b.did(Kind.Download); assertEquals("its thread does something else now", 66_000L, cpu(b)[2])
    }

    /** The start of the app is a second or so of the processor: laid to "App closed" it would look like something at work in the background. */
    @Test fun whatStartingTakesIsNotTheClosedApps() {
        m.cpu = 900; b.starting(); m.pass(400, 300); b.look(state()); b.front(on = true, main = true); m.pass(300, 200); b.screen(Kind.Still); m.pass(60_000, 900)
        assertFalse(b.started())
        b.front(on = false, main = false); m.pass(3_600_000, 30)
        val t = b.table(1)
        assertEquals(30L, t.of(Kind.Away)!!.cpu); assertEquals(900L, t.of(Kind.Still)!!.cpu)
        // Until the first screen says what it is nothing else is known of it: halves.
        assertEquals(1300L, t.of(Kind.Start)!!.cpu); assertEquals(700L, t.of(Kind.Start)!!.ms); assertEquals(1L, t.of(Kind.Start)!!.done); assertEquals("all of it is somewhere, once", 2330L, t.cpu())
        // Started by Android for a sync; and for nothing.
        for (work in listOf(true, false)) {
            val m = Fake(cpu = 500); val b = BatteryBook(m); b.starting(); assertTrue(b.busy); b.look(state()); m.pass(200, 100)
            if (work) b.begin(Kind.Sync) else assertTrue(b.started())
            m.pass(5000, 400); b.end(Kind.Sync)
            assertEquals(600L, b.table(1).of(Kind.Start)!!.cpu); assertEquals(400L, b.table(1).of(if (work) Kind.Sync else Kind.Away)!!.cpu); assertFalse(b.busy || b.started())
        }
    }

    @Test fun severalThingsEndingAtOnceAreCountedOnceEach() {
        b.look(state()); open(Kind.Clip); listOf(Kind.Download, Kind.Sync, Kind.Backup).forEach { b.begin(it) }
        m.pass(5000, 700)
        listOf(Kind.Download, Kind.Sync, Kind.Backup).forEach { b.end(it) }; b.front(on = false, main = false); b.end(Kind.Sync); b.look(state())
        val t = b.table(1)
        for (k in listOf(Kind.Clip, Kind.Download, Kind.Sync, Kind.Backup)) assertEquals(k.name, 5000L, t.of(k)!!.ms)
        assertEquals(700L, t.cpu()); assertEquals(5000L, t.front.ms); assertFalse(b.busy)
        b.begin(Kind.Sync); m.pass(1000); b.end(Kind.Sync)
        assertEquals("one \"ended\" too many doesn't keep the next from counting", 6000L, b.table(1).of(Kind.Sync)!!.ms)
    }

    @Test fun dataGoesToTheWorkThatMovedItElseToWhatIsInFront() = runBlocking {
        BatteryUse.book = b; b.look(state()); open(Kind.Moving.let { Kind.Still }); b.play(Kind.Moving, true)
        Traffic.add(Traffic.Kind.Clips, 3_000_000, call = false)
        BatteryUse.during(Kind.Download) { withContext(Dispatchers.IO) { Traffic.add(Traffic.Kind.Clips, 40_000_000, call = false) }; BatteryUse.did(Kind.Download); BatteryUse.did(Kind.Download) }
        Traffic.add(Traffic.Kind.Pictures, 500_000, call = false)
        m.pass(1000)
        val t = b.table(1)
        assertEquals(3_500_000L, t.of(Kind.Moving)!!.bytes); assertEquals(40_000_000L, t.of(Kind.Download)!!.bytes); assertEquals(2L, t.of(Kind.Download)!!.done)
    }

    @Test fun withoutTheAppNothingIsKeptAndNothingFails() = runBlocking {
        assertEquals(3, BatteryUse.during(Kind.PictureCheck, clips = 1) { 3 }); BatteryUse.did(Kind.Sync); BatteryUse.data(5); BatteryUse.screen(Kind.Clip); BatteryUse.play(Kind.Clip, true)
        assertEquals("none", BatteryUse.brief())
    }

    // ---- the phone's battery ----

    @Test fun whatThePhoneDrewGoesToWhatWasInFrontByTheHour() {
        b.look(state()); open(Kind.Clip); repeat(30) { minute(9.0) }     // 540 mAh an hour
        b.screen(Kind.Still); repeat(30) { minute(5.0) }                   // 300 mAh an hour
        val t = b.table(1)
        assertEquals(4_907_000L, t.full)
        assertEquals(11.0, t.hourly(t.of(Kind.Clip)!!)!!, 0.05); assertEquals(6.1, t.hourly(t.of(Kind.Still)!!)!!, 0.05)
        assertEquals(8.56, t.hourly(t.front)!!, 0.05); assertEquals(8.56, t.percent(t.front.phone)!!, 0.05); assertEquals(420_000L, t.front.phone)
        assertEquals("the lines add up to it", t.front.phone, t.lines.mapNotNull { it.phone }.sum())
    }

    @Test fun betweenTwoLooksItIsSharedByTime() {
        b.look(state()); open(Kind.Still); m.pass(15_000); b.screen(Kind.Clip); m.pass(45_000); left -= 10_001; b.look(state())
        val t = b.table(1)
        assertEquals(2500L, t.of(Kind.Still)!!.phone); assertEquals(7501L, t.of(Kind.Clip)!!.phone)
        assertNull("no rate from a minute", t.hourly(t.front)); assertEquals(0.2, t.percent(t.front.phone)!!, 0.01)
    }

    @Test fun chargingIsNeverMixedIn() {
        b.look(state()); open(Kind.Clip); repeat(10) { minute(8.0) }
        // Plugged in: looked at the moment it is told; the counter goes up, and later stands.
        b.look(state(plugged = true)); repeat(20) { m.pass(60_000, 5000); left += 40_000; b.look(state(plugged = true)) }
        // Pulled out for a moment and in again between two looks on the charger, then out for good.
        b.look(state()); repeat(10) { minute(8.0) }
        val t = b.table(1)
        assertEquals(160_000L, t.of(Kind.Clip)!!.phone); assertEquals(20 * 60_000L, t.of(Kind.Clip)!!.phoneMs)
        assertEquals("time and processor time are those on battery too", 20 * 60_000L to 20_000L, t.of(Kind.Clip)!!.ms to t.of(Kind.Clip)!!.cpu)
        assertEquals(20 * 60_000L, t.charging)
    }

    @Test fun whatSaysNothingIsLeftOut() {
        b.look(state()); open(Kind.Clip); repeat(6) { minute(8.0) }
        fun same() { val l = b.table(1).of(Kind.Clip)!!; assertEquals(48_000L to 360_000L, l.phone to l.phoneMs) }
        same()
        m.pass(BatteryBook.MAX_GAP + 1); left -= 50_000; b.look(state()); same()                 // nothing was looked at for too long
        m.pass(60_000); m.slept += 3_600_000; left -= 20_000; b.look(state()); same()            // the phone slept
        m.pass(60_000); left += 9_000; b.look(state()); same()                                   // the gauge was corrected up
        m.pass(60_000); left -= 900_000; b.look(state()); same()                                 // and down, by more than a phone can draw
        m.pass(60_000); b.look(state(charge = null)); m.pass(60_000); b.look(state()); same()    // the phone didn't say
        m.pass(60_000); b.look(state(plugged = null)); m.pass(60_000); b.look(state()); same()
        b.look(state()); same()                                                                  // twice at the same moment
        minute(8.0); assertEquals(56_000L, b.table(1).of(Kind.Clip)!!.phone)                    // and it goes on
    }

    @Test fun aPhoneThatTellsNothingHasDashesAndNoNumbers() {
        val none = PhoneState(plugged = null)
        b.look(none); open(Kind.Clip); repeat(10) { m.pass(60_000); b.look(none) }
        val t = b.table(1); val l = t.of(Kind.Clip)!!
        assertEquals(600_000L, l.ms); assertNull(l.phone); assertNull(l.cpu); assertNull(l.bytes); assertNull(l.video); assertNull(t.full); assertNull(t.hourly(t.front)); assertNull(t.front.phone)
        assertEquals("–", BatteryUse.percent(t.percent(l.phone))); assertEquals("–", BatteryUse.time(l.cpu)); assertEquals("–", BatteryUse.size(l.bytes))
    }

    @Test fun workHasAFigureOnlyWhereItHadThePhoneToItself() {
        b.look(state(lit = false)); b.begin(Kind.Backup); repeat(9) { minute(3.0, lit = false) }
        assertNull("too short: the counter goes in steps", b.table(1).of(Kind.Backup)!!.phone)
        repeat(3) { minute(3.0, lit = false) }
        assertEquals(36_000L, b.table(1).of(Kind.Backup)!!.phone)
        // Another app on screen, another work beside it, or this app in front: not its own.
        b.look(state(lit = true)); repeat(12) { minute(9.0, lit = true) }
        b.look(state(lit = false)); b.begin(Kind.Download); repeat(12) { minute(4.0, lit = false) }; b.end(Kind.Download)
        open(Kind.Clip); b.look(state()); repeat(12) { minute(9.0) }
        assertEquals(36_000L to 720_000L, b.table(1).of(Kind.Backup)!!.let { it.phone to it.phoneMs })
        assertEquals("the app closed and nothing at work: other apps' doing, no figure", null, b.table(1).of(Kind.Away)?.phone)
    }

    /** The screen is looked at once a minute at most: a phone that was taken up in between used most of that minute's battery for its screen, not for the backup. */
    @Test fun theDarkIsWhatWasDarkAtBothEnds() {
        b.look(state(lit = false)); b.begin(Kind.Backup)
        repeat(4) { repeat(7) { minute(2.5, lit = false) }; minute(9.0, lit = true); m.pass(10_000); left -= 1_500; b.look(state(lit = false)) }
        assertEquals(70_000L to 28 * 60_000L, b.table(1).of(Kind.Backup)!!.let { it.phone to it.phoneMs })
        // The other way round nothing is lost: the app in front until the screen went dark.
        b.end(Kind.Backup); b.look(state()); open(Kind.Clip); repeat(5) { minute(8.0) }; m.pass(30_000); left -= 4_000; b.front(on = false, main = false); b.look(state(lit = false))
        assertEquals(44_000L to 330_000L, b.table(1).of(Kind.Clip)!!.let { it.phone to it.phoneMs })
    }

    /** The level is cut to whole percents: 6 can be nearly 7. A day that only saw an empty battery doesn't make the battery larger, and its percentages smaller. */
    @Test fun aFullBatteryIsReadWhereItsLevelWasHighest() {
        b.look(PhoneState(false, 80, 4_907_000L * 80 / 100, lit = true)); m.day++
        var charge = 4_907_000L * 69 / 1000; b.look(PhoneState(false, 6, charge, lit = true)); open(Kind.Clip)
        repeat(6) { m.pass(60_000); charge -= 8_000; b.look(PhoneState(false, 6, charge, lit = true)) }
        assertEquals(4_907_000L, b.table(1).full); assertEquals(9.78, b.table(1).let { it.hourly(it.front) }!!, 0.01)
    }

    @Test fun theCurrentIsReadInEitherUnit() {
        assertEquals(-450_000L, BatteryBook.microamps(-450)); assertEquals(-450_000L, BatteryBook.microamps(-450_000)); assertNull(BatteryBook.microamps(900)); assertNull(BatteryBook.microamps(0)); assertNull(BatteryBook.microamps(-90_000_000))
        for (unit in listOf(1, 1000)) {
            val m = Fake(); val b = BatteryBook(m); var left = 3_000_000L
            b.look(state(charge = left, current = -450L * unit)); b.front(on = true, main = true)
            repeat(20) { m.pass(60_000); left -= 7_500; b.look(state(charge = left, current = -450L * unit)) }
            assertTrue(b.raw(), "Current against charge: 1.00" in b.raw())
        }
    }

    // ---- Android's own counts ----

    private fun counts(clock: Long, cpu: Long, video: Long? = null) = buildMap { put(Count.Clock, clock); put(Count.Cpu, cpu); if (video != null) put(Count.Video, video) }
    @Test fun androidsCountsAreAddedAsDifferencesAndMayStartAgain() {
        fun is_(cpu: Long?, video: Long?) { val t = b.table(1); assertEquals(cpu, t.android[Count.Cpu]); assertEquals(video, t.android[Count.Video]) }
        b.counted(counts(9_000_000, 80_000, 500_000), 1); is_(null, null)                  // what was before isn't this record's
        b.counted(counts(9_600_000, 83_000, 540_000), 2); is_(3_000, 40_000)
        b.counted(counts(9_600_000, 83_000, 540_000), 3); is_(3_000, 40_000)               // read again: nothing new
        b.counted(counts(1_000, 200), 4); is_(3_200, 40_000)                                // unplugged from a charge: from nothing, and no video yet
        b.counted(counts(700_000, 5_200, 9_000), 5); is_(8_200, 49_000)
        b.counted(counts(9_000_000, 100, 10), 6); is_(8_300, 49_010)                        // started again and ran longer than before: seen by the processor time
        b.counted(emptyMap(), 7); is_(8_300, 49_010)                                        // nothing counted yet since the charge
        b.counted(counts(2_000, 50), 8); is_(8_350, 49_010)
    }

    /** A call that fails may have waited ten seconds for it, and two answers in the wrong order would look like counts that started again. */
    @Test fun androidIsAskedOnceAtATimeAndNotAgainRightAfterItFailed() {
        val hour = 3_600_000L; var now = 1_800_000_000_000L
        assertTrue(b.ask(now, hour)); assertFalse("still waiting for the answer", b.ask(now, hour)); assertFalse(b.ask(now + 10, 600_000))
        now += hour - 1; assertFalse("it never answered", b.ask(now, hour)); now++; assertTrue(b.ask(now, hour))
        b.counted(counts(1, 1), now + 5000); now += hour; assertFalse("from the answer on", b.ask(now, hour)); assertTrue(b.ask(now + 5000, hour))
        now -= 400 * 24 * hour; assertTrue("the clock was set back", b.ask(now, hour)); assertFalse(b.ask(now + 1, hour))
        b.clear(); assertTrue("cleared: where to count from is asked for anew", b.ask(now + 2, hour))
    }

    // ---- restarts, clocks, days ----

    /** The app ends in the middle and starts again, the phone too, the app is updated: each run counts its own time, and nothing before it was written is counted twice or taken away. */
    @Test fun aRestartAddsWhatIsNewAndNothingElse() {
        b.look(state()); open(Kind.Clip); b.begin(Kind.Download); b.play(Kind.Clip, true); b.did(Kind.Download, 3); b.data(1000); repeat(5) { minute(8.0, used = 2000) }
        b.counted(counts(1000, 100), 77)
        val kept = b.write()
        m.pass(20_000, 900) // lost: it wasn't written
        val before = BatteryBook(m).apply { read(kept) }.table(1)
        // The phone started again: every clock is lower than it was.
        val n = Fake(awake = 4_000, cpu = 350)
        val again = BatteryBook(n); n.pass(1_000, 50); again.read(kept)
        assertEquals("it is the same text", kept.lines().filter { it.startsWith("D") }, again.write().lines().filter { it.startsWith("D") }.take(1))
        again.front(on = true, main = true); again.screen(Kind.Clip); again.look(state(charge = 1_000_000)); n.pass(60_000, 2000); again.look(state(charge = 992_000))
        val t = again.table(1)
        assertEquals(before.of(Kind.Clip)!!.ms + 60_000, t.of(Kind.Clip)!!.ms); assertEquals(300_000L, before.of(Kind.Clip)!!.ms)
        assertEquals(48_000L, t.of(Kind.Clip)!!.phone); assertEquals(3L, t.of(Kind.Download)!!.done); assertEquals(1000L, t.of(Kind.Clip)!!.bytes); assertEquals(300_000L, t.of(Kind.Clip)!!.video)
        assertEquals("what starting took is counted, once", before.cpu() + 2400, t.cpu())
        again.counted(counts(1500, 140), 78); assertEquals(40L, again.table(1).android[Count.Cpu])
    }

    /** Before the first look nothing is known of the charger: the start of the app on the charger isn't taken for use of the battery. */
    @Test fun theStartIsCountedAsTheFirstLookFindsIt() {
        open(Kind.Still); m.pass(3_000, 1500); val kept = b.write(); assertTrue(kept, "Still/??-" in kept)
        b.look(state(plugged = true)); m.pass(1_000, 100)
        val t = b.table(1)
        assertTrue(t.lines.isEmpty()); assertEquals(4_000L, t.charging); assertFalse("?" in b.write())
    }

    @Test fun aClockThatIsSetChangesTheDayAndNothingElse() {
        b.look(state()); open(Kind.Clip); m.pass(60_000, 100); b.look(state())
        m.day += 400; m.pass(60_000, 100); b.look(state())
        m.day -= 400; m.pass(60_000, 100); b.look(state())
        assertEquals(120_000L, b.table(1).of(Kind.Clip)!!.ms); assertEquals("a day that hasn't come isn't shown", 120_000L, b.table(14).of(Kind.Clip)!!.ms)
        assertEquals(m.day, b.lastDay()!!.first)
        assertTrue(b.write().lines().filter { it.startsWith("R") }.all { l -> l.split('\t').drop(2).take(6).all { it.toLong() >= 0 } })
    }

    @Test fun fourteenDaysAreKeptAndEachPeriodIsItsOwn() {
        b.look(state()); open(Kind.Clip)
        repeat(20) { m.pass(60_000, 100); b.look(state()); m.day++ }
        m.day-- // the last of them is today
        assertEquals(listOf(1, 7, 14), listOf(1, 7, 14).map { (b.table(it).of(Kind.Clip)!!.ms / 60_000).toInt() })
        val kept = b.write(); assertEquals(14, kept.lines().count { it.startsWith("D") })
        assertEquals(14 * 60_000L, BatteryBook(m).apply { read(kept) }.table(14).of(Kind.Clip)!!.ms)
        m.day += 3; assertNull(b.table(1).of(Kind.Clip)); assertEquals(m.day - 3, b.lastDay()!!.first)
    }

    /** The rows that are copied are those the tables are made of, not also one from months ago or from a clock that was set ahead. */
    @Test fun theCopiedRowsAreOfTheSameDays() {
        for (d in listOf(-60L, 0L, 300L)) { m.day = 20_800 + d; b.look(state()); open(Kind.Clip); m.pass(60_000, 100); b.look(state()) }
        m.day = 20_800
        assertEquals(60_000L, b.table(14).of(Kind.Clip)!!.ms); assertTrue(b.raw(), "Clip/bw-: 60.0, 0.1, " in b.raw())
        assertEquals(1, Regex("""\d{4}-\d\d-\d\d""").findAll(b.raw()).count())
    }

    @Test fun aFileThatMakesNoSenseIsLeftOutLineByLine() {
        for (bad in listOf("", "nonsense", "battery\t2\nD\t1", "\u0000\u0000")) BatteryBook(m).let { it.read(bad); assertTrue(it.table(14).lines.isEmpty()) }
        val book = BatteryBook(m)
        book.read("battery\t1\nR\tClip/bw-\t5000\t10\nD\t${m.day}\t4907000\t80\nR\tClip/bw-\t60000\t-7\t0\t0\nR\tClip+Gone/bw-\t9000\t9\nR\tSync/bw-\t9000\t9\nR\tClip+Sync/bw-\t1000\tx\t1\t1\t0\t0\tSync:5:6\tWhat:1\t:\nA\tNone\t5\nA\tCpu\t12\nD\tx\nR\tClip/bw-\t7\nS\t5\tCpu:3\tWhat:9\n")
        val t = book.table(1)
        assertEquals(61_000L, t.of(Kind.Clip)!!.ms); assertEquals(1000L, t.of(Kind.Sync)!!.ms); assertEquals(12L, t.android[Count.Cpu]); assertEquals(6L, t.of(Kind.Sync)!!.bytes)
    }

    @Test fun clearForgetsAndGoesOnFromNow() {
        b.look(state()); open(Kind.Clip); b.begin(Kind.Sync); repeat(6) { minute(8.0) }; m.pass(30_000, 500); left -= 4_000; b.counted(counts(1, 1), 1)
        b.clear()
        assertTrue(b.table(14).lines.isEmpty()); assertNull(b.lastDay()); assertEquals(0L, b.countedAt)
        left -= 4_000; m.pass(30_000, 200); b.look(state())
        val t = b.table(1)
        assertEquals(30_000L to 30_000L, t.of(Kind.Clip)!!.ms to t.of(Kind.Sync)!!.ms); assertNull("the look before belonged to what was cleared", t.of(Kind.Clip)!!.phone)
        minute(8.0); assertEquals(8_000L, b.table(1).of(Kind.Clip)!!.phone)
    }

    /** Anything in any order: every line is at or above nothing, the processor time adds up to the process's own, and no time is longer than the time there was. */
    @Test fun whateverHappensItAddsUp() {
        for (seed in 1..60) {
            val r = Random(seed); val m = Fake(cpu = 0); var b = BatteryBook(m); var charge = 4_000_000L; var plugged = false
            var real = 0L; var used = 0L; var drawn = 0L; var lost = 0L; var turn: BatteryBook.Turn? = null; var on = false
            val work = Kind.entries.filter { !it.front }
            b.look(PhoneState(plugged, 80, charge))
            repeat(400) {
                when (r.nextInt(13)) {
                    0 -> b.front(r.nextBoolean(), r.nextInt(4) > 0)
                    1 -> b.screen(Kind.entries.filter { it.front && it != Kind.Away && it != Kind.Moving }.random(r))
                    2, 3 -> b.begin(work.random(r), r.nextBoolean())
                    4, 5 -> b.end(work.random(r), r.nextBoolean())
                    6 -> b.play(listOf(Kind.Moving, Kind.Clip).random(r), r.nextBoolean())
                    7 -> { plugged = r.nextInt(3) == 0; b.look(PhoneState(plugged, 80, charge, -400, lit = r.nextBoolean())) }
                    8 -> if (!on) { turn = b.take(work.random(r)); on = true } else { b.back(turn); on = false }
                    9 -> b.look(PhoneState(plugged, 80, charge.takeIf { r.nextInt(5) > 0 }, -400, lit = r.nextBoolean()))
                    10 -> if (r.nextInt(8) == 0 && !on) { // the app ends and starts again
                        val kept = b.write(); val lastCpu = m.cpu; m.cpu = 0; m.awake = r.nextLong(1_000_000); b = BatteryBook(m); b.read(kept); lost += lastCpu; b.look(PhoneState(plugged, 80, charge)) }
                    11 -> when (r.nextInt(4)) { 0 -> b.starting(); 1 -> b.started(); 2 -> b.soFar(); else -> if (r.nextInt(8) == 0) { b.clear(); real = 0; used = 0; drawn = 0 } }
                    else -> if (r.nextInt(6) == 0) m.slept += r.nextLong(100_000)
                }
                val ms = r.nextLong(90_000); val cpu = r.nextLong(20_000)
                real += ms; used += cpu
                if (on && r.nextBoolean()) { m.compute(cpu); m.awake += ms } else m.pass(ms, cpu)
                val x = r.nextLong(1 + ms / 20); if (!plugged) { charge -= x; drawn += x } else charge += x
            }
            if (on) b.back(turn)
            b.look(PhoneState(plugged, 80, charge))
            val t = b.table(1)
            val all = b.write().lines().filter { it.startsWith("R") }.map { it.split('\t') }
            assertEquals("seed $seed: all time is in one row", real, all.sumOf { it[2].toLong() }); assertEquals("seed $seed: and all processor time", used, all.sumOf { it[3].toLong() })
            val battery = all.filter { it[1].substringAfterLast('/')[0] != 'c' }.sumOf { it[3].toLong() }
            assertTrue("seed $seed: ${t.cpu()} of $battery", kotlin.math.abs(t.cpu() - battery) <= t.lines.size)
            for (l in t.lines) { assertTrue(l.ms in 0..real); assertTrue((l.cpu ?: 0) >= 0 && (l.phone ?: 0) >= 0 && (l.bytes ?: 0) >= 0 && (l.video ?: 0) >= 0); assertTrue(l.phoneMs <= l.ms) }
            assertTrue("seed $seed: ${t.front.phone} of $drawn", (t.front.phone ?: 0) <= drawn)
        }
    }

    // ---- what it costs and what it says ----

    @Test fun aReadingCostsNextToNothing() {
        val real = object : Meters {
            override fun awake() = System.nanoTime() / 1_000_000
            override fun elapsed() = awake()
            override fun cpu() = java.lang.management.ManagementFactory.getThreadMXBean().currentThreadCpuTime / 1_000_000
            override fun threadCpu() = java.lang.management.ManagementFactory.getThreadMXBean().currentThreadCpuTime
            override fun today() = LocalDate.now().toEpochDay()
        }
        val b = BatteryBook(real); b.look(state()); b.front(on = true, main = true); b.screen(Kind.Still)
        fun each(n: Int, f: (Int) -> Unit): Double { repeat(n) { f(it) }; val t = System.nanoTime(); repeat(n) { f(it) }; return (System.nanoTime() - t) / 1000.0 / n }
        val change = each(20_000) { b.play(Kind.Moving, it % 2 == 0) }
        val turn = each(20_000) { b.back(b.take(Kind.Sync)) }
        val data = each(20_000) { b.data(8192) }
        val look = each(5_000) { b.look(state()) }
        val table = each(200) { b.table(14) }
        println("BATTERY a change %.2f µs, a coroutine's turn on a thread %.2f µs, a piece of data %.2f µs, a look (without asking the phone) %.2f µs, the table %.1f µs".format(change, turn, data, look, table))
        // Generous: this computer is shared. A hundred changes a minute would be 0.05 % of it at this limit.
        assertTrue("$change $turn $data $look", change < 300 && turn < 300 && data < 100 && look < 500)
    }

    @Test fun theTextHasKindsTimesAndCountsOnly() {
        b.look(state()); open(Kind.Clip); b.play(Kind.Clip, true); repeat(10) { minute(8.0, used = 6000) }; b.begin(Kind.Download); b.did(Kind.Download, 4); minute(8.0); b.end(Kind.Download)
        BatteryUse.book = b
        val said = BatteryUse.brief().lines()
        assertEquals("7 days, on battery: in front 11m 00s, phone 1.8%, 9.8% an hour (whole phone)", said[0])
        assertEquals("  Watching clips: 11m 00s, CPU 1m 01s (5.5 s a minute), video 11m 00s, phone 1.8%, 9.8% an hour", said[1])
        assertEquals("  Downloads: 1m 00s, 4 done", said[2]); assertEquals(3, said.size)
        assertTrue(b.raw(), "Clip+Download/bw-: 60.0, 1.0, 8.0 (60.0)" in b.raw())
        assertEquals("WorkManager: ProcessCommand", PhoneMeters.plain("WorkManager: ProcessCommand"))
        assertEquals("# (#)", PhoneMeters.plain("0f1e2d3c-aaaa-4bbb-8ccc-0123456789ab (12)"))
        assertEquals("ExoPlayer:Playb" to 1.5, PhoneMeters.threadLine("123 (ExoPlayer:Playb) S 1 2 3 4 5 6 7 8 9 10 100 50 0 0 20 0", 100))
        assertEquals("OkHttp" to 0.03, PhoneMeters.threadLine("123 (OkHttp api.some) S 1 2 3 4 5 6 7 8 9 10 1 2 0 0 20 0", 100))
        assertEquals("Thread-#", PhoneMeters.threadLine("9 (Thread-12) R 1 2 3 4 5 6 7 8 9 10 1 2 0", 100).first); assertEquals("a) b", PhoneMeters.threadLine("9 (a) b) R 1 2 3 4 5 6 7 8 9 10 1 2 0", 100).first)
    }

    @Test fun theRowInSettingsSaysTheLastDay() {
        val today = LocalDate.ofEpochDay(m.day)
        assertEquals("Battery used" to "Nothing yet.", app.redgrab.ui.batterySaid(b.lastDay(), today))
        b.look(state()); open(Kind.Clip); m.pass(42_000); assertEquals("Battery used" to "Today: 42s in front.", app.redgrab.ui.batterySaid(b.lastDay(), today))
        repeat(10) { minute(8.0) }
        assertEquals("Battery used · 1.6%" to "Today: 10m 42s in front, 9.1% an hour, whole phone.", app.redgrab.ui.batterySaid(b.lastDay(), today))
        m.day++; b.front(on = false, main = false); m.pass(5000)
        assertTrue(app.redgrab.ui.batterySaid(b.lastDay(), today.plusDays(1)).second.startsWith("Yesterday: 10m 42s"))
    }
}
