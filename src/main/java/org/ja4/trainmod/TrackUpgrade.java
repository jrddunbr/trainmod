package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

record TrackUpgrade(Map<BlockPos, RailNetwork.Rail> existing, Map<BlockPos, BlockState> retained) {
    private static final double TOLERANCE_SQUARED = 1e-8;

    private record Segment(TrackGeometry.Path path, Vec3 origin, TrackGeometry.ColumnSpan column) {
        boolean fits(Segment other) {
            return path.section(column.start(), column.end()).points().stream().allMatch(point -> {
                var target = point.add(origin).subtract(other.origin);
                double distance = Math.clamp(other.path.project(target), other.column.start(), other.column.end());
                return other.path.point(distance).distanceToSqr(target) <= TOLERANCE_SQUARED;
            });
        }
    }

    static final class Survey {
        private final Level level;
        private final Map<BlockPos, Optional<RailNetwork.Rail>> rails = new HashMap<>();

        Survey(Level level) { this.level = level; }

        void find(Player player, BlockPos clicked, int rotation, boolean left, TrackGeometry.Kind kind,
                  TrackGeometry.Shape shape, double score, boolean preview, List<TrackItem.Placement> candidates) {
            int[] through = kind.scissors() ? new int[]{0, 1} : kind.activeRoutes(false, left);
            var required = new HashMap<BlockPos, List<Segment>>();
            for (int route : through) addSegments(required, shape.routes().get(route));
            var all = new HashMap<BlockPos, List<Segment>>();
            for (var path : shape.routes()) addSegments(all, path);
            var anchors = required.keySet().stream()
                .sorted(Comparator.comparingDouble((BlockPos offset) -> offset.distSqr(BlockPos.ZERO))
                    .thenComparing(Comparator.naturalOrder())).toList();
            for (BlockPos offset : anchors) {
                BlockPos root = clicked.subtract(offset);
                var missing = new ArrayList<BlockPos>();
                var upgrade = match(player, root, shape, required, all, preview, missing);
                if (upgrade != null) {
                    candidates.add(new TrackItem.Placement(root, rotation, left, false, shape,
                        score - 0.01 * Math.sqrt(offset.distSqr(BlockPos.ZERO)), List.copyOf(missing), upgrade));
                    if (missing.isEmpty()) return;
                }
            }
        }

        private static void addSegments(Map<BlockPos, List<Segment>> segments, TrackGeometry.Path path) {
            for (var column : path.columns()) {
                segments.computeIfAbsent(column.column(), ignored -> new ArrayList<>()).add(new Segment(path, Vec3.ZERO, column));
            }
        }

        private TrackUpgrade match(Player player, BlockPos root, TrackGeometry.Shape shape,
                                   Map<BlockPos, List<Segment>> required, Map<BlockPos, List<Segment>> all,
                                   boolean preview, List<BlockPos> missing) {
            var origin = TrackGeometry.origin(root);
            var replaced = new LinkedHashMap<BlockPos, RailNetwork.Rail>();
            for (var entry : required.entrySet()) {
                var cell = root.offset(entry.getKey());
                var rail = rail(cell);
                if (rail == null) return null;
                var previous = segment(rail, cell, origin);
                if (previous == null || entry.getValue().stream().anyMatch(segment -> !segment.fits(previous)
                    || !previous.fits(segment))) return null;
            }
            for (BlockPos offset : shape.cells()) {
                BlockPos cell = root.offset(offset);
                if (!usable(player, cell) || !level.getFluidState(cell).isEmpty()) return null;
                if (!level.getBlockState(cell).canBeReplaced()) {
                    var rail = rail(cell);
                    var options = all.getOrDefault(offset, List.of());
                    var previous = rail == null ? null : segment(rail, cell, origin);
                    if (previous == null || options.stream().noneMatch(previous::fits)) return null;
                    replaced.put(rail.root(), rail);
                }
                if (!TrackBlock.supported(level, cell, false)) {
                    if (!preview) return null;
                    missing.add(cell.below());
                }
            }
            var retained = new LinkedHashMap<BlockPos, BlockState>();
            for (var rail : replaced.values()) {
                for (BlockPos cell : rail.cells()) {
                    if (shape.cells().contains(cell.subtract(root))) continue;
                    var state = level.getBlockState(cell);
                    var track = (TrackBlock) state.getBlock();
                    if (!track.kind.flexibleStraight() || !rail.levelStraight() || !usable(player, cell)) return null;
                    int rotation = state.getValue(TrackBlock.ROTATION);
                    // The part of an old straight kit outside the switch becomes individual straight sections.
                    retained.put(cell, Trainmod.TRACK.get(TrackGeometry.Kind.STRAIGHT).get().segment(rotation, true, 0)
                        .setValue(TrackBlock.CONDITION, state.getValue(TrackBlock.CONDITION)));
                }
            }
            return new TrackUpgrade(replaced, retained);
        }

        private boolean usable(Player player, BlockPos cell) {
            return level.isInWorldBounds(cell) && level.isLoaded(cell) && level.mayInteract(player, cell);
        }

        private RailNetwork.Rail rail(BlockPos cell) {
            var cached = rails.get(cell);
            if (cached != null) return cached.orElse(null);
            var state = level.getBlockState(cell);
            if (state.getBlock() instanceof TrackBlock track && !track.kind.turnout() && !track.kind.crossing()
                && track.kind != TrackGeometry.Kind.BRIDGE_STRAIGHT) {
                var routes = RailNetwork.physicalRailsAt(level, cell);
                if (routes.size() == 1) {
                    var rail = routes.getFirst();
                    var intact = rail.broken().isEmpty() ? Optional.of(rail) : Optional.<RailNetwork.Rail>empty();
                    rail.cells().forEach(block -> rails.put(block, intact));
                    return intact.orElse(null);
                }
            }
            rails.put(cell, Optional.empty());
            return null;
        }

        private static Segment segment(RailNetwork.Rail rail, BlockPos cell, Vec3 origin) {
            for (var column : rail.path().columns()) {
                if (rail.root().offset(column.column()).equals(cell)) {
                    return new Segment(rail.path(), rail.origin().subtract(origin), column);
                }
            }
            return null;
        }
    }

    boolean prepare(ServerLevel level, ServerPlayer player, Map<BlockPos, BlockState> changes) {
        if (TrafficControl.get(level).trackInUse(level, existing.keySet())) return false;
        for (var rail : existing.values()) {
            for (BlockPos cell : rail.cells()) {
                if (!TrackWork.mayBreak(level, player, cell, level.getBlockState(cell))) return false;
            }
        }
        changes.putAll(retained);
        return true;
    }

    TrackBlock.Condition condition(ServerLevel level, BlockPos cell) {
        var state = level.getBlockState(cell);
        return state.getBlock() instanceof TrackBlock ? state.getValue(TrackBlock.CONDITION) : TrackBlock.Condition.UNBALLASTED;
    }

    void rebind(ServerLevel level) {
        TrafficControl.get(level).trackUpgraded(level, this);
        StationDestinations.get(level).trackUpgraded(level, this);
    }

    RailNetwork.Position relocate(ServerLevel level, BlockPos root, int route, double distance, int direction) {
        var old = existing.get(root);
        if (old == null || old.route() != route) return null;
        var point = old.point(distance);
        // Choose the interior cell at a piece's endpoint.
        var cell = old.trackCell(old.point(Math.clamp(distance, 1e-5, old.path().length - 1e-5)));
        if (cell == null) return null;
        var heading = old.path().tangent(distance);
        RailNetwork.Position match = null;
        double best = Double.POSITIVE_INFINITY;
        for (var rail : RailNetwork.physicalRailsAt(level, cell)) {
            double at = rail.project(point);
            double dot = rail.path().tangent(at).dot(heading);
            if (rail.point(at).distanceToSqr(point) > TOLERANCE_SQUARED || Math.abs(dot) < 0.995) continue;
            double error = 0;
            for (double shift : new double[]{-0.1, 0.1}) {
                var nearby = old.point(Math.clamp(distance + shift, 0, old.path().length));
                error += rail.point(rail.project(nearby)).distanceToSqr(nearby);
            }
            if (error < best) {
                match = new RailNetwork.Position(rail, at, dot < 0 ? -direction : direction);
                best = error;
            }
        }
        return match;
    }
}
