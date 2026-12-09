package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

final class FreightSchedule extends Item {
    enum Wait implements net.minecraft.util.StringRepresentable {
        TIMED, FULL, EMPTY;

        static final Codec<Wait> CODEC = net.minecraft.util.StringRepresentable.fromEnum(Wait::values);

        @Override
        public String getSerializedName() { return name().toLowerCase(java.util.Locale.ROOT); }
    }

    record Site(BlockPos pos, Optional<UUID> sign, boolean redstone) {
        static final Codec<Site> CODEC = RecordCodecBuilder.create(i -> i.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(Site::pos),
            UUIDUtil.CODEC.optionalFieldOf("sign").forGetter(Site::sign),
            Codec.BOOL.optionalFieldOf("redstone", false).forGetter(Site::redstone)
        ).apply(i, Site::new));

        String name(ServerLevel level) {
            return sign.flatMap(id -> Optional.ofNullable(StationDestinations.get(level).cabById(id)))
                .or(() -> Optional.ofNullable(StationDestinations.get(level).at(pos)))
                .map(StationDestinations.Stop::name).orElseGet(pos::toShortString);
        }
    }

    record Step(boolean loading, boolean roundRobin, Wait waitFor, int seconds, boolean departOnTimeout, List<Site> sites) {
        Step {
            sites = List.copyOf(sites);
            seconds = Math.clamp(seconds, waitFor == Wait.TIMED ? 1 : 0, MAX_WAIT_SECONDS);
        }

        static final Codec<Step> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.fieldOf("loading").forGetter(Step::loading),
            Codec.BOOL.optionalFieldOf("round_robin", false).forGetter(Step::roundRobin),
            Wait.CODEC.fieldOf("wait").forGetter(Step::waitFor),
            Codec.INT.fieldOf("seconds").forGetter(Step::seconds),
            Codec.BOOL.optionalFieldOf("depart_on_timeout", false).forGetter(Step::departOnTimeout),
            Site.CODEC.listOf().fieldOf("sites").forGetter(Step::sites)
        ).apply(i, Step::new));
    }

    static final int MAX_WAIT_SECONDS = 86400;
    static final int MAX_STEPS = 32;
    static final int MAX_SITES = 16;

    record Route(Identifier dimension, String name, boolean loop, List<Step> steps) {
        Route {
            steps = List.copyOf(steps);
            name = Timetable.cleanName(name);
            if (name.isEmpty()) name = "Freight Schedule";
        }

        static final Codec<Route> CODEC = RecordCodecBuilder.create(i -> i.group(
            Identifier.CODEC.fieldOf("dimension").forGetter(Route::dimension),
            Codec.STRING.fieldOf("name").forGetter(Route::name),
            Codec.BOOL.fieldOf("loop").forGetter(Route::loop),
            Step.CODEC.listOf().fieldOf("steps").forGetter(Route::steps)
        ).apply(i, Route::new));

        boolean usable(ServerLevel level) {
            return dimension.equals(level.dimension().identifier()) && !steps.isEmpty() && steps.size() <= MAX_STEPS
                && steps.stream().allMatch(step -> !step.sites().isEmpty() && step.sites().size() <= MAX_SITES
                    && (step.waitFor() == Wait.TIMED || step.loading() == (step.waitFor() == Wait.FULL)
                        && step.sites().stream().noneMatch(site -> site.sign().isPresent()
                            && Optional.ofNullable(StationDestinations.get(level).at(site.pos()))
                                .filter(stop -> !stop.trackLocation()).isPresent())));
        }
    }

    FreightSchedule(Properties properties) { super(properties); }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer server) RailwayConsole.freightSchedule(server, hand);
        return InteractionResult.SUCCESS;
    }
}
