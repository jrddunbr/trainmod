package org.ja4.trainmod;

import org.ja4.trainmod.api.TracksideEquipment;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

final class DefectDetector extends BaseEntityBlock {
    static final EnumProperty<Direction> FACING = EnumProperty.create("facing", Direction.class, Direction.Plane.HORIZONTAL);
    static final IntegerProperty HEIGHT = IntegerProperty.create("height", 0, 6);
    static final BooleanProperty DRAGGING = BooleanProperty.create("dragging");
    static final BooleanProperty BEARINGS = BooleanProperty.create("bearings");
    static final BooleanProperty OFFSET_CABINET = BooleanProperty.create("offset_cabinet");
    private static final BooleanProperty HALF_HEIGHT = BooleanProperty.create("half_height");
    static final int CABINET_OFFSET = 2;
    static final int MIN_HEIGHT_STEPS = 4, MAX_HEIGHT_STEPS = 8;
    private static final VoxelShape CABINET = box(2, 0, 2, 14, 10, 14);

    DefectDetector(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH).setValue(HEIGHT, 0)
            .setValue(HALF_HEIGHT, false).setValue(DRAGGING, true).setValue(BEARINGS, true).setValue(OFFSET_CABINET, false));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, HEIGHT, HALF_HEIGHT, DRAGGING, BEARINGS, OFFSET_CABINET);
    }
    @Override
    protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) { return CABINET; }
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Sensors(pos, state); }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level instanceof ServerLevel server ? createTickerHelper(type, Trainmod.DEFECT_DETECTOR_ENTITY.get(),
            (world, pos, block, sensors) -> sensors.tick(server)) : null;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (level instanceof ServerLevel && level.getBlockEntity(pos) instanceof Sensors sensors && sensors.accessible(player)) {
            player.openMenu(sensors);
        }
        return InteractionResult.SUCCESS;
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        var control = TrafficControl.get(level);
        control.removeDetector(pos);
        control.removeEquipment(level, pos);
        DetectorAnnouncement.stop(level, pos);
    }

    @Override
    protected ItemStack getCloneItemStack(net.minecraft.world.level.LevelReader level, BlockPos pos, BlockState state, boolean includeData) {
        return EquipmentTypes.typedPick(TracksideEquipment.DEFECT_DETECTOR, level, pos,
            super.getCloneItemStack(level, pos, state, includeData));
    }

    @Override
    protected List<ItemStack> getDrops(BlockState state, net.minecraft.world.level.storage.loot.LootParams.Builder params) {
        var drops = super.getDrops(state, params);
        EquipmentTypes.typeDrops(TracksideEquipment.DEFECT_DETECTOR, state, params, drops);
        return drops;
    }

    record Placement(BlockPos site, BlockState state, Vec3 railCenter, Vec3 tangent) {}

    static BlockPos trackPos(BlockState state, BlockPos cabinet) {
        return cabinet.relative(state.getValue(FACING), state.getValue(OFFSET_CABINET) ? CABINET_OFFSET : 1);
    }

    static RailNetwork.@Nullable Rail mountedRail(Level level, BlockPos track) {
        if (!level.isLoaded(track) || !(level.getBlockState(track).getBlock() instanceof TrackBlock)) return null;
        var routes = RailNetwork.linedRailsAt(level, track);
        return routes.size() == 1 && routes.getFirst().levelStraight() ? routes.getFirst() : null;
    }

    static final class Kit extends BlockItem {
        private final DefectDetector detector;

        Kit(DefectDetector detector, Properties properties) {
            super(detector, properties);
            this.detector = detector;
        }

        @Nullable Placement preview(UseOnContext context) {
            var player = context.getPlayer();
            var level = context.getLevel();
            var track = context.getClickedPos();
            var rail = mountedRail(level, track);
            if (player == null || rail == null) return null;
            double distance = rail.project(TrackGeometry.origin(track));
            Vec3 center = rail.point(distance);
            Vec3 tangent = rail.path().tangent(distance);
            Direction side = Direction.getApproximateNearest(tangent.x, 0, tangent.z).getClockWise();
            if (player.position().subtract(center).dot(new Vec3(side.getStepX(), 0, side.getStepZ())) < 0) side = side.getOpposite();
            var site = track.relative(side, CABINET_OFFSET);
            var support = site.below();
            var state = detector.defaultBlockState().setValue(FACING, side.getOpposite()).setValue(OFFSET_CABINET, true);
            if (!level.isLoaded(site) || !level.getFluidState(site).isEmpty() || RailNetwork.isRail(level.getBlockState(site))
                || !level.getBlockState(support).isFaceSturdy(level, support, Direction.UP)
                || !PowerStructure.fits(level, player, Map.of(site, state))) return null;
            return new Placement(site, state, center, tangent);
        }

        @Override
        public InteractionResult useOn(UseOnContext context) {
            var placement = preview(context);
            if (placement == null) return InteractionResult.FAIL;
            if (context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
            if (!(context.getPlayer() instanceof ServerPlayer player)) return InteractionResult.FAIL;
            var level = player.level();
            var site = placement.site();
            if (!PowerStructure.place(level, player, Map.of(site, placement.state()), site.below())) return InteractionResult.FAIL;
            if (level.getBlockEntity(site) instanceof Sensors sensors) {
                sensors.applyComponentsFromItemStack(context.getItemInHand());
                sensors.setChanged();
                var state = sensors.getBlockState();
                level.sendBlockUpdated(site, state, state, UPDATE_CLIENTS);
            }
            TrafficControl.get(level).syncDetector(site, 0, -1);
            context.getItemInHand().consume(1, player);
            return InteractionResult.SUCCESS;
        }
    }

    static int heightSteps(BlockState state) {
        int blocks = state.getValue(HEIGHT);
        return blocks == 0 ? 0 : Math.clamp(2 * blocks + (state.getValue(HALF_HEIGHT) ? 1 : 0),
            MIN_HEIGHT_STEPS, MAX_HEIGHT_STEPS);
    }

    record CarAxles(int count, boolean high) {}

    static List<DetectorAnnouncement.AxleRange> highLoadRanges(Iterable<CarAxles> cars) {
        var ranges = new ArrayList<DetectorAnnouncement.AxleRange>();
        int axles = 0;
        int firstHigh = 0;
        for (var car : cars) {
            if (car.high() && firstHigh == 0) firstHigh = axles + 1;
            if (!car.high() && firstHigh != 0) {
                ranges.add(new DetectorAnnouncement.AxleRange(firstHigh, axles));
                firstHigh = 0;
            }
            axles += car.count();
        }
        if (firstHigh != 0) ranges.add(new DetectorAnnouncement.AxleRange(firstHigh, axles));
        return List.copyOf(ranges);
    }

    static final class Sensors extends TypedEquipmentLabel implements MenuProvider {
        static final int MAX_MILEPOST = 999_999_999;
        int milepost;
        String reportingMark = "";
        DetectorAnnouncement.TrackName trackName = DetectorAnnouncement.TrackName.NONE;
        DetectorAnnouncement.Ending ending = DetectorAnnouncement.Ending.END_OF_TRANSMISSION;
        int selectedHeightSteps = MIN_HEIGHT_STEPS;
        boolean muted;
        private boolean registered;
        private Map<UUID, Vec3> previous = Map.of();
        private final ArrayList<Passage> passages = new ArrayList<>();

        private static final class Passage {
            final Set<UUID> members = new HashSet<>();
            final Map<UUID, CarAxles> counted = new LinkedHashMap<>();
            boolean warned;
            boolean reversed;
            final boolean forward;
            long lastNearby;

            Passage(ServerLevel level, TrainVehicle vehicle, boolean forward) {
                vehicle.loadedTrain(level).forEach(car -> members.add(car.getUUID()));
                this.forward = forward;
                lastNearby = level.getGameTime();
            }
        }

        Sensors(BlockPos pos, BlockState state) { super(Trainmod.DEFECT_DETECTOR_ENTITY.get(), pos, state, TracksideEquipment.DEFECT_DETECTOR); }

        double height() { return heightSteps(getBlockState()) / 2.0; }

        void setHeightSteps(int steps) {
            if (steps != 0) selectedHeightSteps = steps;
            var state = getBlockState().setValue(HEIGHT, steps / 2).setValue(HALF_HEIGHT, steps % 2 != 0);
            level.setBlockAndUpdate(worldPosition, state);
            setChanged();
        }

        boolean alarmed() {
            return level instanceof ServerLevel server && TrafficControl.get(server).detectorAlarmed(worldPosition);
        }

        void resetAlarm() {
            if (level instanceof ServerLevel server) TrafficControl.get(server).resetDetector(worldPosition);
        }

        void toggleMute() {
            muted = !muted;
            if (muted && level instanceof ServerLevel server) DetectorAnnouncement.stop(server, worldPosition);
        }

        void changeMilepost(int updated) {
            milepost = updated;
            if (level instanceof ServerLevel server) TrafficControl.get(server).syncDetector(worldPosition, milepost, -1);
            setChanged();
        }

        void changeTrack(DetectorAnnouncement.TrackName updated) {
            trackName = updated;
            setChanged();
        }

        boolean accessible(Player player) {
            return level instanceof ServerLevel server && !isRemoved()
                && player.level() == server && player.distanceToSqr(Vec3.atCenterOf(worldPosition)) <= 36
                && server.mayInteract(player, worldPosition)
                && !player.blockActionRestricted(server, worldPosition, player.gameMode());
        }

        @Override
        public Component getDisplayName() {
            if (level instanceof ServerLevel server) {
                String name = TrafficControl.get(server).customEquipmentName(worldPosition);
                if (!name.isEmpty()) return Component.literal(name);
            }
            return getBlockState().getBlock().getName();
        }

        @Override
        public AbstractContainerMenu createMenu(int id, Inventory inventory, Player player) {
            return new DefectDetectorMenu(id, inventory, this);
        }

        @Override
        protected void loadAdditional(ValueInput input) {
            super.loadAdditional(input);
            milepost = Math.clamp(input.getIntOr("milepost", 0), 0, MAX_MILEPOST);
            int legacySteps = 2 * input.getIntOr("clearance", getBlockState().getValue(HEIGHT));
            selectedHeightSteps = Math.clamp(input.getIntOr("clearance_steps", legacySteps), MIN_HEIGHT_STEPS, MAX_HEIGHT_STEPS);
            String mark = input.getStringOr("reporting_mark", "");
            reportingMark = RailroadSettings.validMark(mark) ? mark.toUpperCase(java.util.Locale.ROOT) : "";
            trackName = DetectorAnnouncement.TrackName.of(input.getIntOr("track_kind", 0), input.getIntOr("track_number", 0));
            ending = DetectorAnnouncement.Ending.byId(input.getIntOr("ending", 0));
            muted = input.getBooleanOr("muted", false);
        }

        @Override
        protected void saveAdditional(ValueOutput output) {
            super.saveAdditional(output);
            output.putInt("milepost", milepost);
            output.putInt("clearance_steps", selectedHeightSteps);
            output.putBoolean("muted", muted);
            output.putString("reporting_mark", reportingMark);
            output.putInt("track_kind", trackName.kind().ordinal());
            output.putInt("track_number", trackName.number());
            output.putInt("ending", ending.ordinal());
        }

        void tick(ServerLevel level) {
            var control = TrafficControl.get(level);
            if (!registered) {
                control.syncDetector(worldPosition, milepost, -1);
                registered = true;
            }
            var state = getBlockState();
            if (state.getValue(HEIGHT) > MAX_HEIGHT_STEPS / 2) setHeightSteps(MAX_HEIGHT_STEPS);
            var track = trackPos(state, worldPosition);
            var nearby = level.getEntitiesOfClass(TrainVehicle.class, new AABB(track).inflate(4, 1, 4));
            if (nearby.isEmpty() && passages.isEmpty()) {
                previous = Map.of();
                return;
            }
            var rail = mountedRail(level, track);
            if (rail == null) {
                previous = Map.of();
                passages.clear();
                return;
            }
            double distance = rail.project(TrackGeometry.origin(track));
            Vec3 center = rail.point(distance);
            Vec3 axis = rail.path().tangent(distance);
            Map<UUID, Vec3> positions = new HashMap<>();
            Set<UUID> onDetector = new HashSet<>();
            for (var vehicle : nearby) {
                var cursor = vehicle.cursor();
                if (!vehicle.isAlive() || cursor == null) continue;
                Vec3 current = cursor.point().subtract(center);
                double along = current.dot(axis);
                if (current.subtract(axis.scale(along)).lengthSqr() > 0.25
                    || Math.abs(cursor.tangent().dot(axis)) < 0.7) continue;
                UUID id = vehicle.getUUID();
                positions.put(id, current);
                if (Math.abs(along) <= vehicle.stockLength() / 2 + 0.15) onDetector.add(id);
                Vec3 before = previous.get(id);
                if (before == null) continue;
                double old = before.dot(axis);
                if (Math.abs(along - old) <= 1e-5) continue;
                boolean forward = along > old;
                double clearance = height();
                boolean high = clearance != 0 && vehicle.stockHeight() > clearance;
                if (onDetector.contains(id)) {
                    var passage = passage(level, vehicle, forward);
                    if (forward != passage.forward && !passage.reversed) {
                        passage.reversed = true;
                        if (!muted) new DetectorAnnouncement(worldPosition, reportingMark, milepost, trackName,
                            0, List.of(), true, ending).broadcast(level);
                    }
                    if (!passage.warned && forward == passage.forward && high) {
                        passage.warned = true;
                        control.detectorAlarm(level, worldPosition, milepost, new RailNetwork.Position(rail, distance, forward ? 1 : -1));
                    }
                }
                if ((old < 0) != (along < 0)) crossed(level, vehicle, forward, high);
            }
            previous = positions;
            long now = level.getGameTime();
            passages.removeIf(passage -> {
                if (passage.members.stream().anyMatch(onDetector::contains)) {
                    passage.lastNearby = now;
                    return false;
                }
                // Allow gaps between coupled cars. A train that stops over the detector keeps its passage open.
                if (now - passage.lastNearby < 5
                    || passage.counted.size() != passage.members.size() && now - passage.lastNearby < 100) return false;
                int axles = passage.counted.values().stream().mapToInt(CarAxles::count).sum();
                if (axles > 0) {
                    control.syncDetector(worldPosition, milepost, axles);
                    if (!muted) new DetectorAnnouncement(worldPosition, reportingMark, milepost, trackName,
                        axles, highLoadRanges(passage.counted.values()), false, ending).broadcast(level);
                }
                return true;
            });
        }

        private Passage passage(ServerLevel level, TrainVehicle vehicle, boolean forward) {
            UUID id = vehicle.getUUID();
            Passage passage = passages.stream().filter(candidate -> candidate.members.contains(id)).findFirst().orElse(null);
            if (passage == null) {
                passage = new Passage(level, vehicle, forward);
                passages.add(passage);
            }
            return passage;
        }

        private void crossed(ServerLevel level, TrainVehicle vehicle, boolean forward, boolean high) {
            var passage = passage(level, vehicle, forward);
            if (forward != passage.forward) passage.counted.remove(vehicle.getUUID());
            else passage.counted.put(vehicle.getUUID(), new CarAxles(vehicle.detectorAxles(), high));
        }
    }
}
