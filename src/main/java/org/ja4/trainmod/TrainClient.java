package org.ja4.trainmod;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.core.registries.ClientRegistries;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.BlockModelRenderState;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.DisplayRenderer;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.extract.LevelExtractor;
import net.minecraft.client.renderer.item.ItemModelResolver;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterHudLayersEvent;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import net.neoforged.neoforge.client.gui.VanillaHudLayers;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import net.neoforged.neoforge.client.network.event.RegisterClientPayloadHandlersEvent;
import net.neoforged.neoforge.client.registries.DependentDeferredRegister;
import net.neoforged.neoforge.registries.RegisterEvent;
import org.ja4.trainmod.api.RailcarType;
import org.jspecify.annotations.Nullable;

@Mod(value = Trainmod.ID, dist = Dist.CLIENT)
@EventBusSubscriber(modid = Trainmod.ID, value = Dist.CLIENT)
public final class TrainClient {
    public TrainClient(IEventBus bus) {
        registerScreens(bus);
        registerRenderers(bus);
    }

    public static EntityHitResult pickVehicles(Entity viewer, Vec3 from, Vec3 to, AABB search,
                                               Predicate<Entity> filter, double rangeSqr, float partial) {
        EntityHitResult result = ProjectileUtil.getEntityHitResult(viewer, from, to, search,
            entity -> !(entity instanceof TrainVehicle) && filter.test(entity), rangeSqr);
        double nearest = result == null ? rangeSqr : result.getLocation().distanceToSqr(from);
        boolean holdingCoupler = viewer instanceof net.minecraft.world.entity.player.Player player
            && (player.getMainHandItem().is(Trainmod.COUPLER.get()) || player.getOffhandItem().is(Trainmod.COUPLER.get()));
        for (var car : viewer.level().getEntitiesOfClass(TrainVehicle.class, search, filter::test)) {
            if (car == viewer || car.getRootVehicle() == viewer.getRootVehicle() && !car.canRiderInteract()) continue;
            var frame = car.renderFrame(partial);
            Vec3 localFrom = frame.local(from);
            Vec3 localTo = frame.local(to);
            var hit = VehicleHitboxes.pick(car, localFrom, localTo, partial);
            Vec3 local = hit != null ? hit.point() : holdingCoupler
                ? car.hitboxes().envelope().clip(localFrom, localTo).orElse(null) : null;
            if (local == null) continue;
            Vec3 point = frame.world(local);
            double distance = point.distanceToSqr(from);
            if (distance < nearest) {
                nearest = distance;
                result = new EntityHitResult(car, point);
            }
        }
        return result;
    }

    public static boolean showVehicleHitboxes(Entity entity, float partial) {
        if (!(entity instanceof TrainVehicle car)) return false;
        var frame = car.renderFrame(partial);
        var shape = car.hitboxes();
        outline(frame, shape.envelope(), 0xffdddddd, false);
        for (var target : shape.controls()) {
            outline(frame, VehicleHitboxes.bounds(car, target, partial), controlColor(target.component()), true);
        }
        return true;
    }

    static int controlColor(VehicleHitboxes.Component component) {
        return switch (component) {
            case FRONT_COUPLER, REAR_COUPLER -> 0xff56d5ff;
            case HANDBRAKE, TROLLEY_LEVER -> 0xffffb942;
            case LEFT_DOOR, RIGHT_DOOR, TENDER_SEAT, CAB_SEAT, TREECUTTERS_LANTERN, CRAFTING_TABLE, CRANE_LEVER -> 0xff68e580;
        };
    }

    private static void outline(VehicleHitboxes.Frame frame, AABB box, int color, boolean highlight) {
        for (int vertex = 0; vertex < 8; vertex++) {
            Vec3 corner = frame.corner(box, vertex);
            for (int axis = 1; axis <= 4; axis <<= 1) {
                if ((vertex & axis) != 0) continue;
                var line = Gizmos.line(corner, frame.corner(box, vertex | axis), color, highlight ? 2 : 1);
                if (highlight) line.setAlwaysOnTop();
            }
        }
    }

    public static void refreshBallast(LevelExtractor extractor, BlockPos pos, @Nullable BlockState oldState,
                                      @Nullable BlockState newState) {
        // Some block entities request a render update without supplying block states.
        if (oldState == null && newState == null) return;
        if (oldState == null) oldState = Blocks.AIR.defaultBlockState();
        if (newState == null) newState = Blocks.AIR.defaultBlockState();
        if (oldState.getBlock() instanceof BridgeBlock || newState.getBlock() instanceof BridgeBlock) {
            extractor.setSectionRangeDirty(SectionPos.blockToSectionCoord(pos.getX() - 16),
                SectionPos.blockToSectionCoord(pos.getY() - 4), SectionPos.blockToSectionCoord(pos.getZ() - 16),
                SectionPos.blockToSectionCoord(pos.getX() + 16), SectionPos.blockToSectionCoord(pos.getY() + 1),
                SectionPos.blockToSectionCoord(pos.getZ() + 16));
        }
        if (oldState.getBlock() instanceof CrossingDeck || newState.getBlock() instanceof CrossingDeck
            || oldState.getBlock() instanceof TrackBlock.CrossingStraight || newState.getBlock() instanceof TrackBlock.CrossingStraight) {
            // A changed deck can affect corner fills drawn by the next crossing cell.
            extractor.setSectionRangeDirty(SectionPos.blockToSectionCoord(pos.getX() - 3), SectionPos.blockToSectionCoord(pos.getY()),
                SectionPos.blockToSectionCoord(pos.getZ() - 3), SectionPos.blockToSectionCoord(pos.getX() + 3),
                SectionPos.blockToSectionCoord(pos.getY()), SectionPos.blockToSectionCoord(pos.getZ() + 3));
        }
        boolean ballast = oldState.is(Trainmod.BALLAST.get()) || newState.is(Trainmod.BALLAST.get())
            || oldState.is(Trainmod.CULVERT.get()) || newState.is(Trainmod.CULVERT.get())
            || BallastSurface.covered(oldState) != BallastSurface.covered(newState)
            || TrackBlock.netherBallasted(oldState) != TrackBlock.netherBallasted(newState)
            || (oldState.getBlock() instanceof Turntable) != (newState.getBlock() instanceof Turntable)
            || CargoStation.Track.ballastFree(oldState) != CargoStation.Track.ballastFree(newState)
            || TrackBlock.broken(oldState) != TrackBlock.broken(newState);
        var bridgeRail = Trainmod.TRACK.get(TrackGeometry.Kind.BRIDGE_STRAIGHT).get();
        if (!ballast && !oldState.is(bridgeRail) && !newState.is(bridgeRail)) return;
        // Diagonal bridge joints and ballast can straddle a chunk section boundary.
        int radius = ballast ? BallastProfile.SEARCH_DISTANCE : 1;
        extractor.setSectionRangeDirty(SectionPos.blockToSectionCoord(pos.getX() - radius),
            SectionPos.blockToSectionCoord(pos.getY() - 2), SectionPos.blockToSectionCoord(pos.getZ() - radius),
            SectionPos.blockToSectionCoord(pos.getX() + radius), SectionPos.blockToSectionCoord(pos.getY() + 1),
            SectionPos.blockToSectionCoord(pos.getZ() + radius));
    }

    @SubscribeEvent
    static void registerConfigScreen(FMLClientSetupEvent event) {
        ModList.get().getModContainerById(Trainmod.ID).orElseThrow()
            .registerExtensionPoint(IConfigScreenFactory.class, TrainConfigScreen::create);
    }

    private static void registerScreens(IEventBus bus) {
        var screens = DependentDeferredRegister.createMenuScreens(Trainmod.ID);
        screens.registerScreen(Trainmod.DEFECT_DETECTOR_MENU, DefectDetectorScreen::new);
        screens.registerScreen(Trainmod.RAIL_EXTRUDER_MENU, RailExtruderScreen::new);
        screens.registerScreen(Trainmod.FUEL_GENERATOR_MENU, FuelGeneratorScreen::new);
        screens.registerScreen(Trainmod.CARGO_STATION_MENU, CargoStationScreen::new);
        screens.registerScreen(Trainmod.ROTARY_UNLOADER_MENU, CargoStationScreen::new);
        screens.registerScreen(Trainmod.SIDE_CARGO_MENU, CargoStationScreen::new);
        screens.registerScreen(Trainmod.BALLAST_REGULATOR_MENU, BallastRegulatorScreen::new);
        screens.registerScreen(Trainmod.RS3_MENU, Rs3Screen::new);
        screens.registerScreen(Trainmod.BATTERY_SHUNTER_MENU, BatteryShunterScreen::new);
        screens.registerScreen(Trainmod.TENDER_MENU, TenderScreen::new);
        screens.registerScreen(Trainmod.TANK_CAR_MENU, TankCarScreen::new);
        screens.registerScreen(Trainmod.CABOOSE_MENU, CabooseScreen::new);
        screens.registerScreen(Trainmod.MODEL_60_TENDER_MENU, TenderScreen::new);
        screens.registerScreen(Trainmod.ROSTER_MENU, RosterScreen::new);
        screens.register(bus);
    }

    @SubscribeEvent
    static void registerHud(RegisterHudLayersEvent event) {
        event.registerAbove(VanillaHudLayers.HOTBAR, Identifier.fromNamespaceAndPath(Trainmod.ID, "fuel_gauges"), TrainFuelHud::extract);
        if (!ModList.get().isLoaded("jade")) {
            event.registerAbove(VanillaHudLayers.CROSSHAIR, Identifier.fromNamespaceAndPath(Trainmod.ID, "timetable"), graphics -> {
                var client = Minecraft.getInstance();
                if (client.player == null || client.player.isSpectator() || client.gui.hud.isHidden() || client.gui.screen() != null
                    || !(client.hitResult instanceof EntityHitResult hit) || !(hit.getEntity() instanceof TrainVehicle car)) return;
                car.nextTimetableStop().ifPresent(stop -> {
                    var label = net.minecraft.network.chat.Component.translatable("tooltip.trainmod.timetable_next_stop", stop);
                    graphics.centeredText(client.font, label, graphics.guiWidth() / 2, graphics.guiHeight() / 2 + 13, 0xfff2e5c8);
                });
            });
        }
    }

    @SubscribeEvent
    static void registerRosterPackets(RegisterClientPayloadHandlersEvent event) {
        event.register(DefectDetectorMenu.Railroads.TYPE, (page, context) -> {
            if (Minecraft.getInstance().gui.screen() instanceof DefectDetectorScreen screen && screen.getMenu().containerId == page.menu()) {
                screen.receiveRailroads(page);
            }
        });
        event.register(DetectorAnnouncement.TYPE, (report, context) -> DetectorAudio.receive(Minecraft.getInstance(), report));
        event.register(CargoStationMenu.Placement.TYPE, (placement, context) -> {
            if (context.player().containerMenu instanceof CargoStationMenu menu && menu.containerId == placement.menu())
                menu.receivePlacement(placement);
        });
        event.register(RailwayConsole.View.TYPE, (view, context) -> RailwayConsoleScreen.receive(view));
        event.register(RosterMenu.Page.TYPE, (page, context) -> {
            if (Minecraft.getInstance().gui.screen() instanceof RosterScreen screen && screen.getMenu().containerId == page.menuId()) {
                screen.receive(page);
            }
        });
    }

    private static void registerRenderers(IEventBus bus) {
        var entities = DependentDeferredRegister.createEntityRenderers(Trainmod.ID);
        var blockEntities = DependentDeferredRegister.createBlockEntityRenderers(Trainmod.ID);
        Trainmod.VEHICLES.forEach((kind, type) ->
            entities.registerRenderer(type, context -> new VehicleRenderer<>(context, VehicleModels.withBrakeMount(kind), kind)));
        entities.registerRenderer(Trainmod.MOUNTED_BUFFER,
            context -> new VehicleRenderer<>(context, VehicleModels.buffer(), null));
        entities.registerRenderer(Trainmod.TREECUTTERS_WORKER, context -> new CrewRenderer<>(context, "worker"));
        entities.registerRenderer(Trainmod.CONDUCTOR, context -> new CrewRenderer<>(context, "conductor"));
        entities.registerRenderer(Trainmod.SECURITY_GUARD, context -> new CrewRenderer<>(context, "security_guard"));
        entities.registerRenderer(Trainmod.STATION_SEAT, net.minecraft.client.renderer.entity.NoopRenderer::new);
        blockEntities.registerRenderer(Trainmod.STATION_SIGN_ENTITY, StationSignRenderer::new);
        blockEntities.registerRenderer(Trainmod.CARGO_STATION_ENTITY, context -> new CargoStationRenderer());
        blockEntities.registerRenderer(Trainmod.STEAM_SUPPLY_ENTITY, context -> new WaterSpoutRenderer());
        blockEntities.registerRenderer(Trainmod.TURNTABLE_ENTITY, TurntableRenderer::new);
        blockEntities.registerRenderer(Trainmod.CONTAINER_CRANE_ENTITY, IntermodalRenderer.Crane::new);
        blockEntities.registerRenderer(Trainmod.SHIPPING_CONTAINER_ENTITY, IntermodalRenderer.GroundContainer::new);
        blockEntities.registerRenderer(Trainmod.CROSSING_GATE_ENTITY, CrossingGateRenderer::new);
        blockEntities.registerRenderer(Trainmod.DEFECT_DETECTOR_ENTITY, IntermodalRenderer.Detector::new);
        blockEntities.registerRenderer(Trainmod.SWITCH_POINTS, context -> new SwitchPointRenderer());
        blockEntities.registerRenderer(Trainmod.SWITCH_STAND, context -> new SwitchStandRenderer());
        blockEntities.registerRenderer(Trainmod.SIGNAL_LABEL, context -> new DispatchLabelRenderer());
        blockEntities.registerRenderer(Trainmod.DECAPOST_ENTITY, DecapostRenderer::new);
        blockEntities.registerRenderer(Trainmod.CATENARY_ANCHOR, context -> new CatenaryRenderer());
        blockEntities.registerRenderer(Trainmod.TRANSFORMER_BANK_ENTITY, context -> new RailPowerRenderer.BankRenderer());
        entities.register(bus);
        blockEntities.register(bus);
    }

    @SubscribeEvent
    static void registerAddonRenderers(RegisterEvent event) {
        event.register(ClientRegistries.ENTITY_RENDERER, registry -> {
            for (var custom : RailcarRegistration.railcars()) {
                var definition = custom.definition();
                EntityRendererProvider<Entity> renderer = context -> new VehicleRenderer<>(context,
                    VehicleModels.customCouplers(definition.width(), definition.length()), null, definition);
                registry.register(custom.registration().entityType().getId(), renderer);
            }
        });
    }

    @SubscribeEvent
    static void restoreTrackRenderers(net.neoforged.neoforge.event.level.ChunkEvent.Load event) {
        var chunk = event.getChunk();
        if (!chunk.getLevel().isClientSide()) return;
        // Old worlds contain these blocks without the block entities used by their renderers.
        var sections = chunk.getSections();
        for (int index = 0; index < sections.length; index++) {
            var section = sections[index];
            if (!section.maybeHas(TrainClient::hasTrackRenderer)) continue;
            int baseY = chunk.getSectionYFromSectionIndex(index) * 16;
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        if (hasTrackRenderer(section.getBlockState(x, y, z))) {
                            chunk.getBlockEntity(new net.minecraft.core.BlockPos(chunk.getPos().getMinBlockX() + x, baseY + y,
                                chunk.getPos().getMinBlockZ() + z), net.minecraft.world.level.chunk.LevelChunk.EntityCreationType.IMMEDIATE);
                        }
                    }
                }
            }
        }
    }

    private static boolean hasTrackRenderer(net.minecraft.world.level.block.state.BlockState state) {
        return state.getBlock() instanceof RailwayBlocks.Stand
            || state.getBlock() instanceof TrafficSignal && state.getValue(TrafficSignal.SEGMENT) == 0
            || state.getBlock() instanceof TrackBlock.Turnout turnout && turnout.panel(state) != null;
    }

    @SubscribeEvent
    static void registerBallastModels(RegisterEvent event) {
        AdjacentBallastModel.register(event);
        CrossingDeckModel.register(event);
        BankedCurveModel.register(event);
        RailEndModel.register(event);
        BentTrackModel.register(event);
        TieModel.register(event);
        TrackRenderModel.register(event);
        BridgeModel.register(event);
    }

    @SubscribeEvent
    static void reloadClientConfig(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() != ClientConfig.SPEC) return;
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            client.levelExtractor.allChanged();
            sendRailroadPreferences(client);
        });
    }

    @SubscribeEvent
    static void sendRailroadPreferences(ClientPlayerNetworkEvent.LoggingIn event) {
        sendRailroadPreferences(Minecraft.getInstance());
    }

    private static void sendRailroadPreferences(Minecraft client) {
        var connection = client.getConnection();
        if (connection != null && connection.hasChannel(RailroadPreferences.TYPE)) {
            connection.send(ClientConfig.railroadPreferences());
        }
    }

    private static final net.minecraft.client.KeyMapping.Category CONTROLS = new net.minecraft.client.KeyMapping.Category(
        Identifier.fromNamespaceAndPath(Trainmod.ID, "railway"));
    private static final net.minecraft.client.KeyMapping HORN = new net.minecraft.client.KeyMapping(
        "key.trainmod.horn", com.mojang.blaze3d.platform.InputConstants.KEY_H, CONTROLS);
    private static final net.minecraft.client.KeyMapping BELL = new net.minecraft.client.KeyMapping(
        "key.trainmod.bell", com.mojang.blaze3d.platform.InputConstants.KEY_B, CONTROLS);

    private static final net.minecraft.client.KeyMapping DESTINATION = new net.minecraft.client.KeyMapping(
        "key.trainmod.destination", com.mojang.blaze3d.platform.InputConstants.KEY_G, CONTROLS);

    @SubscribeEvent
    static void registerKeys(net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent event) {
        event.registerCategory(CONTROLS);
        event.register(HORN);
        event.register(BELL);
        event.register(DESTINATION);
    }

    private static int lastVehicle = -1;
    private static byte lastKeys;

    @SubscribeEvent
    static void sendControls(ClientTickEvent.Post event) {
        Minecraft client = Minecraft.getInstance();
        TrainAudio.update(client);
        DetectorAudio.tick(client);
        boolean bellPressed = false;
        while (BELL.consumeClick()) bellPressed = true;
        boolean destinationPressed = false;
        while (DESTINATION.consumeClick()) destinationPressed = true;
        if (client.player == null || !(client.player.getVehicle() instanceof TrainVehicle vehicle) || vehicle.getControllingPassenger() != client.player) {
            lastVehicle = -1;
            return;
        }
        byte keys = 0;
        if (client.gui.screen() == null) {
            if (client.options.keyUp.isDown()) keys |= TrainControls.FORWARD;
            if (client.options.keyDown.isDown()) keys |= TrainControls.REVERSE;
            if (client.options.keyJump.isDown()) keys |= TrainControls.WORK;
            if (HORN.isDown()) keys |= TrainControls.HORN;
            if (BELL.isDown() || bellPressed) keys |= TrainControls.BELL;
            if (destinationPressed) keys |= TrainControls.DESTINATION;
            if (vehicle.kind.steppedThrottle()) {
                if (client.options.keyLeft.isDown()) keys |= TrainControls.SPEED_DOWN;
                if (client.options.keyRight.isDown()) keys |= TrainControls.SPEED_UP;
            }
        }
        if (vehicle.getId() != lastVehicle || keys != lastKeys || client.player.tickCount % 4 == 0) {
            ClientPacketDistributor.sendToServer(new TrainControls(vehicle.getId(), keys));
            lastVehicle = vehicle.getId();
            lastKeys = keys;
        }
    }

    static final class VehicleState extends EntityRenderState {
        float dumpAngle;
        float yaw;
        float pitch;
        float bank;
        @Nullable RailcarIdentity identity;
        FreightLoad freight = FreightLoad.EMPTY;
        final ItemStackRenderState[] crateItems = {new ItemStackRenderState(), new ItemStackRenderState(), new ItemStackRenderState()};
        FreightLoad.Bulk bulk = FreightLoad.Bulk.NONE;
        float bulkFill;
        float leftDoorProgress;
        float rightDoorProgress;
        float handbrakeAngle;
        float wheelPhase;
        List<ItemStackRenderState> model60Parts = List.of();
        @Nullable ItemStackRenderState customModel;
        final float[] pantographHeights = new float[2];
        float boreTireExtension;
        float boreCutterExtension;
        float boreTurn;
        int headlight;
        boolean treecuttersActive;
        boolean bridgeEngineerActive;
        boolean craneEnabled;
        boolean catenaryLive;
        int craneKits;
        int containerLayout;
        List<String> containerLabels = List.of();
        float craneSwing;
        final Vec3[] couplerTips = new Vec3[2];
        final Vec3[] couplerVectors = new Vec3[2];
    }

    static Map<Integer, ModelPart> bakeColoredCubes(List<VehicleModels.Box> boxes) {
        return bakeColoredCubes(boxes, 128, 128);
    }

    private static Map<Integer, ModelPart> bakeColoredCubes(List<VehicleModels.Box> boxes, int textureWidth, int textureHeight) {
        Map<Integer, List<ModelPart.Cube>> meshes = new LinkedHashMap<>();
        for (var face : VehicleModels.visibleFaces(boxes)) {
            var box = face.bounds();
            var cube = new ModelPart.Cube(0, 0, box.x(), box.y(), box.z(), box.width(), box.height(), box.length(),
                0, 0, 0, false, textureWidth, textureHeight, Set.of(face.direction()));
            if (face.panel() != null) {
                var region = VehiclePaint.REGIONS.get(VehiclePaint.Pattern.of(face.source()));
                var vertices = cube.polygons[0].vertices();
                for (int i = 0; i < vertices.length; i++) {
                    var vertex = vertices[i];
                    float u = region.u(face.panelU(vertex.x(), vertex.z()));
                    float v = region.v(face.panelV(vertex.y(), vertex.z()));
                    vertices[i] = vertex.remap(u, v);
                }
            }
            meshes.computeIfAbsent(face.tint(), color -> new ArrayList<>()).add(cube);
        }
        Map<Integer, ModelPart> parts = new LinkedHashMap<>();
        meshes.forEach((color, cubes) -> parts.put(color, new ModelPart(cubes, Map.of())));
        return parts;
    }

    private static final class VehicleRenderer<T extends Entity> extends EntityRenderer<T, VehicleState> {
        private static final List<String> MODEL_60_PARTS = List.of("body", "axle_1", "axle_2", "axle_3");
        private static final RenderType MATERIAL = RenderTypes.entityCutout(
            Identifier.fromNamespaceAndPath(Trainmod.ID, "textures/entity/vehicle_paint.png"));
        private static final RenderType GRAVEL = RenderTypes.entityCutout(Identifier.withDefaultNamespace("textures/block/gravel.png"));
        private static final RenderType COBBLESTONE = RenderTypes.entityCutout(Identifier.withDefaultNamespace("textures/block/cobblestone.png"));
        private static final RenderType DIRT = RenderTypes.entityCutout(Identifier.withDefaultNamespace("textures/block/dirt.png"));
        private static final RenderType ALEX_SKIN = RenderTypes.entityCutout(
            Identifier.withDefaultNamespace("textures/entity/player/slim/alex.png"));
        private static final float ENGINEER_SCALE = 0.65f;
        private static final float BULK_HEIGHT = 5.38f;
        private final Map<Integer, ModelPart> groups;
        private final @Nullable VehicleLettering lettering;
        private final ItemModelResolver itemModels;
        private final boolean flatcar;
        private final Map<FreightLoad, Map<Integer, ModelPart>> freightModels = new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<FreightLoad, Map<Integer, ModelPart>> eldest) {
                return size() > 64;
            }
        };
        private final Map<Integer, ModelPart> leftDoor;
        private final Map<Integer, ModelPart> rightDoor;
        private final Map<Integer, ModelPart> brakeWheel;
        private final double brakeX;
        private final float brakeY;
        private final double brakeZ;
        private final float brakeScale;
        private final @Nullable Identifier customModelId;
        private @Nullable ItemStack customModelStack;
        private final float doorTravel;
        private final ModelPart bulkSurface;
        private final MetricEntityModel drawbar;
        private final List<VehicleModels.Wheel> wheels;
        private final boolean model60;
        private List<ItemStack> model60Parts = List.of();
        private final Map<Integer, ModelPart> boreRoadGear;
        private final Map<Integer, ModelPart> boreHub;
        private final Map<Integer, ModelPart> borePetal;
        private final Map<Integer, ModelPart> boreBeltCleat;
        private final MetricEntityModel pantographArm;
        private final TrainVehicle.@Nullable Kind overheadKind;
        private final Map<Integer, ModelPart> pantographHead;
        private final List<Map<Integer, ModelPart>> wheelParts;
        private final Map<Integer, ModelPart> rods;
        private final MetricEntityModel piston;
        private final List<Map<Integer, ModelPart>> lights;
        private final List<Map<Integer, ModelPart>> treecuttersLantern;
        private final @Nullable ModelPart bridgeEngineer;
        private final BlockModelRenderState craftingTable;
        private final List<BlockModelRenderState> bunk;
        private final Vec3 cranePivot;
        private final Map<Integer, ModelPart> craneBoom;
        private final List<Map<Integer, ModelPart>> craneLamps;
        private final Map<Integer, ModelPart> craneLever;
        private final List<Map<Integer, ModelPart>> craneCargo;

        VehicleRenderer(EntityRendererProvider.Context context, List<VehicleModels.Box> boxes, TrainVehicle.@Nullable Kind kind) {
            this(context, boxes, kind, null);
        }

        VehicleRenderer(EntityRendererProvider.Context context, List<VehicleModels.Box> boxes,
                        TrainVehicle.@Nullable Kind kind, RailcarType.@Nullable Definition custom) {
            super(context);
            shadowRadius = 0.9f;
            model60 = kind == TrainVehicle.Kind.MODEL_60;
            groups = model60 ? Map.of() : bakeVehicleCubes(boxes);
            lettering = kind == null ? null : new VehicleLettering(kind, getFont());
            MeshDefinition model = new MeshDefinition();
            model.getRoot().addOrReplaceChild("drawbar", CubeListBuilder.create().texOffs(0, 0)
                .addBox(-1, -0.58f, -0.04f, 2, 1.16f, 16.08f), PartPose.ZERO);
            drawbar = metric(LayerDefinition.create(model, VehiclePaint.ATLAS_WIDTH, VehiclePaint.ATLAS_HEIGHT).bakeRoot().getChild("drawbar"));
            itemModels = context.getItemModelResolver();
            flatcar = kind != null && kind.flatcar();
            leftDoor = kind == TrainVehicle.Kind.BOXCAR ? bakeVehicleCubes(VehicleModels.doors(kind, true)) : Map.of();
            rightDoor = kind == TrainVehicle.Kind.BOXCAR ? bakeVehicleCubes(VehicleModels.doors(kind, false)) : Map.of();
            if (custom == null) {
                customModelId = null;
                brakeWheel = kind != null && !kind.powered ? bakeVehicleCubes(VehicleModels.brakeWheel(kind)) : Map.of();
                brakeX = kind != null ? kind.brakeWheelOffset() : 0;
                brakeY = kind != null ? kind.brakeWheelHeight() / 16 : 0;
                brakeZ = 0;
                brakeScale = 1;
            } else {
                customModelId = custom.model();
                brakeWheel = bakeVehicleCubes(VehicleModels.customBrakeWheel());
                AABB box = custom.handbrakeHitbox();
                Vec3 center = box.getCenter();
                brakeX = center.x;
                brakeY = (float) center.y;
                brakeZ = center.z;
                brakeScale = (float) Math.min(Math.min(box.getXsize(), box.getYsize()) / 0.39, box.getZsize() / 0.038);
            }
            doorTravel = kind == TrainVehicle.Kind.BOXCAR ? VehicleModels.OPEN_DOOR_SHIFT * kind.length / 40 : 0;
            bulkSurface = kind == TrainVehicle.Kind.GONDOLA || kind == TrainVehicle.Kind.BALLAST_CAR ? bulkSurface(kind) : null;
            wheels = kind == TrainVehicle.Kind.STEAM_LOCOMOTIVE ? VehicleModels.steamWheels(kind) : List.of();
            overheadKind = kind;
            pantographArm = kind != null && kind.overhead() ? metric(bakeVehicleCubes(List.of(
                new VehicleModels.Box(0x9b9891, -0.36f, -0.36f, 0, 0.72f, 0.72f, 16))).get(0x9b9891)) : null;
            pantographHead = kind != null && kind.overhead() ? bakeVehicleCubes(List.of(
                new VehicleModels.Box(0x3c3531, (float) (-16 * Pantographs.HALF_HEAD), -0.48f, -0.55f,
                    (float) (32 * Pantographs.HALF_HEAD), 0.48f, 1.1f),
                new VehicleModels.Box(0x76736e, -3.7f, -0.95f, -1.15f, 7.4f, 0.47f, 2.3f))) : Map.of();
            boolean bore = kind == TrainVehicle.Kind.TUNNEL_BORE;
            boreRoadGear = bore ? bakeVehicleCubes(VehicleModels.boreRoadGear()) : Map.of();
            boreHub = bore ? bakeVehicleCubes(BoreCutter.HUB) : Map.of();
            borePetal = bore ? bakeVehicleCubes(BoreCutter.PETAL) : Map.of();
            boreBeltCleat = bore ? bakeVehicleCubes(VehicleModels.boreBeltCleat()) : Map.of();
            wheelParts = wheels.stream().map(wheel -> bakeVehicleCubes(wheel.boxes())).toList();
            rods = wheels.isEmpty() ? Map.of() : bakeVehicleCubes(VehicleModels.steamRods(kind));
            piston = wheels.isEmpty() ? null : metric(bakeVehicleCubes(List.of(
                new VehicleModels.Box(0xa9a7a1, -0.31f, -0.34f, 0, 0.62f, 0.68f, 16))).get(0xa9a7a1));
            lights = kind == TrainVehicle.Kind.LOCOMOTIVE
                ? List.of(bakeVehicleCubes(VehicleModels.headlight(kind, -1, false)),
                    bakeVehicleCubes(VehicleModels.headlight(kind, 1, false)),
                    bakeVehicleCubes(VehicleModels.headlight(kind, -1, true)),
                    bakeVehicleCubes(VehicleModels.headlight(kind, 1, true))) : List.of();
            treecuttersLantern = kind == TrainVehicle.Kind.TREECUTTERS_PASSENGER_CAR
                ? List.of(bakeVehicleCubes(VehicleModels.treecuttersLantern(kind, false)),
                    bakeVehicleCubes(VehicleModels.treecuttersLantern(kind, true))) : List.of();
            bridgeEngineer = kind == TrainVehicle.Kind.BRIDGE_CAR ? bakeBridgeEngineer() : null;
            boolean crane = kind == TrainVehicle.Kind.CATENARY_CAR;
            cranePivot = crane ? VehicleModels.cranePivot(kind) : Vec3.ZERO;
            craneBoom = crane ? bakeVehicleCubes(VehicleModels.craneBoom(kind)) : Map.of();
            craneLamps = crane ? List.of(bakeVehicleCubes(VehicleModels.craneLamp(kind, false)),
                bakeVehicleCubes(VehicleModels.craneLamp(kind, true))) : List.of();
            craneLever = crane ? bakeVehicleCubes(VehicleModels.craneLeverHandle()) : Map.of();
            craneCargo = crane ? java.util.stream.IntStream.rangeClosed(0, 6)
                .mapToObj(load -> bakeVehicleCubes(VehicleModels.craneCargo(kind, load))).toList() : List.of();
            craftingTable = treecuttersLantern.isEmpty() ? null : new BlockModelRenderState();
            if (craftingTable != null) {
                context.getBlockModelResolver().update(craftingTable, Blocks.CRAFTING_TABLE.defaultBlockState(),
                    DisplayRenderer.BLOCK_DISPLAY_CONTEXT);
            }
            if (kind == TrainVehicle.Kind.SLEEPING_CAR) {
                var bed = Blocks.BED.pick(net.minecraft.world.item.DyeColor.RED).defaultBlockState().setValue(
                    net.minecraft.world.level.block.BedBlock.FACING, net.minecraft.core.Direction.SOUTH);
                var ladder = Blocks.LADDER.defaultBlockState().setValue(
                    net.minecraft.world.level.block.LadderBlock.FACING, net.minecraft.core.Direction.NORTH);
                bunk = List.of(bunkBlock(context, bed.setValue(net.minecraft.world.level.block.BedBlock.PART,
                        net.minecraft.world.level.block.state.properties.BedPart.FOOT)),
                    bunkBlock(context, bed.setValue(net.minecraft.world.level.block.BedBlock.PART,
                        net.minecraft.world.level.block.state.properties.BedPart.HEAD)),
                    bunkBlock(context, ladder));
            } else bunk = List.of();
        }

        private static BlockModelRenderState bunkBlock(EntityRendererProvider.Context context,
                                                        net.minecraft.world.level.block.state.BlockState block) {
            var model = new BlockModelRenderState();
            context.getBlockModelResolver().update(model, block, DisplayRenderer.BLOCK_DISPLAY_CONTEXT);
            return model;
        }

        private void submitBunk(VehicleState state, PoseStack pose, SubmitNodeCollector collector) {
            for (double height : new double[]{SleepingBerths.LOWER_BASE, SleepingBerths.UPPER_BASE}) {
                for (int half = 0; half < 2; half++) {
                    pose.pushPose();
                    pose.translate(-0.46, height, half - 1);
                    pose.scale(0.92f, 1, 1);
                    bunk.get(half).submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
                    pose.popPose();
                }
            }
            pose.pushPose();
            pose.translate(-0.31, SleepingBerths.LOWER_BASE, -2.01);
            pose.scale(0.62f, 1.61f, 1);
            bunk.get(2).submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
            pose.popPose();
        }

        private static ModelPart bakeBridgeEngineer() {
            var mesh = PlayerModel.createMesh(CubeDeformation.NONE, true);
            var alex = LayerDefinition.create(mesh, 64, 64).bakeRoot();
            alex.getChild("head").xRot = 0.12f;
            for (String arm : List.of("left_arm", "right_arm")) {
                alex.getChild(arm).xRot = -1.46f;
            }
            for (String leg : List.of("left_leg", "right_leg")) {
                alex.getChild(leg).xRot = -1.13f;
            }
            return alex;
        }

        private void submitBridgeEngineer(VehicleState state, PoseStack pose, SubmitNodeCollector collector) {
            if (bridgeEngineer == null) return;
            pose.pushPose();
            // The vanilla model points down and faces negative Z. Align the seated hips with the chair.
            pose.translate(0, (VehicleModels.BRIDGE_CHAIR_TOP + 12 * ENGINEER_SCALE) / 16,
                VehicleModels.BRIDGE_CHAIR_Z * TrainVehicle.Kind.BRIDGE_CAR.length / 40);
            pose.rotateDegrees(Axis.XP, 180);
            pose.scale(ENGINEER_SCALE, ENGINEER_SCALE, ENGINEER_SCALE);
            collector.submitModelPart(bridgeEngineer, pose, ALEX_SKIN, state.lightCoords,
                OverlayTexture.NO_OVERLAY, null, 0xffffffff, state.outlineColor);
            pose.popPose();
        }

        private static Map<Integer, ModelPart> bakeVehicleCubes(List<VehicleModels.Box> boxes) {
            return bakeColoredCubes(boxes, VehiclePaint.ATLAS_WIDTH, VehiclePaint.ATLAS_HEIGHT);
        }

        private static ItemStack model60Part(String part) {
            var stack = new ItemStack(Trainmod.VEHICLE_ITEMS.get(TrainVehicle.Kind.MODEL_60).get());
            stack.set(DataComponents.ITEM_MODEL, Identifier.fromNamespaceAndPath(Trainmod.ID, "model_60_" + part));
            return stack;
        }

        private static MetricEntityModel metric(ModelPart part) { return new MetricEntityModel(part, 16f / VehiclePaint.ATLAS_WIDTH); }

        private static ModelPart bulkSurface(TrainVehicle.Kind kind) {
            float halfWidth = VehicleModels.GONDOLA_FLOOR_HALF_WIDTH * kind.width / 2 - 0.04f;
            float halfLength = VehicleModels.GONDOLA_FLOOR_HALF_LENGTH * kind.length / 2.5f - 0.04f;
            var mesh = new MeshDefinition();
            mesh.getRoot().addOrReplaceChild("bulk", CubeListBuilder.create().texOffs(0, 0)
                .addBox(-halfWidth, 0, -halfLength, 2 * halfWidth, BULK_HEIGHT, 2 * halfLength), PartPose.ZERO);
            return LayerDefinition.create(mesh, 16, 16).bakeRoot().getChild("bulk");
        }

        @Override
        public VehicleState createRenderState() {
            var state = new VehicleState();
            if (customModelId != null) state.customModel = new ItemStackRenderState();
            if (model60) state.model60Parts = MODEL_60_PARTS.stream().map(part -> new ItemStackRenderState()).toList();
            return state;
        }

        @Override
        public void extractRenderState(T entity, VehicleState state, float partial) {
            super.extractRenderState(entity, state, partial);
            state.yaw = Mth.rotLerp(partial, entity.yRotO, entity.getYRot());
            state.pitch = Mth.lerp(partial, entity.xRotO, entity.getXRot());
            if (customModelId != null && state.customModel != null) {
                if (customModelStack == null) {
                    customModelStack = new ItemStack(Items.STICK);
                    customModelStack.set(DataComponents.ITEM_MODEL, customModelId);
                }
                itemModels.updateForNonLiving(state.customModel, customModelStack, ItemDisplayContext.NONE, entity);
            }
            if (entity instanceof TrainVehicle train) {
                state.bank = train.renderBank(partial);
                state.dumpAngle = train.dumpAngle(partial);
                state.identity = train.railcarIdentity().orElse(null);
                state.freight = train.freightLoad();
                for (int i = 0; i < state.freight.crateItems().size(); i++) {
                    var item = BuiltInRegistries.ITEM.getValue(state.freight.crateItems().get(i));
                    itemModels.updateForNonLiving(state.crateItems[i], new ItemStack(item), ItemDisplayContext.FIXED, entity);
                }
                state.bulk = train.kind == TrainVehicle.Kind.BALLAST_CAR ? FreightLoad.Bulk.GRAVEL : state.freight.bulk();
                state.bulkFill = train.kind == TrainVehicle.Kind.BALLAST_CAR ? train.gravelFill() : state.freight.fillPercent() / 100f;
                state.leftDoorProgress = train.doorProgress(true, partial);
                state.rightDoorProgress = train.doorProgress(false, partial);
                state.handbrakeAngle = train.handbrakeAngle(partial);
                state.wheelPhase = train.wheelPhase(partial);
                if (model60 && model60Parts.isEmpty()) model60Parts = MODEL_60_PARTS.stream().map(VehicleRenderer::model60Part).toList();
                for (int part = 0; part < model60Parts.size(); part++) {
                    itemModels.updateForNonLiving(state.model60Parts.get(part), model60Parts.get(part), ItemDisplayContext.NONE, entity);
                }
                for (int head = 0; pantographArm != null && head < 2; head++) {
                    state.pantographHeights[head] = train.pantographHeight(head, partial);
                }
                state.boreTireExtension = train.boreTireExtension(partial);
                state.boreCutterExtension = train.boreCutterExtension(partial);
                state.boreTurn = train.boreTurn(partial);
                state.headlight = train.headlight();
                state.containerLayout = train.containerLayout();
                state.containerLabels = train.containerLabels();
                state.treecuttersActive = train.treecuttersActive();
                state.bridgeEngineerActive = train.bridgeEngineerActive();
                if (!craneBoom.isEmpty()) {
                    state.craneEnabled = train.craneEnabled();
                    state.catenaryLive = train.catenaryLive();
                    state.craneKits = train.craneKits();
                    state.craneSwing = train.craneSwing(partial);
                }
            }
            for (int end = 0; end < 2; end++) {
                state.couplerVectors[end] = null;
                if (!(entity instanceof TrainVehicle train)) continue;
                Vec3 span = train.couplerSpan(end, partial);
                if (span != null) {
                    state.couplerTips[end] = train.couplerTip(end, partial).subtract(state.x, state.y, state.z);
                    state.couplerVectors[end] = span;
                }
            }
        }

        @Override
        protected AABB getBoundingBoxForCulling(T entity, float partial) {
            AABB bounds = super.getBoundingBoxForCulling(entity, partial).inflate(0.5);
            if (bridgeEngineer != null) bounds = bounds.expandTowards(0, 0.75, 0);
            if (pantographArm != null) return bounds.expandTowards(0, 3.4, 0);
            if (!boreHub.isEmpty()) {
                var front = Vec3.directionFromRotation(entity.getXRot(), entity.getYRot()).scale(BoreCutter.FRONT_Z);
                double radius = Math.max(BoreCutter.HALF_HEIGHT, BoreCutter.HALF_WIDTH);
                return bounds.minmax(AABB.ofSize(entity.position().add(front).add(0, BoreCutter.CENTER_Y, 0),
                    2 * radius, 2 * radius, 2 * radius));
            }
            if (entity instanceof TrainVehicle train && train.freightLoad().hasModel()) {
                return bounds.expandTowards(0, 1.45, 0);
            }
            return bounds;
        }

        @Override
        public void submit(VehicleState state, PoseStack pose, SubmitNodeCollector collector, CameraRenderState camera) {
            pose.pushPose();
            pose.translate(0, Math.abs(state.bank) * CurveBanking.GAUGE / 2, 0);
            pose.rotateDegrees(Axis.YP, -state.yaw);
            pose.rotateDegrees(Axis.XP, state.pitch);
            pose.rotateDegrees(Axis.ZP, (float) Math.toDegrees(Math.atan(state.bank)));
            if (state.dumpAngle != 0) {
                pose.translate(0, CargoStationRenderer.PIVOT, 0);
                pose.rotateDegrees(Axis.ZP, state.dumpAngle);
                pose.translate(0, -CargoStationRenderer.PIVOT, 0);
            }
            submitParts(groups, state, pose, collector);
            if (state.bridgeEngineerActive && bridgeEngineer != null) submitBridgeEngineer(state, pose, collector);
            if (state.containerLayout != 0) {
                for (var load : WellCargo.loads(state.containerLayout)) {
                    pose.pushPose();
                    pose.translate(0, load.bottom(), load.center());
                    IntermodalRenderer.cargo(load.length(), pose, collector, state.lightCoords, state.outlineColor);
                    if (load.slot() < state.containerLabels.size()) {
                        IntermodalRenderer.label(state.containerLabels.get(load.slot()), load.length(), getFont(), pose, collector,
                            state.lightCoords);
                    }
                    pose.popPose();
                }
            }
            if (state.customModel != null) {
                state.customModel.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
            }
            if (!state.model60Parts.isEmpty()) submitModel60(state, pose, collector);
            if (pantographArm != null) submitPantographs(state, pose, collector);
            if (!wheels.isEmpty()) submitSteamGear(state, pose, collector);
            if (!boreRoadGear.isEmpty()) {
                pose.pushPose();
                pose.translate(0, -state.boreTireExtension, 0);
                submitParts(boreRoadGear, state, pose, collector);
                pose.popPose();
                submitBoreEquipment(state, pose, collector);
            }
            if (!lights.isEmpty()) {
                for (int end : new int[]{-1, 1}) {
                    boolean leading = state.headlight == end;
                    var parts = lights.get((end + 1) / 2 + (leading ? 2 : 0));
                    int light = leading ? net.minecraft.util.LightCoordsUtil.FULL_BRIGHT : state.lightCoords;
                    parts.forEach((color, model) -> collector.submitModelPart(model, pose, MATERIAL, light,
                        OverlayTexture.NO_OVERLAY, null, 0xff000000 | color, state.outlineColor));
                }
            }
            if (!treecuttersLantern.isEmpty()) {
                treecuttersLantern.get(state.treecuttersActive ? 1 : 0).forEach((color, model) -> {
                    int light = color == VehicleModels.LANTERN_GLOW ? net.minecraft.util.LightCoordsUtil.FULL_BRIGHT : state.lightCoords;
                    collector.submitModelPart(model, pose, MATERIAL, light, OverlayTexture.NO_OVERLAY,
                        null, 0xff000000 | color, state.outlineColor);
                });
            }
            if (craftingTable != null) {
                Vec3 corner = VehicleModels.CRAFTING_TABLE_CORNER;
                float size = (float) VehicleModels.CRAFTING_TABLE_SIZE;
                pose.pushPose();
                pose.translate(corner.x, corner.y, corner.z);
                pose.scale(size, size, size);
                craftingTable.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
                pose.popPose();
            }
            if (!bunk.isEmpty()) submitBunk(state, pose, collector);
            if (!craneBoom.isEmpty()) submitCrane(state, pose, collector);
            submitFreight(state, pose, collector);
            float leftDoorSlide = state.leftDoorProgress * doorTravel;
            float rightDoorSlide = state.rightDoorProgress * doorTravel;
            submitDoor(leftDoor, leftDoorSlide, state, pose, collector);
            submitDoor(rightDoor, rightDoorSlide, state, pose, collector);
            if (lettering != null && state.identity != null) {
                var frame = new VehicleHitboxes.Frame(new Vec3(state.x, state.y, state.z), state.yaw, state.pitch, state.bank);
                lettering.submit(state.identity, frame.local(camera.pos), pose, collector, state.lightCoords, leftDoorSlide, rightDoorSlide);
            }
            if (!brakeWheel.isEmpty()) {
                pose.pushPose();
                pose.translate(brakeX, brakeY, brakeZ);
                if (brakeScale != 1) pose.scale(brakeScale, brakeScale, brakeScale);
                pose.rotateDegrees(Axis.ZP, state.handbrakeAngle);
                submitParts(brakeWheel, state, pose, collector);
                pose.popPose();
            }
            pose.popPose();
            for (int end = 0; end < 2; end++) {
                Vec3 span = state.couplerVectors[end];
                if (span == null) continue;
                Vec3 tip = state.couplerTips[end];
                pose.pushPose();
                pose.translate(tip.x, tip.y, tip.z);
                pose.rotateDegrees(Axis.YP, (float) Math.toDegrees(Math.atan2(span.x, span.z)));
                pose.rotateDegrees(Axis.XP, (float) -Math.toDegrees(Math.atan2(span.y, span.horizontalDistance())));
                collector.submitModelPart(drawbar.animatedLength(span.length()), pose, MATERIAL, state.lightCoords, OverlayTexture.NO_OVERLAY,
                    null, 0xff292c32, state.outlineColor);
                pose.popPose();
            }
            super.submit(state, pose, collector, camera);
        }

        private void submitBoreEquipment(VehicleState state, PoseStack pose, SubmitNodeCollector collector) {
            var cutter = BoreCutter.pose(state.boreCutterExtension);
            pose.pushPose();
            pose.translate(0, BoreCutter.CENTER_Y, BoreCutter.FRONT_Z);
            pose.scale(cutter.scaleX(), cutter.scaleY(), 1);
            pose.rotateDegrees(Axis.ZP, state.boreTurn);
            submitParts(boreHub, state, pose, collector);
            for (int petal = 0; petal < BoreCutter.PETALS; petal++) {
                pose.pushPose();
                pose.rotateDegrees(Axis.ZP, petal * BoreCutter.PETAL_ANGLE);
                pose.translate(0, BoreCutter.HINGE / 16, 0);
                pose.rotateDegrees(Axis.XP, -cutter.fold());
                submitParts(borePetal, state, pose, collector);
                pose.popPose();
            }
            pose.popPose();

            int cleats = 9;
            double phase = state.boreTurn / 360.0;
            double offset = phase - Math.floor(phase);
            for (int cleat = 0; cleat < cleats; cleat++) {
                pose.pushPose();
                pose.translate(0, 0, VehicleModels.BORE_BELT_START + (cleat + 1 - offset) * VehicleModels.BORE_BELT_RUN / cleats);
                submitParts(boreBeltCleat, state, pose, collector);
                pose.popPose();
            }
        }

        private void submitCrane(VehicleState state, PoseStack pose, SubmitNodeCollector collector) {
            int visibleKits = Math.min(6, state.craneKits == 0 ? 0 : 1 + (state.craneKits - 1) / 4);
            submitParts(craneCargo.get(visibleKits), state, pose, collector);
            Vec3 pivot = VehicleModels.craneLeverPivot(TrainVehicle.Kind.CATENARY_CAR);
            pose.pushPose();
            pose.translate(pivot.x, pivot.y, pivot.z);
            pose.rotateDegrees(Axis.ZP, VehicleModels.craneLeverAngle(state.craneEnabled));
            submitParts(craneLever, state, pose, collector);
            pose.popPose();
            craneLamps.get(state.catenaryLive ? 1 : 0).forEach((color, model) -> {
                int light = color == VehicleModels.CATENARY_GLOW ? net.minecraft.util.LightCoordsUtil.FULL_BRIGHT : state.lightCoords;
                collector.submitModelPart(model, pose, MATERIAL, light, OverlayTexture.NO_OVERLAY,
                    null, 0xff000000 | color, state.outlineColor);
            });
            pose.pushPose();
            pose.translate(cranePivot.x, cranePivot.y, cranePivot.z);
            pose.rotateDegrees(Axis.YP, -78 * state.craneSwing);
            pose.translate(-cranePivot.x, -cranePivot.y, -cranePivot.z);
            submitParts(craneBoom, state, pose, collector);
            pose.popPose();
        }

        private static void submitModel60(VehicleState state, PoseStack pose, SubmitNodeCollector collector) {
            for (int i = 0; i < state.model60Parts.size(); i++) {
                pose.pushPose();
                if (i > 0) {
                    double z = Model60.longitudinal(Model60.AXLE_Z.get(i - 1));
                    pose.translate(0, Model60.WHEEL_RADIUS, z);
                    pose.rotateDegrees(Axis.XP, state.wheelPhase);
                    pose.translate(0, -Model60.WHEEL_RADIUS, -z);
                }
                // The inventory parts face north in the model's coordinates.
                pose.rotateDegrees(Axis.YP, 180);
                pose.scale(Model60.RENDER_SCALE, Model60.RENDER_SCALE, Model60.RENDER_SCALE);
                state.model60Parts.get(i).submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
                pose.popPose();
            }
        }

        private void submitSteamGear(VehicleState state, PoseStack pose, SubmitNodeCollector collector) {
            for (int i = 0; i < wheels.size(); i++) {
                var wheel = wheels.get(i);
                pose.pushPose();
                pose.translate(0, wheel.y() / 16, wheel.z() / 16);
                pose.rotateDegrees(Axis.XP, -state.wheelPhase * (float) (16 * TrainVehicle.DRIVER_WHEEL_RADIUS / wheel.radius()));
                submitParts(wheelParts.get(i), state, pose, collector);
                pose.popPose();
            }

            double angle = Math.toRadians(state.wheelPhase);
            double crankY = Math.sin(angle) * 1.15 / 16;
            double crankZ = Math.cos(angle) * 1.15 / 16;
            var rearDriver = wheels.get(1);
            var frontDriver = wheels.get(2);
            pose.pushPose();
            pose.translate(0, rearDriver.y() / 16 + crankY, rearDriver.z() / 16 + crankZ);
            submitParts(rods, state, pose, collector);
            pose.popPose();

            var leadingTruck = wheels.get(3);
            double run = (leadingTruck.z() - frontDriver.z()) / 16 - crankZ;
            for (int side : new int[]{-1, 1}) {
                pose.pushPose();
                pose.translate(side * 0.37, frontDriver.y() / 16 + crankY, frontDriver.z() / 16 + crankZ);
                pose.rotateDegrees(Axis.XP, (float) Math.toDegrees(Math.atan2(crankY, run)));
                collector.submitModelPart(piston.animatedLength(Math.hypot(run, crankY)), pose, MATERIAL, state.lightCoords, OverlayTexture.NO_OVERLAY,
                    null, 0xffa9a7a1, state.outlineColor);
                pose.popPose();
            }
        }

        private void submitDoor(Map<Integer, ModelPart> parts, float slide, VehicleState state, PoseStack pose,
                                SubmitNodeCollector collector) {
            if (parts.isEmpty()) return;
            pose.pushPose();
            pose.translate(0, 0, slide);
            submitParts(parts, state, pose, collector);
            pose.popPose();
        }

        private void submitPantographs(VehicleState state, PoseStack pose, SubmitNodeCollector collector) {
            for (int head = 0; head < 2; head++) {
                double roof = Pantographs.roof(head, overheadKind);
                if (overheadKind != TrainVehicle.Kind.TROLLEY) roof += 0.07;
                double height = state.pantographHeights[head];
                double z = Pantographs.longitudinal(head, overheadKind);
                double fold = (head == 0 ? 1 : -1) * Math.clamp(0.42 - (height - roof) * 0.12, 0.08, 0.39);
                for (double x : new double[]{-0.21, 0.21}) {
                    Vec3 base = new Vec3(x, roof, z);
                    Vec3 knee = new Vec3(x, (roof + height) / 2, z + fold);
                    Vec3 shoe = new Vec3(x, height - 0.05, z);
                    submitPantographArm(base, knee, state, pose, collector);
                    submitPantographArm(knee, shoe, state, pose, collector);
                }
                pose.pushPose();
                pose.translate(0, height, z);
                submitParts(pantographHead, state, pose, collector);
                pose.popPose();
            }
        }

        private void submitPantographArm(Vec3 from, Vec3 to, VehicleState state, PoseStack pose, SubmitNodeCollector collector) {
            Vec3 delta = to.subtract(from);
            pose.pushPose();
            pose.translate(from.x, from.y, from.z);
            pose.rotateDegrees(Axis.YP, delta.z < 0 ? 180 : 0);
            pose.rotateDegrees(Axis.XP, (float) -Math.toDegrees(Math.atan2(delta.y, Math.abs(delta.z))));
            collector.submitModelPart(pantographArm.animatedLength(delta.length()), pose, MATERIAL, state.lightCoords,
                OverlayTexture.NO_OVERLAY, null, 0xff9b9891, state.outlineColor);
            pose.popPose();
        }

        private static void submitParts(Map<Integer, ModelPart> parts, VehicleState state, PoseStack pose,
                                        SubmitNodeCollector collector) {
            parts.forEach((color, model) -> collector.submitModelPart(model, pose, MATERIAL, state.lightCoords,
                OverlayTexture.NO_OVERLAY, null, 0xff000000 | color, state.outlineColor));
        }

        private void submitFreight(VehicleState state, PoseStack pose, SubmitNodeCollector collector) {
            if (bulkSurface != null && state.bulkFill > 0) {
                RenderType texture = switch (state.bulk) {
                    case COBBLESTONE -> COBBLESTONE;
                    case DIRT -> DIRT;
                    default -> GRAVEL;
                };
                pose.pushPose();
                pose.translate(0, VehicleModels.DECK_HEIGHT, 0);
                pose.scale(1, state.bulkFill, 1);
                collector.submitModelPart(bulkSurface, pose, texture, state.lightCoords, OverlayTexture.NO_OVERLAY,
                    null, 0xffffffff, state.outlineColor);
                pose.popPose();
            }
            if (state.freight.hasModel()) {
                var parts = freightModels.computeIfAbsent(state.freight, load -> bakeVehicleCubes(FreightModels.cargo(load, flatcar)));
                pose.pushPose();
                pose.translate(0, state.bulkFill * BULK_HEIGHT / 16, 0);
                submitParts(parts, state, pose, collector);
                submitCrateItems(state, pose, collector);
                pose.popPose();
            }
        }

        private static void submitCrateItems(VehicleState state, PoseStack pose, SubmitNodeCollector collector) {
            if (state.freight.crateItems().isEmpty()) return;
            for (int crate = 0; crate < state.freight.crateCount(); crate++) {
                var item = state.crateItems[FreightModels.crateItemIndex(state.freight, crate)];
                if (item.isEmpty()) continue;
                AABB bounds = item.getModelBoundingBox();
                Vec3 center = bounds.getCenter();
                float size = (float) (0.15 / Math.max(0.01, Math.max(bounds.getXsize(), bounds.getYsize())));
                float width = size * FreightModels.crateItemWidth(state.freight);
                float depth = (float) Math.min(size, 0.036 / Math.max(0.01, bounds.getZsize()));
                float z = FreightModels.crateItemZ(state.freight, crate);
                for (int side : new int[]{-1, 1}) {
                    pose.pushPose();
                    pose.translate(side * (FreightModels.CRATE_SIDE / 16 + 0.02), FreightModels.CRATE_ITEM_HEIGHT / 16, z / 16);
                    pose.rotateDegrees(Axis.YP, side * 90);
                    pose.scale(width, size, depth);
                    pose.translate(-center.x, -center.y, -center.z);
                    item.submit(pose, collector, state.lightCoords, OverlayTexture.NO_OVERLAY, state.outlineColor);
                    pose.popPose();
                }
            }
        }
    }
}
