package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

final class IntermodalGameTest {
    private IntermodalGameTest() {}

    static void run(GameTestHelper test) {
        var level = test.getLevel();
        var track = test.absolutePos(new BlockPos(12, 12, 12));
        for (var ground : BlockPos.betweenClosed(track.offset(-4, -1, -6), track.offset(4, -1, 7))) {
            level.setBlockAndUpdate(ground, Blocks.STONE.defaultBlockState());
        }
        for (int z = -6; z <= 7; z++) RailwayGameTests.straight(level, track.south(z), 0);
        var player = test.makeMockServerPlayerInLevel();
        player.setYRot(0);
        player.setPos(Vec3.atBottomCenterOf(track.east(4)));

        var cranePos = track.east(3);
        var craneKit = new ItemStack(Trainmod.CONTAINER_CRANE_KIT.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, craneKit);
        test.assertTrue(craneKit.useOn(click(player, cranePos.below())).consumesAction(), "The crane kit spans the track");
        var gantry = (ContainerCrane.Gantry) level.getBlockEntity(cranePos);
        test.assertTrue(gantry != null && level.getBlockState(track.above(ContainerCrane.HEIGHT)).is(Trainmod.CONTAINER_CRANE.get()),
            "The crane has an overhead beam");

        var source = track.east(2).north(2);
        var twenty = Trainmod.CONTAINER_20.get();
        var containerKit = new ItemStack(Trainmod.CONTAINER_40_ITEM.get());
        var label = Component.literal("West Yard Produce");
        containerKit.set(DataComponents.CUSTOM_NAME, label);
        player.setItemInHand(InteractionHand.MAIN_HAND, containerKit);
        test.assertTrue(containerKit.useOn(click(player, source.below())).consumesAction(), "A player can place the 40-foot container on the ground");
        var storage = ShippingContainer.at(level, source.south(3));
        test.assertTrue(storage != null && storage.getContainerSize() == 54 && label.equals(storage.getCustomName()),
            "All four blocks share one named cargo chest");
        storage.setItem(53, new ItemStack(Items.DIAMOND, 13));
        var tail = source.south(3);
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        use(player, tail);
        test.assertTrue(player.containerMenu.getType() == MenuType.GENERIC_9x6
            && player.containerMenu.getSlot(53).getItem().getCount() == 13, "The grounded container opens like a chest");
        player.closeContainer();

        var car = RailwayGameTests.vehicle(level, TrainVehicle.Kind.WELL_CAR, track);
        var control = new ItemStack(Trainmod.CRANE_CONTROL.get());
        player.setItemInHand(InteractionHand.MAIN_HAND, control);
        test.assertTrue(use(player, cranePos).consumesAction(), "Use the control on the crane to link it");
        test.runAfterDelay(4, () -> {
            var obstructed = source.south().above(2);
            level.setBlockAndUpdate(obstructed, Blocks.STONE.defaultBlockState());
            test.assertTrue(!use(player, tail).consumesAction() && ShippingContainer.at(level, tail) == storage,
                "The crane refuses to lift through a ceiling");
            level.removeBlock(obstructed, false);
            test.assertTrue(use(player, tail).consumesAction() && gantry.displayedLength() == 4
                && gantry.displayedLabel().equals(label.getString())
                && level.getBlockState(source).isAir() && level.getBlockState(tail).isAir(), "The crane lifts the entire named container");
            test.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(source).inflate(5)).isEmpty(),
                "The lift preserves the cargo inside the container without dropping loose items");
            car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.5, 0.5, 1));
            test.assertTrue(car.containerAt(0) != null && car.containerAt(1) != null && gantry.displayedLength() == 0
                && car.containerLabels().getFirst().equals(label.getString()),
                "One 40-footer fills the entire lower tier");

            for (int index = 0; index < 2; index++) {
                var shortRoot = track.west(2).north(2 - 2 * index);
                test.assertTrue(twenty.place(level, player, shortRoot, Direction.SOUTH, new ItemStack(twenty)),
                    "Stage a 20-foot container next to the well car");
                test.assertTrue(use(player, shortRoot).consumesAction(), "The crane lifts a short container");
                car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.5, 1.4, index == 0 ? 1 : -1));
            }
            test.assertTrue(WellCargo.loads(car.containerLayout()).size() == 3 && car.stockHeight() > 2.2
                && car.getBoundingBox().getYsize() > 2.2, "Two 20-footers share the taller upper tier");
            var lower = VehicleHitboxes.pick(car, new Vec3(2, 1.8, -1), new Vec3(0, 1.8, -1));
            test.assertTrue(lower != null && lower.component() == null, "The upper container has a targetable body hitbox");
            level.setBlockAndUpdate(track.above(2), Blocks.STONE.defaultBlockState());
            test.assertTrue(!car.canMoveTo(level, car.cursor(), java.util.Set.of()),
                "The double stack cannot move under a low ceiling");
            level.removeBlock(track.above(2), false);
            car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.5, 0.5, 1));
            test.assertTrue(gantry.displayedLength() == 0, "The crane cannot remove a lower container supporting the upper tier");
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.5, 0.8, 0));
            test.assertTrue(player.containerMenu == player.inventoryMenu, "A player cannot open container storage on the car");
            player.setItemInHand(InteractionHand.MAIN_HAND, control);

            for (int index = 0; index < 2; index++) {
                car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.5, 1.8, index == 0 ? 1 : -1));
                var shortRoot = track.west(2).north(2 - 2 * index);
                test.assertTrue(gantry.displayedLength() == 2 && use(player, shortRoot.below()).consumesAction(),
                    "The crane can lower each upper container back onto the ground");
            }
            car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.5, 0.8, 1));
            test.assertTrue(gantry.displayedLength() == 4 && use(player, source.below()).consumesAction(),
                "The freed lower container can be put back on the ground");
            var delivered = ShippingContainer.at(level, tail);
            test.assertTrue(delivered != null && delivered.getItem(53).is(Items.DIAMOND) && delivered.getItem(53).getCount() == 13
                && label.equals(delivered.getCustomName()), "The container keeps its inventory and label through the trip");
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_PICKAXE));
            test.assertTrue(player.gameMode.destroyBlock(tail), "A player can dismantle the container from an end block");
            var drops = level.getEntitiesOfClass(ItemEntity.class, new AABB(source).minmax(new AABB(tail)).inflate(2));
            test.assertTrue(drops.size() == 1 && drops.getFirst().getItem().is(Trainmod.CONTAINER_40_ITEM.get()),
                "Mining drops one packed container");
            var packed = drops.getFirst().getItem().copy();
            player.setItemInHand(InteractionHand.MAIN_HAND, packed);
            test.assertTrue(use(player, source.below()).consumesAction(), "The packed container can be placed again");
            var replaced = ShippingContainer.at(level, tail);
            test.assertTrue(replaced != null && label.equals(replaced.getCustomName())
                && replaced.getItem(53).is(Items.DIAMOND) && replaced.getItem(53).getCount() == 13,
                "Player pickup and placement preserve the inventory and the label");
            test.assertTrue(car.containerLayout() == 0 && car.stockHeight() < 1, "The empty car returns to its low clearance height");
            var alternative = new WellCargo();
            var longContainer = new ItemStack(Trainmod.CONTAINER_40_ITEM.get());
            var shortContainer = new ItemStack(Trainmod.CONTAINER_20_ITEM.get());
            test.assertTrue(alternative.insert(0, shortContainer) && !alternative.insert(2, longContainer)
                && alternative.insert(1, shortContainer) && alternative.insert(3, longContainer),
                "A long upper container fits across a complete pair of short lower containers");

            test.succeed();
        });
    }

    private static net.minecraft.world.InteractionResult use(ServerPlayer player, BlockPos pos) {
        return player.gameMode.useItemOn(player, player.level(), player.getMainHandItem(), InteractionHand.MAIN_HAND, hit(pos));
    }

    private static UseOnContext click(ServerPlayer player, BlockPos pos) {
        return new UseOnContext(player, InteractionHand.MAIN_HAND, hit(pos));
    }

    private static BlockHitResult hit(BlockPos pos) {
        return new BlockHitResult(Vec3.atCenterOf(pos).add(0, 0.5, 0), Direction.UP, pos, false);
    }
}
