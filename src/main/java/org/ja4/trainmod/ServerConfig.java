package org.ja4.trainmod;

import net.neoforged.neoforge.common.ModConfigSpec;

final class ServerConfig {
    static final ModConfigSpec SPEC;
    private static final RailroadSettings.Config RAILROAD;
    private static final ModConfigSpec.BooleanValue RAIL_EXTRUDER_REQUIRES_POWER;

    static {
        var builder = new ModConfigSpec.Builder();
        RAILROAD = new RailroadSettings.Config(builder);
        RAIL_EXTRUDER_REQUIRES_POWER = builder.comment("Require Forge Energy to run the rail extruder.")
            .translation("trainmod.configuration.railExtruderRequiresPower")
            .define("railExtruderRequiresPower", true);
        SPEC = builder.build();
    }

    private ServerConfig() {}

    static boolean railExtruderRequiresPower() {
        return !SPEC.isLoaded() || RAIL_EXTRUDER_REQUIRES_POWER.getAsBoolean();
    }

    static RailroadSettings railroad() {
        return SPEC.isLoaded() ? RAILROAD.get() : RailroadSettings.DEFAULT;
    }

    static void setRailroad(RosterData.Railroad railroad) { RAILROAD.setRailroad(railroad); }
}
