package org.ja4.trainmod;

import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.oit.OitStage;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.context.ContextKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ExtractLevelRenderStateEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterRenderPipelinesEvent;
import net.neoforged.neoforge.client.event.SubmitCustomGeometryEvent;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jspecify.annotations.Nullable;

@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
final class PlacementGhosts {
    private static final ContextKey<Preview> PREVIEW =
        new ContextKey<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "placement_preview"));
    private static final ContextKey<Preview> PLANS =
        new ContextKey<>(Identifier.fromNamespaceAndPath(Trainmod.ID, "saved_track_ghosts"));
    private static final int RAIL = 0x84cbdceb;
    private static final int TIE = 0x758a94a5;
    private static final int STAND = 0x8ed2dfea;
    private static final int STAND_CONNECTED = 0x8e9fdfad;
    private static final int MISSING = 0x6cef454d;
    private static final int PLAN_RAIL = 0xb067ccff;
    private static final int PLAN_TIE = 0x707cafc7;
    private static final int PLAN_EXCAVATION = 0x30ff5146;
    private static final int PLAN_FOOTING = 0x86ffb33e;
    private static final int MAX_VISIBLE_PLANS = 12;
    static final int TRANSFORMER = 0xbf96f2a3;
    private static Preview pending;
    private static Preview planned;

    private static final class GhostRender {
        private static final RenderPipeline PIPELINE = pipeline(null);
        private static final EnumMap<OitStage, RenderPipeline> OIT_PIPELINES = new EnumMap<>(OitStage.class);
        static {
            for (OitStage stage : OitStage.values()) OIT_PIPELINES.put(stage, pipeline(stage));
        }
        private static final RenderType MATERIAL = RenderType.create("trainmod_track_ghosts",
            RenderSetup.builder(GhostRender::forStage).sortOnUpload().createRenderSetup());

        private static RenderPipeline forStage(@Nullable OitStage stage) {
            return stage == null ? PIPELINE : OIT_PIPELINES.get(stage);
        }

        private static RenderPipeline pipeline(@Nullable OitStage stage) {
            var builder = RenderPipeline.builder(RenderPipelines.GLOBALS_SNIPPET)
                .withBindGroupLayout(BindGroupLayouts.PROJECTION)
                .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
                .withVertexShader("core/position_color")
                .withFragmentShader("core/position_color")
                .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR)
                .withPrimitiveTopology(PrimitiveTopology.QUADS)
                .withCull(false);
            // Saved plans remain visible through terrain in either transparency mode.
            return RenderPipelines.finishDynamicPipeline(builder, Identifier.fromNamespaceAndPath(Trainmod.ID, "track_ghosts"),
                true, stage, standard -> standard.withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT)))
                .toBuilder().withDepthStencilState(Optional.empty()).build();
        }
    }

    private record Preview(Level level, List<Quad> faces) {}

    record Quad(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int color) {
        void draw(PoseStack.Pose pose, VertexConsumer vertices, Vec3 camera) {
            for (Vec3 vertex : List.of(a, b, c, d)) {
                vertices.addVertex(pose, (float) (vertex.x - camera.x), (float) (vertex.y - camera.y),
                    (float) (vertex.z - camera.z)).setColor(color);
            }
        }
    }

    @SubscribeEvent
    static void registerPipeline(RegisterRenderPipelinesEvent event) {
        event.registerDynamicPipelines((registrar, context) -> registrar.registerOit(GhostRender::forStage));
    }

    @SubscribeEvent
    static void registerPlans(RegisterClientPayloadHandlersEvent event) {
        event.register(CurvedTrackPlans.Sync.TYPE, (payload, context) -> CurvedTrackPlans.receive(context.player().level(), payload));
    }

    @SubscribeEvent
    static void removePlan(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack()) return;
        var client = Minecraft.getInstance();
        if (client.player == null || client.level == null || client.player.isSpectator()
            || client.hitResult != null && client.hitResult.getType() == HitResult.Type.ENTITY) return;
        var plan = CurvedTrackPlans.aimedPlan(client.level, client.player,
            CurvedTrackPlans.visible(client.level).stream().limit(MAX_VISIBLE_PLANS).toList());
        if (plan == null) return;
        ClientPacketDistributor.sendToServer(new CurvedTrackPlans.RemoveGhost(plan.root()));
        event.setCanceled(true);
    }

    @SubscribeEvent
    static void tick(ClientTickEvent.Post event) {
        var client = Minecraft.getInstance();
        pending = null;
        planned = null;
        if (client.player == null || client.level == null || client.gui.screen() != null || client.player.isSpectator()) return;
        var plans = new ArrayList<Quad>();
        var saved = CurvedTrackPlans.visible(client.level);
        saved.stream().limit(MAX_VISIBLE_PLANS).forEach(plan -> trackPlan(client.level, plans, plan));
        if (!plans.isEmpty()) planned = new Preview(client.level, plans);
        if (!(client.hitResult instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return;
        for (InteractionHand hand : InteractionHand.values()) {
            var stack = client.player.getItemInHand(hand);
            if (stack.getItem() instanceof TrackItem track) {
                var placement = track.preview(client.level, new UseOnContext(client.player, hand, hit), client.player);
                if (placement != null) {
                    if (CurvedTrackPlans.supports(track.kind()) && client.player.isSecondaryUseActive()) {
                        var plan = CurvedTrackPlans.Plan.from(track.kind(), placement);
                        if (!saved.contains(plan)) trackPlan(client.level, plans, plan);
                        planned = new Preview(client.level, plans);
                    } else {
                        var faces = new ArrayList<Quad>();
                        rails(client.level, faces, track.kind(), placement, RAIL, TIE);
                        placement.missingSupports().forEach(pos -> support(faces, pos));
                        pending = new Preview(client.level, faces);
                    }
                }
                return;
            }
            if (stack.getItem() instanceof DefectDetector.Kit detector) {
                var placement = detector.preview(new UseOnContext(client.player, hand, hit));
                if (placement != null) pending = new Preview(client.level, detectorPreview(placement));
                return;
            }
            if (stack.getItem() instanceof TransformerBank.Kit transformer) {
                var context = new BlockPlaceContext(client.player, hand, stack, hit);
                var faces = transformerPreview(transformer, context);
                if (!faces.isEmpty()) pending = new Preview(client.level, faces);
                return;
            }
            if (stack.getItem() instanceof BlockItem item && item.getBlock() instanceof RailwayBlocks.Stand stand) {
                var context = new BlockPlaceContext(client.player, hand, stack, hit);
                var pos = context.getClickedPos();
                if (!context.canPlace() || !client.level.isInWorldBounds(pos) || !client.level.mayInteract(client.player, pos)) return;
                boolean supported = TrackBlock.supported(client.level, pos);
                boolean connected = RailwayBlocks.Stand.connection(client.level, pos) != null;
                var state = stand.getStateForPlacement(context);
                var faces = new ArrayList<Quad>();
                double facing = Math.toRadians(SwitchStandModel.yaw(state));
                double target = Math.toRadians(state.getValue(RailwayBlocks.Stand.TARGET).angle);
                Vec3 origin = Vec3.atBottomCenterOf(pos);
                int color = supported && connected ? STAND_CONNECTED : STAND;
                for (var part : SwitchStandModel.base()) cuboid(faces, part, origin, facing, color);
                for (var part : SwitchStandModel.head()) cuboid(faces, part, origin, facing + target, color);
                if (!supported) support(faces, pos.below());
                pending = new Preview(client.level, faces);
                return;
            }
        }
    }

    static List<Quad> detectorPreview(DefectDetector.Placement placement) {
        var faces = new ArrayList<Quad>();
        var cabinet = Vec3.atLowerCornerOf(placement.site());
        box(faces, cabinet.add(2 / 16.0, 0, 2 / 16.0), cabinet.add(14 / 16.0, 10 / 16.0, 14 / 16.0),
            Function.identity(), STAND_CONNECTED);
        var center = placement.railCenter().subtract(0, TrackGeometry.RAIL_HEIGHT, 0);
        var axis = placement.tangent();
        double yaw = Math.atan2(axis.x, axis.z);
        for (var part : IntermodalRenderer.Detector.bearings()) cuboid(faces, part, center, yaw, 0x88000000 | part.color());
        for (var part : IntermodalRenderer.Detector.paddles()) cuboid(faces, part, center, yaw, 0x88000000 | part.color());
        return faces;
    }

    static List<Quad> transformerPreview(TransformerBank.Kit kit, BlockPlaceContext context) {
        var bounds = kit.connectedPreview(context).keySet().stream().map(AABB::new).reduce(AABB::minmax);
        if (bounds.isEmpty()) return List.of();
        var outline = bounds.get().inflate(0.012);
        List<Quad> faces = new ArrayList<>();
        Vec3 min = new Vec3(outline.minX, outline.minY, outline.minZ);
        Vec3 max = new Vec3(outline.maxX, outline.maxY, outline.maxZ);
        box(faces, min, max, Function.identity(), 0x2296f2a3);
        double edge = 0.035;
        for (double x : new double[]{min.x, max.x - edge}) {
            for (double z : new double[]{min.z, max.z - edge}) {
                box(faces, new Vec3(x, min.y, z), new Vec3(x + edge, max.y, z + edge), Function.identity(), TRANSFORMER);
            }
        }
        for (double y : new double[]{min.y, max.y - edge}) {
            for (double x : new double[]{min.x, max.x - edge}) {
                box(faces, new Vec3(x, y, min.z), new Vec3(x + edge, y + edge, max.z), Function.identity(), TRANSFORMER);
            }
            for (double z : new double[]{min.z, max.z - edge}) {
                box(faces, new Vec3(min.x, y, z), new Vec3(max.x, y + edge, z + edge), Function.identity(), TRANSFORMER);
            }
        }
        return faces;
    }

    @SubscribeEvent
    static void extract(ExtractLevelRenderStateEvent event) {
        var preview = pending;
        if (preview != null && preview.level == event.getLevel()) event.getRenderState().setRenderData(PREVIEW, preview);
        var ghosts = planned;
        if (ghosts != null && ghosts.level == event.getLevel()) event.getRenderState().setRenderData(PLANS, ghosts);
    }

    @SubscribeEvent
    static void submit(SubmitCustomGeometryEvent event) {
        var preview = event.getLevelRenderState().getRenderData(PREVIEW);
        if (preview != null) submit(event, preview, RenderTypes.debugQuads());
        var ghosts = event.getLevelRenderState().getRenderData(PLANS);
        if (ghosts != null) submit(event, ghosts, GhostRender.MATERIAL);
    }

    private static void submit(SubmitCustomGeometryEvent event, Preview preview, RenderType material) {
        Vec3 camera = event.getLevelRenderState().cameraRenderState.pos;
        event.getSubmitNodeCollector().submitCustomGeometry(event.getPoseStack(), material,
            (pose, consumer) -> preview.faces.forEach(face -> face.draw(pose, consumer, camera)));
    }

    private static void trackPlan(Level level, List<Quad> faces, CurvedTrackPlans.Plan plan) {
        if (!level.isLoaded(plan.root())) return;
        var trackCells = Set.copyOf(plan.railCells());
        for (var offset : plan.corridor().cut().keySet()) {
            var pos = plan.root().offset(offset);
            if (!level.isLoaded(pos) || level.getBlockState(pos).isAir()) continue;
            if (RailNetwork.isRail(level.getBlockState(pos)) && !trackCells.contains(pos)
                && CurvedTrackPlans.partOfApproach(level, plan, pos)) continue;
            Vec3 min = Vec3.atLowerCornerOf(pos).add(0.035, 0.035, 0.035);
            box(faces, min, min.add(0.93, 0.93, 0.93), Function.identity(), PLAN_EXCAVATION);
        }
        for (var track : trackCells) {
            if (!level.isLoaded(track) || TrackBlock.supported(level, track)) continue;
            Vec3 min = Vec3.atLowerCornerOf(track.below()).add(0.06, 0.06, 0.06);
            box(faces, min, min.add(0.88, 0.88, 0.88), Function.identity(), PLAN_FOOTING);
        }
        rails(level, faces, plan.kind(), plan.placement(), PLAN_RAIL, PLAN_TIE);
    }

    private static void rails(Level level, List<Quad> faces, TrackGeometry.Kind kind, TrackItem.Placement placement,
                              int railColor, int tieColor) {
        Vec3 origin = Vec3.atBottomCenterOf(placement.root());
        for (var path : placement.shape().routes()) {
            int bank = kind.bankedCurve()
                ? CurveBanking.connections(level, placement.root(), kind, path, CurveBanking.START | CurveBanking.END) : 0;
            for (double side : new double[]{-SwitchLayout.GAUGE, SwitchLayout.GAUGE}) {
                int steps = Math.max(1, (int) Math.ceil(path.length / 0.20));
                for (int i = 0; i < steps; i++) {
                    double a = path.length * i / steps, b = path.length * (i + 1) / steps;
                    faces.add(new Quad(point(origin, kind, path, bank, a, side - 0.03, 0.253),
                        point(origin, kind, path, bank, b, side - 0.03, 0.253),
                        point(origin, kind, path, bank, b, side + 0.03, 0.253),
                        point(origin, kind, path, bank, a, side + 0.03, 0.253), railColor));
                }
            }
            if (!kind.hasBallast()) {
                int ties = (int) Math.ceil(path.length / 0.36);
                for (int i = 0; i < ties; i++) {
                    double at = path.length * (i + 0.5) / ties;
                    Vec3 center = origin.add(path.point(at));
                    Vec3 forward = path.tangent(at);
                    Vec3 across = new Vec3(forward.z, 0, -forward.x);
                    box(faces, new Vec3(-0.44, 0, -0.064), new Vec3(0.44, 0.174, 0.064),
                        v -> center.add(across.scale(v.x)).add(0, v.y, 0).add(forward.scale(v.z)), tieColor);
                }
                continue;
            }
            for (double at = 0.19; at < path.length - 0.06; at += 0.36) {
                double a = at - 0.065, b = at + 0.065;
                faces.add(new Quad(point(origin, kind, path, bank, a, -0.44, 0.174),
                    point(origin, kind, path, bank, b, -0.44, 0.174),
                    point(origin, kind, path, bank, b, 0.44, 0.174),
                    point(origin, kind, path, bank, a, 0.44, 0.174), tieColor));
            }
        }
    }

    private static Vec3 point(Vec3 origin, TrackGeometry.Kind kind, TrackGeometry.Path path, int bank,
                              double at, double left, double height) {
        double cant = kind.bankedCurve() ? CurveBanking.lift(kind, path, at, bank, left) : 0;
        return origin.add(SwitchLayout.railPoint(path, at, left)).add(0, height + cant, 0);
    }

    private static void support(List<Quad> faces, BlockPos pos) {
        Vec3 min = Vec3.atLowerCornerOf(pos).add(0.01, 0.01, 0.01);
        box(faces, min, min.add(0.98, 0.98, 0.98), Function.identity(), MISSING);
    }

    private static void cuboid(List<Quad> faces, VehicleModels.Box part, Vec3 origin, double rotation, int color) {
        Vec3 min = new Vec3(part.x(), part.y(), part.z());
        Vec3 max = min.add(part.width(), part.height(), part.length());
        box(faces, min, max, v -> v.scale(1.0 / 16).yRot((float) rotation).add(origin), color);
    }

    private static void box(List<Quad> faces, Vec3 min, Vec3 max, Function<Vec3, Vec3> transform, int color) {
        Vec3 a = transform.apply(min), b = transform.apply(new Vec3(max.x, min.y, min.z));
        Vec3 c = transform.apply(new Vec3(max.x, min.y, max.z)), d = transform.apply(new Vec3(min.x, min.y, max.z));
        Vec3 e = transform.apply(new Vec3(min.x, max.y, min.z)), f = transform.apply(new Vec3(max.x, max.y, min.z));
        Vec3 g = transform.apply(max), h = transform.apply(new Vec3(min.x, max.y, max.z));
        faces.add(new Quad(a, b, c, d, color));
        faces.add(new Quad(e, h, g, f, color));
        faces.add(new Quad(a, e, f, b, color));
        faces.add(new Quad(b, f, g, c, color));
        faces.add(new Quad(c, g, h, d, color));
        faces.add(new Quad(d, h, e, a, color));
    }
}
