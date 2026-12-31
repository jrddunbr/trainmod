package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class BridgeWork {
    private static final int SECTION = 24;
    private static final int TRUSS_AIR_SPACING = 2 * Design.TRUSS.pierSpacing;
    private static final int MAX_DEPTH = 75;
    private static final int ISLAND_DEPTH = 8;
    private static final int MASONRY_LENGTH = 18;
    private static final int MASONRY_DEPTH = 10;
    private static final int MASONRY_PASSAGE = 5;
    private static final int MASONRY_HEADROOM = 3;
    private static final int ABUTMENT_HALF_WIDTH = 2;
    private static final int DIAGONAL_PARAPET_OFFSET = ABUTMENT_HALF_WIDTH + 1;
    private static final int MAX_ISLAND_RADIUS = islandRadius(ABUTMENT_HALF_WIDTH);
    private static final int TRACK_CLEARANCE = 3;
    private static final int APPROACH_LENGTH = TrackWork.BALLAST_DEPTH;
    private static final int BALLAST_REACH = TrackWork.BALLAST_DEPTH + 1;
    private static final int PARALLEL_REACH = 10;
    private static final int SHARED_DECK_SPACING = 3;
    private static final int BRIDGE_RAILS = TrackMaterials.railsFor(TrackGeometry.Kind.BRIDGE_STRAIGHT);
    private static final int GUARD_RAILS = BRIDGE_RAILS - TrackMaterials.railsFor(TrackGeometry.Kind.STRAIGHT);

    enum Design {
        MASONRY(9), STEEL(13), TRUSS(13);

        final int pierSpacing;

        Design(int pierSpacing) { this.pierSpacing = pierSpacing; }

        String id() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    record Crossing(List<Integer> depths, boolean ends, TrackWork.@Nullable Issue obstruction, BridgeFlag.@Nullable Span flag) {
        Crossing(List<Integer> depths, boolean ends, TrackWork.@Nullable Issue obstruction) {
            this(depths, ends, obstruction, null);
        }

        Design design() {
            if (flag != null) return flag.design();
            return ends && depths.size() <= MASONRY_LENGTH && depths.stream().allMatch(depth -> depth <= MASONRY_DEPTH)
                ? Design.MASONRY : Design.STEEL;
        }

        boolean airBearing() {
            int first = Math.max(0, depths.size() - 2);
            return depths.subList(first, depths.size()).stream().anyMatch(depth -> depth > MAX_DEPTH);
        }
    }

    private record Footing(@Nullable BlockPos ground, @Nullable BlockPos log, @Nullable BlockPos obstruction) {}

    private record ParallelBridge(int spacing, Design deck, boolean[] present, boolean[] piers, int coverage) {}

    private BridgeWork() {}

    static TrackWork.@Nullable Issue ahead(ServerLevel level, ServerPlayer engineer, TrainVehicle car,
                                          RailNetwork.Position lead, double travel, double vehicleLength) {
        Vec3 tangent = lead.tangent().scale(Math.signum(travel));
        var direction = new BridgeAlignment(tangent);
        if (!lead.rail().levelStraight() || !direction.matches(tangent)) return null;
        var cursor = travel > 0 ? lead : new RailNetwork.Position(lead.rail(), lead.distance(), -lead.forward());
        var leadTrack = lead.trackCell();
        if (leadTrack != null) {
            var flag = FlyoverFlag.at(level, leadTrack, direction);
            if (flag != null) return buildFlyover(level, engineer, car, leadTrack, direction, flag);
        }
        if (lead.rail().cells().size() == 1 && hasWideBallast(level, lead.rail(), direction)) {
            return retrofit(level, engineer, car.workCargo(level), lead.rail(), direction);
        }
        double remaining = vehicleLength / 2 + Math.abs(travel) + 1;
        while (remaining > 0) {
            var rail = cursor.rail();
            boolean forward = cursor.forward() > 0;
            double toEnd = forward ? rail.path().length - cursor.distance() : cursor.distance();
            var tracks = new LinkedHashSet<BlockPos>();
            var current = cursor.trackCell();
            if (current != null) tracks.add(current);
            double lookAhead = cursor.distance() + cursor.forward() * Math.min(remaining, Math.max(0, toEnd));
            rail.crosses(cursor.distance(), lookAhead, cell -> {
                tracks.add(cell);
                return false;
            });
            boolean atEnd = toEnd <= remaining && rail.open(forward);
            if (atEnd) {
                var next = BlockPos.containing(rail.end(forward).add(tangent.scale(0.15)));
                // A lower railway can obstruct the ordinary bridge survey before it reaches the end of the upper rails.
                if (level.isLoaded(next) && openRailCell(level, next, level.getBlockState(next))
                    && BridgeFlag.find(level, next, direction) == null) {
                    var flag = FlyoverFlag.at(level, next, direction);
                    var flyover = FlyoverWork.survey(level, next, direction, flag, 1);
                    if (flyover != null) {
                        var approach = new AABB(lead.point(), Vec3.atCenterOf(next)).inflate(0.35, 0.5, 0.35);
                        if (!level.getEntitiesOfClass(BufferStop.Mounted.class, approach, buffer -> approach.contains(buffer.position())).isEmpty()) {
                            return null;
                        }
                        return FlyoverWork.build(level, engineer, flyover, car.workCargo(level), true);
                    }
                }
                tracks.add(next);
            }
            for (BlockPos track : tracks) {
                if (!level.isLoaded(track)) return null;
                var flyover = FlyoverFlag.at(level, track, direction);
                if (flyover != null) return buildFlyover(level, engineer, car, track, direction, flyover);
                var trackState = level.getBlockState(track);
                if (!railSpace(level, track, direction) && !trackState.is(BlockTags.LOGS)) return null;
                if (direction.diagonal() && RailNetwork.isRail(trackState)) orientExistingDeck(level, engineer, track.below(), direction);
                var crossing = survey(level, track.below(), direction, SECTION);
                if (crossing.obstruction() == null && crossing.depths().size() == SECTION && crossing.airBearing()
                    && steelDesign(car.workCargo(level)) == Design.TRUSS) {
                    var extended = survey(level, track.below(), direction, TRUSS_AIR_SPACING);
                    if (extended.obstruction() == null && extended.airBearing()) crossing = extended;
                }
                if (!crossing.depths().isEmpty() || crossing.obstruction() != null) {
                    return bridgeCrossing(level, engineer, car, lead, track, direction, crossing);
                }
            }
            if (!atEnd) return null;
            var connected = RailNetwork.next(level, rail, forward);
            if (connected == null || !connected.rail().levelStraight() || connected.tangent().dot(tangent) < 0.999) return null;
            if (hasWideBallast(level, connected.rail(), direction) && canReinforce(level, connected.rail())) {
                return retrofit(level, engineer, car.workCargo(level), connected.rail(), direction);
            }
            cursor = connected;
            remaining -= toEnd;
        }
        return null;
    }

    private static TrackWork.@Nullable Issue buildFlyover(ServerLevel level, ServerPlayer engineer, TrainVehicle car,
                                                          BlockPos track, BridgeAlignment along, BlockState flag) {
        var site = FlyoverWork.survey(level, track, along, flag, 1);
        return site == null ? null : FlyoverWork.build(level, engineer, site, car.workCargo(level), true);
    }

    private static TrackWork.@Nullable Issue bridgeCrossing(ServerLevel level, ServerPlayer engineer, TrainVehicle car,
                                                             RailNetwork.Position lead, BlockPos track, BridgeAlignment direction,
                                                             Crossing crossing) {
        if (crossing.flag() != null) track = crossing.flag().start(direction).above();
        var end = Vec3.atCenterOf(direction.row(track, Math.max(0, crossing.depths().size() - 1)));
        var work = new AABB(lead.point(), end).inflate(0.35, 0.5, 0.35);
        if (!level.getEntitiesOfClass(BufferStop.Mounted.class, work, buffer -> work.contains(buffer.position())).isEmpty()) {
            return null;
        }
        var approach = level.getBlockState(direction.row(track.below(), -1));
        var cargo = car.workCargo(level);
        Design design = crossing.flag() != null ? crossing.design()
            : approach.is(Trainmod.WIDE_STEEL_GIRDER.get()) || crossing.design() == Design.STEEL
            ? steelDesign(cargo) : Design.MASONRY;
        return build(level, engineer, cargo, track.below(), direction, crossing, design);
    }

    private static Design steelDesign(List<SimpleContainer> cargo) {
        return cargo.stream().anyMatch(bin -> bin.countItem(Trainmod.STEEL_GIRDER.asItem()) > 0) ? Design.TRUSS : Design.STEEL;
    }

    private static @Nullable ParallelBridge parallelBridge(ServerLevel level, BlockPos start, BridgeAlignment along,
                                                            Direction across, int length) {
        ParallelBridge best = null;
        for (int spacing = SHARED_DECK_SPACING; spacing <= PARALLEL_REACH; spacing++) {
            for (int side : new int[]{-spacing, spacing}) {
                var first = start.relative(across, side);
                var present = new boolean[length];
                var piers = new boolean[length];
                int coverage = 0, openRows = 0;
                Design family = null;
                for (int row = 0; row < length; row++) {
                    var deck = along.row(first, row);
                    var design = existingDeck(level, deck, along, across);
                    if (design == null) continue;
                    if (family != null && design != family) {
                        coverage = 0;
                        break;
                    }
                    family = design;
                    present[row] = true;
                    piers[row] = existingPier(level, deck, along);
                    coverage++;
                    if (!piers[row]) openRows++;
                }
                boolean prefer = best == null || (best.spacing() != SHARED_DECK_SPACING || spacing == SHARED_DECK_SPACING)
                    && coverage > best.coverage();
                if (family != null && coverage >= Math.min(4, length) && (family == Design.STEEL || openRows > 0 || length <= 4)
                    && prefer) {
                    best = new ParallelBridge(spacing, family, present, piers, coverage);
                }
            }
        }
        return best;
    }

    private static @Nullable Design existingDeck(ServerLevel level, BlockPos deck, BridgeAlignment along, Direction across) {
        var axis = along.axis();
        if (!level.isLoaded(deck)) return null;
        var rail = deck.above();
        if (!RailNetwork.isRail(level.getBlockState(rail)) || !railSpace(level, rail, along)) return null;
        var state = level.getBlockState(deck);
        if (state.is(Trainmod.WIDE_STEEL_GIRDER.get())) return wideDeck(state, along) ? Design.STEEL : null;
        if (state.getBlock() instanceof BridgeBlock bridge && bridge.aligned(state, axis)) {
            if (bridge.kind.steel()) return Design.STEEL;
            if (bridge.kind == BridgeBlock.Kind.STONE) return Design.MASONRY;
        }
        if (masonry(state) && level.isLoaded(deck.relative(across)) && level.isLoaded(deck.relative(across, -1))
            && level.getBlockState(deck.relative(across)).is(state.getBlock())
            && level.getBlockState(deck.relative(across, -1)).is(state.getBlock())) return Design.MASONRY;
        return null;
    }

    private static boolean existingPier(ServerLevel level, BlockPos deck, BridgeAlignment along) {
        var below = deck.below();
        if (!level.getBlockState(below).is(Trainmod.BALLAST.get()) && BridgeBlock.solidTop(level, below)) return true;
        return level.getBlockState(deck).getBlock() instanceof BridgeBlock bridge && bridge.pier(level, deck, along.girderAxis());
    }

    private static boolean[] pierRows(int length, int spacing, boolean reusePier, @Nullable ParallelBridge parallel) {
        int firstPier = reusePier ? -1 : 0;
        int last = length - 1;
        var bearings = parallel == null ? new boolean[length] : Arrays.copyOf(parallel.piers(), length);
        if (!reusePier && !bearings[0]) addPier(bearings, 0);
        if (!bearings[last]) addPier(bearings, last);
        if (parallel == null) {
            fillPierInterval(bearings, firstPier, last, spacing);
        } else {
            int previous = firstPier;
            for (int row = 0; row < length; row++) {
                if (!bearings[row]) continue;
                fillPierInterval(bearings, previous, row, spacing);
                previous = row;
            }
        }
        return bearings;
    }

    private static void fillPierInterval(boolean[] bearings, int from, int to, int spacing) {
        int bays = Math.ceilDiv(to - from, spacing);
        for (int bay = 1; bay < bays; bay++) addPier(bearings, from + Math.round((float) bay * (to - from) / bays));
    }

    private static void addPier(boolean[] bearings, int row) {
        bearings[row] = true;
        int other = row == bearings.length - 1 ? row - 1 : row + 1;
        if (other >= 0) bearings[other] = true;
    }

    private static boolean @Nullable [] masonryPiers(int[] openRows, int spacing, boolean reusePier, IntPredicate safe) {
        int length = openRows.length;
        for (int reach : new int[]{spacing, spacing + 4}) {
            var cost = new int[length];
            var previous = new int[length];
            Arrays.fill(cost, Integer.MAX_VALUE);
            Arrays.fill(previous, -1);
            for (int row = 0; row < length; row++) {
                if (!safe.test(row)) continue;
                if (reusePier ? row < reach && hasPassage(openRows, -1, row) : row <= 3) {
                    cost[row] = reusePier ? 1 : row * 16 + 1;
                }
                for (int from = Math.max(0, row - reach); from <= row - MASONRY_PASSAGE - 1; from++) {
                    if (cost[from] < Integer.MAX_VALUE && cost[from] + 1 < cost[row] && hasPassage(openRows, from, row)) {
                        cost[row] = cost[from] + 1;
                        previous[row] = from;
                    }
                }
            }
            int end = -1;
            int best = Integer.MAX_VALUE;
            for (int row = length - 1; row >= Math.max(0, length - 4); row--) {
                boolean complete = previous[row] >= 0 || reusePier && hasPassage(openRows, -1, row);
                if (!complete || cost[row] == Integer.MAX_VALUE) continue;
                int score = cost[row] + 16 * (length - 1 - row);
                if (score < best) {
                    end = row;
                    best = score;
                }
            }
            if (end < 0) continue;
            var bearings = new boolean[length];
            for (int row = end; row >= 0; row = previous[row]) bearings[row] = true;
            return bearings;
        }
        return null;
    }

    private static boolean hasPassage(int[] openRows, int nearPier, int farPier) {
        for (int row = nearPier + 1; row + MASONRY_PASSAGE <= farPier; row++) {
            if (openRows[row] >= MASONRY_PASSAGE) return true;
        }
        return false;
    }

    private static int[] masonryClearance(ServerLevel level, BlockPos start, BridgeAlignment along, int length,
                                          PierProtection protection, BridgeFlag.@Nullable Span flag) {
        var openRows = new int[length];
        int run = 0;
        for (int row = length - 1; row >= 0; row--) {
            var deck = along.row(start, row);
            boolean clear = true;
            for (int side = -ABUTMENT_HALF_WIDTH; side <= ABUTMENT_HALF_WIDTH && clear; side++) {
                for (int depth = 1; depth <= MASONRY_HEADROOM; depth++) {
                    var pos = deck.relative(along.across(), side).below(depth);
                    if (flag != null && (pos.equals(flag.marker()) || pos.above().equals(flag.marker()))) continue;
                    var old = level.getBlockState(pos);
                    if (fillSpace(old)) continue;
                    if (!excavatable(old) || protection.conflicts(pos)) {
                        clear = false;
                        break;
                    }
                }
            }
            run = clear ? run + 1 : 0;
            openRows[row] = run;
        }
        return openRows;
    }

    private static boolean excavatable(BlockState state) {
        return TrackWork.ballastSoil(state) || state.is(Trainmod.BALLAST.get());
    }

    private static boolean @Nullable [] relocatePiers(int length, int spacing, boolean reusePier, boolean flagged,
                                                       @Nullable ParallelBridge parallel, IntPredicate safe) {
        var requested = flagged ? new boolean[length] : pierRows(length, spacing, reusePier, parallel);
        if (flagged) {
            addPier(requested, 0);
            addPier(requested, length - 1);
        }
        var bearings = requested.clone();
        for (int row = 0; row < length; row++) {
            if (!requested[row] || safe.test(row)) continue;
            bearings[row] = false;
            if (flagged) continue;
            int replacement = -1;
            for (int distance = 1; distance <= 4 && replacement < 0; distance++) {
                for (int offset : new int[]{-distance, distance}) {
                    int candidate = row + offset;
                    if (candidate >= 0 && candidate < length && !requested[candidate]
                        && !bearings[candidate] && safe.test(candidate)) {
                        replacement = candidate;
                        break;
                    }
                }
            }
            if (replacement >= 0) bearings[replacement] = true;
        }
        int previous = reusePier ? -1 : -5;
        for (int row = 0; row < length; row++) {
            if (!bearings[row]) continue;
            int limit = previous < -1 ? 8 : spacing + 3;
            if (row - previous > limit) return null;
            previous = row;
        }
        if (flagged) {
            if (previous < length - 2 || !bearings[0] && !bearings[1]) return null;
        } else if (length - 1 - previous > 3) return null;
        return bearings;
    }

    private static final class PierProtection {
        private final ServerLevel level;
        private final int deckY;
        private final Map<BlockPos, List<Integer>> railHeights = new HashMap<>();

        PierProtection(ServerLevel level, int deckY) {
            this.level = level;
            this.deckY = deckY;
        }

        private List<Integer> surveyColumn(BlockPos column) {
            var heights = new ArrayList<Integer>();
            if (!level.isLoaded(column)) return heights;
            var probe = new BlockPos.MutableBlockPos();
            for (int y = Math.max(level.getMinY(), deckY - MAX_DEPTH - TrackWork.BORE_CUT_HEIGHT); y < deckY; y++) {
                if (RailNetwork.isRail(level.getBlockState(probe.set(column.getX(), y, column.getZ())))) heights.add(y);
            }
            return heights;
        }

        boolean conflicts(BlockPos pos) {
            return conflicts(pos, pos.getY() - TrackWork.BORE_CUT_HEIGHT + 1, pos.getY() + 1);
        }

        private boolean conflicts(BlockPos pos, int low, int high) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    var column = pos.offset(x, -pos.getY(), z);
                    for (int height : railHeights.computeIfAbsent(column, this::surveyColumn)) {
                        if (height >= low && height <= high) return true;
                    }
                }
            }
            return false;
        }

        boolean canSupport(BlockPos deck, Direction across, int halfWidth) {
            for (int side = -halfWidth; side <= halfWidth; side++) {
                var top = deck.relative(across, side).below();
                if (!level.isLoaded(top)) return false;
                var foot = footing(level, top, Map.of());
                int lowest = foot.ground() == null ? deckY - MAX_DEPTH : foot.ground().getY();
                if (conflicts(top, lowest - TrackWork.BORE_CUT_HEIGHT + 1, deckY - 1)) return false;
                if (side == 0 && foot.ground() == null && foot.obstruction() == null) {
                    int radius = islandRadius(halfWidth);
                    int floor = deckY - ISLAND_DEPTH - radius - TrackWork.BORE_CUT_HEIGHT;
                    for (int x = -radius; x <= radius; x++) {
                        for (int z = -radius; z <= radius; z++) {
                            if (x * x + z * z <= radius * radius
                                && conflicts(top.offset(x, 0, z), floor, deckY - ISLAND_DEPTH + 3)) return false;
                        }
                    }
                }
            }
            return true;
        }
    }

    private static boolean adjacentTrack(ServerLevel level, BlockPos center, Direction across, int side, BridgeAlignment along) {
        for (int spacing = SHARED_DECK_SPACING; spacing <= ABUTMENT_HALF_WIDTH * 2; spacing++) {
            var pos = center.relative(across, side < 0 ? -spacing : spacing).above();
            if (level.isLoaded(pos) && RailNetwork.isRail(level.getBlockState(pos)) && railSpace(level, pos, along)) return true;
        }
        return false;
    }

    static Crossing survey(ServerLevel level, BlockPos start, Direction direction) {
        return survey(level, start, new BridgeAlignment(direction), SECTION);
    }

    static Crossing survey(ServerLevel level, BlockPos start, BridgeAlignment direction, int section) {
        var flag = BridgeFlag.find(level, start.above(), direction);
        if (flag != null) return surveyFlag(level, flag, direction);
        var depths = new ArrayList<Integer>();
        var across = WideGirder.across(direction.axis());
        for (int along = 0; along <= section; along++) {
            BlockPos deck = direction.row(start, along);
            if (along != 0 && BridgeFlag.find(level, deck.above(), direction) != null) break;
            if (!level.isLoaded(deck) || !level.isLoaded(deck.relative(across, 2)) || !level.isLoaded(deck.relative(across, -2))) {
                // Leave the last surveyed cell for the next pass until there is a view of its approach.
                if (!depths.isEmpty()) depths.removeLast();
                return new Crossing(depths, false, null);
            }
            var rail = deck.above();
            if (CurvedTrackPlans.reserved(level, rail) || Turntable.occupiesTrackCell(level, rail)) {
                return new Crossing(depths, false, null);
            }
            boolean railLog = level.getBlockState(rail).is(BlockTags.LOGS);
            if (!railLog && !railSpace(level, rail, direction)) return new Crossing(depths, false, null);
            var surface = level.getBlockState(deck);
            boolean deckLog = surface.is(BlockTags.LOGS);
            if (!deckLog && !deckSpace(surface) && !TrackWork.temporaryRoadbed(level, deck)) {
                boolean bank = bank(level, deck);
                return new Crossing(depths, bank, railLog && bank ? clearing(rail) : null);
            }
            var footing = footing(level, deck.below(), Map.of(), true);
            if (footing.obstruction() != null) {
                if (along == section) break;
                return new Crossing(depths, false, footingIssue(level, footing, deck));
            }
            if (footing.ground() == null && (deckLog || railLog || footing.log() != null)) {
                return new Crossing(depths, false, footingIssue(level, footing, deck));
            }
            if (deckLog) return new Crossing(depths, false, clearing(deck));
            if (footing.log() != null) return new Crossing(depths, false, clearing(footing.log()));
            if (railLog) return new Crossing(depths, false, clearing(rail));
            int depth = footing.ground() == null ? MAX_DEPTH + 1 : deck.getY() - footing.ground().getY();
            if (depth - 1 <= ballastDepth(level) && ballastCanFill(level, deck, depth)
                && !RailNetwork.isRail(level.getBlockState(deck.below(Math.max(depth, 1))))) depth = 0;
            if (depth == 0) return new Crossing(depths, true, null);
            if (along == section) break;
            depths.add(depth);
        }
        return new Crossing(depths, false, null);
    }

    private static Crossing surveyFlag(ServerLevel level, BridgeFlag.Span flag, BridgeAlignment direction) {
        var axis = direction.axis();
        var across = WideGirder.across(axis);
        var start = flag.start(direction);
        var depths = new ArrayList<Integer>(BridgeFlag.SPAN);
        boolean built = true;
        for (int row = 0; row < BridgeFlag.SPAN; row++) {
            var deck = direction.row(start, row);
            var rail = deck.above();
            if (!level.isLoaded(deck) || !level.isLoaded(deck.relative(across, 2)) || !level.isLoaded(deck.relative(across, -2))) {
                return new Crossing(List.of(), false, issue("bridge_unloaded", deck), flag);
            }
            if (CurvedTrackPlans.reserved(level, rail) || Turntable.occupiesTrackCell(level, rail)) {
                return new Crossing(List.of(), false, obstructed(level, rail), flag);
            }
            built &= existingDeck(level, deck, direction, across) != null;
            if (row >= 2 && row < BridgeFlag.SPAN - 2) {
                int clearance = flag.clearanceBelow(deck, passageHeight(flag.design()));
                built &= fillSpace(level.getBlockState(deck.below(clearance)));
            }
            if (level.getBlockState(rail).is(BlockTags.LOGS)) {
                return new Crossing(List.of(), false, clearing(rail), flag);
            }
            if (!railSpace(level, rail, direction)) return new Crossing(List.of(), false, obstructed(level, rail), flag);
            depths.add(0);
        }
        return built && !flagFinishNeeded(level, start, direction, across)
            ? new Crossing(List.of(), false, null) : new Crossing(depths, false, null, flag);
    }

    private static boolean flagFinishNeeded(ServerLevel level, BlockPos start, BridgeAlignment direction, Direction across) {
        var end = direction.row(start, BridgeFlag.SPAN - 1);
        if (unretainedBank(level, start, direction.opposite(), across) || unretainedBank(level, end, direction, across)) return true;
        if (direction.diagonal()) {
            for (int row = -APPROACH_LENGTH; row < BridgeFlag.SPAN + APPROACH_LENGTH; row++) {
                var deck = direction.row(start, row);
                for (int side : new int[]{-1, 1}) {
                    if (narrowParapet(level, deck, across, side)) return true;
                    var outer = deck.relative(across, side * DIAGONAL_PARAPET_OFFSET).above();
                    var next = direction.row(outer, 1);
                    var join = outsideParapetCorner(outer, direction, side);
                    if (masonry(level.getBlockState(outer)) && masonry(level.getBlockState(next))
                        && level.isLoaded(join) && (fillSpace(level.getBlockState(join)) || gravelFill(level.getBlockState(join)))
                        && !BridgeFlag.protectsColumn(level, join) && !RailNetwork.isRail(level.getBlockState(join.above()))) return true;
                }
            }
        }
        var spills = new LinkedHashMap<BlockPos, BlockState>();
        var protection = new PierProtection(level, start.getY());
        planWingWalls(level, spills, start, direction.opposite(), across, protection);
        planWingWalls(level, spills, end, direction, across, protection);
        if (!spills.isEmpty()) return true;
        for (int row = 0; row < BridgeFlag.SPAN && spills.isEmpty(); row++) {
            var deck = direction.row(start, row);
            for (var side : new Direction[]{across, across.getOpposite()}) {
                clearSpilledBallast(level, spills, deck, side, true);
            }
        }
        return !spills.isEmpty();
    }

    private static boolean unretainedBank(ServerLevel level, BlockPos mouth, BridgeAlignment bankward, Direction across) {
        if (!bank(level, bankward.row(mouth, 1))) return false;
        for (int side : new int[]{-ABUTMENT_HALF_WIDTH, ABUTMENT_HALF_WIDTH}) {
            var shoulder = level.getBlockState(mouth.relative(across, side));
            if (!adjacentTrack(level, mouth, across, side, bankward)
                && (fillSpace(shoulder) || shoulder.is(Trainmod.BALLAST.get()))) return true;
        }
        return false;
    }

    private static int passageHeight(Design design) { return design == Design.STEEL ? 1 : MASONRY_HEADROOM; }

    private static boolean ballastCanFill(ServerLevel level, BlockPos deck, int depth) {
        for (int layer = 0; layer < depth; layer++) {
            if (level.getFluidState(deck.below(layer)).is(FluidTags.LAVA)) return false;
        }
        return true;
    }

    private static int ballastDepth(ServerLevel level) { return level.dimension() == Level.NETHER ? 0 : TrackWork.BALLAST_DEPTH; }

    private static Block masonryBlock(Level level) { return level.dimension() == Level.NETHER ? Blocks.NETHER_BRICKS : Blocks.STONE_BRICKS; }

    static boolean masonry(BlockState state) { return state.is(Blocks.STONE_BRICKS) || state.is(Blocks.NETHER_BRICKS); }

    private static boolean clearableCover(BlockState state) {
        return state.is(BlockTags.FIRE) || TrackWork.clearableVegetation(state);
    }

    private static boolean trackOpen(BlockState state) {
        return state.isAir() || clearableCover(state);
    }

    private static boolean fillSpace(BlockState state) {
        return trackOpen(state) || TrackWork.openFluid(state) || state.is(Trainmod.BRIDGE_FLAG.get());
    }

    private static boolean deckSpace(BlockState state) {
        return fillSpace(state) || state.is(Blocks.GRAVEL) || state.is(Trainmod.BALLAST.get());
    }

    private static boolean railSpace(ServerLevel level, BlockPos pos, BridgeAlignment along) {
        var state = level.getBlockState(pos);
        if (openRailCell(level, pos, state)) return true;
        if (!(state.getBlock() instanceof TrackBlock track) || track instanceof CargoStation.Track
            || TrackBlock.broken(state) || !track.kind.flexibleStraight() && track.kind != TrackGeometry.Kind.DIAGONAL) return false;
        var tangent = track.shape(state).routes().getFirst().tangent(0);
        return along.matches(tangent);
    }

    private static boolean openRailCell(ServerLevel level, BlockPos pos, BlockState state) {
        return fillSpace(state) || BoreLining.bulkhead(state) || exposedRise(level, pos, state, TRACK_CLEARANCE);
    }

    private static boolean exposedRise(ServerLevel level, BlockPos pos, BlockState state, int clearance) {
        if (!TrackWork.ballastSoil(state)) return false;
        for (int height = 1; height <= clearance; height++) {
            var above = level.getBlockState(pos.above(height));
            if (trackOpen(above)) return true;
            if (!TrackWork.ballastSoil(above)) return false;
        }
        return false;
    }

    private static boolean convertibleStraight(BlockState state) {
        return state.getBlock() instanceof TrackBlock track && !(track instanceof CargoStation.Track)
            && (track.kind.flexibleStraight() || track.kind == TrackGeometry.Kind.DIAGONAL)
            && track.kind != TrackGeometry.Kind.BRIDGE_STRAIGHT && !TrackBlock.broken(state);
    }

    private static boolean wideDeck(BlockState state, BridgeAlignment along) {
        if (!state.is(Trainmod.WIDE_STEEL_GIRDER.get()) || state.getValue(WideGirder.PART) != WideGirder.CENTER) return false;
        return state.getValue(WideGirder.DIAGONAL) ? along.diagonal() && state.getValue(BridgeBlock.AXIS) == along.girderAxis()
            : state.getValue(BridgeBlock.AXIS) == along.axis();
    }

    private static void orientExistingDeck(ServerLevel level, ServerPlayer engineer, BlockPos deck, BridgeAlignment along) {
        var old = level.getBlockState(deck);
        if (!wideDeck(old, along) || old.getValue(WideGirder.DIAGONAL)) return;
        var diagonal = WideGirder.section(along);
        var protection = new PierProtection(level, deck.getY());
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        for (int part = 0; part < WideGirder.parts(diagonal); part++) {
            var pos = WideGirder.cell(deck, diagonal, part);
            if (!TrackWork.canWorkAt(level, engineer, pos) || engineer.blockActionRestricted(level, pos, engineer.gameMode())
                || protection.conflicts(pos)
                || part != WideGirder.CENTER && RailNetwork.isRail(level.getBlockState(pos.above()))) return;
            var present = level.getBlockState(pos);
            if (!present.isAir() && (!present.is(Trainmod.WIDE_STEEL_GIRDER.get()) || present.getValue(WideGirder.DIAGONAL)
                || !WideGirder.center(pos, present).equals(deck) || !TrackWork.mayBreak(level, engineer, pos, present))) return;
            changes.put(pos, diagonal.setValue(WideGirder.PART, part));
        }
        TrackWork.apply(level, engineer, changes, old);
    }

    private static boolean hasWideBallast(ServerLevel level, RailNetwork.Rail rail, BridgeAlignment along) {
        return rail.cells().stream().anyMatch(cell -> convertibleStraight(level.getBlockState(cell))
            && wideDeck(level.getBlockState(cell.below()), along));
    }

    private static boolean canReinforce(ServerLevel level, RailNetwork.Rail rail) {
        return rail.broken().isEmpty() && (rail.cells().size() == 1
            || !TrafficControl.get(level).trackInUse(level, java.util.Set.of(rail.root())));
    }

    private static int reinforce(ServerLevel level, Map<BlockPos, BlockState> changes, RailNetwork.Rail rail,
                                 BridgeAlignment along) {
        int reinforced = 0;
        for (var cell : rail.cells()) {
            var old = level.getBlockState(cell);
            var deck = changes.getOrDefault(cell.below(), level.getBlockState(cell.below()));
            boolean bridge = convertibleStraight(old) && (wideDeck(deck, along)
                || changes.containsKey(cell.below()) && masonry(deck));
            var kind = bridge ? TrackGeometry.Kind.BRIDGE_STRAIGHT : TrackGeometry.Kind.STRAIGHT;
            var replacement = Trainmod.TRACK.get(kind).get().segment(old.getValue(TrackBlock.ROTATION),
                old.getValue(TrackBlock.HAND) == ChestType.LEFT, 0);
            if (bridge) reinforced++;
            else replacement = replacement.setValue(TrackBlock.CONDITION, old.getValue(TrackBlock.CONDITION));
            changes.put(cell, replacement);
        }
        return reinforced;
    }

    private static TrackWork.@Nullable Issue retrofit(ServerLevel level, ServerPlayer engineer, List<SimpleContainer> cargo,
                                                      RailNetwork.Rail rail, BridgeAlignment along) {
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        int rails = GUARD_RAILS * reinforce(level, changes, rail, along);
        var supplies = new WorkCargo();
        if (!engineer.hasInfiniteMaterials() && !supplies.supply(cargo, Trainmod.RAIL.get(), rails)) {
            return need(rails, Trainmod.RAIL.get());
        }
        for (var cell : changes.keySet()) {
            if (!TrackWork.mayBreak(level, engineer, cell, level.getBlockState(cell))) return issue("bore_protected", cell);
        }
        if (!TrackWork.apply(level, engineer, changes, level.getBlockState(rail.root().below()))) {
            return issue("bore_place_denied", rail.root());
        }
        if (rail.cells().size() > 1) new TrackUpgrade(Map.of(rail.root(), rail), Map.of()).rebind(level);
        supplies.commit();
        return null;
    }

    static TrackWork.@Nullable Issue build(ServerLevel level, ServerPlayer engineer, List<SimpleContainer> cargo,
                                          BlockPos start, Direction direction, Crossing crossing, Design design) {
        return build(level, engineer, cargo, start, new BridgeAlignment(direction), crossing, design);
    }

    static TrackWork.@Nullable Issue build(ServerLevel level, ServerPlayer engineer, List<SimpleContainer> cargo,
                                          BlockPos start, BridgeAlignment direction, Crossing crossing, Design design) {
        if (crossing.obstruction() != null) return crossing.obstruction();
        int length = crossing.depths().size();
        if (length == 0) return null;
        Direction across = direction.across();
        var flag = crossing.flag();
        boolean flagged = flag != null;
        if (flagged) {
            start = flag.start(direction);
            design = crossing.design();
        }
        var parallel = flagged ? null : parallelBridge(level, start, direction, across, length);
        if (parallel != null && parallel.spacing() == SHARED_DECK_SPACING) {
            if (parallel.deck() == Design.MASONRY) design = Design.MASONRY;
            else if (design == Design.MASONRY) design = steelDesign(cargo);
        }
        if (!crossing.ends() && parallel != null && parallel.present()[length - 1]) {
            // Leave the construction end on a matching pier when the crossing continues past this batch.
            for (int row = length - 1; row > 0; row--) {
                if (!parallel.piers()[row]) continue;
                length = row + 1;
                break;
            }
        }
        int surveyedLength = length;
        if (design == Design.MASONRY) length = Math.max(length, MASONRY_PASSAGE + 2);
        for (int row = surveyedLength; row < length; row++) {
            var rail = direction.row(start, row).above();
            if (!level.isLoaded(rail)) return issue("bridge_unloaded", rail);
            if (CurvedTrackPlans.reserved(level, rail) || Turntable.occupiesTrackCell(level, rail)
                || !railSpace(level, rail, direction)) return obstructed(level, rail);
        }
        Map<BlockPos, BlockState> changes = new LinkedHashMap<>();
        var islands = new ArrayList<BridgeIsland>();
        Block brick = masonryBlock(level);
        var deckState = design == Design.MASONRY ? brick.defaultBlockState()
            : WideGirder.section(direction);
        var previousDeck = direction.row(start, -1);
        boolean reusePier = level.getBlockState(previousDeck) == deckState && BridgeBlock.solidTop(level, previousDeck.below());
        var end = direction.row(start, length - 1);
        boolean nearBank = !reusePier && bank(level, previousDeck);
        boolean farBank = crossing.ends() || flagged && bank(level, direction.row(end, 1));
        int spacing = design == Design.TRUSS && crossing.airBearing() ? TRUSS_AIR_SPACING : design.pierSpacing;
        var protection = new PierProtection(level, start.getY());
        var spanStart = start;
        int lastRow = length - 1;
        var safeRows = new HashMap<Integer, Boolean>();
        IntPredicate permitted = row -> safeRows.computeIfAbsent(row, index -> {
            boolean abutment = index == 0 && nearBank || index == lastRow && farBank;
            return protection.canSupport(direction.row(spanStart, index), across, abutment ? ABUTMENT_HALF_WIDTH : 1);
        });
        int[] openRows = design == Design.MASONRY ? masonryClearance(level, start, direction, length, protection, flag) : null;
        var bearings = openRows != null ? masonryPiers(openRows, spacing, reusePier, permitted)
            : relocatePiers(length, spacing, reusePier, flagged, parallel, permitted);
        if (bearings == null) return issue(openRows == null ? "bridge_lower_track" : "bridge_passage", start);
        for (int along = 0; along < length; along++) {
            if (!bearings[along]) continue;
            boolean retaining = along == 0 && nearBank || along == length - 1 && farBank;
            var pier = direction.row(start, along);
            var issue = support(level, changes, pier, across, retaining ? ABUTMENT_HALF_WIDTH : 1, islands);
            if (issue != null) return issue;
        }
        planWingWalls(level, changes, start, direction.opposite(), across, protection);
        planWingWalls(level, changes, end, direction, across, protection);
        var flaggedCut = new java.util.HashSet<BlockPos>();
        if (nearBank) {
            var issue = retainApproach(level, changes, start, direction.opposite(), across, length, APPROACH_LENGTH, flagged, protection, flaggedCut);
            if (issue != null) return issue;
        }
        if (farBank) {
            int approachRows = Math.max(0, APPROACH_LENGTH - (length - surveyedLength));
            var issue = retainApproach(level, changes, end, direction, across, length, approachRows, flagged, protection, flaggedCut);
            if (issue != null) return issue;
        }
        int newRail = 0, girderSections = 0, trussSections = 0, openSpan = 0;
        int rotation = direction.rotation();
        boolean masonryDeck = design == Design.MASONRY;
        int deckParts = masonryDeck ? 2 * ABUTMENT_HALF_WIDTH + 1 : WideGirder.parts(deckState);
        for (int along = 0; along < length; along++) {
            BlockPos deck = direction.row(start, along);
            boolean newGirder = false;
            for (int part = 0; part < deckParts; part++) {
                int side = part - ABUTMENT_HALF_WIDTH;
                boolean center = masonryDeck ? side == 0 : part == WideGirder.CENTER;
                var cell = masonryDeck ? deck.relative(across, side) : WideGirder.cell(deck, deckState, part);
                if (!center && RailNetwork.isRail(level.getBlockState(cell.above()))) {
                    return obstructed(level, cell.above());
                }
                if (protection.conflicts(cell)) return issue("bridge_lower_track", cell);
                clearTrackSpace(level, cell, changes);
                if (design == Design.MASONRY) {
                    if (Math.abs(side) == ABUTMENT_HALF_WIDTH && !deckSpace(level.getBlockState(cell))
                        && BridgeBlock.solidTop(level, cell)) continue;
                    changes.put(cell, deckState);
                    if (!direction.diagonal() && Math.abs(side) == ABUTMENT_HALF_WIDTH
                        && trackOpen(changes.getOrDefault(cell.above(), level.getBlockState(cell.above())))
                        && !adjacentTrack(level, deck, across, side, direction)) {
                        changes.put(cell.above(), deckState);
                    }
                } else {
                    if (!center && masonry(level.getBlockState(cell))) continue;
                    var girder = deckState.setValue(WideGirder.PART, part);
                    changes.put(cell, girder);
                    newGirder |= level.getBlockState(cell) != girder;
                }
            }
            if (direction.diagonal()) {
                for (int side : new int[]{-1, 1}) {
                    if (masonryDeck || narrowParapet(level, deck, across, side)
                        || masonry(level.getBlockState(deck.relative(across, side * DIAGONAL_PARAPET_OFFSET).above()))) {
                        planDiagonalParapet(level, changes, deck, direction, across, side, masonryDeck, protection, flaggedCut);
                    }
                }
            }
            if (newGirder) girderSections++;
            if (bearings[along]) {
                openSpan = 0;
            } else if (design == Design.TRUSS) {
                int spanIndex = openSpan++;
                if (!underDeckFlag(flag, deck)) {
                    addTruss(level, changes, deck, direction, spanIndex, protection);
                    var upper = changes.get(deck.below());
                    if (upper != null && upper.is(Trainmod.UNDERDECK_TRUSS.get())
                        && !level.getBlockState(deck.below()).is(Trainmod.UNDERDECK_TRUSS.get())) trussSections++;
                }
            }
            if ((flagged || design == Design.MASONRY) && !bearings[along]) {
                int clearance = passageHeight(design);
                if (flagged) clearance = flag.clearanceBelow(deck, clearance);
                for (int part = 0; part < deckParts; part++) {
                    var surface = masonryDeck ? deck.relative(across, part - ABUTMENT_HALF_WIDTH) : WideGirder.cell(deck, deckState, part);
                    for (int depth = 1; depth <= clearance; depth++) {
                        var cell = surface.below(depth);
                        var old = level.getBlockState(cell);
                        if (flagged && (cell.equals(flag.marker()) || cell.above().equals(flag.marker()))) continue;
                        if (protection.conflicts(cell)) continue;
                        if (excavatable(old) || old.is(Trainmod.BRIDGE_FLAG.get())) {
                            changes.putIfAbsent(cell, Blocks.AIR.defaultBlockState());
                            flaggedCut.add(cell);
                        } else if (flagged && !fillSpace(old)) {
                            return obstructed(level, cell);
                        }
                    }
                }
            }
            if (openRailCell(level, deck.above(), level.getBlockState(deck.above()))) {
                changes.put(deck.above(), Trainmod.TRACK.get(TrackGeometry.Kind.BRIDGE_STRAIGHT).get().segment(rotation, true, 0));
                newRail++;
            }
            if (flagged) {
                for (var side : new Direction[]{across, across.getOpposite()}) {
                    var issue = clearSpilledBallast(level, changes, deck, side, true);
                    if (issue != null) return issue;
                }
            }
        }
        if (direction.diagonal()) joinDiagonalParapets(level, changes, start, length, direction, across, protection);
        for (var island : islands) island.decorate(level, changes);
        BlockPos movedFlag = null;
        if (flagged && changes.containsKey(flag.marker())) {
            var marker = flag.marker();
            var raised = marker.above();
            var target = changes.getOrDefault(raised, level.getBlockState(raised));
            if (marker.getY() == start.getY() && trackOpen(target) && level.mayInteract(engineer, raised)
                && !engineer.blockActionRestricted(level, raised, engineer.gameMode())) {
                changes.put(raised, level.getBlockState(marker));
                movedFlag = marker;
            }
        }
        changes.entrySet().removeIf(entry -> level.isLoaded(entry.getKey()) && level.getBlockState(entry.getKey()) == entry.getValue());
        var splitRail = new LinkedHashMap<BlockPos, RailNetwork.Rail>();
        int reinforced = 0;
        for (int along = 0; along < length; along++) {
            var track = direction.row(start, along).above();
            if (changes.containsKey(track) || !convertibleStraight(level.getBlockState(track))) continue;
            var rail = RailNetwork.railAt(level, track);
            if (rail == null || !canReinforce(level, rail)) continue;
            reinforced += reinforce(level, changes, rail, direction);
            if (rail.cells().size() > 1) splitRail.put(rail.root(), rail);
        }
        for (var pos : List.copyOf(changes.keySet())) {
            if (!level.isLoaded(pos)) return issue("bridge_unloaded", pos);
            if (level.getBlockState(pos).is(BlockTags.LOGS)) {
                var footing = footing(level, pos.below(), changes);
                if (footing.ground() != null) return clearing(pos);
                return footingIssue(level, footing, pos);
            }
            TrackWork.clearVegetation(level, pos, changes);
        }
        var supplies = new WorkCargo();
        var looseEarth = new LinkedHashMap<BlockPos, List<ItemStack>>();
        boolean survival = !engineer.hasInfiniteMaterials();
        if (survival) {
            int rails = newRail * BRIDGE_RAILS + reinforced * GUARD_RAILS;
            int stone = Math.toIntExact(changes.values().stream().filter(state -> state.is(Blocks.STONE)).count());
            int bricks = Math.toIntExact(changes.values().stream().filter(state -> state.is(brick)).count());
            int dirt = Math.toIntExact(changes.values().stream().filter(BridgeWork::islandSoil).count());
            if (!supplies.supply(cargo, Items.DIRT, dirt)) return need(dirt, Items.DIRT);
            if (!supplies.supply(cargo, Items.STONE, stone)) return need(stone, Items.STONE);
            if (!supplies.supply(cargo, brick, bricks)) return need(bricks, brick);
            if (!supplies.supply(cargo, Trainmod.WIDE_STEEL_GIRDER.get(), girderSections)) {
                return need(girderSections, Trainmod.WIDE_STEEL_GIRDER.get());
            }
            if (!supplies.supply(cargo, Trainmod.STEEL_GIRDER.get(), trussSections)) return need(trussSections, Trainmod.STEEL_GIRDER.get());
            if (!supplies.supply(cargo, Trainmod.RAIL.get(), rails)) return need(rails, Trainmod.RAIL.get());
            if (!supplies.supply(cargo, Trainmod.TIE_BUNDLE.get(), newRail)) return need(newRail, Trainmod.TIE_BUNDLE.get());
        }
        for (var entry : changes.entrySet()) {
            var pos = entry.getKey();
            if (!level.isInWorldBounds(pos) || !level.isLoaded(pos)) return issue("bridge_unloaded", pos);
            var old = level.getBlockState(pos);
            if (old == entry.getValue()) continue;
            if (pos.getY() < start.getY() && !entry.getValue().isAir() && protection.conflicts(pos)) {
                return issue("bridge_lower_track", pos);
            }
            if (!level.mayInteract(engineer, pos) || engineer.blockActionRestricted(level, pos, engineer.gameMode())) {
                return issue("bore_protected", pos);
            }
            if (clearableCover(old)) {
                if (!TrackWork.mayBreak(level, engineer, pos, old)) return issue("bore_protected", pos);
                continue;
            }
            if (old.is(Trainmod.BRIDGE_FLAG.get())) {
                if (!TrackWork.mayBreak(level, engineer, pos, old)) return issue("bore_protected", pos);
                if (!pos.equals(movedFlag)) {
                    var flagItem = supplies.insert(cargo, new ItemStack(Trainmod.BRIDGE_FLAG.asItem()));
                    if (!flagItem.isEmpty()) looseEarth.computeIfAbsent(pos.above(), ignored -> new ArrayList<>()).add(flagItem);
                }
                continue;
            }
            if (fillSpace(old)) continue;
            boolean ballast = gravelFill(old);
            int height = pos.getY() - start.getY();
            boolean earthwork = flaggedCut.contains(pos) || flagged && ballast && entry.getValue().isAir()
                || height == 0 && TrackWork.ballastSoil(old)
                || height > 0 && exposedRise(level, pos, old, TRACK_CLEARANCE - height + 1);
            boolean reusedRail = old.getBlock() instanceof TrackBlock && entry.getValue().getBlock() instanceof TrackBlock;
            if ((!ballast && !earthwork && !reusedRail && !BoreLining.bulkhead(old))
                || !TrackWork.mayBreak(level, engineer, pos, old)) {
                return obstructed(level, pos);
            }
            if (survival && !reusedRail) {
                for (var drop : Block.getDrops(old, level, pos, null, engineer, engineer.getMainHandItem())) {
                    var excess = supplies.insert(cargo, drop);
                    if (excess.isEmpty()) continue;
                    if (!earthwork) return new TrackWork.Issue("bore_full", pos.toShortString(), excess.getHoverName());
                    looseEarth.computeIfAbsent(pos, ignored -> new ArrayList<>()).add(excess);
                }
            }
        }
        var workArea = new AABB(Vec3.atLowerCornerOf(start.below(MAX_DEPTH)), Vec3.atLowerCornerOf(end.above(2)))
            .inflate(MAX_ISLAND_RADIUS, 0, MAX_ISLAND_RADIUS);
        var workers = level.getEntitiesOfClass(TreecuttersWorker.class, workArea, worker -> worker.isAlive() && !worker.isPassenger());
        if (!workers.isEmpty()) {
            for (var entry : changes.entrySet()) {
                var box = new AABB(entry.getKey());
                if (!entry.getValue().isAir() && !entry.getValue().liquid()
                    && workers.stream().anyMatch(worker -> worker.getBoundingBox().intersects(box))) {
                    return issue("construction_treecutters_in_way", entry.getKey());
                }
            }
        }
        if (!TrackWork.apply(level, engineer, changes, level.getBlockState(start.below()))) return issue("bore_place_denied", start);
        changes.forEach((pos, state) -> {
            if (state.is(Blocks.WATER)) {
                var water = net.minecraft.world.level.material.Fluids.WATER;
                level.scheduleTick(pos, water, water.getTickDelay(level));
            }
        });
        if (!splitRail.isEmpty()) new TrackUpgrade(splitRail, Map.of()).rebind(level);
        supplies.commit();
        looseEarth.forEach((pos, drops) -> drops.forEach(drop -> Block.popResource(level, pos, drop)));
        var sound = deckState.getSounds(level, start, engineer).placeSound().orElse(null);
        if (sound != null) level.playSound(null, start, sound, net.minecraft.sounds.SoundSource.BLOCKS, 1, 0.8f);
        return null;
    }

    private static boolean bank(ServerLevel level, BlockPos deck) {
        if (!level.isLoaded(deck)) return false;
        var state = level.getBlockState(deck);
        if (BridgeBlock.supportsRail(state)) return false;
        for (int delta = 0; delta <= ballastDepth(level) + 1; delta++) {
            var pos = deck.below(delta);
            var ground = level.getBlockState(pos);
            if (clearableCover(ground) || ground.is(BlockTags.LOGS) || ground.is(Trainmod.BALLAST.get())
                || delta == 0 && (ground.is(Blocks.GRAVEL) || TrackWork.temporaryRoadbed(level, pos))) continue;
            if (BridgeBlock.solidTop(level, pos)) return true;
        }
        return false;
    }

    private static boolean underDeckFlag(BridgeFlag.@Nullable Span flag, BlockPos deck) {
        return flag != null && deck.equals(flag.center().below())
            && flag.marker().getY() < deck.getY() && flag.marker().getY() >= deck.getY() - MASONRY_HEADROOM;
    }

    private static TrackWork.@Nullable Issue support(ServerLevel level, Map<BlockPos, BlockState> changes,
                                                     BlockPos deck, Direction across, int halfWidth, List<BridgeIsland> islands) {
        var middle = footing(level, deck.below(), changes);
        if (middle.ground() == null && middle.log() == null && middle.obstruction() == null) {
            var issue = island(level, changes, deck.below(ISLAND_DEPTH), across, halfWidth, islands);
            if (issue != null) return issue;
        }
        for (int side = -halfWidth; side <= halfWidth; side++) {
            var shoulder = deck.relative(across, side);
            if (Math.abs(side) == ABUTMENT_HALF_WIDTH && BridgeBlock.supportsRail(level.getBlockState(shoulder))) continue;
            var issue = column(level, changes, shoulder.below());
            if (issue != null) return issue;
        }
        return null;
    }

    private static TrackWork.@Nullable Issue island(ServerLevel level, Map<BlockPos, BlockState> changes,
                                                     BlockPos surface, Direction across, int halfWidth, List<BridgeIsland> islands) {
        int radius = islandRadius(halfWidth);
        int verticalRadius = radius / 2 + 1;
        int centerDepth = verticalRadius - 1;
        int height = Math.min(centerDepth + verticalRadius + 1, surface.getY() - level.getMinY() + 1);
        if (height < 1) return issue("bridge_no_footing", surface);
        boolean green = halfWidth > 0 && level.dimension() != Level.NETHER;
        var grass = new ArrayList<BlockPos>();
        for (int depth = 0; depth < height; depth++) {
            int radiusSquared = islandSlice(radius, verticalRadius, depth - centerDepth);
            int upperSlice = islandSlice(radius, verticalRadius, depth - 1 - centerDepth);
            int width = (int) Math.sqrt(radiusSquared);
            for (int x = -width; x <= width; x++) {
                for (int z = -width; z <= width; z++) {
                    int distance = x * x + z * z;
                    if (distance > radiusSquared) continue;
                    var cell = surface.offset(x, -depth, z);
                    if (!level.isLoaded(cell)) return issue("bridge_unloaded", cell);
                    if (fillSpace(level.getBlockState(cell))) {
                        boolean top = depth == 0 || distance > upperSlice;
                        var material = top ? (green ? Blocks.GRASS_BLOCK : Blocks.DIRT) : Blocks.STONE;
                        if (changes.putIfAbsent(cell, material.defaultBlockState()) == null && top && green) grass.add(cell);
                    }
                }
            }
        }
        if (green) islands.add(new BridgeIsland(surface, across, radius, halfWidth, grass));
        return null;
    }

    private static int islandSlice(int radius, int verticalRadius, int offset) {
        int verticalSquared = verticalRadius * verticalRadius;
        return radius * radius * (verticalSquared - offset * offset) / verticalSquared;
    }

    private static int islandRadius(int halfWidth) { return halfWidth == 0 ? 1 : 3 * halfWidth + 2; }

    private static boolean gravelFill(BlockState state) {
        return state.is(Trainmod.BALLAST.get()) || state.is(Blocks.GRAVEL);
    }

    private static void planWingWalls(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos mouth,
                                      BridgeAlignment bankward, Direction across, PierProtection protection) {
        var bank = bankward.row(mouth, 1);
        var bricks = masonryBlock(level).defaultBlockState();
        for (var side : new Direction[]{across, across.getOpposite()}) {
            if (adjacentTrack(level, mouth, side, 1, bankward)) continue;
            for (int offset = ABUTMENT_HALF_WIDTH + 1; ; offset++) {
                var shoulder = bank.relative(side, offset);
                var wall = mouth.relative(side, offset);
                if (!level.isInWorldBounds(wall) || !level.isLoaded(wall) || !level.isLoaded(shoulder)
                    || RailNetwork.isRail(level.getBlockState(wall.above()))
                    || RailNetwork.isRail(level.getBlockState(shoulder.above()))) break;
                var top = gravelTop(level, shoulder);
                if (top == null) break;
                // A loose block outside the abutment is spill unless it joins the gravel bank.
                if (!gravelFill(level.getBlockState(top.below()))
                    && !gravelFill(level.getBlockState(top.relative(side.getOpposite())))) break;
                if (!planWingColumn(level, changes, wall.atY(top.getY()), bricks, protection)) break;
            }
        }
    }

    private static @Nullable BlockPos gravelTop(ServerLevel level, BlockPos shoulder) {
        var probe = shoulder.mutable();
        for (int depth = 0; depth < MAX_DEPTH && shoulder.getY() - depth >= level.getMinY(); depth++) {
            probe.setY(shoulder.getY() - depth);
            var state = level.getBlockState(probe);
            if (gravelFill(state)) return probe.immutable();
            if (!state.isAir() && !clearableCover(state)) break;
        }
        return null;
    }

    private static boolean planWingColumn(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos top,
                                          BlockState bricks, PierProtection protection) {
        var probe = top.mutable();
        for (int depth = 0; depth < MAX_DEPTH && top.getY() - depth >= level.getMinY(); depth++) {
            probe.setY(top.getY() - depth);
            var state = changes.getOrDefault(probe, level.getBlockState(probe));
            if (state.is(Culvert.STREAM_BEDS) || state.is(Culvert.STREAM_FALLS) || RailNetwork.isRail(state)) return false;
            if (state != bricks && !gravelFill(state) && !fillSpace(state)) {
                if (!BridgeBlock.solidTop(level, probe)) return false;
                for (int y = probe.getY() + 1; y <= top.getY(); y++) {
                    var pos = top.atY(y);
                    if (level.getBlockState(pos) != bricks) changes.put(pos, bricks);
                }
                return true;
            }
            if (state != bricks && protection.conflicts(probe)) return false;
        }
        return false;
    }

    private static boolean narrowParapet(ServerLevel level, BlockPos deck, Direction across, int side) {
        var inner = deck.relative(across, side * ABUTMENT_HALF_WIDTH);
        return masonry(level.getBlockState(inner)) && masonry(level.getBlockState(inner.above()));
    }

    private static void planDiagonalParapet(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos deck,
                                              BridgeAlignment along, Direction across, int side, boolean deckShoulder,
                                              PierProtection protection, java.util.Set<BlockPos> reclaimed) {
        var inner = deck.relative(across, side * ABUTMENT_HALF_WIDTH).above();
        var outer = deck.relative(across, side * DIAGONAL_PARAPET_OFFSET);
        var bricks = masonryBlock(level).defaultBlockState();
        if (narrowParapet(level, deck, across, side)) {
            changes.put(inner, Blocks.AIR.defaultBlockState());
            reclaimed.add(inner);
        }
        if (!level.isLoaded(outer) || adjacentTrack(level, deck, across, side, along)
            || BridgeFlag.protectsColumn(level, outer.above()) || protection.conflicts(outer)) return;
        var top = changes.getOrDefault(outer.above(), level.getBlockState(outer.above()));
        if (!trackOpen(top) && top != bricks) return;
        if (deckShoulder) {
            var old = level.getBlockState(outer);
            if (fillSpace(old) || gravelFill(old)) changes.put(outer, bricks);
            else if (!BridgeBlock.solidTop(level, outer)) return;
        } else if (!planWingColumn(level, changes, outer, bricks, protection)) {
            return;
        }
        changes.put(outer.above(), bricks);
    }

    private static BlockPos outsideParapetCorner(BlockPos from, BridgeAlignment along, int side) {
        // Choose the common face neighbor on the ballast side of a diagonal pair.
        return along.dx() == side ? from.offset(along.dx(), 0, 0) : from.offset(0, 0, along.dz());
    }

    private static void joinDiagonalParapets(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos start,
                                                int length, BridgeAlignment along, Direction across, PierProtection protection) {
        var bricks = masonryBlock(level).defaultBlockState();
        for (int side : new int[]{-1, 1}) {
            var first = start.relative(across, side * DIAGONAL_PARAPET_OFFSET);
            for (int row = -APPROACH_LENGTH; row < length + APPROACH_LENGTH - 1; row++) {
                var from = along.row(first, row).above();
                var to = along.row(from, 1);
                if (changes.get(from) != bricks || changes.get(to) != bricks) continue;
                var join = outsideParapetCorner(from, along, side);
                if (!level.isLoaded(join) || BridgeFlag.protectsColumn(level, join)) continue;
                for (int depth = 0; depth <= MAX_DEPTH && level.isInsideBuildHeight(join.below(depth)); depth++) {
                    var pos = join.below(depth);
                    if (!masonry(changes.getOrDefault(from.below(depth), level.getBlockState(from.below(depth))))
                        || !masonry(changes.getOrDefault(to.below(depth), level.getBlockState(to.below(depth))))) break;
                    var old = changes.getOrDefault(pos, level.getBlockState(pos));
                    if (masonry(old)) continue;
                    if ((!fillSpace(old) && !gravelFill(old)) || protection.conflicts(pos)
                        || RailNetwork.isRail(level.getBlockState(pos.above()))) break;
                    changes.put(pos, bricks);
                }
            }
        }
    }

    private static TrackWork.@Nullable Issue retainApproach(ServerLevel level, Map<BlockPos, BlockState> changes,
                                                            BlockPos mouth, BridgeAlignment bankward, Direction across, int spanLength,
                                                            int approachRows, boolean flagged, PierProtection protection,
                                                            java.util.Set<BlockPos> reclaimed) {
        var bricks = masonryBlock(level).defaultBlockState();
        for (int side : new int[]{-ABUTMENT_HALF_WIDTH, ABUTMENT_HALF_WIDTH}) {
            var shoulder = mouth.relative(across, side);
            var state = level.getBlockState(shoulder);
            if ((!flagged || !adjacentTrack(level, mouth, across, side, bankward))
                && (fillSpace(state) || state.is(Trainmod.BALLAST.get()))) changes.put(shoulder, bricks);
        }
        int row = 1;
        for (; row <= approachRows; row++) {
            var approach = bankward.row(mouth, row);
            if (!level.isLoaded(approach)) return issue("bridge_unloaded", approach);
            if (!railSpace(level, approach.above(), bankward)
                || flagged && BridgeFlag.find(level, approach.above(), bankward) != null) break;
            for (int side = -ABUTMENT_HALF_WIDTH; side <= ABUTMENT_HALF_WIDTH; side++) {
                if (flagged && (Math.abs(side) != ABUTMENT_HALF_WIDTH
                    || adjacentTrack(level, approach, across, side, bankward))) continue;
                var top = approach.relative(across, side);
                if (!level.isLoaded(top)) return issue("bridge_unloaded", top);
                if (BridgeFlag.protectsColumn(level, top.above()) && !level.getBlockState(top).is(Trainmod.BRIDGE_FLAG.get())) continue;
                if (side != 0 && RailNetwork.isRail(level.getBlockState(top.above()))) {
                    return obstructed(level, top.above());
                }
                clearTrackSpace(level, top, changes);
                var state = level.getBlockState(top);
                if (!fillSpace(state) && !state.is(Trainmod.BALLAST.get()) && !state.is(BlockTags.LOGS)) continue;
                if (protection.conflicts(top)) continue;
                if (protection.canSupport(top.above(), across, 0)) {
                    var issue = column(level, changes, top);
                    if (issue != null) return issue;
                }
                changes.put(top, bricks);
                if (!bankward.diagonal() && Math.abs(side) == ABUTMENT_HALF_WIDTH
                    && trackOpen(changes.getOrDefault(top.above(), level.getBlockState(top.above())))
                    && !adjacentTrack(level, approach, across, side, bankward)) {
                    changes.put(top.above(), bricks);
                }
            }
            if (bankward.diagonal()) {
                for (int side : new int[]{-1, 1}) {
                    planDiagonalParapet(level, changes, approach, bankward, across, side, false, protection, reclaimed);
                }
            }
        }
        int first = flagged ? 1 : -Math.min(APPROACH_LENGTH, spanLength - 1);
        for (int reach = first; reach < row; reach++) {
            var section = bankward.row(mouth, reach);
            for (var side : new Direction[]{across, across.getOpposite()}) {
                var issue = clearSpilledBallast(level, changes, section, side, reach <= 0, reach == 1 ? mouth : null);
                if (issue != null) return issue;
            }
        }
        return null;
    }

    private static TrackWork.@Nullable Issue clearSpilledBallast(ServerLevel level, Map<BlockPos, BlockState> changes,
                                                                BlockPos section, Direction side, boolean bridgeSide) {
        return clearSpilledBallast(level, changes, section, side, bridgeSide, null);
    }

    private static TrackWork.@Nullable Issue clearSpilledBallast(ServerLevel level, Map<BlockPos, BlockState> changes,
                                                                BlockPos section, Direction side, boolean bridgeSide,
                                                                @Nullable BlockPos wingFace) {
        if (!level.isLoaded(section.relative(side, 2 * BALLAST_REACH))) {
            return issue("bridge_unloaded", section.relative(side, 2 * BALLAST_REACH));
        }
        int limit = BALLAST_REACH;
        for (int offset = 1; offset <= 2 * limit; offset++) {
            if (RailNetwork.isRail(level.getBlockState(section.relative(side, offset).above()))) {
                // Keep the neighboring track's half of a shared roadbed.
                limit = Math.min(limit, (offset - 1) / 2);
                break;
            }
        }
        for (int offset = bridgeSide ? 0 : ABUTMENT_HALF_WIDTH + 1; offset <= limit; offset++) {
            for (int depth = 0; depth <= BALLAST_REACH; depth++) {
                var pos = section.relative(side, offset).below(depth);
                if (wingFace != null) {
                    var wall = wingFace.relative(side, offset).below(depth);
                    if (masonry(changes.getOrDefault(wall, level.getBlockState(wall)))) continue;
                }
                if (level.getBlockState(pos).is(Trainmod.BALLAST.get())
                    && !(level.getBlockState(pos.above()).getBlock() instanceof BridgeFlag)) {
                    changes.putIfAbsent(pos, Blocks.AIR.defaultBlockState());
                }
            }
        }
        return null;
    }

    private static TrackWork.@Nullable Issue column(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos top) {
        if (!level.isLoaded(top)) return issue("bridge_unloaded", top);
        var footing = footing(level, top, changes);
        if (footing.log() != null) return footing.ground() == null ? footingIssue(level, footing, top) : clearing(footing.log());
        if (footing.obstruction() != null) return footingIssue(level, footing, top);
        var ground = footing.ground();
        if (ground == null) {
            ground = top.below(ISLAND_DEPTH - 1);
            var issue = island(level, changes, ground, Direction.EAST, 0, List.of());
            if (issue != null) return issue;
        }
        var bricks = masonryBlock(level).defaultBlockState();
        for (int rise = 1; rise <= top.getY() - ground.getY(); rise++) {
            changes.put(ground.above(rise), bricks);
        }
        return null;
    }

    private static Footing footing(ServerLevel level, BlockPos top, Map<BlockPos, BlockState> changes) {
        return footing(level, top, changes, false);
    }

    private static Footing footing(ServerLevel level, BlockPos top, Map<BlockPos, BlockState> changes, boolean surveying) {
        BlockPos log = null;
        for (int depth = 0; depth < MAX_DEPTH; depth++) {
            BlockPos pos = top.below(depth);
            if (!level.isInWorldBounds(pos)) break;
            var state = level.getBlockState(pos);
            if (state.is(BlockTags.LOGS)) {
                if (log == null) log = pos;
                continue;
            }
            if (surveying && RailNetwork.isRail(state)) return new Footing(pos, log, null);
            if (plannedStone(changes.get(pos))) return new Footing(pos, log, null);
            if (fillSpace(state) || state.is(Trainmod.BALLAST.get())) continue;
            if (BridgeBlock.solidTop(level, pos)) return new Footing(pos, log, null);
            return new Footing(null, null, pos);
        }
        return new Footing(null, log, null);
    }

    private static boolean plannedStone(@Nullable BlockState state) {
        return state != null && (state.is(Blocks.STONE) || masonry(state) || islandSoil(state));
    }

    private static boolean islandSoil(BlockState state) { return state.is(Blocks.DIRT) || state.is(Blocks.GRASS_BLOCK); }

    private static TrackWork.Issue footingIssue(ServerLevel level, Footing footing, BlockPos top) {
        return footing.obstruction() == null ? issue("bridge_no_footing", top) : obstructed(level, footing.obstruction());
    }

    private static TrackWork.Issue clearing(BlockPos pos) {
        return issue("construction_clear_log", pos);
    }

    private static void clearTrackSpace(ServerLevel level, BlockPos deck, Map<BlockPos, BlockState> changes) {
        for (int height = 1; height <= TRACK_CLEARANCE; height++) {
            var pos = deck.above(height);
            var state = level.getBlockState(pos);
            if (state.is(BlockTags.FIRE) || exposedRise(level, pos, state, TRACK_CLEARANCE - height + 1)) {
                changes.putIfAbsent(pos, Blocks.AIR.defaultBlockState());
            } else {
                TrackWork.clearVegetation(level, pos, changes);
            }
        }
    }

    private static void addTruss(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos deck, BridgeAlignment along,
                                 int spanIndex, PierProtection protection) {
        var girder = WideGirder.section(along);
        var base = Trainmod.UNDERDECK_TRUSS.get().defaultBlockState().setValue(BridgeBlock.AXIS, along.girderAxis())
            .setValue(UnderdeckTruss.ANGLED, along.diagonal());
        if (along.diagonal()) {
            for (int part = 0; part < WideGirder.parts(girder); part++) {
                var cell = WideGirder.cell(deck, girder, part);
                // The diagonal model spans the entire section, including the cells that carry its collisions.
                if (protection.conflicts(cell.below()) || protection.conflicts(cell.below(2))) return;
            }
        }
        boolean rising = (spanIndex / 2) % 2 == 0;
        boolean hasUpperDiagonal = rising == (spanIndex % 2 == 1);
        // The X-axis block model runs toward west, and the Z-axis model runs toward south.
        boolean modelForward = along.dz() > 0 || !along.diagonal() && along.dx() < 0;
        int diagonal = rising == modelForward ? UnderdeckTruss.RISING : UnderdeckTruss.FALLING;
        for (int part = 0; part < WideGirder.parts(girder); part++) for (boolean upper : new boolean[]{true, false}) {
            var cell = WideGirder.cell(deck, girder, part);
            if (part != WideGirder.CENTER && masonry(level.getBlockState(cell))) continue;
            var pos = cell.below(upper ? 1 : 2);
            if (masonry(level.getBlockState(pos)) || protection.conflicts(pos)) continue;
            boolean beamPart = along.diagonal() || part != WideGirder.CENTER;
            int beam = beamPart && upper == hasUpperDiagonal ? diagonal : UnderdeckTruss.NO_DIAGONAL;
            changes.put(pos, base.setValue(WideGirder.PART, part).setValue(UnderdeckTruss.UPPER, upper)
                .setValue(UnderdeckTruss.DIAGONAL, beam)
                .setValue(BlockStateProperties.WATERLOGGED, level.getFluidState(pos).is(FluidTags.WATER)));
        }
    }

    static TrackWork.Issue obstructed(ServerLevel level, BlockPos pos) {
        return TrackWork.at("bridge_obstruction", pos, level.getBlockState(pos).getBlock().getName());
    }

    private static TrackWork.Issue need(int count, ItemLike item) {
        return new TrackWork.Issue("bridge_supplies", count, new ItemStack(item).getHoverName());
    }

    private static TrackWork.Issue issue(String key, BlockPos pos) {
        return TrackWork.at(key, pos);
    }
}
