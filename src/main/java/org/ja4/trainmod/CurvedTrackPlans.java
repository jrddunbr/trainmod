package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.NetworkRegistry;
import org.jspecify.annotations.Nullable;

@EventBusSubscriber(modid = Trainmod.ID)
final class CurvedTrackPlans extends SavedData {
    private static final int SYNC_RADIUS = 48;
    private static final int SYNC_LIMIT = 64;
    private static final int MAX_PORT_DISTANCE = 2;
    private static final double CLEARANCE_SAMPLE = 0.2;
    private static final double HALF_WIDTH = TrackWork.BORE_CUT_WIDTH / 2.0 - 0.03;
    private static final Map<TrackGeometry.Shape, Corridor> CORRIDORS = new ConcurrentHashMap<>();
    private static final Codec<TrackGeometry.Kind> KIND_CODEC = Codec.STRING.comapFlatMap(id -> {
        for (var kind : TrackGeometry.Kind.values()) {
            if (kind.id().equals(id) && supports(kind)) return DataResult.success(kind);
        }
        return DataResult.error(() -> "Unknown planned track: " + id);
    }, TrackGeometry.Kind::id);

    record Plan(BlockPos root, TrackGeometry.Kind kind, int rotation, boolean left, boolean diagonalLow) {
        private static final Codec<Plan> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            BlockPos.CODEC.fieldOf("root").forGetter(Plan::root),
            KIND_CODEC.fieldOf("kind").forGetter(Plan::kind),
            Codec.intRange(0, 15).fieldOf("rotation").forGetter(Plan::rotation),
            Codec.BOOL.fieldOf("left").forGetter(Plan::left),
            Codec.BOOL.optionalFieldOf("diagonalLow", false).forGetter(Plan::diagonalLow)
        ).apply(instance, Plan::new));
        private static final StreamCodec<ByteBuf, Plan> STREAM_CODEC = StreamCodec.composite(
            BlockPos.STREAM_CODEC, Plan::root,
            ByteBufCodecs.VAR_INT.map(id -> TrackGeometry.Kind.values()[id], TrackGeometry.Kind::ordinal), Plan::kind,
            ByteBufCodecs.VAR_INT, Plan::rotation, ByteBufCodecs.BOOL, Plan::left,
            ByteBufCodecs.BOOL, Plan::diagonalLow, Plan::new);

        static Plan from(TrackGeometry.Kind kind, TrackItem.Placement placement) {
            return new Plan(placement.root(), kind, placement.rotation(), placement.left(), placement.diagonalLow());
        }

        TrackGeometry.Shape shape() { return kind.shape(rotation, left, true, diagonalLow); }

        TrackItem.Placement placement() {
            return new TrackItem.Placement(root, rotation, left, diagonalLow, shape(), 0, List.of());
        }

        List<BlockPos> railCells() { return shape().cells().stream().map(root::offset).toList(); }

        Corridor corridor() { return CORRIDORS.computeIfAbsent(shape(), CurvedTrackPlans::corridor); }

        private RailNetwork.Port port(boolean highEnd) {
            var route = shape().routes().getFirst();
            Vec3 point = TrackGeometry.origin(root).add(route.endpoint(highEnd));
            Vec3 outward = route.tangent(highEnd ? route.length : 0).scale(highEnd ? 1 : -1);
            return new RailNetwork.Port(point, outward, BlockPos.containing(point.add(horizontal(outward).scale(0.15))));
        }

        private boolean joins(Vec3 point, Vec3 heading) {
            for (boolean end : new boolean[]{false, true}) {
                var port = port(end);
                if (port.point().distanceToSqr(point) <= 1e-6 && horizontal(port.outward()).dot(heading) < -0.999) return true;
            }
            return false;
        }
    }

    record Sync(List<Plan> plans) implements CustomPacketPayload {
        static final Type<Sync> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "curved_track_plans"));
        private static final StreamCodec<ByteBuf, Sync> STREAM_CODEC =
            Plan.STREAM_CODEC.apply(ByteBufCodecs.list(SYNC_LIMIT)).map(Sync::new, Sync::plans);

        @Override
        public Type<Sync> type() { return TYPE; }
    }

    record RemoveGhost(BlockPos root) implements CustomPacketPayload {
        static final Type<RemoveGhost> TYPE = new Type<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "remove_track_ghost"));
        static final StreamCodec<ByteBuf, RemoveGhost> STREAM_CODEC = BlockPos.STREAM_CODEC.map(RemoveGhost::new, RemoveGhost::root);

        @Override
        public Type<RemoveGhost> type() { return TYPE; }
    }

    record Corridor(Map<BlockPos, Integer> cut, Set<BlockPos> continuation) {}

    private record Received(WeakReference<Level> level, long tick, List<Plan> plans) {}

    private static @Nullable Received received;
    private static final SavedDataType<CurvedTrackPlans> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "curved_track_plans"), CurvedTrackPlans::new,
        Plan.CODEC.listOf().fieldOf("plans").codec().xmap(CurvedTrackPlans::new, data -> List.copyOf(data.roots.values())));

    private final Map<BlockPos, Plan> roots = new LinkedHashMap<>();
    private final Map<BlockPos, Plan> reserved = new HashMap<>();
    private final Map<Long, Set<Plan>> chunks = new HashMap<>();

    private CurvedTrackPlans() {}

    private CurvedTrackPlans(List<Plan> plans) { plans.forEach(this::add); }

    private static CurvedTrackPlans get(ServerLevel level) { return level.getDataStorage().computeIfAbsent(TYPE); }

    static boolean supports(TrackGeometry.Kind kind) { return kind.bankedCurve() || kind.grade(); }

    private boolean add(Plan plan) {
        if (roots.containsKey(plan.root()) || plan.railCells().stream().anyMatch(reserved::containsKey)) return false;
        roots.put(plan.root(), plan);
        for (var cell : plan.railCells()) reserved.put(cell, plan);
        chunks.computeIfAbsent(ChunkPos.containing(plan.root()).pack(), ignored -> new LinkedHashSet<>()).add(plan);
        return true;
    }

    private void remove(Plan plan) {
        if (!roots.remove(plan.root(), plan)) return;
        for (var cell : plan.railCells()) reserved.remove(cell, plan);
        long chunk = ChunkPos.containing(plan.root()).pack();
        var plans = chunks.get(chunk);
        if (plans != null && plans.remove(plan) && plans.isEmpty()) chunks.remove(chunk);
        setDirty();
    }

    static InteractionResult toggle(ServerLevel level, UseOnContext context, ServerPlayer player, TrackItem item) {
        var data = get(level);
        var clicked = context.getClickedPos();
        var existing = data.reserved.get(clicked);
        if (existing == null) {
            var placement = item.plan(level, context, player);
            if (placement == null) {
                player.sendOverlayMessage(Component.translatable("message.trainmod.track_plan_site"));
                return InteractionResult.FAIL;
            }
            var plan = Plan.from(item.kind(), placement);
            if (plan.equals(data.roots.get(plan.root()))) existing = plan;
            else if (plan.railCells().stream().anyMatch(cell -> player.blockActionRestricted(level, cell, player.gameMode()))
                || !data.add(plan)) {
                player.sendOverlayMessage(Component.translatable("message.trainmod.track_plan_site"));
                return InteractionResult.FAIL;
            } else {
                data.setDirty();
                player.sendOverlayMessage(Component.translatable("message.trainmod.track_plan_saved"));
            }
        }
        if (existing != null) {
            if (!level.mayInteract(player, existing.root()) || player.blockActionRestricted(level, existing.root(), player.gameMode())) {
                return InteractionResult.FAIL;
            }
            data.remove(existing);
            player.sendOverlayMessage(Component.translatable("message.trainmod.track_plan_removed"));
        }
        data.send(level, player);
        return InteractionResult.SUCCESS;
    }

    static void completed(ServerLevel level, TrackGeometry.Kind kind, TrackItem.Placement placement) {
        get(level).remove(Plan.from(kind, placement));
    }

    static boolean reserved(ServerLevel level, BlockPos trackCell) { return get(level).reserved.containsKey(trackCell); }

    static @Nullable Plan connected(ServerLevel level, RailNetwork.Rail approach, boolean end) {
        Vec3 point = approach.end(end);
        Vec3 heading = horizontal(approach.path().tangent(end ? approach.path().length : 0)).scale(end ? 1 : -1);
        var data = get(level);
        for (var cell : RailNetwork.portCells(point)) {
            var plan = data.reserved.get(cell);
            if (plan != null && plan.joins(point, heading)) return plan;
        }
        return null;
    }

    static List<RailNetwork.Port> ports(Level level, BlockPos clicked) {
        var nearby = level instanceof ServerLevel server
            ? get(server).nearby(Vec3.atCenterOf(clicked), SYNC_RADIUS)
            : visible(level);
        var ports = new ArrayList<RailNetwork.Port>();
        for (var plan : nearby) {
            for (boolean end : new boolean[]{false, true}) {
                var port = plan.port(end);
                if (clicked.distSqr(port.landing()) <= MAX_PORT_DISTANCE * MAX_PORT_DISTANCE
                    && !RailNetwork.hasConnection(level, port.point(), port.outward())
                    && nearby.stream().noneMatch(other -> other != plan && other.joins(port.point(), horizontal(port.outward())))) {
                    ports.add(port);
                }
            }
        }
        return ports;
    }

    @SubscribeEvent
    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").playToClient(Sync.TYPE, Sync.STREAM_CODEC)
            .playToServer(RemoveGhost.TYPE, RemoveGhost.STREAM_CODEC, (packet, context) -> {
                if (context.player() instanceof ServerPlayer player) removeAimed(player, packet.root());
            });
    }

    static boolean removeAimed(ServerPlayer player, BlockPos root) {
        var level = player.level();
        var data = get(level);
        var plan = data.roots.get(root);
        if (player.isSpectator() || plan == null || !level.mayInteract(player, root)
            || player.blockActionRestricted(level, root, player.gameMode())) return false;
        if (aimedPlan(level, player, List.of(plan)) != plan) return false;
        data.remove(plan);
        player.sendOverlayMessage(Component.translatable("message.trainmod.track_plan_removed"));
        data.send(level, player);
        return true;
    }

    static @Nullable Plan aimedPlan(Level level, Player player, List<Plan> plans) {
        var eye = player.getEyePosition();
        var end = eye.add(player.getLookAngle().scale(player.blockInteractionRange()));
        var obstruction = level.clip(new ClipContext(eye, end, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        double blocked = obstruction.getType() == HitResult.Type.MISS ? Double.POSITIVE_INFINITY
            : eye.distanceTo(obstruction.getLocation());
        Plan nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (var plan : plans) {
            for (var cell : plan.railCells()) {
                var box = new AABB(cell.getX(), cell.getY() - .08, cell.getZ(),
                    cell.getX() + 1, cell.getY() + .55, cell.getZ() + 1).inflate(.035);
                var point = box.clip(eye, end).orElse(null);
                if (point == null) continue;
                double distance = point.distanceTo(eye);
                if (distance < best && (distance <= blocked + .08 || cell.equals(obstruction.getBlockPos()))) {
                    best = distance;
                    nearest = plan;
                }
            }
        }
        return nearest;
    }

    @SubscribeEvent
    static void send(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level) || level.players().isEmpty()) return;
        for (var player : level.players()) {
            if (!player.isSpectator() && Math.floorMod(level.getGameTime() + player.getId(), 8) == 0) {
                get(level).send(level, player);
            }
        }
    }

    private void send(ServerLevel level, ServerPlayer player) {
        if (player.connection == null || !NetworkRegistry.hasChannel(player.connection, Sync.TYPE.id())) return;
        PacketDistributor.sendToPlayer(player, new Sync(nearby(player.position(), SYNC_RADIUS).stream().limit(SYNC_LIMIT).toList()));
    }

    private List<Plan> nearby(Vec3 center, int radius) {
        if (chunks.isEmpty()) return List.of();
        var found = new ArrayList<Plan>();
        var low = BlockPos.containing(center.add(-radius, -radius, -radius));
        var high = BlockPos.containing(center.add(radius, radius, radius));
        for (int x = SectionPos.blockToSectionCoord(low.getX()); x <= SectionPos.blockToSectionCoord(high.getX()); x++) {
            for (int z = SectionPos.blockToSectionCoord(low.getZ()); z <= SectionPos.blockToSectionCoord(high.getZ()); z++) {
                for (var plan : chunks.getOrDefault(ChunkPos.pack(x, z), Set.of())) {
                    if (plan.root().distToCenterSqr(center) <= radius * radius) found.add(plan);
                }
            }
        }
        found.sort(Comparator.comparingDouble(plan -> plan.root().distToCenterSqr(center)));
        return found;
    }

    static void receive(Level level, Sync sync) {
        received = new Received(new WeakReference<>(level), level.getGameTime(), sync.plans());
    }

    static List<Plan> visible(Level level) {
        var snapshot = received;
        return snapshot != null && snapshot.level().get() == level && level.getGameTime() - snapshot.tick() <= 20
            ? snapshot.plans() : List.of();
    }

    private static Corridor corridor(TrackGeometry.Shape shape) {
        var path = shape.routes().getFirst();
        var cut = new LinkedHashMap<BlockPos, Integer>();
        int steps = Math.max(1, (int) Math.ceil(path.length / CLEARANCE_SAMPLE));
        for (int step = 0; step <= steps; step++) {
            double distance = Math.clamp(path.length * step / steps, 1e-4, path.length - 1e-4);
            Vec3 point = path.point(distance);
            int y = shape.owner(point).getY();
            var face = new LinkedHashSet<BlockPos>();
            addFace(face, point, path.tangent(distance), y);
            int row = (int) Math.floor(distance);
            for (var cell : face) cut.putIfAbsent(cell, row);
        }
        var floors = new LinkedHashSet<BlockPos>();
        for (var track : shape.cells()) {
            floors.add(track.below());
            for (int height = 0; height < TrackWork.BORE_CUT_HEIGHT; height++) {
                cut.putIfAbsent(track.above(height), (int) Math.floor(path.project(Vec3.atLowerCornerOf(track))));
            }
        }
        // An uphill approach can put an upper rail's footing beside a lower clearance column.
        floors.forEach(cut::remove);
        var continuation = new LinkedHashSet<BlockPos>();
        for (boolean end : new boolean[]{false, true}) {
            double distance = end ? path.length : 0;
            Vec3 tangent = horizontal(path.tangent(distance)).scale(end ? 1 : -1);
            Vec3 endpoint = path.endpoint(end);
            int y = (int) Math.floor(endpoint.y + 1e-5);
            for (double offset = CLEARANCE_SAMPLE; offset <= 2; offset += CLEARANCE_SAMPLE) {
                addFace(continuation, endpoint.add(tangent.scale(offset)), tangent, y);
            }
        }
        continuation.removeAll(cut.keySet());
        continuation.removeAll(floors);
        return new Corridor(Collections.unmodifiableMap(cut), Set.copyOf(continuation));
    }

    private static void addFace(Set<BlockPos> cells, Vec3 center, Vec3 forward, int y) {
        Vec3 lateral = SwitchLayout.lateral(horizontal(forward));
        int samples = (int) Math.ceil(HALF_WIDTH * 2 / CLEARANCE_SAMPLE);
        for (int sample = 0; sample <= samples; sample++) {
            var base = TrackGeometry.cell(center.add(lateral.scale(-HALF_WIDTH + 2 * HALF_WIDTH * sample / samples))).atY(y);
            for (int height = 0; height < TrackWork.BORE_CUT_HEIGHT; height++) cells.add(base.above(height));
        }
    }

    private static Vec3 horizontal(Vec3 direction) { return direction.multiply(1, 0, 1).normalize(); }

    static TrackWork.@Nullable Issue build(ServerLevel level, ServerPlayer driver, TrainVehicle bore,
                                           Plan plan, List<TrainVehicle> trailing) {
        var issue = excavate(level, driver, bore, plan.root(), plan.corridor(), Set.copyOf(plan.railCells()), trailing, plan);
        if (issue == null) get(level).remove(plan);
        return issue;
    }

    static TrackWork.@Nullable Issue clearExisting(ServerLevel level, ServerPlayer driver, TrainVehicle bore,
                                                    RailNetwork.Position from, double to, List<TrainVehicle> trailing) {
        var rail = from.rail();
        var root = rail.root();
        var state = level.getBlockState(root);
        Corridor corridor;
        if (state.getBlock() instanceof TrackBlock track && supports(track.kind)) {
            corridor = CORRIDORS.computeIfAbsent(track.shape(state), CurvedTrackPlans::corridor);
        } else {
            if (!RailNetwork.isRail(state)) return null;
            double low = Math.clamp(Math.min(from.distance(), to), 0, rail.path().length);
            double high = Math.clamp(Math.max(from.distance(), to), 0, rail.path().length);
            if (high - low <= 1e-8) return null;
            var cells = new ArrayList<BlockPos>();
            rail.crosses(low, high, cell -> {
                cells.add(cell.subtract(root));
                return false;
            });
            if (cells.isEmpty()) return null;
            var section = rail.path().section(low, high);
            corridor = corridor(new TrackGeometry.Shape(cells, List.of(section)));
        }
        var cut = corridor.cut().keySet();
        boolean needsCut = cut.stream().anyMatch(offset -> {
            var cell = root.offset(offset);
            return TrackWork.needsExistingCut(level, cell) || !cut.contains(offset.above()) && BoreLining.roofLava(level, cell.above());
        });
        return needsCut ? excavate(level, driver, bore, root, corridor, Set.copyOf(rail.cells()), trailing, null) : null;
    }

    private static TrackWork.@Nullable Issue excavate(ServerLevel level, ServerPlayer driver, TrainVehicle bore,
                                                      BlockPos root, Corridor corridor, Set<BlockPos> tracks,
                                                      List<TrainVehicle> trailing, @Nullable Plan plan) {
        var freight = trailing.stream().map(car -> car.cargo).toList();
        var supplies = bore.boreSupplyCargo(level, freight);
        var inventory = new WorkCargo();
        boolean consumes = !driver.hasInfiniteMaterials();
        int trackBlocks = consumes && plan != null ? tracks.size() : 0;
        if (trackBlocks > 0) {
            var issue = TrackWork.stageBoreTrack(bore, supplies, inventory, trackBlocks, 0);
            if (issue != null) return issue;
        }
        var cut = new LinkedHashSet<BlockPos>();
        var changes = new LinkedHashMap<BlockPos, BlockState>();
        var wetRows = new LinkedHashSet<Integer>();
        var protectedFloors = new LinkedHashSet<BlockPos>();
        for (var entry : corridor.cut().entrySet()) {
            var cell = root.offset(entry.getKey());
            if (!level.isInWorldBounds(cell)) return TrackWork.at("bore_world_limit", cell);
            if (!level.isLoaded(cell)) return TrackWork.at("bore_unloaded", cell);
            var old = level.getBlockState(cell);
            if (plan == null ? TrackWork.installedRailwork(level, cell, old)
                : RailNetwork.isRail(old) && !tracks.contains(cell) && partOfApproach(level, plan, cell)) {
                protectedFloors.add(cell);
                changes.put(cell, old);
                continue;
            }
            cut.add(cell);
            changes.put(cell, Blocks.AIR.defaultBlockState());
            if (BoreLining.wet(level, cell)) wetRows.add(entry.getValue());
        }
        int stone = 0;
        var floors = new LinkedHashSet<BlockPos>();
        for (var track : tracks) {
            var floor = track.below();
            floors.add(floor);
            if (plan != null && (level.getBlockState(floor).is(Culvert.STREAMS) || !TrackBlock.supported(level, track))) {
                changes.put(floor, Blocks.COBBLESTONE.defaultBlockState());
                stone++;
            }
        }
        if (consumes && !inventory.supply(bore.supplies, TrainVehicle.STONE_SUPPLY, supplies, Items.COBBLESTONE, stone)) {
            return new TrackWork.Issue("bore_need_stone");
        }
        if (plan != null) TrackItem.addTrack(level, plan.kind(), plan.placement(), changes);
        var wetCut = new LinkedHashMap<BlockPos, Integer>();
        for (var entry : corridor.cut().entrySet()) {
            var cell = root.offset(entry.getKey());
            if (wetRows.contains(entry.getValue()) && cut.contains(cell)) wetCut.put(cell, entry.getValue());
        }
        var continuation = new LinkedHashSet<BlockPos>();
        for (var cell : corridor.continuation()) continuation.add(root.offset(cell));
        var lining = BoreLining.seal(level, cut, wetCut, continuation, floors, changes);
        if (consumes) {
            var issue = BoreLining.supply(bore, supplies, inventory, lining, changes);
            if (issue != null) return issue;
        }
        var cargo = new ArrayList<>(freight);
        cargo.add(bore.cargo);
        cargo.add(bore.overflow);
        protectedFloors.addAll(floors);
        changes.entrySet().removeIf(entry -> level.getBlockState(entry.getKey()) == entry.getValue());
        return TrackWork.finishExcavation(level, driver, bore, root, cut, changes, inventory, cargo, protectedFloors, trackBlocks);
    }

    static boolean partOfApproach(Level level, Plan plan, BlockPos cell) {
        for (var route : RailNetwork.physicalRailsAt(level, cell)) {
            if (plan.joins(route.end(false), horizontal(route.path().tangent(0)).scale(-1))
                || plan.joins(route.end(true), horizontal(route.path().tangent(route.path().length)))) return true;
        }
        return false;
    }
}
