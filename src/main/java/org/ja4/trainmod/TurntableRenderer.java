package org.ja4.trainmod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class TurntableRenderer implements BlockEntityRenderer<Turntable.Machine, TurntableRenderer.State> {
    private static final int SEGMENTS = 32;
    private static final float WALL_RADIUS = 52.8f;
    private static final float RIM_WIDTH = (float) (2 * WALL_RADIUS * Math.tan(Math.PI / SEGMENTS));
    private static final float BRIDGE_END = (float) (16 * Turntable.BRIDGE_RADIUS);
    private static final int STONE = 0x686761;
    private static final int COPING = 0x96928a;
    private static final int STEEL = 0x394046;
    private static final int RAIL = 0x939794;
    private static final int TIMBER = 0x6b5440;
    private static final int SAFETY = 0xc69843;
    private static final net.minecraft.client.renderer.rendertype.RenderType MATERIAL = RenderTypes.entityCutout(Identifier.fromNamespaceAndPath(Trainmod.ID, "textures/entity/paint.png"));

    private final Font font;
    private final Map<Integer, ModelPart> rim = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(STONE, -RIM_WIDTH / 2, -13, WALL_RADIUS, RIM_WIDTH + 0.2f, 13, 2.3f),
        new VehicleModels.Box(COPING, -RIM_WIDTH / 2, -1.6f, WALL_RADIUS - 0.6f, RIM_WIDTH + 0.3f, 2.1f, 3.3f),
        new VehicleModels.Box(STEEL, -RIM_WIDTH / 2, -11.6f, WALL_RADIUS - 1.6f, RIM_WIDTH + 0.1f, 1.2f, 1.8f)));
    private final Map<Integer, ModelPart> pivot = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(STONE, -8, -13, -8, 16, 3, 16),
        new VehicleModels.Box(STEEL, -5, -10, -5, 10, 8, 10),
        new VehicleModels.Box(COPING, -7, -5, -7, 14, 2, 14)));
    private final Map<Integer, ModelPart> bridge = TrainClient.bakeColoredCubes(bridge());
    private final Map<Integer, ModelPart> cardinalPort = TrainClient.bakeColoredCubes(port(0));
    private final Map<Integer, ModelPart> diagonalPort = TrainClient.bakeColoredCubes(port(1));

    TurntableRenderer(BlockEntityRendererProvider.Context context) { font = context.font(); }

    private static List<VehicleModels.Box> bridge() {
        var parts = new ArrayList<VehicleModels.Box>();
        for (float x : new float[]{-9.2f, 7.7f}) {
            parts.add(new VehicleModels.Box(STEEL, x, -5.4f, -BRIDGE_END, 1.5f, 7.2f, 2 * BRIDGE_END));
            parts.add(new VehicleModels.Box(RAIL, x - 0.3f, -6.1f, -BRIDGE_END, 2.1f, 0.7f, 2 * BRIDGE_END));
        }
        for (int row = -24; row <= 24; row++) {
            parts.add(new VehicleModels.Box(TIMBER, -9, 0.55f, 2.12f * row - 0.98f, 18, 1.62f, 1.97f));
        }
        for (int side : new int[]{-1, 1}) {
            for (int end : new int[]{-1, 1}) {
                float x = side * 8.7f, z = end * 41;
                parts.add(new VehicleModels.Box(STEEL, x - 0.65f, -10, z - 2.5f, 1.3f, 8, 5));
                parts.add(new VehicleModels.Box(SAFETY, x - 0.8f, -7.3f, z - 5.8f, 1.6f, 1.4f, 11.6f));
            }
        }
        for (int side : new int[]{-1, 1}) {
            parts.add(new VehicleModels.Box(STEEL, side < 0 ? -10.9f : 8, -3.2f, -9.2f, 2.9f, 3.3f, 18.4f));
        }
        for (var button : Turntable.BUTTONS) {
            float x = (float) ((button.side() * Turntable.BUTTON_X - Turntable.BUTTON_HALF_X) * 16);
            float y = (float) ((Turntable.BUTTON_Y - Turntable.BUTTON_HALF_Y - 1) * 16);
            float z = (float) ((button.along() - Turntable.BUTTON_HALF_Z) * 16);
            parts.add(new VehicleModels.Box(button.steps() == Turntable.HALF_TURN ? 0xc46e3f : SAFETY, x, y, z,
                (float) (32 * Turntable.BUTTON_HALF_X), (float) (32 * Turntable.BUTTON_HALF_Y),
                (float) (32 * Turntable.BUTTON_HALF_Z)));
        }
        rails(parts, -BRIDGE_END, 2 * BRIDGE_END);
        return List.copyOf(parts);
    }

    private static List<VehicleModels.Box> port(int bearing) {
        var parts = new ArrayList<VehicleModels.Box>();
        float outer = (float) (16 * Turntable.radius(bearing));
        parts.add(new VehicleModels.Box(COPING, -7, -1.4f, BRIDGE_END + 0.24f, 14, 3.55f, outer - BRIDGE_END));
        rails(parts, BRIDGE_END + 0.42f, outer - BRIDGE_END - 0.42f);
        return List.copyOf(parts);
    }

    private static void rails(List<VehicleModels.Box> parts, float start, float length) {
        float gauge = (float) (16 * SwitchLayout.GAUGE);
        float head = (float) (32 * RailProfile.TOP_HALF_WIDTH);
        for (float x : new float[]{-gauge, gauge}) {
            parts.add(new VehicleModels.Box(STEEL, x - 0.65f, 2.15f, start, 1.3f, 0.3f, length));
            parts.add(new VehicleModels.Box(STEEL, x - 0.25f, 2.45f, start, 0.5f, 1.1f, length));
            parts.add(new VehicleModels.Box(RAIL, x - head / 2, 3.55f, start, head, 0.45f, length));
        }
    }

    static final class State extends BlockEntityRenderState {
        int ports;
        float bearing;
    }

    @Override
    public State createRenderState() { return new State(); }

    @Override
    public AABB getRenderBoundingBox(Turntable.Machine machine) {
        return new AABB(machine.getBlockPos()).inflate(3.1, 1, 3.1);
    }

    @Override
    public void extractRenderState(Turntable.Machine machine, State state, float partial, Vec3 camera,
                                   ModelFeatureRenderer.@Nullable CrumblingOverlay breaking) {
        BlockEntityRenderer.super.extractRenderState(machine, state, partial, camera, breaking);
        state.bearing = machine.angle(partial);
        var level = machine.getLevel();
        state.ports = level == null ? 0 : machine.connections(level);
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        pose.pushPose();
        pose.translate(0.5, 1, 0.5);
        draw(pivot, state, pose, collector);
        for (int segment = 0; segment < SEGMENTS; segment++) {
            pose.pushPose();
            pose.rotateDegrees(Axis.YP, 360f * segment / SEGMENTS);
            draw(rim, state, pose, collector);
            pose.popPose();
        }
        for (int port = 0; port < Turntable.PORTS; port++) {
            if ((state.ports & 1 << port) == 0) continue;
            pose.pushPose();
            pose.rotateDegrees(Axis.YP, -45f * port);
            draw((port & 1) == 0 ? cardinalPort : diagonalPort, state, pose, collector);
            pose.popPose();
        }
        pose.rotateDegrees(Axis.YP, -state.bearing);
        draw(bridge, state, pose, collector);
        for (var button : Turntable.BUTTONS) {
            pose.pushPose();
            pose.translate(button.side() * (Turntable.BUTTON_X + Turntable.BUTTON_HALF_X + 0.001),
                Turntable.BUTTON_Y - 1, button.along());
            pose.rotateDegrees(Axis.YP, 90 * button.side());
            pose.scale(0.0125f, -0.0125f, 0.0125f);
            var label = Component.literal(switch (button.steps()) {
                case -1 -> "←";
                case 1 -> "→";
                default -> "180°";
            }).getVisualOrderText();
            collector.submitText(pose, -font.width(label) / 2f, -4, label, false,
                Font.DisplayMode.POLYGON_OFFSET, state.lightCoords, 0xff161a1a, 0, 0);
            pose.popPose();
        }
        pose.popPose();
    }

    private static void draw(Map<Integer, ModelPart> parts, State state, PoseStack pose, SubmitNodeCollector collector) {
        parts.forEach((color, model) -> collector.submitModelPart(model, pose, MATERIAL, state.lightCoords,
            OverlayTexture.NO_OVERLAY, null, 0xff000000 | color, 0));
    }
}
