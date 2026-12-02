package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.ImageWidget;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.jspecify.annotations.Nullable;

final class TrainConfigScreen {
    private static final Identifier ICON = Identifier.fromNamespaceAndPath(Trainmod.ID, "textures/gui/mod_icon.png");

    private TrainConfigScreen() {}

    static Screen create(ModContainer mod, Screen parent) {
        return new ConfigurationScreen(mod, parent, RailroadSection::new);
    }

    private static final class RailroadSection extends ConfigurationScreen.ConfigurationSectionScreen {
        private final boolean serverSettings;
        private boolean expanded;
        private @Nullable List<RosterData.Railroad> worldRailroads;

        RailroadSection(Screen parent, ModConfig.Type type, ModConfig config, Component title) {
            super(parent, type, config, title, (context, key, element) -> switch (key) {
                case RailroadSettings.NAME_KEY, RailroadSettings.MARK_KEY, ClientConfig.RAILROAD_LIST -> null;
                default -> element;
            });
            serverSettings = type == ModConfig.Type.SYNCED;
        }

        @Override
        protected void addTitle() {
            var header = LinearLayout.horizontal().spacing(8);
            header.defaultCellSetting().alignVerticallyMiddle();
            header.addChild(ImageWidget.texture(24, 24, ICON, 24, 24));
            header.addChild(new StringWidget(getTitle(), font));
            layout.addToHeader(header);
        }

        @Override
        protected Collection<? extends Element> createSyntheticValues() {
            var personal = serverSettings ? null : ClientConfig.railroads();
            var selected = personal == null ? ServerConfig.railroad().railroad() : personal.selected();
            boolean worldAvailable = minecraft.getSingleplayerServer() != null;
            var toggle = railroadButton(RosterScreen.railroadDropdownLabel(selected, expanded), this::toggleRailroads);
            toggle.active = !serverSettings || worldAvailable;
            Component tip = Component.translatable(serverSettings
                ? worldAvailable ? "trainmod.configuration.worldRailroad.tooltip" : "trainmod.configuration.worldRailroad.no_world"
                : "trainmod.configuration.personalRailroad.tooltip");
            toggle.setTooltip(Tooltip.create(tip.copy().append("\n").append(selected.label())));

            var elements = new ArrayList<Element>();
            elements.add(new Element(Component.translatable("trainmod.configuration.defaultRailroad"), tip, toggle));
            if (expanded) {
                var choices = personal == null ? worldRailroads : personal.entries();
                if (choices == null || choices.isEmpty()) {
                    Component status = Component.translatable(choices == null ? "menu.trainmod.roster.loading"
                        : "menu.trainmod.roster.no_railroads");
                    elements.add(new Element(null, null, new StringWidget(status, font), false));
                } else {
                    for (var choice : choices) {
                        var button = railroadButton(choice.label(), () -> chooseRailroad(choice));
                        button.active = !selected.equals(choice);
                        elements.add(new Element(null, null, button, false));
                    }
                }
            }
            if (personal != null) {
                var manage = railroadButton(Component.translatable("menu.trainmod.roster.manage"), () -> {
                    expanded = false;
                    minecraft.gui.setScreen(new PersonalRailroadsScreen(this, ClientConfig.railroads(), this::changePersonalRailroads));
                });
                elements.add(new Element(null, null, manage, false));
            }
            return elements;
        }

        private Button railroadButton(Component text, Runnable action) {
            int available = Button.DEFAULT_WIDTH - 8;
            Component display = font.width(text) <= available ? text : Component.literal(
                font.plainSubstrByWidth(text.getString(), available - font.width("…")) + "…");
            var button = Button.builder(display, pressed -> action.run()).width(Button.DEFAULT_WIDTH).build();
            if (display != text) button.setTooltip(Tooltip.create(text));
            return button;
        }

        private void toggleRailroads() {
            expanded = !expanded;
            if (expanded && serverSettings) {
                worldRailroads = null;
                var server = minecraft.getSingleplayerServer();
                if (server != null) {
                    server.submit(() -> RosterData.get(server).railroads()).thenAcceptAsync(entries -> {
                        if (minecraft.gui.screen() == this && minecraft.getSingleplayerServer() == server && expanded) {
                            worldRailroads = entries;
                            rebuild();
                        }
                    }, minecraft);
                }
            }
            rebuild();
        }

        private void chooseRailroad(RosterData.Railroad railroad) {
            expanded = false;
            if (serverSettings) {
                Consumer<RosterData.Railroad> change = value -> {
                    ServerConfig.setRailroad(value);
                    onChanged(RailroadSettings.MARK_KEY);
                };
                undoManager.add(change, railroad, change, ServerConfig.railroad().railroad());
            } else {
                changePersonalRailroads(new ClientConfig.Railroads(ClientConfig.railroads().entries(), railroad));
            }
            rebuild();
        }

        private void changePersonalRailroads(ClientConfig.Railroads railroads) {
            var previous = ClientConfig.railroads();
            if (previous.equals(railroads)) return;
            Consumer<ClientConfig.Railroads> change = value -> {
                ClientConfig.setRailroads(value);
                onChanged(ClientConfig.RAILROAD_LIST);
            };
            undoManager.add(change, railroads, change, previous);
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
