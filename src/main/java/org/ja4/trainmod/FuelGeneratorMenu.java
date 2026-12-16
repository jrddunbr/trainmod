package org.ja4.trainmod;

import net.minecraft.core.component.DataComponents;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

final class FuelGeneratorMenu extends AbstractContainerMenu {
    static final int FUEL_X = 28, RETURN_X = 80, BATTERY_X = 132, SLOT_Y = 33;
    private final Container machine;
    private final ContainerData data;

    FuelGeneratorMenu(int id, Inventory inventory) {
        this(id, inventory, new SimpleContainer(FuelGenerator.SLOT_COUNT), new SimpleContainerData(2));
    }

    FuelGeneratorMenu(int id, Inventory inventory, Container machine, ContainerData data) {
        super(Trainmod.FUEL_GENERATOR_MENU.get(), id);
        this.machine = machine;
        this.data = data;
        addSlot(new Slot(machine, FuelGenerator.FUEL, FUEL_X, SLOT_Y, Slot.Section.FUEL) {
            @Override
            public boolean mayPlace(ItemStack stack) { return stack.has(DataComponents.COOKING_FUEL); }
        });
        addSlot(new Slot(machine, FuelGenerator.RETURN, RETURN_X, SLOT_Y, Slot.Section.RESULT) {
            @Override
            public boolean mayPlace(ItemStack stack) { return false; }
        });
        addSlot(new Slot(machine, FuelGenerator.BATTERY, BATTERY_X, SLOT_Y, Slot.Section.INPUT) {
            @Override
            public boolean mayPlace(ItemStack stack) { return BatteryPack.isEnergyItem(stack); }

            @Override
            public int getMaxStackSize() { return 1; }
        });
        addStandardInventorySlots(inventory, 8, 85);
        addDataSlots(data);
    }

    int energy() { return data.get(0); }
    int burnPercent() { return data.get(1); }

    @Override
    public boolean stillValid(Player player) { return machine.stillValid(player); }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack moved = stack.copy();
        int destination = getSlot(FuelGenerator.BATTERY).mayPlace(stack) ? FuelGenerator.BATTERY : FuelGenerator.FUEL;
        if (index < FuelGenerator.SLOT_COUNT ? !moveItemStackTo(stack, FuelGenerator.SLOT_COUNT, slots.size(), true)
            : !moveItemStackTo(stack, destination, destination + 1, false)) {
            return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return moved;
    }
}
