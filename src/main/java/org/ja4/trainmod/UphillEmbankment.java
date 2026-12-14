package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.shapes.CollisionContext;

final class UphillEmbankment {
    private static final int MAX_HEIGHT = 12;
    private static final int MIN_TUNNEL_LENGTH = 4;
    private static final int GAUGE = TrackWork.BORE_CUT_HEIGHT;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();
    private static final BlockState BRICKS = Blocks.STONE_BRICKS.defaultBlockState();
    private static final BlockState BACKING = Blocks.COBBLESTONE.defaultBlockState();

    private enum Roof { OPEN, OVERHANG, THIN, COVERED, PORTAL, KEEP }

    private UphillEmbankment() {}

    static void build(ServerLevel level, ServerPlayer operator, BlockPos track, int dx, int dz, List<SimpleContainer> cargo) {
        var along = new BridgeAlignment(dx, dz);
        var aisle = aisle(track, along);
        Roof roof = roof(level, track, aisle);
        if (roof == Roof.KEEP || roof == Roof.PORTAL) return;
        if (roof != Roof.OPEN) {
            if (!clearAisle(level, track, aisle)) return;
            boolean straight = portalTrack(level, track, along);
            if (roof == Roof.COVERED && !straight) return;
            if (straight && (roof == Roof.COVERED || roof == Roof.THIN) && longTunnel(level, track, along)) {
                if (roof == Roof.THIN) return;
                for (var towardCut : List.of(along, along.opposite())) {
                    var neighbor = towardCut.row(track, 1);
                    if (!portalTrack(level, neighbor, towardCut) || roof(level, neighbor, towardCut) != Roof.OPEN) continue;
                    var portal = new LinkedHashMap<BlockPos, BlockState>();
                    if (planPortal(level, track, along, portal)) RetainingEmbankment.finish(level, operator, track, portal, cargo);
                    break;
                }
                return;
            }
            var opening = new LinkedHashMap<BlockPos, BlockState>();
            if (!planCut(level, aisle, opening)) return;
            if (straight) {
                for (var towardTunnel : List.of(along, along.opposite())) {
                    var neighbor = towardTunnel.row(track, 1);
                    if (portalTrack(level, neighbor, towardTunnel) && roof(level, neighbor, towardTunnel) == Roof.COVERED
                        && coveredLength(level, neighbor, towardTunnel) >= MIN_TUNNEL_LENGTH
                        && !planPortal(level, neighbor, along, opening)) return;
                }
            }
            if (!RetainingEmbankment.finish(level, operator, track, opening, cargo)) return;
        }
        for (int side : new int[]{-1, 1}) buildSide(level, operator, track, -dz * side, dx * side, cargo);
    }

    private static List<BlockPos> aisle(BlockPos track, BridgeAlignment along) {
        // Assign each diagonal corner to the same row as the stepped masonry facade.
        // The bore overlaps cuts for train clearance. Roof work must leave the next row's ceiling intact.
        int edge = along.diagonal() ? 2 : 1;
        var cells = new ArrayList<BlockPos>(2 * edge + 1);
        for (int offset = -edge; offset <= edge; offset++) cells.add(across(track, along, offset));
        return cells;
    }

    private static BlockPos across(BlockPos track, BridgeAlignment along, int offset) {
        return TrackWork.slopeCell(track, -along.dz(), along.dx(), offset, along.diagonal());
    }

    private static Roof roof(ServerLevel level, BlockPos track, BridgeAlignment along) {
        return roof(level, track, aisle(track, along));
    }

    private static Roof roof(ServerLevel level, BlockPos track, List<BlockPos> aisle) {
        if (!available(level, track.above(GAUGE + 2))) return Roof.KEEP;
        if (level.getBlockState(track.above(GAUGE)).is(Blocks.STONE_BRICKS)
            && level.getBlockState(track.above(GAUGE + 1)).is(Blocks.STONE_BRICKS)) return Roof.PORTAL;
        boolean naturalCover = false;
        boolean thinCenter = false;
        boolean protectedCover = false;
        for (var floor : aisle) {
            boolean center = floor.equals(track);
            int layers = 0;
            for (int height = GAUGE; height < MAX_HEIGHT; height++) {
                var pos = floor.above(height);
                if (!available(level, pos)) return Roof.KEEP;
                var state = level.getBlockState(pos);
                if (natural(state)) {
                    naturalCover = true;
                    if (center) {
                        thinCenter = true;
                        if (++layers == 3) return Roof.COVERED;
                    }
                } else {
                    layers = 0;
                    protectedCover |= !open(state) && !separatedLog(level, pos, floor.getY() + GAUGE);
                }
            }
        }
        if (protectedCover) return Roof.KEEP;
        return thinCenter ? Roof.THIN : naturalCover ? Roof.OVERHANG : Roof.OPEN;
    }

    private static boolean longTunnel(ServerLevel level, BlockPos track, BridgeAlignment along) {
        int forward = coveredLength(level, track, along);
        if (forward == 0) return false;
        if (forward >= MIN_TUNNEL_LENGTH && roof(level, track, along) == Roof.COVERED) return true;
        int backward = coveredLength(level, track, along.opposite());
        return backward > 0 && forward + backward - 1 >= MIN_TUNNEL_LENGTH;
    }

    private static int coveredLength(ServerLevel level, BlockPos start, BridgeAlignment along) {
        int lastSupported = 0;
        // Thin rows can connect substantial roof on either side. A thin apron alone never extends a tunnel.
        for (int length = 0; length < 2 * MIN_TUNNEL_LENGTH - 1; length++) {
            var section = along.row(start, length);
            if (!portalTrack(level, section, along)) break;
            Roof roof = roof(level, section, along);
            if (roof == Roof.COVERED || roof == Roof.PORTAL) {
                lastSupported = length + 1;
                if (lastSupported >= MIN_TUNNEL_LENGTH) break;
            } else if (roof != Roof.THIN) {
                break;
            }
        }
        return lastSupported;
    }

    private static boolean planCut(ServerLevel level, List<BlockPos> aisle, Map<BlockPos, BlockState> changes) {
        for (var floor : aisle) {
            for (int height = GAUGE; height < MAX_HEIGHT; height++) {
                var pos = floor.above(height);
                if (!available(level, pos)) return false;
                var old = level.getBlockState(pos);
                if (!natural(old)) {
                    if (!open(old) && !separatedLog(level, pos, floor.getY() + GAUGE)) return false;
                    continue;
                }
                var above = pos.above();
                if (!available(level, above) || !dryNeighbors(level, pos)
                    || railCorridor(level, pos, pos.getY() - GAUGE + 1, pos.getY() + 1)) return false;
                var cap = level.getBlockState(above);
                if (!open(cap) && (height + 1 == MAX_HEIGHT || !natural(cap))) return false;
                changes.put(pos, AIR);
                TrackWork.clearVegetation(level, above, changes);
            }
        }
        return true;
    }

    private static boolean separatedLog(ServerLevel level, BlockPos pos, int low) {
        if (!level.getBlockState(pos).is(BlockTags.LOGS)) return false;
        var base = pos.below();
        while (base.getY() >= low && level.getBlockState(base).is(BlockTags.LOGS)) base = base.below();
        return base.getY() >= low && open(level.getBlockState(base));
    }

    private static boolean clearAisle(ServerLevel level, BlockPos track, List<BlockPos> aisle) {
        for (var floor : aisle) {
            for (int height = 0; height < GAUGE; height++) {
                var pos = floor.above(height);
                if (!available(level, pos) || !pos.equals(track) && !open(level.getBlockState(pos))) return false;
            }
        }
        return true;
    }

    private static boolean portalTrack(ServerLevel level, BlockPos track, BridgeAlignment along) {
        if (!available(level, track) || !(level.getBlockState(track).getBlock() instanceof TrackBlock block)
            || block.kind == TrackGeometry.Kind.BRIDGE_STRAIGHT) return false;
        var state = level.getBlockState(track);
        if (TrackBlock.broken(state) || !block.kind.flexibleStraight() && block.kind != TrackGeometry.Kind.DIAGONAL) return false;
        return along.matches(block.shape(state).routes().getFirst().tangent(0));
    }

    private static boolean planPortal(ServerLevel level, BlockPos track, BridgeAlignment along, Map<BlockPos, BlockState> changes) {
        if (!clearAisle(level, track, aisle(track, along))) return false;
        int steps = along.diagonal() ? 2 : 1;
        int dx = -along.dz(), dz = along.dx();
        for (int side : new int[]{-1, 1}) {
            var jamb = TrackWork.slopeCell(track, dx, dz, 2 * steps * side, along.diagonal());
            if (railCorridor(level, jamb, track.getY() - 1, track.getY() + GAUGE + 2)
                || !planShoulder(level, track, dx * side, dz * side, 2, changes)) return false;
        }
        // Profile of the reference portal: squared legs, wider shoulders and a two-course stone crown.
        for (int height = 0; height <= GAUGE + 1; height++) {
            int outer = (height == GAUGE - 1 || height == GAUGE ? 3 : 2) * steps;
            int inner = height >= GAUGE ? 0 : steps + 1;
            for (int offset = -outer; offset <= outer; offset++) {
                if (Math.abs(offset) < inner) continue;
                var cell = across(track.above(height), along, offset);
                int bottomRail = height >= GAUGE ? cell.getY() - GAUGE + 1 : track.getY() - 1;
                if (railCorridor(level, cell, bottomRail, cell.getY() + 1) || !planMasonry(level, cell, BRICKS, changes)) return false;
            }
        }
        return true;
    }

    private static void buildSide(ServerLevel level, ServerPlayer operator, BlockPos track, int dx, int dz,
                                  List<SimpleContainer> cargo) {
        boolean diagonal = dx != 0 && dz != 0;
        int steps = diagonal ? 2 : 1;
        int inner = steps + 1;
        boolean buttress = RetainingEmbankment.buttressAt(track, dx);
        var cap = stair(Direction.getApproximateNearest(dx, 0, dz));
        var wall = new LinkedHashMap<BlockPos, BlockState>();
        int top = -1;
        for (int height = 0; height < MAX_HEIGHT; height++) {
            int face = (3 + height / RetainingEmbankment.STEP_HEIGHT) * steps;
            var backing = TrackWork.slopeCell(track.above(height), dx, dz, face, diagonal);
            if (!available(level, backing)) return;
            if (level.getBlockState(backing).is(Blocks.COBBLESTONE)) top = height;
            for (int offset = 2 * steps; offset <= face + steps; offset++) {
                var cell = TrackWork.slopeCell(track.above(height), dx, dz, offset, diagonal);
                if (!available(level, cell)) return;
                if (natural(level.getBlockState(cell))) top = height;
            }
        }
        if (top + 1 < RetainingEmbankment.STEP_HEIGHT) return;
        for (int height = 0; height <= top; height++) {
            var row = track.above(height);
            // Keep the buttress outside the three-wide aisle. The backing moves uphill every three courses.
            int front = (2 + height / RetainingEmbankment.STEP_HEIGHT) * steps;
            int face = front + steps;
            for (int offset = inner; offset <= face; offset++) {
                var pos = TrackWork.slopeCell(row, dx, dz, offset, diagonal);
                if (offset > front) {
                    if (!planMasonry(level, pos, BACKING, wall)) return;
                } else if (offset == front && buttress) {
                    boolean topOfStep = height == top || (height + 1) % RetainingEmbankment.STEP_HEIGHT == 0;
                    if (!planMasonry(level, pos, topOfStep ? cap : BRICKS, wall)) return;
                } else {
                    if (!available(level, pos)) return;
                    var old = level.getBlockState(pos);
                    if ((!open(old) && !natural(old)) || (!old.isAir() && !dryNeighbors(level, pos))) return;
                    if (!old.isAir()) wall.put(pos, AIR);
                }
            }
        }
        if (!planShoulder(level, track, dx, dz, 3, wall)) return;
        for (var pos : wall.keySet()) {
            if (pos.getY() >= track.getY() && railCorridor(level, pos, track.getY() - 1, pos.getY() + 1)) return;
        }
        RetainingEmbankment.finish(level, operator, track, wall, cargo);
    }

    private static boolean planShoulder(ServerLevel level, BlockPos track, int dx, int dz, int width,
                                        Map<BlockPos, BlockState> changes) {
        boolean diagonal = dx != 0 && dz != 0;
        // Cap cave openings beneath the shoulder between the ballast and the wall's foot.
        for (int offset = 1; offset <= width * (diagonal ? 2 : 1); offset++) {
            var floor = TrackWork.slopeCell(track.below(), dx, dz, offset, diagonal);
            if (!available(level, floor)) return false;
            var old = level.getBlockState(floor);
            if (open(old) && (railCorridor(level, floor, floor.getY() - GAUGE + 1, floor.getY())
                || !planMasonry(level, floor, BACKING, changes))) return false;
        }
        return true;
    }

    private static boolean planMasonry(ServerLevel level, BlockPos pos, BlockState material, Map<BlockPos, BlockState> changes) {
        if (!available(level, pos)) return false;
        var old = level.getBlockState(pos);
        if (old == material) return true;
        if ((!open(old) && !natural(old)) || !level.isUnobstructed(material, pos, CollisionContext.empty())) return false;
        changes.put(pos, material);
        return true;
    }

    private static boolean railCorridor(ServerLevel level, BlockPos pos, int lowestRail, int highestRail) {
        for (int y = lowestRail; y <= highestRail; y++) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    var cell = new BlockPos(pos.getX() + x, y, pos.getZ() + z);
                    if (!available(level, cell) || RailNetwork.isRail(level.getBlockState(cell))) return true;
                }
            }
        }
        return false;
    }

    private static boolean dryNeighbors(ServerLevel level, BlockPos pos) {
        for (Direction direction : Direction.values()) {
            var neighbor = pos.relative(direction);
            if (!available(level, neighbor) || !level.getBlockState(neighbor).getFluidState().isEmpty()) return false;
        }
        return true;
    }

    private static boolean available(ServerLevel level, BlockPos pos) {
        return level.isInsideBuildHeight(pos) && level.isLoaded(pos);
    }

    private static boolean open(BlockState state) {
        return state.getFluidState().isEmpty() && (state.isAir() || TrackWork.clearableVegetation(state));
    }

    private static boolean natural(BlockState state) {
        return state.getFluidState().isEmpty() && TrackWork.ballastFloor(state)
            && !state.is(Blocks.COBBLESTONE) && !state.is(Blocks.COBBLED_DEEPSLATE);
    }

    private static BlockState stair(Direction direction) {
        return Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, direction);
    }
}
