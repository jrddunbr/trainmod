package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

class CrossingDeck extends Block {
    static final double HEIGHT = 3.75;
    private static final double RAIL_CENTER = 0.5 - CurveBanking.GAUGE / 2;
    private static final double OUTER_EDGE = RAIL_CENTER - 0.036;
    private static final double INNER_EDGE = RAIL_CENTER + RailProfile.TOP_HALF_WIDTH + 0.07;
    private static final double[][] PANELS = {{0, OUTER_EDGE}, {INNER_EDGE, 1 - INNER_EDGE}, {1 - OUTER_EDGE, 1}};
    private static final VoxelShape TRACK_Z = trackShape();
    private static final VoxelShape TRACK_X = Shapes.rotateHorizontal(TRACK_Z).get(Direction.EAST);
    private static final VoxelShape FLAT = box(0, 0, 0, 16, HEIGHT, 16);
    private final boolean ramp;

    CrossingDeck(Properties properties, boolean ramp) {
        super(properties);
        this.ramp = ramp;
        if (ramp) registerDefaultState(defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));
    }

    static final class Ramp extends CrossingDeck {
        Ramp(Properties properties) { super(properties, true); }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(BlockStateProperties.HORIZONTAL_FACING);
        }
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return ramp ? defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, context.getHorizontalDirection())
            : defaultBlockState();
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return ramp ? state.setValue(BlockStateProperties.HORIZONTAL_FACING,
            rotation.rotate(state.getValue(BlockStateProperties.HORIZONTAL_FACING))) : state;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return ramp ? rotate(state, mirror.getRotation(state.getValue(BlockStateProperties.HORIZONTAL_FACING))) : state;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return TrackBlock.supported(level, pos);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        return side == Direction.DOWN && !canSurvive(state, level, pos) ? Blocks.AIR.defaultBlockState()
            : super.updateShape(state, level, ticks, pos, side, neighborPos, neighbor, random);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FLAT;
    }

    static boolean connects(BlockState state, Direction edge) {
        return state.getBlock() instanceof CrossingDeck deck
            && (!deck.ramp || state.getValue(BlockStateProperties.HORIZONTAL_FACING) == edge);
    }

    static Direction.@Nullable Axis coveredAxis(BlockGetter level, BlockPos pos, BlockState state) {
        if (!(state.getBlock() instanceof TrackBlock.CrossingStraight)) return null;
        int rotation = state.getValue(TrackBlock.ROTATION);
        if (rotation % 4 != 0) return null;
        Direction side = rotation % 8 == 0 ? Direction.EAST : Direction.SOUTH;
        return connects(level.getBlockState(pos.relative(side)), side.getOpposite())
            && connects(level.getBlockState(pos.relative(side.getOpposite())), side) ? side.getClockWise().getAxis() : null;
    }

    static VoxelShape trackCollision(BlockGetter level, BlockPos pos, BlockState state) {
        var axis = coveredAxis(level, pos, state);
        return axis == null ? Shapes.empty() : axis == Direction.Axis.Z ? TRACK_Z : TRACK_X;
    }

    private static VoxelShape trackShape() {
        VoxelShape shape = Shapes.empty();
        for (var panel : PANELS) shape = Shapes.or(shape, box(panel[0] * 16, 0, 0, panel[1] * 16, HEIGHT, 16));
        return shape;
    }

    @FunctionalInterface
    interface Face {
        void add(Vec3 a, Vec3 b, Vec3 c, Vec3 d);
    }

    static void rampFaces(Face face) {
        profile(face, -0.5, 0.5, 0, HEIGHT / 16, 0);
    }

    static void panelFaces(Direction.Axis axis, Face face) {
        Face oriented = axis == Direction.Axis.Z ? face
            : (a, b, c, d) -> face.add(turn(a), turn(b), turn(c), turn(d));
        for (var panel : PANELS) profile(oriented, panel[0] - 0.5, panel[1] - 0.5, 0.15625, HEIGHT / 16, HEIGHT / 16);
    }

    private static Vec3 turn(Vec3 point) { return new Vec3(-point.z, point.y, point.x); }

    private static void profile(Face face, double left, double right, double bottom, double north, double south) {
        var a = new Vec3(left, north, -0.5);
        var b = new Vec3(left, south, 0.5);
        var c = new Vec3(right, south, 0.5);
        var d = new Vec3(right, north, -0.5);
        var ab = a.with(Direction.Axis.Y, bottom);
        var bb = b.with(Direction.Axis.Y, bottom);
        var cb = c.with(Direction.Axis.Y, bottom);
        var db = d.with(Direction.Axis.Y, bottom);
        face.add(a, b, c, d);
        face.add(a, ab, bb, b);
        face.add(d, c, cb, db);
        face.add(a, d, db, ab);
        if (south > bottom) face.add(b, bb, cb, c);
        face.add(ab, db, cb, bb);
    }
}
