# How FireTheDJ works

The technical tour: how a track is understood, how the next track and the transition are chosen, and the DSP behind every effect. Paths are under `app/src/main/java/com/autodj/`.

## The pipeline

| Stage | Where | What it does |
|---|---|---|
| Decode | `analysis/PcmDecoder.kt` | Any Android-playable file → mono PCM at ~11 kHz |
| Analyse | `analysis/BeatAnalyzer.kt` | Spectral-flux onsets → tempo (autocorrelation + comb search to 0.01 BPM), beat phase from the kick band, downbeat, 8-bar phrases, per-bar energy, intro / breakdowns / outro, plus rhythm and timbre features (kick pattern, off-beat hats, bass share, brightness, onset density, dynamics) |
| Genre | `analysis/GenreClassifier.kt`, `analysis/Genres.kt` | Fuzzy genre-family profiles over tempo + features, fused with the file's genre tag. Low confidence → *Unclassified*, which is never mixed |
| Artwork | `analysis/ArtworkRepository.kt` | Embedded cover → iTunes Search API by artist + title (artist must match) → the streaming service's picture → generated cover. Asked for at 1200 px. A cover saved smaller by an earlier version is replaced when its song comes up next, never the whole library at once |
| Order | `dj/SetPlanner.kt` | Within one crate: greedy + 2-opt over tempo distance, sub-genre, feature distance and energy jumps |
| Decide | `dj/MixRecipes.kt` (`DecisionEngine`) | Scores 9 transition recipes on genre, tempo match, B's intro, A's outro, and recent history (no repeats) |
| Plan | `dj/TransitionPlanner.kt` | Phrase-aligned exit and entry; A plays to its outro, or is cut at a breakdown if it would run past 5 min; builds both decks' FX automation |
| Effects | `dj/fx/FxChain.kt`, `dj/fx/FxPlan.kt`, `dj/FxProcessor.kt` | Sample-accurate DSP inside each deck's ExoPlayer pipeline (before the time-stretcher), driven by automation in track time |
| Play | `dj/MixEngine.kt`, `dj/Deck.kt` | Two decks; tempo change without pitch change; phase-lock loop that nudges B's speed |
| Background | `dj/MixService.kt`, `dj/EnginePlayer.kt` | Foreground MediaSession service; play/pause/stop only |

## Understanding the music

- **Key:** chromagram (130 Hz–2 kHz, per-frame normalised) matched to Krumhansl profiles, shown on the Camelot wheel. Confidence measures the margin over keys that would *clash*, since relative and neighbouring keys mix fine anyway.
- **Vocals:** per bar, how much of the energy sits in the 250 Hz–3.5 kHz voice band and how harmonic (peaky) that band is, relative to the rest of the track. A heuristic: lead synths can read as vocal.
- **Hook:** the loud 8-bar phrase whose chord/melody pattern repeats most often.
- **Drops:** phrase starts where energy jumps after a quieter run-up.

## Performing inside a track (`dj/Performer.kt`)

- **Set tempo arc:** after a mix, the track glides to the set's master tempo, which climbs 0.6 BPM per track through the first 70% of the set. Tracks no longer snap back to their own BPM.
- **Tempo push:** +2.5% (key-locked) across the first full main section, to lift energy.
- **Loop-roll build:** the 2 bars before a drop become a roll tightening 1 → ½ → ¼ → ⅛ beat under a rising high-pass, released on the drop.
- **Hook replay:** the same track is cued at the hook on the spare deck; on the jump bar the decks crossfade on the beat (with an echo across the cut), so the hook plays twice.
- **One-beat cut** (`dj/OneBeatCut.kt`): beat 4 of the bar before a big section goes silent, and the song is back 10 ms before beat 1, so the first hit is whole. Only on loud run-ups (last bar ≥ 0.70 of full energy; a quieter one already has its own gap), into a section ≥ 0.85, on a phrase start, with a steady beat grid. At most once a song, never two songs running, and never where another move is at work. Smooth ducks the beat by about 12 dB instead. Only the volume moves: the song runs on underneath, so nothing shifts and it always comes back.
- **Key matching:** for overlaps, the incoming track is pitched up to ±2 semitones (tempo unchanged) so the keys sit together on the Camelot wheel.

## Recipes

| Recipe | Used for | What happens |
|---|---|---|
| Bass-swap blend | House, techno, trance, pop | B fades in through a high-pass with its bass cut; bass lines swap mid-mix; A fades out (constant power) |
| Phaser blend | House, chill | Bass-swap blend with a 4-stage phaser and tremolo on A's way out |
| Flanger blend | Techno | Bass-swap blend with a flanger on A |
| Filter fade | Tempos too far apart | A sinks under a low-pass into reverb; B opens from a high-pass |
| Lo-fi fade | Chill, hip-hop | A bit-crushes and decimates into a low-pass while B comes in |
| Echo-out | DnB, pop, trance | A's last bar rolls 1 → ½ beat into a ¾-beat echo; A cuts on the one, B drops, echoes ring out |
| Gate build & drop | Trance, techno | 1/8 then 1/16 square gate with a rising high-pass, reverb wash, B drops |
| Backspin drop | Dubstep, DnB, hip-hop | A spins backwards to a stop; B drops straight into its first big section |
| Scratch cut | Hip-hop | A beat is caught and baby-scratched for the rest of the bar, then cut to B |
| Vocal swap | Beat-matched, keys fit, B has a sung phrase | A's vocal is cut (stereo centre above 180 Hz removed, bass kept) while B's vocal (centre only, 250 Hz–5 kHz) sings over A's beat for 8 bars; then the bass lines swap, B opens to full range and A fades. Trickster keeps it clean and shorter: B comes in unfiltered over A's beat for 4 bars, the bass lines swap, and A is gone 2 bars later |
| Vocal carry | Smooth only: beat-matched, keys fit, A is singing, B has a quiet wordless intro | A's vocal alone sings over B's bass-less intro for 8 bars; then B's bass and full song come in under it as the voice fades over 8 more |
| Vocal tease (`dj/VocalTease.kt`) | Tempos within 6% (Smooth 3%), keys fit, A has a sung line starting on the beat three bars before a phrase | The line loops alone twice (4 beats each), a third pass is halved to 2 beats, then A cuts and B comes in on the same instant, two beats before its kick |
| Double-Time Mix, Half-Time Mix (`dj/OctaveMix.kt`) | B at twice or half A's tempo (within 2% in Smooth, 4% in Trickster), keys fit, a big section of B to start on | B starts on A's phrase with its bass down, both at 71%; after 8 bars of the slower song the bass lines swap and A fades over 2 more |
| Double start | Opening a set: tempos within 4%, keys fit | 16 bars of A's beat alone (a stretch nobody sings on); B's voice alone over it for 16; then B's own beat and bass land under its voice and A fades over 8 |
| Loop & ramp | Cross-genre / tempo gaps up to ±45% | A's bar is looped while the deck speeds up (key-locked) to B's tempo over 4–8 bars, the loop halving 1 bar → ½ beat under a rising high-pass; B drops on the loop's downbeat |

Cross-genre sets move between neighbouring families (house ↔ techno ↔ trance, hip-hop ↔ drum &
bass at half/double time, hip-hop ↔ Latin, …), stay in a genre while it has good matches,
and favour cut-style transitions over long blends when the genre changes.

### What a vocal tease really plays

- **The voice** is A's separated vocal when stem separation is on and ready in time. Otherwise it is the middle of the stereo picture, 250 Hz–5 kHz: an approximation, with some of the band left in. TVs have no word timings, so they never tease.
- **The word** is named as shared only when the other song sings it on its pickup. Lyrics are timed by line; words inside a line are estimated, so only the first word of a line is used. With no shared word, Trickster may tease A's own line; Smooth doesn't.
- **B** has been running silently in step with A for up to 6 seconds, so its entry is a fader opening. Two beats before the loop halves its place is checked: more than 60 ms out, or not playing, and the tease is given up. The loop lets go on the beat and B comes in on its kick.
- **How often:** scored against the other moves, not forced; not again for 6 mixes, and never between two songs by the same artist.

Only one move owns a stretch of a song: a mix out first, then the drop's build, then a one-beat cut, then a hook replay, then the small phrase fills. The log line `vocal tease:` lists every condition with its value.

### What a double-time mix really plays

- **One beat, two speeds.** Every beat of the slow song meets every second beat of the fast one: phase lock compares a whole beat of the slower song. The pair is rarely an exact 2:1, so the outgoing song eases the last few percent beforehand with its key locked. The incoming song never leaves its own tempo.
- **Drum & bass measured at 84–92 BPM** counts as double that: its kick pattern often reads at half speed.
- **The start** is a phrase where B's energy jumps, not a detected kick drum. "Beat grids sure" is a yes or no from the tempo map; there is no finer confidence score.
- **One singer at a time:** each quarter of the overlap is checked in both songs.
- **How often:** not again for 6 mixes in Smooth, 3 in Trickster. A set that wants more energy favours double-time, one that wants less favours half-time.
- **Called off** a beat before the start if B isn't playing or is more than 40 ms out: A plays on and another mix is planned to the same song. If the beats stay more than 40 ms apart for 3 seconds later on, B fades back out over a bar with its bass still down. From two bars before the bass swap it is seen through.

The log line `double/half time:` lists its conditions for pairs at the right tempos.

## Effects (DSP)

- **Level matching:** each song's loud-section RMS is brought to a common level (−8 to +4 dB, soft-clipped) on the deck's output, so a mix never jumps in volume.
- **Crossfades:** linear, constant-power (sin/cos) and power (x²) gain laws.
- **EQ/filters:** RBJ biquads (low shelf for bass swaps, high-/low-pass) with exponential cutoff mapping.
- **Sync:** rate ratio r, phase error modulo the beat period, pitch shown as 12·log₂ r (key lock on).
- **Delay/reverb:** beat-synced echo (feedback g, repeats decay as g^k), and a Schroeder reverb (4 combs + 2 all-passes, comb g from RT60).
- **Modulation:** flanger (time-varying delay D(n)), 4-stage all-pass phaser, tremolo (amplitude modulation).
- **Rhythmic:** square-wave gate and loop roll from the playhead modulo the beat grid; scratch and backspin from captured audio.
- **Lo-fi:** bit-depth quantisation, sample-and-hold decimation, tanh waveshaping.

## Sources beyond local files

| Source | Where | How it plays |
|---|---|---|
| YouTube Music curated playlists | `remote/YtMusicBrowse.kt`, `ui/YtMusicScreen.kt` | Moods & genres browsed from YouTube Music's web API; "RDCLAK…" playlists read from the playlist page |
| YouTube / YouTube Music links | `remote/YouTubeMusic.kt`, `remote/YouTubeMedia.kt` | NewPipeExtractor resolves a playable AAC stream when a track is analysed or played; read in 1 MB ranges; never stored |
| Audius, Jamendo, Internet Archive, M3U | `remote/Providers.kt`, `remote/ArchiveProviders.kt` | Public APIs; stored copies only where the service allows downloads |

## Build me a set (`ui/SetMaker.kt`, `dj/SetBuilder.kt`; screens `ui/BuildSetScreen.kt`, `tv/TvBuildSet.kt`)

Pick genres, a length and languages. Songs come from the playlists YouTube Music's own editors keep, its song search, and your library. The music store's genre decides what a song is, each one is analysed, and the whole running order is chosen together: smooth tempo and key moves, a peak about every hour, the biggest songs last, no artist twice in a row. Too few that fit makes a shorter set, never a wrong song.

The phone and the TV show the same three screens (`ui/SetQuestions.kt`) and share the same logic, so the same answers build the same kind of set:

| | Phone | TV |
|---|---|---|
| Questions | Genres, length, languages, a screen each | The same |
| Genres and languages | One or several | The same |
| Only bangers | On the first screen | The same |
| Starting choices | No genre, Pre-party, any language | The same |
| Changing the choices afterwards | They are kept | The same |
| Getting about | Touch | Remote: a white ring, starting on the first answer |
| Size | As the phone's text setting | 12% larger, four genres to a row |

## Casting and the car

| Feature | Where | What it does |
|---|---|---|
| Lyric looks (Starlight, Constellation) | `ui/vis/LyricLooks.kt`, `ui/vis/LyricMotion.kt` | The song's timed words over its cover, drawn from the song's position: flown through one by one, or laid out as a star map. Songs without timed words show their title |
| Wireless display (Miracast, Smart View) | `cast/TvPresentation.kt` | The TV becomes a second screen showing the chosen visualizer in landscape; Android carries the audio |
| Chromecast / Google TV | `cast/CastControl.kt`, `cast/MixStreamer.kt`, `cast/CastStreamService.kt` | The app's own audio is captured, encoded to AAC and served on the Wi-Fi as a live stream the TV plays |
| TV receiver page | `receiver/index.html` | Optional custom Cast receiver: plays the stream and draws the visualizers from it (see [CASTING.md](CASTING.md)) |
| Android Auto | `dj/MixService.kt`, `dj/CrateLibrary.kt` | Media library with one playable item per genre crate; the engine holds audio focus for both decks (`dj/MixFocus.kt`) |

## Limits and roadmap

- Genre detection uses hand-tuned profiles, not a trained model. It separates the common
  electronic families and hip-hop well on clear-cut tracks; pop, rock and Latin mostly
  rely on tags. Next step: an on-device classifier (TFLite) trained on a licensed dataset.
- True stem separation (an on-device Spleeter/Demucs-class model) for clean acapellas and
  instrumentals; the current vocal tools are mid/side + EQ approximations, so centred drums bleed.
- Variable-tempo beat grids for live-drummed tracks.
- Native (Oboe) output for tighter start sync between decks.
