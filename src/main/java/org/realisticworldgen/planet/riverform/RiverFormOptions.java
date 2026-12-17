package org.realisticworldgen.planet.riverform;

/** RIVER-REALISM 6.7: the switches of the new river form. A {@code PlanetModel} BUILD option, deliberately NOT a field of
 *  {@code PlanetConfig} or {@code PlanetStore} (that would touch 276 constructor calls in 158 files and the manifest
 *  equality): a test builds both variants in one JVM, and production always builds with {@link #PRODUCTION}. The options are
 *  part of the {@code FineTileStore} key, so test variants never share tile files. There is no switch byte and no system
 *  property.
 *
 *  <p>With every switch off the planet is {@code main}'s at the merge base bit for bit ({@code PlanformNeutralityTests}).
 *  Every code path a river-realism task adds obeys these switches.
 *
 *  @param planform        meandering planform, cut loops, threads and tributary tails (switches on at RR-13b)
 *  @param headwaters      headwater kinds, rills, the narrower creek law (switches on at RR-7)
 *  @param exactProjection test flag: the far-field shortcut of the overlay projection is off, for completeness tests
 *  @param confluence      a tributary ends on its own chord and yields ownership inside the wetted core of the river it runs into
 *  @param valleyFloors    RIVER-TYPES-V2 VF-2a: build the per-reach valley-floor tables ({@code ValleyFloors}) in both
 *                         {@code PlanetModel} constructors. On in {@link #PRODUCTION} since VF-3: FineErosion writes each floor as a
 *                         planed start surface (design 3.3) and the surface painter lays alluvium on it. */
public record RiverFormOptions(boolean planform,boolean headwaters,boolean exactProjection,boolean confluence,boolean valleyFloors) {
    /** Confluence and the valley-floor tables off: what every call that predates both switches means. */
    public RiverFormOptions(boolean planform,boolean headwaters,boolean exactProjection) {this(planform,headwaters,exactProjection,false,false);}
    /** The four-switch constructor of the confluence fix: the valley-floor tables stay off. */
    public RiverFormOptions(boolean planform,boolean headwaters,boolean exactProjection,boolean confluence) {this(planform,headwaters,exactProjection,confluence,false);}
    /** Everything off: {@code main}'s planet at the merge base. */
    public static final RiverFormOptions OFF=new RiverFormOptions(false,false,false,false,false);
    /** What a real world is built with. RR-7 turned {@code headwaters} on (the discharge ramp and the wetted width law); RR-13b
     *  turns {@code planform} on, by editing this one constant on {@code rr/gen}. */
    public static final RiverFormOptions PRODUCTION=new RiverFormOptions(false,true,false,true,true);
    /** The production switches with the valley-floor tables built (tests, tools and the census); VF-3 made it what production is. */
    public static final RiverFormOptions PRODUCTION_WITH_FLOORS=PRODUCTION;
    /** The production switches with the valley floors NOT realised (the before side of VF-3's pictures and cost report). */
    public static final RiverFormOptions PRODUCTION_NO_FLOORS=new RiverFormOptions(false,true,false,true,false);
}
