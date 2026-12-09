package org.ja4.trainmod;

import java.util.Optional;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerLevelAccess;
import net.minecraft.world.inventory.StonecutterMenu;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

final class CabooseMenu extends ChestMenu {
    static final int CRAFTING = 0;
    static final int FURNACE = 1;
    static final int STONECUTTER = 2;

    private final @Nullable TrainVehicle car;

    CabooseMenu(int id, Inventory inventory) {
        this(id, inventory, null);
    }

    CabooseMenu(int id, Inventory inventory, @Nullable TrainVehicle car) {
        super(Trainmod.CABOOSE_MENU.get(), id, inventory, car == null ? new SimpleContainer(9) : car.cargo, 1);
        this.car = car;
    }

    @Override
    public boolean stillValid(Player player) { return car == null || car.workbenchInRange(player); }

    @Override
    public boolean clickMenuButton(Player player, int button) {
        if (car == null || !stillValid(player)) return false;
        switch (button) {
            case CRAFTING -> car.openCraftingMenu(player, workbenchAccess(car));
            case FURNACE -> car.openCabooseFurnace(player);
            case STONECUTTER -> player.openMenu(new SimpleMenuProvider((id, inventory, opener) ->
                new StonecutterMenu(id, inventory, workbenchAccess(car)) {
                    @Override
                    public boolean stillValid(Player player) { return car.workbenchInRange(player); }
                }, Component.translatable("container.stonecutter")));
            default -> { return false; }
        }
        return true;
    }

    private static ContainerLevelAccess workbenchAccess(TrainVehicle car) {
        return new ContainerLevelAccess() {
            @Override
            public <T> Optional<T> evaluate(BiFunction<Level, BlockPos, T> action) {
                return Optional.of(action.apply(car.level(), car.blockPosition()));
            }
        };
    }
}
