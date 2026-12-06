package org.ja4.trainmod;

import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class HelixBlueprintGameTest {
    private HelixBlueprintGameTest() {}

    static void buildsBothDirections(GameTestHelper test) {
        var level = test.getLevel();
        var entry = test.absolutePos(new BlockPos(4, 110, 16));
        var player = test.makeMockServerPlayerInLevel();
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atBottomCenterOf(entry.west(4)));
        player.setYRot(0);
        var track = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.CURVE_MEDIUM_GRADE).get();
        var interior = entry.south(2).above();
        var core = entry.offset(12, 3, 0);
        var outside = entry.west(4).above(3);
        var bedrock = entry.south(3).above(2);
        var chest = entry.east().south(2).above();
        level.setBlockAndUpdate(interior, Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(core, Blocks.DIAMOND_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(outside, Blocks.GOLD_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(bedrock, Blocks.BEDROCK.defaultBlockState());
        level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
        ((ChestBlockEntity) level.getBlockEntity(chest)).setItem(0, new ItemStack(Items.GRAVEL, 6));
        RailwayGameTests.piece(level, entry.north(12), TrackGeometry.Kind.STRAIGHT_12, 0, true);
        var up = Trainmod.ASCENDING_HELIX.get();
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(up));
        var hit = new BlockHitResult(TrackGeometry.origin(entry.north()), Direction.UP, entry.north(), false);
        var context = new UseOnContext(player, InteractionHand.MAIN_HAND, hit);
        test.assertTrue(!up.useOn(context).consumesAction() && level.getBlockState(interior).is(Blocks.DIRT)
            && level.getBlockState(entry).isAir(), "A blueprint without supplies leaves the site intact");

        for (int count = 0; count < 8; count++) player.getInventory().add(new ItemStack(track));
        for (int stack = 0; stack < 32; stack++) player.getInventory().add(new ItemStack(Items.STONE_BRICKS, 64));
        test.assertTrue(!up.useOn(context).consumesAction() && level.getBlockState(bedrock).is(Blocks.BEDROCK)
            && level.getBlockState(chest).is(Blocks.CHEST) && level.getBlockState(entry).isAir()
            && player.getInventory().countItem(track) == 8 && player.getInventory().countItem(Items.STONE_BRICKS) == 32 * 64,
            "Bedrock in the passage stops the blueprint without changing the site or using materials");
        level.removeBlock(bedrock, false);
        var bedrockRoadbed = entry.south(2).west().below();
        level.setBlockAndUpdate(bedrockRoadbed, Blocks.BEDROCK.defaultBlockState());
        test.assertTrue(up.useOn(context).consumesAction() && level.getBlockState(entry.north(8).below()).is(Blocks.STONE),
            "The ascending helix attaches to a long straight and preserves its roadbed through the portal");
        test.assertTrue(level.getBlockState(interior).isAir() && level.getBlockState(chest).isAir()
            && level.getBlockState(bedrockRoadbed).is(Blocks.BEDROCK), "The blueprint clears the passage and builds on the bedrock roadbed");
        test.assertTrue(level.getBlockState(core).is(Blocks.DIAMOND_BLOCK) && level.getBlockState(outside).is(Blocks.GOLD_BLOCK),
            "The blueprint preserves the core and outside of the helix: " + level.getBlockState(core) + ", " + level.getBlockState(outside));
        test.assertTrue(player.getInventory().countItem(Items.DIRT) == 1 && player.getInventory().countItem(Items.CHEST) == 1
            && player.getInventory().countItem(Items.GRAVEL) == 6, "Excavated drops include the chest and all six pieces of gravel: "
                + player.getInventory().countItem(Items.DIRT) + ", " + player.getInventory().countItem(Items.CHEST)
                + ", " + player.getInventory().countItem(Items.GRAVEL));
        test.assertTrue(player.getInventory().countItem(track) == 0
            && player.getInventory().countItem(Items.STONE_BRICKS) < 32 * 64 && player.getMainHandItem().is(up),
            "Building consumes the curve kits and masonry and keeps the reusable blueprint");
        test.assertTrue(level.getBlockState(entry.south(2).below()).is(Blocks.STONE_BRICKS)
            && level.getBlockState(entry.south(2).east().below()).is(Blocks.STONE_BRICKS)
            && level.getBlockState(entry.south(3).above(4)).is(Blocks.STONE_BRICKS),
            "The first incline has a three-block-wide masonry bed and an overhead ceiling");
        var start = RailwayGameTests.at(level, entry.north());
        var curve = TrackGeometry.Kind.CURVE_MEDIUM_GRADE.shape(0, true).routes().getFirst();
        var high = RailNetwork.advance(level, start, 8 * curve.length);
        test.assertTrue(high != null && high.point().y > entry.getY() + 7.9
            && high.trackCell().equals(entry.north().above(8)), "A connected full turn of medium curves rises eight blocks");

        player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
        player.setYRot(-90);
        var offsetUpperClick = entry.north().above(9).east();
        test.assertTrue(up.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(offsetUpperClick), Direction.UP, offsetUpperClick, false))).consumesAction(),
            "An offset click facing away from the seam still extends the helix upward");
        var doubleHigh = RailNetwork.advance(level, start, 16 * curve.length);
        test.assertTrue(doubleHigh != null && doubleHigh.trackCell().equals(entry.north().above(16)),
            "The upward extension aligns the second turn exactly with the first");
        var bore = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.TUNNEL_BORE).get(), level, TrainVehicle.Kind.TUNNEL_BORE);
        for (double distance = 1; distance < 16 * curve.length - 1; distance += 0.5) {
            var position = RailNetwork.advance(level, start, distance);
            test.assertTrue(position != null && bore.canMoveTo(level, position, Set.of()),
                "Tall and long rolling stock clears the stacked tunnel at " + (position == null ? distance : position.point()));
        }

        var top = entry.east(23).north().above(39);
        player.setPos(Vec3.atBottomCenterOf(top.west(4)));
        player.setYRot(180);
        var buried = top.west().north(2);
        level.setBlockAndUpdate(buried, Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(top.below(), Blocks.STONE.defaultBlockState());
        var down = Trainmod.COUNTERCLOCKWISE_DESCENDING_HELIX.get();
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(down));
        var surface = new UseOnContext(player, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atBottomCenterOf(top), Direction.UP, top.below(), false));
        test.assertTrue(down.useOn(surface).consumesAction() && level.getBlockState(buried).isAir(),
            "The descending blueprint excavates from the clicked ground level: " + level.getBlockState(buried));
        var bottom = level.getBlockState(top.south().below(8));
        test.assertTrue(bottom.is(Trainmod.TRACK.get(TrackGeometry.Kind.CURVE_MEDIUM_GRADE).get())
            && bottom.getValue(TrackBlock.HAND) == net.minecraft.world.level.block.state.properties.ChestType.RIGHT,
            "The counterclockwise descent uses the mirrored layout");
        var reverse = RailNetwork.locate(level, top, TrackGeometry.origin(top), new Vec3(0, 0, -1));
        var low = RailNetwork.advance(level, reverse, 8 * curve.length - 1);
        test.assertTrue(low != null && low.point().y < top.getY() - 7.6 && low.trackCell().equals(top.south().below(8)),
            "The descending entrance connects to the bottom of the same full turn");
        var offsetLowerClick = top.south().below(8).west();
        test.assertTrue(down.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(offsetLowerClick), Direction.UP, offsetLowerClick, false))).consumesAction(),
            "A click beside the lower track extends the same helix downward");
        var doubleLow = RailNetwork.advance(level, reverse, 16 * curve.length - 1);
        test.assertTrue(doubleLow != null && doubleLow.trackCell().equals(top.south().below(16)),
            "The downward extension remains on the same axis and winding");
        var worldFloor = entry.atY(level.getMinY() + 4);
        level.setBlockAndUpdate(worldFloor, Blocks.STONE.defaultBlockState());
        test.assertTrue(!down.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(worldFloor), Direction.UP, worldFloor, false))).consumesAction()
            && level.getBlockState(worldFloor).is(Blocks.STONE), "A turn that crosses the build limit leaves the site intact");
        level.getServer().getPlayerList().remove(player);
        test.succeed();
    }
}
