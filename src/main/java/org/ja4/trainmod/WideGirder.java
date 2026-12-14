package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;

final class WideGirder extends BridgeBlock {
    static final IntegerProperty PART = IntegerProperty.create("part", 0, 4);
    static final BooleanProperty DIAGONAL = BooleanProperty.create("diagonal");
    static final int CENTER = 1;
    static final int DIAGONAL_PARTS = 5;
    static final int GIRDER_DEPTH = 8;
    static final int WEST_EDGE = 0;
    static final int EAST_EDGE = 12;
    private static final VoxelShape DECK = box(0, GIRDER_DEPTH, 0, 16, 16, 16);
    private static final List<Map<Direction.Axis, VoxelShape>> FEET = supports(GIRDER_DEPTH);
    private static final List<Map<Direction.Axis, VoxelShape>> COLUMNS = supports(16);
    private static final int[] DIAGONAL_OFFSETS = {-2, 0, 2, -1, 1};
    private static final List<Map<Direction.Axis, VoxelShape>> DIAGONAL_DECKS = java.util.stream.IntStream.range(0, DIAGONAL_PARTS)
        .mapToObj(part -> Shapes.rotateHorizontalAxis(diagonalDeck(part))).toList();

    WideGirder(Properties properties) {
        super(Kind.WIDE_GIRDER, properties);
        registerDefaultState(defaultBlockState().setValue(PART, CENTER).setValue(DIAGONAL, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(PART, DIAGONAL);
    }

    static Direction across(Direction.Axis axis) {
        return axis == Direction.Axis.Z ? Direction.EAST : Direction.SOUTH;
    }

    static BlockPos center(BlockPos pos, BlockState state) {
        return pos.subtract(cell(BlockPos.ZERO, state, state.getValue(PART)));
    }

    static int parts(BlockState state) { return state.getValue(DIAGONAL) ? DIAGONAL_PARTS : 3; }

    static int diagonalOffset(int part) { return DIAGONAL_OFFSETS[part]; }

    static BlockPos cell(BlockPos root, BlockState state, int part) {
        Direction.Axis axis = state.getValue(AXIS);
        if (!state.getValue(DIAGONAL)) return root.relative(across(axis), part - CENTER);
        return TrackWork.slopeCell(root, 1, axis == Direction.Axis.Z ? -1 : 1, DIAGONAL_OFFSETS[part], true);
    }

    static BlockState section(BridgeAlignment along) {
        return Trainmod.WIDE_STEEL_GIRDER.get().defaultBlockState()
            .setValue(DIAGONAL, along.diagonal()).setValue(AXIS, along.girderAxis());
    }

    private static VoxelShape diagonalDeck(int part) {
        VoxelShape shape = Shapes.empty();
        // Approximate the diagonal deck edge in two-pixel steps inside each owned cell.
        for (int x = 0; x < 16; x += 2) {
            for (int z = 0; z < 16; z += 2) {
                if (Math.abs(16 * DIAGONAL_OFFSETS[part] + x - z) < 32) {
                    shape = Shapes.or(shape, box(x, GIRDER_DEPTH, z, x + 2, 16, z + 2));
                }
            }
        }
        return shape.optimize();
    }

    private static List<Map<Direction.Axis, VoxelShape>> supports(int height) {
        return List.of(support(0, height), Map.of(), support(2, height));
    }

    private static Map<Direction.Axis, VoxelShape> support(int part, int height) {
        int x = part == 0 ? WEST_EDGE : EAST_EDGE;
        return Shapes.rotateHorizontalAxis(box(x, 0, 5, x + 4, height, 11));
    }

    @Override
    boolean spanCenter(BlockState state) {
        return state.getValue(PART) == CENTER;
    }

    @Override
    boolean pier(BlockGetter level, BlockPos pos, Direction.Axis axis) {
        if (super.pier(level, pos, axis)) return true;
        var deck = level.getBlockState(pos);
        if (deck.is(this) && deck.getValue(DIAGONAL)) return diagonalPier(level, pos, deck);
        Direction across = across(axis);
        int height = pos.getY() - level.getMinY();
        BlockState section = defaultBlockState().setValue(AXIS, axis);
        return grounded(level, pos.relative(across.getOpposite()), height, section.setValue(PART, 0)::equals)
            || grounded(level, pos.relative(across), height, section.setValue(PART, 2)::equals);
    }

    private static boolean diagonalPier(BlockGetter level, BlockPos pos, BlockState deck) {
        for (int part = 0; part < DIAGONAL_PARTS; part++) {
            if (grounded(level, cell(pos, deck, part), pos.getY() - level.getMinY(),
                deck.setValue(PART, part)::equals)) return true;
        }
        return false;
    }

    @Override
    boolean girderColumn(BlockGetter level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.is(this) && !state.getValue(DIAGONAL) && hasColumnAbove(level, pos, state);
    }

    @Override
    boolean girderFeet(BlockGetter level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        return state.is(this) && hasFooting(level, pos, state);
    }

    private static boolean hasColumnAbove(BlockGetter level, BlockPos pos, BlockState state) {
        return level.getBlockState(pos.above()) == state;
    }

    private static boolean hasFooting(BlockGetter level, BlockPos pos, BlockState state) {
        var below = level.getBlockState(pos.below());
        return state.getValue(PART) != CENTER && (below == state || solidTop(level, pos.below())
            || below.is(Trainmod.UNDERDECK_TRUSS.get()) && below.getValue(AXIS) == state.getValue(AXIS)
                && below.getValue(PART).equals(state.getValue(PART)) && below.getValue(UnderdeckTruss.UPPER));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int part = state.getValue(PART);
        if (state.getValue(DIAGONAL)) return DIAGONAL_DECKS.get(part).get(state.getValue(AXIS));
        if (part >= 3) return Shapes.empty();
        boolean column = hasColumnAbove(level, pos, state);
        if (part == CENTER) return column ? Shapes.empty() : DECK;
        Direction.Axis axis = state.getValue(AXIS);
        if (column) return COLUMNS.get(part).get(axis);
        return hasFooting(level, pos, state) ? Shapes.or(DECK, FEET.get(part).get(axis)) : DECK;
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        if (state.getValue(DIAGONAL)) return turnDiagonal(state, rotation::rotate);
        return turnPart(super.rotate(state, rotation), state, rotation.rotate(across(state.getValue(AXIS))));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        if (state.getValue(DIAGONAL)) return turnDiagonal(state, mirror::mirror);
        return turnPart(state, state, mirror.mirror(across(state.getValue(AXIS))));
    }

    private static BlockState turnDiagonal(BlockState state, java.util.function.UnaryOperator<Direction> transform) {
        var x = transform.apply(Direction.EAST);
        var z = transform.apply(state.getValue(AXIS) == Direction.Axis.Z ? Direction.NORTH : Direction.SOUTH);
        int dx = x.getStepX() + z.getStepX();
        int dz = x.getStepZ() + z.getStepZ();
        var axis = dx == dz ? Direction.Axis.X : Direction.Axis.Z;
        int part = state.getValue(PART);
        int[] oppositeParts = {2, CENTER, 0, 4, 3};
        return state.setValue(AXIS, axis).setValue(PART, dx > 0 ? part : oppositeParts[part]);
    }

    private static BlockState turnPart(BlockState result, BlockState original, Direction across) {
        int part = original.getValue(PART);
        if (part >= 3) return result;
        return result.setValue(PART, across.getAxisDirection() == Direction.AxisDirection.POSITIVE ? part : 2 - part);
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (level instanceof ServerLevel server && player instanceof ServerPlayer miner) {
            liftSection(server, miner, pos, state);
        }
        return super.playerWillDestroy(level, pos, state, player);
    }

    private static void liftSection(ServerLevel level, ServerPlayer miner, BlockPos pos, BlockState state) {
        BlockPos root = center(pos, state);
        var remaining = new ArrayList<BlockPos>();
        for (int part = 0; part < parts(state); part++) {
            if (part == state.getValue(PART)) continue;
            BlockPos cell = cell(root, state, part);
            if (!level.isLoaded(cell)) return;
            BlockState actual = level.getBlockState(cell);
            if (actual != state.setValue(PART, part)) continue;
            if (!level.mayInteract(miner, cell) || miner.blockActionRestricted(level, cell, miner.gameMode())
                || NeoForge.EVENT_BUS.post(new BreakBlockEvent(level, cell, actual, miner)).isCanceled()) return;
            remaining.add(cell);
        }
        if (remaining.contains(root) && !miner.preventsBlockDrops()) {
            dropResources(level.getBlockState(root), level, root, null, miner, miner.getMainHandItem());
        }
        remaining.forEach(cell -> level.removeBlock(cell, false));
    }

    static final class Kit extends BlockItem {
        Kit(WideGirder block, Properties properties) {
            super(block, properties);
        }

        @Override
        protected BlockState getPlacementState(BlockPlaceContext context) {
            var along = new BridgeAlignment(net.minecraft.world.phys.Vec3.directionFromRotation(0,
                45 * Mth.floor(context.getRotation() / 45 + 0.5f)));
            BlockState state = along.diagonal() ? diagonalPlacement(context, along) : super.getPlacementState(context);
            if (state == null) return null;
            var level = context.getLevel();
            var pos = context.getClickedPos();
            for (int part = 0; part < parts(state); part++) {
                if (part == CENTER) continue;
                BlockPos wing = cell(pos, state, part);
                if (!level.isInWorldBounds(wing) || !level.isLoaded(wing) || !level.getBlockState(wing).canBeReplaced()
                    || !level.isUnobstructed(state.setValue(PART, part), wing, CollisionContext.placementContext(context.getPlayer()))) {
                    return null;
                }
            }
            return state;
        }

        private BlockState diagonalPlacement(BlockPlaceContext context, BridgeAlignment along) {
            var level = context.getLevel();
            var root = context.getClickedPos();
            var state = section(along);
            if (!level.isUnobstructed(state, root, CollisionContext.placementContext(context.getPlayer()))) return null;
            for (var direction : List.of(along, along.opposite())) {
                for (int distance = 0; distance <= 6; distance++) {
                    var pos = direction.row(root, distance);
                    if (!level.isLoaded(pos) || distance != 0 && level.getBlockState(pos) != state) break;
                    if (diagonalPier(level, pos, state)) return state;
                }
            }
            return null;
        }

        @Override
        protected boolean placeBlock(BlockPlaceContext context, BlockState state) {
            if (context.getLevel().isClientSide()) return super.placeBlock(context, state);
            if (!(context.getLevel() instanceof ServerLevel level) || !(context.getPlayer() instanceof ServerPlayer player)) return false;
            BlockPos center = context.getClickedPos();
            var changes = new LinkedHashMap<BlockPos, BlockState>();
            for (int part = 0; part < parts(state); part++) {
                BlockPos pos = cell(center, state, part);
                if (!level.mayInteract(player, pos) || player.blockActionRestricted(level, pos, player.gameMode())) return false;
                changes.put(pos, state.setValue(PART, part));
            }
            return TrackWork.apply(level, player, changes, level.getBlockState(center.relative(context.getClickedFace().getOpposite())));
        }
    }
}
