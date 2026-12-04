package org.ja4.trainmod;

import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** World dimensions and placement of the imported 0-6-0 model. */
final class Model60 {
    private static final float WHEEL_INNER_X = 5;
    private static final float ITEM_SCALE = 0.275f;
    private static final float SCALE = (float) ((CurveBanking.GAUGE / 2 - RailProfile.TOP_HALF_WIDTH) * 16 / WHEEL_INNER_X);
    private static final float CENTER_Z = 5;
    static final float RENDER_SCALE = SCALE / ITEM_SCALE;
    static final float LENGTH = 92 * SCALE / 16;
    static final float WIDTH = 27 * SCALE / 16;
    static final float HEIGHT = 42 * SCALE / 16;
    static final double WHEEL_RADIUS = 5.5 * SCALE / 16;
    static final List<Float> AXLE_Z = List.of(11.5f, -0.5f, -12.5f);
    static final Vec3 STACK = new Vec3(0, 41 * SCALE / 16, longitudinal(-23.34f));

    static final VehicleModels.Box CAB = bounds(-13, 12, 25, 13, 42, 49);
    static final Vec3 SEAT = new Vec3(0, 13 * SCALE / 16, longitudinal(40));
    private static final float DRAWBAR_Y = (VehicleModels.COUPLER_BOTTOM + VehicleModels.COUPLER_HEIGHT / 2) / SCALE;
    static final List<VehicleModels.Box> BODY = List.of(CAB,
        bounds(-13.36f, 37.79f, 24, 13.36f, 42, 50),
        bounds(-11.32f, 10, -30, 11.32f, 32.63f, 33),
        bounds(-5.66f, 25, -29, 5.66f, 41, -17.69f),
        bounds(-13, 11, -39, 13, 13, 25),
        bounds(-11, 2, -32, 11, 10, -21),
        bounds(-7, 0, -18, 7, 11, 17),
        bounds(-2, DRAWBAR_Y - 2, -41, 2, DRAWBAR_Y + 2, -21),
        bounds(-2, DRAWBAR_Y - 2, 35, 2, DRAWBAR_Y + 2, 51));

    static final List<VehicleModels.LetteringSurface> LETTERING = List.of(cabSign(Direction.EAST), cabSign(Direction.WEST));

    static double longitudinal(float z) { return (CENTER_Z - z) * SCALE / 16; }

    private static VehicleModels.LetteringSurface cabSign(Direction direction) {
        return new VehicleModels.LetteringSurface(direction,
            new Vec3(direction.getStepX() * 13 * SCALE / 16, 18 * SCALE / 16, longitudinal(37)),
            20 * SCALE / 16, 8 * SCALE / 16, VehicleModels.Legend.CAB_IDENTITY);
    }

    // The Blockbench model faces north. Train-local forward is positive Z.
    private static VehicleModels.Box bounds(float x0, float y0, float z0, float x1, float y1, float z1) {
        return new VehicleModels.Box(0, -x1 * SCALE, y0 * SCALE, (CENTER_Z - z1) * SCALE,
            (x1 - x0) * SCALE, (y1 - y0) * SCALE, (z1 - z0) * SCALE);
    }

    private Model60() {}
}
