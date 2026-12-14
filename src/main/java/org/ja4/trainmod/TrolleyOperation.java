package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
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
    private static final int DWELL = 8 * 20;
    private static final int MAX_FREIGHT_SURVEY_CHUNKS = 96;
    // One g in blocks per tick squared, for unbanked switch routes.
    private static final double TURNOUT_LATERAL_ACCELERATION = 9.80665 / (20 * 20);
    private static final double SERVICE_BRAKE = 0.0045;
    private static final double LOOK_AHEAD = TrainVehicle.TROLLEY_TOP_SPEED
        + TrainVehicle.TROLLEY_TOP_SPEED * TrainVehicle.TROLLEY_TOP_SPEED / (2 * SERVICE_BRAKE);
    private static final double BRAKE_RELEASE_SPEED = 0.025;
    // Match the slope of the service braking curve where the final brake release begins.
    private static final double BRAKE_RELEASE_DISTANCE = BRAKE_RELEASE_SPEED * (BRAKE_RELEASE_SPEED + SERVICE_BRAKE / 2) / SERVICE_BRAKE;
    private static final double STOP_TOLERANCE = 0.005;
    private static final double ARRIVAL_CHIME_DISTANCE = 8;
    private static final Codec<Map<UUID, UUID>> RIDERS = Codec.unboundedMap(UUIDUtil.STRING_CODEC, UUIDUtil.CODEC);

    private record PassingMove(UUID opponent, RailRouting.Goal refuge) {
        private static final Codec<PassingMove> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("opponent").forGetter(PassingMove::opponent),
            RailRouting.Goal.CODEC.fieldOf("refuge").forGetter(PassingMove::refuge)
        ).apply(i, PassingMove::new));
    }

    record Movement(int direction, double distance, double speedLimit, StationDestinations.@Nullable Stop announcement) {
        private static final Movement STOP = new Movement(0, 0, 0);

        Movement(int direction, double distance, double speedLimit) {
            this(direction, distance, speedLimit, null);
        }

        double nextSpeed(double speed, boolean powered) {
            return nextSpeed(speed, powered, 1);
        }

        double nextSpeed(double speed, boolean powered, double tractionMassFactor) {
            if (distance < STOP_TOLERANCE) return 0;
            // Leave room for service braking, then ease off the brake at walking speed.
            double release = BRAKE_RELEASE_SPEED + SERVICE_BRAKE / 2;
            double approach = distance < BRAKE_RELEASE_DISTANCE ? BRAKE_RELEASE_SPEED * distance / BRAKE_RELEASE_DISTANCE
                : Math.sqrt(release * release + 2 * SERVICE_BRAKE * (distance - BRAKE_RELEASE_DISTANCE)) - SERVICE_BRAKE / 2;
            double target = powered ? Math.min(speedLimit, approach) : 0;
            double current = Math.abs(speed);
            double acceleration = 0.68 * TrainVehicle.mainlineAcceleration(current, TrainVehicle.TROLLEY_ACCELERATION_REFERENCE_SPEED)
                * tractionMassFactor;
            double next = current + Math.clamp(target - current, -SERVICE_BRAKE, acceleration);
            return direction * Math.min(distance, Math.min(speedLimit, Math.min(approach, next)));
        }
    }

    private Timetable.@Nullable Route route;
    private @Nullable FreightRun freight;
    private int next;
    private int dwell;
    private int freightProbe;
    private String stationName = "";
    private boolean departed;
    private boolean arrivalChimed;
    private boolean running;
    private boolean automatic;
    private boolean crewAssigned;
    private final Map<UUID, UUID> riders = new HashMap<>();
    private final Set<Long> searchingChunks = new LinkedHashSet<>();
    private long nextSearch;
    private RailRouting.@Nullable Path path;
    private RailRouting.@Nullable Goal reverseAt;
    private @Nullable PassingMove passing;
    private @Nullable UUID trainBackingIntoSiding;
    private Set<Long> returnChunks = Set.of();
    private boolean changedEnds;
    private List<RailRouting.Goal> berths;
    private List<RailRouting.Goal> rearBerths;
    private int travel = 1;
    private String status = "";

    void install(Timetable.Route route, int start) {
        freight = null;
        crewAssigned = true;
        status = "";
        this.route = route.named().from(start);
        next = 0;
        dwell = 0;
        departed = false;
        arrivalChimed = false;
        travel = 1;
        path = null;
        resetReversal();
        berths = null;
        rearBerths = null;
        searchingChunks.clear();
    }

    void install(FreightSchedule.Route schedule) {
        route = null;
        freight = new FreightRun(schedule);
        crewAssigned = true;
        status = "";
    }

    boolean crewAssigned() { return crewAssigned; }

    boolean passengerService() { return route != null; }

    String serviceName() { return freight != null ? freight.route.name() : route == null ? "" : route.name(); }

    String freightDestination(ServerLevel level) {
        return freight != null && !freight.finished() && freight.site >= 0 ? freight.selected().name(level) : "";
    }

    boolean start(ServerLevel level, TrainVehicle trolley) {
        if (freight == null ? route == null || !route.closed() || !route.belongsTo(level) : !freight.route.usable(level))
            return false;
        if (freight != null) freight.restart(trolley.loadedTrain(level).stream().map(TrainVehicle::getUUID).toList());
        TrafficControl.get(level).cancelCabApproach(level, trolley);
        if (freight != null || next >= route.stops().size()) next = 0;
        running = true;
        automatic = true;
        crewAssigned = true;
        dwell = 0;
        departed = false;
        arrivalChimed = false;
        travel = 1;
        path = null;
        resetReversal();
        berths = null;
        rearBerths = null;
        status = "Preparing to depart";
        nextSearch = 0;
        freightProbe = 0;
        searchingChunks.clear();
        riders.clear();
        for (var car : trolley.loadedTrain(level)) for (var passenger : List.copyOf(car.getPassengers()))
            if (passenger instanceof Player player && (freight != null ? car == trolley : !car.hasGoldenRide(player) || car == trolley && trolley.roadLocomotive()))
                player.stopRiding();
        updateTickets(level, trolley, Set.of());
        return true;
    }

    boolean running() { return running; }

    boolean automatic() { return automatic; }

    Timetable.@Nullable Route installedRoute() { return route == null || route.stops().isEmpty() ? null : route; }

    boolean reversing() { return travel < 0; }

    void switchToManual(ServerLevel level, TrainVehicle trolley) {
        if (automatic) stop(level, trolley, "Service ended");
        else status = "Manual driving";
        automatic = false;
        crewAssigned = false;
    }

    void stop(ServerLevel level, TrainVehicle trolley, String why) {
        status = why;
        running = false;
        dwell = 0;
        path = null;
        resetReversal();
        berths = null;
        rearBerths = null;
        searchingChunks.clear();
        if (passengerService()) unload(level, trolley, why);
        TrafficControl.get(level).cancelCabApproach(level, trolley);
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

    @Nullable UUID nextScheduledStop() { return route != null && next < route.stops().size() ? route.stops().get(next) : null; }

    @Nullable UUID destination() { return running ? nextScheduledStop() : null; }

    private boolean recoverMissingStops(ServerLevel level, TrainVehicle train) {
        if (route == null) return false;
        var stations = StationDestinations.get(level);
        Timetable.Route recovered = null;
        for (var car : train.loadedTrain(level)) {
            var candidate = car.installedTimetable();
            if (car == train || candidate == null || !candidate.belongsTo(level) || !candidate.name().equals(route.name())
                || candidate.loop() != route.loop() || candidate.stops().size() != route.stops().size()) continue;
            boolean matches = true;
            for (int i = 0; i < route.stops().size(); i++) {
                var old = route.stops().get(i);
                var replacement = candidate.stops().get(i);
                if (stations.byId(replacement) == null || stations.byId(old) != null && !old.equals(replacement)) {
                    matches = false;
                    break;
                }
            }
            if (!matches) continue;
            if (recovered != null && !recovered.equals(candidate)) return false;
            recovered = candidate;
        }
        if (recovered == null) return false;
        route = recovered;
        train.shareTimetableProgress(level, route, next);
        return true;
    }

    void followTimetableProgress(Timetable.Route active, int next) {
        if (!automatic && active.equals(route)) this.next = next;
    }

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
        if (!running && crewAssigned && status.isEmpty() && !serviceName().isEmpty()) return "Ready to start " + serviceName();
        return status.isEmpty() ? "Preparing the train" : status;
    }

    void held(String reason) { if (running && dwell == 0) status = reason; }

    Movement movement(ServerLevel level, TrainVehicle trolley, RailNetwork.Position front,
                      RailNetwork.@Nullable Position rear, double trainLength) {
        if (!running) return Movement.STOP;
        if (freight != null) return rear == null ? Movement.STOP : freightMovement(level, trolley, front, rear, trainLength, freight);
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
        if (trainBackingIntoSiding != null) {
            if (level.getEntity(trainBackingIntoSiding) instanceof TrainVehicle other
                && other.backingIntoSidingFor(level, trolley.getUUID())) {
                status = "Waiting for the opposing train to clear the main track";
                return Movement.STOP;
            }
            trainBackingIntoSiding = null;
        }
        var station = StationDestinations.get(level).byId(destination);
        if (station == null && recoverMissingStops(level, trolley)) {
            station = StationDestinations.get(level).byId(nextScheduledStop());
            path = null;
            berths = null;
            rearBerths = null;
            nextSearch = 0;
        }
        if (station == null) return unavailable(level, trolley,
            route.name() + " stop " + (next + 1) + " is missing. Reinstall the updated timetable.");
        if (berths == null) {
            // Recheck the platform after the station's chunk loads.
            if (level.isLoaded(station.sign())) {
                berths = StationDestinations.berths(level, station, trolley.automaticEndLength(level, 1), trainLength);
                rearBerths = trolley.roadLocomotive()
                    ? StationDestinations.berths(level, station, trolley.automaticEndLength(level, -1), trainLength) : berths;
                path = null;
                nextSearch = 0;
            }
        }
        var goals = berths == null ? List.of(new RailRouting.Goal(new RailRouting.Key(station.rail(), station.route()), station.distance(), 0)) : berths;
        var frontGoals = goals;
        var rearGoals = rearBerths == null ? goals : rearBerths;
        if (passing != null) return passingMovement(level, trolley, front, rear, frontGoals, rearGoals, trainLength);
        boolean canChangeDirection = path == null && !departed && reverseAt == null && !changedEnds;
        var cursor = travel > 0 ? front : rear;
        if (reverseAt != null && atGoal(level, cursor, List.of(reverseAt))) {
            if (trolley.trafficSpeed() == 0 && rear != null) {
                TrafficControl.get(level).changeServiceEnds(level, trolley);
                travel = -travel;
                reverseAt = null;
                changedEnds = true;
                path = null;
                nextSearch = 0;
                status = "Changing ends for " + station.name();
            }
            return Movement.STOP;
        }
        if (reverseAt == null && trolley.trafficSpeed() == 0
            && ((canChangeDirection || travel > 0) && atGoal(level, front, frontGoals)
                || (canChangeDirection || travel < 0) && atGoal(level, rear, rearGoals))) {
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
            var dispatch = TrafficControl.get(level);
            var occupied = dispatch.occupiedRoutes(level, trolley);
            var plan = trolley.roadLocomotive() && rear != null
                ? dispatch.planFromEitherEnd(level, trolley, front, rear, travel, canChangeDirection,
                    reverseAt == null ? frontGoals : routeGoals, reverseAt == null ? rearGoals : routeGoals, reversalLength, occupied)
                : dispatch.planService(level, trolley, front, rear, travel, canChangeDirection, routeGoals, reversalLength, occupied);
            var result = plan.search();
            if (result.path() == null && !occupied.isEmpty()) {
                // A train with no clear alternative can still approach its next signal and wait for traffic.
                plan = trolley.roadLocomotive() && rear != null
                    ? dispatch.planFromEitherEnd(level, trolley, front, rear, travel, canChangeDirection,
                        reverseAt == null ? frontGoals : routeGoals, reverseAt == null ? rearGoals : routeGoals, reversalLength, List.of())
                    : dispatch.planService(level, trolley, front, rear, travel, canChangeDirection, routeGoals, reversalLength, List.of());
                result = plan.search();
                if (result.path() != null && plan.direction() == travel && reverseAt == null
                    && trolley.stoppedTimetableService() != null
                    && beginPassing(level, trolley, cursor, travel > 0 ? rear : front, result.path())) {
                    return passingMovement(level, trolley, front, rear, frontGoals, rearGoals, trainLength);
                }
            }
            if (result.path() == null && remaining == null && trolley.trafficSpeed() == 0) {
                var recovered = trolley.roadLocomotive() ? null : dispatch.recoverServiceAlignment(level, trolley, front, rear, travel,
                    canChangeDirection, routeGoals, reversalLength);
                if (recovered != null) {
                    plan = recovered;
                    result = recovered.search();
                }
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
                if (dispatch.serviceRouteExists(level, trolley, front, rear, travel, canChangeDirection,
                    reverseAt == null ? frontGoals : routeGoals, reverseAt == null ? rearGoals : routeGoals, reversalLength)) {
                    status = "Waiting for dispatch to line a route to " + station.name();
                    return Movement.STOP;
                }
                return unavailable(level, trolley, (rear == null ? "No forward route to " : "No route to ") + station.name());
            }
            if (result.path() != null) {
                travel = plan.direction();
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
            }
        }
        if (remaining.length() < STOP_TOLERANCE) {
            if (reverseAt == null && berths != null && trolley.trafficSpeed() == 0) arrive(level, trolley, station);
            return Movement.STOP;
        }
        status = reverseAt == null ? "Heading to " + station.name() : "Pulling clear of the turnout to reverse for " + station.name();
        var authority = authority(level, trolley, remaining);
        TrafficControl.get(level).prepareServiceRoute(level, trolley, authority, changedEnds);
        var movement = movementAuthority(level, trolley, authority, remaining.length());
        if (!arrivalChimed && reverseAt == null && level.isLoaded(station.sign()) && remaining.length() <= ARRIVAL_CHIME_DISTANCE
            && movement.distance >= remaining.length() - STOP_TOLERANCE) {
            return new Movement(movement.direction, movement.distance, movement.speedLimit, station);
        }
        return movement;
    }

    private boolean beginPassing(ServerLevel level, TrainVehicle train, RailNetwork.@Nullable Position leading,
                                 RailNetwork.@Nullable Position backing, RailRouting.Path ahead) {
        if (leading == null || backing == null) return false;
        var dispatch = TrafficControl.get(level);
        for (var entity : level.getAllEntities()) {
            if (!(entity instanceof TrainVehicle other) || other == train) continue;
            var service = other.stoppedTimetableService();
            if (service == null || service.passing != null || service.reverseAt != null || service.dwell > 0) continue;
            var opponent = other.serviceEnd(level, service.travel);
            if (!facesOn(ahead, opponent)) continue;
            var opposingPath = service.remainder(opponent);
            if (opposingPath == null || !facesOn(opposingPath, leading)) continue;
            var refuge = dispatch.passingRefuge(level, train, backing, -travel, opposingPath);
            if (refuge == null) return false;
            var otherBacking = other.serviceEnd(level, -service.travel);
            var alternate = otherBacking == null ? null : dispatch.passingRefuge(level, other, otherBacking, -service.travel, ahead);
            if (alternate != null && (alternate.length() < refuge.length() - 1e-5
                || Math.abs(alternate.length() - refuge.length()) <= 1e-5 && other.getUUID().compareTo(train.getUUID()) < 0)) return false;
            var last = refuge.spans().getLast();
            passing = new PassingMove(other.getUUID(), new RailRouting.Goal(last.key(), last.to(), last.direction()));
            service.trainBackingIntoSiding = train.getUUID();
            dispatch.cancelCabApproach(level, other);
            dispatch.changeServiceEnds(level, train);
            travel = -travel;
            path = refuge;
            updateTickets(level, train, refuge.chunks());
            return true;
        }
        return false;
    }

    boolean backingIntoSidingFor(ServerLevel level, TrainVehicle train, UUID opponent) {
        return passing != null && passing.opponent.equals(opponent)
            && (train.trafficSpeed() != 0 || !atGoal(level, train.serviceEnd(level, travel), List.of(passing.refuge)));
    }

    private static boolean facesOn(RailRouting.Path path, RailNetwork.@Nullable Position train) {
        if (train == null) return false;
        double distance = 0;
        for (var span : path.spans()) {
            if (distance > TrafficControl.DISPATCH_LOOKAHEAD) break;
            if (span.key().equals(RailRouting.Key.of(train.rail())) && span.direction() != train.forward()) {
                double at = span.rail().project(train.point());
                if (span.contains(at) && distance + Math.abs(at - span.from()) <= TrafficControl.DISPATCH_LOOKAHEAD) return true;
            }
            distance += span.length();
        }
        return false;
    }

    private Movement passingMovement(ServerLevel level, TrainVehicle train, RailNetwork.Position front,
                                     RailNetwork.@Nullable Position rear, List<RailRouting.Goal> frontGoals,
                                     List<RailRouting.Goal> rearGoals, double length) {
        var cursor = travel > 0 ? front : rear;
        if (cursor == null || rear == null) return Movement.STOP;
        var dispatch = TrafficControl.get(level);
        long now = level.getGameTime();
        if (atGoal(level, cursor, List.of(passing.refuge))) {
            status = "Waiting in the siding for the opposing train";
            if (now < nextSearch || train.trafficSpeed() != 0) return Movement.STOP;
            nextSearch = now + 10;
            var clear = dispatch.planFromEitherEnd(level, train, front, rear, -travel, false,
                frontGoals, rearGoals, length, dispatch.occupiedRoutes(level, train)).search().path();
            if (clear == null) return Movement.STOP;
            if (level.getEntity(passing.opponent) instanceof TrainVehicle opponent) {
                var other = opponent.loadedTrain(level).stream().flatMap(car -> RailOccupancy.train(level, car).stream()).toList();
                var route = clear.spans().stream().map(span -> RailOccupancy.exactRange(level, span)).toList();
                if (RailOccupancy.intersects(level, route, other)) return Movement.STOP;
            }
            dispatch.changeServiceEnds(level, train);
            travel = -travel;
            path = clear;
            passing = null;
            changedEnds = false;
            nextSearch = 0;
            updateTickets(level, train, clear.chunks());
            return Movement.STOP;
        }
        var remaining = remainder(cursor);
        if (remaining == null && now >= nextSearch) {
            nextSearch = now + 10;
            var goals = List.of(passing.refuge);
            path = dispatch.planFromEitherEnd(level, train, front, rear, travel, false,
                goals, goals, 0, dispatch.occupiedRoutes(level, train)).search().path();
            if (path != null) updateTickets(level, train, path.chunks());
            remaining = path;
        }
        if (remaining == null) {
            status = "Waiting for the route into the siding";
            return Movement.STOP;
        }
        status = "Backing into a siding to clear an opposing train";
        var authority = RailRouting.continueLined(level, remaining, train.automaticEndLength(level, travel) / 2 + 0.15);
        dispatch.prepareServiceRoute(level, train, authority, true);
        return movementAuthority(level, train, authority, remaining.length());
    }

    private record FreightBerth(FreightSchedule.Site site, CargoStation.@Nullable Machine machine,
                                RailNetwork.Position marker, List<TrainVehicle> cars) {
        TrainVehicle car(int index) { return cars.get(index); }
    }

    private @Nullable FreightBerth freightBerth(ServerLevel level, FreightSchedule.Site site, FreightSchedule.Step step,
                                               List<TrainVehicle> consist, TrainVehicle engine, @Nullable BlockPos equipment) {
        if (equipment == null && site.sign().isPresent()) {
            var stop = freightStop(level, site);
            if (step.waitFor() != FreightSchedule.Wait.TIMED || stop == null) return null;
            var rail = RailRouting.physical(level, stop.key());
            return rail == null ? null : new FreightBerth(site, null,
                new RailNetwork.Position(rail, stop.distance(), 1), List.of(engine));
        }
        if (!(level.getBlockEntity(equipment == null ? site.pos() : equipment) instanceof CargoStation.Machine machine)) return null;
        return freightBerth(level, site, step, consist, machine);
    }

    private @Nullable FreightBerth freightBerth(ServerLevel level, FreightSchedule.Site site, FreightSchedule.Step step,
                                               List<TrainVehicle> consist, CargoStation.Machine machine) {
        if (machine.loading() != step.loading() || !machine.canTransferAt(level)) return null;
        var spot = machine.freightSpot(level);
        if (spot == null) return null;
        var cars = consist.stream().filter(car -> machine.canSpot(level, spot, car)).toList();
        return cars.isEmpty() ? null : new FreightBerth(site, machine, spot, cars);
    }

    private static StationDestinations.@Nullable Stop freightStop(ServerLevel level, FreightSchedule.Site site) {
        var stop = StationDestinations.get(level).at(site.pos());
        return stop != null && site.sign().filter(stop.id()::equals).isPresent() ? stop : null;
    }

    private Movement freightMovement(ServerLevel level, TrainVehicle train, RailNetwork.Position front,
                                     RailNetwork.Position rear, double length, FreightRun run) {
        if (!run.route.dimension().equals(level.dimension().identifier()) || run.finished()) {
            stop(level, train, run.finished() ? "Freight service finished" : "Freight schedule belongs to another dimension");
            return Movement.STOP;
        }
        if (TrolleyTickets.restoring(level, train.getUUID())) return Movement.STOP;
        var cars = train.loadedTrain(level);
        if (!run.consist.equals(cars.stream().map(TrainVehicle::getUUID).toList())) {
            stopAndReleaseControl(level, train, "Freight consist changed. Check the train before restarting.");
            return Movement.STOP;
        }
        var now = level.getGameTime();
        if (run.site >= 0 && run.selected().sign().isPresent() && !run.resolved && !run.committed) run.resetVisit();
        if (run.site < 0) {
            if (now < nextSearch) return Movement.STOP;
            nextSearch = now + 10;
            var plan = selectFreightSite(level, train, front, rear, length, run, cars);
            if (plan == null) return Movement.STOP;
            acceptFreightPath(level, train, plan, run);
        }
        var site = run.selected();
        if (!run.committed && (run.abandoning || level.isLoaded(site.pos()) && site.redstone() && !level.hasNeighborSignal(site.pos()))) {
            run.abandoning = true;
            status = "Service request withdrawn at " + site.name(level);
            if (train.trafficSpeed() != 0) {
                var remaining = remainder(travel > 0 ? front : rear);
                if (remaining == null) return Movement.STOP;
                var authority = movementAuthority(level, train, authority(level, train, remaining), remaining.length());
                return new Movement(travel, authority.distance(), 0);
            }
            run.resetVisit();
            clearFreightPath(level, train);
            nextSearch = 0;
            return Movement.STOP;
        }
        if (!level.isLoaded(site.pos()) || run.machine != null && !level.isLoaded(run.machine)) {
            var chunks = freightChunks(site);
            if (run.machine != null) chunks.add(ChunkPos.containing(run.machine).pack());
            updateTickets(level, train, chunks);
            status = "Checking freight berth " + site.name(level);
            return Movement.STOP;
        }
        var berth = freightBerth(level, site, run.current(), cars, train, run.machine);
        if (berth == null || run.spot >= berth.cars().size()) {
            if (run.committed) {
                status = "Freight berth changed. Check " + site.name(level);
            } else {
                run.abandoning = true;
            }
            return Movement.STOP;
        }
        if (reverseAt != null && atGoal(level, travel > 0 ? front : rear, List.of(reverseAt))) {
            if (train.trafficSpeed() == 0) {
                TrafficControl.get(level).changeServiceEnds(level, train);
                travel = -travel;
                changedEnds = true;
                reverseAt = null;
                path = null;
                nextSearch = 0;
            }
            return Movement.STOP;
        }
        var car = berth.car(run.spot);
        var position = car.cursor();
        boolean atSpot = position != null && position.point().distanceToSqr(berth.marker.point()) < STOP_TOLERANCE * STOP_TOLERANCE;
        if (reverseAt == null && train.trafficSpeed() == 0 && atSpot) {
            run.committed = true;
            workFreightBerth(level, train, run, berth, car);
            return Movement.STOP;
        }
        if (run.elapsed >= 0) {
            status = "Freight car no longer aligned at " + site.name(level);
            return Movement.STOP;
        }
        var remaining = remainder(travel > 0 ? front : rear);
        if (remaining == null && now >= nextSearch) {
            nextSearch = now + 10;
            var dispatch = TrafficControl.get(level);
            var plan = freightPlan(level, train, front, rear, length, berth, run.spot, dispatch.occupiedRoutes(level, train));
            if (plan.search().path() == null && plan.search().unloaded().isEmpty())
                plan = freightPlan(level, train, front, rear, length, berth, run.spot, List.of());
            if (plan.search().path() == null) {
                var chunks = freightChunks(site);
                addSearchChunks(chunks, plan.search().unloaded());
                updateTickets(level, train, chunks);
                status = "Waiting for a route to " + site.name(level);
                return Movement.STOP;
            }
            acceptFreightPath(level, train, plan, run);
            remaining = plan.search().path();
        }
        if (remaining == null) return Movement.STOP;
        status = "Heading to " + site.name(level);
        var authority = authority(level, train, remaining);
        TrafficControl.get(level).prepareServiceRoute(level, train, authority, changedEnds);
        return movementAuthority(level, train, authority, remaining.length());
    }

    private TrafficControl.@Nullable ServicePlan selectFreightSite(ServerLevel level, TrainVehicle train, RailNetwork.Position front,
                                                                  RailNetwork.Position rear, double length, FreightRun run,
                                                                  List<TrainVehicle> cars) {
        var occupied = TrafficControl.get(level).occupiedRoutes(level, train);
        String missingEquipment = "";
        boolean noCars = false;
        for (; freightProbe < run.current().sites().size(); freightProbe++) {
            int candidate = run.candidate(freightProbe);
            var site = run.current().sites().get(candidate);
            var chunks = freightChunks(site);
            if (surveyFreight(level, train, chunks)) return null;
            if (level.isLoaded(site.pos()) && (!site.redstone() || level.hasNeighborSignal(site.pos()))) {
                var berths = new ArrayList<FreightBerth>();
                var stop = freightStop(level, site);
                if (stop != null && stop.trackLocation()) {
                    var rail = RailRouting.physical(level, stop.key());
                    if (rail == null) continue;
                    var survey = NamedCargoTrack.survey(level, stop, rail);
                    boolean siteNeedsCar = cars.size() == 1 && survey.machines().stream()
                        .anyMatch(machine -> machine.loading() == run.current().loading());
                    noCars |= siteNeedsCar;
                    for (var machine : survey.machines()) {
                        var berth = freightBerth(level, site, run.current(), cars, machine);
                        if (berth != null) berths.add(berth);
                    }
                    if (berths.isEmpty() && !siteNeedsCar && surveyFreight(level, train, survey.unloaded())) return null;
                    if (survey.machines().isEmpty()) {
                        var marker = freightBerth(level, site, run.current(), cars, train, null);
                        if (marker != null) berths.add(marker);
                    }
                    if (berths.isEmpty()) missingEquipment = stop.name();
                } else {
                    if (cars.size() == 1 && site.sign().isEmpty()
                        && level.getBlockEntity(site.pos()) instanceof CargoStation.Machine machine
                        && machine.loading() == run.current().loading()) noCars = true;
                    var berth = freightBerth(level, site, run.current(), cars, train, null);
                    if (berth != null) berths.add(berth);
                }
                for (var berth : berths) {
                    if (surveyFreight(level, train, freightLeadChunks(berth, length))) return null;
                    var plan = freightPlan(level, train, front, rear, length, berth, 0, occupied);
                    if (plan.search().path() != null) {
                        run.site = candidate;
                        run.machine = berth.machine == null ? null : berth.machine.getBlockPos();
                        run.resolved = true;
                        freightProbe = 0;
                        searchingChunks.clear();
                        return plan;
                    }
                    if (surveyFreight(level, train, plan.search().unloaded())) return null;
                }
            }
            searchingChunks.clear();
        }
        freightProbe = 0;
        updateTickets(level, train, Set.of());
        if (noCars) {
            stopAndReleaseControl(level, train, "No freight car coupled. Couple a car, then start service again.");
        } else {
            status = missingEquipment.isEmpty() ? "Waiting for an available " + (run.current().loading() ? "pickup" : "dropoff") + " site"
                : "Waiting for a compatible " + (run.current().loading() ? "loader" : "unloader") + " on " + missingEquipment;
        }
        return null;
    }

    void stopForConsistChange(ServerLevel level, TrainVehicle train) {
        stopAndReleaseControl(level, train, "Train consist changed. Start service again.");
    }

    private void stopAndReleaseControl(ServerLevel level, TrainVehicle train, String reason) {
        stop(level, train, reason);
        automatic = false;
    }

    private boolean surveyFreight(ServerLevel level, TrainVehicle train, Set<Long> chunks) {
        for (long chunk : chunks) {
            if (searchingChunks.size() >= MAX_FREIGHT_SURVEY_CHUNKS) break;
            if (!level.areEntitiesLoaded(chunk)) searchingChunks.add(chunk);
        }
        if (searchingChunks.stream().allMatch(level::areEntitiesLoaded)) return false;
        updateTickets(level, train, searchingChunks);
        status = "Checking track and freight requests";
        return true;
    }

    private static Set<Long> freightLeadChunks(FreightBerth berth, double length) {
        var chunks = freightChunks(berth.site);
        if (berth.machine != null) chunks.add(ChunkPos.containing(berth.machine.getBlockPos()).pack());
        var direction = berth.marker.tangent();
        for (int offset = 8; offset < length + 12; offset += 8) {
            for (int sign : new int[]{1, -1}) {
                var point = berth.marker.point().add(direction.scale(offset * sign));
                chunks.add(ChunkPos.pack(net.minecraft.util.Mth.floor(point.x) >> 4, net.minecraft.util.Mth.floor(point.z) >> 4));
            }
        }
        return chunks;
    }

    private TrafficControl.ServicePlan freightPlan(ServerLevel level, TrainVehicle train, RailNetwork.Position front,
                                                  RailNetwork.Position rear, double length, FreightBerth berth, int index,
                                                  List<RailOccupancy.Range> occupied) {
        var car = berth.car(index);
        var ahead = reverseAt == null ? train.freightGoals(level, berth.marker, car, 1) : List.of(reverseAt);
        var behind = reverseAt == null ? train.freightGoals(level, berth.marker, car, -1) : List.of(reverseAt);
        return TrafficControl.get(level).planFromEitherEnd(level, train, front, rear, travel, train.trafficSpeed() == 0 && !changedEnds && reverseAt == null,
            ahead, behind, reverseAt == null && !changedEnds ? length : 0, occupied);
    }

    private void workFreightBerth(ServerLevel level, TrainVehicle train, FreightRun run, FreightBerth berth, TrainVehicle car) {
        var step = run.current();
        int limit = step.seconds() * 20;
        if (!car.stationaryForTransfer(level)) return;
        if (run.elapsed < limit) run.elapsed = Math.max(0, run.elapsed) + 1;
        boolean complete = step.waitFor() == FreightSchedule.Wait.TIMED ? run.elapsed >= limit
            : berth.machine != null && berth.machine.freightDone(car, step.waitFor());
        boolean timedOut = limit > 0 && run.elapsed >= limit;
        status = "Servicing " + berth.site.name(level) + " · car " + (run.spot + 1) + "/" + berth.cars.size();
        if (berth.machine != null && car.rotaryAt(berth.machine.getBlockPos())) return;
        if (!complete && !(timedOut && step.departOnTimeout())) {
            if (timedOut) status = "Freight wait timed out at " + berth.site.name(level);
            return;
        }
        if (++run.spot == berth.cars.size()) run.completeVisit();
        run.elapsed = -1;
        clearFreightPath(level, train);
        nextSearch = 0;
    }

    private void acceptFreightPath(ServerLevel level, TrainVehicle train, TrafficControl.ServicePlan plan, FreightRun run) {
        if (travel != plan.direction() && departed) TrafficControl.get(level).changeServiceEnds(level, train);
        travel = plan.direction();
        path = plan.search().path();
        var berth = freightBerth(level, run.selected(), run.current(), train.loadedTrain(level), train, run.machine);
        var chunks = berth == null ? freightChunks(run.selected()) : freightLeadChunks(berth, train.consistLength(level));
        addSearchChunks(chunks, path.chunks());
        if (plan.search().afterReversal() != null) {
            var last = path.spans().getLast();
            reverseAt = new RailRouting.Goal(last.key(), last.to(), last.direction());
            addSearchChunks(chunks, plan.search().afterReversal().chunks());
        }
        updateTickets(level, train, chunks);
    }

    private void clearFreightPath(ServerLevel level, TrainVehicle train) {
        TrafficControl.get(level).changeServiceEnds(level, train);
        path = null;
        resetReversal();
        departed = false;
        searchingChunks.clear();
        if (freight != null && freight.site >= 0) {
            var berth = freightBerth(level, freight.selected(), freight.current(), train.loadedTrain(level), train, freight.machine);
            updateTickets(level, train, berth == null ? freightChunks(freight.selected()) : freightLeadChunks(berth, train.consistLength(level)));
        } else updateTickets(level, train, Set.of());
    }

    private static Set<Long> freightChunks(FreightSchedule.Site site) {
        Set<Long> chunks = new LinkedHashSet<>();
        int x = site.pos().getX() >> 4;
        int z = site.pos().getZ() >> 4;
        chunks.add(ChunkPos.pack(x, z));
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) chunks.add(ChunkPos.pack(x + dx, z + dz));
        return chunks;
    }

    private static void addSearchChunks(Set<Long> requested, Set<Long> more) {
        for (long chunk : more) {
            if (requested.size() >= TrolleyTickets.MAX_CHUNKS) return;
            requested.add(chunk);
        }
    }

    private RailRouting.Path authority(ServerLevel level, TrainVehicle trolley, RailRouting.Path leg) {
        // The stopping point is at the cab center. The route also needs room for the nose beyond it.
        return reverseAt == null && !trolley.roadLocomotive() ? leg
            : RailRouting.continueLined(level, leg, trolley.automaticEndLength(level, travel) / 2 + 0.15);
    }

    private void resetReversal() {
        reverseAt = null;
        passing = null;
        trainBackingIntoSiding = null;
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
        if (trolley.roadLocomotive()) TrafficControl.get(level).changeServiceEnds(level, trolley);
        boolean finalStop = ++next >= route.stops().size();
        for (var car : trolley.loadedTrain(level)) for (var passenger : List.copyOf(car.getPassengers())) {
            if (station.id().equals(riders.get(passenger.getUUID()))) passenger.stopRiding();
        }
        if (finalStop) {
            unload(level, trolley, "Terminus: " + stationName);
            // The final stop is also the first stop of the next circuit, with one dwell for both.
            if (route.loop()) next = 1;
        }
        trolley.shareTimetableProgress(level, route, next);
        departed = false;
        arrivalChimed = false;
        path = null;
        resetReversal();
        berths = null;
        rearBerths = null;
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
        double nose = trolley.automaticEndLength(level, travel) / 2;
        double lookAhead = LOOK_AHEAD + nose + TrainVehicle.AUTOMATIC_TRAIN_CLEARANCE;
        var traffic = TrafficControl.get(level);
        var work = TrackProtection.activeWork(level);
        var own = trolley.loadedTrain(level);
        double speedLimit = occupiedTurnoutSpeed(level, own);
        var lead = remaining.spans().getFirst();
        var nearby = trolley.getBoundingBox().move(lead.rail().point(lead.from()).subtract(trolley.position()))
            .inflate(lookAhead + 2);
        var occupied = level.getEntitiesOfClass(TrainVehicle.class, nearby, car -> !own.contains(car)).stream()
            .flatMap(car -> RailOccupancy.train(level, car).stream()).toList();
        double clearance = nose + TrainVehicle.AUTOMATIC_TRAIN_CLEARANCE;
        for (var span : remaining.spans()) {
            if (distance > lookAhead) break;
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
            if (level.getBlockState(fresh.root()).getBlock() instanceof TrackBlock.Turnout) {
                var bend = fresh.path().horizontalBend();
                var range = RailOccupancy.exactRange(level, span);
                if (bend.peakCurvature() > 0 && range.last() >= bend.start() && range.first() <= bend.end()) {
                    double entry = span.direction() > 0 ? bend.start() - range.first() : range.last() - bend.end();
                    speedLimit = Math.min(speedLimit,
                        turnoutApproachSpeed(turnoutSpeed(bend), distance + Math.max(0, entry) - nose));
                }
            }
            for (var encounter : traffic.encounters(level, span)) {
                var signal = encounter.device();
                double boundary = distance + Math.abs(encounter.distance() - span.from());
                if (boundary < nose - 1e-5) continue;
                if (!traffic.signalAllows(trolley, signal, level)) {
                    status = traffic.signalHold(level, trolley, signal);
                    return new Movement(travel, Math.max(0, Math.min(stopDistance, boundary - nose - 0.15)), speedLimit);
                }
            }
            if (distance < 4 && !traffic.canFollow(level, trolley,
                new RailRouting.Span(fresh, span.from(), span.to(), span.direction()))) {
                status = "Waiting for the dispatcher to line the route";
                stopDistance = Math.min(stopDistance, distance - nose - 0.15);
                break;
            }
            distance += span.length();
        }
        return new Movement(travel, Math.max(0, stopDistance), speedLimit);
    }

    private static double occupiedTurnoutSpeed(ServerLevel level, List<TrainVehicle> train) {
        double speedLimit = TrainVehicle.TROLLEY_TOP_SPEED;
        for (var car : train) {
            var cursor = car.cursor();
            if (cursor == null) continue;
            for (var range : RailOccupancy.footprint(level, cursor, car.stockLength() / 2)) {
                if (!(level.getBlockState(range.root()).getBlock() instanceof TrackBlock.Turnout)) continue;
                var rail = RailRouting.physical(level, new RailRouting.Key(range.root(), range.route()));
                if (rail == null) continue;
                var bend = rail.path().horizontalBend();
                if (range.last() >= bend.start() && range.first() <= bend.end()) {
                    speedLimit = Math.min(speedLimit, turnoutSpeed(bend));
                }
            }
        }
        return speedLimit;
    }

    static double turnoutSpeed(TrackGeometry.HorizontalBend bend) {
        return Math.sqrt(TURNOUT_LATERAL_ACCELERATION / bend.peakCurvature());
    }

    static double turnoutApproachSpeed(double crossingSpeed, double distance) {
        double entry = crossingSpeed + SERVICE_BRAKE / 2;
        // Reserve a full tick at crossing speed so a movement that enters the bend respects the limit.
        double brakingDistance = Math.max(0, distance - crossingSpeed);
        return Math.sqrt(entry * entry + 2 * SERVICE_BRAKE * brakingDistance) - SERVICE_BRAKE / 2;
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
        var schedule = input.read("FreightSchedule", FreightSchedule.Route.CODEC).orElse(null);
        if (schedule != null && !schedule.steps().isEmpty()) {
            freight = new FreightRun(schedule);
            freight.load(input);
            running = input.getBooleanOr("ServiceRunning", false);
            automatic = input.getBooleanOr("Automatic", running);
            crewAssigned = input.getBooleanOr("CrewAssigned", true);
            travel = input.getBooleanOr("Reversing", false) ? -1 : 1;
            status = input.getStringOr("ServiceStatus", "");
            reverseAt = input.read("TimetableReverseAt", RailRouting.Goal.CODEC).orElse(null);
            changedEnds = input.getBooleanOr("TimetableChangedEnds", false);
            return;
        }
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
        crewAssigned = input.getBooleanOr("CrewAssigned", true);
        dwell = Math.clamp(input.getIntOr("Dwell", 0), 0, DWELL);
        stationName = input.getStringOr("StationName", "the station");
        status = input.getStringOr("ServiceStatus", "");
        departed = input.getBooleanOr("Departed", false);
        arrivalChimed = input.getBooleanOr("ArrivalChimed", false);
        travel = input.getBooleanOr("Reversing", false) ? -1 : 1;
        reverseAt = input.read("TimetableReverseAt", RailRouting.Goal.CODEC).orElse(null);
        changedEnds = input.getBooleanOr("TimetableChangedEnds", false);
        passing = input.read("TimetablePassing", PassingMove.CODEC).orElse(null);
        trainBackingIntoSiding = input.read("TimetableYieldingTrain", UUIDUtil.CODEC).orElse(null);
        riders.putAll(input.read("TicketedRiders", RIDERS).orElse(Map.of()));
    }

    void save(ValueOutput output) {
        if (route == null && freight == null) return;
        if (freight != null) freight.save(output);
        else output.store("Timetable", Timetable.Route.CODEC, route);
        output.putInt("NextStop", next);
        output.putBoolean("ServiceRunning", running);
        output.putBoolean("Automatic", automatic);
        output.putBoolean("CrewAssigned", crewAssigned);
        output.putInt("Dwell", dwell);
        output.putString("StationName", stationName);
        output.putString("ServiceStatus", status);
        output.putBoolean("Departed", departed);
        output.putBoolean("ArrivalChimed", arrivalChimed);
        output.putBoolean("Reversing", travel < 0);
        if (reverseAt != null) output.store("TimetableReverseAt", RailRouting.Goal.CODEC, reverseAt);
        if (changedEnds) output.putBoolean("TimetableChangedEnds", true);
        if (passing != null) output.store("TimetablePassing", PassingMove.CODEC, passing);
        if (trainBackingIntoSiding != null) output.store("TimetableYieldingTrain", UUIDUtil.CODEC, trainBackingIntoSiding);
        output.store("TicketedRiders", RIDERS, riders);
    }
}
