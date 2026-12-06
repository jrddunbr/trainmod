package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.LodestoneTracker;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

final class ContainerCrane extends BaseEntityBlock {
    static final int HEIGHT = 4;
    static final int WIDTH = 6;
    static final EnumProperty<Direction> FACING = EnumProperty.create("facing", Direction.class, Direction.Plane.HORIZONTAL);
    record Part(int across, int up) {
        BlockPos at(BlockPos root, Direction facing) { return root.above(up).relative(facing.getClockWise(), across); }
        BlockPos root(BlockPos pos, Direction facing) { return pos.below(up).relative(facing.getClockWise(), -across); }
        boolean beam() { return up == HEIGHT; }
        boolean end() { return across == 0 || across == WIDTH; }
    }
    static final List<Part> PARTS = parts();
    static final IntegerProperty PART = IntegerProperty.create("part", 0, PARTS.size() - 1);
    private static final VoxelShape POST = box(3, 0, 3, 13, 16, 13);
    private static final Map<Direction, VoxelShape> BEAMS = Shapes.rotateHorizontal(box(0, 0, 4, 16, 12, 12));

    ContainerCrane(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(PART, 0));
    }

    private static List<Part> parts() {
        List<Part> result = new ArrayList<>();
        for (int side : new int[]{0, WIDTH}) for (int y = 0; y < HEIGHT; y++) result.add(new Part(side, y));
        for (int side = 0; side <= WIDTH; side++) result.add(new Part(side, HEIGHT));
        return List.copyOf(result);
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(FACING, PART); }
    @Override
    protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    @Override
    public @Nullable Gantry newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == 0 ? new Gantry(pos, state) : null;
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        var part = PARTS.get(state.getValue(PART));
        if (!part.beam()) return POST;
        return part.end() ? Shapes.or(POST, BEAMS.get(state.getValue(FACING))) : BEAMS.get(state.getValue(FACING));
    }

    private Map<BlockPos, BlockState> structure(BlockPos root, Direction facing) {
        var result = new LinkedHashMap<BlockPos, BlockState>();
        for (int index = 0; index < PARTS.size(); index++) {
            result.put(PARTS.get(index).at(root, facing), defaultBlockState().setValue(FACING, facing).setValue(PART, index));
        }
        return result;
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        var facing = state.getValue(FACING);
        var root = PARTS.get(state.getValue(PART)).root(pos, facing);
        if (!pos.equals(root) && level.getBlockEntity(root) instanceof Gantry crane && !crane.load.isEmpty()) {
            popResource(level, root, crane.load);
            crane.load = ItemStack.EMPTY;
        }
        PowerStructure.remove(level, structure(root, facing));
    }

    @Override
    public void playerDestroy(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity entity, ItemStack tool) {
        super.playerDestroy(level, player, pos, state, entity, tool);
        popResource(level, pos, new ItemStack(asItem()));
    }

    static final class Kit extends BlockItem {
        private final ContainerCrane crane;

        Kit(ContainerCrane crane, Properties properties) {
            super(crane, properties);
            this.crane = crane;
        }

        @Override
        public InteractionResult useOn(UseOnContext context) {
            if (context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
            if (!(context.getPlayer() instanceof ServerPlayer player)) return InteractionResult.FAIL;
            var placement = new BlockPlaceContext(context);
            var root = placement.getClickedPos();
            var facing = placement.getHorizontalDirection();
            var level = player.level();
            for (var foot : List.of(root.below(), root.relative(facing.getClockWise(), WIDTH).below())) {
                if (!level.getBlockState(foot).isFaceSturdy(level, foot, Direction.UP)) return InteractionResult.FAIL;
            }
            if (!PowerStructure.place(level, player, crane.structure(root, facing), root.below())) return InteractionResult.FAIL;
            context.getItemInHand().consume(1, player);
            return InteractionResult.SUCCESS;
        }
    }

    static final class Control extends Item {
        Control(Properties properties) { super(properties); }

        private static @Nullable Gantry bound(ServerLevel level, ItemStack tool) {
            var tracker = tool.get(DataComponents.LODESTONE_TRACKER);
            if (tracker == null || tracker.target().isEmpty()) return null;
            var target = tracker.target().orElseThrow();
            return target.dimension().equals(level.dimension()) && level.isLoaded(target.pos())
                && level.getBlockEntity(target.pos()) instanceof Gantry crane ? crane : null;
        }

        @Override
        public InteractionResult useOn(UseOnContext context) {
            if (context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
            if (!(context.getPlayer() instanceof ServerPlayer player)) return InteractionResult.FAIL;
            var level = player.level();
            var pos = context.getClickedPos();
            var tool = context.getItemInHand();
            var state = level.getBlockState(pos);
            if (state.getBlock() instanceof ContainerCrane) {
                var root = PARTS.get(state.getValue(PART)).root(pos, state.getValue(FACING));
                if (!(level.getBlockEntity(root) instanceof Gantry crane) || !crane.available(level, player)) return InteractionResult.FAIL;
                tool.set(DataComponents.LODESTONE_TRACKER, new LodestoneTracker(Optional.of(GlobalPos.of(level.dimension(), root)), false));
                message(player, "crane_linked");
                return InteractionResult.SUCCESS;
            }
            var crane = bound(level, tool);
            if (crane == null) {
                message(player, "crane_unlinked");
                return InteractionResult.FAIL;
            }
            var placement = new BlockPlaceContext(context);
            boolean changed = crane.ground(level, player, pos, placement.getClickedPos(), placement.getHorizontalDirection());
            message(player, changed ? "crane_transferred" : "crane_blocked");
            return changed ? InteractionResult.SUCCESS : InteractionResult.FAIL;
        }

        static void car(ServerLevel level, ServerPlayer player, ItemStack tool, TrainVehicle car, Vec3 hit) {
            var crane = bound(level, tool);
            if (crane == null) {
                message(player, "crane_unlinked");
                return;
            }
            boolean changed = crane.car(level, player, car, hit);
            message(player, changed ? "crane_transferred" : "crane_blocked");
        }

        private static void message(ServerPlayer player, String id) {
            player.sendOverlayMessage(Component.translatable("message.trainmod." + id));
        }
    }

    static final class Gantry extends BlockEntity {
        private ItemStack load = ItemStack.EMPTY;
        private BlockPos hook = BlockPos.ZERO;
        private Direction heading = Direction.SOUTH;
        private int displayedLength;
        private String displayedLabel = "";

        Gantry(BlockPos pos, BlockState state) { super(Trainmod.CONTAINER_CRANE_ENTITY.get(), pos, state); }

        int displayedLength() { return displayedLength; }
        String displayedLabel() { return displayedLabel; }
        BlockPos hook() { return hook; }
        Direction heading() { return heading; }

        boolean available(ServerLevel level, ServerPlayer player) {
            var state = getBlockState();
            return level.mayInteract(player, worldPosition) && !player.blockActionRestricted(level, worldPosition, player.gameMode())
                && state.getBlock() instanceof ContainerCrane crane
                && PowerStructure.isComplete(level, crane.structure(worldPosition, state.getValue(FACING)));
        }

        private boolean reaches(ServerLevel level, BlockPos cell) {
            Direction facing = getBlockState().getValue(FACING);
            BlockPos center = worldPosition.relative(facing.getClockWise(), WIDTH / 2);
            BlockPos delta = cell.subtract(center);
            int across = facing.getAxis() == Direction.Axis.Z ? delta.getX() : delta.getZ();
            int along = facing.getAxis() == Direction.Axis.Z ? delta.getZ() : delta.getX();
            return Math.abs(across) <= 2 && Math.abs(along) <= 3 && delta.getY() >= -1
                && delta.getY() < HEIGHT && level.isLoaded(cell);
        }

        private boolean clearHoist(ServerLevel level, AABB cargo) {
            double beam = worldPosition.getY() + HEIGHT;
            if (cargo.maxY + 0.08 > beam) return false;
            var space = new AABB(cargo.minX + 0.01, cargo.maxY, cargo.minZ + 0.01,
                cargo.maxX - 0.01, beam - 0.01, cargo.maxZ - 0.01);
            for (var cell : BlockPos.betweenClosed(BlockPos.containing(space.minX, space.minY, space.minZ),
                BlockPos.containing(space.maxX, space.maxY, space.maxZ))) {
                if (!reaches(level, cell)) return false;
            }
            return !level.getBlockCollisions(null, space).iterator().hasNext();
        }

        boolean ground(ServerLevel level, ServerPlayer player, BlockPos clicked, BlockPos destination, Direction facing) {
            if (!available(level, player)) return false;
            if (load.isEmpty()) {
                var hold = ShippingContainer.at(level, clicked);
                if (hold == null || !hold.mayLift(level, player)) return false;
                var root = hold.getBlockPos();
                var direction = hold.getBlockState().getValue(ShippingContainer.FACING);
                if (!clearHoist(level, groundBox(root, direction, hold.parts().size()))) return false;
                var packed = hold.pack();
                if (!TrackWork.removeTrack(level, hold.parts())) return false;
                setLoad(level, packed, root, direction);
                return true;
            }
            if (!(load.getItem() instanceof BlockItem item) || !(item.getBlock() instanceof ShippingContainer container)
                || !clearHoist(level, groundBox(destination, facing, container.length))
                || !container.place(level, player, destination, facing, load)) return false;
            setLoad(level, ItemStack.EMPTY, destination, facing);
            return true;
        }

        private static AABB groundBox(BlockPos root, Direction facing, int length) {
            return new AABB(root).minmax(new AABB(root.relative(facing, length - 1)));
        }

        boolean car(ServerLevel level, ServerPlayer player, TrainVehicle car, Vec3 local) {
            if (!available(level, player) || !reaches(level, car.blockPosition())
                || !level.mayInteract(player, car.blockPosition())
                || player.blockActionRestricted(level, car.blockPosition(), player.gameMode())
                || !org.ja4.trainmod.api.RailcarType.stationaryForTransfer(car)) return false;
            int slot = (local.y >= WellCargo.FLOOR + 1 || player.isSecondaryUseActive() ? 2 : 0) + (local.z < 0 ? 1 : 0);
            var shape = load.isEmpty() ? car.containerAt(slot) : new WellCargo.Load(
                ShippingContainer.length(load) == 4 ? slot & ~1 : slot, ShippingContainer.length(load));
            if (shape == null) return false;
            var box = car.currentFrame(car.position()).worldBounds(shape.bounds());
            if (!clearHoist(level, box)) return false;
            BlockPos anchor = BlockPos.containing(box.getCenter().subtract(Vec3.directionFromRotation(0, car.getYRot())
                .scale(shape.length() / 2.0 - 0.5)));
            var facing = Direction.getApproximateNearest(car.facing().x, 0, car.facing().z);
            if (load.isEmpty()) {
                var removed = car.unloadContainer(slot);
                if (removed.isEmpty()) return false;
                setLoad(level, removed, anchor, facing);
            } else {
                if (level.getBlockCollisions(car, box.deflate(0.02)).iterator().hasNext() || !car.loadContainer(slot, load)) return false;
                setLoad(level, ItemStack.EMPTY, anchor, facing);
            }
            return true;
        }

        private void setLoad(ServerLevel level, ItemStack stack, BlockPos anchor, Direction facing) {
            load = stack;
            hook = anchor;
            heading = facing;
            displayedLength = ShippingContainer.length(stack);
            displayedLabel = ShippingContainer.label(stack);
            setChanged();
            var state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }

        @Override
        public void preRemoveSideEffects(BlockPos pos, BlockState state) {
            if (level instanceof ServerLevel server && !load.isEmpty()) popResource(server, pos, load);
        }

        @Override
        protected void loadAdditional(ValueInput input) {
            super.loadAdditional(input);
            load = input.read("Load", ItemStack.OPTIONAL_CODEC).orElse(ItemStack.EMPTY);
            displayedLength = input.getIntOr("Length", ShippingContainer.length(load));
            displayedLabel = input.getString("Label").orElseGet(() -> ShippingContainer.label(load));
            hook = input.read("Hook", BlockPos.CODEC).orElse(BlockPos.ZERO);
            heading = input.read("Heading", Direction.CODEC).orElse(Direction.SOUTH);
        }

        @Override
        protected void saveAdditional(ValueOutput output) {
            super.saveAdditional(output);
            if (!load.isEmpty()) output.store("Load", ItemStack.OPTIONAL_CODEC, load);
            output.store("Hook", BlockPos.CODEC, hook);
            output.store("Heading", Direction.CODEC, heading);
        }

        @Override
        public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
            var tag = saveCustomOnly(registries);
            tag.remove("Load");
            tag.putInt("Length", displayedLength());
            tag.putString("Label", displayedLabel());
            return tag;
        }

        @Override
        public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
    }
}
