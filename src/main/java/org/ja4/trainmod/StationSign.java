package org.ja4.trainmod;

import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.WoodType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

final class StationSign extends StandingSignBlock {
    private static final VoxelShape LOCATION_OUTLINE = Block.box(2, 0, 2, 14, 15, 14);

    StationSign(Properties properties) {
        super(WoodType.BIRCH, properties);
    }

    @Override
    public Board newBlockEntity(BlockPos pos, BlockState state) {
        return new Board(pos, state);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(StationFurniture.LOW);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return super.getStateForPlacement(context).setValue(StationFurniture.LOW,
            StationFurniture.hasPlatformBelow(context.getLevel(), context.getClickedPos()));
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return StationFurniture.hasPlatformBelow(level, pos) || super.canSurvive(state, level, pos);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return state.is(Trainmod.TRACK_LOCATION_SIGN.get()) ? LOCATION_OUTLINE : super.getShape(state, level, pos, context);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        if (side == Direction.DOWN) state = state.setValue(StationFurniture.LOW, StationFurniture.isPlatformSlab(neighbor));
        return super.updateShape(state, level, ticks, pos, side, neighborPos, neighbor, random);
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        if (state.is(Trainmod.INTERLOCKING_SIGN.get())) InterlockingSigns.get(level).removeSign(pos);
        else StationDestinations.get(level).remove(pos);
        super.affectNeighborsAfterRemoval(state, level, pos, moved);
    }

    @Override
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                            BlockEntityType<T> type) {
        return createTickerHelper(type, Trainmod.STATION_SIGN_ENTITY.get(), Board::tick);
    }

    static final class Board extends SignBlockEntity {
        private java.util.UUID stationId = java.util.UUID.randomUUID();
        private boolean idNeedsSave = true;

        @Override
        protected void loadAdditional(net.minecraft.world.level.storage.ValueInput input) {
            super.loadAdditional(input);
            var id = input.read("StationId", net.minecraft.core.UUIDUtil.CODEC);
            stationId = id.orElse(stationId);
            idNeedsSave = id.isEmpty();
        }

        @Override
        protected void saveAdditional(net.minecraft.world.level.storage.ValueOutput output) {
            super.saveAdditional(output);
            output.store("StationId", net.minecraft.core.UUIDUtil.CODEC, stationId);
        }

        Board(BlockPos pos, BlockState state) { super(Trainmod.STATION_SIGN_ENTITY.get(), pos, state); }

        static void tick(Level level, BlockPos pos, BlockState state, Board sign) {
            SignBlockEntity.tick(level, pos, state, sign);
            if (level instanceof ServerLevel server && Math.floorMod(level.getGameTime() + pos.hashCode(), 80) == 0) {
                sign.refresh(server);
            }
        }

        @Override
        public void setText(SignText text, SignTextSlot slot) {
            super.setText(text, slot);
            if (slot == SignTextSlot.FRONT && getLevel() instanceof ServerLevel level) refresh(level);
        }

        void refresh(ServerLevel level) {
            if (idNeedsSave) {
                idNeedsSave = false;
                setChanged();
            }
            String name = getText(SignTextSlot.FRONT).getMessages(false).stream().map(Component::getString)
                .map(String::strip).filter(line -> !line.isEmpty()).collect(Collectors.joining(" "));
            if (getBlockState().is(Trainmod.INTERLOCKING_SIGN.get())) {
                InterlockingSigns.get(level).update(getBlockPos(), stationId, name);
                return;
            }
            float yaw = ((StationSign) getBlockState().getBlock()).getYRotationDegrees(getBlockState());
            StationDestinations.get(level).update(level, getBlockPos(), name, Vec3.directionFromRotation(0, yaw), stationId,
                getBlockState().is(Trainmod.TRACK_LOCATION_SIGN.get()));
        }
    }
}
