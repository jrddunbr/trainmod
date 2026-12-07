package org.ja4.trainmod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.Vec3;

final class DecapostRenderer implements BlockEntityRenderer<Decapost.Marker, DecapostRenderer.State> {
    private static final FormattedCharSequence DP = Component.literal("DP").getVisualOrderText();
    private final Font font;

    DecapostRenderer(BlockEntityRendererProvider.Context context) { font = context.font(); }

    static final class State extends BlockEntityRenderState {
        FormattedCharSequence number = FormattedCharSequence.EMPTY;
        float yaw;
    }

    @Override
    public State createRenderState() { return new State(); }

    @Override
    public void extractRenderState(Decapost.Marker marker, State state, float partial, Vec3 camera,
                                   ModelFeatureRenderer.CrumblingOverlay breakProgress) {
        BlockEntityRenderer.super.extractRenderState(marker, state, partial, camera, breakProgress);
        state.number = Component.literal(Decapost.format(marker.meters())).getVisualOrderText();
        state.yaw = -Decapost.yaw(marker.getBlockState());
    }

    @Override
    public void submit(State state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        int numberWidth = font.width(state.number);
        float scale = Math.min(0.021f, (float) ((2 * Decapost.HALF_WIDTH - 1) / 16) / Math.max(1, numberWidth));
        for (int side = 0; side < 2; side++) {
            pose.pushPose();
            pose.translate(0.5, 0.84, 0.5);
            pose.rotateDegrees(Axis.YP, state.yaw + 180 * side);
            pose.translate(0, 0, Decapost.HALF_DEPTH / 16 + 0.002);
            pose.scale(scale, -scale, scale);
            collector.submitText(pose, -font.width(DP) / 2f, -font.lineHeight / 2f, DP, false,
                Font.DisplayMode.NORMAL, state.lightCoords, 0xff252723, 0, 0);
            collector.submitText(pose, -numberWidth / 2f, font.lineHeight / 2f + 1, state.number, false,
                Font.DisplayMode.NORMAL, state.lightCoords, 0xff252723, 0, 0);
            pose.popPose();
        }
    }
}
