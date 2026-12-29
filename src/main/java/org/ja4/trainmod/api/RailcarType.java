package org.ja4.trainmod.api;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.function.Function;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.ja4.trainmod.RailcarRegistration;

/** Registers unpowered rolling stock using the add-on's own entity and item registries. */
public final class RailcarType {
    private RailcarType() {}

    /** Recognizes built-in and add-on Trainmod railcar entities on either side. */
    public static boolean isRailcar(Entity entity) { return RailcarRegistration.isRailcar(entity); }

    /** Returns a detached copy of the add-on state saved on a railcar item. */
    public static Optional<CompoundTag> savedItemState(ItemStack stack) { return RailcarRegistration.savedItemState(stack); }

    /**
     * Reads the complete server-side consist of a built-in or add-on railcar. Returns empty
     * when the car is unavailable or a coupled member is missing. This query never loads chunks.
     */
    public static Optional<Consist> consist(Entity railcar) { return RailcarRegistration.consist(railcar); }

    /** Returns whether the complete consist is at rest and available for transfers. */
    public static boolean stationaryForTransfer(Entity railcar) {
        return consist(railcar).map(Consist::stationaryForTransfer).orElse(false);
    }

    /** Reads the car's current server-side mass in units of a standard empty boxcar. */
    public static OptionalDouble mass(Entity railcar) { return RailcarRegistration.mass(railcar); }

    /**
     * Members are ordered front to rear relative to the queried car's facing. The owner is
     * the car that moved the consist this tick or is selected to run its movement.
     * It may be empty for a powered consist without a driver.
     */
    public record Consist(List<ConsistMember> members, Optional<Entity> movementOwner, boolean stationaryForTransfer) {
        public Consist {
            members = List.copyOf(members);
            Objects.requireNonNull(movementOwner);
        }
    }

    /** Whether this member faces in the same direction through the consist as the queried car. */
    public record ConsistMember(Entity entity, boolean facesForward) {}

    /**
     * Registers the entity, placement item, and client renderer. Call during mod construction,
     * using entity and item deferred registers of the same namespace on both distributions.
     */
    public static Registration register(DeferredRegister.Entities entities, DeferredRegister.Items items,
                                        String name, Definition definition) {
        return register(entities, items, name, definition, car -> new RailcarBehavior(car) {
            @Override
            public void serverTick(ServerLevel level, CompoundTag state) {
                definition.serverTick().tick(level, entity(), state);
            }

            @Override
            public void interact(Interaction interaction) {
                definition.serverInteraction().interact(interaction);
            }
        });
    }

    /**
     * Registers a car whose tick, body interaction, and picking hooks come from a behavior subclass.
     * The factory receives the actual entity on either side. Construct the behavior there and
     * resolve saved state in the hooks after the entity loads.
     */
    public static Registration register(DeferredRegister.Entities entities, DeferredRegister.Items items,
                                        String name, Definition definition,
                                        Function<Entity, ? extends RailcarBehavior> behaviorFactory) {
        if (!entities.getNamespace().equals(items.getNamespace())) {
            throw new IllegalArgumentException("Railcar entity and item registers must share a namespace");
        }
        return RailcarRegistration.register(entities, items, name, Objects.requireNonNull(definition),
            Objects.requireNonNull(behaviorFactory));
    }

    public record Registration(DeferredHolder<EntityType<?>, EntityType<Entity>> entityType,
                               DeferredItem<Item> item) {
        /** Tests the registered car type on either side. */
        public boolean matches(Entity entity) {
            return entityType.isBound() && entity.getType() == entityType.get();
        }

        /** Finds live cars of this type intersecting the world-space bounds in already loaded chunks. */
        public List<Entity> find(ServerLevel level, AABB bounds) {
            return level.getEntities(entityType.get(), bounds, Entity::isAlive);
        }

        /**
         * Gets the live, mutable persistent state used by the callbacks for this registration.
         * Use on the owning server thread and re-resolve it for each operation. It is available
         * for live server entities of this type and follows the car through normal drops.
         */
        public Optional<CompoundTag> state(Entity entity) {
            return matches(entity) ? RailcarRegistration.state(entity) : Optional.empty();
        }

        /** Resolves the behavior of a live car of this registration, on either logical side. */
        public <T extends RailcarBehavior> Optional<T> behavior(Entity entity, Class<T> behaviorType) {
            return matches(entity) ? RailcarRegistration.behavior(entity).filter(behaviorType::isInstance)
                .map(behaviorType::cast) : Optional.empty();
        }
    }

    /**
     * A railcar's placed item model ID and physical dimensions, in blocks.
     * Body hitboxes and the handbrake target use X across, Y up from rail level, and Z forward.
     * Couplers are generated at both ends at Trainmod's standard height.
     */
    public record Definition(Identifier model, float width, float height, float length,
                             List<AABB> bodyHitboxes, AABB handbrakeHitbox, ServerTick serverTick,
                             ServerInteraction serverInteraction) {
        public Definition {
            Objects.requireNonNull(model);
            Objects.requireNonNull(serverTick);
            Objects.requireNonNull(serverInteraction);
            if (!positive(width) || !positive(height) || !positive(length)) {
                throw new IllegalArgumentException("Railcar dimensions must be finite and positive");
            }
            bodyHitboxes = List.copyOf(bodyHitboxes);
            if (bodyHitboxes.isEmpty()) throw new IllegalArgumentException("Railcar needs a body hitbox");
            bodyHitboxes.forEach(Definition::validateHitbox);
            validateHitbox(handbrakeHitbox);
        }

        public Definition(Identifier model, float width, float height, float length,
                          List<AABB> bodyHitboxes, AABB handbrakeHitbox) {
            this(model, width, height, length, bodyHitboxes, handbrakeHitbox, (level, car, state) -> {});
        }

        public Definition(Identifier model, float width, float height, float length,
                          List<AABB> bodyHitboxes, AABB handbrakeHitbox, ServerTick serverTick) {
            this(model, width, height, length, bodyHitboxes, handbrakeHitbox, serverTick, interaction -> {});
        }

        public Definition withInteraction(ServerInteraction interaction) {
            return new Definition(model, width, height, length, bodyHitboxes, handbrakeHitbox, serverTick, interaction);
        }

        private static void validateHitbox(AABB box) {
            if (!Double.isFinite(box.minX) || !Double.isFinite(box.minY) || !Double.isFinite(box.minZ)
                || !Double.isFinite(box.maxX) || !Double.isFinite(box.maxY) || !Double.isFinite(box.maxZ)
                || box.getXsize() <= 0 || box.getYsize() <= 0 || box.getZsize() <= 0) {
                throw new IllegalArgumentException("Railcar hitboxes must be finite and have positive volume");
            }
        }

        private static boolean positive(float dimension) {
            return Float.isFinite(dimension) && dimension > 0;
        }
    }

    @FunctionalInterface
    public interface ServerTick {
        /**
         * Runs after Trainmod's update whenever this live railcar receives an entity tick.
         * Mutate the supplied tag in place. Trainmod saves it with the entity and carries it
         * through normal item drops and placement. The tag is server-side state.
         */
        void tick(ServerLevel level, Entity railcar, CompoundTag state);
    }

    @FunctionalInterface
    public interface ServerInteraction {
        /**
         * Handles a server-side right-click on a body hitbox. Trainmod handles the couplers,
         * handbrake, and its own tools first. This callback can open an add-on menu or update cargo.
         */
        void interact(Interaction interaction);
    }

    /** Local hit coordinates use the same frame as the car's body hitboxes. */
    public record Interaction(ServerPlayer player, InteractionHand hand, Entity railcar,
                              Vec3 localHit, CompoundTag state) {}
}
