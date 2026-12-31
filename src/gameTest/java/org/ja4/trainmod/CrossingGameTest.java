package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class CrossingGameTest {
    static void angledCrossings(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(8, 3, 6));
        RailwayGameTests.piece(level, root, TrackGeometry.Kind.STRAIGHT_12, 14, true);
        var first = root.offset(3, 0, 3);
        var next = first.offset(1, 0, 1);
        var diagonal = root.offset(8, 0, 8);
        var diagonalNext = diagonal.offset(1, 0, 1);
        var straight = root.offset(15, 0, 5);
        RailwayGameTests.straight(level, straight, 0);
        RailwayGameTests.straight(level, straight.north(), 0);
        var cardinalMast = first.offset(-2, 0, -1);
        var angledMast = first.offset(-3, 0, -1);
        var diagonalMast = diagonal.offset(-2, 0, 0);
        var ramp = Trainmod.CROSSING_RAMP.get();
        var flat = Trainmod.CROSSING_FLAT.get();
        var gate = Trainmod.CROSSING_GATE.get();
        var player = test.makeMockServerPlayerInLevel();
        try {
            for (var rail : List.of(first, next)) {
                var west = new BlockPos(first.getX() - 2, rail.getY(), rail.getZ());
                place(test, player, ramp, west, -90);
                for (int i = 1; i < 5; i++) {
                    if (!west.east(i).equals(rail)) place(test, player, flat, west.east(i), -90);
                }
                place(test, player, ramp, west.east(5), 90);
            }
            place(test, player, gate, cardinalMast, 0);
            place(test, player, gate, angledMast, -45);
            for (var rail : List.of(diagonal, diagonalNext)) {
                place(test, player, Trainmod.SPRUCE_CROSSING_RAMP.get(), rail.offset(-1, 0, 1), -135);
                place(test, player, ramp, rail.offset(1, 0, -1), 45);
            }
            place(test, player, gate, diagonalMast, -45);
            place(test, player, ramp, straight.offset(-1, 0, 1), -135);
            place(test, player, ramp, straight.offset(1, 0, -1), 45);
        } finally {
            player.discard();
        }

        var railState = level.getBlockState(first);
        test.assertTrue(CrossingDeck.coveredAxis(level, first, railState) == CrossingHeading.NORTH_WEST,
            "Cardinal ramps and flats pave a diagonal track at a skew crossing");
        test.assertTrue(CrossingDeck.coveredAxis(level, straight, level.getBlockState(straight)) == CrossingHeading.SOUTH,
            "Diagonal ramps can also pave a cardinal track");
        var straightGroove = Vec3.atLowerCornerOf(straight.north()).add(0.70, 0.18, 0.85);
        test.assertTrue(level.noBlockCollision(null, AABB.ofSize(straightGroove, 0.01, 0.01, 0.01)),
            "Diagonal road infill leaves the flangeway open in the neighboring cardinal track block");
        var panels = railState.getCollisionShape(level, first).toAabbs();
        double offset = CurveBanking.GAUGE / (2 * Math.sqrt(2));
        test.assertTrue(panels.stream().anyMatch(box -> box.contains(0.5, 0.21, 0.5))
            && panels.stream().noneMatch(box -> box.contains(0.5 + offset, 0.21, 0.5 - offset)
                || box.contains(0.5 - offset, 0.21, 0.5 + offset)), "The deck fills the gauge and leaves both diagonal flangeways open");
        for (var track : List.of(first, diagonal)) {
            double inside = (CurveBanking.GAUGE / 2 - 0.045) / Math.sqrt(2);
            for (int side : new int[]{-1, 1}) {
                var point = Vec3.atBottomCenterOf(track).add(side * (0.46 + inside), 0.21, side * (0.46 - inside));
                test.assertTrue(level.noBlockCollision(null, AABB.ofSize(point, 0.01, 0.01, 0.01)),
                    "Both flangeways stay clear where the rails cross the edges of the track block");
            }
        }
        for (var axis : List.of(CrossingHeading.NORTH_WEST, CrossingHeading.SOUTH_WEST)) {
            var across = new Vec3(-axis.z, 0, axis.x).normalize();
            CrossingDeck.panelFaces(axis, (a, b, c, d) -> {
                var projections = List.of(a.dot(across), b.dot(across), c.dot(across), d.dot(across));
                double min = java.util.Collections.min(projections), max = java.util.Collections.max(projections);
                test.assertTrue(!(min < -0.20 && max > -0.20) && !(min < 0.20 && max > 0.20),
                    "The diagonal deck mesh leaves both grooves open down to the ties");
            });
        }
        test.assertTrue(CrossingHeading.of(level.getBlockState(diagonal.offset(-1, 0, 1))) == CrossingHeading.NORTH_EAST
            && CrossingHeading.of(level.getBlockState(diagonalMast)) == CrossingHeading.SOUTH_EAST,
            "Ramp and gate items place at 45 degrees");
        test.assertTrue(CrossingGate.controlledTracks(level, cardinalMast, level.getBlockState(cardinalMast)).equals(Set.of(first, next)),
            "A cardinal gate monitors both filled lanes across the angled track");
        test.assertTrue(CrossingGate.controlledTracks(level, angledMast, level.getBlockState(angledMast)).contains(first),
            "A diagonally placed gate can reach a square approach");
        test.assertTrue(CrossingGate.controlledTracks(level, diagonalMast, level.getBlockState(diagonalMast)).equals(Set.of(diagonal, diagonalNext)),
            "A diagonal gate monitors both lanes of an entirely diagonal crossing");
        var gap = diagonal.west();
        var pavedCorner = AABB.ofSize(Vec3.atLowerCornerOf(gap).add(0.78, 0.2, 0.68), 0.035, 0.035, 0.035);
        var outside = AABB.ofSize(Vec3.atLowerCornerOf(gap).add(0.2, 0.2, 0.2), 0.035, 0.035, 0.035);
        test.assertTrue(level.getBlockState(gap).isAir() && !level.noBlockCollision(null, pavedCorner)
            && level.noBlockCollision(null, outside), "The corner infill supports the road only inside its diagonal edge");

        var parked = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BATTERY_SHUNTER, diagonalNext);
        test.runAfterDelay(4, () -> {
            test.assertTrue(powered(level, diagonalMast), "Stock on the diagonal crossing activates its gate");
            parked.discard();
            level.removeBlock(diagonal.offset(-1, 0, 1), false);
            test.assertTrue(level.getBlockState(diagonal).getCollisionShape(level, diagonal).isEmpty(),
                "Removing a diagonal approach removes its panels");
            test.assertTrue(level.noBlockCollision(null, pavedCorner), "Removing the approach also removes the corner infill");
            test.succeed();
        });
    }

    static void railroadCrossing(GameTestHelper test) {
        var level = test.getLevel();
        var concrete = new ItemStack(Blocks.CONCRETE.pick(DyeColor.WHITE));
        var iron = new ItemStack(Items.IRON_INGOT);
        var gateInput = CraftingInput.of(3, 3, List.of(concrete, new ItemStack(Items.REDSTONE), concrete,
            iron, new ItemStack(Items.NOTE_BLOCK), iron, ItemStack.EMPTY, iron, ItemStack.EMPTY));
        var gateRecipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, gateInput, level).orElseThrow().value();
        test.assertTrue(gateRecipe.assemble(gateInput).is(Trainmod.CROSSING_GATE.get().asItem()),
            "A note block crafts a railroad crossing gate");
        var grayConcrete = new ItemStack(Blocks.CONCRETE.pick(DyeColor.GRAY));
        var flatInput = CraftingInput.of(1, 3, List.of(grayConcrete, grayConcrete, grayConcrete));
        var flatRecipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, flatInput, level).orElseThrow().value();
        var flats = flatRecipe.assemble(flatInput);
        test.assertTrue(flats.is(Trainmod.CROSSING_FLAT.get().asItem()) && flats.getCount() == 6,
            "A vertical concrete column crafts six crossing flats");
        var slabInput = CraftingInput.of(3, 1, List.of(grayConcrete, grayConcrete, grayConcrete));
        var slabRecipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, slabInput, level).orElseThrow().value();
        test.assertTrue(slabRecipe.assemble(slabInput).is(Blocks.CONCRETE_SLAB.pick(DyeColor.GRAY).asItem()),
            "A horizontal concrete row still crafts vanilla slabs");
        var spruce = new ItemStack(Blocks.SPRUCE_PLANKS);
        var rampInput = CraftingInput.of(2, 2, List.of(spruce, ItemStack.EMPTY, spruce, spruce));
        var rampRecipe = level.recipeAccess().getRecipeFor(RecipeType.CRAFTING, rampInput, level).orElseThrow().value();
        var spruceRamps = rampRecipe.assemble(rampInput);
        test.assertTrue(spruceRamps.is(Trainmod.SPRUCE_CROSSING_RAMP.get().asItem()) && spruceRamps.getCount() == 4,
            "Three spruce planks in an L craft four spruce crossing ramps");

        var root = test.absolutePos(new BlockPos(8, 3, 6));
        RailwayGameTests.straight(level, root.north(), 0);
        RailwayGameTests.piece(level, root, TrackGeometry.Kind.STRAIGHT_12, 0, true);
        RailwayGameTests.piece(level, root.south(12), TrackGeometry.Kind.STRAIGHT_6, 0, true);
        RailwayGameTests.piece(level, root.east(3), TrackGeometry.Kind.STRAIGHT_12, 0, true);
        RailwayGameTests.piece(level, root.east(6), TrackGeometry.Kind.STRAIGHT_12, 0, true);
        var track = root.south(6);
        var secondTrack = track.east(3);
        var west = track.west();
        var east = secondTrack.east();
        var firstMast = west.north();
        var secondMast = east.south(2);
        var originalTrack = level.getBlockState(track);
        test.assertTrue(originalTrack.getCollisionShape(level, track).isEmpty(), "An ordinary straight has no deck collision");

        var player = test.makeMockServerPlayerInLevel();
        try {
            var ramp = Trainmod.CROSSING_RAMP.get();
            place(test, player, Trainmod.SPRUCE_CROSSING_RAMP.get(), west, -90);
            place(test, player, ramp, east, 90);
            place(test, player, Trainmod.CROSSING_FLAT.get(), track.east(), -90);
            place(test, player, Trainmod.CROSSING_FLAT.get(), track.east(2), -90);
            test.assertTrue(level.getBlockState(west).getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.EAST
                && level.getBlockState(east).getValue(BlockStateProperties.HORIZONTAL_FACING) == Direction.WEST,
                "The ramp rises in the direction the builder faces");
            var rampState = level.getBlockState(west);
            var flatPos = track.east();
            var flatState = level.getBlockState(flatPos);
            test.assertTrue(rampState.getShape(level, west).toAabbs().equals(flatState.getShape(level, flatPos).toAabbs())
                && rampState.getCollisionShape(level, west).toAabbs().equals(flatState.getCollisionShape(level, flatPos).toAabbs()),
                "The ramp and flat have the same outline and walking surface");
            place(test, player, ramp, west.south(), -90);
            place(test, player, ramp, east.south(), 90);
            place(test, player, Trainmod.CROSSING_FLAT.get(), track.east().south(), -90);
            place(test, player, Trainmod.CROSSING_FLAT.get(), track.east(2).south(), -90);
            place(test, player, Trainmod.CROSSING_GATE.get(), firstMast, 0);
            place(test, player, Trainmod.CROSSING_GATE.get(), secondMast, 180);
            player.setShiftKeyDown(true);
            var gate = Trainmod.CROSSING_GATE.get();
            var hit = new BlockHitResult(Vec3.atCenterOf(firstMast), Direction.UP, firstMast, false);
            for (int length : new int[]{2, 3, 4, 1}) {
                gate.useWithoutItem(level.getBlockState(firstMast), level, firstMast, player, hit);
                test.assertTrue(level.getBlockState(firstMast).getValue(CrossingGate.LENGTH) == length,
                    "Crouch-use cycles the arm through whole lengths from one to four");
            }
        } finally {
            player.discard();
        }

        test.assertTrue(level.getBlockState(track) == originalTrack, "Building a deck preserves the existing rail block");
        var panels = originalTrack.getCollisionShape(level, track).toAabbs();
        test.assertTrue(panels.size() == 3 && panels.stream().noneMatch(box ->
            box.contains(0.31, 0.21, 0.5) || box.contains(0.69, 0.21, 0.5)),
            "The concrete leaves both inside flangeways open beneath the rail heads");
        var tracks = Set.of(track, secondTrack, track.south(), secondTrack.south());
        test.assertTrue(CrossingGate.controlledTracks(level, firstMast, level.getBlockState(firstMast)).equals(tracks)
            && CrossingGate.controlledTracks(level, secondMast, level.getBlockState(secondMast)).equals(tracks),
            "Both one-block gates control the two tracks across both lanes of their shared crossing");

        var rail = RailNetwork.linedRailsAt(level, track).getFirst();
        double center = rail.project(TrackGeometry.origin(track));
        var approach = new RailNetwork.Position(rail, center - 4.75, 1);
        test.assertTrue(CrossingGate.approaching(level, tracks, approach, 0.020, 0.5)
            && !CrossingGate.approaching(level, tracks, approach, 0.015, 0.5)
            && !CrossingGate.approaching(level, tracks, approach, -0.020, 0.5),
            "Warnings account for the ten-second range and the signed travel direction");
        test.assertTrue(CrossingGate.approaching(level, tracks, new RailNetwork.Position(rail, center + 4.75, 1), -0.020, 0.5),
            "Trains can approach in reverse from the other end of the crossing");
        var previous = RailNetwork.linedRailsAt(level, root.north()).getFirst();
        test.assertTrue(CrossingGate.approaching(level, tracks, new RailNetwork.Position(previous, 0.5, 1), 0.04, 0.5),
            "The warning follows a connected approach across track-piece boundaries");
        test.assertTrue(CrossingGate.approaching(level, tracks, new RailNetwork.Position(rail, center - 2, 1), 0, 0.5)
            && !CrossingGate.approaching(level, tracks, new RailNetwork.Position(rail, center - 2.1, 1), 0, 0.5),
            "A stopped train triggers the gate when the end of its body is within one block of the deck");
        var parallel = RailNetwork.linedRailsAt(level, track.east(6)).getFirst();
        test.assertTrue(!CrossingGate.approaching(level, tracks, new RailNetwork.Position(parallel, center - 2, 1), 0.08, 0.5),
            "An unrelated parallel track never activates the gates");

        hornPattern(test, rail, center, tracks, 1);
        hornPattern(test, rail, center + 1, tracks, -1);

        var parked = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BATTERY_SHUNTER, secondTrack);
        test.startSequence()
            .thenIdle(4)
            .thenExecute(() -> {
                test.assertTrue(powered(level, firstMast) && powered(level, secondMast),
                    "A parked train on the second track closes both gates");
                parked.discard();
            })
            .thenIdle(59)
            .thenExecute(() -> test.assertTrue(powered(level, firstMast) && powered(level, secondMast),
                "The arms stay down for the full three seconds after the crossing is clear"))
            .thenIdle(3)
            .thenExecute(() -> {
                test.assertTrue(!powered(level, firstMast) && !powered(level, secondMast),
                    "Gates reopen after the clearance interval");
                level.removeBlock(track.east(), false);
                test.assertTrue(originalTrack.getCollisionShape(level, track).isEmpty(),
                    "Removing a deck piece uncovers the original track immediately");
            })
            .thenSucceed();
    }

    private static void hornPattern(GameTestHelper test, RailNetwork.Rail rail, double crossingCenter,
                                    Set<BlockPos> tracks, int direction) {
        var level = test.getLevel();
        var horn = new CrossingHorn();
        double speed = direction * 0.05;
        double halfLength = 0.5;
        var lead = RailNetwork.advance(level, new RailNetwork.Position(rail, crossingCenter, 1), -direction * 6.9);
        List<Integer> durations = new ArrayList<>();
        int start = -1;
        int lastStart = -1;
        int entry = -1;
        for (int tick = 100; tick < 290; tick++) {
            var nose = RailNetwork.advance(level, lead, direction * halfLength);
            if (entry < 0 && RailNetwork.crossesCells(level, nose, speed, tracks::contains)) entry = tick;
            horn.update(level, lead, speed, halfLength, tick);
            if (horn.sounding(tick)) {
                if (start < 0) start = lastStart = tick;
            } else if (start >= 0) {
                durations.add(tick - start);
                start = -1;
            }
            lead = RailNetwork.advance(level, lead, speed);
        }
        test.assertTrue(durations.equals(List.of(32, 32, 12, 32)) && lastStart == entry,
            "The horn sounds long, long, short, long in either direction, with the final blast on entry: " + durations);
    }

    private static boolean powered(ServerLevel level, BlockPos pos) {
        return level.getBlockState(pos).getValue(BlockStateProperties.POWERED);
    }

    private static void place(GameTestHelper test, ServerPlayer player, Block block,
                              BlockPos pos, float yaw) {
        player.level().setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
        player.setPos(Vec3.atCenterOf(pos).add(0, 2, 0));
        player.setYRot(yaw);
        var item = new ItemStack(block);
        player.setItemInHand(InteractionHand.MAIN_HAND, item);
        test.assertTrue(item.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atBottomCenterOf(pos), Direction.UP, pos.below(), false))).consumesAction(),
            "The crossing part places from an item");
        test.assertTrue(player.level().getBlockState(pos).is(block), "The crossing part stays in the selected spot");
    }
}
