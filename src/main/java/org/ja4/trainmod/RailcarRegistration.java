package org.ja4.trainmod;

import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.ja4.trainmod.api.RailcarBehavior;
import org.ja4.trainmod.api.RailcarType;

/** Internal bridge from the public railcar API to Trainmod's vehicle implementation. */
public final class RailcarRegistration {
    private static final List<Registered> RAILCARS = new CopyOnWriteArrayList<>();

    record Registered(RailcarType.Registration registration, RailcarType.Definition definition) {}

    private RailcarRegistration() {}

    public static boolean isRailcar(Entity entity) { return entity instanceof TrainVehicle; }

    public static Optional<CompoundTag> savedItemState(ItemStack stack) {
        return stack.isEmpty() || !(stack.getItem() instanceof VehicleItem)
            ? Optional.empty() : TrainVehicle.savedItemState(stack);
    }

    public static Optional<RailcarType.Consist> consist(Entity entity) {
        return entity instanceof TrainVehicle car && car.isAlive() && car.level() instanceof ServerLevel server
            ? car.consistSnapshot(server) : Optional.empty();
    }

    public static OptionalDouble mass(Entity entity) {
        return entity instanceof TrainVehicle car && car.isAlive() && car.level() instanceof ServerLevel server
            ? OptionalDouble.of(car.stockMass(server)) : OptionalDouble.empty();
    }

    public static Optional<CompoundTag> state(Entity entity) {
        if (entity instanceof TrainVehicle car && car.isAlive() && car.level() instanceof ServerLevel) {
            return Optional.ofNullable(car.customState());
        }
        return Optional.empty();
    }

    public static Optional<RailcarBehavior> behavior(Entity entity) {
        return entity instanceof TrainVehicle car && car.isAlive()
            ? Optional.ofNullable(car.customBehavior()) : Optional.empty();
    }

    public static RailcarType.Registration register(DeferredRegister.Entities entities, DeferredRegister.Items items,
                                                    String name, RailcarType.Definition definition,
                                                    Function<Entity, ? extends RailcarBehavior> behaviorFactory) {
        var shape = VehicleHitboxes.custom(definition);
        var id = Identifier.fromNamespaceAndPath(entities.getNamespace(), name);
        var type = entities.<Entity>registerEntityType(name,
            (self, level) -> new TrainVehicle(self, level, definition, shape,
                () -> BuiltInRegistries.ITEM.getValue(id), behaviorFactory),
            MobCategory.MISC, builder -> builder.sized(definition.width(), definition.height())
                .clientTrackingRange(10).updateInterval(1));
        var item = items.<Item>registerItem(name, properties -> new VehicleItem(properties, TrainVehicle.Kind.CUSTOM,
            level -> (TrainVehicle) type.get().create(level, EntitySpawnReason.SPAWN_ITEM_USE)),
            properties -> properties.stacksTo(1));
        var registration = new RailcarType.Registration(type, item);
        RAILCARS.add(new Registered(registration, definition));
        return registration;
    }

    static List<Registered> railcars() { return List.copyOf(RAILCARS); }
}
