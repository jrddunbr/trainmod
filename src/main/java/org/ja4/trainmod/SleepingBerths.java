package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.player.CanContinueSleepingEvent;
import net.neoforged.neoforge.event.entity.player.PlayerWakeUpEvent;
import org.jspecify.annotations.Nullable;

public final class SleepingBerths {
    static final double LOWER_BASE = VehicleModels.DECK_HEIGHT;
    static final double UPPER_BASE = LOWER_BASE + 1.13;
    static final double UPPER_RAIL_HEIGHT = UPPER_BASE - 0.11;
    private static final BedBlock BED = (BedBlock) Blocks.BED.pick(DyeColor.RED);

    private record Sleeper(ServerPlayer player, Vec3 position, Vec3 carPosition, float yaw) {}

    private final @Nullable Sleeper[] berths = new Sleeper[2];

    public static boolean onLadder(Player player) {
        if (player.isPassenger() || player.isSleeping()) return false;
        return !player.level().getEntitiesOfClass(TrainVehicle.class, player.getBoundingBox().inflate(0.45), car -> {
            if (car.kind != TrainVehicle.Kind.SLEEPING_CAR || !car.isAlive()) return false;
            Vec3 feet = car.currentFrame(car.position()).local(player.position());
            return Math.abs(feet.x) <= 0.42 && feet.z >= -1.63 && feet.z <= -1.07
                && feet.y >= LOWER_BASE - 0.12 && feet.y <= UPPER_BASE + 0.49;
        }).isEmpty();
    }

    void use(TrainVehicle car, ServerPlayer player, boolean upper) {
        int index = upper ? 1 : 0;
        if (!player.isAlive() || player.isSpectator() || player.isSleeping()) return;
        if (!car.stationaryForTransfer(player.level())) {
            player.sendOverlayMessage(Component.translatable("message.trainmod.sleeping_car_moving"));
            return;
        }
        var previous = berths[index];
        if (previous != null && previous.player.isSleeping()) {
            player.sendOverlayMessage(Component.translatable("block.minecraft.bed.occupied"));
            return;
        }

        Vec3 berth = car.currentFrame(car.position()).world(new Vec3(0, (upper ? UPPER_BASE : LOWER_BASE) + 0.64, 0.59));
        var level = player.level();
        var anchor = BlockPos.containing(berth);
        var rule = BED.getBedRule(level, anchor);
        if (!rule.canSleep(level)) {
            player.sendOverlayMessage(rule.errorMessage().orElse(Component.translatable("message.trainmod.sleeping_car_unavailable")));
            return;
        }
        if (!level.getBlockState(anchor).getCollisionShape(level, anchor).isEmpty()
            || !level.noBlockCollision(player, player.getDimensions(Pose.SLEEPING).makeBoundingBox(berth))) {
            player.sendOverlayMessage(Component.translatable("block.minecraft.bed.obstructed"));
            return;
        }
        if (!player.isCreative() && !level.getEntitiesOfClass(Monster.class,
            AABB.ofSize(berth, 16, 10, 16), mob -> mob.isPreventingPlayerRest(level, player)).isEmpty()) {
            player.sendOverlayMessage(Component.translatable("block.minecraft.bed.not_safe"));
            return;
        }

        player.stopRiding();
        float yaw = car.getYRot();
        berths[index] = new Sleeper(player, berth, car.position(), yaw);
        player.setPose(Pose.SLEEPING);
        player.setSleepingPos(anchor);
        player.setDeltaMovement(Vec3.ZERO);
        player.setYBodyRot(yaw);
        player.connection.teleport(berth.x, berth.y, berth.z, yaw, 0);
        player.awardStat(Stats.SLEEP_IN_BED);
        player.resetStat(Stats.CUSTOM.get(Stats.TIME_SINCE_REST));
        level.updateSleepingPlayerList();
    }

    void tick(TrainVehicle car) {
        for (int i = 0; i < berths.length; i++) {
            var sleeper = berths[i];
            if (sleeper == null) continue;
            if (!sleeper.player.isSleeping() || sleeper.player.isRemoved() || sleeper.player.level() != car.level()) {
                berths[i] = null;
            } else if (!stationary(car, sleeper)
                || !BED.getBedRule(sleeper.player.level(), BlockPos.containing(sleeper.position)).canSleep(sleeper.player.level())) {
                sleeper.player.stopSleepInBed(true, true);
                berths[i] = null;
            }
        }
    }

    void wakeAll() {
        for (int i = 0; i < berths.length; i++) {
            var sleeper = berths[i];
            if (sleeper != null && sleeper.player.isSleeping()) sleeper.player.stopSleepInBed(true, true);
            berths[i] = null;
        }
    }

    private static boolean stationary(TrainVehicle car, Sleeper sleeper) {
        return car.stationaryForTransfer(sleeper.player.level()) && car.position().distanceToSqr(sleeper.carPosition) < 1e-6
            && car.getYRot() == sleeper.yaw;
    }

    boolean keepsSleeping(TrainVehicle car, Player player) {
        for (var sleeper : berths) {
            if (sleeper != null && sleeper.player == player && stationary(car, sleeper)
                && player.position().distanceToSqr(sleeper.position) < 0.25) return true;
        }
        return false;
    }

    static void continueSleeping(CanContinueSleepingEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        boolean onboard = !player.level().getEntitiesOfClass(TrainVehicle.class, player.getBoundingBox().inflate(2.5),
            car -> car.keepsSleeping(player)).isEmpty();
        if (onboard) event.setContinueSleeping(true);
    }

    boolean release(TrainVehicle car, ServerPlayer player) {
        for (int i = 0; i < berths.length; i++) {
            var sleeper = berths[i];
            if (sleeper == null || sleeper.player != player) continue;
            berths[i] = null;
            var frame = car.currentFrame(sleeper.carPosition);
            for (double side : new double[]{car.stockWidth() / 2 + 0.9, -car.stockWidth() / 2 - 0.9}) {
                var column = BlockPos.containing(frame.world(new Vec3(side, 0, 0)));
                for (int dy : new int[]{0, 1, -1}) {
                    var exit = DismountHelper.findSafeDismountLocation(player.getType(), player.level(), column.above(dy), true);
                    if (exit == null) continue;
                    player.setPos(exit);
                    return true;
                }
            }
            return true;
        }
        return false;
    }

    static void wake(PlayerWakeUpEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !player.isSleeping()) return;
        for (var car : player.level().getEntitiesOfClass(TrainVehicle.class, player.getBoundingBox().inflate(2.5))) {
            if (car.releaseBerth(player)) return;
        }
    }
}
