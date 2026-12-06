package org.ja4.trainmod;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.transfer.item.ItemResource;
import org.jspecify.annotations.Nullable;

final class CargoStationMenu extends AbstractContainerMenu {
    static final int FILTER_ROW = 33;
    static final int BUFFER_ROW = 73;
    private final int machineSlots;
    private final int extraBufferHeight;
    private final CargoStation.@Nullable Machine machine;
    private final SimpleContainer filters;
    private final DataSlot mode;
    private final DataSlot fluid;
    private final DataSlot amount;
    private final DataSlot loading;
    private final DataSlot dock;

    CargoStationMenu(int id, Inventory inventory) { this(id, inventory, false, null); }

    CargoStationMenu(int id, Inventory inventory, boolean rotary) { this(id, inventory, rotary, null); }

    CargoStationMenu(int id, Inventory inventory, CargoStation.@Nullable Machine machine) {
        this(id, inventory, machine != null && machine.kind == CargoStation.Kind.ROTARY_UNLOADER, machine);
    }

    private CargoStationMenu(int id, Inventory inventory, boolean rotary, CargoStation.@Nullable Machine machine) {
        super(rotary ? Trainmod.ROTARY_UNLOADER_MENU.get() : Trainmod.CARGO_STATION_MENU.get(), id);
        this.machine = machine;
        int bufferSlots = rotary ? CargoStation.ROTARY_BUFFER_SLOTS : CargoStation.SLOTS;
        machineSlots = CargoStation.SLOTS + bufferSlots;
        extraBufferHeight = 18 * (bufferSlots / CargoStation.SLOTS - 1);
        filters = machine == null ? new SimpleContainer(CargoStation.SLOTS) : machine.filters;
        var buffer = machine == null ? new SimpleContainer(bufferSlots) : machine.buffer;
        mode = addDataSlot(DataSlot.standalone());
        fluid = addDataSlot(DataSlot.standalone());
        amount = addDataSlot(DataSlot.standalone());
        loading = addDataSlot(DataSlot.standalone());
        dock = addDataSlot(DataSlot.standalone());
        updateData();
        for (int slot = 0; slot < CargoStation.SLOTS; slot++) {
            addSlot(new Slot(filters, slot, 8 + 18 * slot, FILTER_ROW) {
                @Override
                public boolean mayPlace(ItemStack stack) { return false; }

                @Override
                public boolean mayPickup(Player player) { return false; }
            });
        }
        for (int slot = 0; slot < bufferSlots; slot++) {
            addSlot(new Slot(buffer, slot, 8 + 18 * (slot % CargoStation.SLOTS), BUFFER_ROW + 18 * (slot / CargoStation.SLOTS)) {
                @Override
                public boolean isActive() { return !fluid(); }

                @Override
                public boolean mayPlace(ItemStack stack) {
                    return isActive() && loading.get() != 0 && (machine == null || machine.permits(ItemResource.of(stack)));
                }
            });
        }
        addStandardInventorySlots(inventory, 8, 105 + extraBufferHeight);
    }

    private void updateData() {
        if (machine == null) return;
        mode.set(machine.whitelist ? 1 : 0);
        fluid.set(machine.kind.fluid ? 1 : 0);
        amount.set(machine.fluid.getAmountAsInt(0));
        loading.set(machine.loading() ? 1 : 0);
        dock.set(machine.kind.dock() ? 1 : 0);
    }

    @Override
    public void broadcastChanges() {
        updateData();
        super.broadcastChanges();
    }

    boolean whitelist() { return mode.get() != 0; }

    boolean fluid() { return fluid.get() != 0; }

    int fluidAmount() { return amount.get(); }

    boolean dock() { return dock.get() != 0; }

    boolean loading() { return loading.get() != 0; }

    int extraBufferHeight() { return extraBufferHeight; }

    @Override
    public boolean stillValid(Player player) { return machine == null || machine.accessible(player); }

    @Override
    public boolean clickMenuButton(Player player, int id) {
        if (machine == null || !stillValid(player)) return false;
        if (id == 0) {
            machine.whitelist = !machine.whitelist;
            machine.setChanged();
        } else if (id == 1 && machine.kind.dock()) {
            machine.toggleDockMode();
        } else return false;
        broadcastChanges();
        return true;
    }

    @Override
    public void clicked(int index, int mouseButton, ContainerInput type, Player player) {
        if (index >= 0 && index < CargoStation.SLOTS) {
            if (machine != null && type == ContainerInput.PICKUP && stillValid(player)) {
                machine.setFilter(index, mouseButton == 1 ? ItemStack.EMPTY : getCarried());
                broadcastChanges();
            }
            return;
        }
        if (fluid() && index >= CargoStation.SLOTS && index < machineSlots) return;
        super.clicked(index, mouseButton, type, player);
    }

    @Override
    public boolean canDragTo(Slot slot) {
        return slot.container != filters && slot.isActive() && super.canDragTo(slot);
    }

    @Override
    public boolean canTakeItemForPickAll(ItemStack carried, Slot slot) {
        return slot.container != filters && slot.isActive() && super.canTakeItemForPickAll(carried, slot);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < CargoStation.SLOTS || index >= slots.size() || !slots.get(index).hasItem()) return ItemStack.EMPTY;
        var slot = slots.get(index);
        var stack = slot.getItem();
        var original = stack.copy();
        int firstPlayer = machineSlots;
        int firstHotbar = slots.size() - 9;
        boolean moved;
        if (index < machineSlots) {
            moved = !fluid() && moveItemStackTo(stack, firstPlayer, slots.size(), true);
        } else if (slots.get(CargoStation.SLOTS).mayPlace(stack)
            && moveItemStackTo(stack, CargoStation.SLOTS, machineSlots, false)) {
            moved = true;
        } else if (index < firstHotbar) {
            moved = moveItemStackTo(stack, firstHotbar, slots.size(), false);
        } else {
            moved = moveItemStackTo(stack, firstPlayer, firstHotbar, false);
        }
        if (!moved) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return original;
    }
}
