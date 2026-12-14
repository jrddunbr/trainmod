package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;

record BridgeAlignment(int dx, int dz) {
    BridgeAlignment(Direction direction) {
        this(direction.getStepX(), direction.getStepZ());
    }

    BridgeAlignment(Vec3 heading) {
        this((int) Math.round(heading.x), (int) Math.round(heading.z));
    }

    boolean diagonal() { return dx != 0 && dz != 0; }

    Direction.Axis axis() { return dz == 0 ? Direction.Axis.X : Direction.Axis.Z; }

    Direction.Axis girderAxis() { return diagonal() && dx != dz ? Direction.Axis.X : axis(); }

    Direction across() { return WideGirder.across(axis()); }

    BridgeAlignment opposite() { return new BridgeAlignment(-dx, -dz); }

    BlockPos row(BlockPos start, int offset) { return start.offset(dx * offset, 0, dz * offset); }

    boolean matches(Vec3 heading) {
        return Math.abs(dx * heading.x + dz * heading.z) > Math.hypot(dx, dz) - 0.001 && Math.abs(heading.y) < 1e-5;
    }

    int rotation() {
        return Math.floorMod((int) Math.round(Math.atan2(-dx, dz) / (Math.PI / 8)), 8);
    }
}
