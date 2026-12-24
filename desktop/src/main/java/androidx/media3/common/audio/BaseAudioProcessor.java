package androidx.media3.common.audio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** The slice of Media3's base class that FxProcessor is written against, with the same order of calls. In Java, as the real one is. */
public abstract class BaseAudioProcessor implements AudioProcessor {
    private static final ByteBuffer EMPTY = ByteBuffer.allocateDirect(0).order(ByteOrder.nativeOrder());
    private ByteBuffer buffer = EMPTY;
    private ByteBuffer output = EMPTY;

    public final AudioProcessor.AudioFormat configure(AudioProcessor.AudioFormat format) { return onConfigure(format); }

    public abstract void queueInput(ByteBuffer input);

    public ByteBuffer getOutput() {
        ByteBuffer made = output;
        output = EMPTY;
        return made;
    }

    public final void queueEndOfStream() { }

    public final void flush() { output = EMPTY; onFlush(); }

    public final void reset() { output = EMPTY; onReset(); }

    protected final ByteBuffer replaceOutputBuffer(int size) {
        if (buffer.capacity() < size) buffer = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
        else buffer.clear();
        output = buffer;
        return buffer;
    }

    protected AudioProcessor.AudioFormat onConfigure(AudioProcessor.AudioFormat format) { return format; }

    protected void onFlush() { }

    protected void onReset() { }
}
