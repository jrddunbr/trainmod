package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.Nullable;

final class TrainCargoSorter {
    private TrainCargoSorter() {}

    private enum Load {
        BALLAST, NETHER_BALLAST, TRACK, TIMBER, COBBLESTONE, DIRT, OTHER;

        static Load of(ItemStack stack) {
            if (TrainVehicle.ordinaryBallastSupply(stack.getItem())) return BALLAST;
            if (stack.is(Items.NETHERRACK) || stack.is(Trainmod.NETHER_BALLAST.get())) return NETHER_BALLAST;
            if (FreightLoad.railItem(stack) || stack.is(Trainmod.TIE_BUNDLE.get())) return TRACK;
            if (stack.is(ItemTags.LOGS)) return TIMBER;
            if (stack.is(Items.COBBLESTONE)) return COBBLESTONE;
            if (stack.is(Items.DIRT)) return DIRT;
            return OTHER;
        }

        int priority(TrainVehicle car) {
            return switch (car.kind) {
                case BALLAST_CAR -> suitableRegulator(car) ? (car.ballastWorking() ? -1 : 0) : 6;
                case FLATCAR, LONG_FLATCAR -> this == TRACK ? 1 : 2;
                case GONDOLA -> this == TRACK ? 2 : 1;
                case BOXCAR -> 3;
                default -> 4; // The bore's excavation buffers are overflow storage.
            };
        }

        boolean suitableRegulator(TrainVehicle car) {
            boolean nether = car.ballastMode() == TrainVehicle.BallastMode.NETHER;
            return nether ? this == NETHER_BALLAST : this == BALLAST;
        }
    }

    private record ItemKey(ItemStack template) {
        @Override
        public boolean equals(Object other) {
            return other instanceof ItemKey key && ItemStack.isSameItemSameComponents(template, key.template);
        }

        @Override
        public int hashCode() { return ItemStack.hashItemAndComponents(template); }
    }

    private record Stock(ItemStack stack, long count, Load load) {}

    private record Carload(List<Stock> stock, long slots, Load load) {}

    private record Bin(TrainVehicle car, SimpleContainer cargo, List<ItemStack> planned) {
        Bin(TrainVehicle car, SimpleContainer cargo) {
            this(car, cargo, new ArrayList<>(cargo.getContainerSize()));
        }

        int capacity() { return cargo.getContainerSize(); }

        long store(ItemStack stack, long remaining) {
            int limit = cargo.getMaxStackSize(stack);
            for (int slot = planned.size() - 1; slot >= 0 && remaining > 0; slot--) {
                ItemStack partial = planned.get(slot);
                if (partial.getCount() == limit || !ItemStack.isSameItemSameComponents(partial, stack)) continue;
                int count = (int) Math.min(remaining, limit - partial.getCount());
                partial.grow(count);
                remaining -= count;
            }
            while (remaining > 0 && planned.size() < cargo.getContainerSize()) {
                int count = (int) Math.min(remaining, limit);
                planned.add(stack.copyWithCount(count));
                remaining -= count;
            }
            return remaining;
        }

        boolean writeChanges() {
            boolean changed = false;
            for (int slot = 0; slot < cargo.getContainerSize(); slot++) {
                ItemStack next = slot < planned.size() ? planned.get(slot) : ItemStack.EMPTY;
                if (!ItemStack.matches(cargo.getItem(slot), next)) {
                    cargo.getItems().set(slot, next);
                    changed = true;
                }
            }
            return changed;
        }
    }

    static void sort(List<TrainVehicle> train) {
        if (train.size() < 2) return;
        var bins = new ArrayList<Bin>();
        for (var car : train) {
            if (car.kind == TrainVehicle.Kind.CATENARY_CAR || car.kind == TrainVehicle.Kind.BALLAST_CRUSHER) continue;
            if (car.cargo.getContainerSize() > 0) bins.add(new Bin(car, car.cargo));
            if (car.overflow.getContainerSize() > 0) bins.add(new Bin(car, car.overflow));
        }
        if (bins.size() < 2) return;

        var quantities = new LinkedHashMap<ItemKey, Long>();
        for (var bin : bins) {
            for (var stack : bin.cargo().getItems()) {
                if (!stack.isEmpty()) quantities.merge(new ItemKey(stack), (long) stack.getCount(), Long::sum);
            }
        }
        var stock = quantities.entrySet().stream().map(entry -> {
            var stack = entry.getKey().template();
            return new Stock(stack, entry.getValue(), Load.of(stack));
        }).sorted(Comparator.comparing(Stock::load)
            .thenComparing(item -> BuiltInRegistries.ITEM.getKey(item.stack().getItem()))
            .thenComparingInt(item -> ItemStack.hashItemAndComponents(item.stack()))).toList();
        var regulators = bins.stream().filter(bin -> bin.car().kind == TrainVehicle.Kind.BALLAST_CAR)
            .sorted(Comparator.comparing(bin -> !bin.car().ballastWorking())).toList();
        if (!plan(stock, bins, regulators, true)) {
            bins.forEach(bin -> bin.planned().clear());
            if (!plan(stock, bins, regulators, false)) {
                // Splitting ballast between regulators can cost a slot in a tightly packed train.
                if (regulators.size() < 2) return;
                bins.forEach(bin -> bin.planned().clear());
                if (!plan(stock, bins, List.of(), false)) return;
            }
        }
        var changed = new ArrayList<Bin>();
        for (var bin : bins) {
            if (bin.writeChanges()) changed.add(bin);
        }
        changed.forEach(bin -> bin.cargo().setChanged());
    }

    private static boolean plan(List<Stock> stock, List<Bin> bins, List<Bin> regulators, boolean separate) {
        var remaining = shareBallast(stock, regulators.stream().filter(bin -> Load.BALLAST.suitableRegulator(bin.car())).toList());
        if (separate) remaining = separateLoads(remaining, bins, regulators);
        var destinations = new EnumMap<Load, List<Bin>>(Load.class);
        for (var item : remaining) {
            var preferred = destinations.computeIfAbsent(item.load(), load -> bins.stream()
                .sorted(Comparator.comparingInt(bin -> load.priority(bin.car()))).toList());
            // Legacy oversized stacks can occupy less space than their split copies.
            if (store(item, preferred) != null) return false;
        }
        return true;
    }

    private static @Nullable Stock store(Stock stock, List<Bin> bins) {
        long count = stock.count();
        for (var bin : bins) {
            count = bin.store(stock.stack(), count);
            if (count == 0) return null;
        }
        return new Stock(stock.stack(), count, stock.load());
    }

    private static List<Stock> separateLoads(List<Stock> stock, List<Bin> bins, List<Bin> regulators) {
        var available = new ArrayList<>(bins.stream().filter(bin -> bin.car().kind.freight()).toList());
        if (available.isEmpty()) return stock;

        var groups = new LinkedHashMap<Item, List<Stock>>();
        for (var item : stock) {
            // Keep ballast accessible to the work cars before dedicating any freight space.
            var remainder = item.load() == Load.BALLAST || item.load() == Load.NETHER_BALLAST
                ? store(item, regulators.stream().filter(bin -> item.load().suitableRegulator(bin.car())).toList()) : item;
            if (remainder != null) groups.computeIfAbsent(item.stack().getItem(), ignored -> new ArrayList<>()).add(remainder);
        }
        var inventory = available.getFirst().cargo();
        var loads = groups.values().stream().map(group -> new Carload(group, group.stream().mapToLong(item ->
            Math.ceilDiv(item.count(), inventory.getMaxStackSize(item.stack()))).sum(), group.getFirst().load()))
            .sorted(Comparator.comparingLong(Carload::slots).reversed()).toList();

        var leftovers = new ArrayList<Stock>();
        for (var load : loads) {
            var reserved = carsForLoad(available, load);
            for (var item : load.stock()) {
                var leftover = store(item, reserved);
                if (leftover != null) leftovers.add(leftover);
            }
            available.removeAll(reserved);
        }
        return leftovers;
    }

    private static List<Bin> carsForLoad(List<Bin> available, Carload load) {
        var preferred = available.stream().sorted(Comparator.comparingInt(bin -> load.load().priority(bin.car()))).toList();
        var single = preferred.stream().filter(bin -> bin.capacity() >= load.slots())
            .min(Comparator.comparingInt(Bin::capacity));
        if (single.isPresent()) return List.of(single.get());

        int capacity = preferred.stream().mapToInt(Bin::capacity).sum();
        if (capacity <= load.slots()) return preferred;

        // Choose the fewest cars that hold this load, then leave the most space for the other loads.
        var choices = new HashMap<Integer, List<Bin>>();
        choices.put(0, List.of());
        for (var bin : preferred) {
            for (int slots = capacity - bin.capacity(); slots >= 0; slots--) {
                var previous = choices.get(slots);
                if (previous == null) continue;
                int nextSlots = slots + bin.capacity();
                var existing = choices.get(nextSlots);
                if (existing != null && existing.size() <= previous.size() + 1) continue;
                var next = new ArrayList<>(previous);
                next.add(bin);
                choices.put(nextSlots, next);
            }
        }
        List<Bin> best = preferred;
        for (int slots = (int) load.slots(); slots <= capacity; slots++) {
            var choice = choices.get(slots);
            if (choice != null && choice.size() < best.size()) best = choice;
        }
        return best;
    }

    private static List<Stock> shareBallast(List<Stock> stock, List<Bin> regulators) {
        if (regulators.size() < 2 || stock.isEmpty() || stock.getFirst().load() != Load.BALLAST) return stock;
        var ballast = stock.stream().takeWhile(item -> item.load() == Load.BALLAST).toList();
        var cargo = regulators.getFirst().cargo();
        int stackSize = cargo.getMaxStackSize(ballast.getFirst().stack());
        int slots = regulators.stream().mapToInt(bin -> bin.cargo().getContainerSize()).sum();
        // Small remainders from different items would otherwise each take up a whole slot.
        boolean fullStacks = ballast.stream().allMatch(item -> cargo.getMaxStackSize(item.stack()) == stackSize)
            && ballast.stream().mapToLong(item -> item.count() / stackSize).sum() >= slots;
        long total = fullStacks ? (long) slots * stackSize : ballast.stream().mapToLong(Stock::count).sum();
        long[] shares = new long[regulators.size()];
        for (int i = 0; i < shares.length; i++) {
            shares[i] = total / shares.length + (i < total % shares.length ? 1 : 0);
        }
        var leftovers = new ArrayList<Stock>();
        for (var item : ballast) {
            long available = fullStacks ? item.count() / stackSize * stackSize : item.count();
            long stored = 0;
            for (int i = 0; i < shares.length && stored < available; i++) {
                long offered = Math.min(shares[i], available - stored);
                long added = offered - regulators.get(i).store(item.stack(), offered);
                shares[i] -= added;
                stored += added;
            }
            if (stored < item.count()) leftovers.add(new Stock(item.stack(), item.count() - stored, item.load()));
        }
        leftovers.addAll(stock.subList(ballast.size(), stock.size()));
        return leftovers;
    }
}
