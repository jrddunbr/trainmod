package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import org.jspecify.annotations.Nullable;

final class RailOccupancy {
    /** A negative route reserves the whole piece, including conflicting crossing or turnout routes. */
    record Range(BlockPos root, int route, double first, double last) {
        static final Codec<Range> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("root").forGetter(Range::root),
            Codec.INT.fieldOf("route").forGetter(Range::route),
            Codec.DOUBLE.fieldOf("first").forGetter(Range::first),
            Codec.DOUBLE.fieldOf("last").forGetter(Range::last)
        ).apply(i, Range::new));

        static Range whole(BlockPos root) { return new Range(root, -1, 0, 0); }

        boolean overlapsSameTrack(Range other) {
            return root.equals(other.root) && (route < 0 || other.route < 0
                || route == other.route && first < other.last - 1e-5 && other.first < last - 1e-5);
        }

        boolean intersects(ServerLevel level, Range other) {
            if (!root.equals(other.root)) return false;
            if (route < 0 || other.route < 0 || route == other.route) return overlapsSameTrack(other);
            var a = RailRouting.physical(level, new RailRouting.Key(root, route));
            var b = RailRouting.physical(level, new RailRouting.Key(root, other.route));
            return a == null || b == null || fouls(a.path(), this, b.path(), other) || fouls(b.path(), other, a.path(), this);
        }
    }

    private RailOccupancy() {}

    static Range range(ServerLevel level, RailNetwork.Rail rail, double start, double end) {
        return exactRange(level, new RailRouting.Span(rail, start, end, start <= end ? 1 : -1));
    }

    static Range exactRange(ServerLevel level, RailRouting.Span span) {
        var rail = span.rail();
        var reference = rail.startOpen() && rail.endOpen() ? rail : RailRouting.physical(level, span.key());
        // A lined path can start past closed points, so measure from the full physical route.
        double from = reference == null || reference.path() == rail.path() ? span.from() : reference.project(rail.point(span.from()));
        double to = reference == null || reference.path() == rail.path() ? span.to() : reference.project(rail.point(span.to()));
        return new Range(rail.root(), rail.route(), Math.min(from, to), Math.max(from, to));
    }

    static boolean intersects(ServerLevel level, List<Range> first, List<Range> second) {
        return first.stream().anyMatch(a -> second.stream().anyMatch(b -> a.intersects(level, b)));
    }

    private static boolean fouls(TrackGeometry.Path path, Range own, TrackGeometry.Path otherPath, Range other) {
        double extent = own.last - own.first;
        if (extent <= 1e-5 || other.last - other.first <= 1e-5) return false;
        int samples = Math.max(1, (int) Math.ceil(extent / 0.20));
        for (int i = 0; i <= samples; i++) {
            var point = path.point(own.first + extent * i / samples);
            double along = otherPath.project(point);
            // The nearest point must lie inside the protected segment, including on shared stock rails.
            if (along > other.first + 1e-5 && along < other.last - 1e-5
                && point.distanceToSqr(otherPath.point(along)) < 0.85 * 0.85) return true;
        }
        return false;
    }

    static List<Range> train(ServerLevel level, TrainVehicle car) {
        var cursor = car.cursor();
        return cursor == null ? car.occupiedRailRoots().stream().map(Range::whole).toList()
            : footprint(level, cursor, car.stockLength() / 2 + 0.12);
    }

    static List<Range> vehicle(ServerLevel level, Entity entity) {
        if (entity instanceof TrainVehicle car) return train(level, car);
        var position = position(level, entity);
        return position == null ? List.of() : footprint(level, position, 0.50);
    }

    static RailNetwork.@Nullable Position position(ServerLevel level, Entity entity) {
        if (entity instanceof TrainVehicle car) return car.cursor();
        return entity instanceof AbstractMinecart cart
            ? RailNetwork.locate(level, cart.blockPosition(), cart.position(), cart.getDeltaMovement()) : null;
    }

    static List<Range> footprint(ServerLevel level, RailNetwork.Position cursor, double extent) {
        List<Range> footprint = new ArrayList<>();
        for (int travel : new int[]{-1, 1}) {
            var position = cursor;
            double remaining = extent;
            while (position != null && remaining > 1e-5) {
                var rail = position.rail();
                int direction = position.forward() * travel;
                double edge = direction > 0 ? rail.path().length : 0;
                double length = Math.min(remaining, Math.abs(edge - position.distance()));
                footprint.add(range(level, rail, position.distance(), position.distance() + direction * length));
                remaining -= length;
                if (remaining <= 1e-5) break;
                // An actual coupler footprint follows the active rails.
                var next = RailNetwork.next(level, rail, direction > 0);
                position = next == null ? null : new RailNetwork.Position(next.rail(), next.distance(), next.forward() * travel);
            }
        }
        return footprint;
    }
}
