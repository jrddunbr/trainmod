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
    enum Layout { STANDARD, ROTARY, CRATE }

    static final int FILTER_ROW = 33;
    static final int BUFFER_ROW = 73;
    private final int machineSlots;
    private final int extraBufferHeight;
    private final Layout layout;
    private final CargoStation.@Nullable Machine machine;
    private final SimpleContainer filters;
    private final DataSlot mode;
    private final DataSlot fluid;
    private final DataSlot amount;
    private final DataSlot loading;
    private final DataSlot dock;
    private final DataSlot requiresPower;

    CargoStationMenu(int id, Inventory inventory) { this(id, inventory, Layout.STANDARD, null); }

    CargoStationMenu(int id, Inventory inventory, Layout layout) { this(id, inventory, layout, null); }

    CargoStationMenu(int id, Inventory inventory, CargoStation.@Nullable Machine machine) {
        this(id, inventory, machine == null ? Layout.STANDARD : machine.crate() ? Layout.CRATE
            : machine.kind == CargoStation.Kind.ROTARY_UNLOADER ? Layout.ROTARY : Layout.STANDARD, machine);
    }

    private CargoStationMenu(int id, Inventory inventory, Layout layout, CargoStation.@Nullable Machine machine) {
        super(switch (layout) {
            case STANDARD -> Trainmod.CARGO_STATION_MENU.get();
            case ROTARY -> Trainmod.ROTARY_UNLOADER_MENU.get();
            case CRATE -> Trainmod.SIDE_CARGO_MENU.get();
        }, id);
        this.layout = layout;
        this.machine = machine;
        int bufferSlots = switch (layout) {
            case STANDARD -> CargoStation.SLOTS;
            case ROTARY -> CargoStation.ROTARY_BUFFER_SLOTS;
            case CRATE -> 1;
        };
        machineSlots = CargoStation.SLOTS + bufferSlots;
        extraBufferHeight = 18 * ((bufferSlots - 1) / CargoStation.SLOTS);
        filters = machine == null ? new SimpleContainer(CargoStation.SLOTS) : machine.filters;
        var buffer = machine == null ? new SimpleContainer(bufferSlots) : machine.buffer;
        mode = addDataSlot(DataSlot.standalone());
        fluid = addDataSlot(DataSlot.standalone());
        amount = addDataSlot(DataSlot.standalone());
        loading = addDataSlot(DataSlot.standalone());
        dock = addDataSlot(DataSlot.standalone());
        requiresPower = addDataSlot(DataSlot.standalone());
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
            int x = crate() ? 129 : 8 + 18 * (slot % CargoStation.SLOTS);
            addSlot(new Slot(buffer, slot, x, BUFFER_ROW + 18 * (slot / CargoStation.SLOTS)) {
                @Override
                public boolean isActive() { return !fluid(); }

                @Override
                public boolean mayPlace(ItemStack stack) {
                    return isActive() && (crate() || loading() && (machine == null || machine.permits(ItemResource.of(stack))));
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
        requiresPower.set(machine.requiresPower() ? 1 : 0);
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

    boolean crate() { return layout == Layout.CRATE; }

    boolean requiresPower() { return requiresPower.get() != 0; }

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
        } else if (id == 1 && (machine.kind.dock() || machine.kind.fluid || machine.crate())) {
            machine.toggleDirection();
        } else if (id == 2 && machine.crate()) {
            machine.togglePowerMode();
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
