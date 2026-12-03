package org.ja4.trainmod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;

final class BatteryShunterScreen extends AbstractContainerScreen<BatteryShunterMenu> {
    private static final Identifier BACKGROUND = Identifier.withDefaultNamespace("textures/gui/container/furnace.png");

    BatteryShunterScreen(BatteryShunterMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, 166);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        int x = leftPos, y = topPos;
        graphics.blit(RenderPipelines.GUI_TEXTURED, BACKGROUND, x, y, 0, 0, imageWidth, imageHeight, 256, 256);
        graphics.fill(x + 7, y + 16, x + 169, y + 72, 0xffc6c6c6);
        graphics.fill(x + 27, y + 39, x + 45, y + 57, 0xff8b8b8b);
        graphics.outline(x + 27, y + 39, 18, 18, 0xff555555);
        graphics.fill(x + 70, y + 43, x + 154, y + 53, 0xff555555);
        graphics.fill(x + 71, y + 44, x + 71 + 82 * menu.percent() / 100, y + 52, 0xff557f59);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        super.extractLabels(graphics, mouseX, mouseY);
        centered(graphics, Component.translatable("menu.trainmod.battery_shunter.slot"), 36, 28);
        centered(graphics, Component.translatable("menu.trainmod.battery_shunter.charge", menu.percent()), 112, 29);
        centered(graphics, Component.translatable("menu.trainmod.battery_shunter.board"), imageWidth / 2, 63);
    }

    private void centered(GuiGraphicsExtractor graphics, Component label, int x, int y) {
        graphics.text(font, label, x - font.width(label) / 2, y, 0xff404040, false);
    }
}
