package org.ja4.trainmod;

import net.minecraft.world.phys.Vec3;

final class TrainMotion {
    private static final int LEAD_TICKS = 3;
    private static final double NEAR_DISTANCE = 0.125;
    private static final double MIN_CORRECTION = 0.0125;
    private static final double MAX_CORRECTION = 0.4;
    private Vec3 positionSample;
    private Vec3 displayVelocity = Vec3.ZERO;
    private int age;
    private int previousSampleInterval = 1;
    private boolean sparseUpdates;

    void sample(Vec3 position) {
        if (positionSample != null) {
            // Brief packet gaps are common. Repeated slow samples indicate that server motion is behind client time.
            if (age > LEAD_TICKS || age > 1 && previousSampleInterval > 1) sparseUpdates = true;
            else if (age <= 1) sparseUpdates = false;
            previousSampleInterval = age;
        }
        positionSample = position;
        age = 0;
    }

    Vec3 step(Vec3 current, Vec3 reportedVelocity) {
        if (positionSample == null) return current;
        boolean predicting = !sparseUpdates && age <= LEAD_TICKS && reportedVelocity.lengthSqr() > 0;
        Vec3 target = predicting ? positionSample.add(reportedVelocity.scale(age)) : positionSample;
        displayVelocity = predicting ? displayVelocity.lerp(reportedVelocity, 0.55) : Vec3.ZERO;
        age = Math.min(age + 1, LEAD_TICKS + 1);

        Vec3 predicted = current.add(displayVelocity);
        Vec3 error = target.subtract(predicted);
        double distance = error.length();
        double excess = Math.max(0, distance - NEAR_DISTANCE);
        double correction = Math.clamp(0.5 * distance + 0.35 * excess * excess, MIN_CORRECTION, MAX_CORRECTION);
        return distance <= correction ? target : predicted.add(error.scale(correction / distance));
    }

    void reset() {
        positionSample = null;
        displayVelocity = Vec3.ZERO;
        age = 0;
        previousSampleInterval = 1;
        sparseUpdates = false;
    }
}
