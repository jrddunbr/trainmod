package org.ja4.trainmod;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.ResourceHandlerUtil;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import org.jspecify.annotations.Nullable;

final class TankCarMenu extends AbstractContainerMenu {
    static final int INTO_TANK = 0, INTO_CONTAINER = 1, PORT_SLOTS = 2;
    private final SimpleContainer supplies;
    private final @Nullable ResourceHandler<FluidResource> tank;
    private final DataSlot amount = addDataSlot(DataSlot.standalone());
    // Menu data packets carry 16 bits per slot.
    private final DataSlot fluidLow = addDataSlot(DataSlot.standalone());
    private final DataSlot fluidHigh = addDataSlot(DataSlot.standalone());

    TankCarMenu(int id, Inventory inventory) {
        this(id, inventory, new SimpleContainer(PORT_SLOTS), null);
    }

    TankCarMenu(int id, Inventory inventory, SimpleContainer supplies, @Nullable ResourceHandler<FluidResource> tank) {
        super(Trainmod.TANK_CAR_MENU.get(), id);
        this.supplies = supplies;
        this.tank = tank;
        addPort(INTO_TANK, 39);
        addPort(INTO_CONTAINER, 121);
        addStandardInventorySlots(inventory, 8, 85);
        readTank();
    }

    private void addPort(int index, int x) {
        addSlot(new Slot(supplies, index, x, 56, Slot.Section.INPUT) {
            @Override
            public boolean mayPlace(ItemStack stack) { return fluidContainer(stack) != null; }

            @Override
            public int getMaxStackSize() { return 1; }
        });
    }

    static @Nullable ResourceHandler<FluidResource> fluidContainer(ItemStack stack) {
        return stack.isEmpty() ? null : ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Fluid.ITEM);
    }

    private void readTank() {
        if (tank == null) return;
        amount.set(tank.getAmountAsInt(0));
        int fluidId = tank.getResource(0).isEmpty() ? 0 : BuiltInRegistries.FLUID.getId(tank.getResource(0).getFluid()) + 1;
        fluidLow.set((short) fluidId);
        fluidHigh.set((short) (fluidId >>> 16));
    }

    @Override
    public void broadcastChanges() {
        readTank();
        super.broadcastChanges();
    }

    int fluidAmount() { return amount.get(); }

    Component fluidName() {
        int id = ((fluidHigh.get() & 0xffff) << 16 | (fluidLow.get() & 0xffff)) - 1;
        var fluid = id < 0 ? FluidResource.EMPTY : FluidResource.of(BuiltInRegistries.FLUID.byId(id));
        return fluid.isEmpty() ? Component.translatable("menu.trainmod.cargo_empty") : fluid.getHoverName();
    }

    @Override
    public boolean stillValid(Player player) { return supplies.stillValid(player); }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        if (index < 0 || index >= slots.size()) return ItemStack.EMPTY;
        var slot = slots.get(index);
        var stack = slot.getItem();
        if (stack.isEmpty()) return ItemStack.EMPTY;
        var original = stack.copy();
        if (index < PORT_SLOTS) {
            if (!moveItemStackTo(stack, PORT_SLOTS, slots.size(), true)) return ItemStack.EMPTY;
        } else {
            var contents = fluidContainer(stack);
            if (contents == null) return ItemStack.EMPTY;
            int port = ResourceHandlerUtil.isEmpty(contents) ? INTO_CONTAINER : INTO_TANK;
            if (!moveItemStackTo(stack, port, port + 1, false)) return ItemStack.EMPTY;
        }
        if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
        else slot.setChanged();
        return original;
    }
}
