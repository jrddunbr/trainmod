package org.ja4.trainmod;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class VehicleLettering {
    private static final Style LETTERING = Style.EMPTY.withFont(
        new FontDescription.Resource(Identifier.fromNamespaceAndPath(Trainmod.ID, "railroad_lettering")));
    private static final float SURFACE_OFFSET = 0.0015f;
    // About one sixth of the gondola side height, following PRR builder photos.
    private static final float MAX_NAME_HEIGHT = 0.09f;
    private static final float IDENTIFIER_HEIGHT = 0.07f;
    private static final float LINE_GAP = 2;
    private static final Pattern RAILROAD_WORDS = Pattern.compile("\\b(?:RAILROAD|RAILWAY)\\b", Pattern.UNICODE_CHARACTER_CLASS);

    private record Label(VehicleModels.LetteringSurface surface, FormattedCharSequence text,
                         float scale, float x, float y) {}
    private record Line(FormattedCharSequence text, ScreenRectangle bounds) {}

    private final Font font;
    private final List<VehicleModels.LetteringSurface> surfaces;
    private final int color;
    // Entity renderers are recreated on resource reload, along with their font measurements.
    private final LoadingCache<RailcarIdentity, List<Label>> labels = CacheBuilder.newBuilder().maximumSize(256)
        .build(CacheLoader.from(this::layout));

    VehicleLettering(TrainVehicle.Kind kind, Font font) {
        this.font = font;
        surfaces = VehicleModels.letteringSurfaces(kind);
        color = switch (kind) {
            case LOCOMOTIVE, STEAM_LOCOMOTIVE, MODEL_60, ELECTRIC_SHUNTER, PRR_P5A, BATTERY_SHUNTER, TENDER, MODEL_60_TENDER -> 0xffcfb16d;
            case BALLAST_CAR, TUNNEL_BORE, CATENARY_CAR, BRIDGE_CAR -> 0xff000000;
            default -> 0xffffffff;
        };
    }

    static String paintedRailroadName(String name) {
        return RAILROAD_WORDS.matcher(name.toUpperCase(Locale.ROOT)).replaceAll("").replaceAll("(?U)\\s+", " ").strip();
    }

    private List<Label> layout(RailcarIdentity identity) {
        var railroad = measure(paintedRailroadName(identity.railroadName()));
        var reporting = measure(identity.label().getString());
        var number = measure(identity.carNumber());
        var mark = measure(identity.reportingMark());
        var cap = measure("0");
        float identifierScale = IDENTIFIER_HEIGHT / (cap != null ? cap.bounds().height() : font.lineHeight);
        List<Label> result = new ArrayList<>();
        for (var surface : surfaces) {
            var legend = surface.legend();
            var first = switch (legend) {
                case RAILROAD, DOOR_RAILROAD -> railroad;
                case IDENTITY, CAB_IDENTITY -> reporting;
                case STACKED_IDENTITY -> mark;
                case SIDE_NUMBER, NUMBER -> number;
            };
            if (first == null) continue;

            var second = legend == VehicleModels.Legend.STACKED_IDENTITY ? number : null;
            int textWidth = first.bounds().width();
            float textHeight = first.bounds().height();
            if (second != null) {
                textWidth = Math.max(textWidth, second.bounds().width());
                textHeight += LINE_GAP + second.bounds().height();
            }
            float halfWidth = surface.width() * 0.44f;
            float maxScale = legend.isName() ? MAX_NAME_HEIGHT / textHeight : identifierScale;
            float scale = Math.min(maxScale, Math.min(2 * halfWidth / textWidth, surface.height() * 0.68f / textHeight));
            float top = -textHeight / 2f;
            result.add(place(surface, first, scale, halfWidth, top));
            if (second != null) {
                result.add(place(surface, second, scale, halfWidth, top + first.bounds().height() + LINE_GAP));
            }
        }
        return result;
    }

    private @Nullable Line measure(String value) {
        var text = Component.literal(value).setStyle(LETTERING).getVisualOrderText();
        var bounds = font.prepareText(text, 0, 0, color, false, false, 0).bounds();
        return bounds != null ? new Line(text, bounds) : null;
    }

    private static Label place(VehicleModels.LetteringSurface surface, Line line, float scale, float halfWidth, float top) {
        var bounds = line.bounds();
        float x = switch (surface.legend()) {
            case IDENTITY, STACKED_IDENTITY, SIDE_NUMBER -> halfWidth / scale - bounds.right();
            default -> -(bounds.left() + bounds.right()) / 2f;
        };
        return new Label(surface, line.text(), scale, x, top - bounds.top());
    }

    void submit(RailcarIdentity identity, Vec3 camera, PoseStack pose, SubmitNodeCollector collector, int light,
                float leftDoorSlide, float rightDoorSlide) {
        for (var label : labels.getUnchecked(identity)) {
            var surface = label.surface();
            var center = surface.center();
            int normalX = surface.outward().getStepX();
            int normalZ = surface.outward().getStepZ();
            if ((camera.x - center.x) * normalX + (camera.z - center.z) * normalZ <= 0) continue;

            float slide = surface.legend() == VehicleModels.Legend.DOOR_RAILROAD
                ? (normalX > 0 ? leftDoorSlide : rightDoorSlide) : 0;
            pose.pushPose();
            pose.translate(center.x + normalX * SURFACE_OFFSET, center.y, center.z + normalZ * SURFACE_OFFSET + slide);
            pose.rotateDegrees(Axis.YP, 90 * normalX);
            pose.scale(label.scale(), -label.scale(), label.scale());
            collector.submitText(pose, label.x(), label.y(), label.text(), false, Font.DisplayMode.NORMAL, light, color, 0, 0);
            pose.popPose();
        }
    }
}
