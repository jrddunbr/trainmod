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

    private int diesel;
    private int coal;
    private int water;
    private final int batteryCapacity;
    private final int batteryDraw;
    private int batteryEnergy;

    VehicleFuel() { this(BATTERY_TICKS * BATTERY_FE_PER_TICK, BATTERY_FE_PER_TICK); }

    VehicleFuel(int batteryCapacity, int batteryDraw) {
        this.batteryCapacity = batteryCapacity;
        this.batteryDraw = batteryDraw;
    }

    SteamTraction.Output steam(double throttle, SimpleContainer supplies) {
        return SteamTraction.TIMED.evaluate(new SteamTraction.Input(throttle),
            coal > 0 || supplies.getItem(0).is(Items.COAL),
            water > 0 || bucketSlot(supplies, 1, stack -> stack.is(Items.WATER_BUCKET)) >= 0);
    }

    void burnSteam(SimpleContainer supplies, SteamTraction.Output output) {
        if (output.coalTicks() > 0 && coal == 0) {
            supplies.removeItem(0, 1);
            coal = STEAM_COAL_TICKS;
        }
        if (output.waterTicks() > 0 && water == 0) {
            returnBucket(supplies, bucketSlot(supplies, 1, stack -> stack.is(Items.WATER_BUCKET)));
            water = STEAM_WATER_TICKS;
        }
        coal -= output.coalTicks();
        water -= output.waterTicks();
    }

    boolean hasDiesel(SimpleContainer supplies) {
        return diesel > 0 || bucketSlot(supplies, 0, stack -> stack.is(DIESEL)) >= 0;
    }

    void burnDiesel(SimpleContainer supplies) {
        if (diesel == 0) {
            returnBucket(supplies, bucketSlot(supplies, 0, stack -> stack.is(DIESEL)));
            diesel = DIESEL_TICKS;
        }
        diesel--;
    }

    int batteryRoom() { return batteryCapacity - batteryEnergy; }
    boolean canCharge() { return batteryRoom() > 0; }
    boolean hasCharge() { return batteryEnergy >= batteryDraw; }
    void drawCharge() { batteryEnergy -= batteryDraw; }
    void charge() { charge(BATTERY_FE_PER_TICK); }
    void charge(int energy) { batteryEnergy = Math.min(batteryEnergy + energy, batteryCapacity); }
    int chargePercent() { return percent(batteryEnergy, batteryCapacity); }

    int dieselPercent(SimpleContainer supplies) {
        int buckets = countBuckets(supplies, 0, stack -> stack.is(DIESEL));
        return percent(diesel + buckets * DIESEL_TICKS, SUPPLY_SLOTS * DIESEL_TICKS);
    }

    int waterPercent(@Nullable SimpleContainer tender) {
        int buckets = tender == null ? 0 : countBuckets(tender, 1, stack -> stack.is(Items.WATER_BUCKET));
        return percent(water + buckets * STEAM_WATER_TICKS, (SUPPLY_SLOTS - 1) * STEAM_WATER_TICKS);
    }

    int coalPercent(@Nullable SimpleContainer tender) {
        ItemStack stack = tender == null ? ItemStack.EMPTY : tender.getItem(0);
        int stock = stack.is(Items.COAL) ? stack.getCount() : 0;
        return percent(coal + stock * STEAM_COAL_TICKS, Items.COAL.getDefaultMaxStackSize() * STEAM_COAL_TICKS);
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
