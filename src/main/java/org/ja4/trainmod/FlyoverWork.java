package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

final class FlyoverWork {
    static final int LOOK_AHEAD = TrackWork.BALLAST_DEPTH + 2;
    private static final int HEADROOM = TrackWork.BORE_CUT_HEIGHT;
    private static final int MIN_HEADROOM = HEADROOM - 1;
    private static final int PASSAGE_SHOULDER = 2;
    private static final int WING_ROWS = 3;
    private static final int MAX_DROP = HEADROOM + TrackWork.BALLAST_DEPTH;
    private static final BlockState BRICKS = Blocks.STONE_BRICKS.defaultBlockState();
    static final BlockState CONCRETE = Blocks.CONCRETE.pick(DyeColor.LIGHT_GRAY).defaultBlockState();
    static final BlockState GRAY_CONCRETE = Blocks.CONCRETE.pick(DyeColor.GRAY).defaultBlockState();

    private FlyoverWork() {}

    record Site(BlockPos upper, BridgeAlignment over, BlockPos lower, BridgeAlignment under,
                boolean covered, boolean marked, boolean angleMatches, int crestWidth) {
        int headroom() { return Math.min(HEADROOM, upper.getY() - lower.getY() - 1); }

        int roofY() { return covered ? lower.getY() + headroom() : upper.getY() - 1; }

        int halfWidth() { return PASSAGE_SHOULDER * (under.diagonal() ? 2 : 1); }

        int outerWall() { return halfWidth() + (under.diagonal() ? 3 : 1); }

        int roofBand() {
            int ballastDepth = upper.getY() - lower.getY() - headroom() - 1;
            return (crestWidth + ballastDepth + 2) * (over.diagonal() ? 2 : 1);
        }

        boolean inPassage(BlockPos pos) {
            return Math.abs(side(under, lower, pos)) <= halfWidth();
        }

        boolean protects(BlockPos pos) {
            // Reserve headroom through the approaches as well as beneath the roof.
            return pos.getY() >= lower.getY() && pos.getY() < lower.getY() + Math.max(1, headroom())
                && inPassage(pos);
        }
    }

    static BridgeAlignment canonical(BridgeAlignment along) {
        return along.dx() < 0 || along.dx() == 0 && along.dz() < 0 ? along.opposite() : along;
    }

    static boolean levelLine(Level level, BlockPos pos, BridgeAlignment along) {
        return RailNetwork.isRail(level.getBlockState(pos)) && RailNetwork.physicalRailsAt(level, pos).stream()
            .anyMatch(rail -> rail.levelStraight() && along.matches(rail.path().tangent(0)));
    }

    static List<Site> near(ServerLevel level, BlockPos track, BridgeAlignment alignment, int width) {
        var along = canonical(alignment);
        var sites = new ArrayList<Site>();
        for (int row = -LOOK_AHEAD; row <= LOOK_AHEAD; row++) {
            var upper = along.row(track, row);
            if (!level.isLoaded(upper) || !levelLine(level, upper, along)) continue;
            var flag = FlyoverFlag.at(level, upper, along);
            var site = survey(level, upper, along, flag, width);
            if (site != null) sites.add(site);
        }
        return sites;
    }

    static @Nullable Site survey(ServerLevel level, BlockPos upper, BridgeAlignment along, @Nullable BlockState flag, int width) {
        along = canonical(along);
        var selected = flag == null ? null : canonical(FlyoverFlag.lowerHeading(along, flag.getValue(FlyoverFlag.ANGLE)));
        Site otherAngle = null;
        for (int drop = 1; drop <= MAX_DROP && upper.getY() - drop >= level.getMinY(); drop++) {
            var center = upper.below(drop);
            // A diagonal intersection can lie between block centers.
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    var lower = center.offset(dx, 0, dz);
                    if (!level.isLoaded(lower) || !RailNetwork.isRail(level.getBlockState(lower))) continue;
                    for (var rail : RailNetwork.physicalRailsAt(level, lower)) {
                        if (!rail.levelStraight()) continue;
                        var under = canonical(new BridgeAlignment(rail.path().tangent(0)));
                        int determinant = along.dx() * under.dz() - along.dz() * under.dx();
                        if (determinant == 0) continue;
                        double row = (double) side(under, lower, center) / determinant;
                        if (row < -0.5 || row >= 0.5) continue;
                        boolean matches = selected == null || selected.equals(under);
                        var site = new Site(upper, along, lower, under, flag == null || flag.getValue(FlyoverFlag.COVERED),
                            flag != null, matches, width);
                        if (matches) return site;
                        if (otherAngle == null) otherAngle = site;
                    }
                }
            }
        }
        if (flag == null || otherAngle != null) return otherAngle;
        // A marker can reserve the passage before the lower route is laid.
        return new Site(upper, along, upper.below(HEADROOM + 1), selected,
            flag.getValue(FlyoverFlag.COVERED), true, true, width);
    }

    private static int side(BridgeAlignment along, BlockPos origin, BlockPos pos) {
        return along.dx() * (pos.getZ() - origin.getZ()) - along.dz() * (pos.getX() - origin.getX());
    }

    static boolean protectedBy(List<Site> sites, BlockPos pos) {
        return sites.stream().anyMatch(site -> site.protects(pos));
    }

    static Set<BlockPos> lowerClearance(ServerLevel level, BlockPos upper, int radius) {
        var clearance = new HashSet<BlockPos>();
        int scan = radius + PASSAGE_SHOULDER;
        for (int dx = -scan; dx <= scan; dx++) {
            for (int dz = -scan; dz <= scan; dz++) {
                var column = upper.offset(dx, 0, dz);
                if (!level.isLoaded(column)) continue;
                for (int drop = MIN_HEADROOM + 1; drop <= MAX_DROP; drop++) {
                    var rail = column.below(drop);
                    if (!RailNetwork.isRail(level.getBlockState(rail))) continue;
                    // The clearance follows the actual rail cells through the mouths and around nearby bends.
                    int height = Math.min(HEADROOM, drop - 1);
                    for (var cell : BlockPos.betweenClosed(rail.offset(-PASSAGE_SHOULDER, 0, -PASSAGE_SHOULDER),
                        rail.offset(PASSAGE_SHOULDER, height - 1, PASSAGE_SHOULDER))) {
                        if (Math.abs(cell.getX() - upper.getX()) <= radius && Math.abs(cell.getZ() - upper.getZ()) <= radius) {
                            clearance.add(cell.immutable());
                        }
                    }
                }
            }
        }
        return clearance;
    }

    static void reclaimSpill(ServerLevel level, ServerPlayer actor, BlockPos upper, Set<BlockPos> clearance,
                             List<SimpleContainer> cargo) {
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        var stock = new WorkCargo();
        var excess = new ArrayList<Map.Entry<BlockPos, ItemStack>>();
        for (var pos : clearance) {
            if (!level.isLoaded(pos)) continue;
            var old = level.getBlockState(pos);
            if ((!old.is(Trainmod.BALLAST.get()) && !old.is(Blocks.GRAVEL)) || RailNetwork.isRail(level.getBlockState(pos.above()))
                || !TrackWork.canWorkAt(level, actor, pos) || !TrackWork.mayBreak(level, actor, pos, old)) continue;
            changes.put(pos, Blocks.AIR.defaultBlockState());
            for (var drop : Block.getDrops(old, level, pos, null, actor, TrackWork.excavationPickaxe(old))) {
                var remaining = stock.insert(cargo, drop);
                if (!remaining.isEmpty()) excess.add(Map.entry(pos, remaining));
            }
        }
        if (changes.isEmpty() || !TrackWork.apply(level, actor, changes, level.getBlockState(upper.below()))) return;
        stock.commit();
        excess.forEach(entry -> Block.popResource(level, entry.getKey(), entry.getValue()));
    }

    private static boolean flyoverMasonry(BlockState state) {
        return state == CONCRETE || state == GRAY_CONCRETE || state == BRICKS;
    }

    static TrackWork.@Nullable Issue build(ServerLevel level, ServerPlayer actor, Site site, List<SimpleContainer> cargo) {
        return build(level, actor, site, cargo, false);
    }

    static TrackWork.@Nullable Issue build(ServerLevel level, ServerPlayer actor, Site site, List<SimpleContainer> cargo,
                                           boolean extendUpper) {
        if (!site.angleMatches()) return TrackWork.at("flyover_angle", site.upper());
        if (site.headroom() < MIN_HEADROOM) return TrackWork.at("flyover_clearance", site.upper());
        boolean keepDeck = !site.marked() && BridgeBlock.supportsRail(level.getBlockState(site.upper().below()));
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        if (!keepDeck && site.covered()) {
            planCovered(site, changes);
        } else if (!keepDeck) {
            var issue = planBridge(level, site, changes);
            if (issue != null) return issue;
        }
        planPortalWings(level, site, changes, site.covered() && !keepDeck);
        if (extendUpper && !RailNetwork.isRail(level.getBlockState(site.upper()))) {
            var issue = planUpperTrack(level, site, changes);
            if (issue != null) return issue;
        }
        changes.entrySet().removeIf(entry -> {
            var pos = entry.getKey();
            var old = level.getBlockState(pos);
            return old == entry.getValue() || entry.getValue() == CONCRETE && flyoverMasonry(old)
                || entry.getValue().isAir()
                && (old.is(Trainmod.FLYOVER_FLAG.get())
                    || pos.getY() == site.lower().getY() && levelLine(level, pos, site.under()));
        });
        if (changes.isEmpty()) return null;

        var stock = new WorkCargo();
        int masonry = 0;
        int rails = 0;
        int ties = 0;
        var decks = new HashSet<BlockPos>();
        var drops = new ArrayList<Map.Entry<BlockPos, ItemStack>>();
        for (var entry : changes.entrySet()) {
            var pos = entry.getKey();
            var next = entry.getValue();
            var old = level.getBlockState(pos);
            boolean oldWall = !keepDeck && site.covered() && next.isAir() && flyoverMasonry(old)
                && pos.getY() < site.roofY() && flyoverMasonry(level.getBlockState(pos.atY(site.roofY())))
                && Math.abs(side(site.under(), site.lower(), pos)) > (site.under().diagonal() ? 2 : 1);
            if (!TrackWork.canWorkAt(level, actor, pos) || actor.blockActionRestricted(level, pos, actor.gameMode())
                || (!old.isAir() && !replaceable(old) && !oldWall) || old.hasBlockEntity()
                || old.is(Culvert.STREAM_BEDS) || old.is(Culvert.STREAM_FALLS) || !old.getFluidState().isEmpty()
                || next.isAir() && RailNetwork.isRail(level.getBlockState(pos.above()))) {
                return TrackWork.at("flyover_obstructed", pos);
            }
            var box = new AABB(pos);
            if (!next.isAir() && !(next.getBlock() instanceof TrackBlock)
                && (!level.getEntitiesOfClass(TrainVehicle.class, box, TrainVehicle::isAlive).isEmpty()
                || !level.getEntitiesOfClass(AbstractMinecart.class, box, AbstractMinecart::isAlive).isEmpty()
                || !level.getEntitiesOfClass(ServerPlayer.class, box, player -> !player.isSpectator()).isEmpty()
                || TrackWork.workerInWay(level, pos))) return TrackWork.at("flyover_obstructed", pos);
            if (!old.isAir()) {
                if (!TrackWork.mayBreak(level, actor, pos, old)) return TrackWork.at("flyover_obstructed", pos);
                for (var drop : Block.getDrops(old, level, pos, null, actor, TrackWork.excavationPickaxe(old))) {
                    var excess = stock.insert(cargo, drop);
                    if (!excess.isEmpty()) drops.add(Map.entry(pos, excess));
                }
            }
            if (next == CONCRETE) masonry++;
            if (next.getBlock() instanceof TrackBlock track) {
                rails += TrackMaterials.railsFor(track.kind);
                ties++;
            }
            if (next.is(Trainmod.WIDE_STEEL_GIRDER.get())) decks.add(WideGirder.center(pos, next));
        }
        if (!actor.hasInfiniteMaterials()) {
            int concrete = stock.takeUpTo(cargo, CONCRETE.getBlock(), masonry);
            int gray = stock.takeUpTo(cargo, GRAY_CONCRETE.getBlock(), masonry - concrete);
            if (!stock.supply(cargo, Blocks.STONE_BRICKS, masonry - concrete - gray)
                || !stock.supply(cargo, Trainmod.WIDE_STEEL_GIRDER, decks.size())) {
                return TrackWork.at("flyover_materials", site.upper());
            }
            if (!stock.supply(cargo, Trainmod.RAIL.get(), rails) || !stock.supply(cargo, Trainmod.TIE_BUNDLE.get(), ties)) {
                return TrackWork.at("flyover_track_supplies", site.upper());
            }
            if (concrete < masonry) {
                for (var entry : changes.entrySet()) {
                    if (entry.getValue() != CONCRETE) continue;
                    if (concrete > 0) {
                        concrete--;
                    } else if (gray > 0) {
                        entry.setValue(GRAY_CONCRETE);
                        gray--;
                    } else {
                        entry.setValue(BRICKS);
                    }
                }
            }
        }
        if (!TrackWork.apply(level, actor, changes, level.getBlockState(site.upper().below()))) {
            return TrackWork.at("flyover_obstructed", site.upper());
        }
        stock.commit();
        drops.forEach(entry -> Block.popResource(level, entry.getKey(), entry.getValue()));
        return null;
    }

    private static TrackWork.@Nullable Issue planUpperTrack(ServerLevel level, Site site, Map<BlockPos, BlockState> changes) {
        var kind = site.covered() ? TrackGeometry.Kind.STRAIGHT : TrackGeometry.Kind.BRIDGE_STRAIGHT;
        var rail = Trainmod.TRACK.get(kind).get().segment(site.over().rotation(), true, 0);
        for (int row = -LOOK_AHEAD; row <= LOOK_AHEAD; row++) {
            var pos = site.over().row(site.upper(), row);
            var deck = pos.below();
            boolean hasDeck = changes.containsKey(deck) && !changes.get(deck).isAir();
            boolean overRoof = site.covered() && changes.get(deck.atY(site.roofY())) == CONCRETE;
            if (!hasDeck && !overRoof) continue;
            if (levelLine(level, pos, site.over())) continue;
            if (!level.isLoaded(pos) || !level.getBlockState(pos).isAir()
                || CurvedTrackPlans.reserved(level, pos) || Turntable.occupiesTrackCell(level, pos)) {
                return TrackWork.at("flyover_obstructed", pos);
            }
            if (overRoof) {
                for (int y = site.roofY() + 1; y <= deck.getY(); y++) {
                    var fill = deck.atY(y);
                    if (level.getBlockState(fill).isAir() || !BridgeBlock.solidTop(level, fill)) changes.put(fill, CONCRETE);
                }
            }
            changes.put(pos, rail);
        }
        return null;
    }

    private static boolean replaceable(BlockState old) {
        return TrackWork.ballastFloor(old) || TrackWork.clearableVegetation(old)
            || old.is(Trainmod.BALLAST.get());
    }

    private static void planCovered(Site site, Map<BlockPos, BlockState> changes) {
        int roof = site.roofY();
        int wall = site.outerWall();
        int radius = site.roofBand() + wall + 2;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                var pos = site.upper().offset(dx, roof - site.upper().getY(), dz);
                if (Math.abs(side(site.over(), site.upper(), pos)) > site.roofBand()) continue;
                int lowerSide = Math.abs(side(site.under(), site.lower(), pos));
                if (lowerSide > wall) continue;
                changes.put(pos, CONCRETE);
                for (int y = site.lower().getY(); y < roof; y++) {
                    if (lowerSide > site.halfWidth()) changes.put(pos.atY(y), CONCRETE);
                    else changes.put(pos.atY(y), Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    private static void planPortalWings(ServerLevel level, Site site, Map<BlockPos, BlockState> changes, boolean roofed) {
        int slope = Math.abs(site.over().dx() * site.under().dz() - site.over().dz() * site.under().dx());
        int radius = site.roofBand() + site.outerWall() + 2 * WING_ROWS + 2;
        var wings = new ArrayList<BlockPos>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                var base = site.lower().offset(dx, 0, dz);
                int beyond = Math.abs(side(site.over(), site.upper(), base)) - site.roofBand();
                if (beyond <= 0 || beyond > WING_ROWS * slope || !level.isLoaded(base)) continue;
                int row = Math.ceilDiv(beyond, slope);
                int flare = row == 1 ? 0 : site.under().diagonal() ? 2 : 1;
                int edge = Math.abs(side(site.under(), site.lower(), base));
                int innerEdge = site.halfWidth() + (row == 2 ? 0 : flare);
                if (edge <= innerEdge) {
                    for (int rise = 0; rise < site.headroom(); rise++) {
                        var pos = base.above(rise);
                        var old = level.getBlockState(pos);
                        if ((old.is(Trainmod.BALLAST.get()) || old.is(Blocks.GRAVEL))
                            && !RailNetwork.isRail(level.getBlockState(pos.above()))) {
                            changes.putIfAbsent(pos, Blocks.AIR.defaultBlockState());
                        }
                    }
                    continue;
                }
                if (edge > site.outerWall() + flare) continue;
                for (int rise = 0; rise <= site.headroom() - row; rise++) {
                    var pos = base.above(rise);
                    var old = level.getBlockState(pos);
                    // An existing wall or another railway takes precedence over a wing.
                    if (RailNetwork.isRail(old) || RailNetwork.isRail(level.getBlockState(pos.above()))
                        || !old.isAir() && !replaceable(old) && !flyoverMasonry(old)) break;
                    changes.putIfAbsent(pos, CONCRETE);
                    if (changes.get(pos) == CONCRETE) wings.add(pos);
                }
            }
        }
        joinWingCorners(level, site, changes, wings, slope);
        trimLooseWingPieces(level, site, changes, wings, slope, roofed);
    }

    private static void joinWingCorners(ServerLevel level, Site site, Map<BlockPos, BlockState> changes,
                                        List<BlockPos> wings, int slope) {
        var added = new ArrayList<BlockPos>();
        for (var wing : wings) {
            int lastRow = Math.min(WING_ROWS, site.headroom() - wing.getY() + site.lower().getY());
            int along = Math.abs(side(site.over(), site.upper(), wing)) - site.roofBand();
            for (int dx : new int[]{-1, 1}) {
                for (int dz : new int[]{-1, 1}) {
                    var diagonal = wing.offset(dx, 0, dz);
                    if (!flyoverMasonry(changes.getOrDefault(diagonal, level.getBlockState(diagonal)))) continue;
                    var first = wing.offset(dx, 0, 0);
                    var second = wing.offset(0, 0, dz);
                    boolean firstSolid = wallNeighbor(level, changes, first);
                    boolean secondSolid = wallNeighbor(level, changes, second);
                    int faces = 0;
                    for (var face : Direction.Plane.HORIZONTAL) {
                        if (wallNeighbor(level, changes, wing.relative(face))) faces++;
                    }
                    if (faces >= 2 || firstSolid && secondSolid || (firstSolid || secondSolid) && along >= lastRow * slope) continue;
                    // Close the corner on the ballast side, leaving the lower passage as surveyed.
                    if (Math.abs(side(site.under(), site.lower(), first)) < Math.abs(side(site.under(), site.lower(), second))) {
                        var swap = first;
                        first = second;
                        second = swap;
                    }
                    if (stitchWing(level, site, changes, first)) added.add(first);
                    else if (stitchWing(level, site, changes, second)) added.add(second);
                }
            }
        }
        wings.addAll(added);
    }

    private static void trimLooseWingPieces(ServerLevel level, Site site, Map<BlockPos, BlockState> changes,
                                            List<BlockPos> wings, int slope, boolean roofed) {
        // An obstacle can interrupt the layout. Leave a wall end instead of a disconnected block.
        boolean removed;
        do {
            removed = wings.removeIf(wing -> {
                if (flyoverMasonry(level.getBlockState(wing))) return false;
                int neighbors = 0;
                for (var face : Direction.Plane.HORIZONTAL) {
                    if (wallNeighbor(level, changes, wing.relative(face))) neighbors++;
                }
                int along = Math.abs(side(site.over(), site.upper(), wing)) - site.roofBand();
                int lastRow = Math.min(WING_ROWS, site.headroom() - wing.getY() + site.lower().getY());
                boolean end = along > (lastRow - 1) * slope || !roofed && along <= slope;
                if (neighbors >= (end ? 1 : 2)) return false;
                changes.remove(wing);
                return true;
            });
        } while (removed);
    }

    private static boolean wallNeighbor(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos pos) {
        var state = changes.get(pos);
        if (state != null) return flyoverMasonry(state);
        if (!level.isLoaded(pos)) return false;
        var old = level.getBlockState(pos);
        return !old.is(Trainmod.BALLAST.get()) && !old.is(Blocks.GRAVEL) && BridgeBlock.solidTop(level, pos);
    }

    private static boolean stitchWing(ServerLevel level, Site site, Map<BlockPos, BlockState> changes, BlockPos pos) {
        if (!level.isLoaded(pos) || site.inPassage(pos) || changes.containsKey(pos)
            || RailNetwork.isRail(level.getBlockState(pos.above()))) return false;
        var old = level.getBlockState(pos);
        if (wallNeighbor(level, changes, pos) || !old.isAir() && !replaceable(old)) return false;
        changes.put(pos, CONCRETE);
        return true;
    }

    private static TrackWork.@Nullable Issue planBridge(ServerLevel level, Site site, Map<BlockPos, BlockState> changes) {
        var deck = WideGirder.section(site.over());
        var root = site.upper().below();
        // Include every deck section that crosses the opening, plus one bearing outside each end.
        int first = 0;
        int last = 0;
        for (int row = -LOOK_AHEAD; row <= LOOK_AHEAD; row++) {
            for (int part = 0; part < WideGirder.parts(deck); part++) {
                if (!site.inPassage(WideGirder.cell(site.over().row(root, row), deck, part))) continue;
                first = Math.min(first, row);
                last = Math.max(last, row);
            }
        }
        for (int row = first - 1; row <= last + 1; row++) {
            for (int part = 0; part < WideGirder.parts(deck); part++) {
                var pos = WideGirder.cell(site.over().row(root, row), deck, part);
                changes.put(pos, deck.setValue(WideGirder.PART, part));
                if (site.inPassage(pos)) {
                    for (int y = site.lower().getY(); y < root.getY(); y++) {
                        changes.put(pos.atY(y), Blocks.AIR.defaultBlockState());
                    }
                } else if (row == first - 1 || row == last + 1) {
                    var foot = pos.below();
                    for (; foot.getY() >= site.lower().getY() - MAX_DROP && level.isLoaded(foot); foot = foot.below()) {
                        var ground = level.getBlockState(foot);
                        if (flyoverMasonry(ground) || BridgeBlock.solidTop(level, foot) && !ground.is(Trainmod.BALLAST.get())
                            && !ground.is(Blocks.GRAVEL) && !RailNetwork.isRail(level.getBlockState(foot.above()))) break;
                        changes.put(foot, CONCRETE);
                    }
                    if (!level.isLoaded(foot) || foot.getY() < site.lower().getY() - MAX_DROP) {
                        return TrackWork.at("flyover_footing", pos);
                    }
                }
            }
        }
        // Remove loose approach fill from the passage beyond the edge of the steel deck.
        int radius = site.roofBand() + site.halfWidth() + 2;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                var pos = site.lower().offset(dx, 0, dz);
                if (!level.isLoaded(pos) || !site.inPassage(pos)
                    || Math.abs(side(site.over(), site.upper(), pos)) > site.roofBand()) continue;
                for (int rise = 0; rise < site.headroom(); rise++) {
                    var cell = pos.above(rise);
                    var old = level.getBlockState(cell);
                    if (old.is(Blocks.GRAVEL) || old.is(Trainmod.BALLAST.get())) {
                        changes.putIfAbsent(cell, Blocks.AIR.defaultBlockState());
                    }
                }
            }
        }
        return null;
    }
}
