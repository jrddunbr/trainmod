package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.storage.ValueInput;

/** The world label mirrors the authoritative name stored by dispatch. */
class DispatchLabel extends BlockEntity {
    private String displayName = "";

    DispatchLabel(BlockPos pos, BlockState state) {
        this(Trainmod.SIGNAL_LABEL.get(), pos, state);
    }

    DispatchLabel(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    String displayName() { return displayName; }

    static void refresh(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) return;
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof RailwayBlocks.Stand
            || state.getBlock() instanceof TrafficSignal && state.getValue(TrafficSignal.SEGMENT) == 0)) return;
        var entity = level.getChunkAt(pos).getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE);
        if (entity instanceof DispatchLabel label) label.updateName(level);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) updateName(server);
    }

    private void updateName(ServerLevel level) {
        String next = TrafficControl.get(level).equipmentName(worldPosition);
        if (next.equals(displayName)) return;
        displayName = next;
        var state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        displayName = input.getStringOr("DispatchName", "");
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putString("DispatchName", displayName);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
}
