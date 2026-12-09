package org.ja4.trainmod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

final class Rs3Screen extends AbstractContainerScreen<Rs3Menu> {
    private Button start;
    private Button manual;

    Rs3Screen(Rs3Menu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, 166);
        inventoryLabelY = 75;
    }

    @Override
    protected void init() {
        super.init();
        start = addRenderableWidget(Button.builder(Component.translatable("menu.trainmod.rs3.start"), button ->
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, Rs3Menu.START_SERVICE))
            .bounds(leftPos + 8, topPos + 53, 73, 18).build());
        manual = addRenderableWidget(Button.builder(Component.translatable("menu.trainmod.rs3.manual"), button ->
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, Rs3Menu.SWITCH_TO_MANUAL))
            .bounds(leftPos + 85, topPos + 53, 83, 18).build());
        updateButtons();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        updateButtons();
    }

    private void updateButtons() {
        start.active = menu.stopped() && menu.hasSchedule() && !menu.automatic();
        manual.active = menu.stopped() && (menu.automatic() || menu.crewAssigned());
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        int x = leftPos;
        int y = topPos;
        graphics.fill(x, y, x + imageWidth, y + imageHeight, 0xff373737);
        graphics.fill(x + 1, y + 1, x + imageWidth - 1, y + imageHeight - 1, 0xffefefef);
        graphics.fill(x + 3, y + 3, x + imageWidth - 1, y + imageHeight - 1, 0xff626262);
        graphics.fill(x + 3, y + 3, x + imageWidth - 3, y + imageHeight - 3, 0xffc6c6c6);
        for (var slot : menu.slots) {
            int left = x + slot.x - 1, top = y + slot.y - 1;
            graphics.fill(left, top, left + 18, top + 18, 0xff8b8b8b);
            graphics.outline(left, top, 18, 18, 0xff606060);
        }
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        super.extractLabels(graphics, mouseX, mouseY);
        String mode = !menu.stopped() ? "stop_first" : menu.automatic() ? "automatic"
            : menu.crewAssigned() ? "ready" : menu.hasSchedule() ? "manual_mode" : "no_schedule";
        graphics.text(font, Component.translatable("menu.trainmod.rs3." + mode), 8, 41, 0xff404040, false);
    }
}
