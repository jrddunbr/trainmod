package org.ja4.trainmod;

import java.util.List;
import java.util.Locale;
import java.util.TreeMap;
import net.neoforged.neoforge.common.ModConfigSpec;

final class ClientConfig {
    record Railroads(List<RosterData.Railroad> entries, RosterData.Railroad selected) {}

    static final ModConfigSpec SPEC;
    static final String USE_SERVER_RAILROAD = "useServerRailroad";
    static final String RAILROAD_LIST = "railroads";
    private static final RailroadSettings.Config RAILROAD;
    private static final ModConfigSpec.ConfigValue<List<? extends String>> RAILROADS;
    private static final ModConfigSpec.BooleanValue SERVER_RAILROAD;
    private static final ModConfigSpec.BooleanValue VARIED_RAIL_TIES;
    private static final ModConfigSpec.BooleanValue MUTE_DEFECT_DETECTORS;
    private static final ModConfigSpec.BooleanValue DOPPLER_AUDIO;

    static {
        var builder = new ModConfigSpec.Builder();
        RAILROAD = new RailroadSettings.Config(builder);
        RAILROADS = builder.comment("Personal railroad directory. Each entry is a reporting mark followed by a colon and the railroad name.")
            .defineListAllowEmpty(RAILROAD_LIST, List.<String>of(), () -> "RAIL:Railway", ClientConfig::validDirectoryEntry);
        SERVER_RAILROAD = builder.comment("Use the connected server's railroad defaults for new rolling stock.")
            .translation("trainmod.configuration.useServerRailroad")
            .define(USE_SERVER_RAILROAD, false);
        VARIED_RAIL_TIES = builder.comment("Vary the length and angle of wooden track ties.")
            .translation("trainmod.configuration.variedRailTies")
            .define("variedRailTies", true);
        MUTE_DEFECT_DETECTORS = builder.comment("Mute trackside defect detector announcements for this player.")
            .translation("trainmod.configuration.muteDefectDetectors")
            .define("muteDefectDetectors", false);
        DOPPLER_AUDIO = builder.comment("Shift the pitch of moving train sounds when listening from outside a train.")
            .translation("trainmod.configuration.dopplerAudio")
            .define("dopplerAudio", false);
        SPEC = builder.build();
    }

    private ClientConfig() {}

    static boolean variedRailTies() {
        return !SPEC.isLoaded() || VARIED_RAIL_TIES.getAsBoolean();
    }

    static boolean muteDefectDetectors() {
        return SPEC.isLoaded() && MUTE_DEFECT_DETECTORS.getAsBoolean();
    }

    static boolean dopplerAudio() {
        return SPEC.isLoaded() && DOPPLER_AUDIO.getAsBoolean();
    }

    static RailroadPreferences railroadPreferences() {
        if (!SPEC.isLoaded()) return new RailroadPreferences(true, RailroadSettings.DEFAULT);
        return new RailroadPreferences(SERVER_RAILROAD.getAsBoolean(), RAILROAD.get());
    }

    static Railroads railroads() {
        var selected = RAILROAD.get().railroad();
        var entries = new TreeMap<String, RosterData.Railroad>();
        for (String entry : RAILROADS.get()) {
            int split = entry.indexOf(':');
            String mark = entry.substring(0, split).toUpperCase(Locale.ROOT);
            entries.put(mark, new RosterData.Railroad(mark, entry.substring(split + 1).strip()));
        }
        // Include the default from configs written before the directory was added.
        entries.put(selected.mark(), selected);
        return new Railroads(List.copyOf(entries.values()), selected);
    }

    static void setRailroads(Railroads railroads) {
        RAILROAD.setRailroad(railroads.selected());
        RAILROADS.set(railroads.entries().stream().map(entry -> entry.mark() + ":" + entry.name()).toList());
    }

    private static boolean validDirectoryEntry(Object value) {
        if (!(value instanceof String entry)) return false;
        int split = entry.indexOf(':');
        return split >= 0 && RailroadSettings.validMark(entry.substring(0, split))
            && RailroadSettings.validName(entry.substring(split + 1));
    }
}
