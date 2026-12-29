package org.ja4.trainmod.api;

import java.util.List;
import java.util.Objects;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

/**
 * Behavior attached to one live railcar. The factory creates a separate instance for each
 * server entity and each client replica. Persistent data belongs in the API's state tag.
 */
public abstract class RailcarBehavior {
    private final Entity entity;

    protected RailcarBehavior(Entity entity) {
        this.entity = Objects.requireNonNull(entity);
    }

    /** The actual Minecraft entity, including its position, level, attachments, and capabilities. */
    public final Entity entity() { return entity; }

    /** Runs on the server after Trainmod updates the car. */
    public void serverTick(ServerLevel level, CompoundTag state) {}

    /**
     * Copies runtime data into the add-on state immediately before a server-side save.
     * Item drops call this after destruction callbacks. This hook may run more than once.
     */
    public void beforeSave(ServerLevel level, CompoundTag state) {}

    /** Runs when the server adds this car to the level, after restoring its saved or placement state. */
    public void onLoaded(ServerLevel level, CompoundTag state) {}

    /**
     * Runs once when this car leaves the server level. KILLED and DISCARDED are permanent
     * removals. On chunk unload the saved state has already been written. For destruction
     * that drops a placement item, this hook runs before Trainmod copies the state to the item.
     */
    public void onRemoved(ServerLevel level, Entity.RemovalReason reason, CompoundTag state) {}

    /**
     * Adds mass for cargo held by the behavior, in units of a standard empty boxcar.
     * Trainmod samples this on the server during consist motion, including from another car's tick.
     * Read state without changing it and return a finite, nonnegative value.
     */
    public double additionalMass(ServerLevel level, CompoundTag state) { return 0; }

    /** Returns the number of axles that a wayside detector counts for this car. */
    public int axleCount() { return 4; }

    /** Runs on the server for a body click after Trainmod processes standard controls and tools. */
    public void interact(RailcarType.Interaction interaction) {}

    /**
     * Supplies local body picking boxes on either side. Keep the boxes inside the envelope
     * formed by the definition's dimensions and initial hitboxes, and use synchronized state
     * for geometry that changes in play. Keep this method free of side effects.
     */
    public List<AABB> bodyHitboxes(List<AABB> defined) { return defined; }
}
