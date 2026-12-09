package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.FurnaceMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.FurnaceBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.storage.ValueInput;

/** The caboose owns this furnace's contents and saves them with the car. */
public final class CabooseFurnace extends FurnaceBlockEntity {
    private final TrainVehicle car;

    CabooseFurnace(TrainVehicle car) {
        super(car.blockPosition(), Blocks.FURNACE.defaultBlockState());
        this.car = car;
        setLevel(car.level());
    }

    @Override
    public BlockPos getBlockPos() { return car.blockPosition(); }

    @Override
    public boolean stillValid(Player player) { return car.workbenchInRange(player); }

    @Override
    public void setChanged() {
        // There is no furnace block or comparator to notify.
    }

    @Override
    protected void loadAdditional(ValueInput input) {
        super.loadAdditional(input);
        setBlockState(getBlockState().setValue(BlockStateProperties.LIT, dataAccess.get(DATA_LIT_TIME) > 0));
    }

    void tick(ServerLevel level) {
        serverTick(level, getBlockPos(), getBlockState(), this);
    }

    void dropContents(ServerLevel level) {
        for (int slot = 0; slot < FurnaceMenu.SLOT_COUNT; slot++) {
            var stack = removeItemNoUpdate(slot);
            if (!stack.isEmpty()) car.spawnAtLocation(level, stack);
        }
        getRecipesToAwardAndPopExperience(level, car.position());
    }
}
