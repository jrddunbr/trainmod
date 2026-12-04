package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

final class WheelAudioGameTest {
    private static final TrainVehicle.Kind STOCK = TrainVehicle.Kind.BATTERY_SHUNTER;
    private record Heard(RailRunningSounds.Hit hit, double at) {}

    private WheelAudioGameTest() {}

    static void runningSounds(GameTestHelper test) {
        var level = test.getLevel();
        var turnout = test.absolutePos(new BlockPos(6, 10, 5));
        var diamond = turnout.east(13);
        var plain = turnout.south(15);
        RailwayGameTests.piece(level, turnout, TrackGeometry.Kind.TURNOUT_45, 0, true);
        RailwayGameTests.piece(level, diamond, TrackGeometry.Kind.CROSSOVER_90, 0, true);
        RailwayGameTests.piece(level, plain, TrackGeometry.Kind.STRAIGHT_6, 0, true);

        var main = rail(level, turnout, 0);
        var through = traverse(level, main, false);
        var backwards = traverse(level, main, true);
        var heels = through.stream().filter(event -> event.hit.impact() == RailRunningSounds.Impact.SWITCH_HEEL).toList();
        test.assertTrue(heels.size() == 2, "The two axles pass the straight route's heel separately");
        var axles = VehicleModels.runningAxles(STOCK);
        test.assertTrue(Math.abs((heels.get(1).at - heels.get(0).at) - (axles[1] - axles[0])) < 1e-5,
            "The heel impacts use the actual axle spacing");
        test.assertTrue(through.stream().map(Heard::hit).map(RailRunningSounds.Hit::position).toList().reversed()
                .equals(backwards.stream().map(Heard::hit).map(RailRunningSounds.Hit::position).toList()),
            "Reverse travel crosses the same wheel contacts in reverse order");

        level.setBlockAndUpdate(turnout, level.getBlockState(turnout).setValue(BlockStateProperties.POWERED, true));
        var branch = rail(level, turnout, 1);
        var diverging = traverse(level, branch, false);
        test.assertTrue(diverging.stream().anyMatch(event -> event.hit.impact() == RailRunningSounds.Impact.FROG)
                && diverging.stream().noneMatch(event -> event.hit.position().equals(heels.getFirst().hit.position())),
            "The diverging route reports its own heel and frog contacts");

        var diamondRail = rail(level, diamond, 0);
        var crossing = traverse(level, diamondRail, false);
        test.assertTrue(crossing.size() > 2 && crossing.stream().allMatch(event -> event.hit.impact() == RailRunningSounds.Impact.FROG),
            "A diamond produces successive frog impacts and has no switch heels");
        var straight = rail(level, plain, 0);
        test.assertTrue(traverse(level, straight, false).isEmpty(), "Plain straight rail has no impacts");

        double pauseAt = heels.getFirst().at - 0.04;
        var stopped = new RailNetwork.Position(main, pauseAt, 1);
        var resumed = new RailNetwork.Position(main, pauseAt + 0.08, 1);
        var heard = new ArrayList<RailRunningSounds.Hit>();
        RailRunningSounds.impacts(level, STOCK, stopped, stopped, 0, heard::add);
        test.assertTrue(heard.isEmpty(), "Stopping short of the heel is quiet");
        RailRunningSounds.impacts(level, STOCK, stopped, resumed, 0.08, heard::add);
        test.assertTrue(heard.size() == 1, "Resuming sounds the heel once for the first axle");

        var onCurve = new RailNetwork.Position(branch, branch.path().length / 2, 1);
        var onStraight = new RailNetwork.Position(straight, straight.path().length / 2, 1);
        float slow = RailRunningSounds.flangeLoad(level, STOCK, onCurve, 0.07, 0);
        float fast = RailRunningSounds.flangeLoad(level, STOCK, onCurve, 0.25, 0);
        test.assertTrue(slow == 0 && fast > 0 && RailRunningSounds.flangeLoad(level, STOCK, onStraight, 0.25, 0) == 0,
            "Flange load builds on the diverging curve at speed while crawls and straight running are quiet");

        var bankedRoot = plain.east(10);
        var curveKind = TrackGeometry.Kind.CURVE_SMALL;
        RailwayGameTests.piece(level, bankedRoot, curveKind, 0, true);
        var bankedRail = rail(level, bankedRoot, 0);
        double midpoint = bankedRail.path().length / 2;
        var banked = new RailNetwork.Position(bankedRail, midpoint, 1);
        double banking = CurveBanking.slope(curveKind, bankedRail.path(), midpoint, 0);
        test.assertTrue(RailRunningSounds.flangeLoad(level, STOCK, banked, 0.16, banking)
                < RailRunningSounds.flangeLoad(level, STOCK, banked, 0.16, 0),
            "Cant reduces flange load on a banked curve");
        test.succeed();
    }

    private static RailNetwork.Rail rail(ServerLevel level, BlockPos root, int route) {
        return RailNetwork.linedRailsAt(level, root).stream().filter(candidate -> candidate.route() == route)
            .findFirst().orElseThrow();
    }

    private static List<Heard> traverse(ServerLevel level, RailNetwork.Rail rail, boolean reverse) {
        var heard = new ArrayList<Heard>();
        double start = reverse ? rail.path().length - 0.2 : 0.2;
        double end = reverse ? 0.2 : rail.path().length - 0.2;
        int steps = (int) Math.ceil(Math.abs(end - start) / 0.09);
        double step = (end - start) / steps;
        for (int i = 0; i < steps; i++) {
            double at = start + i * step;
            var before = new RailNetwork.Position(rail, at, 1);
            var after = new RailNetwork.Position(rail, at + step, 1);
            RailRunningSounds.impacts(level, STOCK, before, after, step,
                hit -> heard.add(new Heard(hit, at + Math.copySign(hit.travel(), step))));
        }
        return heard;
    }
}
