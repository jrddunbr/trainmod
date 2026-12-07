package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.nio.charset.StandardCharsets;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.ja4.trainmod.TrafficPanelLayout.Point;
import org.jspecify.annotations.Nullable;

final class CtcWebPanel {
    record Coordinates(int x, int y, int z) {
        Coordinates(BlockPos pos) { this(pos.getX(), pos.getY(), pos.getZ()); }
    }

    record Tower(UUID id, String name, String dimension, Coordinates position, boolean manual, boolean allStop) {
        Tower(ServerLevel level, TrafficControl.Tower tower) {
            this(tower.id(), tower.name(), level.dimension().identifier().toString(), new Coordinates(tower.pos()), tower.manual(), tower.allStop());
        }
    }

    record Device(UUID id, String name, String interlocking, @Nullable UUID interlockingId, Coordinates position, Coordinates rail, int route,
                  boolean signal, boolean local, boolean available, boolean operable, boolean locked, boolean reversed, boolean requested, String aspect,
                  int lamp, boolean flashing, String status, int anchor, int side, @Nullable Point point, @Nullable Point marker) {}

    record SignalLever(@Nullable UUID left, @Nullable UUID right) {
        @Nullable UUID opposite(UUID device) { return device.equals(left) ? right : device.equals(right) ? left : null; }
    }

    record Section(UUID id, int from, int to, List<Point> points, double length, boolean unknown, boolean external, boolean buffer,
                   String occupied, String protection, String restriction, boolean unselectedFrom, boolean unselectedTo,
                   List<TrafficDiagram.Label> stations, boolean selectable, List<TrafficDiagram.Train> trains) {}

    record Detector(String name, Coordinates position, int axles, boolean alarm, List<String> signals) {}

    record Panel(Tower tower, long revision, boolean surveying, int missingChunks, List<Device> devices,
                 List<SignalLever> signalLevers, List<Section> sections, List<TrafficControl.InterlockView> interlocks,
                 boolean cancelledInterlocks, List<Detector> detectors) {}

    private CtcWebPanel() {}

    static Panel build(ServerLevel level, TrafficControl control, TrafficControl.Snapshot snapshot, boolean surveying) {
        var views = snapshot.devices();
        var nodes = new ArrayList<RailwayConsole.Node>(views.size());
        var signs = InterlockingSigns.get(level);
        for (int i = 0; i < views.size(); i++) {
            var view = views.get(i);
            var device = view.device();
            var membership = device.signal() ? null : signs.membership(device.pos());
            String name = view.local() ? "Local turnout" : control.equipmentName(device.pos());
            String group = membership == null ? "" : membership.name();
            Vec3 travel = snapshot.travel().get(i);
            nodes.add(new RailwayConsole.Node(name, view.aspect().color, -1, snapshot.anchors().get(i),
                device.signal(), group, device.rail().getX(), device.rail().getZ(), view.local(), name,
                membership == null ? null : membership.id(), travel.x, travel.z));
        }

        var layout = TrafficTrackPlan.arrange(nodes, snapshot.edges(), 0, 0, 480, 360);
        var tracks = new ArrayList<TrafficPanelLayout.Track>(snapshot.edges().size());
        var sections = new ArrayList<Section>(snapshot.edges().size());
        var external = outsideTower(snapshot);
        for (int i = 0; i < snapshot.edges().size(); i++) {
            var edge = snapshot.edges().get(i);
            var points = layout.tracks().get(i);
            tracks.add(new TrafficPanelLayout.Track(points, edge));
            sections.add(new Section(sectionId(snapshot, edge), edge.from(), edge.to(), points, edge.length(), edge.unknown(), external[i],
                edge.terminal() != null && edge.terminal().buffer(), edge.occupied(), edge.protection().name(),
                edge.protection().description, edge.unselectedFrom(), edge.unselectedTo(), edge.stations(),
                edge.length() > 1e-5 && (edge.trace().length > 0 || !edge.spans().isEmpty()), edge.trains()));
        }

        var devices = new ArrayList<Device>(views.size());
        for (int i = 0; i < views.size(); i++) {
            var view = views.get(i);
            var device = view.device();
            var node = nodes.get(i);
            var point = layout.points()[i];
            var marker = node.signal() && point != null ? TrafficPanelLayout.signalPoint(node, point, tracks) : point;
            int side = 0;
            if (node.signal()) {
                side = point == null || marker == null ? 0 : Integer.compare(marker.y(), point.y());
                if (side == 0 && point != null && marker != null) side = Integer.compare(point.x(), marker.x());
                if (side == 0) side = device.direction() < 0 ? -1 : 1;
            }
            boolean operable = !view.local() && operable(level, device);
            boolean available = operable && level.isLoaded(device.pos()) && level.isLoaded(device.rail());
            boolean locked = device.signal() ? control.signalInterlocked(device.pos()) || control.detectorHolding(device.pos()) : control.pointInterlocked(device.rail());
            devices.add(new Device(device.id(), node.name(), node.interlocking(), node.interlockingId(), new Coordinates(device.pos()),
                new Coordinates(device.rail()), device.route(), device.signal(), view.local(), available, operable, locked, view.reversed(),
                control.manualSignalRequested(device), view.aspect().name(), view.aspect().color, view.aspect().flashing,
                view.status(), node.anchor(), side, point, marker));
        }
        return new Panel(new Tower(level, snapshot.tower()), snapshot.revision(), surveying, snapshot.missingChunks().size(),
            List.copyOf(devices), levers(devices), List.copyOf(sections), control.interlocks(level, snapshot.tower()),
            control.hasCancelled(snapshot.tower()), control.detectorStatuses().stream().map(detector ->
                new Detector(control.detectorName(detector), new Coordinates(detector.pos()), detector.axles(), detector.alarm(),
                    detector.signals().stream().map(control::equipmentName).filter(name -> !name.isEmpty()).toList())).toList());
    }

    static UUID sectionId(TrafficControl.Snapshot snapshot, TrafficDiagram.Edge edge) {
        var from = snapshot.devices().get(edge.from()).device().id();
        var to = edge.to() < 0 ? edge.terminal() : snapshot.devices().get(edge.to()).device().id();
        return UUID.nameUUIDFromBytes((from + "/" + to + "/" + edge.length() + "/" + Arrays.toString(edge.trace()))
            .getBytes(StandardCharsets.UTF_8));
    }

    private static boolean[] outsideTower(TrafficControl.Snapshot snapshot) {
        var edges = snapshot.edges();
        var outside = new boolean[edges.size()];
        var seen = new boolean[edges.size()];
        var controlled = new boolean[snapshot.devices().size()];
        var signal = new boolean[controlled.length];
        var adjacent = new ArrayList<List<Integer>>(controlled.length);
        for (int i = 0; i < controlled.length; i++) {
            adjacent.add(new ArrayList<>());
            var view = snapshot.devices().get(i);
            if (view.local()) continue;
            int anchor = snapshot.anchors().get(i);
            controlled[anchor] = true;
            signal[anchor] |= view.device().signal();
        }
        for (int i = 0; i < edges.size(); i++) {
            var edge = edges.get(i);
            adjacent.get(edge.from()).add(i);
            if (edge.to() >= 0) adjacent.get(edge.to()).add(i);
            outside[i] = edge.external();
        }
        for (int i = 0; i < edges.size(); i++) {
            if (seen[i]) continue;
            var pending = new ArrayDeque<Integer>();
            var branch = new ArrayList<Integer>();
            var boundaries = new HashSet<Integer>();
            pending.add(i);
            seen[i] = true;
            while (!pending.isEmpty()) {
                int index = pending.removeFirst();
                var edge = edges.get(index);
                branch.add(index);
                for (int end : new int[]{edge.from(), edge.to()}) {
                    if (end < 0) continue;
                    if (controlled[end]) {
                        boundaries.add(end);
                        continue;
                    }
                    for (int next : adjacent.get(end)) if (!seen[next]) {
                        seen[next] = true;
                        pending.add(next);
                    }
                }
            }
            if (boundaries.size() == 1 && signal[boundaries.iterator().next()])
                for (int index : branch) outside[index] = true;
        }
        return outside;
    }

    static boolean operable(ServerLevel level, TrafficControl.Device device) {
        if (level.isLoaded(device.pos())) {
            var equipment = level.getBlockState(device.pos()).getBlock();
            if (device.signal() ? !(equipment instanceof TrafficSignal) : !(equipment instanceof RailwayBlocks.Stand)) return false;
        }
        if (!level.isLoaded(device.rail())) return true;
        var track = level.getBlockState(device.rail());
        return device.signal() ? RailNetwork.isRail(track) : track.getBlock() instanceof TrackBlock.Turnout;
    }

    private static List<SignalLever> levers(List<Device> devices) {
        List<SignalLever> result = new ArrayList<>();
        Map<Integer, List<Integer>> byAnchor = new HashMap<>();
        for (var device : devices) {
            if (!device.signal()) continue;
            var indexes = byAnchor.computeIfAbsent(device.anchor(), ignored -> new ArrayList<>());
            int pair = -1;
            for (int index : indexes) {
                var lever = result.get(index);
                if (device.side() < 0 ? lever.left() == null : lever.right() == null) {
                    pair = index;
                    break;
                }
            }
            if (pair < 0) {
                indexes.add(result.size());
                result.add(device.side() < 0 ? new SignalLever(device.id(), null) : new SignalLever(null, device.id()));
            } else {
                var lever = result.get(pair);
                result.set(pair, device.side() < 0 ? new SignalLever(device.id(), lever.right()) : new SignalLever(lever.left(), device.id()));
            }
        }
        return List.copyOf(result);
    }
}
