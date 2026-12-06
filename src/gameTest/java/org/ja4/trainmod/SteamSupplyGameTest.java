package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.loot.BuiltInLootTables;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.LootTable;
import net.minecraft.world.level.storage.loot.parameters.LootContextParamSets;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.transfer.fluid.FluidResource;
import net.neoforged.neoforge.transfer.item.ItemResource;
import net.neoforged.neoforge.transfer.transaction.Transaction;

final class SteamSupplyGameTest {
    private SteamSupplyGameTest() {}

    static void serviceTender(GameTestHelper test) {
        var level = test.getLevel();
        var rail = test.absolutePos(new BlockPos(8, 34, 8));
        for (int offset = -4; offset <= 4; offset++) RailwayGameTests.straight(level, rail.south(offset), 0);
        var waterBase = rail.west(3);
        var coalBase = rail.east(3);
        for (var base : new BlockPos[]{waterBase, coalBase}) {
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
                level.setBlockAndUpdate(base.offset(x, -1, z), Blocks.STONE.defaultBlockState());
            }
        }
        var player = test.makeMockServerPlayerInLevel();
        player.setPos(rail.getX() + .5, rail.getY(), rail.getZ() + 3);
        place(test, player, waterBase, Direction.EAST, Trainmod.WATER_TOWER.get());
        place(test, player, coalBase, Direction.WEST, Trainmod.COAL_BUNKER.get());
        var tankCore = waterBase.above(3);
        test.assertTrue(level.getBlockState(waterBase).isAir() && level.getBlockState(tankCore.above(2)).is(Trainmod.WATER_TOWER.get())
            && level.getBlockState(waterBase.north().west()).is(Trainmod.WATER_TOWER.get()), "The banded tank sits on three-block wooden stilts");
        var water = level.getCapability(Capabilities.Fluid.BLOCK, tankCore.east(), Direction.EAST);
        var coal = level.getCapability(Capabilities.Item.BLOCK, coalBase, Direction.UP);
        test.assertTrue(water != null && coal != null && coal.size() == 108, "Station storage offers 108 coal slots and a water port");
        var resource = FluidResource.of(Fluids.WATER);
        try (var transaction = Transaction.openRoot()) {
            test.assertTrue(water.insert(0, FluidResource.of(Fluids.LAVA), 1000, transaction) == 0
                && water.insert(0, resource, 50_000, transaction) == 32_000, "The tower accepts 32 buckets of water");
            test.assertTrue(coal.insert(0, ItemResource.of(Items.IRON_INGOT), 8, transaction) == 0
                && coal.insert(0, ItemResource.of(Items.COAL), 64, transaction) == 64, "The bunker accepts coal");
            transaction.commit();
        }
        var tender = RailwayGameTests.vehicle(level, TrainVehicle.Kind.TENDER, rail);
        test.succeedWhen(() -> {
            var stock = tender.tenderStock();
            test.assertTrue(stock != null && stock.waterTenths() >= 10 && stock.coalCount() == 64,
                "The tower swings into position and both stations replenish the stopped tender");
            test.assertTrue(water.getAmountAsLong(0) <= 31_000 && coal.getAmountAsLong(0) == 0, "Servicing consumes the station's supplies");
            level.getServer().getPlayerList().remove(player);
            tender.discard();
        });
    }

    private static void place(GameTestHelper test, ServerPlayer player, BlockPos pos, Direction facing, Block block) {
        player.setYRot(facing.getOpposite().toYRot());
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(block));
        var support = pos.below();
        var hit = new BlockHitResult(Vec3.atCenterOf(support).add(0, .5, 0), Direction.UP, support, false);
        test.assertTrue(player.getMainHandItem().useOn(new UseOnContext(player, InteractionHand.MAIN_HAND, hit)).consumesAction(),
            "The complete station kit places");
    }

    static void chestTrinkets(GameTestHelper test) {
        var level = test.getLevel();
        var params = new LootParams.Builder(level).withParameter(LootContextParams.ORIGIN, Vec3.ZERO)
            .create(LootContextParamSets.CHEST);
        var tables = level.getServer().reloadableRegistries();
        for (ResourceKey<LootTable> key : java.util.List.of(BuiltInLootTables.SIMPLE_DUNGEON, BuiltInLootTables.VILLAGE_TOOLSMITH,
                                                          BuiltInLootTables.DESERT_PYRAMID)) {
            var table = tables.getLootTable(key);
            long count = java.util.stream.LongStream.rangeClosed(1, 200).filter(seed -> table.getRandomItems(params, seed)
                .stream().anyMatch(item -> item.is(Trainmod.RAIL.get()) || item.is(Trainmod.RAILROAD_WATCH.get())
                    || item.is(Trainmod.COUPLER.get()))).count();
            test.assertTrue(key.equals(BuiltInLootTables.DESERT_PYRAMID) ? count == 0 : count > 0 && count < 40,
                "Railroad trinkets appear occasionally and only in the selected chests: " + key + " had " + count);
        }
        test.succeed();
    }
}
