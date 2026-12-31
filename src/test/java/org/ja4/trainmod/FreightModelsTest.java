package org.ja4.trainmod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class FreightModelsTest {
    @Test
    void letteringSitsOnModelFacesAndReadsLeftToRightOnBothSides() {
        for (var kind : TrainVehicle.Kind.BUILT_INS) {
            var surfaces = VehicleModels.letteringSurfaces(kind);
            var faces = new ArrayList<>(VehicleModels.visibleFaces(VehicleModels.bodyBoxes(kind)));
            if (kind == TrainVehicle.Kind.BOXCAR) {
                faces.addAll(VehicleModels.visibleFaces(VehicleModels.doors(kind, true)));
                faces.addAll(VehicleModels.visibleFaces(VehicleModels.doors(kind, false)));
            }
            boolean steam = kind.steam();
            var expectedIdentity = switch (kind) {
                case STEAM_LOCOMOTIVE, MODEL_60 -> VehicleModels.Legend.CAB_IDENTITY;
                case N6B_CABOOSE -> VehicleModels.Legend.NUMBER;
                case CUSTOM -> throw new AssertionError("Expected a built-in railcar");
                case LOCOMOTIVE, TENDER, MODEL_60_TENDER, ELECTRIC_SHUNTER, BATTERY_SHUNTER, PRR_P5A, TANK_CAR -> VehicleModels.Legend.SIDE_NUMBER;
                case GONDOLA, BOXCAR, BALLAST_CAR, TUNNEL_BORE -> VehicleModels.Legend.STACKED_IDENTITY;
                case FLATCAR, LONG_FLATCAR, TREECUTTERS_PASSENGER_CAR, CATENARY_CAR, OPEN_PASSENGER_CAR, TROLLEY,
                    BRIDGE_CAR, BALLAST_CRUSHER, WELL_CAR, SLEEPING_CAR, SECURITY_CAR -> VehicleModels.Legend.IDENTITY;
            };
            assertEquals(kind == TrainVehicle.Kind.MODEL_60 ? 2 : steam ? 3 : 4, surfaces.size(), kind.id());
            for (var direction : List.of(Direction.EAST, Direction.WEST)) {
                var side = surfaces.stream().filter(surface -> surface.outward() == direction).toList();
                var identity = side.stream().filter(surface -> !surface.legend().isName()).findFirst().orElseThrow();
                assertEquals(expectedIdentity, identity.legend(), kind.id());
                if (steam) {
                    assertEquals(1, side.size());
                    continue;
                }
                var name = side.stream().filter(surface -> surface.legend().isName()).findFirst().orElseThrow();
                if (kind == TrainVehicle.Kind.N6B_CABOOSE) {
                    assertEquals(name.center().z, identity.center().z, 0.00001, kind.id());
                    assertTrue(name.center().y > identity.center().y, kind.id());
                } else {
                    assertTrue((name.center().z - identity.center().z) * direction.getStepX() > 0, kind.id());
                }
                if (kind != TrainVehicle.Kind.LOCOMOTIVE && kind != TrainVehicle.Kind.ELECTRIC_SHUNTER) {
                    assertEquals(0, name.center().z, 0.00001, kind.id());
                }
            }
            for (var surface : surfaces) {
                var center = surface.center().scale(16);
                assertTrue(faces.stream().filter(face -> face.direction() == surface.outward()).anyMatch(face -> {
                    var box = face.bounds();
                    boolean onSide = face.direction().getAxis() == Direction.Axis.X;
                    double plane = onSide ? box.x() : box.z();
                    double axis = onSide ? center.x : center.z;
                    double start = onSide ? box.z() : box.x();
                    double end = start + (onSide ? box.length() : box.width());
                    double across = onSide ? center.z : center.x;
                    return Math.abs(axis - plane) < 0.00001 && across >= start - 0.00001 && across <= end + 0.00001
                        && center.y >= box.y() - 0.00001 && center.y <= box.y() + box.height() + 0.00001;
                }), kind.id() + " " + surface);
            }
            if (kind == TrainVehicle.Kind.STEAM_LOCOMOTIVE) assertTrue(surfaces.stream().anyMatch(surface ->
                surface.outward() == Direction.SOUTH && surface.legend() == VehicleModels.Legend.NUMBER));
        }
    }

    @Test
    void paintedNamesDropRailroadAndRailwayAsWholeWords() {
        assertEquals("PENNSYLVANIA", VehicleLettering.paintedRailroadName("Pennsylvania Railroad"));
        assertEquals("NORTH COAST", VehicleLettering.paintedRailroadName("North rAiLrOaD Coast"));
        assertEquals("RAILROADERS", VehicleLettering.paintedRailroadName("Railroaders Railway"));
        assertEquals("RAILWAYMEN", VehicleLettering.paintedRailroadName("Railwaymen Railroad"));
        assertEquals("", VehicleLettering.paintedRailroadName("Railroad"));
    }

    @Test
    void adjacentPanelsWithTheSamePaintShareExteriorFaces() {
        var first = new VehicleModels.Box(0, 0, 0, 0, 1, 1, 1);
        var adjoining = new VehicleModels.Box(0, 1, 0, 0, 1, 1, 1);
        var separated = new VehicleModels.Box(0, 1.125f, 0, 0, 1, 1, 1);
        var differentPaint = new VehicleModels.Box(1, 1, 0, 0, 1, 1, 1);
        assertEquals(6, VehicleModels.visibleFaces(List.of(first, adjoining)).size());
        assertEquals(12, VehicleModels.visibleFaces(List.of(first, separated)).size());
        assertEquals(10, VehicleModels.visibleFaces(List.of(first, differentPaint)).size());
    }

    @Test
    void gondolaAndBallastCarHaveOneOpenTub() {
        for (var kind : List.of(TrainVehicle.Kind.GONDOLA, TrainVehicle.Kind.BALLAST_CAR)) {
            var faces = VehicleModels.visibleFaces(VehicleModels.bodyBoxes(kind));
            var deck = faces.stream().filter(face -> face.panel() == VehicleModels.Panel.DECK).toList();
            assertEquals(1, deck.size(), kind.id());
            var floor = deck.getFirst().bounds();
            assertEquals(7, floor.y(), 0.00001, kind.id());
            assertEquals(VehicleModels.GONDOLA_FLOOR_HALF_WIDTH * kind.width, floor.width(), 0.00001, kind.id());
            assertEquals(VehicleModels.GONDOLA_FLOOR_HALF_LENGTH * 2 * kind.length / 2.5f,
                floor.length(), 0.00001, kind.id());
            var sides = faces.stream().filter(face -> face.panel() == VehicleModels.Panel.GONDOLA_WALL).toList();
            assertEquals(2, sides.size(), kind.id());
            for (var side : sides) {
                assertEquals(13, side.bounds().y() + side.bounds().height(), 0.00001, kind.id());
                Direction inside = side.direction().getOpposite();
                float edge = inside == Direction.EAST ? floor.x() : floor.x() + floor.width();
                assertTrue(faces.stream().anyMatch(face -> face.direction() == inside
                    && Math.abs(face.bounds().x() - edge) < 0.00001
                    && Math.abs(face.bounds().y() - floor.y()) < 0.00001), kind.id());
            }
        }
    }

    @Test
    void vehiclesHaveNoOverlappingCoplanarFaces() {
        var models = new ArrayList<List<VehicleModels.Box>>();
        for (var kind : TrainVehicle.Kind.BUILT_INS) models.add(VehicleModels.forKind(kind));
        models.add(VehicleModels.buffer());
        for (var model : models) {
            var faces = VehicleModels.visibleFaces(model);
            for (int i = 0; i < faces.size(); i++) {
                var a = faces.get(i);
                for (int j = i + 1; j < faces.size(); j++) {
                    var b = faces.get(j);
                    int axis = a.direction().getAxis().ordinal();
                    if (axis != b.direction().getAxis().ordinal()) continue;
                    float[] first = bounds(a.bounds());
                    float[] second = bounds(b.bounds());
                    if (Math.abs(first[axis] - second[axis]) > 0.00001) continue;
                    int u = (axis + 1) % 3, v = (axis + 2) % 3;
                    assertTrue(overlap(first, second, u) < 0.00002 || overlap(first, second, v) < 0.00002,
                        "Coplanar faces overlap: " + a + ", " + b);
                }
            }
        }
    }

    @Test
    void handbrakeMountsConnectTheWheelToEveryFreightBody() {
        for (var kind : TrainVehicle.Kind.BUILT_INS) {
            if (kind.powered) continue;
            var parts = VehicleModels.withBrakeMount(kind);
            var shaft = bounds(parts.getLast());
            var mount = bounds(parts.get(parts.size() - 2));
            float x = (float) (kind.brakeWheelOffset() * 16);
            float y = kind.brakeWheelHeight();
            var center = VehicleModels.brakeWheel(kind).stream().map(FreightModelsTest::bounds)
                .filter(wheel -> wheel[0] < 0 && wheel[3] > 0 && wheel[1] < 0 && wheel[4] > 0).findFirst().orElseThrow();
            center[0] += x;
            center[3] += x;
            center[1] += y;
            center[4] += y;
            assertTrue(intersects(center, shaft), kind.id() + " wheel to shaft");
            assertTrue(intersects(shaft, mount), kind.id() + " shaft to mount");
            assertTrue(VehicleModels.bodyBoxes(kind).stream().map(FreightModelsTest::bounds).anyMatch(body -> intersects(body, mount)),
                kind.id() + " mount to body");
        }
    }

    @Test
    void boilerSaddlesReachTheFrameAndBoiler() {
        var boxes = VehicleModels.bodyBoxes(TrainVehicle.Kind.STEAM_LOCOMOTIVE);
        var frame = boxes.stream().filter(box -> box.y() == 4).findFirst().map(FreightModelsTest::bounds).orElseThrow();
        var saddles = boxes.stream().filter(box -> box.y() == 7.8f).toList();
        assertEquals(2, saddles.size());
        for (var saddle : saddles) {
            var support = bounds(saddle);
            assertTrue(intersects(frame, support), "Saddle reaches the frame");
            assertTrue(boxes.stream().filter(box -> box.y() == 9).map(FreightModelsTest::bounds)
                .anyMatch(boiler -> intersects(boiler, support)), "Saddle reaches the boiler");
        }
    }

    @Test
    void vehiclePanelsUseSquareTexelsInWorldAndInventory() {
        var faces = new ArrayList<VehicleModels.Face>();
        for (var kind : TrainVehicle.Kind.BUILT_INS) faces.addAll(VehicleModels.visibleFaces(VehicleModels.forKind(kind)));
        faces.addAll(VehicleModels.visibleFaces(VehicleModels.doors(TrainVehicle.Kind.BOXCAR, true)));
        faces.addAll(VehicleModels.visibleFaces(VehicleModels.doors(TrainVehicle.Kind.BOXCAR, false)));
        for (var face : faces) {
            if (face.panel() == null) continue;
            var box = face.bounds();
            var pattern = VehiclePaint.Pattern.of(face.source());
            var region = VehiclePaint.REGIONS.get(pattern);
            float u0 = face.panelU(box.x(), box.z()), u1 = face.panelU(box.x() + box.width(), box.z() + box.length());
            float v0 = face.panelV(box.y(), box.z()), v1 = face.panelV(box.y() + box.height(), box.z() + box.length());
            float u = (face.direction().getAxis() == Direction.Axis.X ? box.length() : box.width()) * VehiclePaint.TEXELS_PER_UNIT;
            float v = (face.panel().onTop() ? box.length() : box.height()) * VehiclePaint.TEXELS_PER_UNIT;
            assertEquals(u, Math.abs(region.u(u1) - region.u(u0)) * VehiclePaint.ATLAS_WIDTH, 0.0001, face.panel().name());
            assertEquals(v, Math.abs(region.v(v1) - region.v(v0)) * VehiclePaint.ATLAS_HEIGHT, 0.0001, face.panel().name());
            assertEquals(u, Math.abs(pattern.itemU(u1) - pattern.itemU(u0)) * pattern.itemWidth() / 16, 0.0001, face.panel().name());
            assertEquals(v, Math.abs(pattern.itemV(v1) - pattern.itemV(v0)) * pattern.itemHeight() / 16, 0.0001, face.panel().name());
        }
    }

    private static float[] bounds(VehicleModels.Box b) {
        return new float[]{b.x(), b.y(), b.z(), b.x() + b.width(), b.y() + b.height(), b.z() + b.length()};
    }

    private static double overlap(float[] a, float[] b, int axis) {
        return Math.min(a[3 + axis], b[3 + axis]) - Math.max(a[axis], b[axis]);
    }

    private static boolean intersects(float[] a, float[] b) {
        return overlap(a, b, 0) > 0 && overlap(a, b, 1) > 0 && overlap(a, b, 2) > 0;
    }

    @Test
    void tunnelBoreFitsTheStandardLoadingGauge() {
        var kind = TrainVehicle.Kind.TUNNEL_BORE;
        assertEquals(TrainVehicle.Kind.CATENARY_CAR.width, kind.width);
        assertEquals(TrainVehicle.Kind.CATENARY_CAR.height, kind.height);
        var boxes = new ArrayList<>(VehicleModels.forKind(kind));
        boxes.addAll(VehicleModels.boreRoadGear());
        boxes.addAll(BoreCutter.stowedBoxes());
        for (var box : boxes) {
            assertTrue(box.x() >= -kind.width * 8 && box.x() + box.width() <= kind.width * 8,
                "Bore part exceeds loading width: " + box);
            assertTrue(box.z() >= -kind.length * 8 - 0.0001 && box.z() + box.length() <= kind.length * 8 + 0.0001,
                "Bore part extends past the couplers: " + box);
            assertTrue(box.y() + box.height() + TrackGeometry.RAIL_HEIGHT * 16 < CatenaryTower.MAST_MODEL_HEIGHT,
                "Stowed bore part is taller than a catenary pole: " + box);
        }
    }

    @Test
    void boreCutterOpensToTheCutProfile() {
        var pose = BoreCutter.pose(1);
        float tip = BoreCutter.PETAL.getLast().y() + BoreCutter.PETAL.getLast().height();
        var top = pose.point(new Vec3(0, tip, 0), 0, 0).scale(1 / 16.0);
        var right = pose.point(new Vec3(0, tip, 0), BoreCutter.PETALS * 3 / 4, 0).scale(1 / 16.0);
        var bottom = pose.point(new Vec3(0, tip, 0), BoreCutter.PETALS / 2, 0).scale(1 / 16.0);
        var left = pose.point(new Vec3(0, tip, 0), BoreCutter.PETALS / 4, 0).scale(1 / 16.0);
        assertEquals(TrackWork.BORE_CUT_HEIGHT, top.y - bottom.y, 0.005);
        assertEquals(TrackWork.BORE_CUT_WIDTH, right.x - left.x, 0.005);
        assertEquals(0, bottom.y + TrackGeometry.RAIL_HEIGHT, 0.005);
    }

    @Test
    void wheelPairsCenterUnderTheirTruckFrames() {
        for (var kind : TrainVehicle.Kind.BUILT_INS) {
            if (kind.steam() || kind == TrainVehicle.Kind.TUNNEL_BORE) continue;
            var boxes = VehicleModels.bodyBoxes(kind);
            var wheels = boxes.stream().filter(box -> box.y() == 0 && box.x() > 0)
                .mapToDouble(box -> (box.z() + box.length() / 2) / 16).sorted().toArray();
            var frames = boxes.stream().filter(box -> box.y() == 2 && box.x() < 0 && box.x() + box.width() > 0)
                .mapToDouble(box -> (box.z() + box.length() / 2) / 16).sorted().toArray();
            int truckCount = kind == TrainVehicle.Kind.BATTERY_SHUNTER ? 1 : 2;
            boolean p5a = kind == TrainVehicle.Kind.PRR_P5A;
            assertEquals(2 * truckCount + (p5a ? 3 : 0), wheels.length, kind.id());
            if (p5a) {
                assertEquals(0, wheels[3], 0.00001, "The P5a's middle driver sits at the chassis center");
                assertEquals(-wheels[2], wheels[4], 0.00001, "The other P5a drivers flank the center axle");
            }
            assertEquals(truckCount, frames.length, kind.id());
            assertEquals(-frames[0], frames[truckCount - 1], 0.00001, kind.id());
            for (int truck = 0; truck < truckCount; truck++) {
                int firstWheel = truck == 0 ? 0 : wheels.length - 2;
                assertEquals(frames[truck], (wheels[firstWheel] + wheels[firstWheel + 1]) / 2, 0.00001, kind.id());
            }
            assertEquals(wheels[0], VehicleModels.rearAxle(kind), 0.00001, kind.id());
            assertEquals(wheels[wheels.length - 1], VehicleModels.frontAxle(kind), 0.00001, kind.id());
        }
    }

    @Test
    void model60WheelFacesAlignWithTheInsideEdgesOfTheRailHeads() throws IOException {
        double railInnerEdge = CurveBanking.GAUGE / 2 - RailProfile.TOP_HALF_WIDTH;
        for (int axle = 1; axle <= 3; axle++) {
            String asset = "/assets/trainmod/models/item/model_60/axle_" + axle + ".json";
            try (var reader = new InputStreamReader(getClass().getResourceAsStream(asset), StandardCharsets.UTF_8)) {
                var elements = JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("elements");
                var closest = new double[]{Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
                for (var element : elements) {
                    double x = (element.getAsJsonObject().getAsJsonArray("from").get(0).getAsDouble() - 8)
                        * Model60.RENDER_SCALE / 16;
                    int side = x < 0 ? 0 : 1;
                    closest[side] = Math.min(closest[side], Math.abs(x));
                }
                assertEquals(railInnerEdge, closest[0], 0.001, asset);
                assertEquals(railInnerEdge, closest[1], 0.001, asset);
            }
        }
    }

    @Test
    void model60TenderWidensTheBodyAndKeepsTheStandardWheelGauge() {
        var standard = TrainVehicle.Kind.TENDER;
        var large = TrainVehicle.Kind.MODEL_60_TENDER;
        assertEquals(Model60.WIDTH, large.width);
        assertTrue(large.width > standard.width && large.length > standard.length && large.height > standard.height);
        var wheels = VehicleModels.bodyBoxes(large).stream().filter(box -> box.y() == 0 && box.x() > 0).toList();
        double railInnerEdge = CurveBanking.GAUGE / 2 - RailProfile.TOP_HALF_WIDTH;
        assertEquals(4, wheels.size());
        for (var wheel : wheels) {
            assertEquals(railInnerEdge, wheel.x() / 16, 0.01);
        }
        double top = VehicleModels.bodyBoxes(large).stream().mapToDouble(box -> box.y() + box.height()).max().orElseThrow();
        assertEquals(large.height, top / 16, 0.001);
    }

    @Test
    void miniatureBodiesFitTheirVehicleBoundsAndAlignWithTheLocomotiveCoupler() {
        for (var kind : List.of(TrainVehicle.Kind.FLATCAR, TrainVehicle.Kind.GONDOLA, TrainVehicle.Kind.BOXCAR)) {
            var boxes = VehicleModels.forKind(kind);
            double tallest = boxes.stream().mapToDouble(box -> box.y() + box.height()).max().orElseThrow();
            assertEquals(kind.height * 16, tallest, 0.001, kind.id());
            for (var box : boxes) {
                assertTrue(box.x() >= -kind.width * 8 && box.x() + box.width() <= kind.width * 8, kind.id());
            }
            var coupler = boxes.stream().filter(box -> Math.abs(box.z() + kind.length * 8) < 0.001)
                .findFirst().orElseThrow();
            var locomotiveCoupler = VehicleModels.forKind(TrainVehicle.Kind.LOCOMOTIVE).stream()
                .filter(box -> Math.abs(box.z() + TrainVehicle.Kind.LOCOMOTIVE.length * 8) < 0.001)
                .findFirst().orElseThrow();
            assertEquals(locomotiveCoupler.y(), coupler.y(), 0.001, kind.id());
            assertEquals(locomotiveCoupler.height(), coupler.height(), 0.001, kind.id());
        }
    }
}
