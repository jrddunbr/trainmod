package org.ja4.trainmod;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;

final class RosterItem extends Item {
    RosterItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (player instanceof ServerPlayer server) RosterMenu.open(server, null);
        return InteractionResult.SUCCESS;
    }

    static boolean heldBy(Player player) {
        return player.getMainHandItem().is(Trainmod.ROSTER.get()) || player.getOffhandItem().is(Trainmod.ROSTER.get());
    }
}
