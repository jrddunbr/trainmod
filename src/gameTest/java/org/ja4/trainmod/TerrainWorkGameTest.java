package org.ja4.trainmod;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

final class TerrainWorkGameTest {
    private TerrainWorkGameTest() {}

    static void submergedBore(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(8, 44, 7));
        for (int row = -8; row <= 0; row++) RailwayGameTests.straight(level, start.south(row), 0);
        var dryBulkhead = start.north().above(2);
        level.setBlockAndUpdate(dryBulkhead, Trainmod.BORE_BULKHEAD.get().defaultBlockState());
        for (var cell : BlockPos.betweenClosed(start.offset(-3, -1, 1), start.offset(3, 5, 15))) {
            level.setBlock(cell, Blocks.WATER.defaultBlockState(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
        }
        // The first part is prelaid track. The remainder requires the bore to lay new rail.
        for (int row = 1; row <= 3; row++) RailwayGameTests.straight(level, start.south(row), 0);
        var bore = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, start.north(2));
        var regulator = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BALLAST_CAR, start.north(5));
        regulator.moveToRail(RailNetwork.advance(level, bore.cursor(), -(bore.kind.length + regulator.kind.length) / 2));
        var driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        regulator.cargo.setItem(0, new ItemStack(Items.GRAVEL, 64));
        regulator.toggleBallastWork(driver);
        RailwayAdditionsGameTest.couple(driver, bore, -1, regulator, 1);
        test.assertTrue(bore.coupledId(1) == regulator.getId(), "The work train couples a stocked regulator behind the bore");
        driver.setPos(bore.position());
        test.assertTrue(driver.startRiding(bore), "Board the bore at the submerged approach");
        try {
            for (int tick = 0; tick < 128; tick++) {
                bore.receiveControls(driver, tick == 0 ? (byte) (TrainControls.WORK | TrainControls.FORWARD) : TrainControls.FORWARD);
                bore.tick();
            }
            test.assertTrue(bore.getZ() > start.getZ() + 6, "The bore advances from existing track into a water-filled cut");
            test.assertTrue(level.getBlockState(dryBulkhead).isAir(), "The bore removes its temporary cap after the water has drained");
            for (int row = 1; row <= 6; row++) {
                var rail = start.south(row);
                var lining = Math.floorMod(rail.getZ(), 4) == 0 ? Blocks.STONE_BRICKS : Blocks.GLASS;
                test.assertTrue(RailNetwork.railAt(level, rail) != null, "The cut retains usable track at row " + row);
                test.assertTrue(level.getBlockState(rail.east(2).above()).is(lining)
                    && level.getBlockState(rail.west(2).above()).is(lining)
                    && level.getBlockState(rail.above(4)).is(lining),
                    "Glass and support rings form the side walls and roof at row " + row);
                test.assertTrue(level.getFluidState(rail.above()).isEmpty() && level.getFluidState(rail.east()).isEmpty(),
                    "The tunnel interior is dry at row " + row);
                level.scheduleTick(rail.east(3).above(), net.minecraft.world.level.material.Fluids.WATER, 1);
            }
        } finally {
            driver.stopRiding();
            level.getServer().getPlayerList().remove(driver);
            bore.discard();
            regulator.discard();
        }
        test.runAfterDelay(20, () -> {
            for (int row = 1; row <= 6; row++) {
                test.assertTrue(level.getFluidState(start.south(row).east().above()).isEmpty(),
                    "Running water stays outside the completed tunnel");
            }
            test.succeed();
        });
    }

    static void footings(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 210, 7));
        var ballastRail = root.west(5);
        var deck = ballastRail.below();
        var ballast = Trainmod.BALLAST.get();
        var driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        try {
            RailwayGameTests.straight(level, ballastRail, 0);
            level.setBlockAndUpdate(deck, Blocks.COBBLESTONE.defaultBlockState());
            level.setBlockAndUpdate(deck.below(5), Blocks.STONE.defaultBlockState());
            for (int depth = 1; depth <= 4; depth++) {
                level.setBlock(deck.below(depth), Blocks.WATER.defaultBlockState(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
            }
            test.assertTrue(BridgeWork.survey(level, deck, Direction.SOUTH).depths().isEmpty(),
                "The bridge survey leaves shallow water fill to the ballast regulator");
            var inventory = new SimpleContainer(9);
            int used = TrackWork.ballast(level, driver, deck, 5 * TrackWork.BALLAST_PORTIONS,
                TrainVehicle.BallastMode.NARROW, List.of(inventory));
            test.assertTrue(used == 5 * TrackWork.BALLAST_PORTIONS, "The regulator fills from the seabed up to the track");
            for (int depth = 0; depth <= 4; depth++) {
                test.assertTrue(level.getBlockState(deck.below(depth)).is(ballast), "Ballast displaces water at depth " + depth);
            }

            var kind = TrackGeometry.Kind.STRAIGHT_8;
            RailwayGameTests.piece(level, root, kind, 0, true);
            var firstDeck = root.south().below();
            for (int row = 1; row <= 6; row++) {
                level.setBlockAndUpdate(root.south(row).below(), Blocks.COBBLESTONE.defaultBlockState());
            }
            var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BRIDGE_CAR, root);
            try {
                var crossing = BridgeWork.survey(level, firstDeck, Direction.SOUTH);
                test.assertTrue(crossing.depths().size() == 6 && crossing.design() == BridgeWork.Design.STEEL,
                    "Temporary pads do not conceal the gap underneath a multiblock track kit");
                var issue = BridgeWork.ahead(level, driver, car, RailwayGameTests.at(level, root), 0.1, car.kind.length);
                test.assertTrue(issue == null && level.getBlockState(firstDeck).is(Trainmod.WIDE_STEEL_GIRDER.get()),
                    "The bridge car builds a steel span under the existing long straight");
                var island = firstDeck.below(8);
                test.assertTrue(level.getBlockState(island).is(Blocks.DIRT)
                    && level.getBlockState(island.east(5)).is(Blocks.DIRT)
                    && level.getBlockState(island.below()).is(Blocks.STONE)
                    && level.getBlockState(island.above()).is(Blocks.STONE_BRICKS),
                    "A wide dirt and stone island anchors the pier eight blocks below the deck");
            } finally {
                car.discard();
            }
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }
}
