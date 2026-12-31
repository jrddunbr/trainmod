package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

final class FlyoverFlag extends HorizontalDirectionalBlock {
    static final IntegerProperty ANGLE = IntegerProperty.create("angle", 0, 2);
    static final BooleanProperty COVERED = BooleanProperty.create("covered");
    enum Angle {
        FORWARD, PERPENDICULAR, REVERSE;

        String id() { return name().toLowerCase(java.util.Locale.ROOT); }
    }
    private static final int SEARCH_DEPTH = 32;
    private static final VoxelShape OUTLINE = box(1, 0, 1, 15, 15, 15);

    FlyoverFlag(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(ANGLE, 1).setValue(COVERED, true));
    }

    static @Nullable BlockState at(Level level, BlockPos upper, BridgeAlignment along) {
        var across = along.across();
        for (var facing : new Direction[]{across, across.getOpposite()}) {
            var side = upper.relative(facing.getOpposite());
            if (!level.isLoaded(side)) continue;
            var probe = side.mutable();
            for (int depth = 0; depth <= SEARCH_DEPTH && side.getY() - depth >= level.getMinY(); depth++) {
                var state = level.getBlockState(probe.setY(side.getY() - depth));
                if (state.getBlock() instanceof FlyoverFlag && state.getValue(FACING) == facing) return state;
                if (depth > 0 && FlyoverWork.levelLine(level, probe.relative(facing), along)) break;
            }
        }
        return null;
    }

    static BridgeAlignment lowerHeading(BridgeAlignment upper, int angle) {
        upper = FlyoverWork.canonical(upper);
        int dx = upper.dx();
        int dz = upper.dz();
        return switch (angle) {
            case 0 -> new BridgeAlignment(Integer.signum(dx + dz), Integer.signum(dz - dx));
            case 1 -> new BridgeAlignment(-dz, dx);
            case 2 -> new BridgeAlignment(Integer.signum(dx - dz), Integer.signum(dz + dx));
            default -> throw new IllegalArgumentException("flyover angle " + angle);
        };
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        if (context.getLevel().getBlockState(context.getClickedPos()).is(Culvert.STREAM_FALLS)) return null;
        return defaultBlockState().setValue(FACING, context.getHorizontalDirection());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, ANGLE, COVERED);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return OUTLINE;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        if (!level.isClientSide() && level.mayInteract(player, pos)) {
            var next = player.isShiftKeyDown() ? state.cycle(COVERED) : state.cycle(ANGLE);
            if (level.setBlockAndUpdate(pos, next)) {
                player.sendOverlayMessage(Component.translatable("message.trainmod.flyover_flag",
                    Component.translatable("message.trainmod.flyover_flag." + Angle.values()[next.getValue(ANGLE)].id()),
                    Component.translatable("message.trainmod.flyover_flag." + (next.getValue(COVERED) ? "covered" : "bridge"))));
            }
        }
        return InteractionResult.SUCCESS;
    }
}
