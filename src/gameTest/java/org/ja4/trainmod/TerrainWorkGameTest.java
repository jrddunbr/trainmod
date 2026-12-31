package org.ja4.trainmod;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.SingleRecipeInput;
import net.minecraft.world.item.crafting.StonecutterRecipe;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.util.FakePlayerFactory;

final class TerrainWorkGameTest {
    private TerrainWorkGameTest() {}

    static void flyovers(GameTestHelper test) {
        var level = test.getLevel();
        var origin = test.absolutePos(new BlockPos(12, 120, 12));
        var driver = test.makeMockServerPlayerInLevel();
        driver.setGameMode(GameType.SURVIVAL);
        for (var masonry : List.of(FlyoverWork.CONCRETE.getBlock().asItem(), FlyoverWork.GRAY_CONCRETE.getBlock().asItem(), Items.STONE_BRICKS)) {
            var input = CraftingInput.of(2, 2, List.of(new ItemStack(Items.STICK), new ItemStack(Blocks.WOOL.pick(DyeColor.WHITE)),
                new ItemStack(Items.STICK), new ItemStack(masonry)));
            var flags = level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
                .orElseThrow().value().assemble(input);
            test.assertTrue(flags.is(Trainmod.FLYOVER_FLAG.asItem()), "The flag recipe accepts concrete and stone bricks");
        }
        var east = new BridgeAlignment(Direction.EAST);
        var northSouth = new BridgeAlignment(Direction.SOUTH);
        var cargo = new SimpleContainer(12);
        try {
            var thin = origin.above(4);
            for (int row = -2; row <= 2; row++) {
                RailwayGameTests.straight(level, thin.east(row), east.rotation());
                RailwayGameTests.straight(level, origin.south(row), northSouth.rotation());
            }
            var narrow = FlyoverWork.survey(level, thin, east, null, 0);
            test.assertTrue(narrow != null && narrow.headroom() == 3 && narrow.lower().getY() == origin.getY(),
                "Automatic flyovers find perpendicular lower rails and fit under a three-block ceiling");
            TrackWork.ballast(level, driver, thin.below(), 64, TrainVehicle.BallastMode.NARROW, List.of(cargo));
            test.assertTrue(level.getBlockState(thin.below()) != FlyoverWork.CONCRETE && level.isEmptyBlock(origin.above()),
                "Without concrete the regulator leaves the lower passage open");
            for (int i = 0; i < 4; i++) cargo.addItem(new ItemStack(FlyoverWork.CONCRETE.getBlock(), 64));
            cargo.addItem(new ItemStack(FlyoverWork.GRAY_CONCRETE.getBlock(), 64));
            TrackWork.ballast(level, driver, thin.below(), 64, TrainVehicle.BallastMode.NARROW, List.of(cargo));
            test.assertTrue(level.getBlockState(origin.above(3)) == FlyoverWork.CONCRETE
                && level.isEmptyBlock(origin.east(2))
                && level.isEmptyBlock(origin.west(2))
                && level.getBlockState(origin.east(3)) == FlyoverWork.CONCRETE
                && level.getBlockState(origin.south(3).east(3)) == FlyoverWork.CONCRETE
                && level.getBlockState(origin.south(4).east(4)) == FlyoverWork.CONCRETE
                && level.isEmptyBlock(origin.south(4).east(4).above(2))
                && cargo.countItem(FlyoverWork.GRAY_CONCRETE.getBlock().asItem()) == 64
                && level.isEmptyBlock(origin.above(2)) && RailNetwork.isRail(level.getBlockState(origin))
                && RailNetwork.isRail(level.getBlockState(thin)), "The regulator builds the concrete roof and walls over intact rails");

            var flare = origin.south(4).east(3);
            test.assertTrue(level.getBlockState(flare).is(FlyoverWork.CONCRETE.getBlock())
                && level.getBlockState(flare.north()).is(FlyoverWork.CONCRETE.getBlock())
                && level.getBlockState(flare.east()).is(FlyoverWork.CONCRETE.getBlock()),
                "The flared wall joins the two wing sections by full block faces");
            checkFlyoverPortalCleanup(test, driver, thin, origin.south(4), northSouth, cargo);

            cargo.clearContent();
            for (int i = 0; i < 4; i++) cargo.addItem(new ItemStack(Items.STONE_BRICKS, 64));
            var lower = origin.east(18);
            var thick = lower.above(7);
            for (int row = -2; row <= 2; row++) {
                RailwayGameTests.straight(level, thick.east(row), east.rotation());
                RailwayGameTests.straight(level, lower.south(row), northSouth.rotation());
            }
            level.setBlockAndUpdate(lower.above(5), Trainmod.BALLAST.get().defaultBlockState());
            TrackWork.ballast(level, driver, thick.below(), 64, TrainVehicle.BallastMode.NARROW, List.of(cargo));
            test.assertTrue(level.getBlockState(lower.above(4)).is(Blocks.STONE_BRICKS)
                && level.getBlockState(lower.south(4).above(4)).is(Blocks.STONE_BRICKS)
                && level.isEmptyBlock(origin.south(4).above(3))
                && level.isEmptyBlock(lower.above(3)) && level.getBlockState(lower.above(5)).is(Trainmod.BALLAST.get()),
                "A brick tunnel reaches past thicker ballast and preserves four blocks of headroom");
            cargo.addItem(new ItemStack(FlyoverWork.CONCRETE.getBlock(), 64));
            TrackWork.ballast(level, driver, thick.below(), 64, TrainVehicle.BallastMode.NARROW, List.of(cargo));
            test.assertTrue(level.getBlockState(lower.above(4)).is(Blocks.STONE_BRICKS)
                && cargo.countItem(FlyoverWork.CONCRETE.getBlock().asItem()) == 64,
                "Restocking with concrete leaves existing brick masonry in place");
            checkFlyoverPortalCleanup(test, driver, thick, lower.south(5), northSouth, cargo);

            var bridgeLower = origin.south(18);
            var bridge = bridgeLower.above(5);
            for (int dx = -9; dx <= 9; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    level.setBlockAndUpdate(bridgeLower.offset(dx, -1, dz), Blocks.STONE.defaultBlockState());
                }
                RailwayGameTests.straight(level, bridge.east(dx), east.rotation());
            }
            RailwayGameTests.piece(level, bridgeLower, TrackGeometry.Kind.DIAGONAL, 2, true);
            var reverse = FlyoverFlag.lowerHeading(east, 2);
            var forward = FlyoverFlag.lowerHeading(east, 0);
            test.assertTrue(forward.equals(new BridgeAlignment(1, -1)) && reverse.equals(new BridgeAlignment(1, 1)),
                "The two diagonal selectors mirror across the 90-degree setting");
            var diagonal = FlyoverWork.survey(level, bridge, east, null, 0);
            test.assertTrue(diagonal != null && diagonal.under().diagonal(), "The survey finds a diagonal lower track");
            var flag = Trainmod.FLYOVER_FLAG.get().defaultBlockState()
                .setValue(FlyoverFlag.ANGLE, diagonal.under().equals(reverse) ? 2 : 0)
                .setValue(FlyoverFlag.COVERED, false).setValue(FlyoverFlag.FACING, Direction.NORTH);
            level.setBlockAndUpdate(bridge.south(), flag);
            var marker = FlyoverFlag.at(level, bridge, east);
            test.assertTrue(marker == flag, "The separate flag is associated with the upper route");
            var site = FlyoverWork.survey(level, bridge, east, marker, 0);
            test.assertTrue(site != null && site.lower().getY() == bridgeLower.getY()
                && site.under().equals(diagonal.under()) && !site.covered(), "The flag selects a steel deck over the matching route");
            var spill = site.under().row(bridgeLower, 2).above();
            level.setBlockAndUpdate(spill, Trainmod.BALLAST.get().defaultBlockState());
            var wrongAngle = FlyoverWork.survey(level, bridge, east, flag.setValue(FlyoverFlag.ANGLE, 1), 0);
            test.assertTrue(wrongAngle != null && !wrongAngle.angleMatches(),
                "A mismatched flag does not treat an existing diagonal railway as an unlaid perpendicular route");

            RailwayGameTests.straight(level, bridge.east(8), east.rotation());
            var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BRIDGE_CAR, bridge.east(8));
            car.cargo.addItem(new ItemStack(FlyoverWork.CONCRETE.getBlock()));
            for (int i = 0; i < 4; i++) car.cargo.addItem(new ItemStack(Items.STONE_BRICKS, 64));
            car.cargo.addItem(new ItemStack(Trainmod.WIDE_STEEL_GIRDER.asItem(), 16));
            var track = RailwayGameTests.at(level, bridge);
            var issue = BridgeWork.ahead(level, driver, car, track, 0.1, 3);
            test.assertTrue(issue == null && level.getBlockState(bridge.below()).is(Trainmod.WIDE_STEEL_GIRDER.get())
                && RailNetwork.isRail(level.getBlockState(bridgeLower)) && level.isEmptyBlock(bridgeLower.above(3))
                && level.isEmptyBlock(spill), "The diagonal steel flyover keeps four blocks of clearance: "
                    + (issue == null ? "" : issue.message().getString()));
            int concrete = car.cargo.countItem(FlyoverWork.CONCRETE.getBlock().asItem());
            int bricks = car.cargo.countItem(Items.STONE_BRICKS);
            test.assertTrue(concrete == 0 && bricks < 256, "Concrete and stone bricks can fund the same bridge bearings");
            int steel = car.cargo.countItem(Trainmod.WIDE_STEEL_GIRDER.asItem());
            test.assertTrue(BridgeWork.ahead(level, driver, car, track, 0.1, 3) == null
                && concrete == car.cargo.countItem(FlyoverWork.CONCRETE.getBlock().asItem())
                && bricks == car.cargo.countItem(Items.STONE_BRICKS)
                && steel == car.cargo.countItem(Trainmod.WIDE_STEEL_GIRDER.asItem()),
                "A completed flyover does not spend supplies again");
            var diagPortal = diagonal.under().row(bridgeLower, 4);
            checkFlyoverPortalCleanup(test, driver, bridge, diagPortal, diagonal.under(), cargo);
            car.discard();

            var lowerAtEnd = origin.above(22);
            var upperAtEnd = lowerAtEnd.above(5);
            RailwayGameTests.piece(level, lowerAtEnd, TrackGeometry.Kind.DIAGONAL, 2, true);
            level.setBlockAndUpdate(lowerAtEnd.above(2), Trainmod.BALLAST.get().defaultBlockState());
            for (int row = 1; row <= 6; row++) {
                RailwayGameTests.straight(level, upperAtEnd.east(row), east.rotation());
            }
            var crew = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BRIDGE_CAR, upperAtEnd.east(6));
            for (int i = 0; i < 8; i++) crew.cargo.addItem(new ItemStack(Items.STONE_BRICKS, 64));
            var end = RailwayGameTests.at(level, upperAtEnd.east());
            double towardCrossing = Math.copySign(0.1, -end.tangent().x);
            var missing = BridgeWork.ahead(level, driver, crew, end, towardCrossing, 3);
            test.assertTrue(missing != null && missing.key().equals("flyover_track_supplies")
                && level.isEmptyBlock(upperAtEnd) && crew.cargo.countItem(Items.STONE_BRICKS) == 512,
                "A crossing just past the last upper rail waits for track supplies without spending masonry: "
                    + (missing == null ? "" : missing.message().getString()));
            crew.cargo.addItem(new ItemStack(Trainmod.RAIL.get(), 64));
            crew.cargo.addItem(new ItemStack(Trainmod.TIE_BUNDLE.get(), 16));
            var finished = BridgeWork.ahead(level, driver, crew, end, towardCrossing, 3);
            test.assertTrue(finished == null && RailNetwork.isRail(level.getBlockState(upperAtEnd))
                && RailNetwork.isRail(level.getBlockState(upperAtEnd.west()))
                && level.getBlockState(upperAtEnd.below()).is(Blocks.STONE_BRICKS)
                && RailNetwork.isRail(level.getBlockState(lowerAtEnd)) && level.isEmptyBlock(lowerAtEnd.above(2)),
                "Bridge crews automatically finish the upper track over the lower route: "
                    + (finished == null ? "" : finished.message().getString()));
            var diagonalCover = FlyoverWork.survey(level, upperAtEnd, east, null, 1);
            test.assertTrue(diagonalCover != null && diagonalCover.under().diagonal(), "The covered approach follows diagonal rails");
            var under = diagonalCover.under();
            var wall = diagonalCover.lower().above();
            test.assertTrue(level.isEmptyBlock(wall.offset(-2 * under.dz(), 0, under.dx()))
                && level.getBlockState(wall.offset(-3 * under.dz(), 0, 2 * under.dx())).is(Blocks.STONE_BRICKS)
                && level.getBlockState(wall.offset(-4 * under.dz(), 0, 3 * under.dx())).is(Blocks.STONE_BRICKS),
                "A diagonal covered flyover has two full blocks of masonry across its wall");
            crew.discard();
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    private static void checkFlyoverPortalCleanup(GameTestHelper test, net.minecraft.server.level.ServerPlayer driver,
                                                  BlockPos upper, BlockPos portal, BridgeAlignment lower, SimpleContainer cargo) {
        var level = test.getLevel();
        RailwayGameTests.straight(level, portal, lower.rotation());
        var beside = portal.relative(lower.across());
        level.setBlockAndUpdate(beside.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(beside, Trainmod.BALLAST.get().defaultBlockState());
        level.setBlockAndUpdate(portal.above(2), Trainmod.BALLAST.get().defaultBlockState());
        int salvage = cargo.countItem(Trainmod.BALLAST.asItem());
        TrackWork.ballast(level, driver, upper.below(), 64, TrainVehicle.BallastMode.WIDE, List.of(cargo));
        test.assertTrue(level.isEmptyBlock(beside) && level.isEmptyBlock(portal.above(2))
            && RailNetwork.isRail(level.getBlockState(portal)) && cargo.countItem(Trainmod.BALLAST.asItem()) >= salvage + 2,
            "The regulator reclaims ballast beside and above the lower rails at the mouth on a second pass");
    }

    static void culvertSections(GameTestHelper test) {
        var level = test.getLevel();
        var empty = ItemStack.EMPTY;
        var input = CraftingInput.of(3, 3, List.of(empty, new ItemStack(Blocks.CONCRETE.pick(DyeColor.RED)), empty,
            new ItemStack(Blocks.CONCRETE.pick(DyeColor.BLUE)), empty, new ItemStack(Blocks.CONCRETE.pick(DyeColor.GRAY)),
            empty, new ItemStack(Blocks.CONCRETE.pick(DyeColor.WHITE)), empty));
        var pipes = level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level)
            .orElseThrow().value().assemble(input);
        var culvert = Trainmod.CULVERT.get();
        test.assertTrue(pipes.is(culvert.asItem()) && pipes.getCount() == 4,
            "A diamond of mixed concrete colors crafts four pipe sections");
        var passageTag = TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("watershed", "lets_streams_through"));
        test.assertTrue(culvert.defaultBlockState().is(passageTag), "The culvert advertises passage to Watershed even when it is absent");

        var floor = test.absolutePos(new BlockPos(8, 95, 8));
        for (int section = 0; section < 4; section++) {
            level.setBlockAndUpdate(floor.east(section), Blocks.STONE.defaultBlockState());
        }
        var driver = test.makeMockServerPlayerInLevel();
        GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
        driver.setPos(Vec3.atBottomCenterOf(floor.south(2).above()));
        try {
            driver.setItemInHand(InteractionHand.MAIN_HAND, pipes);
            driver.setYRot(-90);
            culvert.asItem().useOn(new UseOnContext(driver, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(floor).add(0, 0.5, 0), Direction.UP, floor, false)));
            driver.setYRot(0);
            for (int section = 0; section < 3; section++) {
                var end = floor.above().east(section);
                culvert.asItem().useOn(new UseOnContext(driver, InteractionHand.MAIN_HAND,
                    new BlockHitResult(Vec3.atCenterOf(end).add(0.5, 0.4, 0), Direction.EAST, end, false)));
            }
            var channel = Block.box(0, 0, 4, 16, 12, 12);
            for (int section = 0; section < 4; section++) {
                var pos = floor.above().east(section);
                var state = level.getBlockState(pos);
                test.assertTrue(state.is(culvert) && state.getValue(Culvert.AXIS) == Direction.Axis.X,
                    "Each section extends the channel along the original axis");
                test.assertTrue(TrackBlock.supported(level, pos.above()) && BridgeBlock.solidTop(level, pos)
                    && !net.minecraft.world.phys.shapes.Shapes.joinIsNotEmpty(state.getCollisionShape(level, pos),
                        channel, net.minecraft.world.phys.shapes.BooleanOp.AND), "The roof carries track above an open channel");
                test.assertTrue(level.getBlockState(pos.below()).is(Blocks.STONE), "Installation preserves the ground below the channel");
            }
            test.assertTrue(driver.getMainHandItem().isEmpty(), "Survival placement spends one item per block");
            var pipe = floor.above();
            var beside = pipe.north();
            level.setBlockAndUpdate(beside.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(beside, Culvert.section(level, beside, Direction.Axis.X));
            test.assertTrue(level.getBlockState(pipe).getValue(Culvert.OPEN_LEFT)
                && level.getBlockState(beside).getValue(Culvert.OPEN_RIGHT),
                "Parallel culverts open into one wide channel");
            var sharedWall = Block.box(0, 0, 0, 16, 12, 3);
            test.assertTrue(!net.minecraft.world.phys.shapes.Shapes.joinIsNotEmpty(level.getBlockState(pipe)
                .getCollisionShape(level, pipe), sharedWall, net.minecraft.world.phys.shapes.BooleanOp.AND),
                "The shared wall leaves room for a stream to cross sideways");
            level.removeBlock(beside, false);
            test.assertTrue(!level.getBlockState(pipe).getValue(Culvert.OPEN_LEFT),
                "Removing a parallel section closes the exposed side");
            BuiltInRegistries.BLOCK.getOptional(Identifier.fromNamespaceAndPath("watershed", "stream_bed"))
                .ifPresent(bed -> regulateStream(test, driver, floor.east(4).south(6), bed));
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    private static void regulateStream(GameTestHelper test, net.minecraft.server.level.ServerPlayer driver,
                                       BlockPos floor, Block bed) {
        var level = test.getLevel();
        var rail = floor.above(2);
        RailwayGameTests.straight(level, rail, 0);
        RailwayGameTests.straight(level, rail.south(), 0);
        for (int x = -1; x <= 1; x++) {
            for (int z = 0; z <= 1; z++) level.setBlockAndUpdate(floor.offset(x, 0, z), bed.defaultBlockState());
        }
        level.setBlockAndUpdate(floor.above(), Trainmod.BALLAST.get().defaultBlockState());
        var cargo = new SimpleContainer(6);
        cargo.setItem(0, new ItemStack(Trainmod.CULVERT.get().asItem(), 32));
        TrackWork.ballast(level, driver, rail.below(), 32 * TrackWork.BALLAST_PORTIONS,
            TrainVehicle.BallastMode.WIDE, List.of(cargo), false);
        TrackWork.ballast(level, driver, rail.south().below(), 32 * TrackWork.BALLAST_PORTIONS,
            TrainVehicle.BallastMode.WIDE, List.of(cargo), false);
        var center = level.getBlockState(floor.above());
        var shoulder = level.getBlockState(floor.south().above());
        test.assertTrue(center.is(Trainmod.CULVERT.get()) && shoulder.is(Trainmod.CULVERT.get())
            && center.getValue(Culvert.AXIS) == Direction.Axis.X && center.getValue(Culvert.OPEN_RIGHT)
            && shoulder.getValue(Culvert.OPEN_LEFT),
            "The regulator replaces ballast with adjoining pipes over a wide stream");
        test.assertTrue(level.getBlockState(floor).is(bed), "The pipe preserves the Watershed bed beneath it");
    }

    static void flaggedCulvert(GameTestHelper test) {
        var level = test.getLevel();
        var rail = test.absolutePos(new BlockPos(8, 95, 8));
        RailwayGameTests.straight(level, rail, 0);
        var channel = rail.below(3);
        var marker = channel.east();
        var flag = Trainmod.BRIDGE_FLAG.get();
        level.setBlockAndUpdate(marker, flag.defaultBlockState().setValue(BridgeFlag.DESIGN, BridgeFlag.CULVERT)
            .setValue(BridgeFlag.FACING, Direction.WEST));
        for (int offset = -4; offset <= 4; offset++) {
            level.setBlockAndUpdate(channel.east(offset).below(), Blocks.STONE.defaultBlockState());
        }
        level.setBlockAndUpdate(channel, Trainmod.BALLAST.get().defaultBlockState());
        var alignment = new BridgeAlignment(Direction.SOUTH);
        test.assertTrue(marker.equals(BridgeFlag.culvertMarker(level, rail, alignment))
            && BridgeFlag.find(level, rail, alignment) == null, "A culvert flag marks a channel without reserving a bridge span");
        var driver = test.makeMockServerPlayerInLevel();
        driver.setPos(Vec3.atBottomCenterOf(rail.south(3)));
        var stock = new SimpleContainer(4);
        var pipe = Trainmod.CULVERT.asItem();
        try {
            stock.setItem(0, new ItemStack(pipe, 6));
            TrackWork.ballast(level, driver, rail.below(), 0, TrainVehicle.BallastMode.NARROW, List.of(stock), false);
            test.assertTrue(level.getBlockState(channel).is(Trainmod.BALLAST.get()) && level.getBlockState(marker).is(flag)
                && stock.countItem(pipe) == 6, "A short pipe supply leaves the channel and the inventory untouched");

            stock.setItem(0, new ItemStack(pipe, 9));
            TrackWork.ballast(level, driver, rail.below(), 0, TrainVehicle.BallastMode.NARROW, List.of(stock), false);
            test.assertTrue(stock.countItem(pipe) == 2 && stock.countItem(Trainmod.BALLAST.asItem()) == 1
                && level.getBlockState(channel.east(3)).is(Trainmod.CULVERT.get())
                && level.getBlockState(channel.west(3)).is(Trainmod.CULVERT.get())
                && level.isEmptyBlock(channel.east(4)) && level.isEmptyBlock(channel.west(4)),
                "The narrow channel extends one section past each ballast edge and reclaims the replaced ballast");
            test.assertTrue(level.getBlockState(marker).is(Trainmod.CULVERT.get()) && stock.countItem(flag.asItem()) == 1,
                "The pipe replaces the marker in its footprint and the flag returns to cargo");
            var raised = marker.above();
            level.setBlockAndUpdate(raised, flag.defaultBlockState().setValue(BridgeFlag.DESIGN, BridgeFlag.CULVERT)
                .setValue(BridgeFlag.FACING, Direction.WEST));
            TrackWork.ballast(level, driver, rail.below(), 0, TrainVehicle.BallastMode.WIDE, List.of(stock), false);
            test.assertTrue(stock.countItem(pipe) == 0 && level.getBlockState(raised).is(flag),
                "A marker on an existing pipe extends both ends at the original depth");
            for (int offset = -4; offset <= 4; offset++) {
                var section = level.getBlockState(channel.east(offset));
                test.assertTrue(section.is(Trainmod.CULVERT.get()) && section.getValue(Culvert.AXIS) == Direction.Axis.X,
                    "The flagged channel is continuous across the entire width");
            }

            var straight = rail.south(8);
            var markerState = flag.defaultBlockState().setValue(BridgeFlag.DESIGN, BridgeFlag.CULVERT)
                .setValue(BridgeFlag.FACING, Direction.WEST);
            for (int i = 0; i <= 4; i++) {
                var track = straight.east(i);
                RailwayGameTests.straight(level, track, 4);
                level.setBlockAndUpdate(track.below(), Blocks.COBBLESTONE.defaultBlockState());
                for (int offset = -3; offset <= 3; offset++) {
                    level.setBlockAndUpdate(track.below(4).south(offset), Blocks.GRASS_BLOCK.defaultBlockState());
                }
            }
            var high = straight.below(2);
            var low = straight.east(4).below(3);
            level.setBlockAndUpdate(high, markerState);
            level.setBlockAndUpdate(low, markerState);
            stock.setItem(0, new ItemStack(pipe, 12));
            int footing = 5 * TrackWork.BALLAST_PORTIONS;
            int used = TrackWork.ballast(level, driver, straight.below(), footing - 1, TrainVehicle.BallastMode.NARROW,
                List.of(stock), false);
            test.assertTrue(used == 0 && stock.countItem(pipe) == 12 && level.getBlockState(high).is(flag)
                && level.isEmptyBlock(high.below().north()), "Insufficient ballast leaves the flag and the gap untouched");
            used = TrackWork.ballast(level, driver, straight.below(), footing, TrainVehicle.BallastMode.NARROW,
                List.of(stock), false);
            test.assertTrue(used == footing && stock.countItem(pipe) == 7 && stock.countItem(flag.asItem()) == 2,
                "The high center flag uses five pipe sections and five ballast blocks for its footing");
            for (int offset = -2; offset <= 2; offset++) {
                var section = high.south(offset);
                test.assertTrue(level.getBlockState(section).is(Trainmod.CULVERT.get())
                    && level.getBlockState(section).getValue(Culvert.AXIS) == Direction.Axis.Z
                    && level.getBlockState(section.below()).is(Trainmod.BALLAST.get()),
                    "The pipe keeps the marked height and runs across the east-west track");
            }
            used = TrackWork.ballast(level, driver, straight.east(4).below(), 0, TrainVehicle.BallastMode.NARROW,
                List.of(stock), false);
            test.assertTrue(used == 0 && stock.countItem(pipe) == 0 && stock.countItem(flag.asItem()) == 3
                && level.getBlockState(low.north(3)).is(Trainmod.CULVERT.get())
                && level.getBlockState(low.south(3)).is(Trainmod.CULVERT.get()), "The lower center flag uses seven pipes and the existing ground");
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void boreTrackCredit(GameTestHelper test) {
        var level = test.getLevel();
        var approach = test.absolutePos(new BlockPos(8, 95, 8));
        RailwayGameTests.straight(level, approach, 0);
        for (int row = 1; row <= 9; row++) {
            level.setBlockAndUpdate(approach.south(row).below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(approach.south(row).above(2), Blocks.STONE.defaultBlockState());
        }
        var type = Trainmod.VEHICLES.get(TrainVehicle.Kind.TUNNEL_BORE).get();
        var bore = new TrainVehicle(type, level, TrainVehicle.Kind.TUNNEL_BORE);
        var driver = test.makeMockServerPlayerInLevel();
        GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
        driver.setPos(Vec3.atBottomCenterOf(approach.west(4)));
        try {
            bore.supplies.setItem(TrainVehicle.RAIL_SUPPLY, new ItemStack(Trainmod.RAIL.get(), 2));
            bore.supplies.setItem(TrainVehicle.TIE_SUPPLY, new ItemStack(Trainmod.TIE_BUNDLE.get()));
            var origin = RailNetwork.advanceBore(level, RailwayGameTests.at(level, approach), 0.7);
            var issue = TrackWork.extendIfNeeded(level, driver, bore, origin, 0, List.of());
            test.assertTrue(issue == null && RailNetwork.railAt(level, approach.south()) != null
                && bore.boreTrackCredit() == 3 && bore.supplies.isEmpty(),
                "The first dry block buys a four-block batch for two rails and one tie bundle: " + issue);
            var save = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            bore.addAdditionalSaveData(save);
            var restored = new TrainVehicle(type, level, TrainVehicle.Kind.TUNNEL_BORE);
            restored.readAdditionalSaveData(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), save.buildResult()));
            test.assertTrue(restored.boreTrackCredit() == 3 && restored.supplies.isEmpty(),
                "Reload restores the three prepaid blocks");
            var obstruction = approach.south(2).above(2);
            level.setBlockAndUpdate(obstruction, Blocks.BEDROCK.defaultBlockState());
            origin = RailNetwork.advanceBore(level, RailwayGameTests.at(level, approach.south()), 0.7);
            issue = TrackWork.extendIfNeeded(level, driver, restored, origin, 0, List.of());
            test.assertTrue(issue != null && issue.key().equals("bore_unbreakable")
                && restored.boreTrackCredit() == 3 && restored.supplies.isEmpty()
                && RailNetwork.railAt(level, approach.south(2)) == null && level.getBlockState(obstruction).is(Blocks.BEDROCK),
                "Bedrock leaves the track, supplies and saved credit untouched: " + issue);
            level.setBlockAndUpdate(obstruction, Blocks.STONE.defaultBlockState());
            for (int row = 2; row <= 4; row++) {
                origin = RailNetwork.advanceBore(level, RailwayGameTests.at(level, approach.south(row - 1)), 0.7);
                issue = TrackWork.extendIfNeeded(level, driver, restored, origin, 0, List.of());
                test.assertTrue(issue == null && RailNetwork.railAt(level, approach.south(row)) != null
                    && restored.boreTrackCredit() == 4 - row, "The bore spends one saved block of credit at row " + row + ": " + issue);
            }
            origin = RailNetwork.advanceBore(level, RailwayGameTests.at(level, approach.south(4)), 0.7);
            restored.supplies.setItem(TrainVehicle.RAIL_SUPPLY, new ItemStack(Trainmod.RAIL.get(), 2));
            issue = TrackWork.extendIfNeeded(level, driver, restored, origin, 0, List.of());
            test.assertTrue(issue != null && issue.key().equals("bore_need_ties") && restored.boreTrackCredit() == 0
                && restored.supplies.getItem(TrainVehicle.RAIL_SUPPLY).getCount() == 2
                && RailNetwork.railAt(level, approach.south(5)) == null,
                "The fifth block needs a fresh batch and a missing tie bundle leaves the staged rails untouched");
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void ballastStopsAtAbutment(GameTestHelper test) {
        var level = test.getLevel();
        var crest = test.absolutePos(new BlockPos(12, 95, 12));
        for (var floor : BlockPos.betweenClosed(crest.offset(-6, -5, -6), crest.offset(6, -5, 6))) {
            level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
        }
        var ballast = Trainmod.BALLAST.get();
        RailwayGameTests.straight(level, crest.above(), 0);
        level.setBlockAndUpdate(crest, ballast.defaultBlockState());
        for (int row = 1; row <= 6; row++) {
            var deck = crest.south(row);
            RailwayGameTests.piece(level, deck.above(), TrackGeometry.Kind.BRIDGE_STRAIGHT, 0, true);
            level.setBlockAndUpdate(deck, Trainmod.WIDE_STEEL_GIRDER.get().defaultBlockState());
        }
        for (var cell : BlockPos.betweenClosed(crest.offset(-2, -4, 1), crest.offset(2, -1, 1))) {
            level.setBlockAndUpdate(cell, Blocks.STONE_BRICKS.defaultBlockState());
        }
        var driver = test.makeMockServerPlayerInLevel();
        try {
            TrackWork.ballast(level, driver, crest, 320 * TrackWork.BALLAST_PORTIONS, TrainVehicle.BallastMode.WIDE,
                List.of(new SimpleContainer(9)), false);
            test.assertTrue(level.getBlockState(crest.offset(3, -4, -2)).is(ballast)
                && level.getBlockState(crest.offset(-3, -4, 0)).is(ballast),
                "The approach keeps its square spread on the bank side of the abutment");
            for (var cell : BlockPos.betweenClosed(crest.offset(-5, -4, 1), crest.offset(5, -1, 6))) {
                test.assertTrue(!level.getBlockState(cell).is(ballast),
                    "Ballast cannot flow around the abutment into the span at " + cell);
            }
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void steelRiverCrossing(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(9, 170, 7));
        int length = 8;
        int depthToBed = 12;
        for (int row = -4; row < length + 4; row++) {
            var deck = start.south(row);
            boolean river = row >= 0 && row < length;
            for (int side = -2; side <= 2; side++) {
                var cell = deck.east(side);
                level.setBlockAndUpdate(cell.below(depthToBed), Blocks.STONE.defaultBlockState());
                for (int depth = river ? 2 : 0; depth < depthToBed; depth++) {
                    level.setBlock(cell.below(depth), (river ? Blocks.WATER : Blocks.STONE).defaultBlockState(),
                        Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
                }
            }
        }
        var recipes = level.getServer().getRecipeManager();
        var iron = new ItemStack(Items.IRON_INGOT);
        var empty = ItemStack.EMPTY;
        var girderInput = CraftingInput.of(3, 3, List.of(iron, iron, iron, empty, iron, empty, iron, iron, iron));
        var girders = recipes.getRecipeFor(RecipeType.CRAFTING, girderInput, level).orElseThrow().value().assemble(girderInput);
        var ties = new ItemStack(Trainmod.TIE_BUNDLE.get());
        var deckInput = CraftingInput.of(3, 2, List.of(empty, ties, empty, girders, empty, girders));
        var decks = recipes.getRecipeFor(RecipeType.CRAFTING, deckInput, level).orElseThrow().value().assemble(deckInput);
        test.assertTrue(girders.is(Trainmod.STEEL_GIRDER.asItem()) && girders.getCount() == 4
            && decks.is(Trainmod.WIDE_STEEL_GIRDER.asItem()) && decks.getCount() == 2,
            "Seven iron make four girders, which craft into four wide decks");

        var driver = test.makeMockServerPlayerInLevel();
        GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
        try {
            var crossing = BridgeWork.survey(level, start, Direction.SOUTH);
            test.assertTrue(crossing.design() == BridgeWork.Design.STEEL && crossing.depths().size() == length,
                "The deep river calls for eight steel sections: " + crossing);
            var stock = new SimpleContainer(9);
            stock.setItem(0, decks.copyWithCount(length));
            stock.setItem(1, new ItemStack(Trainmod.RAIL.get(), length * 4));
            stock.setItem(2, ties.copyWithCount(length));
            var issue = BridgeWork.build(level, driver, List.of(stock), start, Direction.SOUTH, crossing, crossing.design());
            test.assertTrue(issue != null && stock.getItem(0).getCount() == length
                && level.getBlockState(start).isAir() && level.getBlockState(start.below(2)).is(Blocks.WATER),
                "Missing pier bricks leave the river and deck stock untouched");
            for (int slot = 3; slot < stock.getContainerSize(); slot++) stock.setItem(slot, new ItemStack(Items.STONE_BRICKS, 64));
            issue = BridgeWork.build(level, driver, List.of(stock), start, Direction.SOUTH, crossing, crossing.design());
            test.assertTrue(issue == null && stock.getItem(0).isEmpty() && stock.getItem(1).isEmpty() && stock.getItem(2).isEmpty()
                && stock.countItem(Items.STONE_BRICKS) < 6 * 64, "Survival construction spends the deck kits, reinforced track and pier bricks: " + issue);
            for (int row = 0; row < length; row++) {
                var deck = start.south(row);
                test.assertTrue(level.getBlockState(deck).is(Trainmod.WIDE_STEEL_GIRDER.get())
                    && level.getBlockState(deck.above()).is(Trainmod.TRACK.get(TrackGeometry.Kind.BRIDGE_STRAIGHT).get())
                    && RailNetwork.railAt(level, deck.above()) != null, "The river crossing has usable reinforced rail at row " + row);
            }
            test.assertTrue(level.getBlockState(start.south(length / 2).below(2)).is(Blocks.WATER),
                "Water remains under the open span");
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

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
        var stream = BuiltInRegistries.BLOCK.getOptional(Identifier.fromNamespaceAndPath("watershed", "stream_bed"));
        var streamInCut = start.south(2).east().above();
        var streamOutside = start.south(2).east(3);
        stream.ifPresent(bed -> {
            level.setBlockAndUpdate(streamInCut, bed.defaultBlockState());
            level.setBlockAndUpdate(streamOutside, bed.defaultBlockState());
            BuiltInRegistries.BLOCK.getOptional(Identifier.fromNamespaceAndPath("watershed", "stream_fall"))
                .ifPresent(fall -> level.setBlockAndUpdate(streamInCut.above(), fall.defaultBlockState()));
        });
        var bore = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, start.north(2));
        var regulator = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BALLAST_CAR, start.north(5));
        regulator.moveToRail(RailNetwork.advance(level, bore.cursor(), -(bore.kind.length + regulator.kind.length) / 2));
        var driver = test.makeMockServerPlayerInLevel();
        GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
        regulator.cargo.setItem(0, new ItemStack(Items.GRAVEL, 64));
        regulator.toggleBallastWork(driver);
        RailwayAdditionsGameTest.couple(driver, bore, -1, regulator, 1);
        test.assertTrue(bore.coupledId(1) == regulator.getId(), "The work train couples a stocked regulator behind the bore");
        driver.setPos(bore.position());
        bore.supplies.setItem(TrainVehicle.RAIL_SUPPLY, new ItemStack(Trainmod.RAIL.get(), 8));
        bore.supplies.setItem(TrainVehicle.TIE_SUPPLY, new ItemStack(Trainmod.TIE_BUNDLE.get(), 4));
        bore.supplies.setItem(TrainVehicle.STONE_SUPPLY, new ItemStack(Items.COBBLESTONE, 64));
        for (int slot = 0; slot < 4; slot++) {
            bore.cargo.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
            bore.cargo.setItem(slot + 4, new ItemStack(Items.STONE_BRICKS, 64));
        }
        bore.supplies.setItem(TrainVehicle.BORE_FUEL_SLOT, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        test.assertTrue(driver.startRiding(bore), "Board the bore at the submerged approach");
        try {
            var chest = start.north(2).east(3);
            level.setBlockAndUpdate(chest, Blocks.CHEST.defaultBlockState());
            var blocked = TrackWork.finishExcavation(level, driver, bore, chest, java.util.Set.of(chest),
                new java.util.LinkedHashMap<>(java.util.Map.of(chest, Blocks.AIR.defaultBlockState())), new WorkCargo(),
                List.of(bore.cargo), java.util.Set.of(), 0);
            test.assertTrue(blocked != null && blocked.key().equals("bore_block_entity")
                && level.getBlockState(chest).is(Blocks.CHEST), "The bore leaves ordinary block entities intact");
            for (int tick = 0; tick < 128; tick++) {
                bore.receiveControls(driver, tick == 0 ? (byte) (TrainControls.WORK | TrainControls.FORWARD) : TrainControls.FORWARD);
                bore.tick();
            }
            test.assertTrue(bore.getZ() > start.getZ() + 6,
                "The bore advances from existing track into a water-filled cut, position " + bore.position());
            if (stream.isPresent()) {
                test.assertTrue(level.getBlockState(streamInCut).isAir() && level.getBlockState(streamInCut.above()).isAir()
                    && level.getBlockState(streamOutside).is(stream.orElseThrow()),
                    "The bore clears the stream inside the tunnel and preserves the bed outside the cut");
            }
            test.assertTrue(level.getBlockState(dryBulkhead).isAir(), "The bore removes its temporary cap after the water has drained");
            test.assertTrue(bore.supplies.getItem(TrainVehicle.STONE_SUPPLY).getCount() < 64, "The cut spends cobblestone");
            for (int row = 1; row <= 6; row++) {
                var rail = start.south(row);
                var lining = Math.floorMod(rail.getZ(), 4) == 0 ? Blocks.STONE_BRICKS : Blocks.COBBLESTONE;
                test.assertTrue(RailNetwork.railAt(level, rail) != null, "The cut retains usable track at row " + row);
                test.assertTrue(level.getBlockState(rail.east(2).above()).is(lining)
                    && level.getBlockState(rail.west(2).above()).is(lining)
                    && level.getBlockState(rail.above(4)).is(lining),
                    "Cobblestone and support rings form the side walls and roof at row " + row);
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
                test.assertTrue(level.getBlockState(island).is(Blocks.GRASS_BLOCK)
                    && !level.getBlockState(island.east(5)).is(Blocks.GRASS_BLOCK)
                    && level.getBlockState(island.below()).is(Blocks.STONE)
                    && level.getBlockState(island.above()).is(Blocks.STONE_BRICKS),
                    "A rounded grass crown anchors the pier eight blocks below the deck");
                long belly = java.util.stream.IntStream.rangeClosed(1, 5)
                    .mapToLong(depth -> islandWidth(level, island.below(depth))).max().orElseThrow();
                test.assertTrue(belly > islandWidth(level, island)
                    && islandWidth(level, island.below(9)) < islandWidth(level, island),
                    "The island has a rounded belly and tapers toward its bottom");
                checkIslandPlanting(test, level, island);
            } finally {
                car.discard();
            }
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    private static long islandWidth(ServerLevel level, BlockPos center) {
        return java.util.stream.IntStream.rangeClosed(-10, 10).mapToObj(center::east).map(level::getBlockState)
            .filter(state -> state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.STONE)).count();
    }

    private static void checkIslandPlanting(GameTestHelper test, ServerLevel level, BlockPos top) {
        int planted = 0, grass = 0, stumps = 0, wildflowers = 0;
        for (int x = -8; x <= 8; x++) for (int z = -8; z <= 8; z++) {
            for (int depth = 0; depth <= 5; depth++) {
                var ground = top.offset(x, -depth, z);
                if (!level.getBlockState(ground).is(Blocks.GRASS_BLOCK)) continue;
                var cover = level.getBlockState(ground.above());
                if (cover.is(Blocks.STONE_BRICKS)) break;
                grass++;
                if (cover.is(Blocks.OAK_LEAVES) || cover.is(Blocks.OAK_LOG)) planted++;
                var canopy = level.getBlockState(ground.above(2));
                if (cover.is(Blocks.OAK_LOG) && canopy.is(Blocks.OAK_LEAVES)
                    && canopy.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.PERSISTENT)) stumps++;
                if (cover.is(net.minecraft.tags.BlockTags.FLOWERS) || cover.is(Blocks.TALL_GRASS)) wildflowers++;
                break;
            }
        }
        test.assertTrue(grass > 0 && planted >= grass * 0.60 && planted <= grass * 0.80,
            "Oak leaves and logs cover 60–80% of the exposed crown (" + planted + "/" + grass + ")");
        test.assertTrue(stumps > 0 && wildflowers > 0, "Persistent oak foliage surrounds the stumps, with grass or flowers in the gaps");
    }

    static void trussBridgeIslandSpacing(GameTestHelper test) {
        var level = test.getLevel();
        var lastTrack = test.absolutePos(new BlockPos(10, 225, 2));
        RailwayGameTests.straight(level, lastTrack, 0);
        var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BRIDGE_CAR, lastTrack);
        car.cargo.addItem(Trainmod.STEEL_GIRDER.asItem().getDefaultInstance());
        var driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        try {
            var issue = BridgeWork.ahead(level, driver, car, RailwayGameTests.at(level, lastTrack), 0.1, car.kind.length);
            test.assertTrue(issue == null, "The bridge crew builds the long air span: " + issue);
            var first = lastTrack.south().below();
            var middle = lastTrack.south(13).below();
            var end = lastTrack.south(26).below();
            test.assertTrue(level.getBlockState(first.below()).is(Blocks.STONE_BRICKS)
                && level.getBlockState(end.below()).is(Blocks.STONE_BRICKS),
                "Floating islands support the far ends of a 26-row truss section");
            test.assertTrue(level.getBlockState(middle.below()).is(Trainmod.UNDERDECK_TRUSS.get())
                && level.getBlockState(middle.below(8)).isAir(),
                "The underside truss carries the bridge across the middle without an island");
        } finally {
            car.discard();
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void flaggedBridge(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(14, 126, 8));
        var center = start.south(BridgeFlag.HALF_SPAN);
        var driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        try {
            for (int row = -1; row <= BridgeFlag.SPAN; row++) {
                var deck = start.south(row);
                RailwayGameTests.straight(level, deck.above(), 0);
                for (int side = -2; side <= 2; side++) {
                    level.setBlockAndUpdate(deck.east(side), Blocks.COBBLESTONE.defaultBlockState());
                    level.setBlockAndUpdate(deck.east(side).below(1), Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(deck.east(side).below(2), Blocks.STONE.defaultBlockState());
                }
            }
            var end = start.south(BridgeFlag.SPAN - 1);
            var ballast = Trainmod.BALLAST.get().defaultBlockState();
            for (var bank : List.of(start.north(), start, end, end.south())) {
                level.setBlockAndUpdate(bank.east(2), ballast);
                level.setBlockAndUpdate(bank.west(2), ballast);
            }
            var firstWing = start.west(3).below();
            var secondWing = start.west(4).below(2);
            for (var wing : List.of(firstWing, secondWing)) {
                for (int y = start.getY() - 3; y <= wing.getY(); y++) {
                    level.setBlockAndUpdate(wing.north().atY(y), ballast);
                }
                level.setBlockAndUpdate(wing.atY(start.getY() - 4), Blocks.STONE.defaultBlockState());
            }
            var bareBank = start.north().west(5).below(2);
            level.setBlockAndUpdate(bareBank, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(bareBank.west(), ballast);
            level.setBlockAndUpdate(bareBank.west().south().below(), Blocks.STONE.defaultBlockState());
            var spilled = center.east(4).below(2);
            level.setBlockAndUpdate(spilled, ballast);
            level.setBlockAndUpdate(center.east().above(), Trainmod.BRIDGE_FLAG.get().defaultBlockState()
                .setValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING, Direction.WEST)
                .setValue(BridgeFlag.DESIGN, BridgeWork.Design.STEEL.ordinal()));
            var inventory = new SimpleContainer(9);
            TrackWork.ballast(level, driver, start, 32, TrainVehicle.BallastMode.WIDE, List.of(inventory));
            test.assertTrue(level.getBlockState(start).is(Blocks.COBBLESTONE), "The ballast regulator leaves the flagged footprint open");
            var crossing = BridgeWork.survey(level, start, Direction.SOUTH);
            test.assertTrue(crossing.depths().size() == BridgeFlag.SPAN && crossing.flag() != null
                && crossing.design() == BridgeWork.Design.STEEL, "The flag overrides the shallow survey and selects steel");
            var issue = BridgeWork.build(level, driver, List.of(inventory), start, Direction.SOUTH, crossing, crossing.design());
            test.assertTrue(issue == null, "The bridge can be installed through shallow fill: " + issue);
            for (int row = 0; row < BridgeFlag.SPAN; row++) {
                var deck = start.south(row);
                test.assertTrue(level.getBlockState(deck).is(Trainmod.WIDE_STEEL_GIRDER.get()), "The marked length uses steel");
                test.assertTrue(level.getBlockState(deck.below()).isAir() == (row >= 2 && row < BridgeFlag.SPAN - 2),
                    "The five clear bays are centered on the flag");
            }
            test.assertTrue(level.getBlockState(spilled).isAir()
                && level.getBlockState(start.east(2)).is(Blocks.STONE_BRICKS)
                && level.getBlockState(end.west(2)).is(Blocks.STONE_BRICKS)
                && level.getBlockState(start.north().east(2)).is(Blocks.STONE_BRICKS)
                && level.getBlockState(end.south().west(2)).is(Blocks.STONE_BRICKS),
                "Flagged bridges remove spilled ballast and retain both approaches with masonry");
            test.assertTrue(level.getBlockState(firstWing).is(Blocks.STONE_BRICKS)
                && level.getBlockState(firstWing.below(2)).is(Blocks.STONE_BRICKS)
                && level.getBlockState(firstWing.below(3)).is(Blocks.STONE)
                && level.getBlockState(secondWing).is(Blocks.STONE_BRICKS)
                && level.getBlockState(secondWing.above()).isAir()
                && level.getBlockState(secondWing.north()).is(ballast.getBlock())
                && level.getBlockState(bareBank).is(Blocks.STONE)
                && level.isEmptyBlock(bareBank.west().south()),
                "Wing walls follow the gravel height down to solid ground and stop at the first break in the gravel");
            test.assertTrue(BridgeWork.survey(level, start, Direction.SOUTH).depths().isEmpty(), "A finished flagged span is not rebuilt");
            var newWing = end.east(3).below();
            level.setBlockAndUpdate(newWing.south(), ballast);
            level.setBlockAndUpdate(newWing.south().below(), ballast);
            level.setBlockAndUpdate(newWing.below(3), Blocks.STONE.defaultBlockState());
            var unfinished = BridgeWork.survey(level, start, Direction.SOUTH);
            test.assertTrue(unfinished.flag() != null && !unfinished.depths().isEmpty(),
                "A flagged bridge surveys a missing wing wall on an existing span");
            level.setBlockAndUpdate(start.east(2), ballast);
            level.setBlockAndUpdate(spilled, ballast);
            GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
            inventory.addItem(new ItemStack(Items.STONE_BRICKS, 16));
            test.assertTrue(unfinished.flag() != null
                && BridgeWork.build(level, driver, List.of(inventory), start, Direction.SOUTH, unfinished, unfinished.design()) == null
                && level.getBlockState(start.east(2)).is(Blocks.STONE_BRICKS) && level.getBlockState(spilled).isAir()
                && level.getBlockState(newWing.below(2)).is(Blocks.STONE_BRICKS) && level.getBlockState(newWing.south()).is(ballast.getBlock()),
                "A second pass finishes an already built span using masonry supplies and no new deck kits");
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void flagInCut(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(14, 126, 8));
        var center = start.south(BridgeFlag.HALF_SPAN);
        var marker = center.west().below(31);
        var ballast = Trainmod.BALLAST.get().defaultBlockState();
        for (int row = -4; row <= 12; row++) {
            var deck = start.south(row);
            RailwayGameTests.straight(level, deck.above(), 0);
            for (int side = -6; side <= 6; side++) {
                var floor = deck.east(side).below(32);
                level.setBlockAndUpdate(floor, Blocks.GRASS_BLOCK.defaultBlockState());
                level.setBlockAndUpdate(floor.below(), Blocks.DIRT.defaultBlockState());
                if (Math.abs(side) <= 1) level.setBlockAndUpdate(deck.east(side), ballast);
            }
        }
        var flags = Trainmod.BRIDGE_FLAG.get();
        var flag = flags.defaultBlockState()
            .setValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING, Direction.SOUTH)
            .setValue(BridgeFlag.DESIGN, BridgeWork.Design.MASONRY.ordinal());
        level.setBlockAndUpdate(marker.below(), flag);
        test.assertTrue(BridgeFlag.find(level, center.above(), new BridgeAlignment(Direction.SOUTH)) == null,
            "A bridge flag 33 blocks below the rail is outside the search");
        level.setBlockAndUpdate(marker.below(), Blocks.GRASS_BLOCK.defaultBlockState());
        for (var design : BridgeWork.Design.values()) {
            level.setBlockAndUpdate(marker, flag.setValue(BridgeFlag.DESIGN, design.ordinal()));
            var survey = BridgeWork.survey(level, start, Direction.SOUTH);
            test.assertTrue(survey.flag() != null && survey.flag().marker().equals(marker) && survey.design() == design,
                "The bridge crew finds the " + design.id() + " flag 32 blocks below the rail");
        }
        var diagonal = new BridgeAlignment(-1, 1);
        var diagonalDeck = center.east(17);
        for (int row = -8; row <= 8; row++) {
            var deck = diagonal.row(diagonalDeck, row);
            RailwayGameTests.straight(level, deck.above(), diagonal.rotation());
            level.setBlockAndUpdate(deck, ballast);
            for (int side = -7; side <= 7; side++) {
                level.setBlockAndUpdate(deck.east(side).below(5), Blocks.STONE.defaultBlockState());
            }
        }
        var diagonalMarker = diagonalDeck.below(4);
        level.setBlockAndUpdate(diagonalMarker, flag.setValue(BridgeFlag.DESIGN, BridgeWork.Design.STEEL.ordinal()));
        var diagonalSurvey = BridgeWork.survey(level, diagonal.row(diagonalDeck, -4), diagonal, BridgeFlag.SPAN);
        test.assertTrue(diagonalSurvey.flag() != null && diagonalSurvey.flag().marker().equals(diagonalMarker)
            && diagonalSurvey.flag().center().equals(diagonalDeck.above()),
            "A flag directly beneath diagonal rails centers the bridge on that track");

        level.setBlockAndUpdate(marker, flag);
        var driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        try {
            var diagonalStart = diagonal.row(diagonalDeck, -4);
            var diagonalIssue = BridgeWork.build(level, driver, List.of(), diagonalStart, diagonal, diagonalSurvey, diagonalSurvey.design());
            test.assertTrue(diagonalIssue == null && level.getBlockState(diagonalDeck).is(Trainmod.WIDE_STEEL_GIRDER.get())
                && level.getBlockState(diagonalMarker).is(flags),
                "The centered diagonal flag builds the marked steel span: " + (diagonalIssue == null ? "" : diagonalIssue.message().getString()));
            var diagonalApproach = diagonal.row(diagonalStart, -1);
            var oldParapet = diagonalApproach.east(2);
            level.setBlockAndUpdate(oldParapet, Blocks.STONE_BRICKS.defaultBlockState());
            level.setBlockAndUpdate(oldParapet.above(), Blocks.STONE_BRICKS.defaultBlockState());
            var retrofit = BridgeWork.survey(level, diagonalStart, diagonal, BridgeFlag.SPAN);
            test.assertTrue(retrofit.flag() != null, "The finished bridge is surveyed again for a narrow diagonal parapet");
            var repair = BridgeWork.build(level, driver, List.of(), diagonalStart, diagonal, retrofit, retrofit.design());
            test.assertTrue(repair == null && level.isEmptyBlock(oldParapet.above())
                && level.getBlockState(oldParapet.east().above()).is(Blocks.STONE_BRICKS)
                && level.getBlockState(oldParapet.east()).is(Blocks.STONE_BRICKS),
                "The retrofit moves the parapet clear of ballast cars and widens the masonry shoulder: "
                    + (repair == null ? "" : repair.message().getString()));
            var widened = oldParapet.east().above();
            var following = widened.east().north();
            var outsideCorner = widened.east();
            test.assertTrue(level.getBlockState(following).is(Blocks.STONE_BRICKS)
                && level.getBlockState(outsideCorner).is(Blocks.STONE_BRICKS),
                "A diagonal parapet step is face-connected on the outside of the approach");
            level.setBlockAndUpdate(outsideCorner, Blocks.AIR.defaultBlockState());
            var interruptedWall = BridgeWork.survey(level, diagonalStart, diagonal, BridgeFlag.SPAN);
            test.assertTrue(interruptedWall.flag() != null && BridgeWork.build(level, driver, List.of(), diagonalStart, diagonal,
                interruptedWall, interruptedWall.design()) == null && level.getBlockState(outsideCorner).is(Blocks.STONE_BRICKS),
                "A second pass joins existing diagonal parapets without changing their clearance");
            var ballastCar = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BALLAST_CAR, diagonalApproach.above());
            for (int row = -1; row <= BridgeFlag.SPAN; row++) {
                var route = RailwayGameTests.at(level, diagonal.row(diagonalStart, row).above());
                test.assertTrue(ballastCar.canMoveTo(level, route, java.util.Set.of()),
                    "A ballast car clears the widened diagonal bridge at row " + row);
            }
            ballastCar.discard();
            for (int row = 0; row < BridgeFlag.SPAN; row++) {
                TrackWork.ballast(level, driver, start.south(row), 64, TrainVehicle.BallastMode.WIDE, List.of());
            }
            test.assertTrue(level.getBlockState(marker.above()).isAir()
                && level.getBlockState(marker.north()).isAir(), "The regulator keeps a low flag exposed across the reserved span");

            var under = start.south(11);
            var unaligned = under.below(3);
            level.setBlockAndUpdate(unaligned, flag);
            level.setBlockAndUpdate(under.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(under, Blocks.AIR.defaultBlockState());
            TrackWork.ballast(level, driver, under, 128, TrainVehicle.BallastMode.WIDE, List.of());
            test.assertTrue(level.getBlockState(under).isAir(), "A centerline flag keeps the ballast out of its marked cut");

            // Recreate the old ballast fill around the flag in the saved cut.
            for (var buried : List.of(marker.above(), marker.north(), marker.south(), marker.west(), marker.east())) {
                level.setBlockAndUpdate(buried, ballast);
            }
            var crossing = BridgeWork.survey(level, start, Direction.SOUTH);
            test.assertTrue(crossing.flag() != null && crossing.flag().marker().equals(marker)
                && crossing.design() == BridgeWork.Design.MASONRY && crossing.flag().clearanceBelow(center, 3) == 31,
                "A flag 32 blocks below the rail marks a 31-block cut beneath the deck even when facing along the track");
            var issue = BridgeWork.build(level, driver, List.of(), start, Direction.SOUTH, crossing, crossing.design());
            test.assertTrue(issue == null && level.getBlockState(marker) == flag
                && level.getBlockState(marker.above()).isAir() && level.getBlockState(marker.below()).is(Blocks.GRASS_BLOCK)
                && level.getBlockState(marker.west()).isAir(), "The bridge crew uncovers the flag and leaves its footing intact: " + issue);
            test.assertTrue(level.getBlockState(center).is(Blocks.STONE_BRICKS)
                && BridgeWork.survey(level, start, Direction.SOUTH).depths().isEmpty(),
                "The completed span remains centered on the flag and needs no repeat excavation");

            var upper = start.above(28);
            var upperMarker = upper.south(BridgeFlag.HALF_SPAN).west();
            var steelFlag = flag.setValue(BridgeFlag.DESIGN, BridgeWork.Design.STEEL.ordinal());
            for (int row = -4; row <= 12; row++) {
                var deck = upper.south(row);
                RailwayGameTests.straight(level, deck.above(), 0);
                for (int side = -5; side <= 5; side++) {
                    level.setBlockAndUpdate(deck.east(side).below(2), Blocks.STONE.defaultBlockState());
                }
            }
            level.setBlockAndUpdate(upperMarker, steelFlag);
            var farApproach = upper.south(BridgeFlag.SPAN);
            var approachMarker = farApproach.east(2).below();
            level.setBlockAndUpdate(approachMarker, steelFlag);
            var muddyDeck = farApproach.north().west();
            var muddyOpening = upper.south(3).west().below();
            level.setBlockAndUpdate(muddyDeck, Blocks.MUD.defaultBlockState());
            level.setBlockAndUpdate(muddyOpening, Blocks.MUD.defaultBlockState());
            var steel = BridgeWork.survey(level, upper, Direction.SOUTH);
            issue = BridgeWork.build(level, driver, List.of(), upper, Direction.SOUTH, steel, steel.design());
            test.assertTrue(issue == null && level.getBlockState(upperMarker).is(Trainmod.WIDE_STEEL_GIRDER.get())
                && level.getBlockState(upperMarker.above()) == steelFlag, "A marker in the deck footprint moves onto it with its design preserved: " + issue);
            test.assertTrue(level.getBlockState(approachMarker) == steelFlag
                && level.getBlockState(approachMarker.above()).isAir()
                && level.getBlockState(farApproach.west(2)).is(Blocks.STONE_BRICKS),
                "The approach leaves another flag exposed and retains the rest of the bank");
            test.assertTrue(level.getBlockState(muddyDeck).is(Trainmod.WIDE_STEEL_GIRDER.get())
                && level.getBlockState(muddyOpening).isAir(), "The bridge crew clears mud from the deck and the passage below");

            var last = upper.above(28);
            var lastCenter = last.south(BridgeFlag.HALF_SPAN);
            var blockedMarker = lastCenter.west();
            var extraMarker = lastCenter.east().below();
            for (int row = -1; row <= BridgeFlag.SPAN; row++) {
                var deck = last.south(row);
                RailwayGameTests.straight(level, deck.above(), 0);
                for (int side = -2; side <= 2; side++) {
                    level.setBlockAndUpdate(deck.east(side).below(2), Blocks.STONE.defaultBlockState());
                }
            }
            level.setBlockAndUpdate(blockedMarker, steelFlag);
            level.setBlockAndUpdate(blockedMarker.above(), Blocks.IRON_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(extraMarker, flag.setValue(BridgeFlag.DESIGN, BridgeFlag.CULVERT));
            var recovered = new SimpleContainer(2);
            var marked = BridgeWork.survey(level, last, Direction.SOUTH);
            issue = BridgeWork.build(level, driver, List.of(recovered), last, Direction.SOUTH, marked, marked.design());
            test.assertTrue(issue == null && level.getBlockState(blockedMarker).is(Trainmod.WIDE_STEEL_GIRDER.get())
                && level.getBlockState(blockedMarker.above()).is(Blocks.IRON_BLOCK) && level.isEmptyBlock(extraMarker)
                && recovered.countItem(flags.asItem()) == 2, "Flags in the structure go to cargo when they cannot remain in place: " + issue);
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void steppedEmbankment(GameTestHelper test) {
        var level = test.getLevel();
        var crest = test.absolutePos(new BlockPos(12, 145, 12));
        crest = crest.north(Math.floorMod(crest.getZ(), 3));
        for (int row = 0; row <= 3; row++) {
            var section = crest.south(row);
            RailwayGameTests.straight(level, section.above(), 0);
            level.setBlockAndUpdate(section.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(section.east(7).below(19), Blocks.STONE.defaultBlockState());
        }
        level.setBlockAndUpdate(crest, Blocks.DIAMOND_ORE.defaultBlockState());
        var spill = crest.south(1).east(4).below();
        var retained = crest.west();
        var ballast = Trainmod.BALLAST.get();
        level.setBlockAndUpdate(spill, ballast.defaultBlockState());
        level.setBlockAndUpdate(retained, ballast.defaultBlockState());
        var driver = test.makeMockServerPlayerInLevel();
        GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
        try {
            var supplies = new SimpleContainer(9);
            supplies.addItem(new ItemStack(Items.STONE_BRICKS, 64));
            supplies.addItem(new ItemStack(Items.COBBLESTONE, 64));
            supplies.addItem(new ItemStack(Items.COBBLESTONE, 64));
            supplies.addItem(new ItemStack(Items.COBBLESTONE, 64));
            TrackWork.ballast(level, driver, crest, 32, TrainVehicle.BallastMode.TRACK_ONLY, List.of(supplies));
            test.assertTrue(level.getBlockState(crest).is(Blocks.DIAMOND_ORE), "Track Only preserves the floor");
            for (int row = 0; row <= 3; row++) {
                TrackWork.ballast(level, driver, crest.south(row), 32, TrainVehicle.BallastMode.NARROW, List.of(supplies));
            }
            test.assertTrue(level.getBlockState(crest).is(ballast) && supplies.countItem(Items.DIAMOND) == 1,
                "The regulator replaces ore and puts the drop into work cargo");
            for (int step = 0; step < 6; step++) {
                var face = crest.east(step + 1).below(1 + step * 3);
                for (int row = 0; row <= 3; row++) {
                    var cobble = face.south(row);
                    var support = cobble.east();
                    test.assertTrue(level.getBlockState(cobble.below(2)).is(Blocks.COBBLESTONE),
                        "A continuous cobblestone wall backs every bay");
                    if (row % 3 == 0) {
                        test.assertTrue(level.getBlockState(support).is(Blocks.STONE_BRICK_STAIRS)
                            && level.getBlockState(support.below(2)).is(Blocks.STONE_BRICKS),
                            "Brick buttresses with stair caps project in front of the wall");
                    } else {
                        test.assertTrue(level.getBlockState(support).isAir(),
                            "Two rows of cobblestone remain exposed between each pair of supports");
                    }
                }
            }
            test.assertTrue(level.getBlockState(crest.east(6).below(19)).is(Blocks.COBBLESTONE)
                && supplies.countItem(Items.STONE_BRICKS) == 28,
                "The wall anchors at the 18-block toe and uses bricks for two rows of buttresses");
            test.assertTrue(level.getBlockState(crest.east(2)).isAir(), "The top of the downhill masonry starts one block below the crest");
            test.assertTrue(level.getBlockState(spill).isAir() && level.getBlockState(retained).is(ballast)
                && supplies.countItem(ballast.asItem()) == 1,
                "Old ballast in front is recovered while the roadbed behind the wall stays in place");
            level.setBlockAndUpdate(spill, ballast.defaultBlockState());
            var first = crest.offset(-8, -6, -6);
            var last = crest.offset(12, 0, 8);
            long before = BlockPos.betweenClosedStream(first, last).filter(pos -> level.getBlockState(pos).is(ballast)).count();
            int recovered = supplies.countItem(ballast.asItem());
            TrackWork.ballast(level, driver, crest.south(1), 0, TrainVehicle.BallastMode.NARROW, List.of(supplies));
            long after = BlockPos.betweenClosedStream(first, last).filter(pos -> level.getBlockState(pos).is(ballast)).count();
            test.assertTrue(level.getBlockState(spill).isAir() && supplies.countItem(ballast.asItem()) - recovered == before - after
                && supplies.countItem(Items.STONE_BRICKS) == 28,
                "Rechecking an existing wall recovers all spilled ballast without rebuilding its buttresses");

            var ledge = crest.east(12);
            RailwayGameTests.straight(level, ledge.above(), 0);
            level.setBlockAndUpdate(ledge, ballast.defaultBlockState());
            level.setBlockAndUpdate(ledge.east(2).below(5), Blocks.STONE.defaultBlockState());
            TrackWork.ballast(level, driver, ledge, 0, TrainVehicle.BallastMode.NARROW, List.of(supplies));
            test.assertTrue(level.getBlockState(ledge.east(2).below(4)).is(Blocks.COBBLESTONE),
                "A short ledge with a steep drop still needs a retaining wall");
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void uphillEmbankment(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(10, 0, 10)).atY(64);
        start = start.north(Math.floorMod(start.getZ(), 3));
        var low = start.north(5).below();
        for (var rail : List.of(start, start.south(), start.south(2), low, start.south(5), start.south(7))) {
            RailwayGameTests.straight(level, rail, 0);
            for (int side = 2; side <= 7; side++) {
                for (int height = -1; height <= 12; height++) {
                    level.setBlockAndUpdate(rail.offset(side, height, 0), Blocks.STONE.defaultBlockState());
                }
            }
        }
        var parallel = start.south(5).east(3);
        RailwayGameTests.straight(level, parallel, 0);
        RailwayGameTests.straight(level, start.south(7).east(5).above(5), 0);
        var driver = test.makeMockServerPlayerInLevel();
        GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
        var regulatorType = Trainmod.VEHICLES.get(TrainVehicle.Kind.BALLAST_CAR).get();
        var car = new TrainVehicle(regulatorType, level, TrainVehicle.Kind.BALLAST_CAR);
        try {
            // Leave a void where the lower bank should sit, with a natural ledge above it.
            for (int side = 1; side <= 6; side++) {
                for (int height = -1; height <= 2; height++) {
                    level.removeBlock(start.south(2).offset(side, height, 0), false);
                }
            }
            var menu = new BallastRegulatorMenu(1, driver.getInventory(), car.cargo, car);
            for (int step = 0; step < 2; step++) car.cycleBallastMode();
            test.assertTrue(menu.uphill() && menu.clickMenuButton(driver, BallastRegulatorMenu.TOGGLE_UPHILL) && !menu.uphill(),
                "New regulators enable uphill work and the cargo menu can turn it off");
            var save = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            car.addAdditionalSaveData(save);
            var restored = new TrainVehicle(regulatorType, level, TrainVehicle.Kind.BALLAST_CAR);
            restored.readAdditionalSaveData(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), save.buildResult()));
            test.assertTrue(!restored.uphillBallast(), "The disabled setting survives reloading the regulator");
            car.cargo.addItem(new ItemStack(Items.STONE_BRICKS, 64));
            car.cargo.addItem(new ItemStack(Items.COBBLESTONE, 64));
            car.regulate(level, driver, start.below());
            test.assertTrue(level.getBlockState(start.east(2)).is(Blocks.STONE), "Turning uphill work off preserves the upper bank");
            menu.clickMenuButton(driver, BallastRegulatorMenu.TOGGLE_UPHILL);
            car.regulate(level, driver, low.below());
            car.regulate(level, driver, start.south(5).below());
            car.regulate(level, driver, start.south(7).below());
            test.assertTrue(level.getBlockState(low.east(2)).is(Blocks.STONE), "Uphill work starts at rail Y64");
            test.assertTrue(level.getBlockState(start.south(5).east(2)).is(Blocks.STONE),
                "A neighboring rail protects its three-block corridor too");
            test.assertTrue(level.getBlockState(start.south(7).east(4).above(5)).is(Blocks.STONE),
                "An elevated neighboring rail also protects its corridor");
            for (int row = 0; row <= 2; row++) car.regulate(level, driver, start.south(row).below());
            for (int height = 0; height < 12; height++) {
                int step = height / 3;
                var support = start.east(2 + step).above(height);
                test.assertTrue(level.getBlockState(support).is(height % 3 == 2 ? Blocks.STONE_BRICK_STAIRS : Blocks.STONE_BRICKS),
                    "Stone-brick supports project in front of the wall and cap each three-course step");
                for (int row = 0; row <= 2; row++) {
                    var rail = start.south(row);
                    test.assertTrue(level.getBlockState(rail.east(3 + step).above(height)).is(Blocks.COBBLESTONE),
                        "The uphill backing runs continuously across the two exposed bays and support");
                    test.assertTrue(level.getBlockState(rail.east().above(height)).isAir()
                        && level.getBlockState(rail.west().above(height)).isAir()
                        && (height == 0 || level.getBlockState(rail.above(height)).isAir()),
                        "The track corridor stays clear");
                }
            }
            test.assertTrue(level.getBlockState(start.east(6).above(12)).is(Blocks.STONE),
                "The regulator stops after twelve courses and leaves the higher bank alone");
            test.assertTrue(level.getBlockState(start.south(2).east().below()).is(Blocks.COBBLESTONE)
                && level.getBlockState(start.south(2).east(2).below()).is(Blocks.COBBLESTONE),
                "A cobblestone shoulder closes the cave between the ballast and the wall");
            int bricks = car.cargo.countItem(Items.STONE_BRICKS);
            car.regulate(level, driver, start.below());
            test.assertTrue(bricks == 52 && car.cargo.countItem(Items.STONE_BRICKS) == bricks,
                "The wall uses twelve bricks for one rib and spends no more on a repeat pass");
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void uphillPortals(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(10, 0, 10)).atY(84);
        for (int row = 0; row <= 11; row++) RailwayGameTests.straight(level, start.south(row), 0);
        for (int row = 0; row <= 11; row++) {
            for (int side = -3; side <= 3; side++) {
                var base = start.offset(side, 0, row);
                level.setBlockAndUpdate(base.below(), Blocks.STONE.defaultBlockState());
                int thickness = switch (row) {
                    case 1 -> 1;
                    case 2, 7 -> 2;
                    case 3, 4, 5, 6, 9, 10 -> 3;
                    default -> 0;
                };
                for (int height = 4; height < 4 + thickness; height++) {
                    level.setBlockAndUpdate(base.above(height), Blocks.DIRT.defaultBlockState());
                }
            }
        }
        var builtRoof = start.south(11).above(4);
        level.setBlockAndUpdate(builtRoof, Blocks.OAK_PLANKS.defaultBlockState());
        var oreJamb = start.south(3).west(2);
        level.setBlockAndUpdate(oreJamb, Blocks.COPPER_ORE.defaultBlockState());
        level.setBlockAndUpdate(oreJamb.above(), Blocks.COPPER_ORE.defaultBlockState());
        var roofOre = start.south(4).above(4);
        level.setBlockAndUpdate(roofOre, Blocks.COAL_ORE.defaultBlockState());
        level.setBlockAndUpdate(start.south(2).above(4), Blocks.DIAMOND_ORE.defaultBlockState());
        var driver = test.makeMockServerPlayerInLevel();
        GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
        try {
            var supplies = new SimpleContainer(9);
            TrackWork.ballast(level, driver, start.south(2).below(), 0, TrainVehicle.BallastMode.WIDE, List.of(supplies));
            test.assertTrue(level.getBlockState(start.south(2).above(4)).is(Blocks.DIAMOND_ORE),
                "The adjacent roof stays in place until the regulator has materials for the portal");
            supplies.addItem(new ItemStack(Items.STONE_BRICKS, 64));
            TrackWork.ballast(level, driver, start.south(2).below(), 0, TrainVehicle.BallastMode.TRACK_ONLY, List.of(supplies));
            TrackWork.ballast(level, driver, start.south(2).below(), 0, TrainVehicle.BallastMode.WIDE, List.of(supplies), false);
            test.assertTrue(level.getBlockState(start.south(2).above(4)).is(Blocks.DIAMOND_ORE),
                "Track Only and a disabled Uphill setting both preserve thin roofs");
            for (int row = 0; row <= 11; row++) {
                TrackWork.ballast(level, driver, start.south(row).below(), 0, TrainVehicle.BallastMode.WIDE, List.of(supplies));
            }
            for (int row : new int[]{1, 2, 7, 9, 10}) {
                for (int side = -1; side <= 1; side++) {
                    test.assertTrue(level.getBlockState(start.offset(side, 4, row)).isAir()
                        && level.getBlockState(start.offset(side, 5, row)).isAir(),
                        "One- and two-layer natural roofs open across the full track corridor");
                }
            }
            for (int row : new int[]{3, 6}) {
                var portal = start.south(row);
                for (int side = -3; side <= 3; side++) {
                    test.assertTrue(level.getBlockState(portal.offset(side, 4, 0)).is(Blocks.STONE_BRICKS),
                        "A stone-brick lintel spans each entrance");
                    if (Math.abs(side) == 2) {
                        test.assertTrue(level.getBlockState(portal.offset(side, 0, 0)).is(Blocks.STONE_BRICKS),
                            "Portal jambs sit outside the gauge");
                    } else if (Math.abs(side) < 2) {
                        test.assertTrue(level.getBlockState(portal.offset(side, 3, 0)).isAir(),
                            "Both portals retain all four blocks of tunnel clearance");
                    }
                }
                test.assertTrue(level.getBlockState(portal.east(3).above(3)).is(Blocks.STONE_BRICKS)
                    && level.getBlockState(portal.east(2).above(5)).is(Blocks.STONE_BRICKS)
                    && !level.getBlockState(portal.east(3).above(5)).is(Blocks.STONE_BRICKS),
                    "The crown and shoulders follow the stepped portal in the reference world");
                test.assertTrue(level.getBlockState(portal.above(6)).is(Blocks.DIRT), "A thicker tunnel keeps its roof");
            }
            test.assertTrue(level.getBlockState(builtRoof).is(Blocks.OAK_PLANKS) && supplies.countItem(Items.DIRT) >= 50,
                "Player construction stays in place and the regulator collects the excavated dirt");
            test.assertTrue(level.getBlockState(oreJamb.above()).is(Blocks.STONE_BRICKS)
                && supplies.countItem(Items.RAW_COPPER) >= 4 && supplies.countItem(Items.DIAMOND) == 1
                && level.getBlockState(roofOre).is(Blocks.COAL_ORE),
                "The portal mines and collects exposed ore while leaving the tunnel's covered interior intact");
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void uphillCutBelowCanopy(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(10, 0, 10)).atY(84);
        for (int row = 0; row <= 4; row++) {
            var rail = start.south(row);
            RailwayGameTests.straight(level, rail, 0);
            for (int side = 2; side <= 5; side++) {
                for (int height = 0; height <= 5; height++) {
                    level.setBlockAndUpdate(rail.offset(side, height, 0), Blocks.DIRT.defaultBlockState());
                }
            }
        }
        for (int side = -1; side <= 1; side++) {
            level.setBlockAndUpdate(start.offset(side, 4, 1), Blocks.GRASS_BLOCK.defaultBlockState());
            level.setBlockAndUpdate(start.offset(side, 4, 2), Blocks.DIRT.defaultBlockState());
            level.setBlockAndUpdate(start.offset(side, 5, 2), Blocks.GRASS_BLOCK.defaultBlockState());
        }
        var highBranch = start.south().above(12);
        var lowBranch = start.south(2).above(11);
        var rootedLog = start.south(4).above(5);
        level.setBlockAndUpdate(highBranch, Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(lowBranch, Blocks.OAK_LOG.defaultBlockState());
        level.setBlockAndUpdate(lowBranch.above(), Blocks.OAK_LEAVES.defaultBlockState());
        level.setBlockAndUpdate(rootedLog.below(), Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(rootedLog, Blocks.OAK_LOG.defaultBlockState());
        var driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        try {
            for (int row = 0; row <= 4; row++) {
                TrackWork.ballast(level, driver, start.south(row).below(), 0, TrainVehicle.BallastMode.WIDE, List.of());
            }
            for (int row = 0; row <= 3; row++) {
                var rail = start.south(row);
                for (int side = -1; side <= 1; side++) {
                    test.assertTrue(level.getBlockState(rail.offset(side, 4, 0)).isAir()
                        && level.getBlockState(rail.offset(side, 5, 0)).isAir(),
                        "The open cut has no thin roofs beneath the tree canopy");
                }
                test.assertTrue(level.getBlockState(rail.east(3)).is(Blocks.COBBLESTONE)
                    && level.getBlockState(rail.east(4).above(3)).is(Blocks.COBBLESTONE),
                    "The stepped retaining wall has no gaps at the cleared rows");
            }
            test.assertTrue(level.getBlockState(highBranch).is(Blocks.OAK_LOG) && level.getBlockState(lowBranch).is(Blocks.OAK_LOG),
                "A cut leaves the separate overhead branches for the treecutters");
            test.assertTrue(level.getBlockState(rootedLog).is(Blocks.OAK_LOG) && level.getBlockState(rootedLog.below()).is(Blocks.DIRT),
                "A trunk rooted on a roof still protects its ground");
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void diagonalBridge(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(9, 142, 6));
        var along = new BridgeAlignment(1, 1);
        for (int row = -4; row <= 16; row++) {
            var deck = along.row(start, row);
            for (int x = -5; x <= 5; x++) {
                level.setBlockAndUpdate(deck.east(x).below(8), Blocks.STONE.defaultBlockState());
                if (row < 0 || row >= 12) level.setBlockAndUpdate(deck.east(x), Blocks.STONE.defaultBlockState());
            }
        }
        for (int x = -5; x <= 8; x++) RailwayGameTests.straight(level, start.offset(x, -7, 1), 4);
        var lower = level.getBlockState(start.offset(1, -7, 1));
        var driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        try {
            var crossing = BridgeWork.survey(level, start, along, 24);
            test.assertTrue(crossing.depths().size() == 12 && crossing.design() == BridgeWork.Design.MASONRY,
                "The bridge car surveys the diagonal even when another railway runs underneath");
            var issue = BridgeWork.build(level, driver, List.of(), start, along, crossing, crossing.design());
            test.assertTrue(issue == null, "The diagonal masonry bridge finds alternate bearing positions: " + issue);
            test.assertTrue(level.getBlockState(start.offset(1, -7, 1)) == lower
                && level.getBlockState(start.offset(1, -8, 1)).is(Blocks.STONE)
                && level.getBlockState(start.offset(1, -4, 1)).isAir(),
                "The lower railway, its footing, and its overhead clearance stay intact");
            test.assertTrue(level.getBlockState(along.row(start, 3).below()).is(Blocks.STONE_BRICKS),
                "The first bearing shifts past the lower railway");
            for (int row = 4; row <= 8; row++) {
                var deck = along.row(start, row);
                test.assertTrue(level.getBlockState(deck.above()).is(Trainmod.TRACK.get(TrackGeometry.Kind.BRIDGE_STRAIGHT).get()),
                    "Guard rails extend along the diagonal deck");
                for (int side = -2; side <= 2; side++) {
                    for (int depth = 1; depth <= 3; depth++) {
                        test.assertTrue(level.getBlockState(deck.east(side).below(depth)).isAir(),
                            "Five full rows are open for passage under the masonry bridge");
                    }
                }
            }

            var steel = start.above(26);
            for (int row = -4; row <= 11; row++) {
                var deck = along.row(steel, row);
                for (int side = -3; side <= 3; side++) {
                    level.setBlockAndUpdate(deck.east(side).below(13), Blocks.STONE.defaultBlockState());
                    if (row < 0 || row >= 8) level.setBlockAndUpdate(deck.east(side), Blocks.STONE.defaultBlockState());
                }
            }
            var lead = along.row(steel, -1).above();
            RailwayGameTests.straight(level, lead, 6);
            var car = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.BRIDGE_CAR).get(), level, TrainVehicle.Kind.BRIDGE_CAR);
            car.cargo.addItem(Trainmod.STEEL_GIRDER.toStack());
            var position = RailNetwork.locate(level, lead, TrackGeometry.origin(lead), new Vec3(1, 0, 1));
            test.assertTrue(position != null, "The bridge work train has a diagonal approach");
            issue = BridgeWork.ahead(level, driver, car, position, 0.25, 4);
            var steelDeck = along.row(steel, 3);
            var center = level.getBlockState(steelDeck);
            var truss = level.getBlockState(steelDeck.below());
            test.assertTrue(issue == null && center.is(Trainmod.WIDE_STEEL_GIRDER.get()) && center.getValue(WideGirder.DIAGONAL)
                && truss.is(Trainmod.UNDERDECK_TRUSS.get()) && truss.getValue(UnderdeckTruss.ANGLED),
                "The bridge car builds a diagonal steel deck and truss ahead of the train: " + issue);
            for (int part = 0; part < WideGirder.DIAGONAL_PARTS; part++) {
                var cell = WideGirder.cell(steelDeck, center, part);
                test.assertTrue(level.getBlockState(cell) == center.setValue(WideGirder.PART, part)
                    && WideGirder.center(cell, level.getBlockState(cell)).equals(steelDeck),
                    "Every diagonal deck part belongs to the same rail section");
            }
            var oldDeck = steel.above(12);
            var old = Trainmod.WIDE_STEEL_GIRDER.get().defaultBlockState().setValue(BridgeBlock.AXIS, Direction.Axis.Z);
            RailwayGameTests.piece(level, oldDeck.above(), TrackGeometry.Kind.BRIDGE_STRAIGHT, 6, true);
            for (int part = 0; part < 3; part++) {
                level.setBlockAndUpdate(WideGirder.cell(oldDeck, old, part), old.setValue(WideGirder.PART, part));
            }
            var oldPosition = RailNetwork.locate(level, oldDeck.above(), TrackGeometry.origin(oldDeck.above()), new Vec3(1, 0, 1));
            test.assertTrue(oldPosition != null, "The older staggered deck still carries diagonal rail");
            BridgeWork.ahead(level, driver, car, oldPosition, 0.25, 4);
            test.assertTrue(level.getBlockState(oldDeck).getValue(WideGirder.DIAGONAL),
                "An active bridge car upgrades its older staggered steel deck");

            var handPlaced = oldDeck.above(12);
            var footing = handPlaced.below();
            level.setBlockAndUpdate(footing, Blocks.STONE.defaultBlockState());
            var kit = Trainmod.WIDE_STEEL_GIRDER.asItem();
            driver.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(kit));
            driver.setYRot(45);
            kit.useOn(new UseOnContext(driver, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(footing).add(0, 0.5, 0), Direction.UP, footing, false)));
            var placed = level.getBlockState(handPlaced);
            test.assertTrue(placed.is(Trainmod.WIDE_STEEL_GIRDER.get()) && placed.getValue(WideGirder.DIAGONAL)
                && placed.getValue(BridgeBlock.AXIS) == Direction.Axis.X,
                "The wide deck kit can place the opposite diagonal by hand");
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void diagonalPortals(GameTestHelper test) {
        var level = test.getLevel();
        var track = test.absolutePos(new BlockPos(19, 143, 6));
        var along = new BridgeAlignment(-1, 1);
        for (int row = 0; row <= 11; row++) {
            var rail = along.row(track, row);
            RailwayGameTests.straight(level, rail, 2);
            for (int offset = -6; offset <= 6; offset++) {
                var cell = TrackWork.slopeCell(rail, -1, -1, offset, true);
                level.setBlockAndUpdate(cell.below(), Blocks.STONE.defaultBlockState());
                if (Math.abs(offset) > 2) {
                    for (int height = 0; height < 7; height++) {
                        level.setBlockAndUpdate(cell.above(height), Blocks.STONE.defaultBlockState());
                    }
                } else {
                    int bottom = row == 4 ? 6 : 4;
                    int thickness = switch (row) {
                        case 3, 6, 9 -> 2;
                        case 4, 5, 7, 8 -> 4;
                        default -> 0;
                    };
                    for (int height = bottom; height < bottom + thickness; height++) {
                        level.setBlockAndUpdate(cell.above(height), Blocks.STONE.defaultBlockState());
                    }
                }
            }
        }
        var driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        try {
            for (int row = 0; row <= 11; row++) {
                TrackWork.ballast(level, driver, along.row(track, row).below(), 0, TrainVehicle.BallastMode.NARROW, List.of());
            }
            for (int row : new int[]{4, 8}) {
                var entrance = along.row(track, row);
                for (int offset = -2; offset <= 2; offset++) {
                    var aisle = TrackWork.slopeCell(entrance, -1, -1, offset, true);
                    test.assertTrue(level.getBlockState(aisle.above(4)).is(Blocks.STONE_BRICKS)
                        && level.getBlockState(aisle.above(3)).isAir(), "The stepped portal crosses the whole diagonal opening");
                }
                test.assertTrue(level.getBlockState(TrackWork.slopeCell(entrance, -1, -1, 3, true)).is(Blocks.STONE_BRICKS),
                    "The diagonal jamb closes the corner next to the rail opening");
            }
            for (int row : new int[]{2, 3, 9, 10}) {
                var approach = along.row(track, row);
                test.assertTrue(level.getBlockState(approach.above(4)).isAir()
                    && level.getBlockState(TrackWork.slopeCell(approach, -1, -1, 3, true).above()).isAir(),
                    "The diagonal approach clears thin aprons and the missed rock strip beside the wall");
            }
            test.assertTrue(level.getBlockState(along.row(track, 5).above(6)).is(Blocks.STONE)
                && level.getBlockState(along.row(track, 6).above(4)).is(Blocks.STONE)
                && level.getBlockState(along.row(track, 4).above(8)).is(Blocks.STONE),
                "High and locally thin sections keep the natural roof of a continuous tunnel");
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void diagonalWalls(GameTestHelper test) {
        var level = test.getLevel();
        var track = test.absolutePos(new BlockPos(11, 145, 11));
        var ballast = Trainmod.BALLAST.get();
        for (int row = 0; row <= 3; row++) {
            var rail = track.offset(row, 0, row);
            RailwayGameTests.straight(level, rail, 6);
            level.setBlockAndUpdate(rail.below(), ballast.defaultBlockState().setValue(TrackBlock.ROTATION, 6));
            for (int height = 4; height < 12; height++) {
                for (int offset = 6; offset <= 14; offset++) {
                    var bank = TrackWork.slopeCell(rail.above(height), -1, 1, offset, true);
                    level.setBlockAndUpdate(bank, Blocks.STONE.defaultBlockState());
                }
            }
            var toe = TrackWork.slopeCell(rail.below(20), 1, -1, 14, true);
            level.setBlockAndUpdate(toe, Blocks.STONE.defaultBlockState());
        }
        var driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        try {
            for (int row = 0; row <= 3; row++) {
                TrackWork.ballast(level, driver, track.offset(row, -1, row), 0, TrainVehicle.BallastMode.NARROW, List.of());
            }
            for (int row = 0; row <= 3; row++) {
                var rail = track.offset(row, 0, row);
                test.assertTrue(level.getBlockState(rail.offset(-3, 0, 3)).is(Blocks.COBBLESTONE)
                    && level.getBlockState(rail.offset(-1, -1, 1)).is(Blocks.COBBLESTONE),
                    "The diagonal upper wall and cave cap are continuous");
                test.assertTrue(level.getBlockState(rail.offset(1, -2, -1)).is(Blocks.COBBLESTONE)
                    && level.getBlockState(rail.offset(1, -1, -1)).isAir(),
                    "The diagonal downhill wall starts one course lower");
            }
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static void ballastCrusher(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(8, 126, 8));
        for (int row = -2; row <= 9; row++) RailwayGameTests.straight(level, start.south(row), 0);
        var crusher = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BALLAST_CRUSHER, start);
        var regulator = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BALLAST_CAR, start.south(4));
        var driver = test.makeMockServerPlayerInLevel();
        try {
            RailwayAdditionsGameTest.couple(driver, crusher, 1, regulator, -1);
            crusher.cargo.addItem(new ItemStack(Items.COBBLESTONE));
            crusher.cargo.addItem(new ItemStack(Items.GRAVEL));
            test.assertTrue(java.util.stream.IntStream.range(0, 20).filter(BallastCrusher::scheduled).count() == 12,
                "The crusher runs twelve processing cycles per second");
            var fuel = new VehicleFuel();
            test.assertTrue(!BallastCrusher.process(level, crusher, fuel) && crusher.cargo.countItem(Items.COBBLESTONE) == 1,
                "An unfueled crusher leaves its input in place");
            crusher.supplies.setItem(0, Trainmod.DIESEL_BUCKET.toStack());
            test.assertTrue(BallastCrusher.process(level, crusher, fuel) && BallastCrusher.process(level, crusher, fuel),
                "Diesel powers conversion of both inputs");
            test.assertTrue(crusher.cargo.isEmpty() && crusher.supplies.getItem(0).is(Items.BUCKET)
                && regulator.cargo.countItem(Trainmod.BALLAST.asItem()) == 2,
                "The crusher returns the empty bucket and transfers ballast to the attached regulator");
        } finally {
            crusher.discard();
            regulator.discard();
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
            regulator.cycleBallastMode();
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
        var preset = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, nether.registryAccess());
        preset.putInt("BallastMode", TrainVehicle.BallastMode.NARROW.ordinal());
        netherRegulator.readAdditionalSaveData(TagValueInput.create(ProblemReporter.DISCARDING, nether.registryAccess(), preset.buildResult()));
        test.assertTrue(netherRegulator.ballastMode() == TrainVehicle.BallastMode.NETHER,
            "Nether operation defaults independently of the saved Overworld mode");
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
        var stock = new SimpleContainer(8);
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
            "An unfunded Nether crossing leaves the fire and terrain in place. Result: " + issue);
        stock.setItem(4, new ItemStack(Items.NETHER_BRICKS, 64));
        stock.setItem(5, new ItemStack(Items.NETHER_BRICKS, 64));
        stock.setItem(6, new ItemStack(Items.NETHER_BRICKS, 64));
        stock.setItem(7, new ItemStack(Items.NETHER_BRICKS, 64));
        issue = BridgeWork.build(nether, engineer, List.of(stock), deck, Direction.SOUTH, crossing, crossing.design());
        test.assertTrue(issue == null && nether.getBlockState(deck).is(Blocks.NETHER_BRICKS)
            && nether.getBlockState(deck.below()).is(Blocks.NETHER_BRICKS)
            && stock.countItem(Items.STONE_BRICKS) == 64 && stock.countItem(Items.STONE) == 64,
            "A funded Nether crossing uses Nether Bricks throughout its masonry. Result: " + issue);
        var bridgeRail = Trainmod.TRACK.get(TrackGeometry.Kind.BRIDGE_STRAIGHT).get();
        test.assertTrue(nether.getBlockState(deckFire).is(bridgeRail) && nether.getBlockState(footingFire).is(Blocks.NETHER_BRICKS)
            && nether.getBlockState(footingFire.below()).is(Blocks.SOUL_SOIL)
            && nether.getBlockState(approachFire).is(bridgeRail), "The bridge clears the fire and lays Nether Bricks down to the existing footing");
        test.assertTrue(nether.getBlockState(shoulder).is(Blocks.NETHER_BRICKS) && nether.getBlockState(shoulder.above()).isAir()
            && nether.getBlockState(shoulder.above(2)).isAir() && nether.getBlockState(raisedRailCell).is(bridgeRail),
            "The deck and rail continue through uneven terrain within the track clearance");
        test.assertTrue(nether.getBlockState(sprouts).isAir() && nether.getBlockState(roots).isAir()
            && nether.getBlockState(roots.below()).is(Blocks.NETHER_BRICKS) && nether.getBlockState(canopy).is(bridgeRail),
            "The bridge clears roots, sprouts, and fungal canopy where it extends the deck");
        for (int row = 1; row <= 5; row++) {
            test.assertTrue(nether.getBlockState(deck.south(row).below()).isAir(),
                "A short Nether span extends far enough to leave five open rows");
        }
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
