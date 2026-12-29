# Trainmod railcar API

The API registers unpowered cars with Trainmod's placement, rail movement, coupling, and handbrake behavior. Add-ons own their registry IDs, models, item assets, and any cargo logic.

The [Refrigeration Car example](../examples/refrigeration-car/README.md) is a buildable add-on that subclasses the public behavior API for a cargo menu and potato spoilage.

## Dependency

Use the release's API JAR on your compile classpath. Install the matching full Trainmod JAR in development and on both the client and server. Declare a required NeoForge dependency on the `trainmod` mod ID in your add-on's metadata. Use the full JAR as the runtime dependency and keep the API JAR out of the mod directory and your own mod JAR.

```groovy
dependencies {
    compileOnly files("libs/trainmod-${trainmodVersion}-api.jar")
    runtimeOnly files("libs/trainmod-${trainmodVersion}.jar")
}
```

## Register a car

Call `RailcarType.register` from common mod construction and attach your deferred registers to your mod event bus. If you already have entity and item registers, reuse them. The returned handles are available for usual NeoForge hooks such as creative tab entries, recipes, and entity capabilities.

```java
import java.util.List;
import net.minecraft.resources.Identifier;
import net.minecraft.world.phys.AABB;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.ja4.trainmod.api.RailcarType;

// In your mod class
private static final String MOD_ID = "examplemod";
private static final DeferredRegister.Entities ENTITIES = DeferredRegister.createEntities(MOD_ID);
private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(MOD_ID);

public static final RailcarType.Registration COLD_CAR = RailcarType.register(
    ENTITIES, ITEMS, "cold_car", new RailcarType.Definition(
        Identifier.fromNamespaceAndPath(MOD_ID, "cold_car_body"),
        0.9f, 1.2f, 2.5f, // Width, height, and length in blocks
        List.of(new AABB(-0.45, 0.25, -1.1, 0.45, 1.2, 1.1)),
        new AABB(0.12, 0.52, -1.25, 0.46, 0.86, -1.12),
        (level, car, state) -> {
            long age = state.getLongOr("cargo_age", 0) + 1;
            state.putLong("cargo_age", age);
            // Update your cargo here using its age and the server level.
        }));

public ExampleMod(IEventBus modBus) {
    ENTITIES.register(modBus);
    ITEMS.register(modBus);
}
```

Leave off the final constructor argument for a car with no custom tick behavior. The tick callback receives the live server entity and its own mutable NBT state. Trainmod calls it once per entity tick after the normal rail update, including while the car is parked in a ticking chunk. The state starts empty, survives world saves, and travels with normal drops and placement. For time-sensitive cargo that should age through an unload, store a world-time deadline using `level.getGameTime()` and compare it on the next tick.

## Override railcar behavior

Extend `RailcarBehavior` and pass a constructor reference such as `MyCarBehavior::new` as the fifth argument to `RailcarType.register`. Use the definition for the model and physical geometry. The subclass supplies `serverTick`, `interact`, and optionally `bodyHitboxes`. See the [Refrigeration Car behavior](../examples/refrigeration-car/src/main/java/org/ja4/refrigerationcar/RefrigerationCar.java) for a working example.

`entity()` returns the actual Minecraft entity, including its position, level, capabilities, and attachments. Each car gets its own behavior instance, and its client replica gets a separate instance. Keep constructors side-safe and defer loading saved state to your server hooks. Use the state tag for cargo and other values that must survive reloads.

A menu, capability, or loader with an entity can retrieve the typed behavior using `registration.behavior(car, MyCarBehavior.class)`. For dynamic picking, override `bodyHitboxes` on both sides. Base the result on synchronized entity data and keep the boxes within the envelope of the registered dimensions and hitboxes. Trainmod uses those dimensions for physical clearance and spacing, and keeps its standard coupler and handbrake targets.

## Railcar identity and item state

`RailcarType.isRailcar(entity)` recognizes built-in and add-on cars on either side. An entity that implements the public `Railcar` interface exposes its Minecraft entity through `entity()`.

`RailcarType.savedItemState(stack)` returns a detached copy of the add-on state stored on a placement item. It returns empty when the stack has no saved add-on state. An item tooltip can use this accessor.

## Consists and transfer safety

`RailcarType.consist(car)` reads a server-side snapshot for built-in and add-on cars. It lists the coupled members front to rear relative to the queried car and marks which members face forward. The movement owner is the car that moved the consist this tick or the car selected to run its movement. That can be an automatic motor coach, a driven locomotive, or the unpowered car that handles coasting. A powered consist without an active controller may have no movement owner.

An empty snapshot means the car is unavailable or a coupled member is missing. Trainmod reads the current level without loading chunks. Re-query before acting on a saved list of members. `RailcarType.stationaryForTransfer(car)` requires the full consist to be available and settled. It rejects rolling cars, cars moved this tick or the preceding tick, and consists on active turntables or in rotary unloaders. Check alignment with your dock separately.

## Lifecycle and weight

`RailcarBehavior.onLoaded` runs when the server adds the car to the level, after restoring its state. `onRemoved` receives Minecraft's removal reason. Use `KILLED` for destruction effects and treat `DISCARDED` according to your add-on's removal rules. Chunk unload and dimension change have distinct reasons for releasing dock or controller references. The removal hook receives the state tag directly. A chunk unload saves the tag before the hook runs. A dropped placement item receives the tag after the destruction hook runs.

Override `beforeSave(ServerLevel level, CompoundTag state)` to capture runtime values just before Trainmod serializes the add-on state. The hook runs for server entity saves and for destruction drops. On the drop path it runs after `onRemoved`. Copy values into the provided tag and allow repeated calls.

`RailcarType.mass(car)` reports mass in units of an empty boxcar. Trainmod uses the car's dimensions to estimate empty mass and adds cargo according to how full each stack is. Twenty-seven full stacks add one unit, as does a full built-in tank car tank. An add-on can return `additionalMass` for cargo it manages. Return a finite, nonnegative number in the same units. Trainmod caps this contribution at 64 units per car. Trainmod can sample the hook from another car's tick, so keep it read-only. Trainmod uses mass for push response and for coasting on grades. Added cargo also slows powered acceleration while the train keeps its configured speed limits and braking behavior.

## Menus and body interactions

Pass the definition returned by `withInteraction` to `RailcarType.register`. Trainmod runs the callback on the server for body clicks. The callback receives the player, hand, entity, car-local hit point, and the same state the tick callback uses. Trainmod handles its tools, the couplers, and the handbrake first.

For example, if your add-on supplies a `ColdCarMenu` with a `MenuProvider` and a client screen, attach the following handler. Use the transmitted entity ID to resolve the railcar on the client.

```java
var interactiveDefinition = definition.withInteraction(click -> {
    var player = click.player();
    var car = click.railcar();
    player.openMenu(ColdCarMenu.provider(car), buffer -> buffer.writeVarInt(car.getId()));
});
```

Use the menu's `stillValid` to check that the car is alive, in the player's level, and within interaction distance. The NBT state lives on the server. Synchronize the values the screen needs through your menu or custom payloads.

## Custom loaders and storage

`COLD_CAR.find(level, bounds)` finds live cars of the registered type intersecting a world-space box in loaded chunks. Use a box around the loading berth and check that the car is still aligned before committing a transfer. Use `COLD_CAR.matches(entity)` when you already have a candidate. `COLD_CAR.state(entity)` gives you the mutable server-side NBT for a matching live car. Resolve it for each operation so you can detect removal or unloading. Your add-on owns the storage format, capacity, and transfer rules.

An add-on can also define an entity capability for its storage. This example stores a fictional cargo in arbitrary units. It belongs in the same mod class as the registration example.

```java
private static final EntityCapability<ColdCargo, Void> COLD_CARGO = EntityCapability.createVoid(
    Identifier.fromNamespaceAndPath(MOD_ID, "cold_cargo"), ColdCargo.class);

static void registerCapabilities(RegisterCapabilitiesEvent event) {
    event.registerEntity(COLD_CARGO, COLD_CAR.entityType().get(), (car, context) -> new ColdCargo(car));
}

record ColdCargo(Entity car) {
    // Positive amounts load cargo. Negative amounts unload it.
    long move(long requested) {
        return COLD_CAR.state(car).map(state -> {
            long current = state.getLongOr("cargo_units", 0);
            long moved = Math.clamp(requested, -current, 1_000 - current);
            state.putLong("cargo_units", current + moved);
            return moved;
        }).orElse(0L);
    }
}
```

Register the listener with `modBus.addListener(ExampleMod::registerCapabilities)`. After finding a car, both the loader and the menu can call `car.getCapability(COLD_CARGO)` to access the same storage. For transfers between two stores, commit only the amount both ends can accept using your storage API's transaction rules.

## Model and controls

The placed model ID in the example resolves to `assets/examplemod/items/cold_car_body.json`. Point that item model at your cuboid model under `assets/examplemod/models/`.

```json
{
  "model": {
    "type": "minecraft:model",
    "model": "examplemod:item/cold_car_body"
  }
}
```

Trainmod renders the placed model using Minecraft's `NONE` item display context. With a standard cuboid model, coordinates are centered at `[8, 8, 8]` and 16 model units equal one block. Railcar-local X runs across the car, Y goes up from rail level, and positive Z is the front. For example, a body at local Y = 0.25 blocks begins at model Y = 12. Give the placement item its own definition at `assets/examplemod/items/cold_car.json` and supply translations for `item.examplemod.cold_car` and `entity.examplemod.cold_car`.

Width, height, and length define track clearance and consist spacing. The local body boxes define what players can target. Trainmod places visible, clickable couplers at both ends, centered across the car at standard coupling height, with their tips at Z = ±length/2. It also draws an animated handbrake wheel centered inside the supplied handbrake box, facing the ends of the car. Place that box where the wheel will be visible and reachable. Build the car body and wheels into your model and leave room for Trainmod's couplers and handbrake.
