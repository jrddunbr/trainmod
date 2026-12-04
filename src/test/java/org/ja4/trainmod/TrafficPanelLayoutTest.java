package org.ja4.trainmod;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

final class TrafficPanelLayoutTest {
    @Test
    void longMainlineDoesNotCompressNearbyYardSwitches() {
        var nodes = List.of(node(0), node(1), node(2), node(3));
        var compressedYard = layout(nodes, edge(0, 1, 500), edge(1, 2, 3), edge(2, 3, 2));
        var compactRailroad = layout(nodes, edge(0, 1, 2), edge(1, 2, 2), edge(2, 3, 2));

        assertArrayEquals(compactRailroad, compressedYard);
        assertEquals(100, compressedYard[1].x() - compressedYard[0].x());
        assertEquals(100, compressedYard[2].x() - compressedYard[1].x());
        assertEquals(100, compressedYard[3].x() - compressedYard[2].x());
    }

    @Test
    void throughMainStaysHorizontalWhenTheYardHasMoreSwitches() {
        var nodes = List.of(node(0), node(1), node(2), node(3), node(4), node(5), node(6));
        var points = layout(nodes, external(0), edge(0, 1, 6), edge(1, 2, 6), external(2),
            edge(1, 3, 2), edge(3, 4, 2), edge(4, 5, 2), edge(5, 6, 2));

        assertEquals(points[0].y(), points[1].y());
        assertEquals(points[1].y(), points[2].y());
        assertNotEquals(points[1].y(), points[3].y());
    }

    @Test
    void parallelYardTracksFanOutFromTheDiagonalLadderWithoutCrossing() {
        var nodes = List.of(node(0, -171, 0), node(1, -138, 0), node(2, -41, 0), node(3, -25, 0),
            node(4, -24, 0), node(5, 0, 0), node(6, 2, 0), node(7, -33, 8), node(8, -33, 10), node(9, -33, 97),
            node(10, -9, -3), node(11, -12, -5), node(12, -15, -8), node(13, -25, -18),
            node(14, -17, -3), node(15, -89, -3), node(16, -17, -6), node(17, -89, -6),
            node(18, -20, -9), node(19, -89, -9));
        var edges = List.of(edge(0, 1, 33), edge(1, 2, 97), edge(2, 3, 16), edge(3, 4, 1), edge(4, 5, 24), edge(5, 6, 2),
            external(6), edge(2, 7, 12), edge(3, 7, 12), edge(7, 8, 2), edge(8, 9, 87), external(9),
            edge(5, 10, 10), edge(10, 11, 4), edge(11, 12, 4), edge(12, 13, 14), external(13),
            edge(10, 14, 8), edge(14, 15, 70), edge(11, 16, 6), edge(16, 17, 70), edge(12, 18, 6), edge(18, 19, 70));
        var layout = TrafficPanelLayout.arrange(nodes, edges, 0, 0, 400, 100);
        var points = layout.points();

        for (int i = 1; i <= 6; i++) assertEquals(points[0].y(), points[i].y());
        assertTrue(points[0].x() < points[6].x());
        assertTrue(points[7].y() > points[0].y());
        assertEquals(points[8].y(), points[9].y());
        assertTrue(points[9].x() > points[8].x());
        assertTrue(points[13].y() < points[19].y() && points[19].y() < points[17].y() && points[17].y() < points[15].y());
        var bend = layout.track(5, 10, 0).get(1);
        assertTrue(bend.x() < points[5].x() && bend.y() < points[5].y());
        assertEquals(points[5].x() - bend.x(), points[5].y() - bend.y());

        var yard = edges.stream().filter(edge -> edge.from() >= 10 && edge.to() >= 10).toList();
        for (var edge : yard) for (var other : yard) {
            if (edge.from() == other.from() || edge.from() == other.to() || edge.to() == other.from() || edge.to() == other.to()) continue;
            var a = layout.track(edge.from(), edge.to(), 0);
            var b = layout.track(other.from(), other.to(), 0);
            for (int i = 1; i < a.size(); i++) for (int j = 1; j < b.size(); j++)
                assertNull(TrafficPanelLayout.intersection(a.get(i - 1), a.get(i), b.get(j - 1), b.get(j)));
        }

        // Removing the end signals collapses each siding into a single terminal edge from its turnout.
        var unsignalled = new java.util.ArrayList<>(edges.subList(0, edges.size() - 6));
        unsignalled.add(terminal(10, -89, -3));
        unsignalled.add(terminal(11, -89, -6));
        unsignalled.add(terminal(12, -89, -9));
        var withoutSignals = TrafficPanelLayout.arrange(nodes.subList(0, 14), unsignalled, 0, 0, 400, 100);
        var ends = withoutSignals.terminals();
        var low = withoutSignals.track(10, ends[ends.length - 3], 0);
        var middle = withoutSignals.track(11, ends[ends.length - 2], 0);
        var high = withoutSignals.track(12, ends[ends.length - 1], 0);
        assertTrue(high.getLast().y() < middle.getLast().y() && middle.getLast().y() < low.getLast().y());
        assertTrue(low.getLast().x() < low.getFirst().x());
        assertEquals(withoutSignals.points()[0].y(), withoutSignals.points()[6].y());
        assertTrue(!TrafficPanelLayout.intersects(low, middle, List.of())
            && !TrafficPanelLayout.intersects(low, high, List.of()) && !TrafficPanelLayout.intersects(middle, high, List.of()));

        var approachSignals = new java.util.ArrayList<>(nodes);
        for (int index : new int[]{14, 16, 18}) {
            var node = nodes.get(index);
            approachSignals.set(index, new RailwayConsole.Node(node.label(), 0, -1, index, true, "", node.x(), node.z(), false));
        }
        var endsRemoved = new java.util.ArrayList<>(edges.subList(0, edges.size() - 6));
        endsRemoved.addAll(List.of(edge(10, 14, 8), edge(11, 16, 6), edge(12, 18, 6),
            terminal(14, -89, -3), terminal(16, -89, -6), terminal(18, -89, -9)));
        var partial = TrafficPanelLayout.arrange(approachSignals, endsRemoved, 0, 0, 400, 100);
        assertEquals(partial.points()[0].y(), partial.points()[6].y());
        for (int i = endsRemoved.size() - 3; i < endsRemoved.size(); i++) {
            int signal = endsRemoved.get(i).from();
            int buffer = partial.terminals()[i];
            assertTrue(buffer >= 0 && partial.points()[buffer].x() < partial.points()[signal].x());
            assertEquals(partial.points()[signal].y(), partial.points()[buffer].y());
        }
        var scrollable = TrafficPanelLayout.arrange(approachSignals, endsRemoved, 0, 0, 65, 20);
        assertTrue(scrollable.width() > 65 && scrollable.height() > 20);
        var scrollablePoints = scrollable.points();
        assertTrue(scrollablePoints[16].y() - scrollablePoints[18].y() >= 28
            && scrollablePoints[14].y() - scrollablePoints[16].y() >= 28,
            "The compact viewport leaves room between yard tracks for the signal controls");
        assertTrue(scrollablePoints[5].x() - scrollablePoints[4].x() >= 32,
            "Adjacent controls keep their column spacing on a narrow board");
    }

    @Test
    void extraSectionsInALoopSetTheWidthBetweenItsJunctions() {
        var nodes = List.of(node(0), node(1), node(2), node(3), node(4), node(5), node(6), node(7));
        var points = layout(nodes, edge(0, 1, 15), edge(1, 2, 500), edge(2, 6, 500), edge(6, 7, 15),
            edge(1, 3, 2), edge(3, 4, 2), edge(4, 5, 2), edge(5, 6, 2));

        assertEquals(points[1].y(), points[6].y());
        assertEquals(points[1].y(), points[2].y());
        assertNotEquals(points[2].y(), points[4].y());
        assertEquals(points[3].y(), points[5].y());
        int column = points[1].x() - points[0].x();
        assertEquals(4 * column, points[6].x() - points[1].x());
        assertTrue(points[1].x() < points[3].x() && points[3].x() < points[4].x()
            && points[4].x() < points[5].x() && points[5].x() < points[6].x());
    }

    @Test
    void equalLoopsKeepSeparateLanesAndOpposingSignalsShareAnAnchor() {
        var nodes = List.of(node(0), node(1), node(2), node(3), node(4), node(5),
            new RailwayConsole.Node("Opposing signal", 0, -1, 1, true, "", 1, 0, false));
        var points = layout(nodes, edge(0, 1, 12), edge(1, 2, 45), edge(1, 3, 2),
            edge(2, 4, 45), edge(3, 4, 2), edge(4, 5, 12));

        assertEquals(points[1], points[6]);
        assertEquals(points[2].x(), points[3].x());
        assertNotEquals(points[2].y(), points[3].y());
    }

    @Test
    void opposingSignalsSitOnTheirRightSidesOnARotatedTrackPlan() {
        var southbound = signal(0, 0, 1);
        var northbound = signal(0, 0, -1);
        var nodes = List.of(southbound, node(1, 0, 14), northbound);
        var edge = trace(0, 1, 0, 0, 0, 14);
        var plan = TrafficTrackPlan.arrange(nodes, List.of(edge), 0, 0, 400, 100);
        var tracks = List.of(new TrafficPanelLayout.Track(plan.tracks().getFirst(), edge));
        var anchor = plan.points()[0];
        assertEquals(new TrafficPanelLayout.Point(anchor.x(), anchor.y() + 6), TrafficPanelLayout.signalPoint(southbound, anchor, tracks));
        assertEquals(new TrafficPanelLayout.Point(anchor.x(), anchor.y() - 6), TrafficPanelLayout.signalPoint(northbound, anchor, tracks));
    }

    @Test
    void diagonalSignalUsesItsTravelDirectionAtTheEndOfAnEdge() {
        var edge = trace(0, 1, 0, 0, 6, 6);
        var anchor = new TrafficPanelLayout.Point(30, 30);
        var tracks = List.of(new TrafficPanelLayout.Track(List.of(new TrafficPanelLayout.Point(10, 10), anchor), edge));
        assertEquals(new TrafficPanelLayout.Point(26, 34), TrafficPanelLayout.signalPoint(signal(1, 1, 1), anchor, tracks));
        assertEquals(new TrafficPanelLayout.Point(34, 26), TrafficPanelLayout.signalPoint(signal(1, -1, -1), anchor, tracks));
    }

    private static RailwayConsole.Node signal(int anchor, double travelX, double travelZ) {
        return new RailwayConsole.Node("Signal", 0, -1, anchor, true, "", 0, 0, false, "S1", null, travelX, travelZ);
    }

    @Test
    void branchAndReturnLinesUseOnlyHorizontalVerticalAndDiagonalSegments() {
        var start = new TrafficPanelLayout.Point(20, 10);
        for (int x : new int[]{5, 20, 23, 120}) for (int y : new int[]{2, 10, 38}) for (int lane = 0; lane <= 2; lane++) {
            var end = new TrafficPanelLayout.Point(x, y);
            var trace = TrafficPanelLayout.track(start, end, lane);
            assertEquals(start, trace.getFirst());
            assertEquals(end, trace.getLast());
            for (int i = 1; i < trace.size(); i++) {
                int dx = Math.abs(trace.get(i).x() - trace.get(i - 1).x());
                int dy = Math.abs(trace.get(i).y() - trace.get(i - 1).y());
                assertTrue(dx == 0 || dy == 0 || dx == dy);
            }
        }
    }

    @Test
    void trackPlanDrawsAContinuousWyeAndShortensTheLongApproach() {
        var nodes = List.of(node(0, -180, 0), node(1, 0, 0), node(2, 12, 0), node(3, 6, 6));
        var edges = List.of(trace(0, 1, -180, 0, 180, 0), trace(1, 2, 0, 0, 12, 0),
            trace(1, 3, 0, 0, 3, 3, 0, 3, 3, 0), trace(3, 2, 6, 6, 6, -6),
            trace(3, -1, 6, 6, 3, 0, 3, 3));
        var plan = TrafficTrackPlan.arrange(nodes, edges, 0, 0, 200, 160);
        assertEquals(edges.size(), plan.tracks().size());
        for (int i = 0; i < edges.size(); i++) {
            var edge = edges.get(i);
            var track = plan.tracks().get(i);
            assertEquals(plan.points()[edge.from()], track.getFirst());
            if (edge.to() >= 0) assertEquals(plan.points()[edge.to()], track.getLast());
        }
        assertTrue(plan.tracks().get(2).size() >= 4, "The route retains its intermediate bends");
        assertTrue(plan.points()[1].x() - plan.points()[0].x() < plan.points()[2].x() - plan.points()[1].x(),
            "The long empty approach uses less board space than the wye");
        assertTrue(plan.points()[3].y() > plan.points()[1].y(), "The branch stays on its physical side of the main");

        var outside = new java.util.ArrayList<>(edges);
        var distant = trace(2, -1, 12, 0, 180, -70, 200, -20);
        outside.add(new TrafficDiagram.Edge(2, -1, 400, false, "", true, 1, List.of(), null, false, false, distant.trace()));
        var withLead = TrafficTrackPlan.arrange(nodes, outside, 0, 0, 200, 160);
        var lead = withLead.tracks().getLast();
        assertEquals(withLead.points()[2], lead.getFirst());
        assertTrue(withLead.width() <= plan.width() + 45 && lead.getLast().y() < lead.getFirst().y(),
            "An approach outside tower territory keeps its direction without taking up the canvas");
    }

    private static TrafficDiagram.Edge trace(int from, int to, int... deltas) {
        int[] coordinates = java.util.Arrays.stream(deltas).map(delta -> delta * TrafficDiagram.TRACE_UNITS_PER_BLOCK).toArray();
        return new TrafficDiagram.Edge(from, to, 0, false, "", false, 0, List.of(), null, false, false, coordinates);
    }

    private static TrafficPanelLayout.Point[] layout(List<RailwayConsole.Node> nodes, TrafficDiagram.Edge... edges) {
        return TrafficPanelLayout.arrange(nodes, List.of(edges), 0, 0, 300, 100).points();
    }

    private static RailwayConsole.Node node(int index) {
        return node(index, index, 0);
    }

    private static RailwayConsole.Node node(int index, int x, int z) {
        return new RailwayConsole.Node("Device " + index, 0, -1, index, false, "", x, z, false);
    }

    private static TrafficDiagram.Edge edge(int from, int to, double length) {
        return new TrafficDiagram.Edge(from, to, length, false, "", false, 0, List.of());
    }

    private static TrafficDiagram.Edge external(int from) {
        return new TrafficDiagram.Edge(from, -1, 50, false, "", true, 1, List.of());
    }

    private static TrafficDiagram.Edge terminal(int from, int x, int z) {
        return new TrafficDiagram.Edge(from, -1, 77, false, "", true, 1, List.of(),
            new TrafficDiagram.Terminal(x, z, -1, 0, true));
    }
}
