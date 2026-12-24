package com.autodj.dj

import com.autodj.analysis.Genres
import com.autodj.dj.fx.Drum
import com.autodj.dj.fx.FxEvent
import com.autodj.dj.fx.FxType
import com.autodj.dj.fx.Lane
import com.autodj.dj.fx.Ramp
import com.autodj.lyrics.LyricWord
import com.autodj.lyrics.TimedLyrics
import com.autodj.lyrics.WordKey
import com.autodj.model.TrackInfo
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * When the playhead reaches bar [atBar], jump back to bar [toBar] (played again on the other
 * deck): a crossfade for a hook replay, a hard [cut] for a rewind.
 */
class Replay(val atBar: Int, val toBar: Int, val cut: Boolean = false)

/** A trick shown to the listener, in the track's own seconds. */
class Trick(val label: String, val startSec: Double, val endSec: Double)

/** What AutoDJ does *inside* one track, apart from the transitions at either end. */
class Performance(
    /** Effects in the track's own time. */
    val events: List<FxEvent>,
    /** Absolute deck speed over track time (key-locked). */
    val speed: Lane,
    val replay: Replay?,
    val tricks: List<Trick>,
    /** The speed the set's master tempo asks of this track. */
    val targetSpeed: Double,
    /** When the song steps up a key for its last chorus (track seconds), or null. */
    val keyLiftSec: Double? = null,
)

/**
 * Plans what happens inside a track from its structure.
 *
 * Both modes:
 * - **Master tempo:** after a mix the track glides to the set's master tempo rather than back
 *   to its own BPM, so the set keeps a tempo arc.
 * - **Tempo push:** through the main section the deck speeds up (key-locked) to lift energy:
 *   4% in Smooth, 2.5% in Trickster.
 *
 * Trickster only:
 * - **Loop-roll builds:** the two bars before a drop become a roll tightening from one beat to
 *   an eighth under a rising high-pass, dressed with sound effects by [SfxDressing]: a build as
 *   long as the quiet run-up and a hit sized to the drop.
 *   Every other drop gets half a beat of silence before it lands.
 * - **Slip reverse:** some drops without a roll get the four beats before them played backwards
 *   instead, the song running on underneath so it lands on the drop (see [slipReverse]).
 * - **One-beat cut:** a beat of silence before a big section that has a loud run-up (see [OneBeatCut]);
 *   Smooth ducks it instead.
 * - **Hook replay:** after a sung hook's first pass, jump back and play it again.
 * - **Rewind:** otherwise, in hip-hop, bass, Latin and Indian music, the first drop is pulled
 *   up: a spinback at the end of its first 8 bars and straight back to the top of the drop.
 * - **Phrase fills:** at the end of nearly every 8-bar phrase, a scratch, roll, echo throw,
 *   gate stutter, laser zaps, brake, spinback, whoosh, crash, gunshot or air horn, rotating by
 *   style, at a level that follows the energy there. Scratches are slow baby scratches over the
 *   live beat. Indian music gets its region's drums (dappu, marfa, thavil or dhol), sirens,
 *   horns and a nadaswaram sting in the rotation.
 */
object Performer {
    /** How far a track may be pushed from its own tempo. */
    const val MAX_STRETCH = 0.06
    private const val LOUD = 0.7

    /** Tempo push across the main section: Smooth leans on it for energy, Trickster on tricks. */
    private fun push(mode: MixMode) = if (mode == MixMode.SMOOTH) 0.04 else 0.025

    /** Phrase-end tricks, in rotation, by style. */
    /** [voiceSafe]: sits on top of the singing (an effect, a drum, an echo) instead of taking over the track. */
    private enum class Fill(val label: String, val voiceSafe: Boolean) {
        SCRATCH("Scratch fill", false),
        ROLL("Roll fill", false),
        ECHO_THROW("Echo throw", true),
        GATE("Gate stutter", false),
        LASER("Laser zaps", true),
        BRAKE("Brake", false),
        SPINBACK("Spinback", false),
        HORN("Air horn", true),
        WHOOSH("Whoosh", true),
        GUNSHOT("Gunshot", true),
        CRASH("Crash", true),
        DAPPU("Dappu fill", true),
        MARFA("Marfa roll", true),
        DHOL("Dhol fill", true),
        THAVIL("Thavil roll", true),
        REED("Nadaswaram", true),
        SIREN("Siren", true),

        /** The beat alone for a bar (the voice and melody cut), everything back on the one. */
        MID_KILL("Mids out", false),

        /** A bar heard as if from the next room, opening up on the downbeat. */
        MUFFLE("Muffle", true),

        /** A bar at half speed, key kept, snapping back on the downbeat: slow motion, then the drop. */
        HALF_TIME("Half-time", false),

        WHISTLE("Whistle calls", true),
        TIMBALES("Timbales roll", true),
        COWBELL("Cowbell", true),
        GUIRA("Güira", true),
        SHAKER("Shaker", true),
        CLAPS("Claps", true),
        DARBUKA("Darbuka roll", true),
        MIZMAR("Mizmar", true),

        /** Eight shots in 16ths into the phrase: the rapid-fire burst. */
        BURST("Gun burst", true),

        /** The slide racked a beat early, one shot on the one. */
        RELOAD("Reload + shot", true),
        FIREWORK("Firework", true),
        WHIP("Whip crack", true),
        CHENDA("Chenda roll", true),
        URUMI("Urumi groan", true),

        // Recorded sounds (SfxSamples).
        CROWD("Crowd cheer", true),

        /** A screamed hype line ending on the one: only where nobody is singing. */
        SHOUT("Hype shout", false),
        KACHING("Ka-ching", true),
        SLIDE("Slide whistle", true),
        WOLF("Wolf whistle", true),
        CLOWN("Clown horn", true),

        // Effect combos: several effects at once, each one a recognisable DJ move.

        /** Riser, phaser and reverb swelling together into the phrase: the classic build. */
        RISER_SWELL("Riser swell", false),

        /** Delay, phaser and a bit-crush piling up over a bar: a psychedelic breakdown. */
        CHAOS("Chaos", false),

        /** A roll tightening under a rising filter into a reverb wash. */
        SWIRL("Swirl", false),

        /** The track fades out under its own echo for a bar, then comes back on the one. */
        AFRO_ECHO("Afro echo", false),
    }

    private val SOUTH_FILLS = listOf(
        Fill.DAPPU, Fill.HORN, Fill.CHENDA, Fill.ECHO_THROW, Fill.MARFA, Fill.WOLF, Fill.REED, Fill.BURST, Fill.DAPPU, Fill.URUMI,
        Fill.WHISTLE, Fill.CROWD, Fill.ROLL, Fill.THAVIL, Fill.FIREWORK, Fill.ECHO_THROW,
    )

    /** Latin and Arabic sounds: they take every other turn from the genre's own tricks (see [regionalFills]). */
    private val LATIN_SOUNDS = listOf(Fill.TIMBALES, Fill.WHISTLE, Fill.COWBELL, Fill.GUIRA, Fill.TIMBALES, Fill.SHAKER)
    private val ARABIC_SOUNDS = listOf(Fill.DARBUKA, Fill.CLAPS, Fill.MIZMAR, Fill.DARBUKA, Fill.CLAPS)

    /**
     * A Latin- or Arabic-flavoured track's fills: the region's sounds alternating with the
     * genre's tricks, so a Spanish techno track is still techno, with timbales on top.
     */
    private fun regionalFills(sounds: List<Fill>, genre: List<Fill>): List<Fill> =
        (0 until 2 * maxOf(sounds.size, genre.size)).map { i -> if (i % 2 == 0) sounds[i / 2 % sounds.size] else genre[i / 2 % genre.size] }
    private val NORTH_FILLS = listOf(
        Fill.DHOL, Fill.HORN, Fill.SHOUT, Fill.ECHO_THROW, Fill.DHOL, Fill.FIREWORK, Fill.ROLL, Fill.BRAKE, Fill.GUNSHOT, Fill.CROWD,
        Fill.ECHO_THROW,
    )
    private val INDIAN_FILLS = listOf(
        Fill.DAPPU, Fill.HORN, Fill.DHOL, Fill.CROWD, Fill.ECHO_THROW, Fill.CHENDA, Fill.MARFA, Fill.FIREWORK, Fill.REED, Fill.ROLL,
    )

    /** Styles where pulling a drop back up is part of the culture. */
    private val REWIND_FAMILIES = setOf(Genres.HIPHOP, Genres.LATIN, Genres.BASS, Genres.DNB)

    /**
     * Each genre's phrase fills, in rotation. Scratching is hip-hop's: anywhere else it breaks
     * the flow, so no other genre has it. House and trance stay smooth (rolls, echoes, sweeps),
     * techno minimal, bass music and drum & bass loud, chill barely there.
     */
    private val FILLS: Map<String, List<Fill>> = mapOf(
        Genres.HIPHOP to listOf(
            Fill.SCRATCH, Fill.SHOUT, Fill.ECHO_THROW, Fill.HORN, Fill.KACHING, Fill.HALF_TIME, Fill.BRAKE, Fill.BURST, Fill.SCRATCH, Fill.CROWD,
            Fill.GUNSHOT, Fill.SPINBACK, Fill.RELOAD, Fill.WHOOSH, Fill.WOLF, Fill.ECHO_THROW, Fill.LASER,
        ),
        Genres.HOUSE to listOf(
            Fill.ROLL, Fill.ECHO_THROW, Fill.MID_KILL, Fill.SHOUT, Fill.SWIRL, Fill.WHOOSH, Fill.HALF_TIME, Fill.CRASH, Fill.CROWD, Fill.RISER_SWELL,
            Fill.GATE, Fill.MUFFLE, Fill.ROLL, Fill.ECHO_THROW,
        ),
        Genres.TECHNO to listOf(Fill.GATE, Fill.MID_KILL, Fill.ROLL, Fill.CHAOS, Fill.ECHO_THROW, Fill.MUFFLE, Fill.SWIRL, Fill.ROLL, Fill.GATE),
        Genres.TRANCE to listOf(Fill.ROLL, Fill.RISER_SWELL, Fill.CROWD, Fill.WHOOSH, Fill.MUFFLE, Fill.SWIRL, Fill.CRASH, Fill.ECHO_THROW, Fill.GATE),
        Genres.DNB to listOf(
            Fill.ROLL, Fill.SHOUT, Fill.HALF_TIME, Fill.CHAOS, Fill.BURST, Fill.ECHO_THROW, Fill.HORN, Fill.SPINBACK, Fill.CROWD, Fill.LASER,
        ),
        Genres.BASS to listOf(
            Fill.LASER, Fill.SHOUT, Fill.HALF_TIME, Fill.BURST, Fill.CHAOS, Fill.ROLL, Fill.GUNSHOT, Fill.CROWD, Fill.SPINBACK, Fill.RELOAD,
            Fill.ECHO_THROW, Fill.HORN,
        ),
        Genres.LATIN to listOf(
            Fill.HORN, Fill.SHOUT, Fill.AFRO_ECHO, Fill.WHIP, Fill.ECHO_THROW, Fill.ROLL, Fill.CROWD, Fill.RISER_SWELL, Fill.MUFFLE, Fill.WOLF,
            Fill.WHOOSH, Fill.SPINBACK,
        ),
        Genres.POP to listOf(
            Fill.ROLL, Fill.SHOUT, Fill.ECHO_THROW, Fill.SLIDE, Fill.MUFFLE, Fill.CROWD, Fill.RISER_SWELL, Fill.CLOWN, Fill.WHOOSH, Fill.CRASH,
            Fill.KACHING, Fill.GATE,
        ),
        Genres.CHILL to listOf(Fill.ECHO_THROW),
        Genres.ROCK to listOf(Fill.ECHO_THROW, Fill.CRASH, Fill.BRAKE),
    )

    /** Genres where a fill every other phrase would be too busy: every fourth instead. */
    private val SPARSE = setOf(Genres.CHILL, Genres.ROCK)

    /** Phrase fills per track at most. */
    private const val MAX_FILLS = 6

    /** A drop's bass boost, dB. */
    private const val BOOST_DB = 5f

    /** Below this tempo a song's rolls and word loops count in half-beats. */
    private const val SLOW_ROLL_BPM = 95.0

    /** A slow song's beat is so long that a roll counted in it drags; half-beats make 70 BPM roll like 140. */
    private fun rollBeat(t: TrackInfo) = if (t.bpm < SLOW_ROLL_BPM) t.beatSec / 2 else t.beatSec

    /** Lyrics without word timing give each word about this long, so a slow song's limit must let it through. */
    private const val ESTIMATED_WORD_SEC = 0.55

    /** A recorded take for the phrase ending at [pe]: the beat count, so takes rotate through a set. */
    private fun take(pe: Double, beat: Double) = Math.round(pe / beat).toFloat()

    /** Room for the slide whistle's climb (its take is 1.2 s) ending on the one. */
    private const val SLIDE_SEC = 1.3

    /** How far a drop's roll climbs, semitones (a fifth). */
    private const val RISE_SEMIS = 7f

    fun plan(
        t: TrackInfo,
        entryBar: Int,
        startSpeed: Double,
        masterBpm: Double,
        allowReplay: Boolean = true,
        mode: MixMode = MixMode.SMOOTH,
        /** The track's timed words, for word loops into drops; null plays the plain rolls. */
        lyrics: TimedLyrics? = null,
        /** Trickster: whether this song gets a roll build into its drop (the set alternates). */
        showpiece: Boolean = true,
        /** Whether this song may have a one-beat cut (never two songs running). */
        allowCut: Boolean = false,
    ): Performance {
        val trickster = mode == MixMode.TRICKSTER
        val bar = t.barSec
        val beat = t.beatSec
        val target = TransitionPlanner.speedFor(masterBpm, t.bpm).coerceIn(1 - MAX_STRETCH, 1 + MAX_STRETCH)
        val events = mutableListOf<FxEvent>()
        val tricks = mutableListOf<Trick>()
        val speedRamps = mutableListOf(Ramp(t.barTime(entryBar), t.barTime(entryBar + 8), startSpeed.toFloat(), target.toFloat()))
        if (kotlin.math.abs(target - startSpeed) > 0.003) {
            tricks += Trick("Glide to set tempo", t.barTime(entryBar), t.barTime(entryBar + 8))
        }

        // Tempo push across the first full main section after the glide.
        val pushStart = (max(entryBar + 8, t.introEndBar)..t.outroStartBar - 32)
            .firstOrNull { t.isPhraseStart(it) && t.energyIn(it, it + 8) >= LOUD }
        val pushed = min(target * (1 + push(mode)), 1 + MAX_STRETCH)
        // A track already stretched as far as it goes has no room left to push.
        if (pushStart != null && pushed / target - 1 >= 0.005) {
            speedRamps += Ramp(t.barTime(pushStart), t.barTime(pushStart + 32), target.toFloat(), pushed.toFloat())
            tricks += Trick("Tempo push +${"%.1f".format((pushed / target - 1) * 100)}%", t.barTime(pushStart), t.barTime(pushStart + 32))
        }

        // Smooth mode: glide and tempo push, and one gentle swell into the song's main drop.
        // Nothing that interrupts the track: no rolls, gaps or bass kills.
        if (!trickster) {
            val swell = smoothSwell(t, entryBar)
            swell?.let { (events1, trick) ->
                events += events1
                tricks += trick
            }
            // One flourish a song: a duck only where there was no swell.
            if (allowCut && swell == null) OneBeatCut.plan(t, entryBar, mode)?.let { events += it.event; tricks += it.trick }
            return Performance(events, Lane(speedRamps, startSpeed.toFloat()), null, tricks, target)
        }

        // The song's one real drop: quiet run-up, then the energy lands on a phrase start, with a
        // siren or riser over the build and a horn and impact on the drop. Never in the intro or the
        // song's first 16 bars; a song without a clear drop gets none. The roll build into it only on [showpiece]
        // songs (every other one), so it stays a treat, not a habit.
        // (The beat coming in after the intro is the song starting, not a drop.)
        val drops = (maxOf(entryBar + 16, t.introEndBar + 1) until t.outroStartBar)
            .filter { t.isPhraseStart(it) && t.energyIn(it - 4, it) < 0.65 && t.energyIn(it, it + 4) >= 0.85 }
            .take(1)
        val dressTurn = Math.floorMod(t.uri.hashCode(), 3)
        for ((n, d) in drops.withIndex()) {
            val dSec = t.barTime(d)
            // How the drop is set up, in turn: half a beat of nothing; the bass taken out for the
            // last bar to slam back; or the tape winding down over the last two beats.
            val word = lyrics?.let { wordBeforeDrop(t, it, dSec) }
            // (A word loop keeps its whole tightening: no tape stop cutting it short.)
            val setup = Math.floorMod(dressTurn + n, 3).let { if (word != null && it == 2) 1 else it }
            val slip = if (showpiece) null else slipReverse(t, d)
            val tapeStop = setup == 2
            val rollBeat = rollBeat(t)
            val rollBar = bar * rollBeat / beat
            val rollSize = (rollBeat / beat).toFloat()
            val rollEnd = if (tapeStop) dSec - 2 * rollBeat else dSec
            // The last word sung before the drop, looped and tightening into it; else a roll that
            // tightens and rises in pitch as it goes, the way festival builds climb.
            val build = if (!showpiece) {
                emptyList()
            } else if (word != null) {
                val loops = wordLoop(t, word, dSec).filter { it.start < rollEnd }.map { if (it.end > rollEnd) FxEvent(it.type, it.start, rollEnd, it.from, it.to, it.p1, it.p2) else it }
                // From stems, the loop takes just the sung word: a clean a cappella stutter into the drop.
                loops + FxEvent(FxType.STEM_ACAPELLA, loops.first().start, rollEnd)
            } else {
                listOf(
                    FxEvent(FxType.LOOP_ROLL, dSec - 2 * rollBar, dSec - rollBar, 0f, 0.5f, p1 = rollSize, p2 = RISE_SEMIS),
                    FxEvent(FxType.LOOP_ROLL, dSec - rollBar, dSec - rollBar / 2, 0.5f, 0.75f, p1 = 0.5f * rollSize, p2 = RISE_SEMIS),
                    FxEvent(FxType.LOOP_ROLL, dSec - rollBar / 2, minOf(rollEnd, dSec - rollBar / 4), 0.75f, 0.875f, p1 = 0.25f * rollSize, p2 = RISE_SEMIS),
                    FxEvent(FxType.LOOP_ROLL, dSec - rollBar / 4, dSec, 0.875f, 1f, p1 = 0.125f * rollSize, p2 = RISE_SEMIS),
                ).filter { it.start < rollEnd }
            }
            events += build
            if (build.isNotEmpty()) events += FxEvent(FxType.HIGH_PASS, dSec - 2 * rollBar, dSec, 0f, 0.55f)
            // Build as long as the quiet run-up, landing with a hit sized to the drop.
            // (Not over a slip reverse, which has to be heard.)
            if (slip == null) events += SfxDressing.build(t, d, SfxDressing.buildBars(t, d), dressTurn + n)
            events += SfxDressing.hit(t, d, dressTurn + n)
            val setupEvent = slip ?: when (setup) {
                0 -> FxEvent(FxType.MUTE, dSec - rollBeat / 2, dSec)
                1 -> FxEvent(FxType.BASS_KILL, dSec - rollBar, dSec)
                else -> FxEvent(FxType.BRAKE, dSec - 2 * rollBeat, dSec)
            }
            events += setupEvent
            // The first drop gets a bass boost to ride on for a phrase, easing back.
            if (n == 0) {
                events += FxEvent(FxType.BASS_BOOST, dSec, dSec + 8 * bar, 1f, 0.3f, p1 = BOOST_DB)
                tricks += Trick("Bass boost", dSec, dSec + 8 * bar)
            }
            val into = when {
                build.isEmpty() -> null
                word != null -> "Word loop “${word.text}”"
                else -> "Rising roll"
            }
            val how = if (slip != null) "Slip reverse" else when (setup) {
                0 -> "gap"
                1 -> "bass kill"
                else -> "tape stop"
            }
            tricks += Trick(listOfNotNull(into, how, "drop").joinToString(" · "), (build + setupEvent).minOf { it.start }, dSec + beat)
        }

        val cut = if (allowCut) OneBeatCut.plan(t, entryBar, mode, taken = drops.flatMap { it - 2..it + 1 }) else null
        cut?.let { events += it.event; tricks += it.trick }
        val cutBars = cut?.let { listOf(it.bar - 1, it.bar) }.orEmpty()

        // Hook replay: needs room after it, and must not collide with a roll build. Jumping back
        // mid-lyric sounds like a skip, so only where the hook is a sung chorus.
        val h = t.hookBar
        val hookReplay = if (
            allowReplay && t.vocalIn(h, h + 8) >= 0.5 &&
            h >= entryBar && h + 8 + 24 <= t.outroStartBar &&
            t.energyIn(h, h + 8) >= 0.8 && drops.none { it in h + 7..h + 10 } && cutBars.none { it in h + 7..h + 10 }
        ) {
            val jump = t.barTime(h + 8)
            events += FxEvent(FxType.ECHO, jump - beat, jump, 0.7f, 0.7f, p1 = 0.5f, p2 = 0.45f)
            tricks += Trick("Hook replay", jump - bar, jump + bar)
            Replay(atBar = h + 8, toBar = h)
        } else {
            null
        }

        // Rewind: spin the first big drop back and drop it again (its hit fires again too).
        val indian = SfxDressing.regional(t)
        val rewindable = indian || t.genreFamily in REWIND_FAMILIES
        val rewindBar = if (hookReplay == null && allowReplay && rewindable) {
            drops.firstOrNull { d -> d + 8 + 24 <= t.outroStartBar && t.energyIn(d, d + 8) >= 0.8 && (drops + cutBars).none { it in d + 7..d + 10 } }
        } else {
            null
        }
        val replay = hookReplay ?: rewindBar?.let { d ->
            val jump = t.barTime(d + 8)
            events += FxEvent(FxType.BACKSPIN, jump - 2 * beat, jump, p1 = 3f)
            tricks += Trick("Rewind", jump - 2 * beat, jump + beat)
            Replay(atBar = d + 8, toBar = d, cut = true)
        }

        // Key lift: the last sung chorus steps up a semitone, the way songs lift for their final
        // chorus, with a crash on its downbeat. The engine shifts the key there.
        val liftBar = (t.outroStartBar - 16 downTo entryBar + 32).firstOrNull { j ->
            t.isPhraseStart(j) && t.energyIn(j, j + 8) >= LOUD && t.vocalIn(j, j + 8) >= 0.5 &&
                drops.none { j in it - 2..it + 8 } && (hookReplay == null || j !in h..h + 10)
        }
        val keyLiftSec = liftBar?.let { j ->
            val s = t.barTime(j)
            events += FxEvent(FxType.CRASH, s, s + 2 * bar, 0.6f, 0.6f)
            tricks += Trick("Key lift +1", s, s + bar)
            s
        }

        // A trick at the end of every other phrase (every fourth for sparse styles): about one every
        // 30 seconds, rotating through the style's tricks. Over singing only one that sits on top of
        // the voice (an effect, a drum, an echo) rather than one that takes over the track; and a
        // trick that bends the track gets a hit stacked on its downbeat every other time, so it lands.
        val busy = drops.flatMap { it - 2..it + 1 } + cutBars +
            (if (hookReplay != null) listOf(h, h + 8, h + 9) else emptyList()) +
            (rewindBar?.let { listOf(it + 8, it + 9) } ?: emptyList()) +
            (liftBar?.let { listOf(it, it + 1) } ?: emptyList())
        val flavour = SfxDressing.flavour(t)
        val genreFills = FILLS[t.genreFamily] ?: FILLS.getValue(Genres.POP)
        val fills = when (flavour) {
            SfxDressing.Flavour.SOUTH_INDIAN -> SOUTH_FILLS
            SfxDressing.Flavour.NORTH_INDIAN -> NORTH_FILLS
            SfxDressing.Flavour.INDIAN -> INDIAN_FILLS
            SfxDressing.Flavour.LATIN -> regionalFills(LATIN_SOUNDS, genreFills)
            SfxDressing.Flavour.ARABIC -> regionalFills(ARABIC_SOUNDS, genreFills)
            null -> genreFills
        }
        val sparse = flavour == null && t.genreFamily in SPARSE
        var turn = Math.floorMod(t.uri.hashCode(), fills.size)
        var phrase = 0
        var placed = 0
        var bends = 0
        for (j in entryBar + 16 until t.outroStartBar - 8) {
            if (!t.isPhraseStart(j) || j in busy) continue
            if (phrase++ % (if (sparse) 4 else 2) != 1 || placed >= MAX_FILLS) continue
            val sung = t.vocalIn(j - 1, j) >= 0.5
            val skip = if (sung) (0 until fills.size).firstOrNull { fills[(turn + it) % fills.size].voiceSafe } ?: continue else 0
            var fill = fills[(turn + skip) % fills.size]
            turn += skip + 1
            placed++
            val pe = t.barTime(j)
            // Half-time rides the speed lane: only where the tempo isn't gliding or pushing.
            if (fill == Fill.HALF_TIME) {
                val from = pe - bar
                val steady = speedRamps.none { r -> r.from != r.to && r.end > from - bar && r.start < pe + bar }
                if (steady) {
                    val s = Lane(speedRamps.toList(), startSpeed.toFloat()).at(from)
                    speedRamps += Ramp(from, from + 0.01, s, s / 2)
                    speedRamps += Ramp(pe, pe + 0.01, s / 2, s)
                } else {
                    fill = Fill.ECHO_THROW
                }
            }
            events += fillEvents(t, fill, pe, bar, beat, SfxDressing.level(t, j, peak = 0.9f))
            var label = fill.label
            if (!fill.voiceSafe && bends++ % 2 == 1) {
                events += SfxDressing.hit(t, j, placed)
                label += " + hit"
            }
            val (from, to) = when (fill) {
                Fill.HORN, Fill.CRASH, Fill.REED, Fill.MIZMAR -> pe to pe + bar
                Fill.GUNSHOT, Fill.WHIP, Fill.CLOWN -> pe to pe + 2 * beat
                Fill.BURST -> pe - 2 * beat to pe
                Fill.RELOAD -> pe - beat to pe
                Fill.SHOUT -> pe - 2 * bar to pe
                Fill.SLIDE -> pe - SLIDE_SEC to pe
                Fill.CROWD, Fill.FIREWORK, Fill.KACHING, Fill.WOLF -> pe to pe + bar
                Fill.CHENDA, Fill.URUMI -> pe - bar to pe + 3 * beat
                Fill.WHOOSH -> pe - 2 * beat to pe
                Fill.LASER, Fill.RISER_SWELL -> pe - 2 * bar to pe
                Fill.ROLL -> pe - bar * rollBeat(t) / beat to pe
                Fill.DAPPU, Fill.MARFA, Fill.DHOL, Fill.TIMBALES, Fill.DARBUKA, Fill.CLAPS, Fill.WHISTLE -> pe - bar to pe + 3 * beat
                else -> pe - bar to pe
            }
            tricks += Trick(label, from, to)
        }
        return Performance(events, Lane(speedRamps, startSpeed.toFloat()), replay, tricks.sortedBy { it.startSec }, target, keyLiftSec)
    }

    /**
     * Smooth's one flourish per song: two bars swelling into its main drop, either a soft riser
     * with a little reverb or the filter opening onto the drop, never over singing. The playbook's
     * effect combos, kept to what doesn't break a smooth set's flow.
     */
    private fun smoothSwell(t: TrackInfo, entryBar: Int): Pair<List<FxEvent>, Trick>? {
        // After the intro (which plays during the mix in) has had its 8 bars of main section.
        val d = (maxOf(entryBar + 16, t.introEndBar + 8) until t.outroStartBar - 8)
            .firstOrNull { t.isPhraseStart(it) && t.energyIn(it - 4, it) < 0.65 && t.energyIn(it, it + 4) >= 0.85 && t.vocalIn(it - 2, it) < SWELL_VOICE }
            ?: return null
        val dSec = t.barTime(d)
        val from = dSec - 2 * t.barSec
        val level = SfxDressing.level(t, d, peak = 0.6f)
        return if (Math.floorMod(t.uri.hashCode(), 2) == 0) {
            listOf(
                FxEvent(FxType.RISER, from, dSec, level * 0.3f, level * 0.7f),
                FxEvent(FxType.REVERB, dSec - t.barSec, dSec, 0f, 0.35f, p1 = 2.0f),
            ) to Trick("Riser swell", from, dSec)
        } else {
            listOf(
                FxEvent(FxType.HIGH_PASS, from, dSec, 0f, 0.35f),
                FxEvent(FxType.REVERB, dSec - t.barSec, dSec, 0f, 0.4f, p1 = 2.0f),
            ) to Trick("Filter swell", from, dSec)
        }
    }

    /**
     * The four beats before the drop at bar [d] played backwards, let go just ahead of it: late
     * would cut off its first hit. Null on half the songs, so it stays a treat, and wherever it
     * could go wrong: singing in the two bars it touches (backwards it's gibberish), or a beat
     * grid that isn't sure where the drop is.
     */
    private fun slipReverse(t: TrackInfo, d: Int): FxEvent? {
        val dSec = t.barTime(d)
        if (Math.floorMod(t.uri.hashCode(), 2) != 0 || t.vocalIn(d - 2, d) >= SWELL_VOICE) return null
        if (t.tempoUnsure || !t.steadyIn(dSec - 2 * t.barSec, dSec + t.barSec) || t.beatSec > SLIP_MAX_BEAT_SEC) return null
        return FxEvent(FxType.SLIP_REVERSE, dSec - 4 * t.beatSec, dSec - SLIP_EARLY_SEC)
    }

    /** How long before the drop a slip reverse is over. */
    private const val SLIP_EARLY_SEC = 0.010

    /** Four beats longer than this don't fit in the audio an [com.autodj.dj.fx.FxChain] remembers. */
    private const val SLIP_MAX_BEAT_SEC = 1.0

    /** Singing over the run-up that leaves Smooth's swell and Trickster's slip reverse out. */
    private const val SWELL_VOICE = 0.45

    /**
     * The word to loop into the drop at [dSec]: sung in the two bars before it, at least a beat
     * and a half ahead, opening its line (where lyric timing is reliable) and no longer than a
     * beat. A word that opens its line wins, then the song's hook word, then the latest. Null if there's none.
     */
    private fun wordBeforeDrop(t: TrackInfo, l: TimedLyrics, dSec: Double): LyricWord? {
        val beat = t.beatSec
        val rollBeat = rollBeat(t)
        val fits = l.words.withIndex().filter { (i, w) ->
            w.startSec >= dSec - 2 * t.barSec * rollBeat / beat && w.startSec <= dSec - 1.5 * beat &&
                w.endSec - w.startSec <= maxOf(rollBeat * 1.05, minOf(beat * 1.05, ESTIMATED_WORD_SEC)) && WordKey.linkable(w.key) &&
                (w.lineStart || l.words.getOrNull(i - 1)?.let { p -> p.line == w.line && p.lineStart } == true)
        }.map { it.value }
        // A line's first word is timed by the lyrics themselves; later ones are estimates.
        return fits.maxWithOrNull(compareBy<LyricWord>({ it.lineStart }, { (l.counts[it.key] ?: 0) >= 3 }, { it.startSec }))
    }

    /**
     * The word repeating into the drop: a loop the length of the word (a quarter, half or whole
     * beat) from the quarter beat it starts on, then tightening over the last two beats to a
     * half, a quarter and an eighth of a beat ("Kissik, Kissik, Kiss-Kiss, Ki-Ki-Ki").
     * The loops share one capture, so every repeat is the start of the same word.
     */
    private fun wordLoop(t: TrackInfo, w: LyricWord, dSec: Double): List<FxEvent> {
        val beat = t.beatSec
        val rollBeat = rollBeat(t)
        val rollSize = rollBeat / beat
        val quarter = rollBeat / 4
        val start = t.downbeatSec + floor((w.startSec - t.downbeatSec) / quarter) * quarter
        val len = min(rollSize, WordPlay.loopBeats(w.endSec - start, beat))
        // The last two beats tighten; before them the word plays at its own length.
        val tiers = listOf(dSec - 2 * rollBeat to 0.5 * rollSize, dSec - rollBeat to 0.25 * rollSize, dSec - rollBeat / 2 to 0.125 * rollSize)
            .filter { (_, l) -> l < len }
        val out = mutableListOf<FxEvent>()
        var from = start
        var l = len
        for ((at, tighter) in tiers) {
            if (at > from) {
                out += FxEvent(FxType.LOOP_ROLL, from, at, p1 = l.toFloat())
                from = at
            }
            l = tighter
        }
        out += FxEvent(FxType.LOOP_ROLL, from, dSec, p1 = l.toFloat())
        return out
    }

    /**
     * The automation for one fill ending at the phrase boundary [pe] (horn, crash and shots
     * start on it). [level] is the sound-effect level that fits the music there.
     */
    private fun fillEvents(t: TrackInfo, fill: Fill, pe: Double, bar: Double, beat: Double, level: Float): List<FxEvent> = when (fill) {
        // The drum fills into the phrase and punctuates its first beats.
        Fill.DAPPU -> listOf(FxEvent(FxType.DAPPU, pe - bar, pe + bar, level * 0.75f, level, p1 = Drum.FILL_AND_HIT))
        Fill.MARFA -> listOf(FxEvent(FxType.MARFA, pe - bar, pe + bar, level * 0.75f, level, p1 = Drum.FILL_AND_HIT))
        Fill.DHOL -> listOf(FxEvent(FxType.DHOL, pe - bar, pe + bar, level * 0.75f, level, p1 = Drum.FILL_AND_HIT))
        Fill.THAVIL -> listOf(FxEvent(FxType.THAVIL, pe - bar, pe, level * 0.6f, level * 0.9f, p1 = Drum.FILL))
        // A short reed flourish welcoming the new phrase, in the track's key.
        Fill.REED -> listOf(SfxDressing.reed(t, pe, pe + bar, level * 0.8f))
        Fill.SIREN -> listOf(FxEvent(FxType.SIREN, pe - bar, pe, level * 0.5f, level * 0.85f, p1 = 4f))
        // Catch half a beat, then slow one-beat baby-scratch strokes over the live beat.
        Fill.SCRATCH -> listOf(FxEvent(FxType.SCRATCH, pe - bar, pe, p1 = 0.5f, p2 = 1f))
        Fill.ROLL -> {
            val rollBar = bar * rollBeat(t) / beat
            val rollSize = (rollBeat(t) / beat).toFloat()
            listOf(
                FxEvent(FxType.LOOP_ROLL, pe - rollBar, pe - rollBar / 2, p1 = rollSize),
                FxEvent(FxType.LOOP_ROLL, pe - rollBar / 2, pe - rollBar / 4, p1 = 0.5f * rollSize),
                FxEvent(FxType.LOOP_ROLL, pe - rollBar / 4, pe, p1 = 0.25f * rollSize),
            )
        }
        // Send the last beat into a 3/4-beat echo that rings over into the next phrase.
        Fill.ECHO_THROW -> listOf(FxEvent(FxType.ECHO, pe - beat, pe, 1f, 1f, p1 = 0.75f, p2 = 0.5f))
        Fill.GATE -> listOf(FxEvent(FxType.GATE, pe - bar, pe, 1f, 1f, p1 = 0.25f))
        Fill.LASER -> listOf(FxEvent(FxType.LASER, pe - 2 * bar, pe, level * 0.6f, level, p1 = 0.5f))
        Fill.BRAKE -> listOf(FxEvent(FxType.BRAKE, pe - 2 * beat, pe))
        Fill.SPINBACK -> listOf(FxEvent(FxType.BACKSPIN, pe - 2 * beat, pe, p1 = 3f))
        Fill.HORN -> listOf(FxEvent(FxType.HORN, pe, pe + bar, level, level))
        Fill.WHOOSH -> listOf(FxEvent(FxType.WHOOSH, pe - 2 * beat, pe + beat, level * 0.8f, level * 0.8f))
        Fill.GUNSHOT -> listOf(FxEvent(FxType.GUNSHOT, pe, pe + 2 * beat, level * 0.8f, level * 0.8f, p1 = 1f))
        Fill.CRASH -> listOf(FxEvent(FxType.CRASH, pe, pe + 2 * bar, level * 0.7f, level * 0.7f))
        Fill.MID_KILL -> listOf(FxEvent(FxType.MID_CUT, pe - bar, pe))
        Fill.MUFFLE -> listOf(FxEvent(FxType.TREBLE_CUT, pe - bar, pe, 0.4f, 1f))
        // Played through the speed lane, not the effects.
        Fill.HALF_TIME -> emptyList()
        // Rolls into the phrase and its accents on the downbeat, like the Indian drums.
        Fill.TIMBALES -> listOf(FxEvent(FxType.TIMBALES, pe - bar, pe + bar, level * 0.75f, level, p1 = Drum.FILL_AND_HIT))
        Fill.DARBUKA -> listOf(FxEvent(FxType.DARBUKA, pe - bar, pe + bar, level * 0.75f, level, p1 = Drum.FILL_AND_HIT))
        Fill.CLAPS -> listOf(FxEvent(FxType.CLAPS, pe - bar, pe + bar, level * 0.6f, level * 0.9f, p1 = Drum.FILL_AND_HIT))
        Fill.WHISTLE -> listOf(FxEvent(FxType.WHISTLE, pe - bar, pe + bar, level * 0.6f, level * 0.8f, p1 = Drum.FILL_AND_HIT))
        // Grooves that come in for the phrase's last bar.
        Fill.COWBELL -> listOf(FxEvent(FxType.COWBELL, pe - bar, pe, level * 0.6f, level * 0.8f, p1 = Drum.FILL))
        Fill.GUIRA -> listOf(FxEvent(FxType.GUIRA, pe - bar, pe, level * 0.6f, level * 0.8f, p1 = Drum.FILL))
        Fill.SHAKER -> listOf(FxEvent(FxType.SHAKER, pe - bar, pe, level * 0.6f, level * 0.8f, p1 = Drum.FILL))
        Fill.MIZMAR -> listOf(SfxDressing.mizmar(t, pe, pe + bar, level * 0.8f))
        Fill.BURST -> listOf(FxEvent(FxType.GUNSHOT, pe - 2 * beat, pe, level * 0.6f, level * 0.8f, p1 = 0.25f))
        Fill.RELOAD -> listOf(
            FxEvent(FxType.RELOAD, pe - beat, pe - beat + 0.5, level * 0.8f, level * 0.8f),
            FxEvent(FxType.GUNSHOT, pe, pe + beat, level * 0.8f, level * 0.8f, p1 = 1f),
        )
        Fill.FIREWORK -> listOf(FxEvent(FxType.FIREWORK, pe, pe + 2.5, level * 0.85f, level * 0.85f))
        Fill.WHIP -> listOf(FxEvent(FxType.WHIP, pe, pe + 0.4, level * 0.8f, level * 0.8f))
        Fill.CHENDA -> listOf(FxEvent(FxType.CHENDA, pe - bar, pe + bar, level * 0.6f, level * 0.9f, p1 = Drum.FILL_AND_HIT))
        Fill.URUMI -> listOf(FxEvent(FxType.URUMI, pe - bar, pe + bar, level * 0.6f, level * 0.9f, p1 = Drum.FILL_AND_HIT))
        // Recorded takes: p1 picks one (it rotates with the phrase), p2 = 1 ends the take on the one.
        Fill.CROWD -> listOf(FxEvent(FxType.CROWD, pe, pe + 3.6, level * 0.8f, level * 0.6f, p1 = take(pe, beat)))
        Fill.SHOUT -> listOf(FxEvent(FxType.SHOUT, pe - 2 * bar, pe, level, level, p1 = take(pe, beat), p2 = 1f))
        Fill.KACHING -> listOf(FxEvent(FxType.KACHING, pe, pe + 2.9, level * 0.9f, level * 0.9f))
        Fill.SLIDE -> listOf(FxEvent(FxType.SLIDE_WHISTLE, pe - SLIDE_SEC, pe, level * 0.8f, level * 0.8f, p1 = 0f, p2 = 1f))
        Fill.WOLF -> listOf(FxEvent(FxType.WOLF_WHISTLE, pe, pe + 2.5, level * 0.8f, level * 0.8f))
        Fill.CLOWN -> listOf(FxEvent(FxType.CLOWN_HORN, pe, pe + 1.2, level * 0.8f, level * 0.8f))
        Fill.RISER_SWELL -> listOf(
            FxEvent(FxType.RISER, pe - 2 * bar, pe, level * 0.4f, level * 0.9f),
            FxEvent(FxType.PHASER, pe - 2 * bar, pe, 0f, 0.7f, p1 = 0.3f),
            FxEvent(FxType.REVERB, pe - bar, pe, 0f, 0.6f, p1 = 2.5f),
        )
        Fill.CHAOS -> listOf(
            FxEvent(FxType.ECHO, pe - bar, pe, 0.6f, 1f, p1 = 0.75f, p2 = 0.6f),
            FxEvent(FxType.PHASER, pe - bar, pe, 0.4f, 0.9f, p1 = 0.5f),
            FxEvent(FxType.LOFI, pe - bar, pe, 0f, 0.8f, p1 = 6f, p2 = 8f),
        )
        Fill.SWIRL -> listOf(
            FxEvent(FxType.LOOP_ROLL, pe - bar, pe - bar / 2, p1 = 1f),
            FxEvent(FxType.LOOP_ROLL, pe - bar / 2, pe, p1 = 0.5f),
            FxEvent(FxType.HIGH_PASS, pe - bar, pe, 0f, 0.6f),
            FxEvent(FxType.REVERB, pe - bar, pe, 0f, 0.7f, p1 = 3f),
        )
        // The echo is fed while the track fades away under it; on the one the track is back in full.
        Fill.AFRO_ECHO -> listOf(
            FxEvent(FxType.ECHO, pe - bar, pe, 0.7f, 1f, p1 = 0.75f, p2 = 0.6f),
            FxEvent(FxType.MUTE, pe - bar, pe, 0f, 1f),
        )
    }
}
