package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import org.jspecify.annotations.Nullable;

final class TrafficControl extends SavedData {
    enum Aspect {
        STOP(0xf34236, false), APPROACH(0xffce39, false), ADVANCE_APPROACH(0xffce39, true),
        CLEAR(0x60ec81, false), DIVERGING(0x60ec81, true);

        final int color;
        final boolean flashing;

        Aspect(int color, boolean flashing) {
            this.color = color;
            this.flashing = flashing;
        }
    }

    record Tower(UUID id, BlockPos pos, String name, boolean manual, boolean removed) {
        static final Codec<Tower> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Tower::id),
            BlockPos.CODEC.fieldOf("pos").forGetter(Tower::pos),
            Codec.STRING.fieldOf("name").forGetter(Tower::name),
            Codec.BOOL.fieldOf("manual").forGetter(Tower::manual),
            Codec.BOOL.optionalFieldOf("removed", false).forGetter(Tower::removed)
        ).apply(i, Tower::new));
    }

    record Device(UUID id, BlockPos pos, UUID tower, BlockPos rail, int route, int direction, double distance) {
        static final Codec<Device> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Device::id),
            BlockPos.CODEC.fieldOf("pos").forGetter(Device::pos),
            UUIDUtil.CODEC.fieldOf("tower").forGetter(Device::tower),
            BlockPos.CODEC.fieldOf("rail").forGetter(Device::rail),
            Codec.INT.fieldOf("route").forGetter(Device::route),
            Codec.INT.fieldOf("direction").forGetter(Device::direction),
            Codec.DOUBLE.fieldOf("distance").forGetter(Device::distance)
        ).apply(i, Device::new));

        boolean signal() { return direction != 0; }
        RailRouting.Key key() { return new RailRouting.Key(rail, route); }
    }

    record Snapshot(long revision, Tower tower, List<DeviceView> devices, List<Integer> anchors, List<TrafficDiagram.Edge> edges) {}
    record DeviceView(Device device, Aspect aspect, boolean reversed, String status, boolean local) {}
    record Encounter(Device device, double distance) {}
    private record Alignment(BlockPos pos, boolean reverse) {
        static final Codec<Alignment> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(Alignment::pos),
            Codec.BOOL.fieldOf("reverse").forGetter(Alignment::reverse)
        ).apply(i, Alignment::new));
    }

    private record Reserve(UUID train, Set<BlockPos> rails, Map<BlockPos, Boolean> points, boolean entered,
                           List<RailOccupancy.Range> ranges) {
        private static final Codec<Map<BlockPos, Boolean>> POINTS = Alignment.CODEC.listOf().xmap(
            alignments -> {
                Map<BlockPos, Boolean> result = new HashMap<>();
                alignments.forEach(alignment -> result.put(alignment.pos, alignment.reverse));
                return Map.copyOf(result);
            }, map -> map.entrySet().stream().map(entry -> new Alignment(entry.getKey(), entry.getValue())).toList());
        private static final Codec<Reserve> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("train").forGetter(Reserve::train),
            BlockPos.CODEC.listOf().xmap(Set::copyOf, List::copyOf).fieldOf("rails").forGetter(Reserve::rails),
            POINTS.fieldOf("points").forGetter(Reserve::points),
            Codec.BOOL.fieldOf("entered").forGetter(Reserve::entered),
            RailOccupancy.Range.CODEC.listOf().optionalFieldOf("ranges", List.of()).forGetter(Reserve::ranges)
        ).apply(i, Reserve::new));

        List<RailOccupancy.Range> footprint() {
            return ranges.isEmpty() ? rails.stream().map(RailOccupancy.Range::whole).toList() : ranges;
        }

        Reserve enteredRoute() { return entered ? this : new Reserve(train, rails, points, true, ranges); }
    }

    private record SavedLock(BlockPos pos, Reserve reserve, boolean signal) {
        static final Codec<SavedLock> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(SavedLock::pos),
            Reserve.CODEC.fieldOf("reserve").forGetter(SavedLock::reserve),
            Codec.BOOL.fieldOf("signal").forGetter(SavedLock::signal)
        ).apply(i, SavedLock::new));
    }

    private static final UUID MANUAL_CLEAR = new UUID(0, 0);
    private static final double MANUAL_APPROACH_LENGTH = 24;
    private static final int MAX_AUTHORITY = 512;
    static final double DISPATCH_LOOKAHEAD = 96;
    private static final int LOOKAHEAD_SIGNALS = 3;
    private static final int MAX_DEVICES_PER_TOWER = 128;

    private static final SavedDataType<TrafficControl> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "traffic_control"), TrafficControl::new,
        RecordCodecBuilder.create(i -> i.group(
            Tower.CODEC.listOf().fieldOf("towers").forGetter(data -> List.copyOf(data.towers.values())),
            Device.CODEC.listOf().fieldOf("devices").forGetter(data -> List.copyOf(data.devices.values())),
            SavedLock.CODEC.listOf().optionalFieldOf("locks", List.of()).forGetter(TrafficControl::savedLocks)
        ).apply(i, TrafficControl::new)));

    private final Map<UUID, Tower> towers = new HashMap<>();
    private final Map<BlockPos, Device> devices = new HashMap<>();
    private final Map<BlockPos, Aspect> aspects = new HashMap<>();
    private final Map<BlockPos, BlockPos> followingSignals = new HashMap<>();
    private final Set<BlockPos> manualClear = new HashSet<>();
    private final Map<BlockPos, String> status = new HashMap<>();
    private final Map<BlockPos, Reserve> reservations = new HashMap<>();
    private final Map<BlockPos, Reserve> localLocks = new HashMap<>();
    private final Map<BlockPos, Boolean> controlledPoints = new HashMap<>();
    private long revision;

    private TrafficControl() {}

    private TrafficControl(List<Tower> savedTowers, List<Device> savedDevices, List<SavedLock> savedLocks) {
        savedTowers.forEach(tower -> towers.put(tower.id, tower));
        savedDevices.forEach(device -> devices.put(device.pos, device));
        for (var saved : savedLocks) {
            (saved.signal ? reservations : localLocks).put(saved.pos, saved.reserve);
        }
    }

    private List<SavedLock> savedLocks() {
        return java.util.stream.Stream.concat(reservations.entrySet().stream()
            .filter(entry -> !entry.getValue().train.equals(MANUAL_CLEAR))
            .map(entry -> new SavedLock(entry.getKey(), entry.getValue(), true)),
            localLocks.entrySet().stream().map(entry -> new SavedLock(entry.getKey(), entry.getValue(), false))).toList();
    }

    static TrafficControl get(ServerLevel level) { return level.getDataStorage().computeIfAbsent(TYPE); }

    List<Tower> towers() {
        return towers(false);
    }

    List<Tower> removedTowers() { return towers(true); }

    private List<Tower> towers(boolean removed) {
        return towers.values().stream().filter(tower -> tower.removed == removed)
            .sorted(Comparator.comparing(Tower::name, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    @Nullable Tower tower(UUID id) {
        var tower = towers.get(id);
        return tower == null || tower.removed ? null : tower;
    }

    @Nullable Tower savedTower(UUID id) { return towers.get(id); }

    @Nullable Tower towerAt(BlockPos pos) {
        return towers.values().stream().filter(tower -> !tower.removed && tower.pos.equals(pos)).findFirst().orElse(null);
    }

    Tower place(BlockPos pos) {
        Tower existing = towerAt(pos);
        if (existing != null) return existing;
        String base = "Tower " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ();
        String name = base;
        int suffix = 2;
        while (usesName(name, null)) name = base + " (" + suffix++ + ")";
        Tower tower = new Tower(UUID.randomUUID(), pos.immutable(), name, false, false);
        towers.put(tower.id, tower);
        changed();
        return tower;
    }

    boolean rename(Tower tower, String proposed) {
        String name = proposed.strip();
        if (!tower.equals(tower(tower.id)) || name.isEmpty() || name.length() > 48 || usesName(name, tower.id)) return false;
        towers.put(tower.id, new Tower(tower.id, tower.pos, name, tower.manual, false));
        changed();
        return true;
    }

    private boolean usesName(String name, @Nullable UUID except) {
        return towers.values().stream().anyMatch(other -> !other.id.equals(except) && other.name.equalsIgnoreCase(name));
    }

    void changeMode(Tower tower) {
        if (!tower.equals(tower(tower.id))) return;
        towers.put(tower.id, new Tower(tower.id, tower.pos, tower.name, !tower.manual, false));
        for (Device device : devices(tower.id)) {
            manualClear.remove(device.pos);
            aspects.remove(device.pos);
        }
        changed();
    }

    void removeTower(BlockPos pos) {
        Tower tower = towerAt(pos);
        if (tower == null) return;
        towers.put(tower.id, new Tower(tower.id, tower.pos, tower.name, tower.manual, true));
        for (Device device : devices(tower.id)) {
            aspects.remove(device.pos);
            manualClear.remove(device.pos);
            followingSignals.remove(device.pos);
            status.remove(device.pos);
            controlledPoints.remove(device.rail);
        }
        changed();
    }

    boolean restoreTower(BlockPos pos, UUID id) {
        var current = towerAt(pos);
        var previous = towers.get(id);
        if (current == null || previous == null || !previous.removed || !devices(current.id).isEmpty()) return false;
        towers.remove(current.id);
        towers.put(id, new Tower(id, pos.immutable(), previous.name, previous.manual, false));
        changed();
        return true;
    }

    @Nullable Device device(BlockPos pos) { return devices.get(pos); }

    List<Device> devices(UUID tower) {
        return devices.values().stream().filter(device -> device.tower.equals(tower))
            .sorted(Comparator.comparing(Device::pos)).toList();
    }

    boolean hasSignals() { return devices.values().stream().anyMatch(Device::signal); }

    private java.util.stream.Stream<Reserve> locks() {
        return java.util.stream.Stream.concat(reservations.values().stream(), localLocks.values().stream());
    }

    List<Device> signals() { return devices.values().stream().filter(Device::signal).toList(); }

    boolean pair(BlockPos pos, Tower tower, BlockPos rail, int route, int direction, double distance) {
        if (tower(tower.id) == null) return false;
        if (devices.values().stream().anyMatch(other -> !other.pos.equals(pos) && other.rail.equals(rail)
            && (direction == 0 ? !other.signal() : other.route == route && other.direction == direction
                && Math.abs(other.distance - distance) < 0.05))) return false;
        Device previous = device(pos);
        if ((previous == null || !previous.tower.equals(tower.id)) && devices(tower.id).size() >= MAX_DEVICES_PER_TOWER) return false;
        unpair(pos);
        devices.put(pos.immutable(), new Device(previous == null ? UUID.randomUUID() : previous.id,
            pos.immutable(), tower.id, rail.immutable(), route, direction, distance));
        changed();
        return true;
    }

    void unpair(BlockPos pos) {
        Device previous = devices.remove(pos);
        if (previous == null) return;
        if (!previous.signal()) controlledPoints.remove(previous.rail);
        aspects.remove(pos);
        followingSignals.remove(pos);
        manualClear.remove(pos);
        status.remove(pos);
        changed();
    }

    private void changed() {
        revision++;
        setDirty();
    }

    Aspect aspect(BlockPos pos) { return aspects.getOrDefault(pos, Aspect.STOP); }

    private @Nullable Device pointDevice(BlockPos point) {
        return devices.values().stream().filter(device -> !device.signal() && device.rail.equals(point)
            && tower(device.tower) != null).findFirst().orElse(null);
    }

    @Nullable Boolean pointCommand(BlockPos pos) { return controlledPoints.get(pos); }

    boolean holdsPoint(BlockPos pos) {
        return pointDevice(pos) != null || locks().anyMatch(lock -> lock.points.containsKey(pos));
    }

    private String pointObstruction(ServerLevel level, BlockPos pos, boolean reverse) {
        if (!level.isLoaded(pos)) return "Track unavailable";
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof TrackBlock.Turnout turnout) || turnout.panel(state) == null) return "Turnout missing";
        if (locks().anyMatch(lock -> lock.points.containsKey(pos) && lock.points.get(pos) != reverse))
            return "Turnout locked by a route";
        if (state.getValue(BlockStateProperties.POWERED) != reverse && turnout.occupied(level, pos, state, turnout.panel(state)))
            return "Turnout occupied";
        return "";
    }

    private void setPoint(ServerLevel level, BlockPos pos, boolean reverse) {
        controlledPoints.put(pos, reverse);
        var state = level.getBlockState(pos);
        if (state.getBlock() instanceof TrackBlock.Turnout turnout) turnout.refreshPower(level, pos);
    }

    void manualPoint(ServerLevel level, Tower tower, Device device) {
        if (!tower.manual || device.signal() || !device.tower.equals(tower.id)) return;
        var state = level.getBlockState(device.rail);
        if (!state.hasProperty(BlockStateProperties.POWERED)) return;
        boolean reverse = !state.getValue(BlockStateProperties.POWERED);
        String reason = pointObstruction(level, device.rail, reverse);
        if (reason.isEmpty()) setPoint(level, device.rail, reverse);
        status.put(device.pos, reason);
    }

    void manualSignal(ServerLevel level, Tower tower, Device device) {
        if (!tower.manual || !device.signal() || !device.tower.equals(tower.id)) return;
        if (!manualClear.add(device.pos)) {
            manualClear.remove(device.pos);
            aspects.remove(device.pos);
            var reserved = reservations.get(device.pos);
            if (reserved != null && reserved.train.equals(MANUAL_CLEAR)) reservations.remove(device.pos);
            status.put(device.pos, "Held at stop");
            return;
        }
        attemptManualClear(level, device);
    }

    private void attemptManualClear(ServerLevel level, Device device) {
        if (reservations.containsKey(device.pos)) return;
        var rail = RailNetwork.locate(level, device.rail, devicePoint(level, device), net.minecraft.world.phys.Vec3.ZERO, device.route);
        if (rail == null || Double.isNaN(boundaryDistance(level, device, rail.rail()))) {
            deny(device, "Track unavailable");
            return;
        }
        var start = new RailNetwork.Position(rail.rail(), rail.distance(), device.direction);
        var path = RailRouting.lined(level, start, MAX_AUTHORITY);
        if (path.length() < MAX_AUTHORITY && !path.spans().isEmpty()
            && path.spans().stream().noneMatch(span -> nextSignal(level, span, device) != null)) {
            var last = path.spans().getLast();
            for (var port : RailNetwork.portCells(last.rail().end(last.direction() > 0))) {
                if (!level.isLoaded(port)) {
                    deny(device, "Track or occupancy unknown");
                    return;
                }
            }
        }
        authorize(level, null, device, path);
    }

    private static net.minecraft.world.phys.Vec3 devicePoint(ServerLevel level, Device device) {
        var rail = RailRouting.physical(level, device.key());
        return rail == null ? net.minecraft.world.phys.Vec3.atCenterOf(device.rail) : rail.point(device.distance);
    }

    Snapshot snapshot(ServerLevel level, Tower tower) {
        var views = devices(tower.id).stream().map(device -> new DeviceView(device, aspect(device.pos),
            level.isLoaded(device.rail) && level.getBlockState(device.rail)
                .getOptionalValue(BlockStateProperties.POWERED).orElse(false), status.getOrDefault(device.pos, ""), false)).toList();
        var diagram = TrafficDiagram.build(level, tower, views);
        return new Snapshot(revision, tower, diagram.devices(), diagram.anchors(), diagram.edges());
    }

    Set<UUID> reserveAhead(ServerLevel level, TrainVehicle train, RailRouting.Path path) {
        List<Device> granted = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        double distance = 0;
        advance:
        for (var span : path.spans()) {
            for (var encounter : encounters(level, span)) {
                var signal = encounter.device();
                double boundary = distance + Math.abs(encounter.distance() - span.from());
                if (boundary > DISPATCH_LOOKAHEAD) break advance;
                if (!seen.add(signal.id)) continue;
                if (!authorize(level, train, signal, path)) break advance;
                granted.add(signal);
                if (granted.size() >= LOOKAHEAD_SIGNALS) break advance;
            }
            distance += span.length();
            if (distance > DISPATCH_LOOKAHEAD) break;
        }
        // Read the aspect ahead after the tower has decided which downstream routes can clear.
        for (var signal : granted.reversed()) {
            Aspect aspect = aspect(signal.pos);
            if (aspect != Aspect.DIVERGING && aspect != Aspect.STOP) aspects.put(signal.pos, approachAspect(signal.pos));
        }
        return granted.stream().map(Device::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** The signal at the front of the request owns the reservation until the train's tail clears it. */
    boolean authorize(ServerLevel level, @Nullable TrainVehicle train, Device signal, RailRouting.Path path) {
        Tower tower = tower(signal.tower);
        if (tower == null || !level.isLoaded(signal.pos) || !(level.getBlockState(signal.pos).getBlock() instanceof TrafficSignal)) return false;
        UUID id = train == null ? MANUAL_CLEAR : train.getUUID();
        Reserve existing = reservations.get(signal.pos);
        if (existing != null && !existing.train.equals(id) && !existing.train.equals(MANUAL_CLEAR)) return false;
        if (existing != null && existing.entered) return existing.train.equals(id);
        if (tower.manual && !manualClear.contains(signal.pos)) {
            status.put(signal.pos, "Held at stop");
            return false;
        }
        if (existing != null && existing.train.equals(MANUAL_CLEAR) && train == null) return true;

        List<RailRouting.Span> route = section(level, signal, path);
        Set<BlockPos> roots = new HashSet<>();
        Map<BlockPos, Boolean> points = new LinkedHashMap<>();
        double exit = 0;
        boolean diverging = false;
        for (var span : route) {
            roots.add(span.rail().root());
            var required = points(level, span.rail());
            if (required.isEmpty()) exit += span.length();
            else {
                exit = 0;
                if (level.getBlockState(span.rail().root()).getBlock() instanceof TrackBlock.Turnout track) {
                    diverging |= track.kind.wye() || span.rail().route() >= (track.kind.scissors() ? 2 : 1);
                }
            }
            for (var alignment : required.entrySet()) {
                Boolean other = points.putIfAbsent(alignment.getKey(), alignment.getValue());
                if (other != null && !other.equals(alignment.getValue())) return deny(signal, "Route requires conflicting alignments");
            }
            if (span.rail().blocks(span.from(), span.to()) || span.rail().cells().stream().anyMatch(cell ->
                !level.isLoaded(cell) || !level.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.pack(cell.getX() >> 4, cell.getZ() >> 4)))) {
                return deny(signal, "Track or occupancy unknown");
            }
        }
        double length = train == null ? MANUAL_APPROACH_LENGTH : train.consistLength(level);
        if (roots.isEmpty() || !points.isEmpty() && exit + 1e-5 < length) return deny(signal, "Exit too short");
        var footprint = route.stream().map(span -> RailOccupancy.range(level, span.rail(), span.from(), span.to())).toList();
        if (conflict(level, train, signal, footprint)) return deny(signal, "Track occupied or reserved");

        for (var alignment : points.entrySet()) {
            Device stand = pointDevice(alignment.getKey());
            Tower controller = stand == null ? tower : towers.get(stand.tower);
            if ((controller.manual || train == null) && !aligned(level, alignment.getKey(), alignment.getValue())) {
                return deny(signal, "Waiting for manual turnout alignment");
            }
        }
        for (var alignment : points.entrySet()) {
            String reason = pointObstruction(level, alignment.getKey(), alignment.getValue());
            if (!reason.isEmpty()) return deny(signal, reason);
        }
        for (var alignment : points.entrySet()) setPoint(level, alignment.getKey(), alignment.getValue());
        var replacement = new Reserve(id, Set.copyOf(roots), Map.copyOf(points), false, footprint);
        if (!replacement.equals(reservations.put(signal.pos, replacement))) changed();
        var last = route.getLast();
        var next = nextSignal(level, new RailRouting.Span(last.rail(), last.to(), last.to(), last.direction()), signal);
        if (next == null) followingSignals.remove(signal.pos);
        else followingSignals.put(signal.pos, next.device.pos);
        aspects.put(signal.pos, diverging ? Aspect.DIVERGING : approachAspect(signal.pos));
        status.put(signal.pos, "");
        return true;
    }

    private Aspect approachAspect(BlockPos entry) {
        BlockPos next = followingSignals.get(entry);
        if (next == null) return Aspect.CLEAR;
        return switch (aspect(next)) {
            case STOP -> Aspect.APPROACH;
            case APPROACH -> Aspect.ADVANCE_APPROACH;
            default -> Aspect.CLEAR;
        };
    }

    private List<RailRouting.Span> section(ServerLevel level, Device signal, RailRouting.Path path) {
        List<RailRouting.Span> route = new ArrayList<>();
        boolean started = false;
        double length = 0;
        for (var span : path.spans()) {
            if (!started) {
                double at = facingDistance(level, signal, span.rail(), span.direction());
                if (Double.isNaN(at) || !span.contains(at)) continue;
                span = new RailRouting.Span(span.rail(), at, span.to(), span.direction());
                started = true;
            }
            var other = nextSignal(level, span, signal);
            if (other != null) {
                route.add(new RailRouting.Span(span.rail(), span.from(), other.distance, span.direction()));
                break;
            }
            route.add(span);
            length += span.length();
            if (length >= MAX_AUTHORITY) break;
        }
        if (route.isEmpty()) return route;
        var last = route.getLast();
        if (nextSignal(level, new RailRouting.Span(last.rail(), last.to(), last.to(), last.direction()), signal) != null
            || TrafficDiagram.endsWithinReach(level, last, TrafficDiagram.TERMINAL_REACH - length)) return route;
        int lastControlled = -1;
        for (int i = 0; i < route.size(); i++) {
            for (var point : points(level, route.get(i).rail()).keySet()) {
                var linked = pointDevice(point);
                if (linked != null && linked.tower.equals(signal.tower)) lastControlled = i;
            }
        }
        if (lastControlled < 0) return route.subList(0, 1);
        // Leave enough track beyond the last controlled point to clear the plant.
        double lead = 0;
        int end = lastControlled + 1;
        while (end < route.size() && lead < TrafficDiagram.TERMINAL_REACH) {
            var span = route.get(end);
            if (points(level, span.rail()).keySet().stream().noneMatch(point -> {
                var linked = pointDevice(point);
                return linked != null && linked.tower.equals(signal.tower);
            }) && !points(level, span.rail()).isEmpty()) break;
            lead += span.length();
            end++;
        }
        return route.subList(0, end);
    }

    @Nullable Encounter nextSignal(ServerLevel level, RailRouting.Span span, @Nullable Device except) {
        return encounters(level, span).stream().filter(hit -> !hit.device.equals(except)).findFirst().orElse(null);
    }

    List<Encounter> encounters(ServerLevel level, RailRouting.Span span) {
        List<Encounter> encounters = new ArrayList<>();
        for (var signal : devices.values()) {
            if (!signal.signal() || !signal.rail.equals(span.rail().root())) continue;
            double at = facingDistance(level, signal, span.rail(), span.direction());
            if (!Double.isNaN(at) && span.contains(at)) encounters.add(new Encounter(signal, at));
        }
        encounters.sort(Comparator.comparingDouble((Encounter hit) -> Math.abs(span.from() - hit.distance))
            .thenComparing(hit -> hit.device.pos));
        return encounters;
    }

    static double facingDistance(ServerLevel level, Device signal, RailNetwork.Rail rail, int direction) {
        var reference = signal.rail.equals(rail.root()) ? RailRouting.physical(level, signal.key()) : null;
        if (reference == null) return Double.NaN;
        double at = boundaryDistance(signal, reference, rail);
        if (Double.isNaN(at)) return at;
        double dot = rail.path().tangent(at).scale(direction)
            .dot(reference.path().tangent(signal.distance).scale(signal.direction));
        return dot > 0.995 ? at : Double.NaN;
    }

    static double boundaryDistance(ServerLevel level, Device signal, RailNetwork.Rail rail) {
        var reference = signal.rail.equals(rail.root()) ? RailRouting.physical(level, signal.key()) : null;
        return reference == null ? Double.NaN : boundaryDistance(signal, reference, rail);
    }

    private static double boundaryDistance(Device signal, RailNetwork.Rail reference, RailNetwork.Rail rail) {
        if (signal.distance > reference.path().length + 1e-5) return Double.NaN;
        var point = reference.point(signal.distance);
        double projected = rail.project(point);
        return rail.point(projected).distanceToSqr(point) <= 0.035 * 0.035
            && Math.abs(rail.path().tangent(projected).dot(reference.path().tangent(signal.distance))) > 0.995
            ? projected : Double.NaN;
    }

    private boolean deny(Device signal, String reason) {
        aspects.remove(signal.pos);
        followingSignals.remove(signal.pos);
        status.put(signal.pos, reason);
        return false;
    }

    boolean alignLocal(ServerLevel level, TrainVehicle train, RailNetwork.Rail rail) {
        var required = points(level, rail);
        if (required.isEmpty()) return true;
        var footprint = List.of(RailOccupancy.Range.whole(rail.root()));
        if (conflict(level, train, null, footprint)) return false;
        for (var point : required.entrySet()) {
            var stand = pointDevice(point.getKey());
            if (!aligned(level, point.getKey(), point.getValue()) && stand != null && towers.get(stand.tower).manual) return false;
            if (!pointObstruction(level, point.getKey(), point.getValue()).isEmpty()) return false;
        }
        var existing = localLocks.get(rail.root());
        for (var point : required.entrySet()) setPoint(level, point.getKey(), point.getValue());
        var replacement = new Reserve(train.getUUID(), Set.of(rail.root()), required,
            existing != null && existing.train.equals(train.getUUID()) && existing.entered, footprint);
        if (!replacement.equals(localLocks.put(rail.root(), replacement))) changed();
        return true;
    }

    private boolean conflict(ServerLevel level, @Nullable TrainVehicle train, @Nullable Device granting, List<RailOccupancy.Range> footprint) {
        UUID owner = train == null ? MANUAL_CLEAR : train.getUUID();
        if (reservations.entrySet().stream().anyMatch(entry -> {
            var lock = entry.getValue();
            return (granting == null || !granting.pos.equals(entry.getKey())) && (!lock.train.equals(owner) || train == null)
                && RailOccupancy.intersects(lock.footprint(), footprint);
        }) || localLocks.values().stream().anyMatch(lock -> !lock.train.equals(owner)
            && RailOccupancy.intersects(lock.footprint(), footprint))) return true;
        var own = train == null ? List.of() : train.loadedTrain(level);
        for (var entity : level.getAllEntities()) {
            if (entity instanceof TrainVehicle other && !own.contains(other)
                && RailOccupancy.intersects(footprint, RailOccupancy.train(level, other))) return true;
            if (entity instanceof net.minecraft.world.entity.vehicle.minecart.AbstractMinecart cart
                && footprint.stream().anyMatch(range -> range.root().equals(cart.blockPosition()))) return true;
        }
        return false;
    }

    private static boolean aligned(ServerLevel level, BlockPos point, boolean reverse) {
        return level.getBlockState(point).getOptionalValue(BlockStateProperties.POWERED).orElse(!reverse) == reverse;
    }

    static Map<BlockPos, Boolean> points(ServerLevel level, RailNetwork.Rail rail) {
        var state = level.getBlockState(rail.root());
        if (!(state.getBlock() instanceof TrackBlock.Turnout track)) return Map.of();
        var layout = SwitchLayout.of(track.kind, track.shape(state));
        if (!track.kind.scissors()) {
            boolean left = state.getValue(TrackBlock.HAND) == net.minecraft.world.level.block.state.properties.ChestType.LEFT;
            return Map.of(rail.root().offset(layout.panels().getFirst().control()), track.kind.activeRoutes(false, left)[0] != rail.route());
        }
        var route = layout.scissorRoutes().get(rail.route());
        return Map.of(rail.root().offset(route.entrance().control()), route.diverging(),
            rail.root().offset(route.exit().control()), route.diverging());
    }

    void tick(ServerLevel level) {
        if (devices.isEmpty() && localLocks.isEmpty() && reservations.isEmpty()) return;
        if (level.getGameTime() % 4 == 0) {
            refreshLocks(level, reservations, true);
            refreshLocks(level, localLocks, false);
            controlledPoints.keySet().removeIf(pos -> pointDevice(pos) == null && locks()
                .noneMatch(lock -> lock.points.containsKey(pos)));
        }
        if (level.getGameTime() % 20 == 0) for (BlockPos pos : List.copyOf(manualClear)) {
            var signal = device(pos);
            if (signal != null && level.isLoaded(pos)) attemptManualClear(level, signal);
        }
    }

    private void refreshLocks(ServerLevel level, Map<BlockPos, Reserve> pending, boolean signalLocks) {
        var entries = pending.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            Reserve reservation = entry.getValue();
            var device = signalLocks ? device(entry.getKey()) : null;
            if (reservation.train.equals(MANUAL_CLEAR)) {
                if (device == null || !manualClear.contains(entry.getKey())) entries.remove();
                continue;
            }
            if (TrolleyTickets.restoring(level, reservation.train)) continue;
            var entity = level.getEntity(reservation.train);
            if (!(entity instanceof TrainVehicle train)) continue;
            if (device != null && train.passedSignal(device)) {
                entry.setValue(reservation.enteredRoute());
                if (!reservation.entered) changed();
                aspects.remove(entry.getKey());
            } else if (!signalLocks && train.occupiedConsistRoots(level).contains(entry.getKey())) {
                entry.setValue(reservation.enteredRoute());
                if (!reservation.entered) changed();
            }
            if (train.loadedTrain(level).stream().anyMatch(car ->
                RailOccupancy.intersects(reservation.footprint(), RailOccupancy.train(level, car)))) continue;
            if (!reservation.entered && (device != null && train.approachingSignal(level, device)
                || !signalLocks && train.approachingRail(entry.getKey()))) continue;
            entries.remove();
            changed();
            if (signalLocks) {
                aspects.remove(entry.getKey());
                followingSignals.remove(entry.getKey());
                manualClear.remove(entry.getKey());
            }
        }
    }

    void vehicleRemoved(UUID id) {
        boolean removed = reservations.entrySet().removeIf(entry -> {
            if (!entry.getValue().train.equals(id)) return false;
            aspects.remove(entry.getKey());
            followingSignals.remove(entry.getKey());
            return true;
        });
        if (localLocks.values().removeIf(lock -> lock.train.equals(id)) || removed) changed();
    }
}
