package org.ja4.trainmod;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class TractionMotorStreamTest {
    @Test
    void easesDownTheGainOnlyInTheHighSpeedRange() {
        assertEquals(0.0, TractionMotorStream.volumeEnvelope(0));
        assertEquals(0.5, TractionMotorStream.volumeEnvelope(0.035), 1e-9);
        assertEquals(1.0, TractionMotorStream.volumeEnvelope(0.4));
        assertEquals(1.0, TractionMotorStream.volumeEnvelope(0.65));
        assertEquals(0.85, TractionMotorStream.volumeEnvelope(0.825), 1e-9);
        assertEquals(0.70, TractionMotorStream.volumeEnvelope(1.0), 1e-9);
    }

    @Test
    void respondsToIntermediateSpeedsWithoutRestartingTheWaveform() {
        double[] speed = {0.4};
        var steady = new TractionMotorStream(() -> 0.4);
        var changing = new TractionMotorStream(() -> speed[0]);
        for (int i = 0; i < 8; i++) {
            assertEquals(steady.read(96000), changing.read(96000));
        }

        speed[0] = 0.41;
        var expected = steady.read(96000);
        var swept = changing.read(96000);
        assertEquals(4800, swept.remaining(), "The stream queues 50 ms of mono PCM at a time");
        assertTrue(Math.abs(expected.getShort(0) - swept.getShort(0)) < 8, "The speed update preserves the waveform at its boundary");
        assertTrue(expected.mismatch(swept) >= 0, "Two speeds between the same control notches produce different audio");

        speed[0] = 0;
        for (int i = 0; i < 24; i++) changing.read(96000);
        var stopped = changing.read(96000).asShortBuffer();
        while (stopped.hasRemaining()) assertEquals((short) 0, stopped.get());
    }
}
