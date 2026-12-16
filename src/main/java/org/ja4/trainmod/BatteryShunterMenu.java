package org.ja4.trainmod;

import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

final class BatteryShunterMenu extends AbstractContainerMenu {
    private final Container battery;
    private final ContainerData charge;

    BatteryShunterMenu(int id, Inventory inventory) {
        this(id, inventory, new SimpleContainer(1), new SimpleContainerData(1));
    }

    BatteryShunterMenu(int id, Inventory inventory, Container battery, ContainerData charge) {
        super(Trainmod.BATTERY_SHUNTER_MENU.get(), id);
        this.battery = battery;
        this.charge = charge;
        addSlot(new Slot(battery, 0, 28, 40, Slot.Section.INPUT) {
            @Override
            public boolean mayPlace(ItemStack stack) { return BatteryPack.isEnergyItem(stack); }

            @Override
            public int getMaxStackSize() { return 1; }
        });
        addStandardInventorySlots(inventory, 8, 85);
        addDataSlots(charge);
    }

    int percent() { return charge.get(0); }

    @Override
    public boolean stillValid(Player player) { return battery.stillValid(player); }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack moved = stack.copy();
        if (index == 0 ? !moveItemStackTo(stack, 1, slots.size(), true) : !moveItemStackTo(stack, 0, 1, false)) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return moved;
    }
}
