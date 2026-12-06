package org.ja4.trainmod;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.BlockHitResult;
import org.jspecify.annotations.Nullable;

final class ShippingContainer extends BaseEntityBlock {
    static final IntegerProperty PART = IntegerProperty.create("part", 0, 3);
    static final EnumProperty<Direction> FACING = EnumProperty.create("facing", Direction.class, Direction.Plane.HORIZONTAL);
    final int length;

    ShippingContainer(int length, Properties properties) {
        super(properties);
        this.length = length;
        registerDefaultState(defaultBlockState().setValue(PART, 0).setValue(FACING, Direction.SOUTH));
    }

    static int length(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof Kit kit ? kit.container.length : 0;
    }

    static String label(@Nullable Component name) { return name == null ? "" : name.getString(80).strip(); }

    static String label(ItemStack stack) { return label(stack.get(DataComponents.CUSTOM_NAME)); }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(PART, FACING); }

    @Override
    protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Override
    public @Nullable Hold newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == 0 ? new Hold(pos, state) : null;
    }

    static @Nullable Hold at(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof ShippingContainer)) return null;
        var root = pos.relative(state.getValue(FACING), -state.getValue(PART));
        return level.isLoaded(root) && level.getBlockEntity(root) instanceof Hold hold ? hold : null;
    }

    private Map<BlockPos, BlockState> parts(BlockPos root, Direction facing) {
        Map<BlockPos, BlockState> result = new LinkedHashMap<>();
        for (int i = 0; i < length; i++) {
            result.put(root.relative(facing, i), defaultBlockState().setValue(FACING, facing).setValue(PART, i));
        }
        return result;
    }

    boolean place(ServerLevel level, ServerPlayer player, BlockPos root, Direction facing, ItemStack stack) {
        var parts = parts(root, facing);
        for (var pos : parts.keySet()) {
            var support = pos.below();
            if (!level.isLoaded(pos) || !level.getFluidState(pos).isEmpty() || RailNetwork.isRail(level.getBlockState(pos))
                || !level.getBlockState(support).isFaceSturdy(level, support, Direction.UP)) return false;
        }
        if (!PowerStructure.place(level, player, parts, root.below())) return false;
        if (level.getBlockEntity(root) instanceof Hold hold) {
            hold.applyComponentsFromItemStack(stack);
            hold.setChanged();
            var state = hold.getBlockState();
            level.sendBlockUpdated(root, state, state, Block.UPDATE_CLIENTS);
            return true;
        }
        PowerStructure.remove(level, parts);
        return false;
    }

    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                          InteractionHand hand, BlockHitResult hit) {
        return stack.is(Trainmod.CRANE_CONTROL.get()) ? InteractionResult.PASS : InteractionResult.TRY_WITH_EMPTY_HAND;
    }

    @Override
    protected @Nullable MenuProvider getMenuProvider(BlockState state, Level level, BlockPos pos) {
        return at(level, pos) instanceof Hold hold && hold.complete(level) ? hold : null;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel && getMenuProvider(state, level, pos) instanceof Hold hold) player.openMenu(hold);
        return InteractionResult.SUCCESS;
    }

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, ItemStack tool,
                                       boolean willHarvest, FluidState fluid) {
        if (level instanceof ServerLevel server && player instanceof ServerPlayer miner) {
            if (at(level, pos) instanceof Hold hold) {
                if (!hold.mayLift(server, miner)) return false;
                // Snapshot before removing the shared block entity.
                var packed = hold.pack();
                boolean preserve = !hold.isEmpty() || hold.getCustomName() != null;
                if (!TrackWork.removeTrack(server, hold.parts())) return false;
                if (server.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.BLOCK_DROPS)) {
                    if (preserve || willHarvest && !miner.preventsBlockDrops()) popResource(server, pos, packed);
                }
                return true;
            }
        }
        return super.onDestroyedByPlayer(state, level, pos, player, tool, willHarvest, fluid);
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        var root = pos.relative(state.getValue(FACING), -state.getValue(PART));
        if (state.getValue(PART) != 0 && level.getBlockEntity(root) instanceof Hold hold) {
            Containers.dropContents(level, root, hold);
        }
        PowerStructure.remove(level, parts(root, state.getValue(FACING)));
    }

    static final class Kit extends BlockItem {
        private final ShippingContainer container;

        Kit(ShippingContainer container, Properties properties) {
            super(container, properties);
            this.container = container;
        }

        @Override
        public InteractionResult useOn(UseOnContext context) {
            if (context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
            if (!(context.getPlayer() instanceof ServerPlayer player)) return InteractionResult.FAIL;
            var placement = new BlockPlaceContext(context);
            if (!container.place(player.level(), player, placement.getClickedPos(), placement.getHorizontalDirection(), context.getItemInHand())) {
                return InteractionResult.FAIL;
            }
            context.getItemInHand().consume(1, player);
            return InteractionResult.SUCCESS;
        }
    }

    static final class Hold extends BaseContainerBlockEntity {
        private NonNullList<ItemStack> items;

        Hold(BlockPos pos, BlockState state) {
            super(Trainmod.SHIPPING_CONTAINER_ENTITY.get(), pos, state);
            items = NonNullList.withSize(((ShippingContainer) state.getBlock()).length == 2 ? 27 : 54, ItemStack.EMPTY);
        }

        Map<BlockPos, BlockState> parts() {
            var state = getBlockState();
            return ((ShippingContainer) state.getBlock()).parts(worldPosition, state.getValue(FACING));
        }

        boolean complete(Level level) { return PowerStructure.isComplete(level, parts()); }

        boolean mayLift(ServerLevel level, ServerPlayer player) {
            return complete(level) && parts().entrySet().stream()
                .allMatch(entry -> TrackWork.mayBreak(level, player, entry.getKey(), entry.getValue()));
        }

        ItemStack pack() {
            var stack = new ItemStack(getBlockState().getBlock().asItem());
            stack.applyComponents(collectComponents());
            return stack;
        }

        @Override
        public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
            var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, registries);
            output.storeNullable("CustomName", ComponentSerialization.CODEC, getCustomName());
            return output.buildResult();
        }

        @Override
        public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }

        @Override
        public void preRemoveSideEffects(BlockPos pos, BlockState state) {
            if (level instanceof ServerLevel server) Containers.dropContents(server, pos, this);
        }

        @Override
        protected Component getDefaultName() { return getBlockState().getBlock().getName(); }
        @Override
        protected NonNullList<ItemStack> getItems() { return items; }
        @Override
        protected void setItems(NonNullList<ItemStack> stacks) { items = stacks; }
        @Override
        public int getContainerSize() { return items.size(); }
        @Override
        public boolean canPlaceItem(int slot, ItemStack stack) { return ShippingContainer.length(stack) == 0; }

        @Override
        protected ChestMenu createMenu(int id, Inventory inventory) {
            return items.size() == 27 ? ChestMenu.threeRows(id, inventory, this) : ChestMenu.sixRows(id, inventory, this);
        }

        @Override
        protected void loadAdditional(ValueInput input) {
            super.loadAdditional(input);
            items.clear();
            ContainerHelper.loadAllItems(input, items);
        }

        @Override
        protected void saveAdditional(ValueOutput output) {
            super.saveAdditional(output);
            ContainerHelper.saveAllItems(output, items);
        }
    }
}
