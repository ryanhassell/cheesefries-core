package org.realisticworldgen.planet;

/**
 * Vertical habitat classification for the final cave-river volume and its accepted large features.
 * A cascade gorge or deep lake is reported only where an accepted physical feature owns actual final voxels;
 * ordinary authored steps remain flowing passage. A sheltered accepted lake in suitable present climate is a
 * glowworm-lake environment throughout its bounded volume; {@link Zone#GLOWWORM_ROOF} marks the narrower
 * roof-shell blocks where a colony can actually hang.
 */
public final class RiverCaveHabitats {
    public enum Type {NONE,FLOWING_PASSAGE,FLOODED_SUMP,CASCADE_GORGE,ENTRANCE_PIT,DEEP_LAKE,GLOWWORM_LAKE,SEDIMENT_DELTA,ENTRENCHED_MEANDER}
    public enum Zone {
        NONE,PASSAGE_AIR,FLOWING_WATER,AIR_BELL,FLOODED_SUMP_WATER,SUMP_WALL,
        LARGE_LAKE_AIR,LARGE_LAKE_WATER,LARGE_LAKE_BANK,LARGE_LAKE_ROOF,
        PLUNGE_POOL,FALL_SPRAY_ZONE,PIT_AIR,PIT_POOL,GLOWWORM_ROOF,DELTA_BAR,DELTA_CHANNEL,DELTA_AIR,
        MEANDER_PASSAGE,MEANDER_BANK_ROUTE,MEANDER_WALL
    }
    /** Immutable result for one final world voxel. Discharge is precipitation-weighted catchment accumulation,
     *  not cubic metres per second. */
    public record Habitat(Type type,Zone zone,long courseId,long featureId,double discharge,
                          int head,double airExchange) {
        public Habitat(Type type,Zone zone,long courseId,long featureId,double discharge) {
            this(type,zone,courseId,featureId,discharge,Integer.MIN_VALUE,Double.NaN);
        }
        public boolean present(){return type!=Type.NONE;}
    }

    /** An accepted transported-sediment body now owns supported bars and two final-water routes. */
    public static final boolean SEDIMENT_DELTA_IMPLEMENTED=true;
    private static final Habitat NONE=new Habitat(Type.NONE,Zone.NONE,0,0,0);
    private static final int[][] HORIZONTAL={{1,0},{-1,0},{0,1},{0,-1}};

    private final PlanetModel model;
    private final CaveRivers rivers;
    private final RiverCaveFeatures features;
    private final RiverSumpAirBells airBells;
    private final RiverEntrenchedMeanders meanders;
    private final RiverCaveCascades cascades;
    private final RiverCaveDeltas deltas;

    private RiverCaveHabitats(PlanetModel model) {
        this.model=model;
        rivers=model.caveRivers();
        features=RiverCaveFeatures.of(model);
        airBells=RiverSumpAirBells.of(model);
        meanders=RiverEntrenchedMeanders.of(model);
        cascades=RiverCaveCascades.of(model);
        deltas=RiverCaveDeltas.of(model);
    }
    public static RiverCaveHabitats of(PlanetModel model) {
        var held=model.derived(RiverCaveHabitats.class);
        return held!=null?held:model.derive(RiverCaveHabitats.class,new RiverCaveHabitats(model));
    }

    /** Classifies one block in final world coordinates. The lookup uses only the lazy per-chunk feature and river caches. */
    public Habitat at(int x,int y,int z) {
        if(!rivers.mayHaveHabitat(x,z))return NONE;
        // Classification follows final carve ownership, including supported banks and protective shell.
        var meander=meanderOwner(x,y,z);
        if(meander!=null) {
            var code=meander.volume().at(x,y,z);
            var zone=code==RiverEntrenchedMeanders.Block.AIR
                    ?meander.onDryRoute(x,y,z)?Zone.MEANDER_BANK_ROUTE:Zone.MEANDER_PASSAGE
                    :Zone.MEANDER_WALL;
            var axis=meander.axis().stream().min(java.util.Comparator.comparingLong(p->
                    (long)(p.x()-x)*(p.x()-x)+(long)(p.z()-z)*(p.z()-z))).orElseThrow();
            return new Habitat(Type.ENTRENCHED_MEANDER,zone,meander.courseId(),meander.id(),meander.discharge(),axis.level(),Double.NaN);
        }
        // Air bells follow the older river families and own their exact final volume.
        var airBell=airBellOwner(x,y,z);
        if(airBell!=null)return airBell(airBell,airBell.volume().at(x,y,z));
        // RIVER_CASCADE is carved and settled after RIVER_CAVERN. Its complete owned volume therefore has priority
        // over a parent chamber or delta at the rare shared shell/bank cell, matching the final block pass order.
        var cascade=cascadeOwner(x,y,z);
        if(cascade!=null)return cascade(cascade,cascade.volume().at(x,y,z),y);
        var featureCode=features.code(x,y,z);
        var delta=deltas.deltaAt(x,z);
        if(delta!=null) {
            if(deltas.code(x,y,z)==RiverCaveDeltas.Block.SEDIMENT)
                return new Habitat(Type.SEDIMENT_DELTA,Zone.DELTA_BAR,delta.courseId(),delta.id(),delta.discharge());
            if(delta.channels().contains(columnKey(x,z))&&y<=delta.head()
                    &&(featureCode==RiverCaveFeatures.Block.WATER||featureCode==RiverCaveFeatures.Block.FALLING))
                return new Habitat(Type.SEDIMENT_DELTA,Zone.DELTA_CHANNEL,delta.courseId(),delta.id(),delta.discharge());
            if(y>delta.head()&&y<=delta.head()+3&&featureCode==RiverCaveFeatures.Block.AIR)
                return new Habitat(Type.SEDIMENT_DELTA,Zone.DELTA_AIR,delta.courseId(),delta.id(),delta.discharge());
        }
        if(featureCode!=RiverCaveFeatures.Block.KEEP) {
            var body=featureOwner(x,y,z,featureCode);
            if(body!=null) return feature(body,featureCode,x,y,z);
            return NONE;
        }
        var column=rivers.column(x,z);if(column==null)return NONE;
        return switch(column.at(y)) {
            case AIR->new Habitat(Type.FLOWING_PASSAGE,Zone.PASSAGE_AIR,column.courseId,0,column.river.discharge());
            case WATER,FALLING->new Habitat(Type.FLOWING_PASSAGE,Zone.FLOWING_WATER,column.courseId,0,column.river.discharge());
            default->NONE;
        };
    }

    public Type typeAt(int x,int y,int z){return at(x,y,z).type();}

    private RiverEntrenchedMeanders.Body meanderOwner(int x,int y,int z) {
        RiverEntrenchedMeanders.Body best=null;
        for(var body:meanders.bodiesNear(x,z))if(body.volume().at(x,y,z)!=RiverEntrenchedMeanders.Block.KEEP
                &&(best==null||body.id()<best.id()))best=body;
        return best;
    }

    private static Habitat airBell(RiverSumpAirBells.Body body,RiverSumpAirBells.Block code) {
        var zone=switch(code) {
            case AIR->Zone.AIR_BELL;
            case WATER->Zone.FLOODED_SUMP_WATER;
            case SHELL,FLOOR->Zone.SUMP_WALL;
            default->Zone.NONE;
        };
        // The air pocket is sealed by construction. Zero is an air-exchange potential, not a gas-pressure simulation.
        return new Habitat(Type.FLOODED_SUMP,zone,body.courseId(),body.id(),body.discharge(),body.head(),0);
    }

    /** Exact final owner for air, water, floor, and shell; bodyAt intentionally exposes hollow ownership only. */
    private RiverSumpAirBells.Body airBellOwner(int x,int y,int z) {
        RiverSumpAirBells.Body best=null;
        for(var body:airBells.bodiesNear(x,z))if(body.volume().at(x,y,z)!=RiverSumpAirBells.Block.KEEP
                &&(best==null||body.id()<best.id()))best=body;
        return best;
    }

    private Habitat feature(RiverCaveFeatures.Body body,RiverCaveFeatures.Block code,int x,int y,int z) {
        if(body.type()==RiverCaveFeatures.Type.LAKE_CHAMBER) {
            var below=features.bodyAt(x,y-1,z);
            boolean glowLake=body.glowHabitat()&&temperateHumid(x,z);
            if(glowLake&&code==RiverCaveFeatures.Block.SHELL&&features.glowHabitat(x,y,z)&&below!=null
                    &&below.id()==body.id())
                return new Habitat(Type.GLOWWORM_LAKE,Zone.GLOWWORM_ROOF,body.courseId(),body.id(),body.discharge());
            var zone=switch(code) {
                case WATER,FALLING->Zone.LARGE_LAKE_WATER;
                case FLOOR,BANK->Zone.LARGE_LAKE_BANK;
                case SHELL->Zone.LARGE_LAKE_ROOF;
                default->Zone.LARGE_LAKE_AIR;
            };
            return new Habitat(glowLake?Type.GLOWWORM_LAKE:Type.DEEP_LAKE,zone,body.courseId(),body.id(),body.discharge());
        }
        boolean lower=y<=body.head()+1;
        if(body.type()==RiverCaveFeatures.Type.HEAD_PIT) {
            var zone=lower&&(code==RiverCaveFeatures.Block.WATER||code==RiverCaveFeatures.Block.FALLING
                    ||code==RiverCaveFeatures.Block.FLOOR||code==RiverCaveFeatures.Block.BANK)?Zone.PIT_POOL:Zone.PIT_AIR;
            return new Habitat(Type.ENTRANCE_PIT,zone,body.courseId(),body.id(),body.discharge());
        }
        var zone=lower&&(code==RiverCaveFeatures.Block.WATER||code==RiverCaveFeatures.Block.FLOOR
                ||code==RiverCaveFeatures.Block.BANK)?Zone.PLUNGE_POOL:Zone.FALL_SPRAY_ZONE;
        return new Habitat(Type.CASCADE_GORGE,zone,body.courseId(),body.id(),body.discharge());
    }

    private static Habitat cascade(RiverCaveCascades.Body body,RiverCaveCascades.Block code,int y) {
        boolean pool=y<=body.downstreamY()+1&&(code==RiverCaveCascades.Block.WATER
                ||code==RiverCaveCascades.Block.FLOOR||code==RiverCaveCascades.Block.BANK);
        return new Habitat(Type.CASCADE_GORGE,pool?Zone.PLUNGE_POOL:Zone.FALL_SPRAY_ZONE,
                body.courseId(),body.id(),body.discharge());
    }

    /** Exact final owner for hollow, bank, floor or shell; bodyAt intentionally exposes hollow ownership only. */
    private RiverCaveCascades.Body cascadeOwner(int x,int y,int z) {
        RiverCaveCascades.Body best=null;
        for(var body:cascades.bodiesNear(x,z))if(body.volume().at(x,y,z)!=RiverCaveCascades.Block.KEEP
                &&(best==null||body.id()<best.id()))best=body;
        return best;
    }

    /** Finds the exact feature owning either this hollow voxel or its one-block emitted shell. */
    private RiverCaveFeatures.Body featureOwner(int x,int y,int z,RiverCaveFeatures.Block code) {
        var best=features.bodyAt(x,y,z);if(best!=null)return best;
        if(code==RiverCaveFeatures.Block.FLOOR)return features.bodyAt(x,y+1,z);
        if(code==RiverCaveFeatures.Block.SHELL)return features.bodyAt(x,y-1,z);
        if(code!=RiverCaveFeatures.Block.BANK)return null;
        for(var d:HORIZONTAL) {
            var candidate=features.bodyAt(x+d[0],y,z+d[1]);
            if(candidate!=null&&(best==null||candidate.id()<best.id()))best=candidate;
        }
        return best;
    }
    private boolean temperateHumid(int x,int z) {
        var sample=model.column(x,z);
        return GlowCaves.climate(sample.height(),sample.temperature(),sample.moisture(),model.config.seaLevel());
    }
    private static long columnKey(int x,int z){return(long)x<<32^(z&0xffffffffL);}
}
