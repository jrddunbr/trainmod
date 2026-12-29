package org.ja4.trainmod;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.neoforged.neoforge.common.NeoForge;
import org.ja4.trainmod.api.AutomaticPointThrowEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

final class TrafficGameTest {
    private TrafficGameTest() {}

    static void timetableCopy(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 4));
        CatenaryPowerGameTest.straightLine(level, root, 0, 22);
        var motor = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(8));
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.OPEN_PASSENGER_CAR, root.south(5));
        var player = test.makeMockServerPlayerInLevel();
        try {
            var blank = new ItemStack(Trainmod.TIMETABLE.get());
            var component = Trainmod.TIMETABLE_ROUTE.get();
            player.setItemInHand(InteractionHand.MAIN_HAND, blank);
            motor.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
            var generated = blank.get(component);
            Trainmod.TIMETABLE.get().inventoryTick(blank, level, player, null);
            test.assertTrue(generated != null && !generated.name().isBlank() && generated.stops().isEmpty()
                && generated.equals(blank.get(component)), "A blank timetable gets a stable name and no stops from an unscheduled train");

            var first = station(test, root.south(8), "Copy First");
            var second = station(test, root.south(14), "Copy Second");
            var third = station(test, root.south(19), "Copy Third");
            var dimension = level.dimension().identifier();
            motor.installService(new Timetable.Route(dimension, List.of(first, second, first, third, first), false, "Copy Local"), 1);
            var expected = new Timetable.Route(dimension, List.of(second, first, third, first, second), false, "Copy Local");
            motor.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
            test.assertTrue(expected.equals(blank.get(component)), "Copy the name, starting stop, repeats, and Run once setting");

            couple(player, motor, 1, coach, 0);
            test.assertTrue(motor.trailingConsist(level).equals(List.of(coach)), "The trailing coach is part of the train");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            clickLever(motor, player);
            var emptySavedRoute = new ItemStack(Trainmod.TIMETABLE.get());
            emptySavedRoute.set(component, new Timetable.Route(dimension, List.of()));
            player.setItemInHand(InteractionHand.OFF_HAND, emptySavedRoute);
            coach.interact(player, InteractionHand.OFF_HAND, Vec3.ZERO);
            test.assertTrue(expected.equals(emptySavedRoute.get(component)) && motor.trolleyRunning(),
                "Copy from a coupled car during automatic service without disrupting the run");

            var filled = new ItemStack(Trainmod.TIMETABLE.get());
            var existing = new Timetable.Route(dimension, List.of(first, third, first), true, "Other service");
            filled.set(component, existing);
            player.setItemInHand(InteractionHand.MAIN_HAND, filled);
            motor.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
            test.assertTrue(existing.equals(filled.get(component)), "A filled timetable keeps its own route");
        } finally {
            motor.discard();
            coach.discard();
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    static void goldenTicket(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 4));
        CatenaryPowerGameTest.straightLine(level, root, 0, 23);
        var motor = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(8));
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.OPEN_PASSENGER_CAR, root.south(5));
        var operator = test.makeMockServerPlayerInLevel();
        couple(operator, motor, 1, coach, 0);
        test.assertTrue(motor.trailingConsist(level).equals(List.of(coach)), "The passenger car is part of the automatic train");
        UUID stop = station(test, root.south(18), "Golden Ticket Stop");
        motor.installService(new Timetable.Route(level.dimension().identifier(), List.of(stop)), 0);
        operator.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        clickLever(motor, operator);
        test.assertTrue(motor.trolleyRunning(), "The train is in automatic service away from its stop");

        var survival = test.makeMockPlayer(GameType.SURVIVAL);
        survival.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.GOLDEN_TICKET.get()));
        coach.interact(survival, InteractionHand.MAIN_HAND, Vec3.ZERO);
        test.assertTrue(survival.getVehicle() == null, "Survival players cannot board with the Golden Ticket");

        var player = test.makeMockPlayer(GameType.CREATIVE);
        var ticket = new ItemStack(Trainmod.GOLDEN_TICKET.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, ticket);
        coach.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
        test.assertTrue(player.getVehicle() == coach && ticket.getCount() == 1,
            "The Golden Ticket boards the automatic train between stops and stays reusable");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        test.runAtTickTime(12, () -> {
            try {
                test.assertTrue(player.getVehicle() == coach, "The Creative rider stays seated after putting the ticket away");
                clickLever(motor, operator);
                clickLever(motor, operator);
                test.assertTrue(motor.trolleyRunning() && player.getVehicle() == coach, "Stopping and restarting the service keeps the Golden Ticket rider");
                player.stopRiding();
                test.assertTrue(!coach.hasGoldenRide(player), "Dismounting ends the Golden Ticket ride");
                test.succeed();
            } finally {
                motor.discard();
                coach.discard();
                level.getServer().getPlayerList().remove(operator);
            }
        });
    }

    static void trolley(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 10, 5));
        CatenaryPowerGameTest.straightLine(level, root, 0, 16);
        for (int i = 0; i <= 16; i++) {
            var rail = root.south(i);
            level.setBlockAndUpdate(rail, level.getBlockState(rail).setValue(TrackBlock.CONDITION, TrackBlock.Condition.BALLASTED));
        }
        CatenaryPowerGameTest.gantry(level, root);
        CatenaryPowerGameTest.gantry(level, root.south(15));
        var bank = CatenaryPowerGameTest.installBank(level, root.south(7).west(3), Direction.EAST);
        bank.energy.set(0);

        var trolley = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(3));
        var whistle = root.south(5).east();
        level.setBlockAndUpdate(whistle.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(whistle, Trainmod.WHISTLE_BOARD.get().defaultBlockState()
            .setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST));
        var observer = test.makeMockServerPlayerInLevel();
        observer.setPos(Vec3.atBottomCenterOf(root.south(6).east(4)));
        var operator = test.makeMockPlayer(GameType.SURVIVAL);
        var passenger = test.makeMockPlayer(GameType.SURVIVAL);
        UUID first = station(test, root.south(3), "First");
        UUID last = station(test, root.south(12), "Last");
        trolley.installService(new Timetable.Route(level.dimension().identifier(), List.of(first, last)), 0);
        clickLever(trolley, operator);
        test.assertTrue(trolley.trolleyRunning(), "Cab lever starts the installed timetable");
        var output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
            net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
        trolley.addAdditionalSaveData(output);
        var restored = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.TROLLEY).get(), level, TrainVehicle.Kind.TROLLEY);
        restored.readAdditionalSaveData(net.minecraft.world.level.storage.TagValueInput.create(
            net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        test.assertTrue(restored.trolleyRunning() && restored.trafficLabel(level).endsWith("First"),
            "A saved trolley restores its active timetable and final destination");

        test.runAtTickTime(12, () -> {
            test.assertTrue(!trolley.timetableName().isBlank() && trolley.nextTimetableStop().map(component -> component.getString())
                .orElse("").equals("Last"), "An older unnamed timetable gets a name and shows the upcoming stop during a dwell");
            test.assertTrue(trolley.trolleyDriverStatus().equals("Stopped at First for 8 more seconds"),
                "The departure countdown starts at eight seconds");
            test.assertTrue(trolley.getPassengers().stream().anyMatch(entity -> entity.getType() == Trainmod.CONDUCTOR.get() && entity.entityTags().contains("trainmod_trolley_driver")
                && entity.getBoundingBox().maxY < trolley.getY() + 37.0 / 16), "The conductor fits below the coach roof");
            var conductor = (RailwayCrew) trolley.getPassengers().getFirst();
            double hips = conductor.getY() + 0.75 * conductor.getScale();
            test.assertTrue(Math.abs(hips - trolley.getY() - VehicleModels.COACH_SEAT_TOP / 16) < 0.015,
                "The seated conductor rests on the coach cushion");
            trolley.interact(passenger, InteractionHand.MAIN_HAND, new Vec3(0.4, 0.73, -0.72));
            test.assertTrue(passenger.getVehicle() == null, "A passenger cannot board without a ticket");
            passenger.getInventory().add(Timetable.ticket(level, StationDestinations.get(level).byId(last)));
            trolley.interact(passenger, InteractionHand.MAIN_HAND, new Vec3(0.4, 0.73, -0.72));
            test.assertTrue(passenger.getVehicle() == trolley, "The correct destination ticket boards the passenger");
            test.assertTrue(passenger.getInventory().countItem(Trainmod.PASSENGER_TICKET.get()) == 0, "Successful boarding consumes one ticket");
        });
        test.runAtTickTime(310, () -> {
            test.assertTrue(trolley.getZ() == RailwayGameTests.at(level, root.south(3)).point().z,
                "Automatic traction cannot leave the platform with no power");
            bank.energy.set(4000);
        });
        var workSite = root.south(8);
        test.runAtTickTime(320, () -> {
            test.assertTrue(trolley.getZ() > root.getZ() + 3.5, "The coach has departed before the track work begins");
            level.setBlockAndUpdate(workSite, level.getBlockState(workSite).setValue(TrackBlock.CONDITION, TrackBlock.Condition.UNBALLASTED));
            var goal = RailRouting.TrackDestination.tracksAt(level, workSite.south()).getFirst();
            test.assertTrue(RailRouting.find(level, trolley.cursor(), List.of(goal)).path() != null,
                "A coordinate destination across bare ties is available for manual driving");
            test.assertTrue(RailRouting.findForService(level, trolley.cursor(), List.of(goal)).path() == null,
                "An automatic route cannot cross the unballasted section");
        });
        test.runAtTickTime(405, () -> {
            test.assertTrue(trolley.trolleyRunning() && trolley.trafficSpeed() == 0
                && trolley.getZ() + VehicleModels.frontAxle(trolley.kind) <= workSite.getZ(),
                "In-flight service waits short of the unballasted track. Position " + trolley.position()
                    + ", speed " + trolley.trafficSpeed() + ", status " + trolley.trolleyDriverStatus());
            test.assertTrue(soundsHeard(observer, Trainmod.STATION_CHIME.get()).isEmpty(),
                "A coach held short of an obstructed approach does not trigger the station speaker");
            level.setBlockAndUpdate(workSite, level.getBlockState(workSite).setValue(TrackBlock.CONDITION, TrackBlock.Condition.BALLASTED));
        });
        test.runAtTickTime(430, () -> {
            var sounds = soundsHeard(observer, Trainmod.STATION_CHIME.get());
            var sign = Vec3.atCenterOf(StationDestinations.get(level).byId(last).sign());
            test.assertTrue(trolley.trafficSpeed() > 0 && sounds.size() == 1 && soundAt(sounds.getFirst(), sign),
                "The sign plays one arrival chime before the moving coach reaches an unplatformed stop");
        });
        test.runAtTickTime(525, () -> {
            test.assertTrue(trolley.trolleyRunning() && trolley.trolleyAutomatic() && passenger.getVehicle() == null
                    && Math.abs(trolley.getZ() - RailwayGameTests.at(level, root.south(12)).point().z) < 0.01,
                "The trolley reaches a scheduled stop and unloads the ticketed rider. Position " + trolley.position());
            test.assertTrue(soundsHeard(observer, Trainmod.HORN.get()).size() == 1,
                "The automatic MP26E sounds its horn once as it passes the W board");
            test.assertTrue(soundsHeard(observer, Trainmod.STATION_CHIME.get()).size() == 1,
                "The arrival chime plays once per scheduled visit");
        });
        test.runAtTickTime(850, () -> {
            test.assertTrue(!trolley.trolleyRunning() && Math.abs(trolley.getZ() - (root.getZ() + 12.5)) < 0.01,
                "A single forward-facing cab waits at the last reachable station");
            clickLever(trolley, operator);
            test.assertTrue(!trolley.trolleyAutomatic() && trolley.getPassengers().isEmpty(),
                "Manual mode releases the automatic driver's seat");
            observer.setPos(trolley.position());
            observer.setShiftKeyDown(true);
            var cab = trolley.currentFrame(trolley.position()).world(new Vec3(0.4, 0.73, 0.72));
            trolley.interact(observer, InteractionHand.MAIN_HAND, cab.subtract(trolley.position()));
            test.assertTrue(trolley.getControllingPassenger() == observer, "The engineer boards the front seat of the manual MP26E");
            trolley.receiveControls(observer, TrainControls.HORN);
            trolley.tick();
            test.assertTrue(trolley.hornActive(), "The MP26E also has a cab-controlled horn");
            trolley.discard();
            level.getServer().getPlayerList().remove(observer);
            test.succeed();
        });
    }

    static void bidirectionalPlatforms(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 3));
        CatenaryPowerGameTest.straightLine(level, root, 0, 28);
        for (int i = 0; i <= 28; i++) {
            var rail = root.south(i);
            level.setBlockAndUpdate(rail, level.getBlockState(rail).setValue(TrackBlock.CONDITION, TrackBlock.Condition.BALLASTED));
        }
        CatenaryPowerGameTest.gantry(level, root.south(1));
        CatenaryPowerGameTest.gantry(level, root.south(13));
        CatenaryPowerGameTest.gantry(level, root.south(26));
        var bank = CatenaryPowerGameTest.installBank(level, root.south(7).east(3), Direction.WEST);
        bank.energy.set(12000);
        for (int i : new int[]{3, 4, 5, 6, 7, 8, 9, 10, 11, 19, 20, 21, 22})
            for (int x = 1; x <= 2; x++) level.setBlockAndUpdate(root.south(i).west(x), Trainmod.STATION_PLATFORM.get().defaultBlockState());

        var operator = test.makeMockServerPlayerInLevel();
        var front = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(9));
        var back = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(6));
        var reverse = back.cursor();
        back.moveToRail(new RailNetwork.Position(reverse.rail(), reverse.distance(), -reverse.forward()));
        couple(operator, front, 1, back, 1);
        test.assertTrue(front.trailingConsist(level).equals(List.of(back)), "Two outward-facing MP26E cabs can couple rear to rear");
        double[] peakSpeed = {0};
        double[] previousSpeed = {0};
        test.onEachTick(() -> {
            double speed = Math.abs(front.trafficSpeed());
            double change = speed - previousSpeed[0];
            test.assertTrue(change < 0.006 && change > -0.0047,
                "The conductor uses gradual traction and service braking between platforms. Speed change " + change);
            peakSpeed[0] = Math.max(peakSpeed[0], speed);
            previousSpeed[0] = speed;
        });
        UUID first = station(test, root.south(4), "Long platform");
        UUID last = station(test, root.south(20), "Short platform");
        var destinations = StationDestinations.get(level);
        var speaker = StationDestinations.announcementOrigin(level, destinations.byId(last));
        test.assertTrue(Math.abs(speaker.x - (root.getX() - 1)) < 0.01 && Math.abs(speaker.z - (root.getZ() + 21)) < 0.01,
            "The announcement comes from the center of the concrete platform");
        var outbound = StationDestinations.berths(level, destinations.byId(last), front.kind.length, front.kind.length + back.kind.length);
        test.assertTrue(outbound.size() == 2 && outbound.stream().anyMatch(goal -> {
            var rail = RailRouting.physical(level, goal.rail());
            return Math.abs(rail.point(goal.distance()).z + front.kind.length / 2 - (root.getZ() + 23)) < 0.01;
        }), "An overlength consist places its leading nose at the far platform edge");

        operator.setItemInHand(InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
        operator.setPos(Vec3.atBottomCenterOf(root.south(17).east(4)));
        front.installService(new Timetable.Route(level.dimension().identifier(), List.of(first, last, first)), 0);
        clickLever(front, operator);
        test.runAtTickTime(75, () -> {
            test.assertTrue(!front.timetableName().isBlank() && front.timetableName().equals(back.timetableName())
                && front.nextTimetableStop().equals(back.nextTimetableStop()), "Coupled cabs share the active timetable and next stop");
            test.assertTrue(Math.abs((front.getZ() + back.getZ()) / 2 - (root.getZ() + 7.5)) < 0.01,
                "The whole train is centered on the long platform. Offsets " + (front.getZ() - root.getZ()) + ", " + (back.getZ() - root.getZ())
                    + ". Driver: " + front.trolleyDriverStatus() + ". Bank: " + bank.energy.getAmountAsInt());
            var crew = back.getPassengers().getFirst();
            back.interact(operator, InteractionHand.MAIN_HAND, back.currentFrame(back.position())
                .world(new Vec3(0, 1.6, back.kind.length * VehicleModels.PASSENGER_SEAT_OFFSET)).subtract(back.position()));
            test.assertTrue(operator.interactOn(crew, InteractionHand.MAIN_HAND, Vec3.ZERO).consumesAction()
                && operator.interactOn(crew, InteractionHand.OFF_HAND, Vec3.ZERO).consumesAction(),
                "Direct conductor interactions consume both hands");
            operator.connection.getConnection().flushChannel();
            var channel = (io.netty.channel.embedded.EmbeddedChannel) operator.connection.getConnection().channel();
            channel.runPendingTasks();
            test.assertTrue(channel.outboundMessages().stream().filter(packet -> packet instanceof ClientboundSystemChatPacket chat
                && !chat.overlay() && chat.content().getString().startsWith(crew.getName().getString() + ": Stopped at Long platform")).count() == 2,
                "The coach and direct interactions each give one conductor response, even if the client tries both hands");
        });
        test.runAtTickTime(380, () -> {
            test.assertTrue(Math.abs(front.getZ() + front.kind.length / 2 - (root.getZ() + 23)) < 0.01,
                "Outbound arrival uses the short platform's far edge. Position " + front.position());
            test.assertTrue(soundsHeard(operator, Trainmod.STATION_CHIME.get()).stream().filter(sound -> soundAt(sound, speaker)).count() == 1,
                "The inbound consist triggers one chime from the short platform's center");
        });
        test.runAtTickTime(685, () -> {
            test.assertTrue(back.getPassengers().stream().anyMatch(crew -> crew.hasCustomName() && crew.entityTags().contains("trainmod_trolley_driver")),
                "The named driver changes to the outward-facing cab for the return leg");
            test.assertTrue(Math.abs((front.getZ() + back.getZ()) / 2 - (root.getZ() + 7.5)) < 0.01,
                "The paired MP26E returns to the starting platform");
        });
        test.runAtTickTime(865, () -> {
            test.assertTrue(peakSpeed[0] > 0.20 && peakSpeed[0] < 0.29,
                "The MP26E brakes before reaching line speed on the short station approaches");
            test.assertTrue(front.trolleyRunning() && front.getZ() > root.getZ() + 10,
                "The default timetable starts another circuit after one dwell at its origin");
            front.discard();
            back.discard();
            level.getServer().getPlayerList().remove(operator);
            test.succeed();
        });
    }

    static void signalController(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(12, 10, 4));
        CatenaryPowerGameTest.straightLine(level, root, 0, 14);
        var head = root.south(4).west();
        var controllerPos = root.east(6);
        level.setBlockAndUpdate(head.below(), Blocks.STONE.defaultBlockState());
        var block = Trainmod.SEARCHLIGHT.get();
        level.setBlockAndUpdate(head, block.defaultBlockState());
        level.setBlockAndUpdate(controllerPos, Trainmod.SIGNAL_CONTROLLER.get().defaultBlockState());
        var traffic = TrafficControl.get(level);
        var controller = traffic.controllerAt(controllerPos);
        var track = TrafficSignal.bindings(level, head).getFirst();
        test.assertTrue(controller != null && traffic.pairController(level, head, controller, track),
            "A placed controller pairs with the signal and its rail boundary");
        var signal = traffic.device(head);
        var trolley = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(2));
        var path = RailRouting.find(level, trolley.cursor(), new RailRouting.Key(root.south(12), 0), 0.5).path();
        test.assertTrue(path != null, "Find the route through the controller signal");
        test.assertTrue(traffic.wouldPassStop(level, trolley, trolley.cursor(), 4, 0),
            "An automatic train detects the unpowered signal at Stop");

        var inputs = java.util.Map.of(Direction.NORTH, TrafficControl.Aspect.APPROACH,
            Direction.EAST, TrafficControl.Aspect.ADVANCE_APPROACH, Direction.SOUTH, TrafficControl.Aspect.CLEAR,
            Direction.WEST, TrafficControl.Aspect.DIVERGING);
        for (var entry : inputs.entrySet()) {
            var input = controllerPos.relative(entry.getKey());
            level.setBlockAndUpdate(input, Blocks.REDSTONE_BLOCK.defaultBlockState());
            block.tick(level.getBlockState(head), level, head, level.getRandom());
            test.assertTrue(traffic.aspect(level, head) == entry.getValue()
                && level.getBlockState(head.above(2)).getValue(TrafficSignal.ASPECT) == entry.getValue().ordinal(),
                "Power on " + entry.getKey() + " selects " + entry.getValue() + " on the signal head");
            test.assertTrue(traffic.authorize(level, trolley, signal, path)
                && !traffic.wouldPassStop(level, trolley, trolley.cursor(), 4, 0)
                && !traffic.signalInterlocked(head), "A proceed input grants passage without a dispatcher reservation");
            level.removeBlock(input, false);
        }

        level.setBlockAndUpdate(controllerPos.above(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        test.assertTrue(traffic.aspect(level, head) == TrafficControl.Aspect.STOP, "Power above the controller is ignored");
        level.removeBlock(controllerPos.above(), false);
        level.setBlockAndUpdate(controllerPos.south(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(controllerPos.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        test.assertTrue(traffic.aspect(level, head) == TrafficControl.Aspect.STOP
            && !traffic.authorize(level, trolley, signal, path), "Conflicting inputs hold Stop");
        level.removeBlock(controllerPos.west(), false);
        var detector = root.east(3);
        traffic.detectorAlarm(level, detector, 0, trolley.cursor());
        test.assertTrue(traffic.aspect(level, head) == TrafficControl.Aspect.STOP, "The defect detector still holds Stop");
        traffic.removeDetector(detector);
        test.assertTrue(traffic.aspect(level, head) == TrafficControl.Aspect.CLEAR, "The live input resumes after clearing the alarm");
        level.removeBlock(controllerPos, false);
        level.setBlockAndUpdate(controllerPos, Trainmod.SIGNAL_CONTROLLER.get().defaultBlockState());
        test.assertTrue(traffic.device(head).equals(signal) && traffic.aspect(level, head) == TrafficControl.Aspect.STOP
            && !traffic.authorize(level, trolley, signal, path), "Replacing a controller leaves the old pairing at Stop");
        var towerPos = controllerPos.south(3);
        level.setBlockAndUpdate(towerPos, Trainmod.CTC_BOARD.get().defaultBlockState());
        var tower = traffic.towerAt(towerPos);
        test.assertTrue(traffic.pair(level, head, tower, track.rail(), track.route(), track.direction(), track.distance())
            && traffic.device(head).tower().equals(tower.id()) && traffic.controller(controller.id()) == null,
            "Pairing the signal back to a tower releases the removed controller");
        trolley.discard();
        test.succeed();
    }

    static void towers(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(12, 10, 4));
        CatenaryPowerGameTest.straightLine(level, root, 0, 19);
        var towerPos = root.east(5);
        var searchlight = root.south(4).west();
        var positionLight = root.south(13).above(4);
        level.setBlockAndUpdate(towerPos, Trainmod.CTC_BOARD.get().defaultBlockState());
        level.setBlockAndUpdate(searchlight.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(searchlight, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        level.setBlockAndUpdate(positionLight.above(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(positionLight, Trainmod.POSITION_SIGNAL.get().defaultBlockState().setValue(BlockStateProperties.HANGING, true));
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(towerPos);
        var single = TrafficSignal.bindings(level, searchlight);
        test.assertTrue(single.size() == 1, "A continuous straight rail offers one signal track choice");
        var first = single.getFirst();
        CatenaryPowerGameTest.straightLine(level, root.east(2), 0, 19);
        var parallel = TrafficSignal.bindings(level, searchlight);
        test.assertTrue(parallel.size() == 2 && !parallel.getFirst().description().equals(parallel.getLast().description()),
            "Two side-by-side rails offer distinct, direction-and-position track choices");
        var second = TrafficSignal.bindings(level, positionLight).getFirst();
        test.assertTrue(first.rail().equals(root.south(4)) && second.rail().equals(root.south(13)),
            "A right-hand signal and a hanging signal bind to their own running rails");
        test.assertTrue(ctc.pair(level, searchlight, tower, first.rail(), first.route(), first.direction(), first.distance()), "Pair searchlight");
        test.assertTrue(ctc.pair(level, positionLight, tower, second.rail(), second.route(), second.direction(), second.distance()), "Pair position light");
        test.assertTrue(ctc.rename(tower, "Tower " + root.toShortString()) && ctc.device(searchlight).tower().equals(tower.id()),
            "Renaming a tower preserves the signal pairing");
        var train = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(2));
        var blocker = RailwayGameTests.vehicle(level, TrainVehicle.Kind.OPEN_PASSENGER_CAR, root.south(8));
        var path = RailRouting.find(level, train.cursor(), new RailRouting.Key(root.south(16), 0), 0.5).path();
        test.assertTrue(path != null, "Find the route through both signals");
        test.runAtTickTime(10, () -> {
            var signal = ctc.device(searchlight);
            test.assertTrue(level.getBlockState(searchlight).getValue(TrafficSignal.PAIR) == 1, "Pairing lamp shows the linked tower");
            test.assertTrue(!ctc.authorize(level, train, signal, path) && ctc.aspect(searchlight) == TrafficControl.Aspect.STOP,
                "An occupied block holds the entry signal at stop");
            test.assertTrue(ctc.snapshot(level, ctc.tower(tower.id())).edges().stream().anyMatch(edge -> !edge.occupied().isEmpty()),
                "The schematic reports the occupied block");
            blocker.discard();
            test.assertTrue(ctc.authorize(level, train, signal, path) && ctc.aspect(searchlight) == TrafficControl.Aspect.APPROACH,
                "The entry signal clears to approach when the block is free and the next signal is red");
            ctc.changeMode(ctc.tower(tower.id()));
            test.assertTrue(ctc.aspect(searchlight) == TrafficControl.Aspect.STOP, "The mode switch restores stop pending a manual request");
            level.removeBlock(towerPos, false);
        });
        test.runAtTickTime(18, () -> {
            test.assertTrue(level.getBlockState(searchlight).getValue(TrafficSignal.PAIR) == 2, "Removing the tower shows a missing link");
            var removed = ctc.removedTowers().stream().filter(candidate -> candidate.id().equals(tower.id())).findFirst().orElseThrow();
            test.assertTrue(ctc.device(searchlight).tower().equals(removed.id()) && !ctc.authorize(level, train, ctc.device(searchlight), path),
                "A removed tower retains the pairing and holds signals at stop");
            var replacement = towerPos.south(2);
            level.setBlockAndUpdate(replacement, Trainmod.CTC_BOARD.get().defaultBlockState());
            test.assertTrue(ctc.restoreTower(replacement, removed.id()), "A new board can restore a named tower");
            var restored = ctc.towerAt(replacement);
            test.assertTrue(restored.id().equals(removed.id()) && restored.name().equals(removed.name()) && restored.manual()
                && ctc.devices(restored.id()).size() == 2 && ctc.removedTowers().stream().noneMatch(candidate -> candidate.id().equals(restored.id())),
                "The replacement board restores the tower identity, mode, and original devices");
        });
        test.runAtTickTime(28, () -> {
            test.assertTrue(level.getBlockState(searchlight).getValue(TrafficSignal.PAIR) == 1, "The restored tower relinks the signal lamp");
            train.discard();
            test.succeed();
        });
    }

    static void signalInsideTurnout(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 142, 12));
        var kind = TrackGeometry.Kind.TURNOUT_PARALLEL;
        RailwayGameTests.piece(level, root, kind, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, -12, -1);
        CatenaryPowerGameTest.straightLine(level, root.east(3), kind.parallelRun() + 1, kind.parallelRun() + 12);
        var branch = RailRouting.physical(level, new RailRouting.Key(root, 1));
        double signalDistance = branch.path().length - 0.5;
        var ctc = TrafficControl.get(level);
        var tower = ctc.place(root.west(4));
        var stand = root.west();
        var signal = root.east(4).south(kind.parallelRun());
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        test.assertTrue(ctc.pair(level, stand, tower, root, 0, 0, 0)
            && ctc.pair(level, signal, tower, root, 1, 1, signalDistance), "Pair the stand and an exit signal on the turnout itself");

        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.north(7));
        var flatcar = RailwayGameTests.vehicle(level, TrainVehicle.Kind.FLATCAR, root.north(4));
        var operator = test.makeMockServerPlayerInLevel();
        RailwayAdditionsGameTest.couple(operator, engine, 1, flatcar, -1);
        test.assertTrue(engine.loadedTrain(level).contains(flatcar), "The flatcar leads on the approach to the turnout");
        var destination = root.east(3).south(kind.parallelRun() + 9);
        var path = RailRouting.findForService(level, flatcar.cursor(),
            List.of(new RailRouting.Goal(new RailRouting.Key(destination, 0), 0.5, 0))).path();
        test.assertTrue(path != null && !TrafficControl.approachPoints(level,
            new RailRouting.Span(branch, 0, signalDistance, 1)).isEmpty() && TrafficControl.approachPoints(level,
            new RailRouting.Span(branch, signalDistance, branch.path().length, 1)).isEmpty(),
            "The route needs the points on the approach to the signal, and its reservation starts past the blades");
        ctc.prepareServiceRoute(level, engine, path, false);
        var turn = path.spans().stream().filter(span -> span.rail().root().equals(root)).findFirst().orElseThrow();
        test.assertTrue(ctc.aspect(signal) == TrafficControl.Aspect.CLEAR
            && level.getBlockState(root).getValue(BlockStateProperties.POWERED) && ctc.pointInterlocked(root)
            && ctc.canFollow(level, engine, turn),
            "Automatic dispatch clears the in-span signal and locks the branch alignment on its approach");

        var terminal = station(test, destination, "Sage siding");
        engine.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        engine.installService(new Timetable.Route(level.dimension().identifier(), List.of(terminal, terminal), false, "Branch service"), 0);
        engine.toggleTrolley(level, operator);
        level.getServer().getPlayerList().remove(operator);
        test.succeedWhen(() -> {
            test.assertTrue(engine.trafficSpeed() == 0 && flatcar.position().distanceToSqr(TrackGeometry.origin(destination)) < .0001,
                "The automatic train shoves through the diverging points and stops on the branch. " + engine.trolleyDriverStatus());
            engine.discard();
            flatcar.discard();
        });
    }

    static void earlyDispatch(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(12, 15, 1));
        CatenaryPowerGameTest.straightLine(level, root, 0, 30);
        var board = root.east(4);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        var entry = root.south(19).west();
        var next = root.south(24).west();
        var exit = root.south(29).west();
        for (var signal : List.of(entry, next, exit)) {
            level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            var binding = TrafficSignal.bindings(level, signal).getFirst();
            ctc.pair(level, signal, tower, binding.rail(), binding.route(), binding.direction(), binding.distance());
        }
        var leading = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(2));
        var blocking = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BOXCAR, root.south(27));
        var driver = test.makeMockServerPlayerInLevel();
        driver.setPos(leading.position());
        test.assertTrue(driver.startRiding(leading), "A player boards the approaching locomotive without setting a destination");
        test.runAtTickTime(16, () -> {
            test.assertTrue(ctc.aspect(entry) == TrafficControl.Aspect.APPROACH && ctc.aspect(next) == TrafficControl.Aspect.STOP,
                "The entry shows approach ahead of the old request radius while the next block is occupied");
            blocking.discard();
        });
        test.runAtTickTime(34, () -> {
            test.assertTrue(ctc.aspect(entry) == TrafficControl.Aspect.CLEAR && ctc.aspect(next) == TrafficControl.Aspect.CLEAR,
                "The lone train gets a green signal while it is still over 16 blocks away");
            test.assertTrue(leading.getZ() + 16 < entry.getZ(), "The test locomotive stayed outside the old approach range");
            leading.discard();
            level.getServer().getPlayerList().remove(driver);
            test.succeed();
        });
    }

    static void trolleyApproachSpeed(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 4));
        CatenaryPowerGameTest.straightLine(level, root, 0, 44);
        for (int z : new int[]{0, 14, 28, 42}) CatenaryPowerGameTest.gantry(level, root.south(z));
        CatenaryPowerGameTest.installBank(level, root.south(4).west(3), Direction.EAST).energy.set(8000);
        var board = root.east(4);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var approach = root.south(16).west();
        var stop = root.south(33).west();
        for (var pos : List.of(approach, stop)) {
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            test.assertTrue(ctc.pair(level, pos, ctc.towerAt(board), pos.east(), 0, 1, 0.5), "Pair the signal");
        }
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(2));
        var parked = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BOXCAR, root.south(39));
        var terminal = station(test, root.south(42), "Beyond the red signal");
        coach.installService(new Timetable.Route(level.dimension().identifier(), List.of(terminal, UUID.randomUUID(), terminal)), 0);
        clickLever(coach, test.makeMockPlayer(GameType.SURVIVAL));

        double[] yellowSpeed = {0};
        test.onEachTick(() -> {
            double nose = coach.getZ() + coach.stockLength() / 2;
            if (ctc.aspect(approach) == TrafficControl.Aspect.APPROACH && approach.getZ() + 0.5 - nose < 2) {
                yellowSpeed[0] = Math.max(yellowSpeed[0], coach.trafficSpeed());
            }
        });
        test.runAtTickTime(255, () -> {
            double gap = stop.getZ() + 0.5 - (coach.getZ() + coach.stockLength() / 2);
            test.assertTrue(yellowSpeed[0] > 0.2, "The coach approaches yellow above the old crawl speed");
            test.assertTrue(ctc.aspect(stop) == TrafficControl.Aspect.STOP && coach.trafficSpeed() == 0
                && gap >= 0.15 && gap < 0.17, "The coach brakes for the red ahead. Gap " + gap);
            coach.discard();
            parked.discard();
            test.succeed();
        });
    }

    static void cabDestination(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(11, 10, 11));
        CatenaryPowerGameTest.straightLine(level, root, -9, -1);
        RailwayGameTests.piece(level, root, TrackGeometry.Kind.TURNOUT_45, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, 5, 12);
        for (int i = 0; i < 9; i++)
            RailwayGameTests.piece(level, root.east(3 + i).south(5 + i), TrackGeometry.Kind.DIAGONAL, 14, true);
        var board = root.east(6);
        var stand = root.west();
        var home = root.north(4).west();
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        level.setBlockAndUpdate(home.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(home, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        ctc.pair(level, stand, tower, root, 0, 0, 0);
        var signal = TrafficSignal.bindings(level, home).getFirst();
        ctc.pair(level, home, tower, signal.rail(), signal.route(), signal.direction(), signal.distance());

        var start = RailwayGameTests.at(level, root.north(7));
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.north(7));
        engine.moveToRail(new RailNetwork.Position(start.rail(), start.distance(), -start.forward()));
        engine.supplies.setItem(0, new net.minecraft.world.item.ItemStack(Trainmod.DIESEL_BUCKET.get()));
        var driver = test.makeMockServerPlayerInLevel();
        driver.setPos(engine.position());
        test.assertTrue(driver.startRiding(engine), "The engineer boards the locomotive");
        RailwayGameTests.raiseThrottle(engine, driver, TrainControls.SPEED_STEPS);
        var target = new RailRouting.TrackDestination(root.east(7).south(9), 0);
        var common = new RailNetwork.Position(RailNetwork.railAt(level, root), 0.15, 1);
        test.assertTrue(RailRouting.find(level, common, List.of(target.goal(level))).path() != null,
            "The destination is reachable from the common stem with the points still normal");
        byte[] keys = {0};
        test.onEachTick(() -> engine.receiveControls(driver, keys[0]));

        test.runAtTickTime(5, () -> {
            var lined = RailRouting.lined(level, start, 32);
            test.assertTrue(ctc.reserveAhead(level, engine, lined).contains(ctc.device(home).id())
                && !level.getBlockState(root).getValue(BlockStateProperties.POWERED),
                "The locomotive starts with a reservation through the normal leg");
            engine.setTrackDestination(target);
        });
        test.runAtTickTime(14, () -> {
            test.assertTrue(level.getBlockState(root).getValue(BlockStateProperties.POWERED)
                && ctc.aspect(home) == TrafficControl.Aspect.DIVERGING && engine.trafficSpeed() == 0,
                "The parked cab replaces its normal route and requests the diverging signal in reverse");
            keys[0] = TrainControls.REVERSE;
        });
        test.runAtTickTime(99, () -> {
            test.assertTrue(engine.getX() > target.cell().getX() - 1 && engine.getZ() > target.cell().getZ() - 1,
                "Manual reverse reaches the selected branch through the CTC-lined turnout");
            keys[0] = 0;
        });
        test.runAtTickTime(110, () -> {
            driver.stopRiding();
            engine.discard();
            ctc.unpair(level, home);
            ctc.changeMode(tower);
            ctc.manualPoint(level, ctc.tower(tower.id()), ctc.device(stand));
            ctc.changeMode(ctc.tower(tower.id()));
            test.assertTrue(!level.getBlockState(root).getValue(BlockStateProperties.POWERED), "Reset to the normal leg for an unsignalled approach");
            var local = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.north(3));
            driver.setPos(local.position());
            test.assertTrue(driver.startRiding(local), "The engineer boards for the unsignalled approach");
            local.setDestination(station(test, target.cell(), "Work lead"));
            test.runAtTickTime(124, () -> {
                test.assertTrue(level.getBlockState(root).getValue(BlockStateProperties.POWERED) && local.approachingRail(root),
                    "A cab destination lines and holds a paired turnout before reaching any signal");
                local.discard();
                level.getServer().getPlayerList().remove(driver);
                test.succeed();
            });
        });
    }

    static void boreCabDestination(GameTestHelper test) {
        var level = test.getLevel();
        var remote = ChunkPos.containing(test.absolutePos(new BlockPos(0, 140, 0)).offset(3072, 0, 3072));
        var root = new BlockPos(remote.getMinBlockX() + 8, test.absolutePos(new BlockPos(0, 140, 0)).getY(), remote.getMinBlockZ());
        for (int step = 0; step < 8; step++) level.setChunkForced(remote.x(), remote.z() + step, true);
        for (int step = 1; step < 124; step++) RailwayGameTests.straight(level, root.south(step), 0);
        var ctc = TrafficControl.get(level);
        var tower = ctc.place(root.east(4));
        var home = root.south(11).west();
        var next = root.south(28).west();
        for (var signal : List.of(home, next)) {
            level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            test.assertTrue(ctc.pair(level, signal, tower, signal.east(), 0, 1, 0.5), "Pair the signals on the cab route");
        }
        var destination = root.south(115);
        var location = UUID.randomUUID();
        var locations = StationDestinations.get(level);
        locations.update(level, destination.west().above(), "Remote work lead", new Vec3(1, 0, 0), location, true);
        test.assertTrue(locations.cabById(location) != null && locations.cabById(location).trackLocation(),
            "Register the bore's named track destination");
        for (int step = 1; step < 8; step++) level.setChunkForced(remote.x(), remote.z() + step, false);

        var bore = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, root.south(5));
        var driver = test.makeMockServerPlayerInLevel();
        byte[] controls = {0};
        test.onEachTick(() -> bore.receiveControls(driver, controls[0]));
        test.startSequence()
            .thenWaitUntil(() -> test.assertTrue(!level.isLoaded(destination) && !level.isLoaded(root.south(73)),
                "Both the destination and an intermediate chunk unload"))
            .thenExecute(() -> {
                driver.setPos(bore.position());
                bore.supplies.setItem(TrainVehicle.BORE_FUEL_SLOT, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
                test.assertTrue(driver.startRiding(bore), "The engineer boards the tunnel bore");
                bore.setDestination(location);
            })
            .thenWaitUntil(() -> test.assertTrue(ctc.aspect(home) != TrafficControl.Aspect.STOP,
                "The parked bore's named destination loads the missing track and clears the automatic signal"))
            .thenExecute(() -> {
                test.assertTrue(level.isLoaded(destination) && level.isLoaded(root.south(73)) && bore.trafficSpeed() == 0,
                    "The cab gets permission while waiting for the driver's throttle");
                controls[0] = TrainControls.FORWARD;
            })
            .thenWaitUntil(() -> test.assertTrue(bore.passedSignal(ctc.device(home)) && ctc.aspect(home) == TrafficControl.Aspect.STOP,
                "The automatic signal returns to Stop when the bore passes"))
            .thenExecute(() -> {
                ctc.changeMode(tower);
                ctc.setManualSignal(level, ctc.tower(tower.id()), ctc.device(next), true);
            })
            .thenWaitUntil(() -> test.assertTrue(bore.passedSignal(ctc.device(next)) && ctc.aspect(next) == TrafficControl.Aspect.STOP
                && !ctc.manualSignalRequested(ctc.device(next)), "Passing a manually cleared signal also restores its lever to Stop"))
            .thenExecute(() -> {
                level.setChunkForced(remote.x(), remote.z(), false);
                bore.discard();
                level.getServer().getPlayerList().remove(driver);
            }).thenSucceed();
    }

    static void interlocking(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(12, 10, 13));
        CatenaryPowerGameTest.straightLine(level, root, -11, -1);
        RailwayGameTests.piece(level, root, TrackGeometry.Kind.TURNOUT_45, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, 5, 15);
        var board = root.east(5);
        var stand = root.west();
        var signalPos = root.north(3).west();
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        level.setBlockAndUpdate(signalPos.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(signalPos, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        var common = root.west(2);
        level.setBlockAndUpdate(common.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(common, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        var commonBindings = TrafficSignal.bindings(level, common);
        test.assertTrue(commonBindings.size() == 1, "Overlapping turnout routes offer one choice at their common approach");
        var binding = commonBindings.getFirst();
        var sharedSignal = new TrafficControl.Device(UUID.randomUUID(), common, tower.id(), binding.rail(),
            binding.route(), binding.direction(), binding.distance());
        test.assertTrue(RailNetwork.physicalRailsAt(level, root).stream().allMatch(rail ->
            !Double.isNaN(TrafficControl.facingDistance(level, sharedSignal, rail, binding.direction()))),
            "A signal at the common approach governs both turnout routes");
        var entry = TrafficSignal.bindings(level, signalPos).getFirst();
        ctc.pair(level, signalPos, tower, entry.rail(), entry.route(), entry.direction(), entry.distance());
        ctc.pair(level, stand, tower, RailwayBlocks.Stand.connection(level, stand).position(), 0, 0, 0);
        var signal = ctc.device(signalPos);
        var first = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.north(6));
        var second = RailwayGameTests.vehicle(level, TrainVehicle.Kind.ELECTRIC_SHUNTER, root.north(10));
        var shortPath = RailRouting.find(level, first.cursor(), new RailRouting.Key(root.south(5), 0), 0.5).path();
        var longPath = RailRouting.find(level, first.cursor(), new RailRouting.Key(root.south(10), 0), 0.5).path();
        var competing = RailRouting.find(level, second.cursor(), new RailRouting.Key(root.south(10), 0), 0.5).path();
        test.assertTrue(shortPath != null && longPath != null && competing != null,
            "The physical route traverses the turnout (short=" + (shortPath != null) + ", long=" + (longPath != null)
                + ", competing=" + (competing != null) + ", turnout=" + RailNetwork.physicalRailsAt(level, root).size()
                + ", entry=" + RailNetwork.railAt(level, root.north()) + ", exit=" + RailNetwork.railAt(level, root.south(5)) + ")");
        test.runAtTickTime(5, () -> {
            test.assertTrue(!ctc.authorize(level, first, signal, shortPath), "Short exit space cannot take the whole trolley");
            var exit = root.south(6).west();
            level.setBlockAndUpdate(exit.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(exit, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            var bindingAtExit = TrafficSignal.bindings(level, exit).getFirst();
            ctc.pair(level, exit, tower, bindingAtExit.rail(), bindingAtExit.route(), bindingAtExit.direction(), bindingAtExit.distance());
            var blocker = RailwayGameTests.vehicle(level, TrainVehicle.Kind.GONDOLA, root.south(8));
            test.assertTrue(!ctc.authorize(level, first, signal, longPath), "A red signal beyond the short exit holds the entry");
            blocker.discard();
            test.assertTrue(ctc.authorize(level, first, signal, longPath) && ctc.aspect(exit) != TrafficControl.Aspect.STOP,
                "The entry can clear when the following signal reserves enough room for the trolley");
            test.assertTrue(!ctc.authorize(level, second, signal, competing), "A second train cannot take the reserved route");
            first.moveToRail(RailwayGameTests.at(level, root.south(5)));
            ctc.changeMode(ctc.tower(tower.id()));
            ctc.manualPoint(level, ctc.tower(tower.id()), ctc.device(stand));
            test.assertTrue(!level.getBlockState(root).getValue(BlockStateProperties.POWERED),
                "Switching to Manual keeps the automatic interlock's turnout locked");
            test.assertTrue(ctc.cancelInterlock(ctc.tower(tower.id()), "signal:" + signalPos.asLong()),
                "The dispatcher can cancel an automatic interlock while in Manual");
            first.moveToRail(RailwayGameTests.at(level, root.south(13)));
        });
        test.runAtTickTime(14, () -> {
            ctc.manualPoint(level, ctc.tower(tower.id()), ctc.device(stand));
            test.assertTrue(level.getBlockState(root).getValue(BlockStateProperties.POWERED),
                "After cancellation the dispatcher can throw the turnout");
            first.discard();
            second.discard();
            test.succeed();
        });
    }

    static void trolleyConsist(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 2));
        CatenaryPowerGameTest.straightLine(level, root, 0, 27);
        var operator = test.makeMockServerPlayerInLevel();
        var trolley = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(20));
        TrainVehicle end = trolley;
        for (int i = 1; i <= 4; i++) {
            var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.OPEN_PASSENGER_CAR, root.south(20 - 4 * i));
            car.moveToRail(RailNetwork.advance(level, end.cursor(), -4));
            couple(operator, end, 1, car, 0);
            if (i <= 3) test.assertTrue(trolley.trailingConsist(level).size() == i, "The trolley accepts rear car " + i);
            end = car;
        }
        test.assertTrue(trolley.trailingConsist(level).size() == 3 && end.loadedTrain(level).size() == 1,
            "Adding a fourth car at the rear is rejected");
        var front = RailwayGameTests.vehicle(level, TrainVehicle.Kind.FLATCAR, root.south(24));
        couple(operator, trolley, 0, front, 1);
        test.assertTrue(trolley.coupledId(0) < 0, "The trolley's front stays clear");
        trolley.loadedTrain(level).forEach(TrainVehicle::discard);
        end.discard();
        front.discard();
        test.succeed();
    }

    static void trolleyCabHandoff(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 2));
        var turnout = root.south(18);
        CatenaryPowerGameTest.straightLine(level, root, 0, 17);
        RailwayGameTests.piece(level, turnout, TrackGeometry.Kind.TURNOUT_45, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, 23, 37);
        var board = root.east(5);
        var home = root.south(11).west();
        var exit = root.south(31).west();
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        for (var pos : List.of(home, exit)) {
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            var binding = TrafficSignal.bindings(level, pos).getFirst();
            ctc.pair(level, pos, tower, binding.rail(), binding.route(), binding.direction(), binding.distance());
        }
        var signal = ctc.device(home);
        var operator = test.makeMockServerPlayerInLevel();
        var front = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(9));
        var back = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(6));
        var reverse = back.cursor();
        back.moveToRail(new RailNetwork.Position(reverse.rail(), reverse.distance(), -reverse.forward()));
        couple(operator, front, 1, back, 1);
        test.assertTrue(front.trailingConsist(level).equals(List.of(back)), "Both outward-facing cabs are on the same train");

        var path = RailRouting.find(level, front.cursor(), new RailRouting.Key(root.south(35), 0), 0.5).path();
        var switchSpan = path.spans().stream().filter(span -> span.rail().root().equals(turnout)).findFirst().orElseThrow();
        var approaching = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(2));
        var approach = RailRouting.find(level, approaching.cursor(), new RailRouting.Key(root.south(35), 0), 0.5).path();
        test.assertTrue(ctc.authorize(level, back, signal, path), "The previously active cab can reserve the turnout");
        reverse = RailNetwork.advance(level, RailwayGameTests.at(level, root.south(11)), 0.25);
        front.moveToRail(RailNetwork.advance(level, reverse, front.kind.length));
        back.moveToRail(new RailNetwork.Position(reverse.rail(), reverse.distance(), -reverse.forward()));
        test.assertTrue(back.passedSignal(signal), "The reserved train has crossed the entry signal");
        test.runAtTickTime(8, () -> {
            test.assertTrue(ctc.aspect(home) == TrafficControl.Aspect.STOP, "The entry returns to stop after the train enters");
            test.assertTrue(ctc.authorize(level, front, signal, path) && ctc.alignLocal(level, front, switchSpan).isEmpty(),
                "A cab handoff keeps the entered authority and passes the already-lined turnout");
            test.assertTrue(!ctc.authorize(level, approaching, signal, approach) && !ctc.alignLocal(level, approaching, switchSpan).isEmpty(),
                "The same authority still holds a different train at the signal");
            front.discard();
            back.discard();
            approaching.discard();
            level.getServer().getPlayerList().remove(operator);
            test.succeed();
        });
    }

    static void trolleyTurnoutResume(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 10));
        RailwayGameTests.piece(level, root, TrackGeometry.Kind.TURNOUT_45_COMPACT, 4, false);
        for (int i = 1; i <= 12; i++) RailwayGameTests.straight(level, root.east(i), 4);
        var rail = RailNetwork.railAt(level, root);
        // The Forest Tower coach was saved just over the toe of the straight points, facing out of the turnout.
        var stopped = new RailNetwork.Position(rail, 0.6681695159486, -1);
        var destination = new RailRouting.Goal(new RailRouting.Key(root.east(10), 0), 0.5, 0);
        var path = RailRouting.findForService(level, stopped, List.of(destination)).path();
        test.assertTrue(path != null && path.spans().getFirst().rail().route() == rail.route(),
            "The coach resumes on the straight rail under its wheels when both turnout routes leave through the same port");

        var branch = RailRouting.physical(level, new RailRouting.Key(root, 1));
        var facingPoints = new RailNetwork.Position(rail, 0.25, 1);
        var branchGoal = new RailRouting.Goal(RailRouting.Key.of(branch), branch.path().length - 0.25, 1);
        var branchPath = RailRouting.findForService(level, facingPoints, List.of(branchGoal)).path();
        test.assertTrue(branchPath != null && branchPath.spans().getFirst().key().equals(branchGoal.rail()),
            "The common approach still offers the diverging route to its own exit");

        var towerPos = root.south(5);
        level.setBlockAndUpdate(towerPos, Trainmod.CTC_BOARD.get().defaultBlockState());
        var stand = root.south();
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(towerPos);
        test.assertTrue(ctc.pair(level, stand, tower, root, 0, 0, 0), "Pair the points to the tower");
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root);
        coach.moveToRail(stopped);
        test.assertTrue(ctc.alignLocal(level, coach, path.spans().getFirst()).isEmpty(), "The coach holds the straight alignment");

        var station = UUID.randomUUID();
        StationDestinations.get(level).update(level, root.east(10).south(2).above(), "Beyond the points", new Vec3(0, 0, -1), station);
        var service = new TrolleyOperation();
        service.install(new Timetable.Route(level.dimension().identifier(), List.of(station, UUID.randomUUID(), station)), 0);
        test.assertTrue(service.start(level, coach), "Resume the timetable from the saved turnout position");
        test.assertTrue(service.movement(level, coach, stopped, null, coach.kind.length).nextSpeed(0, true) > 0
            && !level.getBlockState(root).getValue(BlockStateProperties.POWERED),
            "The automatic driver can continue beyond the points without asking for a throw");
        service.stop(level, coach, "GameTest complete");
        coach.discard();
        test.succeed();
    }

    static void trolleyAlignmentRecovery(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(12, 10, 14));
        RailwayGameTests.piece(level, root, TrackGeometry.Kind.TURNOUT_45, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, -12, -1);
        CatenaryPowerGameTest.straightLine(level, root, 5, 15);
        var ctc = TrafficControl.get(level);
        var tower = ctc.place(root.west(4));
        var stand = root.west();
        var signal = root.north(8).west();
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        test.assertTrue(ctc.pair(level, stand, tower, root, 0, 0, 0)
            && ctc.pair(level, signal, tower, signal.east(), 0, 1, .5), "Pair the turnout and its approach signal");
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.north(11));
        var straight = RailRouting.find(level, coach.cursor(), new RailRouting.Key(root.south(14), 0), .5).path();
        test.assertTrue(straight != null && ctc.authorize(level, coach, ctc.device(signal), straight),
            "The coach reserves the straight alignment");
        var start = RailwayGameTests.at(level, root.north(4));
        coach.moveToRail(start);
        var branch = RailRouting.physical(level, new RailRouting.Key(root, 1));
        var goals = List.of(new RailRouting.Goal(RailRouting.Key.of(branch), branch.path().length - .2, 1));
        test.assertTrue(ctc.planService(level, coach, start, null, 1, false, goals, 0, List.of()).search().path() == null,
            "The coach's existing reservation prevents it selecting the branch");
        var parked = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root);
        test.assertTrue(ctc.recoverServiceAlignment(level, coach, start, null, 1, false, goals, 0) == null
            && ctc.signalInterlocked(signal), "Recovery keeps the reservation while another coach occupies the blades");
        parked.discard();
        var recovered = ctc.recoverServiceAlignment(level, coach, start, null, 1, false, goals, 0);
        test.assertTrue(recovered != null && !ctc.signalInterlocked(signal) && ctc.aspect(signal) == TrafficControl.Aspect.STOP,
            "A stopped coach can release its obsolete alignment once the points are clear and plan the new route");
        coach.discard();
        test.succeed();
    }

    static void manualInterlockedCoach(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 142, 12));
        var kind = TrackGeometry.Kind.TURNOUT_PARALLEL;
        RailwayGameTests.piece(level, root, kind, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, -11, -1);
        CatenaryPowerGameTest.straightLine(level, root.east(3), kind.parallelRun() + 1, kind.parallelRun() + 10);
        var ctc = TrafficControl.get(level);
        var original = ctc.place(root.west(4));
        var stand = root.west();
        var home = root.north(3).west();
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        level.setBlockAndUpdate(home.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(home, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        test.assertTrue(ctc.pair(level, stand, original, root, 0, 0, 0)
            && ctc.pair(level, home, original, home.east(), 0, 1, .5), "Pair the branch's turnout and entry signal");
        ctc.changeMode(original);
        var tower = ctc.tower(original.id());
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.north(8));
        var start = coach.cursor();
        var destination = station(test, root.east(3).south(kind.parallelRun() + 8), "Interlocked branch");
        var service = new TrolleyOperation();
        service.install(new Timetable.Route(level.dimension().identifier(), List.of(destination, UUID.randomUUID(), destination)), 0);
        test.assertTrue(service.start(level, coach), "Start scheduled service to the branch");
        test.assertTrue(service.movement(level, coach, start, null, coach.kind.length).nextSpeed(0, true) == 0
            && ctc.aspect(home) == TrafficControl.Aspect.STOP, "The coach waits for the dispatcher rather than selecting an unlined turnout");
        var snapshot = ctc.snapshot(level, tower);
        var branch = snapshot.edges().stream().filter(edge -> edge.spans().stream()
            .anyMatch(span -> span.rail().root().equals(root.east(3).south(kind.parallelRun() + 8)))).findFirst().orElseThrow();
        var consoleEdge = branch.forConsole();
        test.assertTrue(consoleEdge.spans().isEmpty() && consoleEdge.trains().isEmpty()
            && java.util.Arrays.equals(consoleEdge.trace(), branch.trace()), "The in-game board sends the trace without the routing data");
        var result = CtcInterlock.line(level, ctc, tower, new CtcInterlock.Selection(null, 0, coach.getUUID()),
            new CtcInterlock.Selection(CtcWebPanel.sectionId(snapshot, branch), .9, null), true, false,
            new TrafficBoardSurvey.RouteSurvey());
        test.assertTrue(result.accepted(), "Line the manual from-to interlock: " + result.message());
        test.runAtTickTime(15, () -> {
            test.assertTrue(service.movement(level, coach, start, null, coach.kind.length).nextSpeed(0, true) > 0
                && level.getBlockState(root).getValue(BlockStateProperties.POWERED), "The timetable follows the dispatcher's interlocked branch");
            var signal = ctc.device(home);
            var boundary = RailwayGameTests.at(level, signal.rail());
            var approaching = RailNetwork.advance(level, boundary, -coach.kind.length / 2 - .1);
            test.assertTrue(!ctc.wouldPassStop(level, coach, approaching, .2, coach.kind.length / 2),
                "The cleared entry allows the assigned train to cross");
            test.assertTrue(ctc.cancelInterlock(tower, ctc.interlocks(level, tower).getFirst().id())
                && ctc.wouldPassStop(level, coach, approaching, .2, coach.kind.length / 2),
                "Cancellation puts the entry at Stop and the train's final movement check blocks crossing");
            service.stop(level, coach, "GameTest complete");
            coach.discard();
            test.succeed();
        });
    }

    static void trolleyReverseRoute(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 10, 12));
        var kind = TrackGeometry.Kind.TURNOUT_PARALLEL;
        RailwayGameTests.piece(level, root, kind, 0, true);
        int end = kind.parallelRun();
        CatenaryPowerGameTest.straightLine(level, root, -12, -1);
        CatenaryPowerGameTest.straightLine(level, root, end + 1, end + 12);
        CatenaryPowerGameTest.straightLine(level, root.east(3), end + 1, end + 12);

        var ctc = TrafficControl.get(level);
        var board = root.west(5);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var tower = ctc.towerAt(board);
        var stand = root.west();
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        test.assertTrue(ctc.pair(level, stand, tower, root, 0, 0, 0), "Pair the turnout for both timetable directions");
        var inbound = root.south(end + 5).east();
        var arrivalExit = root.north(10).east();
        var outbound = root.north(3).west();
        var departureExit = root.east(2).south(end + 10);
        for (var pos : List.of(inbound, arrivalExit, outbound, departureExit)) {
            var face = pos.equals(inbound) || pos.equals(arrivalExit) ? Direction.SOUTH : Direction.NORTH;
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Trainmod.SEARCHLIGHT.get().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, face));
            var binding = TrafficSignal.bindings(level, pos).getFirst();
            test.assertTrue(ctc.pair(level, pos, tower, binding.rail(), binding.route(), binding.direction(), binding.distance()),
                "Pair the signals on both sides of the turnout");
        }

        var approach = root.south(end + 8);
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, approach);
        var cursor = coach.cursor();
        var inboundPath = RailRouting.find(level, new RailNetwork.Position(cursor.rail(), cursor.distance(), -1),
            new RailRouting.Key(root.north(11), 0), 0.5).path();
        var returnStart = RailwayGameTests.at(level, root.north(5));
        var outboundPath = RailRouting.find(level, returnStart, new RailRouting.Key(root.east(3).south(end + 11), 0), 0.5).path();
        test.assertTrue(inboundPath != null && outboundPath != null, "The fixture connects the straight arrival and diverging return");
        var home = ctc.device(inbound);
        var departure = ctc.device(outbound);
        test.assertTrue(ctc.authorize(level, coach, home, inboundPath), "The arrival reserves the straight route");
        coach.moveToRail(new RailNetwork.Position(RailNetwork.railAt(level, inbound.west()), 0.25, -1));
        test.runAtTickTime(8, () -> {
            test.assertTrue(ctc.aspect(inbound) == TrafficControl.Aspect.STOP, "The coach has entered the arrival block");
            var state = level.getBlockState(root);
            var panel = ((TrackBlock.Turnout) state.getBlock()).panel(state);
            var movingRail = new RailNetwork.Position(RailNetwork.railAt(level, root), panel.first().distance(0.5), 1);
            coach.moveToRail(RailNetwork.advance(level, movingRail, -VehicleModels.frontAxle(coach.kind)));
            test.assertTrue(!ctc.authorize(level, coach, departure, outboundPath)
                && ctc.signalHold(level, coach, departure).contains("Turnout occupied"), "The return signal stays red while a wheel is on the points");

            coach.moveToRail(returnStart);
            test.assertTrue(ctc.authorize(level, coach, departure, outboundPath)
                && level.getBlockState(root).getValue(BlockStateProperties.POWERED),
                "The same train can line the crossover branch when its wheels have cleared the points");
            var other = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, approach);
            test.assertTrue(!ctc.authorize(level, other, home, inboundPath),
                "The occupied arrival block remains reserved after the switch alignment changes");
            coach.discard();
            other.discard();
            test.succeed();
        });
    }

    static void trolleySwitchback(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 10));
        var kind = TrackGeometry.Kind.TURNOUT_PARALLEL;
        RailwayGameTests.piece(level, root, kind, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, -9, -1);
        CatenaryPowerGameTest.straightLine(level, root, 9, 20);
        CatenaryPowerGameTest.straightLine(level, root.east(3), 9, 19);
        CatenaryPowerGameTest.gantry(level, root.north(8));
        CatenaryPowerGameTest.gantry(level, root.north());
        CatenaryPowerGameTest.gantry(level, root.south(4));
        CatenaryPowerGameTest.gantry(level, root.south(16));
        CatenaryPowerGameTest.gantry(level, root.east(3).south(10));
        CatenaryPowerGameTest.gantry(level, root.east(3).south(16));
        CatenaryPowerGameTest.installBank(level, root.north(5).west(3), Direction.EAST).energy.set(16000);
        var stand = root.west();
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        var board = root.west(5);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var traffic = TrafficControl.get(level);
        traffic.pair(level, stand, traffic.towerAt(board), root, 0, 0, 0);

        var front = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(13));
        var cursor = front.cursor();
        front.moveToRail(new RailNetwork.Position(cursor.rail(), cursor.distance(), -1));
        var back = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(16));
        var operator = test.makeMockServerPlayerInLevel();
        couple(operator, front, 1, back, 1);
        test.assertTrue(front.trailingConsist(level).equals(List.of(back)), "Couple outward-facing cabs on the arrival leg");

        var destination = root.east(3).south(14);
        var goal = new RailRouting.Goal(new RailRouting.Key(destination, 0), 0.5, 0);
        test.assertTrue(RailRouting.findForService(level, front.cursor(), List.of(goal)).path() == null
            && RailRouting.findForService(level, back.cursor(), List.of(goal)).path() == null, "Neither initial cab has a direct route");
        var plan = RailRouting.findWithReversal(level, front.cursor(), List.of(goal), 2 * front.kind.length, front.kind.length);
        test.assertTrue(plan.path() != null && plan.afterReversal() != null,
            "The route clears the common lead before returning through the diverging points");
        test.assertTrue(RailRouting.findWithReversal(level, front.cursor(), List.of(goal), 4 * front.kind.length, front.kind.length).path() == null,
            "The same lead cannot reverse a train that would foul the points");

        operator.setItemInHand(InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
        var station = station(test, destination, "Branch station");
        front.installService(new Timetable.Route(level.dimension().identifier(), List.of(station, UUID.randomUUID(), station)), 0);
        clickLever(front, operator);
        boolean[] changed = {false};
        test.onEachTick(() -> {
            if (changed[0] || back.getPassengers().stream().noneMatch(entity -> entity.entityTags().contains("trainmod_trolley_driver"))) return;
            test.assertTrue(front.trafficSpeed() == 0 && back.getZ() + back.kind.length / 2 < root.getZ(),
                "The driver changes ends only after stopping with the whole train clear of the turnout");
            changed[0] = true;
        });
        test.succeedWhen(() -> {
            test.assertTrue(changed[0] && Math.abs(back.getZ() - (destination.getZ() + 0.5)) < 0.01
                && Math.abs(back.getX() - (destination.getX() + 0.5)) < 0.01 && front.trafficSpeed() == 0,
                "The same timetable reaches its station after the reversal. " + front.trolleyDriverStatus() + " at " + back.position());
            front.discard();
            back.discard();
            level.getServer().getPlayerList().remove(operator);
        });
    }

    static void trolleyStoppedTrainClearance(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 4));
        CatenaryPowerGameTest.straightLine(level, root, 0, 42);
        CatenaryPowerGameTest.gantry(level, root);
        CatenaryPowerGameTest.gantry(level, root.south(14));
        CatenaryPowerGameTest.gantry(level, root.south(26));
        CatenaryPowerGameTest.installBank(level, root.south(4).west(3), Direction.EAST).energy.set(8000);
        var board = root.east(4);
        var signal = root.south(5).west();
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var binding = TrafficSignal.bindings(level, signal).getFirst();
        ctc.pair(level, signal, ctc.towerAt(board), binding.rail(), binding.route(), binding.direction(), binding.distance());
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(2));
        var parked = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(13));
        var stop = root.south(20);
        var path = RailRouting.find(level, coach.cursor(), new RailRouting.Key(stop, 0), 0.5).path();
        test.assertTrue(path != null && !ctc.authorize(level, coach, ctc.device(signal), path)
            && ctc.signalHold(level, coach, ctc.device(signal)).contains("Track occupied"),
            "The last signal holds a train when the known station lead ahead is occupied");

        level.removeBlock(signal, false);
        var terminal = station(test, stop, "Busy terminal");
        coach.installService(new Timetable.Route(level.dimension().identifier(), List.of(terminal, UUID.randomUUID(), terminal)), 0);
        clickLever(coach, test.makeMockPlayer(GameType.SURVIVAL));
        double[] previousSpeed = {0};
        test.onEachTick(() -> {
            double speed = coach.trafficSpeed();
            test.assertTrue(speed - previousSpeed[0] > -0.0047, "The MP26E uses gradual service braking for a parked train");
            previousSpeed[0] = speed;
        });
        test.runAtTickTime(135, () -> {
            double gap = parked.getZ() - coach.getZ() - (parked.kind.length + coach.kind.length) / 2;
            test.assertTrue(coach.trolleyRunning() && coach.trafficSpeed() == 0 && gap >= 0.49 && gap < 1,
                "The automatic coach stops with clearance from the parked train even on unsignalled track. Gap " + gap);
            coach.discard();
            parked.discard();
            test.succeed();
        });
    }

    static void unavailableStation(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 4));
        CatenaryPowerGameTest.straightLine(level, root, 0, 14);
        CatenaryPowerGameTest.straightLine(level, root.east(9), 0, 14);
        var trolley = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(5));
        var operator = test.makeMockPlayer(GameType.SURVIVAL);
        UUID first = station(test, root.south(5), "First");
        UUID last = station(test, root.east(9).south(11), "Isolated");
        trolley.installService(new Timetable.Route(level.dimension().identifier(), List.of(first, last)), 0);
        clickLever(trolley, operator);
        test.runAtTickTime(340, () -> {
            test.assertTrue(!trolley.trolleyRunning() && trolley.getZ() == RailwayGameTests.at(level, root.south(5)).point().z,
                "An unreachable destination ends the service at its last station");
            trolley.discard();
            test.succeed();
        });
    }

    static void replacedTimetableStation(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 4));
        CatenaryPowerGameTest.straightLine(level, root, 0, 22);
        var trolley = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(5));
        var operator = test.makeMockPlayer(GameType.SURVIVAL);
        var first = station(test, root.south(5), "Start");
        var destination = root.south(15);
        var original = station(test, destination, "East Terminal");
        var dimension = level.dimension().identifier();
        trolley.installService(new Timetable.Route(dimension, List.of(first, original, first), true, "Cedar Local"), 0);

        StationDestinations.get(level).remove(destination.west(2).above());
        var replacement = station(test, destination, "East Terminal");
        clickLever(trolley, operator);
        test.runAtTickTime(320, () -> {
            test.assertTrue(!trolley.trolleyRunning()
                && trolley.trolleyDriverStatus().equals("Cedar Local stop 2 is missing. Reinstall the updated timetable."),
                "A station with the same name does not satisfy the old timetable entry, and the driver identifies the missing stop");
            clickLever(trolley, operator);
            trolley.installService(new Timetable.Route(dimension, List.of(first, replacement, first), true, "Cedar Local"), 0);
            clickLever(trolley, operator);
        });
        test.runAtTickTime(335, () -> {
            test.assertTrue(trolley.trolleyRunning() && trolley.nextTimetableStop().orElseThrow().getString().equals("East Terminal"),
                "Reinstalling the timetable with the current station ID restores the next stop");
            trolley.discard();
            test.succeed();
        });
    }

    static void recoverTimetable(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 4));
        CatenaryPowerGameTest.straightLine(level, root, 0, 25);
        var first = station(test, root.south(6), "First");
        var repairedStop = station(test, root.south(19), "Repaired stop");
        var dimension = level.dimension().identifier();
        var stale = new Timetable.Route(dimension, List.of(first, UUID.randomUUID(), first), true, "Cedar Local");
        var repaired = new Timetable.Route(dimension, List.of(first, repairedStop, first), true, "Cedar Local");
        var front = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(6));
        var back = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(3));
        var reverse = back.cursor();
        back.moveToRail(new RailNetwork.Position(reverse.rail(), reverse.distance(), -reverse.forward()));
        front.installService(stale, 0);
        back.installService(repaired, 0);
        var output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
            net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
        front.addAdditionalSaveData(output);
        output.putInt("NextStop", 1);
        front.readAdditionalSaveData(net.minecraft.world.level.storage.TagValueInput.create(
            net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        var operator = test.makeMockServerPlayerInLevel();
        couple(operator, front, 1, back, 1);
        test.assertTrue(front.trailingConsist(level).contains(back), "Both copies are on the same consist");
        operator.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        clickLever(front, operator);
        test.runAtTickTime(18, () -> {
            test.assertTrue(front.trolleyRunning() && repaired.equals(front.installedTimetable())
                && front.nextTimetableStop().orElseThrow().getString().equals("Repaired stop"),
                "A matching copy on the other cab repairs a stale station ID and resumes at the saved stop. "
                    + front.trolleyDriverStatus());
            clickLever(front, operator);
            front.installService(repaired, 1);
            test.assertTrue(front.installedTimetable().equals(back.installedTimetable())
                && back.installedTimetable().stops().getFirst().equals(repairedStop),
                "Installing from either cab updates the whole coupled timetable");
            front.discard();
            back.discard();
            level.getServer().getPlayerList().remove(operator);
            test.succeed();
        });
    }

    static void headOnMeet(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 22, 3));
        var end = root.south(35);
        var kind = TrackGeometry.Kind.TURNOUT_PARALLEL;
        RailwayGameTests.piece(level, root, kind, 0, false);
        RailwayGameTests.piece(level, end, kind, 8, true);
        CatenaryPowerGameTest.straightLine(level, root, -20, -1);
        CatenaryPowerGameTest.straightLine(level, root, 9, 26);
        CatenaryPowerGameTest.straightLine(level, root.west(3), 9, 26);
        CatenaryPowerGameTest.straightLine(level, root, 36, 69);
        var ctc = TrafficControl.get(level);
        var board = root.east(5);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var tower = ctc.towerAt(board);
        for (var point : List.of(root, end)) {
            var stand = point.east();
            level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
            test.assertTrue(ctc.pair(level, stand, tower, point, 0, 0, 0), "Pair each passing-track switch");
        }

        var southStop = root.south(65);
        var northStop = root.north(15);
        var south = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(43));
        var north = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(51));
        var reverse = north.cursor();
        north.moveToRail(new RailNetwork.Position(reverse.rail(), reverse.distance(), -reverse.forward()));
        var operator = test.makeMockPlayer(GameType.SURVIVAL);
        var southId = station(test, southStop, "South terminal");
        var northId = station(test, northStop, "North terminal");
        var dimension = level.dimension().identifier();
        var southRoute = new Timetable.Route(dimension, List.of(southId, southId), false, "Southbound");
        var northRoute = new Timetable.Route(dimension, List.of(northId, northId), false, "Northbound");
        south.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        north.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        south.installService(southRoute, 0);
        north.installService(northRoute, 0);
        south.toggleTrolley(level, operator);
        north.toggleTrolley(level, operator);
        boolean[] usedSiding = {false};
        test.onEachTick(() -> {
            if (south.getX() < root.getX() - 1) usedSiding[0] = true;
        });
        test.succeedWhen(() -> {
            test.assertTrue(usedSiding[0]
                && south.position().distanceToSqr(TrackGeometry.origin(southStop)) < 0.0001
                && north.position().distanceToSqr(TrackGeometry.origin(northStop)) < 0.0001,
                "The southbound backs into the passing track and both trains resume their timetables. "
                    + south.trolleyDriverStatus() + " / " + north.trolleyDriverStatus()
                    + " at " + south.position() + " / " + north.position());
            south.discard();
            north.discard();
        });
    }

    static void trolleyPassingTrack(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 105, 9));
        var forced = new java.util.HashSet<net.minecraft.world.level.ChunkPos>();
        for (int offset = -120; offset <= 48; offset++) {
            var chunk = net.minecraft.world.level.ChunkPos.containing(root.south(offset));
            if (level.setChunkForced(chunk.x(), chunk.z(), true)) forced.add(chunk);
        }
        var turnout = root.south(35);
        var kind = TrackGeometry.Kind.TURNOUT_PARALLEL;
        RailwayGameTests.piece(level, root, kind, 0, false);
        RailwayGameTests.piece(level, turnout, kind, 8, true);
        CatenaryPowerGameTest.straightLine(level, root, -120, -1);
        CatenaryPowerGameTest.straightLine(level, root, 9, 26);
        CatenaryPowerGameTest.straightLine(level, root.west(3), 9, 26);
        CatenaryPowerGameTest.straightLine(level, root, 36, 46);
        var ctc = TrafficControl.get(level);
        var board = turnout.east(4);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var tower = ctc.towerAt(board);
        for (var point : List.of(root, turnout)) {
            var stand = point.east();
            level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
            test.assertTrue(ctc.pair(level, stand, tower, point, 0, 0, 0), "The tower controls the two ends of the passing track");
        }
        var departure = root.south(39).east();
        var opposing = root.south(14).west();
        for (var pos : List.of(departure, root.south(18).east(), root.west(4).south(18), root.north(11).east(),
            opposing, root.south(24).west())) {
            int travel = pos.equals(opposing) || pos.equals(root.south(24).west()) ? 1 : -1;
            var rail = pos.getX() > root.getX() ? pos.west() : pos.east();
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Trainmod.SEARCHLIGHT.get().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, travel > 0 ? Direction.NORTH : Direction.SOUTH));
            test.assertTrue(ctc.pair(level, pos, tower, rail, 0, travel, 0.5), "Pair each signal to the running rail");
        }
        var destination = root.north(113);
        var station = station(test, destination, "Past the passing track");
        var parkedFartherAhead = RailwayGameTests.vehicle(level, TrainVehicle.Kind.OPEN_PASSENGER_CAR, root.north(83));
        var frank = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(12));
        var walter = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(43));
        var start = walter.cursor();
        walter.moveToRail(new RailNetwork.Position(start.rail(), start.distance(), -1));
        test.runAtTickTime(8, () -> {
            var frankPath = RailRouting.find(level, frank.cursor(), new RailRouting.Key(root.south(24), 0), 0.5).path();
            test.assertTrue(frankPath != null && ctc.authorize(level, frank, ctc.device(opposing), frankPath),
                "The stopped opposing train holds its main-track block");
            var signal = ctc.device(opposing);
            frank.moveToRail(RailwayGameTests.at(level, signal.rail()));
            test.assertTrue(frank.passedSignal(signal) && ctc.authorize(level, frank, signal, frankPath),
                "Frank has entered his block");
            frank.moveToRail(RailwayGameTests.at(level, root.south(21)));
            var goal = new RailRouting.Goal(new RailRouting.Key(destination, 0), 0.5, 0);
            var direct = RailRouting.findForService(level, walter.cursor(), List.of(goal)).path();
            test.assertTrue(direct != null && direct.spans().stream().anyMatch(span -> span.rail().root().equals(turnout) && span.rail().route() == 0),
                "The shortest route runs toward Frank on the main track");
            var preferred = RailRouting.findForService(level, walter.cursor(), List.of(goal), ctc.occupiedRoutes(level, walter)).path();
            test.assertTrue(preferred != null
                && preferred.spans().stream().anyMatch(span -> span.rail().root().equals(turnout) && span.rail().route() == 1),
                "The preferred route takes the alternate track around Frank");
            walter.installService(new Timetable.Route(level.dimension().identifier(), List.of(station)), 0);
            clickLever(walter, test.makeMockPlayer(GameType.SURVIVAL));
        });
        test.runAtTickTime(20, () -> {
            try {
                walter.tick();
                test.assertTrue(ctc.aspect(departure) == TrafficControl.Aspect.DIVERGING
                    && level.getBlockState(turnout).getValue(BlockStateProperties.POWERED),
                    "Walter gets the passing track with another car farther along the route. "
                        + ctc.signalHold(level, walter, ctc.device(departure)) + ". Driver: " + walter.trolleyDriverStatus());
                test.succeed();
            } finally {
                frank.discard();
                walter.discard();
                parkedFartherAhead.discard();
                forced.forEach(chunk -> level.setChunkForced(chunk.x(), chunk.z(), false));
            }
        });
    }

    private static void couple(net.minecraft.server.level.ServerPlayer player, TrainVehicle first, int firstEnd,
                               TrainVehicle second, int secondEnd) {
        player.setItemInHand(InteractionHand.MAIN_HAND, new net.minecraft.world.item.ItemStack(Trainmod.COUPLER.get()));
        player.setPos(first.position().add(1, 0, 0));
        first.interact(player, InteractionHand.MAIN_HAND, first.couplerOffset(firstEnd, first.getYRot(), 0, 0));
        if (first.coupledId(firstEnd) != second.getId()) {
            player.setPos(second.position().add(1, 0, 0));
            second.interact(player, InteractionHand.MAIN_HAND, second.couplerOffset(secondEnd, second.getYRot(), 0, 0));
        }
    }

    static void signalMasts(GameTestHelper test) {
        var level = test.getLevel();
        var rail = test.absolutePos(new BlockPos(11, 10, 12));
        RailwayGameTests.piece(level, rail, TrackGeometry.Kind.DIAGONAL, 14, true);
        BlockPos base = rail.west().south();
        level.setBlockAndUpdate(base.below(), Blocks.STONE.defaultBlockState());
        var player = test.makeMockServerPlayerInLevel();
        player.setYRot(-45);
        player.setItemInHand(InteractionHand.MAIN_HAND, new net.minecraft.world.item.ItemStack(Trainmod.SEARCHLIGHT.get()));
        var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(base.below()).add(0, 0.5, 0),
            Direction.UP, base.below(), false);
        player.getMainHandItem().useOn(new net.minecraft.world.item.context.UseOnContext(player, InteractionHand.MAIN_HAND, hit));

        var state = level.getBlockState(base);
        test.assertTrue(state.is(Trainmod.SEARCHLIGHT) && state.getValue(TrafficSignal.DIAGONAL),
            "The signal item snaps to the player's diagonal heading");
        test.assertTrue(TrafficSignal.bindings(level, base).stream().anyMatch(binding -> binding.rail().equals(rail)),
            "A 45-degree signal can govern a diagonal running rail");
        for (int part = 0; part <= 2; part++) {
            var segment = level.getBlockState(base.above(part));
            test.assertTrue(segment.is(Trainmod.SEARCHLIGHT) && segment.getValue(TrafficSignal.SEGMENT) == part,
                "Ground signal uses three occupied blocks");
        }
        level.removeBlock(base.above(2), false);
        test.assertTrue(level.getBlockState(base).isAir() && level.getBlockState(base.above()).isAir(),
            "Breaking the signal head removes the complete mast");
        level.getServer().getPlayerList().remove(player);
        test.succeed();
    }

    static void crossoverSignals(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 10, 3));
        var kind = TrackGeometry.Kind.SCISSORS_MEDIUM;
        RailwayGameTests.piece(level, root, kind, 0, true);
        int end = kind.scissorsRun();
        CatenaryPowerGameTest.straightLine(level, root, end + 1, end + 6);
        CatenaryPowerGameTest.straightLine(level, root.east(3), end + 1, end + 6);
        var towerPos = root.west(4);
        level.setBlockAndUpdate(towerPos, Trainmod.CTC_BOARD.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(towerPos);
        var player = test.makeMockServerPlayerInLevel();
        player.setYRot(0);
        var crossoverExit = root.east(4).south(end).above(4);
        var oppositeOffset = root.east(2).south(end + 2).above(4);
        var groundMast = root.west().south(end + 2);
        for (var pos : List.of(crossoverExit, oppositeOffset, groundMast)) {
            var mount = pos.equals(groundMast) ? Direction.UP : Direction.DOWN;
            var support = pos.relative(mount.getOpposite());
            level.setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
            player.setItemInHand(InteractionHand.MAIN_HAND, new net.minecraft.world.item.ItemStack(Trainmod.SEARCHLIGHT.get()));
            var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(support).add(0, mount.getStepY() * 0.5, 0),
                mount, support, false);
            player.getMainHandItem().useOn(new net.minecraft.world.item.context.UseOnContext(player, InteractionHand.MAIN_HAND, hit));
            test.assertTrue(level.getBlockState(pos).is(Trainmod.SEARCHLIGHT)
                && level.getBlockState(pos).getValue(BlockStateProperties.HANGING) == (mount == Direction.DOWN),
                "Place the signal from its item on the crossover exit or approach");

            var expectedRail = pos.equals(crossoverExit) ? root
                : root.east(pos.equals(groundMast) ? 0 : 3).south(end + 2);
            var bindings = TrafficSignal.bindings(level, pos);
            test.assertTrue(bindings.size() == 1 && bindings.getFirst().rail().equals(expectedRail),
                "The signal binds to its running rail beyond the points, including from either ceiling offset");
            var binding = bindings.getFirst();
            test.assertTrue(ctc.pair(level, pos, tower, binding.rail(), binding.route(), binding.direction(), binding.distance()),
                "Pair the exit signal to the tower");
        }

        var straight = RailRouting.physical(level, new RailRouting.Key(root, 1));
        var crossover = RailRouting.physical(level, new RailRouting.Key(root, 2));
        for (var rail : List.of(straight, crossover)) {
            var span = new RailRouting.Span(rail, 0, rail.path().length, 1);
            test.assertTrue(ctc.encounters(level, span).stream().anyMatch(hit -> hit.device().pos().equals(crossoverExit)),
                "The shared exit signal governs both lined routes to that track");
        }
        ctc.changeMode(tower);
        tower = ctc.tower(tower.id());
        var exit = ctc.device(crossoverExit);
        ctc.manualSignal(level, tower, exit);
        test.assertTrue(ctc.aspect(crossoverExit) == TrafficControl.Aspect.CLEAR,
            "Manual dispatch clears the shared exit when the points are straight");
        ctc.manualSignal(level, tower, exit);
        for (var point : TrafficControl.points(level, crossover).keySet()) {
            level.setBlock(point, level.getBlockState(point).setValue(BlockStateProperties.POWERED, true), 0);
        }
        ctc.manualSignal(level, tower, exit);
        test.assertTrue(ctc.aspect(crossoverExit) == TrafficControl.Aspect.CLEAR,
            "Manual dispatch clears the same exit when the points are lined for the crossover");
        level.getServer().getPlayerList().remove(player);
        test.succeed();
    }

    static void crossoverBoundary(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 4));
        int end = TrackGeometry.Kind.SCISSORS_MEDIUM.scissorsRun();
        RailwayGameTests.piece(level, root, TrackGeometry.Kind.SCISSORS_MEDIUM, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, -5, -1);
        CatenaryPowerGameTest.straightLine(level, root, end + 1, end + 10);
        CatenaryPowerGameTest.straightLine(level, root.east(3), end + 1, end + 10);
        var board = root.west(5);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        var mast = root.south().west();
        level.setBlockAndUpdate(mast.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(mast, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        var binding = TrafficSignal.bindings(level, mast).getFirst();
        test.assertTrue(binding.rail().equals(root) && ctc.pair(level, mast, tower, binding.rail(), binding.route(), binding.direction(), binding.distance()),
            "Pair the signal one block into the crossover, before the moving points");
        var home = ctc.device(mast);
        var straight = RailRouting.physical(level, new RailRouting.Key(root, 0));
        var branch = RailRouting.physical(level, new RailRouting.Key(root, 2));
        for (var point : TrafficControl.points(level, branch).keySet()) {
            var stand = point.relative(point.getX() == root.getX() ? Direction.WEST : Direction.EAST);
            level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
            ctc.pair(level, stand, tower, point, 0, 0, 0);
        }
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.north());
        var block = List.of(RailOccupancy.range(level, straight, binding.distance(), straight.path().length));
        var alternate = List.of(RailOccupancy.range(level, branch, binding.distance(), branch.path().length));
        test.assertTrue(RailOccupancy.train(level, coach).stream().anyMatch(range -> range.root().equals(root))
            && !RailOccupancy.intersects(level, block, RailOccupancy.train(level, coach))
            && !RailOccupancy.intersects(level, alternate, RailOccupancy.train(level, coach)),
            "The coach is already on the crossover piece but its nose is before the signal on either route");
        coach.moveToRail(new RailNetwork.Position(straight, 0.6, 1));
        test.assertTrue(coach.passedSignal(home), "The coach has crossed the physical signal location");
        test.assertTrue(RailOccupancy.intersects(level, block, RailOccupancy.train(level, coach)),
            "The block becomes occupied when the nose crosses the signal on the same piece");
        coach.moveToRail(RailwayGameTests.at(level, root.north()));
        var through = RailRouting.find(level, coach.cursor(), new RailRouting.Key(root.south(end + 8), 0), 0.5).path();
        var cross = RailRouting.find(level, coach.cursor(), new RailRouting.Key(root.east(3).south(end + 8), 0), 0.5).path();
        test.assertTrue(ctc.authorize(level, coach, home, through) && !ctc.authorize(level, coach, home, cross),
            "A request cannot silently replace an active interlock");
        test.assertTrue(ctc.cancelInterlock(tower, "signal:" + home.pos().asLong()) && ctc.aspect(home.pos()) == TrafficControl.Aspect.STOP
            && !ctc.authorize(level, coach, home, cross), "Cancelling holds the cleared signal at Stop");
        ctc.resumeCancelled(tower);
        test.assertTrue(ctc.authorize(level, coach, home, cross), "The dispatcher can resume automatic requests after cancellation");
        coach.discard();
        test.succeed();
    }

    static void southWyeSignalPairing(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(12, 10, 4));
        var kind = TrackGeometry.Kind.SCISSORS_MEDIUM;
        RailwayGameTests.piece(level, root, kind, 0, false);
        int end = kind.scissorsRun();
        for (var lane : List.of(root, root.west(3))) {
            CatenaryPowerGameTest.straightLine(level, lane, -3, -1);
            CatenaryPowerGameTest.straightLine(level, lane, end + 1, end + 3);
        }
        var board = root.east(5);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);

        for (var face : List.of(Direction.NORTH, Direction.SOUTH)) {
            var crossSection = face == Direction.NORTH ? root : root.south(end);
            int travel = face == Direction.NORTH ? 1 : -1;
            for (int route = 0; route <= 1; route++) {
                var pos = route == 0 ? crossSection.east() : crossSection.west(4);
                level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(pos, Trainmod.POSITION_SIGNAL.get().defaultBlockState()
                    .setValue(BlockStateProperties.HORIZONTAL_FACING, face));
                var bindings = TrafficSignal.bindings(level, pos);
                test.assertTrue(bindings.size() == 1, "Each outside mast offers a single track at the crossover");
                var binding = bindings.getFirst();
                test.assertTrue(binding.rail().equals(root) && binding.route() == route && binding.direction() == travel,
                    "The mast faces into the crossover and governs the adjacent running rail");
                test.assertTrue(ctc.pair(level, pos, tower, binding.rail(), binding.route(), binding.direction(), binding.distance()),
                    "The tower accepts all four South Wye signal placements");
            }
        }
        test.succeed();
    }

    static void crossoverRelease(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 10, 11));
        var kind = TrackGeometry.Kind.SCISSORS;
        int end = kind.scissorsRun();
        RailwayGameTests.piece(level, root, kind, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, -9, -1);
        CatenaryPowerGameTest.straightLine(level, root, end + 1, end + 17);
        CatenaryPowerGameTest.straightLine(level, root.east(3), end + 1, end + 17);
        var board = root.west(5);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        var points = new java.util.HashSet<BlockPos>();
        for (var rail : RailNetwork.physicalRailsAt(level, root)) points.addAll(TrafficControl.points(level, rail).keySet());
        for (var point : points) {
            var stand = point.relative(point.getX() == root.getX() ? Direction.WEST : Direction.EAST);
            level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
            test.assertTrue(ctc.pair(level, stand, tower, point, 0, 0, 0), "Pair all four sets of points");
        }
        var home = root.north(4).west();
        for (var pos : List.of(home, root.west().south(end + 15), root.east(4).south(end + 15))) {
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            var binding = TrafficSignal.bindings(level, pos).getFirst();
            test.assertTrue(ctc.pair(level, pos, tower, binding.rail(), binding.route(), binding.direction(), binding.distance()),
                "Pair the entry and both exit signals");
        }
        var first = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.north(7));
        var straightGoal = new RailRouting.Key(root.south(end + 16), 0);
        var crossingGoal = new RailRouting.Key(root.east(3).south(end + 16), 0);
        var signal = ctc.device(home);
        var through = RailRouting.find(level, first.cursor(), straightGoal, 0.5).path();
        test.assertTrue(through != null && ctc.authorize(level, first, signal, through), "The first train takes the straight route");
        first.moveToRail(RailwayGameTests.at(level, signal.rail()));
        test.assertTrue(first.passedSignal(signal) && ctc.authorize(level, first, signal, through), "The first train has entered the block");
        first.moveToRail(RailwayGameTests.at(level, root.south(end + 1)));
        var next = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.north(7));
        var cross = RailRouting.find(level, next.cursor(), crossingGoal, 0.5).path();
        test.assertTrue(cross != null, "The second train can use the crossover to the other exit");
        test.runAtTickTime(8, () -> {
            test.assertTrue(!ctc.authorize(level, next, signal, cross), "The first train's tail still holds the crossover");
            first.moveToRail(RailwayGameTests.at(level, root.south(end + 6)));
        });
        test.runAtTickTime(16, () -> {
            try {
                test.assertTrue(!ctc.authorize(level, next, signal, cross),
                    "The crossover stays locked while the first train remains inside its interlock");
                test.assertTrue(ctc.cancelInterlock(tower, "signal:" + signal.pos().asLong()), "Cancel the first route after its points clear");
                ctc.resumeCancelled(tower);
                test.assertTrue(!ctc.authorize(level, next, signal, through), "A cancelled route does not waive the remaining train occupancy");
                var before = new java.util.HashMap<BlockPos, Boolean>();
                points.forEach(point -> before.put(point, level.getBlockState(point).getValue(BlockStateProperties.POWERED)));
                var attempts = new java.util.ArrayList<AutomaticPointThrowEvent>();
                Consumer<AutomaticPointThrowEvent> denySecond = event -> {
                    if (event.level() == level && points.contains(event.turnout())
                        && event.source() == AutomaticPointThrowEvent.Source.AUTOMATIC_DISPATCH) {
                        attempts.add(event);
                        if (attempts.size() == 2) event.setCanceled(true);
                    }
                };
                NeoForge.EVENT_BUS.addListener(denySecond);
                try {
                    test.assertTrue(!ctc.authorize(level, next, signal, cross) && ctc.aspect(signal.pos()) == TrafficControl.Aspect.STOP,
                        "Vetoing the second automatic movement holds the entry signal at Stop");
                    test.assertTrue(attempts.size() == 2 && attempts.stream().allMatch(event -> event.motor().isPresent()
                        && event.motorType().orElseThrow().equals(EquipmentTypes.DEFAULT)),
                        "Automatic route lining identifies each switch motor before moving any points");
                    test.assertTrue(before.entrySet().stream().allMatch(entry ->
                        level.getBlockState(entry.getKey()).getValue(BlockStateProperties.POWERED).equals(entry.getValue())),
                        "Vetoing a multi-turnout route leaves every turnout in its original alignment");
                } finally {
                    NeoForge.EVENT_BUS.unregister(denySecond);
                }
                test.assertTrue(ctc.authorize(level, next, signal, cross), "Dispatch can line the route after the veto is lifted");
                test.succeed();
            } finally {
                first.discard();
                next.discard();
            }
        });
    }

    static void sharedStationLead(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 10, 13));
        RailwayGameTests.piece(level, root, TrackGeometry.Kind.TURNOUT_45, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, -12, -1);
        CatenaryPowerGameTest.straightLine(level, root, 5, 21);
        var board = root.west(4);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        var stand = root.west();
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        test.assertTrue(ctc.pair(level, stand, tower, root, 0, 0, 0), "The tower controls the turnout");
        var inbound = root.north(9).west();
        var arrival = root.south(12).west();
        var departure = root.south(12).east();
        for (var pos : List.of(inbound, arrival, departure)) {
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Trainmod.SEARCHLIGHT.get().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, pos.equals(departure) ? Direction.SOUTH : Direction.NORTH));
            var binding = TrafficSignal.bindings(level, pos).getFirst();
            test.assertTrue(ctc.pair(level, pos, tower, binding.rail(), binding.route(), binding.direction(), binding.distance()),
                "The signals bind to opposite directions at the station boundary and to the inbound approach");
        }

        var stop = root.south(18);
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.north(11));
        UUID station = station(test, stop, "Shared terminal");
        coach.installService(new Timetable.Route(level.dimension().identifier(), List.of(station)), 0);
        clickLever(coach, test.makeMockPlayer(GameType.SURVIVAL));
        test.assertTrue(coach.trolleyAutomatic(), "The inbound coach is in automatic service");
        var inboundPath = RailRouting.find(level, coach.cursor(), new RailRouting.Key(stop, 0), 0.5).path();
        test.assertTrue(inboundPath != null && ctc.authorize(level, coach, ctc.device(inbound), inboundPath),
            "The upstream signal can clear when the station lead is available");

        var parked = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, stop);
        test.assertTrue(!ctc.authorize(level, coach, ctc.device(inbound), inboundPath)
            && ctc.signalHold(level, coach, ctc.device(inbound)).contains("station lead"),
            "The approaching coach waits before the turnout instead of occupying the station lead");
        var at = parked.cursor();
        var back = new RailNetwork.Position(at.rail(), at.distance(), -at.forward());
        var outboundPath = RailRouting.find(level, back, new RailRouting.Key(root.north(6), 0), 0.5).path();
        test.assertTrue(outboundPath != null && ctc.authorize(level, parked, ctc.device(departure), outboundPath),
            "The stopped train can reserve the return route through the turnout");
        coach.discard();
        parked.discard();
        test.succeed();
    }

    static void ctcBoundaries(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(12, 117, 12));
        var forced = new java.util.HashSet<net.minecraft.world.level.ChunkPos>();
        for (int z = -40; z <= 38; z++) {
            var chunk = net.minecraft.world.level.ChunkPos.containing(root.south(z));
            if (level.setChunkForced(chunk.x(), chunk.z(), true)) forced.add(chunk);
        }
        try {
            CatenaryPowerGameTest.straightLine(level, root, -36, -1);
            RailwayGameTests.piece(level, root, TrackGeometry.Kind.STRAIGHT_12, 0, true);
            CatenaryPowerGameTest.straightLine(level, root, 12, 33);
            BlockPos board = root.east(5);
            level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
            test.assertTrue(!level.getBlockState(board).canOcclude(), "A console leaves the floor face visible");
            var ctc = TrafficControl.get(level);
            var tower = ctc.towerAt(board);
            for (int z : new int[]{4, 10}) for (boolean west : new boolean[]{true, false}) {
                BlockPos signal = root.south(z).relative(west ? Direction.WEST : Direction.EAST);
                level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState().setValue(
                    net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING, west ? Direction.NORTH : Direction.SOUTH));
                var binding = TrafficSignal.bindings(level, signal).getFirst();
                test.assertTrue(ctc.pair(level, signal, tower, binding.rail(), binding.route(), binding.direction(), binding.distance()),
                    "Opposing heads can be paired across the same rail");
            }
            station(test, root.south(7), "Central");
            var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(1));
            var graph = ctc.snapshot(level, tower);
            test.assertTrue(graph.anchors().stream().distinct().count() == 2, "Each opposing signal pair makes one boundary");
            var main = graph.edges().stream().filter(edge -> edge.to() >= 0).toList();
            test.assertTrue(main.size() == 1 && Math.abs(main.getFirst().length() - 6) < 0.01
                && main.getFirst().stations().stream().anyMatch(label -> label.name().equals("Central")),
                "A named station is placed on the segment between the two boundaries");
            test.assertTrue(main.getFirst().occupied().isEmpty(), "Stock on the same rail kit outside the boundary stays outside the block");
            test.assertTrue(graph.edges().stream().anyMatch(edge -> edge.to() < 0 && !edge.external() && edge.length() < 32),
                "A terminal within 32 blocks remains part of CTC territory");
            test.assertTrue(graph.edges().stream().anyMatch(edge -> edge.to() < 0 && edge.external() && edge.length() > 32),
                "An approach whose end is beyond 32 blocks is outside CTC territory");
            car.moveToRail(RailwayGameTests.at(level, root.south(7)));
            test.assertTrue(ctc.snapshot(level, tower).edges().stream().anyMatch(edge -> edge.to() >= 0 && !edge.occupied().isEmpty()),
                "Moving the trolley across the boundary occupies the central block");
            car.discard();
        } finally {
            forced.forEach(chunk -> level.setChunkForced(chunk.x(), chunk.z(), false));
        }
        test.succeed();
    }

    static void towerTerritories(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 10, 2));
        var forestPoint = root.south(4);
        var plainsPoint = root.south(23);
        CatenaryPowerGameTest.straightLine(level, root, 0, 3);
        RailwayGameTests.piece(level, forestPoint, TrackGeometry.Kind.TURNOUT_45, 0, true);
        RailwayGameTests.straight(level, root.south(9), 0);
        RailwayGameTests.piece(level, root.south(10), TrackGeometry.Kind.STRAIGHT_12, 0, true);
        RailwayGameTests.straight(level, root.south(22), 0);
        RailwayGameTests.piece(level, plainsPoint, TrackGeometry.Kind.TURNOUT_45, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, 28, 38);

        var ctc = TrafficControl.get(level);
        var forestBoard = forestPoint.west(4);
        var plainsBoard = plainsPoint.west(4);
        level.setBlockAndUpdate(forestBoard, Trainmod.CTC_BOARD.get().defaultBlockState());
        level.setBlockAndUpdate(plainsBoard, Trainmod.CTC_BOARD.get().defaultBlockState());
        var forest = ctc.towerAt(forestBoard);
        var plains = ctc.towerAt(plainsBoard);
        var forestStand = forestPoint.west();
        var plainsStand = plainsPoint.west();
        for (var stand : List.of(forestStand, plainsStand)) {
            level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        }
        test.assertTrue(ctc.pair(level, forestStand, forest, forestPoint, 0, 0, 0), "Forest owns its turnout");
        var home = root.south(2).west();
        var forestBoundary = root.south(17).east();
        var plainsBoundary = root.south(17).west();
        var far = root.south(32).east();
        var onward = root.south(34).west();
        for (var pos : List.of(home, forestBoundary, plainsBoundary, far, onward)) {
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Trainmod.SEARCHLIGHT.get().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, pos.getX() < root.getX() ? Direction.NORTH : Direction.SOUTH));
            var binding = TrafficSignal.bindings(level, pos).getFirst();
            test.assertTrue(ctc.pair(level, pos, pos.equals(home) || pos.equals(forestBoundary) ? forest : plains,
                binding.rail(), binding.route(), binding.direction(), binding.distance()), "Pair each signal to its own territory");
        }
        station(test, root.south(9), "Forest platform");
        station(test, root.south(28), "Plains platform");
        var graph = ctc.snapshot(level, forest);
        test.assertTrue(graph.devices().stream().noneMatch(view -> view.device().rail().equals(plainsPoint))
            && graph.edges().stream().flatMap(edge -> edge.stations().stream()).map(TrafficDiagram.Label::name).toList()
                .equals(List.of("Forest platform")), "Forest stops at the boundary without discovering the Plains manual turnout");
        graph = ctc.snapshot(level, plains);
        test.assertTrue(graph.devices().stream().anyMatch(view -> view.local() && view.device().rail().equals(plainsPoint))
            && graph.devices().stream().noneMatch(view -> view.device().rail().equals(forestPoint))
            && graph.edges().stream().flatMap(edge -> edge.stations().stream()).map(TrafficDiagram.Label::name).toList()
                .equals(List.of("Plains platform")), "Plains shows its own manual turnout and platform at the shared signal boundary");

        test.assertTrue(ctc.pair(level, plainsStand, plains, plainsPoint, 0, 0, 0), "Plains owns its turnout after pairing");
        var train = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root);
        var path = RailRouting.find(level, train.cursor(), new RailRouting.Key(root.south(37), 0), 0.5).path();
        var forestHome = ctc.device(home);
        var plainsHome = ctc.device(plainsBoundary);
        test.assertTrue(path != null, "The through route uses both towers");
        test.assertTrue(ctc.authorize(level, train, forestHome, path),
            "Forest grants its own block. " + ctc.signalHold(level, train, forestHome));
        test.assertTrue(ctc.authorize(level, train, plainsHome, path),
            "Plains grants its own block. " + ctc.signalHold(level, train, plainsHome));
        train.discard();
        level.removeBlock(plainsBoundary, false);
        var approaching = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root);
        test.assertTrue(!ctc.authorize(level, approaching, ctc.device(home), path)
            && ctc.signalHold(level, approaching, ctc.device(home)).contains(plains.name())
            && ctc.aspect(home) == TrafficControl.Aspect.STOP, "A Forest route cannot take authority over the Plains turnout");
        approaching.discard();
        test.succeed();
    }

    static void interlockingNames(GameTestHelper test) {
        var level = test.getLevel();
        var stand = test.absolutePos(new BlockPos(10, 10, 10));
        var sign = stand.east(3);
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        level.setBlockAndUpdate(sign.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(sign, Trainmod.INTERLOCKING_SIGN.get().defaultBlockState());
        var textSlot = net.minecraft.world.level.block.entity.SignTextSlot.FRONT;
        var signEntity = (StationSign.Board) level.getBlockEntity(sign);
        var editor = test.makeMockServerPlayerInLevel();
        editor.setPos(Vec3.atBottomCenterOf(stand.south()));
        editor.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Trainmod.CTC_TERMINAL.get()));
        var state = level.getBlockState(stand);
        var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(stand), Direction.SOUTH, stand, false);
        test.assertTrue(Trainmod.STAND.get().useWithoutItem(state, level, stand, editor, hit).consumesAction()
            && level.getBlockState(stand) == state, "The offhand CTC terminal opens the stand without throwing it");
        editor.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
        var empty = net.minecraft.server.network.FilteredText.EMPTY;
        signEntity.setAllowedPlayerEditor(editor.getUUID());
        signEntity.updateSignText(editor, textSlot, List.of(net.minecraft.server.network.FilteredText.passThrough("Summit"), empty, empty, empty));
        var signs = InterlockingSigns.get(level);
        var marker = signs.nearby(stand).getFirst();
        test.assertTrue(marker.name().equals("Summit"), "A named sign advertises its interlocking to nearby switches");
        var atLimit = sign.west(32);
        var pastLimit = sign.west(33);
        signs.toggle(atLimit, marker.id());
        signs.toggle(pastLimit, marker.id());
        test.assertTrue(marker.equals(signs.membership(atLimit)) && signs.membership(pastLimit) == null,
            "A stand at 32 blocks can join the interlocking, while a stand at 33 blocks cannot");
        signs.toggle(stand, marker.id());
        signEntity.setAllowedPlayerEditor(editor.getUUID());
        signEntity.updateSignText(editor, textSlot, List.of(net.minecraft.server.network.FilteredText.passThrough("Summit East"), empty, empty, empty));
        test.assertTrue(signs.membership(stand).name().equals("Summit East"), "Membership follows a rename");
        level.removeBlock(sign, false);
        test.assertTrue(signs.membership(stand) == null && signs.membership(atLimit) == null,
            "Removing the marker clears the switches' memberships");
        level.getServer().getPlayerList().remove(editor);
        test.succeed();
    }

    static void equipmentNames(GameTestHelper test) {
        var level = test.getLevel();
        var first = test.absolutePos(new BlockPos(7, 10, 12));
        var second = first.east(10);
        RailwayGameTests.piece(level, first, TrackGeometry.Kind.TURNOUT_45, 0, true);
        RailwayGameTests.piece(level, second, TrackGeometry.Kind.TURNOUT_45, 0, true);
        var firstStand = first.west();
        var secondStand = second.west();
        var home = first.north(3).west();
        var distant = second.north(3).west();
        for (var stand : List.of(firstStand, secondStand)) {
            level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        }
        for (var signal : List.of(home, distant)) {
            level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        }
        var ctc = TrafficControl.get(level);
        var tower = ctc.place(first.east(4));
        var other = ctc.place(second.east(4));
        test.assertTrue(ctc.pair(level, firstStand, tower, first, 0, 0, 0)
            && ctc.pair(level, secondStand, tower, second, 0, 0, 0)
            && ctc.pair(level, home, tower, home.east(), 0, 1, 0.5)
            && ctc.pair(level, distant, tower, distant.east(), 0, 1, 0.5), "Pair the named equipment fixture");
        test.assertTrue(((DispatchLabel) level.getBlockEntity(firstStand)).displayName().equals("W1")
            && ((DispatchLabel) level.getBlockEntity(home)).displayName().equals("S1"),
            "The physical switch stand and signal show their assigned CTC numbers");
        test.assertTrue(ctc.renameEquipment(level, firstStand, "Yard Lead") && ctc.renameEquipment(level, home, "Yard Lead"),
            "A switch and a signal can each use a custom name");
        test.assertTrue(!ctc.renameEquipment(level, secondStand, " yard lead ") && !ctc.renameEquipment(level, distant, "YARD LEAD")
            && !ctc.renameEquipment(level, secondStand, "W1"),
            "A tower rejects case-insensitive duplicate names and another switch's assigned number");
        test.assertTrue(((DispatchLabel) level.getBlockEntity(firstStand)).displayName().equals("Yard Lead")
            && ((DispatchLabel) level.getBlockEntity(home)).displayName().equals("Yard Lead"),
            "The physical labels update when dispatch saves a name");
        var homeLabel = (DispatchLabel) level.getBlockEntity(home);
        String designation = "DP 3.4 East T1";
        String measuredName = "Forest Main " + designation;
        test.assertTrue(ctc.renameEquipment(level, home, measuredName, designation)
            && ctc.equipmentName(home).equals(measuredName) && homeLabel.displayName().equals(measuredName)
            && homeLabel.designation().equals(designation),
            "A tape save replaces the signal name in dispatch and on the physical signal");
        test.assertTrue(ctc.renameEquipment(level, home, "East Home")
            && ctc.equipmentName(home).equals("East Home") && homeLabel.displayName().equals("East Home")
            && homeLabel.designation().isEmpty(),
            "A subsequent rename replaces the tape name and clears the old survey line");
        ctc.unpair(level, secondStand);
        test.assertTrue(ctc.renameEquipment(level, secondStand, "Yard Lead")
            && !ctc.pair(level, secondStand, tower, second, 0, 0, 0) && ctc.device(secondStand) == null
            && ctc.pair(level, secondStand, other, second, 0, 0, 0),
            "A locally named switch can join another tower if the name is taken on this tower");
        ctc.unpair(level, home);
        var distantLabel = (DispatchLabel) level.getBlockEntity(distant);
        test.assertTrue(ctc.renameEquipment(level, distant, "Evening Signal", "DP 5.8 East")
            && ctc.renameEquipment(level, distant, "") && distantLabel.displayName().equals("S2")
            && distantLabel.designation().isEmpty(),
            "Clearing a name restores the original number after an earlier signal is unpaired");
        level.removeBlock(firstStand, false);
        test.assertTrue(ctc.equipmentName(firstStand).isEmpty(), "Breaking equipment removes its name and pairing");
        test.succeed();
    }

    static void trackProtection(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 10, 4));
        CatenaryPowerGameTest.straightLine(level, root, 0, 22);
        CatenaryPowerGameTest.straightLine(level, root.east(2), 0, 22);
        var site = root.south(12);
        var board = root.east(5);
        var home = root.south(5).west();
        var exit = root.south(19).west();
        var blue = site.east();
        var blueState = Trainmod.BLUE_SIGN.get().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST);
        level.setBlockAndUpdate(blue.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        for (var pos : List.of(home, exit)) {
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(pos, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            var binding = TrafficSignal.bindings(level, pos).getFirst();
            test.assertTrue(ctc.pair(level, pos, tower, binding.rail(), binding.route(), binding.direction(), binding.distance()),
                "Pair the home and exit signals");
        }
        var train = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(2));
        train.supplies.setItem(0, new net.minecraft.world.item.ItemStack(Trainmod.DIESEL_BUCKET.get()));
        var entry = ctc.device(home);
        var goal = RailRouting.TrackDestination.tracksAt(level, root.south(20)).getFirst();
        var path = RailRouting.find(level, train.cursor(), List.of(goal)).path();
        test.assertTrue(path != null, "The open track connects the home and exit");
        var original = level.getBlockState(site);

        test.runAtTickTime(5, () -> {
            test.assertTrue(ctc.authorize(level, train, entry, path), "The open block can clear");
            level.setBlockAndUpdate(site, original.setValue(TrackBlock.CONDITION, TrackBlock.Condition.UNBALLASTED));
        });
        test.runAtTickTime(12, () -> {
            test.assertTrue(ctc.aspect(home) == TrafficControl.Aspect.STOP
                && !ctc.authorize(level, train, entry, path)
                && ctc.snapshot(level, tower).edges().stream().anyMatch(edge -> edge.protection() == TrackProtection.Status.OUT_OF_SERVICE),
                "Bare track turns the section light blue and revokes existing authority");
            level.setBlockAndUpdate(site, original);
            test.assertTrue(ctc.authorize(level, train, entry, path), "Ballasting the rail reopens the section");
            level.setBlockAndUpdate(blue, blueState);
        });
        test.runAtTickTime(20, () -> {
            test.assertTrue(ctc.aspect(home) == TrafficControl.Aspect.STOP
                && !ctc.authorize(level, train, entry, path)
                && ctc.snapshot(level, tower).edges().stream().anyMatch(edge -> edge.protection() == TrackProtection.Status.PROTECTED),
                "The blue sign turns the section dark blue and revokes existing authority");
            test.assertTrue(!TrackProtection.signed(level, site.east(2))
                && RailRouting.findForService(level, train.cursor(), List.of(goal)).path() == null,
                "The sign protects its own track and closes it to automated routing");
            level.removeBlock(blue, false);
            var regulator = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BALLAST_CAR, site);
            test.assertTrue(ctc.snapshot(level, tower).edges().stream().noneMatch(edge -> edge.protection() == TrackProtection.Status.PROTECTED),
                "Parked maintenance stock uses normal occupancy");
            var operator = test.makeMockPlayer(GameType.SURVIVAL);
            regulator.toggleBallastWork(operator);
            test.assertTrue(ctc.snapshot(level, tower).edges().stream().anyMatch(edge -> edge.protection() == TrackProtection.Status.PROTECTED),
                "Active maintenance stock turns its section dark blue");
            regulator.toggleBallastWork(operator);
            test.assertTrue(ctc.snapshot(level, tower).edges().stream().noneMatch(edge -> edge.protection() == TrackProtection.Status.PROTECTED),
                "Stopping maintenance work removes blue protection");
            regulator.discard();
            level.setBlockAndUpdate(blue, blueState);
        });
        test.runAtTickTime(24, () -> {
            var driver = test.makeMockServerPlayerInLevel();
            driver.setPos(train.position());
            test.assertTrue(driver.startRiding(train), "The engineer boards the work locomotive");
            RailwayGameTests.raiseThrottle(train, driver, TrainControls.SPEED_STEPS);
            train.setTrackDestination(new RailRouting.TrackDestination(site.south(), 0));
            for (int tick = 0; tick < 65; tick++) {
                train.receiveControls(driver, TrainControls.FORWARD);
                train.tick();
            }
            test.assertTrue(train.trafficSpeed() == 0 && train.getZ() + VehicleModels.frontAxle(train.kind) <= site.getZ(),
                "A manual cab with a different destination cannot enter the protected rail block");
            train.setTrackDestination(new RailRouting.TrackDestination(site, 0));
            test.assertTrue(!ctc.authorize(level, train, entry, path),
                "The maintenance destination does not give CTC authority into the blue section");
            for (int tick = 0; tick < 24; tick++) {
                train.receiveControls(driver, TrainControls.FORWARD);
                train.tick();
            }
            test.assertTrue(train.getZ() > site.getZ(), "A manual cab can reach its protected work destination");
            train.discard();
            level.getServer().getPlayerList().remove(driver);
            test.succeed();
        });
    }

    static void yardConnectivity(GameTestHelper test) {
        var level = test.getLevel();
        var turnout = test.absolutePos(new BlockPos(12, 10, 13));
        CatenaryPowerGameTest.straightLine(level, turnout, -8, -1);
        RailwayGameTests.piece(level, turnout, TrackGeometry.Kind.TURNOUT_45, 0, true);
        CatenaryPowerGameTest.straightLine(level, turnout, 5, 13);
        var board = turnout.east(5);
        var stand = turnout.west();
        var home = turnout.north(4).west();
        var exit = turnout.south(12).west();
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        for (var signal : List.of(home, exit)) {
            level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            var binding = TrafficSignal.bindings(level, signal).getFirst();
            ctc.pair(level, signal, tower, binding.rail(), binding.route(), binding.direction(), binding.distance());
        }
        station(test, turnout.south(8), "Interchange Platform");
        var diagram = ctc.snapshot(level, tower);
        int point = -1;
        for (int i = 0; i < diagram.devices().size(); i++) if (diagram.devices().get(i).local()) point = i;
        test.assertTrue(point >= 0, "A physical, unpaired turnout has a junction on the board");
        int junction = point;
        test.assertTrue(diagram.edges().stream().filter(edge -> edge.from() == junction || edge.to() == junction).count() == 3,
            "The yard and both main legs meet at the real turnout");
        test.assertTrue(diagram.edges().stream().anyMatch(edge -> edge.to() >= 0 && (edge.from() == junction || edge.to() == junction)
            && edge.stations().stream().anyMatch(label -> label.name().equals("Interchange Platform"))),
            "The station stays on the main section after the turnout");
        test.assertTrue(diagram.edges().stream().filter(edge -> edge.unselectedFrom() || edge.unselectedTo()).count() == 1
            && diagram.edges().stream().anyMatch(edge -> edge.from() == junction && edge.to() < 0 && edge.unselectedFrom()),
            "Only the unselected branch is marked at the turnout");
        var tracks = RailRouting.TrackDestination.tracksAt(level, turnout);
        test.assertTrue(tracks.size() == 2 && tracks.getFirst().rail().route() != tracks.getLast().rail().route(),
            "A block shared by two physical routes offers both coordinate destinations");
        var train = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, turnout.north(7));
        var destination = new RailRouting.TrackDestination(turnout.south(5), 0);
        var goal = destination.goal(level);
        test.assertTrue(goal != null, "The rail block beside the turnout resolves to a coordinate destination");
        train.setTrackDestination(destination);
        test.assertTrue(train.trafficLabel(level).endsWith(destination.cell().toShortString()),
            "Dispatch identifies the train by its coordinate destination");
        var path = RailRouting.find(level, train.cursor(), List.of(goal)).path();
        test.assertTrue(path != null, "The turnout’s main leg leads to the selected track");
        test.runAtTickTime(5, () -> {
            var signal = ctc.device(home);
            test.assertTrue(ctc.reserveCabRoute(level, train, path).signals().contains(signal.id()) && !ctc.holdsPoint(turnout),
                "Dispatch can reserve a lined manual turnout without locking its control");
            var player = test.makeMockPlayer(GameType.SURVIVAL);
            var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(stand), Direction.UP, stand, false);
            level.getBlockState(stand).useWithoutItem(level, player, hit);
            Trainmod.STAND.get().tick(level.getBlockState(stand), level, stand, level.getRandom());
            test.assertTrue(level.getBlockState(turnout).getValue(BlockStateProperties.POWERED)
                && ctc.aspect(home) == TrafficControl.Aspect.STOP
                && !ctc.reserveCabRoute(level, train, path).signals().contains(signal.id()),
                "The manual stand can still throw and the entry signal returns to stop for the old route");
            var reversed = ctc.snapshot(level, tower);
            test.assertTrue(reversed.edges().stream().filter(edge -> edge.unselectedFrom() || edge.unselectedTo()).count() == 1
                && reversed.edges().stream().anyMatch(edge -> edge.stations().stream().anyMatch(label -> label.name().equals("Interchange Platform"))
                    && (edge.from() == junction && edge.unselectedFrom() || edge.to() == junction && edge.unselectedTo())),
                "Throwing the switch moves the alignment marker to the main leg at the turnout end only");
            train.discard();
            test.succeed();
        });
    }

    static void wyeAlignment(GameTestHelper test) {
        var level = test.getLevel();
        var first = test.absolutePos(new BlockPos(9, 10, 9));
        var second = first.east(5).south(9);
        CatenaryPowerGameTest.straightLine(level, first, -5, -1);
        RailwayGameTests.piece(level, first, TrackGeometry.Kind.WYE, 0, true);
        RailwayGameTests.piece(level, second, TrackGeometry.Kind.WYE, 8, true);
        var board = first.east(5);
        var home = first.north(3).west();
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        level.setBlockAndUpdate(home.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(home, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        var signal = TrafficSignal.bindings(level, home).getFirst();
        ctc.pair(level, home, tower, signal.rail(), signal.route(), signal.direction(), signal.distance());

        level.setBlockAndUpdate(first, level.getBlockState(first).setValue(BlockStateProperties.POWERED, true));
        var diagram = ctc.snapshot(level, tower);
        var link = diagram.edges().stream().filter(edge -> edge.to() >= 0
            && diagram.devices().get(edge.from()).local() && diagram.devices().get(edge.to()).local()).findFirst().orElseThrow();
        boolean startsAtFirst = diagram.devices().get(link.from()).device().rail().equals(first);
        test.assertTrue(link.unselectedFrom() == startsAtFirst && link.unselectedTo() != startsAtFirst,
            "The shared wye leg is unselected only at the points of the switch that was thrown");
        int[] trace = link.trace();
        int east = 0, south = 0;
        for (int i = 2; i + 1 < trace.length; i += 2) {
            east += trace[i];
            south += trace[i + 1];
        }
        test.assertTrue(trace.length > 4 && (east > 0) == startsAtFirst && (south > 0) == startsAtFirst,
            "The shared wye leg carries its physical bends and direction into the board layout");
        test.succeed();
    }

    private static List<ClientboundSoundPacket> soundsHeard(ServerPlayer player, net.minecraft.sounds.SoundEvent event) {
        var connection = player.connection.getConnection();
        connection.flushChannel();
        var channel = (io.netty.channel.embedded.EmbeddedChannel) connection.channel();
        channel.runPendingTasks();
        return channel.outboundMessages().stream().filter(ClientboundSoundPacket.class::isInstance)
            .map(ClientboundSoundPacket.class::cast).filter(sound -> sound.getSound().value() == event).toList();
    }

    private static boolean soundAt(ClientboundSoundPacket sound, Vec3 position) {
        return new Vec3(sound.getX(), sound.getY(), sound.getZ()).distanceToSqr(position) < 0.23 * 0.23;
    }

    private static UUID station(GameTestHelper test, BlockPos rail, String name) {
        UUID id = UUID.randomUUID();
        StationDestinations.get(test.getLevel()).update(test.getLevel(), rail.west(2).above(), name, Vec3.directionFromRotation(0, -90), id);
        test.assertTrue(StationDestinations.get(test.getLevel()).byId(id) != null, "Register " + name);
        return id;
    }

    private static void clickLever(TrainVehicle trolley, net.minecraft.world.entity.player.Player player) {
        var hit = trolley.currentFrame(trolley.position()).world(new Vec3(0, 1.24, 1.32)).subtract(trolley.position());
        trolley.interact(player, InteractionHand.MAIN_HAND, hit);
    }
}
