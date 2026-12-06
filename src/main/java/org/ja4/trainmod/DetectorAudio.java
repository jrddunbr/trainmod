package org.ja4.trainmod;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import javax.sound.sampled.AudioFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;

final class DetectorAudio {
    private static final Identifier EVENT = Identifier.fromNamespaceAndPath(Trainmod.ID, "detector.announcement");
    private static final Map<BlockPos, Transmission> ACTIVE = new HashMap<>();
    private static ClientLevel level;

    private static final class Transmission {
        final ArrayDeque<DetectorAnnouncement> queue = new ArrayDeque<>();
        AnnouncementSound playing;
    }

    static void receive(Minecraft client, DetectorAnnouncement report) {
        if (ClientConfig.muteDefectDetectors() || client.level == null) return;
        if (level != client.level) {
            clear(client);
            level = client.level;
        }
        if (report.stopped()) {
            var muted = ACTIVE.remove(report.pos());
            if (muted != null) stop(client, muted);
            return;
        }
        var transmission = ACTIVE.computeIfAbsent(report.pos(), pos -> new Transmission());
        if (!report.highLoads().isEmpty()) transmission.queue.addFirst(report);
        else transmission.queue.addLast(report);
    }

    static void tick(Minecraft client) {
        if (client.level != level || client.player == null || ClientConfig.muteDefectDetectors()) {
            clear(client);
            level = client.level;
            return;
        }
        if (client.isPaused()) return;
        ACTIVE.entrySet().removeIf(entry -> {
            var origin = Vec3.atCenterOf(entry.getKey());
            var transmission = entry.getValue();
            if (client.player.distanceToSqr(origin) > DetectorAnnouncement.RANGE * DetectorAnnouncement.RANGE) {
                stop(client, transmission);
                return true;
            }
            if (transmission.playing != null && client.getSoundManager().isActive(transmission.playing)) return false;
            var announcement = transmission.queue.poll();
            if (announcement == null) return true;
            transmission.playing = new AnnouncementSound(client.getResourceManager(), origin, announcement.clips());
            client.getSoundManager().play(transmission.playing);
            return false;
        });
    }

    private static void clear(Minecraft client) {
        ACTIVE.values().forEach(transmission -> stop(client, transmission));
        ACTIVE.clear();
    }

    private static void stop(Minecraft client, Transmission transmission) {
        if (transmission.playing != null) client.getSoundManager().stop(transmission.playing);
    }

    private static final class AnnouncementSound extends SimpleSoundInstance {
        private final ResourceProvider resources;
        private final List<String> clips;

        AnnouncementSound(ResourceProvider resources, Vec3 origin, List<String> clips) {
            super(EVENT, SoundSource.BLOCKS, 0.5f, 1, SoundInstance.createUnseededRandom(), false, 0,
                SoundInstance.Attenuation.LINEAR, origin.x, origin.y, origin.z, false);
            this.resources = resources;
            this.clips = clips;
        }

        @Override
        public CompletableFuture<AudioStream> getStream(SoundBufferLibrary buffers, Sound sound, boolean looping) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return assemble(resources, clips);
                } catch (IOException exception) {
                    throw new CompletionException(exception);
                }
            }, Util.nonCriticalIoPool());
        }
    }

    static AudioStream assemble(ResourceProvider resources, List<String> clips) throws IOException {
        var samples = new ArrayList<ByteBuffer>(clips.size());
        AudioFormat format = null;
        int totalBytes = 0;
        int gap = 0;
        for (String clip : clips) {
            var path = Identifier.fromNamespaceAndPath(Trainmod.ID, "sounds/detector/" + clip + ".ogg");
            try (var input = resources.open(path); var audio = new JOrbisAudioStream(input)) {
                if (format == null) {
                    format = audio.getFormat();
                    gap = Math.round(format.getFrameRate() * 0.055f) * format.getFrameSize();
                } else if (!format.matches(audio.getFormat())) {
                    throw new IOException("Mismatched audio format for " + path);
                }
                var sample = audio.readAll();
                totalBytes += sample.remaining() + gap;
                samples.add(sample);
            }
        }
        if (format == null) throw new IOException("Empty detector announcement");
        ByteBuffer pcm = ByteBuffer.allocateDirect(totalBytes);
        for (var sample : samples) {
            pcm.put(sample);
            pcm.position(pcm.position() + gap);
        }
        return new AnnouncementStream(format, pcm.flip());
    }

    private record AnnouncementStream(AudioFormat getFormat, ByteBuffer pcm) implements AudioStream {
        @Override
        public ByteBuffer read(int expectedSize) {
            if (!pcm.hasRemaining()) return null;
            int bytes = Math.min(expectedSize, pcm.remaining());
            var part = pcm.slice(pcm.position(), bytes);
            pcm.position(pcm.position() + bytes);
            return part;
        }

        @Override
        public void close() {}
    }
}
