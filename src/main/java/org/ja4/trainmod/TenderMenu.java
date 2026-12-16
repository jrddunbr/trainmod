package org.ja4.trainmod;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class TenderMenu extends AbstractContainerMenu {
    private final SimpleContainer supplies;
    private final int capacity;
    private final DataSlot water;

    TenderMenu(int id, Inventory inventory, boolean large) {
        this(id, inventory, new SimpleContainer(TenderStock.slots(large)), large, DataSlot.standalone());
    }

    TenderMenu(int id, Inventory inventory, SimpleContainer supplies, boolean large, DataSlot water) {
        super((large ? Trainmod.MODEL_60_TENDER_MENU : Trainmod.TENDER_MENU).get(), id);
        this.supplies = supplies;
        this.capacity = TenderStock.bucketCapacity(large);
        this.water = water;

        addSlot(new Slot(supplies, TenderStock.WATER_SLOT, 28, 42, Slot.Section.INPUT) {
            @Override
            public boolean mayPlace(ItemStack stack) { return stack.is(Items.WATER_BUCKET); }

            @Override
            public int getMaxStackSize() { return 1; }
        });
        for (int slot = TenderStock.FIRST_FUEL_SLOT; slot < supplySlots(); slot++) {
            addSlot(new Slot(supplies, slot, 70 + 18 * (slot - TenderStock.FIRST_FUEL_SLOT), 42, Slot.Section.FUEL) {
                @Override
                public boolean mayPlace(ItemStack stack) { return stack.is(Items.COAL); }
            });
        }
        addStandardInventorySlots(inventory, 8, 85);
        addDataSlot(water);
    }

    int capacity() { return capacity; }

    int waterTenths() { return water.get(); }

    int supplySlots() { return supplies.getContainerSize(); }

    @Override
    public boolean stillValid(Player player) { return supplies.stillValid(player); }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        Slot slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        ItemStack stack = slot.getItem();
        ItemStack moved = stack.copy();
        boolean transferred;
        if (index < supplySlots()) {
            transferred = moveItemStackTo(stack, supplySlots(), slots.size(), true);
        } else if (stack.is(Items.WATER_BUCKET)) {
            transferred = moveItemStackTo(stack, TenderStock.WATER_SLOT, TenderStock.FIRST_FUEL_SLOT, false);
        } else {
            transferred = moveItemStackTo(stack, TenderStock.FIRST_FUEL_SLOT, supplySlots(), false);
        }
        if (!transferred) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return moved;
    }
}
