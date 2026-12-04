package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.DoubleSupplier;
import java.util.zip.GZIPInputStream;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

final class TractionMotorStream implements AudioStream {
    private static final int SAMPLE_RATE = 48000;
    private static final int BUFFER_FRAMES = SAMPLE_RATE / 20;
    private static final int CONTROL_FRAMES = 32;
    private static final double SPEED_RESPONSE_SECONDS = 0.075;
    private static final double HIGH_SPEED_FADE_START = 0.65;
    private static final double FULL_SPEED_GAIN = 0.70;
    private static final double RADIANS_PER_HZ = Math.TAU / SAMPLE_RATE;
    private static final AudioFormat FORMAT = new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
    private static final @Nullable Preset PRESET = loadPreset();

    private final DoubleSupplier targetSpeed;
    private final Preset preset = Objects.requireNonNull(PRESET);
    private final ByteBuffer buffer = ByteBuffer.allocateDirect(BUFFER_FRAMES * Short.BYTES).order(ByteOrder.LITTLE_ENDIAN);
    private final float[] mix = new float[CONTROL_FRAMES];
    private final double[] phases = new double[preset.oscillators.length];
    private double speed;

    TractionMotorStream(DoubleSupplier targetSpeed) {
        this.targetSpeed = targetSpeed;
        for (int i = 0; i < phases.length; i++) phases[i] = preset.oscillators[i].phase;
    }

    static boolean available() { return PRESET != null; }

    @Override
    public AudioFormat getFormat() { return FORMAT; }

    @Override
    public ByteBuffer read(int expectedSize) {
        // Minecraft normally queues four one-second buffers. Short buffers keep pitch changes close to the train's motion.
        int frames = Math.min(BUFFER_FRAMES, expectedSize / Short.BYTES);
        double target = targetSpeed.getAsDouble();
        buffer.clear();
        for (int remaining = frames; remaining > 0; remaining -= CONTROL_FRAMES) {
            render(Math.min(CONTROL_FRAMES, remaining), target);
        }
        return buffer.flip();
    }

    private void render(int frames, double target) {
        double nextSpeed = target + (speed - target) * Math.exp(-frames / (SAMPLE_RATE * SPEED_RESPONSE_SECONDS));
        // Stay within the moving portion of the audioproc fit. Fade the motor itself in and out near zero speed.
        float from = (float) (0.08 + 0.77 * speed);
        float to = (float) (0.08 + 0.77 * nextSpeed);
        Arrays.fill(mix, 0, frames, 0);
        for (int i = 0; i < phases.length; i++) mixOscillator(i, frames, from, to);
        double envelope = volumeEnvelope(speed);
        double envelopeStep = (volumeEnvelope(nextSpeed) - envelope) / frames;
        for (int frame = 0; frame < frames; frame++) {
            envelope += envelopeStep;
            long pcm = Math.round(mix[frame] * preset.gain * envelope * Short.MAX_VALUE);
            buffer.putShort((short) Math.clamp(pcm, Short.MIN_VALUE, Short.MAX_VALUE));
        }
        speed = nextSpeed;
    }

    static double volumeEnvelope(double speed) {
        double fade = Math.clamp((speed - HIGH_SPEED_FADE_START) / (1 - HIGH_SPEED_FADE_START), 0, 1);
        double easedFade = fade * fade * (3 - 2 * fade);
        return Math.min(1, speed / 0.07) * Mth.lerp(easedFade, 1, FULL_SPEED_GAIN);
    }

    private void mixOscillator(int index, int frames, float from, float to) {
        Oscillator oscillator = preset.oscillators[index];
        float gain = oscillator.amplitude.at(from);
        float endGain = oscillator.amplitude.at(to);
        double increment = oscillator.frequency.at(from) * RADIANS_PER_HZ;
        double incrementStep = (oscillator.frequency.at(to) * RADIANS_PER_HZ - increment) / frames;
        double phase = phases[index];
        if (gain == 0 && endGain == 0) {
            phases[index] = (phase + frames * (increment + (frames + 1) * incrementStep / 2)) % Math.TAU;
            return;
        }
        float gainStep = (endGain - gain) / frames;
        float offset = oscillator.phaseOffset.at(from);
        float offsetStep = (oscillator.phaseOffset.at(to) - offset) / frames;
        for (int frame = 0; frame < frames; frame++) {
            gain += gainStep;
            offset += offsetStep;
            increment += incrementStep;
            phase += increment;
            mix[frame] += gain * Mth.sin((float) (phase + offset));
        }
        phases[index] = phase % Math.TAU;
    }

    @Override
    public void close() {}

    private record Preset(float gain, Oscillator[] oscillators) {}
    private record Oscillator(float phase, Curve frequency, Curve amplitude, Curve phaseOffset) {}

    private record Curve(float[] speeds, float[] values) {
        float at(float speed) {
            int index = Arrays.binarySearch(speeds, speed);
            if (index >= 0) return values[index];
            int next = -index - 1;
            if (next == 0 || next == speeds.length) return values[Math.clamp(next, 0, speeds.length - 1)];
            float fraction = (speed - speeds[next - 1]) / (speeds[next] - speeds[next - 1]);
            return Mth.lerp(fraction, values[next - 1], values[next]);
        }

        static Curve read(DataInputStream input) throws IOException {
            int size = input.readUnsignedShort();
            if (size == 0) throw new IOException("Empty traction motor curve");
            float[] speeds = new float[size];
            float[] values = new float[size];
            for (int i = 0; i < size; i++) {
                speeds[i] = input.readFloat();
                values[i] = input.readFloat();
            }
            return new Curve(speeds, values);
        }
    }

    private static @Nullable Preset loadPreset() {
        try (var resource = TractionMotorStream.class.getResourceAsStream("/assets/trainmod/sounds/japanese_traction_motor.bin.gz")) {
            if (resource == null) throw new IOException("Missing Japanese traction motor preset");
            try (var input = new DataInputStream(new GZIPInputStream(resource))) {
                if (input.readInt() != 1) throw new IOException("Unknown traction motor preset format");
                float gain = input.readFloat();
                Oscillator[] oscillators = new Oscillator[input.readUnsignedShort()];
                for (int i = 0; i < oscillators.length; i++) {
                    oscillators[i] = new Oscillator(input.readFloat(), Curve.read(input), Curve.read(input), Curve.read(input));
                }
                return new Preset(gain, oscillators);
            }
        } catch (IOException problem) {
            LogUtils.getLogger().error("Could not load the Japanese traction motor preset", problem);
            return null;
        }
    }
}
