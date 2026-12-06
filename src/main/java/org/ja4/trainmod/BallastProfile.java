package org.ja4.trainmod;

final class BallastProfile {
    static final double CORE_HALF_WIDTH = 0.5;
    static final double WIDTH = 1.5;
    static final double JOIN_WIDTH = 1.32;
    static final double FOOT = 0.006;
    static final double CREST = 0.136;
    static final double END_LENGTH = 1;
    static final int JOIN_DISTANCE = 3;
    static final int SEARCH_DISTANCE = 8;

    record Section(double across, double height) {}

    static final Section[] BED = {
        new Section(-1.5, FOOT), new Section(-1.32, FOOT), new Section(-1.12, 0.032),
        new Section(-0.91, 0.071), new Section(-0.69, 0.108), new Section(-0.5, 0.133), new Section(-0.48, CREST),
        new Section(0.48, CREST), new Section(0.5, 0.133), new Section(0.69, 0.108), new Section(0.91, 0.071),
        new Section(1.12, 0.032), new Section(1.32, FOOT), new Section(1.5, FOOT)
    };
    private static final Section[] RAISED_BED = {
        new Section(-WIDTH, FOOT), new Section(-CORE_HALF_WIDTH, CREST),
        new Section(CORE_HALF_WIDTH, CREST), new Section(WIDTH, FOOT)
    };
    // Keep the same cross-section vertices when a raised bed blends into a level one.
    private static final Section[] RAISED_MESH = java.util.Arrays.stream(BED)
        .map(section -> new Section(section.across(), height(true, section.across()))).toArray(Section[]::new);

    private BallastProfile() {}

    static Section[] bed(boolean raised) { return raised ? RAISED_BED : BED; }

    static Section[] mesh(boolean raised) { return raised ? RAISED_MESH : BED; }

    static double height(boolean raised, double across) {
        if (raised) return FOOT + (CREST - FOOT) * (1 - Math.clamp(Math.abs(across) - CORE_HALF_WIDTH, 0, 1));
        for (int i = 1; i < BED.length; i++) {
            var left = BED[i - 1];
            var right = BED[i];
            if (across > right.across()) continue;
            double span = Math.clamp((across - left.across()) / (right.across() - left.across()), 0, 1);
            return left.height() + (right.height() - left.height()) * span;
        }
        return FOOT;
    }

    static double foundationHeight(double x, double z) {
        double distance = Math.max(Math.abs(x), Math.abs(z));
        return Math.clamp((WIDTH - distance) / (WIDTH - CORE_HALF_WIDTH), 0, 1);
    }

    static double joinHeight(double length, double progress, double across) {
        double sag = 0.06 + 0.055 * (length - 1);
        double tapered = Math.clamp((JOIN_WIDTH - Math.abs(across)) / (JOIN_WIDTH - CORE_HALF_WIDTH), 0, 1);
        return tapered * (0.996 - 2 * sag * Math.min(progress, 1 - progress));
    }
}
