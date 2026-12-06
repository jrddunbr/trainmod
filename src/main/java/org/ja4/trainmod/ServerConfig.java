package org.ja4.trainmod;

import net.neoforged.neoforge.common.ModConfigSpec;

final class ServerConfig {
    static final ModConfigSpec SPEC;
    private static final RailroadSettings.Config RAILROAD;
    private static final ModConfigSpec.BooleanValue RAIL_EXTRUDER_REQUIRES_POWER;
    private static final ModConfigSpec.BooleanValue CTC_WEB_ENABLED;
    private static final ModConfigSpec.IntValue LEGACY_CTC_WEB_PORT;

    static {
        var builder = new ModConfigSpec.Builder();
        RAILROAD = new RailroadSettings.Config(builder);
        RAIL_EXTRUDER_REQUIRES_POWER = builder.comment("Require Forge Energy to run the rail extruder.")
            .translation("trainmod.configuration.railExtruderRequiresPower")
            .define("railExtruderRequiresPower", true);
        CTC_WEB_ENABLED = builder.comment("Serve the CTC dispatch panel without a login. Set its address and port in trainmod-ctc.toml.")
            .define("ctcWebEnabled", true);
        LEGACY_CTC_WEB_PORT = builder.comment("Legacy CTC HTTP port. This value is copied when trainmod-ctc.toml is first created. Edit that file to change the listener.")
            .defineInRange("ctcWebPort", CtcWebConfig.DEFAULT_PORT, 1, 65_535);
        SPEC = builder.build();
    }

    private ServerConfig() {}

    static boolean railExtruderRequiresPower() {
        return !SPEC.isLoaded() || RAIL_EXTRUDER_REQUIRES_POWER.getAsBoolean();
    }

    static boolean ctcWebEnabled() { return !SPEC.isLoaded() || CTC_WEB_ENABLED.getAsBoolean(); }

    static int initialCtcWebPort() { return SPEC.isLoaded() ? LEGACY_CTC_WEB_PORT.getAsInt() : CtcWebConfig.DEFAULT_PORT; }

    static RailroadSettings railroad() {
        return SPEC.isLoaded() ? RAILROAD.get() : RailroadSettings.DEFAULT;
    }

    static void setRailroad(RosterData.Railroad railroad) { RAILROAD.setRailroad(railroad); }
}
