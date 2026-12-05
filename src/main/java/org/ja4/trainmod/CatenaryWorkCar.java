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

/** Installs cantilevers using the same attachments as hand-placed catenary. */
final class CatenaryWorkCar {
    private static final double SPACING = 8;
    private static final double MAST_RADIUS = 0.22;
    private static final double MAX_HALF_WIDTH = TrainVehicle.Kind.TUNNEL_BORE.width / 2.0;
    private static final double MAX_HALF_LENGTH = TrainVehicle.Kind.TUNNEL_BORE.length / 2.0;
    private static final double MAX_HEIGHT = TrainVehicle.Kind.TUNNEL_BORE.height;
    private static final double MAST_HEIGHT = 4;
    private static final double SAMPLE_STEP = 0.25;
    private static final int SITE_REACH = 6;

    record Site(BlockPos pole, BlockState state) {}
    private record Route(BlockPos root, int index) {}
    private record Parallel(BlockPos cell, RailNetwork.Rail rail, double distance) {}

    private @Nullable TreecuttersWorker operator;
    private @Nullable BlockPos previousTrack;
    private int previousRoute = -1;

    static boolean isPoleKit(ItemStack stack) {
        return stack.is(Trainmod.CATENARY_SINGLE.asItem()) || stack.is(Trainmod.CATENARY_DOUBLE.asItem());
    }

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
        var site = findSite(level, position, track, car.cargo.countItem(Trainmod.CATENARY_SINGLE.asItem()) > 0,
            car.cargo.countItem(Trainmod.CATENARY_DOUBLE.asItem()) > 0);
        if (site == null || !level.mayInteract(actor, site.pole())
            || actor.blockActionRestricted(level, site.pole(), actor.gameMode())
            || !TrackWork.apply(level, actor, Map.of(site.pole(), site.state()), level.getBlockState(site.pole().below()))) return;
        for (int slot = 0; slot < car.cargo.getContainerSize(); slot++) {
            if (car.cargo.getItem(slot).is(site.state().getBlock().asItem())) {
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
        return findSite(level, position, track, true, true);
    }

    private static @Nullable Site findSite(ServerLevel level, RailNetwork.Position position, BlockPos track,
                                           boolean singleKits, boolean doubleKits) {
        for (int x : new int[]{-SITE_REACH, SITE_REACH}) {
            for (int z : new int[]{-SITE_REACH, SITE_REACH}) {
                if (!level.isLoaded(track.offset(x, 0, z))) return null;
            }
        }
        var rails = RailNetwork.physicalRailsAt(level, track);
        var route = rails.stream().filter(rail -> rail.root().equals(position.rail().root())
            && rail.route() == position.rail().route()).findFirst().orElse(null);
        if (route == null || route.broken().contains(track)) return null;
        double along = Catenary.project(route, TrackGeometry.origin(track));
        Vec3 forward = position.tangent().multiply(1, 0, 1).normalize();
        var parallel = parallelTrack(level, track, route, forward);
        boolean supported = Catenary.supportWithin(level, route, along, SPACING - 0.25);
        if (parallel != null) {
            if (!doubleKits || supported && Catenary.supportWithin(level, parallel.rail(), parallel.distance(), SPACING - 0.25)) return null;
            return doubleSite(level, track, route, along, parallel);
        }
        if (!singleKits || supported) return null;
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
                if (reaches(contacts, route, along) && clear(level, pole, contacts, neighboringRails)) return new Site(pole, state);
            }
        }
        return null;
    }

    private static @Nullable Parallel parallelTrack(ServerLevel level, BlockPos track, RailNetwork.Rail route, Vec3 forward) {
        if (!straightAlong(route, forward)) return null;
        var advance = new BlockPos((int) Math.round(forward.x), 0, (int) Math.round(forward.z));
        boolean diagonal = advance.getX() != 0 && advance.getZ() != 0;
        var lateral = new BlockPos(advance.getZ(), 0, -advance.getX());
        int separation = CatenaryTower.Kind.DOUBLE.reach(1, diagonal) - CatenaryTower.Kind.DOUBLE.reach(0, diagonal);
        for (int side : new int[]{1, -1}) {
            BlockPos other = track.offset(lateral.multiply(side * separation));
            var companion = alignedTrack(level, other, forward, route);
            if (companion == null) continue;
            int adjacentPairs = 0;
            for (int direction : new int[]{-1, 1}) {
                for (int step = 1; step <= 2; step++) {
                    var offset = advance.multiply(step * direction);
                    if (!parallelRow(level, track.offset(offset), other.offset(offset), forward)) break;
                    adjacentPairs++;
                }
            }
            if (adjacentPairs >= 2) return new Parallel(other, companion, Catenary.project(companion, TrackGeometry.origin(other)));
        }
        return null;
    }

    private static boolean parallelRow(ServerLevel level, BlockPos first, BlockPos second, Vec3 forward) {
        for (int rise : new int[]{0, 1, -1}) {
            var rail = alignedTrack(level, first.above(rise), forward, null);
            if (rail != null && alignedTrack(level, second.above(rise), forward, rail) != null) return true;
        }
        return false;
    }

    private static RailNetwork.@Nullable Rail alignedTrack(ServerLevel level, BlockPos cell, Vec3 forward,
                                                            RailNetwork.@Nullable Rail excluded) {
        var center = TrackGeometry.origin(cell);
        for (var rail : RailNetwork.physicalRailsAt(level, cell)) {
            if (!straightAlong(rail, forward) || rail.broken().contains(cell) || excluded != null && sameRoute(rail, excluded)) continue;
            var point = rail.point(Catenary.project(rail, center));
            if (point.subtract(center).horizontalDistance() >= 0.1) continue;
            if (excluded == null || Math.abs(point.y - excluded.point(Catenary.project(excluded, center)).y) < 0.05) return rail;
        }
        return null;
    }

    private static boolean straightAlong(RailNetwork.Rail rail, Vec3 forward) {
        var start = rail.path().endpoint(false);
        var side = new Vec3(forward.z, 0, -forward.x);
        var chord = rail.path().endpoint(true).subtract(start).multiply(1, 0, 1).normalize();
        return Math.abs(chord.dot(forward)) > 0.999
            && rail.path().points().stream().allMatch(point -> Math.abs(point.subtract(start).dot(side)) < 0.01);
    }

    private static @Nullable Site doubleSite(ServerLevel level, BlockPos track, RailNetwork.Rail route, double along, Parallel other) {
        var delta = other.cell().subtract(track);
        boolean diagonal = delta.getX() != 0 && delta.getZ() != 0;
        var neighboringRails = neighboringRails(level, track);
        for (BlockPos near : List.of(track, other.cell())) {
            var toward = near.equals(track) ? delta : delta.multiply(-1);
            var step = new BlockPos(Integer.signum(toward.getX()), 0, Integer.signum(toward.getZ()));
            for (var facing : Direction.Plane.HORIZONTAL) {
                if (!CatenaryTower.armStep(facing, diagonal).equals(step)) continue;
                var state = Trainmod.CATENARY_DOUBLE.get().defaultBlockState().setValue(CatenaryTower.FACING, facing)
                    .setValue(CatenaryTower.DIAGONAL, diagonal);
                var pole = near.offset(step.multiply(-CatenaryTower.Kind.DOUBLE.reach(0, diagonal)));
                if (!openMast(level, pole)) continue;
                var contacts = Catenary.attachments(level, pole, state);
                if (reaches(contacts, route, along) && reaches(contacts, other.rail(), other.distance())
                    && clear(level, pole, contacts, neighboringRails)) return new Site(pole, state);
            }
        }
        return null;
    }

    private static boolean reaches(List<Catenary.Attachment> contacts, RailNetwork.Rail rail, double along) {
        return contacts.stream().anyMatch(contact -> sameRoute(contact.rail(), rail) && Math.abs(contact.distance() - along) <= 0.75);
    }

    private static boolean sameRoute(RailNetwork.Rail first, RailNetwork.Rail second) {
        return first.route() == second.route() && first.root().equals(second.root());
    }

    private static boolean openMast(ServerLevel level, BlockPos pole) {
        if (!level.isLoaded(pole.below()) || !TrackBlock.supported(level, pole)) return false;
        for (int y = 0; y < MAST_HEIGHT; y++) {
            BlockPos pos = pole.above(y);
            if (!level.isInWorldBounds(pos) || !level.getWorldBorder().isWithinBounds(pos)
                || !level.isLoaded(pos) || !level.getBlockState(pos).isAir()
                || RailwayBlocks.Stand.connection(level, pos) != null) return false;
        }
        return true;
    }

    private static Iterable<RailNetwork.Rail> neighboringRails(ServerLevel level, BlockPos track) {
        var routes = new HashMap<Route, RailNetwork.Rail>();
        for (BlockPos pos : BlockPos.betweenClosed(track.offset(-SITE_REACH, -3, -SITE_REACH), track.offset(SITE_REACH, 4, SITE_REACH))) {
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
