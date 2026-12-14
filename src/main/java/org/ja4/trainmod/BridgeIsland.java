package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

record BridgeIsland(BlockPos top, Direction across, int radius, int halfWidth, List<BlockPos> surface) {
    private static final List<BlockState> FLOWERS = List.of(Blocks.DANDELION.defaultBlockState(),
        Blocks.POPPY.defaultBlockState(), Blocks.AZURE_BLUET.defaultBlockState(), Blocks.OXEYE_DAISY.defaultBlockState());

    void decorate(ServerLevel level, Map<BlockPos, BlockState> changes) {
        var random = RandomSource.create(top.asLong() ^ level.getSeed());
        var grass = surface.stream().filter(pos -> changes.get(pos).is(Blocks.GRASS_BLOCK))
            .filter(pos -> open(level, changes, pos.above())).toList();
        if (grass.isEmpty()) return;

        var first = random.nextBoolean() ? across : across.getOpposite();
        if (random.nextInt(5) == 0) {
            var rim = top.relative(first.getOpposite(), radius);
            grass.stream().min(Comparator.comparingInt(pos -> horizontalDistance(pos, rim)))
                .ifPresent(pos -> plant(level, changes, pos.above(), Blocks.WATER.defaultBlockState()));
        }

        var leaves = Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true);
        var stumps = new ArrayList<BlockPos>();
        // Keep logs clear of the column line so the bridge crew can work from adjoining spans.
        for (var side : List.of(first, first.getOpposite())) {
            for (int along : radius > 5 ? new int[]{-2, 2} : new int[]{0}) {
                var target = top.relative(side, radius / 2 + 1).relative(across.getClockWise(), along);
                grass.stream().filter(pos -> Math.abs(lateralOffset(pos)) > halfWidth)
                    .filter(pos -> open(level, changes, pos.above()) && open(level, changes, pos.above(2)))
                    .min(Comparator.comparingInt(pos -> horizontalDistance(pos, target))).ifPresent(pos -> {
                        var stump = pos.above();
                        if (!plant(level, changes, stump, Blocks.OAK_LOG.defaultBlockState())) return;
                        stumps.add(stump);
                        plant(level, changes, stump.above(), leaves);
                    });
            }
        }
        for (var stump : stumps) {
            var outward = lateralOffset(stump) > 0 ? across : across.getOpposite();
            var vine = Blocks.VINE.defaultBlockState().setValue(VineBlock.getPropertyForFace(outward.getOpposite()), true);
            if (plant(level, changes, stump.relative(outward), vine)) {
                plant(level, changes, stump.relative(outward).below(), vine);
            }
        }

        int target = (int) Math.round(grass.size() * (0.62 + random.nextDouble() * 0.16));
        var shrubs = new ArrayList<Shrub>();
        for (var ground : grass) {
            if (!open(level, changes, ground.above())) continue;
            int proximity = stumps.stream().mapToInt(stump -> horizontalDistance(stump, ground)).min().orElse(0);
            shrubs.add(new Shrub(ground, proximity + random.nextInt(7)));
        }
        shrubs.sort(Comparator.comparingInt(Shrub::score));
        for (int i = 0; i < Math.min(target - stumps.size(), shrubs.size()); i++) {
            var ground = shrubs.get(i).ground();
            plant(level, changes, ground.above(), leaves);
        }
        for (var shrub : shrubs) {
            var sprout = shrub.ground().above();
            if (!open(level, changes, sprout)) continue;
            switch (random.nextInt(6)) {
                case 0 -> plant(level, changes, sprout, FLOWERS.get(random.nextInt(FLOWERS.size())));
                case 1 -> {
                    if (open(level, changes, sprout.above())) {
                        var tall = Blocks.TALL_GRASS.defaultBlockState();
                        plant(level, changes, sprout, tall);
                        plant(level, changes, sprout.above(), tall.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
                    }
                }
                case 2 -> plant(level, changes, sprout, Blocks.SHORT_GRASS.defaultBlockState());
                default -> {}
            }
        }
    }

    private int lateralOffset(BlockPos pos) {
        return (pos.getX() - top.getX()) * across.getStepX() + (pos.getZ() - top.getZ()) * across.getStepZ();
    }

    private static int horizontalDistance(BlockPos from, BlockPos to) {
        int dx = from.getX() - to.getX(), dz = from.getZ() - to.getZ();
        return dx * dx + dz * dz;
    }

    private static boolean open(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos pos) {
        return level.isInWorldBounds(pos) && level.isLoaded(pos) && level.getBlockState(pos).isAir() && !changes.containsKey(pos);
    }

    private static boolean plant(ServerLevel level, Map<BlockPos, BlockState> changes, BlockPos pos, BlockState state) {
        if (!open(level, changes, pos)) return false;
        changes.put(pos, state);
        return true;
    }

    private record Shrub(BlockPos ground, int score) {}
}
