package org.ja4.trainmod;

import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.EntityDataSerializers;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.SwingAnimation;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

final class SecurityGuard extends RailwayCrew {
    static final String GUARD_ARROW = "trainmod_security_arrow";
    private static final EntityDataAccessor<Boolean> FRONT = SynchedEntityData.defineId(SecurityGuard.class, EntityDataSerializers.BOOLEAN);
    private static final float ARROW_SPEED = 2.4f;
    private int attackCooldown;

    SecurityGuard(EntityType<? extends SecurityGuard> type, Level level) {
        super(type, level);
    }

    static AttributeSupplier.Builder guardAttributes() {
        return RailwayCrew.createAttributes().add(Attributes.MAX_HEALTH, 40).add(Attributes.ARMOR, 6)
            .add(Attributes.ATTACK_DAMAGE, 4).add(Attributes.MOVEMENT_SPEED, 0.32).add(Attributes.SCALE, 1.10)
            .add(Attributes.FOLLOW_RANGE, 32);
    }

    @Override
    protected void defineSynchedData(SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(FRONT, false);
    }

    boolean front() { return entityData.get(FRONT); }

    static Vec3 post(boolean front) {
        return new Vec3(0, VehicleModels.DECK_HEIGHT, front ? 0.82 : -0.82);
    }

    void assign(boolean front) {
        entityData.set(FRONT, front);
        setPersistenceRequired();
        setHealth(getMaxHealth());
        setDropChance(EquipmentSlot.MAINHAND, 0);
        equip(front);
    }

    void standDown() {
        stopUsingItem();
        setAggressive(false);
        equip(front());
    }

    void attack(ServerLevel level, LivingEntity target) {
        getNavigation().stop();
        getLookControl().setLookAt(target, 30, 30);
        setAggressive(true);
        boolean melee = isWithinMeleeAttackRange(target);
        equip(melee);
        if (attackCooldown > 0) return;
        if (melee) {
            swing(InteractionHand.MAIN_HAND, SwingAnimation.DEFAULT);
            doHurtTarget(level, target);
            attackCooldown = 16;
            return;
        }

        if (!isUsingItem()) {
            startUsingItem(InteractionHand.MAIN_HAND);
            return;
        }
        if (getTicksUsingItem() < 20) return;
        var ammo = new ItemStack(Items.ARROW);
        var arrow = ProjectileUtil.getMobArrow(this, ammo, 1, getMainHandItem());
        arrow.addTag(GUARD_ARROW);
        double x = target.getX() - arrow.getX();
        double y = target.getY(0.45) - arrow.getY();
        double z = target.getZ() - arrow.getZ();
        double flightTicks = Math.sqrt(x * x + y * y + z * z) / ARROW_SPEED;
        double drop = arrow.getGravity() * flightTicks * Math.max(0, flightTicks - 1) / 2;
        Projectile.spawnProjectileUsingShoot(arrow, level, ammo,
            x, y + drop, z, ARROW_SPEED, 0);
        playSound(SoundEvents.SKELETON_SHOOT, 1, 1);
        stopUsingItem();
        attackCooldown = 10;
    }

    private void equip(boolean sword) {
        var weapon = sword ? Items.IRON_SWORD : Items.BOW;
        if (getMainHandItem().is(weapon)) return;
        stopUsingItem();
        setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(weapon));
    }

    @Override
    public void tick() {
        super.tick();
        if (attackCooldown > 0) attackCooldown--;
    }
}
