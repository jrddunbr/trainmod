package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class RetainingEmbankment {
    static final int STEP_HEIGHT = 3;
    private static final int BUTTRESS_SPACING = 3;
    static final int MAX_DEPTH = 18;

    private RetainingEmbankment() {}

    static boolean build(ServerLevel level, ServerPlayer operator, BlockPos crest, int dx, int dz, int width,
                         List<SimpleContainer> inventory) {
        boolean built = false;
        for (int side : new int[]{-1, 1}) {
            built |= buildSide(level, operator, crest.below(), dx, dz, width, side, inventory);
        }
        return built;
    }

    private static boolean buildSide(ServerLevel level, ServerPlayer operator, BlockPos crest, int dx, int dz, int width,
                                     int side, List<SimpleContainer> inventory) {
        boolean diagonal = dx != 0 && dz != 0;
        int steps = diagonal ? 2 : 1;
        // Measure along the track so opposing trains agree on the two-block bays between supports.
        boolean buttress = buttressAt(crest, dx);
        var uphill = Direction.getApproximateNearest(-dx * side, 0, -dz * side);
        var bricks = Blocks.STONE_BRICKS.defaultBlockState();
        var backing = Blocks.COBBLESTONE.defaultBlockState();
        var stair = Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, uphill);
        var wall = new LinkedHashMap<BlockPos, BlockState>();
        int depth = 0;
        for (; depth <= MAX_DEPTH; depth++) {
            int offset = (width + 1 + depth / STEP_HEIGHT) * steps * side;
            var face = TrackWork.slopeCell(crest.below(depth), dx, dz, offset, diagonal);
            if (!TrackWork.canWorkAt(level, operator, face) || RailNetwork.isRail(level.getBlockState(face.above()))) return false;
            var old = level.getBlockState(face);
            if (!canFill(old) && !old.is(Blocks.COBBLESTONE)) {
                if (depth < STEP_HEIGHT || !BridgeBlock.solidTop(level, face)) return false;
                // At a step, tie the last vertical face to the ground just outside it.
                if (depth % STEP_HEIGHT == 0) {
                    for (int inward = 1; inward <= steps; inward++) {
                        var toe = TrackWork.slopeCell(crest.below(depth), dx, dz, offset - inward * side, diagonal);
                        if (!level.isLoaded(toe)) return false;
                        if (TrackWork.ballastOpen(level.getBlockState(toe))) {
                            wall.put(toe, backing);
                        }
                    }
                }
                break;
            }
            if (diagonal && depth >= STEP_HEIGHT && depth % STEP_HEIGHT == 0) {
                var stitch = TrackWork.slopeCell(crest.below(depth), dx, dz, offset - side, true);
                if (!level.isLoaded(stitch)) return false;
                var ground = level.getBlockState(stitch);
                if (!canFill(ground) && !ground.is(Blocks.COBBLESTONE) && BridgeBlock.solidTop(level, stitch)) {
                    wall.put(face, backing);
                    break;
                }
            }
            if (depth == MAX_DEPTH) return false;
            wall.put(face, backing);
            if (buttress) {
                var front = TrackWork.slopeCell(crest.below(depth), dx, dz, offset + steps * side, diagonal);
                if (!level.isLoaded(front)) return false;
                var surface = level.getBlockState(front);
                if (canFill(surface)) {
                    wall.put(front, depth % STEP_HEIGHT == 0
                        ? stair.setValue(BlockStateProperties.WATERLOGGED, surface.getFluidState().is(FluidTags.WATER)) : bricks);
                }
            }
            // Extend backing beneath the face of the band above and tie diagonal steps together.
            for (int inward = 1; inward <= steps; inward++) {
                var behind = TrackWork.slopeCell(crest.below(depth), dx, dz, offset - inward * side, diagonal);
                if (!level.isLoaded(behind)) return false;
                if (TrackWork.ballastOpen(level.getBlockState(behind))) wall.putIfAbsent(behind, backing);
            }
        }
        if (depth <= TrackWork.BALLAST_DEPTH) {
            // Keep ordinary gravel slopes on shallow ground, including a single missing floor cell.
            int toe = width + 1 + depth / STEP_HEIGHT;
            for (int outward = 1; outward <= 2; outward++) {
                var floor = TrackWork.slopeCell(crest.below(depth), dx, dz, (toe + outward) * steps * side, diagonal);
                if (!level.isLoaded(floor) || !canFill(level.getBlockState(floor))) return false;
            }
        }
        reclaimSpill(level, wall, crest, dx, dz, width, side, steps, buttress, depth);
        return finish(level, operator, crest, wall, inventory);
    }

    static boolean buttressAt(BlockPos track, int acrossX) {
        return Math.floorMod(acrossX == 0 ? track.getX() : track.getZ(), BUTTRESS_SPACING) == 0;
    }

    static boolean finish(ServerLevel level, ServerPlayer operator, BlockPos track, Map<BlockPos, BlockState> wall,
                          List<SimpleContainer> inventory) {
        wall.entrySet().removeIf(entry -> level.getBlockState(entry.getKey()) == entry.getValue());
        if (wall.isEmpty()) return false;
        if (wall.entrySet().stream().anyMatch(entry -> !entry.getValue().isAir()
            && (BridgeFlag.protectsColumn(level, entry.getKey())
                || level.getBlockState(entry.getKey().below()).is(Culvert.STREAM_BEDS)))) return false;
        int stoneBricks = (int) wall.values().stream().filter(state -> state.is(Blocks.STONE_BRICKS)
            || state.is(Blocks.STONE_BRICK_STAIRS)).count();
        int cobble = (int) wall.values().stream().filter(state -> state.is(Blocks.COBBLESTONE)).count();
        var transaction = new WorkCargo();
        if (!operator.hasInfiniteMaterials() && (!transaction.supply(inventory, Items.STONE_BRICKS, stoneBricks)
            || !transaction.supply(inventory, Items.COBBLESTONE, cobble))) return false;

        for (var pos : List.copyOf(wall.keySet())) TrackWork.clearVegetation(level, pos, wall);
        var excess = new ArrayList<Map.Entry<BlockPos, ItemStack>>();
        for (var pos : wall.keySet()) {
            if (!TrackWork.canWorkAt(level, operator, pos) || operator.blockActionRestricted(level, pos, operator.gameMode())
                || RailNetwork.isRail(level.getBlockState(pos.above())) || TrackWork.workerInWay(level, pos)) return false;
            var old = level.getBlockState(pos);
            if (old.isAir() || TrackWork.openFluid(old) && !TrackWork.clearableVegetation(old)) continue;
            if (!TrackWork.mayBreak(level, operator, pos, old)) return false;
            for (var drop : Block.getDrops(old, level, pos, null, operator, TrackWork.excavationPickaxe(old))) {
                var remaining = transaction.insert(inventory, drop);
                if (!remaining.isEmpty() && !TrackWork.clearableVegetation(old)) excess.add(Map.entry(pos, remaining));
            }
        }
        if (!TrackWork.apply(level, operator, wall, level.getBlockState(track))) return false;
        transaction.commit();
        excess.forEach(entry -> Block.popResource(level, entry.getKey(), entry.getValue()));
        return true;
    }

    private static boolean canFill(BlockState state) {
        return TrackWork.ballastOpen(state) || state.is(Trainmod.BALLAST.get());
    }

    private static void reclaimSpill(ServerLevel level, LinkedHashMap<BlockPos, BlockState> wall, BlockPos crest,
                                     int dx, int dz, int width, int side, int steps, boolean buttress, int depth) {
        boolean diagonal = steps == 2;
        int reach = (width + TrackWork.BALLAST_DEPTH + 1) * steps;
        for (int offset = 1; offset <= 2 * reach; offset++) {
            var above = TrackWork.slopeCell(crest.above(2), dx, dz, offset * side, diagonal);
            if (!level.isLoaded(above)) {
                reach = Math.min(reach, offset - 1);
                break;
            }
            if (RailNetwork.isRail(level.getBlockState(above))) {
                reach = Math.min(reach, (offset - 1) / 2);
                break;
            }
        }
        for (int row = 0; row <= depth; row++) {
            int front = (width + 1 + row / STEP_HEIGHT + (buttress ? 1 : 0)) * steps;
            for (int offset = front + 1; offset <= reach; offset++) {
                var spill = TrackWork.slopeCell(crest.below(row), dx, dz, offset * side, diagonal);
                if (level.isLoaded(spill) && level.getBlockState(spill).is(Trainmod.BALLAST.get())
                    && !RailNetwork.isRail(level.getBlockState(spill.above()))) {
                    wall.putIfAbsent(spill, Blocks.AIR.defaultBlockState());
                }
            }
        }
    }
}
