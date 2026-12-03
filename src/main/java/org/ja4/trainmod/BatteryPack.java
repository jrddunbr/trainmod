package org.ja4.trainmod;

import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.transfer.access.ItemAccess;
import net.neoforged.neoforge.transfer.energy.EnergyHandler;
import net.neoforged.neoforge.transfer.energy.ItemAccessEnergyHandler;
import net.neoforged.neoforge.transfer.item.VanillaContainerWrapper;
import org.jspecify.annotations.Nullable;

final class BatteryPack extends Item {
    static final int CAPACITY = VehicleFuel.SHUNTER_BATTERY_CAPACITY;

    BatteryPack(Properties properties) { super(properties); }

    static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerItem(Capabilities.Energy.ITEM, (stack, access) -> new ItemAccessEnergyHandler(access,
            Trainmod.BATTERY_PACK_ENERGY.get(), CAPACITY, RailPowerBuffer.TRANSFER_LIMIT), Trainmod.BATTERY_PACK.get());
    }

    static boolean isEnergyItem(ItemStack stack) {
        return !stack.isEmpty() && ItemAccess.forStack(stack.copyWithCount(1)).getCapability(Capabilities.Energy.ITEM) != null;
    }

    static @Nullable EnergyHandler slotEnergy(Container inventory, int slot) {
        if (inventory.getItem(slot).isEmpty()) return null;
        var access = ItemAccess.forHandlerIndexStrict(VanillaContainerWrapper.of(inventory), slot);
        return access.getCapability(Capabilities.Energy.ITEM);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flag) {
        tooltip.accept(Component.translatable("tooltip.trainmod.battery_pack", energy(stack), CAPACITY).withStyle(ChatFormatting.GRAY));
    }

    @Override
    public boolean isBarVisible(ItemStack stack) { return true; }

    @Override
    public int getBarWidth(ItemStack stack) { return Math.round(13 * fullness(stack)); }

    @Override
    public int getBarColor(ItemStack stack) { return Mth.hsvToRgb(fullness(stack) / 3, 1, 1); }

    private static float fullness(ItemStack stack) { return (float) energy(stack) / CAPACITY; }

    private static int energy(ItemStack stack) { return stack.getOrDefault(Trainmod.BATTERY_PACK_ENERGY.get(), 0); }
}
