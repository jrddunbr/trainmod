package org.ja4.trainmod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;
import org.joml.Vector3f;

final class CargoStationRenderer implements BlockEntityRenderer<CargoStation.Machine, CargoStationRenderer.State> {
    static final float PIVOT = 0.42f;
    private static final int YELLOW = 0xc9912e;
    private static final int STEEL = 0x4c5156;
    private static final int RAIL = 0x777d81;
    private static final int RIM = 0x676b6c;
    private static final float DECK_TOP = (float) (16 * (CargoStation.CRADLE_DECK_HEIGHT - TrackGeometry.RAIL_HEIGHT - PIVOT));
    private static final int SEGMENTS = 16;
    private static final float RADIUS = 21f;
    private static final net.minecraft.client.renderer.rendertype.RenderType MATERIAL = RenderTypes.entityCutout(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "textures/entity/paint.png"));

    private final ModelPart rim = ring(RADIUS, RADIUS + 2.8f, 1.4f, 0.8f);
    private final ModelPart rimTrim = ring(RADIUS - 1.6f, RADIUS, 0.8f, 0);
    private final Map<Integer, ModelPart> cradle = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(STEEL, -8f, DECK_TOP - 1.5f, -24f, 16f, 1.5f, 48f),
        new VehicleModels.Box(YELLOW, -20f, -10f, -24f, 3f, 4f, 48f),
        new VehicleModels.Box(YELLOW, 17f, -10f, -24f, 3f, 4f, 48f),
        new VehicleModels.Box(YELLOW, -20f, 11f, -24f, 3f, 3f, 48f),
        new VehicleModels.Box(YELLOW, 17f, 11f, -24f, 3f, 3f, 48f),
        new VehicleModels.Box(STEEL, -18f, -11f, -24f, 36f, 2.1f, 2f),
        new VehicleModels.Box(STEEL, -18f, -11f, -1f, 36f, 2.1f, 2f),
        new VehicleModels.Box(STEEL, -18f, -11f, 22f, 36f, 2.1f, 2f)));
    private final Map<Integer, ModelPart> rails = TrainClient.bakeColoredCubes(cradleRails());
    private final Map<Integer, ModelPart> clamps = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(STEEL, -17f, 8f, -14f, 11f, 3f, 2.4f),
        new VehicleModels.Box(STEEL, -17f, 8f, 11.6f, 11f, 3f, 2.4f),
        new VehicleModels.Box(STEEL, 6f, 8f, -14f, 11f, 3f, 2.4f),
        new VehicleModels.Box(STEEL, 6f, 8f, 11.6f, 11f, 3f, 2.4f)));
    private final Map<Integer, ModelPart> signalHousing = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(STEEL, -2.5f, -18, -2.5f, 5, 2, 5),
        new VehicleModels.Box(STEEL, -1, -16, -1, 2, 27, 2),
        new VehicleModels.Box(0x282c30, -3, 11, -2, 6, 7, 4)));
    private final ModelPart signalLens = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(0xffffff, -2, 12.5f, 2, 4, 4, 0.5f))).get(0xffffff);
    private final ModelPart fluidLens = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(0xffffff, -1.6f, 15.4f, -1.6f, 3.2f, 1.2f, 3.2f),
        new VehicleModels.Box(0xffffff, -1.05f, 16.6f, -1.05f, 2.1f, 0.45f, 2.1f))).get(0xffffff);

    private static ModelPart ring(float inner, float outer, float halfDepth, float trimDepth) {
        var faces = new ArrayList<ModelPart.Cube>();
        // Neighboring segments share radial edges. They have no coplanar extensions or internal end caps.
        for (int i = 0; i < SEGMENTS; i++) {
            double start = i * 2 * Math.PI / SEGMENTS;
            double end = (i + 1) % SEGMENTS * 2 * Math.PI / SEGMENTS;
            var a = rimPoint(inner, start, halfDepth);
            var b = rimPoint(outer, start, halfDepth);
            var c = rimPoint(outer, end, halfDepth);
            var d = rimPoint(inner, end, halfDepth);
            var e = rimPoint(inner, start, -halfDepth);
            var f = rimPoint(outer, start, -halfDepth);
            var g = rimPoint(outer, end, -halfDepth);
            var h = rimPoint(inner, end, -halfDepth);
            rimFace(faces, a, b, c, d);
            rimFace(faces, h, g, f, e);
            if (trimDepth != 0) {
                rimFace(faces, f, g, c, b);
                rimFace(faces, h, e, rimPoint(inner, start, -trimDepth), rimPoint(inner, end, -trimDepth));
                rimFace(faces, rimPoint(inner, end, trimDepth), rimPoint(inner, start, trimDepth), a, d);
            } else {
                rimFace(faces, h, e, a, d);
            }
        }
        return new ModelPart(faces, Map.of());
    }

    private static Vec3 rimPoint(float radius, double angle, float z) {
        return new Vec3(radius * Math.cos(angle), radius * Math.sin(angle), z);
    }

    private static void rimFace(List<ModelPart.Cube> faces, Vec3 a, Vec3 b, Vec3 c, Vec3 d) {
        var cube = new ModelPart.Cube(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, false, 16, 16, Set.of(Direction.UP));
        var normal = b.subtract(a).cross(c.subtract(a)).normalize();
        cube.polygons[0] = new ModelPart.Polygon(new ModelPart.Vertex[]{rimVertex(a), rimVertex(b), rimVertex(c), rimVertex(d)},
            new Vector3f((float) normal.x, (float) normal.y, (float) normal.z));
        faces.add(cube);
    }

    private static ModelPart.Vertex rimVertex(Vec3 point) {
        return new ModelPart.Vertex((float) point.x, (float) point.y, (float) point.z, 0.5f, 0.5f);
    }

    private static List<VehicleModels.Box> cradleRails() {
        var boxes = new ArrayList<VehicleModels.Box>();
        float gauge = (float) (16 * SwitchLayout.GAUGE);
        float railhead = -16 * PIVOT;
        float headWidth = (float) (32 * RailProfile.TOP_HALF_WIDTH);
        for (float x : new float[]{-gauge, gauge}) {
            boxes.add(new VehicleModels.Box(RAIL, x - headWidth / 2, railhead - 0.43f, -24, headWidth, 0.43f, 48));
            boxes.add(new VehicleModels.Box(STEEL, x - 0.224f, railhead - 0.976f, -24, 0.448f, 0.546f, 48));
            boxes.add(new VehicleModels.Box(STEEL, x - 0.624f, railhead - 1.2f, -24, 1.248f, 0.224f, 48));
        }
        return List.copyOf(boxes);
    }

    static final class State extends BlockEntityRenderState {
        @Nullable Vec3 pivot;
        float yaw;
        float angle;
        int signalColor;
        boolean fluidLamp;
    }

    @Override
    public State createRenderState() { return new State(); }

    @Override
    public AABB getRenderBoundingBox(CargoStation.Machine machine) {
        return new AABB(machine.getBlockPos()).minmax(new AABB(machine.center()).inflate(2));
    }

    @Override
    public void extractRenderState(CargoStation.Machine machine, State state, float partial, Vec3 camera,
                                   ModelFeatureRenderer.@Nullable CrumblingOverlay breaking) {
        BlockEntityRenderer.super.extractRenderState(machine, state, partial, camera, breaking);
        state.pivot = null;
        state.fluidLamp = machine.kind.fluid && machine.transferFrame();
        if (state.fluidLamp) {
            state.signalColor = machine.loading() ? 0x48f47a : 0xffa126;
            return;
        }
        if (machine.kind != CargoStation.Kind.ROTARY_UNLOADER || machine.getLevel() == null) return;
        var point = TrackGeometry.origin(machine.center());
        state.pivot = point.subtract(Vec3.atLowerCornerOf(machine.getBlockPos())).add(0, PIVOT, 0);
        state.yaw = -machine.facing().toYRot();
        state.angle = 0;
        state.signalColor = switch (machine.rotarySignal()) {
            case RED -> 0xff3737;
            case GREEN -> 0x48f47a;
            case ORANGE -> 0xffa126;
        };
        for (var car : machine.getLevel().getEntitiesOfClass(TrainVehicle.class, AABB.ofSize(point, 1, 2, 1),
            vehicle -> vehicle.kind == TrainVehicle.Kind.GONDOLA)) {
            float angle = car.dumpAngle(partial);
            if (angle != 0) {
                state.angle = Math.abs(angle);
                break;
            }
        }
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.fluidLamp) {
            pose.pushPose();
            pose.translate(0.5, 0, 0.5);
            collector.submitModelPart(fluidLens, pose, MATERIAL, LightCoordsUtil.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY, null, 0xff000000 | state.signalColor, 0);
            pose.popPose();
            return;
        }
        if (state.pivot == null) return;
        pose.pushPose();
        pose.translate(state.pivot.x, state.pivot.y, state.pivot.z);
        pose.rotateDegrees(Axis.YP, state.yaw);
        for (int end : new int[]{-1, 1}) {
            pose.pushPose();
            pose.translate(1.47, 0, 1.72 * end);
            if (end < 0) pose.rotateDegrees(Axis.YP, 180);
            submit(signalHousing, state, pose, collector);
            collector.submitModelPart(signalLens, pose, MATERIAL, LightCoordsUtil.FULL_BRIGHT,
                OverlayTexture.NO_OVERLAY, null, 0xff000000 | state.signalColor, 0);
            pose.popPose();
        }
        pose.rotateDegrees(Axis.ZP, state.angle);
        submit(cradle, state, pose, collector);
        submit(rails, state, pose, collector);
        for (int end : new int[]{-1, 1}) {
            pose.pushPose();
            pose.translate(0, 0, 1.25 * end);
            collector.submitModelPart(rim, pose, MATERIAL, state.lightCoords,
                OverlayTexture.NO_OVERLAY, null, 0xff000000 | RIM, 0);
            collector.submitModelPart(rimTrim, pose, MATERIAL, state.lightCoords,
                OverlayTexture.NO_OVERLAY, null, 0xff000000 | YELLOW, 0);
            pose.popPose();
        }
        if (state.angle > 0) submit(clamps, state, pose, collector);
        pose.popPose();
    }

    private static void submit(Map<Integer, ModelPart> parts, State state, PoseStack pose, SubmitNodeCollector collector) {
        parts.forEach((color, part) -> collector.submitModelPart(part, pose, MATERIAL, state.lightCoords,
            OverlayTexture.NO_OVERLAY, null, 0xff000000 | color, 0));
    }
}
