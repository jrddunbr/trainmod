# Signal types

Define a signal display in `data/<namespace>/trainmod/signal_type/<name>.json`. For example, `data/my_railroad/trainmod/signal_type/yard.json` creates `my_railroad:yard`. The server loads and syncs the definitions when a world starts. Restart the world or server after changing the pack.

The built-in definitions are `trainmod:searchlight`, `trainmod:color_position_light`, and `trainmod:semaphore`. A higher-priority pack can override any of those IDs. Existing placed signals use the updated definition for their type.

New types appear in **Railway › Signals & Dispatch**. You can also give players a typed kit with `/give @s trainmod:signal_kit[trainmod:signal_type="my_railroad:yard"]`. The three built-in items carry their type by default. A legacy untyped `trainmod:signal_kit` still places a semaphore. Craft a semaphore from an iron ingot, a redstone torch, and red dye. Packs can use the same item component in their own recipe results. See [Trackside equipment API](trackside-equipment-api.md) for tags, Java queries, and a component-matching recipe.

## Definition

```json
{
  "name": "Yard Signal",
  "housing": [
    {"x": -2, "y": -2, "z": -2, "width": 4, "height": 4, "depth": 2, "color": 4278092}
  ],
  "lamps": {
    "main": {"x": 0, "y": 0, "z": -2.24, "radius": 1}
  },
  "aspects": {
    "stop": {"lamps": {"main": 16727086}},
    "approach": {"lamps": {"main": 16746809}},
    "advance_approach": {"lamps": {"main": 16746809}, "flash_ticks": 10},
    "clear": {"lamps": {"main": 6353540}},
    "diverging": {"lamps": {"main": 6353540}, "flash_ticks": 10}
  }
}
```

- Use an optional `translation_key` for the kit and display name. The `name` field is the fallback when the client has no translation.
- Positions are model pixels, with 16 pixels per block. The origin is the center of the signal head and negative Z faces approaching trains. The same head fits the existing mast and ceiling mounts.
- `housing` is an optional list of up to 32 colored boxes. `lamps` names up to 16 lamp positions. Unlit lamps are dark. Colors are decimal RGB integers.
- An optional `arm` object takes `length` in pixels, `color`, and `stripe_color`. The arm extends along positive X from the signal head at an `arm_angle` of zero. Positive angles raise the arm.
- Define all five aspect keys. Each display can set lamp colors, the arm angle in degrees, and the number of ticks per on or off phase. Leave `flash_ticks` at zero for steady lamps. CTC still determines which aspect applies and what it means for trains.
