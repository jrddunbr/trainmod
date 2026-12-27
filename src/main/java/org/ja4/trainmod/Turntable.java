package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.block.BreakBlockEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.jspecify.annotations.Nullable;

@EventBusSubscriber(modid = Trainmod.ID)
final class Turntable extends BaseEntityBlock {
    static final int TICKS_PER_TURN = 24;
    static final int DIAMETER = 7;
    static final int RIM_GRID = 8;
    private static final int HALF = DIAMETER / 2;
    private static final int CENTER = HALF * (DIAMETER + 1);
    private static final int CLEARANCE = 3;
    private static final double MAX_STOCK_RADIUS = 3.45;
    static final double BRIDGE_RADIUS = 3.27;
    static final double DECK_HALF_WIDTH = 0.58;
    static final int PORTS = 8;
    static final int HALF_TURN = PORTS / 2;
    static final double BUTTON_X = 0.70;
    static final double BUTTON_Y = 0.91;
    static final double BUTTON_HALF_X = 0.055;
    static final double BUTTON_HALF_Y = 0.075;
    static final double BUTTON_HALF_Z = 0.145;
    static final List<Button> BUTTONS = List.of(new Button(-1, -1), new Button(-1, HALF_TURN), new Button(-1, 1),
        new Button(1, -1), new Button(1, HALF_TURN), new Button(1, 1));

    record Button(int side, int steps) {
        double along() { return steps == HALF_TURN ? 0 : -side * steps * 0.36; }

        AABB bounds(int bearing) {
            Vec3 axis = heading(bearing);
            Vec3 across = SwitchLayout.lateral(axis);
            Vec3 center = axis.scale(along()).add(across.scale(side * BUTTON_X)).add(0.5, BUTTON_Y, 0.5);
            double halfX = Math.abs(across.x) * BUTTON_HALF_X + Math.abs(axis.x) * BUTTON_HALF_Z;
            double halfZ = Math.abs(across.z) * BUTTON_HALF_X + Math.abs(axis.z) * BUTTON_HALF_Z;
            return AABB.ofSize(center, 2 * halfX, 2 * BUTTON_HALF_Y, 2 * halfZ);
        }
    }
    static final IntegerProperty PART = IntegerProperty.create("part", 0, DIAMETER * DIAMETER - 1);
    private static final VoxelShape FLOOR = Block.box(0, 0, 0, 16, 3, 16);
    private static final VoxelShape[] DECK_SHAPES = new VoxelShape[PORTS * 2 * DIAMETER * DIAMETER];
    private static final List<BlockPos> FOOTPRINT = footprint();
    private static final VoxelShape[] PIT = new VoxelShape[DIAMETER * DIAMETER];

    Turntable(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(PART, CENTER));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) { builder.add(PART); }

    @Override
    protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }

    @Override
    public @Nullable BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return state.getValue(PART) == CENTER ? new Machine(pos, state) : null;
    }

    @Override
    public <T extends BlockEntity> @Nullable BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        if (state.getValue(PART) != CENTER || level.isClientSide()) return null;
        return createTickerHelper(type, Trainmod.TURNTABLE_ENTITY.get(), (world, pos, block, table) -> table.tick((ServerLevel) world));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        var machine = world.getBlockEntity(controller(pos, state)) instanceof Machine found ? found : null;
        var shape = deckShape(state.getValue(PART), machine);
        if (machine == null || machine.turning()) return shape;

        var tile = offset(state.getValue(PART));
        if (Math.abs(tile.getX()) > 1 || Math.abs(tile.getZ()) > 1) return shape;
        for (var button : BUTTONS) {
            var box = button.bounds(machine.bearing).move(-tile.getX(), 0, -tile.getZ());
            double minX = Math.max(0, box.minX), maxX = Math.min(1, box.maxX);
            double minZ = Math.max(0, box.minZ), maxZ = Math.min(1, box.maxZ);
            if (minX < maxX && minZ < maxZ) {
                shape = Shapes.or(shape, Shapes.box(minX, box.minY, minZ, maxX, box.maxY, maxZ));
            }
        }
        return shape;
    }

    private static VoxelShape deckShape(int part, @Nullable Machine machine) {
        VoxelShape pit = pit(part);
        if (machine == null) return pit;
        int detent = Math.floorMod(Math.round(machine.angle(0) / 22.5f), PORTS * 2);
        int key = detent * DIAMETER * DIAMETER + part;
        var shape = DECK_SHAPES[key];
        if (shape == null) {
            Vec3 heading = Vec3.directionFromRotation(0, detent * 22.5f);
            var offset = offset(part);
            var deck = pit;
            for (int x = 0; x < 8; x++) {
                for (int z = 0; z < 8; z++) {
                    double across = (offset.getX() + (x + 0.5) / 8 - 0.5) * heading.z
                        - (offset.getZ() + (z + 0.5) / 8 - 0.5) * heading.x;
                    double along = (offset.getX() + (x + 0.5) / 8 - 0.5) * heading.x
                        + (offset.getZ() + (z + 0.5) / 8 - 0.5) * heading.z;
                    if (Math.abs(across) <= DECK_HALF_WIDTH && Math.abs(along) <= BRIDGE_RADIUS) {
                        deck = Shapes.or(deck, Block.box(2 * x, 13, 2 * z, 2 * x + 2, 18.2, 2 * z + 2));
                    }
                }
            }
            DECK_SHAPES[key] = shape = deck.optimize();
        }
        return shape;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter world, BlockPos pos, CollisionContext context) {
        var machine = world.getBlockEntity(controller(pos, state)) instanceof Machine found ? found : null;
        return deckShape(state.getValue(PART), machine);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        var root = controller(pos, state);
        if (!(level.getBlockEntity(root) instanceof Machine machine) || machine.turning()) return InteractionResult.PASS;
        Vec3 point = hit.getLocation().subtract(Vec3.atLowerCornerOf(root));
        for (var button : BUTTONS) {
            if (!button.bounds(machine.bearing).inflate(1e-5).contains(point)) continue;
            if (level instanceof ServerLevel world && player instanceof ServerPlayer serverPlayer) {
                machine.start(world, serverPlayer, button.steps());
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    static BlockPos offset(int part) {
        return new BlockPos(part % DIAMETER - HALF, 0, part / DIAMETER - HALF);
    }

    private static List<BlockPos> footprint() {
        var result = new ArrayList<BlockPos>();
        for (int part = 0; part < DIAMETER * DIAMETER; part++) {
            result.add(offset(part));
        }
        return List.copyOf(result);
    }

    static boolean gravel(int part, int x, int z) {
        var offset = offset(part);
        double dx = offset.getX() + (x + 0.5) / RIM_GRID - 0.5;
        double dz = offset.getZ() + (z + 0.5) / RIM_GRID - 0.5;
        return dx * dx + dz * dz >= 3.36 * 3.36;
    }

    private static VoxelShape pit(int part) {
        if (PIT[part] != null) return PIT[part];
        VoxelShape result = FLOOR;
        for (int z = 0; z < RIM_GRID; z++) {
            for (int x = 0; x < RIM_GRID; x++) {
                if (gravel(part, x, z)) result = Shapes.or(result, Block.box(2 * x, 3, 2 * z, 2 * x + 2, 16, 2 * z + 2));
            }
        }
        return PIT[part] = result.optimize();
    }

    static boolean insidePit(BlockState state) {
        if (!(state.getBlock() instanceof Turntable)) return false;
        int part = state.getValue(PART);
        var offset = offset(part);
        return !gravel(part, closestSample(offset.getX()), closestSample(offset.getZ()));
    }

    private static int closestSample(int offset) {
        return offset > 0 ? 0 : offset < 0 ? RIM_GRID - 1 : RIM_GRID / 2;
    }

    @SubscribeEvent
    static void guardPlacement(BlockEvent.EntityPlaceEvent event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        var snapshots = event instanceof BlockEvent.EntityMultiPlaceEvent multi
            ? multi.getReplacedBlockSnapshots() : List.of(event.getBlockSnapshot());
        for (var snapshot : snapshots) {
            var cell = snapshot.getPos();
            if (level.getBlockState(cell).isAir()) continue;
            for (int height = 1; height <= CLEARANCE; height++) {
                if (insidePit(level.getBlockState(cell.below(height)))) {
                    event.setCanceled(true);
                    return;
                }
            }
        }
    }

    private static BlockPos controller(BlockPos floor, BlockState state) { return floor.subtract(offset(state.getValue(PART))); }

    private static int part(BlockPos offset) { return (offset.getZ() + HALF) * DIAMETER + offset.getX() + HALF; }

    static boolean occupiesTrackCell(Level level, BlockPos pos) {
        var floor = level.getBlockState(pos.below());
        if (!(floor.getBlock() instanceof Turntable)) return false;
        var offset = offset(floor.getValue(PART));
        // Diagonal approach tracks land on gravel in the corners of the square.
        return offset.getX() * offset.getX() + offset.getZ() * offset.getZ() <= 12;
    }

    static @Nullable Machine atTrack(Level level, BlockPos pos) {
        return occupiesTrackCell(level, pos) ? atFloor(level, pos.below()) : null;
    }

    static @Nullable Machine atFloor(Level level, BlockPos floor) {
        var state = level.getBlockState(floor);
        if (!(state.getBlock() instanceof Turntable)) return null;
        var root = controller(floor, state);
        return level.isLoaded(root) && level.getBlockEntity(root) instanceof Machine table ? table : null;
    }

    static boolean holds(TrainVehicle car) {
        BlockPos rail = car.railRoot();
        return rail != null && car.level().isLoaded(rail) && atTrack(car.level(), rail) instanceof Machine table && table.turning();
    }

    @SubscribeEvent
    static void guardBreak(BreakBlockEvent event) {
        if (event.getLevel() instanceof ServerLevel level && event.getState().getBlock() instanceof Turntable
            && atFloor(level, event.getPos()) instanceof Machine table && (table.turning() || !table.stock(level).isEmpty())) {
            event.setCanceled(true);
        }
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        remove(level, controller(pos, state));
    }

    private void remove(ServerLevel level, BlockPos root) {
        Map<BlockPos, BlockState> remaining = new LinkedHashMap<>();
        for (var offset : FOOTPRINT) {
            var pos = root.offset(offset);
            var state = defaultBlockState().setValue(PART, part(offset));
            if (level.getBlockState(pos) == state) remaining.put(pos, state);
        }
        TrackWork.removeTrack(level, remaining);
    }

    @Override
    public void playerDestroy(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state,
                              @Nullable BlockEntity entity, ItemStack tool) {
        super.playerDestroy(level, player, pos, state, entity, tool);
        popResource(level, pos, new ItemStack(asItem()));
    }

    static final class Kit extends BlockItem {
        private final Turntable table;

        Kit(Turntable table, Properties properties) {
            super(table, properties);
            this.table = table;
        }

        @Override
        public InteractionResult useOn(UseOnContext context) {
            if (context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
            if (!(context.getPlayer() instanceof ServerPlayer player)) return InteractionResult.FAIL;
            var floor = context.getClickedPos();
            if (context.getClickedFace() != Direction.UP || !table.place(player.level(), player, floor)) {
                player.sendOverlayMessage(Component.translatable("message.trainmod.turntable_space"));
                return InteractionResult.FAIL;
            }
            context.getItemInHand().consume(1, player);
            return InteractionResult.SUCCESS;
        }
    }

    boolean place(ServerLevel level, ServerPlayer player, BlockPos root) {
        Map<BlockPos, BlockState> changes = new LinkedHashMap<>();
        for (var offset : FOOTPRINT) {
            var floor = root.offset(offset);
            if (!level.isLoaded(floor) || !level.isInWorldBounds(floor.above(CLEARANCE))
                || !level.mayInteract(player, floor) || player.blockActionRestricted(level, floor, player.gameMode())) return false;
            var old = level.getBlockState(floor);
            if (!open(old) && (!diggable(old) || !TrackWork.mayBreak(level, player, floor, old))) return false;
            for (int height = 1; height <= CLEARANCE; height++) {
                var cell = floor.above(height);
                var obstruction = level.getBlockState(cell);
                if (obstruction.isAir()) continue;
                if (!TrackWork.mayBreak(level, player, cell, obstruction)
                    || !open(obstruction) && (!diggable(obstruction) || !obstruction.getFluidState().isEmpty())) return false;
                changes.put(cell, Blocks.AIR.defaultBlockState());
            }
            changes.put(floor, defaultBlockState().setValue(PART, part(offset)));
        }
        if (!level.getEntitiesOfClass(TrainVehicle.class, new AABB(root).inflate(4, 0, 4).expandTowards(0, 3, 0)).isEmpty()) {
            return false;
        }
        if (!TrackWork.apply(level, player, changes, level.getBlockState(root))) return false;
        if (level.getBlockEntity(root) instanceof Machine machine) {
            machine.bearing = Math.floorMod(Math.round(player.getYRot() / 45), PORTS);
            machine.sync(level);
        }
        return true;
    }

    private static boolean open(BlockState state) {
        return state.getFluidState().isEmpty() && !state.hasBlockEntity() && state.canBeReplaced();
    }

    private static boolean diggable(BlockState state) {
        return state.is(BlockTags.DIRT) || state.is(BlockTags.SAND) || state.is(BlockTags.BASE_STONE_OVERWORLD)
            || state.is(BlockTags.BASE_STONE_NETHER) || state.is(Blocks.GRAVEL) || state.is(Blocks.COBBLESTONE);
    }

    static Vec3 heading(int bearing) {
        Vec3 yaw = Vec3.directionFromRotation(0, bearing * 45);
        return new Vec3(Math.round(yaw.x), 0, Math.round(yaw.z)).normalize();
    }

    static double radius(int bearing) { return (bearing & 1) == 0 ? 3.5 : 2.5 * Math.sqrt(2); }

    static final class Machine extends BlockEntity {
        private int bearing;
        private int turnSteps;
        private int age;
        private long clientSample;
        private long nextBlockedNotice;

        Machine(BlockPos pos, BlockState state) { super(Trainmod.TURNTABLE_ENTITY.get(), pos, state); }

        BlockPos railRoot() { return worldPosition.above(); }

        Vec3 center() { return TrackGeometry.origin(railRoot()); }

        boolean turning() { return turnSteps != 0; }

        private float angle(float partial, int stage) {
            if (!turning()) return 45 * bearing;
            float progress = Math.clamp((stage + partial) / turnDuration(), 0, 1);
            return 45 * (bearing + turnSteps * progress * progress * (3 - 2 * progress));
        }

        private int turnDuration() { return TICKS_PER_TURN * Math.abs(turnSteps); }

        private static boolean supportedTurn(int steps) { return steps == -1 || steps == 1 || steps == HALF_TURN; }

        float angle(float partial) {
            int stage = age;
            if (turning() && level != null && level.isClientSide()) stage += (int) (level.getGameTime() - clientSample);
            return angle(partial, stage);
        }

        RailNetwork.Port port(int at) {
            Vec3 axis = heading(at);
            Vec3 point = center().add(axis.scale(radius(at)));
            return new RailNetwork.Port(point, axis, BlockPos.containing(point.add(axis.scale(0.15))));
        }

        private boolean connected(Level world, int at) {
            var port = port(at);
            if (!world.isLoaded(port.landing()) || occupiesTrackCell(world, port.landing())) return false;
            for (var rail : RailNetwork.physicalRailsAt(world, port.landing())) {
                for (boolean end : new boolean[]{false, true}) {
                    Vec3 inward = rail.path().tangent(end ? rail.path().length : 0).scale(end ? -1 : 1);
                    if (rail.end(end).distanceToSqr(port.point()) < 1e-6 && inward.dot(port.outward()) > 0.999) return true;
                }
            }
            return false;
        }

        int connections(Level world) {
            int connected = 0;
            for (int port = 0; port < PORTS; port++) if (connected(world, port)) connected |= 1 << port;
            return connected;
        }

        List<RailNetwork.Port> openPorts(Level world) {
            var result = new ArrayList<RailNetwork.Port>(PORTS);
            for (int port = 0; port < PORTS; port++) if (!connected(world, port)) result.add(port(port));
            return result;
        }

        RailNetwork.Rail rail(Level world) {
            int end = Math.floorMod(bearing + turnSteps, PORTS);
            Vec3 axis = turning() ? Vec3.directionFromRotation(0, angle(0)) : heading(bearing);
            double extent = turning() ? BRIDGE_RADIUS : radius(bearing);
            Vec3 edge = axis.scale(extent);
            var path = new TrackGeometry.Path(List.of(edge.scale(-1), edge));
            var cells = path.columns().stream().map(span -> railRoot().offset(span.column())).distinct().toList();
            return new RailNetwork.Rail(railRoot(), path, cells, 0, false,
                !turning() && connected(world, (end + 4) % PORTS), !turning() && connected(world, end), Set.of());
        }

        private List<TrainVehicle> stock(ServerLevel world) {
            Vec3 center = center();
            return world.getEntitiesOfClass(TrainVehicle.class, AABB.ofSize(center.add(0, 1, 0), 9, 3, 9),
                car -> intersectsPit(center, car.getBoundingBox()));
        }

        private static boolean intersectsPit(Vec3 center, AABB box) {
            double x = Math.max(0, Math.max(box.minX - center.x, center.x - box.maxX));
            double z = Math.max(0, Math.max(box.minZ - center.z, center.z - box.maxZ));
            return x * x + z * z < MAX_STOCK_RADIUS * MAX_STOCK_RADIUS;
        }

        private boolean loaded(ServerLevel world) {
            return FOOTPRINT.stream().allMatch(offset -> world.areEntitiesLoaded(ChunkPos.containing(worldPosition.offset(offset)).pack()));
        }

        private boolean clearPit(ServerLevel world) {
            for (var offset : FOOTPRINT) {
                var floor = worldPosition.offset(offset);
                if (!insidePit(world.getBlockState(floor))) continue;
                for (int height = 1; height <= CLEARANCE; height++) {
                    if (!world.getBlockState(floor.above(height)).isAir()) return false;
                }
            }
            return true;
        }

        int push(Vec3 position, Vec3 movement) {
            Vec3 offset = position.subtract(center());
            Vec3 axis = heading(bearing);
            Vec3 lateral = SwitchLayout.lateral(axis);
            double along = offset.dot(axis), across = offset.dot(lateral), force = movement.dot(lateral);
            if (offset.y < -1.2 || offset.y > -0.48 || Math.abs(along) < 2.0 || Math.abs(along) > 3.28
                || Math.abs(across) < 0.58 || Math.abs(across) > 1.02 || Math.abs(force) < 0.04 || across * force >= 0) return 0;
            return along * force < 0 ? 1 : -1;
        }

        boolean start(ServerLevel world, ServerPlayer player, int turn) {
            if (turning() || !supportedTurn(turn) || !loaded(world) || !clearPit(world) || !world.mayInteract(player, worldPosition)
                || player.blockActionRestricted(world, worldPosition, player.gameMode())) return false;
            var stock = stock(world);
            if (!world.getEntitiesOfClass(AbstractMinecart.class, new AABB(worldPosition).inflate(4, 1, 4),
                cart -> intersectsPit(center(), cart.getBoundingBox())).isEmpty() || !fits(world, stock)) {
                if (world.getGameTime() >= nextBlockedNotice) {
                    player.sendOverlayMessage(Component.translatable("message.trainmod.turntable_stock"));
                    nextBlockedNotice = world.getGameTime() + 20;
                }
                return false;
            }
            turnSteps = turn;
            age = 0;
            sync(world);
            return true;
        }

        private boolean fits(ServerLevel world, List<TrainVehicle> stock) {
            for (var car : stock) {
                if (!railRoot().equals(car.railRoot()) || !car.stationaryForTransfer(world) || !car.consistLoaded(world)
                    || !stock.containsAll(car.loadedTrain(world))) return false;
                double distance = Math.abs(car.position().subtract(center()).dot(heading(bearing)));
                if (Math.hypot(distance + car.stockLength() / 2, car.stockWidth() / 2) > MAX_STOCK_RADIUS) return false;
            }
            return true;
        }

        private void tick(ServerLevel world) {
            if (turning()) {
                if (loaded(world)) rotate(world);
                return;
            }
            Vec3 point = center();
            for (var player : world.getEntitiesOfClass(ServerPlayer.class, AABB.ofSize(point.add(0, -0.75, 0), 7, 1.5, 7))) {
                if (player.isSpectator() || player.isPassenger() || !player.onGround()) continue;
                Vec3 motion = player.getKnownMovement();
                if (motion.horizontalDistanceSqr() < 0.002) {
                    var input = player.getLastClientInput();
                    Vec3 facing = Vec3.directionFromRotation(0, player.getYRot());
                    double forward = Boolean.compare(input.forward(), input.backward());
                    double lateral = Boolean.compare(input.left(), input.right());
                    motion = facing.scale(forward).add(SwitchLayout.lateral(facing).scale(lateral)).scale(0.1);
                }
                int turn = push(player.position(), motion);
                if (turn != 0 && start(world, player, turn)) return;
            }
        }

        private void rotate(ServerLevel world) {
            var cars = stock(world).stream().filter(car -> railRoot().equals(car.railRoot())).toList();
            Vec3 before = Vec3.directionFromRotation(0, angle(0, age));
            if (++age >= turnDuration()) {
                bearing = Math.floorMod(bearing + turnSteps, PORTS);
                turnSteps = 0;
                age = 0;
            }
            var next = rail(world);
            for (var car : cars) {
                double offset = car.position().subtract(center()).dot(before);
                int facing = car.facing().dot(before) >= 0 ? 1 : -1;
                car.moveToRail(new RailNetwork.Position(next, next.path().length / 2 + offset, facing));
            }
            if (age % 4 == 0) sync(world);
            else setChanged();
        }

        private void sync(ServerLevel world) {
            setChanged();
            var state = getBlockState();
            world.sendBlockUpdated(worldPosition, state, state, Block.UPDATE_CLIENTS);
        }

        @Override
        protected void loadAdditional(ValueInput input) {
            super.loadAdditional(input);
            bearing = Math.floorMod(input.getIntOr("Bearing", 0), PORTS);
            int savedTurn = input.getIntOr("Direction", 0);
            turnSteps = supportedTurn(savedTurn) ? savedTurn : 0;
            age = turning() ? Math.clamp(input.getIntOr("Age", 0), 0, turnDuration() - 1) : 0;
            if (level != null && level.isClientSide()) clientSample = level.getGameTime();
        }

        @Override
        protected void saveAdditional(ValueOutput output) {
            super.saveAdditional(output);
            output.putInt("Bearing", bearing);
            output.putInt("Direction", turnSteps);
            output.putInt("Age", age);
        }

        @Override
        public CompoundTag getUpdateTag(HolderLookup.Provider registries) { return saveCustomOnly(registries); }

        @Override
        public ClientboundBlockEntityDataPacket getUpdatePacket() { return ClientboundBlockEntityDataPacket.create(this); }
    }
}
