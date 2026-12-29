package org.ja4.trainmod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class DispatchLabelRenderer implements BlockEntityRenderer<DispatchLabel, DispatchLabelRenderer.State> {
    private static final int DARK = 0x272b30;
    private static final int[] PAIR_COLORS = {0xffbc43, 0x65e38a, 0xf8463a};
    private static final TrafficControl.Aspect[] ASPECTS = TrafficControl.Aspect.values();
    private static final net.minecraft.client.renderer.rendertype.RenderType MATERIAL = RenderTypes.entityCutout(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "textures/entity/paint.png"));
    private final Map<SignalType, SignalModel> models = new WeakHashMap<>();
    private final List<ModelPart> pairLights = java.util.Arrays.stream(PAIR_COLORS)
        .mapToObj(color -> lens(0, 0, 0, 0.35f, color)).toList();

    private record SignalModel(Map<Integer, ModelPart> housing, Map<Integer, ModelPart> arm,
                               Map<TrafficControl.Aspect, List<Lens>> displays, List<ModelPart> dark) {
        SignalModel(SignalType type) {
            this(TrainClient.bakeColoredCubes(type.housing().stream()
                    .map(box -> new VehicleModels.Box(box.color(), box.x(), box.y(), box.z(),
                        box.width(), box.height(), box.depth())).toList()),
                type.arm().map(DispatchLabelRenderer::arm).orElseGet(Map::of),
                buildLamps(type), type.lamps().values().stream()
                    .map(lamp -> lens(lamp.x(), lamp.y(), lamp.z(), lamp.radius(), DARK)).toList());
        }
    }

    private record Lens(ModelPart model, int color, boolean active) {}

    record Label(String name, String designation, Vec3 anchor) {
        void submit(PoseStack pose, SubmitNodeCollector collector, int light, CameraRenderState camera) {
            if (!name.isEmpty()) collector.submitNameTag(pose, anchor, designation.isEmpty() ? 0 : -11,
                Component.literal(name), false, light, camera);
            if (!designation.isEmpty()) collector.submitNameTag(pose, anchor, 0, Component.literal(designation), false, light, camera);
        }
    }

    static final class State extends BlockEntityRenderState {
        @Nullable Label label;
        @Nullable SignalModel model;
        SignalType.@Nullable Display display;
        TrafficControl.Aspect aspect;
        float yaw;
        double headHeight;
        double panelHeight;
        boolean lampsOn;
        int pair;
    }

    static @Nullable Label label(DispatchLabel block, Vec3 camera, double height) {
        if (camera.distanceToSqr(Vec3.atCenterOf(block.getBlockPos())) > 12 * 12) return null;
        var name = block.displayName();
        var designation = block.designation();
        if (name.isEmpty() && designation.isEmpty()) return null;
        int start = name.length() - designation.length();
        if (name.equalsIgnoreCase(designation)) {
            name = "";
        } else if (!designation.isEmpty() && start > 0 && name.charAt(start - 1) == ' '
                   && name.regionMatches(true, start, designation, 0, designation.length())) {
            name = name.substring(0, start - 1).stripTrailing();
        } else {
            String track = TapeMeasure.trackSuffix(designation);
            if (!track.isEmpty() && track.equals(TapeMeasure.trackSuffix(name))) {
                name = name.substring(0, name.length() - track.length()).stripTrailing();
            }
        }
        return new Label(name, designation, new Vec3(0.5, height - 0.5, 0.5));
    }

    @Override
    public State createRenderState() { return new State(); }

    @Override
    public AABB getRenderBoundingBox(DispatchLabel signal) {
        return new AABB(signal.getBlockPos()).inflate(3, 1, 3).expandTowards(0, 4, 0);
    }

    @Override
    public void extractRenderState(DispatchLabel signal, State render, float partial, Vec3 camera,
                                   ModelFeatureRenderer.CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(signal, render, partial, camera, breakProgress);
        var state = signal.getBlockState();
        render.label = null;
        render.model = null;
        render.display = null;
        var level = signal.getLevel();
        if (level == null || !(signal instanceof SignalDisplay visual)
            || !(state.getBlock() instanceof TrafficSignal block) || state.getValue(TrafficSignal.SEGMENT) != 0) return;
        boolean tall = state.getValue(TrafficSignal.TALL);
        boolean hanging = state.getValue(BlockStateProperties.HANGING);
        render.label = label(signal, camera, tall ? 2.0 : hanging ? 0.05 : 1.25);
        var registry = level.registryAccess().lookupOrThrow(SignalType.REGISTRY);
        var entry = registry.get(ResourceKey.create(SignalType.REGISTRY, visual.type()))
            .or(() -> registry.get(ResourceKey.create(SignalType.REGISTRY, block.defaultType)));
        if (entry.isEmpty()) return;
        var definition = (SignalType) entry.get().value();
        render.model = models.computeIfAbsent(definition, SignalModel::new);
        render.aspect = ASPECTS[state.getValue(TrafficSignal.ASPECT)];
        render.display = definition.display(render.aspect);
        render.lampsOn = render.display.lampsOn(level.getGameTime());
        render.pair = state.getValue(TrafficSignal.PAIR);
        render.yaw = block.modelYaw(state);
        render.headHeight = (tall ? 2 : 0) + (hanging ? 6 : 11.4) / 16;
        render.panelHeight = (hanging ? 12.4 : 2.1) / 16;
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.label != null) state.label.submit(pose, collector, state.lightCoords, camera);
        var model = state.model;
        var display = state.display;
        if (model == null || display == null) return;
        pose.pushPose();
        pose.translate(0.5, 0, 0.5);
        pose.rotateDegrees(Axis.YP, state.yaw);
        pose.pushPose();
        pose.translate(0, state.panelHeight + 0.85 / 16, -1.88 / 16);
        submit(pairLights.get(state.pair), PAIR_COLORS[state.pair], LightCoordsUtil.FULL_BRIGHT, pose, collector);
        pose.popPose();
        pose.translate(0, state.headHeight, 0);
        model.housing.forEach((color, part) -> submit(part, color, state.lightCoords, pose, collector));
        if (state.lampsOn) {
            for (var lamp : model.displays.get(state.aspect)) {
                submit(lamp.model, lamp.color, lamp.active ? LightCoordsUtil.FULL_BRIGHT : state.lightCoords, pose, collector);
            }
        } else {
            for (var lamp : model.dark) submit(lamp, DARK, state.lightCoords, pose, collector);
        }
        pose.translate(0, 0, -3.5 / 16);
        pose.rotateDegrees(Axis.ZP, display.armAngle());
        model.arm.forEach((color, part) -> submit(part, color, state.lightCoords, pose, collector));
        pose.popPose();
    }

    private static Map<TrafficControl.Aspect, List<Lens>> buildLamps(SignalType type) {
        Map<TrafficControl.Aspect, List<Lens>> displays = new java.util.EnumMap<>(TrafficControl.Aspect.class);
        Map<String, Map<Integer, ModelPart>> models = new HashMap<>();
        for (var aspect : ASPECTS) {
            var lit = type.display(aspect).lamps();
            displays.put(aspect, type.lamps().entrySet().stream().map(entry -> {
                var lamp = entry.getValue();
                int color = lit.getOrDefault(entry.getKey(), DARK);
                var model = models.computeIfAbsent(entry.getKey(), unused -> new HashMap<>()).computeIfAbsent(color,
                    tint -> lens(lamp.x(), lamp.y(), lamp.z(), lamp.radius(), tint));
                return new Lens(model, color, lit.containsKey(entry.getKey()));
            }).toList());
        }
        return displays;
    }

    private static Map<Integer, ModelPart> arm(SignalType.Arm arm) {
        float stripe = arm.length() * 0.18f;
        return TrainClient.bakeColoredCubes(List.of(
            new VehicleModels.Box(arm.color(), 0, -0.8f, -0.35f, arm.length() * 0.62f, 1.6f, 0.7f),
            new VehicleModels.Box(arm.stripeColor(), arm.length() * 0.62f, -0.8f, -0.35f, stripe, 1.6f, 0.7f),
            new VehicleModels.Box(arm.color(), arm.length() * 0.8f, -0.8f, -0.35f, arm.length() * 0.2f, 1.6f, 0.7f)));
    }

    private static ModelPart lens(float x, float y, float z, float radius, int color) {
        float corner = radius * 0.42f;
        return TrainClient.bakeColoredCubes(List.of(
            new VehicleModels.Box(color, x - radius, y - corner, z, 2 * radius, 2 * corner, 0.24f),
            new VehicleModels.Box(color, x - radius * 0.72f, y - radius * 0.72f, z, radius * 1.44f, radius * 1.44f, 0.24f),
            new VehicleModels.Box(color, x - corner, y - radius, z, 2 * corner, 2 * radius, 0.24f))).get(color);
    }

    private static void submit(ModelPart part, int color, int light, PoseStack pose, SubmitNodeCollector collector) {
        collector.submitModelPart(part, pose, MATERIAL, light, OverlayTexture.NO_OVERLAY, null, 0xff000000 | color, 0);
    }
}
