package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

final class TrackItem extends Item {
    private enum PlacementMode { BUILDER, PLACE, PREVIEW, PLAN }

    record Placement(BlockPos root, int rotation, boolean left, boolean diagonalLow, TrackGeometry.Shape shape, double score,
                     List<BlockPos> missingSupports, TrackUpgrade upgrade) {
        Placement(BlockPos root, int rotation, boolean left, boolean diagonalLow, TrackGeometry.Shape shape, double score,
                  List<BlockPos> missingSupports) {
            this(root, rotation, left, diagonalLow, shape, score, missingSupports, null);
        }

        boolean supported() { return missingSupports.isEmpty(); }
    }

    private final TrackGeometry.Kind kind;

    TrackItem(Properties properties, TrackGeometry.Kind kind) {
        super(properties);
        this.kind = kind;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flag) {
        tooltip.accept(Component.translatable(kind.gradedCurve() ? "tooltip.trainmod.rising_curve"
            : kind.grade() ? "tooltip.trainmod.grade" : kind.flexibleStraight() ? "tooltip.trainmod.straight_track"
            : kind.turnout() ? "tooltip.trainmod.turnout"
            : kind.handed() ? "tooltip.trainmod.handed_track" : "tooltip.trainmod.track")
            .withStyle(ChatFormatting.GRAY));
        if (CurvedTrackPlans.supports(kind)) {
            tooltip.accept(Component.translatable("tooltip.trainmod.track_plan").withStyle(ChatFormatting.GRAY));
        }
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (!(context.getLevel() instanceof ServerLevel level) || !(context.getPlayer() instanceof ServerPlayer player)) {
            return InteractionResult.SUCCESS;
        }
        if (CurvedTrackPlans.supports(kind) && player.isSecondaryUseActive()) {
            return CurvedTrackPlans.toggle(level, context, player, this);
        }
        Placement placement = pickPlacement(level, context, player, kind, null, PlacementMode.PLACE);
        if (placement == null || !place(level, player, kind, placement)) {
            player.sendOverlayMessage(Component.translatable("message.trainmod.track_site"));
            return InteractionResult.FAIL;
        }
        context.getItemInHand().consume(1, player);
        return InteractionResult.SUCCESS;
    }

    TrackGeometry.Kind kind() { return kind; }

    static Placement findPlacement(Level level, UseOnContext context, Player player,
                                   TrackGeometry.Kind kind, Boolean fixedHand) {
        return pickPlacement(level, context, player, kind, fixedHand, PlacementMode.BUILDER);
    }

    Placement preview(Level level, UseOnContext context, Player player) {
        boolean planning = CurvedTrackPlans.supports(kind) && player.isSecondaryUseActive();
        return pickPlacement(level, context, player, kind, null, planning ? PlacementMode.PLAN : PlacementMode.PREVIEW);
    }

    Placement plan(Level level, UseOnContext context, Player player) {
        return pickPlacement(level, context, player, kind, null, PlacementMode.PLAN);
    }

    private static Placement pickPlacement(Level level, UseOnContext context, Player player,
                                           TrackGeometry.Kind kind, Boolean fixedHand, PlacementMode mode) {
        boolean planning = mode == PlacementMode.PLAN;
        BlockPos clicked = context.getClickedPos();
        Vec3 look = Vec3.directionFromRotation(0, player.getYRot());
        List<Placement> candidates = new ArrayList<>();
        if (RailNetwork.isRail(level.getBlockState(clicked)) || level.getBlockState(clicked).getBlock() instanceof Turntable) {
            if ((mode == PlacementMode.PLACE || mode == PlacementMode.PREVIEW) && kind.turnout()
                && level.getBlockState(clicked).getBlock() instanceof TrackBlock) {
                var upgrades = new TrackUpgrade.Survey(level);
                for (int rotation : kind.rotations()) {
                    for (boolean left : new boolean[]{true, false}) {
                        var shape = kind.shape(rotation, left);
                        Vec3 heading = horizontal(shape.routes().getFirst().tangent(0));
                        double alignment = heading.dot(look);
                        if (alignment < 0.5) continue;
                        boolean preferred = left == hand(player, context, heading, TrackGeometry.origin(clicked), fixedHand);
                        if (!kind.scissors() && !preferred) continue;
                        upgrades.find(player, clicked, rotation, left, kind, shape, alignment + (preferred ? 0.25 : 0),
                            mode == PlacementMode.PREVIEW, candidates);
                    }
                }
                var upgrade = best(candidates);
                if (upgrade != null && upgrade.supported()) return upgrade;
            }
            addSnapped(level, player, context, kind, fixedHand, look, RailNetwork.exposedPorts(level, clicked), null,
                candidates, mode);
        } else {
            BlockPos target = level.getBlockState(clicked).canBeReplaced() ? clicked : clicked.relative(context.getClickedFace());
            List<RailNetwork.Port> nearby = new ArrayList<>();
            for (BlockPos cell : BlockPos.betweenClosed(target.offset(-1, -1, -1), target.offset(1, 1, 1))) {
                nearby.addAll(RailNetwork.exposedPorts(level, cell));
            }
            if (planning) {
                nearby.addAll(CurvedTrackPlans.ports(level, clicked));
                addSnapped(level, player, context, kind, fixedHand, look, nearby, null, candidates, mode);
                if (!candidates.isEmpty()) return best(candidates, true);
            } else {
                addSnapped(level, player, context, kind, fixedHand, look, nearby, target, candidates, mode);
            }
            boolean diagonalApproach = nearby.stream().anyMatch(port -> target.equals(port.landing())
                && Math.abs(port.outward().x * port.outward().z) > 0.1 && port.outward().dot(look) > 0.5);
            if (candidates.stream().noneMatch(Placement::supported) && !diagonalApproach) {
                for (int rotation : kind.rotations()) {
                    for (boolean diagonalLow : kind.gradedCurve() ? new boolean[]{false, true} : new boolean[]{false}) {
                        for (boolean left : new boolean[]{false, true}) {
                            var shape = kind.shape(rotation, left, true, diagonalLow);
                            Vec3 heading = horizontal(shape.routes().getFirst().tangent(0));
                            double alignment = heading.dot(look);
                            if (alignment < 0.5
                                || hand(player, context, heading, TrackGeometry.origin(target), fixedHand) != (left != diagonalLow)) continue;
                            add(level, player, kind, target, rotation, left, diagonalLow, alignment, candidates, mode);
                        }
                    }
                }
            }
        }
        return best(candidates, planning);
    }

    private static Placement best(List<Placement> candidates) {
        return best(candidates, false);
    }

    private static Placement best(List<Placement> candidates, boolean planning) {
        return candidates.stream().max(Comparator.comparing((Placement candidate) -> planning || candidate.supported())
            .thenComparingDouble(Placement::score)).orElse(null);
    }

    private static void addSnapped(Level level, Player player, UseOnContext context, TrackGeometry.Kind kind,
                                   Boolean fixedHand, Vec3 look, List<RailNetwork.Port> ports, BlockPos target,
                                   List<Placement> candidates, PlacementMode mode) {
        for (var port : ports) {
            if (target != null && !target.equals(port.landing())) continue;
            Vec3 approach = horizontal(port.outward());
            double bearing = approach.dot(look);
            double distance = port.point().distanceToSqr(context.getClickLocation());
            if (bearing < 0.5 || distance > 2.25) continue;
            Vec3 center = TrackGeometry.origin(port.landing());
            boolean wantLeft = hand(player, context, approach, center, fixedHand);
            // A diagonal approach leads into the common points of a single turnout.
            boolean pointsFirst = kind.turnout() && !kind.scissors()
                && Math.abs(approach.x * approach.z) > 0.1;
            for (int rotation : kind.rotations()) {
                for (boolean diagonalLow : kind.gradedCurve() ? new boolean[]{false, true} : new boolean[]{false}) {
                    for (boolean enteredAtEnd : new boolean[]{false, true}) {
                        if (enteredAtEnd && (kind.gradedCurve() || pointsFirst)) continue;
                        boolean shapeLeft = wantLeft != (enteredAtEnd != diagonalLow);
                        var shape = kind.shape(rotation, shapeLeft, true, diagonalLow);
                        for (var route : shape.routes()) {
                            Vec3 heading = horizontal(route.tangent(enteredAtEnd ? route.length : 0))
                                .scale(enteredAtEnd ? -1 : 1);
                            if (heading.dot(approach) < 0.99) continue;
                            Vec3 start = port.point().subtract(route.endpoint(enteredAtEnd));
                            BlockPos root = BlockPos.containing(start);
                            if (TrackGeometry.origin(root).distanceToSqr(start) > 1e-6) continue;
                            add(level, player, kind, root, rotation, shapeLeft, diagonalLow, bearing - distance * 0.15,
                                candidates, mode);
                        }
                    }
                }
            }
        }
    }

    private static Vec3 horizontal(Vec3 vector) {
        return vector.multiply(1, 0, 1).normalize();
    }

    private static boolean hand(Player player, UseOnContext context, Vec3 heading, Vec3 center, Boolean fixedHand) {
        if (fixedHand != null) return fixedHand;
        Vec3 left = new Vec3(heading.z, 0, -heading.x);
        double side = context.getClickLocation().subtract(center).dot(left);
        return Math.abs(side) > 0.07 ? side > 0 : player.position().subtract(center).dot(left) >= 0;
    }

    private static void add(Level level, Player player, TrackGeometry.Kind kind, BlockPos root,
                            int rotation, boolean left, boolean diagonalLow, double score, List<Placement> candidates,
                            PlacementMode mode) {
        var shape = kind.shape(rotation, left, true, diagonalLow);
        List<BlockPos> supports = new ArrayList<>();
        for (BlockPos offset : shape.cells()) {
            BlockPos pos = root.offset(offset);
            if (!level.isLoaded(pos) || !level.isInWorldBounds(pos) || !level.mayInteract(player, pos)
                || Turntable.occupiesTrackCell(level, pos)) return;
            if (mode != PlacementMode.PLAN && (!level.getBlockState(pos).canBeReplaced() || !level.getFluidState(pos).isEmpty())) return;
            if (!TrackBlock.supported(level, pos, kind.grade() && offset.getY() == 1)) {
                if (mode != PlacementMode.PREVIEW && mode != PlacementMode.PLAN) return;
                supports.add(pos.below());
            }
        }
        candidates.add(new Placement(root, rotation, left, diagonalLow, shape, score, List.copyOf(supports)));
    }

    static boolean place(ServerLevel level, ServerPlayer player, TrackGeometry.Kind kind, Placement placement) {
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        var upgrade = placement.upgrade();
        if (upgrade != null && !upgrade.prepare(level, player, changes)) return false;
        addTrack(level, kind, placement, changes);
        if (!TrackWork.apply(level, player, changes, level.getBlockState(placement.root().below()))) return false;
        if (upgrade != null) upgrade.rebind(level);
        if (CurvedTrackPlans.supports(kind)) CurvedTrackPlans.completed(level, kind, placement);
        return true;
    }

    static void addTrack(ServerLevel level, TrackGeometry.Kind kind, Placement placement, Map<BlockPos, BlockState> changes) {
        TrackBlock block = Trainmod.TRACK.get(kind).get();
        var upgrade = placement.upgrade();
        List<BlockPos> cells = placement.shape().cells();
        for (int index = 0; index < cells.size(); index++) {
            BlockState state = block.segment(placement.rotation(), placement.left(), index, placement.diagonalLow());
            BlockPos cell = placement.root().offset(cells.get(index));
            if (kind.hasBallast()) state = state.setValue(TrackBlock.CONDITION, upgrade == null
                ? TrackBlock.Condition.UNBALLASTED : upgrade.condition(level, cell));
            changes.put(cell, state);
        }
    }
}
