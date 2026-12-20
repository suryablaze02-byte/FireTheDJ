package com.autodj.ui

import android.content.Context
import android.util.Log
import androidx.media3.common.util.UnstableApi
import com.autodj.analysis.AnalysisJobs
import com.autodj.analysis.GenreLookup
import com.autodj.analysis.Genres
import com.autodj.analysis.Languages
import com.autodj.dj.SetBuilder
import com.autodj.dj.SetLength
import com.autodj.dj.Taste
import com.autodj.lyrics.LyricsStore
import com.autodj.model.TrackInfo
import com.autodj.remote.RemoteTrack
import com.autodj.remote.YouTubeLinks
import com.autodj.remote.YouTubeStreams
import com.autodj.remote.YtMusicBrowse
import com.autodj.remote.YtMusicSearch
import com.autodj.remote.YtPlaylistCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** What to build: its genres (one at least), a length, the languages it is sung in (none = any), and whether only the big hits will do. */
data class SetAsk(val genres: List<String>, val length: SetLength, val languages: List<String> = emptyList(), val bangers: Boolean = false) {
    val style get() = genres.joinToString(", ")

    /** The languages to read, or null for any. */
    val tongue get() = languages.joinToString(", ").ifEmpty { null }
    val summary get() = listOfNotNull(style, length.phrase, tongue, "Only bangers".takeIf { bangers }).joinToString(" · ")
}

sealed interface BuildState {
    data object Idle : BuildState

    /** Looking for songs and listening to them. [good] are the fits so far, newest first; [enough] to start playing. */
    data class Building(
        val ask: SetAsk, val fresh: Int = 0, val yours: Int = 0, val heard: Int = 0, val toCheck: Int = ask.length.checks,
        val choosing: Boolean = false, val good: List<TrackInfo> = emptyList(), val enough: Boolean = false,
    ) : BuildState {
        val found get() = fresh + yours
    }

    data class Ready(val ask: SetAsk, val picks: List<SetBuilder.Pick>) : BuildState
    data class Failed(val ask: SetAsk, val reason: String) : BuildState
}

/**
 * "Build me a set": finds songs of a genre on YouTube Music and in the library, has each one
 * analysed, and lets [SetBuilder] choose and order the best of them. The songs it only tried
 * never enter the library.
 */
@UnstableApi
class SetMaker(
    context: Context,
    private val scope: CoroutineScope,
    private val library: () -> List<LibraryItem>,
) {
    private val storeGenres = context.getSharedPreferences("store_genres", 0)
    private val genreLookup = GenreLookup(context)

    private val _state = MutableStateFlow<BuildState>(BuildState.Idle)
    val state: StateFlow<BuildState> = _state

    /** A song being considered: where it came from and what the store files it under. */
    private class Candidate(val uri: String, val remote: RemoteTrack?, val appeal: Double, val info: TrackInfo?, val language: String?, val searched: Set<String> = emptySet(), val listed: Set<String> = emptySet(), var storeTag: String? = null) {
        val fresh get() = info == null
    }

    /** The songs picked out to listen to. A new list for every build, so a cancelled one can't add to the next. */
    @Volatile
    private var checks = CopyOnWriteArrayList<Candidate>()
    private var job: Job? = null

    /** Counts builds: a cancelled one, still finishing a step, must not show its result over the next. */
    private var build = 0

    @Synchronized
    private fun show(of: Int, s: BuildState) {
        if (of == build) _state.value = s
    }

    /** The songs the finished set was chosen from, for swaps and building again. */
    private var builder: SetBuilder? = null

    /** Cover pictures of the songs found online, by uri. */
    val covers: Map<String, String> get() = checks.mapNotNull { c -> c.remote?.artworkUrl?.let { c.uri to it } }.toMap()

    /** The online details of the songs found, by uri: what the library needs to keep one. */
    fun remoteOf(uri: String): RemoteTrack? = checks.firstOrNull { it.uri == uri && it.fresh }?.remote

    /** Covers of the listener's own songs in [genre], for its card. */
    fun coversOf(genre: String): List<TrackInfo> = library().asSequence().mapNotNull { it.info }.filter { it.genreFamily == genre }.take(3).toList()

    /** The songs already in the library that could go in the set: an estimate, before any store is asked. */
    private fun yours(ask: SetAsk): Int = library().count { it.info?.genreFamily in ask.genres }

    /** Roughly how many megabytes building and then playing [ask] takes. */
    fun megabytes(ask: SetAsk): Int {
        val fresh = ask.length.checks - minOf(yours(ask), ask.length.checks / 2)
        return ((fresh + ask.length.songs) * SONG_MB / 10).toInt() * 10 + 10
    }

    /**
     * Builds [ask]. [onDone] gets the chooser and the songs when it is finished, and returns true if
     * it has taken them (the set is already playing): then there is nothing left to show.
     */
    fun build(ask: SetAsk, onDone: suspend (List<SetBuilder.Song>) -> Boolean) {
        cancel()
        val checks = checks
        val id = build
        show(id, BuildState.Building(ask))
        job = scope.launch(Dispatchers.Default) {
            val target = MutableStateFlow(ask.length.checks)
            val feeder = launch(Dispatchers.IO) { feed(ask, target, checks) }
            val verdicts = HashMap<String, SetBuilder.Song?>()
            val good = LinkedHashMap<String, TrackInfo>()
            var heard = 0
            while (isActive) {
                val results = AnalysisJobs.results.value
                heard = 0
                for (c in checks) {
                    val r = if (c.fresh) results[c.uri] else null
                    val done = !c.fresh || r?.status == AnalysisJobs.Status.READY || r?.status == AnalysisJobs.Status.FAILED
                    if (!done) continue
                    heard++
                    if (c.uri in verdicts) continue
                    val song = judge(c, c.info ?: r?.info, ask)
                    verdicts[c.uri] = song
                    if (song != null && SetBuilder.unfit(song.track) == null) good[c.uri] = song.track
                }
                val enough = good.size >= enough(ask)
                show(id, BuildState.Building(
                    ask, fresh = checks.count { it.fresh }, yours = checks.count { !it.fresh }, heard = heard, toCheck = maxOf(target.value, heard),
                    good = good.values.reversed(), enough = enough,
                ))
                val allHeard = heard == checks.size
                if (allHeard && !feeder.isActive) break
                if (allHeard && checks.size >= target.value) {
                    // Too many turned out not to fit: listen to some more, within reason.
                    val most = ask.length.checks * 3 / 2
                    if (good.size >= ask.length.songs * 5 / 4 || target.value >= most) break
                    target.value = minOf(most, target.value + ask.length.checks / 4)
                }
                delay(400)
            }
            feeder.cancel()
            // Lyrics tell what language a song is in, and come a little after its analysis.
            if (ask.languages.isNotEmpty()) {
                var waited = 0
                while (AnalysisJobs.progress.value.busy && waited++ < 40) delay(500)
            }
            show(id, (_state.value as? BuildState.Building ?: BuildState.Building(ask)).copy(choosing = true))
            val results = AnalysisJobs.results.value
            val songs = checks.mapNotNull { c -> judge(c, c.info ?: results[c.uri]?.info, ask) }
            Log.i("AutoDJ", "build a set: ${ask.summary} · heard $heard, ${songs.size} in genre and language · out: " +
                songs.mapNotNull { SetBuilder.unfit(it.track) }.groupingBy { it }.eachCount())
            if (withContext(Dispatchers.Main) { onDone(songs) }) {
                show(id, BuildState.Idle)
                return@launch
            }
            val b = SetBuilder(songs)
            builder = b
            val order = b.build(ask.length.songs)
            log(b, order)
            show(id, if (order.size >= SetBuilder.MIN_SONGS) BuildState.Ready(ask, b.describe(order)) else BuildState.Failed(ask, whyFew(ask, b.pool.size)))
        }
    }

    private fun whyFew(ask: SetAsk, fit: Int): String {
        if (!YouTubeStreams.supported()) return "Only ${songs(fit)} in your music fit. Finding more needs Android 13 or newer."
        if (checks.none { it.fresh }) return "YouTube Music couldn't be reached. Check your connection and try again."
        val what = listOfNotNull(ask.tongue, ask.style).joinToString(" ")
        val easier = listOfNotNull("another genre", "any language".takeIf { ask.languages.isNotEmpty() }, "Only bangers off".takeIf { ask.bangers }).joinToString(" or ")
        return "Only ${songs(fit)} fit $what. Try $easier."
    }

    /** How many fits make it worth starting before all the songs are heard. */
    private fun enough(ask: SetAsk) = maxOf(8, ask.length.songs / 3)

    /** The fits so far, for starting early. */
    suspend fun songsSoFar(ask: SetAsk): List<SetBuilder.Song> = withContext(Dispatchers.Default) {
        val results = AnalysisJobs.results.value
        checks.mapNotNull { c -> judge(c, c.info ?: results[c.uri]?.info, ask) }
    }

    /** The song as the set would use it, or null: the wrong genre or language, hidden, or not analysed. */
    private fun judge(c: Candidate, info: TrackInfo?, ask: SetAsk): SetBuilder.Song? {
        if (info == null || Taste.isHidden(info)) return null
        val filed = SetBuilder.filedUnderAny(info, ask.genres, c.storeTag, c.searched, c.listed) ?: return null
        val language = ask.languages.firstOrNull { sungIn(it, c, info) }
        if (language == null && ask.languages.isNotEmpty()) return null
        val liked = Taste.isLiked(info)
        return SetBuilder.Song(filed, if (liked) 1.0 else c.appeal, liked, language)
    }

    /** What the lyrics or the store say decides; failing both, a search in that language counts unless the names say otherwise. */
    private fun sungIn(language: String, c: Candidate, t: TrackInfo): Boolean {
        val known = LyricsStore.get(t)?.language ?: Languages.named(c.storeTag) ?: Languages.named(t.title) ?: c.language
        if (known != null) return known == language
        val region = Genres.region(c.storeTag.orEmpty(), t.title, t.artist)
        return c.fresh && when (language) {
            Languages.TELUGU -> region == null || region == Genres.Region.SOUTH || region == Genres.Region.INDIAN
            Languages.HINDI, Languages.PUNJABI -> region == null || region == Genres.Region.NORTH || region == Genres.Region.INDIAN
            else -> region == null
        }
    }

    /** Lines up songs to listen to, best first, up to [target] (which can grow), each one checked with the store before anything is downloaded. */
    private suspend fun feed(ask: SetAsk, target: StateFlow<Int>, checks: MutableList<Candidate>) {
        val mine = library().filter { it.info != null && SetBuilder.unfit(it.info) == null && !Taste.isHidden(it.info) }
        val online = if (YouTubeStreams.supported()) SongSearch.find(ask, skip = { Taste.isHidden(it.streamUrl, it.title, it.artist) }, log = { Log.i("AutoDJ", "build a set: $it") }) else emptyList()
        val appeal = online.associate { it.track.streamUrl to it.score }
        val listed = online.associate { it.track.streamUrl to it.listed }
        val owned = library().mapTo(HashSet()) { Taste.idOf(it.uri) }
        val keys = HashSet<String>()
        // Yours that could be it: liked ones first, then those that already sound like the genre.
        val yours = mine.filter { it.info!!.genreFamily.let { g -> g in ask.genres || g == Genres.UNCLASSIFIED } || it.uri in appeal }
            // Only bangers: yours count when they are hits too, or you like them.
            .filter { !ask.bangers || online.isEmpty() || it.uri in appeal || Taste.isLiked(it.info!!) }
            .sortedWith(compareByDescending<LibraryItem> { Taste.isLiked(it.info!!) }.thenByDescending { it.info!!.genreFamily in ask.genres }.thenByDescending { appeal[it.uri] ?: 0.0 })
            .map { Candidate(it.uri, null, appeal[it.uri] ?: 0.5, it.info, it.language, listed = listed[it.uri].orEmpty()) }
        val fresh = online.filter { Taste.idOf(it.track.streamUrl) !in owned }.map { Candidate(it.track.streamUrl, it.track, it.score, null, null, it.genres, it.listed) }
        val mineMost = ask.length.checks / 2
        val mineQueue = ArrayDeque(yours)
        val freshQueue = ArrayDeque(fresh)
        var mineIn = 0
        var turn = 0
        val artists = HashMap<String, Int>()
        val perArtist = ask.length.songs / SetBuilder.SONGS_PER_HOUR * 2 + 2
        while (mineQueue.isNotEmpty() || freshQueue.isNotEmpty()) {
            while (checks.size >= target.value) delay(400)
            // Turn about, so the first fits come from both.
            val turnMine = mineQueue.isNotEmpty() && (freshQueue.isEmpty() || (mineIn < mineMost && turn % 2 == 0))
            turn++
            val c = if (turnMine) mineQueue.removeFirst() else freshQueue.removeFirst()
            val title = c.info?.title ?: c.remote!!.title
            val artist = c.info?.artist ?: c.remote!!.artist
            val key = SetBuilder.songKey(title, artist)
            val who = SetBuilder.artistsOf(artist)
            if (key in keys || who.any { (artists[it] ?: 0) >= perArtist }) continue
            // A song of yours with its own genre tag needs no asking.
            val tagged = c.info != null && c.info.genreSource != "audio"
            c.storeTag = if (tagged) null else storeGenre(c.uri, artist, title)
            val belongs = if (c.info != null) judge(c, c.info, ask) != null
                else c.searched.any { SetBuilder.couldBe(it, c.storeTag, it in c.listed) }
            if (!belongs) continue
            currentCoroutineContext().ensureActive()
            keys += key
            who.forEach { artists.merge(it, 1, Int::plus) }
            if (turnMine) mineIn++
            checks += c
            if (c.fresh) AnalysisJobs.enqueue(c.uri, c.storeTag?.let { c.remote!!.copy(genre = it) } ?: c.remote)
        }
    }

    private var lastAsked = 0L

    /** The music store's genre for a song, remembered; null when it doesn't know it. Waits its turn: the store allows about 30 questions a minute. */
    private suspend fun storeGenre(uri: String, artist: String, title: String): String? {
        storeGenres.getString(uri, null)?.let { return it }
        delay((lastAsked + STORE_GAP_MS - System.currentTimeMillis()).coerceIn(0, STORE_GAP_MS))
        lastAsked = System.currentTimeMillis()
        // The first artist alone: stores list the others in another order.
        val first = artist.split(",", "&", "/", ";").first().trim()
        return genreLookup.lookup(uri, first, title)?.also { storeGenres.edit().putString(uri, it).apply() }
    }

    /** Chooses again from the same songs, steering away from the ones in the set now. */
    fun again() {
        val ready = _state.value as? BuildState.Ready ?: return
        val b = builder ?: return
        val id = build
        show(id, BuildState.Building(
            ready.ask, checks.count { it.fresh }, checks.count { !it.fresh }, checks.size, checks.size, choosing = true, good = b.pool.map { it.track },
        ))
        job = scope.launch(Dispatchers.Default) {
            val order = b.build(ready.ask.length.songs, avoid = ready.picks.mapTo(HashSet()) { it.track.uri })
            log(b, order)
            show(id, if (order.size >= SetBuilder.MIN_SONGS) BuildState.Ready(ready.ask, b.describe(order)) else ready)
        }
    }

    /** Songs that could take the place of number [at]. Off the main thread. */
    suspend fun swapsFor(at: Int): List<SetBuilder.Pick> {
        val ready = _state.value as? BuildState.Ready ?: return emptyList()
        return withContext(Dispatchers.Default) { builder?.swapsFor(ready.picks.map { it.track }, at).orEmpty() }
    }

    /** Puts [with] in place of number [at], or only takes that song out. */
    fun replace(at: Int, with: TrackInfo?) {
        val ready = _state.value as? BuildState.Ready ?: return
        val b = builder ?: return
        val order = ready.picks.mapTo(ArrayList()) { it.track }
        if (at !in order.indices || (with == null && order.size <= 2)) return
        if (with != null) order[at] = with else order.removeAt(at)
        _state.value = ready.copy(picks = b.describe(order))
    }

    /** Stops building, or lets a finished set go. Songs that were only tried, and aren't in the library, are forgotten. */
    @Synchronized
    fun cancel() {
        build++
        job?.cancel()
        job = null
        builder = null
        val owned = library().mapTo(HashSet()) { it.uri }
        checks.filter { it.fresh && it.uri !in owned }.forEach { AnalysisJobs.forget(it.uri) }
        checks = CopyOnWriteArrayList()
        _state.value = BuildState.Idle
    }

    /** The whole set in the log, to check a choice afterwards. */
    private fun log(b: SetBuilder, order: List<TrackInfo>) {
        Log.i("AutoDJ", "built: ${order.size} songs from ${b.pool.size}")
        b.describe(order).forEachIndexed { i, p ->
            Log.i("AutoDJ", "built ${i + 1}. ${p.part.label} ${"%.0f".format(p.energy * 100)}% · ${"%.1f".format(p.track.bpm)} BPM · \"${p.track.title}\" by ${p.track.artist} · ${p.why}")
        }
    }

    companion object {
        /** What one song takes to stream. */
        private const val SONG_MB = 3.6
        private const val STORE_GAP_MS = 2000L

        val GENRES = listOf(Genres.POP, Genres.HOUSE, Genres.TECHNO, Genres.TRANCE, Genres.HIPHOP, Genres.LATIN, Genres.DNB, Genres.CHILL, Genres.ROCK)
        val LANGUAGES = listOf(Languages.ENGLISH, Languages.HINDI, Languages.TELUGU, Languages.PUNJABI)
    }
}

/**
 * Finds songs for a set on YouTube Music. From two places only: the playlists its own editors keep
 * ("Dance Pop Bangers", "Tollywood Dance Hitlist"), and its search for official songs. Playlists by
 * other listeners are left out: a "House" one is as likely to hold rap and gameplay videos.
 */
object SongSearch {
    /**
     * [score] 0.3..1: in many lists, and high up in them, is a hit. [genres] it was looked for in, and
     * [listed] those the editors put it in a list of. [hit]: in several lists, or near the top of a list of hits.
     */
    class Found(val track: RemoteTrack, val score: Double, val genres: Set<String>, val listed: Set<String>, val hit: Boolean)

    /** Which of the editors' lists suit a set: in these categories, titled like one of [want] (best first), and not like [not]. */
    private class Lists(val categories: List<String>, val want: List<Regex>, val not: Regex)

    /** Looks for every genre asked for in every language asked for. [skip] leaves songs out before they are ranked. */
    suspend fun find(ask: SetAsk, skip: (RemoteTrack) -> Boolean, log: (String) -> Unit): List<Found> {
        // In English, so the titles can be told apart, but for the phone's own country.
        val browse = YtMusicBrowse(locale = Locale("en", Locale.getDefault().country))
        val categories = runCatching { browse.categories() }.onFailure { log("categories: ${it.message}") }.getOrNull().orEmpty().flatMap { it.categories }
        val shelves = ConcurrentHashMap<String, List<YtPlaylistCard>>()
        fun cardsOf(category: String) = shelves.getOrPut(category.lowercase()) {
            categories.firstOrNull { it.title.equals(category, ignoreCase = true) }
                ?.let { c -> runCatching { browse.shelves(c).flatMap { it.playlists } }.onFailure { log("$category: ${it.message}") }.getOrNull() }.orEmpty()
        }
        val looks = ask.genres.flatMap { g -> ask.languages.ifEmpty { listOf(null) }.map { l -> g to l } }
        val lists = maxOf(MIN_LISTS, MAX_LISTS / looks.size)
        // A few at a time: many genres in many languages would otherwise take minutes.
        val few = Dispatchers.IO.limitedParallelism(4)
        val found = coroutineScope { looks.map { (g, l) -> async(few) { look(g, l, lists, browse, ::cardsOf, skip, log) } }.awaitAll() }
        return together(found, ask.bangers, ask.length.checks * 2)
    }

    /**
     * One list out of one per genre and language: the best of each in turn, so none crowds out the
     * others. With [bangers] only the hits, filled up to [enough] with the best of the rest if they are few.
     */
    internal fun together(found: List<List<Found>>, bangers: Boolean, enough: Int): List<Found> {
        val rank = HashMap<String, Int>()
        val all = LinkedHashMap<String, Found>()
        for (list in found) list.forEachIndexed { i, f ->
            val id = f.track.streamUrl
            rank.merge(id, i, ::minOf)
            all.merge(id, f) { x, y -> Found(x.track, maxOf(x.score, y.score), x.genres + y.genres, x.listed + y.listed, x.hit || y.hit) }
        }
        val best = all.values.sortedWith(compareBy<Found> { rank.getValue(it.track.streamUrl) }.thenByDescending { it.score })
        if (!bangers) return best
        val (hits, rest) = best.partition { it.hit }
        return hits + rest.take((enough - hits.size).coerceAtLeast(0))
    }

    /** One genre in one language, best first. Blocking. */
    private fun look(
        genre: String, language: String?, most: Int, browse: YtMusicBrowse, cardsOf: (String) -> List<YtPlaylistCard>,
        skip: (RemoteTrack) -> Boolean, log: (String) -> Unit,
    ): List<Found> {
        val tracks = LinkedHashMap<String, RemoteTrack>()
        val scores = HashMap<String, Double>()
        val inLists = HashMap<String, Int>()
        val topOfHits = HashSet<String>()
        val junk = if (genre == Genres.CHILL) JUNK_CHILL else JUNK
        fun add(list: List<RemoteTrack>, card: String?) = list.filter { (it.durationSec ?: 200.0) in 90.0..480.0 && !junk.containsMatchIn(it.title) && !skip(it) }
            .forEachIndexed { rank, t ->
                tracks.putIfAbsent(t.streamUrl, t)
                scores.merge(t.streamUrl, 1 / (1 + rank / 25.0), Double::plus)
                if (card != null) inLists.merge(t.streamUrl, 1, Int::plus)
                if (card != null && rank < TOP_OF_LIST && HITS.containsMatchIn(card)) topOfHits += t.streamUrl
            }
        fun <T> tried(what: String, block: () -> T): T? = runCatching(block).onFailure { log("$what: ${it.message}") }.getOrNull()

        val lists = listsFor(genre, language)
        val cards = lists.categories.flatMap(cardsOf)
            .filter { it.playlistId.startsWith(EDITORS) && !lists.not.containsMatchIn(it.title) }
            .distinctBy { it.title.lowercase() }
        val chosen = lists.want.flatMap { w -> cards.filter { w.containsMatchIn(it.title) } }.distinct().take(most)
        for (card in chosen) {
            add(tried(card.title) { browse.playlist(card.playlistId, 100).tracks }.orEmpty().map { t ->
                RemoteTrack(
                    title = YouTubeLinks.cleanTitle(t.title), artist = t.artist, streamUrl = YouTubeLinks.watchUrl(t.videoId), providerId = "youtube",
                    providerTrackId = t.videoId, artworkUrl = t.thumbnailUrl, durationSec = t.durationSec, storable = false,
                )
            }, card.title)
        }
        val words = listOfNotNull(language, SEARCH_WORDS[genre].takeIf { genre != Genres.POP || language == null }).joinToString(" ")
        for (q in if (genre == Genres.CHILL) listOf("$words songs") else listOf("$words hits", "$words dance songs")) add(tried(q) { YtMusicSearch.songs(q, 20) }.orEmpty(), null)

        log("${tracks.size} songs for \"$words\" from ${chosen.joinToString { it.title }.ifEmpty { "search only" }}")
        val top = scores.values.maxOrNull() ?: return emptyList()
        return tracks.values.map {
            val id = it.streamUrl
            val listed = inLists[id] ?: 0
            Found(it, 0.3 + 0.7 * scores.getValue(id) / top, setOf(genre), if (listed > 0) setOf(genre) else emptySet(), hit = listed >= 2 || id in topOfHits)
        }.sortedByDescending { it.score }
    }

    private fun listsFor(genre: String, language: String?): Lists {
        val spoken = language?.let { FILM[it] }
        if (spoken != null) {
            fun its(words: String) = Regex("(?=.*($spoken)).*($words)", RegexOption.IGNORE_CASE)
            return when (genre) {
                Genres.POP -> Lists(listOf(language, "Party"), listOf(its("dance"), its("party|fire|workout|cardio|edm|bangers"), its("hitlist|hits|essentials")), SLOW)
                Genres.HIPHOP -> Lists(listOf(language, "Desi hip-hop", "Party"), listOf(its("hip.?hop|rap|drip")) + if (language == Languages.HINDI) listOf(Regex("desi hip hop|ekdum|gully|machayenge", RegexOption.IGNORE_CASE)) else emptyList(), SLOW)
                Genres.CHILL -> Lists(listOf(language), listOf(its("chill|lo-?fi|lounge|relax|soulful|easy|romance hitlist")), words("sad|heartbreak|retro|karaoke"))
                else -> Lists(listOf(language), listOf(its("edm|remix|house|club")), SLOW)
            }
        }
        fun want(vararg w: String) = w.map { words(it) }
        val electronic = listOf("Dance & electronic")
        return when (genre) {
            Genres.POP -> Lists(
                listOf("Pop", "Dance & electronic", "Party"),
                want("dance pop bangers|shout-out|pump-up pop|dance party hits|pop with drops", "pop's biggest|pop hotlist|pop certified|today's pop|neon: pop|billion views club - pop|^pop hits", "feel-good dance|pure dance|pop party|cardio pop"),
                FOREIGN,
            )
            Genres.HOUSE -> Lists(electronic, want("house music|huge house", "tech house|slap house|happy house|diva house|deep house|house"), words("techno|chill|lo-?fi|phonk|$ELSEWHERE"))
            Genres.TECHNO -> Lists(electronic, want("techno"), words("house|trance|chill|$ELSEWHERE"))
            Genres.TRANCE -> Lists(electronic, want("trance"), words("techno|chill|$ELSEWHERE"))
            Genres.DNB -> Lists(electronic, want("drum & bass|drum and bass|dnb|jungle"), words("chill|$ELSEWHERE"))
            Genres.HIPHOP -> Lists(
                listOf("Hip-hop", "Party"),
                want("today's hip-hop hits|all-time hip|ultimate hip-hop|billion views club - hip", "trap anthems|rap star|beast mode|turn up time|hip.?hop (essentials|classics|energy|hits|party)", "hip.?hop"),
                words("chill|laid-back|lo-?fi|sad|emo|romance|heartbreak|instrumental|jazzy|abstract|presenting|$ELSEWHERE"),
            )
            Genres.LATIN -> Lists(listOf("Latin", "Party"), want("hot reggaeton|reggaeton essential|perreo|latin now|billion views club - latin", "reggaeton|urbano|cachengue|latinos|latin hits|dembow"), words("sad|romantic|jazz|christmas|rock|mexican"))
            Genres.CHILL -> Lists(listOf("Chill", "Dance & electronic"), want("chill bangers|chilled dance|chill tracks|chill edm|chill pop|chill house|tropical house|deep chill", "chill (hits|vibes|out)|chillout"), words("phonk|slowed|techno|instrumental|$ELSEWHERE"))
            else -> Lists(listOf("Rock", "Party"), want("today's rock|massive rock|unstoppable rock|rocking party|^rock hits|billion views club - rock", "modern rock|feel-good|party|classic rock's greatest"), words("ballad|soft|easy|acoustic|relaxing|pop|$ELSEWHERE"))
        }
    }

    private fun words(w: String) = Regex(w, RegexOption.IGNORE_CASE)

    /** The playlists kept by YouTube Music's own editors have ids that start like this. */
    private const val EDITORS = "RDCLAK"
    private const val MAX_LISTS = 10
    private const val MIN_LISTS = 3

    /** Lists of the songs everyone knows, and how far down one a song still counts as a hit. */
    private val HITS = words("hits|hitlist|hotlist|biggest|billion views|bangers|anthems|essential|certified|today's|huge|massive|unstoppable|greatest")
    private const val TOP_OF_LIST = 50

    /** How the editors name each language's film and pop music. */
    private val FILM = mapOf(Languages.HINDI to "bollywood|hindi", Languages.TELUGU to "tollywood|telugu", Languages.PUNJABI to "punjabi?|bhangra")

    /** Lists from one other place: no use in a set of everyone's hits. */
    private const val ELSEWHERE = "bollywood|tollywood|kollywood|desi|i-pop|indian|punjab|haryanvi|ekdum|gully|machayenge|voices of|\\bj-|k-pop|korean|japan|turk|german|brazil|arab|egypt|maghreb|fran[cç]|french|russian|christian|\\bindo|opm|mando|latin|mexic|español|reggaeton|christmas"
    private val FOREIGN = words(ELSEWHERE)
    private val SLOW = words("romance|romantic|retro|sufi|sleep|dream|heartbreak|\\bsad|slow|chill|lo-?fi|\\blove|folk|soulful|lounge|commute|relax|karaoke|[6-9]0s|laidback")

    private val SEARCH_WORDS = mapOf(
        Genres.POP to "dance pop", Genres.HOUSE to "house music", Genres.TECHNO to "techno", Genres.TRANCE to "trance", Genres.HIPHOP to "hip hop",
        Genres.LATIN to "reggaeton", Genres.DNB to "drum and bass", Genres.CHILL to "chill", Genres.ROCK to "rock",
    )

    /** Uploads that aren't the song itself. */
    private const val NOT_THE_SONG = "karaoke|slowed|sped up|reverb|8d|nightcore|jukebox|mashup|megamix|non[- ]?stop|medley|instrumental|tribute|ringtone|cover|live|status|teaser|trailer|dj mix|mixed|gameplay"
    private val JUNK = Regex("""\b($NOT_THE_SONG|lofi|lo-fi)\b""", RegexOption.IGNORE_CASE)
    private val JUNK_CHILL = Regex("""\b($NOT_THE_SONG)\b""", RegexOption.IGNORE_CASE)
}
