package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

final class TrolleyOperation {
    private static final int DWELL = 15 * 20;
    private static final double LOOK_AHEAD = 12;
    private static final Codec<Map<UUID, UUID>> RIDERS = Codec.unboundedMap(UUIDUtil.STRING_CODEC, UUIDUtil.CODEC);

    private Timetable.@Nullable Route route;
    private int next;
    private int dwell;
    private String stationName = "";
    private boolean departed;
    private boolean running;
    private boolean automatic;
    private final Map<UUID, UUID> riders = new HashMap<>();
    private final Set<Long> searchingChunks = new LinkedHashSet<>();
    private long nextSearch;
    private RailRouting.@Nullable Path path;
    private List<RailRouting.Goal> berths;
    private int travel = 1;
    private String status = "";

    void install(Timetable.Route route, int start) {
        this.route = route.from(start);
        next = 0;
        dwell = 0;
        departed = false;
        travel = 1;
        path = null;
        berths = null;
        searchingChunks.clear();
    }

    boolean start(ServerLevel level, TrainVehicle trolley) {
        if (route == null || !route.closed() || !route.belongsTo(level)) return false;
        next = 0;
        running = true;
        automatic = true;
        dwell = 0;
        departed = false;
        travel = 1;
        path = null;
        berths = null;
        status = "Preparing to depart";
        nextSearch = 0;
        searchingChunks.clear();
        riders.clear();
        for (var car : trolley.loadedTrain(level)) for (var passenger : List.copyOf(car.getPassengers()))
            if (passenger instanceof Player) passenger.stopRiding();
        updateTickets(level, trolley, Set.of());
        return true;
    }

    boolean running() { return running; }

    boolean automatic() { return automatic; }

    boolean reversing() { return travel < 0; }

    void switchToManual(ServerLevel level, TrainVehicle trolley) {
        stop(level, trolley, "Service ended");
        automatic = false;
    }

    void stop(ServerLevel level, TrainVehicle trolley, String why) {
        status = why;
        running = false;
        dwell = 0;
        path = null;
        berths = null;
        searchingChunks.clear();
        unload(level, trolley, why);
        TrolleyTickets.update(level, trolley.getUUID(), Set.of());
    }

    private void unload(ServerLevel level, TrainVehicle trolley, String why) {
        for (var car : trolley.loadedTrain(level)) for (var passenger : List.copyOf(car.getPassengers())) {
            if (passenger instanceof Player player) {
                player.sendOverlayMessage(Component.literal(why));
                player.stopRiding();
            }
        }
        riders.clear();
    }

    @Nullable UUID terminus() { return route == null || route.stops().isEmpty() ? null : route.stops().getLast(); }

    @Nullable UUID destination() { return running && route != null && next < route.stops().size() ? route.stops().get(next) : null; }

    boolean canBoard(TrainVehicle trolley, Player player) {
        return destination() != null && dwell > 0 && trolley.trafficSpeed() == 0 && player.getVehicle() == null;
    }

    boolean board(ServerLevel level, TrainVehicle trolley, TrainVehicle seat, Player player) {
        if (!canBoard(trolley, player) || route == null) {
            player.sendOverlayMessage(Component.literal("Board during a scheduled station stop"));
            return false;
        }
        var upcoming = route.stops().subList(next, route.stops().size());
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            var ticket = stack.get(Trainmod.DESTINATION_TICKET.get());
            if (!stack.is(Trainmod.PASSENGER_TICKET.get()) || ticket == null || !route.dimension().equals(ticket.dimension())
                || !upcoming.contains(ticket.station())) continue;
            player.setShiftKeyDown(false);
            if (!seat.startTicketedRide(player)) return false;
            riders.put(player.getUUID(), ticket.station());
            stack.shrink(1);
            return true;
        }
        player.sendOverlayMessage(Component.literal("A ticket to a remaining stop is required"));
        return false;
    }

    boolean authorizedRider(UUID id) { return riders.containsKey(id); }

    void leave(UUID id) { riders.remove(id); }

    String status() { return status; }

    String driverStatus() {
        if (dwell > 0) {
            int seconds = (dwell + 19) / 20;
            return "Stopped at " + stationName + " for " + seconds + (seconds == 1 ? " more second" : " more seconds");
        }
        return status.isEmpty() ? "Preparing the motor coach" : status;
    }

    void held(String reason) { if (running && dwell == 0) status = reason; }

    double limit(ServerLevel level, TrainVehicle trolley, RailNetwork.Position front,
                 RailNetwork.@Nullable Position rear, double trainLength) {
        if (!running) return 0;
        if (dwell > 0) {
            dwell--;
            return 0;
        }
        var destination = destination();
        if (destination == null) {
            stop(level, trolley, "Service finished at " + stationName);
            return 0;
        }
        if (TrolleyTickets.restoring(level, trolley.getUUID())) return 0;
        if (searchingChunks.stream().anyMatch(chunk -> !level.areEntitiesLoaded(chunk))) return 0;
        var station = StationDestinations.get(level).byId(destination);
        if (station == null) return unavailable(level, trolley, "Next station is unavailable");
        if (berths == null) {
            // Recheck the platform after the station's chunk loads.
            if (level.isLoaded(station.sign())) {
                berths = StationDestinations.berths(level, station, trolley.kind.length, trainLength);
                path = null;
                nextSearch = 0;
            }
        }
        var goals = berths == null ? List.of(new RailRouting.Goal(new RailRouting.Key(station.rail(), station.route()), station.distance(), 0)) : berths;
        boolean canChangeDirection = path == null && !departed;
        var cursor = travel > 0 ? front : rear;
        if (trolley.trafficSpeed() == 0 && (atGoal(level, cursor, goals)
            || canChangeDirection && (atGoal(level, front, goals) || atGoal(level, rear, goals)))) {
            arrive(level, trolley, station);
            return 0;
        }

        var remaining = cursor == null ? null : remainder(cursor);
        if (remaining == null || level.getGameTime() >= nextSearch) {
            if (remaining == null && level.getGameTime() < nextSearch) return 0;
            nextSearch = level.getGameTime() + 10;
            RailRouting.Search result;
            if (canChangeDirection) {
                var forward = RailRouting.find(level, front, goals);
                var reverse = rear == null ? null : RailRouting.find(level, rear, goals);
                if (reverse != null && reverse.path() != null && (forward.path() == null
                    || reverse.path().length() + 1e-5 < forward.path().length())) {
                    result = reverse;
                    travel = -1;
                } else {
                    result = forward;
                    travel = 1;
                }
                if (result.path() == null && reverse != null) {
                    var unloaded = new LinkedHashSet<>(forward.unloaded());
                    unloaded.addAll(reverse.unloaded());
                    result = new RailRouting.Search(null, unloaded);
                }
            } else {
                if (cursor == null) return unavailable(level, trolley, "Waiting for the opposite Motor Coach cab");
                result = RailRouting.find(level, cursor, goals);
            }
            if (result.path() == null) {
                if (!result.unloaded().isEmpty() && searchingChunks.size() < TrolleyTickets.MAX_CHUNKS) {
                    for (long chunk : result.unloaded()) {
                        if (searchingChunks.size() == TrolleyTickets.MAX_CHUNKS) break;
                        searchingChunks.add(chunk);
                    }
                    updateTickets(level, trolley, searchingChunks);
                    status = "Checking unloaded track";
                    path = null;
                    return 0;
                }
                return unavailable(level, trolley, (rear == null ? "No forward route to " : "No route to ") + station.name());
            }
            path = result.path();
            remaining = path;
            searchingChunks.clear();
            updateTickets(level, trolley, path.chunks());
            TrafficControl.get(level).reserveAhead(level, trolley, path);
        }
        if (remaining.length() < 0.005) {
            if (berths != null && trolley.trafficSpeed() == 0) arrive(level, trolley, station);
            return 0;
        }
        status = "Heading to " + station.name();
        return travel * Math.min(remaining.length(), signalLimit(level, trolley, remaining));
    }

    private static boolean atGoal(ServerLevel level, RailNetwork.@Nullable Position cursor, List<RailRouting.Goal> goals) {
        if (cursor == null) return false;
        var key = RailRouting.Key.of(cursor.rail());
        var rail = RailRouting.physical(level, key);
        return rail != null && goals.stream().anyMatch(goal -> goal.reached(key, cursor.forward(), rail.project(cursor.point())));
    }

    private void arrive(ServerLevel level, TrainVehicle trolley, StationDestinations.Stop station) {
        stationName = station.name();
        boolean finalStop = ++next >= route.stops().size();
        for (var car : trolley.loadedTrain(level)) for (var passenger : List.copyOf(car.getPassengers())) {
            if (station.id().equals(riders.get(passenger.getUUID()))) passenger.stopRiding();
        }
        if (finalStop) {
            unload(level, trolley, "Terminus: " + stationName);
            // The final stop is also the first stop of the next circuit, with one dwell for both.
            if (route.loop()) next = 1;
        }
        departed = false;
        path = null;
        berths = null;
        nextSearch = 0;
        dwell = DWELL;
        status = "Stopped at " + station.name();
        updateTickets(level, trolley, Set.of());
    }

    private double unavailable(ServerLevel level, TrainVehicle trolley, String why) {
        status = why;
        path = null;
        if (!departed) stop(level, trolley, why);
        return 0;
    }

    private RailRouting.@Nullable Path remainder(RailNetwork.Position cursor) {
        if (path == null) return null;
        List<RailRouting.Span> spans = path.spans();
        for (int i = 0; i < spans.size(); i++) {
            var span = spans.get(i);
            if (!span.key().equals(RailRouting.Key.of(cursor.rail())) || cursor.forward() != span.direction()) continue;
            double position = span.rail().project(cursor.point());
            if (!span.contains(position)) continue;
            var updated = new java.util.ArrayList<>(spans.subList(i, spans.size()));
            updated.set(0, new RailRouting.Span(span.rail(), position, span.to(), span.direction()));
            return new RailRouting.Path(updated, updated.stream().mapToDouble(RailRouting.Span::length).sum());
        }
        return null;
    }

    private double signalLimit(ServerLevel level, TrainVehicle trolley, RailRouting.Path remaining) {
        double distance = 0;
        double limit = remaining.length();
        var traffic = TrafficControl.get(level);
        for (var span : remaining.spans()) {
            if (distance > LOOK_AHEAD) break;
            var fresh = RailRouting.physical(level, span.key());
            if (fresh == null || fresh.blocks(span.from(), span.to())) return Math.max(0, distance - trolley.kind.length / 2);
            for (var encounter : traffic.encounters(level, span)) {
                var signal = encounter.device();
                double boundary = distance + Math.abs(encounter.distance() - span.from());
                if (!traffic.authorize(level, trolley, signal, remaining)) {
                    status = "Waiting at stop signal";
                    return Math.min(limit, Math.max(0, boundary - trolley.kind.length / 2 - 0.15));
                }
                var aspect = traffic.aspect(signal.pos());
                if (aspect == TrafficControl.Aspect.DIVERGING || aspect == TrafficControl.Aspect.APPROACH) {
                    limit = Math.min(limit, 0.10);
                }
            }
            if (distance < 4 && !traffic.alignLocal(level, trolley, fresh)) {
                status = "Waiting for turnout";
                return Math.max(0, distance - trolley.kind.length / 2 - 0.15);
            }
            distance += span.length();
        }
        return limit;
    }

    boolean approaching(ServerLevel level, TrafficControl.Device signal) {
        if (!running || path == null) return false;
        for (var span : path.spans()) {
            double at = TrafficControl.facingDistance(level, signal, span.rail(), span.direction());
            if (!Double.isNaN(at) && span.contains(at)) return true;
        }
        return false;
    }

    boolean approaching(net.minecraft.core.BlockPos root) {
        return running && path != null && path.spans().stream().limit(8).anyMatch(span -> span.rail().root().equals(root));
    }

    void moved() { departed = true; }

    private void updateTickets(ServerLevel level, TrainVehicle trolley, Set<Long> routeChunks) {
        Set<Long> desired = new LinkedHashSet<>();
        for (var car : trolley.loadedTrain(level)) {
            desired.add(car.chunkPosition().pack());
            for (var root : car.occupiedRailRoots()) desired.add(ChunkPos.pack(root.getX() >> 4, root.getZ() >> 4));
        }
        for (long chunk : routeChunks) {
            if (desired.size() == TrolleyTickets.MAX_CHUNKS) break;
            desired.add(chunk);
        }
        TrolleyTickets.update(level, trolley.getUUID(), desired);
    }

    void load(ValueInput input) {
        var saved = input.read("Timetable", Timetable.Route.CODEC).orElse(null);
        if (saved == null || saved.stops().isEmpty()) return;
        int first = Math.clamp(input.getIntOr("FirstStop", 0), 0, saved.stops().size() - 1);
        int savedNext = input.getIntOr("NextStop", first);
        running = input.getBooleanOr("ServiceRunning", false);
        route = running ? saved.withReturn() : saved.from(first);
        next = Math.clamp(savedNext, 0, route.stops().size());
        if (running && route.loop() && next == route.stops().size()) next = 1;
        automatic = input.getBooleanOr("Automatic", running);
        dwell = Math.clamp(input.getIntOr("Dwell", 0), 0, DWELL);
        stationName = input.getStringOr("StationName", "the station");
        status = input.getStringOr("ServiceStatus", "");
        departed = input.getBooleanOr("Departed", false);
        travel = input.getBooleanOr("Reversing", false) ? -1 : 1;
        riders.putAll(input.read("TicketedRiders", RIDERS).orElse(Map.of()));
    }

    void save(ValueOutput output) {
        if (route == null) return;
        output.store("Timetable", Timetable.Route.CODEC, route);
        output.putInt("NextStop", next);
        output.putBoolean("ServiceRunning", running);
        output.putBoolean("Automatic", automatic);
        output.putInt("Dwell", dwell);
        output.putString("StationName", stationName);
        output.putString("ServiceStatus", status);
        output.putBoolean("Departed", departed);
        output.putBoolean("Reversing", travel < 0);
        output.store("TicketedRiders", RIDERS, riders);
    }
}
