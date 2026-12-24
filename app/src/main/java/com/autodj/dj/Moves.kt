package com.autodj.dj

/** One condition a move must meet, with the value it was judged on. */
class Gate(val name: String, val ok: Boolean, val detail: String) {
    override fun toString() = "${if (ok) "✓" else "✗"} $name: $detail"
}

/**
 * Whether the DJ may use its newer moves. Always on in a release: nothing in the app changes them.
 *
 * Only one move ever owns a stretch of a song. A mix out of the song comes first (its last 8 bars of
 * run-up are kept clear of tricks, so a vocal tease is never played over); then the song's drop, with
 * whichever one build it gets; then a one-beat cut; then a hook replay or rewind; then the phrase fills.
 */
object Moves {
    @Volatile
    var oneBeatCut = true

    @Volatile
    var vocalTease = true
}
