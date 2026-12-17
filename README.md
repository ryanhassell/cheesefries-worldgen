# Cheesefries' World Generator

Create a planet with a coastline, river network and its own seasons. The terrain model links tectonic plates to mountains and basins, then follows water downhill through rivers, lakes and caves.

- Choose Small, Medium, Large or Very Large. Each world is a bounded square with an ocean buffer.
- Explore layered rock, mineral deposits, volcanoes and local weather. Press **M** to open the Planet Map.
- Play with the vanilla biome palette or add Biomes. Add Mobs separately for wildlife.

World Generator also changes survival systems, including food saturation and blast furnace processing. These changes can affect vanilla world types in the same installation.

## Planet generation 238 in 0.2.0

World Generator 0.2.0 targets Core 0.2.0. This pairs the generator with the new save version for hollow fallen trees. Install Mobs 0.7.0 to generate these trees and enable sables. World Generator still works with just Core.

**Start a new planet with this release.** It uses generation algorithm 238. Keep the original mods in a separate installation to play an existing algorithm 237 planet. This release refuses to load older planets to protect their terrain.

## Snow and chunk loading in 0.1.1

Snow updates prioritize areas waiting to appear on screen. Empty, dry periods can advance together. Existing snow still advances one weather step at a time. Chunks waiting for snow data have a bounded retry period.

This patch keeps the terrain generator and biome selection unchanged.

## Install 0.2.0

Download [`cheesefries-worldgen-0.2.0.jar`](https://github.com/ryanhassell/cheesefries-worldgen/releases/download/v0.2.0/cheesefries-worldgen-0.2.0.jar) and place it in the instance’s `mods` folder. Install [Core](https://github.com/ryanhassell/cheesefries-core/releases/tag/v0.2.0).

Requires Core 0.2.0. Biomes 0.2.0 and Mobs 0.7.0 are optional. Use Minecraft Java Edition **26.3**, Java **25**, Fabric Loader **0.19.5** and Fabric API **0.160.5+26.3**.

Use the same versions and mod selection on the client and dedicated server. Remove the old combined Realistic Worldgen jar. Keep the mod selection fixed for each world.

Open **Create New World → World** and choose a Planet type. Medium is the default. For a dedicated server use a fresh level name and set `level-type=realistic_worldgen:small` in `server.properties`. The other supported suffixes are `medium`, `large` and `very_large`.

## Compatibility

Allow extra time for the first world load, especially for large planets. Start with Small on slower machines. This release supports bounded worlds only. The project’s separate atmosphere audit has unresolved weather and canopy checks.

## Build from source

With JDK 25, run `./gradlew build` or `.\gradlew.bat build` on Windows. The installable jar is in `build/libs/`. The build runs the tests and checks the packaged Fabric metadata.

Gradle fetches the matching Cheesefries dependencies from their GitHub releases. For local development, put their versioned jars in one folder and pass `-PlocalMods=/absolute/path/to/jars` to Gradle.

## Related mods

[Core](https://github.com/ryanhassell/cheesefries-core/releases/tag/v0.2.0) · [Biomes](https://github.com/ryanhassell/cheesefries-biomes/releases/tag/v0.2.0) · [Mobs](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.7.0)

Released under the [MIT license](LICENSE).
