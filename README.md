# Cheesefries’ Core 0.14.147

For Minecraft Java **26.4.1**, Java 25, Fabric Loader 0.20.1 and Fabric API 0.170.0+26.4.1.

[Install](#install) · [Build from source](#build-from-source) · [Full modpack](https://github.com/ryanhassell/cheesefries-planet/releases/latest)

## What’s new

The Pocket Atlas reuses map tiles as it records a discovery at each zoom level. Old surveys, pins and explored areas carry over. In a test with 729 newly visited chunks, the Atlas needed 10,206 tile lookups, down from 53,946. All 192 comparison pages matched pixel for pixel.

The generator no longer counts copper in blackstone boulders that cannot contain it. Existing boulder surfaces and moss patterns stay in place.

## Earlier changes in r163

When you zoom the Pocket Atlas in and back out to the same scale, it keeps the same level of detail. This prevents landmarks from jumping between zoom levels after a small scroll.

## Earlier changes in r161

After a teleport or a reconnect, the client checks the local forecast before replaying rain and storm effects. The Atlas can also reuse more of a previous survey when you reopen it.

## Earlier changes in r158

Core now tracks floodplain storage separately from river flow. This work is offline only. It does not add floods to your world.

## Earlier changes in r157

The Globe keeps ocean swells off lakes. A second hail shower can become visible after a larger shower passes through.

## Earlier changes in r156

Double-clicking a spot on the Globe after dragging it upside down now keeps the same side of the planet in view.

## Earlier changes in r155

When you teleport as a storm arrives, cloud and fog changes now follow the weather at your destination. This also covers jumps just after the previous transition ends.

## Earlier changes in r154

Core keeps the r153 planet and save formats. Use the matching World Generator for the freshwater and seasonal fixes.

## Earlier changes in r153

New terrain at bounded ice shelf fronts fills small enclosed gaps that could leave an accidental vertical shaft. Brittle ice pits still generate. Existing chunks stay as saved.

## Earlier changes in r152

Pair Core with r152 for the existing planet, atlas and discovery data.

## Earlier changes in r151

When you cross the snow line, the local weather now drops the old mix of sleet and flakes once the new ground height is known.

## Earlier changes in r150

Existing planet settings and save data carry forward.

## Earlier changes in r149

This release preserves planet settings and the save format.

## Earlier changes in r148

This release keeps planet settings and save data intact.

## Earlier changes in r147

This release keeps the planet settings and save format.

## Earlier changes in r146

A freshly loaded ridge or valley now updates the local rain and snow mix without carrying over a correction from the previous height.

## Earlier changes in r145

This build keeps the existing planet settings and save format.

## Earlier changes in r144

Core pairs with r144 while preserving your current planet, world size and terrain settings.

## Earlier changes in r143

Core keeps the r142 terrain rules and pairs with the r143 calendar and wildlife updates.

## Earlier changes in r142

Hoodoo fields on wrapped planets now repeat at the same locations when you cross the world seam. Bounded planets are unchanged.

## Earlier changes in r141

Core is packaged with the matching r141 terrain and wildlife updates.

## Earlier changes in r140

Core is packaged with the matching r140 wildlife and workshop fixes.

## Earlier changes in r139

Core keeps the r138 terrain model and is packaged with the matching r139 biome and wildlife update.

## Earlier changes in r138

Core is packaged with the r138 set. This update keeps the terrain model and saved planet format from r137.

## Earlier changes in r137

New Small and Medium planets treat submerged river mouths as part of the soda lake bed. This removes false ridges under the lake without changing its water level or the upstream channel. Existing worlds keep their saved lake beds. Large and Very Large presets keep their previous settings.

## Earlier changes in r136

Small rocky islets now follow the depth of the local seabed so outlying rocks no longer rise as tall pillars from deep water. Existing chunks stay as saved. You may see a seam where a previously generated pillar meets new terrain.

## Earlier changes in r135

Newly generated ice shelves reject isolated pairs of ice pillars on otherwise bare, flat shorelines. Existing chunks stay intact.

## Earlier changes in r134

Use Core 0.14.118 with World Generator 0.15.118. This release keeps existing planets and their settings.

## Earlier changes in r133

Snow estimates now account for how long each precipitation reading lasted when bringing older saves up to date. Existing migrations retain their original recovery rules. Use Core 0.14.117 with World Generator 0.15.117.

## Earlier changes in r132

Use Core 0.14.116 with World Generator 0.15.116. Existing planets keep their seed, dimensions and saved seasons.

## Earlier changes in r131

After a sudden move within a weather region, the client could keep the previous location’s rain or snow while a late update faded. Core now checks local conditions before carrying that correction across a weather cell.

## Earlier changes in r130

Use Core 0.14.114 with World Generator 0.15.114. The existing planet format and terrain data stay compatible.

## Earlier changes in r129

Core 0.14.113 pairs with World Generator 0.15.113 for the r129 workshop update. The save format is unchanged.

## Earlier changes in r128

Use Core 0.14.112 with World Generator 0.15.112. This release keeps the existing world format and updates the shared dependency for the pack.

## Earlier changes in r127

Waterfall spray now checks that the upstream lip still has running water. When a rapid freezes, dries up or crosses an unloaded chunk, the old plan stops producing spray across the gap. Pair this build with World Generator 0.15.111.

## Earlier changes in r126

An earlier hailstorm can no longer cancel the visible hail in a later shower after a delayed weather update. Seasonal frost uses the current local temperature. Use this build with World Generator 0.15.110 on your existing planet.

## Earlier changes in r125

Use this build with World Generator 0.15.109. The terrain algorithm and save format are unchanged. Existing planets can continue in place.

## Earlier changes in r124

Use this version with World Generator 0.15.108. The new crystal pockets use the existing Planet terrain model. This Core update keeps the same terrain algorithm and save format.

## Earlier changes in r123

Quicksilver pools check their whole footprint against the host region. A pool near the edge can no longer extend outside it.

## Earlier changes in r122

The default season now lasts 80 Minecraft days. Regional temperatures, seasonal winds and precipitation follow the saved calendar in each hemisphere. Daylight and storm movement keep their regular pace. Custom season rates and locked dates remain in effect. In moist air, a storm started by command can produce visible rainfall under its moving core.

Update Core and World Generator together. On fresh planets, a second pass can place an opal, jade or platinum seam in a suitable rock formation missed by the original placement rolls. Existing planets keep their deposit layout.

## Overview

A shared library for finite planet worlds. Core builds the terrain model that World Generator uses to place continents, rivers and coastlines. It also provides seasonal climate calculations, planet save data and the exploration atlas.

On wrapped planets a valley glacier can continue across an edge or a corner onto high ground on the other side. Existing chunks stay as they were. You may still see a step where old terrain meets newly generated ice.

Rain and snow now follow the local air temperature on either side of a passing front. A wetter patch of air nearby can still supply precipitation. Mixed precipitation near freezing and the amount of water falling stay unchanged.

Core by itself leaves the vanilla world picker unchanged. Add World Generator to create a planet.

The relief globe holds its 640×320 artwork through ordinary zoom levels. Close inspection at 1.75× uses a 1280×640 chart. Deep blue seas meet sandy coasts. Grass and spruce give way to stone and snow. Only the close chart shows trees and waves. Cliff faces have their own stone strata. High ground rises in six steps, with sunlit rock faces and blue shadows. Major rivers fade into the terrain between 1.85× and 2.15× while the landmarks stay in place. On the natural relief view, the legend uses the same grass, water, ocean depth, snow and sand colors as the painted Globe.

## Alpine lakes

In newly created planets, high ring basins keep their mountain slopes below the waterline. This prevents deep underwater walls where the old generator lost the surrounding mountain relief. Existing planets retain their original lakebeds, including in new chunks. The world generator remembers this choice when the planet is reopened.

## Cave generation and the Globe

Fixed a crash that could occur while several chunks were generating caves at once. The terrain worker can now wait for a shared result without starting the same calculation again. The weather simulation also reuses interpolation weights when distributing precipitation.

A raised ridge at a pole now keeps the same colors when you rotate the Globe to the same view from opposite directions.

## Island towers and ice fronts

New Small and Medium planets created with Biomes can form Drowned Tower Karst along shallow shores. Look for a cluster of limestone towers rising through the water, with dry ledges and pools between them.

Ice shelves follow a less regular line where they meet open water. A single patch of black sand at sea level could grow a 25-block ice post. The new generator filters those stray columns while keeping connected cliffs.

Existing planets retain their saved terrain settings. Keep Core, World Generator and Biomes on matching versions, and back up your world before updating.

## Winter shorelines and runoff

Fixed a freeze and thaw calculation that could fail when a planet’s weather clock started in the first two days of the year. The shore now looks back into the preceding year for the missing temperature history. Dry runoff cells also skip unnecessary work while keeping the same water totals.

## Atlas and river sampling

The Atlas reads neighboring survey tiles together when you open a page. Existing discoveries and map files work as before. When a planet loads, river bends reuse distance calculations from the bank survey. At rapids, spray follows the direction of the falling water.

In a snowstorm, Core can now skip distant terrain lookups for tree cover where there is no rain or stored water. Snow still reaches the ground and contributes to runoff. Existing planets keep their terrain and water budgets.

## Install

Core can run alone. To generate planets, add World Generator 0.15.148.

Place `cheesefries-core-0.14.147.jar` and its dependencies in the instance’s `mods` folder. Remove older copies and match the server’s versions for shared mods.

## Build from source

Run `./gradlew build` with JDK 25. On Windows use `.\gradlew.bat build`. The resulting JAR is in `build/libs/`.

## Matching versions for 26.4.1

Core 0.14.147 · World Generator 0.15.148 · Biomes 0.6.148 · Mobs 0.62.148 · Weather & Effects 0.1.148

<details>
<summary>Previous release notes and historical version requirements</summary>

## Cold caves and frozen waterfalls in 0.13.0

Cold cave entrances still gather snow and ice. The generator no longer creates standalone Ice Caves or custom icicles. Glaciers, volcanic ice tunnels and frozen waterfalls remain.

**Start a new generation 243 planet.** This set still targets Minecraft Java 26.3. It removes custom content and does not add the vanilla 26.4 biome. Keep generation 242 worlds on Core 0.12.0 and World Generator 0.13.0, with Biomes 0.4.3 and Mobs 0.56.0 if installed. Keep older worlds on their original versions. Back up saves and use matching client and server versions.

## Smoother river junctions and shorelines in 0.12.0

Riverbeds now follow the water more closely where two sections of a river meet. Natural levees taper away as the sediment supply runs out. The shoreline test distinguishes shallow shelves from steep banks, and dry pockets in the groundwater simulation settle more reliably.

**Start a new generation 242 planet.** Keep generation 241 worlds on Core 0.11.0 and World Generator 0.12.0, with Biomes 0.4.2 and Mobs 0.55.0 if installed. Keep older worlds on their original versions. Back up your worlds and install matching versions on the client and server.

## Find submerged placer beds in 0.11.0

The placer gold locator now chooses the highest scoring submerged bed in each eligible cell. It skips dry banks. On seed 847, all 75 Small and 335 Medium destinations had water above the bed. The location fix leaves ore placement unchanged.

**Start a new generation 241 planet.** Keep generation 240 saves on Core 0.10.1 and World Generator 0.11.1, with Biomes 0.4.1 and Mobs 0.54.1 if installed. Keep older worlds on their original versions. Back up your worlds and install matching versions on the client and server.

## River memory use in 0.10.1

Dry river chunks now share empty storage. Chunks with water keep their column arrays when every column fits. On our Java 25 test machine, constructing a dry chunk allocated 88 bytes, down from 280. For a chunk with 256 river columns, allocation fell from 37,400 to 29,080 bytes. These measurements cover the river data structure only.

The river encoder produced identical bytes across 1,536 comparison cases. Terrain and saved data stay on generation 240.

## Warm riverbanks in 0.10.0

**Start a new generation 240 planet.** Keep generation 239 saves on Core 0.9.1 and World Generator 0.10.1 with Biomes 0.3.3 and Mobs 0.52.0 if installed. Keep older saves on their original versions.

Core now identifies stretches of exposed bank along warm rivers where World Generator can lay down clay. The river keeps its existing shape and water level. Generation 240 also allows harvester ant clearings in dry country when Mobs is installed.

<details>
<summary>Earlier releases and save compatibility</summary>

## Generation 239 world loading fix

When a planet loaded a volcanic crater, terrain workers could wait on one another indefinitely. Core 0.9.1 lets workers finish sampling before they share the result. This applies to crater lakes and lava pools. Terrain generation stays at 239 and existing generation 239 saves are supported.

## Sealed cave basins in 0.9.0

You can keep playing generation 239 planets created with [Core 0.8.0](https://github.com/ryanhassell/cheesefries-core/releases/tag/v0.8.0), [World Generator 0.9.0](https://github.com/ryanhassell/cheesefries-worldgen/releases/tag/v0.9.0), [Biomes 0.3.1](https://github.com/ryanhassell/cheesefries-biomes/releases/tag/v0.3.1) and [Mobs 0.22.1](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.22.1). Back up the world and update the installed mods together. Keep generation 238 and earlier saves on their original versions.

Core surveys sealed cave basins, tracks the upstream rain that reaches them and records which water belongs to the flood. The new storage data is used by World Generator. Terrain generation stays at 239.

## Underground currents in 0.8.0

You can keep playing generation 239 planets created with [Core 0.7.0](https://github.com/ryanhassell/cheesefries-core/releases/tag/v0.7.0), [World Generator 0.8.0](https://github.com/ryanhassell/cheesefries-worldgen/releases/tag/v0.8.0), [Biomes 0.3.0](https://github.com/ryanhassell/cheesefries-biomes/releases/tag/v0.3.0) and [Mobs 0.22.0](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.22.0). Back up the world and update the installed mods together. Keep generation 238 and earlier saves on their original versions.

Core tracks rain at each underground river source, delays the runoff by its travel time and calculates the depth that fits the surveyed passage. Install World Generator for in-game currents.

## Volcanic terrain in 0.7.0

Generation 239 introduced a terrain change. To keep playing a generation 238 planet, keep its original mods in a separate installation. The last generation 238 releases were [Core 0.6.0](https://github.com/ryanhassell/cheesefries-core/releases/tag/v0.6.0), [World Generator 0.7.0](https://github.com/ryanhassell/cheesefries-worldgen/releases/tag/v0.7.0), [Biomes 0.2.13](https://github.com/ryanhassell/cheesefries-biomes/releases/tag/v0.2.13) and [Mobs 0.21.3](https://github.com/ryanhassell/cheesefries-mobs/releases/tag/v0.21.3). Use the same optional mods that were installed when you created the planet.

Volcanoes form clusters with stretches of open ridge between them. On steep slopes, exposed edges of snow and ice caps taper into layers. Heat around a caldera vent now keeps its full six-block melt zone clear of snow.

## Landspouts in 0.6.0

Low thunderstorms over land can now produce a short, narrow landspout. Each eligible storm gets one chance. The funnel lasts up to 90 seconds at normal game speed, with a peak wind of at most 38 m/s. Its parent storm keeps track of that chance across saves.

One 11-day simulation on a Medium planet produced one landspout, six supercell tornadoes and three waterspouts. Local weather varies with the seed and season. Existing generation 238 worlds can continue. Back up your world before updating. Older builds cannot read a saved storm containing a landspout.

## Gradual storm rain in 0.5.0

Rain from a growing thundercloud now builds gradually as the tower matures. Water waiting to fall stays inside the storm. Lightning, gust fronts, terrain generation and the save format keep their previous rules.

In 12 simulated storms the largest change in rain intensity at the centre during onset was 0.0022 per tick. Weather can evolve differently in existing worlds, including how much rain falls in a given period.

## Storm tracking in 0.4.0

Storm updates now carry up to 128 storm cells. When more than 128 are in range, the server favors storms the player can already see. New storms fill open slots by distance. The server clears the selection on teleport or when the weather source changes.

This changes how the server sends weather. The simulation, terrain algorithm and save format stay the same.

Use matching versions on the client and server. Earlier versions use a different channel and will miss weather updates.

## Cloud cover and daily temperatures in 0.3.0

Rising air carries some water into higher clouds. Core now accounts for that lift when it calculates how much low cloud shades the ground. This changes daily temperatures and future weather on existing planets. The terrain algorithm and save format stay the same.

In a two-season check on one Small planet, precipitation became less frequent at six of eight sample sites. The polar and monsoon sites got wetter. Several climates still exceed the project's rain-frequency targets.

## Planet loading in 0.2.1

While a planet was loading, an oasis waiting for erosion data could block other ponds and stall terrain preparation. Core now lets each pond finish independently. The water level calculation and generation algorithm 238 are unchanged.

</details>

</details>

Released under the [MIT license](LICENSE).
