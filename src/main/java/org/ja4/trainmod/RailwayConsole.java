package org.ja4.trainmod;

import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

final class RailwayConsole {
    record Choice(String label, int action) {}
    record StopRow(String label, int up, int down, int delete) {}
    record Editor(List<StopRow> stops, List<Choice> stations, int save, String routePage, String stationPage,
                  int routeBack, int routeNext, int stationBack, int stationNext, boolean loop, int toggleLoop) {
        Editor offset(int sequence) {
            return new Editor(stops.stream().map(row -> new StopRow(row.label, add(row.up, sequence),
                add(row.down, sequence), add(row.delete, sequence))).toList(),
                stations.stream().map(station -> new Choice(station.label, add(station.action, sequence))).toList(),
                add(save, sequence), routePage, stationPage, add(routeBack, sequence), add(routeNext, sequence),
                add(stationBack, sequence), add(stationNext, sequence), loop, add(toggleLoop, sequence));
        }
        private static int add(int action, int sequence) { return action < 0 ? -1 : action + sequence; }
    }
    record Node(String label, int color, int action, int anchor, boolean signal, String interlocking, int x, int z, boolean local) {
        Node withAction(int next) { return new Node(label, color, next, anchor, signal, interlocking, x, z, local); }
    }
    record Page(String title, String note, String field, List<Choice> choices, List<Node> nodes,
                List<TrafficDiagram.Edge> edges, boolean refresh, Editor editor) {}
    record View(String token, String data) implements CustomPacketPayload {
        static final Type<View> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "railway_view"));
        @Override public Type<View> type() { return TYPE; }
    }
    record Click(String token, int action, String text) implements CustomPacketPayload {
        static final Type<Click> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "railway_click"));
        @Override public Type<Click> type() { return TYPE; }
    }

    private static final Gson JSON = new Gson();
    private static final java.util.Map<UUID, Session> SESSIONS = new java.util.HashMap<>();

    private static final class Session {
        final String token = UUID.randomUUID().toString();
        final BooleanSupplier valid;
        final Supplier<Builder> page;
        List<Consumer<String>> actions = List.of();
        long nextRefresh;
        int sequence;

        Session(BooleanSupplier valid, Supplier<Builder> page) {
            this.valid = valid;
            this.page = page;
        }
    }

    private static final class Builder {
        final String title;
        String note = "";
        String field;
        boolean refresh;
        Editor editor;
        final List<Choice> choices = new ArrayList<>();
        final List<Node> nodes = new ArrayList<>();
        List<TrafficDiagram.Edge> edges = List.of();
        final List<Consumer<String>> actions = new ArrayList<>();

        Builder(String title) { this.title = title; }

        int action(Consumer<String> action) {
            actions.add(action);
            return actions.size() - 1;
        }

        void choice(String label, Consumer<String> action) { choices.add(new Choice(label, action(action))); }
    }

    private RailwayConsole() {}

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(View.TYPE, StreamCodec.composite(ByteBufCodecs.stringUtf8(36), View::token,
            ByteBufCodecs.stringUtf8(250000), View::data, View::new))
            .playToServer(Click.TYPE, StreamCodec.composite(ByteBufCodecs.stringUtf8(36), Click::token,
                ByteBufCodecs.VAR_INT, Click::action, ByteBufCodecs.stringUtf8(64), Click::text, Click::new),
                (packet, context) -> {
                    if (context.player() instanceof ServerPlayer player) click(player, packet);
                });
    }

    static void loggedOut(net.neoforged.neoforge.event.entity.player.PlayerEvent.PlayerLoggedOutEvent event) {
        SESSIONS.remove(event.getEntity().getUUID());
    }

    static Page decode(View view) { return JSON.fromJson(view.data, Page.class); }

    private static void click(ServerPlayer player, Click click) {
        Session session = SESSIONS.get(player.getUUID());
        if (session == null || !session.token.equals(click.token) || !session.valid.getAsBoolean()) return;
        if (click.action == -2) {
            SESSIONS.remove(player.getUUID(), session);
            return;
        }
        int action = click.action - session.sequence;
        if (click.action >= 0 && action >= 0 && action < session.actions.size()) {
            session.actions.get(action).accept(click.text);
            if (SESSIONS.get(player.getUUID()) == session && session.valid.getAsBoolean()) send(player, session);
        } else if (click.action == -1 && player.level().getGameTime() >= session.nextRefresh) send(player, session);
    }

    private static void open(ServerPlayer player, BooleanSupplier valid, Supplier<Builder> page) {
        if (player.connection == null || !valid.getAsBoolean()) return;
        var session = new Session(valid, page);
        SESSIONS.put(player.getUUID(), session);
        send(player, session);
    }

    private static void send(ServerPlayer player, Session session) {
        var builder = session.page.get();
        session.sequence += session.actions.size() + 1;
        session.actions = List.copyOf(builder.actions);
        session.nextRefresh = player.level().getGameTime() + 20;
        var choices = builder.choices.stream().map(choice -> new Choice(choice.label, session.sequence + choice.action)).toList();
        var nodes = builder.nodes.stream().map(node -> node.withAction(node.action >= 0 ? session.sequence + node.action : -1)).toList();
        var page = new Page(builder.title, builder.note, builder.field, choices, nodes, builder.edges, builder.refresh,
            builder.editor == null ? null : builder.editor.offset(session.sequence));
        PacketDistributor.sendToPlayer(player, new View(session.token, JSON.toJson(page)));
    }

    private static boolean near(ServerPlayer player, BlockPos pos) {
        return player.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos)) <= 64 && player.level().mayInteract(player, pos);
    }

    private static final int TIMETABLE_ROWS = 6;

    static void timetable(ServerPlayer player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        var original = stack.get(Trainmod.TIMETABLE_ROUTE.get());
        var draft = new TimetableDraft(original == null || original.loop());
        var stops = draft.stops;
        if (original != null && original.belongsTo(player.level())) stops.addAll(original.withReturn().stops());
        var level = player.level();
        var routePage = new Pager();
        var stationPage = new Pager();
        open(player, () -> player.level() == level && player.getItemInHand(hand) == stack, () -> {
            var page = new Builder("Timetable");
            var stations = StationDestinations.get(level);
            var available = stations.all();
            var route = new Timetable.Route(level.dimension().identifier(), List.copyOf(stops), draft.loop);
            page.note = route.closed() ? "Stops run from top to bottom." : "Add the starting station again as the final stop.";
            int save = !(route.closed() || stops.isEmpty()) ? -1 : page.action(ignored -> {
                if (stops.isEmpty()) stack.remove(Trainmod.TIMETABLE_ROUTE.get());
                else stack.set(Trainmod.TIMETABLE_ROUTE.get(), route);
                player.sendOverlayMessage(Component.literal("Timetable saved"));
            });
            routePage.clamp(stops.size());
            stationPage.clamp(available.size());
            List<StopRow> rows = new ArrayList<>();
            for (int i = routePage.start(); i < routePage.end(stops.size()); i++) {
                int index = i;
                var station = stations.byId(stops.get(i));
                rows.add(new StopRow((i + 1) + ". " + (station == null ? "Missing station" : station.name()),
                    i == 0 ? -1 : page.action(ignored -> routePage.move(stops, index, -1)),
                    i == stops.size() - 1 ? -1 : page.action(ignored -> routePage.move(stops, index, 1)),
                    page.action(ignored -> stops.remove(index))));
            }
            List<Choice> additions = new ArrayList<>();
            for (var station : available.subList(stationPage.start(), stationPage.end(available.size()))) {
                additions.add(new Choice("+ " + station.name(), page.action(ignored -> {
                    stops.add(station.id());
                    routePage.index = (stops.size() - 1) / TIMETABLE_ROWS;
                })));
            }
            page.editor = new Editor(rows, additions, save, routePage.label(stops.size()), stationPage.label(available.size()),
                routePage.back(page), routePage.next(page, stops.size()), stationPage.back(page), stationPage.next(page, available.size()),
                draft.loop, page.action(ignored -> draft.loop = !draft.loop));
            return page;
        });
    }

    private static final class TimetableDraft {
        final List<UUID> stops = new ArrayList<>();
        boolean loop;

        TimetableDraft(boolean loop) { this.loop = loop; }
    }

    private static final class Pager {
        int index;
        int start() { return index * TIMETABLE_ROWS; }
        int end(int size) { return Math.min(size, start() + TIMETABLE_ROWS); }
        int last(int size) { return Math.max(0, (size - 1) / TIMETABLE_ROWS); }
        void clamp(int size) { index = Math.min(index, last(size)); }
        String label(int size) { return (index + 1) + " / " + (last(size) + 1); }
        int back(Builder page) { return index == 0 ? -1 : page.action(ignored -> index--); }
        int next(Builder page, int size) { return index >= last(size) ? -1 : page.action(ignored -> index++); }
        void move(List<UUID> stops, int from, int delta) {
            java.util.Collections.swap(stops, from, from + delta);
            index = (from + delta) / TIMETABLE_ROWS;
        }
    }

    static void ticket(ServerPlayer player, BlockPos pos, InteractionHand hand) {
        var level = player.level();
        open(player, () -> player.level() == level && near(player, pos) && level.getBlockState(pos).is(Trainmod.TICKET_BOOTH.get())
            && player.getItemInHand(hand).is(Items.PAPER), () -> {
                var page = new Builder("Ticket booth");
                page.note = "Choose a destination. One ride costs one paper.";
                for (var station : StationDestinations.get(level).all()) {
                    page.choice(station.name(), ignored -> TicketBooth.purchase(level, player, hand, station.id()));
                }
                return page;
            });
    }

    static void start(ServerPlayer player, TrainVehicle car, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        var saved = stack.get(Trainmod.TIMETABLE_ROUTE.get());
        var level = player.level();
        if (saved == null || saved.stops().isEmpty() || !saved.belongsTo(level)) {
            player.sendOverlayMessage(Component.literal("Set up a timetable for this dimension first"));
            return;
        }
        var route = saved.withReturn();
        var pager = new Pager();
        open(player, () -> player.level() == level && car.isAlive() && player.distanceToSqr(car) <= 64
            && player.getItemInHand(hand) == stack && !car.inAutomaticService(level), () -> {
                var page = new Builder("Motor coach timetable");
                page.note = "Choose the station where this run begins.";
                int size = route.stops().size() - 1;
                for (int i = pager.start(); i < pager.end(size); i++) {
                    int stopIndex = i;
                    var stop = StationDestinations.get(level).byId(route.stops().get(i));
                    if (stop != null) page.choice((i + 1) + ". " + stop.name(), ignored -> {
                        car.installService(route, stopIndex);
                        player.sendOverlayMessage(Component.literal("Timetable installed. Use the cab lever to start service."));
                    });
                }
                if (pager.index > 0) page.choices.add(new Choice("‹ Previous stops", pager.back(page)));
                if (pager.index < pager.last(size)) page.choices.add(new Choice("Next stops ›", pager.next(page, size)));
                return page;
            });
    }

    static void destination(ServerPlayer player, TrainVehicle car) {
        var level = player.level();
        open(player, () -> player.level() == level && player.distanceToSqr(car) <= 64
            && !car.trolleyAutomatic() && car.isAlive(), () -> {
                var page = new Builder("Cab destination");
                page.note = car.trafficLabel(level);
                page.choice("Clear destination", ignored -> car.setDestination(null));
                for (var station : StationDestinations.get(level).all()) {
                    page.choice(station.name(), ignored -> car.setDestination(station.id()));
                }
                return page;
            });
    }

    static void pairing(ServerPlayer player, BlockPos pos, InteractionHand hand) {
        var level = player.level();
        var ctc = TrafficControl.get(level);
        var block = level.getBlockState(pos).getBlock();
        var signal = block instanceof TrafficSignal;
        var bindings = signal ? TrafficSignal.bindings(level, pos) : List.<TrafficSignal.Binding>of();
        var connection = signal ? null : RailwayBlocks.Stand.connection(level, pos);
        BooleanSupplier valid = () -> player.level() == level && near(player, pos) && level.getBlockState(pos).is(block)
            && player.getItemInHand(hand).is(Trainmod.CTC_TERMINAL.get());
        open(player, valid, () -> {
            var page = new Builder("CTC Config Terminal");
            var device = ctc.device(pos);
            var linked = device == null ? null : ctc.savedTower(device.tower());
            page.note = linked != null ? "Paired with " + linked.name() + (linked.removed() ? " (board removed)" : "")
                : device != null ? "Tower missing" : "Unpaired";
            if (device != null) page.choice("Unpair", ignored -> ctc.unpair(pos));
            if (!signal) page.choice("Switch interlocking", ignored -> interlocking(player, pos));
            if (signal && bindings.isEmpty() || !signal && connection == null) {
                page.note = "No compatible track at this mounting position";
                return page;
            }
            for (var tower : ctc.towers()) page.choice(tower.name(), ignored -> {
                if (ctc.tower(tower.id()) == null) return;
                if (!signal) {
                    var fresh = RailwayBlocks.Stand.connection(level, pos);
                    if (fresh != null) pair(player, ctc, pos, tower, fresh.position(), 0, 0, 0);
                } else if (bindings.size() == 1) {
                    bind(player, pos, ctc, tower, bindings.getFirst());
                } else {
                    open(player, valid, () -> {
                        var tracks = new Builder(tower.name());
                        tracks.note = "Choose the rail this signal governs, in its direction of travel.";
                        for (int i = 0; i < bindings.size(); i++) {
                            var track = bindings.get(i);
                            tracks.choice("Track " + (i + 1) + "  |  " + track.description(),
                                text -> bind(player, pos, ctc, tower, track));
                        }
                        return tracks;
                    });
                }
            });
            return page;
        });
    }

    static void interlocking(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        var signs = InterlockingSigns.get(level);
        open(player, () -> player.level() == level && near(player, pos) && level.getBlockState(pos).is(Trainmod.STAND.get()), () -> {
            var page = new Builder("Switch interlocking");
            var nearby = signs.nearby(pos);
            var assigned = signs.membership(pos);
            page.note = nearby.isEmpty() ? "Place a named Interlocking Sign within " + InterlockingSigns.REACH + " blocks."
                : assigned == null ? "Nearest interlocking: " + nearby.getFirst().name() : "Part of " + assigned.name();
            for (var marker : nearby) {
                String check = marker.equals(assigned) ? "☑ " : "☐ ";
                page.choice(check + marker.name() + "  •  " + marker.pos().toShortString(),
                    ignored -> signs.toggle(pos, marker.id()));
            }
            return page;
        });
    }

    private static void bind(ServerPlayer player, BlockPos pos, TrafficControl ctc, TrafficControl.Tower tower,
                             TrafficSignal.Binding track) {
        if (TrafficSignal.bindings(player.level(), pos).contains(track))
            pair(player, ctc, pos, tower, track.rail(), track.route(), track.direction(), track.distance());
    }

    private static void pair(ServerPlayer player, TrafficControl ctc, BlockPos pos, TrafficControl.Tower tower,
                             BlockPos rail, int route, int direction, double distance) {
        if (ctc.tower(tower.id()) != null && ctc.pair(pos, tower, rail, route, direction, distance))
            player.sendOverlayMessage(Component.literal("Paired with " + tower.name()));
        else player.sendOverlayMessage(Component.literal("That control point is already assigned"));
    }

    static void board(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        var ctc = TrafficControl.get(level);
        open(player, () -> player.level() == level && near(player, pos) && level.getBlockState(pos).is(Trainmod.CTC_BOARD.get()),
            () -> {
                var tower = ctc.place(pos);
                var snapshot = ctc.snapshot(level, tower);
                var page = new Builder(tower.name());
                page.field = tower.name();
                page.note = tower.manual() ? "Manual dispatch" : "Automatic dispatch";
                page.refresh = true;
                page.edges = snapshot.edges();
                page.choice("Rename", value -> {
                    if (!ctc.rename(tower, value)) player.sendOverlayMessage(Component.literal("Choose a unique tower name of up to 48 characters"));
                });
                page.choice(tower.manual() ? "Switch to automatic" : "Switch to manual", ignored -> ctc.changeMode(tower));
                if (ctc.devices(tower.id()).isEmpty() && !ctc.removedTowers().isEmpty())
                    page.choice("Restore tower…", ignored -> restoreTower(player, pos));
                var signs = InterlockingSigns.get(level);
                for (int i = 0; i < snapshot.devices().size(); i++) {
                    var view = snapshot.devices().get(i);
                    var device = view.device();
                    int action = tower.manual() && !view.local() ? page.action(ignored -> {
                        var current = ctc.tower(tower.id());
                        if (current == null || !device.equals(ctc.device(device.pos()))) return;
                        if (device.signal()) ctc.manualSignal(level, current, device);
                        else ctc.manualPoint(level, current, device);
                    }) : -1;
                    String name = device.signal() ? view.aspect().name().replace('_', ' ')
                        : view.reversed() ? "Reverse" : "Normal";
                    if (!view.status().isEmpty()) name += " | " + view.status();
                    var membership = device.signal() || view.local() ? null : signs.membership(device.pos());
                    page.nodes.add(new Node(name + "  " + device.pos().toShortString(),
                        device.signal() ? view.aspect().color : 0xe2cd9e, action, snapshot.anchors().get(i),
                        device.signal(), membership == null ? "" : membership.name(), device.rail().getX(), device.rail().getZ(), view.local()));
                }
                return page;
            });
    }

    private static void restoreTower(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        var ctc = TrafficControl.get(level);
        open(player, () -> player.level() == level && near(player, pos) && level.getBlockState(pos).is(Trainmod.CTC_BOARD.get()), () -> {
            var page = new Builder("Restore CTC tower");
            page.note = "Choose the removed tower to use on this board.";
            page.choice("Back to CTC board", ignored -> board(player, pos));
            for (var tower : ctc.removedTowers()) page.choice(tower.name(), ignored -> {
                if (ctc.restoreTower(pos, tower.id())) board(player, pos);
                else player.sendOverlayMessage(Component.literal("Choose a board with no paired devices to restore a tower"));
            });
            return page;
        });
    }
}
