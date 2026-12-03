package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Segments of the cutterhead hinge back along the drive shaft for travel. */
final class BoreCutter {
    static final int PETALS = 8;
    static final float PETAL_ANGLE = 360f / PETALS;
    static final float HINGE = 2.65f;
    static final float CENTER_Y = (float) (TrackWork.BORE_CUT_HEIGHT / 2.0 - TrackGeometry.RAIL_HEIGHT);
    static final float FRONT_Z = TrainVehicle.Kind.TUNNEL_BORE.length / 2 - 0.14f;
    static final float HALF_WIDTH = TrackWork.BORE_CUT_WIDTH / 2f;
    static final float HALF_HEIGHT = TrackWork.BORE_CUT_HEIGHT / 2f;
    static final float TURN_PER_TICK = 14;

    private static final int STEEL = 0x596165;
    private static final int RIM = 0x858587;
    private static final int CUTTER = 0xc6c3ae;
    private static final int SHADOW = 0x353c40;
    private static final int PAINT = 0xb48531;
    private static final int BOLT = 0x323638;

    // Dimensions are in model pixels. In the open pose, the wheel turns inside a unit circle
    // stretched to the cut's width and height. The raised cutters sit ahead of their buckets.
    static final List<VehicleModels.Box> HUB = List.of(
        new VehicleModels.Box(SHADOW, -3.3f, -2.5f, -2.1f, 6.6f, 5, 2.95f),
        new VehicleModels.Box(STEEL, -2.5f, -3.3f, -1.7f, 5, 6.6f, 2.55f),
        new VehicleModels.Box(RIM, -1.95f, -1.95f, 0.85f, 3.9f, 3.9f, 0.55f),
        new VehicleModels.Box(CUTTER, -1.15f, -1.15f, 1.4f, 2.3f, 2.3f, 0.3f),
        new VehicleModels.Box(BOLT, -0.53f, -0.53f, 1.7f, 1.06f, 1.06f, 0.25f));

    static final List<VehicleModels.Box> PETAL = List.of(
        new VehicleModels.Box(SHADOW, -1.35f, 0, -0.68f, 2.7f, 3.1f, 1.3f),
        new VehicleModels.Box(STEEL, -1.65f, 2.4f, -0.62f, 3.3f, 9.6f, 1.24f),
        new VehicleModels.Box(STEEL, -2.85f, 8.2f, -0.95f, 6, 1.55f, 1.32f),
        new VehicleModels.Box(SHADOW, 1.65f, 5.6f, -1.2f, 1.5f, 3.6f, 1.2f),
        new VehicleModels.Box(SHADOW, -3.9f, 9.4f, -1.05f, 7.8f, 2.5f, 0.59f),
        new VehicleModels.Box(STEEL, -4.7f, 9.85f, -0.46f, 9.4f, 1.7f, 0.84f),
        new VehicleModels.Box(PAINT, -4.15f, 11.55f, -0.46f, 8.3f, 0.78f, 1.18f),
        new VehicleModels.Box(RIM, -3.05f, 12.33f, -0.4f, 6.1f, 0.55f, 1.16f),
        new VehicleModels.Box(BOLT, -0.96f, 1.6f, 0.62f, 1.92f, 1.35f, 0.55f),
        new VehicleModels.Box(CUTTER, -0.61f, 3.3f, 0.62f, 1.22f, 1.5f, 1.05f),
        new VehicleModels.Box(CUTTER, -1.14f, 6.35f, 0.62f, 1.22f, 1.5f, 1.05f),
        new VehicleModels.Box(CUTTER, -0.61f, 9.3f, 0.62f, 1.22f, 1.5f, 1.05f),
        new VehicleModels.Box(CUTTER, -3.15f, 10.65f, 0.38f, 1.03f, 1.35f, 0.92f),
        new VehicleModels.Box(CUTTER, 2.12f, 10.65f, 0.38f, 1.03f, 1.35f, 0.92f),
        new VehicleModels.Box(CUTTER, -0.56f, 12.25f, 0.25f, 1.12f, 1.09f, 1.12f));

    record Pose(float scaleX, float scaleY, float fold) {
        Vec3 point(Vec3 pixels, int petal, float rotation) {
            Vec3 point = pixels;
            if (petal >= 0) {
                point = point.xRot((float) Math.toRadians(fold)).add(0, HINGE, 0);
            }
            return point.zRot((float) Math.toRadians(-rotation - Math.max(0, petal) * PETAL_ANGLE))
                .multiply(scaleX, scaleY, 1).add(0, 16 * CENTER_Y, 16 * FRONT_Z);
        }
    }

    static Pose pose(float deployment) {
        return new Pose(1 + deployment * (HALF_WIDTH - 1), 1 + deployment * (HALF_HEIGHT - 1), 82 * (1 - deployment));
    }

    static List<VehicleModels.Box> stowedBoxes() {
        var boxes = new ArrayList<VehicleModels.Box>();
        Pose stowed = pose(0);
        for (var part : HUB) boxes.add(bounds(part, stowed, -1));
        for (int petal = 0; petal < PETALS; petal++) {
            for (var part : PETAL) boxes.add(bounds(part, stowed, petal));
        }
        return List.copyOf(boxes);
    }

    private static VehicleModels.Box bounds(VehicleModels.Box part, Pose pose, int petal) {
        var corner = pose.point(new Vec3(part.x(), part.y(), part.z()), petal, 0);
        AABB bounds = new AABB(corner, corner);
        for (int i = 1; i < 8; i++) {
            corner = pose.point(new Vec3(part.x() + ((i & 1) != 0 ? part.width() : 0),
                part.y() + ((i & 2) != 0 ? part.height() : 0), part.z() + ((i & 4) != 0 ? part.length() : 0)), petal, 0);
            bounds = bounds.minmax(new AABB(corner, corner));
        }
        return new VehicleModels.Box(part.color(), (float) bounds.minX, (float) bounds.minY, (float) bounds.minZ,
            (float) bounds.getXsize(), (float) bounds.getYsize(), (float) bounds.getZsize());
    }

    private BoreCutter() {}
}
