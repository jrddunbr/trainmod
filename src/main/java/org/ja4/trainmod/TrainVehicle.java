package org.ja4.trainmod;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.UUIDUtil;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.InterpolationHandler;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.DataSlot;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.transfer.ResourceHandlerUtil;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.fluid.FluidStacksResourceHandler;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import net.neoforged.neoforge.transfer.transaction.Transaction;
import net.neoforged.neoforge.transfer.transaction.TransactionContext;
import org.ja4.trainmod.api.Railcar;
import org.ja4.trainmod.api.RailcarBehavior;
import org.ja4.trainmod.api.RailcarType;
import org.jspecify.annotations.Nullable;

final class TrainVehicle extends VehicleEntity implements Railcar {
    enum Kind {
        LOCOMOTIVE(1.22f, 3.25f, 0.90f, true),
        FLATCAR(0.5625f, 2.50f, 0.90f, false),
        GONDOLA(0.8125f, 2.80f, 0.875f, false),
        BOXCAR(1.1875f, 3.00f, 0.90f, false),
        TUNNEL_BORE(2.5f, 4.15f, 0.95f, true),
        BALLAST_CAR(0.8125f, 2.85f, 0.875f, false),
        STEAM_LOCOMOTIVE(1.43f, 3.65f, 0.90f, true),
        TENDER(1.05f, 2.45f, 0.90f, false),
        ELECTRIC_SHUNTER(1.30f, 2.35f, 0.90f, true),
        TREECUTTERS_PASSENGER_CAR(2.45f, 1.90f, 0.95f, false),
        CATENARY_CAR(2.5f, 3.9f, 0.95f, false),
        LONG_FLATCAR(0.5625f, 3.25f, 0.90f, false),
        OPEN_PASSENGER_CAR(2.45f, LONG_FLATCAR.length, LONG_FLATCAR.width, false),
        MODEL_60(Model60.HEIGHT, Model60.LENGTH, Model60.WIDTH, true),
        BATTERY_SHUNTER(0.85f, 1.50f, 0.90f, true),
        MODEL_60_TENDER(1.40f, 3.25f, Model60.WIDTH, false),
        TROLLEY(2.45f, LONG_FLATCAR.length, LONG_FLATCAR.width, true),
        PRR_P5A(P5a.HEIGHT, P5a.LENGTH, P5a.WIDTH, true),
        BRIDGE_CAR(1.24f, 3.25f, 0.90f, false),
        TANK_CAR(1.125f, 3.35f, 0.90f, false),
        WELL_CAR(0.64f, 4.8f, 1.12f, false),
        N6B_CABOOSE(1.40625f, 2.50f, 0.90f, false),
        BALLAST_CRUSHER(1.25f, 3.25f, 0.90f, false),
        SLEEPING_CAR(2.7f, 3.45f, 1.18f, false),
        SECURITY_CAR(2.8f, 3.25f, 1.0f, false),
        CUSTOM(1.0f, 2.5f, 0.90f, false);

        static final List<Kind> BUILT_INS = java.util.Arrays.stream(values()).filter(kind -> kind != CUSTOM).toList();

        final float height;
        final float length;
        final float width;
        final boolean powered;

        Kind(float height, float length, float width, boolean powered) {
            this.height = height;
            this.length = length;
            this.width = width;
            this.powered = powered;
        }

        String id() { return name().toLowerCase(Locale.ROOT); }

        boolean steam() { return this == STEAM_LOCOMOTIVE || this == MODEL_60; }

        boolean tenderDriven() { return this == STEAM_LOCOMOTIVE; }

        boolean tender() { return this == TENDER || this == MODEL_60_TENDER; }

        float brakeWheelHeight() {
            return switch (this) {
                case FLATCAR, LONG_FLATCAR, CATENARY_CAR, OPEN_PASSENGER_CAR, WELL_CAR -> 7.5f;
                case GONDOLA -> 11.5f;
                default -> 12;
            };
        }

        double brakeWheelOffset() { return VehicleModels.BRAKE_X * width / 32.0; }

        boolean passengerCar() { return this == GONDOLA || this == BOXCAR || openCoach(); }

        boolean openCoach() { return this == OPEN_PASSENGER_CAR || this == TROLLEY; }

        boolean overhead() { return this == ELECTRIC_SHUNTER || this == TROLLEY || this == PRR_P5A; }

        boolean steppedThrottle() { return this == LOCOMOTIVE || this == PRR_P5A; }

        double electricTopSpeed() {
            return switch (this) {
                case PRR_P5A -> P5a.TOP_SPEED;
                case TROLLEY -> TROLLEY_TOP_SPEED;
                case ELECTRIC_SHUNTER -> 0.24 * SPEED_MULTIPLIER;
                case BATTERY_SHUNTER -> 0.12 * SPEED_MULTIPLIER;
                default -> 0;
            };
        }

        double drivenTopSpeed(boolean forward) {
            double electric = electricTopSpeed();
            if (electric > 0) return electric;
            double combustion = forward || this == LOCOMOTIVE ? 0.24 : 0.14;
            return this == TUNNEL_BORE ? combustion : combustion * SPEED_MULTIPLIER;
        }

        boolean showsLoad() { return showsFreight() || this == BALLAST_CAR; }

        boolean flatcar() { return this == FLATCAR || this == LONG_FLATCAR; }

        boolean showsFreight() { return flatcar() || this == GONDOLA; }

        boolean freight() { return showsFreight() || this == BOXCAR; }

        int cargoSlots() {
            return switch (this) {
                case TUNNEL_BORE -> 54;
                case LONG_FLATCAR -> 36;
                case N6B_CABOOSE -> 9;
                case FLATCAR, GONDOLA, BOXCAR, BALLAST_CAR, CATENARY_CAR, BRIDGE_CAR, BALLAST_CRUSHER -> 27;
                default -> 0;
            };
        }
    }

    enum BallastMode {
        NARROW, WIDE, TRACK_ONLY, NETHER;

        private static final BallastMode[] MODES = values();

        static BallastMode byId(int id) { return id >= 0 && id < MODES.length ? MODES[id] : TRACK_ONLY; }

        BallastMode next() { return MODES[(ordinal() + 1) % MODES.length]; }

        BallastMode forLevel(Level level) {
            return level.dimension() == Level.NETHER && (this == NARROW || this == WIDE) ? NETHER : this;
        }
    }

    private record Member(TrainVehicle vehicle, int movement, int parent, int parentEnd) {}
    private record WalkingPush(double impulse, @Nullable ServerPlayer player) {}
    private record CouplingEnds(int own, int other) {}
    private record CouplerContact(TrainVehicle vehicle, int end) {}
    private record Engineer(TrainVehicle engine, TrainVehicle stand, ServerPlayer rider) {}
    private record ConstructionClearing(TrainVehicle bridgeCar, BlockPos pos) {}
    private record Traction(TrainVehicle engine, TrainVehicle tender, SteamTraction.Output steam, boolean wired, double power) {}
    private record Impact(TrainVehicle incoming, int incomingEnd, TrainVehicle waiting, int waitingEnd,
                          RailNetwork.Position contact, List<Member> waitingConsist, double travel) {}

    private static final java.util.concurrent.atomic.AtomicLong BOARDING_ORDER =
        new java.util.concurrent.atomic.AtomicLong();
    private static final double ONE_MPH = 0.44704 / 20;
    private static final double COUPLING_NOTICE_RADIUS = 16;
    private static final int MAX_CONSIST_VEHICLES = 24;
    private static final int MAX_CAB_SURVEY_CHUNKS = 48;
    private static final int CAB_SURVEY_BATCH = 6;
    static final double SPEED_MULTIPLIER = 2;
    static final double TROLLEY_ACCELERATION_REFERENCE_SPEED = P5a.ACCELERATION_REFERENCE_SPEED * 2 / 3;
    static final double TROLLEY_TOP_SPEED = TROLLEY_ACCELERATION_REFERENCE_SPEED * SPEED_MULTIPLIER;
    static final double AUTOMATIC_TRAIN_CLEARANCE = 0.5;
    private static final double MAX_CLEARANCE_STEP = 0.56;
    private static final int BALLAST_RECHECK_DISTANCE = 32;
    private static final int BALLAST_RECHECK_BATCH = 4;

    static final int RAIL_SUPPLY = 0;
    static final int TIE_SUPPLY = 1;
    static final int STONE_SUPPLY = 2;
    static final int BORE_FUEL_SLOT = STONE_SUPPLY + 1;

    private static final net.minecraft.network.syncher.EntityDataAccessor<Float> BANK =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Float> DUMP_ANGLE =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.FLOAT);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> FRONT_SEAT =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> REAR_SEAT =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> FRONT_COUPLED =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> REAR_COUPLED =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> BALLAST_FILL =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final net.minecraft.network.syncher.EntityDataAccessor<FreightLoad> FREIGHT =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            Trainmod.FREIGHT_DATA.get());
    private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> DOORS =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> WELL_LAYOUT =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final EntityDataAccessor<List<String>> WELL_LABELS =
        SynchedEntityData.defineId(TrainVehicle.class, Trainmod.CONTAINER_LABELS_DATA.get());
    private static final net.minecraft.network.syncher.EntityDataAccessor<Boolean> HANDBRAKE =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Boolean> TREECUTTERS_LANTERN =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Float> WHEEL_PHASE =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.FLOAT);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Float> BORE_TIRES =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Boolean> BORE_CUTTING = SynchedEntityData.defineId(TrainVehicle.class,
        net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> HEADLIGHT =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.INT);
    static final double DRIVER_WHEEL_RADIUS = 0.20;
    private static final net.minecraft.network.syncher.EntityDataAccessor<Byte> AUDIO =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.BYTE);
    private static final EntityDataAccessor<Boolean> CROSSING_HORN =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Byte> FLANGE_LOAD =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.BYTE);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Float> PANTOGRAPH_FRONT =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.FLOAT);
    private static final net.minecraft.network.syncher.EntityDataAccessor<Float> PANTOGRAPH_REAR =
        net.minecraft.network.syncher.SynchedEntityData.defineId(TrainVehicle.class,
            net.minecraft.network.syncher.EntityDataSerializers.FLOAT);
    private static final EntityDataAccessor<Optional<RailcarIdentity>> RAILCAR_IDENTITY =
        SynchedEntityData.defineId(TrainVehicle.class, Trainmod.RAILCAR_IDENTITY_DATA.get());
    private static final EntityDataAccessor<Integer> CRANE_KITS =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final EntityDataAccessor<Boolean> BRIDGE_ENGINEER_ACTIVE =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> CRANE_ENABLED =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Boolean> CATENARY_LIVE =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<Long> CRANE_PLACEMENT =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.LONG);
    private static final EntityDataAccessor<Integer> FUEL_LEVELS =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.INT);
    private static final EntityDataAccessor<CargoSummary> CARGO_SUMMARY =
        SynchedEntityData.defineId(TrainVehicle.class, Trainmod.CARGO_SUMMARY_DATA.get());
    private static final EntityDataAccessor<Boolean> TICKETED =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN);
    private static final EntityDataAccessor<String> TIMETABLE_NAME =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.STRING);
    private static final EntityDataAccessor<Optional<Component>> TIMETABLE_NEXT_STOP =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.OPTIONAL_COMPONENT);
    private static final EntityDataAccessor<Long> DIESEL_SERVICE_STARTED =
        SynchedEntityData.defineId(TrainVehicle.class, net.minecraft.network.syncher.EntityDataSerializers.LONG);
    private final @Nullable TrolleyOperation trolley;
    private static final double CONDUCTOR_HIP_HEIGHT = 12.0 / 16;
    private static final Vec3 RS3_CONDUCTOR_SEAT = new Vec3(0, 0.72, -0.04);
    private static final Vec3 P5A_CONDUCTOR_SEAT = new Vec3(-0.23, 0.68, 1.81);
    private static final String CREW_TAG = "trainmod_trolley_driver";
    private static final List<String> CREW_NAMES = List.of("Arthur", "Clara", "Edwin", "Elsie", "Frank", "Helen", "Walter", "Ruth");
    private @Nullable UUID destination;
    private RailRouting.@Nullable TrackDestination trackDestination;
    private boolean ticketBoarding;
    private final Set<UUID> goldenRiders = new HashSet<>();
    private Set<UUID> pendingSignals = Set.of();
    private Set<BlockPos> pendingPoints = Set.of();
    private final Set<ChunkPos> cabSurveyChunks = new LinkedHashSet<>();
    private long nextRouteRequest;
    private int lastRouteDirection;
    private final @Nullable CatenaryWorkCar catenaryCrew;
    private @Nullable UUID craneOwner;
    private final float[] previousPantograph = {Pantographs.folded(0, null), Pantographs.folded(1, null)};
    private final float[] currentPantograph = previousPantograph.clone();
    private float pantographsRaised;
    private int speedStep;
    private long lastElectricTractionRequest = Long.MIN_VALUE;
    private float previousWheelPhase;
    private float wheelPhase;
    private double wheelTravel;
    private float previousBank;
    private float currentBank;

    @Override
    protected void defineSynchedData(net.minecraft.network.syncher.SynchedEntityData.Builder builder) {
        super.defineSynchedData(builder);
        builder.define(DUMP_ANGLE, 0f);
        builder.define(BANK, 0f);
        builder.define(TICKETED, false);
        builder.define(TIMETABLE_NAME, "");
        builder.define(TIMETABLE_NEXT_STOP, Optional.empty());
        builder.define(FRONT_SEAT, -1);
        builder.define(REAR_SEAT, -1);
        builder.define(FRONT_COUPLED, -1);
        builder.define(REAR_COUPLED, -1);
        builder.define(BALLAST_FILL, 0);
        builder.define(FREIGHT, FreightLoad.EMPTY);
        builder.define(DOORS, 0);
        builder.define(WELL_LAYOUT, 0);
        builder.define(WELL_LABELS, List.of());
        builder.define(HANDBRAKE, false);
        builder.define(TREECUTTERS_LANTERN, false);
        builder.define(WHEEL_PHASE, 0f);
        builder.define(BORE_TIRES, 0f);
        builder.define(BORE_CUTTING, false);
        builder.define(HEADLIGHT, 0);
        builder.define(AUDIO, (byte) 0);
        builder.define(CROSSING_HORN, false);
        builder.define(FLANGE_LOAD, (byte) 0);
        builder.define(PANTOGRAPH_FRONT, Pantographs.folded(0, null));
        builder.define(PANTOGRAPH_REAR, Pantographs.folded(1, null));
        builder.define(RAILCAR_IDENTITY, Optional.empty());
        builder.define(CRANE_KITS, 0);
        builder.define(CRANE_ENABLED, false);
        builder.define(BRIDGE_ENGINEER_ACTIVE, false);
        builder.define(CATENARY_LIVE, false);
        builder.define(CRANE_PLACEMENT, 0L);
        builder.define(FUEL_LEVELS, 0);
        builder.define(CARGO_SUMMARY, CargoSummary.EMPTY);
        builder.define(DIESEL_SERVICE_STARTED, -1L);
    }

    float renderBank(float partial) {
        return net.minecraft.util.Mth.lerp(partial, previousBank, currentBank);
    }

    int coupledId(int end) {
        return entityData.get(end == 0 ? FRONT_COUPLED : REAR_COUPLED);
    }

    private void syncCoupler(int end, Entity linked) {
        // The dumper opens both knuckles while reserving their original pairing on disk.
        // The reservation holds both halves still and allows the clamps to release after a reload.
        boolean open = linked == null || rotaryStation != null || linked instanceof TrainVehicle car && car.rotaryStation != null;
        entityData.set(end == 0 ? FRONT_COUPLED : REAR_COUPLED, open ? -1 : linked.getId());
    }

    final Kind kind;
    final @Nullable CoachDeck coachDeck;
    final SimpleContainer cargo;
    final SimpleContainer overflow;
    final SimpleContainer supplies;
    private boolean cargoSummaryDirty = true;
    private final UUID[] links = new UUID[2];
    private BlockPos railRoot;
    private @Nullable BlockPos rotaryStation;
    final @Nullable FluidStacksResourceHandler tank;
    private float previousDumpAngle, dumpAngle;

    private int railRoute = -1;
    private double speed;
    private final @Nullable SleepingBerths sleepingBerths;
    private final @Nullable SecurityCrew securityCrew;
    private double pendingPush;
    private PartMotion leftDoorMotion = new PartMotion(0);
    private PartMotion rightDoorMotion = new PartMotion(0);
    private PartMotion handbrakeMotion = new PartMotion(0);
    private PartMotion boreTireMotion = new PartMotion(0);
    private PartMotion boreCutterMotion = new PartMotion(0);
    private boolean boreCutThisTick;
    private int boreTrackCredit;
    private float boreTurn;
    private float previousBoreTurn;
    private boolean boardFront;
    private final java.util.Map<UUID, Integer> sneakBoarders = new java.util.HashMap<>();
    private boolean working;
    private BallastMode ballastMode = BallastMode.TRACK_ONLY;
    private boolean uphillBallast = true;
    private @Nullable BallastMode netherBallastMode;
    private int netherBallastRemainder;
    private int ballastRemainder;
    private final LinkedHashMap<BlockPos, UUID> recentBallast;
    private @Nullable ConstructionClearing constructionClearing;
    private boolean previousJump;
    private long boardingOrder;
    private long lastAudioTick = Long.MIN_VALUE;
    private long lastMoveTick = Long.MIN_VALUE;
    private long crossingMotionTick = Long.MIN_VALUE;
    private double crossingMotion;
    private final CrossingHorn crossingHorn = new CrossingHorn();
    private long lastRailPoseChangeTick = Long.MIN_VALUE;
    private float flangeLoad;
    private UUID lastMoveLeader;
    private byte controlKeys;
    private int lastControlTick = -100;
    private final VehicleFuel fuel;
    private final @Nullable TenderStock tenderStock;
    private final TreecuttersCrew treecuttersCrew;
    private UUID controlRider;
    private UUID activeDriver;
    private UUID activeStand;
    private long nextMessageTick;
    private Vec3 lastSyncedPosition;
    private long lastSyncedRailMove = Long.MIN_VALUE;

    private static final String RAILCAR_STATE = "TrainmodRailcar";
    private final RailcarType.@Nullable Definition customDefinition;
    private final VehicleHitboxes.@Nullable Shape customShape;
    private final @Nullable RailcarBehavior customBehavior;
    private final Supplier<Item> dropItem;
    private @Nullable CompoundTag customState;
    private final @Nullable WellCargo wellCargo;
    private final @Nullable CabooseFurnace cabooseFurnace;
    private boolean behaviorInLevel;

    TrainVehicle(EntityType<?> type, Level level, Kind kind) {
        this(type, level, kind, null, null, () -> Trainmod.VEHICLE_ITEMS.get(kind).get(), null);
    }

    TrainVehicle(EntityType<?> type, Level level, RailcarType.Definition definition,
                 VehicleHitboxes.Shape shape, Supplier<Item> dropItem,
                 Function<Entity, ? extends RailcarBehavior> behaviorFactory) {
        this(type, level, Kind.CUSTOM, definition, shape, dropItem, behaviorFactory);
    }

    private TrainVehicle(EntityType<?> type, Level level, Kind kind, RailcarType.@Nullable Definition definition,
                         VehicleHitboxes.@Nullable Shape shape, Supplier<Item> dropItem,
                         @Nullable Function<Entity, ? extends RailcarBehavior> behaviorFactory) {
        super(type, level);
        this.kind = kind;
        this.customDefinition = definition;
        this.customShape = shape;
        this.dropItem = dropItem;
        cabooseFurnace = kind == Kind.N6B_CABOOSE && !level.isClientSide() ? new CabooseFurnace(this) : null;
        wellCargo = kind == Kind.WELL_CAR ? new WellCargo() : null;
        tank = kind == Kind.TANK_CAR ? new FluidStacksResourceHandler(1, CargoStation.CAR_TANK_CAPACITY) : null;
        if (kind.overhead()) {
            for (int head = 0; head < 2; head++) {
                float folded = Pantographs.folded(head, kind);
                previousPantograph[head] = folded;
                currentPantograph[head] = folded;
                entityData.set(pantographData(head), folded);
            }
        }
        fuel = switch (kind) {
            case BATTERY_SHUNTER -> new VehicleFuel(VehicleFuel.SHUNTER_BATTERY_CAPACITY, VehicleFuel.SHUNTER_FE_PER_TICK);
            case TUNNEL_BORE -> new VehicleFuel(BORE_FUEL_SLOT);
            default -> new VehicleFuel();
        };
        coachDeck = kind.openCoach() || kind == Kind.SLEEPING_CAR || kind == Kind.SECURITY_CAR ? new CoachDeck(kind) : null;
        trolley = kind == Kind.TROLLEY || roadLocomotive() ? new TrolleyOperation() : null;
        cargo = inventory(kind.cargoSlots());
        overflow = inventory(kind == Kind.TUNNEL_BORE ? 54 : 0);
        supplies = inventory(switch (kind) {
            case TUNNEL_BORE -> VehicleFuel.SUPPLY_SLOTS;
            case TENDER, MODEL_60_TENDER -> TenderStock.slots(kind == Kind.MODEL_60_TENDER);
            case TANK_CAR -> TankCarMenu.PORT_SLOTS;
            case LOCOMOTIVE, BALLAST_CRUSHER -> VehicleFuel.SUPPLY_SLOTS;
            case BATTERY_SHUNTER -> 1;
            default -> 0;
        });
        tenderStock = kind.tender() ? new TenderStock(supplies, kind == Kind.MODEL_60_TENDER) : null;
        treecuttersCrew = kind == Kind.TREECUTTERS_PASSENGER_CAR ? new TreecuttersCrew() : null;
        sleepingBerths = kind == Kind.SLEEPING_CAR ? new SleepingBerths() : null;
        securityCrew = kind == Kind.SECURITY_CAR ? new SecurityCrew() : null;
        catenaryCrew = kind == Kind.CATENARY_CAR ? new CatenaryWorkCar() : null;
        recentBallast = kind == Kind.BALLAST_CAR ? new LinkedHashMap<>() : null;
        customState = definition == null ? null : new CompoundTag();
        customBehavior = behaviorFactory == null ? null : Objects.requireNonNull(behaviorFactory.apply(this));
        if (customBehavior != null && customBehavior.entity() != this) {
            throw new IllegalArgumentException("A railcar behavior must belong to the entity supplied to its factory");
        }
    }

    float stockLength() { return customDefinition == null ? kind.length : customDefinition.length(); }
    float stockWidth() { return customDefinition == null ? kind.width : customDefinition.width(); }
    float stockHeight() {
        return kind == Kind.WELL_CAR ? (float) WellCargo.height(containerLayout(), kind.height) : emptyStockHeight();
    }

    private float emptyStockHeight() { return customDefinition == null ? kind.height : customDefinition.height(); }

    int containerLayout() { return entityData.get(WELL_LAYOUT); }
    List<String> containerLabels() { return entityData.get(WELL_LABELS); }

    WellCargo.@Nullable Load containerAt(int slot) {
        for (var load : WellCargo.loads(containerLayout())) {
            if (slot >= load.slot() && slot < load.slot() + load.length() / 2) return load;
        }
        return null;
    }

    boolean loadContainer(int slot, ItemStack stack) {
        if (wellCargo == null || !wellCargo.insert(slot, stack)) return false;
        syncContainers(wellCargo);
        return true;
    }

    ItemStack unloadContainer(int slot) {
        if (wellCargo == null) return ItemStack.EMPTY;
        var stack = wellCargo.remove(slot);
        if (!stack.isEmpty()) syncContainers(wellCargo);
        return stack;
    }

    private void syncContainers(WellCargo cargo) {
        int layout = cargo.layout();
        entityData.set(WELL_LAYOUT, layout);
        entityData.set(WELL_LABELS, layout == 0 ? List.of() : cargo.stacks().stream().map(ShippingContainer::label).toList());
    }

    private double emptyStockMass() {
        var boxcar = Kind.BOXCAR;
        double volume = (double) stockWidth() * emptyStockHeight() * stockLength();
        return 0.5 + 0.5 * volume / ((double) boxcar.width * boxcar.height * boxcar.length);
    }

    private double cargoMass(ServerLevel level) {
        double mass = (itemLoad(cargo) + itemLoad(overflow) + itemLoad(supplies)) / 27;
        if (tank != null) mass += tank.getAmountAsInt(0) / (double) CargoStation.CAR_TANK_CAPACITY;
        if (wellCargo != null) mass += wellCargo.mass();
        if (customBehavior != null && customState != null) {
            double extra = customBehavior.additionalMass(level, customState);
            if (Double.isFinite(extra) && extra > 0) mass += Math.min(extra, 64);
        }
        return mass;
    }

    private static double itemLoad(SimpleContainer inventory) {
        double load = 0;
        for (var stack : inventory.getItems()) {
            if (!stack.isEmpty()) load += (double) stack.getCount() / stack.getMaxStackSize();
        }
        return load;
    }

    double stockMass(ServerLevel level) { return emptyStockMass() + cargoMass(level); }

    private static double tractionMassFactor(ServerLevel level, List<Member> members) {
        double emptyMass = 0;
        double cargoMass = 0;
        for (var member : members) {
            emptyMass += member.vehicle.emptyStockMass();
            cargoMass += member.vehicle.cargoMass(level);
        }
        return emptyMass / (emptyMass + cargoMass);
    }

    private double axle(boolean front) {
        double offset = front ? VehicleModels.frontAxle(kind) : VehicleModels.rearAxle(kind);
        return customDefinition == null ? offset : offset * stockLength() / kind.length;
    }

    VehicleHitboxes.Shape hitboxes() {
        if (customShape == null) {
            var shape = VehicleHitboxes.of(kind);
            if (kind != Kind.WELL_CAR || containerLayout() == 0) return shape;
            var body = new ArrayList<>(shape.body());
            for (var load : WellCargo.loads(containerLayout())) body.add(load.bounds());
            return new VehicleHitboxes.Shape(body, shape.envelope().minmax(loadingGauge()), shape.controls());
        }
        if (customBehavior == null) return customShape;
        var body = customBehavior.bodyHitboxes(customShape.body());
        return body == customShape.body() ? customShape
            : new VehicleHitboxes.Shape(List.copyOf(body), customShape.envelope(), customShape.controls());
    }

    @Override
    public Entity entity() { return this; }

    @Nullable CompoundTag customState() { return customState; }

    static java.util.Optional<CompoundTag> savedItemState(ItemStack stack) {
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag().getCompound(RAILCAR_STATE);
    }

    private void prepareCustomState(ServerLevel level) {
        if (customBehavior != null && customState != null) customBehavior.beforeSave(level, customState);
    }
    @Nullable RailcarBehavior customBehavior() { return customBehavior; }

    String rosterKind() {
        return customDefinition == null ? kind.id() : net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(getType()).toString();
    }

    void loadRailcarItemData(ItemStack stack) {
        if (customState != null) {
            customState = savedItemState(stack).orElseGet(CompoundTag::new);
        }
    }

    float wheelPhase(float partial) {
        return net.minecraft.util.Mth.rotLerp(partial, previousWheelPhase, wheelPhase);
    }

    int headlight() { return entityData.get(HEADLIGHT); }

    boolean treecuttersActive() { return entityData.get(TREECUTTERS_LANTERN); }

    int craneKits() { return entityData.get(CRANE_KITS); }

    boolean bridgeEngineerActive() { return entityData.get(BRIDGE_ENGINEER_ACTIVE); }

    boolean craneEnabled() { return entityData.get(CRANE_ENABLED); }

    boolean catenaryLive() { return entityData.get(CATENARY_LIVE); }

    void cranePlaced(boolean right) {
        long tick = level().getGameTime() + 1;
        entityData.set(CRANE_PLACEMENT, right ? tick : -tick);
    }

    float craneSwing(float partial) {
        long placement = entityData.get(CRANE_PLACEMENT);
        if (placement == 0) return 0;
        float age = level().getGameTime() + 1 - Math.abs(placement) + partial;
        if (age < 0 || age >= 20) return 0;
        return Math.copySign((float) Math.sin(Math.PI * age / 20), placement);
    }

    private void setTreecuttersActive(boolean active) {
        entityData.set(TREECUTTERS_LANTERN, active);
        if (!active) treecuttersCrew.reset();
    }

    boolean hornActive() { return (entityData.get(AUDIO) & TrainControls.HORN) != 0; }

    boolean crossingHornActive() { return entityData.get(CROSSING_HORN); }

    boolean bellActive() { return (entityData.get(AUDIO) & TrainControls.BELL) != 0; }

    float flangeLoad() { return entityData.get(FLANGE_LOAD) / 100f; }

    private void setAudio(boolean horn, boolean bell) {
        entityData.set(AUDIO, (byte) ((horn ? TrainControls.HORN : 0) | (bell ? TrainControls.BELL : 0)));
    }

    float gravelFill() {
        if (kind == Kind.BALLAST_CAR) return entityData.get(BALLAST_FILL) / 100f;
        FreightLoad freight = freightLoad();
        return freight.bulk() == FreightLoad.Bulk.GRAVEL ? freight.fillPercent() / 100f : 0;
    }

    FreightLoad freightLoad() { return entityData.get(FREIGHT); }

    CargoSummary cargoSummary() { return entityData.get(CARGO_SUMMARY); }

    Optional<RailcarIdentity> railcarIdentity() { return entityData.get(RAILCAR_IDENTITY); }

    void setRailcarIdentity(RailcarIdentity identity) {
        entityData.set(RAILCAR_IDENTITY, Optional.of(identity));
    }

    boolean doorOpen(boolean left) { return (entityData.get(DOORS) & (left ? 1 : 2)) != 0; }

    boolean handbrakeApplied() { return entityData.get(HANDBRAKE); }

    private boolean heldOnTrack() { return handbrakeApplied() || rotaryStation != null || Turntable.holds(this); }

    boolean stationaryForTransfer(ServerLevel level) {
        return speed == 0 && lastMoveTick < level.getGameTime() - 1;
    }

    @Nullable TenderStock tenderStock() { return tenderStock; }

    Vec3 tenderFillPoint() {
        return currentFrame(position()).world(new Vec3(0, stockHeight(), stockLength() * .22));
    }

    boolean beginRotary(ServerLevel level, BlockPos station) {
        var members = consist(level);
        if (rotaryStation != null || isVehicle() || members == null || members.stream().anyMatch(member ->
            !member.vehicle.stationaryForTransfer(level) || member.vehicle.rotaryStation != null)) return false;
        rotaryStation = station.immutable();
        syncRotaryCouplers(level);
        return true;
    }

    boolean rotaryAt(BlockPos station) { return station.equals(rotaryStation); }

    void endRotary(ServerLevel level) {
        rotaryStation = null;
        setDumpAngle(0);
        syncRotaryCouplers(level);
    }

    private void syncRotaryCouplers(ServerLevel level) {
        for (int end = 0; end < links.length; end++) {
            if (links[end] == null) continue;
            var linked = level.getEntity(links[end]);
            syncCoupler(end, linked);
            if (linked instanceof TrainVehicle car) {
                int otherEnd = car.linkedEnd(getUUID());
                if (otherEnd >= 0) car.syncCoupler(otherEnd, this);
            }
        }
    }

    void setDumpAngle(float angle) { entityData.set(DUMP_ANGLE, angle); }

    float dumpAngle(float partial) { return net.minecraft.util.Mth.lerp(partial, previousDumpAngle, dumpAngle); }

    private void useTank(Player player, InteractionHand hand) {
        var contents = ItemAccess.forPlayerInteraction(player, hand).getCapability(Capabilities.Fluid.ITEM);
        if (contents == null) return;
        if (ResourceHandlerUtil.moveFirst(contents, tank, fluid -> true, 1000, null) == null) {
            ResourceHandlerUtil.moveFirst(tank, contents, fluid -> true, 1000, null);
        }
        player.sendOverlayMessage(Component.translatable("message.trainmod.tank_contents",
            tank.getAmountAsInt(0) == 0 ? Component.translatable("menu.trainmod.cargo_empty") : tank.getResource(0).getHoverName(),
            tank.getAmountAsInt(0), CargoStation.CAR_TANK_CAPACITY));
    }

    private void transferTankContainers() {
        var items = VanillaContainerWrapper.of(supplies);
        var input = ItemAccess.forHandlerIndexStrict(items, TankCarMenu.INTO_TANK).getCapability(Capabilities.Fluid.ITEM);
        var output = ItemAccess.forHandlerIndexStrict(items, TankCarMenu.INTO_CONTAINER).getCapability(Capabilities.Fluid.ITEM);
        ResourceHandlerUtil.moveFirst(input, tank, fluid -> true, CargoStation.CAR_TANK_CAPACITY, null);
        ResourceHandlerUtil.moveFirst(tank, output, fluid -> true, CargoStation.CAR_TANK_CAPACITY, null);
    }

    float doorProgress(boolean left, float partial) {
        return (float) (left ? leftDoorMotion : rightDoorMotion).at(level().getGameTime() + (double) partial);
    }

    float handbrakeAngle(float partial) {
        return (float) handbrakeMotion.at(level().getGameTime() + (double) partial);
    }

    float boreTireExtension(float partial) {
        return (float) boreTireMotion.at(level().getGameTime() + (double) partial);
    }

    boolean boreCutting() { return entityData.get(BORE_CUTTING); }

    boolean clearsFallingBlocks() {
        return kind == Kind.TUNNEL_BORE && isAlive() && working && fuel.hasDiesel(supplies)
            && getControllingPassenger() instanceof ServerPlayer;
    }

    void markBoreCut() { boreCutThisTick = true; }

    float boreCutterExtension(float partial) {
        return (float) boreCutterMotion.at(level().getGameTime() + (double) partial);
    }

    float boreTurn(float partial) {
        return net.minecraft.util.Mth.rotLerp(partial, previousBoreTurn, boreTurn);
    }

    @Override
    public void onSyncedDataUpdated(net.minecraft.network.syncher.EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);
        if (key.equals(WELL_LAYOUT)) {
            setBoundingBox(makeBoundingBox(position()));
        } else if (key.equals(DOORS)) {
            leftDoorMotion = movePart(leftDoorMotion, doorOpen(true) ? 1 : 0);
            rightDoorMotion = movePart(rightDoorMotion, doorOpen(false) ? 1 : 0);
        } else if (key.equals(HANDBRAKE)) {
            handbrakeMotion = movePart(handbrakeMotion, handbrakeApplied() ? 90 : 0);
        } else if (key.equals(BORE_TIRES)) {
            boreTireMotion = movePart(boreTireMotion, entityData.get(BORE_TIRES));
        } else if (key.equals(BORE_CUTTING)) {
            boreCutterMotion = movePart(boreCutterMotion, boreCutting() ? 1 : 0);
        } else if (key.equals(RAILCAR_IDENTITY) && level() instanceof ServerLevel server && server.getEntity(getUUID()) == this) {
            RosterData.get(server.getServer()).record(this);
        }
    }

    private PartMotion movePart(PartMotion motion, double target) {
        // An entity entering the client view starts in its saved pose.
        if (level().isClientSide() && tickCount == 0) return new PartMotion(target);
        motion.moveTo(target, level().getGameTime());
        return motion;
    }

    private void syncCargo() {
        if (kind.showsFreight()) {
            entityData.set(FREIGHT, FreightLoad.from(cargo, kind == Kind.GONDOLA));
        } else if (kind == Kind.BALLAST_CAR) {
            double gravel = cargo.getItems().stream().filter(TrainVehicle::ballastSupply)
                .mapToDouble(stack -> stack.getCount() / (double) stack.getMaxStackSize()).sum();
            entityData.set(BALLAST_FILL, Math.min(100, (int) Math.ceil(gravel * 100 / cargo.getContainerSize())));
        } else if (kind == Kind.CATENARY_CAR) {
            entityData.set(CRANE_KITS, cargo.getItems().stream().filter(CatenaryWorkCar::isPoleKit)
                .mapToInt(ItemStack::getCount).sum());
        }
    }

    private SimpleContainer inventory(int size) {
        return new SimpleContainer(size) {
            @Override
            public void setChanged() {
                super.setChanged();
                if (level().isClientSide()) return;
                cargoSummaryDirty = true;
                if (this == cargo && (kind.showsLoad() || kind == Kind.CATENARY_CAR)) syncCargo();
            }

            @Override
            public ItemStack removeItemNoUpdate(int slot) {
                ItemStack removed = super.removeItemNoUpdate(slot);
                if (!removed.isEmpty()) cargoSummaryDirty = true;
                return removed;
            }

            @Override
            public boolean stillValid(Player player) {
                return isAlive() && player.distanceToSqr(TrainVehicle.this) <= 64;
            }
        };
    }

    BlockPos railRoot() { return railRoot; }

    @Override
    protected Item getDropItem() { return dropItem.get(); }

    private static boolean directPlayerAttack(DamageSource source) {
        return source.getEntity() instanceof Player player && source.getDirectEntity() == player
            && source.is(DamageTypes.PLAYER_ATTACK);
    }

    @Override
    public boolean hurtClient(DamageSource source) { return directPlayerAttack(source); }

    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float damage) {
        return directPlayerAttack(source) && super.hurtServer(level, source, damage);
    }

    @Override
    public void destroy(ServerLevel level, Item dropItem) {
        kill(level);
        if (level.getGameRules().get(GameRules.ENTITY_DROPS)) {
            ItemStack stack = new ItemStack(dropItem);
            stack.set(DataComponents.CUSTOM_NAME, getCustomName());
            if (tank != null && tank.getAmountAsInt(0) != 0) {
                stack.set(Trainmod.TANK_CAR_FLUID.get(), tank.getResource(0).toStack(tank.getAmountAsInt(0)));
            }
            prepareCustomState(level);
            if (customState != null && !customState.isEmpty()) {
                CustomData.update(DataComponents.CUSTOM_DATA, stack, data -> data.put(RAILCAR_STATE, customState.copy()));
            }
            railcarIdentity().ifPresent(identity -> stack.set(Trainmod.RAILCAR_IDENTITY.get(), identity));
            spawnAtLocation(level, stack);
        }
    }

    @Override
    public boolean isPickable() { return isAlive(); }

    @Override
    public boolean canBeCollidedWith(Entity other) { return isAlive(); }

    @Override
    public boolean shouldRiderSit() { return kind != Kind.SECURITY_CAR && super.shouldRiderSit(); }

    @Override
    protected boolean canAddPassenger(Entity passenger) {
        if (securityCrew != null) return passenger instanceof SecurityGuard guard && securityCrew.contains(guard);
        if (trolley != null && passenger instanceof RailwayCrew)
            return passenger.getType() == Trainmod.CONDUCTOR.get() && trolleyDriver() == null
                && (!roadLocomotive() || getPassengers().isEmpty());
        if (passenger instanceof Player player && level() instanceof ServerLevel server) {
            if (roadLocomotive() && trolleyAutomatic()) return false;
            var service = automaticTrolley(server);
            if (service != null && service.trolley.passengerService() && !ticketBoarding && !hasGoldenRide(player) && !service.trolley.authorizedRider(player.getUUID())) return false;
            if (kind == Kind.TROLLEY) return service != null ? entityData.get(REAR_SEAT) < 0 : getPassengers().size() < 2;
        }
        if (treecuttersCrew != null) return passenger instanceof TreecuttersWorker && getPassengers().isEmpty();
        return passenger instanceof Player && (hasDriverSeat() && getPassengers().isEmpty()
            || kind.passengerCar() && getPassengers().size() < 2);
    }

    @Override
    public LivingEntity getControllingPassenger() {
        if (kind == Kind.TROLLEY) {
            if (ticketedConsist() || trolleyAutomatic()) return null;
            return getPassengers().stream().filter(entity -> entity instanceof Player && entity.getId() == entityData.get(FRONT_SEAT))
                .map(Player.class::cast).findFirst().orElse(null);
        }
        return !trolleyAutomatic() && hasDriverSeat() && getFirstPassenger() instanceof Player player ? player : null;
    }

    private boolean hasDriverSeat() {
        return kind.powered && !kind.tenderDriven() || kind == Kind.TENDER;
    }

    @Override
    protected boolean isLocalClientAuthoritative() { return false; }

    @Override
    public boolean isClientAuthoritative() { return false; }

    @Override
    protected InterpolationHandler createInterpolationHandler() {
        return level().isClientSide() ? new TrainInterpolation(this) : InterpolationHandler.NO_OP;
    }

    @Override
    public void updateDataBeforeSync() {
        Vec3 current = position();
        Vec3 displacement = lastSyncedPosition == null ? Vec3.ZERO : current.subtract(lastSyncedPosition);
        lastSyncedPosition = current;
        // Publish each car's actual travel, including cars whose movement is driven by another vehicle.
        double trackingLimit = lastMoveTick != lastSyncedRailMove ? P5a.TOP_SPEED + 0.14 : 0.4;
        lastSyncedRailMove = lastMoveTick;
        setDeltaMovement(displacement.lengthSqr() <= trackingLimit * trackingLimit ? displacement : Vec3.ZERO);
        if (level() instanceof ServerLevel server) {
            entityData.set(FLANGE_LOAD, displacement.lengthSqr() > 1e-6 ? (byte) Math.round(flangeLoad * 100) : (byte) 0);
            entityData.set(FUEL_LEVELS, fuelLevels(server));
            if (cargoSummaryDirty) {
                entityData.set(CARGO_SUMMARY, CargoSummary.from(cargo, overflow, supplies));
                cargoSummaryDirty = false;
            }
        }
    }

    List<FuelGauges.Gauge> fuelGauges() { return FuelGauges.gauges(kind, entityData.get(FUEL_LEVELS)); }

    private int fuelLevels(ServerLevel level) {
        return switch (kind) {
            case LOCOMOTIVE -> FuelGauges.pair(fuel.dieselPercent(supplies), speedStep);
            case TUNNEL_BORE -> fuel.dieselPercent(supplies);
            case STEAM_LOCOMOTIVE, MODEL_60 -> {
                var tender = kind.tenderDriven() ? tender(level, true) : null;
                if (tender == null) tender = tender(level, false);
                var stock = tender == null ? null : tender.tenderStock;
                yield FuelGauges.pair(fuel.waterPercent(stock), fuel.coalPercent(stock));
            }
            case TENDER, MODEL_60_TENDER -> {
                var engine = directSteamEngine(level);
                var steamFuel = engine == null ? fuel : engine.fuel;
                yield FuelGauges.pair(steamFuel.waterPercent(tenderStock), steamFuel.coalPercent(tenderStock));
            }
            case ELECTRIC_SHUNTER -> fuel.chargePercent();
            case PRR_P5A -> speedStep;
            case BATTERY_SHUNTER -> {
                var pack = BatteryPack.slotEnergy(supplies, 0);
                yield pack == null ? fuel.chargePercent() : FuelGauges.pair(fuel.chargePercent(),
                    VehicleFuel.percent(pack.getAmountAsLong(), pack.getCapacityAsLong()));
            }
            default -> 0;
        };
    }

    @Override
    public void recreateFromPacket(ClientboundAddEntityPacket packet) {
        super.recreateFromPacket(packet);
        lerpMotion(packet.getMovement());
    }

    @Override
    public void lerpMotion(Vec3 movement) {
        super.lerpMotion(movement);
        if (getInterpolation() instanceof TrainInterpolation interpolation) interpolation.setVelocity(movement);
    }

    @Override
    public void snapTo(double x, double y, double z, float yaw, float pitch) {
        getInterpolation().cancel();
        super.snapTo(x, y, z, yaw, pitch);
    }

    @Override
    protected Vec3 getPassengerAttachmentPoint(Entity passenger, net.minecraft.world.entity.EntityDimensions dimensions,
                                               float partialTick) {
        if (kind == Kind.SECURITY_CAR && passenger instanceof SecurityGuard guard) {
            return currentFrame(position()).world(SecurityGuard.post(guard.front())).subtract(position());
        }
        if (kind.passengerCar()) {
            boolean front = entityData.get(FRONT_SEAT) == passenger.getId();
            double height = kind.openCoach() ? VehicleModels.COACH_SEAT_TOP / 16 : 0.37;
            if (trolley != null && passenger instanceof RailwayCrew conductor) {
                // The seated humanoid's hips sit 12 model pixels above its ride origin.
                height -= CONDUCTOR_HIP_HEIGHT * conductor.getScale();
            }
            return facing().scale(stockLength() * (front ? VehicleModels.PASSENGER_SEAT_OFFSET
                : -VehicleModels.PASSENGER_SEAT_OFFSET)).add(0, height, 0);
        }
        if (roadLocomotive() && passenger instanceof RailwayCrew conductor) {
            var seat = roadConductorSeat().add(0, -CONDUCTOR_HIP_HEIGHT * conductor.getScale(), 0);
            return currentFrame(position()).world(seat).subtract(position());
        }
        return switch (kind) {
            case LOCOMOTIVE, ELECTRIC_SHUNTER -> new Vec3(0, 0.55, 0);
            case PRR_P5A -> currentFrame(position()).world(new Vec3(0, 0.56, 1.42)).subtract(position());
            case BATTERY_SHUNTER -> currentFrame(position()).world(VehicleModels.batteryShunterSeat()).subtract(position());
            case TUNNEL_BORE -> facing().scale(VehicleModels.BORE_OPERATOR_Z).add(0, VehicleModels.BORE_OPERATOR_Y, 0);
            case MODEL_60 -> currentFrame(position()).world(Model60.SEAT).subtract(position());
            case TENDER -> facing().scale(-0.24).add(0, 1.0, 0);
            case TREECUTTERS_PASSENGER_CAR -> new Vec3(0, 0.37, 0);
            case CATENARY_CAR -> facing().scale(stockLength() * 0.34)
                .add(SwitchLayout.lateral(facing()).scale(VehicleModels.cranePivot(kind).x))
                .add(0, VehicleModels.DECK_HEIGHT, 0);
            default -> facing().scale(-0.65).add(0, 0.68, 0);
        };
    }

    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        if (passenger instanceof Player player && level() instanceof ServerLevel level) {
            var platform = platformDismount(level, player);
            if (platform != null) return platform;
            if (kind == Kind.TUNNEL_BORE) return boreDismount(level, player);
        }
        if (kind.openCoach() || sleepingBerths != null || securityCrew != null || kind == Kind.BATTERY_SHUNTER
            || kind == Kind.MODEL_60 || kind == Kind.MODEL_60_TENDER || kind == Kind.PRR_P5A) {
            Vec3 forward = facing();
            Vec3 across = SwitchLayout.lateral(forward);
            double seatOffset = kind.openCoach() ? stockLength() * VehicleModels.PASSENGER_SEAT_OFFSET
                : kind == Kind.PRR_P5A ? 1.42 : 0;
            double along = Math.clamp(passenger.position().subtract(position()).dot(forward), -seatOffset, seatOffset);
            Vec3 center = position().add(forward.scale(along));
            BlockPos left = BlockPos.containing(center.add(across));
            BlockPos right = BlockPos.containing(center.subtract(across));
            for (int y : new int[]{1, 0, -1}) {
                for (var side : new BlockPos[]{left, right}) {
                    var spot = DismountHelper.findSafeDismountLocation(passenger.getType(), level(),
                        side.atY(blockPosition().getY() + y), true);
                    if (spot != null) return spot;
                }
            }
        }
        if (treecuttersCrew != null && passenger instanceof TreecuttersWorker) {
            Vec3 side = SwitchLayout.lateral(facing()).scale((stockWidth() + passenger.getBbWidth()) / 2 + 0.25);
            for (Vec3 offset : List.of(side, side.reverse())) {
                Vec3 at = position().add(offset);
                if (level().isLoaded(BlockPos.containing(at))
                    && level().noCollision(passenger, passenger.getBoundingBox().move(at.subtract(passenger.position())))) {
                    return at;
                }
            }
        }
        return super.getDismountLocationForPassenger(passenger);
    }

    private Vec3 boreDismount(ServerLevel level, Player player) {
        Vec3 forward = facing();
        Vec3 side = SwitchLayout.lateral(forward).scale(1.05);
        Vec3 cab = position().add(forward.scale(VehicleModels.BORE_OPERATOR_Z));
        Vec3 behind = position().subtract(forward.scale(stockLength() / 2 + 0.8));
        var standing = player.getLocalBoundsForPose(Pose.STANDING);
        for (Vec3 exit : List.of(cab.add(side), cab.subtract(side), behind, behind.add(side), behind.subtract(side))) {
            BlockPos column = BlockPos.containing(exit);
            if (!level.isLoaded(column)) continue;
            for (int dy : new int[]{0, -1, 1, -2}) {
                var spot = DismountHelper.findSafeDismountLocation(player.getType(), level, column.above(dy), true);
                if (spot != null && level.noCollision(player, standing.move(spot))) return spot;
            }
        }
        // If the exit is blocked, keep the player at cab height instead of placing them on the roof.
        return player.position();
    }

    private @Nullable Vec3 platformDismount(ServerLevel level, Player player) {
        double reach = 2.5;
        double halfLength = stockLength() / 2.0, halfWidth = stockWidth() / 2.0;
        var footprint = new AABB(-halfWidth, 0, -halfLength, halfWidth, 0, halfLength);
        var frame = currentFrame(position());
        var search = frame.worldBounds(footprint).inflate(reach, 1.25, reach);
        var playerBounds = player.getLocalBoundsForPose(Pose.STANDING);
        Vec3 nearest = null;
        double bestDistance = reach * reach;
        double bestToRider = Double.POSITIVE_INFINITY;
        for (var cell : BlockPos.betweenClosed(BlockPos.containing(search.minX, search.minY, search.minZ),
            BlockPos.containing(search.maxX, search.maxY, search.maxZ))) {
            if (!level.isLoaded(cell)) continue;
            var state = level.getBlockState(cell);
            if (!StationFurniture.isPlatform(state)) continue;
            double height = state.getCollisionShape(level, cell).max(Direction.Axis.Y);
            var feetCell = height >= 1 ? cell.above() : cell;
            var spot = DismountHelper.findSafeDismountLocation(player.getType(), level, feetCell, true);
            if (spot == null || spot.y != cell.getY() + height) continue;
            double distance = footprint.distanceToSqr(frame.local(spot));
            double toRider = spot.distanceToSqr(player.position());
            if (distance > bestDistance + 1e-7
                || Math.abs(distance - bestDistance) <= 1e-7 && toRider >= bestToRider
                || !level.noCollision(player, playerBounds.move(spot))) continue;
            nearest = spot;
            bestDistance = distance;
            bestToRider = toRider;
        }
        return nearest;
    }

    @Override
    protected void addPassenger(Entity passenger) {
        super.addPassenger(passenger);
        if (!level().isClientSide() && hasDriverSeat()) boardingOrder = BOARDING_ORDER.incrementAndGet();
        if (!level().isClientSide() && kind.passengerCar()) {
            boolean front = trolley != null && (passenger.entityTags().contains(CREW_TAG) || ticketedConsist() || trolleyAutomatic())
                ? passenger.entityTags().contains(CREW_TAG)
                : entityData.get(FRONT_SEAT) < 0 && (boardFront || entityData.get(REAR_SEAT) >= 0);
            entityData.set(front ? FRONT_SEAT : REAR_SEAT, passenger.getId());
        }
    }

    @Override
    protected void removePassenger(Entity passenger) {
        boolean wasDriver = getControllingPassenger() == passenger;
        super.removePassenger(passenger);
        sneakBoarders.remove(passenger.getUUID());
        if (passenger instanceof Player && level() instanceof ServerLevel level) {
            goldenRiders.remove(passenger.getUUID());
            var service = automaticTrolley(level);
            if (service != null) service.trolley.leave(passenger.getUUID());
        }
        if (!level().isClientSide() && hasDriverSeat() && (trolley == null || wasDriver)) {
            controlKeys = 0;
            controlRider = null;
            lastControlTick = -100;
        }
        if (!level().isClientSide() && kind.passengerCar()) {
            if (entityData.get(FRONT_SEAT) == passenger.getId()) entityData.set(FRONT_SEAT, -1);
            if (entityData.get(REAR_SEAT) == passenger.getId()) entityData.set(REAR_SEAT, -1);
        }
    }

    private VehicleHitboxes.Component clickedControl(Player player, VehicleHitboxes.Frame frame, Vec3 click) {
        // The client picks against the rendered pose. Allow a little room for movement before the packet arrives.
        for (var target : hitboxes().controls()) {
            var here = VehicleHitboxes.bounds(this, target, 0);
            var recent = VehicleHitboxes.bounds(this, target, -2);
            if (here.minmax(recent).inflate(0.035).contains(click)) return target.component();
        }
        Vec3 eye = frame.local(player.getEyePosition());
        Vec3 ray = click.subtract(eye);
        if (ray.lengthSqr() < 1e-8 || ray.length() > player.entityInteractionRange()) return null;
        var hit = VehicleHitboxes.pick(this, eye, eye.add(ray.normalize().scale(player.entityInteractionRange())));
        return hit == null ? null : hit.component();
    }

    VehicleHitboxes.Frame renderFrame(float partial) {
        return new VehicleHitboxes.Frame(getPosition(partial), net.minecraft.util.Mth.rotLerp(partial, yRotO, getYRot()),
            net.minecraft.util.Mth.lerp(partial, xRotO, getXRot()), renderBank(partial));
    }

    VehicleHitboxes.Frame currentFrame(Vec3 position) {
        return new VehicleHitboxes.Frame(position, getYRot(), getXRot(), entityData.get(BANK));
    }

    @Override
    public InteractionResult interact(Player player, InteractionHand hand, Vec3 hit) {
        if (!(level() instanceof ServerLevel level)) {
            return InteractionResult.SUCCESS;
        }
        if (rotaryStation != null) return InteractionResult.SUCCESS;
        ItemStack held = player.getItemInHand(hand);
        if (held.is(Trainmod.GOLDEN_TICKET.get())) {
            boardWithGoldenTicket(level, player);
            return InteractionResult.SUCCESS;
        }
        if (RosterItem.heldBy(player)) {
            if (player instanceof ServerPlayer server) RosterMenu.open(server, this);
            return InteractionResult.SUCCESS;
        }
        if (held.is(Trainmod.TIMETABLE.get()) && player instanceof ServerPlayer server) {
            var saved = held.get(Trainmod.TIMETABLE_ROUTE.get());
            if (saved == null || saved.stops().isEmpty()) {
                var coach = timetableCoach(level, automaticTrolley(level));
                var route = coach == null ? null : coach.trolley.installedRoute();
                if (route == null) Timetable.ensureNamed(level, held);
                else held.set(Trainmod.TIMETABLE_ROUTE.get(), route);
                message(server, route == null ? "timetable_missing" : "timetable_copied");
                return InteractionResult.SUCCESS;
            }
            if (trolley != null) {
                RailwayConsole.start(server, this, hand);
                return InteractionResult.SUCCESS;
            }
        }
        boolean secondary = player.isSecondaryUseActive();
        var frame = currentFrame(position());
        Vec3 local = frame.local(position().add(hit));
        var control = secondary && kind.passengerCar() ? null : clickedControl(player, frame, local);
        if (kind == Kind.WELL_CAR && held.is(Trainmod.CRANE_CONTROL.get()) && player instanceof ServerPlayer server) {
            ContainerCrane.Control.car(level, server, held, this, local);
            return InteractionResult.SUCCESS;
        }
        int clickedEnd = control == null ? -1 : control.couplerEnd();
        var crew = trolley != null && control == null ? trolleyDriver() : null;
        if (roadLocomotive() && held.is(Trainmod.FREIGHT_SCHEDULE.get()) && player instanceof ServerPlayer server) {
            RailwayConsole.installFreight(server, this, hand);
        } else if (roadLocomotive() && held.is(Items.CLOCK) && player instanceof ServerPlayer server) {
            RailwayConsole.roadService(server, this);
        } else if ((kind.powered || kind == Kind.TENDER) && held.is(Items.COMPASS) && player instanceof ServerPlayer server) {
            TrainVehicle engine = kind == Kind.TENDER ? directSteamEngine(level) : this;
            if (engine != null) RailwayConsole.destination(server, engine);
        } else if (held.is(Trainmod.COUPLER.get())) {
            int end = clickedEnd >= 0 ? clickedEnd : local.z >= 0 ? 0 : 1;
            couple(level, player, held, end, clickedEnd >= 0, clickedEnd >= 0 || Math.abs(local.z) >= stockLength() * 0.24);
        } else if (secondary && openInventory(player, held, local.z)) {
            return InteractionResult.SUCCESS;
        } else if (kind == Kind.BATTERY_SHUNTER) {
            if (boardDriver(player, secondary)) message(player, "drive_controls");
        } else if (kind == Kind.TENDER && control == VehicleHitboxes.Component.TENDER_SEAT) {
            boardTender(level, player, secondary);
        } else if (!secondary && clickedEnd >= 0 && links[clickedEnd] != null) {
            releaseCoupler(level, player, clickedEnd);
        } else if (sleepingBerths != null && control == null && player instanceof ServerPlayer server) {
            sleepingBerths.use(this, server, local.y >= SleepingBerths.UPPER_RAIL_HEIGHT);
        } else if (securityCrew != null && control == null && player instanceof ServerPlayer server) {
            securityCrew.toggle(server);
        } else if (kind == Kind.TROLLEY && control == VehicleHitboxes.Component.TROLLEY_LEVER) {
            toggleTrolley(level, player);
        } else if (crew != null && (roadLocomotive()
            ? held.isEmpty() && Math.abs(local.z - roadConductorSeat().z) < 0.55 && local.y >= 0.85
            : Math.abs(local.z - stockLength() * VehicleModels.PASSENGER_SEAT_OFFSET) < 0.40
                && local.y > VehicleModels.COACH_SEAT_TOP / 16 + 0.45)) {
            speakAsDriver(level, player, crew);
        } else if (kind.openCoach() && control == null) {
            boardPassenger(level, player, local.z, secondary);
        } else if (control == VehicleHitboxes.Component.LEFT_DOOR || control == VehicleHitboxes.Component.RIGHT_DOOR) {
            entityData.set(DOORS, entityData.get(DOORS) ^ (control == VehicleHitboxes.Component.LEFT_DOOR ? 1 : 2));
        } else if (control == VehicleHitboxes.Component.TREECUTTERS_LANTERN) {
            boolean active = !treecuttersActive();
            setTreecuttersActive(active);
            message(player, active ? "treecutters_on" : "treecutters_off");
        } else if (control == VehicleHitboxes.Component.CRANE_LEVER && catenaryCrew != null) {
            working = !craneEnabled();
            entityData.set(CRANE_ENABLED, working);
            if (working) craneOwner = player.getUUID();
            else catenaryCrew.stop();
            message(player, working ? "crane_on" : "crane_off");
        } else if (control == VehicleHitboxes.Component.CRAFTING_TABLE) {
            openCraftingMenu(player, ContainerLevelAccess.create(level, blockPosition()));
        } else if (control == VehicleHitboxes.Component.HANDBRAKE) {
            boolean set = !handbrakeApplied();
            entityData.set(HANDBRAKE, set);
            if (set) speed = 0;
            message(player, set ? "brake_set" : "brake_released");
        } else if (cabooseFurnace != null) {
            player.openMenu(new SimpleMenuProvider((id, inv, ignored) -> new CabooseMenu(id, inv, this),
                Component.translatable("menu.trainmod.caboose_storage")));
        } else if (control == null && customBehavior != null && customState != null && isAlive()
            && player instanceof ServerPlayer server
            && server.getEyePosition().closerThan(position().add(hit), server.entityInteractionRange() + 0.25)
            && hitboxes().body().stream().anyMatch(box -> box.inflate(0.125).contains(local))) {
            customBehavior.interact(new RailcarType.Interaction(server, hand, this, local, customState));
        } else if (tank != null) {
            useTank(player, hand);
        } else if (kind == Kind.BALLAST_CAR) {
            toggleBallastWork(player);
        } else if (kind == Kind.BALLAST_CRUSHER) {
            player.openMenu(new SimpleMenuProvider((id, inv, ignored) -> new SupplyMenu(id, inv, supplies, true),
                inventoryTitle(Component.translatable("menu.trainmod.ballast_crusher_fuel"))));
        } else if (kind == Kind.BRIDGE_CAR) {
            working = !working;
            entityData.set(BRIDGE_ENGINEER_ACTIVE, working);
            message(player, working ? "bridge_on" : "bridge_off");
        } else if (kind == Kind.MODEL_60) {
            if (control == VehicleHitboxes.Component.CAB_SEAT) {
                if (boardDriver(player, secondary)) message(player, "drive_controls");
            } else {
                message(player, "model_60_board");
            }
        } else if (kind.tenderDriven()) {
            message(player, "tender_board");
        } else if (kind.powered) {
            if (boardDriver(player, secondary)) {
                message(player, switch (kind) {
                    case TUNNEL_BORE -> working ? "bore_drive_working" : "bore_drive_paused";
                    case LOCOMOTIVE, PRR_P5A -> "throttle_steps";
                    default -> "drive_controls";
                });
            }
        }
        return InteractionResult.SUCCESS;
    }

    boolean workbenchInRange(Player player) {
        return isAlive() && player.level() == level() && player.distanceToSqr(this) <= 64;
    }

    void openCraftingMenu(Player player, ContainerLevelAccess access) {
        player.openMenu(new SimpleMenuProvider((id, inv, ignored) -> new CraftingMenu(id, inv, access) {
            @Override
            public boolean stillValid(Player player) { return workbenchInRange(player); }
        }, Component.translatable("container.crafting")));
    }

    void openCabooseFurnace(Player player) {
        if (cabooseFurnace != null) player.openMenu(cabooseFurnace);
    }

    private boolean openInventory(Player player, ItemStack held, double along) {
        if (tank != null) {
            player.openMenu(new SimpleMenuProvider((id, inv, ignored) -> new TankCarMenu(id, inv, supplies, tank),
                inventoryTitle(getDisplayName())));
        } else if (tenderStock != null) {
            openTenderMenu(player, tenderStock);
        } else if (kind == Kind.LOCOMOTIVE) {
            openStockMenu(player);
        } else if (kind == Kind.BATTERY_SHUNTER) {
            player.openMenu(new SimpleMenuProvider((id, inv, ignored) -> new BatteryShunterMenu(id, inv, supplies,
                new SimpleContainerData(1) {
                    @Override
                    public int get(int index) { return fuel.chargePercent(); }
                }), getDisplayName()));
        } else if (kind == Kind.BALLAST_CAR) {
            player.openMenu(new SimpleMenuProvider((id, inv, ignored) -> new BallastRegulatorMenu(id, inv, cargo, this),
                railcarIdentity().<Component>map(RailcarIdentity::label).orElseGet(this::getDisplayName)));
        } else if (kind == Kind.TUNNEL_BORE && held.is(Items.CHEST)) {
            boolean rear = along < 0;
            player.openMenu(cargoMenu(rear ? overflow : cargo,
                inventoryTitle(Component.translatable(rear ? "menu.trainmod.bore_2" : "menu.trainmod.bore_1"))));
        } else if (kind == Kind.TUNNEL_BORE) {
            player.openMenu(new SimpleMenuProvider((id, inv, ignored) -> new SupplyMenu(id, inv, supplies, false),
                inventoryTitle(Component.translatable("menu.trainmod.supplies"))));
        } else if (kind.freight() || kind == Kind.CATENARY_CAR || kind == Kind.BRIDGE_CAR || kind == Kind.BALLAST_CRUSHER) {
            player.openMenu(cargoMenu(cargo, inventoryTitle(getDisplayName())));
        } else {
            return false;
        }
        return true;
    }

    static void boardOnAttack(net.neoforged.neoforge.event.entity.player.AttackEntityEvent event) {
        var player = event.getEntity();
        if (!player.isSecondaryUseActive() || player.isSpectator() || !(event.getTarget() instanceof TrainVehicle car)
            || !car.isAlive() || !car.kind.passengerCar() && !car.hasDriverSeat()) return;
        event.setCanceled(true);
        if (!(player.level() instanceof ServerLevel level) || car.rotaryStation != null) return;
        if (car.kind == Kind.TENDER) {
            car.boardTender(level, player, true);
        } else if (car.kind.passengerCar()) {
            var eye = player.getEyePosition();
            var end = eye.add(player.getLookAngle().scale(player.entityInteractionRange()));
            var hit = car.getBoundingBox().clip(eye, end).orElse(eye);
            car.boardPassenger(level, player, car.currentFrame(car.position()).local(hit).z, true);
        } else if (car.boardDriver(player, true)) {
            car.message(player, "drive_controls");
        }
    }

    private void boardPassenger(ServerLevel level, Player player, double along, boolean sneaking) {
        var service = automaticTrolley(level);
        boardFront = along >= 0;
        if (service != null && service.trolley.passengerService()) {
            if (!service.trolleyRunning()) {
                player.sendOverlayMessage(Component.literal(service.trolley.status().isBlank()
                    ? "Service ended. Set the cab lever to manual to prepare another run." : service.trolley.status()));
                return;
            }
            boardFront = kind != Kind.TROLLEY && along >= 0;
            service.trolley.board(level, service, this, player);
            if (sneaking && player.getVehicle() == this) sneakBoarders.put(player.getUUID(), tickCount + 3);
            return;
        }
        if (kind == Kind.TROLLEY && entityData.get(boardFront ? FRONT_SEAT : REAR_SEAT) >= 0) {
            message(player, "passenger_car_full");
            return;
        }
        if (!boardDriver(player, sneaking) && kind == Kind.OPEN_PASSENGER_CAR) message(player, "passenger_car_full");
    }

    private void boardTender(ServerLevel level, Player player, boolean sneaking) {
        TrainVehicle engine = directSteamEngine(level);
        if (engine != null && !engine.kind.tenderDriven()) {
            message(player, "model_60_board");
            return;
        }
        message(player, !boardDriver(player, sneaking) ? "tender_seat_unavailable"
            : engine == null ? "tender_not_coupled" : "drive_controls");
    }

    private boolean boardDriver(Player player, boolean sneaking) {
        player.setShiftKeyDown(false);
        if (player.startRiding(this)) {
            if (sneaking) sneakBoarders.put(player.getUUID(), tickCount + 3);
            return true;
        }
        player.setShiftKeyDown(sneaking);
        return false;
    }

    private void keepSneakBoardersSeated() {
        if (sneakBoarders.isEmpty()) return;
        for (var passenger : getPassengers()) {
            if (!(passenger instanceof ServerPlayer rider)) continue;
            var grace = sneakBoarders.get(rider.getUUID());
            if (grace == null) continue;
            if (tickCount > grace && !rider.getLastClientInput().shift() && !rider.isShiftKeyDown()) {
                sneakBoarders.remove(rider.getUUID());
            } else {
                rider.setShiftKeyDown(false);
            }
        }
    }

    private void openStockMenu(Player player) {
        player.openMenu(new SimpleMenuProvider((id, inv, ignored) -> new Rs3Menu(id, inv, supplies, this),
            inventoryTitle(Component.translatable("menu.trainmod.locomotive"))));
    }

    private void openTenderMenu(Player player, TenderStock stock) {
        boolean large = kind == Kind.MODEL_60_TENDER;
        player.openMenu(new SimpleMenuProvider((id, inv, ignored) -> new TenderMenu(id, inv, supplies, large, new DataSlot() {
            @Override
            public int get() { return stock.waterTenths(); }

            @Override
            public void set(int value) {}
        }), inventoryTitle(Component.translatable("menu.trainmod.tender"))));
    }

    private Component inventoryTitle(Component title) {
        return railcarIdentity().<Component>map(identity ->
            Component.translatable("menu.trainmod.identified_car", identity.label(), title)).orElse(title);
    }

    private static MenuProvider cargoMenu(SimpleContainer cargo, Component title) {
        int rows = cargo.getContainerSize() / 9;
        var menuType = switch (rows) {
            case 3 -> MenuType.GENERIC_9x3;
            case 4 -> MenuType.GENERIC_9x4;
            case 6 -> MenuType.GENERIC_9x6;
            default -> throw new IllegalArgumentException("Unsupported cargo rows: " + rows);
        };
        return new SimpleMenuProvider((id, playerInventory, player) -> new ChestMenu(menuType, id, playerInventory, cargo, rows), title);
    }

    @Override
    public void tick() {
        super.tick();
        if (level().isClientSide()) {
            previousDumpAngle = dumpAngle;
            dumpAngle = entityData.get(DUMP_ANGLE);
            for (int head = 0; kind.overhead() && head < 2; head++) {
                previousPantograph[head] = currentPantograph[head];
                currentPantograph[head] = entityData.get(pantographData(head));
            }
            previousWheelPhase = wheelPhase;
            wheelPhase = entityData.get(WHEEL_PHASE);
            if (kind == Kind.TUNNEL_BORE) {
                previousBoreTurn = boreTurn;
                if (boreCutting()) boreTurn = net.minecraft.util.Mth.wrapDegrees(boreTurn + BoreCutter.TURN_PER_TICK);
            }
            previousBank = currentBank;
            currentBank = net.minecraft.util.Mth.lerp(0.5f, currentBank, entityData.get(BANK));
            setBoundingBox(makeBoundingBox(position()));
            return;
        }
        if (getHurtTime() > 0) {
            setHurtTime(getHurtTime() - 1);
        }
        if (getDamage() > 0) {
            setDamage(getDamage() - 1);
        }
        if (level() instanceof ServerLevel level) {
            if (cabooseFurnace != null) cabooseFurnace.tick(level);
            if (rotaryStation != null && level.isLoaded(rotaryStation)
                && (!(level.getBlockEntity(rotaryStation) instanceof CargoStation.Machine machine) || !machine.holds(getUUID()))) {
                endRotary(level);
            }
            if (kind == Kind.MODEL_60_TENDER && isVehicle()) ejectPassengers();
            if (tenderStock != null) tenderStock.fillFromBucket();
            if (tank != null && (tickCount & 3) == 0 && !supplies.isEmpty()) transferTankContainers();
            keepSneakBoardersSeated();
            if ((tickCount & 7) == 0) {
                for (int end = 0; end < links.length; end++) {
                    if (links[end] != null) syncCoupler(end, level.getEntity(links[end]));
                }
            }
            var legacy = trolley == null ? null : trolleyDriver();
            if (legacy != null && legacy.getType() == net.minecraft.world.entity.EntityTypes.VILLAGER) {
                var name = legacy.getCustomName();
                legacy.discard();
                var conductor = spawnConductor(level, this);
                if (conductor != null && name != null) conductor.setCustomName(name);
            }
            updatePassengerService(level);
            if (kind.powered) {
                boreCutThisTick = false;
                if (kind.overhead()) {
                    float change = (playerAboard() || trolleyAutomatic() || kind == Kind.TROLLEY && ticketedConsist()) ? 0.16f : -0.16f;
                    pantographsRaised = Math.clamp(pantographsRaised + change, 0, 1);
                }
                if (!trolleyAutomatic() && roadLocomotive()) seatAssignedConductor(level);
                if (trolleyAutomatic()) driveTrolley(level);
                else if (trolley == null || !ticketedConsist()) driveIfSelected(level);
                entityData.set(CROSSING_HORN, crossingHorn.sounding(level.getGameTime()));
                if (kind == Kind.TUNNEL_BORE) entityData.set(BORE_CUTTING, boreCutThisTick && speed > 0);
                if (kind == Kind.LOCOMOTIVE) {
                    long started = dieselServiceStarted();
                    if (!trolleyRunning()) entityData.set(DIESEL_SERVICE_STARTED, -1L);
                    else if (started < 0) entityData.set(DIESEL_SERVICE_STARTED, level.getGameTime());
                }
                if (kind.overhead()) {
                    updatePantographs(level);
                    if (kind == Kind.ELECTRIC_SHUNTER && playerAboard() && fuel.canCharge()) CatenaryPower.queueCharge(level, this);
                } else if (kind == Kind.BATTERY_SHUNTER && fuel.canCharge()) {
                    CatenaryPower.queueCharge(level, this);
                }
            } else {
                roll(level);
            }
            if (treecuttersActive()) tickTreecutters(level);
            if (catenaryCrew != null) {
                var position = cursor();
                if ((tickCount & 3) == 0) entityData.set(CATENARY_LIVE, CatenaryPower.liveAt(level, position));
                if (craneEnabled()) {
                    var actor = craneOwner == null ? null : level.getServer().getPlayerList().getPlayer(craneOwner);
                    catenaryCrew.tick(level, this, position, actor == null ? FakePlayerFactory.getMinecraft(level) : actor);
                }
            }
            if (kind == Kind.BALLAST_CAR && working && ((tickCount + getId()) & 3) == 0) recheckBallast(level);
            if (kind == Kind.BALLAST_CRUSHER && BallastCrusher.scheduled(level.getGameTime() + getId())
                && fuel.hasDiesel(supplies)) BallastCrusher.process(level, this, fuel);
            if (sleepingBerths != null) sleepingBerths.tick(this);
            if (securityCrew != null) securityCrew.tick(level, this);
            if (sortsCargo() && Math.floorMod(level.getGameTime() + getId(), 20) == 0) sortTrainCargo(level);
        }
        if (speed == 0 && railRoot != null && (tickCount & 7) == 0) {
            var rail = cursor();
            refreshBank(rail);
            if (kind == Kind.TUNNEL_BORE && rail != null) refreshBoreTires(rail);
        }
        if (customBehavior != null && customState != null && isAlive() && level() instanceof ServerLevel server) {
            customBehavior.serverTick(server, customState);
        }
    }

    private void tickTreecutters(ServerLevel level) {
        List<Member> train = consist(level);
        Engineer engineer = train == null ? null : selectEngineer(level, train);
        var actor = engineer == null ? net.neoforged.neoforge.common.util.FakePlayerFactory.getMinecraft(level) : engineer.rider;
        treecuttersCrew.tick(level, this, actor);
    }

    private boolean sortsCargo() {
        return isAlive() && (treecuttersActive()
            || working && (kind == Kind.TUNNEL_BORE || kind == Kind.BALLAST_CAR || kind == Kind.BRIDGE_CAR));
    }

    boolean maintenanceActive() { return sortsCargo() || isAlive() && kind == Kind.CATENARY_CAR && craneEnabled(); }

    private void sortTrainCargo(ServerLevel level) {
        var train = loadedTrain(level).stream().filter(TrainVehicle::isAlive).distinct().toList();
        if (train.stream().noneMatch(car -> car.sortsCargo() && car.getUUID().compareTo(getUUID()) < 0)) {
            TrainCargoSorter.sort(train);
        }
    }

    @Override
    public void push(double x, double y, double z) {
        if (!kind.powered && !handbrakeApplied() && !level().isClientSide()) {
            pendingPush = Math.clamp(pendingPush + facing().dot(new Vec3(x, 0, z)), -0.10, 0.10);
        }
    }

    private void roll(ServerLevel level) {
        if (railRoot == null) return;
        var members = consist(level);
        if (members == null || rollOwner(members) != this) {
            speed = 0;
            return;
        }

        double gravity = 0;
        double push = 0;
        double playerImpulse = 0;
        ServerPlayer pusher = null;
        double slowdown = 0;
        double totalMass = 0;
        boolean braked = false;
        for (Member member : members) {
            TrainVehicle car = member.vehicle;
            var position = car.cursor();
            if (position == null) {
                speed = 0;
                return;
            }
            double mass = car.stockMass(level);
            totalMass += mass;
            gravity -= position.tangent().y * member.movement * mass;
            var walking = car.walkingPush(level);
            double impulse = walking.impulse * member.movement;
            push += car.pendingPush * member.movement + impulse;
            if (Math.abs(impulse) > Math.abs(playerImpulse)) {
                playerImpulse = impulse;
                pusher = walking.player;
            }
            car.pendingPush = 0;
            slowdown += (car.isVehicle() ? 0.997 : 0.96) * mass;
            braked |= car.heldOnTrack();
        }
        if (braked) {
            speed = 0;
            return;
        }
        // Gravity in blocks per tick squared, resolved along the rail and weighted by each car's mass.
        double rollLimit = 0.33 * SPEED_MULTIPLIER;
        speed = Math.clamp((speed * slowdown + gravity * (9.80665 / 400)) / totalMass
            + Math.clamp(push, -0.10, 0.10) / totalMass, -rollLimit, rollLimit);
        if (Math.abs(speed) < 0.001) {
            speed = 0;
        } else {
            if (pusher != null && playerImpulse * speed > 0) {
                var issue = buildBridgeAhead(level, pusher, members);
                if (issue != null) {
                    stop(pusher, issue.message());
                    return;
                }
            }
            moveConsist(level, null, members, Set.of());
        }
    }

    private static @Nullable TrainVehicle rollOwner(List<Member> members) {
        TrainVehicle owner = members.getFirst().vehicle;
        for (var member : members) {
            var car = member.vehicle;
            if (car.kind.powered) return null;
            if (car.getUUID().compareTo(owner.getUUID()) < 0) owner = car;
        }
        return owner;
    }

    private WalkingPush walkingPush(ServerLevel level) {
        double impulse = 0;
        double strongest = 0;
        ServerPlayer pusher = null;
        Vec3 forward = facing();
        for (ServerPlayer player : level.getEntitiesOfClass(ServerPlayer.class, getBoundingBox().inflate(0.16))) {
            if (player.isPassenger() || player.isSpectator() || (coachDeck != null && coachDeck.supports(this, player))) continue;
            double movement = player.getKnownMovement().dot(forward);
            var input = player.getLastClientInput();
            if (Math.abs(movement) < 0.01 && input.forward() != input.backward()) {
                movement = player.getViewVector(1).dot(forward) * (input.forward() ? 0.10 : -0.10);
            }
            double side = player.position().subtract(position()).dot(forward);
            if (side * movement >= 0) continue;
            impulse += movement * 0.12;
            if (Math.abs(movement) > strongest) {
                strongest = Math.abs(movement);
                pusher = player;
            }
        }
        return new WalkingPush(impulse, pusher);
    }

    void receiveControls(ServerPlayer player, byte keys) {
        if (getControllingPassenger() != player) return;
        if ((keys & TrainControls.DESTINATION) != 0 && (controlKeys & TrainControls.DESTINATION) == 0
            && level() instanceof ServerLevel server) {
            var engine = kind == Kind.TENDER ? directSteamEngine(server) : this;
            if (engine != null) RailwayConsole.destination(player, engine);
        }
        ServerLevel level = player.level();
        TrainVehicle engine = kind == Kind.TENDER ? directSteamEngine(level) : this;
        if (engine == null || engine.controlStand(level) != this) return;
        if ((keys & TrainControls.BELL) != 0
            && (!player.getUUID().equals(controlRider) || (controlKeys & TrainControls.BELL) == 0)) {
            engine.toggleTrainBell(level);
        }
        if (kind.steppedThrottle()) {
            int previous = player.getUUID().equals(controlRider) ? controlKeys : 0;
            boolean lower = (keys & TrainControls.SPEED_DOWN) != 0;
            boolean raise = (keys & TrainControls.SPEED_UP) != 0;
            if (lower != raise && (previous & (lower ? TrainControls.SPEED_DOWN : TrainControls.SPEED_UP)) == 0) {
                speedStep = Math.clamp(speedStep + (raise ? 1 : -1), 0, TrainControls.SPEED_STEPS);
                entityData.set(FUEL_LEVELS, fuelLevels(level));
            }
        }
        controlRider = player.getUUID();
        controlKeys = keys;
        lastControlTick = tickCount;
    }


    boolean roadLocomotive() { return kind == Kind.PRR_P5A || kind == Kind.LOCOMOTIVE; }

    private Vec3 roadConductorSeat() { return kind == Kind.PRR_P5A ? P5A_CONDUCTOR_SEAT : RS3_CONDUCTOR_SEAT; }

    boolean trolleyAutomatic() { return trolley != null && trolley.automatic(); }

    boolean inAutomaticService(ServerLevel level) { return automaticTrolley(level) != null; }

    String serviceName() { return trolley == null ? "" : trolley.serviceName(); }

    void installService(FreightSchedule.Route route) {
        if (!roadLocomotive()) return;
        trolley.install(route);
        seatInstalledConductor();
    }

    boolean trolleyRunning() { return trolley != null && trolley.running(); }

    long dieselServiceStarted() { return entityData.get(DIESEL_SERVICE_STARTED); }

    String trolleyDriverStatus() { return trolley == null ? "" : trolley.driverStatus(); }

    boolean ticketedConsist() { return entityData.get(TICKETED); }

    String timetableName() { return entityData.get(TIMETABLE_NAME); }

    Optional<Component> nextTimetableStop() { return entityData.get(TIMETABLE_NEXT_STOP); }

    void installService(Timetable.Route route, int first) {
        if (trolley == null) return;
        route = route.named();
        if (kind == Kind.TROLLEY && level() instanceof ServerLevel server) {
            for (var car : loadedTrain(server)) {
                if (car.kind == Kind.TROLLEY) car.trolley.install(route, first);
            }
        } else {
            trolley.install(route, first);
        }
        if (roadLocomotive()) seatInstalledConductor();
    }

    Timetable.@Nullable Route installedTimetable() {
        return trolley == null ? null : trolley.installedRoute();
    }

    void shareTimetableProgress(ServerLevel level, Timetable.Route route, int next) {
        if (kind != Kind.TROLLEY) return;
        for (var car : loadedTrain(level)) {
            if (car != this && car.kind == Kind.TROLLEY) car.trolley.followTimetableProgress(route, next);
        }
    }

    @Nullable TrolleyOperation stoppedTimetableService() {
        return trolleyRunning() && trolley.passengerService() && speed == 0 && !heldOnTrack() ? trolley : null;
    }

    boolean backingIntoSidingFor(ServerLevel level, UUID opponent) {
        return trolleyRunning() && trolley.backingIntoSidingFor(level, this, opponent);
    }

    RailNetwork.@Nullable Position serviceEnd(ServerLevel level, int direction) {
        var train = consist(level);
        if (train == null) return null;
        if (roadLocomotive()) return automaticLead(train, direction);
        var opposite = train.getLast();
        return direction > 0 ? cursor()
            : opposite.vehicle != this && opposite.vehicle.kind == Kind.TROLLEY && opposite.movement < 0
                ? opposite.vehicle.cursor() : null;
    }

    private void seatInstalledConductor() {
        if (!(level() instanceof ServerLevel level) || !trolley.crewAssigned()) return;
        if (getFirstPassenger() instanceof Player rider) rider.stopRiding();
        seatAssignedConductor(level);
    }

    boolean hasAssignedRoadCrew() { return roadLocomotive() && trolley.crewAssigned(); }

    private void seatAssignedConductor(ServerLevel level) {
        if (hasAssignedRoadCrew() && getPassengers().isEmpty() && isAlive()) placeCrew(level, this, null);
    }

    private @Nullable TrainVehicle timetableCoach(ServerLevel level, @Nullable TrainVehicle active) {
        if (active != null) return active;
        if (trolley != null && !trolley.serviceName().isEmpty()) return this;
        if (links[0] == null && links[1] == null) return null;
        for (var car : loadedTrain(level)) {
            if (car.trolley != null && !car.trolley.serviceName().isEmpty()) return car;
        }
        return null;
    }

    void setDestination(@Nullable UUID destination) {
        if (level() instanceof ServerLevel level) TrafficControl.get(level).cancelCabApproach(level, this);
        this.destination = destination;
        trackDestination = null;
        pendingSignals = Set.of();
        pendingPoints = Set.of();
        cabSurveyChunks.clear();
        nextRouteRequest = 0;
        lastRouteDirection = 0;
    }

    void setTrackDestination(RailRouting.TrackDestination destination) {
        setDestination(null);
        trackDestination = destination;
    }

    double trafficSpeed() { return speed; }

    double crossingSpeed(long tick) {
        return crossingMotionTick >= tick - 1 ? crossingMotion : 0;
    }

    private @Nullable TrainVehicle automaticTrolley(ServerLevel level) {
        if (trolleyAutomatic()) return this;
        if (links[0] == null && links[1] == null) return null;
        return loadedTrain(level).stream().filter(TrainVehicle::trolleyAutomatic).findFirst().orElse(null);
    }

    void toggleTrolley(ServerLevel level, Player player) {
        var service = automaticTrolley(level);
        if (Math.abs(service == null ? speed : service.speed) > 0.001) {
            player.sendOverlayMessage(Component.literal("Stop the train before changing modes"));
            return;
        }
        if (service != null) {
            service.releaseServiceCrew(level, player);
        } else {
            if (roadLocomotive() && (!consistLoaded(level) || loadedTrain(level).stream().anyMatch(car ->
                car != this && car.kind.powered || Math.abs(car.speed) > 0.001))) {
                player.sendOverlayMessage(Component.literal("Automatic service needs a stopped train with one locomotive"));
                return;
            }
            boolean started = trolley.start(level, this);
            if (started && roadLocomotive()) seatAssignedConductor(level);
            player.sendOverlayMessage(Component.literal(started ? "Automatic service started" : "Install a timetable or freight schedule first"));
        }
    }

    void releaseServiceCrew(ServerLevel level, Player player) {
        if (Math.abs(speed) > 0.001) {
            player.sendOverlayMessage(Component.literal("Stop the train before changing modes"));
            return;
        }
        boolean wasAutomatic = trolley.automatic();
        trolley.switchToManual(level, this);
        var crewCars = wasAutomatic ? loadedTrain(level) : List.of(this);
        for (var car : crewCars) {
            car.entityData.set(TICKETED, false);
            var driver = car.trolleyDriver();
            if (driver != null) driver.discard();
        }
        player.sendOverlayMessage(Component.literal("Manual driving"));
    }

    private void updatePassengerService(ServerLevel level) {
        if (!kind.passengerCar() && (tickCount % 5 != 0
            || !(roadLocomotive() || kind.freight() || kind == Kind.TANK_CAR || kind == Kind.WELL_CAR))) return;
        var service = automaticTrolley(level);
        if (tickCount % 5 == 0) updateTimetableDisplay(level, service);
        if (!kind.passengerCar()) return;
        entityData.set(TICKETED, service != null && service.trolley.passengerService());
        if (service == null || !service.trolley.passengerService()) return;
        for (var passenger : List.copyOf(getPassengers())) {
            if (passenger instanceof Player player && !hasGoldenRide(player)
                && !service.trolley.authorizedRider(player.getUUID())) player.stopRiding();
        }
        if (coachDeck != null) coachDeck.enforceTickets(this);
    }

    private void updateTimetableDisplay(ServerLevel level, @Nullable TrainVehicle service) {
        var coach = timetableCoach(level, service);
        entityData.set(TIMETABLE_NAME, coach == null ? "" : coach.trolley.serviceName());
        var next = coach == null ? null : coach.trolley.nextScheduledStop();
        var station = next == null ? null : StationDestinations.get(level).cabById(next);
        String freight = service == null ? "" : service.trolley.freightDestination(level);
        entityData.set(TIMETABLE_NEXT_STOP, !freight.isEmpty() ? Optional.of(Component.literal(freight))
            : next == null ? Optional.empty() : Optional.of(station == null
                ? Component.translatable("tooltip.trainmod.timetable_unavailable_stop") : Component.literal(station.name())));
    }

    boolean startTicketedRide(Player player) {
        ticketBoarding = true;
        try {
            return player.startRiding(this);
        } finally {
            ticketBoarding = false;
        }
    }

    boolean hasGoldenRide(Player player) {
        return player.isCreative() && goldenRiders.contains(player.getUUID());
    }

    private void boardWithGoldenTicket(ServerLevel level, Player player) {
        if (!player.isCreative()) {
            message(player, "golden_ticket_creative");
            return;
        }
        boolean sneaking = player.isShiftKeyDown();
        player.setShiftKeyDown(false);
        var cars = loadedTrain(level);
        for (var car : cars) if (car.kind.passengerCar() && car.startGoldenRide(player)) return;
        if (automaticTrolley(level) == null) {
            for (var car : cars) if (!car.kind.passengerCar() && car.hasDriverSeat() && car.startGoldenRide(player)) return;
        }
        player.setShiftKeyDown(sneaking);
        message(player, "golden_ticket_no_seat");
    }

    private boolean startGoldenRide(Player player) {
        boolean alreadyRiding = player.getVehicle() == this;
        if (kind == Kind.TROLLEY && (alreadyRiding ? entityData.get(FRONT_SEAT) == player.getId() : entityData.get(REAR_SEAT) >= 0))
            return false;
        goldenRiders.add(player.getUUID());
        boardFront = false;
        if (alreadyRiding || player.startRiding(this)) return true;
        goldenRiders.remove(player.getUUID());
        return false;
    }

    private @Nullable Entity trolleyDriver() {
        return getPassengers().stream().filter(passenger -> passenger.entityTags().contains(CREW_TAG)).findFirst().orElse(null);
    }

    static void interactWithTrolleyDriver(net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.EntityInteract event) {
        var driver = event.getTarget();
        // The client knows the conductor's type and mount, but does not receive its server entity tags.
        if (driver.getType() == Trainmod.CONDUCTOR.get() && driver.getVehicle() instanceof TrainVehicle car && car.trolley != null) {
            if (event.getHand() == InteractionHand.MAIN_HAND && car.level() instanceof ServerLevel level) {
                car.speakAsDriver(level, event.getEntity(), driver);
            }
            event.setCancellationResult(InteractionResult.SUCCESS);
            event.setCanceled(true);
        }
    }

    private void speakAsDriver(ServerLevel level, Player player, Entity driver) {
        if (driver != trolleyDriver()) return;
        var service = automaticTrolley(level);
        if (service == null && roadLocomotive() && trolley.crewAssigned()) service = this;
        if (service != null) player.sendSystemMessage(driver.getName().copy().append(": " + service.trolley.driverStatus()));
    }

    private void fitTrolleyDriver(RailwayCrew driver) {
        var scale = driver.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.SCALE);
        if (scale != null && scale.getBaseValue() != 0.75) scale.setBaseValue(0.75);
        if (!driver.hasCustomName()) driver.setCustomName(Component.literal(CREW_NAMES.get(Math.floorMod(getUUID().hashCode(), CREW_NAMES.size()))));
    }

    private void driveTrolley(ServerLevel level) {
        if (roadLocomotive()) seatAssignedConductor(level);
        var train = consist(level);
        var engine = cursor();
        if (train == null || engine == null) {
            trolley.held("Waiting for the complete train");
            speed = 0;
            return;
        }
        var last = train.getLast();
        TrainVehicle opposite = kind == Kind.TROLLEY && last.vehicle != this
            && last.vehicle.kind == Kind.TROLLEY && last.movement < 0 ? last.vehicle : null;
        var front = roadLocomotive() ? automaticLead(train, 1) : engine;
        var rear = roadLocomotive() ? automaticLead(train, -1) : opposite == null ? null : opposite.cursor();
        if (front == null || roadLocomotive() && rear == null) {
            trolley.held("Waiting for the train to be on track");
            speed = 0;
            return;
        }
        double length = train.stream().mapToDouble(member -> member.vehicle.stockLength()).sum();
        var movement = trolley.movement(level, this, front, rear, length);
        var cab = trolley.reversing() && opposite != null ? opposite : this;
        var driver = trolley.running() ? placeCrew(level, cab, opposite) : cab.trolleyDriver();
        if (train.stream().anyMatch(member -> member.vehicle.heldOnTrack())) {
            if (train.stream().noneMatch(member -> member.vehicle.rotaryStation != null))
                trolley.held("Waiting for a handbrake or turntable to be released");
            speed = 0;
            return;
        }
        double next = movement.nextSpeed(speed, driver != null, tractionMassFactor(level, train));
        if (driver == null) trolley.held("Waiting for a driver");
        boolean drawingPower = next != 0 && driver != null && Math.abs(next) >= Math.abs(speed);
        try (var energy = drawingPower ? Transaction.openRoot() : null) {
            var draw = drawingPower ? cab.traction(level, cab, 1, energy) : null;
            if (drawingPower && draw == null) {
                trolley.held(cab.kind == Kind.LOCOMOTIVE ? "Waiting for diesel fuel" : "Waiting for live overhead power");
                next = movement.nextSpeed(speed, false);
            }
            speed = Math.abs(next) < 1e-5 ? 0 : next;
            if (speed == 0) return;
            int direction = speed < 0 ? -1 : 1;
            var lead = direction < 0 ? rear : front;
            double nose = roadLocomotive() ? train.get(leadingMember(train, direction)).vehicle.stockLength() / 2 : cab.stockLength() / 2;
            if (lead == null || TrafficControl.get(level).wouldPassStop(level, this, lead, Math.abs(speed), nose)) {
                trolley.held("Waiting at Stop");
                speed = 0;
                return;
            }
            if (crossesTrack(level, train, speed, cell -> TrackProtection.signed(level, cell)
                || TrackBlock.unballasted(level.getBlockState(cell)))) {
                trolley.held("Waiting for track to reopen");
                speed = 0;
                return;
            }
            if (moveConsist(level, null, train, Set.of())) {
                if (draw != null) {
                    energy.commit();
                    cab.consumeTraction(level, draw);
                }
                trolley.moved(level, movement);
            } else trolley.held("Waiting for clearance ahead");
        }
    }

    private static RailNetwork.@Nullable Position automaticLead(List<Member> train, int direction) {
        var member = train.get(leadingMember(train, direction));
        var position = member.vehicle.cursor();
        if (position == null || direction * member.movement > 0) return position;
        return new RailNetwork.Position(position.rail(), position.distance(), -position.forward());
    }

    double automaticEndLength(ServerLevel level, int direction) {
        var train = roadLocomotive() ? consist(level) : null;
        return train == null ? stockLength() : train.get(leadingMember(train, direction)).vehicle.stockLength();
    }

    List<RailRouting.Goal> freightGoals(ServerLevel level, RailNetwork.Position spot, TrainVehicle car, int direction) {
        var train = consist(level);
        if (train == null) return List.of();
        double[] offsets = new double[train.size()];
        int carIndex = 0;
        for (int i = 1; i < train.size(); i++) {
            var member = train.get(i);
            var parent = train.get(member.parent);
            double separation = (member.vehicle.stockLength() + parent.vehicle.stockLength()) / 2;
            offsets[i] = offsets[member.parent] + (member.parentEnd == 0 ? 1 : -1) * parent.movement * separation;
            if (member.vehicle == car) carIndex = i;
        }
        var goals = new ArrayList<RailRouting.Goal>();
        double offset = Math.abs(offsets[leadingMember(train, direction)] - offsets[carIndex]);
        for (int heading : new int[]{1, -1}) {
            var start = new RailNetwork.Position(spot.rail(), spot.distance(), heading);
            var at = RailNetwork.advance(level, start, offset);
            if (at != null) goals.add(new RailRouting.Goal(RailRouting.Key.of(at.rail()), at.distance(), at.forward()));
        }
        return goals;
    }

    private @Nullable Entity placeCrew(ServerLevel level, TrainVehicle cab, @Nullable TrainVehicle opposite) {
        var crew = cab.trolleyDriver();
        if (crew == null) {
            var other = cab == this ? opposite : this;
            var waiting = other == null ? null : other.trolleyDriver();
            if (waiting != null) {
                if (waiting.startRiding(cab)) crew = waiting;
                else return null;
            }
        }
        if (crew == null) crew = spawnConductor(level, cab);
        if (crew instanceof RailwayCrew driver) {
            fitTrolleyDriver(driver);
            driver.setYRot(cab.getYRot());
            driver.setYHeadRot(cab.getYRot());
        }
        return crew;
    }

    private @Nullable RailwayCrew spawnConductor(ServerLevel level, TrainVehicle cab) {
        var driver = Trainmod.CONDUCTOR.get().create(level, net.minecraft.world.entity.EntitySpawnReason.TRIGGERED);
        if (driver == null) return null;
        driver.setNoAi(true);
        driver.setPersistenceRequired();
        driver.addTag(CREW_TAG);
        driver.setPos(cab.position());
        fitTrolleyDriver(driver);
        if (driver.startRiding(cab) && level.addFreshEntity(driver)) return driver;
        driver.discard();
        return null;
    }

    private static boolean validTrolleyCoupling(List<Member> first, TrainVehicle a, int endA,
                                                List<Member> second, TrainVehicle b, int endB) {
        var cars = java.util.stream.Stream.concat(first.stream(), second.stream()).map(Member::vehicle).toList();
        long cabs = cars.stream().filter(car -> car.kind == Kind.TROLLEY).count();
        return cabs == 0 || cabs <= 2 && cars.size() - cabs <= 3
            && (a.kind != Kind.TROLLEY || endA == 1) && (b.kind != Kind.TROLLEY || endB == 1)
            && cars.stream().noneMatch(car -> car.kind != Kind.TROLLEY && car.kind.powered);
    }

    Set<BlockPos> occupiedRailRoots() {
        var position = cursor();
        if (position == null) return railRoot == null ? Set.of() : Set.of(railRoot);
        Set<BlockPos> roots = new HashSet<>();
        roots.add(position.rail().root());
        for (int direction : new int[]{-1, 1}) {
            for (double step = 0.25; step < stockLength() / 2 + 0.5; step += 0.25) {
                var sample = RailNetwork.advance(level(), position, step * direction);
                if (sample != null) roots.add(sample.rail().root());
            }
        }
        return roots;
    }

    Set<BlockPos> occupiedConsistRoots(ServerLevel level) {
        Set<BlockPos> result = new HashSet<>();
        for (var car : loadedTrain(level)) result.addAll(car.occupiedRailRoots());
        return result;
    }

    double consistLength(ServerLevel level) {
        return loadedTrain(level).stream().mapToDouble(car -> car.stockLength() + 0.18).sum();
    }

    TrainVehicle trafficEngine(ServerLevel level) {
        return loadedTrain(level).stream().filter(car -> car.kind.powered)
            .min(java.util.Comparator.comparing((TrainVehicle car) -> !(car.trolleyAutomatic() || car.activeDriver != null))
                .thenComparing(TrainVehicle::getUUID)).orElse(this);
    }

    String trafficLabel(ServerLevel level) {
        return trafficEngine(level).trafficDestinationLabel(level);
    }

    String trafficDestinationLabel(ServerLevel level) {
        var freight = trolleyAutomatic() ? trolley.freightDestination(level) : "";
        var stationId = trolleyAutomatic() ? trolley.terminus() : destination;
        var station = stationId == null ? null : trolleyAutomatic()
            ? StationDestinations.get(level).byId(stationId) : StationDestinations.get(level).cabById(stationId);
        var number = railcarIdentity().<Component>map(RailcarIdentity::label).orElseGet(this::getDisplayName);
        String heading = !freight.isEmpty() ? freight : station != null ? station.name()
            : !trolleyAutomatic() && trackDestination != null
                ? "Track at " + trackDestination.cell().toShortString() : "No destination set";
        return number.getString() + " · " + heading;
    }

    boolean approachingSignal(ServerLevel level, TrafficControl.Device signal) {
        if (trolleyAutomatic()) return trolley.approaching(level, signal);
        return pendingSignals.contains(signal.id());
    }

    boolean approachingRail(BlockPos rail) {
        return trolleyAutomatic() ? trolley.approaching(rail) : pendingPoints.contains(rail);
    }

    boolean passedSignal(TrafficControl.Device signal) {
        if (roadLocomotive() && trolleyAutomatic() && level() instanceof ServerLevel level) {
            var train = consist(level);
            if (train != null) {
                var lead = train.get(leadingMember(train, trolley.reversing() ? -1 : 1)).vehicle;
                return lead.passedSignalAtVehicle(signal);
            }
        }
        if (trolleyAutomatic() && trolley.reversing() && level() instanceof ServerLevel server) {
            var opposite = trailingConsist(server).stream().filter(car -> car.kind == Kind.TROLLEY).findFirst().orElse(null);
            if (opposite != null) return opposite.passedSignal(signal);
        }
        return passedSignalAtVehicle(signal);
    }

    private boolean passedSignalAtVehicle(TrafficControl.Device signal) {
        var position = cursor();
        if (position == null || !(level() instanceof ServerLevel server)) return false;
        var physical = RailRouting.physical(server, signal.key());
        if (physical == null) return false;
        int direction = position.tangent().dot(physical.path().tangent(signal.distance()).scale(signal.direction())) > 0 ? 1 : -1;
        int samples = (int) Math.ceil(stockLength() / 0.5);
        for (int i = 0; i <= samples; i++) {
            double offset = stockLength() * i / (2 * samples);
            var nose = RailNetwork.advance(level(), position, offset * direction);
            if (nose == null) continue;
            double boundary = TrafficControl.facingDistance(server, signal, nose.rail(), nose.forward() * direction);
            if (!Double.isNaN(boundary) && (nose.distance() - boundary) * nose.forward() * direction > 0.015) return true;
        }
        return false;
    }

    private void requestTrafficRoute(ServerLevel level, int direction) {
        long now = level.getGameTime();
        if (now < nextRouteRequest && (direction == 0 || direction == lastRouteDirection)) return;
        nextRouteRequest = now + 8;
        pendingSignals = Set.of();
        pendingPoints = Set.of();
        var controller = TrafficControl.get(level);
        var position = cursor();
        if (position == null) return;
        var reverse = new RailNetwork.Position(position.rail(), position.distance(), -position.forward());
        var stop = destination == null ? null : StationDestinations.get(level).cabById(destination);
        var destinationCell = trackDestination != null ? trackDestination.cell() : stop == null ? null : stop.rail();
        if (destinationCell != null && !level.isLoaded(destinationCell)) {
            var chunk = ChunkPos.containing(destinationCell);
            surveyCabRoute(level, chunk, Set.of(chunk.pack()));
            return;
        }
        var goal = trackDestination != null ? trackDestination.goal(level) : stop == null ? null : stop.cabGoal(level);
        if (goal == null) {
            lastRouteDirection = direction;
            if (trackDestination == null && (stop == null || !stop.trackLocation()) && controller.hasSignals())
                pendingSignals = controller.reserveAhead(level, this,
                    RailRouting.lined(level, direction < 0 ? reverse : position, 3 * TrafficControl.DISPATCH_LOOKAHEAD));
            return;
        }
        if (direction == 0) direction = lastRouteDirection;
        if (direction != 0 && lastRouteDirection != 0 && direction != lastRouteDirection)
            controller.cancelCabApproach(level, this);
        var workSite = trackDestination != null ? trackDestination.cell()
            : stop != null && stop.trackLocation() ? null : RailRouting.cell(level, goal);
        var forwardSearch = direction < 0 ? null : RailRouting.searchForCab(level, position, goal, workSite);
        var reverseSearch = direction > 0 ? null : RailRouting.searchForCab(level, reverse, goal, workSite);
        var forwardPath = forwardSearch == null ? null : forwardSearch.path();
        var reversePath = reverseSearch == null ? null : reverseSearch.path();
        boolean backing = reversePath != null && (forwardPath == null || reversePath.length() < forwardPath.length());
        var path = backing ? reversePath : forwardPath;
        lastRouteDirection = path == null ? direction : backing ? -1 : 1;
        if (path == null) {
            Set<Long> missing = new LinkedHashSet<>();
            if (forwardSearch != null) missing.addAll(forwardSearch.unloaded());
            if (reverseSearch != null) missing.addAll(reverseSearch.unloaded());
            surveyCabRoute(level, ChunkPos.containing(goal.rail().root()), missing);
            return;
        }
        if (path.length() < 1e-5) {
            cabSurveyChunks.clear();
            return;
        }
        cabSurveyChunks.forEach(chunk -> TrafficBoardSurvey.loadCabRoute(level, chunk));
        var request = controller.reserveCabRoute(level, this, path);
        pendingSignals = request.signals();
        pendingPoints = request.approaches();
    }

    private void surveyCabRoute(ServerLevel level, ChunkPos goal, Set<Long> missing) {
        missing.stream().map(ChunkPos::unpack)
            .filter(chunk -> !cabSurveyChunks.contains(chunk) && level.getWorldBorder().isWithinBounds(chunk))
            .sorted(java.util.Comparator.comparingInt(chunk -> Math.abs(goal.x() - chunk.x()) + Math.abs(goal.z() - chunk.z())))
            .limit(Math.min(CAB_SURVEY_BATCH, MAX_CAB_SURVEY_CHUNKS - cabSurveyChunks.size()))
            .forEach(cabSurveyChunks::add);
        cabSurveyChunks.forEach(chunk -> TrafficBoardSurvey.loadCabRoute(level, chunk));
    }

    private void driveIfSelected(ServerLevel level) {
        Engineer engineer = engineer(level);
        if (engineer != null) {
            List<Member> train = consist(level);
            if (train == null) {
                stop(engineer.rider, "consist_unavailable");
            } else if (selectEngineer(level, train).engine == this) {
                if (train.stream().anyMatch(member -> member.vehicle.lastMoveTick == level.getGameTime()
                    && !getUUID().equals(member.vehicle.lastMoveLeader))) return;
                if (!engineer.rider.getUUID().equals(activeDriver) || !engineer.stand.getUUID().equals(activeStand)) {
                    activeDriver = engineer.rider.getUUID();
                    activeStand = engineer.stand.getUUID();
                    previousJump = false;
                    nextRouteRequest = 0;
                    lastRouteDirection = 0;
                }
                drive(level, engineer, train);
                return;
            }
        }
        pendingSignals = Set.of();
        pendingPoints = Set.of();
        cabSurveyChunks.clear();
        activeDriver = null;
        activeStand = null;
        speed = 0;
        if (hornActive() && lastAudioTick < level.getGameTime() - 1) setAudio(false, bellActive());
    }

    private Engineer engineer(ServerLevel level) {
        TrainVehicle stand = controlStand(level);
        return stand != null && stand.getControllingPassenger() instanceof ServerPlayer driver
            ? new Engineer(this, stand, driver) : null;
    }

    private TrainVehicle controlStand(ServerLevel level) {
        return kind.tenderDriven() ? tender(level, true) : this;
    }

    private static Engineer selectEngineer(ServerLevel level, List<Member> train) {
        Engineer best = null;
        for (Member member : train) {
            if (!member.vehicle.kind.powered) continue;
            Engineer candidate = member.vehicle.engineer(level);
            if (candidate != null && (best == null || compareEngineers(candidate, best) < 0)) best = candidate;
        }
        return best;
    }

    private static int compareEngineers(Engineer first, Engineer second) {
        int moving = Boolean.compare(Math.abs(second.engine.speed) > 1e-5, Math.abs(first.engine.speed) > 1e-5);
        if (moving != 0) return moving;
        int seats = Long.compare(first.stand.boardingOrder, second.stand.boardingOrder);
        return seats != 0 ? seats : first.rider.getUUID().compareTo(second.rider.getUUID());
    }

    private TrainVehicle directSteamEngine(ServerLevel level) {
        for (UUID id : links) {
            if (id != null && level.getEntity(id) instanceof TrainVehicle other
                && other.kind.steam() && other.linkedEnd(getUUID()) >= 0) return other;
        }
        return null;
    }

    private TrainVehicle tender(ServerLevel level, boolean riderRequired) {
        for (UUID id : links) {
            if (id != null && level.getEntity(id) instanceof TrainVehicle tender && tender.kind.tender()
                && (!riderRequired || tender.getControllingPassenger() instanceof ServerPlayer)
                && tender.directSteamEngine(level) == this) return tender;
        }
        return null;
    }

    private void playTrainSound(ServerLevel level, net.minecraft.sounds.SoundEvent sound, float volume) {
        level.playSound(null, getX(), getY(), getZ(), sound, net.minecraft.sounds.SoundSource.NEUTRAL, volume, 1f);
    }

    private void drive(ServerLevel level, Engineer engineer, List<Member> consist) {
        TrainVehicle stand = engineer.stand;
        ServerPlayer driver = engineer.rider;
        byte keys = driver.getUUID().equals(stand.controlRider) && stand.tickCount - stand.lastControlTick <= 16
            ? stand.controlKeys : 0;
        updateTrainAudio(level, consist, keys);
        boolean work = (keys & TrainControls.WORK) != 0;
        if (kind == Kind.TUNNEL_BORE && work && !previousJump) {
            working = !working;
            message(driver, working ? "bore_on" : "bore_off");
        }
        previousJump = work;
        boolean forward = (keys & TrainControls.FORWARD) != 0;
        boolean reverse = (keys & TrainControls.REVERSE) != 0;
        int orientation = stand != this && linkedEnd(stand.getUUID()) == stand.linkedEnd(getUUID()) ? -1 : 1;
        double throttle = (forward == reverse ? 0 : forward ? 1 : -1) * orientation;
        requestTrafficRoute(level, (int) Math.signum(speed != 0 ? speed : throttle));
        if (kind.steppedThrottle() && speedStep == 0) throttle = 0;
        boolean electric = throttle != 0 && consist.stream().anyMatch(member -> member.vehicle.kind.overhead());
        try (var energy = electric ? Transaction.openRoot() : null) {
            driveWithPower(level, driver, stand, consist, throttle, energy);
        }
    }

    private void driveWithPower(ServerLevel level, ServerPlayer driver, TrainVehicle stand, List<Member> consist,
                                double throttle, Transaction energy) {
        List<Traction> powered = new ArrayList<>();
        if (throttle != 0) {
            for (Member member : consist) {
                if (!member.vehicle.kind.powered) continue;
                Traction draw = member.vehicle.traction(level, member.vehicle == this ? stand : null,
                    throttle * member.movement, energy);
                if (draw != null) powered.add(draw);
            }
        }
        double power = powered.stream().mapToDouble(draw -> Math.abs(draw.power)).max().orElse(0);
        boolean batteryShunter = kind == Kind.BATTERY_SHUNTER;
        boolean symmetric = kind == Kind.LOCOMOTIVE || kind.electricTopSpeed() > 0;
        double maxSpeed = kind.drivenTopSpeed(throttle >= 0);
        if (kind.steppedThrottle()) maxSpeed *= (double) speedStep / TrainControls.SPEED_STEPS;
        double target = Math.copySign(power * maxSpeed, throttle);
        if (target * speed < 0) target = 0;
        double acceleration = switch (kind) {
            case PRR_P5A -> 0.75 * mainlineAcceleration(speed, P5a.ACCELERATION_REFERENCE_SPEED);
            case TROLLEY -> 0.75 * mainlineAcceleration(speed, TROLLEY_ACCELERATION_REFERENCE_SPEED);
            case ELECTRIC_SHUNTER -> 0.009;
            case BATTERY_SHUNTER -> 0.008;
            default -> 0.025;
        };
        acceleration *= tractionMassFactor(level, consist);
        double braking = switch (kind) {
            case PRR_P5A -> 0.014;
            case TROLLEY -> 0.011;
            case ELECTRIC_SHUNTER -> 0.018;
            case BATTERY_SHUNTER -> 0.015;
            default -> 0.04;
        };
        if (symmetric) {
            double step = Math.abs(target) < Math.abs(speed) ? braking : acceleration;
            speed += Math.clamp(target - speed, -step, step);
        } else {
            speed += Math.clamp(target - speed, -braking, acceleration);
        }
        if (Math.abs(speed) < 1e-5) {
            speed = 0;
            if (throttle != 0 && power == 0) {
                if (batteryShunter) stop(driver, "battery_empty");
                else if (kind == Kind.TUNNEL_BORE) stop(driver, "bore_need_diesel");
            }
            return;
        }
        RailNetwork.Position start = cursor();
        if (start == null) {
            stop(driver, "route_unavailable");
            return;
        }
        if (consist.stream().anyMatch(member -> member.vehicle.heldOnTrack())) {
            stop(driver, "brake_holding");
            return;
        }
        if (target * speed > 0) {
            var issue = buildBridgeAhead(level, driver, consist);
            if (issue != null) {
                stop(driver, issue.message());
                return;
            }
        }
        if (kind == Kind.TUNNEL_BORE && working && speed > 0 && fuel.hasDiesel(supplies)) {
            var issue = TrackWork.extendIfNeeded(level, driver, this, start, speed,
                trailingConsist(level).stream().filter(car -> car.kind == Kind.GONDOLA).toList());
            if (issue != null) {
                stop(driver, issue.message());
                return;
            }
        }
        Set<TrainVehicle> steaming = new HashSet<>();
        if (target != 0) {
            for (Traction draw : powered) if (draw.steam != null) steaming.add(draw.engine);
        }
        if (moveConsist(level, driver, consist, steaming) && target != 0) {
            if (energy != null) energy.commit();
            for (Traction draw : powered) draw.engine.consumeTraction(level, draw);
        }
    }

    private TrackWork.@Nullable Issue buildBridgeAhead(ServerLevel level, ServerPlayer operator, List<Member> consist) {
        var bridgeCar = consist.stream().map(Member::vehicle)
            .filter(car -> car.kind == Kind.BRIDGE_CAR && car.working).findFirst().orElse(null);
        if (bridgeCar == null) return null;
        var lead = consist.get(leadingMember(consist, speed));
        for (var member : consist) {
            if (member.vehicle != lead.vehicle) member.vehicle.constructionClearing = null;
        }
        var leadPosition = lead.vehicle.cursor();
        var issue = leadPosition == null ? null
            : BridgeWork.ahead(level, operator, bridgeCar, leadPosition, speed * lead.movement, lead.vehicle.stockLength());
        var site = issue == null ? null : issue.site();
        lead.vehicle.constructionClearing = null;
        if (site != null && issue.key().equals("construction_clear_log")) {
            if (ConnectedLogs.supportsTrack(level, site)) return BridgeWork.obstructed(level, site);
            if (!level.mayInteract(operator, site) || operator.blockActionRestricted(level, site, operator.gameMode())) {
                return TrackWork.at("bore_protected", site);
            }
            if (consist.stream().anyMatch(member -> member.vehicle.treecuttersActive())) {
                lead.vehicle.constructionClearing = new ConstructionClearing(bridgeCar, site);
                return TrackWork.at("construction_wait_treecutters", site);
            }
        }
        return issue;
    }

    @Nullable BlockPos constructionClearing(ServerLevel level) {
        if (constructionClearing == null) return null;
        var order = constructionClearing;
        if (!order.bridgeCar.isAlive() || !order.bridgeCar.working || !loadedTrain(level).contains(order.bridgeCar)
            || !ConnectedLogs.isLog(level, order.pos)) {
            constructionClearing = null;
            return null;
        }
        return order.pos;
    }

    static double mainlineAcceleration(double speed, double referenceSpeed) {
        // Use the original acceleration curve through its reference speed, then keep its final rate.
        double fraction = Math.min(1, Math.abs(speed) / referenceSpeed);
        return referenceSpeed * (0.0067 + 0.0147 * Math.min(1, fraction / 0.24)) * (1 - 0.25 * fraction);
    }

    private void toggleTrainBell(ServerLevel level) {
        List<Member> train = consist(level);
        if (train == null) return;
        Engineer selected = selectEngineer(level, train);
        if (selected == null || selected.engine != this) return;
        boolean bell = !bellActive();
        for (Member member : train) {
            TrainVehicle engine = member.vehicle;
            if (engine.kind.powered) engine.setAudio(engine.hornActive(), bell);
        }
    }

    private void updateTrainAudio(ServerLevel level, List<Member> consist, byte keys) {
        boolean bell = bellActive();
        boolean horn = (keys & TrainControls.HORN) != 0;
        for (Member member : consist) {
            TrainVehicle vehicle = member.vehicle;
            if (!vehicle.kind.powered) continue;
            vehicle.lastAudioTick = level.getGameTime();
            vehicle.setAudio(horn && (vehicle.kind == Kind.LOCOMOTIVE || vehicle.kind == Kind.TROLLEY || vehicle.kind.steam()), bell);
        }
    }

    private Traction traction(ServerLevel level, TrainVehicle stand, double throttle, TransactionContext energy) {
        return switch (kind) {
            case STEAM_LOCOMOTIVE, MODEL_60 -> {
                TrainVehicle tender = stand != null && stand.kind.tender() ? stand : tender(level, false);
                if (tender == null) yield null;
                var output = fuel.steam(throttle, tender.tenderStock);
                yield output.power() == 0 ? null : new Traction(this, tender, output, false, output.power());
            }
            case LOCOMOTIVE, TUNNEL_BORE -> fuel.hasDiesel(supplies) ? new Traction(this, null, null, false, throttle) : null;
            case ELECTRIC_SHUNTER, TROLLEY, PRR_P5A -> {
                lastElectricTractionRequest = level.getGameTime();
                boolean wired = drawFromWire(level, energy);
                yield wired || kind == Kind.ELECTRIC_SHUNTER && fuel.hasCharge() ? new Traction(this, null, null, wired, throttle) : null;
            }
            case BATTERY_SHUNTER -> fuel.hasCharge() ? new Traction(this, null, null, false, throttle) : null;
            default -> null;
        };
    }

    private void consumeTraction(ServerLevel level, Traction draw) {
        switch (kind) {
            case STEAM_LOCOMOTIVE, MODEL_60 -> fuel.burnSteam(draw.tender.tenderStock, draw.steam);
            case LOCOMOTIVE, TUNNEL_BORE -> {
                fuel.burnDiesel(supplies);
                if ((tickCount & 3) == 0) exhaust(level, net.minecraft.core.particles.ParticleTypes.SMOKE,
                    new Vec3(0, 1.18, 0.65));
            }
            case ELECTRIC_SHUNTER, BATTERY_SHUNTER -> {
                if (!draw.wired) fuel.drawCharge();
            }
            default -> {}
        }
    }

    private static net.minecraft.network.syncher.EntityDataAccessor<Float> pantographData(int head) {
        return head == 0 ? PANTOGRAPH_FRONT : PANTOGRAPH_REAR;
    }

    float pantographHeight(int head, float partial) {
        return net.minecraft.util.Mth.lerp(partial, previousPantograph[head], currentPantograph[head]);
    }

    private boolean playerAboard() { return getPassengers().stream().anyMatch(Player.class::isInstance); }

    private void updatePantographs(ServerLevel level) {
        var rail = pantographsRaised > 0 ? cursor() : null;
        var frame = currentFrame(position());
        for (int head = 0; head < 2; head++) {
            var pickup = Pantographs.pickup(level, rail, frame, head, kind);
            entityData.set(pantographData(head), Pantographs.height(head, pantographsRaised, pickup, kind));
        }
    }

    private boolean drawFromWire(ServerLevel level, TransactionContext energy) {
        if (!(playerAboard() || trolley != null && inAutomaticService(level)) || pantographsRaised < 0.90f) return false;
        var rail = cursor();
        var frame = currentFrame(position());
        for (int head = 0; head < 2; head++) {
            var pickup = Pantographs.pickup(level, rail, frame, head, kind);
            if (Pantographs.touches(head, pantographsRaised, pickup, kind) && pickup.draw(level, energy)) return true;
        }
        return false;
    }

    void chargeReserve(ServerLevel level) {
        long now = level.getGameTime();
        if (!isAlive() || !fuel.canCharge()) return;
        boolean parked = speed == 0 && lastMoveTick != now;
        if (kind == Kind.BATTERY_SHUNTER) {
            chargeShunterBattery(level, parked);
            return;
        }
        if (kind != Kind.ELECTRIC_SHUNTER || !parked || lastElectricTractionRequest == now) return;
        try (var energy = Transaction.openRoot()) {
            if (!drawFromWire(level, energy)) return;
            energy.commit();
            fuel.charge();
        }
    }

    private void chargeShunterBattery(ServerLevel level, boolean parked) {
        int limit = Math.min(fuel.batteryRoom(), VehicleFuel.BATTERY_FE_PER_TICK);
        try (var energy = Transaction.openRoot()) {
            int received = parked ? drawFromTrackside(level, energy, limit) : 0;
            if (received < limit) {
                var battery = BatteryPack.slotEnergy(supplies, 0);
                if (battery != null) received += battery.extract(limit - received, energy);
            }
            if (received == 0) return;
            energy.commit();
            fuel.charge(received);
        }
    }

    private int drawFromTrackside(ServerLevel level, TransactionContext energy, int limit) {
        var rail = cursor();
        BlockPos track = rail == null ? null : rail.trackCell();
        if (track == null) return 0;
        int received = 0;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            BlockPos neighbor = track.relative(side);
            if (!level.isLoaded(neighbor)) continue;
            var source = level.getCapability(Capabilities.Energy.BLOCK, neighbor, side.getOpposite());
            if (source == null) continue;
            received += source.extract(limit - received, energy);
            if (received == limit) break;
        }
        return received;
    }

    private void exhaust(ServerLevel level, net.minecraft.core.particles.ParticleOptions particle, Vec3 offset) {
        Vec3 at = currentFrame(position()).world(offset);
        level.sendParticles(particle, at.x, at.y, at.z, 3, 0.05, 0.06, 0.05, 0.018);
    }

    private boolean moveConsist(ServerLevel level, ServerPlayer driver, List<Member> consist, Set<TrainVehicle> steaming) {
        Set<UUID> own = new HashSet<>();
        consist.forEach(member -> own.add(member.vehicle.getUUID()));
        RailNetwork.Position current = cursor();
        if (current == null) {
            stop(driver, "route_unavailable");
            return false;
        }
        double travel = speed;
        String endMessage = kind == Kind.TUNNEL_BORE && speed > 0 && !working ? "bore_enable_work" : "end_of_track";
        List<RailNetwork.Position> targets = travelPositions(level, consist, current, travel);
        boolean reachedEnd = targets == null;
        if (targets == null) {
            double allowed = 0, blockedTravel = 1;
            // Check only on a failing step. Stop at the wheel limit instead of one whole tick short of it.
            for (int i = 0; i < 12; i++) {
                double fraction = (allowed + blockedTravel) / 2;
                var candidate = travelPositions(level, consist, current, travel * fraction);
                if (candidate == null) blockedTravel = fraction;
                else {
                    allowed = fraction;
                    targets = candidate;
                }
            }
            travel *= allowed;
            if (targets == null || Math.abs(travel) < 1e-5) {
                stop(driver, endMessage);
                return false;
            }
        }
        if (!trolleyAutomatic() && crossesTrack(level, consist, travel, cell -> TrackProtection.signed(level, cell)
            && (driver == null || !cell.equals(cabDestinationCell(level))))) {
            stop(driver, "blue_protection");
            return false;
        }
        if (!trolleyAutomatic() && coupleOnImpact(level, consist, targets, own, driver != null)) return true;
        double clearance = trolleyAutomatic() ? AUTOMATIC_TRAIN_CLEARANCE : -0.08;
        int blocked = blockedPosition(level, consist, targets, own, clearance);
        if (blocked < 0 && Math.abs(travel) > MAX_CLEARANCE_STEP) {
            // Check the path between ticks so faster stock cannot skip thin obstructions.
            var midpoint = travelPositions(level, consist, current, travel / 2);
            if (midpoint != null) blocked = blockedPosition(level, consist, midpoint, own, clearance);
        }
        if (blocked >= 0) {
            var car = consist.get(blocked).vehicle;
            stop(driver, Component.translatable("message.trainmod.vehicle_clearance", car.getDisplayName(),
                BlockPos.containing(targets.get(blocked).point()).toShortString()));
            return false;
        }
        if (wearTrack(level, driver, consist, current, travel)) {
            stop(driver, "broken_track");
            return false;
        }
        if (kind.powered) {
            var leading = consist.get(leadingMember(consist, travel));
            var cursor = leading.vehicle.cursor();
            double movement = travel * leading.movement;
            if (cursor != null) crossingHorn.update(level, cursor, movement, leading.vehicle.stockLength() / 2, level.getGameTime());
            if (trolleyAutomatic() && cursor != null && RailNetwork.crossesNewCell(level, cursor, movement,
                cell -> TracksideBoard.marks(level, cell, TracksideBoard.Kind.WHISTLE))) {
                var horn = leading.vehicle.kind.powered ? leading.vehicle : this;
                horn.playTrainSound(level, horn.kind.steam() ? Trainmod.WHISTLE.get() : Trainmod.HORN.get(), 1.8f);
            }
        }
        for (int i = 0; i < consist.size(); i++) {
            TrainVehicle vehicle = consist.get(i).vehicle;
            RailNetwork.Position next = targets.get(i);
            var before = vehicle.kind == Kind.BALLAST_CAR && vehicle.working ? vehicle.cursor() : null;
            double movement = travel * consist.get(i).movement;
            if (vehicle.kind == Kind.TUNNEL_BORE) BoreDrive.pushMobs(level, vehicle, next, movement);
            vehicle.runAlongRail(level, this, next, movement);
            if (vehicle.kind.overhead() && vehicle != this) vehicle.updatePantographs(level);
            vehicle.lastMoveTick = level.getGameTime();
            vehicle.lastMoveLeader = getUUID();
            if (vehicle.kind.steam()) vehicle.turnWheels(level, movement, steaming.contains(vehicle));
            if (vehicle.kind == Kind.LOCOMOTIVE) vehicle.entityData.set(HEADLIGHT, (int) Math.signum(movement));
            if (before != null) {
                var operator = driver != null ? driver : FakePlayerFactory.getMinecraft(level);
                Set<BlockPos> worked = new HashSet<>();
                BlockPos track = before.trackCell();
                if (track != null && worked.add(track)) vehicle.regulatePassedTrack(level, operator, track);
                RailNetwork.crossesNewCell(level, before, movement, cell -> {
                    if (worked.add(cell)) vehicle.regulatePassedTrack(level, operator, cell);
                    return false;
                });
                track = next.trackCell();
                if (track != null && worked.add(track)) vehicle.regulatePassedTrack(level, operator, track);
            }
        }
        if (reachedEnd) stop(driver, endMessage);
        return true;
    }

    private @Nullable BlockPos cabDestinationCell(ServerLevel level) {
        if (trackDestination != null) return trackDestination.cell();
        var stop = destination == null ? null : StationDestinations.get(level).byId(destination);
        return stop == null ? null : RailRouting.cell(level,
            new RailRouting.Goal(new RailRouting.Key(stop.rail(), stop.route()), stop.distance(), 0));
    }

    private static boolean crossesTrack(ServerLevel level, List<Member> consist, double travel, java.util.function.Predicate<BlockPos> condition) {
        for (var member : consist) {
            var current = member.vehicle.cursor();
            if (current == null) continue;
            double movement = travel * member.movement;
            for (double axle : new double[]{member.vehicle.axle(true), member.vehicle.axle(false)}) {
                var wheel = RailNetwork.advance(level, current, axle);
                if (wheel != null && RailNetwork.crossesNewCell(level, wheel, movement, condition)) return true;
            }
        }
        return false;
    }

    private boolean wearTrack(ServerLevel level, ServerPlayer driver, List<Member> consist,
                              RailNetwork.Position current, double travel) {
        if (consist.stream().anyMatch(member -> member.vehicle.kind == Kind.BALLAST_CAR
            && member.vehicle.working && member.vehicle.ballastPortions() > 0)) return false;
        // Roll once when the leading wheel enters a new track block, regardless of the number of cars.
        int leading = leadingMember(consist, travel);
        Member first = consist.get(leading);
        double movement = travel * first.movement;
        var center = leading == 0 ? current : first.vehicle.cursor();
        if (center == null) return false;
        double axle = first.vehicle.axle(movement > 0);
        var wheel = RailNetwork.advance(level, center, axle);
        return wheel != null && RailNetwork.crossesNewCell(level, wheel, movement, cell ->
            TrackBlock.unballasted(level.getBlockState(cell)) && random.nextFloat() < 0.05f
                && TrackWork.damage(level, driver, cell));
    }

    private static int leadingMember(List<Member> consist, double travel) {
        int leading = 0;
        for (int i = 1; i < consist.size(); i++) {
            Member member = consist.get(i);
            int leadingEnd = travel * consist.get(leading).movement > 0 ? 0 : 1;
            if (member.parent == leading && member.parentEnd == leadingEnd) leading = i;
        }
        return leading;
    }

    private List<RailNetwork.Position> travelPositions(ServerLevel level, List<Member> consist,
                                                      RailNetwork.Position current, double travel) {
        var lead = kind == Kind.TUNNEL_BORE ? RailNetwork.advanceBore(level, current, travel)
            : RailNetwork.advance(level, current, travel);
        var targets = plannedPositions(level, consist, lead);
        if (targets == null) return null;
        for (int i = 0; i < consist.size(); i++) {
            Member member = consist.get(i);
            Kind stock = member.vehicle.kind;
            var target = targets.get(i);
            if (stock == Kind.TUNNEL_BORE) {
                if (!BoreDrive.onRearRails(level, target)) return null;
            } else {
                double axle = member.vehicle.axle(travel * member.movement > 0);
                if (RailNetwork.advance(level, target, axle) == null) return null;
            }
        }
        return targets;
    }

    private void turnWheels(ServerLevel level, double distance, boolean steaming) {
        double radius = kind == Kind.MODEL_60 ? Model60.WHEEL_RADIUS : DRIVER_WHEEL_RADIUS;
        double interval = Math.PI * radius / 2;
        long lastBeat = (long) Math.floor(wheelTravel / interval);
        wheelTravel += distance;
        // Five driver revolutions also complete eight pilot-wheel revolutions.
        entityData.set(WHEEL_PHASE, (float) Math.toDegrees(wheelTravel / radius % (10 * Math.PI)));
        if (steaming && lastBeat != (long) Math.floor(wheelTravel / interval)) {
            Vec3 stack = kind == Kind.MODEL_60 ? Model60.STACK : new Vec3(0, 1.43, 0.93);
            exhaust(level, net.minecraft.core.particles.ParticleTypes.WHITE_SMOKE, stack);
            playTrainSound(level, Trainmod.CHUFF.get(), 0.6f);
        }
    }

    static boolean ballastSupply(ItemStack stack) { return ballastSupply(stack.getItem()); }

    static boolean ballastSupply(Item item) {
        return ordinaryBallastSupply(item) || item == Items.COBBLESTONE || item == Items.STONE_BRICKS
            || item == FlyoverWork.CONCRETE.getBlock().asItem() || item == FlyoverWork.GRAY_CONCRETE.getBlock().asItem()
            || item == Items.NETHERRACK
            || item == Trainmod.NETHER_BALLAST.get() || item == Trainmod.CULVERT.asItem();
    }

    static boolean ordinaryBallastSupply(Item item) { return item == Items.GRAVEL || item == Trainmod.BALLAST.asItem(); }

    private boolean activeBallastSupply(ItemStack stack) {
        return ballastMode() == BallastMode.NETHER ? stack.is(Trainmod.NETHER_BALLAST.get()) : ordinaryBallastSupply(stack.getItem());
    }

    BallastMode ballastMode() {
        if (level().dimension() != Level.NETHER) return ballastMode;
        return netherBallastMode != null ? netherBallastMode : BallastMode.NETHER;
    }

    boolean ballastWorking() { return working; }

    boolean uphillBallast() { return uphillBallast; }

    void toggleUphillBallast() { uphillBallast = !uphillBallast; }

    void toggleBallastWork(Player player) {
        working = !working;
        message(player, working ? "ballast_on" : "ballast_off");
    }

    int ballastRemainder() { return ballastMode() == BallastMode.NETHER ? netherBallastRemainder : ballastRemainder; }

    void cycleBallastMode() {
        if (level().dimension() == Level.NETHER) {
            netherBallastMode = ballastMode() == BallastMode.NETHER ? BallastMode.TRACK_ONLY : BallastMode.NETHER;
        } else {
            ballastMode = ballastMode.next();
        }
    }

    private int ballastPortions() {
        return ballastRemainder() + TrackWork.BALLAST_PORTIONS * cargo.getItems().stream()
            .filter(this::activeBallastSupply).mapToInt(ItemStack::getCount).sum();
    }

    private void regulatePassedTrack(ServerLevel level, ServerPlayer operator, BlockPos track) {
        if (ballastMode() != BallastMode.TRACK_ONLY) {
            recentBallast.putLast(track.immutable(), operator instanceof FakePlayer ? null : operator.getUUID());
            if (recentBallast.size() > BALLAST_RECHECK_DISTANCE) recentBallast.pollFirstEntry();
        }
        regulate(level, operator, track.below());
    }

    private void recheckBallast(ServerLevel level) {
        var mode = ballastMode();
        if (recentBallast.isEmpty() || mode == BallastMode.TRACK_ONLY) return;
        // Revisit the same slope after a tree or another obstruction has been removed.
        int checks = Math.min(BALLAST_RECHECK_BATCH, recentBallast.size());
        for (int i = 0; i < checks; i++) {
            var pass = recentBallast.pollFirstEntry();
            BlockPos track = pass.getKey();
            if (distanceToSqr(Vec3.atCenterOf(track)) > BALLAST_RECHECK_DISTANCE * BALLAST_RECHECK_DISTANCE) continue;
            UUID operatorId = pass.getValue();
            recentBallast.putLast(track, operatorId);
            if (!level.isLoaded(track)) continue;
            ServerPlayer operator = operatorId == null ? FakePlayerFactory.getMinecraft(level)
                : level.getPlayerByUUID(operatorId) instanceof ServerPlayer player ? player : null;
            if (operator != null && !operator.isSpectator()) regulate(level, operator, track.below());
        }
    }

    void regulate(ServerLevel level, ServerPlayer driver, BlockPos under) {
        var mode = ballastMode();
        int available = ballastPortions();
        if (available == 0 && mode == BallastMode.TRACK_ONLY) return;
        int used = TrackWork.ballast(level, driver, under, available, mode, workCargo(level), uphillBallast);
        if (used == 0) return;
        int remainder = ballastRemainder();
        int blocks = Math.ceilDiv(used - remainder, TrackWork.BALLAST_PORTIONS);
        remainder += blocks * TrackWork.BALLAST_PORTIONS - used;
        if (mode == BallastMode.NETHER) netherBallastRemainder = remainder;
        else ballastRemainder = remainder;
        for (int slot = 0; blocks > 0 && slot < cargo.getContainerSize(); slot++) {
            if (activeBallastSupply(cargo.getItem(slot))) blocks -= cargo.removeItem(slot, blocks).getCount();
        }
        TrackWork.playBallastSound(level, driver, used < TrackWork.BALLAST_PORTIONS ? under.above() : under);
    }

    private boolean coupleOnImpact(ServerLevel level, List<Member> consist, List<RailNetwork.Position> targets, Set<UUID> own,
                                   boolean driven) {
        Impact impact = null;
        for (int i = 0; i < consist.size(); i++) {
            var member = consist.get(i);
            var incoming = member.vehicle;
            int end = speed * member.movement > 0 ? 0 : 1;
            if (incoming.links[end] != null || incoming.rotaryStation != null) continue;
            var current = incoming.cursor();
            if (current == null) continue;
            var target = targets.get(i);
            Vec3 heading = current.tangent().scale(end == 0 ? 1 : -1);
            AABB nearby = AABB.ofSize(target.point(), 8, 2, 8);
            for (var waiting : level.getEntitiesOfClass(TrainVehicle.class, nearby, car -> !own.contains(car.getUUID()) && car.rotaryStation == null)) {
                var candidate = impact(level, incoming, end, waiting, current, target, heading, consist.size(), driven);
                if (candidate != null && (impact == null || candidate.travel < impact.travel)) impact = candidate;
            }
        }
        if (impact == null) return false;
        var incomingConsist = impact.incoming.consist(level);
        if (incomingConsist == null || !validTrolleyCoupling(incomingConsist, impact.incoming, impact.incomingEnd,
            impact.waitingConsist, impact.waiting, impact.waitingEnd)) return false;
        Set<UUID> both = new HashSet<>(own);
        impact.waitingConsist.forEach(member -> both.add(member.vehicle.getUUID()));
        var positions = plannedPositions(level, incomingConsist, impact.contact);
        if (positions == null || blockedPosition(level, incomingConsist, positions, both) >= 0) return false;
        for (int i = 0; i < incomingConsist.size(); i++) {
            var member = incomingConsist.get(i);
            double movement = Math.max(0, impact.travel) * (impact.incomingEnd == 0 ? 1 : -1) * member.movement;
            member.vehicle.runAlongRail(level, this, positions.get(i), movement);
        }
        impact.incoming.linkPair(level, impact.incomingEnd, impact.waiting, impact.waitingEnd);
        Vec3 joint = impact.incoming.couplerTip(impact.incomingEnd).lerp(impact.waiting.couplerTip(impact.waitingEnd), 0.5);
        for (ServerPlayer player : level.getPlayers(player ->
                player.distanceToSqr(joint) <= COUPLING_NOTICE_RADIUS * COUPLING_NOTICE_RADIUS)) {
            message(player, "coupled");
        }
        for (var group : List.of(incomingConsist, impact.waitingConsist)) {
            for (var member : group) {
                if (!driven || !member.vehicle.kind.powered) member.vehicle.speed = 0;
                member.vehicle.lastMoveTick = level.getGameTime();
                member.vehicle.lastMoveLeader = getUUID();
                member.vehicle.pendingPush = 0;
            }
        }
        return true;
    }

    private Impact impact(ServerLevel level, TrainVehicle incoming, int end, TrainVehicle waiting, RailNetwork.Position from,
                          RailNetwork.Position to, Vec3 heading, int incomingCount, boolean driven) {
        boolean tenderApproach = !driven && incoming.kind.tender() && waiting.kind.steam();
        boolean freightCar = incoming.kind.freight() || incoming.kind == Kind.TANK_CAR || incoming.kind == Kind.WELL_CAR;
        boolean handCoupling = !driven && freightCar && waiting.roadLocomotive() && waiting.stationaryForTransfer(level);
        if (!driven && waiting.kind.powered && !tenderApproach && !handCoupling) return null;
        var fixed = waiting.cursor();
        if (fixed == null) return null;
        Vec3 separation = fixed.point().subtract(from.point());
        if (separation.dot(heading) <= 0) return null;
        int waitingEnd = fixed.tangent().dot(separation) < 0 ? 0 : 1;
        if (waiting.links[waitingEnd] != null) return null;
        var contact = touchCouplers(level, fixed, waiting, waitingEnd, incoming, end == waitingEnd);
        if (contact == null) return null;
        Vec3 approach = contact.point().subtract(from.point());
        double travel = approach.dot(heading);
        double reach = to.point().subtract(from.point()).dot(heading);
        if (travel < -0.085 || travel > reach + 1e-5) return null;
        var probe = RailNetwork.advance(level, from, travel * (end == 0 ? 1 : -1));
        if (probe == null || probe.point().distanceToSqr(contact.point()) > 0.0016) return null;

        var waitingConsist = waiting.consist(level);
        if (waitingConsist == null || waitingConsist.size() + incomingCount > MAX_CONSIST_VEHICLES) return null;
        double waitingSpeed = waitingConsist.stream().mapToDouble(member -> member.vehicle.speed * member.movement).sum();
        double closingSpeed = Math.abs(speed) + (waitingEnd == 0 ? waitingSpeed : -waitingSpeed);
        return closingSpeed > (tenderApproach || handCoupling ? 0 : ONE_MPH)
            ? new Impact(incoming, end, waiting, waitingEnd, contact, waitingConsist, travel) : null;
    }

    private void stop(ServerPlayer driver, String key) {
        stop(driver, Component.translatable("message.trainmod." + key));
    }

    private void stop(ServerPlayer driver, Component reason) {
        speed = 0;
        if (driver != null && tickCount >= nextMessageTick) {
            nextMessageTick = tickCount + 30;
            driver.sendOverlayMessage(reason);
        }
    }

    RailNetwork.Position cursor() {
        if (railRoot == null) return null;
        var rail = RailNetwork.locate(level(), railRoot, position(), facing(), railRoute);
        return kind == Kind.TUNNEL_BORE && rail != null ? BoreDrive.restoreCenter(level(), rail, position()) : rail;
    }

    int detectorAxles() {
        if (customBehavior != null) return Math.clamp(customBehavior.axleCount(), 1, 32);
        return kind == Kind.TUNNEL_BORE ? 4 : VehicleModels.runningAxles(kind).length;
    }

    Vec3 facing() {
        return Vec3.directionFromRotation(0, getYRot());
    }

    private void runAlongRail(ServerLevel level, TrainVehicle leader, RailNetwork.Position next, double movement) {
        var before = cursor();
        moveToRail(next);
        if (before == null || movement == 0) return;
        crossingMotionTick = level.getGameTime();
        crossingMotion = movement;
        TrafficControl.get(level).trainPassedSignals(level, leader, before, movement, stockLength() / 2);
        RailRunningSounds.playImpacts(level, kind, before, next, movement);
        double speed = before.point().distanceTo(next.point());
        flangeLoad = RailRunningSounds.flangeLoad(level, kind, next, speed, entityData.get(BANK));
    }

    void moveToRail(RailNetwork.Position position) {
        flangeLoad = 0;
        var before = coachDeck != null && railRoot != null ? currentFrame(position()) : null;
        railRoot = position.rail().root();
        railRoute = position.rail().route();
        refreshBank(position);
        Vec3 tangent = position.tangent();
        float yaw = (float) Math.toDegrees(Math.atan2(-tangent.x, tangent.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(tangent.y, tangent.horizontalDistance()));
        if (level() instanceof ServerLevel server
            && (!position.point().equals(position()) || yaw != getYRot() || pitch != getXRot())) {
            lastRailPoseChangeTick = server.getGameTime();
        }
        setRot(yaw, pitch);
        setPos(position.point());
        if (coachDeck != null && before != null) coachDeck.carry(this, before);
        if (kind == Kind.TUNNEL_BORE) refreshBoreTires(position);
    }

    private void refreshBoreTires(RailNetwork.Position position) {
        entityData.set(BORE_TIRES, (float) BoreDrive.tireExtension(level(), position));
    }

    private void refreshBank(RailNetwork.Position position) {
        float bank = 0;
        if (position != null && level().getBlockState(position.rail().root()).getBlock() instanceof TrackBlock track
            && track.kind.bankedCurve()) {
            var path = position.rail().path();
            int connections = CurveBanking.connections(level(), position.rail().root(), track.kind, path, CurveBanking.START | CurveBanking.END);
            bank = (float) (CurveBanking.slope(track.kind, path, position.distance(), connections) * position.forward());
        }
        entityData.set(BANK, bank);
    }

    @Override
    protected AABB makeBoundingBox(Vec3 position) {
        if (kind == null) {
            return super.makeBoundingBox(position);
        }
        var bounds = customShape == null ? loadingGauge() : customShape.envelope();
        if (kind == Kind.TUNNEL_BORE) bounds = bounds.setMaxY(VehicleHitboxes.of(kind).envelope().maxY);
        return currentFrame(position).worldBounds(bounds);
    }

    private AABB loadingGauge() {
        double width = stockWidth() / 2.0;
        double length = stockLength() / 2.0;
        return new AABB(-width, 0, -length, width, stockHeight(), length);
    }

    boolean foulsPoints(List<Vec3> bladePoints, double clearance) {
        var frame = currentFrame(position());
        double width = SwitchLayout.GAUGE + 0.035;
        double front = kind == Kind.TUNNEL_BORE && entityData.get(BORE_TIRES) > 0
            ? VehicleModels.boreInnerRearAxle() : axle(true);
        var gear = new AABB(-width, -0.14, axle(false), width, 0.15, front);
        double limit = clearance * clearance;
        return bladePoints.stream().anyMatch(point -> gear.distanceToSqr(frame.local(point)) <= limit);
    }

    boolean canMoveTo(ServerLevel level, RailNetwork.Position target, Set<UUID> own) {
        return canMoveTo(level, target, own, -0.08);
    }

    private boolean canMoveTo(ServerLevel level, RailNetwork.Position target, Set<UUID> own, double clearance) {
        Vec3 point = target.point();
        Vec3 forward = target.tangent().multiply(1, 0, 1).normalize();
        Vec3 left = new Vec3(forward.z, 0, -forward.x);
        double sampleRadius = Math.min(0.24, stockWidth() / 6.0);
        double sideOffset = stockWidth() / 2.0 - sampleRadius;
        double searchWidth = Math.max(8, Math.hypot(stockWidth(), stockLength()) + 2);
        double searchHeight = Math.max(2.5, stockHeight() + 1);
        AABB search = AABB.ofSize(point.add(0, searchHeight / 2 - 0.75, 0), searchWidth, searchHeight, searchWidth);
        var buffers = level.getEntitiesOfClass(BufferStop.Mounted.class, search);
        for (int longitudinal = -2; longitudinal <= 2; longitudinal++) {
            double along = longitudinal * (stockLength() / 2.0 - sampleRadius) / 2.0;
            for (int across = -1; across <= 1; across++) {
                Vec3 center = point.add(target.tangent().scale(along)).add(left.scale(across * sideOffset));
                AABB part = new AABB(center.x - sampleRadius, center.y + 0.20, center.z - sampleRadius,
                    center.x + sampleRadius, center.y + stockHeight(), center.z + sampleRadius);
                if (!level.isLoaded(BlockPos.containing(center)) || level.getBlockCollisions(this, part).iterator().hasNext()
                    || buffers.stream().anyMatch(buffer -> buffer.getBoundingBox().intersects(part))) {
                    return false;
                }
            }
        }
        return level.getEntitiesOfClass(TrainVehicle.class, search, car -> car != this
                && !own.contains(car.getUUID()) && vehiclesOverlap(point, forward, car, clearance)).isEmpty()
            && level.getEntitiesOfClass(AbstractMinecart.class, search,
                cart -> cart.position().distanceToSqr(point) < 1.5 * 1.5).isEmpty();
    }

    private boolean vehiclesOverlap(Vec3 point, Vec3 forward, TrainVehicle other, double clearance) {
        Vec3 separation = other.position().subtract(point).multiply(1, 0, 1);
        double distance = separation.length();
        Vec3 axis = separation.normalize();
        return point.y < other.getY() + other.stockHeight() && other.getY() < point.y + stockHeight()
            && (distance < 0.01 || distance < extent(forward, axis)
                + other.extent(other.facing(), axis) + clearance);
    }

    private double extent(Vec3 forward, Vec3 axis) {
        return Math.abs(forward.dot(axis)) * stockLength() / 2
            + Math.abs(new Vec3(forward.z, 0, -forward.x).dot(axis)) * stockWidth() / 2;
    }

    private List<Member> consist(ServerLevel level) {
        List<Member> members = new ArrayList<>();
        Set<UUID> visited = new HashSet<>();
        members.add(new Member(this, 1, -1, -1));
        visited.add(getUUID());
        for (int i = 0; i < members.size(); i++) {
            Member member = members.get(i);
            for (int end = 0; end < 2; end++) {
                UUID id = member.vehicle.links[end];
                if (id == null || visited.contains(id)) {
                    continue;
                }
                if (!(level.getEntity(id) instanceof TrainVehicle next)) {
                    return null;
                }
                int otherEnd = next.linkedEnd(member.vehicle.getUUID());
                if (otherEnd < 0 || members.size() >= MAX_CONSIST_VEHICLES) {
                    return null;
                }
                visited.add(id);
                members.add(new Member(next, member.movement * (end == otherEnd ? -1 : 1), i, end));
            }
        }
        return members;
    }

    Optional<RailcarType.Consist> consistSnapshot(ServerLevel level) {
        if (level.getEntity(getUUID()) != this) return Optional.empty();
        var members = consist(level);
        if (members == null || members.stream().anyMatch(member -> !member.vehicle.isAlive())) return Optional.empty();

        var ordered = new ArrayDeque<RailcarType.ConsistMember>();
        ordered.add(new RailcarType.ConsistMember(this, true));
        var front = new boolean[members.size()];
        for (int i = 1; i < members.size(); i++) {
            var member = members.get(i);
            front[i] = member.parent == 0 ? member.parentEnd == 0 : front[member.parent];
            var view = new RailcarType.ConsistMember(member.vehicle, member.movement > 0);
            if (front[i]) ordered.addFirst(view);
            else ordered.addLast(view);
        }

        long now = level.getGameTime();
        Entity owner = movementOwner(level, members, now);
        boolean stationary = members.stream().allMatch(member -> {
            var car = member.vehicle;
            return car.stationaryForTransfer(level) && car.lastRailPoseChangeTick < now - 1
                && car.rotaryStation == null && !Turntable.holds(car);
        });
        return Optional.of(new RailcarType.Consist(List.copyOf(ordered), Optional.ofNullable(owner), stationary));
    }

    private @Nullable TrainVehicle movementOwner(ServerLevel level, List<Member> members, long now) {
        if (lastMoveTick == now && lastMoveLeader != null
            && level.getEntity(lastMoveLeader) instanceof TrainVehicle moving
            && members.stream().anyMatch(member -> member.vehicle == moving)) return moving;
        for (var member : members) {
            if (member.vehicle.trolleyAutomatic()) return member.vehicle;
        }
        var engineer = selectEngineer(level, members);
        return engineer != null ? engineer.engine : rollOwner(members);
    }

    private static List<RailNetwork.Position> coupledPositions(ServerLevel level, List<Member> consist,
                                                              RailNetwork.Position lead, Set<UUID> own) {
        var positions = plannedPositions(level, consist, lead);
        return positions != null && blockedPosition(level, consist, positions, own) < 0 ? positions : null;
    }

    private static List<RailNetwork.Position> plannedPositions(ServerLevel level, List<Member> consist, RailNetwork.Position lead) {
        var targets = new ArrayList<RailNetwork.Position>();
        for (Member member : consist) {
            RailNetwork.Position target = lead;
            if (member.parent >= 0) {
                Member parent = consist.get(member.parent);
                target = touchCouplers(level, targets.get(member.parent), parent.vehicle, member.parentEnd,
                    member.vehicle, member.movement != parent.movement);
            }
            if (target == null) return null;
            targets.add(target);
        }
        return targets;
    }

    private static int blockedPosition(ServerLevel level, List<Member> consist, List<RailNetwork.Position> targets,
                                       Set<UUID> own) {
        return blockedPosition(level, consist, targets, own, -0.08);
    }

    private static int blockedPosition(ServerLevel level, List<Member> consist, List<RailNetwork.Position> targets,
                                       Set<UUID> own, double clearance) {
        for (int i = 0; i < consist.size(); i++) {
            var car = consist.get(i).vehicle;
            var target = targets.get(i);
            if (!car.canMoveTo(level, target, own, clearance)
                || car.heldOnTrack() && target.point().distanceToSqr(car.position()) > 1e-6) return i;
        }
        return -1;
    }

    private static RailNetwork.Position touchCouplers(ServerLevel level, RailNetwork.Position fixed, TrainVehicle fixedCar,
                                                      int fixedEnd, TrainVehicle movingCar, boolean reversed) {
        double separation = (fixedCar.stockLength() + movingCar.stockLength()) / 2.0;
        var position = RailNetwork.advance(level, fixed, fixedEnd == 0 ? separation : -separation);
        return position != null && reversed
            ? new RailNetwork.Position(position.rail(), position.distance(), -position.forward()) : position;
    }

    List<TrainVehicle> trailingConsist(ServerLevel level) {
        return coupledCars(level, 1);
    }

    List<TrainVehicle> loadedTrain(ServerLevel level) {
        var cars = new ArrayList<TrainVehicle>();
        cars.add(this);
        cars.addAll(coupledCars(level, 0));
        cars.addAll(coupledCars(level, 1));
        return cars;
    }

    boolean consistLoaded(ServerLevel level) { return consist(level) != null; }

    TreecuttersCrew activeTreecuttersCrew() { return isAlive() && treecuttersActive() ? treecuttersCrew : null; }

    boolean keepsSleeping(Player player) {
        return sleepingBerths != null && isAlive() && sleepingBerths.keepsSleeping(this, player);
    }

    boolean releaseBerth(ServerPlayer player) {
        return sleepingBerths != null && sleepingBerths.release(this, player);
    }


    private List<TrainVehicle> coupledCars(ServerLevel level, int end) {
        List<TrainVehicle> cars = new ArrayList<>();
        TrainVehicle current = this;
        for (int i = 0; i < MAX_CONSIST_VEHICLES - 1 && current.links[end] != null; i++) {
            if (!(level.getEntity(current.links[end]) instanceof TrainVehicle next)) {
                break;
            }
            end = 1 - next.linkedEnd(current.getUUID());
            if (end > 1 || next == this) {
                break;
            }
            cars.add(next);
            current = next;
        }
        return cars;
    }

    List<SimpleContainer> workCargo(ServerLevel level) {
        var inventories = new ArrayList<SimpleContainer>();
        inventories.add(cargo);
        inventories.addAll(connectedGondolaCargo(level));
        return inventories;
    }

    int boreTrackCredit() { return boreTrackCredit; }

    void spendBoreTrackCredit(int blocks) {
        boreTrackCredit = Math.floorMod(boreTrackCredit - blocks, TrackMaterials.STRAIGHT_YIELD);
    }

    List<SimpleContainer> boreSupplyCargo(ServerLevel level, List<SimpleContainer> trailing) {
        if (!working) return trailing;
        var inventories = new LinkedHashSet<>(trailing);
        var train = loadedTrain(level);
        for (var car : train) {
            if (car.isAlive() && car.kind.freight()) inventories.add(car.cargo);
        }
        inventories.add(cargo);
        inventories.add(overflow);
        for (var car : train) {
            if (car != this && car.isAlive() && car.kind == Kind.TUNNEL_BORE) {
                inventories.add(car.cargo);
                inventories.add(car.overflow);
            }
        }
        return List.copyOf(inventories);
    }

    List<SimpleContainer> connectedGondolaCargo(ServerLevel level) {
        var inventories = new ArrayList<SimpleContainer>();
        for (int end = 0; end < 2; end++) {
            for (var car : coupledCars(level, end)) {
                if (car.kind == Kind.GONDOLA) inventories.add(car.cargo);
            }
        }
        return inventories;
    }

    private int linkedEnd(UUID target) {
        return target.equals(links[0]) ? 0 : target.equals(links[1]) ? 1 : -1;
    }

    private void couple(ServerLevel level, Player player, ItemStack tool, int end, boolean exact, boolean nearEnd) {
        var data = TrackBuilder.data(tool);
        if (links[end] != null && exact) {
            releaseCoupler(level, player, end);
            data.remove("vehicle");
            TrackBuilder.save(tool, data);
            return;
        }
        UUID selected = data.read("vehicle", UUIDUtil.CODEC).orElse(null);
        TrainVehicle other = selected != null && level.getEntity(selected) instanceof TrainVehicle car && car != this ? car : null;
        int preferredOther = data.getIntOr("end", 0) == 0 ? 0 : 1;
        boolean otherExact = data.getBooleanOr("exact", false);
        if (other == null && nearEnd && links[end] == null) {
            CouplerContact contact = touchingCoupler(level, end);
            if (contact != null) {
                other = contact.vehicle;
                preferredOther = contact.end;
                otherExact = true;
                exact = true;
            }
        }
        if (other == null) {
            if (links[end] != null && links[1 - end] == null) end = 1 - end;
            data.store("vehicle", UUIDUtil.CODEC, getUUID());
            data.putInt("end", end);
            data.putBoolean("exact", exact);
            TrackBuilder.save(tool, data);
            message(player, "coupler_selected");
            return;
        }
        TrainVehicle selectedCar = other;
        List<Member> ownConsist = consist(level);
        List<Member> otherConsist = other.consist(level);
        RailNetwork.Position first = cursor();
        RailNetwork.Position second = other.cursor();
        if (ownConsist == null || otherConsist == null
            || ownConsist.stream().anyMatch(member -> member.vehicle == selectedCar || member.vehicle.rotaryStation != null
                || Math.abs(member.vehicle.speed) > 0.001)
            || otherConsist.stream().anyMatch(member -> member.vehicle.rotaryStation != null || Math.abs(member.vehicle.speed) > 0.001)
            || first == null || second == null) {
            message(player, "coupler_alignment");
            return;
        }
        if (ownConsist.size() + otherConsist.size() > MAX_CONSIST_VEHICLES) {
            player.sendOverlayMessage(Component.translatable("message.trainmod.coupler_limit", MAX_CONSIST_VEHICLES));
            return;
        }

        CouplingEnds ends = facingCouplers(level, other, first, second, end, exact, preferredOther, otherExact);
        if (ends == null) {
            message(player, "coupler_alignment");
            return;
        }
        if (!validTrolleyCoupling(ownConsist, this, ends.own, otherConsist, other, ends.other)) {
            player.sendOverlayMessage(Component.literal("Couple up to three unpowered cars behind an MP26E, with an optional outward-facing MP26E at the other end"));
            return;
        }
        Set<UUID> both = new HashSet<>();
        ownConsist.forEach(member -> both.add(member.vehicle.getUUID()));
        otherConsist.forEach(member -> both.add(member.vehicle.getUUID()));
        boolean reversed = ends.own == ends.other;
        var moving = ownConsist;
        var positions = coupledPositions(level, moving, touchCouplers(level, second, other, ends.other, this, reversed), both);
        if (positions == null) {
            moving = otherConsist;
            positions = coupledPositions(level, moving, touchCouplers(level, first, this, ends.own, other, reversed), both);
        }
        if (positions == null) {
            message(player, "coupler_alignment");
            return;
        }
        for (int i = 0; i < moving.size(); i++) moving.get(i).vehicle.moveToRail(positions.get(i));
        linkPair(level, ends.own, other, ends.other);
        data.remove("vehicle");
        TrackBuilder.save(tool, data);
        message(player, "coupled");
    }

    private CouplerContact touchingCoupler(ServerLevel level, int end) {
        var start = cursor();
        if (start == null || Math.abs(speed) > 0.001) return null;
        Vec3 tip = couplerTip(end);
        CouplerContact contact = null;
        double nearest = 0.32 * 0.32;
        for (TrainVehicle other : level.getEntitiesOfClass(TrainVehicle.class, AABB.ofSize(tip, 3, 2, 3),
            car -> car != this && car.rotaryStation == null && Math.abs(car.speed) <= 0.001)) {
            var position = other.cursor();
            if (position == null) continue;
            for (int remote = 0; remote < 2; remote++) {
                double distance = tip.distanceToSqr(other.couplerTip(remote));
                if (other.links[remote] == null && distance < nearest
                    && canCouple(level, start, end, position, remote, (stockLength() + other.stockLength()) / 2.0)) {
                    contact = new CouplerContact(other, remote);
                    nearest = distance;
                }
            }
        }
        return contact;
    }

    private CouplingEnds facingCouplers(ServerLevel level, TrainVehicle other, RailNetwork.Position first,
                                        RailNetwork.Position second, int end, boolean exact,
                                        int otherEnd, boolean otherExact) {
        double gap = (stockLength() + other.stockLength()) / 2.0;
        for (int own : exact ? new int[]{end} : new int[]{end, 1 - end}) {
            if (links[own] != null) continue;
            for (int remote : otherExact ? new int[]{otherEnd} : new int[]{otherEnd, 1 - otherEnd}) {
                if (other.links[remote] == null && canCouple(level, first, own, second, remote, gap)) {
                    return new CouplingEnds(own, remote);
                }
            }
        }
        return null;
    }

    private void releaseCoupler(ServerLevel level, Player player, int end) {
        if (links[end] != null && level.getEntity(links[end]) instanceof TrainVehicle car && car.rotaryStation != null) return;
        stopServiceForConsistChange(level);
        unlink(level, end);
        message(player, "uncoupled");
    }

    private void stopServiceForConsistChange(ServerLevel level) {
        var service = automaticTrolley(level);
        if (service == null) return;
        for (var car : service.loadedTrain(level)) car.speed = 0;
        service.trolley.stopForConsistChange(level, service);
    }

    private void linkPair(ServerLevel level, int end, TrainVehicle other, int otherEnd) {
        stopServiceForConsistChange(level);
        other.stopServiceForConsistChange(level);
        links[end] = other.getUUID();
        other.links[otherEnd] = getUUID();
        syncCoupler(end, other);
        other.syncCoupler(otherEnd, this);
    }

    private Vec3 couplerTip(int end) {
        return position().add(couplerOffset(end, getYRot(), getXRot(), entityData.get(BANK)));
    }

    Vec3 couplerTip(int end, float partial) {
        if (!level().isClientSide()) return couplerTip(end);
        float yaw = net.minecraft.util.Mth.rotLerp(partial, yRotO, getYRot());
        float pitch = net.minecraft.util.Mth.lerp(partial, xRotO, getXRot());
        return getPosition(partial).add(couplerOffset(end, yaw, pitch, renderBank(partial)));
    }

    @Nullable Vec3 couplerSpan(int end, float partial) {
        if (!(level().getEntity(coupledId(end)) instanceof TrainVehicle other)) return null;
        int otherEnd = other.coupledId(0) == getId() ? 0 : 1;
        if (other.coupledId(otherEnd) != getId()) return null;
        Vec3 span = other.couplerTip(otherEnd, partial).subtract(couplerTip(end, partial));
        return span.lengthSqr() > 0.0001 && span.lengthSqr() < 4 ? span.scale(0.5) : null;
    }

    Vec3 couplerOffset(int end, float yaw, float pitch, double bank) {
        double height = (VehicleModels.COUPLER_BOTTOM + VehicleModels.COUPLER_HEIGHT / 2) / 16;
        return new VehicleHitboxes.Frame(Vec3.ZERO, yaw, pitch, bank)
            .world(new Vec3(0, height, (end == 0 ? 1 : -1) * stockLength() / 2));
    }

    private static boolean canCouple(ServerLevel level, RailNetwork.Position first, int end,
                                     RailNetwork.Position second, int otherEnd, double combinedLength) {
        int sign = end == 0 ? 1 : -1;
        for (int i = 0; i <= 24; i++) {
            RailNetwork.Position probe = RailNetwork.advance(level, first, sign * (combinedLength - 0.18 + i * 0.09));
            if (probe == null) {
                break;
            }
            if (probe.point().distanceToSqr(second.point()) < 0.012
                && probe.tangent().dot(second.tangent()) * sign * (otherEnd == 0 ? 1 : -1) < -0.65) {
                return true;
            }
        }
        return false;
    }

    private void unlink(ServerLevel level, int end) {
        if (links[end] != null && level.getEntity(links[end]) instanceof TrainVehicle other) {
            int otherEnd = other.linkedEnd(getUUID());
            if (otherEnd >= 0) {
                other.links[otherEnd] = null;
                other.syncCoupler(otherEnd, null);
            }
        }
        links[end] = null;
        syncCoupler(end, null);
    }

    @Override
    public void onAddedToLevel() {
        super.onAddedToLevel();
        if (!behaviorInLevel && !isRemoved() && customBehavior != null && customState != null
            && level() instanceof ServerLevel server) {
            behaviorInLevel = true;
            customBehavior.onLoaded(server, customState);
        }
    }

    @Override
    public void onRemoval(RemovalReason reason) {
        super.onRemoval(reason);
        if (behaviorInLevel && customBehavior != null && customState != null && level() instanceof ServerLevel server) {
            behaviorInLevel = false;
            customBehavior.onRemoved(server, reason, customState);
        }
        if (treecuttersCrew != null) treecuttersCrew.discardWorker();
        if (level() instanceof ServerLevel server && (reason.shouldDestroy() || reason == RemovalReason.CHANGED_DIMENSION)) {
            if (trolley != null) {
                TrolleyTickets.update(server, getUUID(), Set.of());
                getPassengers().stream().filter(passenger -> passenger.entityTags().contains(CREW_TAG))
                    .toList().forEach(Entity::discard);
            }
            TrafficControl.get(server).vehicleRemoved(getUUID());
        }
        if (kind == Kind.TUNNEL_BORE && level() instanceof ServerLevel server
            && (reason.shouldDestroy() || reason == RemovalReason.CHANGED_DIMENSION)) {
            BoreTickets.release(server, getUUID());
            if (reason == RemovalReason.CHANGED_DIMENSION) {
                unlink(server, 0);
                unlink(server, 1);
            }
        }
    }

    @Override
    public void restoreFrom(Entity source) {
        super.restoreFrom(source);
        if (kind == Kind.TUNNEL_BORE && source.level() != level()) {
            links[0] = null;
            links[1] = null;
            railRoot = null;
            railRoute = -1;
        }
    }

    @Override
    public void remove(RemovalReason reason) {
        if (sleepingBerths != null) sleepingBerths.wakeAll();
        if (securityCrew != null) securityCrew.remove();
        if (reason.shouldDestroy() && catenaryCrew != null) catenaryCrew.stop();
        if (reason.shouldDestroy() && level() instanceof ServerLevel level) {
            RosterData.get(level.getServer()).remove(getUUID());
            unlink(level, 0);
            unlink(level, 1);
            if (level.getGameRules().get(GameRules.ENTITY_DROPS)) {
                if (cabooseFurnace != null && !isRemoved()) cabooseFurnace.dropContents(level);
                if (wellCargo != null) {
                    for (var container : wellCargo.stacks()) {
                        if (!container.isEmpty()) spawnAtLocation(level, container.copy());
                    }
                }
                for (SimpleContainer inventory : List.of(cargo, overflow, supplies)) {
                    for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                        ItemStack stack = inventory.removeItemNoUpdate(slot);
                        if (!stack.isEmpty()) {
                            spawnAtLocation(level, stack);
                        }
                    }
                }
            }
        }
        super.remove(reason);
    }

    @Override
    protected void readAdditionalSaveData(ValueInput input) {
        if (securityCrew != null) securityCrew.load(input);
        if (cabooseFurnace != null) input.child("CabooseFurnace").ifPresent(cabooseFurnace::loadWithComponents);
        if (customState != null) customState = input.read(RAILCAR_STATE, CompoundTag.CODEC).orElseGet(CompoundTag::new);
        rotaryStation = input.read("RotaryStation", BlockPos.CODEC).orElse(null);
        if (tank != null) input.child("Tank").ifPresent(tank::deserialize);
        if (wellCargo != null) {
            var containers = new ArrayList<ItemStack>(WellCargo.SLOTS);
            for (var stack : input.listOrEmpty("Containers", ItemStack.OPTIONAL_CODEC)) {
                if (containers.size() == WellCargo.SLOTS) break;
                containers.add(stack);
            }
            wellCargo.load(containers);
            syncContainers(wellCargo);
        }
        destination = input.read("DispatchDestination", UUIDUtil.CODEC).orElse(null);
        trackDestination = input.read("TrackDestination", RailRouting.TrackDestination.CODEC).orElse(null);
        goldenRiders.clear();
        goldenRiders.addAll(input.read("GoldenRiders", UUIDUtil.CODEC.listOf()).orElse(List.of()));
        if (trolley != null) trolley.load(input);
        entityData.set(RAILCAR_IDENTITY, input.read("RailcarIdentity", RailcarIdentity.CODEC));
        railRoot = input.read("Rail", BlockPos.CODEC).orElse(null);
        railRoute = input.getIntOr("RailRoute", -1);
        links[0] = input.read("Front", UUIDUtil.CODEC).orElse(null);
        links[1] = input.read("Rear", UUIDUtil.CODEC).orElse(null);
        working = input.getBooleanOr("Working", false);
        if (kind == Kind.BRIDGE_CAR) entityData.set(BRIDGE_ENGINEER_ACTIVE, working);
        if (treecuttersCrew != null) setTreecuttersActive(working);
        if (catenaryCrew != null) {
            entityData.set(CRANE_ENABLED, working);
            craneOwner = input.read("CraneOwner", UUIDUtil.CODEC).orElse(null);
        }
        if (kind == Kind.TUNNEL_BORE) {
            boreTrackCredit = Math.clamp(input.getIntOr("BoreTrackCredit", 0), 0, TrackMaterials.STRAIGHT_YIELD - 1);
        }
        if (kind == Kind.BALLAST_CAR) {
            int legacyMode = input.getBooleanOr("WideBallast", false) ? BallastMode.WIDE.ordinal() : BallastMode.TRACK_ONLY.ordinal();
            ballastMode = BallastMode.byId(input.getIntOr("BallastMode", legacyMode));
            uphillBallast = input.getBooleanOr("UphillBallast", true);
            netherBallastMode = input.getInt("NetherBallastMode").map(id ->
                id == BallastMode.TRACK_ONLY.ordinal() ? BallastMode.TRACK_ONLY : BallastMode.NETHER).orElse(null);
            ballastRemainder = Math.clamp(input.getIntOr("BallastRemainder", 0), 0, TrackWork.BALLAST_PORTIONS - 1);
            netherBallastRemainder = Math.clamp(input.getIntOr("NetherBallastRemainder", 0), 0, TrackWork.BALLAST_PORTIONS - 1);
        }
        fuel.load(input);
        entityData.set(HANDBRAKE, input.getBooleanOr("Handbrake", false));
        entityData.set(DOORS, input.getIntOr("Doors", 0) & 3);
        handbrakeMotion = new PartMotion(handbrakeApplied() ? 90 : 0);
        leftDoorMotion = new PartMotion(doorOpen(true) ? 1 : 0);
        rightDoorMotion = new PartMotion(doorOpen(false) ? 1 : 0);
        loadInventory(input, "Cargo", cargo);
        loadInventory(input, "Overflow", overflow);
        var savedWater = input.getInt("TenderWater");
        if (tenderStock != null && savedWater.isEmpty()) {
            tenderStock.loadLegacy(input.listOrEmpty("Supplies", ItemStack.OPTIONAL_CODEC));
        } else {
            loadInventory(input, "Supplies", supplies);
            if (tenderStock != null) tenderStock.loadWater(savedWater.orElseThrow());
        }
        if (kind.steppedThrottle()) {
            int legacyStep = kind == Kind.LOCOMOTIVE ? TrainControls.SPEED_STEPS : 0;
            speedStep = Math.clamp(input.getIntOr("SpeedStep", legacyStep), 0, TrainControls.SPEED_STEPS);
            if (level() instanceof ServerLevel server) entityData.set(FUEL_LEVELS, fuelLevels(server));
        }
    }

    @Override
    protected void addAdditionalSaveData(ValueOutput output) {
        if (level() instanceof ServerLevel server) prepareCustomState(server);
        if (securityCrew != null) securityCrew.save(output);
        if (cabooseFurnace != null) cabooseFurnace.saveWithoutMetadata(output.child("CabooseFurnace"));
        if (customState != null && !customState.isEmpty()) output.store(RAILCAR_STATE, CompoundTag.CODEC, customState);
        if (tank != null) tank.serialize(output.child("Tank"));
        if (rotaryStation != null) output.store("RotaryStation", BlockPos.CODEC, rotaryStation);
        if (kind.steppedThrottle()) output.putInt("SpeedStep", speedStep);
        if (destination != null) output.store("DispatchDestination", UUIDUtil.CODEC, destination);
        if (trackDestination != null) output.store("TrackDestination", RailRouting.TrackDestination.CODEC, trackDestination);
        if (!goldenRiders.isEmpty()) output.store("GoldenRiders", UUIDUtil.CODEC.listOf(), List.copyOf(goldenRiders));
        if (trolley != null) trolley.save(output);
        railcarIdentity().ifPresent(identity -> output.store("RailcarIdentity", RailcarIdentity.CODEC, identity));
        if (railRoot != null) {
            output.store("Rail", BlockPos.CODEC, railRoot);
            output.putInt("RailRoute", railRoute);
        }
        if (links[0] != null) {
            output.store("Front", UUIDUtil.CODEC, links[0]);
        }
        if (links[1] != null) {
            output.store("Rear", UUIDUtil.CODEC, links[1]);
        }
        output.putBoolean("Working", treecuttersCrew != null ? treecuttersActive() : working);
        if (craneOwner != null) output.store("CraneOwner", UUIDUtil.CODEC, craneOwner);
        if (kind == Kind.TUNNEL_BORE && boreTrackCredit > 0) output.putInt("BoreTrackCredit", boreTrackCredit);
        if (kind == Kind.BALLAST_CAR) {
            output.putInt("BallastMode", ballastMode.ordinal());
            if (!uphillBallast) output.putBoolean("UphillBallast", false);
            if (netherBallastMode != null) output.putInt("NetherBallastMode", netherBallastMode.ordinal());
            output.putInt("BallastRemainder", ballastRemainder);
            if (netherBallastRemainder > 0) output.putInt("NetherBallastRemainder", netherBallastRemainder);
        }
        fuel.save(output);
        if (tenderStock != null) output.putInt("TenderWater", tenderStock.water());
        output.putBoolean("Handbrake", handbrakeApplied());
        if (kind == Kind.BOXCAR) output.putInt("Doors", entityData.get(DOORS));
        saveInventory(output, "Cargo", cargo);
        saveInventory(output, "Overflow", overflow);
        saveInventory(output, "Supplies", supplies);
        if (wellCargo != null && containerLayout() != 0) {
            var list = output.list("Containers", ItemStack.OPTIONAL_CODEC);
            wellCargo.stacks().forEach(list::add);
        }
    }

    private static void loadInventory(ValueInput input, String key, SimpleContainer inventory) {
        int slot = 0;
        for (ItemStack stack : input.listOrEmpty(key, ItemStack.OPTIONAL_CODEC)) {
            if (slot >= inventory.getContainerSize()) {
                break;
            }
            // Retain stacks saved before a kit's stack limit changed.
            inventory.getItems().set(slot++, stack);
        }
        inventory.setChanged();
    }

    private static void saveInventory(ValueOutput output, String key, SimpleContainer inventory) {
        var list = output.list(key, ItemStack.OPTIONAL_CODEC);
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            list.add(inventory.getItem(slot));
        }
    }

    private static void message(Player player, String key) {
        player.sendOverlayMessage(Component.translatable("message.trainmod." + key));
    }

    private static final class SupplyMenu extends ChestMenu {
        private final boolean dieselOnly;

        SupplyMenu(int id, Inventory player, SimpleContainer items, boolean dieselOnly) {
            super(MenuType.GENERIC_9x1, id, player, items, 1);
            this.dieselOnly = dieselOnly;
        }

        @Override
        public ItemStack quickMoveStack(Player player, int index) {
            if (index < 9) return super.quickMoveStack(player, index);
            Slot slot = slots.get(index);
            ItemStack stack = slot.getItem();
            if (stack.isEmpty()) return ItemStack.EMPTY;
            ItemStack moved = stack.copy();
            boolean fuel = stack.is(VehicleFuel.DIESEL);
            if (dieselOnly && !fuel || !moveItemStackTo(stack, dieselOnly ? 0 : fuel ? BORE_FUEL_SLOT : RAIL_SUPPLY,
                fuel ? 9 : BORE_FUEL_SLOT, false)) {
                return ItemStack.EMPTY;
            }
            if (stack.isEmpty()) slot.setByPlayer(ItemStack.EMPTY);
            else slot.setChanged();
            return moved;
        }

        @Override
        protected Slot addSlot(Slot slot) {
            if (slots.size() >= 9) {
                return super.addSlot(slot);
            }
            int index = slots.size();
            return super.addSlot(new Slot(slot.container, index, slot.x, slot.y, slot.getSection()) {
                @Override
                public boolean mayPlace(ItemStack stack) {
                    if (dieselOnly) return stack.is(VehicleFuel.DIESEL);
                    return switch (index) {
                        case RAIL_SUPPLY -> stack.is(Trainmod.RAIL.get());
                        case TIE_SUPPLY -> stack.is(Trainmod.TIE_BUNDLE.get());
                        case STONE_SUPPLY -> stack.is(Items.COBBLESTONE);
                        default -> stack.is(VehicleFuel.DIESEL);
                    };
                }

                @Override
                public int getMaxStackSize() { return dieselOnly || index >= BORE_FUEL_SLOT ? 1 : super.getMaxStackSize(); }
            });
        }
    }
}
