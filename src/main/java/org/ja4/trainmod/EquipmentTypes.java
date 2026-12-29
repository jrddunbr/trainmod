package org.ja4.trainmod;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.neoforged.neoforge.registries.NewDatapackRegistryEvent;
import org.ja4.trainmod.api.TracksideEquipment;

public final class EquipmentTypes {
    static final Identifier DEFAULT = Identifier.fromNamespaceAndPath(Trainmod.ID, "standard");

    private record NamedType(String name, Optional<String> translationKey) implements TracksideEquipment.Definition {
        private static final Codec<NamedType> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.STRING.fieldOf("name").forGetter(NamedType::name),
            Codec.STRING.optionalFieldOf("translation_key").forGetter(NamedType::translationKey)
        ).apply(instance, NamedType::new));

        @Override
        public Component displayName() { return EquipmentTypes.name(name, translationKey); }
    }

    private EquipmentTypes() {}

    static Component name(String fallback, Optional<String> key) {
        return key.<Component>map(value -> Component.translatableWithFallback(value, fallback))
            .orElseGet(() -> Component.literal(fallback));
    }

    static DataComponentType<Identifier> component(TracksideEquipment equipment) {
        return switch (equipment) {
            case SIGNAL -> Trainmod.SIGNAL_TYPE.get();
            case SWITCH_MOTOR -> Trainmod.SWITCH_MOTOR_TYPE.get();
            case DEFECT_DETECTOR -> Trainmod.DEFECT_DETECTOR_TYPE.get();
        };
    }

    private static Identifier defaultType(TracksideEquipment equipment, Block block) {
        return switch (equipment) {
            case SIGNAL -> block instanceof TrafficSignal signal ? signal.defaultType : null;
            case SWITCH_MOTOR -> block instanceof RailwayBlocks.Stand ? DEFAULT : null;
            case DEFECT_DETECTOR -> block instanceof DefectDetector ? DEFAULT : null;
        };
    }

    public static Optional<Identifier> type(TracksideEquipment equipment, ItemStack stack) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem item)) return Optional.empty();
        var fallback = defaultType(equipment, item.getBlock());
        return fallback == null ? Optional.empty() : Optional.of(stack.getOrDefault(component(equipment), fallback));
    }

    public static Optional<Identifier> type(TracksideEquipment equipment, LevelReader level, BlockPos pos) {
        if (!level.hasChunkAt(pos)) return Optional.empty();
        var state = level.getBlockState(pos);
        var fallback = defaultType(equipment, state.getBlock());
        if (fallback == null) return Optional.empty();
        if (equipment == TracksideEquipment.SIGNAL) {
            var base = TrafficSignal.base(pos, state);
            if (level.getBlockEntity(base) instanceof SignalDisplay display) return Optional.of(display.type());
            if (level.getBlockEntity(pos) instanceof SignalDisplay display) return Optional.of(display.type());
        } else if (level.getBlockEntity(pos) instanceof TypedEquipmentLabel label) {
            return Optional.of(label.type());
        }
        return Optional.of(fallback);
    }

    static Item.Properties kit(Item.Properties properties, TracksideEquipment equipment, Identifier type) {
        return properties.useBlockDescriptionPrefix().component(component(equipment), type);
    }

    static void addVariants(TracksideEquipment equipment, Item item, HolderLookup.Provider registries,
                            net.minecraft.world.item.CreativeModeTab.Output output) {
        registries.lookup(equipment.registryKey()).ifPresent(registry -> registry.listElements()
            .filter(entry -> !entry.key().identifier().equals(DEFAULT))
            .forEach(entry -> {
                var stack = new ItemStack(item);
                stack.set(component(equipment), entry.key().identifier());
                stack.set(DataComponents.ITEM_NAME, entry.value().displayName());
                output.accept(stack);
            }));
    }

    static void setStackType(ItemStack stack, TracksideEquipment equipment, Identifier type, Identifier fallback,
                             HolderGetter.Provider registries) {
        stack.set(component(equipment), type);
        if (type.equals(fallback)) return;
        registries.lookup(equipment.registryKey()).flatMap(registry -> registry.get(ResourceKey.create(equipment.registryKey(), type)))
            .ifPresent(entry -> stack.set(DataComponents.ITEM_NAME, entry.value().displayName()));
    }

    static ItemStack typedPick(TracksideEquipment equipment, LevelReader level, BlockPos pos, ItemStack stack) {
        equipment.type(level, pos).ifPresent(type -> setStackType(stack, equipment, type, DEFAULT, level.registryAccess()));
        return stack;
    }

    static void typeDrops(TracksideEquipment equipment, BlockState state, LootParams.Builder params,
                          java.util.List<ItemStack> drops) {
        var entity = params.getOptionalParameter(LootContextParams.BLOCK_ENTITY);
        var type = entity instanceof TypedEquipmentLabel label ? label.type() : DEFAULT;
        for (var stack : drops) {
            if (stack.is(state.getBlock().asItem())) {
                setStackType(stack, equipment, type, DEFAULT, params.getLevel().registryAccess());
            }
        }
    }

    static void register(NewDatapackRegistryEvent event) {
        Codec<TracksideEquipment.Definition> codec = NamedType.CODEC.xmap(value -> value, value -> (NamedType) value);
        event.worldRegistry(TracksideEquipment.SWITCH_MOTOR.registryKey(), codec, codec);
        event.worldRegistry(TracksideEquipment.DEFECT_DETECTOR.registryKey(), codec, codec);
    }
}
