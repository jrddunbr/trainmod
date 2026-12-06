package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class TrafficDiagram {
    static final double TERMINAL_REACH = 32;
    private static final int MAX_LINKS = 512;
    static final int TRACE_UNITS_PER_BLOCK = 16;
    private static final int MAX_TRACE_POINTS = 16;

    record Label(String name, double distance, double trackLength, @org.jspecify.annotations.Nullable UUID locationId) {
        static final Codec<Label> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("name").forGetter(Label::name),
            Codec.DOUBLE.fieldOf("distance").forGetter(Label::distance),
            Codec.DOUBLE.fieldOf("trackLength").forGetter(Label::trackLength),
            UUIDUtil.CODEC.optionalFieldOf("location").forGetter(label -> Optional.ofNullable(label.locationId()))
        ).apply(i, (name, distance, length, location) -> new Label(name, distance, length, location.orElse(null))));

        Label(String name, double distance) { this(name, distance, 0, null); }

        boolean covers(double at) { return trackLength > 0 && Math.abs(at - distance) <= trackLength / 2; }
    }
    record Terminal(int x, int z, int dx, int dz, boolean buffer) {
        static final Codec<Terminal> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.INT.fieldOf("x").forGetter(Terminal::x), Codec.INT.fieldOf("z").forGetter(Terminal::z),
            Codec.INT.fieldOf("dx").forGetter(Terminal::dx), Codec.INT.fieldOf("dz").forGetter(Terminal::dz),
            Codec.BOOL.fieldOf("buffer").forGetter(Terminal::buffer)
        ).apply(i, Terminal::new));
    }
    record Edge(int from, int to, double length, boolean unknown, String occupied,
                boolean external, int outward, List<Label> stations, @org.jspecify.annotations.Nullable Terminal terminal,
                boolean unselectedFrom, boolean unselectedTo, int[] trace, TrackProtection.Status protection,
                List<RailRouting.Span> spans, List<Train> trains) {
        Edge {
            if (trace == null) trace = new int[0];
            if (protection == null) protection = TrackProtection.Status.OPEN;
        }

        Edge(int from, int to, double length, boolean unknown, String occupied, boolean external, int outward,
             List<Label> stations, @Nullable Terminal terminal, boolean unselectedFrom, boolean unselectedTo, int[] trace,
             TrackProtection.Status protection) {
            this(from, to, length, unknown, occupied, external, outward, stations, terminal, unselectedFrom, unselectedTo,
                trace, protection, List.of(), List.of());
        }

        Edge forConsole() {
            return new Edge(from, to, length, unknown, occupied, external, outward, stations, terminal, unselectedFrom,
                unselectedTo, trace, protection);
        }

        Edge(int from, int to, double length, boolean unknown, String occupied, boolean external, int outward,
             List<Label> stations, @org.jspecify.annotations.Nullable Terminal terminal, boolean unselectedFrom,
             boolean unselectedTo, int[] trace) {
            this(from, to, length, unknown, occupied, external, outward, stations, terminal,
                unselectedFrom, unselectedTo, trace, TrackProtection.Status.OPEN);
        }

        Edge(int from, int to, double length, boolean unknown, String occupied, boolean external, int outward, List<Label> stations) {
            this(from, to, length, unknown, occupied, external, outward, stations, null);
        }

        Edge(int from, int to, double length, boolean unknown, String occupied, boolean external, int outward,
             List<Label> stations, @org.jspecify.annotations.Nullable Terminal terminal) {
            this(from, to, length, unknown, occupied, external, outward, stations, terminal, false, false, new int[0]);
        }
    }
    record Train(UUID id, String name) {
        static final Codec<Train> CODEC = RecordCodecBuilder.create(i -> i.group(
            UUIDUtil.CODEC.fieldOf("id").forGetter(Train::id),
            Codec.STRING.fieldOf("name").forGetter(Train::name)
        ).apply(i, Train::new));
    }
    record Diagram(List<TrafficControl.DeviceView> devices, List<Integer> anchors, List<Edge> edges,
                   List<Vec3> travel, Set<ChunkPos> missingChunks) {}
    private record Leg(RailNetwork.Rail rail, double start, int direction, double length,
                       List<RailOccupancy.Range> ranges, List<RailOccupancy.Range> track, List<Label> stations,
                       @org.jspecify.annotations.Nullable Trace previous) {}
    private record Trace(RailNetwork.Rail rail, double from, double to, @org.jspecify.annotations.Nullable Trace previous) {}
    private record TracePoint(int x, int z) {}
    private record Bend(int from, int to, int vertex, double error) {}
    private record Occupant(Train train, List<RailOccupancy.Range> ranges, boolean maintenance) {}
    private record Segment(int from, int to, Set<RailOccupancy.Range> track,
                           @org.jspecify.annotations.Nullable Vec3 terminal) {}
    private record Target(int index, double distance) {}
    private record Port(RailRouting.Key rail, int direction) {}
    private record Survey(RailNetwork.Rail rail, double start, int direction, boolean atAnchor) {}

    private record Borders(Map<BlockPos, List<TrafficControl.Device>> signals, Set<BlockPos> points) {
        static Borders forTower(TrafficControl ctc, TrafficControl.Tower tower) {
            Map<BlockPos, List<TrafficControl.Device>> signals = new HashMap<>();
            Set<BlockPos> points = new HashSet<>();
            for (var device : ctc.devicesOutside(tower.id())) {
                if (device.signal()) signals.computeIfAbsent(device.rail(), ignored -> new ArrayList<>()).add(device);
                else points.add(device.rail());
            }
            return new Borders(signals, points);
        }

        double distance(ServerLevel level, RailNetwork.Rail rail, double start, int direction, boolean atAnchor) {
            double closest = Double.POSITIVE_INFINITY;
            for (var signal : signals.getOrDefault(rail.root(), List.of())) {
                double at = TrafficControl.boundaryDistance(level, signal, rail);
                double delta = (at - start) * direction;
                if (!(delta >= -1e-5)) continue;
                // At a shared boundary, a local head can face away from the other tower's head.
                if (atAnchor && delta <= 1e-5 && Double.isNaN(TrafficControl.facingDistance(level, signal, rail, direction))) continue;
                closest = Math.min(closest, Math.max(0, delta));
            }
            if (points.isEmpty()) return closest;
            for (var point : TrafficControl.points(level, rail).keySet()) {
                if (!points.contains(point)) continue;
                var state = level.getBlockState(point);
                var turnout = (TrackBlock.Turnout) state.getBlock();
                for (var blade : turnout.panel(state).blades()) {
                    if (blade.route() != rail.route()) continue;
                    double a = (blade.distance(0) - start) * direction;
                    double b = (blade.distance(1) - start) * direction;
                    if (Math.max(a, b) >= -1e-5) closest = Math.min(closest, Math.max(0, Math.min(a, b)));
                }
            }
            return closest;
        }
    }

    private TrafficDiagram() {}

    static Diagram build(ServerLevel level, TrafficControl.Tower tower, List<TrafficControl.DeviceView> paired) {
        Set<ChunkPos> missing = new LinkedHashSet<>();
        for (var view : paired) {
            var device = view.device();
            incompleteTrack(level, device.rail(), missing);
        }
        var borders = Borders.forTower(TrafficControl.get(level), tower);
        var devices = includeTurnouts(level, tower, paired, borders);
        var anchors = anchors(level, devices);
        List<Occupant> occupied = new ArrayList<>();
        for (var entity : level.getAllEntities()) if (entity instanceof TrainVehicle car) {
            var engine = car.trafficEngine(level);
            occupied.add(new Occupant(new Train(engine.getUUID(), engine.trafficDestinationLabel(level)),
                RailOccupancy.train(level, car), car.maintenanceActive()));
        }
        var destinations = StationDestinations.get(level).cabDestinations();
        var trackNames = TrackLocationSections.index(level, destinations);
        Map<RailRouting.Key, List<StationDestinations.Stop>> stations = new HashMap<>();
        for (var stop : destinations) if (!stop.trackLocation()) stations.computeIfAbsent(
            stop.key(), key -> new ArrayList<>()).add(stop);
        List<Edge> edges = new ArrayList<>();
        Set<Segment> signatures = new HashSet<>();
        for (int i = 0; i < devices.size() && edges.size() < MAX_LINKS; i++) {
            if (anchors.get(i) != i) continue;
            var device = devices.get(i).device();
            if (!level.isLoaded(device.rail())) continue;
            for (var rail : RailNetwork.physicalRailsAt(level, device.rail())) {
                double start = anchorDistance(level, device, rail);
                if (Double.isNaN(start)) continue;
                walk(level, borders, devices, anchors, occupied, stations, trackNames, edges, signatures, missing, i, rail, start, -1);
                walk(level, borders, devices, anchors, occupied, stations, trackNames, edges, signatures, missing, i, rail, start, 1);
            }
        }
        var travel = devices.stream().map(view -> {
            var device = view.device();
            var rail = device.signal() ? RailRouting.physical(level, device.key()) : null;
            return rail == null ? new Vec3(device.direction(), 0, 0) : rail.path().tangent(device.distance()).scale(device.direction());
        }).toList();
        return new Diagram(devices, anchors, classify(devices, edges), travel, java.util.Collections.unmodifiableSet(missing));
    }

    private static List<TrafficControl.DeviceView> includeTurnouts(ServerLevel level, TrafficControl.Tower tower,
                                                                  List<TrafficControl.DeviceView> paired, Borders borders) {
        var devices = new ArrayList<>(paired);
        var points = new HashSet<BlockPos>();
        Map<Port, Double> visited = new HashMap<>();
        var queue = new ArrayDeque<Survey>();
        for (var view : paired) {
            var device = view.device();
            if (!device.signal()) points.add(device.rail());
            surveyFrom(level, device, queue);
        }
        while (!queue.isEmpty() && visited.size() < RailRouting.MAX_RAILS * 2 && devices.size() < MAX_LINKS / 2) {
            var leg = queue.removeFirst();
            var rail = leg.rail;
            double boundary = borders.distance(level, rail, leg.start, leg.direction, leg.atAnchor);
            if (boundary <= 1e-5) continue;
            var port = new Port(RailRouting.Key.of(rail), leg.direction);
            if (leg.start * leg.direction >= visited.getOrDefault(port, Double.POSITIVE_INFINITY) - 1e-5) continue;
            visited.put(port, leg.start * leg.direction);
            for (var point : TrafficControl.points(level, rail).keySet().stream().sorted().toList()) {
                if (points.contains(point) || borders.points.contains(point)) continue;
                var stand = RailwayBlocks.Stand.standAt(level, point);
                var device = new TrafficControl.Device(new UUID(0, point.asLong()), stand, tower.id(), point, 0, 0, 0);
                double delta = (anchorDistance(level, device, rail) - leg.start) * leg.direction;
                if (!(delta >= -1e-5 && delta < boundary - 1e-5)) continue;
                points.add(point);
                boolean reversed = level.getBlockState(point).getOptionalValue(BlockStateProperties.POWERED).orElse(false);
                devices.add(new TrafficControl.DeviceView(device, TrafficControl.Aspect.STOP, reversed, "Manual turnout", true));
                surveyFrom(level, device, queue);
            }
            if (Double.isInfinite(boundary)) {
                for (var next : RailNetwork.physicalConnections(level, rail, leg.direction > 0)) {
                    queue.add(new Survey(next.rail(), next.distance(), next.forward(), false));
                }
            }
        }
        return List.copyOf(devices);
    }

    private static void surveyFrom(ServerLevel level, TrafficControl.Device device, ArrayDeque<Survey> queue) {
        for (var rail : RailNetwork.physicalRailsAt(level, device.rail())) {
            double at = anchorDistance(level, device, rail);
            if (Double.isNaN(at)) continue;
            queue.add(new Survey(rail, at, -1, true));
            queue.add(new Survey(rail, at, 1, true));
        }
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

    private static boolean unselected(ServerLevel level, TrafficControl.DeviceView view, RailNetwork.Rail rail, int outward) {
        if (view.device().signal()) return false;
        var point = view.device().rail();
        var state = level.getBlockState(point);
        if (!(state.getBlock() instanceof TrackBlock.Turnout turnout)) return false;
        var panel = turnout.panel(state);
        if (panel == null) return false;
        var required = TrafficControl.points(level, rail).get(point);
        return required != null && required != view.reversed()
            && panel.blades().stream().anyMatch(blade -> blade.route() == rail.route() && (blade.reverse() ? -1 : 1) == outward);
    }

    /** Opposing signals sharing the same stopping point occupy one position on the panel. */
    private static List<Integer> anchors(ServerLevel level, List<TrafficControl.DeviceView> devices) {
        List<Integer> anchors = new ArrayList<>();
        for (int i = 0; i < devices.size(); i++) {
            var signal = devices.get(i).device();
            int anchor = i;
            var rail = signal.signal() ? RailRouting.physical(level, signal.key()) : null;
            if (signal.signal()) {
                for (int j = 0; j < i; j++) {
                    var other = devices.get(j).device();
                    if (!other.signal()) continue;
                    var opposite = RailRouting.physical(level, other.key());
                    if (rail == null || opposite == null) {
                        if (signal.key().equals(other.key()) && signal.direction() == -other.direction()
                            && Math.abs(signal.distance() - other.distance()) <= 0.12) {
                            anchor = anchors.get(j);
                            break;
                        }
                        continue;
                    }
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

    private static void walk(ServerLevel level, Borders borders, List<TrafficControl.DeviceView> devices, List<Integer> anchors,
                             List<Occupant> occupied, Map<RailRouting.Key, List<StationDestinations.Stop>> stations,
                             Map<RailRouting.Key, List<TrackLocationSections.Name>> trackNames, List<Edge> edges, Set<Segment> signatures,
                             Set<ChunkPos> missing, int from, RailNetwork.Rail start, double distance,
                             int direction) {
        var queue = new ArrayDeque<Leg>();
        queue.add(new Leg(start, distance, direction, 0, List.of(), List.of(), List.of(), null));
        var seen = new HashSet<Port>();
        boolean unselectedFrom = unselected(level, devices.get(from), start, direction);
        while (!queue.isEmpty() && seen.size() < 1024 && edges.size() < MAX_LINKS) {
            var leg = queue.removeFirst();
            boolean firstVisit = seen.add(new Port(RailRouting.Key.of(leg.rail), leg.direction));
            Target next = target(level, devices, anchors, from, leg);
            if (!firstVisit && (next == null || next.index != from)) continue;
            double boundary = borders.distance(level, leg.rail, leg.start, leg.direction, leg.previous == null);
            if (Double.isFinite(boundary) && (next == null || boundary < next.distance - 1e-5 || boundary <= 1e-5)) {
                if (leg.length + boundary > 1e-5) {
                    double at = leg.start + boundary * leg.direction;
                    var endpoint = leg.rail.point(at);
                    var bearing = leg.rail.path().tangent(at).scale(leg.direction);
                    var pos = BlockPos.containing(endpoint);
                    var terminal = new Terminal(pos.getX(), pos.getZ(), compass(bearing.x), compass(bearing.z), false);
                    var track = new HashSet<>(leg.track);
                    track.add(RailOccupancy.range(level, leg.rail, leg.start, at));
                    if (signatures.add(new Segment(from, -1, Set.copyOf(track), endpoint))) {
                        var trace = new Trace(leg.rail, leg.start, at, leg.previous);
                        double length = leg.length + boundary;
                        var edge = edge(level, occupied, from, -1, length, false, List.copyOf(track), direction,
                            trackLabels(trace, length, trackNames, List.of()), terminal, unselectedFrom, false, trace);
                        edges.add(new Edge(edge.from(), edge.to(), edge.length(), edge.unknown(), edge.occupied(), true, edge.outward(),
                            edge.stations(), terminal, edge.unselectedFrom(), false, edge.trace(), edge.protection(), edge.spans(), edge.trains()));
                    }
                }
                continue;
            }
            boolean end = leg.direction > 0;
            double limit = next != null ? leg.start + next.distance * leg.direction : end ? leg.rail.path().length : 0;
            var trace = new Trace(leg.rail, leg.start, limit, leg.previous);
            double length = leg.length + Math.abs(limit - leg.start);
            var ranges = new ArrayList<>(leg.ranges);
            ranges.add(RailOccupancy.range(level, leg.rail, leg.start, limit));
            var track = new ArrayList<>(leg.track);
            var state = level.getBlockState(leg.rail.root());
            if (state.getBlock() instanceof TrackBlock piece && piece.kind.turnout() && !piece.kind.scissors())
                track.add(RailOccupancy.Range.whole(leg.rail.root()));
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
                    edges.add(edge(level, occupied, from, next.index, length, false, ranges, 0, trackLabels(trace, length, trackNames, labels), null,
                        unselectedFrom, unselected(level, devices.get(next.index), leg.rail, -leg.direction), trace));
                continue;
            }
            var connections = RailNetwork.physicalConnections(level, leg.rail, end);
            if (connections.isEmpty()) {
                boolean unloaded = unknownEnd(level, leg.rail, end, missing);
                var endpoint = leg.rail.end(end);
                var signature = new Segment(from, -1, Set.copyOf(track), endpoint);
                if (signatures.add(signature)) {
                    var bearing = leg.rail.path().tangent(limit).scale(direction);
                    var pos = BlockPos.containing(endpoint);
                    var terminal = new Terminal(pos.getX(), pos.getZ(), compass(bearing.x), compass(bearing.z), !unloaded);
                    edges.add(edge(level, occupied, from, -1, length, unloaded, ranges, direction,
                        trackLabels(trace, length, trackNames, labels), terminal,
                        unselectedFrom, false, trace));
                }
            }
            for (var after : connections)
                queue.add(new Leg(after.rail(), after.distance(), after.forward(), length, ranges, track, labels, trace));
        }
    }

    private static List<Label> trackLabels(Trace trace, double length, Map<RailRouting.Key, List<TrackLocationSections.Name>> names,
                                           List<Label> stations) {
        if (names.isEmpty()) return stations;
        var labels = new ArrayList<>(stations);
        var last = new HashMap<TrackLocationSections.Name, Integer>();
        double end = length;
        for (var leg = trace; leg != null; leg = leg.previous) {
            double start = end - Math.abs(leg.to - leg.from);
            if (end - start > 1e-5) {
                for (var name : names.getOrDefault(RailRouting.Key.of(leg.rail), List.of())) {
                    Integer index = last.get(name);
                    double extentEnd = end;
                    if (index != null) {
                        var following = labels.get(index);
                        if (Math.abs(following.distance - following.trackLength / 2 - end) < 1e-5) {
                            extentEnd = following.distance + following.trackLength / 2;
                            labels.set(index, new Label(name.text(), (start + extentEnd) / 2, extentEnd - start, name.id()));
                            continue;
                        }
                    }
                    last.put(name, labels.size());
                    labels.add(new Label(name.text(), (start + extentEnd) / 2, extentEnd - start, name.id()));
                }
            }
            end = start;
        }
        return labels;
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
                             boolean unknown, List<RailOccupancy.Range> ranges, int outward, List<Label> stations,
                             @org.jspecify.annotations.Nullable Terminal terminal, boolean unselectedFrom, boolean unselectedTo,
                             Trace trace) {
        var occupants = occupied.stream().filter(train -> RailOccupancy.intersects(level, train.ranges, ranges)).toList();
        var trains = occupants.stream().map(Occupant::train).distinct()
            .sorted(Comparator.comparing(Train::name).thenComparing(Train::id)).toList();
        String text = trains.stream().map(Train::name)
            .distinct().sorted().reduce((a, b) -> a + " / " + b).orElse("");
        var protection = occupants.stream().anyMatch(Occupant::maintenance)
            ? TrackProtection.Status.PROTECTED : TrackProtection.Status.OPEN;
        for (var part = trace; part != null && protection != TrackProtection.Status.PROTECTED; part = part.previous)
            protection = protection.merge(TrackProtection.status(level, part.rail, part.from, part.to));
        boolean unavailable = ranges.stream().map(RailOccupancy.Range::root).anyMatch(pos ->
            !level.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.containing(pos).pack()));
        List<RailRouting.Span> spans = new ArrayList<>();
        for (var part = trace; part != null; part = part.previous) {
            if (Math.abs(part.to - part.from) > 1e-6)
                spans.add(new RailRouting.Span(part.rail, part.from, part.to, part.to > part.from ? 1 : -1));
        }
        return new Edge(from, to, length, unknown || unavailable, text, unknown && to < 0, outward, List.copyOf(stations),
            terminal, unselectedFrom, unselectedTo, encodeTrace(trace), protection, List.copyOf(spans.reversed()), trains);
    }

    private static int[] encodeTrace(Trace last) {
        var spans = new ArrayDeque<Trace>();
        for (Trace trace = last; trace != null; trace = trace.previous) spans.addFirst(trace);
        var points = new ArrayList<TracePoint>();
        for (var trace : spans) {
            var section = trace.rail.path().section(Math.min(trace.from, trace.to), Math.max(trace.from, trace.to)).points();
            var origin = trace.rail.origin();
            for (var local : trace.from <= trace.to ? section : section.reversed()) {
                var point = new TracePoint((int) Math.round((local.x + origin.x) * TRACE_UNITS_PER_BLOCK),
                    (int) Math.round((local.z + origin.z) * TRACE_UNITS_PER_BLOCK));
                if (points.isEmpty() || !point.equals(points.getLast())) points.add(point);
            }
        }
        // Retain the most significant bends first, keeping the board packet bounded for large yards.
        var kept = new TreeSet<Integer>();
        kept.add(0);
        kept.add(points.size() - 1);
        var bends = new PriorityQueue<>(Comparator.comparingDouble(Bend::error).reversed().thenComparingInt(Bend::vertex));
        addBend(points, bends, 0, points.size() - 1);
        while (!bends.isEmpty() && kept.size() < MAX_TRACE_POINTS) {
            var bend = bends.remove();
            kept.add(bend.vertex);
            addBend(points, bends, bend.from, bend.vertex);
            addBend(points, bends, bend.vertex, bend.to);
        }
        var encoded = new int[kept.size() * 2];
        int i = 0, x = 0, z = 0;
        for (int index : kept) {
            var point = points.get(index);
            encoded[i++] = point.x - x;
            encoded[i++] = point.z - z;
            x = point.x;
            z = point.z;
        }
        return encoded;
    }

    private static void addBend(List<TracePoint> points, PriorityQueue<Bend> bends, int first, int last) {
        var a = points.get(first);
        var b = points.get(last);
        double dx = b.x - a.x, dz = b.z - a.z;
        double length = dx * dx + dz * dz;
        int vertex = -1;
        double error = 9;
        for (int i = first + 1; i < last; i++) {
            var point = points.get(i);
            double x = point.x - a.x, z = point.z - a.z;
            double t = length == 0 ? 0 : Math.clamp((x * dx + z * dz) / length, 0, 1);
            double offsetX = x - t * dx, offsetZ = z - t * dz;
            double offset = offsetX * offsetX + offsetZ * offsetZ;
            if (offset > error) {
                error = offset;
                vertex = i;
            }
        }
        if (vertex >= 0) bends.add(new Bend(first, last, vertex, error));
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
            return new Edge(edge.from, edge.to, edge.length, edge.unknown, edge.occupied, true, edge.outward,
                edge.stations.stream().filter(label -> label.trackLength > 0).toList(), edge.terminal,
                edge.unselectedFrom, edge.unselectedTo, edge.trace, edge.protection, edge.spans, edge.trains);
        }).toList();
    }

    static boolean unknownEnd(ServerLevel level, RailNetwork.Rail rail, boolean end) {
        return unknownEnd(level, rail, end, null);
    }

    private static boolean unknownEnd(ServerLevel level, RailNetwork.Rail rail, boolean end, @Nullable Set<ChunkPos> missing) {
        boolean incomplete = false;
        for (var cell : RailNetwork.portCells(rail.end(end))) {
            if (incompleteTrack(level, cell, missing)) incomplete = true;
        }
        return incomplete;
    }

    private static boolean incompleteTrack(ServerLevel level, BlockPos pos, @Nullable Set<ChunkPos> missing) {
        if (recordMissing(level, pos, missing)) return true;
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof TrackBlock track)) return false;
        var cells = track.shape(state).cells();
        int index = track.index(state);
        if (index >= cells.size()) return false;
        var root = pos.subtract(cells.get(index));
        boolean incomplete = false;
        for (var cell : cells) {
            if (recordMissing(level, root.offset(cell), missing)) incomplete = true;
        }
        return incomplete;
    }

    private static boolean recordMissing(ServerLevel level, BlockPos pos, @Nullable Set<ChunkPos> missing) {
        if (level.isLoaded(pos)) return false;
        if (missing != null) missing.add(ChunkPos.containing(pos));
        return true;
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
