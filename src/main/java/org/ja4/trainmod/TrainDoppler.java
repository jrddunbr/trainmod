package org.ja4.trainmod;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

final class TrainDoppler {
    // Blocks represent metres and velocity is reported in blocks per tick.
    private static final double SOUND_SPEED = 343.0 / 20;
    private static final double MAX_RADIAL_SPEED = SOUND_SPEED * 0.15;

    private TrainDoppler() {}

    static float pitch(Vec3 sourceToListener, Vec3 sourceMotion, Vec3 listenerMotion) {
        Vec3 line = sourceToListener.normalize();
        double sourceTowardListener = Mth.clamp(sourceMotion.dot(line), -MAX_RADIAL_SPEED, MAX_RADIAL_SPEED);
        double listenerAwayFromSource = Mth.clamp(listenerMotion.dot(line), -MAX_RADIAL_SPEED, MAX_RADIAL_SPEED);
        return (float) ((SOUND_SPEED - listenerAwayFromSource) / (SOUND_SPEED - sourceTowardListener));
    }
}
