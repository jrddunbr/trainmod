package org.ja4.trainmod;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

final class TrafficBoardSurvey {
    static final String STATUS = "Surveying distant track";
    private static final int MARGIN = 2;
    private static final int MAX_CHUNKS = 128;
    private static final int CHUNKS_PER_BATCH = 8;
    private static final int BATCH_INTERVAL = 10;
    private static final DeferredRegister<TicketType> TICKETS = DeferredRegister.create(Registries.TICKET_TYPE, Trainmod.ID);
    private static final DeferredHolder<TicketType, TicketType> SURVEY = TICKETS.register("ctc_survey",
        () -> new TicketType(60, TicketType.FLAG_LOADING | TicketType.FLAG_CAN_EXPIRE_IF_UNLOADED));

    private final ServerLevel level;
    private final Set<ChunkPos> requested = new HashSet<>();
    private long nextBatch;

    TrafficBoardSurvey(ServerLevel level) {
        this.level = level;
    }

    static void register(IEventBus bus) {
        TICKETS.register(bus);
    }

    boolean refresh(List<TrafficControl.Device> devices, Set<ChunkPos> missing) {
        if (devices.isEmpty()) {
            requested.clear();
            return false;
        }
        var bounds = Bounds.around(devices);
        requested.removeIf(chunk -> !bounds.contains(chunk));
        long now = level.getGameTime();
        int remaining = now >= nextBatch ? CHUNKS_PER_BATCH : 0;
        boolean pending = false;
        for (var chunk : missing) {
            if (!bounds.contains(chunk) || !level.getWorldBorder().isWithinBounds(chunk)) continue;
            if (requested.contains(chunk)) {
                pending = true;
            } else if (requested.size() < MAX_CHUNKS) {
                pending = true;
                if (remaining > 0) {
                    requested.add(chunk);
                    remaining--;
                    nextBatch = now + BATCH_INTERVAL;
                }
            }
        }
        // Keep earlier parts of the route available while finding the next missing section.
        for (var chunk : requested) level.getChunkSource().addTicketWithRadius(SURVEY.get(), chunk, 0);
        return pending;
    }

    private record Bounds(int minX, int maxX, int minZ, int maxZ) {
        static Bounds around(List<TrafficControl.Device> devices) {
            var first = ChunkPos.containing(devices.getFirst().rail());
            int minX = first.x(), maxX = first.x(), minZ = first.z(), maxZ = first.z();
            for (var device : devices) {
                var chunk = ChunkPos.containing(device.rail());
                minX = Math.min(minX, chunk.x());
                maxX = Math.max(maxX, chunk.x());
                minZ = Math.min(minZ, chunk.z());
                maxZ = Math.max(maxZ, chunk.z());
            }
            return new Bounds(minX - MARGIN, maxX + MARGIN, minZ - MARGIN, maxZ + MARGIN);
        }

        boolean contains(ChunkPos chunk) {
            return chunk.x() >= minX && chunk.x() <= maxX && chunk.z() >= minZ && chunk.z() <= maxZ;
        }
    }
}
