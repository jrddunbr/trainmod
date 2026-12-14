package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class UnderdeckTruss extends Block implements SimpleWaterloggedBlock {
    static final BooleanProperty UPPER = BooleanProperty.create("upper");
    static final BooleanProperty ANGLED = BooleanProperty.create("angled");
    static final IntegerProperty DIAGONAL = IntegerProperty.create("diagonal", 0, 2);
    static final int NO_DIAGONAL = 0;
    static final int RISING = 1;
    static final int FALLING = 2;
    static final int CHORD_THICKNESS = 2;
    static final int BEAM_WIDTH = 4;

    private static final VoxelShape[][][][] SHAPES = new VoxelShape[2][3][2][3];

    static {
        for (int part = 0; part < 3; part++) for (int upper = 0; upper < 2; upper++) {
            for (int diagonal = 0; diagonal < 3; diagonal++) {
                var shape = sectionShape(part, upper == 1, diagonal);
                SHAPES[0][part][upper][diagonal] = shape;
                SHAPES[1][part][upper][diagonal] = Shapes.rotateHorizontal(shape).get(Direction.EAST);
            }
        }
    }

    private static final class AngledShapes {
        static final VoxelShape[][][][] SHAPES = new VoxelShape[2][WideGirder.DIAGONAL_PARTS][2][3];

        static {
            for (int part = 0; part < WideGirder.DIAGONAL_PARTS; part++) for (int upper = 0; upper < 2; upper++) {
                for (int brace = 0; brace < 3; brace++) {
                    var axes = Shapes.rotateHorizontalAxis(angledShape(part, upper == 1, brace));
                    SHAPES[0][part][upper][brace] = axes.get(Direction.Axis.Z);
                    SHAPES[1][part][upper][brace] = axes.get(Direction.Axis.X);
                }
            }
        }
    }

    UnderdeckTruss(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(WideGirder.PART, WideGirder.CENTER)
            .setValue(UPPER, true).setValue(DIAGONAL, NO_DIAGONAL).setValue(ANGLED, false)
            .setValue(BlockStateProperties.WATERLOGGED, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BridgeBlock.AXIS, WideGirder.PART, UPPER, DIAGONAL, ANGLED, BlockStateProperties.WATERLOGGED);
    }

    private static VoxelShape angledShape(int part, boolean upper, int brace) {
        VoxelShape shape = Shapes.empty();
        int offset = WideGirder.diagonalOffset(part);
        int chord = upper ? 16 - CHORD_THICKNESS : 0;
        for (int x = 0; x < 16; x += 2) {
            for (int z = 0; z < 16; z += 2) {
                int cross = Math.abs(16 * offset + x - z);
                if (cross >= 32) continue;
                int run = Math.floorMod(16 * (offset % 2) + x + z, 32);
                boolean side = cross >= 26;
                if (side || run < 6) shape = Shapes.or(shape, box(x, chord, z, x + 2, chord + CHORD_THICKNESS, z + 2));
                if (side && brace != NO_DIAGONAL) {
                    int y = brace == RISING ? run / 2 : 15 - run / 2;
                    shape = Shapes.or(shape, box(x, Math.max(0, y - 1), z, x + 2, Math.min(16, y + 2), z + 2));
                }
            }
        }
        return shape.optimize();
    }

    static int outerBeam(int part) {
        return part == 0 ? WideGirder.WEST_EDGE : WideGirder.EAST_EDGE;
    }

    private static VoxelShape sectionShape(int part, boolean upper, int diagonal) {
        int chord = upper ? 16 - CHORD_THICKNESS : 0;
        var shape = box(0, chord, 0, 16, chord + CHORD_THICKNESS, BEAM_WIDTH);
        if (part == WideGirder.CENTER) return shape;
        int x = outerBeam(part);
        shape = Shapes.or(shape, box(x, chord, 0, x + BEAM_WIDTH, chord + CHORD_THICKNESS, 16));
        if (diagonal == NO_DIAGONAL) return shape;
        for (int z = 0; z < 16; z += 2) {
            int y = diagonal == RISING ? z : 14 - z;
            shape = Shapes.or(shape, box(x, Math.max(0, y - 1), z, x + BEAM_WIDTH, Math.min(16, y + 3), z + 2));
        }
        return shape.optimize();
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int part = state.getValue(WideGirder.PART);
        boolean angled = state.getValue(ANGLED);
        if (!angled && part >= 3) return Shapes.empty();
        var shapes = angled ? AngledShapes.SHAPES : SHAPES;
        return shapes[state.getValue(BridgeBlock.AXIS) == Direction.Axis.X ? 1 : 0][part]
            [state.getValue(UPPER) ? 1 : 0][state.getValue(DIAGONAL)];
    }

    @Override
    protected FluidState getFluidState(BlockState state) {
        return state.getValue(BlockStateProperties.WATERLOGGED) ? Fluids.WATER.getSource(false) : super.getFluidState(state);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction direction, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        if (state.getValue(BlockStateProperties.WATERLOGGED)) {
            ticks.scheduleTick(pos, Fluids.WATER, Fluids.WATER.getTickDelay(level));
        }
        return super.updateShape(state, level, ticks, pos, direction, neighborPos, neighbor, random);
    }
}
