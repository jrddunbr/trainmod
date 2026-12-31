package org.ja4.trainmod;

import java.util.LinkedHashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

final class Culvert extends Block {
    static final EnumProperty<Direction.Axis> AXIS = BlockStateProperties.HORIZONTAL_AXIS;
    static final BooleanProperty OPEN_LEFT = BooleanProperty.create("open_left");
    static final BooleanProperty OPEN_RIGHT = BooleanProperty.create("open_right");
    static final TagKey<Block> STREAM_BEDS = TagKey.create(Registries.BLOCK,
        Identifier.fromNamespaceAndPath(Trainmod.ID, "stream_beds"));
    static final TagKey<Block> STREAM_FALLS = TagKey.create(Registries.BLOCK,
        Identifier.fromNamespaceAndPath(Trainmod.ID, "stream_falls"));
    static final TagKey<Block> STREAMS = TagKey.create(Registries.BLOCK,
        Identifier.fromNamespaceAndPath(Trainmod.ID, "streams"));
    private static final ResourceKey<Block> WATERSHED_BED = ResourceKey.create(Registries.BLOCK,
        Identifier.fromNamespaceAndPath("watershed", "stream_bed"));
    private static final ResourceKey<Block> WATERSHED_FALL = ResourceKey.create(Registries.BLOCK,
        Identifier.fromNamespaceAndPath("watershed", "stream_fall"));
    private static final VoxelShape ROOF = box(0, 13, 0, 16, 16, 16);
    private static final VoxelShape LEFT_WALL = box(0, 0, 0, 3, 13, 16);
    private static final VoxelShape RIGHT_WALL = box(13, 0, 0, 16, 13, 16);
    private static final List<VoxelShape> NORTH_SOUTH = List.of(Shapes.or(ROOF, LEFT_WALL, RIGHT_WALL),
        Shapes.or(ROOF, RIGHT_WALL), Shapes.or(ROOF, LEFT_WALL), ROOF);
    private static final List<VoxelShape> EAST_WEST = NORTH_SOUTH.stream()
        .map(shape -> Shapes.rotateHorizontal(shape).get(Direction.EAST)).toList();

    Culvert(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(AXIS, Direction.Axis.Z)
            .setValue(OPEN_LEFT, false).setValue(OPEN_RIGHT, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(AXIS, OPEN_LEFT, OPEN_RIGHT);
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        var level = context.getLevel();
        var pos = context.getClickedPos();
        if (level.getBlockState(pos).is(STREAM_FALLS)) return null;
        var face = context.getClickedFace();
        var attached = level.getBlockState(pos.relative(face.getOpposite()));
        var axis = face.getAxis().isHorizontal() && attached.is(this) ? attached.getValue(AXIS) : context.getHorizontalDirection().getAxis();
        return section(level, pos, axis);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        var direction = Direction.get(Direction.AxisDirection.POSITIVE, state.getValue(AXIS));
        var axis = rotation.rotate(direction).getAxis();
        return orient(state, axis, rotation.rotate(left(state.getValue(AXIS))));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        var axis = state.getValue(AXIS);
        return orient(state, axis, mirror.mirror(left(axis)));
    }

    private static BlockState orient(BlockState state, Direction.Axis axis, Direction newLeft) {
        var oriented = state.setValue(AXIS, axis);
        return newLeft == left(axis) ? oriented
            : oriented.setValue(OPEN_LEFT, state.getValue(OPEN_RIGHT)).setValue(OPEN_RIGHT, state.getValue(OPEN_LEFT));
    }

    private static Direction left(Direction.Axis axis) {
        return axis == Direction.Axis.Z ? Direction.WEST : Direction.NORTH;
    }

    private static boolean parallel(BlockState state, Direction.Axis axis) {
        return state.getBlock() instanceof Culvert && state.getValue(AXIS) == axis;
    }

    static BlockState section(BlockGetter level, BlockPos pos, Direction.Axis axis) {
        Direction side = left(axis);
        return Trainmod.CULVERT.get().defaultBlockState().setValue(AXIS, axis)
            .setValue(OPEN_LEFT, parallel(level.getBlockState(pos.relative(side)), axis))
            .setValue(OPEN_RIGHT, parallel(level.getBlockState(pos.relative(side.getOpposite())), axis));
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        var axis = state.getValue(AXIS);
        if (side == left(axis)) return state.setValue(OPEN_LEFT, parallel(neighbor, axis));
        if (side == left(axis).getOpposite()) return state.setValue(OPEN_RIGHT, parallel(neighbor, axis));
        return state;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int openings = (state.getValue(OPEN_LEFT) ? 1 : 0) + (state.getValue(OPEN_RIGHT) ? 2 : 0);
        return (state.getValue(AXIS) == Direction.Axis.X ? EAST_WEST : NORTH_SOUTH).get(openings);
    }

    static Direction.@Nullable Axis streamAxis(Level level, BlockPos bed, Direction.Axis acrossTrack) {
        boolean eastWest = bedContinues(level, bed.west()) || bedContinues(level, bed.east());
        boolean northSouth = bedContinues(level, bed.north()) || bedContinues(level, bed.south());
        if (eastWest && northSouth) return acrossTrack;
        if (!eastWest && !northSouth) return null;
        return eastWest ? Direction.Axis.X : Direction.Axis.Z;
    }

    static boolean aboveStreamBed(Level level, BlockPos pos) {
        return bedContinues(level, pos.below());
    }

    static boolean streamBlockEntity(BlockState state) {
        var block = state.getBlock().builtInRegistryHolder();
        return block.is(WATERSHED_BED) || block.is(WATERSHED_FALL);
    }

    private static boolean bedContinues(Level level, BlockPos pos) {
        return level.isLoaded(pos) && level.getBlockState(pos).is(STREAM_BEDS);
    }

    static boolean clearsBallast(BlockGetter level, BlockPos pos) {
        var state = level.getBlockState(pos);
        var pipe = Trainmod.CULVERT.get();
        if (state.is(pipe)) return true;
        if (!state.isAir()) return false;
        for (var side : Direction.Plane.HORIZONTAL) {
            var neighbor = level.getBlockState(pos.relative(side));
            if (neighbor.is(pipe) && neighbor.getValue(AXIS) == side.getAxis()) return true;
        }
        return false;
    }

    static void extendStreamMouth(ServerLevel level, ServerPlayer actor, BlockPos end, BlockState pipe,
                                  List<SimpleContainer> cargo) {
        if (!TrackWork.canWorkAt(level, actor, end) || actor.blockActionRestricted(level, end, actor.gameMode())
            || !level.getBlockState(end).isAir() || !bedContinues(level, end.below())
            || !level.isUnobstructed(pipe, end, CollisionContext.empty())) return;
        var stock = new WorkCargo();
        if (stock.supply(cargo, Trainmod.CULVERT.get(), 1)
            && TrackWork.apply(level, actor, java.util.Map.of(end, pipe), level.getBlockState(end.below()))) stock.commit();
    }

    /** Builds the whole channel and returns its ballast cost in blocks, or -1 if work is blocked. */
    static int buildFlagged(ServerLevel level, ServerPlayer actor, BlockPos center, BridgeAlignment alignment,
                            BlockPos marker, int crestWidth, int ballastLimit, List<SimpleContainer> cargo) {
        Direction across = alignment.across();
        var culvert = Trainmod.CULVERT.get();
        var ballast = Trainmod.BALLAST.get().defaultBlockState().setValue(TrackBlock.ROTATION, alignment.rotation());
        int markerFloor = parallel(level.getBlockState(marker.below()), across.getAxis()) ? marker.getY() - 1 : marker.getY();
        int height = Math.min(center.getY(), markerFloor);
        int halfWidth = center.getY() - height + crestWidth + 1;
        var channel = new BlockPos(center.getX(), height, center.getZ());
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        int reclaimed = 0;
        int footing = 0;
        int sections = 0;
        for (int offset = -halfWidth; offset <= halfWidth; offset++) {
            var pos = channel.relative(across, offset);
            if (!TrackWork.canWorkAt(level, actor, pos) || actor.blockActionRestricted(level, pos, actor.gameMode())) return -1;
            var old = level.getBlockState(pos);
            var state = section(level, pos, across.getAxis());
            if (parallel(old, across.getAxis())) {
                if (old != state) changes.put(pos, state);
                continue;
            }
            if (!level.isUnobstructed(state, pos, CollisionContext.empty())) return -1;
            if (old.is(Trainmod.BALLAST.get())) {
                if (!TrackWork.mayBreak(level, actor, pos, old)) return -1;
                reclaimed++;
            } else if (pos.equals(marker) && old.is(Trainmod.BRIDGE_FLAG.get())) {
                if (!TrackWork.mayBreak(level, actor, pos, old)) return -1;
            } else if (!old.isAir()) return -1;
            int supportDepth = 1;
            while (!BridgeBlock.solidTop(level, pos.below(supportDepth))) {
                var support = pos.below(supportDepth);
                if (supportDepth > TrackWork.BALLAST_DEPTH || footing == ballastLimit
                    || !level.getBlockState(support).isAir() || !TrackWork.canWorkAt(level, actor, support)
                    || actor.blockActionRestricted(level, support, actor.gameMode())
                    || !level.isUnobstructed(ballast, support, CollisionContext.empty())) return -1;
                supportDepth++;
                footing++;
            }
            // Keep the pipe directly over a stream bed, even when the surrounding ground needs fill.
            if (supportDepth > 1 && level.getBlockState(pos.below(supportDepth)).is(STREAM_BEDS)) return -1;
            for (int layer = supportDepth - 1; layer > 0; layer--) {
                changes.put(pos.below(layer), ballast);
            }
            changes.put(pos, state);
            sections++;
        }
        if (changes.isEmpty()) return 0;
        var stock = new WorkCargo();
        if (!stock.supply(cargo, culvert, sections)) return -1;
        var ballastDrop = reclaimed > 0 ? stock.insert(cargo, new ItemStack(Trainmod.BALLAST.asItem(), reclaimed)) : ItemStack.EMPTY;
        var flagDrop = changes.containsKey(marker) ? stock.insert(cargo, new ItemStack(Trainmod.BRIDGE_FLAG.asItem())) : ItemStack.EMPTY;
        if (!TrackWork.apply(level, actor, changes, level.getBlockState(channel.below()))) return -1;
        stock.commit();
        if (!ballastDrop.isEmpty()) Block.popResource(level, marker.above(), ballastDrop);
        if (!flagDrop.isEmpty()) Block.popResource(level, marker.above(), flagDrop);
        return footing;
    }
}
