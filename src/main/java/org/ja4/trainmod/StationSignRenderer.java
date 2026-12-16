package org.ja4.trainmod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Transformation;
import java.util.Locale;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.StandingSignRenderer;
import net.minecraft.client.renderer.blockentity.state.StandingSignRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.phys.AABB;
import org.jspecify.annotations.Nullable;

final class StationSignRenderer extends StandingSignRenderer {
    private static final Style LETTERING = Style.EMPTY.withFont(
        new FontDescription.Resource(Identifier.fromNamespaceAndPath(Trainmod.ID, "railroad_lettering")));
    private final Font font;

    private static final class State extends StandingSignRenderState {
        boolean trackLocation;
    }

    StationSignRenderer(BlockEntityRendererProvider.Context context) {
        super(context);
        font = context.font();
    }

    @Override
    public AABB getRenderBoundingBox(SignBlockEntity sign) {
        return super.getRenderBoundingBox(sign).inflate(0.4, 0, 0.4);
    }

    @Override
    public StandingSignRenderState createRenderState() { return new State(); }

    @Override
    public void extractRenderState(SignBlockEntity sign, StandingSignRenderState state, float partial, net.minecraft.world.phys.Vec3 camera,
                                   net.minecraft.client.renderer.feature.ModelFeatureRenderer.@Nullable CrumblingOverlay breaking) {
        super.extractRenderState(sign, state, partial, camera, breaking);
        ((State) state).trackLocation = sign.getBlockState().is(Trainmod.TRACK_LOCATION_SIGN.get());
    }

    @Override
    public void submit(StandingSignRenderState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
        submitFace(state, state.frontText, state.transformations.frontText(), pose, collector);
        submitFace(state, state.backText, state.transformations.backText(), pose, collector);
    }

    private void submitFace(StandingSignRenderState state, @Nullable SignText text, Transformation transform,
                            PoseStack pose, SubmitNodeCollector collector) {
        if (text == null) return;
        var lines = text.getMessages(state.isTextFilteringEnabled).stream().map(Component::getString)
            .map(String::strip).filter(line -> !line.isEmpty())
            .map(line -> Component.literal(line.toUpperCase(Locale.ROOT)).setStyle(LETTERING).getVisualOrderText()).toList();
        if (lines.isEmpty()) return;
        float spacing = font.lineHeight + 2;
        float width = lines.stream().mapToInt(font::width).max().orElse(1);
        float height = spacing * lines.size();
        boolean trackLocation = ((State) state).trackLocation;
        float scale = trackLocation ? Math.min(1.15f, Math.min(64 / width, 24 / height))
            : Math.min(1.85f, Math.min(130 / width, 34 / height));
        int color = text.getColor() == DyeColor.BLACK ? 0xffeee2c7 : BRIGHT_TEXT_COLORS.pick(text.getColor());
        int light = text.hasGlowingText() ? LightCoordsUtil.FULL_BRIGHT : state.lightCoords;
        pose.pushPose();
        pose.mulPose(transform);
        if (trackLocation) pose.translate(0, 5, 0);
        pose.scale(scale, scale, scale);
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            collector.submitText(pose, -font.width(line) / 2f, i * spacing - height / 2, line, false,
                Font.DisplayMode.POLYGON_OFFSET, light, color, 0, 0);
        }
        pose.popPose();
    }
}
