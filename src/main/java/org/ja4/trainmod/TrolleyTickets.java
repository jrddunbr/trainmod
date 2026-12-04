package org.ja4.trainmod;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;
import net.neoforged.neoforge.common.world.chunk.TicketHelper;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

@EventBusSubscriber(modid = Trainmod.ID)
final class TrolleyTickets {
    static final int MAX_CHUNKS = 128;
    private static final Map<ServerLevel, Map<UUID, Set<Long>>> ACTIVE = new WeakHashMap<>();
    private static final Map<ServerLevel, Map<UUID, Set<Long>>> RESTORING = new WeakHashMap<>();
    private static final TicketController CONTROLLER = new TicketController(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "trolley"), TrolleyTickets::restore);

    private TrolleyTickets() {}

    static void register(RegisterTicketControllersEvent event) { event.register(CONTROLLER); }

    private static void restore(ServerLevel level, TicketHelper helper) {
        var restoring = RESTORING.computeIfAbsent(level, ignored -> new HashMap<>());
        helper.getEntityTickets().forEach((owner, tickets) -> {
            var normal = new HashSet<Long>(tickets.normal());
            tickets.naturalSpawning().forEach(chunk -> helper.removeTicket(owner, chunk, true));
            if (!normal.isEmpty()) {
                restoring.put(owner, normal);
                active(level).put(owner, normal);
            }
        });
    }

    @SubscribeEvent
    static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var restoring = RESTORING.get(level);
        if (restoring != null) {
            var pending = restoring.entrySet().iterator();
            while (pending.hasNext()) {
                var entry = pending.next();
                if (!entry.getValue().stream().allMatch(level::areEntitiesLoaded)) continue;
                pending.remove();
                if (!(level.getEntity(entry.getKey()) instanceof TrainVehicle car) || !car.trolleyRunning())
                    update(level, entry.getKey(), Set.of());
            }
        }
        TrafficControl.get(level).tick(level);
    }

    static boolean restoring(ServerLevel level, UUID id) {
        return RESTORING.getOrDefault(level, Map.of()).containsKey(id);
    }

    static void update(ServerLevel level, UUID owner, Set<Long> desired) {
        var active = active(level);
        Set<Long> old = active.getOrDefault(owner, Set.of());
        for (long packed : desired) if (!old.contains(packed)) force(level, owner, packed, true);
        for (long packed : old) if (!desired.contains(packed)) force(level, owner, packed, false);
        if (desired.isEmpty()) active.remove(owner);
        else active.put(owner, Set.copyOf(desired));
    }

    private static Map<UUID, Set<Long>> active(ServerLevel level) {
        return ACTIVE.computeIfAbsent(level, ignored -> new HashMap<>());
    }

    private static void force(ServerLevel level, UUID owner, long packed, boolean add) {
        ChunkPos chunk = ChunkPos.unpack(packed);
        CONTROLLER.forceChunk(level, owner, chunk.x(), chunk.z(), add, false);
    }
}
