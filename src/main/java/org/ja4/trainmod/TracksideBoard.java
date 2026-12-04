package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

final class TracksideBoard extends HorizontalDirectionalBlock {
    enum Kind { BLUE, WHISTLE }

    private static final VoxelShape BOARD_OUTLINE = Block.box(3, 0, 3, 13, 15, 13);
    private static final VoxelShape STONE_NORTH_SOUTH = Block.box(5, 0, 2, 11, 15, 14);
    private static final VoxelShape STONE_EAST_WEST = Block.box(2, 0, 5, 14, 15, 11);
    private final Kind kind;

    TracksideBoard(Kind kind, Properties properties) {
        super(properties);
        this.kind = kind;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(FACING); }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        var level = context.getLevel();
        var pos = context.getClickedPos();
        // Looking toward the rail chooses the protected track when there are tracks on both sides.
        Direction facing = context.getHorizontalDirection();
        if (!RailNetwork.isRail(level.getBlockState(pos.relative(facing)))) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                if (RailNetwork.isRail(level.getBlockState(pos.relative(side)))) {
                    facing = side;
                    break;
                }
            }
        }
        var state = defaultBlockState().setValue(FACING, facing);
        return state.canSurvive(level, pos) ? state : null;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return TrackBlock.supported(level, pos);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (kind == Kind.BLUE) return BOARD_OUTLINE;
        return state.getValue(FACING).getAxis() == Direction.Axis.Z ? STONE_NORTH_SOUTH : STONE_EAST_WEST;
    }

    static boolean marks(Level level, BlockPos rail, Kind kind) {
        for (Direction side : Direction.Plane.HORIZONTAL) {
            var pos = rail.relative(side);
            if (!level.isLoaded(pos)) continue;
            var state = level.getBlockState(pos);
            if (state.getBlock() instanceof TracksideBoard board && board.kind == kind
                && state.getValue(FACING) == side.getOpposite()) return true;
        }
        return false;
    }
}
