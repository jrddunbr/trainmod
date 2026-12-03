package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

final class StationLampMesh {
    private static final int SIDES = 8;
    private static final double POST = StationGeometry.LAMP_POST_Z;
    private static final double SHADE = StationGeometry.LAMP_SHADE_Z;
    private static final double RIM = StationGeometry.LAMP_SHADE_RADIUS;
    private final ObjMesh mesh = new ObjMesh(BlockPos.ZERO, true, "station_lamp");
    private final double scale;
    private final double yOffset;

    private StationLampMesh(double scale, double yOffset) {
        this.scale = scale;
        this.yOffset = yOffset;
    }

    static ObjMesh create(boolean low, boolean item) {
        var lamp = new StationLampMesh(item ? 0.25 : 1, item ? 48 : low ? -8 : 0);
        if (item) {
            lamp.join("iron", lamp.ring(POST, -48, 2.4), lamp.ring(POST, -45.5, 2.4));
            lamp.join("iron", lamp.ring(POST, -45.5, 1.45), lamp.ring(POST, -32, 1.45));
            lamp.join("iron", lamp.ring(POST, -32, 0.8), lamp.ring(POST, 0, 0.8));
        }
        lamp.arm();
        lamp.join("iron", lamp.ring(SHADE, 0, RIM), lamp.ring(SHADE, 1.2, 2.8));
        lamp.join("iron", lamp.ring(SHADE, 1.2, 2.8), lamp.ring(SHADE, 4.2, 1.2));
        lamp.join("iron", lamp.ring(SHADE, 4.2, 1.2), lamp.ring(SHADE, 5.9, 0.82));
        var underside = lamp.ring(SHADE, 0.02, RIM);
        for (int side = 0; side < SIDES; side += 2) {
            lamp.mesh.face("glass", lamp.point(8, 0.02, SHADE), underside.get(side),
                underside.get(side + 1), underside.get((side + 2) % SIDES));
        }
        return lamp.mesh;
    }

    private void arm() {
        double radius = (POST - SHADE) / 2;
        double center = (POST + SHADE) / 2;
        var previous = tubeRing(0, POST, 0);
        for (int step = 0; step <= 8; step++) {
            double angle = step * Math.PI / 8;
            var next = tubeRing(9 + radius * Math.sin(angle), center + radius * Math.cos(angle), angle);
            join("iron", previous, next);
            previous = next;
        }
        join("iron", previous, tubeRing(5.9, SHADE, Math.PI));
    }

    private List<Vec3> tubeRing(double y, double z, double slope) {
        var ring = new ArrayList<Vec3>();
        for (int side = 0; side < SIDES; side++) {
            double angle = side * 2 * Math.PI / SIDES;
            double radial = 0.8 * Math.sin(angle);
            ring.add(point(8 + 0.8 * Math.cos(angle), y + radial * Math.sin(slope), z + radial * Math.cos(slope)));
        }
        return ring;
    }

    private List<Vec3> ring(double z, double y, double radius) {
        var ring = new ArrayList<Vec3>();
        for (int side = 0; side < SIDES; side++) {
            double angle = side * 2 * Math.PI / SIDES;
            ring.add(point(8 + radius * Math.cos(angle), y, z + radius * Math.sin(angle)));
        }
        return ring;
    }

    private void join(String texture, List<Vec3> bottom, List<Vec3> top) {
        for (int side = 0; side < SIDES; side++) {
            int next = (side + 1) % SIDES;
            mesh.face(texture, bottom.get(side), top.get(side), top.get(next), bottom.get(next));
        }
    }

    private Vec3 point(double x, double y, double z) {
        return new Vec3((x - 8) * scale / 16, (y + yOffset) * scale / 16, (z - 8) * scale / 16);
    }
}
