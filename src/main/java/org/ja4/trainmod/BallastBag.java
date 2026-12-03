package org.ja4.trainmod;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

final class BallastBag extends Item {
    BallastBag(Properties properties) { super(properties); }

    @Override
    public boolean isBarVisible(ItemStack stack) { return true; }

    @Override
    public int getBarWidth(ItemStack stack) { return Math.round(13 * fullness(stack)); }

    @Override
    public int getBarColor(ItemStack stack) { return Mth.hsvToRgb(fullness(stack) / 3, 1, 1); }

    private static float fullness(ItemStack stack) {
        return (float) portions(stack) / TrackWork.BALLAST_PORTIONS;
    }

    static int portions(ItemStack stack) {
        return stack.getOrDefault(Trainmod.BALLAST_BAG_PORTIONS.get(), 0);
    }

    static boolean canUse(ItemStack stack) {
        return stack.is(Trainmod.BALLAST.get().asItem()) || stack.is(Trainmod.BALLAST_BAG.get());
    }

    static InteractionResult useOnTrack(ServerLevel level, ServerPlayer player, InteractionHand hand, BlockPos rail,
                                        ItemStack held) {
        if (!player.getAbilities().mayBuild) return InteractionResult.CONSUME;

        boolean placed = held.is(Trainmod.BALLAST_BAG.get())
            ? spread(level, player, rail, held) : open(level, player, hand, rail, held);
        if (!placed) return InteractionResult.CONSUME;
        player.getInventory().setChanged();
        TrackWork.playBallastSound(level, player, rail);
        return InteractionResult.SUCCESS_SERVER;
    }

    private static boolean open(ServerLevel level, ServerPlayer player, InteractionHand hand, BlockPos rail,
                                ItemStack ballast) {
        Inventory inventory = player.getInventory();
        boolean replaceHand = ballast.getCount() == 1 && !player.hasInfiniteMaterials();
        int slot = inventory.getFreeSlot();
        if (!replaceHand && slot == Inventory.NOT_FOUND_INDEX) {
            player.sendOverlayMessage(Component.translatable("message.trainmod.ballast_bag_inventory_full"));
            return false;
        }
        if (!fillTies(level, player, rail)) return false;

        var bag = new ItemStack(Trainmod.BALLAST_BAG.get());
        bag.set(Trainmod.BALLAST_BAG_PORTIONS.get(), TrackWork.BALLAST_PORTIONS - 1);
        ballast.consume(1, player);
        if (replaceHand) {
            player.setItemInHand(hand, bag);
        } else if (Inventory.isHotbarSlot(slot)) {
            inventory.setItem(slot, bag);
            inventory.setSelectedSlot(slot);
            player.inventoryMenu.broadcastChanges();
            player.connection.send(new ClientboundSetHeldSlotPacket(slot));
        } else {
            inventory.setItem(slot, ballast);
            player.setItemInHand(hand, bag);
        }
        return true;
    }

    private static boolean spread(ServerLevel level, ServerPlayer player, BlockPos rail, ItemStack bag) {
        int remaining = portions(bag);
        ItemStack refill = remaining <= 1 ? findBallast(player) : ItemStack.EMPTY;
        boolean canRefill = !refill.isEmpty() || player.hasInfiniteMaterials();
        if (remaining == 0 && !canRefill) {
            player.sendOverlayMessage(Component.translatable("message.trainmod.ballast_bag_empty"));
            return false;
        }
        if (!fillTies(level, player, rail)) return false;

        if (remaining <= 1 && canRefill) {
            if (!refill.isEmpty()) refill.consume(1, player);
            remaining += TrackWork.BALLAST_PORTIONS;
        }
        bag.set(Trainmod.BALLAST_BAG_PORTIONS.get(), remaining - 1);
        return true;
    }

    private static boolean fillTies(ServerLevel level, ServerPlayer player, BlockPos rail) {
        return TrackWork.ballast(level, player, rail.below(), 1, TrainVehicle.BallastMode.TRACK_ONLY, List.of()) == 1;
    }

    private static ItemStack findBallast(ServerPlayer player) {
        Inventory inventory = player.getInventory();
        Item ballast = Trainmod.BALLAST.get().asItem();
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            ItemStack stack = inventory.getItem(slot);
            if (stack.is(ballast)) return stack;
        }
        ItemStack offhand = player.getOffhandItem();
        return offhand.is(ballast) ? offhand : ItemStack.EMPTY;
    }
}
