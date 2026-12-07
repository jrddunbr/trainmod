package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

final class Decapost extends BaseEntityBlock {
    static final BooleanProperty DIAGONAL = BooleanProperty.create("diagonal");
    static final int MAX_METERS = 100_000_000;
    static final double HALF_WIDTH = 5;
    static final double HALF_DEPTH = 2.5;
    private static final VoxelShape NORTH_SOUTH = box(8 - HALF_WIDTH, 0, 8 - HALF_DEPTH, 8 + HALF_WIDTH, 16, 8 + HALF_DEPTH);
    private static final VoxelShape EAST_WEST = box(8 - HALF_DEPTH, 0, 8 - HALF_WIDTH, 8 + HALF_DEPTH, 16, 8 + HALF_WIDTH);
    private static final double DIAGONAL_RADIUS = (HALF_WIDTH + HALF_DEPTH) / Math.sqrt(2);
    private static final VoxelShape DIAGONAL_OUTLINE = box(8 - DIAGONAL_RADIUS, 0, 8 - DIAGONAL_RADIUS,
        8 + DIAGONAL_RADIUS, 16, 8 + DIAGONAL_RADIUS);

    Decapost(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_AXIS, Direction.Axis.Z).setValue(DIAGONAL, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<net.minecraft.world.level.block.Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_AXIS, DIAGONAL);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        int step = Math.floorMod(Math.round(context.getRotation() / 45), 4);
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_AXIS, step < 2 ? Direction.Axis.Z : Direction.Axis.X)
            .setValue(DIAGONAL, (step & 1) != 0);
    }

    static float yaw(BlockState state) {
        return (state.getValue(BlockStateProperties.HORIZONTAL_AXIS) == Direction.Axis.X ? 90 : 0)
            + (state.getValue(DIAGONAL) ? 45 : 0);
    }

    @Override
    protected BlockState rotate(BlockState state, net.minecraft.world.level.block.Rotation rotation) {
        var direction = Direction.get(Direction.AxisDirection.POSITIVE, state.getValue(BlockStateProperties.HORIZONTAL_AXIS));
        return state.setValue(BlockStateProperties.HORIZONTAL_AXIS, rotation.rotate(direction).getAxis());
    }

    @Override
    protected BlockState mirror(BlockState state, net.minecraft.world.level.block.Mirror mirror) {
        if (mirror == net.minecraft.world.level.block.Mirror.NONE || !state.getValue(DIAGONAL)) return state;
        return rotate(state, net.minecraft.world.level.block.Rotation.CLOCKWISE_90);
    }

    static String format(double meters) {
        long rounded = Math.round(meters);
        long tenths = rounded % 10;
        return rounded / 10 + (tenths == 0 ? "" : "." + tenths);
    }

    static double parse(String text) {
        String value = text.strip();
        if (!value.matches("[0-9]{1,8}(\\.[0-9])?")) return -1;
        double meters = Double.parseDouble(value) * 10;
        return meters <= MAX_METERS ? meters : -1;
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (state.getValue(DIAGONAL)) return DIAGONAL_OUTLINE;
        return state.getValue(BlockStateProperties.HORIZONTAL_AXIS) == Direction.Axis.X ? EAST_WEST : NORTH_SOUTH;
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Marker(pos, state); }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer server && level.getBlockEntity(pos) instanceof Marker marker) {
            RailwayConsole.decapost(server, marker);
        }
        return InteractionResult.SUCCESS;
    }

    static final class Marker extends BlockEntity {
        private double meters;
        private String line = "";

        Marker(BlockPos pos, BlockState state) { super(Trainmod.DECAPOST_ENTITY.get(), pos, state); }

        double meters() { return meters; }
        String line() { return line; }
        String name() { return "Decapost " + format(meters); }

        void configure(double meters, String line) {
            this.meters = meters;
            this.line = line;
            setChanged();
            if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), UPDATE_CLIENTS);
        }

        @Override
        protected void loadAdditional(ValueInput input) {
            super.loadAdditional(input);
            double distance = input.getDoubleOr("meters", 0);
            meters = distance >= 0 && distance <= MAX_METERS ? distance : 0;
            line = input.getStringOr("line", "");
        }

        @Override
        protected void saveAdditional(ValueOutput output) {
            super.saveAdditional(output);
            output.putDouble("meters", meters);
            output.putString("line", line);
        }

        @Override
        public CompoundTag getUpdateTag(HolderLookup.Provider registries) { return saveWithoutMetadata(registries); }

        @Override
        public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
    }
}
