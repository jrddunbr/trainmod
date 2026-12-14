package org.ja4.trainmod;

import java.util.function.Predicate;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import org.jspecify.annotations.Nullable;

final class VehicleFuel {
    private static final int LIQUID_FUEL_MULTIPLIER = 10;
    static final int STEAM_COAL_TICKS = 400;
    static final int STEAM_WATER_TICKS = 400 * LIQUID_FUEL_MULTIPLIER;
    static final int DIESEL_TICKS = 1200 * LIQUID_FUEL_MULTIPLIER;
    static final int BATTERY_TICKS = 200;
    static final int BATTERY_FE_PER_TICK = 20;
    static final int SHUNTER_BATTERY_CAPACITY = 16_000;
    static final int SHUNTER_FE_PER_TICK = 2;
    static final int SUPPLY_SLOTS = 9;
    static final TagKey<Item> EXTERNAL_DIESEL = TagKey.create(Registries.ITEM,
        Identifier.fromNamespaceAndPath("c", "buckets/diesel"));
    static final TagKey<Item> DIESEL = TagKey.create(Registries.ITEM,
        Identifier.fromNamespaceAndPath(Trainmod.ID, "diesel_buckets"));

    private final int firstDieselSlot;
    private int diesel;
    private int coal;
    private int water;
    private final int batteryCapacity;
    private final int batteryDraw;
    private int batteryEnergy;

    VehicleFuel() { this(0); }

    VehicleFuel(int firstDieselSlot) {
        this(BATTERY_TICKS * BATTERY_FE_PER_TICK, BATTERY_FE_PER_TICK, firstDieselSlot);
    }

    VehicleFuel(int batteryCapacity, int batteryDraw) {
        this(batteryCapacity, batteryDraw, 0);
    }

    private VehicleFuel(int batteryCapacity, int batteryDraw, int firstDieselSlot) {
        this.firstDieselSlot = firstDieselSlot;
        this.batteryCapacity = batteryCapacity;
        this.batteryDraw = batteryDraw;
    }

    SteamTraction.Output steam(double throttle, TenderStock tender) {
        return SteamTraction.TIMED.evaluate(new SteamTraction.Input(throttle),
            coal > 0 || tender.hasCoal(), water > 0 || tender.water() > 0);
    }

    void burnSteam(TenderStock tender, SteamTraction.Output output) {
        if (output.coalTicks() > 0 && coal == 0) {
            tender.useCoal();
            coal = STEAM_COAL_TICKS;
        }
        coal -= output.coalTicks();
        int legacyWater = Math.min(water, output.waterTicks());
        water -= legacyWater;
        tender.drawWater(output.waterTicks() - legacyWater);
    }

    boolean hasDiesel(SimpleContainer supplies) {
        return diesel > 0 || bucketSlot(supplies, firstDieselSlot, stack -> stack.is(DIESEL)) >= 0;
    }

    void burnDiesel(SimpleContainer supplies) {
        burnDiesel(supplies, 1);
    }

    boolean burnDiesel(SimpleContainer supplies, int ticks) {
        if (diesel < ticks) {
            int slot = bucketSlot(supplies, firstDieselSlot, stack -> stack.is(DIESEL));
            if (slot < 0) return false;
            returnBucket(supplies, slot);
            diesel += DIESEL_TICKS;
        }
        diesel -= ticks;
        return true;
    }

    int batteryRoom() { return batteryCapacity - batteryEnergy; }
    boolean canCharge() { return batteryRoom() > 0; }
    boolean hasCharge() { return batteryEnergy >= batteryDraw; }
    void drawCharge() { batteryEnergy -= batteryDraw; }
    void charge() { charge(BATTERY_FE_PER_TICK); }
    void charge(int energy) { batteryEnergy = Math.min(batteryEnergy + energy, batteryCapacity); }
    int chargePercent() { return percent(batteryEnergy, batteryCapacity); }

    int dieselPercent(SimpleContainer supplies) {
        int buckets = countBuckets(supplies, firstDieselSlot, stack -> stack.is(DIESEL));
        return percent(diesel + buckets * DIESEL_TICKS, (supplies.getContainerSize() - firstDieselSlot) * DIESEL_TICKS);
    }

    int waterPercent(@Nullable TenderStock tender) {
        int capacity = tender == null ? TenderStock.bucketCapacity(false) * STEAM_WATER_TICKS : tender.waterCapacity();
        return percent(water + (tender == null ? 0 : tender.water()), capacity);
    }

    int coalPercent(@Nullable TenderStock tender) {
        int slots = tender == null ? TenderStock.slots(false) - TenderStock.FIRST_FUEL_SLOT : tender.fuelSlots();
        int stock = tender == null ? 0 : tender.coalCount();
        return percent(coal + stock * STEAM_COAL_TICKS, slots * Items.COAL.getDefaultMaxStackSize() * STEAM_COAL_TICKS);
    }

    static int percent(long amount, long capacity) {
        return amount <= 0 || capacity <= 0 ? 0 : Math.clamp((int) (100.0 * amount / capacity), 1, 100);
    }

    private static int countBuckets(SimpleContainer supplies, int first, Predicate<ItemStack> accepts) {
        int count = 0;
        for (int slot = bucketSlot(supplies, first, accepts); slot >= 0; slot = bucketSlot(supplies, slot + 1, accepts)) {
            count++;
        }
        return count;
    }

    private static int bucketSlot(SimpleContainer supplies, int first, Predicate<ItemStack> accepts) {
        for (int i = first; i < supplies.getContainerSize(); i++) {
            if (accepts.test(supplies.getItem(i))) return i;
        }
        return -1;
    }

    private static void returnBucket(SimpleContainer supplies, int slot) {
        supplies.setItem(slot, new ItemStack(Items.BUCKET));
    }

    void load(ValueInput input) {
        diesel = loadReserve(input, "DieselTicks", "DieselRemainder", DIESEL_TICKS, LIQUID_FUEL_MULTIPLIER);
        coal = Math.clamp(input.getIntOr("CoalTicks", 0), 0, STEAM_COAL_TICKS);
        water = loadReserve(input, "WaterTicks", "WaterRemainder", STEAM_WATER_TICKS, LIQUID_FUEL_MULTIPLIER);
        batteryEnergy = loadReserve(input, "BatteryTicks", "BatteryRemainder", batteryCapacity, BATTERY_FE_PER_TICK);
    }

    void save(ValueOutput output) {
        saveReserve(output, "DieselTicks", "DieselRemainder", diesel, LIQUID_FUEL_MULTIPLIER);
        if (coal > 0) output.putInt("CoalTicks", coal);
        saveReserve(output, "WaterTicks", "WaterRemainder", water, LIQUID_FUEL_MULTIPLIER);
        saveReserve(output, "BatteryTicks", "BatteryRemainder", batteryEnergy, BATTERY_FE_PER_TICK);
    }

    // Keep the saved units so older worlds retain the same fraction of a tank or battery.
    private static int loadReserve(ValueInput input, String reserveKey, String remainderKey, int capacity, int unit) {
        int reserve = Math.clamp(input.getIntOr(reserveKey, 0), 0, capacity / unit);
        int remainder = Math.clamp(input.getIntOr(remainderKey, 0), 0, unit - 1);
        return Math.min(reserve * unit + remainder, capacity);
    }

    private static void saveReserve(ValueOutput output, String reserveKey, String remainderKey, int reserve, int unit) {
        if (reserve >= unit) output.putInt(reserveKey, reserve / unit);
        int remainder = reserve % unit;
        if (remainder != 0) output.putInt(remainderKey, remainder);
    }
}
