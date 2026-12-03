package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class StationDestinations extends SavedData {
    private static final int REACH = 8;
    private static final double FRONT_MARGIN = 0.0001;

    record Stop(BlockPos sign, String name, BlockPos rail, int route, double distance) {
        static final Codec<Stop> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("sign").forGetter(Stop::sign),
            Codec.STRING.fieldOf("name").forGetter(Stop::name),
            BlockPos.CODEC.fieldOf("rail").forGetter(Stop::rail),
            Codec.INT.fieldOf("route").forGetter(Stop::route),
            Codec.DOUBLE.fieldOf("distance").forGetter(Stop::distance)
        ).apply(instance, Stop::new));
    }

    private static final SavedDataType<StationDestinations> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "station_destinations"),
        () -> new StationDestinations(List.of()),
        Stop.CODEC.listOf().fieldOf("stops").xmap(StationDestinations::new, data -> List.copyOf(data.stops.values())).codec());

    private final Map<BlockPos, Stop> stops = new HashMap<>();

    private StationDestinations(List<Stop> saved) { saved.forEach(stop -> stops.put(stop.sign(), stop)); }

    static StationDestinations get(ServerLevel level) { return level.getDataStorage().computeIfAbsent(TYPE); }

    @Nullable Stop at(BlockPos sign) { return stops.get(sign); }

    void remove(BlockPos sign) {
        if (stops.remove(sign) != null) setDirty();
    }

    void update(ServerLevel level, BlockPos sign, String name, Vec3 front) {
        Stop stop = name.isBlank() ? null : nearest(level, sign, name, front);
        if (stop == null) {
            remove(sign);
        } else if (!stop.equals(stops.put(stop.sign(), stop))) {
            setDirty();
        }
    }

    private static @Nullable Stop nearest(ServerLevel level, BlockPos sign, String name, Vec3 front) {
        // Compare the running rails one block below the sign, at the standard railhead elevation.
        BlockPos datum = sign.below();
        Vec3 origin = TrackGeometry.origin(datum);
        var seen = new HashSet<BlockPos>();
        double best = REACH * REACH + 1e-7;
        Stop match = null;
        for (BlockPos cell : BlockPos.betweenClosed(datum.offset(-REACH, -REACH, -REACH), datum.offset(REACH, REACH, REACH))) {
            if (seen.contains(cell) || !level.isLoaded(cell) || !RailNetwork.isRail(level.getBlockState(cell))) continue;
            for (var rail : RailNetwork.physicalRailsAt(level, cell)) {
                seen.addAll(rail.cells());
                if (!rail.broken().isEmpty()) continue;
                double along = closestInFront(rail, origin, front);
                if (Double.isNaN(along)) continue;
                double distance = rail.point(along).distanceToSqr(origin);
                if (distance >= best) continue;
                best = distance;
                match = new Stop(sign.immutable(), name, rail.root(), rail.route(), along);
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
