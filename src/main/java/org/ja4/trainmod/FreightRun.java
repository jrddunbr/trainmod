package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import org.jspecify.annotations.Nullable;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

final class FreightRun {
    final FreightSchedule.Route route;
    private final List<Integer> rotation;
    List<UUID> consist = List.of();
    int step;
    int site = -1;
    @Nullable BlockPos machine;
    boolean resolved;
    int spot;
    int elapsed = -1;
    boolean committed;
    boolean abandoning;

    FreightRun(FreightSchedule.Route route) {
        this.route = route;
        rotation = new ArrayList<>(Collections.nCopies(route.steps().size(), -1));
    }

    boolean finished() { return step >= route.steps().size(); }

    FreightSchedule.Step current() { return route.steps().get(step); }

    FreightSchedule.Site selected() { return current().sites().get(site); }

    int candidate(int index) {
        int first = current().roundRobin() ? rotation.get(step) + 1 : 0;
        return (first + index) % current().sites().size();
    }

    void resetVisit() {
        site = -1;
        machine = null;
        resolved = false;
        spot = 0;
        elapsed = -1;
        committed = false;
        abandoning = false;
    }

    void completeVisit() {
        rotation.set(step, site);
        step++;
        if (finished() && route.loop()) step = 0;
        resetVisit();
    }

    void restart(List<UUID> cars) {
        step = 0;
        consist = cars;
        resetVisit();
    }

    void load(ValueInput input) {
        step = Math.clamp(input.getIntOr("FreightStep", 0), 0, route.steps().size());
        var saved = input.read("FreightRotation", Codec.INT.listOf()).orElse(List.of());
        for (int i = 0; i < Math.min(saved.size(), rotation.size()); i++)
            rotation.set(i, Math.clamp(saved.get(i), -1, route.steps().get(i).sites().size() - 1));
        if (finished()) return;
        site = Math.clamp(input.getIntOr("FreightSite", -1), -1, current().sites().size() - 1);
        machine = input.read("FreightMachine", BlockPos.CODEC).orElse(null);
        resolved = input.getBooleanOr("FreightBerthResolved", false);
        spot = Math.clamp(input.getIntOr("FreightSpot", 0), 0, 24);
        elapsed = Math.clamp(input.getIntOr("FreightElapsed", -1), -1, FreightSchedule.MAX_WAIT_SECONDS * 20);
        committed = site >= 0 && input.getBooleanOr("FreightCommitted", false);
        abandoning = site >= 0 && !committed && input.getBooleanOr("FreightAbandoning", false);
        consist = input.read("FreightConsist", UUIDUtil.CODEC.listOf()).orElse(List.of());
    }

    void save(ValueOutput output) {
        output.store("FreightSchedule", FreightSchedule.Route.CODEC, route);
        output.store("FreightRotation", Codec.INT.listOf(), rotation);
        output.store("FreightConsist", UUIDUtil.CODEC.listOf(), consist);
        output.putInt("FreightStep", step);
        output.putInt("FreightSite", site);
        if (machine != null) output.store("FreightMachine", BlockPos.CODEC, machine);
        if (resolved) output.putBoolean("FreightBerthResolved", true);
        output.putInt("FreightSpot", spot);
        output.putInt("FreightElapsed", elapsed);
        output.putBoolean("FreightCommitted", committed);
        output.putBoolean("FreightAbandoning", abandoning);
    }
}
