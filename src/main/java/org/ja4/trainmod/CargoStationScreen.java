package org.ja4.trainmod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

final class CargoStationScreen extends AbstractContainerScreen<CargoStationMenu> {
    private Button mode;
    private Button direction;
    private Button power;

    CargoStationScreen(CargoStationMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, 186 + menu.extraBufferHeight() + CargoStationMenu.PLACEMENT_HEIGHT);
        inventoryLabelY = 94 + menu.extraBufferHeight() + CargoStationMenu.PLACEMENT_HEIGHT;
    }

    @Override
    protected void init() {
        super.init();
        mode = addRenderableWidget(Button.builder(modeLabel(), button -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 0))
            .bounds(leftPos + 93, topPos + 16, 75, 14).build());
        direction = addRenderableWidget(Button.builder(directionLabel(), button ->
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 1))
            .bounds(leftPos + 8, topPos + 60, 88, 12).build());
        power = addRenderableWidget(Button.builder(powerLabel(), button -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, 2))
            .bounds(leftPos + 8, topPos + 76, 88, 12).build());
        power.visible = menu.crate();
        direction.visible = hasTransferControl();
    }

    @Override
    protected void containerTick() {
        super.containerTick();
        mode.setMessage(modeLabel());
        direction.visible = hasTransferControl();
        direction.setMessage(directionLabel());
        power.visible = menu.crate();
        power.setMessage(powerLabel());
    }

    private boolean hasTransferControl() { return menu.dock() || menu.fluid() || menu.crate(); }

    private Component directionLabel() {
        if (menu.fluid()) return Component.translatable(menu.loading()
            ? "menu.trainmod.cargo_fluid_import" : "menu.trainmod.cargo_fluid_export");
        return Component.translatable(menu.loading() ? "menu.trainmod.dock_load" : "menu.trainmod.dock_unload");
    }

    private Component powerLabel() {
        return Component.translatable(menu.requiresPower() ? "menu.trainmod.cargo_requires_power" : "menu.trainmod.cargo_always_on");
    }

    private Component modeLabel() {
        return Component.translatable(menu.whitelist() ? "menu.trainmod.cargo_whitelist" : "menu.trainmod.cargo_blacklist");
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        graphics.fill(leftPos, topPos, leftPos + imageWidth, topPos + imageHeight, 0xff373737);
        graphics.fill(leftPos + 1, topPos + 1, leftPos + imageWidth - 1, topPos + imageHeight - 1, 0xffefefef);
        graphics.fill(leftPos + 3, topPos + 3, leftPos + imageWidth - 1, topPos + imageHeight - 1, 0xff626262);
        graphics.fill(leftPos + 3, topPos + 3, leftPos + imageWidth - 3, topPos + imageHeight - 3, 0xffc6c6c6);
        for (var slot : menu.slots) if (slot.isActive()) slotBackground(graphics, slot.x - 1, slot.y - 1);
        if (menu.fluid()) {
            graphics.fill(leftPos + 8, topPos + 86, leftPos + 168, topPos + 91, 0xff555555);
            graphics.fill(leftPos + 9, topPos + 87, leftPos + 9 + menu.fluidAmount() * 158 / CargoStation.BUFFER_CAPACITY,
                topPos + 90, 0xff52798e);
        }
    }

    private void slotBackground(GuiGraphicsExtractor graphics, int x, int y) {
        graphics.fill(leftPos + x, topPos + y, leftPos + x + 18, topPos + y + 18, 0xff8b8b8b);
        graphics.outline(leftPos + x, topPos + y, 18, 18, 0xff606060);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        super.extractLabels(graphics, mouseX, mouseY);
        graphics.text(font, Component.translatable(menu.fluid() ? "menu.trainmod.cargo_fluid_filter" : "menu.trainmod.cargo_item_filter"),
            8, 20, 0xff404040, false);
        graphics.text(font, Component.translatable("menu.trainmod.cargo_filter_help"), 8, 52, 0xff404040, false);
        Component buffer = menu.fluid()
            ? Component.translatable("menu.trainmod.cargo_fluid_buffer", menu.fluidAmount(), CargoStation.BUFFER_CAPACITY)
            : Component.translatable("menu.trainmod.cargo_item_buffer");
        int x = menu.crate() ? 137 - font.width(buffer) / 2 : menu.dock() ? 104 : 8;
        graphics.text(font, buffer, x, menu.fluid() ? 76 : 63, 0xff404040, false);
        int placementY = CargoStationMenu.PLACEMENT_ROW + menu.extraBufferHeight();
        var placement = menu.placement();
        if (placement != null) {
            placementLine(graphics, placement.status(), placementY, mouseX, mouseY);
            placementLine(graphics, placement.track(), placementY + 11, mouseX, mouseY);
        }
    }

    private void placementLine(GuiGraphicsExtractor graphics, Component content, int y, int mouseX, int mouseY) {
        String text = content.getString();
        int available = imageWidth - 16;
        boolean clipped = font.width(text) > available;
        graphics.text(font, clipped ? font.plainSubstrByWidth(text, available - font.width("…")) + "…" : text,
            8, y, 0xff404040, false);
        if (clipped && mouseX >= leftPos + 8 && mouseX < leftPos + imageWidth - 8 && mouseY >= topPos + y && mouseY < topPos + y + 9)
            graphics.setTooltipForNextFrame(font, content, mouseX, mouseY);
    }
}
