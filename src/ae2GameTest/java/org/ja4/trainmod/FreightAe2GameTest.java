package org.ja4.trainmod;

import appeng.api.config.Actionable;
import appeng.api.networking.security.IActionSource;
import appeng.api.parts.PartHelper;
import appeng.api.stacks.AEFluidKey;
import appeng.api.stacks.AEKeyType;
import appeng.api.stacks.GenericStack;
import appeng.api.util.AEColor;
import appeng.blockentity.storage.DriveBlockEntity;
import appeng.core.definitions.AEBlocks;
import appeng.core.definitions.AEItems;
import appeng.core.definitions.AEParts;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

@EventBusSubscriber(modid = Trainmod.ID)
final class FreightAe2GameTest {
    private static final Identifier ID = Identifier.fromNamespaceAndPath(Trainmod.ID, "freight_schedule_ae2");

    @SubscribeEvent
    static void registerFunction(RegisterEvent event) {
        event.register(Registries.TEST_FUNCTION, ID, () -> FreightAe2GameTest::shuttle);
    }

    @SubscribeEvent
    static void registerTest(RegisterGameTestsEvent event) {
        var environment = event.registerEnvironment(ID);
        var plot = Identifier.fromNamespaceAndPath(Trainmod.ID, "verification_plot");
        event.registerTest(ID, new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, ID),
            new TestData<>(environment, plot, 2400, 1, true)));
    }

    private static void shuttle(GameTestHelper test) {
        var level = test.getLevel();
        var root = test.absolutePos(new BlockPos(9, 110, 4));
        FreightScheduleGameTest.ballastedLine(test, root, 45);
        var player = test.makeMockServerPlayerInLevel();
        var primary = root.south(21);
        var alternate = root.south(31);
        var delivery = root.south(7);
        var loader = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.FLUID_LOADER).get();
        var unloader = Trainmod.CARGO_STATIONS.get(CargoStation.Kind.FLUID_UNLOADER).get();
        test.assertTrue(loader.place(level, player, primary, Direction.SOUTH)
            && loader.place(level, player, alternate, Direction.SOUTH)
            && unloader.place(level, player, delivery, Direction.SOUTH), "Install the fluid loader and receiver tracks");

        var request = primary.west(2);
        network(level, request, player, false);
        var emitter = PartHelper.setPart(level, request, Direction.EAST, player, AEParts.LEVEL_EMITTER.get());
        emitter.setReportingValue(0);

        var supply = alternate.west(2);
        var source = network(level, supply, player, true);
        var exportBus = PartHelper.setPart(level, supply, Direction.EAST, player, AEParts.EXPORT_BUS.get());
        var water = AEFluidKey.of(Fluids.WATER);
        exportBus.getConfig().setStack(0, new GenericStack(water, 1));
        var receiver = delivery.west(2);
        var sink = network(level, receiver, player, true);
        var importBus = PartHelper.setPart(level, receiver, Direction.EAST, player, AEParts.IMPORT_BUS.get());
        importBus.getKeyTypeSelection().setEnabled(AEKeyType.fluids(), true);
        importBus.getConfig().setStack(0, new GenericStack(water, 1));
        for (int slot = 0; slot < 4; slot++) {
            exportBus.getUpgrades().setItemDirect(slot, AEItems.SPEED_CARD.stack());
            importBus.getUpgrades().setItemDirect(slot, AEItems.SPEED_CARD.stack());
        }
        var receiverTank = (CargoStation.Machine) level.getBlockEntity(delivery.west());

        var engine = RailwayGameTests.vehicle(level, TrainVehicle.Kind.LOCOMOTIVE, root.south(14));
        var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TANK_CAR, root.south(10));
        RailwayAdditionsGameTest.couple(player, engine, -1, car, 1);
        test.assertTrue(engine.trailingConsist(level).equals(List.of(car)), "Attach the tank car");
        engine.supplies.setItem(0, new ItemStack(Trainmod.DIESEL_BUCKET.get()));
        var pickup = new FreightSchedule.Step(true, false, FreightSchedule.Wait.FULL, 0, false,
            List.of(new FreightSchedule.Site(primary.west(), Optional.empty(), true),
                new FreightSchedule.Site(alternate.west(), Optional.empty(), false)));
        var dropoff = new FreightSchedule.Step(false, false, FreightSchedule.Wait.EMPTY, 0, false,
            List.of(new FreightSchedule.Site(delivery.west(), Optional.empty(), false)));
        engine.installService(new FreightSchedule.Route(level.dimension().identifier(), "AE2 water delivery", false, List.of(pickup, dropoff)));

        test.runAtTickTime(45, () -> {
            var inventory = source.getMainNode().getGrid().getStorageService().getInventory();
            test.assertTrue(inventory.insert(water, CargoStation.CAR_TANK_CAPACITY, Actionable.MODULATE, IActionSource.empty())
                == CargoStation.CAR_TANK_CAPACITY, "The source AE2 network stores the shipment");
            test.assertTrue(level.hasNeighborSignal(primary.west()), "The AE2 emitter requests a visit at the primary berth");
            engine.toggleTrolley(level, player);
            level.getServer().getPlayerList().remove(player);
        });
        boolean[] withdrew = {false};
        test.onEachTick(() -> {
            if (!withdrew[0] && engine.trafficSpeed() > 0.05) {
                test.assertTrue(engine.trafficDestinationLabel(level).endsWith(primary.west().toShortString()),
                    "The train first selects the powered AE2 request");
                emitter.setReportingValue(1);
                withdrew[0] = true;
            }
        });
        test.succeedWhen(() -> {
            var grid = sink.getMainNode().getGrid();
            long stored = grid == null ? 0 : grid.getStorageService().getInventory().getAvailableStacks().get(water);
            test.assertTrue(withdrew[0] && !level.hasNeighborSignal(primary.west()) && !engine.trolleyRunning()
                && stored == CargoStation.CAR_TANK_CAPACITY,
                "The AE2 network receives the shipment. Network " + stored + ", car " + car.tank.getAmountAsInt(0)
                + ", receiver " + receiverTank.fluid.getAmountAsInt(0) + ", import bus online " + importBus.isActive()
                + ". " + engine.trolleyDriverStatus());
            engine.discard();
            car.discard();
        });
    }

    private static DriveBlockEntity network(ServerLevel level, BlockPos cable, Player player, boolean storeFluid) {
        PartHelper.setPart(level, cable, null, player, AEParts.GLASS_CABLE.item(AEColor.TRANSPARENT));
        level.setBlockAndUpdate(cable.west(), AEBlocks.CREATIVE_ENERGY_CELL.block().defaultBlockState());
        if (!storeFluid) return null;
        level.setBlockAndUpdate(cable.north(), AEBlocks.DRIVE.block().defaultBlockState());
        var drive = (DriveBlockEntity) level.getBlockEntity(cable.north());
        drive.getInternalInventory().setItemDirect(0, AEItems.FLUID_CELL_16K.stack());
        return drive;
    }
}
