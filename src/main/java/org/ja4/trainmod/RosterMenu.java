package org.ja4.trainmod;

import io.netty.buffer.ByteBuf;
import java.util.List;
import java.util.Optional;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.jspecify.annotations.Nullable;

final class RosterMenu extends AbstractContainerMenu {
    static final int ROWS = 7;
    private final @Nullable TrainVehicle car;

    enum View {
        BY_TYPE, BY_RAILROAD, DIRECTORY, EDIT_CAR;

        static final StreamCodec<ByteBuf, View> CODEC = ByteBufCodecs.idMapper(index -> values()[index], View::ordinal);
    }

    enum Change {
        SAVE_RAILROAD, REMOVE_RAILROAD, ASSIGN_CAR;

        static final StreamCodec<ByteBuf, Change> CODEC = ByteBufCodecs.idMapper(index -> values()[index], Change::ordinal);
    }

    record Query(int menuId, View view, int page) implements CustomPacketPayload {
        static final Type<Query> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "roster_query"));
        static final StreamCodec<ByteBuf, Query> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Query::menuId, View.CODEC, Query::view, ByteBufCodecs.VAR_INT, Query::page, Query::new);

        @Override
        public Type<Query> type() { return TYPE; }
    }

    record Update(int menuId, Change change, String previousMark, String mark, String value) implements CustomPacketPayload {
        static final Type<Update> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "roster_update"));
        private static final StreamCodec<ByteBuf, String> MARK = ByteBufCodecs.stringUtf8(RailroadSettings.MAX_MARK_LENGTH);
        static final StreamCodec<ByteBuf, Update> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Update::menuId, Change.CODEC, Update::change,
            MARK, Update::previousMark, MARK, Update::mark,
            ByteBufCodecs.stringUtf8(RailroadSettings.MAX_NAME_LENGTH), Update::value, Update::new);

        @Override
        public Type<Update> type() { return TYPE; }
    }

    record Target(RosterData.Car car, Optional<RosterData.Railroad> railroad) {
        static final StreamCodec<ByteBuf, Target> CODEC = StreamCodec.composite(
            RosterData.Car.STREAM_CODEC, Target::car, ByteBufCodecs.optional(RosterData.Railroad.STREAM_CODEC), Target::railroad, Target::new);
    }

    record Page(int menuId, View view, int page, int total, List<RosterData.Car> cars, List<RosterData.Railroad> railroads,
                Optional<Target> target, String message) implements CustomPacketPayload {
        static final Type<Page> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "roster_page"));
        static final StreamCodec<ByteBuf, Page> CODEC = StreamCodec.composite(
            ByteBufCodecs.VAR_INT, Page::menuId, View.CODEC, Page::view,
            ByteBufCodecs.VAR_INT, Page::page, ByteBufCodecs.VAR_INT, Page::total,
            RosterData.Car.STREAM_CODEC.apply(ByteBufCodecs.list(ROWS)), Page::cars,
            RosterData.Railroad.STREAM_CODEC.apply(ByteBufCodecs.list(ROWS)), Page::railroads,
            ByteBufCodecs.optional(Target.CODEC), Page::target, ByteBufCodecs.stringUtf8(32), Page::message, Page::new);

        @Override
        public Type<Page> type() { return TYPE; }
    }

    RosterMenu(int id, Inventory inventory) {
        this(id, (TrainVehicle) null);
    }

    private RosterMenu(int id, @Nullable TrainVehicle car) {
        super(Trainmod.ROSTER_MENU.get(), id);
        this.car = car;
    }

    static void open(ServerPlayer player, @Nullable TrainVehicle car) {
        if (player.isSpectator()) return;
        player.openMenu(new SimpleMenuProvider((id, inventory, viewer) -> new RosterMenu(id, car),
            Component.translatable(car == null ? "menu.trainmod.roster" : "menu.trainmod.roster.edit_car")));
    }

    @Override
    public boolean stillValid(Player player) {
        return !player.isSpectator() && RosterItem.heldBy(player)
            && (car == null || car.isAlive() && car.level() == player.level() && player.isWithinEntityInteractionRange(car, 0.5));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) { return ItemStack.EMPTY; }

    static boolean validCarNumber(String number) {
        return RailroadSettings.validNumberDigits(number.length()) && number.chars().allMatch(digit -> digit >= '0' && digit <= '9');
    }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Page.TYPE, Page.CODEC)
            .playToServer(Query.TYPE, Query.CODEC, (query, context) -> {
                if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof RosterMenu menu
                    && menu.containerId == query.menuId && menu.stillValid(player)) {
                    menu.sendPage(player, query.view, query.page, "");
                }
            })
            .playToServer(Update.TYPE, Update.CODEC, (update, context) -> {
                if (context.player() instanceof ServerPlayer player && player.containerMenu instanceof RosterMenu menu
                    && menu.containerId == update.menuId && menu.stillValid(player)) {
                    menu.update(player, update);
                }
            });
    }

    private void update(ServerPlayer player, Update update) {
        var data = RosterData.get(player.level().getServer());
        if (car != null) {
            if (update.change != Change.ASSIGN_CAR) return;
            String name = data.railroadName(update.mark);
            if (name == null || !validCarNumber(update.value)) {
                sendPage(player, View.EDIT_CAR, 0, name == null ? "missing_railroad" : "invalid_number");
                return;
            }
            car.setRailcarIdentity(new RailcarIdentity(name, update.mark, update.value));
            player.closeContainer();
            return;
        }
        switch (update.change) {
            case SAVE_RAILROAD -> sendPage(player, View.DIRECTORY, 0,
                data.saveRailroad(update.previousMark, update.mark, update.value) ? "railroad_saved" : "railroad_conflict");
            case REMOVE_RAILROAD -> sendPage(player, View.DIRECTORY, 0,
                switch (data.removeRailroad(update.mark)) {
                    case REMOVED -> "railroad_removed";
                    case IN_USE -> "railroad_in_use";
                    case MISSING -> "missing_railroad";
                });
            case ASSIGN_CAR -> { }
        }
    }

    private void sendPage(ServerPlayer player, View requested, int page, String message) {
        var data = RosterData.get(player.level().getServer());
        View view = car != null ? View.EDIT_CAR : requested == View.EDIT_CAR ? View.BY_TYPE : requested;
        List<RosterData.Car> cars = List.of();
        List<RosterData.Railroad> railroads = List.of();
        Optional<Target> target = Optional.empty();
        int total;
        if (view == View.EDIT_CAR || view == View.DIRECTORY) {
            var entries = data.railroads();
            total = entries.size();
            page = pageNumber(page, total);
            railroads = entries.subList(page * ROWS, Math.min(total, page * ROWS + ROWS));
            if (car != null) {
                target = car.railcarIdentity().map(identity -> {
                    String mark = identity.reportingMark();
                    var railroad = Optional.ofNullable(data.railroadName(mark)).map(name -> new RosterData.Railroad(mark, name));
                    return new Target(new RosterData.Car(car.rosterKind(), identity), railroad);
                });
            }
        } else {
            var entries = data.cars(view == View.BY_RAILROAD);
            total = entries.size();
            page = pageNumber(page, total);
            cars = entries.subList(page * ROWS, Math.min(total, page * ROWS + ROWS));
        }
        PacketDistributor.sendToPlayer(player, new Page(containerId, view, page, total, cars, railroads, target, message));
    }

    private static int pageNumber(int page, int total) {
        return Math.clamp(page, 0, Math.max(total - 1, 0) / ROWS);
    }
}
