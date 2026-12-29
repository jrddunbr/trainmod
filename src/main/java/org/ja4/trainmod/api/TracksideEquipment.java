package org.ja4.trainmod.api;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelReader;
import org.ja4.trainmod.EquipmentTypes;

/** Type identity for trackside equipment. Queries never load chunks. */
public enum TracksideEquipment {
    SIGNAL("signal_type"),
    SWITCH_MOTOR("switch_motor_type"),
    DEFECT_DETECTOR("defect_detector_type");

    /** A data-pack type entry. Equipment behavior is supplied by Trainmod and its add-ons. */
    public interface Definition {
        Component displayName();
    }

    private final Identifier id;
    private final ResourceKey<Registry<Definition>> registryKey;

    TracksideEquipment(String path) {
        id = Identifier.fromNamespaceAndPath("trainmod", path);
        registryKey = ResourceKey.createRegistryKey(id);
    }

    /** This identifier is also the registered item component ID. */
    public Identifier id() { return id; }

    public ResourceKey<Registry<Definition>> registryKey() { return registryKey; }

    /** Returns the stored or built-in type ID, including IDs from packs that have since been removed. */
    public Optional<Identifier> type(LevelReader level, BlockPos pos) {
        return EquipmentTypes.type(this, level, pos);
    }

    /** Returns the effective type ID of a kit, including legacy stacks without a component. */
    public Optional<Identifier> type(ItemStack stack) {
        return EquipmentTypes.type(this, stack);
    }
}
