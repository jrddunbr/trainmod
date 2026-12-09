package org.ja4.trainmod.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.ja4.trainmod.CabooseFurnace;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Keeps vanilla cooking behavior while redirecting changes intended for the furnace block. */
@Mixin(AbstractFurnaceBlockEntity.class)
abstract class CabooseFurnaceTick {
    @WrapOperation(method = "serverTick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/server/level/ServerLevel;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
    private static boolean trainmod$updateLitState(ServerLevel level, BlockPos pos, BlockState state,
            Operation<Boolean> update, @Local(argsOnly = true) AbstractFurnaceBlockEntity furnace) {
        if (furnace instanceof CabooseFurnace) {
            furnace.setBlockState(state);
            return true;
        }
        return update.call(level, pos, state);
    }

    @WrapOperation(method = "serverTick", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/world/level/block/entity/AbstractFurnaceBlockEntity;setChanged(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)V"))
    private static void trainmod$notifyBlock(Level level, BlockPos pos, BlockState state, Operation<Void> notify,
            @Local(argsOnly = true) AbstractFurnaceBlockEntity furnace) {
        if (!(furnace instanceof CabooseFurnace)) notify.call(level, pos, state);
    }
}
