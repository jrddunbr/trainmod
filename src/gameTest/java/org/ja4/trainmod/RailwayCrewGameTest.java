package org.ja4.trainmod;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.projectile.arrow.ThrownTrident;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;

final class RailwayCrewGameTest {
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
