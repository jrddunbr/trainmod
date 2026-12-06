package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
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
    private static final int MAX_DEPTH = 75;
    private static final int ISLAND_DEPTH = 8;
    private static final int MASONRY_LENGTH = 18;
    private static final int MASONRY_DEPTH = 10;
    private static final int ABUTMENT_HALF_WIDTH = 2;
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
    }

    record Crossing(List<Integer> depths, boolean ends, TrackWork.@Nullable Issue obstruction) {
        Design design() {
            return ends && depths.size() <= MASONRY_LENGTH && depths.stream().allMatch(depth -> depth <= MASONRY_DEPTH)
                ? Design.MASONRY : Design.STEEL;
        }
    }

    private record Footing(@Nullable BlockPos ground, @Nullable BlockPos log, @Nullable BlockPos obstruction) {}

    private record ParallelBridge(int spacing, Design deck, boolean[] present, boolean[] piers, int coverage) {}

    private BridgeWork() {}

    static TrackWork.@Nullable Issue ahead(ServerLevel level, ServerPlayer engineer, TrainVehicle car,
                                          RailNetwork.Position lead, double travel, double vehicleLength) {
        Vec3 tangent = lead.tangent().scale(Math.signum(travel));
        if (!lead.rail().levelStraight() || tangent.y != 0 || Math.max(Math.abs(tangent.x), Math.abs(tangent.z)) < 0.999) return null;
        Direction direction = Direction.getApproximateNearest(tangent.x, 0, tangent.z);
        var cursor = travel > 0 ? lead : new RailNetwork.Position(lead.rail(), lead.distance(), -lead.forward());
        if (lead.rail().cells().size() == 1 && hasWideBallast(level, lead.rail(), direction.getAxis())) {
            return retrofit(level, engineer, car.workCargo(level), lead.rail(), direction.getAxis());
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
            if (atEnd) tracks.add(BlockPos.containing(rail.end(forward).add(tangent.scale(0.15))));
            for (BlockPos track : tracks) {
                if (!level.isLoaded(track)) return null;
                var trackState = level.getBlockState(track);
                if (!railSpace(level, track, direction.getAxis()) && !trackState.is(BlockTags.LOGS)) return null;
                var crossing = survey(level, track.below(), direction);
                if (!crossing.depths().isEmpty() || crossing.obstruction() != null) {
                    return bridgeCrossing(level, engineer, car, lead, track, direction, crossing);
                }
            }
            if (!atEnd) return null;
            var connected = RailNetwork.next(level, rail, forward);
            if (connected == null || !connected.rail().levelStraight() || connected.tangent().dot(tangent) < 0.999) return null;
            if (hasWideBallast(level, connected.rail(), direction.getAxis()) && canReinforce(level, connected.rail())) {
                return retrofit(level, engineer, car.workCargo(level), connected.rail(), direction.getAxis());
            }
            cursor = connected;
            remaining -= toEnd;
        }
        return null;
    }

    private static TrackWork.@Nullable Issue bridgeCrossing(ServerLevel level, ServerPlayer engineer, TrainVehicle car,
                                                             RailNetwork.Position lead, BlockPos track, Direction direction,
                                                             Crossing crossing) {
        var end = Vec3.atCenterOf(track.relative(direction, Math.max(0, crossing.depths().size() - 1)));
        var work = new AABB(lead.point(), end).inflate(0.35, 0.5, 0.35);
        if (!level.getEntitiesOfClass(BufferStop.Mounted.class, work, buffer -> work.contains(buffer.position())).isEmpty()) {
            return null;
        }
        var approach = level.getBlockState(track.below().relative(direction.getOpposite()));
        var cargo = car.workCargo(level);
        Design design = approach.is(Trainmod.WIDE_STEEL_GIRDER.get()) || crossing.design() == Design.STEEL
            ? steelDesign(cargo) : Design.MASONRY;
        return build(level, engineer, cargo, track.below(), direction, crossing, design);
    }

    private static Design steelDesign(List<SimpleContainer> cargo) {
        return cargo.stream().anyMatch(bin -> bin.countItem(Trainmod.STEEL_GIRDER.asItem()) > 0) ? Design.TRUSS : Design.STEEL;
    }

    private static @Nullable ParallelBridge parallelBridge(ServerLevel level, BlockPos start, Direction along,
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
                    var deck = first.relative(along, row);
                    var design = existingDeck(level, deck, along.getAxis(), across);
                    if (design == null) continue;
                    if (family != null && design != family) {
                        coverage = 0;
                        break;
                    }
                    family = design;
                    present[row] = true;
                    piers[row] = existingPier(level, deck, along.getAxis());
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

    private static @Nullable Design existingDeck(ServerLevel level, BlockPos deck, Direction.Axis axis, Direction across) {
        if (!level.isLoaded(deck)) return null;
        var rail = deck.above();
        if (!RailNetwork.isRail(level.getBlockState(rail)) || !railSpace(level, rail, axis)) return null;
        var state = level.getBlockState(deck);
        if (state.getBlock() instanceof BridgeBlock bridge && bridge.aligned(state, axis)) {
            if (bridge.kind.steel()) return Design.STEEL;
            if (bridge.kind == BridgeBlock.Kind.STONE) return Design.MASONRY;
        }
        if (masonry(state) && level.isLoaded(deck.relative(across)) && level.isLoaded(deck.relative(across, -1))
            && level.getBlockState(deck.relative(across)).is(state.getBlock())
            && level.getBlockState(deck.relative(across, -1)).is(state.getBlock())) return Design.MASONRY;
        return null;
    }

    private static boolean existingPier(ServerLevel level, BlockPos deck, Direction.Axis axis) {
        var below = deck.below();
        if (!level.getBlockState(below).is(Trainmod.BALLAST.get()) && BridgeBlock.solidTop(level, below)) return true;
        return level.getBlockState(deck).getBlock() instanceof BridgeBlock bridge && bridge.pier(level, deck, axis);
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

    private static boolean adjacentTrack(ServerLevel level, BlockPos center, Direction across, int side, Direction.Axis axis) {
        for (int spacing = SHARED_DECK_SPACING; spacing <= ABUTMENT_HALF_WIDTH * 2; spacing++) {
            var pos = center.relative(across, side < 0 ? -spacing : spacing).above();
            if (level.isLoaded(pos) && RailNetwork.isRail(level.getBlockState(pos)) && railSpace(level, pos, axis)) return true;
        }
        return false;
    }

    static Crossing survey(ServerLevel level, BlockPos start, Direction direction) {
        var depths = new ArrayList<Integer>();
        var across = WideGirder.across(direction.getAxis());
        for (int along = 0; along <= SECTION; along++) {
            BlockPos deck = start.relative(direction, along);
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
            if (!railLog && !railSpace(level, rail, direction.getAxis())) return new Crossing(depths, false, null);
            var surface = level.getBlockState(deck);
            boolean deckLog = surface.is(BlockTags.LOGS);
            if (!deckLog && !deckSpace(surface) && !TrackWork.temporaryRoadbed(level, deck)) {
                boolean bank = bank(level, deck);
                return new Crossing(depths, bank, railLog && bank ? clearing(rail) : null);
            }
            var footing = footing(level, deck.below(), Map.of());
            if (footing.obstruction() != null) {
                if (along == SECTION) break;
                return new Crossing(depths, false, footingIssue(level, footing, deck));
            }
            if (footing.ground() == null && (deckLog || railLog || footing.log() != null)) {
                return new Crossing(depths, false, footingIssue(level, footing, deck));
            }
            if (deckLog) return new Crossing(depths, false, clearing(deck));
            if (footing.log() != null) return new Crossing(depths, false, clearing(footing.log()));
            if (railLog) return new Crossing(depths, false, clearing(rail));
            int depth = footing.ground() == null ? MAX_DEPTH + 1 : deck.getY() - footing.ground().getY();
            if (depth - 1 <= ballastDepth(level) && ballastCanFill(level, deck, depth)) depth = 0;
            if (depth == 0) return new Crossing(depths, true, null);
            if (along == SECTION) break;
            depths.add(depth);
        }
        return new Crossing(depths, false, null);
    }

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
        return trackOpen(state) || TrackWork.openFluid(state);
    }

    private static boolean deckSpace(BlockState state) {
        return fillSpace(state) || state.is(Blocks.GRAVEL) || state.is(Trainmod.BALLAST.get());
    }

    private static boolean railSpace(ServerLevel level, BlockPos pos, Direction.Axis axis) {
        var state = level.getBlockState(pos);
        if (openRailCell(level, pos, state)) return true;
        if (!(state.getBlock() instanceof TrackBlock track) || track instanceof CargoStation.Track
            || TrackBlock.broken(state) || !track.kind.flexibleStraight()) return false;
        var tangent = track.shape(state).routes().getFirst().tangent(0);
        return Math.abs(axis == Direction.Axis.X ? tangent.x : tangent.z) > 0.999 && tangent.y == 0;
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
        return state.getBlock() instanceof TrackBlock track && !(track instanceof CargoStation.Track) && track.kind.flexibleStraight()
            && track.kind != TrackGeometry.Kind.BRIDGE_STRAIGHT && !TrackBlock.broken(state);
    }

    private static boolean wideDeck(BlockState state, Direction.Axis axis) {
        return state.is(Trainmod.WIDE_STEEL_GIRDER.get()) && state.getValue(BridgeBlock.AXIS) == axis;
    }

    private static boolean hasWideBallast(ServerLevel level, RailNetwork.Rail rail, Direction.Axis axis) {
        return rail.cells().stream().anyMatch(cell -> convertibleStraight(level.getBlockState(cell))
            && wideDeck(level.getBlockState(cell.below()), axis));
    }

    private static boolean canReinforce(ServerLevel level, RailNetwork.Rail rail) {
        return rail.broken().isEmpty() && (rail.cells().size() == 1
            || !TrafficControl.get(level).trackInUse(level, java.util.Set.of(rail.root())));
    }

    private static int reinforce(ServerLevel level, Map<BlockPos, BlockState> changes, RailNetwork.Rail rail,
                                 Direction.Axis axis) {
        int reinforced = 0;
        for (var cell : rail.cells()) {
            var old = level.getBlockState(cell);
            var deck = changes.getOrDefault(cell.below(), level.getBlockState(cell.below()));
            boolean bridge = convertibleStraight(old) && (wideDeck(deck, axis)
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
                                                      RailNetwork.Rail rail, Direction.Axis axis) {
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        int rails = GUARD_RAILS * reinforce(level, changes, rail, axis);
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
        if (crossing.obstruction() != null) return crossing.obstruction();
        int length = crossing.depths().size();
        if (length == 0) return null;
        Direction.Axis axis = direction.getAxis();
        Direction across = WideGirder.across(axis);
        var parallel = parallelBridge(level, start, direction, across, length);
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
        Map<BlockPos, BlockState> changes = new LinkedHashMap<>();
        Block brick = masonryBlock(level);
        var deckState = design == Design.MASONRY ? brick.defaultBlockState()
            : Trainmod.WIDE_STEEL_GIRDER.get().defaultBlockState().setValue(BridgeBlock.AXIS, axis);
        var previousDeck = start.relative(direction.getOpposite());
        boolean reusePier = level.getBlockState(previousDeck) == deckState && BridgeBlock.solidTop(level, previousDeck.below());
        var end = start.relative(direction, length - 1);
        var bearings = pierRows(length, design.pierSpacing, reusePier, parallel);
        for (int along = 0; along < length; along++) {
            if (!bearings[along]) continue;
            boolean retaining = along == 0 && bank(level, previousDeck) || along == length - 1 && crossing.ends();
            var pier = start.relative(direction, along);
            var issue = support(level, changes, pier, across, retaining ? ABUTMENT_HALF_WIDTH : 1);
            if (issue != null) return issue;
        }
        if (!reusePier && bank(level, previousDeck)) {
            var issue = retainApproach(level, changes, start, direction.getOpposite(), across, length);
            if (issue != null) return issue;
        }
        if (crossing.ends()) {
            var issue = retainApproach(level, changes, end, direction, across, length);
            if (issue != null) return issue;
        }
        int newRail = 0, trussSections = 0, openSpan = 0;
        int rotation = axis == Direction.Axis.Z ? 0 : 4;
        int halfWidth = design == Design.MASONRY ? 2 : 1;
        for (int along = 0; along < length; along++) {
            BlockPos deck = start.relative(direction, along);
            for (int side = -halfWidth; side <= halfWidth; side++) {
                var cell = deck.relative(across, side);
                if (side != 0 && RailNetwork.isRail(level.getBlockState(cell.above()))) {
                    return obstructed(level, cell.above());
                }
                clearTrackSpace(level, cell, changes);
                if (design == Design.MASONRY) {
                    if (Math.abs(side) == halfWidth && !deckSpace(level.getBlockState(cell))
                        && BridgeBlock.solidTop(level, cell)) continue;
                    changes.put(cell, deckState);
                    if (Math.abs(side) == halfWidth && trackOpen(changes.getOrDefault(cell.above(), level.getBlockState(cell.above())))
                        && !adjacentTrack(level, deck, across, side, axis)) {
                        changes.put(cell.above(), deckState);
                    }
                } else {
                    if (side != 0 && masonry(level.getBlockState(cell))) continue;
                    changes.put(cell, deckState.setValue(WideGirder.PART, side + WideGirder.CENTER));
                }
            }
            if (design == Design.MASONRY && !bearings[along]) {
                masonryHaunch(level, changes, deck, across, along, bearings);
            }
            if (bearings[along]) {
                openSpan = 0;
            } else if (design == Design.TRUSS) {
                addTruss(level, changes, deck, direction, across, openSpan++);
                trussSections++;
            }
            if (openRailCell(level, deck.above(), level.getBlockState(deck.above()))) {
                changes.put(deck.above(), Trainmod.TRACK.get(TrackGeometry.Kind.BRIDGE_STRAIGHT).get().segment(rotation, true, 0));
                newRail++;
            }
        }
        changes.entrySet().removeIf(entry -> level.isLoaded(entry.getKey()) && level.getBlockState(entry.getKey()) == entry.getValue());
        var splitRail = new LinkedHashMap<BlockPos, RailNetwork.Rail>();
        int reinforced = 0;
        for (int along = 0; along < length; along++) {
            var track = start.relative(direction, along).above();
            if (changes.containsKey(track) || !convertibleStraight(level.getBlockState(track))) continue;
            var rail = RailNetwork.railAt(level, track);
            if (rail == null || !canReinforce(level, rail)) continue;
            reinforced += reinforce(level, changes, rail, axis);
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
            int dirt = Math.toIntExact(changes.values().stream().filter(state -> state.is(Blocks.DIRT)).count());
            if (!supplies.supply(cargo, Items.DIRT, dirt)) return need(dirt, Items.DIRT);
            if (!supplies.supply(cargo, Items.STONE, stone)) return need(stone, Items.STONE);
            if (!supplies.supply(cargo, brick, bricks)) return need(bricks, brick);
            if (design != Design.MASONRY && !supplies.supply(cargo, Trainmod.WIDE_STEEL_GIRDER.get(), length)) {
                return need(length, Trainmod.WIDE_STEEL_GIRDER.get());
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
            if (!level.mayInteract(engineer, pos) || engineer.blockActionRestricted(level, pos, engineer.gameMode())) {
                return issue("bore_protected", pos);
            }
            if (clearableCover(old)) {
                if (!TrackWork.mayBreak(level, engineer, pos, old)) return issue("bore_protected", pos);
                continue;
            }
            if (fillSpace(old)) continue;
            boolean ballast = old.is(Trainmod.BALLAST.get());
            int height = pos.getY() - start.getY();
            boolean earthwork = height == 0 && TrackWork.ballastSoil(old)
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
        if (!splitRail.isEmpty()) new TrackUpgrade(splitRail, Map.of()).rebind(level);
        supplies.commit();
        looseEarth.forEach((pos, drops) -> drops.forEach(drop -> Block.popResource(level, pos, drop)));
        var sound = deckState.getSoundType(level, start, engineer);
        level.playSound(null, start, sound.getPlaceSound(), net.minecraft.sounds.SoundSource.BLOCKS, 1, 0.8f);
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

    private static TrackWork.@Nullable Issue support(ServerLevel level, Map<BlockPos, BlockState> changes,
                                                     BlockPos deck, Direction across, int halfWidth) {
        var middle = footing(level, deck.below(), changes);
        if (middle.ground() == null && middle.log() == null && middle.obstruction() == null) {
            var issue = island(level, changes, deck.below(ISLAND_DEPTH), halfWidth);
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
                                                     BlockPos surface, int halfWidth) {
        int radius = islandRadius(halfWidth);
        int height = Math.min(Math.min(4, radius + 1), surface.getY() - level.getMinY() + 1);
        if (height < 1) return issue("bridge_no_footing", surface);
        for (int depth = 0; depth < height; depth++) {
            int width = radius - depth;
            for (int x = -width; x <= width; x++) {
                for (int z = -width; z <= width; z++) {
                    if (x * x + z * z > width * width + 1) continue;
                    var cell = surface.offset(x, -depth, z);
                    if (!level.isLoaded(cell)) return issue("bridge_unloaded", cell);
                    if (fillSpace(level.getBlockState(cell))) changes.putIfAbsent(cell,
                        (depth == 0 ? Blocks.DIRT : Blocks.STONE).defaultBlockState());
                }
            }
        }
        return null;
    }

    private static int islandRadius(int halfWidth) { return halfWidth == 0 ? 1 : 3 * halfWidth + 2; }

    private static TrackWork.@Nullable Issue retainApproach(ServerLevel level, Map<BlockPos, BlockState> changes,
                                                            BlockPos mouth, Direction bankward, Direction across, int spanLength) {
        var bricks = masonryBlock(level).defaultBlockState();
        for (int side : new int[]{-ABUTMENT_HALF_WIDTH, ABUTMENT_HALF_WIDTH}) {
            var shoulder = mouth.relative(across, side);
            var state = level.getBlockState(shoulder);
            if (fillSpace(state) || state.is(Trainmod.BALLAST.get())) changes.put(shoulder, bricks);
        }
        int row = 1;
        for (; row <= APPROACH_LENGTH; row++) {
            var approach = mouth.relative(bankward, row);
            if (!level.isLoaded(approach)) return issue("bridge_unloaded", approach);
            if (!railSpace(level, approach.above(), bankward.getAxis())) break;
            for (int side = -ABUTMENT_HALF_WIDTH; side <= ABUTMENT_HALF_WIDTH; side++) {
                var top = approach.relative(across, side);
                if (!level.isLoaded(top)) return issue("bridge_unloaded", top);
                if (side != 0 && RailNetwork.isRail(level.getBlockState(top.above()))) {
                    return obstructed(level, top.above());
                }
                clearTrackSpace(level, top, changes);
                var state = level.getBlockState(top);
                if (!fillSpace(state) && !state.is(Trainmod.BALLAST.get()) && !state.is(BlockTags.LOGS)) continue;
                var issue = column(level, changes, top);
                if (issue != null) return issue;
                changes.put(top, bricks);
                if (Math.abs(side) == ABUTMENT_HALF_WIDTH && trackOpen(changes.getOrDefault(top.above(), level.getBlockState(top.above())))
                    && !adjacentTrack(level, approach, across, side, bankward.getAxis())) {
                    changes.put(top.above(), bricks);
                }
            }
        }
        for (int reach = -Math.min(APPROACH_LENGTH, spanLength - 1); reach < row; reach++) {
            var section = mouth.relative(bankward, reach);
            for (var side : new Direction[]{across, across.getOpposite()}) {
                var issue = clearSpilledBallast(level, changes, section, side, reach <= 0);
                if (issue != null) return issue;
            }
        }
        return null;
    }

    private static TrackWork.@Nullable Issue clearSpilledBallast(ServerLevel level, Map<BlockPos, BlockState> changes,
                                                                BlockPos section, Direction side, boolean bridgeSide) {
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
                if (level.getBlockState(pos).is(Trainmod.BALLAST.get())) {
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
            var issue = island(level, changes, ground, 0);
            if (issue != null) return issue;
        }
        boolean plannedStone = plannedStone(changes.get(ground));
        var bricks = masonryBlock(level).defaultBlockState();
        for (int rise = 1; rise <= top.getY() - ground.getY(); rise++) {
            changes.put(ground.above(rise), rise == 1 && !plannedStone
                ? Blocks.STONE.defaultBlockState() : bricks);
        }
        return null;
    }

    private static Footing footing(ServerLevel level, BlockPos top, Map<BlockPos, BlockState> changes) {
        BlockPos log = null;
        for (int depth = 0; depth < MAX_DEPTH; depth++) {
            BlockPos pos = top.below(depth);
            if (!level.isInWorldBounds(pos)) break;
            var state = level.getBlockState(pos);
            if (state.is(BlockTags.LOGS)) {
                if (log == null) log = pos;
                continue;
            }
            if (plannedStone(changes.get(pos))) return new Footing(pos, log, null);
            if (fillSpace(state) || state.is(Trainmod.BALLAST.get())) continue;
            if (BridgeBlock.solidTop(level, pos)) return new Footing(pos, log, null);
            return new Footing(null, null, pos);
        }
        return new Footing(null, log, null);
    }

    private static boolean plannedStone(@Nullable BlockState state) {
        return state != null && (state.is(Blocks.STONE) || masonry(state) || state.is(Blocks.DIRT));
    }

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

    private static void masonryHaunch(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos deck, Direction across,
                                      int along, boolean[] bearings) {
        boolean nextToPier = along > 0 && bearings[along - 1] || along + 1 < bearings.length && bearings[along + 1];
        for (int side : new int[]{-1, 1}) {
            for (int depth = 1; depth <= (nextToPier ? 2 : 1); depth++) {
                var cell = deck.relative(across, side).below(depth);
                if (fillSpace(level.getBlockState(cell))) changes.putIfAbsent(cell, masonryBlock(level).defaultBlockState());
            }
        }
    }

    private static void addTruss(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos deck, Direction along,
                                 Direction across, int spanIndex) {
        var base = Trainmod.UNDERDECK_TRUSS.get().defaultBlockState().setValue(BridgeBlock.AXIS, along.getAxis());
        boolean rising = (spanIndex / 2) % 2 == 0;
        boolean hasUpperDiagonal = rising == (spanIndex % 2 == 1);
        // The X-axis block model runs toward west, and the Z-axis model runs toward south.
        boolean modelForward = along == Direction.WEST || along == Direction.SOUTH;
        int diagonal = rising == modelForward ? UnderdeckTruss.RISING : UnderdeckTruss.FALLING;
        for (int part = 0; part < 3; part++) for (boolean upper : new boolean[]{true, false}) {
            int side = part - WideGirder.CENTER;
            if (side != 0 && masonry(level.getBlockState(deck.relative(across, side)))) continue;
            var pos = deck.relative(across, side).below(upper ? 1 : 2);
            if (masonry(level.getBlockState(pos))) continue;
            int beam = part != WideGirder.CENTER && upper == hasUpperDiagonal ? diagonal : UnderdeckTruss.NO_DIAGONAL;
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
