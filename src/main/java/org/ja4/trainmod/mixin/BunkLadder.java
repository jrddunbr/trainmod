package org.ja4.trainmod.mixin;

import java.util.Optional;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.ja4.trainmod.SleepingBerths;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(LivingEntity.class)
abstract class BunkLadder {
    @ModifyExpressionValue(method = "onClimbable", at = @At(value = "INVOKE",
        target = "Lnet/neoforged/neoforge/common/CommonHooks;isLivingOnLadder(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/LivingEntity;)Ljava/util/Optional;"))
    private Optional<BlockPos> trainmod$climbBunkLadder(Optional<BlockPos> vanilla) {
        if (vanilla.isEmpty() && (Object) this instanceof Player player && SleepingBerths.onLadder(player)) {
            return Optional.of(player.blockPosition());
        }
        return vanilla;
    }
}
