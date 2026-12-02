package org.ja4.trainmod;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;
import net.neoforged.neoforge.common.ModConfigSpec;

record RailroadSettings(String name, String reportingMark, int numberDigits) {
    static final int MAX_NAME_LENGTH = 64;
    static final int MAX_MARK_LENGTH = 4;
    static final int MAX_NUMBER_DIGITS = 8;
    static final String NAME_KEY = "railroadName";
    static final String MARK_KEY = "reportingMark";
    private static final Pattern REPORTING_MARK = Pattern.compile("[A-Za-z]{1,4}");
    private static final List<String> DEFAULT_NAMES = List.of(
        "Baltimore Ohio Valley Railway", "Chesapeake Ohio Northern Railway", "Chicago Burlington Northern Railway",
        "Great Northern Pacific Railway", "New York Central Lines", "Southern Pacific Coast Railway");
    static final RailroadSettings DEFAULT = defaultSettings();

    RailroadSettings {
        name = name.strip();
        reportingMark = reportingMark.toUpperCase(Locale.ROOT);
    }

    private static RailroadSettings defaultSettings() {
        String name = DEFAULT_NAMES.get(ThreadLocalRandom.current().nextInt(DEFAULT_NAMES.size()));
        StringBuilder mark = new StringBuilder(MAX_MARK_LENGTH);
        for (String word : name.split(" ")) mark.append(word.charAt(0));
        return new RailroadSettings(name, mark.toString(), 4);
    }

    static boolean validName(Object value) {
        return value instanceof String name && !name.isBlank() && name.length() <= MAX_NAME_LENGTH
            && name.chars().noneMatch(c -> Character.isISOControl(c) || c == '§');
    }

    static boolean validMark(Object value) {
        return value instanceof String mark && REPORTING_MARK.matcher(mark).matches();
    }

    static boolean validNumberDigits(int digits) {
        return digits >= 1 && digits <= MAX_NUMBER_DIGITS;
    }

    RosterData.Railroad railroad() { return new RosterData.Railroad(reportingMark, name); }

    static final class Config {
        private final ModConfigSpec.ConfigValue<String> name;
        private final ModConfigSpec.ConfigValue<String> mark;
        private final ModConfigSpec.IntValue digits;

        Config(ModConfigSpec.Builder builder) {
            name = builder.comment("Railroad name assigned to new rolling stock.")
                .translation("trainmod.configuration.railroadName")
                .define(NAME_KEY, DEFAULT.name, RailroadSettings::validName);
            mark = builder.comment("One to four letters used as the railroad's reporting mark.")
                .translation("trainmod.configuration.reportingMark")
                .define(MARK_KEY, DEFAULT.reportingMark, RailroadSettings::validMark);
            digits = builder.comment("Number of digits in each automatically assigned car number.")
                .translation("trainmod.configuration.carNumberDigits")
                .defineInRange("carNumberDigits", DEFAULT.numberDigits, 1, MAX_NUMBER_DIGITS);
        }

        synchronized RailroadSettings get() {
            return new RailroadSettings(name.get(), mark.get(), digits.getAsInt());
        }

        synchronized void setRailroad(RosterData.Railroad railroad) {
            name.set(railroad.name());
            mark.set(railroad.mark());
        }
    }
}
