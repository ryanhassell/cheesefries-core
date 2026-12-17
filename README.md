# Cheesefries' Core

A shared library for finite planet worlds. Core builds the terrain model that World Generator uses to place continents, rivers and coastlines. It also provides seasonal climate calculations, planet save data and the exploration atlas.

Core by itself leaves the vanilla world picker unchanged. Add World Generator to create a planet.

## Planet loading in 0.2.1

While a planet was loading, an oasis waiting for erosion data could block other ponds and stall terrain preparation. Core now lets each pond finish independently. The water level calculation and generation algorithm 238 are unchanged.

## Install 0.2.1

Generation 238 worlds can continue with the same selection of mods. Replace all installed Cheesefries jars together on the client and server. Keep a separate installation with the original versions for generation 237 worlds.

Download [`cheesefries-core-0.2.1.jar`](https://github.com/ryanhassell/cheesefries-core/releases/download/v0.2.1/cheesefries-core-0.2.1.jar) and place it in the instance’s `mods` folder. Remove the previous jar and any old combined Realistic Worldgen jar.

Core runs on its own. Add [World Generator 0.2.2](https://github.com/ryanhassell/cheesefries-worldgen/releases/tag/v0.2.2) to create planets. Use Minecraft Java Edition **26.3**, Java **25**, Fabric Loader **0.19.5** and Fabric API **0.160.5+26.3**.

## Build from source

With JDK 25, run `./gradlew build` or `.\gradlew.bat build` on Windows. The installable jar is in `build/libs/`. The build runs the tests and checks the packaged Fabric metadata.

## Related mods

[World Generator 0.2.2](https://github.com/ryanhassell/cheesefries-worldgen/releases/tag/v0.2.2) · [Biomes 0.2.2](https://github.com/ryanhassell/cheesefries-biomes/releases/tag/v0.2.2) · [Mobs 0.12.2](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.12.2)

Released under the [MIT license](LICENSE).
