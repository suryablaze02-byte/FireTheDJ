package com.autodj.dj

import com.autodj.analysis.Camelot
import com.autodj.analysis.GenreResult
import com.autodj.analysis.Genres
import com.autodj.model.TrackInfo
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.random.Random

/** How long a set to build: its songs, and how many to choose them from. */
enum class SetLength(val phrase: String, val line: String, val label: String, val spoken: String, val songs: Int, val checks: Int) {
    HALF_HOUR("Quick blast", "Straight to the good bit", "30 min", "30 minutes", 9, 30),
    ONE_HOUR("Pre-party", "While everyone gets ready", "1 hr", "1 hour", 18, 60),
    TWO_HOURS("House party", "A proper night in", "2 hr", "2 hours", 36, 100),
    THREE_HOURS("Big night", "Dinner, dancing, one more song", "3 hr", "3 hours", 54, 130),
    FOUR_HOURS("Till sunrise", "Nobody is going home", "4 hr", "4 hours", 72, 160),
}

/** The stretches of a set, in the order they come. */
enum class SetPart(val label: String) { WARM_UP("Warm up"), BUILD("Build"), PEAK("Peak"), REST("Rest"), FINISH("Finish") }

/**
 * Picks a whole set from [pool] and puts it in order. Every song in the pool is measured against
 * every other once; [build] then tries many thousands of complete running orders and keeps the
 * one that mixes best from start to finish, rather than choosing one song at a time.
 *
 * Never broken, however few songs that leaves: no song twice (other versions count as the same
 * song), no doubted tempo or key, no tempo jump the decks can't match, nobody back to back, and
 * no artist more than twice in an hour. A pool that can't fill the length gives a shorter set.
 */
class SetBuilder(songs: List<Song>) {
    /** A song to choose from. [appeal] 0..1: how much it deserves a place (a hit, a liked song). [language]: the one asked for that it is sung in. */
    class Song(val track: TrackInfo, val appeal: Double = 0.5, val liked: Boolean = false, val language: String? = null)

    /** A place in the finished set, and why the song is there. */
    class Pick(val track: TrackInfo, val part: SetPart, val energy: Double, val why: String)

    /** The songs that may be used: each one fit to mix, and no song twice. */
    val pool: List<Song> = oncePerSong(songs.filter { unfit(it.track) == null })

    private val n = pool.size
    private val indexOf = pool.indices.associateBy { pool[it].track.uri }
    private val shape = SetShape(pool.map { it.track })
    private val energy = DoubleArray(n) { shape.energyOf(pool[it].track) }

    /** Each song's artists as numbers, so checking an order compares no text. */
    private val artists: Array<IntArray>
    private val artistCount: Int

    /** What going from one song to another costs, as the planner sees it. */
    private val mix: Array<DoubleArray>

    /** When the songs are of several genres, or several languages: which of them each song is (or -1). */
    private val kinds: List<IntArray>

    /** How many songs there are of each kind, for each of [kinds]. */
    private val kindCounts: List<IntArray>

    /** Pairs that can open the set together (the Double start). */
    private val openings: Set<Pair<Int, Int>>

    init {
        val ids = HashMap<String, Int>()
        artists = Array(n) { i -> artistsOf(pool[i].track.artist).map { ids.getOrPut(it) { ids.size } }.toIntArray() }
        artistCount = ids.size
        kinds = listOf(pool.map { it.track.genreFamily }, pool.map { it.language }).mapNotNull { of ->
            val names = of.filterNotNull().distinct()
            if (names.size < 2) null else IntArray(n) { names.indexOf(of[it]) }
        }
        kindCounts = kinds.map { of -> IntArray(of.max() + 1) { k -> of.count { it == k } } }
        mix = Array(n) { a -> DoubleArray(n) { b -> if (a == b) 0.0 else SetPlanner.transitionCost(pool[a].track, pool[b].track) } }
        openings = DoubleStart.pairs(pool.map { it.track }).mapNotNullTo(HashSet()) { p ->
            val a = indexOf[p.a.uri]
            val b = indexOf[p.b.uri]
            if (a != null && b != null) a to b else null
        }
    }

    /**
     * The best running order of [count] songs found for a set of [wanted] (the same, unless only
     * the start of a set is needed now). [prefix] is what has already played: it stays first, as it
     * is. [avoid] are songs to use less, so building again gives another set. Fewer songs come
     * back when more would mean a bad mix.
     */
    fun build(
        wanted: Int,
        count: Int = wanted,
        prefix: List<TrackInfo> = emptyList(),
        avoid: Set<String> = emptySet(),
        random: Random = Random.Default,
    ): List<TrackInfo> {
        val fixed = prefix.mapNotNull { indexOf[it.uri] }.toIntArray()
        var size = minOf(count, n)
        if (size <= fixed.size) return fixed.map { pool[it].track }
        var best = IntArray(0)
        for (round in 0 until MAX_ROUNDS) {
            // The whole set shrinks when it is built at once, so a short set still has its finish.
            val length = if (count == wanted) size else wanted
            best = (0 until RESTARTS).map { search(fixed, size, length, avoid, random) }.minBy { cost(it, fixed.size, length, avoid) }
            val broken = broken(best, fixed.size).size
            if (broken == 0) return best.map { pool[it].track }
            size = maxOf(fixed.size + 1, size - broken)
        }
        // Still something wrong: take out what breaks a rule, song by song.
        val kept = best.toMutableList()
        while (true) {
            val at = broken(kept.toIntArray(), fixed.size).firstOrNull() ?: break
            kept.removeAt(at)
        }
        return kept.map { pool[it].track }
    }

    /** One pass of simulated annealing: start anywhere, change one thing at a time, get pickier. */
    private fun search(fixed: IntArray, size: Int, length: Int, avoid: Set<String>, random: Random): IntArray {
        val from = fixed.size
        val used = fixed.toHashSet()
        val rest = pool.indices.filter { it !in used }.shuffled(random).toIntArray()
        val order = fixed + rest.copyOfRange(0, size - from)
        val spare = rest.copyOfRange(size - from, rest.size)
        val places = size - from
        var now = cost(order, from, length, avoid)
        var best = order.copyOf()
        var bestCost = now
        val steps = STEPS_PER_SONG * size
        val undo = IntArray(size)
        for (step in 0 until steps) {
            val heat = HOT * (COLD / HOT).pow(step.toDouble() / steps)
            val i = from + random.nextInt(places)
            val j = from + random.nextInt(places)
            order.copyInto(undo)
            var swapped = -1
            when (random.nextInt(10)) {
                in 0..3 -> {
                    if (spare.isEmpty()) continue
                    swapped = random.nextInt(spare.size)
                    val t = order[i]
                    order[i] = spare[swapped]
                    spare[swapped] = t
                }
                in 4..5 -> { val t = order[i]; order[i] = order[j]; order[j] = t }
                in 6..7 -> {
                    val t = order[i]
                    if (i < j) order.copyInto(order, i, i + 1, j + 1) else order.copyInto(order, j + 1, j, i)
                    order[j] = t
                }
                else -> order.reverse(minOf(i, j), maxOf(i, j) + 1)
            }
            val next = cost(order, from, length, avoid)
            if (next <= now || random.nextDouble() < exp((now - next) / heat)) {
                now = next
                if (now < bestCost) {
                    bestCost = now
                    best = order.copyOf()
                }
            } else {
                if (swapped >= 0) spare[swapped] = order[i]
                undo.copyInto(order)
            }
        }
        return best
    }

    private val lastAt = IntArray(artistCount)
    private val beforeLastAt = IntArray(artistCount)

    private fun cost(order: IntArray, from: Int, length: Int, avoid: Set<String>): Double {
        val arc = arcOf(length)
        var sum = 0.0
        for (i in from until order.size) {
            val s = order[i]
            val part = arc.parts[i]
            sum += ENERGY_WEIGHT * abs(energy[s] - arc.energy[i]) * if (part == SetPart.FINISH) 1.5 else 1.0
            sum += (1 - pool[s].appeal) * if (part == SetPart.FINISH) 2 * APPEAL_WEIGHT else APPEAL_WEIGHT
            if (avoid.isNotEmpty() && pool[s].track.uri in avoid) sum += AVOID_COST
            if (i > 0) {
                sum += mix[order[i - 1]][s]
                if (!tempoMeets(order[i - 1], s)) sum += BROKEN
            }
        }
        if (from == 0 && order.size > 1 && (order[0] to order[1]) in openings) sum -= OPENING_BONUS
        return sum + SHARE_COST * missing(order) + BROKEN * tooSoon(order, from, null)
    }

    /** How many songs short the genres and languages asked for are of a fair part of the set each. */
    private fun missing(order: IntArray): Int {
        var short = 0
        for (k in kinds.indices) {
            val of = kinds[k]
            val there = kindCounts[k]
            val fair = maxOf(1, (order.size * FAIR_SHARE / there.size).toInt())
            for (kind in there.indices) short += maxOf(0, minOf(fair, there[kind]) - order.count { of[it] == kind })
        }
        return short
    }

    /** Where [order] breaks a rule, as positions. */
    private fun broken(order: IntArray, from: Int): List<Int> {
        val at = sortedSetOf<Int>()
        for (i in maxOf(1, from) until order.size) if (!tempoMeets(order[i - 1], order[i])) at += i
        tooSoon(order, from, at)
        return at.toList()
    }

    /** Counts the songs (from [from] on) whose artist was heard too recently; adds their places to [at]. */
    private fun tooSoon(order: IntArray, from: Int, at: MutableSet<Int>?): Int {
        lastAt.fill(NEVER)
        beforeLastAt.fill(NEVER)
        var count = 0
        for (i in order.indices) {
            var soon = false
            for (a in artists[order[i]]) {
                if (i - lastAt[a] == 1 || i - beforeLastAt[a] < SONGS_PER_HOUR) soon = true
                beforeLastAt[a] = lastAt[a]
                lastAt[a] = i
            }
            if (soon && i >= from) {
                count++
                at?.add(i)
            }
        }
        return count
    }

    /** Whether the decks can hold both songs on one beat without stretching either too far. */
    private fun tempoMeets(a: Int, b: Int): Boolean {
        val x = pool[a].track.bpm
        val y = pool[b].track.bpm
        return abs(TransitionPlanner.speedFor(x, y) - 1) <= TransitionPlanner.MAX_STRETCH
    }

    /** The best songs to play at [at] instead of the one there: at most [max], each within every rule. */
    fun swapsFor(order: List<TrackInfo>, at: Int, max: Int = 3): List<Pick> {
        val now = order.mapNotNull { indexOf[it.uri] }.toIntArray()
        if (now.size != order.size) return emptyList()
        val used = now.toHashSet()
        val was = broken(now, 0).size
        return pool.indices.filter { it !in used }
            .map { i -> now.copyOf().also { it[at] = i } }
            .filter { broken(it, 0).size <= was }
            .sortedBy { cost(it, 0, it.size, emptySet()) }
            .take(max)
            .map { tried ->
                val t = pool[tried[at]]
                val why = (if (at > 0) match(pool[tried[at - 1]].track, t.track) else match(t.track, pool[tried[minOf(1, tried.size - 1)]].track))
                Pick(t.track, arcOf(now.size).parts[at], energy[tried[at]], why)
            }
    }

    /** The set as shown: each song with its part of the night and why it is there. */
    fun describe(order: List<TrackInfo>): List<Pick> {
        val arc = arcOf(order.size)
        val opens = order.size > 1 && openings.contains((indexOf[order[0].uri] ?: -1) to (indexOf[order[1].uri] ?: -1))
        return order.mapIndexed { i, t ->
            val part = arc.parts[i]
            val begins = i == 0 || arc.parts[i - 1] != part
            val why = when {
                i == 0 -> if (opens) "Opens the set with its beat" else "Opens the set"
                i == 1 && opens -> "Its voice comes in over the first song"
                i == order.size - 1 -> "Closes the set"
                begins && part == SetPart.PEAK -> "Starts the peak"
                begins && part == SetPart.REST -> "A short rest"
                begins && part == SetPart.FINISH -> "Starts the finish"
                indexOf[t.uri]?.let { pool[it].liked } == true -> "You like this one"
                else -> match(order[i - 1], t)
            }
            Pick(t, part, indexOf[t.uri]?.let { energy[it] } ?: 0.5, why)
        }
    }

    /** The target energy and part of every place in a set of one length. */
    class Arc(val energy: DoubleArray, val parts: List<SetPart>)

    companion object {
        /** About 200 seconds of each song is heard. */
        const val SONGS_PER_HOUR = 18

        /** Fewer songs than this isn't a set. */
        const val MIN_SONGS = 6

        private const val KEY_CONFIDENT = 0.25f
        private const val MIN_SONG_SEC = 90.0

        private const val ENERGY_WEIGHT = 10.0
        private const val APPEAL_WEIGHT = 1.5
        private const val AVOID_COST = 3.0
        private const val OPENING_BONUS = 8.0
        private const val SHARE_COST = 12.0

        /** Of an even split between the genres (or languages) asked for, how much each gets at least. */
        private const val FAIR_SHARE = 0.7

        /** More than any set's worth of ordinary costs per place, so a rule is only broken when nothing else is left. */
        private const val BROKEN = 60.0
        private const val NEVER = -10_000

        private const val RESTARTS = 3
        private const val STEPS_PER_SONG = 2500
        private const val HOT = 12.0
        private const val COLD = 0.05
        private const val MAX_ROUNDS = 5

        /** Why a song can't be mixed well enough for a built set, or null when it can. */
        fun unfit(t: TrackInfo): String? = when {
            t.bpm <= 0 || t.tempoUnsure -> "unsure tempo"
            t.keyConfidence < KEY_CONFIDENT -> "unsure key"
            t.musicEndSec - t.musicStartSec < MIN_SONG_SEC -> "too short"
            else -> null
        }

        /**
         * [t] filed under [genre] for a set of it, or null when it doesn't belong. The music store's
         * own genre ([storeTag]) decides: by sound alone, country passes for hip-hop and rap for pop.
         * Where the store only says "Dance" or nothing, a place in a list of the genre kept by editors
         * ([listed]) counts, or else the sound, for a song found by searching for the genre ([searched]).
         */
        fun filedUnder(t: TrackInfo, genre: String, storeTag: String?, searched: Boolean, listed: Boolean = false): TrackInfo? {
            val named = storeTag ?: t.genre.takeIf { t.genreSource != "audio" }
            val tagged = named?.takeIf { namesStyle(it, genre) }
            val sounds = t.genreFamily == genre
            val fits = couldBe(genre, tagged, listed) && when {
                // Filed only under a country or language: the sound alone won't do.
                tagged == null -> listed || (searched && sounds && named == null)
                Genres.family(tagged) == genre -> true
                else -> listed || sounds
            }
            return if (!fits) null else if (sounds) t else t.withGenre(GenreResult(tagged ?: genre, genre, 0.8f, "online"))
        }

        /**
         * [filedUnder] for a set of several [genres]: the one it sounds like first, then the rest.
         * [searched] and [listed] are the genres it was found by searching for, and listed in.
         */
        fun filedUnderAny(t: TrackInfo, genres: List<String>, storeTag: String?, searched: Set<String>, listed: Set<String>): TrackInfo? =
            genres.sortedBy { it != t.genreFamily }.firstNotNullOfOrNull { filedUnder(t, it, storeTag, it in searched, it in listed) }

        /** False for store genres that say where a song is from, or nothing at all: much Punjabi rap and pop is filed under "New Age". */
        private fun namesStyle(storeTag: String, genre: String) =
            !Regex("new age|worldwide|world", RegexOption.IGNORE_CASE).matches(storeTag.trim()) && (genre == Genres.POP || Genres.region(storeTag) == null || Genres.family(storeTag) == genre)

        /** Whether a song the store files under [storeTag] can be in a set of [genre] at all, before it is listened to. */
        fun couldBe(genre: String, storeTag: String?, listed: Boolean): Boolean {
            if (storeTag == null || !namesStyle(storeTag, genre)) return true
            // The Rock crate takes country in; a rock set doesn't.
            if (genre == Genres.ROCK && storeTag.contains("country", ignoreCase = true)) return false
            val family = Genres.family(storeTag)
            return when {
                family == genre || family == null -> true
                // No store has a "Chill" shelf: the editors' lists say it, and only rap and rock never are.
                genre == Genres.CHILL && listed -> family != Genres.HIPHOP && family != Genres.ROCK
                // "Dance" and "Electronic" name no style; "Pop" does, and it isn't techno.
                else -> Genres.isGeneric(storeTag) && !storeTag.contains("pop", ignoreCase = true)
            }
        }

        private val arcs = java.util.concurrent.ConcurrentHashMap<Int, Arc>()

        /**
         * The energy a set of [length] songs wants at each place. One rise to a peak for up to an hour
         * or so; longer sets peak about every hour with a short rest after each, and the last
         * songs are always the biggest.
         */
        fun arcOf(length: Int): Arc = arcs.getOrPut(length) {
            val waves = maxOf(1, (length / SONGS_PER_HOUR.toDouble()).roundToInt())
            val parts = ArrayList<SetPart>(length)
            val energy = DoubleArray(length) { i ->
                val wave = (i * waves / length).coerceAtMost(waves - 1)
                // How far through this wave the middle of the song is.
                val q = (i + 0.5) * waves / length - wave
                val first = wave == 0
                val last = wave == waves - 1
                val part = when {
                    first && q < 0.2 -> SetPart.WARM_UP
                    q < 0.5 -> SetPart.BUILD
                    last && q >= 0.83 -> SetPart.FINISH
                    q >= (if (last) 0.72 else 0.87) -> SetPart.REST
                    else -> SetPart.PEAK
                }
                parts += part
                when (part) {
                    SetPart.WARM_UP -> 0.15
                    SetPart.BUILD -> if (first) 0.25 + (q - 0.2) / 0.3 * 0.5 else 0.5 + q / 0.5 * 0.3
                    SetPart.PEAK -> 0.88
                    SetPart.REST -> 0.5
                    SetPart.FINISH -> 1.0
                }
            }
            Arc(energy, parts)
        }

        /** How [b] follows [a], in a few words. */
        private fun match(a: TrackInfo, b: TrackInfo): String {
            val gap = abs(TransitionPlanner.speedFor(a.bpm, b.bpm) - 1) * 100
            val tempo = if (gap < 1.5) "Same tempo" else if (gap <= 4) "Close tempo" else "Tempo steps ${if (TransitionPlanner.speedFor(a.bpm, b.bpm) < 1) "up" else "down"}"
            val key = when {
                TransitionPlanner.keyLift(a, 0, b) > 0 -> "key lifts"
                Camelot.distance(a.keyPc, a.keyMinor, b.keyPc, b.keyMinor) == 0 -> "same key"
                TransitionPlanner.keysFit(a, 0, b) -> "matching key"
                else -> null
            }
            return listOfNotNull(tempo, key).joinToString(" · ")
        }

        private val NOTE = Regex("""[(\[{].*?[)\]}]|[(\[{].*$""")
        private val FEATURING = Regex("""\s(feat\.?|ft\.?|featuring)\s.*$""", RegexOption.IGNORE_CASE)
        private val UPLOAD = Regex("""\b(full\s+)?(official|video|audio|lyrical|lyrics?)(\s+(song|video|audio))?\b.*$""", RegexOption.IGNORE_CASE)
        private val VERSION = Regex("""\b(remix|rmx|mix|edit|version|live|acoustic|unplugged|reprise|remaster(ed)?|bootleg|flip|rework|vip|cover|mashup|sped up|slowed|extended|instrumental|karaoke)\b""", RegexOption.IGNORE_CASE)
        private val ARTISTS = Regex("""\s*(?:,|&|/|;|\+|\bfeat\.?(?=\s)|\bft\.?(?=\s)|\bfeaturing\b|\bwith\b|\bx\b|\band\b)\s*""", RegexOption.IGNORE_CASE)

        private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

        /** A singer's name on its own, so "A, B & C" counts for all three. */
        fun artistsOf(artist: String): List<String> =
            artist.replace(Regex("""\s*-\s*topic$""", RegexOption.IGNORE_CASE), "").split(ARTISTS).map(::plain).filter { it.length > 1 }.distinct()

        /** True for a remix, a live take and the like. */
        fun isVersion(title: String) = VERSION.containsMatchIn(title)

        /**
         * What makes two uploads the same song: the title without the artist's name, notes in
         * brackets, guests or the version. Two different songs with one title count as one as
         * well: losing one of them costs nothing, and hearing a song twice does.
         */
        fun songKey(title: String, artist: String): String {
            var s = title.split('|', '｜').first()
            val dash = s.split(Regex("""\s[-–—]\s"""))
            if (dash.size > 1) {
                val names = artistsOf(artist)
                val first = artistsOf(dash[0])
                // "Artist - Song" keeps the song; "Song - Radio Edit" the same.
                val byArtist = first.any { f -> names.any { it == f || it.contains(f) || f.contains(it) } }
                s = when {
                    byArtist -> dash[1]
                    names.isNotEmpty() || dash.drop(1).any(::isVersion) -> dash[0]
                    else -> dash[1]
                }
            }
            val bare = s.replace(NOTE, " ").replace(FEATURING, " ").replace(UPLOAD, " ")
            return plain(bare).ifEmpty { plain(title) }
        }

        /** One upload of each song: the liked one, else the original, else the one that deserves it most. */
        fun oncePerSong(songs: List<Song>): List<Song> =
            songs.groupBy { songKey(it.track.title, it.track.artist) }.values.map { same ->
                same.sortedWith(compareByDescending<Song> { it.liked }.thenBy { isVersion(it.track.title) }.thenByDescending { it.appeal }).first()
            }
    }
}
