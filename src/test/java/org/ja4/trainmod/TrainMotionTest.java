package org.ja4.trainmod;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class TrainMotionTest {
    @Test
    void trainDopplerUsesTheMotionAlongTheLineToTheListener() {
        var approaching = new Vec3(0, 0, 1.12);
        var along = new Vec3(0, 0, 20);
        var across = new Vec3(20, 0, 0);
        assertEquals(1.06987, TrainDoppler.pitch(along, approaching, Vec3.ZERO), 0.0001);
        assertEquals(0.93870, TrainDoppler.pitch(along.scale(-1), approaching, Vec3.ZERO), 0.0001);
        assertEquals(1, TrainDoppler.pitch(across, approaching, Vec3.ZERO), 0.0001);
        assertEquals(1, TrainDoppler.pitch(along, approaching, approaching), 0.0001);
        assertTrue(TrainDoppler.pitch(along, Vec3.ZERO, approaching) < 1);
    }

    @Test
    void poweredTrainsHaveHigherSpeedLimitsWhileTheBoreKeepsItsLimits() {
        assertEquals(0.48, TrainVehicle.Kind.LOCOMOTIVE.drivenTopSpeed(true));
        assertEquals(0.48, TrainVehicle.Kind.LOCOMOTIVE.drivenTopSpeed(false));
        for (var kind : new TrainVehicle.Kind[]{TrainVehicle.Kind.STEAM_LOCOMOTIVE, TrainVehicle.Kind.MODEL_60}) {
            assertEquals(0.48, kind.drivenTopSpeed(true));
            assertEquals(0.28, kind.drivenTopSpeed(false));
        }
        assertEquals(0.48, TrainVehicle.Kind.ELECTRIC_SHUNTER.drivenTopSpeed(true));
        assertEquals(0.24, TrainVehicle.Kind.BATTERY_SHUNTER.drivenTopSpeed(true));
        assertEquals(1.12, TrainVehicle.Kind.PRR_P5A.drivenTopSpeed(true));
        assertEquals(0.56 * 4 / 3, TrainVehicle.Kind.TROLLEY.drivenTopSpeed(true));
        assertEquals(0.24, TrainVehicle.Kind.TUNNEL_BORE.drivenTopSpeed(true));
        assertEquals(0.14, TrainVehicle.Kind.TUNNEL_BORE.drivenTopSpeed(false));
    }

    @Test
    void longerTurnoutsAndCrossoversPermitHigherSpeeds() {
        var shortSwitch = TrackGeometry.Kind.TURNOUT_PARALLEL.shape(0, false).routes();
        var longSwitch = TrackGeometry.Kind.TURNOUT_PARALLEL_LONG.shape(0, false).routes();
        var shortCrossover = TrackGeometry.Kind.SCISSORS.shape(0, false).routes();
        var mediumCrossover = TrackGeometry.Kind.SCISSORS_MEDIUM.shape(0, false).routes();
        var longCrossover = TrackGeometry.Kind.SCISSORS_LONG.shape(0, false).routes();
        assertEquals(0, shortSwitch.getFirst().horizontalBend().peakCurvature());
        assertEquals(0, shortCrossover.get(1).horizontalBend().peakCurvature());
        assertTrue(TrolleyOperation.turnoutSpeed(longSwitch.get(1).horizontalBend())
            > TrolleyOperation.turnoutSpeed(shortSwitch.get(1).horizontalBend()));
        for (int route : new int[]{2, 3}) {
            var bend = shortCrossover.get(route).horizontalBend();
            double speed = TrolleyOperation.turnoutSpeed(bend);
            double mediumSpeed = TrolleyOperation.turnoutSpeed(mediumCrossover.get(route).horizontalBend());
            assertTrue(speed < mediumSpeed);
            assertTrue(mediumSpeed < TrolleyOperation.turnoutSpeed(longCrossover.get(route).horizontalBend()));
            assertEquals(9.80665, Math.pow(speed * 20, 2) * bend.peakCurvature(), 1e-8);
            assertTrue(bend.start() > 0 && bend.end() < shortCrossover.get(route).length);
        }
    }

    @Test
    void turnoutBrakingReachesCrossingSpeedBeforeTheTrainEntersTheBend() {
        var path = TrackGeometry.Kind.SCISSORS.shape(0, false).routes().get(2);
        double crossingSpeed = TrolleyOperation.turnoutSpeed(path.horizontalBend());
        double speed = TrainVehicle.TROLLEY_TOP_SPEED;
        double distance = 70;
        for (int tick = 0; distance > 0 && tick < 400; tick++) {
            double permitted = TrolleyOperation.turnoutApproachSpeed(crossingSpeed, distance);
            double next = Math.min(speed, permitted);
            assertTrue(speed - next <= 0.004501, "Service braking stays gradual on approach");
            if (next >= distance) assertEquals(crossingSpeed, next, 1e-8);
            distance -= next;
            speed = next;
        }
        assertTrue(distance <= 0, "The train enters the bend");
    }

    @Test
    void steadyMotionContinuesWhenPositionUpdatesArriveInBursts() {
        var motion = new TrainMotion();
        Vec3 position = Vec3.ZERO;
        Vec3 velocity = new Vec3(0, 0, 0.24);
        Vec3 authority = Vec3.ZERO;
        for (int tick = 0; tick < 60; tick++) {
            authority = authority.add(velocity);
            if (tick % 6 != 2 && tick % 6 != 3) motion.sample(authority);
            Vec3 next = motion.step(position, velocity);
            if (tick > 12) assertEquals(0.24, next.z - position.z, 0.003, "A short packet gap cannot pause the train");
            position = next;
        }
        assertEquals(authority.z, position.z, 0.003);
    }

    @Test
    void aCorrectedPositionConvergesWithoutJumpingOrChangingTheReportedSpeed() {
        var motion = new TrainMotion();
        Vec3 position = Vec3.ZERO;
        Vec3 authority = Vec3.ZERO;
        Vec3 velocity = new Vec3(0, 0, 0.24);
        for (int tick = 0; tick < 60; tick++) {
            authority = authority.add(velocity);
            if (tick == 20) authority = authority.add(0, 0, 0.85);
            motion.sample(authority);
            Vec3 next = motion.step(position, velocity);
            assertTrue(next.z - position.z <= velocity.z + 0.400001, "A network correction stays within the movement adjustment limit");
            if (tick == 26) assertEquals(authority.z, next.z, 0.03, "A large position error closes within a few ticks");
            position = next;
        }
        assertEquals(authority.z, position.z, 0.003);
        motion.sample(authority);
        for (int tick = 0; tick < 20; tick++) position = motion.step(position, Vec3.ZERO);
        assertEquals(authority.z, position.z, 0.003, "Stopped trains settle at their server position");
    }

    @Test
    void predictionIsLimitedDuringAnExtendedGapAndResumesInReverse() {
        var motion = new TrainMotion();
        Vec3 position = Vec3.ZERO;
        Vec3 velocity = new Vec3(0, 0, 0.24);
        motion.sample(position);
        for (int tick = 0; tick < 25; tick++) position = motion.step(position, velocity);
        assertEquals(0, position.z, 1e-6, "After a long packet gap the train settles at its last server position");

        Vec3 authority = position;
        Vec3 reverse = new Vec3(0, 0, -0.14);
        for (int tick = 0; tick < 40; tick++) {
            authority = authority.add(reverse);
            motion.sample(authority);
            position = motion.step(position, reverse);
        }
        assertEquals(authority.z, position.z, 0.003);
    }

    @Test
    void positionCorrectionGrowsQuadraticallyAndSettlesWithoutOvershoot() {
        var motion = new TrainMotion();
        motion.sample(Vec3.ZERO);
        var near = new Vec3(0.02, 0, 0);
        var medium = new Vec3(0.18, 0, 0.24);
        var far = medium.scale(2);
        assertTrue(motion.step(far, Vec3.ZERO).distanceTo(far) > 2 * motion.step(medium, Vec3.ZERO).distanceTo(medium),
            "A larger error gets more than a proportional correction before the cap");
        near = motion.step(near, Vec3.ZERO);
        assertEquals(0.0075, near.x, 1e-6, "The minimum correction closes very small gaps");
        assertEquals(Vec3.ZERO, motion.step(near, Vec3.ZERO), "The final correction lands exactly on the sample");
    }

    @Test
    void repeatedSlowSamplesDoNotExtrapolatePastTheServer() {
        var motion = new TrainMotion();
        var velocity = new Vec3(0, 0, 0.72);
        Vec3 authority = Vec3.ZERO;
        Vec3 position = Vec3.ZERO;
        for (int tick = 0; tick < 48; tick++) {
            if (tick % 4 == 0) {
                authority = authority.add(velocity);
                motion.sample(authority);
            }
            position = motion.step(position, velocity);
            if (tick >= 8) {
                assertTrue(position.z <= authority.z, "Cars stay behind the newest sample at five server ticks per second");
                if (tick % 4 == 3) assertEquals(authority.z, position.z, 0.08, "Cars catch up between sparse position updates");
            }
        }
    }
}
