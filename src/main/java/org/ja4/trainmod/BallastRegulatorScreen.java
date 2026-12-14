package org.ja4.trainmod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;

final class BallastRegulatorScreen extends AbstractContainerScreen<BallastRegulatorMenu> {
    private static final Identifier CHEST_BACKGROUND = Identifier.withDefaultNamespace("textures/gui/container/generic_54.png");
    private static final int CARGO_PANEL_HEIGHT = 71;
    private static final int INVENTORY_PANEL_HEIGHT = 96;
    private static final int INVENTORY_TEXTURE_Y = 126;
    private Button mode;
    private Button work;
    private Button uphill;

    BallastRegulatorScreen(BallastRegulatorMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, CARGO_PANEL_HEIGHT + BallastRegulatorMenu.CONTROLS_HEIGHT + INVENTORY_PANEL_HEIGHT);
        inventoryLabelY = CARGO_PANEL_HEIGHT + BallastRegulatorMenu.CONTROLS_HEIGHT + 3;
    }

    @Override
    protected void init() {
        super.init();
        mode = addRenderableWidget(Button.builder(modeLabel(), button ->
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, BallastRegulatorMenu.CYCLE_MODE))
            .bounds(leftPos + 104, topPos + CARGO_PANEL_HEIGHT + 2, 64, 14).build());
        work = addRenderableWidget(Button.builder(workLabel(), button ->
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, BallastRegulatorMenu.TOGGLE_WORK))
            .bounds(leftPos + 58, topPos + CARGO_PANEL_HEIGHT + 2, 44, 14).build());
        uphill = addRenderableWidget(Button.builder(uphillLabel(), button ->
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, BallastRegulatorMenu.TOGGLE_UPHILL))
            .bounds(leftPos + 8, topPos + CARGO_PANEL_HEIGHT + 2, 48, 14).build());
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        int controlsY = topPos + CARGO_PANEL_HEIGHT;
        graphics.blit(RenderPipelines.GUI_TEXTURED, CHEST_BACKGROUND, leftPos, topPos, 0, 0,
            imageWidth, CARGO_PANEL_HEIGHT, 256, 256);
        // Stretch the blank inventory margin to make room for the controls.
        graphics.blit(RenderPipelines.GUI_TEXTURED, CHEST_BACKGROUND, leftPos, controlsY, 0, INVENTORY_TEXTURE_Y,
            imageWidth, BallastRegulatorMenu.CONTROLS_HEIGHT, imageWidth, 1, 256, 256);
        graphics.blit(RenderPipelines.GUI_TEXTURED, CHEST_BACKGROUND, leftPos, controlsY + BallastRegulatorMenu.CONTROLS_HEIGHT,
            0, INVENTORY_TEXTURE_Y, imageWidth, INVENTORY_PANEL_HEIGHT, 256, 256);
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        mode.setMessage(modeLabel());
        work.setMessage(workLabel());
        uphill.setMessage(uphillLabel());
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        super.extractLabels(graphics, mouseX, mouseY);
        if (menu.reserve() > 0) {
            var reserve = Component.translatable("menu.trainmod.ballast_reserve", menu.reserve(), TrackWork.BALLAST_PORTIONS);
            graphics.text(font, reserve, imageWidth - font.width(reserve) - 8, 6, 0xff404040, false);
        }
    }

    private Component modeLabel() {
        return Component.translatable(switch (menu.mode()) {
            case NARROW -> "menu.trainmod.ballast_narrow";
            case WIDE -> "menu.trainmod.ballast_wide";
            case TRACK_ONLY -> "menu.trainmod.ballast_track_only";
            case NETHER -> "menu.trainmod.ballast_nether";
        });
    }

    private Component workLabel() {
        return Component.translatable(menu.working() ? "menu.trainmod.ballast_active" : "menu.trainmod.ballast_paused");
    }

    private Component uphillLabel() {
        return Component.translatable(menu.uphill() ? "menu.trainmod.ballast_uphill_on" : "menu.trainmod.ballast_uphill_off");
    }
}
