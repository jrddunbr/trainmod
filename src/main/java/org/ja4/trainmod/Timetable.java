package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

final class Timetable extends Item {
    record Route(Identifier dimension, List<UUID> stops, boolean loop) {
        Route(Identifier dimension, List<UUID> stops) { this(dimension, stops, true); }
        static final Codec<Route> CODEC = RecordCodecBuilder.create(i -> i.group(
            Identifier.CODEC.fieldOf("dimension").forGetter(Route::dimension),
            UUIDUtil.CODEC.listOf().fieldOf("stops").forGetter(Route::stops),
            Codec.BOOL.optionalFieldOf("loop", true).forGetter(Route::loop)
        ).apply(i, Route::new));

        boolean belongsTo(ServerLevel level) { return dimension.equals(level.dimension().identifier()); }

        boolean closed() { return stops.size() > 1 && stops.getFirst().equals(stops.getLast()); }

        Route withReturn() {
            if (stops.isEmpty() || closed()) return this;
            var closed = new ArrayList<>(stops);
            closed.add(stops.getFirst());
            return new Route(dimension, List.copyOf(closed), loop);
        }

        Route from(int start) {
            var route = withReturn();
            if (start <= 0 || start >= route.stops.size() - 1) return route;
            var ordered = new ArrayList<>(route.stops.subList(start, route.stops.size() - 1));
            ordered.addAll(route.stops.subList(0, start + 1));
            return new Route(dimension, List.copyOf(ordered), loop);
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
