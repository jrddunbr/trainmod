package org.ja4.trainmod;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

final class CargoStationGameTest {
    private CargoStationGameTest() {}

    static void items(GameTestHelper test) {
        var level = test.getLevel();
        var center = test.absolutePos(new BlockPos(10, 110, 10));
        var player = playerAt(test, center.west(3));
        var block = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.GONDOLA_LOADER).get();
        var root = center.above(3);
        RailwayGameTests.straight(level, center, 0);
        var straightKit = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT).get();
        level.setBlockAndUpdate(root, Blocks.BEDROCK.defaultBlockState());
        var kit = new ItemStack(block);
        player.setItemInHand(InteractionHand.MAIN_HAND, kit);
        test.assertTrue(!block.asItem().useOn(useAt(player, center)).consumesAction() && kit.getCount() == 1
            && level.getBlockState(center.south()).isAir(), "An obstructed kit places and consumes nothing");
        level.removeBlock(root, false);
        test.assertTrue(player.gameMode.useItemOn(player, level, kit, InteractionHand.MAIN_HAND, hit(center)).consumesAction()
            && kit.isEmpty(), "One normal track click replaces the existing center rail and installs the frame");
        test.assertTrue(level.getBlockState(center).is(Trainmod.CARGO_STATION_RAIL.get())
            && RailNetwork.railAt(level, center.north()) != null && RailNetwork.railAt(level, center.south()) != null,
            "All three cells belong to the station's runnable track");
        test.assertTrue(level.getBlockState(center.west()).isAir() && level.getBlockState(center.east()).isAir()
            && level.getBlockState(center.west(2)).is(block) && level.getBlockState(center.east(2)).is(block)
            && level.getBlockState(center.above()).isAir() && level.getBlockState(center.above(2)).isAir(),
            "The gantry feet sit two blocks off center and the hopper leaves two clear blocks over the rail");
        var displaced = level.getEntitiesOfClass(ItemEntity.class, new AABB(center).inflate(3), e -> e.getItem().is(straightKit));
        test.assertTrue(displaced.size() == 1 && displaced.getFirst().getItem().getCount() == 1,
            "The displaced straight track kit drops at the site");
        displaced.getFirst().discard();
        var machine = (CargoStation.Machine) level.getBlockEntity(root);
        var chestPos = root.above();
        level.setBlockAndUpdate(chestPos, Blocks.CHEST.defaultBlockState());
        var chest = (ChestBlockEntity) level.getBlockEntity(chestPos);
        chest.setItem(0, new ItemStack(Items.SAND, 19));
        chest.setItem(1, new ItemStack(Items.GRAVEL, 17));
        var menu = new CargoStationMenu(1, player.getInventory(), machine);
        menu.setCarried(new ItemStack(Items.GRAVEL, 3));
        menu.clicked(0, 0, ContainerInput.PICKUP, player);
        test.assertTrue(menu.clickMenuButton(player, 0) && machine.whitelist
            && machine.filters.getItem(0).is(Items.GRAVEL) && menu.getCarried().getCount() == 3,
            "An item sample configures the whitelist without consuming cargo");
        menu.clicked(0, 0, ContainerInput.QUICK_MOVE, player);
        test.assertTrue(machine.filters.getItem(0).is(Items.GRAVEL), "Shift-click cannot extract a filter sample");
        var gondola = RailwayGameTests.vehicle(level, TrainVehicle.Kind.GONDOLA, center);
        var parked = gondola.cursor();
        gondola.moveToRail(RailNetwork.advance(level, parked, 1.35));
        test.runAfterDelay(12, () -> {
            test.assertTrue(gondola.cargo.isEmpty(), "The loader waits until the open bed is under the hopper");
            gondola.moveToRail(parked);
        });
        test.runAfterDelay(24, () -> {
            test.assertTrue(gondola.cargo.countItem(Items.GRAVEL) == 17 && chest.countItem(Items.SAND) == 19
                && chest.countItem(Items.GRAVEL) == 0, "The stopped gondola loads only whitelisted cargo from a vanilla chest");
            player.gameMode.destroyBlock(root.east());
            test.assertTrue(level.getBlockState(root).isAir() && level.getBlockState(center).isAir()
                && level.getBlockState(center.north()).isAir() && level.getBlockState(center.south()).isAir(),
                "Breaking a frame member removes all the station rails");
            var kits = level.getEntitiesOfClass(ItemEntity.class, new AABB(root).inflate(3), e -> e.getItem().is(block.asItem()));
            test.assertTrue(kits.size() == 1 && kits.getFirst().getItem().get(Trainmod.CARGO_STATION_CONTENTS.get()).whitelist(),
                "One recovered kit retains the item's filter configuration");
            gondola.discard();
            player.setItemInHand(InteractionHand.MAIN_HAND, kits.getFirst().getItem().copy());
            kits.getFirst().discard();
            test.assertTrue(block.asItem().useOn(useAt(player, center.below())).consumesAction(), "The recovered filter kit reinstalls on the same roadbed");
            player.gameMode.destroyBlock(center.south());
            test.assertTrue(level.getBlockState(root).isAir() && level.getBlockState(center).isAir()
                && level.getBlockState(center.north()).isAir() && level.getBlockState(center.south()).isAir(),
                "Breaking an owned rail dismantles all the rails and the frame");
            var railDrops = level.getEntitiesOfClass(ItemEntity.class, new AABB(center).inflate(4),
                e -> e.getItem().is(Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT).get()));
            test.assertTrue(railDrops.isEmpty(), "Station rails cannot be harvested separately from the kit");
            level.getServer().getPlayerList().remove(player);
            test.succeed();
        });
    }

    static void loadingDock(GameTestHelper test) {
        var level = test.getLevel();
        var center = test.absolutePos(new BlockPos(10, 110, 10));
        var player = playerAt(test, center.west(3));
        RailwayGameTests.straight(level, center, 0);
        var track = level.getBlockState(center);
        var platform = center.west(2);
        var dock = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.WOOD_LOADING_DOCK).get();
        var dockPos = platform.above();
        level.setBlockAndUpdate(platform, Trainmod.DARK_WOOD_PLATFORM.get().defaultBlockState());
        var kit = new ItemStack(dock);
        player.setItemInHand(InteractionHand.MAIN_HAND, kit);
        test.assertTrue(dock.asItem().useOn(useAt(player, platform)).consumesAction() && kit.isEmpty()
            && level.getBlockState(dockPos).is(dock) && level.getBlockState(center) == track
            && StationFurniture.isPlatform(level.getBlockState(dockPos)),
            "The single dock mounts on a platform two blocks from straight track and works as a platform itself");
        var machine = (CargoStation.Machine) level.getBlockEntity(dockPos);
        var inlet = dockPos.above();
        var outlet = platform.below();
        level.setBlockAndUpdate(inlet, Blocks.HOPPER.defaultBlockState());
        level.setBlockAndUpdate(outlet, Blocks.HOPPER.defaultBlockState());
        var source = (HopperBlockEntity) level.getBlockEntity(inlet);
        var destination = (HopperBlockEntity) level.getBlockEntity(outlet);
        source.setItem(0, new ItemStack(Items.GRAVEL, 16));
        var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BOXCAR, center);
        test.runAfterDelay(16, () -> {
            test.assertTrue(car.cargo.countItem(Items.GRAVEL) == 16 && source.isEmpty() && destination.isEmpty(),
                "The upper hopper loads the stopped boxcar");
            var menu = new CargoStationMenu(1, player.getInventory(), machine);
            test.assertTrue(menu.clickMenuButton(player, 1) && !machine.loading(), "The same dock switches to unloading in its GUI");
        });
        test.runAfterDelay(32, () -> {
            test.assertTrue(car.cargo.isEmpty() && destination.countItem(Items.GRAVEL) == 16,
                "Unloading moves the boxcar cargo into the hopper under the supporting platform");
            level.getServer().getPlayerList().remove(player);
            car.discard();
            test.succeed();
        });
    }

    static void replaceLongStraight(GameTestHelper test) {
        var level = test.getLevel();
        var start = test.absolutePos(new BlockPos(10, 110, 10));
        var center = start.south(3);
        for (int x = -2; x <= 2; x++) {
            for (int z = 0; z <= 7; z++) {
                level.setBlockAndUpdate(start.offset(x, -1, z), Blocks.DIRT.defaultBlockState());
                level.setBlockAndUpdate(start.offset(x, -2, z), Blocks.DIRT.defaultBlockState());
            }
        }
        RailwayGameTests.piece(level, start, TrackGeometry.Kind.STRAIGHT_8, 0, true);
        level.setBlockAndUpdate(center.below(), Trainmod.BALLAST.get().defaultBlockState());
        level.setBlockAndUpdate(center.east().below(), Trainmod.BALLAST.get().defaultBlockState());
        level.setBlockAndUpdate(center.south(2).below(), Trainmod.BALLAST.get().defaultBlockState());
        var player = playerAt(test, center.west(2));
        var rotary = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.ROTARY_UNLOADER).get();
        var kit = new ItemStack(rotary);
        player.setItemInHand(InteractionHand.MAIN_HAND, kit);

        var pit = center.below(2);
        level.setBlockAndUpdate(pit, Blocks.CHEST.defaultBlockState());
        test.assertTrue(!player.gameMode.useItemOn(player, level, kit, InteractionHand.MAIN_HAND, hit(center)).consumesAction()
            && kit.getCount() == 1 && level.getBlockState(pit).is(Blocks.CHEST)
            && RailNetwork.railAt(level, center).cells().size() == 8,
            "A block entity in the footprint prevents the entire installation");
        level.setBlockAndUpdate(pit, Blocks.DIRT.defaultBlockState());
        test.assertTrue(player.gameMode.useItemOn(player, level, kit, InteractionHand.MAIN_HAND, hit(center)).consumesAction()
            && kit.isEmpty() && level.getBlockState(pit).is(rotary), "The rotary kit excavates ordinary ground below the clicked track");
        var end = RailNetwork.advance(level, RailwayGameTests.at(level, start), 7);
        test.assertTrue(end != null && start.south(7).equals(end.trackCell()),
            "The five station rails and the retained ends of the old kit form one continuous line");
        var approachCell = center.north(2);
        var approach = RailNetwork.railAt(level, approachCell);
        test.assertTrue(TrackEnds.connection(level, approachCell, new TrackEnds.Port(
            approach.end(true).subtract(0, TrackGeometry.RAIL_HEIGHT, 0), Vec3.directionFromRotation(0, 0)
        )) == TrackEnds.Connection.BALLAST_FREE, "The approach ballast ends at the edge of the cradle");
        var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(center).inflate(3));
        var single = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT).get();
        test.assertTrue(drops.stream().filter(item -> item.getItem().is(single)).mapToInt(item -> item.getItem().getCount()).sum() == 5,
            "Only the displaced part of the longer track drops as individual sections");
        test.assertTrue(drops.stream().filter(item -> item.getItem().is(Items.DIRT)).mapToInt(item -> item.getItem().getCount()).sum() == 5
            && drops.stream().filter(item -> item.getItem().is(Items.COBBLESTONE)).mapToInt(item -> item.getItem().getCount()).sum() == 2
            && drops.stream().filter(item -> item.getItem().is(Trainmod.BALLAST.asItem()))
                .mapToInt(item -> item.getItem().getCount()).sum() == 2
            && level.getBlockState(center.east().below()).isAir()
            && level.getBlockState(center.south(2).below()).is(Trainmod.BALLAST.get()),
            "The kit returns excavated ground and ballast from the pit and preserves the fixed approach roadbed");
        player.gameMode.destroyBlock(center.south(2));
        test.assertTrue(level.getBlockState(center).isAir() && RailNetwork.railAt(level, start) != null
            && RailNetwork.railAt(level, start.south(7)) != null, "Dismantling the station leaves the retained track in place");
        level.getServer().getPlayerList().remove(player);
        test.succeed();
    }

    static void fluids(GameTestHelper test) {
        var level = test.getLevel();
        var center = test.absolutePos(new BlockPos(10, 110, 10));
        var player = playerAt(test, center.west(2));
        var loader = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.FLUID_LOADER).get();
        var loaderPos = center.west();
        var target = center.south(4);
        var unloader = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.FLUID_UNLOADER).get();
        var unloaderPos = target.west();
        for (int step = -2; step <= 6; step++) RailwayGameTests.straight(level, center.south(step), 0);
        test.assertTrue(loader.place(level, player, center, Direction.SOUTH)
            && unloader.place(level, player, target, Direction.SOUTH), "Fluid stations install on two straight sections");
        test.assertTrue(level.getBlockState(loaderPos).is(loader) && level.getBlockState(unloaderPos).is(unloader)
            && level.getBlockState(loaderPos.above()).isAir() && level.getBlockState(unloaderPos.below()).isAir()
            && level.getBlockState(center).is(Trainmod.CARGO_STATION_RAIL.get())
            && level.getBlockState(target).is(Trainmod.CARGO_STATION_RAIL.get()),
            "Each tank is at rail height and installs its own straight track");
        var loaderMachine = (CargoStation.Machine) level.getBlockEntity(loaderPos);
        loaderMachine.whitelist = true;
        loaderMachine.setFilter(0, new ItemStack(Items.WATER_BUCKET));
        var water = FluidResource.of(Fluids.WATER);
        var lava = FluidResource.of(Fluids.LAVA);
        var input = level.getCapability(Capabilities.Fluid.BLOCK, loaderPos, Direction.WEST);
        var output = level.getCapability(Capabilities.Fluid.BLOCK, unloaderPos, Direction.WEST);
        for (var side : Direction.values()) {
            if (side == Direction.WEST) continue;
            test.assertTrue(level.getCapability(Capabilities.Fluid.BLOCK, loaderPos, side) == null
                && level.getCapability(Capabilities.Fluid.BLOCK, unloaderPos, side) == null,
                "Only the tank's back side exposes a fluid pipe port");
        }
        var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TANK_CAR, center);
        var tank = car.getCapability(Capabilities.Fluid.ENTITY, Direction.UP);
        try (var txn = Transaction.openRoot()) {
            test.assertTrue(input.insert(0, lava, 1000, txn) == 0 && input.insert(0, water, 3000, txn) == 3000
                && input.extract(0, water, 1000, txn) == 0 && output.insert(0, water, 1000, txn) == 0,
                "Fluid automation honors filter and port direction");
            txn.commit();
        }
        var menu = new CargoStationMenu(1, player.getInventory(), loaderMachine);
        test.assertTrue(menu.clickMenuButton(player, 1) && !loaderMachine.loading(), "The loader switches to export in its GUI");
        try (var txn = Transaction.openRoot()) {
            test.assertTrue(input.extract(0, water, 1000, txn) == 1000 && input.insert(0, water, 1000, txn) == 0,
                "The same back port immediately switches to extraction");
        }
        test.assertTrue(menu.clickMenuButton(player, 1) && loaderMachine.loading(), "The tank switches back to import");
        test.runAfterDelay(16, () -> {
            test.assertTrue(tank.getResource(0).equals(water) && tank.getAmountAsInt(0) == 3000,
                "A parked tank car fills from a filtered fluid loader");
            car.moveToRail(RailwayGameTests.at(level, target));
        });
        test.runAfterDelay(32, () -> {
            test.assertTrue(tank.getAmountAsInt(0) == 0 && output.getAmountAsInt(0) == 3000,
                "A fluid unloader drains the tank car into the output buffer");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.BUCKET));
            var hit = hit(unloaderPos);
            unloader.useItemOn(player.getMainHandItem(), level.getBlockState(unloaderPos), level, unloaderPos,
                player, InteractionHand.MAIN_HAND, hit);
            test.assertTrue(player.getMainHandItem().is(Items.WATER_BUCKET) && output.getAmountAsInt(0) == 2000,
                "Vanilla buckets can collect fluid from the unloader");
            player.setPos(Vec3.atBottomCenterOf(unloaderPos.west()));
            var unloaderMachine = (CargoStation.Machine) level.getBlockEntity(unloaderPos);
            var unloaderMenu = new CargoStationMenu(2, player.getInventory(), unloaderMachine);
            test.assertTrue(unloaderMenu.clickMenuButton(player, 1) && unloaderMachine.loading(),
                "An unloader can also be configured to import");
            player.gameMode.destroyBlock(unloaderPos);
            var kits = level.getEntitiesOfClass(ItemEntity.class, new AABB(unloaderPos).inflate(2), e -> e.getItem().is(unloader.asItem()));
            test.assertTrue(kits.size() == 1, "Breaking the controller returns exactly one unloader kit");
            var recovered = kits.getFirst().getItem();
            var contents = recovered.get(Trainmod.CARGO_STATION_CONTENTS.get());
            test.assertTrue(contents.amount() == 2000 && contents.fluid().equals(water) && contents.loading(),
                "The kit retains buffered fluid and the custom mode");
            kits.getFirst().discard();
            player.setItemInHand(InteractionHand.MAIN_HAND, recovered.copy());
            player.setYRot(0);
            test.assertTrue(unloader.asItem().useOn(useAt(player, target.below())).consumesAction(), "The recovered kit can be reinstalled on the roadbed");
            var relocated = (CargoStation.Machine) level.getBlockEntity(unloaderPos);
            test.assertTrue(relocated != null && relocated.fluid.getAmountAsInt(0) == 2000 && relocated.loading(),
                "The reinstalled unloader restores its fluid and selected direction");
            car.discard();
            level.getServer().getPlayerList().remove(player);
            test.succeed();
        });
    }

    static void sideCrates(GameTestHelper test) {
        var level = test.getLevel();
        var track = test.absolutePos(new BlockPos(10, 110, 10));
        var player = playerAt(test, track.west(3));
        var firstPos = track.west(2).north();
        var secondPos = track.west(2).south();
        var crate = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.SIDE_UNLOADER).get();
        for (int step = -3; step <= 3; step++) RailwayGameTests.straight(level, track.south(step), 0);
        var ordinaryTrack = level.getBlockState(track);
        var stoneEdge = Trainmod.STONE_PLATFORM_EDGE.get().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        var woodEdge = Trainmod.DARK_WOOD_PLATFORM_EDGE.get().defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST);
        level.setBlockAndUpdate(track.west().north(2), woodEdge);
        level.setBlockAndUpdate(track.west().north(), stoneEdge);
        level.setBlockAndUpdate(track.west(), woodEdge);
        level.setBlockAndUpdate(track.west().south(), stoneEdge);
        for (var pos : List.of(firstPos, secondPos)) {
            level.setBlockAndUpdate(pos.below(), Blocks.STONE.defaultBlockState());
            var kit = new ItemStack(crate);
            player.setItemInHand(InteractionHand.MAIN_HAND, kit);
            test.assertTrue(crate.asItem().useOn(useAt(player, pos.below())).consumesAction() && kit.isEmpty()
                && level.getBlockState(pos).is(crate) && level.getBlockState(track) == ordinaryTrack,
                "A side unloader places one crate and leaves the existing rail untouched");
        }
        var first = (CargoStation.Machine) level.getBlockEntity(firstPos);
        var second = (CargoStation.Machine) level.getBlockEntity(secondPos);
        var menu = new CargoStationMenu(2, player.getInventory(), second);
        test.assertTrue(menu.crate() && menu.clickMenuButton(player, 2) && second.requiresPower(),
            "The crate's GUI enables required redstone operation");
        test.assertTrue(menu.clickMenuButton(player, 1) && second.loading() && menu.clickMenuButton(player, 1) && !second.loading(),
            "One side crate switches between loading and unloading independently of redstone control");
        var sample = ItemResource.of(Items.COPPER_INGOT);
        for (var side : Direction.values()) {
            var port = level.getCapability(Capabilities.Item.BLOCK, secondPos, side);
            try (var txn = Transaction.openRoot()) {
                test.assertTrue(port.size() == 1 && port.insert(0, sample, 1, txn) == 1 && port.extract(0, sample, 1, txn) == 1,
                    "Every crate face can insert and extract from the one buffer slot");
            }
        }
        var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LONG_FLATCAR, track);
        car.cargo.setItem(0, new ItemStack(Items.SAND, 64));
        car.cargo.setItem(1, new ItemStack(Items.GRAVEL, 16));
        test.runAfterDelay(12, () -> {
            test.assertTrue(first.buffer.isEmpty() && second.buffer.isEmpty(), "A partially aligned platform edge cannot unload the car");
            var edge = track.west().north();
            var intact = level.getBlockState(edge);
            level.setBlockAndUpdate(edge, Blocks.AIR.defaultBlockState());
            test.assertTrue(first.placementStatus(level, first.freightSpot(level)).equals("menu.trainmod.cargo_status_platform"),
                "The placement status identifies a gap at the crate's own spotting point");
            level.setBlockAndUpdate(edge, intact);
            level.setBlockAndUpdate(track.west().south(2), stoneEdge);
        });
        test.runAfterDelay(24, () -> {
            test.assertTrue(first.buffer.countItem(Items.SAND) == 64 && second.buffer.isEmpty(),
                "The first crate unloads along the continuous edge, and the unpowered second crate waits");
            level.setBlockAndUpdate(secondPos.west(), Blocks.REDSTONE_BLOCK.defaultBlockState());
        });
        test.runAfterDelay(36, () -> {
            test.assertTrue(car.cargo.isEmpty() && second.buffer.countItem(Items.GRAVEL) == 16,
                "Multiple crates serve the same car when the complete platform edge is in range");
            player.gameMode.destroyBlock(secondPos);
            var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(secondPos).inflate(2), e -> e.getItem().is(crate.asItem()));
            test.assertTrue(level.getBlockState(firstPos).is(crate) && level.getBlockState(track) == ordinaryTrack
                && drops.size() == 1 && drops.getFirst().getItem().get(Trainmod.CARGO_STATION_CONTENTS.get()).requiresPower(),
                "Dismantling the crate leaves the platform and track in place and retains its redstone setting");
            car.discard();
            level.getServer().getPlayerList().remove(player);
            test.succeed();
        });
    }

    static void overheadWhileRolling(GameTestHelper test) {
        var level = test.getLevel();
        var center = test.absolutePos(new BlockPos(10, 110, 10));
        var player = playerAt(test, center.west(3));
        for (int step = -4; step <= 4; step++) RailwayGameTests.straight(level, center.south(step), 0);
        var loader = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.GONDOLA_LOADER).get();
        test.assertTrue(loader.place(level, player, center, Direction.SOUTH), "The loader installs across straight track");
        var machine = (CargoStation.Machine) level.getBlockEntity(center.above(3));
        machine.buffer.setItem(0, new ItemStack(Items.SAND, 64));
        var cars = new TrainVehicle[]{RailwayGameTests.vehicle(level, TrainVehicle.Kind.GONDOLA, center.north(2))};
        test.onEachTick(() -> {
            if (cars[0] != null) cars[0].push(0, 0, 0.12);
        });
        test.startSequence().thenWaitUntil(() -> {
            var gondola = cars[0];
            test.assertTrue(!gondola.stationaryForTransfer(level) && gondola.cargo.countItem(Items.SAND) > 0,
                "The overhead hopper transfers sand while a gondola is rolling under it");
        }).thenExecute(() -> {
            cars[0].discard();
            machine.buffer.setItem(0, new ItemStack(Items.SAND, 64));
            machine.buffer.setItem(1, new ItemStack(Items.GRAVEL, 8));
            machine.buffer.setItem(2, new ItemStack(Trainmod.BALLAST.asItem(), 8));
            cars[0] = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BALLAST_CAR, center.north(2));
        }).thenWaitUntil(() -> {
            var regulator = cars[0];
            test.assertTrue(!regulator.stationaryForTransfer(level) && regulator.cargo.countItem(Items.GRAVEL) == 8
                && regulator.cargo.countItem(Trainmod.BALLAST.asItem()) == 8 && regulator.cargo.countItem(Items.SAND) == 0,
                "The hopper puts gravel and railway ballast in a rolling regulator while leaving sand in the buffer");
        }).thenExecute(() -> {
            cars[0].discard();
            cars[0] = null;
            level.getServer().getPlayerList().remove(player);
        }).thenSucceed();
    }

    static void rotaryApproaches(GameTestHelper test) {
        var level = test.getLevel();
        var center = test.absolutePos(new BlockPos(10, 110, 10));
        var player = playerAt(test, center.west(2));
        var dump = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.ROTARY_UNLOADER).get();
        test.assertTrue(dump.place(level, player, center, Direction.SOUTH), "The rotary kit supplies its own approach rails");
        var root = center.below(2);
        var state = level.getBlockState(root);
        var machine = (CargoStation.Machine) level.getBlockEntity(root);
        var ticker = dump.getTicker(level, state, Trainmod.CARGO_STATION_ENTITY.get());
        for (int step = -2; step <= 2; step++) {
            var cell = center.south(step);
            var rail = level.getBlockState(cell);
            boolean cradle = Math.abs(step) <= 1;
            test.assertTrue(rail.is(Trainmod.CARGO_STATION_RAIL.get()) && CargoStation.Track.rotating(rail) == cradle
                && TrackBlock.ballasted(rail) != cradle && RailNetwork.railAt(level, cell) != null,
                "The fixed approaches have ballast and the middle three rails rotate");
            if (cradle) {
                test.assertTrue(TrackWork.ballast(level, player, cell.below(), 8, TrainVehicle.BallastMode.WIDE, List.of()) == 0
                    && level.getBlockState(cell.below()).isAir(), "The cradle carries the rail above the pit and rejects ballast");
            }
        }
        player.setPos(Vec3.atBottomCenterOf(center.north(2)));
        player.setOnGround(true);
        player.move(MoverType.SELF, new Vec3(0, -0.05, 1));
        player.move(MoverType.SELF, new Vec3(0, -0.05, 2));
        test.assertTrue(player.onGround() && Math.abs(player.getY() - center.getY() - CargoStation.CRADLE_DECK_HEIGHT) < 1e-5
            && Math.abs(player.getZ() - center.getZ() - 1.5) < 1e-5, "A player can walk from the approach across the upright deck");
        for (int direction : new int[]{1, -1}) {
            var gondola = RailwayGameTests.vehicle(level, TrainVehicle.Kind.GONDOLA, center.south(-2 * direction));
            gondola.cargo.setItem(0, new ItemStack(Items.GRAVEL, 16));
            var point = TrackGeometry.origin(center);
            for (int step = 0; step < 45 && Math.abs(gondola.getZ() - point.z) > 0.35; step++) {
                player.setPos(gondola.position().add(0, -0.25, -(gondola.kind.length / 2 + 0.06) * direction));
                player.setKnownMovement(new Vec3(0, 0, 0.12 * direction));
                gondola.tick();
            }
            test.assertTrue(Math.abs(gondola.getZ() - point.z) <= 0.35,
                "A player can walk-push a gondola from the end approach into the center of the dumper");
            test.assertTrue(!gondola.stationaryForTransfer(level), "The approaching gondola has not stopped yet");
            player.setPos(gondola.position().add(2, 0, 0));
            ticker.tick(level, root, state, machine);
            test.assertTrue(machine.rotarySignal() == CargoStation.RotarySignal.GREEN && !gondola.rotaryAt(root)
                && gondola.cargo.countItem(Items.GRAVEL) == 16, "The signal goes green on alignment before the moving gondola can dump");
            gondola.discard();
        }
        level.getServer().getPlayerList().remove(player);
        test.succeed();
    }

    static void rotary(GameTestHelper test) {
        var level = test.getLevel();
        var center = test.absolutePos(new BlockPos(10, 110, 10));
        var player = playerAt(test, center.west(2));
        for (int step = -5; step <= 5; step++) RailwayGameTests.straight(level, center.south(step), 0);
        var dump = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.ROTARY_UNLOADER).get();
        test.assertTrue(dump.place(level, player, center, Direction.SOUTH), "The rotary unloader installs beneath a straight track");
        var root = center.below(2);
        var machine = (CargoStation.Machine) level.getBlockEntity(root);
        machine.whitelist = true;
        machine.setFilter(0, new ItemStack(Items.GRAVEL));
        var menu = new CargoStationMenu(1, player.getInventory(), machine);
        int bufferSize = machine.buffer.getContainerSize();
        test.assertTrue(bufferSize == 36 && menu.getType() == Trainmod.ROTARY_UNLOADER_MENU.get()
            && menu.slots.get(CargoStation.SLOTS + bufferSize - 1).y == CargoStationMenu.BUFFER_ROW + 54,
            "The rotary menu has four real rows of nine buffer slots");
        for (int slot = 0; slot < bufferSize; slot++) machine.buffer.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
        machine.buffer.setItem(bufferSize - 1, new ItemStack(Items.GRAVEL, 60));
        var gondola = RailwayGameTests.vehicle(level, TrainVehicle.Kind.GONDOLA, center);
        var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.FLATCAR, center.south(3));
        var stop = gondola.cursor();
        car.moveToRail(RailNetwork.advance(level, stop, (gondola.kind.length + car.kind.length) / 2.0));
        gondola.cargo.setItem(0, new ItemStack(Items.SAND, 10));
        int gravel = (gondola.cargo.getContainerSize() - 1) * 64;
        for (int slot = 1; slot < gondola.cargo.getContainerSize(); slot++) gondola.cargo.setItem(slot, new ItemStack(Items.GRAVEL, 64));
        couple(player, gondola, car);
        test.assertTrue(gondola.coupledId(0) == car.getId(), "The stopped gondola starts coupled");
        test.runAfterDelay(12, () -> {
            test.assertTrue(!gondola.rotaryAt(root) && gondola.cargo.countItem(Items.GRAVEL) == gravel
                && machine.buffer.countItem(Items.GRAVEL) == 60 && machine.rotarySignal() == CargoStation.RotarySignal.ORANGE,
                "Room for only part of the load leaves both inventories intact and lights the orange signal");
            player.setPos(Vec3.atBottomCenterOf(center.north()).add(0, CargoStation.CRADLE_DECK_HEIGHT, -0.25));
            for (int slot = CargoStation.SLOTS; slot < bufferSize; slot++) machine.buffer.setItem(slot, ItemStack.EMPTY);
        });
        test.runAfterDelay(25, () -> {
            test.assertTrue(!gondola.rotaryAt(root) && !level.getBlockState(center).getCollisionShape(level, center).isEmpty()
                && machine.rotarySignal() == CargoStation.RotarySignal.GREEN,
                "An aligned car with room in the buffer lights green while the dump waits for the walkable deck to clear");
            player.setPos(gondola.position().add(2, 0, 0));
        });
        test.runAfterDelay(35, () -> {
            test.assertTrue(gondola.rotaryAt(root) && gondola.coupledId(0) == -1 && car.coupledId(1) == -1
                && level.getBlockState(center).getCollisionShape(level, center).isEmpty(),
                "The dump disengages both couplers and turns the deck out of the way");
        });
        test.runAfterDelay(115, () -> {
            test.assertTrue(!gondola.rotaryAt(root) && gondola.coupledId(0) == car.getId() && car.coupledId(1) == gondola.getId()
                && !level.getBlockState(center).getCollisionShape(level, center).isEmpty(),
                "The completed dump restores the walkable deck and recouples the consist");
            test.assertTrue(gondola.cargo.countItem(Items.SAND) == 10 && gondola.cargo.countItem(Items.GRAVEL) == 0
                && machine.buffer.countItem(Items.GRAVEL) == gravel, "Rotation transfers the full accepted gondola load");
            var saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            machine.saveAdditional(saved);
            var restored = new CargoStation.Machine(root, level.getBlockState(root));
            restored.loadAdditional(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved.buildResult()));
            test.assertTrue(restored.buffer.getItem(34).getCount() == 64 && restored.buffer.countItem(Items.GRAVEL) == gravel,
                "The added buffer rows survive a world save and load");
            gondola.discard();
            car.discard();
        });
        test.runAfterDelay(122, () -> {
            test.assertTrue(machine.rotarySignal() == CargoStation.RotarySignal.RED, "The signal goes red when no gondola is aligned");
            level.getServer().getPlayerList().remove(player);
            test.succeed();
        });
    }

    static void tankInventory(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(10, 110, 10));
        RailwayGameTests.straight(level, root, 0);
        var player = playerAt(test, root.east());
        var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TANK_CAR, root);
        Vec3 door = new Vec3(0.4, 0.75, 0);
        player.setShiftKeyDown(true);
        car.interact(player, InteractionHand.MAIN_HAND, door);
        player.setShiftKeyDown(false);
        test.assertTrue(player.containerMenu instanceof TankCarMenu, "A sneak interaction opens the tank car inventory");
        var menu = (TankCarMenu) player.containerMenu;
        menu.setCarried(new ItemStack(Items.WATER_BUCKET));
        menu.clicked(TankCarMenu.INTO_TANK, 0, net.minecraft.world.inventory.ContainerInput.PICKUP, player);
        test.assertTrue(menu.getCarried().isEmpty(), "A filled bucket fits the tank's input slot");
        test.runAfterDelay(8, () -> {
            test.assertTrue(car.tank.getAmountAsInt(0) == 1000 && menu.fluidAmount() == 1000
                && menu.getSlot(TankCarMenu.INTO_TANK).getItem().is(Items.BUCKET),
                "The input slot transfers fluid into the tank and leaves the empty bucket");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.WATER_BUCKET));
            car.interact(player, InteractionHand.MAIN_HAND, door);
            test.assertTrue(car.tank.getAmountAsInt(0) == 2000 && player.getMainHandItem().is(Items.BUCKET),
                "Direct bucket use remains available");
            menu.getSlot(TankCarMenu.INTO_TANK).setByPlayer(new ItemStack(Items.LAVA_BUCKET));
            menu.getSlot(TankCarMenu.INTO_CONTAINER).setByPlayer(new ItemStack(Items.BUCKET));
        });
        test.runAfterDelay(16, () -> {
            test.assertTrue(car.tank.getAmountAsInt(0) == 1000
                && menu.getSlot(TankCarMenu.INTO_CONTAINER).getItem().is(Items.WATER_BUCKET)
                && menu.getSlot(TankCarMenu.INTO_TANK).getItem().is(Items.LAVA_BUCKET),
                "The output slot fills a bucket and the input slot keeps an incompatible fluid");
            var saved = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
            car.addAdditionalSaveData(saved);
            var restored = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.TANK_CAR).get(), level, TrainVehicle.Kind.TANK_CAR);
            restored.readAdditionalSaveData(net.minecraft.world.level.storage.TagValueInput.create(
                net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), saved.buildResult()));
            test.assertTrue(restored.tank.getAmountAsInt(0) == 1000
                && restored.supplies.getItem(TankCarMenu.INTO_TANK).is(Items.LAVA_BUCKET)
                && restored.supplies.getItem(TankCarMenu.INTO_CONTAINER).is(Items.WATER_BUCKET),
                "The tank and both inventory slots survive a reload");
            player.closeContainer();
            car.discard();
            level.getServer().getPlayerList().remove(player);
            test.succeed();
        });
    }

    private static ServerPlayer playerAt(GameTestHelper test, BlockPos pos) {
        var player = test.makeMockServerPlayerInLevel();
        player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
        player.setPos(Vec3.atBottomCenterOf(pos));
        player.setYRot(0);
        return player;
    }

    private static UseOnContext useAt(ServerPlayer player, BlockPos pos) {
        return new UseOnContext(player, InteractionHand.MAIN_HAND, hit(pos));
    }

    private static BlockHitResult hit(BlockPos pos) {
        return new BlockHitResult(Vec3.atBottomCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false);
    }

    private static void couple(ServerPlayer player, TrainVehicle first, TrainVehicle second) {
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.COUPLER.get()));
        player.setPos(first.position().add(2, 0, 0));
        first.interact(player, InteractionHand.MAIN_HAND, first.couplerOffset(0, first.getYRot(), 0, 0));
        if (first.coupledId(0) != second.getId()) {
            player.setPos(second.position().add(2, 0, 0));
            second.interact(player, InteractionHand.MAIN_HAND, second.couplerOffset(1, second.getYRot(), 0, 0));
        }
        player.setPos(first.position().add(2, 0, 0));
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
    }
}
