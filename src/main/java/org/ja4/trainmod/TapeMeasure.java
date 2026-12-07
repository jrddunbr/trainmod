package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Comparator;
import java.util.Locale;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class TapeMeasure extends Item {
    private static final Pattern TRACK_SUFFIX = Pattern.compile("(?:^| )(T[1-4])$", Pattern.CASE_INSENSITIVE);

    static String trackSuffix(String name) {
        var matcher = TRACK_SUFFIX.matcher(name);
        return matcher.find() ? matcher.group(1).toUpperCase(Locale.ROOT) : "";
    }

    static String withTrackSuffix(String name, String suffix) {
        String base = TRACK_SUFFIX.matcher(name).replaceFirst("").stripTrailing();
        return base.isEmpty() ? "" : base + " " + suffix;
    }

    record Anchor(Identifier dimension, BlockPos pos, double meters, String line) {
        static final Codec<Anchor> CODEC = RecordCodecBuilder.create(i -> i.group(
            Identifier.CODEC.fieldOf("dimension").forGetter(Anchor::dimension),
            BlockPos.CODEC.fieldOf("pos").forGetter(Anchor::pos),
            Codec.doubleRange(0, Decapost.MAX_METERS).fieldOf("meters").forGetter(Anchor::meters),
            Codec.STRING.fieldOf("line").forGetter(Anchor::line)
        ).apply(i, Anchor::new));

        static Anchor from(ServerLevel level, Decapost.Marker marker) {
            return new Anchor(level.dimension().identifier(), marker.getBlockPos(), marker.meters(), marker.line());
        }

        boolean in(ServerLevel level) { return dimension.equals(level.dimension().identifier()); }
        String name() { return "Decapost " + Decapost.format(meters); }
        String withLine(String designation) { return line.isBlank() ? designation : line + " " + designation; }

        double measure(BlockPos target) {
            return meters + Math.hypot((double) target.getX() - pos.getX(), (double) target.getZ() - pos.getZ());
        }
    }

    enum Equipment {
        SIGNAL("Signal", "DP"), SWITCH("Switch", "CP"), DETECTOR("Defect detector", "DP");

        final String label;
        final String abbreviation;

        Equipment(String label, String abbreviation) {
            this.label = label;
            this.abbreviation = abbreviation;
        }
    }

    record Target(BlockPos pos, Equipment equipment) {
        static @Nullable Target resolve(ServerLevel level, BlockPos clicked) {
            var state = level.getBlockState(clicked);
            return switch (state.getBlock()) {
                case TrafficSignal signal -> {
                    var base = TrafficSignal.base(clicked, state);
                    yield level.getBlockState(base).is(signal) ? new Target(base, Equipment.SIGNAL) : null;
                }
                case RailwayBlocks.Stand stand -> new Target(clicked, Equipment.SWITCH);
                case DefectDetector detector -> new Target(clicked, Equipment.DETECTOR);
                case TrackBlock.Turnout turnout -> {
                    var shape = turnout.shape(state);
                    int index = turnout.index(state);
                    if (index >= shape.cells().size()) yield null;
                    var offset = shape.cells().get(index);
                    var root = clicked.subtract(offset);
                    var points = SwitchLayout.of(turnout.kind, shape).panels().stream()
                        .min(Comparator.comparingDouble(panel -> panel.control().distSqr(offset)))
                        .map(panel -> root.offset(panel.control())).orElse(null);
                    if (points == null || !level.isLoaded(points)
                        || !RailNetwork.matches(state, level.getBlockState(points), shape.cells().indexOf(points.subtract(root)))) yield null;
                    yield new Target(RailwayBlocks.Stand.standAt(level, points), Equipment.SWITCH);
                }
                default -> null;
            };
        }

        String designation(Anchor anchor, BlockState state) {
            String direction = equipment == Equipment.SIGNAL ? " " + compass(TrafficSignal.travel(state)) : "";
            return equipment.abbreviation + " " + Decapost.format(anchor.measure(pos)) + direction;
        }
    }

    TapeMeasure(Properties properties) { super(properties); }

    @Override
    public Component getName(ItemStack stack) {
        var anchor = stack.get(Trainmod.TAPE_ANCHOR.get());
        return anchor == null ? super.getName(stack)
            : Component.translatable("item.trainmod.paired_tape_measure", anchor.withLine("DP " + Decapost.format(anchor.meters())));
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer server) RailwayConsole.tapeMeasure(server, hand);
        return InteractionResult.SUCCESS;
    }

    @Override
    public InteractionResult onItemUseFirst(ItemStack stack, UseOnContext context) {
        if (context.getPlayer() instanceof ServerPlayer player) {
            var level = player.level();
            var pos = context.getClickedPos();
            if (!level.mayInteract(player, pos) || player.blockActionRestricted(level, pos, player.gameMode())) {
                return InteractionResult.FAIL;
            }
            if (level.getBlockEntity(pos) instanceof Decapost.Marker marker) {
                RailwayConsole.pairTape(player, context.getHand(), marker);
                return InteractionResult.SUCCESS;
            }
            var anchor = stack.get(Trainmod.TAPE_ANCHOR.get());
            var target = Target.resolve(level, pos);
            if (anchor == null || !anchor.in(level)) {
                player.sendOverlayMessage(Component.literal("Pair the tape measure to a decapost in this dimension."));
            } else if (target == null) {
                player.sendOverlayMessage(Component.literal(anchor.name() + " → DP " + Decapost.format(anchor.measure(pos))));
            } else {
                RailwayConsole.nameMeasuredEquipment(player, context.getHand(), pos, target, anchor);
            }
        }
        return InteractionResult.SUCCESS;
    }

    private static String compass(Vec3 travel) {
        String northSouth = travel.z < -0.35 ? "North" : travel.z > 0.35 ? "South" : "";
        String eastWest = travel.x < -0.35 ? "West" : travel.x > 0.35 ? "East" : "";
        return northSouth.isEmpty() ? eastWest : northSouth + eastWest.toLowerCase(Locale.ROOT);
    }
}
