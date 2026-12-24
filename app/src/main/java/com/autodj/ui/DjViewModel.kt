package com.autodj.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.util.UnstableApi
import com.autodj.BuildConfig
import com.autodj.analysis.AnalysisJobs
import com.autodj.analysis.ArtworkRepository
import com.autodj.analysis.FolderScanner
import com.autodj.analysis.Genres
import com.autodj.analysis.Languages
import com.autodj.lyrics.LyricsStore
import com.autodj.analysis.TrackAnalyzer
import com.autodj.dj.EngineHolder
import com.autodj.dj.MixEngine
import com.autodj.dj.MixMode
import com.autodj.dj.MixService
import com.autodj.dj.SetBuilder
import com.autodj.dj.SetEnergy
import com.autodj.dj.SfxDressing
import com.autodj.dj.Taste
import com.autodj.dj.VibePreview
import com.autodj.model.TrackInfo
import com.autodj.remote.ImportResult
import com.autodj.remote.PlaylistImporter
import com.autodj.remote.PlaylistUrlValidator
import com.autodj.remote.RemoteLibrary
import com.autodj.remote.RemotePlaylist
import com.autodj.remote.StreamProviders
import com.autodj.remote.StreamStore
import com.autodj.remote.TrackSink
import com.autodj.remote.RemoteTrack
import com.autodj.remote.YtMusicSearch
import com.autodj.remote.YouTubeStreams
import com.autodj.ui.vis.VisualizerStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class AnalysisStatus { QUEUED, ANALYZING, READY, FAILED }

data class LibraryItem(
    val uri: String,
    val name: String,
    val status: AnalysisStatus,
    val info: TrackInfo? = null,
    val error: String? = null,
    /** The language it's sung in, once known (see [com.autodj.analysis.Languages]). */
    val language: String? = null,
)

/**
 * A source to mix from, alongside the genre crates: a folder the user picked, or ([remote])
 * a streaming playlist imported from a link, keyed by that link.
 */
data class MusicFolder(val uri: String, val name: String, val tracks: Set<String>, val remote: Boolean = false)

/** Progress of importing a playlist link. */
sealed interface ImportState {
    data object Idle : ImportState
    data object Working : ImportState
    data class Done(val name: String, val tracks: Int, val missing: Int = 0) : ImportState
    data class Failed(val reason: String) : ImportState
}

/** Source filter value for "every track in the library". */
const val ALL_SOURCES = "all"

@UnstableApi
class DjViewModel(app: Application) : AndroidViewModel(app), TrackSink {
    private val prefs = app.getSharedPreferences("library", 0)
    private val artworkRepo = ArtworkRepository(app)
    private val remoteLibrary = RemoteLibrary(app.filesDir)
    private val streamStore = StreamStore.get(app)
    private val importer = PlaylistImporter(PlaylistUrlValidator(StreamProviders.default(jamendoClientId = BuildConfig.JAMENDO_CLIENT_ID)), this)
    private val artworkQueue = Channel<TrackInfo>(Channel.UNLIMITED)

    private val _library = MutableStateFlow<List<LibraryItem>>(emptyList())
    val library: StateFlow<List<LibraryItem>> = _library

    private val _folders = MutableStateFlow<List<MusicFolder>>(emptyList())
    val folders: StateFlow<List<MusicFolder>> = _folders

    /** Track uri → cover art file path. */
    private val _artwork = MutableStateFlow<Map<String, String>>(emptyMap())
    val artwork: StateFlow<Map<String, String>> = _artwork

    private val _importState = MutableStateFlow<ImportState>(ImportState.Idle)
    val importState: StateFlow<ImportState> = _importState

    private val _mode = MutableStateFlow(
        MixMode.entries.firstOrNull { it.name == prefs.getString(KEY_MODE, null) } ?: MixMode.SMOOTH,
    )
    val mode: StateFlow<MixMode> = _mode

    fun setMode(m: MixMode) {
        _mode.value = m
        prefs.edit().putString(KEY_MODE, m.name).apply()
    }

    private val _onlyBangers = MutableStateFlow(prefs.getBoolean(KEY_BANGERS, false))

    /** Start sets with their big songs only. */
    val onlyBangers: StateFlow<Boolean> = _onlyBangers

    fun setOnlyBangers(on: Boolean) {
        _onlyBangers.value = on
        prefs.edit().putBoolean(KEY_BANGERS, on).apply()
    }

    private val _vibeLanguages = MutableStateFlow<Set<String>>(emptySet())

    /** The languages picked in Change the vibe; empty means all of them. */
    val vibeLanguages: StateFlow<Set<String>> = _vibeLanguages

    private fun languageKeep(languages: Set<String>): (TrackInfo) -> Boolean {
        if (languages.isEmpty()) return { true }
        val by = _library.value.associate { it.uri to it.language }
        return { by[it.uri] in languages }
    }

    /** The commonest languages among the songs still to come. */
    fun vibeLanguageChoices(): List<String> {
        val by = _library.value.associate { it.uri to it.language }
        return engine.vibePool().mapNotNull { by[it.uri] }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(4).map { it.key }
    }

    suspend fun vibePreview(energy: SetEnergy, languages: Set<String>): VibePreview = engine.vibePreview(energy, languageKeep(languages))

    /** Re-picks the songs after the playing one. False, with nothing changed, when too few fit. */
    fun applyVibe(energy: SetEnergy, mode: MixMode, languages: Set<String>, preview: VibePreview): Boolean {
        if (!engine.changeVibe(energy, mode, languageKeep(languages), preview)) return false
        _vibeLanguages.value = languages
        val by = _library.value.associate { it.uri to it.language }
        _setLanguage.value = Languages.ofSet(preview.songs.map { by[it.uri] })
        SfxDressing.setLanguage = _setLanguage.value
        return true
    }

    private val _visualizerStyle = MutableStateFlow(
        prefs.getString(KEY_VISUALIZER, null).let { saved ->
            // Starlight took Beat Pop's place.
            if (saved == "BEAT_POP") VisualizerStyle.STARLIGHT else VisualizerStyle.entries.firstOrNull { it.name == saved }
        } ?: VisualizerStyle.CLUB,
    )
    /** The full-screen visualizer's look, remembered between sets. */
    val visualizerStyle: StateFlow<VisualizerStyle> = _visualizerStyle

    fun setVisualizerStyle(s: VisualizerStyle) {
        _visualizerStyle.value = s
        prefs.edit().putString(KEY_VISUALIZER, s.name).apply()
    }

    /** Shared with [MixService]; outlives this ViewModel so the set survives the activity. */
    val engine: MixEngine = EngineHolder.get(app)

    init {
        Taste.init(app)
        // The engine picks each song's party sounds (Latin, Arabic, Indian) by the language it's sung in.
        SfxDressing.languageOf = { t -> _library.value.firstOrNull { it.uri == t.uri }?.language }
        val saved = prefs.getString(KEY_URIS, "").orEmpty().lines().filter { it.isNotBlank() }
        _library.value = saved.map { LibraryItem(it, nameFor(Uri.parse(it)), AnalysisStatus.QUEUED) }
        _folders.value = remoteLibrary.playlists().map { it.toSource() }
        Log.i("AutoDJ", "remote playlists: ${remoteLibrary.playlists().size}" + (remoteLibrary.loadError?.let { " (couldn't read: $it)" } ?: ""))
        _artwork.value = saved.mapNotNull { uri -> artworkRepo.cached(uri)?.let { uri to it.path } }.toMap()
        // Analysis (and each song's lyrics) runs for the whole app, so it carries on with this screen
        // closed; the library mirrors where each song stands.
        AnalysisJobs.init(app)
        viewModelScope.launch { AnalysisJobs.results.collect(::mirror) }
        saved.forEach { AnalysisJobs.enqueue(it, remoteLibrary.track(it)) }
        viewModelScope.launch {
            for (track in artworkQueue) {
                if (track.uri in _artwork.value) continue
                val file = withContext(Dispatchers.IO) { artworkRepo.fetch(track, remoteLibrary.track(track.uri)?.artworkUrl) } ?: continue
                _artwork.update { it + (track.uri to file.path) }
            }
        }
        // Covers saved small by an earlier version: a full-size one as each song comes up, not the whole library at once.
        viewModelScope.launch {
            engine.state.map { listOfNotNull(it.next, it.set.firstOrNull { t -> t.uri == it.current?.uri }) }.distinctUntilChanged().collect { songs ->
                for (t in songs) {
                    val file = withContext(Dispatchers.IO) { runCatching { artworkRepo.enlarge(t, remoteLibrary.track(t.uri)?.artworkUrl) }.getOrNull() } ?: continue
                    _artwork.update { it + (t.uri to file.path) }
                }
            }
        }
        // Rescan saved folders so songs added to them since last time show up.
        prefs.getString(KEY_FOLDERS, "").orEmpty().lines().filter { it.isNotBlank() }.forEach { scanFolder(Uri.parse(it)) }
    }

    /** Adds every audio file in [tree] (and its subfolders), and keeps watching it on later launches. */
    fun addFolder(tree: Uri) {
        val app = getApplication<Application>()
        try {
            app.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
        val saved = savedFolders()
        if (tree.toString() !in saved) prefs.edit().putString(KEY_FOLDERS, (saved + tree.toString()).joinToString("\n")).apply()
        scanFolder(tree)
    }

    /**
     * Adds tracks found in the device's media library (the TV app's storage and USB scan). They are
     * readable for as long as the app holds the audio permission; no grants to keep.
     * Returns how many were new.
     */
    fun addDeviceTracks(uris: List<Uri>): Int {
        val before = _library.value.size
        addToLibrary(uris)
        return _library.value.size - before
    }

    /** Pastes a playlist link: validates it, fetches the playlist and adds it as a source. */
    /** Where in YT Music the playlist being imported was picked, to keep with it. */
    private var importOrigin: String? = null

    fun importPlaylist(link: String, origin: String? = null) {
        if (_importState.value == ImportState.Working) return
        _importState.value = ImportState.Working
        importOrigin = origin
        viewModelScope.launch {
            _importState.value = when (val r = withContext(Dispatchers.IO) { importer.import(link) }) {
                is ImportResult.Imported -> ImportState.Done(r.playlist.name, r.playlist.tracks.size, r.playlist.missing)
                is ImportResult.Failed -> ImportState.Failed(r.reason)
            }
        }
    }

    fun resetImport() {
        _importState.value = ImportState.Idle
    }

    /** [TrackSink]: the playlist becomes a source; its tracks are analysed and mixed like local files. */
    override fun ingest(playlist: RemotePlaylist) {
        // Re-adding a playlist without a chip keeps the one it was first picked from.
        val origin = importOrigin ?: remoteLibrary.playlists().firstOrNull { it.link == playlist.link }?.origin
        remoteLibrary.put(playlist.copy(origin = origin))
        val source = playlist.toSource()
        _folders.update { list -> list.filterNot { it.uri == source.uri } + source }
        addToLibrary(playlist.tracks.map { Uri.parse(it.streamUrl) })
    }

    private fun RemotePlaylist.toSource() = MusicFolder(link, name, tracks.map { it.streamUrl }.toSet(), remote = true)

    /** Library name before analysis: the provider's title for streams, else the file name. */
    private fun nameFor(uri: Uri): String =
        remoteLibrary.track(uri.toString())?.let { t -> if (t.artist.isBlank()) t.title else "${t.artist} - ${t.title}" }
            ?: TrackAnalyzer.displayName(getApplication(), uri)

    /** Forgets a folder and drops its songs from the library. */
    fun removeFolder(uri: String) {
        val folder = _folders.value.firstOrNull { it.uri == uri } ?: return
        _folders.update { list -> list.filterNot { it.uri == uri } }
        if (folder.remote) {
            remoteLibrary.remove(uri)
            // Free the downloads, unless another imported playlist still has the track.
            val stillUsed = _folders.value.filter { it.remote }.flatMap { it.tracks }.toSet()
            viewModelScope.launch(Dispatchers.IO) { streamStore.delete(folder.tracks - stillUsed) }
        }
        prefs.edit().putString(KEY_FOLDERS, (savedFolders() - uri).joinToString("\n")).apply()
        folder.tracks.forEach(AnalysisJobs::forget)
        _library.update { list -> list.filterNot { it.uri in folder.tracks } }
        save()
        releasePermission(Uri.parse(uri))
    }

    /** Stops any set and empties the library: tracks, folders, analysis and artwork. Music files are untouched. */
    fun clearLibrary() {
        engine.stop()
        setMaker.cancel()
        _library.value.forEach { releasePermission(Uri.parse(it.uri)) }
        savedFolders().forEach { releasePermission(Uri.parse(it)) }
        _library.value = emptyList()
        _folders.value = emptyList()
        _artwork.value = emptyMap()
        prefs.edit().remove(KEY_URIS).remove(KEY_FOLDERS).apply()
        AnalysisJobs.forgetAll()
        viewModelScope.launch(Dispatchers.IO) {
            AnalysisJobs.clearCaches()
            artworkRepo.clear()
            remoteLibrary.clear()
            streamStore.clear()
        }
    }

    private fun scanFolder(tree: Uri) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            val (name, files) = withContext(Dispatchers.IO) { FolderScanner.name(app, tree) to FolderScanner.audioFiles(app, tree) }
            val folder = MusicFolder(tree.toString(), name, files.map { it.toString() }.toSet())
            _folders.update { list -> list.filterNot { it.uri == folder.uri } + folder }
            addToLibrary(files)
        }
    }

    private fun savedFolders() = prefs.getString(KEY_FOLDERS, "").orEmpty().lines().filter { it.isNotBlank() }

    private fun releasePermission(uri: Uri) {
        if (uri.scheme != "content") return // streams carry no storage permission
        try {
            getApplication<Application>().contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
    }

    private fun addToLibrary(uris: List<Uri>) {
        val known = _library.value.map { it.uri }.toSet()
        val fresh = uris.filter { it.toString() !in known }.distinct()
        _library.update { list ->
            list + fresh.map { LibraryItem(it.toString(), nameFor(it), AnalysisStatus.QUEUED) }
        }
        save()
        fresh.forEach { AnalysisJobs.enqueue(it.toString(), remoteLibrary.track(it.toString())) }
    }

    fun remove(uri: String) {
        AnalysisJobs.forget(uri)
        _library.update { list -> list.filterNot { it.uri == uri } }
        save()
    }

    /**
     * Mixes one genre crate, or every genre for [ALL], from [source]: the whole library
     * ([ALL_SOURCES]) or one folder. Unclassified tracks are never mixed in. The engine decides
     * the order as it plays.
     */
    fun startSet(crate: String, source: String = ALL_SOURCES) {
        if (crate == Genres.UNCLASSIFIED) return
        val folder = _folders.value.firstOrNull { it.uri == source }
        val tracks = _library.value.mapNotNull { it.info }.filter { belongs(it, crate, folder) }
        if (tracks.isEmpty()) return
        // Media3 promotes the service to the foreground once the session reports playing.
        val app = getApplication<Application>()
        app.startService(Intent(app, MixService::class.java))
        val name = crateLabel(crate)
        val label = if (folder != null) "${folder.name} · $name" else name
        // Android Auto offers the crates last mixed together as one row.
        if (com.autodj.dj.CRATE_SEP in crate) prefs.edit().putString(KEY_PICKS, crate).apply()
        // The language first: the engine's first plans pick their party sounds by it.
        val languages = _library.value.associate { it.uri to it.language }
        _setLanguage.value = Languages.ofSet(tracks.map { languages[it.uri] })
        SfxDressing.setLanguage = _setLanguage.value
        Log.i("AutoDJ", "set language: ${_setLanguage.value ?: "mixed"} (" + tracks.mapNotNull { languages[it.uri] }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.joinToString { "${it.key} ${it.value}" } + ")")
        _vibeLanguages.value = emptySet()
        engine.start(tracks, label, _mode.value, if (_onlyBangers.value) SetEnergy.BANGERS else SetEnergy.PLANNED)
        playingSet = PlayingSet(crate, folder?.uri, label)
    }

    /** "Build me a set": finds, analyses and orders songs for some genres, a length and some languages. */
    val setMaker = SetMaker(app, viewModelScope) { _library.value }

    /** The label of a built set that was started before all its songs were heard; the rest join it. */
    private val _startedEarly = MutableStateFlow<String?>(null)
    val startedEarly: StateFlow<String?> = _startedEarly

    fun buildSet(ask: SetAsk) {
        _startedEarly.value = null
        setMaker.build(ask) { joinStartedSet(ask, it) }
    }

    /** Plays the finished set, or begins one that is still being built with the best of what has been heard. */
    fun startBuilt(onPlaying: () -> Unit) {
        when (val s = setMaker.state.value) {
            is BuildState.Ready -> {
                playBuilt(s.ask, s.picks.map { it.track })
                setMaker.cancel()
                onPlaying()
            }
            is BuildState.Building -> if (_startedEarly.value == null) viewModelScope.launch {
                val songs = setMaker.songsSoFar(s.ask)
                val order = withContext(Dispatchers.Default) {
                    val b = SetBuilder(songs)
                    // Half of them, so the songs that join later still have some choice.
                    b.build(s.ask.length.songs, count = (b.pool.size / 2).coerceIn(SetBuilder.MIN_SONGS, s.ask.length.songs))
                }
                when {
                    setMaker.state.value is BuildState.Ready -> startBuilt(onPlaying)
                    setMaker.state.value is BuildState.Building && order.size >= 2 -> {
                        _startedEarly.value = playBuilt(s.ask, order)
                        onPlaying()
                    }
                }
            }
            else -> Unit
        }
    }

    /** Starts [order] as it is and keeps its new songs; returns the set's label. */
    private fun playBuilt(ask: SetAsk, order: List<TrackInfo>): String {
        keepBuilt(ask, order)
        val app = getApplication<Application>()
        app.startService(Intent(app, MixService::class.java))
        val label = "${ask.length.phrase} · ${ask.style}"
        val languages = _library.value.associate { it.uri to it.language }
        _setLanguage.value = ask.languages.singleOrNull() ?: Languages.ofSet(order.map { languages[it.uri] })
        SfxDressing.setLanguage = _setLanguage.value
        _vibeLanguages.value = emptySet()
        playingSet = null
        engine.start(order, label, _mode.value, inOrder = true)
        return label
    }

    /** The songs of [order] found online join the library, under one source for this genre and language. */
    private fun keepBuilt(ask: SetAsk, order: List<TrackInfo>) {
        val fresh = order.mapNotNull { setMaker.remoteOf(it.uri) }
        if (fresh.isEmpty()) return
        val what = listOfNotNull(ask.tongue, ask.style).joinToString(" ")
        val link = "firethedj:set:$what"
        val before = remoteLibrary.playlists().firstOrNull { it.link == link }?.tracks.orEmpty()
        ingest(RemotePlaylist(link, "youtube", "built-set", "$what set", (before + fresh).distinctBy { it.streamUrl }))
        mirror(AnalysisJobs.results.value)
    }

    /** All the songs are heard: a set started early gets the rest of its running order. False when none is playing. */
    private suspend fun joinStartedSet(ask: SetAsk, songs: List<SetBuilder.Song>): Boolean {
        val label = _startedEarly.value ?: return false
        _startedEarly.value = null
        while (true) {
            val state = engine.state.value
            if (!state.running || state.crate != label) return false
            val heard = engine.settled()
            val order = withContext(Dispatchers.Default) {
                // What has played stays in as it is, and no other version of it comes later.
                val keys = heard.map { SetBuilder.songKey(it.title, it.artist) }.toSet()
                val rest = songs.filter { SetBuilder.songKey(it.track.title, it.track.artist) !in keys }
                SetBuilder(heard.map { h -> songs.firstOrNull { it.track.uri == h.uri } ?: SetBuilder.Song(h) } + rest).build(ask.length.songs, prefix = heard)
            }
            // A new song started meanwhile: choose again from there.
            if (engine.settled() != heard) continue
            if (order.size > state.set.size && engine.followOrder(order)) {
                keepBuilt(ask, order)
                Log.i("AutoDJ", "built set: ${order.size} songs now, ${heard.size} settled")
            }
            return true
        }
    }

    /** What the set playing now was started from, so songs analysed during it can join it. */
    private class PlayingSet(val crate: String, val folderUri: String?, val label: String)
    private var playingSet: PlayingSet? = null

    /** Hidden songs belong to no crate: they never play, from any source. */
    private fun belongs(t: TrackInfo, crate: String, folder: MusicFolder?) =
        !Taste.isHidden(t) && inCrate(t, crate) &&
            (folder == null || t.uri in folder.tracks)

    /** Likes the playing song, or takes the like back. */
    fun toggleLike(uri: String, title: String, artist: String) {
        Taste.toggleLike(uri, title, artist)
    }

    /**
     * Hides a song from every set: it leaves the set's songs to come and, when it's the one
     * playing, mixes out at its next phrase.
     */
    fun hide(uri: String, title: String, artist: String) {
        Taste.hide(uri, title, artist)
        engine.dropTracks { Taste.isHidden(it) }
        if (engine.state.value.current?.uri == uri) engine.skip()
    }

    /** Brings a hidden song back; it joins the playing set if it belongs there. */
    fun unhide(uri: String, title: String, artist: String) {
        Taste.unhide(uri, title, artist)
        val id = Taste.idOf(uri)
        val match = Taste.matchOf(title, artist)
        _library.value.mapNotNull { it.info }
            .filter { Taste.idOf(it.uri) == id || (match.isNotEmpty() && Taste.matchOf(it.title, it.artist) == match) }
            .forEach(::offerToPlayingSet)
    }

    fun unhide(song: Taste.Song) = unhide(song.id, song.title, song.artist)

    private val _madeForYou = MutableStateFlow<MadeForYou>(MadeForYou.Idle)
    /** The first set built from the survey, while it is looked up on YouTube Music. */
    val madeForYou: StateFlow<MadeForYou> = _madeForYou

    /**
     * Saves the survey and builds "Made for you" from it: top songs of each artist, then party
     * songs in each language and hits of each genre, about [MADE_FOR_YOU_MAX] in all. Songs join the
     * source as each search comes back, so analysis starts at once. Needs Android 13 (YouTube
     * streaming); on older phones only the answers are saved.
     */
    fun buildMadeForYou(survey: Taste.Survey) {
        Taste.saveSurvey(survey)
        if (_madeForYou.value is MadeForYou.Building || !YouTubeStreams.supported()) return
        val queries = survey.artists.map { it.name to 8 } +
            survey.languages.map { "$it party songs" to 10 } +
            survey.genres.map { "${genreQuery(it)} hits" to 6 }
        if (queries.isEmpty()) return
        _madeForYou.value = MadeForYou.Building(0)
        viewModelScope.launch {
            val found = linkedMapOf<String, RemoteTrack>()
            for ((q, n) in queries) {
                if (found.size >= MADE_FOR_YOU_MAX) break
                val songs = withContext(Dispatchers.IO) { runCatching { YtMusicSearch.songs(q, n) }.getOrDefault(emptyList()) }
                songs.filter { !Taste.isHidden(it.streamUrl, it.title, it.artist) }
                    .forEach { if (found.size < MADE_FOR_YOU_MAX) found.putIfAbsent(it.providerTrackId, it) }
                if (songs.isNotEmpty()) {
                    importOrigin = survey.languages.firstOrNull()
                    ingest(RemotePlaylist(MADE_FOR_YOU, "youtube", "made-for-you", "Made for you", found.values.toList()))
                    importOrigin = null
                }
                _madeForYou.value = MadeForYou.Building(found.size)
            }
            _madeForYou.value = if (found.isEmpty()) MadeForYou.Failed else MadeForYou.Done(found.size)
        }
    }

    private fun genreQuery(family: String) = when (family) {
        Genres.BASS -> "dubstep bass"
        "Pop & Dance" -> "dance pop"
        else -> family.lowercase()
    }

    /**
     * A song just finished analysing: if a set from its crate (and source) is playing, it joins
     * that set's pool, so the crate grows on the fly instead of only on the next set. A set
     * started elsewhere (Android Auto) carries a different label and is left alone.
     */
    private fun offerToPlayingSet(t: TrackInfo) {
        val set = playingSet ?: return
        val state = engine.state.value
        if (!state.running || state.crate != set.label) return
        val folder = set.folderUri?.let { uri -> _folders.value.firstOrNull { it.uri == uri } ?: return }
        if (!belongs(t, set.crate, folder)) return
        engine.addTracks(listOf(t))
        Log.i("AutoDJ", "added \"${t.title}\" to the playing set (${set.label})")
    }

    fun togglePause() = engine.togglePause()
    fun skip() = engine.skip()

    fun toggleFullSong() = engine.toggleFullSong()
    fun stop() = engine.stop()

    /**
     * Copies where each song stands from [AnalysisJobs] into the library. A song that has just
     * become ready joins the playing set (if it belongs) and gets its cover art looked up.
     */
    private fun mirror(results: Map<String, AnalysisJobs.Result>) {
        val readyNow = mutableListOf<TrackInfo>()
        val playlists = playlistsByTrack()
        _library.value = _library.value.map { item ->
            val r = results[item.uri] ?: return@map item
            val status = AnalysisStatus.valueOf(r.status.name)
            if (status == AnalysisStatus.READY && item.status != AnalysisStatus.READY && r.info != null) readyNow += r.info
            item.copy(
                status = status, info = r.info, error = r.error, name = r.info?.title ?: item.name,
                language = r.info?.let { languageOf(it, playlists[it.uri]) },
            )
        }
        readyNow.forEach {
            offerToPlayingSet(it)
            artworkQueue.trySend(it)
        }
    }

    /** The playlist each streamed track came in. */
    private fun playlistsByTrack(): Map<String, RemotePlaylist> =
        remoteLibrary.playlists().flatMap { p -> p.tracks.map { it.streamUrl to p } }.toMap()

    /**
     * The language a song is sung in, from the most to the least trusted say: the YT Music chip
     * or shelf its playlist was picked from, the playlist's name ("Tollywood…"), its lyrics (their
     * script, or their everyday words), then its genre tag and title. Null when nothing says.
     */
    private fun languageOf(t: TrackInfo, playlist: RemotePlaylist?): String? =
        Languages.named(playlist?.origin) ?: Languages.named(playlist?.name)
            ?: LyricsStore.get(t)?.language
            ?: Languages.named(t.genre) ?: Languages.named(t.title)

    private val _setLanguage = MutableStateFlow<String?>(null)

    /** The language most songs of the playing set are sung in, or null for a mixed set. */
    val setLanguage: StateFlow<String?> = _setLanguage

    private fun save() {
        prefs.edit().putString(KEY_URIS, _library.value.joinToString("\n") { it.uri }).apply()
    }

    private companion object {
        const val KEY_URIS = "uris"
        const val KEY_MODE = "mode"
        const val KEY_BANGERS = "only_bangers"
        const val KEY_PICKS = "picks"
        const val KEY_VISUALIZER = "visualizer"
        const val KEY_FOLDERS = "folders"
    }
}

/** The link "Made for you" is kept under as a source. */
const val MADE_FOR_YOU = "firethedj:made-for-you"
private const val MADE_FOR_YOU_MAX = 60

sealed interface MadeForYou {
    data object Idle : MadeForYou
    data class Building(val found: Int) : MadeForYou
    data class Done(val songs: Int) : MadeForYou
    data object Failed : MadeForYou
}
