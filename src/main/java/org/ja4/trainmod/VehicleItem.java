package org.ja4.trainmod;

import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class VehicleItem extends Item {
    private final TrainVehicle.Kind kind;
    private final Function<ServerLevel, TrainVehicle> factory;

    VehicleItem(Properties properties, TrainVehicle.Kind kind) {
        this(properties, kind, level -> new TrainVehicle(Trainmod.VEHICLES.get(kind).get(), level, kind));
    }

    VehicleItem(Properties properties, TrainVehicle.Kind kind, Function<ServerLevel, TrainVehicle> factory) {
        super(properties);
        this.kind = kind;
        this.factory = factory;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display,
                                Consumer<Component> tooltip, TooltipFlag flag) {
        var identity = stack.get(Trainmod.RAILCAR_IDENTITY.get());
        if (identity != null) tooltip.accept(identity.label().withStyle(ChatFormatting.GRAY));
        if (kind != TrainVehicle.Kind.CUSTOM) {
            tooltip.accept(Component.translatable("tooltip.trainmod." + kind.id()).withStyle(ChatFormatting.GRAY));
        }
    }

    @Override
    public void inventoryTick(ItemStack stack, ServerLevel level, Entity owner, @Nullable EquipmentSlot slot) {
        if (owner instanceof Player player) numberStack(stack, level, player);
    }

    @Override
    public void onCraftedBy(ItemStack stack, Player player) {
        if (player.level() instanceof ServerLevel level) numberStack(stack, level, player);
    }

    @Override
    public void onCraftedPostProcess(ItemStack stack, Level level) {
        if (level instanceof ServerLevel server) numberStack(stack, server, null);
    }

    private static void numberStack(ItemStack stack, ServerLevel level, @Nullable Player player) {
        if (stack.isEmpty() || stack.has(Trainmod.RAILCAR_IDENTITY.get())) return;
        var railroad = RailroadPreferences.forPlayer(player);
        if (railroad != null) stack.set(Trainmod.RAILCAR_IDENTITY.get(), RailcarNumbering.assign(level, railroad));
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (!(context.getLevel() instanceof ServerLevel level) || context.getPlayer() == null) {
            return InteractionResult.SUCCESS;
        }
        BlockPos cell = context.getClickedPos();
        if (!RailNetwork.isRail(level.getBlockState(cell))) {
            cell = cell.above();
        }
        Vec3 forward = context.getPlayer().getViewVector(1).multiply(1, 0, 1);
        RailNetwork.Position position = RailNetwork.locate(level, cell, TrackGeometry.origin(cell), forward);
        if (TrackBlock.broken(level.getBlockState(cell)) || position == null
            || Turntable.atTrack(level, position.rail().root()) instanceof Turntable.Machine table && table.turning()
            || position.point().distanceToSqr(TrackGeometry.origin(cell)) > 0.8) {
            context.getPlayer().sendOverlayMessage(Component.translatable("message.trainmod.place_vehicle"));
            return InteractionResult.FAIL;
        }
        TrainVehicle vehicle = factory.apply(level);
        if (vehicle == null) return InteractionResult.FAIL;
        if (kind == TrainVehicle.Kind.TUNNEL_BORE) {
            position = BoreDrive.placement(level, position);
            if (position == null) {
                context.getPlayer().sendOverlayMessage(Component.translatable("message.trainmod.bore_support"));
                return InteractionResult.FAIL;
            }
        }
        if (!level.mayInteract(context.getPlayer(), cell) || !vehicle.canMoveTo(level, position, java.util.Set.of())) {
            return InteractionResult.FAIL;
        }
        ItemStack stack = context.getItemInHand();
        var identity = stack.get(Trainmod.RAILCAR_IDENTITY.get());
        if (identity == null) {
            var railroad = RailroadPreferences.forPlayer(context.getPlayer());
            identity = RailcarNumbering.assign(level, railroad == null ? ServerConfig.railroad() : railroad);
        }
        vehicle.setRailcarIdentity(identity);
        vehicle.loadRailcarItemData(stack);
        var storedFluid = stack.get(Trainmod.TANK_CAR_FLUID.get());
        if (vehicle.tank != null && storedFluid != null && !storedFluid.isEmpty()) {
            vehicle.tank.set(0, net.neoforged.neoforge.transfer.fluid.FluidResource.of(storedFluid),
                Math.min(storedFluid.getAmount(), CargoStation.CAR_TANK_CAPACITY));
        }
        vehicle.moveToRail(position);
        vehicle.setOldPosAndRot();
        if (!level.addFreshEntity(vehicle)) {
            return InteractionResult.FAIL;
        }
        stack.consume(1, context.getPlayer());
        // Creative placement keeps the source stack for the next car.
        if (!stack.isEmpty()) stack.remove(Trainmod.RAILCAR_IDENTITY.get());
        return InteractionResult.SUCCESS;
    }
}
