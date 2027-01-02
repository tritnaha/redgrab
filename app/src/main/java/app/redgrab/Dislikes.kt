package app.redgrab

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.abs
import kotlin.math.roundToInt

/** What you don't want to see: a kind of clip said in words, everything of one creator, or a single clip. */
sealed interface Disliked {
    /** One name for the same thing, however often it is disliked. */
    val key: String
    /** For a chip or a line in Settings. */
    val label: String

    data class Kind(val want: Want) : Disliked {
        override val key get() = if (want.concept != null) "kind:${want.concept}" else "words:${want.text}"
        override val label get() = DislikeWords.label(want)
    }
    data class By(val creator: Creators.Creator) : Disliked {
        override val key get() = "by:${creator.key}"
        override val label get() = creator.label
    }
    data class One(val clip: String) : Disliked {
        override val key get() = "clip:$clip"
        override val label get() = "This clip"
    }
}

/**
 * A clip a description was said of. [v]: what the picture check made of its picture ([Vec]), for own words, which learn from it; null as
 * long as nobody has looked, and again when another model comes. [thumb] is where its picture is, so that it can be looked at then. [at]
 * below 0: among the wrong ones only because it was opened then, which up to 13.129 was taken for that: it stays shown.
 */
data class Example(val clip: String, val at: Long, val v: String? = null, val thumb: String? = null)

/**
 * One thing you disliked. [on] and when that was last changed ([switched]); for a description also the clips it was said of
 * ([disliked]), those it was wrong about ([wrong]), both newest first, and for own words what the model made of them ([said]).
 */
data class Dislike(
    val what: Disliked, val made: Long, val on: Boolean = true, val switched: Long = made,
    val disliked: List<Example> = emptyList(), val wrong: List<Example> = emptyList(), val said: String? = null,
) {
    val key get() = what.key
    val label get() = what.label
    /** In your own words: it learns from the clips disliked for it. A known kind doesn't, it only got worse by that. */
    val learns get() = (what as? Disliked.Kind)?.want?.let { it.concept == null } == true
    /** So many clips you have said something of it for. */
    val clips get() = disliked.size + toldWrong
    /** Those you said it was wrong about. */
    val toldWrong get() = wrong.count { it.at > 0 }

    /** With [e] among the disliked, or among the wrong ones: a clip is in one of the two, as you said last. */
    fun with(e: Example, wrong: Boolean): Dislike {
        // What is known of it already is kept: its picture needn't be looked at twice.
        val had = (disliked + this.wrong).firstOrNull { it.clip == e.clip }
        val full = e.copy(v = e.v ?: had?.v, thumb = e.thumb ?: had?.thumb)
        fun others(l: List<Example>) = l.filter { it.clip != e.clip }
        return copy(disliked = Dislikes.kept(if (wrong) others(disliked) else listOf(full) + others(disliked)),
            wrong = Dislikes.kept(if (wrong) listOf(full) + others(this.wrong) else others(this.wrong)))
    }

    /** Without [clip] among the disliked. */
    fun notOf(clip: String) = if (disliked.none { it.clip == clip }) this else copy(disliked = disliked.filter { it.clip != clip })

    /** With nothing said of [clip], neither that it is one nor that it isn't. */
    fun forget(clip: String) = notOf(clip).let { d -> if (d.wrong.none { it.clip == clip }) d else d.copy(wrong = d.wrong.filter { it.clip != clip }) }

    /** What was said of [clip] taken back: that, and whether it is on, is as it [was]. What was said of other clips since, and learned, stays. */
    fun without(clip: String, was: Dislike): Dislike {
        fun back(now: List<Example>, then: List<Example>) = Dislikes.kept((now.filter { it.clip != clip } + then.filter { it.clip == clip }).sortedByDescending { abs(it.at) })
        return copy(on = was.on, switched = was.switched, disliked = back(disliked, was.disliked), wrong = back(wrong, was.wrong))
    }

    fun switch(to: Boolean, now: Long) = if (to == on) this else copy(on = to, switched = now)
}

/** Vectors as text, for the rules' file and the backup. */
internal object Vec {
    /** 8 bits a number: enough to learn from ([LookHeads.learned] brings them back to length 1). */
    fun small(v: FloatArray): String? {
        val top = v.maxOfOrNull { abs(it) } ?: return null
        if (!top.isFinite() || top <= 0f || v.any { !it.isFinite() }) return null
        return Base64.getEncoder().encodeToString(ByteArray(v.size) { (v[it] / top * 127).roundToInt().toByte() })
    }
    fun small(s: String): FloatArray? = bytes(s)?.let { b -> FloatArray(b.size) { b[it].toFloat() } }

    /** As they are, one after the other: what the model made of sentences is what a line starts from. */
    fun whole(v: List<FloatArray>): String = ByteBuffer.allocate(v.sumOf { it.size } * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> v.forEach { it.forEach(b::putFloat) } }.array()
        .let(Base64.getEncoder()::encodeToString)
    fun whole(s: String, size: Int): List<FloatArray>? = bytes(s)?.takeIf { it.isNotEmpty() && it.size % (size * 4) == 0 }?.let { b ->
        val f = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer(); List(b.size / (size * 4)) { FloatArray(size).also(f::get) } }

    private fun bytes(s: String): ByteArray? = runCatching { Base64.getDecoder().decode(s) }.getOrNull()
}

/** Everything you disliked, newest first. A list that is never changed in place: each change makes a new one. */
data class Dislikes(val list: List<Dislike> = emptyList()) {
    private val byKey by lazy { list.associateBy { it.key } }
    operator fun get(key: String): Dislike? = byKey[key]
    val isEmpty get() = list.isEmpty()

    /** The descriptions that are switched on: with none of them, no picture is looked at. */
    val kinds: List<Dislike> by lazy { list.filter { it.on && it.what is Disliked.Kind } }
    /** The creators hidden, by [Creators.Creator.key]. */
    val creators: Map<String, Dislike> by lazy { list.filter { it.on && it.what is Disliked.By }.associateBy { (it.what as Disliked.By).creator.key } }
    /** Clips hidden for themselves: those disliked alone, and those a description that is on was said of. */
    val clips: Map<String, Dislike> by lazy {
        HashMap<String, Dislike>().also { m -> for (d in kinds) d.disliked.forEach { m.putIfAbsent(it.clip, d) }; list.forEach { d -> (d.what as? Disliked.One)?.let { if (d.on) m[it.clip] = d } } }
    }
    /** Every clip that was ever disliked, whatever is switched on now: none of them speaks for what you like ([Taste]). */
    val said: Set<String> by lazy { list.flatMapTo(HashSet()) { d -> d.disliked.map { it.clip } + listOfNotNull((d.what as? Disliked.One)?.clip) } }

    /** Clips you had shown although a description was against them: you want to see them, so no other one hides them by their picture either. (Disliked since, one is in [clips].) */
    val shown: Set<String> by lazy { list.flatMapTo(HashSet()) { d -> d.wrong.map { it.clip } } }

    /** Without what the descriptions have learned: what you chose yourself, and which clips are hidden for it. */
    fun unlearned() = Dislikes(list.map { d -> d.copy(disliked = d.disliked.map { Example(it.clip, it.at) }, wrong = emptyList(), said = null) })

    /** [d] in place of the one of the same kind, or first. */
    fun with(d: Dislike) = Dislikes(if (this[d.key] != null) list.map { if (it.key == d.key) d else it } else listOf(d) + list)
    fun without(key: String) = if (this[key] == null) this else Dislikes(list.filter { it.key != key })

    fun json(): JSONObject = JSONObject().put("format", 2).put("model", MODEL).put("rules", JSONArray().also { a -> list.forEach { a.put(json(it)) } })

    companion object {
        /** The model the vectors are of ([LookModel]): those of another one say nothing to it. (The file "look-2" is the same one, rounded otherwise.) */
        const val MODEL = "look-1"
        /** So many clips of each sort are learned from; of the ones before them only the names are kept, so that they stay hidden (or shown). */
        const val LEARN = 60
        const val NAMES = 500

        internal fun kept(l: List<Example>): List<Example> = l.take(NAMES).mapIndexed { i, e -> if (i < LEARN || e.v == null && e.thumb == null) e else e.copy(v = null, thumb = null) }

        /** Said on their own, or together ("hot women"), these mean nearly every clip there is. */
        private val EVERYTHING = ("women woman girls girl ladies lady females female chicks chick babes babe people person persons human humans couple couples pair body bodies sex porn porno xxx nsfw adult nude nudes " +
            "nudity naked hot sexy horny beautiful pretty cute ugly bad boring weird good real young old new having fuck fucking fucked sexual video videos clip clips gif gifs picture pictures photo photos image images content stuff " +
            "thing things everything anything something all any every some other others this that these those it them and or with in on of the a an to is are who").split(' ').toSet()

        /** Too wide to hide by: "women" alone would leave nothing. The sheet asks for more words then. */
        fun tooWide(w: Want): Boolean = w.concept == null && w.text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.let { ws -> ws.all { it in EVERYTHING } || ws.sumOf { it.length } < 2 }

        private fun json(d: Dislike): JSONObject = JSONObject().put("made", d.made).put("on", d.on).put("switched", d.switched).also { o ->
            when (val w = d.what) {
                is Disliked.Kind -> { o.putOpt("concept", w.want.concept).put("text", w.want.text).putOpt("said", d.said); if (d.disliked.isNotEmpty()) o.put("disliked", examples(d.disliked)); if (d.wrong.isNotEmpty()) o.put("wrong", examples(d.wrong)) }
                is Disliked.By -> o.put("site", w.creator.source.name).put("name", w.creator.name)
                is Disliked.One -> o.put("clip", w.clip)
            }
        }
        private fun examples(l: List<Example>) = JSONArray().also { a -> l.forEach { a.put(JSONObject().put("clip", it.clip).put("at", it.at).putOpt("v", it.v).putOpt("thumb", it.thumb)) } }

        /**
         * Reads [o], from the app's own file or a backup. What can't be read is left out, not the whole of it; what another model
         * made of pictures and words is dropped, and the pictures are looked at again. Throws only when it is no list of rules at all.
         */
        fun read(o: JSONObject): Dislikes {
            val a = o.getJSONArray("rules"); val same = o.optString("model") == MODEL; val said = o.optInt("format", 1) >= 2
            return Dislikes((0 until a.length()).mapNotNull { i -> runCatching { one(a.getJSONObject(i), same, said) }.getOrNull() }.groupBy { it.key }.values.map(::one))
        }

        /** What was typed twice in other words, and is one kind by now: it hides as long as one of them did. */
        private fun one(same: List<Dislike>): Dislike = same.reduce(::both).let { d -> same.filter { it.on }.maxByOrNull { it.switched }?.let { d.copy(on = true, switched = it.switched) } ?: d }

        /** [said]: what stands there as wrong was called so, not only opened. */
        private fun one(o: JSONObject, same: Boolean, said: Boolean): Dislike {
            fun word(k: String, most: Int) = o.getString(k).also { require(it.isNotBlank() && it.length <= most) }
            val what = when {
                // (A known kind is called what it is called now: "cartoon" was its name here once.)
                o.has("concept") -> Disliked.Kind(DislikeWords.of(word("concept", 60)))
                // (What was typed up to 13.129 may be a kind of its own by now: "pegging" was only words then.)
                o.has("text") -> word("text", 600).let { t -> Disliked.Kind((if (said) null else DislikeWords.read(t).singleOrNull()?.takeIf { it.concept != null }) ?: Want(null, t)) }
                o.has("site") -> Disliked.By(Creators.Creator(OnlineSource.valueOf(o.getString("site")), word("name", 200)))
                else -> Disliked.One(word("clip", 80).also { require(Clip.validId(it)) })
            }
            fun examples(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty().mapNotNull { e ->
                Example(e.optString("clip").takeIf(Clip::validId) ?: return@mapNotNull null, e.optLong("at"), if (same && e.has("v")) e.getString("v") else null,
                    e.optString("thumb").takeIf { it.startsWith("http") && it.length < 2000 }) }.distinctBy { it.clip }
            val made = o.optLong("made")
            val wrong = examples("wrong").map { if (said) it else Example(it.clip, -it.at) }; val not = wrong.mapTo(HashSet()) { it.clip }
            return Dislike(what, made, o.optBoolean("on", true), o.optLong("switched", made), kept(examples("disliked").filter { it.clip !in not }), kept(wrong), if (same && o.has("said")) o.getString("said") else null)
        }

        /** One of two of the same kind: it learns from the clips of both, and is on or off as it was switched last. */
        private fun both(a: Dislike, b: Dislike): Dislike {
            // A clip that is an example here and a mistake there: whichever was said last.
            val all = (a.disliked.map { it to false } + a.wrong.map { it to true } + b.disliked.map { it to false } + b.wrong.map { it to true })
                .groupBy { it.first.clip }.values.map { same -> same.maxBy { abs(it.first.at) }.let { (e, w) -> e.copy(v = same.firstNotNullOfOrNull { it.first.v }, thumb = same.firstNotNullOfOrNull { it.first.thumb }) to w } }
                .sortedByDescending { abs(it.first.at) }
            val last = if (b.switched > a.switched) b else a
            return a.copy(made = minOf(a.made, b.made), on = last.on, switched = last.switched, disliked = kept(all.filter { !it.second }.map { it.first }), wrong = kept(all.filter { it.second }.map { it.first }), said = a.said ?: b.said)
        }

        /** A backup's rules added to yours: what both have learns from the clips of both, and is on or off as it was switched last. */
        fun merge(mine: Dislikes, theirs: Dislikes): Dislikes {
            return Dislikes(mine.list.map { m -> theirs[m.key]?.let { both(m, it) } ?: m } + theirs.list.filter { mine[it.key] == null })
        }
    }
}

/**
 * Keeps [Dislikes] in one file of the app's own. It is written to the side and put in place whole, so that closing the app half way
 * leaves the one before; one that can't be read is set aside and the list starts empty. [later] runs the writing.
 */
class DislikeStore(private val file: File, private val later: (() -> Unit) -> Unit = { w -> background.launch { w() } }) {
    private val held = MutableStateFlow<Dislikes?>(null)
    private val writing = Any()
    private var written: Dislikes? = null

    /** The list, and each change of it. Null until it has been read. */
    val flow: StateFlow<Dislikes?> get() = held

    /** The list as it is. The first time it is read from the phone: not on the main thread. */
    fun now(): Dislikes = held.value ?: synchronized(this) { held.value ?: read().also { written = it; held.value = it } }

    /** Changes the list at once; the file follows. */
    fun change(how: (Dislikes) -> Dislikes): Dislikes {
        val (before, after) = synchronized(this) { now().let { b -> b to how(b).also { held.value = it } } }
        if (after != before) later(::save)
        return after
    }

    private fun save() = synchronized(writing) {
        val d = held.value ?: return
        if (d === written) return
        runCatching {
            val side = File(file.path + ".new")
            side.outputStream().use { it.write(d.json().toString().toByteArray()); it.fd.sync() }
            java.nio.file.Files.move(side.toPath(), file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            written = d
        }.onFailure { AppLog.w("Dislikes couldn't be stored: ${it.javaClass.simpleName}") }
        Unit
    }

    private fun read(): Dislikes {
        if (!file.exists()) return Dislikes()
        return runCatching { Dislikes.read(JSONObject(file.readText())) }.getOrElse {
            AppLog.w("Dislikes couldn't be read (${it.javaClass.simpleName}): the file is kept as ${file.name}.damaged and the list starts empty")
            runCatching { file.copyTo(File(file.path + ".damaged"), overwrite = true) }
            Dislikes()
        }
    }

    private companion object { val background = CoroutineScope(SupervisorJob() + Dispatchers.IO) }
}
