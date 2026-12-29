package org.ja4.trainmod;

import org.ja4.trainmod.api.AutomaticPointThrowEvent;

import java.util.HashMap;
import java.util.HashSet;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jspecify.annotations.Nullable;

final class CtcInterlock {
    record Selection(@Nullable UUID section, double along, @Nullable UUID train) {}
    record Result(boolean accepted, boolean waiverRequired, boolean loading, String message) {}
    private record Blocks(List<RailOccupancy.Range> track, Set<BlockPos> signals, Set<BlockPos> points,
                          Set<ChunkPos> missing) {}

    private CtcInterlock() {}

    static Result line(ServerLevel level, TrafficControl ctc, TrafficControl.Tower tower, Selection from, Selection to,
                       boolean create, boolean waive, TrafficBoardSurvey.RouteSurvey survey) {
        var snapshot = ctc.snapshot(level, tower);
        var finishEdge = selectedEdge(snapshot, to);
        var startEdge = from.train() == null ? selectedEdge(snapshot, from) : null;
        if (finishEdge == null || from.train() == null && startEdge == null)
            return rejected("Select a starting track and a destination on this tower's diagram.");
        var ends = startEdge == null ? Stream.of(finishEdge) : Stream.of(startEdge, finishEdge);
        if (survey.await(level, ends.flatMap(TrafficBoardSurvey::sectionChunks))) return loading("Checking the selected track…");
        TrainVehicle train = null;
        if (from.train() != null) {
            var location = snapshot.edges().stream().filter(edge -> edge.trains().stream()
                .anyMatch(car -> car.id().equals(from.train()))).toList();
            if (location.isEmpty()) return rejected("The selected train is unavailable.");
            if (survey.await(level, location.stream().flatMap(TrafficBoardSurvey::sectionChunks))) return loading("Locating the starting train…");
            if (!(level.getEntity(from.train()) instanceof TrainVehicle loaded) || loaded.isRemoved())
                return rejected("The selected train is unavailable.");
            train = loaded;
        }
        var start = train == null ? selectedRail(level, startEdge, from) : train.cursor();
        var finish = selectedRail(level, finishEdge, to);
        if (start == null || finish == null) return rejected("The track at the selected point has changed. Check the tower diagram.");
        var goal = new RailRouting.Goal(RailRouting.Key.of(finish.rail()), finish.distance(), 0);
        Map<BlockPos, TrafficControl.Device> switches = new HashMap<>();
        for (var device : ctc.devices(tower.id())) if (!device.signal()) switches.put(device.rail(), device);
        java.util.function.Predicate<RailRouting.Span> permitted = span -> permitted(level, ctc, tower, switches, goal, span);
        double speed = train == null ? 0 : train.trafficSpeed();
        var forward = speed < 0 ? null : RailRouting.findForInterlock(level, start, goal, permitted);
        var reverse = speed > 0 ? null : RailRouting.findForInterlock(level,
            new RailNetwork.Position(start.rail(), start.distance(), -start.forward()), goal, permitted);
        var best = forward == null || reverse != null && reverse.length() < forward.length() ? reverse : forward;
        var path = best == null ? null : best.path();
        if (path == null) {
            var frontier = Stream.of(forward, reverse).filter(java.util.Objects::nonNull)
                .flatMap(search -> search.unloaded().stream()).map(ChunkPos::unpack);
            if (survey.await(level, frontier)) return loading("Checking track between the selected points…");
        }
        if (path == null || path.length() <= 1e-5)
            return rejected("No one-way route is available. Check the track, hand-operated turnouts, and tower boundaries.");

        var points = new LinkedHashMap<BlockPos, Boolean>();
        Set<TrafficControl.Device> clear = new LinkedHashSet<>(), stop = new LinkedHashSet<>();
        for (var span : path.spans()) {
            for (var point : TrafficControl.approachPoints(level, span).entrySet()) {
                if (!switches.containsKey(point.getKey())) continue;
                var previous = points.putIfAbsent(point.getKey(), point.getValue());
                if (previous != null && !previous.equals(point.getValue()))
                    return rejected("The route requires conflicting turnout alignments.");
            }
            for (var hit : ctc.encounters(level, span)) {
                if (hit.device().tower().equals(tower.id()) && (span != path.spans().getLast()
                    || Math.abs(hit.distance() - span.to()) > 1e-5)) clear.add(hit.device());
            }
            var opposite = new RailRouting.Span(span.rail(), span.to(), span.from(), -span.direction());
            for (var hit : ctc.encounters(level, opposite)) if (hit.device().tower().equals(tower.id())) stop.add(hit.device());
        }
        if (points.isEmpty() && clear.isEmpty()) return rejected("There are no switches or signals in this tower to line along that route.");
        if (clear.stream().anyMatch(device -> ctc.detectorHolding(device.pos())))
            return rejected("A defect detector alarm is holding a signal on this route at Stop.");
        if (clear.stream().anyMatch(stop::contains)) return rejected("The route would clear a signal in both directions.");
        Set<BlockPos> signalPositions = new LinkedHashSet<>();
        clear.forEach(signal -> signalPositions.add(signal.pos()));
        stop.forEach(signal -> signalPositions.add(signal.pos()));
        var blockPlan = signalBlocks(level, snapshot, path);
        if (survey.await(level, Stream.concat(blockPlan.missing.stream(), blockPlan.track.stream()
            .map(RailOccupancy.Range::root).map(ChunkPos::containing)))) return loading("Checking the route's signal blocks for occupancy…");
        signalPositions.addAll(blockPlan.signals);
        var pointLocks = new LinkedHashSet<>(points.keySet());
        pointLocks.addAll(blockPlan.points);
        var blocks = blockPlan.track;
        var trainId = train == null ? null : train.getUUID();
        var handoffs = handoffs(level, ctc, snapshot, path);
        String conflict = ctc.interlockConflict(level, blocks, pointLocks, signalPositions, handoffs, trainId);
        if (!conflict.isEmpty()) return rejected(conflict + " Cancel it before lining this route.");
        for (var device : clear) if (!CtcWebPanel.operable(level, device)) return rejected("A signal on the route is unavailable.");
        for (var point : points.entrySet()) {
            var pos = point.getKey();
            var device = switches.get(pos);
            if (!CtcWebPanel.operable(level, device)) return rejected("Turnout " + ctc.equipmentName(device.pos()) + " is unavailable.");
            if (survey.await(level, Stream.of(ChunkPos.containing(pos)))) return loading("Checking the route's turnouts…");
            if (aligned(level, pos, point.getValue())) continue;
            var state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof TrackBlock.Turnout turnout)) return rejected("A turnout on the route is missing.");
            var blades = turnout.panel(state);
            if (blades == null || turnout.occupied(level, pos, state, blades))
                return rejected("Turnout " + ctc.equipmentName(device.pos()) + " cannot move while occupied.");
        }
        var origin = startEdge == null ? List.<RailOccupancy.Range>of() : startEdge.spans().stream()
            .map(span -> RailOccupancy.exactRange(level, span)).toList();
        boolean occupied = ctc.occupiedForInterlock(level, train, start.point(), origin, blocks);
        if (!create) return new Result(true, occupied, false, occupied
            ? "Cars occupy a signal block. Review the route before waiving occupancy."
            : "Route planned. Confirm to lock the blocks and turnouts and clear its signals.");
        if (occupied && !waive) return new Result(false, true, false, "Cars occupy a signal block. An operator must waive occupancy.");

        if (!ctc.allowsPointThrows(level, points, AutomaticPointThrowEvent.Source.INTERLOCK)) {
            return rejected("Automatic turnout alignment denied. The interlock was not created.");
        }
        for (var pos : signalPositions) {
            var signal = ctc.device(pos);
            if (signal != null) ctc.setManualSignal(level, tower, signal, false);
        }
        for (var point : points.entrySet()) {
            var reason = ctc.setManualPoint(level, tower, switches.get(point.getKey()), point.getValue());
            if (!reason.isEmpty() || !aligned(level, point.getKey(), point.getValue()))
                return rejected("A turnout could not be lined. The route signals were held at Stop.");
        }
        var cleared = clear.stream().map(TrafficControl.Device::pos).collect(java.util.stream.Collectors.toUnmodifiableSet());
        ctc.addManualInterlock(new TrafficControl.ManualInterlock(UUID.randomUUID(), tower.id(), trainId,
            blocks, Set.copyOf(pointLocks), Set.copyOf(signalPositions), occupied && waive, cleared));
        ctc.clearInterlockSignals(cleared,
            stop.stream().map(TrafficControl.Device::pos).collect(java.util.stream.Collectors.toSet()));
        return new Result(true, false, false, "Interlock created for one direction.");
    }

    private static Blocks signalBlocks(ServerLevel level, TrafficControl.Snapshot snapshot, RailRouting.Path path) {
        var used = path.spans().stream().map(span -> RailOccupancy.exactRange(level, span)).toList();
        Set<RailOccupancy.Range> blocks = new LinkedHashSet<>(used);
        var boundaries = new HashSet<Integer>();
        for (int i = 0; i < snapshot.devices().size(); i++)
            if (snapshot.devices().get(i).device().signal()) boundaries.add(snapshot.anchors().get(i));
        var adjacent = new HashMap<Integer, List<TrafficDiagram.Edge>>();
        var pending = new ArrayDeque<TrafficDiagram.Edge>();
        for (var edge : snapshot.edges()) {
            adjacent.computeIfAbsent(edge.from(), ignored -> new ArrayList<>()).add(edge);
            if (edge.to() >= 0) adjacent.computeIfAbsent(edge.to(), ignored -> new ArrayList<>()).add(edge);
            if (edge.spans().stream().anyMatch(span -> RailOccupancy.intersects(level, used, List.of(RailOccupancy.exactRange(level, span)))))
                pending.add(edge);
        }
        var seen = new HashSet<TrafficDiagram.Edge>();
        var anchors = new HashSet<Integer>();
        var missing = new LinkedHashSet<ChunkPos>();
        while (!pending.isEmpty()) {
            var edge = pending.removeFirst();
            if (!seen.add(edge)) continue;
            if (edge.spans().isEmpty()) TrafficBoardSurvey.sectionChunks(edge).forEach(missing::add);
            for (var span : edge.spans()) blocks.add(RailOccupancy.exactRange(level, span));
            for (int end : new int[]{edge.from(), edge.to()}) if (end >= 0) {
                anchors.add(end);
                if (!boundaries.contains(end)) pending.addAll(adjacent.get(end));
            }
        }
        var signals = new HashSet<BlockPos>();
        var points = new HashSet<BlockPos>();
        for (int i = 0; i < snapshot.devices().size(); i++) {
            var view = snapshot.devices().get(i);
            if (view.local() || !anchors.contains(snapshot.anchors().get(i))) continue;
            var device = view.device();
            if (device.signal()) signals.add(device.pos());
            else points.add(device.rail());
        }
        return new Blocks(List.copyOf(blocks), signals, points, missing);
    }

    private static List<TrafficControl.Handoff> handoffs(ServerLevel level, TrafficControl ctc, TrafficControl.Snapshot snapshot,
                                                        RailRouting.Path path) {
        var handoffs = new ArrayList<TrafficControl.Handoff>();
        var foreign = ctc.signals().stream().filter(signal -> !signal.tower().equals(snapshot.tower().id())
            && ctc.tower(signal.tower()) != null).toList();
        var used = path.spans().stream().collect(java.util.stream.Collectors.groupingBy(RailRouting.Span::key));
        for (var edge : snapshot.edges()) {
            if (!edge.external() || edge.to() >= 0 || edge.spans().isEmpty()
                || !snapshot.devices().get(edge.from()).device().signal()) continue;
            var end = edge.spans().getLast();
            var boundary = foreign.stream().filter(signal -> Math.abs(TrafficControl.boundaryDistance(level, signal, end.rail())
                - end.to()) <= 1e-5).toList();
            if (boundary.isEmpty() || edge.spans().stream().anyMatch(span -> !TrafficControl.approachPoints(level, span).isEmpty())) continue;
            Set<Integer> directions = new HashSet<>();
            var shared = new ArrayList<RailOccupancy.Range>();
            for (var span : edge.spans()) {
                var range = RailOccupancy.exactRange(level, span);
                shared.add(range);
                for (var route : used.getOrDefault(span.key(), List.of())) {
                    if (range.overlapsSameTrack(RailOccupancy.exactRange(level, route)))
                        directions.add(span.direction() * route.direction());
                }
            }
            if (directions.size() != 1) continue;
            int direction = end.direction() * directions.iterator().next();
            for (var signal : boundary) {
                if (Math.abs(TrafficControl.facingDistance(level, signal, end.rail(), direction) - end.to()) <= 1e-5)
                    handoffs.add(new TrafficControl.Handoff(signal, List.copyOf(shared)));
            }
        }
        return List.copyOf(handoffs);
    }

    private static boolean permitted(ServerLevel level, TrafficControl ctc, TrafficControl.Tower tower,
                                     Map<BlockPos, TrafficControl.Device> switches, RailRouting.Goal goal, RailRouting.Span span) {
        for (var hit : ctc.encounters(level, span)) {
            var signal = hit.device();
            if (!signal.tower().equals(tower.id())
                && (ctc.tower(signal.tower()) != null || ctc.controller(signal.tower()) != null)
                && (!span.key().equals(goal.rail()) || Math.abs(span.to() - goal.distance()) > 1e-5
                    || Math.abs(hit.distance() - span.to()) > 1e-5)) return false;
        }
        return TrafficControl.approachPoints(level, span).entrySet().stream()
            .allMatch(point -> switches.containsKey(point.getKey()) || aligned(level, point.getKey(), point.getValue()));
    }

    private static boolean aligned(ServerLevel level, BlockPos pos, boolean reverse) {
        return level.isLoaded(pos) && level.getBlockState(pos).getOptionalValue(BlockStateProperties.POWERED).orElse(!reverse) == reverse;
    }

    private static TrafficDiagram.@Nullable Edge selectedEdge(TrafficControl.Snapshot snapshot, Selection selected) {
        if (selected.section() == null || !Double.isFinite(selected.along()) || selected.along() < 0 || selected.along() > 1) return null;
        return snapshot.edges().stream().filter(edge -> CtcWebPanel.sectionId(snapshot, edge).equals(selected.section()))
            .findFirst().orElse(null);
    }

    private static RailNetwork.@Nullable Position selectedRail(ServerLevel level, TrafficDiagram.@Nullable Edge edge, Selection selected) {
        if (edge == null) return null;
        double distance = selected.along() * edge.length();
        for (var span : edge.spans()) {
            if (distance <= span.length() + 1e-5 || span == edge.spans().getLast()) {
                var rail = RailRouting.physical(level, span.key());
                if (rail == null) return null;
                return new RailNetwork.Position(rail, span.from() + Math.clamp(distance, 0, span.length()) * span.direction(),
                    span.direction());
            }
            distance -= span.length();
        }
        return null;
    }

    private static Result loading(String message) { return new Result(true, false, true, message); }

    private static Result rejected(String message) { return new Result(false, false, false, message); }
}
