package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
final class ClientCrossingSmokeTest {
    private static int bellCount;
    private static int bellsAfterLowering;
    private static boolean heardHorn;
    private static volatile int engineId;
    private static final SoundEventListener AUDIO = (sound, event, range, engineLoaded) -> {
        if (!sound.getIdentifier().getNamespace().equals(Trainmod.ID)) return;
        if (sound.getIdentifier().getPath().equals("crossing_bell")) bellCount++;
        if (sound.getIdentifier().getPath().equals("rs3_horn")) heardHorn = true;
    };
    private static volatile BlockPos site;
    private static volatile BlockPos diagonalSite;
    private static int ticks;
    private static int diagonalTicks;
    private static boolean started;
    private static boolean finished;

    @SubscribeEvent
    static void tick(ClientTickEvent.Pre event) {
        if (finished || !"crossings".equals(System.getProperty("trainmod.clientCrossingSmoke"))) return;
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (client.player == null || server == null || client.gui.screen() != null) return;
        if (!started) {
            started = true;
            client.gui.hud.toggle();
            client.getSoundManager().addListener(AUDIO);
            var id = client.player.getUUID();
            server.execute(() -> prepare(server.getPlayerList().getPlayer(id)));
        }
        if (diagonalSite != null) {
            tickDiagonal(client);
            return;
        }

        if (site == null) return;
        var west = client.level.getBlockEntity(site.offset(-1, 0, -1));
        var east = client.level.getBlockEntity(site.offset(4, 0, 2));
        if (!(west instanceof CrossingGate.Warning near) || !(east instanceof CrossingGate.Warning far)) return;
        if (++ticks == 45) {
            capture(client, "crossing-open.png");
            server.execute(() -> {
                var engine = RailwayGameTests.vehicle(server.overworld(), TrainVehicle.Kind.LOCOMOTIVE, site.east(3).south(4));
                engine.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
                engineId = engine.getId();
            });
        }
        if (ticks == 105) {
            capture(client, "crossing-closed.png");
            bellsAfterLowering = bellCount;
        }
        var playerId = client.player.getUUID();
        if (ticks == 140) {
            if (near.closure(1) < 0.99 || far.closure(1) < 0.99 || bellsAfterLowering == 0 || bellCount != bellsAfterLowering) {
                LogUtils.getLogger().error("TRAINMOD CROSSING CLIENT FAILED gate arms {}, {} and bell counts {}, {}",
                    near.closure(1), far.closure(1), bellsAfterLowering, bellCount);
                finish(client);
                return;
            }
            server.execute(() -> {
                var driver = server.getPlayerList().getPlayer(playerId);
                var engine = (TrainVehicle) server.overworld().getEntity(engineId);
                driver.setGameMode(GameType.CREATIVE);
                driver.setPos(engine.position());
                driver.startRiding(engine);
                RailwayGameTests.raiseThrottle(engine, driver, TrainControls.SPEED_STEPS);
            });
        }
        if (ticks > 140 && ticks < 225) {
            server.execute(() -> {
                if (server.overworld().getEntity(engineId) instanceof TrainVehicle engine) {
                    engine.receiveControls(server.getPlayerList().getPlayer(playerId), TrainControls.REVERSE);
                }
            });
        }
        if (ticks == 225) {
            boolean crossed = client.level.getEntity(engineId) instanceof TrainVehicle engine && engine.getZ() < site.getZ();
            if (!crossed || !heardHorn) {
                LogUtils.getLogger().error("TRAINMOD CROSSING CLIENT FAILED train crossed {}, heard crossing horn {}", crossed, heardHorn);
                finish(client);
                return;
            }
            server.execute(() -> prepareDiagonal(server.getPlayerList().getPlayer(playerId)));
        }
    }

    private static void tickDiagonal(Minecraft client) {
        var nearPos = diagonalSite.offset(-2, 0, 0);
        var farPos = diagonalSite.offset(3, 0, 1);
        if (!(client.level.getBlockEntity(nearPos) instanceof CrossingGate.Warning near)
            || !(client.level.getBlockEntity(farPos) instanceof CrossingGate.Warning far)) return;
        if (++diagonalTicks == 80) {
            capture(client, "crossing-diagonal-open.png");
            var server = client.getSingleplayerServer();
            server.execute(() -> RailwayGameTests.vehicle(server.overworld(), TrainVehicle.Kind.BATTERY_SHUNTER, diagonalSite.offset(2, 0, 2)));
        }
        if (diagonalTicks == 145) {
            capture(client, "crossing-diagonal-closed.png");
            boolean closed = near.closure(1) >= 0.99 && far.closure(1) >= 0.99;
            boolean angled = CrossingHeading.of(near.getBlockState()) == CrossingHeading.SOUTH_EAST
                && CrossingHeading.of(far.getBlockState()) == CrossingHeading.NORTH_WEST;
            boolean paved = CrossingDeck.coveredAxis(client.level, diagonalSite, client.level.getBlockState(diagonalSite))
                == CrossingHeading.NORTH_WEST;
            LogUtils.getLogger().info("TRAINMOD CROSSING CLIENT {} cardinal horn and bell, diagonal deck and both angled gates",
                closed && angled && paved ? "PASSED" : "FAILED");
            finish(client);
        }
    }

    private static void finish(Minecraft client) {
        finished = true;
        client.getSoundManager().removeListener(AUDIO);
        client.stop();
    }

    private static void prepare(ServerPlayer player) {
        var level = player.level();
        var server = level.getServer();
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
        var center = new BlockPos(player.blockPosition().getX() + 12, 6, player.blockPosition().getZ() + 8);
        for (int x = -7; x <= 11; x++) {
            for (int z = -8; z <= 8; z++) {
                level.setBlockAndUpdate(center.offset(x, -1, z), Blocks.SMOOTH_STONE.defaultBlockState());
            }
        }
        RailwayGameTests.piece(level, center.north(5), TrackGeometry.Kind.STRAIGHT_12, 0, true);
        RailwayGameTests.piece(level, center.east(3).north(5), TrackGeometry.Kind.STRAIGHT_12, 0, true);
        var ramp = Trainmod.CROSSING_RAMP.get().defaultBlockState();
        var flat = Trainmod.CROSSING_FLAT.get().defaultBlockState();
        for (int lane = 0; lane <= 1; lane++) {
            var track = center.south(lane);
            level.setBlockAndUpdate(track.west(), ramp.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.EAST));
            level.setBlockAndUpdate(track.east(), flat);
            level.setBlockAndUpdate(track.east(2), flat);
            level.setBlockAndUpdate(track.east(4), ramp.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.WEST));
        }
        var gate = Trainmod.CROSSING_GATE.get().defaultBlockState().setValue(CrossingGate.LENGTH, 2);
        level.setBlockAndUpdate(center.offset(-1, 0, -1), gate.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.SOUTH));
        level.setBlockAndUpdate(center.offset(4, 0, 2), gate.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH));

        view(player, Vec3.atCenterOf(center.offset(1, 0, 0)).add(0, 0.6, 0.5), new Vec3(-6.2, 3.9, -3.8));
        site = center;
    }

    private static void prepareDiagonal(ServerPlayer player) {
        var level = player.level();
        var center = site.east(35);
        for (int x = -8; x <= 8; x++) {
            for (int z = -8; z <= 8; z++) {
                level.setBlockAndUpdate(center.offset(x, -1, z), Blocks.SMOOTH_STONE.defaultBlockState());
            }
        }
        RailwayGameTests.piece(level, center.offset(-5, 0, -5), TrackGeometry.Kind.STRAIGHT_12, 14, true);
        var ramp = Trainmod.CROSSING_RAMP.get().defaultBlockState();
        var spruceRamp = Trainmod.SPRUCE_CROSSING_RAMP.get().defaultBlockState();
        for (int lane = 0; lane <= 1; lane++) {
            var track = center.offset(lane, 0, lane);
            level.setBlockAndUpdate(track.offset(-1, 0, 1), CrossingHeading.NORTH_EAST.apply(spruceRamp));
            level.setBlockAndUpdate(track.offset(1, 0, -1), CrossingHeading.SOUTH_WEST.apply(ramp));
        }
        var gate = Trainmod.CROSSING_GATE.get().defaultBlockState().setValue(CrossingGate.LENGTH, 2);
        level.setBlockAndUpdate(center.offset(-2, 0, 0), CrossingHeading.SOUTH_EAST.apply(gate));
        level.setBlockAndUpdate(center.offset(3, 0, 1), CrossingHeading.NORTH_WEST.apply(gate));
        view(player, Vec3.atCenterOf(center).add(0.5, 0.5, 0.5), new Vec3(-6.3, 4.4, -4.2));
        diagonalSite = center;
    }

    private static void view(ServerPlayer player, Vec3 target, Vec3 offset) {
        player.stopRiding();
        player.setGameMode(GameType.SPECTATOR);
        var eye = target.add(offset);
        var direction = target.subtract(eye);
        float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
        float pitch = (float) Math.toDegrees(Math.atan2(-direction.y, direction.horizontalDistance()));
        player.teleportTo(player.level(), eye.x, eye.y - player.getEyeHeight(), eye.z, Set.of(), yaw, pitch, true);
    }

    private static void capture(Minecraft client, String name) {
        Screenshot.grab(client.gameDirectory, name, client.gameRenderer.mainRenderTarget(), 1,
            message -> LogUtils.getLogger().info("{}", message.getString()));
    }
}
