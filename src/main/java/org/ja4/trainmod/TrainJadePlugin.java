package org.ja4.trainmod;

import net.minecraft.resources.Identifier;
import snownee.jade.api.EntityAccessor;
import snownee.jade.api.IEntityComponentProvider;
import snownee.jade.api.ITooltip;
import snownee.jade.api.IWailaClientRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.WailaPlugin;
import snownee.jade.api.config.IPluginConfig;

@WailaPlugin
public final class TrainJadePlugin implements IWailaPlugin {
    @Override
    public void registerClient(IWailaClientRegistration registration) {
        registration.registerEntityComponent(RailcarIdentityProvider.INSTANCE, TrainVehicle.class);
        registration.registerEntityComponent(TreecutterStatusProvider.INSTANCE, TreecuttersWorker.class);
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
