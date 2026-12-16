package org.ja4.trainmod;

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.jspecify.annotations.Nullable;

final class BallastGround {
    private static final double BLEND_LENGTH = 1;
    private final BlockAndTintGetter level;
    private final BlockPos position;
    private final BlockPos segment;
    private final TrackGeometry.Path path;
    private final boolean curve;
    private final int sampleY;
    private final int nominalGround;
    private final List<Seam> seams;
    private final Map<Long, Integer> heights = new HashMap<>();

    BallastGround(BlockAndTintGetter level, BlockPos position, BlockPos segment, TrackGeometry.Kind kind,
                  TrackGeometry.Shape shape, int banking, boolean raised) {
        this.level = level;
        this.position = position;
        this.segment = segment;
        path = shape.routes().getFirst();
        curve = kind.bankedCurve();
        BlockPos root = position.subtract(segment);
        sampleY = root.getY() + (kind.grade() ? 1 : 0);
        nominalGround = raised ? -1 : kind.grade() ? -segment.getY() : 0;
        var joints = new LinkedHashSet<Seam>();
        for (var section : TrackEnds.sections(shape, segment)) {
            var route = shape.routes().get(section.route());
            if (section.start() < BLEND_LENGTH + 0.5) {
                var seam = seam(level, root, kind, shape, route, banking, false);
                if (seam != null) joints.add(seam);
            }
            if (route.length - section.end() < BLEND_LENGTH + 0.5) {
                var seam = seam(level, root, kind, shape, route, banking, true);
                if (seam != null) joints.add(seam);
            }
        }
        seams = List.copyOf(joints);
    }

    boolean needed() { return curve || !seams.isEmpty(); }

    BlockStateModelPart conform(BlockStateModelPart source) {
        List<BakedQuad> quads = source.getQuads(null).stream().map(this::conform).toList();
        return new BlockStateModelPart() {
            @Override
            public List<BakedQuad> getQuads(@Nullable Direction side) {
                return side == null ? quads : source.getQuads(side).stream().map(BallastGround.this::conform).toList();
            }

            @Override
            public boolean useAmbientOcclusion() { return source.useAmbientOcclusion(); }

            @Override
            public Material.Baked particleMaterial() { return source.particleMaterial(); }

            @Override
            public int materialFlags() { return source.materialFlags(); }
        };
    }

    private BakedQuad conform(BakedQuad quad) {
        Vector3fc a = conform(quad.position0()), b = conform(quad.position1());
        Vector3fc c = conform(quad.position2()), d = conform(quad.position3());
        if (a == quad.position0() && b == quad.position1() && c == quad.position2() && d == quad.position3()) return quad;
        return new BakedQuad(a, b, c, d, quad.packedUV0(), quad.packedUV1(), quad.packedUV2(), quad.packedUV3(),
            quad.direction(), quad.materialInfo(), quad.bakedNormals(), quad.bakedColors());
    }

    private Vector3fc conform(Vector3fc vertex) {
        double x = position.getX() + (double) vertex.x(), z = position.getZ() + (double) vertex.z();
        double height = vertex.y();
        if (curve) {
            double ground = ground(x, z);
            if (ground != nominalGround) {
                Vec3 point = new Vec3(segment.getX() + vertex.x() - 0.5, 0, segment.getZ() + vertex.z() - 0.5);
                double across = point.subtract(path.point(path.projectHorizontally(point))).horizontalDistance();
                double weight = Math.clamp((across - 0.48) / (1.29 - 0.48), 0, 1);
                if (height <= nominalGround + BallastProfile.FOOT + 1e-4) weight = 1;
                height += (ground - nominalGround) * smooth(weight);
            }
        }
        for (var seam : seams) height = seam.conform(x, z, height + position.getY()) - position.getY();
        return Math.abs(height - vertex.y()) < 1e-7 ? vertex : new Vector3f(vertex.x(), (float) height, vertex.z());
    }

    private static @Nullable Seam seam(BlockAndTintGetter level, BlockPos root, TrackGeometry.Kind kind, TrackGeometry.Shape shape,
                                       TrackGeometry.Path path, int banking, boolean end) {
        double at = end ? path.length : 0;
        Vec3 inward = path.tangent(at).scale(end ? -1 : 1);
        Vec3 heading = horizontal(inward);
        Vec3 center = Vec3.atBottomCenterOf(root).add(path.endpoint(end));
        var joint = TrackEnds.joint(level, root, new TrackEnds.Port(center, heading.scale(-1)));
        if (joint == null || joint.connection() != TrackEnds.Connection.RAIL || joint.kind() == null) return null;
        var other = joint.path();
        double otherAt = joint.end() ? other.length : 0;
        Vec3 otherInward = other.tangent(otherAt).scale(joint.end() ? -1 : 1);
        if (heading.dot(horizontal(otherInward)) > -0.999) return null;
        BlockPos terminal = root.offset(shape.owner(path.point(end ? at - 1e-5 : 1e-5)));
        boolean raised = level.getBlockState(terminal.below()).is(Trainmod.BALLAST.get());
        boolean otherRaised = level.getBlockState(joint.cell().below()).is(Trainmod.BALLAST.get());
        if (!kind.grade() && !joint.kind().grade() && !kind.bankedCurve() && !joint.kind().bankedCurve() && raised == otherRaised) return null;

        double slope = 0;
        if (kind.bankedCurve() && joint.kind().bankedCurve()) {
            double ownBank = CurveBanking.slope(kind, path, at, banking) * (end ? -1 : 1);
            int otherBanking = CurveBanking.connections(level, joint.root(), joint.kind(), other, CurveBanking.START | CurveBanking.END);
            double otherBank = CurveBanking.slope(joint.kind(), other, otherAt, otherBanking) * (joint.end() ? 1 : -1);
            if (ownBank * otherBank > 0) slope = Math.copySign(Math.min(Math.abs(ownBank), Math.abs(otherBank)), ownBank);
        }
        return new Seam(center, heading, inward.y / inward.horizontalDistance(), raised && otherRaised, slope);
    }

    private record Seam(Vec3 center, Vec3 inward, double pitch, boolean raised, double bank) {
        double conform(double x, double z, double height) {
            double dx = x - center.x, dz = z - center.z;
            double along = dx * inward.x + dz * inward.z;
            double across = dx * inward.z - dz * inward.x;
            if (along < -1e-4 || along >= BLEND_LENGTH || Math.abs(across) > BallastProfile.WIDTH + 1e-4) return height;
            double profile = BallastProfile.height(raised, across);
            double weight = (profile - BallastProfile.FOOT) / (BallastProfile.CREST - BallastProfile.FOOT);
            double ground = center.y + along * pitch + BallastProfile.FOOT - (raised ? 1 : 0);
            double tip = Math.abs(bank) * CurveBanking.GAUGE / 2
                + bank * Math.clamp(across, -BallastProfile.CORE_HALF_WIDTH, BallastProfile.CORE_HALF_WIDTH);
            double crest = center.y + along * pitch + BallastProfile.CREST + tip;
            double seam = Mth.lerp(Math.clamp(weight, 0, 1), ground, crest);
            return Mth.lerp(smooth(Math.max(0, along) / BLEND_LENGTH), seam, height);
        }
    }

    private static Vec3 horizontal(Vec3 vector) { return vector.multiply(1, 0, 1).normalize(); }

    private static double smooth(double weight) { return weight * weight * (3 - 2 * weight); }

    private double ground(double x, double z) {
        int baseX = Mth.floor(x - 0.5);
        int baseZ = Mth.floor(z - 0.5);
        double u = x - baseX - 0.5, v = z - baseZ - 0.5;
        return Mth.lerp(v, Mth.lerp(u, top(baseX, baseZ), top(baseX + 1, baseZ)),
            Mth.lerp(u, top(baseX, baseZ + 1), top(baseX + 1, baseZ + 1)));
    }

    private int top(int x, int z) {
        long key = BlockPos.asLong(x, 0, z);
        return heights.computeIfAbsent(key, ignored -> {
            for (int y = -1; y >= -4; y--) {
                BlockPos ground = new BlockPos(x, sampleY + y, z);
                var state = level.getBlockState(ground);
                if (!state.is(Trainmod.BALLAST.get()) && state.isFaceSturdy(level, ground, Direction.UP)) {
                    return ground.getY() + 1 - position.getY();
                }
            }
            return nominalGround;
        });
    }
}
