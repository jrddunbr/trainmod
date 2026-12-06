package org.ja4.refrigerationcar;

import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTabs;
import net.minecraft.world.item.Item;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.ja4.trainmod.api.RailcarBehavior;
import org.ja4.trainmod.api.RailcarType;

@Mod(RefrigerationCar.ID)
public final class RefrigerationCar {
    public static final String ID = "refrigeration_car";
    private static final DeferredRegister.Entities ENTITIES = DeferredRegister.createEntities(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    private static final Component TITLE = Component.translatable("entity.refrigeration_car.refrigeration_car");

    public static final RailcarType.Registration CAR = RailcarType.register(ENTITIES, ITEMS, "refrigeration_car",
        new RailcarType.Definition(Identifier.fromNamespaceAndPath("trainmod", "boxcar_body"), 0.9f, 1.1875f, 3,
            List.of(new AABB(-0.45, 0.02, -1.38, 0.45, 1.1875, 1.38)),
            new AABB(0.07, 0.58, -1.59, 0.38, 0.92, -1.44)), RefrigerationBehavior::new);
    public static final DeferredItem<Item> ROTTEN_POTATO = ITEMS.registerItem("rotten_potato", Item::new);

    public RefrigerationCar(IEventBus bus) {
        ENTITIES.register(bus);
        ITEMS.register(bus);
        bus.addListener(this::addCreativeItems);
    }

    private void addCreativeItems(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey().equals(CreativeModeTabs.TOOLS_AND_UTILITIES)) event.accept(CAR.item().get());
        if (event.getTabKey().equals(CreativeModeTabs.INGREDIENTS)) event.accept(ROTTEN_POTATO.get());
    }

    private static final class RefrigerationBehavior extends RailcarBehavior {
        private PotatoCargo cargo;

        RefrigerationBehavior(Entity entity) { super(entity); }

        @Override
        public void serverTick(ServerLevel level, CompoundTag state) {
            cargo().spoil(level.getGameTime());
        }

        @Override
        public double additionalMass(ServerLevel level, CompoundTag state) {
            return cargo().additionalMass();
        }

        @Override
        public void interact(RailcarType.Interaction click) {
            var car = entity();
            var storage = cargo();
            click.player().openMenu(new SimpleMenuProvider((id, inventory, player) ->
                new ChestMenu(MenuType.GENERIC_9x3, id, inventory, storage, PotatoCargo.ROWS) {
                    @Override
                    public boolean stillValid(Player viewer) {
                        return car.isAlive() && car.level() == viewer.level() && viewer.distanceToSqr(car) <= 64;
                    }
                }, TITLE));
        }

        private PotatoCargo cargo() {
            if (cargo == null) cargo = new PotatoCargo(entity());
            return cargo;
        }
    }
}
