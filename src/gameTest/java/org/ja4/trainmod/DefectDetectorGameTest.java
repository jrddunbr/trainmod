package org.ja4.trainmod;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class DefectDetectorGameTest {
    private DefectDetectorGameTest() {}

    static void run(GameTestHelper test) {
        var level = test.getLevel();
        var track = test.absolutePos(new BlockPos(12, 10, 12));
        for (int z = -10; z <= 10; z++) RailwayGameTests.straight(level, track.south(z), 0);
        var site = track.east(DefectDetector.CABINET_OFFSET);
        level.setBlockAndUpdate(site.below(), Blocks.STONE.defaultBlockState());
        var player = test.makeMockServerPlayerInLevel();
        player.setPos(Vec3.atCenterOf(site.east()));
        var kit = new ItemStack(Trainmod.DEFECT_DETECTOR_KIT.get());
        var equipment = org.ja4.trainmod.api.TracksideEquipment.DEFECT_DETECTOR;
        test.assertTrue(EquipmentTypes.DEFAULT.equals(kit.get(Trainmod.DEFECT_DETECTOR_TYPE.get())),
            "The standard detector kit includes its component");
        var type = net.minecraft.resources.Identifier.fromNamespaceAndPath("trainmod_test", "test_detector");
        kit.set(Trainmod.DEFECT_DETECTOR_TYPE.get(), type);
        player.setItemInHand(InteractionHand.MAIN_HAND, kit);
        var click = new UseOnContext(player, InteractionHand.MAIN_HAND, hit(track));
        var preview = Trainmod.DEFECT_DETECTOR_KIT.get().preview(click);
        test.assertTrue(preview != null && preview.site().equals(site) && level.getBlockState(site).isAir(),
            "The preview places the cabinet two blocks from the track on the near side");
        test.assertTrue(kit.useOn(click).consumesAction() && level.getBlockState(site).is(Trainmod.DEFECT_DETECTOR.get())
            && level.getBlockState(track.east()).isAir() && DefectDetector.trackPos(level.getBlockState(site), site).equals(track),
            "The detector mounts at the previewed site");
        var detector = (DefectDetector.Sensors) level.getBlockEntity(site);
        var block = Trainmod.DEFECT_DETECTOR.get();
        var state = detector.getBlockState();
        var pick = block.getCloneItemStack(level, site, state, false);
        var drops = block.getDrops(state, new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
            .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN, Vec3.atCenterOf(site))
            .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL, ItemStack.EMPTY)
            .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY, detector));
        test.assertTrue(equipment.type(level, site).orElseThrow().equals(type)
            && equipment.type(pick).orElseThrow().equals(type) && equipment.type(drops.getFirst()).orElseThrow().equals(type),
            "A custom detector retains its type on placement, pick, and drop");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, hit(site));
        test.assertTrue(player.containerMenu instanceof DefectDetectorMenu, "The cabinet opens its settings menu");
        var menu = (DefectDetectorMenu) player.containerMenu;
        int milepost = DefectDetectorMenu.parseMilepost("123456.125");
        test.assertTrue(menu.setMilepost(player, milepost) && menu.milepost() == milepost
            && DefectDetectorMenu.parseMilepost("West Yard") == -1, "Only numeric mileposts are accepted");
        var roster = RosterData.get(level.getServer());
        roster.saveRailroad("", "PRR", "Pennsylvania Railroad");
        var main = DetectorAnnouncement.TrackName.of(2, 7);
        test.assertTrue(menu.setRailroad(player, "PRR") && !menu.setRailroad(player, "ZZZZ")
            && detector.reportingMark.equals("PRR") && menu.setTrack(player, main) && menu.trackName().equals(main),
            "The detector remembers a roster reporting mark and a Main number");
        var reverse = new DetectorAnnouncement(site, detector.reportingMark, 15_200, main, 0, List.of(), true, DetectorAnnouncement.Ending.NONE);
        test.assertTrue(reverse.clips().equals(List.of("entrance_tone", "letters/p", "letters/r", "letters/r",
            "milepost", "1", "5", "point", "2", "main", "7", "train_too_slow")), "The rollback report spells out the configured railroad and track");
        var noTrack = DetectorAnnouncement.TrackName.NONE;
        var normal = new DetectorAnnouncement(site, detector.reportingMark, 15_200, noTrack, 40, List.of(), false, DetectorAnnouncement.Ending.END_OF_TRANSMISSION);
        test.assertTrue(normal.clips().equals(List.of("entrance_tone", "letters/p", "letters/r", "letters/r",
            "milepost", "1", "5", "point", "2", "no_defects", "total_axle", "count", "4", "0", "end_of_transmission")),
            "A normal report omits the track when unset and ends after the axle count");
        var ranges = DefectDetector.highLoadRanges(List.of(new DefectDetector.CarAxles(2, false),
            new DefectDetector.CarAxles(4, true), new DefectDetector.CarAxles(4, true),
            new DefectDetector.CarAxles(4, false), new DefectDetector.CarAxles(4, true)));
        test.assertTrue(ranges.equals(List.of(new DetectorAnnouncement.AxleRange(3, 10), new DetectorAnnouncement.AxleRange(15, 18))),
            "High-load ranges count from the head end and merge only adjacent overheight cars");
        var alarm = new DetectorAnnouncement(site, detector.reportingMark, 15_200, main, 10, ranges.subList(0, 1), false, DetectorAnnouncement.Ending.DETECTOR_OUT);
        test.assertTrue(alarm.clips().equals(List.of("alarm_tone",
            "letters/p", "letters/r", "letters/r", "milepost", "1", "5", "point", "2", "main", "7", "detector", "alarm",
            "letters/p", "letters/r", "letters/r", "milepost", "1", "5", "point", "2", "main", "7", "detector", "alarm",
            "high", "load", "from", "axle", "3", "to", "axle", "1", "0", "detector", "out")),
            "An alarm repeats the identification, speaks the affected axle range, and uses its selected ending");
        test.assertTrue(menu.ending() == DetectorAnnouncement.Ending.END_OF_TRANSMISSION
            && menu.clickMenuButton(player, DefectDetectorMenu.ENDING) && menu.ending() == DetectorAnnouncement.Ending.DETECTOR_OUT
            && menu.clickMenuButton(player, DefectDetectorMenu.ENDING) && menu.ending() == DetectorAnnouncement.Ending.NONE,
            "The cabinet cycles through all three endings");
        var saved = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        detector.saveAdditional(saved);
        var restored = new DefectDetector.Sensors(site, detector.getBlockState());
        restored.loadAdditional(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), saved.buildResult()));
        test.assertTrue(restored.ending == DetectorAnnouncement.Ending.NONE && restored.type().equals(type),
            "The chosen ending and detector type survive saving and loading");
        menu.clickMenuButton(player, DefectDetectorMenu.SOUND);
        menu.clickMenuButton(player, DefectDetectorMenu.DRAGGING);
        menu.clickMenuButton(player, DefectDetectorMenu.BEARINGS);
        test.assertTrue(detector.muted && !menu.enabled(DefectDetectorMenu.DRAGGING)
            && !menu.enabled(DefectDetectorMenu.BEARINGS), "The cabinet switches control sound and the model's capabilities");
        menu.clickMenuButton(player, DefectDetectorMenu.CLEARANCE);
        test.assertTrue(menu.heightSteps() == 4 && detector.height() == 2, "Clearance starts at two blocks");
        for (int steps = 5; steps <= 8; steps++) {
            test.assertTrue(menu.clickMenuButton(player, DefectDetectorMenu.RAISE) && menu.heightSteps() == steps
                && detector.height() == steps / 2.0, "Clearance adjusts in half-block steps");
        }
        test.assertTrue(!menu.clickMenuButton(player, DefectDetectorMenu.RAISE), "Four blocks is the maximum clearance");
        for (int step = 0; step < 4; step++) menu.clickMenuButton(player, DefectDetectorMenu.LOWER);

        var traffic = TrafficControl.get(level);
        var board = site.east(4);
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        var tower = traffic.place(board);
        if (!tower.manual()) traffic.changeMode(tower);
        var manual = traffic.tower(tower.id());
        var next = track.south(5).east();
        var farther = track.south(8).east();
        for (var signal : new BlockPos[]{next, farther}) {
            level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            var stop = RailwayGameTests.at(level, signal.west());
            test.assertTrue(traffic.pair(level, signal, manual, stop.rail().root(), stop.rail().route(),
                stop.forward(), stop.distance()), "The signal is paired along the line");
            traffic.setManualSignal(level, manual, traffic.device(signal), true);
            test.assertTrue(traffic.aspect(signal) == TrafficControl.Aspect.CLEAR, "The signal starts clear");
        }
        var well = RailwayGameTests.vehicle(level, TrainVehicle.Kind.WELL_CAR, track.north(5));
        var battery = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BATTERY_SHUNTER, track.north(2));
        test.assertTrue(well.loadContainer(0, new ItemStack(Trainmod.CONTAINER_40_ITEM.get()))
            && well.loadContainer(2, new ItemStack(Trainmod.CONTAINER_40_ITEM.get())), "The double stack exceeds two blocks");
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.COUPLER.get()));
        player.setPos(battery.position().add(1, 0, 0));
        battery.interact(player, InteractionHand.MAIN_HAND, battery.couplerOffset(1, battery.getYRot(), 0, 0));
        if (battery.coupledId(1) != well.getId()) {
            player.setPos(well.position().add(1, 0, 0));
            well.interact(player, InteractionHand.MAIN_HAND, well.couplerOffset(0, well.getYRot(), 0, 0));
        }
        test.assertTrue(battery.loadedTrain(level).contains(well), "The shunter and well car form one consist");
        player.setPos(Vec3.atCenterOf(site.east()));
        for (int step = 1; step <= 20; step++) {
            final int distance = step;
            test.runAfterDelay(step, () -> {
                battery.moveToRail(RailwayGameTests.at(level, track.south(Math.min(10, -2 + distance))));
                well.moveToRail(RailwayGameTests.at(level, track.south(Math.min(7, -5 + distance))));
            });
        }
        test.runAfterDelay(8, () -> {
            test.assertTrue(detector.alarmed() && traffic.aspect(next) == TrafficControl.Aspect.STOP
                && traffic.aspect(farther) == TrafficControl.Aspect.CLEAR, "The clearance alarm only holds the next signal");
            traffic.setManualSignal(level, manual, traffic.device(next), true);
            test.assertTrue(traffic.aspect(next) == TrafficControl.Aspect.STOP, "CTC cannot clear a detector-held signal");
            var panel = CtcWebPanel.build(level, traffic, traffic.snapshot(level, manual), false);
            test.assertTrue(panel.detectors().stream().anyMatch(status -> status.alarm() && status.name().equals("Milepost 123456.125")),
                "CTC lists the alarm by its numeric milepost while sound is muted");
        });
        test.runAfterDelay(20, () -> {
            var status = traffic.detectorStatuses().stream().filter(report -> report.pos().equals(site)).findFirst().orElseThrow();
            test.assertTrue(status.axles() == 6, "CTC reports the combined six modeled axles as one train");
            test.assertTrue(menu.clickMenuButton(player, DefectDetectorMenu.RESET) && !detector.alarmed(), "Reset releases the detector alarm");
            traffic.setManualSignal(level, manual, traffic.device(next), true);
            test.assertTrue(traffic.aspect(next) == TrafficControl.Aspect.CLEAR, "The signal can clear after resetting the alarm");
            level.removeBlock(site, false);
            test.assertTrue(traffic.detectorStatuses().stream().noneMatch(report -> report.pos().equals(site)),
                "Removing the detector also removes its CTC entry");
            test.succeed();
        });
    }

    private static BlockHitResult hit(BlockPos pos) {
        return new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
    }
}
