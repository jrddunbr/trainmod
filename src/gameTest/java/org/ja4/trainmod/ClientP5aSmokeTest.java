package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.sound.PlayStreamingSourceEvent;

@EventBusSubscriber(modid = Trainmod.ID)
final class ClientP5aSmokeTest {
    private static final boolean ENABLED = Boolean.getBoolean("trainmod.clientP5aSmoke");
    private static final ConcurrentLinkedQueue<SoundInstance> MOTOR_STREAMS = new ConcurrentLinkedQueue<>();
    private static int elapsed;
    private static int ticks;
    private static double startZ;
    private static boolean soundedBetweenSteps;

    private ClientP5aSmokeTest() {}

    @SubscribeEvent
    static void streaming(PlayStreamingSourceEvent event) {
        if (ENABLED && event.getSound().getIdentifier().equals(TrainAudio.MOTOR_ID)) MOTOR_STREAMS.add(event.getSound());
    }

    @SubscribeEvent
    static void tick(ClientTickEvent.Post event) {
        if (!ENABLED) return;
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (server == null || client.player == null || client.level == null) return;
        if (++elapsed > 410) {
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
        client.options.keyUp.setDown(ticks >= 54 && ticks <= 233);
        if (ticks == 25 && (!gauge(engine, 1) || !MOTOR_STREAMS.isEmpty())) {
            finish(client, false);
            return;
        }
        var motor = MOTOR_STREAMS.peek();
        double speedStep = engine.getDeltaMovement().length() * TrainControls.SPEED_STEPS / P5a.TOP_SPEED;
        if (motor != null && Math.abs(speedStep - Math.rint(speedStep)) > 0.1 && client.getSoundManager().isActive(motor)) {
            soundedBetweenSteps = true;
        }
        if (ticks == 233) {
            boolean passed = gauge(engine, TrainControls.SPEED_STEPS) && engine.getZ() - startZ > 10
                && engine.getDeltaMovement().horizontalDistance() > 1.05
                && soundedBetweenSteps && MOTOR_STREAMS.size() == 1 && motor != null
                && client.getSoundManager().isActive(motor) && Math.abs(motor.getVolume() - 0.30f) < 1e-6
                && Math.abs(motor.getPitch() - 1) < 1e-6;
            if (passed) Screenshot.grab(client.gameDirectory, "prr-p5a.png", client.gameRenderer.mainRenderTarget(), 1,
                result -> LogUtils.getLogger().info("{}", result.getString()));
            else {
                LogUtils.getLogger().error("P5a gauge {}, travel {}, velocity {}, motor streams {}, sounded between steps {}",
                    engine.fuelGauges(), engine.getZ() - startZ, engine.getDeltaMovement(), MOTOR_STREAMS.size(), soundedBetweenSteps);
                finish(client, false);
            }
        }
        if (ticks == 350) {
            finish(client, engine.getDeltaMovement().lengthSqr() < 1e-6
                && MOTOR_STREAMS.size() == 1 && MOTOR_STREAMS.stream().noneMatch(client.getSoundManager()::isActive));
        }
    }

    private static boolean gauge(TrainVehicle engine, int step) {
        return engine.fuelGauges().equals(java.util.List.of(new FuelGauges.Gauge(FuelGauges.Supply.SPEED, step)));
    }

    private static void finish(Minecraft client, boolean passed) {
        client.options.keyRight.setDown(false);
        client.options.keyLeft.setDown(false);
        client.options.keyUp.setDown(false);
        LogUtils.getLogger().info("P5a traction sound check observed {} streams, sounded between steps {}", MOTOR_STREAMS.size(), soundedBetweenSteps);
        LogUtils.getLogger().info("TRAINMOD P5A CLIENT {} speed keys, gauge, and overhead traction", passed ? "PASSED" : "FAILED");
        client.stop();
    }

    private static void setup(ServerPlayer player) {
        var level = player.level();
        var root = player.blockPosition().offset(5, 0, -2);
        CatenaryPowerGameTest.straightLine(level, root, 0, 165);
        for (int z = 0; z <= 165; z += 15) CatenaryPowerGameTest.gantry(level, root.south(z));
        CatenaryPowerGameTest.installBank(level, root.south(8).west(3), Direction.EAST).energy.set(24000);
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.PRR_P5A, root.south(4));
        engine.setRailcarIdentity(new RailcarIdentity("Pennsylvania Railroad", "PRR", "4731"));
        Vec3 start = engine.position().add(1, 0, 0);
        player.teleportTo(level, start.x, start.y, start.z, java.util.Set.of(), 58, 13, true);
        engine.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.4, 1, 0));
    }
}
