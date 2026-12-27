package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

final class TurntableGameTest {
    private TurntableGameTest() {}

    static void run(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos floor = test.absolutePos(new BlockPos(8, 44, 8));
        for (var cell : BlockPos.betweenClosed(floor.offset(-5, 0, -5), floor.offset(5, 0, 5))) {
            level.setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
        }
        level.setBlockAndUpdate(floor.east().above(), Blocks.DIRT.defaultBlockState());
        var player = test.makeMockServerPlayerInLevel();
        player.setYRot(0);
        player.setPos(Vec3.atCenterOf(floor).add(0, 2, 0));
        var kit = Trainmod.TURNTABLE_KIT.get();
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(kit));
        test.assertTrue(kit.useOn(click(player, floor, 0.5, 0.5)).consumesAction(), "The kit installs its shallow pit as one structure");
        var table = Turntable.atFloor(level, floor);
        test.assertTrue(level.getBlockState(floor.offset(3, 0, 3)).is(Trainmod.TURNTABLE.get())
            && level.getBlockState(floor.east().above()).isAir(),
            "The square pit includes its gravel corners and excavates natural blocks above its floor");
        test.assertTrue(table != null && table.connections(level) == 0 && table.openPorts(level).size() == 8,
            "All eight turntable ports start as hidden connection points");

        var straight = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT).get();
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(straight, 2));
        player.setYRot(180);
        var northRim = floor.north(3);
        test.assertTrue(straight.useOn(click(player, northRim, 0.5, 0.1)).consumesAction(),
            "A straight rail kit snaps to the north rim");
        player.setYRot(45);
        var diagonalRim = floor.west(2).south(2);
        test.assertTrue(straight.useOn(click(player, diagonalRim, 0.1, 0.9)).consumesAction(),
            "A straight kit can connect to a diagonal rim port");
        var north = RailNetwork.railAt(level, table.port(4).landing());
        var diagonal = RailNetwork.railAt(level, table.port(1).landing());
        test.assertTrue(north != null && diagonal != null && table.connections(level) == (1 << 4 | 1 << 1),
            "Only the two connected rims expose their rail stubs");
        var from = RailNetwork.onRail(north, north.point(north.path().length / 2), Turntable.heading(0));
        var loaded = RailNetwork.advance(level, from, 4.4);
        test.assertTrue(loaded != null && loaded.rail().root().equals(table.railRoot()),
            "Track topology lets rolling stock enter the bridge from an aligned approach");
        var car = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.BOXCAR).get(), level, TrainVehicle.Kind.BOXCAR);
        car.moveToRail(loaded);
        level.addFreshEntity(car);

        test.runAtTickTime(3, () -> {
            Vec3 pit = table.center().add(0.78, -1.0625, 2.55);
            player.setPos(pit);
            int push = table.push(pit, new Vec3(-0.1, 0, 0));
            test.assertTrue(push == 1 && table.push(pit.add(0, 1, 0), new Vec3(-0.1, 0, 0)) == 0,
                "Only tangential pressure against the bridge while down in the pit starts a turn");
            car.moveToRail(new RailNetwork.Position(loaded.rail(), loaded.rail().path().length / 2 + 2.45, 1));
            test.assertTrue(!table.start(level, player, push), "The bridge stays locked if a car overhangs the pit");
            car.moveToRail(loaded);
            player.setOnGround(true);
            player.setYRot(90);
            player.setLastClientInput(new Input(true, false, false, false, false, false, false));
            player.setKnownMovement(new Vec3(-0.1, 0, 0));
        });
        test.runAtTickTime(6, () -> {
            test.assertTrue(table.turning() && Turntable.holds(car)
                && RailNetwork.advance(level, from, 1) == null,
                "The turning bridge holds its car and locks approaches while moving");
            player.setLastClientInput(Input.EMPTY);
            player.setKnownMovement(Vec3.ZERO);
        });
        int pushed = 3 + Turntable.TICKS_PER_TURN + 4;
        int turnedLeft = pushed + Turntable.TICKS_PER_TURN + 2;
        int turnedRight = turnedLeft + Turntable.TICKS_PER_TURN + 2;
        test.runAtTickTime(pushed, () -> {
            var cursor = car.cursor();
            test.assertTrue(!table.turning() && cursor != null && cursor.tangent().dot(Turntable.heading(1)) > 0.999
                && car.position().distanceToSqr(table.center().add(Turntable.heading(1).scale(0.4))) < 0.0001,
                "The bridge carries its car around the pivot without changing its distance along the deck");
            var departure = RailNetwork.advance(level, cursor, 3.3);
            test.assertTrue(departure != null && departure.rail().root().equals(diagonal.root()),
                "After the 45-degree turn, the car can roll onto the connected diagonal track");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            press(test, player, floor, 1, 1, -1);
            test.assertTrue(table.turning(), "The left button on one side starts a turn");
        });
        test.runAtTickTime(turnedLeft, () -> {
            test.assertTrue(!table.turning() && table.angle(0) == 0, "The left button turns the bridge 45 degrees");
            press(test, player, floor, 0, -1, 1);
        });
        test.runAtTickTime(turnedRight, () -> {
            test.assertTrue(!table.turning() && table.angle(0) == 45, "The right button on the other side turns it 45 degrees");
            press(test, player, floor, 1, -1, Turntable.HALF_TURN);
        });
        test.runAtTickTime(turnedRight + 2 * Turntable.TICKS_PER_TURN, () -> {
            test.assertTrue(table.turning() && Turntable.holds(car)
                && !table.rail(level).open(false) && !table.rail(level).open(true),
                "The center button keeps the rail and the car locked through the intermediate headings");
        });
        test.runAtTickTime(turnedRight + Turntable.HALF_TURN * Turntable.TICKS_PER_TURN + 2, () -> {
            var cursor = car.cursor();
            test.assertTrue(!table.turning() && cursor != null && cursor.tangent().dot(Turntable.heading(5)) > 0.999
                && car.position().distanceToSqr(table.center().add(Turntable.heading(5).scale(0.4))) < 0.0001,
                "The center button carries the car through a continuous 180-degree turn");
            car.discard();
            level.removeBlock(floor.east(), false);
            test.assertTrue(Turntable.atFloor(level, floor) == null && RailNetwork.railAt(level, north.root()) != null,
                "Removing a pit part dismantles the turntable and keeps the approach rails");
            level.getServer().getPlayerList().remove(player);
            test.succeed();
        });
    }

    private static void press(GameTestHelper test, ServerPlayer player, BlockPos floor, int bearing, int side, int steps) {
        var level = test.getLevel();
        var outward = SwitchLayout.lateral(Turntable.heading(bearing)).scale(side);
        var button = new Turntable.Button(side, steps);
        var target = button.bounds(bearing).getCenter().add(Vec3.atLowerCornerOf(floor));
        var hit = level.clip(new ClipContext(target.add(outward.scale(0.25)), target,
            ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        test.assertTrue(hit.getType() == HitResult.Type.BLOCK, "The visible turntable button can be selected");
        var state = level.getBlockState(hit.getBlockPos());
        test.assertTrue(state.is(Trainmod.TURNTABLE.get()) && Trainmod.TURNTABLE.get()
            .useWithoutItem(state, level, hit.getBlockPos(), player, hit).consumesAction(), "Right-click activates the button");
    }

    private static UseOnContext click(ServerPlayer player, BlockPos pos, double x, double z) {
        return new UseOnContext(player, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atLowerCornerOf(pos).add(x, 1, z), Direction.UP, pos, false));
    }
}
