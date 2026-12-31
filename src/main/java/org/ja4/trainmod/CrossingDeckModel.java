package org.ja4.trainmod;

import com.mojang.serialization.MapCodec;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.block.dispatch.SingleVariant;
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
import net.neoforged.neoforge.client.model.DelegateBlockStateModel;
import net.neoforged.neoforge.client.model.block.CustomUnbakedBlockStateModel;
import net.neoforged.neoforge.client.registries.NeoForgeClientRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.jspecify.annotations.Nullable;

final class CrossingDeckModel extends DelegateBlockStateModel {
    private CrossingDeckModel(BlockStateModel base) { super(base); }

    static void register(RegisterEvent event) {
        event.register(NeoForgeClientRegistries.Keys.BLOCK_STATE_MODEL_TYPE,
            Identifier.fromNamespaceAndPath(Trainmod.ID, "crossing_deck"), () -> Unbaked.CODEC);
    }

    @Override
    public void collectParts(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random,
                             List<BlockStateModelPart> parts) {
        var surface = delegate.particleMaterial(level, pos, state);
        var cuts = CrossingDeck.clearancePanels(level, pos);
        if (cuts.isEmpty()) delegate.collectParts(level, pos, state, random, parts);
        else addSurface(surface, parts, face -> CrossingDeck.approachFaces(state, cuts, face));
        addInfill(level, pos, surface, parts);
    }

    @Override
    public Object createGeometryKey(BlockAndTintGetter level, BlockPos pos, BlockState state, RandomSource random) {
        return null;
    }

    static void addInfill(BlockAndTintGetter level, BlockPos pos, Material.Baked surface, List<BlockStateModelPart> parts) {
        addSurface(surface, parts, face -> CrossingInfill.patches(level, pos, patch -> patch.faces(face)));
    }

    private static void addSurface(Material.Baked surface, List<BlockStateModelPart> parts, Consumer<CrossingDeck.Face> faces) {
        var material = BakedQuad.MaterialInfo.of(surface, surface.sprite().transparency(), -1, null, 0, false);
        List<BakedQuad> quads = new ArrayList<>();
        faces.accept((a, b, c, d) ->
            SurfaceUv.face(a, b, c, d, 0, 0,
                (p, q, r, s) -> quads.add(BakedSurface.quad(p, q, r, s, new Vec3(-0.5, 0, -0.5), material, null))));
        if (!quads.isEmpty()) parts.add(new DeckPart(List.copyOf(quads), surface, material.flags()));
    }

    private record DeckPart(List<BakedQuad> quads, Material.Baked particleMaterial, int materialFlags) implements BlockStateModelPart {
        @Override
        public List<BakedQuad> getQuads(@Nullable Direction side) { return side == null ? quads : List.of(); }

        @Override
        public boolean useAmbientOcclusion() { return false; }
    }

    private record Unbaked(SingleVariant.Unbaked base) implements CustomUnbakedBlockStateModel {
        static final MapCodec<Unbaked> CODEC = SingleVariant.Unbaked.CODEC.fieldOf("base").xmap(Unbaked::new, Unbaked::base);

        @Override
        public MapCodec<Unbaked> codec() { return CODEC; }

        @Override
        public void resolveDependencies(ResolvableModel.Resolver resolver) { base.resolveDependencies(resolver); }

        @Override
        public BlockStateModel bake(ModelBaker baker) { return new CrossingDeckModel(base.bake(baker)); }
    }
}
