package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Trainmod.ID)
final class ClientWheelAudioSmokeTest {
    private static final boolean ENABLED = Boolean.getBoolean("trainmod.clientWheelAudioSmoke");
    private static final Set<SoundInstance> HEARD = new HashSet<>();
    private static final SoundEventListener LISTENER = (sound, event, range, engineLoaded) -> {
        if (sound.getIdentifier().getNamespace().equals(Trainmod.ID)) HEARD.add(sound);
    };
    private static int elapsed;
    private static int pass;
    private static int settling;
    private static int deadline;
    private static float peakSqueal;
    private static float slowSqueal;
    private static volatile UUID train;
    private static BlockPos turnout;
    private static volatile double exitZ;

    private ClientWheelAudioSmokeTest() {}

    @SubscribeEvent
    static void tick(ClientTickEvent.Post event) {
        if (!ENABLED) return;
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (server == null || client.player == null || client.level == null) return;
        elapsed++;
        if (elapsed == 30) {
            client.getSoundManager().addListener(LISTENER);
            startPass(client, 0);
        }
        if (deadline != 0 && elapsed >= deadline) {
            finish(client, false);
            return;
        }
        if (!(client.player.getVehicle() instanceof TrainVehicle car) || !car.getUUID().equals(train)) return;

        peakSqueal = Math.max(peakSqueal, (float) HEARD.stream()
            .filter(sound -> sound.getIdentifier().getPath().equals("flange_squeal"))
            .mapToDouble(SoundInstance::getVolume).max().orElse(0));
        boolean driving = settling == 0 && car.getZ() < exitZ;
        client.options.keyUp.setDown(driving);
        if (driving) return;
        if (++settling < 40) return;

        boolean rumbleEnded = HEARD.stream()
            .filter(sound -> sound.getIdentifier().getPath().equals("wheel_rumble"))
            .noneMatch(client.getSoundManager()::isActive);
        boolean usedBranch = car.getX() > turnout.getX() + 2;
        boolean sounds = heardImpact("wheel_frog") && heardImpact("wheel_switch")
            && heard("wheel_rumble") && rumbleEnded
            && usedBranch == (pass != 1);
        LogUtils.getLogger().info("Wheel audio pass {} used branch {}, heard {} with peak squeal {}", pass, usedBranch,
            HEARD.stream().map(sound -> sound.getIdentifier().getPath()).distinct().toList(), peakSqueal);
        if (pass == 0) slowSqueal = peakSqueal;
        if (!sounds || pass == 1 && peakSqueal > 0.008f || pass == 2 && peakSqueal < slowSqueal + 0.01f) {
            finish(client, false);
        } else if (pass == 2) {
            finish(client, true);
        } else {
            startPass(client, pass + 1);
        }
    }

    private static boolean heard(String name) {
        return HEARD.stream().anyMatch(sound -> sound.getIdentifier().getPath().equals(name));
    }

    private static boolean heardImpact(String name) {
        return HEARD.stream().anyMatch(instance -> instance.getIdentifier().getPath().equals(name)
            && instance.getSound() != null && instance.getSound().getLocation().getPath().startsWith(name + "_"));
    }

    private static void startPass(Minecraft client, int next) {
        pass = next;
        settling = 0;
        peakSqueal = 0;
        HEARD.clear();
        train = null;
        deadline = elapsed + 350;
        var server = client.getSingleplayerServer();
        var id = client.player.getUUID();
        server.execute(() -> setup(server.getPlayerList().getPlayer(id), next));
    }

    private static void setup(ServerPlayer player, int pass) {
        var level = player.level();
        if (player.getVehicle() instanceof TrainVehicle old) old.discard();
        var kind = TrackGeometry.Kind.TURNOUT_PARALLEL;
        if (turnout == null) {
            turnout = player.blockPosition().offset(7, 0, 2);
            RailwayGameTests.piece(level, turnout, kind, 0, true);
            CatenaryPowerGameTest.straightLine(level, turnout, -10, -1);
            for (var exit : new BlockPos[]{turnout, turnout.east(3)}) {
                CatenaryPowerGameTest.straightLine(level, exit, kind.parallelRun() + 1, 25);
            }
            var shape = kind.shape(0, true);
            for (var offset : shape.cells()) {
                var pos = turnout.offset(offset);
                level.setBlockAndUpdate(pos, level.getBlockState(pos).setValue(TrackBlock.CONDITION, TrackBlock.Condition.BALLASTED));
            }
        }
        level.setBlockAndUpdate(turnout.below(), (pass == 1 ? Blocks.STONE : Blocks.REDSTONE_BLOCK).defaultBlockState());
        ((TrackBlock.Turnout) level.getBlockState(turnout).getBlock()).refreshPower(level, turnout);
        var stock = pass == 0 ? TrainVehicle.Kind.BATTERY_SHUNTER : TrainVehicle.Kind.LOCOMOTIVE;
        var car = RailwayGameTests.vehicle(level, stock, turnout.north(5));
        var save = TagValueOutput.createWithContext(net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
        car.addAdditionalSaveData(save);
        save.putInt(pass == 0 ? "BatteryTicks" : "DieselTicks", 500);
        car.readAdditionalSaveData(TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), save.buildResult()));
        player.startRiding(car);
        if (stock.steppedThrottle()) RailwayGameTests.raiseThrottle(car, player, TrainControls.SPEED_STEPS);
        exitZ = turnout.getZ() + kind.parallelRun() + 2;
        train = car.getUUID();
    }

    private static void finish(Minecraft client, boolean passed) {
        client.options.keyUp.setDown(false);
        client.getSoundManager().removeListener(LISTENER);
        LogUtils.getLogger().info("TRAINMOD WHEEL AUDIO CLIENT {}", passed ? "PASSED" : "FAILED");
        client.stop();
    }
}
