package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;

final class SwitchStand extends TypedEquipmentLabel {
    private final PartMotion motion;

    SwitchStand(BlockPos position, BlockState state) {
        super(Trainmod.SWITCH_STAND.get(), position, state, org.ja4.trainmod.api.TracksideEquipment.SWITCH_MOTOR);
        motion = new PartMotion(state.getValue(RailwayBlocks.Stand.TARGET).angle);
    }

    double angle(double time) { return motion.at(time); }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel server) {
            var scheduler = server.getServer();
            scheduler.schedule(scheduler.wrapRunnable(() -> {
                if (!isRemoved() && server.isLoaded(worldPosition) && server.getBlockEntity(worldPosition) == this) {
                    server.scheduleTick(worldPosition, getBlockState().getBlock(), 1);
                }
            }));
        }
    }

    @Override
    public void setBlockState(BlockState state) {
        if (level != null && level.isClientSide() && state.is(getBlockState().getBlock())) {
            motion.moveTo(state.getValue(RailwayBlocks.Stand.TARGET).angle, level.getGameTime());
        }
        super.setBlockState(state);
    }
}
