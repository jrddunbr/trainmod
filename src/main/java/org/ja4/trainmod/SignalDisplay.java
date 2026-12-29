package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

final class SignalDisplay extends DispatchLabel {
    private static final String TYPE_TAG = "SignalType";
    private @Nullable Identifier type;

    SignalDisplay(BlockPos pos, BlockState state) {
        super(Trainmod.SIGNAL_LABEL.get(), pos, state);
    }

    Identifier type() {
        return type != null ? type : ((TrafficSignal) getBlockState().getBlock()).defaultType;
    }

    void setType(ServerLevel level, Identifier type) {
        if (type.equals(this.type)) return;
        this.type = type;
        setChanged();
        var state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        type = input.read(TYPE_TAG, Identifier.CODEC).orElse(null);
    }

    @Override
    protected void saveAdditional(ValueOutput output) {
        super.saveAdditional(output);
        if (type != null) output.store(TYPE_TAG, Identifier.CODEC, type);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = super.getUpdateTag(registries);
        if (type != null) tag.putString(TYPE_TAG, type.toString());
        return tag;
    }
}
