package org.ja4.trainmod;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;

final class CabooseScreen extends ContainerScreen {
    CabooseScreen(ChestMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    protected void init() {
        super.init();
        addWorkbenchButton("container.crafting", CabooseMenu.CRAFTING, 0, 54);
        addWorkbenchButton("container.furnace", CabooseMenu.FURNACE, 56, 54);
        addWorkbenchButton("container.stonecutter", CabooseMenu.STONECUTTER, 112, 64);
    }

    private void addWorkbenchButton(String label, int action, int x, int width) {
        addRenderableWidget(Button.builder(Component.translatable(label), button ->
            minecraft.gameMode.handleInventoryButtonClick(menu.containerId, action))
            .bounds(leftPos + x, topPos + imageHeight + 2, width, 20).build());
    }
}
