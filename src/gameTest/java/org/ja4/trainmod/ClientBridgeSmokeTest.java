package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
final class ClientBridgeSmokeTest {
    private static final String SITE = System.getProperty("trainmod.clientBridgeSite");
    private static final List<String> FILES = SITE == null
        ? List.of("bridge-wide-steel.png", "bridge-steel-truss.png", "bridge-retained-ballast.png", "bridge-wide-diagonal.png",
            "bridge-car-paused.png", "bridge-car-active.png")
        : List.of("bridge-wide-steel.png", "bridge-steel-truss.png", "bridge-retained-ballast.png");
    private static final BridgeAlignment DIAGONAL = new BridgeAlignment(1, 1);
    private static BlockPos site;
    private static TrainVehicle bridgeCar;
    private static boolean ready;
    private static boolean started;
    private static int ticks;

    @SubscribeEvent
    static void tick(ClientTickEvent.Pre event) {
        if (!"bridges".equals(System.getProperty("trainmod.clientAdditionsSmoke"))) return;
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (client.player == null || server == null || client.gui.screen() != null) return;
        var id = client.player.getUUID();
        if (!started) {
            started = true;
            client.gui.hud.toggle();
            server.execute(() -> {
                try {
                    prepare(server.getPlayerList().getPlayer(id));
                    client.execute(() -> ready = true);
                } catch (RuntimeException error) {
                    LogUtils.getLogger().error("TRAINMOD BRIDGE CLIENT FAILED", error);
                    client.execute(client::stop);
                }
            });
        }
        if (!ready) return;
        int tick = ticks++;
        if (tick == 0 && !ClientDriveSmokeTest.checkCreativeInventory(client)) {
            LogUtils.getLogger().error("TRAINMOD BRIDGE CLIENT FAILED to populate the railway creative tabs");
            client.stop();
            return;
        }

        if (tick < FILES.size() * 80 && tick % 80 == 0) {
            int index = tick / 80;
            server.execute(() -> camera(server.getPlayerList().getPlayer(id), index));
        }
        if (tick < FILES.size() * 80 && tick % 80 == 65) {
            int index = tick / 80;
            if (index >= 4) {
                var cars = client.player.level().getEntitiesOfClass(TrainVehicle.class, new AABB(site.south(11)).inflate(2),
                    car -> car.kind == TrainVehicle.Kind.BRIDGE_CAR);
                if (cars.size() != 1 || cars.getFirst().bridgeEngineerActive() != (index == 5)) {
                    LogUtils.getLogger().error("TRAINMOD BRIDGE CLIENT FAILED to synchronize the bridge engineer");
                    client.stop();
                    return;
                }
            }
            Screenshot.grab(client.gameDirectory, FILES.get(tick / 80), client.gameRenderer.mainRenderTarget(), 1,
                message -> LogUtils.getLogger().info("{}", message.getString()));
        }
        if (tick == FILES.size() * 80) {
            LogUtils.getLogger().info("TRAINMOD BRIDGE CLIENT PASSED");
            client.stop();
        }
    }

    private static void prepare(ServerPlayer player) {
        var level = player.level();
        player.stopRiding();
        player.setGameMode(GameType.CREATIVE);
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        if (SITE == null) {
            site = new BlockPos(player.blockPosition().getX(), 34, player.blockPosition().getZ() + 22);
            for (int x = -12; x <= 12; x++) for (int z = -4; z <= 98; z++) {
                var floor = site.offset(x, -8, z);
                level.setBlock(floor, Blocks.STONE.defaultBlockState(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
                for (int depth = 1; depth <= 5; depth++) {
                    level.setBlock(floor.above(depth), Blocks.WATER.defaultBlockState(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
                }
            }
        } else {
            String[] xyz = SITE.split(",");
            site = new BlockPos(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]));
        }
        for (int index = 0; index < 3; index++) {
            var start = sampleStart(index);
            int length = index == 2 ? 17 : 24;
            for (int x : new int[]{-2, 2}) for (int z = -2; z <= 30; z += 8) level.getChunkAt(start.offset(x, 0, z));
            if (SITE == null) {
                for (int bank : new int[]{-1, length}) for (int side = -3; side <= 3; side++) {
                    for (int below = 0; below < 8; below++) {
                        level.setBlockAndUpdate(start.offset(side, -below, bank), Blocks.STONE.defaultBlockState());
                    }
                }
            }
            var survey = BridgeWork.survey(level, start, Direction.SOUTH);
            if (survey.depths().size() < length) throw new IllegalStateException("Bridge preview site too short at " + start
                + ", survey " + survey.depths() + ", obstruction "
                + (survey.obstruction() == null ? "none" : survey.obstruction().message().getString()));
            boolean farBank = SITE == null || survey.ends() && length == survey.depths().size();
            var section = new BridgeWork.Crossing(survey.depths().subList(0, length), farBank, null);
            var design = switch (index) {
                case 0 -> BridgeWork.Design.STEEL;
                case 1 -> BridgeWork.Design.TRUSS;
                default -> BridgeWork.Design.MASONRY;
            };
            var issue = BridgeWork.build(level, player, List.of(), start, Direction.SOUTH, section, design);
            if (issue != null) throw new IllegalStateException(issue.message().getString());
        }
        if (SITE == null) {
            var start = sampleStart(3);
            int length = 14;
            for (int row = -4; row <= length + 4; row++) {
                var deck = DIAGONAL.row(start, row);
                for (int side = -6; side <= 6; side++) {
                    var floor = deck.east(side).below(8);
                    level.getChunkAt(floor);
                    level.setBlockAndUpdate(floor, Blocks.STONE.defaultBlockState());
                    for (int depth = 1; depth <= 6; depth++) {
                        var material = row < 0 || row >= length ? Blocks.STONE : depth <= 5 ? Blocks.WATER : Blocks.AIR;
                        level.setBlock(floor.above(depth), material.defaultBlockState(), Block.UPDATE_SKIP_ALL_SIDEEFFECTS);
                    }
                    if (row < 0 || row >= length) {
                        level.setBlockAndUpdate(deck.east(side), Blocks.STONE.defaultBlockState());
                        level.setBlockAndUpdate(deck.east(side).below(), Blocks.STONE.defaultBlockState());
                    }
                }
            }
            var survey = BridgeWork.survey(level, start, DIAGONAL, 24);
            var issue = BridgeWork.build(level, player, List.of(), start, DIAGONAL, survey, BridgeWork.Design.STEEL);
            if (issue != null) throw new IllegalStateException(issue.message().getString());
            if (!level.getBlockState(DIAGONAL.row(start, 8)).getOptionalValue(WideGirder.DIAGONAL).orElse(false)) {
                throw new IllegalStateException("Bridge preview has no wide diagonal deck");
            }
        }
        var tracks = site.south(11).above();
        var car = Trainmod.VEHICLES.get(TrainVehicle.Kind.BRIDGE_CAR).get().create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
        if (car == null) throw new IllegalStateException("Unable to create bridge engineering car");
        var rail = RailNetwork.railAt(level, tracks);
        if (rail == null) throw new IllegalStateException("Bridge preview has no track");
        car.moveToRail(new RailNetwork.Position(rail, rail.path().length / 2, 1));
        level.addFreshEntity(car);
        bridgeCar = car;
        player.setGameMode(GameType.SPECTATOR);
    }

    private static BlockPos sampleStart(int index) {
        if (index == 3) return site.west(20).south(104);
        return site.south(38 * index + (index == 2 && SITE != null ? 1 : 0));
    }

    private static void camera(ServerPlayer player, int index) {
        if (index == 5) bridgeCar.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
        var center = index >= 4 ? bridgeCar.position().add(0, 1.0, 0)
            : Vec3.atCenterOf(index == 3 ? DIAGONAL.row(sampleStart(index), 7) : sampleStart(index).south(12));
        var eye = switch (index) {
            case 0 -> center.add(16, 7, 10);
            case 1 -> center.add(15, 4, 6);
            case 3 -> center.add(13, 8, -13);
            case 4, 5 -> center.add(3.25, 2.2, 2.9);
            default -> center.add(14, 7, -7);
        };
        var direction = center.subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
        float pitch = (float) Math.toDegrees(Math.atan2(-direction.y, direction.horizontalDistance()));
        player.teleportTo(player.level(), eye.x, eye.y - player.getEyeHeight(), eye.z, Set.of(), yaw, pitch, true);
    }
}
