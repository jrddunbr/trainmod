package org.ja4.trainmod;

import java.util.Locale;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;

final class TenderScreen extends AbstractContainerScreen<TenderMenu> {
    private static final Identifier BACKGROUND = Identifier.withDefaultNamespace("textures/gui/container/furnace.png");

    TenderScreen(TenderMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, 166);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        int x = leftPos, y = topPos;
        graphics.blit(RenderPipelines.GUI_TEXTURED, BACKGROUND, x, y, 0, 0, imageWidth, imageHeight, 256, 256);
        graphics.fill(x + 7, y + 16, x + 169, y + 72, 0xffc6c6c6);
        for (int i = 0; i < menu.supplySlots(); i++) {
            var slot = menu.slots.get(i);
            graphics.fill(x + slot.x - 1, y + slot.y - 1, x + slot.x + 17, y + slot.y + 17, 0xff8b8b8b);
            graphics.outline(x + slot.x - 1, y + slot.y - 1, 18, 18, 0xff555555);
        }
        graphics.fill(x + 27, y + 62, x + 150, y + 69, 0xff555555);
        int filled = 121 * menu.waterTenths() / (10 * menu.capacity());
        graphics.fill(x + 28, y + 63, x + 28 + filled, y + 68, FuelGauges.Supply.WATER.color);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        super.extractLabels(graphics, mouseX, mouseY);
        String water = String.format(Locale.ROOT, "%.1f", menu.waterTenths() / 10.0);
        centered(graphics, Component.translatable("menu.trainmod.tender.water", water, menu.capacity()), 88, 19);
        centered(graphics, Component.translatable("menu.trainmod.tender.bucket"), 36, 30);
        int first = menu.slots.get(TenderStock.FIRST_FUEL_SLOT).x;
        int last = menu.slots.get(menu.supplySlots() - 1).x;
        centered(graphics, Component.translatable("menu.trainmod.tender.fuel"), (first + last) / 2 + 8, 30);
    }

    private void centered(GuiGraphicsExtractor graphics, Component label, int x, int y) {
        graphics.text(font, label, x - font.width(label) / 2, y, 0xff404040, false);
    }
}
