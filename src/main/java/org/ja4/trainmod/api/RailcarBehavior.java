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

    /** Runs on the server for a body click after Trainmod processes standard controls and tools. */
    public void interact(RailcarType.Interaction interaction) {}

    /**
     * Supplies local body picking boxes on either side. Keep the boxes inside the envelope
     * formed by the definition's dimensions and initial hitboxes, and use synchronized state
     * for geometry that changes in play. Keep this method free of side effects.
     */
    public List<AABB> bodyHitboxes(List<AABB> defined) { return defined; }
}
