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
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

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
    record Node(String label, int color, int action, int anchor, boolean signal, String interlocking, int x, int z, boolean local,
                String name, UUID interlockingId, double travelX, double travelZ) {
        Node(String label, int color, int action, int anchor, boolean signal, String interlocking, int x, int z, boolean local) {
            this(label, color, action, anchor, signal, interlocking, x, z, local, "", null, 0, 0);
        }
        Node withAction(int next) {
            return new Node(label, color, next, anchor, signal, interlocking, x, z, local, name, interlockingId, travelX, travelZ);
        }
    }
    record FreightRow(String label, int depth, List<Choice> controls) {
        FreightRow offset(int sequence) {
            return new FreightRow(label, depth, controls.stream().map(choice -> offsetChoice(choice, sequence)).toList());
        }
    }
    record FreightEditor(List<FreightRow> rows, List<Choice> footer, Choice submit, Choice nearby) {
        FreightEditor offset(int sequence) {
            return new FreightEditor(rows.stream().map(row -> row.offset(sequence)).toList(),
                footer.stream().map(choice -> offsetChoice(choice, sequence)).toList(),
                offsetChoice(submit, sequence), offsetChoice(nearby, sequence));
        }
    }

    private static Choice offsetChoice(Choice choice, int sequence) {
        return choice == null ? null : new Choice(choice.label(), choice.action() + sequence);
    }

    record Survey(String milepost, String line, boolean editable) {}
    record Page(String title, String note, String field, List<Choice> choices, List<Node> nodes,
                List<TrafficDiagram.Edge> edges, boolean refresh, boolean board, Editor editor, Survey survey,
                boolean trackSaveOptions, FreightEditor freight) {}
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
    private record BoardActions(TrafficControl.Tower tower, boolean restore, boolean detectors,
                                List<TrafficControl.Device> controls) {}

    private static final class Session {
        final String token = UUID.randomUUID().toString();
        final BooleanSupplier valid;
        final Supplier<Builder> page;
        List<Consumer<String>> actions = List.of();
        long nextRefresh;
        int sequence;
        BoardActions boardActions;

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
        FreightEditor freight;
        Survey survey;
        boolean trackSaveOptions;
        BoardActions boardActions;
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
            ByteBufCodecs.stringUtf8(400000), View::data, View::new))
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
            if (SESSIONS.get(player.getUUID()) == session && session.valid.getAsBoolean()) send(player, session, false);
        } else if (click.action == -1 && player.level().getGameTime() >= session.nextRefresh) send(player, session, true);
    }

    private static void open(ServerPlayer player, BooleanSupplier valid, Supplier<Builder> page) {
        if (player.connection == null || !NetworkRegistry.hasChannel(player.connection, View.TYPE.id()) || !valid.getAsBoolean()) return;
        var session = new Session(valid, page);
        SESSIONS.put(player.getUUID(), session);
        send(player, session, false);
    }

    private static void send(ServerPlayer player, Session session, boolean polling) {
        var builder = session.page.get();
        // Occupancy and aspects refresh independently of the buttons. Keep their IDs while the controls are the same.
        if (!polling || builder.boardActions == null || !builder.boardActions.equals(session.boardActions))
            session.sequence += session.actions.size() + 1;
        session.boardActions = builder.boardActions;
        session.actions = List.copyOf(builder.actions);
        session.nextRefresh = player.level().getGameTime() + 20;
        var choices = builder.choices.stream().map(choice -> new Choice(choice.label, session.sequence + choice.action)).toList();
        var nodes = builder.nodes.stream().map(node -> node.withAction(node.action >= 0 ? session.sequence + node.action : -1)).toList();
        var page = new Page(builder.title, builder.note, builder.field, choices, nodes, builder.edges, builder.refresh, builder.boardActions != null,
            builder.editor == null ? null : builder.editor.offset(session.sequence), builder.survey, builder.trackSaveOptions,
            builder.freight == null ? null : builder.freight.offset(session.sequence));
        PacketDistributor.sendToPlayer(player, new View(session.token, JSON.toJson(page)));
    }

    private static boolean near(ServerPlayer player, BlockPos pos) {
        return player.distanceToSqr(net.minecraft.world.phys.Vec3.atCenterOf(pos)) <= 64 && player.level().mayInteract(player, pos);
    }

    private static boolean canSurvey(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        return !player.isSpectator() && near(player, pos) && level.isLoaded(pos)
            && !player.blockActionRestricted(level, pos, player.gameMode());
    }

    static void decapost(ServerPlayer player, Decapost.Marker marker) {
        var level = player.level();
        var pos = marker.getBlockPos();
        int maxLineLength = 24;
        String[] note = {"Milepost in decameters. Line name is optional."};
        open(player, () -> player.level() == level && canSurvey(player, pos) && level.getBlockEntity(pos) == marker, () -> {
            var page = new Builder(marker.name());
            page.survey = new Survey(Decapost.format(marker.meters()), marker.line(), true);
            page.note = note[0];
            page.choice("Set milepost", text -> {
                double meters = Decapost.parse(text);
                if (meters < 0) {
                    note[0] = "Enter a reading such as 0 or 3.4.";
                    return;
                }
                marker.configure(meters, marker.line());
                note[0] = "Saved " + marker.name() + ".";
            });
            page.choice("Set line", text -> {
                String line = text.strip();
                if (line.length() > maxLineLength) {
                    note[0] = "Use up to " + maxLineLength + " characters.";
                    return;
                }
                marker.configure(marker.meters(), line);
                note[0] = "Line name saved.";
            });
            return page;
        });
    }

    static void tapeMeasure(ServerPlayer player, InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        open(player, () -> player.getItemInHand(hand) == stack && stack.is(Trainmod.TAPE_MEASURE.get()), () -> {
            var page = new Builder("Tape Measure");
            var anchor = stack.get(Trainmod.TAPE_ANCHOR.get());
            if (anchor == null) page.note = "Use the tape measure on a decapost to pair it.";
            else {
                page.note = anchor.in(player.level()) ? anchor.name() : "Paired in " + anchor.dimension();
                page.survey = new Survey(Decapost.format(anchor.meters()), anchor.line(), false);
            }
            return page;
        });
    }

    static void pairTape(ServerPlayer player, InteractionHand hand, Decapost.Marker marker) {
        var level = player.level();
        var pos = marker.getBlockPos();
        var stack = player.getItemInHand(hand);
        open(player, () -> player.level() == level && canSurvey(player, pos) && level.getBlockEntity(pos) == marker
            && player.getItemInHand(hand) == stack && stack.is(Trainmod.TAPE_MEASURE.get()), () -> {
                var page = new Builder(marker.name());
                var previous = stack.get(Trainmod.TAPE_ANCHOR.get());
                var current = TapeMeasure.Anchor.from(level, marker);
                page.note = current.equals(previous) ? "Tape measure paired." : "";
                page.survey = new Survey(Decapost.format(marker.meters()), marker.line(), false);
                page.choice("Pair to this post", ignored -> stack.set(Trainmod.TAPE_ANCHOR.get(), TapeMeasure.Anchor.from(level, marker)));
                if (previous != null && previous.in(level) && !previous.pos().equals(pos)) {
                    double reading = previous.measure(pos);
                    if (reading <= Decapost.MAX_METERS) {
                        page.choice("Carry DP " + Decapost.format(reading) + " here", ignored -> {
                            marker.configure(reading, previous.line());
                            stack.set(Trainmod.TAPE_ANCHOR.get(), TapeMeasure.Anchor.from(level, marker));
                        });
                    }
                }
                if (marker.meters() != 0) {
                    page.choice("Start at zero here", ignored -> {
                        marker.configure(0, marker.line());
                        stack.set(Trainmod.TAPE_ANCHOR.get(), TapeMeasure.Anchor.from(level, marker));
                    });
                }
                return page;
            });
    }

    static void nameMeasuredEquipment(ServerPlayer player, InteractionHand hand, BlockPos clicked, TapeMeasure.Target target,
                                      TapeMeasure.Anchor anchor) {
        var level = player.level();
        var pos = target.pos();
        var stack = player.getItemInHand(hand);
        var original = level.getBlockEntity(pos);
        var block = level.getBlockState(pos).getBlock();
        String designation = target.designation(anchor, level.getBlockState(pos));
        String[] draft = {anchor.withLine(designation)};
        var detector = original instanceof DefectDetector.Sensors sensors ? sensors : null;
        String reading = Decapost.format(anchor.measure(pos));
        int milepost = detector == null ? 0 : DefectDetectorMenu.parseMilepost(reading);
        String[] note = {anchor.name()};
        open(player, () -> player.level() == level && canSurvey(player, clicked) && canSurvey(player, pos)
            && player.getItemInHand(hand) == stack && anchor.equals(stack.get(Trainmod.TAPE_ANCHOR.get()))
            && level.getBlockState(pos).is(block) && level.getBlockEntity(pos) == original
            && target.equals(TapeMeasure.Target.resolve(level, clicked)), () -> {
                var page = new Builder(target.equipment().label + " name");
                page.field = draft[0];
                page.note = note[0];
                page.survey = new Survey(reading, anchor.line(), false);
                page.trackSaveOptions = true;
                page.choice("Save", text -> saveMeasuredEquipment(level, pos, detector, milepost, designation, draft, note, text, 0));
                for (int track = 1; track <= 4; track++) {
                    int number = track;
                    page.choice("T" + number + " and Save",
                        text -> saveMeasuredEquipment(level, pos, detector, milepost, designation, draft, note, text, number));
                }
                return page;
            });
    }

    private static void saveMeasuredEquipment(net.minecraft.server.level.ServerLevel level, BlockPos pos,
                                              DefectDetector.@org.jspecify.annotations.Nullable Sensors detector, int milepost, String designation,
                                              String[] draft, String[] note, String text, int track) {
        draft[0] = text;
        String name = text.strip();
        String suffix = track == 0 ? TapeMeasure.trackSuffix(name) : "T" + track;
        if (track > 0) name = TapeMeasure.withTrackSuffix(name, suffix);
        String chosenDesignation = suffix.isEmpty() ? designation : designation + " " + suffix;
        if (name.length() > TrafficControl.MAX_EQUIPMENT_NAME) {
            note[0] = "Use up to " + TrafficControl.MAX_EQUIPMENT_NAME + " characters including the track suffix.";
        } else if (milepost < 0) {
            note[0] = "This reading exceeds the detector's milepost range.";
        } else if (TrafficControl.get(level).renameEquipment(level, pos, name, chosenDesignation)) {
            if (detector != null) {
                if (track > 0) detector.changeTrack(new DetectorAnnouncement.TrackName(DetectorAnnouncement.TrackKind.TRACK, track));
                detector.changeMilepost(milepost);
            }
            draft[0] = name;
            note[0] = name.isEmpty() ? "Custom name cleared." : "Saved " + name + ".";
        } else {
            note[0] = "That name is already in use for this equipment type on the tower.";
        }
    }

    private static final int TIMETABLE_ROWS = 6;

    static void timetable(ServerPlayer player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        var original = Timetable.ensureNamed(player.level(), stack);
        var draft = new TimetableDraft(original.name(), original.loop());
        var stops = draft.stops;
        if (original.belongsTo(player.level())) stops.addAll(original.withReturn().stops());
        var level = player.level();
        var routePage = new Pager();
        var stationPage = new Pager();
        open(player, () -> player.level() == level && player.getItemInHand(hand) == stack, () -> {
            var page = new Builder("Timetable");
            page.field = draft.name;
            var stations = StationDestinations.get(level);
            var available = stations.all();
            var route = new Timetable.Route(level.dimension().identifier(), stops, draft.loop, draft.name);
            page.note = route.closed() ? "Stops run from top to bottom." : "Add the starting station again as the final stop.";
            int save = !(route.closed() || stops.isEmpty()) ? -1 : page.action(text -> {
                var saved = new Timetable.Route(level.dimension().identifier(), route.stops(), route.loop(), text).named();
                draft.name = saved.name();
                stack.set(Trainmod.TIMETABLE_ROUTE.get(), saved);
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
            page.actions.replaceAll(action -> text -> {
                draft.name = Timetable.cleanName(text);
                action.accept(text);
            });
            return page;
        });
    }

    private static final class TimetableDraft {
        final List<UUID> stops = new ArrayList<>();
        String name;
        boolean loop;

        TimetableDraft(String name, boolean loop) {
            this.name = name;
            this.loop = loop;
        }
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

    private static final class FreightDraft {
        final List<FreightStepDraft> steps = new ArrayList<>();
        String name = "";
        boolean loop = true;
        FreightStepDraft picker;
        FreightStepDraft editingWait;
        boolean renaming;
        boolean nearby;
        String query = "";
        String error = "";

        FreightDraft(FreightSchedule.Route original) {
            if (original == null) return;
            name = original.name();
            loop = original.loop();
            original.steps().forEach(value -> steps.add(new FreightStepDraft(value)));
        }
    }

    private static final class FreightStepDraft {
        final List<FreightSchedule.Site> sites = new ArrayList<>();
        boolean loading;
        boolean rotating;
        boolean condition;
        boolean depart;
        int seconds = 15;

        FreightStepDraft(boolean loading) { this.loading = loading; }

        FreightStepDraft(FreightSchedule.Step value) {
            this(value.loading());
            rotating = value.roundRobin();
            condition = value.waitFor() != FreightSchedule.Wait.TIMED;
            depart = value.departOnTimeout();
            seconds = value.seconds();
            sites.addAll(value.sites());
        }

        FreightSchedule.Step saved() {
            var wait = !condition ? FreightSchedule.Wait.TIMED : loading ? FreightSchedule.Wait.FULL : FreightSchedule.Wait.EMPTY;
            return new FreightSchedule.Step(loading, rotating, wait, seconds, depart, sites);
        }
    }

    static void freightSchedule(ServerPlayer player, InteractionHand hand) {
        var level = player.level();
        var stack = player.getItemInHand(hand);
        var original = stack.get(Trainmod.FREIGHT_ROUTE.get());
        var draft = new FreightDraft(original != null && original.dimension().equals(level.dimension().identifier()) ? original : null);
        open(player, () -> player.level() == level && player.getItemInHand(hand) == stack,
            () -> freightPage(player, stack, draft));
    }

    private static Builder freightPage(ServerPlayer player, ItemStack stack, FreightDraft draft) {
        if (draft.picker != null) return freightPicker(player, draft);
        var page = new Builder("Freight Schedule");
        page.note = draft.error;
        if (draft.renaming) {
            page.field = draft.name;
            page.freight = new FreightEditor(List.of(), List.of(freightChoice(page, "Back", ignored -> draft.renaming = false)),
                freightChoice(page, "Apply name", name -> {
                    draft.name = Timetable.cleanName(name);
                    draft.renaming = false;
                }), null);
            return page;
        }
        if (draft.editingWait != null) return freightWait(page, draft);
        var level = player.level();
        var footer = new ArrayList<Choice>();
        footer.add(freightChoice(page, "Save", ignored -> {
            var route = new FreightSchedule.Route(level.dimension().identifier(), draft.name, draft.loop,
                draft.steps.stream().map(FreightStepDraft::saved).toList());
            if (!route.usable(level)) {
                draft.error = "Add a destination to each step. Passenger station signs require a timed wait.";
                return;
            }
            stack.set(Trainmod.FREIGHT_ROUTE.get(), route);
            draft.name = route.name();
            draft.error = "";
            player.sendOverlayMessage(Component.literal("Freight schedule saved"));
        }));
        footer.add(freightChoice(page, "+ Pickup", ignored -> addFreightStep(draft, true)));
        footer.add(freightChoice(page, "+ Dropoff", ignored -> addFreightStep(draft, false)));
        var rows = new ArrayList<FreightRow>();
        String name = draft.name.isBlank() || draft.name.equals(page.title) ? "Schedule settings" : draft.name;
        rows.add(new FreightRow(name, 0, List.of(
            freightChoice(page, "Rename", ignored -> draft.renaming = true),
            freightChoice(page, draft.loop ? "Loop" : "Run once", ignored -> draft.loop = !draft.loop))));
        var named = TrackLocationSections.index(level, StationDestinations.get(level).cabDestinations());
        for (int index = 0; index < draft.steps.size(); index++) {
            appendFreightStep(level, page, draft, rows, index, named);
        }
        page.freight = new FreightEditor(rows, footer, null, null);
        return page;
    }

    private static void appendFreightStep(net.minecraft.server.level.ServerLevel level, Builder page, FreightDraft draft,
                                          List<FreightRow> rows, int index, java.util.Map<RailRouting.Key, List<TrackLocationSections.Name>> named) {
        var step = draft.steps.get(index);
        var order = new ArrayList<Choice>();
        freightOrder(page, draft.steps, index, order);
        order.add(freightChoice(page, "Remove", ignored -> draft.steps.remove(index)));
        rows.add(new FreightRow((index + 1) + ". " + (step.loading ? "Pickup" : "Dropoff"), 0, order));
        rows.add(new FreightRow("Site selection", 1, List.of(
            freightChoice(page, step.rotating ? "Round-robin" : "Priority order", ignored -> step.rotating = !step.rotating))));
        rows.add(new FreightRow(step.condition && step.seconds == 0 ? "Wait · Unlimited"
            : (step.condition ? "Wait · " + step.seconds + " s timeout" : "Wait · " + step.seconds + " s per car"), 1, List.of(
            freightChoice(page, !step.condition ? "Timed" : step.loading ? "Until full" : "Until empty", ignored -> {
                step.condition = !step.condition;
                if (!step.condition && step.seconds == 0) step.seconds = 15;
            }), freightChoice(page, "Set time", ignored -> {
                draft.error = "";
                draft.editingWait = step;
            }))));
        if (step.condition && step.seconds > 0)
            rows.add(new FreightRow("On timeout", 1, List.of(
                freightChoice(page, step.depart ? "Depart" : "Hold", ignored -> step.depart = !step.depart))));
        var add = step.sites.size() >= FreightSchedule.MAX_SITES ? List.<Choice>of()
            : List.of(freightChoice(page, "+ Add site", ignored -> {
                draft.picker = step;
                draft.query = "";
                draft.nearby = false;
                draft.error = "";
            }));
        rows.add(new FreightRow(step.sites.isEmpty() ? "No destinations" : "Destinations", 1, add));
        for (int siteIndex = 0; siteIndex < step.sites.size(); siteIndex++) {
            int at = siteIndex;
            var site = step.sites.get(at);
            var controls = new ArrayList<Choice>();
            controls.add(freightChoice(page, site.redstone() ? "Needs redstone" : "Always eligible",
                ignored -> step.sites.set(at, new FreightSchedule.Site(site.pos(), site.sign(), !site.redstone()))));
            freightOrder(page, step.sites, at, controls);
            controls.add(freightChoice(page, "×", ignored -> step.sites.remove(at)));
            String name = site.sign().isEmpty() && level.isLoaded(site.pos())
                && level.getBlockEntity(site.pos()) instanceof CargoStation.Machine machine ? FreightLocations.label(level, machine, named) : site.name(level);
            rows.add(new FreightRow(name, 2, controls));
        }
    }

    private static <T> void freightOrder(Builder page, List<T> list, int index, List<Choice> controls) {
        if (index > 0) controls.add(freightChoice(page, "↑", ignored -> java.util.Collections.swap(list, index, index - 1)));
        if (index + 1 < list.size()) controls.add(freightChoice(page, "↓", ignored -> java.util.Collections.swap(list, index, index + 1)));
    }

    private static Builder freightWait(Builder page, FreightDraft draft) {
        var step = draft.editingWait;
        page.note = !draft.error.isEmpty() ? draft.error : step.condition ? "Timeout in seconds. Zero waits indefinitely."
            : "Seconds to wait at each car.";
        page.field = Integer.toString(step.seconds);
        page.freight = new FreightEditor(List.of(), List.of(freightChoice(page, "Back", ignored -> {
            draft.editingWait = null;
            draft.error = "";
        })), freightChoice(page, "Apply", input -> {
            try {
                int seconds = Integer.parseInt(input.trim());
                if (seconds >= (step.condition ? 0 : 1) && seconds <= FreightSchedule.MAX_WAIT_SECONDS) {
                    step.seconds = seconds;
                    draft.editingWait = null;
                    draft.error = "";
                    return;
                }
            } catch (NumberFormatException ignored) {
            }
            draft.error = "Enter a whole number from " + (step.condition ? 0 : 1) + " to " + FreightSchedule.MAX_WAIT_SECONDS + ".";
        }), null);
        return page;
    }

    private static Builder freightPicker(ServerPlayer player, FreightDraft draft) {
        var level = player.level();
        var step = draft.picker;
        var page = new Builder(step.loading ? "Choose a pickup site" : "Choose a dropoff site");
        page.field = draft.query;
        var sites = FreightLocations.find(player, step.loading, !step.condition, draft.nearby, draft.query, step.sites);
        page.note = !draft.error.isEmpty() ? draft.error : sites.isEmpty() ? "No matching locations."
            : sites.size() == FreightLocations.MAX_RESULTS ? "Showing the nearest matches. Search to narrow the list."
            : draft.nearby ? "Equipment within 5 blocks" : step.condition ? "Cargo equipment and named tracks" : "Cargo equipment and named stops";
        var rows = new ArrayList<FreightRow>();
        for (var location : sites) {
            var site = location.site();
            rows.add(new FreightRow(location.label(), 1, List.of(freightChoice(page, "Add", ignored -> {
                if (!FreightLocations.available(player, site, step.loading, !step.condition, draft.nearby)) {
                    draft.error = "That location is no longer available.";
                    return;
                }
                step.sites.add(site);
                draft.picker = null;
                draft.error = "";
            }))));
        }
        var back = freightChoice(page, "Back", ignored -> {
            draft.picker = null;
            draft.error = "";
        });
        page.freight = new FreightEditor(rows, List.of(back), freightChoice(page, "Search", input -> {
            draft.query = input.strip();
            draft.error = "";
        }), freightChoice(page, draft.nearby ? "Show all sites" : "Within 5 blocks", input -> {
            draft.query = input.strip();
            draft.nearby = !draft.nearby;
            draft.error = "";
        }));
        return page;
    }

    private static Choice freightChoice(Builder page, String label, Consumer<String> action) {
        return new Choice(label, page.action(action));
    }

    private static void addFreightStep(FreightDraft draft, boolean loading) {
        if (draft.steps.size() >= FreightSchedule.MAX_STEPS) return;
        draft.steps.add(new FreightStepDraft(loading));
        draft.error = "";
    }

    static void installFreight(ServerPlayer player, TrainVehicle car, InteractionHand hand) {
        var route = player.getItemInHand(hand).get(Trainmod.FREIGHT_ROUTE.get());
        if (route == null || !route.usable(player.level())) {
            player.sendOverlayMessage(Component.literal("Set up a freight schedule for this dimension first"));
            return;
        }
        if (!canChooseDestination(player, car) || Math.abs(car.trafficSpeed()) > 0.001) {
            player.sendOverlayMessage(Component.literal("Put the stopped locomotive in manual mode before installing a schedule"));
            return;
        }
        car.installService(route);
        roadService(player, car);
    }

    static void roadService(ServerPlayer player, TrainVehicle car) {
        var level = player.level();
        open(player, () -> player.level() == level && car.isAlive() && player.distanceToSqr(car) <= 64, () -> {
            var page = new Builder("Locomotive service");
            page.note = car.serviceName().isEmpty() ? "Install a timetable or freight schedule." : car.serviceName() + " · " + car.trolleyDriverStatus();
            page.refresh = true;
            if (!car.trolleyAutomatic() && !car.serviceName().isEmpty())
                page.choice("Start automatic service", ignored -> car.toggleTrolley(level, player));
            if (car.hasAssignedRoadCrew())
                page.choice("Switch to manual", ignored -> car.releaseServiceCrew(level, player));
            return page;
        });
    }

    static void ticket(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        open(player, () -> player.level() == level && near(player, pos) && level.getBlockState(pos).is(Trainmod.TICKET_BOOTH.get()), () -> {
                var page = new Builder("Ticket booth");
                page.note = "Choose a destination.";
                for (var station : StationDestinations.get(level).all()) {
                    page.choice(station.name(), ignored -> TicketBooth.issue(level, player, station.id()));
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
        var route = Timetable.ensureNamed(level, stack).withReturn();
        var pager = new Pager();
        open(player, () -> player.level() == level && car.isAlive() && player.distanceToSqr(car) <= 64
            && player.getItemInHand(hand) == stack && !car.inAutomaticService(level)
            && (!car.roadLocomotive() || Math.abs(car.trafficSpeed()) <= 0.001), () -> {
                var page = new Builder(car.roadLocomotive() ? "Locomotive timetable" : "Motor coach timetable");
                page.note = "Choose the station where this run begins.";
                int size = route.stops().size() - 1;
                for (int i = pager.start(); i < pager.end(size); i++) {
                    int stopIndex = i;
                    var stop = StationDestinations.get(level).byId(route.stops().get(i));
                    if (stop != null) page.choice((i + 1) + ". " + stop.name(), ignored -> {
                        car.installService(route, stopIndex);
                        if (car.roadLocomotive()) roadService(player, car);
                        else player.sendOverlayMessage(Component.literal("Timetable installed. Use the cab lever to start service."));
                    });
                }
                if (pager.index > 0) page.choices.add(new Choice("‹ Previous stops", pager.back(page)));
                if (pager.index < pager.last(size)) page.choices.add(new Choice("Next stops ›", pager.next(page, size)));
                return page;
            });
    }

    static void destination(ServerPlayer player, TrainVehicle car) {
        var level = player.level();
        open(player, () -> canChooseDestination(player, car), () -> {
                var page = new Builder("Cab destination");
                page.note = car.trafficLabel(level);
                page.choice("Track coordinates…", ignored -> trackDestination(player, car));
                page.choice("Clear destination", ignored -> car.setDestination(null));
                var destinations = StationDestinations.get(level);
                for (var stop : destinations.cabDestinations()) {
                    var label = stop.trackLocation()
                        ? Component.translatable("menu.trainmod.named_track_destination", stop.name()).getString() : stop.name();
                    page.choice(label, ignored -> {
                        if (destinations.cabById(stop.id()) != null) car.setDestination(stop.id());
                    });
                }
                return page;
            });
    }

    private static boolean canChooseDestination(ServerPlayer player, TrainVehicle car) {
        return player.level() == car.level() && car.isAlive() && player.distanceToSqr(car) <= 64
            && !car.inAutomaticService(player.level());
    }

    private static void trackDestination(ServerPlayer player, TrainVehicle car) {
        var level = player.level();
        open(player, () -> canChooseDestination(player, car), new Supplier<Builder>() {
            private String coordinates = "";
            private String note = "Enter the rail block’s X, Y, and Z coordinates.";
            private BlockPos cell;
            private List<RailRouting.Goal> tracks = List.of();

            @Override
            public Builder get() {
                var page = new Builder("Track destination");
                page.field = coordinates;
                page.note = note;
                page.choice("Find track", value -> {
                    coordinates = value;
                    cell = parseCoordinates(value);
                    tracks = cell == null ? List.of() : RailRouting.TrackDestination.tracksAt(level, cell);
                    if (tracks.size() == 1) {
                        select(tracks.getFirst());
                    } else if (cell == null) {
                        note = "Enter three whole numbers for X, Y, and Z.";
                    } else if (tracks.isEmpty()) {
                        note = level.isLoaded(cell) ? "No usable rail at those coordinates." : "Those coordinates are outside loaded track.";
                    } else {
                        note = "Choose a route through " + cell.toShortString() + ".";
                    }
                });
                for (var track : tracks) {
                    var rail = RailRouting.physical(level, track.rail());
                    if (rail == null) continue;
                    var start = BlockPos.containing(rail.point(0.05));
                    var end = BlockPos.containing(rail.point(rail.path().length - 0.05));
                    page.choice("Route " + (rail.route() + 1) + "   " + start.toShortString() + "  ↔  " + end.toShortString(),
                        ignored -> select(track));
                }
                page.choice("Back to cab destinations", ignored -> destination(player, car));
                return page;
            }

            private void select(RailRouting.Goal track) {
                var target = new RailRouting.TrackDestination(cell, track.rail().route());
                var resolved = target.goal(level);
                if (resolved == null || !resolved.rail().equals(track.rail())) {
                    note = "Track changed. Search those coordinates again.";
                    tracks = List.of();
                    return;
                }
                car.setTrackDestination(target);
                destination(player, car);
            }
        });
    }

    static BlockPos parseCoordinates(String text) {
        var parts = text.strip().split("[,\\s]+");
        if (parts.length != 3) return null;
        try {
            return new BlockPos(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        } catch (NumberFormatException ignored) {
            return null;
        }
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
            var controller = device == null ? null : ctc.controller(device.tower());
            if (controller != null) {
                page.note = "Paired with " + controller.name() + (controller.removed() ? " (removed)"
                    : controller.available(level) ? "" : " (unavailable)");
            } else {
                page.note = linked != null ? "Paired with " + linked.name() + (linked.removed() ? " (board removed)" : "")
                    : device != null ? "Tower missing" : "Unpaired";
            }
            String name = ctc.equipmentName(pos);
            if (!name.isEmpty()) page.note = name + " · " + page.note;
            page.choice(signal ? "Name signal…" : "Name switch…", ignored -> equipmentName(player, pos, hand, valid, signal));
            if (device != null) page.choice("Unpair", ignored -> ctc.unpair(level, pos));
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
                } else {
                    chooseSignalTrack(player, pos, valid, tower.name(), bindings,
                        track -> pair(player, ctc, pos, tower, track.rail(), track.route(), track.direction(), track.distance()));
                }
            });
            if (signal) for (var target : ctc.controllers()) {
                page.choice(target.name(), ignored -> chooseSignalTrack(player, pos, valid, target.name(), bindings, track -> {
                    if (ctc.signalInterlocked(pos)) {
                        player.sendOverlayMessage(Component.literal("Release the active interlock before changing signal control"));
                    } else if (ctc.pairController(level, pos, target, track)) {
                        player.sendOverlayMessage(Component.literal("Paired with " + target.name()));
                    } else {
                        player.sendOverlayMessage(Component.literal("The controller or this control point is unavailable"));
                    }
                }));
            }
            return page;
        });
    }

    private static void chooseSignalTrack(ServerPlayer player, BlockPos pos, BooleanSupplier valid, String name,
                                          List<TrafficSignal.Binding> bindings, Consumer<TrafficSignal.Binding> pair) {
        Consumer<TrafficSignal.Binding> select = track -> {
            if (TrafficSignal.bindings(player.level(), pos).contains(track)) pair.accept(track);
        };
        if (bindings.size() == 1) {
            select.accept(bindings.getFirst());
            return;
        }
        open(player, valid, () -> {
            var page = new Builder(name);
            page.note = "Choose the rail this signal governs, in its direction of travel.";
            for (int i = 0; i < bindings.size(); i++) {
                var track = bindings.get(i);
                page.choice("Track " + (i + 1) + "  |  " + track.description(), text -> select.accept(track));
            }
            return page;
        });
    }

    private static void equipmentName(ServerPlayer player, BlockPos pos, InteractionHand hand, BooleanSupplier valid, boolean signal) {
        var level = player.level();
        var ctc = TrafficControl.get(level);
        String[] note = {"Leave blank to use the CTC number."};
        open(player, valid, () -> {
            var page = new Builder(signal ? "Signal name" : "Switch name");
            page.field = ctc.customEquipmentName(pos);
            page.note = note[0];
            page.choice("Save name", value -> {
                if (ctc.renameEquipment(level, pos, value)) {
                    pairing(player, pos, hand);
                } else {
                    note[0] = value.strip().length() > TrafficControl.MAX_EQUIPMENT_NAME ? "Use up to 48 characters."
                        : signal ? "Another signal on this tower uses that name." : "Another switch on this tower uses that name.";
                }
            });
            page.choice("Back to pairing", ignored -> pairing(player, pos, hand));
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

    private static void pair(ServerPlayer player, TrafficControl ctc, BlockPos pos, TrafficControl.Tower tower,
                             BlockPos rail, int route, int direction, double distance) {
        if (!ctc.equipmentNameAvailable(pos, tower.id(), direction != 0, ctc.customEquipmentName(pos))) {
            player.sendOverlayMessage(Component.literal("That name is already in use on " + tower.name()));
        } else if (ctc.pair(player.level(), pos, tower, rail, route, direction, distance))
            player.sendOverlayMessage(Component.literal("Paired with " + tower.name()));
        else player.sendOverlayMessage(Component.literal("That control point is already assigned"));
    }

    static void board(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        var ctc = TrafficControl.get(level);
        var survey = new TrafficBoardSurvey(level);
        open(player, () -> player.level() == level && near(player, pos) && level.getBlockState(pos).is(Trainmod.CTC_BOARD.get()),
            () -> {
                var tower = ctc.place(pos);
                var devices = ctc.devices(tower.id());
                var snapshot = ctc.snapshot(level, tower);
                var page = new Builder(tower.name());
                page.field = tower.name();
                page.note = tower.allStop() ? "All Stop" : tower.manual() ? "Manual dispatch" : "Automatic dispatch";
                if (tower.allStop()) page.choice("Resume dispatch", ignored -> ctc.allStop(tower, false));
                var detectorStatuses = ctc.detectorStatuses();
                if (!detectorStatuses.isEmpty()) {
                    long alarms = detectorStatuses.stream().filter(TrafficControl.DetectorStatus::alarm).count();
                    page.note += " · Detectors " + detectorStatuses.size() + (alarms > 0 ? " (" + alarms + " in alarm)" : "");
                }
                if (!snapshot.surveyed() && survey.refresh(devices, snapshot.missingChunks()))
                    page.note += " · " + TrafficBoardSurvey.STATUS;
                page.refresh = true;
                page.edges = snapshot.edges().stream().map(TrafficDiagram.Edge::forConsole).toList();
                page.choice("Rename", value -> {
                    if (!ctc.rename(tower, value)) player.sendOverlayMessage(Component.literal("Choose a unique tower name of up to 48 characters"));
                });
                page.choice(tower.manual() ? "Switch to automatic" : "Switch to manual", ignored -> ctc.changeMode(tower));
                boolean restore = devices.isEmpty() && !ctc.removedTowers().isEmpty();
                if (restore) page.choice("Restore tower…", ignored -> restoreTower(player, pos));
                if (!detectorStatuses.isEmpty()) page.choice("Defect detectors…", ignored -> detectors(player, pos));
                page.boardActions = new BoardActions(tower, restore, !detectorStatuses.isEmpty(), tower.manual()
                    ? snapshot.devices().stream().filter(view -> !view.local()).map(TrafficControl.DeviceView::device).toList()
                    : List.of());
                var signs = InterlockingSigns.get(level);
                int switches = devices.stream().filter(device -> !device.signal())
                    .mapToInt(TrafficControl.Device::number).max().orElse(0);
                for (int i = 0; i < snapshot.devices().size(); i++) {
                    var view = snapshot.devices().get(i);
                    var device = view.device();
                    int action = tower.manual() && !view.local() ? page.action(ignored -> {
                        var current = ctc.tower(tower.id());
                        if (current == null || !device.equals(ctc.device(device.pos()))) return;
                        if (device.signal()) ctc.manualSignal(level, current, device);
                        else ctc.manualPoint(level, current, device);
                    }) : -1;
                    String status = device.signal() ? view.aspect().name().replace('_', ' ')
                        : view.reversed() ? "Reverse" : "Normal";
                    if (!view.status().isEmpty()) status += " | " + view.status();
                    var membership = device.signal() ? null : signs.membership(device.pos());
                    String equipment = ctc.equipmentName(device.pos());
                    if (equipment.isEmpty()) equipment = TrafficControl.Device.assignedName(false, ++switches);
                    String name = membership == null ? equipment : membership.name() + " " + equipment;
                    var travel = snapshot.travel().get(i);
                    page.nodes.add(new Node(name + "  |  " + status,
                        device.signal() ? view.aspect().color : 0xe2cd9e, action, snapshot.anchors().get(i),
                        device.signal(), membership == null ? "" : membership.name(), device.rail().getX(), device.rail().getZ(),
                        view.local(), equipment, membership == null ? null : membership.id(), travel.x, travel.z));
                }
                return page;
            });
    }

    private static void detectors(ServerPlayer player, BlockPos pos) {
        var level = player.level();
        var ctc = TrafficControl.get(level);
        open(player, () -> player.level() == level && near(player, pos) && level.getBlockState(pos).is(Trainmod.CTC_BOARD.get()), () -> {
            var page = new Builder("Defect detectors");
            page.refresh = true;
            page.choice("Back", ignored -> board(player, pos));
            for (var detector : ctc.detectorStatuses()) {
                var status = detector.alarm() ? "Alarm" : "Normal";
                page.choice(ctc.detectorName(detector) + " · " + status + " · " + detector.pos().toShortString()
                    + (detector.axles() > 0 ? " · " + detector.axles() + " axles" : ""), ignored -> {});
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
