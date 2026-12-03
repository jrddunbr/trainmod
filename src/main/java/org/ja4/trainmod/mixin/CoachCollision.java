package org.ja4.trainmod.mixin;

import com.google.common.collect.ImmutableList;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.EntityGetter;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.ja4.trainmod.CoachDeck;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(EntityGetter.class)
interface CoachCollision {
    @WrapOperation(method = "getEntityCollisions", at = @At(value = "INVOKE",
        target = "Lcom/google/common/collect/ImmutableList$Builder;add(Ljava/lang/Object;)Lcom/google/common/collect/ImmutableList$Builder;"))
    private ImmutableList.Builder<VoxelShape> trainmod$collisionParts(ImmutableList.Builder<VoxelShape> shapes, Object original,
            Operation<ImmutableList.Builder<VoxelShape>> add, @Local(ordinal = 1) Entity entity, @Local(argsOnly = true) AABB area) {
        return CoachDeck.collectCollisions(entity, area, shapes::add) ? shapes : add.call(shapes, original);
    }
}
