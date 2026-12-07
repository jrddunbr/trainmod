package org.ja4.trainmod;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class DispatchLabelRenderer implements BlockEntityRenderer<DispatchLabel, DispatchLabelRenderer.State> {
    record Label(String name, String designation, Vec3 anchor) {
        void submit(PoseStack pose, SubmitNodeCollector collector, int light, CameraRenderState camera) {
            if (!name.isEmpty()) collector.submitNameTag(pose, anchor, designation.isEmpty() ? 0 : -11,
                Component.literal(name), false, light, camera);
            if (!designation.isEmpty()) collector.submitNameTag(pose, anchor, 0, Component.literal(designation), false, light, camera);
        }
    }

    static final class State extends BlockEntityRenderState {
        @Nullable Label label;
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
        return new AABB(signal.getBlockPos()).inflate(2, 0.25, 2).expandTowards(0, 2, 0);
    }

    @Override
    public void extractRenderState(DispatchLabel signal, State render, float partial, Vec3 camera,
                                   ModelFeatureRenderer.CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(signal, render, partial, camera, breakProgress);
        var state = signal.getBlockState();
        double height = state.getValue(TrafficSignal.TALL) ? 2.0
            : state.getValue(BlockStateProperties.HANGING) ? 0.05 : 1.25;
        render.label = label(signal, camera, height);
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        if (state.label != null) state.label.submit(pose, collector, state.lightCoords, camera);
    }
}
