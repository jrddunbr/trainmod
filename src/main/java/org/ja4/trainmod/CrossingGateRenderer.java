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
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class CrossingGateRenderer implements BlockEntityRenderer<CrossingGate.Warning, CrossingGateRenderer.State> {
    private static final RenderType MATERIAL = RenderTypes.entityCutout(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "textures/entity/paint.png"));
    private static final int STEEL = 0x9aa3ab;
    private static final int DARK = 0x272b30;
    private static final int WHITE = 0xf5f3e9;
    private static final int RED = 0xc3282c;
    private static final double PIVOT = 1.14;
    private static final double CROSSBUCK = 2.62;
    private static final double BOARD_OFFSET = 0.092;
    private static final float BOARD_HALF_THICKNESS = 0.32f;
    private static final double LETTERING_OFFSET = BOARD_HALF_THICKNESS / 16 + 0.001;
    private static final double LIGHTS = 1.99;
    private final Font font;
    private final Map<Integer, ModelPart> mast = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(STEEL, -0.83f, 2, -0.83f, 1.66f, 43, 1.66f),
        new VehicleModels.Box(DARK, -2.6f, 15.5f, -2.25f, 5.2f, 5.4f, 4.5f),
        new VehicleModels.Box(STEEL, -8, 31.25f, -0.75f, 16, 1.2f, 1.5f),
        new VehicleModels.Box(DARK, -1.25f, 44.5f, -1.25f, 2.5f, 2.1f, 2.5f),
        new VehicleModels.Box(STEEL, -0.9f, 46.6f, -0.9f, 1.8f, 0.65f, 1.8f)));
    private final Map<Integer, ModelPart> sign = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(WHITE, -10.6f, -1.45f, -BOARD_HALF_THICKNESS, 21.2f, 2.9f, 2 * BOARD_HALF_THICKNESS)));
    private final Map<Integer, ModelPart> lamp = octagon(DARK, 3.2f, -1.8f, 3.6f);
    private final Map<Integer, ModelPart> darkLens = octagon(0x651417, 2.37f, -1.95f, 3.9f);
    private final Map<Integer, ModelPart> litLens = octagon(0xff3325, 2.37f, -1.95f, 3.9f);
    private final List<Map<Integer, ModelPart>> arms = List.of(arm(1), arm(2), arm(3), arm(4));

    CrossingGateRenderer(BlockEntityRendererProvider.Context context) { font = context.font(); }

    static final class State extends BlockEntityRenderState {
        float yaw;
        float armAngle;
        float armScale;
        int length;
        int flashing;
    }

    @Override
    public State createRenderState() { return new State(); }

    @Override
    public AABB getRenderBoundingBox(CrossingGate.Warning gate) {
        int length = gate.getBlockState().getValue(CrossingGate.LENGTH);
        var facing = CrossingHeading.of(gate.getBlockState());
        return new AABB(gate.getBlockPos()).inflate(1, 0, 1)
            .expandTowards(facing.x * length, PIVOT + length * facing.blockLength(), facing.z * length);
    }

    @Override
    public void extractRenderState(CrossingGate.Warning gate, State state, float partial, Vec3 camera,
                                   ModelFeatureRenderer.CrumblingOverlay breaking) {
        BlockEntityRenderer.super.extractRenderState(gate, state, partial, camera, breaking);
        var block = gate.getBlockState();
        state.length = block.getValue(CrossingGate.LENGTH);
        var heading = CrossingHeading.of(block);
        state.yaw = 45 * (6 - heading.ordinal());
        state.armScale = (float) heading.blockLength();
        float closure = gate.closure(partial);
        state.armAngle = 88 * (1 - closure * closure * (3 - 2 * closure));
        state.flashing = (block.getValue(BlockStateProperties.POWERED) || closure > 0) && gate.getLevel() != null
            ? (int) (gate.getLevel().getGameTime() / 10 % 2) : -1;
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.rotateDegrees(Axis.YP, state.yaw);
        submit(mast, pose, collector, state.lightCoords);
        for (int i = 0; i < 2; i++) {
            pose.pushPose();
            pose.translate(i == 0 ? -0.31 : 0.31, LIGHTS, 0);
            submit(lamp, pose, collector, state.lightCoords);
            boolean lit = state.flashing == i;
            submit(lit ? litLens : darkLens, pose, collector, lit ? LightCoordsUtil.FULL_BRIGHT : state.lightCoords);
            pose.popPose();
        }
        pose.pushPose();
        pose.translate(0, CROSSBUCK, 0);
        board(pose, collector, -42, -BOARD_OFFSET, state.lightCoords);
        board(pose, collector, 42, BOARD_OFFSET, state.lightCoords);
        signFace(pose, collector, state.lightCoords);
        pose.rotateDegrees(Axis.YP, 180);
        signFace(pose, collector, state.lightCoords);
        pose.popPose();

        pose.translate(0, PIVOT, -0.18);
        pose.rotateDegrees(Axis.ZP, state.armAngle);
        pose.scale(state.armScale, 1, 1);
        submit(arms.get(state.length - 1), pose, collector, state.lightCoords);
        pose.popPose();
    }

    private void board(PoseStack pose, SubmitNodeCollector collector, float rotation, double depth, int light) {
        pose.pushPose();
        pose.translate(0, 0, depth);
        pose.rotateDegrees(Axis.ZP, rotation);
        submit(sign, pose, collector, light);
        pose.popPose();
    }

    private void signFace(PoseStack pose, SubmitNodeCollector collector, int light) {
        pose.pushPose();
        pose.translate(0, 0, BOARD_OFFSET + LETTERING_OFFSET);
        pose.rotateDegrees(Axis.ZP, 42);
        lettering(pose, collector, "CROSSING", 0, light);
        pose.translate(0, 0, -2 * BOARD_OFFSET);
        pose.rotateDegrees(Axis.ZP, -84);
        lettering(pose, collector, "RAIL", -0.40, light);
        lettering(pose, collector, "ROAD", 0.40, light);
        pose.popPose();
    }

    private void lettering(PoseStack pose, SubmitNodeCollector collector, String word, double x, int light) {
        pose.pushPose();
        pose.translate(x, 0, 0);
        pose.scale(0.016f, -0.016f, 0.016f);
        var text = Component.literal(word).getVisualOrderText();
        collector.submitText(pose, -font.width(text) / 2f, -4, text, false,
            Font.DisplayMode.POLYGON_OFFSET, light, 0xff151719, 0, 0);
        pose.popPose();
    }

    private static Map<Integer, ModelPart> octagon(int color, float radius, float z, float depth) {
        float corner = radius * 0.42f;
        return TrainClient.bakeColoredCubes(List.of(
            new VehicleModels.Box(color, -radius, -corner, z, 2 * radius, 2 * corner, depth),
            new VehicleModels.Box(color, -(radius + corner) / 2, -radius * 0.72f, z,
                radius + corner, radius * 1.44f, depth),
            new VehicleModels.Box(color, -corner, -radius, z, 2 * corner, 2 * radius, depth)));
    }

    private static Map<Integer, ModelPart> arm(int length) {
        List<VehicleModels.Box> stripes = new ArrayList<>();
        int count = length * 4;
        for (int stripe = 0; stripe < count; stripe++) {
            float taper = 1 - stripe / (float) count * 0.58f;
            stripes.add(new VehicleModels.Box(stripe % 2 == 0 ? WHITE : RED,
                stripe * 4, -1.05f * taper, -0.52f * taper, 4, 2.1f * taper, 1.04f * taper));
        }
        stripes.add(new VehicleModels.Box(DARK, -5, -1.4f, -1.1f, 5, 2.8f, 2.2f));
        return TrainClient.bakeColoredCubes(stripes);
    }

    private static void submit(Map<Integer, ModelPart> parts, PoseStack pose, SubmitNodeCollector collector, int light) {
        parts.forEach((color, model) -> collector.submitModelPart(model, pose, MATERIAL, light,
            OverlayTexture.NO_OVERLAY, null, 0xff000000 | color, 0));
    }
}
