package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Containers;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.transfer.ResourceHandler;
import net.neoforged.neoforge.transfer.ResourceHandlerUtil;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.resource.Resource;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.jspecify.annotations.Nullable;

final class CargoStation extends BaseEntityBlock {
    static final int CAR_TANK_CAPACITY = 32_000;
    static final int BUFFER_CAPACITY = 8_000;
    static final int DUMP_TICKS = 80;
    static final double CRADLE_DECK_HEIGHT = TrackGeometry.RAIL_HEIGHT - 1.2 / 16;
    private static final int DUMP_MIDPOINT = DUMP_TICKS / 2;
    private static final int BASE_PART = 7;
    private static final int GANTRY_BASE_PART = 11;
    private static final int CRADLE_TRACK = 3;
    // Keep the original three part numbers for existing stations.
    private static final List<Integer> TRACK_OFFSETS = List.of(-1, 0, 1, -2, 2);
    static final IntegerProperty PART = IntegerProperty.create("part", 0, GANTRY_BASE_PART + CRADLE_TRACK - 1);
    static final BooleanProperty MODERN = BooleanProperty.create("modern");
    static final BooleanProperty TRANSFER = BooleanProperty.create("transfer");
    static final int SLOTS = 9;
    static final int ROTARY_BUFFER_SLOTS = 4 * SLOTS;
    private static final double ALIGNMENT_TOLERANCE = 0.35;
    private static final VoxelShape DOCK_SUPPORT = Block.box(0, StationGeometry.SLAB_HEIGHT - 16, 0, 16, 16, 16);
    private static final VoxelShape GANTRY_POST = Block.box(6, 0, 6.45, 10, 16, 9.55);
    private static final VoxelShape GANTRY_FOOT = Shapes.or(GANTRY_POST, Block.box(4.5, 0, 4.5, 11.5, 4, 11.5));
    private static final VoxelShape GANTRY_HOPPER = Shapes.or(Block.box(6, 0, 6, 10, 7, 10), Block.box(1, 7, 1, 15, 16, 15));
    private static final VoxelShape FLUID_TANK = Block.box(1, 0, 1, 15, 15, 15);

    enum RotarySignal { RED, GREEN, ORANGE }

    record Contents(boolean whitelist, List<ItemResource> filters, FluidResource fluid, int amount, boolean loading,
                    boolean requiresPower) {
        static final Codec<Contents> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.BOOL.fieldOf("whitelist").forGetter(Contents::whitelist),
            ItemResource.OPTIONAL_CODEC.listOf(0, SLOTS).fieldOf("filters").forGetter(Contents::filters),
            FluidResource.OPTIONAL_CODEC.fieldOf("fluid").forGetter(Contents::fluid),
            Codec.intRange(0, BUFFER_CAPACITY).fieldOf("amount").forGetter(Contents::amount),
            Codec.BOOL.optionalFieldOf("loading", true).forGetter(Contents::loading),
            Codec.BOOL.optionalFieldOf("requires_power", false).forGetter(Contents::requiresPower)
        ).apply(instance, Contents::new));
        static final StreamCodec<RegistryFriendlyByteBuf, Contents> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.BOOL, Contents::whitelist, ItemResource.STREAM_CODEC.apply(ByteBufCodecs.list(SLOTS)), Contents::filters,
            FluidResource.STREAM_CODEC, Contents::fluid, ByteBufCodecs.VAR_INT, Contents::amount,
            ByteBufCodecs.BOOL, Contents::loading, ByteBufCodecs.BOOL, Contents::requiresPower, Contents::new);

        Contents {
            filters = List.copyOf(filters);
            amount = fluid.isEmpty() ? 0 : Math.clamp(amount, 0, BUFFER_CAPACITY);
            if (amount == 0) fluid = FluidResource.EMPTY;
        }
    }

    private record Offset(int across, int y, int along) {
        BlockPos from(BlockPos center, Direction facing, int sign) {
            return center.relative(facing.getClockWise(), sign * across).above(sign * y).relative(facing, sign * along);
        }
    }

    enum Kind {
        GONDOLA_LOADER(true, false, new Offset(0, 2, 0), new Offset(-1, 2, 0),
            new Offset(1, 2, 0), new Offset(-1, 1, 0), new Offset(1, 1, 0)),
        ROTARY_UNLOADER(false, false, new Offset(0, -2, 0), new Offset(-1, -1, -1),
            new Offset(1, -1, -1), new Offset(-1, -1, 1), new Offset(1, -1, 1)),
        SIDE_LOADER(true, false, new Offset(1, 0, 0), new Offset(1, -1, 0), new Offset(1, 0, -1)),
        SIDE_UNLOADER(false, false, new Offset(1, -1, 0), new Offset(1, 0, 0), new Offset(1, -1, 1)),
        FLUID_LOADER(true, true, new Offset(1, 1, 0), new Offset(1, 0, 0), new Offset(0, 2, 0)),
        FLUID_UNLOADER(false, true, new Offset(1, -1, 0), new Offset(1, 0, 0), new Offset(0, -2, 0)),
        WOOD_LOADING_DOCK(true, false, new Offset(0, 0, 0)),
        STONE_LOADING_DOCK(true, false, new Offset(0, 0, 0));

        private static final List<Offset> GANTRY = List.of(new Offset(0, 3, 0),
            new Offset(-2, 0, 0), new Offset(2, 0, 0), new Offset(-2, 1, 0), new Offset(2, 1, 0),
            new Offset(-2, 2, 0), new Offset(2, 2, 0), new Offset(-2, 3, 0), new Offset(2, 3, 0),
            new Offset(-1, 3, 0), new Offset(1, 3, 0));

        final boolean loading;
        final boolean fluid;
        private final List<Offset> frame;

        Kind(boolean loading, boolean fluid, Offset... frame) {
            this.loading = loading;
            this.fluid = fluid;
            this.frame = List.of(frame);
        }

        String id() { return name().toLowerCase(Locale.ROOT); }

        boolean dock() { return this == WOOD_LOADING_DOCK || this == STONE_LOADING_DOCK; }

        boolean side() { return this == SIDE_LOADER || this == SIDE_UNLOADER; }

        int bufferSlots() { return this == ROTARY_UNLOADER ? ROTARY_BUFFER_SLOTS : SLOTS; }

        boolean modernFrame() { return this == GONDOLA_LOADER || fluid; }

        private List<Offset> frame(boolean modern) {
            return modern && this == GONDOLA_LOADER ? GANTRY : modern && fluid ? frame.subList(0, 1) : frame;
        }

        int baseStart(boolean modern) { return modern && this == GONDOLA_LOADER ? GANTRY_BASE_PART : BASE_PART; }

        int frameParts(boolean modern) { return frame(modern).size(); }

        int trackCount() { return this == ROTARY_UNLOADER ? TRACK_OFFSETS.size() : CRADLE_TRACK; }

        private boolean rotates(int slot) { return this == ROTARY_UNLOADER && slot < CRADLE_TRACK; }

        private Offset offset(int part, boolean modern) {
            int base = baseStart(modern);
            return part >= base ? new Offset(0, -1, TRACK_OFFSETS.get(part - base)) : frame(modern).get(part);
        }

        private Offset controllerOffset(boolean modern, boolean transfer) {
            if (transfer && side()) return new Offset(0, 0, 0);
            if (transfer && fluid) return new Offset(1, 0, 0);
            return offset(0, modern);
        }

        boolean accepts(TrainVehicle car) {
            return switch (this) {
                case GONDOLA_LOADER -> car.kind == TrainVehicle.Kind.GONDOLA || car.kind == TrainVehicle.Kind.BALLAST_CAR;
                case ROTARY_UNLOADER -> car.kind == TrainVehicle.Kind.GONDOLA;
                case SIDE_LOADER, SIDE_UNLOADER, WOOD_LOADING_DOCK, STONE_LOADING_DOCK -> car.kind.flatcar() || car.kind == TrainVehicle.Kind.BOXCAR;
                case FLUID_LOADER, FLUID_UNLOADER -> car.tank != null;
            };
        }
    }

    final Kind kind;

    CargoStation(Kind kind, Properties properties) {
        super(properties);
        this.kind = kind;
        registerDefaultState(defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
            .setValue(PART, 0).setValue(MODERN, false).setValue(TRANSFER, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(BlockStateProperties.HORIZONTAL_FACING, PART, MODERN, TRANSFER);
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == 0 ? new Machine(pos, state) : null;
    }

    @Override
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide() ? null : createTickerHelper(type, Trainmod.CARGO_STATION_ENTITY.get(),
            (world, pos, block, machine) -> machine.tick((ServerLevel) world));
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        var machine = findController(level, state, pos);
        if (machine == null) return InteractionResult.PASS;
        if (!level.isClientSide()) {
            player.openMenu(new SimpleMenuProvider((id, inventory, viewer) -> new CargoStationMenu(id, inventory, machine), getName()));
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player,
                                          InteractionHand hand, BlockHitResult hit) {
        if (!kind.fluid || stack.isEmpty() || player.isSecondaryUseActive()) return InteractionResult.TRY_WITH_EMPTY_HAND;
        var container = ItemAccess.forPlayerInteraction(player, hand).getCapability(Capabilities.Fluid.ITEM);
        if (container == null) return InteractionResult.TRY_WITH_EMPTY_HAND;
        var machine = findController(level, state, pos);
        if (machine == null) return InteractionResult.TRY_WITH_EMPTY_HAND;
        if (!level.isClientSide()) {
            Machine.transfer(machine.loading() ? container : machine.fluidPort, machine.loading() ? machine.fluidPort : container,
                ignored -> true, 1000, null);
        }
        return InteractionResult.SUCCESS;
    }

    private BlockPos center(BlockState state, BlockPos pos) {
        return offset(state).from(pos, direction(state), -1);
    }

    private BlockPos controller(BlockState state, BlockPos pos) {
        return offset(state.setValue(PART, 0)).from(center(state, pos), direction(state), 1);
    }

    private Offset offset(BlockState state) {
        int part = state.getValue(PART);
        boolean modern = state.getValue(MODERN);
        return part == 0 ? kind.controllerOffset(modern, state.getValue(TRANSFER)) : kind.offset(part, modern);
    }

    private @Nullable Machine findController(Level level, BlockState state, BlockPos pos) {
        int part = state.getValue(PART);
        boolean modern = state.getValue(MODERN);
        int base = kind.baseStart(modern);
        if (kind.side() && state.getValue(TRANSFER) && part != 0) return null;
        if (part >= kind.frameParts(modern) && (part < base || part >= base + kind.trackCount())) return null;
        return level.getBlockEntity(controller(state, pos)) instanceof Machine machine && machine.kind == kind
            && machine.facing() == direction(state) ? machine : null;
    }

    private static Direction direction(BlockState state) { return state.getValue(BlockStateProperties.HORIZONTAL_FACING); }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, context.getHorizontalDirection())
            .setValue(MODERN, kind.dock() && StationFurniture.hasPlatformBelow(context.getLevel(), context.getClickedPos()))
            .setValue(TRANSFER, kind.side());
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        if (kind.dock() && side == Direction.DOWN) return state.setValue(MODERN, StationFurniture.isPlatformSlab(neighbor));
        return super.updateShape(state, level, ticks, pos, side, neighborPos, neighbor, random);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        if (kind.fluid) {
            if (state.getValue(PART) == 0) return FLUID_TANK;
            if (state.getValue(PART) == 2) return Shapes.empty();
        }
        if (!state.getValue(MODERN)) return Shapes.block();
        if (kind.dock()) return DOCK_SUPPORT;
        if (kind != Kind.GONDOLA_LOADER) return Shapes.block();
        boolean acrossX = direction(state).getAxis() == Direction.Axis.Z;
        var beam = acrossX ? Block.box(0, 8, 6.15, 16, 11.1, 9.85) : Block.box(6.15, 8, 0, 9.85, 11.1, 16);
        return switch (state.getValue(PART)) {
            case 0 -> Shapes.or(GANTRY_HOPPER, beam);
            case 1, 2 -> GANTRY_FOOT;
            case 3, 4, 5, 6 -> GANTRY_POST;
            case 7, 8 -> Shapes.or(GANTRY_POST, beam);
            case 9, 10 -> beam;
            default -> Shapes.block();
        };
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        if (state.getValue(PART) == 0) return;
        var machine = findController(level, state, pos);
        if (machine != null) machine.dismantle(level, pos);
    }

    @Override
    public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, ItemStack tool,
                                       boolean willHarvest, FluidState fluid) {
        var machine = findController(level, state, pos);
        if (!(level instanceof ServerLevel server) || !(player instanceof ServerPlayer miner) || machine == null) {
            return super.onDestroyedByPlayer(state, level, pos, player, tool, willHarvest, fluid);
        }
        return machine.breakPart(server, miner, pos, willHarvest);
    }

    static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.Item.BLOCK, Trainmod.CARGO_STATION_ENTITY.get(),
            (machine, side) -> machine.kind.fluid ? null : machine.itemPort);
        event.registerBlockEntity(Capabilities.Fluid.BLOCK, Trainmod.CARGO_STATION_ENTITY.get(),
            (machine, side) -> machine.kind.fluid && (side == null || !machine.transferFrame() || side == machine.fluidBack())
                ? machine.fluidPort : null);
        event.registerEntity(Capabilities.Fluid.ENTITY, Trainmod.VEHICLES.get(TrainVehicle.Kind.TANK_CAR).get(),
            (car, side) -> car.tank);
    }

    static final class Kit extends BlockItem {
        private final CargoStation station;

        Kit(CargoStation station, Properties properties) {
            super(station, properties);
            this.station = station;
        }

        @Override
        public InteractionResult useOn(UseOnContext context) {
            if (station.kind.dock() || station.kind.side()) {
                var pos = new BlockPlaceContext(context).getClickedPos();
                var contents = context.getItemInHand().get(Trainmod.CARGO_STATION_CONTENTS.get());
                var result = super.useOn(context);
                if (result.consumesAction() && contents != null && context.getLevel() instanceof ServerLevel level
                    && level.getBlockEntity(pos) instanceof Machine machine) machine.restoreContents(contents);
                return result;
            }
            if (context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
            if (!(context.getPlayer() instanceof ServerPlayer player)) return InteractionResult.FAIL;
            var level = player.level();
            var center = context.getClickedPos();
            if (!RailNetwork.isRail(level.getBlockState(center))) center = center.above();
            var facing = placementFacing(level, center, context.getHorizontalDirection(), player.position());
            if (!station.place(level, player, center, facing)) {
                player.sendOverlayMessage(Component.translatable("message.trainmod.cargo_station_space", station.kind.trackCount()));
                return InteractionResult.FAIL;
            }
            var root = station.offset(station.installState(facing)).from(center, facing, 1);
            var contents = context.getItemInHand().get(Trainmod.CARGO_STATION_CONTENTS.get());
            if (contents != null && level.getBlockEntity(root) instanceof Machine machine) machine.restoreContents(contents);
            context.getItemInHand().consume(1, player);
            return InteractionResult.SUCCESS;
        }
    }

    static final class Track extends TrackBlock {
        private static final BooleanProperty ROTATING = BooleanProperty.create("rotating");
        private static final BooleanProperty BALLAST_FREE = BooleanProperty.create("ballast_free");
        private static final BooleanProperty TILTED = BooleanProperty.create("tilted");
        private static final VoxelShape DECK = Block.box(0, 0, 0, 16, CRADLE_DECK_HEIGHT * 16, 16);

        Track(Properties properties) {
            super(TrackGeometry.Kind.STRAIGHT, properties);
            registerDefaultState(defaultBlockState().setValue(ROTATING, false).setValue(BALLAST_FREE, false).setValue(TILTED, false));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            super.createBlockStateDefinition(builder);
            builder.add(ROTATING, BALLAST_FREE, TILTED);
        }

        static boolean rotating(BlockState state) {
            return state.getBlock() instanceof Track && state.getValue(ROTATING);
        }

        static boolean ballastFree(BlockState state) {
            return state.getBlock() instanceof Track && (state.getValue(ROTATING) || state.getValue(BALLAST_FREE));
        }

        static boolean overRotaryPit(BlockGetter level, BlockPos railHeight) {
            if (rotating(level.getBlockState(railHeight))) return true;
            for (var side : Direction.Plane.HORIZONTAL) {
                var neighbor = level.getBlockState(railHeight.relative(side));
                if (!rotating(neighbor)) continue;
                var railAxis = neighbor.getValue(ROTATION) % 8 == 0 ? Direction.Axis.Z : Direction.Axis.X;
                if (side.getAxis() != railAxis) return true;
            }
            return false;
        }

        @Override
        protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
            return rotating(state) && !state.getValue(TILTED) ? DECK : Shapes.empty();
        }

        @Override
        public boolean onDestroyedByPlayer(BlockState state, Level level, BlockPos pos, Player player, ItemStack tool,
                                           boolean willHarvest, FluidState fluid) {
            if (level instanceof ServerLevel server && player instanceof ServerPlayer miner) {
                var machine = owner(server, pos, state);
                if (machine != null) return machine.breakPart(server, miner, pos, willHarvest);
            }
            return super.onDestroyedByPlayer(state, level, pos, player, tool, willHarvest, fluid);
        }

        @Override
        protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
            var machine = owner(level, pos, state);
            if (machine != null) machine.dismantle(level, pos);
        }

        private static @Nullable Machine owner(ServerLevel level, BlockPos pos, BlockState state) {
            var tangent = ((Track) state.getBlock()).shape(state).routes().getFirst().tangent(0);
            var along = Direction.getApproximateNearest(tangent.x, 0, tangent.z);
            for (var direction : List.of(along, along.getOpposite())) {
                for (var kind : Kind.values()) {
                    if (kind.dock()) continue;
                    for (int lane = 0; lane < kind.trackCount(); lane++) {
                        var center = pos.relative(direction, -TRACK_OFFSETS.get(lane));
                        for (boolean modern : kind.modernFrame() ? List.of(false, true) : List.of(false)) {
                            for (boolean transfer : modern && kind.fluid ? List.of(false, true) : List.of(false)) {
                                var controller = kind.controllerOffset(modern, transfer).from(center, direction, 1);
                                if (level.getBlockEntity(controller) instanceof Machine machine && machine.kind == kind
                                    && machine.modern() == modern && machine.transferFrame() == transfer
                                    && machine.facing() == direction && (machine.rails & 1 << lane) != 0) return machine;
                            }
                        }
                    }
                }
            }
            return null;
        }
    }

    private static Direction placementFacing(ServerLevel level, BlockPos center, Direction view, Vec3 player) {
        var track = straightTrack(level, center);
        if (track == null) return view;
        var tangent = track.path().tangent(0);
        if (Math.max(Math.abs(tangent.x), Math.abs(tangent.z)) < 0.999) return view;
        var facing = Direction.getApproximateNearest(tangent.x, 0, tangent.z);
        if (view.getAxis() == facing.getAxis()) return view;
        var shoulder = Vec3.atLowerCornerOf(facing.getClockWise().getUnitVec3i());
        return player.subtract(Vec3.atCenterOf(center)).dot(shoulder) < 0 ? facing.getOpposite() : facing;
    }

    private BlockState installState(Direction facing) {
        return defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, facing)
            .setValue(MODERN, kind.modernFrame()).setValue(TRANSFER, kind.fluid);
    }

    boolean place(ServerLevel level, ServerPlayer player, BlockPos center, Direction facing) {
        if (kind.side() || kind.dock()) return false;
        BlockState origin = installState(facing);
        boolean modern = origin.getValue(MODERN);
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        for (int part = 0; part < kind.frameParts(modern); part++) {
            var state = origin.setValue(PART, part);
            changes.put(offset(state).from(center, facing, 1), state);
        }
        var trackCells = new LinkedHashSet<BlockPos>();
        var replaced = new LinkedHashMap<BlockPos, RailNetwork.Rail>();
        int bases = 0;
        for (int lane = 0; lane < kind.trackCount(); lane++) {
            var cell = center.relative(facing, TRACK_OFFSETS.get(lane));
            if (!level.isLoaded(cell) || !level.isLoaded(cell.below())) return false;
            var old = level.getBlockState(cell);
            if (RailNetwork.isRail(old)) {
                var rail = straightTrack(level, cell);
                if (old.getBlock() instanceof Track || rail == null || !aligned(rail, facing) || !rail.broken().isEmpty()) return false;
                replaced.put(rail.root(), rail);
            }
            trackCells.add(cell);
            changes.put(cell, installedRail(kind, facing, lane));
            var floor = level.getBlockState(cell.below());
            if (kind.rotates(lane)) {
                if (floor.is(Trainmod.BALLAST.get()) || TrackWork.ballastSoil(floor)) {
                    changes.put(cell.below(), Blocks.AIR.defaultBlockState());
                }
                for (var side : List.of(facing.getClockWise(), facing.getCounterClockWise())) {
                    var shoulder = cell.below().relative(side);
                    if (level.isLoaded(shoulder) && level.getBlockState(shoulder).is(Trainmod.BALLAST.get())) {
                        changes.putIfAbsent(shoulder, Blocks.AIR.defaultBlockState());
                    }
                }
            } else if (!TrackBlock.supported(level, cell)) {
                bases |= 1 << lane;
                changes.put(cell.below(), origin.setValue(PART, kind.baseStart(modern) + lane));
            }
        }
        var removedGround = new LinkedHashMap<BlockPos, BlockState>();
        if (!fits(level, player, center, trackCells, changes, removedGround)) return false;
        var retained = new LinkedHashMap<BlockPos, BlockState>();
        for (var rail : replaced.values()) {
            for (var cell : rail.cells()) {
                if (trackCells.contains(cell)) continue;
                var old = level.getBlockState(cell);
                if (!(old.getBlock() instanceof TrackBlock track) || !track.kind.flexibleStraight()) return false;
                retained.put(cell, Trainmod.TRACK.get(TrackGeometry.Kind.STRAIGHT).get()
                    .segment(old.getValue(TrackBlock.ROTATION), true, 0).setValue(TrackBlock.CONDITION, old.getValue(TrackBlock.CONDITION)));
            }
        }
        var upgrade = new TrackUpgrade(replaced, retained);
        if (!upgrade.prepare(level, player, changes)) return false;
        var drops = player.preventsBlockDrops() ? List.<ItemStack>of() : displacedDrops(level, player, trackCells, replaced, removedGround);
        if (!TrackWork.apply(level, player, changes, level.getBlockState(center.below()))) return false;
        if (!replaced.isEmpty()) upgrade.rebind(level);
        if (level.getBlockEntity(offset(origin).from(center, facing, 1)) instanceof Machine machine) {
            machine.rails = (1 << kind.trackCount()) - 1;
            machine.bases = bases;
            machine.setChanged();
        }
        for (var drop : drops) popResource(level, center, drop);
        return true;
    }

    private static boolean fits(ServerLevel level, ServerPlayer player, BlockPos center, Set<BlockPos> trackCells,
                                Map<BlockPos, BlockState> changes, Map<BlockPos, BlockState> removedGround) {
        var placement = CollisionContext.placementContext(player);
        for (var entry : changes.entrySet()) {
            var pos = entry.getKey();
            if (!level.isInWorldBounds(pos) || !level.isLoaded(pos) || !level.mayInteract(player, pos)
                || player.blockActionRestricted(level, pos, player.gameMode())
                || !level.isUnobstructed(entry.getValue(), pos, placement)) return false;
            var old = level.getBlockState(pos);
            if (trackCells.contains(pos) && RailNetwork.isRail(old)) continue;
            if (old.isAir()) continue;
            // Clear ordinary ground below the rail, including the receiving pit of an unloader.
            boolean ground = pos.getY() < center.getY() && (TrackWork.ballastSoil(old) || old.is(Trainmod.BALLAST.get()))
                && (trackCells.contains(pos.above()) || !RailNetwork.isRail(level.getBlockState(pos.above())));
            if ((!old.canBeReplaced() && !ground) || old.hasBlockEntity() || RailNetwork.isRail(old)
                || !TrackWork.mayBreak(level, player, pos, old)) return false;
            removedGround.put(pos, old);
        }
        return true;
    }

    private static List<ItemStack> displacedDrops(ServerLevel level, ServerPlayer player, Set<BlockPos> trackCells,
                                                   Map<BlockPos, RailNetwork.Rail> replaced, Map<BlockPos, BlockState> removedGround) {
        var drops = new ArrayList<ItemStack>();
        for (var rail : replaced.values()) {
            if (trackCells.containsAll(rail.cells())) {
                drops.addAll(Block.getDrops(level.getBlockState(rail.root()), level, rail.root(), null, player, ItemStack.EMPTY));
            } else {
                int removed = (int) rail.cells().stream().filter(trackCells::contains).count();
                drops.add(new ItemStack(Trainmod.TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT).get(), removed));
            }
        }
        var tool = new ItemStack(Items.IRON_PICKAXE);
        removedGround.forEach((pos, state) -> drops.addAll(Block.getDrops(state, level, pos, null, player, tool)));
        return drops;
    }

    private static RailNetwork.@Nullable Rail straightTrack(Level level, BlockPos pos) {
        var rails = RailNetwork.physicalRailsAt(level, pos);
        return !TrackBlock.broken(level.getBlockState(pos)) && rails.size() == 1 && rails.getFirst().levelStraight()
            ? rails.getFirst() : null;
    }

    private static boolean straight(Level level, BlockPos pos, Direction facing) {
        var rail = straightTrack(level, pos);
        return rail != null && aligned(rail, facing);
    }

    private static boolean aligned(RailNetwork.Rail rail, Direction facing) {
        return Math.abs(rail.path().tangent(0).dot(Vec3.atLowerCornerOf(facing.getUnitVec3i()))) > 0.999;
    }

    private static BlockState installedRail(Kind kind, Direction facing, int slot) {
        return Trainmod.CARGO_STATION_RAIL.get().segment(facing.getAxis() == Direction.Axis.X ? 4 : 0, true, 0)
            .setValue(Track.ROTATING, kind.rotates(slot)).setValue(Track.BALLAST_FREE, kind.rotates(slot));
    }

    static final class Machine extends BlockEntity {
        final Kind kind;
        final SimpleContainer filters;
        final SimpleContainer buffer;
        final FluidStacksResourceHandler fluid = new FluidStacksResourceHandler(1, BUFFER_CAPACITY) {
            @Override
            protected void onContentsChanged(int index, FluidStack previous) { setChanged(); }
        };
        private final ResourceHandler<ItemResource> items;
        private final ResourceHandler<ItemResource> itemPort;
        private final ResourceHandler<FluidResource> fluidPort;
        private List<Fluid> filterFluids = List.of();
        boolean whitelist;
        private boolean loading;
        private boolean requiresPower;
        private int rails;
        private int bases;
        private @Nullable UUID dumping;
        private RotarySignal rotarySignal = RotarySignal.RED;
        private int cycle;
        private boolean dismantling;

        Machine(BlockPos pos, BlockState state) {
            super(Trainmod.CARGO_STATION_ENTITY.get(), pos, state);
            kind = ((CargoStation) state.getBlock()).kind;
            loading = kind.loading;
            buffer = new SimpleContainer(crate() ? 1 : kind.bufferSlots()) {
                @Override
                public void setChanged() { Machine.this.setChanged(); }
            };
            filters = new SimpleContainer(SLOTS) {
                @Override
                public void setChanged() {
                    refreshFluidFilters();
                    Machine.this.setChanged();
                }
            };
            items = VanillaContainerWrapper.of(buffer);
            itemPort = crate() ? items : new Port<>(items, this::loading, this::permits);
            fluidPort = new Port<>(fluid, this::loading, this::permits);
        }

        boolean loading() { return loading; }

        boolean requiresPower() { return requiresPower; }

        void togglePowerMode() {
            requiresPower = !requiresPower;
            setChanged();
        }

        RotarySignal rotarySignal() { return rotarySignal; }

        private void signal(ServerLevel level, RotarySignal next) {
            if (kind != Kind.ROTARY_UNLOADER || rotarySignal == next) return;
            rotarySignal = next;
            var state = getBlockState();
            level.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }

        @Override
        public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
            var tag = super.getUpdateTag(registries);
            if (kind == Kind.ROTARY_UNLOADER) tag.putInt("RotarySignal", rotarySignal.ordinal());
            if (kind.fluid) tag.putBoolean("FluidLoading", loading);
            return tag;
        }

        @Override
        public @Nullable ClientboundBlockEntityDataPacket getUpdatePacket() {
            return kind == Kind.ROTARY_UNLOADER || kind.fluid ? ClientboundBlockEntityDataPacket.create(this) : null;
        }

        @Override
        public void handleUpdateTag(ValueInput input) {
            if (kind == Kind.ROTARY_UNLOADER) {
                var values = RotarySignal.values();
                rotarySignal = values[Math.clamp(input.getIntOr("RotarySignal", 0), 0, values.length - 1)];
            } else if (kind.fluid) {
                loading = input.getBooleanOr("FluidLoading", kind.loading);
            } else {
                loadWithComponents(input);
            }
        }

        @Override
        public void onDataPacket(Connection connection, ValueInput input) { handleUpdateTag(input); }

        void toggleDirection() {
            if (!kind.dock() && !kind.fluid && !crate()) return;
            loading = !loading;
            setChanged();
            syncFluidMode();
        }

        private void syncFluidMode() {
            if (!kind.fluid || !(level instanceof ServerLevel server)) return;
            var state = getBlockState();
            server.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }

        boolean modern() { return getBlockState().getValue(MODERN); }

        boolean transferFrame() { return getBlockState().getValue(TRANSFER); }

        boolean crate() { return kind.side() && transferFrame(); }

        Direction fluidBack() { return facing().getClockWise(); }

        private void refreshFluidFilters() {
            if (!kind.fluid) return;
            var fluids = new ArrayList<Fluid>();
            for (var stack : filters.getItems()) {
                if (stack.isEmpty()) continue;
                var access = ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Fluid.ITEM);
                if (access == null) continue;
                for (int slot = 0; slot < access.size(); slot++) {
                    if (!access.getResource(slot).isEmpty()) fluids.add(access.getResource(slot).getFluid());
                }
            }
            filterFluids = List.copyOf(fluids);
        }

        boolean permits(ItemResource resource) {
            return whitelist == filters.getItems().stream().anyMatch(stack -> !stack.isEmpty() && stack.is(resource.getItem()));
        }

        boolean permits(FluidResource resource) { return whitelist == filterFluids.contains(resource.getFluid()); }

        void setFilter(int slot, ItemStack sample) {
            if (sample.isEmpty()) filters.setItem(slot, ItemStack.EMPTY);
            else if (!kind.fluid) filters.setItem(slot, new ItemStack(sample.getItem()));
            else {
                var copy = sample.copyWithCount(1);
                var access = ItemAccess.forStack(copy).getCapability(Capabilities.Fluid.ITEM);
                if (access == null) return;
                for (int tank = 0; tank < access.size(); tank++) {
                    if (access.getResource(tank).isEmpty()) continue;
                    filters.setItem(slot, copy);
                    break;
                }
            }
        }

        private Contents contents() {
            return new Contents(whitelist, filters.getItems().stream().map(ItemResource::of).toList(),
                fluid.getResource(0), fluid.getAmountAsInt(0), loading, requiresPower);
        }

        private void restoreContents(Contents contents) {
            whitelist = contents.whitelist();
            if (kind.dock() || kind.fluid || crate()) loading = contents.loading();
            if (crate()) requiresPower = contents.requiresPower();
            for (int slot = 0; slot < Math.min(SLOTS, contents.filters().size()); slot++) {
                var filter = contents.filters().get(slot);
                filters.getItems().set(slot, filter.isEmpty() ? ItemStack.EMPTY : filter.toStack(1));
            }
            filters.setChanged();
            if (kind.fluid) fluid.set(0, contents.fluid(), contents.amount());
            syncFluidMode();
        }

        boolean holds(UUID car) { return car.equals(dumping); }

        BlockPos center() { return ((CargoStation) getBlockState().getBlock()).center(getBlockState(), worldPosition); }

        Direction facing() { return direction(getBlockState()); }

        boolean accessible(Player player) {
            return !isRemoved() && player.level() == level && player.distanceToSqr(Vec3.atCenterOf(worldPosition)) <= 64;
        }

        private void tick(ServerLevel level) {
            boolean transferTick = level.getGameTime() % 4 == 0;
            if (crate()) {
                if (transferTick && (!requiresPower || level.hasNeighborSignal(worldPosition))) {
                    exchangeWithNeighbors(level);
                    var car = SideCargoTransfer.nearbyCar(level, worldPosition, kind::accepts);
                    if (car != null) transferItems(car);
                }
                return;
            }
            if (kind.dock()) {
                if (!transferTick) return;
                exchangeWithNeighbors(level);
                var track = dockTrack(level);
                if (track != null) transferAtTrack(level, track, facing());
                return;
            }
            var center = center();
            var facing = facing();
            var station = (CargoStation) getBlockState().getBlock();
            boolean ready = true;
            for (int part = 0; part < kind.frameParts(modern()); part++) {
                var state = getBlockState().setValue(PART, part);
                var pos = station.offset(state).from(center, facing, 1);
                if (!level.isLoaded(pos)) {
                    signal(level, RotarySignal.RED);
                    return;
                }
                if (level.getBlockState(pos) != state) ready = false;
            }
            for (int slot = 0; slot < kind.trackCount(); slot++) {
                boolean installed = (rails & 1 << slot) != 0;
                if (slot >= CRADLE_TRACK && !installed) continue;
                var cell = center.relative(facing, TRACK_OFFSETS.get(slot));
                if (!level.isLoaded(cell)) {
                    signal(level, RotarySignal.RED);
                    return;
                }
                var state = level.getBlockState(cell);
                if (installed && kind == Kind.ROTARY_UNLOADER) updateRotaryRail(level, cell, state, slot);
                if (!straight(level, cell, facing)) ready = false;
            }
            if (transferTick && ready) exchangeWithNeighbors(level);
            if (dumping != null) {
                if (level.getEntity(dumping) instanceof TrainVehicle car && car.rotaryAt(worldPosition)) {
                    if (!ready) {
                        signal(level, RotarySignal.RED);
                        finish(level, car);
                        return;
                    }
                    if (cycle == 0 || rotarySignal == RotarySignal.RED) signal(level, RotarySignal.GREEN);
                    rotate(level, car);
                } else if (level.isPositionEntityTicking(center)) {
                    signal(level, RotarySignal.RED);
                    resetCradle(level);
                }
                return;
            }
            if (!ready) {
                signal(level, RotarySignal.RED);
                return;
            }
            Vec3 point = TrackGeometry.origin(center);
            if (kind == Kind.GONDOLA_LOADER) {
                loadUnderHopper(level, point, facing);
                return;
            }
            if (transferTick || kind == Kind.ROTARY_UNLOADER) transferAtTrack(level, center, facing);
        }

        private @Nullable BlockPos dockTrack(ServerLevel level) {
            var front = facing();
            var directions = List.of(front, front.getOpposite(), front.getClockWise(), front.getCounterClockWise());
            for (int reach = 1; reach <= 2; reach++) {
                for (int height = 0; height <= 1; height++) {
                    for (var direction : directions) {
                        var cell = worldPosition.relative(direction, reach).below(height);
                        if (level.isLoaded(cell) && straight(level, cell, direction.getClockWise())) return cell;
                    }
                }
            }
            return null;
        }

        RailNetwork.@Nullable Position freightSpot(ServerLevel level) {
            if (crate()) return SideCargoTransfer.freightSpot(level, worldPosition);
            var track = kind.dock() ? dockTrack(level) : center();
            if (track == null || !level.isLoaded(track)) return null;
            var rail = RailNetwork.railAt(level, track);
            if (rail == null || !rail.levelStraight()) return null;
            return new RailNetwork.Position(rail, rail.project(TrackGeometry.origin(track)), 1);
        }

        boolean canSpot(ServerLevel level, RailNetwork.Position spot, TrainVehicle car) {
            return kind.accepts(car) && (!crate() || SideCargoTransfer.besideTrack(level, worldPosition, spot, car.stockLength()));
        }

        String placementStatus(ServerLevel level, RailNetwork.@Nullable Position spot) {
            if (spot == null) return "menu.trainmod.cargo_status_no_track";
            if (crate()) {
                if (!SideCargoTransfer.besideTrack(level, worldPosition, spot,
                    Math.min(TrainVehicle.Kind.FLATCAR.length, TrainVehicle.Kind.BOXCAR.length)))
                    return "menu.trainmod.cargo_status_platform";
                if (requiresPower && !level.hasNeighborSignal(worldPosition)) return "menu.trainmod.cargo_status_redstone";
                if (!SideCargoTransfer.besideTrack(level, worldPosition, spot, TrainVehicle.Kind.LONG_FLATCAR.length))
                    return "menu.trainmod.cargo_status_short";
            } else if (!kind.dock() && !completeStation(level)) {
                return "menu.trainmod.cargo_status_incomplete";
            }
            return loading ? "menu.trainmod.cargo_status_load" : "menu.trainmod.cargo_status_unload";
        }

        boolean canTransferAt(ServerLevel level) {
            return crate() || kind.dock() || completeStation(level);
        }

        private boolean completeStation(ServerLevel level) {
            var center = center();
            var facing = facing();
            var station = (CargoStation) getBlockState().getBlock();
            for (int part = 0; part < kind.frameParts(modern()); part++) {
                var state = getBlockState().setValue(PART, part);
                var pos = station.offset(state).from(center, facing, 1);
                if (!level.isLoaded(pos) || level.getBlockState(pos) != state) return false;
            }
            for (int slot = 0; slot < kind.trackCount(); slot++) {
                if (slot >= CRADLE_TRACK && (rails & 1 << slot) == 0) continue;
                var cell = center.relative(facing, TRACK_OFFSETS.get(slot));
                if (!level.isLoaded(cell) || !straight(level, cell, facing)) return false;
            }
            return true;
        }

        boolean freightDone(TrainVehicle car, FreightSchedule.Wait wait) {
            if (wait == FreightSchedule.Wait.TIMED) return false;
            if (kind.fluid) {
                var contents = car.tank.getResource(0);
                return wait == FreightSchedule.Wait.EMPTY ? contents.isEmpty() || !permits(contents)
                    : permits(contents) && car.tank.getAmountAsInt(0) >= CAR_TANK_CAPACITY;
            }
            if (wait == FreightSchedule.Wait.EMPTY)
                return car.cargo.getItems().stream().noneMatch(stack -> !stack.isEmpty() && permits(ItemResource.of(stack)));
            return car.cargo.getItems().stream().allMatch(stack -> !stack.isEmpty()
                && stack.getCount() >= Math.min(stack.getMaxStackSize(), car.cargo.getMaxStackSize(stack)));
        }

        private void transferAtTrack(ServerLevel level, BlockPos center, Direction facing) {
            var point = TrackGeometry.origin(center);
            boolean rotary = kind == Kind.ROTARY_UNLOADER;
            for (TrainVehicle car : level.getEntitiesOfClass(TrainVehicle.class, AABB.ofSize(point, 1, 2, 1))) {
                if (!kind.accepts(car) || !rotary && !car.stationaryForTransfer(level)
                    || car.position().distanceToSqr(point) > ALIGNMENT_TOLERANCE * ALIGNMENT_TOLERANCE) continue;
                var cursor = car.cursor();
                if (cursor == null || !center.equals(cursor.trackCell())) continue;
                if (rotary) {
                    checkRotary(level, center, facing, car);
                } else if (kind.fluid) {
                    transfer(loading ? fluid : car.tank, loading ? car.tank : fluid, this::permits, 1000, null);
                } else {
                    transferItems(car);
                }
                return;
            }
            signal(level, RotarySignal.RED);
        }

        private void checkRotary(ServerLevel level, BlockPos center, Direction facing, TrainVehicle car) {
            DumpLoad load;
            try (var trial = Transaction.openRoot()) {
                load = stageLoad(car, trial);
            }
            signal(level, load == DumpLoad.FULL ? RotarySignal.ORANGE : RotarySignal.GREEN);
            if (load != DumpLoad.FITS || !car.stationaryForTransfer(level) || deckOccupied(level, center, facing)
                || !car.beginRotary(level, worldPosition)) return;
            dumping = car.getUUID();
            refreshCradleRails(level);
            setChanged();
        }

        private static boolean deckOccupied(ServerLevel level, BlockPos center, Direction facing) {
            boolean alongX = facing.getAxis() == Direction.Axis.X;
            var deck = Vec3.atBottomCenterOf(center).add(0, CRADLE_DECK_HEIGHT + 0.5, 0);
            var bounds = AABB.ofSize(deck, alongX ? CRADLE_TRACK : 1, 1, alongX ? 1 : CRADLE_TRACK);
            return !level.getEntitiesOfClass(Player.class, bounds, player -> !player.isSpectator()).isEmpty();
        }

        private void updateRotaryRail(ServerLevel level, BlockPos cell, BlockState state, int slot) {
            if (!state.is(Trainmod.CARGO_STATION_RAIL.get())) return;
            boolean rotates = kind.rotates(slot);
            var rail = state.setValue(Track.ROTATING, rotates).setValue(Track.BALLAST_FREE, rotates)
                .setValue(Track.TILTED, rotates && dumping != null);
            if (rail != state) level.setBlockAndUpdate(cell, rail);
        }

        private void refreshCradleRails(ServerLevel level) {
            var center = center();
            var facing = facing();
            for (int slot = 0; slot < CRADLE_TRACK; slot++) {
                if ((rails & 1 << slot) == 0) continue;
                var cell = center.relative(facing, TRACK_OFFSETS.get(slot));
                if (level.isLoaded(cell)) updateRotaryRail(level, cell, level.getBlockState(cell), slot);
            }
        }

        private void loadUnderHopper(ServerLevel level, Vec3 point, Direction facing) {
            Vec3 along = Vec3.atLowerCornerOf(facing.getUnitVec3i());
            Vec3 across = Vec3.atLowerCornerOf(facing.getClockWise().getUnitVec3i());
            boolean alongX = facing.getAxis() == Direction.Axis.X;
            var bounds = AABB.ofSize(point, alongX ? 2.5 : 0.5, 1, alongX ? 0.5 : 2.5);
            for (TrainVehicle car : level.getEntitiesOfClass(TrainVehicle.class, bounds, kind::accepts)) {
                var cursor = car.cursor();
                if (cursor == null || !cursor.rail().levelStraight() || !aligned(cursor.rail(), facing)) continue;
                var offset = car.position().subtract(point);
                double bedHalfLength = VehicleModels.GONDOLA_FLOOR_HALF_LENGTH * car.kind.length / 40.0;
                if (Math.abs(offset.dot(along)) > bedHalfLength || Math.abs(offset.dot(across)) > 0.25
                    || Math.abs(offset.y) > 0.25) continue;
                var freight = VanillaContainerWrapper.of(car.cargo);
                transfer(items, freight, resource -> permits(resource)
                    && (car.kind != TrainVehicle.Kind.BALLAST_CAR || TrainVehicle.ballastSupply(resource.getItem())), 16, null);
                return;
            }
        }

        static float dumpAngle(int age) {
            float progress = 1 - Math.abs(Math.clamp(age, 0, DUMP_TICKS) - DUMP_MIDPOINT) / (float) DUMP_MIDPOINT;
            return 165 * progress * progress * (3 - 2 * progress);
        }

        private void rotate(ServerLevel level, TrainVehicle car) {
            cycle++;
            float sign = car.facing().dot(Vec3.atLowerCornerOf(facing().getUnitVec3i())) < 0 ? -1 : 1;
            car.setDumpAngle(sign * dumpAngle(cycle));
            if (cycle == DUMP_MIDPOINT) {
                try (var dump = Transaction.openRoot()) {
                    var load = stageLoad(car, dump);
                    if (load == DumpLoad.FITS) dump.commit();
                    else if (load == DumpLoad.FULL) signal(level, RotarySignal.ORANGE);
                }
            }
            if (cycle >= DUMP_TICKS) finish(level, car);
            setChanged();
        }

        private void finish(ServerLevel level, TrainVehicle car) {
            car.endRotary(level);
            resetCradle(level);
        }

        private void resetCradle(ServerLevel level) {
            dumping = null;
            cycle = 0;
            refreshCradleRails(level);
            setChanged();
        }

        private void transferItems(TrainVehicle car) {
            var freight = VanillaContainerWrapper.of(car.cargo);
            transfer(loading ? items : freight, loading ? freight : items, this::permits, 64, null);
        }

        private enum DumpLoad { EMPTY, FITS, FULL }

        private DumpLoad stageLoad(TrainVehicle car, TransactionContext transaction) {
            var freight = VanillaContainerWrapper.of(car.cargo);
            var result = DumpLoad.EMPTY;
            for (int slot = 0; slot < freight.size(); slot++) {
                var resource = freight.getResource(slot);
                if (resource.isEmpty() || !permits(resource)) continue;
                int amount = freight.getAmountAsInt(slot);
                if (ResourceHandlerUtil.insertStacking(items, resource, amount, transaction) != amount
                    || freight.extract(slot, resource, amount, transaction) != amount) return DumpLoad.FULL;
                result = DumpLoad.FITS;
            }
            return result;
        }

        private void exchangeWithNeighbors(ServerLevel level) {
            for (Direction side : Direction.values()) {
                if (kind.dock() && side != (loading ? Direction.UP : Direction.DOWN)) continue;
                if (kind.fluid && transferFrame() && side != fluidBack()) continue;
                var pos = worldPosition.relative(side);
                if (kind.dock() && side == Direction.DOWN && StationFurniture.isPlatformSlab(level.getBlockState(pos))) pos = pos.below();
                if (!level.isLoaded(pos) || level.getBlockState(pos).getBlock() instanceof CargoStation) continue;
                if (kind.fluid) {
                    var target = level.getCapability(Capabilities.Fluid.BLOCK, pos, side.getOpposite());
                    transfer(loading ? target : fluid, loading ? fluid : target,
                        loading ? this::permits : ignored -> true, 1000, null);
                } else {
                    var target = level.getCapability(Capabilities.Item.BLOCK, pos, side.getOpposite());
                    transfer(loading ? target : items, loading ? items : target,
                        loading ? this::permits : ignored -> true, 64, null);
                }
            }
        }

        private static <T extends Resource> int transfer(@Nullable ResourceHandler<T> from, @Nullable ResourceHandler<T> to,
                                                          Predicate<T> allowed, int rate, @Nullable TransactionContext context) {
            var result = ResourceHandlerUtil.moveFirstStacking(from, to, allowed, rate, context);
            return result == null ? 0 : result.amount();
        }

        private Map<BlockPos, BlockState> installedBlocks(ServerLevel level, BlockPos excluded) {
            if (crate()) return Map.of();
            var center = center();
            var facing = facing();
            var station = (CargoStation) getBlockState().getBlock();
            Map<BlockPos, BlockState> changes = new LinkedHashMap<>();
            for (int part = 0; part < kind.frameParts(modern()); part++) {
                var state = getBlockState().setValue(PART, part);
                var pos = station.offset(state).from(center, facing, 1);
                if (level.getBlockState(pos) == state) changes.put(pos, state);
            }
            for (int slot = 0; slot < kind.trackCount(); slot++) {
                var pos = center.relative(facing, TRACK_OFFSETS.get(slot));
                var rail = level.getBlockState(pos);
                if ((rails & 1 << slot) != 0 && rail.is(Trainmod.CARGO_STATION_RAIL.get())) changes.put(pos, rail);
                var base = getBlockState().setValue(PART, kind.baseStart(modern()) + slot);
                if ((bases & 1 << slot) != 0 && level.getBlockState(pos.below()) == base) changes.put(pos.below(), base);
            }
            changes.remove(excluded);
            return changes;
        }

        private boolean mayDismantle(ServerLevel level, ServerPlayer miner, BlockPos excluded) {
            for (var part : installedBlocks(level, excluded).entrySet()) {
                if (!TrackWork.mayBreak(level, miner, part.getKey(), part.getValue())) return false;
            }
            return true;
        }

        private boolean breakPart(ServerLevel level, ServerPlayer player, BlockPos pos, boolean willHarvest) {
            if (!mayDismantle(level, player, pos)) return false;
            var kit = new ItemStack(getBlockState().getBlock());
            var contents = contents();
            if (loading != kind.loading || requiresPower || contents.amount() > 0 || contents.whitelist()
                || contents.filters().stream().anyMatch(filter -> !filter.isEmpty())) {
                kit.set(Trainmod.CARGO_STATION_CONTENTS.get(), contents);
            }
            if (!level.removeBlock(pos, false)) return false;
            if (willHarvest && !player.preventsBlockDrops()) popResource(level, pos, kit);
            return true;
        }

        private void dismantle(ServerLevel level, BlockPos excluded) {
            if (dismantling) return;
            dismantling = true;
            if (dumping != null && level.getEntity(dumping) instanceof TrainVehicle car && car.rotaryAt(worldPosition)) finish(level, car);
            Containers.dropContents(level, worldPosition, buffer);
            TrackWork.removeTrack(level, installedBlocks(level, excluded));
        }

        @Override
        public void preRemoveSideEffects(BlockPos pos, BlockState state) {
            if (level instanceof ServerLevel server) dismantle(server, pos);
        }

        @Override
        protected void loadAdditional(ValueInput input) {
            super.loadAdditional(input);
            whitelist = input.getBooleanOr("Whitelist", false);
            if (kind.dock()) loading = input.getBooleanOr("DockLoading", true);
            if (kind.fluid) loading = input.getBooleanOr("FluidLoading", kind.loading);
            if (crate()) {
                loading = input.getBooleanOr("SideLoading", kind.loading);
                requiresPower = input.getBooleanOr("RequiresPower", false);
            }
            int trackMask = (1 << kind.trackCount()) - 1;
            rails = input.getIntOr("InstalledRails", 0) & trackMask;
            bases = input.getIntOr("InstalledBases", 0) & trackMask;
            dumping = input.read("Dumping", UUIDUtil.CODEC).orElse(null);
            cycle = Math.clamp(input.getIntOr("Cycle", 0), 0, DUMP_TICKS);
            input.child("Fluid").ifPresent(fluid::deserialize);
            loadItems(input, "Buffer", buffer);
            loadItems(input, "Filters", filters);
        }

        private static void loadItems(ValueInput input, String key, SimpleContainer container) {
            int size = container.getContainerSize();
            for (int slot = 0; slot < size; slot++) container.getItems().set(slot, ItemStack.EMPTY);
            int slot = 0;
            for (var stack : input.listOrEmpty(key, ItemStack.OPTIONAL_CODEC)) {
                if (slot == size) break;
                container.getItems().set(slot++, stack);
            }
            container.setChanged();
        }

        @Override
        protected void saveAdditional(ValueOutput output) {
            super.saveAdditional(output);
            output.putBoolean("Whitelist", whitelist);
            if (kind.dock()) output.putBoolean("DockLoading", loading);
            if (kind.fluid) output.putBoolean("FluidLoading", loading);
            if (crate()) {
                output.putBoolean("SideLoading", loading);
                output.putBoolean("RequiresPower", requiresPower);
            }
            output.putInt("InstalledRails", rails);
            output.putInt("InstalledBases", bases);
            if (dumping != null) output.store("Dumping", UUIDUtil.CODEC, dumping);
            output.putInt("Cycle", cycle);
            output.store("Buffer", ItemStack.OPTIONAL_CODEC.listOf(), List.copyOf(buffer.getItems()));
            output.store("Filters", ItemStack.OPTIONAL_CODEC.listOf(), List.copyOf(filters.getItems()));
            if (kind.fluid) fluid.serialize(output.child("Fluid"));
        }
    }

    private record Port<T extends Resource>(ResourceHandler<T> buffer, BooleanSupplier input, Predicate<T> permits) implements ResourceHandler<T> {
        @Override
        public int size() { return buffer.size(); }

        @Override
        public T getResource(int slot) { return buffer.getResource(slot); }

        @Override
        public long getAmountAsLong(int slot) { return buffer.getAmountAsLong(slot); }

        @Override
        public long getCapacityAsLong(int slot, T resource) { return buffer.getCapacityAsLong(slot, resource); }

        @Override
        public boolean isValid(int slot, T resource) { return input.getAsBoolean() && permits.test(resource) && buffer.isValid(slot, resource); }

        @Override
        public int insert(int slot, T resource, int amount, TransactionContext context) {
            return input.getAsBoolean() && permits.test(resource) ? buffer.insert(slot, resource, amount, context) : 0;
        }

        @Override
        public int extract(int slot, T resource, int amount, TransactionContext context) {
            return input.getAsBoolean() ? 0 : buffer.extract(slot, resource, amount, context);
        }
    }
}
