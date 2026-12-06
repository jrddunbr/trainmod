package org.ja4.trainmod;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

final class TurntableBallast {
    private static final double EPSILON = 1e-6;
    private final BlockAndTintGetter level;
    private final BlockPos origin;
    private final Map<Long, Boolean> pit = new HashMap<>();

    TurntableBallast(BlockAndTintGetter level, BlockPos origin) {
        this.level = level;
        this.origin = origin;
    }

    BlockStateModelPart trim(BlockStateModelPart source) {
        var main = trim(source.getQuads(null));
        var top = trim(source.getQuads(Direction.UP));
        if (main == source.getQuads(null) && top == source.getQuads(Direction.UP)) return source;
        return new BlockStateModelPart() {
            @Override
            public List<BakedQuad> getQuads(@Nullable Direction side) {
                if (side == null) return main;
                return side == Direction.UP ? top : source.getQuads(side);
            }
            @Override
            public boolean useAmbientOcclusion() { return source.useAmbientOcclusion(); }
            @Override
            public Material.Baked particleMaterial() { return source.particleMaterial(); }
            @Override
            public int materialFlags() { return source.materialFlags(); }
        };
    }

    private List<BakedQuad> trim(List<BakedQuad> quads) {
        List<BakedQuad> result = null;
        for (int index = 0; index < quads.size(); index++) {
            var quad = quads.get(index);
            double minX = quad.position0().x(), maxX = minX;
            double minZ = quad.position0().z(), maxZ = minZ;
            for (int i = 1; i < 4; i++) {
                var vertex = quad.position(i);
                minX = Math.min(minX, vertex.x());
                maxX = Math.max(maxX, vertex.x());
                minZ = Math.min(minZ, vertex.z());
                maxZ = Math.max(maxZ, vertex.z());
            }
            int x0 = Mth.floor(minX + EPSILON), x1 = Math.max(x0, Mth.floor(maxX - EPSILON));
            int z0 = Mth.floor(minZ + EPSILON), z1 = Math.max(z0, Mth.floor(maxZ - EPSILON));
            boolean edgeX = maxX - minX < EPSILON && Math.abs(minX - x0) < EPSILON;
            boolean edgeZ = maxZ - minZ < EPSILON && Math.abs(minZ - z0) < EPSILON;
            if (!intersectsPit(x0, x1, z0, z1, edgeX, edgeZ)) {
                if (result != null) result.add(quad);
                continue;
            }
            if (result == null) result = new ArrayList<>(quads.subList(0, index));
            if (x0 == x1 && z0 == z1) continue;
            var vertices = vertices(quad);
            for (int x = x0; x <= x1; x++) {
                var strip = SurfaceUv.clipPosition(SurfaceUv.clipPosition(vertices, true, x, true), true, x + 1, false);
                for (int z = z0; z <= z1; z++) {
                    if (inside(x, z, edgeX, edgeZ)) continue;
                    var piece = SurfaceUv.clipPosition(SurfaceUv.clipPosition(strip, false, z, true), false, z + 1, false);
                    for (int i = 1; i + 1 < piece.size(); i += 2) {
                        result.add(BakedSurface.quad(piece.getFirst(), piece.get(i), piece.get(i + 1),
                            piece.get(Math.min(i + 2, piece.size() - 1)), Vec3.ZERO, quad.materialInfo(), quad.direction()));
                    }
                }
            }
        }
        return result == null ? quads : List.copyOf(result);
    }

    private boolean intersectsPit(int x0, int x1, int z0, int z1, boolean edgeX, boolean edgeZ) {
        for (int z = z0; z <= z1; z++) {
            for (int x = x0; x <= x1; x++) if (inside(x, z, edgeX, edgeZ)) return true;
        }
        return false;
    }

    private boolean inside(int x, int z, boolean edgeX, boolean edgeZ) {
        return pit(x, z) && (!edgeX || pit(x - 1, z)) && (!edgeZ || pit(x, z - 1));
    }

    private boolean pit(int x, int z) {
        return pit.computeIfAbsent(BlockPos.asLong(x, 0, z), ignored ->
            Turntable.insidePit(level.getBlockState(origin.offset(x, -1, z)))
                || Turntable.insidePit(level.getBlockState(origin.offset(x, -2, z))));
    }

    private static List<SurfaceUv.Vertex> vertices(BakedQuad quad) {
        var sprite = quad.materialInfo().sprite();
        var result = new ArrayList<SurfaceUv.Vertex>(4);
        for (int i = 0; i < 4; i++) {
            var position = quad.position(i);
            long uv = switch (i) {
                case 0 -> quad.packedUV0();
                case 1 -> quad.packedUV1();
                case 2 -> quad.packedUV2();
                default -> quad.packedUV3();
            };
            result.add(new SurfaceUv.Vertex(new Vec3(position.x(), position.y(), position.z()),
                (UVPair.unpackU(uv) - sprite.getU0()) / (sprite.getU1() - sprite.getU0()),
                1 - (UVPair.unpackV(uv) - sprite.getV0()) / (sprite.getV1() - sprite.getV0())));
        }
        return result;
    }
}
