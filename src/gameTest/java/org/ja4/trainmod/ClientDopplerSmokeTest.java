package org.ja4.trainmod;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
final class ClientDopplerSmokeTest {
    private static final boolean ENABLED = Boolean.getBoolean("trainmod.clientDopplerSmoke");
    private static SoundInstance horn;
    private static final SoundEventListener AUDIO = (sound, event, range, engineLoaded) -> {
        if (sound.getIdentifier().getNamespace().equals(Trainmod.ID)
            && sound.getIdentifier().getPath().equals("rs3_horn")) horn = sound;
    };
    private static volatile int engineId;
    private static int ticks;
    private static float approachingPitch = 1;
    private static float recedingPitch = 1;
    private static boolean finished;

    @SubscribeEvent
    static void tick(ClientTickEvent.Post event) {
        if (!ENABLED || finished) return;
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (server == null || client.player == null || client.level == null || client.gui.screen() != null) return;
        if (++ticks == 1) {
            if (!ClientConfig.dopplerAudio()) {
                LogUtils.getLogger().error("TRAINMOD DOPPLER CLIENT FAILED enable Train sound Doppler effect in Personal Settings");
                finish(client);
                return;
            }
            client.getSoundManager().addListener(AUDIO);
            var id = client.player.getUUID();
            server.execute(() -> prepare(server.getPlayerList().getPlayer(id)));
        }
        if (engineId != 0 && ticks < 145) {
            server.execute(() -> {
                if (server.overworld().getEntity(engineId) instanceof TrainVehicle engine
                    && engine.getControllingPassenger() instanceof ServerPlayer driver) {
                    engine.receiveControls(driver, (byte) (TrainControls.FORWARD | TrainControls.HORN));
                }
            });
        }
        if (horn != null && client.getSoundManager().isActive(horn)
            && client.level.getEntity(engineId) instanceof TrainVehicle engine && engine.getDeltaMovement().z > 0.4) {
            double offset = engine.getZ() - client.player.getZ();
            if (offset < -3) approachingPitch = Math.max(approachingPitch, horn.getPitch());
            if (offset > 3) recedingPitch = Math.min(recedingPitch, horn.getPitch());
        }
        if (ticks == 145) {
            boolean passed = approachingPitch > 1.015 && recedingPitch < 0.985;
            LogUtils.getLogger().info("TRAINMOD DOPPLER CLIENT {} horn pitch approaching {} and receding {}",
                passed ? "PASSED" : "FAILED", approachingPitch, recedingPitch);
            finish(client);
        }
    }

    private static void prepare(ServerPlayer listener) {
        var level = listener.level();
        var start = listener.blockPosition().offset(5, 0, -8);
        CatenaryPowerGameTest.straightLine(level, start, 0, 58);
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, start.south(2));
        engine.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        var cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "DopplerDriver"), false);
        var driver = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        level.getServer().getPlayerList().placeNewPlayer(connection, driver, cookie);
        driver.setPos(engine.position());
        if (!driver.startRiding(engine)) {
            LogUtils.getLogger().error("TRAINMOD DOPPLER CLIENT FAILED the test driver could not mount the locomotive");
        }
        RailwayGameTests.raiseThrottle(engine, driver, TrainControls.SPEED_STEPS);

        listener.setGameMode(GameType.SPECTATOR);
        var besideTrack = Vec3.atBottomCenterOf(start.east(4).south(24));
        listener.teleportTo(level, besideTrack.x, besideTrack.y, besideTrack.z, Set.of(), 90, 0, true);
        engineId = engine.getId();
    }

    private static void finish(Minecraft client) {
        finished = true;
        client.getSoundManager().removeListener(AUDIO);
        client.stop();
    }
}
