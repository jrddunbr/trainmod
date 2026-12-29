package org.ja4.trainmod;

import org.ja4.trainmod.api.AutomaticPointThrowEvent;
import org.ja4.trainmod.api.TracksideEquipment;
import net.neoforged.neoforge.common.NeoForge;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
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

    record Tower(UUID id, BlockPos pos, String name, boolean manual, boolean removed, boolean allStop) {
        static final Codec<Tower> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Tower::id),
            BlockPos.CODEC.fieldOf("pos").forGetter(Tower::pos),
            Codec.STRING.fieldOf("name").forGetter(Tower::name),
            Codec.BOOL.fieldOf("manual").forGetter(Tower::manual),
            Codec.BOOL.optionalFieldOf("removed", false).forGetter(Tower::removed),
            Codec.BOOL.optionalFieldOf("allStop", false).forGetter(Tower::allStop)
        ).apply(i, Tower::new));
    }

    record Controller(UUID id, BlockPos pos, boolean removed) {
        static final Codec<Controller> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Controller::id),
            BlockPos.CODEC.fieldOf("pos").forGetter(Controller::pos),
            Codec.BOOL.optionalFieldOf("removed", false).forGetter(Controller::removed)
        ).apply(i, Controller::new));

        String name() { return "Signal Controller " + pos.toShortString(); }

        boolean available(ServerLevel level) {
            return !removed && level.isLoaded(pos) && level.getBlockState(pos).is(Trainmod.SIGNAL_CONTROLLER.get());
        }
    }

    record Device(UUID id, BlockPos pos, UUID tower, BlockPos rail, int route, int direction, double distance, int number) {
        Device(UUID id, BlockPos pos, UUID tower, BlockPos rail, int route, int direction, double distance) {
            this(id, pos, tower, rail, route, direction, distance, 0);
        }

        static final Codec<Device> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Device::id),
            BlockPos.CODEC.fieldOf("pos").forGetter(Device::pos),
            UUIDUtil.CODEC.fieldOf("tower").forGetter(Device::tower),
            BlockPos.CODEC.fieldOf("rail").forGetter(Device::rail),
            Codec.INT.fieldOf("route").forGetter(Device::route),
            Codec.INT.fieldOf("direction").forGetter(Device::direction),
            Codec.DOUBLE.fieldOf("distance").forGetter(Device::distance),
            Codec.INT.optionalFieldOf("number", 0).forGetter(Device::number)
        ).apply(i, Device::new));

        boolean signal() { return direction != 0; }
        String assignedName() { return assignedName(signal(), number); }
        static String assignedName(boolean signal, int number) { return (signal ? "S" : "W") + number; }
        RailRouting.Key key() { return new RailRouting.Key(rail, route); }
    }

    private record EquipmentName(BlockPos pos, String name, String designation) {
        private static final Codec<EquipmentName> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(EquipmentName::pos),
            Codec.STRING.fieldOf("name").forGetter(EquipmentName::name),
            Codec.STRING.optionalFieldOf("designation", "").forGetter(EquipmentName::designation)
        ).apply(i, EquipmentName::new));
    }

    record DetectorStatus(BlockPos pos, int milepost, int axles, boolean alarm, List<BlockPos> signals) {
        static final Codec<DetectorStatus> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(DetectorStatus::pos),
            Codec.INT.fieldOf("milepost").forGetter(DetectorStatus::milepost),
            Codec.INT.fieldOf("axles").forGetter(DetectorStatus::axles),
            Codec.BOOL.fieldOf("alarm").forGetter(DetectorStatus::alarm),
            BlockPos.CODEC.listOf().fieldOf("signals").forGetter(DetectorStatus::signals)
        ).apply(i, DetectorStatus::new));

        String name() { return "Milepost " + DetectorAnnouncement.formatMilepost(milepost); }
    }

    record Snapshot(long revision, Tower tower, List<DeviceView> devices, List<Integer> anchors, List<TrafficDiagram.Edge> edges,
                    List<Vec3> travel, Set<ChunkPos> missingChunks, boolean surveyed) {}
    record DeviceView(Device device, Aspect aspect, boolean reversed, String status, boolean local) {}
    record Encounter(Device device, double distance) {}
    record CabRoute(Set<UUID> signals, Set<BlockPos> approaches) {}
    private record Alignment(BlockPos pos, boolean reverse) {
        static final Codec<Alignment> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(Alignment::pos),
            Codec.BOOL.fieldOf("reverse").forGetter(Alignment::reverse)
        ).apply(i, Alignment::new));
        static final Codec<Map<BlockPos, Boolean>> MAP_CODEC = CODEC.listOf().xmap(
            alignments -> {
                Map<BlockPos, Boolean> result = new HashMap<>();
                alignments.forEach(alignment -> result.put(alignment.pos, alignment.reverse));
                return Map.copyOf(result);
            }, map -> map.entrySet().stream().map(entry -> new Alignment(entry.getKey(), entry.getValue())).toList());
    }

    private record Reserve(UUID train, Set<BlockPos> rails, Map<BlockPos, Boolean> points, boolean entered,
                           List<RailOccupancy.Range> ranges, List<RailOccupancy.Range> track) {
        private static final Codec<Reserve> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("train").forGetter(Reserve::train),
            BlockPos.CODEC.listOf().xmap(Set::copyOf, List::copyOf).fieldOf("rails").forGetter(Reserve::rails),
            Alignment.MAP_CODEC.fieldOf("points").forGetter(Reserve::points),
            Codec.BOOL.fieldOf("entered").forGetter(Reserve::entered),
            RailOccupancy.Range.CODEC.listOf().optionalFieldOf("ranges", List.of()).forGetter(Reserve::ranges),
            RailOccupancy.Range.CODEC.listOf().optionalFieldOf("track", List.of()).forGetter(Reserve::track)
        ).apply(i, Reserve::new));

        List<RailOccupancy.Range> footprint() {
            if (!track.isEmpty()) return track;
            return ranges.isEmpty() ? rails.stream().map(RailOccupancy.Range::whole).toList() : ranges;
        }

        List<RailOccupancy.Range> trackSpans() { return track.isEmpty() ? footprint() : track; }

        Reserve enteredRoute() { return entered ? this : new Reserve(train, rails, points, true, ranges, track); }

    }

    private record SavedLock(BlockPos pos, Reserve reserve, boolean signal) {
        static final Codec<SavedLock> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(SavedLock::pos),
            Reserve.CODEC.fieldOf("reserve").forGetter(SavedLock::reserve),
            Codec.BOOL.fieldOf("signal").forGetter(SavedLock::signal)
        ).apply(i, SavedLock::new));
    }

    record ManualInterlock(UUID id, UUID tower, @Nullable UUID train, List<RailOccupancy.Range> blocks,
                           Set<BlockPos> points, Set<BlockPos> signals, boolean waived, Set<BlockPos> cleared) {
        static final Codec<ManualInterlock> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(ManualInterlock::id),
            UUIDUtil.CODEC.fieldOf("tower").forGetter(ManualInterlock::tower),
            UUIDUtil.CODEC.optionalFieldOf("train").forGetter(route -> java.util.Optional.ofNullable(route.train)),
            RailOccupancy.Range.CODEC.listOf().fieldOf("blocks").forGetter(ManualInterlock::blocks),
            BlockPos.CODEC.listOf().xmap(Set::copyOf, List::copyOf).fieldOf("points").forGetter(ManualInterlock::points),
            BlockPos.CODEC.listOf().xmap(Set::copyOf, List::copyOf).fieldOf("signals").forGetter(ManualInterlock::signals),
            Codec.BOOL.optionalFieldOf("waived", false).forGetter(ManualInterlock::waived),
            BlockPos.CODEC.listOf().optionalFieldOf("cleared", List.of()).xmap(Set::copyOf, List::copyOf).forGetter(ManualInterlock::cleared)
        ).apply(i, (id, tower, train, blocks, points, signals, waived, cleared) ->
            new ManualInterlock(id, tower, train.orElse(null), blocks, points, signals, waived, cleared)));
    }

    record Handoff(Device signal, List<RailOccupancy.Range> track) {
        boolean covers(RailOccupancy.Range first, RailOccupancy.Range second) {
            if (first.route() < 0 || first.route() != second.route()) return false;
            double from = Math.max(first.first(), second.first());
            double to = Math.min(first.last(), second.last());
            return track.stream().anyMatch(range -> range.root().equals(first.root()) && range.route() == first.route()
                && range.first() <= from + 1e-5 && range.last() >= to - 1e-5);
        }
    }

    record InterlockView(String id, boolean manual, boolean waived, List<String> signals, int blocks, int switches,
                         String train, boolean entered) {}
    record ServicePlan(int direction, RailRouting.Search search) {}

    private static final int MAX_AUTHORITY = 512;
    static final double DISPATCH_LOOKAHEAD = 96;
    private static final int LOOKAHEAD_SIGNALS = 3;
    private static final int MAX_DEVICES_PER_TOWER = 128;
    static final int MAX_EQUIPMENT_NAME = 48;

    private static final SavedDataType<TrafficControl> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "traffic_control"), TrafficControl::new,
        RecordCodecBuilder.create(i -> i.group(
            Tower.CODEC.listOf().fieldOf("towers").forGetter(data -> List.copyOf(data.towers.values())),
            Device.CODEC.listOf().fieldOf("devices").forGetter(data -> List.copyOf(data.devices.values())),
            SavedLock.CODEC.listOf().optionalFieldOf("locks", List.of()).forGetter(TrafficControl::savedLocks),
            EquipmentName.CODEC.listOf().optionalFieldOf("equipmentNames", List.of()).forGetter(data -> List.copyOf(data.equipmentNames.values())),
            Reserve.CODEC.listOf().optionalFieldOf("releasedRoutes", List.of()).forGetter(data -> List.copyOf(data.releasedRoutes)),
            BlockPos.CODEC.listOf().optionalFieldOf("manualClear", List.of()).forGetter(data -> List.copyOf(data.manualClear)),
            Alignment.MAP_CODEC.optionalFieldOf("controlledPoints", Map.of()).forGetter(data -> Map.copyOf(data.controlledPoints)),
            Alignment.MAP_CODEC.optionalFieldOf("pendingPoints", Map.of()).forGetter(data -> Map.copyOf(data.pendingPoints)),
            SavedTrafficDiagram.CODEC.listOf().optionalFieldOf("diagrams", List.of()).forGetter(data -> List.copyOf(data.diagrams.values())),
            ManualInterlock.CODEC.listOf().optionalFieldOf("manualInterlocks", List.of()).forGetter(data -> List.copyOf(data.manualInterlocks.values())),
            BlockPos.CODEC.listOf().optionalFieldOf("cancelledEntries", List.of()).forGetter(data -> List.copyOf(data.cancelledEntries)),
            DetectorStatus.CODEC.listOf().optionalFieldOf("detectors", List.of()).forGetter(data -> List.copyOf(data.detectors.values())),
            Controller.CODEC.listOf().optionalFieldOf("controllers", List.of()).forGetter(data -> List.copyOf(data.controllers.values()))
        ).apply(i, TrafficControl::new)));

    private final Map<UUID, Tower> towers = new HashMap<>();
    private final Map<UUID, Controller> controllers = new HashMap<>();
    private final Map<BlockPos, Device> devices = new HashMap<>();
    private final Map<BlockPos, EquipmentName> equipmentNames = new HashMap<>();
    private final Map<BlockPos, Aspect> aspects = new HashMap<>();
    private final Map<BlockPos, BlockPos> followingSignals = new HashMap<>();
    private final Set<BlockPos> manualClear = new HashSet<>();
    private final Map<BlockPos, String> status = new HashMap<>();
    private final Map<BlockPos, Reserve> reservations = new HashMap<>();
    private final Map<BlockPos, Reserve> localLocks = new HashMap<>();
    private final List<Reserve> releasedRoutes = new ArrayList<>();
    private final Map<BlockPos, Boolean> controlledPoints = new HashMap<>();
    private final Map<BlockPos, Boolean> pendingPoints = new HashMap<>();
    private final Map<UUID, SavedTrafficDiagram> diagrams = new HashMap<>();
    private final Map<UUID, ManualInterlock> manualInterlocks = new LinkedHashMap<>();
    private final Set<BlockPos> cancelledEntries = new HashSet<>();
    private final Map<BlockPos, DetectorStatus> detectors = new HashMap<>();
    private final Map<BlockPos, Set<BlockPos>> detectorHolds = new HashMap<>();
    private long revision;

    private TrafficControl() {}

    private TrafficControl(List<Tower> savedTowers, List<Device> savedDevices, List<SavedLock> savedLocks,
                           List<EquipmentName> savedNames, List<Reserve> released, List<BlockPos> requestedSignals,
                           Map<BlockPos, Boolean> commandedPoints, Map<BlockPos, Boolean> queuedPoints,
                           List<SavedTrafficDiagram> savedDiagrams, List<ManualInterlock> savedInterlocks, List<BlockPos> cancelled,
                           List<DetectorStatus> savedDetectors, List<Controller> savedControllers) {
        savedControllers.forEach(controller -> controllers.put(controller.id, controller));
        savedTowers.forEach(tower -> towers.put(tower.id, tower));
        savedNames.forEach(name -> equipmentNames.put(name.pos, name));
        savedDevices.forEach(device -> devices.put(device.pos, device));
        // Older towers numbered their paired devices in position order on each board refresh.
        savedDevices.stream().filter(device -> device.number <= 0).sorted(Comparator.comparing(Device::pos)).forEach(device ->
            devices.put(device.pos, new Device(device.id, device.pos, device.tower, device.rail, device.route,
                device.direction, device.distance, nextDeviceNumber(device.pos, device.tower, device.signal()))));
        if (savedDevices.stream().anyMatch(device -> device.number <= 0)) setDirty();
        for (var saved : savedLocks) (saved.signal ? reservations : localLocks).put(saved.pos, saved.reserve);
        releasedRoutes.addAll(released);
        manualClear.addAll(requestedSignals);
        controlledPoints.putAll(commandedPoints);
        pendingPoints.putAll(queuedPoints);
        savedDiagrams.forEach(diagram -> diagrams.put(diagram.tower(), diagram));
        savedInterlocks.forEach(interlock -> manualInterlocks.put(interlock.id, interlock));
        cancelledEntries.addAll(cancelled);
        savedDetectors.forEach(this::updateDetectorIndex);
    }

    private List<SavedLock> savedLocks() {
        return java.util.stream.Stream.concat(reservations.entrySet().stream()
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
        Tower tower = new Tower(UUID.randomUUID(), pos.immutable(), name, false, false, false);
        towers.put(tower.id, tower);
        changed();
        return tower;
    }

    @Nullable Controller controller(UUID id) { return controllers.get(id); }

    @Nullable Controller controllerAt(BlockPos pos) {
        return controllers.values().stream().filter(controller -> !controller.removed && controller.pos.equals(pos))
            .findFirst().orElse(null);
    }

    List<Controller> controllers() {
        return controllers.values().stream().filter(controller -> !controller.removed)
            .sorted(Comparator.comparing(Controller::pos)).toList();
    }

    void placeController(BlockPos pos) {
        if (controllerAt(pos) != null) return;
        var controller = new Controller(UUID.randomUUID(), pos.immutable(), false);
        controllers.put(controller.id, controller);
        changed();
    }

    void removeController(BlockPos pos) {
        var controller = controllerAt(pos);
        if (controller == null) return;
        // Keep the existing signal boundaries at Stop after the controller is removed.
        if (devices.values().stream().anyMatch(device -> device.tower.equals(controller.id))) {
            controllers.put(controller.id, new Controller(controller.id, controller.pos, true));
        } else {
            controllers.remove(controller.id);
        }
        changed();
    }

    boolean rename(Tower tower, String proposed) {
        String name = proposed.strip();
        if (!tower.equals(tower(tower.id)) || name.isEmpty() || name.length() > 48 || usesName(name, tower.id)) return false;
        towers.put(tower.id, new Tower(tower.id, tower.pos, name, tower.manual, false, tower.allStop));
        changed();
        return true;
    }

    private boolean usesName(String name, @Nullable UUID except) {
        return towers.values().stream().anyMatch(other -> !other.id.equals(except) && other.name.equalsIgnoreCase(name));
    }

    void changeMode(Tower tower) {
        if (!tower.equals(tower(tower.id))) return;
        towers.put(tower.id, new Tower(tower.id, tower.pos, tower.name, !tower.manual, false, tower.allStop));
        for (Device device : devices(tower.id)) {
            if (device.signal() && manualInterlockAt(device.pos) != null) continue;
            manualClear.remove(device.pos);
            aspects.remove(device.pos);
            followingSignals.remove(device.pos);
            if (!device.signal()) pendingPoints.remove(device.rail);
            status.remove(device.pos);
        }
        changed();
    }

    void allStop(Tower tower, boolean hold) {
        if (tower.allStop == hold) return;
        towers.put(tower.id, new Tower(tower.id, tower.pos, tower.name, tower.manual, false, hold));
        if (hold) for (var device : devices(tower.id)) {
            if (!device.signal()) continue;
            manualClear.remove(device.pos);
            aspects.remove(device.pos);
            followingSignals.remove(device.pos);
        }
        if (!hold) resumeCancelled(tower);
        changed();
    }

    void removeTower(ServerLevel level, BlockPos pos) {
        Tower tower = towerAt(pos);
        if (tower == null) return;
        var cancelled = manualInterlocks.values().stream().filter(route -> route.tower.equals(tower.id)).toList();
        cancelled.forEach(this::cancelManualInterlock);
        localLocks.values().removeIf(reserve -> hasPointInTower(reserve, tower));
        towers.put(tower.id, new Tower(tower.id, tower.pos, tower.name, tower.manual, true, tower.allStop));
        for (Device device : devices(tower.id)) {
            if (device.signal()) reservations.remove(device.pos);
            aspects.remove(device.pos);
            manualClear.remove(device.pos);
            followingSignals.remove(device.pos);
            status.remove(device.pos);
            releasePoint(level, device);
        }
        diagrams.remove(tower.id());
        changed();
    }

    boolean restoreTower(BlockPos pos, UUID id) {
        var current = towerAt(pos);
        var previous = towers.get(id);
        if (current == null || previous == null || !previous.removed || !devices(current.id).isEmpty()) return false;
        towers.remove(current.id);
        towers.put(id, new Tower(id, pos.immutable(), previous.name, previous.manual, false, previous.allStop));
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
        return java.util.stream.Stream.concat(reservations.values().stream(), otherLocks());
    }

    private java.util.stream.Stream<Reserve> otherLocks() {
        return java.util.stream.Stream.concat(localLocks.values().stream(), releasedRoutes.stream());
    }

    List<Device> signals() { return devices.values().stream().filter(Device::signal).toList(); }

    List<Device> devicesOutside(UUID tower) {
        return devices.values().stream().filter(device -> !device.tower.equals(tower)).toList();
    }

    boolean trackInUse(ServerLevel level, Set<BlockPos> roots) {
        return conflict(level, null, null, roots.stream().map(RailOccupancy.Range::whole).toList());
    }

    @Nullable ManualInterlock manualInterlockAt(BlockPos signal) {
        return manualInterlocks.values().stream().filter(route -> route.signals.contains(signal)).findFirst().orElse(null);
    }

    boolean pointInterlocked(BlockPos point) {
        return manualInterlocks.values().stream().anyMatch(route -> route.points.contains(point))
            || locks().anyMatch(lock -> lock.points.containsKey(point));
    }

    boolean signalInterlocked(BlockPos signal) { return manualInterlockAt(signal) != null || reservations.containsKey(signal); }

    String interlockConflict(ServerLevel level, List<RailOccupancy.Range> blocks, Set<BlockPos> points, Set<BlockPos> signals,
                             List<Handoff> handoffs, @Nullable UUID train) {
        for (var route : manualInterlocks.values()) {
            if (route.points.stream().anyMatch(points::contains) || route.signals.stream().anyMatch(signals::contains)
                || conflictsWithInterlock(level, route, blocks, handoffs, train))
                return "The route overlaps an active interlock at " + towerName(route.tower) + ".";
        }
        for (var entry : reservations.entrySet()) {
            var lock = entry.getValue();
            if (signals.contains(entry.getKey()) || reserveOverlaps(level, lock, blocks, points)) {
                var signal = device(entry.getKey());
                return "Automatic reservation " + equipmentName(entry.getKey()) + (signal == null ? "" : " at " + towerName(signal.tower))
                    + " holds this route for " + interlockTrain(level, lock.train) + ".";
            }
        }
        for (var lock : otherLocks().toList()) {
            if (reserveOverlaps(level, lock, blocks, points))
                return "An automatic reservation for " + interlockTrain(level, lock.train) + " holds this route.";
        }
        return "";
    }

    private String towerName(UUID id) {
        var tower = tower(id);
        return tower == null ? "a neighboring tower" : tower.name;
    }

    private boolean conflictsWithInterlock(ServerLevel level, ManualInterlock route, List<RailOccupancy.Range> blocks,
                                           List<Handoff> handoffs, @Nullable UUID train) {
        var compatible = handoffs.stream().filter(handoff -> handoff.signal.tower.equals(route.tower)
            && route.signals.contains(handoff.signal.pos)
            && (route.cleared.contains(handoff.signal.pos) || route.cleared.isEmpty() && manualClear.contains(handoff.signal.pos))
            && (route.train == null || train == null || route.train.equals(train))).toList();
        return route.blocks.stream().anyMatch(first -> blocks.stream().anyMatch(second -> first.intersects(level, second)
            && compatible.stream().noneMatch(handoff -> handoff.covers(first, second))));
    }

    private static boolean reserveOverlaps(ServerLevel level, Reserve reserve, List<RailOccupancy.Range> blocks, Set<BlockPos> points) {
        return reserve.points.keySet().stream().anyMatch(points::contains) || RailOccupancy.intersects(level, reserve.footprint(), blocks);
    }

    boolean occupiedForInterlock(ServerLevel level, @Nullable TrainVehicle train, Vec3 start, List<RailOccupancy.Range> origin,
                                 List<RailOccupancy.Range> blocks) {
        net.minecraft.world.entity.Entity departure = train;
        double nearest = Double.POSITIVE_INFINITY;
        var occupied = new ArrayList<net.minecraft.world.entity.Entity>();
        for (var entity : level.getAllEntities()) {
            var position = train != null || origin.isEmpty() ? null : RailOccupancy.position(level, entity);
            if (position != null) {
                var center = RailOccupancy.range(level, position.rail(), position.distance(), position.distance());
                double distance = position.point().distanceToSqr(start);
                if (distance < nearest && origin.stream().anyMatch(center::overlapsSameTrack)) {
                    departure = entity;
                    nearest = distance;
                }
            }
            if (RailOccupancy.intersects(level, blocks, RailOccupancy.vehicle(level, entity))) {
                occupied.add(entity);
            }
        }
        if (departure == null) return !occupied.isEmpty();
        var departing = departure instanceof TrainVehicle car ? Set.copyOf(car.loadedTrain(level)) : Set.of(departure);
        return occupied.stream().anyMatch(entity -> !departing.contains(entity));
    }

    void addManualInterlock(ManualInterlock interlock) {
        manualInterlocks.put(interlock.id, interlock);
        changed();
    }

    private void cancelManualInterlock(ManualInterlock interlock) {
        manualInterlocks.remove(interlock.id);
        for (var signal : interlock.signals) stopSignal(signal, "Interlock cancelled");
        changed();
    }

    private void stopSignal(BlockPos position, String reason) {
        manualClear.remove(position);
        aspects.remove(position);
        followingSignals.remove(position);
        status.put(position, reason);
    }

    List<InterlockView> interlocks(ServerLevel level, Tower tower) {
        var result = new ArrayList<InterlockView>();
        for (var route : manualInterlocks.values()) if (route.tower.equals(tower.id)) {
            result.add(new InterlockView(route.id.toString(), true, route.waived,
                route.signals.stream().map(this::equipmentName).filter(name -> !name.isEmpty()).sorted().toList(),
                route.blocks.stream().map(RailOccupancy.Range::root).collect(java.util.stream.Collectors.toSet()).size(),
                route.points.size(), interlockTrain(level, route.train), false));
        }
        for (var entry : reservations.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            var signal = device(entry.getKey());
            if (signal == null || !signal.tower.equals(tower.id)) continue;
            var reserve = entry.getValue();
            result.add(new InterlockView("signal:" + signal.pos.asLong(), false, false, List.of(equipmentName(signal.pos)),
                reserve.rails.size(), reserve.points.size(), interlockTrain(level, reserve.train), reserve.entered));
        }
        for (var entry : localLocks.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            var reserve = entry.getValue();
            if (!hasPointInTower(reserve, tower)) continue;
            result.add(new InterlockView("approach:" + entry.getKey().asLong(), false, false, List.of(),
                reserve.rails.size(), reserve.points.size(), interlockTrain(level, reserve.train), reserve.entered));
        }
        return List.copyOf(result);
    }

    private static String interlockTrain(ServerLevel level, @Nullable UUID train) {
        if (train == null) return "";
        return level.getEntity(train) instanceof TrainVehicle loaded ? loaded.trafficLabel(level) : "Train " + train.toString().substring(0, 8);
    }

    private boolean hasPointInTower(Reserve reserve, Tower tower) {
        return reserve.points.keySet().stream().map(this::pointDevice).anyMatch(point -> point != null && point.tower.equals(tower.id));
    }

    boolean cancelInterlock(Tower tower, String id) {
        if (id.startsWith("signal:")) {
            var pos = BlockPos.of(Long.parseLong(id.substring(7)));
            var device = device(pos);
            if (device == null || !device.tower.equals(tower.id) || reservations.remove(pos) == null) return false;
            cancelledEntries.add(pos);
            stopSignal(pos, "Interlock cancelled");
        } else if (id.startsWith("approach:")) {
            var pos = BlockPos.of(Long.parseLong(id.substring(9)));
            var reserve = localLocks.get(pos);
            if (reserve == null || !hasPointInTower(reserve, tower)) return false;
            cancelledEntries.addAll(reserve.points.keySet());
            localLocks.remove(pos);
        } else {
            var manual = manualInterlocks.get(UUID.fromString(id));
            if (manual == null || !manual.tower.equals(tower.id)) return false;
            cancelManualInterlock(manual);
        }
        changed();
        return true;
    }

    int cancelAllInterlocks(ServerLevel level, Tower tower, @Nullable Boolean manual) {
        int count = 0;
        for (var interlock : interlocks(level, tower)) {
            if ((manual == null || manual == interlock.manual) && cancelInterlock(tower, interlock.id())) count++;
        }
        return count;
    }

    boolean hasCancelled(Tower tower) {
        return devices(tower.id).stream().anyMatch(device -> cancelledEntries.contains(device.signal() ? device.pos : device.rail));
    }

    void resumeCancelled(Tower tower) {
        for (var device : devices(tower.id)) {
            if (cancelledEntries.remove(device.signal() ? device.pos : device.rail)) {
                status.remove(device.pos);
                changed();
            }
        }
    }

    void trackUpgraded(ServerLevel level, TrackUpgrade upgrade) {
        for (Device signal : signals()) {
            var at = upgrade.relocate(level, signal.rail, signal.route, signal.distance, signal.direction);
            if (at == null) continue;
            devices.put(signal.pos, new Device(signal.id, signal.pos, signal.tower, at.rail().root(), at.rail().route(),
                at.forward(), at.distance(), signal.number));
            changed();
        }
    }

    String customEquipmentName(BlockPos pos) {
        var entry = equipmentNames.get(pos);
        return entry == null ? "" : entry.name;
    }

    String equipmentDesignation(BlockPos pos) {
        var entry = equipmentNames.get(pos);
        return entry == null ? "" : entry.designation;
    }

    String equipmentName(BlockPos pos) {
        var custom = customEquipmentName(pos);
        var linked = device(pos);
        return !custom.isEmpty() ? custom : linked == null ? "" : linked.assignedName();
    }

    boolean equipmentNameAvailable(BlockPos pos, UUID tower, boolean signal, String name) {
        return name.isEmpty() || devices.values().stream().noneMatch(other -> !other.pos.equals(pos) && other.tower.equals(tower)
            && other.signal() == signal && (name.equalsIgnoreCase(customEquipmentName(other.pos))
                || other.number > 0 && name.equalsIgnoreCase(other.assignedName())));
    }

    boolean renameEquipment(ServerLevel level, BlockPos pos, String proposed) {
        return renameEquipment(level, pos, proposed, "");
    }

    boolean renameEquipment(ServerLevel level, BlockPos pos, String proposed, String designation) {
        String name = proposed.strip();
        var linked = device(pos);
        if (name.length() > MAX_EQUIPMENT_NAME || linked != null && !equipmentNameAvailable(pos, linked.tower, linked.signal(), name))
            return false;
        if (name.equals(customEquipmentName(pos)) && designation.equals(equipmentDesignation(pos))) return true;
        if (name.isEmpty() && designation.isEmpty()) equipmentNames.remove(pos);
        else equipmentNames.put(pos.immutable(), new EquipmentName(pos.immutable(), name, designation));
        changed();
        DispatchLabel.refresh(level, pos);
        return true;
    }

    private int nextDeviceNumber(BlockPos pos, UUID tower, boolean signal) {
        int number = 1;
        while (!equipmentNameAvailable(pos, tower, signal, Device.assignedName(signal, number))) number++;
        return number;
    }

    boolean pair(ServerLevel level, BlockPos pos, Tower tower, BlockPos rail, int route, int direction, double distance) {
        return tower(tower.id) != null && pair(level, pos, tower.id, rail, route, direction, distance);
    }

    boolean pairController(ServerLevel level, BlockPos pos, Controller controller, TrafficSignal.Binding track) {
        return controller.equals(controller(controller.id)) && !controller.removed && !signalInterlocked(pos)
            && TrafficSignal.bindings(level, pos).contains(track)
            && pair(level, pos, controller.id, track.rail(), track.route(), track.direction(), track.distance());
    }

    private boolean pair(ServerLevel level, BlockPos pos, UUID owner, BlockPos rail, int route, int direction, double distance) {
        boolean signal = direction != 0;
        if (!equipmentNameAvailable(pos, owner, signal, customEquipmentName(pos))) return false;
        if (devices.values().stream().anyMatch(other -> !other.pos.equals(pos) && other.rail.equals(rail)
            && (direction == 0 ? !other.signal() : other.route == route && other.direction == direction
                && Math.abs(other.distance - distance) < 0.05))) return false;
        Device previous = device(pos);
        if ((previous == null || !previous.tower.equals(owner)) && devices(owner).size() >= MAX_DEVICES_PER_TOWER) return false;
        int number = previous != null && previous.tower.equals(owner) && previous.signal() == signal
            ? previous.number : nextDeviceNumber(pos, owner, signal);
        unpair(pos);
        devices.put(pos.immutable(), new Device(previous == null ? UUID.randomUUID() : previous.id,
            pos.immutable(), owner, rail.immutable(), route, direction, distance, number));
        if (!signal) rememberPoint(level, rail);
        changed();
        DispatchLabel.refresh(level, pos);
        return true;
    }

    void unpair(ServerLevel level, BlockPos pos) {
        var previous = unpair(pos);
        if (previous != null) releasePoint(level, previous);
        DispatchLabel.refresh(level, pos);
    }

    void removeEquipment(ServerLevel level, BlockPos pos) {
        if (equipmentNames.remove(pos) != null) changed();
        unpair(level, pos);
    }

    private @Nullable Device unpair(BlockPos pos) {
        Device previous = devices.remove(pos);
        if (previous == null) return null;
        var controller = controller(previous.tower);
        if (controller != null && controller.removed
            && devices.values().stream().noneMatch(device -> device.tower.equals(controller.id))) controllers.remove(controller.id);
        var affected = manualInterlocks.values().stream().filter(route -> previous.signal()
            ? route.signals.contains(pos) : route.points.contains(previous.rail)).toList();
        affected.forEach(this::cancelManualInterlock);
        if (!previous.signal()) {
            controlledPoints.remove(previous.rail);
            pendingPoints.remove(previous.rail);
        }
        aspects.remove(pos);
        followingSignals.remove(pos);
        manualClear.remove(pos);
        status.remove(pos);
        changed();
        return previous;
    }

    private void releasePoint(ServerLevel level, Device device) {
        if (device.signal()) return;
        controlledPoints.remove(device.rail);
        pendingPoints.remove(device.rail);
        if (level.isLoaded(device.rail) && level.getBlockState(device.rail).getBlock() instanceof TrackBlock.Turnout turnout) {
            level.scheduleTick(device.rail, turnout, 1);
        }
    }

    private void changed() {
        revision++;
        setDirty();
    }

    List<DetectorStatus> detectorStatuses() {
        return detectors.values().stream().sorted(Comparator.comparingInt(DetectorStatus::milepost)
            .thenComparing(DetectorStatus::pos)).toList();
    }

    String detectorName(DetectorStatus detector) {
        var name = customEquipmentName(detector.pos);
        return name.isEmpty() ? detector.name() : name;
    }

    private void updateDetectorIndex(DetectorStatus observed) {
        var previous = detectors.put(observed.pos, observed);
        if (previous != null) releaseDetectorHolds(previous);
        for (var signal : observed.signals) {
            detectorHolds.computeIfAbsent(signal, pos -> new HashSet<>()).add(observed.pos);
        }
    }

    private void releaseDetectorHolds(DetectorStatus detector) {
        for (var signal : detector.signals) {
            var holds = detectorHolds.get(signal);
            if (holds == null) continue;
            holds.remove(detector.pos);
            if (holds.isEmpty()) detectorHolds.remove(signal);
        }
    }

    void syncDetector(BlockPos pos, int milepost, int axles) {
        var old = detectors.get(pos);
        var updated = new DetectorStatus(pos, milepost, axles >= 0 ? axles : old == null ? 0 : old.axles,
            old != null && old.alarm, old == null ? List.of() : old.signals);
        if (updated.equals(old)) return;
        updateDetectorIndex(updated);
        changed();
    }

    void detectorAlarm(ServerLevel level, BlockPos pos, int milepost, RailNetwork.Position start) {
        var old = detectors.get(pos);
        var signals = new LinkedHashSet<BlockPos>();
        if (old != null) signals.addAll(old.signals);
        for (var span : RailRouting.lined(level, start, MAX_AUTHORITY).spans()) {
            var hit = nextSignal(level, span, null);
            if (hit == null) continue;
            signals.add(hit.device.pos);
            stopSignal(hit.device.pos, "");
            break;
        }
        var updated = new DetectorStatus(pos, milepost, old == null ? 0 : old.axles, true, List.copyOf(signals));
        updateDetectorIndex(updated);
        changed();
    }

    boolean detectorAlarmed(BlockPos detector) {
        var status = detectors.get(detector);
        return status != null && status.alarm;
    }

    void resetDetector(BlockPos pos) {
        var old = detectors.get(pos);
        if (old == null || !old.alarm) return;
        updateDetectorIndex(new DetectorStatus(pos, old.milepost, old.axles, false, List.of()));
        changed();
    }

    void removeDetector(BlockPos pos) {
        var old = detectors.remove(pos);
        if (old == null) return;
        releaseDetectorHolds(old);
        changed();
    }

    boolean detectorHolding(BlockPos signal) { return detectorHolds.containsKey(signal); }

    private String detectorHoldMessage(BlockPos signal) {
        var sources = detectorHolds.get(signal);
        return sources == null ? "" : "Defect detector alarm · " + sources.stream().map(detectors::get)
            .sorted(Comparator.comparingInt(DetectorStatus::milepost)).map(this::detectorName)
            .collect(java.util.stream.Collectors.joining(", "));
    }

    Aspect aspect(BlockPos pos) {
        if (detectorHolding(pos)) return Aspect.STOP;
        return manualClear.contains(pos) ? Aspect.CLEAR : aspects.getOrDefault(pos, Aspect.STOP);
    }

    Aspect aspect(ServerLevel level, BlockPos pos) {
        var device = device(pos);
        var controller = device == null ? null : controller(device.tower);
        if (controller == null) return aspect(pos);
        return !detectorHolding(pos) && controller.available(level) ? SignalController.inputAspect(level, controller.pos) : Aspect.STOP;
    }

    String signalHold(ServerLevel level, TrainVehicle train, Device signal) {
        if (detectorHolding(signal.pos)) return "Waiting at signal " + equipmentName(signal.pos) + " · " + detectorHoldMessage(signal.pos);
        if (controller(signal.tower) != null) return "Waiting at signal " + equipmentName(signal.pos) + " · Redstone controller at Stop";
        String reason = status.getOrDefault(signal.pos, "");
        var tower = tower(signal.tower);
        if (tower != null && tower.allStop) return "Waiting at signal " + equipmentName(signal.pos) + " · Tower at All Stop";
        var reservation = reservations.get(signal.pos);
        if (reservation != null && train.loadedTrain(level).stream().noneMatch(car -> car.getUUID().equals(reservation.train))) {
            reason = "Route reserved by another train";
        }
        return "Waiting at signal " + equipmentName(signal.pos) + (reason.isEmpty() ? "" : " · " + reason);
    }

    List<RailOccupancy.Range> occupiedRoutes(ServerLevel level, TrainVehicle train) {
        var own = train.loadedTrain(level);
        var owners = own.stream().map(TrainVehicle::getUUID).collect(java.util.stream.Collectors.toSet());
        List<RailOccupancy.Range> blocked = new ArrayList<>();
        locks().filter(lock -> !owners.contains(lock.train))
            .forEach(lock -> blocked.addAll(lock.footprint()));
        manualInterlocks.values().stream().filter(lock -> lock.train != null && !owners.contains(lock.train))
            .forEach(lock -> blocked.addAll(lock.blocks));
        for (var entity : level.getAllEntities()) {
            if (!own.contains(entity)) blocked.addAll(RailOccupancy.vehicle(level, entity));
        }
        return blocked;
    }

    private @Nullable Device pointDevice(BlockPos point) {
        return devices.values().stream().filter(device -> !device.signal() && device.rail.equals(point)
            && tower(device.tower) != null).findFirst().orElse(null);
    }

    private boolean underManualControl(@Nullable Device device) {
        var owner = device == null ? null : tower(device.tower);
        return owner != null && owner.manual;
    }

    @Nullable Boolean pointCommand(BlockPos pos) { return controlledPoints.get(pos); }

    boolean holdsPoint(BlockPos pos) {
        return pointDevice(pos) != null;
    }

    void cancelCabApproach(ServerLevel level, TrainVehicle train) {
        UUID owner = train.getUUID();
        if (reservations.entrySet().removeIf(entry -> {
            var route = entry.getValue();
            if (!route.train.equals(owner) || route.entered) return false;
            var signal = device(entry.getKey());
            if (signal != null && train.passedSignal(signal)) return false;
            aspects.remove(entry.getKey());
            followingSignals.remove(entry.getKey());
            return true;
        })) changed();
        var occupied = train.occupiedConsistRoots(level);
        if (localLocks.entrySet().removeIf(entry -> entry.getValue().train.equals(owner)
            && !entry.getValue().entered && !occupied.contains(entry.getKey()))) changed();
    }

    void changeServiceEnds(ServerLevel level, TrainVehicle train) {
        cancelCabApproach(level, train);
        var owners = train.loadedTrain(level).stream().map(TrainVehicle::getUUID).collect(java.util.stream.Collectors.toSet());
        releaseServiceAlignments(lock -> canCancelForReverse(level, owners, lock), "Train changed ends");
    }

    private void releaseServiceAlignments(java.util.function.Predicate<Reserve> release, String reason) {
        if (reservations.entrySet().removeIf(entry -> {
            if (!release.test(entry.getValue())) return false;
            stopSignal(entry.getKey(), reason);
            return true;
        })) changed();
        if (localLocks.values().removeIf(release)) changed();
    }

    private static boolean canCancelForReverse(ServerLevel level, Set<UUID> owners, Reserve lock) {
        if (!owners.contains(lock.train) || lock.points.isEmpty()) return false;
        for (var point : lock.points.keySet()) {
            if (!pointReady(level, point)) return false;
            var state = level.getBlockState(point);
            if (!(state.getBlock() instanceof TrackBlock.Turnout turnout)) return false;
            var panel = turnout.panel(state);
            if (panel == null || turnout.occupied(level, point, state, panel)) return false;
        }
        return true;
    }

    void localPointChanged(BlockPos pos, boolean reverse) {
        if (holdsPoint(pos)) return;
        if (reservations.entrySet().removeIf(entry -> {
            var route = entry.getValue();
            var required = route.points.get(pos);
            if (route.entered || required == null || required == reverse) return false;
            aspects.remove(entry.getKey());
            followingSignals.remove(entry.getKey());
            status.put(entry.getKey(), "Waiting for manual turnout alignment");
            return true;
        })) changed();
    }

    private String pointObstruction(ServerLevel level, BlockPos pos, boolean reverse, Set<UUID> routeOwners) {
        return pointObstruction(level, pos, reverse, routeOwners, null);
    }

    private String pointObstruction(ServerLevel level, BlockPos pos, boolean reverse, Set<UUID> routeOwners, @Nullable Reserve replacing) {
        if (!level.isLoaded(pos)) return "Track unavailable";
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof TrackBlock.Turnout turnout)) return "Turnout missing";
        var panel = turnout.panel(state);
        if (panel == null) return "Turnout missing";
        var opposite = locks().filter(lock -> lock != replacing && wantsOpposite(lock.points, pos, reverse)).toList();
        if (opposite.stream().anyMatch(lock -> !lock.entered || !routeOwners.contains(lock.train)))
            return "Turnout locked by a route";
        if ((!opposite.isEmpty() || state.getValue(BlockStateProperties.POWERED) != reverse) && turnout.occupied(level, pos, state, panel))
            return "Turnout occupied";
        return "";
    }

    private static boolean wantsOpposite(Map<BlockPos, Boolean> points, BlockPos pos, boolean reverse) {
        return Boolean.valueOf(!reverse).equals(points.get(pos));
    }

    private void cancelPriorAlignments(Map<BlockPos, Reserve> locks, Set<UUID> owners, Map<BlockPos, Boolean> points) {
        var entries = locks.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            var prior = entry.getValue();
            if (!prior.entered || !owners.contains(prior.train) || prior.points.isEmpty()) continue;
            if (prior.points.entrySet().stream().anyMatch(point -> wantsOpposite(points, point.getKey(), point.getValue()))) {
                if (locks == reservations) stopSignal(entry.getKey(), "Train changed ends");
                entries.remove();
                changed();
            }
        }
    }

    boolean allowsPointThrow(ServerLevel level, BlockPos point, boolean reverse, AutomaticPointThrowEvent.Source source) {
        var device = pointDevice(point);
        var candidate = device == null ? RailwayBlocks.Stand.standAt(level, point) : device.pos;
        var type = TracksideEquipment.SWITCH_MOTOR.type(level, candidate);
        var motor = type.map(ignored -> candidate);
        return !NeoForge.EVENT_BUS.post(new AutomaticPointThrowEvent(level, point, motor, type, reverse, source)).isCanceled();
    }

    boolean allowsPointThrows(ServerLevel level, Map<BlockPos, Boolean> points, AutomaticPointThrowEvent.Source source) {
        for (var point : points.entrySet()) {
            if (!aligned(level, point.getKey(), point.getValue())
                && !allowsPointThrow(level, point.getKey(), point.getValue(), source)) return false;
        }
        return true;
    }

    private void setPoint(ServerLevel level, BlockPos pos, boolean reverse) {
        if (!Boolean.valueOf(reverse).equals(controlledPoints.put(pos, reverse))) changed();
        var state = level.getBlockState(pos);
        if (state.getBlock() instanceof TrackBlock.Turnout turnout) turnout.refreshPower(level, pos);
    }

    void manualPoint(ServerLevel level, Tower tower, Device device) {
        setManualPoint(level, tower, device, !pointReversed(level, device));
    }

    String setManualPoint(ServerLevel level, Tower tower, Device device, boolean reverse) {
        if (!tower.manual || device.signal() || !device.tower.equals(tower.id)) return "Turnout is outside manual control";
        if (pointInterlocked(device.rail)) return "Cancel the active interlock before moving this turnout";
        if (!pointReady(level, device.rail)) {
            if (!Boolean.valueOf(reverse).equals(pendingPoints.put(device.rail, reverse))) changed();
            TrafficBoardSurvey.loadTurnout(level, device.rail);
            status.remove(device.pos);
            return "";
        }
        var state = level.getBlockState(device.rail);
        if (!(state.getBlock() instanceof TrackBlock.Turnout turnout) || turnout.panel(state) == null) return "Turnout missing";
        if (pendingPoints.remove(device.rail) != null) changed();
        setPoint(level, device.rail, reverse);
        status.remove(device.pos);
        return "";
    }

    static boolean pointReady(ServerLevel level, BlockPos point) {
        return level.isLoaded(point) && level.areEntitiesLoaded(ChunkPos.containing(point).pack());
    }

    private boolean pointReversed(ServerLevel level, Device device) {
        var queued = pendingPoints.get(device.rail);
        if (queued != null) return queued;
        return level.isLoaded(device.rail) ? level.getBlockState(device.rail)
            .getOptionalValue(BlockStateProperties.POWERED).orElse(false) : controlledPoints.getOrDefault(device.rail, false);
    }

    private void rememberPoint(ServerLevel level, BlockPos point) {
        if (controlledPoints.containsKey(point) || !level.isLoaded(point)) return;
        var state = level.getBlockState(point);
        if (state.getBlock() instanceof TrackBlock.Turnout) {
            controlledPoints.put(point, state.getValue(BlockStateProperties.POWERED));
            setDirty();
        }
    }

    void manualSignal(ServerLevel level, Tower tower, Device device) {
        setManualSignal(level, tower, device, !manualSignalRequested(device));
    }

    boolean manualSignalRequested(Device device) { return manualClear.contains(device.pos); }

    void trainPassedSignals(ServerLevel level, TrainVehicle leader, RailNetwork.Position start, double movement, double nose) {
        if (aspects.isEmpty() && manualClear.isEmpty()) return;
        var front = RailNetwork.advance(level, start, Math.copySign(nose, movement));
        if (front == null) front = start;
        if (movement < 0) front = new RailNetwork.Position(front.rail(), front.distance(), -front.forward());
        double remaining = Math.abs(movement);
        for (var span : RailRouting.lined(level, front, remaining + 1e-5).spans()) {
            var through = new RailRouting.Span(span.rail(), span.from(),
                span.from() + Math.min(remaining, span.length()) * span.direction(), span.direction());
            for (var hit : encounters(level, through)) {
                var signal = hit.device;
                if (controller(signal.tower) != null || aspect(signal.pos) == Aspect.STOP) continue;
                var reservation = reservations.get(signal.pos);
                if (reservation != null && !reservation.entered) {
                    if (leader.loadedTrain(level).stream().anyMatch(car -> car.getUUID().equals(reservation.train))) {
                        reservations.put(signal.pos, reservation.enteredRoute());
                    } else reservations.remove(signal.pos);
                }
                manualClear.remove(signal.pos);
                deny(signal, "Train passed signal");
                changed();
            }
            remaining -= span.length();
            if (remaining <= 1e-5) break;
        }
    }

    void setManualSignal(ServerLevel level, Tower tower, Device device, boolean requested) {
        if (!tower.manual || requested && (tower.allStop || signalInterlocked(device.pos))
            || !device.signal() || !device.tower.equals(tower.id)) return;
        if (!requested) aspects.remove(device.pos);
        if (requested ? manualClear.add(device.pos) : manualClear.remove(device.pos)) changed();
        status.put(device.pos, requested ? "" : "Held at stop");
    }

    void clearInterlockSignals(Set<BlockPos> clear, Set<BlockPos> opposing) {
        for (var signal : opposing) stopSignal(signal, "Opposite direction held at Stop");
        for (var signal : clear) {
            manualClear.add(signal);
            status.remove(signal);
        }
        changed();
    }

    Snapshot snapshot(ServerLevel level, Tower tower) {
        var views = devices(tower.id).stream().map(device -> {
            String message = detectorHolding(device.pos) ? detectorHoldMessage(device.pos) : status.getOrDefault(device.pos, "");
            if (!device.signal() && pendingPoints.containsKey(device.rail) && message.isEmpty()) message = "Turnout command queued";
            return new DeviceView(device, aspect(level, device.pos), !device.signal() && pointReversed(level, device), message, false);
        }).toList();
        var diagram = TrafficDiagram.build(level, tower, views);
        var known = diagrams.get(tower.id());
        var current = SavedTrafficDiagram.capture(tower.id(), diagram);
        boolean retained = !current.complete() && known != null && known.matches(views)
            && (known.complete() || known.sections().size() >= current.sections().size());
        if (retained) {
            var observed = known.observe(diagram);
            if (!observed.equals(known)) {
                diagrams.put(tower.id(), observed);
                setDirty();
            }
            diagram = observed.restore(diagram);
        } else if (!views.isEmpty() && (current.complete() || !current.sections().isEmpty())) {
            if (known != null && current.complete() && diagram.edges().stream().anyMatch(TrafficDiagram.Edge::unknown)) {
                current = current.retainUnknown(known, diagram);
                diagram = current.restore(diagram);
            }
            if (!current.equals(known)) {
                diagrams.put(tower.id(), current);
                setDirty();
            }
        } else if (known != null) {
            diagrams.remove(tower.id());
            setDirty();
        }
        return new Snapshot(revision, tower, diagram.devices(), diagram.anchors(), diagram.edges(),
            diagram.travel(), diagram.missingChunks(), current.complete() || retained && known.complete());
    }

    Set<UUID> reserveAhead(ServerLevel level, TrainVehicle train, RailRouting.Path path) {
        return reserveAhead(level, train, path, DISPATCH_LOOKAHEAD);
    }

    void prepareServiceRoute(ServerLevel level, TrainVehicle train, RailRouting.Path path, boolean changedEnds) {
        reserveAhead(level, train, path);
        alignLocalApproach(level, train, path, changedEnds, null);
    }

    ServicePlan planService(ServerLevel level, TrainVehicle train, RailNetwork.Position front, RailNetwork.@Nullable Position rear,
                            int direction, boolean eitherCab, List<RailRouting.Goal> goals, double trainLength,
                            List<RailOccupancy.Range> occupied) {
        return planService(level, train, front, rear, direction, eitherCab, goals, trainLength, occupied, Set.of());
    }

    @Nullable ServicePlan recoverServiceAlignment(ServerLevel level, TrainVehicle train, RailNetwork.Position front,
                                                 RailNetwork.@Nullable Position rear, int direction, boolean eitherCab,
                                                 List<RailRouting.Goal> goals, double trainLength) {
        var owners = train.loadedTrain(level).stream().map(TrainVehicle::getUUID).collect(java.util.stream.Collectors.toSet());
        var releasable = java.util.stream.Stream.concat(reservations.values().stream(), localLocks.values().stream())
            .filter(lock -> canCancelForReverse(level, owners, lock)).collect(java.util.stream.Collectors.toSet());
        if (releasable.isEmpty()) return null;
        var points = new HashSet<BlockPos>();
        releasable.forEach(lock -> points.addAll(lock.points.keySet()));
        locks().filter(lock -> !releasable.contains(lock)).forEach(lock -> points.removeAll(lock.points.keySet()));
        manualInterlocks.values().forEach(lock -> points.removeAll(lock.points));
        if (points.isEmpty()) return null;

        // A coach can still occupy its arrival block after clearing the points it needs to re-line for departure.
        var plan = planService(level, train, front, rear, direction, eitherCab, goals, trainLength, List.of(), points);
        var path = plan.search.path();
        if (path == null) return null;
        var changes = new HashSet<BlockPos>();
        for (var span : path.spans()) {
            approachPoints(level, span).forEach((point, reverse) -> {
                if (points.contains(point) && !aligned(level, point, reverse)) changes.add(point);
            });
        }
        if (changes.isEmpty()) return null;
        releaseServiceAlignments(lock -> releasable.contains(lock) && lock.points.keySet().stream().anyMatch(changes::contains),
            "Train replanning its route");
        return plan;
    }

    private ServicePlan planService(ServerLevel level, TrainVehicle train, RailNetwork.Position front, RailNetwork.@Nullable Position rear,
                                    int direction, boolean eitherCab, List<RailRouting.Goal> goals, double trainLength,
                                    List<RailOccupancy.Range> occupied, Set<BlockPos> releasablePoints) {
        var direct = serviceLeg(level, train, front, rear, direction, eitherCab, goals, 0, occupied, releasablePoints);
        if (direct.search.path() != null || trainLength == 0) return direct;
        var reversal = serviceLeg(level, train, front, rear, direction, eitherCab, goals, trainLength, occupied, releasablePoints);
        if (reversal.search.path() != null) return reversal;
        return new ServicePlan(direct.direction, combineUnloaded(direct.search, reversal.search));
    }

    private ServicePlan serviceLeg(ServerLevel level, TrainVehicle train, RailNetwork.Position front,
                                   RailNetwork.@Nullable Position rear, int direction, boolean eitherCab,
                                   List<RailRouting.Goal> goals, double trainLength, List<RailOccupancy.Range> occupied,
                                   Set<BlockPos> releasablePoints) {
        if (!eitherCab) {
            var start = direction > 0 ? front : rear;
            return new ServicePlan(direction, start == null ? new RailRouting.Search(null, Set.of())
                : servicePath(level, train, start, goals, goals, trainLength, train.automaticEndLength(level, direction),
                    train.automaticEndLength(level, -direction), occupied, releasablePoints));
        }
        var forward = servicePath(level, train, front, goals, goals, trainLength,
            train.automaticEndLength(level, 1), train.automaticEndLength(level, -1), occupied, releasablePoints);
        if (rear == null) return new ServicePlan(1, forward);
        var reverse = servicePath(level, train, rear, goals, goals, trainLength,
            train.automaticEndLength(level, -1), train.automaticEndLength(level, 1), occupied, releasablePoints);
        if (forward.path() == null && reverse.path() == null) return new ServicePlan(direction, combineUnloaded(forward, reverse));
        return reverse.length() + 1e-5 < forward.length() ? new ServicePlan(-1, reverse) : new ServicePlan(1, forward);
    }

    ServicePlan planFromEitherEnd(ServerLevel level, TrainVehicle train, RailNetwork.Position front, RailNetwork.Position rear,
                            int direction, boolean eitherEnd, List<RailRouting.Goal> frontGoals,
                            List<RailRouting.Goal> rearGoals, double reversalLength, List<RailOccupancy.Range> occupied) {
        double frontLength = train.automaticEndLength(level, 1);
        double rearLength = train.automaticEndLength(level, -1);
        var forward = eitherEnd || direction > 0 ? servicePath(level, train, front, frontGoals, rearGoals,
            reversalLength, frontLength, rearLength, occupied, Set.of()) : new RailRouting.Search(null, Set.of());
        var reverse = eitherEnd || direction < 0 ? servicePath(level, train, rear, rearGoals, frontGoals,
            reversalLength, rearLength, frontLength, occupied, Set.of()) : new RailRouting.Search(null, Set.of());
        if (forward.path() == null && reverse.path() == null) return new ServicePlan(direction, combineUnloaded(forward, reverse));
        return reverse.length() + 1e-5 < forward.length() ? new ServicePlan(-1, reverse) : new ServicePlan(1, forward);
    }

    private static RailRouting.Search combineUnloaded(RailRouting.Search first, RailRouting.Search second) {
        var unloaded = new LinkedHashSet<>(first.unloaded());
        unloaded.addAll(second.unloaded());
        return new RailRouting.Search(null, unloaded);
    }

    private RailRouting.Search servicePath(ServerLevel level, TrainVehicle train, RailNetwork.Position start,
                                          List<RailRouting.Goal> goals, List<RailRouting.Goal> reverseGoals, double trainLength,
                                          double frontLength, double rearLength, List<RailOccupancy.Range> occupied,
                                          Set<BlockPos> releasablePoints) {
        return RailRouting.planService(level, start, goals, reverseGoals, trainLength, frontLength, rearLength, occupied,
            span -> serviceSpanAllowed(level, train, span, releasablePoints));
    }

    RailRouting.@Nullable Path passingRefuge(ServerLevel level, TrainVehicle train, RailNetwork.Position start,
                                            int direction, RailRouting.Path passingTrack) {
        var occupied = occupiedRoutes(level, train);
        var main = passingTrack.spans().stream().map(span -> RailOccupancy.exactRange(level, span)).toList();
        return RailRouting.passingRefuge(level, start, train.consistLength(level), train.automaticEndLength(level, direction) / 2,
            main, occupied, span -> serviceSpanAllowed(level, train, span, Set.of()));
    }

    private boolean serviceSpanAllowed(ServerLevel level, TrainVehicle train, RailRouting.Span span, Set<BlockPos> releasablePoints) {
        var footprint = List.of(RailOccupancy.exactRange(level, span));
        if (manualInterlocks.values().stream().anyMatch(route -> route.train != null && !belongsToTrain(level, train, route.train)
            && RailOccupancy.intersects(level, footprint, route.blocks))) return false;
        for (var point : approachPoints(level, span).entrySet()) {
            var stand = pointDevice(point.getKey());
            if ((stand == null || underManualControl(stand)
                || pointInterlocked(point.getKey()) && !releasablePoints.contains(point.getKey()))
                && !aligned(level, point.getKey(), point.getValue())) return false;
        }
        return true;
    }

    boolean serviceRouteExists(ServerLevel level, TrainVehicle train, RailNetwork.Position front, RailNetwork.@Nullable Position rear,
                               int direction, boolean eitherEnd, List<RailRouting.Goal> frontGoals,
                               List<RailRouting.Goal> rearGoals, double reversalLength) {
        double frontLength = train.automaticEndLength(level, 1);
        double rearLength = train.automaticEndLength(level, -1);
        if ((eitherEnd || direction > 0) && RailRouting.planService(level, front, frontGoals, rearGoals,
            reversalLength, frontLength, rearLength, List.of(), span -> true).path() != null) return true;
        return (eitherEnd || direction < 0) && rear != null && RailRouting.planService(level, rear, rearGoals, frontGoals,
            reversalLength, rearLength, frontLength, List.of(), span -> true).path() != null;
    }

    boolean canFollow(ServerLevel level, TrainVehicle train, RailRouting.Span span) {
        var footprint = List.of(RailOccupancy.exactRange(level, span));
        if (manualInterlocks.values().stream().anyMatch(route -> route.train != null && !belongsToTrain(level, train, route.train)
            && RailOccupancy.intersects(level, footprint, route.blocks))) return false;
        if (locks().anyMatch(route -> !belongsToTrain(level, train, route.train)
            && RailOccupancy.intersects(level, footprint, route.footprint()))) return false;
        for (var point : approachPoints(level, span).entrySet()) {
            if (cancelledEntries.contains(point.getKey()) || !aligned(level, point.getKey(), point.getValue())) return false;
            if (locks().anyMatch(lock -> lock.points.containsKey(point.getKey()) && !belongsToTrain(level, train, lock.train))) return false;
            var device = pointDevice(point.getKey());
            if (device != null && !underManualControl(device) && !pointInterlocked(point.getKey())) return false;
        }
        return true;
    }

    boolean signalAllows(TrainVehicle train, Device signal, ServerLevel level) {
        if (aspect(level, signal.pos) == Aspect.STOP) return false;
        var manual = manualInterlockAt(signal.pos);
        if (manual != null) return manual.train == null || belongsToTrain(level, train, manual.train);
        var auto = reservations.get(signal.pos);
        return auto == null || belongsToTrain(level, train, auto.train);
    }

    private static boolean belongsToTrain(ServerLevel level, TrainVehicle train, UUID owner) {
        return owner.equals(train.getUUID()) || train.loadedTrain(level).stream().anyMatch(car -> owner.equals(car.getUUID()));
    }

    boolean wouldPassStop(ServerLevel level, TrainVehicle train, RailNetwork.Position lead, double movement, double nose) {
        var front = RailNetwork.advance(level, lead, Math.copySign(nose, movement));
        if (front == null) front = lead;
        if (movement < 0) front = new RailNetwork.Position(front.rail(), front.distance(), -front.forward());
        double remaining = Math.abs(movement);
        for (var span : RailRouting.lined(level, front, remaining + 1e-5).spans()) {
            var through = new RailRouting.Span(span.rail(), span.from(),
                span.from() + Math.min(remaining, span.length()) * span.direction(), span.direction());
            if (encounters(level, through).stream().anyMatch(hit -> !signalAllows(train, hit.device, level))) return true;
            remaining -= span.length();
            if (remaining <= 1e-5) break;
        }
        return false;
    }

    CabRoute reserveCabRoute(ServerLevel level, TrainVehicle train, RailRouting.Path path) {
        Set<BlockPos> approaches = new HashSet<>();
        if (!alignLocalApproach(level, train, path, false, approaches)) return new CabRoute(Set.of(), Set.copyOf(approaches));
        // A cab may stop within a signal block. Reserve its exit lead before clearing the entry.
        var authority = RailRouting.continueLined(level, path, MAX_AUTHORITY);
        return new CabRoute(reserveAhead(level, train, authority, Math.min(DISPATCH_LOOKAHEAD, path.length())),
            Set.copyOf(approaches));
    }

    private boolean alignLocalApproach(ServerLevel level, TrainVehicle train, RailRouting.Path path,
                                       boolean changedEnds, @Nullable Set<BlockPos> approaches) {
        var work = TrackProtection.activeWork(level);
        double distance = 0;
        for (var span : path.spans()) {
            if (distance >= 12) break;
            var signal = nextSignal(level, span, null);
            // A signal can be inside a turnout span. Only the track beyond that head belongs to its reservation.
            var before = signal == null ? span : new RailRouting.Span(span.rail(), span.from(), signal.distance(), span.direction());
            if (before.length() > 1e-5) {
                if (closed(level, before, work)) break;
                var required = approachPoints(level, before);
                if (!alignLocal(level, train, before, required, changedEnds).isEmpty()) return false;
                if (approaches != null && required.keySet().stream().anyMatch(this::holdsPoint)) approaches.add(span.rail().root());
            }
            if (signal != null) break;
            distance += span.length();
        }
        return true;
    }

    private Set<UUID> reserveAhead(ServerLevel level, TrainVehicle train, RailRouting.Path path, double requestDistance) {
        List<Device> granted = new ArrayList<>();
        Set<UUID> seen = new HashSet<>();
        var work = TrackProtection.activeWork(level);
        double distance = 0;
        advance:
        for (var span : path.spans()) {
            for (var encounter : encounters(level, span)) {
                var signal = encounter.device();
                double boundary = distance + Math.abs(encounter.distance() - span.from());
                if (boundary > requestDistance) break advance;
                if (closed(level, new RailRouting.Span(span.rail(), span.from(), encounter.distance(), span.direction()), work))
                    break advance;
                if (!seen.add(signal.id)) continue;
                if (!authorize(level, train, signal, path, work)) break advance;
                granted.add(signal);
                if (granted.size() >= LOOKAHEAD_SIGNALS) break advance;
            }
            distance += span.length();
            if (distance > requestDistance || closed(level, span, work)) break;
        }
        // Read the aspect ahead after the tower has decided which downstream routes can clear.
        for (var signal : granted.reversed()) {
            if (controller(signal.tower) != null) continue;
            Aspect aspect = aspect(signal.pos);
            if (!manualSignalRequested(signal) && aspect != Aspect.DIVERGING && aspect != Aspect.STOP)
                aspects.put(signal.pos, approachAspect(level, signal.pos));
        }
        return granted.stream().map(Device::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** The signal at the front of the request owns the reservation until the train's tail clears it. */
    boolean authorize(ServerLevel level, TrainVehicle train, Device signal, RailRouting.Path path) {
        return authorize(level, train, signal, path, TrackProtection.activeWork(level));
    }

    boolean authorize(ServerLevel level, TrainVehicle train, Device signal, RailRouting.Path path,
                      List<RailOccupancy.Range> work) {
        return authorize(level, train, signal, path, work, 0, LOOKAHEAD_SIGNALS);
    }

    private boolean authorize(ServerLevel level, TrainVehicle train, Device signal, RailRouting.Path path,
                              List<RailOccupancy.Range> work, double requiredLead, int signalsLeft) {
        if (level.isLoaded(signal.pos) && !(level.getBlockState(signal.pos).getBlock() instanceof TrafficSignal)) return false;
        if (controller(signal.tower) != null) return requiredLead <= 1e-5 && signalAllows(train, signal, level);
        Tower tower = tower(signal.tower);
        if (tower == null) return false;
        if (tower.allStop || cancelledEntries.contains(signal.pos) || detectorHolding(signal.pos)) return false;
        if (tower.manual || manualInterlockAt(signal.pos) != null) return signalAllows(train, signal, level);
        UUID id = train.getUUID();
        Reserve existing = reservations.get(signal.pos);
        UUID previousOwner = existing == null ? id : existing.train;
        if (!previousOwner.equals(id) && train.loadedTrain(level).stream().noneMatch(car -> car.getUUID().equals(previousOwner))) return false;
        if (existing != null && !existing.entered && train.passedSignal(signal)) {
            existing = existing.enteredRoute();
            reservations.put(signal.pos, existing);
            aspects.remove(signal.pos);
            changed();
        }
        if (existing != null && existing.entered) {
            String protection = protection(level, existing, work);
            return protection.isEmpty() ? requiredLead <= 1e-5 : deny(signal, protection);
        }
        List<RailRouting.Span> route = section(level, signal, path);
        Set<BlockPos> roots = new HashSet<>();
        Map<BlockPos, Boolean> points = new LinkedHashMap<>();
        double exit = 0;
        boolean diverging = false;
        for (var span : route) {
            var condition = TrackProtection.status(level, span.rail(), span.from(), span.to());
            if (condition != TrackProtection.Status.OPEN) return deny(signal, condition.description);
            if (TrackProtection.worksOn(level, span, work)) return deny(signal, "Active maintenance equipment");
            roots.add(span.rail().root());
            var required = approachPoints(level, span);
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
        String foreign = foreignPointOwner(tower.id, points.keySet());
        if (!foreign.isEmpty()) {
            if (existing != null && reservations.remove(signal.pos, existing)) changed();
            return deny(signal, foreign);
        }
        double length = train.consistLength(level);
        if (roots.isEmpty()) return deny(signal, "Track unavailable");
        double clearance = Math.max(requiredLead, points.isEmpty() ? 0 : length);
        var last = route.getLast();
        var next = nextSignal(level, new RailRouting.Span(last.rail(), last.to(), last.to(), last.direction()), signal);
        if (train.trolleyAutomatic() && !points.isEmpty() && next != null
            && arrivalTrackOccupied(level, train, path, last, next)) {
            // Keep the turnout and the shared station lead available to a train leaving the platform.
            if (existing != null && reservations.remove(signal.pos, existing)) changed();
            return deny(signal, "Waiting for the station lead to clear at " + equipmentName(next.device.pos));
        }
        if (exit + 1e-5 < clearance && (next == null || signalsLeft <= 1)) return deny(signal, "Exit too short");
        var footprint = route.stream().map(span -> RailOccupancy.exactRange(level, span)).toList();
        if (manualInterlocks.values().stream().anyMatch(lock -> lock.points.stream().anyMatch(points::containsKey)
            || RailOccupancy.intersects(level, footprint, lock.blocks))) return deny(signal, "Route interlocked by the dispatcher");
        if (existing != null && (!existing.points.equals(points)
            || !existing.footprint().containsAll(footprint))) return false;
        if (conflict(level, train, signal, footprint)) return deny(signal, "Track occupied or reserved");

        for (var alignment : points.entrySet()) {
            Device stand = pointDevice(alignment.getKey());
            if ((stand == null || towers.get(stand.tower).manual)
                && !aligned(level, alignment.getKey(), alignment.getValue())) {
                return deny(signal, "Waiting for manual turnout alignment");
            }
        }
        Set<UUID> owners = points.isEmpty() ? Set.of()
            : train.loadedTrain(level).stream().map(TrainVehicle::getUUID).collect(java.util.stream.Collectors.toSet());
        Map<BlockPos, Boolean> commands = new LinkedHashMap<>();
        for (var alignment : points.entrySet()) {
            if (!holdsPoint(alignment.getKey())) continue;
            if (locks().anyMatch(lock -> lock.points.containsKey(alignment.getKey()) && !belongsToTrain(level, train, lock.train)))
                return deny(signal, "Turnout interlocked for another train");
            String reason = pointObstruction(level, alignment.getKey(), alignment.getValue(), owners, existing);
            if (!reason.isEmpty()) return deny(signal, reason);
            commands.put(alignment.getKey(), alignment.getValue());
        }
        if (!allowsPointThrows(level, commands, AutomaticPointThrowEvent.Source.AUTOMATIC_DISPATCH)) {
            return deny(signal, "Automatic turnout alignment denied");
        }
        if (exit + 1e-5 < clearance) {
            // A short block after the points can use the next signal's cleared lead to fit the train.
            if (!authorize(level, train, next.device, path, work, clearance - exit, signalsLeft - 1))
                return deny(signal, "Exit held at " + equipmentName(next.device.pos));
            for (var alignment : commands.entrySet()) {
                String reason = pointObstruction(level, alignment.getKey(), alignment.getValue(), owners, existing);
                if (!reason.isEmpty()) return deny(signal, reason);
            }
        }
        if (!owners.isEmpty() && !commands.isEmpty()) {
            cancelPriorAlignments(reservations, owners, commands);
            cancelPriorAlignments(localLocks, owners, commands);
        }
        commands.forEach((pos, reverse) -> setPoint(level, pos, reverse));
        if (commands.entrySet().stream().anyMatch(point -> !aligned(level, point.getKey(), point.getValue()))) {
            return deny(signal, "Waiting for turnout alignment");
        }
        var replacement = new Reserve(id, Set.copyOf(roots), Map.copyOf(points), false, List.of(), footprint);
        if (existing == null) {
            reservations.put(signal.pos, replacement);
            changed();
        }
        if (next == null) followingSignals.remove(signal.pos);
        else followingSignals.put(signal.pos, next.device.pos);
        aspects.put(signal.pos, diverging ? Aspect.DIVERGING : approachAspect(level, signal.pos));
        status.put(signal.pos, "");
        return true;
    }

    private boolean arrivalTrackOccupied(ServerLevel level, TrainVehicle train, RailRouting.Path path,
                                         RailRouting.Span approach, Encounter entry) {
        double at = entry.distance;
        var reverse = new RailRouting.Span(approach.rail(), at, at, -approach.direction());
        if (encounters(level, reverse).isEmpty()) return false;
        var arrival = section(level, entry.device, path);
        if (arrival.isEmpty()) return false;
        var last = arrival.getLast();
        var destination = path.spans().getLast();
        if (!last.key().equals(destination.key()) || Math.abs(last.to() - destination.to()) > 1e-5) return false;
        var platform = arrival.stream().map(span -> RailOccupancy.exactRange(level, span)).toList();
        return conflict(level, train, null, platform);
    }

    private Aspect approachAspect(ServerLevel level, BlockPos entry) {
        BlockPos next = followingSignals.get(entry);
        if (next == null) return Aspect.CLEAR;
        return switch (aspect(level, next)) {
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
        // An uninterrupted lead protects the known route up to the planned stop or the next signal.
        if (lastControlled < 0) return route;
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

    private String foreignPointOwner(UUID tower, Set<BlockPos> points) {
        for (var point : points) {
            var stand = pointDevice(point);
            if (stand != null && !stand.tower.equals(tower)) return "Turnout controlled by " + towers.get(stand.tower).name;
        }
        return "";
    }

    String alignLocal(ServerLevel level, TrainVehicle train, RailRouting.Span span) {
        return alignLocal(level, train, span, false);
    }

    String alignLocal(ServerLevel level, TrainVehicle train, RailRouting.Span span, boolean changedEnds) {
        return alignLocal(level, train, span, approachPoints(level, span), changedEnds);
    }

    private String alignLocal(ServerLevel level, TrainVehicle train, RailRouting.Span span, Map<BlockPos, Boolean> required,
                              boolean changedEnds) {
        if (required.isEmpty()) return "";
        var rail = span.rail();
        var footprint = List.of(RailOccupancy.exactRange(level, span));
        if (required.keySet().stream().anyMatch(cancelledEntries::contains)) return "Interlock cancelled";
        var manual = manualInterlocks.values().stream().filter(route -> route.points.stream().anyMatch(required::containsKey)
            || RailOccupancy.intersects(level, route.blocks, footprint)).findFirst().orElse(null);
        if (manual != null) {
            if (manual.train != null && !belongsToTrain(level, train, manual.train)) return "Route interlocked by the dispatcher";
            return required.entrySet().stream().allMatch(point -> aligned(level, point.getKey(), point.getValue()))
                ? "" : "Waiting for the interlocked route";
        }
        if (conflict(level, train, null, footprint)) return "Waiting for turnout block to clear";
        Set<UUID> owners = changedEnds ? train.loadedTrain(level).stream().map(TrainVehicle::getUUID)
            .collect(java.util.stream.Collectors.toSet()) : Set.of();
        Map<BlockPos, Boolean> controlled = new LinkedHashMap<>();
        for (var point : required.entrySet()) {
            var stand = pointDevice(point.getKey());
            if ((stand == null || towers.get(stand.tower).manual) && !aligned(level, point.getKey(), point.getValue()))
                return "Waiting for manual turnout alignment";
            if (stand != null && !towers.get(stand.tower).manual) {
                String obstruction = pointObstruction(level, point.getKey(), point.getValue(), owners);
                if (!obstruction.isEmpty()) return equipmentName(stand.pos) + " · " + obstruction;
                controlled.put(point.getKey(), point.getValue());
            }
        }
        if (controlled.isEmpty()) return "";
        if (!allowsPointThrows(level, controlled, AutomaticPointThrowEvent.Source.AUTOMATIC_DISPATCH)) {
            return "Automatic turnout alignment denied";
        }
        if (changedEnds) {
            cancelPriorAlignments(reservations, owners, controlled);
            cancelPriorAlignments(localLocks, owners, controlled);
        }
        var existing = localLocks.get(rail.root());
        if (existing != null) return belongsToTrain(level, train, existing.train) ? "" : "Turnout interlocked for another train";
        controlled.forEach((point, reverse) -> setPoint(level, point, reverse));
        if (controlled.entrySet().stream().anyMatch(point -> !aligned(level, point.getKey(), point.getValue()))) {
            return "Waiting for turnout alignment";
        }
        localLocks.put(rail.root(), new Reserve(train.getUUID(), Set.of(rail.root()), Map.copyOf(controlled), false, footprint, List.of()));
        changed();
        return "";
    }

    private boolean conflict(ServerLevel level, @Nullable TrainVehicle train, @Nullable Device granting, List<RailOccupancy.Range> footprint) {
        var own = train == null ? List.<TrainVehicle>of() : train.loadedTrain(level);
        var owners = own.stream().map(TrainVehicle::getUUID).collect(java.util.stream.Collectors.toSet());
        if (manualInterlocks.values().stream().anyMatch(lock -> (train == null || lock.train != null && !owners.contains(lock.train))
            && RailOccupancy.intersects(level, lock.blocks, footprint))) return true;
        if (reservations.entrySet().stream().anyMatch(entry -> {
            var lock = entry.getValue();
            return (granting == null || !granting.pos.equals(entry.getKey())) && !owners.contains(lock.train)
                && RailOccupancy.intersects(level, lock.footprint(), footprint);
        }) || otherLocks().anyMatch(lock -> !owners.contains(lock.train)
            && RailOccupancy.intersects(level, lock.footprint(), footprint))) return true;
        for (var entity : level.getAllEntities()) {
            if (!own.contains(entity) && RailOccupancy.intersects(level, footprint, RailOccupancy.vehicle(level, entity))) return true;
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

    static Map<BlockPos, Boolean> approachPoints(ServerLevel level, RailRouting.Span span) {
        var required = new LinkedHashMap<>(points(level, span.rail()));
        if (required.isEmpty()) return required;
        var range = RailOccupancy.exactRange(level, span);
        required.keySet().removeIf(point -> {
            var state = level.getBlockState(point);
            if (!(state.getBlock() instanceof TrackBlock.Turnout turnout)) return true;
            var panel = turnout.panel(state);
            return panel == null || panel.blades().stream().filter(blade -> blade.route() == span.rail().route())
                .noneMatch(blade -> Math.min(blade.distance(0), blade.distance(1)) <= range.last() + 1e-5
                    && Math.max(blade.distance(0), blade.distance(1)) >= range.first() - 1e-5);
        });
        return required;
    }

    void tick(ServerLevel level) {
        if (devices.isEmpty() && localLocks.isEmpty() && reservations.isEmpty() && releasedRoutes.isEmpty()) return;
        if (level.getGameTime() % 4 == 0) {
            revokeClosedAuthorities(level);
            refreshLocks(level, reservations, true);
            refreshLocks(level, localLocks, false);
            if (releasedRoutes.removeIf(route -> {
                if (TrolleyTickets.restoring(level, route.train)
                    || !(level.getEntity(route.train) instanceof TrainVehicle train) || !train.consistLoaded(level)) return false;
                return train.loadedTrain(level).stream().noneMatch(car ->
                    RailOccupancy.intersects(level, route.footprint(), RailOccupancy.train(level, car)));
            })) changed();
            if (controlledPoints.keySet().removeIf(pos -> !holdsPoint(pos))) changed();
            for (var entry : Map.copyOf(pendingPoints).entrySet()) {
                var pos = entry.getKey();
                if (!pointReady(level, pos)) continue;
                var point = pointDevice(pos);
                if (point != null) setManualPoint(level, towers.get(point.tower), point, entry.getValue());
            }
        }
        if (level.getGameTime() % 20 == 0) {
            for (var device : devices.values()) {
                if (!device.signal() && tower(device.tower) != null) rememberPoint(level, device.rail);
            }
        }
    }

    private static boolean closed(ServerLevel level, RailRouting.Span span, List<RailOccupancy.Range> work) {
        return TrackProtection.status(level, span.rail(), span.from(), span.to()) != TrackProtection.Status.OPEN
            || TrackProtection.worksOn(level, span, work);
    }

    private void revokeClosedAuthorities(ServerLevel level) {
        if (reservations.isEmpty()) return;
        var work = TrackProtection.activeWork(level);
        var entries = reservations.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            var reservation = entry.getValue();
            if (reservation.entered) continue;
            var signal = device(entry.getKey());
            if (signal == null) continue;
            String closure = foreignPointOwner(signal.tower, reservation.points.keySet());
            if (closure.isEmpty() && aspect(entry.getKey()) != Aspect.STOP) closure = protection(level, reservation, work);
            if (closure.isEmpty()) continue;
            deny(signal, closure);
            if (level.getEntity(reservation.train) instanceof TrainVehicle train && train.passedSignal(signal))
                entry.setValue(reservation.enteredRoute());
            changed();
        }
    }

    private static String protection(ServerLevel level, Reserve reservation, List<RailOccupancy.Range> work) {
        for (var range : reservation.trackSpans()) {
            var status = TrackProtection.status(level, range);
            if (status != TrackProtection.Status.OPEN) return status.description;
        }
        return RailOccupancy.intersects(level, reservation.footprint(), work) ? "Active maintenance equipment" : "";
    }

    private void refreshLocks(ServerLevel level, Map<BlockPos, Reserve> pending, boolean signalLocks) {
        var entries = pending.entrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            Reserve reservation = entry.getValue();
            var device = signalLocks ? device(entry.getKey()) : null;
            if (TrolleyTickets.restoring(level, reservation.train)) continue;
            var entity = level.getEntity(reservation.train);
            if (!(entity instanceof TrainVehicle train)) continue;
            var footprint = train.loadedTrain(level).stream().flatMap(car -> RailOccupancy.train(level, car).stream()).toList();
            boolean occupied = RailOccupancy.intersects(level, reservation.footprint(), footprint);
            boolean passed = device != null && train.passedSignal(device);
            if (passed || !signalLocks && occupied) {
                if (!reservation.entered) {
                    reservation = reservation.enteredRoute();
                    entry.setValue(reservation);
                    changed();
                }
                if (passed) aspects.remove(entry.getKey());
            }
            if (occupied) continue;
            if (!reservation.entered && (device != null && train.approachingSignal(level, device)
                || !signalLocks && train.approachingRail(entry.getKey()))) {
                continue;
            }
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
        removed |= localLocks.values().removeIf(lock -> lock.train.equals(id));
        removed |= releasedRoutes.removeIf(lock -> lock.train.equals(id));
        if (removed) changed();
    }
}
