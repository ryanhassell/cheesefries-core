# Cheesefries' Core

A shared library for finite planet worlds. Core builds the terrain model that World Generator uses to place continents, rivers and coastlines. It also provides seasonal climate calculations, planet save data and the exploration atlas.

Core by itself leaves the vanilla world picker unchanged. Add World Generator to create a planet.

## Install 0.1.0

Download [`cheesefries-core-0.1.0.jar`](https://github.com/ryanhassell/cheesefries-core/releases/download/v0.1.0/cheesefries-core-0.1.0.jar) and place it in the instance’s `mods` folder. Core has no other Cheesefries dependencies. Use Minecraft Java Edition **26.3**, Java **25**, Fabric Loader **0.19.5** and Fabric API **0.160.5+26.3**.

Use the same versions and mod selection on the client and dedicated server. Remove the old combined Realistic Worldgen jar. Start a new world and keep its mod selection fixed. Back up any old saves before testing. Migration from development builds is unverified.

## Compatibility

This library targets planet generation algorithm 237. Terrain compatibility across generator versions is not guaranteed.

## Build from source

With JDK 25, run `./gradlew build` or `.\gradlew.bat build` on Windows. The installable jar is in `build/libs/`. The build runs the tests and checks the packaged Fabric metadata.

## Related mods

[World Generator](https://github.com/ryanhassell/cheesefries-worldgen/releases/tag/v0.1.0) · [Biomes](https://github.com/ryanhassell/cheesefries-biomes/releases/tag/v0.1.0) · [Mobs](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.1.0)

Released under the [MIT license](LICENSE).
