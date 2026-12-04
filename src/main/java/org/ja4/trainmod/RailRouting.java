package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.jspecify.annotations.Nullable;

/** Routes along physical rail ports. Switch alignment and movement authority are checked separately. */
final class RailRouting {
    static final int MAX_RAILS = 8192;

    record Key(BlockPos root, int route) {
        static Key of(RailNetwork.Rail rail) { return new Key(rail.root(), rail.route()); }
    }

    record Span(RailNetwork.Rail rail, double from, double to, int direction) {
        Key key() { return Key.of(rail); }
        double length() { return Math.abs(to - from); }
        boolean contains(double distance) {
            return distance >= Math.min(from, to) - 1e-5 && distance <= Math.max(from, to) + 1e-5;
        }
    }

    record Path(List<Span> spans, double length) {
        Set<Long> chunks() {
            Set<Long> chunks = new LinkedHashSet<>();
            for (Span span : spans) for (BlockPos cell : span.rail.cells()) chunks.add(ChunkPos.pack(cell.getX() >> 4, cell.getZ() >> 4));
            return chunks;
        }
    }

    record Search(@Nullable Path path, Set<Long> unloaded) {}
    record Goal(Key rail, double distance, int direction) {
        boolean reached(Key key, int forward, double at) {
            return rail.equals(key) && (direction == 0 || direction == forward) && Math.abs(distance - at) < 0.005;
        }
    }

    private record Entry(Key rail, int direction) {}
    private record Step(RailNetwork.Rail rail, int direction, double entry, double cost, @Nullable Step previous) {}

    private RailRouting() {}

    static RailNetwork.@Nullable Rail physical(ServerLevel level, Key key) {
        return RailNetwork.physicalRailsAt(level, key.root()).stream()
            .filter(rail -> key.equals(Key.of(rail))).findFirst().orElse(null);
    }

    static Search find(ServerLevel level, RailNetwork.Position start, Key goal, double goalDistance) {
        return find(level, start, List.of(new Goal(goal, goalDistance, 0)));
    }

    static Search find(ServerLevel level, RailNetwork.Position start, List<Goal> goals) {
        var initial = physical(level, Key.of(start.rail()));
        if (initial == null) return new Search(null, Set.of());
        var queue = new PriorityQueue<>(Comparator.comparingDouble(Step::cost)
            .thenComparing(step -> step.rail.root()).thenComparingInt(step -> step.rail.route()));
        Map<Entry, Double> best = new HashMap<>();
        Set<Long> unloaded = new LinkedHashSet<>();
        queue.add(new Step(initial, start.forward(), initial.project(start.point()), 0, null));
        int visited = 0;
        while (!queue.isEmpty() && visited++ < MAX_RAILS) {
            Step step = queue.remove();
            Entry entry = new Entry(Key.of(step.rail), step.direction);
            if (step.previous != null && best.getOrDefault(entry, Double.POSITIVE_INFINITY) <= step.cost) continue;
            if (step.previous != null) best.put(entry, step.cost);
            for (var goal : goals) if (entry.rail.equals(goal.rail) && (goal.direction == 0 || goal.direction == step.direction)
                && (goal.distance - step.entry) * step.direction >= -1e-5 && !step.rail.blocks(step.entry, goal.distance))
                return new Search(path(step, goal.distance), unloaded);
            boolean end = step.direction > 0;
            double exit = end ? step.rail.path().length : 0;
            if (step.rail.blocks(step.entry, exit)) continue;
            for (BlockPos cell : RailNetwork.portCells(step.rail.end(end))) {
                if (!level.isLoaded(cell)) unloaded.add(ChunkPos.pack(cell.getX() >> 4, cell.getZ() >> 4));
            }
            for (var next : RailNetwork.physicalConnections(level, step.rail, end)) {
                queue.add(new Step(next.rail(), next.forward(), next.distance(),
                    step.cost + Math.abs(exit - step.entry), step));
            }
        }
        return new Search(null, unloaded);
    }

    static Path lined(ServerLevel level, RailNetwork.Position start, double boundary) {
        List<Span> spans = new ArrayList<>();
        var position = start;
        double length = 0;
        Set<Entry> visited = new LinkedHashSet<>();
        while (position != null && length < boundary && visited.add(new Entry(Key.of(position.rail()), position.forward()))) {
            boolean end = position.forward() > 0;
            double exit = end ? position.rail().path().length : 0;
            var span = new Span(position.rail(), position.distance(), exit, position.forward());
            spans.add(span);
            length += span.length();
            position = RailNetwork.next(level, position.rail(), end);
        }
        return new Path(List.copyOf(spans), length);
    }

    private static Path path(Step last, double distance) {
        List<Span> spans = new ArrayList<>();
        double length = last.cost + Math.abs(last.entry - distance);
        for (Step step = last; step != null; step = step.previous) {
            spans.add(new Span(step.rail, step.entry, distance, step.direction));
            if (step.previous != null) distance = step.previous.direction > 0 ? step.previous.rail.path().length : 0;
        }
        Collections.reverse(spans);
        return new Path(List.copyOf(spans), length);
    }
}
