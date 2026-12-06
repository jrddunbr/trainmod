package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.ja4.refrigerationcar.RefrigerationCar;

@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
final class ClientDriveSmokeTest {
    private enum Stage { WAIT_FOR_WORLD, WAIT_FOR_VEHICLE, THROTTLE, FORWARD, BACKWARD, DONE }

    private static Stage stage = Stage.WAIT_FOR_WORLD;
    private static volatile int engineId = -1;
    private static volatile int customCarId = -1;
    private static volatile int refrigerationCarId = -1;
    private static volatile double originZ;
    private static volatile BlockPos trackStart;
    private static double turnaround;
    private static int drivingTicks;
    private static int throttleTicks;
    private static boolean loweringThrottle;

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
                stage = Stage.WAIT_FOR_VEHICLE;
                var playerId = client.player.getUUID();
                server.execute(() -> prepare(server.getPlayerList().getPlayer(playerId)));
            }
            case WAIT_FOR_VEHICLE -> {
                if (client.player.getVehicle() instanceof TrainVehicle engine && engine.getId() == engineId
                    && client.level.getEntity(customCarId) instanceof TrainVehicle customCar
                    && client.level.getEntity(refrigerationCarId) instanceof TrainVehicle refrigerationCar
                    && client.level.getBlockState(bareBallast(trackStart).east(3)).is(Trainmod.BALLAST.get())
                    && client.level.getBlockState(risingCurve(trackStart).offset(4, 0, 9)).is(Trainmod.BALLAST.get())) {
                    if (!checkBallast(client)) {
                        finish(client, "ballast ends or three-block join");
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
                    LogUtils.getLogger().info("TRAINMOD CLIENT SMOKE PASSED: square ballast ends and turnout and rising curve joins");
                    stage = Stage.THROTTLE;
                }
            }
            case THROTTLE -> testThrottle(client);
            case FORWARD, BACKWARD -> drive(client);
            case DONE -> {}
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
        BlockPos switchEntry = raisedSwitch(start);
        for (BlockPos turnout : new BlockPos[]{switchEntry, switchEntry.east(3)}) {
            RailwayGameTests.piece(level, turnout, TrackGeometry.Kind.TURNOUT_45, 0, true);
            level.setBlockAndUpdate(turnout.below(), Trainmod.BALLAST.get().defaultBlockState());
        }
        BlockPos customTrack = start.offset(3, 0, 4);
        RailwayGameTests.straight(level, customTrack, 0);
        customCarId = CustomRailcarGameTest.spawnClientFixture(level, customTrack);
        BlockPos refrigerationTrack = start.offset(-3, 0, 4);
        RailwayGameTests.straight(level, refrigerationTrack, 0);
        refrigerationCarId = CustomRailcarGameTest.spawnClientFixture(level, refrigerationTrack, RefrigerationCar.CAR);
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

    private static BlockPos bareBallast(BlockPos start) { return start.offset(-12, -1, 8); }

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
