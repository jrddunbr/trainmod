package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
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
    private boolean started;

    SignalDisplay(BlockPos pos, BlockState state) {
        super(Trainmod.SIGNAL_LABEL.get(), pos, state);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server && getBlockState().getValue(TrafficSignal.SEGMENT) == 0) {
            // Commands and structures can apply block entity data after installing the block.
            var scheduler = server.getServer();
            scheduler.schedule(scheduler.wrapRunnable(() -> {
                if (!isRemoved() && server.isLoaded(worldPosition) && server.getBlockEntity(worldPosition) == this) {
                    startTicks(server);
                }
            }));
        }
    }

    void startTicks(ServerLevel level) {
        if (started) return;
        started = true;
        setType(level, type());
        level.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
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
    public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = super.getUpdateTag(registries);
        if (type != null) tag.putString(TYPE_TAG, type.toString());
        return tag;
    }
}
