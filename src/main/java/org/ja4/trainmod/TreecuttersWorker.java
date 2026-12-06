package org.ja4.trainmod;

import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.FloatGoal;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.PathType;

final class TreecuttersWorker extends RailwayCrew {
    private static final EntityDataAccessor<Optional<Component>> WORK_STATUS =
        SynchedEntityData.defineId(TreecuttersWorker.class, EntityDataSerializers.OPTIONAL_COMPONENT);

    TreecuttersWorker(EntityType<? extends TreecuttersWorker> type, Level level) {
        super(type, level);
        getNavigation().setCanOpenDoors(true);
        getNavigation().setRequiredPathLength(48);
        setPathfindingMalus(PathType.FIRE_IN_NEIGHBOR, 16);
        setPathfindingMalus(PathType.FIRE, -1);
        if (!level.isClientSide()) {
            setCanPickUpLoot(false);
            setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(Items.IRON_AXE));
            setDropChance(EquipmentSlot.MAINHAND, 0);
        }
    }

    static AttributeSupplier.Builder workerAttributes() {
        return RailwayCrew.createAttributes().add(Attributes.WATER_MOVEMENT_EFFICIENCY, 0.3);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder data) {
        super.defineSynchedData(data);
        data.define(WORK_STATUS, Optional.empty());
    }

    Optional<Component> workStatus() { return entityData.get(WORK_STATUS); }

    void setWorkStatus(Component status) { entityData.set(WORK_STATUS, Optional.of(status)); }

    @Override
    protected void registerGoals() {
        super.registerGoals();
        goalSelector.addGoal(0, new FloatGoal(this) {
            @Override
            public void tick() { getJumpControl().jump(); }
        });
    }

    @Override
    protected PathNavigation createNavigation(Level level) {
        return new TreecuttersNavigation(this, level);
    }

    @Override
    public InteractionResult mobInteract(Player player, InteractionHand hand) {
        var status = workStatus();
        if (status.isEmpty()) return InteractionResult.PASS;
        if (!level().isClientSide()) player.sendOverlayMessage(status.get());
        return InteractionResult.SUCCESS;
    }
}
