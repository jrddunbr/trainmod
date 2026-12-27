package org.ja4.trainmod;

import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.ResolvableModel;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.model.DynamicBlockStateModel;
import net.neoforged.neoforge.client.model.block.CustomUnbakedBlockStateModel;
import net.neoforged.neoforge.client.registries.NeoForgeClientRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.jspecify.annotations.Nullable;

final class TrackRenderModel implements DynamicBlockStateModel {
    private static final ModelBaker.SharedOperationKey<TrackRenderModel> MODEL = TrackRenderModel::new;
    private static final int MAX_CACHED_QUADS = 180_000;
    private final Map<RailMesh.Surface, BakedQuad.MaterialInfo> materials = new EnumMap<>(RailMesh.Surface.class);
    private final Map<Layout, TiePositions> tiePositions = new ConcurrentHashMap<>();
    // Keep quads for used shapes across chunk builds. The model baker supplies a new cache on every resource reload.
    private final LoadingCache<GeometryKey, Geometry> geometry = CacheBuilder.newBuilder()
        .maximumWeight(MAX_CACHED_QUADS)
        .weigher((GeometryKey key, Geometry value) -> Math.max(1, value.quads()))
        .build(CacheLoader.from(this::generate));
    private final Material.Baked gravel;
    private final Material.Baked netherBallast;
    private final BakedQuad.MaterialInfo netherBallastMaterial;
    private final Material.Baked wood;
    private final Material.Baked steel;
    private final Map<CrossingHeading, MeshPart> crossingDeck = new EnumMap<>(CrossingHeading.class);
    private final int flags;

    private enum Part { RAILS, BRIDGE_GUARDS, TIES, BALLAST, JOINED_BALLAST, NETHER_BALLAST }

    private record Layout(TrackGeometry.Kind kind, TrackGeometry.Shape shape) {
        // TrackGeometry supplies interned shapes. Cache lookups can skip hashing their routes and cells.
        @Override
        public int hashCode() { return 31 * kind.ordinal() + System.identityHashCode(shape); }

        @Override
        public boolean equals(Object other) {
            return other instanceof Layout layout && kind == layout.kind && shape == layout.shape;
        }
    }
    private record TiePositions(List<RailMesh.Tie> all, Map<BlockPos, List<RailMesh.Tie>> cells) {}
    private record GeometryKey(Layout layout, int bank, Part part, BlockPos cell, int pattern) {}
    private record Geometry(Map<BlockPos, MeshPart> cells, int quads) {}

    static void register(RegisterEvent event) {
        event.register(NeoForgeClientRegistries.Keys.BLOCK_STATE_MODEL_TYPE,
            Identifier.fromNamespaceAndPath(Trainmod.ID, "procedural_track"), () -> Unbaked.CODEC);
    }

    private TrackRenderModel(ModelBaker baker) {
        gravel = material(baker, Identifier.withDefaultNamespace("block/gravel"));
        netherBallast = material(baker, Identifier.fromNamespaceAndPath(Trainmod.ID, "block/nether_ballast"));
        netherBallastMaterial = quadMaterial(netherBallast, Direction.UP);
        wood = material(baker, Identifier.fromNamespaceAndPath(Trainmod.ID, "block/creosote"));
        steel = material(baker, Identifier.fromNamespaceAndPath(Trainmod.ID, "block/steel_head"));
        var web = material(baker, Identifier.fromNamespaceAndPath(Trainmod.ID, "block/steel_web"));
        materials.put(RailMesh.Surface.STEEL, quadMaterial(steel, null));
        materials.put(RailMesh.Surface.WEB, quadMaterial(web, null));
        materials.put(RailMesh.Surface.TIE, quadMaterial(wood, null));
        materials.put(RailMesh.Surface.BALLAST, quadMaterial(gravel, Direction.UP));
        var concrete = material(baker, Identifier.fromNamespaceAndPath(Trainmod.ID, StationGeometry.CONCRETE_TEXTURE));
        var concreteMaterial = quadMaterial(concrete, null);
        for (var axis : CrossingHeading.AXES) {
            List<BakedQuad> panels = new ArrayList<>();
            CrossingDeck.panelFaces(axis, (a, b, c, d) -> SurfaceUv.face(a, b, c, d, 0, 0,
                (p, q, r, s) -> panels.add(BakedSurface.quad(p, q, r, s, new Vec3(-0.5, 0, -0.5), concreteMaterial, null))));
            crossingDeck.put(axis, new MeshPart(List.copyOf(panels), concrete, concreteMaterial.flags()));
        }
        flags = materials.values().stream().mapToInt(BakedQuad.MaterialInfo::flags)
            .reduce(netherBallastMaterial.flags() | concreteMaterial.flags(), (a, b) -> a | b);
    }

    private static Material.Baked material(ModelBaker baker, Identifier sprite) {
        return baker.materials().get(new Material(sprite), () -> "trainmod:procedural_track");
    }

    private static BakedQuad.MaterialInfo quadMaterial(Material.Baked material, @Nullable Direction shade) {
        return BakedQuad.MaterialInfo.of(material, material.sprite().transparency(), -1, shade, 0, false);
    }

    @Override
    public void collectParts(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                             List<BlockStateModelPart> parts) {
        // The dumper's rails are part of its moving steel cradle.
        if (!(state.getBlock() instanceof TrackBlock track) || CargoStation.Track.rotating(state)) return;
        var shape = track.shape(state);
        int index = track.index(state);
        if (index >= shape.cells().size()) return;
        BlockPos cell = shape.cells().get(index);
        BlockPos root = pos.subtract(cell);
        var kind = track.kind;
        var layout = new Layout(kind, shape);
        var route = shape.routes().getFirst();
        int bank = kind.bankedCurve() ? CurveBanking.connections(level, root, kind, route, CurveBanking.START | CurveBanking.END) : -1;
        int pattern = ClientConfig.variedRailTies() ? TieVariation.patternAt(pos) : 0;
        int first = parts.size();
        add(parts, new GeometryKey(layout, bank, Part.TIES, cell, pattern), cell);
        BentTrackModel.deformParts(state, parts, first, false);
        first = parts.size();
        add(parts, new GeometryKey(layout, bank, Part.RAILS, BlockPos.ZERO, 0), cell);
        if (kind == TrackGeometry.Kind.BRIDGE_STRAIGHT) {
            int connections = TrackEnds.bridgeConnections(level, root, route);
            add(parts, new GeometryKey(layout, bank, Part.BRIDGE_GUARDS, BlockPos.ZERO, connections), cell);
        }
        BentTrackModel.deformParts(state, parts, first, true);
        if (TrackBlock.ballasted(state)) {
            first = parts.size();
            boolean nether = TrackBlock.netherBallasted(state);
            boolean raised = !nether && level.getBlockState(pos.below()).is(Trainmod.BALLAST.get());
            Part ballast = nether ? Part.NETHER_BALLAST : raised ? Part.JOINED_BALLAST : Part.BALLAST;
            add(parts, new GeometryKey(layout, bank, ballast, BlockPos.ZERO, 0), cell);
            BallastSurface.addRailEnds(level, pos, state, nether ? netherBallast : gravel, parts);
            if (first < parts.size()) {
                var footing = new BallastGround(level, pos, cell, kind, shape, bank, raised);
                if (footing.needed()) {
                    for (int i = first; i < parts.size(); i++) parts.set(i, footing.conform(parts.get(i)));
                }
                var pit = new TurntableBallast(level, pos);
                for (int i = first; i < parts.size(); i++) parts.set(i, pit.trim(parts.get(i)));
            }
        }
        RailEndModel.addEnds(level, pos, state, steel, parts);
        var axis = CrossingDeck.coveredAxis(level, pos, state);
        if (axis != null) {
            var deck = crossingDeck.get(axis);
            parts.add(deck);
            CrossingDeckModel.addInfill(level, pos, deck.particleMaterial(), parts);
        }
    }

    private void add(List<BlockStateModelPart> parts, GeometryKey key, BlockPos cell) {
        var part = geometry.getUnchecked(key).cells().get(cell);
        if (part != null) parts.add(part);
    }

    private Geometry generate(GeometryKey key) {
        var layout = key.layout();
        var kind = layout.kind();
        var shape = layout.shape();
        var quadsByCell = new HashMap<BlockPos, List<BakedQuad>>();
        boolean nether = key.part() == Part.NETHER_BALLAST;
        var target = new MeshOutput(quadsByCell, nether);
        switch (key.part()) {
            case RAILS -> RailMesh.fixed(kind, shape, key.bank(), ties(layout).all(), target);
            case BRIDGE_GUARDS -> RailMesh.bridgeGuardRails(shape, key.pattern(), target);
            case TIES -> RailMesh.woodTies(kind, shape, ties(layout).cells().getOrDefault(key.cell(), List.of()),
                key.bank(), key.pattern(), target);
            case BALLAST, JOINED_BALLAST, NETHER_BALLAST -> RailMesh.roadbed(kind, shape, key.part() == Part.JOINED_BALLAST, key.bank(), target);
        }
        var particle = nether ? netherBallast : kind.hasBallast() ? gravel : wood;
        var result = new HashMap<BlockPos, MeshPart>();
        int count = 0;
        for (var entry : quadsByCell.entrySet()) {
            var quads = entry.getValue();
            result.put(entry.getKey(), new MeshPart(List.copyOf(quads), particle, flags));
            count += quads.size();
        }
        return new Geometry(Map.copyOf(result), count);
    }

    private TiePositions ties(Layout layout) {
        return tiePositions.computeIfAbsent(layout, key -> {
            var all = RailMesh.ties(key.kind(), key.shape());
            var byCell = new HashMap<BlockPos, List<RailMesh.Tie>>();
            for (var tie : all) byCell.computeIfAbsent(tie.owner(), ignored -> new ArrayList<>()).add(tie);
            return new TiePositions(all, byCell);
        });
    }

    private final class MeshOutput implements RailMesh.QuadSink {
        private final Map<BlockPos, List<BakedQuad>> quads;
        private final boolean nether;
        private BlockPos cell;
        private Vec3 origin;
        private List<BakedQuad> current;

        MeshOutput(Map<BlockPos, List<BakedQuad>> quads, boolean nether) {
            this.quads = quads;
            this.nether = nether;
        }

        @Override
        public void add(BlockPos cell, RailMesh.Surface surface, SurfaceUv.Vertex a, SurfaceUv.Vertex b, SurfaceUv.Vertex c,
                        SurfaceUv.Vertex d) {
            if (!cell.equals(this.cell)) {
                this.cell = cell;
                origin = Vec3.atLowerCornerOf(cell).add(-0.5, 0, -0.5);
                current = quads.computeIfAbsent(cell, ignored -> new ArrayList<>());
            }
            var material = nether && surface == RailMesh.Surface.BALLAST ? netherBallastMaterial : materials.get(surface);
            current.add(BakedSurface.quad(a, b, c, d, origin, material, null));
        }
    }

    @Override
    public Material.Baked particleMaterial() { return gravel; }

    @Override
    public Material.Baked particleMaterial(BlockAndTintGetter level, BlockPos pos, BlockState state) {
        if (CargoStation.Track.rotating(state)) return steel;
        if (TrackBlock.netherBallasted(state)) return netherBallast;
        return state.getBlock() instanceof TrackBlock track && !track.kind.hasBallast() ? wood : gravel;
    }

    @Override
    public int materialFlags() { return flags; }

    private record MeshPart(List<BakedQuad> quads, Material.Baked particleMaterial, int materialFlags) implements BlockStateModelPart {
        @Override
        public List<BakedQuad> getQuads(@Nullable Direction side) { return side == null ? quads : List.of(); }

        @Override
        public boolean useAmbientOcclusion() { return false; }
    }

    private record Unbaked() implements CustomUnbakedBlockStateModel, BlockStateModel.UnbakedRoot {
        private static final MapCodec<Unbaked> CODEC = MapCodec.unit(new Unbaked());

        @Override
        public MapCodec<Unbaked> codec() { return CODEC; }

        @Override
        public void resolveDependencies(ResolvableModel.Resolver resolver) {}

        @Override
        public BlockStateModel.UnbakedRoot asRoot() { return this; }

        @Override
        public BlockStateModel bake(ModelBaker baker) { return baker.compute(MODEL); }

        @Override
        public BlockStateModel bake(BlockState state, ModelBaker baker) { return bake(baker); }

        @Override
        public Object visualEqualityGroup(BlockState state) { return state; }
    }
}
