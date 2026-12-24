@file:Suppress("PackageDirectoryMismatch")

package androidx.media3.common.audio

interface AudioProcessor {
    class AudioFormat(@JvmField val sampleRate: Int, @JvmField val channelCount: Int, @JvmField val encoding: Int)
    class UnhandledAudioFormatException(f: AudioFormat) : Exception("unhandled format ${f.encoding}")
}
