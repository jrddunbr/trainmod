package org.ja4.trainmod;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;

final class Rs3Menu extends AbstractContainerMenu {
    static final int START_SERVICE = 0;
    static final int SWITCH_TO_MANUAL = 1;
    private static final int FUEL_SLOTS = 9;

    private final @Nullable TrainVehicle locomotive;
    private final SimpleContainer fuel;
    private final DataSlot schedule = addDataSlot(DataSlot.standalone());
    private final DataSlot automatic = addDataSlot(DataSlot.standalone());
    private final DataSlot assignedCrew = addDataSlot(DataSlot.standalone());
    private final DataSlot stopped = addDataSlot(DataSlot.standalone());

    Rs3Menu(int id, Inventory player) { this(id, player, new SimpleContainer(FUEL_SLOTS), null); }

    Rs3Menu(int id, Inventory player, SimpleContainer fuel, @Nullable TrainVehicle locomotive) {
        super(Trainmod.RS3_MENU.get(), id);
        this.locomotive = locomotive;
        this.fuel = fuel;
        for (int i = 0; i < FUEL_SLOTS; i++) {
            addSlot(new Slot(fuel, i, 8 + 18 * i, 20, Slot.Section.FUEL) {
                @Override
                public boolean mayPlace(ItemStack stack) { return stack.is(VehicleFuel.DIESEL); }

                @Override
                public int getMaxStackSize(ItemStack stack) { return 1; }
            });
        }
        addStandardInventorySlots(player, 8, 86);
        updateService();
    }

    private void updateService() {
        if (locomotive == null) return;
        schedule.set(locomotive.serviceName().isEmpty() ? 0 : 1);
        automatic.set(locomotive.trolleyAutomatic() ? 1 : 0);
        assignedCrew.set(locomotive.hasAssignedRoadCrew() ? 1 : 0);
        stopped.set(Math.abs(locomotive.trafficSpeed()) <= 0.001 ? 1 : 0);
    }

    @Override
    public void broadcastChanges() {
        updateService();
        super.broadcastChanges();
    }

    boolean hasSchedule() { return schedule.get() != 0; }

    boolean automatic() { return automatic.get() != 0; }

    boolean crewAssigned() { return assignedCrew.get() != 0; }

    boolean stopped() { return stopped.get() != 0; }

    @Override
    public boolean stillValid(Player player) {
        return locomotive == null || player.level() == locomotive.level() && fuel.stillValid(player);
    }

    @Override
    public boolean clickMenuButton(Player player, int action) {
        if (locomotive == null || !(player.level() instanceof ServerLevel level) || !stillValid(player)) return false;
        updateService();
        if (!stopped()) return false;
        if (action == START_SERVICE && hasSchedule() && !automatic()) locomotive.toggleTrolley(level, player);
        else if (action == SWITCH_TO_MANUAL && (automatic() || crewAssigned())) locomotive.releaseServiceCrew(level, player);
        else return false;
        broadcastChanges();
        return true;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        var slot = slots.get(index);
        if (!slot.hasItem()) return ItemStack.EMPTY;
        var stack = slot.getItem();
        var original = stack.copy();
        if (index < FUEL_SLOTS ? !moveItemStackTo(stack, FUEL_SLOTS, slots.size(), true)
            : !moveItemStackTo(stack, 0, FUEL_SLOTS, false)) return ItemStack.EMPTY;
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return original;
    }
}
