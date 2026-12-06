package org.ja4.trainmod;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;

class RailwayCrew extends PathfinderMob {
    RailwayCrew(EntityType<? extends RailwayCrew> type, Level level) {
        super(type, level);
    }

    static AttributeSupplier.Builder createAttributes() {
        return createMobAttributes().add(Attributes.MOVEMENT_SPEED, 0.5);
    }
}
