package org.ja4.trainmod;

import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;

final class TrafficGameTest {
    private TrafficGameTest() {}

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
            test.assertTrue(trolley.getPassengers().stream().anyMatch(entity -> entity.entityTags().contains("trainmod_trolley_driver")
                && entity.getBoundingBox().maxY < trolley.getY() + 37.0 / 16), "The villager fits below the coach roof");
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
        test.runAtTickTime(410, () -> {
            test.assertTrue(trolley.trolleyRunning() && trolley.trolleyAutomatic() && passenger.getVehicle() == null
                    && Math.abs(trolley.getZ() - RailwayGameTests.at(level, root.south(12)).point().z) < 0.01,
                "The trolley reaches a scheduled stop and unloads the ticketed rider. Position " + trolley.position());
        });
        test.runAtTickTime(740, () -> {
            test.assertTrue(!trolley.trolleyRunning() && Math.abs(trolley.getZ() - (root.getZ() + 12.5)) < 0.01,
                "A single forward-facing cab waits at the last reachable station");
            clickLever(trolley, operator);
            test.assertTrue(!trolley.trolleyAutomatic() && trolley.getPassengers().isEmpty(),
                "Manual mode releases the automatic driver's seat");
            trolley.discard();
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
        UUID first = station(test, root.south(4), "Long platform");
        UUID last = station(test, root.south(20), "Short platform");
        var destinations = StationDestinations.get(level);
        var outbound = StationDestinations.berths(level, destinations.byId(last), front.kind.length, front.kind.length + back.kind.length);
        test.assertTrue(outbound.size() == 2 && outbound.stream().anyMatch(goal -> {
            var rail = RailRouting.physical(level, goal.rail());
            return Math.abs(rail.point(goal.distance()).z + front.kind.length / 2 - (root.getZ() + 23)) < 0.01;
        }), "An overlength consist places its leading nose at the far platform edge");

        operator.setItemInHand(InteractionHand.MAIN_HAND, net.minecraft.world.item.ItemStack.EMPTY);
        front.installService(new Timetable.Route(level.dimension().identifier(), List.of(first, last, first)), 0);
        clickLever(front, operator);
        test.runAtTickTime(75, () -> {
            test.assertTrue(Math.abs((front.getZ() + back.getZ()) / 2 - (root.getZ() + 7.5)) < 0.01,
                "The whole train is centered on the long platform. Offsets " + (front.getZ() - root.getZ()) + ", " + (back.getZ() - root.getZ())
                    + ". Driver: " + front.trolleyDriverStatus() + ". Bank: " + bank.energy.getAmountAsInt());
            var crew = back.getPassengers().getFirst();
            back.interact(operator, InteractionHand.MAIN_HAND, back.currentFrame(back.position())
                .world(new Vec3(0, 1.6, back.kind.length * VehicleModels.PASSENGER_SEAT_OFFSET)).subtract(back.position()));
            operator.connection.getConnection().flushChannel();
            test.assertTrue(RailwayGameTests.overlayMessages(operator).stream().anyMatch(message -> message.getString().startsWith(
                crew.getName().getString() + ": Stopped at Long platform")), "Right-clicking the driver gives their name and station activity");
        });
        test.runAtTickTime(440, () -> test.assertTrue(Math.abs(front.getZ() + front.kind.length / 2 - (root.getZ() + 23)) < 0.01,
            "Outbound arrival uses the short platform's far edge. Position " + front.position()));
        test.runAtTickTime(775, () -> {
            test.assertTrue(back.getPassengers().stream().anyMatch(crew -> crew.hasCustomName() && crew.entityTags().contains("trainmod_trolley_driver")),
                "The named driver changes to the outward-facing cab for the return leg");
            test.assertTrue(Math.abs((front.getZ() + back.getZ()) / 2 - (root.getZ() + 7.5)) < 0.01,
                "The paired MP26E returns to the starting platform");
        });
        test.runAtTickTime(1110, () -> {
            test.assertTrue(front.trolleyRunning() && front.getZ() > root.getZ() + 10,
                "The default timetable starts another circuit after one dwell at its origin");
            front.discard();
            back.discard();
            level.getServer().getPlayerList().remove(operator);
            test.succeed();
        });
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
        test.assertTrue(ctc.pair(searchlight, tower, first.rail(), first.route(), first.direction(), first.distance()), "Pair searchlight");
        test.assertTrue(ctc.pair(positionLight, tower, second.rail(), second.route(), second.direction(), second.distance()), "Pair position light");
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
            ctc.pair(signal, tower, binding.rail(), binding.route(), binding.direction(), binding.distance());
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
        ctc.pair(signalPos, tower, entry.rail(), entry.route(), entry.direction(), entry.distance());
        ctc.pair(stand, tower, RailwayBlocks.Stand.connection(level, stand).position(), 0, 0, 0);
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
            test.assertTrue(ctc.authorize(level, first, signal, longPath), "Enough clear exit space allows the route");
            test.assertTrue(!ctc.authorize(level, second, signal, competing), "A second train cannot take the reserved route");
            first.moveToRail(RailwayGameTests.at(level, root.south(5)));
            ctc.changeMode(ctc.tower(tower.id()));
            ctc.manualPoint(level, ctc.tower(tower.id()), ctc.device(stand));
            test.assertTrue(!level.getBlockState(root).getValue(BlockStateProperties.POWERED),
                "The manual board cannot throw a locked point with the trolley occupying the route");
            first.moveToRail(RailwayGameTests.at(level, root.south(13)));
        });
        test.runAtTickTime(14, () -> {
            ctc.manualPoint(level, ctc.tower(tower.id()), ctc.device(stand));
            test.assertTrue(level.getBlockState(root).getValue(BlockStateProperties.POWERED),
                "The manual board can throw the turnout after the consist clears");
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
                test.assertTrue(ctc.pair(signal, tower, binding.rail(), binding.route(), binding.direction(), binding.distance()),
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

    static void yardConnectivity(GameTestHelper test) {
        var level = test.getLevel();
        var turnout = test.absolutePos(new BlockPos(12, 10, 13));
        CatenaryPowerGameTest.straightLine(level, turnout, -8, -1);
        RailwayGameTests.piece(level, turnout, TrackGeometry.Kind.TURNOUT_45, 0, true);
        CatenaryPowerGameTest.straightLine(level, turnout, 5, 13);
        var board = turnout.east(5);
        var home = turnout.north(4).west();
        var exit = turnout.south(12).west();
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var ctc = TrafficControl.get(level);
        var tower = ctc.towerAt(board);
        for (var signal : List.of(home, exit)) {
            level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            var binding = TrafficSignal.bindings(level, signal).getFirst();
            ctc.pair(signal, tower, binding.rail(), binding.route(), binding.direction(), binding.distance());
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
        test.succeed();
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
