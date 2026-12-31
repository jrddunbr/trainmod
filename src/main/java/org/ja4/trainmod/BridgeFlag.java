package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

final class BridgeFlag extends HorizontalDirectionalBlock {
    // Two rows per bearing and five clear rows between them.
    static final int HALF_SPAN = 4;
    static final int SPAN = HALF_SPAN * 2 + 1;
    private static final int BRIDGE_SEARCH_DEPTH = 32;
    private static final int CULVERT_SEARCH_DEPTH = TrackWork.BALLAST_DEPTH + 1;
    private static final BridgeWork.Design[] DESIGNS = BridgeWork.Design.values();
    static final int CULVERT = DESIGNS.length;
    static final IntegerProperty DESIGN = IntegerProperty.create("design", 0, CULVERT);
    private static final VoxelShape OUTLINE = box(1, 0, 1, 15, 15, 15);

    BridgeFlag(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(DESIGN, BridgeWork.Design.STEEL.ordinal()));
    }

    record Span(BlockPos center, BlockPos marker, BridgeWork.Design design) {
        BlockPos start(BridgeAlignment along) { return along.row(center, -HALF_SPAN).below(); }

        int clearanceBelow(BlockPos deck, int minimum) { return Math.max(minimum, deck.getY() - marker.getY()); }
    }

    private record NearbyTrack(BlockPos pos, BridgeAlignment alignment, Direction facing) {}

    static @Nullable Span find(Level level, BlockPos track, BridgeAlignment along) {
        for (int offset = 0; offset <= HALF_SPAN; offset++) {
            var span = at(level, along.row(track, offset), along);
            if (span != null) return span;
            if (offset != 0) {
                span = at(level, along.row(track, -offset), along);
                if (span != null) return span;
            }
        }
        return null;
    }

    private static @Nullable Span at(Level level, BlockPos track, BridgeAlignment along) {
        var marker = centerMarker(level, track, along);
        if (marker == null) marker = markerAt(level, track, along, false);
        return marker == null ? null : new Span(track, marker, DESIGNS[level.getBlockState(marker).getValue(DESIGN)]);
    }

    private static @Nullable BlockPos centerMarker(Level level, BlockPos track, BridgeAlignment along) {
        var alignment = trackAlignment(level, track);
        if (alignment == null || !along.equals(alignment) && !along.opposite().equals(alignment)) return null;
        for (int depth = 1; depth <= BRIDGE_SEARCH_DEPTH && track.getY() - depth >= level.getMinY(); depth++) {
            var pos = track.below(depth);
            var state = level.getBlockState(pos);
            if (RailNetwork.isRail(state)) break;
            if (state.getBlock() instanceof BridgeFlag && state.getValue(DESIGN) != CULVERT) return pos;
        }
        return null;
    }

    static @Nullable BlockPos culvertMarker(Level level, BlockPos track, BridgeAlignment along) {
        if (along.diagonal() || !(level.getBlockState(track).getBlock() instanceof TrackBlock rail)
            || !rail.kind.flexibleStraight()) return null;
        for (int depth = 1; depth <= CULVERT_SEARCH_DEPTH && track.getY() - depth >= level.getMinY(); depth++) {
            var pos = track.below(depth);
            var marker = level.getBlockState(pos);
            if (marker.is(Trainmod.BRIDGE_FLAG.get()) && marker.getValue(DESIGN) == CULVERT) return pos;
        }
        return markerAt(level, track, along, true);
    }

    private static @Nullable BlockPos markerAt(Level level, BlockPos track, BridgeAlignment along, boolean culvert) {
        var across = along.across();
        int searchDepth = culvert ? CULVERT_SEARCH_DEPTH : BRIDGE_SEARCH_DEPTH;
        for (var face : new Direction[]{across, across.getOpposite()}) {
            var column = track.relative(face.getOpposite());
            if (!level.isLoaded(column)) continue;
            var probe = column.mutable();
            for (int depth = 0; depth <= searchDepth && column.getY() - depth >= level.getMinY(); depth++) {
                probe.setY(column.getY() - depth);
                var flag = level.getBlockState(probe);
                if (!(flag.getBlock() instanceof BridgeFlag) || (flag.getValue(DESIGN) == CULVERT) != culvert) continue;
                var facing = flag.getValue(FACING);
                var target = nearbyTrack(level, probe, facing, searchDepth);
                boolean matches = target == null ? depth == 0 && facing == face
                    : track.equals(target.pos()) && (along.equals(target.alignment()) || along.opposite().equals(target.alignment()));
                if (matches) return probe.immutable();
            }
        }
        return null;
    }

    private static @Nullable BridgeAlignment trackAlignment(Level level, BlockPos pos) {
        var rail = level.getBlockState(pos);
        if (!(rail.getBlock() instanceof TrackBlock track) || track instanceof CargoStation.Track
            || !(track.kind.flexibleStraight() || track.kind == TrackGeometry.Kind.DIAGONAL)) return null;
        return new BridgeAlignment(track.shape(rail).routes().getFirst().tangent(0));
    }

    private static @Nullable NearbyTrack nearbyTrack(Level level, BlockPos marker, Direction preferred, int searchDepth) {
        for (int rise = 0; rise <= searchDepth; rise++) {
            var center = marker.above(rise);
            var overhead = trackAlignment(level, center);
            if (overhead != null) return new NearbyTrack(center, overhead, preferred);
            NearbyTrack found = null;
            boolean tied = false;
            for (var facing : Direction.Plane.HORIZONTAL) {
                var pos = marker.above(rise).relative(facing);
                if (!level.isLoaded(pos)) continue;
                var alignment = trackAlignment(level, pos);
                if (alignment == null || alignment.across().getAxis() != facing.getAxis()) continue;
                var candidate = new NearbyTrack(pos, alignment, facing);
                if (facing == preferred) return candidate;
                tied = found != null;
                found = candidate;
            }
            if (found != null) return tied ? null : found;
        }
        return null;
    }

    static boolean protectsColumn(Level level, BlockPos pos) {
        var probe = pos.mutable();
        for (int depth = 0; depth <= CULVERT_SEARCH_DEPTH; depth++) {
            probe.setY(pos.getY() - depth);
            if (level.getBlockState(probe).getBlock() instanceof BridgeFlag) return true;
        }
        return false;
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        var facing = context.getHorizontalDirection();
        var marker = context.getClickedPos();
        if (context.getLevel().getBlockState(marker).is(Culvert.STREAM_FALLS)) return null;
        var target = nearbyTrack(context.getLevel(), marker, facing, BRIDGE_SEARCH_DEPTH);
        var along = target == null ? new BridgeAlignment(facing.getClockWise()) : target.alignment();
        if (target != null) facing = target.facing();
        var track = target == null ? marker.relative(facing) : target.pos();
        for (int row = 1 - SPAN; row < SPAN; row++) {
            if (at(context.getLevel(), along.row(track, row), along) != null) return null;
        }
        return defaultBlockState().setValue(FACING, facing);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, DESIGN);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) { return OUTLINE; }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide() && level.mayInteract(player, pos)) {
            int design = (state.getValue(DESIGN) + 1) % (CULVERT + 1);
            level.setBlockAndUpdate(pos, state.setValue(DESIGN, design));
            String id = design == CULVERT ? "culvert" : DESIGNS[design].id();
            player.sendOverlayMessage(Component.translatable("message.trainmod.bridge_flag." + id));
        }
        return InteractionResult.SUCCESS;
    }
}
