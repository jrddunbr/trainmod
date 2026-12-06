package org.ja4.trainmod;

final class RailProfile {
    record Section(double across, double height) {}

    static final double FOOT_HALF_WIDTH = 0.039;
    static final double TOP_HALF_WIDTH = 0.025;

    static final Section[] SECTIONS = {
        new Section(-FOOT_HALF_WIDTH, 0.175), new Section(-FOOT_HALF_WIDTH, 0.189), new Section(-0.014, 0.189),
        new Section(-0.014, 0.223), new Section(-0.031, 0.223), new Section(-0.031, 0.245),
        new Section(-TOP_HALF_WIDTH, TrackGeometry.RAIL_HEIGHT), new Section(TOP_HALF_WIDTH, TrackGeometry.RAIL_HEIGHT),
        new Section(0.031, 0.245), new Section(0.031, 0.223), new Section(0.014, 0.223),
        new Section(0.014, 0.189), new Section(FOOT_HALF_WIDTH, 0.189), new Section(FOOT_HALF_WIDTH, 0.175)
    };

    private RailProfile() {}
}
