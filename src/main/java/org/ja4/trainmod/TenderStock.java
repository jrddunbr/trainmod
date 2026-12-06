package org.ja4.trainmod;

import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

final class TenderStock {
    static final int WATER_SLOT = 0;
    static final int FIRST_FUEL_SLOT = 1;

    private final SimpleContainer items;
    private final int waterCapacity;
    private int water;

    TenderStock(SimpleContainer items, boolean large) {
        this.items = items;
        waterCapacity = bucketCapacity(large) * VehicleFuel.STEAM_WATER_TICKS;
    }

    static int bucketCapacity(boolean large) { return large ? 24 : 16; }

    static int slots(boolean large) { return FIRST_FUEL_SLOT + (large ? 4 : 3); }

    int waterCapacity() { return waterCapacity; }

    int water() { return water; }

    int waterTenths() { return water / (VehicleFuel.STEAM_WATER_TICKS / 10); }

    private static final int TICKS_PER_MILLIBUCKET = VehicleFuel.STEAM_WATER_TICKS / 1000;

    int waterRoom() { return (waterCapacity - water) / TICKS_PER_MILLIBUCKET; }

    void fillWater(int millibuckets) { loadWater(water + millibuckets * TICKS_PER_MILLIBUCKET); }

    void loadWater(int ticks) { water = Math.clamp(ticks, 0, waterCapacity); }

    void drawWater(int ticks) { water = Math.max(0, water - ticks); }

    void fillFromBucket() {
        int bucket = VehicleFuel.STEAM_WATER_TICKS;
        if (waterCapacity - water >= bucket && items.getItem(WATER_SLOT).is(Items.WATER_BUCKET)) {
            water += bucket;
            items.setItem(WATER_SLOT, new ItemStack(Items.BUCKET));
        }
    }

    boolean hasCoal() { return coalSlot() >= 0; }

    void useCoal() { items.removeItem(coalSlot(), 1); }

    int fuelSlots() { return items.getContainerSize() - FIRST_FUEL_SLOT; }

    int fillCoal(int amount) {
        int remaining = amount;
        for (int slot = FIRST_FUEL_SLOT; slot < items.getContainerSize() && remaining > 0; slot++) {
            var old = items.getItem(slot);
            if (!old.isEmpty() && !old.is(Items.COAL)) continue;
            int moved = Math.min(Items.COAL.getDefaultMaxStackSize() - old.getCount(), remaining);
            if (moved <= 0) continue;
            items.setItem(slot, new ItemStack(Items.COAL, old.getCount() + moved));
            remaining -= moved;
        }
        return amount - remaining;
    }

    int coalCount() {
        int coal = 0;
        for (int slot = FIRST_FUEL_SLOT; slot < items.getContainerSize(); slot++) {
            var stack = items.getItem(slot);
            if (stack.is(Items.COAL)) coal += stack.getCount();
        }
        return coal;
    }

    private int coalSlot() {
        for (int slot = FIRST_FUEL_SLOT; slot < items.getContainerSize(); slot++) {
            if (items.getItem(slot).is(Items.COAL)) return slot;
        }
        return -1;
    }

    void loadLegacy(Iterable<ItemStack> supplies) {
        items.clearContent();
        water = 0;
        int emptyBuckets = 0;
        int fuelSlot = FIRST_FUEL_SLOT;
        for (var stack : supplies) {
            if (stack.is(Items.WATER_BUCKET)) {
                loadWater(water + stack.getCount() * VehicleFuel.STEAM_WATER_TICKS);
                emptyBuckets += stack.getCount();
            } else if (stack.is(Items.BUCKET)) {
                emptyBuckets += stack.getCount();
            } else if (stack.is(Items.COAL) && fuelSlot < items.getContainerSize()) {
                items.setItem(fuelSlot++, stack);
            }
        }
        if (emptyBuckets > 0) items.setItem(WATER_SLOT, new ItemStack(Items.BUCKET, emptyBuckets));
    }
}
