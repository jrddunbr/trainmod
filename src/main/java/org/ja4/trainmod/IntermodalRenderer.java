package org.ja4.trainmod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.Font;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.BlockModelRenderState;
import net.minecraft.client.renderer.block.BlockModelResolver;
import net.minecraft.client.renderer.block.model.BlockDisplayContext;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class IntermodalRenderer {
    private static final int DARK_STEEL = 0x343c42;
    private static final int SAFETY = 0xd1912f;
    private static final int SENSOR = 0xad4225;
    private static final int LENS = 0x78b9ba;
    private static final net.minecraft.client.renderer.rendertype.RenderType MATERIAL =
        RenderTypes.entityCutout(Identifier.fromNamespaceAndPath(Trainmod.ID, "textures/entity/paint.png"));
    private static final Map<Integer, ModelPart> SHORT = container(2);
    private static final Map<Integer, ModelPart> LONG = container(4);
    private static final Map<Integer, ModelPart> SPREADER = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(SAFETY, -6, 0, -7, 12, 2, 14),
        new VehicleModels.Box(DARK_STEEL, -1, 1, -1, 2, 3, 2)));
    private static final Map<Integer, ModelPart> ARM = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(SAFETY, -1.8f, 0, 0, 3.6f, 3.2f, 16)));

    private IntermodalRenderer() {}

    private static Map<Integer, ModelPart> container(int length) {
        var parts = new ArrayList<VehicleModels.Box>();
        for (int index = 0; index < length; index++) {
            for (var box : ContainerGeometry.cubes(length, index)) {
                parts.add(new VehicleModels.Box(box.color(), box.x() - 8, box.y(),
                    box.z() + (index - length / 2f) * 16, box.width(), box.height(), box.length()));
            }
        }
        return TrainClient.bakeColoredCubes(parts);
    }

    static void cargo(int length, PoseStack pose, SubmitNodeCollector collector, int light, int outline) {
        draw(length == 2 ? SHORT : LONG, pose, collector, light, outline);
    }

    static void label(String name, int length, Font font, PoseStack pose, SubmitNodeCollector collector, int light) {
        if (name.isEmpty()) return;
        var text = Component.literal(name).getVisualOrderText();
        int width = font.width(text);
        if (width <= 0) return;
        float scale = Math.min(0.23f / font.lineHeight, (length - 0.25f) / width);
        for (int side : new int[]{-1, 1}) {
            pose.pushPose();
            pose.translate(side * 0.502, 0.55, 0);
            pose.rotateDegrees(Axis.YP, 90 * side);
            pose.scale(scale, -scale, scale);
            collector.submitText(pose, -width / 2f, -font.lineHeight / 2f, text, false, Font.DisplayMode.NORMAL,
                light, 0xfff4e9ce, 0, 0);
            pose.popPose();
        }
    }

    private static void draw(Map<Integer, ModelPart> model, PoseStack pose, SubmitNodeCollector collector, int light, int outline) {
        model.forEach((color, part) -> collector.submitModelPart(part, pose, MATERIAL, light, OverlayTexture.NO_OVERLAY,
            null, 0xff000000 | color, outline));
    }

    static final class CraneState extends BlockEntityRenderState {
        int length;
        String label = "";
        Vec3 center = Vec3.ZERO;
        Direction heading = Direction.SOUTH;
        Direction facing = Direction.SOUTH;
    }

    static final class Crane implements BlockEntityRenderer<ContainerCrane.Gantry, CraneState> {
        private final Font font;

        Crane(BlockEntityRendererProvider.Context context) { font = context.font(); }

        @Override
        public CraneState createRenderState() { return new CraneState(); }

        @Override
        public AABB getRenderBoundingBox(ContainerCrane.Gantry crane) { return new AABB(crane.getBlockPos()).inflate(7); }

        @Override
        public void extractRenderState(ContainerCrane.Gantry crane, CraneState state, float partial, Vec3 camera,
                                       ModelFeatureRenderer.@Nullable CrumblingOverlay breaking) {
            BlockEntityRenderer.super.extractRenderState(crane, state, partial, camera, breaking);
            state.length = crane.displayedLength();
            state.label = crane.displayedLabel();
            state.heading = crane.heading();
            state.facing = crane.getBlockState().getValue(ContainerCrane.FACING);
            BlockPos offset = crane.hook().subtract(crane.getBlockPos());
            state.center = Vec3.atCenterOf(offset).relative(state.heading, (state.length - 1) / 2.0);
        }

        @Override
        public void submit(CraneState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
            if (state.length == 0) return;
            pose.pushPose();
            pose.translate(state.center.x, 2.82, state.center.z);
            pose.rotateDegrees(Axis.YP, -state.heading.toYRot());
            cargo(state.length, pose, collector, state.lightCoords, 0);
            label(state.label, state.length, font, pose, collector, state.lightCoords);
            pose.popPose();
            pose.pushPose();
            pose.translate(state.center.x, 3.82, state.center.z);
            draw(SPREADER, pose, collector, state.lightCoords, 0);
            pose.popPose();
            double travel = state.facing.getAxis() == Direction.Axis.Z ? state.center.z - 0.5 : state.center.x - 0.5;
            if (Math.abs(travel) < 0.01) return;
            pose.pushPose();
            pose.translate(state.center.x, 3.94, state.center.z);
            if (state.facing.getAxis() == Direction.Axis.X) pose.rotateDegrees(Axis.YP, 90);
            if (travel > 0) pose.rotateDegrees(Axis.YP, 180);
            pose.scale(1, 1, (float) Math.abs(travel));
            draw(ARM, pose, collector, state.lightCoords, 0);
            pose.popPose();
        }
    }

    static final class ContainerState extends BlockEntityRenderState {
        int length;
        Direction heading = Direction.SOUTH;
        String label = "";
    }

    static final class GroundContainer implements BlockEntityRenderer<ShippingContainer.Hold, ContainerState> {
        private final Font font;

        GroundContainer(BlockEntityRendererProvider.Context context) { font = context.font(); }

        @Override
        public ContainerState createRenderState() { return new ContainerState(); }

        @Override
        public AABB getRenderBoundingBox(ShippingContainer.Hold hold) {
            var state = hold.getBlockState();
            int length = ((ShippingContainer) state.getBlock()).length;
            var root = hold.getBlockPos();
            return new AABB(root).minmax(new AABB(root.relative(state.getValue(ShippingContainer.FACING), length - 1)));
        }

        @Override
        public void extractRenderState(ShippingContainer.Hold hold, ContainerState state, float partial, Vec3 camera,
                                       ModelFeatureRenderer.@Nullable CrumblingOverlay breaking) {
            BlockEntityRenderer.super.extractRenderState(hold, state, partial, camera, breaking);
            var block = hold.getBlockState();
            state.length = ((ShippingContainer) block.getBlock()).length;
            state.heading = block.getValue(ShippingContainer.FACING);
            state.label = ShippingContainer.label(hold.getCustomName());
        }

        @Override
        public void submit(ContainerState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
            if (state.label.isEmpty()) return;
            pose.pushPose();
            double offset = (state.length - 1) / 2.0;
            pose.translate(0.5 + state.heading.getStepX() * offset, 0, 0.5 + state.heading.getStepZ() * offset);
            pose.rotateDegrees(Axis.YP, -state.heading.toYRot());
            label(state.label, state.length, font, pose, collector, state.lightCoords);
            pose.popPose();
        }
    }

    static final class DetectorState extends BlockEntityRenderState {
        final BlockModelRenderState chain = new BlockModelRenderState();
        DispatchLabelRenderer.@Nullable Label label;
        Vec3 offset = Vec3.ZERO;
        float yaw;
        boolean mounted;
        int heightSteps;
        boolean dragging;
        boolean bearings;
    }

    static final class Detector implements BlockEntityRenderer<DefectDetector.Sensors, DetectorState> {
        private static final float BEAM_Z = 5;
        private static final float BEAM_DEPTH = 2.3f;
        private static final float CHAIN_LENGTH = 1;
        private static final float CHAIN_SPACING = 0.625f;
        private static final BlockDisplayContext CHAIN_CONTEXT = BlockDisplayContext.create();
        private static final Map<Integer, ModelPart> BEARINGS = TrainClient.bakeColoredCubes(bearings());
        private static final Map<Integer, ModelPart> PADDLES = TrainClient.bakeColoredCubes(paddles());
        private static final List<Map<Integer, ModelPart>> HEIGHTS = java.util.stream.IntStream.rangeClosed(0, DefectDetector.MAX_HEIGHT_STEPS)
            .mapToObj(steps -> steps < DefectDetector.MIN_HEIGHT_STEPS ? Map.<Integer, ModelPart>of() : TrainClient.bakeColoredCubes(gauge(steps))).toList();
        private final BlockModelResolver blockModels;

        Detector(BlockEntityRendererProvider.Context context) { blockModels = context.blockModelResolver(); }

        static List<VehicleModels.Box> bearings() {
            List<VehicleModels.Box> boxes = new ArrayList<>();
            for (float x : new float[]{-13.5f, 10}) {
                boxes.add(new VehicleModels.Box(DARK_STEEL, x, 2, -4, 3.5f, 2, 5));
                boxes.add(new VehicleModels.Box(SENSOR, x + 0.1f, 4, -3.8f, 3.3f, 2, 4.6f));
                boxes.add(new VehicleModels.Box(LENS, x + 0.7f, 6, -3, 2.1f, 0.2f, 2.3f));
            }
            return boxes;
        }

        static List<VehicleModels.Box> paddles() {
            var boxes = new ArrayList<VehicleModels.Box>();
            float gauge = (float) (16 * SwitchLayout.GAUGE);
            float foot = (float) (16 * RailProfile.FOOT_HALF_WIDTH);
            float gap = 0.08f;
            float inside = gauge - foot - gap;
            float outside = gauge + foot + gap;
            boxes.add(new VehicleModels.Box(DARK_STEEL, -9, 2.50f, -1.4f, 18, 0.29f, 1));
            boxes.add(new VehicleModels.Box(SAFETY, -inside, 2.79f, -1.2f, 2 * inside, 1.8f, 0.48f));
            boxes.add(new VehicleModels.Box(SAFETY, -outside - 2.4f, 2.79f, -1.2f, 2.4f, 1.8f, 0.48f));
            boxes.add(new VehicleModels.Box(SAFETY, outside, 2.79f, -1.2f, 2.4f, 1.8f, 0.48f));
            return boxes;
        }

        private static float chainBottom(int heightSteps) {
            return heightSteps / 2f + (float) TrackGeometry.RAIL_HEIGHT;
        }

        private static List<VehicleModels.Box> gauge(int heightSteps) {
            float beamY = 16 * (chainBottom(heightSteps) + CHAIN_LENGTH);
            return List.of(new VehicleModels.Box(DARK_STEEL, -18, 0, BEAM_Z, 2.3f, beamY, BEAM_DEPTH),
                new VehicleModels.Box(DARK_STEEL, 15.7f, 0, BEAM_Z, 2.3f, beamY, BEAM_DEPTH),
                new VehicleModels.Box(SAFETY, -18, beamY, BEAM_Z, 36, 1.9f, BEAM_DEPTH));
        }

        @Override
        public DetectorState createRenderState() { return new DetectorState(); }

        @Override
        public AABB getRenderBoundingBox(DefectDetector.Sensors sensors) { return new AABB(sensors.getBlockPos()).inflate(3).expandTowards(0, 5, 0); }

        @Override
        public void extractRenderState(DefectDetector.Sensors sensors, DetectorState state, float partial, Vec3 camera,
                                       ModelFeatureRenderer.@Nullable CrumblingOverlay breaking) {
            BlockEntityRenderer.super.extractRenderState(sensors, state, partial, camera, breaking);
            state.label = DispatchLabelRenderer.label(sensors, camera, 1.15);
            var pos = sensors.getBlockPos();
            var track = DefectDetector.trackPos(sensors.getBlockState(), pos);
            var rail = DefectDetector.mountedRail(sensors.getLevel(), track);
            state.mounted = rail != null;
            if (rail != null) {
                double at = rail.project(TrackGeometry.origin(track));
                var tangent = rail.path().tangent(at);
                state.offset = rail.point(at).subtract(Vec3.atLowerCornerOf(pos)).subtract(0, TrackGeometry.RAIL_HEIGHT, 0);
                state.yaw = (float) Math.toDegrees(Math.atan2(tangent.x, tangent.z));
            }
            state.heightSteps = DefectDetector.heightSteps(sensors.getBlockState());
            if (state.mounted && state.heightSteps != 0) {
                blockModels.update(state.chain, Blocks.IRON_CHAIN.defaultBlockState(), CHAIN_CONTEXT);
            }
            state.dragging = sensors.getBlockState().getValue(DefectDetector.DRAGGING);
            state.bearings = sensors.getBlockState().getValue(DefectDetector.BEARINGS);
        }

        @Override
        public void submit(DetectorState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
            if (state.label != null) state.label.submit(pose, collector, state.lightCoords, camera);
            if (!state.mounted) return;
            pose.pushPose();
            pose.translate(state.offset.x, state.offset.y, state.offset.z);
            pose.rotateDegrees(Axis.YP, state.yaw);
            if (state.bearings) draw(BEARINGS, pose, collector, state.lightCoords, 0);
            if (state.dragging) draw(PADDLES, pose, collector, state.lightCoords, 0);
            if (state.heightSteps != 0) {
                draw(HEIGHTS.get(state.heightSteps), pose, collector, state.lightCoords, 0);
                double chainZ = (BEAM_Z + BEAM_DEPTH / 2) / 16 - 0.5;
                for (int i = -1; i <= 1; i++) {
                    pose.pushPose();
                    pose.translate(i * CHAIN_SPACING - 0.5, chainBottom(state.heightSteps), chainZ);
                    state.chain.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, 0);
                    pose.popPose();
                }
            }
            pose.popPose();
        }
    }
}
