package org.ja4.trainmod;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.ja4.trainmod.mixin.ServerLevelEntities;

final class TrafficBoardSurvey {
    static final String STATUS = "Surveying distant track";
    private static final int MARGIN = 2;
    private static final int MAX_CHUNKS = 128;
    private static final int CHUNKS_PER_BATCH = 8;
    private static final int BATCH_INTERVAL = 10;
    private static final DeferredRegister<TicketType> TICKETS = DeferredRegister.create(Registries.TICKET_TYPE, Trainmod.ID);
    private static final DeferredHolder<TicketType, TicketType> SURVEY = TICKETS.register("ctc_survey",
        () -> new TicketType(60, TicketType.FLAG_LOADING | TicketType.FLAG_CAN_EXPIRE_IF_UNLOADED));
    private static final DeferredHolder<TicketType, TicketType> TURNOUT = TICKETS.register("ctc_turnout",
        () -> new TicketType(100, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION
            | TicketType.FLAG_KEEP_DIMENSION_ACTIVE | TicketType.FLAG_CAN_EXPIRE_IF_UNLOADED));
    private static final DeferredHolder<TicketType, TicketType> CAB_ROUTE = TICKETS.register("ctc_cab_route",
        () -> new TicketType(80, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_CAN_EXPIRE_IF_UNLOADED));

    private final ServerLevel level;
    private final Set<ChunkPos> requested = new HashSet<>();
    private long nextBatch;

    TrafficBoardSurvey(ServerLevel level) {
        this.level = level;
    }

    static void register(IEventBus bus) {
        TICKETS.register(bus);
    }

    static void loadTurnout(ServerLevel level, BlockPos point) {
        var chunk = ChunkPos.containing(point);
        if (level.getWorldBorder().isWithinBounds(chunk)) level.getChunkSource().addTicketWithRadius(TURNOUT.get(), chunk, 2);
    }

    static void loadCabRoute(ServerLevel level, ChunkPos chunk) {
        level.getChunkSource().addTicketWithRadius(CAB_ROUTE.get(), chunk, 2);
    }

    static final class RouteSurvey {
        private final Set<ChunkPos> tickets = new LinkedHashSet<>();

        boolean await(ServerLevel level, Stream<ChunkPos> chunks) {
            var missing = chunks.distinct().filter(level.getWorldBorder()::isWithinBounds)
                .filter(chunk -> !level.hasChunk(chunk.x(), chunk.z()) || !level.areEntitiesLoaded(chunk.pack()))
                .toList();
            missing.stream().filter(chunk -> !tickets.contains(chunk)).limit(CHUNKS_PER_BATCH).forEach(tickets::add);
            for (var chunk : tickets) loadTurnout(level, chunk.getWorldPosition());
            // An integrated server still loads chunks while paused, but skips its entity-manager tick.
            if (!missing.isEmpty() && level.getServer().isPaused())
                ((ServerLevelEntities) level).trainmod$entityManager().processPendingLoads();
            return !missing.isEmpty();
        }
    }

    static Stream<ChunkPos> sectionChunks(TrafficDiagram.Edge edge) {
        if (!edge.spans().isEmpty()) return edge.spans().stream().flatMap(span -> span.rail().cells().stream())
            .map(ChunkPos::containing);
        var trace = edge.trace();
        var chunks = new LinkedHashSet<ChunkPos>();
        int x = 0, z = 0;
        int units = TrafficDiagram.TRACE_UNITS_PER_BLOCK * 16;
        for (int i = 0; i < trace.length; i += 2) {
            int dx = trace[i], dz = trace[i + 1];
            int steps = i == 0 ? 1 : Math.max(1, (int) Math.ceil(Math.max(Math.abs(dx), Math.abs(dz)) / (units / 2.0)));
            for (int step = 1; step <= steps; step++) {
                double fraction = (double) step / steps;
                chunks.add(new ChunkPos((int) Math.floor((x + dx * fraction) / units),
                    (int) Math.floor((z + dz * fraction) / units)));
            }
            x += dx;
            z += dz;
        }
        return chunks.stream();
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
