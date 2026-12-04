package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Trainmod.ID)
final class ClientP5aSmokeTest {
    private static final boolean ENABLED = Boolean.getBoolean("trainmod.clientP5aSmoke");
    private static int elapsed;
    private static int ticks;
    private static double startZ;

    private ClientP5aSmokeTest() {}

    @SubscribeEvent
    static void tick(ClientTickEvent.Post event) {
        if (!ENABLED) return;
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (server == null || client.player == null || client.level == null) return;
        if (++elapsed > 250) {
            finish(client, false);
            return;
        }
        if (elapsed == 30) {
            var id = client.player.getUUID();
            server.execute(() -> setup(server.getPlayerList().getPlayer(id)));
        }
        if (!(client.player.getVehicle() instanceof TrainVehicle engine) || engine.kind != TrainVehicle.Kind.PRR_P5A) return;
        ticks++;
        if (ticks == 1) {
            startZ = engine.getZ();
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }

        boolean increase = ticks == 8 || ticks == 13 || ticks >= 31 && ticks <= 49 && (ticks - 31) % 3 == 0;
        client.options.keyRight.setDown(increase);
        client.options.keyLeft.setDown(ticks == 20);
        client.options.keyUp.setDown(ticks >= 54);
        if (ticks == 25 && !gauge(engine, 1)) {
            finish(client, false);
            return;
        }
        if (ticks == 88) {
            boolean passed = gauge(engine, P5a.SPEED_STEPS) && engine.getZ() - startZ > 10
                && engine.getDeltaMovement().horizontalDistance() > 0.5;
            if (passed) Screenshot.grab(client.gameDirectory, "prr-p5a.png", client.gameRenderer.mainRenderTarget(), 1,
                result -> LogUtils.getLogger().info("{}", result.getString()));
            else LogUtils.getLogger().error("P5a gauge {}, travel {}, velocity {}",
                engine.fuelGauges(), engine.getZ() - startZ, engine.getDeltaMovement());
            finish(client, passed);
        }
    }

    private static boolean gauge(TrainVehicle engine, int step) {
        return engine.fuelGauges().equals(java.util.List.of(new FuelGauges.Gauge(FuelGauges.Supply.SPEED, step)));
    }

    private static void finish(Minecraft client, boolean passed) {
        client.options.keyRight.setDown(false);
        client.options.keyLeft.setDown(false);
        client.options.keyUp.setDown(false);
        LogUtils.getLogger().info("TRAINMOD P5A CLIENT {} speed keys, gauge, and overhead traction", passed ? "PASSED" : "FAILED");
        client.stop();
    }

    private static void setup(ServerPlayer player) {
        var level = player.level();
        var root = player.blockPosition().offset(5, 0, -2);
        CatenaryPowerGameTest.straightLine(level, root, 0, 30);
        for (int z : new int[]{0, 15, 30}) CatenaryPowerGameTest.gantry(level, root.south(z));
        CatenaryPowerGameTest.installBank(level, root.south(8).west(3), Direction.EAST).energy.set(10000);
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.PRR_P5A, root.south(4));
        engine.setRailcarIdentity(new RailcarIdentity("Pennsylvania Railroad", "PRR", "4731"));
        Vec3 start = engine.position().add(1, 0, 0);
        player.teleportTo(level, start.x, start.y, start.z, java.util.Set.of(), 58, 13, true);
        engine.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.4, 1, 0));
    }
}
