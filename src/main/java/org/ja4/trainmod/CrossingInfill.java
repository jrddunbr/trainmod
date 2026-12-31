package org.ja4.trainmod;

import java.util.List;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

/** Joins the corners of diagonal deck cells in the intervening half-blocks. */
final class CrossingInfill {
    private static final double TOP = CrossingDeck.HEIGHT / 16;
    private static final Direction[] SIDES = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final List<Vec3> CORNERS = List.of(new Vec3(0.5, 0, -0.5), new Vec3(0.5, 0, 0.5),
        new Vec3(-0.5, 0, 0.5), new Vec3(-0.5, 0, -0.5));
    private static final VoxelShape[] SHAPES = shapes();
    private static final Surface FLAT = new Surface(null);

    private record Surface(@Nullable CrossingHeading ramp) {
        double height(Vec3 point, Direction neighbor) {
            if (ramp == null) return TOP;
            double x = point.x - neighbor.getStepX();
            double z = point.z - neighbor.getStepZ();
            return TOP * Math.clamp(0.5 + (x * ramp.x + z * ramp.z) / 2, 0, 1);
        }
    }

    record Patch(BlockPos offset, int edges, List<Vec3> outline, double centerHeight,
                 List<CrossingDeck.DeckPanels> cuts) {
        void faces(CrossingDeck.Face face) {
            Vec3 shift = Vec3.atLowerCornerOf(offset);
            Vec3 center = new Vec3(0, centerHeight, 0);
            if (!cuts.isEmpty()) {
                CrossingDeck.Face shifted = (a, b, c, d) -> face.add(a.add(shift), b.add(shift), c.add(shift), d.add(shift));
                for (int i = 0; i < 4; i++) {
                    if (!contains(edges, i)) continue;
                    var triangle = List.of(outline.get((i + 3) % 4), center, outline.get(i));
                    for (var panel : CrossingDeck.clearPanels(triangle, cuts)) CrossingDeck.prism(shifted, panel, 0);
                }
                return;
            }
            center = center.add(shift);
            for (int i = 0; i < 4; i++) {
                if (!contains(edges, i)) continue;
                Vec3 a = outline.get((i + 3) % 4).add(shift);
                Vec3 b = outline.get(i).add(shift);
                face.add(a, center, b, b);
                if (!contains(edges, (i + 3) % 4)) side(face, center, a);
                if (!contains(edges, (i + 1) % 4)) side(face, b, center);
            }
        }

        private static void side(CrossingDeck.Face face, Vec3 a, Vec3 b) {
            face.add(a, a.with(Direction.Axis.Y, 0), b.with(Direction.Axis.Y, 0), b);
        }
    }

    private CrossingInfill() {}

    static VoxelShape collision(BlockGetter level, BlockPos pos, VoxelShape base) {
        VoxelShape result = base;
        for (var side : SIDES) {
            var patch = patch(level, pos, side);
            if (patch == null) continue;
            var shape = CrossingDeck.clearCollision(SHAPES[patch.edges], patch.cuts);
            result = Shapes.or(result, shape.move(side.getStepX(), 0, side.getStepZ()));
        }
        return result;
    }

    static void patches(BlockGetter level, BlockPos pos, Consumer<Patch> consumer) {
        for (var side : SIDES) {
            var patch = patch(level, pos, side);
            if (patch != null) consumer.accept(patch);
        }
    }

    private static @Nullable Patch patch(BlockGetter level, BlockPos owner, Direction towardGap) {
        var gap = owner.relative(towardGap);
        var state = level.getBlockState(gap);
        if (!state.isAir() && (!(state.getBlock() instanceof TrackBlock.CrossingStraight)
            || CrossingDeck.coveredAxis(level, gap, state) != null)) return null;

        var surfaces = new Surface[4];
        for (int i = 0; i < 4; i++) {
            var neighbor = gap.relative(SIDES[i]);
            surfaces[i] = surface(level, neighbor);
        }

        int edges = 0;
        for (int i = 0; i < 4; i++) {
            int next = (i + 1) % 4;
            if (surfaces[i] != null && surfaces[next] != null) edges |= (1 << i) | (1 << next);
        }
        if (edges == 0 || !gap.relative(SIDES[Integer.numberOfTrailingZeros(edges)]).equals(owner)) return null;

        var outline = new Vec3[4];
        double height = 0;
        for (int i = 0; i < 4; i++) {
            int next = (i + 1) % 4;
            Vec3 corner = CORNERS.get(i);
            double sum = 0;
            int count = 0;
            if (contains(edges, i)) {
                sum += surfaces[i].height(corner, SIDES[i]);
                count++;
                var midpoint = CORNERS.get((i + 3) % 4).lerp(corner, 0.5);
                height += surfaces[i].height(midpoint, SIDES[i]);
            }
            if (contains(edges, next)) {
                sum += surfaces[next].height(corner, SIDES[next]);
                count++;
            }
            outline[i] = corner.with(Direction.Axis.Y, count == 0 ? 0 : sum / count);
        }
        return new Patch(gap.subtract(owner), edges, List.of(outline), height / Integer.bitCount(edges),
            CrossingDeck.clearancePanels(level, gap));
    }

    private static @Nullable Surface surface(BlockGetter level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof CrossingDeck.Ramp) {
            var ramp = CrossingHeading.of(state);
            return ramp.diagonal() ? new Surface(ramp) : null;
        }
        return state.getBlock() instanceof CrossingDeck || CrossingDeck.coveredAxis(level, pos, state) != null ? FLAT : null;
    }

    private static boolean contains(int mask, int side) { return (mask & (1 << side)) != 0; }

    private static VoxelShape[] shapes() {
        VoxelShape north = Shapes.empty();
        for (int i = 0; i < 16; i++) {
            double near = i / 32.0, far = (i + 1) / 32.0;
            if (far < 0.5) north = Shapes.or(north, Shapes.box(far, 0, near, 1 - far, TOP, far));
        }
        var rotated = Shapes.rotateHorizontal(north);
        var result = new VoxelShape[16];
        for (int mask = 0; mask < result.length; mask++) {
            VoxelShape shape = Shapes.empty();
            for (int i = 0; i < 4; i++) {
                if (contains(mask, i)) shape = Shapes.or(shape, rotated.get(SIDES[i]));
            }
            result[mask] = shape;
        }
        return result;
    }
}
