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
import net.minecraft.world.level.ChunkPos;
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

    private record EquipmentName(BlockPos pos, String name) {
        private static final Codec<EquipmentName> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(EquipmentName::pos),
            Codec.STRING.fieldOf("name").forGetter(EquipmentName::name)
        ).apply(i, EquipmentName::new));
    }

    record Snapshot(long revision, Tower tower, List<DeviceView> devices, List<Integer> anchors, List<TrafficDiagram.Edge> edges,
                    Set<ChunkPos> missingChunks) {}
    record DeviceView(Device device, Aspect aspect, boolean reversed, String status, boolean local) {}
    record Encounter(Device device, double distance) {}
    record CabRoute(Set<UUID> signals, Set<BlockPos> approaches) {}
    private record Alignment(BlockPos pos, boolean reverse) {
        static final Codec<Alignment> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(Alignment::pos),
            Codec.BOOL.fieldOf("reverse").forGetter(Alignment::reverse)
        ).apply(i, Alignment::new));
    }

    private record Reserve(UUID train, Set<BlockPos> rails, Map<BlockPos, Boolean> points, boolean entered,
                           List<RailOccupancy.Range> ranges, List<RailOccupancy.Range> track) {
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
            RailOccupancy.Range.CODEC.listOf().optionalFieldOf("ranges", List.of()).forGetter(Reserve::ranges),
            RailOccupancy.Range.CODEC.listOf().optionalFieldOf("track", List.of()).forGetter(Reserve::track)
        ).apply(i, Reserve::new));

        List<RailOccupancy.Range> footprint() {
            if (!track.isEmpty()) return track;
            return ranges.isEmpty() ? rails.stream().map(RailOccupancy.Range::whole).toList() : ranges;
        }

        List<RailOccupancy.Range> trackSpans() { return track.isEmpty() ? footprint() : track; }

        Reserve enteredRoute() { return entered ? this : new Reserve(train, rails, points, true, ranges, track); }

        Reserve withPoints(Map<BlockPos, Boolean> aligned) { return new Reserve(train, rails, aligned, entered, ranges, track); }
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
    static final int MAX_EQUIPMENT_NAME = 48;

    private static final SavedDataType<TrafficControl> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "traffic_control"), TrafficControl::new,
        RecordCodecBuilder.create(i -> i.group(
            Tower.CODEC.listOf().fieldOf("towers").forGetter(data -> List.copyOf(data.towers.values())),
            Device.CODEC.listOf().fieldOf("devices").forGetter(data -> List.copyOf(data.devices.values())),
            SavedLock.CODEC.listOf().optionalFieldOf("locks", List.of()).forGetter(TrafficControl::savedLocks),
            EquipmentName.CODEC.listOf().optionalFieldOf("equipmentNames", List.of()).forGetter(data ->
                data.equipmentNames.entrySet().stream().map(entry -> new EquipmentName(entry.getKey(), entry.getValue())).toList()),
            Reserve.CODEC.listOf().optionalFieldOf("releasedRoutes", List.of()).forGetter(data -> List.copyOf(data.releasedRoutes))
        ).apply(i, TrafficControl::new)));

    private final Map<UUID, Tower> towers = new HashMap<>();
    private final Map<BlockPos, Device> devices = new HashMap<>();
    private final Map<BlockPos, String> equipmentNames = new HashMap<>();
    private final Map<BlockPos, Aspect> aspects = new HashMap<>();
    private final Map<BlockPos, BlockPos> followingSignals = new HashMap<>();
    private final Set<BlockPos> manualClear = new HashSet<>();
    private final Map<BlockPos, String> status = new HashMap<>();
    private final Map<BlockPos, Reserve> reservations = new HashMap<>();
    private final Map<BlockPos, Reserve> localLocks = new HashMap<>();
    private final List<Reserve> releasedRoutes = new ArrayList<>();
    private final Map<BlockPos, Boolean> controlledPoints = new HashMap<>();
    private long revision;

    private TrafficControl() {}

    private TrafficControl(List<Tower> savedTowers, List<Device> savedDevices, List<SavedLock> savedLocks,
                           List<EquipmentName> savedNames, List<Reserve> released) {
        savedTowers.forEach(tower -> towers.put(tower.id, tower));
        savedNames.forEach(name -> equipmentNames.put(name.pos, name.name));
        savedDevices.forEach(device -> devices.put(device.pos, device));
        // Older towers numbered their paired devices in position order on each board refresh.
        savedDevices.stream().filter(device -> device.number <= 0).sorted(Comparator.comparing(Device::pos)).forEach(device ->
            devices.put(device.pos, new Device(device.id, device.pos, device.tower, device.rail, device.route,
                device.direction, device.distance, nextDeviceNumber(device.pos, device.tower, device.signal()))));
        if (savedDevices.stream().anyMatch(device -> device.number <= 0)) setDirty();
        for (var saved : savedLocks) {
            (saved.signal ? reservations : localLocks).put(saved.pos, saved.reserve);
        }
        releasedRoutes.addAll(released);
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

    void removeTower(ServerLevel level, BlockPos pos) {
        Tower tower = towerAt(pos);
        if (tower == null) return;
        towers.put(tower.id, new Tower(tower.id, tower.pos, tower.name, tower.manual, true));
        for (Device device : devices(tower.id)) {
            aspects.remove(device.pos);
            manualClear.remove(device.pos);
            followingSignals.remove(device.pos);
            status.remove(device.pos);
            releasePoint(level, device);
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

    void trackUpgraded(ServerLevel level, TrackUpgrade upgrade) {
        for (Device signal : signals()) {
            var at = upgrade.relocate(level, signal.rail, signal.route, signal.distance, signal.direction);
            if (at == null) continue;
            devices.put(signal.pos, new Device(signal.id, signal.pos, signal.tower, at.rail().root(), at.rail().route(),
                at.forward(), at.distance(), signal.number));
            changed();
        }
    }

    String customEquipmentName(BlockPos pos) { return equipmentNames.getOrDefault(pos, ""); }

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
        String name = proposed.strip();
        var linked = device(pos);
        if (name.length() > MAX_EQUIPMENT_NAME || linked != null && !equipmentNameAvailable(pos, linked.tower, linked.signal(), name))
            return false;
        if (name.equals(customEquipmentName(pos))) return true;
        if (name.isEmpty()) equipmentNames.remove(pos);
        else equipmentNames.put(pos.immutable(), name);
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
        if (tower(tower.id) == null) return false;
        boolean signal = direction != 0;
        if (!equipmentNameAvailable(pos, tower.id, signal, customEquipmentName(pos))) return false;
        if (devices.values().stream().anyMatch(other -> !other.pos.equals(pos) && other.rail.equals(rail)
            && (direction == 0 ? !other.signal() : other.route == route && other.direction == direction
                && Math.abs(other.distance - distance) < 0.05))) return false;
        Device previous = device(pos);
        if ((previous == null || !previous.tower.equals(tower.id)) && devices(tower.id).size() >= MAX_DEVICES_PER_TOWER) return false;
        int number = previous != null && previous.tower.equals(tower.id) && previous.signal() == signal
            ? previous.number : nextDeviceNumber(pos, tower.id, signal);
        unpair(pos);
        devices.put(pos.immutable(), new Device(previous == null ? UUID.randomUUID() : previous.id,
            pos.immutable(), tower.id, rail.immutable(), route, direction, distance, number));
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
        if (!previous.signal()) controlledPoints.remove(previous.rail);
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
        if (level.isLoaded(device.rail) && level.getBlockState(device.rail).getBlock() instanceof TrackBlock.Turnout turnout)
            turnout.refreshPower(level, device.rail);
    }

    private void changed() {
        revision++;
        setDirty();
    }

    Aspect aspect(BlockPos pos) { return aspects.getOrDefault(pos, Aspect.STOP); }

    String signalHold(ServerLevel level, TrainVehicle train, Device signal) {
        String reason = status.getOrDefault(signal.pos, "");
        var reservation = reservations.get(signal.pos);
        if (reservation != null && !reservation.train.equals(MANUAL_CLEAR)
            && train.loadedTrain(level).stream().noneMatch(car -> car.getUUID().equals(reservation.train))) {
            reason = "Route reserved by another train";
        }
        return "Waiting at signal " + equipmentName(signal.pos) + (reason.isEmpty() ? "" : " · " + reason);
    }

    List<RailOccupancy.Range> occupiedRoutes(ServerLevel level, TrainVehicle train) {
        var own = train.loadedTrain(level);
        var owners = own.stream().map(TrainVehicle::getUUID).collect(java.util.stream.Collectors.toSet());
        List<RailOccupancy.Range> blocked = new ArrayList<>();
        locks().filter(lock -> !lock.train.equals(MANUAL_CLEAR) && !owners.contains(lock.train))
            .forEach(lock -> blocked.addAll(lock.footprint()));
        for (var entity : level.getAllEntities()) {
            if (!own.contains(entity)) blocked.addAll(RailOccupancy.vehicle(level, entity));
        }
        return blocked;
    }

    private @Nullable Device pointDevice(BlockPos point) {
        return devices.values().stream().filter(device -> !device.signal() && device.rail.equals(point)
            && tower(device.tower) != null).findFirst().orElse(null);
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

    private String pointObstruction(ServerLevel level, BlockPos pos, boolean reverse) {
        return pointObstruction(level, pos, reverse, Set.of());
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

    private void releasePriorAlignments(Map<BlockPos, Reserve> locks, Set<UUID> owners, Map<BlockPos, Boolean> points) {
        for (var entry : locks.entrySet()) {
            var prior = entry.getValue();
            if (!prior.entered || !owners.contains(prior.train) || prior.points.isEmpty()) continue;
            var retained = new LinkedHashMap<>(prior.points);
            if (retained.entrySet().removeIf(point -> wantsOpposite(points, point.getKey(), point.getValue()))) {
                entry.setValue(prior.withPoints(Map.copyOf(retained)));
                changed();
            }
        }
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
        var reference = RailRouting.physical(level, device.key());
        RailNetwork.Position start = null;
        if (reference != null) for (var rail : RailNetwork.linedRailsAt(level, device.rail)) {
            double distance = boundaryDistance(device, reference, rail);
            if (Double.isNaN(distance)) continue;
            int direction = rail.path().tangent(distance).dot(reference.path().tangent(device.distance)) > 0
                ? device.direction : -device.direction;
            start = new RailNetwork.Position(rail, distance, direction);
            if (rail.route() == device.route) break;
        }
        if (start == null) {
            deny(device, "Track unavailable");
            return;
        }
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

    Snapshot snapshot(ServerLevel level, Tower tower) {
        var views = devices(tower.id).stream().map(device -> new DeviceView(device, aspect(device.pos),
            level.isLoaded(device.rail) && level.getBlockState(device.rail)
                .getOptionalValue(BlockStateProperties.POWERED).orElse(false), status.getOrDefault(device.pos, ""), false)).toList();
        var diagram = TrafficDiagram.build(level, tower, views);
        return new Snapshot(revision, tower, diagram.devices(), diagram.anchors(), diagram.edges(), diagram.missingChunks());
    }

    Set<UUID> reserveAhead(ServerLevel level, TrainVehicle train, RailRouting.Path path) {
        return reserveAhead(level, train, path, DISPATCH_LOOKAHEAD);
    }

    CabRoute reserveCabRoute(ServerLevel level, TrainVehicle train, RailRouting.Path path) {
        Set<BlockPos> approaches = new HashSet<>();
        var work = TrackProtection.activeWork(level);
        double distance = 0;
        for (var span : path.spans()) {
            if (distance > 12 || nextSignal(level, span, null) != null || closed(level, span, work)) break;
            var required = approachPoints(level, span);
            if (!alignLocal(level, train, span, required, false).isEmpty()) return new CabRoute(Set.of(), Set.copyOf(approaches));
            if (required.keySet().stream().anyMatch(this::holdsPoint)) approaches.add(span.rail().root());
            distance += span.length();
        }
        // The train may stop within a signal block. Reserve its exit lead before clearing the entry.
        var authority = RailRouting.continueLined(level, path, MAX_AUTHORITY);
        return new CabRoute(reserveAhead(level, train, authority, Math.min(DISPATCH_LOOKAHEAD, path.length())),
            Set.copyOf(approaches));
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
            Aspect aspect = aspect(signal.pos);
            if (aspect != Aspect.DIVERGING && aspect != Aspect.STOP) aspects.put(signal.pos, approachAspect(signal.pos));
        }
        return granted.stream().map(Device::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** The signal at the front of the request owns the reservation until the train's tail clears it. */
    boolean authorize(ServerLevel level, @Nullable TrainVehicle train, Device signal, RailRouting.Path path) {
        return authorize(level, train, signal, path, TrackProtection.activeWork(level));
    }

    boolean authorize(ServerLevel level, @Nullable TrainVehicle train, Device signal, RailRouting.Path path,
                      List<RailOccupancy.Range> work) {
        return authorize(level, train, signal, path, work, 0, LOOKAHEAD_SIGNALS);
    }

    private boolean authorize(ServerLevel level, @Nullable TrainVehicle train, Device signal, RailRouting.Path path,
                              List<RailOccupancy.Range> work, double requiredLead, int signalsLeft) {
        Tower tower = tower(signal.tower);
        if (tower == null || !level.isLoaded(signal.pos) || !(level.getBlockState(signal.pos).getBlock() instanceof TrafficSignal)) return false;
        UUID id = train == null ? MANUAL_CLEAR : train.getUUID();
        Reserve existing = reservations.get(signal.pos);
        UUID previousOwner = existing == null ? id : existing.train;
        if (!previousOwner.equals(id) && !previousOwner.equals(MANUAL_CLEAR)
            && (train == null || train.loadedTrain(level).stream().noneMatch(car -> car.getUUID().equals(previousOwner)))) return false;
        if (existing != null && !existing.entered && train != null && !previousOwner.equals(MANUAL_CLEAR) && train.passedSignal(signal)) {
            existing = existing.enteredRoute();
            reservations.put(signal.pos, existing);
            aspects.remove(signal.pos);
            changed();
        }
        if (existing != null && existing.entered) {
            String protection = protection(level, existing, work);
            return protection.isEmpty() ? requiredLead <= 1e-5 && !existing.train.equals(MANUAL_CLEAR) : deny(signal, protection);
        }
        if (tower.manual && !manualClear.contains(signal.pos)) {
            status.put(signal.pos, "Held at stop");
            return false;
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
        double length = train == null ? MANUAL_APPROACH_LENGTH : train.consistLength(level);
        if (roots.isEmpty()) return deny(signal, "Track unavailable");
        double clearance = Math.max(requiredLead, points.isEmpty() ? 0 : length);
        var last = route.getLast();
        var next = nextSignal(level, new RailRouting.Span(last.rail(), last.to(), last.to(), last.direction()), signal);
        if (!tower.manual && train != null && train.trolleyAutomatic() && !points.isEmpty() && next != null
            && arrivalTrackOccupied(level, train, path, last, next)) {
            // Keep the turnout and the shared station lead available to a train leaving the platform.
            if (existing != null && reservations.remove(signal.pos, existing)) changed();
            return deny(signal, "Waiting for the station lead to clear at " + equipmentName(next.device.pos));
        }
        if (exit + 1e-5 < clearance && (train == null || next == null || signalsLeft <= 1)) return deny(signal, "Exit too short");
        var footprint = route.stream().map(span -> RailOccupancy.exactRange(level, span)).toList();
        if (conflict(level, train, signal, footprint)) return deny(signal, "Track occupied or reserved");

        for (var alignment : points.entrySet()) {
            Device stand = pointDevice(alignment.getKey());
            if ((stand == null || towers.get(stand.tower).manual || train == null)
                && !aligned(level, alignment.getKey(), alignment.getValue())) {
                return deny(signal, "Waiting for manual turnout alignment");
            }
        }
        Set<UUID> owners = train == null || points.isEmpty() ? Set.of()
            : train.loadedTrain(level).stream().map(TrainVehicle::getUUID).collect(java.util.stream.Collectors.toSet());
        Map<BlockPos, Boolean> commands = new LinkedHashMap<>();
        for (var alignment : points.entrySet()) {
            if (!holdsPoint(alignment.getKey())) continue;
            String reason = pointObstruction(level, alignment.getKey(), alignment.getValue(), owners, existing);
            if (!reason.isEmpty()) return deny(signal, reason);
            commands.put(alignment.getKey(), alignment.getValue());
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
            // A reversing train can reline points it has cleared while its old block remains occupied.
            releasePriorAlignments(reservations, owners, commands);
            releasePriorAlignments(localLocks, owners, commands);
        }
        commands.forEach((pos, reverse) -> setPoint(level, pos, reverse));
        var replacement = new Reserve(id, Set.copyOf(roots), Map.copyOf(points), false, List.of(), footprint);
        if (!replacement.equals(reservations.put(signal.pos, replacement))) changed();
        if (next == null) followingSignals.remove(signal.pos);
        else followingSignals.put(signal.pos, next.device.pos);
        aspects.put(signal.pos, diverging ? Aspect.DIVERGING : approachAspect(signal.pos));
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
        if (conflict(level, train, null, footprint)) return "Waiting for turnout block to clear";
        Set<UUID> owners = changedEnds ? train.loadedTrain(level).stream().map(TrainVehicle::getUUID)
            .collect(java.util.stream.Collectors.toSet()) : Set.of();
        Map<BlockPos, Boolean> controlled = new LinkedHashMap<>();
        for (var point : required.entrySet()) {
            var stand = pointDevice(point.getKey());
            if ((stand == null || towers.get(stand.tower).manual) && !aligned(level, point.getKey(), point.getValue()))
                return "Waiting for manual turnout alignment";
            if (stand != null) {
                String obstruction = pointObstruction(level, point.getKey(), point.getValue(), owners);
                if (!obstruction.isEmpty()) return equipmentName(stand.pos) + " · " + obstruction;
                controlled.put(point.getKey(), point.getValue());
            }
        }
        if (controlled.isEmpty()) return "";
        if (changedEnds) {
            releasePriorAlignments(reservations, owners, controlled);
            releasePriorAlignments(localLocks, owners, controlled);
        }
        var existing = localLocks.get(rail.root());
        if (existing != null && existing.entered) existing.points.forEach(controlled::putIfAbsent);
        controlled.forEach((point, reverse) -> setPoint(level, point, reverse));
        var replacement = new Reserve(train.getUUID(), Set.of(rail.root()), Map.copyOf(controlled),
            existing != null && existing.entered, footprint, List.of());
        if (!replacement.equals(localLocks.put(rail.root(), replacement))) changed();
        return "";
    }

    private boolean conflict(ServerLevel level, @Nullable TrainVehicle train, @Nullable Device granting, List<RailOccupancy.Range> footprint) {
        var own = train == null ? List.<TrainVehicle>of() : train.loadedTrain(level);
        var owners = own.stream().map(TrainVehicle::getUUID).collect(java.util.stream.Collectors.toSet());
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
            controlledPoints.keySet().removeIf(pos -> !holdsPoint(pos));
        }
        if (level.getGameTime() % 20 == 0) for (BlockPos pos : List.copyOf(manualClear)) {
            var signal = device(pos);
            if (signal != null && level.isLoaded(pos)) attemptManualClear(level, signal);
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
            else entries.remove();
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
            if (reservation.train.equals(MANUAL_CLEAR)) {
                if (device == null || !manualClear.contains(entry.getKey())) entries.remove();
                continue;
            }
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
            if (occupied) {
                var remaining = signalLocks && reservation.entered ? releaseClearedPlant(level, train, reservation, footprint) : null;
                if (remaining == null) continue;
                releasedRoutes.add(remaining);
            } else if (!reservation.entered && (device != null && train.approachingSignal(level, device)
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

    private static @Nullable Reserve releaseClearedPlant(ServerLevel level, TrainVehicle train, Reserve reservation,
                                                         List<RailOccupancy.Range> footprint) {
        if (reservation.points.isEmpty() || reservation.track.isEmpty()) return null;
        Set<BlockPos> plant = new HashSet<>();
        for (var point : reservation.points.keySet()) {
            if (!level.isLoaded(point)) return null;
            var state = level.getBlockState(point);
            if (!(state.getBlock() instanceof TrackBlock.Turnout turnout)) return null;
            var panel = turnout.panel(state);
            if (panel == null) return null;
            plant.add(point.subtract(panel.control()));
        }
        int exit = 0;
        for (int i = 0; i < reservation.track.size(); i++) {
            if (plant.contains(reservation.track.get(i).root())) exit = i + 1;
        }
        if (exit == 0 || exit == reservation.track.size()) return null;
        var approach = reservation.track.subList(0, exit);
        if (footprint.stream().anyMatch(range -> plant.contains(range.root()))
            || RailOccupancy.intersects(level, approach, footprint) || !train.consistLoaded(level)
            || train.loadedTrain(level).stream().anyMatch(car -> car.cursor() == null)) return null;
        // The cleared plant can take a different route while the train's original exit block remains protected.
        var remaining = List.copyOf(reservation.track.subList(exit, reservation.track.size()));
        var roots = remaining.stream().map(RailOccupancy.Range::root).collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new Reserve(reservation.train, roots, Map.of(), true, List.of(), remaining);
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
