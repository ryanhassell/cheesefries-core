package org.realisticworldgen.planet;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** THE ORE, AS GEOLOGY (docs/PLAN-ore.md). Every vanilla ore feature is gone from the biomes; what a planet holds underground
 *  is the deposits this class sites, and each one stands in the rock it belongs in, so a country with the wrong rock has none
 *  of that ore.
 *
 *  A deposit is an object ({@link Deposit}): a kimberlite pipe, a coal seam, a banded iron bed, a porphyry, a lode. Which
 *  models a place can carry is a question about the rock at it ({@link Geology.Province}, the stratigraphic column, the age,
 *  uplift, boundary and climate of its coarse cell) and nothing else; what a chunk gets is the deposits whose bounds reach it.
 *
 *  HOW THEY ARE SITED, and why it does not depend on the order chunks are made in. The plane is cut into square TILES of
 *  {@link #TILE} blocks. A tile's deposits are a pure function of the planet's seed, the tile's coordinates and the model's
 *  FINISHED coarse fields: for each deposit type, a jittered grid of candidate points (one per {@code spacing} blocks), each
 *  accepted with a probability that is the host rock's score there. No static state, no memory of what was asked first.
 *  Built when a chunk asks, held in a bounded cache on the planet beside the other derived landforms, and rebuilt
 *  identically if it is dropped.
 *
 *  THE EXTENSION POINT: A DEPOSIT NEED NOT BE ORE. A {@link Type} whose {@code ore} is null is a NON-ORE OBJECT laid by exactly the same
 *  machinery: a stratiform or oriented body (a buried skeleton in a sedimentary, carbonate or sandstone bed, say) sited per tile as a pure function of the
 *  seed and the finished coarse fields, bounded, laid by every chunk it reaches from the same answer, replacing host rock only and never the top block
 *  of a column. To add one, in this order: (1) a {@code Type} constant with {@code null} for its ore, its host provinces, and spacing and accept (or
 *  accept 0 and site it from a parent object, as the skarn pods are sited in an {@link Aureole}); (2) its arm in {@code host} (the rock and setting that
 *  suit it, where {@code model.lithology.sequence(cell)} gives the column's units for a host STRATUM) and in {@code make} (its size, and its depth from the
 *  ground at the site); (3) its shape in {@link Deposit#rawPart}, returning {@link Part#GANGUE} for the body and {@link Part#HALO}/{@link Part#CAP} for
 *  what dresses it, using coordinates relative to the body's own origin and its azimuth {@code phi} for an oriented footprint, plus its reach in the
 *  constructor's bounds; (4) its stand-in blocks in {@code DepositBlocks.block}. Nothing else changes: the guarantee, the ore census and the locate
 *  command key on {@code ore} and skip a body that has none, and {@code DepositTests} (bounds hold the whole body, siting is order independent,
 *  a wrapped planet repeats it) cover a new type as soon as it is in {@code Type.values()}.
 *
 *  THE GUARANTEE. Ore is allowed to be absent, and most of it is, in most places. A playable world still needs every
 *  progression ore SOMEWHERE, so for each of the eight the planet builder also sites one body at the cell that suits it best
 *  (the way the volcanoes' hotspots are sited), and if no cell has the host rock at all it takes the cell nearest to having
 *  it and marks the body {@link Deposit#promoted}. That body is laid wherever it stands, host or not: it is the one place
 *  the rule "ore only in its own rock" is bent, and the census counts it so nobody has to take that on trust. */
public final class Deposits {
    /** Edge of the siting tiles, in blocks. */
    public static final int TILE=512;
    /** The deepest an ore body reaches: bedrock's noise starts at -64 and nothing here is laid in it. */
    public static final int FLOOR=-60;
    /** The largest horizontal reach of any body from its centre, so a chunk asks the tiles this far round it. */
    static final int REACH=420;
    /** Host score under which a cell is not host rock for a type: an anchor sited below it is {@code promoted}. */
    static final double HOST_BAR=1.0;
    private static final long SALT=0x0DE0517L;

    /** The eight progression ores. Their ids are what {@code /planet locate deposit} takes. */
    public enum Ore {
        COAL,IRON,COPPER,GOLD,REDSTONE,LAPIS,DIAMOND,EMERALD,
        /** NO-3 (NEW-ORES 3.1): the mod ores, APPENDED so the first eight keep their ordinals (everything seeded or indexed by ordinal is
         *  unchanged). A mod ore has no stone or deepslate default, never promotes and, until NO-5a, has no {@link Type}; its rows are
         *  {@link HostOreTable#MOD_ROWS} and its behaviour {@link ModOres}. */
        TIN,LEAD,ZINC,SILVER,URANIUM,FLUORITE,RUBY,SAPPHIRE,GARNET,JADE,PLATINUM,OPAL,LIGNITE,ANTHRACITE;
        private static final Ore[] ORIGINAL={COAL,IRON,COPPER,GOLD,REDSTONE,LAPIS,DIAMOND,EMERALD};
        public String id() {return name().toLowerCase(Locale.ROOT);}
        public static Ore byId(String id) {for(var o:values()) if(o.id().equals(id)) return o;return null;}
        /** The eight progression ores of vanilla and of every body laid before the mod ores (a fresh array). */
        public static Ore[] original() {return ORIGINAL.clone();}
        /** True for the first eight: they have vanilla stone and deepslate ores and a guaranteed body. */
        public boolean isOriginal() {return ordinal()<ORIGINAL.length;}
    }
    /** What a position in a body is: the ore, the rock the ore came in or the vein is made of, the alteration round it, the
     *  weathered cap over it, and the secondary (supergene) enrichment. The fabric side says which block each is. */
    public enum Part {NONE,ORE,GANGUE,HALO,CAP,SUPERGENE,
        /** NO-4, appended: a second ore in a body ({@link Type#second}), a cell of the vein rock that is not the primary ore. The golden test reads it as GANGUE. */
        SECOND,
        /** NO-4, appended: a resin in a gap of a coal seam. It is no vein rock and lays nothing until NO-27 gives it a block; the golden test reads it as NONE. */
        AMBER}

    /** The deposit models. {@code hosts} are the provinces a body of this type may stand in, which is also what its blocks are
     *  clipped to; {@code spacing} the grid of candidate points in blocks (a divisor of the tile); {@code accept} the share
     *  of candidates on perfect host rock that are taken; {@code weight} how well the type stands for its ore when the
     *  guarantee has to choose one. */
    public enum Type {
        KIMBERLITE_PIPE(Ore.DIAMOND,"kimberlite pipe",256,.055,1.0,Geology.Province.CRATON),
        COAL_SEAM(Ore.COAL,"coal seam",128,.60,1.0,Geology.Province.SEDIMENTARY,Geology.Province.SANDSTONE,Geology.Province.ALLUVIUM,Geology.Province.CARBONATE,Geology.Province.METAMORPHIC),
        BANDED_IRON(Ore.IRON,"banded iron formation",256,.30,1.0,Geology.Province.CRATON,Geology.Province.METAMORPHIC),
        IRON_CRUST(Ore.IRON,"bog iron and laterite",128,.26,.7,Geology.Province.SEDIMENTARY,Geology.Province.ALLUVIUM,Geology.Province.SANDSTONE,
                Geology.Province.VOLCANIC,Geology.Province.CRATON,Geology.Province.METAMORPHIC),
        /** Zone-sited (accept 0 here): a skarn is the SKARN zone of an {@link Aureole}, see {@link #aureoleBodies}. */
        SKARN_IRON(Ore.IRON,"magnetite skarn",256,0,.5,Geology.Province.CARBONATE,Geology.Province.SEDIMENTARY,Geology.Province.SANDSTONE),
        SKARN_COPPER(Ore.COPPER,"copper skarn",256,0,.5,Geology.Province.CARBONATE,Geology.Province.SEDIMENTARY,Geology.Province.SANDSTONE),
        PORPHYRY_COPPER(Ore.COPPER,"porphyry copper",256,.30,1.0,Geology.Province.VOLCANIC),
        REDBED_COPPER(Ore.COPPER,"red-bed copper",256,.60,.9,Geology.Province.SANDSTONE,Geology.Province.SEDIMENTARY),
        GOLD_LODE(Ore.GOLD,"gold lode",256,.28,1.0,Geology.Province.METAMORPHIC,Geology.Province.CRATON),
        /** NO-4: silver halos the gold shoots of an epithermal vein (NEW-ORES 4.2), in the calcite. It has no body of its own. */
        EPITHERMAL_GOLD(Ore.GOLD,Ore.SILVER,"epithermal gold vein",256,.12,.8,Geology.Province.CINNABAR,Geology.Province.VOLCANIC),
        CINNABAR_STOCKWORK(Ore.REDSTONE,"cinnabar stockwork",128,.30,1.0,Geology.Province.CINNABAR,Geology.Province.VOLCANIC),
        MARBLE_LAPIS(Ore.LAPIS,"lapis in marble",256,.30,1.0,Geology.Province.METAMORPHIC,Geology.Province.CARBONATE),
        PEGMATITE_EMERALD(Ore.EMERALD,"emerald pegmatite",512,.30,1.0,Geology.Province.METAMORPHIC,Geology.Province.ULTRAMAFIC,Geology.Province.CRATON),

        FOSSIL_WHALE("fossil whale",1536,.35,units(Lithology.Unit.LIMESTONE,Lithology.Unit.KARST,Lithology.Unit.MUDSTONE,Lithology.Unit.SANDSTONE),
                Geology.Province.CARBONATE,Geology.Province.SEDIMENTARY,Geology.Province.SANDSTONE),
        FOSSIL_SAUROPOD("fossil sauropod",2048,.30,units(Lithology.Unit.RED_SANDSTONE,Lithology.Unit.SANDSTONE,Lithology.Unit.MUDSTONE),
                Geology.Province.SANDSTONE,Geology.Province.SEDIMENTARY,Geology.Province.ALLUVIUM),
        FOSSIL_MARINE_REPTILE("fossil marine reptile",1536,.30,units(Lithology.Unit.MUDSTONE,Lithology.Unit.LIMESTONE),
                Geology.Province.SEDIMENTARY,Geology.Province.CARBONATE),
        AMMONITE_PAVEMENT("ammonite pavement",1024,.25,units(Lithology.Unit.LIMESTONE,Lithology.Unit.MUDSTONE),
                Geology.Province.CARBONATE,Geology.Province.SEDIMENTARY),
        /** RK-2, appended LAST so no other type's ordinal, seed or body moves: the thick, lateritic half of the iron crust (ORE-NAMES 8 row 2). It lays
         *  the rock laterite with Limonite in it, on the hot wet old ground the crust's own gate calls lateritic, over mafic, metamorphic and shield rock.
         *  Its weight is low on purpose: it is never the planet's guaranteed iron body (see {@code anchor}), only a body the grid may site. IRON_CRUST is untouched. */
        LATERITE_IRON(Ore.IRON,"laterite crust",128,.22,.3,Geology.Province.VOLCANIC,Geology.Province.ULTRAMAFIC,Geology.Province.METAMORPHIC,Geology.Province.CRATON),
        /** NO-5a, appended after LATERITE_IRON (whose ordinal is pinned by DepositLateriteTests, so no earlier type's ordinal, seed or body moves): the first mod-ore
         *  types (NEW-ORES 4.1). Tin in the greisen of a granite cupola: a lode whose gangue AND ore are greisen (RK-3's block, the pair {@code greisen_tin_ore}). */
        GREISEN_TIN(Ore.TIN,"greisen tin vein",256,.30,1.0,Geology.Province.CRATON),
        /** NO-5a: vein uranium in old granite: a sparse lode in the granite itself. */
        GRANITE_URANIUM(Ore.URANIUM,"uranium vein in granite",512,.25,1.0,Geology.Province.CRATON),
        /** NO-5a: a fluorite vein with a calcite gangue and its ore in the country rock (granite, limestone, calcite). Its centre must stand in a unit the
         *  fluorite table has a row for ({@link #rowUnits}), else the vein would lay nothing. */
        FLUORITE_VEIN(Ore.FLUORITE,units(Lithology.Unit.GRANITE,Lithology.Unit.LIMESTONE),"fluorite vein",256,.25,1.0,Geology.Province.CRATON,Geology.Province.CARBONATE),
        /** NO-5a: a layered platinum reef in the country rock of an ophiolite (peridotite, serpentinite): a banded body whose thin ore layers are the reef. */
        REEF_PLATINUM(Ore.PLATINUM,units(Lithology.Unit.PERIDOTITE,Lithology.Unit.SERPENTINITE),"platinum reef",512,.30,1.0,Geology.Province.ULTRAMAFIC),
        /** Paired galena and sphalerite pods. Country-rock bodies require a carbonate bed.
         *  The skarn variant is only seeded by a contact aureole. */
        GALENA_ZINC(Ore.LEAD,Ore.ZINC,units(Lithology.Unit.LIMESTONE,Lithology.Unit.KARST),
                "lead-zinc pod",256,.30,1.0,Geology.Province.CARBONATE,Geology.Province.SEDIMENTARY),
        SKARN_LEAD_ZINC(Ore.LEAD,Ore.ZINC,"lead-zinc skarn",256,0,.5,
                Geology.Province.CARBONATE,Geology.Province.SEDIMENTARY,Geology.Province.SANDSTONE),
        /** Keep the earlier seed ordinals intact. Ruby and jade carry their own vein rock.
         *  The other three require a matching country-rock unit at the centre of the body. */
        MARBLE_RUBY(Ore.RUBY,"ruby in marble",512,.30,1,Geology.Province.METAMORPHIC,Geology.Province.CARBONATE),
        BASALT_SAPPHIRE(Ore.SAPPHIRE,units(Lithology.Unit.BASALT),"sapphire in basalt",512,.30,1,Geology.Province.VOLCANIC),
        SCHIST_GARNET(Ore.GARNET,units(Lithology.Unit.GNEISS),"garnet lens",256,.40,1,Geology.Province.METAMORPHIC),
        SERPENTINE_JADE(Ore.JADE,"jade in serpentinite",512,.40,1,Geology.Province.ULTRAMAFIC),
        SANDSTONE_OPAL(Ore.OPAL,units(Lithology.Unit.SANDSTONE,Lithology.Unit.RED_SANDSTONE),
                "opal seam",512,.30,1,Geology.Province.SANDSTONE);
        public final Ore ore;public final String label;public final int spacing;public final double accept,weight;
        /** NO-4: the second ore this body type carries beside {@link #ore} (silver in an epithermal vein), or null. A second ore has no anchor and
         *  no body of its own: {@link #of} still means the primary ore only; {@link #carrying} serves the locate gates. */
        public final Ore second;
        public final EnumSet<Geology.Province> hosts;
        /** The rock units a fossil's cells may stand in (empty for an ore body). */
        public final EnumSet<Lithology.Unit> units;
        /** NO-5a: for an ore body that lays its ore in the COUNTRY rock (not in a vein rock of its own), the rock units the ore table has a row for. {@code make}
         *  returns null unless the unit at the body's centre is one of them, so a body that stands where it could lay nothing is never made. Empty for a vein-rock
         *  type and a fossil ({@link #units} stays fossil-only). */
        public final EnumSet<Lithology.Unit> rowUnits;
        Type(Ore ore,String label,int spacing,double accept,double weight,Geology.Province first,Geology.Province... more) {
            this(ore,(Ore)null,label,spacing,accept,weight,first,more);
        }
        Type(Ore ore,Ore second,String label,int spacing,double accept,double weight,Geology.Province first,Geology.Province... more) {
            this(ore,second,EnumSet.noneOf(Lithology.Unit.class),label,spacing,accept,weight,first,more);
        }
        Type(Ore ore,EnumSet<Lithology.Unit> rowUnits,String label,int spacing,double accept,double weight,Geology.Province first,Geology.Province... more) {
            this(ore,null,rowUnits,label,spacing,accept,weight,first,more);
        }
        private Type(Ore ore,Ore second,EnumSet<Lithology.Unit> rowUnits,String label,int spacing,double accept,double weight,Geology.Province first,Geology.Province... more) {
            this.ore=ore;this.second=second;this.rowUnits=rowUnits;this.label=label;this.spacing=spacing;this.accept=accept;this.weight=weight;hosts=EnumSet.of(first,more);
            units=EnumSet.noneOf(Lithology.Unit.class);
        }
        Type(String label,int spacing,double accept,EnumSet<Lithology.Unit> units,Geology.Province first,Geology.Province... more) {
            this.ore=null;this.second=null;this.rowUnits=EnumSet.noneOf(Lithology.Unit.class);this.label=label;this.spacing=spacing;this.accept=accept;this.weight=0;hosts=EnumSet.of(first,more);this.units=units;
        }
        private static EnumSet<Lithology.Unit> units(Lithology.Unit first,Lithology.Unit... more) {return EnumSet.of(first,more);}
        /** A buried skeleton or pavement (WN-F2): a non-ore body whose cells are bone. */
        public boolean fossil() {return ore==null&&!units.isEmpty();}
        public static List<Type> of(Ore ore) {var l=new ArrayList<Type>();for(var t:values()) if(t.ore==ore) l.add(t);return l;}
        /** True where this type lays {@code o} as its primary or its second ore. */
        public boolean carries(Ore o) {return o!=null&&(ore==o||second==o);}
        /** The types that lay an ore, as primary or as second: what a locate search gates on ({@link #of} is the primary only, and what an anchor is built from). */
        public static List<Type> carrying(Ore ore) {var l=new ArrayList<Type>();for(var t:values()) if(t.carries(ore)) l.add(t);return l;}
    }

    private final PlanetModel model;
    private final PlanetGrid grid;
    private final Geology geology;
    private final int sea;
    private final long seed;
    private final boolean wrapped;
    private final EnumSet<Geology.Province> excluded;
    private final ConcurrentHashMap<Long,Deposit[]> tiles=new ConcurrentHashMap<>();
    private static final int CACHE_TILES=24_000;
    /** The guaranteed body of each ore, indexed by {@link Ore#ordinal()}. */
    private final Deposit[] anchors=new Deposit[Ore.values().length];
    // A saved generator choice, deliberately absent from older and custom worlds.
    private enum RareBeds { LEGACY, TARGETED }
    public static void configureRareBeds(PlanetModel model,boolean enabled) {
        RareBeds mode=enabled?RareBeds.TARGETED:RareBeds.LEGACY;
        if(model.derive(RareBeds.class,mode)!=mode)
            throw new IllegalStateException("Rare bed generation already decided");
    }
    private final Deposit[] infill=new Deposit[Type.values().length];
    private final PlacerTransport transport;
    private final BitSet[] hostSets=new BitSet[Ore.values().length];
    private final java.util.concurrent.atomic.AtomicReference<int[][]> hostCellCache=new java.util.concurrent.atomic.AtomicReference<>();

    public static Deposits of(PlanetModel model) {
        var built=model.derived(Deposits.class);
        if(built!=null) return built;
        // One thread builds it: the guarantee scans every cell, and two chunks arriving together should not both pay for that.
        synchronized(Deposits.class) {
            built=model.derived(Deposits.class);
            if(built!=null) return built;
            return model.derive(Deposits.class,new Deposits(model));
        }
    }

    /** A deposit set with a cold tile cache, and the guarantee worked out again: what a test asks for to prove that the answer does
     *  not depend on what was asked first. The game uses {@link #of}. */
    public Deposits(PlanetModel model) {this(model,Set.of());}
    /** {@code absent} provinces are treated as having no rock for the guarantee's search: a test's way to take a province off a
     *  planet and ask where the ore is promoted to. */
    Deposits(PlanetModel model,Set<Geology.Province> absent) {
        excluded=absent.isEmpty()?EnumSet.noneOf(Geology.Province.class):EnumSet.copyOf(absent);
        this.model=model;grid=model.grid;geology=model.geology;sea=model.config.seaLevel();seed=model.seed^SALT;
        wrapped=model.config.topology()==PlanetConfig.Topology.WRAPPED;
        for(var ore:Ore.original()) anchors[ore.ordinal()]=anchor(ore);      // NO-3: a mod ore has no type, so no guaranteed body (null)
        if(model.derive(RareBeds.class,RareBeds.LEGACY)==RareBeds.TARGETED) {
            for(Type type:List.of(Type.SANDSTONE_OPAL,Type.SERPENTINE_JADE,Type.REEF_PLATINUM))
                infill[type.ordinal()]=infill(type);
        }
        var sources=new PlacerSources(grid,anchors,geology::province,this::candidate,this::sourceGround,this::contactRuby);
        transport=new PlacerTransport(grid,model.drainage,c->model.height(c)>sea,sources);
    }

    // ---------------------------------------------------------------------------------------------------- the fields

    private static double smoothstep(double lo,double hi,double v) {return Noise.smooth(Noise.clamp((v-lo)/(hi-lo),0,1));}
    /** A slowly varying 0..1 field, the district an ore province is carved into: it is what makes a craton hold
     *  kimberlite FIELDS and not an even scatter of pipes, and a basin hold coal where it was swamp. */
    double field(long salt,double x,double z,double scale) {
        double v=.5+1.25*Noise.value(seed^salt,x/scale,0,z/scale)+.4*Noise.value(seed^salt^0x55L,x/(scale*.37),0,z/(scale*.37));
        return Noise.clamp(v,0,1);
    }
    private double elevation(int cell) {return model.height(cell)-sea;}
    private static boolean igneous(Geology.Province p) {
        return p==Geology.Province.CRATON||p==Geology.Province.VOLCANIC||p==Geology.Province.METAMORPHIC||p==Geology.Province.CINNABAR;
    }
    /** Whether any of the eight cells round this one is in a province satisfying {@code want}. */
    private boolean touches(int cell,java.util.function.Predicate<Geology.Province> want) {
        for(int dz=-1;dz<=1;dz++) for(int dx=-1;dx<=1;dx++) {
            if(dx==0&&dz==0) continue;
            int at=grid.neighbor(cell,dx,dz);
            if(at!=cell&&want.test(geology.province(at))) return true;
        }
        return false;
    }
    private boolean sequenceHas(int cell,Lithology.Unit unit) {
        for(var u:model.lithology.sequence(cell)) if(u==unit) return true;
        return false;
    }
    private boolean arc(int cell) {
        if(model.boundary(cell)==PlateSystem.Boundary.CONVERGENT.ordinal()) return true;
        var seq=model.lithology.sequence(cell);
        return seq[0]==Lithology.Unit.ANDESITE;
    }

    /** How well the rock and the setting at this place suit a type, 0 where it is not host rock at all. {@code province} is the
     *  rock at the point (a block's, for siting; the cell's, for the guarantee's search); {@code gate} applies the district
     *  field, which siting wants and the search for the single best cell does not. */
    double host(Type type,double x,double z,Geology.Province province,int cell,boolean gate) {
        if(!type.hosts.contains(province)) return 0;
        double e=elevation(cell);if(e<4) return 0;
        double moist=model.moisture(cell),temp=model.temperature(cell),age=model.age(cell);
        double s;
        switch(type) {
            case KIMBERLITE_PIPE->{
                // Old, stable, interior crust. The field makes fields of pipes, and fields are rare.
                s=.35+.65*smoothstep(.45,.80,age);
                if(gate) s*=smoothstep(.42,.66,field(0xA1L,x,z,2300));
            }
            case COAL_SEAM->{
                // A basin that was swamp: wet, and not frozen the whole year.
                s=smoothstep(.30,.58,moist)*(province==Geology.Province.SEDIMENTARY?1:province==Geology.Province.SANDSTONE?.55:province==Geology.Province.CARBONATE?.45:province==Geology.Province.METAMORPHIC?.3:.4)*(temp>-.55?1:.2);
                if(gate) s*=smoothstep(.15,.45,field(0xA2L,x,z,1700));
            }
            case BANDED_IRON->{
                // Precambrian: the older the crust the more of it there is.
                s=(.35+.65*smoothstep(.40,.78,age))*(province==Geology.Province.CRATON?1:.55);
                if(gate) s*=smoothstep(.40,.72,field(0xA3L,x,z,2000));
            }
            case IRON_CRUST->{
                // Bog iron: wet low ground. Laterite: hot, wet, old weathered ground.
                double bog=smoothstep(.55,.78,moist)*(e<50?1:.4)*(temp>-.5?1:0);
                double lat=smoothstep(.28,.5,temp)*smoothstep(.6,.8,moist)*(e<260?1:.3);
                s=Math.max(bog,lat);
                if(gate) s*=.5+.5*field(0xA4L,x,z,900);
            }
            case LATERITE_IRON->{
                // RK-2: the lateritic half of the crust's gate, on rock that weathers to a thick iron cap: mafic and ultramafic best, shield and basement less.
                double lat=smoothstep(.28,.5,temp)*smoothstep(.6,.8,moist)*(e<260?1:.3);
                s=lat*(province==Geology.Province.VOLCANIC||province==Geology.Province.ULTRAMAFIC?1:province==Geology.Province.METAMORPHIC?.8:.6);
                if(gate) s*=.5+.5*field(0xAEL,x,z,900);
            }
            case GREISEN_TIN->{
                // NO-5a: greisen forms in the roof of a granite cupola, and the old, thick shield granite has the most cupolas.
                s=.35+.65*smoothstep(.40,.78,age);
                if(gate) s*=smoothstep(.36,.68,field(0xB1L,x,z,1300));
            }
            case GRANITE_URANIUM->{
                // Vein uranium in old granite: the oldest shield rock, in districts.
                s=.3+.7*smoothstep(.50,.85,age);
                if(gate) s*=smoothstep(.38,.68,field(0xB2L,x,z,1500));
            }
            case FLUORITE_VEIN->{
                // Hydrothermal fluorite on a shield's granite and in the carbonate it cut.
                s=province==Geology.Province.CARBONATE?1:.8;
                if(gate) s*=smoothstep(.36,.66,field(0xB3L,x,z,1100));
            }
            case REEF_PLATINUM->{
                // A layered reef in an ophiolite's ultramafic body; the body is small, so the district field is a soft one.
                s=1;
                if(gate) s*=.4+.6*field(0xB4L,x,z,900);
            }
            case GALENA_ZINC->{
                s=province==Geology.Province.CARBONATE?1:.55;
                if(gate) s*=smoothstep(.32,.66,field(0xB5L,x,z,1200));
            }
            case SKARN_LEAD_ZINC->s=gate?0:1; // include the host province in locate searches
            case SKARN_IRON,SKARN_COPPER->s=0;      // sited in the skarn zone of an aureole, never on a grid
            case PORPHYRY_COPPER->{
                s=arc(cell)?1:0;
                if(gate) s*=smoothstep(.34,.64,field(0xA6L,x,z,1500));
            }
            case REDBED_COPPER->{
                // The reduced bed over a red bed: a province whose column has red sandstone in it, in warm dry-ish country.
                boolean red=sequenceHas(cell,Lithology.Unit.RED_SANDSTONE);
                s=red?(.5+.5*smoothstep(0,.4,temp)):.12;
                if(gate) s*=smoothstep(.28,.6,field(0xA7L,x,z,1500));
            }
            case GOLD_LODE->{
                s=(province==Geology.Province.METAMORPHIC?1:.4)*(.4+.6*smoothstep(10,60,model.uplift(cell)));
                if(gate) s*=smoothstep(.42,.70,field(0xA8L,x,z,1400));
            }
            case EPITHERMAL_GOLD->{
                s=(province==Geology.Province.CINNABAR?1:arc(cell)?.45:0);
                if(gate) s*=smoothstep(.40,.70,field(0xA9L,x,z,1100));
            }
            case CINNABAR_STOCKWORK->{
                s=province==Geology.Province.CINNABAR?1:(arc(cell)&&touches(cell,p->p==Geology.Province.CINNABAR)?.5:0);
                if(gate) s*=.45+.55*smoothstep(.3,.6,field(0xAAL,x,z,800));
            }
            case MARBLE_RUBY->s=!gate||province==Geology.Province.METAMORPHIC?1:0; // carbonate ruby is contact marble only
            case BASALT_SAPPHIRE->s=sequenceHas(cell,Lithology.Unit.BASALT)?1:0;
            case SCHIST_GARNET,SERPENTINE_JADE->s=1;
            case SANDSTONE_OPAL->s=moist<.35?1:0;
            case MARBLE_LAPIS->{
                s=province==Geology.Province.METAMORPHIC?.65:0;      // the marble interbeds; the contact marble is the aureole's
                if(gate) s*=smoothstep(.40,.68,field(0xABL,x,z,1300));
            }
            case PEGMATITE_EMERALD->{
                // A pegmatite where schist meets the granite it was cut by, or the dark ultramafic rock beside it.
                boolean contact=touches(cell,p->p==Geology.Province.CRATON||p==Geology.Province.ULTRAMAFIC);
                // CRATON is a host only for the dikes of an aureole's hornfels ring, never for the grid: granite country is not emerald country.
                s=province==Geology.Province.CRATON?0:province==Geology.Province.ULTRAMAFIC?.7:(contact?.85:.2);
                if(gate) s*=smoothstep(.36,.66,field(0xACL,x,z,1200));
            }
            case FOSSIL_WHALE,FOSSIL_SAUROPOD,FOSSIL_MARINE_REPTILE,AMMONITE_PAVEMENT->{
                s=fossilHost(type,province,cell);
                // A formation is a district of the bed, not an even scatter.
                if(gate) s*=.55+.45*field(0xF0551L+type.ordinal(),x,z,1800);
            }
            default->s=0;
        }
        return s;
    }

    /** WN-F2: how well a coarse cell suits a buried fossil of this type (design 6.2): the host clause, then how likely erosion has CUT the bed.
     *  HOST CLAUSE: the cell's column must hold a unit the type is laid in, the province must be one of the type's, and the animal's own
     *  setting must agree with the rock (a whale is marine: limestone, karst or marine mud; a sauropod continental: red beds and
     *  sandstone), so granite, basalt, volcanoes and every ore province score 0. CUT: the bed lies 8 to 60 blocks down, so the skeletons
     *  that exist are mostly where the cell's own relief (valley, canyon, sea cliff) reaches it: accept is multiplied by
     *  (.3 + .7 x cut); a Yardangs field cut in marine beds (the valley of whales) triples it. (A CaveRegistry body in the tile would
     *  raise the cut too; it is left out of the SITING because the registry is far dearer than a fossil draw, and a cave cuts the bed
     *  whether or not siting knew: the blocks are laid after the carvers.) */
    private double fossilHost(Type type,Geology.Province province,int cell) {
        var seq=model.lithology.sequence(cell);
        double share=0;
        for(var u:seq) if(type.units.contains(u)) share+=1.0/seq.length;
        if(share<=0) return 0;
        boolean lime=sequenceHas(cell,Lithology.Unit.LIMESTONE)||sequenceHas(cell,Lithology.Unit.KARST);
        boolean redOrSand=sequenceHas(cell,Lithology.Unit.RED_SANDSTONE)||sequenceHas(cell,Lithology.Unit.SANDSTONE);
        double base=switch(type) {
            case FOSSIL_WHALE->province==Geology.Province.CARBONATE?1:lime?(province==Geology.Province.SEDIMENTARY?.7:.5):.15;
            case FOSSIL_SAUROPOD->province==Geology.Province.SANDSTONE?1:province==Geology.Province.ALLUVIUM?.7:redOrSand?.6:.2;
            case FOSSIL_MARINE_REPTILE->province==Geology.Province.SEDIMENTARY?1:.8;
            default->province==Geology.Province.CARBONATE?1:lime?.7:.3;
        };
        double tr=Math.max(1,model.typicalRelief);
        double cut=smoothstep(.3*tr,2.2*tr,model.relief(cell));
        double yard=(type==Type.FOSSIL_WHALE||type==Type.FOSSIL_MARINE_REPTILE)&&(lime||sequenceHas(cell,Lithology.Unit.MUDSTONE))&&model.yardangs().nearCell(cell)?3:1;
        return Math.min(1.5,base*(.4+.6*share)*(.3+.7*cut)*yard);
    }

    // ----------------------------------------------------------------------------------------------------- siting

    private static long key(int tx,int tz) {return ((long)tx<<32)^(tz&0xFFFFFFFFL);}
    private double draw(long s,int k) {return Noise.unit(s*0x9E3779B97F4A7C15L+k*0xD1B54A32D192ED03L);}

    /** The deposits that belong to a tile: those whose CENTRE falls in it. On a wrapped planet a tile outside the planet is the
     *  tile a planet's width away, shifted: the ground repeats, so the ore does. */
    public Deposit[] tile(int tx,int tz) {
        long k=key(tx,tz);
        var held=tiles.get(k);
        if(held!=null) return held;
        if(tiles.size()>CACHE_TILES) tiles.clear();
        Deposit[] built;
        if(wrapped) {
            int n=model.config.side()/TILE,cx=Math.floorMod(tx+n/2,n)-n/2,cz=Math.floorMod(tz+n/2,n)-n/2;
            if(cx==tx&&cz==tz) built=siteTile(tx,tz);
            else {
                var home=tile(cx,cz);built=new Deposit[home.length];
                for(int i=0;i<home.length;i++) built[i]=home[i].shifted((tx-cx)*TILE,(tz-cz)*TILE);
            }
        } else built=siteTile(tx,tz);
        var raced=tiles.putIfAbsent(k,built);
        return raced==null?built:raced;
    }

    private boolean landTile(int tx,int tz) {
        int x0=tx*TILE,z0=tz*TILE;
        // The whole tile under the sea (or a lake of sea level, or off the land) holds nothing and costs one cell lookup.
        boolean land=false;
        for(int j=0;j<4&&!land;j++) for(int i=0;i<4&&!land;i++) {
            double px=x0+TILE*(i+.5)/4,pz=z0+TILE*(j+.5)/4;
            if(model.height(grid.cellAt(px,pz))>sea-2) land=true;
        }
        return land;
    }

    /** One siting rule for chunk generation and river sources. A nonnegative
     *  requiredCell filters other slots before any column is built. */
    private Deposit candidate(Type type,int tx,int tz,int i,int j,int requiredCell) {
        var extra=infill[type.ordinal()];
        if(extra!=null&&Math.floor(extra.x/TILE)==tx&&Math.floor(extra.z/TILE)==tz)
            return requiredCell<0||PlacerSources.owns(grid,requiredCell,extra.x,extra.z)?extra:null;
        var slot=roll(type,tx,tz,i,j,requiredCell);
        return slot==null?null:ordinary(type,slot);
    }

    private record Slot(double x,double z,long seed) {}
    private Slot roll(Type type,int tx,int tz,int i,int j,int requiredCell) {
        int n=Math.max(1,TILE/type.spacing),step=Math.min(type.spacing,TILE);
        double thin=type.spacing>TILE?(double)TILE*TILE/((double)type.spacing*type.spacing):1;
        long cs=Noise.mix(seed^(type.ordinal()*0x2545F4914F6CDD1DL)^key(tx*n+i,tz*n+j));
        double x=tx*TILE+(i+draw(cs,1))*step,z=tz*TILE+(j+draw(cs,2))*step;
        int cell=grid.cellAt(x,z);
        if(requiredCell>=0&&(cell!=requiredCell||!PlacerSources.owns(grid,cell,x,z))) return null;
        if(model.height(cell)<=sea+3) return null;
        double s=host(type,x,z,geology.province(cell),cell,true);
        if(s<=0||draw(cs,3)>=s*type.accept*thin) return null;
        if(requiredCell>=0&&!landTile(tx,tz)) return null;
        return new Slot(x,z,cs);
    }

    private Deposit ordinary(Type type,Slot slot) {
        var d=make(type,slot.x,slot.z,slot.seed,false,false);
        return d!=null&&hostAt(d)?d:null;
    }

    // A single extra slot only where the ordinary 512-block rolls missed every
    // body. Never promote a different rock or replace a natural slot. In a large
    // district stop without adding anything rather than census the planet.
    private Deposit infill(Type type) {
        int[] cells=hostCells(type.ore);
        if(cells.length==0||cells.length>4096) return null;
        double half=model.config.cellWidth()*.5;
        int slots=0,fine=0;
        for(int cell:cells) {
            double[] c=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
            for(int z=(int)Math.floor((c[1]-half)/TILE);z<(c[1]+half)/TILE;z++)
                for(int x=(int)Math.floor((c[0]-half)/TILE);x<(c[0]+half)/TILE;x++) {
                    if(++slots>4096) return null;
                    var slot=roll(type,x,z,0,0,cell);
                    if(slot==null||!type.hosts.contains(geology.at(slot.x,slot.z))) continue;
                    // At zero heat both sandstones have already weathered to other units.
                    if(type==Type.SANDSTONE_OPAL&&model.lithology.profile(Math.floor(slot.x),Math.floor(slot.z)).heat()==0) continue;
                    if(++fine>4||ordinary(type,slot)!=null) return null;
                }
        }
        // Screen coarse columns before paying for at most four actual terrain
        // columns. The coarse height is only a hint, never proof of a deposit.
        long salt=Noise.mix(seed^0x47B33FL^type.ordinal());
        int first=Math.floorMod(salt,cells.length);
        fine=0;
        for(int pass=0;pass<5;pass++) for(int k=0;k<cells.length;k++) {
            int cell=cells[(first+k)%cells.length];
            double[] c=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
            int x=(int)Math.floor(c[0]+(pass==0?0:pass<=2?-.6:.6)*half);
            int z=(int)Math.floor(c[1]+(pass==0?0:pass%2==0?-.6:.6)*half);
            if(!PlacerSources.owns(grid,cell,x,z)||grid.cellAt(x+.5,z+.5)!=cell
                    ||!type.hosts.contains(geology.at(x+.5,z+.5))) continue;
            if(!type.rowUnits.isEmpty()) {
                var profile=model.lithology.profile(x,z);
                if(type==Type.SANDSTONE_OPAL&&profile.heat()==0) continue;
                int depth=type==Type.REEF_PLATINUM?25:14;
                int ground=(int)Math.round(model.height(cell));
                while(depth<=36&&!type.rowUnits.contains(profile.at(ground-depth))) depth++;
                if(depth>36) continue;
            }
            int tx=Math.floorDiv(x,TILE),tz=Math.floorDiv(z,TILE);
            if(!landTile(tx,tz)) continue;
            if(++fine>4) return null;
            // Even a slot straddling fractional cell boundaries must survive.
            var existing=roll(type,tx,tz,0,0,-1);
            if(existing!=null&&ordinary(type,existing)!=null) return null;
            long site=Noise.mix(salt^key(x,z));
            for(int i=0;i<64;i++) {
                var d=make(type,x+.5,z+.5,Noise.mix(site+i),false,false);
                if(d==null) {
                    if(type!=Type.REEF_PLATINUM) break;
                    continue;
                }
                int y=(int)Math.floor(d.y);
                if(d.part(x,y,z)!=Part.ORE||!sourceGround(d,x,y,z)) continue;
                var column=model.column(x,z);
                int depth=column.top(sea)-y;
                if(depth<=36&&depth>Math.ceil(column.sand())) return d;
            }
        }
        return null;
    }

    private Deposit[] siteTile(int tx,int tz) {
        if(!landTile(tx,tz)) return new Deposit[0];
        var out=new ArrayList<Deposit>(4);
        for(var type:Type.values()) {
            if(type.accept<=0) continue;
            int n=Math.max(1,TILE/type.spacing);
            for(int j=0;j<n;j++) for(int i=0;i<n;i++) {
                var d=candidate(type,tx,tz,i,j,-1);
                if(d!=null) out.add(d);
            }
        }
        for(var a:aureoles(tx,tz)) out.addAll(aureoleBodies(a));
        out.sort(Comparator.comparingLong((Deposit d)->d.seed));
        return out.toArray(new Deposit[0]);
    }
    /** Whether the body's own centre stands in its host rock: the block-level province, not the cell's. */
    private boolean hostAt(Deposit d) {return d.promoted||d.type.hosts.contains(geology.at(d.x,d.z));}

    /** Only the upper 40 blocks carry distinct beds in PlanetChunkGenerator. Leave
     *  space for soil above and most of the lens below. Try the nearest matching
     *  stratum first, sampling the same integer column as the terrain painter. */
    private int mineralDepth(Type type,double x,double z,int ground,double draw) {
        var profile=model.lithology.profile(Math.floor(x),Math.floor(z));
        int target=14+(int)(draw*17);
        for(int offset=0;offset<=16;offset++) {
            int shallow=target-offset,deep=target+offset;
            if(shallow>=14&&type.rowUnits.contains(profile.at(ground-shallow))) return shallow;
            if(offset>0&&deep<=30&&type.rowUnits.contains(profile.at(ground-deep))) return deep;
        }
        return -1;
    }

    /** The body of {@code type} at a point, from the draws of {@code cs}. Null where the ground cannot hold it (under water, or
     *  too shallow for the body's depth). */
    Deposit make(Type type,double x,double z,long cs,boolean anchor,boolean promoted) {
        var s=model.column((int)Math.floor(x),(int)Math.floor(z));
        if(Double.isFinite(s.water())||s.height()<=sea+2) return null;
        int ground=s.top();
        int cell=grid.cellAt(x,z);
        double phi=draw(cs,4)*Math.PI;
        double r5=draw(cs,5),r6=draw(cs,6),r7=draw(cs,7),r8=draw(cs,8),r9=draw(cs,9),r10=draw(cs,10),r11=draw(cs,11);
        double sgn1=draw(cs,12)<.5?-1:1,sgn2=draw(cs,13)<.5?-1:1;
        int room=ground-FLOOR;
        double a,b,c,y,p0=0,p1=0,p2=0,p3=0;
        switch(type) {
            case KIMBERLITE_PIPE->{
                if(room<80) return null;
                a=8+16*Math.pow(r5,1.3);
                b=Math.min(room-8,130+230*r6);
                p0=(r7-.5)*.2;p1=(r8-.5)*.2;p2=10+.12*b;
                // A quarter of pipes are barren, as most real ones are; the guaranteed one never is.
                c=anchor||r9>=.25?.0015+.0085*r10*r10:0;
                if(anchor) c=Math.max(c,.004);
                y=ground-1;
            }
            case COAL_SEAM->{
                if(room<46) return null;
                a=70+130*r5;b=50+100*r6;c=1.5+2.0*r7;
                y=Math.max(FLOOR+10,ground-(14+60*r8));
                p0=sgn1*(.03+.07*r9);p1=sgn2*(.03+.07*r10);p2=r11<.55?7+8*r11/.55:0;
            }
            case BANDED_IRON->{
                if(room<60) return null;
                a=80+140*r5;b=60+110*r6;c=2.5+3.5*r7;
                y=Math.max(FLOOR+14,ground-(25+90*r8));
                p0=sgn1*(.02+.12*r9);p1=sgn2*(.02+.12*r10);p2=1+(r11<.4?1:0);p3=1+Math.floor(draw(cs,14)*3);
            }
            case IRON_CRUST->{
                if(room<30) return null;
                a=18+45*r5;b=14+36*r6;c=1.6+1.4*r7;
                boolean lateritic=model.temperature(cell)>.28&&model.moisture(cell)>.6;
                y=ground-(lateritic?7+8*r8:3+3*r8);
                p0=sgn1*.01*r9;p1=sgn2*.01*r10;
            }
            case LATERITE_IRON->{
                if(room<30) return null;
                a=16+36*r5;b=12+28*r6;c=3.2+3.0*r7;
                y=ground-(4+4*r8);
                p0=sgn1*.01*r9;p1=sgn2*.01*r10;
            }
            case GREISEN_TIN->{
                if(room<60) return null;
                p0=2+Math.floor(r5*4);p1=7+14*r6;a=18+36*r7;b=Math.min(room-10,30+45*r8);c=1.0+.9*r9;
                p2=(r10-.5)*.9;p3=.10+.10*r11;y=ground-(2+10*draw(cs,14));
            }
            case GRANITE_URANIUM->{
                if(room<70) return null;
                p0=1+Math.floor(r5*3);p1=12+24*r6;a=20+40*r7;b=Math.min(room-10,40+60*r8);c=.9+.8*r9;
                p2=(r10-.5)*.8;p3=.05+.07*r11;y=ground-(2+12*draw(cs,14));
            }
            case FLUORITE_VEIN->{
                if(room<60) return null;
                p0=2+Math.floor(r5*3);p1=8+16*r6;a=22+40*r7;b=Math.min(room-10,35+55*r8);c=1.2+1.2*r9;
                p2=(r10-.5)*.9;p3=.08+.10*r11;y=ground-(2+10*draw(cs,14));
                if(!type.rowUnits.contains(model.lithology.unit(x,z,y-b*.5))) return null;
            }
            case REEF_PLATINUM->{
                if(room<70) return null;
                a=60+110*r5;b=45+90*r6;c=2.0+2.5*r7;
                y=Math.max(FLOOR+c+8,ground-(25+80*r8));
                p0=sgn1*(.02+.10*r9);p1=sgn2*(.02+.10*r10);p2=1;p3=2+Math.floor(draw(cs,14)*3);
                if(!type.rowUnits.contains(model.lithology.unit(x,z,y))) return null;
            }
            case GALENA_ZINC->{
                if(room<50) return null;
                a=9+14*r5;b=6+10*r6;c=3+6*r7;
                int depth=mineralDepth(type,x,z,ground,r8);
                if(depth<0) return null;
                y=ground-depth;
            }
            case SKARN_LEAD_ZINC,SKARN_IRON,SKARN_COPPER->{
                if(room<50) return null;
                a=7+13*r5;b=6+10*r6;c=5+11*r7;y=Math.max(FLOOR+c+4,ground-(20+70*r8));
            }
            case PORPHYRY_COPPER->{
                if(room<90) return null;
                a=16+26*r5;b=Math.min(room-12,55+85*r6);
                c=8+42*(1-Noise.clamp(model.moisture(cell),0,1));
                p0=.02+.05*r7;y=ground-1;
            }
            case REDBED_COPPER->{
                if(room<40) return null;
                a=45+95*r5;b=35+75*r6;c=1.4+1.2*r7;
                y=Math.max(FLOOR+8,ground-(12+60*r8));p0=sgn1*.04*r9;p1=sgn2*.04*r10;
            }
            case GOLD_LODE->{
                if(room<70) return null;
                p0=2+Math.floor(r5*4);p1=9+20*r6;a=25+50*r7;b=Math.min(room-10,35+55*r8);c=1.1+.9*r9;
                p2=(r10-.5)*.9;p3=.08+.10*r11;y=ground-(2+10*draw(cs,14));
            }
            case EPITHERMAL_GOLD->{
                if(room<80) return null;
                p0=1+Math.floor(r5*2);p1=15;a=25+45*r6;b=Math.min(room-10,45+80*r7);c=1.4+1.8*r8;
                p2=(r9-.5)*.5;p3=.10+.08*r10;y=ground-(2+8*r11);
            }
            case CINNABAR_STOCKWORK->{
                if(room<60) return null;
                a=10+18*r5;b=Math.min(room-10,25+45*r6);c=.075+.07*r7;y=ground-1;
            }
            case MARBLE_RUBY,BASALT_SAPPHIRE,SCHIST_GARNET,SERPENTINE_JADE->{
                if(room<42) return null;
                a=5+7*r5;b=3+5*r6;c=2+3*r7;
                if(type.rowUnits.isEmpty()) y=Math.max(FLOOR+c*1.5+2,ground-(14+56*r8));
                else {
                    int depth=mineralDepth(type,x,z,ground,r8);
                    if(depth<0) return null;
                    y=ground-depth;
                }
                p0=.17+.16*r9; // fraction of the marble lens with ruby clusters
            }
            case SANDSTONE_OPAL->{
                if(room<32) return null;
                a=9+12*r5;b=5+7*r6;c=1.4+1.2*r7;
                int depth=mineralDepth(type,x,z,ground,r8);
                if(depth<0||ground-depth<FLOOR+8) return null;
                y=ground-depth;
                p0=.035*sgn1*r9;p1=.025*sgn2*r10;
            }
            case MARBLE_LAPIS->{
                if(room<50) return null;
                a=12+18*r5;b=6+8*r6;c=4+6*r7;y=Math.max(FLOOR+c+4,ground-(15+60*r8));p0=.18+.2*r9;
            }
            case PEGMATITE_EMERALD->{
                if(room<60) return null;
                a=20+40*r5;b=Math.min(room-10,25+30*r6);c=2+3*r7;p2=(r8-.5)*.7;p3=.10+.10*r9;y=ground-(3+6*r10);
            }
            case FOSSIL_WHALE,FOSSIL_SAUROPOD,FOSSIL_MARINE_REPTILE,AMMONITE_PAVEMENT->{
                // The bed lies 8 to 60 blocks under the sampled ground (6.2); its middle must be rock the animal was buried in.
                double depth=8+52*r8;
                if(room<depth+30) return null;
                y=ground-depth;
                if(!type.units.contains(model.lithology.unit(x,z,y))) return null;
                a=b=c=0;
                switch(type) {
                    case FOSSIL_WHALE->p0=(r9<.55?FossilAnatomy.Creature.BASILOSAURID:FossilAnatomy.Creature.BALEEN_WHALE).ordinal();
                    case FOSSIL_SAUROPOD->p0=FossilAnatomy.Creature.TITANOSAUR.ordinal();
                    case FOSSIL_MARINE_REPTILE->p0=(r9<.55?FossilAnatomy.Creature.ICHTHYOSAUR:FossilAnatomy.Creature.MOSASAUR).ordinal();
                    default->{p0=Math.floor(r9*4);p1=(r10-.5)*.1;p2=(r11-.5)*.1;}      // a pavement: its quarter turn and its dip
                }
            }
            default->{return null;}
        }
        long id=Noise.mix(cs^(type.ordinal()+1)*0x9E3779B97F4A7C15L);
        return new Deposit(type,id,x,z,y,a,b,c,phi,p0,p1,p2,p3,promoted,anchor,geology.at(x,z));
    }

    // ------------------------------------------------------------------------------------------------------ aureoles

    private final ConcurrentHashMap<Long,Aureole[]> aureoleTiles=new ConcurrentHashMap<>();

    /** The contact aureoles whose centre lies in a tile: where a granite or volcanic intrusion cut carbonate. One candidate a tile, at
     *  a point of igneous rock whose surroundings (a ring of eight cells at the aureole's skarn radius) are carbonate or limestone-bedded;
     *  accepted in proportion to how much of the ring is. The ZONES, and the ore in them, are {@link Aureole}'s and
     *  {@link #aureoleBodies}'. */
    public Aureole[] aureoles(int tx,int tz) {
        long k=key(tx,tz);
        var held=aureoleTiles.get(k);
        if(held!=null) return held;
        if(aureoleTiles.size()>CACHE_TILES) aureoleTiles.clear();
        Aureole[] built;
        if(wrapped) {
            int n=model.config.side()/TILE,cx=Math.floorMod(tx+n/2,n)-n/2,cz=Math.floorMod(tz+n/2,n)-n/2;
            if(cx==tx&&cz==tz) built=siteAureoles(tx,tz);
            else {
                var home=aureoles(cx,cz);built=new Aureole[home.length];
                for(int i=0;i<home.length;i++) built[i]=home[i].shifted((tx-cx)*TILE,(tz-cz)*TILE);
            }
        } else built=siteAureoles(tx,tz);
        var raced=aureoleTiles.putIfAbsent(k,built);
        return raced==null?built:raced;
    }
    private Aureole[] siteAureoles(int tx,int tz) {
        long cs=Noise.mix(seed^0xA02E01EL^key(tx,tz));
        double x=tx*TILE+draw(cs,1)*TILE,z=tz*TILE+draw(cs,2)*TILE;
        int cell=grid.cellAt(x,z);
        if(elevation(cell)<6) return new Aureole[0];
        var here=geology.province(cell);
        if(here!=Geology.Province.CRATON&&here!=Geology.Province.VOLCANIC&&here!=Geology.Province.METAMORPHIC) return new Aureole[0];
        double core=30+60*draw(cs,3),hornfels=14+26*draw(cs,4),skarn=10+20*draw(cs,5),marble=20+40*draw(cs,6);
        double ring=core+hornfels+skarn*.5;int carbonate=0;
        for(int a=0;a<8;a++) {
            double px=x+ring*Math.cos(a*Math.PI/4),pz=z+ring*Math.sin(a*Math.PI/4);
            int c=grid.cellAt(px,pz);
            var p=geology.province(c);
            if(elevation(c)>0&&(p==Geology.Province.CARBONATE||(p==Geology.Province.SEDIMENTARY||p==Geology.Province.SANDSTONE)&&sequenceHas(c,Lithology.Unit.LIMESTONE))) carbonate++;
        }
        double share=carbonate/8.0;
        if(share<.25||draw(cs,7)>=share*.7) return new Aureole[0];
        var p=geology.at(x,z);
        if(p!=Geology.Province.CRATON&&p!=Geology.Province.VOLCANIC&&p!=Geology.Province.METAMORPHIC) return new Aureole[0];
        return new Aureole[]{new Aureole(Noise.mix(cs^0x51L),x,z,core,hornfels,skarn,marble,p==Geology.Province.VOLCANIC)};
    }

    /** The ore the aureole carries, each in the zone it belongs in: magnetite skarn and copper skarn in the SKARN ring, lapis in the
     *  MARBLE ring, and the emerald dikes where the intrusion's own pegmatite meets its hornfels. Each body is placed by asking the
     *  aureole for a point in its zone, so {@link Aureole#zoneAt} of a body's centre is the zone it was sited in. */
    List<Deposit> aureoleBodies(Aureole a) {
        long base=Noise.mix(a.seed^0xC41DL);var out=new ArrayList<Deposit>();
        zoned(out,a,Type.SKARN_IRON,Aureole.Zone.SKARN,1+(int)(draw(base,1)*3),.2,.8,base,0x11);
        zoned(out,a,Type.SKARN_COPPER,Aureole.Zone.SKARN,(int)(draw(base,2)*2.4),.2,.8,base,0x22);
        zoned(out,a,Type.SKARN_LEAD_ZINC,Aureole.Zone.SKARN,(int)(draw(base,5)*2.4),.2,.8,base,0x55);
        addRuby(out,a,base);
        zoned(out,a,Type.MARBLE_LAPIS,Aureole.Zone.MARBLE,(int)(draw(base,3)*2.6),.25,.75,base,0x33);
        zoned(out,a,Type.PEGMATITE_EMERALD,Aureole.Zone.HORNFELS,(int)(draw(base,4)*1.8),0,.35,base,0x44);
        return out;
    }
    private void addRuby(List<Deposit> out,Aureole a,long base) {
        zoned(out,a,Type.MARBLE_RUBY,Aureole.Zone.MARBLE,(int)(draw(base,6)*1.6),.25,.75,base,0x66);
    }

    // siteAureoles makes at most one intrusion per tile, carrying at most one ruby lens.
    private Deposit contactRuby(int tx,int tz) {
        for(var a:aureoles(tx,tz)) {
            if(!landTile(tx,tz)) return null;
            var out=new ArrayList<Deposit>(1);
            addRuby(out,a,Noise.mix(a.seed^0xC41DL));
            if(!out.isEmpty()) return out.getFirst();
        }
        return null;
    }

    private void zoned(List<Deposit> out,Aureole a,Type type,Aureole.Zone zone,int count,double from,double to,long base,int salt) {
        for(int k=0;k<count;k++) {
            long cs=Noise.mix(base^(salt*0x9E3779B97F4A7C15L)^(k*0xD1B54A32D192ED03L));
            double[] at=a.at(zone,from+(to-from)*draw(cs,1),draw(cs,2)*2*Math.PI);
            if(a.zoneAt(at[0],at[1])!=zone) continue;
            int cell=grid.cellAt(at[0],at[1]);
            if(model.height(cell)<=sea+3||!type.hosts.contains(geology.at(at[0],at[1]))) continue;
            var d=make(type,at[0],at[1],cs,false,false);
            if(d!=null) out.add(d);
        }
    }

    /** The contact zone at a block column (a feature lane paints the bands from this, a cave lane asks "is this marble"), or null where
     *  no aureole reaches. Where two overlap, the zone nearer an intrusion. Plan-view: the zones are concentric to the intrusion and do
     *  not change with depth in this model. */
    public Aureole.Zone zoneAt(double x,double z) {
        var a=aureoleAt(x,z);return a==null?null:a.zoneAt(x,z);
    }
    /** The aureole which supplies {@link #zoneAt} at a block column, or null. A nearer-intrusion zone wins an overlap; equal zones use
     *  the unsigned immutable aureole id, so callers which need the intrusion centre get the same answer in every query order. */
    public Aureole aureoleAt(double x,double z) {
        Aureole best=null;Aureole.Zone bestZone=null;
        for(int tz=Math.floorDiv((int)Math.floor(z)-REACH,TILE);tz<=Math.floorDiv((int)Math.floor(z)+REACH,TILE);tz++)
            for(int tx=Math.floorDiv((int)Math.floor(x)-REACH,TILE);tx<=Math.floorDiv((int)Math.floor(x)+REACH,TILE);tx++)
                for(var a:aureoles(tx,tz)) {
                    var zone=a.zoneAt(x,z);
                    if(zone!=null&&(bestZone==null||zone.ordinal()<bestZone.ordinal()
                            ||zone==bestZone&&Long.compareUnsigned(a.seed,best.seed)<0)) {best=a;bestZone=zone;}
                }
        return best;
    }
    /** The exact source for generated marble at one rock voxel. An aureole is only a plan-view thermal footprint; marble exists there
     *  only where a GRANITE intrusion's winning MARBLE zone crosses an actual carbonate bed at this y. This deliberately does not turn
     *  diorite, gneiss, mudstone or another aureole's inner zone into marble. The chunk generator may map a non-null answer to the marble
     *  rock family, and cave features can validate against the same authority. */
    public MarbleHost marbleAt(int x,int y,int z) {
        var column=marbleColumn(x,z);
        if(column==null||!column.marbleAt(y)) return null;
        return new MarbleHost(column.aureoleId,column.intrusionX,column.intrusionZ,column.protolithAt(y));
    }
    /** One column's cached marble decision for the rock sampler. The aureole footprint has no vertical thermal simulation: it is the
     *  existing plan-view contact model extruded through the column, then clipped at every y to the exact carbonate beds and to final
     *  generated ground. Select this once per x/z and call {@link MarbleColumn#marbleAt} with the already-read unit in the y loop. */
    public MarbleColumn marbleColumn(int x,int z) {
        var profile=model.lithology.profile(x,z);return marbleColumn(x,z,model.column(x,z).top(sea),profile);
    }
    /** Allocation-free-input overload for generation paths which already hold this exact column's final ground and profile. */
    public MarbleColumn marbleColumn(int x,int z,int ground,Lithology.Profile profile) {
        Objects.requireNonNull(profile,"profile");
        var a=aureoleAt(x,z);
        if(a==null||a.volcanic||a.zoneAt(x,z)!=Aureole.Zone.MARBLE) return null;
        return new MarbleColumn(a.seed,a.x,a.z,ground,profile);
    }
    /** Identity and original bed for one marble voxel. Coordinates are the immutable intrusion centre, used to follow the curved
     *  contact without reconstructing or guessing it from a regional metamorphic province. */
    public record MarbleHost(long aureoleId,double intrusionX,double intrusionZ,Lithology.Unit protolith) {}
    public record MarbleColumn(long aureoleId,double intrusionX,double intrusionZ,int ground,Lithology.Profile profile) {
        public Lithology.Unit protolithAt(double y) {return profile.at(y);}
        public boolean marbleAt(double y) {return y<=ground&&marbleProtolith(profile.at(y));}
        /** Hot-loop overload: {@code unit} is the same profile's already-read unit at {@code y}. */
        public boolean marbleAt(double y,Lithology.Unit unit) {return y<=ground&&marbleProtolith(unit);}
    }
    static boolean marbleProtolith(Lithology.Unit unit) {
        return unit==Lithology.Unit.LIMESTONE||unit==Lithology.Unit.KARST||unit==Lithology.Unit.DOLOMITE;
    }
    /** The aureoles reaching a block rectangle. */
    public List<Aureole> aureolesNear(int minX,int minZ,int maxX,int maxZ) {
        var out=new ArrayList<Aureole>();
        for(int tz=Math.floorDiv(minZ-REACH,TILE);tz<=Math.floorDiv(maxZ+REACH,TILE);tz++) for(int tx=Math.floorDiv(minX-REACH,TILE);tx<=Math.floorDiv(maxX+REACH,TILE);tx++)
            for(var a:aureoles(tx,tz)) if(a.x+a.reach()>=minX&&a.x-a.reach()<=maxX&&a.z+a.reach()>=minZ&&a.z-a.reach()<=maxZ) out.add(a);
        return out;
    }

    // --------------------------------------------------------------------------------------------- the guarantee

    /** The body the planet is promised for an ore: at the cell that suits one of its types best, weighed by how well the type
     *  stands for the ore. Where no cell is host rock for any type, the nearest to it, promoted. Null only on a planet with
     *  no dry land at all. */
    private Deposit anchor(Ore ore) {
        var types=Type.of(ore);
        double best=-1;Type bestType=null;int bestCell=-1;
        for(int cell=0;cell<grid.count;cell++) {
            if(elevation(cell)<6) continue;
            for(var t:types) {
                double sc=anchorScore(t,cell)*t.weight;
                if(sc>best) {best=sc;bestType=t;bestCell=cell;}
            }
        }
        if(bestType==null) return null;
        // The best few cells in turn, until a body stands on dry ground: the best cell may hold only a lake.
        var order=new ArrayList<double[]>();
        for(int cell=0;cell<grid.count;cell++) {
            if(elevation(cell)<6) continue;
            for(var t:types) {
                double sc=anchorScore(t,cell)*t.weight;
                if(sc>=best*.92) order.add(new double[]{cell,t.ordinal(),sc});
            }
        }
        order.sort(Comparator.comparingDouble((double[] o)->-o[2]).thenComparingDouble(o->o[0]));
        var all=Type.values();
        for(var o:order) {
            var t=all[(int)o[1]];
            int cell=(int)o[0];
            double[] c=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
            long cs=Noise.mix(seed^0xA9C40000L^ore.ordinal()*0x9E3779B97F4A7C15L);
            // The point in the cell where the rock really is the host, nearest the middle.
            Deposit chosen=null;
            double cw=model.config.cellWidth();
            for(int ring=0;ring<=3&&chosen==null;ring++) for(int j=-ring;j<=ring&&chosen==null;j++) for(int i=-ring;i<=ring&&chosen==null;i++) {
                if(Math.max(Math.abs(i),Math.abs(j))!=ring) continue;
                double px=c[0]+i*cw*.18,pz=c[1]+j*cw*.18;
                if(grid.cellAt(px,pz)!=cell&&ring>0) continue;
                var at=geology.at(px,pz);
                if(!t.hosts.contains(at)||excluded.contains(at)) continue;
                chosen=make(t,px,pz,cs,true,false);
            }
            if(chosen==null) chosen=make(t,c[0],c[1],cs,true,true);
            if(chosen!=null) return chosen;
        }
        return null;
    }
    /** 1 to 2 where the cell is host rock for the type (the better, the nearer 2); under 1, how near the cell comes to it. */
    double anchorScore(Type t,int cell) {
        var p=geology.province(cell);
        if(t.hosts.contains(p)&&!excluded.contains(p)) {
            double[] b=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
            return 1+Noise.clamp(host(t,b[0],b[1],p,cell,false),0,1);
        }
        // Not host: the nearest thing to it. The old, wet or igneous character of the cell, and no more than .9.
        double age=model.age(cell),moist=model.moisture(cell);
        double near=switch(t) {
            case KIMBERLITE_PIPE,BANDED_IRON->age*model.continental(cell);
            case COAL_SEAM,IRON_CRUST->moist;
            case PORPHYRY_COPPER,CINNABAR_STOCKWORK,EPITHERMAL_GOLD->p==Geology.Province.VOLCANIC?.8:.2;
            case GOLD_LODE,MARBLE_LAPIS,PEGMATITE_EMERALD->model.uplift(cell)/120.0;
            default->.3*model.continental(cell);
        };
        return Math.min(.9,.9*Noise.clamp(near,0,1));
    }

    /** The guaranteed body of an ore. */
    public Deposit guaranteed(Ore ore) {
        var own=anchors[ore.ordinal()];
        if(own!=null) return own;
        // NO-4: a second ore has no anchor, but it is promised wherever the guaranteed body of the ore it rides carries it.
        for(var a:anchors) if(a!=null&&a.type.second==ore) return a;
        return null;
    }
    public List<Deposit> guaranteed() {var l=new ArrayList<Deposit>();for(var a:anchors) if(a!=null) l.add(a);return l;}

    // ----------------------------------------------------------------------------------------------------- placers

    private boolean sourceGround(Deposit d,int x,int y,int z) {
        if(!d.promoted&&!d.type.hosts.contains(geology.at(x+.5,z+.5))) return false;
        var column=model.column(x,z);
        int depth=column.top(sea)-y;
        if(depth<=0||Double.isFinite(column.water())) return false;
        // Sapphire and platinum replace country rock. Limit the proof to the
        // distinct beds common to flat and steep columns in the terrain pass.
        return d.type.rowUnits.isEmpty()||depth<40&&d.type.rowUnits.contains(model.lithology.unit(x,z,y));
    }

    PlacerTransport transport() {return transport;}

    /** Modelled river supply, 0 to 1. Silver is a co-find in gold, garnet a
     *  longer-lived kimberlite indicator. A signal alone never places a block. */
    public double placer(Ore ore,int cell) {return transport.strength(ore,cell);}

    /** Distance from the winning source. Gold retains the 0..47 reach scale.
     *  Check strength to distinguish a local source from no source. */
    public int placerReach(Ore ore,int cell) {return transport.reach(ore,cell);}

    // ----------------------------------------------------------------------------------------------------- queries

    /** The bodies reaching a block rectangle, in the order every chunk meets them in: by type, then by key. */
    public List<Deposit> near(int minX,int minZ,int maxX,int maxZ) {
        int tx0=Math.floorDiv(minX-REACH,TILE),tx1=Math.floorDiv(maxX+REACH,TILE);
        int tz0=Math.floorDiv(minZ-REACH,TILE),tz1=Math.floorDiv(maxZ+REACH,TILE);
        var out=new ArrayList<Deposit>();
        for(int tz=tz0;tz<=tz1;tz++) for(int tx=tx0;tx<=tx1;tx++)
            for(var d:tile(tx,tz)) if(d.touches(minX,minZ,maxX,maxZ)) out.add(d);
        for(var a:anchors) {
            if(a==null) continue;
            if(!wrapped) {if(a.touches(minX,minZ,maxX,maxZ)&&!out.contains(a)) out.add(a);continue;}
            int side=model.config.side();
            for(int j=-1;j<=1;j++) for(int i=-1;i<=1;i++) {
                var image=i==0&&j==0?a:a.shifted(i*side,j*side);
                if(image.touches(minX,minZ,maxX,maxZ)&&!contains(out,image)) out.add(image);
            }
        }
        out.sort(Comparator.comparingInt((Deposit d)->d.type.ordinal()).thenComparingLong(d->d.seed));
        return out;
    }
    /** Whether the list already holds this body, or a copy of it at the same place (a natural body and the guaranteed one can be the same). */
    private static boolean contains(List<Deposit> list,Deposit d) {
        for(var o:list) if(o==d||o.seed==d.seed&&o.x==d.x&&o.z==d.z) return true;
        return false;
    }

    /** Whether any body of this planet can reach the chunk whose minimum corner this is: a cheap test for a chunk with none. */
    public boolean touches(int minX,int minZ) {return !near(minX,minZ,minX+15,minZ+15).isEmpty();}

    /** Every deposit whose centre lies in a block rectangle, for censuses and reports, with the guaranteed ones. */
    public List<Deposit> centred(int minX,int minZ,int maxX,int maxZ) {
        var out=new ArrayList<Deposit>();
        for(int tz=Math.floorDiv(minZ,TILE);tz<=Math.floorDiv(maxZ,TILE);tz++) for(int tx=Math.floorDiv(minX,TILE);tx<=Math.floorDiv(maxX,TILE);tx++)
            for(var d:tile(tx,tz)) if(d.x>=minX&&d.x<=maxX&&d.z>=minZ&&d.z<=maxZ) out.add(d);
        return out;
    }

    /** The cells that could carry a body of this ore, nearest-first from a point is the caller's job: the coarse gate of a
     *  locate search. Cached on the planet. */
    public int[] hostCells(Ore ore) {
        var all=hostCellCache.get();
        if(all==null) {
            all=new int[Ore.values().length][];
            hostCellCache.compareAndSet(null,all);
            all=hostCellCache.get();
        }
        synchronized(all) {
            if(all[ore.ordinal()]==null) {
                var types=Type.carrying(ore);var list=new ArrayList<Integer>();
                for(int cell=0;cell<grid.count;cell++) {
                    if(elevation(cell)<4) continue;
                    var p=geology.province(cell);
                    double[] b=null;
                    for(var t:types) if(t.hosts.contains(p)) {
                        if(b==null) b=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
                        if(host(t,b[0],b[1],p,cell,false)>0) {list.add(cell);break;}
                    }
                }
                var a=guaranteed(ore);
                if(a!=null) {int ac=grid.cellAt(a.x,a.z);if(!list.contains(ac)) list.add(ac);}
                all[ore.ordinal()]=list.stream().mapToInt(Integer::intValue).toArray();
            }
            return all[ore.ordinal()];
        }
    }

    /** {@link #hostCells} as a set, for a gate that asks of every cell. */
    public BitSet hostCellSet(Ore ore) {
        int[] cells=hostCells(ore);
        synchronized(hostSets) {
            var set=hostSets[ore.ordinal()];
            if(set==null) {set=new BitSet(grid.count);for(int c:cells) set.set(c);hostSets[ore.ordinal()]=set;}
            return set;
        }
    }

    /** The bodies of an ore centred in the tiles that cover a cell, with the ore's guaranteed body if it stands there. */
    public List<Deposit> inCell(Ore ore,int cell) {
        double cw=model.config.cellWidth();
        double[] c=grid.block(grid.face(cell),grid.x(cell),grid.z(cell));
        var out=new ArrayList<Deposit>();
        for(var d:centred((int)Math.floor(c[0]-cw/2),(int)Math.floor(c[1]-cw/2),(int)Math.ceil(c[0]+cw/2),(int)Math.ceil(c[1]+cw/2)))
            if(d.type.carries(ore)) out.add(d);
        var a=guaranteed(ore);
        if(a!=null&&grid.cellAt(a.x,a.z)==cell&&!out.contains(a)) out.add(a);
        return out;
    }

    public PlanetModel model() {return model;}
}
