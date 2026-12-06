package org.ja4.trainmod;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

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
        bore.supplies.setItem(TrainVehicle.BORE_FUEL_SLOT, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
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

    static void netherRailwayWork(GameTestHelper test) {
        var level = test.getLevel();
        var recipeId = ResourceKey.create(Registries.RECIPE, Identifier.fromNamespaceAndPath(Trainmod.ID, "nether_ballast_stonecutter"));
        var recipe = level.getServer().getRecipeManager().byKey(recipeId).orElseThrow().value();
        var cutRock = new SingleRecipeInput(new ItemStack(Items.NETHERRACK));
        test.assertTrue(recipe instanceof StonecutterRecipe cutter && cutter.matches(cutRock, level)
            && cutter.assemble(cutRock).is(Trainmod.NETHER_BALLAST.get()) && cutter.assemble(cutRock).getCount() == 2,
            "The stonecutter turns one netherrack into two Nether Ballast");

        var rail = test.absolutePos(new BlockPos(8, 70, 9));
        RailwayGameTests.piece(level, rail, TrackGeometry.Kind.UNBALLASTED_STRAIGHT, 0, true);
        level.setBlockAndUpdate(rail.below(2), Blocks.STONE.defaultBlockState());
        var regulator = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BALLAST_CAR, rail);
        var driver = test.makeMockServerPlayerInLevel();
        try {
            for (int step = 0; step < 3; step++) regulator.cycleBallastMode();
            regulator.cargo.setItem(0, new ItemStack(Items.NETHERRACK, 3));
            regulator.cargo.setItem(1, new ItemStack(Trainmod.NETHER_BALLAST.get()));
            regulator.cargo.setItem(2, new ItemStack(Items.GRAVEL));
            regulator.regulate(level, driver, rail.below());
            test.assertTrue(regulator.ballastMode() == TrainVehicle.BallastMode.NETHER && regulator.ballastRemainder() == 7
                && regulator.cargo.countItem(Items.NETHERRACK) == 0 && regulator.cargo.countItem(Items.GRAVEL) == 1,
                "The Nether setting spends netherrack on the foundation and one eighth of a Nether Ballast on the ties");
            test.assertTrue(TrackBlock.netherBallasted(level.getBlockState(rail)) && TrackBlock.ballasted(level.getBlockState(rail)),
                "Nether Ballast finishes the running rail as a separate ballast material");
            for (int side = -1; side <= 1; side++) {
                test.assertTrue(level.getBlockState(rail.below().east(side)).is(Blocks.NETHERRACK)
                    && level.getBlockState(rail.below(2).east(side)).is(side == 0 ? Blocks.STONE : Blocks.AIR),
                    "The Nether foundation is three blocks wide and one layer deep");
            }
            regulator.cycleBallastMode();
            test.assertTrue(regulator.ballastRemainder() == 0, "Ordinary ballast and Nether Ballast use separate reserves");
        } finally {
            regulator.discard();
            level.getServer().getPlayerList().remove(driver);
        }

        var nether = level.getServer().getLevel(Level.NETHER);
        var regulatorType = Trainmod.VEHICLES.get(TrainVehicle.Kind.BALLAST_CAR).get();
        var netherRegulator = new TrainVehicle(regulatorType, nether, TrainVehicle.Kind.BALLAST_CAR);
        test.assertTrue(netherRegulator.ballastMode() == TrainVehicle.BallastMode.NETHER,
            "An existing Narrow regulator defaults to Nether operation on entering the Nether");
        netherRegulator.cycleBallastMode();
        test.assertTrue(netherRegulator.ballastMode() == TrainVehicle.BallastMode.TRACK_ONLY,
            "Nether regulators can switch to Track Only without enabling an Overworld slope");
        var save = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, nether.registryAccess());
        netherRegulator.addAdditionalSaveData(save);
        var overworldRegulator = new TrainVehicle(regulatorType, level, TrainVehicle.Kind.BALLAST_CAR);
        overworldRegulator.readAdditionalSaveData(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), save.buildResult()));
        test.assertTrue(overworldRegulator.ballastMode() == TrainVehicle.BallastMode.NARROW,
            "Changing Nether settings preserves the Overworld selection across a save");
        var deck = new BlockPos(104, 150, 104);
        for (int side = -16; side <= 16; side += 16) nether.getChunkAt(deck.east(side));
        for (int row = -4; row <= 7; row++) {
            for (int side = -2; side <= 2; side++) {
                nether.setBlockAndUpdate(deck.offset(side, -4, row), Blocks.NETHERRACK.defaultBlockState());
                if (row < 0 || row > 3) nether.setBlockAndUpdate(deck.offset(side, 0, row), Blocks.NETHERRACK.defaultBlockState());
            }
        }
        var deckFire = deck.above();
        var footingFire = deck.below(3);
        var approachFire = deck.south(4).above();
        var shoulder = deck.south(2).east();
        var raisedRailCell = deck.south().above();
        var sprouts = shoulder.above(3);
        var roots = approachFire.east();
        var canopy = deck.south(3).above();
        nether.setBlockAndUpdate(deck, Blocks.GRAVEL.defaultBlockState());
        nether.setBlockAndUpdate(deckFire, Blocks.FIRE.defaultBlockState());
        nether.setBlockAndUpdate(footingFire.below(), Blocks.SOUL_SOIL.defaultBlockState());
        nether.setBlockAndUpdate(footingFire, Blocks.SOUL_FIRE.defaultBlockState());
        nether.setBlockAndUpdate(approachFire, Blocks.FIRE.defaultBlockState());
        nether.setBlockAndUpdate(shoulder, Blocks.NETHERRACK.defaultBlockState());
        nether.setBlockAndUpdate(shoulder.above(), Blocks.WARPED_WART_BLOCK.defaultBlockState());
        nether.setBlockAndUpdate(shoulder.above(2), Blocks.WARPED_NYLIUM.defaultBlockState());
        nether.setBlockAndUpdate(sprouts, Blocks.NETHER_SPROUTS.defaultBlockState());
        nether.setBlockAndUpdate(raisedRailCell, Blocks.CRIMSON_NYLIUM.defaultBlockState());
        nether.setBlockAndUpdate(roots.below(), Blocks.CRIMSON_NYLIUM.defaultBlockState());
        nether.setBlockAndUpdate(roots, Blocks.CRIMSON_ROOTS.defaultBlockState());
        nether.setBlockAndUpdate(canopy, Blocks.NETHER_WART_BLOCK.defaultBlockState());
        test.assertTrue(nether.getBlockState(deckFire).is(Blocks.FIRE) && nether.getBlockState(footingFire).is(Blocks.SOUL_FIRE)
            && nether.getBlockState(approachFire).is(Blocks.FIRE), "Both kinds of fire are present before the bridge survey");
        test.assertTrue(nether.getBlockState(roots).is(Blocks.CRIMSON_ROOTS) && nether.getBlockState(sprouts).is(Blocks.NETHER_SPROUTS),
            "The Nether forest plants are present before the bridge survey");
        var stock = new SimpleContainer(9);
        stock.setItem(0, new ItemStack(Items.STONE, 64));
        stock.setItem(1, new ItemStack(Items.STONE_BRICKS, 64));
        stock.setItem(2, new ItemStack(Trainmod.RAIL.get(), 32));
        stock.setItem(3, new ItemStack(Trainmod.TIE_BUNDLE.get(), 16));
        var engineer = FakePlayerFactory.getMinecraft(nether);
        var crossing = BridgeWork.survey(nether, deck, Direction.SOUTH);
        test.assertTrue(crossing.depths().size() == 4 && crossing.design() == BridgeWork.Design.MASONRY,
            "The bridge survey handles gaps deeper than the Nether regulator's single row");
        var issue = BridgeWork.build(nether, engineer, List.of(stock), deck, Direction.SOUTH, crossing, crossing.design());
        test.assertTrue(issue != null && issue.key().equals("bridge_supplies") && nether.getBlockState(deck).is(Blocks.GRAVEL)
            && nether.getBlockState(deckFire).is(Blocks.FIRE) && nether.getBlockState(shoulder.above()).is(Blocks.WARPED_WART_BLOCK),
            "An unfunded Nether crossing leaves the fire and terrain in place");
        stock.setItem(4, new ItemStack(Items.NETHER_BRICKS, 64));
        stock.setItem(5, new ItemStack(Items.NETHER_BRICKS, 64));
        stock.setItem(6, new ItemStack(Items.NETHER_BRICKS, 64));
        stock.setItem(7, new ItemStack(Items.NETHER_BRICKS, 64));
        issue = BridgeWork.build(nether, engineer, List.of(stock), deck, Direction.SOUTH, crossing, crossing.design());
        test.assertTrue(issue == null && nether.getBlockState(deck).is(Blocks.NETHER_BRICKS)
            && nether.getBlockState(deck.below()).is(Blocks.NETHER_BRICKS) && stock.countItem(Items.STONE_BRICKS) == 64,
            "A funded Nether crossing uses Nether Bricks throughout its masonry. Result: " + issue);
        var bridgeRail = Trainmod.TRACK.get(TrackGeometry.Kind.BRIDGE_STRAIGHT).get();
        test.assertTrue(nether.getBlockState(deckFire).is(bridgeRail) && nether.getBlockState(footingFire).is(Blocks.STONE)
            && nether.getBlockState(approachFire).isAir(), "The bridge clears fire from the deck, pier footing, and approach");
        test.assertTrue(nether.getBlockState(shoulder).is(Blocks.NETHER_BRICKS) && nether.getBlockState(shoulder.above()).isAir()
            && nether.getBlockState(shoulder.above(2)).isAir() && nether.getBlockState(raisedRailCell).is(bridgeRail),
            "The deck and rail continue through uneven terrain within the track clearance");
        test.assertTrue(nether.getBlockState(sprouts).isAir() && nether.getBlockState(roots).isAir()
            && nether.getBlockState(roots.below()).is(Blocks.CRIMSON_NYLIUM) && nether.getBlockState(canopy).is(bridgeRail),
            "The bridge clears roots, sprouts, and fungal canopy while keeping the solid bank");
        test.assertTrue(!nether.getEntitiesOfClass(ItemEntity.class, new AABB(deck).inflate(4),
            item -> item.getItem().is(Items.NETHERRACK) || item.getItem().is(Items.GRAVEL)).isEmpty(),
            "Excess excavated material drops beside the bridge when there is no freight space");
        netherBridgeApproach(test, nether, deck.east(16).north());
        test.succeed();
    }

    private static void netherBridgeApproach(GameTestHelper test, ServerLevel nether, BlockPos deck) {
        nether.getChunkAt(deck.east(16));
        for (int row = -4; row <= 8; row++) {
            for (int side = -2; side <= 2; side++) {
                nether.setBlockAndUpdate(deck.offset(side, -4, row), Blocks.NETHERRACK.defaultBlockState());
                if (row < 0 || row > 4) nether.setBlockAndUpdate(deck.offset(side, 0, row), Blocks.NETHERRACK.defaultBlockState());
            }
        }
        var middle = deck.south(2);
        var shoulder = middle.east();
        var footing = middle.below(2);
        var obstruction = middle.west();
        nether.setBlockAndUpdate(shoulder, Blocks.STONE_BRICKS.defaultBlockState());
        nether.setBlockAndUpdate(footing, Blocks.STONE_BRICKS.defaultBlockState());
        nether.setBlockAndUpdate(obstruction, Blocks.BEDROCK.defaultBlockState());
        var crossing = BridgeWork.survey(nether, deck, Direction.SOUTH);
        test.assertTrue(crossing.depths().size() == 5, "The survey finds the full crossing beside the older masonry");
        var engineer = FakePlayerFactory.getMinecraft(nether);
        var stock = new SimpleContainer(new ItemStack(Items.STONE, 64), new ItemStack(Items.NETHER_BRICKS, 64),
            new ItemStack(Trainmod.WIDE_STEEL_GIRDER.get(), 8), new ItemStack(Trainmod.STEEL_GIRDER.get(), 8),
            new ItemStack(Trainmod.RAIL.get(), 64), new ItemStack(Trainmod.TIE_BUNDLE.get(), 8));
        var issue = BridgeWork.build(nether, engineer, List.of(stock), deck, Direction.SOUTH, crossing, BridgeWork.Design.TRUSS);
        test.assertTrue(issue != null && issue.key().equals("bridge_obstruction") && obstruction.equals(issue.site())
            && Blocks.BEDROCK.getName().equals(issue.details()[1]) && nether.getBlockState(obstruction).is(Blocks.BEDROCK)
            && nether.getBlockState(middle).isAir(), "A true obstruction names the block and leaves the deck untouched. Result: "
                + (issue == null ? "none" : issue.message()));
        nether.removeBlock(obstruction, false);
        issue = BridgeWork.build(nether, engineer, List.of(stock), deck, Direction.SOUTH, crossing, BridgeWork.Design.TRUSS);
        test.assertTrue(issue == null && nether.getBlockState(middle).is(Trainmod.WIDE_STEEL_GIRDER.get())
            && nether.getBlockState(shoulder).is(Blocks.STONE_BRICKS) && nether.getBlockState(footing).is(Blocks.STONE_BRICKS),
            "Steel bridge construction fits around an existing masonry shoulder and footing. Result: " + issue);
    }

    static void lavaCup(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(8, 56, 8));
        for (int row = -3; row <= 5; row++) RailwayGameTests.straight(level, start.south(row), 0);
        var bore = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, start);
        var driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        var floor = start.south().above(4);
        var lava = floor.above(3);
        level.setBlock(lava, Blocks.LAVA.defaultBlockState(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
        try {
            var issue = TrackWork.extendIfNeeded(level, driver, bore, bore.cursor(), 0.1, List.of());
            test.assertTrue(issue == null && level.getBlockState(floor).is(Blocks.COBBLESTONE)
                && level.getBlockState(lava).is(Blocks.LAVA), "The clearance pass places a roof catch basin below the lava source");
            for (Direction side : Direction.Plane.HORIZONTAL) {
                test.assertTrue(level.getBlockState(floor.above().relative(side)).is(Blocks.COBBLESTONE),
                    "The catch basin has a raised lip on every side");
            }
        } finally {
            level.getServer().getPlayerList().remove(driver);
            bore.discard();
        }
        level.scheduleTick(lava, net.minecraft.world.level.material.Fluids.LAVA, 1);
        test.startSequence().thenWaitUntil(() -> {
            test.assertTrue(level.getBlockState(floor.above()).is(Blocks.LAVA), "Lava reaches the catch basin");
            test.assertTrue(level.getFluidState(floor.below()).isEmpty(), "The excavation below the basin remains clear");
        }).thenSucceed();
    }
}
