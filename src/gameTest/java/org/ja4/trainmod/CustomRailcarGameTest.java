package org.ja4.trainmod;

import java.util.List;
import java.util.UUID;
import java.util.function.LongUnaryOperator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLConstructModEvent;
import net.neoforged.neoforge.capabilities.EntityCapability;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.ja4.trainmod.api.Railcar;
import org.ja4.trainmod.api.RailcarBehavior;
import org.ja4.trainmod.api.RailcarType;

@EventBusSubscriber(modid = Trainmod.ID)
final class CustomRailcarGameTest {
    private static final AABB BRAKE = new AABB(0.1, 0.55, -2.1, 0.4, 0.8, -1.9);
    private static final EntityCapability<LongUnaryOperator, Void> CARGO = EntityCapability.createVoid(
        Identifier.fromNamespaceAndPath("trainmod_railcar_test", "cargo"), LongUnaryOperator.class);
    private static RailcarType.Registration fixture;
    private static RailcarType.Registration dynamicFixture;

    @SubscribeEvent
    static void register(FMLConstructModEvent event) {
        var entities = DeferredRegister.createEntities("trainmod_railcar_test");
        var items = DeferredRegister.createItems("trainmod_railcar_test");
        fixture = RailcarType.register(entities, items, "test_car", new RailcarType.Definition(
            Identifier.withDefaultNamespace("oak_slab"), 1, 1.3f, 4,
            List.of(new AABB(-0.5, 0.4, -1.8, 0.5, 1.3, 1.8)), BRAKE,
            (level, car, state) -> {
                int ticks = state.getIntOr("ticks", 0) + 1;
                state.putInt("ticks", ticks);
                car.setCustomName(Component.literal(Integer.toString(ticks)));
            }).withInteraction(click -> {
                click.state().putLong("cargo_seen_by_menu", click.state().getLongOr("cargo", 0));
                click.player().openMenu(new SimpleMenuProvider(
                    (id, inventory, player) -> ChestMenu.oneRow(id, inventory), Component.literal("Test car cargo")));
            }));
        dynamicFixture = RailcarType.register(entities, items, "dynamic_car", new RailcarType.Definition(
            Identifier.withDefaultNamespace("oak_slab"), 1, 1.3f, 4,
            List.of(new AABB(-0.5, 0.4, -1.8, 0.5, 1.3, 1.8)), BRAKE), DynamicBody::new);
        entities.register(event.getContainer().getEventBus());
        items.register(event.getContainer().getEventBus());
    }

    @SubscribeEvent
    static void registerCargo(RegisterCapabilitiesEvent event) {
        event.registerEntity(CARGO, fixture.entityType().get(), (car, ignored) ->
            fixture.state(car).isEmpty() ? null : change -> fixture.state(car).map(state -> {
                long current = state.getLongOr("cargo", 0);
                long accepted = Math.clamp(change, -current, 1_000 - current);
                state.putLong("cargo", current + accepted);
                return accepted;
            }).orElse(0L));
    }

    static int spawnClientFixture(net.minecraft.server.level.ServerLevel level, BlockPos rail) {
        return spawnClientFixture(level, rail, fixture);
    }

    static int spawnClientFixture(net.minecraft.server.level.ServerLevel level, BlockPos rail, RailcarType.Registration type) {
        var car = (TrainVehicle) type.entityType().get().create(level, EntitySpawnReason.COMMAND);
        car.moveToRail(RailwayGameTests.at(level, rail));
        level.addFreshEntity(car);
        return car.getId();
    }

    static void run(GameTestHelper test) {
        var level = test.getLevel();
        var first = (TrainVehicle) dynamicFixture.entityType().get().create(level, EntitySpawnReason.COMMAND);
        var second = dynamicFixture.entityType().get().create(level, EntitySpawnReason.COMMAND);
        var behavior = dynamicFixture.behavior(first, DynamicBody.class).orElseThrow();
        test.assertTrue(behavior.entity() == first && behavior != dynamicFixture.behavior(second, DynamicBody.class).orElseThrow()
            && fixture.behavior(first, DynamicBody.class).isEmpty(), "Behavior instances belong to one entity and registration");
        var from = new Vec3(1, 1, 0);
        var to = new Vec3(0, 1, 0);
        test.assertTrue(VehicleHitboxes.pick(first, from, to) != null, "The behavior starts with the defined body hitbox");
        first.setCustomName(Component.literal("Hidden body"));
        var namedBody = VehicleHitboxes.pick(first, from, to);
        var namedCoupler = VehicleHitboxes.pick(first, new Vec3(0, 0.28, 3), new Vec3(0, 0.28, 1));
        test.assertTrue(namedBody == null && namedCoupler != null
            && namedCoupler.component() == VehicleHitboxes.Component.FRONT_COUPLER,
            "The override can change body picking using the entity and preserve the coupler target");

        var rail = test.absolutePos(new BlockPos(10, 2, 10));
        for (int offset = -5; offset <= 8; offset++) RailwayGameTests.straight(level, rail.south(offset), 0);
        var player = test.makeMockServerPlayerInLevel();
        player.setPos(TrackGeometry.origin(rail));
        player.setYRot(0);
        player.setYHeadRot(0);

        var car = place(test, player, rail, new ItemStack(fixture.item().get()));
        test.assertTrue(car.stockLength() == 4 && car.stockWidth() == 1
            && Math.abs(car.couplerOffset(0, 0, 0, 0).z - 2) < 0.001, "Custom dimensions determine the coupler points");
        var hit = VehicleHitboxes.pick(car, new Vec3(0, 0.28, 3), new Vec3(0, 0.28, 1));
        test.assertTrue(hit != null && hit.component() == VehicleHitboxes.Component.FRONT_COUPLER,
            "The front coupler is a distinct interaction target");
        var body = VehicleHitboxes.pick(car, new Vec3(1, 1, 0), new Vec3(0, 1, 0));
        test.assertTrue(body != null && body.component() == null && Math.abs(body.point().x - 0.5) < 0.001,
            "The custom body box determines picking");
        car.interact(player, InteractionHand.MAIN_HAND, BRAKE.getCenter());
        test.assertTrue(car.handbrakeApplied(), "The custom handbrake target toggles the brake");
        test.assertTrue(player.containerMenu == player.inventoryMenu, "The brake does not open the cargo menu");
        car.interact(player, InteractionHand.MAIN_HAND, BRAKE.getCenter());

        var stock = RailwayGameTests.vehicle(level, TrainVehicle.Kind.FLATCAR, rail.south(4));
        RailwayAdditionsGameTest.couple(player, car, 1, stock, -1);
        test.assertTrue(car.coupledId(0) == stock.getId(), "The add-on car couples to built-in rolling stock");

        var cars = fixture.find(level, car.getBoundingBox().minmax(stock.getBoundingBox()));
        test.assertTrue(cars.equals(List.of(car)) && fixture.matches(car) && fixture.state(stock).isEmpty(),
            "A loader can discover only the matching car type");
        var cargo = cars.getFirst().getCapability(CARGO);
        test.assertTrue(cargo != null && cargo.applyAsLong(1_500) == 1_000 && cargo.applyAsLong(-250) == -250,
            "The loader and unloader can transfer arbitrary cargo through an add-on capability");
        player.setPos(car.position().add(1.4, 0, 0));
        car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.5, 1, 0));
        test.assertTrue(player.containerMenu instanceof ChestMenu
            && fixture.state(car).orElseThrow().getLongOr("cargo_seen_by_menu", 0) == 750,
            "A body click opens the add-on menu using the same state as the loader");
        player.closeContainer();
        car.interact(player, InteractionHand.MAIN_HAND, new Vec3(0.45, 1.2, 1.99));
        test.assertTrue(player.containerMenu == player.inventoryMenu, "A gap outside the body hitboxes does not open a menu");

        car.tick();
        car.tick();
        test.assertTrue(car.getCustomName().getString().equals("2"), "The server callback sees each tick and its last state");
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        car.saveWithoutId(output);
        var restored = (TrainVehicle) fixture.entityType().get().create(level, EntitySpawnReason.LOAD);
        restored.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        restored.tick();
        test.assertTrue(restored.getCustomName().getString().equals("3"), "The tick state survives entity save and load");
        test.assertTrue(fixture.state(restored).orElseThrow().getLongOr("cargo", 0) == 750,
            "Custom cargo survives entity save and load");

        car.destroy(level, car.getDropItem());
        var dropped = level.getEntitiesOfClass(ItemEntity.class, car.getBoundingBox().inflate(2),
            item -> item.getItem().is(fixture.item().get())).getFirst();
        var placedAgain = place(test, player, rail.north(3), dropped.getItem().copy());
        placedAgain.tick();
        test.assertTrue(placedAgain.getCustomName().getString().equals("3"), "The dropped placement item preserves tick state");
        test.assertTrue(fixture.state(placedAgain).orElseThrow().getLongOr("cargo", 0) == 750
            && fixture.state(car).isEmpty() && cargo.applyAsLong(-1) == 0,
            "The placement item preserves custom cargo and the removed car can no longer transfer it");
        test.succeed();
    }

    static void operations(GameTestHelper test) {
        var level = test.getLevel();
        var rail = test.absolutePos(new BlockPos(10, 2, 14));
        for (int offset = -10; offset <= 10; offset++) RailwayGameTests.straight(level, rail.south(offset), 0);
        var center = (TrainVehicle) dynamicFixture.entityType().get().create(level, EntitySpawnReason.COMMAND);
        center.setUUID(new UUID(Long.MIN_VALUE, center.getUUID().getLeastSignificantBits()));
        center.moveToRail(RailwayGameTests.at(level, rail));
        test.assertTrue(level.addFreshEntity(center), "The behavior car enters the server level");
        var state = dynamicFixture.state(center).orElseThrow();
        test.assertTrue(state.getIntOr("loads", 0) == 1, "The load hook fires on addition");
        double emptyMass = RailcarType.mass(center).orElseThrow();
        state.putDouble("cargo_mass", 2.5);
        test.assertTrue(Math.abs(RailcarType.mass(center).orElseThrow() - emptyMass - 2.5) < 1e-6,
            "An add-on can supply mass for its own cargo");

        var front = RailwayGameTests.vehicle(level, TrainVehicle.Kind.BOXCAR, rail.south(4));
        var frontRail = front.cursor();
        front.moveToRail(new RailNetwork.Position(frontRail.rail(), frontRail.distance(), -frontRail.forward()));
        var rear = RailwayGameTests.vehicle(level, TrainVehicle.Kind.FLATCAR, rail.north(4));
        test.assertTrue(RailcarType.isRailcar(center) && RailcarType.isRailcar(front) && ((Railcar) rear).entity() == rear,
            "Built-in and add-on cars expose the public railcar entity view");
        double rearMass = RailcarType.mass(rear).orElseThrow();
        test.assertTrue(RailcarType.mass(front).orElseThrow() > rearMass, "A larger empty car weighs more");
        rear.cargo.setItem(0, new ItemStack(Items.IRON_INGOT, 64));
        test.assertTrue(RailcarType.mass(rear).orElseThrow() > rearMass, "Built-in cargo adds weight");
        var player = test.makeMockServerPlayerInLevel();
        RailwayAdditionsGameTest.couple(player, center, 1, front, 1);
        RailwayAdditionsGameTest.couple(player, center, -1, rear, 1);
        player.setPos(center.position().add(4, 0, 0));
        var consist = RailcarType.consist(center).orElseThrow();
        test.assertTrue(consist.members().equals(List.of(new RailcarType.ConsistMember(front, false),
                new RailcarType.ConsistMember(center, true), new RailcarType.ConsistMember(rear, true)))
            && consist.movementOwner().orElseThrow() == center,
            "Consist order and orientation are relative to the query, with the passive movement owner");
        test.assertTrue(!RailcarType.stationaryForTransfer(front), "Coupling movement delays transfers");

        test.runAfterDelay(4, () -> {
            test.assertTrue(RailcarType.stationaryForTransfer(front), "An idle complete consist is available for transfers");
            var before = center.position();
            double totalMass = consist.members().stream().mapToDouble(member -> RailcarType.mass(member.entity()).orElseThrow()).sum();
            center.push(0, 0, 0.1);
            center.tick();
            var moving = RailcarType.consist(rear).orElseThrow();
            test.assertTrue(center.position().z > before.z && !moving.stationaryForTransfer()
                && moving.movementOwner().orElseThrow() == center, "A moving consist reports its actual owner and rejects transfers");
            test.assertTrue(Math.abs(center.trafficSpeed() - 0.1 / totalMass) < 1e-6,
                "The same push is distributed across the full loaded mass of the consist");

            var save = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
            center.saveWithoutId(save);
            center.setRemoved(Entity.RemovalReason.UNLOADED_TO_CHUNK);
            test.assertTrue(state.getStringOr("removal", "").equals("UNLOADED_TO_CHUNK")
                && RailcarType.consist(front).isEmpty() && !RailcarType.stationaryForTransfer(front),
                "Chunk unload reaches the hook and an incomplete consist cannot authorize transfers");
            var restored = (TrainVehicle) dynamicFixture.entityType().get().create(level, EntitySpawnReason.LOAD);
            restored.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), save.buildResult()));
            test.assertTrue(level.addFreshEntity(restored), "The same car loads back into the level");
            var restoredState = dynamicFixture.state(restored).orElseThrow();
            test.assertTrue(restoredState.getIntOr("loads", 0) == 2 && restoredState.getDoubleOr("cargo_mass", 0) == 2.5
                && RailcarType.consist(front).orElseThrow().members().size() == 3,
                "The load hook sees the saved data and the reloaded couplers resolve");
            test.assertTrue(restoredState.getStringOr("saved_from", "").equals("loaded"), "World saving invokes the save hook");
            restored.destroy(level, restored.getDropItem());
            var drop = level.getEntitiesOfClass(ItemEntity.class, restored.getBoundingBox().inflate(2),
                item -> item.getItem().is(dynamicFixture.item().get())).getFirst().getItem();
            var savedState = RailcarType.savedItemState(drop).orElseThrow();
            test.assertTrue(savedState.getStringOr("saved_from", "").equals("KILLED"),
                "The item save hook runs after the destruction callback");
            savedState.putString("saved_from", "edited");
            test.assertTrue(RailcarType.savedItemState(drop).orElseThrow().getStringOr("saved_from", "").equals("KILLED"),
                "Reading an item's add-on state returns a detached copy");
            restored.setRemoved(Entity.RemovalReason.DISCARDED);
            test.assertTrue(restoredState.getStringOr("removal", "").equals("KILLED"),
                "Destruction reaches the removal hook only once");
            var changing = dynamicFixture.entityType().get().create(level, EntitySpawnReason.COMMAND);
            changing.setPos(center.position());
            test.assertTrue(level.addFreshEntity(changing), "The dimension-change test car enters the level");
            var changingState = dynamicFixture.state(changing).orElseThrow();
            changing.remove(Entity.RemovalReason.CHANGED_DIMENSION);
            test.assertTrue(changingState.getStringOr("removal", "").equals("CHANGED_DIMENSION"),
                "A dimension change has its own removal reason");
            test.succeed();
        });
    }

    private static final class DynamicBody extends RailcarBehavior {
        DynamicBody(Entity entity) { super(entity); }

        @Override
        public void onLoaded(ServerLevel level, CompoundTag state) {
            state.putInt("loads", state.getIntOr("loads", 0) + 1);
        }

        @Override
        public void onRemoved(ServerLevel level, Entity.RemovalReason reason, CompoundTag state) {
            state.putString("removal", reason.name());
        }

        @Override
        public void beforeSave(ServerLevel level, CompoundTag state) {
            state.putString("saved_from", state.getStringOr("removal", "loaded"));
        }

        @Override
        public double additionalMass(ServerLevel level, CompoundTag state) {
            return state.getDoubleOr("cargo_mass", 0);
        }

        @Override
        public List<AABB> bodyHitboxes(List<AABB> defined) {
            return entity().hasCustomName() ? List.of() : defined;
        }
    }

    private static TrainVehicle place(GameTestHelper test, ServerPlayer player, BlockPos rail, ItemStack stack) {
        player.setItemInHand(InteractionHand.MAIN_HAND, stack);
        var point = TrackGeometry.origin(rail);
        var context = new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(point, Direction.UP, rail, false));
        test.assertTrue(stack.useOn(context).consumesAction(), "The registered item places the car on Trainmod track");
        return test.getLevel().getEntitiesOfClass(TrainVehicle.class, AABB.ofSize(point, 1, 1, 1),
            car -> car.getType() == fixture.entityType().get()).getFirst();
    }
}
