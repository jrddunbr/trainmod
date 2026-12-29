package org.ja4.trainmod;

import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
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
    private static final Pattern LEGACY_DESIGNATION = Pattern.compile(
        "(?:^| )((?:DP|CP) [0-9]+(?:\\.[0-9]+)?(?: (?:north(?:east|west)?|south(?:east|west)?|east|west))?(?: T[1-4])?)$",
        Pattern.CASE_INSENSITIVE);
    private String displayName = "";
    private String designation = "";

    DispatchLabel(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        super(type, pos, state);
    }

    String displayName() { return displayName; }
    String designation() { return designation; }

    static void refresh(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) return;
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof RailwayBlocks.Stand || state.getBlock() instanceof DefectDetector
            || state.getBlock() instanceof TrafficSignal && state.getValue(TrafficSignal.SEGMENT) == 0
            || state.getBlock() instanceof TrackBlock.Turnout turnout && turnout.panel(state) != null)) return;
        var entity = level.getChunkAt(pos).getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE);
        if (entity instanceof DispatchLabel label) label.updateName(level);
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server && (!(getBlockState().getBlock() instanceof TrafficSignal)
            || getBlockState().getValue(TrafficSignal.SEGMENT) == 0)) updateName(server);
    }

    private void updateName(ServerLevel level) {
        var control = TrafficControl.get(level);
        String nextDesignation = control.equipmentDesignation(worldPosition);
        String next = nextDesignation.isEmpty() ? control.equipmentName(worldPosition) : control.customEquipmentName(worldPosition);
        if (nextDesignation.isEmpty()) {
            var designationSuffix = LEGACY_DESIGNATION.matcher(next);
            if (designationSuffix.find()) nextDesignation = designationSuffix.group(1);
        }
        if (next.equals(displayName) && nextDesignation.equals(designation)) return;
        displayName = next;
        designation = nextDesignation;
        var state = getBlockState();
        level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        displayName = input.getStringOr("DispatchName", "");
        designation = input.getStringOr("SurveyDesignation", "");
    }

    @Override
    public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
        var tag = new CompoundTag();
        tag.putString("DispatchName", displayName);
        tag.putString("SurveyDesignation", designation);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
}
