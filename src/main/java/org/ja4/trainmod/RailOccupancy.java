package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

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

        boolean intersects(Range other) {
            return root.equals(other.root) && (route < 0 || other.route < 0
                || route == other.route && first < other.last - 1e-5 && other.first < last - 1e-5);
        }
    }

    private RailOccupancy() {}

    static Range range(ServerLevel level, RailNetwork.Rail rail, double start, double end) {
        if (level.getBlockState(rail.root()).getBlock() instanceof TrackBlock track
            && (track.kind.turnout() || track.kind.crossing())) return Range.whole(rail.root());
        return new Range(rail.root(), rail.route(), Math.min(start, end), Math.max(start, end));
    }

    static boolean intersects(List<Range> first, List<Range> second) {
        return first.stream().anyMatch(a -> second.stream().anyMatch(a::intersects));
    }

    static List<Range> train(ServerLevel level, TrainVehicle car) {
        var cursor = car.cursor();
        if (cursor == null) return car.occupiedRailRoots().stream().map(Range::whole).toList();
        List<Range> footprint = new ArrayList<>();
        double extent = car.kind.length / 2 + 0.12;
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
