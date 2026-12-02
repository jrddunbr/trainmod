package org.ja4.trainmod;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

/** Selects and installs a single-track cantilever using the same attachments as hand-placed catenary. */
final class CatenaryWorkCar {
    private static final double SPACING = 8;
    private static final double MAST_RADIUS = 0.22;
    private static final double MAX_HALF_WIDTH = TrainVehicle.Kind.TUNNEL_BORE.width / 2.0;
    private static final double MAX_HALF_LENGTH = TrainVehicle.Kind.TUNNEL_BORE.length / 2.0;
    private static final double MAX_HEIGHT = TrainVehicle.Kind.TUNNEL_BORE.height;
    private static final double MAST_HEIGHT = 4;
    private static final double SAMPLE_STEP = 0.25;

    record Site(BlockPos pole, BlockState state) {}
    private record Route(BlockPos root, int index) {}

    private @Nullable TreecuttersWorker operator;
    private @Nullable BlockPos previousTrack;
    private int previousRoute = -1;

    static boolean isPoleKit(ItemStack stack) { return stack.is(Trainmod.CATENARY_SINGLE.asItem()); }

    void tick(ServerLevel level, TrainVehicle car, RailNetwork.@Nullable Position position, ServerPlayer actor) {
        if (operator == null || !operator.isAlive() || operator.getVehicle() != car) {
            stop();
            // A saved passenger can already be seated when the car's first tick runs after loading.
            if (car.getFirstPassenger() instanceof TreecuttersWorker seated) {
                operator = seated;
            } else {
                var worker = new TreecuttersWorker(Trainmod.TREECUTTERS_WORKER.get(), level);
                worker.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                worker.setCustomName(Component.translatable("entity.trainmod.crane_operator"));
                worker.setPos(car.position().add(0, 0.55, 0));
                worker.setYRot(car.getYRot() + 180);
                if (!level.addFreshEntity(worker)) return;
                if (!worker.startRiding(car, true, true)) {
                    worker.discard();
                    return;
                }
                operator = worker;
            }
        }
        BlockPos track = position == null ? null : position.trackCell();
        if (track == null || car.craneKits() == 0) return;
        int route = position.rail().route();
        if (track.equals(previousTrack) && route == previousRoute && level.getGameTime() % 20 != 0) return;
        previousTrack = track;
        previousRoute = route;
        var site = findSite(level, position, track);
        if (site == null || !level.mayInteract(actor, site.pole())
            || !TrackWork.apply(level, actor, Map.of(site.pole(), site.state()), level.getBlockState(site.pole().below()))) return;
        for (int slot = 0; slot < car.cargo.getContainerSize(); slot++) {
            if (isPoleKit(car.cargo.getItem(slot))) {
                car.cargo.removeItem(slot, 1);
                break;
            }
        }
        operator.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(site.pole()));
        car.cranePlaced(new VehicleHitboxes.Frame(car.position(), car.getYRot(), car.getXRot(), 0)
            .local(Vec3.atCenterOf(site.pole())).x > 0);
    }

    void stop() {
        if (operator != null) operator.discard();
        operator = null;
        previousTrack = null;
        previousRoute = -1;
    }

    static @Nullable Site findSite(ServerLevel level, RailNetwork.Position position, BlockPos track) {
        for (int x : new int[]{-4, 4}) {
            for (int z : new int[]{-4, 4}) {
                if (!level.isLoaded(track.offset(x, 0, z))) return null;
            }
        }
        var rails = RailNetwork.physicalRailsAt(level, track);
        var route = rails.stream().filter(rail -> rail.root().equals(position.rail().root())
            && rail.route() == position.rail().route()).findFirst().orElse(null);
        if (route == null || route.broken().contains(track)) return null;
        double along = Catenary.project(route, TrackGeometry.origin(track));
        if (Catenary.supportWithin(level, route, along, SPACING - 0.25)) return null;
        Vec3 forward = position.tangent().multiply(1, 0, 1).normalize();
        Vec3 side = new Vec3(forward.z, 0, -forward.x);
        var orientations = java.util.stream.Stream.of(false, true).flatMap(diagonal ->
            Direction.Plane.HORIZONTAL.stream().map(facing -> Trainmod.CATENARY_SINGLE.get().defaultBlockState()
                .setValue(CatenaryTower.FACING, facing).setValue(CatenaryTower.DIAGONAL, diagonal)))
            .sorted(Comparator.<BlockState>comparingDouble(state ->
                -Math.abs(side.dot(Vec3.atLowerCornerOf(CatenaryTower.armStep(state)).normalize()))))
            .toList();
        var neighboringRails = neighboringRails(level, track);
        for (int reach : new int[]{1, 2}) {
            for (BlockState state : orientations) {
                BlockPos pole = track.offset(CatenaryTower.armStep(state).multiply(-reach));
                if (!openMast(level, pole)) continue;
                var contacts = Catenary.attachments(level, pole, state);
                for (var contact : contacts) {
                    if (!contact.rail().root().equals(route.root()) || contact.rail().route() != route.route()
                        || Math.abs(contact.distance() - along) > 0.75) continue;
                    if (clear(level, pole, contacts, neighboringRails)) return new Site(pole, state);
                }
            }
        }
        return null;
    }

    private static boolean openMast(ServerLevel level, BlockPos pole) {
        if (!level.isLoaded(pole.below()) || !TrackBlock.supported(level, pole)) return false;
        for (int y = 0; y < MAST_HEIGHT; y++) {
            BlockPos pos = pole.above(y);
            if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !level.isLoaded(pos) || !level.getBlockState(pos).isAir()) return false;
        }
        return true;
    }

    private static Iterable<RailNetwork.Rail> neighboringRails(ServerLevel level, BlockPos track) {
        var routes = new HashMap<Route, RailNetwork.Rail>();
        for (BlockPos pos : BlockPos.betweenClosed(track.offset(-4, -3, -4), track.offset(4, 4, 4))) {
            if (!level.isLoaded(pos) || !RailNetwork.isRail(level.getBlockState(pos))) continue;
            for (var rail : RailNetwork.physicalRailsAt(level, pos)) {
                routes.putIfAbsent(new Route(rail.root(), rail.route()), rail);
            }
        }
        return routes.values();
    }

    private static boolean clear(ServerLevel level, BlockPos pole, List<Catenary.Attachment> contacts,
                                 Iterable<RailNetwork.Rail> neighboringRails) {
        Vec3 mast = Vec3.atBottomCenterOf(pole);
        var footprint = new AABB(mast.x - MAST_RADIUS, mast.y, mast.z - MAST_RADIUS, mast.x + MAST_RADIUS,
            mast.y + MAST_HEIGHT, mast.z + MAST_RADIUS);
        if (!level.getEntities((Entity) null, footprint, entity -> entity instanceof TrainVehicle
            || entity instanceof net.minecraft.world.entity.vehicle.minecart.AbstractMinecart
            || entity instanceof net.minecraft.world.entity.LivingEntity).isEmpty()) return false;
        for (var rail : neighboringRails) {
            if (foulsMast(level, rail, mast)) return false;
        }
        for (var contact : contacts) {
            Vec3 head = contact.contact();
            Vec3 base = new Vec3(mast.x, head.y + 0.25, mast.z);
            Vec3 end = head.add(0, 0.25, 0);
            Vec3 across = end.subtract(base).normalize();
            double length = base.distanceTo(end) + 0.15;
            int samples = (int) Math.ceil(length / SAMPLE_STEP);
            for (int step = 1; step <= samples; step++) {
                Vec3 point = base.add(across.scale(length * step / samples));
                BlockPos cell = BlockPos.containing(point);
                if (!level.isLoaded(cell) || !level.getBlockState(cell).getCollisionShape(level, cell).isEmpty()) return false;
                for (var rail : neighboringRails) {
                    double at = Catenary.project(rail, point);
                    Vec3 trackPoint = rail.point(at);
                    double rise = Math.abs(rail.path().tangent(at).y) * MAX_HALF_LENGTH;
                    if (trackPoint.subtract(point).horizontalDistance() < MAX_HALF_WIDTH + 0.10
                        && trackPoint.y - rise <= point.y && trackPoint.y + MAX_HEIGHT + rise + 0.12 >= point.y) return false;
                }
            }
        }
        return true;
    }

    private static boolean foulsMast(ServerLevel level, RailNetwork.Rail rail, Vec3 mast) {
        double center = Catenary.project(rail, mast);
        double length = MAX_HALF_LENGTH + MAST_RADIUS;
        double bank = level.getBlockState(rail.root()).getBlock() instanceof TrackBlock track && track.kind.bankedCurve()
            ? CurveBanking.MAX_SLOPE : 0;
        double width = MAX_HALF_WIDTH + bank * MAX_HEIGHT;
        double low = Math.max(0, center - length - 0.5);
        double high = Math.min(rail.path().length, center + length + 0.5);
        int samples = Math.max(1, (int) Math.ceil((high - low) / SAMPLE_STEP));
        for (int i = 0; i <= samples; i++) {
            double at = low + (high - low) * i / samples;
            Vec3 track = rail.point(at);
            Vec3 slope = rail.path().tangent(at);
            double overhang = Math.abs(slope.y) * MAX_HALF_LENGTH + bank * MAX_HALF_WIDTH;
            if (track.y + MAX_HEIGHT + overhang <= mast.y || track.y - overhang >= mast.y + MAST_HEIGHT) continue;
            Vec3 delta = mast.subtract(track);
            Vec3 tangent = slope.multiply(1, 0, 1).normalize();
            double footing = MAST_RADIUS * (Math.abs(tangent.x) + Math.abs(tangent.z));
            if (Math.abs(tangent.dot(delta)) < length + Math.abs(slope.y) * MAX_HEIGHT
                && Math.abs(tangent.x * delta.z - tangent.z * delta.x) < width + footing) return true;
        }
        return false;
    }
}
