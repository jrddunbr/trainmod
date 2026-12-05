package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Comparator;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class StationDestinations extends SavedData {
    private static final int REACH = 8;
    private static final double FRONT_MARGIN = 0.0001;
    private static final double PLATFORM_STEP = 0.125;
    private static final int PLATFORM_REACH = 256;

    record Stop(BlockPos sign, String name, BlockPos rail, int route, double distance, UUID id, boolean trackLocation) {
        static final Codec<Stop> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("sign").forGetter(Stop::sign),
            Codec.STRING.fieldOf("name").forGetter(Stop::name),
            BlockPos.CODEC.fieldOf("rail").forGetter(Stop::rail),
            Codec.INT.fieldOf("route").forGetter(Stop::route),
            Codec.DOUBLE.fieldOf("distance").forGetter(Stop::distance),
            UUIDUtil.CODEC.optionalFieldOf("id", new UUID(0, 0)).forGetter(Stop::id),
            Codec.BOOL.optionalFieldOf("track_location", false).forGetter(Stop::trackLocation)
        ).apply(instance, Stop::new));

        RailRouting.Key key() { return new RailRouting.Key(rail, route); }

        RailRouting.@Nullable Goal cabGoal(ServerLevel level) {
            if (trackLocation) {
                var target = RailRouting.physical(level, key());
                if (!TrackLocationSections.isStraight(level, target) || distance > target.path().length) return null;
            }
            return new RailRouting.Goal(key(), distance, 0);
        }
    }

    private record PlatformAccess(RailNetwork.Position at, int side, Set<BlockPos> blocks) {}

    private static final SavedDataType<StationDestinations> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "station_destinations"),
        () -> new StationDestinations(List.of()),
        Stop.CODEC.listOf().fieldOf("stops").xmap(StationDestinations::new, data -> List.copyOf(data.stops.values())).codec());

    private final Map<BlockPos, Stop> stops = new HashMap<>();

    private StationDestinations(List<Stop> saved) { saved.forEach(stop -> stops.put(stop.sign(), stop)); }

    static StationDestinations get(ServerLevel level) { return level.getDataStorage().computeIfAbsent(TYPE); }

    @Nullable Stop at(BlockPos sign) { return stops.get(sign); }

    List<Stop> all() {
        return cabDestinations().stream().filter(stop -> !stop.trackLocation()).toList();
    }

    List<Stop> cabDestinations() {
        return stops.values().stream().sorted(Comparator.comparing(Stop::name).thenComparing(Stop::sign)).toList();
    }

    @Nullable Stop byId(UUID id) {
        var stop = cabById(id);
        return stop != null && !stop.trackLocation() ? stop : null;
    }

    @Nullable Stop cabById(UUID id) {
        return stops.values().stream().filter(stop -> stop.id().equals(id)).findFirst().orElse(null);
    }

    void remove(BlockPos sign) {
        if (stops.remove(sign) != null) setDirty();
    }

    void update(ServerLevel level, BlockPos sign, String name, Vec3 front, UUID id) {
        update(level, sign, name, front, id, false);
    }

    void update(ServerLevel level, BlockPos sign, String name, Vec3 front, UUID id, boolean trackLocation) {
        if (name.isBlank()) {
            remove(sign);
            return;
        }
        var previous = stops.get(sign);
        Stop stop;
        if (previous != null && previous.id().equals(id) && previous.trackLocation() == trackLocation
            && !railLoaded(level, previous.rail())) {
            stop = new Stop(previous.sign(), name, previous.rail(), previous.route(), previous.distance(), id, trackLocation);
        } else {
            stop = nearest(level, sign, name, front, id, trackLocation);
        }
        if (stop == null) {
            remove(sign);
        } else if (!stop.equals(stops.put(stop.sign(), stop))) {
            setDirty();
        }
    }

    private static boolean railLoaded(ServerLevel level, BlockPos root) {
        if (!level.isLoaded(root)) return false;
        var state = level.getBlockState(root);
        return !(state.getBlock() instanceof TrackBlock track)
            || track.shape(state).cells().stream().allMatch(cell -> level.isLoaded(root.offset(cell)));
    }

    void trackUpgraded(ServerLevel level, TrackUpgrade upgrade) {
        stops.replaceAll((sign, stop) -> {
            var at = upgrade.relocate(level, stop.rail(), stop.route(), stop.distance(), 1);
            if (at == null) return stop;
            setDirty();
            return new Stop(sign, stop.name(), at.rail().root(), at.rail().route(), at.distance(), stop.id(), stop.trackLocation());
        });
    }

    static List<RailRouting.Goal> berths(ServerLevel level, Stop stop, double engineLength, double trainLength) {
        var key = new RailRouting.Key(stop.rail(), stop.route());
        var marker = List.of(new RailRouting.Goal(key, stop.distance(), 0));
        var access = platformAccess(level, stop);
        if (access == null) return marker;
        double start = platformEnd(level, access.at, -1, access.side, access.blocks);
        double end = platformEnd(level, access.at, 1, access.side, access.blocks);
        if (end - start < PLATFORM_STEP) return marker;
        var goals = new ArrayList<RailRouting.Goal>(2);
        for (int direction : new int[]{-1, 1}) {
            double offset = trainLength <= end - start
                ? (start + end + direction * (trainLength - engineLength)) / 2
                : (direction > 0 ? end : start) - direction * engineLength / 2;
            var berth = platformOffset(level, access.at, offset);
            if (berth != null) goals.add(new RailRouting.Goal(RailRouting.Key.of(berth.rail()), berth.distance(), berth.forward() * direction));
        }
        return goals.isEmpty() ? marker : List.copyOf(goals);
    }

    static Vec3 announcementOrigin(ServerLevel level, Stop stop) {
        var access = platformAccess(level, stop);
        if (access == null) return Vec3.atCenterOf(stop.sign());
        Vec3 sum = Vec3.ZERO;
        for (BlockPos block : access.blocks) sum = sum.add(Vec3.atCenterOf(block));
        var center = sum.scale(1.0 / access.blocks.size());
        if (!access.blocks.contains(BlockPos.containing(center))) {
            var target = center;
            center = access.blocks.stream().min(Comparator.comparingDouble((BlockPos block) -> Vec3.atCenterOf(block).distanceToSqr(target))
                .thenComparing(Comparator.naturalOrder())).map(Vec3::atCenterOf).orElseThrow();
        }
        return center.add(0, 0.65, 0);
    }

    private static @Nullable PlatformAccess platformAccess(ServerLevel level, Stop stop) {
        var rail = RailRouting.physical(level, new RailRouting.Key(stop.rail(), stop.route()));
        if (rail == null) return null;
        var at = new RailNetwork.Position(rail, stop.distance(), 1);
        var towardSign = Vec3.atCenterOf(stop.sign()).subtract(at.point());
        double lateral = towardSign.dot(SwitchLayout.lateral(at.tangent()));
        if (Math.abs(lateral) < 0.1) return null;
        int side = lateral < 0 ? -1 : 1;
        boolean mountedOnPlatform = StationFurniture.hasPlatformBelow(level, stop.sign());
        var seed = mountedOnPlatform ? stop.sign().below() : platformAt(level, at, side, Set.of());
        if (seed == null && !mountedOnPlatform) {
            side = -side;
            seed = platformAt(level, at, side, Set.of());
        }
        if (seed == null) return null;
        var blocks = platform(level, seed);
        return platformAt(level, at, side, blocks) == null ? null : new PlatformAccess(at, side, blocks);
    }

    private static RailNetwork.@Nullable Position platformOffset(ServerLevel level, RailNetwork.Position start, double offset) {
        var at = start;
        while (Math.abs(offset) > 16) {
            double step = Math.copySign(16, offset);
            at = RailNetwork.advance(level, at, step);
            if (at == null) return null;
            offset -= step;
        }
        return RailNetwork.advance(level, at, offset);
    }

    private static Set<BlockPos> platform(ServerLevel level, BlockPos seed) {
        var blocks = new HashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        blocks.add(seed);
        queue.add(seed);
        while (!queue.isEmpty() && blocks.size() < 8192) {
            var block = queue.removeFirst();
            for (var direction : Direction.Plane.HORIZONTAL) {
                var next = block.relative(direction);
                if (level.isLoaded(next) && StationFurniture.isPlatform(level.getBlockState(next)) && blocks.add(next))
                    queue.add(next);
            }
        }
        return blocks;
    }

    private static @Nullable BlockPos platformAt(ServerLevel level, RailNetwork.Position position, int side, Set<BlockPos> platform) {
        var lateral = SwitchLayout.lateral(position.tangent()).scale(side);
        var point = position.point();
        for (double across = 0.625; across <= 1.75; across += PLATFORM_STEP) {
            var cell = BlockPos.containing(point.add(lateral.scale(across)));
            if (platform.isEmpty() ? level.isLoaded(cell) && StationFurniture.isPlatform(level.getBlockState(cell))
                : platform.contains(cell)) return cell;
        }
        return null;
    }

    private static double platformEnd(ServerLevel level, RailNetwork.Position start, int direction, int side, Set<BlockPos> platform) {
        double offset = 0;
        var at = start;
        while (Math.abs(offset) < PLATFORM_REACH) {
            var next = RailNetwork.advance(level, at, direction * PLATFORM_STEP);
            if (next == null || platformAt(level, next, side, platform) == null) break;
            offset += direction * PLATFORM_STEP;
            at = next;
        }
        double lower = 0, upper = PLATFORM_STEP;
        for (int i = 0; i < 8; i++) {
            double step = (lower + upper) / 2;
            var next = RailNetwork.advance(level, at, direction * step);
            if (next != null && platformAt(level, next, side, platform) != null) lower = step;
            else upper = step;
        }
        return offset + direction * lower;
    }

    private static @Nullable Stop nearest(ServerLevel level, BlockPos sign, String name, Vec3 front, UUID id, boolean trackLocation) {
        // Compare the running rails one block below the sign, at the standard railhead elevation.
        BlockPos datum = sign.below();
        Vec3 origin = TrackGeometry.origin(datum);
        var seen = new HashSet<BlockPos>();
        int reach = trackLocation ? 2 : REACH;
        double best = reach * reach + 1e-7;
        Stop match = null;
        for (BlockPos cell : BlockPos.betweenClosed(datum.offset(-reach, -reach, -reach), datum.offset(reach, reach, reach))) {
            if (seen.contains(cell) || !level.isLoaded(cell) || !RailNetwork.isRail(level.getBlockState(cell))) continue;
            for (var rail : RailNetwork.physicalRailsAt(level, cell)) {
                seen.addAll(rail.cells());
                if (!rail.broken().isEmpty()) continue;
                double along = closestInFront(rail, origin, front);
                if (Double.isNaN(along)) continue;
                double distance = rail.point(along).distanceToSqr(origin);
                if (distance >= best) continue;
                best = distance;
                match = !trackLocation || TrackLocationSections.isStraight(level, rail)
                    ? new Stop(sign.immutable(), name, rail.root(), rail.route(), along, id, trackLocation) : null;
            }
        }
        return match;
    }

    private static double closestInFront(RailNetwork.Rail rail, Vec3 origin, Vec3 front) {
        var points = rail.path().points();
        Vec3 target = origin.subtract(rail.origin());
        double offset = 0, nearest = Double.POSITIVE_INFINITY, along = Double.NaN;
        for (int i = 1; i < points.size(); i++) {
            Vec3 from = points.get(i - 1).subtract(target);
            Vec3 to = points.get(i).subtract(target);
            Vec3 segment = to.subtract(from);
            double length = segment.length();
            double a = from.dot(front), b = to.dot(front);
            if (length > 0 && Math.max(a, b) >= FRONT_MARGIN) {
                double lo = a >= FRONT_MARGIN ? 0 : (FRONT_MARGIN - a) / (b - a);
                double hi = b >= FRONT_MARGIN ? 1 : (FRONT_MARGIN - a) / (b - a);
                double t = Math.clamp(-from.dot(segment) / (length * length), lo, hi);
                double error = from.add(segment.scale(t)).lengthSqr();
                if (error < nearest) {
                    nearest = error;
                    along = offset + t * length;
                }
            }
            offset += length;
        }
        return along;
    }
}
