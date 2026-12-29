package org.ja4.trainmod;

import java.util.Locale;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

final class SignalController extends Block {
    SignalController(Properties properties) { super(properties); }

    @Override
    protected boolean shouldRedstoneWireConnectTo(BlockState state, BlockGetter level, BlockPos pos,
                                                   @org.jspecify.annotations.Nullable Direction side) {
        return side != null && side.getAxis().isHorizontal();
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState previous, boolean moved) {
        if (level instanceof ServerLevel server && !previous.is(this)) TrafficControl.get(server).placeController(pos);
    }

    @Override
    protected void affectNeighborsAfterRemoval(BlockState state, ServerLevel level, BlockPos pos, boolean moved) {
        TrafficControl.get(level).removeController(pos);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (player instanceof ServerPlayer server) {
            var key = "signal_aspect.trainmod." + inputAspect(server.level(), pos).name().toLowerCase(Locale.ROOT);
            server.sendOverlayMessage(Component.translatable("message.trainmod.signal_controller_aspect", Component.translatable(key)));
        }
        return InteractionResult.SUCCESS;
    }

    static TrafficControl.Aspect inputAspect(ServerLevel level, BlockPos pos) {
        var aspect = TrafficControl.Aspect.STOP;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            var neighbor = pos.relative(side);
            if (!level.isLoaded(neighbor)) return TrafficControl.Aspect.STOP;
            if (level.getSignal(neighbor, side) == 0) continue;
            if (aspect != TrafficControl.Aspect.STOP) return TrafficControl.Aspect.STOP;
            aspect = switch (side) {
                case NORTH -> TrafficControl.Aspect.APPROACH;
                case EAST -> TrafficControl.Aspect.ADVANCE_APPROACH;
                case SOUTH -> TrafficControl.Aspect.CLEAR;
                case WEST -> TrafficControl.Aspect.DIVERGING;
                default -> throw new IllegalArgumentException("Unexpected controller input side " + side);
            };
        }
        return aspect;
    }
}
