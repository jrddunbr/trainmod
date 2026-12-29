package org.ja4.trainmod;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sound.sampled.AudioFormat;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

final class DieselEngineStreamTest {
    private static final AudioFormat STEREO = new AudioFormat(48000, 16, 2, true, false);

    @Test
    void playsStartupThenSwitchesFromTheIdleBoundaryThroughTheFullDeparture() {
        var requested = new AtomicBoolean();
        var stream = stream(requested);

        assertArrayEquals(stereo(1, 2, 3), samples(stream, 3));
        requested.set(true);
        assertArrayEquals(stereo(4, 5, 6, 7, 8), samples(stream, 5));
        assertArrayEquals(stereo(9, 3, 4, 5, 3), samples(stream, 5));
        assertArrayEquals(stereo(4, 5, 3, 4), samples(stream, 4));
    }

    @Test
    void boardingThenRollingDoesNotCutShortTheStartupOrReplayTheDeparture() {
        var requested = new AtomicBoolean(true);
        var stream = stream(requested);

        assertArrayEquals(stereo(1, 2, 6, 7, 8, 9, 3, 4, 5, 3), samples(stream, 10));
        requested.set(true);
        assertArrayEquals(stereo(4, 5, 6, 7, 8, 9, 3), samples(stream, 7));
    }

    @Test
    void aSecondDepartureWaitsForTheFirstTailAndTheIdleLoop() {
        var requested = new AtomicBoolean(true);
        var stream = stream(requested);

        assertArrayEquals(stereo(1, 2, 6), samples(stream, 3));
        requested.set(true);
        assertArrayEquals(stereo(7, 8, 9, 3, 4, 5, 6), samples(stream, 7));
    }

    @Test
    void aNearbyListenerStartsAtTheCurrentEnginePhaseAndGetsMonoAudio() {
        var format = new AudioFormat(100, 16, 2, true, false);
        var startup = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 6; i++) startup.putShort((short) (30 + i)).putShort((short) (10 + i));
        var idle = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 60).putShort((short) 40);
        var stream = new DieselEngineStream(format, startup.flip(), idle.flip(), pcm(6), true, 1, () -> false);

        assertArrayEquals(new short[]{25, 50, 50}, samples(stream, 3));
        org.junit.jupiter.api.Assertions.assertEquals(1, stream.getFormat().getChannels());

        var late = new DieselEngineStream(format, startup, idle, pcm(6), true, 100, () -> false);
        assertArrayEquals(new short[]{50, 50}, samples(late, 2));
    }

    private static DieselEngineStream stream(AtomicBoolean requested) {
        return new DieselEngineStream(STEREO, pcm(1, 2), pcm(3, 4, 5), pcm(6, 7, 8, 9),
            false, 0, () -> requested.getAndSet(false));
    }

    private static short[] samples(DieselEngineStream stream, int frames) {
        var buffer = stream.read(frames * stream.getFormat().getFrameSize()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer();
        var samples = new short[buffer.remaining()];
        buffer.get(samples);
        return samples;
    }

    private static ByteBuffer pcm(int... frames) {
        var buffer = ByteBuffer.allocate(frames.length * STEREO.getFrameSize()).order(ByteOrder.LITTLE_ENDIAN);
        for (short sample : stereo(frames)) buffer.putShort(sample);
        return buffer.flip();
    }

    private static short[] stereo(int... frames) {
        var samples = new short[frames.length * 2];
        for (int i = 0; i < frames.length; i++) {
            samples[i * 2] = (short) frames[i];
            samples[i * 2 + 1] = (short) -frames[i];
        }
        return samples;
    }
}
