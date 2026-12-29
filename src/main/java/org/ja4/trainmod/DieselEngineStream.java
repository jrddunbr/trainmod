package org.ja4.trainmod;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.BooleanSupplier;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceProvider;

/** Sequences the engine clips and supplies mono PCM for positional playback. */
final class DieselEngineStream implements AudioStream {
    private record Clip(AudioFormat format, ByteBuffer pcm) {}

    private final AudioFormat format;
    private final int sourceFrameSize;
    private final ByteOrder order;
    private final boolean downmix;
    private final ByteBuffer idle;
    private final ByteBuffer departure;
    private final ByteBuffer output;
    private final BooleanSupplier takeDeparture;
    private ByteBuffer current;
    private boolean departing;

    DieselEngineStream(AudioFormat sourceFormat, ByteBuffer startup, ByteBuffer idle, ByteBuffer departure,
                       boolean spatial, long elapsedTicks, BooleanSupplier takeDeparture) {
        sourceFrameSize = sourceFormat.getFrameSize();
        order = sourceFormat.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN;
        downmix = spatial && sourceFormat.getChannels() == 2;
        format = downmix ? new AudioFormat(sourceFormat.getSampleRate(), 16, 1, true, sourceFormat.isBigEndian()) : sourceFormat;
        this.idle = idle;
        this.departure = departure;
        this.takeDeparture = takeDeparture;
        current = startup.duplicate().order(order);
        long elapsedFrames = (long) (elapsedTicks * (double) sourceFormat.getFrameRate() / 20);
        int skip = (int) Math.min(current.remaining() / sourceFrameSize, elapsedFrames);
        current.position(current.position() + skip * sourceFrameSize);
        int frames = Math.round(format.getFrameRate() / 20);
        output = ByteBuffer.allocateDirect(frames * format.getFrameSize()).order(order);
    }

    static DieselEngineStream open(ResourceProvider resources, boolean spatial, long elapsedTicks,
                                   BooleanSupplier takeDeparture) throws IOException {
        var startup = readClip(resources, "diesel_engine_startup");
        var idle = readClip(resources, "diesel_engine_idle");
        var departure = readClip(resources, "diesel_engine_departure");
        if (!startup.format().matches(idle.format()) || !startup.format().matches(departure.format())) {
            throw new IOException("diesel engine clips must use the same audio format");
        }
        return new DieselEngineStream(startup.format(), startup.pcm(), idle.pcm(), departure.pcm(),
            spatial, elapsedTicks, takeDeparture);
    }

    private static Clip readClip(ResourceProvider resources, String name) throws IOException {
        var path = Identifier.fromNamespaceAndPath(Trainmod.ID, "sounds/" + name + ".ogg");
        try (var input = resources.open(path); var stream = new JOrbisAudioStream(input)) {
            var pcm = stream.readAll();
            var format = stream.getFormat();
            if (!pcm.hasRemaining() || pcm.remaining() % format.getFrameSize() != 0) {
                throw new IOException("Empty or incomplete diesel engine clip: " + path);
            }
            return new Clip(format, pcm);
        }
    }

    @Override
    public AudioFormat getFormat() { return format; }

    @Override
    public ByteBuffer read(int expectedSize) {
        int frameSize = format.getFrameSize();
        int bytes = Math.min(output.capacity(), expectedSize);
        output.clear().limit(bytes - bytes % frameSize);
        while (output.hasRemaining()) {
            // Finish the current clip before switching, including the departure's full wind-down.
            if (!current.hasRemaining()) {
                departing = !departing && takeDeparture.getAsBoolean();
                current = (departing ? departure : idle).duplicate().order(order);
            }
            if (downmix) {
                int frames = Math.min(output.remaining() / frameSize, current.remaining() / sourceFrameSize);
                for (int i = 0; i < frames; i++) output.putShort((short) ((current.getShort() + current.getShort()) / 2));
            } else {
                int count = Math.min(output.remaining(), current.remaining());
                output.put(current.slice(current.position(), count));
                current.position(current.position() + count);
            }
        }
        return output.flip();
    }

    @Override
    public void close() {}
}
