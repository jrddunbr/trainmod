package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Trainmod.ID)
final class ClientTrafficSmokeTest {
    private static final boolean ENABLED = Boolean.getBoolean("trainmod.clientTrafficSmoke");
    private static final boolean SAVED = Boolean.getBoolean("trainmod.clientSavedTraffic");
    private static int phase;
    private static int ticks;
    private static int delay;
    private static int edits;
    private static volatile BlockPos board;
    private static BlockPos signal;
    private static UUID trolley;

    private ClientTrafficSmokeTest() {}

    @SubscribeEvent
    static void tick(ClientTickEvent.Post event) {
        if (!ENABLED) return;
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (server == null || client.player == null || client.level == null) return;
        if (++ticks > 400) {
            Object screen = client.gui.screen();
            if (screen instanceof RailwayConsoleScreen console) screen = console.page();
            LogUtils.getLogger().error("TRAINMOD TRAFFIC CLIENT FAILED at phase {} with screen {}", phase, screen);
            client.stop();
            return;
        }
        if (delay > 0) {
            delay--;
            return;
        }
        UUID user = client.player.getUUID();
        if (SAVED) {
            existingTower(client, server, user);
            return;
        }
        if (phase == 0 && ticks > 25 && client.gui.screen() == null) {
            phase++;
            server.execute(() -> setup(server.getPlayerList().getPlayer(user)));
            return;
        }
        if (phase == 12 && client.gui.screen() == null) {
            Screenshot.grab(client.gameDirectory, "ctc-equipment.png", client.gameRenderer.mainRenderTarget(), 1,
                result -> LogUtils.getLogger().info("{}", result.getString()));
            server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set midnight"));
            phase++;
            delay = 20;
            return;
        }
        if (phase == 13 && client.gui.screen() == null) {
            Screenshot.grab(client.gameDirectory, "ctc-signals-night.png", client.gameRenderer.mainRenderTarget(), 1,
                result -> LogUtils.getLogger().info("{}", result.getString()));
            phase++;
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(user);
                if (!(player.level().getEntity(trolley) instanceof TrainVehicle car)) return;
                var lever = car.currentFrame(car.position()).world(new Vec3(0, 1.24, 1.32)).subtract(car.position());
                player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                car.interact(player, InteractionHand.MAIN_HAND, lever);
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(net.minecraft.world.item.Items.COMPASS));
                car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.4, 0.85, 0));
            });
            return;
        }
        if (phase == 28 && client.gui.screen() == null) {
            if (!(client.hitResult instanceof net.minecraft.world.phys.EntityHitResult hit)
                || !(hit.getEntity() instanceof TrainVehicle car) || !car.getUUID().equals(trolley)
                || !car.timetableName().equals("Quarry Shuttle")
                || car.nextTimetableStop().stream().noneMatch(stop -> stop.getString().equals("Depot"))) return;
            Screenshot.grab(client.gameDirectory, "timetable-hover.png", client.gameRenderer.mainRenderTarget(), 1,
                result -> LogUtils.getLogger().info("{}", result.getString()));
            phase = 7;
            openEquipment(server, user, signal);
            return;
        }
        if (!(client.gui.screen() instanceof RailwayConsoleScreen screen)) return;
        switch (phase) {
            case 1 -> {
                if (screen.page().editor() == null || screen.page().field().isBlank()) return;
                for (var child : screen.children()) if (child instanceof net.minecraft.client.gui.components.EditBox field)
                    field.setValue("Quarry Shuttle");
                if (add(screen, "+ Quarry")) phase++;
            }
            case 2 -> {
                if (stops(screen, "1. Quarry") && "Quarry Shuttle".equals(screen.page().field()) && add(screen, "+ Depot")) phase++;
            }
            case 3 -> arrangeRoute(client, screen);
            case 4 -> {
                phase++;
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(user);
                    var route = player.getMainHandItem().get(Trainmod.TIMETABLE_ROUTE.get());
                    if (route == null || route.stops().size() != 3 || !route.closed() || route.loop() || !route.name().equals("Quarry Shuttle")) return;
                    if (player.level().getEntity(trolley) instanceof TrainVehicle car) {
                        car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.4, 0.85, 0));
                    }
                });
            }
            case 5 -> {
                if (screen.page().title().equals("Motor coach timetable") && choose(screen, "1. Quarry")) delay = 10;
            }
            case 6 -> {
                phase = 28;
                delay = 20;
                screen.onClose();
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(user);
                    if (player.level().getEntity(trolley) instanceof TrainVehicle car) {
                        var hit = car.currentFrame(car.position()).world(new Vec3(0, 1.24, 1.32)).subtract(car.position());
                        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                        car.interact(player, InteractionHand.MAIN_HAND, hit);
                        if (!car.trolleyRunning()) return;
                        var pos = car.position();
                        player.teleportTo(player.level(), pos.x - 2, car.getY(), pos.z, Set.of(), -90, 30, true);
                    }
                });
            }
            case 7 -> {
                var option = screen.page().choices().stream().filter(choice -> choice.label().startsWith("Tower ")).findFirst();
                if (option.isPresent() && choose(screen, option.get().label())) delay = 10;
            }
            case 8 -> {
                phase++;
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(user);
                    var level = player.level();
                    if (TrafficControl.get(level).device(signal) != null) {
                        level.removeBlock(board, false);
                        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
                        RailwayConsole.board(player, board);
                    }
                });
            }
            case 9 -> {
                if (screen.page().title().equals("Restore CTC tower") && screen.page().choices().size() == 2) {
                    screen.send(screen.page().choices().getLast().action());
                    delay = 5;
                } else if (screen.page().refresh() && screen.page().choices().size() == 3) {
                    screen.send(screen.page().choices().getLast().action());
                    delay = 5;
                } else if (screen.page().refresh() && screen.page().nodes().size() == 3
                    && screen.page().nodes().stream().anyMatch(node -> node.interlocking().equals("Summit"))
                    && screen.page().edges().stream().flatMap(edge -> edge.stations().stream())
                        .anyMatch(label -> label.name().equals("Yard Lead") && label.trackLength() > 0)
                    && screen.page().edges().stream().flatMap(edge -> edge.stations().stream()).anyMatch(label -> label.name().equals("Depot")))
                    choose(screen, "Switch to manual");
            }
            case 10 -> {
                if (screen.page().note().equals("Manual dispatch") && screen.page().nodes().stream().allMatch(node -> node.action() >= 0)
                    && screen.page().nodes().stream().anyMatch(node -> node.label().startsWith("Summit W1  |  Normal"))
                    && screen.page().edges().stream().anyMatch(edge -> edge.unselectedFrom() || edge.unselectedTo())
                    && clickSignal(screen, "S1")) {
                    phase = 26;
                    delay = 5;
                }
            }
            case 26 -> {
                if (screen.page().nodes().stream().anyMatch(node -> node.label().equals("S1  |  CLEAR"))
                    && clickSignal(screen, "S1")) phase++;
            }
            case 27 -> {
                if (screen.page().nodes().stream().anyMatch(node -> node.label().equals("S1  |  STOP | Held at stop"))) phase = 11;
            }
            case 11 -> {
                Screenshot.grab(client.gameDirectory, "ctc-board.png", client.gameRenderer.mainRenderTarget(), 1,
                    result -> LogUtils.getLogger().info("{}", result.getString()));
                screen.resize(screen.width, 166);
                var points = screen.children().stream().filter(child -> child instanceof net.minecraft.client.gui.components.Button button
                    && button.getMessage().getString().equals("W1")).map(net.minecraft.client.gui.components.Button.class::cast)
                    .findFirst().orElseThrow();
                int unscrolled = points.getY();
                for (int i = 0; i < 16; i++) {
                    screen.mouseScrolled(screen.width / 2.0, 85, 0, -0.5);
                    double x = points.getX() + points.getWidth() / 2.0, y = points.getY() + points.getHeight() / 2.0;
                    var click = new net.minecraft.client.input.MouseButtonEvent(x, y, new net.minecraft.client.input.MouseButtonInfo(
                        com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, 0));
                    if (points.getY() < unscrolled && points.isMouseOver(x, y) && screen.mouseClicked(click, false)
                        && screen.getFocused() == points) {
                        screen.mouseReleased(click);
                        phase = 17;
                        return;
                    }
                }
                LogUtils.getLogger().error("TRAINMOD TRAFFIC CLIENT FAILED to scroll to and operate Summit W1");
                client.stop();
            }
            case 17 -> {
                if (screen.page().nodes().stream().noneMatch(node -> node.label().startsWith("Summit W1  |  Reverse"))) return;
                screen.onClose();
                phase = 12;
                delay = 15;
                server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(user);
                    var camera = Vec3.atBottomCenterOf(board.east(2).north(5));
                    player.teleportTo(player.level(), camera.x, camera.y, camera.z, Set.of(), 0, 2, true);
                });
            }
            case 14 -> {
                if (screen.page().note().endsWith("Yard Lead")) {
                    choose(screen, "Track coordinates…");
                } else if (choose(screen, "Track · Yard Lead")) {
                    phase = 14;
                }
            }
            case 15 -> {
                if (!screen.page().title().equals("Track destination")) return;
                var route = screen.page().choices().stream().filter(choice -> choice.label().startsWith("Route 2")).findFirst();
                if (route.isPresent()) {
                    choose(screen, route.get().label());
                } else if (screen.page().field().isEmpty()) {
                    for (var child : screen.children()) if (child instanceof net.minecraft.client.gui.components.EditBox field)
                        field.setValue(board.east(4).south(2).toShortString());
                    screen.send(screen.page().choices().getFirst().action());
                    delay = 5;
                }
            }
            case 16 -> {
                if (screen.page().note().endsWith("Track at " + board.east(4).south(2).toShortString())) {
                    phase = 18;
                    openEquipment(server, user, board.east(3).south(2));
                }
            }
            case 18 -> choose(screen, "Name switch…");
            case 19 -> {
                if (screen.page().title().equals("Switch name")) {
                    submitName(screen, "Quarry points");
                    phase++;
                }
            }
            case 20 -> {
                if (screen.page().note().startsWith("Quarry points · ")
                    && client.level.getBlockEntity(board.east(3).south(2)) instanceof DispatchLabel stand
                    && stand.displayName().equals("Quarry points")) {
                    phase++;
                    openEquipment(server, user, signal);
                }
            }
            case 21 -> choose(screen, "Name signal…");
            case 22 -> {
                if (screen.page().title().equals("Signal name")) {
                    submitName(screen, "Quarry home");
                    phase++;
                }
            }
            case 23 -> {
                if (screen.page().note().startsWith("Quarry home · ")
                    && client.level.getBlockEntity(signal) instanceof DispatchLabel lamp && lamp.displayName().equals("Quarry home")) {
                    phase++;
                    server.execute(() -> {
                        var player = server.getPlayerList().getPlayer(user);
                        var level = player.level();
                        var root = board.east(4).north(4);
                        var bare = root.south(2);
                        var blue = root.south(13).east();
                        level.setBlockAndUpdate(bare, level.getBlockState(bare).setValue(TrackBlock.CONDITION, TrackBlock.Condition.UNBALLASTED));
                        level.setBlockAndUpdate(blue.below(), Blocks.STONE.defaultBlockState());
                        level.setBlockAndUpdate(blue, Trainmod.BLUE_SIGN.get().defaultBlockState()
                            .setValue(BlockStateProperties.HORIZONTAL_FACING, net.minecraft.core.Direction.WEST));
                        RailwayConsole.board(player, board);
                    });
                }
            }
            case 24 -> {
                var edges = screen.page().edges();
                if (edges.stream().anyMatch(edge -> edge.protection() == TrackProtection.Status.OUT_OF_SERVICE)
                    && edges.stream().anyMatch(edge -> edge.protection() == TrackProtection.Status.PROTECTED)) {
                    phase++;
                    delay = 12;
                }
            }
            case 25 -> {
                Screenshot.grab(client.gameDirectory, "ctc-track-protection.png", client.gameRenderer.mainRenderTarget(), 1,
                    result -> LogUtils.getLogger().info("{}", result.getString()));
                LogUtils.getLogger().info("TRAINMOD TRAFFIC CLIENT PASSED timetable, tower pairing, and dispatch board, including equipment names, coordinate destination, and blue protection");
                phase++;
                client.stop();
            }
            default -> {}
        }
    }

    private static boolean clickSignal(RailwayConsoleScreen screen, String name) {
        for (var child : screen.children()) if (child instanceof net.minecraft.client.gui.components.Button lamp
            && lamp.getMessage().getString().equals(name) && lamp.getWidth() == 7 && lamp.getHeight() == 7) {
            double x = lamp.getX() + 3, y = lamp.getY() + 3;
            var click = new net.minecraft.client.input.MouseButtonEvent(x, y, new net.minecraft.client.input.MouseButtonInfo(
                com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_LEFT, 0));
            if (!lamp.isActive() || !lamp.isMouseOver(x, y) || !screen.mouseClicked(click, false)) return false;
            screen.mouseReleased(click);
            return screen.getFocused() == lamp;
        }
        return false;
    }

    private static void openEquipment(net.minecraft.client.server.IntegratedServer server, UUID user, BlockPos pos) {
        server.execute(() -> {
            var player = server.getPlayerList().getPlayer(user);
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.CTC_TERMINAL.get()));
            RailwayConsole.pairing(player, pos, InteractionHand.MAIN_HAND);
        });
    }

    private static void submitName(RailwayConsoleScreen screen, String name) {
        for (var child : screen.children()) if (child instanceof net.minecraft.client.gui.components.EditBox field) field.setValue(name);
        screen.send(screen.page().choices().getFirst().action());
    }

    private static void existingTower(Minecraft client, net.minecraft.client.server.IntegratedServer server, UUID user) {
        if (phase == 0 && ticks > 25 && client.gui.screen() == null) {
            phase++;
            delay = 80;
            client.getTutorial().setStep(TutorialSteps.NONE);
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(user);
                String name = System.getProperty("trainmod.clientTrafficTower", "");
                for (var level : server.getAllLevels()) {
                    var traffic = TrafficControl.get(level);
                    var tower = traffic.towers().stream().filter(candidate -> name.isEmpty() || candidate.name().equalsIgnoreCase(name))
                        .findFirst().orElse(null);
                    if (tower == null) continue;
                    loadTowerTrack(level, traffic.devices(tower.id()));
                    var near = Vec3.atBottomCenterOf(tower.pos().east(2));
                    player.teleportTo(level, near.x, near.y, near.z, Set.of(), 90, 0, true);
                    board = tower.pos();
                    return;
                }
                LogUtils.getLogger().error("TRAINMOD TRAFFIC CLIENT FAILED to find tower {}", name);
            });
        } else if (phase == 1 && board != null) {
            phase++;
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(user);
                RailwayConsole.board(player, board);
            });
        } else if (phase == 2 && client.gui.screen() instanceof RailwayConsoleScreen screen && !screen.page().edges().isEmpty()) {
            LogUtils.getLogger().info("Captured tower {} with {} devices and {} sections", screen.page().title(),
                screen.page().nodes().size(), screen.page().edges().size());
            phase++;
            delay = 12;
        } else if (phase == 3) {
            Screenshot.grab(client.gameDirectory, "ctc-saved-board.png", client.gameRenderer.mainRenderTarget(), 1,
                result -> LogUtils.getLogger().info("{}", result.getString()));
            phase++;
            delay = 8;
        } else if (phase == 4) {
            LogUtils.getLogger().info("TRAINMOD SAVED TRAFFIC CLIENT PASSED board capture");
            phase++;
            client.stop();
        }
    }

    private static void loadTowerTrack(ServerLevel level, java.util.List<TrafficControl.Device> devices) {
        var chunks = new java.util.HashSet<ChunkPos>();
        var rails = devices.stream().map(TrafficControl.Device::rail).distinct().toList();
        for (int i = 0; i < rails.size(); i++) {
            var from = rails.get(i);
            chunks.add(ChunkPos.containing(from));
            for (int j = i + 1; j < rails.size(); j++) {
                var to = rails.get(j);
                int dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
                int steps = Math.max(Math.abs(dx), Math.abs(dz));
                if (steps == 0 || steps > 128 || dx != 0 && dz != 0 && Math.abs(dx) != Math.abs(dz)) continue;
                for (int step = 0; step < steps; step += 8)
                    chunks.add(ChunkPos.containing(from.offset(step * dx / steps, 0, step * dz / steps)));
            }
        }
        for (var chunk : chunks) {
            level.setChunkForced(chunk.x(), chunk.z(), true);
            level.getChunk(chunk.x(), chunk.z());
        }
    }

    private static void arrangeRoute(Minecraft client, RailwayConsoleScreen screen) {
        var editor = screen.page().editor();
        if (editor == null) return;
        if (edits == 0 && editor.loop() && stops(screen, "1. Quarry", "2. Depot") && editor.save() < 0 && add(screen, "+ Quarry")) edits++;
        else if (edits == 1 && stops(screen, "1. Quarry", "2. Depot", "3. Quarry") && add(screen, "+ Depot")) edits++;
        else if (edits == 2 && stops(screen, "1. Quarry", "2. Depot", "3. Quarry", "4. Depot")) {
            screen.send(editor.stops().get(3).up());
            edits++;
        } else if (edits == 3 && stops(screen, "1. Quarry", "2. Depot", "3. Depot", "4. Quarry")) {
            screen.send(editor.stops().get(2).delete());
            edits++;
        } else if (edits == 4 && stops(screen, "1. Quarry", "2. Depot", "3. Quarry") && editor.loop()) {
            screen.send(editor.toggleLoop());
            edits++;
        } else if (edits == 5 && !editor.loop() && editor.save() >= 0) {
            Screenshot.grab(client.gameDirectory, "timetable.png", client.gameRenderer.mainRenderTarget(), 1,
                result -> LogUtils.getLogger().info("{}", result.getString()));
            screen.send(editor.save());
            phase++;
            delay = 12;
        }
    }

    private static boolean stops(RailwayConsoleScreen screen, String... labels) {
        var editor = screen.page().editor();
        return editor != null && editor.stops().stream().map(RailwayConsole.StopRow::label).toList().equals(java.util.List.of(labels));
    }

    private static boolean add(RailwayConsoleScreen screen, String label) {
        var editor = screen.page().editor();
        if (editor == null) return false;
        var station = editor.stations().stream().filter(choice -> choice.label().equals(label)).findFirst();
        station.ifPresent(choice -> screen.send(choice.action()));
        return station.isPresent();
    }

    private static boolean choose(RailwayConsoleScreen screen, String text) {
        var choice = screen.page().choices().stream().filter(option -> option.label().equals(text)).findFirst();
        if (choice.isEmpty()) return false;
        screen.send(choice.get().action());
        phase++;
        return true;
    }

    private static void setup(ServerPlayer player) {
        var level = player.level();
        var root = player.blockPosition().offset(3, 0, 0);
        CatenaryPowerGameTest.straightLine(level, root, 0, 5);
        RailwayGameTests.piece(level, root.south(6), TrackGeometry.Kind.TURNOUT_45, 0, true);
        CatenaryPowerGameTest.straightLine(level, root, 11, 16);
        var location = root.south(2).east().above();
        level.setBlockAndUpdate(location.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(location, Trainmod.TRACK_LOCATION_SIGN.get().defaultBlockState()
            .setValue(net.minecraft.world.level.block.StandingSignBlock.ROTATION, 4));
        var label = (StationSign.Board) level.getBlockEntity(location);
        var front = net.minecraft.world.level.block.entity.SignTextSlot.FRONT;
        label.setText(label.getText(front).asMutable().setLine(0, net.minecraft.network.chat.Component.literal("Yard Lead")).asImmutable(),
            front);
        var destinations = StationDestinations.get(level);
        destinations.update(level, root.south(3).west(2).above(), "Quarry", new Vec3(1, 0, 0), UUID.randomUUID());
        destinations.update(level, root.south(12).west(2).above(), "Depot", new Vec3(1, 0, 0), UUID.randomUUID());
        trolley = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TROLLEY, root.south(3)).getUUID();
        board = root.west(4).south(4);
        signal = root.west().south(5);
        BlockPos hanging = root.south(10).above(4);
        BlockPos whistle = root.south(2).west();
        level.setBlockAndUpdate(whistle.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(whistle, Trainmod.WHISTLE_BOARD.get().defaultBlockState()
            .setValue(BlockStateProperties.HORIZONTAL_FACING, net.minecraft.core.Direction.EAST));
        level.setBlockAndUpdate(board, Trainmod.CTC_BOARD.get().defaultBlockState());
        level.setBlockAndUpdate(signal.below(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(signal, Trainmod.SEARCHLIGHT.get().defaultBlockState());
        level.setBlockAndUpdate(hanging.above(), Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(hanging, Trainmod.POSITION_SIGNAL.get().defaultBlockState().setValue(BlockStateProperties.HANGING, true));
        BlockPos stand = root.south(6).west();
        level.setBlockAndUpdate(stand, Trainmod.STAND.get().defaultBlockState());
        BlockPos marker = stand.west(2);
        var signs = InterlockingSigns.get(level);
        UUID markerId = UUID.randomUUID();
        signs.update(marker, markerId, "Summit");
        signs.toggle(stand, markerId);
        var control = TrafficControl.get(level);
        var junction = RailwayBlocks.Stand.connection(level, stand);
        control.pair(level, stand, control.towerAt(board), junction.position(), 0, 0, 0);
        var target = TrafficSignal.bindings(level, hanging).getFirst();
        control.pair(level, hanging, control.towerAt(board), target.rail(), target.route(), target.direction(), target.distance());
        var viewing = Vec3.atBottomCenterOf(root.west(3).south(2));
        player.teleportTo(level, viewing.x, viewing.y, viewing.z, Set.of(), -60, 0, true);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.TIMETABLE.get()));
        RailwayConsole.timetable(player, InteractionHand.MAIN_HAND);
    }
}
