package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

final class Timetable extends Item {
    static final int MAX_NAME_LENGTH = 48;
    private static final List<String> SERVICE_NAMES = List.of("Cedar", "Granite", "Maple", "Oak", "Pine", "River", "Summit", "Valley");

    record Route(Identifier dimension, List<UUID> stops, boolean loop, String name) {
        Route {
            stops = List.copyOf(stops);
            name = cleanName(name);
        }

        Route(Identifier dimension, List<UUID> stops) { this(dimension, stops, true, ""); }

        static final Codec<Route> CODEC = RecordCodecBuilder.create(i -> i.group(
            Identifier.CODEC.fieldOf("dimension").forGetter(Route::dimension),
            UUIDUtil.CODEC.listOf().fieldOf("stops").forGetter(Route::stops),
            Codec.BOOL.optionalFieldOf("loop", true).forGetter(Route::loop),
            Codec.STRING.optionalFieldOf("name", "").forGetter(Route::name)
        ).apply(i, Route::new));

        Route named() {
            if (!name.isEmpty()) return this;
            var random = ThreadLocalRandom.current();
            return new Route(dimension, stops, loop,
                SERVICE_NAMES.get(random.nextInt(SERVICE_NAMES.size())) + " Service " + random.nextInt(100, 1000));
        }

        boolean belongsTo(ServerLevel level) { return dimension.equals(level.dimension().identifier()); }

        boolean closed() { return stops.size() > 1 && stops.getFirst().equals(stops.getLast()); }

        Route withReturn() {
            if (stops.isEmpty() || closed()) return this;
            var closed = new ArrayList<>(stops);
            closed.add(stops.getFirst());
            return new Route(dimension, closed, loop, name);
        }

        Route from(int start) {
            var route = withReturn();
            if (start <= 0 || start >= route.stops.size() - 1) return route;
            var ordered = new ArrayList<>(route.stops.subList(start, route.stops.size() - 1));
            ordered.addAll(route.stops.subList(0, start + 1));
            return new Route(dimension, ordered, loop, name);
        }
    }

    record Ticket(Identifier dimension, UUID station, String name) {
        static final Codec<Ticket> CODEC = RecordCodecBuilder.create(i -> i.group(
            Identifier.CODEC.fieldOf("dimension").forGetter(Ticket::dimension),
            UUIDUtil.CODEC.fieldOf("station").forGetter(Ticket::station),
            Codec.STRING.fieldOf("name").forGetter(Ticket::name)
        ).apply(i, Ticket::new));
    }

    Timetable(Properties properties) { super(properties); }

    static String cleanName(String name) {
        var text = net.minecraft.util.StringUtil.filterText(name).strip();
        return net.minecraft.util.StringUtil.truncateStringIfNecessary(text, MAX_NAME_LENGTH, false).strip();
    }

    static Route ensureNamed(ServerLevel level, ItemStack stack) {
        var original = stack.get(Trainmod.TIMETABLE_ROUTE.get());
        if (original != null && !original.name().isEmpty()) return original;
        var named = (original == null ? new Route(level.dimension().identifier(), List.of()) : original).named();
        stack.set(Trainmod.TIMETABLE_ROUTE.get(), named);
        return named;
    }

    @Override
    public void inventoryTick(ItemStack stack, ServerLevel level, Entity owner, @Nullable EquipmentSlot slot) {
        ensureNamed(level, stack);
    }

    @Override
    public void onCraftedBy(ItemStack stack, Player player) {
        if (player.level() instanceof ServerLevel server) ensureNamed(server, stack);
    }

    @Override
    public void onCraftedPostProcess(ItemStack stack, Level level) {
        if (level instanceof ServerLevel server) ensureNamed(server, stack);
    }

    @Override
    public Component getName(ItemStack stack) {
        var route = stack.get(Trainmod.TIMETABLE_ROUTE.get());
        return route == null || route.name().isEmpty() ? super.getName(stack)
            : Component.translatable("item.trainmod.named_timetable", route.name());
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer server) RailwayConsole.timetable(server, hand);
        return InteractionResult.SUCCESS;
    }

    static ItemStack ticket(ServerLevel level, StationDestinations.Stop station) {
        var ticket = new ItemStack(Trainmod.PASSENGER_TICKET.get());
        ticket.set(Trainmod.DESTINATION_TICKET.get(), new Ticket(level.dimension().identifier(), station.id(), station.name()));
        ticket.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, Component.literal("Ticket to " + station.name()));
        return ticket;
    }
}
