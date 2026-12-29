package org.ja4.trainmod;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import snownee.jade.api.BlockAccessor;
import snownee.jade.api.EntityAccessor;
import snownee.jade.api.IBlockComponentProvider;
import snownee.jade.api.IEntityComponentProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.JadeIds;
import snownee.jade.api.WailaPlugin;
import snownee.jade.api.config.IPluginConfig;
import snownee.jade.api.ui.JadeUI;

@WailaPlugin
public final class TrainJadePlugin implements IWailaPlugin {
    @Override
    public void registerClient(IWailaClientRegistration registration) {
        registration.registerBlockComponent(SignalNameProvider.INSTANCE, TrafficSignal.class);
        registration.registerEntityComponent(RailcarIdentityProvider.INSTANCE, TrainVehicle.class);
        registration.registerEntityComponent(TimetableProvider.INSTANCE, TrainVehicle.class);
        registration.registerEntityComponent(FuelGaugesProvider.INSTANCE, TrainVehicle.class);
        registration.registerEntityComponent(CargoSummaryProvider.INSTANCE, TrainVehicle.class);
        registration.registerEntityComponent(TreecutterStatusProvider.INSTANCE, TreecuttersWorker.class);
    }

    private enum SignalNameProvider implements IBlockComponentProvider {
        INSTANCE;

        private static final Identifier ID = Identifier.fromNamespaceAndPath(Trainmod.ID, "signal_type_name");

        @Override
        public Identifier getUid() { return ID; }

        @Override
        public void appendTooltip(ITooltip tooltip, BlockAccessor accessor, IPluginConfig config) {
            if (!(accessor.getBlockEntity() instanceof SignalDisplay signal)) return;
            if (accessor.getBlock() instanceof TrafficSignal block && signal.type().equals(block.defaultType)) return;
            accessor.getLevel().registryAccess().lookup(SignalType.REGISTRY)
                .flatMap(types -> types.get(ResourceKey.create(SignalType.REGISTRY, signal.type())))
                .ifPresent(type -> tooltip.replace(JadeIds.CORE_OBJECT_NAME, Component.literal(type.value().name())));
        }
    }

    private enum TimetableProvider implements IEntityComponentProvider {
        INSTANCE;

        private static final Identifier ID = Identifier.fromNamespaceAndPath(Trainmod.ID, "timetable");

        @Override
        public Identifier getUid() { return ID; }

        @Override
        public void appendTooltip(ITooltip tooltip, EntityAccessor accessor, IPluginConfig config) {
            if (accessor.getEntity() instanceof TrainVehicle car && !car.timetableName().isEmpty()) {
                tooltip.add(Component.translatable("tooltip.trainmod.timetable_name", car.timetableName()));
                car.nextTimetableStop().ifPresent(stop -> tooltip.add(Component.translatable("tooltip.trainmod.timetable_next_stop", stop)));
            }
        }
    }

    private enum CargoSummaryProvider implements IEntityComponentProvider {
        INSTANCE;

        private static final Identifier ID = Identifier.fromNamespaceAndPath(Trainmod.ID, "cargo_summary");

        @Override
        public Identifier getUid() { return ID; }

        @Override
        public void appendTooltip(ITooltip tooltip, EntityAccessor accessor, IPluginConfig config) {
            if (accessor.getEntity() instanceof TrainVehicle car) {
                for (var entry : car.cargoSummary().items()) {
                    var stack = entry.item().getDefaultInstance();
                    tooltip.add(JadeUI.smallItem(stack));
                    tooltip.append(Component.translatable("tooltip.trainmod.cargo_count", stack.getHoverName(), entry.count()));
                }
            }
        }
    }

    private enum FuelGaugesProvider implements IEntityComponentProvider {
        INSTANCE;

        private static final Identifier ID = Identifier.fromNamespaceAndPath(Trainmod.ID, "fuel_gauges");

        @Override
        public Identifier getUid() { return ID; }

        @Override
        public void appendTooltip(ITooltip tooltip, EntityAccessor accessor, IPluginConfig config) {
            if (accessor.getEntity() instanceof TrainVehicle car) {
                for (var gauge : car.fuelGauges()) tooltip.add(gauge.label());
            }
        }
    }

    private enum TreecutterStatusProvider implements IEntityComponentProvider {
        INSTANCE;

        private static final Identifier ID = Identifier.fromNamespaceAndPath(Trainmod.ID, "treecutter_status");

        @Override
        public Identifier getUid() { return ID; }

        @Override
        public void appendTooltip(ITooltip tooltip, EntityAccessor accessor, IPluginConfig config) {
            if (accessor.getEntity() instanceof TreecuttersWorker worker) {
                worker.workStatus().ifPresent(status -> tooltip.add(status));
            }
        }
    }

    private enum RailcarIdentityProvider implements IEntityComponentProvider {
        INSTANCE;

        private static final Identifier ID = Identifier.fromNamespaceAndPath(Trainmod.ID, "railcar_identity");

        @Override
        public Identifier getUid() { return ID; }

        @Override
        public int getDefaultPriority() { return -6000; }

        @Override
        public void appendTooltip(ITooltip tooltip, EntityAccessor accessor, IPluginConfig config) {
            if (accessor.getEntity() instanceof TrainVehicle car) {
                car.railcarIdentity().ifPresent(identity -> tooltip.add(identity.label()));
            }
        }
    }
}
