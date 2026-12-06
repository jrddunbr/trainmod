package org.ja4.trainmod;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class StationFurniture extends HorizontalDirectionalBlock {
    enum Kind { PLATFORM, PLATFORM_EDGE, BENCH }

    static final BooleanProperty LOW = BooleanProperty.create("low");
    private static final BooleanProperty LEFT = BooleanProperty.create("left");
    private static final BooleanProperty RIGHT = BooleanProperty.create("right");
    private static final VoxelShape PLATFORM = box(0, 0, 0, 16, StationGeometry.SLAB_HEIGHT, 16);
    private static final VoxelShape EDGE = box(0, StationGeometry.EDGE_UNDERSIDE, 0, 16, StationGeometry.SLAB_HEIGHT, 16);
    private static final java.util.List<Map<Direction, VoxelShape>> BENCHES = java.util.stream.IntStream.range(0, 4)
        .mapToObj(StationFurniture::benchShape).toList();
    private final Kind kind;

    StationFurniture(Kind kind, Properties properties) {
        super(properties);
        this.kind = kind;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH)
            .setValue(LOW, false).setValue(LEFT, false).setValue(RIGHT, false));
    }

    static boolean isPlatform(BlockState state) {
        return isPlatformSlab(state) || state.getBlock() instanceof CargoStation station && station.kind.dock();
    }

    static boolean isPlatformSlab(BlockState state) {
        return state.getBlock() instanceof StationFurniture furniture && furniture.kind != Kind.BENCH;
    }

    static boolean isPlatformEdge(BlockState state, Direction towardTrack) {
        return state.getBlock() instanceof StationFurniture furniture && furniture.kind == Kind.PLATFORM_EDGE
            && state.getValue(FACING) == towardTrack;
    }

    static boolean hasPlatformBelow(BlockGetter level, BlockPos pos) {
        return isPlatformSlab(level.getBlockState(pos.below()));
    }

    private static Map<Direction, VoxelShape> benchShape(int joins) {
        boolean left = (joins & 1) != 0, right = (joins & 2) != 0;
        double x0 = left ? 0 : 1, x1 = right ? 16 : 15;
        return Shapes.rotateHorizontal(Shapes.or(
            box(x0, 5, 3.5, x1, StationGeometry.BENCH_HEIGHT, 13.5),
            box(x0, StationGeometry.BENCH_HEIGHT, 12, x1, 14, 13.5),
            box(left ? 0 : 2, 0, 5, left ? 0.75 : 3.5, 5, 13),
            box(right ? 15.25 : 12.5, 0, 5, right ? 16 : 14, 5, 13)));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, LOW, LEFT, RIGHT);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        BlockState state = defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
        return kind == Kind.BENCH ? benchState(state, context.getLevel(), context.getClickedPos()) : state;
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction direction, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        return kind == Kind.BENCH ? benchState(state, level, pos)
            : super.updateShape(state, level, ticks, pos, direction, neighborPos, neighbor, random);
    }

    private BlockState benchState(BlockState state, BlockGetter level, BlockPos pos) {
        Direction left = state.getValue(FACING).getCounterClockWise();
        boolean low = hasPlatformBelow(level, pos);
        return state.setValue(LOW, low)
            .setValue(LEFT, connects(state, level, pos.relative(left), low))
            .setValue(RIGHT, connects(state, level, pos.relative(left.getOpposite()), low));
    }

    private boolean connects(BlockState state, BlockGetter level, BlockPos neighbor, boolean low) {
        BlockState other = level.getBlockState(neighbor);
        return other.is(this) && other.getValue(FACING) == state.getValue(FACING) && hasPlatformBelow(level, neighbor) == low;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        BlockState result = super.mirror(state, mirror);
        return kind == Kind.BENCH && mirror != Mirror.NONE
            ? result.setValue(LEFT, state.getValue(RIGHT)).setValue(RIGHT, state.getValue(LEFT)) : result;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (kind) {
            case PLATFORM -> PLATFORM;
            case PLATFORM_EDGE -> EDGE;
            case BENCH -> BENCHES.get((state.getValue(LEFT) ? 1 : 0) | (state.getValue(RIGHT) ? 2 : 0))
                .get(state.getValue(FACING)).move(0, state.getValue(LOW) ? -0.5 : 0, 0);
        };
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                BlockHitResult hit) {
        if (kind != Kind.BENCH) return InteractionResult.PASS;
        if (level instanceof ServerLevel server) StationSeat.sit(server, pos, state.getValue(FACING), state.getValue(LOW), player);
        return InteractionResult.SUCCESS;
    }
}
