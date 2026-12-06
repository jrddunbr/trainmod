package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.phys.AABB;

final class WellCargo {
    static final double FLOOR = 0.30;
    static final int SLOTS = 4;
    record Load(int slot, int length) {
        double bottom() { return FLOOR + slot / 2; }
        double center() { return length == 4 ? 0 : slot % 2 == 0 ? 1 : -1; }
        AABB bounds() { return new AABB(-0.5, bottom(), center() - length / 2.0, 0.5, bottom() + 1, center() + length / 2.0); }
    }

    private final NonNullList<ItemStack> stacks = NonNullList.withSize(SLOTS, ItemStack.EMPTY);
    private double mass;

    static List<Load> loads(int layout) {
        List<Load> result = new ArrayList<>();
        for (int slot = 0; slot < SLOTS; slot++) {
            int length = 2 * (layout >> (2 * slot) & 3);
            if (length == 2 || length == 4) result.add(new Load(slot, length));
        }
        return result;
    }

    int layout() {
        int result = 0;
        for (int slot = 0; slot < SLOTS; slot++) result |= (ShippingContainer.length(stacks.get(slot)) / 2) << (2 * slot);
        return result;
    }

    static double height(int layout, double emptyHeight) {
        return layout >= 16 ? FLOOR + 2 : layout != 0 ? FLOOR + 1 : emptyHeight;
    }

    private int occupying(int slot) {
        if (!stacks.get(slot).isEmpty()) return slot;
        return slot % 2 == 1 && ShippingContainer.length(stacks.get(slot - 1)) == 4 ? slot - 1 : -1;
    }

    boolean insert(int slot, ItemStack stack) {
        int length = ShippingContainer.length(stack);
        if (length == 0) return false;
        int start = length == 4 ? slot & ~1 : slot;
        for (int segment = start; segment < start + length / 2; segment++) {
            if (occupying(segment) >= 0 || segment >= 2 && occupying(segment - 2) < 0) return false;
        }
        replace(start, stack.copyWithCount(1));
        return true;
    }

    ItemStack remove(int slot) {
        int start = occupying(slot);
        if (start < 0) return ItemStack.EMPTY;
        ItemStack item = stacks.get(start);
        if (start < 2) {
            for (int segment = start; segment < start + ShippingContainer.length(item) / 2; segment++) {
                if (occupying(segment + 2) >= 0) return ItemStack.EMPTY;
            }
        }
        return replace(start, ItemStack.EMPTY);
    }

    List<ItemStack> stacks() { return stacks; }

    void load(List<ItemStack> items) {
        stacks.clear();
        mass = 0;
        for (int i = 0; i < Math.min(items.size(), SLOTS); i++) insert(i, items.get(i));
    }

    double mass() { return mass; }

    private ItemStack replace(int slot, ItemStack stack) {
        var previous = stacks.set(slot, stack);
        mass = Math.max(0, mass + massOf(stack) - massOf(previous));
        return previous;
    }

    private static double massOf(ItemStack stack) {
        int length = ShippingContainer.length(stack);
        if (length == 0) return 0;
        double mass = length * 0.16;
        for (var stored : stack.getOrDefault(DataComponents.CONTAINER, ItemContainerContents.EMPTY).nonEmptyItems()) {
            var item = stored.create();
            mass += (double) item.getCount() / item.getMaxStackSize() / 27;
        }
        return mass;
    }
}
