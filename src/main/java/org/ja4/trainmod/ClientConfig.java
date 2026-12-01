package org.ja4.trainmod;

import net.neoforged.neoforge.common.ModConfigSpec;

final class ClientConfig {
    static final ModConfigSpec SPEC;
    static final String USE_SERVER_RAILROAD = "useServerRailroad";
    private static final RailroadSettings.Config RAILROAD;
    private static final ModConfigSpec.BooleanValue SERVER_RAILROAD;
    private static final ModConfigSpec.BooleanValue VARIED_RAIL_TIES;

    static {
        var builder = new ModConfigSpec.Builder();
        RAILROAD = new RailroadSettings.Config(builder);
        SERVER_RAILROAD = builder.comment("Use the connected server's railroad defaults for new rolling stock.")
            .translation("trainmod.configuration.useServerRailroad")
            .define(USE_SERVER_RAILROAD, false);
        VARIED_RAIL_TIES = builder.comment("Vary the length and angle of wooden track ties.")
            .translation("trainmod.configuration.variedRailTies")
            .define("variedRailTies", true);
        SPEC = builder.build();
    }

    private ClientConfig() {}

    static boolean variedRailTies() {
        return !SPEC.isLoaded() || VARIED_RAIL_TIES.getAsBoolean();
    }

    static RailroadPreferences railroadPreferences() {
        if (!SPEC.isLoaded()) return new RailroadPreferences(true, RailroadSettings.DEFAULT);
        return new RailroadPreferences(SERVER_RAILROAD.getAsBoolean(), RAILROAD.get());
    }
}
