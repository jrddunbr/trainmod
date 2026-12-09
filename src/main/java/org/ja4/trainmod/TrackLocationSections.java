package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class TrackLocationSections {
    record Name(String text, UUID id) {}

    private TrackLocationSections() {}

    static boolean isStraight(ServerLevel level, RailNetwork.@Nullable Rail rail) {
        if (rail == null || !rail.broken().isEmpty()) return false;
        if (level.getBlockState(rail.root()).getBlock() instanceof TrackBlock track
            && (track.kind.turnout() || track.kind.crossing())) return false;
        Vec3 start = rail.path().endpoint(false);
        Vec3 forward = heading(rail);
        if (forward.lengthSqr() == 0) return false;
        return rail.path().points().stream().allMatch(point -> Math.abs(forward.cross(point.subtract(start)).y) < 1e-4);
    }

    static Map<RailRouting.Key, List<Name>> index(ServerLevel level, List<StationDestinations.Stop> signs) {
        var names = new HashMap<RailRouting.Key, List<Name>>();
        for (var sign : signs) {
            if (!sign.trackLocation()) continue;
            var labels = names.get(sign.key());
            if (labels == null) {
                var start = RailRouting.physical(level, sign.key());
                if (!isStraight(level, start)) continue;
                labels = new ArrayList<>();
                for (var key : survey(level, start, null)) names.put(key, labels);
            }
            if (labels.stream().noneMatch(label -> label.text().equals(sign.name())))
                labels.add(new Name(sign.name(), sign.id()));
        }
        return names;
    }

    static Set<RailRouting.Key> survey(ServerLevel level, RailNetwork.Rail start, @Nullable Set<Long> unloaded) {
        var visited = new java.util.LinkedHashSet<RailRouting.Key>();
        visited.add(RailRouting.Key.of(start));
        Vec3 heading = heading(start);
        for (boolean end : new boolean[]{false, true}) {
            var rail = start;
            boolean exit = end;
            while (visited.size() < RailRouting.MAX_RAILS) {
                var connections = RailNetwork.physicalConnections(level, rail, exit);
                if (connections.size() != 1) {
                    if (connections.isEmpty() && unloaded != null) {
                        for (var cell : RailNetwork.portCells(rail.end(exit))) {
                            if (!level.isLoaded(cell)) unloaded.add(ChunkPos.containing(cell).pack());
                        }
                    }
                    break;
                }
                var next = connections.getFirst();
                rail = next.rail();
                if (!isStraight(level, rail) || Math.abs(heading(rail).dot(heading)) < 0.99999
                    || RailNetwork.physicalConnections(level, rail, next.forward() < 0).size() != 1
                    || !visited.add(RailRouting.Key.of(rail))) break;
                exit = next.forward() > 0;
            }
        }
        return visited;
    }

    private static Vec3 heading(RailNetwork.Rail rail) {
        return rail.path().endpoint(true).subtract(rail.path().endpoint(false)).multiply(1, 0, 1).normalize();
    }
}
