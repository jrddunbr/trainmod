package org.ja4.trainmod;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.Vec3;

enum CrossingHeading {
    SOUTH(0, 1), SOUTH_WEST(-1, 1), WEST(-1, 0), NORTH_WEST(-1, -1),
    NORTH(0, -1), NORTH_EAST(1, -1), EAST(1, 0), SOUTH_EAST(1, 1);

    static final BooleanProperty DIAGONAL = BooleanProperty.create("diagonal");
    static final List<CrossingHeading> AXES = List.of(SOUTH, SOUTH_WEST, WEST, NORTH_WEST);
    private static final CrossingHeading[] HEADINGS = values();
    final int x;
    final int z;

    CrossingHeading(int x, int z) {
        this.x = x;
        this.z = z;
    }

    static CrossingHeading of(BlockState state) {
        int facing = state.getValue(BlockStateProperties.HORIZONTAL_FACING).get2DDataValue();
        return HEADINGS[2 * facing + (state.getValue(DIAGONAL) ? 1 : 0)];
    }

    static CrossingHeading of(Vec3 tangent) {
        int steps = (int) Math.round(Math.atan2(-tangent.x, tangent.z) / (Math.PI / 4));
        return HEADINGS[steps & 7];
    }

    static BlockState place(BlockState state, BlockPlaceContext context) {
        return HEADINGS[Math.round(context.getRotation() / 45) & 7].apply(state);
    }

    BlockState apply(BlockState state) {
        return state.setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.from2DDataValue(ordinal() / 2))
            .setValue(DIAGONAL, diagonal());
    }

    static BlockState rotate(BlockState state, Rotation rotation) {
        int turns = switch (rotation) {
            case NONE -> 0;
            case CLOCKWISE_90 -> 2;
            case CLOCKWISE_180 -> 4;
            case COUNTERCLOCKWISE_90 -> -2;
        };
        return of(state).turn(turns).apply(state);
    }

    static BlockState mirror(BlockState state, Mirror mirror) {
        int heading = of(state).ordinal();
        return switch (mirror) {
            case NONE -> state;
            case LEFT_RIGHT -> HEADINGS[(4 - heading) & 7].apply(state);
            case FRONT_BACK -> HEADINGS[(-heading) & 7].apply(state);
        };
    }

    CrossingHeading turn(int steps) { return HEADINGS[(ordinal() + steps) & 7]; }

    CrossingHeading axis() { return HEADINGS[ordinal() & 3]; }

    boolean diagonal() { return (ordinal() & 1) != 0; }

    double blockLength() { return diagonal() ? Math.sqrt(2) : 1; }

    BlockPos step(BlockPos pos, int count) { return pos.offset(x * count, 0, z * count); }
}
