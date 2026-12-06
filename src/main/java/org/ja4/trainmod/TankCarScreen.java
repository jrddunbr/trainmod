package org.ja4.trainmod;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;

final class TankCarScreen extends AbstractContainerScreen<TankCarMenu> {
    private static final Identifier BACKGROUND = Identifier.withDefaultNamespace("textures/gui/container/furnace.png");

    TankCarScreen(TankCarMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title, 176, 166);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        int x = leftPos, y = topPos;
        graphics.blit(RenderPipelines.GUI_TEXTURED, BACKGROUND, x, y, 0, 0, imageWidth, imageHeight, 256, 256);
        graphics.fill(x + 7, y + 16, x + 169, y + 73, 0xffc6c6c6);
        graphics.fill(x + 15, y + 30, x + 161, y + 40, 0xff555555);
        int filled = menu.fluidAmount() * 144 / CargoStation.CAR_TANK_CAPACITY;
        if (filled > 0) graphics.fill(x + 16, y + 31, x + 16 + filled, y + 39, 0xff52798e);
        for (int i = 0; i < TankCarMenu.PORT_SLOTS; i++) {
            var slot = menu.slots.get(i);
            int sx = x + slot.x - 1, sy = y + slot.y - 1;
            graphics.fill(sx, sy, sx + 18, sy + 18, 0xff8b8b8b);
            graphics.outline(sx, sy, 18, 18, 0xff555555);
        }
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        super.extractLabels(graphics, mouseX, mouseY);
        centered(graphics, Component.translatable("message.trainmod.tank_contents",
            menu.fluidName(), menu.fluidAmount(), CargoStation.CAR_TANK_CAPACITY), imageWidth / 2, 19);
        centered(graphics, Component.translatable("menu.trainmod.tank_into_tank"), 47, 44);
        centered(graphics, Component.translatable("menu.trainmod.tank_into_container"), 129, 44);
    }

    private void centered(GuiGraphicsExtractor graphics, Component label, int x, int y) {
        graphics.text(font, label, x - font.width(label) / 2, y, 0xff404040, false);
    }
}
