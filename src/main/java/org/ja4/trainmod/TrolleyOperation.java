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
    private static final double LOOK_AHEAD = 24;
    private static final double RESTRICTED_SPEED_LOOK_AHEAD = 16;
    private static final double SERVICE_BRAKE = 0.0045;
    private static final double BRAKE_RELEASE_SPEED = 0.025;
    // Match the slope of the service braking curve where the final brake release begins.
    private static final double BRAKE_RELEASE_DISTANCE = BRAKE_RELEASE_SPEED * (BRAKE_RELEASE_SPEED + SERVICE_BRAKE / 2) / SERVICE_BRAKE;
    private static final double STOP_TOLERANCE = 0.005;
    private static final double ARRIVAL_CHIME_DISTANCE = 8;
    private static final Codec<Map<UUID, UUID>> RIDERS = Codec.unboundedMap(UUIDUtil.STRING_CODEC, UUIDUtil.CODEC);

    record Movement(int direction, double distance, double speedLimit, StationDestinations.@Nullable Stop announcement) {
        private static final Movement STOP = new Movement(0, 0, 0);

        Movement(int direction, double distance, double speedLimit) {
            this(direction, distance, speedLimit, null);
        }

        double nextSpeed(double speed, boolean powered) {
            if (distance < STOP_TOLERANCE) return 0;
            // Leave room for service braking, then ease off the brake at walking speed.
            double release = BRAKE_RELEASE_SPEED + SERVICE_BRAKE / 2;
            double approach = distance < BRAKE_RELEASE_DISTANCE ? BRAKE_RELEASE_SPEED * distance / BRAKE_RELEASE_DISTANCE
                : Math.sqrt(release * release + 2 * SERVICE_BRAKE * (distance - BRAKE_RELEASE_DISTANCE)) - SERVICE_BRAKE / 2;
            double target = powered ? Math.min(speedLimit, approach) : 0;
            double current = Math.abs(speed);
            double acceleration = 0.68 * TrainVehicle.mainlineAcceleration(current, TrainVehicle.TROLLEY_TOP_SPEED);
            double next = current + Math.clamp(target - current, -SERVICE_BRAKE, acceleration);
            return direction * Math.min(distance, Math.min(approach, next));
        }
    }

    private Timetable.@Nullable Route route;
    private int next;
    private int dwell;
    private String stationName = "";
    private boolean departed;
    private boolean arrivalChimed;
    private boolean running;
    private boolean automatic;
    private final Map<UUID, UUID> riders = new HashMap<>();
    private final Set<Long> searchingChunks = new LinkedHashSet<>();
    private long nextSearch;
    private RailRouting.@Nullable Path path;
    private RailRouting.@Nullable Goal reverseAt;
    private Set<Long> returnChunks = Set.of();
    private boolean changedEnds;
    private List<RailRouting.Goal> berths;
    private int travel = 1;
    private String status = "";

    void install(Timetable.Route route, int start) {
        this.route = route.named().from(start);
        next = 0;
        dwell = 0;
        departed = false;
        arrivalChimed = false;
        travel = 1;
        path = null;
        resetReversal();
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
        arrivalChimed = false;
        travel = 1;
        path = null;
        resetReversal();
        berths = null;
        status = "Preparing to depart";
        nextSearch = 0;
        searchingChunks.clear();
        riders.clear();
        for (var car : trolley.loadedTrain(level)) for (var passenger : List.copyOf(car.getPassengers()))
            if (passenger instanceof Player player && !car.hasGoldenRide(player)) player.stopRiding();
        updateTickets(level, trolley, Set.of());
        return true;
    }

    boolean running() { return running; }

    boolean automatic() { return automatic; }

    Timetable.@Nullable Route installedRoute() { return route == null || route.stops().isEmpty() ? null : route; }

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
        resetReversal();
        berths = null;
        searchingChunks.clear();
        unload(level, trolley, why);
        TrolleyTickets.update(level, trolley.getUUID(), Set.of());
    }

    private void unload(ServerLevel level, TrainVehicle trolley, String why) {
        for (var car : trolley.loadedTrain(level)) for (var passenger : List.copyOf(car.getPassengers())) {
            if (passenger instanceof Player player && !car.hasGoldenRide(player)) {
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

    Movement movement(ServerLevel level, TrainVehicle trolley, RailNetwork.Position front,
                      RailNetwork.@Nullable Position rear, double trainLength) {
        if (!running) return Movement.STOP;
        if (dwell > 0) {
            dwell--;
            return Movement.STOP;
        }
        var destination = destination();
        if (destination == null) {
            stop(level, trolley, "Service finished at " + stationName);
            return Movement.STOP;
        }
        if (TrolleyTickets.restoring(level, trolley.getUUID())) return Movement.STOP;
        if (searchingChunks.stream().anyMatch(chunk -> !level.areEntitiesLoaded(chunk))) return Movement.STOP;
        var station = StationDestinations.get(level).byId(destination);
        if (station == null) return unavailable(level, trolley,
            route.name() + " stop " + (next + 1) + " is missing. Reinstall the updated timetable.");
        if (berths == null) {
            // Recheck the platform after the station's chunk loads.
            if (level.isLoaded(station.sign())) {
                berths = StationDestinations.berths(level, station, trolley.kind.length, trainLength);
                path = null;
                nextSearch = 0;
            }
        }
        var goals = berths == null ? List.of(new RailRouting.Goal(new RailRouting.Key(station.rail(), station.route()), station.distance(), 0)) : berths;
        boolean canChangeDirection = path == null && !departed && reverseAt == null && !changedEnds;
        var cursor = travel > 0 ? front : rear;
        if (reverseAt != null && atGoal(level, cursor, List.of(reverseAt))) {
            if (trolley.trafficSpeed() == 0 && rear != null) {
                TrafficControl.get(level).cancelCabApproach(level, trolley);
                travel = -travel;
                reverseAt = null;
                changedEnds = true;
                path = null;
                nextSearch = 0;
                status = "Changing ends for " + station.name();
            }
            return Movement.STOP;
        }
        if (reverseAt == null && trolley.trafficSpeed() == 0 && (atGoal(level, cursor, goals)
            || canChangeDirection && (atGoal(level, front, goals) || atGoal(level, rear, goals)))) {
            arrive(level, trolley, station);
            return Movement.STOP;
        }

        var remaining = cursor == null ? null : remainder(cursor);
        if (remaining == null || level.getGameTime() >= nextSearch) {
            if (remaining == null && level.getGameTime() < nextSearch) return Movement.STOP;
            nextSearch = level.getGameTime() + 10;
            if (!canChangeDirection && cursor == null) return unavailable(level, trolley, "Waiting for the opposite Motor Coach cab");
            var routeGoals = reverseAt == null ? goals : List.of(reverseAt);
            double reversalLength = rear != null && reverseAt == null && !changedEnds ? trainLength : 0;
            var occupied = TrafficControl.get(level).occupiedRoutes(level, trolley);
            var result = findRoute(level, front, rear, routeGoals, canChangeDirection, reversalLength, trolley.kind.length, occupied);
            if (result.path() == null && !occupied.isEmpty()) {
                // A train with no clear alternative can still approach its next signal and wait for traffic.
                result = findRoute(level, front, rear, routeGoals, canChangeDirection, reversalLength, trolley.kind.length, List.of());
            }
            // If work or a failure closes our lined route, keep it for braking up to the obstruction.
            if (result.path() == null && remaining == null) {
                if (!result.unloaded().isEmpty() && searchingChunks.size() < TrolleyTickets.MAX_CHUNKS) {
                    for (long chunk : result.unloaded()) {
                        if (searchingChunks.size() == TrolleyTickets.MAX_CHUNKS) break;
                        searchingChunks.add(chunk);
                    }
                    updateTickets(level, trolley, searchingChunks);
                    status = "Checking unloaded track";
                    path = null;
                    return Movement.STOP;
                }
                return unavailable(level, trolley, (rear == null ? "No forward route to " : "No route to ") + station.name());
            }
            if (result.path() != null) {
                path = result.path();
                remaining = path;
                searchingChunks.clear();
                if (result.afterReversal() != null) {
                    var last = path.spans().getLast();
                    reverseAt = new RailRouting.Goal(last.key(), last.to(), last.direction());
                    returnChunks = result.afterReversal().chunks();
                } else if (reverseAt == null) returnChunks = Set.of();
                var chunks = path.chunks();
                chunks.addAll(returnChunks);
                updateTickets(level, trolley, chunks);
                TrafficControl.get(level).reserveAhead(level, trolley, authority(level, trolley, path));
            }
        }
        if (remaining.length() < STOP_TOLERANCE) {
            if (reverseAt == null && berths != null && trolley.trafficSpeed() == 0) arrive(level, trolley, station);
            return Movement.STOP;
        }
        status = reverseAt == null ? "Heading to " + station.name() : "Pulling clear of the turnout to reverse for " + station.name();
        var movement = movementAuthority(level, trolley, authority(level, trolley, remaining), remaining.length());
        if (!arrivalChimed && reverseAt == null && level.isLoaded(station.sign()) && remaining.length() <= ARRIVAL_CHIME_DISTANCE
            && movement.distance >= remaining.length() - STOP_TOLERANCE) {
            return new Movement(movement.direction, movement.distance, movement.speedLimit, station);
        }
        return movement;
    }

    private RailRouting.Path authority(ServerLevel level, TrainVehicle trolley, RailRouting.Path leg) {
        // The stopping point is at the cab center. The route also needs room for the nose beyond it.
        return reverseAt == null ? leg : RailRouting.continueLined(level, leg, trolley.kind.length / 2 + 0.15);
    }

    private RailRouting.Search findRoute(ServerLevel level, RailNetwork.Position front, RailNetwork.@Nullable Position rear,
                                         List<RailRouting.Goal> goals, boolean eitherCab, double trainLength, double cabLength,
                                         List<RailOccupancy.Range> occupied) {
        var direct = findLeg(level, front, rear, goals, eitherCab, 0, cabLength, occupied);
        if (direct.path() != null || trainLength == 0) return direct;
        var reversal = findLeg(level, front, rear, goals, eitherCab, trainLength, cabLength, occupied);
        return reversal.path() != null ? reversal : combineUnloaded(direct, reversal);
    }

    private RailRouting.Search findLeg(ServerLevel level, RailNetwork.Position front, RailNetwork.@Nullable Position rear,
                                       List<RailRouting.Goal> goals, boolean eitherCab, double trainLength, double cabLength,
                                       List<RailOccupancy.Range> occupied) {
        if (!eitherCab) return search(level, travel > 0 ? front : rear, goals, trainLength, cabLength, occupied);
        var forward = search(level, front, goals, trainLength, cabLength, occupied);
        if (rear == null) {
            travel = 1;
            return forward;
        }
        var reverse = search(level, rear, goals, trainLength, cabLength, occupied);
        travel = reverse.length() + 1e-5 < forward.length() ? -1 : 1;
        if (forward.path() == null && reverse.path() == null) return combineUnloaded(forward, reverse);
        return travel > 0 ? forward : reverse;
    }

    private static RailRouting.Search search(ServerLevel level, RailNetwork.Position start, List<RailRouting.Goal> goals,
                                             double trainLength, double cabLength, List<RailOccupancy.Range> occupied) {
        return trainLength > 0 ? RailRouting.findWithReversal(level, start, goals, trainLength, cabLength, occupied)
            : RailRouting.findForService(level, start, goals, occupied);
    }

    private static RailRouting.Search combineUnloaded(RailRouting.Search first, RailRouting.Search second) {
        var unloaded = new LinkedHashSet<>(first.unloaded());
        unloaded.addAll(second.unloaded());
        return new RailRouting.Search(null, unloaded);
    }

    private void resetReversal() {
        reverseAt = null;
        returnChunks = Set.of();
        changedEnds = false;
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
        arrivalChimed = false;
        path = null;
        resetReversal();
        berths = null;
        nextSearch = 0;
        dwell = DWELL;
        status = "Stopped at " + station.name();
        updateTickets(level, trolley, Set.of());
    }

    private Movement unavailable(ServerLevel level, TrainVehicle trolley, String why) {
        status = why;
        path = null;
        if (!departed) stop(level, trolley, why);
        return Movement.STOP;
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

    private Movement movementAuthority(ServerLevel level, TrainVehicle trolley, RailRouting.Path remaining,
                                       double stopDistance) {
        double distance = 0;
        double speedLimit = TrainVehicle.TROLLEY_TOP_SPEED;
        double nose = trolley.kind.length / 2;
        var traffic = TrafficControl.get(level);
        var work = TrackProtection.activeWork(level);
        var own = trolley.loadedTrain(level);
        var lead = remaining.spans().getFirst();
        var nearby = trolley.getBoundingBox().move(lead.rail().point(lead.from()).subtract(trolley.position()))
            .inflate(LOOK_AHEAD + nose + 2);
        var occupied = level.getEntitiesOfClass(TrainVehicle.class, nearby, car -> !own.contains(car)).stream()
            .flatMap(car -> RailOccupancy.train(level, car).stream()).toList();
        double clearance = nose + TrainVehicle.AUTOMATIC_TRAIN_CLEARANCE;
        for (var span : remaining.spans()) {
            if (distance > LOOK_AHEAD) break;
            double occupiedAt = firstOccupied(level, span, occupied);
            double occupiedLimit = distance + occupiedAt - clearance;
            if (occupiedLimit < stopDistance) {
                stopDistance = occupiedLimit;
                status = "Waiting for clearance ahead";
            }
            var fresh = RailRouting.physical(level, span.key());
            if (fresh == null || TrackProtection.status(level, fresh, span.from(), span.to()) != TrackProtection.Status.OPEN
                || TrackProtection.worksOn(level, span, work)) {
                status = "Waiting for track to reopen";
                stopDistance = Math.min(stopDistance, distance - nose);
                break;
            }
            for (var encounter : traffic.encounters(level, span)) {
                var signal = encounter.device();
                double boundary = distance + Math.abs(encounter.distance() - span.from());
                if (!traffic.authorize(level, trolley, signal, remaining, work)) {
                    status = traffic.signalHold(level, trolley, signal);
                    return new Movement(travel, Math.max(0, Math.min(stopDistance, boundary - nose - 0.15)), speedLimit);
                }
                var aspect = traffic.aspect(signal.pos());
                if (boundary <= RESTRICTED_SPEED_LOOK_AHEAD
                    && (aspect == TrafficControl.Aspect.DIVERGING || aspect == TrafficControl.Aspect.APPROACH)) {
                    speedLimit = 0.10;
                }
            }
            if (distance < 4) {
                String obstruction = traffic.alignLocal(level, trolley,
                    new RailRouting.Span(fresh, span.from(), span.to(), span.direction()), changedEnds);
                if (!obstruction.isEmpty()) {
                    status = obstruction;
                    stopDistance = Math.min(stopDistance, distance - nose - 0.15);
                    break;
                }
            }
            distance += span.length();
        }
        return new Movement(travel, Math.max(0, stopDistance), speedLimit);
    }

    private static double firstOccupied(ServerLevel level, RailRouting.Span span, List<RailOccupancy.Range> occupied) {
        if (occupied.isEmpty()) return Double.POSITIVE_INFINITY;
        var range = RailOccupancy.exactRange(level, span);
        double first = Double.POSITIVE_INFINITY;
        for (var other : occupied) {
            if (!range.root().equals(other.root())) continue;
            if (range.route() != other.route()) {
                if (RailOccupancy.intersects(level, List.of(range), List.of(other))) return 0;
                continue;
            }
            if (other.last() <= range.first() || other.first() >= range.last()) continue;
            double entry = span.direction() > 0 ? other.first() - range.first() : range.last() - other.last();
            first = Math.min(first, Math.max(0, entry));
        }
        return first;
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

    void moved(ServerLevel level, Movement movement) {
        departed = true;
        if (arrivalChimed || movement.announcement == null) return;
        var speaker = StationDestinations.announcementOrigin(level, movement.announcement);
        level.playSound(null, speaker.x, speaker.y, speaker.z, Trainmod.STATION_CHIME.get(),
            net.minecraft.sounds.SoundSource.BLOCKS, 0.82f, 1);
        arrivalChimed = true;
    }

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
        saved = saved.named();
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
        arrivalChimed = input.getBooleanOr("ArrivalChimed", false);
        travel = input.getBooleanOr("Reversing", false) ? -1 : 1;
        reverseAt = input.read("TimetableReverseAt", RailRouting.Goal.CODEC).orElse(null);
        changedEnds = input.getBooleanOr("TimetableChangedEnds", false);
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
        output.putBoolean("ArrivalChimed", arrivalChimed);
        output.putBoolean("Reversing", travel < 0);
        if (reverseAt != null) output.store("TimetableReverseAt", RailRouting.Goal.CODEC, reverseAt);
        if (changedEnds) output.putBoolean("TimetableChangedEnds", true);
        output.store("TicketedRiders", RIDERS, riders);
    }
}
