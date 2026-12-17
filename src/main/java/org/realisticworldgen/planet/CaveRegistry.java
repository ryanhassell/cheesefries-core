package org.realisticworldgen.planet;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;

/** THE ONE PLACE THAT KNOWS WHAT IS HOLLOW UNDERGROUND (PLAN-subsurface phase 0b).
 *
 *  Before this there were ten cave systems, each its own island with its own method names: {@code touches} on seven, {@code in}
 *  on three, {@code column} on four, {@code claims} on seven, a per-chunk carve method in the generator for each, and the order the
 *  generator runs them in written down only as the order of its source lines. A new cave type had to be threaded through all of
 *  them by hand and nothing could ask "what is at this block" of every system at once. This holds each system behind one
 *  interface, with adapters around each model's own authoritative methods:
 *  <ul>
 *  <li>{@link System#touches}: whether any part of the system reaches the chunk whose north-west block is (minX, minZ), the
 *      generator's per-chunk gate;</li>
 *  <li>{@link System#claims}: whether the system claims a block position, the system's own biome claim where it has one and its
 *      carved void where it has none (the cave rivers, the tower karst);</li>
 *  <li>{@link System#hollowSpans}: the heights a block column is hollow at, the system's own void with whatever it lays in it, from
 *      the same codes the generator reads, which is what the censuses and the cross-section drawings measure;</li>
 *  <li>{@link System#bodies}: the system's separate bodies, for counts and lengths (builds every one: reports and tests only);</li>
 *  <li>{@link #CARVE_ORDER}: the order the generator carves them in, which was an accident of source order and is load-bearing
 *      (each system's own comment says which it must follow).</li>
 *  </ul>
 *
 *  Held on the planet ({@link PlanetModel#derive}), never in a static map, and cheap to make: an adapter builds nothing until it
 *  is asked, and then only through the model's own lazy getter for the system it wraps, so asking for the blue holes does not
 *  build the lava tubes. Geological families are available independently of optional biome registration.
 *
 *  THE VANILLA NOISE CAVES ({@link Type#BACKGROUND_POROSITY}, {@code PlanetCaves} in the fabric package) are registered as a
 *  description only: they are a density function sampled by the noise chunk, not a pass over blocks, and have no box, no claim
 *  and no body to ask. They are here so a later phase that makes them depend on the rock has one entry to change. */
public final class CaveRegistry {
    /** When in generation a system lays its blocks: {@link #CARVE} before the surface pass (and the heightmaps), {@link #BUILD}
     *  after it. Lava tubes build after the surface pass; glacier caves follow their host ice. */
    public enum Stage {CARVE,BUILD,NONE}
    /** What shape of hollow a system is, for the census: a passage has a length, a shaft and an undercut do not. */
    public enum Kind {PASSAGE,CHAMBER,SHAFT,UNDERCUT,ADJUNCT,BACKGROUND}

    /** Every system, in the order the generator carves them. */
    public enum Type {
        BLUE_HOLE("blue_hole",Kind.SHAFT,Stage.CARVE,"a drowned collapse shaft in a shallow carbonate bank"),
        BRINE_POOL("brine_pool",Kind.ADJUNCT,Stage.CARVE,"a brine-filled bowl in the sea floor (not a cave: carved in the same stage)"),
        CAVE_RIVER("cave_river",Kind.PASSAGE,Stage.CARVE,"an underground drainage network through soluble rock, with swallet tributaries and a shared resurgence or sump"),
        TIANKENG("tiankeng",Kind.SHAFT,Stage.CARVE,"a collapse pit a hundred blocks deep over a cave river"),
        TOWER_KARST("tower_karst",Kind.UNDERCUT,Stage.CARVE,"the undercut at a tower's foot and the cave storey under the plain"),
        ANCHIALINE("anchialine",Kind.PASSAGE,Stage.CARVE,"a flooded coastal conduit with a fresh lens over a halocline"),
        CRYSTAL_CAVE("crystal_cave",Kind.CHAMBER,Stage.CARVE,"a selenite chamber over hot ground"),
        ICE_CAVE("ice_cave",Kind.PASSAGE,Stage.CARVE,"a frozen cave under cold ground"),
        SALT_CAVE("salt_cave",Kind.PASSAGE,Stage.CARVE,"galleries and rooms in bedded salt under a salt flat"),
        SLOT_CANYON("slot_canyon",Kind.ADJUNCT,Stage.CARVE,"a flash-flood corridor cut into a sandstone bench (not a cave: carved in the same stage)"),
        TALUS_CAVE("talus_cave",Kind.PASSAGE,Stage.CARVE,"angular passages under a steep hard-rock talus apron"),
        CREVICE_CAVE("crevice_cave",Kind.PASSAGE,Stage.CARVE,"narrow joint and fault openings in deformed crystalline rock"),
        SANDSTONE_CAVE("sandstone_cave",Kind.UNDERCUT,Stage.CARVE,"bedding-controlled rock shelters and tafoni in exposed sandstone cliffs"),
        HYPOGENE_CAVE("hypogene_cave",Kind.CHAMBER,Stage.CARVE,"large carbonate chambers dissolved by rising deep fluids along fractures"),
        TRAVERTINE_CAVE("travertine_cave",Kind.PASSAGE,Stage.CARVE,"a carbonate cave passage feeding a travertine spring and its terrace pools"),
        ROCK_ARCH("rock_arch",Kind.PASSAGE,Stage.CARVE,"an opening through a resistant rock fin between two exposed faces"),
        SEA_CAVE("sea_cave",Kind.CHAMBER,Stage.CARVE,"a wave-cut chamber opening from an exposed coastal cliff to the sea"),
        SEA_CAVE_EXTENSION("sea_cave_extension",Kind.SHAFT,Stage.CARVE,"a joint-guided blowhole opening through the roof of a wave-cut sea cave"),
        FLANK_MARGIN_CAVE("flank_margin_cave",Kind.CHAMBER,Stage.CARVE,"globular carbonate chambers at an uplifted former shoreline"),
        LAVA_TUBE("lava_tube",Kind.PASSAGE,Stage.BUILD,"a drained lava tube under a young basaltic volcano's flank"),
        LAVA_INFLATION("lava_inflation",Kind.CHAMBER,Stage.BUILD,"a broad drained inflation lens beside a lava tube in its own pahoehoe flow"),
        LAVA_COLLAPSE_PIT("lava_collapse_pit",Kind.SHAFT,Stage.BUILD,"a thin roof collapsed into a broad drained pahoehoe chamber"),
        MAGMA_CHAMBER("magma_chamber",Kind.CHAMBER,Stage.BUILD,"a volcano's magma chamber: a lava lake under a glowing roof, fed by a winding conduit"),
        STEAM_CAVE("steam_cave",Kind.PASSAGE,Stage.BUILD,"a geyser-fed steam conduit with a dry side entrance and a groundwater-head sump"),
        GLACIER_CAVE("glacier_cave",Kind.PASSAGE,Stage.BUILD,"a moulin and meltwater conduit through a valley glacier to its snout"),
        SOLVER("solver",Kind.PASSAGE,Stage.CARVE,"carbonate cave networks with level passages, canyons, shafts and groundwater lakes"),
        INTERLEVEL_AVEN("interlevel_aven",Kind.SHAFT,Stage.CARVE,"a joint-guided dome enlargement of an existing dry shaft between historic cave levels"),
        RIVER_CAVERN("river_cavern",Kind.CHAMBER,Stage.CARVE,"river-fed lake chambers, deposited deltas, entrance pits and waterfall shafts with contained water heads"),
        RIVER_CASCADE("river_cascade",Kind.PASSAGE,Stage.CARVE,"a stepped river gorge retaining real hydraulic head loss, plunge pools and a supported bank route"),
        RIVER_SUMP_AIR_BELL("river_sump_air_bell",Kind.CHAMBER,Stage.CARVE,"a sealed air pocket above an existing river sump with two flooded throats"),
        RIVER_ENTRENCHED_MEANDER("river_entrenched_meander",Kind.PASSAGE,Stage.CARVE,"an asymmetric passage along a coherent cave-river bend with an outside cut bank and supported inside bank"),
        LOST_WORLD("lost_world",Kind.CHAMBER,Stage.CARVE,"a faulted cave roof collapsed beneath wet forest, with finite supported debris and retained routes through the hall"),
        FUMAROLE_ICE_CAVE("fumarole_ice_cave",Kind.PASSAGE,Stage.BUILD,"a steam-warmed gallery under the ice cap of a large cone, entered from the bare ground round a fumarole, ending in a domed chamber with a meltwater pool and blue-ice pillars"),
        VOLCANIC_DEPTHS("volcanic_depths",Kind.CHAMBER,Stage.BUILD,"the drained top of a live magma chamber over a contained lava lake, its drained dike fissures, fumarole chimney and the conduit gallery under a crater lava lake"),
        MERCURY_CAVE("mercury_cave",Kind.CHAMBER,Stage.BUILD,"a cinnabar fault gallery with enclosed pools of liquid mercury"),
        BEAR_DEN("bear_den",Kind.PASSAGE,Stage.BUILD,"a brown bear's den dug into a forested hillside, its passage running on through the hill"),
        BACKGROUND_POROSITY("background_porosity",Kind.BACKGROUND,Stage.NONE,"vanilla's noise caves hung from the planet's surface (PlanetCaves)");
        public final String tag;public final Kind kind;public final Stage stage;public final String description;
        Type(String tag,Kind kind,Stage stage,String description) {this.tag=tag;this.kind=kind;this.stage=stage;this.description=description;}
        /** Whether the census counts this type: a cave system proper, not an adjunct or the background. */
        public boolean census() {return kind!=Kind.ADJUNCT&&kind!=Kind.BACKGROUND;}
    }

    /** The order the generator carves in, before the surface pass is dressed: each one listed after the ones it must follow.
     *  The blue holes and brine pools go first because they cut into the sea floor the fill has just laid; the cave rivers go
     *  after the surface water because the river pass would otherwise fill their mouths back in; the tiankeng goes after the
     *  rivers because it is the roof over a passage taken away; the anchialine caves after both because their water level is
     *  the sea's and the coast's own fill must have laid it; the special chambers follow those surface-linked systems.
     *  Mechanical caves preserve earlier dry junctions.
     *  The speleogenesis solver's passages ({@link SolverCarve}) follow the other geological carves, so after the cave rivers and the tiankeng they may overlap: the union
     *  stands, and the solver carve reads the blocks every other system left and seals its water against their air (and their water against its air).
     *  Run before the anchialine caves, the first version found their calcite shell laid over its flooded passages and its water standing against
     *  the shell's holes (the world smoke: lids and a swamp pool fed by a hole).
     *  Large river caverns follow the solver and own their complete final water, bank and shell volume;
     *  earlier settlement skips that authority. Mercury runs later, at the end of biome decoration: its block adapter sees
     *  the settled cells and refuses a complete chunk slice if it encounters liquid, furnishings, or a broken intended shell. */
    public static final List<Type> CARVE_ORDER=List.of(Type.BLUE_HOLE,Type.BRINE_POOL,Type.CAVE_RIVER,Type.TIANKENG,Type.TOWER_KARST,
            Type.ANCHIALINE,Type.CRYSTAL_CAVE,Type.ICE_CAVE,Type.SALT_CAVE,Type.SLOT_CANYON,
            Type.TALUS_CAVE,Type.CREVICE_CAVE,
            Type.SANDSTONE_CAVE,Type.HYPOGENE_CAVE,Type.TRAVERTINE_CAVE,Type.ROCK_ARCH,Type.SEA_CAVE,Type.SEA_CAVE_EXTENSION,Type.FLANK_MARGIN_CAVE,Type.SOLVER,Type.INTERLEVEL_AVEN,Type.RIVER_CAVERN,Type.RIVER_CASCADE,Type.RIVER_SUMP_AIR_BELL,Type.RIVER_ENTRENCHED_MEANDER,Type.LOST_WORLD);
    /** Systems laid after the surface pass and, for glacier caves, after their host ice. */
    public static final List<Type> BUILD_ORDER=List.of(Type.LAVA_TUBE,Type.LAVA_INFLATION,Type.LAVA_COLLAPSE_PIT,Type.MAGMA_CHAMBER,Type.STEAM_CAVE,Type.GLACIER_CAVE,Type.FUMAROLE_ICE_CAVE,Type.VOLCANIC_DEPTHS,Type.MERCURY_CAVE);
    /** TERMINAL systems (BEAR-DENS 3.4, the lock-cycle rule). A terminal system defers to every system in {@link #systems()} and no system's siting or
     *  ownership ever consults it: the bear den's siting build asks every other system ({@code BearDens.ModelTerrain#otherCave}) inside its own lazy
     *  lock, so if it were in {@link #BUILD_ORDER} or {@link #systems()} the many lazy builders that iterate those lists would call back into it from
     *  inside their locks (a lock-order inversion across two worldgen threads). It is reachable only by {@link #system}, {@link #touches} and
     *  {@link #censusSystems()}, and the generator runs it last, from its own hook. */
    public static final List<Type> FINAL_ORDER=List.of(Type.BEAR_DEN);

    /** One separate body of a system: one river, one chamber, one pit, one network of tubes. {@code length} is the passage's arc
     *  length in blocks, 0 for a shaft or an undercut; {@code chunks} every chunk the body's cells can lie in, packed with
     *  {@link #chunk}, a little generous. */
    public record Body(String id,double length,Set<Long> chunks) {}
    public static long chunk(int cx,int cz) {return (long)cx<<32^(cz&0xFFFFFFFFL);}
    public static int chunkX(long packed) {return (int)(packed>>32);}
    public static int chunkZ(long packed) {return (int)packed;}

    public interface System {
        Type type();
        /** Whether any part of this system reaches the chunk whose north-west block is (minX, minZ): the generator's gate. */
        boolean touches(int minX,int minZ);
        /** Whether the system claims this block: its own biome claim where it has one, its void where it has none. */
        boolean claims(int x,int y,int z);
        /** Cells the final carve owns, including an explicitly modeled impermeable shell or rim.
         * Used by earlier repair passes to preserve later geometry. Legacy systems default to their claim. */
        default boolean owns(int x,int y,int z) {return claims(x,y,z);}
        /** The heights this system is hollow at in one block column, as ascending {@code lo, hi} pairs (inclusive); empty where
         *  it is not. The system's own void and what it lays inside it (water, brine, ice, crystal), never the rock round it. */
        int[] hollowSpans(int bx,int bz);
        default boolean hollow(int x,int y,int z) {
            int[] s=hollowSpans(x,z);
            for(int i=0;i<s.length;i+=2) if(y>=s[i]&&y<=s[i+1]) return true;
            return false;
        }
        /** Whether the system can say where it is hollow ({@link #hollowSpans}); the adjuncts and the background cannot. */
        default boolean measurable() {return type().census();}
        /** The system's separate bodies. Builds every one of them: for reports and tests, never for generation. */
        default List<Body> bodies() {return List.of();}
    }

    static final int[] EMPTY=new int[0];

    private final PlanetModel model;
    private final Map<Type,System> systems=new EnumMap<>(Type.class);
    private final List<System> all,withFinal;
    private CaveRegistry(PlanetModel model) {
        this.model=model;
        systems.put(Type.BLUE_HOLE,new BlueHoleSystem(model));
        systems.put(Type.BRINE_POOL,new BrinePoolSystem(model));
        systems.put(Type.CAVE_RIVER,new CaveRiverSystem(model));
        systems.put(Type.TIANKENG,new TiankengSystem(model));
        systems.put(Type.TOWER_KARST,new TowerKarstSystem(model));
        systems.put(Type.ANCHIALINE,new AnchialineSystem(model));
        systems.put(Type.CRYSTAL_CAVE,new CrystalSystem(model));
        systems.put(Type.MERCURY_CAVE,new MercurySystem(model));
        systems.put(Type.ICE_CAVE,new IceSystem(model));
        systems.put(Type.SALT_CAVE,new SaltSystem(model));
        systems.put(Type.SLOT_CANYON,new SlotCanyonSystem(model));
        systems.put(Type.TALUS_CAVE,new MechanicalSystem(model,Type.TALUS_CAVE,MechanicalCaves.Type.TALUS));
        systems.put(Type.CREVICE_CAVE,new MechanicalSystem(model,Type.CREVICE_CAVE,MechanicalCaves.Type.CREVICE));
        systems.put(Type.SANDSTONE_CAVE,new SandstoneSystem(model));
        systems.put(Type.HYPOGENE_CAVE,new HypogeneSystem(model));
        systems.put(Type.TRAVERTINE_CAVE,new TravertineSystem(model));
        systems.put(Type.ROCK_ARCH,new RockArchSystem(model));
        systems.put(Type.SEA_CAVE,new SeaCaveSystem(model));
        systems.put(Type.SEA_CAVE_EXTENSION,new SeaCaveExtensionSystem(model));
        systems.put(Type.FLANK_MARGIN_CAVE,new FlankMarginSystem(model));
        systems.put(Type.LAVA_TUBE,new LavaTubeSystem(model));
        systems.put(Type.LAVA_INFLATION,new VolcanicSystem(model,Type.LAVA_INFLATION,VolcanicCaves.Type.INFLATION));
        systems.put(Type.LAVA_COLLAPSE_PIT,new VolcanicSystem(model,Type.LAVA_COLLAPSE_PIT,VolcanicCaves.Type.COLLAPSE_PIT));
        systems.put(Type.MAGMA_CHAMBER,new MagmaChamberSystem(model));
        systems.put(Type.STEAM_CAVE,new SteamSystem(model));
        systems.put(Type.GLACIER_CAVE,new GlacierSystem(model));
        systems.put(Type.FUMAROLE_ICE_CAVE,new FumaroleIceSystem(model));
        systems.put(Type.VOLCANIC_DEPTHS,new VolcanicDepthsSystem(model));
        systems.put(Type.SOLVER,new SolverSystem(model));
        systems.put(Type.INTERLEVEL_AVEN,new InterlevelAvenSystem(model));
        systems.put(Type.RIVER_CAVERN,new RiverCavernSystem(model));
        systems.put(Type.RIVER_CASCADE,new RiverCascadeSystem(model));
        systems.put(Type.RIVER_SUMP_AIR_BELL,new RiverSumpAirBellSystem(model));
        systems.put(Type.RIVER_ENTRENCHED_MEANDER,new RiverEntrenchedMeanderSystem(model));
        systems.put(Type.LOST_WORLD,new LostWorldSystem(model));
        systems.put(Type.BACKGROUND_POROSITY,new BackgroundSystem());
        // Held apart: constructing it builds nothing (BearDenSystem never calls bearDens() from its constructor).
        systems.put(Type.BEAR_DEN,new BearDenSystem(model));
        var list=new ArrayList<System>();
        for(var t:CARVE_ORDER) list.add(systems.get(t));
        for(var t:BUILD_ORDER) list.add(systems.get(t));
        list.add(systems.get(Type.BACKGROUND_POROSITY));
        all=List.copyOf(list);
        var census=new ArrayList<System>(all);
        for(var t:FINAL_ORDER) census.add(systems.get(t));
        withFinal=List.copyOf(census);
    }

    /** The planet's registry, made on first use and held with it. */
    public static CaveRegistry of(PlanetModel model) {
        var held=model.derived(CaveRegistry.class);
        return held!=null?held:model.derive(CaveRegistry.class,new CaveRegistry(model));
    }

    public PlanetModel model() {return model;}
    public System system(Type type) {return systems.get(type);}
    /** Every registered system except the terminal ones: the carve order, then the build order, then the background. This is the list every lazy
     *  builder iterates, so it never holds {@link #FINAL_ORDER}. */
    public List<System> systems() {return all;}
    /** {@link #systems()} plus the terminal systems: the list reports, the census and the locate command read. Never use it from a lazy builder. */
    public List<System> censusSystems() {return withFinal;}
    /** The systems the census counts, in the same order (the terminal ones last). */
    public List<System> caveSystems() {return withFinal.stream().filter(s->s.type().census()).toList();}
    public boolean touches(Type type,int minX,int minZ) {return systems.get(type).touches(minX,minZ);}
    /** Every type that reaches the chunk, in carve order. Asks all of them, so it builds all of them: for reports and tests. */
    public List<Type> touching(int minX,int minZ) {
        var out=new ArrayList<Type>();
        for(var s:withFinal) if(s.type()!=Type.BACKGROUND_POROSITY&&s.touches(minX,minZ)) out.add(s.type());
        return out;
    }
    /** The first system, in carve order, that claims the block, or null. */
    public Type claimedBy(int x,int y,int z) {
        for(var s:all) if(s.type()!=Type.BACKGROUND_POROSITY&&s.claims(x,y,z)) return s.type();
        return null;
    }

    // ------------------------------------------------------------------------------------------------ helpers

    private record LostWorldSystem(PlanetModel model) implements System {
        @Override public Type type(){return Type.LOST_WORLD;}
        @Override public boolean touches(int x,int z){return !LostWorlds.of(model).nearChunk(x,z).isEmpty();}
        @Override public boolean claims(int x,int y,int z){return LostWorlds.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z){var caves=LostWorlds.of(model);return caves.claims(x,y,z)||caves.reserved(x,y,z);}
        @Override public int[] hollowSpans(int x,int z){return LostWorlds.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies(){
            // Reports only; generation and locate use bounded chunk/owner queries.
            if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return List.of();
            var caves=LostWorlds.of(model);var result=new ArrayList<Body>();
            int tiles=Math.max(1,(model.config.side()+1023)/1024);
            for(int z=0;z<tiles;z+=8)for(int x=0;x<tiles;x+=8)
                for(var body:caves.bodiesInTiles(0,x,z,Math.min(tiles-1,x+7),Math.min(tiles-1,z+7)))
                    result.add(new Body("lost_world:"+body.id,0,body.chunks));
            return List.copyOf(result);
        }
    }

    private record InterlevelAvenSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.INTERLEVEL_AVEN;}
        @Override public boolean touches(int x,int z) {return !InterlevelAvens.of(model).bodiesNear(x,z).isEmpty();}
        @Override public boolean claims(int x,int y,int z) {return InterlevelAvens.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return InterlevelAvens.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return InterlevelAvens.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return List.of();
            var caves=InterlevelAvens.of(model);var out=new ArrayList<Body>();
            int tiles=Math.max(1,(model.config.side()+1023)/1024);
            for(int z=0;z<tiles;z+=8)for(int x=0;x<tiles;x+=8)
                for(var body:caves.bodiesInTiles(0,x,z,Math.min(tiles-1,x+7),Math.min(tiles-1,z+7)))
                    out.add(new Body("interlevel_aven:"+body.id(),0,body.chunks()));
            return List.copyOf(out);
        }
    }

    private record RiverEntrenchedMeanderSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.RIVER_ENTRENCHED_MEANDER;}
        @Override public boolean touches(int x,int z) {return !RiverEntrenchedMeanders.of(model).bodiesNear(x,z).isEmpty();}
        @Override public boolean claims(int x,int y,int z) {return RiverEntrenchedMeanders.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return RiverEntrenchedMeanders.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return RiverEntrenchedMeanders.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return List.of();
            var caves=RiverEntrenchedMeanders.of(model);var out=new ArrayList<Body>();
            int tiles=Math.max(1,(model.config.side()+1023)/1024);
            for(int z=0;z<tiles;z+=8)for(int x=0;x<tiles;x+=8)
                for(var body:caves.bodiesInTiles(0,x,z,Math.min(tiles-1,x+7),Math.min(tiles-1,z+7)))
                    out.add(new Body("river_entrenched_meander:"+body.id(),body.endArc()-body.startArc(),body.chunks()));
            return List.copyOf(out);
        }
    }

    private record RiverSumpAirBellSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.RIVER_SUMP_AIR_BELL;}
        @Override public boolean touches(int x,int z) {return !RiverSumpAirBells.of(model).bodiesNear(x,z).isEmpty();}
        @Override public boolean claims(int x,int y,int z) {return RiverSumpAirBells.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return RiverSumpAirBells.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return RiverSumpAirBells.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            // Full reports only; generation and locate use bounded owner and chunk queries.
            if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return List.of();
            var caves=RiverSumpAirBells.of(model);var out=new ArrayList<Body>();
            int tiles=Math.max(1,(model.config.side()+1023)/1024);
            for(int z=0;z<tiles;z+=8)for(int x=0;x<tiles;x+=8)
                for(var body:caves.bodiesInTiles(0,x,z,Math.min(tiles-1,x+7),Math.min(tiles-1,z+7)))
                    out.add(new Body("river_sump_air_bell:"+body.id(),body.axis().getLast().arc()-body.axis().getFirst().arc(),body.chunks()));
            return List.copyOf(out);
        }
    }

    private record RiverCascadeSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.RIVER_CASCADE;}
        @Override public boolean touches(int x,int z) {return !RiverCaveCascades.of(model).bodiesNear(x,z).isEmpty();}
        @Override public boolean claims(int x,int y,int z) {return RiverCaveCascades.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return RiverCaveCascades.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return RiverCaveCascades.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            // Reports only. Locate and generation use bounded owner tiles and chunk queries instead.
            var caves=RiverCaveCascades.of(model);var out=new ArrayList<Body>();
            int tiles=Math.max(1,(model.config.side()+1023)/1024);
            if(model.config.topology()!=PlanetConfig.Topology.BOUNDED)return List.of();
            for(int z=0;z<tiles;z+=8)for(int x=0;x<tiles;x+=8)
                for(var body:caves.bodiesInTiles(0,x,z,Math.min(tiles-1,x+7),Math.min(tiles-1,z+7)))
                    out.add(new Body("river_cascade:"+body.id(),body.length(),body.chunks()));
            return List.copyOf(out);
        }
    }

    private record RiverCavernSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.RIVER_CAVERN;}
        @Override public boolean touches(int x,int z) {return RiverCaveFeatures.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return RiverCaveFeatures.of(model).claims(x,y,z)
                &&RiverCaveDeltas.of(model).code(x,y,z)==RiverCaveDeltas.Block.KEEP;}
        @Override public boolean owns(int x,int y,int z) {return RiverCaveFeatures.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return RiverCaveDeltas.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            return RiverCaveFeatures.of(model).bodies().stream().map(b->
                    new Body("river_cavern:"+b.type().name().toLowerCase(java.util.Locale.ROOT)+":"+b.id(),b.length(),b.chunks())).toList();
        }
    }

    private record SteamSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.STEAM_CAVE;}
        @Override public boolean touches(int x,int z) {return SteamCaves.mayTouch(model,x,z)&&SteamCaves.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return SteamCaves.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return SteamCaves.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return SteamCaves.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            return SteamCaves.of(model).bodies().stream().map(b->new Body("steam_cave:"+b.id(),b.length(),b.chunks())).toList();
        }
    }

    /** VC-4. The magma chambers under the volcanoes ({@link MagmaChambers}): a lava lake under a roof, a winding conduit up to a plug under the crater, and for a
     *  shield or a rift field a walkable dike to the lava tubes. {@code claims} is the family's void (air, the pool, the lava throat); {@code owns} adds the seal,
     *  shell, plug and conduit lining but not the tuff and calcite halo, which is decoration over solid rock only. */
    private record MagmaChamberSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.MAGMA_CHAMBER;}
        @Override public boolean touches(int x,int z) {var c=MagmaChambers.of(model);return c.mayTouch(x,z)&&c.touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {var c=MagmaChambers.of(model);return c.mayTouch(x,z)&&c.claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {
            var c=MagmaChambers.of(model);if(!c.mayTouch(x,z)) return false;
            var code=c.code(x,y,z);
            return code!=MagmaChambers.Code.KEEP&&code!=MagmaChambers.Code.HALO_TUFF&&code!=MagmaChambers.Code.HALO_CALCITE;
        }
        @Override public int[] hollowSpans(int x,int z) {
            var c=MagmaChambers.of(model);if(!c.mayTouch(x,z)) return EMPTY;
            var spans=new ArrayList<int[]>();
            for(var b:c.nearChunk(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16)) {
                boolean column=b.chamberColumn(x,z)
                        ||b.conduit!=null&&x>=b.conduit.minX&&x<=b.conduit.maxX&&z>=b.conduit.minZ&&z<=b.conduit.maxZ
                        ||b.dike!=null&&x>=b.dike.minX&&x<=b.dike.maxX&&z>=b.dike.minZ&&z<=b.dike.maxZ;
                if(!column) continue;
                int start=Integer.MIN_VALUE;
                for(int y=b.minY;y<=b.maxY+1;y++) {
                    boolean hollow=y<=b.maxY&&b.code(x,y,z).hollow();
                    if(hollow&&start==Integer.MIN_VALUE) start=y;
                    else if(!hollow&&start!=Integer.MIN_VALUE) {spans.add(new int[]{start,y-1});start=Integer.MIN_VALUE;}
                }
            }
            spans.sort(Comparator.comparingInt(s->s[0]));
            var out=new ArrayList<int[]>();
            for(var s:spans) {
                if(!out.isEmpty()&&s[0]<=out.getLast()[1]+1) out.getLast()[1]=Math.max(out.getLast()[1],s[1]);else out.add(s.clone());
            }
            int[] flat=new int[out.size()*2];
            for(int i=0;i<out.size();i++) {flat[2*i]=out.get(i)[0];flat[2*i+1]=out.get(i)[1];}
            return flat;
        }
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var b:MagmaChambers.of(model).bodies()) out.add(new Body("magma_chamber:"+b.id,0,b.chunks()));
            return out;
        }
    }

    /** VU-B1. The Volcanic Depths ({@link VolcanicDepths}): the hall of a live chamber dressed, its fissures, chimney and gallery. The hall's own air and lake stay the MAGMA_CHAMBER
     *  system's; this system claims the hall's air and shell for the biome, and owns the voids it added (fissures, chimney, gallery, window room) with their 3-block shell and the
     *  dressing cells. It must never consult BEAR_DEN (the terminal system rule). */
    private record VolcanicDepthsSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.VOLCANIC_DEPTHS;}
        @Override public boolean touches(int x,int z) {return VolcanicDepths.mayTouch(model,x,z)&&VolcanicDepths.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return VolcanicDepths.mayTouch(model,x,z)&&VolcanicDepths.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return VolcanicDepths.mayTouch(model,x,z)&&VolcanicDepths.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return VolcanicDepths.mayTouch(model,x,z)?VolcanicDepths.of(model).hollowSpans(x,z):EMPTY;}
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var b:VolcanicDepths.of(model).bodies()) out.add(new Body("volcanic_depths:"+b.id,0,b.chunks()));
            return out;
        }
    }

    private record FumaroleIceSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.FUMAROLE_ICE_CAVE;}
        @Override public boolean touches(int x,int z) {return FumaroleIceCaves.mayTouch(model,x,z)&&FumaroleIceCaves.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return FumaroleIceCaves.mayTouch(model,x,z)&&FumaroleIceCaves.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return FumaroleIceCaves.mayTouch(model,x,z)&&FumaroleIceCaves.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return FumaroleIceCaves.mayTouch(model,x,z)?FumaroleIceCaves.of(model).hollowSpans(x,z):EMPTY;}
        @Override public List<Body> bodies() {
            return FumaroleIceCaves.of(model).bodies().stream().map(b->new Body("fumarole_ice_cave:"+b.id,b.length,b.chunks())).toList();
        }
    }

    private record FlankMarginSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.FLANK_MARGIN_CAVE;}
        @Override public boolean touches(int x,int z) {return FlankMarginCaves.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return FlankMarginCaves.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return FlankMarginCaves.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return FlankMarginCaves.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            return FlankMarginCaves.of(model).bodies().stream()
                    .map(body->new Body("flank_margin_cave:"+body.id(),body.length(),body.chunks())).toList();
        }
    }

    private record VolcanicSystem(PlanetModel model,Type type,VolcanicCaves.Type family) implements System {
        @Override public boolean touches(int x,int z) {return VolcanicCaves.mayTouch(model,x,z)&&VolcanicCaves.of(model).touches(family,x,z);}
        @Override public boolean claims(int x,int y,int z) {return VolcanicCaves.of(model).claims(family,x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return VolcanicCaves.of(model).owns(family,x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return VolcanicCaves.of(model).hollowSpans(family,x,z);}
        @Override public List<Body> bodies() {
            return VolcanicCaves.of(model).bodies(family).stream()
                    .map(body->new Body(type.tag+":"+body.id(),body.length(),body.chunks())).toList();
        }
    }

    private record SeaCaveSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.SEA_CAVE;}
        @Override public boolean touches(int x,int z) {return SeaCaves.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return SeaCaves.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return SeaCaves.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return SeaCaves.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            return SeaCaves.of(model).bodies().stream()
                    .map(body->new Body("sea_cave:"+body.id(),body.length(),body.chunks())).toList();
        }
    }

    private record SeaCaveExtensionSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.SEA_CAVE_EXTENSION;}
        @Override public boolean touches(int x,int z) {return SeaCaveExtensions.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return SeaCaveExtensions.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return SeaCaveExtensions.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return SeaCaveExtensions.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            return SeaCaveExtensions.of(model).bodies().stream()
                    .map(body->new Body("sea_cave_extension:"+body.id(),body.length(),body.chunks())).toList();
        }
    }

    private record RockArchSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.ROCK_ARCH;}
        @Override public boolean touches(int x,int z) {return RockArches.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return RockArches.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return RockArches.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return RockArches.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            return RockArches.of(model).bodies().stream()
                    .map(body->new Body("rock_arch:"+body.id(),body.length(),body.chunks())).toList();
        }
    }

    private record GlacierSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.GLACIER_CAVE;}
        @Override public boolean touches(int x,int z) {return GlacierCaves.mayTouch(model,x,z)
                &&(GlacierCaves.of(model).touches(x,z)||GlacierCaveBranches.of(model).touches(x,z)
                ||FirnCavities.of(model).touches(x,z));}
        @Override public boolean claims(int x,int y,int z) {return GlacierCaves.of(model).claims(x,y,z)
                ||GlacierCaveBranches.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return GlacierCaves.of(model).owns(x,y,z)
                ||GlacierCaveBranches.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {
            int[] a=GlacierCaves.of(model).hollowSpans(x,z),b=GlacierCaveBranches.of(model).hollowSpans(x,z);
            if(a.length==0)return b;if(b.length==0)return a;
            int lo=Math.min(a[0],b[0]),hi=Math.max(a[a.length-1],b[b.length-1]);int[] out=new int[(hi-lo+1)*2];int n=0,start=Integer.MIN_VALUE;
            for(int y=lo;y<=hi+1;y++){boolean in=y<=hi&&(contains(a,y)||contains(b,y));if(in&&start==Integer.MIN_VALUE)start=y;
                else if(!in&&start!=Integer.MIN_VALUE){out[n++]=start;out[n++]=y-1;start=Integer.MIN_VALUE;}}
            return java.util.Arrays.copyOf(out,n);
        }
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();for(var body:GlacierCaves.of(model).bodies())out.add(new Body("glacier_cave:"+body.id(),body.length(),body.chunks()));
            for(var body:GlacierCaveBranches.of(model).bodies())out.add(new Body("glacier_branch:"+body.id(),body.length(),body.chunks()));
            for(var body:FirnCavities.of(model).bodies())out.add(new Body("firn_cavity:"+body.id(),body.cells().size(),body.chunks()));return List.copyOf(out);
        }
        private static boolean contains(int[] spans,int y){for(int i=0;i<spans.length;i+=2)if(y>=spans[i]&&y<=spans[i+1])return true;return false;}
    }

    private record SandstoneSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.SANDSTONE_CAVE;}
        @Override public boolean touches(int x,int z) {return SandstoneCaves.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return SandstoneCaves.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return SandstoneCaves.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return SandstoneCaves.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var b:SandstoneCaves.of(model).bodies())
                out.add(new Body(type().tag+"_"+b.id(),b.length(),b.chunks()));
            return List.copyOf(out);
        }
    }

    private record HypogeneSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.HYPOGENE_CAVE;}
        @Override public boolean touches(int x,int z) {return HypogeneCaves.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return HypogeneCaves.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return HypogeneCaves.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return HypogeneCaves.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var b:HypogeneCaves.of(model).bodies())
                out.add(new Body(type().tag+"_"+b.id(),b.length(),b.chunks()));
            return List.copyOf(out);
        }
    }

    private record TravertineSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.TRAVERTINE_CAVE;}
        @Override public boolean touches(int x,int z) {return TravertineCaves.of(model).touches(x,z);}
        @Override public boolean claims(int x,int y,int z) {return TravertineCaves.of(model).claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return TravertineCaves.of(model).owns(x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return TravertineCaves.of(model).hollowSpans(x,z);}
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var b:TravertineCaves.of(model).bodies())
                out.add(new Body(type().tag+"_"+b.id(),b.length(),b.chunks()));
            return List.copyOf(out);
        }
    }

    private record MechanicalSystem(PlanetModel model,Type type,MechanicalCaves.Type family) implements System {
        /** Lazy until the system is built for something else (claims, hollow spans): the answer is the same either way ({@link MechanicalCaves.Lazy}), but a siting or
         *  an earlier system's ownership check no longer pays the planet-wide scan to learn that a chunk is free. */
        @Override public boolean touches(int x,int z) {
            var built=model.derived(MechanicalCaves.class);
            return built!=null?built.touches(family,x,z):MechanicalCaves.lazy(model).touches(family,x,z);
        }
        @Override public boolean claims(int x,int y,int z) {return MechanicalCaves.of(model).claims(family,x,y,z);}
        @Override public int[] hollowSpans(int x,int z) {return MechanicalCaves.of(model).hollowSpans(family,x,z);}
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var b:MechanicalCaves.of(model).bodies(family)) out.add(new Body(type.tag+"_"+Long.toUnsignedString(b.id()),b.length(),b.chunks()));
            return List.copyOf(out);
        }
    }
    static int[] spans(int lo,int hi,IntPredicate cell) {
        int[] out=null;int n=0,start=Integer.MIN_VALUE;
        for(int y=lo;y<=hi;y++) {
            boolean in=cell.test(y);
            if(in&&start==Integer.MIN_VALUE) start=y;
            else if(!in&&start!=Integer.MIN_VALUE) {
                if(out==null) out=new int[4];else if(n==out.length) out=Arrays.copyOf(out,n*2);
                out[n++]=start;out[n++]=y-1;start=Integer.MIN_VALUE;
            }
        }
        if(start!=Integer.MIN_VALUE) {
            if(out==null) out=new int[2];else if(n==out.length) out=Arrays.copyOf(out,n+2);
            out[n++]=start;out[n++]=hi;
        }
        return out==null?EMPTY:Arrays.copyOf(out,n);
    }
    private static void disc(Set<Long> out,double x,double z,double radius) {
        int x0=(int)Math.floor((x-radius)/16),x1=(int)Math.floor((x+radius)/16),z0=(int)Math.floor((z-radius)/16),z1=(int)Math.floor((z+radius)/16);
        for(int cz=z0;cz<=z1;cz++) for(int cx=x0;cx<=x1;cx++) {
            // The chunk's nearest point to the centre, so the set is a disc of chunks and not the box round it.
            double nx=Math.max(cx*16,Math.min(x,cx*16+15)),nz=Math.max(cz*16,Math.min(z,cz*16+15));
            if(Math.hypot(nx-x,nz-z)<=radius) out.add(chunk(cx,cz));
        }
    }
    /** Every chunk within {@code pad} blocks of a polyline of world points, sampled every eight blocks. */
    private static void along(Set<Long> out,double[] xs,double[] zs,int n,double pad) {
        for(int i=0;i<n;i++) {
            disc(out,xs[i],zs[i],pad);
            if(i==0) continue;
            double dx=xs[i]-xs[i-1],dz=zs[i]-zs[i-1];
            int steps=(int)Math.ceil(Math.hypot(dx,dz)/8);
            for(int k=1;k<steps;k++) disc(out,xs[i-1]+dx*k/steps,zs[i-1]+dz*k/steps,pad);
        }
    }
    private static void box(Set<Long> out,int minX,int maxX,int minZ,int maxZ) {
        for(int cz=Math.floorDiv(minZ,16);cz<=Math.floorDiv(maxZ,16);cz++) for(int cx=Math.floorDiv(minX,16);cx<=Math.floorDiv(maxX,16);cx++) out.add(chunk(cx,cz));
    }

    // ------------------------------------------------------------------------------------------------ the adapters

    private record CaveRiverSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.CAVE_RIVER;}
        /** The cave rivers have no chunk gate of their own: the generator asks every column. This asks the same columns. */
        @Override public boolean touches(int minX,int minZ) {
            var rivers=model.caveRivers();
            for(int z=0;z<16;z++) for(int x=0;x<16;x++) {
                var c=rivers.column(minX+x,minZ+z);
                if(c!=null&&c.carves()) return true;
            }
            return false;
        }
        @Override public boolean claims(int x,int y,int z) {return hollow(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {
            var c=model.caveRivers().column(bx,bz);
            if(c==null||!c.carves()) return EMPTY;
            return spans(c.minY,c.maxY,y->{var b=c.at(y);return b==CaveRivers.Block.AIR||b==CaveRivers.Block.WATER||b==CaveRivers.Block.FALLING;});
        }
        @Override public List<Body> bodies() {
            var rivers=model.caveRivers();var out=new ArrayList<Body>();
            for(var r:rivers.all()) {
                int n=r.vertices();double[] xs=new double[n],zs=new double[n];double pad=0;
                for(int i=0;i<n;i++) {
                    var w=rivers.world(r.face(),r.x(i),r.z(i));xs[i]=w[0];zs[i]=w[1];
                    pad=Math.max(pad,Math.max(r.half(i),r.side(i)));
                }
                var chunks=new HashSet<Long>();along(chunks,xs,zs,n,pad+24);
                double length=r.length();
                for(var branch:r.branches()) {
                    int count=branch.vertices();double[] bx=new double[count],bz=new double[count];double branchPad=0;
                    for(int i=0;i<count;i++) {
                        var w=rivers.world(r.face(),branch.x(i),branch.z(i));bx[i]=w[0];bz[i]=w[1];
                        branchPad=Math.max(branchPad,branch.half(i));
                    }
                    // Includes its side galleries, head-shaft flare and containment; exact claims still use column codes.
                    along(chunks,bx,bz,count,branchPad+24);length+=branch.length();
                }
                out.add(new Body(Long.toHexString(r.id()),length,Set.copyOf(chunks)));
            }
            return out;
        }
    }

    private record AnchialineSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.ANCHIALINE;}
        @Override public boolean touches(int minX,int minZ) {return model.anchialineCaves().touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z) {return model.anchialineCaves().claims(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {
            var c=model.anchialineCaves().column(bx,bz);
            if(c==null||!c.touched) return EMPTY;
            return spans(c.minY,c.maxY,c::open);
        }
        @Override public List<Body> bodies() {
            var caves=model.anchialineCaves();var out=new ArrayList<Body>();
            for(var c:caves.all()) {
                int n=c.nx.length;double[] xs=new double[n],zs=new double[n];
                for(int i=0;i<n;i++) {var w=caves.world(c.face,c.nx[i],c.nz[i]);xs[i]=w[0];zs[i]=w[1];}
                var chunks=new HashSet<Long>();along(chunks,xs,zs,n,AnchialineCaves.ROOM_MAX+AnchialineCaves.HALF_MAX+24);
                out.add(new Body(Long.toHexString(c.id),c.length,chunks));
            }
            return out;
        }
    }

    private record BlueHoleSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.BLUE_HOLE;}
        @Override public boolean touches(int minX,int minZ) {return model.blueHoles().touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z) {return model.blueHoles().claims(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {
            var c=model.blueHoles().column(bx,bz);
            if(c==null) return EMPTY;
            return spans(c.minY,c.maxY,c::hole);
        }
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var h:model.blueHoles().holes()) {
                var chunks=new HashSet<Long>();disc(chunks,h.x,h.z,h.reach+8);
                out.add(new Body("h"+h.id,0,chunks));
            }
            return out;
        }
    }

    private record TiankengSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.TIANKENG;}
        @Override public boolean touches(int minX,int minZ) {return model.tiankengs().touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z) {return model.tiankengs().claims(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {
            var c=model.tiankengs().column(bx,bz);
            if(c==null) return EMPTY;
            return spans(c.minY,c.maxY,c::air);
        }
        @Override public List<Body> bodies() {
            var pits=model.tiankengs();var out=new ArrayList<Body>();
            for(var p:pits.all()) {
                var w=pits.world(p);var chunks=new HashSet<Long>();disc(chunks,w[0],w[1],p.reach+8);
                out.add(new Body(Long.toHexString(p.id),0,chunks));
            }
            return out;
        }
    }

    private record TowerKarstSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.TOWER_KARST;}
        @Override public boolean touches(int minX,int minZ) {return model.towerKarst.touches(minX,minZ);}
        /** The tower karst has no claim of its own (its biome is a ground biome, not a cave's): the void it cuts. */
        @Override public boolean claims(int x,int y,int z) {return hollow(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {
            var c=model.towerKarst.column(bx,bz);
            if(c==null||!c.undercut()&&!c.hasCave()) return EMPTY;
            return spans(c.lo(),c.hi(),y->{var l=c.carve(y);return l==TowerKarst.Lay.AIR||l==TowerKarst.Lay.WATER;});
        }
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var f:model.towerKarst.fields()) {
                var chunks=new HashSet<Long>();disc(chunks,f.x(),f.z(),f.reach());
                out.add(new Body("f"+f.id(),0,chunks));
            }
            return out;
        }
    }

    private record LavaTubeSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.LAVA_TUBE;}
        @Override public boolean touches(int minX,int minZ) {return model.lavaTubes().touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z) {return model.lavaTubes().claims(x,y,z);}
        @Override public boolean owns(int x,int y,int z) {return model.lavaTubes().code(x,y,z)!=LavaTubes.Block.KEEP;}
        @Override public int[] hollowSpans(int bx,int bz) {
            var codes=model.lavaTubes().codes(Math.floorDiv(bx,16)*16,Math.floorDiv(bz,16)*16);
            if(codes.empty()) return EMPTY;
            return spans(codes.minY,codes.maxY,y->codes.at(bx,y,bz).interior());
        }
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var n:model.lavaTubes().networks()) {
                var tubes=n.tubes();
                if(tubes.isEmpty()) continue;
                double length=0;var chunks=new HashSet<Long>();
                for(var t:tubes) {
                    length+=t.length;
                    int m=t.vertices();double[] xs=new double[m],zs=new double[m];
                    for(int i=0;i<m;i++) {xs[i]=t.x(i);zs[i]=t.z(i);}
                    along(chunks,xs,zs,m,LavaTubes.MAX_HALF+LavaTubes.SHELL+4);
                }
                out.add(new Body("n"+n.id,length,chunks));
            }
            return out;
        }
    }

    private record SaltSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.SALT_CAVE;}
        @Override public boolean touches(int minX,int minZ) {return model.saltCaves().touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z) {return model.saltCaves().claims(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {
            var in=model.saltCaves().in(Math.floorDiv(bx,16)*16,Math.floorDiv(bz,16)*16);
            if(in.isEmpty()) return EMPTY;
            int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
            for(var c:in) if(bx>=c.minX&&bx<=c.maxX&&bz>=c.minZ&&bz<=c.maxZ) {lo=Math.min(lo,c.minY);hi=Math.max(hi,c.maxY);}
            if(lo>hi) return EMPTY;
            return spans(lo,hi,y->{for(var c:in) if(c.contains(bx,y,bz)&&c.code(bx,y,bz).interior()) return true;return false;});
        }
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var c:model.saltCaves().caves()) {
                var chunks=new HashSet<Long>();box(chunks,c.minX,c.maxX,c.minZ,c.maxZ);
                out.add(new Body("c"+c.id,c.galleryLength(),chunks));
            }
            return out;
        }
    }

    private record IceSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.ICE_CAVE;}
        @Override public boolean touches(int minX,int minZ) {return model.iceCaves().touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z) {return model.iceCaves().claims(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {
            var in=model.iceCaves().in(Math.floorDiv(bx,16)*16,Math.floorDiv(bz,16)*16);
            if(in.isEmpty()) return EMPTY;
            int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
            for(var c:in) if(bx>=c.minX&&bx<=c.maxX&&bz>=c.minZ&&bz<=c.maxZ) {lo=Math.min(lo,c.minY);hi=Math.max(hi,c.maxY);}
            if(lo>hi) return EMPTY;
            return spans(lo,hi,y->{for(var c:in) if(c.contains(bx,y,bz)&&c.code(bx,y,bz).interior()) return true;return false;});
        }
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var c:model.iceCaves().caves()) {
                var chunks=new HashSet<Long>();box(chunks,c.minX,c.maxX,c.minZ,c.maxZ);
                out.add(new Body("c"+c.id,c.length,chunks));
            }
            return out;
        }
    }

    private record CrystalSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.CRYSTAL_CAVE;}
        @Override public boolean touches(int minX,int minZ) {return model.crystalCaves().touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z) {return model.crystalCaves().claims(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {
            var in=model.crystalCaves().in(Math.floorDiv(bx,16)*16,Math.floorDiv(bz,16)*16);
            if(in.isEmpty()) return EMPTY;
            int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
            for(var c:in) if(bx>=c.minX&&bx<=c.maxX&&bz>=c.minZ&&bz<=c.maxZ) {lo=Math.min(lo,c.minY);hi=Math.max(hi,c.maxY);}
            if(lo>hi) return EMPTY;
            return spans(lo,hi,y->{for(var c:in) if(c.contains(bx,y,bz)&&c.code(bx,y,bz).interior()) return true;return false;});
        }
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var c:model.crystalCaves().chambers()) {
                var chunks=new HashSet<Long>();box(chunks,c.minX,c.maxX,c.minZ,c.maxZ);
                out.add(new Body("c"+c.id,c.length,chunks));
            }
            return out;
        }
    }

    private record MercurySystem(PlanetModel model) implements System {
        @Override public Type type(){return Type.MERCURY_CAVE;}
        @Override public boolean touches(int minX,int minZ){return model.mercuryCaves().touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z){return model.mercuryCaves().galleryClaims(x,y,z);}
        @Override public boolean owns(int x,int y,int z){return model.mercuryCaves().owns(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {
            var in=model.mercuryCaves().in(Math.floorDiv(bx,16)*16,Math.floorDiv(bz,16)*16);
            if(in.isEmpty())return EMPTY;int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
            for(var cave:in)if(bx>=cave.minX&&bx<=cave.maxX&&bz>=cave.minZ&&bz<=cave.maxZ){lo=Math.min(lo,cave.minY);hi=Math.max(hi,cave.maxY);}
            if(lo>hi)return EMPTY;
            return spans(lo,hi,y->{for(var cave:in)if(cave.claims(bx,y,bz))return true;return false;});
        }
        @Override public List<Body> bodies() {
            var out=new ArrayList<Body>();
            for(var cave:model.mercuryCaves().chambers()) {
                var chunks=new HashSet<Long>();box(chunks,cave.minX,cave.maxX,cave.minZ,cave.maxZ);
                out.add(new Body("c"+cave.id,0,chunks));
            }
            return out;
        }
    }

    /** The speleogenesis solver, as carved: the chunk gate, the claim and the spans are the CARVE's ({@link SolverCarve}: the wall noise, the clip to the
     *  true ground, the entrances and the water as laid), not the solver's plan ({@link CaveSolver#hollowSpans}), which stays its own contract. The
     *  solver is held by the planet and built whole on the first question (about a second on MEDIUM). */
    private record SolverSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.SOLVER;}
        @Override public boolean owns(int x,int y,int z) {
            var v=SolverCarve.of(model).volume(Math.floorDiv(x,16)*16,Math.floorDiv(z,16)*16);
            return v!=null&&v.code(x,y,z)!=SolverCarve.KEEP;
        }
        @Override public boolean touches(int minX,int minZ) {return SolverCarve.of(model).touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z) {return hollow(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {
            var v=SolverCarve.of(model).volume(Math.floorDiv(bx,16)*16,Math.floorDiv(bz,16)*16);
            return v==null?EMPTY:v.spans(bx,bz);
        }
        @Override public List<Body> bodies() {
            var solver=CaveSolver.of(model);var out=new ArrayList<Body>();
            var shaftsOf=new java.util.HashMap<Integer,List<Integer>>();
            for(int s:solver.shaftSegments()) shaftsOf.computeIfAbsent(solver.system(s),k->new ArrayList<>()).add(s);
            for(var n:solver.systems()) {
                var chunks=new HashSet<Long>();double length=0;
                var segs=new ArrayList<Integer>();
                for(int s=n.from;s<n.to;s++) segs.add(s);
                segs.addAll(shaftsOf.getOrDefault(n.id,List.of()));
                for(int s:segs) {
                    int a=solver.vertexA(s),b=solver.vertexB(s);
                    double pad=Math.max(solver.halfWidth(a),solver.halfWidth(b))+1+SolverCarve.MARGIN;
                    along(chunks,new double[]{solver.vx(a),solver.vx(b)},new double[]{solver.vz(a),solver.vz(b)},2,pad);
                    length+=solver.planLength(s);
                }
                out.add(new Body("n"+n.id,length,chunks));
            }
            return out;
        }
    }
    private record BrinePoolSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.BRINE_POOL;}
        @Override public boolean touches(int minX,int minZ) {return model.brinePools().touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z) {return model.brinePools().claims(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {return EMPTY;}
    }
    private record SlotCanyonSystem(PlanetModel model) implements System {
        @Override public Type type() {return Type.SLOT_CANYON;}
        @Override public boolean touches(int minX,int minZ) {return model.slotCanyons().touches(minX,minZ);}
        @Override public boolean claims(int x,int y,int z) {return model.slotCanyons().claims(x,y,z);}
        @Override public int[] hollowSpans(int bx,int bz) {return EMPTY;}
    }
    /** Vanilla's noise caves: a density function the noise chunk samples, with no box, no claim and no body. */
    private record BackgroundSystem() implements System {
        @Override public Type type() {return Type.BACKGROUND_POROSITY;}
        @Override public boolean touches(int minX,int minZ) {return true;}
        @Override public boolean claims(int x,int y,int z) {return false;}
        @Override public int[] hollowSpans(int bx,int bz) {return EMPTY;}
    }
}
