package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

final class FreightScheduleGameTest {
    private FreightScheduleGameTest() {}

    static void roadConductors(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 110, 4));
        ballastedLine(test, root, 24);
        var player = test.makeMockServerPlayerInLevel();
        var rs3 = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(6));
        var p5a = RailwayGameTests.vehicle(level, TrainVehicle.Kind.PRR_P5A, root.south(16));
        var named = namedSite(test, root.south(10), "Crew siding");
        var step = new FreightSchedule.Step(true, false, FreightSchedule.Wait.TIMED, 15, false, List.of(named));
        var route = new FreightSchedule.Route(level.dimension().identifier(), "Yard shuttle", true, List.of(step));
        test.assertTrue(player.startRiding(rs3), "The unassigned cab is available for manual driving");
        rs3.installService(route);
        p5a.installService(route);
        var dieselCrew = rs3.getFirstPassenger();
        var electricCrew = p5a.getFirstPassenger();
        test.assertTrue(dieselCrew instanceof RailwayCrew && electricCrew instanceof RailwayCrew
            && player.getVehicle() == null && !rs3.trolleyRunning() && !p5a.trolleyRunning(),
            "Installing a schedule seats one conductor per locomotive and waits for the start command");
        var seatView = VehicleHitboxes.pick(p5a, new Vec3(-1, 1.23, 1.81), new Vec3(-0.16, 1.23, 1.81));
        test.assertTrue(seatView == null, "The P5A side window leaves a line of sight to the conductor seat");
        test.assertTrue(player.interactOn(dieselCrew, net.minecraft.world.InteractionHand.MAIN_HAND, Vec3.ZERO).consumesAction()
            && player.interactOn(dieselCrew, net.minecraft.world.InteractionHand.OFF_HAND, Vec3.ZERO).consumesAction(),
            "Both hands can target the conductor without triggering a second response");
        player.connection.getConnection().flushChannel();
        var channel = (io.netty.channel.embedded.EmbeddedChannel) player.connection.getConnection().channel();
        channel.runPendingTasks();
        test.assertTrue(channel.outboundMessages().stream().filter(packet ->
            packet instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket chat
                && !chat.overlay() && chat.content().getString().equals(dieselCrew.getName().getString() + ": Ready to start Yard shuttle"))
            .count() == 1, "The seated freight conductor reports the installed schedule");

        player.setPos(rs3.position().add(1, 0, 0));
        player.setShiftKeyDown(true);
        rs3.interact(player, net.minecraft.world.InteractionHand.MAIN_HAND, Vec3.ZERO);
        player.setShiftKeyDown(false);
        test.assertTrue(player.containerMenu instanceof Rs3Menu, "Sneak-right-click opens the RS3 fuel and service menu");
        var menu = (Rs3Menu) player.containerMenu;
        test.assertTrue(menu.getSlot(0).mayPlace(new ItemStack(Trainmod.DIESEL_BUCKET.get()))
            && !menu.getSlot(0).mayPlace(new ItemStack(net.minecraft.world.item.Items.COAL))
            && menu.clickMenuButton(player, Rs3Menu.START_SERVICE), "The fuel slot and start control work in the same menu");
        test.runAtTickTime(15, () -> {
            test.assertTrue(rs3.trolleyRunning() && rs3.getPassengers().equals(List.of(dieselCrew))
                && p5a.getPassengers().equals(List.of(electricCrew)), "Starting service uses the assigned conductor");
            test.assertTrue(menu.clickMenuButton(player, Rs3Menu.SWITCH_TO_MANUAL), "The fuel GUI can return the parked RS3 to manual");
            p5a.releaseServiceCrew(level, player);
        });
        test.runAtTickTime(35, () -> {
            player.closeContainer();
            test.assertTrue(!rs3.trolleyAutomatic() && rs3.getPassengers().isEmpty() && !rs3.serviceName().isEmpty()
                && p5a.getPassengers().isEmpty() && player.startRiding(rs3),
                "Manual mode releases a ready or active cab and keeps the schedule installed");
            player.stopRiding();
            rs3.toggleTrolley(level, player);
            test.assertTrue(rs3.getPassengers().size() == 1 && rs3.getFirstPassenger() instanceof RailwayCrew,
                "Restarting assigns one conductor to the seat again");
            rs3.discard();
            p5a.discard();
            level.getServer().getPlayerList().remove(player);
            test.succeed();
        });
    }

    static void missingFreightCar(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 110, 4));
        ballastedLine(test, root, 28);
        var player = test.makeMockServerPlayerInLevel();
        var rail = root.south(12);
        var loader = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.FLUID_LOADER).get();
        test.assertTrue(loader.place(level, player, rail, Direction.SOUTH), "Install a loader on the named siding");
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(5));
        var loose = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TANK_CAR, root.south(2));
        var siding = namedSite(test, root.south(17), "Source siding");
        var step = new FreightSchedule.Step(true, false, FreightSchedule.Wait.TIMED, 15, false, List.of(siding));
        engine.installService(new FreightSchedule.Route(level.dimension().identifier(), "Pickup", false, List.of(step)));
        engine.toggleTrolley(level, player);
        test.startSequence().thenWaitUntil(() -> test.assertTrue(!engine.trolleyAutomatic() && !engine.trolleyRunning()
            && engine.trolleyDriverStatus().startsWith("No freight car coupled."),
            "A ready named-track loader reports unlinked stock and releases the parked locomotive for coupling. "
                + engine.trolleyDriverStatus()))
            .thenExecute(() -> {
                double gap = (engine.stockLength() + loose.stockLength()) / 2;
                loose.moveToRail(RailNetwork.advance(level, engine.cursor(), -gap + 0.004));
                player.setPos(loose.position().add(0, 0, -loose.stockLength() / 2 - 0.30));
                player.setYRot(0);
                player.setYHeadRot(0);
                player.setKnownMovement(Vec3.ZERO);
                player.setLastClientInput(new net.minecraft.world.entity.player.Input(true, false, false, false, false, false, false));
            }).thenWaitUntil(() -> test.assertTrue(engine.trailingConsist(level).equals(List.of(loose)),
                "Walking into the loose car couples it after the failed start"))
            .thenExecute(() -> {
                engine.toggleTrolley(level, player);
                test.assertTrue(engine.trolleyRunning(), "The installed freight schedule can start with the car attached");
                engine.discard();
                loose.discard();
                level.getServer().getPlayerList().remove(player);
            }).thenSucceed();
    }

    static void providerRotation(GameTestHelper test) {
        var level = test.getLevel();
        var sites = List.of(site(BlockPos.ZERO), site(new BlockPos(0, 0, 1)), site(new BlockPos(0, 0, 2)));
        var pickup = new FreightSchedule.Step(true, true, FreightSchedule.Wait.FULL, 0, false, sites);
        var dropoff = new FreightSchedule.Step(false, true, FreightSchedule.Wait.EMPTY, 30, true, sites);
        var route = new FreightSchedule.Route(level.dimension().identifier(), "Rotation", true, List.of(pickup, dropoff));
        var run = new FreightRun(route);
        run.site = 1;
        run.resetVisit();
        test.assertTrue(run.candidate(0) == 0 && run.candidate(1) == 1 && run.candidate(2) == 2,
            "An abandoned call leaves the pickup's rotation untouched");
        run.site = 0;
        run.completeVisit();
        test.assertTrue(run.candidate(0) == 0, "Dropoff has its own rotation");
        run.site = 2;
        run.completeVisit();
        run.site = 1;
        run.spot = 2;
        run.elapsed = 17;
        run.committed = true;
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        run.save(output);
        var input = TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult());
        var restored = new FreightRun(input.read("FreightSchedule", FreightSchedule.Route.CODEC).orElseThrow());
        restored.load(input);
        test.assertTrue(restored.candidate(0) == 1 && restored.site == 1 && restored.spot == 2
            && restored.committed && restored.elapsed == 17, "Reload preserves the rotation and work in progress");
        restored.completeVisit();
        test.assertTrue(restored.candidate(0) == 0, "The previous dropoff wraps to its first site");
        restored.site = 0;
        restored.completeVisit();
        test.assertTrue(restored.candidate(0) == 2, "The next pickup follows the last completed visit");
        test.succeed();
    }

    static void fluidShuttle(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 110, 4));
        ballastedLine(test, root, 44);
        var player = test.makeMockServerPlayerInLevel();
        var first = root.south(23);
        var second = root.south(31);
        var delivery = root.south(7);
        var loader = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.FLUID_LOADER).get();
        var unloader = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.FLUID_UNLOADER).get();
        test.assertTrue(loader.place(level, player, first, Direction.SOUTH) && loader.place(level, player, second, Direction.SOUTH)
            && unloader.place(level, player, delivery, Direction.SOUTH), "Install the fluid berths");
        var source = (CargoStation.Machine) level.getBlockEntity(second.west());
        var target = (CargoStation.Machine) level.getBlockEntity(delivery.west());
        var gate = first.west(2);
        level.setBlockAndUpdate(gate, Blocks.REDSTONE_BLOCK.defaultBlockState());
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(15));
        var firstCar = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TANK_CAR, root.south(11));
        var secondCar = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TANK_CAR, root.south(8));
        RailwayAdditionsGameTest.couple(player, engine, -1, firstCar, 1);
        RailwayAdditionsGameTest.couple(player, firstCar, -1, secondCar, 1);
        test.assertTrue(engine.trailingConsist(level).equals(List.of(firstCar, secondCar)), "Couple both tank cars to the RS3");
        engine.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        var pickupTrack = namedSite(test, root.south(40), "North loading track");
        var dropoffTrack = namedSite(test, root.south(1), "South unloading track");
        test.assertTrue(NamedCargoTrack.names(level, source.freightSpot(level)).contains("North loading track")
            && source.placementStatus(level, source.freightSpot(level)).equals("menu.trainmod.cargo_status_load"),
            "The loader recognizes a named straight track even when its sign is several blocks away");
        var pickup = new FreightSchedule.Step(true, false, FreightSchedule.Wait.FULL, 0, false,
            List.of(new FreightSchedule.Site(first.west(), Optional.empty(), true), pickupTrack));
        var dropoff = new FreightSchedule.Step(false, false, FreightSchedule.Wait.EMPTY, 0, false, List.of(dropoffTrack));
        var route = new FreightSchedule.Route(level.dimension().identifier(), "Water shuttle", false, List.of(pickup, dropoff));
        test.assertTrue(route.usable(level), "Named cargo tracks can use until-full and until-empty waits");
        engine.installService(route);
        engine.toggleTrolley(level, player);
        level.getServer().getPlayerList().remove(player);
        var water = FluidResource.of(Fluids.WATER);
        int[] received = {0};
        boolean[] withdrew = {false};
        test.onEachTick(() -> {
            try (var transaction = Transaction.openRoot()) {
                source.fluid.insert(0, water, 8000, transaction);
                received[0] += target.fluid.extract(0, water, 8000, transaction);
                transaction.commit();
            }
            if (!withdrew[0] && engine.trafficSpeed() > 0.08) {
                level.setBlockAndUpdate(gate, Blocks.AIR.defaultBlockState());
                withdrew[0] = true;
            }
        });
        test.succeedWhen(() -> {
            test.assertTrue(!engine.trolleyRunning(), engine.trolleyDriverStatus() + " at " + engine.blockPosition().toShortString());
            test.assertTrue(withdrew[0] && received[0] == 2 * CargoStation.CAR_TANK_CAPACITY
                && firstCar.tank.getResource(0).isEmpty() && secondCar.tank.getResource(0).isEmpty(),
                "The alternate provider fills both cars and the consignee receives the full shipment");
            test.assertTrue(engine.trailingConsist(level).equals(List.of(firstCar, secondCar))
                && engine.supplies.getItem(0).is(net.minecraft.world.item.Items.BUCKET),
                "The same cut arrives coupled, and the RS3 consumes diesel");
            engine.discard();
            firstCar.discard();
            secondCar.discard();
        });
    }

    static void rotatingSites(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 110, 4));
        ballastedLine(test, root, 33);
        var picks = List.of(namedSite(test, root.south(12), "Mine A"), namedSite(test, root.south(17), "Mine B"),
            namedSite(test, root.south(24), "Mine C"));
        var receiver = namedSite(test, root.south(5), "Mill");
        var pickup = new FreightSchedule.Step(true, true, FreightSchedule.Wait.TIMED, 1, false, picks);
        var dropoff = new FreightSchedule.Step(false, false, FreightSchedule.Wait.TIMED, 1, false, List.of(receiver));
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(5));
        engine.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        engine.installService(new FreightSchedule.Route(level.dimension().identifier(), "Mine rotation", true, List.of(pickup, dropoff)));
        engine.toggleTrolley(level, test.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL));

        var visits = new ArrayList<String>();
        test.onEachTick(() -> {
            var status = engine.trolleyDriverStatus();
            for (var site : List.of("Mine A", "Mine B", "Mine C", "Mill")) {
                if (status.startsWith("Servicing " + site) && (visits.isEmpty() || !visits.getLast().equals(site))) visits.add(site);
            }
        });
        test.succeedWhen(() -> {
            test.assertTrue(visits.size() == 7, "Waiting for the first repeat. Visits so far " + visits);
            test.assertTrue(visits.equals(List.of("Mine A", "Mill", "Mine B", "Mill", "Mine C", "Mill", "Mine A")),
                "Continuously eligible sites each get a visit before the pickup rotation repeats");
            engine.discard();
        });
    }

    static void rotaryWait(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 110, 4));
        ballastedLine(test, root, 28);
        var center = root.south(17);
        var player = test.makeMockServerPlayerInLevel();
        var rotary = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.ROTARY_UNLOADER).get();
        test.assertTrue(rotary.place(level, player, center, Direction.SOUTH), "Install a rotary unloader");
        var controller = center.below(2);
        var machine = (CargoStation.Machine) level.getBlockEntity(controller);
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(11));
        var gondola = RailwayGameTests.vehicle(level, TrainVehicle.Kind.GONDOLA, root.south(7));
        gondola.cargo.setItem(0, new ItemStack(net.minecraft.world.item.Items.COBBLESTONE, 30));
        engine.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        RailwayAdditionsGameTest.couple(player, engine, -1, gondola, 1);
        var wait = new FreightSchedule.Step(false, false, FreightSchedule.Wait.EMPTY, 1, true, List.of(site(controller)));
        engine.installService(new FreightSchedule.Route(level.dimension().identifier(), "Rotary unload", false, List.of(wait)));
        engine.toggleTrolley(level, player);
        level.getServer().getPlayerList().remove(player);
        boolean[] rotated = {false};
        test.onEachTick(() -> {
            if (gondola.rotaryAt(controller)) {
                rotated[0] = true;
                test.assertTrue(engine.trafficSpeed() == 0 && engine.trolleyRunning(), "The train waits for the rotary cycle after its timeout");
            }
        });
        test.succeedWhen(() -> {
            test.assertTrue(!engine.trolleyRunning(), engine.trolleyDriverStatus());
            test.assertTrue(rotated[0] && !gondola.rotaryAt(controller) && gondola.cargo.isEmpty()
                && machine.buffer.countItem(net.minecraft.world.item.Items.COBBLESTONE) == 30
                && engine.trailingConsist(level).equals(List.of(gondola)), "The rotary completes and the cut stays coupled");
            engine.discard();
            gondola.discard();
        });
    }

    static void roadSignalAndOccupancy(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 110, 4));
        ballastedLine(test, root, 28);
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(21));
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.OPEN_PASSENGER_CAR, root.south(17));
        var operator = test.makeMockServerPlayerInLevel();
        RailwayAdditionsGameTest.couple(operator, engine, -1, coach, 1);
        engine.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        var signalRail = root.south(12);
        var signal = signalRail.east();
        var ctc = TrafficControl.get(level);
        var board = ctc.place(signalRail.east(4));
        level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState()
            .setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
        var marker = RailwayGameTests.at(level, signalRail);
        test.assertTrue(ctc.pair(level, signal, board, marker.rail().root(), marker.rail().route(), -marker.forward(), marker.distance()),
            "Bind the northbound signal");
        ctc.changeMode(board);
        var tower = ctc.tower(board.id());
        var stop = station(test, root.south(5));
        var terminus = station(test, root.south(23));
        engine.installService(new Timetable.Route(level.dimension().identifier(), List.of(stop, terminus, stop), false, "RS3 local"), 0);
        engine.toggleTrolley(level, operator);
        level.getServer().getPlayerList().remove(operator);

        TrainVehicle[] obstruction = {null};
        test.startSequence()
            .thenWaitUntil(() -> test.assertTrue(engine.trafficSpeed() == 0 && coach.getZ() - coach.stockLength() / 2
                > marker.point().z && coach.getZ() - coach.stockLength() / 2 < marker.point().z + 0.25,
                "The leading coach stops with its nose short of the signal: " + engine.trolleyDriverStatus()))
            .thenExecute(() -> {
                obstruction[0] = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BOXCAR, root.south(8));
                ctc.manualSignal(level, tower, ctc.device(signal));
            })
            .thenWaitUntil(() -> test.assertTrue(engine.trafficSpeed() == 0 && coach.getZ() < marker.point().z
                && coach.getZ() - coach.stockLength() / 2 > obstruction[0].getZ() + obstruction[0].stockLength() / 2,
                "The same consist passes the clear signal and stops short of the occupied track: " + engine.trolleyDriverStatus()))
            .thenExecute(() -> obstruction[0].discard())
            .thenWaitUntil(() -> test.assertTrue(engine.trafficSpeed() == 0
                && Math.abs(coach.getZ() - TrackGeometry.origin(root.south(5)).z) < 0.02,
                "The RS3 resumes after the obstruction clears and stops at the station"))
            .thenExecute(() -> {
                coach.discard();
                engine.discard();
            })
            .thenSucceed();
    }

    static void p5aTimetable(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 110, 4));
        ballastedLine(test, root, 25);
        for (int offset : new int[]{0, 12, 24}) CatenaryPowerGameTest.gantry(level, root.south(offset));
        var bank = CatenaryPowerGameTest.installBank(level, root.south(8).west(3), Direction.EAST);
        bank.energy.set(0);
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.PRR_P5A, root.south(12));
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.OPEN_PASSENGER_CAR, root.south(8));
        var player = test.makeMockServerPlayerInLevel();
        RailwayAdditionsGameTest.couple(player, engine, -1, coach, 1);
        test.assertTrue(engine.trailingConsist(level).equals(List.of(coach)), "Couple the passenger coach to the P5A");
        var a = station(test, root.south(18));
        var b = station(test, root.south(4));
        engine.installService(new Timetable.Route(level.dimension().identifier(), List.of(a, b, a), false, "Local"), 0);
        engine.toggleTrolley(level, player);
        level.getServer().getPlayerList().remove(player);
        boolean[] shoved = {false};
        test.onEachTick(() -> {
            if (engine.trafficSpeed() < -0.001 && coach.getZ() < engine.getZ()) shoved[0] = true;
            if (test.getTick() >= 35) bank.energy.set(25000);
        });
        test.runAtTickTime(30, () -> test.assertTrue(engine.trafficSpeed() == 0
            && engine.trolleyDriverStatus().contains("overhead power"), "The running timetable holds until traction power is restored"));
        test.succeedWhen(() -> {
            test.assertTrue(!engine.trolleyRunning(), engine.trolleyDriverStatus() + " at " + engine.blockPosition().toShortString());
            test.assertTrue(shoved[0] && Math.abs(engine.getZ() - TrackGeometry.origin(root.south(18)).z) < 0.02,
                "The electric locomotive reverses under wire with the passenger coach leading and returns to its terminus");
            coach.discard();
            engine.discard();
        });
    }

    static void ballastedLine(GameTestHelper test, BlockPos root, int last) {
        var level = test.getLevel();
        CatenaryPowerGameTest.straightLine(level, root, 0, last);
        for (int i = 0; i <= last; i++) {
            var rail = root.south(i);
            level.setBlockAndUpdate(rail, level.getBlockState(rail).setValue(TrackBlock.CONDITION, TrackBlock.Condition.BALLASTED));
        }
    }

    private static UUID station(GameTestHelper test, BlockPos rail) {
        var id = UUID.randomUUID();
        StationDestinations.get(test.getLevel()).update(test.getLevel(), rail.east(2).above(), rail.toShortString(),
            Vec3.atLowerCornerOf(Direction.WEST.getUnitVec3i()), id);
        return id;
    }

    private static FreightSchedule.Site namedSite(GameTestHelper test, BlockPos rail, String name) {
        var level = test.getLevel();
        var pos = rail.east(2).above();
        var id = UUID.randomUUID();
        StationDestinations.get(level).update(level, pos, name, Vec3.atLowerCornerOf(Direction.WEST.getUnitVec3i()), id, true);
        test.assertTrue(StationDestinations.get(level).cabById(id) != null, "Register " + name);
        return new FreightSchedule.Site(pos, Optional.of(id), false);
    }

    private static FreightSchedule.Site site(BlockPos pos) {
        return new FreightSchedule.Site(pos, Optional.empty(), false);
    }
}
