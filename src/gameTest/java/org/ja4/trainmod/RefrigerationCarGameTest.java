package org.ja4.trainmod;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.ja4.refrigerationcar.RefrigerationCar;
import org.ja4.trainmod.api.RailcarBehavior;

final class RefrigerationCarGameTest {
    static void run(GameTestHelper test) {
        var level = test.getLevel();
        var rail = test.absolutePos(new BlockPos(10, 2, 10));
        for (int offset = -3; offset <= 3; offset++) RailwayGameTests.straight(level, rail.south(offset), 0);
        var player = test.makeMockServerPlayerInLevel();
        var point = TrackGeometry.origin(rail);
        player.setPos(point.add(1.25, 0, 0));
        player.setYRot(0);
        var item = new ItemStack(RefrigerationCar.CAR.item().get());
        player.setItemInHand(InteractionHand.MAIN_HAND, item);
        var context = new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(point, Direction.UP, rail, false));
        test.assertTrue(item.useOn(context).consumesAction(), "The example add-on places its own refrigeration car");

        var car = (TrainVehicle) RefrigerationCar.CAR.find(level, AABB.ofSize(point, 1, 1, 1)).getFirst();
        var behavior = RefrigerationCar.CAR.behavior(car, RailcarBehavior.class).orElseThrow();
        test.assertTrue(behavior.entity() == car, "The behavior holds the actual registered railcar entity");
        player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
        car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.45, 0.9, 0));
        test.assertTrue(player.containerMenu.getType() == MenuType.GENERIC_9x3,
            "The example body click opens a three-row cargo menu");
        var potatoes = player.containerMenu.getSlot(26);
        var carrots = player.containerMenu.getSlot(0);
        potatoes.set(new ItemStack(Items.POTATO, 12));
        carrots.set(new ItemStack(Items.CARROT, 4));

        test.runAfterDelay(1_199, () -> test.assertTrue(potatoes.getItem().is(Items.POTATO),
            "Potatoes stay fresh until their spoilage deadline"));
        test.runAfterDelay(1_202, () -> {
            test.assertTrue(potatoes.getItem().is(RefrigerationCar.ROTTEN_POTATO.get())
                && potatoes.getItem().getCount() == 12, "The railcar tick turns the entire stack into rotten potatoes");
            test.assertTrue(carrots.getItem().is(Items.CARROT) && carrots.getItem().getCount() == 4,
                "Other cargo remains in the menu");
            player.closeContainer();
            test.succeed();
        });
    }
}
