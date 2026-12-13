package org.ja4.trainmod;

import com.mojang.blaze3d.platform.InputConstants;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;

@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
final class RailwayTooltips {
    private static final String PREFIX = "tooltip.trainmod.";

    @SubscribeEvent
    static void addGuide(ItemTooltipEvent event) {
        // The creative search index also builds tooltips, without a player or live modifier state.
        if (event.getEntity() == null) return;
        addGuide(event, InputConstants.isKeyDown(InputConstants.KEY_LSHIFT) || InputConstants.isKeyDown(InputConstants.KEY_RSHIFT),
            InputConstants.isKeyDown(InputConstants.KEY_LCONTROL) || InputConstants.isKeyDown(InputConstants.KEY_RCONTROL));
    }

    static void addGuide(ItemTooltipEvent event, boolean showUsage, boolean showDetails) {
        var item = event.getItemStack().getItem();
        var id = BuiltInRegistries.ITEM.getKey(item);
        boolean builtIn = id.getNamespace().equals(Trainmod.ID);
        if (!builtIn && !(item instanceof VehicleItem)) return;

        var language = Language.getInstance();
        String usage = PREFIX + "usage." + (builtIn ? id.getPath() : "vehicle");
        String details = PREFIX + "details." + (builtIn ? id.getPath() : "vehicle");
        if (item instanceof TrackItem track) {
            var kind = track.kind();
            usage = PREFIX + "usage." + (kind.gradedCurve() ? "rising_curve"
                : kind.grade() ? "grade" : kind.flexibleStraight() ? "straight_track"
                : kind.turnout() ? "turnout" : kind.handed() ? "handed_track" : "track");
            details = PREFIX + "details." + (CurvedTrackPlans.supports(kind) ? "track_plan"
                : kind == TrackGeometry.Kind.BRIDGE_STRAIGHT ? "bridge_track" : "track");
        } else if (item instanceof HelixBlueprint) {
            usage = PREFIX + "usage.helix_blueprint";
            details = PREFIX + "details.helix_blueprint";
        } else if (item instanceof VehicleItem && !language.has(usage)) {
            usage = PREFIX + "usage.vehicle";
        }

        var lines = event.getToolTip();
        if (language.has(usage)) {
            if (showUsage) {
                addLines(lines, usage);
            } else {
                lines.add(Component.translatable(PREFIX + "hold_shift").withStyle(ChatFormatting.DARK_GRAY));
            }
        }
        if (language.has(details)) {
            if (showDetails) {
                if (item instanceof HelixBlueprint) addLines(lines, details, HelixBlueprint.CURVE_COUNT);
                else addLines(lines, details);
            } else {
                lines.add(Component.translatable(PREFIX + "hold_ctrl").withStyle(ChatFormatting.DARK_GRAY));
            }
        }
    }

    private static void addLines(List<Component> lines, String key, Object... args) {
        Component.translatable(key, args).getString().lines()
            .map(line -> Component.literal(line).withStyle(ChatFormatting.GRAY))
            .forEach(lines::add);
    }
}
