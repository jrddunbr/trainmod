package org.ja4.trainmod;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

final class RailwayCrewGameTest {
    static void securityCar(GameTestHelper test) {
        var level = test.getLevel();
        var car = parkedCar(test, TrainVehicle.Kind.SECURITY_CAR);
        var near = EntityTypes.HUSK.create(level, EntitySpawnReason.TRIGGERED);
        var piglin = EntityTypes.ZOMBIFIED_PIGLIN.create(level, EntitySpawnReason.TRIGGERED);
        var passive = EntityTypes.PIG.create(level, EntitySpawnReason.TRIGGERED);
        var behindWall = EntityTypes.HUSK.create(level, EntitySpawnReason.TRIGGERED);
        near.setNoAi(true);
        piglin.setNoAi(true);
        passive.setNoAi(true);
        near.setNoGravity(true);
        piglin.setNoGravity(true);
        passive.setNoGravity(true);
        near.snapTo(car.position().add(7, 0, 0));
        piglin.snapTo(car.position().add(-7, 0, 0));
        passive.snapTo(car.position().add(-5, 0, -4));
        level.addFreshEntity(near);
        level.addFreshEntity(piglin);
        level.addFreshEntity(passive);
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "SecurityOperator"), false);
        var operator = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, operator, cookie);
        operator.setGameMode(GameType.SURVIVAL);
        operator.snapTo(car.position().add(0, 0, 2.5));
        test.runAfterDelay(30, () -> {
            test.assertTrue(car.getPassengers().size() == 2 && car.getPassengers().stream().allMatch(
                rider -> rider instanceof SecurityGuard guard && guard.getMaxHealth() == 40), "The car carries two guards");
            test.assertTrue(near.getHealth() == near.getMaxHealth(), "Guards start inactive");
            car.interact(operator, InteractionHand.MAIN_HAND, new Vec3(0.4, 1, 0));
        });
        test.runAfterDelay(85, () -> {
            test.assertTrue(near.getHealth() < near.getMaxHealth() && car.getPassengers().size() == 2,
                "Active guards shoot a visible hostile mob from the car");
            test.assertTrue(piglin.getHealth() == piglin.getMaxHealth() && passive.getHealth() == passive.getMaxHealth(),
                "Guards ignore nearby passive animals and unprovoked neutral monsters");
            near.discard();
            piglin.snapTo(car.position().add(-14, 0, 0));
            piglin.setTarget(operator);
            test.assertTrue(piglin.getTarget() == operator, "The provoked piglin targets the operator");
        });
        test.runAfterDelay(145, () -> {
            test.assertTrue(piglin.getHealth() < piglin.getMaxHealth(),
                "A provoked neutral mob targeting the operator can be engaged beyond ten blocks");
            piglin.discard();
            var base = car.blockPosition();
            for (int x = -2; x <= 8; x++) {
                for (int z = -4; z <= 4; z++) level.setBlockAndUpdate(base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
            }
            for (int height = 0; height < 3; height++) {
                for (int z = -1; z <= 1; z++) level.setBlockAndUpdate(base.offset(3, height, z), Blocks.STONE.defaultBlockState());
            }
            behindWall.setNoAi(true);
            behindWall.snapTo(car.position().add(7, 0, 0));
            level.addFreshEntity(behindWall);
        });
        test.runAfterDelay(230, () -> {
            test.assertTrue(behindWall.getHealth() < behindWall.getMaxHealth(),
                "Guards walk around a wall until they can see and attack the mob");
            car.discard();
            behindWall.discard();
            passive.discard();
            level.getServer().getPlayerList().remove(operator);
            test.succeed();
        });
    }

    static void sleepingCar(GameTestHelper test) {
        var level = test.getLevel();
        var car = parkedCar(test, TrainVehicle.Kind.SLEEPING_CAR);
        var lower = test.makeMockServerPlayerInLevel();
        var upper = test.makeMockServerPlayerInLevel();
        var ladder = car.currentFrame(car.position()).world(new Vec3(0, SleepingBerths.LOWER_BASE + 0.25, -1.4));
        upper.snapTo(ladder);
        test.assertTrue(upper.onClimbable(), "The bunk ladder supports normal ladder climbing");
        lower.snapTo(car.position().add(1, 0, -0.5));
        upper.snapTo(car.position().add(-1, 0, -0.5));
        var clock = level.dimensionType().defaultClock().orElseThrow();
        var clockManager = level.clockManager();
        long previousTime = clockManager.getInstance(clock).totalTicks();
        clockManager.setTotalTicks(clock, 18000);
        level.updateSkyBrightness();
        car.interact(lower, InteractionHand.MAIN_HAND, new Vec3(0.45, SleepingBerths.LOWER_BASE + 0.45, 0));
        car.interact(upper, InteractionHand.MAIN_HAND, new Vec3(-0.45, SleepingBerths.UPPER_BASE + 0.45, 0));
        test.runAfterDelay(5, () -> {
            clockManager.setTotalTicks(clock, previousTime + 5);
            level.updateSkyBrightness();
            test.assertTrue(lower.isSleeping() && upper.isSleeping() && upper.getY() - lower.getY() > 1,
                "Both bunks remain occupied at the same time");
            car.discard();
            test.assertTrue(!lower.isSleeping() && !upper.isSleeping(), "Removing the car wakes its sleepers");
            lower.discard();
            upper.discard();
            test.succeed();
        });
    }

    private static TrainVehicle parkedCar(GameTestHelper test, TrainVehicle.Kind kind) {
        var level = test.getLevel();
        var car = new TrainVehicle(Trainmod.VEHICLES.get(kind).get(), level, kind);
        car.snapTo(Vec3.atBottomCenterOf(test.absolutePos(new BlockPos(20, 2, 20))));
        level.addFreshEntity(car);
        return car;
    }

    static void hostileProtection(GameTestHelper test) {
        var level = test.getLevel();
        var worker = Trainmod.TREECUTTERS_WORKER.get().create(level, EntitySpawnReason.TRIGGERED);
        var conductor = Trainmod.CONDUCTOR.get().create(level, EntitySpawnReason.TRIGGERED);
        var drowned = EntityTypes.DROWNED.create(level, EntitySpawnReason.TRIGGERED);
        var car = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.GONDOLA).get(), level, TrainVehicle.Kind.GONDOLA);
        var player = test.makeMockPlayer(GameType.SURVIVAL);
        var trident = new ThrownTrident(level, drowned, new ItemStack(Items.TRIDENT));

        drowned.setTarget(worker);
        test.assertTrue(drowned.getTarget() == null, "Drowned cannot target a railway worker");
        drowned.setTarget(conductor);
        test.assertTrue(drowned.getTarget() == null, "Drowned cannot target a conductor");
        drowned.setTarget(player);
        test.assertTrue(drowned.getTarget() == player, "Drowned can still target a player");

        test.assertTrue(!car.hurtServer(level, level.damageSources().trident(trident, drowned), 12)
            && !car.hurtServer(level, level.damageSources().trident(trident, player), 12)
            && !car.hurtServer(level, level.damageSources().mobAttack(drowned), 12)
            && !car.hurtServer(level, level.damageSources().lava(), 12)
            && car.isAlive() && car.getDamage() == 0, "Projectiles, hostile melee attacks, and lava cannot break a railcar");
        test.assertTrue(car.hurtServer(level, level.damageSources().playerAttack(player), 1) && car.getDamage() > 0,
            "A player can still damage a railcar with a direct attack");
        test.succeed();
    }
}
