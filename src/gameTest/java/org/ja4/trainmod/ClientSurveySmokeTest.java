package org.ja4.trainmod;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
final class ClientSurveySmokeTest {
    private static final String LINE = "Forest Main Track 2";
    private static final String SIGNAL_NAME = LINE + " DP 3.4 East";
    private static final String SWITCH_NAME = LINE + " CP 3.6";
    private static final String DETECTOR_NAME = "Forest Main Track 2 Detector";
    private static final int DETECTOR_MILEPOST = 3400;
    private static volatile BlockPos origin;
    private static int step;
    private static int ticks;

    @SubscribeEvent
    static void tick(ClientTickEvent.Pre event) {
        if (!Boolean.getBoolean("trainmod.clientSurveySmoke") || step < 0) return;
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (client.player == null || client.level == null || server == null) return;
        if (++ticks > 360) {
            LogUtils.getLogger().error("Survey smoke test timed out at step {} with screen {}", step, client.gui.screen());
            step = -1;
            client.stop();
            return;
        }
        var user = client.player.getUUID();
        if (step == 0) {
            step++;
            server.execute(() -> {
                var player = server.getPlayerList().getPlayer(user);
                var level = player.level();
                var post = player.blockPosition();
                var base = post.above();
                level.setBlockAndUpdate(post, Trainmod.DECAPOST.get().defaultBlockState());
                ((Decapost.Marker) level.getBlockEntity(post)).configure(30, LINE);
                var originalYaw = player.getYRot();
                var secondPost = post.east(2);
                player.setYRot(45);
                var postStack = new ItemStack(Trainmod.DECAPOST.get());
                var placement = new BlockPlaceContext(player, InteractionHand.MAIN_HAND, postStack,
                    new BlockHitResult(Vec3.atCenterOf(secondPost), Direction.UP, secondPost, false));
                var diagonalPost = Trainmod.DECAPOST.get().getStateForPlacement(placement);
                player.setYRot(originalYaw);
                if (diagonalPost == null || Decapost.yaw(diagonalPost) != 45) {
                    throw new IllegalStateException("A decapost placed facing 45 degrees must be diagonal");
                }
                level.setBlockAndUpdate(secondPost, diagonalPost);
                level.setBlockAndUpdate(post.east(2).south(2), Trainmod.DEFECT_DETECTOR.get().defaultBlockState());
                RailwayGameTests.piece(level, post.south(3).west(), TrackGeometry.Kind.TURNOUT_45, 0, true);
                level.setBlockAndUpdate(post.south(3), Trainmod.STAND.get().defaultBlockState());
                var signal = Trainmod.SEARCHLIGHT.get().defaultBlockState()
                    .setValue(TrafficSignal.FACING, Direction.WEST).setValue(TrafficSignal.TALL, true);
                level.setBlockAndUpdate(post.east(4), signal);
                level.setBlockAndUpdate(base.east(4), signal.setValue(TrafficSignal.SEGMENT, 1));
                level.setBlockAndUpdate(base.above().east(4), signal.setValue(TrafficSignal.SEGMENT, 2));
                level.setBlockAndUpdate(post.east(4).below(), Blocks.STONE.defaultBlockState());
                player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Trainmod.TAPE_MEASURE.get()));
                origin = post;
            });
            return;
        }
        if (origin == null || !client.player.getMainHandItem().is(Trainmod.TAPE_MEASURE.get())) return;
        var screen = client.gui.screen() instanceof RailwayConsoleScreen console ? console : null;
        var tape = client.player.getMainHandItem();
        var anchor = tape.get(Trainmod.TAPE_ANCHOR.get());
        switch (step) {
            case 1 -> {
                if (ticks >= 25 && client.level.getBlockEntity(origin) instanceof Decapost.Marker marker && marker.meters() == 30) {
                    use(client, origin);
                    step++;
                }
            }
            case 2 -> {
                if (choose(screen, "Pair to this post")) step++;
                else if (screen == null && ticks % 20 == 0) use(client, origin);
            }
            case 3 -> {
                if (("Tape Measure (" + LINE + " DP 3)").equals(tape.getHoverName().getString())
                    && screen != null && new RailwayConsole.Survey("3", LINE, false).equals(screen.page().survey())) {
                    screen.onClose();
                    client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
                    step++;
                }
            }
            case 4 -> {
                if (screen != null && "Tape Measure".equals(screen.page().title())
                    && new RailwayConsole.Survey("3", LINE, false).equals(screen.page().survey())) {
                    closeAndUse(client, screen, origin.east(4).above());
                    step++;
                }
            }
            case 5 -> {
                if (screen != null && "Signal name".equals(screen.page().title())
                    && new RailwayConsole.Survey("3.4", LINE, false).equals(screen.page().survey())
                    && save(screen, SIGNAL_NAME, SIGNAL_NAME, "T1 and Save")) step++;
            }
            case 6 -> {
                if (client.level.getBlockEntity(origin.east(4)) instanceof DispatchLabel label
                    && (SIGNAL_NAME + " T1").equals(label.displayName()) && "DP 3.4 East T1".equals(label.designation())) {
                    var hover = DispatchLabelRenderer.label(label, client.player.position(), 2);
                    if (hover == null || !LINE.equals(hover.name()) || !"DP 3.4 East T1".equals(hover.designation())) {
                        throw new IllegalStateException("The signal label must have distinct name and survey lines");
                    }
                    closeAndUse(client, screen, origin.east(2));
                    step++;
                }
            }
            case 7 -> {
                if (choose(screen, "Carry DP 3.2 here")) step++;
            }
            case 8 -> {
                if (anchor != null && anchor.pos().equals(origin.east(2)) && LINE.equals(anchor.line())) {
                    closeAndUse(client, screen, origin.east(2).south(2));
                    step++;
                }
            }
            case 9 -> {
                if (screen != null && "Defect detector name".equals(screen.page().title())
                    && save(screen, LINE + " DP 3.4", DETECTOR_NAME + " T2", "T3 and Save")) step++;
            }
            case 10 -> {
                if (screen != null && screen.page().note().equals("Saved " + DETECTOR_NAME + " T3.")
                    && (DETECTOR_NAME + " T3").equals(screen.page().field())) {
                    closeAndUse(client, screen, origin.south(3).west());
                    step++;
                }
            }
            case 11 -> {
                if (screen != null && "Switch name".equals(screen.page().title())
                    && save(screen, SWITCH_NAME, SWITCH_NAME, "Save")) step++;
            }
            case 12 -> {
                if (client.level.getBlockEntity(origin.south(3)) instanceof DispatchLabel label && SWITCH_NAME.equals(label.displayName())) {
                    step = -1;
                    server.execute(() -> {
                        var level = server.getPlayerList().getPlayer(user).level();
                        var control = TrafficControl.get(level);
                        var site = origin.east(2).south(2);
                        boolean named = control.detectorStatuses().stream().anyMatch(detector ->
                            detector.pos().equals(site) && control.detectorName(detector).equals(DETECTOR_NAME + " T3")
                                && detector.milepost() == DETECTOR_MILEPOST);
                        if (named && level.getBlockEntity(site) instanceof DefectDetector.Sensors sensors
                            && sensors.milepost == DETECTOR_MILEPOST
                            && sensors.trackName.equals(new DetectorAnnouncement.TrackName(DetectorAnnouncement.TrackKind.TRACK, 3))) {
                            LogUtils.getLogger().info("TRAINMOD SURVEY CLIENT PASSED pairing, carry, and equipment names");
                        } else {
                            LogUtils.getLogger().error("Surveyed detector did not save its name, measured milepost, and track number");
                        }
                        client.execute(client::stop);
                    });
                }
            }
            default -> throw new IllegalStateException("Unexpected survey smoke test step " + step);
        }
    }

    private static void closeAndUse(Minecraft client, RailwayConsoleScreen screen, BlockPos pos) {
        if (screen != null) screen.onClose();
        use(client, pos);
    }

    private static void use(Minecraft client, BlockPos pos) {
        client.gameMode.useItemOn(client.player, InteractionHand.MAIN_HAND,
            new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
    }

    private static boolean choose(RailwayConsoleScreen screen, String label) {
        if (screen == null) return false;
        for (var choice : screen.page().choices()) {
            if (choice.label().equals(label)) {
                screen.send(choice.action());
                return true;
            }
        }
        return false;
    }

    private static boolean save(RailwayConsoleScreen screen, String suggestion, String name, String action) {
        if (!suggestion.equals(screen.page().field())) {
            throw new IllegalStateException("Expected " + suggestion + ", got " + screen.page().field());
        }
        for (var child : screen.children()) if (child instanceof EditBox field) field.setValue(name);
        var choices = screen.page().choices().stream().map(RailwayConsole.Choice::label).toList();
        if (!screen.page().trackSaveOptions()
            || !choices.equals(java.util.List.of("Save", "T1 and Save", "T2 and Save", "T3 and Save", "T4 and Save"))) {
            throw new IllegalStateException("Expected the five survey save options");
        }
        var buttons = screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
            .filter(button -> choices.contains(button.getMessage().getString())).toList();
        if (!buttons.stream().map(button -> button.getMessage().getString()).toList().equals(choices)
            || buttons.get(1).getY() <= buttons.getFirst().getY()
            || buttons.subList(1, buttons.size()).stream().anyMatch(button -> button.getY() != buttons.get(1).getY())) {
            throw new IllegalStateException("Expected one Save beside the field and four track buttons below it");
        }
        return choose(screen, action);
    }
}
