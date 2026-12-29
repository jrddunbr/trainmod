package org.ja4.trainmod;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundBufferLibrary;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.util.valueproviders.ConstantFloat;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class TrainAudio {
    private record Key(TrainVehicle vehicle, boolean horn) {}
    private record RunningKey(TrainVehicle vehicle, boolean squeal) {}
    private record Listener(Entity camera, Vec3 position, Vec3 motion) {}

    static final Identifier MOTOR_ID = Identifier.fromNamespaceAndPath(Trainmod.ID, "traction_motor");
    private static final int MOTOR_RANGE = 32;
    private static final int MAX_MOTORS = 4;
    private static final int DIESEL_RANGE = 32;
    private static final int MAX_AUTOMATIC_DIESELS = 4;
    private static final int RUNNING_RANGE = 24;
    private static final int MAX_RUNNING_VEHICLES = 12;
    private static final Map<Key, Loop> LOOPS = new HashMap<>();
    private static final Map<TrainVehicle, Motor> MOTORS = new HashMap<>();
    private static final Map<RunningKey, RunningLoop> RUNNING = new HashMap<>();

    private static @Nullable Listener listener;
    private static @Nullable DieselEngine dieselCab;
    private static final Map<TrainVehicle, DieselEngine> AUTOMATIC_DIESELS = new HashMap<>();

    static void update(Minecraft client) {
        listener = sampleListener(client, listener);
        TrainVehicle cab = client.player != null && client.player.getVehicle() instanceof TrainVehicle vehicle
            && (vehicle.kind == TrainVehicle.Kind.LOCOMOTIVE || vehicle.kind == TrainVehicle.Kind.TUNNEL_BORE)
            && vehicle.isAlive() ? vehicle : null;
        updateDieselCab(client, cab);
        LOOPS.entrySet().removeIf(entry -> {
            Key key = entry.getKey();
            if (audible(client, key) && !entry.getValue().isStopped()) return false;
            entry.getValue().end();
            return true;
        });
        var candidates = new ArrayList<TrainVehicle>();
        var rolling = new ArrayList<TrainVehicle>();
        var diesels = new ArrayList<TrainVehicle>();
        if (client.level != null && client.player != null) {
            for (var entity : client.level.entitiesForRendering()) {
                if (!(entity instanceof TrainVehicle vehicle) || !vehicle.isAlive()) continue;
                if (nearby(client, vehicle, RUNNING_RANGE) && moving(vehicle)) rolling.add(vehicle);
                if (vehicle != cab && vehicle.kind == TrainVehicle.Kind.LOCOMOTIVE
                    && vehicle.dieselServiceStarted() >= 0 && nearby(client, vehicle, DIESEL_RANGE)) diesels.add(vehicle);
                if (vehicle.kind.powered && vehicle.kind != TrainVehicle.Kind.TUNNEL_BORE) {
                    startIfNeeded(client, new Key(vehicle, true));
                    startIfNeeded(client, new Key(vehicle, false));
                    if (vehicle.kind.electricTopSpeed() > 0
                        && nearby(client, vehicle, MOTOR_RANGE) && (moving(vehicle) || MOTORS.containsKey(vehicle))) {
                        candidates.add(vehicle);
                    }
                } else if (vehicle.crossingHornActive()) {
                    startIfNeeded(client, new Key(vehicle, true));
                }
            }
            candidates.sort(Comparator.comparingDouble(vehicle -> vehicle.distanceToSqr(client.player)));
            rolling.sort(Comparator.comparingDouble(vehicle -> vehicle.distanceToSqr(client.player)));
            diesels.sort(Comparator.comparingDouble(vehicle -> vehicle.distanceToSqr(client.player)));
        }
        updateRunning(client, rolling.subList(0, Math.min(MAX_RUNNING_VEHICLES, rolling.size())));
        updateAutomaticDiesels(client, diesels.subList(0, Math.min(MAX_AUTOMATIC_DIESELS, diesels.size())));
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

    private static void updateDieselCab(Minecraft client, @Nullable TrainVehicle locomotive) {
        var current = dieselCab;
        if (current != null && current.vehicle == locomotive) {
            current.updateMotion();
            return;
        }
        var sounds = client.getSoundManager();
        if (current != null) sounds.stop(current);
        dieselCab = locomotive == null ? null : new DieselEngine(locomotive, client.getResourceManager(), -1, 0);
        if (dieselCab != null) sounds.play(dieselCab);
    }

    private static void updateAutomaticDiesels(Minecraft client, List<TrainVehicle> selected) {
        var sounds = client.getSoundManager();
        AUTOMATIC_DIESELS.entrySet().removeIf(entry -> {
            var vehicle = entry.getKey();
            var engine = entry.getValue();
            if (selected.contains(vehicle) && engine.serviceStarted == vehicle.dieselServiceStarted()
                && !engine.isStopped() && sounds.isActive(engine)) return false;
            engine.end();
            sounds.stop(engine);
            return true;
        });
        for (var vehicle : selected) {
            var engine = AUTOMATIC_DIESELS.get(vehicle);
            if (engine != null) {
                engine.updateMotion();
                continue;
            }
            long started = vehicle.dieselServiceStarted();
            long elapsed = Math.max(0, vehicle.level().getGameTime() - started);
            engine = new DieselEngine(vehicle, client.getResourceManager(), started, elapsed);
            if (sounds.play(engine) != SoundEngine.PlayResult.NOT_STARTED) AUTOMATIC_DIESELS.put(vehicle, engine);
        }
    }

    private static final class DieselEngine extends Loop {
        private static final SoundEvent EVENT =
            SoundEvent.createVariableRangeEvent(Identifier.fromNamespaceAndPath(Trainmod.ID, "diesel_engine"));
        private final ResourceProvider resources;
        private final AtomicBoolean departure = new AtomicBoolean();
        private final long serviceStarted;
        private final long elapsedTicks;
        private final boolean cab;
        private boolean rolling;

        DieselEngine(TrainVehicle vehicle, ResourceProvider resources, long serviceStarted, long elapsedTicks) {
            super(vehicle, EVENT, serviceStarted < 0 ? 1 : 0.8f);
            this.resources = resources;
            this.serviceStarted = serviceStarted;
            this.elapsedTicks = elapsedTicks;
            cab = serviceStarted < 0;
            looping = false;
            if (cab) {
                attenuation = Attenuation.NONE;
                relative = true;
                x = y = z = 0;
            }
            rolling = moving(vehicle);
            // The first movement packet can arrive together with the start of automatic service.
            if (!cab && elapsedTicks <= 5 && rolling) departure.set(true);
        }

        void updateMotion() {
            boolean moving = moving(vehicle);
            if (moving && !rolling) departure.set(true);
            rolling = moving;
        }

        @Override
        public void tick() {
            if (!cab) super.tick();
        }

        @Override
        public float getPitch() { return cab ? 1 : super.getPitch(); }

        @Override
        public CompletableFuture<AudioStream> getStream(SoundBufferLibrary buffers, Sound sound, boolean looping) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return DieselEngineStream.open(resources, !cab, elapsedTicks, () -> departure.getAndSet(false));
                } catch (IOException exception) {
                    throw new CompletionException(exception);
                }
            }, Util.nonCriticalIoPool());
        }
    }

    private static @Nullable Listener sampleListener(Minecraft client, @Nullable Listener previous) {
        var player = client.player;
        var camera = client.getCameraEntity();
        if (!ClientConfig.dopplerAudio() || client.level == null || player == null || camera == null
            || player.getRootVehicle() instanceof TrainVehicle || camera.getRootVehicle() instanceof TrainVehicle) return null;
        if (!client.level.getEntitiesOfClass(TrainVehicle.class, player.getBoundingBox().inflate(0.1),
            car -> car.coachDeck != null && car.coachDeck.supports(car, player)).isEmpty()) return null;

        Vec3 position = client.gameRenderer.mainCamera().position();
        Vec3 movement = previous != null && previous.camera() == camera ? position.subtract(previous.position()) : Vec3.ZERO;
        // Discard jumps caused by teleports or camera changes.
        return new Listener(camera, position, movement.lengthSqr() <= 9 ? movement : Vec3.ZERO);
    }

    private static void updateRunning(Minecraft client, List<TrainVehicle> selected) {
        var sounds = client.getSoundManager();
        RUNNING.entrySet().removeIf(entry -> {
            var loop = entry.getValue();
            if (nearby(client, loop.vehicle, RUNNING_RANGE) && sounds.isActive(loop) && !loop.isStopped()) {
                loop.selected = selected.contains(loop.vehicle);
                return false;
            }
            loop.end();
            sounds.stop(loop);
            return true;
        });
        for (var vehicle : selected) {
            startRunning(sounds, new RunningKey(vehicle, false));
            if (vehicle.flangeLoad() > 0) startRunning(sounds, new RunningKey(vehicle, true));
        }
    }

    private static void startRunning(SoundManager sounds, RunningKey key) {
        if (RUNNING.containsKey(key) || RunningLoop.gain(key.vehicle, key.squeal) < 0.003f) return;
        var loop = new RunningLoop(key);
        if (sounds.play(loop) != SoundEngine.PlayResult.NOT_STARTED) RUNNING.put(key, loop);
    }

    private static boolean moving(TrainVehicle vehicle) {
        return vehicle.getDeltaMovement().lengthSqr() > 1e-6;
    }

    private static boolean audible(Minecraft client, Key key) {
        if (key.horn && key.vehicle.crossingHornActive()) return nearby(client, key.vehicle, CrossingHorn.AUDIBLE_RANGE);
        return nearby(client, key.vehicle, 40) && (key.horn ? key.vehicle.hornActive() : key.vehicle.bellActive());
    }

    private static boolean nearby(Minecraft client, TrainVehicle vehicle, int range) {
        return client.player != null && vehicle.level() == client.level && vehicle.isAlive()
            && vehicle.distanceToSqr(client.player) < range * range;
    }

    private static void startIfNeeded(Minecraft client, Key key) {
        if (!audible(client, key) || LOOPS.containsKey(key)) return;
        SoundEvent event = key.horn ? key.vehicle.kind.steam()
            ? Trainmod.WHISTLE.get() : Trainmod.HORN.get() : Trainmod.BELL.get();
        // Above one, the sound engine caps the gain but still extends the attenuation distance.
        float volume = key.horn ? (key.vehicle.crossingHornActive() ? CrossingHorn.AUDIBLE_RANGE / 16f : 1.8f) : 1.2f;
        var loop = new Loop(key.vehicle, event, volume);
        LOOPS.put(key, loop);
        client.getSoundManager().play(loop);
    }

    private static final class RunningLoop extends Loop {
        private final boolean squeal;
        private boolean selected = true;

        RunningLoop(RunningKey key) {
            super(key.vehicle, key.squeal ? Trainmod.FLANGE_SQUEAL.get() : Trainmod.WHEEL_RUMBLE.get(), 0.003f);
            squeal = key.squeal;
        }

        static float gain(TrainVehicle vehicle, boolean squeal) {
            float speed = (float) vehicle.getDeltaMovement().length();
            if (squeal) return 0.12f * vehicle.flangeLoad() * Math.clamp((speed - 0.06f) / 0.12f, 0, 1);
            float rolling = Math.clamp((speed - 0.008f) / 0.48f, 0, 1);
            float boost = Math.clamp((speed - 0.18f) / 0.30f, 0, 1);
            float easedBoost = boost * boost * (3 - 2 * boost);
            return 0.12f * rolling * (1 + 0.30f * easedBoost);
        }

        @Override
        public void tick() {
            super.tick();
            float target = selected ? gain(vehicle, squeal) : 0;
            volume += (target - volume) * (target > volume ? 0.28f : 0.20f);
            float speed = (float) Math.clamp(vehicle.getDeltaMovement().length() / P5a.TOP_SPEED, 0, 1);
            float pitchTarget = squeal ? 0.84f + 0.22f * speed + 0.12f * vehicle.flangeLoad() : 0.66f + 0.62f * speed;
            pitch += (pitchTarget - pitch) * 0.24f;
            if (target < 0.002f && volume < 0.002f) stop();
        }
    }

    private static final class Motor extends Loop {
        private static final Sound SYNTHESIZED = new Sound(MOTOR_ID, ConstantFloat.of(1), ConstantFloat.of(1),
            1, Sound.Type.FILE, true, false, MOTOR_RANGE);
        private static final WeighedSoundEvents EVENT = new WeighedSoundEvents(
            net.minecraft.network.chat.Component.translatable("subtitles.trainmod.traction_motor"));
        private final double topSpeed;
        private volatile double speed;
        private int idleTicks;

        Motor(TrainVehicle vehicle) {
            super(vehicle, SoundEvent.createVariableRangeEvent(MOTOR_ID), 0.30f);
            topSpeed = vehicle.kind.electricTopSpeed();
            speed = Math.min(1, vehicle.getDeltaMovement().length() / topSpeed);
        }

        @Override
        public boolean resolveAndSelectSound(SoundManager manager) {
            // The stream supplies PCM directly, so there is no file for the sound registry to resolve.
            sound = SYNTHESIZED;
            soundEvent = EVENT;
            return true;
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
        private float dopplerPitch;

        Loop(TrainVehicle vehicle, SoundEvent event, float volume) {
            super(event, SoundSource.NEUTRAL, RandomSource.create());
            this.vehicle = vehicle;
            this.volume = volume;
            looping = true;
            followVehicle();
            dopplerPitch = targetDopplerPitch();
        }

        @Override
        public void tick() {
            if (!vehicle.isAlive()) {
                stop();
                return;
            }
            followVehicle();
            dopplerPitch = listener == null ? 1 : Mth.lerp(0.35f, dopplerPitch, targetDopplerPitch());
        }

        @Override
        public float getPitch() {
            return super.getPitch() * dopplerPitch;
        }

        private float targetDopplerPitch() {
            var current = listener;
            return current == null ? 1 : TrainDoppler.pitch(current.position().subtract(vehicle.position()),
                vehicle.getDeltaMovement(), current.motion());
        }

        private void followVehicle() {
            x = vehicle.getX();
            y = vehicle.getY();
            z = vehicle.getZ();
        }

        void end() { stop(); }
    }
}
