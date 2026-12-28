package app.redgrab

import java.nio.ByteBuffer

/**
 * Where in an MP4 video the pictures are that Android's reader will ask for: read from its table of contents, so that they can be
 * fetched side by side instead of one after another. Only a guess ahead: what Android then asks for decides, whatever is found here.
 */
internal object FilmPlaces {
    /** [start] is how the file begins. The places of the last whole picture (one that needs no other) at or before each of [moments], a share of the length; none when the table isn't all in [start] or isn't understood. */
    fun of(start: ByteArray, moments: DoubleArray): List<LongRange> = try { video(ByteBuffer.wrap(start), moments) } catch (_: RuntimeException) { emptyList() }

    private class Box(val from: Int, val to: Int)

    /** The parts in [b] from [from] to [to], by name. A part named twice: [each] has them all. */
    private fun parts(b: ByteBuffer, from: Int, to: Int, each: (String, Box) -> Unit) {
        var at = from
        while (at + 8 <= to) {
            var n = b.getInt(at).toLong() and 0xffffffffL; var head = 8
            if (n == 1L) { n = b.getLong(at + 8); head = 16 }
            if (n < head) return
            val name = String(CharArray(4) { (b.get(at + 4 + it).toInt() and 255).toChar() })
            // (The pictures themselves are longer than what is here; the table must not be.)
            if (at + n > to) { if (name == "moov") throw IllegalArgumentException("not all of it"); return }
            each(name, Box(at + head, (at + n).toInt())); at += n.toInt()
        }
    }

    private fun video(b: ByteBuffer, moments: DoubleArray): List<LongRange> {
        var found = emptyList<LongRange>()
        parts(b, 0, b.limit()) { n, moov -> if (n == "moov") parts(b, moov.from, moov.to) { t, trak -> if (t == "trak" && found.isEmpty()) found = track(b, trak, moments) } }
        return found
    }

    private fun track(b: ByteBuffer, trak: Box, moments: DoubleArray): List<LongRange> {
        val p = HashMap<String, Box>()
        fun into(x: Box) { parts(b, x.from, x.to) { n, y -> if (n == "mdia" || n == "minf" || n == "stbl") into(y) else p[n] = y } }
        into(trak)
        val kind = p["hdlr"] ?: return emptyList()
        if (b.getInt(kind.from + 8) != 0x76696465) return emptyList() // "vide"
        fun count(x: Box) = b.getInt(x.from + 4).also { require(it in 0..(x.to - x.from) / 4) }
        // When each picture comes: runs of so many, so long each.
        val stts = p.getValue("stts"); val runs = count(stts)
        var length = 0L; for (i in 0 until runs) length += b.getInt(stts.from + 8 + 8 * i).toLong() * b.getInt(stts.from + 12 + 8 * i)
        fun at(time: Long): Int { var t = 0L; var n = 0; for (i in 0 until runs) { val c = b.getInt(stts.from + 8 + 8 * i); val d = b.getInt(stts.from + 12 + 8 * i); if (time < t + c.toLong() * d) return n + ((time - t) / d).toInt(); t += c.toLong() * d; n += c }; return n - 1 }
        val stsz = p.getValue("stsz"); val alike = b.getInt(stsz.from + 4); val all = b.getInt(stsz.from + 8)
        fun size(i: Int) = if (alike != 0) alike else b.getInt(stsz.from + 12 + 4 * i)
        val whole = p["stss"]?.let { s -> IntArray(count(s)) { b.getInt(s.from + 8 + 4 * it) - 1 } }
        val near = p["stco"]; val far = p["co64"]; val chunks = count(near ?: far ?: return emptyList())
        fun chunk(i: Int) = if (near != null) b.getInt(near.from + 8 + 4 * i).toLong() and 0xffffffffL else b.getLong(far!!.from + 8 + 8 * i)
        val stsc = p.getValue("stsc"); val kinds = b.getInt(stsc.from + 4).also { require(it in 1..(stsc.to - stsc.from) / 12) }
        fun place(picture: Int): LongRange {
            var first = 0
            for (k in 0 until kinds) {
                val c0 = b.getInt(stsc.from + 8 + 12 * k) - 1; val each = b.getInt(stsc.from + 12 + 12 * k); val c1 = if (k + 1 < kinds) b.getInt(stsc.from + 20 + 12 * k) - 1 else chunks
                val here = (c1 - c0).toLong() * each
                if (picture < first + here) { val c = c0 + (picture - first) / each; var at = chunk(c); for (i in first + (c - c0) * each until picture) at += size(i); return at until at + size(picture) }
                first += here.toInt()
            }
            throw IllegalArgumentException("no such picture")
        }
        return moments.map { m -> val i = at((length * m).toLong()).coerceIn(0, all - 1); place(whole?.lastOrNull { it <= i } ?: whole?.firstOrNull() ?: i) }.distinct()
    }
}
