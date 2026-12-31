package org.ja4.trainmod;

import org.ja4.trainmod.api.TracksideEquipment;

import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.JsonOps;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.syncher.EntityDataSerializer;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.sounds.BlockSoundSet;
import net.minecraft.world.level.block.sounds.BlockSoundSets;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

import static org.ja4.trainmod.TrainVehicle.Kind.*;

@Mod(Trainmod.ID)
public final class Trainmod {
    static final String ID = "trainmod";
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(ID);
    private static final DeferredRegister.Entities ENTITIES = DeferredRegister.createEntities(ID);
    private static final DeferredRegister<net.minecraft.world.level.block.entity.BlockEntityType<?>> BLOCK_ENTITIES =
        DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, ID);
    private static final DeferredRegister<net.minecraft.sounds.SoundEvent> SOUNDS =
        DeferredRegister.create(Registries.SOUND_EVENT, ID);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, ID);
    private static final DeferredRegister<MenuType<?>> MENUS = DeferredRegister.create(Registries.MENU, ID);
    private static final DeferredRegister.DataComponents DATA_COMPONENTS =
        DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, ID);
    static final DeferredHolder<DataComponentType<?>, DataComponentType<Identifier>> SIGNAL_TYPE =
        DATA_COMPONENTS.registerComponentType("signal_type",
            builder -> builder.persistent(Identifier.CODEC).networkSynchronized(Identifier.STREAM_CODEC));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<Identifier>> SWITCH_MOTOR_TYPE =
        DATA_COMPONENTS.registerComponentType("switch_motor_type",
            builder -> builder.persistent(Identifier.CODEC).networkSynchronized(Identifier.STREAM_CODEC));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<Identifier>> DEFECT_DETECTOR_TYPE =
        DATA_COMPONENTS.registerComponentType("defect_detector_type",
            builder -> builder.persistent(Identifier.CODEC).networkSynchronized(Identifier.STREAM_CODEC));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<RailcarIdentity>> RAILCAR_IDENTITY =
        DATA_COMPONENTS.registerComponentType("railcar_identity",
            builder -> builder.persistent(RailcarIdentity.CODEC).networkSynchronized(RailcarIdentity.STREAM_CODEC));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<CargoStation.Contents>> CARGO_STATION_CONTENTS =
        DATA_COMPONENTS.registerComponentType("cargo_station_contents", builder -> builder
            .persistent(CargoStation.Contents.CODEC).networkSynchronized(CargoStation.Contents.STREAM_CODEC));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<net.neoforged.neoforge.fluids.FluidStack>> TANK_CAR_FLUID =
        DATA_COMPONENTS.registerComponentType("tank_car_fluid", builder -> builder
            .persistent(net.neoforged.neoforge.fluids.FluidStack.CODEC).networkSynchronized(net.neoforged.neoforge.fluids.FluidStack.STREAM_CODEC));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<Integer>> BALLAST_BAG_PORTIONS =
        DATA_COMPONENTS.registerComponentType("ballast_bag_portions", builder -> builder
            .persistent(Codec.intRange(0, TrackWork.BALLAST_PORTIONS)).networkSynchronized(ByteBufCodecs.VAR_INT));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<Integer>> BATTERY_PACK_ENERGY =
        DATA_COMPONENTS.registerComponentType("battery_pack_energy", builder -> builder
            .persistent(Codec.intRange(0, BatteryPack.CAPACITY)).networkSynchronized(ByteBufCodecs.VAR_INT));
    private static final DeferredRegister<EntityDataSerializer<?>> ENTITY_DATA =
        DeferredRegister.create(NeoForgeRegistries.Keys.ENTITY_DATA_SERIALIZERS, ID);
    static final DeferredHolder<EntityDataSerializer<?>, EntityDataSerializer<FreightLoad>> FREIGHT_DATA =
        ENTITY_DATA.register("freight", () -> EntityDataSerializer.forValueType(FreightLoad.STREAM_CODEC));
    static final DeferredHolder<EntityDataSerializer<?>, EntityDataSerializer<CargoSummary>> CARGO_SUMMARY_DATA =
        ENTITY_DATA.register("cargo_summary", () -> EntityDataSerializer.forValueType(CargoSummary.STREAM_CODEC));
    static final DeferredHolder<EntityDataSerializer<?>, EntityDataSerializer<List<String>>> CONTAINER_LABELS_DATA =
        ENTITY_DATA.register("container_labels", () -> EntityDataSerializer.forValueType(
            ByteBufCodecs.stringUtf8(80).apply(ByteBufCodecs.list(WellCargo.SLOTS))));
    static final DeferredHolder<EntityDataSerializer<?>, EntityDataSerializer<Optional<RailcarIdentity>>> RAILCAR_IDENTITY_DATA =
        ENTITY_DATA.register("railcar_identity",
            () -> EntityDataSerializer.forValueType(ByteBufCodecs.optional(RailcarIdentity.STREAM_CODEC)));

    static final Map<TrackGeometry.Kind, DeferredBlock<TrackBlock>> TRACK = new EnumMap<>(TrackGeometry.Kind.class);
    static final Map<TrackGeometry.Kind, DeferredItem<TrackItem>> TRACK_ITEMS = new EnumMap<>(TrackGeometry.Kind.class);
    static final DeferredItem<HelixBlueprint> ASCENDING_HELIX = ITEMS.registerItem(HelixBlueprint.UP,
        p -> new HelixBlueprint(p, false, false), p -> p.stacksTo(1));
    static final DeferredItem<HelixBlueprint> DESCENDING_HELIX = ITEMS.registerItem(HelixBlueprint.DOWN,
        p -> new HelixBlueprint(p, true, true), p -> p.stacksTo(1));
    static final DeferredItem<HelixBlueprint> CLOCKWISE_ASCENDING_HELIX = ITEMS.registerItem(HelixBlueprint.UP_CLOCKWISE,
        p -> new HelixBlueprint(p, false, true), p -> p.stacksTo(1));
    static final DeferredItem<HelixBlueprint> COUNTERCLOCKWISE_DESCENDING_HELIX = ITEMS.registerItem(HelixBlueprint.DOWN_COUNTERCLOCKWISE,
        p -> new HelixBlueprint(p, true, false), p -> p.stacksTo(1));
    static final Map<TrainVehicle.Kind, DeferredHolder<EntityType<?>, EntityType<TrainVehicle>>> VEHICLES =
        new EnumMap<>(TrainVehicle.Kind.class);
    static final Map<TrainVehicle.Kind, DeferredItem<VehicleItem>> VEHICLE_ITEMS = new EnumMap<>(TrainVehicle.Kind.class);
    static final DeferredHolder<EntityType<?>, EntityType<TreecuttersWorker>> TREECUTTERS_WORKER =
        ENTITIES.registerEntityType("treecutters_worker", TreecuttersWorker::new, MobCategory.MISC,
            builder -> builder.sized(0.6f, 1.95f).eyeHeight(1.62f).clientTrackingRange(10).noSave());
    static final DeferredHolder<EntityType<?>, EntityType<RailwayCrew>> CONDUCTOR =
        ENTITIES.registerEntityType("conductor", RailwayCrew::new, MobCategory.MISC,
            builder -> builder.sized(0.6f, 1.95f).eyeHeight(1.62f).clientTrackingRange(10).fireImmune());
    static final DeferredHolder<EntityType<?>, EntityType<SecurityGuard>> SECURITY_GUARD =
        ENTITIES.registerEntityType("security_guard", SecurityGuard::new, MobCategory.MISC,
            builder -> builder.sized(0.65f, 1.95f).eyeHeight(1.62f).clientTrackingRange(10).noSave());
    static final DeferredHolder<net.minecraft.world.level.block.entity.BlockEntityType<?>,
        net.minecraft.world.level.block.entity.BlockEntityType<SwitchPoints>> SWITCH_POINTS =
        BLOCK_ENTITIES.register("switch_points", () -> new net.minecraft.world.level.block.entity.BlockEntityType<>(
            SwitchPoints::new, TRACK.values().stream().map(DeferredBlock::get).filter(block -> block.kind.turnout())
                .toArray(net.minecraft.world.level.block.Block[]::new)));

    static final DeferredBlock<RailwayBlocks.Ballast> BALLAST =
        BLOCKS.registerBlock("ballast", RailwayBlocks.Ballast::new,
            p -> p.mapColor(MapColor.STONE).strength(0.5f, 0.7f).sound(BlockSoundSets.GRAVEL).noOcclusion().dynamicShape());
    static final DeferredBlock<Culvert> CULVERT = BLOCKS.registerBlock("culvert", Culvert::new,
        p -> p.mapColor(MapColor.STONE).strength(1.8f, 6).sound(BlockSoundSets.STONE).requiresCorrectToolForDrops().noOcclusion());
    static final DeferredBlock<CrossingDeck> CROSSING_FLAT = BLOCKS.registerBlock("crossing_flat",
        p -> new CrossingDeck(p, false), p -> p.mapColor(MapColor.STONE).strength(1.8f).sound(BlockSoundSets.STONE).noOcclusion().dynamicShape());
    static final DeferredBlock<CrossingDeck.Ramp> CROSSING_RAMP = BLOCKS.registerBlock("crossing_ramp", CrossingDeck.Ramp::new,
        p -> p.mapColor(MapColor.STONE).strength(1.8f).sound(BlockSoundSets.STONE).noOcclusion().dynamicShape());
    static final DeferredBlock<CrossingDeck.Ramp> SPRUCE_CROSSING_RAMP = BLOCKS.registerBlock("spruce_crossing_ramp",
        CrossingDeck.Ramp::new,
        p -> p.mapColor(MapColor.PODZOL).strength(2.0f, 3.0f).sound(BlockSoundSets.WOOD).noOcclusion().dynamicShape().ignitedByLava());
    static final DeferredBlock<CrossingGate> CROSSING_GATE = BLOCKS.registerBlock("crossing_gate", CrossingGate::new,
        p -> p.strength(2.5f).sound(BlockSoundSets.METAL).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CrossingGate.Warning>> CROSSING_GATE_ENTITY =
        BLOCK_ENTITIES.register("crossing_gate", () -> new BlockEntityType<>(CrossingGate.Warning::new, CROSSING_GATE.get()));
    static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> CROSSING_BELL = sound("crossing_bell");

    static final DeferredBlock<Turntable> TURNTABLE = BLOCKS.registerBlock("turntable", Turntable::new,
        p -> p.mapColor(MapColor.STONE).strength(3, 9).sound(BlockSoundSets.STONE).noOcclusion().dynamicShape()
            .pushReaction(PushReaction.IMMOVEABLE));
    static final DeferredItem<Turntable.Kit> TURNTABLE_KIT = ITEMS.registerItem("turntable",
        p -> new Turntable.Kit(TURNTABLE.get(), p.useBlockDescriptionPrefix()));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Turntable.Machine>> TURNTABLE_ENTITY =
        BLOCK_ENTITIES.register("turntable", () -> new BlockEntityType<>(Turntable.Machine::new, TURNTABLE.get()));
    static final DeferredBlock<ShippingContainer> CONTAINER_20 = BLOCKS.registerBlock("container_20",
        p -> new ShippingContainer(2, p), p -> p.strength(2).sound(BlockSoundSets.METAL).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
    static final DeferredBlock<ShippingContainer> CONTAINER_40 = BLOCKS.registerBlock("container_40",
        p -> new ShippingContainer(4, p), p -> p.strength(2).sound(BlockSoundSets.METAL).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
    static final DeferredItem<ShippingContainer.Kit> CONTAINER_20_ITEM = ITEMS.registerItem("container_20",
        p -> new ShippingContainer.Kit(CONTAINER_20.get(), p.useBlockDescriptionPrefix().stacksTo(1)));
    static final DeferredItem<ShippingContainer.Kit> CONTAINER_40_ITEM = ITEMS.registerItem("container_40",
        p -> new ShippingContainer.Kit(CONTAINER_40.get(), p.useBlockDescriptionPrefix().stacksTo(1)));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ShippingContainer.Hold>> SHIPPING_CONTAINER_ENTITY =
        BLOCK_ENTITIES.register("shipping_container", () -> new BlockEntityType<>(ShippingContainer.Hold::new,
            CONTAINER_20.get(), CONTAINER_40.get()));
    static final DeferredBlock<ContainerCrane> CONTAINER_CRANE = BLOCKS.registerBlock("container_crane", ContainerCrane::new,
        p -> p.strength(3).sound(BlockSoundSets.METAL).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
    static final DeferredItem<ContainerCrane.Kit> CONTAINER_CRANE_KIT = ITEMS.registerItem("container_crane",
        p -> new ContainerCrane.Kit(CONTAINER_CRANE.get(), p.useBlockDescriptionPrefix()));
    static final DeferredItem<ContainerCrane.Control> CRANE_CONTROL = ITEMS.registerItem("crane_control",
        ContainerCrane.Control::new, p -> p.stacksTo(1));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<ContainerCrane.Gantry>> CONTAINER_CRANE_ENTITY =
        BLOCK_ENTITIES.register("container_crane", () -> new BlockEntityType<>(ContainerCrane.Gantry::new, CONTAINER_CRANE.get()));
    static final DeferredBlock<DefectDetector> DEFECT_DETECTOR = BLOCKS.registerBlock("defect_detector", DefectDetector::new,
        p -> p.strength(2).sound(BlockSoundSets.METAL).noOcclusion());
    static final DeferredHolder<MenuType<?>, MenuType<DefectDetectorMenu>> DEFECT_DETECTOR_MENU =
        MENUS.register("defect_detector", () -> new MenuType<>(DefectDetectorMenu::new, FeatureFlags.DEFAULT_FLAGS));
    static final DeferredItem<DefectDetector.Kit> DEFECT_DETECTOR_KIT = ITEMS.registerItem("defect_detector",
        p -> new DefectDetector.Kit(DEFECT_DETECTOR.get(),
            EquipmentTypes.kit(p, TracksideEquipment.DEFECT_DETECTOR, EquipmentTypes.DEFAULT)));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DefectDetector.Sensors>> DEFECT_DETECTOR_ENTITY =
        BLOCK_ENTITIES.register("defect_detector", () -> new BlockEntityType<>(DefectDetector.Sensors::new, DEFECT_DETECTOR.get()));
    static final DeferredItem<Item> NETHER_BALLAST = ITEMS.registerSimpleItem("nether_ballast");
    static final DeferredBlock<Block> BORE_BULKHEAD = BLOCKS.registerBlock("bore_bulkhead", Block::new,
        p -> p.strength(2.0f, 6.0f).sound(BlockSoundSets.STONE).requiresCorrectToolForDrops()
            .overrideLootTable(net.minecraft.world.level.block.Blocks.COBBLESTONE.getLootTable()));
    static final DeferredItem<BallastBag> BALLAST_BAG = ITEMS.registerItem("ballast_bag", BallastBag::new,
        p -> p.stacksTo(1).component(BALLAST_BAG_PORTIONS.get(), TrackWork.BALLAST_PORTIONS));
    static final DeferredBlock<Block> PRESENT =
        BLOCKS.registerBlock("present", Block::new, p -> p.strength(0.3f).sound(BlockSoundSets.WOOL).noOcclusion());
    static final DeferredBlock<ChristmasTree> CHRISTMAS_TREE =
        BLOCKS.registerBlock("christmas_tree", ChristmasTree::new, p -> p.strength(0.4f).sound(BlockSoundSets.GRASS).noOcclusion()
            .pushReaction(net.minecraft.world.level.material.PushReaction.POPPED));
    static final DeferredBlock<HolidayDecoration> SLEIGH = BLOCKS.registerBlock("sleigh",
        p -> new HolidayDecoration(HolidayDecoration.Kind.SLEIGH, p), p -> p.strength(0.7f).sound(BlockSoundSets.WOOD).noOcclusion());
    static final DeferredBlock<HolidayDecoration> WREATH = BLOCKS.registerBlock("wreath",
        p -> new HolidayDecoration(HolidayDecoration.Kind.WREATH, p), p -> p.strength(0.25f).sound(BlockSoundSets.GRASS).noOcclusion()
            .noCollision().pushReaction(net.minecraft.world.level.material.PushReaction.POPPED));
    static final DeferredBlock<HolidayDecoration> WREATH_CRATE = BLOCKS.registerBlock("wreath_crate",
        p -> new HolidayDecoration(HolidayDecoration.Kind.WREATH_CRATE, p), p -> p.strength(0.6f).sound(BlockSoundSets.WOOD).noOcclusion());
    static final DeferredBlock<RailExtruder> RAIL_EXTRUDER = BLOCKS.registerBlock("rail_extruder", RailExtruder::new,
        p -> p.strength(3.5f).sound(BlockSoundSets.METAL).requiresCorrectToolForDrops());
    static final DeferredHolder<net.minecraft.world.level.block.entity.BlockEntityType<?>,
        net.minecraft.world.level.block.entity.BlockEntityType<RailExtruder.Machine>> RAIL_EXTRUDER_ENTITY =
        BLOCK_ENTITIES.register("rail_extruder", () -> new net.minecraft.world.level.block.entity.BlockEntityType<>(
            RailExtruder.Machine::new, RAIL_EXTRUDER.get()));
    static final DeferredHolder<MenuType<?>, MenuType<RailExtruderMenu>> RAIL_EXTRUDER_MENU =
        MENUS.register("rail_extruder", () -> new MenuType<>(RailExtruderMenu::new, FeatureFlags.DEFAULT_FLAGS));
    static final DeferredHolder<MenuType<?>, MenuType<BallastRegulatorMenu>> BALLAST_REGULATOR_MENU =
        MENUS.register("ballast_regulator", () -> new MenuType<>(BallastRegulatorMenu::new, FeatureFlags.DEFAULT_FLAGS));
    static final DeferredHolder<MenuType<?>, MenuType<ChestMenu>> CABOOSE_MENU =
        MENUS.register("caboose", () -> new MenuType<>(CabooseMenu::new, FeatureFlags.DEFAULT_FLAGS));
    static final DeferredHolder<MenuType<?>, MenuType<Rs3Menu>> RS3_MENU =
        MENUS.register("rs3", () -> new MenuType<>(Rs3Menu::new, FeatureFlags.DEFAULT_FLAGS));
    static final DeferredHolder<MenuType<?>, MenuType<BatteryShunterMenu>> BATTERY_SHUNTER_MENU =
        MENUS.register("battery_shunter", () -> new MenuType<>(BatteryShunterMenu::new, FeatureFlags.DEFAULT_FLAGS));
    static final DeferredHolder<MenuType<?>, MenuType<TankCarMenu>> TANK_CAR_MENU =
        MENUS.register("tank_car", () -> new MenuType<>(TankCarMenu::new, FeatureFlags.DEFAULT_FLAGS));
    static final DeferredHolder<MenuType<?>, MenuType<TenderMenu>> TENDER_MENU = MENUS.register("tender",
        () -> new MenuType<>((id, inventory) -> new TenderMenu(id, inventory, false), FeatureFlags.DEFAULT_FLAGS));
    static final DeferredHolder<MenuType<?>, MenuType<TenderMenu>> MODEL_60_TENDER_MENU = MENUS.register("model_60_tender",
        () -> new MenuType<>((id, inventory) -> new TenderMenu(id, inventory, true), FeatureFlags.DEFAULT_FLAGS));
    static final DeferredHolder<MenuType<?>, MenuType<RosterMenu>> ROSTER_MENU =
        MENUS.register("roster", () -> new MenuType<>(RosterMenu::new, FeatureFlags.DEFAULT_FLAGS));
    static final DeferredBlock<FuelGenerator> FUEL_GENERATOR = BLOCKS.registerBlock("fuel_generator", FuelGenerator::new,
        p -> p.strength(3.5f).sound(BlockSoundSets.METAL));
    static final DeferredItem<BatteryPack> BATTERY_PACK = ITEMS.registerItem("battery_pack", BatteryPack::new,
        p -> p.stacksTo(1).component(BATTERY_PACK_ENERGY.get(), 0));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<FuelGenerator.Machine>> FUEL_GENERATOR_ENTITY =
        BLOCK_ENTITIES.register("fuel_generator", () -> new BlockEntityType<>(FuelGenerator.Machine::new, FUEL_GENERATOR.get()));
    static final Map<CargoStation.Kind, DeferredBlock<CargoStation>> CARGO_STATIONS = new EnumMap<>(CargoStation.Kind.class);
    static final DeferredBlock<CargoStation.Track> CARGO_STATION_RAIL =
        BLOCKS.registerBlock("cargo_station_rail", CargoStation.Track::new, p -> p.strength(0.5f, 0.7f).noOcclusion()
            .pushReaction(net.minecraft.world.level.material.PushReaction.IMMOVEABLE));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<CargoStation.Machine>> CARGO_STATION_ENTITY =
        BLOCK_ENTITIES.register("cargo_station", () -> new BlockEntityType<>(CargoStation.Machine::new,
            CARGO_STATIONS.values().stream().map(DeferredBlock::get).toArray(Block[]::new)));
    static final DeferredHolder<MenuType<?>, MenuType<CargoStationMenu>> CARGO_STATION_MENU =
        MENUS.register("cargo_station", () -> new MenuType<>(CargoStationMenu::new, FeatureFlags.DEFAULT_FLAGS));
    static final DeferredHolder<MenuType<?>, MenuType<CargoStationMenu>> ROTARY_UNLOADER_MENU =
        MENUS.register("rotary_unloader", () -> new MenuType<>((id, inventory) -> new CargoStationMenu(id, inventory, CargoStationMenu.Layout.ROTARY),
            FeatureFlags.DEFAULT_FLAGS));
    static final DeferredHolder<MenuType<?>, MenuType<CargoStationMenu>> SIDE_CARGO_MENU =
        MENUS.register("side_cargo", () -> new MenuType<>((id, inventory) -> new CargoStationMenu(id, inventory, CargoStationMenu.Layout.CRATE),
            FeatureFlags.DEFAULT_FLAGS));
    static final DeferredBlock<SteamSupplyStation> WATER_TOWER = BLOCKS.registerBlock("water_tower",
        p -> new SteamSupplyStation(SteamSupplyStation.Kind.WATER_TOWER, p),
        p -> p.strength(2.5f).sound(BlockSoundSets.WOOD).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
    static final DeferredBlock<SteamSupplyStation> COAL_BUNKER = BLOCKS.registerBlock("coal_bunker",
        p -> new SteamSupplyStation(SteamSupplyStation.Kind.COAL_BUNKER, p),
        p -> p.strength(2.5f).sound(BlockSoundSets.WOOD).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<SteamSupplyStation.Machine>> STEAM_SUPPLY_ENTITY =
        BLOCK_ENTITIES.register("steam_supply_station", () -> new BlockEntityType<>(SteamSupplyStation.Machine::new,
            WATER_TOWER.get(), COAL_BUNKER.get()));
    static final DeferredHolder<MenuType<?>, MenuType<FuelGeneratorMenu>> FUEL_GENERATOR_MENU =
        MENUS.register("fuel_generator", () -> new MenuType<>(FuelGeneratorMenu::new, FeatureFlags.DEFAULT_FLAGS));
    static final DeferredBlock<TransformerBank> TRANSFORMER_BANK = BLOCKS.registerBlock("transformer_bank", TransformerBank::new,
        p -> p.strength(3.5f).sound(BlockSoundSets.METAL).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<TransformerBank.Bank>> TRANSFORMER_BANK_ENTITY =
        BLOCK_ENTITIES.register("transformer_bank", () -> new BlockEntityType<>(TransformerBank.Bank::new, TRANSFORMER_BANK.get()));
    static final DeferredBlock<TransmissionExtension> TRANSMISSION_EXTENSION =
        BLOCKS.registerBlock("transmission_extension", TransmissionExtension::new,
            p -> p.strength(2.5f).sound(BlockSoundSets.METAL).noOcclusion().pushReaction(PushReaction.IMMOVEABLE));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<TransmissionExtension.Tip>> TRANSMISSION_TIP =
        BLOCK_ENTITIES.register("transmission_tip", () -> new BlockEntityType<>(TransmissionExtension.Tip::new, TRANSMISSION_EXTENSION.get()));
    static final DeferredItem<TransmissionExtension.Kit> TRANSMISSION_KIT = ITEMS.registerItem("transmission_extension",
        p -> new TransmissionExtension.Kit(TRANSMISSION_EXTENSION.get(), p.useBlockDescriptionPrefix()));
    static final DeferredItem<Item> RAIL = ITEMS.registerSimpleItem("rail");
    static final DeferredItem<Item> TIE_BUNDLE = ITEMS.registerSimpleItem("tie_bundle");
    static final DeferredItem<Item> TRACK_SCRAP = ITEMS.registerSimpleItem("track_scrap");
    static final DeferredBlock<BridgeFlag> BRIDGE_FLAG = BLOCKS.registerBlock("bridge_flag", BridgeFlag::new,
        p -> p.strength(0.5f).sound(BlockSoundSets.WOOD).noCollision().noOcclusion());
    static final DeferredBlock<FlyoverFlag> FLYOVER_FLAG = BLOCKS.registerBlock("flyover_flag", FlyoverFlag::new,
        p -> p.strength(0.5f).sound(BlockSoundSets.WOOD).noCollision().noOcclusion());
    static final DeferredBlock<RailwayBlocks.Stand> STAND =
        BLOCKS.registerBlock("switch_stand", RailwayBlocks.Stand::new, p -> p.strength(1.5f).noOcclusion().noCollision());
    static final DeferredHolder<net.minecraft.world.level.block.entity.BlockEntityType<?>,
        net.minecraft.world.level.block.entity.BlockEntityType<SwitchStand>> SWITCH_STAND =
        BLOCK_ENTITIES.register("switch_stand", () -> new net.minecraft.world.level.block.entity.BlockEntityType<>(
            SwitchStand::new, STAND.get()));
    static final DeferredBlock<BufferStop> BUFFER_STOP =
        BLOCKS.registerBlock("buffer_stop", BufferStop::new, p -> p.strength(1.5f).noOcclusion());
    static final DeferredHolder<EntityType<?>, EntityType<BufferStop.Mounted>> MOUNTED_BUFFER =
        ENTITIES.registerEntityType("mounted_buffer", BufferStop.Mounted::new, MobCategory.MISC,
            builder -> builder.sized(0.84f, BufferStop.Mounted.HEIGHT).clientTrackingRange(8));
    static final DeferredItem<BufferStop.Item> BUFFER_ITEM = ITEMS.registerItem("buffer_stop",
        BufferStop.Item::new, p -> p.useBlockDescriptionPrefix());
    static final DeferredBlock<RailwayBlocks.Signal> SIGNAL =
        BLOCKS.registerBlock("signal", RailwayBlocks.Signal::new, p -> p.strength(1.5f).noOcclusion().noCollision());

    static final DeferredBlock<TrafficBoard> CTC_BOARD = BLOCKS.registerBlock("ctc_board", TrafficBoard::new,
        p -> p.strength(2).sound(BlockSoundSets.METAL).noOcclusion());
    static final DeferredBlock<SignalController> SIGNAL_CONTROLLER = BLOCKS.registerBlock("signal_controller", SignalController::new,
        p -> p.strength(2).sound(BlockSoundSets.METAL).isRedstoneConductor((state, level, pos) -> false));
    static final DeferredBlock<TracksideBoard> BLUE_SIGN = BLOCKS.registerBlock("blue_sign",
        p -> new TracksideBoard(TracksideBoard.Kind.BLUE, p), p -> p.strength(1).sound(BlockSoundSets.METAL).noOcclusion().noCollision());
    static final DeferredBlock<TracksideBoard> WHISTLE_BOARD = BLOCKS.registerBlock("whistle_board",
        p -> new TracksideBoard(TracksideBoard.Kind.WHISTLE, p), p -> p.strength(1).sound(BlockSoundSets.STONE).noOcclusion().noCollision());
    static final DeferredBlock<TrafficSignal> SEARCHLIGHT = signal("searchlight_signal", SignalType.SEARCHLIGHT);
    static final DeferredBlock<TrafficSignal> POSITION_SIGNAL = signal("color_position_signal", SignalType.POSITION_LIGHT);
    static final DeferredBlock<TrafficSignal> SIGNAL_KIT = signal("signal_kit", SignalType.SEMAPHORE);
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<DispatchLabel>> SIGNAL_LABEL =
        BLOCK_ENTITIES.register("signal_label", () -> new BlockEntityType<>(SignalDisplay::new,
            SEARCHLIGHT.get(), POSITION_SIGNAL.get(), SIGNAL_KIT.get()));

    private static DeferredBlock<TrafficSignal> signal(String name, Identifier type) {
        return BLOCKS.registerBlock(name, properties -> new TrafficSignal(type, properties),
            p -> p.strength(1.5f).noOcclusion().noCollision());
    }

    static final DeferredItem<TrafficTerminal> CTC_TERMINAL =
        ITEMS.registerItem("ctc_config_terminal", TrafficTerminal::new, p -> p.stacksTo(1));
    static final DeferredBlock<Decapost> DECAPOST = BLOCKS.registerBlock("decapost", Decapost::new,
        p -> p.strength(1).sound(BlockSoundSets.STONE).noCollision().noOcclusion());
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<Decapost.Marker>> DECAPOST_ENTITY =
        BLOCK_ENTITIES.register("decapost", () -> new BlockEntityType<>(Decapost.Marker::new, DECAPOST.get()));
    static final DeferredItem<TapeMeasure> TAPE_MEASURE = ITEMS.registerItem("tape_measure", TapeMeasure::new, p -> p.stacksTo(1));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<TapeMeasure.Anchor>> TAPE_ANCHOR =
        DATA_COMPONENTS.registerComponentType("tape_anchor", builder -> builder.persistent(TapeMeasure.Anchor.CODEC));
    static final DeferredItem<Timetable> TIMETABLE =
        ITEMS.registerItem("timetable", Timetable::new, p -> p.stacksTo(1));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<Timetable.Route>> TIMETABLE_ROUTE =
        DATA_COMPONENTS.registerComponentType("timetable", builder -> builder.persistent(Timetable.Route.CODEC));
    static final DeferredItem<FreightSchedule> FREIGHT_SCHEDULE =
        ITEMS.registerItem("freight_schedule", FreightSchedule::new, p -> p.stacksTo(1));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<FreightSchedule.Route>> FREIGHT_ROUTE =
        DATA_COMPONENTS.registerComponentType("freight_schedule", builder -> builder.persistent(FreightSchedule.Route.CODEC));
    static final DeferredHolder<DataComponentType<?>, DataComponentType<Timetable.Ticket>> DESTINATION_TICKET =
        DATA_COMPONENTS.registerComponentType("ticket_destination", builder -> builder.persistent(Timetable.Ticket.CODEC));

    static final DeferredBlock<SignalCabin> SIGNAL_CABIN =
        BLOCKS.registerBlock("signal_cabin", SignalCabin::new, p -> p.strength(2.5f).noOcclusion());
    static final DeferredBlock<StationFurniture> STATION_PLATFORM = BLOCKS.registerBlock("station_platform",
        p -> new StationFurniture(StationFurniture.Kind.PLATFORM, p),
        p -> p.mapColor(MapColor.COLOR_LIGHT_GRAY).strength(1.5f).sound(BlockSoundSets.STONE).noOcclusion());
    static final DeferredBlock<StationFurniture> STATION_PLATFORM_EDGE = BLOCKS.registerBlock("station_platform_edge",
        p -> new StationFurniture(StationFurniture.Kind.PLATFORM_EDGE, p),
        p -> p.mapColor(MapColor.COLOR_ORANGE).strength(1.5f).sound(BlockSoundSets.STONE).noOcclusion());
    static final DeferredBlock<StationFurniture> DARK_WOOD_PLATFORM = BLOCKS.registerBlock("dark_wood_station_platform",
        p -> new StationFurniture(StationFurniture.Kind.PLATFORM, p),
        p -> p.mapColor(MapColor.TERRACOTTA_RED).strength(1.5f).sound(BlockSoundSets.WOOD).noOcclusion());
    static final DeferredBlock<StationFurniture> DARK_WOOD_PLATFORM_EDGE = BLOCKS.registerBlock("dark_wood_station_platform_edge",
        p -> new StationFurniture(StationFurniture.Kind.PLATFORM_EDGE, p),
        p -> p.mapColor(MapColor.COLOR_ORANGE).strength(1.5f).sound(BlockSoundSets.WOOD).noOcclusion());
    static final DeferredBlock<StationFurniture> STONE_PLATFORM = BLOCKS.registerBlock("stone_station_platform",
        p -> new StationFurniture(StationFurniture.Kind.PLATFORM, p),
        p -> p.mapColor(MapColor.CLAY).strength(1.5f).sound(BlockSoundSets.STONE).noOcclusion());
    static final DeferredBlock<StationFurniture> STONE_PLATFORM_EDGE = BLOCKS.registerBlock("stone_station_platform_edge",
        p -> new StationFurniture(StationFurniture.Kind.PLATFORM_EDGE, p),
        p -> p.mapColor(MapColor.COLOR_ORANGE).strength(1.5f).sound(BlockSoundSets.STONE).noOcclusion());
    static final DeferredBlock<StationSign> STATION_SIGN = BLOCKS.registerBlock("station_sign", StationSign::new,
        p -> p.strength(1).noCollision().noOcclusion().pushReaction(PushReaction.POPPED));
    static final DeferredBlock<StationSign> INTERLOCKING_SIGN = BLOCKS.registerBlock("interlocking_sign", StationSign::new,
        p -> p.strength(1).noCollision().noOcclusion().pushReaction(PushReaction.POPPED));
    static final DeferredBlock<StationSign> TRACK_LOCATION_SIGN = BLOCKS.registerBlock("track_location_sign", StationSign::new,
        p -> p.strength(1).sound(BlockSoundSets.WOOD).noCollision().noOcclusion().pushReaction(PushReaction.POPPED));
    static final DeferredHolder<BlockEntityType<?>, BlockEntityType<StationSign.Board>> STATION_SIGN_ENTITY =
        BLOCK_ENTITIES.register("station_sign", () -> new BlockEntityType<>(StationSign.Board::new,
            STATION_SIGN.get(), INTERLOCKING_SIGN.get(), TRACK_LOCATION_SIGN.get()));
    static final DeferredBlock<StationFurniture> STATION_BENCH = BLOCKS.registerBlock("station_bench",
        p -> new StationFurniture(StationFurniture.Kind.BENCH, p), p -> p.strength(1.5f).sound(BlockSoundSets.WOOD).noOcclusion());
    static final DeferredHolder<EntityType<?>, EntityType<StationSeat>> STATION_SEAT =
        ENTITIES.registerEntityType("station_seat", StationSeat::new, MobCategory.MISC,
            builder -> builder.sized(0.1f, 0.1f).clientTrackingRange(6));
    static final DeferredBlock<StationLamp> STATION_LAMP = BLOCKS.registerBlock("station_lamp", StationLamp::new,
        p -> p.strength(1).sound(BlockSoundSets.LANTERN).noOcclusion().pushReaction(PushReaction.POPPED)
            .lightLevel(state -> state.getValue(StationLamp.PART) == StationGeometry.LAMP_PARTS - 1 ? 14 : 0));
    static final DeferredBlock<TicketBooth> TICKET_BOOTH = BLOCKS.registerBlock("ticket_booth", TicketBooth::new,
        p -> p.strength(1.5f).sound(BlockSoundSets.WOOD).noOcclusion().pushReaction(PushReaction.POPPED));
    static final DeferredItem<Item> PASSENGER_TICKET = ITEMS.registerSimpleItem("passenger_ticket");
    static final DeferredItem<Item> GOLDEN_TICKET = ITEMS.registerItem("golden_ticket", p ->
        new Item(p.stacksTo(1).rarity(net.minecraft.world.item.Rarity.UNCOMMON)));
    static final DeferredBlock<BridgeBlock> WOOD_TRESTLE = bridge("wood_trestle", BridgeBlock.Kind.TRESTLE,
        BlockSoundSets.WOOD, MapColor.WOOD);
    static final DeferredBlock<BridgeBlock> STEEL_GIRDER = bridge("steel_girder", BridgeBlock.Kind.GIRDER,
        BlockSoundSets.METAL, MapColor.METAL);
    static final DeferredBlock<WideGirder> WIDE_STEEL_GIRDER = BLOCKS.registerBlock("wide_steel_girder", WideGirder::new,
        p -> p.mapColor(MapColor.METAL).strength(2.5f).sound(BlockSoundSets.METAL).noOcclusion().dynamicShape()
            .pushReaction(net.minecraft.world.level.material.PushReaction.IMMOVEABLE));
    static final DeferredBlock<UnderdeckTruss> UNDERDECK_TRUSS = BLOCKS.registerBlock("underdeck_truss", UnderdeckTruss::new,
        p -> p.mapColor(MapColor.METAL).strength(2.5f).sound(BlockSoundSets.METAL).noOcclusion()
            .pushReaction(net.minecraft.world.level.material.PushReaction.IMMOVEABLE));
    static final DeferredBlock<BridgeBlock> STONE_ARCH = bridge("stone_arch", BridgeBlock.Kind.STONE,
        BlockSoundSets.STONE, MapColor.STONE);
    static final DeferredBlock<CatenaryTower> CATENARY_SINGLE = tower("catenary_single", CatenaryTower.Kind.SINGLE);
    static final DeferredBlock<CatenaryTower> CATENARY_DOUBLE = tower("catenary_double", CatenaryTower.Kind.DOUBLE);
    static final DeferredBlock<CatenaryTower> CATENARY_GANTRY = tower("catenary_gantry", CatenaryTower.Kind.GANTRY);
    static final DeferredHolder<net.minecraft.world.level.block.entity.BlockEntityType<?>,
        net.minecraft.world.level.block.entity.BlockEntityType<CatenaryTower.Anchor>> CATENARY_ANCHOR =
        BLOCK_ENTITIES.register("catenary_anchor", () -> new net.minecraft.world.level.block.entity.BlockEntityType<>(
            CatenaryTower.Anchor::new, CATENARY_SINGLE.get(), CATENARY_DOUBLE.get(), CATENARY_GANTRY.get()));
    static final DeferredItem<Item> DIESEL_BUCKET = ITEMS.registerSimpleItem("diesel_bucket",
        p -> p.stacksTo(1).craftRemainder(net.minecraft.world.item.Items.BUCKET));

    static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> WHISTLE = sound("steam_whistle");
    static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> HORN = sound("rs3_horn");
    static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> BELL = sound("train_bell");
    static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> CHUFF = sound("steam_chuff");
    static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> FROG_IMPACT = sound("wheel_frog");
    static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> SWITCH_HEEL_IMPACT = sound("wheel_switch");
    static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> WHEEL_RUMBLE = sound("wheel_rumble");
    static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> FLANGE_SQUEAL = sound("flange_squeal");
    static final DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> STATION_CHIME =
        SOUNDS.register("station_chime", () -> net.minecraft.sounds.SoundEvent.createFixedRangeEvent(
            net.minecraft.resources.Identifier.fromNamespaceAndPath(ID, "station_chime"), 28));

    private static DeferredBlock<BridgeBlock> bridge(String id, BridgeBlock.Kind kind, ResourceKey<BlockSoundSet> sound, MapColor color) {
        return BLOCKS.registerBlock(id, p -> new BridgeBlock(kind, p),
            p -> p.mapColor(color).strength(2.5f).sound(sound).noOcclusion().dynamicShape());
    }

    private static DeferredBlock<CatenaryTower> tower(String id, CatenaryTower.Kind kind) {
        return BLOCKS.registerBlock(id, p -> new CatenaryTower(kind, p),
            p -> p.strength(2).sound(BlockSoundSets.METAL).noOcclusion());
    }

    private static DeferredHolder<net.minecraft.sounds.SoundEvent, net.minecraft.sounds.SoundEvent> sound(String name) {
        var id = net.minecraft.resources.Identifier.fromNamespaceAndPath(ID, name);
        return SOUNDS.register(name, () -> net.minecraft.sounds.SoundEvent.createVariableRangeEvent(id));
    }

    static final DeferredItem<TrackBuilder> BUILDER =
        ITEMS.registerItem("track_builder", TrackBuilder::new, p -> p.stacksTo(1));
    static final DeferredItem<Item> RAILROAD_WATCH = ITEMS.registerSimpleItem("railroad_watch");
    static final DeferredItem<RosterItem> ROSTER = ITEMS.registerItem("roster", RosterItem::new, p -> p.stacksTo(1));
    static final DeferredItem<Item> COUPLER = ITEMS.registerSimpleItem("coupler", properties -> properties.stacksTo(1));

    static {
        ITEMS.registerSimpleBlockItem(BALLAST);
        ITEMS.registerSimpleBlockItem(CULVERT);
        ITEMS.registerSimpleBlockItem(PRESENT);
        ITEMS.registerItem("christmas_tree", p -> new ChristmasTree.Kit(CHRISTMAS_TREE.get(), p.useBlockDescriptionPrefix()));
        ITEMS.registerSimpleBlockItem(SLEIGH);
        ITEMS.registerSimpleBlockItem(WREATH);
        ITEMS.registerSimpleBlockItem(WREATH_CRATE);
        ITEMS.registerSimpleBlockItem(RAIL_EXTRUDER);
        ITEMS.registerSimpleBlockItem(FUEL_GENERATOR);
        ITEMS.registerItem("water_tower", p -> new SteamSupplyStation.Kit(WATER_TOWER.get(), p.useBlockDescriptionPrefix()));
        ITEMS.registerItem("coal_bunker", p -> new SteamSupplyStation.Kit(COAL_BUNKER.get(), p.useBlockDescriptionPrefix()));
        for (var kind : CargoStation.Kind.values()) {
            var block = BLOCKS.registerBlock(kind.id(), properties -> new CargoStation(kind, properties),
                properties -> properties.strength(3).sound(kind == CargoStation.Kind.WOOD_LOADING_DOCK ? BlockSoundSets.WOOD
                    : kind.dock() ? BlockSoundSets.STONE : BlockSoundSets.METAL).noOcclusion()
                    .pushReaction(net.minecraft.world.level.material.PushReaction.IMMOVEABLE));
            CARGO_STATIONS.put(kind, block);
            ITEMS.registerItem(kind.id(), properties -> new CargoStation.Kit(block.get(), properties.useBlockDescriptionPrefix()));
        }
        ITEMS.registerItem("transformer_bank", p -> new TransformerBank.Kit(TRANSFORMER_BANK.get(), p.useBlockDescriptionPrefix()));
        ITEMS.registerItem("wide_steel_girder", p -> new WideGirder.Kit(WIDE_STEEL_GIRDER.get(), p.useBlockDescriptionPrefix()));
        ITEMS.registerSimpleBlockItem(CROSSING_FLAT);
        ITEMS.registerSimpleBlockItem(CROSSING_RAMP);
        ITEMS.registerSimpleBlockItem(SPRUCE_CROSSING_RAMP);
        ITEMS.registerSimpleBlockItem(CROSSING_GATE);
        ITEMS.registerSimpleBlockItem(BRIDGE_FLAG);
        ITEMS.registerSimpleBlockItem(FLYOVER_FLAG);
        ITEMS.registerItem(STAND.getId().getPath(), p -> new net.minecraft.world.item.BlockItem(STAND.get(),
            EquipmentTypes.kit(p, TracksideEquipment.SWITCH_MOTOR, EquipmentTypes.DEFAULT)));
        ITEMS.registerSimpleBlockItem(CTC_BOARD);
        ITEMS.registerSimpleBlockItem(SIGNAL_CONTROLLER);
        ITEMS.registerSimpleBlockItem(BLUE_SIGN);
        ITEMS.registerSimpleBlockItem(WHISTLE_BOARD);
        for (var signal : List.of(SEARCHLIGHT, POSITION_SIGNAL, SIGNAL_KIT)) {
            ITEMS.registerItem(signal.getId().getPath(), p -> new net.minecraft.world.item.BlockItem(signal.get(),
                EquipmentTypes.kit(p, TracksideEquipment.SIGNAL, signal.get().defaultType)));
        }
        ITEMS.registerSimpleBlockItem(DECAPOST);
        ITEMS.registerSimpleBlockItem(SIGNAL);
        ITEMS.registerSimpleBlockItem(WOOD_TRESTLE);
        ITEMS.registerSimpleBlockItem(STONE_ARCH);
        ITEMS.registerItem("signal_cabin", p -> new net.minecraft.world.item.DoubleHighBlockItem(SIGNAL_CABIN.get(),
            p.useBlockDescriptionPrefix()));
        ITEMS.registerItem("ticket_booth", p -> new net.minecraft.world.item.DoubleHighBlockItem(TICKET_BOOTH.get(),
            p.useBlockDescriptionPrefix()));
        ITEMS.registerItem("station_lamp", p -> new StationLamp.Kit(STATION_LAMP.get(), p.useBlockDescriptionPrefix()));
        for (var block : java.util.List.of(STATION_PLATFORM, STATION_PLATFORM_EDGE, DARK_WOOD_PLATFORM, DARK_WOOD_PLATFORM_EDGE,
            STONE_PLATFORM, STONE_PLATFORM_EDGE, STATION_SIGN, INTERLOCKING_SIGN, TRACK_LOCATION_SIGN, STATION_BENCH)) {
            ITEMS.registerSimpleBlockItem(block);
        }
        for (var block : java.util.List.of(STEEL_GIRDER, CATENARY_SINGLE, CATENARY_DOUBLE, CATENARY_GANTRY)) {
            ITEMS.registerSimpleBlockItem(block);
        }
        for (TrackGeometry.Kind kind : TrackGeometry.Kind.values()) {
            TRACK.put(kind, BLOCKS.registerBlock(kind.id() + "_rail",
                p -> kind == TrackGeometry.Kind.SCISSORS_LONG ? new TrackBlock.LongScissors(kind, p)
                    : kind == TrackGeometry.Kind.SCISSORS_MEDIUM ? new TrackBlock.MediumScissors(kind, p)
                    : kind.parallelTurnout() || kind.compactTurnout() ? new TrackBlock.CompactableTurnout(kind, p)
                    : kind.turnout() ? new TrackBlock.Turnout(kind, p) : kind.crossing() ? new TrackBlock.Crossing(kind, p)
                    : kind.gradedCurve() ? new TrackBlock.RisingCurve(kind, p)
                    : TrackBlock.CrossingStraight.acceptsDeck(kind) ? new TrackBlock.CrossingStraight(kind, p.dynamicShape())
                    : new TrackBlock(kind, p),
                p -> {
                    p.strength(0.5f, 0.7f).noOcclusion().pushReaction(PushReaction.POPPED);
                    return TrackBlock.CrossingStraight.acceptsDeck(kind) ? p : p.noCollision();
                }));
            if (kind.hasKit()) {
                TRACK_ITEMS.put(kind, ITEMS.registerItem(kind.id() + "_rail", p -> new TrackItem(p, kind),
                    p -> p.stacksTo(kind.stackLimit())));
            }
        }
        ITEMS.addAlias(net.minecraft.resources.Identifier.fromNamespaceAndPath(ID, "diagonal_rail"),
            net.minecraft.resources.Identifier.fromNamespaceAndPath(ID, "straight_rail"));
        for (TrainVehicle.Kind kind : TrainVehicle.Kind.BUILT_INS) {
            VEHICLES.put(kind, ENTITIES.registerEntityType(kind.id(), (type, level) -> new TrainVehicle(type, level, kind),
                MobCategory.MISC, builder -> builder.sized(kind.width, kind.height).clientTrackingRange(10).updateInterval(1)));
            VEHICLE_ITEMS.put(kind, ITEMS.registerItem(kind.id(), p -> new VehicleItem(p, kind), p -> p.stacksTo(1)));
        }
        creativeTabs();
    }

    private static void creativeTabs() {
        tab("railway", TRACK_ITEMS.get(TrackGeometry.Kind.STRAIGHT))
            .displayItems((parameters, output) -> {
                if (ModList.get().isLoaded("modonomicon")) {
                    var book = JsonParser.parseString("""
                        {"id":"modonomicon:modonomicon","components":{"modonomicon:book_id":"trainmod:railway_handbook"}}
                        """);
                    ItemStack.CODEC.parse(parameters.holders().createSerializationContext(JsonOps.INSTANCE), book)
                        .resultOrPartial(LogUtils.getLogger()::warn).ifPresent(output::accept);
                }
                TrackGeometry.Kind.KITS.forEach(kind -> output.accept(TRACK_ITEMS.get(kind)));
                for (var item : List.<ItemLike>of(STAND, BUFFER_ITEM, TURNTABLE_KIT, STEEL_GIRDER, WIDE_STEEL_GIRDER, BRIDGE_FLAG, FLYOVER_FLAG,
                    CROSSING_FLAT, CROSSING_RAMP, SPRUCE_CROSSING_RAMP, CULVERT, BALLAST, NETHER_BALLAST, BALLAST_BAG, ASCENDING_HELIX,
                    CLOCKWISE_ASCENDING_HELIX, DESCENDING_HELIX, COUNTERCLOCKWISE_DESCENDING_HELIX,
                    RAIL_EXTRUDER, RAIL, TIE_BUNDLE, TRACK_SCRAP)) output.accept(item);
                EquipmentTypes.addVariants(TracksideEquipment.SWITCH_MOTOR, STAND.get().asItem(), parameters.holders(), output);
            });
        tab("rolling_stock", VEHICLE_ITEMS.get(LOCOMOTIVE), "railway")
            .displayItems((parameters, output) -> {
                for (var kind : List.of(LOCOMOTIVE, STEAM_LOCOMOTIVE, TENDER, MODEL_60, MODEL_60_TENDER,
                    PRR_P5A, ELECTRIC_SHUNTER, BATTERY_SHUNTER, TROLLEY, OPEN_PASSENGER_CAR, SLEEPING_CAR, SECURITY_CAR, N6B_CABOOSE,
                    FLATCAR, LONG_FLATCAR, GONDOLA, BOXCAR, TANK_CAR, WELL_CAR,
                    TUNNEL_BORE, BALLAST_CAR, BALLAST_CRUSHER, BRIDGE_CAR, CATENARY_CAR, TREECUTTERS_PASSENGER_CAR)) {
                    output.accept(VEHICLE_ITEMS.get(kind));
                }
                output.accept(COUPLER);
                output.accept(ROSTER);
            });
        tab("signals", SEARCHLIGHT, "rolling_stock").displayItems((parameters, output) -> {
            output.accept(SEARCHLIGHT);
            output.accept(POSITION_SIGNAL);
            output.accept(SIGNAL_KIT);
            parameters.holders().lookup(SignalType.REGISTRY).ifPresent(registry -> registry.listElements()
                .filter(entry -> {
                    var id = entry.key().identifier();
                    return !id.equals(SignalType.SEARCHLIGHT) && !id.equals(SignalType.POSITION_LIGHT)
                        && !id.equals(SignalType.SEMAPHORE);
                })
                .forEach(entry -> output.accept(TrafficSignal.stack(entry.key().identifier(), entry.value()))));
            for (var item : List.<ItemLike>of(SIGNAL_CABIN, CROSSING_GATE, DEFECT_DETECTOR_KIT, BLUE_SIGN, WHISTLE_BOARD,
                INTERLOCKING_SIGN, TRACK_LOCATION_SIGN, CTC_BOARD, SIGNAL_CONTROLLER, CTC_TERMINAL, DECAPOST, TAPE_MEASURE)) output.accept(item);
            EquipmentTypes.addVariants(TracksideEquipment.DEFECT_DETECTOR, DEFECT_DETECTOR_KIT.get(), parameters.holders(), output);
        });
        tab("power", BATTERY_PACK, "signals").displayItems((parameters, output) -> {
            for (var item : List.<ItemLike>of(CATENARY_SINGLE, CATENARY_DOUBLE, CATENARY_GANTRY, TRANSMISSION_KIT,
                TRANSFORMER_BANK, FUEL_GENERATOR, BATTERY_PACK, WATER_TOWER, COAL_BUNKER)) output.accept(item);
            if (parameters.holders().lookupOrThrow(Registries.ITEM).get(VehicleFuel.EXTERNAL_DIESEL)
                .map(net.minecraft.core.HolderSet::size).orElse(0) == 0) output.accept(DIESEL_BUCKET);
        });
        tab("stations", PASSENGER_TICKET, "power").displayItems((parameters, output) -> {
            for (var item : List.<ItemLike>of(STATION_PLATFORM, STATION_PLATFORM_EDGE, DARK_WOOD_PLATFORM, DARK_WOOD_PLATFORM_EDGE,
                STONE_PLATFORM, STONE_PLATFORM_EDGE, STATION_SIGN, STATION_BENCH, STATION_LAMP, TICKET_BOOTH,
                PASSENGER_TICKET, GOLDEN_TICKET, TIMETABLE, FREIGHT_SCHEDULE, RAILROAD_WATCH)) output.accept(item);
            CARGO_STATIONS.values().forEach(output::accept);
            for (var item : List.of(CONTAINER_20_ITEM, CONTAINER_40_ITEM, CONTAINER_CRANE_KIT, CRANE_CONTROL)) output.accept(item);
        });
        populatedTab("decorations", WREATH, "stations", CHRISTMAS_TREE, PRESENT, SLEIGH, WREATH, WREATH_CRATE);
    }

    private static void populatedTab(String id, ItemLike icon, String previous, ItemLike... items) {
        tab(id, icon, previous).displayItems((parameters, output) -> {
            for (var item : items) output.accept(item);
        });
    }

    private static CreativeModeTab.Builder tab(String id, ItemLike icon, String... previous) {
        var builder = CreativeModeTab.builder().title(Component.translatable("itemGroup.trainmod." + id))
            .icon(() -> new ItemStack(icon));
        for (var name : previous) builder.withTabsBefore(Identifier.fromNamespaceAndPath(ID, name));
        TABS.register(id, builder::build);
        return builder;
    }

    public Trainmod(IEventBus bus, ModContainer mod) {
        bus.addListener(SignalType::register);
        bus.addListener(EquipmentTypes::register);
        mod.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        mod.registerConfig(ModConfig.Type.SYNCED, ServerConfig.SPEC);
        bus.addListener(RailroadPreferences::register);
        bus.addListener(RosterMenu::register);
        bus.addListener(DefectDetectorMenu.Rename::register);
        bus.addListener(DefectDetectorMenu::register);
        bus.addListener(DetectorAnnouncement::register);
        NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, RosterData::vehicleJoined);
        NeoForge.EVENT_BUS.addListener(RosterImport::importWorld);
        bus.addListener(TrainControls::register);
        bus.addListener(BoreTickets::register);
        NeoForge.EVENT_BUS.addListener(BoreDrive::clearFallingBlocks);
        bus.addListener(TrolleyTickets::register);
        TrafficBoardSurvey.register(bus);
        NeoForge.EVENT_BUS.addListener(CtcWebServer::started);
        NeoForge.EVENT_BUS.addListener(CtcWebServer::stopping);
        NeoForge.EVENT_BUS.addListener(CtcWebServer::stopped);
        bus.addListener(RailwayConsole::register);
        NeoForge.EVENT_BUS.addListener(RailwayConsole::loggedOut);
        NeoForge.EVENT_BUS.addListener(TrainVehicle::interactWithTrolleyDriver);
        NeoForge.EVENT_BUS.addListener(TrainVehicle::boardOnAttack);
        NeoForge.EVENT_BUS.addListener(SleepingBerths::continueSleeping);
        NeoForge.EVENT_BUS.addListener(SleepingBerths::wake);
        NeoForge.EVENT_BUS.addListener(SecurityCrew::protectFriendlies);
        bus.addListener(RailExtruder::registerCapabilities);
        bus.addListener(FuelGenerator::registerCapabilities);
        bus.addListener(CargoStation::registerCapabilities);
        bus.addListener(CargoStationMenu::register);
        bus.addListener(SteamSupplyStation::registerCapabilities);
        bus.addListener(BatteryPack::registerCapabilities);
        bus.addListener(TransformerBank::registerCapabilities);
        bus.addListener(CatenaryOverlay::register);
        bus.addListener((net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent event) -> {
            event.put(TREECUTTERS_WORKER.get(), TreecuttersWorker.workerAttributes().build());
            event.put(CONDUCTOR.get(), RailwayCrew.createAttributes().build());
            event.put(SECURITY_GUARD.get(), SecurityGuard.guardAttributes().build());
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent event) -> {
            if (event.getNewAboutToBeSetTarget() instanceof RailwayCrew crew && !(crew instanceof SecurityGuard)) {
                event.setCanceled(true);
            }
        });
        SOUNDS.register(bus);
        BLOCKS.register(bus);
        ITEMS.register(bus);
        ENTITIES.register(bus);
        BLOCK_ENTITIES.register(bus);
        MENUS.register(bus);
        DATA_COMPONENTS.register(bus);
        ENTITY_DATA.register(bus);
        var recipes = DeferredRegister.create(Registries.RECIPE_SERIALIZER, ID);
        recipes.register("diesel", () -> DieselRecipe.SERIALIZER);
        recipes.register("recycle_track", () -> TrackRecyclingRecipe.SERIALIZER);
        recipes.register(bus);
        TABS.register(bus);
    }
}
