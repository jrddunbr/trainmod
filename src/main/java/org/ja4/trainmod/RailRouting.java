package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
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

    record Search(@Nullable Path path, Set<Long> unloaded, @Nullable Path afterReversal) {
        Search(@Nullable Path path, Set<Long> unloaded) { this(path, unloaded, null); }

        double length() { return path == null ? Double.POSITIVE_INFINITY : path.length + (afterReversal == null ? 0 : afterReversal.length); }
    }
    record Goal(Key rail, double distance, int direction) {
        static final Codec<Goal> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("rail").forGetter(goal -> goal.rail.root),
            Codec.INT.fieldOf("route").forGetter(goal -> goal.rail.route),
            Codec.DOUBLE.fieldOf("distance").forGetter(Goal::distance),
            Codec.INT.fieldOf("direction").forGetter(Goal::direction)
        ).apply(instance, (root, route, distance, direction) -> new Goal(new Key(root, route), distance, direction)));

        boolean reached(Key key, int forward, double at) {
            return rail.equals(key) && (direction == 0 || direction == forward) && Math.abs(distance - at) < 0.005;
        }
    }

    record TrackDestination(BlockPos cell, int route) {
        static final Codec<TrackDestination> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("cell").forGetter(TrackDestination::cell),
            Codec.INT.fieldOf("route").forGetter(TrackDestination::route)
        ).apply(instance, TrackDestination::new));

        static List<Goal> tracksAt(ServerLevel level, BlockPos cell) {
            if (!level.isLoaded(cell) || TrackBlock.broken(level.getBlockState(cell))) return List.of();
            var point = TrackGeometry.origin(cell);
            List<Goal> goals = new ArrayList<>();
            for (var rail : RailNetwork.physicalRailsAt(level, cell)) {
                var column = cell.subtract(rail.root()).atY(0);
                double projected = rail.project(point);
                double nearest = Double.POSITIVE_INFINITY;
                Goal goal = null;
                for (var span : rail.path().columns()) {
                    if (!span.column().equals(column)) continue;
                    double margin = Math.min(1e-5, (span.end() - span.start()) / 2);
                    double along = Math.clamp(projected, span.start() + margin, span.end() - margin);
                    double error = rail.point(along).distanceToSqr(point);
                    if (error < nearest) {
                        nearest = error;
                        goal = new Goal(Key.of(rail), along, 0);
                    }
                }
                if (goal != null) goals.add(goal);
            }
            return List.copyOf(goals);
        }

        @Nullable Goal goal(ServerLevel level) {
            return tracksAt(level, cell).stream().filter(goal -> goal.rail.route == route).findFirst().orElse(null);
        }
    }

    private record Entry(Key rail, int direction, boolean changedEnds) {}
    private record Step(RailNetwork.Rail rail, int direction, double entry, double cost, @Nullable Step previous,
                        @Nullable Path beforeReversal) {}
    private record TrainLength(double total, double front, double rear, List<Goal> reverseGoals) {}
    private record RefugeStep(Step step, double clearLength, boolean separateTrack) {}
    private record Restrictions(Map<BlockPos, List<RailOccupancy.Range>> occupied, Map<BlockPos, List<RailOccupancy.Range>> work) {
        boolean clear(ServerLevel level, Step step, double to, double distance) {
            var active = work.get(step.rail.root());
            if (active != null && TrackProtection.worksOn(level, new Span(step.rail, step.entry, to, step.direction), active)) return false;
            var traffic = occupied.get(step.rail.root());
            if (traffic == null || distance <= 1e-5) return true;
            double limit = step.entry + step.direction * Math.min(Math.abs(to - step.entry), distance);
            return !TrackProtection.worksOn(level, new Span(step.rail, step.entry, limit, step.direction), traffic);
        }
    }

    private RailRouting() {}

    static @Nullable Path passingRefuge(ServerLevel level, RailNetwork.Position start, double trainLength, double nose,
                                       List<RailOccupancy.Range> passingTrack, List<RailOccupancy.Range> occupied,
                                       java.util.function.Predicate<Span> permitted) {
        var restrictions = new Restrictions(index(occupied), index(TrackProtection.activeWork(level)));
        var main = index(passingTrack);
        var queue = new PriorityQueue<>(Comparator.comparingDouble((RefugeStep entry) -> entry.step.cost)
            .thenComparing(entry -> entry.step.rail.root()).thenComparingInt(entry -> entry.step.rail.route()));
        for (var step : startingSteps(level, start)) queue.add(new RefugeStep(step, 0, false));
        Set<Entry> visited = new LinkedHashSet<>();
        double required = trainLength + 2 * TrainVehicle.AUTOMATIC_TRAIN_CLEARANCE;
        Path best = null;
        while (!queue.isEmpty()) {
            var entry = queue.remove();
            var step = entry.step;
            if (step.cost > TrafficControl.DISPATCH_LOOKAHEAD
                || best != null && step.cost > best.length + nose + TrainVehicle.AUTOMATIC_TRAIN_CLEARANCE) break;
            if (!visited.add(new Entry(Key.of(step.rail), step.direction, false))) continue;
            boolean end = step.direction > 0;
            double exit = end ? step.rail.path().length : 0;
            var span = new Span(step.rail, step.entry, exit, step.direction);
            var conflicts = main.getOrDefault(step.rail.root(), List.of());
            var range = RailOccupancy.exactRange(level, span);
            boolean shared = conflicts.stream().anyMatch(other -> range.intersects(level, other));
            var state = level.getBlockState(step.rail.root());
            boolean plain = !(state.getBlock() instanceof TrackBlock track) || !(track.kind.turnout() || track.kind.crossing());
            double clear = !shared && plain ? entry.clearLength + span.length() : 0;
            if (entry.separateTrack && clear >= required) {
                double to = exit - step.direction * (clear - required);
                if (usable(level, step, to, true, true, null, restrictions)
                    && restrictions.clear(level, step, to, Double.POSITIVE_INFINITY)
                    && permitted.test(new Span(step.rail, step.entry, to, step.direction))) {
                    var refuge = trimEnd(path(step, to), nose + TrainVehicle.AUTOMATIC_TRAIN_CLEARANCE);
                    if (best == null || refuge.length < best.length) best = refuge;
                    continue;
                }
            }
            if (!usable(level, step, exit, true, true, null, restrictions) || !permitted.test(span)) continue;
            boolean separateTrack = entry.separateTrack;
            if (state.getBlock() instanceof TrackBlock.Turnout && !conflicts.isEmpty()) {
                separateTrack = conflicts.stream().allMatch(other -> other.route() >= 0 && other.route() != step.rail.route());
            }
            for (var next : RailNetwork.physicalConnections(level, step.rail, end)) {
                queue.add(new RefugeStep(new Step(next.rail(), next.forward(), next.distance(),
                    step.cost + span.length(), step, null), clear, separateTrack));
            }
        }
        return best;
    }

    private static Path trimEnd(Path path, double length) {
        var spans = new ArrayList<>(path.spans);
        while (spans.getLast().length() <= length) length -= spans.removeLast().length();
        var last = spans.removeLast();
        spans.add(new Span(last.rail, last.from, last.to - last.direction * length, last.direction));
        return new Path(List.copyOf(spans), spans.stream().mapToDouble(Span::length).sum());
    }

    static RailNetwork.@Nullable Rail physical(ServerLevel level, Key key) {
        return RailNetwork.physicalRailsAt(level, key.root()).stream()
            .filter(rail -> key.equals(Key.of(rail))).findFirst().orElse(null);
    }

    static Search find(ServerLevel level, RailNetwork.Position start, Key goal, double goalDistance) {
        return find(level, start, List.of(new Goal(goal, goalDistance, 0)));
    }

    static Search find(ServerLevel level, RailNetwork.Position start, List<Goal> goals) {
        return find(level, start, goals, false, false, null);
    }

    static Search findForInterlock(ServerLevel level, RailNetwork.Position start, Goal goal,
                                   java.util.function.Predicate<Span> permitted) {
        return find(level, start, List.of(goal), false, true, null, null, List.of(), permitted);
    }

    static Search findForService(ServerLevel level, RailNetwork.Position start, List<Goal> goals) {
        return findForService(level, start, goals, List.of());
    }

    static Search findForService(ServerLevel level, RailNetwork.Position start, List<Goal> goals,
                                 List<RailOccupancy.Range> occupiedRoutes) {
        return find(level, start, goals, true, true, null, null, occupiedRoutes);
    }

    static Search planService(ServerLevel level, RailNetwork.Position start, List<Goal> goals, List<Goal> reverseGoals,
                              double trainLength, double frontLength, double rearLength, List<RailOccupancy.Range> occupiedRoutes,
                              java.util.function.Predicate<Span> permitted) {
        return find(level, start, goals, true, true, null,
            trainLength > 0 ? new TrainLength(trainLength, frontLength, rearLength, reverseGoals) : null, occupiedRoutes, permitted);
    }

    static Search findWithReversal(ServerLevel level, RailNetwork.Position start, List<Goal> goals, double trainLength, double cabLength) {
        return findWithReversal(level, start, goals, trainLength, cabLength, List.of());
    }

    static Search findWithReversal(ServerLevel level, RailNetwork.Position start, List<Goal> goals, double trainLength, double cabLength,
                                   List<RailOccupancy.Range> occupiedRoutes) {
        return find(level, start, goals, true, true, null, new TrainLength(trainLength, cabLength, cabLength, goals), occupiedRoutes);
    }

    static @Nullable Path findForCab(ServerLevel level, RailNetwork.Position start, Goal goal, @Nullable BlockPos destination) {
        return searchForCab(level, start, goal, destination).path();
    }

    static Search searchForCab(ServerLevel level, RailNetwork.Position start, Goal goal, @Nullable BlockPos destination) {
        var service = findForService(level, start, List.of(goal));
        // A crew can plan an approach to a work site even though CTC authority stops short of it.
        return service.path() != null ? service : find(level, start, List.of(goal), false, true, destination);
    }

    static @Nullable BlockPos cell(ServerLevel level, Goal goal) {
        var rail = physical(level, goal.rail());
        return rail == null ? null : new RailNetwork.Position(rail, goal.distance(), 1).trackCell();
    }

    private static Search find(ServerLevel level, RailNetwork.Position start, List<Goal> goals, boolean forService,
                               boolean respectSigns, @Nullable BlockPos destination) {
        return find(level, start, goals, forService, respectSigns, destination, null, List.of());
    }

    private static Search find(ServerLevel level, RailNetwork.Position start, List<Goal> goals, boolean forService,
                               boolean respectSigns, @Nullable BlockPos destination, @Nullable TrainLength reversingTrain,
                               List<RailOccupancy.Range> occupiedRoutes) {
        return find(level, start, goals, forService, respectSigns, destination, reversingTrain, occupiedRoutes, null);
    }

    private static Search find(ServerLevel level, RailNetwork.Position start, List<Goal> goals, boolean forService,
                               boolean respectSigns, @Nullable BlockPos destination, @Nullable TrainLength reversingTrain,
                               List<RailOccupancy.Range> occupiedRoutes, java.util.function.@Nullable Predicate<Span> permitted) {
        var queue = new PriorityQueue<>(Comparator.comparingDouble(Step::cost)
            .thenComparing(step -> step.rail.root()).thenComparingInt(step -> step.rail.route()));
        Map<Entry, Double> best = new HashMap<>();
        Set<Long> unloaded = new LinkedHashSet<>();
        var restrictions = forService ? new Restrictions(index(occupiedRoutes), index(TrackProtection.activeWork(level)))
            : new Restrictions(Map.of(), Map.of());
        queue.addAll(startingSteps(level, start));
        int visited = 0;
        while (!queue.isEmpty() && visited++ < MAX_RAILS) {
            Step step = queue.remove();
            Entry entry = new Entry(Key.of(step.rail), step.direction, step.beforeReversal != null);
            if (step.previous != null || step.beforeReversal != null) {
                if (best.getOrDefault(entry, Double.POSITIVE_INFINITY) <= step.cost) continue;
                best.put(entry, step.cost);
            }
            var destinations = step.beforeReversal == null || reversingTrain == null ? goals : reversingTrain.reverseGoals;
            for (var goal : destinations) if (entry.rail.equals(goal.rail) && (goal.direction == 0 || goal.direction == step.direction)
                && (goal.distance - step.entry) * step.direction >= -1e-5
                && usable(level, step, goal.distance, forService, respectSigns, destination, restrictions)
                && (permitted == null || permitted.test(new Span(step.rail, step.entry, goal.distance, step.direction)))) {
                var leg = path(step, goal.distance);
                return step.beforeReversal == null ? new Search(leg, unloaded) : new Search(step.beforeReversal, unloaded,
                    new Path(leg.spans, leg.length - step.beforeReversal.length));
            }
            boolean end = step.direction > 0;
            double exit = end ? step.rail.path().length : 0;
            if (!usable(level, step, exit, forService, respectSigns, destination, restrictions)
                || permitted != null && !permitted.test(new Span(step.rail, step.entry, exit, step.direction))) continue;
            for (BlockPos cell : RailNetwork.portCells(step.rail.end(end))) {
                if (!level.isLoaded(cell)) unloaded.add(ChunkPos.pack(cell.getX() >> 4, cell.getZ() >> 4));
            }
            var connections = RailNetwork.physicalConnections(level, step.rail, end);
            if (reversingTrain != null && step.beforeReversal == null && !connections.isEmpty() && sharedTurnoutExit(level, step.rail, end)) {
                var reversal = reverseBeyondPoints(level, step, leadConnection(level, step.rail, end, connections),
                    reversingTrain, restrictions, unloaded);
                if (reversal != null) queue.add(reversal);
            }
            for (var next : connections) {
                queue.add(new Step(next.rail(), next.forward(), next.distance(),
                    step.cost + Math.abs(exit - step.entry), step, step.beforeReversal));
            }
        }
        return new Search(null, unloaded);
    }

    private static List<Step> startingSteps(ServerLevel level, RailNetwork.Position start) {
        // A cab on the common approach can take either route before its wheels reach the points.
        var steps = new ArrayList<Step>();
        var routes = RailNetwork.physicalRailsAt(level, start.rail().root());
        var current = routes.stream().filter(rail -> rail.route() == start.rail().route()).findFirst().orElse(null);
        var point = start.point();
        for (var rail : routes) {
            double at = rail.project(point);
            double dot = start.tangent().dot(rail.path().tangent(at));
            boolean forward = dot >= 0;
            if (rail != current) {
                if (Math.abs(dot) <= 0.995 || rail.point(at).distanceToSqr(point) >= 0.01 * 0.01) continue;
                // Routes toward the same exit must use the track the train already occupies.
                if (current != null && rail.end(forward).distanceToSqr(current.end(start.forward() > 0)) < 1e-8) continue;
            }
            steps.add(new Step(rail, forward ? 1 : -1, at, 0, null, null));
        }
        return steps;
    }

    private static Map<BlockPos, List<RailOccupancy.Range>> index(List<RailOccupancy.Range> ranges) {
        if (ranges.isEmpty()) return Map.of();
        var byRoot = new HashMap<BlockPos, List<RailOccupancy.Range>>();
        for (var range : ranges) byRoot.computeIfAbsent(range.root(), ignored -> new ArrayList<>()).add(range);
        return byRoot;
    }

    private static boolean sharedTurnoutExit(ServerLevel level, RailNetwork.Rail rail, boolean end) {
        if (!(level.getBlockState(rail.root()).getBlock() instanceof TrackBlock.Turnout)) return false;
        var port = rail.end(end);
        return RailNetwork.physicalRailsAt(level, rail.root()).stream().anyMatch(other -> other.route() != rail.route()
            && (port.distanceToSqr(other.end(false)) < 1e-8 || port.distanceToSqr(other.end(true)) < 1e-8));
    }

    private static RailNetwork.@Nullable Position leadConnection(ServerLevel level, RailNetwork.Rail rail, boolean end,
                                                                 List<RailNetwork.Position> connections) {
        if (connections.size() == 1) return connections.getFirst();
        var lined = RailNetwork.next(level, rail, end);
        return lined == null ? null : connections.stream().filter(candidate -> Key.of(candidate.rail()).equals(Key.of(lined.rail()))
            && candidate.forward() == lined.forward()).findFirst().orElse(null);
    }

    private static @Nullable Step reverseBeyondPoints(ServerLevel level, Step turnout, RailNetwork.@Nullable Position lead, TrainLength train,
                                                       Restrictions restrictions, Set<Long> unloaded) {
        double clearance = 0.35;
        double rearOffset = train.rear / 2 + clearance;
        double frontOffset = train.total - train.front / 2 + clearance;
        double noseOffset = train.total + clearance + 0.15;
        double walked = 0;
        RailNetwork.Position rear = null;
        Path approach = null;
        Step prior = turnout;
        var visited = new LinkedHashSet<Key>();
        while (lead != null && visited.add(Key.of(lead.rail()))) {
            var rail = lead.rail();
            // Keep the complete train clear of moving points and crossing traffic before it changes ends.
            if (level.getBlockState(rail.root()).getBlock() instanceof TrackBlock track && track.kind.crossing()) return null;
            double cost = prior.cost + Math.abs((prior.direction > 0 ? prior.rail.path().length : 0) - prior.entry);
            var segment = new Step(rail, lead.forward(), lead.distance(), cost, prior, null);
            double end = rail.path().length;
            double available = lead.forward() > 0 ? end - lead.distance() : lead.distance();
            double covered = walked + available;
            double clearTo = lead.distance() + Math.min(available, noseOffset - walked) * lead.forward();
            if (TrackProtection.status(level, rail, lead.distance(), clearTo) != TrackProtection.Status.OPEN
                || !restrictions.clear(level, segment, clearTo, Double.POSITIVE_INFINITY)
                || !TrafficControl.approachPoints(level, new Span(rail, lead.distance(), clearTo, lead.forward())).isEmpty()) return null;
            if (rear == null && covered >= rearOffset)
                rear = new RailNetwork.Position(rail, lead.distance() + (rearOffset - walked) * lead.forward(), -lead.forward());
            if (approach == null && covered >= frontOffset)
                approach = path(segment, lead.distance() + (frontOffset - walked) * lead.forward());
            if (covered >= noseOffset && rear != null && approach != null)
                return new Step(rear.rail(), rear.forward(), rear.distance(), approach.length, null, approach);
            boolean forward = lead.forward() > 0;
            for (BlockPos cell : RailNetwork.portCells(rail.end(forward)))
                if (!level.isLoaded(cell)) unloaded.add(ChunkPos.pack(cell.getX() >> 4, cell.getZ() >> 4));
            var connections = RailNetwork.physicalConnections(level, rail, forward);
            lead = leadConnection(level, rail, forward, connections);
            walked = covered;
            prior = segment;
        }
        return null;
    }

    private static boolean usable(ServerLevel level, Step step, double to, boolean forService, boolean respectSigns,
                                  @Nullable BlockPos destination, Restrictions restrictions) {
        if (forService) return TrackProtection.status(level, step.rail, step.entry, to) == TrackProtection.Status.OPEN
            && restrictions.clear(level, step, to, TrafficControl.DISPATCH_LOOKAHEAD - step.cost);
        return !step.rail.blocks(step.entry, to) && (!respectSigns || !step.rail.crosses(step.entry, to,
            cell -> !TrackProtection.manualEntryAllowed(level, cell, destination)));
    }

    static Path lined(ServerLevel level, RailNetwork.Position start, double boundary) {
        List<Span> spans = new ArrayList<>();
        var position = start;
        double length = 0;
        Set<Entry> visited = new LinkedHashSet<>();
        while (position != null && length < boundary && visited.add(new Entry(Key.of(position.rail()), position.forward(), false))) {
            boolean end = position.forward() > 0;
            double exit = end ? position.rail().path().length : 0;
            var span = new Span(position.rail(), position.distance(), exit, position.forward());
            spans.add(span);
            length += span.length();
            position = RailNetwork.next(level, position.rail(), end);
        }
        return new Path(List.copyOf(spans), length);
    }

    static Path continueLined(ServerLevel level, Path path, double distance) {
        var last = path.spans.getLast();
        var tail = lined(level, new RailNetwork.Position(last.rail, last.to, last.direction), distance);
        var spans = new ArrayList<>(path.spans);
        var continuation = tail.spans.getFirst();
        spans.set(spans.size() - 1, new Span(last.rail, last.from, continuation.to, last.direction));
        spans.addAll(tail.spans.subList(1, tail.spans.size()));
        return new Path(List.copyOf(spans), path.length + tail.length);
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
