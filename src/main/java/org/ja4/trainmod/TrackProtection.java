package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

final class TrackProtection {
    enum Status {
        OPEN("", 0), OUT_OF_SERVICE("Track out of service", 0xff8bd5ff),
        PROTECTED("Blue protection", 0xff3574d5);

        final String description;
        final int color;

        Status(String description, int color) {
            this.description = description;
            this.color = color;
        }

        Status merge(Status other) { return ordinal() >= other.ordinal() ? this : other; }
    }

    private TrackProtection() {}

    static boolean signed(Level level, BlockPos cell) {
        return TracksideBoard.marks(level, cell, TracksideBoard.Kind.BLUE);
    }

    static Status status(ServerLevel level, RailNetwork.Rail rail, double from, double to) {
        if (rail.crosses(from, to, cell -> signed(level, cell))) return Status.PROTECTED;
        return rail.blocks(from, to) || rail.unballasted(level, from, to) ? Status.OUT_OF_SERVICE : Status.OPEN;
    }

    static Status status(ServerLevel level, RailOccupancy.Range range) {
        if (level.isLoaded(range.root()) && !RailNetwork.isRail(level.getBlockState(range.root())))
            return Status.OUT_OF_SERVICE;
        Status status = Status.OPEN;
        for (var rail : RailNetwork.physicalRailsAt(level, range.root())) {
            if (range.route() < 0) status = status.merge(status(level, rail, 0, rail.path().length));
            else if (range.route() == rail.route()) return status(level, rail, range.first(), range.last());
        }
        return status;
    }

    static boolean manualEntryAllowed(Level level, BlockPos cell, @Nullable BlockPos destination) {
        return cell.equals(destination) || !signed(level, cell);
    }

    static List<RailOccupancy.Range> activeWork(ServerLevel level) {
        var work = new ArrayList<RailOccupancy.Range>();
        for (var entity : level.getAllEntities()) if (entity instanceof TrainVehicle car && car.maintenanceActive())
            work.addAll(RailOccupancy.train(level, car));
        return work;
    }

    static boolean worksOn(ServerLevel level, RailRouting.Span span, List<RailOccupancy.Range> work) {
        return RailOccupancy.intersects(level, List.of(RailOccupancy.exactRange(level, span)), work);
    }
}
