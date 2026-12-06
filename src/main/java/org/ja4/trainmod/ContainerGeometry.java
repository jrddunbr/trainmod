package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;

final class ContainerGeometry {
    private static final int FRAME = 0x353b3d;
    private static final int LOCK = 0xb9bdaf;

    private ContainerGeometry() {}

    static List<VehicleModels.Box> cubes(int length, int part) {
        int paint = length == 2 ? 0x3e7271 : 0xa45135;
        int ribs = length == 2 ? 0x548987 : 0xb96748;
        var boxes = new ArrayList<VehicleModels.Box>();
        boxes.add(new VehicleModels.Box(paint, 0.45f, 1.1f, 0, 15.1f, 13.8f, 16));
        boxes.add(new VehicleModels.Box(FRAME, 0, 0, 0, 16, 1.1f, 16));
        boxes.add(new VehicleModels.Box(FRAME, 0, 14.9f, 0, 16, 1.1f, 16));
        for (int z = 1; z < 16; z += 2) {
            boxes.add(new VehicleModels.Box(ribs, 0, 1.2f, z, 0.65f, 13.6f, 0.65f));
            boxes.add(new VehicleModels.Box(ribs, 15.35f, 1.2f, z, 0.65f, 13.6f, 0.65f));
        }
        if (part == 0 || part == length - 1) {
            float end = part == 0 ? 0 : 15.25f;
            for (float x : new float[]{0, 14.7f}) {
                boxes.add(new VehicleModels.Box(FRAME, x, 0, end, 1.3f, 16, 0.75f));
            }
            if (part == 0) {
                for (float x : new float[]{3.7f, 11.8f}) {
                    boxes.add(new VehicleModels.Box(LOCK, x, 2, 0, 0.45f, 12, 0.27f));
                    boxes.add(new VehicleModels.Box(LOCK, x - 1, 6.2f, 0, 1.45f, 0.48f, 0.3f));
                }
            }
        }
        return boxes;
    }
}
