package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.client.sounds.JOrbisAudioStream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.ItemTooltipEvent;
import org.ja4.refrigerationcar.RefrigerationCar;

@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
final class ClientDriveSmokeTest {
    private enum Stage { WAIT_FOR_WORLD, WAIT_FOR_VEHICLE, WAIT_FOR_DETECTOR, THROTTLE, FORWARD, BACKWARD, DONE }

    private static Stage stage = Stage.WAIT_FOR_WORLD;
    private static volatile int engineId = -1;
    private static volatile int customCarId = -1;
    private static volatile int refrigerationCarId = -1;
    private static volatile int wellCarId = -1;
    private static volatile double originZ;
    private static volatile BlockPos trackStart;
    private static double turnaround;
    private static int drivingTicks;
    private static int throttleTicks;
    private static boolean loweringThrottle;
    private static boolean heardDetector;
    private static SoundEventListener detectorSound;
    private static int detectorWait;

    @SubscribeEvent
    static void tick(ClientTickEvent.Pre event) {
        if (!Boolean.getBoolean("trainmod.clientSmoke") || stage == Stage.DONE) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || client.gui.screen() != null || client.getSingleplayerServer() == null) {
            return;
        }
        var server = client.getSingleplayerServer();
        switch (stage) {
            case WAIT_FOR_WORLD -> {
                var pos = client.player.blockPosition();
                var ballast = Trainmod.BALLAST.get().defaultBlockState();
                client.level.sendBlockUpdated(pos, null, null, 0);
                client.level.sendBlockUpdated(pos, null, ballast, 0);
                client.level.sendBlockUpdated(pos, ballast, null, 0);
                LogUtils.getLogger().info("TRAINMOD CLIENT SMOKE PASSED: render updates with missing block states");
                if (!checkCreativeInventory(client)) {
                    finish(client, "creative tab membership or usage tooltips");
                    return;
                }
                LogUtils.getLogger().info("TRAINMOD CLIENT SMOKE PASSED: creative tabs and usage tooltips");
                stage = Stage.WAIT_FOR_VEHICLE;
                var playerId = client.player.getUUID();
                server.execute(() -> prepare(server.getPlayerList().getPlayer(playerId)));
            }
            case WAIT_FOR_VEHICLE -> {
                if (client.player.getVehicle() instanceof TrainVehicle engine && engine.getId() == engineId
                    && client.level.getEntity(customCarId) instanceof TrainVehicle customCar
                    && client.level.getEntity(refrigerationCarId) instanceof TrainVehicle refrigerationCar
                    && client.level.getEntity(wellCarId) instanceof TrainVehicle wellCar
                    && client.level.getBlockState(yardPit(trackStart).offset(3, 0, 3)).is(Trainmod.TURNTABLE.get())
                    && TrackBlock.ballasted(client.level.getBlockState(yardPit(trackStart).north(4).above()))
                    && TrackBlock.ballasted(client.level.getBlockState(yardPit(trackStart).west(4).above()))
                    && client.level.getBlockState(bareBallast(trackStart).east(3)).is(Trainmod.BALLAST.get())
                    && client.level.getBlockState(culvertSlope(trackStart).east()).is(Trainmod.CULVERT.get())
                    && client.level.getBlockState(risingCurve(trackStart).offset(4, 0, 9)).is(Trainmod.BALLAST.get())) {
                    if (!checkBallast(client)) {
                        finish(client, "ballast ends or three-block join");
                        return;
                    }
                    if (!checkCulvertSlope(client)) {
                        finish(client, "gravel covering culvert openings");
                        return;
                    }
                    if (!checkCurveJoint(client)) {
                        finish(client, "ballast seam between rising curves");
                        return;
                    }
                    if (!(client.getEntityRenderDispatcher().extractEntity(customCar, 0) instanceof TrainClient.VehicleState state)
                        || state.customModel == null || state.customModel.isEmpty()
                        || Math.abs(state.customModel.getModelBoundingBox().getYsize() - 0.5) > 0.001) {
                        finish(client, "add-on railcar model");
                        return;
                    }
                    LogUtils.getLogger().info("TRAINMOD CLIENT SMOKE PASSED: add-on railcar model");
                    if (!(client.getEntityRenderDispatcher().extractEntity(refrigerationCar, 0) instanceof TrainClient.VehicleState refrigerated)
                        || refrigerated.customModel == null || refrigerated.customModel.isEmpty()
                        || refrigerated.customModel.getModelBoundingBox().getZsize() < 2.5) {
                        finish(client, "refrigeration car boxcar model");
                        return;
                    }
                    LogUtils.getLogger().info("TRAINMOD CLIENT SMOKE PASSED: refrigeration car boxcar model");
                    if (!(client.getEntityRenderDispatcher().extractEntity(wellCar, 0) instanceof TrainClient.VehicleState stacked)
                        || WellCargo.loads(stacked.containerLayout).size() != 2 || wellCar.stockHeight() < 2.2
                        || stacked.containerLabels.isEmpty() || !stacked.containerLabels.getFirst().equals("West Yard")
                        || !(client.level.getBlockEntity(yardContainer(trackStart)) instanceof ShippingContainer.Hold hold)
                        || !ShippingContainer.label(hold.getCustomName()).equals("East Yard")
                        || !checkTurntableGravel(client, yardPit(trackStart))) {
                        finish(client, "intermodal double stack or turntable gravel corners");
                        return;
                    }
                    LogUtils.getLogger().info("TRAINMOD CLIENT SMOKE PASSED: intermodal double stack and turntable gravel corners");
                    LogUtils.getLogger().info("TRAINMOD CLIENT SMOKE PASSED: square ballast ends and turnout and rising curve joins");
                    var rail = trackStart.south(9);
                    var hit = new BlockHitResult(Vec3.atCenterOf(rail), Direction.UP, rail, false);
                    var preview = Trainmod.DEFECT_DETECTOR_KIT.get().preview(new UseOnContext(client.player, InteractionHand.MAIN_HAND, hit));
                    if (preview == null || preview.site().distManhattan(rail) != DefectDetector.CABINET_OFFSET
                        || PlacementGhosts.detectorPreview(preview).size() != 66) {
                        finish(client, "defect detector placement ghost");
                        return;
                    }
                    // Broadcast from beyond the old 64-block range.
                    var cabinet = preview.site().east(96);
                    var report = new DetectorAnnouncement(cabinet, "PRR", 15_200, DetectorAnnouncement.TrackName.of(1, 3),
                        40, List.of(new DetectorAnnouncement.AxleRange(21, 24)), false, DetectorAnnouncement.Ending.DETECTOR_OUT);
                    if (!checkDetectorAudio(client, report)) {
                        finish(client, "complete detector audio clips");
                        return;
                    }
                    detectorSound = (sound, eventData, range, engineLoaded) -> {
                        if (sound.getIdentifier().getPath().equals("detector.announcement")) {
                            heardDetector = sound.getVolume() == 0.5f
                                && sound.getSound().getAttenuationDistance() == DetectorAnnouncement.RANGE
                                && sound.getX() == cabinet.getX() + 0.5;
                        }
                    };
                    client.getSoundManager().addListener(detectorSound);
                    stage = Stage.WAIT_FOR_DETECTOR;
                    var dimension = client.player.level().dimension();
                    server.execute(() -> report.broadcast(server.getLevel(dimension)));
                }
            }
            case WAIT_FOR_DETECTOR -> {
                if (heardDetector || ++detectorWait > 100) {
                    client.getSoundManager().removeListener(detectorSound);
                    if (!heardDetector) {
                        finish(client, "defect detector positional audio");
                        return;
                    }
                    LogUtils.getLogger().info("TRAINMOD CLIENT SMOKE PASSED: detector ghost and positional audio");
                    stage = Stage.THROTTLE;
                }
            }
            case THROTTLE -> testThrottle(client);
            case FORWARD, BACKWARD -> drive(client);
            case DONE -> {}
        }
    }

    private static boolean checkDetectorAudio(Minecraft client, DetectorAnnouncement report) {
        var resources = client.getResourceManager();
        try (var announcement = DetectorAudio.assemble(resources, report.clips())) {
            int gap = Math.round(announcement.getFormat().getFrameRate() * 0.055f) * announcement.getFormat().getFrameSize();
            for (String clip : report.clips()) {
                var path = Identifier.fromNamespaceAndPath(Trainmod.ID, "sounds/detector/" + clip + ".ogg");
                try (var input = resources.open(path); var source = new JOrbisAudioStream(input)) {
                    var expected = source.readAll();
                    if (!expected.equals(announcement.read(expected.remaining()))
                        || !ByteBuffer.allocate(gap).equals(announcement.read(gap))) return false;
                }
            }
            return announcement.read(4096) == null;
        } catch (IOException exception) {
            LogUtils.getLogger().error("Unable to read detector clips", exception);
            return false;
        }
    }

    private static void prepare(ServerPlayer driver) {
        var level = driver.level();
        BlockPos start = new BlockPos(driver.blockPosition().getX(), 125, driver.blockPosition().getZ());
        var curve = risingCurve(start);
        var kind = TrackGeometry.Kind.CURVE_MEDIUM_GRADE;
        RailwayGameTests.piece(level, curve, kind, 0, true);
        RailwayGameTests.piece(level, curve.offset(4, 1, 9), kind, 4, false, true);
        level.setBlockAndUpdate(curve.offset(4, 0, 9), Trainmod.BALLAST.get().defaultBlockState());
        for (int i = 0; i < 24; i++) {
            var cell = start.south(i);
            level.getChunkAt(cell);
            RailwayGameTests.straight(level, cell, 0);
        }
        for (var type : new TrackGeometry.Kind[]{TrackGeometry.Kind.TURNOUT_45, TrackGeometry.Kind.CURVE_MEDIUM,
                TrackGeometry.Kind.TURNOUT_PARALLEL}) {
            BlockPos root = start.offset(5 + 9 * (type.ordinal() % 3), 0, 3);
            for (BlockPos offset : type.shape(0, true).cells()) {
                level.getChunkAt(root.offset(offset));
            }
            RailwayGameTests.piece(level, root, type, 0, true);
            if (type.turnout()) {
                level.setBlockAndUpdate(root.west(), Trainmod.STAND.get().defaultBlockState());
            }
        }
        BlockPos raised = start.offset(-5, 0, 5);
        for (BlockPos rail : new BlockPos[]{raised, raised.south(), raised.south(2)}) {
            RailwayGameTests.straight(level, rail, 0);
            level.setBlockAndUpdate(rail.below(), Trainmod.BALLAST.get().defaultBlockState());
        }
        RailwayGameTests.piece(level, raised.south(3), TrackGeometry.Kind.BRIDGE_STRAIGHT, 0, true);
        BlockPos transition = raisedTransition(start);
        RailwayGameTests.straight(level, transition, 0);
        level.setBlockAndUpdate(transition.below(), Trainmod.BALLAST.get().defaultBlockState());
        level.setBlockAndUpdate(transition.south().below(), Trainmod.BALLAST.get().defaultBlockState());
        BlockPos bare = bareBallast(start);
        level.setBlockAndUpdate(bare, Trainmod.BALLAST.get().defaultBlockState());
        level.setBlockAndUpdate(bare.east(3), Trainmod.BALLAST.get().defaultBlockState());
        BlockPos culvertSlope = culvertSlope(start);
        var pipe = Trainmod.CULVERT.get().defaultBlockState().setValue(Culvert.AXIS, Direction.Axis.X);
        level.setBlockAndUpdate(culvertSlope, Trainmod.BALLAST.get().defaultBlockState());
        level.setBlockAndUpdate(culvertSlope.east(), pipe);
        level.setBlockAndUpdate(culvertSlope.west().south(), pipe);
        BlockPos switchEntry = raisedSwitch(start);
        for (BlockPos turnout : new BlockPos[]{switchEntry, switchEntry.east(3)}) {
            RailwayGameTests.piece(level, turnout, TrackGeometry.Kind.TURNOUT_45, 0, true);
            level.setBlockAndUpdate(turnout.below(), Trainmod.BALLAST.get().defaultBlockState());
        }
        for (Direction side : new Direction[]{Direction.EAST, Direction.WEST}) {
            level.setBlockAndUpdate(start.south(9).relative(side, DefectDetector.CABINET_OFFSET).below(), Blocks.STONE.defaultBlockState());
        }
        BlockPos customTrack = start.offset(3, 0, 4);
        RailwayGameTests.straight(level, customTrack, 0);
        customCarId = CustomRailcarGameTest.spawnClientFixture(level, customTrack);
        BlockPos refrigerationTrack = start.offset(-3, 0, 4);
        RailwayGameTests.straight(level, refrigerationTrack, 0);
        refrigerationCarId = CustomRailcarGameTest.spawnClientFixture(level, refrigerationTrack, RefrigerationCar.CAR);
        prepareYard(driver, start);
        trackStart = start;
        TrainVehicle engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, start.south(4));
        engine.supplies.setItem(0, new net.minecraft.world.item.ItemStack(Trainmod.DIESEL_BUCKET.get()));
        originZ = engine.getZ();
        engineId = engine.getId();
        Vec3 p = engine.position();
        driver.teleportTo(p.x, p.y + 0.1, p.z);
        if (!driver.startRiding(engine)) {
            throw new IllegalStateException("Client smoke test could not board the locomotive");
        }
    }

    private static BlockPos yardPit(BlockPos start) { return start.offset(-16, -1, 13); }
    private static BlockPos yardContainer(BlockPos start) { return start.offset(-10, 0, 5); }

    private static void prepareYard(ServerPlayer driver, BlockPos start) {
        var level = driver.level();
        var pit = yardPit(start);
        for (var floor : BlockPos.betweenClosed(pit.offset(-3, 0, -3), pit.offset(3, 0, 3))) {
            level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
        }
        if (!Trainmod.TURNTABLE.get().place(level, driver, pit)) throw new IllegalStateException("Could not place smoke turntable");
        for (var rail : new BlockPos[]{pit.north(4).above(), pit.west(4).above()}) {
            RailwayGameTests.straight(level, rail, 0);
            level.setBlockAndUpdate(rail.below(), Trainmod.BALLAST.get().defaultBlockState());
        }
        var track = start.offset(-8, 0, 5);
        for (int z = -3; z <= 4; z++) RailwayGameTests.straight(level, track.south(z), 0);
        var well = RailwayGameTests.vehicle(level, TrainVehicle.Kind.WELL_CAR, track);
        var named = new ItemStack(Trainmod.CONTAINER_40_ITEM.get());
        named.set(DataComponents.CUSTOM_NAME, Component.literal("West Yard"));
        well.loadContainer(0, named);
        well.loadContainer(2, new ItemStack(Trainmod.CONTAINER_40_ITEM.get()));
        wellCarId = well.getId();
        var ground = yardContainer(start);
        level.setBlockAndUpdate(ground.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(ground.south().below(), Blocks.STONE.defaultBlockState());
        var groundItem = new ItemStack(Trainmod.CONTAINER_20_ITEM.get());
        groundItem.set(DataComponents.CUSTOM_NAME, Component.literal("East Yard"));
        if (!Trainmod.CONTAINER_20.get().place(level, driver, ground, Direction.SOUTH, groundItem)) {
            throw new IllegalStateException("Could not place the named smoke container");
        }
        var cabinet = track.south(3).east(DefectDetector.CABINET_OFFSET);
        level.setBlockAndUpdate(cabinet.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(cabinet, Trainmod.DEFECT_DETECTOR.get().defaultBlockState()
            .setValue(DefectDetector.FACING, Direction.WEST).setValue(DefectDetector.HEIGHT, 4)
            .setValue(DefectDetector.OFFSET_CABINET, true));
    }

    private static boolean checkTurntableGravel(Minecraft client, BlockPos pit) {
        double minV = 1;
        double maxV = 0;
        for (var face : gravelQuads(client, pit.offset(3, 0, 3))) {
            if (face.direction() != Direction.UP) continue;
            var sprite = face.materialInfo().sprite();
            for (long uv : new long[]{face.packedUV0(), face.packedUV1(), face.packedUV2(), face.packedUV3()}) {
                double v = (UVPair.unpackV(uv) - sprite.getV0()) / (sprite.getV1() - sprite.getV0());
                minV = Math.min(minV, v);
                maxV = Math.max(maxV, v);
            }
        }
        var approach = pit.north(4).above();
        var parallel = pit.west(4).above();
        return maxV - minV > 0.95
            && !gravelQuads(client, approach).isEmpty() && !gravelQuads(client, parallel).isEmpty()
            && !hasBallastVertex(client, approach, point -> point.z() > 1.0001)
            && !hasBallastVertex(client, approach.below(), point -> point.z() > 1.0001)
            && !hasBallastVertex(client, parallel, point -> point.x() > 1.0001)
            && !hasBallastVertex(client, parallel.below(), point -> point.x() > 1.0001);
    }

    private static BlockPos bareBallast(BlockPos start) { return start.offset(-12, -1, 8); }

    private static BlockPos culvertSlope(BlockPos start) { return start.offset(-22, -1, 5); }

    private static BlockPos raisedSwitch(BlockPos start) { return start.offset(-12, 0, 15); }

    private static BlockPos raisedTransition(BlockPos start) { return start.offset(-6, 0, -4); }

    private static BlockPos risingCurve(BlockPos start) { return start.offset(6, 0, -14); }

    private static boolean checkCurveJoint(Minecraft client) {
        var root = risingCurve(trackStart);
        var route = TrackGeometry.Kind.CURVE_MEDIUM_GRADE.shape(0, true).routes().getFirst();
        var center = Vec3.atBottomCenterOf(root).add(route.endpoint(true));
        var heading = route.tangent(route.length).multiply(1, 0, 1).normalize();
        var before = seamVertices(client, root.offset(3, 1, 8), center, heading);
        var after = seamVertices(client, root.offset(4, 1, 9), center, heading);
        if (before.size() >= 10 && before.equals(after)) return true;
        LogUtils.getLogger().error("Rising curve ballast edge vertices differ: {} / {}", before, after);
        return false;
    }

    private record SeamVertex(long across, long height) {}

    private static Set<SeamVertex> seamVertices(Minecraft client, BlockPos pos, Vec3 center, Vec3 heading) {
        Vec3 origin = Vec3.atLowerCornerOf(pos).subtract(center);
        var vertices = new HashSet<SeamVertex>();
        for (var quad : gravelQuads(client, pos)) {
            for (int i = 0; i < 4; i++) {
                var vertex = quad.position(i);
                var point = origin.add(vertex.x(), vertex.y(), vertex.z());
                if (Math.abs(point.dot(heading)) < 1e-5) {
                    double across = point.x * heading.z - point.z * heading.x;
                    vertices.add(new SeamVertex(Math.round(across * 10_000), Math.round(point.y * 10_000)));
                }
            }
        }
        return vertices;
    }

    private static boolean checkBallast(Minecraft client) {
        BlockPos raised = trackStart.offset(-5, 0, 5);
        return hasBallastVertex(client, trackStart, p -> p.z() < -0.99 && p.x() > 1.99)
            && !hasBallastVertex(client, trackStart.south(), p -> p.z() < -0.02 || p.z() > 1.02)
            && hasBallastVertex(client, raised, p -> p.z() < -0.99 && p.x() > 1.99 && p.y() < -0.9)
            && !hasBallastVertex(client, raised.south(), p -> p.z() < -0.02 || p.z() > 1.02)
            && hasBallastVertex(client, raised.south(2), p -> p.z() > 1.99 && p.y() < -0.99)
            && hasBallastVertex(client, bareBallast(trackStart), p -> p.x() < 0.001 && p.z() < 0.001 && p.y() > 0.99)
            && hasRailCap(client, trackStart, net.minecraft.core.Direction.NORTH)
            && !hasRailCap(client, raised.south(2), net.minecraft.core.Direction.SOUTH)
            && hasRailCap(client, raised.south(3), net.minecraft.core.Direction.SOUTH)
            && hasBallastJoin(client, bareBallast(trackStart))
            && hasBallastJoin(client, raisedSwitch(trackStart).below())
            && hasBallastTransition(client, raisedTransition(trackStart))
            && gravelQuads(client, raised).stream().allMatch(q -> q.materialInfo().shadeDirectionOverride() == net.minecraft.core.Direction.UP)
            && !blockParts(client, bareBallast(trackStart)).getFirst().getQuads(net.minecraft.core.Direction.UP).isEmpty();
    }

    private static boolean checkCulvertSlope(Minecraft client) {
        var ballast = culvertSlope(trackStart);
        return !hasBallastVertex(client, ballast, p -> p.x() > 1.001 && p.z() > 0.001 && p.z() < 0.999)
            && !hasBallastVertex(client, ballast, p -> p.z() > 1.001 && p.x() > 0.001 && p.x() < 0.999)
            && hasBallastVertex(client, ballast, p -> p.z() < -0.1 && p.x() > 0.001 && p.x() < 0.999)
            && gravelQuads(client, ballast).stream().anyMatch(q -> q.direction() == Direction.EAST);
    }

    private static boolean hasBallastTransition(Minecraft client, BlockPos pos) {
        return hasBallastVertex(client, pos, p -> Math.abs(p.z() - 1.5) < 0.001
                && Math.abs(p.x() - 0.5) < 0.001 && Math.abs(p.y() - BallastProfile.CREST / 2) < 0.001)
            && hasBallastVertex(client, pos, p -> Math.abs(p.z() - 2) < 0.001
                && Math.abs(p.x() - 0.5) < 0.001 && Math.abs(p.y()) < 0.001);
    }

    private static boolean hasBallastJoin(Minecraft client, BlockPos pos) {
        return hasBallastVertex(client, pos, p -> Math.abs(p.x() - 2) < 0.001
            && Math.abs(p.z() - 0.5) < 0.001 && p.y() > 0.8);
    }

    private static boolean hasBallastVertex(Minecraft client, BlockPos pos,
                                             java.util.function.Predicate<org.joml.Vector3fc> test) {
        return gravelQuads(client, pos).stream().anyMatch(quad -> {
            for (int i = 0; i < 4; i++) if (test.test(quad.position(i))) return true;
            return false;
        });
    }

    private static java.util.List<net.minecraft.client.resources.model.geometry.BakedQuad> gravelQuads(Minecraft client, BlockPos pos) {
        return blockParts(client, pos).stream().flatMap(part -> java.util.stream.Stream.concat(
            part.getQuads(null).stream(), part.getQuads(net.minecraft.core.Direction.UP).stream()))
            .filter(quad -> quad.materialInfo().sprite().contents().name().getPath().equals("block/gravel")).toList();
    }

    private static boolean hasRailCap(Minecraft client, BlockPos pos, net.minecraft.core.Direction face) {
        return blockParts(client, pos).stream().flatMap(part -> part.getQuads(null).stream())
            .anyMatch(quad -> quad.direction() == face
                && quad.materialInfo().sprite().contents().name().getPath().equals("block/steel_head")
                && Math.abs(quad.position0().z() - quad.position2().z()) < 1e-6);
    }

    private static ArrayList<BlockStateModelPart> blockParts(Minecraft client, BlockPos pos) {
        var state = client.level.getBlockState(pos);
        var model = client.getModelManager().getBlockStateModelSet().get(state);
        var parts = new ArrayList<BlockStateModelPart>();
        model.collectParts(client.level, pos, state, RandomSource.create(0), parts);
        return parts;
    }

    private static void testThrottle(Minecraft client) {
        if (++throttleTicks > 100 || !(client.player.getVehicle() instanceof TrainVehicle engine)) {
            finish(client, "expected RS3 throttle steps in the cab gauge");
            return;
        }
        var gauges = engine.fuelGauges();
        int step = gauges.getLast().value();
        if (step >= 4) loweringThrottle = true;
        if (loweringThrottle && step == 3 && gauges.getFirst().supply() == FuelGauges.Supply.DIESEL
            && gauges.getLast().supply() == FuelGauges.Supply.SPEED) {
            client.options.keyLeft.setDown(false);
            stage = Stage.FORWARD;
            LogUtils.getLogger().info("TRAINMOD CLIENT SMOKE PASSED: RS3 throttle keys and diesel and speed gauges");
            return;
        }
        boolean press = throttleTicks % 8 < 2;
        client.options.keyRight.setDown(press && !loweringThrottle);
        client.options.keyLeft.setDown(press && loweringThrottle);
    }

    private static void drive(Minecraft client) {
        if (++drivingTicks > 220 || !(client.player.getVehicle() instanceof TrainVehicle engine)) {
            finish(client, "expected forward and reverse cab movement");
            return;
        }
        client.options.keyUp.setDown(stage == Stage.FORWARD);
        client.options.keyDown.setDown(stage == Stage.BACKWARD);
        if (stage == Stage.FORWARD && engine.getZ() > originZ + 2.0) {
            turnaround = engine.getZ();
            stage = Stage.BACKWARD;
        } else if (stage == Stage.BACKWARD && engine.getZ() < turnaround - 1.5) {
            finish(client, null);
        }
    }

    static boolean checkCreativeInventory(Minecraft client) {
        CreativeModeTabs.tryRebuildTabContents(client.level.enabledFeatures(), true, client.level.registryAccess());
        var examples = Map.of("railway", "switch_stand", "rolling_stock", "locomotive", "signals", "searchlight_signal",
            "power", "battery_pack", "stations", "station_platform", "decorations", "wreath");
        Set<Identifier> found = new HashSet<>();
        var bookItem = Identifier.parse("modonomicon:modonomicon");
        boolean hasModonomicon = net.neoforged.fml.ModList.get().isLoaded("modonomicon");
        var registries = client.level.registryAccess();
        for (var entry : examples.entrySet()) {
            var tab = BuiltInRegistries.CREATIVE_MODE_TAB.getValue(Identifier.fromNamespaceAndPath(Trainmod.ID, entry.getKey()));
            if (tab == null || tab.getDisplayItems().stream().noneMatch(stack -> BuiltInRegistries.ITEM.getKey(stack.getItem())
                .equals(Identifier.fromNamespaceAndPath(Trainmod.ID, entry.getValue())))) return false;
            var books = tab.getDisplayItems().stream()
                .filter(stack -> bookItem.equals(BuiltInRegistries.ITEM.getKey(stack.getItem()))).toList();
            if (hasModonomicon && entry.getKey().equals("railway")) {
                if (books.size() != 1) return false;
                var json = ItemStack.CODEC.encodeStart(registries.createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE),
                    books.getFirst()).result();
                if (json.isEmpty() || !json.get().toString().contains("\"modonomicon:book_id\":\"trainmod:railway_handbook\"")) return false;
            } else if (!books.isEmpty()) return false;
            var items = tab.getDisplayItems().stream().map(stack -> BuiltInRegistries.ITEM.getKey(stack.getItem()))
                .filter(id -> !bookItem.equals(id)).collect(java.util.stream.Collectors.toSet());
            for (var item : items) {
                if (!found.add(item)) return false;
            }
        }
        var hidden = Set.of("track_builder", "signal", "wood_trestle", "stone_arch");
        var expected = BuiltInRegistries.ITEM.keySet().stream().filter(id -> id.getNamespace().equals(Trainmod.ID))
            .filter(id -> !hidden.contains(id.getPath())).collect(java.util.stream.Collectors.toSet());
        if (!found.equals(expected)) return false;

        var stack = Trainmod.ASCENDING_HELIX.toStack();
        var context = Item.TooltipContext.EMPTY;
        var base = stack.getTooltipLines(context, client.player, TooltipFlag.NORMAL).stream().map(Component::getString).toList();
        if (!base.contains("Hold Shift for usage") || !base.contains("Hold Ctrl for details")) return false;
        var expanded = new ArrayList<Component>();
        var event = new ItemTooltipEvent(stack, client.player, expanded, TooltipFlag.NORMAL, context, TooltipDisplay.DEFAULT);
        RailwayTooltips.addGuide(event, true, false);
        if (expanded.stream().noneMatch(line -> line.getString().contains("Face along the entrance"))
            || expanded.stream().noneMatch(line -> line.getString().equals("Hold Ctrl for details"))) return false;
        expanded.clear();
        RailwayTooltips.addGuide(event, false, true);
        return expanded.stream().anyMatch(line -> line.getString().contains("elevation by 8 blocks"))
            && expanded.stream().anyMatch(line -> line.getString().equals("Hold Shift for usage"));
    }

    private static void finish(Minecraft client, @org.jspecify.annotations.Nullable String failure) {
        client.options.keyUp.setDown(false);
        client.options.keyDown.setDown(false);
        client.options.keyLeft.setDown(false);
        client.options.keyRight.setDown(false);
        stage = Stage.DONE;
        if (failure == null) {
            LogUtils.getLogger().info("TRAINMOD CLIENT SMOKE PASSED: forward and reverse via normal client key mappings");
        } else {
            LogUtils.getLogger().error("TRAINMOD CLIENT SMOKE FAILED: {}", failure);
        }
        if (System.getProperty("trainmod.clientFixture") != null) client.stop();
    }
}
