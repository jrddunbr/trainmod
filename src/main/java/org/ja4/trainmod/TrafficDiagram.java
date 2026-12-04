package org.ja4.trainmod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

final class TrafficDiagram {
    static final double TERMINAL_REACH = 32;
    private static final int MAX_LINKS = 512;

    record Label(String name, double distance) {}
    record Terminal(int x, int z, int dx, int dz, boolean buffer) {}
    record Edge(int from, int to, double length, boolean unknown, String occupied,
                boolean external, int outward, List<Label> stations, @org.jspecify.annotations.Nullable Terminal terminal) {
        Edge(int from, int to, double length, boolean unknown, String occupied, boolean external, int outward, List<Label> stations) {
            this(from, to, length, unknown, occupied, external, outward, stations, null);
        }
    }
    record Diagram(List<TrafficControl.DeviceView> devices, List<Integer> anchors, List<Edge> edges) {}
    private record Leg(RailNetwork.Rail rail, double start, int direction, double length,
                       List<RailOccupancy.Range> ranges, List<RailOccupancy.Range> track, List<Label> stations) {}
    private record Occupant(String name, List<RailOccupancy.Range> ranges) {}
    private record Segment(int from, int to, Set<RailOccupancy.Range> track,
                           @org.jspecify.annotations.Nullable Vec3 terminal) {}
    private record Target(int index, double distance) {}
    private record Port(RailRouting.Key rail, int direction) {}

    private TrafficDiagram() {}

    static Diagram build(ServerLevel level, TrafficControl.Tower tower, List<TrafficControl.DeviceView> paired) {
        var devices = includeTurnouts(level, tower, paired);
        var anchors = anchors(level, devices);
        List<Occupant> occupied = new ArrayList<>();
        for (var entity : level.getAllEntities()) {
            if (entity instanceof TrainVehicle car) occupied.add(new Occupant(car.trafficLabel(level), RailOccupancy.train(level, car)));
        }
        Map<RailRouting.Key, List<StationDestinations.Stop>> stations = new HashMap<>();
        for (var stop : StationDestinations.get(level).all()) stations.computeIfAbsent(
            new RailRouting.Key(stop.rail(), stop.route()), key -> new ArrayList<>()).add(stop);
        List<Edge> edges = new ArrayList<>();
        Set<Segment> signatures = new HashSet<>();
        for (int i = 0; i < devices.size() && edges.size() < MAX_LINKS; i++) {
            if (anchors.get(i) != i) continue;
            var device = devices.get(i).device();
            if (!level.isLoaded(device.rail())) continue;
            for (var rail : RailNetwork.physicalRailsAt(level, device.rail())) {
                double start = anchorDistance(level, device, rail);
                if (Double.isNaN(start)) continue;
                walk(level, devices, anchors, occupied, stations, edges, signatures, i, rail, start, -1);
                walk(level, devices, anchors, occupied, stations, edges, signatures, i, rail, start, 1);
            }
        }
        return new Diagram(devices, anchors, classify(devices, edges));
    }

    private static List<TrafficControl.DeviceView> includeTurnouts(ServerLevel level, TrafficControl.Tower tower,
                                                                  List<TrafficControl.DeviceView> paired) {
        var devices = new ArrayList<>(paired);
        var points = new HashSet<BlockPos>();
        var visited = new HashSet<RailRouting.Key>();
        var queue = new ArrayDeque<RailNetwork.Rail>();
        for (var view : paired) {
            var device = view.device();
            if (device.signal()) {
                var rail = RailRouting.physical(level, device.key());
                if (rail != null) queue.add(rail);
            } else {
                points.add(device.rail());
                queue.addAll(RailNetwork.physicalRailsAt(level, device.rail()));
            }
        }
        while (!queue.isEmpty() && visited.size() < RailRouting.MAX_RAILS && devices.size() < MAX_LINKS / 2) {
            var rail = queue.removeFirst();
            if (!visited.add(RailRouting.Key.of(rail))) continue;
            for (var point : TrafficControl.points(level, rail).keySet().stream().sorted().toList()) if (points.add(point)) {
                var device = new TrafficControl.Device(new UUID(0, point.asLong()), point, tower.id(), point, 0, 0, 0);
                boolean reversed = level.getBlockState(point).getOptionalValue(BlockStateProperties.POWERED).orElse(false);
                devices.add(new TrafficControl.DeviceView(device, TrafficControl.Aspect.STOP, reversed, "Local turnout", true));
                for (var branch : RailNetwork.physicalRailsAt(level, point))
                    if (!visited.contains(RailRouting.Key.of(branch)) && !Double.isNaN(anchorDistance(level, device, branch))) queue.add(branch);
            }
            for (boolean end : new boolean[]{false, true}) for (var next : RailNetwork.physicalConnections(level, rail, end))
                if (!visited.contains(RailRouting.Key.of(next.rail()))) queue.add(next.rail());
        }
        return List.copyOf(devices);
    }

    private static double anchorDistance(ServerLevel level, TrafficControl.Device device, RailNetwork.Rail rail) {
        if (device.signal()) return TrafficControl.boundaryDistance(level, device, rail);
        if (!rail.cells().contains(device.rail())) return Double.NaN;
        var state = level.getBlockState(device.rail());
        if (!(state.getBlock() instanceof TrackBlock.Turnout turnout)) return Double.NaN;
        var panel = turnout.panel(state);
        if (panel == null || !rail.root().offset(panel.control()).equals(device.rail())) return Double.NaN;
        // Scissors can use one blade in more than one physical route. Match the panel's actual port
        // using the turnout alignment map, then project its toe onto that route's centerline.
        if (!TrafficControl.points(level, rail).containsKey(device.rail())) return Double.NaN;
        for (var blade : panel.blades()) if (blade.route() == rail.route()) return blade.distance(0);
        var blade = panel.first();
        return rail.project(rail.origin().add(blade.path().point(blade.distance(0))));
    }

    /** Opposing signals sharing the same stopping point occupy one position on the panel. */
    private static List<Integer> anchors(ServerLevel level, List<TrafficControl.DeviceView> devices) {
        List<Integer> anchors = new ArrayList<>();
        for (int i = 0; i < devices.size(); i++) {
            var signal = devices.get(i).device();
            int anchor = i;
            var rail = signal.signal() ? RailRouting.physical(level, signal.key()) : null;
            if (rail != null) {
                for (int j = 0; j < i; j++) {
                    var other = devices.get(j).device();
                    if (!other.signal()) continue;
                    var opposite = RailRouting.physical(level, other.key());
                    if (opposite == null) continue;
                    var point = rail.point(signal.distance());
                    var otherPoint = opposite.point(other.distance());
                    if (point.distanceToSqr(otherPoint) > 0.12 * 0.12) continue;
                    double dot = rail.path().tangent(signal.distance()).scale(signal.direction())
                        .dot(opposite.path().tangent(other.distance()).scale(other.direction()));
                    if (dot < -0.995) {
                        anchor = anchors.get(j);
                        break;
                    }
                }
            }
            anchors.add(anchor);
        }
        return List.copyOf(anchors);
    }

    private static void walk(ServerLevel level, List<TrafficControl.DeviceView> devices, List<Integer> anchors,
                             List<Occupant> occupied, Map<RailRouting.Key, List<StationDestinations.Stop>> stations,
                             List<Edge> edges, Set<Segment> signatures, int from, RailNetwork.Rail start, double distance,
                             int direction) {
        var queue = new ArrayDeque<Leg>();
        queue.add(new Leg(start, distance, direction, 0, List.of(), List.of(), List.of()));
        var seen = new HashSet<Port>();
        while (!queue.isEmpty() && seen.size() < 1024 && edges.size() < MAX_LINKS) {
            var leg = queue.removeFirst();
            boolean firstVisit = seen.add(new Port(RailRouting.Key.of(leg.rail), leg.direction));
            Target next = target(level, devices, anchors, from, leg);
            if (!firstVisit && (next == null || next.index != from)) continue;
            boolean end = leg.direction > 0;
            double limit = next != null ? leg.start + next.distance * leg.direction : end ? leg.rail.path().length : 0;
            double length = leg.length + Math.abs(limit - leg.start);
            var ranges = new ArrayList<>(leg.ranges);
            ranges.add(RailOccupancy.range(level, leg.rail, leg.start, limit));
            var track = new ArrayList<>(leg.track);
            var state = level.getBlockState(leg.rail.root());
            if (state.getBlock() instanceof TrackBlock piece && piece.kind.turnout() && !piece.kind.scissors())
                track.add(ranges.getLast());
            else track.add(new RailOccupancy.Range(leg.rail.root(), leg.rail.route(), Math.min(leg.start, limit), Math.max(leg.start, limit)));
            var labels = new ArrayList<>(leg.stations);
            for (var station : stations.getOrDefault(RailRouting.Key.of(leg.rail), List.of())) {
                if (station.distance() >= Math.min(leg.start, limit) && station.distance() <= Math.max(leg.start, limit))
                    labels.add(new Label(station.name(), leg.length + Math.abs(station.distance() - leg.start)));
            }
            if (next != null) {
                // Keep both branches of a junction, while removing the reverse traversal of the same segment.
                var signature = new Segment(Math.min(from, next.index), Math.max(from, next.index), Set.copyOf(track), null);
                if (signatures.add(signature))
                    edges.add(edge(level, occupied, from, next.index, length, false, ranges, 0, labels));
                continue;
            }
            var connections = RailNetwork.physicalConnections(level, leg.rail, end);
            if (connections.isEmpty()) {
                boolean unloaded = unknownEnd(level, leg.rail, end);
                var endpoint = leg.rail.end(end);
                var signature = new Segment(from, -1, Set.copyOf(track), endpoint);
                if (signatures.add(signature)) {
                    var bearing = leg.rail.path().tangent(limit).scale(direction);
                    var pos = BlockPos.containing(endpoint);
                    var terminal = new Terminal(pos.getX(), pos.getZ(), compass(bearing.x), compass(bearing.z), !unloaded);
                    edges.add(edge(level, occupied, from, -1, length, unloaded, ranges, direction, labels, terminal));
                }
            }
            for (var after : connections) queue.add(new Leg(after.rail(), after.distance(), after.forward(), length, ranges, track, labels));
        }
    }

    private static int compass(double component) { return Math.abs(component) < 0.25 ? 0 : (int) Math.signum(component); }

    private static @org.jspecify.annotations.Nullable Target target(ServerLevel level, List<TrafficControl.DeviceView> devices,
            List<Integer> anchors, int from, Leg leg) {
        Target next = null;
        for (int i = 0; i < devices.size(); i++) {
            int anchor = anchors.get(i);
            var device = devices.get(i).device();
            double to = anchorDistance(level, device, leg.rail);
            double delta = (to - leg.start) * leg.direction;
            if (anchor == from && leg.track.isEmpty()) continue;
            if (delta >= -1e-6 && (next == null || delta < next.distance)) next = new Target(anchor, Math.max(0, delta));
        }
        return next;
    }

    private static Edge edge(ServerLevel level, List<Occupant> occupied, int from, int to, double length,
                             boolean unknown, List<RailOccupancy.Range> ranges, int outward, List<Label> stations) {
        return edge(level, occupied, from, to, length, unknown, ranges, outward, stations, null);
    }

    private static Edge edge(ServerLevel level, List<Occupant> occupied, int from, int to, double length,
                             boolean unknown, List<RailOccupancy.Range> ranges, int outward, List<Label> stations,
                             @org.jspecify.annotations.Nullable Terminal terminal) {
        String text = occupied.stream().filter(train -> RailOccupancy.intersects(train.ranges, ranges)).map(Occupant::name)
            .distinct().sorted().reduce((a, b) -> a + " / " + b).orElse("");
        boolean unavailable = ranges.stream().map(RailOccupancy.Range::root).anyMatch(pos ->
            !level.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.containing(pos).pack()));
        return new Edge(from, to, length, unknown || unavailable, text, unknown && to < 0, outward, List.copyOf(stations), terminal);
    }

    private static List<Edge> classify(List<TrafficControl.DeviceView> devices, List<Edge> edges) {
        // Measure along the diagram, so a turnout between a signal and a buffer does not reset the 32-block reach.
        double[] distance = new double[devices.size()];
        for (int i = 0; i < distance.length; i++) distance[i] = devices.get(i).device().signal() ? 0 : Double.POSITIVE_INFINITY;
        for (int i = 0; i < distance.length; i++) {
            boolean changed = false;
            for (var edge : edges) if (edge.to >= 0) {
                double forward = distance[edge.from] + edge.length;
                double reverse = distance[edge.to] + edge.length;
                if (forward < distance[edge.to]) { distance[edge.to] = forward; changed = true; }
                if (reverse < distance[edge.from]) { distance[edge.from] = reverse; changed = true; }
            }
            if (!changed) break;
        }
        return edges.stream().map(edge -> {
            if (edge.to >= 0 || !edge.external && distance[edge.from] + edge.length <= TERMINAL_REACH + 1e-5) return edge;
            return new Edge(edge.from, edge.to, edge.length, edge.unknown, "", true, edge.outward, List.of(), edge.terminal);
        }).toList();
    }

    static boolean unknownEnd(ServerLevel level, RailNetwork.Rail rail, boolean end) {
        for (var cell : RailNetwork.portCells(rail.end(end))) if (!level.isLoaded(cell)) return true;
        return false;
    }

    /** Follow the rest of a short terminal lead, including beyond an intermediate station. */
    static boolean endsWithinReach(ServerLevel level, RailRouting.Span last, double remaining) {
        var rail = last.rail();
        int direction = last.direction();
        double at = last.to();
        var seen = new HashSet<Port>();
        while (seen.add(new Port(RailRouting.Key.of(rail), direction))) {
            boolean end = direction > 0;
            remaining -= Math.abs((end ? rail.path().length : 0) - at);
            if (remaining < -1e-5) return false;
            var connections = RailNetwork.physicalConnections(level, rail, end);
            if (connections.isEmpty()) return !unknownEnd(level, rail, end);
            if (connections.size() != 1) return false;
            var next = connections.getFirst();
            rail = next.rail();
            at = next.distance();
            direction = next.forward();
        }
        return false;
    }
}
