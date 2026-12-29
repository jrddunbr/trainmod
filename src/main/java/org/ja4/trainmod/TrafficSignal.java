package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.Vec3;

final class TrafficSignal extends HorizontalDirectionalBlock implements EntityBlock {
    static final IntegerProperty SEGMENT = IntegerProperty.create("segment", 0, 2);
    static final net.minecraft.world.level.block.state.properties.BooleanProperty TALL =
        net.minecraft.world.level.block.state.properties.BooleanProperty.create("tall");
    static final net.minecraft.world.level.block.state.properties.BooleanProperty DIAGONAL =
        net.minecraft.world.level.block.state.properties.BooleanProperty.create("diagonal");
    private static final List<Direction> FACINGS = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
    static final IntegerProperty ASPECT = IntegerProperty.create("aspect", 0, TrafficControl.Aspect.values().length - 1);
    static final IntegerProperty PAIR = IntegerProperty.create("pair", 0, 2);
    final Identifier defaultType;

    record Binding(BlockPos rail, int route, int direction, double distance, double offset,
                   Vec3 point, Vec3 travel, boolean atExit) {
        boolean sameTrack(Binding other) {
            return travel.dot(other.travel) > 0.995 && point.distanceToSqr(other.point) < 0.035 * 0.035;
        }

        String description() {
            String eastWest = travel.x < -0.35 ? "W" : travel.x > 0.35 ? "E" : "";
            String northSouth = travel.z < -0.35 ? "N" : travel.z > 0.35 ? "S" : "";
            return northSouth + eastWest + " at " + String.format(java.util.Locale.ROOT, "%.1f, %.1f, %.1f",
                point.x, point.y, point.z);
        }
    }

    TrafficSignal(Identifier defaultType, Properties properties) {
        super(properties);
        this.defaultType = defaultType;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH)
            .setValue(BlockStateProperties.HANGING, false).setValue(SEGMENT, 0).setValue(TALL, false)
            .setValue(DIAGONAL, false).setValue(ASPECT, TrafficControl.Aspect.STOP.ordinal()).setValue(PAIR, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, BlockStateProperties.HANGING, SEGMENT, TALL, DIAGONAL, ASPECT, PAIR);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        boolean hanging = context.getClickedFace() == Direction.DOWN;
        int facing = Math.floorMod(Math.round(context.getRotation() / 45), 8);
        var state = defaultBlockState().setValue(FACING, FACINGS.get(facing / 2))
            .setValue(DIAGONAL, (facing & 1) != 0).setValue(BlockStateProperties.HANGING, hanging).setValue(TALL, !hanging);
        BlockPos base = context.getClickedPos();
        if (!hanging) for (int height = 1; height <= 2; height++) {
            BlockPos part = base.above(height);
            if (context.getLevel().isOutsideBuildHeight(part)
                || !context.getLevel().getBlockState(part).canBeReplaced(context)
                || context.getPlayer() != null && !context.getLevel().mayInteract(context.getPlayer(), part)) return null;
        }
        return state.canSurvive(context.getLevel(), base) ? state : null;
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            net.minecraft.world.entity.@org.jspecify.annotations.Nullable LivingEntity placer,
                            ItemStack stack) {
        if (!(level instanceof ServerLevel server)) return;
        if (state.getValue(TALL)) installMast(level, pos, state);
        var type = stack.get(Trainmod.SIGNAL_TYPE.get());
        if (this == Trainmod.SIGNAL_KIT.get() && type != null && !type.equals(defaultType)) {
            for (int part = 0; part <= (state.getValue(TALL) ? 2 : 0); part++) {
                if (level.getBlockEntity(pos.above(part)) instanceof SignalDisplay display) display.setType(server, type);
            }
        }
    }

    private static void installMast(Level level, BlockPos base, BlockState state) {
        for (int part = 1; part <= 2; part++) {
            BlockPos at = base.above(part);
            level.setBlock(at, state.setValue(SEGMENT, part), UPDATE_ALL);
            if (level instanceof ServerLevel server && level.getBlockEntity(base) instanceof SignalDisplay parent
                && level.getBlockEntity(at) instanceof SignalDisplay display) {
                display.setType(server, parent.type());
            }
        }
    }

    static BlockPos base(BlockPos pos, BlockState state) { return pos.below(state.getValue(SEGMENT)); }

    @Override
    public @org.jspecify.annotations.Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(SEGMENT) == 0 || this == Trainmod.SIGNAL_KIT.get() ? new SignalDisplay(pos, state) : null;
    }

    @Override
    protected ItemStack getCloneItemStack(LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
        var stack = super.getCloneItemStack(level, pos, state, includeData);
        if (this == Trainmod.SIGNAL_KIT.get() && level.getBlockEntity(base(pos, state)) instanceof SignalDisplay signal) {
            setStackType(stack, signal.type(), level.registryAccess());
        }
        return stack;
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, LootParams.Builder params) {
        var drops = super.getDrops(state, params);
        if (this == Trainmod.SIGNAL_KIT.get()
            && params.getOptionalParameter(LootContextParams.BLOCK_ENTITY) instanceof SignalDisplay signal) {
            for (var stack : drops) {
                if (stack.is(asItem())) setStackType(stack, signal.type(), params.getLevel().registryAccess());
            }
        }
        return drops;
    }

    static ItemStack stack(Identifier type, SignalType definition) {
        var stack = new ItemStack(Trainmod.SIGNAL_KIT.get());
        stack.set(Trainmod.SIGNAL_TYPE.get(), type);
        stack.set(DataComponents.ITEM_NAME, Component.literal(definition.name()));
        return stack;
    }

    private static void setStackType(ItemStack stack, Identifier type, net.minecraft.core.RegistryAccess registries) {
        if (type.equals(SignalType.SEMAPHORE)) return;
        stack.set(Trainmod.SIGNAL_TYPE.get(), type);
        registries.lookupOrThrow(SignalType.REGISTRY).get(ResourceKey.create(SignalType.REGISTRY, type))
            .ifPresent(entry -> stack.set(DataComponents.ITEM_NAME, Component.literal(entry.value().name())));
    }

    @Override
    protected BlockState mirror(BlockState state, net.minecraft.world.level.block.Mirror mirror) {
        if (mirror == net.minecraft.world.level.block.Mirror.NONE) return state;
        var facing = state.getValue(FACING);
        Direction reflected = mirror.getRotation(facing).rotate(facing);
        return state.setValue(FACING, state.getValue(DIAGONAL) ? reflected.getCounterClockWise() : reflected);
    }

    @Override
    protected net.minecraft.world.phys.shapes.VoxelShape getShape(BlockState state,
            net.minecraft.world.level.BlockGetter level, BlockPos pos, net.minecraft.world.phys.shapes.CollisionContext context) {
        return switch (state.getValue(SEGMENT)) {
            case 1 -> box(7, 0, 7, 9, 16, 9);
            case 2 -> box(2, 0, 2, 14, 16, 14);
            default -> box(3.5, state.getValue(BlockStateProperties.HANGING) ? 1.5 : 0, 3.5, 12.5, 16, 12.5);
        };
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        if (state.getValue(SEGMENT) != 0) {
            var parent = level.getBlockState(base(pos, state));
            return parent.is(this) && parent.getValue(SEGMENT) == 0 && parent.getValue(TALL);
        }
        Direction mount = state.getValue(BlockStateProperties.HANGING) ? Direction.UP : Direction.DOWN;
        return level.getBlockState(pos.relative(mount)).isFaceSturdy(level, pos.relative(mount), mount.getOpposite());
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moved) {
        if (level instanceof ServerLevel server && !previous.is(this) && state.getValue(SEGMENT) == 0) server.scheduleTick(pos, this, 1);
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        BlockPos base = base(pos, state);
        TrafficControl.get(level).removeEquipment(level, base);
        if (!state.getValue(TALL)) return;
        for (int part = 0; part <= 2; part++) {
            BlockPos at = base.above(part);
            if (at.equals(pos)) continue;
            var neighbor = level.getBlockState(at);
            if (neighbor.is(this) && neighbor.getValue(TALL) && neighbor.getValue(SEGMENT) == part) level.removeBlock(at, false);
        }
    }

    @Override
    protected void tick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random) {
        if (!state.canSurvive(level, pos)) {
            level.destroyBlock(pos, true);
            return;
        }
        if (!state.getValue(BlockStateProperties.HANGING) && !state.getValue(TALL)
            && level.getBlockState(pos.above()).isAir() && level.getBlockState(pos.above(2)).isAir()) {
            state = state.setValue(TALL, true);
            level.setBlock(pos, state, UPDATE_CLIENTS);
            installMast(level, pos, state);
        }
        if (state.getValue(TALL)) {
            for (int part = 1; part <= 2; part++) {
                var above = level.getBlockState(pos.above(part));
                if (!above.is(this) || !above.getValue(TALL) || above.getValue(SEGMENT) != part) {
                    level.destroyBlock(pos, true);
                    return;
                }
            }
        }
        var ctc = TrafficControl.get(level);
        if (!(level.getBlockEntity(pos) instanceof DispatchLabel)) DispatchLabel.refresh(level, pos);
        var device = ctc.device(pos);
        var tower = device == null ? null : ctc.tower(device.tower());
        var controller = device == null ? null : ctc.controller(device.tower());
        var aspect = tower == null && controller == null ? TrafficControl.Aspect.STOP : ctc.aspect(level, pos);
        boolean available = tower != null || controller != null && controller.available(level);
        var updated = state.setValue(ASPECT, aspect.ordinal()).setValue(PAIR, device == null ? 0 : available ? 1 : 2);
        if (updated != state) {
            level.setBlock(pos, updated, UPDATE_CLIENTS);
            if (updated.getValue(TALL)) for (int part = 1; part <= 2; part++) {
                var upper = updated.setValue(SEGMENT, part);
                if (level.getBlockState(pos.above(part)) != upper) level.setBlock(pos.above(part), upper, UPDATE_CLIENTS);
            }
        }
        level.scheduleTick(pos, this, 2);
    }

    float modelYaw(BlockState state) {
        return -(FACINGS.indexOf(state.getValue(FACING)) * 90 + (state.getValue(DIAGONAL) ? 45 : 0));
    }

    static Vec3 travel(BlockState state) {
        int facing = FACINGS.indexOf(state.getValue(FACING)) * 2 + (state.getValue(DIAGONAL) ? 1 : 0);
        return Vec3.directionFromRotation(0, facing * 45);
    }

    static List<Binding> bindings(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof TrafficSignal)) return List.of();
        Vec3 origin = Vec3.atCenterOf(pos);
        Vec3 travel = travel(state);
        boolean hanging = state.getValue(BlockStateProperties.HANGING);
        List<Binding> bindings = new ArrayList<>();
        var seen = new java.util.HashSet<RailRouting.Key>();
        for (BlockPos cell : BlockPos.betweenClosed(pos.offset(-4, -8, -4), pos.offset(4, 0, 4))) {
            if (!level.isLoaded(cell) || !RailNetwork.isRail(level.getBlockState(cell))) continue;
            for (var rail : RailNetwork.physicalRailsAt(level, cell)) {
                if (!seen.add(RailRouting.Key.of(rail))) continue;
                double distance = hanging ? rail.path().projectHorizontally(origin.subtract(rail.origin())) : rail.project(origin);
                Vec3 tangent = rail.path().tangent(distance);
                if (Math.abs(tangent.dot(travel)) < 0.70) continue;
                int direction = tangent.dot(travel) > 0 ? 1 : -1;
                Vec3 delta = origin.subtract(rail.point(distance));
                double right = -delta.dot(SwitchLayout.lateral(tangent.scale(direction)));
                double along = Math.abs(delta.dot(hanging ? tangent.multiply(1, 0, 1).normalize() : tangent));
                if (along > 0.15 || (hanging ? Math.abs(right) > 1.5 || delta.y < 1.8
                    : right < -1.5 || right > 3.5 || Math.abs(right) < 0.55 || delta.y > 1.6)) continue;
                var point = rail.point(distance);
                boolean atExit = (direction > 0 ? rail.path().length - distance : distance) < 1e-5;
                bindings.add(new Binding(rail.root(), rail.route(), direction, distance, delta.lengthSqr(),
                    point, tangent.scale(direction), atExit));
            }
        }
        bindings.sort(Comparator.comparingDouble(Binding::offset).thenComparing(Binding::atExit)
            .thenComparing(Binding::rail).thenComparingInt(Binding::route));
        List<Binding> unique = new ArrayList<>();
        for (var candidate : bindings) {
            if (unique.stream().noneMatch(candidate::sameTrack)) unique.add(candidate);
        }
        return List.copyOf(unique);
    }
}
