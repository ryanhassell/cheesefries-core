# Cheesefries' Core

A shared library for finite planet worlds. Core builds the terrain model that World Generator uses to place continents, rivers and coastlines. It also provides seasonal climate calculations, planet save data and the exploration atlas.

Core by itself leaves the vanilla world picker unchanged. Add World Generator to create a planet.

## Planet generation 238 in 0.2.0

Core records generation version 238 in planet manifests and terrain caches. This separates new worlds with hollow fallen trees from older saves. The underlying landforms and climate rules are unchanged.

**Start a new planet with this release.** It uses generation algorithm 238. Keep the original mods in a separate installation to play an existing algorithm 237 planet. This release refuses to load older planets to protect their terrain.

## Install 0.2.0

Download [`cheesefries-core-0.2.0.jar`](https://github.com/ryanhassell/cheesefries-core/releases/download/v0.2.0/cheesefries-core-0.2.0.jar) and place it in the instance’s `mods` folder. Core has no other Cheesefries dependencies. Use Minecraft Java Edition **26.3**, Java **25**, Fabric Loader **0.19.5** and Fabric API **0.160.5+26.3**.

Use the same versions and mod selection on the client and dedicated server. Remove the old combined Realistic Worldgen jar. Keep the mod selection fixed for each world.

## Compatibility

Restore the original generator to open a previous save.

## Build from source

With JDK 25, run `./gradlew build` or `.\gradlew.bat build` on Windows. The installable jar is in `build/libs/`. The build runs the tests and checks the packaged Fabric metadata.

## Related mods

[World Generator](https://github.com/ryanhassell/cheesefries-worldgen/releases/tag/v0.2.0) · [Biomes](https://github.com/ryanhassell/cheesefries-biomes/releases/tag/v0.2.0) · [Mobs](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.7.0)

Released under the [MIT license](LICENSE).
