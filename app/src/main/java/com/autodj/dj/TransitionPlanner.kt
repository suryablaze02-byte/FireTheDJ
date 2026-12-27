package com.autodj.dj

import com.autodj.analysis.Camelot
import com.autodj.analysis.Genres
import com.autodj.dj.fx.FxEvent
import com.autodj.dj.fx.FxType
import com.autodj.dj.fx.FxPlan
import com.autodj.dj.fx.Lane
import com.autodj.dj.fx.Ramp
import com.autodj.lyrics.TimedLyrics
import com.autodj.model.TrackInfo
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/** A planned mix from the playing track A into the next track B. Times are in each track's own seconds. */
class Transition(
    val recipe: Recipe,
    /** A time when the first effect starts (equals [exitSec] for blends). */
    val startSec: Double,
    val exitBar: Int,
    /** A time when B starts playing. */
    val exitSec: Double,
    /** A time when A is finished (tails included) and the decks swap. */
    val endSec: Double,
    val entryBar: Int,
    val entrySec: Double,
    /** B's beats per A beat (0.5, 1 or 2) when beat-matching half/double-time tracks. */
    val tempoMultiple: Double,
    val beatmatched: Boolean,
    val aPlan: FxPlan,
    val bPlan: FxPlan,
    /** Deck A's speed over A time during a tempo ramp, or null. */
    val aSpeedRamp: Ramp?,
    /** A time when B is fully in and A's own sound is gone (effect tails may still ring until [endSec]). */
    val handoverSec: Double,
    /** Key shift applied to B (semitones, key-locked tempo) so the two keys fit. */
    val bPitchSemis: Int,
    val phases: List<Phase>,
    val description: String,
) {
    /** Playback speed for B so its tempo locks to A playing at [aSpeed]. */
    fun speedForB(a: TrackInfo, b: TrackInfo, aSpeed: Double) =
        if (beatmatched) a.bpm * aSpeed * tempoMultiple / b.bpm else 1.0
}

/**
 * Decides the whole transition by searching every combination of recipe, exit bar in A and
 * entry bar in B, and scoring each on:
 *
 * - **pace:** B should take over around [TARGET_PLAY_SEC] into A, never before [MIN_PLAY_SEC],
 *   so the set moves instead of waiting for every outro;
 * - **A's structure:** leave on a phrase boundary, ideally where A breaks down or starts its
 *   outro. Blends want A calming down underneath; cuts want A loud right up to the cut;
 * - **B's structure:** blends enter on B's intro (it needs quiet bars to fade in over); cuts can
 *   drop straight into B's first big section;
 * - **the recipe's own fit** from [DecisionEngine] (genre, tempo match, history).
 */
object TransitionPlanner {
    /**
     * Why the last planned mix did or didn't use word play ("no lyrics for …", "using “party”"),
     * for the log: word play depends on lyrics and timing that are invisible otherwise.
     */
    @Volatile
    var wordPlayNote = ""
        private set

    /** What the last vocal tease was judged on, for the log. */
    @Volatile
    var teaseGates: List<Gate> = emptyList()
        private set

    /** What the last double-time or half-time mix was judged on, for the log. */
    @Volatile
    var octaveGates: List<Gate> = emptyList()
        private set

    /** Max time-stretch for a beat-matched overlap before it starts to sound wrong. */
    const val MAX_STRETCH = 0.08

    /** Max tempo change a Loop & ramp will attempt (after half/double-time folding). */
    const val MAX_RAMP = 0.45

    const val TARGET_PLAY_SEC = 165.0
    const val MIN_PLAY_SEC = 75.0
    private const val MIN_B_REMAINING_SEC = 90.0
    private const val LOUD = 0.7f

    fun tempoMultiple(fromBpm: Double, toBpm: Double): Double =
        listOf(1.0, 2.0, 0.5).minBy { abs(fromBpm * it / toBpm - 1) }

    /** Speed B would need to match A's tempo. */
    fun speedFor(fromBpm: Double, toBpm: Double) = fromBpm * tempoMultiple(fromBpm, toBpm) / toBpm

    private class Candidate(val recipe: Recipe, val entryBar: Int, val exitBar: Int, val mixBars: Int, val score: Double)

    fun plan(
        a: TrackInfo,
        aEntryBar: Int,
        nowSec: Double,
        b: TrackInfo,
        history: List<Recipe> = emptyList(),
        forced: Recipe? = null,
        /** Key shift A is already playing with. */
        aPitchSemis: Int = 0,
        mode: MixMode = MixMode.SMOOTH,
        /** For variety: picks among near-equal options. Null = always the top one (tests). */
        random: Random? = null,
        /** Each track's timed words, for word play; null when there are none. */
        lyrics: (TrackInfo) -> TimedLyrics? = { null },
        /** The genre whose style the mix takes: the crate for a one-genre set, else (null) the incoming song's. */
        styleFamily: String? = null,
        /**
         * A skip: B comes in on exactly this bar of A (the next phrase, or the next bar), with
         * whichever of the style's moves has room before it; a hard cut if none has.
         */
        exitAt: Int? = null,
        /** Only moves that overlap the songs: A keeps playing to the end of the mix. */
        blendOnly: Boolean = false,
        /** How much more energy the set wants than A has, -1..1, for the double-time and half-time mixes. */
        lift: Double = 0.0,
        /** False once this song's double-time or half-time mix was called off. */
        octave: Boolean = true,
    ): Transition {
        val family = styleFamily ?: b.genreFamily
        val multiple = tempoMultiple(a.bpm, b.bpm)
        val speed = a.bpm * multiple / b.bpm
        // A doubted tempo (the beat finder flipped between readings) can't be beat-matched: such a
        // song only gets a clean cut, which doesn't need the two beats or bar grids to agree.
        val unsure = a.tempoUnsure || b.tempoUnsure
        val beatmatched = abs(speed - 1) <= MAX_STRETCH && !unsure
        // Word play first: when both songs share a word in the right places, that's the showpiece.
        // Never twice running, so it stays a surprise.
        if (exitAt == null && ((forced == null && !unsure && history.lastOrNull() != Recipe.WORD_PLAY) || forced == Recipe.WORD_PLAY)) {
            wordPlay(a, aEntryBar, nowSec, b, lyrics, mode, multiple, speed)?.let { return it }
        } else {
            wordPlayNote = when {
                exitAt != null -> "a skip was asked for"
                forced != null -> "a ${forced.label} was asked for"
                unsure -> "a song's tempo is unsure"
                else -> "the last mix was word play"
            }
        }
        // A vocal tease competes with the moves below on its score; asked for by name, it plays wherever it can.
        teaseGates = emptyList()
        val tease = if (exitAt == null && !unsure && Moves.vocalTease && (forced == null || forced == Recipe.VOCAL_TEASE)) {
            VocalTease.plan(a, aEntryBar, nowSec, b, lyrics(a), lyrics(b), mode, aPitchSemis, history, asked = forced != null, easeBars = EASE_BARS)
                .also { teaseGates = it.gates }
        } else {
            null
        }
        if (forced == Recipe.VOCAL_TEASE) tease?.transition?.let { return it }
        // So does a mix into a song at twice or half the tempo.
        val askedOctave = forced?.takeIf { it in OctaveMix.RECIPES }
        octaveGates = emptyList()
        val octaveMix = if (octave && exitAt == null && (forced == null || askedOctave != null)) {
            OctaveMix.plan(a, aEntryBar, nowSec, b, mode, aPitchSemis, history, lift, askedOctave).also { octaveGates = it.gates }
        } else {
            null
        }
        if (askedOctave != null) octaveMix?.transition?.let { return it }
        // Ramp-ups stay short: the new song should arrive, not wait behind a long build.
        val rampBars = 4
        // An energy lift: B one or two steps up the wheel and no quieter. One step mixes as it
        // is; two steps clash in an overlap, so cuts (which play B unshifted) get a nudge, while a
        // blend still pitches B into A's key.
        val keyLift = keyLift(a, aPitchSemis, b)
        val keysFit = keysFit(a, aPitchSemis, b)
        val ranked: List<Pair<Recipe, Double>> = if (forced != null) {
            listOf((if (forced == Recipe.VOCAL_TEASE || askedOctave != null) Recipe.HARD_CUT else forced) to 0.0)
        } else if (unsure && !blendOnly) {
            listOf(Recipe.HARD_CUT to 0.0)
        } else {
            DecisionEngine.scores(a, b, beatmatched, speed, history, keysFit, mode, family)
                .mapValues { (r, s) -> if (keyLift == 2 && r.cut) s + LIFT_CUT_BONUS else s }
                .filterValues { it.isFinite() }
                .filterKeys { !blendOnly || !it.cut }
                .entries.sortedByDescending { it.value }
                .map { it.key to it.value }
        }

        val firstBar = max(0, a.barAt(nowSec) + 2)
        // A mix out is over by the end of A's music: a talking outro (SponsorBlock) isn't mixed through.
        val lastBar = lastMixBar(a)
        // B comes in where its music is: after a talking intro, if it has one.
        val firstPhrase = b.firstPhraseBar
        val musicFrom = b.musicStartBar
        // B's first sung phrase, if it comes early enough not to skip much of B.
        val firstVocal = (firstPhrase until b.barCount / 2)
            .takeWhile { b.barTime(it) - b.barTime(firstPhrase) <= MAX_VOCAL_SKIP_SEC }
            .firstOrNull { b.isPhraseStart(it) && b.vocalIn(it, it + 8) >= VOCAL }
        // For a bass drop: start B 16 (or 8) bars before its drop, so the drop lands in the mix.
        val bassDropEntry = listOf(8, 16).map { b.introEndBar - it }.firstOrNull { it >= musicFrom && b.isPhraseStart(it) }
            ?.takeIf { b.introEndBar < b.barCount - 32 }
        // B's first phrase at its main tempo: where an overlap can go if B opens at another tempo.
        val steadyEntry = (musicFrom until b.barCount - 32)
            .firstOrNull { b.isPhraseStart(it) && b.steadyIn(b.barTime(it), b.barTime(it + 16)) }
        // B need not start at its beginning: any phrase in its first 40% that runs at its main
        // tempo (so it locks to A) is a place to bring it in.
        val tempoEntries = (musicFrom until (b.barCount * MAX_ENTRY_SHARE).toInt())
            .filter { b.isPhraseStart(it) && b.steadyIn(b.barTime(it), b.barTime(it + 16)) }
        val entries = (
            listOfNotNull(
                firstPhrase,
                b.introEndBar.takeIf { it != firstPhrase && b.isPhraseStart(it) && it in max(8, musicFrom) until b.barCount - 32 },
                firstVocal,
                bassDropEntry,
                steadyEntry,
            ) + tempoEntries
            ).distinct()

        // The best few styles first; if none of them fits anywhere, every style.
        val skip = exitAt?.let { Skip(it, nowSec) }
        val lengths = BlendLength.of(family, mode)
        var options = search(ranked.take(5), a, aEntryBar, b, entries, firstPhrase, steadyEntry, firstBar, lastBar, rampBars, beatmatched, lengths, keysFit, skip)
        if (options.isEmpty() && ranked.size > 5) {
            options = search(ranked.drop(5), a, aEntryBar, b, entries, firstPhrase, steadyEntry, firstBar, lastBar, rampBars, beatmatched, lengths, keysFit, skip)
        }
        // Variety: any style nearly as good as the best is fair game, so sets don't repeat one move.
        val top = options.maxOfOrNull { it.score }
        listOfNotNull(tease?.transition?.to(tease.score), octaveMix?.transition?.to(octaveMix.score)).maxByOrNull { it.second }
            ?.takeIf { it.second >= (top ?: Double.NEGATIVE_INFINITY) - VARIETY_MARGIN }?.let { return it.first }
        val best = when {
            top == null -> null
            random == null -> options.maxBy { it.score }
            else -> options.filter { it.score >= top - VARIETY_MARGIN }.random(random)
        }
        // Nothing fits (track nearly over): short filter fade from the next bar that leaves room.
        // A skip that nothing has room for cuts on its bar.
        val c = best ?: if (exitAt != null) Candidate(Recipe.HARD_CUT, firstPhrase, exitAt, 0, 0.0) else Candidate(
            Recipe.FILTER_FADE, firstPhrase,
            exitBar = min(max(firstBar, a.outroStartBar), max(0, lastBar - 4)).coerceAtLeast(max(0, a.barAt(nowSec) + 1)),
            mixBars = max(1, min(4, lastBar - max(0, a.barAt(nowSec) + 1))),
            score = 0.0,
        )

        val turn = Math.floorMod((a.uri + b.uri).hashCode(), 3)
        val drum = SfxDressing.drum(if (SfxDressing.regional(a)) a else b, turn)
        val raw = RecipeBuilder(a, b, a.barTime(c.exitBar), b.barTime(c.entryBar), multiple, beatmatched)
            // Trickster keeps the vocal swap short and clean: a long overlap of two half-songs sounds muffled.
            .build(c.recipe, c.mixBars, rampBars, rampTo = 1 / speed, drum = drum, short = mode == MixMode.TRICKSTER)
        // A hard cut is the clean move, and a drum-fill cut brings its own drums.
        val dressed = mode == MixMode.TRICKSTER && c.recipe != Recipe.HARD_CUT && c.recipe != Recipe.DRUM_FILL_CUT
        val built = if (dressed) withSoundEffects(raw, a, b, c, entrySec = b.barTime(c.entryBar), family = family) else raw

        val tempoText = when {
            beatmatched -> if (abs(speed - 1) < 0.0005) "same tempo" else "ease ${a.bpm.roundToInt()} → ${(a.bpm / speed).roundToInt()} BPM"
            c.recipe == Recipe.LOOP_RAMP -> "ramp ${a.bpm.roundToInt()} → ${(a.bpm / speed).roundToInt()} BPM"
            else -> "${a.bpm.roundToInt()} → ${b.bpm.roundToInt()} BPM"
        }
        val where = when (c.exitBar) {
            a.outroStartBar -> "at the outro"
            in a.dropBars -> "at the breakdown"
            else -> "at bar ${c.exitBar + 1}"
        }
        val into = when {
            c.recipe == Recipe.VOCAL_SWAP -> " over B's vocal"
            c.recipe == Recipe.BASS_DROP || c.recipe == Recipe.DROP_SWAP -> " onto B's drop"
            c.entryBar != firstPhrase -> " into B's drop"
            else -> ""
        }
        val keyText = if (keyLift > 0) " · key lift +$keyLift" else ""
        val name = if (c.recipe == Recipe.DRUM_FILL_CUT) "${drum.label} fill cut" else c.recipe.label
        return Transition(
            recipe = c.recipe,
            startSec = built.startSec,
            exitBar = c.exitBar,
            exitSec = a.barTime(c.exitBar),
            endSec = built.endSec,
            entryBar = c.entryBar,
            entrySec = b.barTime(c.entryBar),
            tempoMultiple = multiple,
            beatmatched = beatmatched,
            aPlan = built.aPlan,
            bPlan = built.bPlan,
            // B always plays at its own tempo: A eases to it over the bars before the move (key-locked).
            aSpeedRamp = built.speedRamp ?: if (beatmatched && abs(speed - 1) >= 0.0005) {
                Ramp(max(nowSec, built.startSec - EASE_BARS * a.barSec), built.startSec, 1f, (1 / speed).toFloat())
            } else null,
            handoverSec = built.handoverSec,
            bPitchSemis = 0,
            phases = built.phases,
            description = "$name $where$into · $tempoText$keyText",
        )
    }

    internal fun lastMixBar(a: TrackInfo) = min(floor((a.durationSec - 0.25 - a.downbeatSec) / a.barSec).toInt(), a.musicEndBar)

    /**
     * Play full song: A runs to its end and B blends in over its last bars. With no room to
     * blend, A plays on to its last bar and cuts there.
     */
    fun planFullSong(
        a: TrackInfo,
        aEntryBar: Int,
        nowSec: Double,
        b: TrackInfo,
        history: List<Recipe> = emptyList(),
        aPitchSemis: Int = 0,
        mode: MixMode = MixMode.SMOOTH,
        random: Random? = null,
        lyrics: (TrackInfo) -> TimedLyrics? = { null },
        styleFamily: String? = null,
    ): Transition {
        val last = lastMixBar(a)
        for (bars in FULL_SONG_BLEND_BARS) {
            if (a.barTime(last - bars) <= nowSec) continue
            val blend = plan(a, aEntryBar, nowSec, b, history, null, aPitchSemis, mode, random, lyrics, styleFamily, exitAt = last - bars, blendOnly = true)
            if (blend.recipe != Recipe.HARD_CUT) return blend
        }
        return plan(a, aEntryBar, nowSec, b, history, Recipe.HARD_CUT, aPitchSemis, mode, random, lyrics, styleFamily, exitAt = max(last, a.barAt(nowSec) + 1))
    }

    /** How far from A's end a full-song blend may start, shortest first. */
    private val FULL_SONG_BLEND_BARS = listOf(4, 8)

    /** How a word-play mix bridges the tempo gap between the songs. */
    enum class WordBridge(val label: String) {
        /** Up to [MAX_RAMP]: A eased to B's tempo before its line, its key locked, so B comes in on the beat. */
        LOCKED("locked"),

        /** Further apart: A's last loop rings out in an echo and a reverb wash, under B at its own tempo. */
        ECHO("echo bridge"),
    }

    /**
     * The word-play mix, when [WordPlay] finds a line B can finish: A's line loops twice, its first
     * part four times, and B comes in on its cue mark, where its own line opens with the rest.
     */
    private fun wordPlay(
        a: TrackInfo,
        aEntryBar: Int,
        nowSec: Double,
        b: TrackInfo,
        lyrics: (TrackInfo) -> TimedLyrics?,
        mode: MixMode,
        multiple: Double,
        speed: Double,
    ): Transition? {
        val aL = lyrics(a)
        val bL = lyrics(b)
        if (aL == null || bL == null) {
            wordPlayNote = "no lyrics for " + listOfNotNull(a.title.takeIf { aL == null }, b.title.takeIf { bL == null }).joinToString(" or ") { "\"$it\"" }
            return null
        }
        val aStart = a.barTime(aEntryBar)
        val available = a.musicEndSec - aStart
        val aFrom = max(nowSec + 8.0, aStart + min(MIN_PLAY_SEC, 0.6 * available))
        val bTo = min(b.durationSec * WordPlay.MAX_ENTRY_SHARE, b.musicEndSec - MIN_B_REMAINING_SEC)
        // B comes in more gently where its drums are light.
        val bEnergy = { sec: Double -> b.energyIn(b.barAt(sec), b.barAt(sec) + 1) }
        val titles = WordPlay.titleKeys(a.title) + WordPlay.titleKeys(b.title)
        // Both ends inside the music: A's loops before any talking outro, B's line after any talking intro.
        val search = WordPlay.search(aL, bL, aFrom, a.musicEndSec - 5.0, max(0.5, b.musicStartSec), bTo, aStart + TARGET_PLAY_SEC, a.beatSec, bEnergy, titles)
        // Trickster counts word play among its tricks, so it takes a looser link; Smooth sets only cut for the clearest.
        val needed = if (mode == MixMode.TRICKSTER) WordPlay.TRICKSTER_MIN_SCORE else WordPlay.MIN_SCORE + SMOOTH_WORD_MARGIN
        val link = search.link
        if (link == null || link.score < needed) {
            wordPlayNote = when {
                search.aLines == 0 -> "\"${a.title}\" sings no line where it could leave"
                search.bLines == 0 -> "\"${b.title}\" opens no line early enough to answer"
                link == null -> "no line of A that B could finish (${search.aLines} lines of A, ${search.bLines} of B)"
                else -> "best link ${link.label} scored ${"%.1f".format(link.score)}, needs $needed"
            }
            return null
        }
        wordPlayNote = "using ${link.label} (score ${"%.1f".format(link.score)})"
        val bridge = if (abs(1 / speed - 1) <= MAX_RAMP) WordBridge.LOCKED else WordBridge.ECHO
        val locked = bridge == WordBridge.LOCKED
        val aBeat = a.beatSec
        // A's loop starts on the quarter beat its line starts in. B's cue mark goes back to the half beat its line
        // starts in: lyric times run up to 0.3 s late, which would clip its first word, and singers come in on the beat.
        val quarter = aBeat / 4
        val loopStart = a.downbeatSec + floor((link.aLine.first().startSec - a.downbeatSec) / quarter) * quarter
        val halfBeat = b.beatSec / 2
        val cue = max(0.0, b.downbeatSec + floor((link.bWord.startSec - b.downbeatSec) / halfBeat) * halfBeat)
        val halfStart = loopStart + WordPlay.LINE_TIMES * link.lineBeats * aBeat
        val onBeat = loopStart + link.loopBeats * aBeat
        // A's line may not start where B's does in the beat: the last loop ends up to half a beat early or late, so B's beats carry on from A's.
        val cut = if (!locked) onBeat else {
            val gap = (cue - b.downbeatSec) / b.beatSec - (onBeat - a.downbeatSec) / aBeat
            onBeat + (gap - Math.rint(gap)) * aBeat
        }
        val aEvents = buildList {
            // The loops share one capture, so the short one is the start of the long one.
            add(FxEvent(FxType.LOOP_ROLL, loopStart, halfStart, p1 = link.lineBeats.toFloat()))
            add(FxEvent(FxType.LOOP_ROLL, halfStart, cut, p1 = link.halfBeats.toFloat()))
            if (!locked) {
                add(FxEvent(FxType.ECHO, cut - aBeat / 2, cut, 0.8f, 0.8f, p1 = 0.5f, p2 = 0.45f))
                add(FxEvent(FxType.REVERB, cut - link.halfBeats * aBeat, cut, 0.1f, 0.6f, p1 = 3f))
            }
        }
        val aPlan = FxPlan(a.beatSec, a.downbeatSec, Lane(listOf(Ramp(cut, cut + CUT_SEC, 1f, 0f)), 1f), Lane(emptyList(), 1f), aEvents)
        val bPlan = FxPlan(b.beatSec, b.downbeatSec, Lane(listOf(Ramp(cue, cue + CUT_SEC, 0f, 1f)), 1f), Lane(emptyList(), 1f), emptyList())
        val tempoText = if (locked) {
            if (abs(speed - 1) < 0.0005) "same tempo" else "ease ${a.bpm.roundToInt()} → ${(a.bpm / speed).roundToInt()} BPM"
        } else {
            "${a.bpm.roundToInt()} → ${b.bpm.roundToInt()} BPM"
        }
        return Transition(
            recipe = Recipe.WORD_PLAY,
            startSec = loopStart,
            exitBar = a.barAt(cut),
            exitSec = cut,
            endSec = min(cut + 2 * a.barSec, a.durationSec - 0.1),
            entryBar = max(0, b.barAt(cue)),
            entrySec = cue,
            tempoMultiple = multiple,
            beatmatched = locked,
            aPlan = aPlan,
            bPlan = bPlan,
            aSpeedRamp = if (locked && abs(speed - 1) >= 0.0005) {
                Ramp(max(nowSec, loopStart - EASE_BARS * a.barSec), loopStart, 1f, (1 / speed).toFloat())
            } else null,
            handoverSec = cut + CUT_SEC,
            bPitchSemis = 0,
            phases = listOf(
                Phase("Line twice", loopStart, halfStart),
                Phase("Half ×${WordPlay.HALF_TIMES}", halfStart, cut),
                Phase("B finishes ${link.label}", cut, cut + a.barSec),
            ),
            description = "Word play ${link.label} · ${bridge.label} · $tempoText",
        )
    }

    /** A word-play cut doesn't click: 12 ms. */
    private const val CUT_SEC = 0.012

    /** How much clearer than the minimum a link must be for a Smooth set to cut for it. */
    private const val SMOOTH_WORD_MARGIN = 0.8

    /**
     * Energy-boost mixing: 1 or 2 when B sits that many steps up the Camelot wheel from A, in
     * the same mode, and is no quieter, so the set lifts; else 0. Unclear keys never count.
     */
    fun keyLift(a: TrackInfo, aPitchSemis: Int, b: TrackInfo): Int {
        if (a.keyConfidence < KEY_CONFIDENT || b.keyConfidence < KEY_CONFIDENT) return 0
        if (a.keyMinor != b.keyMinor || b.loudnessDb < a.loudnessDb - 1.0) return 0
        val steps = Math.floorMod(Camelot.number(b.keyPc, b.keyMinor) - Camelot.number(a.keyPc + aPitchSemis, a.keyMinor), 12)
        return if (steps == 1 || steps == 2) steps else 0
    }

    /**
     * Whether B's own key sits next to A's on the Camelot wheel. B is never re-pitched: like a
     * DJ, a clash is hidden by the move (one bassline, a filter, a short overlap), not by pitching.
     * Unclear keys are treated as fitting rather than guessed.
     */
    fun keysFit(a: TrackInfo, aPitchSemis: Int, b: TrackInfo): Boolean {
        if (a.keyConfidence < KEY_CONFIDENT || b.keyConfidence < KEY_CONFIDENT) return true
        return Camelot.distance(a.keyPc + aPitchSemis, a.keyMinor, b.keyPc, b.keyMinor) <= 1
    }

    internal const val KEY_CONFIDENT = 0.25f

    /** Bars over which A eases to B's tempo before a beat-matched move. */
    private const val EASE_BARS = 8

    /** How much a two-step key lift favours cutting over blending. */
    private const val LIFT_CUT_BONUS = 0.6

    /** Mean vocalness for a phrase to count as sung. */
    private const val VOCAL = 0.55

    /** B may be entered anywhere in its first 40%. */
    private const val MAX_ENTRY_SHARE = 0.4

    /** Score lost per minute of B skipped by entering it late. */
    private const val SKIP_COST_PER_MIN = 0.4

    /** How much of B a vocal swap may skip to reach B's first sung phrase. */
    private const val MAX_VOCAL_SKIP_SEC = 45.0

    /** How close to the best score a style must be to be picked for variety (scores carry the genre weight). */
    private const val VARIETY_MARGIN = 1.3

    /** A skip's move needs its lead-in to start at least this far ahead of the tap. */
    private const val SKIP_MARGIN_SEC = 0.25

    /** For each of [recipes] that fits somewhere, its best (entry, exit). */
    private fun search(
        recipes: List<Pair<Recipe, Double>>,
        a: TrackInfo,
        aEntryBar: Int,
        b: TrackInfo,
        entries: List<Int>,
        firstPhrase: Int,
        steadyEntry: Int?,
        firstBar: Int,
        lastBar: Int,
        rampBars: Int,
        beatmatched: Boolean,
        lengths: BlendLength,
        keysFit: Boolean,
        skip: Skip? = null,
    ): List<Candidate> = recipes.mapNotNull { (recipe, recipeScore) ->
        var best: Candidate? = null
        run {
            for (entry in entries) for (mix in mixOptions(recipe, beatmatched, b, entry, lengths)) {
                val pre = if (recipe == Recipe.LOOP_RAMP) rampBars else recipe.preBars
                val exits = when {
                    // A skip's bar, if the move's lead-in hasn't already passed and A lasts through it.
                    skip != null -> {
                        val room = a.barTime(skip.exitBar - pre) >= skip.nowSec + SKIP_MARGIN_SEC &&
                            skip.exitBar + (if (recipe.cut) recipe.tailBars else mix) <= lastBar
                        if (room) skip.exitBar..skip.exitBar else IntRange.EMPTY
                    }
                    recipe.cut -> firstBar + pre..lastBar - recipe.tailBars
                    else -> firstBar..lastBar - mix
                }
                for (exit in exits) {
                    // A power cut stops A mid-phrase on purpose; every other move waits for a phrase.
                    if (skip == null && recipe != Recipe.POWER_CUT && !a.isPhraseStart(exit)) continue
                    // A loop mix is for a song that fades out: full bars to loop, then a thin tail
                    // that a plain blend would only ride over.
                    if (recipe == Recipe.LOOP_MIX) {
                        val loop = LoopMix.bars(a)
                        if (a.energyIn(exit, exit + loop) < LOOP_SOURCE_ENERGY || a.energyIn(exit + loop, exit + mix) >= LOOP_TAIL_ENERGY) continue
                    }
                    // An overlap needs both tracks at their main tempo for its whole length,
                    // or the beat grids drift apart (a half-time intro, a tempo switch).
                    var voices = 0.0
                    if (!recipe.cut && mix > 0) {
                        if (!a.steadyIn(a.barTime(exit), a.barTime(exit + mix))) continue
                        if (!b.steadyIn(b.barTime(entry), b.barTime(entry + mix))) continue
                        // Two singers at once is where a key clash is heard at once: never in
                        // clashing keys, and best avoided even in matching ones. (A vocal swap and
                        // a mashup take one voice out themselves.)
                        if (recipe !in VOICE_HANDLING && a.vocalIn(exit, exit + mix) >= SINGING && b.vocalIn(entry, entry + mix) >= SINGING) {
                            if (!keysFit) continue
                            voices = -BOTH_SINGING_COST
                        }
                    }
                    val score = recipeScore + exitScore(a, aEntryBar, exit, recipe, mix, skipped = skip != null) +
                        entryScore(b, entry, firstPhrase, steadyEntry, recipe, mix) + lengthScore(recipe, mix, lengths) + voices
                    if (score > (best?.score ?: Double.NEGATIVE_INFINITY)) best = Candidate(recipe, entry, exit, mix, score)
                }
            }
        }
        best
    }

    /**
     * Trickster dressing ([SfxDressing]): a build on A into the moment B takes over, then a hit
     * on B's first beat (or its drop), both picked by style and sized to the music there.
     */
    private fun withSoundEffects(raw: RecipeBuilder.Built, a: TrackInfo, b: TrackInfo, c: Candidate, entrySec: Double, family: String): RecipeBuilder.Built {
        val exit = a.barTime(c.exitBar)
        // B's big moment: its drop for a bass drop; a blend builds into its bass swap, halfway
        // through, and the hit lands on the swap; a cut hits on B's first beat.
        // A weave's moment is B landing, at its end.
        val swapBars = when {
            c.recipe == Recipe.WEAVE -> c.mixBars
            c.recipe == Recipe.VOCAL_SWAP -> RecipeBuilder.SHORT_SWAP_BARS
            !c.recipe.cut && c.recipe != Recipe.BASS_DROP -> c.mixBars / 2
            else -> 0
        }
        val bHit = if (c.recipe == Recipe.BASS_DROP) b.barTime(b.introEndBar) else entrySec + swapBars * b.barSec
        val aHit = if (c.recipe == Recipe.BASS_DROP) exit + (c.mixBars - 1) * a.barSec else exit + swapBars * a.barSec
        // Sized to the moment: as long a build as A has room for, as loud as the music there.
        val turn = Math.floorMod((a.uri + b.uri).hashCode(), 3)
        val aHitBar = a.barAt(aHit + 0.01)
        val buildBars = if (c.recipe.cut) SfxDressing.buildBars(a, aHitBar).coerceAtMost(4) else 4
        val build = SfxDressing.build(a, aHitBar, buildBars, turn, family = family)
        val hits = SfxDressing.hit(b, b.barAt(bHit + 0.01), turn, family = family)
        return RecipeBuilder.Built(
            raw.aPlan.withEvents(build),
            raw.bPlan.withEvents(hits),
            raw.startSec, raw.endSec, raw.phases, raw.speedRamp, handoverSec = raw.handoverSec,
        )
    }

    /** A skip: B must come in on A's bar [exitBar], planned at [nowSec]. */
    private class Skip(val exitBar: Int, val nowSec: Double)

    /** The overlap lengths to try for [recipe], in bars; a blend's come from its genre ([lengths]). */
    private fun mixOptions(recipe: Recipe, beatmatched: Boolean, b: TrackInfo, entry: Int, lengths: BlendLength): List<Int> = when {
        recipe.cut -> listOf(0)
        // Lead-in bars up to B's drop, plus the bar after it.
        recipe == Recipe.BASS_DROP -> listOf((b.introEndBar - entry).let { if (it == 8 || it == 16) it + 1 else 0 })
        recipe == Recipe.VOCAL_SWAP -> listOf(12)
        recipe == Recipe.ACAPELLA_MASHUP || recipe == Recipe.VOCAL_CARRY -> listOf(16)
        recipe == Recipe.BREAKDOWN_SWAP -> listOf(8)
        recipe == Recipe.WEAVE -> listOf(8)
        // Different tempos can only overlap briefly.
        !beatmatched -> listOf(4)
        recipe in GENRE_LENGTH_BLENDS || recipe == Recipe.LOOP_MIX -> lengths.options
        quietBars(b, entry) >= 16 -> listOf(12)
        else -> listOf(8)
    }

    /** Blends whose length follows the genre ([BlendLength]). */
    private val GENRE_LENGTH_BLENDS = setOf(Recipe.BASS_SWAP_BLEND, Recipe.PHASER_BLEND, Recipe.FLANGER_BLEND, Recipe.FILTER_FADE, Recipe.LOFI_FADE)

    /** The genre's own blend length scores best; each halving or doubling away from it costs [LENGTH_WEIGHT]. */
    private fun lengthScore(recipe: Recipe, mix: Int, lengths: BlendLength): Double =
        if (recipe in GENRE_LENGTH_BLENDS && mix > 0) -LENGTH_WEIGHT * abs(ln(mix.toDouble() / lengths.target) / ln(2.0)) else 0.0

    private const val LENGTH_WEIGHT = 0.6

    /** Blends that deal with the two voices themselves. */
    private val VOICE_HANDLING = setOf(Recipe.VOCAL_SWAP, Recipe.ACAPELLA_MASHUP, Recipe.VOCAL_CARRY)

    /** Mean vocalness over an overlap that counts as singing through it. */
    private const val SINGING = 0.45

    /** Two voices over each other, even in tune, muddy the mix. */
    private const val BOTH_SINGING_COST = 0.8

    /** Bars from [from] before the track gets loud. */
    private fun quietBars(t: TrackInfo, from: Int): Int {
        var n = 0
        while (from + n < t.barCount && t.barEnergy[from + n] < LOUD) n++
        return n
    }

    private fun meanEnergy(t: TrackInfo, from: Int, to: Int): Double {
        val lo = from.coerceIn(0, t.barCount)
        val hi = to.coerceIn(lo, t.barCount)
        return if (hi == lo) 0.0 else (lo until hi).sumOf { t.barEnergy[it].toDouble() } / (hi - lo)
    }

    /** [skipped]: the listener asked to leave, so how long A has played no longer counts. */
    private fun exitScore(a: TrackInfo, aEntryBar: Int, exit: Int, recipe: Recipe, mix: Int, skipped: Boolean = false): Double {
        // When B takes over: the cut itself, or halfway through a blend. A long genre blend (32 or
        // 64 bars of house or techno) is the mix, not more of A: its overlap past 8 bars isn't
        // counted as A playing on.
        val handover = when {
            recipe.cut -> exit
            recipe == Recipe.VOCAL_SWAP -> exit + 6
            recipe == Recipe.ACAPELLA_MASHUP || recipe == Recipe.VOCAL_CARRY -> exit + 8
            recipe == Recipe.BASS_DROP -> exit + mix - 1
            recipe == Recipe.BREAKDOWN_SWAP -> exit + 2
            recipe == Recipe.WEAVE -> exit + mix
            else -> exit + min(mix / 2, 8)
        }
        val played = a.barTime(handover) - a.barTime(aEntryBar)
        val available = a.musicEndSec - a.barTime(aEntryBar)
        if (!skipped && played < min(MIN_PLAY_SEC, 0.6 * available)) return Double.NEGATIVE_INFINITY
        var s = if (skipped) 0.0 else -abs(played - TARGET_PLAY_SEC) / 45
        if (exit == a.outroStartBar || exit in a.dropBars) s += 1.2
        val before = meanEnergy(a, exit - 8, exit)
        val after = meanEnergy(a, exit, exit + 8)
        if (recipe == Recipe.DROP_SWAP) {
            // Only where A's own drop would land: a quiet run-up, then full energy.
            if (a.energyIn(exit - 4, exit) >= 0.65 || a.energyIn(exit, exit + 4) < 0.85) return Double.NEGATIVE_INFINITY
            s += 0.8
        } else if (recipe == Recipe.BREAKDOWN_SWAP) {
            // Only over a real breakdown: eight or more open bars from where it starts.
            if (exit !in a.dropBars || quietBars(a, exit) < 8) return Double.NEGATIVE_INFINITY
            s += 0.6
        } else if (recipe == Recipe.SCRATCH_CUT && a.vocalIn(exit - 1, exit) >= 0.5) {
            // Scratching over a sung bar chops the vocal; only where A's last bar is instrumental.
            return Double.NEGATIVE_INFINITY
        } else if (recipe.cut) {
            s += (before - 0.6) * 1.5 // end a loud phrase with a bang
        } else if (recipe == Recipe.VOCAL_SWAP) {
            s += (after - 0.75) * 2 // B's vocal needs A's full beat underneath
            s += (1 - a.vocalIn(exit, exit + 8)) * 0.8 // cleaner still if A is instrumental there
        } else if (recipe == Recipe.VOCAL_CARRY) {
            // Only where A is really singing: its voice is all that's left of it.
            if (a.vocalIn(exit, exit + 8) < VOCAL) return Double.NEGATIVE_INFINITY
            s += 0.6
        } else {
            s += (before - after) * 2 // blend over a stretch where A calms down
            s -= max(0.0, after - 0.75) * 2
        }
        // Leaving before the main section has had its 16 bars feels premature.
        if (!skipped && exit < a.introEndBar + 16 && a.barCount > a.introEndBar + 32) s -= 1.0
        return s
    }

    private fun entryScore(b: TrackInfo, entry: Int, firstPhrase: Int, steadyEntry: Int?, recipe: Recipe, mix: Int): Double {
        if (b.musicEndSec - b.barTime(entry) < MIN_B_REMAINING_SEC) return Double.NEGATIVE_INFINITY
        val atDrop = entry != firstPhrase
        val skipped = (b.barTime(entry) - b.barTime(firstPhrase)) / 60
        if (recipe == Recipe.BASS_DROP) {
            // Valid only when B's drop lands 8 or 16 bars after B starts.
            // An 8-bar lead-in gets B going sooner than a 16-bar one.
            return when (mix) {
                9 -> 1.2
                17 -> 0.4
                else -> Double.NEGATIVE_INFINITY
            }
        }
        if (recipe == Recipe.VOCAL_SWAP || recipe == Recipe.ACAPELLA_MASHUP) {
            // A sung phrase landing on the other track's beat is the showpiece move when it's available.
            return if (b.vocalIn(entry, entry + 8) >= VOCAL) 1.8 - 0.2 * skipped else Double.NEGATIVE_INFINITY
        }
        if (recipe == Recipe.VOCAL_CARRY) {
            // A's voice needs B's quiet, wordless intro to sing over.
            return if (b.vocalIn(entry, entry + 8) < SINGING && quietBars(b, entry) >= 4) 1.0 - SKIP_COST_PER_MIN * skipped else Double.NEGATIVE_INFINITY
        }
        if (recipe == Recipe.DROP_SWAP || recipe == Recipe.POWER_CUT) {
            // B must come in at full swing: its drop replaces A's (or breaks the silence).
            return if (b.energyIn(entry, entry + 4) >= 0.8) 1.0 - 0.3 * skipped else Double.NEGATIVE_INFINITY
        }
        if (recipe == Recipe.BREAKDOWN_SWAP) {
            // B's beat has to be there to carry the floor under the breakdown.
            return if (b.energyIn(entry, entry + 4) >= 0.6) 0.5 - SKIP_COST_PER_MIN * skipped else Double.NEGATIVE_INFINITY
        }
        if (!recipe.cut) {
            // A blend can come in anywhere B runs at its matched tempo (the search only offers
            // such phrases), preferably over a quieter stretch, with a small cost for what it
            // skips. If B opens at another tempo, skipping that intro costs nothing extra.
            val introElsewhere = steadyEntry != null && steadyEntry != firstPhrase && entry <= steadyEntry
            val quiet = if (quietBars(b, entry) < mix / 2) -1.5 else 0.3
            return quiet - if (introElsewhere) 0.0 else SKIP_COST_PER_MIN * skipped
        }
        val loudAtEntry = b.energyIn(entry, entry + 4) >= 0.8
        return when {
            !atDrop -> 0.2
            // Dropping B in only lands if B is in full swing there.
            recipe in DROP_RECIPES && loudAtEntry -> 0.8 - 0.3 * skipped
            loudAtEntry -> -0.3 * skipped
            // Cutting into the middle of a quiet stretch is the weakest entry of all.
            else -> -0.8 - 0.3 * skipped
        }
    }

    /** Cuts that hit hardest when B comes in at full energy. */
    private val DROP_RECIPES = setOf(
        Recipe.BACKSPIN_DROP, Recipe.LOOP_RAMP, Recipe.GATE_BUILD, Recipe.ECHO_OUT, Recipe.BRAKE_STOP, Recipe.DRUM_FILL_CUT,
        Recipe.REVERB_WASH,
    )

    /** A loop mix's loop must be full bars, and what it covers must be thinning out. */
    private const val LOOP_SOURCE_ENERGY = 0.8
    private const val LOOP_TAIL_ENERGY = 0.5
}
