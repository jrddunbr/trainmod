package org.ja4.trainmod;

import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Prediction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

final class TicketBooth extends DoublePlantBlock {
    private static final EnumProperty<Direction> FACING = HorizontalDirectionalBlock.FACING;
    private static final Map<Direction, VoxelShape> LOWER = Shapes.rotateHorizontal(
        Shapes.or(box(1, 0, 2, 15, 16, 15), box(0.5, 14.5, 0.5, 15.5, 16, 15.5)));
    private static final Map<Direction, VoxelShape> PLINTH = Shapes.rotateHorizontal(box(1, -8, 2, 15, 0, 15));
    private static final Map<Direction, VoxelShape> UPPER = Shapes.rotateHorizontal(Shapes.or(
        box(1, 0, 2, 3, 14, 15), box(13, 0, 2, 15, 14, 15), box(3, 0, 13.5, 13, 14, 15),
        box(0, 12, 0, 16, 16, 16)));

    TicketBooth(Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(FACING, Direction.NORTH));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        super.createBlockStateDefinition(builder);
        builder.add(FACING, StationFurniture.LOW);
    }

    @Override
    public @Nullable BlockState getStateForPlacement(BlockPlaceContext context) {
        var state = super.getStateForPlacement(context);
        var player = context.getPlayer();
        if (state == null || player != null && !context.getLevel().mayInteract(player, context.getClickedPos().above())) {
            return null;
        }
        return state.setValue(FACING, context.getHorizontalDirection().getOpposite()).setValue(StationFurniture.LOW,
            StationFurniture.hasPlatformBelow(context.getLevel(), context.getClickedPos()));
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, @Nullable LivingEntity player, ItemStack stack) {
        level.setBlockAndUpdate(pos.above(), state.setValue(HALF, DoubleBlockHalf.UPPER));
    }

    @Override
    protected boolean mayPlaceOn(BlockState support, BlockGetter level, BlockPos pos) {
        return StationFurniture.isPlatform(support) || support.isFaceSturdy(level, pos, Direction.UP);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        if (side == Direction.DOWN && state.getValue(HALF) == DoubleBlockHalf.LOWER) {
            state = state.setValue(StationFurniture.LOW, StationFurniture.isPlatformSlab(neighbor));
        }
        return super.updateShape(state, level, ticks, pos, side, neighborPos, neighbor, random);
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return state.setValue(FACING, rotation.rotate(state.getValue(FACING)));
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return state.rotate(mirror.getRotation(state.getValue(FACING)));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        Direction facing = state.getValue(FACING);
        if (state.getValue(HALF) == DoubleBlockHalf.UPPER) return UPPER.get(facing);
        return state.getValue(StationFurniture.LOW) ? Shapes.or(LOWER.get(facing), PLINTH.get(facing)) : LOWER.get(facing);
    }

    @Override
    protected InteractionResult useItemOn(ItemStack held, BlockState state, Level level, BlockPos pos,
                                           Player player, InteractionHand hand, BlockHitResult hit) {
        if (!held.is(Items.PAPER)) return InteractionResult.TRY_WITH_EMPTY_HAND;
        if (player instanceof net.minecraft.server.level.ServerPlayer server) RailwayConsole.ticket(server, pos, hand);
        return InteractionResult.SUCCESS;
    }

    static boolean purchase(net.minecraft.server.level.ServerLevel level, Player player, InteractionHand hand, java.util.UUID id) {
        var station = StationDestinations.get(level).byId(id);
        var held = player.getItemInHand(hand);
        if (station == null || !held.is(Items.PAPER)) return false;
        held.consume(1, player);
        player.getInventory().placeItemBackInInventory(Timetable.ticket(level, station), Prediction.SERVER_ONLY);
        return true;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player,
                                                BlockHitResult hit) {
        if (!level.isClientSide()) player.sendOverlayMessage(Component.translatable("message.trainmod.ticket_booth_paper"));
        return InteractionResult.SUCCESS;
    }
}
