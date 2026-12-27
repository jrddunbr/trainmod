package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.ja4.trainmod.api.RailcarType;
import org.jspecify.annotations.Nullable;

final class VehicleHitboxes {
    enum Component {
        FRONT_COUPLER, REAR_COUPLER, HANDBRAKE, LEFT_DOOR, RIGHT_DOOR, TENDER_SEAT, CAB_SEAT, TREECUTTERS_LANTERN,
        CRAFTING_TABLE, CRANE_LEVER, TROLLEY_LEVER;

        int couplerEnd() { return this == FRONT_COUPLER ? 0 : this == REAR_COUPLER ? 1 : -1; }
    }

    record Target(Component component, AABB box) {}
    record Hit(@Nullable Component component, Vec3 point) {}
    record Shape(List<AABB> body, AABB envelope, List<Target> controls) {}

    record Frame(Vec3 origin, float yaw, float pitch, double bank) {
        Vec3 local(Vec3 world) {
            return world.subtract(origin).add(0, -Math.abs(bank) * CurveBanking.GAUGE / 2, 0)
                .yRot((float) Math.toRadians(yaw)).xRot((float) Math.toRadians(pitch)).zRot((float) Math.atan(bank));
        }

        Vec3 world(Vec3 local) {
            return local.zRot(-(float) Math.atan(bank)).xRot((float) Math.toRadians(-pitch))
                .yRot((float) Math.toRadians(-yaw)).add(origin).add(0, Math.abs(bank) * CurveBanking.GAUGE / 2, 0);
        }

        Vec3 corner(AABB box, int vertex) {
            return world(new Vec3((vertex & 1) == 0 ? box.minX : box.maxX,
                (vertex & 2) == 0 ? box.minY : box.maxY, (vertex & 4) == 0 ? box.minZ : box.maxZ));
        }

        AABB worldBounds(AABB local) {
            Vec3 point = corner(local, 0);
            AABB result = new AABB(point, point);
            for (int i = 1; i < 8; i++) {
                point = corner(local, i);
                result = result.minmax(new AABB(point, point));
            }
            return result;
        }
    }

    private static final EnumMap<TrainVehicle.Kind, Shape> SHAPES = new EnumMap<>(TrainVehicle.Kind.class);

    static {
        for (var kind : TrainVehicle.Kind.BUILT_INS) {
            var body = new ArrayList<>(VehicleModels.bodyBoxes(kind).stream().map(VehicleHitboxes::bounds).toList());
            if (kind == TrainVehicle.Kind.STEAM_LOCOMOTIVE) {
                VehicleModels.posedSteamGear(kind).stream().map(VehicleHitboxes::bounds).forEach(body::add);
            }
            if (kind == TrainVehicle.Kind.TUNNEL_BORE) {
                BoreCutter.stowedBoxes().stream().map(VehicleHitboxes::bounds).forEach(body::add);
            }
            if (kind == TrainVehicle.Kind.SLEEPING_CAR) {
                for (double height : new double[]{SleepingBerths.LOWER_BASE, SleepingBerths.UPPER_BASE}) {
                    body.add(new AABB(-0.46, height + 0.18, -1, 0.46, height + 0.57, 1));
                }
                body.add(new AABB(-0.31, SleepingBerths.LOWER_BASE, -1.14, 0.31, SleepingBerths.UPPER_BASE + 0.48, -1));
            }
            var envelope = VehicleModels.forKind(kind).stream().map(VehicleHitboxes::bounds)
                .reduce(AABB::minmax).orElseThrow();
            List<Target> controls = new ArrayList<>();
            controls.add(new Target(Component.FRONT_COUPLER, coupler(kind, 1)));
            controls.add(new Target(Component.REAR_COUPLER, coupler(kind, -1)));
            if (!kind.powered) controls.add(new Target(Component.HANDBRAKE, handbrake(kind)));
            if (kind == TrainVehicle.Kind.TENDER) {
                controls.add(new Target(Component.TENDER_SEAT, new AABB(-0.34, 0.81, -0.74, 0.34, 1.14, 0.26)));
            }
            if (kind == TrainVehicle.Kind.MODEL_60) {
                controls.add(control(Component.CAB_SEAT, List.of(Model60.CAB)));
            }
            if (kind == TrainVehicle.Kind.TROLLEY) {
                controls.add(new Target(Component.TROLLEY_LEVER, new AABB(-0.17, 1.04, 1.15, 0.17, 1.46, 1.49)));
            }
            if (kind == TrainVehicle.Kind.BOXCAR) {
                controls.add(door(kind, true));
                controls.add(door(kind, false));
            }
            if (kind == TrainVehicle.Kind.TREECUTTERS_PASSENGER_CAR) {
                controls.add(control(Component.TREECUTTERS_LANTERN, VehicleModels.treecuttersLantern(kind, false)));
                Vec3 corner = VehicleModels.CRAFTING_TABLE_CORNER;
                double size = VehicleModels.CRAFTING_TABLE_SIZE;
                controls.add(new Target(Component.CRAFTING_TABLE, new AABB(corner, corner.add(size, size, size)).inflate(0.035)));
            }
            if (kind == TrainVehicle.Kind.CATENARY_CAR) {
                AABB lever = craneLever(kind, false).minmax(craneLever(kind, true));
                controls.add(new Target(Component.CRANE_LEVER, lever));
                envelope = envelope.minmax(lever);
                VehicleModels.craneBoom(kind).stream().map(VehicleHitboxes::bounds).forEach(body::add);
            }
            SHAPES.put(kind, new Shape(List.copyOf(body), envelope, List.copyOf(controls)));
        }
    }

    private VehicleHitboxes() {}

    static Shape of(TrainVehicle.Kind kind) { return SHAPES.get(kind); }

    static Shape custom(RailcarType.Definition definition) {
        var couplers = VehicleModels.customCouplers(definition.width(), definition.length());
        var controls = List.of(
            new Target(Component.FRONT_COUPLER, bounds(couplers.get(1)).inflate(0.045)),
            new Target(Component.REAR_COUPLER, bounds(couplers.get(0)).inflate(0.045)),
            new Target(Component.HANDBRAKE, definition.handbrakeHitbox()));
        double halfWidth = definition.width() / 2.0;
        double halfLength = definition.length() / 2.0;
        var envelope = new AABB(-halfWidth, 0, -halfLength, halfWidth, definition.height(), halfLength);
        for (var box : definition.bodyHitboxes()) envelope = envelope.minmax(box);
        for (var target : controls) envelope = envelope.minmax(target.box());
        return new Shape(definition.bodyHitboxes(), envelope, controls);
    }

    private static AABB bounds(VehicleModels.Box box) {
        return new AABB(box.x() / 16, box.y() / 16, box.z() / 16,
            (box.x() + box.width()) / 16, (box.y() + box.height()) / 16, (box.z() + box.length()) / 16);
    }

    private static AABB coupler(TrainVehicle.Kind kind, int sign) {
        double width = VehicleModels.COUPLER_HALF_WIDTH * kind.width / 32;
        double inner = sign * VehicleModels.COUPLER_INNER_END * kind.length / 40;
        double outer = sign * kind.length / 2;
        return new AABB(-width, VehicleModels.COUPLER_BOTTOM / 16, inner,
            width, VehicleModels.COUPLER_TOP / 16, outer).inflate(0.045);
    }

    private static AABB handbrake(TrainVehicle.Kind kind) {
        double x = kind.brakeWheelOffset();
        double y = kind.brakeWheelHeight() / 16.0;
        double z = (VehicleModels.BRAKE_WHEEL_Z + 0.3) * kind.length / 40;
        return AABB.ofSize(new Vec3(x, y, z), 5.4 * kind.width / 32 + 0.17, 3.0 / 16 + 0.18, 0.26);
    }

    private static Target door(TrainVehicle.Kind kind, boolean left) {
        return control(left ? Component.LEFT_DOOR : Component.RIGHT_DOOR, VehicleModels.doors(kind, left));
    }

    private static Target control(Component component, List<VehicleModels.Box> boxes) {
        AABB box = boxes.stream().map(VehicleHitboxes::bounds).reduce(AABB::minmax).orElseThrow().inflate(0.035);
        return new Target(component, box);
    }

    private static AABB craneLever(TrainVehicle.Kind kind, boolean enabled) {
        var handle = VehicleModels.craneLeverHandle().stream().map(VehicleHitboxes::bounds)
            .reduce(AABB::minmax).orElseThrow();
        var center = VehicleModels.craneLeverPoint(kind, enabled, handle.getCenter());
        double crossSection = (handle.getXsize() + handle.getYsize()) / Math.sqrt(2);
        return AABB.ofSize(center, crossSection, crossSection, handle.getZsize()).inflate(0.035);
    }

    static AABB bounds(TrainVehicle car, Target target, float partial) {
        int end = target.component.couplerEnd();
        if (end >= 0) {
            Vec3 span = car.couplerSpan(end, partial);
            if (span == null) return target.box;
            var frame = car.level().isClientSide() ? car.renderFrame(partial) : car.currentFrame(car.position());
            Vec3 joint = frame.local(car.couplerTip(end, partial).add(span));
            double radius = target.box.getYsize() / 2;
            return target.box.minmax(AABB.ofSize(joint, radius * 2, radius * 2, radius * 2));
        }
        float progress = switch (target.component) {
            case LEFT_DOOR -> car.doorProgress(true, partial);
            case RIGHT_DOOR -> car.doorProgress(false, partial);
            default -> 0;
        };
        return progress == 0 ? target.box
            : target.box.move(0, 0, progress * VehicleModels.OPEN_DOOR_SHIFT * car.kind.length / 40);
    }

    static @Nullable Hit pick(TrainVehicle car, Vec3 from, Vec3 to) {
        return pick(car, from, to, 0);
    }

    static @Nullable Hit pick(TrainVehicle car, Vec3 from, Vec3 to, float partial) {
        var shape = car.hitboxes();
        Hit selected = null;
        double nearest = from.distanceToSqr(to);
        for (Target target : shape.controls) {
            Vec3 point = clip(bounds(car, target, partial), from, to);
            if (point != null && from.distanceToSqr(point) < nearest) {
                selected = new Hit(target.component, point);
                nearest = from.distanceToSqr(point);
            }
        }
        for (AABB box : shape.body) {
            Vec3 point = clip(box, from, to);
            if (point != null && from.distanceToSqr(point) < nearest) {
                selected = new Hit(null, point);
                nearest = from.distanceToSqr(point);
            }
        }
        return selected;
    }

    private static @Nullable Vec3 clip(AABB box, Vec3 from, Vec3 to) {
        return box.contains(from) ? from : box.clip(from, to).orElse(null);
    }
}
