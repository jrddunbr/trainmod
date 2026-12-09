package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

final class FreightLocations {
    static final int MAX_RESULTS = 128;
    private static final int NEARBY_DISTANCE = 5;

    record Location(FreightSchedule.Site site, String label) {}

    private FreightLocations() {}

    static List<Location> find(ServerPlayer player, boolean loading, boolean allowSigns, boolean nearby, String query,
                               List<FreightSchedule.Site> selected) {
        var level = player.level();
        var named = StationDestinations.get(level).cabDestinations();
        var trackNames = TrackLocationSections.index(level, named);
        Set<BlockPos> used = selected.stream().map(FreightSchedule.Site::pos).collect(Collectors.toSet());
        var coordinates = RailwayConsole.parseCoordinates(query);
        if (coordinates != null) {
            if (used.contains(coordinates) || nearby && !near(player, coordinates)) return List.of();
            if (level.isLoaded(coordinates) && level.getBlockEntity(coordinates) instanceof CargoStation.Machine machine
                && machine.loading() == loading) {
                return List.of(new Location(new FreightSchedule.Site(coordinates, Optional.empty(), false), label(level, machine, trackNames)));
            }
            var stop = StationDestinations.get(level).at(coordinates);
            return !nearby && eligibleSign(stop, allowSigns) ? List.of(namedStop(stop)) : List.of();
        }
        var locations = new ArrayList<Location>();
        var origin = player.chunkPosition();
        int distance = nearby ? 1 : level.getServer().getPlayerList().getViewDistance();
        for (int x = origin.x() - distance; x <= origin.x() + distance; x++) {
            for (int z = origin.z() - distance; z <= origin.z() + distance; z++) {
                var chunk = level.getChunkSource().getChunkNow(x, z);
                if (chunk == null) continue;
                for (var entity : chunk.getBlockEntities().values()) {
                    if (!(entity instanceof CargoStation.Machine machine) || machine.isRemoved() || machine.loading() != loading) continue;
                    var pos = machine.getBlockPos();
                    if (used.contains(pos) || nearby && !near(player, pos)) continue;
                    locations.add(new Location(new FreightSchedule.Site(pos, Optional.empty(), false), label(level, machine, trackNames)));
                }
            }
        }
        if (!nearby) {
            for (var stop : named) {
                if (used.contains(stop.sign()) || !eligibleSign(stop, allowSigns)) continue;
                locations.add(namedStop(stop));
            }
        }
        var words = query.toLowerCase(Locale.ROOT).strip().split("[,\\s]+");
        return locations.stream().filter(location -> {
            var label = location.label().toLowerCase(Locale.ROOT);
            for (String word : words) if (!label.contains(word)) return false;
            return true;
        }).sorted(Comparator.comparingDouble((Location location) -> player.distanceToSqr(Vec3.atCenterOf(location.site().pos())))
            .thenComparing(Location::label)).limit(MAX_RESULTS).toList();
    }

    private static Location namedStop(StationDestinations.Stop stop) {
        var site = new FreightSchedule.Site(stop.sign(), Optional.of(stop.id()), false);
        return new Location(site, stop.name() + (stop.trackLocation() ? " · Named track · " : " · Named stop · ") + stop.sign().toShortString());
    }

    static String label(net.minecraft.server.level.ServerLevel level, CargoStation.Machine machine,
                        java.util.Map<RailRouting.Key, List<TrackLocationSections.Name>> names) {
        var pos = machine.getBlockPos();
        var spot = machine.freightSpot(level);
        var tracks = spot == null ? List.<TrackLocationSections.Name>of()
            : names.getOrDefault(RailRouting.Key.of(spot.rail()), List.of());
        String mode = machine.loading() ? "loader" : "unloader";
        String equipment = machine.kind.fluid ? "Fluid " + mode
            : machine.kind.side() ? "Side " + mode : machine.getBlockState().getBlock().getName().getString();
        String prefix = tracks.isEmpty() ? "" : tracks.getFirst().text() + " · ";
        return prefix + equipment + " · " + pos.toShortString();
    }

    static boolean available(ServerPlayer player, FreightSchedule.Site site, boolean loading, boolean allowSigns, boolean nearby) {
        var level = player.level();
        if (nearby && !near(player, site.pos())) return false;
        if (site.sign().isPresent()) {
            var stop = StationDestinations.get(level).at(site.pos());
            return !nearby && eligibleSign(stop, allowSigns) && site.sign().get().equals(stop.id());
        }
        return level.isLoaded(site.pos()) && level.getBlockEntity(site.pos()) instanceof CargoStation.Machine machine
            && machine.loading() == loading;
    }

    private static boolean eligibleSign(StationDestinations.Stop stop, boolean allowSigns) {
        return stop != null && (stop.trackLocation() || allowSigns);
    }

    private static boolean near(ServerPlayer player, BlockPos pos) {
        return player.blockPosition().distSqr(pos) <= NEARBY_DISTANCE * NEARBY_DISTANCE;
    }
}
