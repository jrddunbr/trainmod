package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

/** Cuboids in sixteenths of a block, with the deck centered over the rail. */
final class VehicleModels {
    static final float BRAKE_X = 8;
    static final float BRAKE_WHEEL_Z = -19.75f;
    static final float COUPLER_HALF_WIDTH = 2;
    static final float COUPLER_BOTTOM = 3;
    static final float COUPLER_HEIGHT = 3;
    static final float COUPLER_TOP = COUPLER_BOTTOM + COUPLER_HEIGHT;
    static final float COUPLER_INNER_END = 18;
    static final float OPEN_DOOR_SHIFT = 11.9f;
    static final float BORE_TIRE_X = 12.8f;
    static final double BORE_OPERATOR_Z = -1.32;
    static final float BORE_OPERATOR_Y = 14.2f / 16;
    static final double BORE_BELT_START = -0.98;
    static final double BORE_BELT_RUN = 1.80;
    private static final float TRUCK_CENTER = 9.5f;
    private static final float TRUCK_AXLE_OFFSET = 3;
    private static final float TRUCK_WHEEL_LENGTH = 5;
    private static final float TENDER_BODY_BOTTOM = 6.8f;
    private static final float TENDER_BODY_TOP = 16.8f;
    private static final float BATTERY_SHUNTER_AXLE = 9;
    private static final float BATTERY_SHUNTER_SEAT_Z = -6.25f;
    private static final float BATTERY_SHUNTER_SEAT_TOP = 10.25f;
    static final float DECK_TOP = 7;
    static final float DECK_HEIGHT = (DECK_TOP + 0.02f) / 16;
    static final float COACH_SEAT_TOP = 11.75f;
    static final float PASSENGER_SEAT_OFFSET = 0.28f;
    static final double CRAFTING_TABLE_SIZE = 0.5;
    static final Vec3 CRAFTING_TABLE_CORNER = new Vec3(-CRAFTING_TABLE_SIZE / 2, DECK_HEIGHT, -0.82);
    static final float GONDOLA_FLOOR_HALF_WIDTH = 13.75f;
    static final float GONDOLA_FLOOR_HALF_LENGTH = 17;
    static final float BRIDGE_CHAIR_Z = -1.3f;
    static final float BRIDGE_CHAIR_TOP = 12.3f;
    static final int LANTERN_GLOW = 0xffad40;
    enum Panel {
        FLAT_SILL, GONDOLA_WALL, BOXCAR_WALL, BOXCAR_DOOR, DECK, DIESEL_VENTS, TENDER_COAL, TENDER_SIDE,
        TANK_SIDE, TANK_TOP, BRIDGE_BLUEPRINT, BRIDGE_DRAWERS;

        boolean onTop() { return this == DECK || this == TENDER_COAL || this == TANK_TOP || this == BRIDGE_BLUEPRINT; }

        boolean fullColor() { return this == TANK_SIDE || this == TANK_TOP || this == BRIDGE_BLUEPRINT || this == BRIDGE_DRAWERS; }
    }

    record Box(int color, float x, float y, float z, float width, float height, float length, Panel panel) {
        Box(int color, float x, float y, float z, float width, float height, float length) {
            this(color, x, y, z, width, height, length, null);
        }
    }

    record Face(Box bounds, Direction direction, Box source) {
        Panel panel() {
            return source == null ? null : source.panel;
        }

        int tint() { return panel() != null && panel().fullColor() ? 0xffffff : bounds.color(); }

        float panelU(float x, float z) {
            if (direction == Direction.UP || direction == Direction.SOUTH) return x - source.x;
            return direction == Direction.EAST ? source.z + source.length - z : z - source.z;
        }

        float panelV(float y, float z) {
            return direction == Direction.UP ? z - source.z : source.y + source.height - y;
        }
    }
    record Wheel(float y, float z, float radius, List<Box> boxes) {}

    enum Legend {
        RAILROAD, DOOR_RAILROAD, IDENTITY, STACKED_IDENTITY, CAB_IDENTITY, SIDE_NUMBER, NUMBER;

        boolean isName() { return this == RAILROAD || this == DOOR_RAILROAD; }
    }

    record LetteringSurface(Direction outward, Vec3 center, float width, float height, Legend legend) {
        LetteringSurface scaled(TrainVehicle.Kind kind) {
            float widthScale = kind.width / 32;
            float lengthScale = kind.length / 40;
            return new LetteringSurface(outward, center.multiply(widthScale, 1.0 / 16, lengthScale),
                width * (outward.getAxis() == Direction.Axis.X ? lengthScale : widthScale), height / 16, legend);
        }
    }

    private record Rectangle(float u0, float v0, float u1, float v1) {
        Rectangle join(Rectangle other) {
            if (close(v0, other.v0) && close(v1, other.v1) && (close(u1, other.u0) || close(other.u1, u0))) {
                return new Rectangle(Math.min(u0, other.u0), v0, Math.max(u1, other.u1), v1);
            }
            if (close(u0, other.u0) && close(u1, other.u1) && (close(v1, other.v0) || close(other.v1, v0))) {
                return new Rectangle(u0, Math.min(v0, other.v0), u1, Math.max(v1, other.v1));
            }
            return null;
        }

        void subtract(Rectangle cover, List<Rectangle> visible) {
            float left = Math.max(u0, cover.u0), right = Math.min(u1, cover.u1);
            float bottom = Math.max(v0, cover.v0), top = Math.min(v1, cover.v1);
            if (right - left <= EPSILON || top - bottom <= EPSILON) {
                visible.add(this);
                return;
            }
            add(visible, u0, v0, left, v1);
            add(visible, right, v0, u1, v1);
            add(visible, left, v0, right, bottom);
            add(visible, left, top, right, v1);
        }

        private static void add(List<Rectangle> out, float u0, float v0, float u1, float v1) {
            if (u1 - u0 > EPSILON && v1 - v0 > EPSILON) out.add(new Rectangle(u0, v0, u1, v1));
        }
    }

    private record Bounds(float[] min, float[] max) {
        Bounds(Box box) {
            this(new float[]{box.x, box.y, box.z},
                new float[]{box.x + box.width, box.y + box.height, box.z + box.length});
        }

        Rectangle project(int u, int v) {
            return new Rectangle(min[u], min[v], max[u], max[v]);
        }
    }

    private static final float EPSILON = 0.00001f;

    private static boolean close(float first, float second) { return Math.abs(first - second) <= EPSILON; }

    private record Surface(Direction direction, int color, float plane, Box textureSource) {
        Face face(Rectangle region) {
            int axis = direction.getAxis().ordinal();
            int u = (axis + 1) % 3, v = (axis + 2) % 3;
            float[] origin = new float[3], size = new float[3];
            origin[axis] = plane;
            origin[u] = region.u0;
            origin[v] = region.v0;
            size[u] = region.u1 - region.u0;
            size[v] = region.v1 - region.v0;
            return new Face(new Box(color, origin[0], origin[1], origin[2], size[0], size[1], size[2]), direction, textureSource);
        }
    }

    static List<Face> visibleFaces(List<Box> boxes) {
        List<Bounds> volumes = boxes.stream().map(Bounds::new).toList();
        Map<Surface, List<Rectangle>> surfaces = new LinkedHashMap<>();
        for (int i = 0; i < boxes.size(); i++) {
            Bounds box = volumes.get(i);
            Box source = boxes.get(i);
            for (Direction face : Direction.values()) {
                int axis = face.getAxis().ordinal();
                int u = (axis + 1) % 3, v = (axis + 2) % 3;
                boolean positive = face.getAxisDirection() == Direction.AxisDirection.POSITIVE;
                float plane = (positive ? box.max : box.min)[axis];
                List<Rectangle> visible = List.of(box.project(u, v));
                for (int j = 0; j < volumes.size() && !visible.isEmpty(); j++) {
                    Bounds other = volumes.get(j);
                    if (j == i || other.min[axis] > plane + EPSILON || other.max[axis] < plane - EPSILON) continue;
                    float outer = (positive ? other.max : other.min)[axis];
                    float beyond = positive ? outer - plane : plane - outer;
                    // Later details own any shared exterior face. Buried and abutting faces are discarded.
                    if (beyond <= EPSILON && (j < i || beyond < -EPSILON)) continue;
                    List<Rectangle> uncovered = new ArrayList<>();
                    Rectangle cover = other.project(u, v);
                    for (Rectangle fragment : visible) fragment.subtract(cover, uncovered);
                    visible = uncovered;
                }
                if (!visible.isEmpty()) {
                    var surface = new Surface(face, source.color, plane, textured(source, face) ? source : null);
                    var regions = surfaces.computeIfAbsent(surface, ignored -> new ArrayList<>());
                    for (Rectangle fragment : visible) joinSurface(regions, fragment);
                }
            }
        }
        List<Face> faces = new ArrayList<>();
        surfaces.forEach((surface, regions) -> regions.forEach(region -> faces.add(surface.face(region))));
        return faces;
    }

    private static boolean textured(Box box, Direction face) {
        if (box.panel == null) return false;
        if (box.panel.onTop()) return face == Direction.UP;
        if (box.panel == Panel.BRIDGE_DRAWERS) return face == Direction.SOUTH;
        return face == Direction.WEST && box.x < 0 || face == Direction.EAST && box.x + box.width > 0;
    }

    private static void joinSurface(List<Rectangle> regions, Rectangle region) {
        for (int i = 0; i < regions.size();) {
            var joined = region.join(regions.get(i));
            if (joined == null) {
                i++;
            } else {
                regions.remove(i);
                region = joined;
                i = 0;
            }
        }
        regions.add(region);
    }

    private static final int STEEL = 0x292c32;
    private static final int WHEEL = 0x444950;
    private static final int FLOOR = 0x70513b;
    private static final int FREIGHT_RED = 0x8e4436;
    private static final int RIB = 0x693127;
    private static final int LIGHT_FREIGHT_RED = 0xb3674c;
    private static final int LETTERS = 0xead5a2;
    private static final int GREEN = 0x344d3b;
    private static final int DARK_GREEN = 0x25382b;
    private static final int GOLD = 0xd4ac4c;
    private static final int WORK = 0xc78627;
    private static final int CRANE_YELLOW = 0xd6ac38;
    static final int CATENARY_GLOW = 0x70fa91;

    private final List<Box> boxes = new ArrayList<>();
    private final List<LetteringSurface> lettering = new ArrayList<>();

    static List<Box> forKind(TrainVehicle.Kind kind) {
        var boxes = withBrakeMount(kind);
        if (kind.overhead()) {
            var folded = new ArrayList<>(boxes);
            for (int head = 0; head < 2; head++) {
                float z = (float) (16 * Pantographs.longitudinal(head, kind));
                float y = 16 * Pantographs.folded(head, kind);
                folded.add(new Box(WHEEL, -6.55f, y - 0.48f, z - 0.55f, 13.1f, 0.48f, 1.1f));
                if (kind == TrainVehicle.Kind.TROLLEY) {
                    float base = (float) (16 * Pantographs.roof(head, kind));
                    for (float x : new float[]{-4, 2.7f}) folded.add(new Box(STEEL, x, base, z - 0.8f, 1.3f, y - base - 0.48f, 1.6f));
                } else folded.add(new Box(STEEL, -3.5f, y - 1.7f, z - 1, 7, 1.2f, 2));
            }
            return folded;
        }
        if (kind.powered) return boxes;
        var posed = new ArrayList<>(boxes);
        for (var part : brakeWheel(kind)) {
            posed.add(offset(part, (float) (16 * kind.brakeWheelOffset()), kind.brakeWheelHeight(), 0));
        }
        if (kind == TrainVehicle.Kind.TREECUTTERS_PASSENGER_CAR) posed.addAll(treecuttersLantern(kind, false));
        if (kind == TrainVehicle.Kind.CATENARY_CAR) {
            posed.addAll(craneBoom(kind));
            posed.addAll(craneLamp(kind, false));
        }
        return posed;
    }

    static List<Box> withBrakeMount(TrainVehicle.Kind kind) {
        if (kind == TrainVehicle.Kind.MODEL_60) return Model60.BODY;
        VehicleModels model = body(kind);
        if (!kind.powered) model.brakeMount(kind.brakeWheelHeight());
        return model.scaled(kind);
    }

    static List<Box> bodyBoxes(TrainVehicle.Kind kind) {
        return kind == TrainVehicle.Kind.MODEL_60 ? Model60.BODY : body(kind).scaled(kind);
    }

    static List<LetteringSurface> letteringSurfaces(TrainVehicle.Kind kind) {
        if (kind == TrainVehicle.Kind.MODEL_60) return Model60.LETTERING;
        return body(kind).lettering.stream().map(surface -> surface.scaled(kind)).toList();
    }

    static List<Box> brakeWheel(TrainVehicle.Kind kind) {
        return brakeWheel(BRAKE_WHEEL_Z).scaled(kind);
    }

    static List<Box> customBrakeWheel() { return brakeWheel(-0.3f).boxes; }

    private static VehicleModels brakeWheel(float z) {
        var model = new VehicleModels();
        model.box(GOLD, -2.7f, -1.5f, z, 0.7f, 3, 0.6f);
        model.box(GOLD, 2, -1.5f, z, 0.7f, 3, 0.6f);
        model.box(GOLD, -2, 0.9f, z, 4, 0.6f, 0.6f);
        model.box(GOLD, -2, -1.5f, z, 4, 0.6f, 0.6f);
        model.box(GOLD, -0.28f, -0.9f, z, 0.56f, 1.8f, 0.6f);
        model.box(GOLD, -2, -0.22f, z, 4, 0.44f, 0.6f);
        return model;
    }

    private static VehicleModels body(TrainVehicle.Kind kind) {
        VehicleModels model = new VehicleModels();
        model.underframe(kind.freight() || kind == TrainVehicle.Kind.TANK_CAR || kind == TrainVehicle.Kind.BALLAST_CAR
                || kind == TrainVehicle.Kind.TREECUTTERS_PASSENGER_CAR || kind == TrainVehicle.Kind.CATENARY_CAR
                || kind == TrainVehicle.Kind.BRIDGE_CAR || kind == TrainVehicle.Kind.BALLAST_CRUSHER || kind == TrainVehicle.Kind.N6B_CABOOSE
                || kind.openCoach() || kind == TrainVehicle.Kind.BATTERY_SHUNTER
                || kind == TrainVehicle.Kind.SLEEPING_CAR || kind == TrainVehicle.Kind.SECURITY_CAR,
            kind != TrainVehicle.Kind.STEAM_LOCOMOTIVE && kind != TrainVehicle.Kind.TUNNEL_BORE
                && kind != TrainVehicle.Kind.BATTERY_SHUNTER && kind != TrainVehicle.Kind.PRR_P5A,
            kind == TrainVehicle.Kind.MODEL_60_TENDER ? TrainVehicle.Kind.TENDER.width / kind.width : 1,
            kind != TrainVehicle.Kind.TANK_CAR && kind != TrainVehicle.Kind.WELL_CAR);
        switch (kind) {
            case LOCOMOTIVE -> model.locomotive();
            case FLATCAR, LONG_FLATCAR -> model.flatDeck(FREIGHT_RED);
            case GONDOLA -> model.gondola(FREIGHT_RED);
            case BOXCAR -> model.boxcar();
            case WELL_CAR -> model.wellCar();
            case TANK_CAR -> model.tankCar();
            case N6B_CABOOSE -> model.n6bCaboose();
            case TUNNEL_BORE -> model.bore();
            case BALLAST_CAR -> model.gondola(0xd6ac38);
            case BALLAST_CRUSHER -> model.ballastCrusher();
            case STEAM_LOCOMOTIVE -> model.steam();
            case TENDER, MODEL_60_TENDER -> model.tender(kind);
            case ELECTRIC_SHUNTER -> model.shunter();
            case PRR_P5A -> model.p5a();
            case BATTERY_SHUNTER -> model.batteryShunter();
            case TREECUTTERS_PASSENGER_CAR -> model.treecuttersPassengerCar();
            case CATENARY_CAR -> model.catenaryCar();
            case BRIDGE_CAR -> model.bridgeCar();
            case OPEN_PASSENGER_CAR, TROLLEY -> model.openPassengerCar(kind == TrainVehicle.Kind.TROLLEY);
            case SLEEPING_CAR -> model.crewCoach(false);
            case SECURITY_CAR -> model.crewCoach(true);
        }
        return model;
    }

    private void crewCoach(boolean security) {
        int siding = security ? 0x314758 : 0x4b654e;
        int frame = security ? 0x223145 : 0x313f34;
        int trim = security ? 0x9ba9b4 : 0xba9b63;
        flatDeck(siding);
        for (int end : new int[]{-1, 1}) {
            float z = end * 17 - 0.9f;
            box(siding, -14.8f, DECK_TOP, z, 29.6f, security ? 9 : 12, 1.8f);
            box(trim, -14.8f, DECK_TOP + (security ? 8 : 11), z, 29.6f, 1, 1.8f);
            for (int side : new int[]{-1, 1}) {
                float x = side * 13.8f - 0.9f;
                box(frame, x, DECK_TOP, z, 1.8f, security ? 35 : 32, 1.8f);
            }
        }
        if (!security) {
            for (int side : new int[]{-1, 1}) {
                box(siding, side * 14.2f - 0.6f, DECK_TOP, -16, 1.2f, 5.5f, 32);
                box(trim, side * 14.2f - 0.6f, DECK_TOP + 5.5f, -16, 1.2f, 0.6f, 32);
                for (int end : new int[]{-1, 1}) {
                    box(0x936437, side * 11.6f - 0.65f, DECK_TOP, end * 10.3f - 0.65f, 1.3f, 18.1f, 1.3f);
                }
            }
        }
        float roof = security ? 42 : 39;
        box(frame, -15.4f, roof, -18.2f, 30.8f, 1.3f, 36.4f);
        box(siding, -12.5f, roof + 1.3f, -17.6f, 25, 0.85f, 35.2f);
    }

    private void n6bCaboose() {
        int roof = 0x303033;
        int sidingGroove = 0x74382f;
        int sash = 0x572e29;
        int glass = 0x455059;
        int grabIron = 0xceaa51;
        box(STEEL, -15, 5.5f, -19, 30, 1.3f, 38);
        box(sidingGroove, -14.45f, 6.8f, -14.5f, 28.9f, 9.3f, 29);
        for (int side : new int[]{-1, 1}) {
            float wallX = side < 0 ? -15 : 14.45f;
            float trimX = side < 0 ? -15.35f : 15;
            // Raised board faces leave narrow vertical seams in the wall.
            for (int board = 0; board < 29; board++) {
                float z = -14.5f + board;
                box(FREIGHT_RED, wallX, 6.8f, z, 0.55f, 9.3f, 0.91f);
            }
            for (float z : new float[]{-11.75f, 6.25f}) {
                box(sash, trimX, 11.1f, z, 0.35f, 3.9f, 4.4f);
                box(glass, trimX + side * 0.13f, 11.55f, z + 0.38f, 0.35f, 2.95f, 3.64f);
                box(sash, trimX + side * 0.23f, 12.85f, z + 0.38f, 0.35f, 0.2f, 3.64f);
            }
            for (float z : new float[]{-13.65f, 13.1f}) {
                box(grabIron, trimX, 8, z, 0.65f, 3.5f, 0.36f);
            }
            var face = side < 0 ? Direction.WEST : Direction.EAST;
            sideLettering(face, side * 15, 12.9f, -6, 6, 2.8f, Legend.RAILROAD);
            sideLettering(face, side * 15, 10, -4, 4, 2.5f, Legend.NUMBER);
        }

        for (int end : new int[]{-1, 1}) {
            float doorZ = end < 0 ? -14.85f : 14.5f;
            float railingZ = end < 0 ? -18.55f : 18.15f;
            float stairZ = end < 0 ? -18.5f : 14.8f;
            box(FREIGHT_RED, -14.7f, 6.8f, doorZ, 29.4f, 9.3f, 0.35f);
            box(sash, -4.6f, 6.8f, doorZ + end * 0.25f, 9.2f, 8.6f, 0.45f);
            box(FREIGHT_RED, -3.8f, 7.1f, doorZ + end * 0.45f, 7.6f, 7.85f, 0.35f);
            box(glass, -2.8f, 11.25f, doorZ + end * 0.65f, 5.6f, 3.1f, 0.35f);
            for (float x : new float[]{-14.5f, 9}) {
                box(STEEL, x, 3.3f, stairZ, 5.5f, 0.6f, 3.7f);
                box(STEEL, x, 4.7f, stairZ, 5.5f, 0.6f, 3.7f);
            }
            box(STEEL, -14.5f, 10.35f, railingZ, 29, 0.36f, 0.4f);
            for (float x : new float[]{-14.5f, -6, 6, 14}) {
                box(STEEL, x, 6.8f, railingZ, 0.5f, 3.9f, 0.4f);
            }
            float ladderX = end < 0 ? -13.2f : 8.5f;
            box(STEEL, ladderX, 6.8f, railingZ, 0.48f, 10.8f, 0.52f);
            box(STEEL, ladderX + 4.35f, 6.8f, railingZ, 0.48f, 10.8f, 0.52f);
            for (int y = 8; y <= 17; y += 2) {
                box(grabIron, ladderX + 0.48f, y, railingZ, 3.87f, 0.32f, 0.52f);
            }
            box(0xb04d3d, end < 0 ? 10 : -12, 14.25f, doorZ + end * 0.65f, 1.8f, 1.2f, 0.6f);
        }

        box(roof, -16, 16.1f, -16.05f, 32, 0.55f, 32.1f);
        box(roof, -12, 16.65f, -16, 24, 0.43f, 32);
        box(roof, -7, 17.08f, -15.95f, 14, 0.45f, 31.9f);
        box(FLOOR, -2.25f, 17.53f, -16, 4.5f, 0.22f, 32);
        // The cupola is offset toward the ladder end and narrows toward its roof.
        box(FREIGHT_RED, -11.4f, 16.65f, -10.5f, 22.8f, 2.1f, 9.5f);
        box(FREIGHT_RED, -10.6f, 18.75f, -10.45f, 21.2f, 1.25f, 9.4f);
        box(sash, -9.8f, 20, -10.4f, 19.6f, 1.35f, 9.3f);
        for (float x : new float[]{-9.98f, 9.8f}) {
            box(glass, x, 20.12f, -9.8f, 0.18f, 1.05f, 3.7f);
            box(glass, x, 20.12f, -5.6f, 0.18f, 1.05f, 3.8f);
        }
        for (float z : new float[]{-10.58f, -1.1f}) {
            box(glass, -7.9f, 20.12f, z, 7.15f, 1.05f, 0.18f);
            box(glass, 0.75f, 20.12f, z, 7.15f, 1.05f, 0.18f);
        }
        box(roof, -11, 21.35f, -11, 22, 0.55f, 10.6f);
        box(roof, -7, 21.9f, -10.9f, 14, 0.45f, 10.4f);
        box(STEEL, 7.2f, 17.05f, 8.6f, 1.65f, 2.8f, 1.45f);
        box(roof, 6.8f, 19.85f, 8.25f, 2.45f, 0.4f, 2.15f);
    }

    private void wellCar() {
        box(WHEEL, -14.3f, 3.6f, -17, 28.6f, 1.15f, 34);
        for (int side : new int[]{-1, 1}) {
            float x = side < 0 ? -15.5f : 13.3f;
            box(0xa95b30, x, 3.6f, -17, 2.2f, 4.4f, 34);
        }
        carLettering(new Box(0xa95b30, -15.5f, 3.6f, -17, 31, 4.4f, 34), -14, 14, Legend.IDENTITY, false);
        for (int end : new int[]{-1, 1}) {
            float z = end < 0 ? -19 : 16.5f;
            box(0xa95b30, -15.5f, 3.6f, z, 31, 5.5f, 2.5f);
            box(FLOOR, -14.5f, 9.1f, z, 29, 0.7f, 2.5f);
        }
    }

    private void tankCar() {
        // The pressure vessel carries the load between the two short draft sills.
        for (int end : new int[]{-1, 1}) {
            box(0x25282a, -9.5f, 4f, end < 0 ? -18 : 10, 19, 1.8f, 8);
            box(0x383b3e, -10, 5.8f, end < 0 ? -12.8f : 10.8f, 20, 2.4f, 2);
        }
        box(0x202225, -10, 4, -16, 20, 3, 32);
        var side = panel(Panel.TANK_SIDE, 0x282a2d, -13, 7, -16, 26, 8, 32);
        panel(Panel.TANK_TOP, 0x303235, -10, 15, -16, 20, 3, 32);
        carLettering(side, -15, 15, Legend.SIDE_NUMBER, false);
    }

    private void bridgeCar() {
        int wood = 0x71503a;
        int trim = 0x513a30;
        flatDeck(0xb8812f);

        for (float x : new float[]{-8.8f, 7.2f}) {
            for (float z : new float[]{4.85f, 10.35f}) box(trim, x, DECK_TOP, z, 1.6f, 9.4f, 1.2f);
            box(wood, x, 9.8f, 5.95f, 1.6f, 1.15f, 4.7f);
        }
        panel(Panel.BRIDGE_BLUEPRINT, wood, -9.6f, 16.2f, 4.3f, 19.2f, 1.4f, 7.9f);
        box(trim, -9.6f, 16.05f, 4.3f, 19.2f, 0.9f, 0.7f);
        box(trim, -9.6f, 17.1f, 11.55f, 19.2f, 0.9f, 0.65f);

        float seatDepth = 4.5f;
        float seatBack = BRIDGE_CHAIR_Z - seatDepth / 2;
        for (float x : new float[]{-6, 4.2f}) {
            box(trim, x, DECK_TOP, seatBack, 1.8f, 4.5f, 0.85f);
            box(trim, x, DECK_TOP, seatBack + seatDepth - 0.85f, 1.8f, 4.5f, 0.85f);
            box(trim, x, 11, seatBack, 1.8f, 7.5f, 0.85f);
        }
        box(wood, -6.5f, 11.2f, seatBack, 13, BRIDGE_CHAIR_TOP - 11.2f, seatDepth);
        box(wood, -6.5f, 15.8f, seatBack - 0.25f, 13, 3.1f, 0.85f);

        // The drawer face points toward the chair after turning the cabinet clockwise.
        box(0x414347, -10.8f, DECK_TOP, -13.55f, 21.6f, 1.25f, 7.4f);
        panel(Panel.BRIDGE_DRAWERS, 0x686c63, -11.2f, 8.25f, -13.775f, 22.4f, 8.4f, 7.7f);
        box(0x838679, -11.6f, 16.65f, -14.075f, 23.2f, 0.65f, 8.3f);
    }

    private void ballastCrusher() {
        int yellow = 0xd6ac38;
        int chute = 0x777c7d;
        flatDeck(yellow);
        box(STEEL, -9, 8, -13, 18, 4, 26);
        box(yellow, -10, 12, 5, 20, 8, 10);
        box(chute, -4, 20, 10, 3, 2, 3);
        for (int x : new int[]{-9, 6}) box(STEEL, x, 14, 14, 3, 4, 1.5f);
        box(chute, -7, 12, -4, 14, 4, 9);
        box(chute, -9, 16, -6, 2, 6, 11);
        box(chute, 7, 16, -6, 2, 6, 11);
        box(chute, -7, 16, -6, 14, 6, 2);
        box(chute, -7, 16, 3, 14, 6, 2);
        box(STEEL, -5, 10, -14, 10, 3, 12);
        box(yellow, -6, 12, -14, 1, 3, 10);
        box(yellow, 5, 12, -14, 1, 3, 10);
    }

    static double rearAxle(TrainVehicle.Kind kind) {
        if (kind == TrainVehicle.Kind.MODEL_60) return Model60.longitudinal(Model60.AXLE_Z.getFirst());
        double axle = switch (kind) {
            case STEAM_LOCOMOTIVE -> -13;
            case TUNNEL_BORE -> -15;
            case BATTERY_SHUNTER -> -BATTERY_SHUNTER_AXLE;
            case PRR_P5A -> -P5a.OUTER_AXLE;
            default -> -(TRUCK_CENTER + TRUCK_AXLE_OFFSET);
        };
        return axle * kind.length / 40;
    }

    static double frontAxle(TrainVehicle.Kind kind) {
        if (kind == TrainVehicle.Kind.MODEL_60) return Model60.longitudinal(Model60.AXLE_Z.getLast());
        double axle = switch (kind) {
            case STEAM_LOCOMOTIVE -> 14;
            case TUNNEL_BORE -> 13.5;
            case BATTERY_SHUNTER -> BATTERY_SHUNTER_AXLE;
            case PRR_P5A -> P5a.OUTER_AXLE;
            default -> TRUCK_CENTER + TRUCK_AXLE_OFFSET;
        };
        return axle * kind.length / 40;
    }

    static double boreInnerRearAxle() {
        return -10 * TrainVehicle.Kind.TUNNEL_BORE.length / 40;
    }

    static double[] runningAxles(TrainVehicle.Kind kind) {
        if (kind == TrainVehicle.Kind.MODEL_60) {
            return Model60.AXLE_Z.stream().mapToDouble(Model60::longitudinal).sorted().toArray();
        }
        double[] modelOffsets = switch (kind) {
            case STEAM_LOCOMOTIVE -> new double[]{-13, -5, 1, 9, 14};
            case PRR_P5A -> new double[]{-P5a.OUTER_AXLE, -11.6, -6.3, 0, 6.3, 11.6, P5a.OUTER_AXLE};
            case BATTERY_SHUNTER -> new double[]{-BATTERY_SHUNTER_AXLE, BATTERY_SHUNTER_AXLE};
            case TUNNEL_BORE -> new double[]{-15, -10};
            default -> new double[]{-TRUCK_CENTER - TRUCK_AXLE_OFFSET, -TRUCK_CENTER + TRUCK_AXLE_OFFSET,
                TRUCK_CENTER - TRUCK_AXLE_OFFSET, TRUCK_CENTER + TRUCK_AXLE_OFFSET};
        };
        for (int i = 0; i < modelOffsets.length; i++) modelOffsets[i] *= kind.length / 40;
        return modelOffsets;
    }

    static Vec3 batteryShunterSeat() {
        return new Vec3(0, BATTERY_SHUNTER_SEAT_TOP / 16, BATTERY_SHUNTER_SEAT_Z * TrainVehicle.Kind.BATTERY_SHUNTER.length / 40);
    }

    private List<Box> scaled(TrainVehicle.Kind kind) { return scaled(kind.width, kind.length); }

    private List<Box> scaled(float width, float length) {
        float widthScale = width / 2;
        float lengthScale = length / 2.5f;
        return boxes.stream().map(box -> new Box(box.color, box.x * widthScale, box.y,
            box.z * lengthScale, box.width * widthScale, box.height, box.length * lengthScale, box.panel)).toList();
    }

    static List<Box> doors(TrainVehicle.Kind kind, boolean left) {
        var model = new VehicleModels();
        float x = left ? 15.03f : -15.83f;
        model.boxes.add(boxcarDoorPanel(left));
        model.box(STEEL, x - 0.145f, 10.9f, -4.6f, 1.09f, 1.14f, 0.95f);
        return model.scaled(kind);
    }

    private static Box boxcarDoorPanel(boolean left) {
        float x = left ? 15.03f : -15.83f;
        return new Box(FREIGHT_RED, x - 0.065f, 6.95f, -5.95f, 0.93f, 9.45f, 11.9f, Panel.BOXCAR_DOOR);
    }

    static List<Box> buffer() {
        var model = new VehicleModels();
        for (int side : new int[]{-5, 2}) {
            model.box(FLOOR, side - 0.5f, -0.5f, -6, 4, 2, 12);
            for (int step = 0; step < 3; step++) {
                model.box(WHEEL, side, 1.5f, -5 + step * 2, 3, 0.75f + step, 2);
            }
            model.box(STEEL, side, 1.5f, 1, 3, COUPLER_TOP - 2, 2);
            model.box(STEEL, side, COUPLER_BOTTOM + 0.25f, 6.5f, 3, COUPLER_HEIGHT - 0.5f, 0.75f);
        }
        model.box(0xbe2f2b, -6.25f, COUPLER_BOTTOM, 3, 12.5f, COUPLER_HEIGHT, 3.5f);
        model.box(0xe3dcc5, -2, COUPLER_BOTTOM + 0.5f, 6.5f, 4, COUPLER_HEIGHT - 1, 0.25f);
        return model.boxes;
    }

    static List<Box> customCouplers(float width, float length) {
        var model = new VehicleModels();
        model.couplers();
        return model.scaled(width, length);
    }

    private void couplers() {
        box(STEEL, -COUPLER_HALF_WIDTH, COUPLER_BOTTOM, -20, 2 * COUPLER_HALF_WIDTH,
            COUPLER_HEIGHT, 20 - COUPLER_INNER_END);
        box(STEEL, -COUPLER_HALF_WIDTH, COUPLER_BOTTOM, COUPLER_INNER_END, 2 * COUPLER_HALF_WIDTH,
            COUPLER_HEIGHT, 20 - COUPLER_INNER_END);
    }

    private void underframe(boolean lowDeck, boolean standardWheels, float wheelWidthScale, boolean fullSill) {
        if (fullSill) box(STEEL, -14, 4, -18, 28, lowDeck ? 1.5f : 4, 36);
        couplers();
        if (!standardWheels) return;
        for (int end : new int[]{-1, 1}) {
            float center = end * TRUCK_CENTER;
            box(STEEL, -10, 2, center - 2.5f, 20, lowDeck ? 2 : 4, 5);
            for (int axle : new int[]{-1, 1}) {
                float z = center + axle * TRUCK_AXLE_OFFSET - TRUCK_WHEEL_LENGTH / 2;
                box(WHEEL, -12 * wheelWidthScale, 0, z, 4 * wheelWidthScale, lowDeck ? 4 : 6, TRUCK_WHEEL_LENGTH);
                box(WHEEL, 8 * wheelWidthScale, 0, z, 4 * wheelWidthScale, lowDeck ? 4 : 6, TRUCK_WHEEL_LENGTH);
            }
        }
    }

    private void locomotive() {
        box(GOLD, -15, 7, -18, 30, 1.6f, 36);
        box(DARK_GREEN, -14, 8.6f, -17.5f, 28, 1, 35);
        var longHood = panel(Panel.DIESEL_VENTS, GREEN, -10.35f, 9.6f, 4, 20.7f, 8.4f, 13);
        box(DARK_GREEN, -9, 18, 4, 18, 0.7f, 12.5f);
        var shortHood = box(GREEN, -10, 9.6f, -17, 20, 7.1f, 12);
        pairedLettering(Direction.EAST, shortHood, longHood);
        pairedLettering(Direction.WEST, shortHood, longHood);
        box(DARK_GREEN, -9, 16.7f, -17, 18, 0.7f, 12);
        box(STEEL, -2, 18.7f, 7, 4, 0.7f, 2);
        box(STEEL, -4.7f, 9.6f, -3.5f, 9.4f, 1.6f, 5.2f);
        box(STEEL, -4.7f, 11.2f, -3.5f, 9.4f, 1.4f, 1);
        for (int side : new int[]{-1, 1}) {
            float x = side < 0 ? -14 : 12.6f;
            box(GREEN, x, 9.6f, -5.3f, 1.4f, 4, 9.3f);
            for (int end : new int[]{-17, 16}) {
                box(GOLD, x, 9.6f, end, 1, 4.4f, 1);
            }
        }
        box(STEEL, -3, 14.1f, 16.9f, 6, 3.2f, 0.7f);
        box(STEEL, -3, 13.5f, -17.6f, 6, 3, 0.7f);
    }

    static List<Box> headlight(TrainVehicle.Kind kind, int end, boolean lit) {
        var model = new VehicleModels();
        model.box(lit ? 0xffe7a0 : 0x817e60, -2.3f, end > 0 ? 14.5f : 13.9f,
            end > 0 ? 17.6f : -17.75f, 4.6f, 2.25f, 0.15f);
        return model.scaled(kind);
    }

    private void steam() {
        int boiler = 0x313439;
        int smokeBox = 0x41474a;
        box(0x552c2b, -15, 7, -16, 30, 1.25f, 33);
        box(STEEL, -7.5f, 7.8f, -8.4f, 15, 1.5f, 3.3f);
        box(STEEL, -8.5f, 7.8f, 10.8f, 17, 1.5f, 4.2f);
        box(boiler, -11.5f, 9, -10, 23, 8, 22.4f);
        box(boiler, -9, 17, -10, 18, 3, 22.4f);
        box(boiler, -6, 20, -10, 12, 0.6f, 22.4f);
        box(smokeBox, -11.5f, 9, 12.4f, 23, 8, 2);
        box(smokeBox, -9, 17, 12.4f, 18, 3, 2);
        box(STEEL, -5.3f, 18.7f, 8.2f, 10.6f, 4, 3.4f);
        box(WHEEL, -6.6f, 22, 7.8f, 13.2f, 0.8f, 4.2f);
        box(boiler, -5, 20.4f, -2, 10, 1.85f, 4);
        box(GOLD, -2.2f, 20.4f, -8, 4.4f, 1.35f, 1.4f);
        box(LETTERS, -2.9f, 15.25f, 14.4f, 5.8f, 2.2f, 0.85f);
        var numberBoard = box(STEEL, -2.68f, 15.45f, 15.25f, 5.36f, 1.8f, 0.06f);
        lettering.add(new LetteringSurface(Direction.SOUTH,
            new Vec3(0, numberBoard.y() + numberBoard.height() / 2, numberBoard.z() + numberBoard.length()),
            numberBoard.width(), numberBoard.height(), Legend.NUMBER));
        var cab = box(0x552c2b, -14, 8, -17, 28, 5, 8);
        panelLettering(Direction.EAST, cab, Legend.CAB_IDENTITY);
        panelLettering(Direction.WEST, cab, Legend.CAB_IDENTITY);
        box(boiler, -15, 20.7f, -17.4f, 30, 1.25f, 9.1f);
        for (int side : new int[]{-1, 1}) {
            float x = side < 0 ? -14 : 11;
            box(boiler, x, 13, -16.7f, 3, 7.7f, 1.2f);
            box(boiler, x, 13, -10, 3, 7.7f, 1.3f);
            box(boiler, x, 19.2f, -15.5f, 3, 1.5f, 5.6f);
            box(smokeBox, x, 3, 6, 4, 4.5f, 4.8f);
        }
        for (int i = 0; i < 5; i++) box(WHEEL, -13 + i * 5.4f, 3, 16, 4.4f, 4.25f, 2.3f);
    }

    static List<Wheel> steamWheels(TrainVehicle.Kind kind) {
        List<Wheel> wheels = new ArrayList<>();
        for (float z : new float[]{-13, -5, 1, 9, 14}) {
            float radius = z == -5 || z == 1 ? (float) (16 * TrainVehicle.DRIVER_WHEEL_RADIUS) : 2;
            var model = new VehicleModels();
            for (int side : new int[]{-1, 1}) {
                float x = side < 0 ? -12.6f : 8.4f;
                model.box(WHEEL, x, -radius, -radius * 0.61f, 4.2f, 2 * radius, 1.22f * radius);
                model.box(WHEEL, x, -radius * 0.61f, -radius, 4.2f, 1.22f * radius, 2 * radius);
                float face = side < 0 ? x - 0.3f : x + 4.2f;
                model.box(0x787674, face, -0.33f, -radius * 0.9f, 0.3f, 0.66f, 1.8f * radius);
                model.box(0x787674, face, -radius * 0.9f, -0.33f, 0.3f, 1.8f * radius, 0.66f);
            }
            // Wheel diameters are in world units so they remain circular when the chassis length changes.
            var boxes = model.boxes.stream().map(box -> new Box(box.color(), box.x() * kind.width / 2, box.y(),
                box.z(), box.width() * kind.width / 2, box.height(), box.length())).toList();
            wheels.add(new Wheel(radius, z * kind.length / 2.5f, radius, boxes));
        }
        return List.copyOf(wheels);
    }

    static List<Box> steamRods(TrainVehicle.Kind kind) {
        var model = new VehicleModels();
        float length = 6 * kind.length / 2.5f;
        for (int side : new int[]{-1, 1}) {
            float x = side * kind.width * 6.6f;
            model.box(0xa9a7a1, x - 0.27f, -0.37f, -0.47f, 0.54f, 0.74f, length + 0.94f);
        }
        return model.boxes;
    }

    static List<Box> posedSteamGear(TrainVehicle.Kind kind) {
        var boxes = new ArrayList<Box>();
        for (var wheel : steamWheels(kind)) {
            for (var box : wheel.boxes()) boxes.add(offset(box, 0, wheel.y(), wheel.z()));
        }
        var driver = steamWheels(kind).get(1);
        for (var box : steamRods(kind)) boxes.add(offset(box, 0, driver.y(), driver.z() + 1.15f));
        return boxes;
    }

    private static Box offset(Box box, float x, float y, float z) {
        return new Box(box.color(), box.x() + x, box.y() + y, box.z() + z, box.width(), box.height(), box.length(), box.panel());
    }

    private static float tenderBodyY(TrainVehicle.Kind kind, float y) {
        float extraHeight = 16 * (kind.height - TrainVehicle.Kind.TENDER.height);
        return y + (y - TENDER_BODY_BOTTOM) * extraHeight / (TENDER_BODY_TOP - TENDER_BODY_BOTTOM);
    }

    private void tender(TrainVehicle.Kind kind) {
        float deck = tenderBodyY(kind, 14.5f);
        float bunker = tenderBodyY(kind, 16.2f);
        boolean hasSeat = kind == TrainVehicle.Kind.TENDER;
        float coalTop = tenderBodyY(kind, hasSeat ? 16.65f : TENDER_BODY_TOP);
        var side = panel(Panel.TENDER_SIDE, 0x4a3d3b, -15.4f, TENDER_BODY_BOTTOM, -17.7f,
            30.8f, deck - TENDER_BODY_BOTTOM, 35.4f);
        carLettering(side, side.z(), side.z() + side.length(), Legend.SIDE_NUMBER, true);
        box(0x252428, -13, deck, 2, 26, bunker - deck, 14.4f);
        panel(Panel.TENDER_COAL, 0x555354, -11, bunker, 3, 23, coalTop - bunker, 11.1f);
        if (hasSeat) {
            float seat = tenderBodyY(kind, 16.35f);
            box(STEEL, -5.6f, deck, -8, 11.2f, seat - deck, 6);
            box(0x552c2b, -5.6f, seat, -8, 11.2f, tenderBodyY(kind, TENDER_BODY_TOP) - seat, 6);
        }
        box(WHEEL, 8, deck, -14.4f, 4.5f, tenderBodyY(kind, 15.35f) - deck, 4.5f);
    }

    private void shunter() {
        box(GOLD, -15.5f, 7.7f, -17.7f, 31, 1.3f, 35.4f);
        var shortHood = box(0x435f73, -12, 9, -17, 24, 6.4f, 10);
        var longHood = box(0x435f73, -12, 9, 5, 24, 7.5f, 12);
        pairedLettering(Direction.EAST, shortHood, longHood);
        pairedLettering(Direction.WEST, shortHood, longHood);
        box(0x2c4450, -10, 16.4f, 7, 20, 1.1f, 9);
        box(STEEL, -4, 9, -3, 8, 1.8f, 5);
        box(WHEEL, -8, 17.5f, 8, 16, 1.15f, 6.5f);
        box(WHEEL, -8, 15.4f, -14.5f, 16, 1.15f, 6.5f);
    }

    private void p5a() {
        int brunswick = 0x333c31;
        int recessedGreen = 0x222c24;
        int roof = 0x463732;
        box(brunswick, -14.6f, 8.2f, -18.35f, 29.2f, 3.0f, 36.7f);
        box(brunswick, -14.6f, 11.2f, -13.6f, 29.2f, 12.7f, 27.2f);
        box(brunswick, -14.6f, 21.8f, -18.35f, 29.2f, 2.1f, 36.7f);
        carLettering(new Box(brunswick, -14.6f, 8.2f, -18.35f, 29.2f, 15.7f, 36.7f),
            -16.7f, 16.7f, Legend.SIDE_NUMBER, true);
        box(roof, -14.1f, 23.9f, -18.35f, 28.2f, 1.8f, 36.7f);
        box(roof, -11.8f, 25.7f, -16.9f, 23.6f, 0.85f, 33.8f);
        box(roof, -7, 26.55f, -15.7f, 14, 0.73f, 31.4f);
        box(recessedGreen, -15.1f, 7.8f, -18.55f, 30.2f, 1.35f, 37.1f);

        for (int end : new int[]{-1, 1}) {
            float face = end < 0 ? -18.64f : 18.34f;
            float shoe = (float) (end * P5a.PANTOGRAPH_OFFSET * 40 / P5a.LENGTH);
            box(STEEL, -7.8f, 26.1f, shoe - 1.25f, 15.6f, 0.95f, 2.5f);
            float truckCenter = end * (P5a.OUTER_AXLE + 11.6f) / 2;
            box(recessedGreen, -10.3f, 2, truckCenter - 3.6f, 20.6f, 3.9f, 7.2f);
            p5aCab(brunswick, end);
            box(recessedGreen, -3, 16.15f, face, 6, 7.3f, 0.32f);
            for (int side : new int[]{-1, 1}) {
                float sill = side < 0 ? -15.25f : 14.6f;
                box(GOLD, sill, 11.3f, end * 8.4f - 8.4f, 0.65f, 0.37f, 16.8f);
                box(GOLD, sill, 11.95f, end * 8.4f - 8.4f, 0.65f, 0.20f, 16.8f);
                for (int vent = 0; vent < 5; vent++) {
                    float z = end * 7.35f + (vent - 2) * 0.63f;
                    box(recessedGreen, sill, 21.35f, z, 0.65f, 1.9f, 0.31f);
                }
            }
            box(STEEL, -2.25f, 20.9f, end < 0 ? -19.17f : 18.35f, 4.5f, 2.5f, 0.82f);
            box(0xcabb8a, -1.4f, 21.35f, end < 0 ? -19.24f : 19.16f, 2.8f, 1.52f, 0.1f);
            p5aWheel(end * P5a.OUTER_AXLE, 2.05f);
            p5aWheel(end * 11.6f, 2.05f);
        }
        for (float axle : new float[]{-6.3f, 0, 6.3f}) p5aWheel(axle, 4.1f);
    }

    private void p5aCab(int paint, int end) {
        float sideStart = end < 0 ? -18.35f : 13.6f;
        float sideWindow = end < 0 ? -16.45f : 13.93f;
        float front = end < 0 ? -18.35f : 17.85f;
        box(paint, -14.6f, 11.2f, front, 29.2f, 6.85f, 0.5f);
        box(paint, -4.95f, 18.05f, front, 9.9f, 3.75f, 0.5f);
        for (float side : new float[]{-14.6f, 11.0f}) box(paint, side, 18.05f, front, 3.6f, 3.75f, 0.5f);
        for (float side : new float[]{-14.6f, 13.9f}) {
            box(paint, side, 11.2f, sideStart, 0.7f, 6.85f, 4.75f);
            box(WHEEL, side, 18.05f, sideStart, 0.7f, 3.75f, sideWindow - sideStart);
            float afterWindow = sideWindow + 2.5f;
            box(WHEEL, side, 18.05f, afterWindow, 0.7f, 3.75f, sideStart + 4.75f - afterWindow);
        }
        // Put the seat below the side window so the conductor is visible from the trackside.
        box(STEEL, -10, 10.5f, end * 15.05f - 1.5f, 5, 0.38f, 3);
    }

    private void p5aWheel(float axle, float radius) {
        float halfLength = radius * 2.5f / P5a.LENGTH;
        for (int side : new int[]{-1, 1}) {
            float x = side < 0 ? -12.35f : 8.1f;
            box(WHEEL, x, 0, axle - halfLength * 0.63f, 4.25f, 2 * radius, 1.26f * halfLength);
            box(WHEEL, x, 0.37f * radius, axle - halfLength, 4.25f, 1.26f * radius, 2 * halfLength);
            float face = side < 0 ? x - 0.38f : x + 4.25f;
            box(STEEL, face, 0.48f * radius, axle - halfLength * 0.53f, 0.38f, 1.04f * radius, 1.06f * halfLength);
        }
    }

    private void batteryShunter() {
        int blue = 0x375f82;
        int lid = 0x29445a;
        box(STEEL, -10.75f, 2, -13.2f, 21.5f, 3.5f, 26.4f);
        for (int side : new int[]{-1, 1}) {
            float wheelX = side < 0 ? -12.35f : 7.9f;
            float frameX = side < 0 ? -13f : 11.75f;
            box(WHEEL, frameX, 2.3f, -13.3f, 1.25f, 2.5f, 26.6f);
            for (float axle : new float[]{-BATTERY_SHUNTER_AXLE, BATTERY_SHUNTER_AXLE}) {
                box(STEEL, wheelX, 0, axle - 2.35f, 4.45f, 4.4f, 4.7f);
                box(STEEL, wheelX, 0.7f, axle - 3.45f, 4.45f, 3, 6.9f);
                box(0x666b70, side < 0 ? -13.45f : 12.2f, 2.25f, axle - 1.65f, 1.25f, 1.85f, 3.3f);
            }
        }
        var sill = box(blue, -15.55f, 5.15f, -18, 31.1f, 3.1f, 36);
        carLettering(sill, sill.z(), sill.z() + sill.length(), Legend.SIDE_NUMBER, false);
        for (int end : new int[]{-1, 1}) {
            float z = end < 0 ? -18.8f : 18;
            box(GOLD, -14.75f, 5.15f, z, 29.5f, 2.15f, 0.8f);
            for (int side : new int[]{-1, 1}) {
                box(WHEEL, side < 0 ? -14.7f : 10.3f, 4.25f, end < 0 ? -18.6f : 15.2f, 4.4f, 0.8f, 3.4f);
            }
        }

        box(blue, -11.8f, 8.25f, 4.8f, 23.6f, 2.55f, 11.7f);
        box(lid, -12.3f, 10.8f, 4.4f, 24.6f, 0.6f, 12.5f);
        box(GOLD, -0.9f, 9.0f, 16.5f, 1.8f, 1.1f, 0.45f);
        box(STEEL, -3.65f, 8.25f, BATTERY_SHUNTER_SEAT_Z - 2.35f, 7.3f, 1.05f, 4.7f);
        box(WHEEL, -4.45f, 9.3f, BATTERY_SHUNTER_SEAT_Z - 3.3f, 8.9f, BATTERY_SHUNTER_SEAT_TOP - 9.3f, 6.6f);
        box(WHEEL, -4.45f, BATTERY_SHUNTER_SEAT_TOP, BATTERY_SHUNTER_SEAT_Z - 3.3f, 8.9f, 3.15f, 1.05f);
        box(blue, -4, 8.25f, 1.5f, 8, 3.1f, 2.9f);
        box(STEEL, -4.4f, 11.35f, 1.1f, 8.8f, 0.45f, 3.7f);
        box(0xbfc6c8, 1.75f, 11.8f, 2.0f, 0.65f, 1.05f, 0.65f);
        box(0xa64a36, 1.55f, 12.85f, 1.8f, 1.05f, 0.55f, 1.05f);
        box(LETTERS, -2.75f, 11.8f, 2.15f, 1.65f, 0.12f, 1.0f);
    }

    private void flatDeck(int paint) {
        var sill = panel(Panel.FLAT_SILL, paint, -15.25f, 4.4f, -18, 30.5f, 1.7f, 36);
        carLettering(sill, sill.z(), sill.z() + sill.length(), Legend.IDENTITY, false);
        panel(Panel.DECK, 0x815d42, -15.25f, 6.1f, -18, 30.5f, DECK_TOP - 6.1f, 36);
    }

    private void gondola(int paint) {
        float bottom = 4.4f, height = 13 - bottom;
        float halfWidth = GONDOLA_FLOOR_HALF_WIDTH, halfLength = GONDOLA_FLOOR_HALF_LENGTH;
        float thickness = 15.3f - halfWidth;
        panel(Panel.GONDOLA_WALL, paint, -15.3f, bottom, -18, thickness, height, 36);
        var side = panel(Panel.GONDOLA_WALL, paint, halfWidth, bottom, -18, thickness, height, 36);
        carLettering(side, side.z(), side.z() + side.length(), Legend.STACKED_IDENTITY, true);
        box(paint, -halfWidth, bottom, -18, 2 * halfWidth, height, 1);
        box(paint, -halfWidth, bottom, halfLength, 2 * halfWidth, height, 1);
        panel(Panel.DECK, 0x815d42, -halfWidth, bottom, -halfLength, 2 * halfWidth, DECK_TOP - bottom, 2 * halfLength);
    }

    private void boxcar() {
        box(FLOOR, -15.45f, 4.6f, -18, 30.9f, 1.5f, 36);
        box(FREIGHT_RED, -15.45f, 6.1f, -18, 30.9f, 11.4f, 1);
        box(FREIGHT_RED, -15.45f, 6.1f, 17, 30.9f, 11.4f, 1);
        for (int x : new int[]{-15, 14}) {
            float side = x < 0 ? -15.45f : 14;
            var rearPanel = panel(Panel.BOXCAR_WALL, FREIGHT_RED, side, 6.1f, -17, 1.45f, 11.4f, 11);
            var frontPanel = panel(Panel.BOXCAR_WALL, FREIGHT_RED, side, 6.1f, 6, 1.45f, 11.4f, 11);
            boolean east = x > 0;
            Direction direction = east ? Direction.EAST : Direction.WEST;
            var door = boxcarDoorPanel(east);
            float doorFace = east ? door.x() + door.width() : door.x();
            sideLettering(direction, doorFace, 14.1f, door.z(), door.z() + door.length(), 4.2f, Legend.DOOR_RAILROAD);
            panelLettering(direction, east ? rearPanel : frontPanel, Legend.STACKED_IDENTITY);
            box(RIB, side, 16, -6, 1.45f, 1.5f, 12);
            box(RIB, side, 6.1f, -6, 1.45f, 0.85f, 12);
        }
        box(RIB, -15.5f, 17.5f, -18.5f, 31, 0.8f, 37);
        box(LIGHT_FREIGHT_RED, -10, 18.3f, -18, 20, 0.7f, 36);
    }

    private void treecuttersPassengerCar() {
        int paint = 0x46654c;
        flatDeck(paint);
        for (int side : new int[]{-1, 1}) {
            float z = side < 0 ? -17 : 15;
            box(paint, -14, DECK_TOP, z, 28, 7, 2);
            box(paint, -14, DECK_TOP + 7, z, 2, 24, 2);
            box(paint, 12, DECK_TOP + 7, z, 2, 24, 2);
        }
        box(0x2c3530, -15.5f, 37, -18, 31, 1.5f, 36);
        box(0x45544b, -12, 38.5f, -17, 24, 0.7f, 34);
    }

    private void openPassengerCar(boolean trolley) {
        int posts = 0x782e30, roof = 0x333c3a;
        flatDeck(posts);
        for (int end : new int[]{-1, 1}) {
            float z = end * 15 - 1.1f;
            for (int side : new int[]{-1, 1}) {
                float x = side * 13.1f - 1.1f;
                box(posts, x, DECK_TOP, z, 2.2f, 30, 2.2f);
                box(0xb68f53, x - 0.18f, 35.65f, z - 0.18f, 2.56f, 1.2f, 2.56f);
            }
            float seat = end * PASSENGER_SEAT_OFFSET * 40;
            box(WHEEL, -10, DECK_TOP, seat - 1.45f, 20, 3.5f, 2.9f);
            box(0xaa7847, -12, 10.5f, seat - 2.8f, 24, COACH_SEAT_TOP - 10.5f, 5.6f);
            box(0x855133, -12, COACH_SEAT_TOP, seat + 2.25f * (trolley && end > 0 ? -1 : end) - 0.65f, 24, 7.3f, 1.3f);
            box(posts, -13.5f, 7, end < 0 ? -18 : 16.9f, 27, 7.7f, 1.1f);
            box(0xb68f53, -13.8f, 14.7f, end < 0 ? -18 : 16.5f, 27.6f, 0.8f, 1.5f);
        }
        if (trolley) {
            box(STEEL, -1.1f, DECK_TOP, 16, 2.2f, 11, 1.4f);
            box(WHEEL, -2.1f, 17.8f, 15.1f, 4.2f, 1.4f, 2.5f);
            box(GOLD, -0.45f, 19.2f, 16, 0.9f, 2.9f, 0.8f);
            var kind = TrainVehicle.Kind.TROLLEY;
            for (int head = 0; head < 2; head++) {
                float z = (float) (Pantographs.longitudinal(head, kind) * 40 / kind.length);
                float base = (float) (Pantographs.roof(head, kind) * 16);
                box(STEEL, -9, 39.2f, z - 2.4f, 18, base - 39.2f, 4.8f);
            }
        }
        box(roof, -15.8f, 37, -18.75f, 31.6f, 1.1f, 37.5f);
        box(0x48534e, -12.25f, 38.1f, -18.1f, 24.5f, 0.5f, 36.2f);
        box(0x505a55, -7, 38.6f, -17.5f, 14, 0.6f, 35);
    }

    private static final float CRANE_CENTER_X = 7;
    private static final float CRANE_LEVER_X = CRANE_CENTER_X + 5.8f;
    private static final float CRANE_LEVER_Y = 14.35f;
    private static final float CRANE_LEVER_Z = 6.8f;

    private void catenaryCar() {
        flatDeck(CRANE_YELLOW);
        box(STEEL, CRANE_CENTER_X - 8, 7, 3.5f, 16, 1, 6);
        box(WHEEL, CRANE_CENTER_X - 6, 8, 4, 12, 2.5f, 6);
        box(CRANE_YELLOW, CRANE_CENTER_X - 5, 10.5f, 4.5f, 10, 7.5f, 5.5f);
        box(WORK, CRANE_CENTER_X - 5.5f, 12, 10, 11, 4.1f, 1.2f);
        box(WHEEL, CRANE_CENTER_X - 5, 16.1f, 9.6f, 10, 0.85f, 2.0f);
        for (int side : new int[]{-1, 1}) {
            box(STEEL, CRANE_CENTER_X + side * 2.8f - 0.35f, 16.95f, 10.7f, 0.7f, 1.3f, 0.6f);
            box(WHEEL, CRANE_CENTER_X + side * 2.8f - 0.67f, 18.25f, 10.42f, 1.34f, 0.65f, 1.16f);
        }
        box(WHEEL, CRANE_CENTER_X + 5, CRANE_LEVER_Y - 1.55f, CRANE_LEVER_Z - 1.6f, 1.4f, 3.1f, 3.2f);
        box(STEEL, CRANE_LEVER_X - 0.4f, CRANE_LEVER_Y - 0.9f, CRANE_LEVER_Z - 0.85f, 1.1f, 1.8f, 1.7f);

        for (int z : new int[]{-15, 13}) {
            box(WHEEL, -14, 7, z, 15, 1, 2);
            box(STEEL, -14, 8, z, 1, 6.8f, 2);
            box(STEEL, 0, 8, z, 1, 6.8f, 2);
        }
        box(0x866243, 3, 7, -3.7f, 10, 0.8f, 6.6f);
        box(0xab8157, 3, 7.8f, -3.7f, 1, 3.4f, 6.6f);
        box(0xab8157, 12, 7.8f, -3.7f, 1, 3.4f, 6.6f);
        box(0xa57a50, 4, 7.8f, -3.7f, 8, 3.4f, 0.8f);
        box(0xa57a50, 4, 7.8f, 2.1f, 8, 3.4f, 0.8f);
        for (int x : new int[]{2, 12}) {
            box(0x604431, x, 8.4f, -3.1f, 1.2f, 0.9f, 5.4f);
        }
        concreteSupplies();
    }

    private void concreteSupplies() {
        for (int x : new int[]{3, 12}) box(0x6e5035, x, 7, -17.1f, 1.4f, 0.65f, 5.7f);
        for (int z : new int[]{-17, -15, -13}) box(0x9d7953, 2.5f, 7.65f, z, 11.1f, 0.55f, 1.65f);
        for (int x : new int[]{3, 8}) {
            box(0xb5a489, x, 8.2f, -16.7f, 4.7f, 1.25f, 2.35f);
            box(0xccb99a, x + 0.35f, 9.45f, -16.5f, 4, 0.35f, 1.95f);
            box(0xbaaa91, x + 0.35f, 8.2f, -14.1f, 4.65f, 1.35f, 2.35f);
        }
        box(0xc3af90, 5.15f, 9.8f, -16.2f, 5.5f, 1.3f, 3.3f);
        box(0xd0bd9f, 5.55f, 11.1f, -15.95f, 4.7f, 0.4f, 2.8f);

        int tank = 0x618795;
        box(WHEEL, 2.8f, 7, -10.95f, 7, 0.65f, 6.6f);
        box(tank, 2.7f, 8.4f, -10.6f, 7, 3.5f, 5.7f);
        box(tank, 3.2f, 7.65f, -9.9f, 6, 5, 4.3f);
        box(0x355863, 5.1f, 12.65f, -8.8f, 1.85f, 0.6f, 1.7f);
        box(0xae894a, 7.35f, 8.95f, -4.9f, 0.7f, 0.65f, 0.65f);

        // An open pail with a contrasting stripe and a shovel resting inside.
        int pail = 0xcbd0cb, stripe = 0x41647a;
        box(pail, 10.1f, 7, -8.25f, 4.6f, 2.4f, 1.5f);
        box(stripe, 10, 8, -8.29f, 4.8f, 0.75f, 1.58f);
        box(0x8a8880, 10.5f, 9.4f, -8.15f, 3.8f, 0.1f, 1.3f);
        for (float x : new float[]{9.95f, 14.3f}) box(pail, x, 9.4f, -8.34f, 0.55f, 0.55f, 1.68f);
        for (float z : new float[]{-8.34f, -6.85f}) box(pail, 10.5f, 9.4f, z, 3.8f, 0.55f, 0.19f);
        box(STEEL, 11.2f, 9.15f, -7.65f, 1.6f, 2, 0.25f);
        box(0x996944, 11.75f, 11.15f, -7.62f, 0.5f, 3.35f, 0.18f);
        for (float x : new float[]{11.15f, 12.45f}) box(WHEEL, x, 14.5f, -7.66f, 0.4f, 1.05f, 0.26f);
        box(WHEEL, 11.15f, 15.55f, -7.66f, 1.7f, 0.4f, 0.26f);
    }

    static Vec3 cranePivot(TrainVehicle.Kind kind) {
        return new Vec3(CRANE_CENTER_X * kind.width / 32, 19 / 16.0, 8 * kind.length / 40);
    }

    static List<Box> craneBoom(TrainVehicle.Kind kind) {
        var model = new VehicleModels();
        model.box(WHEEL, CRANE_CENTER_X - 3.3f, 18, 4.3f, 6.6f, 2.2f, 7.4f);
        model.box(CRANE_YELLOW, CRANE_CENTER_X - 2, 20.2f, -9, 4, 2.9f, 17);
        model.box(WORK, CRANE_CENTER_X - 1.3f, 20.7f, -14, 2.6f, 1.8f, 5);
        model.box(STEEL, CRANE_CENTER_X - 0.35f, 16.1f, -13.5f, 0.7f, 4.6f, 0.7f);
        model.box(WHEEL, CRANE_CENTER_X - 1.1f, 15.3f, -14, 2.2f, 0.8f, 1.7f);
        return model.scaled(kind);
    }

    static List<Box> craneLamp(TrainVehicle.Kind kind, boolean live) {
        var model = new VehicleModels();
        for (int side : new int[]{-1, 1}) {
            float x = side < 0 ? -16.1f : 15.25f;
            model.box(STEEL, x, 6.6f, 5, 0.85f, 2.3f, 2.35f);
            model.box(live ? CATENARY_GLOW : 0x365247, side < 0 ? x - 0.31f : x + 0.85f,
                6.95f, 5.33f, 0.31f, 1.6f, 1.69f);
        }
        return model.scaled(kind);
    }

    static Vec3 craneLeverPivot(TrainVehicle.Kind kind) {
        return new Vec3(CRANE_LEVER_X * kind.width / 32, CRANE_LEVER_Y / 16.0, CRANE_LEVER_Z * kind.length / 40);
    }

    static float craneLeverAngle(boolean enabled) {
        return enabled ? 45 : -45;
    }

    static Vec3 craneLeverPoint(TrainVehicle.Kind kind, boolean enabled, Vec3 point) {
        return point.zRot((float) Math.toRadians(-craneLeverAngle(enabled))).add(craneLeverPivot(kind));
    }

    static List<Box> craneLeverHandle() {
        return List.of(
            new Box(0xb3b6ac, 0, -0.48f, -0.48f, 3.4f, 0.96f, 0.96f),
            new Box(0xd05239, 3.4f, -0.79f, -0.83f, 1.45f, 1.58f, 1.66f));
    }

    static List<Box> craneCargo(TrainVehicle.Kind kind, int kits) {
        var model = new VehicleModels();
        var mast = CatenaryTower.Mast.BOXES;
        float crossSection = 0.70f;
        float depthToWidth = crossSection * 2 / kind.width;
        float mastLength = (float) ((CatenaryTower.Kind.SINGLE.height + TrackGeometry.RAIL_HEIGHT
            + CatenaryTower.ARM_ABOVE_WIRE + CatenaryTower.MAST_ABOVE_ARM) * 40 / kind.length);
        for (int i = 0; i < kits; i++) {
            float x = -8.62f + (i % 2) * 5.7f;
            float y = 9.085f + (i / 2) * 2.32f;
            for (var section : mast) {
                model.box(section.color(), x + section.x() * depthToWidth, y + section.z() * crossSection,
                    -mastLength / 2, section.width() * depthToWidth, section.length() * crossSection, mastLength);
            }
            model.box(CatenaryTower.INSULATOR_COLOR, 5 + i % 3 * 2.4f, 8.2f,
                -2.55f + i / 3 * 2.55f, 1.6f, 3.5f, 1.6f);
            model.box(0xf0ead2, 4.8f + i % 3 * 2.4f, 10.7f,
                -2.75f + i / 3 * 2.55f, 2.0f, 0.45f, 2.0f);
        }
        return model.scaled(kind);
    }

    static List<Box> treecuttersLantern(TrainVehicle.Kind kind, boolean lit) {
        var model = new VehicleModels();
        model.box(STEEL, -0.8f, 34.5f, 10.2f, 1.6f, 2.5f, 1.6f);
        model.box(STEEL, -3.2f, 33.5f, 7.8f, 6.4f, 1, 6.4f);
        model.box(lit ? LANTERN_GLOW : 0x6e5240, -2.6f, 29.3f, 8.4f, 5.2f, 4.2f, 5.2f);
        model.box(STEEL, -3.2f, 28.3f, 7.8f, 6.4f, 1, 6.4f);
        for (float x : new float[]{-3.1f, 2.4f}) {
            for (float z : new float[]{7.9f, 13.4f}) {
                model.box(STEEL, x, 29.3f, z, 0.7f, 4.2f, 0.7f);
            }
        }
        return model.scaled(kind);
    }

    private void brakeMount(float y) {
        box(STEEL, BRAKE_X - 0.8f, 5.25f, -19, 1.6f, y + 0.45f - 5.25f, 1.4f);
        box(STEEL, BRAKE_X - 0.42f, y - 0.38f, -19.3f, 0.84f, 0.76f, 0.55f);
    }

    private void bore() {
        for (float axle : new float[]{-15, -10, 7.5f, 13.5f}) {
            box(STEEL, -10, 2, axle - 1.6f, 20, 4, 3.2f);
            box(WHEEL, -12, 0, axle - 1.9f, 4, 5, 3.8f);
            box(WHEEL, 8, 0, axle - 1.9f, 4, 5, 3.8f);
        }
        for (int side : new int[]{-1, 1}) {
            box(STEEL, side * BORE_TIRE_X - 1.25f, 6, 12, 2.5f, 10, 3);
        }
        var sill = box(WORK, -14, 8, -17, 28, 4, 34);
        // Keep the lettering between the running gear and uprights on either side.
        carLettering(sill, -9, 9, Legend.STACKED_IDENTITY, false);
        // Exposed operator station at the rear, clear of the spoil path.
        box(STEEL, -12.25f, 12, -16.75f, 24.5f, 0.5f, 6.8f);
        box(WHEEL, -4.2f, 12.5f, -14.35f, 8.4f, 1.7f, 3.6f);
        box(WHEEL, -4.2f, 14.2f, -14.35f, 8.4f, 3.6f, 0.72f);
        box(WORK, 6.7f, 12.5f, -12.45f, 4.25f, 3.8f, 2);
        box(STEEL, 6.4f, 16.3f, -12.6f, 4.8f, 0.55f, 2.3f);
        box(LETTERS, 7.1f, 16.85f, -11.9f, 0.6f, 0.3f, 0.6f);

        // The open hopper feeds a narrow belt along the main beam into the spoil bin.
        box(WHEEL, -6.6f, 16.25f, -9.5f, 13.2f, 1, 18);
        box(0x393632, -6.1f, 17.25f, -9.5f, 12.2f, 0.65f, 18);
        box(STEEL, -8.2f, 15.25f, -9.5f, 2.05f, 2.75f, 18);
        box(STEEL, 6.15f, 15.25f, -9.5f, 2.05f, 2.75f, 18);
        box(0x67523b, -9.5f, 13, -11.9f, 19, 1.25f, 4.75f);
        for (int side : new int[]{-1, 1}) {
            box(WORK, side * 8.95f - 0.55f, 14.25f, -11.9f, 1.1f, 2.45f, 4.75f);
            box(WORK, side * 10.65f - 0.85f, 19.7f, 7.2f, 1.7f, 6.15f, 5.05f);
            box(STEEL, side * 8.85f - 0.9f, 18.7f, 6.9f, 1.8f, 2, 5.35f);
            box(STEEL, side * 11.55f - 0.48f, 25.85f, 6.9f, 0.96f, 0.65f, 5.35f);
            box(WORK, side * 11.1f - 1.7f, 12, -5.5f, 3.4f, 3.25f, 10.5f);
            box(STEEL, side * 13.05f - 0.65f, 16.9f, 8, 1.3f, 4, 6.3f);
        }
        box(WORK, -9.5f, 14.25f, -11.9f, 19, 2.45f, 0.72f);
        box(WORK, -10.95f, 19.7f, 11.5f, 21.9f, 5.7f, 0.95f);

        // A fixed bearing cradle supports the moving cutterhead.
        box(WORK, -11.8f, 12, 13, 23.6f, 9, 4.7f);
        box(STEEL, -9.7f, 20.5f, 14.5f, 19.4f, 14.3f, 2.45f);
        box(WHEEL, -6.8f, 22.2f, 16.95f, 13.6f, 11.6f, 0.95f);
        box(STEEL, -4.7f, 24.4f, 17.9f, 9.4f, 7.25f, 1.08f);
        box(0xb5ae95, -13, 29.5f, 15.2f, 2, 2.15f, 2.15f);
        box(0xb5ae95, 11, 29.5f, 15.2f, 2, 2.15f, 2.15f);
    }

    static List<Box> boreBeltCleat() {
        return List.of(new Box(0x6f6657, -2.65f, 17.9f, 0, 5.3f, 0.34f, 0.5f));
    }

    static List<Box> boreRoadGear() {
        var model = new VehicleModels();
        for (int side : new int[]{-1, 1}) {
            float hub = side * BORE_TIRE_X;
            float bottom = (float) (BoreDrive.RETRACTED_TIRE_CLEARANCE * 16);
            model.box(WHEEL, hub - 2.6f, bottom, 11.5f, 5.2f, 9.6f, 4);
            model.box(WHEEL, hub - 2.5f, bottom + 2.0f, 10.65f, 5, 5.6f, 5.7f);
            model.box(STEEL, hub + side * 2.4f - 0.7f, bottom + 2.4f, 12.3f, 1.4f, 4.8f, 2.4f);
            model.box(0xa9a7a1, hub - 0.65f, bottom + 6, 12.68f, 1.3f, 16, 1.64f);
        }
        return model.scaled(TrainVehicle.Kind.TUNNEL_BORE);
    }

    private void carLettering(Box surface, float rear, float front, Legend identity, boolean nameAbove) {
        float x = surface.x() + surface.width();
        float height = surface.height();
        float y = surface.y() + height / 2;
        float span = front - rear;
        float middle = (rear + front) / 2;
        // With the lettering inset, the name fills at most about a third of the side.
        float nameHalfWidth = span * 0.20f;
        float nameY = nameAbove ? y + height * 0.23f : y;
        float identityY = nameAbove ? y - height * 0.21f : y;
        float nameHeight = nameAbove ? height * 0.46f : height;
        float identityHeight = nameAbove ? height * 0.56f : height;
        float identityWidth = span * 0.29f;
        sideLettering(Direction.EAST, x, nameY, middle - nameHalfWidth, middle + nameHalfWidth, nameHeight, Legend.RAILROAD);
        sideLettering(Direction.WEST, -x, nameY, middle - nameHalfWidth, middle + nameHalfWidth, nameHeight, Legend.RAILROAD);
        sideLettering(Direction.EAST, x, identityY, rear, rear + identityWidth, identityHeight, identity);
        sideLettering(Direction.WEST, -x, identityY, front - identityWidth, front, identityHeight, identity);
    }

    private void pairedLettering(Direction side, Box rearPanel, Box frontPanel) {
        float bottom = Math.max(rearPanel.y(), frontPanel.y());
        float top = Math.min(rearPanel.y() + rearPanel.height(), frontPanel.y() + frontPanel.height());
        float y = (top + bottom) / 2;
        boolean east = side == Direction.EAST;
        sideLettering(side, east ? rearPanel.x() + rearPanel.width() : rearPanel.x(), y,
            rearPanel.z(), rearPanel.z() + rearPanel.length(), top - bottom, east ? Legend.SIDE_NUMBER : Legend.RAILROAD);
        sideLettering(side, east ? frontPanel.x() + frontPanel.width() : frontPanel.x(), y,
            frontPanel.z(), frontPanel.z() + frontPanel.length(), top - bottom, east ? Legend.RAILROAD : Legend.SIDE_NUMBER);
    }

    private void panelLettering(Direction side, Box panel, Legend legend) {
        float x = side == Direction.EAST ? panel.x() + panel.width() : panel.x();
        sideLettering(side, x, panel.y() + panel.height() / 2, panel.z(), panel.z() + panel.length(), panel.height(), legend);
    }

    private void sideLettering(Direction side, float x, float y, float rear, float front, float height, Legend legend) {
        lettering.add(new LetteringSurface(side, new Vec3(x, y, (rear + front) / 2), front - rear, height, legend));
    }

    private Box box(int color, float x, float y, float z, float width, float height, float length) {
        var part = new Box(color, x, y, z, width, height, length);
        boxes.add(part);
        return part;
    }

    private Box panel(Panel panel, int color, float x, float y, float z, float width, float height, float length) {
        var part = new Box(color, x, y, z, width, height, length, panel);
        boxes.add(part);
        return part;
    }
}
