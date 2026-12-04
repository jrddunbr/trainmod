package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import org.ja4.trainmod.TrafficPanelLayout.Point;

/** A plan view for rail networks that cannot be laid out as a continuous schematic. */
final class TrafficTrackPlan {
    private static final double PIXELS_PER_UNIT = 9.0 / TrafficDiagram.TRACE_UNITS_PER_BLOCK;
    private static final int MAX_GAP = 56;
    private static final int MIN_GAP_CAP = 24;
    private static final int EXTERNAL_LEAD = 5 * TrafficDiagram.TRACE_UNITS_PER_BLOCK;

    record Layout(Point[] points, boolean[] connected, List<List<Point>> tracks, int width) {}

    private record Axis(int[] coordinates, double[] pixels, List<Integer> bends) {
        static Axis compressed(int[] coordinates, int budget) {
            double gapCap = gapCap(coordinates, budget);
            double scale = Math.clamp(budget / Math.max(1, span(coordinates, gapCap)), 0.6, 1);
            var pixels = new double[coordinates.length];
            var bends = new ArrayList<Integer>();
            for (int i = 1; i < coordinates.length; i++) {
                double length = (coordinates[i] - coordinates[i - 1]) * PIXELS_PER_UNIT;
                pixels[i] = pixels[i - 1] + Math.min(length, gapCap) * scale;
                if (length > gapCap) {
                    if (bends.isEmpty() || bends.getLast() != coordinates[i - 1]) bends.add(coordinates[i - 1]);
                    bends.add(coordinates[i]);
                }
            }
            return new Axis(coordinates, pixels, bends);
        }

        private static double gapCap(int[] coordinates, int budget) {
            if (span(coordinates, MAX_GAP) <= budget) return MAX_GAP;
            double low = MIN_GAP_CAP, high = MAX_GAP;
            for (int i = 0; i < 8; i++) {
                double middle = (low + high) / 2;
                if (span(coordinates, middle) > budget) high = middle;
                else low = middle;
            }
            return low;
        }

        private static double span(int[] coordinates, double cap) {
            double total = 0;
            for (int i = 1; i < coordinates.length; i++)
                total += Math.min(cap, (coordinates[i] - coordinates[i - 1]) * PIXELS_PER_UNIT);
            return total;
        }

        int size() { return (int) Math.ceil(pixels[pixels.length - 1]); }

        double at(double coordinate) {
            int index = Arrays.binarySearch(coordinates, (int) Math.floor(coordinate));
            if (index < 0) index = Math.max(0, -index - 2);
            if (index == coordinates.length - 1) return pixels[index];
            double fraction = (coordinate - coordinates[index]) / (coordinates[index + 1] - coordinates[index]);
            return pixels[index] + fraction * (pixels[index + 1] - pixels[index]);
        }

        void addBends(TreeSet<Double> fractions, int from, int to) {
            for (int bend : bends) if (bend > Math.min(from, to) && bend < Math.max(from, to))
                fractions.add((double) (bend - from) / (to - from));
        }
    }

    private record Projection(Axis x, Axis z, boolean rotate, int left, int top) {
        Point project(double east, double south) {
            double across = x.at(east), down = z.at(south);
            // Rotate a predominantly north–south railroad to fit the wider display.
            return rotate ? new Point(left + (int) Math.round(down), top + x.size() - (int) Math.round(across))
                : new Point(left + (int) Math.round(across), top + (int) Math.round(down));
        }

        List<Point> track(List<Point> world) {
            var points = new ArrayList<Point>();
            points.add(project(world.getFirst().x(), world.getFirst().y()));
            for (int i = 1; i < world.size(); i++) {
                var from = world.get(i - 1);
                var to = world.get(i);
                // Split at changes in scale so compression cannot pull a diagonal across another physical route.
                var fractions = new TreeSet<Double>();
                x.addBends(fractions, from.x(), to.x());
                z.addBends(fractions, from.y(), to.y());
                fractions.add(1.0);
                for (double fraction : fractions) {
                    var point = project(from.x() + (to.x() - from.x()) * fraction, from.y() + (to.y() - from.y()) * fraction);
                    if (!point.equals(points.getLast())) points.add(point);
                }
            }
            return points;
        }
    }

    private TrafficTrackPlan() {}

    static Layout arrange(List<RailwayConsole.Node> nodes, List<TrafficDiagram.Edge> edges,
                          int left, int top, int availableWidth, int availableHeight) {
        var east = new TreeSet<Integer>();
        var south = new TreeSet<Integer>();
        var paths = new ArrayList<List<Point>>(edges.size());
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (var edge : edges) {
            var path = decode(edge, nodes);
            if (edge.external() && edge.to() < 0) path = externalLead(path);
            paths.add(path);
            east.add(path.getFirst().x());
            south.add(path.getFirst().y());
            if (!edge.external() || edge.to() >= 0) {
                east.add(path.getLast().x());
                south.add(path.getLast().y());
            }
            for (var point : path) {
                minX = Math.min(minX, point.x());
                maxX = Math.max(maxX, point.x());
                minZ = Math.min(minZ, point.y());
                maxZ = Math.max(maxZ, point.y());
            }
        }
        if (!paths.isEmpty()) {
            // Empty space between controls can be shortened even when the track bends within it.
            east.add(minX);
            east.add(maxX);
            south.add(minZ);
            south.add(maxZ);
        }
        int[] xCoordinates = east.isEmpty() ? new int[]{0} : east.stream().mapToInt(Integer::intValue).toArray();
        int[] zCoordinates = south.isEmpty() ? new int[]{0} : south.stream().mapToInt(Integer::intValue).toArray();
        int widthBudget = Math.max(240, availableWidth), heightBudget = Math.max(160, availableHeight);
        boolean rotate = Axis.span(zCoordinates, MAX_GAP) > Axis.span(xCoordinates, MAX_GAP) * 1.25;
        var x = Axis.compressed(xCoordinates, rotate ? heightBudget : widthBudget);
        var z = Axis.compressed(zCoordinates, rotate ? widthBudget : heightBudget);
        int width = rotate ? z.size() : x.size();
        var projection = new Projection(x, z, rotate, left + Math.max(0, (availableWidth - width) / 2), top);
        var points = new Point[nodes.size()];
        var tracks = new ArrayList<List<Point>>(edges.size());
        for (int i = 0; i < edges.size(); i++) {
            var edge = edges.get(i);
            var track = projection.track(paths.get(i));
            tracks.add(track);
            if (points[edge.from()] == null) points[edge.from()] = track.getFirst();
            if (edge.to() >= 0 && points[edge.to()] == null) points[edge.to()] = track.getLast();
        }
        // Every track at a device meets the same point, even where the physical routes differ slightly at the toe.
        for (int i = 0; i < edges.size(); i++) {
            var edge = edges.get(i);
            var track = tracks.get(i);
            track.set(0, points[edge.from()]);
            if (edge.to() >= 0) {
                var end = points[edge.to()];
                if (track.size() == 1 && !end.equals(track.getFirst())) track.add(end);
                else track.set(track.size() - 1, end);
            }
            tracks.set(i, List.copyOf(track));
        }
        var connected = new boolean[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            var at = points[nodes.get(i).anchor()];
            connected[i] = at != null;
            points[i] = at;
        }
        return new Layout(points, connected, List.copyOf(tracks), width);
    }

    private static List<Point> externalLead(List<Point> path) {
        double remaining = EXTERNAL_LEAD;
        for (int i = 1; i < path.size(); i++) {
            var from = path.get(i - 1);
            var to = path.get(i);
            int dx = to.x() - from.x(), dz = to.y() - from.y();
            double length = Math.hypot(dx, dz);
            if (length > remaining) {
                var lead = new ArrayList<>(path.subList(0, i));
                lead.add(new Point(from.x() + (int) Math.round(dx * remaining / length),
                    from.y() + (int) Math.round(dz * remaining / length)));
                return lead;
            }
            remaining -= length;
        }
        return path;
    }

    private static List<Point> decode(TrafficDiagram.Edge edge, List<RailwayConsole.Node> nodes) {
        var points = new ArrayList<Point>();
        int x = 0, z = 0;
        var trace = edge.trace();
        for (int i = 0; i + 1 < trace.length; i += 2) {
            x += trace[i];
            z += trace[i + 1];
            points.add(new Point(x, z));
        }
        if (!points.isEmpty()) return points;

        var start = nodes.get(edge.from());
        points.add(blockPoint(start.x(), start.z()));
        if (edge.to() >= 0) {
            var end = nodes.get(edge.to());
            points.add(blockPoint(end.x(), end.z()));
        } else if (edge.terminal() != null) {
            points.add(blockPoint(edge.terminal().x(), edge.terminal().z()));
        }
        return points;
    }

    private static Point blockPoint(int x, int z) {
        return new Point(x * TrafficDiagram.TRACE_UNITS_PER_BLOCK, z * TrafficDiagram.TRACE_UNITS_PER_BLOCK);
    }
}
