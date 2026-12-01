package org.ja4.trainmod;

import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.common.ModConfigSpec;

final class TrainConfigScreen {
    private TrainConfigScreen() {}

    static Screen create(ModContainer mod, Screen parent) {
        return new ConfigurationScreen(mod, parent, RailroadSection::new);
    }

    private static final class RailroadSection extends ConfigurationScreen.ConfigurationSectionScreen {
        RailroadSection(Screen parent, ModConfig.Type type, ModConfig config, Component title) {
            super(parent, type, config, title);
        }

        @Override
        protected Element createBooleanValue(String key, ModConfigSpec.ValueSpec spec,
                                             Supplier<Boolean> source, Consumer<Boolean> target) {
            if (!key.equals(ClientConfig.USE_SERVER_RAILROAD)) return super.createBooleanValue(key, spec, source, target);
            var tooltip = getTooltipComponent(key, null);
            Consumer<Boolean> change = value -> {
                target.accept(value);
                onChanged(key);
            };
            var checkbox = Checkbox.builder(getTranslationComponent(key), font).selected(source.get())
                .onValueChange((box, value) -> undoManager.add(change, value, change, source.get())).build();
            checkbox.setTooltip(Tooltip.create(tooltip));
            return new Element(null, null, checkbox);
        }
    }
}
