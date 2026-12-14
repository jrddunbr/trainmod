package org.ja4.trainmod;

import java.util.ArrayList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.Items;

final class BallastCrusher {
    private static final int TICKS_PER_SECOND = 20;
    private static final int BLOCKS_PER_SECOND = 12;
    private static final int DIESEL_TICKS_PER_BLOCK = 20;

    private BallastCrusher() {}

    static boolean scheduled(long tick) {
        int phase = Math.floorMod(tick, TICKS_PER_SECOND);
        return (phase + 1) * BLOCKS_PER_SECOND / TICKS_PER_SECOND > phase * BLOCKS_PER_SECOND / TICKS_PER_SECOND;
    }

    static boolean process(ServerLevel level, TrainVehicle car, VehicleFuel fuel) {
        var inputs = car.workCargo(level);
        var job = new WorkCargo();
        if (!job.supply(inputs, Items.COBBLESTONE, 1) && !job.supply(inputs, Items.GRAVEL, 1)) return false;

        var outputs = new ArrayList<SimpleContainer>();
        for (var coupled : car.loadedTrain(level)) {
            if (coupled.isAlive() && coupled.kind == TrainVehicle.Kind.BALLAST_CAR
                && coupled.ballastMode() != TrainVehicle.BallastMode.NETHER) outputs.add(coupled.cargo);
        }
        outputs.add(car.cargo);
        if (!job.collect(outputs, Trainmod.BALLAST.asItem().getDefaultInstance())
            || !fuel.burnDiesel(car.supplies, DIESEL_TICKS_PER_BLOCK)) {
            return false;
        }
        job.commit();
        return true;
    }
}
