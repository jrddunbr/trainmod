package org.ja4.trainmod;

import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.network.FilteredText;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignTextSlot;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

final class PassengerStationGameTest {
    static void run(GameTestHelper test) {
        var level = test.getLevel();
        var mix = CraftingInput.of(3, 2, List.of(new ItemStack(Items.SAND), new ItemStack(Items.WATER_BUCKET),
            new ItemStack(Items.SAND), new ItemStack(Items.DIRT), new ItemStack(Items.DIRT), new ItemStack(Items.DIRT)));
        var recipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, mix, level).orElseThrow().value();
        var slabs = recipe.assemble(mix);
        test.assertTrue(slabs.is(Trainmod.STATION_PLATFORM.get().asItem()) && slabs.getCount() == 4
            && recipe.getRemainingItems(mix).get(1).is(Items.BUCKET),
            "Dirt, sand, and water craft four concrete slabs and return the empty bucket");
        BlockPos rail = test.absolutePos(new BlockPos(-96, 110, 96));
        BlockPos platform = rail.east();
        RailwayGameTests.piece(level, rail.north(5), TrackGeometry.Kind.STRAIGHT_12, 0, true);
        for (int z = -3; z <= 3; z++) {
            level.setBlockAndUpdate(platform.south(z), Trainmod.STATION_PLATFORM_EDGE.get().defaultBlockState()
                .setValue(HorizontalDirectionalBlock.FACING, Direction.WEST));
            level.setBlockAndUpdate(platform.east().south(z), Trainmod.STATION_PLATFORM.get().defaultBlockState());
        }
        var edge = level.getBlockState(platform).getCollisionShape(level, platform);
        double underside = edge.min(Direction.Axis.Y);
        test.assertTrue(edge.max(Direction.Axis.Y) == 0.5
            && edge.min(Direction.Axis.X) == 0 && edge.max(Direction.Axis.X) == 1
            && edge.min(Direction.Axis.Z) == 0 && edge.max(Direction.Axis.Z) == 1
            && underside > RailMesh.TIE_HEIGHT && underside > BallastProfile.CREST,
            "The half-block platform edge ends at the block boundary with room for ties and ballast underneath");
        BlockPos bench = platform.east().north().above();
        BlockPos lamp = bench.north();
        BlockPos sign = platform.east().above();
        BlockPos booth = sign.south(2);
        var first = test.makeMockPlayer(GameType.SURVIVAL);
        var second = test.makeMockPlayer(GameType.SURVIVAL);
        first.absSnapRotationTo(Direction.SOUTH.toYRot(), 0);
        first.setPos(Vec3.atBottomCenterOf(platform.north().above()));
        second.setPos(Vec3.atBottomCenterOf(platform.south().above()));

        place(test, first, bench, Trainmod.STATION_BENCH.get());
        var lampInstaller = test.makeMockServerPlayerInLevel();
        try {
            lampInstaller.setPos(Vec3.atBottomCenterOf(platform.south().above()));
            level.setBlockAndUpdate(lamp.above(3), Blocks.STONE.defaultBlockState());
            lampInstaller.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.STATION_LAMP.get().asItem()));
            var lampPlacement = lampInstaller.getMainHandItem().useOn(new UseOnContext(lampInstaller, InteractionHand.MAIN_HAND,
                hit(lamp.below(), Direction.UP)));
            test.assertTrue(!lampPlacement.consumesAction() && level.getBlockState(lamp).isAir(),
                "The lamp cannot place through a blocked head");
            level.removeBlock(lamp.above(3), false);
            place(test, lampInstaller, lamp, Trainmod.STATION_LAMP.get());
            test.assertTrue(level.getBlockState(lamp.above(3)).getLightEmission() == 14
                && level.getBlockState(lamp).getLightEmission() == 0, "The gooseneck lamp lights from its shade");
            level.removeBlock(lamp.above(2), false);
            test.assertTrue(level.getBlockState(lamp).isAir() && level.getBlockState(lamp.above(3)).isAir(),
                "Breaking a lamp section removes the rest of the lamp");
        } finally {
            level.getServer().getPlayerList().remove(lampInstaller);
        }
        BlockPos nextBench = bench.west();
        BlockPos opposedBench = bench.east();
        level.setBlockAndUpdate(opposedBench.below(), Trainmod.STATION_PLATFORM.get().defaultBlockState());
        place(test, first, nextBench, Trainmod.STATION_BENCH.get());
        level.setBlockAndUpdate(opposedBench, level.getBlockState(bench)
            .setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH));
        var benchState = level.getBlockState(bench);
        var benchShape = benchState.getShape(level, bench, CollisionContext.empty());
        test.assertTrue(benchShape.min(Direction.Axis.X) == 0 && benchShape.max(Direction.Axis.X) < 1
            && benchShape.min(Direction.Axis.Y) == -0.5, "Only benches facing the same way join on the same slab surface");
        benchState.useWithoutItem(level, first, hit(bench, Direction.NORTH));
        test.assertTrue(first.getVehicle() instanceof StationSeat, "Right-clicking the bench seats a player");
        var seat = (StationSeat) first.getVehicle();
        benchState.useWithoutItem(level, second, hit(bench, Direction.NORTH));
        test.assertTrue(second.getVehicle() == null, "An occupied bench segment cannot seat another player");
        level.getBlockState(nextBench).useWithoutItem(level, second, hit(nextBench, Direction.NORTH));
        test.assertTrue(second.getVehicle() instanceof StationSeat, "Each connected segment has its own seat");
        second.stopRiding();
        level.removeBlock(nextBench, false);
        level.removeBlock(bench, false);
        seat.tick();
        test.assertTrue(first.getVehicle() == null && seat.isRemoved(), "Removing a bench releases its rider");

        place(test, first, sign, Trainmod.STATION_SIGN.get());
        level.setBlockAndUpdate(sign, level.getBlockState(sign).setValue(StandingSignBlock.ROTATION, 4));
        RailwayGameTests.straight(level, rail.east(3), 0);
        var signEntity = (StationSign.Board) level.getBlockEntity(sign);
        test.assertTrue(signEntity != null && signEntity.getType() == Trainmod.STATION_SIGN_ENTITY.get(),
            "Station signs use a working sign block entity");
        signEntity.setAllowedPlayerEditor(first.getUUID());
        signEntity.updateSignText(first, SignTextSlot.FRONT, List.of(FilteredText.passThrough("PENNSYLVANIA"),
            FilteredText.passThrough("UNION STATION"), FilteredText.EMPTY, FilteredText.EMPTY));
        test.assertTrue(signEntity.getText(SignTextSlot.FRONT).getMessages(false).get(1).getString().equals("UNION STATION"),
            "The standard sign editor can save a station name");
        var destinations = StationDestinations.get(level);
        var stop = destinations.at(sign);
        test.assertTrue(stop != null && stop.rail().equals(rail.north(5)) && stop.name().equals("PENNSYLVANIA UNION STATION"),
            "The station destination picks the nearest forward rail and ignores the closer track behind it");

        level.setBlockAndUpdate(booth.above(), Blocks.STONE.defaultBlockState());
        first.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.TICKET_BOOTH.get().asItem()));
        var obstructed = first.getMainHandItem().useOn(new UseOnContext(first, InteractionHand.MAIN_HAND,
            hit(booth.below(), Direction.UP)));
        test.assertTrue(!obstructed.consumesAction() && level.getBlockState(booth).isAir()
            && first.getMainHandItem().getCount() == 1, "The booth requires both blocks of space");
        level.removeBlock(booth.above(), false);
        place(test, first, booth, Trainmod.TICKET_BOOTH.get());
        var upper = level.getBlockState(booth.above());
        test.assertTrue(upper.is(Trainmod.TICKET_BOOTH) && upper.getValue(DoublePlantBlock.HALF) == DoubleBlockHalf.UPPER
            && upper.getValue(HorizontalDirectionalBlock.FACING) == level.getBlockState(booth).getValue(HorizontalDirectionalBlock.FACING),
            "The booth places the window with the same orientation as the counter");
        first.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        test.assertTrue(TicketBooth.issue(level, first, stop.id()),
            "The ticket booth accepts a valid station destination");
        test.assertTrue(first.getInventory().countItem(Trainmod.PASSENGER_TICKET.get()) == 1,
            "The booth issues a passenger ticket to a player with empty hands");

        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.OPEN_PASSENGER_CAR, rail);
        test.assertTrue(coach.kind.length == TrainVehicle.Kind.LONG_FLATCAR.length, "The open coach uses the long flatcar length");
        first.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        coach.interact(first, InteractionHand.MAIN_HAND, new Vec3(0.4, 0.73, -0.85));
        coach.interact(second, InteractionHand.MAIN_HAND, new Vec3(0.4, 0.73, 0.85));
        var third = test.makeMockPlayer(GameType.SURVIVAL);
        coach.interact(third, InteractionHand.MAIN_HAND, new Vec3(0.4, 0.73, 0.85));
        test.assertTrue(first.getVehicle() == coach && second.getVehicle() == coach && third.getVehicle() == null
            && coach.getPassengerRidingPosition(first).distanceToSqr(coach.getPassengerRidingPosition(second)) > 1,
            "Two riders can board opposite seats from the side and a third cannot board");
        for (int z = -2; z <= 2; z++) {
            level.setBlockAndUpdate(rail.west().south(z), Blocks.STONE.defaultBlockState());
        }
        for (var rider : List.of(first, second)) {
            coach.positionRider(rider);
            int seatZ = rider.getBlockZ();
            rider.stopRiding();
            test.assertTrue(rider.getBlockX() == platform.getX() && rider.getY() == platform.getY() + 0.5
                && rider.getBlockZ() == seatZ, "Each rider dismounts onto the platform beside their seat");
        }
        coach.discard();
        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, rail);
        level.setBlockAndUpdate(platform.above(), Blocks.STONE.defaultBlockState());
        test.assertTrue(third.startRiding(engine), "The engineer boards the locomotive");
        engine.positionRider(third);
        third.stopRiding();
        test.assertTrue(third.getBlockX() == platform.getX() && third.getY() == platform.getY() + 0.5
            && Math.abs(third.getBlockZ() - platform.getZ()) == 1,
            "The engineer dismounts onto the nearest clear platform slab when the adjacent one is blocked");
        level.removeBlock(platform.above(), false);
        engine.discard();
        var bore = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, rail);
        test.assertTrue(bore.canMoveTo(level, RailwayGameTests.at(level, rail), Set.of(bore.getUUID())),
            "The narrowed tunnel bore clears the loading-gauge platform edge");
        bore.discard();
        level.removeBlock(rail.north(5), false);
        RailwayGameTests.straight(level, rail.west(7), 0);
        signEntity.refresh(level);
        test.assertTrue(destinations.at(sign) == null, "A track nine blocks in front does not create a destination: "
            + destinations.at(sign));
        RailwayGameTests.straight(level, rail.west(6), 0);
        signEntity.refresh(level);
        test.assertTrue(destinations.at(sign) != null && destinations.at(sign).rail().equals(rail.west(6)),
            "A track exactly eight blocks in front can be a destination");
        level.removeBlock(sign, false);
        test.assertTrue(destinations.at(sign) == null, "Breaking a station sign removes its destination");
        level.removeBlock(booth.above(), false);
        test.assertTrue(level.getBlockState(booth).isAir(), "Breaking either booth half removes the other half");
        walkAboard(test);
        test.succeed();
    }

    private static void walkAboard(GameTestHelper test) {
        // Keep the collision fixture in the test's ticking chunks. The remote station keeps its isolated sign search.
        var level = test.getLevel();
        BlockPos rail = test.absolutePos(new BlockPos(2, 314, 3));
        BlockPos platform = rail.east();
        RailwayGameTests.straight(level, rail, 0);
        level.setBlockAndUpdate(platform, Trainmod.STATION_PLATFORM_EDGE.get().defaultBlockState()
            .setValue(HorizontalDirectionalBlock.FACING, Direction.WEST));
        var coach = RailwayGameTests.vehicle(level, TrainVehicle.Kind.OPEN_PASSENGER_CAR, rail);
        var walker = test.makeMockServerPlayerInLevel();
        try {
            walker.setPos(Vec3.atBottomCenterOf(platform).add(0, 0.5, 0));
            walker.setOnGround(true);
            walker.move(MoverType.SELF, new Vec3(-1, -0.1, 0));
            walker.move(MoverType.SELF, new Vec3(0, -0.3, 0));
            test.assertTrue(walker.getVehicle() == null && walker.onGround()
                && Math.abs(walker.getX() - coach.getX()) < 1e-5
                && Math.abs(walker.getY() - coach.getY() - VehicleModels.DECK_TOP / 16.0) < 1e-5
                && level.noCollision(walker), "A standing player can walk directly from the platform onto the coach deck: "
                    + walker.position() + ", coach=" + coach.position() + ", grounded=" + walker.onGround());
            var start = coach.cursor();
            var onDeck = walker.position();
            coach.moveToRail(RailNetwork.advance(level, start, 0.25));
            test.assertTrue(walker.getVehicle() == null
                && walker.position().subtract(onDeck).distanceToSqr(coach.position().subtract(start.point())) < 1e-8,
                "The moving coach carries a player standing on its deck");
        } finally {
            level.getServer().getPlayerList().remove(walker);
            coach.discard();
            level.removeBlock(platform, false);
            level.removeBlock(rail, false);
            level.removeBlock(rail.below(), false);
        }
    }

    private static void place(GameTestHelper test, Player player, BlockPos pos, Block block) {
        var stack = new ItemStack(block.asItem());
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var result = stack.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit(pos.below(), Direction.UP)));
        test.assertTrue(result.consumesAction() && test.getLevel().getBlockState(pos).is(block),
            "The " + block.getName().getString() + " can be placed on the platform. Result: " + result
                + ", state: " + test.getLevel().getBlockState(pos));
    }

    private static BlockHitResult hit(BlockPos pos, Direction face) {
        return new BlockHitResult(Vec3.atCenterOf(pos).relative(face, 0.5), face, pos, false);
    }
}
