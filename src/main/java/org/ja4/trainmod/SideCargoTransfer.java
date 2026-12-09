package org.ja4.trainmod;

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class SideCargoTransfer {
    private static final int REACH = 4;

    private SideCargoTransfer() {}

    static @Nullable TrainVehicle nearbyCar(ServerLevel level, BlockPos crate, Predicate<TrainVehicle> accepts) {
        var bounds = new AABB(crate).inflate(REACH, 1, REACH);
        var origin = Vec3.atCenterOf(crate);
        TrainVehicle nearest = null;
        double best = Double.POSITIVE_INFINITY;
        for (var car : level.getEntitiesOfClass(TrainVehicle.class, bounds, accepts)) {
            double distance = car.position().distanceToSqr(origin);
            if (distance < best && car.stationaryForTransfer(level) && besideTrack(level, crate, car.cursor(), car.stockLength())) {
                nearest = car;
                best = distance;
            }
        }
        return nearest;
    }

    static RailNetwork.@Nullable Position freightSpot(ServerLevel level, BlockPos crate) {
        for (int reach = 1; reach <= REACH; reach++) {
            for (int height : new int[]{0, -1, 1}) {
                for (Direction across : Direction.Plane.HORIZONTAL) {
                    var cell = crate.relative(across, reach).above(height);
                    if (!level.isLoaded(cell)) continue;
                    var rail = RailNetwork.railAt(level, cell);
                    if (rail == null || !rail.levelStraight()) continue;
                    double at = rail.project(TrackGeometry.origin(cell));
                    if (Math.abs(rail.path().tangent(at).dot(Vec3.atLowerCornerOf(across.getUnitVec3i()))) < 0.001)
                        return new RailNetwork.Position(rail, at, 1);
                }
            }
        }
        return null;
    }

    static boolean besideTrack(ServerLevel level, BlockPos crate, RailNetwork.@Nullable Position cursor, double stockLength) {
        if (cursor == null || !cursor.rail().levelStraight()) return false;
        var tangent = cursor.tangent();
        if (Math.max(Math.abs(tangent.x), Math.abs(tangent.z)) < 0.999) return false;
        Direction along = Math.abs(tangent.x) > 0.999 ? Direction.EAST : Direction.SOUTH;
        Direction towardCrate = along.getClockWise();
        var track = cursor.trackCell();
        if (track == null || Math.abs(crate.getY() - track.getY()) > 1) return false;
        int across = (crate.getX() - track.getX()) * towardCrate.getStepX()
            + (crate.getZ() - track.getZ()) * towardCrate.getStepZ();
        if (across == 0 || Math.abs(across) > REACH) return false;
        if (across < 0) towardCrate = towardCrate.getOpposite();
        var axis = along.getAxis();
        var point = cursor.point();
        double center = axis.choose(point.x, point.y, point.z);
        double crateCenter = axis.choose(crate.getX(), crate.getY(), crate.getZ()) + 0.5;
        double halfLength = stockLength / 2;
        if (Math.abs(center - crateCenter) > halfLength + 1) return false;
        int first = (int) Math.floor(center - halfLength + 1e-6);
        int last = (int) Math.floor(center + halfLength - 1e-6);
        int trackAlong = axis.choose(track.getX(), track.getY(), track.getZ());
        return alongPlatform(level, track.relative(along, first - trackAlong), along, towardCrate,
            last - first + 1, Math.abs(across));
    }

    private static boolean alongPlatform(ServerLevel level, BlockPos start, Direction along, Direction across,
                                         int length, int width) {
        boolean hasPlatform = false;
        for (int offset = 1; offset <= width; offset++) {
            for (int height = -1; height <= 1; height++) {
                boolean continuousEdge = true;
                var edgeStart = start.relative(across, offset).above(height);
                for (int row = 0; row < length; row++) {
                    var cell = edgeStart.relative(along, row);
                    if (!level.isLoaded(cell)) return false;
                    var state = level.getBlockState(cell);
                    hasPlatform |= StationFurniture.isPlatformSlab(state);
                    continuousEdge &= StationFurniture.isPlatformEdge(state, across.getOpposite());
                }
                if (continuousEdge) return true;
            }
        }
        // A free-standing crate can work track without a platform. A platform needs a complete edge next to the car.
        return !hasPlatform;
    }
}
