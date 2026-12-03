package org.ja4.trainmod;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.syncher.SynchedEntityData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.DismountHelper;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class StationSeat extends Entity {
    private static final Map<ServerLevel, Map<BlockPos, WeakReference<StationSeat>>> OCCUPIED = new WeakHashMap<>();
    private @Nullable BlockPos bench;

    StationSeat(EntityType<? extends StationSeat> type, Level level) {
        super(type, level);
        noPhysics = true;
    }

    static void sit(ServerLevel level, BlockPos pos, Direction front, boolean low, Player player) {
        if (player.isPassenger()) return;
        var seats = OCCUPIED.computeIfAbsent(level, unused -> new HashMap<>());
        var claim = seats.get(pos);
        var riderSeat = claim == null ? null : claim.get();
        if (riderSeat != null && !riderSeat.isRemoved() && riderSeat.isVehicle()
            || !level.getEntitiesOfClass(StationSeat.class, new AABB(pos).expandTowards(0, -0.5, 0),
                seat -> pos.equals(seat.bench) && seat.isVehicle()).isEmpty()) return;
        var seat = new StationSeat(Trainmod.STATION_SEAT.get(), level);
        seat.bench = pos.immutable();
        var center = Vec3.upFromBottomCenterOf(pos, StationGeometry.BENCH_HEIGHT / 16 - (low ? 0.5 : 0));
        seat.setPos(center);
        seat.setYRot(front.toYRot());
        if (!level.addFreshEntity(seat)) return;
        if (player.startRiding(seat)) seats.put(seat.bench, new WeakReference<>(seat));
        else seat.discard();
    }

    @Override
    public void onRemovedFromLevel() {
        super.onRemovedFromLevel();
        if (level() instanceof ServerLevel server) {
            var seats = OCCUPIED.get(server);
            if (seats != null) seats.computeIfPresent(bench, (pos, claim) -> claim.get() == this ? null : claim);
        }
    }

    @Override
    public void tick() {
        super.tick();
        if (!level().isClientSide()) {
            if (!isVehicle() || bench == null || !level().getBlockState(bench).is(Trainmod.STATION_BENCH)) {
                discard();
            } else {
                var state = level().getBlockState(bench);
                setPos(Vec3.upFromBottomCenterOf(bench, StationGeometry.BENCH_HEIGHT / 16
                    - (state.getValue(StationFurniture.LOW) ? 0.5 : 0)));
            }
        }
    }

    @Override
    protected Vec3 getPassengerAttachmentPoint(Entity passenger, EntityDimensions dimensions, float partialTick) {
        return Vec3.ZERO;
    }

    @Override
    public Vec3 getDismountLocationForPassenger(LivingEntity passenger) {
        var front = Direction.fromYRot(getYRot());
        for (var side : new Direction[]{front, front.getClockWise(), front.getCounterClockWise()}) {
            var spot = DismountHelper.findSafeDismountLocation(passenger.getType(), level(),
                (bench == null ? blockPosition() : bench).relative(side), true);
            if (spot != null) return spot;
        }
        return super.getDismountLocationForPassenger(passenger);
    }

    @Override
    public boolean isIgnoringBlockTriggers() { return true; }
    @Override
    public PushReaction getPistonPushReaction() { return PushReaction.IGNORE_ENTITY; }
    @Override
    public boolean hurtServer(ServerLevel level, DamageSource source, float damage) { return false; }
    @Override
    protected void defineSynchedData(SynchedEntityData.Builder data) {}
    @Override
    protected void readAdditionalSaveData(ValueInput input) { bench = input.read("bench", BlockPos.CODEC).orElse(blockPosition()); }
    @Override
    protected void addAdditionalSaveData(ValueOutput output) { output.storeNullable("bench", BlockPos.CODEC, bench); }
}
