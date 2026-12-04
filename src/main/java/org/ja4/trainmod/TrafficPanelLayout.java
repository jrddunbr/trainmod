package org.ja4.trainmod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

/** Place connected track sections on schematic lanes, with a column for each section along a route. */
final class TrafficPanelLayout {
    private static final int COLUMN_SPACING = 32;
    private static final int ROW_SPACING = 28;
    private static final int DETOUR_SPACING = 12;

    record Point(int x, int y) {}
    record Track(List<Point> points, TrafficDiagram.Edge edge) {}
    record Layout(Point[] points, int[] yardDirections, boolean[] connected, int[] terminals, int width, int height) {
        List<Point> track(int first, int second, int lane) {
            int yard = yardDirections[first] != 0 ? yardDirections[first] : yardDirections[second];
            var from = points[first];
            var to = points[second];
            if (lane == 0 && yard != 0 && from.x != to.x && from.y != to.y) {
                boolean startsAtThroat = Integer.signum(to.x - from.x) == yard;
                return startsAtThroat ? diagonalFrom(from, to) : diagonalFrom(to, from).reversed();
            }
            return TrafficPanelLayout.track(from, to, lane);
        }
    }
    private record Position(double column, int row) {}
    private record Main(List<Integer> route, boolean eastWest, List<Yard> yards) {
        int along(RailwayConsole.Node node) { return eastWest ? node.x() : node.z(); }
        int across(RailwayConsole.Node node) { return eastWest ? node.z() : node.x(); }
    }
    private record Yard(java.util.Map<Integer, Integer> trackRows, List<Integer> rows, int side, int direction) {}
    private record Search(int[] steps, int[] previous) {
        List<Integer> pathTo(int end) {
            List<Integer> path = new ArrayList<>();
            for (int at = end; at >= 0; at = previous[at]) path.add(at);
            return path.reversed();
        }

        int farthest(List<Integer> choices) {
            return choices.stream().filter(node -> steps[node] >= 0)
                .max(Comparator.comparingInt((Integer node) -> steps[node]).thenComparingInt(node -> -node))
                .orElseThrow();
        }
    }

    private TrafficPanelLayout() {}

    static Point signalPoint(RailwayConsole.Node signal, Point anchor, List<Track> tracks) {
        double travelX = signal.travelX(), travelY = signal.travelZ();
        double best = 0;
        for (var track : tracks) {
            var edge = track.edge;
            var trace = edge.trace();
            if (trace.length < 4) continue;
            for (int end = 0; end < 2; end++) {
                boolean from = end == 0;
                if ((from ? edge.from() : edge.to()) != signal.anchor()) continue;
                int i = from ? 2 : trace.length - 2;
                int east = trace[i], south = trace[i + 1];
                double length = Math.hypot(east, south);
                if (length == 0) continue;
                double alignment = (signal.travelX() * east + signal.travelZ() * south) / length;
                if (Math.abs(alignment) <= best + 1e-6) continue;
                var points = from ? track.points : track.points.reversed();
                var onRail = points.stream().filter(point -> !point.equals(anchor)).findFirst().orElse(null);
                if (onRail == null) continue;
                // Trace deltas face into the ending anchor, while the drawn leg is measured outward from it.
                int sign = (alignment > 0) == from ? 1 : -1;
                travelX = sign * (onRail.x - anchor.x);
                travelY = sign * (onRail.y - anchor.y);
                best = Math.abs(alignment);
            }
        }
        double length = Math.hypot(travelX, travelY);
        return length == 0 ? new Point(anchor.x, anchor.y - 6)
            : new Point(anchor.x - (int) Math.round(6 * travelY / length), anchor.y + (int) Math.round(6 * travelX / length));
    }

    static List<Point> track(Point from, Point to, int lane) {
        if (lane < 0) return track(new Point(from.x, -from.y), new Point(to.x, -to.y), -lane).stream()
            .map(point -> new Point(point.x, -point.y)).toList();
        if (lane == 0 && from.y == to.y && from.x != to.x) return List.of(from, to);
        if (lane == 0) {
            var top = from.y <= to.y ? from : to;
            var bottom = from.y <= to.y ? to : from;
            var points = diagonalFrom(top, bottom);
            return top == from ? points : points.reversed();
        }
        int direction = to.x >= from.x ? 1 : -1;
        int y = Math.max(from.y, to.y) + DETOUR_SPACING * lane;
        int gap = Math.abs(to.x - from.x);
        int fromRun = Math.min(y - from.y, gap / 2), toRun = Math.min(y - to.y, (gap + 1) / 2);
        if (gap <= 4) {
            int offset = 7 + lane * 2;
            int low = y + Math.max(0, offset - (y - to.y));
            return List.of(from, new Point(from.x + offset, from.y + offset), new Point(from.x + offset, low),
                new Point(to.x - offset, low), new Point(to.x - offset, to.y + offset), to);
        }
        int left = from.x + direction * fromRun, right = to.x - direction * toRun;
        return List.of(from, new Point(left, from.y + fromRun), new Point(left, y), new Point(right, y),
            new Point(right, to.y + toRun), to);
    }

    private static List<Point> diagonalFrom(Point from, Point to) {
        int dx = to.x - from.x, dy = to.y - from.y;
        int run = Math.min(Math.abs(dx), Math.abs(dy));
        var bend = new Point(from.x + Integer.signum(dx) * run, from.y + Integer.signum(dy) * run);
        return List.of(from, bend, new Point(bend.x, to.y), to);
    }

    static @org.jspecify.annotations.Nullable Point intersection(Point a, Point b, Point c, Point d) {
        int ux = b.x() - a.x(), uy = b.y() - a.y(), vx = d.x() - c.x(), vy = d.y() - c.y();
        int determinant = ux * vy - uy * vx;
        if (determinant == 0) return null;
        int x = c.x() - a.x(), y = c.y() - a.y();
        double first = (double) (x * vy - y * vx) / determinant;
        double second = (double) (x * uy - y * ux) / determinant;
        if (first < 0 || first > 1 || second < 0 || second > 1) return null;
        return new Point((int) Math.round(a.x() + first * ux), (int) Math.round(a.y() + first * uy));
    }

    static boolean intersects(List<Point> first, List<Point> second, List<Point> junctions) {
        for (int i = 1; i < first.size(); i++) for (int j = 1; j < second.size(); j++) {
            var a = first.get(i - 1);
            var b = first.get(i);
            var c = second.get(j - 1);
            var d = second.get(j);
            if (a.equals(b) || c.equals(d)) continue;
            var crossing = intersection(a, b, c, d);
            if (crossing != null && !nearJunction(crossing, junctions)) return true;
            // The segment intersection formula excludes collinear segments. Check their common interval too.
            for (var point : List.of(a, b, c, d)) if (onSegment(a, b, point) && onSegment(c, d, point)
                && !nearJunction(point, junctions)) return true;
        }
        return false;
    }

    private static boolean onSegment(Point from, Point to, Point at) {
        return (to.x - from.x) * (at.y - from.y) == (to.y - from.y) * (at.x - from.x)
            && at.x >= Math.min(from.x, to.x) && at.x <= Math.max(from.x, to.x)
            && at.y >= Math.min(from.y, to.y) && at.y <= Math.max(from.y, to.y);
    }

    private static boolean nearJunction(Point point, List<Point> junctions) {
        return junctions.stream().anyMatch(junction -> Math.abs(point.x - junction.x) <= 4 && Math.abs(point.y - junction.y) <= 4);
    }

    static Layout arrange(List<RailwayConsole.Node> controls, List<TrafficDiagram.Edge> sections,
                           int left, int top, int width, int height) {
        var nodes = new ArrayList<>(controls);
        var edges = new ArrayList<TrafficDiagram.Edge>();
        var railEnds = new java.util.HashMap<Integer, TrafficDiagram.Terminal>();
        int[] terminals = new int[sections.size()];
        Arrays.fill(terminals, -1);
        for (int i = 0; i < sections.size(); i++) {
            var edge = sections.get(i);
            var end = edge.terminal();
            if (edge.to() < 0 && end != null && end.buffer() && hasTerminalPort(controls.get(edge.from()), end)) {
                int node = nodes.size();
                terminals[i] = node;
                railEnds.put(node, end);
                nodes.add(new RailwayConsole.Node("", 0, -1, node, false, "", end.x(), end.z(), true));
                edges.add(new TrafficDiagram.Edge(edge.from(), node, edge.length(), edge.unknown(), edge.occupied(),
                    edge.external(), edge.outward(), edge.stations()));
            } else edges.add(edge);
        }
        int count = nodes.size();
        var links = new ArrayList<List<Integer>>(count);
        boolean[] ends = new boolean[count];
        boolean[] connected = new boolean[count];
        for (int i = 0; i < count; i++) links.add(new ArrayList<>());
        for (var edge : edges) {
            connected[edge.from()] = true;
            if (edge.to() < 0) ends[edge.from()] |= edge.external();
            else if (edge.from() != edge.to()) {
                connected[edge.to()] = true;
                links.get(edge.from()).add(edge.to());
                links.get(edge.to()).add(edge.from());
            }
        }
        links.replaceAll(neighbors -> neighbors.stream().distinct().sorted().toList());

        Position[] positions = new Position[count];
        double[] x = new double[count];
        int[] yardDirections = new int[count];
        int rows = 0, columns = 0;
        for (int i = 0; i < count; i++) {
            if (nodes.get(i).anchor() != i || positions[i] != null || !connected[i]) continue;
            var initial = search(links, positions, i);
            var component = component(initial, count);
            var mainWithYard = straightMainWithYard(nodes, links, component, railEnds);
            if (mainWithYard != null) {
                rows = positionMainAndYards(nodes, links, positions, component, mainWithYard, yardDirections, rows);
                columns = Math.max(columns, spaceColumns(links, positions, component, x, true));
                continue;
            }
            var boundaries = component.stream().filter(node -> ends[node]).toList();
            if (boundaries.size() < 2)
                boundaries = component.stream().filter(node -> ends[node] || links.get(node).size() < 2).toList();
            if (boundaries.size() < 2) boundaries = component;
            int first = initial.farthest(boundaries);
            var outward = search(links, positions, first);
            int last = outward.farthest(boundaries);
            var main = outward.pathTo(last);
            if (facesLeft(nodes.get(first), nodes.get(last))) main = main.reversed();
            for (int j = 0; j < main.size(); j++) positions[main.get(j)] = new Position(j, rows);
            rows = positionBranches(links, positions, component, main.size(), rows + 1, null, nodes);
            columns = Math.max(columns, spaceColumns(links, positions, component, x, false));
        }

        width = Math.max(width, columns * COLUMN_SPACING);
        height = Math.max(height, (rows - 1) * ROW_SPACING);

        Point[] layout = new Point[count];
        for (int i = 0; i < count; i++) {
            int anchor = nodes.get(i).anchor();
            connected[i] = connected[anchor];
            layout[i] = connected[i] ? new Point(left + (int) Math.round(x[anchor] * width),
                top + (rows <= 1 ? height / 2 : positions[anchor].row * height / (rows - 1)))
                : new Point(left + width / 2, top + height / 2);
        }
        return new Layout(layout, yardDirections, connected, terminals, width, height);
    }

    private static boolean hasTerminalPort(RailwayConsole.Node control, TrafficDiagram.Terminal end) {
        if (!control.signal()) return true;
        // A signal at the near end of a siding still leaves a straight run to the buffer.
        int x = Math.abs(end.x() - control.x()), z = Math.abs(end.z() - control.z());
        return end.dz() == 0 && x > 3 && z <= 1 || end.dx() == 0 && z > 3 && x <= 1;
    }

    private static @org.jspecify.annotations.Nullable Main straightMainWithYard(List<RailwayConsole.Node> nodes,
            List<List<Integer>> links, List<Integer> component, java.util.Map<Integer, TrafficDiagram.Terminal> railEnds) {
        Main best = null;
        for (boolean eastWest : new boolean[]{true, false}) {
            var ordered = component.stream().sorted(Comparator.comparingInt(node -> along(nodes.get(node), eastWest))).toList();
            int[] next = new int[nodes.size()];
            int[] length = new int[nodes.size()];
            Arrays.fill(next, -1);
            for (int node : ordered.reversed()) for (int neighbor : links.get(node)) {
                var from = nodes.get(node);
                var to = nodes.get(neighbor);
                if (across(from, eastWest) == across(to, eastWest) && along(from, eastWest) < along(to, eastWest)
                    && length[neighbor] + 1 > length[node]) {
                    length[node] = length[neighbor] + 1;
                    next[node] = neighbor;
                }
            }
            for (int node : ordered) {
                if (length[node] < 2 || best != null && length[node] < best.route.size()) continue;
                var route = new ArrayList<Integer>();
                for (int at = node; at >= 0; at = next[at]) route.add(at);
                var yards = yards(nodes, links, route, eastWest, railEnds);
                if (!yards.isEmpty()) best = new Main(route, eastWest, yards);
            }
        }
        return best;
    }

    private static List<Yard> yards(List<RailwayConsole.Node> nodes, List<List<Integer>> links,
            List<Integer> route, boolean eastWest, java.util.Map<Integer, TrafficDiagram.Terminal> railEnds) {
        var main = new HashSet<>(route);
        var visited = new HashSet<>(main);
        var yards = new ArrayList<Yard>();
        int base = across(nodes.get(route.getFirst()), eastWest);
        for (int throat : route) for (int branch : links.get(throat)) {
            if (!visited.add(branch)) continue;
            var group = new ArrayList<Integer>();
            var queue = new ArrayDeque<Integer>();
            queue.add(branch);
            var attachments = new HashSet<Integer>();
            var tracks = new HashSet<Integer>();
            while (!queue.isEmpty()) {
                int at = queue.removeFirst();
                group.add(at);
                int row = across(nodes.get(at), eastWest);
                var railEnd = railEnds.get(at);
                if (railEnd != null && (eastWest ? railEnd.dz() == 0 : railEnd.dx() == 0)) tracks.add(row);
                for (int following : links.get(at)) {
                    if (main.contains(following)) attachments.add(following);
                    else {
                        if (row == across(nodes.get(following), eastWest)) tracks.add(row);
                        if (visited.add(following)) queue.add(following);
                    }
                }
            }
            if (attachments.size() != 1 || tracks.size() < 2) continue;
            int side = Integer.signum(across(nodes.get(branch), eastWest) - base);
            if (side == 0 || group.stream().anyMatch(at -> (across(nodes.get(at), eastWest) - base) * side <= 0)) continue;
            int throatColumn = along(nodes.get(throat), eastWest);
            int orientation = group.stream().mapToInt(at -> Integer.signum(along(nodes.get(at), eastWest) - throatColumn)).sum();
            int direction = orientation < 0 ? -1 : 1;
            var trackRows = yardRows(nodes, links, group, eastWest, direction);
            var rows = trackRows.values().stream().distinct().sorted(Comparator.comparingInt(value -> side * (value - base))).toList();
            yards.add(new Yard(trackRows, rows, side, direction));
        }
        return yards;
    }

    private static java.util.Map<Integer, Integer> yardRows(List<RailwayConsole.Node> nodes, List<List<Integer>> links,
                                                             List<Integer> group, boolean eastWest, int direction) {
        var rows = new java.util.LinkedHashMap<Integer, Integer>();
        for (int node : group) rows.put(node, across(nodes.get(node), eastWest));
        for (int leaf : group) {
            if (links.get(leaf).size() != 1) continue;
            int row = across(nodes.get(leaf), eastWest);
            int at = leaf, next = links.get(leaf).getFirst();
            // Continue the siding's horizontal line up to its turn in the ladder. The turnout
            // toe can be a block off the siding's centerline in the world.
            while (rows.containsKey(next) && Math.abs(across(nodes.get(next), eastWest) - row) <= 1
                && Integer.signum(along(nodes.get(at), eastWest) - along(nodes.get(next), eastWest)) == direction) {
                rows.put(next, row);
                if (links.get(next).size() != 2) break;
                var neighbors = links.get(next);
                int previous = at;
                at = next;
                next = neighbors.getFirst() == previous ? neighbors.getLast() : neighbors.getFirst();
            }
        }
        return rows;
    }

    private static int positionMainAndYards(List<RailwayConsole.Node> nodes, List<List<Integer>> links,
            Position[] positions, List<Integer> component, Main main, int[] yardDirections, int firstRow) {
        int above = main.yards.stream().filter(yard -> yard.side < 0).mapToInt(yard -> yard.rows.size()).sum();
        int mainRow = firstRow + above;
        for (int i = 0; i < main.route.size(); i++) positions[main.route.get(i)] = new Position(i, mainRow);

        // Within a yard, keep the physical ordering of parallel tracks and successive points on the ladder.
        // Column spacing is assigned below by connected sections, so the lengths of the yard tracks are immaterial.
        var sorted = component.stream().map(at -> main.along(nodes.get(at))).distinct().sorted().toList();
        int north = 0, south = 0;
        for (var yard : main.yards) {
            int offset = yard.side < 0 ? north : south;
            for (var track : yard.trackRows.entrySet()) {
                int node = track.getKey();
                int row = offset + yard.rows.indexOf(track.getValue()) + 1;
                positions[node] = new Position(yardColumn(nodes, main, sorted, node), mainRow + yard.side * row);
                yardDirections[node] = yard.direction;
            }
            if (yard.side < 0) north += yard.rows.size();
            else south += yard.rows.size();
        }
        int firstBranchRow = mainRow + south + 1;
        if (component.stream().anyMatch(node -> positions[node] == null)) firstBranchRow++;
        return positionBranches(links, positions, component, main.route.size(), firstBranchRow, main, nodes);
    }

    private static double yardColumn(List<RailwayConsole.Node> nodes, Main main, List<Integer> order, int node) {
        int at = java.util.Collections.binarySearch(order, main.along(nodes.get(node)));
        int previous = -1;
        for (int i = 0; i < main.route.size(); i++) {
            int next = java.util.Collections.binarySearch(order, main.along(nodes.get(main.route.get(i))));
            if (at == next) return i;
            if (at < next) return i - 1 + (double) (at - previous) / (next - previous);
            previous = next;
        }
        return main.route.size() - 1 + (double) (at - previous) / (order.size() - previous);
    }

    private static int along(RailwayConsole.Node node, boolean eastWest) { return eastWest ? node.x() : node.z(); }
    private static int across(RailwayConsole.Node node, boolean eastWest) { return eastWest ? node.z() : node.x(); }

    private static List<Integer> component(Search search, int count) {
        List<Integer> nodes = new ArrayList<>();
        for (int i = 0; i < count; i++) if (search.steps[i] >= 0) nodes.add(i);
        return nodes;
    }

    private static boolean facesLeft(RailwayConsole.Node first, RailwayConsole.Node last) {
        // Geography only chooses whether to mirror the diagram.
        int x = first.x() - last.x();
        int z = first.z() - last.z();
        return Math.abs(x) >= Math.abs(z) ? x > 0 : z > 0;
    }

    private static int positionBranches(List<List<Integer>> links, Position[] positions, List<Integer> component,
            int mainSize, int row, @org.jspecify.annotations.Nullable Main main, List<RailwayConsole.Node> nodes) {
        while (component.stream().anyMatch(node -> positions[node] == null)) {
            int start = component.stream().filter(node -> positions[node] != null)
                .filter(node -> links.get(node).stream().anyMatch(next -> positions[next] == null))
                .min(Comparator.comparingDouble((Integer node) -> positions[node].column).thenComparingInt(node -> node))
                .orElseThrow();
            var branch = search(links, positions, start);
            double from = positions[start].column;
            var rejoins = component.stream().filter(node -> node != start && positions[node] != null && branch.steps[node] >= 0);
            int end = rejoins.max(Comparator.comparingDouble((Integer node) -> Math.abs(positions[node].column - from))
                .thenComparingInt(node -> -node)).orElseGet(() -> branch.farthest(component));
            var path = branch.pathTo(end);
            boolean rejoinsTrack = positions[end] != null;
            int sections = path.size() - 1;
            int direction = from < (mainSize - 1) / 2.0 || mainSize == 1 ? 1 : -1;
            if (main != null) direction = main.along(nodes.get(start)) <= main.along(nodes.get(end)) ? 1 : -1;
            double to = rejoinsTrack ? positions[end].column : from + direction * sections;
            for (int i = 1; i < path.size(); i++) {
                int at = path.get(i);
                if (positions[at] == null) positions[at] = new Position(from + (to - from) * i / sections, row);
            }
            row++;
        }
        return row;
    }

    /** Longer paths through a loop widen its shared columns and leave the shorter path on its own lane. */
    private static int spaceColumns(List<List<Integer>> links, Position[] positions, List<Integer> component, double[] x,
                                     boolean keepYardOrdering) {
        var ordered = component.stream().sorted(Comparator.comparingDouble((Integer node) -> positions[node].column)
            .thenComparingInt(node -> positions[node].row).thenComparingInt(node -> node)).toList();
        int[] order = new int[positions.length];
        for (int i = 0; i < ordered.size(); i++) order[ordered.get(i)] = i;
        int[] columns = new int[positions.length];
        if (keepYardOrdering) for (int at : ordered) {
            columns[at] = (int) Math.floor(positions[at].column - Math.min(0, positions[ordered.getFirst()].column));
        }
        int last = 0;
        for (int at : ordered) {
            for (int next : links.get(at)) if (order[next] > order[at]) columns[next] = Math.max(columns[next], columns[at] + 1);
            last = Math.max(last, columns[at]);
        }
        for (int node : component) x[node] = last == 0 ? 0.5 : (double) columns[node] / last;
        return last;
    }

    private static Search search(List<List<Integer>> links, Position[] positions, int start) {
        int[] steps = new int[links.size()];
        int[] previous = new int[links.size()];
        Arrays.fill(steps, -1);
        Arrays.fill(previous, -1);
        var queue = new ArrayDeque<Integer>();
        queue.add(start);
        steps[start] = 0;
        while (!queue.isEmpty()) {
            int current = queue.removeFirst();
            for (int next : links.get(current)) {
                if (steps[next] >= 0 || current == start && positions[start] != null && positions[next] != null) continue;
                steps[next] = steps[current] + 1;
                previous[next] = current;
                if (positions[next] == null) queue.addLast(next);
            }
        }
        return new Search(steps, previous);
    }
}
