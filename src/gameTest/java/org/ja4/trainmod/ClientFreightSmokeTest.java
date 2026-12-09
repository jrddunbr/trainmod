package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
final class ClientFreightSmokeTest {
    private static int ticks;
    private static int action;
    private static RailwayConsole.Page previous;
    private static volatile BlockPos controller;
    private static volatile BlockPos far;
    private static volatile BlockPos unloader;
    private static volatile boolean saved;
    private static boolean checkingPlacement;
    private static boolean screenshotPending;
    private static int serviceAction;

    @SubscribeEvent
    static void tick(ClientTickEvent.Post event) {
        if (!Boolean.getBoolean("trainmod.clientFreightSmoke")) return;
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (server == null || client.level == null || client.player == null) return;
        var user = client.player.getUUID();
        if (++ticks == 25) server.execute(() -> {
            var player = server.getPlayerList().getPlayer(user);
            var level = player.level();
            var rail = player.blockPosition().offset(0, 2, 2);
            CatenaryPowerGameTest.straightLine(level, rail, -9, 16);
            var loader = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.FLUID_LOADER).get();
            loader.place(level, player, rail, Direction.SOUTH);
            loader.place(level, player, rail.south(10), Direction.SOUTH);
            Trainmod.CARGO_STATIONS.get(CargoStation.Kind.FLUID_UNLOADER).get().place(level, player, rail.north(4), Direction.SOUTH);
            controller = rail.west();
            StationDestinations.get(level).update(level, rail.east(2).above(), "Quarry",
                Vec3.atLowerCornerOf(Direction.WEST.getUnitVec3i()), UUID.randomUUID(), true);
            far = rail.south(10).west();
            unloader = rail.north(4).west();
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.FREIGHT_SCHEDULE.get()));
            RailwayConsole.freightSchedule(player, InteractionHand.MAIN_HAND);
        });
        if (ticks > 320) {
            LogUtils.getLogger().error("TRAINMOD FREIGHT CLIENT FAILED after action {} with screen {}", action, previous);
            client.stop();
            return;
        }
        if (checkingPlacement) {
            if (client.gui.screen() instanceof Rs3Screen screen) {
                checkServiceControls(client, screen);
                return;
            }
            if (!screenshotPending && client.gui.screen() instanceof CargoStationScreen cargo) {
                var placement = cargo.getMenu().placement();
                if (placement != null && placement.status().getString().contains("Ready to load")
                    && placement.track().getString().contains("Quarry")) {
                    screenshotPending = true;
                    Screenshot.grab(client.gameDirectory, "cargo-placement.png", client.gameRenderer.mainRenderTarget(), 1,
                        ignored -> server.execute(() -> {
                            var player = server.getPlayerList().getPlayer(user);
                            var rs3 = RailwayGameTests.vehicle(player.level(), TrainVehicle.Kind.LOCOMOTIVE, controller.east().south(4));
                            rs3.installService(player.getMainHandItem().get(Trainmod.FREIGHT_ROUTE.get()));
                            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
                            player.setShiftKeyDown(true);
                            rs3.interact(player, InteractionHand.MAIN_HAND, Vec3.ZERO);
                            player.setShiftKeyDown(false);
                        }));
                }
            }
            return;
        }
        if (!(client.gui.screen() instanceof RailwayConsoleScreen screen) || screen.page().freight() == null) return;
        if (screen.page() != previous && action < 9) {
            var editor = screen.page().freight();
            var labels = editor.rows().stream().map(RailwayConsole.FreightRow::label).toList();
            var choice = switch (action) {
                case 0 -> choice(editor.footer(), "+ Pickup");
                case 1 -> rowChoice(editor, "Priority order", 1);
                case 2 -> rowChoice(editor, "+ Add site", 1);
                case 3 -> has(labels, controller) && has(labels, far) && !has(labels, unloader) ? editor.nearby() : null;
                case 4 -> {
                    if (!has(labels, controller) || has(labels, far) || has(labels, unloader)) yield null;
                    input(screen).setValue("QuArRy");
                    yield editor.submit();
                }
                case 5 -> {
                    if (labels.size() != 1 || !has(labels, controller)) yield null;
                    input(screen).setValue("");
                    yield editor.nearby();
                }
                case 6 -> {
                    if (!has(labels, far)) yield null;
                    input(screen).setValue(controller.toShortString());
                    yield editor.submit();
                }
                case 7 -> labels.size() == 1 && has(labels, controller) ? rowChoice(editor, "Add", 1) : null;
                case 8 -> editor.rows().stream().anyMatch(row -> row.depth() == 2 && row.label().contains(controller.toShortString()))
                    ? choice(editor.footer(), "Save") : null;
                default -> null;
            };
            if (choice == null) return;
            previous = screen.page();
            screen.send(choice.action());
            action++;
        } else if (action == 9 && screen.page() != previous) {
            action++;
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(user);
                var route = player.getMainHandItem().get(Trainmod.FREIGHT_ROUTE.get());
                saved = route != null && route.steps().size() == 1 && route.steps().getFirst().roundRobin()
                    && route.steps().getFirst().sites().getFirst().pos().equals(controller);
            });
        } else if (saved) {
            saved = false;
            checkingPlacement = true;
            Screenshot.grab(client.gameDirectory, "freight-schedule.png", client.gameRenderer.mainRenderTarget(), 1,
                ignored -> server.execute(() -> {
                    var player = server.getPlayerList().getPlayer(user);
                    var level = player.level();
                    var state = level.getBlockState(controller);
                    if (state.getBlock() instanceof CargoStation station) {
                        var hit = new BlockHitResult(Vec3.atCenterOf(controller), Direction.UP, controller, false);
                        station.useWithoutItem(state, level, controller, player, hit);
                    }
                }));
        }
    }

    private static void checkServiceControls(Minecraft client, Rs3Screen screen) {
        var menu = screen.getMenu();
        if (serviceAction == 0 && menu.stopped() && menu.crewAssigned()) {
            serviceAction++;
            client.gameMode.handleInventoryButtonClick(menu.containerId, Rs3Menu.START_SERVICE);
        } else if (serviceAction == 1 && menu.automatic()) {
            serviceAction++;
        } else if (serviceAction == 2 && menu.automatic()) {
            serviceAction++;
            Screenshot.grab(client.gameDirectory, "rs3-service-controls.png", client.gameRenderer.mainRenderTarget(), 1,
                ignored -> client.execute(() -> client.gameMode.handleInventoryButtonClick(menu.containerId, Rs3Menu.SWITCH_TO_MANUAL)));
        } else if (serviceAction == 3 && !menu.automatic() && !menu.crewAssigned() && menu.hasSchedule()) {
            LogUtils.getLogger().info("TRAINMOD FREIGHT CLIENT PASSED schedule editing and round-robin configuration, cargo placement, and RS3 service controls");
            client.stop();
        }
    }

    private static EditBox input(RailwayConsoleScreen screen) {
        return screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
    }

    private static boolean has(List<String> labels, BlockPos pos) {
        return labels.stream().anyMatch(label -> label.contains(pos.toShortString()));
    }

    private static RailwayConsole.Choice rowChoice(RailwayConsole.FreightEditor editor, String label, int depth) {
        return editor.rows().stream().filter(row -> row.depth() == depth).flatMap(row -> row.controls().stream())
            .filter(choice -> choice.label().equals(label)).findFirst().orElse(null);
    }

    private static RailwayConsole.Choice choice(List<RailwayConsole.Choice> options, String label) {
        return options.stream().filter(choice -> choice.label().equals(label)).findFirst().orElse(null);
    }
}
