package org.ja4.trainmod;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

final class StationLamp extends HorizontalDirectionalBlock {
    static final IntegerProperty PART = IntegerProperty.create("part", 0, StationGeometry.LAMP_PARTS - 1);
    private static final int HEAD = StationGeometry.LAMP_PARTS - 1;
    private static final double POST = StationGeometry.LAMP_POST_Z;
    private static final double SHADE = StationGeometry.LAMP_SHADE_Z;
    private static final double RIM = StationGeometry.LAMP_SHADE_RADIUS;
    private static final Map<Direction, VoxelShape> BASE = Shapes.rotateHorizontal(Shapes.or(
        box(5.4, 0, POST - 2.2, 10.6, 2.4, 16), box(6.65, 2.4, POST - 1.35, 9.35, 16, POST + 1.35)));
    private static final Map<Direction, VoxelShape> LOW_BASE = Shapes.rotateHorizontal(Shapes.or(
        box(5.4, -8, POST - 2.2, 10.6, -5.6, 16), box(6.65, -5.6, POST - 1.35, 9.35, 16, POST + 1.35)));
    private static final Map<Direction, VoxelShape> SHAFT = Shapes.rotateHorizontal(
        box(7.2, 0, POST - 0.8, 8.8, 16, POST + 0.8));
    private static final Map<Direction, VoxelShape> ARM = Shapes.rotateHorizontal(Shapes.or(
        box(7.25, 0, POST - 0.75, 8.75, 11.5, POST + 0.75), box(7.2, 9, SHADE - 0.8, 8.8, 16, POST + 0.8),
        box(8 - RIM, 0, SHADE - RIM, 8 + RIM, 8, SHADE + RIM)));

    StationLamp(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(PART, 0).setValue(FACING, Direction.NORTH)
            .setValue(StationFurniture.LOW, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART, StationFurniture.LOW);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite())
            .setValue(StationFurniture.LOW, StationFurniture.hasPlatformBelow(context.getLevel(), context.getClickedPos()));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int part = state.getValue(PART);
        Direction facing = state.getValue(FACING);
        boolean low = state.getValue(StationFurniture.LOW);
        if (part == 0) return (low ? LOW_BASE : BASE).get(facing);
        if (part == HEAD) return ARM.get(facing).move(0, low ? -0.5 : 0, 0);
        return SHAFT.get(facing);
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return getShape(state, level, pos, context);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        BlockPos below = pos.below();
        BlockState support = level.getBlockState(below);
        int part = state.getValue(PART);
        return part == 0 ? StationFurniture.isPlatform(support) || support.isFaceSturdy(level, below, Direction.UP)
            : matchingSection(state, support, part - 1);
    }

    private static boolean matchingSection(BlockState state, BlockState neighbor, int part) {
        return neighbor.is(state.getBlock()) && neighbor.getValue(PART) == part
            && neighbor.getValue(FACING) == state.getValue(FACING);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        int part = state.getValue(PART);
        if (side == Direction.DOWN && !canSurvive(state, level, pos)
            || side == Direction.UP && part < HEAD && !matchingSection(state, neighbor, part + 1)) {
            return Blocks.AIR.defaultBlockState();
        }
        return super.updateShape(state, level, ticks, pos, side, neighborPos, neighbor, random);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        int part = state.getValue(PART);
        if (!level.isClientSide() && part > 0) {
            BlockPos base = pos.below(part);
            BlockState bottom = level.getBlockState(base);
            if (matchingSection(state, bottom, 0)) {
                if (!player.preventsBlockDrops()) dropResources(bottom, level, base, null, player, player.getMainHandItem());
                level.setBlock(base, Blocks.AIR.defaultBlockState(), UPDATE_ALL | UPDATE_SUPPRESS_DROPS);
            }
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    static final class Kit extends BlockItem {
        Kit(StationLamp block, Properties properties) { super(block, properties); }

        @Override
        protected @Nullable BlockState getPlacementState(BlockPlaceContext context) {
            BlockState state = super.getPlacementState(context);
            if (state == null) return null;
            var level = context.getLevel();
            var base = context.getClickedPos();
            var collision = CollisionContext.placementContext(context.getPlayer());
            for (int part = 0; part <= HEAD; part++) {
                BlockPos pos = base.above(part);
                if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos) || !level.isLoaded(pos)
                    || !level.getFluidState(pos).isEmpty() || !level.getBlockState(pos).canBeReplaced()
                    || !level.isUnobstructed(state.setValue(PART, part), pos, collision)) return null;
            }
            return state;
        }

        @Override
        protected boolean placeBlock(BlockPlaceContext context, BlockState state) {
            if (context.getLevel().isClientSide()) return super.placeBlock(context, state);
            if (!(context.getLevel() instanceof ServerLevel level) || !(context.getPlayer() instanceof ServerPlayer actor)) return false;
            BlockPos base = context.getClickedPos();
            var parts = new LinkedHashMap<BlockPos, BlockState>();
            for (int part = 0; part <= HEAD; part++) {
                BlockPos pos = base.above(part);
                if (!level.mayInteract(actor, pos) || actor.blockActionRestricted(level, pos, actor.gameMode())) return false;
                parts.put(pos, state.setValue(PART, part));
            }
            BlockPos support = base.relative(context.getClickedFace().getOpposite());
            return TrackWork.apply(level, actor, parts, level.getBlockState(support));
        }
    }
}
