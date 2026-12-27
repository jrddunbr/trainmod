package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** Physical coach parts sit inside the loading-gauge box used by the railroad. */
public final class CoachDeck {
    private static final double DECK_Y = VehicleModels.DECK_TOP / 16.0;
    private static final double STANDING_TOLERANCE = 0.09;
    private static final int SLICES_PER_BLOCK = 6;

    private final List<AABB> parts;
    private final AABB deck;

    CoachDeck(TrainVehicle.Kind kind) {
        parts = VehicleHitboxes.of(kind).body();
        deck = parts.stream().filter(box -> box.maxY == DECK_Y).reduce(AABB::minmax).orElseThrow();
    }

    void enforceTickets(TrainVehicle car) {
        for (var player : car.level().players()) {
            if (!supports(car, player)) continue;
            var exit = car.getDismountLocationForPassenger(player);
            if (!car.level().noCollision(player, player.getBoundingBox().move(exit.subtract(player.position())))) continue;
            player.teleportTo(exit.x, exit.y, exit.z);
        }
    }
    private VehicleHitboxes.Frame lastFrame;
    private List<VoxelShape> shapes = List.of();
    private List<AABB> slicedParts;

    public static boolean collectCollisions(Entity entity, AABB area, Consumer<VoxelShape> output) {
        if (!(entity instanceof TrainVehicle car)) return false;
        if (car.kind == TrainVehicle.Kind.TUNNEL_BORE) {
            BoreDrive.collectBodyCollisions(car, area, output);
            return true;
        }
        if (car.coachDeck == null) return false;
        car.coachDeck.collect(car.currentFrame(car.position()), area, output);
        return true;
    }

    private void collect(VehicleHitboxes.Frame frame, AABB area, Consumer<VoxelShape> output) {
        if (!frame.equals(lastFrame)) {
            boolean aligned = Math.abs(frame.yaw() - 90 * Math.round(frame.yaw() / 90)) < 1e-4
                && Math.abs(frame.pitch()) < 1e-4 && Math.abs(frame.bank()) < 1e-4;
            if (!aligned && slicedParts == null) slicedParts = sliceParts();
            shapes = (aligned ? parts : slicedParts).stream().map(frame::worldBounds).map(Shapes::create).toList();
            lastFrame = frame;
        }
        for (var shape : shapes) {
            if (shape.bounds().intersects(area)) output.accept(shape);
        }
    }

    // Minecraft resolves entity collision against axis-aligned shapes. Short slices keep
    // diagonals and grades from filling the entrance with oversized bounding boxes.
    private List<AABB> sliceParts() {
        var slices = new ArrayList<AABB>();
        for (var part : parts) {
            int across = Math.max(1, (int) Math.ceil(part.getXsize() * SLICES_PER_BLOCK));
            int along = Math.max(1, (int) Math.ceil(part.getZsize() * SLICES_PER_BLOCK));
            double dx = part.getXsize() / across;
            double dz = part.getZsize() / along;
            for (int x = 0; x < across; x++) {
                for (int z = 0; z < along; z++) {
                    slices.add(new AABB(part.minX + x * dx, part.minY, part.minZ + z * dz,
                        part.minX + (x + 1) * dx, part.maxY, part.minZ + (z + 1) * dz));
                }
            }
        }
        return List.copyOf(slices);
    }

    boolean supports(TrainVehicle car, Player player) {
        return supports(car.currentFrame(car.position()), player);
    }

    private boolean supports(VehicleHitboxes.Frame frame, Player player) {
        if (player.isPassenger() || player.isSpectator() || player.getAbilities().flying
            || player.getDeltaMovement().y > 0.01) return false;
        var feet = frame.local(player.position());
        return Math.abs(feet.y - DECK_Y) <= STANDING_TOLERANCE
            && feet.x >= deck.minX && feet.x <= deck.maxX && feet.z >= deck.minZ && feet.z <= deck.maxZ;
    }

    void carry(TrainVehicle car, VehicleHitboxes.Frame before) {
        if (car.ticketedConsist()) return;
        var after = car.currentFrame(car.position());
        if (before.equals(after) || before.origin().distanceToSqr(after.origin()) > 1) return;
        var search = before.worldBounds(deck).inflate(0.1, STANDING_TOLERANCE, 0.1);
        var level = car.level();
        for (var player : level.players()) {
            if ((level.isClientSide() && !player.isLocalPlayer()) || !player.getBoundingBox().intersects(search)
                || !supports(before, player)) continue;
            var position = player.position();
            player.move(MoverType.SELF, after.world(before.local(position)).subtract(position));
        }
    }
}
