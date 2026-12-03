package org.ja4.trainmod;

import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Item;

record CargoSummary(List<CargoSummary.Entry> items) {
    private static final int MAX_TYPES = 3;
    static final CargoSummary EMPTY = new CargoSummary(List.of());
    static final StreamCodec<RegistryFriendlyByteBuf, CargoSummary> STREAM_CODEC =
        Entry.STREAM_CODEC.apply(ByteBufCodecs.list(MAX_TYPES)).map(CargoSummary::new, CargoSummary::items);

    record Entry(Item item, long count) {
        private static final StreamCodec<RegistryFriendlyByteBuf, Entry> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.registry(Registries.ITEM), Entry::item, ByteBufCodecs.VAR_LONG, Entry::count, Entry::new);
    }

    CargoSummary { items = List.copyOf(items); }

    static CargoSummary from(SimpleContainer... inventories) {
        var counts = new LinkedHashMap<Item, Long>();
        for (var inventory : inventories) {
            for (var stack : inventory.getItems()) {
                if (stack.isEmpty()) continue;
                counts.merge(stack.getItem(), (long) stack.getCount(), Long::sum);
                if (counts.size() > MAX_TYPES) return EMPTY;
            }
        }
        return counts.isEmpty() ? EMPTY : new CargoSummary(counts.entrySet().stream()
            .map(entry -> new Entry(entry.getKey(), entry.getValue())).toList());
    }
}
