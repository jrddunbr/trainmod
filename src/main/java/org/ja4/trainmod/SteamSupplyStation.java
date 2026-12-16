package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.transfer.ResourceHandlerUtil;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import org.jspecify.annotations.Nullable;

final class SteamSupplyStation extends BaseEntityBlock {
    static final int WATER_CAPACITY = 32_000;
    static final int COAL_PAGE_SIZE = 54;
    private static final double SPOUT_REACH = 3;
    private static final float SPOUT_REST = .67f;
    static final double SPOUT_DROP = .35;
    private static final Map<Direction, VoxelShape> BUNKER_UPPER = Shapes.rotateHorizontal(Shapes.or(
        box(0, 0, 12, 16, 12, 16), box(0, 0, 8, 16, 8, 12),
        box(0, 0, 4, 16, 5, 8), box(0, 0, 0, 16, 2, 4)));
    private static final VoxelShape POST = box(4, 0, 4, 12, 16, 12);

    enum Surface { TANK_BOTTOM, TANK_MIDDLE, TANK_TOP, POST, BUNKER_BACK, BUNKER_FRONT, BUNKER_UPPER }

    record Part(int across, int height, int forward, Surface surface) {
        BlockPos at(BlockPos core, Direction facing) {
            return core.above(height).relative(facing, forward).relative(facing.getClockWise(), across);
        }

        BlockPos core(BlockPos part, Direction facing) {
            return part.below(height).relative(facing, -forward).relative(facing.getClockWise(), -across);
        }
    }

    enum Kind {
        WATER_TOWER("water_tower", waterParts()),
        COAL_BUNKER("coal_bunker", bunkerParts());

        final String id;
        final List<Part> parts;

        Kind(String id, List<Part> parts) {
            this.id = id;
            this.parts = parts;
        }

        private static List<Part> waterParts() {
            var parts = new ArrayList<Part>();
            parts.add(new Part(0, 0, 0, Surface.TANK_BOTTOM));
            for (int y = 0; y < 3; y++) {
                var surface = switch (y) {
                    case 0 -> Surface.TANK_BOTTOM;
                    case 1 -> Surface.TANK_MIDDLE;
                    default -> Surface.TANK_TOP;
                };
                for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                    if (y != 0 || x != 0 || z != 0) parts.add(new Part(x, y, z, surface));
                }
            }
            for (int y = -3; y < 0; y++) for (int x : new int[]{-1, 1}) for (int z : new int[]{-1, 1}) {
                parts.add(new Part(x, y, z, Surface.POST));
            }
            return List.copyOf(parts);
        }

        private static List<Part> bunkerParts() {
            var parts = new ArrayList<Part>();
            parts.add(new Part(0, 0, 0, Surface.BUNKER_BACK));
            for (int x = -1; x <= 1; x++) {
                if (x != 0) parts.add(new Part(x, 0, 0, Surface.BUNKER_BACK));
                parts.add(new Part(x, 0, 1, Surface.BUNKER_FRONT));
                parts.add(new Part(x, 1, 0, Surface.BUNKER_UPPER));
            }
            return List.copyOf(parts);
        }
    }

    static final IntegerProperty PART = IntegerProperty.create("part", 0, Kind.WATER_TOWER.parts.size() - 1);
    private static final EnumProperty<Direction> FACING = BlockStateProperties.HORIZONTAL_FACING;
    final Kind kind;

    SteamSupplyStation(Kind kind, Properties properties) {
        super(properties);
        this.kind = kind;
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(PART, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, PART);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection().getOpposite());
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        int index = state.getValue(PART);
        if (index >= kind.parts.size()) return Shapes.block();
        return switch (kind.parts.get(index).surface()) {
            case POST -> POST;
            case BUNKER_UPPER -> BUNKER_UPPER.get(state.getValue(FACING));
            default -> Shapes.block();
        };
    }

    @Override
    public @Nullable Machine newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == 0 ? new Machine(pos, state) : null;
    }

    @Override
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (state.getValue(PART) != 0) return null;
        return createTickerHelper(type, Trainmod.STEAM_SUPPLY_ENTITY.get(), (world, pos, block, machine) -> machine.tick(world));
    }

    Map<BlockPos, BlockState> parts(BlockPos core, BlockState state) {
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        for (int index = 0; index < kind.parts.size(); index++) {
            changes.put(kind.parts.get(index).at(core, state.getValue(FACING)), state.setValue(PART, index));
        }
        return changes;
    }

    private @Nullable Machine controller(Level level, BlockPos pos, BlockState state) {
        int index = state.getValue(PART);
        if (index >= kind.parts.size()) return null;
        var root = kind.parts.get(index).core(pos, state.getValue(FACING));
        if (!level.isLoaded(root) || !level.getBlockState(root).is(this)
            || level.getBlockState(root).getValue(FACING) != state.getValue(FACING)) return null;
        return level.getBlockEntity(root) instanceof Machine machine ? machine : null;
    }

    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                          Player player, InteractionHand hand, BlockHitResult hit) {
        if (kind != Kind.WATER_TOWER) return InteractionResult.TRY_WITH_EMPTY_HAND;
        var container = ItemAccess.forPlayerInteraction(player, hand).getCapability(Capabilities.Fluid.ITEM);
        if (container == null) return InteractionResult.TRY_WITH_EMPTY_HAND;
        if (level instanceof ServerLevel && controller(level, pos, state) instanceof Machine machine) {
            if (ResourceHandlerUtil.moveFirst(container, machine.water, Machine.WATER::equals, 1000, null) == null) {
                ResourceHandlerUtil.moveFirst(machine.water, container, Machine.WATER::equals, 1000, null);
            }
            machine.showWater(player);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel && controller(level, pos, state) instanceof Machine machine) {
            if (kind == Kind.WATER_TOWER) machine.showWater(player);
            else machine.openCoal(player);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, ItemStack tool,
                                       boolean willHarvest, FluidState fluid) {
        if (level instanceof ServerLevel server && player instanceof ServerPlayer miner
            && controller(level, pos, state) instanceof Machine machine) {
            if (parts(machine.getBlockPos(), state).entrySet().stream().anyMatch(entry ->
                PowerStructure.matches(server, entry.getKey(), entry.getValue())
                    && !TrackWork.mayBreak(server, miner, entry.getKey(), entry.getValue()))) return false;
            if (!level.removeBlock(pos, false)) return false;
            if (state.getValue(PART) != 0 && willHarvest && !miner.preventsBlockDrops()) popResource(server, pos, new ItemStack(this));
            return true;
        }
        return super.onDestroyedByPlayer(state, level, pos, player, tool, willHarvest, fluid);
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        if (state.getValue(PART) != 0 && controller(level, pos, state) instanceof Machine machine) machine.dismantle(level, pos);
    }

    static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlock(Capabilities.Fluid.BLOCK, (level, pos, state, entity, side) -> {
            var station = (SteamSupplyStation) state.getBlock();
            var machine = station.controller(level, pos, state);
            return machine == null || station.kind.parts.get(state.getValue(PART)).surface() == Surface.POST ? null : machine.water;
        }, Trainmod.WATER_TOWER.get());
        event.registerBlock(Capabilities.Item.BLOCK, (level, pos, state, entity, side) -> {
            var machine = ((SteamSupplyStation) state.getBlock()).controller(level, pos, state);
            return machine == null ? null : machine.coalPort;
        }, Trainmod.COAL_BUNKER.get());
    }

    static final class Kit extends BlockItem {
        private final SteamSupplyStation block;

        Kit(SteamSupplyStation block, Properties properties) {
            super(block, properties);
            this.block = block;
        }

        @Override
        protected boolean placeBlock(BlockPlaceContext context, BlockState state) {
            var level = context.getLevel();
            var pos = context.getClickedPos();
            var core = block.kind == Kind.WATER_TOWER ? pos.above(3) : pos;
            var parts = block.parts(core, state);
            if (context.getPlayer() == null || !PowerStructure.fits(level, context.getPlayer(), parts)) return false;
            for (var cell : parts.keySet()) {
                if (!level.getFluidState(cell).isEmpty()) return false;
                if (cell.getY() == pos.getY() && !level.getBlockState(cell.below()).isFaceSturdy(level, cell.below(), Direction.UP))
                    return false;
            }
            if (level.isClientSide()) return true;
            if (!(level instanceof ServerLevel server) || !(context.getPlayer() instanceof ServerPlayer player)) return false;
            var support = pos.relative(context.getClickedFace().getOpposite());
            if (!TrackWork.apply(server, player, parts, server.getBlockState(support))) return false;
            parts.keySet().forEach(server::invalidateCapabilities);
            return true;
        }
    }

    static final class Machine extends BlockEntity {
        private static final FluidResource WATER = FluidResource.of(Fluids.WATER);
        final Kind kind;
        final FluidStacksResourceHandler water = new FluidStacksResourceHandler(1, WATER_CAPACITY) {
            @Override public boolean isValid(int slot, FluidResource resource) { return WATER.equals(resource); }
            @Override protected void onContentsChanged(int index, FluidStack previous) { setChanged(); }
        };
        private final SimpleContainer coalFirst = coalPage();
        private final SimpleContainer coalSecond = coalPage();
        private final CompoundContainer coal = new CompoundContainer(coalFirst, coalSecond);
        private final ResourceHandler<ItemResource> coalPort = VanillaContainerWrapper.of(coal);
        private boolean dismantling;
        private Vec3 spoutTarget = Vec3.ZERO;
        private float yaw, previousYaw, reach = SPOUT_REST, previousReach = SPOUT_REST;

        Machine(BlockPos pos, BlockState state) {
            super(Trainmod.STEAM_SUPPLY_ENTITY.get(), pos, state);
            kind = ((SteamSupplyStation) state.getBlock()).kind;
            yaw = previousYaw = heading(facing().getUnitVec3());
        }

        private SimpleContainer coalPage() {
            return new SimpleContainer(COAL_PAGE_SIZE) {
                @Override public boolean canPlaceItem(int slot, ItemStack stack) { return stack.is(Items.COAL); }
                @Override public boolean stillValid(Player player) {
                    return !isRemoved() && player.level() == level && player.distanceToSqr(Vec3.atCenterOf(worldPosition)) <= 64;
                }
                @Override public void setChanged() {
                    super.setChanged();
                    Machine.this.setChanged();
                }
            };
        }

        Direction facing() { return getBlockState().getValue(FACING); }

        Vec3 pivot() { return Vec3.atCenterOf(worldPosition).add(facing().getUnitVec3().scale(1.53)).add(0, -.05, 0); }

        float yaw(float partial) { return Mth.rotLerp(partial, previousYaw, yaw); }

        float reach(float partial) { return Mth.lerp(partial, previousReach, reach); }

        private static float heading(Vec3 direction) {
            return (float) Math.toDegrees(Math.atan2(direction.x, direction.z));
        }

        private void tick(Level world) {
            if (kind == Kind.WATER_TOWER) {
                if (world instanceof ServerLevel server && world.getGameTime() % 4 == 0) seekTender(server);
                advanceSpout();
            } else if (world instanceof ServerLevel server && world.getGameTime() % 4 == 0) {
                transferCoal(server);
            }
        }

        private void advanceSpout() {
            previousYaw = yaw;
            previousReach = reach;
            var direction = spoutTarget.equals(Vec3.ZERO) ? facing().getUnitVec3() : spoutTarget;
            yaw = Mth.approachDegrees(yaw, heading(direction), 11);
            reach = Mth.approach(reach, spoutTarget.equals(Vec3.ZERO) ? SPOUT_REST : (float) direction.horizontalDistance(), .23f);
        }

        private @Nullable TrainVehicle nearest(ServerLevel level, Vec3 start, AABB area, boolean liquid) {
            TrainVehicle result = null;
            double nearest = SPOUT_REACH * SPOUT_REACH;
            for (var car : level.getEntitiesOfClass(TrainVehicle.class, area, car -> car.tenderStock() != null && car.stationaryForTransfer(level))) {
                var point = liquid ? car.tenderFillPoint() : car.position();
                var delta = point.subtract(start);
                double distance = delta.horizontalDistanceSqr();
                var stock = car.tenderStock();
                if (stock == null || distance >= nearest) continue;
                if (liquid) {
                    if (stock.waterRoom() <= 0 || delta.y >= -SPOUT_DROP - .08 || delta.dot(facing().getUnitVec3()) < -.05) continue;
                    var nozzle = new Vec3(point.x, start.y - SPOUT_DROP, point.z);
                    if (level.clip(new ClipContext(nozzle, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE,
                        CollisionContext.empty())).getType() != HitResult.Type.MISS) continue;
                } else if (Math.abs(delta.y) > 1.5 || stock.coalCount() >= stock.fuelSlots() * 64) continue;
                nearest = distance;
                result = car;
            }
            return result;
        }

        private void seekTender(ServerLevel level) {
            var pivot = pivot();
            var car = water.getAmountAsInt(0) == 0 ? null
                : nearest(level, pivot, new AABB(pivot.add(-3, -5, -3), pivot.add(3, .5, 3)), true);
            var stock = car == null ? null : car.tenderStock();
            var target = car == null ? Vec3.ZERO : car.tenderFillPoint().subtract(pivot).multiply(1, 0, 1);
            if (target.distanceToSqr(spoutTarget) > .0001) {
                spoutTarget = target;
                var state = getBlockState();
                level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
            }
            if (stock == null || target.equals(Vec3.ZERO) || Math.abs(Mth.wrapDegrees(heading(target) - yaw)) > 3
                || Math.abs(target.horizontalDistance() - reach) > .08) return;
            try (var transaction = Transaction.openRoot()) {
                int transferred = water.extract(0, WATER, Math.min(stock.waterRoom(), 300), transaction);
                if (transferred == 0) return;
                transaction.commit();
                stock.fillWater(transferred);
            }
            var nozzle = pivot.add(target).subtract(0, SPOUT_DROP, 0);
            var hit = car.tenderFillPoint();
            int steps = Math.max(1, (int) Math.ceil((nozzle.y - hit.y) * 5));
            for (int step = 0; step <= steps; step++) {
                var point = nozzle.lerp(hit, step / (double) steps);
                level.sendParticles(ParticleTypes.FALLING_WATER, point.x, point.y, point.z, 2, .04, .04, .04, .01);
            }
            level.sendParticles(ParticleTypes.SPLASH, hit.x, hit.y, hit.z, 3, .12, .025, .12, .05);
        }

        private void transferCoal(ServerLevel level) {
            if (coal.isEmpty()) return;
            var center = Vec3.atBottomCenterOf(worldPosition).add(facing().getUnitVec3().scale(.5));
            var car = nearest(level, center, AABB.ofSize(center, 6, 4, 6), false);
            var stock = car == null ? null : car.tenderStock();
            if (stock == null) return;
            for (int slot = 0; slot < coal.getContainerSize(); slot++) {
                var stack = coal.getItem(slot);
                if (!stack.is(Items.COAL)) continue;
                coal.removeItem(slot, stock.fillCoal(Math.min(8, stack.getCount())));
                return;
            }
        }

        void showWater(Player player) {
            player.sendOverlayMessage(Component.translatable("message.trainmod.water_tower_level", water.getAmountAsInt(0), WATER_CAPACITY));
        }

        void openCoal(Player player) {
            boolean rear = player.isSecondaryUseActive();
            var storage = rear ? coalSecond : coalFirst;
            var title = Component.translatable("menu.trainmod.coal_bunker", rear ? 2 : 1);
            player.openMenu(new SimpleMenuProvider((id, inventory, ignored) ->
                new ChestMenu(MenuType.GENERIC_9x6, id, inventory, storage, 6) {
                    @Override
                    protected Slot addSlot(Slot slot) {
                        if (slot.container instanceof Inventory) return super.addSlot(slot);
                        return super.addSlot(new Slot(slot.container, slot.getSlotIndex(), slot.x, slot.y, slot.getSection()) {
                            @Override public boolean mayPlace(ItemStack stack) { return stack.is(Items.COAL); }
                        });
                    }
                }, title));
        }

        private void dismantle(ServerLevel level, BlockPos excluded) {
            if (dismantling) return;
            dismantling = true;
            if (kind == Kind.COAL_BUNKER) Containers.dropContents(level, worldPosition, coal);
            var parts = ((SteamSupplyStation) getBlockState().getBlock()).parts(worldPosition, getBlockState());
            parts.remove(excluded);
            PowerStructure.remove(level, parts);
            parts.keySet().forEach(level::invalidateCapabilities);
        }

        @Override
        public void preRemoveSideEffects(BlockPos pos, BlockState state) {
            if (level instanceof ServerLevel server) dismantle(server, pos);
        }

        @Override
        protected void loadAdditional(ValueInput input) {
            super.loadAdditional(input);
            if (kind == Kind.WATER_TOWER) input.child("Water").ifPresent(water::deserialize);
            else {
                readPage(input, "CoalFirst", coalFirst);
                readPage(input, "CoalSecond", coalSecond);
            }
        }

        private static void readPage(ValueInput input, String key, SimpleContainer page) {
            var stacks = input.read(key, ItemStack.OPTIONAL_CODEC.listOf()).orElse(List.of());
            for (int slot = 0; slot < page.getContainerSize(); slot++) {
                page.setItem(slot, slot < stacks.size() ? stacks.get(slot) : ItemStack.EMPTY);
            }
        }

        @Override
        protected void saveAdditional(ValueOutput output) {
            super.saveAdditional(output);
            if (kind == Kind.WATER_TOWER) water.serialize(output.child("Water"));
            else {
                output.store("CoalFirst", ItemStack.OPTIONAL_CODEC.listOf(), List.copyOf(coalFirst.getItems()));
                output.store("CoalSecond", ItemStack.OPTIONAL_CODEC.listOf(), List.copyOf(coalSecond.getItems()));
            }
        }

        @Override
        public CompoundTag getUpdateTag(HolderGetter.Provider registries) {
            var tag = new CompoundTag();
            tag.putDouble("SpoutX", spoutTarget.x);
            tag.putDouble("SpoutZ", spoutTarget.z);
            return tag;
        }

        @Override
        public @Nullable ClientboundBlockEntityDataPacket getUpdatePacket() {
            return kind == Kind.WATER_TOWER ? ClientboundBlockEntityDataPacket.create(this) : null;
        }

        @Override
        public void handleUpdateTag(ValueInput input) {
            spoutTarget = new Vec3(input.getDoubleOr("SpoutX", 0), 0, input.getDoubleOr("SpoutZ", 0));
        }

        @Override
        public void onDataPacket(net.minecraft.network.Connection connection, ValueInput input) { handleUpdateTag(input); }
    }
}
