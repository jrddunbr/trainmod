package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

final class NamedCargoTrack {
    private static final int EQUIPMENT_REACH = 4;

    record Survey(List<CargoStation.Machine> machines, Set<Long> unloaded) {}

    private NamedCargoTrack() {}

    static List<String> names(ServerLevel level, RailNetwork.Position spot) {
        if (!TrackLocationSections.isStraight(level, spot.rail())) return List.of();
        var connected = TrackLocationSections.survey(level, spot.rail(), null);
        return StationDestinations.get(level).cabDestinations().stream().filter(StationDestinations.Stop::trackLocation)
            .filter(sign -> connected.contains(sign.key())).map(StationDestinations.Stop::name).distinct().toList();
    }

    static Survey survey(ServerLevel level, StationDestinations.Stop stop, RailNetwork.Rail rail) {
        var unloaded = new LinkedHashSet<Long>();
        if (!TrackLocationSections.isStraight(level, rail)) return new Survey(List.of(), unloaded);
        var section = TrackLocationSections.survey(level, rail, unloaded);
        var nearby = new LinkedHashSet<ChunkPos>();
        for (var key : section) {
            var part = RailRouting.physical(level, key);
            if (part == null) continue;
            for (var cell : part.cells()) {
                nearby.add(ChunkPos.containing(cell));
                for (int x : new int[]{-EQUIPMENT_REACH, EQUIPMENT_REACH}) {
                    for (int z : new int[]{-EQUIPMENT_REACH, EQUIPMENT_REACH}) {
                        nearby.add(ChunkPos.containing(cell.offset(x, 0, z)));
                    }
                }
            }
        }
        var machines = new ArrayList<CargoStation.Machine>();
        for (var chunkPos : nearby) {
            var chunk = level.getChunkSource().getChunkNow(chunkPos.x(), chunkPos.z());
            if (chunk == null) {
                unloaded.add(chunkPos.pack());
                continue;
            }
            for (var entity : chunk.getBlockEntities().values()) {
                if (!(entity instanceof CargoStation.Machine machine) || machine.isRemoved()) continue;
                var spot = machine.freightSpot(level);
                if (spot != null && section.contains(RailRouting.Key.of(spot.rail()))) machines.add(machine);
            }
        }
        machines.sort(Comparator.comparingDouble((CargoStation.Machine machine) ->
            machine.getBlockPos().distSqr(stop.sign())).thenComparing(CargoStation.Machine::getBlockPos));
        return new Survey(machines, unloaded);
    }
}
