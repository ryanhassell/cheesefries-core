package org.realisticworldgen.planet;

/** R303, R306, R307. WHERE A WOOD IS OLD ENOUGH TO BE HOLLOW, read from the model's own stand.
 *
 *  A hollow is not scattered. R303 says it in as many words: "rates follow the wood: common in old, wet, broadleaf forest
 *  and temperate rainforest, rare in young or dry stands, absent in a plantation-thin canopy". Every one of those clauses
 *  is a field the model already carries, so the rate is built from them and from nothing else:
 *
 *  <ul>
 *  <li>WOOD AT ALL. {@link Ecoregions.Zone#forest()} is closed canopy; an open woodland (position 2 on the continuum) is
 *      a thin one and carries a share of it, because a veteran tree standing in a wood pasture is the most hollow tree
 *      there is; the treeline's own woodland carries half. Steppe, desert, tundra and bare rock carry none.</li>
 *  <li>OLD. The stand's {@link Ecoregions.Region#maturity}, which is R179's own gradient -- the thing that decides where an
 *      old-growth core stands. A young stand has no heart rot and no dead limbs to break, so it has almost no hollows.</li>
 *  <li>WET. Rot is a wet process: a hollow is a fungus eating a heartwood, and a dry wood keeps its heartwood. The
 *      column's own moisture decides how much of the old wood's potential is realised.</li>
 *  <li>BROADLEAF. The thermal band stands in for the leaf: the cool and warm temperate bands are the broadleaf and mixed
 *      forests, the tropical band the rainforest, and the boreal band the conifers, which hold fewer and smaller
 *      cavities. The polar band has no trees.</li>
 *  </ul>
 *
 *  THE PRODUCT IS THE POINT. No single clause carries a hollow alone: an old dry pine wood and a wet young alder carr
 *  both come out low, and only a stand that is old AND wet AND broadleaf comes out high, which is the same rule R202 gives
 *  every biome. The numbers it multiplies are all continuous, so the rate is a gradient across a wood and never a line
 *  drawn on it (R168).
 *
 *  Pure Java and one column read, so the census that says how many there are and the chunk that places them ask the same
 *  question of the same model. */
public final class TreeHollows {
    private TreeHollows() {}

    /** The stand maturity at which a wood starts to carry hollows and the one at which it carries all it can.
     *
     *  CALIBRATED against the measured model, by {@code gradlew woodlandReport}, which reads closed forest at every
     *  chunk's middle exactly as the decoration does. At seed 847 its maturity is, at the tenth, twenty-fifth, fiftieth,
     *  seventy-fifth and ninetieth percentiles: .275 .320 .397 .489 .550 on MEDIUM and .271 .311 .383 .481 .584 on LARGE
     *  (SMALL is a younger planet: .261 .286 .333 .394 .443). {@link Ecoregions#CORE_MATURITY}, the old-growth bar, is .42.
     *  So YOUNG sits at the tenth percentile -- the youngest tenth of the forest has no hollows, and the youngest quarter
     *  comes out under the floor -- and OLD at the ninetieth, so the oldest tenth is at full rate, a wood at the old-growth
     *  bar is over half way, and an ordinary wood at the median carries a modest rate rather than none.
     *
     *  The first numbers here (.32 and .66) were set against a distribution this comment claimed and nobody had measured.
     *  The census showed .66 was never reached (under one percent of MEDIUM's forest), under a third of the dead wood
     *  came out at half rate or more, and the ordinary cool and warm forest formations carried almost none. */
    public static final double YOUNG=.27,OLD=.55;
    /** The moisture under which a wood's heartwood stays sound, and the one over which rot has all it needs. Measured by
     *  the same census, closed forest's moisture is .341 / .595 / .883 (tenth, median, ninetieth) on MEDIUM and
     *  .396 / .624 / .869 on LARGE, and the land's median .570 and .532. So DRY is about the forest's tenth percentile
     *  and WET a little over its median: a third of the forest has all the wet rot needs, the driest tenth keeps the
     *  .30 floor the product gives a dry wood. */
    public static final double DRY=.36,WET=.70;
    /** How much of the rate a thin canopy keeps: an open woodland is a veteran tree here and there, and a montane
     *  woodland is stunted trees on thin soil. */
    public static final double OPEN_WOODLAND=.35,MONTANE=.5;
    /** How much of the rate a band keeps: the broadleaf bands all of it, the rainforest most, the conifers under half. */
    public static final double BOREAL=.45,COOL=1.0,WARM=.9,TROPICAL=.8;

    /** Hollows a chunk carries at a rate of one, and dead standing trunks. An old-growth broadleaf wood carries ten to
     *  twenty cavity trees to the hectare, which at this scale is under half a hollow a chunk; this is a little over that,
     *  because a hollow is a thing a player has to be able to find.
     *
     *  FROM PLAY (2026-09-21): the hollows were "very well done" but too common, and the stripped trees -- the snags, which
     *  stand half out of their bark -- were to be made "way less common". The census of a smoke at seed 847 had 97 hollows
     *  and 37 snags to every thousand trunks in the dead wood on SMALL, and 130 and 43 on MEDIUM (1.6 and .42 a chunk):
     *  one tree in eight hollow and one in twenty-five a bare dead trunk, which reads as a wood that burned. Now 0.7 and
     *  .03: about one tree in twenty hollow in an old wood, and a snag a find -- one in a few hundred trunks, a dead tree
     *  standing among the living rather than a stand of them. */
    public static final double HOLLOWS_PER_CHUNK=.7,SNAGS_PER_CHUNK=.03;
    /** The rate under which nothing is placed at all, so the fringe of a wood is not dusted with single hollows. */
    public static final double FLOOR=.06;

    /** How hollow this column's wood is: 0 where there is no wood or none old and wet enough to rot, 1 in the oldest,
     *  wettest broadleaf. */
    public static double rate(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.height()<=planet.config.seaLevel()) return 0;
        if(Double.isFinite(column.water())&&column.water()>column.height()) return 0;
        return rate(planet.ecoregions().at(blockX,blockZ,column),column.moisture());
    }
    /** BN-13. WHETHER OPEN WATER LIES WITHIN {@code reach} BLOCKS of a column, for the wood duck that takes a cavity by
     *  the pond: the column itself and sixteen bearings at four radii, early out at the first hit. Pure model reads
     *  (at most 65), and only a woven clutch asks. */
    public static boolean waterNear(PlanetModel planet,int blockX,int blockZ,int reach) {
        return waterNear((x,z)->wet(planet,x,z),blockX,blockZ,reach);
    }
    /** The same probe over any wet test (x, z), so the reach and the bearings can be pinned on a synthetic pond. */
    public static boolean waterNear(java.util.function.BiPredicate<Integer,Integer> wet,int blockX,int blockZ,int reach) {
        if(wet.test(blockX,blockZ)) return true;
        for(int ring=1;ring<=4;ring++) {
            double r=reach*ring/4.0;
            for(int k=0;k<16;k++) {
                double a=k*Math.PI/8;
                if(wet.test(blockX+(int)Math.round(r*Math.cos(a)),blockZ+(int)Math.round(r*Math.sin(a)))) return true;
            }
        }
        return false;
    }
    private static boolean wet(PlanetModel planet,int x,int z) {
        var column=planet.column(x,z);
        return column.height()<=planet.config.seaLevel()||Double.isFinite(column.water())&&column.water()>column.height();
    }

    /** The same rule given a stand already read, which is what a chunk that has read one asks. */
    public static double rate(Ecoregions.Region region,double moisture) {
        double cover=cover(region.zone());
        if(cover<=0) return 0;
        double band=band(region.band());
        if(band<=0) return 0;
        // A gallery forest is old by nature -- a river keeps its trees and floods their bases every year -- so a
        // corridor's own maturity is floored, as the ecoregion model floors it.
        double old=smooth((region.maturity()-YOUNG)/(OLD-YOUNG));
        double wet=smooth((moisture-DRY)/(WET-DRY));
        double rate=cover*band*old*(.30+.70*wet);
        return rate<FLOOR?0:rate;
    }
    /** How much canopy a formation holds for a hollow to be in. */
    static double cover(Ecoregions.Zone zone) {
        if(zone==Ecoregions.Zone.RIPARIAN) return 1;
        if(zone==Ecoregions.Zone.MONTANE_WOODLAND) return MONTANE;
        if(!zone.lattice()) return 0;
        if(zone.forest()) return 1;
        // Open woodland and savanna: trees, but not a wood to be inside of.
        return zone.pos==2&&zone.band>=1?OPEN_WOODLAND:0;
    }
    static double band(int band) {
        return switch(band) {
            case 1->BOREAL;
            case 2->COOL;
            case 3->WARM;
            case 4->TROPICAL;
            default->0;
        };
    }

    /** R306. NUT WOOD: where a squirrel lives. A wood with nut and cone trees in it -- the boreal conifers, whose cones a red
     *  squirrel lives on, and the cool and warm broadleaf and mixed forests of oak -- and NOT the tropical band, whose trees
     *  drop nothing this mod's squirrel caches. Any stand counts, young or old: a squirrel wants food, and it is the
     *  HOLLOWS in an old wood it wants for a den, not the age of the trees it eats from. */
    public static boolean nutWood(PlanetModel planet,int blockX,int blockZ) {
        var column=planet.column(blockX,blockZ);
        if(column.height()<=planet.config.seaLevel()) return false;
        if(Double.isFinite(column.water())&&column.water()>column.height()) return false;
        return nutWood(planet.ecoregions().at(blockX,blockZ,column));
    }
    /** The same rule given a stand already read. */
    public static boolean nutWood(Ecoregions.Region region) {
        var zone=region.zone();
        boolean wood=zone.forest()||zone==Ecoregions.Zone.MONTANE_WOODLAND;
        return wood&&region.band()>=1&&region.band()<=3;
    }

    /** R307. DEAD WOOD: where a woodpecker lives. Any wood that carries dead and dying trunks, which is exactly the wood
     *  this class says is hollow -- a woodpecker works the same rot a hollow is made of -- in any band that has trees. */
    public static boolean deadWood(PlanetModel planet,int blockX,int blockZ) {
        return rate(planet,blockX,blockZ)>0;
    }

    private static double smooth(double t) {
        double p=Math.max(0,Math.min(1,t));
        return p*p*(3-2*p);
    }
}
