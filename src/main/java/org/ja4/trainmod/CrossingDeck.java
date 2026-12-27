package org.ja4.trainmod;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.ScheduledTickAccess;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

class CrossingDeck extends Block {
    static final double HEIGHT = 3.75;
    private static final double RAIL_CENTER = 0.5 - CurveBanking.GAUGE / 2;
    private static final double OUTER_EDGE = RAIL_CENTER - 0.036;
    private static final double INNER_EDGE = RAIL_CENTER + RailProfile.TOP_HALF_WIDTH + 0.07;
    private static final double[][] PANELS = {{0, OUTER_EDGE}, {INNER_EDGE, 1 - INNER_EDGE}, {1 - OUTER_EDGE, 1}};
    private static final VoxelShape TRACK_Z = trackShape();
    private static final VoxelShape TRACK_X = Shapes.rotateHorizontal(TRACK_Z).get(Direction.EAST);
    private static final Map<CrossingHeading, VoxelShape> TRACK_DIAGONAL = new EnumMap<>(CrossingHeading.class);
    private static final List<Vec3> CELL = List.of(new Vec3(-0.5, 0, -0.5), new Vec3(-0.5, 0, 0.5),
        new Vec3(0.5, 0, 0.5), new Vec3(0.5, 0, -0.5));
    private static final VoxelShape FLAT = box(0, 0, 0, 16, HEIGHT, 16);
    private final boolean ramp;

    static {
        for (var heading : List.of(CrossingHeading.SOUTH_WEST, CrossingHeading.NORTH_WEST)) {
            TRACK_DIAGONAL.put(heading, diagonalCollision(heading));
        }
    }

    CrossingDeck(Properties properties, boolean ramp) {
        super(properties);
        this.ramp = ramp;
        if (ramp) registerDefaultState(defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, Direction.NORTH)
            .setValue(CrossingHeading.DIAGONAL, false));
    }

    static final class Ramp extends CrossingDeck {
        Ramp(Properties properties) { super(properties, true); }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
            builder.add(BlockStateProperties.HORIZONTAL_FACING, CrossingHeading.DIAGONAL);
        }
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return ramp ? CrossingHeading.place(defaultBlockState(), context) : defaultBlockState();
    }

    @Override
    protected BlockState rotate(BlockState state, Rotation rotation) {
        return ramp ? CrossingHeading.rotate(state, rotation) : state;
    }

    @Override
    protected BlockState mirror(BlockState state, Mirror mirror) {
        return ramp ? CrossingHeading.mirror(state, mirror) : state;
    }

    @Override
    protected boolean canSurvive(BlockState state, LevelReader level, BlockPos pos) {
        return TrackBlock.supported(level, pos);
    }

    @Override
    protected BlockState updateShape(BlockState state, LevelReader level, ScheduledTickAccess ticks, BlockPos pos,
                                     Direction side, BlockPos neighborPos, BlockState neighbor, RandomSource random) {
        return side == Direction.DOWN && !canSurvive(state, level, pos) ? Blocks.AIR.defaultBlockState()
            : super.updateShape(state, level, ticks, pos, side, neighborPos, neighbor, random);
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return FLAT;
    }

    @Override
    protected VoxelShape getCollisionShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return CrossingInfill.collision(level, pos, FLAT);
    }

    static boolean connects(BlockState state, CrossingHeading towardRails) {
        return state.getBlock() instanceof CrossingDeck deck && (!deck.ramp || CrossingHeading.of(state) == towardRails);
    }

    private static @Nullable CrossingHeading railAxis(BlockState state) {
        if (!(state.getBlock() instanceof TrackBlock.CrossingStraight track)) return null;
        return CrossingHeading.of(track.shape(state).routes().getFirst().tangent(0)).axis();
    }

    static @Nullable CrossingHeading coveredAxis(BlockGetter level, BlockPos pos, BlockState state) {
        var rail = railAxis(state);
        if (rail == null) return null;
        for (var road : CrossingHeading.AXES) {
            if (crosses(level, pos, rail, road)) return rail;
        }
        return null;
    }

    static boolean coversRoad(BlockGetter level, BlockPos pos, BlockState state, CrossingHeading road) {
        var rail = railAxis(state);
        return rail != null && crosses(level, pos, rail, road);
    }

    private static boolean crosses(BlockGetter level, BlockPos pos, CrossingHeading rail, CrossingHeading road) {
        var reverse = road.turn(4);
        return rail != road.axis() && connects(level.getBlockState(road.step(pos, 1)), reverse)
            && connects(level.getBlockState(reverse.step(pos, 1)), road);
    }

    static VoxelShape trackCollision(BlockGetter level, BlockPos pos, BlockState state) {
        var axis = coveredAxis(level, pos, state);
        if (axis == null) return Shapes.empty();
        VoxelShape panels = axis.diagonal() ? TRACK_DIAGONAL.get(axis) : axis == CrossingHeading.SOUTH ? TRACK_Z : TRACK_X;
        return CrossingInfill.collision(level, pos, panels);
    }

    private static Vec3 perpendicular(CrossingHeading heading) {
        return new Vec3(-heading.z, 0, heading.x).normalize();
    }

    private static double panelLow(double[] panel) { return panel[0] == 0 ? -1 : panel[0] - 0.5; }

    private static double panelHigh(double[] panel) { return panel[1] == 1 ? 1 : panel[1] - 0.5; }

    private static VoxelShape diagonalCollision(CrossingHeading heading) {
        Vec3 normal = perpendicular(heading);
        VoxelShape shape = Shapes.empty();
        // Keep the collision strips inside each panel so the approximations do not fill the flangeways.
        int slices = 32;
        for (int i = 0; i < slices; i++) {
            double x0 = i / (double) slices - 0.5;
            double x1 = (i + 1) / (double) slices - 0.5;
            for (var panel : PANELS) {
                double a = panelLow(panel) / normal.z, b = panelHigh(panel) / normal.z;
                double atLeft = -x0 * normal.x / normal.z, atRight = -x1 * normal.x / normal.z;
                double z0 = Math.max(-0.5, Math.min(a, b) + Math.max(atLeft, atRight));
                double z1 = Math.min(0.5, Math.max(a, b) + Math.min(atLeft, atRight));
                if (z1 > z0) shape = Shapes.or(shape, Shapes.box(x0 + 0.5, 0, z0 + 0.5, x1 + 0.5, HEIGHT / 16, z1 + 0.5));
            }
        }
        return shape.optimize();
    }

    private static VoxelShape trackShape() {
        VoxelShape shape = Shapes.empty();
        for (var panel : PANELS) shape = Shapes.or(shape, box(panel[0] * 16, 0, 0, panel[1] * 16, HEIGHT, 16));
        return shape;
    }

    @FunctionalInterface
    interface Face {
        void add(Vec3 a, Vec3 b, Vec3 c, Vec3 d);
    }

    static void rampFaces(Face face) {
        profile(face, -0.5, 0.5, 0, HEIGHT / 16, 0);
    }

    static void diagonalRampFaces(Face face) {
        var top = CELL.stream().map(p -> new Vec3(p.x, (0.5 + (p.x - p.z) / 2) * HEIGHT / 16, p.z)).toList();
        prism(face, top, 0);
    }

    static void panelFaces(CrossingHeading axis, Face face) {
        if (axis.diagonal()) {
            // Recessed concrete covers ballast in the flangeways below the rail heads.
            double floor = 3.05 / 16;
            profile(face, -0.5, 0.5, 0.15625, floor, floor);
            Vec3 normal = perpendicular(axis);
            for (var panel : PANELS) {
                var polygon = RailMesh.clip(RailMesh.clip(CELL, normal, panelHigh(panel)), normal.reverse(), -panelLow(panel));
                var top = polygon.stream().map(p -> new Vec3(p.x, HEIGHT / 16, p.z)).toList();
                prism(face, top, 0.15625);
            }
            return;
        }
        Face oriented = axis == CrossingHeading.SOUTH ? face
            : (a, b, c, d) -> face.add(turn(a), turn(b), turn(c), turn(d));
        for (var panel : PANELS) profile(oriented, panel[0] - 0.5, panel[1] - 0.5, 0.15625, HEIGHT / 16, HEIGHT / 16);
    }

    private static void prism(Face face, List<Vec3> top, double y) {
        var bottom = top.stream().map(p -> p.with(Direction.Axis.Y, y)).toList();
        for (int i = 1; i + 1 < top.size(); i += 2) {
            int end = Math.min(i + 2, top.size() - 1);
            face.add(top.getFirst(), top.get(i), top.get(i + 1), top.get(end));
            face.add(bottom.getFirst(), bottom.get(end), bottom.get(i + 1), bottom.get(i));
        }
        for (int i = 0; i < top.size(); i++) {
            int next = (i + 1) % top.size();
            face.add(top.get(i), bottom.get(i), bottom.get(next), top.get(next));
        }
    }

    private static Vec3 turn(Vec3 point) { return new Vec3(-point.z, point.y, point.x); }

    private static void profile(Face face, double left, double right, double bottom, double north, double south) {
        var a = new Vec3(left, north, -0.5);
        var b = new Vec3(left, south, 0.5);
        var c = new Vec3(right, south, 0.5);
        var d = new Vec3(right, north, -0.5);
        var ab = a.with(Direction.Axis.Y, bottom);
        var bb = b.with(Direction.Axis.Y, bottom);
        var cb = c.with(Direction.Axis.Y, bottom);
        var db = d.with(Direction.Axis.Y, bottom);
        face.add(a, b, c, d);
        face.add(a, ab, bb, b);
        face.add(d, c, cb, db);
        face.add(a, d, db, ab);
        if (south > bottom) face.add(b, bb, cb, c);
        face.add(ab, db, cb, bb);
    }
}
