package org.ja4.trainmod;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class CtcWebServerGameTest {
    private CtcWebServerGameTest() {}

    static void unloadedInterlock(GameTestHelper test) {
        var level = test.getLevel();
        var remote = ChunkPos.containing(test.absolutePos(new BlockPos(8, 142, 8)).offset(2304, 0, 2304));
        var rail = new BlockPos(remote.getMinBlockX() + 8, test.absolutePos(new BlockPos(0, 142, 0)).getY(), remote.getMinBlockZ() + 8);
        var target = rail.south(19);
        var far = ChunkPos.containing(target);
        level.setChunkForced(remote.x(), remote.z(), true);
        level.setChunkForced(far.x(), far.z(), true);
        for (int offset = -7; offset <= 22; offset++) RailwayGameTests.straight(level, rail.south(offset), 0);
        var ctc = TrafficControl.get(level);
        var original = ctc.place(rail.east(5));
        var home = rail.east();
        var arrival = rail.south(14).east();
        for (var signal : new BlockPos[]{home, arrival}) {
            level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            test.assertTrue(ctc.pair(level, signal, original, signal.west(), 0, 1, .5), "Pair the route signal");
        }
        ctc.changeMode(original);
        var tower = ctc.tower(original.id());
        var departing = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BOXCAR, rail.north(4));
        var peer = ctc.place(rail.north(6).east(4));
        var peerHead = rail.north(6).east();
        var peerOpposite = peerHead.west(2);
        for (var signal : new BlockPos[]{peerHead, peerOpposite}) {
            level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            test.assertTrue(ctc.pair(level, signal, peer, peerHead.west(), 0, signal.equals(peerHead) ? 1 : -1, .5),
                "Pair the neighboring tower's boundary heads");
        }
        var selections = new CtcInterlock.Selection[2];
        var survey = new TrafficBoardSurvey.RouteSurvey();
        var peerLock = UUID.randomUUID();
        var shared = new java.util.ArrayList<RailOccupancy.Range>();
        test.startSequence()
            .thenWaitUntil(() -> test.assertTrue(TrafficControl.pointReady(level, rail) && TrafficControl.pointReady(level, target),
                "The remote route starts loaded"))
            .thenExecute(() -> {
                var snapshot = ctc.snapshot(level, tower);
                var origin = snapshot.edges().stream().filter(edge -> edge.trains().stream()
                    .anyMatch(train -> train.id().equals(departing.getUUID())) && edge.to() < 0).findFirst().orElseThrow();
                var destination = snapshot.edges().stream().filter(edge -> edge.spans().stream()
                    .anyMatch(span -> span.rail().root().equals(target))).findFirst().orElseThrow();
                selections[0] = new CtcInterlock.Selection(CtcWebPanel.sectionId(snapshot, origin), .25, null);
                selections[1] = new CtcInterlock.Selection(CtcWebPanel.sectionId(snapshot, destination), .75, null);
                origin.spans().forEach(span -> shared.add(RailOccupancy.exactRange(level, span)));
                ctc.addManualInterlock(new TrafficControl.ManualInterlock(peerLock, peer.id(), null, List.copyOf(shared),
                    Set.of(), Set.of(peerHead, peerOpposite), false, Set.of(peerHead)));
                ctc.clearInterlockSignals(Set.of(peerHead), Set.of(peerOpposite));
                level.setChunkForced(remote.x(), remote.z(), false);
                level.setChunkForced(far.x(), far.z(), false);
            })
            .thenWaitUntil(() -> test.assertTrue(!level.isLoaded(target) && !level.isLoaded(rail), "Both ends of the saved route unload"))
            .thenExecute(() -> {
                var panel = CtcWebPanel.build(level, ctc, ctc.snapshot(level, tower), false);
                test.assertTrue(panel.sections().stream().anyMatch(section -> section.id().equals(selections[1].section())
                    && section.unknown() && section.selectable()), "The saved destination remains selectable while unloaded");
                var result = CtcInterlock.line(level, ctc, tower, selections[0], selections[1], true, false, survey);
                test.assertTrue(result.loading(), "The original selection waits while the server checks the route");
            })
            .thenWaitUntil(() -> {
                test.assertTrue(test.getTick() % 10 == 0, "Waiting to recheck the route");
                var result = CtcInterlock.line(level, ctc, tower, selections[0], selections[1], true, false, survey);
                test.assertTrue(!result.loading() && result.accepted(), result.message());
            })
            .thenExecute(() -> {
                var lined = ctc.interlocks(level, tower);
                test.assertTrue(lined.size() == 1 && ctc.aspect(home) == TrafficControl.Aspect.CLEAR
                    && ctc.aspect(arrival) == TrafficControl.Aspect.CLEAR, "The departing car needs no waiver and both signals are clear");
                test.assertTrue(ctc.interlocks(level, peer).size() == 1 && ctc.aspect(peerHead) == TrafficControl.Aspect.CLEAR,
                    "Joining the neighboring tower's same-direction route preserves its interlock");
                ctc.cancelInterlock(tower, lined.getFirst().id());
                ctc.cancelInterlock(peer, peerLock.toString());
                ctc.addManualInterlock(new TrafficControl.ManualInterlock(UUID.randomUUID(), peer.id(), null, List.copyOf(shared),
                    Set.of(), Set.of(peerHead, peerOpposite), false, Set.of(peerOpposite)));
                var opposite = CtcInterlock.line(level, ctc, tower, selections[0], selections[1], false, false, survey);
                test.assertTrue(!opposite.accepted() && opposite.message().contains(peer.name()), "The opposite-direction interlock still conflicts");
                if (level.getEntity(departing.getUUID()) instanceof TrainVehicle car) car.discard();
            })
            .thenSucceed();
    }

    static void unloadedDispatch(GameTestHelper test) {
        var level = test.getLevel();
        var origin = test.absolutePos(new BlockPos(8, 60, 8));
        var remote = ChunkPos.containing(origin.offset(2048, 0, 2048));
        var rail = new BlockPos(remote.getMinBlockX() + 8, origin.getY(), remote.getMinBlockZ() + 8);
        var board = rail.east(4);
        var stand = rail.west();
        var signalRail = rail.north(2);
        var head = signalRail.east();
        var oppositeHead = signalRail.west();
        level.setChunkForced(remote.x(), remote.z(), true);
        for (var equipment : new BlockPos[]{board, stand, head, oppositeHead}) {
            level.setBlockAndUpdate(equipment.below(), Blocks.STONE.defaultBlockState());
        }
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        RailwayGameTests.piece(level, rail, TrackGeometry.Kind.TURNOUT_PARALLEL, 0, true);
        RailwayGameTests.straight(level, signalRail.south(), 0);
        RailwayGameTests.straight(level, signalRail, 0);
        RailwayGameTests.straight(level, signalRail.north(), 0);
        RailwayGameTests.straight(level, signalRail.north(2), 0);
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        level.setBlockAndUpdate(head, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        level.setBlockAndUpdate(oppositeHead, Trainmod.POSITION_SIGNAL.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        test.assertTrue(tower != null && ctc.pair(level, stand, tower, rail, 0, 0, 0)
            && ctc.pair(level, head, tower, signalRail, 0, 1, 0.5)
            && ctc.pair(level, oppositeHead, tower, signalRail, 0, -1, 0.5), "The remote tower has a turnout and two opposing signals");
        var point = ctc.device(stand);
        var signal = ctc.device(head);
        var opposite = ctc.device(oppositeHead);
        var parked = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BOXCAR, signalRail.north());
        var parkedId = parked.getUUID().toString();
        var surveyed = ctc.snapshot(level, tower);
        test.assertTrue(surveyed.missingChunks().isEmpty() && !surveyed.edges().isEmpty(), "The remote tower surveys its track");
        var commands = new CompletableFuture<Void>();
        test.startSequence()
            .thenWaitUntil(() -> test.assertTrue(ctc.snapshot(level, tower).edges().stream().flatMap(edge -> edge.trains().stream())
                .anyMatch(train -> train.id().equals(parked.getUUID())), "The survey records the parked train before unloading"))
            .thenExecute(() -> level.setChunkForced(remote.x(), remote.z(), false))
            .thenWaitUntil(() -> test.assertTrue(!level.isLoaded(rail), "The remote CTC chunk unloads"))
            .thenExecute(() -> {
                try {
                    var web = new CtcWebServer(level.getServer(), CtcWebConfig.RANDOM_LOCAL);
                    CompletableFuture.runAsync(() -> {
                        try (web; var http = HttpClient.newHttpClient()) {
                            var endpoint = URI.create("http://127.0.0.1:" + web.port());
                            require(post(http, endpoint, tower.id(), "mode", "manual", null, null).statusCode() == 200,
                                "The web can change the mode of an unloaded tower");
                            require(post(http, endpoint, tower.id(), "signal", "clear", opposite.id(), null).statusCode() == 200
                                && post(http, endpoint, tower.id(), "signal", "clear", signal.id(), null).statusCode() == 200,
                                "The web can throw the paired signal lever both ways while the track is unloaded");
                            var panel = panel(http, endpoint, tower.id());
                            var sections = panel.getAsJsonArray("sections");
                            require(sections.size() == surveyed.edges().size() && sections.asList().stream()
                                .allMatch(section -> section.getAsJsonObject().get("unknown").getAsBoolean()),
                                "The web keeps " + surveyed.edges().size() + " surveyed sections and marks occupancy unknown: " + sections);
                            require(sections.asList().stream().map(value -> value.getAsJsonObject().getAsJsonArray("trains"))
                                .flatMap(trains -> trains.asList().stream()).anyMatch(train -> train.getAsJsonObject()
                                    .get("id").getAsString().equals(parkedId)), "The panel retains the last observed parked train after chunk unload");
                            require(device(panel, signal.id()).get("requested").getAsBoolean()
                                && !device(panel, opposite.id()).get("requested").getAsBoolean()
                                && device(panel, signal.id()).get("aspect").getAsString().equals("CLEAR"),
                                "The manual dispatcher can show Clear while the panel separately marks track occupancy unknown");
                            var line = post(http, endpoint, tower.id(), "switch", "reverse", point.id(), null);
                            require(line.statusCode() == 200 && line.body().contains("queued"),
                                "The web can queue an unloaded turnout command without opening a survey");
                        } catch (IOException | InterruptedException ex) {
                            throw new IllegalStateException("Unloaded CTC HTTP fixture failed", ex);
                        }
                    }).whenComplete((result, failure) -> {
                        if (failure == null) commands.complete(null);
                        else commands.completeExceptionally(failure);
                    });
                } catch (IOException ex) {
                    throw new IllegalStateException("Could not open the CTC test listener", ex);
                }
            })
            .thenWaitUntil(() -> test.assertTrue(commands.isDone(), "Waiting for the unloaded CTC web commands"))
            .thenExecute(commands::join)
            .thenWaitUntil(() -> test.assertTrue(level.isLoaded(rail) && level.getBlockState(rail).getValue(BlockStateProperties.POWERED),
                "The turnout applies its saved alignment when its command ticket loads the chunk"))
            .thenWaitUntil(() -> test.assertTrue(!level.isLoaded(rail), "The command ticket expires and its chunk unloads again"))
            .thenExecute(() -> test.assertTrue(ctc.snapshot(level, ctc.tower(tower.id())).devices().stream()
                .anyMatch(view -> view.device().equals(point) && view.reversed()), "The panel remembers the applied turnout alignment"))
            .thenSucceed();
    }

    static void dispatch(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(12, 139, 10));
        var ctc = TrafficControl.get(level);
        var tower = ctc.place(root.west(5));
        var other = ctc.place(root.east(5));
        RailwayGameTests.piece(level, root, TrackGeometry.Kind.TURNOUT_PARALLEL, 0, true);
        var stand = root.west();
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        test.assertTrue(ctc.pair(level, stand, tower, root, 0, 0, 0), "The web fixture pairs its turnout");
        var point = ctc.device(stand).id();
        var interlocking = UUID.randomUUID();
        var signs = InterlockingSigns.get(level);
        signs.update(stand.west(), interlocking, "Yard Lead");
        signs.toggle(stand, interlocking);
        var signalRail = root.north(3);
        for (int step = -9; step < 0; step++) RailwayGameTests.straight(level, root.south(step), 0);
        int end = TrackGeometry.Kind.TURNOUT_PARALLEL.parallelRun();
        for (int step = end + 1; step <= end + 5; step++) {
            RailwayGameTests.straight(level, root.south(step), 0);
            RailwayGameTests.straight(level, root.east(3).south(step), 0);
        }
        var head = signalRail.east();
        var opposite = signalRail.west();
        level.setBlockAndUpdate(head.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(opposite.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(head, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        level.setBlockAndUpdate(opposite, Trainmod.POSITION_SIGNAL.get().defaultBlockState());
        test.assertTrue(ctc.pair(level, head, tower, signalRail, 0, 1, 0.5)
            && ctc.pair(level, opposite, tower, signalRail, 0, -1, 0.5), "The web fixture pairs opposing signal heads");
        var signal = ctc.device(head).id();
        var reverseSignal = ctc.device(opposite).id();
        var occupancy = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BOXCAR, root.north(2));
        var startingTrain = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BOXCAR, root.north(7));
        var startingId = startingTrain.getUUID().toString();

        var binding = new CtcWebServer.Binding(InetAddress.ofLiteral("192.168.10.20"), 24);
        test.assertTrue(binding.allows(InetAddress.ofLiteral("192.168.10.70"))
            && !binding.allows(InetAddress.ofLiteral("192.168.11.70")) && !binding.allows(InetAddress.ofLiteral("8.8.8.8")),
            "The HTTP listener accepts the directly connected private subnet");
        CtcWebServer web;
        try {
            web = new CtcWebServer(level.getServer(), CtcWebConfig.RANDOM_LOCAL);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not open the CTC test listener", ex);
        }
        var completed = CompletableFuture.runAsync(() -> {
            try (web; var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(2)).build()) {
                require(web.port() >= 10_000 && web.port() <= 65_535, "The test dispatcher uses a random five-digit localhost port");
                URI endpoint = URI.create("http://127.0.0.1:" + web.port());
                var home = get(http, endpoint, "/");
                require(home.statusCode() == 200 && home.body().contains("CTC Dispatch")
                    && home.headers().firstValue("Content-Security-Policy").isPresent(), "Open the packaged dispatch site");
                var index = read(get(http, endpoint, "/api/state?tower=" + tower.id()));
                require(index.get("role").getAsString().equals("admin") && index.getAsJsonArray("towers").asList().stream()
                    .anyMatch(tab -> tab.getAsJsonObject().get("id").getAsString().equals(other.id().toString())), "List each tower for the admin tabs");
                var turnout = device(index.getAsJsonObject("panel"), point);
                require(turnout.get("interlockingId").getAsString().equals(interlocking.toString())
                    && turnout.get("interlocking").getAsString().equals("Yard Lead"), "Use the assigned interlocking ID and name for the switch group");
                require(panel(http, endpoint, other.id()).getAsJsonObject("tower").get("id").getAsString().equals(other.id().toString()),
                    "Select the other tower by ID");
                require(post(http, endpoint, tower.id(), "switch", "reverse", point, null).statusCode() == 409,
                    "Automatic dispatch blocks manual lever changes");
                require(post(http, endpoint, tower.id(), "mode", "manual", null, "http://other.invalid").statusCode() == 403,
                    "An unrelated browser origin cannot issue a command");
                require(post(http, endpoint, tower.id(), "rename", "Another name", null, null).statusCode() == 400,
                    "Tower names are read-only over HTTP");
                require(post(http, endpoint, tower.id(), "mode", "manual", null, endpoint.toString()).statusCode() == 200,
                    "Set manual dispatch from the local page");
                require(post(http, endpoint, other.id(), "switch", "reverse", point, null).statusCode() == 409,
                    "Another tower starts in automatic mode");
                for (int repeat = 0; repeat < 2; repeat++) {
                    require(post(http, endpoint, tower.id(), "switch", "reverse", point, null).statusCode() == 200,
                        "Repeating a switch command keeps the selected detent");
                }
                var panel = panel(http, endpoint, tower.id());
                require(device(panel, point).get("reversed").getAsBoolean() && !panel.getAsJsonArray("sections").isEmpty(),
                    "The live diagram reports Reverse and mapped sections");
                require(panel.getAsJsonArray("signalLevers").asList().stream().map(value -> value.getAsJsonObject())
                    .anyMatch(lever -> lever.has("left") && lever.has("right")), "Opposing heads share left and right lever detents");
                require(post(http, endpoint, tower.id(), "signal", "clear", signal, null).statusCode() == 200,
                    "Request a signal from the web panel");
                var requested = device(panel(http, endpoint, tower.id()), signal);
                require(requested.get("requested").getAsBoolean() && requested.get("aspect").getAsString().equals("CLEAR"),
                    "Manual dispatch can clear a signal even with the route occupied");
                require(post(http, endpoint, tower.id(), "signal", "clear", reverseSignal, null).statusCode() == 200,
                    "Move the bidirectional lever to its other throw");
                var reverse = panel(http, endpoint, tower.id());
                require(!device(reverse, signal).get("requested").getAsBoolean()
                    && device(reverse, reverseSignal).get("requested").getAsBoolean(), "Only the selected direction is requested");
                require(post(http, endpoint, tower.id(), "signal", "stop", signal, null).statusCode() == 200
                    && !device(panel(http, endpoint, tower.id()), reverseSignal).get("requested").getAsBoolean(),
                    "The neutral detent holds both directions at Stop");
                require(post(http, endpoint, tower.id(), "switch", "normal", point, null).statusCode() == 200,
                    "Start the from-to test with the turnout lined normal");
                require(post(http, endpoint, tower.id(), "signal", "clear", reverseSignal, null).statusCode() == 200,
                    "The opposite direction is initially clear");
                var routePanel = panel(http, endpoint, tower.id());
                var sections = routePanel.getAsJsonArray("sections").asList().stream().map(value -> value.getAsJsonObject()).toList();
                var approach = sections.stream().filter(section -> section.getAsJsonArray("trains").asList().stream()
                    .anyMatch(train -> train.getAsJsonObject().get("id").getAsString().equals(startingId))).findFirst().orElseThrow();
                require(approach.get("external").getAsBoolean(), "The approach beyond the paired signals has no other tower controls");
                int switchAnchor = device(routePanel, point).get("anchor").getAsInt();
                var destination = sections.stream().filter(section -> section.get("from").getAsInt() == switchAnchor
                    && section.get("to").getAsInt() < 0 && section.get("unselectedFrom").getAsBoolean()).findFirst().orElseThrow();
                var from = new JsonObject();
                from.addProperty("train", startingId);
                var to = new JsonObject();
                to.addProperty("section", destination.get("id").getAsString());
                to.addProperty("along", .8);
                var route = new JsonObject();
                route.addProperty("tower", tower.id().toString());
                route.addProperty("action", "plan_interlock");
                route.add("from", from);
                route.add("to", to);
                var preview = read(post(http, endpoint, route, null));
                require(preview.get("waiverRequired").getAsBoolean()
                    && panel(http, endpoint, tower.id()).getAsJsonArray("interlocks").isEmpty(),
                    "Planning reports occupancy and leaves the controls untouched");
                route.addProperty("action", "interlock");
                require(post(http, endpoint, route, null).statusCode() == 409, "Occupied blocks require an explicit waiver");
                route.addProperty("action", "waive_interlock");
                var lined = post(http, endpoint, route, null);
                require(lined.statusCode() == 200, "Line a route from the train to the branch: " + lined.body());
                var after = panel(http, endpoint, tower.id());
                require(device(after, point).get("reversed").getAsBoolean()
                    && device(after, signal).get("aspect").getAsString().equals("CLEAR")
                    && device(after, reverseSignal).get("aspect").getAsString().equals("STOP"), "Line the turnout and clear only the chosen direction");
                var interlock = after.getAsJsonArray("interlocks").get(0).getAsJsonObject();
                require(interlock.get("waived").getAsBoolean()
                    && post(http, endpoint, tower.id(), "switch", "normal", point, null).statusCode() == 409,
                    "List the waived interlock and keep its turnout locked");
                require(post(http, endpoint, tower.id(), "all_stop", "", null, null).statusCode() == 200
                    && post(http, endpoint, route, null).statusCode() == 409, "All Stop prevents another route from clearing");
                var held = panel(http, endpoint, tower.id());
                require(held.getAsJsonObject("tower").get("allStop").getAsBoolean()
                    && device(held, signal).get("aspect").getAsString().equals("STOP"), "All Stop holds the tower's signals");
                require(post(http, endpoint, tower.id(), "resume", "", null, null).statusCode() == 200,
                    "Resume releases the tower-wide hold");
                require(post(http, endpoint, tower.id(), "cancel_interlock", interlock.get("id").getAsString(), null, null).statusCode() == 200
                    && panel(http, endpoint, tower.id()).getAsJsonArray("interlocks").isEmpty(),
                    "Cancelling the interlock stops its signals and releases its blocks and turnout");
                from.remove("train");
                from.addProperty("section", approach.get("id").getAsString());
                from.addProperty("along", .6);
                route.addProperty("action", "plan_interlock");
                require(post(http, endpoint, route, null).statusCode() == 200, "A track section also works as a route origin");
                route.addProperty("action", "waive_interlock");
                require(post(http, endpoint, route, null).statusCode() == 200, "Line another route to test tower-wide cancellation");
                require(post(http, endpoint, other.id(), "cancel_all_interlocks", "", null, null).statusCode() == 200
                    && panel(http, endpoint, tower.id()).getAsJsonArray("interlocks").size() == 1,
                    "Cancelling all interlocks only affects the selected tower");
                require(post(http, endpoint, tower.id(), "mode", "automatic", null, null).statusCode() == 200,
                    "Return the live tower to automatic dispatch");
                require(post(http, endpoint, tower.id(), "cancel_all_interlocks", "", null, endpoint.toString()).statusCode() == 200,
                    "Cancel all interlocks in Automatic through the same-origin web endpoint");
                var cancelled = panel(http, endpoint, tower.id());
                require(cancelled.getAsJsonArray("interlocks").isEmpty() && !device(cancelled, point).get("locked").getAsBoolean()
                    && device(cancelled, signal).get("aspect").getAsString().equals("STOP"),
                    "Bulk cancellation releases the turnout and returns its signal to Stop");
            } catch (IOException | InterruptedException ex) {
                throw new IllegalStateException("CTC HTTP fixture failed", ex);
            }
        });
        test.startSequence().thenWaitUntil(() -> test.assertTrue(completed.isDone(), "Waiting for CTC browser requests"))
            .thenExecute(() -> {
                occupancy.discard();
                startingTrain.discard();
                completed.join();
                test.assertTrue(tower.equals(ctc.tower(tower.id())), "The web actions preserve the tower identity and name");
            }).thenSucceed();
    }

    private static HttpResponse<String> get(HttpClient http, URI endpoint, String path) throws IOException, InterruptedException {
        return http.send(HttpRequest.newBuilder(endpoint.resolve(path)).timeout(Duration.ofSeconds(7)).build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpResponse<String> post(HttpClient http, URI endpoint, UUID tower, String action, String position, UUID device,
                                             String origin) throws IOException, InterruptedException {
        var body = new JsonObject();
        Map.of("tower", tower.toString(), "action", action, "position", position).forEach(body::addProperty);
        if (device != null) body.addProperty("device", device.toString());
        return post(http, endpoint, body, origin);
    }

    private static HttpResponse<String> post(HttpClient http, URI endpoint, JsonObject body, String origin)
        throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(endpoint.resolve("/api/command")).timeout(Duration.ofSeconds(7))
            .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (origin != null) request.header("Origin", origin);
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static JsonObject panel(HttpClient http, URI endpoint, UUID tower) throws IOException, InterruptedException {
        return read(get(http, endpoint, "/api/state?tower=" + tower)).getAsJsonObject("panel");
    }

    private static JsonObject device(JsonObject panel, UUID id) {
        return panel.getAsJsonArray("devices").asList().stream().map(value -> value.getAsJsonObject())
            .filter(candidate -> candidate.get("id").getAsString().equals(id.toString())).findFirst().orElseThrow();
    }

    private static JsonObject read(HttpResponse<String> response) {
        require(response.statusCode() == 200, "Read tower state: " + response.body());
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
