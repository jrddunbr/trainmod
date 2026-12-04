package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class RailRunningSounds {
    private static final double EPSILON = 1e-6;
    private static final double MAX_STEP = 1.25;
    private static final double CURVE_SAMPLE = 0.45;
    private static final Map<TrackGeometry.Shape, List<Marker>> MARKERS = new ConcurrentHashMap<>();
    private static final Map<TrainVehicle.Kind, double[]> AXLES = new EnumMap<>(TrainVehicle.Kind.class);

    static {
        for (var kind : TrainVehicle.Kind.values()) AXLES.put(kind, VehicleModels.runningAxles(kind));
    }

    enum Impact { FROG, SWITCH_HEEL }

    record Hit(Impact impact, Vec3 position, double travel) {}
    private record Marker(int route, double distance, Vec3 point, Impact impact) {}

    private RailRunningSounds() {}

    static void playImpacts(ServerLevel level, TrainVehicle.Kind kind, RailNetwork.Position before,
                            RailNetwork.Position after, double movement) {
        float strength = (float) Math.sqrt(Math.clamp(Math.abs(movement) / 0.42, 0, 1));
        impacts(level, kind, before, after, movement, hit -> {
            boolean frog = hit.impact == Impact.FROG;
            var sound = frog ? Trainmod.FROG_IMPACT.get() : Trainmod.SWITCH_HEEL_IMPACT.get();
            float volume = (frog ? 0.46f : 0.30f) * (0.27f + 0.73f * strength);
            float pitch = 0.94f + 0.08f * strength + 0.05f * level.getRandom().nextFloat();
            level.playSound(null, hit.position.x, hit.position.y, hit.position.z, sound, SoundSource.NEUTRAL, volume, pitch);
        });
    }

    static void impacts(ServerLevel level, TrainVehicle.Kind kind, RailNetwork.Position before,
                        RailNetwork.Position after, double movement, Consumer<Hit> emit) {
        if (Math.abs(movement) <= EPSILON || before.point().distanceToSqr(after.point()) <= EPSILON * EPSILON) return;
        for (double offset : AXLES.get(kind)) {
            var from = RailNetwork.advance(level, before, offset);
            var to = RailNetwork.advance(level, after, offset);
            if (from != null && to != null) sweep(level, from, to, movement > 0, emit);
        }
    }

    private static void sweep(ServerLevel level, RailNetwork.Position from, RailNetwork.Position to,
                              boolean forward, Consumer<Hit> emit) {
        List<Hit> hits = null;
        double traveled = 0;
        for (int transitions = 0; from != null && traveled < MAX_STEP && transitions < 8; transitions++) {
            var rail = from.rail();
            boolean sameRail = rail.root().equals(to.rail().root()) && rail.route() == to.rail().route();
            int direction = forward ? from.forward() : -from.forward();
            double end = sameRail ? to.distance() : direction > 0 ? rail.path().length : 0;
            double distance = (end - from.distance()) * direction;
            if (distance < -EPSILON || traveled + distance > MAX_STEP) return;
            var state = level.getBlockState(rail.root());
            if (distance > EPSILON && state.getBlock() instanceof TrackBlock track
                && (track.kind.turnout() || track.kind.scissors() || track.kind.crossing())) {
                var shape = track.shape(state);
                var markers = MARKERS.computeIfAbsent(shape, key -> markers(track.kind, key));
                var physical = shape.routes().get(rail.route());
                // A closed switch can expose a shortened approach with its own distance origin.
                double origin = rail.path() == physical ? 0 : physical.project(rail.path().point(0));
                for (Marker marker : markers) {
                    if (marker.route != rail.route()) continue;
                    double entry = (marker.distance - origin - from.distance()) * direction;
                    if (entry <= EPSILON || entry > distance + EPSILON) continue;
                    if (hits == null) hits = new ArrayList<>();
                    hits.add(new Hit(marker.impact, rail.origin().add(marker.point), traveled + entry));
                }
            }
            if (sameRail) {
                if (hits != null) emitAxle(hits, emit);
                return;
            }
            var next = RailNetwork.next(level, rail, direction > 0);
            from = next == null ? null : new RailNetwork.Position(next.rail(), next.distance(), forward ? next.forward() : -next.forward());
            traveled += distance;
        }
    }

    private static void emitAxle(List<Hit> hits, Consumer<Hit> emit) {
        hits.sort(Comparator.comparingDouble(Hit::travel));
        Hit previous = null;
        for (Hit hit : hits) {
            if (previous != null && hit.impact == previous.impact && hit.travel - previous.travel <= 0.04) continue;
            emit.accept(hit);
            previous = hit;
        }
    }

    private static List<Marker> markers(TrackGeometry.Kind kind, TrackGeometry.Shape shape) {
        var markers = new ArrayList<Marker>();
        for (var frog : RailMesh.frogContacts(kind, shape)) {
            markers.add(new Marker(frog.route(), frog.distance(), frog.point(), Impact.FROG));
        }
        for (var panel : SwitchLayout.of(kind, shape).panels()) {
            for (var blade : panel.blades()) {
                double distance = blade.distance(1);
                markers.add(new Marker(blade.route(), distance, SwitchLayout.railPoint(blade.path(), distance, blade.side()),
                    Impact.SWITCH_HEEL));
            }
        }
        return List.copyOf(markers);
    }

    static float flangeLoad(ServerLevel level, TrainVehicle.Kind kind, RailNetwork.Position center,
                            double speed, double bank) {
        double blocksPerSecond = Math.abs(speed) * 20;
        double speedGate = Math.clamp((blocksPerSecond - 1.5) / 2.0, 0, 1);
        if (speedGate == 0) return 0;
        double[] axles = AXLES.get(kind);
        double front = (axles[axles.length - 1] + axles[axles.length - 2]) / 2;
        double rear = (axles[0] + axles[1]) / 2;
        double bend = curvature(level, RailNetwork.advance(level, center, front));
        if (rear != front) bend = Math.max(bend, curvature(level, RailNetwork.advance(level, center, rear)));
        double lateral = Math.max(0, blocksPerSecond * blocksPerSecond * bend - 9.80665 * Math.abs(bank));
        return (float) (speedGate * Math.clamp((lateral - 0.45) / 4.5, 0, 1));
    }

    private static double curvature(ServerLevel level, RailNetwork.@Nullable Position at) {
        if (at == null) return 0;
        var before = RailNetwork.advance(level, at, -CURVE_SAMPLE);
        var after = RailNetwork.advance(level, at, CURVE_SAMPLE);
        if (before == null || after == null) return 0;
        Vec3 incoming = at.point().subtract(before.point()).multiply(1, 0, 1);
        Vec3 outgoing = after.point().subtract(at.point()).multiply(1, 0, 1);
        return Math.abs(Math.atan2(incoming.cross(outgoing).y, incoming.dot(outgoing))) / CURVE_SAMPLE;
    }
}
