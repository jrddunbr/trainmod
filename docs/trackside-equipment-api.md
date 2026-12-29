# Trackside equipment API

Use the Trainmod API JAR at compile time and the matching mod JAR at runtime. See the [railcar API guide](railcar-api.md) for dependency setup.

## Read and tag a type

`TracksideEquipment` exposes `SIGNAL`, `SWITCH_MOTOR`, and `DEFECT_DETECTOR`. Each has a data-pack registry key, an item component ID, and two `type` queries.

```java
var equipment = TracksideEquipment.SIGNAL;
var tag = TagKey.create(equipment.registryKey(),
    Identifier.fromNamespaceAndPath("examplemod", "interlocking_signals"));
boolean matches = equipment.type(level, pos)
    .flatMap(id -> level.registryAccess().lookupOrThrow(equipment.registryKey())
        .get(ResourceKey.create(equipment.registryKey(), id)))
    .filter(holder -> holder.is(tag))
    .isPresent();
```

A position query uses loaded chunks and accepts any segment of a signal mast. An item query takes an `ItemStack`. Both return the effective ID for old untyped equipment and retain IDs from removed packs. Resolve the ID in the registry when you need a definition or tag membership.

| Equipment | Registry and item component | Data-pack definition path | Built-in IDs |
| --- | --- | --- | --- |
| Signal | `trainmod:signal_type` | `data/<namespace>/trainmod/signal_type/` | `trainmod:semaphore`, `trainmod:searchlight`, `trainmod:color_position_light` |
| Switch motor | `trainmod:switch_motor_type` | `data/<namespace>/trainmod/switch_motor_type/` | `trainmod:standard` |
| Defect detector | `trainmod:defect_detector_type` | `data/<namespace>/trainmod/defect_detector_type/` | `trainmod:standard` |

Type tags use `data/<namespace>/tags/trainmod/<registry path>/<name>.json`. For example, `data/examplemod/tags/trainmod/signal_type/interlocking_signals.json` can contain `{"values":["trainmod:semaphore"]}`. The block tags are `trainmod:signals`, `trainmod:switch_motors`, `trainmod:defect_detectors`, and `trainmod:catenary`.

Signal definitions control the display. See [Signal types](signal-types.md). A switch motor or detector definition takes a `name` and an optional `translation_key`. Custom kits appear beside their built-in counterparts in the Railway creative tabs after the world loads its data packs. Use `trainmod:switch_stand[trainmod:switch_motor_type="examplemod:motor"]` or `trainmod:defect_detector[trainmod:defect_detector_type="examplemod:detector"]` for a typed kit. Placement, pick-block, and drops preserve the type. Detection runs in the cabinet's server ticker. Direct interaction queues a stand's throw for its next block tick.

## Match a kit in a recipe

This shapeless recipe upgrades a semaphore with purple dye. It assumes the pack defines `examplemod:yard` in its signal type registry.

```json
{
  "type": "minecraft:crafting_shapeless",
  "ingredients": [
    {
      "neoforge:ingredient_type": "neoforge:components",
      "items": "trainmod:signal_kit",
      "components": {"trainmod:signal_type": "trainmod:semaphore"}
    },
    "minecraft:purple_dye"
  ],
  "result": {
    "id": "trainmod:signal_kit",
    "components": {"trainmod:signal_type": "examplemod:yard"}
  }
}
```

## Veto an automatic turnout throw

Listen for `AutomaticPointThrowEvent` on the NeoForge game bus. It supplies the server level, turnout position, optional stand position and type, requested alignment, and source. It fires for automatic CTC dispatch, a dispatcher creating an interlock that lines points, and turnout changes driven by redstone. A direct stand click or an explicit dispatcher lever command uses its ordinary manual path.

Cancel the event to deny the change. CTC checks a batch of required throws before applying the batch or granting authority. Automatic dispatch can retry on a later route attempt. A denied redstone change is sampled again from the turnout's own block tick. An interlock denied during creation can be requested again. Use the event for decisions and leave point state changes to Trainmod.
