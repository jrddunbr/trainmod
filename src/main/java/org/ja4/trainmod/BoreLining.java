package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

final class BoreLining {
    private static final int LAVA_FEED_HEIGHT = 8;
    record Supplies(List<BlockPos> panels, int bricks, int stone) {}

    private BoreLining() {}

    static boolean wet(ServerLevel level, BlockPos cell) {
        if (connectedWater(level, cell) || stream(level, cell)) return true;
        for (Direction direction : Direction.values()) {
            var neighbor = cell.relative(direction);
            if (connectedWater(level, neighbor) || stream(level, neighbor)) return true;
        }
        return false;
    }

    static boolean hazard(ServerLevel level, BlockPos cell) {
        if (!level.isLoaded(cell)) return false;
        if (bulkhead(level.getBlockState(cell)) || level.getFluidState(cell).is(FluidTags.LAVA)) return true;
        for (Direction direction : Direction.values()) {
            var neighbor = cell.relative(direction);
            if (level.isLoaded(neighbor) && level.getFluidState(neighbor).is(FluidTags.LAVA)) return true;
        }
        return wet(level, cell);
    }

    static boolean bulkhead(BlockState state) { return state.is(Trainmod.BORE_BULKHEAD.get()); }

    private static boolean connectedWater(ServerLevel level, BlockPos cell) {
        if (!water(level, cell)) return false;
        for (Direction direction : Direction.values()) {
            if (water(level, cell.relative(direction))) return true;
        }
        return false;
    }

    private static boolean water(ServerLevel level, BlockPos cell) {
        return level.isLoaded(cell) && level.getFluidState(cell).is(FluidTags.WATER);
    }

    private static boolean stream(ServerLevel level, BlockPos cell) {
        return level.isLoaded(cell) && level.getBlockState(cell).is(Culvert.STREAMS);
    }

    static Supplies seal(ServerLevel level, Set<BlockPos> cut, Map<BlockPos, Integer> wetCut, Set<BlockPos> continuation,
                         Set<BlockPos> railFloors, Map<BlockPos, BlockState> changes) {
        var panels = new ArrayList<BlockPos>();
        int bricks = 0, stone = catchRoofLava(level, cut, changes);
        for (var row : wetCut.entrySet()) {
            BlockPos cell = row.getKey();
            boolean ring = Math.floorMod(row.getValue(), 4) == 0;
            BlockState panel = (ring ? Blocks.STONE_BRICKS : Blocks.GLASS).defaultBlockState();
            for (Direction direction : Direction.values()) {
                BlockPos boundary = cell.relative(direction);
                if (continuation.contains(boundary) || !openBoundary(level, changes, boundary)) continue;
                if (railFloors.contains(boundary)) {
                    changes.put(boundary, Blocks.COBBLESTONE.defaultBlockState());
                    stone++;
                    continue;
                }
                changes.put(boundary, panel);
                if (ring) {
                    bricks++;
                    if (direction.getAxis().isHorizontal()) {
                        // Close the top and bottom corners of each support ring.
                        for (int height : new int[]{-1, 1}) {
                            var corner = boundary.above(height);
                            if (!cut.contains(cell.above(height)) && !continuation.contains(corner)
                                && openBoundary(level, changes, corner)) {
                                changes.put(corner, panel);
                                bricks++;
                            }
                        }
                    }
                } else {
                    panels.add(boundary);
                }
            }
        }
        for (BlockPos cell : cut) {
            for (Direction direction : Direction.values()) {
                BlockPos boundary = cell.relative(direction);
                if (changes.containsKey(boundary) || !level.isInWorldBounds(boundary) || !level.isLoaded(boundary)) continue;
                var old = level.getBlockState(boundary);
                if (old.getFluidState().is(FluidTags.LAVA) && TrackWork.openFluid(old)) {
                    var material = continuation.contains(boundary) ? Trainmod.BORE_BULKHEAD.get() : Blocks.COBBLESTONE;
                    changes.put(boundary, material.defaultBlockState());
                } else if (!wetCut.isEmpty() && water(level, boundary) && replaceable(old)) {
                    // The bore recognizes its temporary face even after the last adjacent water has drained.
                    changes.put(boundary, Trainmod.BORE_BULKHEAD.get().defaultBlockState());
                    stone++;
                } else if (direction == Direction.UP && old.getBlock() instanceof FallingBlock) {
                    changes.put(boundary, Blocks.COBBLESTONE.defaultBlockState());
                    stone++;
                }
            }
        }
        return new Supplies(panels, bricks, stone);
    }

    static boolean roofLava(ServerLevel level, BlockPos floor) {
        if (!level.isLoaded(floor) || !level.isInWorldBounds(floor)) return false;
        var floorState = level.getBlockState(floor);
        if (!replaceable(floorState) && !(floorState.getBlock() instanceof FallingBlock)) return false;
        for (int height = 1; height <= LAVA_FEED_HEIGHT; height++) {
            var above = floor.above(height);
            if (!level.isInWorldBounds(above)) return false;
            var state = level.getBlockState(above);
            if (state.getFluidState().is(FluidTags.LAVA) && TrackWork.openFluid(state)) return true;
            if (!replaceable(state)) return false;
        }
        return false;
    }

    private static int catchRoofLava(ServerLevel level, Set<BlockPos> cut, Map<BlockPos, BlockState> changes) {
        var basins = new LinkedHashSet<BlockPos>();
        var stone = Blocks.COBBLESTONE.defaultBlockState();
        int placed = 0;
        for (BlockPos cell : cut) {
            BlockPos floor = cell.above();
            if (cut.contains(floor) || changes.containsKey(floor) || !roofLava(level, floor)) continue;
            // The floor stops the vertical flow and leaves the lava one block above the excavation.
            changes.put(floor, stone);
            basins.add(floor.above());
            placed++;
        }
        for (BlockPos pool : basins) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos lip = pool.relative(side);
                if (basins.contains(lip) || cut.contains(lip) || !openBoundary(level, changes, lip)) continue;
                BlockPos rimFooting = lip.below();
                if (!cut.contains(rimFooting) && openBoundary(level, changes, rimFooting)) {
                    changes.put(rimFooting, stone);
                    placed++;
                }
                changes.put(lip, stone);
                placed++;
            }
        }
        return placed;
    }

    private static boolean openBoundary(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos pos) {
        // Include unloaded positions in the plan so excavation waits for the entire shell's chunks.
        return !changes.containsKey(pos) && (!level.isLoaded(pos) || !level.isInWorldBounds(pos)
            || replaceable(level.getBlockState(pos)));
    }

    private static boolean replaceable(BlockState state) {
        return state.isAir() || TrackWork.openFluid(state) || TrackWork.clearableVegetation(state);
    }

    static TrackWork.@Nullable Issue supply(TrainVehicle bore, List<SimpleContainer> cargo,
                                            WorkCargo inventory, Supplies lining, Map<BlockPos, BlockState> changes) {
        if (!inventory.supply(cargo, Items.STONE_BRICKS, lining.bricks())) {
            return new TrackWork.Issue("bore_lining_supplies", lining.bricks(), new ItemStack(Items.STONE_BRICKS).getHoverName());
        }
        if (!inventory.supply(bore.supplies, TrainVehicle.STONE_SUPPLY, cargo, Items.COBBLESTONE, lining.stone())) {
            return new TrackWork.Issue("bore_need_stone");
        }
        int glass = inventory.takeUpTo(cargo, Items.GLASS, lining.panels().size());
        int cobble = lining.panels().size() - glass;
        if (!inventory.supply(bore.supplies, TrainVehicle.STONE_SUPPLY, cargo, Items.COBBLESTONE, cobble)) {
            return new TrackWork.Issue("bore_need_panels", cobble);
        }
        for (int panel = glass; panel < lining.panels().size(); panel++) {
            changes.put(lining.panels().get(panel), Blocks.COBBLESTONE.defaultBlockState());
        }
        return null;
    }
}
