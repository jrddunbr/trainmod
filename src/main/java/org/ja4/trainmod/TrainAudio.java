package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.ConstantFloat;

final class TrainAudio {
    private record Key(TrainVehicle vehicle, boolean horn) {}

    static final Identifier MOTOR_ID = Identifier.fromNamespaceAndPath(Trainmod.ID, "traction_motor");
    private static final int MOTOR_RANGE = 32;
    private static final int MAX_MOTORS = 4;
    private static final Map<Key, Loop> LOOPS = new HashMap<>();
    private static final Map<TrainVehicle, Motor> MOTORS = new HashMap<>();

    static void update(Minecraft client) {
        LOOPS.entrySet().removeIf(entry -> {
            Key key = entry.getKey();
            if (audible(client, key) && !entry.getValue().isStopped()) return false;
            entry.getValue().end();
            return true;
        });
        var candidates = new ArrayList<TrainVehicle>();
        if (client.level != null && client.player != null) {
            for (var entity : client.level.entitiesForRendering()) {
                if (entity instanceof TrainVehicle vehicle && vehicle.kind.powered
                    && vehicle.kind != TrainVehicle.Kind.TUNNEL_BORE && vehicle.isAlive()) {
                    startIfNeeded(client, new Key(vehicle, true));
                    startIfNeeded(client, new Key(vehicle, false));
                    if (vehicle.kind.electricTopSpeed() > 0
                        && nearby(client, vehicle, MOTOR_RANGE) && (moving(vehicle) || MOTORS.containsKey(vehicle))) {
                        candidates.add(vehicle);
                    }
                }
            }
            candidates.sort(Comparator.comparingDouble(vehicle -> vehicle.distanceToSqr(client.player)));
        }
        // The streaming pool is shared with music and other long sounds.
        var selected = candidates.subList(0, Math.min(MAX_MOTORS, candidates.size()));
        var sounds = client.getSoundManager();
        MOTORS.entrySet().removeIf(entry -> {
            var motor = entry.getValue();
            if (selected.contains(entry.getKey()) && !motor.isStopped() && sounds.isActive(motor)) return false;
            motor.end();
            sounds.stop(motor);
            return true;
        });
        for (var vehicle : selected) {
            if (!moving(vehicle) || MOTORS.containsKey(vehicle) || !TractionMotorStream.available()) continue;
            var motor = new Motor(vehicle);
            if (sounds.play(motor) != SoundEngine.PlayResult.NOT_STARTED) MOTORS.put(vehicle, motor);
        }
    }

    private static boolean moving(TrainVehicle vehicle) {
        return vehicle.getDeltaMovement().lengthSqr() > 1e-6;
    }

    private static boolean audible(Minecraft client, Key key) {
        return nearby(client, key.vehicle, 40)
            && (key.horn ? key.vehicle.hornActive() : key.vehicle.bellActive());
    }

    private static boolean nearby(Minecraft client, TrainVehicle vehicle, int range) {
        return client.player != null && vehicle.level() == client.level && vehicle.isAlive()
            && vehicle.distanceToSqr(client.player) < range * range;
    }

    private static void startIfNeeded(Minecraft client, Key key) {
        if (!audible(client, key) || LOOPS.containsKey(key)) return;
        SoundEvent event = key.horn ? key.vehicle.kind.steam()
            ? Trainmod.WHISTLE.get() : Trainmod.HORN.get() : Trainmod.BELL.get();
        var loop = new Loop(key.vehicle, event, key.horn ? 1.8f : 1.2f);
        LOOPS.put(key, loop);
        client.getSoundManager().play(loop);
    }

    private static final class Motor extends Loop {
        private static final Sound SYNTHESIZED = new Sound(MOTOR_ID, ConstantFloat.of(1), ConstantFloat.of(1),
            1, Sound.Type.FILE, true, false, MOTOR_RANGE);
        private static final WeighedSoundEvents EVENT = new WeighedSoundEvents(MOTOR_ID, "subtitles.trainmod.traction_motor");
        private final double topSpeed;
        private volatile double speed;
        private int idleTicks;

        Motor(TrainVehicle vehicle) {
            super(vehicle, SoundEvent.createVariableRangeEvent(MOTOR_ID), 0.30f);
            topSpeed = vehicle.kind.electricTopSpeed();
            speed = Math.min(1, vehicle.getDeltaMovement().length() / topSpeed);
        }

        @Override
        public WeighedSoundEvents getOrResolve(SoundManager manager) {
            // The stream supplies PCM directly, so there is no file for the sound registry to resolve.
            sound = SYNTHESIZED;
            soundEvent = EVENT;
            return EVENT;
        }

        @Override
        public CompletableFuture<AudioStream> getStream(SoundBufferLibrary buffers, Sound sound, boolean looping) {
            return CompletableFuture.completedFuture(new TractionMotorStream(() -> speed));
        }

        @Override
        public void tick() {
            super.tick();
            if (moving(vehicle)) {
                speed = Math.min(1, vehicle.getDeltaMovement().length() / topSpeed);
                idleTicks = 0;
            } else {
                speed = 0;
                // Let the queued audio and the motor's fade finish after the train stops.
                if (++idleTicks >= 10) stop();
            }
        }
    }

    private static class Loop extends AbstractTickableSoundInstance {
        final TrainVehicle vehicle;

        Loop(TrainVehicle vehicle, SoundEvent event, float volume) {
            super(event, SoundSource.NEUTRAL, RandomSource.create());
            this.vehicle = vehicle;
            this.volume = volume;
            looping = true;
            followVehicle();
        }

        @Override
        public void tick() {
            if (vehicle.isAlive()) followVehicle();
            else stop();
        }

        private void followVehicle() {
            x = vehicle.getX();
            y = vehicle.getY();
            z = vehicle.getZ();
        }

        void end() { stop(); }
    }
}
