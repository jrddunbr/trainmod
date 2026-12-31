package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.event.PlayLevelSoundEvent;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.RegisterEvent;
import net.neoforged.neoforge.transfer.energy.ItemAccessEnergyHandler;

@EventBusSubscriber(modid = Trainmod.ID)
final class RailwayGameTests {
    static final Component TEST_BATTERY = Component.literal("GameTest FE Battery");
    private static final Identifier TEST_PLOT = Identifier.fromNamespaceAndPath(Trainmod.ID, "verification_plot");
    private record Case(String name, Consumer<GameTestHelper> function, int timeout) {
        Case(String name, Consumer<GameTestHelper> function) { this(name, function, 240); }
        Identifier id() { return Identifier.fromNamespaceAndPath(Trainmod.ID, name); }
    }

    private static final List<Case> TESTS = List.of(
        new Case("connections", RailwayGameTests::connections),
        new Case("railway_map_colors", RailwayGameTests::railwayMapColors),
        new Case("custom_railcar", CustomRailcarGameTest::run),
        new Case("railcar_operations_api", CustomRailcarGameTest::operations),
        new Case("refrigeration_car", RefrigerationCarGameTest::run, 1250),
        // The headless server can advance hundreds of game ticks while the HTTP client makes real socket round trips.
        new Case("ctc_web_dispatch", CtcWebServerGameTest::dispatch, 12000),
        new Case("ctc_unloaded_interlock", CtcWebServerGameTest::unloadedInterlock, 12000),
        new Case("ctc_unloaded_dispatch", CtcWebServerGameTest::unloadedDispatch, 2000),
        new Case("curve_banking", RailwayGameTests::curveBanking),
        new Case("buffer_stop", RailwayGameTests::bufferStop),
        new Case("wheel_end_of_track", RailwayGameTests::wheelEndOfTrack),
        new Case("track_items", RailwayGameTests::trackItems),
        new Case("turntable", TurntableGameTest::run),
        new Case("intermodal_yard", IntermodalGameTest::run),
        new Case("defect_detector", DefectDetectorGameTest::run),
        new Case("bore_curved_track_ghost", RailwayGameTests::boreCurvedTrackGhost),
        new Case("bore_lining_existing_curve", RailwayGameTests::boreLiningExistingCurve),
        new Case("flat_ground_grades", RailwayGameTests::flatGroundGrades),
        new Case("diagonal_grades", RailwayGameTests::diagonalGrades),
        new Case("data_pack_signal", RailwayGameTests::dataPackSignal),
        new Case("ballast_steps", RailwayGameTests::ballastSteps),
        new Case("culvert_sections", TerrainWorkGameTest::culvertSections),
        new Case("flagged_culvert", TerrainWorkGameTest::flaggedCulvert),
        new Case("ballast_stops_at_abutment", TerrainWorkGameTest::ballastStopsAtAbutment),
        new Case("rail_and_ballast_break_speed", RailwayGameTests::railAndBallastBreakSpeed),
        new Case("ballast_bag", RailwayGameTests::ballastBag),
        new Case("crossovers", RailwayGameTests::crossovers),
        new Case("wheel_audio", WheelAudioGameTest::runningSounds),
        new Case("switch_point_clearance", RailwayGameTests::switchPointClearance),
        new Case("diagonal_turnouts_and_rising_curves", RailwayGameTests::diagonalTurnoutsAndRisingCurves),
        new Case("scissor_stands", RailwayGameTests::scissorStands),
        new Case("medium_scissor_stands", test -> scissorStands(test, TrackGeometry.Kind.SCISSORS_MEDIUM)),
        new Case("long_scissor_stands", test -> scissorStands(test, TrackGeometry.Kind.SCISSORS_LONG)),
        new Case("visible_freight_and_doors", RailwayGameTests::visibleFreightAndDoors),
        new Case("cargo_station_items", CargoStationGameTest::items),
        new Case("cargo_station_side_crates", CargoStationGameTest::sideCrates),
        new Case("cargo_station_loading_dock", CargoStationGameTest::loadingDock),
        new Case("helix_blueprints", HelixBlueprintGameTest::buildsBothDirections),
        new Case("cargo_station_replace_track", CargoStationGameTest::replaceLongStraight),
        new Case("road_schedule_conductors", FreightScheduleGameTest::roadConductors),
        new Case("freight_schedule_missing_car", FreightScheduleGameTest::missingFreightCar),
        new Case("freight_schedule_rotation", FreightScheduleGameTest::providerRotation),
        new Case("freight_schedule_fluid_shuttle", FreightScheduleGameTest::fluidShuttle, 2200),
        new Case("freight_schedule_rotating_sites", FreightScheduleGameTest::rotatingSites, 2200),
        new Case("freight_schedule_rotary_wait", FreightScheduleGameTest::rotaryWait, 650),
        new Case("rs3_automatic_signal_and_occupancy", FreightScheduleGameTest::roadSignalAndOccupancy, 750),
        new Case("p5a_automatic_timetable", FreightScheduleGameTest::p5aTimetable, 1650),
        new Case("cargo_station_fluids", CargoStationGameTest::fluids),
        new Case("tank_car_inventory", CargoStationGameTest::tankInventory),
        new Case("cargo_station_rotary", CargoStationGameTest::rotary),
        new Case("cargo_station_rotary_approaches", CargoStationGameTest::rotaryApproaches),
        new Case("cargo_station_rolling_loader", CargoStationGameTest::overheadWhileRolling),
        new Case("festive_decorations_and_freight", RailwayGameTests::festiveDecorationsAndFreight),
        new Case("bulk_and_crated_freight", RailwayGameTests::bulkAndCratedFreight),
        new Case("placement_previews", RailwayGameTests::placementPreviews),
        new Case("freight_riders_and_brakes", RailwayGameTests::freightRidersAndBrakes),
        new Case("railway_crew_hostile_protection", RailwayCrewGameTest::hostileProtection),
        new Case("crew_car_security_patrol", RailwayCrewGameTest::securityCar),
        new Case("crew_car_sleeping_bunks", RailwayCrewGameTest::sleepingCar),
        new Case("bore_drives_and_lays_rail", RailwayGameTests::boreDrivesAndLaysRail),
        new Case("bore_recuts_installed_track", RailwayGameTests::boreRecutsInstalledTrack),
        new Case("bore_clears_falling_blocks", RailwayGameTests::boreClearsFallingBlocks),
        new Case("submerged_bore", TerrainWorkGameTest::submergedBore),
        new Case("bore_track_credit", TerrainWorkGameTest::boreTrackCredit),
        new Case("survival_steel_river_crossing", TerrainWorkGameTest::steelRiverCrossing),
        new Case("ballast_and_deep_bridge_footings", TerrainWorkGameTest::footings),
        new Case("construction_truss_bridge_island_spacing", TerrainWorkGameTest::trussBridgeIslandSpacing),
        new Case("construction_flyovers", TerrainWorkGameTest::flyovers),
        new Case("construction_flagged_bridge", TerrainWorkGameTest::flaggedBridge),
        new Case("construction_flag_in_cut", TerrainWorkGameTest::flagInCut),
        new Case("construction_stepped_embankment", TerrainWorkGameTest::steppedEmbankment),
        new Case("construction_uphill_embankment", TerrainWorkGameTest::uphillEmbankment),
        new Case("construction_uphill_portals", TerrainWorkGameTest::uphillPortals),
        new Case("construction_uphill_cut_below_canopy", TerrainWorkGameTest::uphillCutBelowCanopy),
        new Case("construction_diagonal_bridge", TerrainWorkGameTest::diagonalBridge),
        new Case("construction_diagonal_walls", TerrainWorkGameTest::diagonalWalls),
        new Case("construction_diagonal_portals", TerrainWorkGameTest::diagonalPortals),
        new Case("construction_ballast_crusher", TerrainWorkGameTest::ballastCrusher),
        new Case("nether_railway_work", TerrainWorkGameTest::netherRailwayWork),
        new Case("bore_lava_cup", TerrainWorkGameTest::lavaCup),
        new Case("bore_work_train", RailwayAdditionsGameTest::boreWorkTrain),
        new Case("treecutters_crew", RailwayAdditionsGameTest::treecuttersCrew),
        new Case("treecutters_swimming_and_overhead", RailwayAdditionsGameTest::treecuttersSwimmingAndOverhead),
        new Case("treecutters_ground_drops", RailwayAdditionsGameTest::treecuttersGroundDrops),
        new Case("treecutters_pickup_around_train", RailwayAdditionsGameTest::treecuttersPickupAroundTrain),
        new Case("treecutters_cooperate", RailwayAdditionsGameTest::treecuttersCooperate),
        new Case("treecutters_ballast_clearance", RailwayAdditionsGameTest::treecuttersBallastClearance),
        new Case("treecutters_bridge_clearance", RailwayAdditionsGameTest::treecuttersBridgeClearance, 300),
        new Case("treecutters_from_above", RailwayAdditionsGameTest::treecuttersFromAbove),
        new Case("creative_bore", RailwayGameTests::creativeBore),
        new Case("railroad_crossing", CrossingGameTest::railroadCrossing),
        new Case("railroad_crossing_angles", CrossingGameTest::angledCrossings),
        new Case("turnout_redstone", RailwayGameTests::turnoutRedstone),
        new Case("turnout_track_upgrade", RailwayGameTests::turnoutTrackUpgrade),
        new Case("fuel_and_legacy_stock", RailwayAdditionsGameTest::fuelAndLegacyStock),
        new Case("n6b_caboose_workstations", RailwayAdditionsGameTest::cabooseWorkstations, 300),
        new Case("railcar_identity", RailwayAdditionsGameTest::railcarIdentity),
        new Case("railroad_roster", RailwayAdditionsGameTest::railroadRoster),
        new Case("track_manufacturing", RailwayAdditionsGameTest::trackManufacturing),
        new Case("steam_tender_controls", RailwayAdditionsGameTest::steamTenderControls),
        new Case("model_60_cab_controls", RailwayAdditionsGameTest::model60CabControls),
        new Case("tender_reservoirs", RailwayAdditionsGameTest::tenderReservoirs),
        new Case("steam_supply_stations", SteamSupplyGameTest::serviceTender),
        new Case("railroad_chest_loot", SteamSupplyGameTest::chestTrinkets),
        new Case("coupling_length_limit", RailwayAdditionsGameTest::couplingLengthLimit),
        new Case("touching_tender", RailwayAdditionsGameTest::touchingTender),
        new Case("pushed_steam_tender", RailwayAdditionsGameTest::pushedSteamTender),
        new Case("powered_impact_and_crew", RailwayAdditionsGameTest::poweredImpactAndCrew),
        new Case("equal_locomotive_speeds", RailwayAdditionsGameTest::equalLocomotiveSpeeds),
        new Case("electric_reserve", RailwayAdditionsGameTest::electricReserve),
        new Case("catenary_routes", RailwayAdditionsGameTest::catenaryRoutes),
        new Case("catenary_maintenance_car", CatenaryPowerGameTest::maintenanceCar),
        new Case("catenary_maintenance_double_track", CatenaryPowerGameTest::maintenanceDoubleTrack),
        new Case("fuel_generator", CatenaryPowerGameTest::generator),
        new Case("transformer_bank", CatenaryPowerGameTest::bank),
        new Case("transmission_circuits", CatenaryPowerGameTest::transmission),
        new Case("transmission_distance", CatenaryPowerGameTest::transmissionDistance),
        new Case("overhead_feed_reach", CatenaryPowerGameTest::overheadReach),
        new Case("catenary_circuits", CatenaryPowerGameTest::circuits),
        new Case("shunter_draws", CatenaryPowerGameTest::shunterDraws),
        new Case("p5a_speed_control", CatenaryPowerGameTest::p5aSpeedControl, 400),
        new Case("rs3_speed_control", RailwayAdditionsGameTest::rs3SpeedControl),
        new Case("battery_shunter", CatenaryPowerGameTest::batteryShunter),
        new Case("compact_45_turnouts", CatenaryPowerGameTest::compactTurnouts),
        new Case("regulator_cargo", RailwayAdditionsGameTest::regulatorCargo),
        new Case("work_train_cargo_sorting", RailwayAdditionsGameTest::workTrainCargoSorting),
        new Case("work_train_single_item_loads", RailwayAdditionsGameTest::workTrainSingleItemLoads),
        new Case("work_train_ballast_sharing", RailwayAdditionsGameTest::workTrainBallastSharing),
        new Case("track_wear", RailwayAdditionsGameTest::trackWear),
        new Case("regulator_walls", RailwayAdditionsGameTest::regulatorWalls),
        new Case("regulator_rechecks_slopes", RailwayAdditionsGameTest::regulatorRechecksSlopes),
        new Case("regulator_grade", RailwayAdditionsGameTest::regulatorGrade),
        new Case("regulator_diagonal_and_curve", RailwayAdditionsGameTest::regulatorDiagonalAndCurve),
        new Case("bore_tickets", RailwayAdditionsGameTest::boreTickets),
        new Case("bridges_and_cabin", RailwayAdditionsGameTest::bridgesAndCabin),
        new Case("passenger_station", PassengerStationGameTest::run),
        new Case("track_location_sign", TrackLocationGameTest::yardTrack),
        new Case("trolley_service", TrafficGameTest::trolley, 880),
        new Case("trolley_timetable_copy", TrafficGameTest::timetableCopy),
        new Case("golden_ticket", TrafficGameTest::goldenTicket),
        new Case("trolley_bidirectional_platforms", TrafficGameTest::bidirectionalPlatforms, 1320),
        new Case("trolley_consist", TrafficGameTest::trolleyConsist),
        new Case("trolley_cab_handoff", TrafficGameTest::trolleyCabHandoff),
        new Case("trolley_turnout_resume", TrafficGameTest::trolleyTurnoutResume),
        new Case("trolley_alignment_recovery", TrafficGameTest::trolleyAlignmentRecovery),
        new Case("trolley_reverse_route", TrafficGameTest::trolleyReverseRoute),
        new Case("trolley_switchback", TrafficGameTest::trolleySwitchback, 400),
        new Case("trolley_stopped_train_clearance", TrafficGameTest::trolleyStoppedTrainClearance, 180),
        new Case("trolley_passing_track", TrafficGameTest::trolleyPassingTrack),
        new Case("trolley_head_on_meet", TrafficGameTest::headOnMeet, 800),
        new Case("trolley_unreachable_station", TrafficGameTest::unavailableStation, 400),
        new Case("trolley_replaced_station", TrafficGameTest::replacedTimetableStation, 350),
        new Case("trolley_recover_timetable", TrafficGameTest::recoverTimetable),
        new Case("bridge_engineering_car", RailwayAdditionsGameTest::bridgeEngineeringCar, 300),
        new Case("parallel_bridge_construction", RailwayAdditionsGameTest::parallelBridgeConstruction),
        new Case("ctc_towers", TrafficGameTest::towers),
        new Case("signal_controller", TrafficGameTest::signalController),
        new Case("ctc_signal_inside_turnout", TrafficGameTest::signalInsideTurnout, 420),
        new Case("ctc_early_dispatch", TrafficGameTest::earlyDispatch),
        new Case("ctc_trolley_approach_speed", TrafficGameTest::trolleyApproachSpeed, 300),
        new Case("ctc_cab_destination", TrafficGameTest::cabDestination, 160),
        new Case("ctc_bore_cab_destination", TrafficGameTest::boreCabDestination, 1400),
        new Case("ctc_manual_interlocked_coach", TrafficGameTest::manualInterlockedCoach),
        new Case("ctc_interlocking", TrafficGameTest::interlocking),
        new Case("ctc_signal_masts", TrafficGameTest::signalMasts),
        new Case("ctc_crossover_signals", TrafficGameTest::crossoverSignals),
        new Case("ctc_crossover_boundary", TrafficGameTest::crossoverBoundary),
        new Case("ctc_crossover_release", TrafficGameTest::crossoverRelease),
        new Case("ctc_shared_station_lead", TrafficGameTest::sharedStationLead),
        new Case("ctc_south_wye_signal_pairing", TrafficGameTest::southWyeSignalPairing),
        new Case("ctc_boundaries", TrafficGameTest::ctcBoundaries),
        new Case("ctc_tower_territories", TrafficGameTest::towerTerritories),
        new Case("ctc_yard_connectivity", TrafficGameTest::yardConnectivity),
        new Case("ctc_wye_alignment", TrafficGameTest::wyeAlignment),
        new Case("ctc_interlocking_names", TrafficGameTest::interlockingNames),
        new Case("ctc_equipment_names", TrafficGameTest::equipmentNames),
        new Case("ctc_track_protection", TrafficGameTest::trackProtection, 120),
        new Case("wide_steel_girder", RailwayAdditionsGameTest::wideGirder),
        new Case("coupled_movement", RailwayGameTests::coupledMovement),
        new Case("impact_coupling", RailwayGameTests::impactCoupling),
        new Case("road_locomotive_hand_coupling", RailwayGameTests::roadLocomotiveHandCoupling),
        new Case("curved_coupler_picking", RailwayGameTests::curvedCouplerPicking),
        new Case("coupling_notice", RailwayGameTests::couplingNotice),
        new Case("excavation", RailwayGameTests::excavation),
        new Case("worldedit", WorldEditGameTest::run));

    @SubscribeEvent
    static void seedTestGrid(ServerTickEvent.Post event) {
        if (!(event.getServer() instanceof GameTestServer server) || server.getTickCount() != 1) return;
        String seed = System.getProperty("trainmod.gameTestSeed", "random");
        if (seed.equals("random")) return;
        // GameTestServer chooses the grid immediately after the first base server tick.
        server.overworld().getRandom().setSeed(Long.parseLong(seed));
        LogUtils.getLogger().info("Trainmod GameTest grid seed: {}", seed);
    }

    @SubscribeEvent
    static void registerTestBattery(RegisterCapabilitiesEvent event) {
        event.registerItem(Capabilities.Energy.ITEM, (stack, access) -> TEST_BATTERY.equals(stack.get(DataComponents.CUSTOM_NAME))
            ? new ItemAccessEnergyHandler(access, DataComponents.REPAIR_COST, 1000, 13) : null, Items.AMETHYST_SHARD);
    }

    @SubscribeEvent
    static void registerFunctions(RegisterEvent event) {
        for (Case test : TESTS) {
            event.register(Registries.TEST_FUNCTION, test.id(), () -> test.function);
        }
    }

    @SubscribeEvent
    static void registerTests(RegisterGameTestsEvent event) {
        for (Case test : TESTS) {
            if (test.name.equals("worldedit") && !ModList.get().isLoaded("worldedit")) {
                continue;
            }
            var environment = event.registerEnvironment(test.id());
            var function = ResourceKey.create(Registries.TEST_FUNCTION, test.id());
            event.registerTest(test.id(), new FunctionGameTestInstance(function,
                new TestData<>(environment, TEST_PLOT, test.timeout, 1, true)));
        }
    }

    private static void railwayMapColors(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos pos = test.absolutePos(BlockPos.ZERO);
        for (var track : Trainmod.TRACK.values()) {
            for (var condition : TrackBlock.Condition.values()) {
                var state = track.get().defaultBlockState().setValue(TrackBlock.CONDITION, condition);
                test.assertTrue(state.getMapColor(level, pos) != MapColor.NONE, state + " should be visible on maps");
            }
        }
        for (var block : List.of(Trainmod.BALLAST, Trainmod.CARGO_STATION_RAIL, Trainmod.CROSSING_FLAT, Trainmod.CROSSING_RAMP,
            Trainmod.TURNTABLE, Trainmod.WOOD_TRESTLE, Trainmod.STEEL_GIRDER, Trainmod.WIDE_STEEL_GIRDER,
            Trainmod.UNDERDECK_TRUSS, Trainmod.STONE_ARCH)) {
            var state = block.get().defaultBlockState();
            test.assertTrue(state.getMapColor(level, pos) != MapColor.NONE, state + " should be visible on maps");
        }
        var platformColors = List.of(Trainmod.STATION_PLATFORM, Trainmod.DARK_WOOD_PLATFORM, Trainmod.STONE_PLATFORM)
            .stream().map(block -> block.get().defaultBlockState().getMapColor(level, pos)).toList();
        var terrainColors = List.of(MapColor.NONE, MapColor.GRASS, MapColor.DIRT, MapColor.STONE, MapColor.SAND);
        test.assertTrue(platformColors.stream().noneMatch(terrainColors::contains),
            "Station platforms should have map colors distinct from common terrain");
        for (var block : List.of(Trainmod.STATION_PLATFORM_EDGE, Trainmod.DARK_WOOD_PLATFORM_EDGE, Trainmod.STONE_PLATFORM_EDGE)) {
            test.assertTrue(block.get().defaultBlockState().getMapColor(level, pos) == MapColor.COLOR_ORANGE,
                "Station platform edges should retain their orange stripe on vanilla-color maps");
        }
        test.succeed();
    }

    private static void connections(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(0, 10, 0));
        straight(level, root.north(), 0);
        piece(level, root, TrackGeometry.Kind.CURVE_SMALL, 0, true);
        BlockPos exit = root.offset(3, 0, 5);
        piece(level, exit, TrackGeometry.Kind.DIAGONAL, 14, true);
        var start = at(level, root.north());
        double distance = RailNetwork.railAt(level, root).path().length + 0.75;
        var position = RailNetwork.advance(level, start, distance);
        test.assertTrue(position != null && position.rail().root().equals(exit),
            "The small turn should connect to the diagonal");
        var returned = RailNetwork.advance(level, position, -distance);
        test.assertTrue(returned != null && returned.point().distanceToSqr(start.point()) < 0.0001,
            "Backing up should return to the starting point");
        level.setBlockAndUpdate(root.south(2), Blocks.AIR.defaultBlockState());
        test.assertTrue(RailNetwork.railAt(level, root) == null, "A missing rail segment disconnects the piece");

        BlockPos grade = root.above(8);
        straight(level, grade.north(), 0);
        piece(level, grade, TrackGeometry.Kind.GRADE_8, 0, true);
        BlockPos high = grade.offset(0, 1, 9);
        straight(level, high, 0);
        var highPosition = RailNetwork.advance(level, at(level, grade.north()), 10.2);
        test.assertTrue(highPosition != null && highPosition.rail().root().equals(high),
            "The gentle grade joins level track one block higher");
        test.succeed();
    }

    private static void curveBanking(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(0, 92, 0));
        var large = TrackGeometry.Kind.CURVE_LARGE;
        var small = TrackGeometry.Kind.CURVE_SMALL;
        var path = large.shape(0, true).routes().getFirst();
        int ends = CurveBanking.START | CurveBanking.END;
        piece(level, root.north(5), TrackGeometry.Kind.TURNOUT_45, 0, true);
        piece(level, root, large, 0, true);
        BlockPos diagonal = root.offset(6, 0, 13);
        piece(level, diagonal, TrackGeometry.Kind.DIAGONAL, 14, true);
        test.assertTrue(CurveBanking.connections(level, root, large, path, ends) == 0,
            "A switch and a standalone diagonal leave both curve ends level");
        test.assertTrue(CurveBanking.slope(large, path, 0, 0) == 0 && CurveBanking.slope(large, path, path.length, 0) == 0,
            "Incompatible joints have zero cant exactly at the rail ends");

        BlockPos next = root.offset(10, 0, 15);
        piece(level, next, small, 4, false);
        var adjacent = small.shape(4, false).routes().getFirst();
        int firstEnd = CurveBanking.connections(level, root, large, path, ends);
        int secondEnd = CurveBanking.connections(level, next, small, adjacent, ends);
        test.assertTrue(firstEnd == CurveBanking.variant(0, 1) && secondEnd == CurveBanking.variant(0, 1),
            "Different curve sizes carry the bank through a compatible end-to-end joint");
        double first = CurveBanking.slope(large, path, path.length, firstEnd);
        double second = CurveBanking.slope(small, adjacent, adjacent.length, secondEnd);
        test.assertTrue(Math.abs(first + second) < 1e-9 && Math.abs(first) > 0.02,
            "The two ends have identical elevation when viewed in a common direction");

        BlockPos reverseRoot = root.above(6);
        piece(level, reverseRoot, large, 0, true);
        BlockPos opposing = reverseRoot.offset(8, 0, 17);
        piece(level, opposing, small, 8, true);
        test.assertTrue(RailNetwork.next(level, RailNetwork.railAt(level, reverseRoot), true) != null,
            "The opposing curves form a traversable S bend");
        test.assertTrue(CurveBanking.connections(level, reverseRoot, large, path, ends) == 0,
            "An S bend levels out where the outside rail changes sides");
        test.succeed();
    }

    private static void bufferStop(GameTestHelper test) {
        var level = test.getLevel();
        ServerPlayer player = test.makeMockServerPlayerInLevel();
        try {
            BlockPos root = test.absolutePos(new BlockPos(0, 78, 0));
            for (int i = 0; i <= 4; i++) {
                straight(level, root.south(i), 0);
            }
            BlockPos end = root.south(4);
            BlockPos offRail = end.south();
            level.setBlockAndUpdate(offRail.below(), Blocks.STONE.defaultBlockState());
            player.setPos(TrackGeometry.origin(root).add(1, 1, 0));
            player.setYRot(0);
            player.setYHeadRot(0);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.BUFFER_ITEM.get()));
            var stopItem = Trainmod.BUFFER_ITEM.get();
            test.assertTrue(stopItem.useOn(useAt(player, offRail.below(), 0.5, 1, 0.5))
                == net.minecraft.world.InteractionResult.FAIL, "A buffer cannot be placed off rail");
            stopItem.useOn(useAt(player, end, 0.5, TrackGeometry.RAIL_HEIGHT, 0.7));
            var stops = level.getEntitiesOfClass(BufferStop.Mounted.class, new net.minecraft.world.phys.AABB(end));
            test.assertTrue(stops.size() == 1 && Math.abs(stops.getFirst().getZ() - end.getZ() - 0.7) < 0.01
                && RailNetwork.railAt(level, end) != null, "A buffer mounts at the click and preserves the track");
            test.assertTrue(Math.abs(stops.getFirst().getYRot()) == 180, "The beam faces the approaching player");
            var stop = stops.getFirst();
            test.assertTrue(Math.abs(stop.getBoundingBox().maxY - stop.getY() - 6.0 / 16) < 0.001,
                "The mounted buffer hitbox ends at the top of the coupler");

            var engine = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.LOCOMOTIVE).get(), level,
                TrainVehicle.Kind.LOCOMOTIVE);
            var clear = at(level, end.north(3));
            var impact = at(level, end);
            test.assertTrue(engine.canMoveTo(level, clear, java.util.Set.of()), "The buffer leaves room for a train to back away");
            test.assertTrue(!engine.canMoveTo(level, impact, java.util.Set.of()), "The beam stops the approaching train");
            for (var kind : List.of(TrainVehicle.Kind.FLATCAR, TrainVehicle.Kind.GONDOLA, TrainVehicle.Kind.BOXCAR)) {
                var car = new TrainVehicle(Trainmod.VEHICLES.get(kind).get(), level, kind);
                test.assertTrue(!car.canMoveTo(level, impact, java.util.Set.of()),
                    "The buffer beam also catches the " + kind.id());
            }
            BlockPos clearance = end.north(3);
            for (BlockPos ceiling : BlockPos.betweenClosed(clearance.offset(-1, 1, -1), clearance.offset(1, 1, 1))) {
                level.setBlockAndUpdate(ceiling, Blocks.STONE.defaultBlockState());
            }
            for (var kind : List.of(TrainVehicle.Kind.FLATCAR, TrainVehicle.Kind.GONDOLA, TrainVehicle.Kind.BOXCAR)) {
                var car = new TrainVehicle(Trainmod.VEHICLES.get(kind).get(), level, kind);
                boolean fits = kind == TrainVehicle.Kind.FLATCAR;
                test.assertTrue(car.canMoveTo(level, clear, java.util.Set.of()) == fits,
                    "One-block clearance matches the restored height of the " + kind.id());
            }
            test.assertTrue(!engine.canMoveTo(level, clear, java.util.Set.of()),
                "The same low clearance still stops the locomotive");

            var bore = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.TUNNEL_BORE).get(), level,
                TrainVehicle.Kind.TUNNEL_BORE);
            test.assertTrue("buffer_reached".equals(TrackWork.extendIfNeeded(level, player, bore, impact, 0, List.of()).key()),
                "The tunnel bore stops before cutting through the buffer");

            BlockPos diagonal = root.above(7);
            piece(level, diagonal, TrackGeometry.Kind.DIAGONAL, 14, true);
            player.setPos(TrackGeometry.origin(diagonal).add(1, 1, -1));
            player.setYRot(-45);
            player.setYHeadRot(-45);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.BUFFER_ITEM.get()));
            Trainmod.BUFFER_ITEM.get().useOn(useAt(player, diagonal, 0.86, TrackGeometry.RAIL_HEIGHT, 0.86));
            var diagonalStops = level.getEntitiesOfClass(BufferStop.Mounted.class, new net.minecraft.world.phys.AABB(diagonal));
            test.assertTrue(diagonalStops.size() == 1 && Math.abs(diagonalStops.getFirst().getYRot() - 135) < 0.01,
                "A buffer can be mounted along a diagonal rail");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static void trackItems(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        for (var entry : Trainmod.TRACK_ITEMS.entrySet()) {
            var kind = entry.getKey();
            var stack = new ItemStack(entry.getValue().get());
            int max = stack.getMaxStackSize();
            int largest = 0;
            for (int rotation : kind.rotations()) {
                for (boolean left : new boolean[]{true, false}) {
                    for (boolean diagonalLow : kind.gradedCurve() ? new boolean[]{false, true} : new boolean[]{false}) {
                        int blocks = kind.shape(rotation, left, true, diagonalLow).cells().size();
                        largest = Math.max(largest, blocks);
                        test.assertTrue(max == 1 || max * blocks <= 64,
                            kind + " kits that exceed 64 rail blocks must stack singly");
                    }
                }
            }
            test.assertTrue((max + 1) * largest > 64, kind + " stack size accounts for its largest footprint");
        }
        try {
            BlockPos first = test.absolutePos(new BlockPos(0, 12, 0));
            var kind = TrackGeometry.Kind.CURVE_SMALL;
            for (boolean left : new boolean[]{true, false}) {
                BlockPos root = first.above(left ? 0 : 9);
                for (int x = -4; x <= 4; x++) {
                    for (int z = -1; z <= 6; z++) {
                        level.setBlockAndUpdate(root.offset(x, -1, z), Blocks.STONE.defaultBlockState());
                    }
                }
                var straight = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT).get();
                BlockPos approach = root.north();
                player.setPos(TrackGeometry.origin(approach).add(0, 1, -1));
                player.setYRot(0);
                player.setYHeadRot(0);
                var stack = new ItemStack(straight, 2);
                player.setItemInHand(InteractionHand.MAIN_HAND, stack);
                straight.useOn(useAt(player, approach.below(), 0.5, 1, 0.5));
                test.assertTrue(RailNetwork.railAt(level, approach) != null, "One click places a straight kit");

                var curve = Trainmod.TRACK_ITEMS.get(kind).get();
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(curve, 2));
                curve.useOn(useAt(player, approach, left ? 0.75 : 0.25, TrackGeometry.RAIL_HEIGHT, 0.86));
                var rail = RailNetwork.railAt(level, root);
                test.assertTrue(rail != null && (rail.end(true).x > root.getX() + 0.5) == left,
                    "One curve item snaps to the rail end with the aimed handedness");
                test.assertTrue(rail.cells().size() > 1, "One click places the entire curved kit");
                test.assertTrue(RailNetwork.next(level, RailNetwork.railAt(level, approach), true).rail().root().equals(root),
                    "The placed curve connects to the approach rail");
            }
            for (boolean left : new boolean[]{true, false}) {
                BlockPos corner = first.above(left ? 15 : 20);
                for (BlockPos cell : BlockPos.betweenClosed(corner.offset(-7, -1, -1), corner.offset(7, -1, 8))) {
                    level.setBlockAndUpdate(cell, Blocks.STONE.defaultBlockState());
                }
                piece(level, corner, TrackGeometry.Kind.DIAGONAL, 14, true);
                player.setPos(TrackGeometry.origin(corner).add(-0.7, 1, -0.7));
                player.setYRot(-45);
                var curve = Trainmod.TRACK_ITEMS.get(kind).get();
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(curve));
                curve.useOn(useAt(player, corner, left ? 0.99 : 0.78, TrackGeometry.RAIL_HEIGHT, left ? 0.78 : 0.99));
                var connected = RailNetwork.next(level, RailNetwork.railAt(level, corner), true);
                test.assertTrue(connected != null, "A curve snaps to the far end of a diagonal when facing along it");
                boolean otherEnd = connected.forward() > 0;
                Vec3 exit = connected.rail().path().tangent(otherEnd ? connected.rail().path().length : 0)
                    .scale(connected.forward());
                test.assertTrue((exit.dot(new Vec3(1, 0, -1)) > 0) == left, "Both hands connect from a diagonal");
            }
            BlockPos perpendicular = first.above(26);
            for (int z = 0; z < 6; z++) level.setBlockAndUpdate(perpendicular.south(z).below(), Blocks.STONE.defaultBlockState());
            player.setYRot(-90);
            var six = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT_6).get();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(six));
            test.assertTrue(six.useOn(useAt(player, perpendicular.below(), 0.5, 1, 0.5))
                == net.minecraft.world.InteractionResult.FAIL, "A supported perpendicular track is not suggested");

            BlockPos bridge = first.above(33);
            straight(level, bridge.north(), 0);
            level.setBlockAndUpdate(bridge, Blocks.AIR.defaultBlockState());
            var approachShape = TrackGeometry.Kind.STRAIGHT.shape(0, true);
            var port = TrackEnds.at(approachShape, BlockPos.ZERO, bridge.north()).stream()
                .filter(end -> end.landing().equals(bridge)).findFirst().orElseThrow();
            test.assertTrue(TrackEnds.connection(level, bridge.north(), port) == TrackEnds.Connection.OPEN,
                "An exposed port can display rail end faces");
            level.setBlockAndUpdate(bridge.below(2), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(bridge.below(), Blocks.GRAVEL.defaultBlockState());
            player.setPos(TrackGeometry.origin(bridge.north()).add(0, 1, -1));
            player.setYRot(0);
            var bridgeRail = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.BRIDGE_STRAIGHT).get();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(bridgeRail));
            bridgeRail.useOn(useAt(player, bridge.north(), 0.5, TrackGeometry.RAIL_HEIGHT, 0.86));
            test.assertTrue(level.getBlockState(bridge).is(Trainmod.TRACK.get(TrackGeometry.Kind.BRIDGE_STRAIGHT).get()),
                "Bridge rail can snap to regular track at the same rail height");
            var next = RailNetwork.next(level, RailNetwork.railAt(level, bridge.north()), true);
            test.assertTrue(next != null && next.rail().root().equals(bridge),
                "A train can follow the connection to the bridge rail");
            test.assertTrue(TrackEnds.connection(level, bridge.north(), port) == TrackEnds.Connection.BRIDGE,
                "A bridge connection keeps the rail open at the joint and tapers the ballast onto the deck");
            test.assertTrue(TrackWork.ballast(level, player, bridge.below(), 8, TrainVehicle.BallastMode.NARROW, List.of()) == 0,
                "The ballast car leaves bridge track unballasted");

            var bridgeKind = TrackGeometry.Kind.BRIDGE_STRAIGHT;
            var bridgePath = bridgeKind.shape(0, true).routes().getFirst();
            test.assertTrue(TrackEnds.bridgeConnections(level, bridge, bridgePath) == 0,
                "Regular track does not continue the bridge guard rails");
            piece(level, bridge.south(), bridgeKind, 0, true);
            piece(level, bridge.south(2), TrackGeometry.Kind.UNBALLASTED_STRAIGHT, 0, true);
            test.assertTrue(TrackEnds.bridgeConnections(level, bridge, bridgePath) == TrackEnds.END
                && TrackEnds.bridgeConnections(level, bridge.south(), bridgePath) == TrackEnds.START,
                "Guard rails open toward the neighboring bridge and taper toward bare or finished track");

            BlockPos diagonal = bridge.above(6);
            BlockPos corner = diagonal.south().east();
            piece(level, diagonal, bridgeKind, 14, true);
            piece(level, corner, bridgeKind, 14, true);
            var diagonalPath = bridgeKind.shape(14, true).routes().getFirst();
            test.assertTrue(TrackEnds.bridgeConnections(level, diagonal, diagonalPath) == TrackEnds.END
                && TrackEnds.bridgeConnections(level, corner, diagonalPath) == TrackEnds.START,
                "Diagonal bridge guard rails meet through the shared corner");
            level.removeBlock(corner, false);
            test.assertTrue(TrackEnds.bridgeConnections(level, diagonal, diagonalPath) == 0,
                "Removing a diagonal neighbor closes both ends of the remaining guard rails");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static void boreCurvedTrackGhost(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(6, 65, 6));
        var kind = TrackGeometry.Kind.CURVE_MEDIUM;
        var curve = Trainmod.TRACK_ITEMS.get(kind).get();
        for (var ground : BlockPos.betweenClosed(root.offset(-4, -1, -10), root.offset(9, -1, 15))) {
            level.setBlockAndUpdate(ground, Blocks.STONE.defaultBlockState());
        }
        for (int row = 1; row <= 9; row++) straight(level, root.north(row), 0);
        for (var solid : BlockPos.betweenClosed(root.offset(-2, 0, 0), root.offset(5, 3, 9))) {
            level.setBlock(solid, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        var driver = test.makeMockServerPlayerInLevel();
        var bore = vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, root.north(3));
        var regulator = vehicle(level, TrainVehicle.Kind.BALLAST_CAR, root.north(6));
        try {
            GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
            driver.setYRot(0);
            driver.setPos(TrackGeometry.origin(root.north()).add(0, 1, -1));
            driver.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(curve));
            var click = useAt(driver, root.north(), 0.75, TrackGeometry.RAIL_HEIGHT, 0.86);
            test.assertTrue(!curve.useOn(click).consumesAction(), "An ordinary placement still requires clearing the curve");
            driver.setShiftKeyDown(true);
            test.assertTrue(curve.useOn(click).consumesAction(), "Sneak-use saves through solid blocks");
            var approach = RailNetwork.railAt(level, root.north());
            var plan = CurvedTrackPlans.connected(level, approach, true);
            test.assertTrue(plan != null && plan.root().equals(root) && level.getBlockState(root).is(Blocks.STONE)
                && driver.getMainHandItem().getCount() == 1, "A ghost connects at the approach without placing blocks or spending the kit");
            driver.setShiftKeyDown(false);
            var eye = Vec3.atLowerCornerOf(root).add(.5, .3, -1.1);
            driver.setPos(eye.subtract(0, driver.getEyeHeight(), 0));
            driver.setXRot(0);
            driver.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            test.assertTrue(CurvedTrackPlans.removeAimed(driver, root) && !CurvedTrackPlans.reserved(level, root)
                && level.getBlockState(root).is(Blocks.STONE), "The aimed ghost can be removed with empty hands while leaving the terrain alone");
            driver.setShiftKeyDown(true);
            driver.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(curve));
            test.assertTrue(curve.useOn(click).consumesAction(), "The approach can be planned again");
            driver.setShiftKeyDown(false);
            var issue = TrackWork.extendIfNeeded(level, driver, bore, at(level, root.north(2)), 0.1, List.of());
            test.assertTrue(issue != null && issue.key().equals("bore_need_rail") && CurvedTrackPlans.reserved(level, root),
                "The unsupplied bore leaves the ghost and terrain intact");
            bore.supplies.setItem(TrainVehicle.RAIL_SUPPLY, new ItemStack(Trainmod.RAIL.get(), 64));
            bore.supplies.setItem(TrainVehicle.TIE_SUPPLY, new ItemStack(Trainmod.TIE_BUNDLE.get(), 64));
            bore.supplies.setItem(TrainVehicle.STONE_SUPPLY, new ItemStack(Items.COBBLESTONE, 64));
            regulator.cargo.setItem(0, new ItemStack(Items.GRAVEL, 64));
            regulator.toggleBallastWork(driver);
            regulator.moveToRail(RailNetwork.advance(level, bore.cursor(), -(bore.kind.length + regulator.kind.length) / 2.0));
            RailwayAdditionsGameTest.couple(driver, bore, -1, regulator, 1);
            test.assertTrue(bore.coupledId(1) == regulator.getId(), "The regulator protects the bare rail as the work train advances");
            driver.setPos(bore.position().add(0, 1, 0));
            bore.supplies.setItem(TrainVehicle.BORE_FUEL_SLOT, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
            test.assertTrue(driver.startRiding(bore), "The driver boards the bore for the planned curve");
            for (int tick = 0; tick < 160 && bore.getX() < root.getX() + 4.15; tick++) {
                bore.receiveControls(driver, (byte) (TrainControls.FORWARD | TrainControls.WORK));
                bore.tick();
            }
            var rail = RailNetwork.railAt(level, root);
            test.assertTrue(rail != null && RailNetwork.next(level, approach, true) != null
                && !CurvedTrackPlans.reserved(level, root), "The bore built the connected curve and cleared its ghost");
            test.assertTrue(bore.getX() >= root.getX() + 4.15 && bore.cargo.countItem(Items.COBBLESTONE) > 50
                && TrackBlock.ballasted(level.getBlockState(root)),
                "The bore follows the curve onto its exit, and the regulator finishes bare ties. Position " + bore.position()
                    + ", messages " + overlayMessages(driver));
        } finally {
            driver.stopRiding();
            bore.discard();
            regulator.discard();
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    private static void boreLiningExistingCurve(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(5, 65, 5));
        var kind = TrackGeometry.Kind.CURVE_SMALL;
        piece(level, root, kind, 0, true);
        straight(level, root.north(), 0);
        straight(level, root.north(2), 0);
        for (int height = 1; height <= 4; height++) {
            level.setBlock(root.above(height), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
        }
        var driver = test.makeMockServerPlayerInLevel();
        var bore = vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, root.north(2));
        try {
            GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
            driver.setPos(bore.position());
            var issue = TrackWork.extendIfNeeded(level, driver, bore, bore.cursor(), 0.1, List.of());
            test.assertTrue(issue == null && level.getBlockState(root.above()).isAir()
                && (level.getBlockState(root.above(4)).is(Blocks.GLASS) || level.getBlockState(root.above(4)).is(Blocks.STONE_BRICKS)),
                "The bore encloses a submerged curve that was laid before its arrival: " + issue);
            test.assertTrue(RailNetwork.railAt(level, root) != null && TrackBlock.ballasted(level.getBlockState(root)),
                "Lining a submerged curve preserves the complete track and its ballast");
        } finally {
            bore.discard();
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    private static net.minecraft.world.item.context.UseOnContext useAt(ServerPlayer player, BlockPos block,
                                                                        double x, double y, double z) {
        var point = new Vec3(block.getX() + x, block.getY() + y, block.getZ() + z);
        return new net.minecraft.world.item.context.UseOnContext(player, InteractionHand.MAIN_HAND,
            new net.minecraft.world.phys.BlockHitResult(point, Direction.UP, block, false));
    }

    private static void turnoutTrackUpgrade(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        try {
            player.setGameMode(GameType.SURVIVAL);
            var root = test.absolutePos(new BlockPos(10, 10, 4));
            player.setPos(TrackGeometry.origin(root).add(1, 1, -1));
            var kind = TrackGeometry.Kind.TURNOUT_45;
            var kit = Trainmod.TRACK_ITEMS.get(kind).get();
            var stack = new ItemStack(kit);
            player.setItemInHand(InteractionHand.MAIN_HAND, stack);
            player.setYRot(0);
            piece(level, root.north(2), TrackGeometry.Kind.STRAIGHT_6, 0, true);
            straight(level, root.south(4), 0);
            var bare = root.south(2);
            level.setBlockAndUpdate(bare, level.getBlockState(bare).setValue(TrackBlock.CONDITION, TrackBlock.Condition.UNBALLASTED));
            for (var offset : kind.shape(0, true).cells()) level.setBlockAndUpdate(root.offset(offset).below(), Blocks.STONE.defaultBlockState());
            var ctc = TrafficControl.get(level);
            var board = root.west(4);
            level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
            var signal = root.south(2).west();
            level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
            var binding = TrafficSignal.bindings(level, signal).getFirst();
            test.assertTrue(ctc.pair(level, signal, ctc.towerAt(board), binding.rail(), binding.route(),
                binding.direction(), binding.distance()), "Pair a signal to the original straight");
            var original = ctc.device(signal);
            var signalPoint = RailRouting.physical(level, original.key()).point(original.distance());
            var branch = root.east(2).south(4);
            straight(level, branch, 0);
            var click = useAt(player, root, 0.8, TrackGeometry.RAIL_HEIGHT, 0.5);
            test.assertTrue(!kit.useOn(click).consumesAction() && stack.getCount() == 1,
                "An unrelated rail in the diverging path blocks the upgrade");
            level.removeBlock(branch, false);
            var parked = vehicle(level, TrainVehicle.Kind.TROLLEY, root.south());
            test.assertTrue(!kit.useOn(click).consumesAction() && stack.getCount() == 1,
                "Occupied track cannot be replaced");
            parked.discard();
            var preview = kit.preview(level, click, player);
            test.assertTrue(preview != null && preview.upgrade() != null && preview.supported() && preview.root().equals(root),
                "The matching installed track has a supported upgrade at the original placement");
            test.assertTrue(clickTrack(player, root, 0.8).consumesAction() && stack.isEmpty(),
                "A right-click with a turnout kit upgrades a matching run of track");
            test.assertTrue(level.getBlockState(root).is(Trainmod.TRACK.get(kind)) && TrackBlock.ballasted(level.getBlockState(root))
                && TrackBlock.unballasted(level.getBlockState(bare)) && TrackBlock.unballasted(level.getBlockState(branch)),
                "The original ballast conditions carry over and a new diverging segment is unballasted");
            var approach = at(level, root.north());
            test.assertTrue(approach != null && RailNetwork.next(level, approach.rail(), true).rail().root().equals(root),
                "The rest of the old straight stays connected after the upgrade");
            var relocated = ctc.device(signal);
            test.assertTrue(relocated.id().equals(original.id()) && relocated.rail().equals(root)
                && RailRouting.physical(level, relocated.key()).point(relocated.distance()).distanceToSqr(signalPoint) < 1e-8,
                "The signal keeps its identity and physical boundary after the upgrade");

            var crossover = test.absolutePos(new BlockPos(6, 18, 3));
            var scissors = TrackGeometry.Kind.SCISSORS_LONG;
            for (var offset : scissors.shape(0, true).cells()) {
                level.setBlockAndUpdate(crossover.offset(offset).below(), Blocks.STONE.defaultBlockState());
            }
            for (int i = 0; i <= scissors.scissorsRun(); i++) straight(level, crossover.south(i), 0);
            var scissorsKit = Trainmod.TRACK_ITEMS.get(scissors).get();
            var scissorsStack = new ItemStack(scissorsKit);
            player.setPos(TrackGeometry.origin(crossover.east(4).south(5)).add(0, 1, -1));
            player.setItemInHand(InteractionHand.MAIN_HAND, scissorsStack);
            var main = useAt(player, crossover, 0.8, TrackGeometry.RAIL_HEIGHT, 0.5);
            test.assertTrue(!scissorsKit.useOn(main).consumesAction() && scissorsStack.getCount() == 1,
                "A scissors crossover requires both through tracks");
            for (int i = 0; i <= scissors.scissorsRun(); i++) straight(level, crossover.east(3).south(i), 0);
            test.assertTrue(clickTrack(player, crossover.east(3).south(5), 0.8).consumesAction() && scissorsStack.isEmpty(),
                "Clicking either of the two complete parallel tracks upgrades them into a crossover");
            var rails = RailNetwork.linedRailsAt(level, crossover);
            test.assertTrue(rails.size() == 4 && rails.get(0).startOpen() && rails.get(0).endOpen()
                && rails.get(1).startOpen() && rails.get(1).endOpen(), "The crossover starts with both straight routes lined");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static net.minecraft.world.InteractionResult clickTrack(ServerPlayer player, BlockPos pos, double x) {
        var hit = new BlockHitResult(Vec3.atLowerCornerOf(pos).add(x, TrackGeometry.RAIL_HEIGHT, 0.5), Direction.UP, pos, false);
        return player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND, hit);
    }

    private static void flatGroundGrades(GameTestHelper test) {
        var level = test.getLevel();
        ServerPlayer player = test.makeMockServerPlayerInLevel();
        try {
            for (var kind : TrackGeometry.Kind.KITS.stream().filter(TrackGeometry.Kind::straightGrade).toList()) {
                int run = kind.gradeRun();
                BlockPos root = test.absolutePos(new BlockPos(0, 105 + run, 0));
                for (int i = 0; i < run; i++) {
                    level.setBlockAndUpdate(root.south(i).below(), Blocks.STONE.defaultBlockState());
                }
                player.setPos(TrackGeometry.origin(root.north()).add(0, 1, 0));
                player.setYRot(0);
                var kit = Trainmod.TRACK_ITEMS.get(kind).get();
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(kit));
                kit.useOn(useAt(player, root.below(), 0.5, 1, 0.5));
                var rail = RailNetwork.railAt(level, root);
                test.assertTrue(rail != null && rail.end(true).y - rail.end(false).y == 1
                    && rail.end(true).z - rail.end(false).z == run + 1, "Each grade places on level support and rises away");
                test.assertTrue(level.getBlockState(root.south(run)).isAir() && level.getBlockState(root.south(run).below()).isAir(),
                    "The top of a grade can overhang with no support beneath its final track block");
                if (run == 8) {
                    BlockPos next = root.south(run + 1).above();
                    piece(level, next, kind, 0, true);
                    var nextRail = RailNetwork.railAt(level, next);
                    test.assertTrue(nextRail != null && rail.end(true).equals(nextRail.end(false))
                        && rail.path().tangent(rail.path().length).equals(nextRail.path().tangent(0))
                        && rail.path().tangent(rail.path().length).y > 0,
                        "Two consecutive ramps meet on a continuous incline rather than a shelf");
                }
                var car = vehicle(level, TrainVehicle.Kind.FLATCAR, root.south(run / 2));
                double initial = car.getZ();
                for (int i = 0; i < 24; i++) car.tick();
                test.assertTrue(car.getZ() < initial - 0.1, "A parked car accelerates downhill on " + kind);
                car.interact(player, InteractionHand.MAIN_HAND, new Vec3(car.kind.brakeWheelOffset(), car.kind.brakeWheelHeight() / 16.0, -1.2));
                test.assertTrue(car.handbrakeApplied() && car.handbrakeAngle(0) == 0
                    && car.handbrakeAngle(2.5f) == 45 && car.handbrakeAngle(5) == 90,
                    "The brake engages immediately and its center turns a quarter-turn over five ticks");
                double braked = car.getZ();
                for (int i = 0; i < 12; i++) car.tick();
                test.assertTrue(car.getZ() == braked, "The rear handbrake holds the car against gravity");
                car.interact(player, InteractionHand.MAIN_HAND, new Vec3(car.kind.brakeWheelOffset(), car.kind.brakeWheelHeight() / 16.0, -1.2));
                for (int i = 0; i < 24; i++) car.tick();
                test.assertTrue(car.getZ() < braked - 0.1, "The car rolls again when the brake is released on " + kind);
                car.discard();
            }
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static void diagonalGrades(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        try {
            for (var kind : TrackGeometry.Kind.KITS.stream().filter(TrackGeometry.Kind::straightGrade).toList()) {
                int run = kind.diagonalGradeBlocks() - 1;
                BlockPos root = test.absolutePos(new BlockPos(0, 110 + run * 3, 0));
                BlockPos high = root.offset(run, 1, run);
                BlockPos next = high.offset(1, 0, 1);
                for (int i = 0; i < run; i++) {
                    level.setBlockAndUpdate(root.offset(i, -1, i), Blocks.STONE.defaultBlockState());
                    level.setBlockAndUpdate(next.offset(i, -1, i), Blocks.STONE.defaultBlockState());
                }
                player.setYRot(-45);
                player.setPos(TrackGeometry.origin(root.offset(-1, 1, -1)));
                var kit = Trainmod.TRACK_ITEMS.get(kind).get();
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(kit, 2));
                var ground = useAt(player, root.below(), 0.5, 1, 0.5);
                var preview = kit.preview(level, ground, player);
                test.assertTrue(preview != null && preview.supported() && preview.rotation() == 14,
                    "Facing diagonally previews a supported grade");
                test.assertTrue(kit.useOn(ground).consumesAction() && level.getBlockState(high.below()).isAir(),
                    "The diagonal grade places with an unsupported high end");
                var rail = RailNetwork.railAt(level, root);
                test.assertTrue(rail != null && rail.end(true).subtract(rail.end(false)).equals(new Vec3(run + 1, 1, run + 1)),
                    "The diagonal grade climbs one block and ends at a track corner");

                BlockPos approach = root.offset(-1, 0, -1);
                straight(level, approach, 14);
                var lowConnection = RailNetwork.next(level, RailNetwork.railAt(level, approach), true);
                test.assertTrue(lowConnection != null && lowConnection.rail().root().equals(root),
                    "Level diagonal track connects to the low end");

                player.setPos(TrackGeometry.origin(high.offset(-1, 1, -1)));
                test.assertTrue(kit.useOn(useAt(player, high, 0.9, 0.2, 0.9)).consumesAction(),
                    "The kit snaps to the high end of an existing diagonal grade");
                var highConnection = RailNetwork.next(level, rail, true);
                test.assertTrue(highConnection != null && highConnection.rail().root().equals(next)
                    && rail.path().tangent(rail.path().length).equals(highConnection.tangent()),
                    "Consecutive diagonal grades join at the same height and incline");

                var car = vehicle(level, TrainVehicle.Kind.FLATCAR, root.offset(run / 2, 0, run / 2));
                Vec3 before = car.position();
                for (int i = 0; i < 20; i++) car.tick();
                test.assertTrue(car.getX() < before.x - 0.1 && car.getZ() < before.z - 0.1 && car.getY() < before.y,
                    "A parked car rolls downhill along both axes");
                car.discard();
            }
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static void dataPackSignal(GameTestHelper test) {
        var level = test.getLevel();
        var registry = level.registryAccess().lookupOrThrow(SignalType.REGISTRY);
        var id = net.minecraft.resources.Identifier.fromNamespaceAndPath("trainmod_test", "purple_signal");
        var definition = (SignalType) registry.getOrThrow(net.minecraft.resources.ResourceKey.create(SignalType.REGISTRY, id)).value();
        var stop = definition.display(TrafficControl.Aspect.STOP);
        var clear = definition.display(TrafficControl.Aspect.CLEAR);
        test.assertTrue(stop.lamps().get("head") == 0xff3526 && clear.lamps().get("head") == 0x9b59ff,
            "A pack definition controls the appearance of the existing Stop and Clear aspects");
        var semaphore = (SignalType) registry.getOrThrow(
            net.minecraft.resources.ResourceKey.create(SignalType.REGISTRY, SignalType.SEMAPHORE)).value();
        test.assertTrue(semaphore.display(TrafficControl.Aspect.CLEAR).armAngle() == 90, "The built-in semaphore raises its arm at Clear");

        var equipment = org.ja4.trainmod.api.TracksideEquipment.SIGNAL;
        var signalTag = net.minecraft.tags.TagKey.create(equipment.registryKey(),
            net.minecraft.resources.Identifier.fromNamespaceAndPath("trainmod_test", "test_signals"));
        test.assertTrue(registry.get(signalTag).orElseThrow().size() == 2, "Packs can tag custom and built-in signal IDs");
        var plain = new ItemStack(Trainmod.SIGNAL_KIT.get());
        test.assertTrue(SignalType.SEMAPHORE.equals(plain.get(Trainmod.SIGNAL_TYPE.get()))
            && equipment.type(plain).orElseThrow().equals(SignalType.SEMAPHORE), "The default kit has an explicit component");
        var legacy = plain.copy();
        legacy.remove(Trainmod.SIGNAL_TYPE.get());
        test.assertTrue(equipment.type(legacy).orElseThrow().equals(SignalType.SEMAPHORE), "Legacy kits resolve to the semaphore");
        var recipeId = net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.RECIPE,
            net.minecraft.resources.Identifier.fromNamespaceAndPath("trainmod_test", "test_signal_upgrade"));
        var recipe = (net.minecraft.world.item.crafting.CraftingRecipe) level.getServer().getRecipeManager().byKey(recipeId).orElseThrow().value();
        var dye = new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(
            net.minecraft.resources.Identifier.withDefaultNamespace("purple_dye")));
        var input = net.minecraft.world.item.crafting.CraftingInput.of(2, 1, List.of(plain, dye));
        var typed = recipe.assemble(input);
        test.assertTrue(recipe.matches(input, level) && equipment.type(typed).orElseThrow().equals(id)
            && !recipe.matches(net.minecraft.world.item.crafting.CraftingInput.of(2, 1, List.of(typed, dye)), level),
            "A recipe can match a default kit by component and produce a different type");

        var root = test.absolutePos(new BlockPos(2, 5, 2));
        level.setBlockAndUpdate(root.below(), Blocks.STONE.defaultBlockState());
        var player = test.makeMockServerPlayerInLevel();
        try {
            player.setItemInHand(InteractionHand.MAIN_HAND, typed);
            player.setPos(Vec3.atBottomCenterOf(root.north(2)));
            player.setYRot(0);
            var placement = useAt(player, root.below(), 0.5, 1, 0.5);
            test.assertTrue(player.getMainHandItem().useOn(placement).consumesAction(), "The custom signal kit places");
            var signal = Trainmod.SIGNAL_KIT.get();
            test.assertTrue(level.getBlockTicks().hasScheduledTick(root, signal)
                && equipment.type(level, root).orElseThrow().equals(id), "A newly scheduled signal already has the recipe type");
            for (int part = 0; part <= 2; part++) {
                BlockPos at = root.above(part);
                var state = level.getBlockState(at);
                test.assertTrue(state.is(signal) && state.getValue(TrafficSignal.SEGMENT) == part,
                    "The custom signal uses the same three-part mast");
                test.assertTrue(level.getBlockEntity(at) instanceof SignalDisplay display && display.type().equals(id),
                    "Every mast part retains the custom type when the head or post is broken");
                test.assertTrue(equipment.type(level, at).orElseThrow().equals(id), "The API identifies each mast segment");
                var display = (SignalDisplay) level.getBlockEntity(at);
                test.assertTrue(display.saveWithoutMetadata(level.registryAccess()).getStringOr("SignalType", "").equals(id.toString()),
                    "The custom signal ID is saved by name");
                var pick = signal.getCloneItemStack(level, at, state, false);
                test.assertTrue(id.equals(pick.get(Trainmod.SIGNAL_TYPE.get())), "Pick block retains the custom type");
                var drops = signal.getDrops(state, new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
                    .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN, Vec3.atCenterOf(at))
                    .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL, ItemStack.EMPTY)
                    .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY, display));
                test.assertTrue(drops.size() == 1 && id.equals(drops.getFirst().get(Trainmod.SIGNAL_TYPE.get())),
                    "Breaking any mast part returns the custom signal kit");
            }

            CatenaryPowerGameTest.straightLine(level, root.east(), -1, 2);
            var controllerPos = root.west(4);
            var leverPos = controllerPos.south();
            level.setBlockAndUpdate(controllerPos, Trainmod.SIGNAL_CONTROLLER.get().defaultBlockState());
            level.setBlockAndUpdate(leverPos.below(), Blocks.STONE.defaultBlockState());
            var lever = Blocks.LEVER.defaultBlockState();
            level.setBlockAndUpdate(leverPos, lever);
            var traffic = TrafficControl.get(level);
            var controller = traffic.controllerAt(controllerPos);
            var track = TrafficSignal.bindings(level, root).getFirst();
            test.assertTrue(controller != null && traffic.pairController(level, root, controller, track),
                "The Datapack Test Signal pairs to a redstone controller");
            signal.tick(level.getBlockState(root), level, root, level.getRandom());
            test.assertTrue(level.getBlockState(root).getValue(TrafficSignal.ASPECT) == TrafficControl.Aspect.STOP.ordinal(),
                "With the lever off, the custom signal is at Stop");

            level.setBlockAndUpdate(leverPos, lever.setValue(BlockStateProperties.POWERED, true));
            signal.tick(level.getBlockState(root), level, root, level.getRandom());
            var displayed = TrafficControl.Aspect.values()[level.getBlockState(root).getValue(TrafficSignal.ASPECT)];
            test.assertTrue(displayed == TrafficControl.Aspect.CLEAR && definition.display(displayed).lamps().get("head") == 0x9b59ff,
                "Powering the south lever selects purple Clear on the custom signal");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static void ballastSteps(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos cell = test.absolutePos(new BlockPos(0, 150, 0));
        var ballast = Trainmod.BALLAST.get().defaultBlockState();
        level.setBlockAndUpdate(cell, ballast);
        var mound = ballast.getCollisionShape(level, cell);
        double[] samples = {-0.875, -0.625, -0.375, 0.01, 0.99, 1.375, 1.625, 1.875};
        double[] heights = {0.25, 0.5, 0.75, 1, 1, 0.75, 0.5, 0.25};
        for (int i = 0; i < samples.length; i++) {
            test.assertTrue(mound.max(Direction.Axis.Y, 0.5, samples[i]) == heights[i],
                "The ballast has a full-block core and walkable shoulder steps across three blocks");
            test.assertTrue(mound.max(Direction.Axis.Y, samples[i], 0.5) == heights[i],
                "The ballast matches the same collision profile at either end");
        }
        test.assertTrue(TrackBlock.supported(level, cell.above()), "The crest supports rail");
        var pipe = Trainmod.CULVERT.get().defaultBlockState().setValue(Culvert.AXIS, Direction.Axis.X);
        var neighborPipe = cell.east();
        var outletPipe = cell.west().south();
        level.setBlockAndUpdate(neighborPipe, pipe);
        level.setBlockAndUpdate(outletPipe, pipe);
        var trimmed = ballast.getCollisionShape(level, cell);
        test.assertTrue(trimmed.max(Direction.Axis.Y, 1.375, 0.5) <= 0
            && trimmed.max(Direction.Axis.Y, 0.5, 1.375) <= 0
            && trimmed.max(Direction.Axis.Y, 0.5, -0.375) == 0.75,
            "Ballast slopes clear the pipe and its outlet while keeping the other shoulders");
        level.removeBlock(neighborPipe, false);
        level.removeBlock(outletPipe, false);
        test.assertTrue(ballast.getCollisionShape(level, cell).max(Direction.Axis.Y, 1.375, 0.5) == 0.75,
            "Removing the pipe restores the neighboring ballast slopes");
        test.succeed();
    }

    private static void railAndBallastBreakSpeed(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        BlockPos pos = test.absolutePos(new BlockPos(0, 150, 0));
        var blocks = new ArrayList<Block>();
        blocks.add(Trainmod.BALLAST.get());
        blocks.add(Trainmod.CARGO_STATION_RAIL.get());
        Trainmod.TRACK.values().forEach(rail -> blocks.add(rail.get()));
        try {
            GameType.SURVIVAL.updatePlayerAbilities(player.getAbilities());
            player.setOnGround(true);
            for (ItemStack tool : List.of(ItemStack.EMPTY, new ItemStack(Items.IRON_SHOVEL))) {
                player.setItemInHand(InteractionHand.MAIN_HAND, tool);
                float benchmark = Math.max(Blocks.DIRT.defaultBlockState().getDestroyProgress(player, level, pos),
                    Blocks.GRAVEL.defaultBlockState().getDestroyProgress(player, level, pos));
                for (Block block : blocks) {
                    var state = block.defaultBlockState();
                    test.assertTrue(state.getDestroyProgress(player, level, pos) >= benchmark,
                        block.getName().getString() + " breaks at least as fast as dirt or gravel with " + tool.getHoverName().getString());
                }
            }
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static void ballastBag(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos first = test.absolutePos(new BlockPos(0, 66, 0));
        int capacity = TrackWork.BALLAST_PORTIONS;
        for (int i = 0; i <= 2 * capacity; i++) {
            piece(level, first.south(i), TrackGeometry.Kind.UNBALLASTED_STRAIGHT, 0, true);
        }
        var player = test.makeMockServerPlayerInLevel();
        player.setGameMode(GameType.SURVIVAL);
        player.setPos(Vec3.atBottomCenterOf(first.west(2)));
        var sounds = new ArrayList<BlockPos>();
        Consumer<PlayLevelSoundEvent.AtPosition> recordSound = event -> {
            if (event.getLevel() == level && event.getSound() != null
                && SoundEvents.GRAVEL.placeSound().filter(event.getSound()::equals).isPresent()) {
                sounds.add(BlockPos.containing(event.getPosition()));
            }
        };
        NeoForge.EVENT_BUS.addListener(recordSound);
        try {
            var inventory = player.getInventory();
            int free = Inventory.SELECTION_SIZE;
            for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) inventory.setItem(i, new ItemStack(Items.COBBLESTONE));
            var ballast = Trainmod.BALLAST.get().asItem();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ballast, 2));

            useBallast(player, first, InteractionHand.MAIN_HAND);
            test.assertTrue(TrackBlock.unballasted(level.getBlockState(first)) && level.isEmptyBlock(first.above())
                && player.getMainHandItem().getCount() == 2 && sounds.isEmpty(),
                "A full inventory leaves the rail and ballast stack untouched and makes no sound");
            player.connection.getConnection().flushChannel();
            test.assertTrue(overlayMessages(player).contains(net.minecraft.network.chat.Component.translatable(
                "message.trainmod.ballast_bag_inventory_full")), "The full inventory warning tells the player to free a slot");

            inventory.setItem(free, ItemStack.EMPTY);
            int originalSlot = inventory.getSelectedSlot();
            useBallast(player, first, InteractionHand.MAIN_HAND);
            ItemStack bag = player.getMainHandItem();
            ItemStack reserve = inventory.getItem(free);
            test.assertTrue(bag.is(Trainmod.BALLAST_BAG.get()) && BallastBag.portions(bag) == capacity - 1
                && bag.isBarVisible() && bag.getBarWidth() < 13 && reserve.is(ballast) && reserve.getCount() == 1
                && inventory.getSelectedSlot() == originalSlot,
                "With a full hotbar, the stack moves to inventory and the bag takes the selected slot");
            test.assertTrue(level.getBlockState(first).is(Trainmod.TRACK.get(TrackGeometry.Kind.STRAIGHT).get())
                && level.getBlockState(first.below()).is(Blocks.STONE) && sounds.equals(List.of(first)),
                "Hand ballasting matches the regulator's Track Only result and plays the gravel sound");

            useBallast(player, first, InteractionHand.MAIN_HAND);
            test.assertTrue(BallastBag.portions(bag) == capacity - 1 && sounds.size() == 1,
                "Using a bag on finished track stays quiet and leaves its contents alone");
            useBallast(player, first.south(), InteractionHand.MAIN_HAND);
            test.assertTrue(sounds.equals(List.of(first, first.south())), "Using the bag plays the gravel sound once at the clicked rail");
            for (int i = 2; i < capacity - 1; i++) useBallast(player, first.south(i), InteractionHand.MAIN_HAND);
            test.assertTrue(BallastBag.portions(bag) == 1 && inventory.getItem(free) == reserve,
                "The bag spends the initial portions before taking more ballast from inventory");
            useBallast(player, first.south(capacity - 1), InteractionHand.MAIN_HAND);
            test.assertTrue(BallastBag.portions(bag) == capacity && inventory.getItem(free).isEmpty()
                && bag.getBarWidth() == 13, "Spending the last portion refills the bag from one ballast block");

            for (int i = capacity; i < 2 * capacity; i++) useBallast(player, first.south(i), InteractionHand.MAIN_HAND);
            BlockPos last = first.south(2 * capacity);
            useBallast(player, last, InteractionHand.MAIN_HAND);
            test.assertTrue(BallastBag.portions(bag) == 0 && bag.getBarWidth() == 0
                && TrackBlock.unballasted(level.getBlockState(last)), "An empty bag remains usable when more ballast becomes available");
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(ballast));
            useBallast(player, last, InteractionHand.MAIN_HAND);
            test.assertTrue(TrackBlock.ballasted(level.getBlockState(last)) && player.getOffhandItem().isEmpty()
                && BallastBag.portions(bag) == capacity - 1, "Using the empty bag refills from offhand ballast and spends one portion");

            BlockPos fresh = first.east();
            piece(level, fresh, TrackGeometry.Kind.UNBALLASTED_STRAIGHT, 0, true);
            int openHotbarSlot = 6;
            inventory.setItem(openHotbarSlot, ItemStack.EMPTY);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ballast, 3));
            useBallast(player, fresh, InteractionHand.MAIN_HAND);
            test.assertTrue(inventory.getSelectedSlot() == openHotbarSlot && player.getMainHandItem().is(Trainmod.BALLAST_BAG.get())
                && inventory.getItem(originalSlot).is(ballast) && inventory.getItem(originalSlot).getCount() == 2,
                "An open hotbar slot gets the selected bag and the ballast stays in its original slot");
            var connection = player.connection.getConnection();
            connection.flushChannel();
            var channel = (io.netty.channel.embedded.EmbeddedChannel) connection.channel();
            channel.runPendingTasks();
            test.assertTrue(channel.outboundMessages().contains(new ClientboundSetHeldSlotPacket(openHotbarSlot)),
                "The client receives the new hotbar selection");

            BlockPos single = fresh.east();
            piece(level, single, TrackGeometry.Kind.UNBALLASTED_STRAIGHT, 0, true);
            inventory.setItem(originalSlot, ItemStack.EMPTY);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ballast));
            useBallast(player, single, InteractionHand.MAIN_HAND);
            test.assertTrue(inventory.getSelectedSlot() == openHotbarSlot && player.getMainHandItem().is(Trainmod.BALLAST_BAG.get())
                && inventory.getItem(originalSlot).isEmpty() && TrackBlock.ballasted(level.getBlockState(single)),
                "The final block becomes a bag in the same slot even with an open hotbar slot");

            BlockPos offhand = single.east();
            piece(level, offhand, TrackGeometry.Kind.UNBALLASTED_STRAIGHT, 0, true);
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(ballast));
            useBallast(player, offhand, InteractionHand.OFF_HAND);
            test.assertTrue(player.getOffhandItem().is(Trainmod.BALLAST_BAG.get()) && TrackBlock.ballasted(level.getBlockState(offhand)),
                "The last ballast block in a hand can use its own slot for the new bag");
        } finally {
            NeoForge.EVENT_BUS.unregister(recordSound);
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static void useBallast(ServerPlayer player, BlockPos track, InteractionHand hand) {
        var hit = new BlockHitResult(TrackGeometry.origin(track), Direction.UP, track, false);
        player.gameMode.useItemOn(player, player.level(), player.getItemInHand(hand), hand, hit);
    }

    private static void crossovers(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos site = test.absolutePos(new BlockPos(0, 117, 0));
        for (var kind : List.of(TrackGeometry.Kind.CROSSOVER_90, TrackGeometry.Kind.CROSSOVER_45)) {
            boolean diagonal = kind == TrackGeometry.Kind.CROSSOVER_45;
            BlockPos root = diagonal ? site.above(5) : site;
            var compact = kind.shape(0, true);
            var legacy = kind.shape(0, true, false);
            test.assertTrue(compact.cells().size() == 5 && legacy.cells().size() == 9,
                "A compact crossing removes one segment from each approach");
            piece(level, root, kind, 0, true);
            straight(level, root.north(2), 0);
            BlockPos side = diagonal ? root.offset(-2, 0, -2) : root.west(2);
            straight(level, side, diagonal ? 14 : 12);
            var fromNorth = RailNetwork.advance(level, at(level, root.north(2)), 2.8);
            var west = RailNetwork.locate(level, side, TrackGeometry.origin(side), new Vec3(1, 0, diagonal ? 1 : 0));
            var fromWest = RailNetwork.advance(level, west, 2.8);
            test.assertTrue(fromNorth != null && fromNorth.rail().root().equals(root) && fromNorth.rail().route() == 0
                && fromWest != null && fromWest.rail().root().equals(root) && fromWest.rail().route() == 1,
                "Both compact crossing routes connect to their shortened approaches");

            BlockPos older = root.above(1);
            for (int i = 0; i < legacy.cells().size(); i++) {
                BlockPos cell = older.offset(legacy.cells().get(i));
                level.setBlockAndUpdate(cell.below(), Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(cell, Trainmod.TRACK.get(kind).get().defaultBlockState().setValue(TrackBlock.INDEX, i));
            }
            var old = RailNetwork.physicalRailsAt(level, older);
            test.assertTrue(old.size() == 2 && old.getFirst().cells().size() == 9,
                "Saved nine-segment crossings keep their original paths and segment indices");
        }
        test.succeed();
    }

    private static void switchPointClearance(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(0, 254, 0));
        var kind = TrackGeometry.Kind.TURNOUT_PARALLEL_LONG;
        piece(level, root, kind, 0, true);
        BlockPos stand = root.west();
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        var far = vehicle(level, TrainVehicle.Kind.BOXCAR, root.south(12));
        Vec3 original = far.position();
        test.useBlock(test.relativePos(stand));
        Trainmod.STAND.get().tick(level.getBlockState(stand), level, stand, level.getRandom());
        test.assertTrue(level.getBlockState(root).getValue(BlockStateProperties.POWERED),
            "Stock beyond the point rails leaves the switch free to throw");
        var trailingRoute = far.cursor();
        test.assertTrue(trailingRoute != null && trailingRoute.rail().route() == 0
            && trailingRoute.point().distanceToSqr(original) < 0.0001
            && RailNetwork.advance(level, trailingRoute, -20) == null,
            "Stock stays on the unselected approach and stops short of its closed points");

        var rail = RailNetwork.railAt(level, root);
        var panel = SwitchLayout.of(kind, kind.shape(0, true)).panels().getFirst();
        double heel = panel.first().distance(1);
        far.moveToRail(new RailNetwork.Position(rail, heel + 1.25, 1));
        test.assertTrue(!RailNetwork.panelOccupied(level, root, panel),
            "A car whose wheels have cleared the point rails leaves the switch free even with body overhang");
        far.moveToRail(new RailNetwork.Position(rail, heel + 0.3, 1));
        test.assertTrue(RailNetwork.panelOccupied(level, root, panel), "The running gear over the points locks the switch");
        test.useBlock(test.relativePos(stand));
        Trainmod.STAND.get().tick(level.getBlockState(stand), level, stand, level.getRandom());
        test.assertTrue(level.getBlockState(root).getValue(BlockStateProperties.POWERED)
            && level.getBlockState(stand).getValue(RailwayBlocks.Stand.PENDING), "The throw waits for the nearby vehicle to clear");
        far.discard();
        test.succeed();
    }

    private static void wheelEndOfTrack(GameTestHelper test) {
        ServerLevel level = test.getLevel();
        BlockPos first = test.absolutePos(new BlockPos(0, 98, 0));
        BlockPos last = first.south(8);
        for (int i = 0; i <= 8; i++) straight(level, first.south(i), 0);
        var engine = vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, first.south(4));
        engine.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        ServerPlayer driver = test.makeMockServerPlayerInLevel();
        try {
            driver.setPos(engine.position());
            test.assertTrue(driver.startRiding(engine), "The driver boards the RS3");
            raiseThrottle(engine, driver, TrainControls.SPEED_STEPS);
            for (int i = 0; i < 70; i++) {
                engine.receiveControls(driver, TrainControls.FORWARD);
                engine.tick();
            }
            double frontLimit = last.getZ() + 1 - VehicleModels.frontAxle(engine.kind);
            test.assertTrue(Math.abs(engine.getZ() - frontLimit) < 0.001,
                "The RS3 stops with its leading front axle at the end of the rail");
            for (int i = 0; i < 95; i++) {
                engine.receiveControls(driver, TrainControls.REVERSE);
                engine.tick();
            }
            double rearLimit = first.getZ() - VehicleModels.rearAxle(engine.kind);
            test.assertTrue(Math.abs(engine.getZ() - rearLimit) < 0.001,
                "In reverse, the rear axle sets the stopping point");
        } finally {
            driver.stopRiding();
            engine.discard();
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    private static void diagonalTurnoutsAndRisingCurves(GameTestHelper test) {
        var level = test.getLevel();
        for (var kind : TrackGeometry.Kind.values()) {
            if (!kind.turnout()) continue;
            for (int rotation : List.of(2, 6, 10, 14)) {
                for (boolean left : new boolean[]{true, false}) {
                    var shape = kind.shape(rotation, left);
                    var tangent = shape.routes().getFirst().tangent(0);
                    test.assertTrue(Math.abs(tangent.x * tangent.z) > 0.49 && shape.cells().size() <= kind.segmentLimit(),
                        kind + " diagonal entrance and segment count " + shape.cells().size());
                    if (kind.parallelTurnout()) {
                        double compactGap = shape.routes().getFirst().endpoint(true).distanceTo(shape.routes().get(1).endpoint(true));
                        var original = kind.shape(rotation, left, false);
                        double originalGap = original.routes().getFirst().endpoint(true).distanceTo(original.routes().get(1).endpoint(true));
                        test.assertTrue(Math.abs(compactGap - 2 * Math.sqrt(2)) < 1e-6
                            && Math.abs(originalGap - 3 * Math.sqrt(2)) < 1e-6,
                            "New diagonal parallel exits come in by one diagonal block and old layouts retain their spacing");
                    }
                    test.assertTrue(SwitchLayout.of(kind, shape).panels().stream().allMatch(panel -> shape.cells().contains(panel.control())),
                        kind + " has addressable diagonal switch points");
                }
            }
        }
        BlockPos turnout = test.absolutePos(new BlockPos(0, 290, 0));
        var player = test.makeMockServerPlayerInLevel();
        BlockPos previewRoot = turnout.offset(19, 0, 0);
        for (BlockPos support : BlockPos.betweenClosed(previewRoot.offset(-18, -1, -18), previewRoot.offset(18, -1, 18))) {
            level.setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
        }
        for (int rotation : List.of(2, 6, 10, 14)) {
            Vec3 heading = TrackGeometry.Kind.DIAGONAL.shape(rotation, true).routes().getFirst().tangent(0);
            BlockPos incoming = BlockPos.containing(TrackGeometry.origin(previewRoot).subtract(heading.scale(1.4)));
            piece(level, incoming, TrackGeometry.Kind.DIAGONAL, rotation, true);
            player.setYRot((float) Math.toDegrees(Math.atan2(-heading.x, heading.z)));
            for (boolean left : new boolean[]{true, false}) {
                Vec3 side = SwitchLayout.lateral(heading).scale(left ? 0.9 : -0.9);
                player.setPos(TrackGeometry.origin(incoming).subtract(heading).add(side));
                Vec3 clickPoint = heading.scale(0.64);
                for (var switchKind : List.of(TrackGeometry.Kind.TURNOUT_45, TrackGeometry.Kind.TURNOUT_45_MEDIUM,
                    TrackGeometry.Kind.TURNOUT_45_LARGE, TrackGeometry.Kind.WYE, TrackGeometry.Kind.WYE_MEDIUM)) {
                    var kit = Trainmod.TRACK_ITEMS.get(switchKind).get();
                    player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(kit));
                    for (boolean rail : new boolean[]{true, false}) {
                        var click = rail ? useAt(player, incoming, 0.5 + clickPoint.x, TrackGeometry.RAIL_HEIGHT, 0.5 + clickPoint.z)
                            : useAt(player, previewRoot.below(), 0.5, 1, 0.5);
                        var ghost = kit.preview(level, click, player);
                        test.assertTrue(ghost != null && ghost.supported() && ghost.root().equals(previewRoot)
                            && ghost.rotation() == rotation && ghost.left() == left
                            && ghost.equals(TrackItem.findPlacement(level, click, player, switchKind, null)),
                            switchKind + " previews and places its common points against the diagonal approach " + rotation + "/" + left);
                    }
                }
            }
            level.setBlockAndUpdate(incoming, Blocks.AIR.defaultBlockState());
        }
        var kind = TrackGeometry.Kind.TURNOUT_45;
        BlockPos approach = turnout.north().west();
        piece(level, approach, TrackGeometry.Kind.DIAGONAL, 14, true);
        for (boolean left : new boolean[]{true, false}) {
            for (BlockPos cell : kind.shape(14, left).cells()) {
                level.setBlockAndUpdate(turnout.offset(cell).below(), Blocks.STONE.defaultBlockState());
            }
        }
        player.setPos(TrackGeometry.origin(approach).add(1.8, 0, 0));
        player.setYRot(-45);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.TRACK_ITEMS.get(kind).get()));
        Trainmod.TRACK_ITEMS.get(kind).get().useOn(useAt(player, approach, 0.94, TrackGeometry.RAIL_HEIGHT, 0.94));
        var turnoutState = level.getBlockState(turnout);
        test.assertTrue(turnoutState.is(Trainmod.TRACK.get(kind).get()) && turnoutState.getValue(TrackBlock.ROTATION) == 14,
            "A regular turnout kit snaps to the diagonal approach");
        var entry = RailNetwork.advance(level, RailNetwork.locate(level, approach, TrackGeometry.origin(approach),
            new Vec3(1, 0, 1)), 1.5);
        test.assertTrue(entry != null && entry.rail().root().equals(turnout), "The diagonal through route is traversable");
        BlockPos stand = turnout.west(2);
        var remote = RailwayBlocks.Stand.connection(level, stand);
        var corner = RailwayBlocks.Stand.connection(level, turnout.west().north());
        test.assertTrue(remote != null && remote.position().equals(turnout) && corner != null && corner.position().equals(turnout)
            && RailwayBlocks.Stand.connection(level, turnout.west(3)) == null,
            "Diagonal points accept a stand two blocks away or across the corner");
        BlockPos otherPoints = stand.west();
        piece(level, otherPoints, kind, 4, true);
        var nearby = RailwayBlocks.Stand.connection(level, stand);
        test.assertTrue(nearby != null && nearby.position().equals(otherPoints)
            && RailwayBlocks.Stand.connection(level, otherPoints.west(2)) == null,
            "Adjacent points take priority and cardinal points retain adjacent reach");
        for (BlockPos cell : kind.shape(4, true).cells()) level.setBlockAndUpdate(otherPoints.offset(cell), Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        var parkedAtPoints = vehicle(level, TrainVehicle.Kind.GONDOLA, turnout);
        test.useBlock(test.relativePos(stand));
        test.assertTrue(level.getBlockState(stand).getValue(RailwayBlocks.Stand.PENDING)
            && !level.getBlockState(stand).getValue(BlockStateProperties.POWERED),
            "The distant stand waits for the same loading-gauge clearance as an adjacent stand");
        parkedAtPoints.discard();
        test.useBlock(test.relativePos(stand));
        test.useBlock(test.relativePos(stand));
        Trainmod.STAND.get().tick(level.getBlockState(stand), level, stand, level.getRandom());
        var branch = RailNetwork.railAt(level, turnout);
        test.assertTrue(branch != null && branch.route() == 1, "The distant stand throws the diagonal turnout");
        var standState = level.getBlockState(stand);
        double standYaw = Math.toRadians(SwitchStandModel.yaw(standState));
        test.assertTrue(standState.getValue(RailwayBlocks.Stand.DIAGONAL)
            && new Vec3(0, 0, 1).yRot((float) standYaw).dot(entry.tangent()) > 0.99999,
            "The diagonal stand's base heading follows the diagonal approach");
        Vec3 out = branch.path().tangent(branch.path().length);
        BlockPos landing = BlockPos.containing(branch.end(true).add(out.scale(0.15)));
        straight(level, landing, Math.abs(out.x) > 0.9 ? 12 : 0);
        var exit = RailNetwork.advance(level, new RailNetwork.Position(branch, branch.path().length - 0.25, 1), 0.65);
        test.assertTrue(exit != null && exit.rail().root().equals(landing), "The angled approach branches onto cardinal track");

        for (var rising : List.of(TrackGeometry.Kind.CURVE_MEDIUM_GRADE, TrackGeometry.Kind.CURVE_LARGE_GRADE)) {
            BlockPos root = turnout.above(rising == TrackGeometry.Kind.CURVE_MEDIUM_GRADE ? 10 : 19);
            var shape = rising.shape(0, true);
            for (BlockPos cell : shape.cells()) {
                level.setBlockAndUpdate(root.offset(cell.getX(), -1, cell.getZ()), Blocks.STONE.defaultBlockState());
            }
            player.setPos(TrackGeometry.origin(root).add(1.5, 0, 0));
            player.setYRot(0);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.TRACK_ITEMS.get(rising).get()));
            Trainmod.TRACK_ITEMS.get(rising).get().useOn(useAt(player, root.below(), 0.5, 1, 0.5));
            var rail = RailNetwork.railAt(level, root);
            test.assertTrue(rail != null && Math.abs(rail.end(true).y - rail.end(false).y - 1) < 1e-6,
                rising + " places on level ground and rises one block");
            Vec3 diagonal = rail.path().tangent(rail.path().length);
            BlockPos next = BlockPos.containing(rail.end(true).add(diagonal.scale(0.15)));
            straight(level, next, diagonal.x * diagonal.z > 0 ? 14 : 2);
            var elevated = RailNetwork.advance(level, at(level, root), rail.path().length);
            test.assertTrue(elevated != null && elevated.rail().root().equals(next), rising + " joins a raised diagonal");
        }
        int height = 0;
        for (var curve : List.of(TrackGeometry.Kind.CURVE_MEDIUM, TrackGeometry.Kind.CURVE_LARGE,
                TrackGeometry.Kind.CURVE_MEDIUM_GRADE, TrackGeometry.Kind.CURVE_LARGE_GRADE)) {
            BlockPos low = turnout.offset(19, height += 4, 0);
            for (BlockPos support : BlockPos.betweenClosed(low.offset(-13, -1, -13), low.offset(13, -1, 13))) {
                level.setBlockAndUpdate(support, Blocks.STONE.defaultBlockState());
            }
            BlockPos incoming = low.south().east();
            piece(level, incoming, TrackGeometry.Kind.DIAGONAL, 14, true);
            player.setPos(TrackGeometry.origin(incoming).add(1, 0, 1));
            player.setYRot(135);
            var kit = Trainmod.TRACK_ITEMS.get(curve).get();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(kit));
            var click = useAt(player, incoming, 0.06, TrackGeometry.RAIL_HEIGHT, 0.06);
            var ghost = kit.preview(level, click, player);
            test.assertTrue(ghost != null && ghost.supported() && ghost.diagonalLow() == curve.gradedCurve()
                && ghost.equals(TrackItem.findPlacement(level, click, player, curve, null)),
                curve + " previews from a level diagonal approach");
            kit.useOn(click);
            var incomingRail = RailNetwork.locate(level, incoming, TrackGeometry.origin(incoming), new Vec3(-1, 0, -1));
            var entered = RailNetwork.advance(level, incomingRail, 1);
            test.assertTrue(entered != null && entered.rail().root().equals(ghost.root())
                && (!curve.gradedCurve() || level.getBlockState(low).getValue(TrackBlock.DIAGONAL_LOW)),
                curve + " starts at the diagonal and saves the selected entrance");
            var route = entered.rail();
            boolean otherEnd = entered.forward() > 0;
            Vec3 finish = route.end(otherEnd);
            Vec3 direction = route.path().tangent(otherEnd ? route.path().length : 0).scale(entered.forward());
            test.assertTrue(Math.abs(finish.y - route.end(!otherEnd).y - (curve.gradedCurve() ? 1 : 0)) < 1e-6
                && Math.abs(direction.x * direction.z) < 1e-6, curve + " leads to a cardinal exit at the expected height");
            BlockPos next = BlockPos.containing(finish.add(direction.scale(0.15)));
            int rotation = Math.abs(direction.x) > 0.9 ? 12 : 0;
            if (curve.gradedCurve()) level.setBlockAndUpdate(next.below(2), Blocks.STONE.defaultBlockState());
            straight(level, next, rotation);
            var arrived = RailNetwork.advance(level, entered, route.path().length);
            var returning = arrived == null ? null : RailNetwork.advance(level, arrived, -route.path().length);
            test.assertTrue(arrived != null && arrived.rail().root().equals(next)
                && returning != null && returning.rail().root().equals(ghost.root()),
                curve + " joins the diagonal and cardinal tracks in both directions");
        }
        level.getServer().getPlayerList().remove(player);
        level.setBlockAndUpdate(stand, Blocks.AIR.defaultBlockState());
        test.runAfterDelay(5, () -> {
            test.assertTrue(!level.getBlockState(turnout).getValue(BlockStateProperties.POWERED),
                "Breaking the distant stand clears its power at the points");
            test.succeed();
        });
    }

    private static void scissorStands(GameTestHelper test) {
        scissorStands(test, TrackGeometry.Kind.SCISSORS);
    }

    private static void scissorStands(GameTestHelper test, TrackGeometry.Kind kind) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(0, 280, 0));
        piece(level, root, kind, 0, true);
        var layout = SwitchLayout.of(kind, kind.shape(0, true));
        var controls = layout.panels().stream().map(panel -> root.offset(panel.control())).toList();
        var stands = java.util.stream.IntStream.range(0, controls.size())
            .mapToObj(i -> controls.get(i).relative(i % 2 == 0 ? Direction.WEST : Direction.EAST)).toList();
        for (int i = 0; i < stands.size(); i++) {
            BlockPos stand = stands.get(i);
            level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
            var connection = RailwayBlocks.Stand.connection(level, stand);
            test.assertTrue(connection != null && connection.position().equals(controls.get(i))
                && level.getBlockEntity(controls.get(i)) instanceof SwitchPoints,
                "Each stand attaches to a distinct, animated point set");
            test.assertTrue(connection.facing() == (i < 2 ? Direction.SOUTH : Direction.NORTH),
                "Both far stands face their own approach");
        }

        var straight = at(level, root.east(3));
        test.assertTrue(straight.rail().route() == 1 && straight.rail().open(true), "The other lane begins straight");
        test.useBlock(test.relativePos(stands.get(0)));
        Trainmod.STAND.get().tick(level.getBlockState(stands.get(0)), level, stands.get(0), level.getRandom());
        for (int i = 0; i < controls.size(); i++) {
            test.assertTrue(level.getBlockState(controls.get(i)).getValue(BlockStateProperties.POWERED) == (i == 0),
                "Operating one stand only changes its own points");
        }
        var partial = at(level, root);
        test.assertTrue(partial.rail().route() == 2 && !partial.rail().open(true)
            && RailNetwork.advance(level, partial, kind.scissorsRun()) == null, "A mismatched exit remains closed to the approaching route");
        test.assertTrue(at(level, root.east(3)).rail().open(true), "The other lane still has a through route");

        test.useBlock(test.relativePos(stands.get(3)));
        Trainmod.STAND.get().tick(level.getBlockState(stands.get(3)), level, stands.get(3), level.getRandom());
        BlockPos exit = root.offset(3, 0, kind.scissorsRun() + 1);
        straight(level, exit, 0);
        var through = at(level, root);
        var arrived = RailNetwork.advance(level, through, through.rail().path().length + 0.1);
        test.assertTrue(through.rail().open(true) && arrived != null && arrived.rail().root().equals(exit),
            "Opening the matching far points creates a through crossover route");

        var parked = vehicle(level, TrainVehicle.Kind.GONDOLA, controls.get(0));
        test.useBlock(test.relativePos(stands.get(0)));
        Trainmod.STAND.get().tick(level.getBlockState(stands.get(0)), level, stands.get(0), level.getRandom());
        test.assertTrue(level.getBlockState(stands.get(0)).getValue(RailwayBlocks.Stand.PENDING),
            "A car locks the local points under it");
        test.useBlock(test.relativePos(stands.get(1)));
        Trainmod.STAND.get().tick(level.getBlockState(stands.get(1)), level, stands.get(1), level.getRandom());
        test.assertTrue(level.getBlockState(controls.get(1)).getValue(BlockStateProperties.POWERED),
            "The occupied track does not lock the neighboring panels");
        parked.discard();
        test.runAtTickTime(6, () -> {
            test.assertFalse(level.getBlockState(controls.get(0)).getValue(BlockStateProperties.POWERED),
                net.minecraft.network.chat.Component.literal("The queued local throw runs when the car clears"));
            test.succeed();
        });
    }

    private static void placementPreviews(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(0, 264, 0));
        var player = test.makeMockServerPlayerInLevel();
        try {
            for (int z = 0; z < 3; z++) {
                if (z != 1) level.setBlockAndUpdate(root.south(z).below(), Blocks.STONE.defaultBlockState());
            }
            var kind = TrackGeometry.Kind.STRAIGHT_3;
            var item = Trainmod.TRACK_ITEMS.get(kind).get();
            player.setPos(TrackGeometry.origin(root).add(0, 1, -1));
            player.setYRot(0);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(item));
            var click = useAt(player, root.below(), 0.5, 1, 0.5);
            var preview = item.preview(level, click, player);
            test.assertTrue(preview != null && preview.root().equals(root)
                && preview.missingSupports().equals(List.of(root.south().below())),
                "The rail ghost identifies the exact missing support block");
            test.assertTrue(TrackItem.findPlacement(level, click, player, kind, null) == null,
                "Unsupported preview is rejected by actual placement");
            level.setBlockAndUpdate(root.south().below(), Blocks.STONE.defaultBlockState());
            var ready = item.preview(level, click, player);
            var actual = TrackItem.findPlacement(level, click, player, kind, null);
            test.assertTrue(ready.equals(actual) && ready.supported(), "The feasible ghost matches actual placement");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static void festiveDecorationsAndFreight(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos base = test.absolutePos(new BlockPos(0, 150, 0));
        level.setBlockAndUpdate(base.below(), Blocks.STONE.defaultBlockState());
        var tree = Trainmod.CHRISTMAS_TREE.get().asItem();
        var present = Trainmod.PRESENT.get().asItem();
        var player = test.makeMockServerPlayerInLevel();
        try {
            player.gameMode.changeGameModeForPlayer(GameType.SURVIVAL);
            player.setPos(Vec3.atBottomCenterOf(base.east(3)));
            var trees = new ItemStack(tree, 2);
            player.setItemInHand(InteractionHand.MAIN_HAND, trees);
            level.setBlockAndUpdate(base.above(2), Blocks.STONE.defaultBlockState());
            test.assertTrue(!tree.useOn(useAt(player, base.below(), 0.5, 1, 0.5)).consumesAction()
                && level.getBlockState(base).isAir() && level.getBlockState(base.above()).isAir() && trees.getCount() == 2,
                "An obstructed tree cannot be placed or consume the item");
            level.removeBlock(base.above(2), false);
            test.assertTrue(tree.useOn(useAt(player, base.below(), 0.5, 1, 0.5)).consumesAction() && trees.getCount() == 1,
                "Placing the tree consumes one item");
            for (int part = 0; part < FestiveModels.TREE_HEIGHT; part++) {
                BlockPos section = base.above(part);
                var state = level.getBlockState(section);
                test.assertTrue(state.is(Trainmod.CHRISTMAS_TREE.get()) && state.getValue(ChristmasTree.PART) == part,
                    "The tree places each of its three sections");
                var loot = Block.getDrops(state, level, section, null, null, ItemStack.EMPTY);
                test.assertTrue(part == 0 ? loot.size() == 1 && loot.getFirst().is(tree) : loot.isEmpty(),
                    "The loot table assigns the tree item to the base section only");
            }
            player.gameMode.destroyBlock(base.above(2));
            test.assertTrue(level.getBlockState(base).isAir() && level.getBlockState(base.above()).isAir()
                && level.getBlockState(base.above(2)).isAir(), "Breaking the top removes the whole tree");
            AABB clearing = new AABB(base).expandTowards(0, 2, 0).inflate(1);
            var drops = level.getEntitiesOfClass(ItemEntity.class, clearing, drop -> drop.getItem().is(tree));
            int dropped = drops.stream().mapToInt(drop -> drop.getItem().getCount()).sum();
            test.assertTrue(dropped == 1, "Breaking the top returns one tree item, found " + dropped);
            player.gameMode.changeGameModeForPlayer(GameType.CREATIVE);
            tree.useOn(useAt(player, base.below(), 0.5, 1, 0.5));
            player.gameMode.destroyBlock(base.above());
            test.assertTrue(level.getBlockState(base).isAir() && level.getBlockState(base.above(2)).isAir()
                && level.getEntitiesOfClass(ItemEntity.class, clearing, drop -> drop.getItem().is(tree)).equals(drops),
                "Breaking a tree in Creative leaves no extra drops");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(present));
            test.assertTrue(present.useOn(useAt(player, base.below(), 0.5, 1, 0.5)).consumesAction()
                && level.getBlockState(base).is(Trainmod.PRESENT.get()), "Presents can also be placed on the ground");

            BlockPos track = base.south(4);
            piece(level, track, TrackGeometry.Kind.STRAIGHT_12, 0, true);
            var flat = vehicle(level, TrainVehicle.Kind.FLATCAR, track.south(2));
            var gondola = vehicle(level, TrainVehicle.Kind.GONDOLA, track.south(6));
            for (var car : List.of(flat, gondola)) {
                for (int count = 1; count <= 3; count++) {
                    car.cargo.setItem(0, new ItemStack(present, count));
                    test.assertTrue(car.freightLoad().presents() == count, "The visible presents match the item count");
                }
                car.cargo.setItem(1, new ItemStack(present, 2));
                car.cargo.setItem(2, new ItemStack(tree));
                test.assertTrue(car.freightLoad().presents() == 3 && car.freightLoad().tree(), "Both kinds of cargo show together");
                car.cargo.removeItem(0, 3);
                test.assertTrue(car.freightLoad().presents() == 2, "Visible cargo follows inventory changes across slots");
                car.cargo.clearContent();
                test.assertTrue(car.freightLoad().equals(FreightLoad.EMPTY), "Unloading removes the display");
            }
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.SLEIGH.get().asItem()));
            BlockPos decoration = base.east();
            level.setBlockAndUpdate(decoration.below(), Blocks.STONE.defaultBlockState());
            test.assertTrue(player.getMainHandItem().getItem().useOn(useAt(player, decoration.below(), 0.5, 1, 0.5)).consumesAction()
                && level.getBlockState(decoration).is(Trainmod.SLEIGH.get()), "A sleigh can be placed on the ground");

            BlockPos wall = base.west().above();
            level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            var wreath = Trainmod.WREATH.get().asItem();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(wreath));
            var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(wall).add(0.5, 0, 0), Direction.EAST, wall, false);
            test.assertTrue(wreath.useOn(new net.minecraft.world.item.context.UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction()
                && level.getBlockState(wall.east()).getValue(HolidayDecoration.FACING) == Direction.EAST,
                "A wreath hangs outward on a wall");
            level.removeBlock(wall, false);
            test.assertTrue(level.getBlockState(wall.east()).isAir(), "A wreath comes off when its wall is removed");
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static void bulkAndCratedFreight(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos track = test.absolutePos(new BlockPos(0, 158, 0));
        piece(level, track, TrackGeometry.Kind.STRAIGHT_12, 0, true);
        var flatcar = vehicle(level, TrainVehicle.Kind.FLATCAR, track.south(2));
        var gondola = vehicle(level, TrainVehicle.Kind.GONDOLA, track.south(6));
        var longFlatcar = vehicle(level, TrainVehicle.Kind.LONG_FLATCAR, track.south(10));
        for (var car : List.of(flatcar, gondola, longFlatcar)) {
            car.cargo.setItem(0, new ItemStack(Items.IRON_INGOT, 20));
            car.cargo.setItem(1, new ItemStack(Items.WHEAT_SEEDS, 32));
            car.cargo.setItem(2, new ItemStack(Items.IRON_INGOT, 20));
            car.cargo.setItem(3, new ItemStack(Items.PAPER, 4));
            car.cargo.setItem(4, new ItemStack(Items.BRICK, 3));
            var crates = car.freightLoad();
            test.assertTrue(crates.crateCount() == 3 && crates.crateItems().equals(List.of(
                Identifier.withDefaultNamespace("iron_ingot"), Identifier.withDefaultNamespace("wheat_seeds"),
                Identifier.withDefaultNamespace("paper"))), "Crates display the three most numerous item types across slots");
            for (int crate = 0; crate < 3; crate++) {
                test.assertTrue(FreightModels.crateItemIndex(crates, crate) == crate,
                    "Each crate displays a different one of the three cargo labels");
            }
            car.updateDataBeforeSync();
            test.assertTrue(car.cargoSummary().items().isEmpty(), "Four types suppress the cargo summary");
            car.cargo.removeItemNoUpdate(4);
            car.updateDataBeforeSync();
            test.assertTrue(car.cargoSummary().items().equals(List.of(new CargoSummary.Entry(Items.IRON_INGOT, 40),
                new CargoSummary.Entry(Items.WHEAT_SEEDS, 32), new CargoSummary.Entry(Items.PAPER, 4))),
                "Three types publish full quantities, adding stacks of the same type across slots");
            car.cargo.clearContent();
            car.cargo.setItem(0, new ItemStack(Trainmod.SLEIGH.get().asItem()));
            car.cargo.setItem(1, new ItemStack(Trainmod.WREATH.get().asItem(), 4));
            car.cargo.setItem(2, new ItemStack(Trainmod.WREATH_CRATE.get().asItem()));
            car.cargo.setItem(3, new ItemStack(Trainmod.PRESENT.get().asItem(), 2));
            var festive = car.freightLoad();
            test.assertTrue(festive.sleigh() && festive.wreathCrates() == 2 && festive.presents() == 2,
                "Sleighs, packed and loose wreaths, and presents can ride in the same car");
            car.cargo.clearContent();
        }
        var bore = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.TUNNEL_BORE).get(), level,
            TrainVehicle.Kind.TUNNEL_BORE);
        bore.cargo.setItem(0, new ItemStack(Items.COBBLESTONE, 64));
        bore.overflow.setItem(0, new ItemStack(Items.COBBLESTONE, 23));
        bore.supplies.setItem(TrainVehicle.RAIL_SUPPLY, new ItemStack(Trainmod.RAIL.get(), 5));
        bore.updateDataBeforeSync();
        test.assertTrue(bore.cargoSummary().items().equals(List.of(new CargoSummary.Entry(Items.COBBLESTONE, 87),
            new CargoSummary.Entry(Trainmod.RAIL.get(), 5))), "All three of a work car's inventories feed the same summary");
        for (int slot = 0; slot < 9; slot++) gondola.cargo.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
        gondola.cargo.setItem(9, new ItemStack(Items.DIRT, 64));
        test.assertTrue(gondola.freightLoad().bulk() == FreightLoad.Bulk.COBBLESTONE && gondola.freightLoad().fillPercent() == 34,
            "Predominant cobblestone fills the gondola by its occupied volume");
        for (int slot = 0; slot < 27; slot++) gondola.cargo.setItem(slot, new ItemStack(Items.DIRT, 64));
        test.assertTrue(gondola.freightLoad().bulk() == FreightLoad.Bulk.DIRT && gondola.freightLoad().fillPercent() == 100,
            "Replacing the cobblestone with dirt updates the texture and fill level");
        gondola.cargo.clearContent();
        flatcar.cargo.setItem(0, new ItemStack(Items.DIRT, 64));
        test.assertTrue(flatcar.freightLoad().bulk() == FreightLoad.Bulk.NONE && flatcar.freightLoad().crateCount() == 1,
            "Flatcars carry dirt in crates");

        for (int slot = 0; slot < 12; slot++) gondola.cargo.setItem(slot, new ItemStack(Items.OAK_LOG, 64));
        for (int slot = 12; slot < 18; slot++) gondola.cargo.setItem(slot, new ItemStack(Items.SPRUCE_LOG, 64));
        for (int slot = 18; slot < 21; slot++) gondola.cargo.setItem(slot, new ItemStack(Items.BIRCH_LOG, 64));
        gondola.cargo.setItem(21, new ItemStack(Items.STRIPPED_BIRCH_WOOD, 32));
        var lumber = gondola.freightLoad();
        test.assertTrue(lumber.timber().size() == 3 && lumber.timber().get(0).count() == 7
            && lumber.timber().get(1).count() == 3 && lumber.timber().get(2).count() == 2,
            "Log bundles show three species in proportion to their quantities and group stripped wood with its species");
        var payload = io.netty.buffer.Unpooled.buffer();
        try {
            FreightLoad.STREAM_CODEC.encode(payload, lumber);
            test.assertTrue(FreightLoad.STREAM_CODEC.decode(payload).equals(lumber) && !payload.isReadable(),
                "The mixed timber descriptor round-trips for clients");
        } finally {
            payload.release();
        }
        gondola.cargo.setItem(22, new ItemStack(Items.CHERRY_LOG, 64));
        test.assertTrue(gondola.freightLoad().timber().isEmpty() && gondola.freightLoad().crateCount() > 0,
            "A fourth wood type switches the mixed load to crates");
        gondola.cargo.clearContent();
        test.assertTrue(gondola.freightLoad().equals(FreightLoad.EMPTY), "Unloading clears the synchronized freight display");

        var player = test.makeMockServerPlayerInLevel();
        try {
            player.setPos(longFlatcar.position().add(1, 0, 0));
            longFlatcar.cargo.setItem(35, new ItemStack(Items.IRON_INGOT, 5));
            player.setShiftKeyDown(true);
            longFlatcar.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.4, 0.4, 0));
            test.assertTrue(player.containerMenu.getType() == net.minecraft.world.inventory.MenuType.GENERIC_9x4
                && player.containerMenu.getSlot(35).getItem().getCount() == 5 && longFlatcar.freightLoad().crateCount() == 1,
                "The long flatcar opens four rows and displays cargo from the last slot");
        } finally {
            level.getServer().getPlayerList().remove(player);
            longFlatcar.discard();
        }
        test.succeed();
    }

    private static void visibleFreightAndDoors(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(0, 272, 0));
        piece(level, root, TrackGeometry.Kind.STRAIGHT_12, 0, true);
        var flat = vehicle(level, TrainVehicle.Kind.FLATCAR, root.south(2));
        var gondola = vehicle(level, TrainVehicle.Kind.GONDOLA, root.south(5));
        var boxcar = vehicle(level, TrainVehicle.Kind.BOXCAR, root.south(9));
        for (var car : List.of(flat, gondola)) {
            car.cargo.setItem(0, new ItemStack(Items.RAIL, 1));
            test.assertTrue(car.freightLoad().track().rails() == 1, "A small rail load shows one piece");
            var kit = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT_3).get();
            for (int slot = 0; slot < 26; slot++) car.cargo.setItem(slot, new ItemStack(kit, new ItemStack(kit).getMaxStackSize()));
            test.assertTrue(car.freightLoad().track().rails() == 12, "A near-full rail load grows to several strapped layers");
            car.cargo.setItem(26, new ItemStack(Items.GRAVEL, 64));
            test.assertTrue(car.freightLoad().track().rails() == 12, "The rail display remains visible with a minority of gravel");
            for (int slot = 0; slot < 18; slot++) car.cargo.setItem(slot, new ItemStack(Trainmod.RAIL.get(), 64));
            for (int slot = 18; slot < 24; slot++) car.cargo.setItem(slot, new ItemStack(Trainmod.TIE_BUNDLE.get(), 64));
            for (int slot = 24; slot < 27; slot++) car.cargo.setItem(slot, new ItemStack(Items.DIRT, 64));
            test.assertTrue(car.freightLoad().track().equals(new FreightLoad.Track(8, 3)),
                "Rail stock and tie bundles are displayed in proportion when track materials form the majority");
        }
        for (int slot = 0; slot < 27; slot++) gondola.cargo.setItem(slot, new ItemStack(Items.GRAVEL, 64));
        test.assertTrue(gondola.gravelFill() == 1, "A full gondola renders a full gravel load");
        gondola.cargo.clearContent();
        test.assertTrue(gondola.gravelFill() == 0, "Unloading clears the gravel surface");

        var kit = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT_12).get();
        var output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
            net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
        output.list("Cargo", ItemStack.OPTIONAL_CODEC).add(new ItemStack(kit, 64));
        gondola.readAdditionalSaveData(net.minecraft.world.level.storage.TagValueInput.create(
            net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        test.assertTrue(gondola.cargo.getItem(0).getCount() == 64 && gondola.cargo.getItem(0).getMaxStackSize() == 5,
            "An old oversized freight stack survives loading with the new limit");

        var player = test.makeMockPlayer(net.minecraft.world.level.GameType.CREATIVE);
        double side = boxcar.kind.width * 0.49;
        boxcar.interact(player, InteractionHand.MAIN_HAND, new Vec3(side, 0.7, 0));
        test.assertTrue(boxcar.doorOpen(true) && !boxcar.doorOpen(false), "The clicked boxcar door slides open separately");
        test.assertTrue(boxcar.doorProgress(true, 0) == 0 && boxcar.doorProgress(true, 2.5f) == 0.5f
            && boxcar.doorProgress(false, 5) == 0, "Only the selected door animates");
        var leftDoor = VehicleHitboxes.of(boxcar.kind).controls().stream()
            .filter(target -> target.component() == VehicleHitboxes.Component.LEFT_DOOR).findFirst().orElseThrow();
        double shift = VehicleModels.OPEN_DOOR_SHIFT * boxcar.kind.length / 40;
        test.assertTrue(Math.abs(VehicleHitboxes.bounds(boxcar, leftDoor, 2.5f).getCenter().z - shift / 2) < 0.001,
            "The interaction box follows the door mid-slide");
        test.runAfterDelay(6, () -> {
            boxcar.interact(player, InteractionHand.MAIN_HAND, new Vec3(side, 0.7, shift));
            test.assertTrue(!boxcar.doorOpen(true) && boxcar.doorProgress(true, 0) == 1
                && boxcar.doorProgress(true, 2.5f) == 0.5f && boxcar.doorProgress(true, 5) == 0,
                "Clicking the open door animates it back to its closed position");
            test.succeed();
        });
    }

    private static void freightRidersAndBrakes(GameTestHelper test) {
        var level = test.getLevel();
        ServerPlayer front = test.makeMockServerPlayerInLevel();
        ServerPlayer rear = test.makeMockServerPlayerInLevel();
        try {
            for (var kind : List.of(TrainVehicle.Kind.BOXCAR, TrainVehicle.Kind.GONDOLA)) {
                BlockPos root = test.absolutePos(new BlockPos(0, kind == TrainVehicle.Kind.BOXCAR ? 127 : 132, 0));
                piece(level, root, TrackGeometry.Kind.STRAIGHT_8, 0, true);
                var car = vehicle(level, kind, root.south(3));
                if (kind == TrainVehicle.Kind.GONDOLA) {
                    var inside = VehicleHitboxes.pick(car, new Vec3(0, 2, 0), Vec3.ZERO);
                    test.assertTrue(inside != null && inside.point().y < 0.5,
                        "Aiming through the open gondola top finds its deck");
                    var wheel = VehicleHitboxes.of(kind).controls().stream()
                        .filter(target -> target.component() == VehicleHitboxes.Component.HANDBRAKE)
                        .findFirst().orElseThrow().box().getCenter();
                    var brake = VehicleHitboxes.pick(car, wheel.add(0.32, 0.7, -1.6), wheel);
                    test.assertTrue(brake != null && brake.component() == VehicleHitboxes.Component.HANDBRAKE,
                        "The brake wheel can be picked from the rear quarter");
                }
                car.cargo.setItem(0, new ItemStack(Items.COAL, 2));
                front.setPos(car.position().add(0, 0, 1));
                rear.setPos(car.position().add(0, 0, -1));
                car.interact(front, InteractionHand.MAIN_HAND, Vec3.ZERO);
                test.assertTrue(front.containerMenu == front.inventoryMenu, "Ordinary right-click leaves freight cargo closed");
                front.setShiftKeyDown(true);
                car.interact(front, InteractionHand.MAIN_HAND, Vec3.ZERO);
                test.assertTrue(front.containerMenu != front.inventoryMenu, "Shift-right-click opens freight cargo");
                front.closeContainer();
                front.setShiftKeyDown(true);
                rear.setShiftKeyDown(true);
                front.attack(car);
                rear.attack(car);
                front.rideTick();
                rear.rideTick();
                test.assertTrue(front.getVehicle() == car && rear.getVehicle() == car && car.getControllingPassenger() == null,
                    "Both passengers stay aboard and neither drives the freight car");
                test.assertTrue(car.getPassengerAttachmentPoint(front, front.getDimensions(front.getPose()), 1).z > 0
                    && car.getPassengerAttachmentPoint(rear, rear.getDimensions(rear.getPose()), 1).z < 0,
                    "The clicked ends select opposite seats");
                double initial = car.getZ();
                car.push(0, 0, 0.08);
                for (int i = 0; i < 8; i++) car.tick();
                test.assertTrue(car.getZ() > initial + 0.35 && car.cargo.countItem(Items.COAL) == 2,
                    "Pushing makes a loaded car coast with both passengers onboard");
                front.setShiftKeyDown(true);
                front.rideTick();
                rear.setShiftKeyDown(true);
                rear.rideTick();
                front.setShiftKeyDown(false);
                rear.setShiftKeyDown(false);
                for (int i = 0; i < 60; i++) {
                    front.baseTick();
                    rear.baseTick();
                }
                car.discard();
            }
        } finally {
            level.getServer().getPlayerList().remove(front);
            level.getServer().getPlayerList().remove(rear);
        }
        test.succeed();
    }

    private static void boreDrivesAndLaysRail(GameTestHelper test) {
        var level = test.getLevel();
        var driver = test.makeMockServerPlayerInLevel();
        GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
        try {
            for (boolean diagonal : new boolean[]{false, true}) {
                BlockPos root = test.absolutePos(new BlockPos(0, diagonal ? 248 : 230, 0));
                int dx = diagonal ? 1 : 0;
                int heading = diagonal ? 14 : 0;
                for (int z = 0; z <= 19; z++) {
                    for (int x = -2; x <= 2; x++) {
                        var ground = root.offset(z * dx + x, -1, z);
                        level.getChunkAt(ground);
                        level.setBlockAndUpdate(ground, Blocks.STONE.defaultBlockState());
                    }
                }
                var kit = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT_6).get();
                driver.setYRot(diagonal ? -45 : 0);
                driver.setPos(TrackGeometry.origin(root).add(-dx, 1, -1));
                driver.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(kit));
                kit.useOn(useAt(driver, root.below(), 0.5, 1, 0.5));
                test.assertTrue(level.getBlockState(root).getValue(TrackBlock.ROTATION) == heading,
                    "A regular six-block straight kit places facing along the cardinal or diagonal approach");
                for (BlockPos cell : TrackGeometry.Kind.STRAIGHT_6.shape(heading, true).cells()) {
                    BlockPos rail = root.offset(cell);
                    level.setBlockAndUpdate(rail, level.getBlockState(rail).setValue(TrackBlock.CONDITION, TrackBlock.Condition.BALLASTED));
                }
                for (int z = 6; z <= 12; z++) {
                    for (int x = -2; x <= 2; x++) {
                        for (int y = 0; y < 4; y++) {
                            level.setBlockAndUpdate(root.offset(dx * z + x, y, z), Blocks.STONE.defaultBlockState());
                        }
                    }
                }
                BlockPos start = root.offset(dx * 2, 0, 2);
                test.assertTrue(at(level, start) != null,
                    "The placed starter kit is complete at " + start.toShortString() + ", diagonal=" + diagonal
                        + ", track=" + level.getBlockState(start));
                var bore = vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, start);
                bore.supplies.setItem(TrainVehicle.RAIL_SUPPLY, new ItemStack(Trainmod.RAIL.get(), 24));
                bore.supplies.setItem(TrainVehicle.TIE_SUPPLY, new ItemStack(Trainmod.TIE_BUNDLE.get(), 12));
                driver.setPos(bore.position().add(0, 1, 0));
                test.assertTrue(driver.startRiding(bore), "Board the bore to drive it along the new test track");
                var beforeFuel = bore.position();
                bore.receiveControls(driver, TrainControls.FORWARD);
                bore.tick();
                test.assertTrue(bore.position().equals(beforeFuel), "The bore cannot drive on empty");
                bore.supplies.setItem(TrainVehicle.BORE_FUEL_SLOT, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
                var firstRail = root.offset(dx * 6, 0, 6);
                boolean cutAhead = false, laidAtCenter = false, tiresUsed = false, cutterOpened = false;
                for (int tick = 0; tick < 95; tick++) {
                    bore.receiveControls(driver, (byte) (TrainControls.FORWARD | TrainControls.WORK));
                    bore.tick();
                    if (tick == 0) test.assertTrue(!bore.boreCutting(), "The cutter stays folded when crossing laid track");
                    if (!RailNetwork.isRail(level.getBlockState(firstRail))) {
                        cutAhead |= level.getBlockState(firstRail).isAir();
                        cutterOpened |= cutAhead && bore.boreCutting();
                    } else if (!laidAtCenter) {
                        laidAtCenter = true;
                        test.assertTrue(bore.position().subtract(TrackGeometry.origin(firstRail)).horizontalDistance() < 0.57
                            && bore.supplies.getItem(TrainVehicle.RAIL_SUPPLY).getCount() == 22
                            && bore.supplies.getItem(TrainVehicle.TIE_SUPPLY).getCount() == 11,
                            "The first track is fed near the center using two rails and one tie bundle");
                    }
                    tiresUsed |= BoreDrive.tireExtension(level, bore.cursor()) > 0;
                }
                test.assertTrue(cutAhead && laidAtCenter && tiresUsed && cutterOpened,
                    "The nose cuts ahead, the tires support the bore, and the center lays rail"
                        + " (diagonal=" + diagonal + ", cut=" + cutAhead + ", laid=" + laidAtCenter
                        + ", tires=" + tiresUsed + ", cutter=" + cutterOpened + ", travel=" + (bore.getZ() - root.getZ())
                        + ", status=" + overlayMessages(driver) + ")");
                for (int z = 6; z <= 11; z++) {
                    var cell = root.offset(dx * z, 0, z);
                    test.assertTrue(level.getBlockState(cell).is(Trainmod.TRACK.get(TrackGeometry.Kind.UNBALLASTED_STRAIGHT).get())
                        && RailNetwork.railAt(level, cell) != null
                        && level.getBlockState(cell).getValue(TrackBlock.ROTATION) == heading
                        && level.getBlockState(cell.below()).is(Blocks.STONE)
                        && level.getBlockState(cell.above()).isAir(),
                        "The bore lays aligned rail through successive solid slices, diagonal=" + diagonal
                            + ", cell=" + z + ", bore=" + (bore.getZ() - root.getZ()));
                }
                test.assertTrue(bore.getZ() > root.getZ() + 10 && bore.cargo.countItem(Items.COBBLESTONE) >= 60,
                    "The bore advances beyond the starter kit and collects the excavated blocks");
                var regulator = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.BALLAST_CAR).get(), level,
                    TrainVehicle.Kind.BALLAST_CAR);
                regulator.cargo.setItem(0, new ItemStack(Items.GRAVEL, 2));
                regulator.regulate(level, driver, firstRail.below());
                var finished = at(level, firstRail);
                test.assertTrue(regulator.ballastMode() == TrainVehicle.BallastMode.TRACK_ONLY
                    && regulator.cargo.countItem(Items.GRAVEL) == 1 && regulator.ballastRemainder() == 7 && finished != null
                    && level.getBlockState(firstRail).is(Trainmod.TRACK.get(TrackGeometry.Kind.STRAIGHT).get())
                    && level.getBlockState(firstRail).getValue(TrackBlock.ROTATION) == heading
                    && level.getBlockState(firstRail.below()).is(Blocks.STONE)
                    && RailNetwork.next(level, finished.rail(), true) != null,
                    "The default regulator spends one eighth of a gravel on the ties and preserves the foundation and connection");
                for (int z = 0; z <= 19; z++) {
                    for (int x = -2; x <= 2; x++) {
                        level.setBlockAndUpdate(root.offset(z * dx + x, TrackWork.BORE_CUT_HEIGHT, z), Blocks.STONE.defaultBlockState());
                    }
                }
                driver.stopRiding();
                var standing = driver.getLocalBoundsForPose(Pose.STANDING).move(driver.position());
                test.assertTrue(driver.getY() <= root.getY() + 1 && level.noCollision(driver, standing),
                    "The bore dismounts at a clear, low exit under a four-block tunnel roof");
                test.assertTrue(bore.getBoundingBox().getYsize() < bore.stockHeight(),
                    "The bore's physical bounds follow the body within its rail clearance");
                bore.tick();
                test.assertTrue(!bore.boreCutting(), "The cutter folds when the operator leaves the seat");
                bore.discard();
                for (int tick = 0; tick < 60; tick++) driver.baseTick();
            }
            BlockPos testOrigin = test.absolutePos(BlockPos.ZERO);
            var chunk = ChunkPos.containing(testOrigin);
            // Leave enough loaded space ahead of the starter for the bore's clearance samples.
            BlockPos starter = new BlockPos(chunk.getMinBlockX() + 8, testOrigin.getY() + 269, chunk.getMinBlockZ() + 4);
            straight(level, starter, 0);
            driver.setPos(TrackGeometry.origin(starter).add(1, 0, 0));
            driver.setYRot(0);
            driver.setYHeadRot(0);
            driver.setXRot(0);
            var boreItem = Trainmod.VEHICLE_ITEMS.get(TrainVehicle.Kind.TUNNEL_BORE).get();
            driver.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(boreItem));
            test.assertTrue(boreItem.useOn(useAt(driver, starter, 0.5, TrackGeometry.RAIL_HEIGHT, 0.5))
                == net.minecraft.world.InteractionResult.SUCCESS, "A bore can be placed on a single starter rail over a gap");
            var bore = level.getEntitiesOfClass(TrainVehicle.class, new net.minecraft.world.phys.AABB(starter).inflate(4))
                .stream().filter(vehicle -> vehicle.kind == TrainVehicle.Kind.TUNNEL_BORE).findFirst().orElseThrow();
            test.assertTrue(bore.getZ() > starter.getZ() + 1 && BoreDrive.onRearRails(level, bore.cursor())
                && BoreDrive.tireExtension(level, bore.cursor()) > 0, "The rear truck starts on the rail and the front tires deploy");
            driver.setPos(bore.position());
            bore.supplies.setItem(TrainVehicle.BORE_FUEL_SLOT, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
            test.assertTrue(driver.startRiding(bore), "The driver boards the bore on its short starter");
            for (int tick = 0; tick < 35; tick++) {
                bore.receiveControls(driver, TrainControls.FORWARD);
                bore.tick();
            }
            double stop = starter.getZ() + 1 - VehicleModels.boreInnerRearAxle();
            test.assertTrue(Math.abs(bore.getZ() - stop) < 0.001, "The bore stops before its rear truck leaves the rail");
            for (int tick = 0; tick < 35; tick++) {
                bore.receiveControls(driver, TrainControls.REVERSE);
                bore.tick();
            }
            double reverseStop = starter.getZ() - VehicleModels.rearAxle(bore.kind);
            test.assertTrue(Math.abs(bore.getZ() - reverseStop) < 0.001, "The bore can reverse with its center still past the rail end");
            driver.stopRiding();
            bore.discard();
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    private static void boreClearsFallingBlocks(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(10, 32, 10));
        for (int row = -4; row <= 4; row++) {
            straight(level, root.south(row), 0);
            for (int side = -4; side <= 4; side++) {
                level.setBlockAndUpdate(root.offset(side, -1, row), Blocks.STONE.defaultBlockState());
            }
        }
        var bore = vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, root);
        var driver = test.makeMockServerPlayerInLevel();
        driver.setPos(bore.position());
        bore.supplies.setItem(TrainVehicle.BORE_FUEL_SLOT, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        test.assertTrue(driver.startRiding(bore), "Board the bore with excavation off");
        BlockPos side = root.east();
        dropBlock(level, side.above(6), Blocks.SAND);
        test.startSequence().thenWaitUntil(() -> test.assertTrue(level.getBlockState(side).is(Blocks.SAND),
            "Falling sand lands normally beside a bore with work disabled")).thenExecute(() -> {
                level.setBlockAndUpdate(side, Blocks.AIR.defaultBlockState());
                bore.receiveControls(driver, TrainControls.WORK);
            }).thenExecuteAfter(2, () -> {
                test.assertTrue(bore.clearsFallingBlocks(), "The operator enabled excavation");
                dropBlock(level, side.above(6), Blocks.SAND);
                dropBlock(level, root.west().above(6), Blocks.RED_SAND);
                dropBlock(level, side.north(2).above(6), Blocks.GRAVEL);
                dropBlock(level, root.west().south(2).above(6), Blocks.CONCRETE_POWDER.white());
                var fastAnvil = dropBlock(level, side.south(2).above(6), Blocks.ANVIL);
                fastAnvil.setDeltaMovement(new Vec3(0, -8, 0));
                dropBlock(level, root.east(4).above(6), Blocks.GRAVEL);
                BlockPos roof = root.west().north(2).above(4);
                level.setBlockAndUpdate(roof, Blocks.STONE.defaultBlockState());
                dropBlock(level, roof.above(2), Blocks.GRAVEL);
            }).thenWaitUntil(() -> {
                test.assertTrue(level.getBlockState(root.east(4)).is(Blocks.GRAVEL), "Gravel outside the cutter area lands normally");
                test.assertTrue(level.getBlockState(root.west().north(2).above(5)).is(Blocks.GRAVEL),
                    "An intact ceiling stops the gravel before it enters the bore's clearance area");
                for (var landing : List.of(side, root.west(), side.north(2), root.west().south(2), side.south(2))) {
                    test.assertTrue(level.getBlockState(landing).isAir(), "The active bore clears falling material at " + landing);
                }
                test.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(root).inflate(5)).isEmpty(),
                    "Cleared falling blocks leave no item drops");
            }).thenExecute(() -> {
                bore.discard();
                level.getServer().getPlayerList().remove(driver);
            }).thenSucceed();
    }

    private static FallingBlockEntity dropBlock(ServerLevel level, BlockPos pos, Block block) {
        var state = block.defaultBlockState();
        level.setBlockAndUpdate(pos, state);
        return FallingBlockEntity.fall(level, pos, state);
    }

    private static void creativeBore(GameTestHelper test) {
        ServerLevel level = test.getLevel();
        BlockPos start = test.absolutePos(new BlockPos(0, 276, 0));
        for (int x = -12; x <= 0; x++) {
            for (int z = -1; z <= 1; z++) {
                level.setBlockAndUpdate(start.offset(x, -1, z), Blocks.GRASS_BLOCK.defaultBlockState());
                level.setBlockAndUpdate(start.offset(x, -2, z), Blocks.DIRT.defaultBlockState());
            }
        }
        for (int x = 0; x <= 4; x++) straight(level, start.west(x), 4);
        var bore = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.TUNNEL_BORE).get(), level, TrainVehicle.Kind.TUNNEL_BORE);
        bore.moveToRail(RailNetwork.locate(level, start.west(2), TrackGeometry.origin(start.west(2)), new Vec3(-1, 0, 0)));
        level.addFreshEntity(bore);
        var rail = Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT).get();
        bore.cargo.setItem(0, new ItemStack(rail, 64));
        ServerPlayer driver = test.makeMockServerPlayerInLevel();
        GameType.CREATIVE.updatePlayerAbilities(driver.getAbilities());
        try {
            driver.setPos(bore.position());
            driver.setShiftKeyDown(true);
            bore.interact(driver, InteractionHand.MAIN_HAND, Vec3.ZERO);
            test.assertTrue(driver.containerMenu instanceof net.minecraft.world.inventory.ChestMenu menu
                && menu.getContainer() == bore.supplies, "Sneak-using the bore opens its supplies directly");
            driver.closeContainer();
            driver.setShiftKeyDown(false);
            bore.supplies.setItem(TrainVehicle.BORE_FUEL_SLOT, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
            test.assertTrue(driver.startRiding(bore), "The driver boards the bore");
            bore.receiveControls(driver, TrainControls.WORK);
            bore.tick();
            for (int tick = 0; tick < 48; tick++) {
                bore.receiveControls(driver, TrainControls.FORWARD);
                bore.tick();
            }
            BlockPos firstNewRail = start.west(5);
            test.assertTrue(RailNetwork.railAt(level, firstNewRail) != null
                && RailNetwork.railAt(level, firstNewRail.west()) != null
                && level.getBlockState(firstNewRail).is(Trainmod.TRACK.get(TrackGeometry.Kind.UNBALLASTED_STRAIGHT).get())
                && level.getBlockState(firstNewRail.below()).is(Blocks.GRASS_BLOCK)
                && level.getBlockState(firstNewRail.below(2)).is(Blocks.DIRT),
                "The creative driver can lay rail on a westbound, grass-covered flatland with empty supply slots");
            test.assertTrue(bore.supplies.getItem(TrainVehicle.BORE_FUEL_SLOT).is(Items.BUCKET)
                && bore.cargo.getItem(0).is(rail) && bore.cargo.getItem(0).getCount() == 64,
                "Creative track laying burns diesel and leaves the rail in cargo");
        } finally {
            driver.stopRiding();
            bore.discard();
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    private static void turnoutRedstone(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(0, 30, 0));
        piece(level, root, TrackGeometry.Kind.WYE, 0, true);
        BlockPos stand = root.west();
        level.setBlockAndUpdate(stand.below(), Blocks.STONE.defaultBlockState());
        straight(level, root.north(), 0);
        var listener = test.makeMockServerPlayerInLevel();
        listener.setPos(Vec3.atBottomCenterOf(stand.west(2)));
        var standBlock = Trainmod.STAND.get();
        var motor = org.ja4.trainmod.api.TracksideEquipment.SWITCH_MOTOR;
        var type = net.minecraft.resources.Identifier.fromNamespaceAndPath("trainmod_test", "test_motor");
        var kit = new ItemStack(standBlock);
        test.assertTrue(EquipmentTypes.DEFAULT.equals(kit.get(Trainmod.SWITCH_MOTOR_TYPE.get())),
            "The standard switch stand has its type component");
        kit.set(Trainmod.SWITCH_MOTOR_TYPE.get(), type);
        listener.setItemInHand(InteractionHand.MAIN_HAND, kit);
        test.assertTrue(kit.useOn(useAt(listener, stand.below(), 0.5, 1, 0.5)).consumesAction(), "The typed stand kit places");
        var placed = level.getBlockState(stand);
        var label = (SwitchStand) level.getBlockEntity(stand);
        var drops = standBlock.getDrops(placed, new net.minecraft.world.level.storage.loot.LootParams.Builder(level)
            .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.ORIGIN, Vec3.atCenterOf(stand))
            .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.TOOL, ItemStack.EMPTY)
            .withParameter(net.minecraft.world.level.storage.loot.parameters.LootContextParams.BLOCK_ENTITY, label));
        test.assertTrue(motor.type(level, stand).orElseThrow().equals(type)
            && motor.type(standBlock.getCloneItemStack(level, stand, placed, false)).orElseThrow().equals(type)
            && motor.type(drops.getFirst()).orElseThrow().equals(type)
            && label.saveWithoutMetadata(level.registryAccess()).getStringOr("EquipmentType", "").equals(type.toString()),
            "A switch stand preserves its type on placement, pick, drop, and save");
        listener.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        test.assertTrue(RailNetwork.railAt(level, root).end(true).x > root.getX(), "Unpowered wye selects left");

        test.onEachTick(() -> {
            if (test.getTick() < 10 || test.getTick() >= 34) return;
            var state = level.getBlockState(stand);
            boolean output = state.getValue(BlockStateProperties.POWERED);
            boolean points = level.getBlockState(root).getValue(BlockStateProperties.POWERED);
            test.assertTrue(output == points && (state.getValue(RailwayBlocks.Stand.TARGET) == RailwayBlocks.RouteTarget.RIGHT) == points,
                "The stand output, turnout position, and indicator change on the same tick");
            test.assertTrue(level.getSignal(stand, Direction.WEST) == (points ? 15 : 0),
                "Neighbors receive the new redstone signal at the start of the throw");
        });
        test.runAtTickTime(10, () -> {
            vehicle(level, TrainVehicle.Kind.BOXCAR, root);
            test.useBlock(test.relativePos(stand));
        });
        test.runAtTickTime(24, () -> {
            var state = level.getBlockState(stand);
            test.assertTrue(RailNetwork.railAt(level, root).route() == 0 && !state.getValue(BlockStateProperties.POWERED)
                && state.getValue(RailwayBlocks.Stand.PENDING), "An occupied turnout queues both the throw and the stand output");
            test.assertTrue(state.getValue(RailwayBlocks.Stand.TARGET) == RailwayBlocks.RouteTarget.LEFT,
                "The stand indicates the actual locked route");
            test.assertTrue(standSounds(listener, stand).isEmpty(), "A queued throw stays quiet while the points are locked");
            level.getEntitiesOfClass(TrainVehicle.class, new net.minecraft.world.phys.AABB(root).inflate(2))
                .forEach(net.minecraft.world.entity.Entity::discard);
        });
        test.runAtTickTime(31, () -> {
            var state = level.getBlockState(stand);
            test.assertTrue(RailNetwork.railAt(level, root).route() == 1 && !state.getValue(RailwayBlocks.Stand.PENDING),
                "The pending throw completes after the car clears");
            test.assertTrue(state.getValue(RailwayBlocks.Stand.TARGET) == RailwayBlocks.RouteTarget.RIGHT,
                "The stand turns to the right-hand arrow");
            test.assertTrue(standSounds(listener, stand).equals(List.of(SoundEvents.PISTON_EXTEND)),
                "Clearing the points plays one piston sound at the stand");
            test.useBlock(test.relativePos(stand));
            test.assertTrue(RailNetwork.railAt(level, root).route() == 1
                && level.getBlockState(stand).getValue(RailwayBlocks.Stand.PENDING),
                "The click queues the return throw for the stand tick");
        });
        test.runAtTickTime(33, () -> {
            test.assertTrue(RailNetwork.railAt(level, root).route() == 0
                && level.getSignal(stand, Direction.WEST) == 0
                && level.getBlockState(stand).getValue(RailwayBlocks.Stand.TARGET) == RailwayBlocks.RouteTarget.LEFT,
                "The stand tick removes power and starts the return throw");
            test.assertTrue(standSounds(listener, stand).equals(List.of(SoundEvents.PISTON_EXTEND, SoundEvents.PISTON_CONTRACT)),
                "Throwing the stand back plays one piston retraction sound");
        });
        test.runAtTickTime(34, () -> level.setBlockAndUpdate(root.east(), Blocks.REDSTONE_BLOCK.defaultBlockState()));
        test.runAtTickTime(37, () -> {
            var state = level.getBlockState(stand);
            test.assertTrue(RailNetwork.railAt(level, root).route() == 1
                && state.getValue(RailwayBlocks.Stand.TARGET) == RailwayBlocks.RouteTarget.RIGHT
                && level.getSignal(stand, Direction.WEST) == 0,
                "The indicator follows external power without feeding the circuit");
            test.assertTrue(standSounds(listener, stand).equals(
                List.of(SoundEvents.PISTON_EXTEND, SoundEvents.PISTON_CONTRACT, SoundEvents.PISTON_EXTEND)),
                "A redstone throw also plays one piston sound at the stand");
            level.getServer().getPlayerList().remove(listener);
            test.succeed();
        });
    }

    private static List<SoundEvent> standSounds(ServerPlayer listener, BlockPos stand) {
        var connection = listener.connection.getConnection();
        connection.flushChannel();
        var channel = (io.netty.channel.embedded.EmbeddedChannel) connection.channel();
        channel.runPendingTasks();
        Vec3 center = Vec3.atCenterOf(stand);
        return channel.outboundMessages().stream().filter(ClientboundSoundPacket.class::isInstance)
            .map(ClientboundSoundPacket.class::cast)
            .filter(packet -> center.distanceToSqr(packet.getX(), packet.getY(), packet.getZ()) < 0.75)
            .map(packet -> packet.getSound().value())
            .filter(sound -> sound == SoundEvents.PISTON_EXTEND || sound == SoundEvents.PISTON_CONTRACT).toList();
    }

    private static void coupledMovement(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos anchor = test.absolutePos(new BlockPos(0, 45, 0));
        int chunkX = Math.floorDiv(anchor.getX(), 16);
        int chunkZ = Math.floorDiv(anchor.getZ(), 16);
        BlockPos start = new BlockPos(chunkX * 16 + 8, anchor.getY(), chunkZ * 16 + 1);
        level.setChunkForced(chunkX, chunkZ, true);
        int quiet = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE;
        for (int i = 0; i < 6; i++) {
            level.setBlockAndUpdate(start.south(i).below(), Blocks.STONE.defaultBlockState());
            level.setBlock(start.south(i), Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.NORTH_SOUTH), quiet);
        }
        for (int i = 6; i <= 13; i++) {
            straight(level, start.south(i), 0);
        }
        var engine = vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, start.south(5));
        engine.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        var car = vehicle(level, TrainVehicle.Kind.BOXCAR, start.south());
        ServerPlayer driver = test.makeMockServerPlayerInLevel();
        driver.setPos(engine.position().add(1, 1, 0));
        driver.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.COUPLER.get()));
        engine.interact(driver, InteractionHand.MAIN_HAND, new Vec3(0, 0, -1));
        car.interact(driver, InteractionHand.MAIN_HAND, new Vec3(0, 0, 1));
        double contact = (engine.kind.length + car.kind.length) / 2.0;
        test.assertTrue(Math.abs(engine.getZ() - car.getZ() - contact) < 0.001,
            "Connecting the cars closes the gap between their couplers");
        driver.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        engine.interact(driver, InteractionHand.MAIN_HAND, Vec3.ZERO);
        test.assertTrue(engine.getFirstPassenger() == driver, "The locomotive can be ridden");
        raiseThrottle(engine, driver, TrainControls.SPEED_STEPS);
        test.assertTrue(!engine.isClientAuthoritative(), "Cab movement remains server-controlled");
        test.assertTrue(Math.abs(engine.getBoundingBox().getXsize() - 0.90) < 0.001
            && engine.getBoundingBox().getZsize() > 3, "The RS3 uses the freight loading gauge");
        byte[] controls = {TrainControls.FORWARD};
        test.onEachTick(() -> engine.receiveControls(driver, controls[0]));
        test.startSequence()
            .thenWaitUntil(() -> test.assertTrue(engine.position().z > start.getZ() + 9
                && car.position().z > start.getZ() + 6, "Both vehicles should reach mod rails. Positions: "
                + (engine.getZ() - start.getZ()) + ", " + (car.getZ() - start.getZ()) + "; ticks=" + engine.tickCount))
            .thenExecute(() -> {
                test.assertTrue(engine.headlight() == 1, "The leading RS3 headlight lights in forward");
                test.assertTrue(Math.abs(engine.position().z - car.position().z - contact) < 0.001,
                    "Coupled vehicles maintain spacing");
                var saved = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
                    net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
                engine.addAdditionalSaveData(saved);
                var input = net.minecraft.world.level.storage.TagValueInput.create(
                    net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), saved.buildResult());
                test.assertTrue(input.read("Rear", net.minecraft.core.UUIDUtil.CODEC).orElseThrow().equals(car.getUUID()),
                    "The rear link is persisted by UUID");
                controls[0] = TrainControls.REVERSE;
            })
            .thenWaitUntil(() -> test.assertTrue(engine.position().z < start.getZ() + 8
                && car.position().z < start.getZ() + 5, "The locomotive reverses with its coupled car"))
            .thenExecute(() -> {
                test.assertTrue(engine.headlight() == -1, "The opposite headlight lights in reverse");
                driver.stopRiding();
                level.getServer().getPlayerList().remove(driver);
                level.setChunkForced(chunkX, chunkZ, false);
            })
            .thenSucceed();
    }

    private static void impactCoupling(GameTestHelper test) {
        var level = test.getLevel();
        for (boolean fast : new boolean[]{false, true}) {
            BlockPos root = test.absolutePos(new BlockPos(0, fast ? 155 : 152, 0));
            piece(level, root, TrackGeometry.Kind.STRAIGHT_12, 0, true);
            var moving = vehicle(level, TrainVehicle.Kind.BOXCAR, root.south(2));
            var stopped = vehicle(level, TrainVehicle.Kind.GONDOLA, root.south(5));
            double contact = (moving.kind.length + stopped.kind.length) / 2.0;
            stopped.moveToRail(RailNetwork.advance(level, moving.cursor(), contact + 0.04));
            moving.push(0, 0, fast ? 0.07 : 0.019);
            for (int tick = 0; tick < 9; tick++) moving.tick();
            test.assertTrue((moving.coupledId(0) == stopped.getId()) == fast
                && (stopped.coupledId(1) == moving.getId()) == fast,
                "Only a closing impact above one mph links both free ends");
            if (fast) {
                test.assertTrue(Math.abs(stopped.getZ() - moving.getZ() - contact) < 1e-6,
                    "The impact closes the entire gap");
                var player = test.makeMockPlayer(net.minecraft.world.level.GameType.CREATIVE);
                moving.interact(player, InteractionHand.MAIN_HAND, new Vec3(0, 0.65, 0.45));
                test.assertTrue(moving.coupledId(0) == stopped.getId(), "Clicking the car body keeps the link");
                double couplerY = (VehicleModels.COUPLER_BOTTOM + VehicleModels.COUPLER_HEIGHT / 2) / 16;
                moving.interact(player, InteractionHand.MAIN_HAND, new Vec3(0, couplerY, moving.kind.length / 2.0));
                test.assertTrue(moving.coupledId(0) == -1 && stopped.coupledId(1) == -1,
                    "An empty-hand click on the coupler releases both vehicles");

                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.COUPLER.get()));
                moving.interact(player, InteractionHand.MAIN_HAND, new Vec3(0, 0, 1));
                stopped.interact(player, InteractionHand.MAIN_HAND, new Vec3(0, 0, -1));
                test.assertTrue(moving.coupledId(0) == stopped.getId(), "The tool reconnects the two cars");
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.STICK));
                double along = moving.kind.length / 2.0 - 0.025;
                Vec3 tip = moving.position().add(0, couplerY, along);
                Vec3 eye = tip.add(2, 0.8, 0);
                player.setPos(eye.subtract(0, player.getEyeHeight(), 0));
                double carSide = moving.kind.width / 2.0;
                moving.interact(player, InteractionHand.MAIN_HAND, new Vec3(carSide, couplerY + carSide * 0.4, along));
                test.assertTrue(moving.coupledId(0) == -1 && stopped.coupledId(1) == -1,
                    "A side ray aimed at the coupler releases it while holding an ordinary item");
            }
            moving.discard();
            stopped.discard();
        }
        test.succeed();
    }

    private static void roadLocomotiveHandCoupling(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        player.setYRot(0);
        player.setYHeadRot(0);
        player.setKnownMovement(Vec3.ZERO);
        player.setLastClientInput(new net.minecraft.world.entity.player.Input(true, false, false, false, false, false, false));
        try {
            for (boolean automatic : new boolean[]{false, true}) {
                var root = test.absolutePos(new BlockPos(0, automatic ? 155 : 152, 0));
                piece(level, root, TrackGeometry.Kind.STRAIGHT_12, 0, true);
                var flatcar = vehicle(level, TrainVehicle.Kind.FLATCAR, root.south(2));
                var engine = vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(5));
                double gap = (flatcar.stockLength() + engine.stockLength()) / 2;
                var location = RailNetwork.advance(level, flatcar.cursor(), gap - 0.004);
                engine.moveToRail(new RailNetwork.Position(location.rail(), location.distance(), -location.forward()));
                if (automatic) {
                    var first = java.util.UUID.randomUUID();
                    engine.installService(new Timetable.Route(level.dimension().identifier(),
                        List.of(first, java.util.UUID.randomUUID(), first)), 0);
                    engine.toggleTrolley(level, player);
                }
                var parked = engine.position();
                player.setPos(flatcar.position().add(0, 0, -flatcar.stockLength() / 2 - 0.30));
                for (int tick = 0; tick < 5; tick++) flatcar.tick();
                test.assertTrue(flatcar.coupledId(0) == engine.getId() && engine.coupledId(0) == flatcar.getId(),
                    "Walking into a flatcar links it to a parked RS3 in either mode");
                test.assertTrue(engine.position().equals(parked), "The locomotive stays parked when the player pushes the flatcar");
                if (automatic) {
                    test.assertTrue(!engine.trolleyRunning() && !engine.serviceName().isEmpty(),
                        "Coupling stops the run and keeps the assignment");
                    engine.toggleTrolley(level, player);
                    test.assertTrue(engine.trolleyRunning(), "The train can restart with its new consist");
                    flatcar.interact(player, InteractionHand.MAIN_HAND, flatcar.couplerOffset(0, flatcar.getYRot(), 0, 0));
                    test.assertTrue(flatcar.coupledId(0) == -1 && engine.coupledId(0) == -1 && !engine.trolleyRunning(),
                        "Uncoupling a car during automatic service releases both couplers and stops the run");
                    engine.toggleTrolley(level, player);
                    RailwayAdditionsGameTest.couple(player, flatcar, 1, engine, 1);
                    test.assertTrue(flatcar.coupledId(0) == engine.getId() && !engine.trolleyRunning(),
                        "The Coupler Tool also works during automatic service");
                }
                flatcar.discard();
                engine.discard();
            }
        } finally {
            level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static void curvedCouplerPicking(GameTestHelper test) {
        var level = test.getLevel();
        var player = test.makeMockServerPlayerInLevel();
        var root = test.absolutePos(new BlockPos(5, 152, 5));
        piece(level, root, TrackGeometry.Kind.CURVE_MEDIUM, 0, true);
        var rail = RailNetwork.railAt(level, root);
        var first = vehicle(level, TrainVehicle.Kind.BOXCAR, root);
        var second = vehicle(level, TrainVehicle.Kind.BOXCAR, root);
        first.moveToRail(new RailNetwork.Position(rail, 2.0, 1));
        second.moveToRail(new RailNetwork.Position(rail, 2.0 + first.stockLength() + 0.1, 1));
        RailwayAdditionsGameTest.couple(player, first, 1, second, -1);
        var span = first.couplerSpan(0, 1);
        test.assertTrue(span != null, "Coupled freight cars have a visible connector around the curve");
        var shape = first.hitboxes().controls().stream()
            .filter(target -> target.component() == VehicleHitboxes.Component.FRONT_COUPLER).findFirst().orElseThrow();
        var joint = first.currentFrame(first.position()).local(first.couplerTip(0, 1).add(span));
        var bounds = VehicleHitboxes.bounds(first, shape, 1);
        test.assertTrue(bounds.contains(joint) && bounds.getXsize() > shape.box().getXsize(),
            "The clickable coupler reaches the drawn joint around the curve");
        first.discard();
        second.discard();
        level.getServer().getPlayerList().remove(player);
        test.succeed();
    }

    private static void couplingNotice(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos root = test.absolutePos(new BlockPos(0, 300, 0));
        piece(level, root, TrackGeometry.Kind.STRAIGHT_12, 0, true);
        var moving = vehicle(level, TrainVehicle.Kind.BOXCAR, root.south(2));
        var stopped = vehicle(level, TrainVehicle.Kind.GONDOLA, root.south(5));
        double separation = (moving.kind.length + stopped.kind.length) / 2.0;
        stopped.moveToRail(RailNetwork.advance(level, moving.cursor(), separation + 0.04));
        Vec3 joint = stopped.position().add(stopped.couplerOffset(1, stopped.getYRot(), stopped.getXRot(), 0));

        var operator = test.makeMockServerPlayerInLevel();
        var edge = test.makeMockServerPlayerInLevel();
        var outside = test.makeMockServerPlayerInLevel();
        try {
            operator.setPos(joint.add(2, 0, 0));
            edge.setPos(joint.add(16, 0, 0));
            outside.setPos(joint.add(12, 0, 11));
            long operatorBefore = couplingNotices(operator);
            long edgeBefore = couplingNotices(edge);
            long outsideBefore = couplingNotices(outside);

            moving.push(0, 0, 0.07);
            for (int i = 0; i < 9; i++) moving.tick();
            test.assertTrue(couplingNotices(operator) == operatorBefore + 1 && couplingNotices(edge) == edgeBefore + 1
                && couplingNotices(outside) == outsideBefore, "An impact notifies players at most 16 blocks from the couplers once");

            moving.interact(operator, InteractionHand.MAIN_HAND, moving.couplerOffset(0, moving.getYRot(), moving.getXRot(), 0));
            test.assertTrue(couplingNotices(operator) == operatorBefore + 1, "Releasing the link sends no coupling notice");
            operator.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.COUPLER.get()));
            stopped.interact(operator, InteractionHand.MAIN_HAND, new Vec3(0, 0, -1));
            moving.interact(operator, InteractionHand.MAIN_HAND, new Vec3(0, 0, 1));
            test.assertTrue(couplingNotices(operator) == operatorBefore + 2 && couplingNotices(edge) == edgeBefore + 1
                && couplingNotices(outside) == outsideBefore, "Manual coupling sends confirmation only to the player using the tool");
        } finally {
            for (var player : List.of(operator, edge, outside)) level.getServer().getPlayerList().remove(player);
        }
        test.succeed();
    }

    private static long couplingNotices(ServerPlayer player) {
        var channel = (io.netty.channel.embedded.EmbeddedChannel) player.connection.getConnection().channel();
        channel.runPendingTasks();
        return channel.outboundMessages().stream().filter(packet ->
            packet instanceof net.minecraft.network.protocol.game.ClientboundSystemChatPacket chat && chat.overlay()
                && chat.content().getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents contents
                && contents.getKey().equals("message.trainmod.coupled")).count();
    }

    static List<net.minecraft.network.chat.Component> overlayMessages(ServerPlayer player) {
        var channel = (io.netty.channel.embedded.EmbeddedChannel) player.connection.getConnection().channel();
        channel.runPendingTasks();
        return channel.outboundMessages().stream()
            .filter(net.minecraft.network.protocol.game.ClientboundSystemChatPacket.class::isInstance)
            .map(net.minecraft.network.protocol.game.ClientboundSystemChatPacket.class::cast)
            .filter(net.minecraft.network.protocol.game.ClientboundSystemChatPacket::overlay)
            .map(net.minecraft.network.protocol.game.ClientboundSystemChatPacket::content).toList();
    }

    private static void excavation(GameTestHelper test) {
        var level = test.getLevel();
        BlockPos start = test.absolutePos(new BlockPos(0, 65, 0));
        straight(level, start, 0);
        BlockPos slice = start.south();
        for (int x = -1; x <= 1; x++) {
            for (int y = 0; y < 4; y++) {
                level.setBlock(slice.offset(x, y, 0), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        }
        level.setBlock(slice.offset(-1, 1, 0), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(slice.offset(1, 2, 0), Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS);
        BlockPos lavaAhead = slice.south(3).above(2);
        BlockPos lavaWall = slice.east(2).above(2);
        BlockPos lavaRoof = slice.above(4);
        BlockPos waterWall = slice.west(2).above(2);
        BlockPos litter = slice.south().east();
        level.setBlock(litter, Blocks.LEAF_LITTER.defaultBlockState(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
        level.setBlock(slice.below(), Blocks.OAK_LEAVES.defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true),
            Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
        level.setBlockAndUpdate(slice.below(2), Blocks.STONE.defaultBlockState());
        level.setBlock(lavaAhead, Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(lavaWall, Blocks.LAVA.defaultBlockState().setValue(LiquidBlock.LEVEL, 3), Block.UPDATE_CLIENTS);
        level.setBlock(lavaRoof, Blocks.LAVA.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(waterWall, Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
        TrainVehicle bore = vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, start);
        TrainVehicle freight = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.GONDOLA).get(), level,
            TrainVehicle.Kind.GONDOLA);
        ServerPlayer driver = test.makeMockServerPlayerInLevel();
        GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
        driver.setPos(bore.position().add(1, 2, 0));
        var origin = RailNetwork.advanceBore(level, at(level, start), 0.7);
        test.assertTrue("bore_need_rail".equals(TrackWork.extendIfNeeded(level, driver, bore, origin, 0, List.of(freight)).key()),
            "Missing supplies block excavation before changing the world");
        test.assertTrue(level.getBlockState(slice).is(Blocks.STONE), "Preflight leaves the slice alone");
        bore.supplies.setItem(TrainVehicle.RAIL_SUPPLY, new ItemStack(Trainmod.RAIL.get(), 4));
        test.assertTrue("bore_need_ties".equals(TrackWork.extendIfNeeded(level, driver, bore, origin, 0, List.of()).key()),
            "An empty tie slot identifies tie bundles specifically");
        bore.supplies.setItem(TrainVehicle.TIE_SUPPLY, new ItemStack(Trainmod.TIE_BUNDLE.get(), 4));
        test.assertTrue("bore_need_stone".equals(TrackWork.extendIfNeeded(level, driver, bore, origin, 0, List.of()).key()),
            "An empty cobblestone slot identifies cobblestone specifically");
        bore.supplies.setItem(TrainVehicle.STONE_SUPPLY, new ItemStack(Items.COBBLESTONE, 4));
        for (var inventory : List.of(freight.cargo, bore.cargo, bore.overflow)) {
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                inventory.setItem(slot, new ItemStack(Items.DIRT, 64));
            }
        }
        test.assertTrue("bore_full".equals(TrackWork.extendIfNeeded(level, driver, bore, origin, 0, List.of(freight)).key())
            && level.getBlockState(slice).is(Blocks.STONE)
            && level.getBlockState(lavaAhead).is(Blocks.LAVA)
            && bore.supplies.getItem(TrainVehicle.RAIL_SUPPLY).getCount() == 4,
            "A full train leaves the cut, the lava source, and the rail supply unchanged");
        freight.cargo.setItem(0, new ItemStack(Items.COBBLESTONE, 54));

        BlockPos protectedCell = slice.above(3);
        level.setBlock(protectedCell, Blocks.BEDROCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        test.assertTrue("bore_unbreakable".equals(TrackWork.extendIfNeeded(level, driver, bore, origin, 0, List.of(freight)).key())
            && level.getBlockState(slice).is(Blocks.STONE) && level.getBlockState(protectedCell).is(Blocks.BEDROCK),
            "Bedrock prevents the entire cut and stays in place");
        level.setBlock(protectedCell, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
        test.assertTrue(TrackWork.extendIfNeeded(level, driver, bore, origin, 0, List.of(freight)) == null,
            "The supplied bore excavates a slice");
        test.assertTrue(RailNetwork.railAt(level, slice) != null, "The completed slice contains usable new track");
        test.assertTrue(level.getBlockState(slice).is(Trainmod.TRACK.get(TrackGeometry.Kind.UNBALLASTED_STRAIGHT).get())
            && level.getBlockState(slice.below()).is(Blocks.COBBLESTONE), "Cobblestone replaces leaves beneath the bare ties");
        test.assertTrue(level.getBlockState(litter).isAir() && freight.cargo.countItem(Items.LEAF_LITTER) == 0,
            "The bore clears leaf litter with no room in cargo for plant drops");
        test.assertTrue(BoreLining.bulkhead(level.getBlockState(lavaAhead))
            && level.getBlockState(lavaWall).is(Blocks.COBBLESTONE)
            && level.getBlockState(lavaRoof).is(Blocks.COBBLESTONE)
            && level.getBlockState(waterWall).is(Blocks.WATER),
            "Cobblestone seals lava beyond the cutting face, wall, and roof while adjacent water remains water");
        for (int x = -1; x <= 1; x++) {
            for (int y = 0; y < 4; y++) {
                if (x != 0 || y != 0) {
                    test.assertTrue(level.getBlockState(slice.offset(x, y, 0)).isAir(), "Bore clears the entire 3×4 face");
                }
            }
        }
        test.assertTrue(freight.cargo.getItem(0).getCount() == 64 && bore.cargo.countItem(Items.DIRT) == 64 * bore.cargo.getContainerSize(),
            "Excavation drops go to freight before the buffer");
        bore.cargo.clearContent();
        var salvage = new SimpleContainer(1);
        test.assertTrue(TrackWork.ballast(level, driver, slice.below(), 1, TrainVehicle.BallastMode.NARROW, List.of(salvage)) == 1
            && TrackBlock.ballasted(level.getBlockState(slice)) && level.getBlockState(slice.below()).is(Blocks.COBBLESTONE),
            "One eighth of a ballast block fills the ties and leaves the roadbed intact");
        test.assertTrue(TrackWork.ballast(level, driver, slice.below(), 8, TrainVehicle.BallastMode.NARROW, List.of(salvage)) == 8
            && salvage.countItem(Items.COBBLESTONE) == 1,
            "Replacing the roadbed takes one full ballast block");
        test.assertTrue(level.getBlockState(slice.below()).is(Trainmod.BALLAST.get())
            && RailNetwork.railAt(level, slice) != null, "Replacing ballast preserves usable track");
        bore.cargo.setItem(53, new ItemStack(Items.STONE, 6));
        var output = net.minecraft.world.level.storage.TagValueOutput.createWithContext(
            net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess());
        bore.addAdditionalSaveData(output);
        var restored = new TrainVehicle(Trainmod.VEHICLES.get(TrainVehicle.Kind.TUNNEL_BORE).get(), level,
            TrainVehicle.Kind.TUNNEL_BORE);
        restored.readAdditionalSaveData(net.minecraft.world.level.storage.TagValueInput.create(
            net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        test.assertTrue(restored.cargo.getItem(53).is(Items.STONE)
            && restored.supplies.getItem(TrainVehicle.STONE_SUPPLY).getCount() == 3,
            "Sparse cargo and supply slot identities survive saving and loading");
        level.getServer().getPlayerList().remove(driver);
        test.succeed();
    }

    private static void boreRecutsInstalledTrack(GameTestHelper test) {
        var level = test.getLevel();
        var driver = test.makeMockServerPlayerInLevel();
        GameType.SURVIVAL.updatePlayerAbilities(driver.getAbilities());
        try {
            for (boolean diagonal : new boolean[]{false, true}) {
                int dx = diagonal ? 1 : 0;
                int heading = diagonal ? 14 : 0;
                BlockPos root = test.absolutePos(new BlockPos(0, diagonal ? 244 : 230, 0));
                var deck = Trainmod.STEEL_GIRDER.get().defaultBlockState().setValue(BridgeBlock.AXIS, Direction.Axis.Z);
                var track = Trainmod.TRACK.get(TrackGeometry.Kind.BRIDGE_STRAIGHT).get().segment(heading, true, 0);
                for (int z = 0; z < 12; z++) {
                    var cell = root.offset(dx * z, 0, z);
                    level.getChunkAt(cell);
                    level.setBlockAndUpdate(cell.below(), deck);
                    level.setBlockAndUpdate(cell, track);
                }
                var lowRoof = root.offset(dx * 3, TrackWork.BORE_CUT_HEIGHT - 1, 3);
                var roof = lowRoof.above();
                var shoulder = lowRoof.east().below(2);
                level.setBlockAndUpdate(lowRoof, Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(roof, Blocks.STONE.defaultBlockState());
                level.setBlockAndUpdate(shoulder, Blocks.STONE.defaultBlockState());
                var bore = vehicle(level, TrainVehicle.Kind.TUNNEL_BORE, root.offset(dx * 2, 0, 2));
                driver.setPos(bore.position().add(0, 1, 0));
                test.assertTrue(driver.startRiding(bore), "The operator can board on an installed bridge");
                bore.supplies.setItem(TrainVehicle.BORE_FUEL_SLOT, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
                bore.receiveControls(driver, (byte) (TrainControls.FORWARD | TrainControls.WORK));
                bore.tick();
                var trackBelow = lowRoof.below(TrackWork.BORE_CUT_HEIGHT - 1);
                test.assertTrue(level.getBlockState(lowRoof).isAir() && level.getBlockState(shoulder).isAir()
                    && level.getBlockState(roof).is(Blocks.STONE) && bore.boreCutting(),
                    "The active bore opens the four-block profile over installed bridge track");
                test.assertTrue(level.getBlockState(trackBelow) == track && level.getBlockState(trackBelow.below()) == deck
                    && bore.cargo.countItem(Items.COBBLESTONE) == 2 && bore.boreTrackCredit() == 0,
                    "The bridge and its rails stay in place and loose material goes into cargo");
                driver.stopRiding();
                bore.discard();
            }
        } finally {
            level.getServer().getPlayerList().remove(driver);
        }
        test.succeed();
    }

    static RailNetwork.Position at(ServerLevel level, BlockPos pos) {
        return RailNetwork.locate(level, pos, TrackGeometry.origin(pos), new Vec3(0, 0, 1));
    }

    static TrainVehicle vehicle(ServerLevel level, TrainVehicle.Kind kind, BlockPos pos) {
        TrainVehicle car = new TrainVehicle(Trainmod.VEHICLES.get(kind).get(), level, kind);
        car.moveToRail(at(level, pos));
        level.addFreshEntity(car);
        return car;
    }

    static void raiseThrottle(TrainVehicle engine, ServerPlayer driver, int steps) {
        for (int step = 0; step < steps; step++) {
            engine.receiveControls(driver, (byte) 0);
            engine.receiveControls(driver, TrainControls.SPEED_UP);
        }
        engine.receiveControls(driver, (byte) 0);
    }

    static void straight(ServerLevel level, BlockPos pos, int rotation) {
        piece(level, pos, TrackGeometry.Kind.STRAIGHT, rotation, true);
    }

    static void piece(ServerLevel level, BlockPos root, TrackGeometry.Kind kind, int rotation, boolean left) {
        piece(level, root, kind, rotation, left, false);
    }

    static void piece(ServerLevel level, BlockPos root, TrackGeometry.Kind kind, int rotation, boolean left, boolean diagonalLow) {
        var cells = kind.shape(rotation, left, true, diagonalLow).cells();
        for (int index = 0; index < cells.size(); index++) {
            BlockPos cell = root.offset(cells.get(index));
            level.setBlockAndUpdate(cell.below(), Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(cell, Trainmod.TRACK.get(kind).get().segment(rotation, left, index, diagonalLow));
        }
    }
}
