# Refrigeration Car

This standalone NeoForge add-on uses Trainmod’s public railcar API for registration and persistent cargo. Its `RailcarBehavior` subclass uses the actual car entity to open the cargo menu and keep one inventory per car. The server tick override handles spoilage. It reuses the full-size Trainmod boxcar model with the standard API couplers and handbrake.

Run `./gradlew build --offline` from the Trainmod checkout with cached dependencies. Put `refrigeration-car-<version>.jar` and the matching `trainmod-<version>.jar` from `build/libs/` in the client and server `mods` directories. The local Gradle game and smoke runs load the example automatically.

Get a **Refrigeration Car** from the Tools & Utilities creative tab or run `/give @s refrigeration_car:refrigeration_car`. Place it on Trainmod track and right-click its body to open the 27-slot cargo menu, with three rows of nine. Potatoes turn into **Rotten Potatoes** after 60 seconds of game time. Adding potatoes to a stack restarts its timer. Other cargo is unaffected.

The cargo and its deadlines are stored in the railcar’s API state. Time advances while the car is unloaded as long as the world is running, and overdue potatoes spoil when the car starts ticking again. The behavior reports the inventory's weight through `additionalMass`. A full cargo menu adds the mass of one empty boxcar.
