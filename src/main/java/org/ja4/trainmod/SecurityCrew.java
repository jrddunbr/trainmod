package org.ja4.trainmod;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.NeutralMob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.hoglin.Hoglin;
import net.minecraft.world.entity.monster.piglin.Piglin;
import net.minecraft.world.entity.monster.spider.Spider;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import org.jspecify.annotations.Nullable;

final class SecurityCrew {
    private static final double TRAIN_RANGE = 10;
    private static final double GUARD_RANGE = 28;
    private final @Nullable SecurityGuard[] guards = new SecurityGuard[2];
    private final int[] replacementDelay = new int[2];
    private @Nullable UUID operator;
    private List<Mob> threats = List.of();

    void toggle(ServerPlayer player) {
        operator = operator == null ? player.getUUID() : null;
        threats = List.of();
        player.sendOverlayMessage(Component.translatable(operator == null
            ? "message.trainmod.security_car_off" : "message.trainmod.security_car_on"));
    }

    boolean contains(SecurityGuard guard) { return guards[0] == guard || guards[1] == guard; }

    void tick(ServerLevel level, TrainVehicle car) {
        boolean refresh = (level.getGameTime() + car.getId()) % 8 == 0;
        if (refresh && operator != null) threats = findThreats(level, car);
        for (int i = 0; i < guards.length; i++) {
            var guard = guards[i];
            if (guard == null || !guard.isAlive()) {
                if (guard != null) {
                    guard.discard();
                    guards[i] = null;
                    replacementDelay[i] = 100;
                }
                if (replacementDelay[i] > 0) replacementDelay[i]--;
                else spawn(level, car, i);
                continue;
            }

            Mob visible = null, hidden = null;
            double visibleDistance = GUARD_RANGE * GUARD_RANGE, hiddenDistance = Double.POSITIVE_INFINITY;
            for (var mob : threats) {
                if (!targetable(mob) || !guard.canAttack(mob) || guard.isAlliedTo(mob)) continue;
                double distance = guard.distanceToSqr(mob);
                if (distance <= GUARD_RANGE * GUARD_RANGE && guard.getSensing().hasLineOfSight(mob)) {
                    if (distance <= visibleDistance) {
                        visibleDistance = distance;
                        visible = mob;
                    }
                } else if (distance <= hiddenDistance) {
                    hiddenDistance = distance;
                    hidden = mob;
                }
            }

            boolean moving = !car.stationaryForTransfer(level);
            if (!guard.isPassenger() && moving) board(guard, car);
            if (visible != null) {
                guard.attack(level, visible);
                continue;
            }
            guard.standDown();
            if (hidden != null && !moving) {
                if (refresh && (!guard.isPassenger() || deploy(level, car, guard, hidden.position()))) {
                    guard.getNavigation().moveTo(hidden, 1);
                }
            } else if (!guard.isPassenger()) {
                if (guard.distanceToSqr(car) < 4) board(guard, car);
                else if (refresh) guard.getNavigation().moveTo(car, 1);
            }
        }
    }

    private List<Mob> findThreats(ServerLevel level, TrainVehicle car) {
        var driver = level.getPlayerByUUID(operator);
        var train = car.loadedTrain(level);
        var threats = new LinkedHashSet<Mob>();
        for (var member : train) {
            if (!member.isAlive()) continue;
            var bounds = member.getBoundingBox();
            threats.addAll(level.getEntitiesOfClass(Mob.class, bounds.inflate(TRAIN_RANGE), mob ->
                targetable(mob) && bounds.distanceToSqr(mob.getBoundingBox()) <= TRAIN_RANGE * TRAIN_RANGE));
        }
        if (driver != null && train.stream().anyMatch(member -> member.distanceToSqr(driver) <= GUARD_RANGE * GUARD_RANGE)) {
            threats.addAll(level.getEntitiesOfClass(Mob.class, driver.getBoundingBox().inflate(GUARD_RANGE), mob ->
                targetable(mob) && (mob.getTarget() == driver || driver.getLastHurtByMob() == mob
                    && driver.tickCount - driver.getLastHurtByMobTimestamp() <= 100)));
        }
        return List.copyOf(threats);
    }

    private static boolean targetable(Mob mob) {
        if (!mob.isAlive() || mob instanceof RailwayCrew || mob instanceof TamableAnimal pet && pet.isTame()) return false;
        var target = mob.getTarget();
        if ((target instanceof Player || target instanceof RailwayCrew) && target.isAlive()) return true;
        // Some mobs classified as monsters only attack after provocation or in certain conditions.
        return mob instanceof Enemy && !(mob instanceof NeutralMob || mob instanceof Piglin || mob instanceof Spider
            || mob instanceof Warden || mob instanceof Hoglin hoglin && hoglin.isBaby());
    }

    private void spawn(ServerLevel level, TrainVehicle car, int index) {
        var guard = Trainmod.SECURITY_GUARD.get().create(level, EntitySpawnReason.TRIGGERED);
        if (guard == null) return;
        guard.assign(index == 0);
        guard.snapTo(car.currentFrame(car.position()).world(SecurityGuard.post(guard.front())), car.getYRot(), 0);
        if (!level.addFreshEntity(guard)) return;
        guards[index] = guard;
        board(guard, car);
    }

    private static void board(SecurityGuard guard, TrainVehicle car) {
        guard.getNavigation().stop();
        guard.startRiding(car, true, true);
    }

    private static boolean deploy(ServerLevel level, TrainVehicle car, SecurityGuard guard, Vec3 target) {
        var frame = car.currentFrame(car.position());
        double side = Math.copySign(car.stockWidth() / 2 + guard.getBbWidth() / 2 + 0.25, frame.local(target).x);
        double along = SecurityGuard.post(guard.front()).z;
        for (double x : new double[]{side, -side}) {
            Vec3 point = frame.world(new Vec3(x, 0, along));
            BlockPos column = BlockPos.containing(point);
            for (int y : new int[]{0, 1, -1}) {
                var landing = DismountHelper.findSafeDismountLocation(guard.getType(), level, column.above(y), true);
                if (landing == null) continue;
                guard.stopRiding();
                guard.snapTo(landing);
                return true;
            }
        }
        return false;
    }

    void remove() {
        for (var guard : guards) {
            if (guard != null) guard.discard();
        }
    }

    void load(ValueInput input) { operator = input.read("SecurityOperator", UUIDUtil.CODEC).orElse(null); }

    void save(ValueOutput output) {
        if (operator != null) output.store("SecurityOperator", UUIDUtil.CODEC, operator);
    }

    static void protectFriendlies(ProjectileImpactEvent event) {
        if (event.getProjectile().entityTags().contains(SecurityGuard.GUARD_ARROW)
            && event.getRayTraceResult() instanceof EntityHitResult hit
            && (hit.getEntity() instanceof Player || hit.getEntity() instanceof Mob mob && !targetable(mob))) {
            event.setCanceled(true);
            event.getProjectile().discard();
        }
    }
}
