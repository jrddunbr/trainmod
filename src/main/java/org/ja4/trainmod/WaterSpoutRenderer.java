package org.ja4.trainmod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class WaterSpoutRenderer implements BlockEntityRenderer<SteamSupplyStation.Machine, WaterSpoutRenderer.State> {
    private static final int CAST_IRON = 0x383d40;
    private static final int STEEL = 0x6c7775;
    private static final int BRASS = 0xb2884e;
    private static final net.minecraft.client.renderer.rendertype.RenderType MATERIAL = RenderTypes.entityCutout(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "textures/entity/paint.png"));
    private final Map<Integer, ModelPart> swivel = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(CAST_IRON, -2.9f, -2.7f, -2.2f, 5.8f, 5.4f, 2.8f),
        new VehicleModels.Box(STEEL, -1.9f, -1.9f, -.4f, 3.8f, 3.8f, 4),
        new VehicleModels.Box(BRASS, -2.15f, -2.1f, 2, 4.3f, 4.2f, 1.15f)));
    private final Map<Integer, ModelPart> tube = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(CAST_IRON, -1.15f, -1.15f, 0, 2.3f, 2.3f, 16),
        new VehicleModels.Box(STEEL, -1.35f, -1.3f, 2.9f, 2.7f, 2.6f, .8f),
        new VehicleModels.Box(STEEL, -1.35f, -1.3f, 12.9f, 2.7f, 2.6f, .8f)));
    private final Map<Integer, ModelPart> outlet = TrainClient.bakeColoredCubes(List.of(
        new VehicleModels.Box(CAST_IRON, -1.55f, -5.6f, -1.55f, 3.1f, 6.9f, 3.1f),
        new VehicleModels.Box(BRASS, -1.8f, -5.6f, -1.8f, 3.6f, 1, 3.6f)));

    static final class State extends BlockEntityRenderState {
        @Nullable Vec3 pivot;
        float yaw;
        float reach;
    }

    @Override public State createRenderState() { return new State(); }

    @Override
    public AABB getRenderBoundingBox(SteamSupplyStation.Machine machine) {
        return new AABB(machine.getBlockPos()).minmax(new AABB(machine.pivot(), machine.pivot()).inflate(3.4));
    }

    @Override
    public void extractRenderState(SteamSupplyStation.Machine machine, State state, float partial, Vec3 camera,
                                   ModelFeatureRenderer.@Nullable CrumblingOverlay breaking) {
        BlockEntityRenderer.super.extractRenderState(machine, state, partial, camera, breaking);
        state.pivot = machine.kind == SteamSupplyStation.Kind.WATER_TOWER
            ? machine.pivot().subtract(Vec3.atLowerCornerOf(machine.getBlockPos())) : null;
        state.yaw = machine.yaw(partial);
        state.reach = machine.reach(partial);
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.pivot == null) return;
        pose.pushPose();
        pose.translate(state.pivot.x, state.pivot.y, state.pivot.z);
        pose.rotateDegrees(Axis.YP, state.yaw);
        submit(swivel, state, pose, collector);
        pose.pushPose();
        pose.scale(1, 1, state.reach);
        submit(tube, state, pose, collector);
        pose.popPose();
        pose.translate(0, 0, state.reach);
        submit(outlet, state, pose, collector);
        pose.popPose();
    }

    private static void submit(Map<Integer, ModelPart> parts, State state, PoseStack pose, SubmitNodeCollector collector) {
        parts.forEach((color, part) -> collector.submitModelPart(part, pose, MATERIAL, state.lightCoords,
            OverlayTexture.NO_OVERLAY, null, 0xff000000 | color, 0));
    }
}
