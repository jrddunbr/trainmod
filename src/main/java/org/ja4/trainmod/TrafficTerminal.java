package org.ja4.trainmod;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

final class TrafficTerminal extends Item {
    TrafficTerminal(Properties properties) { super(properties); }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        var block = context.getLevel().getBlockState(context.getClickedPos()).getBlock();
        if (!(block instanceof TrafficSignal || block instanceof RailwayBlocks.Stand)) return InteractionResult.PASS;
        if (context.getPlayer() instanceof ServerPlayer player) {
            var pos = context.getClickedPos();
            if (block instanceof TrafficSignal) pos = TrafficSignal.base(pos, context.getLevel().getBlockState(pos));
            RailwayConsole.pairing(player, pos, context.getHand());
        }
        return InteractionResult.SUCCESS;
    }
}
