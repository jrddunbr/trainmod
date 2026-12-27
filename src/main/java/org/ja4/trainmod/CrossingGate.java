package org.ja4.trainmod;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

final class CrossingGate extends BaseEntityBlock {
    static final IntegerProperty LENGTH = IntegerProperty.create("length", 1, 4);
    private static final int WARNING_TICKS = 200;
    private static final int CLEAR_TICKS = 60;
    private static final int ARM_TICKS = 30;
    private static final int BELL_TICKS = 13;
    private static final int BELL_INTERVAL = 14;
    private static final VoxelShape MAST = Shapes.or(box(5, 0, 5, 11, 2, 11), box(7, 2, 7, 9, 16, 9));

    CrossingGate(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST)
            .setValue(CrossingHeading.DIAGONAL, false).setValue(BlockStateProperties.POWERED, false).setValue(LENGTH, 1));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, CrossingHeading.DIAGONAL, BlockStateProperties.POWERED, LENGTH);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return CrossingHeading.place(defaultBlockState(), context);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return CrossingHeading.rotate(state, rotation);
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return CrossingHeading.mirror(state, mirror);
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        return side == Direction.DOWN && !canSurvive(state, level, pos) ? Blocks.AIR.defaultBlockState()
            : super.updateShape(state, level, ticks, pos, side, neighborPos, neighbor, random);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) { return MAST; }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!player.isShiftKeyDown() || !player.mayBuild()) return InteractionResult.PASS;
        if (player instanceof ServerPlayer serverPlayer) {
            int length = state.getValue(LENGTH) % 4 + 1;
            level.setBlockAndUpdate(pos, state.setValue(LENGTH, length));
            serverPlayer.sendOverlayMessage(Component.translatable("message.trainmod.crossing_gate_length", length));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Warning(pos, state); }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return createTickerHelper(type, Trainmod.CROSSING_GATE_ENTITY.get(), (world, pos, block, gate) -> {
            if (world instanceof ServerLevel server) gate.tickServer(server);
            else gate.tickClient();
        });
    }

    static Set<BlockPos> controlledTracks(Level level, BlockPos mast, BlockState state) {
        var arm = CrossingHeading.of(state);
        var road = arm.turn(2);
        Set<BlockPos> tracks = new HashSet<>();
        collectLanes(level, mast, state.getValue(LENGTH), arm, road, tracks);
        if (tracks.isEmpty() && arm.diagonal()) {
            // A diagonal arm can also reach a square-ended road at an angle.
            collectLanes(level, mast, state.getValue(LENGTH), arm, road.turn(-1), tracks);
            collectLanes(level, mast, state.getValue(LENGTH), arm, road.turn(1), tracks);
        }
        return tracks;
    }

    private static void collectLanes(Level level, BlockPos mast, int length, CrossingHeading arm,
                                     CrossingHeading road, Set<BlockPos> tracks) {
        var reverse = road.turn(4);
        boolean foundLane = false;
        for (int lane = 1; foundLane || lane <= length; lane++) {
            var start = arm.step(mast, lane);
            if (!level.isLoaded(start)) break;
            var surface = level.getBlockState(start);
            boolean onRail = CrossingDeck.coversRoad(level, start, surface, road);
            boolean forward = onRail || CrossingDeck.connects(surface, road);
            boolean backward = onRail || CrossingDeck.connects(surface, reverse);
            if (!forward && !backward) {
                if (foundLane) break;
                continue;
            }
            // A short arm can cover a single lane of a wider crossing, but still warns for the whole deck.
            foundLane = true;
            if (onRail) tracks.add(start);
            if (forward) collectTracks(level, start, road, tracks);
            if (backward) collectTracks(level, start, reverse, tracks);
        }
    }

    private static void collectTracks(Level level, BlockPos start, CrossingHeading travel, Set<BlockPos> tracks) {
        for (BlockPos pos = travel.step(start, 1); level.isLoaded(pos); pos = travel.step(pos, 1)) {
            var surface = level.getBlockState(pos);
            if (CrossingDeck.coversRoad(level, pos, surface, travel)) tracks.add(pos);
            else if (!CrossingDeck.connects(surface, travel) || !CrossingDeck.connects(surface, travel.turn(4))) break;
        }
    }

    private static double approachDistance(double speed, double halfLength) {
        return halfLength + (speed == 0 ? 1 : Math.abs(speed) * WARNING_TICKS);
    }

    static boolean approaching(Level level, Set<BlockPos> tracks, RailNetwork.Position cursor, double speed, double halfLength) {
        double ahead = approachDistance(speed, halfLength);
        double behind = halfLength + (speed == 0 ? 1 : 0);
        double direction = speed < 0 ? -1 : 1;
        return RailNetwork.crossesCells(level, cursor, direction * ahead, tracks::contains)
            || RailNetwork.crossesCells(level, cursor, -direction * behind, tracks::contains);
    }

    static final class Warning extends BlockEntity {
        private long clearSince = -1;
        private long nextBell;
        private int previousArm;
        private int arm;

        Warning(BlockPos pos, BlockState state) {
            super(Trainmod.CROSSING_GATE_ENTITY.get(), pos, state);
            arm = previousArm = state.getValue(BlockStateProperties.POWERED) ? ARM_TICKS : 0;
        }

        private void tickServer(ServerLevel level) {
            var state = getBlockState();
            var tracks = controlledTracks(level, worldPosition, state);
            boolean active = false;
            if (!tracks.isEmpty()) {
                for (var entity : level.getAllEntities()) {
                    if (!(entity instanceof TrainVehicle car) || !car.isAlive()) continue;
                    double speed = car.crossingSpeed(level.getGameTime());
                    double halfLength = car.stockLength() / 2;
                    // The rail distance cannot be shorter than the straight-line distance to the deck.
                    double radius = approachDistance(speed, halfLength) + 1;
                    Vec3 center = car.position();
                    if (tracks.stream().noneMatch(track -> center.distanceToSqr(TrackGeometry.origin(track)) <= radius * radius)) continue;
                    var cursor = car.cursor();
                    if (cursor != null && approaching(level, tracks, cursor, speed, halfLength)) {
                        active = true;
                        break;
                    }
                }
            }

            long now = level.getGameTime();
            boolean powered = state.getValue(BlockStateProperties.POWERED);
            if (active) clearSince = -1;
            else if (powered && clearSince < 0) clearSince = now;
            boolean lower = active || (powered && now - clearSince < CLEAR_TICKS);
            if (lower != powered) {
                level.setBlock(worldPosition, state.setValue(BlockStateProperties.POWERED, lower), Block.UPDATE_CLIENTS);
                nextBell = now;
            }
            if (lower && arm <= ARM_TICKS - BELL_TICKS && now >= nextBell) {
                level.playSound(null, worldPosition, Trainmod.CROSSING_BELL.get(), SoundSource.BLOCKS, 0.85f, 1f);
                nextBell = now + BELL_INTERVAL;
            }
            moveArm(lower);
        }

        private void tickClient() {
            moveArm(getBlockState().getValue(BlockStateProperties.POWERED));
        }

        private void moveArm(boolean lower) {
            previousArm = arm;
            arm = Math.clamp(arm + (lower ? 1 : -1), 0, ARM_TICKS);
        }

        float closure(float partialTick) {
            return Mth.lerp(partialTick, (float) previousArm, arm) / ARM_TICKS;
        }
    }
}
