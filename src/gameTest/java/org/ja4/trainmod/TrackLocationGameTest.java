package org.ja4.trainmod;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class TrackLocationGameTest {
    private TrackLocationGameTest() {}

    static void yardTrack(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 10, 4));
        var turnout = root.south(7);
        CatenaryPowerGameTest.straightLine(level, root, 0, 6);
        RailwayGameTests.piece(level, turnout, TrackGeometry.Kind.TURNOUT_PARALLEL, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, 16, 22);
        CatenaryPowerGameTest.straightLine(level, root.east(3), 16, 22);
        RailwayGameTests.straight(level, root.north(2), 0);
        var sign = root.south(2).east().above();
        level.setBlockAndUpdate(sign.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(sign, Trainmod.TRACK_LOCATION_SIGN.get().defaultBlockState().setValue(StandingSignBlock.ROTATION, 4));
        var board = (StationSign.Board) level.getBlockEntity(sign);
        board.setText(board.getText(SignTextSlot.FRONT).asMutable().setLine(0, Component.literal("Yard 3")).asImmutable(),
            SignTextSlot.FRONT);

        var destinations = StationDestinations.get(level);
        var stop = destinations.at(sign);
        test.assertTrue(stop != null && stop.trackLocation() && stop.rail().equals(root.south(2)),
            "The named location attaches to the straight rail facing the sign");
        test.assertTrue(destinations.cabDestinations().contains(stop) && destinations.byId(stop.id()) == null,
            "Yard locations are offered as cab destinations separately from passenger stops");
        var section = TrackLocationSections.index(level, List.of(stop));
        test.assertTrue(section.size() == 7 && section.keySet().stream().allMatch(key -> key.root().getX() == root.getX())
                && section.containsKey(new RailRouting.Key(root, 0)) && section.containsKey(new RailRouting.Key(root.south(6), 0))
                && !section.containsKey(new RailRouting.Key(turnout, 0)) && !section.containsKey(new RailRouting.Key(root.north(2), 0)),
            "The label runs in both directions along the straight track and stops at the turnout and the gap");

        var ctc = TrafficControl.get(level);
        var towerPos = root.west(5).south(4);
        level.setBlockAndUpdate(towerPos, Trainmod.CTC_BOARD.get().defaultBlockState());
        var tower = ctc.towerAt(towerPos);
        for (var rail : List.of(root.south(4), root.south(18))) {
            var signal = rail.west();
            level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState()
                .setValue(BlockStateProperties.HORIZONTAL_FACING, net.minecraft.core.Direction.NORTH));
            test.assertTrue(ctc.pair(level, signal, tower, rail, 0, 1, 0.5), "Pair a main-track signal to the yard tower");
        }
        var snapshot = ctc.snapshot(level, tower);
        var marks = snapshot.edges().stream().flatMap(edge -> edge.stations().stream())
            .filter(mark -> mark.name().equals(stop.name())).toList();
        test.assertTrue(marks.size() >= 2 && marks.stream().allMatch(mark -> mark.trackLength() > 0 && stop.id().equals(mark.locationId()))
                && marks.stream().mapToDouble(TrafficDiagram.Label::trackLength).sum() <= 7.001,
            "CTC labels the straight run on both sides of a signal without labeling track through the turnout");

        var locomotive = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(19));
        locomotive.setDestination(stop.id());
        var here = locomotive.cursor();
        var reverse = new RailNetwork.Position(here.rail(), here.distance(), -here.forward());
        var path = RailRouting.findForCab(level, reverse, stop.cabGoal(level), null);
        test.assertTrue(path != null && path.spans().stream().anyMatch(span -> span.key().root().equals(turnout))
                && path.spans().getLast().key().equals(stop.key()) && locomotive.trafficLabel(level).endsWith("Yard 3"),
            "A locomotive can request a route through the turnout to the named track");

        board.setText(board.getText(SignTextSlot.FRONT).asMutable().setLine(0, Component.literal("Yard 4")).asImmutable(),
            SignTextSlot.FRONT);
        test.assertTrue(locomotive.trafficLabel(level).endsWith("Yard 4"), "Renaming the sign updates a selected cab destination");
        level.removeBlock(sign, false);
        test.assertTrue(destinations.cabById(stop.id()) == null, "Removing the sign removes its location from cab destinations");
        locomotive.discard();
        test.succeed();
    }
}
